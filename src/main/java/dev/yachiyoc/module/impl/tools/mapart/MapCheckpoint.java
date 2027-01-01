package dev.yachiyoc.module.impl.tools.mapart;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;

import static java.nio.file.StandardCopyOption.*;

/** One ordered print run. Earlier indices are finished even when several sheets have identical colors. */
final class MapCheckpoint {
    private static final Gson JSON = new Gson();
    static final String FILE = "progress.json";

    enum Stage { PRINTING, DELIVERY, CLEARING, WAITING, COMPLETE }
    record Sheet(String name, String fingerprint) {}
    record Delivery(String player, int map, long box, boolean triggered) {}

    final int version;
    final String run;
    final List<Sheet> queue;
    final MapTimes times;
    int index;
    long savedAt, nextAt;
    Stage stage;
    Delivery delivery;

    MapCheckpoint(List<Sheet> queue, long now) {
        version = 1;
        run = UUID.randomUUID().toString();
        this.queue = queue;
        times = new MapTimes(now);
        stage = Stage.PRINTING;
    }

    static List<Sheet> describe(List<MapSheet> sheets) {
        return sheets.stream().map(s -> new Sheet(s.name(), s.fingerprint())).toList();
    }

    static MapCheckpoint read(Path directory) throws IOException {
        var value = read(directory.resolve(FILE), MapCheckpoint.class);
        if (value == null) return null;
        if (value.version != 1 || value.run == null || value.queue == null || value.queue.isEmpty()
                || value.queue.stream().anyMatch(s -> s == null || s.name() == null || s.fingerprint() == null)
                || value.times == null || value.stage == null || value.savedAt <= 0
                || value.index < 0 || value.index > value.queue.size()
                || (value.index == value.queue.size()) != (value.stage == Stage.COMPLETE)
                || (value.stage == Stage.DELIVERY) != (value.delivery != null)
                || value.delivery != null && value.delivery.player() == null
                || (value.stage == Stage.WAITING) != (value.nextAt > 0)
                || value.stage == Stage.WAITING && value.index + 1 >= value.queue.size()
                || !value.times.valid(value.index + (value.stage == Stage.WAITING ? 1 : 0), value.stage == Stage.COMPLETE))
            throw new Invalid();
        return value;
    }

    void save(Path directory, long now) throws IOException {
        savedAt = now;
        write(directory.resolve(FILE), this);
    }

    static <T> T read(Path path, Class<T> type) throws IOException {
        try {
            T value = JSON.fromJson(Files.readString(path), type);
            if (value == null) throw new Invalid();
            return value;
        } catch (NoSuchFileException absent) {
            return null;
        } catch (JsonParseException bad) {
            throw new Invalid(bad);
        }
    }

    // The caller holds the canvas lock. Readers always see an entire file, including during a switch.
    static void write(Path target, Object value) throws IOException {
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temp, JSON.toJson(value));
        try {
            Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target, REPLACE_EXISTING);
        }
    }

    static final class Invalid extends IOException {
        Invalid() {}
        Invalid(Exception cause) { super(cause); }
    }
}
