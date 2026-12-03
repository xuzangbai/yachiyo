package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.NoRender;
import net.minecraft.client.render.MapRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MapRenderer.class)
abstract class VisualMapMixin {
    @Inject(method = "draw", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideMaps(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.MAPS)) ci.cancel();
    }
}
