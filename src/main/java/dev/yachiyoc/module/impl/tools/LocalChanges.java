package dev.yachiyoc.module.impl.tools;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

import java.util.HashMap;
import java.util.Map;

/** Undo journal for this view. Vanilla renders and collides against the same block states. */
public final class LocalChanges {
    record Cell(BlockState state, NbtCompound entity) {}
    private final ClientWorld world;
    private final Map<Long, Map<BlockPos, Cell>> chunks = new HashMap<>();
    private final Map<Long, java.util.Set<BlockPos>> pendingLoads = new HashMap<>();
    private LocalChunkCache cache;
    private Map<BlockPos, Cell> beforeReload;
    private boolean restoring;

    LocalChanges(ClientWorld world) { this.world = world; }
    public boolean isRestoring() { return restoring; }
    boolean contains(BlockPos pos) {
        var chunk = chunks.get(ChunkPos.toLong(pos));
        return chunk != null && chunk.containsKey(pos);
    }

    public void remember(BlockPos pos) {
        if (restoring) return;
        markNewer(pos);
        chunks.computeIfAbsent(ChunkPos.toLong(pos), unused -> new HashMap<>())
                .computeIfAbsent(pos.toImmutable(), this::read);
    }
    Cell read(BlockPos pos) {
        BlockEntity entity = world.getBlockEntity(pos);
        return new Cell(world.getBlockState(pos), entity == null ? null
                : entity.createNbtWithIdentifyingData(world.getRegistryManager()));
    }
    void paste(BlockPos pos, Cell cell) {
        remember(pos);
        restoreBlock(pos,cell);
    }

    void forEachEdit(java.util.function.BiConsumer<BlockPos,LocalChunkCache.Edit> consumer) {
        if (cache != null) for (long key : cache.chunks()) {
            var excluded = pendingLoads.getOrDefault(key, java.util.Set.of());
            cache.load(key).join().forEach((pos, edit) -> {
                if (!excluded.contains(pos) && !contains(pos) && !edit.original().equals(edit.local()))
                    consumer.accept(pos, edit);
            });
        }
        chunks.values().forEach(cells -> cells.forEach((pos, original) -> {
            var local = read(pos);
            if (!original.equals(local)) consumer.accept(pos, new LocalChunkCache.Edit(original, local));
        }));
    }

    boolean resume(BlockPos pos, Cell original, Cell local) {
        if (!read(pos).equals(original)) return false;
        chunks.computeIfAbsent(ChunkPos.toLong(pos), unused -> new HashMap<>()).put(pos, original);
        reloadEdit(pos, local);
        return true;
    }

    public void beforeReload(int x, int z) {
        var edited = chunks.get(ChunkPos.toLong(x,z));
        beforeReload = null;
        if (edited == null) return;
        beforeReload = new HashMap<>();
        for (BlockPos pos : edited.keySet()) beforeReload.put(pos, read(pos));
    }

    public void afterReload(int x, int z) {
        var edits = beforeReload;
        beforeReload = null;
        long key = ChunkPos.toLong(x,z);
        var original = chunks.get(key);
        if (edits != null && original != null) {
            edits.forEach((pos, local) -> {
                if (read(pos).equals(original.get(pos))) reloadEdit(pos, local);
                else original.remove(pos);
            });
            if (original.isEmpty()) chunks.remove(key);
        }
        if (cache == null || pendingLoads.containsKey(key)) return;
        var page = cache.load(key);
        if (page == null) return;
        var newer = new java.util.HashSet<BlockPos>();
        pendingLoads.put(key, newer);
        page.thenAccept(saved -> net.minecraft.client.MinecraftClient.getInstance().execute(() -> {
            if (pendingLoads.get(key) != newer || !world.getChunkManager().isChunkLoaded(x,z)) return;
            pendingLoads.remove(key);
            cache.forget(key);
            saved.forEach((pos, edit) -> {
                if (!newer.contains(pos) && read(pos).equals(edit.original())) {
                    chunks.computeIfAbsent(key, unused -> new HashMap<>()).put(pos, edit.original());
                    reloadEdit(pos, edit.local());
                }
            });
        }));
    }

    public void serverBlock(BlockPos pos) {
        markNewer(pos);
        var chunk = chunks.get(ChunkPos.toLong(pos));
        if (chunk == null) return;
        Cell original = chunk.remove(pos);
        if (original != null) restoreBlock(pos, original);
        if (chunk.isEmpty()) chunks.remove(ChunkPos.toLong(pos));
    }

    private void reloadEdit(BlockPos pos, Cell edit) {
        restoreBlock(pos,edit);
        var session = FakeAdmin.session(world);
        if (session != null) session.manager.hoppers.near(pos);
    }

    private void markNewer(BlockPos pos) {
        var excluded = pendingLoads.get(ChunkPos.toLong(pos));
        if (excluded != null) excluded.add(pos.toImmutable());
    }

    public void unload(int x, int z) {
        long key = ChunkPos.toLong(x,z);
        var newer = pendingLoads.remove(key);
        var original = chunks.remove(key);
        if (original == null && newer == null) return;
        var edits = new HashMap<BlockPos,LocalChunkCache.Edit>();
        if (original != null) original.forEach((pos, before) ->
                edits.put(pos, new LocalChunkCache.Edit(before, read(pos))));
        if (cache == null) cache = new LocalChunkCache();
        cache.store(key, edits, newer == null ? java.util.Set.of() : newer);
    }

    private void restoreBlock(BlockPos pos, Cell original) {
        if (!world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) return;
        boolean previous = restoring;
        restoring = true;
        try {
            world.setBlockState(pos, original.state, Block.NOTIFY_LISTENERS | Block.FORCE_STATE_AND_SKIP_CALLBACKS_AND_DROPS);
            if (original.entity != null) {
                BlockEntity restored = BlockEntity.createFromNbt(pos, original.state, original.entity, world.getRegistryManager());
                if (restored != null) {
                    world.removeBlockEntity(pos);
                    world.addBlockEntity(restored);
                }
            }
        } finally { restoring = previous; }
    }

    void restore() {
        pendingLoads.clear();
        if (cache != null) cache.close();
        chunks.values().forEach(chunk -> chunk.forEach(this::restoreBlock));
        chunks.clear();
    }
}
