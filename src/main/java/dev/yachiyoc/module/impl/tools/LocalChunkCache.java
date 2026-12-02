package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.platform.Debug;
import net.minecraft.block.Block;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.math.BlockPos;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A temporary file for edited chunks that stopped being tracked. Only the worker touches the file. */
final class LocalChunkCache {
    record Edit(LocalChanges.Cell original, LocalChanges.Cell local) {}
    private record Page(long offset, Map<BlockPos, Edit> fallback) {}
    private final Map<Long, CompletableFuture<Page>> index = new HashMap<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        var t = new Thread(r, "Yachiyo local chunk cache");
        t.setDaemon(true);
        return t;
    });
    private Path path;
    private RandomAccessFile file;

    void store(long chunk, Map<BlockPos, Edit> changed, java.util.Set<BlockPos> invalidated) {
        var previous = index.get(chunk);
        if (changed.isEmpty() && (previous == null || invalidated.isEmpty())) return;
        index.put(chunk, CompletableFuture.supplyAsync(() -> {
            var edits = previous == null ? changed : read(previous.join());
            if (previous != null) {
                edits.keySet().removeAll(invalidated);
                edits.putAll(changed);
            }
            try {
                if (file == null) {
                    path = Files.createTempFile("yachiyoc-local-", ".cache");
                    file = new RandomAccessFile(path.toFile(), "rw");
                }
                long offset = file.length();
                file.seek(offset);
                file.writeInt(edits.size());
                for (var entry : edits.entrySet()) {
                    file.writeLong(entry.getKey().asLong());
                    writeCell(file, entry.getValue().original);
                    writeCell(file, entry.getValue().local);
                }
                return new Page(offset, null);
            } catch (IOException e) {
                Debug.log("fake_admin", "Keeping chunk edits in memory: {}", e.toString());
                return new Page(0, edits);
            }
        }, io));
    }

    CompletableFuture<Map<BlockPos,Edit>> load(long chunk) {
        var result = index.get(chunk);
        return result == null ? null : CompletableFuture.supplyAsync(() -> read(result.join()), io);
    }

    void forget(long chunk) { index.remove(chunk); }
    java.util.Set<Long> chunks() { return index.keySet(); }

    private Map<BlockPos,Edit> read(Page page) {
        if (page.fallback != null) return new HashMap<>(page.fallback);
        var edits = new HashMap<BlockPos,Edit>();
        try {
            file.seek(page.offset);
            int size = file.readInt();
            for (int i=0; i<size; i++)
                edits.put(BlockPos.fromLong(file.readLong()), new Edit(readCell(file), readCell(file)));
        } catch (IOException e) {
            Debug.log("fake_admin", "Could not read cached chunk edits: {}", e.toString());
        }
        return edits;
    }

    private static void writeCell(DataOutput out, LocalChanges.Cell cell) throws IOException {
        out.writeInt(Block.getRawIdFromState(cell.state()));
        out.writeBoolean(cell.entity() != null);
        if (cell.entity() != null) NbtIo.writeCompound(cell.entity(), out);
    }
    private static LocalChanges.Cell readCell(DataInput in) throws IOException {
        return new LocalChanges.Cell(Block.getStateFromRawId(in.readInt()), in.readBoolean() ? NbtIo.readCompound(in) : null);
    }

    void close() {
        index.clear();
        io.execute(() -> {
            try {
                if (file != null) file.close();
                if (path != null) Files.deleteIfExists(path);
            } catch (IOException e) { Debug.log("fake_admin", "Could not close chunk cache: {}", e.toString()); }
        });
        io.shutdown();
    }
}
