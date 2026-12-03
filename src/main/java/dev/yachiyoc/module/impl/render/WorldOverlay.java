package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.render.Render;
import dev.yachiyoc.render.RenderApi;
import dev.yachiyoc.render.ShapeMode;
import dev.yachiyoc.module.setting.BoolSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

abstract class WorldOverlay extends RenderModule {
    protected final RenderApi render = Render.api();
    protected final BoolSetting throughWalls = toggle("through_walls", true);

    WorldOverlay(String id) {
        super(id);
    }

    @Override
    public final void renderWorld(MinecraftClient client) {
        boolean previous = render.throughWalls();
        render.throughWalls(throughWalls.get());
        try {
            draw(client);
        } finally {
            render.throughWalls(previous);
        }
    }

    protected abstract void draw(MinecraftClient client);

    protected final void box(BlockPos pos, int color) {
        box(new Box(pos).expand(0.003), color);
    }

    protected final void box(Box box, int color) {
        render.box(box, alpha(color, 0.23), color, ShapeMode.BOTH);
    }

    protected final Box interpolatedBox(Entity entity) {
        return entity.getBoundingBox().offset(entity.getLerpedPos(render.tickDelta()).subtract(entity.getEntityPos()));
    }

    protected final void segment(Vec3d from, Vec3d to, int color, double width) {
        if (from.squaredDistanceTo(to) > 1e-8) render.ribbon(from, to, (float) width, color);
    }

    static int alpha(int color, double opacity) {
        return (color & 0xFFFFFF) | ((int) Math.round((color >>> 24) * Math.clamp(opacity, 0, 1)) << 24);
    }
}
