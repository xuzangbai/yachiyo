package dev.yachiyoc.module.impl.tools.elytra;

import java.util.function.IntSupplier;

final class RocketBoostTimer {
    private long endTick = Long.MIN_VALUE;
    private long verifyTick;
    private int pendingSequence = -1, before;

    boolean ready(long tick, double intervalSeconds) {
        return tick >= endTick + Math.round(intervalSeconds * 20);
    }

    void launched(long tick, int flightDuration, int latencyMillis, int sequence, int rocketCount) {
        // Until the server's rocket is visible, allow for a round trip and its longest vanilla burn.
        // Vanilla adds up to 11 random ticks and removes the rocket on the following tick.
        long maxBurnTicks = 10L * (1 + flightDuration) + 12;
        long response = tick + Math.ceilDiv(Math.max(0, latencyMillis), 50);
        endTick = response + maxBurnTicks;
        pendingSequence = rocketCount > 0 ? sequence : -1; // Creative doesn't consume rockets.
        before = rocketCount;
        verifyTick = response + 6;
    }

    // Local use succeeds even if the server had a different slot selected. Only retry once
    // the server has processed the use and had time to send the entity or the reduced stack.
    boolean checkLaunch(long tick, int acknowledged, IntSupplier count) {
        if (pendingSequence < 0 || acknowledged < pendingSequence || tick < verifyTick) return false;
        pendingSequence = -1;
        if (tick >= endTick || count.getAsInt() != before) return false;
        endTick = Long.MIN_VALUE;
        return true;
    }

    void observeActive(long tick) {
        pendingSequence = -1;
        // The first tick without an attached rocket starts the post-boost interval.
        endTick = tick + 1;
    }
}
