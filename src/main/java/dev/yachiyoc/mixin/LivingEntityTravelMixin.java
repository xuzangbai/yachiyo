package dev.yachiyoc.mixin;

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
}
