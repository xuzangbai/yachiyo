package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.structure.ContainerTrace;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkRegion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkRegion.class)
abstract class StructureContainerMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void yachiyoc$block(BlockPos pos, BlockState state, int flags, int depth, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) ContainerTrace.block(pos, state);
    }

    @Inject(method = "spawnEntity", at = @At("RETURN"))
    private void yachiyoc$entity(Entity entity, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) ContainerTrace.entity(entity);
    }
}
