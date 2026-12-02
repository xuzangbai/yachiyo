package dev.yachiyoc.module.impl.tools;

import net.minecraft.block.*;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.util.math.BlockPos;

public final class LocalPairs {
    private static final int FLAGS = Block.NOTIFY_LISTENERS | Block.FORCE_STATE;

    public static boolean paired(BlockState state) {
        return state.getBlock() instanceof BedBlock || state.getBlock() instanceof DoorBlock;
    }
    private static BlockPos partner(BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof BedBlock) return pos.offset(BedBlock.getOppositePartDirection(state));
        return state.get(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? pos.up() : pos.down();
    }
    private static BlockState otherHalf(BlockState state) {
        return state.getBlock() instanceof BedBlock ? state.cycle(BedBlock.PART) : state.cycle(DoorBlock.HALF);
    }
    private static boolean matches(BlockState state, BlockState other) {
        if (!other.isOf(state.getBlock())) return false;
        if (state.getBlock() instanceof DoorBlock) return state.get(DoorBlock.HALF) != other.get(DoorBlock.HALF);
        return state.get(BedBlock.PART) != other.get(BedBlock.PART) && state.get(BedBlock.FACING) == other.get(BedBlock.FACING);
    }

    public static boolean place(FakeAdmin.Session s, ItemPlacementContext context, BlockState state) {
        BlockPos first = context.getBlockPos();
        BlockPos second = partner(first,state);
        if (!s.loaded(first) || !s.loaded(second) || !s.world.getWorldBorder().contains(second)) return false;
        var before = s.changes.read(first);
        if (!s.world.setBlockState(first,state,FLAGS)) return false;
        if (!s.world.setBlockState(second,otherHalf(state),FLAGS)) {
            s.changes.paste(first,before);
            return false;
        }
        return true;
    }

    public static void changed(FakeAdmin.Session s, BlockPos pos, BlockState before, BlockState after) {
        if (before == null || !paired(before)) return;
        BlockPos second = partner(pos,before);
        if (!s.loaded(second)) return;
        BlockState other = s.world.getBlockState(second);
        if (!matches(before,other)) return;
        if (!after.isOf(before.getBlock()) || !partner(pos,after).equals(second)) {
            s.world.setBlockState(second,other.getFluidState().getBlockState(),FLAGS);
        } else if (after != before && otherHalf(after) != other) {
            s.world.setBlockState(second,otherHalf(after),FLAGS);
        }
    }
    private LocalPairs() {}
}
