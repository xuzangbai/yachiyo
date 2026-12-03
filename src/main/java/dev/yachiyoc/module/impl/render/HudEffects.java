package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.EntityHitResult;

public final class HudEffects {
    private HudEffects() { }

    public static final class Crosshair extends RenderModule {
        private enum Style { CROSS, DOT, RING }
        private final EnumSetting<Style> style = choice("style", Style.class, Style.CROSS);
        private final ColorSetting color = color("color", 0xFFF5F8FF);
        private final ColorSetting target = color("target_color", 0xFFEF756D);
        private final DoubleSetting size = number("size", 5, 1, 20, 1);
        private final DoubleSetting gap = number("gap", 3, 0, 12, 1);
        private final DoubleSetting thickness = number("thickness", 1, 1, 5, 1);
        private final BoolSetting dynamic = toggle("dynamic", true);
        private final BoolSetting outline = toggle("outline", true);

        public Crosshair() { super("crosshair"); }

        public boolean draw(DrawContext context, MinecraftClient client) {
            var player = client.player;
            if (player == null || !client.options.getPerspective().isFirstPerson() || player.isSpectator()) return false;
            int x = context.getScaledWindowWidth() / 2;
            int y = context.getScaledWindowHeight() / 2;
            int radius = gap.get().intValue() + (dynamic.get() ? Math.round((1 - player.getAttackCooldownProgress(0)) * 4) : 0);
            drawAt(context, x, y, radius, client.crosshairTarget instanceof EntityHitResult);
            return true;
        }

        public void drawPreview(DrawContext context, boolean aiming) {
            drawAt(context, 0, 0, gap.get().intValue() + (dynamic.get() && aiming ? 2 : 0), aiming);
        }

        private void drawAt(DrawContext context, int x, int y, int radius, boolean aiming) {
            int size = this.size.get().intValue();
            int half = (thickness.get().intValue() - 1) / 2;
            int end = thickness.get().intValue() - half;
            int tint = aiming ? target.argb() : color.argb();
            switch (style.get()) {
                case CROSS -> {
                    rect(context, x - radius - size, y - half, x - radius, y + end, tint);
                    rect(context, x + radius + 1, y - half, x + radius + 1 + size, y + end, tint);
                    rect(context, x - half, y - radius - size, x + end, y - radius, tint);
                    rect(context, x - half, y + radius + 1, x + end, y + radius + 1 + size, tint);
                }
                case DOT -> rect(context, x - half, y - half, x + end, y + end, tint);
                case RING -> {
                    for (int i = 0; i < 40; i++) {
                        double angle = i * Math.TAU / 40;
                        int px = x + (int) Math.round(Math.cos(angle) * size);
                        int py = y + (int) Math.round(Math.sin(angle) * size);
                        rect(context, px - half, py - half, px + end, py + end, tint);
                    }
                }
            }
        }

        private void rect(DrawContext context, int x, int y, int right, int bottom, int color) {
            if (outline.get()) context.fill(x - 1, y - 1, right + 1, bottom + 1, 0xB0000000);
            context.fill(x, y, right, bottom, color);
        }
    }

    public static final class Hitmarker extends RenderModule {
        private final ColorSetting color = color("color", 0xFFFF6C73);
        private final DoubleSetting seconds = number("seconds", 0.35, 0.1, 2, 0.05);
        private final DoubleSetting size = number("size", 7, 2, 20, 1);
        private long hit;

        public Hitmarker() {
            super("hitmarker");
            HudElementRegistry.attachElementAfter(VanillaHudElements.CROSSHAIR,
                    Identifier.of("yachiyoc", "hitmarker"), (context, ticks) -> draw(context));
        }

        public void hit() { hit = System.nanoTime(); }

        @Override
        public void onDisable() { hit = 0; }

        private void draw(DrawContext context) {
            if (!enabled() || hit == 0) return;
            var client = MinecraftClient.getInstance();
            if (client.player == null || !client.options.getPerspective().isFirstPerson()) return;
            double opacity = 1 - (System.nanoTime() - hit) / (seconds.get() * 1_000_000_000);
            if (opacity <= 0) return;
            int tint = WorldOverlay.alpha(color.argb(), opacity);
            int x = context.getScaledWindowWidth() / 2;
            int y = context.getScaledWindowHeight() / 2;
            for (int i = 3; i < 3 + size.get().intValue(); i++) {
                for (int dx : new int[]{-i, i}) {
                    context.fill(x + dx, y - i, x + dx + 1, y - i + 1, tint);
                    context.fill(x + dx, y + i, x + dx + 1, y + i + 1, tint);
                }
            }
        }
    }

    public static final class BetterHotbar extends RenderModule {
        private final DoubleSetting speed = number("speed", 18, 2, 50, 1);
        private long previousFrame;
        private double position;

        public BetterHotbar() { super("better_hotbar"); }

        public int position(int vanilla, int base) {
            int target = vanilla - base;
            long now = System.nanoTime();
            if (previousFrame == 0) position = target;
            else {
                double seconds = Math.min(0.1, (now - previousFrame) / 1_000_000_000.0);
                position += (target - position) * (1 - Math.exp(-speed.get() * seconds));
            }
            previousFrame = now;
            return base + (int) Math.round(position);
        }

        @Override
        public void onDisable() { previousFrame = 0; }
    }

    public static final class Blur extends RenderModule {
        private final DoubleSetting radius = number("radius", 6, 1, 10, 1);

        public Blur() { super("blur"); }

        public int radius() { return radius.get().intValue(); }
    }
}
