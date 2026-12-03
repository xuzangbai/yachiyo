package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.yachiyoc.module.impl.render.NoRender;
import dev.yachiyoc.module.impl.render.EntityOverlay;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.module.impl.render.WorldAtmosphere;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldRenderer.class)
abstract class VisualWorldRendererMixin {
    @WrapOperation(method = "hasBlindnessOrDarkness", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/LivingEntity;hasStatusEffect(Lnet/minecraft/registry/entry/RegistryEntry;)Z"))
    private boolean yachiyoc$hideSkyStatusEffects(LivingEntity entity, RegistryEntry<StatusEffect> effect,
                                                  Operation<Boolean> original) {
        return !NoRender.hidesStatusFog(effect) && original.call(entity, effect);
    }

    @ModifyArg(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gl/ShaderLoader;loadPostEffect(Lnet/minecraft/util/Identifier;Ljava/util/Set;)Lnet/minecraft/client/gl/PostEffectProcessor;"), index = 0)
    private Identifier yachiyoc$outlineEffect(Identifier vanilla) {
        return EntityOverlay.outlineEffect(vanilla);
    }

    @Inject(method = "renderSky", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideSky(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.SKY)) ci.cancel();
    }

    @Inject(method = "renderWeather", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideWeather(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.WEATHER)) ci.cancel();
    }

    @ModifyVariable(method = "renderClouds", at = @At("HEAD"), argsOnly = true)
    private int yachiyoc$cloudTint(int vanilla) {
        var sky = RenderModule.active("skybox", WorldAtmosphere.Skybox.class);
        return sky == null ? vanilla : sky.clouds(vanilla);
    }
}
