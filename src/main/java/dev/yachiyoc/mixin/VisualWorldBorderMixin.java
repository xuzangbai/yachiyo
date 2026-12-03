package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.NoRender;
import net.minecraft.client.render.WorldBorderRendering;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldBorderRendering.class)
abstract class VisualWorldBorderMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideBorder(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.WORLD_BORDER)) ci.cancel();
    }
}
