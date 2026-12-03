package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.NoRender;
import dev.yachiyoc.module.impl.render.ParticleEffects;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.platform.EffectParticles;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.particle.TintedParticleEffect;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 抓药水粒子（服务端不发给别人效果包、元数据也被清时的最后一条路）。 */
@Mixin(ParticleManager.class)
public abstract class ParticleManagerMixin {
    @Inject(method = "addParticle(Lnet/minecraft/particle/ParticleEffect;DDDDDD)"
            + "Lnet/minecraft/client/particle/Particle;", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$captureEffectParticle(ParticleEffect effect,
                                                double x, double y, double z,
                                                double velocityX, double velocityY, double velocityZ,
                                                CallbackInfoReturnable<?> cir) {
        if (effect instanceof TintedParticleEffect tinted && tinted.getType() == ParticleTypes.ENTITY_EFFECT) {
            int red = Math.round(tinted.getRed() * 255.0F);
            int green = Math.round(tinted.getGreen() * 255.0F);
            int blue = Math.round(tinted.getBlue() * 255.0F);
            EffectParticles.record(x, y, z, (red << 16) | (green << 8) | blue);
        }
        var module = RenderModule.active("particles", ParticleEffects.class);
        if (NoRender.hides(effect) || module != null && module.remove() && module.affects(effect)) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "addParticle(Lnet/minecraft/particle/ParticleEffect;DDDDDD)"
            + "Lnet/minecraft/client/particle/Particle;", at = @At("RETURN"))
    private void yachiyoc$styleParticle(ParticleEffect effect, double x, double y, double z,
                                       double vx, double vy, double vz, CallbackInfoReturnable<Particle> cir) {
        var module = RenderModule.active("particles", ParticleEffects.class);
        var particle = cir.getReturnValue();
        if (particle != null && module != null && module.affects(effect)) module.apply(particle);
    }
}
