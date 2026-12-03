package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

public final class BlockSearch extends WorldOverlay {
    private static final int MAX_MARKERS = 2048;

    private final RegistryListSetting blocks = selection("blocks", RegistryKind.BLOCK, "minecraft:spawner",
            "minecraft:trial_spawner", "minecraft:vault", "minecraft:ancient_debris");
    private final RegistryListSetting entities = selection("entities", RegistryKind.ENTITY);
    private final DoubleSetting range = number("range", 48, 8, 96, 1);
    private final ColorSetting color = color("color", 0xFFCD69FE);
    private List<BlockPos> markers = List.of();
    private final List<BlockPos> building = new ArrayList<>();
    private List<Section> sections = List.of();
    private Set<Block> targets = Set.of();
    private int index;
    private BlockPos center;

    public BlockSearch() {
        super("search");
    }

    @Override
    public void onDisable() {
        sections = List.of();
        markers = List.of();
        building.clear();
        center = null;
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        Set<Block> requested = new HashSet<>();
        for (String name : blocks.selected()) {
            var id = Identifier.tryParse(name);
            if (id != null) Registries.BLOCK.getOptionalValue(id).ifPresent(requested::add);
        }
        if (!targets.equals(requested)) {
            targets = Set.copyOf(requested);
            onDisable();
        }
        if (targets.isEmpty()) return;
        var origin = client.player.getBlockPos();
        int radius = range.get().intValue();
        if (center == null || !center.isWithinDistance(origin, 8) || index == sections.size()) {
            center = origin;
            sections = nearbySections(client, center, radius);
            building.clear();
            index = 0;
        }
        Predicate<BlockState> matches = state -> targets.contains(state.getBlock());
        int firstSection = index;
        while (index < sections.size() && index - firstSection < 24 && building.size() < MAX_MARKERS) {
            var section = sections.get(index++);
            var chunk = client.world.getChunkManager().getChunk(section.x(), section.z(), ChunkStatus.FULL, false);
            if (chunk == null) continue;
            var data = chunk.getSection(section.y() - client.world.getBottomSectionCoord());
            if (!data.hasAny(matches)) continue;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (building.size() == MAX_MARKERS || !matches.test(data.getBlockState(x, y, z))) continue;
                        var pos = new BlockPos((section.x() << 4) + x, (section.y() << 4) + y, (section.z() << 4) + z);
                        if (pos.isWithinDistance(center, radius)) building.add(pos);
                    }
                }
            }
        }
        if (building.size() == MAX_MARKERS || index == sections.size()) {
            markers = List.copyOf(building);
            index = sections.size();
        }
    }

    private static List<Section> nearbySections(MinecraftClient client, BlockPos pos, int radius) {
        List<Section> nearby = new ArrayList<>();
        int minY = Math.max(client.world.getBottomSectionCoord(), (pos.getY() - radius) >> 4);
        int maxY = Math.min(client.world.getTopSectionCoord() - 1, (pos.getY() + radius) >> 4);
        for (int x = (pos.getX() - radius) >> 4; x <= (pos.getX() + radius) >> 4; x++) {
            for (int z = (pos.getZ() - radius) >> 4; z <= (pos.getZ() + radius) >> 4; z++) {
                if (!client.world.isChunkLoaded(x, z)) continue;
                for (int y = minY; y <= maxY; y++) nearby.add(new Section(x, y, z));
            }
        }
        nearby.sort(java.util.Comparator.comparingDouble(section ->
                pos.getSquaredDistance(section.x() * 16 + 8, section.y() * 16 + 8, section.z() * 16 + 8)));
        return nearby;
    }

    @Override
    protected void draw(MinecraftClient client) {
        for (var pos : markers) {
            if (targets.contains(client.world.getBlockState(pos).getBlock())
                    && pos.isWithinDistance(client.player.getBlockPos(), range.get())) box(pos, color.argb());
        }
        if (entities.count() == 0) return;
        for (var entity : client.world.getEntities()) {
            if (entity != client.player && entity.squaredDistanceTo(client.player) <= range.get() * range.get()
                    && entities.contains(Registries.ENTITY_TYPE.getId(entity.getType()).toString())) {
                box(interpolatedBox(entity), color.argb());
            }
        }
    }

    private record Section(int x, int y, int z) { }
}
