package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.client.particle.Particle;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.registry.Registries;

public final class ParticleEffects extends RenderModule {
    private final RegistryListSetting types = selection("types", RegistryKind.PARTICLE, "minecraft:totem_of_undying",
            "minecraft:damage_indicator", "minecraft:portal", "minecraft:firework");
    private final BoolSetting remove = toggle("remove", false);
    private final BoolSetting tint = toggle("tint", true);
    private final ColorSetting color = color("color", 0xFF79D4FF);
    private final DoubleSetting size = number("size", 1, 0.1, 4, 0.05);

    public ParticleEffects() {
        super("particles");
    }

    public boolean affects(ParticleEffect effect) {
        return types.contains(Registries.PARTICLE_TYPE.getId(effect.getType()).toString());
    }

    public boolean remove() {
        return remove.get();
    }

    public void apply(Particle particle) {
        if (size.get() != 1) particle.scale(size.get().floatValue());
        if (tint.get() && particle instanceof net.minecraft.client.particle.BillboardParticle billboard) {
            int argb = color.argb();
            billboard.setColor((argb >> 16 & 255) / 255F, (argb >> 8 & 255) / 255F, (argb & 255) / 255F);
        }
    }
}
