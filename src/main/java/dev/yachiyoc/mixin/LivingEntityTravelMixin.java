package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.yachiyoc.module.impl.movement.ElytraControl;
import dev.yachiyoc.rotation.RotationManager;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class LivingEntityTravelMixin {
    @Inject(method = "travel", at = @At("HEAD"))
    private void yachiyoc$beforeTravel(Vec3d input, CallbackInfo ci) {
        if ((Object) this instanceof ClientPlayerEntity player) RotationManager.beforeTravel(player);
    }

    @Inject(method = "travelGliding", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hover(Vec3d input, CallbackInfo ci) {
        if ((Object) this instanceof ClientPlayerEntity player && ElytraControl.hovering(player)) ci.cancel();
    }

    @ModifyReturnValue(method = "calcGlidingVelocity", at = @At("RETURN"))
    private Vec3d yachiyoc$directFlight(Vec3d vanilla) {
        return (Object) this instanceof ClientPlayerEntity player ? ElytraControl.glideVelocity(player, vanilla) : vanilla;
    }
}
