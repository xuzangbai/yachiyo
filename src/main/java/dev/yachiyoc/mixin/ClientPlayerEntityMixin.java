package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import dev.yachiyoc.rotation.RotationManager;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the client camera still while the outgoing movement packet carries
 * the silent rotation, then restores the camera. */
@Mixin(ClientPlayerEntity.class)
public abstract class ClientPlayerEntityMixin {
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$keepSourcePosition(net.minecraft.entity.MovementType cause, net.minecraft.util.math.Vec3d motion,
                                            CallbackInfo ci) {
        if (dev.yachiyoc.module.impl.tools.FakeAdmin.freezeBody((ClientPlayerEntity)(Object)this)) ci.cancel();
    }
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$stationaryBody(CallbackInfo ci) {
        if (dev.yachiyoc.module.impl.tools.FakeAdmin.isBody((ClientPlayerEntity)(Object)this)) ci.cancel();
    }
    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void yachiyoc$beforeMovementPacket(CallbackInfo ci) {
        var player = (ClientPlayerEntity) (Object) this;
        SchematicPrinter.beforeMovement(player);
        RotationManager.beforeMovementPacket(player);
    }

    @Inject(method = "sendMovementPackets", at = @At("RETURN"))
    private void yachiyoc$afterMovementPacket(CallbackInfo ci) {
        RotationManager.afterMovementPacket((ClientPlayerEntity) (Object) this);
    }
}
