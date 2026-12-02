package dev.yachiyoc.mixin;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.PoweredRailBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(PoweredRailBlock.class)
public interface LocalRailAccess {
    @Invoker("updateBlockState") void yachiyoc$update(BlockState state, World world, BlockPos pos, Block source);
}
