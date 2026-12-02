package dev.yachiyoc.mixin;

import net.minecraft.block.*;
import net.minecraft.util.math.*;
import net.minecraft.world.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RedstoneTorchBlock.class)
public interface LocalTorchAccess {
    @Invoker("shouldUnpower") boolean yachiyoc$shouldUnpower(World world, BlockPos pos, BlockState state);
}
