package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.NoRender;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.module.impl.render.WorldAtmosphere;
import net.minecraft.client.render.fog.FogRenderer;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(FogRenderer.class)
abstract class VisualFogMixin {
    @Shadow public abstract com.mojang.blaze3d.buffers.GpuBufferSlice getFogBuffer(FogRenderer.FogType type);

    @Inject(method = "getFogBuffer", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideFog(FogRenderer.FogType type,
                                  CallbackInfoReturnable<com.mojang.blaze3d.buffers.GpuBufferSlice> cir) {
        if (type == FogRenderer.FogType.WORLD && NoRender.hides(NoRender.Part.FOG)) {
            cir.setReturnValue(getFogBuffer(FogRenderer.FogType.NONE));
        }
    }

    @Inject(method = "getFogColor", at = @At("RETURN"), cancellable = true)
    private void yachiyoc$fogColor(CallbackInfoReturnable<Vector4f> cir) {
        var sky = RenderModule.active("skybox", WorldAtmosphere.Skybox.class);
        if (sky != null) cir.setReturnValue(sky.fog(cir.getReturnValue()));
    }

    @ModifyArgs(method = "applyFog(Lnet/minecraft/client/render/Camera;ILnet/minecraft/client/render/RenderTickCounter;FLnet/minecraft/client/world/ClientWorld;)Lorg/joml/Vector4f;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/fog/FogRenderer;applyFog(Ljava/nio/ByteBuffer;ILorg/joml/Vector4f;FFFFFF)V"))
    private void yachiyoc$fogDistance(Args args) {
        var sky = RenderModule.active("skybox", WorldAtmosphere.Skybox.class);
        if (sky == null || sky.fogRange() == 1) return;
        float multiplier = sky.fogRange();
        for (int i = 3; i < 9; i++) {
            float original = args.get(i);
            args.set(i, Math.clamp(original * multiplier, -Float.MAX_VALUE, Float.MAX_VALUE));
        }
    }
}
