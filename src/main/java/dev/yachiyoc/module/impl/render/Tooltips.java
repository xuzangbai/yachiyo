package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import net.fabricmc.fabric.api.client.rendering.v1.TooltipComponentCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.tooltip.TooltipComponent;
import net.minecraft.client.render.MapRenderState;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.FilledMapItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipData;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class Tooltips extends RenderModule {
    private final BoolSetting shulker = toggle("container_preview", true);
    private final BoolSetting bundles = toggle("bundle_preview", true);
    private final BoolSetting maps = toggle("map_preview", true);
    private final BoolSetting bees = toggle("bee_count", true);
    private final BoolSetting colored = toggle("colored_names", false);
    private final DoubleSetting mapSize = number("map_size", 96, 32, 128, 1);

    public Tooltips() {
        super("tooltips");
        TooltipComponentCallback.EVENT.register(data -> data instanceof PreviewData preview ? preview.component() : null);
    }

    public Tooltip decorate(ItemStack stack, List<Text> lines, Optional<TooltipData> data) {
        List<Text> displayed = lines;
        var contents = bees.get() ? stack.get(DataComponentTypes.BEES) : null;
        if (contents != null || colored.get() && !lines.isEmpty()) {
            displayed = new ArrayList<>(lines);
            if (colored.get() && !displayed.isEmpty()) displayed.set(0, displayed.getFirst().copy().withColor(0x8FD8FF));
            if (contents != null) displayed.add(Text.translatable("render.yachiyoc.tooltip.bees", contents.bees().size()));
        }
        var preview = preview(MinecraftClient.getInstance(), stack);
        return new Tooltip(displayed, preview == null ? data : Optional.of(new PreviewData(preview)));
    }

    private TooltipComponent preview(MinecraftClient client, ItemStack stack) {
        var container = stack.get(DataComponentTypes.CONTAINER);
        if (shulker.get() && container != null) {
            var stacks = container.stream().limit(54).toList();
            if (stacks.stream().anyMatch(item -> !item.isEmpty())) return new ItemsPreview(stacks);
        }
        var bundle = stack.get(DataComponentTypes.BUNDLE_CONTENTS);
        if (bundles.get() && bundle != null && bundle.size() > 0) {
            return new ItemsPreview(bundle.stream().limit(54).toList());
        }
        var mapId = stack.get(DataComponentTypes.MAP_ID);
        if (maps.get() && mapId != null && client.world != null) {
            var map = FilledMapItem.getMapState(mapId, client.world);
            if (map != null) {
                var state = new MapRenderState();
                client.getMapRenderer().update(mapId, map, state);
                return new MapPreview(state, mapSize.get().intValue());
            }
        }
        return null;
    }

    public record Tooltip(List<Text> lines, Optional<TooltipData> data) { }

    private record PreviewData(TooltipComponent component) implements TooltipData { }

    private record ItemsPreview(List<ItemStack> items) implements TooltipComponent {
        @Override
        public int getHeight(TextRenderer renderer) { return (items.size() + 8) / 9 * 18 + 2; }

        @Override
        public int getWidth(TextRenderer renderer) { return 162; }

        @Override
        public void drawItems(TextRenderer renderer, int x, int y, int width, int height, DrawContext context) {
            for (int i = 0; i < items.size(); i++) {
                int left = x + i % 9 * 18;
                int top = y + i / 9 * 18;
                context.fill(left, top, left + 17, top + 17, 0x88353B50);
                var stack = items.get(i);
                if (stack.isEmpty()) continue;
                context.drawItem(stack, left + 1, top + 1);
                context.drawStackOverlay(renderer, stack, left + 1, top + 1);
            }
        }
    }

    private record MapPreview(MapRenderState state, int size) implements TooltipComponent {
        @Override
        public int getHeight(TextRenderer renderer) { return size + 2; }

        @Override
        public int getWidth(TextRenderer renderer) { return size; }

        @Override
        public void drawItems(TextRenderer renderer, int x, int y, int width, int height, DrawContext context) {
            context.getMatrices().pushMatrix();
            try {
                context.getMatrices().translate(x, y);
                context.getMatrices().scale(size / 128F);
                context.drawMap(state);
            } finally {
                context.getMatrices().popMatrix();
            }
        }
    }
}
