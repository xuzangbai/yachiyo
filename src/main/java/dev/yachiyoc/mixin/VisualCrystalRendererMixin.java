package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.ModelEffects;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.render.entity.EndCrystalEntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(EndCrystalEntityRenderer.class)
abstract class VisualCrystalRendererMixin {
    @ModifyArgs(method = "render(Lnet/minecraft/client/render/entity/state/EndCrystalEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;Lnet/minecraft/client/render/state/CameraRenderState;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/math/MatrixStack;scale(FFF)V"))
    private void yachiyoc$crystalScale(Args args) {
        var crystal = RenderModule.active("crystal_model", ModelEffects.Crystal.class);
        if (crystal == null) return;
        for (int i = 0; i < 3; i++) args.set(i, args.<Float>get(i) * crystal.scale());
    }

    @Inject(method = "getYOffset", at = @At("HEAD"), cancellable = true)
    private static void yachiyoc$crystalBob(float age, CallbackInfoReturnable<Float> cir) {
        var crystal = RenderModule.active("crystal_model", ModelEffects.Crystal.class);
        if (crystal != null && !crystal.bounce()) cir.setReturnValue(0.35F);
    }
}
