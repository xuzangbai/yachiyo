package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.render.TracerRenderer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.ArrayList;
import java.util.List;

public final class StorageEsp extends WorldOverlay {
    private final RegistryListSetting blocks = selection("blocks", RegistryKind.BLOCK, "minecraft:chest",
            "minecraft:trapped_chest", "minecraft:ender_chest", "minecraft:barrel", "minecraft:shulker_box",
            "minecraft:hopper", "minecraft:dispenser", "minecraft:dropper");
    private final ColorSetting tint = color("color", 0xFFFFC268);
    private final ColorSetting special = color("special_color", 0xFFC08AFF);
    private final BoolSetting lines = toggle("lines", false);
    private final ColorSetting lineColor = color("line_color", 0xFFFFC268);
    private final BoolSetting lineGradient = toggle("line_gradient", false);
    private final ColorSetting lineGradientColor = color("line_gradient_color", 0xFFB388FF);
    private final DoubleSetting lineWidth = number("line_width", 0.5, 0.1, 8, 0.1);
    private final EnumSetting<TracerRenderer.WidthMode> lineWidthMode =
            choice("line_width_mode", TracerRenderer.WidthMode.class, TracerRenderer.WidthMode.SCREEN);
    private final DoubleSetting lineWorldWidth = number("line_world_width", 0.02, 0.002, 0.2, 0.002);
    private final DoubleSetting lineDistanceFade = number("line_distance_fade", 0, 0, 100, 5);
    private final EnumSetting<TracerRenderer.Origin> lineOrigin =
            choice("line_origin", TracerRenderer.Origin.class, TracerRenderer.Origin.CROSSHAIR);
    private final EnumSetting<TracerRenderer.Anchor> lineAnchor =
            choice("line_anchor", TracerRenderer.Anchor.class, TracerRenderer.Anchor.MIDDLE);
    private final EnumSetting<TracerRenderer.Style> lineStyle =
            choice("line_style", TracerRenderer.Style.class, TracerRenderer.Style.SOLID);
    private final BoolSetting lineGlow = toggle("line_glow", false);
    private final DoubleSetting lineDash = number("line_dash", 0.4, 0.05, 2, 0.05);
    private final DoubleSetting lineGap = number("line_gap", 0.25, 0.02, 2, 0.02);
    private final DoubleSetting lineFlow = number("line_flow", 1.5, 0.1, 8, 0.1);
    private final TracerRenderer.Options lineOptions = new TracerRenderer.Options();
    private final List<BlockEntity> storageEntities = new ArrayList<>();
    private int scanDelay;

    public StorageEsp() {
        super("storage_esp");
        group("line", lineColor, lineGradient, lineGradientColor, lineWidth, lineWidthMode,
                lineWorldWidth, lineDistanceFade, lineOrigin, lineAnchor, lineStyle, lineGlow,
                lineDash, lineGap, lineFlow);
        lineGradientColor.visibleWhen(lineGradient::get);
        lineWidth.visibleWhen(() -> lineWidthMode.get() == TracerRenderer.WidthMode.SCREEN);
        lineWorldWidth.visibleWhen(() -> lineWidthMode.get() == TracerRenderer.WidthMode.WORLD);
        lineDash.visibleWhen(() -> lineStyle.get() != TracerRenderer.Style.SOLID);
        lineGap.visibleWhen(() -> lineStyle.get() != TracerRenderer.Style.SOLID);
        lineFlow.visibleWhen(() -> lineStyle.get() == TracerRenderer.Style.FLOW);
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        if (scanDelay-- > 0) return;
        scanDelay = 9;
        storageEntities.clear();
        var center = client.player.getChunkPos();
        // 原版客户端区块表最大半径 = 32 + 3；扫满这一圈覆盖所有已加载区块，不再限制 128 格。
        int radius = Math.max(32, client.options.getViewDistance().getValue()) + 3;
        for (int x = center.x - radius; x <= center.x + radius; x++) {
            for (int z = center.z - radius; z <= center.z + radius; z++) {
                var chunk = client.world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                for (var storage : chunk.getBlockEntities().values()) {
                    if (matchesStorage(storage)) storageEntities.add(storage);
                }
            }
        }
    }

    private boolean matchesStorage(BlockEntity storage) {
        var id = Registries.BLOCK.getId(storage.getCachedState().getBlock()).toString();
        return blocks.contains(id)
                || storage instanceof net.minecraft.block.entity.ShulkerBoxBlockEntity
                && blocks.contains("minecraft:shulker_box");
    }

    @Override
    public void onDisable() {
        storageEntities.clear();
        scanDelay = 0;
    }

    @Override
    protected void draw(MinecraftClient client) {
        boolean showLines = lines.get();
        Vec3d lineFrom = null;
        if (showLines) {
            syncLineOptions();
            lineFrom = TracerRenderer.origin(render, client, lineOptions.origin);
        }
        for (var storage : storageEntities) {
            if (storage.isRemoved()) continue;
            var state = storage.getCachedState();
            var pos = storage.getPos();
            var id = Registries.BLOCK.getId(state.getBlock()).toString();
            boolean shulker = storage instanceof net.minecraft.block.entity.ShulkerBoxBlockEntity;
            int color = shulker || id.equals("minecraft:ender_chest") ? special.argb() : tint.argb();
            var shape = state.getOutlineShape(client.world, pos);
            Box bounds = shape.isEmpty()
                    ? new Box(pos).expand(0.003)
                    : shape.getBoundingBox().offset(pos).expand(0.005);
            box(bounds, color);
            if (showLines) {
                TracerRenderer.draw(render, lineFrom,
                        TracerRenderer.target(bounds, lineOptions.anchor), lineOptions);
            }
        }
    }

    private void syncLineOptions() {
        lineOptions.origin = lineOrigin.get();
        lineOptions.anchor = lineAnchor.get();
        lineOptions.style = lineStyle.get();
        lineOptions.widthMode = lineWidthMode.get();
        lineOptions.pixelWidth = lineWidth.get().floatValue();
        lineOptions.worldWidth = lineWorldWidth.get().floatValue();
        lineOptions.color = lineColor.argb();
        lineOptions.endColor = lineGradientColor.argb();
        lineOptions.gradient = lineGradient.get();
        lineOptions.glow = lineGlow.get();
        lineOptions.dashLength = lineDash.get().floatValue();
        lineOptions.gapLength = lineGap.get().floatValue();
        lineOptions.flowSpeed = lineFlow.get().floatValue();
        lineOptions.distanceFade = lineDistanceFade.get().floatValue() / 100.0F;
        lineOptions.maxDistance = 512.0F;
    }
}
