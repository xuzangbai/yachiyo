package dev.yachiyoc.easteregg;

import net.minecraft.util.math.Vec3d;

import java.util.random.RandomGenerator;

/** Only the hour-long cooldown uses wall time, so it survives a client restart. */
final class HimTiming {
    static final long COOLDOWN_MS = 3_600_000L;
    private static final long ZOOM_IN_MS = 180;
    private static final long ZOOM_OUT_MS = 320;
    private static final long NONE = Long.MIN_VALUE;

    private Vec3d anchor;
    private long readyAt;
    private long nextAttempt;
    private long noticed = NONE;
    private long vanished = NONE;

    boolean ready(Vec3d feet, long now, RandomGenerator random) {
        // Compare against the original position so slow movement cannot accumulate.
        if (anchor == null || feet.squaredDistanceTo(anchor) > 0.05 * 0.05) {
            anchor = feet;
            readyAt = now + random.nextLong(30_000, 120_001);
            nextAttempt = readyAt;
        }
        if (now < nextAttempt) return false;
        nextAttempt = now + 1_000; // No valid ground nearby. Retry without spending the cooldown.
        return true;
    }

    /** -1 when not standing still, 0 when waiting for a suitable spawn location. */
    long secondsUntilReady(long now) {
        return anchor == null ? -1 : Math.max(0L, Math.ceilDiv(readyAt - now, 1000L));
    }

    void reset() {
        anchor = null;
        noticed = vanished = NONE;
    }

    boolean focusing() {
        return noticed != NONE;
    }

    void notice(long now) {
        if (!focusing()) noticed = now;
    }

    boolean shouldVanish(long now) {
        return focusing() && vanished == NONE && now - noticed >= ZOOM_IN_MS;
    }

    void vanish(long now) {
        vanished = now;
    }

    boolean finished(long now) {
        return vanished != NONE && now - vanished >= ZOOM_OUT_MS;
    }

    float fov(float original, long now) {
        if (!focusing() || original <= 18) return original;
        float progress = vanished == NONE ? (float) (now - noticed) / ZOOM_IN_MS
                : 1 - (float) (now - vanished) / ZOOM_OUT_MS;
        float t = Math.clamp(progress, 0, 1);
        float target = Math.max(18, original * 0.38F);
        return original + (target - original) * t * t * (3 - 2 * t);
    }
}
