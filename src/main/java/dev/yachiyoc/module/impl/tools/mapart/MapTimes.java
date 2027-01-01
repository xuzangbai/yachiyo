package dev.yachiyoc.module.impl.tools.mapart;

import java.util.HashMap;
import java.util.Map;

/** Shared wall-clock times. A sheet stops at handoff, the queue keeps running through the drain. */
final class MapTimes {
    private long started;
    private long sheetStarted;
    private long stopped = -1;
    private final Map<Integer, Long> durations = new HashMap<>();

    MapTimes(long now) {
        started = sheetStarted = now;
    }

    // Move both clocks forward by the time the canvas had no clients.
    void resume(long savedAt, long now) {
        if (stopped >= 0) return;
        started += now - savedAt;
        sheetStarted += now - savedAt;
    }

    MapTimes paused(int index, long now) {
        if (stopped >= 0) return this;
        var copy = new MapTimes(started);
        copy.sheetStarted = sheetStarted;
        copy.durations.putAll(durations);
        copy.finish(index, now, true);
        return copy;
    }

    boolean valid(int finished, boolean complete) {
        if (durations == null || durations.size() != finished || (stopped >= 0) != complete
                || sheetStarted < started) return false;
        for (int i = 0; i < finished; i++) {
            Long elapsed = durations.get(i);
            if (elapsed == null || elapsed < 0) return false;
        }
        return true;
    }

    void next(long now) { sheetStarted = now; }

    void finish(int index, long now, boolean last) {
        if (stopped >= 0) return;
        durations.putIfAbsent(index, Math.max(0, now - sheetStarted));
        if (last) stopped = now;
    }

    String sheet(int index, long now) {
        Long elapsed = durations.get(index);
        if (elapsed != null) return format(elapsed);
        return stopped < 0 ? format(now - sheetStarted) : "--:--";
    }

    String total(long now) { return format((stopped < 0 ? now : stopped) - started); }

    private static String format(long millis) {
        long seconds = Math.max(0, millis / 1000);
        String minutes = pad(seconds / 60 % 60) + ":" + pad(seconds % 60);
        return seconds < 3600 ? minutes : pad(seconds / 3600) + ":" + minutes;
    }

    private static String pad(long n) { return n < 10 ? "0" + n : Long.toString(n); }
}
