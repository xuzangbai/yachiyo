package dev.yachiyoc.module.impl.tools.mapart;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

/** One small, local board per server/dimension/platform. No socket, shared game directory or server mod. */
final class MapTeam {
    static final long LEASE = 6000;
    private static final Gson JSON = new Gson();
    private final String member = UUID.randomUUID().toString();
    private final String queue;
    private final int count;
    private final Path directory;
    private Board solo = new Board();
    private long renewed;
    private long finishedAt, advanceAt;

    private static final class Board {
        String queue;
        int index, lanes;
        Map<String, Worker> workers = new LinkedHashMap<>();
        String pixels;
        String leader;
        long stableSince, nextAt;
        MapTimes times;
    }

    private static final class Worker {
        int tile = -1;
        long last;
        boolean busy, wet, north;
    }

    record Assignment(int index, int tile, BitSet others, int players, boolean leader, long nextAt,
                      MapTimes times) {}

    MapTeam(Path root, String platform, List<MapSheet> sheets) {
        directory = root == null ? null : root.resolve(key(platform + "/lanes"));
        queue = key(String.join("/", sheets.stream().map(MapSheet::fingerprint).toList()));
        count = sheets.size();
    }

    private static String key(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();
    }

    boolean valid(long now) { return renewed != 0 && now >= renewed && now - renewed < LEASE - 1000; }

    void finish(long now, long nextAt) {
        finishedAt = now;
        advanceAt = nextAt;
    }

    Assignment sync(int index, MapProgress progress, BlockPos player, boolean busy, boolean available, long now)
            throws IOException {
        if (directory == null) return assign(solo, index, progress, player, busy, available, now);
        Files.createDirectories(directory);
        try (var channel = FileChannel.open(directory.resolve("lock"), CREATE, WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) return null; // Never wait on the render thread for another client.
            Board board = read();
            var result = assign(board, index, progress, player, busy, available, now);
            write(board);
            return result;
        }
    }

    private Assignment assign(Board board, int index, MapProgress progress, BlockPos player,
                              boolean busy, boolean available, long now) throws IOException {
        boolean returning = board.workers.containsKey(member);
        board.workers.values().removeIf(w -> now - w.last >= LEASE || now < w.last);
        if (board.workers.isEmpty()) {
            if (!returning) board.times = null;
            board.queue = queue;
            board.index = index;
            board.leader = board.pixels = null;
            board.nextAt = board.stableSince = 0;
        }
        if (!queue.equals(board.queue)) throw new Conflict();
        if (board.times == null) board.times = new MapTimes(now);
        if (board.lanes != progress.lanes() && board.index == index) {
            if (board.workers.keySet().stream().anyMatch(id -> !id.equals(member))) throw new Conflict();
            board.lanes = progress.lanes();
            board.workers.values().forEach(worker -> worker.tile = -1);
        }
        Worker me = board.workers.computeIfAbsent(member, k -> new Worker());
        me.last = now;
        me.busy = busy;
        me.wet = progress.wet();
        renewed = now;
        if (finishedAt != 0 && member.equals(board.leader) && index == board.index && board.nextAt == 0) {
            board.times.finish(index, finishedAt, index + 1 == count);
            board.nextAt = advanceAt;
        }
        finishedAt = 0;
        // Each client can see a different set of chunks. Never start the next sheet into flowing water.
        if (board.nextAt != 0 && board.index + 1 < count && board.workers.values().stream().anyMatch(w -> w.wet))
            board.nextAt = Math.max(board.nextAt, now + 1200);
        if (board.nextAt != 0 && now >= board.nextAt && board.index < count) {
            board.index++;
            if (board.index < count) board.times.next(now);
            board.pixels = board.leader = null;
            board.nextAt = board.stableSince = 0;
            for (Worker worker : board.workers.values()) worker.tile = -1;
        }
        var taken = new BitSet();
        for (var w : board.workers.values()) if (w != me && w.tile >= 0) taken.set(w.tile);
        if (board.index == index && board.nextAt == 0) {
            if (board.leader != null && !board.workers.containsKey(board.leader)) board.leader = null;
            if (board.leader == null) {
                if (directory != null) {
                    byte[] data = board.pixels == null ? new byte[MapSheet.AREA] : Base64.getDecoder().decode(board.pixels);
                    if (data.length != MapSheet.AREA) throw new IOException("Invalid map progress");
                    progress.share(data, taken);
                    board.pixels = Base64.getEncoder().encodeToString(data);
                }
                if (!busy && (!available || me.tile < 0 || progress.finished(me.tile))) {
                    if (me.tile < 0) me.north = player.getZ() >= progress.origin.getZ() + MapSheet.SIDE / 2;
                    me.tile = available ? progress.nextLane(me.tile, taken, me.north) : -1;
                }
                if (progress.done < progress.sheet.total() || board.workers.values().stream().anyMatch(w -> w.busy))
                    board.stableSince = 0;
                else if (board.stableSince == 0) board.stableSince = now;
                else if (available && now - board.stableSince >= 1000) board.leader = member;
            }
        }
        return new Assignment(board.index, me.tile, taken, board.workers.size(), member.equals(board.leader),
                board.nextAt, board.times);
    }

    private Board read() throws IOException {
        Path path = directory.resolve("board.json");
        if (!Files.exists(path)) return new Board();
        try {
            var board = JSON.fromJson(Files.readString(path), Board.class);
            if (board == null || board.workers == null) throw new IOException("Empty map board");
            return board;
        } catch (JsonParseException bad) {
            throw new IOException(bad);
        }
    }

    private void write(Board board) throws IOException {
        Path temp = directory.resolve("board.tmp"), target = directory.resolve("board.json");
        Files.writeString(temp, JSON.toJson(board));
        try {
            Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target, REPLACE_EXISTING);
        }
    }

    void leave() throws IOException {
        if (directory == null || renewed == 0) return;
        try (var channel = FileChannel.open(directory.resolve("lock"), CREATE, WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) return; // Lease expiry will release this client's work.
            Board board = read();
            if (board.workers.remove(member) != null) {
                if (board.workers.isEmpty()) Files.deleteIfExists(directory.resolve("board.json"));
                else write(board);
            }
        }
    }

    static final class Conflict extends IOException {}
}
