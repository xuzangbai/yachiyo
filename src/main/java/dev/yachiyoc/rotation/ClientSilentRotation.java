package dev.yachiyoc.rotation;

import dev.yachiyoc.net.ServerMovementState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;

/** One real turn, from the request through vanilla movement and the following action. */
public final class ClientSilentRotation {
    private static ClientSilentRotation current;

    private final ClientPlayerEntity player;
    private final float yaw;
    private final float pitch;
    private Runnable pendingAction;
    private float viewYaw;
    private float viewPitch;
    private boolean moved;
    private boolean waited;

    private ClientSilentRotation(ClientPlayerEntity player, float yaw, float pitch, Runnable action) {
        this.player = player;
        this.pendingAction = action;
        viewYaw = player.getYaw();
        viewPitch = player.getPitch();
        this.yaw = viewYaw + MathHelper.wrapDegrees(yaw - viewYaw);
        this.pitch = MathHelper.clamp(pitch, -90, 90);
    }

    static void begin(ClientPlayerEntity player, float yaw, float pitch, Runnable action) {
        ServerMovementState.ensure(player);
        current = new ClientSilentRotation(player, yaw, pitch, action);
        player.setYaw(current.yaw);
        player.setPitch(current.pitch);
        player.setHeadYaw(current.yaw);
        player.setBodyYaw(current.yaw);
    }

    static boolean active() {
        return current != null;
    }

    static boolean hasPendingAction() {
        return current != null && current.pendingAction != null;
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
        if (current == null || current.player.input != input || current.player.hasVehicle()) return keys;
        return compensate(keys, current.player.getYaw() - current.viewYaw);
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

    static void afterMovement(ClientPlayerEntity player) {
        if (controls(player)) current.moved = true;
    }

    static void startTick(ClientPlayerEntity player) {
        ClientSilentRotation turn = current;
        if (turn == null) return;
        if (player != turn.player || !player.isAlive() || player.isRemoved()) {
            cancel();
            return;
        }
        // A request after movement can wait for one player tick, never indefinitely.
        if (!turn.moved && !player.hasVehicle() && !turn.waited) {
            turn.waited = true;
            return;
        }
        try {
            if ((turn.moved || player.hasVehicle()) && ServerMovementState.hasSnapshot(player)
                    && !ServerMovementState.rotationDiffers(turn.yaw, turn.pitch)) {
                // A callback such as PacketMine checks for outstanding turns before acting.
                Runnable action = turn.pendingAction;
                turn.pendingAction = null;
                action.run();
            }
        } finally {
            if (current == turn) cancel();
        }
    }

    public static void cancel() {
        ClientSilentRotation turn = current;
        current = null;
        if (turn == null || MinecraftClient.getInstance().player != turn.player) return;
        ClientPlayerEntity player = turn.player;
        player.setYaw(turn.viewYaw);
        player.setPitch(turn.viewPitch);
        player.lastYaw = turn.viewYaw;
        player.lastPitch = turn.viewPitch;
        player.setHeadYaw(turn.viewYaw);
        player.setBodyYaw(turn.viewYaw);
    }
}
