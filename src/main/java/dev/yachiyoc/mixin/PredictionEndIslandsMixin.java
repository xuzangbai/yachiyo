package dev.yachiyoc.mixin;

import com.google.common.collect.MapMaker;
import com.llamalad7.mixinextras.sugar.Local;
import dev.yachiyoc.module.impl.tools.structure.EndIslandPrediction;
import net.minecraft.util.math.noise.SimplexNoiseSampler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.Collections;
import java.util.Set;

@Mixin(targets = "net.minecraft.world.gen.densityfunction.DensityFunctionTypes$EndIslands")
abstract class PredictionEndIslandsMixin implements EndIslandPrediction {
    @Shadow @Final private SimplexNoiseSampler sampler;

    // The static sampler runs on both the search thread and chunk workers. Weak identity
    // keys isolate worlds even for identical seeds and let closed predictions be collected.
    @Unique private static final Set<SimplexNoiseSampler> yachiyoc$fixedSamplers =
            Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());

    @Override public void yachiyoc$fixEndRings() {
        yachiyoc$fixedSamplers.add(sampler);
    }

    @ModifyArg(method = "sample(Lnet/minecraft/util/math/noise/SimplexNoiseSampler;II)F",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/math/MathHelper;sqrt(F)F", ordinal = 0))
    private static float yachiyoc$endDistanceSquared(float vanilla,
            @Local(argsOnly = true) SimplexNoiseSampler noise,
            @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z) {
        // MC-159283: x and z are already in 8-block units. Widen before either multiply.
        return yachiyoc$fixedSamplers.contains(noise) ? (float)((long)x * x + (long)z * z) : vanilla;
    }
}
