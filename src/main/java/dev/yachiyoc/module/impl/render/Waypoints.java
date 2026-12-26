package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.command.CommandContext;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.StringSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

public final class Waypoints extends WorldOverlay {
    private final ColorSetting color = color("color", 0xFFD8FF9C);
    private final StringSetting saved = add(new StringSetting(id(), "positions", "").localOnly());

    public Waypoints() {
        super("waypoints");
        saved.visibleWhen(() -> false);
    }

    @Override
    protected void draw(MinecraftClient client) {
        for (var marker : points(scope(client))) {
            var center = marker.pos().toCenterPos();
            var offset = center.subtract(render.cameraPos());
            double distance = offset.length();
            box(marker.pos(), color.argb());
            var labelAnchor = distance > 96 ? render.cameraPos().add(offset.multiply(96 / distance)) : center.add(0, 1, 0);
            var label = Text.translatable("render.yachiyoc.waypoint.label", marker.name(), Math.round(distance));
            render.text(label, labelAnchor, Math.max(1, (float) Math.min(96, distance) / 14),
                    color.argb(), true, throughWalls.get());
        }
    }

    public static void command(CommandContext context) {
        if (context.client().world == null || context.client().player == null) {
            context.error(Text.translatable("command.yachiyoc.waypoint.world"));
            return;
        }
        if (!(YachiyoC.modules().byId("waypoints") instanceof Waypoints waypoints)) return;
        String scope = scope(context.client());
        String name = context.joinFrom(1).strip().replace('|', '_').replaceAll("[\\r\\n]", " ");
        switch (context.arg(0)) {
            case "add", "remove" -> {
                if (name.isBlank()) {
                    context.error(Text.translatable("command.yachiyoc.waypoint.usage"));
                    return;
                }
                List<String> lines = new ArrayList<>(waypoints.saved.get().lines().toList());
                boolean removed = lines.removeIf(line -> line.startsWith(scope + "|" + name + "|"));
                if (context.arg(0).equals("add")) {
                    BlockPos pos = context.client().player.getBlockPos();
                    lines.add(String.join("|", scope, name, Integer.toString(pos.getX()),
                            Integer.toString(pos.getY()), Integer.toString(pos.getZ())));
                } else if (!removed) {
                    context.error(Text.translatable("command.yachiyoc.waypoint.missing", name));
                    return;
                }
                waypoints.saved.set(String.join("\n", lines));
                YachiyoC.saveAll();
                context.reply(Text.translatable("command.yachiyoc.waypoint." + context.arg(0), name));
            }
            case "list" -> {
                var points = waypoints.points(scope);
                if (points.isEmpty()) context.reply(Text.translatable("command.yachiyoc.waypoint.empty"));
                for (var point : points) context.reply(Text.translatable("command.yachiyoc.waypoint.entry",
                        point.name(), point.pos().getX(), point.pos().getY(), point.pos().getZ()));
            }
            default -> context.error(Text.translatable("command.yachiyoc.waypoint.usage"));
        }
    }

    static String scope(MinecraftClient client) {
        var entry = client.getCurrentServerEntry();
        var server = client.getServer();
        String session = entry != null ? entry.address : server != null
                ? server.getSavePath(net.minecraft.util.WorldSavePath.ROOT).normalize().toString() : "local";
        return session.replace('|', '_') + "@" + client.world.getRegistryKey().getValue();
    }

    private List<Point> points(String scope) {
        List<Point> points = new ArrayList<>();
        for (String line : saved.get().lines().toList()) {
            if (!line.startsWith(scope + "|")) continue;
            String[] parts = line.split("\\|", -1);
            if (parts.length != 5) continue;
            try {
                points.add(new Point(parts[1], new BlockPos(Integer.parseInt(parts[2]),
                        Integer.parseInt(parts[3]), Integer.parseInt(parts[4]))));
            } catch (NumberFormatException ignored) {
                // An invalid saved entry must not hide the remaining waypoints.
            }
        }
        return points;
    }

    private record Point(String name, BlockPos pos) { }
}
