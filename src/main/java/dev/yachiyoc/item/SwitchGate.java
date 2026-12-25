package dev.yachiyoc.item;

import dev.yachiyoc.item.ItemSwitchSettings.Mode;

import java.util.LinkedHashMap;

/**
 * One owner per tick. A grant covers a whole synchronous transfer, including the
 * last cursor click. Callers retry from live slots, never replay saved slot IDs.
 */
final class SwitchGate {
    private final SwitchBoard<Mode> board;
    private final LinkedHashMap<SwitchSource, Long> waiting = new LinkedHashMap<>();
    private SwitchSource granted, waitingForInput, pausedFor;
    private Mode pauseMode;
    private long tick;
    private boolean sampled;
    private int idleTicks, pausedTicks;

    SwitchGate(ItemSwitchSettings settings) {
        board = settings.board();
    }

    void beginTick() {
        granted = null;
        pauseMode = null;
        sampled = false;
        // Remember the order of callers, never the operations or slot IDs.
        // An end-of-tick caller gets one more tick to renew its request.
        tick++;
        if (!waiting.isEmpty()) waiting.values().removeIf(last -> last < tick - 1);
        if (waitingForInput != null && !waiting.containsKey(waitingForInput)) waitingForInput = null;
    }

    // Automatic movement may yield even in player-first mode. Only item-first
    // can suppress the player's own movement. Legacy never needs a quiet stance.
    boolean needsIdleInput() {
        return waitingForInput != null && board.mode(waitingForInput).timed();
    }

    boolean sample(boolean active) {
        if (sampled) return false;
        sampled = true;
        SwitchSource owner = waitingForInput;
        waitingForInput = null;
        if (owner != null && board.mode(owner) != Mode.PLAYER_FIRST) {
            pauseMode = board.mode(owner);
        }
        // Only the requesting source gets credit for forced pauses. Player-first always
        // observes the unmodified input, even while another source is holding movement.
        if (pauseMode == Mode.ITEM_FIRST) {
            pausedTicks = Math.min(ItemSwitchSettings.MAX_TICKS, 1 + (pausedFor == owner ? pausedTicks : idleTicks));
            pausedFor = owner;
        } else {
            pausedFor = null;
            pausedTicks = 0;
        }
        idleTicks = active ? 0 : Math.min(ItemSwitchSettings.MAX_TICKS, idleTicks + 1);
        return pauseMode != null;
    }

    Mode pauseMode() { return pauseMode; }

    boolean acquire(SwitchSource owner, boolean active) {
        return acquire(owner, active, false);
    }

    boolean acquire(SwitchSource owner, boolean active, boolean sprinting) {
        if (!board.enabled() || granted == owner) return true;
        if (granted != null || queuedBehindAnother(owner, active, sprinting)) {
            waiting.put(owner, tick);
            return false;
        }
        if (active) idleTicks = 0;
        int quiet = pausedFor == owner && !active ? Math.max(idleTicks, pausedTicks) : idleTicks;
        // Legacy swaps can proceed as soon as sprint stops, even with other keys held.
        if (sprinting || (board.mode(owner).timed() && quiet < board.ticks(owner))) {
            waiting.put(owner, tick);
            if (waitingForInput == null || board.mode(owner) != Mode.PLAYER_FIRST) waitingForInput = owner;
            return false;
        }
        granted = owner;
        cancel(owner);
        return true;
    }

    private boolean queuedBehindAnother(SwitchSource owner, boolean active, boolean sprinting) {
        if (waiting.isEmpty()) return false;
        // A player-first caller can wait indefinitely during movement. Keep its place
        // for the first real idle window without blocking a different policy until then.
        for (var earlier : waiting.keySet()) {
            if (earlier == owner) break;
            if (board.mode(earlier) != Mode.PLAYER_FIRST) return true;
            boolean idle = !active && !sprinting;
            if (idle && idleTicks >= board.ticks(earlier)) return true;
            if (board.mode(owner) == Mode.PLAYER_FIRST && (!idle || idleTicks < board.ticks(owner))) return true;
        }
        return false;
    }

    void cancel(SwitchSource owner) {
        waiting.remove(owner);
        if (waitingForInput == owner) waitingForInput = null;
        if (pausedFor == owner) pausedFor = null;
    }
}
