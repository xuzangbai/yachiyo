package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.client.render.entity.ItemEntityRenderer;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemEntityRenderer.class)
abstract class LocalGroundItemRenderMixin {
    @ModifyExpressionValue(method = "updateRenderState(Lnet/minecraft/entity/ItemEntity;Lnet/minecraft/client/render/entity/state/ItemEntityRenderState;F)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/ItemEntity;getStack()Lnet/minecraft/item/ItemStack;"))
    private ItemStack yachiyoc$remaining(ItemStack stack, ItemEntity entity) {
        var s = FakeAdmin.local();
        return s != null && s.world == entity.getEntityWorld() ? s.visibleDrop(entity,stack) : stack;
    }
}
