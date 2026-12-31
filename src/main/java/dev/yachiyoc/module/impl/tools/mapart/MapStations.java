package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.block.*;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.*;

/** Cache markers outside entity tracking distance. Revalidate them as we walk back into range. */
final class MapStations {
    final Map<BlockPos, Item> labels = new HashMap<>();
    private final Set<BlockPos> tables = new HashSet<>(), anvils = new HashSet<>();
    private final Set<BlockPos> triggers = new HashSet<>();
    private final List<BlockPos> survey = new ArrayList<>();
    private final Map<BlockPos, Integer> absent = new HashMap<>();
    private final Map<BlockPos, Long> dry = new HashMap<>();
    private int cursor;
    private final BlockPos origin;
    private final Box area;

    MapStations(BlockPos origin) {
        this.origin = origin;
        area = new Box(origin).stretch(127, 0, 127).expand(16, 8, 16);
        for (int x : new int[]{24, 103}) for (int z : new int[]{32, 95})
            survey.add(origin.add(x, 0, z));
    }

    static boolean storage(Block block) {
        return block instanceof ChestBlock || block instanceof BarrelBlock || block instanceof ShulkerBoxBlock;
    }

    private static boolean carpet(Item item) {
        return item instanceof BlockItem b && b.getBlock() instanceof DyedCarpetBlock;
    }

    void beginPass() {
        long now = System.currentTimeMillis();
        dry.values().removeIf(retry -> retry <= now);
    }

    void scan(ClientWorld world, BlockPos player, int tick) {
        if (tick % 5 == 0) {
            Set<BlockPos> visible = new HashSet<>();
            for (var frame : world.getEntitiesByClass(ItemFrameEntity.class, area, f -> !f.getHeldItemStack().isEmpty())) {
                Item item = frame.getHeldItemStack().getItem();
                if (item != Items.REDSTONE && item != Items.REDSTONE_BLOCK && item != Items.WATER_BUCKET
                        && !carpet(item)) continue;
                var pos = frame.getAttachedBlockPos().offset(frame.getFacing().getOpposite());
                var block = world.getBlockState(pos).getBlock();
                if (storage(block)) {
                    visible.add(pos);
                    if (labels.put(pos, item) != item) dry.remove(pos);
                    if (block == Blocks.TRAPPED_CHEST) triggers.add(pos);
                }
            }
            // Block data often arrives before the frames. Retain distant markers across chunk unloads.
            labels.keySet().removeIf(p -> {
                if (visible.contains(p) || !p.isWithinDistance(player, 20) || !loaded(world, p)) {
                    absent.remove(p);
                    return false;
                }
                if (!storage(world.getBlockState(p).getBlock())) return true;
                return absent.merge(p, 1, Integer::sum) >= 5;
            });
            absent.keySet().retainAll(labels.keySet());
            dry.keySet().retainAll(labels.keySet());
            // Entity tracking can be much shorter than chunk view distance.
            survey.removeIf(p -> p.isWithinDistance(player, 6));
        }
        if (tick % 20 == 0) {
            tables.removeIf(p -> loaded(world, p) && !world.getBlockState(p).isOf(Blocks.CARTOGRAPHY_TABLE));
            anvils.removeIf(p -> loaded(world, p) && !(world.getBlockState(p).getBlock() instanceof AnvilBlock));
            triggers.removeIf(p -> loaded(world, p) && !world.getBlockState(p).isOf(Blocks.TRAPPED_CHEST));
        }
        // Spread the ten by ten chunk search over time. Include workstations under the glass floor.
        int c = cursor;
        cursor = (cursor + 1) % 100;
        scanChunk(world, c);
    }

    static boolean loaded(ClientWorld world, BlockPos pos) {
        return world.getChunkManager().getWorldChunk(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    void scanCenter(ClientWorld world) {
        for (int c : new int[]{44, 45, 54, 55}) scanChunk(world, c);
    }

    private void scanChunk(ClientWorld world, int c) {
        int cx = (origin.getX() >> 4) - 1 + c % 10, cz = (origin.getZ() >> 4) - 1 + c / 10;
        var chunk = world.getChunkManager().getWorldChunk(cx, cz);
        if (chunk == null) return;
        var pos = new BlockPos.Mutable();
        for (int y = -6; y <= 6; y++) {
            for (int i = 0; i < 256; i++) {
                pos.set(cx * 16 + (i & 15), origin.getY() + y, cz * 16 + (i >> 4));
                Block block = chunk.getBlockState(pos).getBlock();
                if (block == Blocks.CARTOGRAPHY_TABLE) tables.add(pos.toImmutable());
                if (block instanceof AnvilBlock) anvils.add(pos.toImmutable());
                if (block == Blocks.TRAPPED_CHEST) triggers.add(pos.toImmutable());
            }
        }
    }

    void empty(BlockPos pos) { dry.put(pos, System.currentTimeMillis() + (carpet(labels.get(pos)) ? 60000 : 15000)); }

    BlockPos find(Item item, BlockPos from) {
        BlockPos fresh = null, tried = null;
        for (var entry : labels.entrySet()) {
            if (entry.getValue() != item) continue;
            var pos = entry.getKey();
            if (dry.containsKey(pos)) {
                if (tried == null || from.getSquaredDistance(pos) < from.getSquaredDistance(tried)) tried = pos;
            } else if (fresh == null || from.getSquaredDistance(pos) < from.getSquaredDistance(fresh)) fresh = pos;
        }
        // Walking to another group can take longer than the empty-chest cooldown.
        // Try all unvisited sources first, then recheck only the closest empty one.
        if (fresh != null || tried == null || dry.get(tried) > System.currentTimeMillis()) return fresh;
        if (carpet(item) && survey.stream().anyMatch(p -> unexplored(p, item))) return null;
        return tried;
    }

    BlockPos table(BlockPos from) { return nearest(tables, from); }
    BlockPos anvil(BlockPos from) { return nearest(anvils, from); }
    private boolean unexplored(BlockPos point, Item item) {
        for (var pos : dry.keySet())
            if (labels.get(pos) == item && pos.isWithinDistance(point, 42)) return false;
        return true;
    }

    BlockPos unexplored(BlockPos from, Vec3d entry, Item item) {
        // If no marker has arrived yet, load the side on the way to the unfinished part of the lane.
        return survey.stream().filter(p -> unexplored(p, item)).min(Comparator.comparingDouble(p ->
                Math.sqrt(from.getSquaredDistance(p)) + p.toBottomCenterPos().distanceTo(entry))).orElse(null);
    }

    Vec3d onCanvas(Vec3d point) {
        return new Vec3d(Math.clamp(point.x, origin.getX() + .65, origin.getX() + 127.35),
                origin.getY(), Math.clamp(point.z, origin.getZ() + .65, origin.getZ() + 127.35));
    }

    // Choose a shared interaction position for adjacent marked chests. On Lotus the chests
    // themselves are outside the walkable glass and several colours fit within one reach.
    Vec3d access(BlockPos box, Collection<BlockPos> needed, Vec3d eye) {
        Vec3d start = box.toCenterPos();
        Vec3d best = null;
        int most = 1;
        double distance = Double.MAX_VALUE;
        for (BlockPos other : needed) {
            if (box.equals(other) || box.getSquaredDistance(other) > 64) continue;
            var mid = onCanvas(start.lerp(other.toCenterPos(), .5));
            var point = new Vec3d(mid.x, eye.y, mid.z);
            if (point.squaredDistanceTo(start) > 3.85 * 3.85) continue;
            int count = 0;
            for (BlockPos pos : needed) if (pos.toCenterPos().squaredDistanceTo(point) <= 3.85 * 3.85) count++;
            double d = eye.squaredDistanceTo(point);
            if (count > most || count == most && count > 1 && d < distance) {
                best = mid;
                most = count;
                distance = d;
            }
        }
        return best;
    }

    // Lotus has many trapped carpet stores along the edges. Never use those to fire the dispensers.
    BlockPos trigger(BlockPos center) {
        for (Item label : List.of(Items.WATER_BUCKET, Items.REDSTONE_BLOCK)) {
            var marked = triggers.stream().filter(p -> labels.get(p) == label)
                    .min(Comparator.comparingDouble(center::getSquaredDistance));
            if (marked.isPresent()) return marked.get();
        }
        BlockPos only = null;
        for (var p : triggers) {
            if (labels.containsKey(p) || !p.isWithinDistance(center, 8)) continue;
            if (only != null) return null;
            only = p;
        }
        return only;
    }

    private static BlockPos nearest(Collection<BlockPos> positions, BlockPos from) {
        return positions.stream().min(Comparator.comparingDouble(from::getSquaredDistance)).orElse(null);
    }
}
