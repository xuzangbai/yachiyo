package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.NoRender;
import net.minecraft.client.gui.hud.InGameOverlayRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameOverlayRenderer.class)
abstract class VisualOverlayMixin {
    @Inject(method = "renderInWallOverlay", at = @At("HEAD"), cancellable = true)
    private static void yachiyoc$hideWall(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.IN_WALL)) ci.cancel();
    }

    @Inject(method = "renderUnderwaterOverlay", at = @At("HEAD"), cancellable = true)
    private static void yachiyoc$hideWater(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.WATER_OVERLAY)) ci.cancel();
    }

    @Inject(method = "renderFireOverlay", at = @At("HEAD"), cancellable = true)
    private static void yachiyoc$hideFire(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.FIRE_OVERLAY)) ci.cancel();
    }

    @Inject(method = "renderFloatingItem", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideFloatingItem(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.TOTEM)) ci.cancel();
    }
}
