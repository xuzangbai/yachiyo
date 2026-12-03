package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class PlayerEffects extends WorldOverlay {
    public enum Kind { POP, KILL }
    private final Kind kind;
    private final ColorSetting color;
    private final DoubleSetting seconds = number("seconds", 1, 0.1, 6, 0.05);
    private final BoolSetting ignoreSelf = toggle("ignore_self", true);
    private final BoolSetting option;
    private final BoolSetting onlyAttacked;
    private final BoolSetting lightning;
    private final List<Effect> effects = new ArrayList<>();
    private final java.util.Map<UUID, Long> attacked = new java.util.HashMap<>();

    public PlayerEffects(Kind kind) {
        super(kind == Kind.POP ? "pop_chams" : "kill_effects");
        this.kind = kind;
        color = color("color", kind == Kind.POP ? 0xFFF8DB82 : 0xFF8ACDFF);
        option = kind == Kind.POP ? toggle("only_one", false) : toggle("firework", true);
        onlyAttacked = kind == Kind.KILL ? toggle("only_attacked", true) : null;
        lightning = kind == Kind.KILL ? toggle("lightning", true) : null;
    }

    @Override
    public void onDisable() {
        effects.clear();
        attacked.clear();
    }

    public void recordHit(PlayerEntity player) {
        attacked.put(player.getUuid(), System.nanoTime());
    }

    public void addEffect(MinecraftClient client, PlayerEntity player) {
        if (player == client.player && ignoreSelf.get()) return;
        if (kind == Kind.KILL && onlyAttacked.get() && !attacked.containsKey(player.getUuid())) return;
        if (kind == Kind.POP && option.get()) effects.removeIf(effect -> effect.player().equals(player.getUuid()));
        if (effects.size() >= 64) effects.removeFirst();
        effects.add(new Effect(player.getUuid(), player.getEntityPos(), player.getHeight(), player.getBodyYaw(), System.nanoTime()));
        if (kind == Kind.KILL && option.get()) {
            for (int i = 0; i < 28; i++) {
                double a = i * 2.3999632;
                client.world.addParticleClient(ParticleTypes.FIREWORK, player.getX(), player.getY() + 0.7,
                        player.getZ(), Math.cos(a) * 0.18, 0.06 + (i % 7) * 0.035, Math.sin(a) * 0.18);
            }
        }
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        long now = System.nanoTime();
        effects.removeIf(effect -> now - effect.time() > seconds.get() * 1_000_000_000);
        attacked.values().removeIf(hit -> now - hit > 15_000_000_000L);
    }

    @Override
    protected void draw(MinecraftClient client) {
        long now = System.nanoTime();
        for (var effect : effects) {
            double age = Math.clamp((now - effect.time()) / (seconds.get() * 1_000_000_000), 0, 1);
            int fade = alpha(color.argb(), 1 - age);
            if (kind == Kind.POP) ghost(effect, age, fade);
            else {
                burst(effect, age, fade);
                if (lightning.get() && age < 0.45) lightning(effect, age, fade);
            }
        }
    }

    private void ghost(Effect effect, double age, int color) {
        double unit = effect.height() / 32;
        var anchor = effect.pos().add(0, age * 0.8, 0);
        double yaw = Math.toRadians(effect.yaw());
        cuboid(anchor, yaw, unit, -4, 24, -4, 4, 32, 4, color);
        cuboid(anchor, yaw, unit, -4, 12, -2, 4, 24, 2, color);
        cuboid(anchor, yaw, unit, -8, 12, -2, -4, 24, 2, color);
        cuboid(anchor, yaw, unit, 4, 12, -2, 8, 24, 2, color);
        cuboid(anchor, yaw, unit, -4, 0, -2, 0, 12, 2, color);
        cuboid(anchor, yaw, unit, 0, 0, -2, 4, 12, 2, color);
    }

    private void cuboid(Vec3d anchor, double yaw, double unit, int x0, int y0, int z0,
                         int x1, int y1, int z1, int color) {
        Vec3d[] points = new Vec3d[8];
        double sin = Math.sin(yaw);
        double cos = Math.cos(yaw);
        for (int i = 0; i < points.length; i++) {
            double x = ((i & 1) == 0 ? x0 : x1) * unit;
            double y = ((i & 2) == 0 ? y0 : y1) * unit;
            double z = ((i & 4) == 0 ? z0 : z1) * unit;
            points[i] = anchor.add(x * cos - z * sin, y, x * sin + z * cos);
        }
        int fill = alpha(color, 0.22);
        render.quad(points[0], points[1], points[3], points[2], fill);
        render.quad(points[4], points[6], points[7], points[5], fill);
        render.quad(points[0], points[2], points[6], points[4], fill);
        render.quad(points[1], points[5], points[7], points[3], fill);
        render.quad(points[0], points[4], points[5], points[1], fill);
        render.quad(points[2], points[3], points[7], points[6], fill);
        for (int i = 0; i < points.length; i++) {
            for (int bit = 1; bit <= 4; bit <<= 1) {
                if ((i & bit) == 0) segment(points[i], points[i | bit], color, 0.012);
            }
        }
    }

    private void burst(Effect effect, double age, int color) {
        Vec3d center = effect.pos().add(0, 0.08 + age * 0.55, 0);
        double radius = 0.4 + age * 2.4;
        for (int i = 0; i < 32; i++) {
            double a = i * Math.TAU / 32;
            double b = (i + 1) * Math.TAU / 32;
            segment(center.add(Math.cos(a) * radius, 0, Math.sin(a) * radius),
                    center.add(Math.cos(b) * radius, 0, Math.sin(b) * radius), color, 0.045);
        }
    }

    private void lightning(Effect effect, double age, int color) {
        var random = new java.util.Random(effect.time());
        Vec3d point = effect.pos();
        int tint = alpha(color, 1 - age / 0.45);
        for (int i = 0; i < 11; i++) {
            Vec3d next = effect.pos().add(random.nextDouble(-0.45, 0.45), (i + 1) * 0.85,
                    random.nextDouble(-0.45, 0.45));
            segment(point, next, tint, 0.07);
            if (i > 2 && i % 3 == 0) segment(next, next.add(random.nextDouble(-1, 1), -0.65,
                    random.nextDouble(-1, 1)), alpha(tint, 0.65), 0.04);
            point = next;
        }
    }

    private record Effect(UUID player, Vec3d pos, float height, float yaw, long time) { }
}
