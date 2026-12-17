package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.TriggerMode;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.rotation.ClientSilentRotation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.Perspective;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

public final class CameraOptions {
    private CameraOptions() { }

    public static final class Zoom extends RenderModule {
        private final DoubleSetting multiplier = number("multiplier", 3, 1, 12, 0.1);
        private final BoolSetting smooth = toggle("smooth", true);
        private final BoolSetting cinematic = toggle("cinematic", false);
        private final BoolSetting scroll = toggle("scroll", true);
        private double scrollOffset;
        private double current = 1;
        private long previousFrame;

        public Zoom() {
            super("zoom");
            trigger.set(TriggerMode.HOLD);
            bind.set(GLFW.GLFW_KEY_C);
        }

        public float fov(float original) {
            long now = System.nanoTime();
            double elapsed = Math.min(0.1, (now - previousFrame) / 1_000_000_000.0);
            previousFrame = now;
            double target = enabled() ? Math.clamp(multiplier.get() + scrollOffset, 1, 12) : 1;
            current = smooth.get() ? MathHelper.lerp(1 - Math.exp(-18 * elapsed), current, target) : target;
            if (Math.abs(current - target) < 0.001) current = target;
            return (float) (original / current);
        }

        public boolean scroll(double amount) {
            if (!scroll.get() || amount == 0) return false;
            scrollOffset = Math.clamp(multiplier.get() + scrollOffset + amount * 0.5, 1, 12) - multiplier.get();
            return true;
        }

        public boolean cinematic() {
            return cinematic.get();
        }

        @Override
        public void onDisable() {
            scrollOffset = 0;
        }
    }

    public static final class ViewClip extends RenderModule {
        private final DoubleSetting distance = number("distance", 4, 1, 32, 0.1);
        private final BoolSetting clip = toggle("clip", true);

        public ViewClip() {
            super("view_clip");
        }

        public float distance() {
            return distance.get().floatValue();
        }

        public boolean clip() {
            return clip.get();
        }
    }

    public static final class FreeLook extends RenderModule {
        private final BoolSetting thirdPerson = toggle("third_person", true);
        private Perspective previous;
        private boolean tookPerspective;
        private boolean tracking;
        private float yaw;
        private float pitch;

        public FreeLook() {
            super("free_look");
            trigger.set(TriggerMode.HOLD);
        }

        @Override
        public void tickWorld(MinecraftClient client) {
            if (tracking) return;
            tracking = true;
            yaw = ClientSilentRotation.viewYaw(client.player, client.player.getYaw());
            pitch = ClientSilentRotation.viewPitch(client.player, client.player.getPitch());
            previous = client.options.getPerspective();
            tookPerspective = previous.isFirstPerson() && thirdPerson.get();
            if (tookPerspective) client.options.setPerspective(Perspective.THIRD_PERSON_BACK);
        }

        @Override
        public void onDisable() {
            var client = MinecraftClient.getInstance();
            if (tookPerspective && client.options != null
                    && client.options.getPerspective() == Perspective.THIRD_PERSON_BACK) {
                client.options.setPerspective(previous);
            }
            tookPerspective = false;
            tracking = false;
        }

        public boolean move(MinecraftClient client, double dx, double dy) {
            if (client.player == null) return false;
            tickWorld(client);
            yaw = MathHelper.wrapDegrees(yaw + (float) dx * 0.15F);
            pitch = MathHelper.clamp(pitch + (float) dy * 0.15F, -90, 90);
            return true;
        }

        public boolean tracking() { return tracking; }
        public float yaw() { return yaw; }
        public float pitch() { return pitch; }
    }

    public static final class AspectRatio extends RenderModule {
        private final DoubleSetting ratio = number("ratio", 1.7778, 0.5, 4, 0.01);

        public AspectRatio() {
            super("aspect_ratio");
        }

        public float ratio() { return ratio.get().floatValue(); }
    }

    public static final class NoBob extends RenderModule {
        private final DoubleSetting multiplier = number("multiplier", 0, 0, 2, 0.05);

        public NoBob() {
            super("no_bob");
        }

        public float multiplier() { return multiplier.get().floatValue(); }
    }
}
