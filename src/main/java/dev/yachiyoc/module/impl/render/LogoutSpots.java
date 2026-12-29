package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.easteregg.HimPlayer;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.math.Box;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class LogoutSpots extends WorldOverlay {
    private final ColorSetting color = color("color", 0xFFFAAB7B);
    private final DoubleSetting minutes = number("minutes", 15, 1, 120, 1);
    private final Map<UUID, Spot> seen = new HashMap<>();
    private final Map<UUID, Spot> loggedOut = new HashMap<>();

    public LogoutSpots() {
        super("logout_spots");
    }

    @Override
    public void onDisable() {
        seen.clear();
        loggedOut.clear();
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        var handler = client.getNetworkHandler();
        if (handler == null) return;
        long now = System.nanoTime();
        for (var player : client.world.getPlayers()) {
            if (player == client.player || player instanceof HimPlayer || !player.isAlive()) continue;
            seen.put(player.getUuid(), new Spot(player.getName().getString(), player.getBoundingBox(), now));
        }
        var entries = seen.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (handler.getPlayerListEntry(entry.getKey()) != null) continue;
            var spot = entry.getValue();
            if (now - spot.time() < 5_000_000_000L) {
                loggedOut.put(entry.getKey(), new Spot(spot.name(), spot.bounds(), now));
            }
            entries.remove();
        }
        loggedOut.entrySet().removeIf(entry -> handler.getPlayerListEntry(entry.getKey()) != null
                || now - entry.getValue().time() > minutes.get() * 60_000_000_000L);
    }

    @Override
    protected void draw(MinecraftClient client) {
        for (var spot : loggedOut.values()) {
            if (spot.bounds().getCenter().squaredDistanceTo(render.cameraPos()) > 150 * 150) continue;
            box(spot.bounds(), color.argb());
            render.text(Text.translatable("render.yachiyoc.logout.label", spot.name()),
                    spot.bounds().getCenter().withAxis(net.minecraft.util.math.Direction.Axis.Y, spot.bounds().maxY + 0.3),
                    1, color.argb(), true, throughWalls.get());
        }
    }

    private record Spot(String name, Box bounds, long time) { }
}
