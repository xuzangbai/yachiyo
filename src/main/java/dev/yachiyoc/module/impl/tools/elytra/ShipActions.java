package dev.yachiyoc.module.impl.tools.elytra;

import baritone.api.BaritoneAPI;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalNear;
import dev.yachiyoc.mixin.ClientWorldAccessor;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.*;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import net.minecraft.world.Heightmap;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.Set;
import java.util.function.Predicate;

final class ShipActions {
    final MinecraftClient mc;
    private Goal ownGoal;
    private int retryPath;
    private BlockPos pending;
    private int actionSequence = -1, acknowledged = -1;
    private BlockState reported;

    ShipActions(MinecraftClient mc) { this.mc = mc; }

    void walk(BlockPos pos, int radius) {
        Goal goal = radius == 0 ? new GoalBlock(pos) : new GoalNear(pos, radius);
        var process = BaritoneAPI.getProvider().getPrimaryBaritone().getCustomGoalProcess();
        if (goal.equals(ownGoal) && (process.isActive() || retryPath-- > 0)) return;
        process.setGoalAndPath(goal);
        ownGoal = goal;
        retryPath = 30;
    }

    void stopWalking() {
        if (ownGoal == null) return;
        var bot = BaritoneAPI.getProvider().getPrimaryBaritone();
        if (ownGoal.equals(bot.getCustomGoalProcess().getGoal()))
            bot.getPathingBehavior().cancelEverything();
        ownGoal = null;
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

    Hand prepare(Item item) {
        if (mc.player.getOffHandStack().isOf(item)) return Hand.OFF_HAND;
        return equip(find(s -> s.isOf(item))) ? Hand.MAIN_HAND : null;
    }

    boolean equip(int slot) {
        if (slot < 0 || mc.player.currentScreenHandler != mc.player.playerScreenHandler) return false;
        var inv = mc.player.getInventory();
        if (slot < 9) { inv.setSelectedSlot(slot); return true; }
        mc.interactionManager.clickSlot(mc.player.playerScreenHandler.syncId, slot, inv.getSelectedSlot(), SlotActionType.SWAP, mc.player);
        return false; // observe the new hotbar contents before using the item
    }

    static boolean looseWing(ItemStack s) {
        return s.isOf(Items.ELYTRA) && !s.hasEnchantments() && !s.contains(DataComponentTypes.CUSTOM_NAME);
    }

    double durability() {
        var wing = mc.player.getEquippedStack(EquipmentSlot.CHEST);
        return wing.isOf(Items.ELYTRA) ? 100.0 * (wing.getMaxDamage() - wing.getDamage()) / wing.getMaxDamage() : 0;
    }

    void face(Vec3d point) {
        var delta = point.subtract(mc.player.getEyePos());
        mc.player.setYaw((float)Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        mc.player.setPitch((float)-Math.toDegrees(Math.atan2(delta.y, delta.horizontalLength())));
    }

    void yaw(Vec3d point) {
        float pitch = mc.player.getPitch();
        face(point);
        mc.player.setPitch(pitch);
    }

    BlockHitResult hit(BlockPos pos) {
        var shape = mc.world.getBlockState(pos).getOutlineShape(mc.world, pos);
        if (shape.isEmpty()) return null;
        Vec3d center = shape.getBoundingBox().offset(pos).getCenter();
        var result = mc.world.raycast(new RaycastContext(mc.player.getEyePos(), center,
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, mc.player));
        return result.getType() == HitResult.Type.BLOCK && result.getBlockPos().equals(pos)
                && mc.player.canInteractWithBlockAt(pos, 0) ? result : null;
    }

    BlockPos surface(int x, int z) {
        if (!mc.world.getChunkManager().isChunkLoaded(x >> 4, z >> 4)) return null;
        int y = mc.world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z) - 1;
        return y < mc.world.getBottomY() ? null : new BlockPos(x, y, z);
    }

    BlockPos shipHead(BlockPos waypoint, Set<BlockPos> visited) {
        int radius = 84;
        double nearest = Double.POSITIVE_INFINITY;
        BlockPos best = null;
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
                        if (!isDragonHead(data.getBlockState(x,y,z))) continue;
                        BlockPos pos = new BlockPos((cx<<4)+x, bottom+y, (cz<<4)+z);
                        if (Math.abs(pos.getX()-waypoint.getX()) > radius || Math.abs(pos.getZ()-waypoint.getZ()) > radius) continue;
                        double distance = pos.getSquaredDistance(waypoint);
                        if (distance < nearest && !visited.contains(pos)) { nearest = distance; best = pos; }
                    }
                }
            }
        }
        return best;
    }

    static boolean isDragonHead(BlockState state) {
        return state.isOf(Blocks.DRAGON_HEAD) || state.isOf(Blocks.DRAGON_WALL_HEAD);
    }

    BlockPos shipDeck(BlockPos head, BlockPos bay) {
        // Land on a walkable roof close to the treasure room, away from the overhanging bow or mast.
        BlockPos best = null;
        int nearest = Integer.MAX_VALUE;
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            BlockPos floor = surface(bay.getX()+x, bay.getZ()+z);
            if (floor == null || Math.abs(floor.getY()-head.getY()) > 5 || !clearSpace(floor.up())) continue;
            if (x*x + z*z < nearest) { nearest = x*x + z*z; best = floor; }
        }
        return best == null ? null : best.up();
    }

    BlockPos landingSite() {
        var p = mc.player.getBlockPos();
        int reach = Math.min(160, mc.options.getViewDistance().getValue() * 16);
        for (int r = 0; r <= reach; r += 8) {
            for (int dx = -r; dx <= r; dx += 8) {
                for (int dz = -r; dz <= r; dz += 8) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    BlockPos floor = surface(p.getX()+dx, p.getZ()+dz);
                    if (floor == null || !mc.world.getBlockState(floor).isOf(Blocks.END_STONE)) continue;
                    if (safeColumn(floor)) return floor.up();
                }
            }
        }
        return null;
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
            if (Math.abs(dx)<=2 && Math.abs(dz)<=2 && y != floor.getY()) return false;
        }
        return true;
    }

    BlockPos placeSite() {
        BlockPos p = mc.player.getBlockPos();
        for (int dy : new int[]{0, -1, 1}) for (int r = 1; r <= 3; r++) for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (Math.max(Math.abs(x),Math.abs(z)) != r) continue;
            BlockPos at = p.add(x, dy, z);
            if (mc.player.getBoundingBox().expand(0.45,0,0.45).intersects(new Box(at))) continue;
            if (clearSpace(at)
                && mc.world.getOtherEntities(null, new Box(at), e -> !e.isSpectator() && e.isCollidable(mc.player)).isEmpty()
                && placementHit(at) != null) return at;
        }
        return null;
    }

    private boolean clearSpace(BlockPos at) {
        BlockPos floor = at.down();
        return mc.world.isAir(at) && mc.world.isAir(at.up())
                && mc.world.getBlockState(floor).isSideSolidFullSquare(mc.world, floor, Direction.UP);
    }

    BlockPos servicePosition(BlockPos origin, Set<BlockPos> tried) {
        BlockPos feet = mc.player.getBlockPos(), best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos at : BlockPos.iterate(origin.add(-8,-4,-8), origin.add(8,9,8))) {
            double distance = feet.getSquaredDistance(at);
            if (distance < 1 || distance >= bestDistance || tried.contains(at)
                    || !mc.world.getChunkManager().isChunkLoaded(at.getX()>>4,at.getZ()>>4) || !clearSpace(at)) continue;
            for (Direction side : Direction.Type.HORIZONTAL) {
                if (clearSpace(at.offset(side))) {
                    best = at.toImmutable();
                    bestDistance = distance;
                    break;
                }
            }
        }
        return best;
    }

    BlockHitResult placementHit(BlockPos target) {
        for (Direction dir : new Direction[]{Direction.DOWN,Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST,Direction.UP}) {
            BlockPos base = target.offset(dir);
            if (mc.world.isAir(base)) continue;
            Direction face = dir.getOpposite();
            Vec3d side = base.toCenterPos().add(Vec3d.of(face.getVector()).multiply(0.499));
            var ray = mc.world.raycast(new RaycastContext(mc.player.getEyePos(), side,
                    RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, mc.player));
            if (ray.getType() == HitResult.Type.BLOCK && ray.getBlockPos().equals(base) && ray.getSide() == face
                && mc.player.canInteractWithBlockAt(base, 0)) return ray;
        }
        return null;
    }

    boolean aimed(Vec3d point) {
        float yaw = mc.player.getYaw(), pitch = mc.player.getPitch();
        face(point);
        return Math.abs(MathHelper.wrapDegrees(yaw - mc.player.getYaw())) < 3
                && Math.abs(pitch - mc.player.getPitch()) < 3;
    }

    boolean click(BlockHitResult hit) {
        if (!aimed(hit.getPos())) return false;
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
        if (hit == null) return;
        if (!aimed(hit.getPos())) return;
        if (mc.interactionManager.updateBlockBreakingProgress(pos, hit.getSide())) mc.player.swingHand(Hand.MAIN_HAND);
        sent();
    }
}
