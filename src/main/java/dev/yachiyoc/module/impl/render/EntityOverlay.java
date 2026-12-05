package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.render.TracerRenderer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

public final class EntityOverlay extends WorldOverlay {
    public enum Kind { ESP, TRACERS, SKELETON, SHADER }
    private enum Style { BOX, OUTLINE, SCREEN }
    private enum ShaderStyle { OUTLINE, GLOW, FILL, GRADIENT }

    private final Kind kind;
    private final RegistryListSetting entities = selection("entities", RegistryKind.ENTITY, "minecraft:player");
    private final DoubleSetting range;
    private final ColorSetting color = color("color", 0xFF7CD8FF);
    private final DoubleSetting width;
    private final DoubleSetting worldWidth;
    private final DoubleSetting dashLength;
    private final DoubleSetting gapLength;
    private final DoubleSetting flowSpeed;
    private final DoubleSetting distanceFade;
    private final BoolSetting gradient;
    private final BoolSetting glow;
    private final ColorSetting gradientColor;
    private final EnumSetting<TracerRenderer.Origin> lineOrigin;
    private final EnumSetting<TracerRenderer.Anchor> lineAnchor;
    private final EnumSetting<TracerRenderer.Style> lineStyle;
    private final EnumSetting<TracerRenderer.WidthMode> widthMode;
    private final EnumSetting<Style> style;
    private final EnumSetting<ShaderStyle> shaderStyle;
    private final TracerRenderer.Options tracerOptions = new TracerRenderer.Options();

    public EntityOverlay(Kind kind) {
        super(kind.name().toLowerCase(java.util.Locale.ROOT));
        this.kind = kind;
        // 连线默认拉满 = 全量已加载；只有往下调 range 才会真正限制距离。
        range = kind == Kind.TRACERS ? number("range", 512, 8, 512, 1)
                : number("range", 96, 8, 192, 1);
        width = kind == Kind.TRACERS ? number("width", 0.5, 0.1, 12, 0.1)
                : kind == Kind.SKELETON ? number("width", 0.024, 0.005, 0.1, 0.001) : null;
        worldWidth = kind == Kind.TRACERS ? number("world_width", 0.02, 0.002, 0.2, 0.002) : null;
        lineOrigin = kind == Kind.TRACERS
                ? choice("origin", TracerRenderer.Origin.class, TracerRenderer.Origin.CROSSHAIR) : null;
        lineAnchor = kind == Kind.TRACERS
                ? choice("anchor", TracerRenderer.Anchor.class, TracerRenderer.Anchor.MIDDLE) : null;
        lineStyle = kind == Kind.TRACERS
                ? choice("style", TracerRenderer.Style.class, TracerRenderer.Style.SOLID) : null;
        widthMode = kind == Kind.TRACERS
                ? choice("width_mode", TracerRenderer.WidthMode.class, TracerRenderer.WidthMode.SCREEN) : null;
        gradient = kind == Kind.TRACERS ? toggle("gradient", false) : null;
        gradientColor = kind == Kind.TRACERS ? color("gradient_color", 0xFFB388FF) : null;
        glow = kind == Kind.TRACERS ? toggle("glow", false) : null;
        dashLength = kind == Kind.TRACERS ? number("dash_length", 0.4, 0.05, 2, 0.05) : null;
        gapLength = kind == Kind.TRACERS ? number("gap_length", 0.25, 0.02, 2, 0.02) : null;
        flowSpeed = kind == Kind.TRACERS ? number("flow_speed", 1.5, 0.1, 8, 0.1) : null;
        distanceFade = kind == Kind.TRACERS ? number("distance_fade", 0, 0, 100, 5) : null;
        style = kind == Kind.ESP ? choice("style", Style.class, Style.BOX) : null;
        shaderStyle = kind == Kind.SHADER ? choice("style", ShaderStyle.class, ShaderStyle.GLOW) : null;
        if (kind == Kind.TRACERS) {
            range.description(() -> Text.translatable("setting.yachiyoc.tracers.range.description"));
            group("line", color, width, worldWidth, lineOrigin, lineAnchor, lineStyle, widthMode,
                    gradient, gradientColor, glow, dashLength, gapLength, flowSpeed, distanceFade);
            gradientColor.visibleWhen(gradient::get);
            width.visibleWhen(() -> widthMode.get() == TracerRenderer.WidthMode.SCREEN);
            worldWidth.visibleWhen(() -> widthMode.get() == TracerRenderer.WidthMode.WORLD);
            dashLength.visibleWhen(() -> lineStyle.get() != TracerRenderer.Style.SOLID);
            gapLength.visibleWhen(() -> lineStyle.get() != TracerRenderer.Style.SOLID);
            flowSpeed.visibleWhen(() -> lineStyle.get() == TracerRenderer.Style.FLOW);
        }
        if (kind == Kind.ESP) {
            HudElementRegistry.attachElementBefore(VanillaHudElements.CROSSHAIR,
                    Identifier.of("yachiyoc", "screen_esp"), (context, ticks) -> drawScreen(context));
        }
    }

    private boolean matches(MinecraftClient client, Entity entity) {
        if (client.player == null) return false;
        // 连线拉到最大值时不再按距离过滤，直接吃 client.world.getEntities() 里所有已加载实体。
        boolean unlimited = kind == Kind.TRACERS && range.get() >= range.max();
        return entity != client.getCameraEntity() && entity.isAlive()
                && (unlimited || entity.squaredDistanceTo(client.player) <= range.get() * range.get())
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
        if (kind == Kind.TRACERS) {
            drawTracers(client);
            return;
        }
        for (var entity : client.world.getEntities()) {
            if (!matches(client, entity)) continue;
            switch (kind) {
                case ESP -> box(interpolatedBox(entity), color.argb());
                case SKELETON -> {
                    if (entity instanceof LivingEntity living) skeleton(living);
                }
                default -> { }
            }
        }
    }

    private void drawTracers(MinecraftClient client) {
        syncTracerOptions();
        Vec3d origin = TracerRenderer.origin(render, client, tracerOptions.origin);
        float tickDelta = render.tickDelta();
        for (var entity : client.world.getEntities()) {
            if (!matches(client, entity)) continue;
            TracerRenderer.draw(render, origin,
                    TracerRenderer.target(entity, tickDelta, tracerOptions.anchor), tracerOptions);
        }
    }

    private void syncTracerOptions() {
        tracerOptions.origin = lineOrigin.get();
        tracerOptions.anchor = lineAnchor.get();
        tracerOptions.style = lineStyle.get();
        tracerOptions.widthMode = widthMode.get();
        tracerOptions.pixelWidth = width.get().floatValue();
        tracerOptions.worldWidth = worldWidth.get().floatValue();
        tracerOptions.color = color.argb();
        tracerOptions.endColor = gradientColor.argb();
        tracerOptions.gradient = gradient.get();
        tracerOptions.glow = glow.get();
        tracerOptions.dashLength = dashLength.get().floatValue();
        tracerOptions.gapLength = gapLength.get().floatValue();
        tracerOptions.flowSpeed = flowSpeed.get().floatValue();
        tracerOptions.distanceFade = distanceFade.get().floatValue() / 100.0F;
        tracerOptions.maxDistance = range.get() >= range.max() ? 1024.0F : range.get().floatValue();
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
