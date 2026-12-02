package dev.yachiyoc.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.fluid.FlowableFluid;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import net.minecraft.world.WorldView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(FlowableFluid.class)
public interface LocalFlowAccess {
    @Invoker("getLevelDecreasePerBlock") int yachiyoc$loss(WorldView world);
    @Invoker("receivesFlow")
    static boolean yachiyoc$open(Direction fromTo, BlockView world, BlockPos from, BlockState source,
                                  BlockPos to, BlockState target) { throw new AssertionError(); }
}
