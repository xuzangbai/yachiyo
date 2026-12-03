package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.NoRender;
import net.minecraft.client.render.fog.StatusEffectFogModifier;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.registry.entry.RegistryEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(StatusEffectFogModifier.class)
abstract class VisualStatusFogMixin {
    @Shadow public abstract RegistryEntry<StatusEffect> getStatusEffect();

    @Inject(method = "shouldApply", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideStatusFog(CallbackInfoReturnable<Boolean> cir) {
        if (NoRender.hidesStatusFog(getStatusEffect())) cir.setReturnValue(false);
    }
}
