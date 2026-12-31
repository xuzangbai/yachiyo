package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.rotation.ClientSilentRotation;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.DyedCarpetBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Map-only movement. Baritone can supply a detour, but never owns the controls. */
final class MapWalk {
    private static final double LOOKAHEAD = 1.8;
    private static final boolean BARITONE = FabricLoader.getInstance().isModLoaded("baritone-meteor")
            || FabricLoader.getInstance().isModLoaded("baritone");
    private final MinecraftClient mc;
    private Vec3d destination, waypoint;
    private CompletableFuture<List<BlockPos>> pending;
    private List<BlockPos> path = List.of();
    private int cursor, retry;
    private boolean following, inReach, sprint;
    private ClientPlayerEntity sprinter;

    MapWalk(MinecraftClient mc) { this.mc = mc; }
    boolean driving() { return waypoint != null; }

    void stop() {
        stopSprint();
        destination = waypoint = null;
        following = inReach = false;
        path = List.of();
        if (pending != null) pending.cancel(false);
        pending = null;
        cursor = retry = 0;
    }

    static double distanceSq(Vec3d from, Vec3d to) {
        double dx = to.x - from.x, dz = to.z - from.z;
        return dx * dx + dz * dz;
    }

    void approach(Vec3d target, double radius) {
        if (!target.equals(destination)) { stop(); destination = target; }
        following = inReach = false;
        var from = mc.player.getEntityPos();
        waypoint = null;
        if (distanceSq(from, target) <= radius * radius || !(mc.player.input instanceof KeyboardInput)) return;
        if (pending != null && pending.isDone()) {
            path = pending.getNow(List.of());
            pending = null;
            cursor = 0;
        }
        if (clear(mc.world, from, target)) {
            waypoint = target;
            path = List.of();
            return;
        }
        while (cursor < path.size()) {
            var point = path.get(cursor).toBottomCenterPos();
            if (distanceSq(from, point) < .12) { cursor++; continue; }
            if (clear(mc.world, from, point)) { waypoint = point; return; }
            break;
        }
        if (BARITONE && pending == null && retry-- <= 0) {
            retry = 30;
            pending = MapDetour.find(mc.player.getBlockPos(), BlockPos.ofFloored(target));
        }
    }

    void follow(Vec3d point, boolean reachable) {
        approach(point, .18);
        following = point.equals(waypoint);
        inReach = reachable;
        if (inReach) stopSprint();
    }

    boolean manual() {
        var keys = mc.options;
        return keys.forwardKey.isPressed() || keys.backKey.isPressed()
                || keys.leftKey.isPressed() || keys.rightKey.isPressed();
    }

    private void stopSprint() {
        sprint = false;
        // Releasing the sprint key alone leaves vanilla sprinting as long as W stays down.
        if (sprinter != null && sprinter == mc.player && !mc.options.sprintKey.isPressed())
            sprinter.setSprinting(false);
        sprinter = null;
    }

    void steer(RotationMode mode, boolean allowSprint) {
        var p = mc.player;
        // Screen clicks belong to the UI. MapActions stops the walk for user-owned containers.
        if (mode == RotationMode.NONE || waypoint == null || inReach || p == null || mc.isPaused()
                || mc.getCameraEntity() != p || !(p.input instanceof KeyboardInput) || manual()
                || mc.interactionManager.isBreakingBlock()
                || (mc.currentScreen == null && mc.getOverlay() == null
                && (mc.options.attackKey.isPressed() || mc.options.useKey.isPressed()))) {
            stopSprint();
            return;
        }
        var pos = p.getEntityPos();
        var velocity = p.getVelocity();
        double dx = waypoint.x - pos.x - velocity.x * LOOKAHEAD;
        double dz = waypoint.z - pos.z - velocity.z * LOOKAHEAD;
        double gap = dx * dx + dz * dz;
        // Leave the last steps to the existing centring and braking logic.
        if (gap < .65 * .65 || !RotationManager.steerMapPath(p, mode, heading(dx, dz))) {
            stopSprint();
            return;
        }
        if (allowSprint && gap > 1.5 * 1.5 && !p.isSneaking() && !mc.options.sneakKey.isPressed()) sprint = true;
        else stopSprint();
    }

    static float heading(double dx, double dz) { return (float) Math.toDegrees(Math.atan2(-dx, dz)); }

    // Never drive blindly through an unloaded edge, a hole, or a wall. A detour is
    // only a list of points, and is checked again on the client thread before use.
    private static boolean clear(ClientWorld world, Vec3d from, Vec3d to) {
        int steps = Math.max(1, (int) Math.ceil(Math.sqrt(distanceSq(from, to)) * 2));
        var at = new BlockPos.Mutable();
        for (int i = 1; i <= Math.min(steps, 12); i++) {
            double t = (double) i / steps;
            at.set(from.x + t * (to.x - from.x), to.y, from.z + t * (to.z - from.z));
            if (!world.isChunkLoaded(at)) return false;
            var state = world.getBlockState(at);
            if (!(state.getBlock() instanceof DyedCarpetBlock) && !state.getCollisionShape(world, at).isEmpty()) return false;
            var floor = at.down();
            if (world.getBlockState(floor).getCollisionShape(world, floor).isEmpty()) return false;
            var head = at.up();
            if (!world.getBlockState(head).getCollisionShape(world, head).isEmpty()) return false;
        }
        return true;
    }

    boolean pressed(KeyBinding key) {
        var p = mc.player;
        var keys = mc.options;
        if (RotationManager.steeringMapPath(p)) {
            if (key == keys.sprintKey && sprint) {
                sprinter = p;
                return true;
            }
            return key == keys.forwardKey;
        }
        if (key != keys.forwardKey && key != keys.backKey && key != keys.leftKey && key != keys.rightKey) return false;
        var pos = p.getEntityPos();
        var velocity = p.getVelocity();
        double dx = waypoint.x - pos.x - velocity.x * LOOKAHEAD;
        double dz = waypoint.z - pos.z - velocity.z * LOOKAHEAD;
        if (following && Math.abs(dz) < 1) {
            // Short lookahead holds the centre line even with eight-way camera-relative input.
            double remaining = Math.hypot(dx, dz);
            dx = Math.clamp(dx, -.65, .65);
            if (remaining < .65 && (p.age & 1) != 0) return false;
            if (remaining < .32 && (p.age & 3) != 0) return false;
        }
        if (dx * dx + dz * dz < .012) return false;
        float yaw = ClientSilentRotation.viewYaw(p, p.getYaw());
        int mask = directions(dx, dz, yaw);
        return (mask & (key == keys.forwardKey ? 1 : key == keys.backKey ? 2 : key == keys.leftKey ? 4 : 8)) != 0;
    }

    static int directions(double dx, double dz, float viewYaw) {
        double angle = Math.toRadians(viewYaw);
        double forward = dz * Math.cos(angle) - dx * Math.sin(angle);
        double left = dx * Math.cos(angle) + dz * Math.sin(angle);
        double threshold = Math.max(Math.abs(forward), Math.abs(left)) * .41421356;
        return (Math.abs(forward) > threshold ? forward > 0 ? 1 : 2 : 0)
                | (Math.abs(left) > threshold ? left > 0 ? 4 : 8 : 0);
    }
}
