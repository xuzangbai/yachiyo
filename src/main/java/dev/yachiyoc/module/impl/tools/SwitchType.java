package dev.yachiyoc.module.impl.tools;

import net.minecraft.block.*;
import net.minecraft.block.enums.ComparatorMode;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.WireConnection;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;

/** Only blocks with a known right-click action. POWERED alone does not imply a switch. */
enum SwitchType {
    GATE, DOOR, TRAPDOOR, LEVER, BUTTON, DETECTOR, COMPARATOR, WIRE;

    enum Mode { OPEN, CLOSE }
    enum Rule { IGNORE, FOLLOW, OPEN, CLOSE }

    static SwitchType of(BlockState state) {
        return switch (state.getBlock()) {
            case FenceGateBlock gate -> GATE;
            case DoorBlock door -> door.getBlockSetType().canOpenByHand() ? DOOR : null;
            case TrapdoorBlock trapdoor -> trapdoor == Blocks.IRON_TRAPDOOR ? null : TRAPDOOR;
            case LeverBlock lever -> LEVER;
            case ButtonBlock button -> BUTTON;
            case DaylightDetectorBlock detector -> DETECTOR;
            case ComparatorBlock comparator -> COMPARATOR;
            case RedstoneWireBlock wire -> WIRE;
            default -> null;
        };
    }

    BlockPos key(BlockState state, BlockPos pos) {
        return this == DOOR && state.get(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.down() : pos;
    }

    boolean needsClick(BlockState state, Rule rule, Mode mode, boolean canBuild) {
        if (rule == Rule.IGNORE) return false;
        boolean on = rule == Rule.OPEN || rule == Rule.FOLLOW && mode == Mode.OPEN;
        return switch (this) {
            case GATE, DOOR, TRAPDOOR -> state.get(Properties.OPEN) != on;
            case LEVER -> state.get(Properties.POWERED) != on;
            case BUTTON -> on && !state.get(Properties.POWERED);
            case DETECTOR -> canBuild && state.get(DaylightDetectorBlock.INVERTED) != on;
            case COMPARATOR -> canBuild && (state.get(ComparatorBlock.MODE) == ComparatorMode.SUBTRACT) != on;
            case WIRE -> canBuild && RedstoneWireBlock.DIRECTION_TO_WIRE_CONNECTION_PROPERTY.values()
                    .stream().allMatch(side -> state.get(side) == (on ? WireConnection.NONE : WireConnection.SIDE));
        };
    }
}
