package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.yachiyoc.module.impl.movement.ElytraControl;
import dev.yachiyoc.module.impl.tools.mapart.MapArt;
import dev.yachiyoc.rotation.BaritoneMovement;
import dev.yachiyoc.rotation.ClientSilentRotation;
import dev.yachiyoc.rotation.RotationManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerEntity.class)
public abstract class ClientPlayerEntityMixin {
    @Shadow private int ticksSinceLastPositionPacketSent;
    @Unique private Boolean yachiyoc$previousForward;

    // Pathing replaces KeyboardInput. Sample its completed input before vanilla checks sprint or jump.
    @Inject(method = "tickMovement", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/input/Input;tick()V", shift = At.Shift.AFTER))
    private void yachiyoc$pathInput(CallbackInfo ci) {
        var player = (ClientPlayerEntity) (Object) this;
        if (!(player.input instanceof KeyboardInput)) BaritoneMovement.afterInput(player);
    }

    // Double-tap detection reads the previous tick before KeyboardInput.tick(). Switching
    // W to strafe and back while W is held must not register as a second key press.
    @ModifyExpressionValue(method = "tickMovement", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/input/Input;hasForwardMovement()Z"))
    private boolean yachiyoc$previousForwardKey(boolean vanilla) {
        var player = (ClientPlayerEntity) (Object) this;
        boolean previous = yachiyoc$previousForward == null ? vanilla : yachiyoc$previousForward;
        yachiyoc$previousForward = null;
        // Include the short movement taps when braking or alternating between placements.
        if (player.input instanceof KeyboardInput keys && MapArt.walkingInput(keys)) return true;
        if (ClientSilentRotation.controls(player) && player.input instanceof KeyboardInput && !player.hasVehicle()) {
            var options = MinecraftClient.getInstance().options;
            yachiyoc$previousForward = options.forwardKey.isPressed() && !options.backKey.isPressed();
            if (!yachiyoc$previousForward) return true; // Remapping a side/back key to W isn't a tap.
        }
        return previous;
    }

    // Vanilla smooths first-person arm movement separately from the camera.
    @ModifyExpressionValue(method = "tickMovementInput", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;getYaw()F"))
    private float yachiyoc$armYaw(float yaw) {
        return ClientSilentRotation.viewYaw((ClientPlayerEntity) (Object) this, yaw);
    }

    @ModifyExpressionValue(method = "tickMovementInput", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;getPitch()F"))
    private float yachiyoc$armPitch(float pitch) {
        return ClientSilentRotation.viewPitch((ClientPlayerEntity) (Object) this, pitch);
    }

    @WrapMethod(method = "getCrosshairTarget(FLnet/minecraft/entity/Entity;)Lnet/minecraft/util/hit/HitResult;")
    private HitResult yachiyoc$pickFromCamera(float delta, Entity camera, Operation<HitResult> original) {
        if (!ClientSilentRotation.controls(camera)) return original.call(delta, camera);
        float yaw = camera.getYaw();
        float pitch = camera.getPitch();
        try {
            camera.setYaw(ClientSilentRotation.viewYaw(camera, yaw));
            camera.setPitch(ClientSilentRotation.viewPitch(camera, pitch));
            return original.call(delta, camera);
        } finally {
            camera.setYaw(yaw);
            camera.setPitch(pitch);
        }
    }

    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$keepSourcePosition(net.minecraft.entity.MovementType cause, net.minecraft.util.math.Vec3d motion,
                                            CallbackInfo ci) {
        if (dev.yachiyoc.module.impl.tools.FakeAdmin.freezeBody((ClientPlayerEntity)(Object)this)) ci.cancel();
    }
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$stationaryBody(CallbackInfo ci) {
        if (dev.yachiyoc.module.impl.tools.FakeAdmin.isBody((ClientPlayerEntity)(Object)this)) ci.cancel();
    }
    // Riding skips sendMovementPackets and synchronizes the rider's look in tick itself.
    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;hasVehicle()Z"))
    private boolean yachiyoc$beforeRidingLook(boolean mounted) {
        if (mounted) RotationManager.beforeMovementPacket((ClientPlayerEntity) (Object) this);
        return mounted;
    }

    @Inject(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;getRootVehicle()Lnet/minecraft/entity/Entity;"))
    private void yachiyoc$afterRidingLook(CallbackInfo ci) {
        RotationManager.afterMovementPacket((ClientPlayerEntity) (Object) this);
    }

    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void yachiyoc$beforeMovementPacket(CallbackInfo ci) {
        var player = (ClientPlayerEntity) (Object) this;
        // A paused glide has no new physics step. Still sync real movement, turns and sprint changes.
        if (ElytraControl.hovering(player)) ticksSinceLastPositionPacketSent = 0;
        RotationManager.beforeMovementPacket(player);
    }

    @Inject(method = "sendMovementPackets", at = @At("RETURN"))
    private void yachiyoc$afterMovementPacket(CallbackInfo ci) {
        RotationManager.afterMovementPacket((ClientPlayerEntity) (Object) this);
    }
}
