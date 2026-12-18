package dev.yachiyoc.rotation;

import net.minecraft.util.math.Vec3d;

/** One unpowered elytra step, shared by route planning and aiming. Vanilla moves the actual player. */
public final class GlideMotion {
    private GlideMotion() {}

    public static Vec3d step(Vec3d velocity, Vec3d look, double gravity) {
        Vec3d forward = new Vec3d(look.x, 0, look.z).normalize();
        return step(velocity, forward, gravity, look.horizontalLengthSquared(), Math.max(0, look.y));
    }

    // Vanilla elytra gravity, lift, yaw response and drag for a tick at a fixed look angle.
    public static Vec3d step(Vec3d velocity, Vec3d forward, double gravity, double lift, double noseUp) {
        double speed = velocity.horizontalLength();
        double y = velocity.y + gravity * (0.75 * lift - 1);
        double dive = Math.max(0, -y) * 0.1 * lift;
        double climb = speed * noseUp * 0.04;
        double x = velocity.x + forward.x * (dive - climb);
        double z = velocity.z + forward.z * (dive - climb);
        return new Vec3d((x + (forward.x * speed - x) * 0.1) * 0.99,
                (y + dive + climb * 3.2) * 0.98, (z + (forward.z * speed - z) * 0.1) * 0.99);
    }
}
