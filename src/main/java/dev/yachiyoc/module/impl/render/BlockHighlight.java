package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.render.ShapeMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Direction;

public final class BlockHighlight extends WorldOverlay {
    private final ColorSetting fill = color("fill", 0x4466D6FF);
    private final ColorSetting outline = color("outline", 0xFF66D6FF);
    private final EnumSetting<ShapeMode> shape = choice("shape", ShapeMode.class, ShapeMode.BOTH);
    private final BoolSetting faceOnly = toggle("face_only", false);

    public BlockHighlight() {
        super("block_highlight");
        throughWalls.set(false);
    }

    @Override
    protected void draw(MinecraftClient client) {
        if (!(client.crosshairTarget instanceof BlockHitResult hit) || hit.getType() == HitResult.Type.MISS) return;
        var pos = hit.getBlockPos();
        var voxel = client.world.getBlockState(pos).getOutlineShape(client.world, pos);
        for (var local : voxel.getBoundingBoxes()) {
            var box = local.offset(pos).expand(0.002);
            if (faceOnly.get()) {
                Direction side = hit.getSide();
                double x = side.getOffsetX() * (box.getLengthX() - 0.003);
                double y = side.getOffsetY() * (box.getLengthY() - 0.003);
                double z = side.getOffsetZ() * (box.getLengthZ() - 0.003);
                box = box.shrink(x, y, z);
            }
            render.box(box, fill.argb(), outline.argb(), shape.get());
        }
    }
}
