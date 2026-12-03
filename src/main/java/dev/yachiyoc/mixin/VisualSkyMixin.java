package dev.yachiyoc.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import dev.yachiyoc.module.impl.render.NoRender;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.module.impl.render.WorldAtmosphere;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.SkyRendering;
import net.minecraft.client.render.state.SkyRenderState;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.joml.Vector3f;
import org.joml.Vector3fc;

@Mixin(SkyRendering.class)
abstract class VisualSkyMixin {
    @ModifyArg(method = "renderTopSky", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderPass;setPipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;)V"))
    private RenderPipeline yachiyoc$skyPipeline(RenderPipeline vanilla) {
        var sky = RenderModule.active("skybox", WorldAtmosphere.Skybox.class);
        return sky == null ? vanilla : dev.yachiyoc.render.v1_21_11.SkyLayers.style(sky.style(), vanilla);
    }

    @ModifyArg(method = "renderTopSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gl/DynamicUniforms;write(Lorg/joml/Matrix4fc;Lorg/joml/Vector4fc;Lorg/joml/Vector3fc;Lorg/joml/Matrix4fc;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"), index = 2)
    private Vector3fc yachiyoc$zenith(Vector3fc vanilla) {
        var sky = RenderModule.active("skybox", WorldAtmosphere.Skybox.class);
        if (sky == null || sky.style() == WorldAtmosphere.Skybox.Style.TINT) return vanilla;
        int color = sky.zenithColor();
        return new Vector3f((color >> 16 & 255) / 255F, (color >> 8 & 255) / 255F, (color & 255) / 255F);
    }

    @Inject(method = "updateRenderState", at = @At("TAIL"))
    private void yachiyoc$skyState(ClientWorld world, float delta, Camera camera, SkyRenderState state, CallbackInfo ci) {
        var sky = RenderModule.active("skybox", WorldAtmosphere.Skybox.class);
        if (sky != null) {
            state.skyColor = sky.skyColor();
            if (sky.stars()) state.starBrightness = 1;
        }
    }

    @Inject(method = {"renderSun", "renderMoon", "renderGlowingSky", "drawEndLightFlash"}, at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideCelestial(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.CELESTIAL)) ci.cancel();
    }

    @Inject(method = "renderStars", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideStars(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.STARS)) ci.cancel();
    }
}
