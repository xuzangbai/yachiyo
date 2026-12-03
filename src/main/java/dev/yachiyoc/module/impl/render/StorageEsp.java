package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.ArrayList;
import java.util.List;

public final class StorageEsp extends WorldOverlay {
    private final RegistryListSetting blocks = selection("blocks", RegistryKind.BLOCK, "minecraft:chest",
            "minecraft:trapped_chest", "minecraft:ender_chest", "minecraft:barrel", "minecraft:shulker_box",
            "minecraft:hopper", "minecraft:dispenser", "minecraft:dropper");
    private final ColorSetting tint = color("color", 0xFFFFC268);
    private final ColorSetting special = color("special_color", 0xFFC08AFF);
    private final List<BlockEntity> storageEntities = new ArrayList<>();
    private int scanDelay;

    public StorageEsp() {
        super("storage_esp");
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        if (scanDelay-- > 0) return;
        scanDelay = 9;
        storageEntities.clear();
        var center = client.player.getChunkPos();
        for (int x = center.x - 8; x <= center.x + 8; x++) {
            for (int z = center.z - 8; z <= center.z + 8; z++) {
                var chunk = client.world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false);
                if (chunk != null) storageEntities.addAll(chunk.getBlockEntities().values());
            }
        }
    }

    @Override
    public void onDisable() {
        storageEntities.clear();
        scanDelay = 0;
    }

    @Override
    protected void draw(MinecraftClient client) {
        for (var storage : storageEntities) {
            if (storage.isRemoved()) continue;
            var state = storage.getCachedState();
            var pos = storage.getPos();
            if (render.cameraPos().squaredDistanceTo(pos.toCenterPos()) > 128 * 128) continue;
            var id = Registries.BLOCK.getId(state.getBlock()).toString();
            boolean shulker = storage instanceof net.minecraft.block.entity.ShulkerBoxBlockEntity;
            if (!blocks.contains(id) && !(shulker && blocks.contains("minecraft:shulker_box"))) continue;
            int color = shulker || id.equals("minecraft:ender_chest") ? special.argb() : tint.argb();
            var shape = state.getOutlineShape(client.world, pos);
            if (shape.isEmpty()) box(pos, color);
            else box(shape.getBoundingBox().offset(pos).expand(0.005), color);
        }
    }
}
