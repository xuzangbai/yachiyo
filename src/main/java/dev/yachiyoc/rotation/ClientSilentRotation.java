package dev.yachiyoc.rotation;

import dev.yachiyoc.mixin.ClientPlayerEntityAccessor;
import dev.yachiyoc.mixin.InputAccessor;
import dev.yachiyoc.mixin.LivingEntityMovementAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;

/** Independent camera and movement correction for the winning client-silent turn. */
public final class ClientSilentRotation {
    private static ClientSilentRotation current;

    private final ClientPlayerEntity player;
    private float viewYaw;
    private float viewPitch;

    private ClientSilentRotation(ClientPlayerEntity player) {
        this.player = player;
        viewYaw = player.getYaw();
        viewPitch = player.getPitch();
    }

    static void begin(ClientPlayerEntity player, float yaw, float pitch) {
        current = new ClientSilentRotation(player);
        player.setYaw(yaw);
        player.setPitch(pitch);
        player.setHeadYaw(yaw);
        player.setBodyYaw(yaw);
    }

    public static boolean controls(Entity entity) {
        return current != null && current.player == entity;
    }

    public static float viewYaw(Entity entity, float original) {
        return controls(entity) ? current.viewYaw : original;
    }

    public static float viewPitch(Entity entity, float original) {
        return controls(entity) ? current.viewPitch : original;
    }

    /** Mouse.updateMouse has already applied sensitivity, smoothing and inversion. */
    public static boolean mouse(ClientPlayerEntity player, double dx, double dy) {
        if (!controls(player)) return false;
        current.viewYaw += (float) dx * 0.15F;
        current.viewPitch = MathHelper.clamp(current.viewPitch + (float) dy * 0.15F, -90, 90);
        return true;
    }

    public static PlayerInput movement(Input input, PlayerInput keys) {
        ClientSilentRotation active = current;
        if (active == null || active.player.input != input || active.player.hasVehicle()) return keys;
        RotationManager.beforeInput(active.player, keys, active.viewYaw);
        if (current != active) return keys;
        return compensate(keys, active.player.getYaw() - active.viewYaw);
    }

    /** When several points on a target are suitable, prefer the one closest to a keyboard direction. */
    public static float alignYaw(float viewYaw, float aimYaw, float allowance) {
        float delta = MathHelper.wrapDegrees(aimYaw - viewYaw);
        float error = delta - keyboardYaw(delta);
        return aimYaw - MathHelper.clamp(error, -allowance, allowance);
    }

    private static float keyboardYaw(float difference) {
        return Math.round(MathHelper.wrapDegrees(difference) / 45.0F) * 45.0F;
    }

    /** The per-tick acceleration for ordinary walking or falling. Other travel modes use their own physics. */
    public static float inputSpeed(ClientPlayerEntity player, PlayerInput keys) {
        if ((keys.forward() == keys.backward() && keys.left() == keys.right())
                || player.hasVehicle() || player.isGliding() || player.isTouchingWater()
                || player.isInLava() || player.isClimbing() || player.getAbilities().flying) return 0;
        float friction = player.isOnGround()
                ? player.getEntityWorld().getBlockState(player.getVelocityAffectingPos()).getBlock().getSlipperiness()
                : 1.0F;
        return ((LivingEntityMovementAccessor) player).yachiyoc$movementSpeed(friction);
    }

    /** Preview a candidate using fresh raw keys each time. Vanilla alone moves the player. */
    public static Vec3d inputAcceleration(ClientPlayerEntity player, PlayerInput raw, float viewYaw,
                                          float aimYaw, float speed) {
        Vec2f input = movementInput(raw, viewYaw, aimYaw);
        Vec2f scaled = ((ClientPlayerEntityAccessor) player).yachiyoc$movementFactors(input);
        return new Vec3d(scaled.x, 0, scaled.y).multiply(speed).rotateY(-aimYaw * MathHelper.RADIANS_PER_DEGREE);
    }

    static Vec2f movementInput(PlayerInput raw, float viewYaw, float aimYaw) {
        return movementVector(compensate(raw, aimYaw - viewYaw));
    }

    // KeyboardInput derives this vector itself. A pathing input has already computed both fields.
    static void applyPathInput(Input input, PlayerInput raw, float courseYaw, float aimYaw) {
        setPathKeys(input, compensate(raw, aimYaw - courseYaw));
    }

    static void setPathKeys(Input input, PlayerInput keys) {
        ((InputAccessor) input).yachiyoc$setMovementVector(movementVector(keys));
        input.playerInput = keys;
    }

    private static Vec2f movementVector(PlayerInput keys) {
        return new Vec2f(Boolean.compare(keys.left(), keys.right()),
                Boolean.compare(keys.forward(), keys.backward())).normalize();
    }

    // Both the local movement vector and the input sent by vanilla must use the same keys.
    // A positive yaw turns right, so W becomes left at +90 degrees.
    static PlayerInput compensate(PlayerInput keys, float yawDifference) {
        int forward = Boolean.compare(keys.forward(), keys.backward());
        int left = Boolean.compare(keys.left(), keys.right());
        if (forward == 0 && left == 0) return keys;
        float yaw = keyboardYaw(yawDifference);
        if (yaw == 0) return keys;
        double angle = Math.toRadians(yaw);
        double sin = Math.sin(angle);
        double cos = Math.cos(angle);
        double f = forward * cos - left * sin;
        double l = left * cos + forward * sin;
        return new PlayerInput(f > 0.5, f < -0.5, l > 0.5, l < -0.5,
                keys.jump(), keys.sneak(), keys.sprint());
    }

    static void cancel() {
        ClientSilentRotation turn = current;
        current = null;
        if (turn == null || MinecraftClient.getInstance().player != turn.player) return;
        ClientPlayerEntity player = turn.player;
        float yaw = RotationManager.yawNear(player.getYaw(), turn.viewYaw);
        player.setYaw(yaw);
        player.setPitch(turn.viewPitch);
        player.lastYaw = yaw;
        player.lastPitch = turn.viewPitch;
        player.setHeadYaw(yaw);
        player.setBodyYaw(yaw);
    }
}
