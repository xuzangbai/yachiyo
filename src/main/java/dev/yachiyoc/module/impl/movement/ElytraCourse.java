package dev.yachiyoc.module.impl.movement;

import dev.yachiyoc.rotation.GlideMotion;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.Vec3d;

/** A camera-relative course. The camera itself never follows the resulting turn. */
record ElytraCourse(float yaw, float pitch) {
    enum Mode { CONTROL, ROTATION }

    static ElytraCourse from(PlayerInput keys, Mode mode, float viewYaw, float viewPitch) {
        int left = Boolean.compare(keys.left(), keys.right());
        int forward = Boolean.compare(keys.forward(), keys.backward());
        int up = Boolean.compare(keys.jump(), keys.sneak());
        double tilt = mode == Mode.ROTATION ? Math.toRadians(viewPitch) : 0;
        double ahead = forward * Math.cos(tilt);
        double rise = up - forward * Math.sin(tilt);
        double horizontal = Math.hypot(left, ahead);
        if (horizontal < 1e-7) {
            if (Math.abs(rise) < 1e-7) return null;
            return new ElytraCourse(viewYaw, rise > 0 ? -90 : 90);
        }
        return new ElytraCourse(viewYaw + (float) Math.toDegrees(Math.atan2(-left, ahead)),
                (float) -Math.toDegrees(Math.atan2(rise, horizontal)));
    }

    Vec3d velocity(double speed) {
        if (Math.abs(pitch) == 90) return new Vec3d(0, pitch < 0 ? speed : -speed, 0);
        return Vec3d.fromPolar(pitch, yaw).multiply(speed);
    }

    boolean horizontal() { return Math.abs(pitch) <= 0.1F; }

    // The rocket ticks after travel. Aim the next glide at the selected altitude, including
    // the climb or descent left over from the previous course. Limit the return to 0.4 blocks/tick.
    float levelPitch(Vec3d velocity, double gravity, int rockets, double heightError) {
        if (rockets <= 0 || !horizontal()) return pitch;
        float up = -90, down = 90;
        if (excessRise(velocity, gravity, rockets, heightError, up) < 0
                || excessRise(velocity, gravity, rockets, heightError, down) > 0)
            return pitch;
        for (int i = 0; i < 15; i++) {
            float mid = (up + down) / 2;
            if (excessRise(velocity, gravity, rockets, heightError, mid) > 0) up = mid;
            else down = mid;
        }
        return (up + down) / 2;
    }

    private double excessRise(Vec3d velocity, double gravity, int rockets, double heightError, float angle) {
        Vec3d look = Vec3d.fromPolar(angle, yaw);
        Vec3d glided = GlideMotion.step(velocity, look, gravity);
        Vec3d boosted = glided.lerp(look.multiply(1.7), 1 - Math.scalb(1.0, -rockets));
        double target = Math.clamp((heightError - glided.y) * 0.25, -0.4, 0.4);
        return GlideMotion.step(boosted, look, gravity).y - target;
    }
}
