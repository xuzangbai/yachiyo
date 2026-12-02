package dev.yachiyoc.mixin;

import net.minecraft.block.*;
import net.minecraft.util.math.*;
import net.minecraft.world.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ComparatorBlock.class)
public interface LocalComparatorAccess {
    @Invoker("update") void yachiyoc$update(World world, BlockPos pos, BlockState state);
    @Invoker("calculateOutputSignal") int yachiyoc$output(World world, BlockPos pos, BlockState state);
}
