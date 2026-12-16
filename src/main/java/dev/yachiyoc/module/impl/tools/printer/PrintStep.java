package dev.yachiyoc.module.impl.tools.printer;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FluidFillable;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.state.property.Properties;

/** One server-confirmed transition. Some schematic cells need more than one material. */
record PrintStep(BlockState wanted, Kind kind, Item item) {
    enum Kind { PLACE, ADJUST, BUCKET }

    static PrintStep choose(BlockState goal, BlockState actual, boolean adjust, boolean liquids) {
        if (goal == actual) return null;
        if (goal.isLiquid()) {
            if (!liquids || !goal.getFluidState().isStill() || !actual.isAir()
                    && (!actual.isOf(goal.getBlock()) || actual.getFluidState().isStill())) return null;
            if (goal.isOf(Blocks.WATER)) return new PrintStep(goal, Kind.BUCKET, Items.WATER_BUCKET);
            if (goal.isOf(Blocks.LAVA)) return new PrintStep(goal, Kind.BUCKET, Items.LAVA_BUCKET);
            return null;
        }
        if (liquids && goal.getOrEmpty(Properties.WATERLOGGED).orElse(false) && actual.getFluidState().isEmpty()
                && goal.getBlock() instanceof FluidFillable) {
            BlockState dry = goal.with(Properties.WATERLOGGED, false);
            if (PrintStates.matches(dry, actual)) return new PrintStep(goal, Kind.BUCKET, Items.WATER_BUCKET);
            // Build the dry block first. Pouring a free source into an empty cell can flood the build.
            goal = dry;
        }
        BlockState next = PrintStates.next(goal, actual);
        if (next != goal && !adjust) return null;
        if (PrintStates.canBuildOn(next, actual)) return new PrintStep(next, Kind.PLACE, next.getBlock().asItem());
        if (adjust && PrintStates.canAdjust(next, actual))
            return new PrintStep(next, Kind.ADJUST, PrintStates.interactionItem(next, actual));
        return null;
    }

    boolean confirmed(BlockState before, BlockState after) {
        return switch (kind) {
            case PLACE -> PrintStates.progress(wanted, before, after);
            case ADJUST -> PrintStates.adjusted(wanted, before, after);
            case BUCKET -> PrintStates.matches(wanted, after) && after.getFluidState().isStill()
                    && after.getFluidState().getFluid() == wanted.getFluidState().getFluid();
        };
    }
}
