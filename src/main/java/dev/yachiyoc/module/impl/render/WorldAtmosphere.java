package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.world.biome.ColorResolver;
import net.minecraft.client.color.world.BiomeColors;
import org.joml.Vector4f;

public final class WorldAtmosphere {
    private WorldAtmosphere() { }

    public static final class Ambience extends RenderModule {
        public enum Weather { VANILLA, CLEAR, RAIN, THUNDER }

        private final BoolSetting fixedTime = toggle("fixed_time", false);
        private final DoubleSetting time = number("time", 6000, 0, 23999, 1);
        private final EnumSetting<Weather> weather = choice("weather", Weather.class, Weather.VANILLA);
        private final BoolSetting grass = toggle("grass", false);
        private final BoolSetting foliage = toggle("foliage", false);
        private final BoolSetting water = toggle("water", false);
        private final ColorSetting grassColor = color("grass_color", 0xFF70C57D);
        private final ColorSetting foliageColor = color("foliage_color", 0xFF78C48A);
        private final ColorSetting waterColor = color("water_color", 0xFF558DDA);
        private int lastGrass;
        private int lastFoliage;
        private int lastWater;
        private boolean changed;
        private static volatile Tint biomeTint;

        public Ambience() {
            super("ambience");
            time.visibleWhen(fixedTime::get);
            grassColor.visibleWhen(grass::get);
            foliageColor.visibleWhen(foliage::get);
            waterColor.visibleWhen(water::get);
        }

        public long time(long vanilla) { return fixedTime.get() ? time.get().longValue() : vanilla; }
        public Weather weather() { return weather.get(); }

        public static int tint(ColorResolver resolver) {
            Tint tint = biomeTint;
            if (tint == null) return 0;
            if (resolver == BiomeColors.GRASS_COLOR) return tint.grass();
            if (resolver == BiomeColors.FOLIAGE_COLOR || resolver == BiomeColors.DRY_FOLIAGE_COLOR) return tint.foliage();
            if (resolver == BiomeColors.WATER_COLOR) return tint.water();
            return 0;
        }

        @Override
        public void tickWorld(MinecraftClient client) {
            int nextGrass = grass.get() ? grassColor.argb() | 0xFF000000 : 0;
            int nextFoliage = foliage.get() ? foliageColor.argb() | 0xFF000000 : 0;
            int nextWater = water.get() ? waterColor.argb() | 0xFF000000 : 0;
            if (nextGrass == lastGrass && nextFoliage == lastFoliage && nextWater == lastWater) return;
            lastGrass = nextGrass;
            lastFoliage = nextFoliage;
            lastWater = nextWater;
            changed = nextGrass != 0 || nextFoliage != 0 || nextWater != 0;
            biomeTint = changed ? new Tint(nextGrass, nextFoliage, nextWater) : null;
            rebuild(client);
        }

        @Override
        public void onDisable() {
            biomeTint = null;
            if (changed) rebuild(MinecraftClient.getInstance());
            changed = false;
            lastGrass = lastFoliage = lastWater = 0;
        }

        private static void rebuild(MinecraftClient client) {
            if (client.world == null) return;
            client.world.reloadColor();
            client.worldRenderer.reload();
        }

        private record Tint(int grass, int foliage, int water) { }
    }

    public static final class Skybox extends RenderModule {
        public enum Style { TINT, GRADIENT, STARS }

        private final EnumSetting<Style> style = choice("style", Style.class, Style.TINT);
        private final ColorSetting sky = color("sky_color", 0xFF6B7FC7);
        private final ColorSetting zenith = color("zenith_color", 0xFF191344);
        private final BoolSetting fog = toggle("custom_fog", false);
        private final ColorSetting fogColor = color("fog_color", 0xFFB1A8D7);
        private final DoubleSetting fogRange = number("fog_range", 1, 0.05, 3, 0.05);
        private final BoolSetting clouds = toggle("custom_clouds", false);
        private final ColorSetting cloudColor = color("cloud_color", 0xFFF0C5E1);
        private final BoolSetting stars = toggle("bright_stars", false);

        public Skybox() {
            super("skybox");
            zenith.visibleWhen(() -> style.get() != Style.TINT);
            fogColor.visibleWhen(fog::get);
            cloudColor.visibleWhen(clouds::get);
        }

        public int skyColor() { return sky.argb(); }
        public int zenithColor() { return zenith.argb(); }
        public boolean stars() { return stars.get(); }
        public Style style() { return style.get(); }
        public float fogRange() { return fogRange.get().floatValue(); }
        public int clouds(int vanilla) { return clouds.get() ? cloudColor.argb() : vanilla; }

        public Vector4f fog(Vector4f vanilla) {
            if (!fog.get()) return vanilla;
            int color = fogColor.argb();
            return new Vector4f((color >> 16 & 255) / 255F, (color >> 8 & 255) / 255F, (color & 255) / 255F, vanilla.w);
        }
    }

    public static final class Fullbright extends RenderModule {
        public enum Mode { GAMMA, LIGHT, NIGHT_VISION }
        private final EnumSetting<Mode> mode = choice("mode", Mode.class, Mode.GAMMA);
        private final DoubleSetting gamma = number("gamma", 12, 1, 32, 0.25);
        private final ColorSetting light = color("light_color", 0xFFFFFFFF);

        public Fullbright() {
            super("fullbright");
            gamma.visibleWhen(() -> mode.get() == Mode.GAMMA);
            light.visibleWhen(() -> mode.get() == Mode.LIGHT);
        }

        public Mode mode() { return mode.get(); }
        public double gamma() { return gamma.get(); }
        public int light() { return light.argb(); }
    }
}
