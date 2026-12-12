package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.block.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.*;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.*;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/** One portable container on the ground at a time. Reopen after each quick-move
 * to read a fresh server inventory, even when the server accepts a predicted click silently. */
final class ShipService {
    enum Kind { SUPPLY, CARGO, ENDER }
    enum Step { PLAN, MOVE_SITE, PLACE, OPEN, INVENTORY, REOPEN, BREAK, PICKUP }
    final AutoElytra owner;
    final ShipActions a;
    final net.minecraft.client.MinecraftClient mc;
    Step step = Step.PLAN;
    Kind kind;
    BlockPos pos;
    private BlockPos siteOrigin, walkingTo;
    private final Set<BlockPos> triedSites = new HashSet<>();
    private int groundedTicks;
    private boolean returnToContainer;
    Item item;
    private ItemStack plannedContainer;
    int before, age, synced = -1, sourceSlot, sourceCount, destinationCount, repairAge;
    boolean checkTransfer, repairing, recovery;
    String problem;
    ItemStack sourceStack;
    int swapButton = -1;
    ItemStack swappedStack;
    String placedName;
    DefaultedList<ItemStack> packed;
    Predicate<ItemStack> need;

    ShipService(AutoElytra owner, ShipActions a) {
        this.owner = owner; this.a = a; mc = a.mc;
        repairing = a.durability() < owner.minDur.get();
        var old = owner.trip.placed;
        if (old != null) {
            kind = Kind.valueOf(old.kind());
            pos = new BlockPos(old.x(),old.y(),old.z());
            item = Registries.ITEM.get(net.minecraft.util.Identifier.of(old.item()));
            before = old.before();
            placedName = old.name();
            recovery = true;
            change(Step.PICKUP);
        }
    }
    void change(Step s) {
        step = s; age = 0; groundedTicks = 0;
        if (s == Step.BREAK) a.expectDrop(pos,this::matchesDroppedBox);
    }
    void stop(String key) { owner.fail(key); }
    void close() {
        if (synced >= 0 && mc.player.currentScreenHandler.syncId == synced)
            mc.player.closeHandledScreen();
        synced = -1;
    }
    void interruptedByFall() {
        close();
        if (step == Step.INVENTORY || step == Step.OPEN || step == Step.REOPEN) change(Step.REOPEN);
        returnToContainer = step == Step.REOPEN || step == Step.PLACE || step == Step.BREAK;
    }
    boolean box(ItemStack s) { return s.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock; }
    boolean cargo(ItemStack s) {
        if (!box(s)) return false;
        if (s.contains(DataComponentTypes.CUSTOM_NAME)) return s.getName().getString().contains(owner.cargoName.get());
        return !holds(s, stack -> !stack.isOf(Items.ELYTRA));
    }
    boolean supply(ItemStack s) {
        if (!box(s)) return false;
        if (s.contains(DataComponentTypes.CUSTOM_NAME)) return s.getName().getString().contains(owner.supplyName.get());
        return holds(s, stack -> food(stack) || stack.isOf(Items.FIREWORK_ROCKET)
                || stack.isOf(Items.TOTEM_OF_UNDYING) || stack.isOf(Items.EXPERIENCE_BOTTLE));
    }
    boolean room(ItemStack s) {
        int used = 0;
        for (var ignored : s.getOrDefault(DataComponentTypes.CONTAINER, ContainerComponent.DEFAULT).iterateNonEmpty()) used++;
        return used < 27;
    }
    boolean holds(ItemStack s, Predicate<ItemStack> test) {
        for (var stack : s.getOrDefault(DataComponentTypes.CONTAINER, ContainerComponent.DEFAULT).iterateNonEmpty())
            if (test.test(stack)) return true;
        return false;
    }
    static boolean food(ItemStack s) {
        return s.isOf(Items.GOLDEN_CARROT) || s.isOf(Items.BREAD) || s.isOf(Items.COOKED_BEEF) || s.isOf(Items.COOKED_PORKCHOP);
    }
    Predicate<ItemStack> shortage(boolean repairing) {
        if (a.carried(s -> s.isOf(Items.FIREWORK_ROCKET)) < owner.minRocket.get()) return s -> s.isOf(Items.FIREWORK_ROCKET);
        if (a.carried(ShipService::food) < owner.minFood.get()) return ShipService::food;
        if (a.carried(s -> s.isOf(Items.TOTEM_OF_UNDYING)) < owner.minTotem.get()) return s -> s.isOf(Items.TOTEM_OF_UNDYING);
        if (a.carried(s -> s.isOf(Items.EXPERIENCE_BOTTLE)) < Math.max(repairing ? 1 : 0,owner.minXp.get().intValue())) return s -> s.isOf(Items.EXPERIENCE_BOTTLE);
        return null;
    }

    private boolean needsCargo() {
        return a.find(ShipActions::looseWing) >= 0 || a.find(s -> cargo(s) && !room(s)) >= 0;
    }
    boolean tick() {
        age++;
        if (age > 600 && step != Step.PLAN) { stop("operation_timeout"); return false; }
        if (returnToContainer) {
            if (!mc.player.canInteractWithBlockAt(pos,0) || isContainer(mc.world.getBlockState(pos)) && a.hit(pos) == null) {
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
                need = shortage(repairing);
                if (need == null && repairing) { repair(); break; }
                if (need == null && !needsCargo()) return true;
                int slot;
                if (need != null) {
                    slot = a.find(s -> supply(s) && holds(s, need));
                    kind = Kind.SUPPLY;
                } else {
                    slot = a.find(s -> cargo(s) && room(s));
                    kind = Kind.CARGO;
                    if (a.find(ShipActions::looseWing) < 0) slot = -1;
                }
                if (slot < 0) {
                    kind = Kind.ENDER;
                    slot = a.find(s -> s.isOf(Items.ENDER_CHEST));
                    if (slot < 0 || a.find(this::silkPick) < 0) { stop("ender_tools"); break; }
                }
                plannedContainer = mc.player.getInventory().getStack(slot).copy();
                item = plannedContainer.getItem();
                if (!a.equipMatching(this::matchesPlannedContainer)) break;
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
                before = a.count(this::matchesBox);
                owner.trip.placed = new ExpeditionLog.Placed(kind.name(),pos.getX(),pos.getY(),pos.getZ(),Registries.ITEM.getId(item).toString(),before,placedName);
                owner.persist();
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
                if (a.confirmed(this::isContainer)) {
                    siteOrigin = null;
                    triedSites.clear();
                    change(Step.OPEN);
                    break;
                }
                if (age % 20 == 1 && mc.world.isAir(pos) && a.canRetryPlacement()) {
                    if (!a.safeContainerSite(pos) || mc.player.getBoundingBox().expand(0.25,0,0.25).intersects(new net.minecraft.util.math.Box(pos))) {
                        if (a.count(this::matchesBox) >= before) {
                            owner.trip.placed = null; owner.persist(); change(Step.PLAN);
                        }
                        break;
                    }
                    if (!a.equipMatching(this::matchesPlannedContainer)) break;
                    var hit = a.placementHit(pos);
                    if (hit != null && a.click(hit)) a.sent();
                }
            }
            case OPEN, REOPEN -> {
                if (!isContainer(mc.world.getBlockState(pos))) { stop("missing_container"); break; }
                var h = mc.player.currentScreenHandler;
                if (h != mc.player.playerScreenHandler) {
                    if (correctScreen(h) && h.syncId == synced) change(Step.INVENTORY);
                    break;
                }
                if (age % 10 == 2) {
                    var hit = a.hit(pos);
                    if (hit != null) a.click(hit);
                }
            }
            case INVENTORY -> inventory();
            case BREAK -> {
                if (a.confirmed(BlockState::isAir)) { change(Step.PICKUP); break; }
                if (!isContainer(mc.world.getBlockState(pos))) break;
                int pick = a.find(kind == Kind.ENDER ? this::silkPick : s -> s.isIn(ItemTags.PICKAXES));
                if (kind == Kind.ENDER && pick < 0) { stop("ender_tools"); break; }
                if (pick < 0 || a.equip(pick)) a.mine(pos);
            }
            case PICKUP -> {
                if (!mc.world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)) break;
                if (recovery && isContainer(mc.world.getBlockState(pos))) {
                    if (a.hit(pos) == null) { a.walk(pos,2); break; }
                    a.stopWalking(); recovery = false; a.watch(pos); change(Step.BREAK); break;
                }
                if (mc.world.isAir(pos) && a.count(this::matchesBox) >= before && a.find(this::matchesContents) >= 0) {
                    a.stopWalking(); owner.trip.placed = null; owner.persist(); recovery = false;
                    if (problem != null) stop(problem);
                    else change(Step.PLAN);
                } else if (!a.pickUp(pos,this::matchesDroppedBox) && age > 15 && a.hit(pos) == null
                        && !mc.player.getBlockPos().isWithinDistance(pos,3)) a.walk(pos,1);
            }
        }
        return false;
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
        // Equipment sent for a ground item can omit the container or name. Its inventory receipt is checked in full.
        return s.isOf(item) && (placedName == null || !s.contains(DataComponentTypes.CUSTOM_NAME)
                || placedName.equals(s.getName().getString()));
    }
    private boolean matchesContents(ItemStack s) {
        if (!matchesBox(s)) return false;
        if (packed == null) return true;
        var actual = DefaultedList.ofSize(27, ItemStack.EMPTY);
        s.getOrDefault(DataComponentTypes.CONTAINER, ContainerComponent.DEFAULT).copyTo(actual);
        return ItemStack.stacksEqual(packed, actual);
    }
    boolean correctScreen(ScreenHandler h) {
        return kind == Kind.ENDER ? h instanceof GenericContainerScreenHandler g && g.getRows() == 3
                : h instanceof ShulkerBoxScreenHandler;
    }
    void received(int id) {
        if ((step == Step.OPEN || step == Step.REOPEN) && mc.player.currentScreenHandler.syncId == id
                && correctScreen(mc.player.currentScreenHandler)) synced = id;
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
            mc.player.setPitch(90);
            mc.interactionManager.interactItem(mc.player, hand);
        }
    }

    private void inventory() {
        var h = mc.player.currentScreenHandler;
        if (!correctScreen(h) || h.syncId != synced) { stop("missing_container"); return; }
        if (checkTransfer) {
            var now = h.getSlot(sourceSlot).getStack();
            if (swapButton >= 0) {
                if (!ItemStack.areEqual(now,swappedStack) || !ItemStack.areEqual(sourceStack,
                        h.getSlot(h.slots.size()-9+swapButton).getStack())) problem = "no_space";
                swapButton = -1;
            } else {
                int left = ItemStack.areItemsAndComponentsEqual(now, sourceStack) ? now.getCount() : 0;
                int moved = sourceCount - left;
                if (moved <= 0 || destinationTotal(h) - destinationCount < moved) problem = "no_space";
            }
            checkTransfer = false;
        }
        int slot = -1;
        if (problem == null) {
            need = shortage(repairing);
            if (kind == Kind.CARGO) slot = first(h,27,h.slots.size(),ShipActions::looseWing);
            if (kind == Kind.CARGO && first(h,0,27,ItemStack::isEmpty) < 0) slot = -1;
            if (kind == Kind.SUPPLY && need != null) slot = first(h,0,27,need);
            if (kind == Kind.ENDER) slot = exchange(h);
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
        // The placed block must still fit in the player's inventory after this withdrawal.
        if (slot < 27 && swapButton < 0 && !spaceAfterWithdrawal(h.getSlot(slot).getStack())) {
            problem = "no_space";
            close(); a.watch(pos); change(Step.BREAK);
            return;
        }
        sourceSlot = slot;
        sourceStack = h.getSlot(slot).getStack().copy();
        sourceCount = sourceStack.getCount();
        destinationCount = destinationTotal(h);
        checkTransfer = true;
        if (swapButton >= 0) {
            swappedStack = h.getSlot(h.slots.size()-9+swapButton).getStack().copy();
            mc.interactionManager.clickSlot(h.syncId, slot, swapButton, SlotActionType.SWAP, mc.player);
        } else mc.interactionManager.clickSlot(h.syncId, slot, 0, SlotActionType.QUICK_MOVE, mc.player);
        close();
        change(Step.REOPEN);
    }

    private int destinationTotal(ScreenHandler h) {
        int from = sourceSlot < 27 ? 27 : 0;
        int end = sourceSlot < 27 ? h.slots.size() : 27;
        int total = 0;
        for (int i = from; i < end; i++) {
            var stack = h.getSlot(i).getStack();
            if (ItemStack.areItemsAndComponentsEqual(stack, sourceStack)) total += stack.getCount();
        }
        return total;
    }

    private int exchange(ScreenHandler h) {
        int deposit = first(h,27,h.slots.size(),s -> cargo(s) && !room(s)
                || supply(s) && need != null && !holds(s,need));
        if (deposit >= 0 && first(h,0,27,ItemStack::isEmpty) >= 0) return deposit;
        if (deposit >= 0) {
            int replacement = need == null ? first(h,0,27,s -> cargo(s) && room(s))
                    : first(h,0,27,s -> supply(s) && holds(s,need) || need.test(s));
            if (replacement >= 0) {
                int hotbarStart = h.slots.size()-9;
                // First put the outgoing box on the hotbar if needed. Both swaps
                // are observed through separate authoritative inventory snapshots.
                swapButton = deposit >= hotbarStart ? deposit-hotbarStart : mc.player.getInventory().getSelectedSlot();
                return deposit >= hotbarStart ? replacement : deposit;
            }
        }
        if (need != null && a.find(s -> supply(s) && holds(s,need)) < 0) {
            int take = first(h,0,27,need);
            if (take < 0) take = first(h,0,27,s -> supply(s) && holds(s,need));
            if (take < 0) problem = "no_stock";
            return take;
        }
        if (need == null && a.find(s -> cargo(s) && room(s)) < 0) {
            int take = first(h,0,27,s -> cargo(s) && room(s));
            if (take < 0) problem = "no_stock";
            return take;
        }
        if (deposit >= 0) problem = "no_space";
        return -1;
    }

    private boolean spaceAfterWithdrawal(ItemStack incoming) {
        int empty = 0, canMerge = 0;
        boolean canStackChest = false;
        for (int i = 0; i < 36; i++) {
            var s = mc.player.getInventory().getStack(i);
            if (s.isEmpty()) empty++;
            else if (ItemStack.areItemsAndComponentsEqual(s, incoming)) canMerge += s.getMaxCount() - s.getCount();
            else if (kind == Kind.ENDER && s.isOf(Items.ENDER_CHEST) && s.getCount() < s.getMaxCount())
                canStackChest = true;
        }
        int required = incoming.getCount() > canMerge ? 1 : 0;
        return empty >= required + (canStackChest ? 0 : 1);
    }

    private int first(ScreenHandler h,int from,int to,Predicate<ItemStack> test) {
        for (int i=from;i<to;i++) if (test.test(h.getSlot(i).getStack())) return i;
        return -1;
    }
}
