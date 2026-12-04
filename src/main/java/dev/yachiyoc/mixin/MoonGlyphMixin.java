package dev.yachiyoc.mixin;

import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gl.RenderPipelines;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.gui.render.state.GlyphGuiElementRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Smooth subpixel movement without replacing the selected font or its atlas. */
@Mixin(GlyphGuiElementRenderState.class)
public abstract class MoonGlyphMixin {
    @ModifyReturnValue(method = "pipeline", at = @At("RETURN"))
    private RenderPipeline yachiyoc$moonCoverage(RenderPipeline original) {
        var glyph = (GlyphGuiElementRenderState) (Object) this;
        if (glyph.pose() instanceof Text2D.SmoothPose) {
            if (original == RenderPipelines.GUI_TEXT_INTENSITY) return Text2D.SmoothPose.INTENSITY;
            if (original == RenderPipelines.GUI_TEXT) return Text2D.SmoothPose.RGBA;
        }
        return original;
    }

    @ModifyArg(method = "textureSetup", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gl/SamplerCache;get(Lcom/mojang/blaze3d/textures/FilterMode;)Lnet/minecraft/client/gl/GpuSampler;"))
    private FilterMode yachiyoc$moonFilter(FilterMode original) {
        var glyph = (GlyphGuiElementRenderState) (Object) this;
        return glyph.pose() instanceof Text2D.SmoothPose ? FilterMode.LINEAR : original;
    }
}
