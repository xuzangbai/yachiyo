package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.yachiyoc.module.impl.render.NoRender;
import net.minecraft.client.render.entity.equipment.EquipmentRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EquipmentRenderer.class)
abstract class VisualArmorTrimMixin {
    @ModifyExpressionValue(method = "render(Lnet/minecraft/client/render/entity/equipment/EquipmentModel$LayerType;"
            + "Lnet/minecraft/registry/RegistryKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/item/ItemStack;"
            + "Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;"
            + "ILnet/minecraft/util/Identifier;II)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/item/ItemStack;get(Lnet/minecraft/component/ComponentType;)Ljava/lang/Object;"))
    private Object yachiyoc$hideTrim(Object original) {
        return NoRender.hides(NoRender.Part.ARMOR_TRIM) ? null : original;
    }
}
