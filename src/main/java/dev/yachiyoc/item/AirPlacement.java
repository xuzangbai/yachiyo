package dev.yachiyoc.item;

import dev.yachiyoc.mixin.BlockItemAccessor;
import dev.yachiyoc.mixin.ClientWorldAccessor;
import dev.yachiyoc.platform.Debug;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.block.Block;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Client-thread API. The caller owns aiming and slot selection. No module needs to be enabled. */
public final class AirPlacement {
    public enum Outcome { NOT_SENT, CONFIRMED, REJECTED, TIMED_OUT, CANCELLED }

    /** The immediate vanilla action is a prediction. Observe confirmation asynchronously. */
    public record Attempt(ActionResult action, CompletionStage<Outcome> confirmation) {}

    private static final List<Box> UNIT = List.of(new Box(BlockPos.ORIGIN));
    private static final Map<BlockPos, Pending> pending = new HashMap<>();
    private static final int TIMEOUT_TICKS = 40;

    private AirPlacement() {}

    static {
        ClientTickEvents.END_CLIENT_TICK.register(AirPlacement::settle);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> settle(null));
    }

    /** Select a cell on a missed crosshair ray. Keep real block and entity targets untouched. */
    public static BlockPos alongRay(PlayerEntity player, HitResult pick, double distance) {
        if (pick == null || pick.getType() != HitResult.Type.MISS || !(distance > 0)) return null;
        var eye = player.getEyePos();
        var ray = pick.getPos().subtract(eye);
        double length = ray.length();
        // Vanilla uses a strict comparison. At an exact cell boundary the farther cell is out of reach.
        double limit = Math.min(length, player.getBlockInteractionRange() - 1.0E-6);
        if (limit <= 1.0E-6) return null;
        return BlockPos.ofFloored(eye.add(ray.multiply(Math.min(distance, limit) / length)));
    }

    /** Returns a validated click on the air cell itself, or null. Does not reserve the cell. */
    public static BlockHitResult findHit(MinecraftClient mc, BlockPos pos, Hand hand) {
        return findHit(mc, pos, hand, false, null);
    }

    private static BlockHitResult findHit(MinecraftClient mc, BlockPos pos, Hand hand, boolean throughWalls,
                                          BlockHitResult planned) {
        if (pos == null || mc.player == null || mc.world == null || mc.interactionManager == null
                || mc.interactionManager.isBreakingBlock()) return null;
        return check(mc.player, pos, hand, throughWalls, planned);
    }

    static BlockHitResult check(PlayerEntity player, BlockPos pos, Hand hand) {
        return check(player, pos, hand, false);
    }

    static BlockHitResult check(PlayerEntity player, BlockPos pos, Hand hand, boolean throughWalls) {
        return check(player, pos, hand, throughWalls, null);
    }

    static BlockHitResult check(PlayerEntity player, BlockPos pos, Hand hand, boolean throughWalls, BlockHitResult planned) {
        if (planned != null && (!planned.getBlockPos().equals(pos) || planned.getType() != HitResult.Type.BLOCK)) return null;
        var stack = player.getStackInHand(hand);
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)
                || !stack.isItemEnabled(player.getEntityWorld().getEnabledFeatures())
                || player.getItemCooldownManager().isCoolingDown(stack)) return null;
        var hit = planned == null ? previewHit(player, pos, throughWalls)
                : previewHit(player, pos, throughWalls, planned.getPos(), planned.getSide());
        if (hit == null || planned != null && hit.getPos().squaredDistanceTo(planned.getPos()) > 1.0e-12) return null;
        var input = new ItemPlacementContext(player, hand, stack, hit);
        if (!input.canPlace()) return null;
        var context = item.getPlacementContext(input);
        if (context == null || !pos.equals(context.getBlockPos())
                || ((BlockItemAccessor) item).yachiyoc$placementState(context) == null) return null;
        return hit;
    }

    /** Visible air face for planning before selecting a stack. place() still validates the actual hand. */
    public static BlockHitResult previewHit(PlayerEntity player, BlockPos pos) {
        return previewHit(player, pos, false);
    }

    public static BlockHitResult previewHit(PlayerEntity player, BlockPos pos, boolean throughWalls) {
        return previewHit(player, pos, throughWalls, null, null);
    }

    public static BlockHitResult previewHit(PlayerEntity player, BlockPos pos, boolean throughWalls, Vec3d end, Direction face) {
        return previewHitFrom(player, pos, throughWalls, player.getEyePos(), end, face);
    }

    /** Forecast a ray without moving the player. Actual use always checks the current eye again. */
    public static BlockHitResult previewHitFrom(PlayerEntity player, BlockPos pos, boolean throughWalls,
                                                Vec3d eye, Vec3d end, Direction face) {
        var world = player.getEntityWorld();
        if (pos == null || pending.containsKey(pos) || !player.isAlive() || player.isSpectator()
                || player.isUsingItem() || player.isSleeping() || !player.getAbilities().allowModifyWorld
                || !world.isInBuildLimit(pos) || !world.getWorldBorder().contains(pos)
                || !player.canInteractWithBlockAt(pos, 0)
                || !world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)
                || !world.isAir(pos)) return null;

        // Box.raycast excludes its endpoint. A saved click can lie exactly on the face.
        var through = end == null ? pos.toCenterPos() : end.add(end.subtract(eye).multiply(1.0e-6));
        var hit = Box.raycast(UNIT, eye, through, pos.toImmutable());
        if (hit == null) return null;
        double reach = player.getBlockInteractionRange();
        if (end != null && eye.squaredDistanceTo(hit.getPos()) > reach * reach) return null;
        // Two faces can share the first point of entry. Never select the back of the cell.
        if (face != null && hit.getSide() != face) {
            var normal = face.getDoubleVector();
            var onPlane = pos.toCenterPos().add(normal.multiply(.5));
            if (eye.subtract(onPlane).dotProduct(normal) < 0
                    || Math.abs(hit.getPos().subtract(onPlane).dotProduct(normal)) > 1.0e-7) return null;
            hit = hit.withSide(face);
        }
        if (throughWalls) return hit;
        if (world.raycast(new RaycastContext(eye, hit.getPos(), RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE, player)).getType() != HitResult.Type.MISS) return null;
        return hit;
    }

    public static Attempt place(MinecraftClient mc, BlockPos pos, Hand hand) {
        return place(mc, pos, hand, true);
    }

    /** Recheck immediately before a single sequenced interaction. Pass false if vanilla will swing. */
    public static Attempt place(MinecraftClient mc, BlockPos pos, Hand hand, boolean swing) {
        return place(mc, pos, hand, swing, false);
    }

    public static Attempt place(MinecraftClient mc, BlockPos pos, Hand hand, boolean swing, boolean throughWalls) {
        return place(mc, pos, hand, swing, throughWalls, null);
    }

    /** Revalidate the selected face and height after switching to the building stack. */
    public static Attempt place(MinecraftClient mc, BlockPos pos, Hand hand, boolean swing, boolean throughWalls,
                                BlockHitResult planned) {
        var hit = findHit(mc, pos, hand, throughWalls, planned);
        if (hit == null) return notSent(ActionResult.PASS);
        var player = mc.player;
        var world = mc.world;
        var updates = ((ClientWorldAccessor) world).yachiyoc$getPendingUpdateManager();
        int previous = updates.getSequence();
        var action = mc.interactionManager.interactBlock(player, hand, hit);
        int sequence = updates.getSequence();
        if (swing && action instanceof ActionResult.Success success
                && success.swingSource() == ActionResult.SwingSource.CLIENT) player.swingHand(hand);
        if (sequence == previous) return notSent(action);
        var target = hit.getBlockPos();
        var request = new Pending(player, world, sequence, world.getBlockState(target).getBlock());
        pending.put(target, request);
        Debug.log("air_place", "Clicked %s %s sequence=%d accepted=%s", target, hand, sequence, action.isAccepted());
        return new Attempt(action, request.result.minimalCompletionStage());
    }

    private static Attempt notSent(ActionResult action) {
        return new Attempt(action, CompletableFuture.completedStage(Outcome.NOT_SENT));
    }

    /** Called after vanilla has reconciled its predictions up to this sequence. */
    public static void acknowledge(int sequence) {
        for (var request : pending.values()) {
            if (sequence >= request.sequence) request.acknowledged = true;
        }
    }

    private static void settle(MinecraftClient mc) {
        if (pending.isEmpty()) return;
        // Completion callbacks can submit another placement, including at the same coordinates.
        for (var pos : List.copyOf(pending.keySet())) {
            var request = pending.get(pos);
            Outcome outcome;
            if (mc == null || mc.player != request.player || mc.world != request.world) {
                outcome = Outcome.CANCELLED;
            } else if (request.acknowledged) {
                var state = mc.world.getBlockState(pos);
                outcome = !state.isAir() && state.isOf(request.expected) ? Outcome.CONFIRMED : Outcome.REJECTED;
            } else if (++request.age >= TIMEOUT_TICKS) {
                outcome = Outcome.TIMED_OUT;
            } else continue;
            pending.remove(pos);
            Debug.log("air_place", "Result %s sequence=%d %s", pos, request.sequence, outcome);
            request.result.complete(outcome);
        }
    }

    private static final class Pending {
        final ClientPlayerEntity player;
        final ClientWorld world;
        final int sequence;
        final Block expected;
        final CompletableFuture<Outcome> result = new CompletableFuture<>();
        boolean acknowledged;
        int age;

        Pending(ClientPlayerEntity player, ClientWorld world, int sequence, Block expected) {
            this.player = player;
            this.world = world;
            this.sequence = sequence;
            this.expected = expected;
        }
    }
}
