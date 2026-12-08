package dev.yachiyoc.module.impl.tools.structure;

import net.minecraft.util.math.BlockPos;
import java.util.List;

/** X/Z are in the structure's own dimension. Empty containers and unscanned structures are distinct. */
public record StructureResult(String dimension, String structure, int chunkX, int chunkZ,
                              Position position, Position ship, boolean lootComputed, List<Container> containers) {
    public StructureResult { containers = List.copyOf(containers); }
    public record Position(int x, int y, int z) {
        static Position of(BlockPos pos) { return new Position(pos.getX(), pos.getY(), pos.getZ()); }
        long distanceSq(int originX, int originZ) {
            long dx = (long)x - originX, dz = (long)z - originZ;
            return dx * dx + dz * dz;
        }
        @Override public String toString() { return x + ", " + y + ", " + z; }
    }
    public record Item(String id, int count, String components) {}
    public record Container(Position position, String type, String lootTable, long lootSeed, List<Item> items) {
        public Container { items = List.copyOf(items); }
    }

    String key() { return dimension + "/" + structure + "/" + chunkX + "/" + chunkZ; }
    StructureResult withLoot(List<Container> data) {
        return new StructureResult(dimension, structure, chunkX, chunkZ, position, ship, true, data);
    }
}
