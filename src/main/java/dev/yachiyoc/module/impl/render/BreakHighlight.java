package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.mixin.WorldBreakingAccessor;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.math.Box;

public final class BreakHighlight extends WorldOverlay {
    private final ColorSetting tint = color("color", 0xFFFF7777);
    private final BoolSetting progress = toggle("progress", true);
    private final BoolSetting grow = toggle("grow", true);

    public BreakHighlight() {
        super("break_highlight");
    }

    @Override
    protected void draw(MinecraftClient client) {
        var entries = ((WorldBreakingAccessor) client.worldRenderer).yachiyoc$breaking();
        for (var info : entries.values()) {
            var pos = info.getPos();
            if (render.cameraPos().squaredDistanceTo(pos.toCenterPos()) > 64 * 64) continue;
            var shape = client.world.getBlockState(pos).getOutlineShape(client.world, pos);
            if (shape.isEmpty()) continue;
            double completion = (info.getStage() + 1) / 10.0;
            Box bounds = shape.getBoundingBox().offset(pos).expand(0.004);
            if (grow.get()) {
                var center = bounds.getCenter();
                bounds = new Box(center.lerp(bounds.getMinPos(), completion), center.lerp(bounds.getMaxPos(), completion));
            }
            box(bounds, tint.argb());
            if (progress.get()) {
                render.text(Text.literal(Math.round(completion * 100) + "%"), pos.toCenterPos().add(0, 0.6, 0),
                        0.9F, tint.argb(), true, throughWalls.get());
            }
        }
    }
}
