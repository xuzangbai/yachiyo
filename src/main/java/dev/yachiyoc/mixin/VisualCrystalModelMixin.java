package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.yachiyoc.module.impl.render.ModelEffects;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.entity.model.EndCrystalEntityModel;
import net.minecraft.client.render.entity.state.EndCrystalEntityRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EndCrystalEntityModel.class)
abstract class VisualCrystalModelMixin {
    @Shadow @Final public ModelPart base;
    @Shadow @Final public ModelPart outerGlass;
    @Shadow @Final public ModelPart innerGlass;
    @Shadow @Final public ModelPart cube;

    @ModifyExpressionValue(method = "setAngles(Lnet/minecraft/client/render/entity/state/EndCrystalEntityRenderState;)V",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/render/entity/state/EndCrystalEntityRenderState;age:F", ordinal = 0))
    private float yachiyoc$spin(float age) {
        var crystal = RenderModule.active("crystal_model", ModelEffects.Crystal.class);
        return crystal == null ? age : age * crystal.speed();
    }

    @Inject(method = "setAngles(Lnet/minecraft/client/render/entity/state/EndCrystalEntityRenderState;)V", at = @At("TAIL"))
    private void yachiyoc$crystalParts(EndCrystalEntityRenderState state, CallbackInfo ci) {
        var crystal = RenderModule.active("crystal_model", ModelEffects.Crystal.class);
        base.visible = state.baseVisible && (crystal == null || crystal.base());
        outerGlass.hidden = crystal != null && !crystal.outer();
        innerGlass.hidden = crystal != null && !crystal.inner();
        cube.hidden = crystal != null && !crystal.core();
    }
}
