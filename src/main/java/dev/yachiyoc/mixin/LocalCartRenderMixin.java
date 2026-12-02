package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.entity.Entity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Entity.class)
abstract class LocalCartRenderMixin {
    @ModifyReturnValue(method = "shouldRender(DDD)Z", at = @At("RETURN"))
    private boolean yachiyoc$renderCart(boolean visible) {
        return visible && !((Object)this instanceof AbstractMinecartEntity cart && FakeAdmin.hidesCart(cart));
    }
}
