package dev.yachiyoc.item;

import dev.yachiyoc.item.ItemSwitchSettings.Mode;

import java.util.LinkedHashMap;

/**
 * One owner per tick. A grant covers a whole synchronous transfer, including the
 * last cursor click. Callers retry from live slots, never replay saved slot IDs.
 */
final class SwitchGate {
    private final ItemSwitchSettings settings;
    private final LinkedHashMap<Object, Long> waiting = new LinkedHashMap<>();
    private Object granted, waitingForInput;
    private long tick;
    private boolean sampled;
    private int idleTicks;

    SwitchGate(ItemSwitchSettings settings) {
        this.settings = settings;
    }

    void beginTick() {
        granted = null;
        sampled = false;
        // Remember the order of callers, never the operations or slot IDs.
        // An end-of-tick caller gets one more tick to renew its request.
        tick++;
        if (!waiting.isEmpty()) waiting.values().removeIf(last -> last < tick - 1);
    }

    // Automatic movement may yield even in player-first mode. Only item-first
    // can suppress the player's own movement. Legacy never needs a quiet stance.
    boolean needsIdleInput() {
        return settings.usesTickDelay() && waitingForInput != null && waiting.containsKey(waitingForInput);
    }

    boolean sample(boolean active) {
        if (sampled) return false;
        sampled = true;
        boolean pause = settings.mode() != Mode.PLAYER_FIRST && waitingForInput != null && waiting.containsKey(waitingForInput);
        waitingForInput = null;
        if (settings.usesTickDelay()) {
            idleTicks = active && !pause ? 0 : Math.min(settings.ticks(), idleTicks + 1);
        }
        return pause;
    }

    boolean acquire(Object owner, boolean active) {
        return acquire(owner, active, false);
    }

    boolean acquire(Object owner, boolean active, boolean sprinting) {
        if (!settings.enabled()) return true;
        Object first = granted != null ? granted : waiting.isEmpty() ? null : waiting.sequencedKeySet().getFirst();
        if (first != null && first != owner) {
            waiting.put(owner, tick);
            return false;
        }
        if (active) idleTicks = 0;
        // Legacy swaps can proceed as soon as sprint stops, even with other keys held.
        if (sprinting || (settings.usesTickDelay() && idleTicks < settings.ticks())) {
            waiting.put(owner, tick);
            waitingForInput = owner;
            return false;
        }
        granted = owner;
        cancel(owner);
        return true;
    }

    void cancel(Object owner) {
        waiting.remove(owner);
        if (waitingForInput == owner) waitingForInput = null;
    }
}
