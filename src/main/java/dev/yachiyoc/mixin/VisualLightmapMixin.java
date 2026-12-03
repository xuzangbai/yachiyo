package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.yachiyoc.module.impl.render.NoRender;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.module.impl.render.WorldAtmosphere;
import net.minecraft.client.render.LightmapTextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.joml.Vector3fc;

@Mixin(LightmapTextureManager.class)
abstract class VisualLightmapMixin {
    @Inject(method = "getDarkness", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideLightmapDarkness(CallbackInfoReturnable<Float> cir) {
        if (NoRender.hides(NoRender.Part.DARKNESS)) cir.setReturnValue(0F);
    }

    @ModifyExpressionValue(method = "update", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/option/SimpleOption;getValue()Ljava/lang/Object;"),
            slice = @Slice(from = @At(value = "INVOKE", target =
                    "Lnet/minecraft/client/option/GameOptions;getGamma()Lnet/minecraft/client/option/SimpleOption;")))
    private Object yachiyoc$gamma(Object vanilla) {
        var fullbright = RenderModule.active("fullbright", WorldAtmosphere.Fullbright.class);
        return fullbright != null && fullbright.mode() == WorldAtmosphere.Fullbright.Mode.GAMMA
                ? fullbright.gamma() : vanilla;
    }

    @ModifyArg(method = "update", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/buffers/Std140Builder;putFloat(F)Lcom/mojang/blaze3d/buffers/Std140Builder;", ordinal = 0))
    private float yachiyoc$ambientLight(float vanilla) {
        var fullbright = RenderModule.active("fullbright", WorldAtmosphere.Fullbright.class);
        return fullbright != null && fullbright.mode() == WorldAtmosphere.Fullbright.Mode.LIGHT ? 1 : vanilla;
    }

    @ModifyArg(method = "update", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/buffers/Std140Builder;putFloat(F)Lcom/mojang/blaze3d/buffers/Std140Builder;", ordinal = 1))
    private float yachiyoc$skipSkyLight(float vanilla) {
        var fullbright = RenderModule.active("fullbright", WorldAtmosphere.Fullbright.class);
        return fullbright != null && fullbright.mode() == WorldAtmosphere.Fullbright.Mode.LIGHT ? 0 : vanilla;
    }

    @ModifyArg(method = "update", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/buffers/Std140Builder;putFloat(F)Lcom/mojang/blaze3d/buffers/Std140Builder;", ordinal = 3))
    private float yachiyoc$nightVision(float vanilla) {
        var fullbright = RenderModule.active("fullbright", WorldAtmosphere.Fullbright.class);
        return fullbright != null && fullbright.mode() == WorldAtmosphere.Fullbright.Mode.NIGHT_VISION ? 1 : vanilla;
    }

    @ModifyArg(method = "update", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/buffers/Std140Builder;putVec3(Lorg/joml/Vector3fc;)Lcom/mojang/blaze3d/buffers/Std140Builder;", ordinal = 1))
    private Vector3fc yachiyoc$ambientColor(Vector3fc vanilla) {
        var fullbright = RenderModule.active("fullbright", WorldAtmosphere.Fullbright.class);
        return fullbright != null && fullbright.mode() == WorldAtmosphere.Fullbright.Mode.LIGHT
                ? net.minecraft.util.math.ColorHelper.toRgbVector(fullbright.light()) : vanilla;
    }
}
