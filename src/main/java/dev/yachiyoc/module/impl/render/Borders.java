package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

public final class Borders extends WorldOverlay {
    private final BoolSetting chunks = toggle("chunks", true);
    private final BoolSetting regions = toggle("regions", false);
    private final BoolSetting maps = toggle("maps", false);
    private final ColorSetting chunkColor = color("chunk_color", 0xEA55D5FF);
    private final ColorSetting regionColor = color("region_color", 0xFFE28AFF);
    private final ColorSetting mapColor = color("map_color", 0xFFFFCB72);

    public Borders() {
        super("borders");
    }

    @Override
    protected void draw(MinecraftClient client) {
        if (chunks.get()) boundary(client, 16, 0, chunkColor.argb());
        if (regions.get()) boundary(client, 512, 0, regionColor.argb());
        if (maps.get()) boundary(client, 128, -64, mapColor.argb());
    }

    private void boundary(MinecraftClient client, int size, int offset, int color) {
        var center = client.player.getBlockPos();
        int x = Math.floorDiv(center.getX() - offset, size) * size + offset;
        int z = Math.floorDiv(center.getZ() - offset, size) * size + offset;
        double bottom = client.world.getBottomY();
        double top = bottom + client.world.getHeight();
        render.box(new Box(x, bottom, z, x + size, top, z + size), 0, color,
                dev.yachiyoc.render.ShapeMode.LINES);
        double y = client.player.getY();
        segment(new Vec3d(x, y, z), new Vec3d(x + size, y, z), color, 0.025);
        segment(new Vec3d(x + size, y, z), new Vec3d(x + size, y, z + size), color, 0.025);
        segment(new Vec3d(x + size, y, z + size), new Vec3d(x, y, z + size), color, 0.025);
        segment(new Vec3d(x, y, z + size), new Vec3d(x, y, z), color, 0.025);
    }
}
