package dev.yachiyoc.mixin;

import net.minecraft.block.*;
import net.minecraft.util.math.*;
import net.minecraft.world.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(PistonBlock.class)
public interface LocalPistonAccess {
    @Invoker("shouldExtend") boolean yachiyoc$shouldExtend(RedstoneView world, BlockPos pos, Direction facing);
}
