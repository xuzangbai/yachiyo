package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.yachiyoc.module.impl.render.HandView;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
public abstract class LivingEntityHandSwingMixin {
    @ModifyReturnValue(method = "getHandSwingDuration", at = @At("RETURN"))
    private int yachiyoc$adjustLocalHandSwingDuration(int original) {
        HandView view = HandView.activeFor((LivingEntity) (Object) this);
        return view == null ? original : view.swingDuration(original);
    }
}
