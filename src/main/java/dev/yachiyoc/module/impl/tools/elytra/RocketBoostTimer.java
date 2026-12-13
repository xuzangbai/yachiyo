package dev.yachiyoc.module.impl.tools.elytra;

final class RocketBoostTimer {
    private long endTick = Long.MIN_VALUE;
    private long earliestEndTick = Long.MIN_VALUE;

    boolean ready(long tick, double intervalSeconds) {
        return tick >= endTick + Math.round(intervalSeconds * 20);
    }

    void launched(long tick, int flightDuration, int latencyMillis) {
        // Vanilla removes the rocket when life exceeds the base duration plus 0..11 random ticks.
        // Inventory updates and interaction acknowledgements cannot establish when thrust ended.
        earliestEndTick = tick + 10L * (1 + flightDuration) + 1;
        endTick = earliestEndTick + 11 + Math.ceilDiv(Math.max(0, latencyMillis), 50);
    }

    void observeActive(long tick) {
        // Keep the full fallback if tracking stops before the shortest possible burn.
        // Otherwise the first tick without an attached rocket starts the configured interval.
        if (tick + 1 >= earliestEndTick) endTick = tick + 1;
    }
}
