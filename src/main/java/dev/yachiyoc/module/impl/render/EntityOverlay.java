package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.render.ShapeMode;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

public final class EntityOverlay extends WorldOverlay {
    public enum Kind { ESP, TRACERS, SKELETON, SHADER }
    private enum Style { BOX, OUTLINE, SCREEN }
    private enum ShaderStyle { OUTLINE, GLOW, FILL, GRADIENT }

    private final Kind kind;
    private final RegistryListSetting entities = selection("entities", RegistryKind.ENTITY, "minecraft:player");
    private final DoubleSetting range = number("range", 96, 8, 192, 1);
    private final ColorSetting color = color("color", 0xFF7CD8FF);
    private final DoubleSetting width;
    private final BoolSetting feet;
    private final EnumSetting<Style> style;
    private final EnumSetting<ShaderStyle> shaderStyle;

    public EntityOverlay(Kind kind) {
        super(kind.name().toLowerCase(java.util.Locale.ROOT));
        this.kind = kind;
        width = kind == Kind.TRACERS ? number("width", 1.5, 0.5, 6, 0.25)
                : kind == Kind.SKELETON ? number("width", 0.024, 0.005, 0.1, 0.001) : null;
        feet = kind == Kind.TRACERS ? toggle("feet", false) : null;
        style = kind == Kind.ESP ? choice("style", Style.class, Style.BOX) : null;
        shaderStyle = kind == Kind.SHADER ? choice("style", ShaderStyle.class, ShaderStyle.GLOW) : null;
        if (kind == Kind.ESP) {
            HudElementRegistry.attachElementBefore(VanillaHudElements.CROSSHAIR,
                    Identifier.of("yachiyoc", "screen_esp"), (context, ticks) -> drawScreen(context));
        }
    }

    private boolean matches(MinecraftClient client, Entity entity) {
        return entity != client.getCameraEntity() && entity.isAlive()
                && client.player != null && entity.squaredDistanceTo(client.player) <= range.get() * range.get()
                && entities.contains(Registries.ENTITY_TYPE.getId(entity.getType()).toString());
    }

    public static Integer outline(MinecraftClient client, Entity entity) {
        var shader = active("shader", EntityOverlay.class);
        if (shader != null && shader.matches(client, entity)) return shader.color.argb() & 0xFFFFFF;
        var esp = active("esp", EntityOverlay.class);
        return esp != null && esp.style.get() == Style.OUTLINE && esp.matches(client, entity)
                ? esp.color.argb() & 0xFFFFFF : null;
    }

    public static Identifier outlineEffect(Identifier vanilla) {
        var shader = active("shader", EntityOverlay.class);
        return shader == null ? vanilla : Identifier.of("yachiyoc",
                "entity_" + shader.shaderStyle.get().name().toLowerCase(java.util.Locale.ROOT));
    }

    @Override
    protected void draw(MinecraftClient client) {
        if (kind == Kind.SHADER || kind == Kind.ESP && style.get() != Style.BOX) {
            if (kind == Kind.ESP && style.get() == Style.SCREEN) collectScreen(client);
            return;
        }
        Vec3d origin = render.cameraPos().add(Vec3d.fromPolar(client.gameRenderer.getCamera().getPitch(),
                client.gameRenderer.getCamera().getYaw()).multiply(0.35));
        for (var entity : client.world.getEntities()) {
            if (!matches(client, entity)) continue;
            switch (kind) {
                case ESP -> box(interpolatedBox(entity), color.argb());
                case TRACERS -> render.line(origin, entity.getLerpedPos(render.tickDelta())
                        .add(0, feet.get() ? 0 : entity.getHeight() / 2, 0), color.argb(), width.get().floatValue());
                case SKELETON -> {
                    if (entity instanceof LivingEntity living) skeleton(living);
                }
                case SHADER -> { }
            }
        }
    }

    private final java.util.List<ScreenBox> screenBoxes = new java.util.ArrayList<>();

    private void collectScreen(MinecraftClient client) {
        screenBoxes.clear();
        for (var entity : client.world.getEntities()) {
            if (!matches(client, entity)) continue;
            var box = interpolatedBox(entity);
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            boolean visible = true;
            for (int i = 0; i < 8; i++) {
                var point = render.project(new Vec3d((i & 1) == 0 ? box.minX : box.maxX,
                        (i & 2) == 0 ? box.minY : box.maxY, (i & 4) == 0 ? box.minZ : box.maxZ));
                if (point == null) {
                    visible = false;
                    break;
                }
                minX = Math.min(minX, point.x);
                minY = Math.min(minY, point.y);
                maxX = Math.max(maxX, point.x);
                maxY = Math.max(maxY, point.y);
            }
            if (visible) screenBoxes.add(new ScreenBox(minX, minY, maxX, maxY));
        }
    }

    @Override
    public void onDisable() {
        screenBoxes.clear();
    }

    private void drawScreen(DrawContext context) {
        if (!enabled() || style.get() != Style.SCREEN || MinecraftClient.getInstance().world == null) return;
        for (ScreenBox box : screenBoxes) {
            int left = (int) Math.floor(box.left());
            int top = (int) Math.floor(box.top());
            int right = (int) Math.ceil(box.right());
            int bottom = (int) Math.ceil(box.bottom());
            if (right < 0 || bottom < 0 || left > context.getScaledWindowWidth()
                    || top > context.getScaledWindowHeight()) continue;
            context.fill(left, top, right, top + 1, color.argb());
            context.fill(left, bottom - 1, right, bottom, color.argb());
            context.fill(left, top, left + 1, bottom, color.argb());
            context.fill(right - 1, top, right, bottom, color.argb());
        }
    }

    private void skeleton(LivingEntity entity) {
        float delta = render.tickDelta();
        Vec3d base = entity.getLerpedPos(delta);
        double height = entity.getHeight();
        float yaw = (float) Math.toRadians(entity.getBodyYaw());
        Vec3d lateral = new Vec3d(Math.cos(yaw), 0, Math.sin(yaw));
        Vec3d forward = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
        Vec3d pelvis = base.add(0, height * 0.48, 0);
        Vec3d shoulders = base.add(0, height * 0.76, 0);
        Vec3d head = base.add(0, height * 0.98, 0);
        double stride = entity instanceof PlayerEntity
                ? Math.cos(entity.limbAnimator.getAnimationProgress(delta)) * entity.limbAnimator.getSpeed() : 0;
        segment(pelvis, shoulders, color.argb(), width.get());
        segment(shoulders, head, color.argb(), width.get());
        for (int side : new int[] {-1, 1}) {
            Vec3d shoulder = shoulders.add(lateral.multiply(side * height * 0.15));
            Vec3d hip = pelvis.add(lateral.multiply(side * height * 0.075));
            segment(shoulders, shoulder, color.argb(), width.get());
            segment(pelvis, hip, color.argb(), width.get());
            segment(shoulder, shoulder.add(forward.multiply(-side * stride * 0.45)).add(0, -height * 0.31, 0),
                    color.argb(), width.get());
            segment(hip, base.add(lateral.multiply(side * height * 0.075)).add(forward.multiply(side * stride * 0.5)),
                    color.argb(), width.get());
        }
    }

    private record ScreenBox(double left, double top, double right, double bottom) { }
}
