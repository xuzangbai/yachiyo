package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractMinecartEntity.class)
abstract class LocalCartTargetMixin {
    @ModifyReturnValue(method = "canHit", at = @At("RETURN"))
    private boolean yachiyoc$targetCart(boolean visible) {
        return visible && !FakeAdmin.hidesCart((AbstractMinecartEntity)(Object)this);
    }
    @ModifyExpressionValue(method = "pushAwayFrom", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isClient()Z"))
    private boolean yachiyoc$localCollision(boolean client, net.minecraft.entity.Entity other) {
        var session = FakeAdmin.local();
        return client && (session == null || !session.isSimulated((AbstractMinecartEntity)(Object)this)
                || !session.isSimulated(other));
    }
}
