package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.yachiyoc.module.impl.render.ModelEffects;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.render.v1_21_11.ModelLayers;
import net.minecraft.client.model.Model;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.command.ModelCommandRenderer;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.client.texture.Sprite;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntityRenderer.class)
abstract class VisualLivingModelMixin {
    @WrapOperation(method = "render(Lnet/minecraft/client/render/entity/state/LivingEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;Lnet/minecraft/client/render/state/CameraRenderState;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/RenderLayer;IIILnet/minecraft/client/texture/Sprite;ILnet/minecraft/client/render/command/ModelCommandRenderer$CrumblingOverlayCommand;)V"))
    private void yachiyoc$chams(OrderedRenderCommandQueue queue, Model<?> model, Object state, MatrixStack matrices,
                                RenderLayer layer, int light, int overlay, int tint, Sprite sprite, int outline,
                                ModelCommandRenderer.CrumblingOverlayCommand crumbling, Operation<Void> original) {
        var chams = RenderModule.active("chams", ModelEffects.Chams.class);
        if (chams == null || !(state instanceof LivingEntityRenderState living) || !chams.matches(living)) {
            original.call(queue, model, state, matrices, layer, light, overlay, tint, sprite, outline, crumbling);
            return;
        }
        if (chams.original()) original.call(queue, model, state, matrices, layer, light, overlay, tint, sprite, outline, crumbling);
        original.call(queue, model, state, matrices, ModelLayers.chams(chams.throughWalls()),
                light, overlay, chams.tint(), null, outline, null);
    }
}
