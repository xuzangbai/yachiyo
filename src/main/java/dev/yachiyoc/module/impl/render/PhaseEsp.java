package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

public final class PhaseEsp extends WorldOverlay {
    private final BoolSetting diagonal = toggle("diagonal", true);
    private final BoolSetting safe = toggle("safe_only", false);
    private final BoolSetting line = toggle("line", true);
    private final ColorSetting unsafeColor = color("unsafe_color", 0xEEFF5656);
    private final ColorSetting obsidianColor = color("obsidian_color", 0xFFFFCB54);
    private final ColorSetting bedrockColor = color("bedrock_color", 0xFF6BFF8C);

    public PhaseEsp() {
        super("phase_esp");
    }

    @Override
    protected void draw(MinecraftClient client) {
        if (!client.player.isOnGround()) return;
        var pos = client.player.getBlockPos();
        double localX = client.player.getX() - pos.getX();
        double localZ = client.player.getZ() - pos.getZ();
        for (int x = -1; x <= 1; x++) {
            if (x < 0 && localX > 0.35 || x > 0 && localX < 0.65) continue;
            for (int z = -1; z <= 1; z++) {
                if (z < 0 && localZ > 0.35 || z > 0 && localZ < 0.65) continue;
                if (x == 0 && z == 0 || x != 0 && z != 0 && !diagonal.get()) continue;
                var target = pos.add(x, 0, z);
                if (client.world.getBlockState(target).getCollisionShape(client.world, target).isEmpty()) continue;
                int resistance = TerrainOverlay.resistance(client.world, target);
                if (resistance == 0 && safe.get()) continue;
                int color = switch (resistance) {
                    case 1 -> obsidianColor.argb();
                    case 2 -> bedrockColor.argb();
                    default -> unsafeColor.argb();
                };
                if (!line.get()) {
                    box(new Box(target).withMaxY(target.getY() + 0.03), color);
                    continue;
                }
                double edgeX = pos.getX() + (x > 0 ? 1 : 0);
                double edgeZ = pos.getZ() + (z > 0 ? 1 : 0);
                Vec3d start = new Vec3d(edgeX, pos.getY() + 0.015, edgeZ);
                Vec3d end = start.add(x == 0 ? 1 : 0, x != 0 && z != 0 ? 1 : 0, z == 0 ? 1 : 0);
                segment(start, end, color, 0.025);
            }
        }
    }
}
