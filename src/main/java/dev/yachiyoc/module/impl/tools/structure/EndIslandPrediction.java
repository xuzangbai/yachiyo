package dev.yachiyoc.module.impl.tools.structure;

import net.minecraft.world.gen.noise.NoiseRouter;

/** Marks only the seeded End island functions belonging to this prediction world. */
public interface EndIslandPrediction {
    void yachiyoc$fixEndRings();

    static void enable(NoiseRouter router) {
        // Biome selection and terrain height can use different island functions.
        router.apply(function -> {
            if (function instanceof EndIslandPrediction islands) islands.yachiyoc$fixEndRings();
            return function;
        });
    }
}
