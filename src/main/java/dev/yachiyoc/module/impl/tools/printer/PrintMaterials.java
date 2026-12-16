package dev.yachiyoc.module.impl.tools.printer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.yachiyoc.module.setting.ButtonSetting;
import dev.yachiyoc.module.setting.Setting;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** One ordered list of replacements per projected block, independent of the similar-print switch. */
final class PrintMaterials extends Setting<Map<Block, List<Block>>> {
    private final ButtonSetting button;

    PrintMaterials(String owner) {
        super(owner, "replacement_map", Map.of());
        visibleWhen(() -> false);
        button = new ButtonSetting(owner, "replacements", () -> {
            var client = MinecraftClient.getInstance();
            client.setScreen(new PrintMaterialScreen(client.currentScreen, this));
        }, () -> Text.translatable("selectServer.edit"));
    }

    ButtonSetting button() {
        return button;
    }

    static BlockState resolve(BlockState projected, BlockState actual, Predicate<Item> available,
                              boolean similar, PrintMaterials replacements) {
        Block source = projected.getBlock();
        if (projected.isAir() || actual.isOf(source)) return projected;
        List<Block> manual = replacements == null ? List.of() : replacements.get().getOrDefault(source, List.of());
        List<Block> family = similar ? SimilarBlockUtils.getSimilarBlocks(source) : List.of();
        if (manual.isEmpty() && family.isEmpty()) return projected;

        // A substitution already in the world still needs the projection's orientation and adjustable properties.
        if (manual.contains(actual.getBlock()) || family.contains(actual.getBlock())) {
            return SimilarBlockUtils.copyProperties(projected, actual.getBlock());
        }
        if (available.test(source.asItem())) return projected;
        for (Block block : manual) {
            if (block.asItem() != Items.AIR && available.test(block.asItem()))
                return SimilarBlockUtils.copyProperties(projected, block);
        }
        for (Block block : family) {
            if (available.test(block.asItem())) return SimilarBlockUtils.copyProperties(projected, block);
        }
        return projected;
    }

    @Override public String displayValue() {
        return Integer.toString(get().size());
    }

    static String id(Block block) {
        return Registries.BLOCK.getId(block).toString();
    }

    static Block block(String name) {
        var id = Identifier.tryParse(name);
        if (id == null) return null;
        return Registries.BLOCK.getOptionalValue(id).filter(b -> !b.getDefaultState().isAir()).orElse(null);
    }

    // A null source edits the set of rows. Other edits affect only that row's fallback order.
    void update(Block source, List<String> selected) {
        var map = new LinkedHashMap<Block, List<Block>>();
        if (source == null) {
            for (String name : selected) {
                var row = block(name);
                if (row != null) map.put(row, get().getOrDefault(row, List.of()));
            }
        } else {
            map.putAll(get());
            map.put(source, selected.stream().map(PrintMaterials::block)
                    .filter(b -> b != null && b != source).distinct().toList());
        }
        set(Collections.unmodifiableMap(map));
    }

    @Override public JsonElement toJson() {
        var json = new JsonObject();
        get().forEach((source, targets) -> {
            var array = new JsonArray();
            targets.forEach(target -> array.add(id(target)));
            json.add(id(source), array);
        });
        return json;
    }

    @Override public void fromJson(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            reset();
            return;
        }
        var map = new LinkedHashMap<Block, List<Block>>();
        element.getAsJsonObject().entrySet().forEach(entry -> {
            Block source = block(entry.getKey());
            if (source == null || !entry.getValue().isJsonArray()) return;
            var targets = new LinkedHashSet<Block>();
            for (var value : entry.getValue().getAsJsonArray()) {
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) continue;
                Block target = block(value.getAsString());
                if (target != null && target != source) targets.add(target);
            }
            map.put(source, List.copyOf(targets));
        });
        set(Collections.unmodifiableMap(map));
    }
}
