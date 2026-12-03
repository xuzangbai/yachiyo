package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.module.impl.render.WorldAtmosphere;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(World.class)
abstract class VisualWorldMixin {
    @Inject(method = "getTimeOfDay", at = @At("RETURN"), cancellable = true)
    private void yachiyoc$clientTime(CallbackInfoReturnable<Long> cir) {
        var ambience = yachiyoc$ambience();
        if (ambience != null) cir.setReturnValue(ambience.time(cir.getReturnValueJ()));
    }

    @Inject(method = "getRainGradient", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$rain(float delta, CallbackInfoReturnable<Float> cir) {
        var ambience = yachiyoc$ambience();
        if (ambience == null) return;
        switch (ambience.weather()) {
            case CLEAR -> cir.setReturnValue(0F);
            case RAIN, THUNDER -> cir.setReturnValue(1F);
            case VANILLA -> { }
        }
    }

    @Inject(method = "getThunderGradient", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$thunder(float delta, CallbackInfoReturnable<Float> cir) {
        var ambience = yachiyoc$ambience();
        if (ambience == null) return;
        switch (ambience.weather()) {
            case CLEAR, RAIN -> cir.setReturnValue(0F);
            case THUNDER -> cir.setReturnValue(1F);
            case VANILLA -> { }
        }
    }

    private WorldAtmosphere.Ambience yachiyoc$ambience() {
        return (Object) this instanceof ClientWorld ? RenderModule.active("ambience", WorldAtmosphere.Ambience.class) : null;
    }
}
