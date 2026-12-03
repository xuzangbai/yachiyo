package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.WorldAtmosphere;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.ColorResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientWorld.class)
abstract class VisualBiomeTintMixin {
    @Inject(method = "getColor", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$biomeTint(BlockPos pos, ColorResolver resolver, CallbackInfoReturnable<Integer> cir) {
        int tint = WorldAtmosphere.Ambience.tint(resolver);
        if (tint != 0) cir.setReturnValue(tint & 0xFFFFFF);
    }
}
