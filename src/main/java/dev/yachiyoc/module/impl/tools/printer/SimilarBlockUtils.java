package dev.yachiyoc.module.impl.tools.printer;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Family membership and fallback order adapted from SlimefunHelper's SimilarBlockUtils (CC0-1.0). */
final class SimilarBlockUtils {
    private static final List<String> WOODS = List.of("oak", "spruce", "birch", "jungle", "acacia", "cherry",
            "dark_oak", "pale_oak", "mangrove", "bamboo", "crimson", "warped");
    private static final List<String> COLORS = List.of("white", "orange", "magenta", "light_blue", "yellow",
            "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    private SimilarBlockUtils() {}

    private static final class Holder {
        static final Map<Block, List<Block>> SIMILAR = build();
    }

    static List<Block> getSimilarBlocks(Block block) {
        return Holder.SIMILAR.getOrDefault(block, List.of());
    }

    // Keep the projection's orientation, slab half, hinge, etc. Leave unsupported properties at their defaults.
    static BlockState copyProperties(BlockState from, Block to) {
        if (from.isOf(to)) return from;
        BlockState result = to.getDefaultState();
        for (Property<?> property : from.getProperties()) {
            if (result.contains(property)) result = copy(from, result, property);
        }
        return result;
    }

    private static <T extends Comparable<T>> BlockState copy(BlockState from, BlockState to, Property<T> property) {
        return to.with(property, from.get(property));
    }

    private static Map<Block, List<Block>> build() {
        Map<String, List<Block>> groups = new HashMap<>();
        for (String wood : WOODS) {
            for (String shape : List.of("planks", "stairs", "slab", "fence", "fence_gate", "door", "trapdoor",
                    "pressure_plate", "button", "sign", "wall_sign", "hanging_sign", "wall_hanging_sign", "shelf")) {
                add(groups, shape, wood + "_" + shape);
            }
            boolean bamboo = wood.equals("bamboo");
            boolean nether = wood.equals("crimson") || wood.equals("warped");
            String log = bamboo ? "bamboo_block" : wood + (nether ? "_stem" : "_log");
            add(groups, "log", log);
            add(groups, "stripped_log", "stripped_" + log);
            if (!bamboo) {
                String bark = wood + (nether ? "_hyphae" : "_wood");
                add(groups, "wood", bark);
                add(groups, "stripped_wood", "stripped_" + bark);
            }
        }
        for (String color : COLORS) {
            for (String shape : List.of("wool", "carpet", "terracotta", "glazed_terracotta", "concrete",
                    "concrete_powder", "stained_glass", "stained_glass_pane", "shulker_box", "bed", "candle",
                    "banner", "wall_banner")) {
                add(groups, shape, color + "_" + shape);
            }
        }
        add(groups, "stained_glass", "glass");
        add(groups, "stained_glass_pane", "glass_pane");
        for (String name : List.of("terracotta", "shulker_box", "candle")) add(groups, name, name);

        // Precompute once, without allocating a new candidate list on every scanned position.
        Map<Block, List<Block>> similar = new HashMap<>();
        for (var group : groups.values()) {
            for (var source : group) similar.put(source, group.stream().filter(b -> b != source).toList());
        }
        return similar;
    }

    private static void add(Map<String, List<Block>> groups, String shape, String path) {
        Registries.BLOCK.getOptionalValue(Identifier.ofVanilla(path))
                .ifPresent(block -> groups.computeIfAbsent(shape, ignored -> new ArrayList<>()).add(block));
    }
}
