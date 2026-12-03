package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

import java.util.LinkedHashMap;
import java.util.Map;

public final class PlaceEcho extends WorldOverlay {
    private final DoubleSetting seconds = number("seconds", 0.6, 0.1, 5, 0.05);
    private final ColorSetting color = color("color", 0xFF82DEFF);
    private final BoolSetting shrink = toggle("shrink", false);
    private final Map<BlockPos, Echo> pending = new LinkedHashMap<>();
    private final Map<BlockPos, Long> echoes = new LinkedHashMap<>();

    public PlaceEcho() {
        super("place_echo");
    }

    public void attempt(BlockPos pos, BlockState before) {
        pending.put(pos, new Echo(before, System.nanoTime()));
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        long now = System.nanoTime();
        pending.entrySet().removeIf(entry -> {
            var state = client.world.getBlockState(entry.getKey());
            if (state != entry.getValue().before() && !state.isAir()) {
                echoes.put(entry.getKey(), now);
                return true;
            }
            return now - entry.getValue().time() > 1_000_000_000L;
        });
        echoes.values().removeIf(time -> now - time > seconds.get() * 1_000_000_000);
    }

    @Override
    public void onDisable() {
        pending.clear();
        echoes.clear();
    }

    @Override
    protected void draw(MinecraftClient client) {
        long now = System.nanoTime();
        echoes.forEach((pos, time) -> {
            double ratio = Math.clamp(1 - (now - time) / (seconds.get() * 1_000_000_000), 0, 1);
            var shape = client.world.getBlockState(pos).getOutlineShape(client.world, pos);
            if (shape.isEmpty()) return;
            Box bounds = shape.getBoundingBox().offset(pos).expand(0.004);
            if (shrink.get()) {
                var center = bounds.getCenter();
                bounds = new Box(center.lerp(bounds.getMinPos(), ratio), center.lerp(bounds.getMaxPos(), ratio));
            }
            box(bounds, alpha(color.argb(), ratio));
        });
    }

    private record Echo(BlockState before, long time) { }
}
