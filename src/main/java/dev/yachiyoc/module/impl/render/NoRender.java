package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

public final class NoRender extends RenderModule {
    public enum Part {
        HURT_CAMERA, FIRE_OVERLAY, WATER_OVERLAY, IN_WALL, TOTEM, HANDS, PORTAL, NAUSEA,
        SPYGLASS, PUMPKIN, VIGNETTE, SCOREBOARD, BOSS_BAR, POTIONS, ACTION_BAR, HELD_TOOLTIP,
        WORLD_BORDER, WEATHER, FOG, SKY, STARS, CELESTIAL, PARTICLES,
        ENTITY_FIRE, ENTITY_SHADOW, ENTITY_GLOW, ENTITY_LABEL, ARMOR, ARMOR_TRIM, ELYTRA, HURT_TINT,
        MAPS, DARKNESS, BLINDNESS, BLOCK_FIRE, VINES, BLOCK_PARTICLES
    }

    private static volatile int hiddenTerrain;
    private final Map<Part, BoolSetting> parts = new EnumMap<>(Part.class);
    private final RegistryListSetting entities = selection("entities", RegistryKind.ENTITY);
    private final RegistryListSetting particles = selection("hidden_particles", RegistryKind.PARTICLE);

    public NoRender() {
        super("no_render");
        for (var part : Part.values()) {
            boolean defaultValue = switch (part) {
                case HURT_CAMERA, FIRE_OVERLAY, IN_WALL, PORTAL, NAUSEA, PUMPKIN -> true;
                default -> false;
            };
            parts.put(part, toggle(part.name().toLowerCase(Locale.ROOT), defaultValue));
        }
    }

    public static boolean hides(Part part) {
        var module = active("no_render", NoRender.class);
        return module != null && module.parts.get(part).get();
    }

    public static boolean hides(Entity entity) {
        var module = active("no_render", NoRender.class);
        return module != null && module.entities.contains(Registries.ENTITY_TYPE.getId(entity.getType()).toString());
    }

    public static boolean hides(ParticleEffect effect) {
        var module = active("no_render", NoRender.class);
        return module != null && (module.parts.get(Part.PARTICLES).get()
                || module.parts.get(Part.BLOCK_PARTICLES).get() && effect.getType() == ParticleTypes.BLOCK
                || module.particles.contains(Registries.PARTICLE_TYPE.getId(effect.getType()).toString()));
    }

    public static boolean hidesStatusFog(RegistryEntry<StatusEffect> effect) {
        return effect == StatusEffects.DARKNESS && hides(Part.DARKNESS)
                || effect == StatusEffects.BLINDNESS && hides(Part.BLINDNESS);
    }

    public static BlockState renderState(BlockState state) {
        int mask = hiddenTerrain;
        if ((mask & 1) != 0 && (state.isOf(Blocks.FIRE) || state.isOf(Blocks.SOUL_FIRE))
                || (mask & 2) != 0 && (state.isOf(Blocks.VINE) || state.isOf(Blocks.WEEPING_VINES)
                || state.isOf(Blocks.WEEPING_VINES_PLANT) || state.isOf(Blocks.TWISTING_VINES)
                || state.isOf(Blocks.TWISTING_VINES_PLANT))) return Blocks.AIR.getDefaultState();
        return state;
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        setHiddenTerrain(client, (parts.get(Part.BLOCK_FIRE).get() ? 1 : 0) | (parts.get(Part.VINES).get() ? 2 : 0));
    }

    @Override
    public void onDisable() {
        setHiddenTerrain(MinecraftClient.getInstance(), 0);
    }

    private static void setHiddenTerrain(MinecraftClient client, int mask) {
        if (mask == hiddenTerrain) return;
        hiddenTerrain = mask;
        if (client != null && client.world != null && client.worldRenderer != null) client.worldRenderer.reload();
    }
}
