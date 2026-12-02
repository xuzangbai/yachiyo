package dev.yachiyoc.mixin;

import net.minecraft.block.*;
import net.minecraft.util.math.*;
import net.minecraft.world.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractRedstoneGateBlock.class)
public interface LocalGateAccess {
    @Invoker("hasPower") boolean yachiyoc$input(World world, BlockPos pos, BlockState state);
    @Invoker("getUpdateDelayInternal") int yachiyoc$delay(BlockState state);
}
