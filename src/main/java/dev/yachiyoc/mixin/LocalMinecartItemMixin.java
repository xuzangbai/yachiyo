package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.MinecartItem;
import net.minecraft.util.ActionResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecartItem.class)
abstract class LocalMinecartItemMixin {
    @ModifyExpressionValue(method = "useOnBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/vehicle/AbstractMinecartEntity;create(Lnet/minecraft/world/World;DDDLnet/minecraft/entity/EntityType;Lnet/minecraft/entity/SpawnReason;Lnet/minecraft/item/ItemStack;Lnet/minecraft/entity/player/PlayerEntity;)Lnet/minecraft/entity/vehicle/AbstractMinecartEntity;"))
    private AbstractMinecartEntity yachiyoc$rememberCart(AbstractMinecartEntity cart,
            @Share("placedCart") LocalRef<AbstractMinecartEntity> placed) {
        placed.set(cart);
        return cart;
    }
    // Vanilla has already created the correct variant and validated the track and placement.
    @Inject(method = "useOnBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/item/ItemStack;decrement(I)V"))
    private void yachiyoc$placeCart(ItemUsageContext context, CallbackInfoReturnable<ActionResult> result,
                                    @Share("placedCart") LocalRef<AbstractMinecartEntity> placed) {
        var session = FakeAdmin.local();
        if (session != null && context.getPlayer() == session.actor) session.addMinecart(placed.get());
    }
}
