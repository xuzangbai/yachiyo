package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.yachiyoc.module.impl.render.CameraOptions;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.rotation.ClientSilentRotation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mouse.class)
abstract class VisualMouseMixin {
    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$zoomScroll(long window, double x, double y, CallbackInfo ci) {
        var client = MinecraftClient.getInstance();
        var zoom = RenderModule.active("zoom", CameraOptions.Zoom.class);
        if (zoom != null && client.player != null && client.currentScreen == null
                && window == client.getWindow().getHandle() && zoom.scroll(y)) ci.cancel();
    }

    @ModifyExpressionValue(method = "updateMouse", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/option/GameOptions;smoothCameraEnabled:Z"))
    private boolean yachiyoc$smoothZoom(boolean vanilla) {
        var zoom = RenderModule.active("zoom", CameraOptions.Zoom.class);
        return vanilla || zoom != null && zoom.cinematic();
    }

    @WrapOperation(method = "updateMouse", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;changeLookDirection(DD)V"))
    private void yachiyoc$rotateCamera(ClientPlayerEntity player, double x, double y, Operation<Void> original) {
        var module = RenderModule.active("free_look", CameraOptions.FreeLook.class);
        if (module != null && module.move(MinecraftClient.getInstance(), x, y)) return;
        if (!ClientSilentRotation.mouse(player, x, y)) original.call(player, x, y);
    }
}
