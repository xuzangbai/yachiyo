package dev.yachiyoc.module.impl.tools.elytra;

final class RocketBoostTimer {
    private long endTick = Long.MIN_VALUE;

    boolean ready(long tick, double intervalSeconds) {
        return tick >= endTick + Math.round(intervalSeconds * 20);
    }

    void launched(long tick, int flightDuration, int latencyMillis) {
        // Until the server's rocket is visible, allow for a round trip and its longest vanilla burn.
        // Vanilla adds up to 11 random ticks and removes the rocket on the following tick.
        long maxBurnTicks = 10L * (1 + flightDuration) + 12;
        endTick = tick + Math.ceilDiv(Math.max(0, latencyMillis), 50) + maxBurnTicks;
    }

    void observeActive(long tick) {
        // The first tick without an attached rocket starts the post-boost interval.
        endTick = tick + 1;
    }
}
