package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.yachiyoc.module.impl.tools.structure.ContainerTrace;
import net.minecraft.structure.StructureStart;
import net.minecraft.util.math.*;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.gen.StructureAccessor;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(StructureStart.class)
abstract class StructurePlacementMixin {
    @WrapMethod(method = "place")
    private void yachiyoc$trace(StructureWorldAccess world, StructureAccessor accessor, ChunkGenerator generator,
                                Random random, BlockBox box, ChunkPos chunk, Operation<Void> place) {
        boolean tracing = ContainerTrace.begin(world, (StructureStart)(Object)this);
        try { place.call(world, accessor, generator, random, box, chunk); }
        finally { if (tracing) ContainerTrace.end(); }
    }
}
