package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.yachiyoc.module.impl.render.CameraOptions;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.rotation.ClientSilentRotation;
import net.minecraft.client.render.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Camera.class)
abstract class VisualCameraMixin {
    @WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/Camera;clipToSpace(F)F"))
    private float yachiyoc$viewClip(Camera camera, float distance, Operation<Float> original) {
        var module = RenderModule.active("view_clip", CameraOptions.ViewClip.class);
        if (module == null) return original.call(camera, distance);
        return module.clip() ? module.distance() : original.call(camera, module.distance());
    }

    @WrapOperation(method = "update", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/render/Camera;setRotation(FF)V", ordinal = 0))
    private void yachiyoc$vehicleFreeLook(Camera camera, float yaw, float pitch, Operation<Void> original) {
        yachiyoc$rotate(camera, yaw, pitch, original);
    }

    @WrapOperation(method = "update", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/render/Camera;setRotation(FF)V", ordinal = 1))
    private void yachiyoc$freeLook(Camera camera, float yaw, float pitch, Operation<Void> original) {
        yachiyoc$rotate(camera, yaw, pitch, original);
    }

    private void yachiyoc$rotate(Camera camera, float yaw, float pitch, Operation<Void> original) {
        var module = RenderModule.active("free_look", CameraOptions.FreeLook.class);
        if (module != null && module.tracking()) original.call(camera, module.yaw(), module.pitch());
        else {
            var entity = camera.getFocusedEntity();
            original.call(camera, ClientSilentRotation.viewYaw(entity, yaw), ClientSilentRotation.viewPitch(entity, pitch));
        }
    }
}
