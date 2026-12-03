package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.ModelEffects;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.RenderLayer;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(RenderLayer.class)
abstract class VisualGlintMixin {
    @ModifyArg(method = "draw", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gl/DynamicUniforms;write(Lorg/joml/Matrix4fc;Lorg/joml/Vector4fc;Lorg/joml/Vector3fc;Lorg/joml/Matrix4fc;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"), index = 1)
    private Vector4fc yachiyoc$glintTint(Vector4fc original) {
        if (((RenderLayer) (Object) this).getRenderPipeline() != RenderPipelines.GLINT) return original;
        var glint = RenderModule.active("glint", ModelEffects.Glint.class);
        if (glint == null) return original;
        int color = glint.tint();
        float brightness = glint.brightness() / 255F;
        return new Vector4f((color >> 16 & 255) * brightness, (color >> 8 & 255) * brightness,
                (color & 255) * brightness, (color >>> 24) / 255F);
    }
}
