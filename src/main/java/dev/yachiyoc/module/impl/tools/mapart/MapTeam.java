package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.locks.LockSupport;

import static dev.yachiyoc.module.impl.tools.mapart.MapCheckpoint.Stage.*;
import static java.nio.file.StandardOpenOption.*;

/** Live workers and observations expire. The ordered queue and its handoff state survive all clients. */
final class MapTeam {
    static final long LEASE = 6000;
    private static final String BOARD = "board.json";
    private final String member = UUID.randomUUID().toString();
    private final String player;
    private final List<MapCheckpoint.Sheet> queue;
    private final Path directory;
    private final boolean resume;
    private String run;
    private long renewed;

    private static final class Board {
        String run;
        int index, lanes;
        Map<String, Worker> workers = new LinkedHashMap<>();
        String pixels, leader;
        long stableSince;

        void expire(long now) {
            // Clients sample their tick time before contending for the lock, so timestamps can overlap.
            workers.values().removeIf(w -> now - w.last >= LEASE || w.last - now >= LEASE);
            if (leader != null && !workers.containsKey(leader)) leader = null;
        }

        void clearLanes(int sheet) {
            index = sheet;
            leader = pixels = null;
            stableSince = 0;
            workers.values().forEach(w -> {
                w.tile = -1;
                w.wet = w.busy = false;
            });
        }
    }

    private static final class Worker {
        int tile = -1;
        long last;
        boolean busy, wet, north;
    }

    record Assignment(int index, int tile, BitSet others, int players, boolean leader, long nextAt,
                      MapTimes times, MapCheckpoint.Stage stage, MapCheckpoint.Delivery delivery) {}

    MapTeam(Path directory, List<MapSheet> sheets, boolean resume, String player) {
        this.directory = directory;
        this.queue = MapCheckpoint.describe(sheets);
        this.resume = resume;
        this.player = player;
    }

    static Path directory(Path root, String platform) {
        return root.resolve(UUID.nameUUIDFromBytes((platform + "/lanes").getBytes(StandardCharsets.UTF_8)).toString());
    }

    boolean valid(long now) { return renewed != 0 && now >= renewed && now - renewed < LEASE - 1000; }

    // Register first so a late joiner never scans, walks or prints against its own idea of the sheet.
    Assignment join(int lanes, long now) throws IOException {
        return update(-1, lanes, null, null, false, false, now);
    }

    Assignment sync(int index, MapProgress progress, BlockPos player, boolean busy, boolean available, long now)
            throws IOException {
        return update(index, progress.lanes(), progress, player, busy, available, now);
    }

    private Assignment update(int index, int lanes, MapProgress progress, BlockPos pos, boolean busy,
                              boolean available, long now) throws IOException {
        if (run == null) Files.createDirectories(directory);
        try (var channel = FileChannel.open(directory.resolve("lock"), CREATE, WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) return null;
            Board board = board(directory);
            var state = current(board, now);
            if (board.index != state.index) board.clearLanes(state.index);
            if (board.lanes != lanes && (progress == null || state.index == index)) {
                if (board.workers.keySet().stream().anyMatch(id -> !id.equals(member))) throw new Conflict();
                board.lanes = lanes;
                board.workers.values().forEach(worker -> worker.tile = -1);
            }
            Worker me = board.workers.computeIfAbsent(member, k -> new Worker());
            me.last = now;
            var taken = new BitSet();
            if (index == state.index && progress != null) {
                me.busy = busy;
                me.wet = progress.wet();
                if (state.stage == WAITING) advance(state, board, now);
                if (index == state.index && state.stage == PRINTING) {
                    for (var w : board.workers.values()) if (w != me && w.tile >= 0) taken.set(w.tile);
                    assign(board, me, progress, pos, taken, available, now);
                } else if (state.stage == CLEARING || state.stage == DELIVERY) {
                    if (board.leader == null && available && (state.delivery == null || player.equals(state.delivery.player())))
                        board.leader = member;
                }
            }
            if (now - state.savedAt >= 5000 && state.stage != COMPLETE) state.save(directory, now);
            MapCheckpoint.write(directory.resolve(BOARD), board);
            renewed = now;
            run = state.run;
            return new Assignment(state.index, me.tile, taken, board.workers.size(), member.equals(board.leader),
                    state.nextAt, state.times, state.stage, state.delivery);
        }
    }

    private MapCheckpoint current(Board board, long now) throws IOException {
        var state = MapCheckpoint.read(directory);
        // Never let a stalled client recreate a run that another client completed or reset.
        if (run != null && (state == null || !run.equals(state.run))) throw new Conflict();
        boolean returning = board.workers.containsKey(member);
        long last = board.workers.values().stream().mapToLong(w -> w.last).max().orElse(0);
        board.expire(now);
        if (!board.workers.isEmpty()) {
            if (state == null || !state.run.equals(board.run) || !queue.equals(state.queue)) throw new Conflict();
            return state;
        }
        if (run == null && (state == null || state.stage == COMPLETE || !resume)) {
            state = new MapCheckpoint(queue, now);
        } else {
            if (!queue.equals(state.queue)) throw new Changed();
            if (!returning) {
                long paused = state.run.equals(board.run) ? Math.max(last, state.savedAt) : state.savedAt;
                state.times.resume(paused, now);
            }
        }
        state.save(directory, now);
        board.run = state.run;
        board.clearLanes(state.index);
        return state;
    }

    private void advance(MapCheckpoint state, Board board, long now) throws IOException {
        // Each client can see a different set of chunks. Never start the next sheet into flowing water.
        if (board.workers.values().stream().anyMatch(w -> w.wet)) {
            if (state.nextAt >= now + 1200) return;
            state.nextAt = now + 1200;
        } else {
            if (now < state.nextAt) return;
            state.index++;
            state.times.next(now);
            state.stage = PRINTING;
            state.nextAt = 0;
            board.clearLanes(state.index);
        }
        state.save(directory, now);
    }

    private void assign(Board board, Worker me, MapProgress progress, BlockPos pos, BitSet taken,
                        boolean available, long now) throws IOException {
        if (board.leader != null) return;
        if (board.workers.size() > 1 || board.pixels != null) {
            byte[] data = board.pixels == null ? new byte[MapSheet.AREA] : Base64.getDecoder().decode(board.pixels);
            if (data.length != MapSheet.AREA) throw new IOException("Invalid map progress");
            progress.share(data, taken);
            board.pixels = Base64.getEncoder().encodeToString(data);
        }
        if (!me.busy && (!available || me.tile < 0 || progress.finished(me.tile))) {
            if (me.tile < 0) me.north = pos.getZ() >= progress.origin.getZ() + MapSheet.SIDE / 2;
            me.tile = available ? progress.nextLane(me.tile, taken, me.north) : -1;
        }
        if (progress.done < progress.sheet.total() || board.workers.values().stream().anyMatch(w -> w.busy))
            board.stableSince = 0;
        else if (board.stableSince == 0) board.stableSince = now;
        else if (available && now - board.stableSince >= 1000) {
            board.leader = member;
            board.workers.values().forEach(worker -> worker.tile = -1);
        }
    }

    // Ordinary sync skips busy ticks. A handoff or leave must commit before returning, but a
    // suspended peer must never be able to freeze another client's render thread indefinitely.
    private static FileLock commitLock(FileChannel channel) throws IOException {
        long start = System.nanoTime();
        do {
            var lock = channel.tryLock();
            if (lock != null) return lock;
            LockSupport.parkNanos(1_000_000);
        } while (System.nanoTime() - start < 250_000_000);
        throw new IOException("Map canvas lock timeout");
    }

    void delivering(int index, MapCheckpoint.Delivery delivery, long now) throws IOException {
        commit(index, DELIVERY, delivery, now, 0);
    }

    void clearing(int index, long now) throws IOException {
        commit(index, CLEARING, null, now, 0);
    }

    void finish(int index, long now, long nextAt) throws IOException {
        commit(index, index + 1 == queue.size() ? COMPLETE : WAITING, null, now, nextAt);
    }

    private void commit(int index, MapCheckpoint.Stage stage, MapCheckpoint.Delivery delivery, long now, long nextAt)
            throws IOException {
        try (var channel = FileChannel.open(directory.resolve("lock"), CREATE, WRITE);
             var lock = commitLock(channel)) {
            Board board = board(directory);
            var state = MapCheckpoint.read(directory);
            if (!valid(now) || state == null || !state.run.equals(run) || !state.run.equals(board.run)
                    || state.index != index || !member.equals(board.leader) || state.stage == WAITING)
                throw new Conflict();
            state.stage = stage;
            state.delivery = delivery;
            if (stage == WAITING || stage == COMPLETE) {
                state.times.finish(index, now, stage == COMPLETE);
                if (stage == COMPLETE) state.index++;
                else state.nextAt = nextAt;
            }
            state.save(directory, now);
        }
    }

    private static Board board(Path directory) throws IOException {
        var path = directory.resolve(BOARD);
        try {
            var board = MapCheckpoint.read(path, Board.class);
            if (board == null) return new Board();
            if (board.workers == null || board.workers.containsValue(null)) throw new MapCheckpoint.Invalid();
            return board;
        } catch (MapCheckpoint.Invalid bad) {
            // A damaged, abandoned lease file must not make a valid checkpoint unusable.
            if (System.currentTimeMillis() - Files.getLastModifiedTime(path).toMillis() < LEASE) throw bad;
            return new Board();
        }
    }

    void leave(long now) throws IOException {
        if (run == null) return;
        try (var channel = FileChannel.open(directory.resolve("lock"), CREATE, WRITE);
             var lock = commitLock(channel)) {
            Board board = board(directory);
            if (!run.equals(board.run) || board.workers.remove(member) == null) return;
            board.expire(now);
            if (board.workers.isEmpty()) {
                var state = MapCheckpoint.read(directory);
                if (state != null && run.equals(state.run)) {
                    if (state.stage == COMPLETE) Files.deleteIfExists(directory.resolve(MapCheckpoint.FILE));
                    else state.save(directory, now);
                }
                Files.deleteIfExists(directory.resolve(BOARD));
            } else MapCheckpoint.write(directory.resolve(BOARD), board);
        }
    }

    static void reset(Path directory, long now) throws IOException {
        if (!Files.exists(directory)) return;
        try (var channel = FileChannel.open(directory.resolve("lock"), CREATE, WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) throw new Active();
            Board board = board(directory);
            board.expire(now);
            if (!board.workers.isEmpty()) throw new Active();
            Files.deleteIfExists(directory.resolve(MapCheckpoint.FILE));
            Files.deleteIfExists(directory.resolve(BOARD));
        }
    }

    static final class Conflict extends IOException {}
    static final class Changed extends IOException {}
    static final class Active extends IOException {}
}
