package dev.yachiyoc.rotation;

import dev.yachiyoc.mixin.ClientPlayerEntityAccessor;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;

/** Measures cross-track error from the actual position after the last move. */
final class PreciseMovement {
    private static final Vec2f STRAIGHT = new Vec2f(0, 1);
    private static final Vec2f DIAGONAL = new Vec2f(1, 1).normalize();
    private static final double KEY_BOUNDARY = Math.sin(Math.toRadians(22.5));
    private static final double MAX_SIDE_FRACTION = Math.sin(Math.toRadians(45));
    private Input provider;
    private int age;
    private int previousForward, previousLeft;
    private float courseYaw;
    private double originX, originZ;

    void reset() {
        provider = null;
        previousForward = previousLeft = 0;
    }

    void observe(Input input, PlayerInput keys) {
        if (provider == input && alignment(keys) == 0) reset();
    }

    // Reversing (e.g. W to S) keeps the same line but exchanges its left and right.
    private int alignment(PlayerInput keys) {
        int forward = Boolean.compare(keys.forward(), keys.backward());
        int left = Boolean.compare(keys.left(), keys.right());
        if (forward == 0 && left == 0) return 0;
        if (forward == previousForward && left == previousLeft) return 1;
        if (forward == -previousForward && left == -previousLeft) return -1;
        return 0;
    }

    private boolean sameView(float yaw) {
        return Math.abs(MathHelper.wrapDegrees(yaw - courseYaw)) <= 0.5F;
    }

    Sample sample(ClientPlayerEntity player, PlayerInput keys, float viewYaw) {
        float speed = ClientSilentRotation.inputSpeed(player, keys);
        if (speed <= 0) {
            reset();
            return null;
        }
        if (provider != player.input || player.age < age || player.age - age > 20) reset();
        provider = player.input;
        age = player.age;
        var factors = (ClientPlayerEntityAccessor) player;
        return sample(keys, viewYaw, player.getEntityPos(), player.getVelocity(),
                speed * factors.yachiyoc$movementFactors(STRAIGHT).length(),
                speed * factors.yachiyoc$movementFactors(DIAGONAL).length());
    }

    Sample returnSample(ClientPlayerEntity player, PlayerInput keys) {
        if (provider != player.input || player.age != age + 1 || keys.jump() || player.horizontalCollision
                || !sameView(player.getYaw()) || alignment(keys) != 1) return null;
        return sample(player, keys, player.getYaw());
    }

    Sample sample(PlayerInput raw, float viewYaw, Vec3d position, Vec3d velocity, double straight, double diagonal) {
        if (alignment(raw) == 0 || !sameView(viewYaw)) {
            originX = position.x;
            originZ = position.z;
            courseYaw = viewYaw;
        }
        previousForward = Boolean.compare(raw.forward(), raw.backward());
        previousLeft = Boolean.compare(raw.left(), raw.right());
        // The line belongs to the camera and raw keys, never to the current attack target.
        double heading = Math.toRadians(MathHelper.wrapDegrees(courseYaw)) - Math.atan2(previousLeft, previousForward);
        double rightX = -Math.cos(heading), rightZ = -Math.sin(heading);
        double offset = (position.x - originX) * rightX + (position.z - originZ) * rightZ;
        double sideways = velocity.x * rightX + velocity.z * rightZ;
        return new Sample(offset, sideways, straight, diagonal);
    }

    record Adjustment(PlayerInput keys, float yaw) {}

    /** One measurement shared by all aim candidates and the final input of this turn. */
    record Sample(double offset, double sideways, double straight, double diagonal) {
        boolean settled() {
            return Math.abs(offset) < .0002 && Math.abs(sideways) < .0002;
        }

        // Limit how fast we close on the line, even when a hit has pushed us far away.
        private double correction(double error, double speed) {
            return MathHelper.clamp(error, -speed, speed) + sideways;
        }

        Adjustment adjust(PlayerInput raw) {
            double speed = speed(raw);
            if (speed <= 0 || settled()) return new Adjustment(raw, 0);
            double correction = correction(offset, speed);
            // Coarse correction belongs to the keyboard. Only the remainder needs a turn.
            float step = Math.abs(correction) > speed * KEY_BOUNDARY ? Math.copySign(45F, (float) correction) : 0;
            PlayerInput keys = ClientSilentRotation.compensate(raw, step);
            double side = MathHelper.clamp(correction / speed(keys), -MAX_SIDE_FRACTION, MAX_SIDE_FRACTION);
            float yaw = step - (float) Math.toDegrees(Math.asin(side));
            return new Adjustment(keys, MathHelper.clamp(yaw, -22.49F, 22.49F));
        }

        PlayerInput choose(PlayerInput raw, float difference) {
            float nearest = ClientSilentRotation.keyboardYaw(difference);
            float error = MathHelper.wrapDegrees(difference) - nearest;
            PlayerInput first = ClientSilentRotation.compensate(raw, nearest);
            if (first.forward() == first.backward() && first.left() == first.right()) return first;

            // Discrete keys make larger corrections than a free turn. Ease off near the line.
            double speed = speed(first);
            double correction = correction(.65 * offset, speed);
            boolean displaced = Math.abs(offset) >= speed || Math.abs(sideways) >= speed;
            if (!displaced && Math.abs(error) < 1.0e-4F) return first;
            float step = Math.copySign(45.0F, displaced ? (float) correction : error);
            PlayerInput other = ClientSilentRotation.compensate(raw, nearest + step);
            return mismatch(other, error - step, correction) < mismatch(first, error, correction) ? other : first;
        }

        private double mismatch(PlayerInput keys, float error, double correction) {
            return Math.abs(correction + speed(keys) * Math.sin(Math.toRadians(error)));
        }

        private double speed(PlayerInput keys) {
            return keys.forward() != keys.backward() && keys.left() != keys.right() ? diagonal : straight;
        }
    }
}
