package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.combat.PacketMineTools;
import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import dev.yachiyoc.net.ServerMovementState;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import dev.yachiyoc.rotation.RotationSource;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.*;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;

import java.util.function.Predicate;

/** Own only screens opened by this job. The player's own containers and cursor are never inputs. */
final class MapActions {
    final MinecraftClient mc;
    final MapArt job;
    final MapStations stations;
    final BlockPos origin;
    final MapWalk walk;
    private ScreenHandler owned;
    private BlockPos opening, mining;
    private int timeout, delay, miningAge;
    BlockPos target;
    private Item supply;
    private int amount;
    private BlockPos source;
    private Vec3d access;

    MapActions(MinecraftClient mc, MapArt job, BlockPos origin, MapStations stations) {
        this.mc = mc;
        this.job = job;
        this.origin = origin;
        this.stations = stations;
        walk = new MapWalk(mc);
    }

    boolean ready() {
        var handler = mc.player.currentScreenHandler;
        if (owned != null && handler != owned) {
            owned = null;
            opening = null;
        }
        if (mining != null && !mc.interactionManager.isBreakingBlock()) mining = null;
        if (opening != null && owned == null) {
            if (handler != mc.player.playerScreenHandler && mc.currentScreen instanceof HandledScreen<?> screen
                    && screen.getScreenHandler() == handler && expected(handler)) {
                owned = handler;
                delay = 3;
            } else if (--timeout > 0) return false;
            else opening = null;
        }
        if (!handler.getCursorStack().isEmpty() || (handler != mc.player.playerScreenHandler && handler != owned)) {
            stop();
            job.status("screen");
            return false;
        }
        return delay <= 0 || --delay == 0;
    }

    private boolean expected(ScreenHandler handler) {
        var b = mc.world.getBlockState(opening).getBlock();
        if (handler instanceof GenericContainerScreenHandler || handler instanceof ShulkerBoxScreenHandler)
            return MapStations.storage(b);
        return handler instanceof AnvilScreenHandler && b instanceof AnvilBlock
                || handler instanceof CartographyTableScreenHandler && b == Blocks.CARTOGRAPHY_TABLE;
    }

    void stop() {
        walk.stop();
        RotationManager.release(RotationSource.MAP_PATH);
        target = null;
    }

    boolean driving() { return walk.driving(); }
    boolean canWalk() { return job.walking(); }

    void reset() {
        stop();
        close();
        if (mining != null && mc.interactionManager != null && mc.interactionManager.isBreakingBlock())
            mc.interactionManager.cancelBlockBreaking();
        mining = null;
        source = null;
        access = null;
        supply = null;
        RotationManager.release(RotationSource.MAP_PRINT);
    }

    void close() {
        if (owned != null && mc.player != null && mc.player.currentScreenHandler == owned
                && owned.getCursorStack().isEmpty()) mc.player.closeHandledScreen();
        owned = null;
        opening = null;
    }

    void approach(BlockPos pos, int radius) {
        approach(pos.withY(origin.getY()).toBottomCenterPos(), Math.max(.18, radius));
        target = pos;
    }

    void approach(Vec3d point, double radius) {
        var pos = BlockPos.ofFloored(point);
        if (!canWalk()) {
            stop();
            target = pos;
            job.status("manual", pos.toShortString());
            return;
        }
        target = pos;
        walk.approach(point, radius);
        if (!walk.driving() && MapWalk.distanceSq(mc.player.getEntityPos(), point) > radius * radius)
            job.status("manual", pos.toShortString());
    }

    boolean inRange(BlockPos pos) {
        return mc.player.canInteractWithBlockAt(pos, 0)
                && mc.player.getEyePos().squaredDistanceTo(pos.toCenterPos()) < 4.25 * 4.25;
    }

    void aim(Vec3d point, Runnable action) {
        aim(point, SchematicPrinter.rotationMode(), action);
    }

    private void aim(Vec3d point, RotationMode mode, Runnable action) {
        var delta = point.subtract(mc.player.getEyePos());
        var angles = RotationManager.anglesTo(delta.x, delta.y, delta.z);
        RotationManager.run(RotationSource.MAP_PRINT, mode, angles[0], angles[1], () -> {
            if (job.canAct(this) && mc.player.currentScreenHandler == mc.player.playerScreenHandler) action.run();
        });
    }

    boolean repairing() {
        return mining != null && mc.player != null && mc.player.age == miningAge
                && mc.interactionManager != null && mc.interactionManager.isBreakingBlock();
    }

    private BlockHitResult carpetHit(BlockPos pos, Vec3d end) {
        var eye = mc.player.getEyePos();
        var hit = PacketMineTools.raycast(mc, eye, end);
        if (hit.getType() != HitResult.Type.BLOCK || !pos.equals(hit.getBlockPos())
                || hit.isInsideBlock() || hit.isAgainstWorldBorder()) return null;
        var point = hit.getPos();
        return ProjectileUtil.raycast(mc.player, eye, point, new Box(eye, point).expand(1),
                e -> !e.isSpectator() && e.canHit(), eye.squaredDistanceTo(point)) == null ? hit : null;
    }

    boolean repair(BlockPos pos) {
        var state = mc.world.getBlockState(pos);
        if (!(state.getBlock() instanceof DyedCarpetBlock)) return false;
        var center = state.getOutlineShape(mc.world, pos).getBoundingBox().offset(pos).getCenter();
        var face = carpetHit(pos, center);
        if (face == null) return false;
        stop();
        target = pos;
        if (mc.interactionManager.isBreakingBlock() && mining == null) return true;
        var mode = SchematicPrinter.rotationMode();
        aim(face.getPos(), mode == RotationMode.NONE ? RotationMode.CLIENT_SILENT : mode, () -> {
            if (mc.options.attackKey.isPressed() || !job.owns(pos) || !mc.player.canInteractWithBlockAt(pos, 0)
                    || mc.world.getBlockState(pos) != state || state == job.state(pos)
                    || !ServerMovementState.hasSnapshot(mc.player)) return;
            // Movement between requesting the turn and the click can put a different carpet under the ray.
            var look = Vec3d.fromPolar(ServerMovementState.pitch(), ServerMovementState.yaw());
            var actual = carpetHit(pos, mc.player.getEyePos().add(look.multiply(SchematicPrinter.mapReach(mc.player))));
            if (actual == null || actual.getSide() != face.getSide()) return;
            // The held-attack path also applies vanilla's delay between consecutive breaks.
            boolean hit = mc.interactionManager.updateBlockBreakingProgress(pos, actual.getSide());
            mining = hit ? pos : null;
            miningAge = mc.player.age;
            if (hit) mc.player.swingHand(Hand.MAIN_HAND);
        });
        return true;
    }

    ScreenHandler open(BlockPos pos) {
        if (owned != null) {
            if (pos.equals(opening) && expected(owned)) return owned;
            close();
            return null;
        }
        if (!inRange(pos)) {
            var edge = stations.onCanvas(pos.toCenterPos());
            // Aiming directly at an off-platform chest makes the path probe hit its wall.
            if (edge.add(0, 1.7, 0).squaredDistanceTo(pos.toCenterPos()) <= 3.85 * 3.85)
                approach(edge, .25);
            else approach(pos, 1);
            target = pos;
            return null;
        }
        stop();
        target = pos;
        if (SchematicPrinter.busy() || mc.player.isSneaking()) return null;
        var block = mc.world.getBlockState(pos);
        var top = pos.toCenterPos().add(0, .49, 0);
        aim(top, () -> {
            if (!inRange(pos) || mc.world.getBlockState(pos) != block || opening != null) return;
            var hit = new BlockHitResult(top, Direction.UP, pos, false);
            if (mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit).isAccepted()) {
                mc.player.swingHand(Hand.MAIN_HAND);
                opening = pos;
                timeout = 40;
            }
        });
        return null;
    }

    int find(Predicate<ItemStack> test) {
        var inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) if (test.test(inv.getStack(i))) return i;
        return -1;
    }

    int count(Item item) {
        var inv = mc.player.getInventory();
        int count = 0;
        for (int i = 0; i < 36; i++) if (inv.getStack(i).isOf(item)) count += inv.getStack(i).getCount();
        return count;
    }

    void click(ScreenHandler h, int slot, int button, SlotActionType type) {
        if (slot < 0 || h != mc.player.currentScreenHandler || h != owned && h != mc.player.playerScreenHandler) return;
        mc.interactionManager.clickSlot(h.syncId, slot, button, type, mc.player);
        delay = 4;
    }

    void quick(ScreenHandler h, int slot) {
        click(h, slot, 0, SlotActionType.QUICK_MOVE);
    }

    int inventorySlot(ScreenHandler h, int index) {
        if (index < 0) return -1;
        return h.getSlotIndex(mc.player.getInventory(), index).orElse(-1);
    }

    private boolean discard(ScreenHandler h, int index) {
        int slot = inventorySlot(h, index);
        if (slot < 0 || !h.getCursorStack().isEmpty() || !h.getSlot(slot).canTakeItems(mc.player)) return false;
        click(h, slot, 1, SlotActionType.THROW);
        return true;
    }

    void freeFinishSlot(ScreenHandler h, Item item) {
        if (discard(h, job.finishDiscardSlot(item))) return;
        waitForSpace();
    }

    private void waitForSpace() {
        stop();
        job.full();
        delay = 10;
    }

    boolean hold(int index) {
        if (index < 0) return false;
        var inv = mc.player.getInventory();
        if (index == inv.getSelectedSlot()) return true;
        if (index < 9) inv.setSelectedSlot(index);
        else {
            var h = mc.player.playerScreenHandler;
            click(h, inventorySlot(h, index), inv.getSelectedSlot(), SlotActionType.SWAP);
        }
        delay = 3;
        return false;
    }

    boolean supplying() { return supply != null; }

    void request(Item item, int needed, BlockPos pos) {
        request(item, needed, pos, null);
    }

    void request(Item item, int needed, BlockPos pos, Vec3d point) {
        supply = item;
        amount = needed;
        source = pos;
        access = point;
        restock();
    }

    void restock() {
        int have = count(supply);
        job.status("restock", supply.getName(), have, amount);
        boolean carpet = supply instanceof BlockItem item && item.getBlock() instanceof DyedCarpetBlock;
        if (have >= amount) {
            // Let the finisher request the next supply from the same box before closing it.
            endRestock(supply == Items.MAP || supply == Items.GLASS_PANE);
            return;
        }
        if ((carpet && stations.labels.get(source) != supply)
                || (MapStations.loaded(mc.world, source) && !MapStations.storage(mc.world.getBlockState(source).getBlock()))) {
            endRestock(false);
            return;
        }
        if (!carpet && opening == null && have == 0 && find(ItemStack::isEmpty) < 0
                && job.finishDiscardSlot(supply) < 0) {
            waitForSpace();
            return;
        }
        if (carpet && opening == null && !inRange(source)) {
            var from = mc.player.getBlockPos();
            var nearer = stations.find(supply, from);
            if (nearer != null && from.getSquaredDistance(nearer) < from.getSquaredDistance(source)) {
                source = nearer;
                access = null;
            }
        }
        if (access != null && canWalk()) {
            if (MapWalk.distanceSq(mc.player.getEntityPos(), access) > .25 * .25) {
                approach(access, .25);
                if (walk.driving()) return;
            }
            access = null;
        }
        var h = open(source);
        if (h == null) return;
        int free = find(ItemStack::isEmpty);
        boolean noRoom = false;
        for (var slot : h.slots) {
            if (slot.inventory == mc.player.getInventory() || !slot.getStack().isOf(supply)
                    || !slot.canTakeItems(mc.player)) continue;
            if (free < 0 && find(s -> ItemStack.areItemsAndComponentsEqual(s, slot.getStack())
                    && s.getCount() < s.getMaxCount()) < 0) {
                if (carpet) {
                    // Same-colour carpets can have different components. Look for a stack that merges.
                    noRoom = true;
                    continue;
                }
                // Only make room once we know the box actually contains the requested supply.
                freeFinishSlot(h, supply);
                return;
            }
            if (amount == 1 && slot.getStack().getCount() > 1 && free >= 0 && supply != Items.EXPERIENCE_BOTTLE) {
                // Take exactly one map or pane, leaving the remainder in the marked container.
                int destination = inventorySlot(h, free);
                if (destination < 0) return;
                click(h, slot.id, 0, SlotActionType.PICKUP);
                click(h, destination, 1, SlotActionType.PICKUP);
                if (!h.getCursorStack().isEmpty()) click(h, slot.id, 0, SlotActionType.PICKUP);
            } else {
                quick(h, slot.id);
                if (carpet) delay = 2;
            }
            return;
        }
        if (noRoom) {
            if (discard(h, job.discardOrResume(supply, have))) return;
        } else {
            stations.empty(source);
        }
        endRestock(false);
    }

    private void endRestock(boolean keepOpen) {
        stop();
        if (!keepOpen) close();
        supply = null;
        source = null;
        access = null;
        delay = 3;
    }
}
