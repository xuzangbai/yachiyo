package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

public final class Trails extends WorldOverlay {
    private final BoolSetting self = toggle("self", true);
    private final RegistryListSetting entities = selection("entities", RegistryKind.ENTITY);
    private final DoubleSetting seconds = number("seconds", 5, 1, 30, 0.5);
    private final DoubleSetting width = number("width", 0.035, 0.01, 0.3, 0.005);
    private final ColorSetting color = color("color", 0xFF7EF2D5);
    private final Map<Integer, ArrayDeque<Point>> paths = new HashMap<>();
    private int tick;

    public Trails() {
        super("trails");
    }

    @Override
    public void onDisable() {
        paths.clear();
        tick = 0;
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        tick++;
        for (var iterator = paths.values().iterator(); iterator.hasNext();) {
            var path = iterator.next();
            while (!path.isEmpty() && tick - path.getFirst().tick() > seconds.get() * 20) path.removeFirst();
            if (path.isEmpty()) iterator.remove();
        }
        for (var entity : client.world.getEntities()) {
            if (entity == client.player ? !self.get() : !entities.contains(Registries.ENTITY_TYPE.getId(entity.getType()).toString())) continue;
            if (entity.squaredDistanceTo(client.player) > 128 * 128) continue;
            var path = paths.computeIfAbsent(entity.getId(), ignored -> new ArrayDeque<>());
            Vec3d pos = entity.getEntityPos().add(0, 0.07, 0);
            if (!path.isEmpty()) {
                double distance = path.getLast().position().squaredDistanceTo(pos);
                if (distance < 0.001) continue;
                if (distance > 64) path.clear();
            }
            path.addLast(new Point(pos, tick));
        }
    }

    @Override
    protected void draw(MinecraftClient client) {
        for (var path : paths.values()) {
            Point previous = null;
            for (Point point : path) {
                if (previous != null) segment(previous.position(), point.position(),
                        alpha(color.argb(), 1 - (tick - point.tick()) / (seconds.get() * 20)), width.get());
                previous = point;
            }
        }
    }

    private record Point(Vec3d position, int tick) { }
}
