package dev.yachiyoc.mixin;

import net.minecraft.block.AbstractPressurePlateBlock;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractPressurePlateBlock.class)
public interface LocalPlateAccess {
    @Invoker("getRedstoneOutput") int yachiyoc$signal(BlockState state);
    @Invoker("getTickRate") int yachiyoc$interval();
    @Invoker("updatePlateState") void yachiyoc$update(Entity cause, World world, BlockPos pos, BlockState state, int previous);
}
