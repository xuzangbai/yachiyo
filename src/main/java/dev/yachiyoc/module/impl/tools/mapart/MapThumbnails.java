package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.ui.render.Render2D;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.util.LinkedHashMap;

import static dev.yachiyoc.module.impl.tools.mapart.MapSheet.*;

/** Keep only a few visible thumbnails on the GPU, even in a directory with hundreds of files. */
final class MapThumbnails implements AutoCloseable {
    private final LinkedHashMap<MapLibrary.Preview, Identifier> images = new LinkedHashMap<>(16, .75f, true);
    private int serial;

    void draw(DrawContext ctx, MapLibrary.Preview preview, int x, int y, int side) {
        var id = images.computeIfAbsent(preview, this::upload);
        Render2D.texture(ctx, id, x, y, side, side, SIDE, SIDE);
    }

    private Identifier upload(MapLibrary.Preview preview) {
        var manager = MinecraftClient.getInstance().getTextureManager();
        var image = new NativeImage(SIDE, SIDE, false);
        for (int i = 0; i < AREA; i++) image.setColorArgb(i % SIDE, i / SIDE, preview.color(i));
        var id = Identifier.of("yachiyoc", "dynamic/map_gallery/" + serial++);
        manager.registerTexture(id, new NativeImageBackedTexture(() -> "map_gallery", image));
        return id;
    }

    void trim() {
        var manager = MinecraftClient.getInstance().getTextureManager();
        while (images.size() > 16) manager.destroyTexture(images.pollFirstEntry().getValue());
    }

    @Override public void close() {
        var manager = MinecraftClient.getInstance().getTextureManager();
        images.values().forEach(manager::destroyTexture);
        images.clear();
    }
}
