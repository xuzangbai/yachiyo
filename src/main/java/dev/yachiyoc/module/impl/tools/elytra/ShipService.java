package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.item.ItemSwitchController;

import dev.yachiyoc.platform.Debug;
import net.minecraft.block.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.*;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.*;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** One portable container on the ground at a time. Reopen after each quick-move
 * to read a fresh server inventory, even when the server accepts a predicted click silently. */
final class ShipService {
    enum Kind { SUPPLY, CARGO, MISC, ENDER }
    enum Step { PLAN, MOVE_SITE, PLACE, OPEN, INVENTORY, REOPEN, BREAK, PICKUP }
    final AutoElytra owner;
    private final ShipStock stock;
    private final ShipLoot loot;
    final ShipWindow window = new ShipWindow();
    final ShipActions a;
    final net.minecraft.client.MinecraftClient mc;
    Step step = Step.PLAN;
    Kind kind, wanted;
    BlockPos pos;
    private BlockPos siteOrigin, walkingTo;
    private final Set<BlockPos> triedSites = new HashSet<>();
    private int groundedTicks;
    private int retryAt, lostSightTicks;
    private boolean returnToContainer;
    Item item;
    private ItemStack plannedContainer;
    int before, age, repairAge;
    boolean repairing, recovery;
    private EnderPickup enderPickup;
    private ShipBoxDebug boxDebug;
    String problem;
    ShipTransfer transfer;
    int swapButton = -1;
    ItemStack swappedStack;
    String placedName;
    DefaultedList<ItemStack> packed;
    Predicate<ItemStack> need;
    private ShipStock.Supply supply;
    private int remaining, requested;

    ShipService(AutoElytra owner, ShipActions a) {
        this.owner = owner; this.a = a; mc = a.mc;
        stock = owner.stock;
        loot = owner.loot;
        repairing = a.durability() < stock.minDur.get();
        var old = owner.trip.placed;
        if (old != null) {
            kind = Kind.valueOf(old.kind());
            pos = new BlockPos(old.x(),old.y(),old.z());
            item = Registries.ITEM.get(net.minecraft.util.Identifier.of(old.item()));
            before = old.before();
            placedName = old.name();
            recovery = true;
            if (kind == Kind.ENDER) enderPickup = new EnderPickup();
            change(Step.PICKUP);
        }
    }
    void change(Step s) {
        step = s; age = groundedTicks = retryAt = lostSightTicks = 0;
        if (s == Step.BREAK) {
            a.expectDrop(pos,this::matchesDroppedBox);
            if (kind == Kind.ENDER) {
                enderPickup = new EnderPickup();
                enderPickup.beforeBreak(a.carried(this::matchesBox),mc.player.isCreative());
            } else if (Debug.enabled("auto_elytra")) boxDebug = new ShipBoxDebug(this,true);
        }
    }
    void stop(String key) { owner.fail(key); }
    boolean busy() { return window.busy(mc); }
    boolean open(ScreenHandlerType<?> type,int id) { return window.open(mc,type,id); }
    void received(int id) {
        if (mc.player != null) window.received(mc.player.currentScreenHandler,id);
    }
    void close() { window.close(mc); }
    void interruptedByFall() {
        a.closeWhenEmpty(window);
        if (step == Step.INVENTORY || step == Step.OPEN || step == Step.REOPEN) change(Step.REOPEN);
        returnToContainer = step == Step.REOPEN || step == Step.PLACE || step == Step.BREAK;
    }
    void retryAfterFailure() {
        interruptedByFall();
        age = repairAge = groundedTicks = retryAt = lostSightTicks = 0;
        problem = null;
        siteOrigin = null;
        triedSites.clear();
        if (owner.trip.placed == null) {
            // Includes a failure reported by finishPickup after the box was already recovered.
            returnToContainer = false;
            change(Step.PLAN);
            return;
        }
        // Keep pending transfers, the packing snapshot and the original drop receipt across retries.
        if (!mc.world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)) return;
        var state = mc.world.getBlockState(pos);
        if (step == Step.PLACE) {
            if (isContainer(state)) change(Step.REOPEN);
            else a.watch(pos); // An acknowledgement may have been lost with the placement.
        } else if (step == Step.REOPEN && state.isAir()) {
            // A box can disappear while its screen is being recovered. Look for the
            // missing drop using the same checks as a resumed placement.
            returnToContainer = false;
            recovery = true;
            if (kind == Kind.ENDER) enderPickup = new EnderPickup();
            change(Step.PICKUP);
        } else if (step == Step.BREAK && state.isAir()) {
            returnToContainer = false;
            change(Step.PICKUP);
        } else if (step == Step.PICKUP && isContainer(state)) recovery = true;
    }
    static Kind classify(ShipStock stock,ItemStack s) {
        if (!(s.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock)) return null;
        if (s.contains(DataComponentTypes.CUSTOM_NAME)) {
            String name = s.getName().getString();
            boolean misc = name.contains(stock.miscName.get().strip());
            boolean cargo = name.contains(stock.cargoName.get().strip());
            boolean supply = name.contains(stock.supplyName.get().strip());
            if ((misc ? 1 : 0) + (cargo ? 1 : 0) + (supply ? 1 : 0) != 1) return null;
            return misc ? Kind.MISC : cargo ? Kind.CARGO : Kind.SUPPLY;
        }
        // An empty, unnamed box is still reserved for elytras.
        if (!holds(s,stack -> !stack.isOf(Items.ELYTRA))) return Kind.CARGO;
        return holds(s,stack -> ShipStock.food(stack) || stack.isOf(Items.FIREWORK_ROCKET)
                || stack.isOf(Items.TOTEM_OF_UNDYING) || stack.isOf(Items.EXPERIENCE_BOTTLE)) ? Kind.SUPPLY : null;
    }
    static boolean room(ItemStack s) {
        int used = 0;
        for (var ignored : s.getOrDefault(DataComponentTypes.CONTAINER, ContainerComponent.DEFAULT).iterateNonEmpty()) used++;
        return used < 27;
    }
    private static boolean holds(ItemStack s, Predicate<ItemStack> test) {
        for (var stack : s.getOrDefault(DataComponentTypes.CONTAINER, ContainerComponent.DEFAULT).iterateNonEmpty())
            if (test.test(stack)) return true;
        return false;
    }
    boolean needsSupplies() { return stock.shortage(false,a::supplies) != null; }

    // A batch survives reopens and box changes. Crossing the minimum part-way
    // through it must not truncate the user's requested withdrawal.
    private void planWithdrawal() {
        if (remaining > 0) return;
        supply = stock.shortage(repairing,a::carried);
        need = supply == null ? null : supply.matches();
        remaining = supply == null ? 0 : supply.amount().get().intValue();
    }

    // A nearly empty last box may still have brought us above the minimum.
    private boolean enoughForRoute() {
        if (supply == null || stock.low(supply,repairing,a::carried)) return false;
        remaining = 0;
        need = null;
        supply = null;
        return true;
    }

    boolean needsHand() {
        if (returnToContainer || window.busy(mc.player.playerScreenHandler,mc.player.currentScreenHandler)) return false;
        return switch (step) {
            case PLAN -> groundedTicks >= 2 && groundedTicks < 10;
            case PLACE -> age+1 >= retryAt && mc.world.isAir(pos) && a.canRetryPlacement();
            case OPEN, REOPEN -> age+1 >= retryAt || window.ready(mc.player.currentScreenHandler);
            case INVENTORY, BREAK -> true;
            default -> false;
        };
    }

    static boolean merges(ItemStack stack,ItemStack incoming) {
        return stack.getCount() < stack.getMaxCount() && ItemStack.areItemsAndComponentsEqual(stack,incoming);
    }

    private boolean canUseContents(ItemStack box, Kind purpose) {
        if (purpose == Kind.SUPPLY) return need != null && holds(box,need);
        return room(box) || purpose == Kind.MISC && loot.next(mc.player.getInventory()::getStack,
                incoming -> holds(box,s -> merges(s,incoming))) >= 0;
    }

    private boolean usable(ItemStack box,Kind purpose) {
        return classify(stock,box) == purpose && canUseContents(box,purpose);
    }

    private boolean full(ItemStack box,Kind purpose) {
        return classify(stock,box) == purpose && !canUseContents(box,purpose);
    }

    boolean needsMisc() {
        if (!stock.heads.get() && (!stock.chests.get() || stock.loot.count() == 0)) return false;
        return loot.next(mc.player.getInventory()::getStack,s -> true) >= 0
                || a.find(s -> full(s,Kind.MISC)) >= 0;
    }

    Kind storage() {
        if (a.find(ShipActions::looseWing) >= 0 || a.find(s -> full(s,Kind.CARGO)) >= 0) return Kind.CARGO;
        return needsMisc() ? Kind.MISC : null;
    }
    boolean tick() {
        age++;
        if (age > 600 && step != Step.PLAN) {
            if (Debug.enabled("auto_elytra") && pos != null && item != null)
                Debug.log("auto_elytra","BoxCheck timeout step=%s kind=%s loaded=%s air=%s held=%d expected=%d verify=%s",
                        step,kind,mc.world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4),
                        mc.world.isAir(pos),a.count(this::matchesBox),before,stock.verifyContents.get());
            stop("operation_timeout"); return false;
        }
        if (returnToContainer) {
            if (!mc.player.canInteractWithBlockAt(pos,0) || isContainer(mc.world.getBlockState(pos)) && a.hullHit(pos) == null) {
                a.walk(pos,1); return false;
            }
            a.stopWalking(); returnToContainer = false;
        }
        switch (step) {
            case PLAN -> {
                if (!mc.player.isOnGround() || mc.player.getVelocity().horizontalLength() > 0.05) {
                    groundedTicks = 0;
                    break;
                }
                if (++groundedTicks < 4) break;
                if (a.durability() >= 98) repairing = false;
                planWithdrawal();
                if (need == null && repairing) { repair(); break; }
                wanted = need != null ? Kind.SUPPLY : storage();
                if (wanted == null) return true;
                kind = wanted;
                // Keep filling an open misc. box before starting a spare.
                int slot = wanted == Kind.MISC ? a.find(s -> usable(s,wanted) && holds(s,stack -> true)) : -1;
                if (slot < 0) slot = a.find(s -> usable(s,wanted));
                if (wanted != Kind.SUPPLY && a.find(s -> full(s,wanted)) >= 0) slot = -1;
                if (slot < 0) {
                    kind = Kind.ENDER;
                    slot = a.find(s -> s.isOf(Items.ENDER_CHEST));
                    if (slot < 0 || a.find(this::silkPick) < 0) {
                        if (wanted != Kind.SUPPLY || !enoughForRoute()) stop("ender_tools");
                        break;
                    }
                }
                plannedContainer = mc.player.getInventory().getStack(slot).copy();
                item = plannedContainer.getItem();
                if (!a.equipMatching(this::matchesPlannedContainer)) {
                    if (groundedTicks >= 12) groundedTicks = 0;
                    break;
                }
                pos = a.placeSite();
                if (pos == null) {
                    if (siteOrigin == null) siteOrigin = mc.player.getBlockPos();
                    triedSites.add(mc.player.getBlockPos());
                    walkingTo = triedSites.size() < 12 ? a.servicePosition(siteOrigin, triedSites) : null;
                    if (walkingTo == null) { stop("no_site"); break; }
                    triedSites.add(walkingTo);
                    change(Step.MOVE_SITE);
                    break;
                }
                placedName = kind == Kind.ENDER ? null : plannedContainer.getName().getString();
                packed = null;
                boxDebug = null;
                before = a.count(this::matchesBox);
                a.watch(pos);
                change(Step.PLACE);
            }
            case MOVE_SITE -> {
                if ((mc.player.getBlockPos().equals(walkingTo) && mc.player.isOnGround()) || age > 140) {
                    a.stopWalking();
                    change(Step.PLAN);
                } else a.walkInCabin(walkingTo);
            }
            case PLACE -> {
                if (owner.trip.placed != null && a.confirmed(this::isContainer)) {
                    siteOrigin = null;
                    triedSites.clear();
                    change(Step.OPEN);
                    break;
                }
                if (age < retryAt || !a.canRetryPlacement()) break;
                var hit = a.placementHit(pos);
                if (!mc.world.isAir(pos) || !a.safeContainerSite(pos) || hit == null
                        || mc.player.getBoundingBox().expand(0.25,0,0.25).intersects(new net.minecraft.util.math.Box(pos))) {
                    if (++lostSightTicks >= 6 && a.count(this::matchesBox) >= before && a.find(this::matchesPlannedContainer) >= 0) {
                        if (owner.trip.placed != null) { owner.trip.placed = null; owner.persist(); }
                        change(Step.PLAN);
                    }
                    break;
                }
                lostSightTicks = 0;
                // Reacquire the container and aim every tick, throttling only real interaction attempts.
                if (!a.equipMatching(this::matchesPlannedContainer) || !a.aimed(hit.getPos())) break;
                // Journal the first actual attempt, not a site we may never interact with.
                if (owner.trip.placed == null) {
                    owner.trip.placed = new ExpeditionLog.Placed(kind.name(),pos.getX(),pos.getY(),pos.getZ(),
                            Registries.ITEM.getId(item).toString(),before,placedName);
                    if (!owner.persist()) break;
                }
                a.watch(pos);
                if (a.interact(hit)) a.sent();
                retryAt = age+6;
            }
            case OPEN, REOPEN -> {
                if (!isContainer(mc.world.getBlockState(pos))) { stop("missing_container"); break; }
                var h = mc.player.currentScreenHandler;
                if (h != mc.player.playerScreenHandler) {
                    if (window.ready(h)) change(Step.INVENTORY);
                    break;
                }
                // A block acknowledgement can precede the window or never arrive. Keep accepting
                // a late window until the next successful click replaces the pending request.
                if (age < retryAt) break;
                // A low deck beam can obscure the center while the lower face remains visible.
                var hit = a.hullHit(pos);
                var type = kind == Kind.ENDER ? ScreenHandlerType.GENERIC_9X3 : ScreenHandlerType.SHULKER_BOX;
                if (hit != null && window.interact(a,hit,type)) {
                    if (retryAt > 0) Debug.log("auto_elytra","BoxCheck retry step=%s kind=%s age=%d",step,kind,age);
                    retryAt = age+10;
                }
            }
            case INVENTORY -> inventory();
            case BREAK -> {
                if (a.confirmed(BlockState::isAir)) { change(Step.PICKUP); break; }
                if (!isContainer(mc.world.getBlockState(pos))) break;
                int pick = a.find(kind == Kind.ENDER ? this::silkPick : s -> s.isIn(ItemTags.PICKAXES));
                if (kind == Kind.ENDER && pick < 0) { stop("ender_tools"); break; }
                var hit = a.hullHit(pos);
                if (hit != null && (pick < 0 || a.equip(pick))) a.mine(hit);
            }
            case PICKUP -> {
                if (!mc.world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)) {
                    if (kind == Kind.ENDER) enderPickup.resetWait();
                    break;
                }
                if (recovery && isContainer(mc.world.getBlockState(pos))) {
                    if (kind == Kind.ENDER) enderPickup.resetWait();
                    if (a.hullHit(pos) == null) { a.walk(pos,2); break; }
                    a.stopWalking(); recovery = false; a.watch(pos); change(Step.BREAK); break;
                }
                if (kind == Kind.ENDER) {
                    int held = a.carried(this::matchesBox);
                    if (enderPickup.received(held)) { finishPickup(); break; }
                    // A restart has no snapshot of pre-existing drops. Only look near the old site.
                    boolean following = a.pickUp(pos,this::matchesDroppedBox,recovery ? 5 : 32);
                    boolean nearby = mc.player.getBlockPos().isWithinDistance(pos,5);
                    if (enderPickup.expired(held,nearby,following)) {
                        if (held < before) owner.missingEnderChest(pos);
                        finishPickup();
                    } else if (!following && !nearby && age > 15) a.walk(pos,1);
                } else if (receivedShulker()) {
                    finishPickup();
                } else if (!a.pickUp(pos,this::matchesDroppedBox,32) && age > 15 && a.hullHit(pos) == null
                        && !mc.player.getBlockPos().isWithinDistance(pos,3)) a.walk(pos,1);
            }
        }
        return false;
    }

    private boolean receivedShulker() {
        boolean air = mc.world.isAir(pos);
        int held = a.count(this::matchesBox);
        boolean accepted = air && held >= before && a.find(s -> matchesBox(s) && matchesContents(stock,s,packed)) >= 0;
        if (Debug.enabled("auto_elytra")) {
            if (boxDebug == null) boxDebug = new ShipBoxDebug(this,false);
            boxDebug.observe(this,accepted,held,air,stock.verifyContents.get());
        }
        return accepted;
    }

    void checkLatePickup() {
        if (boxDebug != null) boxDebug.followUp(this);
    }

    private void finishPickup() {
        a.stopWalking();
        owner.trip.placed = null;
        owner.persist();
        recovery = false;
        enderPickup = null;
        if (problem != null) stop(problem);
        else change(Step.PLAN);
    }

    // A saved placement count may predate inventory changes made while disabled.
    // Only an old, unobserved placement can expire. A confirmed break needs its own receipt.
    static final class EnderPickup {
        private int expected = -1, emptyTicks;
        private boolean brokeHere;

        void beforeBreak(int held,boolean creative) {
            brokeHere = true;
            expected = creative ? 0 : held+1;
        }

        boolean received(int held) { return expected >= 0 && held >= expected; }

        void resetWait() { emptyTicks = 0; }

        boolean expired(int held,boolean nearby,boolean following) {
            if (brokeHere) return false;
            if (following && expected < 0) expected = held+1;
            if (!nearby || following) { resetWait(); return false; }
            return ++emptyTicks >= 40;
        }
    }

    boolean silkPick(ItemStack s) {
        return s.isIn(ItemTags.PICKAXES) && s.getEnchantments().getEnchantments().stream().anyMatch(e -> e.matchesKey(Enchantments.SILK_TOUCH));
    }
    boolean isContainer(BlockState state) { return state.getBlock().asItem() == item; }
    private boolean matchesPlannedContainer(ItemStack stack) {
        return ItemStack.areItemsAndComponentsEqual(plannedContainer,stack);
    }
    private boolean matchesBox(ItemStack s) {
        return s.isOf(item) && (placedName == null || placedName.equals(s.getName().getString()));
    }
    private boolean matchesDroppedBox(ItemStack s) {
        // Ground items may lack a name. Always check the name again in the player's inventory.
        return s.isOf(item) && (placedName == null || !s.contains(DataComponentTypes.CUSTOM_NAME)
                || placedName.equals(s.getName().getString()));
    }
    static boolean matchesContents(ShipStock stock,ItemStack s,List<ItemStack> packed) {
        // Some servers omit box contents in inventory updates. Resumed trips have no snapshot.
        if (!stock.verifyContents.get() || packed == null) return true;
        return sameContents(packed,boxContents(s));
    }

    static boolean sameContents(List<ItemStack> packed,List<ItemStack> actual) {
        if (packed.size() != actual.size()) return false;
        for (int i=0;i<packed.size();i++) {
            var a = packed.get(i);
            var b = actual.get(i);
            if (ItemStack.areEqual(a,b)) continue;
            if (!ItemStack.areEqual(withoutViaTags(a),withoutViaTags(b))) return false;
        }
        return true;
    }

    // Via can add bookkeeping to open-window stacks but omit it on nested items.
    // Keep the original stacks intact for inventory operations and raw diagnostics.
    private static ItemStack withoutViaTags(ItemStack stack) {
        var custom = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (custom == null) return stack;
        var data = custom.copyNbt();
        if (!data.contains("VV|original_hashes") && !data.contains("VV|custom_data")) return stack;
        data.remove("VV|original_hashes");
        data.remove("VV|custom_data");
        var copy = stack.copy();
        NbtComponent.set(DataComponentTypes.CUSTOM_DATA,copy,data);
        return copy;
    }
    static DefaultedList<ItemStack> boxContents(ItemStack s) {
        var actual = DefaultedList.ofSize(27, ItemStack.EMPTY);
        s.getOrDefault(DataComponentTypes.CONTAINER, ContainerComponent.DEFAULT).copyTo(actual);
        return actual;
    }
    private void repair() {
        var wing = mc.player.getEquippedStack(EquipmentSlot.CHEST);
        if (wing.getEnchantments().getEnchantments().stream().noneMatch(e -> e.matchesKey(Enchantments.MENDING))) {
            stop("mending"); return;
        }
        if (++repairAge > 2400) { stop("operation_timeout"); return; }
        if (age % 8 == 0) {
            var hand = a.prepare(Items.EXPERIENCE_BOTTLE);
            if (hand == null) return;
            if (!a.lookDown()) return;
            mc.interactionManager.interactItem(mc.player, hand);
        }
    }

    private void inventory() {
        var h = mc.player.currentScreenHandler;
        if (!window.ready(h)) {
            // A manual close between receiving the contents and this tick must not lose verification.
            window.reset();
            change(Step.REOPEN);
            return;
        }
        if (!ItemSwitchController.ELYTRA.acquire()) {
            age--;
            return;
        }
        if (transfer != null) {
            if (swapButton >= 0) {
                if (!ItemStack.areEqual(h.getSlot(transfer.slot()).getStack(),swappedStack) || !ItemStack.areEqual(transfer.source(),
                        h.getSlot(h.slots.size()-9+swapButton).getStack())) problem = "no_space";
                swapButton = -1;
            } else {
                int moved = transfer.confirmed(h);
                // A rejected split can leave all or just part of the requested amount at the source.
                // Only charge the observed move and retry an unchanged source from this fresh snapshot.
                if (requested > 0) {
                    if (moved > requested || moved == 0 && !ItemStack.areEqual(transfer.source(),
                            h.getSlot(transfer.slot()).getStack())) problem = "no_space";
                    remaining = Math.max(0,remaining-moved);
                } else if (moved == 0) problem = "no_space";
                else if (kind == Kind.MISC) loot.packed(transfer.source(),moved);
            }
            requested = 0;
            transfer = null;
        }
        int slot = -1;
        if (problem == null) {
            planWithdrawal();
            if (kind == Kind.CARGO) slot = first(h,27,h.slots.size(),ShipActions::looseWing);
            if (kind == Kind.CARGO && first(h,0,27,ItemStack::isEmpty) < 0) slot = -1;
            if (kind == Kind.MISC) slot = miscSlot(h,loot);
            if (kind == Kind.SUPPLY && need != null) {
                slot = first(h,0,27,s -> need.test(s) && ShipWithdrawal.capacity(h,s,false)>0);
                if (slot < 0 && first(h,0,27,need) >= 0 && !enoughForRoute()) problem = "no_space";
            }
            if (kind == Kind.ENDER) {
                var action = exchange(h,mc.player.getInventory().getSelectedSlot(),wanted,need,
                        s -> full(s,wanted),s -> usable(s,wanted));
                slot = action.slot();
                swapButton = action.swapButton();
                problem = action.problem();
                if (wanted == Kind.SUPPLY && problem != null && enoughForRoute()) problem = null;
            }
        }
        if (slot < 0) {
            if (kind != Kind.ENDER) {
                packed = DefaultedList.ofSize(27, ItemStack.EMPTY);
                for (int i = 0; i < 27; i++) packed.set(i, h.getSlot(i).getStack().copy());
            }
            close();
            a.watch(pos);
            change(Step.BREAK);
            return;
        }
        var incoming = h.getSlot(slot).getStack();
        boolean supplies = slot < 27 && swapButton < 0 && need != null && need.test(incoming);
        // The placed block must still fit in the player's inventory after this withdrawal.
        if (slot < 27 && swapButton < 0 && !supplies && ShipWithdrawal.capacity(h,incoming,kind == Kind.ENDER) < incoming.getCount()) {
            problem = "no_space";
            close(); a.watch(pos); change(Step.BREAK);
            return;
        }
        transfer = ShipTransfer.start(h,slot);
        if (supplies) {
            window.pickup = transfer;
            requested = remaining;
            int moved = ShipWithdrawal.move(mc,h,slot,remaining,kind == Kind.ENDER);
            if (!h.getCursorStack().isEmpty()) {
                interruptedByFall();
                return;
            }
            if (moved <= 0) {
                transfer = null;
                requested = 0;
                problem = "no_space";
                close(); a.watch(pos); change(Step.BREAK);
                return;
            }
            requested = moved;
        } else if (swapButton >= 0) {
            swappedStack = h.getSlot(h.slots.size()-9+swapButton).getStack().copy();
            ItemSwitchController.ELYTRA.swap(h, slot, swapButton);
        } else ItemSwitchController.ELYTRA.click(h, slot, 0, SlotActionType.QUICK_MOVE);
        close();
        change(Step.REOPEN);
    }

    static int miscSlot(ScreenHandler h, ShipLoot loot) {
        int index = loot.next(i -> h.getSlot(27+i).getStack(),
                s -> first(h,0,27,inside -> inside.isEmpty() || merges(inside,s)) >= 0);
        return index < 0 ? -1 : index+27;
    }

    record Exchange(int slot, int swapButton, String problem) {}

    static Exchange exchange(ScreenHandler h,int hotbar,Kind wanted,Predicate<ItemStack> need,
                             Predicate<ItemStack> outgoing,Predicate<ItemStack> usable) {
        if (wanted == Kind.SUPPLY && need == null) return new Exchange(-1,-1,null);
        int deposit = first(h,27,h.slots.size(),outgoing);
        if (deposit >= 0 && first(h,0,27,ItemStack::isEmpty) >= 0) return new Exchange(deposit,-1,null);
        if (deposit < 0 && first(h,27,h.slots.size(),usable) >= 0) return new Exchange(-1,-1,null);
        // Never SWAP a whole loose stack for a depleted box. Withdraw only the requested amount.
        if (wanted == Kind.SUPPLY) {
            int loose = first(h,0,27,s -> need.test(s) && ShipWithdrawal.capacity(h,s,true)>0);
            if (loose >= 0) return new Exchange(loose,-1,null);
        }
        int replacement = first(h,0,27,usable);
        if (deposit >= 0 && replacement >= 0) {
            int hotbarStart = h.slots.size()-9;
            // First put the outgoing box on the hotbar if needed. Both swaps
            // are observed through separate authoritative inventory snapshots.
            return deposit >= hotbarStart ? new Exchange(replacement,deposit-hotbarStart,null)
                    : new Exchange(deposit,hotbar,null);
        }
        if (replacement >= 0) return new Exchange(replacement,-1,null);
        if (wanted == Kind.SUPPLY && first(h,0,27,need) >= 0) return new Exchange(-1,-1,"no_space");
        return new Exchange(-1,-1,wanted == Kind.MISC ? "no_misc" : "no_stock");
    }

    private static int first(ScreenHandler h,int from,int to,Predicate<ItemStack> test) {
        for (int i=from;i<to;i++) if (test.test(h.getSlot(i).getStack())) return i;
        return -1;
    }
}
