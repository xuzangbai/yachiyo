package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationSource;
import baritone.api.BaritoneAPI;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalComposite;
import baritone.api.pathing.goals.GoalNear;
import dev.yachiyoc.combat.GhostHand;
import dev.yachiyoc.mixin.ClientPlayerInteractionManagerAccessor;
import dev.yachiyoc.mixin.ClientWorldAccessor;
import dev.yachiyoc.mixin.LocalFireworkAccess;
import dev.yachiyoc.module.impl.combat.PacketMine;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import dev.yachiyoc.net.ServerMovementState;
import dev.yachiyoc.platform.Debug;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.item.*;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.Heightmap;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.chunk.ChunkStatus;
import org.lwjgl.glfw.GLFW;

import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

final class ShipActions {
    final MinecraftClient mc;
    final ShipStock stock;
    private final RocketBoostTimer rocketTimer = new RocketBoostTimer();
    private final ShipCursor cursor = new ShipCursor();
    private ShipWindow closing;
    private int swapDelay;
    private double cursorX, cursorY;
    private FireworkRocketEntity activeRocket;
    private Goal ownGoal;
    private Predicate<Entity> pickupFilter;
    private ItemEntity pickupEntity;
    private Vec3d pickupProgress;
    private BlockPos pickupGoalCell;
    private int pickupStillTicks;
    private boolean approachDrop;
    private final Map<UUID,Integer> existingDrops = new HashMap<>();
    private boolean hasPickupApi = true;
    private boolean restoreBreaking, restorePlacing;
    private int retryPath;
    private BlockPos pending;
    private int actionSequence = -1, acknowledged = -1;
    private BlockState reported;
    private PacketMine packetMiner;
    boolean minedThisTick;

    ShipActions(MinecraftClient mc,ShipStock stock) { this.mc = mc; this.stock = stock; }

    void sneak(boolean pressed) {
        var key = mc.options.sneakKey;
        // In toggle mode each press flips the state and releases are ignored.
        if (key.isPressed() != pressed) key.setPressed(pressed || mc.options.getSneakToggled().getValue());
    }

    void walk(BlockPos pos, int radius) {
        restorePathSettings();
        stopPickup();
        setWalkGoal(pos,radius);
    }

    void walkInCabin(BlockPos pos) {
        walkInCabin(new GoalBlock(pos));
    }

    void walkToAny(List<BlockPos> sites, boolean protectedPath) {
        var goal = new GoalComposite(sites.stream().map(GoalBlock::new).toArray(Goal[]::new));
        if (protectedPath) walkInCabin(goal);
        else {
            restorePathSettings();
            stopPickup();
            setWalkGoal(goal);
        }
    }

    private void walkInCabin(Goal goal) {
        // The shortest unprotected path can break the block holding the treasure frame.
        var breaking = BaritoneAPI.getSettings().allowBreak;
        if (breaking.value) { breaking.value = false; restoreBreaking = true; }
        var placing = BaritoneAPI.getSettings().allowPlace;
        if (placing.value) { placing.value = false; restorePlacing = true; }
        stopPickup(); setWalkGoal(goal);
    }

    private void restorePathSettings() {
        if (restorePlacing) { BaritoneAPI.getSettings().allowPlace.value = true; restorePlacing = false; }
        if (restoreBreaking) { BaritoneAPI.getSettings().allowBreak.value = true; restoreBreaking = false; }
    }

    private void setWalkGoal(BlockPos pos, int radius) {
        setWalkGoal(radius == 0 ? new GoalBlock(pos) : new GoalNear(pos, radius));
    }

    private void setWalkGoal(Goal goal) {
        var process = BaritoneAPI.getProvider().getPrimaryBaritone().getCustomGoalProcess();
        if (goal.equals(ownGoal) && (process.isActive() || retryPath-- > 0)) return;
        process.setGoalAndPath(goal);
        ownGoal = goal;
        retryPath = 30;
    }

    void stopWalking() {
        restorePathSettings();
        stopPickup();
        if (ownGoal == null) return;
        var bot = BaritoneAPI.getProvider().getPrimaryBaritone();
        if (ownGoal.equals(bot.getCustomGoalProcess().getGoal()))
            bot.getPathingBehavior().cancelEverything();
        ownGoal = null;
    }

    void expectDrop(BlockPos origin, Predicate<ItemStack> matches) {
        existingDrops.clear();
        for (var drop : mc.world.getEntitiesByClass(ItemEntity.class,new Box(origin).expand(32), e -> matches.test(e.getStack())))
            existingDrops.put(drop.getUuid(),drop.getStack().getCount());
    }

    ItemEntity newDrop(BlockPos origin, Predicate<ItemStack> matches) {
        return newDrop(origin,matches,32);
    }

    private ItemEntity newDrop(BlockPos origin, Predicate<ItemStack> matches,int radius) {
        ItemEntity nearest = null;
        double best = Double.MAX_VALUE;
        for (ItemEntity drop : mc.world.getEntitiesByClass(ItemEntity.class,new Box(origin).expand(radius),
                e -> e.isAlive() && e.getStack().getCount() > existingDrops.getOrDefault(e.getUuid(),0)
                        && matches.test(e.getStack()))) {
            double distance = drop.squaredDistanceTo(origin.toCenterPos());
            if (distance < best) { nearest = drop; best = distance; }
        }
        return nearest;
    }

    boolean pickUp(BlockPos origin, Predicate<ItemStack> matches,int radius) {
        if (pickupEntity == null || !pickupEntity.isAlive() || !matches.test(pickupEntity.getStack())) {
            stopPickup();
            ItemEntity nearest = newDrop(origin,matches,radius);
            if (nearest == null) return false;
            stopWalking();
            pickupEntity = nearest;
        }
        followDrop(pickupEntity);
        return true;
    }

    void followDrop(ItemEntity drop) {
        if (pickupEntity != drop) { stopWalking(); pickupEntity = drop; }
        Vec3d here = mc.player.getEntityPos();
        if (pickupProgress == null || here.squaredDistanceTo(pickupProgress) > 0.25) {
            pickupProgress = here;
            pickupStillTicks = 0;
        }
        if (++pickupStillTicks >= 50 || !hasPickupApi) approachDrop = true;
        if (approachDrop) {
            cancelFollow();
            BlockPos cell = pickupEntity.getBlockPos();
            if (!cell.equals(pickupGoalCell) || ownGoal == null) {
                var goals = new ArrayList<Goal>();
                goals.add(new GoalBlock(cell));
                // A box can land on a railing or a slab whose exact cell is unwalkable.
                // Include supported positions where the player's pickup volume touches this drop.
                for (BlockPos at : BlockPos.iterate(cell.add(-1,-2,-1),cell.add(1,1,1))) {
                    if (at.equals(cell) || !clearSpace(at)) continue;
                    Box body = mc.player.getBoundingBox().offset(at.toBottomCenterPos().subtract(here));
                    if (body.expand(1,0.5,1).intersects(pickupEntity.getBoundingBox())) goals.add(new GoalBlock(at));
                }
                pickupGoalCell = cell;
                setWalkGoal(new GoalComposite(goals.toArray(Goal[]::new)));
            } else setWalkGoal(ownGoal);
            return;
        }
        var process = BaritoneAPI.getProvider().getPrimaryBaritone().getFollowProcess();
        if (pickupFilter == null || process.currentFilter() != pickupFilter) {
            ItemEntity target = pickupEntity;
            try {
                process.pickup(s -> target.isAlive() && target.getStack() == s);
                pickupFilter = process.currentFilter();
            } catch (NoSuchMethodError vanillaBaritone) {
                // The upstream API has follow(), but only the Meteor fork exposes pickup().
                hasPickupApi = false;
                setWalkGoal(target.getBlockPos(),0);
            }
        }
    }

    private void cancelFollow() {
        if (pickupFilter != null) {
            var process = BaritoneAPI.getProvider().getPrimaryBaritone().getFollowProcess();
            if (process.currentFilter() == pickupFilter) process.cancel();
        }
        pickupFilter = null;
    }

    private void stopPickup() {
        cancelFollow();
        pickupEntity = null;
        pickupProgress = null;
        pickupGoalCell = null;
        pickupStillTicks = 0;
        approachDrop = false;
    }

    boolean hull(BlockPos pos) {
        var state = mc.world.getBlockState(pos);
        return state.isOf(Blocks.PURPUR_BLOCK) || state.isOf(Blocks.PURPUR_PILLAR)
                || state.isOf(Blocks.PURPUR_STAIRS) || state.isOf(Blocks.PURPUR_SLAB) || state.isOf(Blocks.END_ROD);
    }

    Vec3d visiblePoint(Entity entity) {
        if (!mc.player.canInteractWithEntity(entity,0)) return null;
        Box b = entity.getBoundingBox();
        // Above the horizontal end rod, the upper corners of the frame can be visible while its center is hidden.
        for (double y : new double[]{0.88,0.5}) for (double x : new double[]{0.5,0.12,0.88}) for (double z : new double[]{0.5,0.12,0.88}) {
            Vec3d point = new Vec3d(MathHelper.lerp(x,b.minX,b.maxX),MathHelper.lerp(y,b.minY,b.maxY),MathHelper.lerp(z,b.minZ,b.maxZ));
            if (point.squaredDistanceTo(mc.player.getEyePos()) > MathHelper.square(mc.player.getEntityInteractionRange())) continue;
            if (mc.world.raycast(new RaycastContext(mc.player.getEyePos(),point,RaycastContext.ShapeType.OUTLINE,
                    RaycastContext.FluidHandling.NONE,mc.player)).getType() == HitResult.Type.MISS) return point;
        }
        return null;
    }

    int find(Predicate<ItemStack> test) {
        for (int i = 0; i < 36; i++) if (test.test(mc.player.getInventory().getStack(i))) return i;
        return -1;
    }

    int count(Predicate<ItemStack> test) {
        int result = 0;
        for (int i = 0; i < 36; i++) {
            var s = mc.player.getInventory().getStack(i);
            if (test.test(s)) result += s.getCount();
        }
        return result;
    }

    int carried(Predicate<ItemStack> test) {
        var offhand = mc.player.getOffHandStack();
        return count(test) + (test.test(offhand) ? offhand.getCount() : 0);
    }

    // Picking up a stack in the player inventory must not divert the flight to a supply island.
    // These items count towards the threshold only, never as usable rockets or collected loot.
    static int inTransit(PlayerScreenHandler inventory,Predicate<ItemStack> test) {
        var cursor = inventory.getCursorStack();
        int count = test.test(cursor) ? cursor.getCount() : 0;
        var grid = inventory.getCraftingInput();
        for (int i=0; i<grid.size(); i++) {
            var stack = grid.getStack(i);
            if (test.test(stack)) count += stack.getCount();
        }
        return count;
    }

    int supplies(Predicate<ItemStack> test) {
        return carried(test) + inTransit(mc.player.playerScreenHandler,test);
    }

    void updateRocketBoost() {
        if (activeRocket == null || activeRocket.isRemoved()) {
            activeRocket = null;
            if (!mc.player.isGliding()) return;
            var nearby = mc.world.getEntitiesByClass(FireworkRocketEntity.class, mc.player.getBoundingBox().expand(8),
                    rocket -> !rocket.isRemoved() && rocket.getDataTracker().get(LocalFireworkAccess.yachiyoc$shooterEntityId())
                            .orElse(-1) == mc.player.getId());
            if (nearby.isEmpty()) return;
            activeRocket = nearby.getFirst();
        }
        rocketTimer.observeActive(mc.player.age);
    }

    boolean rocketActive() { return !rocketTimer.ready(mc.player.age, 0); }

    boolean openWings() {
        // The same eligibility check and command as an airborne jump press.
        if (mc.player.isClimbing() || !mc.player.checkGliding()) return false;
        mc.player.networkHandler.sendPacket(new ClientCommandC2SPacket(mc.player,ClientCommandC2SPacket.Mode.START_FALL_FLYING));
        return true;
    }

    private int readyRocketSlot(double intervalSeconds) {
        if (!rocketTimer.ready(mc.player.age,intervalSeconds)) return -1;
        return useSlot(stack -> stack.isOf(Items.FIREWORK_ROCKET));
    }

    boolean rocketAvailable(double intervalSeconds) {
        return readyRocketSlot(intervalSeconds) >= 0;
    }

    boolean prepareLaunchRocket(double intervalSeconds) {
        int slot = readyRocketSlot(intervalSeconds);
        if (slot < 0) return false;
        if (slot == PlayerInventory.OFF_HAND_SLOT || PlayerInventory.isValidHotbarIndex(slot)) return true;
        // A backpack swap costs a tick. Finish it on the ground so we can boost on the first glide tick.
        equip(slot);
        return false;
    }

    void boost(double intervalSeconds) {
        if (!mc.player.isGliding() || !rocketTimer.ready(mc.player.age, intervalSeconds)) return;
        Hand hand = prepare(Items.FIREWORK_ROCKET);
        if (hand == null) return;
        var stack = mc.player.getStackInHand(hand);
        if (mc.player.getItemCooldownManager().isCoolingDown(stack)) return;
        var fireworks = stack.get(DataComponentTypes.FIREWORKS);
        if (!mc.interactionManager.interactItem(mc.player, hand).isAccepted()) return;
        var entry = mc.player.networkHandler.getPlayerListEntry(mc.player.getUuid());
        int duration = fireworks == null ? 0 : fireworks.flightDuration();
        int latency = entry == null ? 0 : entry.getLatency();
        rocketTimer.launched(mc.player.age,duration,latency);
        Debug.log("auto_elytra","Rocket use tick=%s hand=%s slot=%s flight=%s latency=%sms",
                mc.player.age,hand,mc.player.getInventory().getSelectedSlot(),duration,latency);
    }

    private ScreenHandler equipmentHandler() {
        // Creative tabs contain display stacks. Vanilla swaps real items through the parent inventory.
        var player = mc.player;
        return player.currentScreenHandler instanceof CreativeInventoryScreen.CreativeScreenHandler
                ? player.playerScreenHandler : player.currentScreenHandler;
    }

    void closeWhenEmpty(ShipWindow window) {
        var h = mc.player.currentScreenHandler;
        if (window.owns(h) && !h.getCursorStack().isEmpty()) closing = window;
        else window.close(mc);
    }

    boolean cursorFull() { return cursor.blocked(equipmentHandler()); }

    private boolean draggingItem() {
        // Handled screens consume mouse events before vanilla updates its gameplay button state.
        boolean moved = cursorX != mc.mouse.getX() || cursorY != mc.mouse.getY();
        cursorX = mc.mouse.getX();
        cursorY = mc.mouse.getY();
        long window = mc.getWindow().getHandle();
        return moved || GLFW.glfwGetMouseButton(window,GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetMouseButton(window,GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetMouseButton(window,GLFW.GLFW_MOUSE_BUTTON_MIDDLE) == GLFW.GLFW_PRESS;
    }

    boolean recoverCursor(ShipService service, ShipChests chests) {
        if (swapDelay > 0) swapDelay--;
        var h = equipmentHandler();
        var inventory = mc.player.playerScreenHandler;
        if (closing != null && (!closing.owns(h) || h.getCursorStack().isEmpty())) {
            closing.close(mc);
            closing = null;
            return false;
        }
        var window = closing != null ? closing
                : service != null && service.window.owns(h) ? service.window
                : chests != null && chests.window.owns(h) ? chests.window : null;
        if (window != null && h.getCursorStack().isEmpty() && !inventory.getCursorStack().isEmpty()) {
            // An inventory visible behind our hidden window received a late correction.
            window.close(mc);
            return false;
        }
        boolean visible = mc.currentScreen instanceof HandledScreen<?>;
        boolean busy = !h.getCursorStack().isEmpty() && (visible && draggingItem() || GhostHand.silentBusy(mc.player));
        return cursor.recover(mc.player.getInventory(),inventory,h,window,visible && mc.player.isOnGround(),
                busy,slot -> {
                    swapDelay = 1;
                    inventoryClick(h,slot,0,SlotActionType.PICKUP);
                });
    }

    private void inventoryClick(ScreenHandler h, int slot, int button, SlotActionType type) {
        if (h != equipmentHandler()) return;
        if (h != mc.player.currentScreenHandler) {
            h.onSlotClick(slot,button,type,mc.player);
            h.sendContentUpdates(); // CreativeInventoryListener synchronizes both changed slots.
        } else mc.interactionManager.clickSlot(h.syncId,slot,button,type,mc.player);
    }

    static int useSlot(PlayerInventory inv,ScreenHandler handler,Item item) {
        return useSlot(inv,handler,s -> s.isOf(item),false);
    }

    private int useSlot(Predicate<ItemStack> matches) {
        var h = equipmentHandler();
        return useSlot(mc.player.getInventory(),h,matches,cursor.blocked(h));
    }

    static int useSlot(PlayerInventory inv,ScreenHandler handler,Predicate<ItemStack> matches,boolean keepCursor) {
        if (matches.test(inv.getStack(PlayerInventory.OFF_HAND_SLOT))) return PlayerInventory.OFF_HAND_SLOT;
        if (matches.test(inv.getSelectedStack())) return inv.getSelectedSlot();
        for (int i=0; i<PlayerInventory.MAIN_SIZE; i++) {
            if (matches.test(inv.getStack(i)) && (PlayerInventory.isValidHotbarIndex(i) || swapSlot(inv,handler,i,keepCursor) >= 0))
                return i;
        }
        return -1;
    }

    static int swapSlot(PlayerInventory inv,ScreenHandler handler,int slot) {
        return swapSlot(inv,handler,slot,false);
    }

    private static int swapSlot(PlayerInventory inv,ScreenHandler handler,int slot,boolean keepCursor) {
        if (slot < 0 || slot >= PlayerInventory.MAIN_SIZE) return -1;
        var wanted = inv.getStack(slot);
        if (!handler.getCursorStack().isEmpty()
                && (!keepCursor || !wanted.isOf(Items.FIREWORK_ROCKET) && !usableWing(wanted))) return -1;
        int source = handler.getSlotIndex(inv,slot).orElse(-1);
        int target = handler.getSlotIndex(inv,inv.getSelectedSlot()).orElse(-1);
        if (source < 0 || target < 0) return -1;
        // A number-key SWAP leaves a stranded cursor untouched. Both stacks must fit without overflow.
        var from = handler.getSlot(source);
        var to = handler.getSlot(target);
        var held = to.getStack();
        if (!from.isEnabled() || !to.isEnabled() || !held.isEmpty()
                && (!from.canInsert(held) || from.getMaxItemCount(held) < held.getCount())) return -1;
        return to.canInsert(wanted) && to.getMaxItemCount(wanted) >= wanted.getCount() ? source : -1;
    }

    static boolean usableWing(ItemStack stack) {
        return stack.isOf(Items.ELYTRA) && LivingEntity.canGlideWith(stack,EquipmentSlot.CHEST);
    }

    Hand prepareWing() { return prepare(ShipActions::usableWing); }

    Hand prepare(Item item) { return prepare(stack -> stack.isOf(item)); }

    private Hand prepare(Predicate<ItemStack> matches) {
        int slot = useSlot(matches);
        if (slot == PlayerInventory.OFF_HAND_SLOT) return matches.test(mc.player.getOffHandStack()) ? Hand.OFF_HAND : null;
        if (!equip(slot) || !matches.test(mc.player.getMainHandStack())) return null;
        // Other modules can send a hotbar change without updating vanilla's cached slot.
        // Make interactItem synchronize even if the local hand already holds the rocket.
        ((ClientPlayerInteractionManagerAccessor)mc.interactionManager).yachiyoc$setLastSelectedSlot(-1);
        return Hand.MAIN_HAND;
    }

    boolean equip(int slot) {
        if (slot < 0 || slot >= PlayerInventory.MAIN_SIZE) return false;
        var inv = mc.player.getInventory();
        var wanted = inv.getStack(slot);
        if (wanted.isEmpty()) return false;
        if (PlayerInventory.isValidHotbarIndex(slot)) {
            inv.setSelectedSlot(slot);
            return inv.getSelectedSlot() == slot && ItemStack.areEqual(wanted,mc.player.getMainHandStack());
        }
        var handler = equipmentHandler();
        int source = swapSlot(inv,handler,slot,cursor.blocked(handler));
        if (source < 0 || swapDelay > 0 || GhostHand.silentBusy(mc.player)) return false;
        swapDelay = 4;
        inventoryClick(handler,source,inv.getSelectedSlot(),SlotActionType.SWAP);
        return false; // observe the new hotbar contents before using the item
    }

    boolean equipMatching(Predicate<ItemStack> matches) {
        if (equipmentHandler() != mc.player.playerScreenHandler || !mc.player.playerScreenHandler.getCursorStack().isEmpty()
                || GhostHand.silentBusy(mc.player)) return false;
        if (matches.test(mc.player.getMainHandStack())) return true;
        if (!equip(find(matches)) || !matches.test(mc.player.getMainHandStack())) return false;
        // A direct hotbar switch by another module can leave vanilla's cached
        // slot pointing at our block. Let interactBlock sync the selection again.
        ((ClientPlayerInteractionManagerAccessor)mc.interactionManager).yachiyoc$setLastSelectedSlot(-1);
        return true;
    }

    Block supportBlock(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof BlockItem item && stock.supports(stack)
                ? item.getBlock() : null;
    }

    boolean needsBlocks() {
        return stock.needsBlocks(test -> count(test) + inTransit(mc.player.playerScreenHandler,test));
    }

    Block findSupport() {
        int slot = find(stack -> supportBlock(stack) != null);
        return slot < 0 ? null : supportBlock(mc.player.getInventory().getStack(slot));
    }

    static boolean looseWing(ItemStack s) {
        return s.isOf(Items.ELYTRA) && !s.hasEnchantments() && !s.contains(DataComponentTypes.CUSTOM_NAME);
    }

    double durability() {
        var wing = mc.player.getEquippedStack(EquipmentSlot.CHEST);
        return wing.isOf(Items.ELYTRA) ? 100.0 * (wing.getMaxDamage() - wing.getDamage()) / wing.getMaxDamage() : 0;
    }

    float yawTo(Vec3d point) {
        var delta = point.subtract(mc.player.getEyePos());
        return (float)Math.toDegrees(Math.atan2(-delta.x, delta.z));
    }

    float pitchTo(Vec3d point) {
        var delta = point.subtract(mc.player.getEyePos());
        return (float)-Math.toDegrees(Math.atan2(delta.y, delta.horizontalLength()));
    }

    boolean face(Vec3d point) {
        return RotationManager.look(RotationSource.AUTO_ELYTRA, mc.player, yawTo(point), pitchTo(point));
    }

    boolean yaw(Vec3d point) {
        return RotationManager.look(RotationSource.AUTO_ELYTRA, mc.player, yawTo(point), mc.player.getPitch());
    }

    boolean lookDown() {
        return RotationManager.look(RotationSource.AUTO_ELYTRA, mc.player, mc.player.getYaw(), 90);
    }

    BlockHitResult hit(BlockPos pos) {
        var shape = mc.world.getBlockState(pos).getOutlineShape(mc.world, pos);
        if (shape.isEmpty() || !mc.player.canInteractWithBlockAt(pos,0)) return null;
        return hitAt(pos,shape.getBoundingBox().offset(pos).getCenter());
    }

    BlockHitResult hullHit(BlockPos pos) {
        var center = hit(pos);
        if (center!=null || !mc.player.canInteractWithBlockAt(pos,0)) return center;
        var shape = mc.world.getBlockState(pos).getOutlineShape(mc.world,pos);
        return exposedFace(pos,shape,point -> hitAt(pos,point));
    }

    // A stair, beam or the lip of the cut can hide the center but leave a face exposed.
    static BlockHitResult exposedFace(BlockPos pos,VoxelShape shape,Function<Vec3d,BlockHitResult> visible) {
        for (Box box : shape.getBoundingBoxes()) {
            Vec3d middle=box.offset(pos).getCenter();
            for (Direction d : Direction.values()) {
                var point=middle.add(.48*d.getOffsetX()*box.getLengthX(),
                        .48*d.getOffsetY()*box.getLengthY(),.48*d.getOffsetZ()*box.getLengthZ());
                var hit=visible.apply(point);
                if (hit!=null) return hit;
            }
        }
        return null;
    }

    private BlockHitResult hitAt(BlockPos pos, Vec3d point) {
        var result = mc.world.raycast(new RaycastContext(mc.player.getEyePos(), point,
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, mc.player));
        return result.getType() == HitResult.Type.BLOCK && result.getBlockPos().equals(pos) ? result : null;
    }

    BlockPos surface(int x, int z) {
        if (!mc.world.getChunkManager().isChunkLoaded(x >> 4, z >> 4)) return null;
        int y = mc.world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z) - 1;
        return y < mc.world.getBottomY() ? null : new BlockPos(x, y, z);
    }

    static BlockPos treasureRoom(BlockPos head, BlockState state) {
        return state.isOf(Blocks.DRAGON_WALL_HEAD)
                ? head.offset(state.get(WallSkullBlock.FACING).getOpposite(),7).down(3) : head;
    }

    // Outside the waypoint search, avoid diverting to decorative heads unrelated to a ship.
    private boolean shipStructure(BlockPos head, BlockState state) {
        if (!state.isOf(Blocks.DRAGON_WALL_HEAD)) return hull(head.down());
        var mount = head.offset(state.get(WallSkullBlock.FACING).getOpposite());
        var ridge = treasureRoom(head,state).up(5);
        return hull(mount) || hull(ridge);
    }

    List<ShipRoute.Point> shipHeads(BlockPos waypoint, int radius, boolean requireShip) {
        var found = new ArrayList<ShipRoute.Point>();
        for (int cx = (waypoint.getX()-radius)>>4; cx <= (waypoint.getX()+radius)>>4; cx++) {
            for (int cz = (waypoint.getZ()-radius)>>4; cz <= (waypoint.getZ()+radius)>>4; cz++) {
                var chunk = mc.world.getChunkManager().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                var sections = chunk.getSectionArray();
                for (int section = 0; section < sections.length; section++) {
                    var data = sections[section];
                    if (data.isEmpty() || !data.hasAny(ShipActions::isDragonHead)) continue;
                    int bottom = (section + mc.world.getBottomSectionCoord()) << 4;
                    for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                        var state = data.getBlockState(x,y,z);
                        if (!isDragonHead(state)) continue;
                        BlockPos pos = new BlockPos((cx<<4)+x, bottom+y, (cz<<4)+z);
                        if (Math.abs(pos.getX()-waypoint.getX()) > radius || Math.abs(pos.getZ()-waypoint.getZ()) > radius) continue;
                        if (!requireShip || shipStructure(pos,state))
                            found.add(new ShipRoute.Point(pos.getX(),pos.getY(),pos.getZ()));
                    }
                }
            }
        }
        return found;
    }

    static boolean isDragonHead(BlockState state) {
        return state.isOf(Blocks.DRAGON_HEAD) || state.isOf(Blocks.DRAGON_WALL_HEAD);
    }

    record Bow(BlockPos head, Direction aft) {
        BlockPos room() { return head.offset(aft,7).down(3); }
    }

    // The head itself is gone. A journal entry survives a restart. Without one,
    // require the vanilla mount, roof ridge and both treasure chests in one orientation.
    Bow serviceBow(ExpeditionLog.Trip trip) {
        if (!mc.player.isOnGround()) return null;
        var feet = mc.player.getSteppingPos().up();
        if (!mc.world.isAir(feet)) return null;
        return serviceBow(feet,trip.recordedStern(feet),this::hull,p -> mc.world.getBlockState(p).isOf(Blocks.CHEST));
    }

    static Bow serviceBow(BlockPos feet,Direction recorded,Predicate<BlockPos> hull,Predicate<BlockPos> chest) {
        Bow match = null;
        for (Direction dir : Direction.Type.HORIZONTAL) {
            if (recorded != null && recorded != dir) continue;
            var bow = new Bow(feet,dir);
            if (!hull.test(bow.room().up(5))) continue;
            if (recorded == null && (!hull.test(feet.offset(dir))
                    || !ShipChests.positions(bow.room(),dir).stream().allMatch(chest))) continue;
            if (match != null) return null;
            match = bow;
        }
        return match;
    }

    BlockPos shipDeck(BlockPos head, BlockPos bay) {
        if (!mc.world.getChunkManager().isChunkLoaded(bay.getX() >> 4,bay.getZ() >> 4)) return null;
        // The vanilla roof ridge is five blocks above the frame. A heightmap would
        // mistake an obstruction for the roof or silently select a different column.
        BlockPos ridge = bay.up(5);
        var roof = mc.world.getBlockState(ridge);
        if (!head.equals(bay) && (roof.isOf(Blocks.PURPUR_PILLAR) || roof.isOf(Blocks.PURPUR_BLOCK)))
            return ridge.up();
        // For altered ships, locate the nearest deck before testing overhead clearance.
        BlockPos best = null;
        int nearest = Integer.MAX_VALUE;
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            int distance = x*x + z*z;
            if (distance >= nearest || (head.equals(bay) && distance == 0)) continue;
            int px = bay.getX()+x, pz = bay.getZ()+z;
            if (!mc.world.getChunkManager().isChunkLoaded(px >> 4,pz >> 4)) continue;
            for (int y = head.getY()+5; y >= head.getY()-5; y--) {
                BlockPos floor = new BlockPos(px,y,pz);
                var state = mc.world.getBlockState(floor);
                if (!state.isSideSolidFullSquare(mc.world,floor,Direction.UP)) continue;
                nearest = distance;
                best = floor;
                break;
            }
        }
        return best == null ? null : best.up();
    }

    boolean blockedAbove(BlockPos landing) {
        return ShipLanding.blocked(landing, mc.world::isAir);
    }

    BlockPos landingSite(boolean resupplying, double minY) {
        boolean mining = resupplying && needsBlocks();
        var p = mc.player.getBlockPos();
        int reach = Math.min(160, mc.options.getViewDistance().getValue() * 16);
        for (int r = 0; r <= reach; r += 8) {
            for (int dx = -r; dx <= r; dx += 8) {
                for (int dz = -r; dz <= r; dz += 8) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    BlockPos floor = surface(p.getX()+dx, p.getZ()+dz);
                    if (floor == null || floor.getY()+1 < minY || !mc.world.getBlockState(floor).isOf(Blocks.END_STONE)) continue;
                    if (!flatLanding(floor,!resupplying)) continue;
                    if (resupplying && !(mining ? ShipQuarry.canLand(this,floor) : ShipQuarry.largeIsland(floor,this::endStoneAt))) continue;
                    if (safeColumn(floor)) return floor.up();
                }
            }
        }
        return null;
    }

    boolean endStoneAt(BlockPos pos) {
        return mc.world.getChunkManager().isChunkLoaded(pos.getX() >> 4,pos.getZ() >> 4)
                && mc.world.getBlockState(pos).isOf(Blocks.END_STONE);
    }

    boolean safeIdleSite(BlockPos feet) {
        return flatLanding(feet.down(),true);
    }

    private boolean flatLanding(BlockPos floor, boolean requireEndStone) {
        // Reject uneven landing pads before scanning the entire approach cylinder.
        for (int dx=-2; dx<=2; dx++) for (int dz=-2; dz<=2; dz++) {
            int x = floor.getX()+dx, z = floor.getZ()+dz;
            if (!mc.world.getChunkManager().isChunkLoaded(x >> 4,z >> 4)
                    || mc.world.getTopY(Heightmap.Type.WORLD_SURFACE,x,z) != floor.getY()+1
                    || requireEndStone && !mc.world.getBlockState(floor.add(dx,0,dz)).isOf(Blocks.END_STONE)) return false;
        }
        return true;
    }

    private boolean safeColumn(BlockPos floor) {
        // Heightmaps give the top obstruction per column. Unknown columns cannot be certified.
        // This also excludes overhangs above the 150-block approach cylinder.
        for (int dx = -25; dx <= 25; dx++) for (int dz = -25; dz <= 25; dz++) {
            if (dx*dx + dz*dz > 625) continue;
            int x = floor.getX()+dx, z = floor.getZ()+dz;
            if (!mc.world.getChunkManager().isChunkLoaded(x >> 4,z >> 4)) return false;
            int y = mc.world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z)-1;
            if (y >= floor.getY()+30) return false;
        }
        return true;
    }

    BlockPos placeSite() {
        BlockPos p = mc.player.getBlockPos();
        for (int dy : new int[]{0, -1, 1}) for (int r = 1; r <= 3; r++) for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (Math.max(Math.abs(x),Math.abs(z)) != r) continue;
            BlockPos at = p.add(x, dy, z);
            if (mc.player.getBoundingBox().expand(0.45,0,0.45).intersects(new Box(at))) continue;
            if (safeContainerSite(at)
                && mc.world.getOtherEntities(null, new Box(at), e -> !e.isSpectator() && e.isCollidable(mc.player)).isEmpty()
                && placementHit(at) != null) return at;
        }
        return null;
    }

    boolean clearSpace(BlockPos at) {
        BlockPos floor = at.down();
        return mc.world.isAir(at) && mc.world.isAir(at.up())
                && mc.world.getBlockState(floor).isSideSolidFullSquare(mc.world, floor, Direction.UP);
    }

    // A broken container can bounce diagonally. Require a full ring of supporting
    // blocks, including the corners, so neither an edge nor an open shaft is adjacent.
    boolean safeContainerSite(BlockPos at) {
        return mc.world.isAir(at) && mc.world.isAir(at.up()) && supportedArea(at, floor ->
                mc.world.getChunkManager().isChunkLoaded(floor.getX() >> 4,floor.getZ() >> 4)
                && mc.world.getBlockState(floor).isSideSolidFullSquare(mc.world,floor,Direction.UP));
    }

    static boolean supportedArea(BlockPos at, Predicate<BlockPos> supported) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (!supported.test(at.add(dx,-1,dz))) return false;
        }
        return true;
    }

    BlockPos besideOpening(BlockPos roof) {
        for (Direction side : Direction.Type.HORIZONTAL) {
            BlockPos at = roof.up().offset(side);
            if (clearSpace(at)) return at;
        }
        return null;
    }

    static List<BlockPos> deckSites(BlockPos opening, BlockPos deck, Predicate<BlockPos> hull, Predicate<BlockPos> clearSpace) {
        var sites = new ArrayList<BlockPos>();
        for (BlockPos at : BlockPos.iterateOutwards(opening.up(),4,1,4)) {
            if (at.getY() < opening.getY()+1 || at.getX()==opening.getX() && at.getZ()==opening.getZ()) continue;
            if (hull.test(at.down()) && clearSpace.test(at)) sites.add(at.toImmutable());
        }
        if (deck != null && deck.getY()>opening.getY() && clearSpace.test(deck) && !sites.contains(deck)) sites.add(deck);
        return sites;
    }

    BlockPos cabinEntrance(BlockPos cabin, Direction aft) {
        // Either side of the cabin guard opens directly onto the treasure room.
        // Keep the backing of the item frame and the two chests intact.
        for (Direction side : new Direction[]{aft.rotateYClockwise(),aft.rotateYCounterclockwise()}) {
            BlockPos feet = cabin.offset(side), roof = feet.up(3);
            if (clearSpace(feet) && mc.world.isAir(feet.up(2))
                    && (mc.world.isAir(roof) || hull(roof))
                    && mc.world.isAir(roof.up()) && mc.world.isAir(roof.up(2))) return roof;
        }
        return null;
    }

    BlockPos servicePosition(BlockPos origin, Set<BlockPos> tried) {
        BlockPos feet = mc.player.getBlockPos(), best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos at : BlockPos.iterate(origin.add(-8,-4,-8), origin.add(8,9,8))) {
            double distance = feet.getSquaredDistance(at);
            if (distance < 1 || distance >= bestDistance || tried.contains(at)
                    || !mc.world.getChunkManager().isChunkLoaded(at.getX()>>4,at.getZ()>>4) || !clearSpace(at)) continue;
            for (Direction side : Direction.Type.HORIZONTAL) {
                if (safeContainerSite(at.offset(side))) {
                    best = at.toImmutable();
                    bestDistance = distance;
                    break;
                }
            }
        }
        return best;
    }

    private static final double[] FACE_CENTER = {0};
    private static final double[] SUPPORT_OFFSETS = {0, .44, -.44};

    BlockHitResult placementHit(BlockPos target) {
        var player = mc.player;
        Vec3d eyes = player.getEyePos();
        return placementHit(target,FACE_CENTER,
                pos -> !mc.world.isAir(pos) && player.canInteractWithBlockAt(pos,0),
                point -> mc.world.raycast(new RaycastContext(eyes,point,RaycastContext.ShapeType.OUTLINE,
                        RaycastContext.FluidHandling.NONE,player)));
    }

    BlockHitResult supportHit(BlockPos head) {
        var player = mc.player;
        return supportHit(mc.world,head,player.getEyePos(),ShapeContext.of(player),
                pos -> player.canInteractWithBlockAt(pos,0));
    }

    static BlockHitResult supportHit(BlockView world, BlockPos head, Vec3d eyes, ShapeContext context,
                                     Predicate<BlockPos> inReach) {
        return placementHit(head.down(),SUPPORT_OFFSETS,
                pos -> !pos.equals(head) && !world.getBlockState(pos).isReplaceable() && inReach.test(pos),
                point -> supportRay(world,head,eyes,point,context));
    }

    // Ignore only the head being collected, both when choosing a face and when checking the final aim.
    static BlockHitResult supportRay(BlockView world, BlockPos head, Vec3d eyes, Vec3d end, ShapeContext context) {
        return world.raycast(new RaycastContext(eyes,end,RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE,context) {
            @Override public VoxelShape getBlockShape(BlockState state, BlockView view, BlockPos pos) {
                if (head.equals(pos) && isDragonHead(state)) return VoxelShapes.empty();
                return super.getBlockShape(state,view,pos);
            }
        });
    }

    private static BlockHitResult placementHit(BlockPos target, double[] offsets, Predicate<BlockPos> usable,
                                               Function<Vec3d,BlockHitResult> raycast) {
        for (Direction dir : new Direction[]{Direction.DOWN,Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST,Direction.UP}) {
            BlockPos base = target.offset(dir);
            if (!usable.test(base)) continue;
            Direction face = dir.getOpposite();
            Vec3d side = base.toCenterPos().add(Vec3d.of(face.getVector()).multiply(0.499));
            for (double v : offsets) for (double u : offsets) {
                Vec3d point = switch (face.getAxis()) {
                    case X -> side.add(0,v,u);
                    case Y -> side.add(u,0,v);
                    case Z -> side.add(u,v,0);
                };
                var ray = raycast.apply(point);
                if (ray.getType() == HitResult.Type.BLOCK && ray.getBlockPos().equals(base) && ray.getSide() == face)
                    return ray;
            }
        }
        return null;
    }

    boolean aimed(Vec3d point) {
        float yaw = mc.player.getYaw(), pitch = mc.player.getPitch();
        if (!face(point)) return false;
        return Math.abs(MathHelper.wrapDegrees(yaw - mc.player.getYaw())) < 3
                && Math.abs(pitch - mc.player.getPitch()) < 3;
    }

    BlockHitResult aimedSupport(BlockPos head, BlockHitResult previous, BlockHitResult hit) {
        var player = mc.player;
        if (!RotationManager.look(RotationSource.AUTO_ELYTRA, player, player.getYaw(), player.getPitch())) return null;
        boolean rotationSent = ServerMovementState.hasSnapshot(player)
                && !ServerMovementState.rotationDiffers(player.getYaw(),player.getPitch());
        Vec3d eyes = player.getEyePos();
        Vec3d look = Vec3d.fromPolar(ServerMovementState.pitch(),ServerMovementState.yaw());
        var actual = supportRay(mc.world,head,eyes,eyes.add(look.multiply(player.getBlockInteractionRange())),ShapeContext.of(player));
        return aimedSupport(previous,hit,actual,rotationSent);
    }

    static BlockHitResult aimedSupport(BlockHitResult previous, BlockHitResult hit, HitResult actual, boolean rotationSent) {
        if (previous == null || !rotationSent || !previous.getBlockPos().equals(hit.getBlockPos())
                || previous.getSide() != hit.getSide()) return null;
        if (!(actual instanceof BlockHitResult ray) || ray.getType() != HitResult.Type.BLOCK
                || !ray.getBlockPos().equals(hit.getBlockPos()) || ray.getSide() != hit.getSide()) return null;
        return ray;
    }

    boolean click(BlockHitResult hit) {
        if (!aimed(hit.getPos())) return false;
        return interact(hit);
    }

    boolean interact(BlockHitResult hit) {
        if (!equipmentHandler().getCursorStack().isEmpty()) return false;
        // A silent swap can leave vanilla's cached selection stale between aiming and placement.
        ((ClientPlayerInteractionManagerAccessor)mc.interactionManager).yachiyoc$setLastSelectedSlot(-1);
        if (!mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit).isAccepted()) return false;
        mc.player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    void watch(BlockPos pos) {
        pending = pos;
        reported = null;
        actionSequence = -1;
    }
    void sent() { actionSequence = ((ClientWorldAccessor)mc.world).yachiyoc$getPendingUpdateManager().getSequence(); }
    boolean canRetryPlacement() { return actionSequence < 0 || confirmed(BlockState::isAir); }
    void ack(int sequence) { acknowledged = Math.max(acknowledged,sequence); }
    void update(BlockPos pos, BlockState state) { if (pos.equals(pending)) reported = state; }

    boolean confirmed(Predicate<BlockState> expected) {
        return pending != null && expected.test(mc.world.getBlockState(pending))
                && (reported != null && expected.test(reported) || actionSequence >= 0 && acknowledged >= actionSequence);
    }

    void mine(BlockPos pos) {
        var hit = hit(pos);
        if (hit != null) mine(hit);
    }

    void mine(BlockHitResult hit) {
        if (!aimed(hit.getPos())) return;
        minedThisTick = true;
        var mine = PacketMine.active();
        if (mine != null && !FakeAdmin.isLocalManager(mc.interactionManager)) {
            packetMiner = mine;
            // Packet mining has no local prediction. Wait for the server's block update.
            if (mine.mineForExpedition(hit)) return;
        }
        releasePacketMine();
        if (mc.interactionManager.updateBlockBreakingProgress(hit.getBlockPos(), hit.getSide())) mc.player.swingHand(Hand.MAIN_HAND);
        sent();
    }

    void releasePacketMine() {
        if (packetMiner == null) return;
        packetMiner.releaseExpedition();
        packetMiner = null;
    }
}
