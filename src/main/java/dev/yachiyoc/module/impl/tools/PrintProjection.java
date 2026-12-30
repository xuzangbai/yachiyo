package dev.yachiyoc.module.impl.tools;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;

/** Both the initial search and the delayed click must agree on the target and its scope. */
public interface PrintProjection {
    boolean includes(BlockPos pos);
    BlockState state(BlockPos pos);
}
