package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.module.impl.tools.SwitchType.Mode;
import dev.yachiyoc.module.impl.tools.SwitchType.Rule;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.block.*;
import net.minecraft.block.enums.ComparatorMode;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.WireConnection;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;

public final class AutoSwitchTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        // Named Minecraft classes require Fabric's package access transformations.
        var loader = new net.fabricmc.loader.impl.launch.knot.Knot(net.fabricmc.api.EnvType.CLIENT).init(args);
        loader.loadClass(AutoSwitchTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() {
        if (!AutoSwitchTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        int count = 0;
        for (Block block : Registries.BLOCK) {
            String id = Registries.BLOCK.getId(block).getPath();
            BlockState state = block.getDefaultState();
            SwitchType type = SwitchType.of(state);
            if (block == Blocks.IRON_DOOR || block == Blocks.IRON_TRAPDOOR) {
                assert type == null;
            } else if (id.endsWith("_door") || id.endsWith("_trapdoor") || id.endsWith("_fence_gate")) {
                assert type == (id.endsWith("_door") ? SwitchType.DOOR
                        : id.endsWith("_trapdoor") ? SwitchType.TRAPDOOR : SwitchType.GATE) : id;
                check(state.with(Properties.OPEN, false), state.with(Properties.OPEN, true));
            } else if (id.endsWith("_button")) {
                assert type == SwitchType.BUTTON;
                assert type.needsClick(state, Rule.FOLLOW, Mode.OPEN, true);
                assert !type.needsClick(state, Rule.FOLLOW, Mode.CLOSE, true);
                assert !type.needsClick(state.with(Properties.POWERED, true), Rule.OPEN, Mode.OPEN, true);
            } else if (block != Blocks.LEVER && block != Blocks.COMPARATOR
                    && block != Blocks.DAYLIGHT_DETECTOR && block != Blocks.REDSTONE_WIRE) {
                assert type == null : id;
            }
            if (type != null) count++;
        }
        BlockState door = Blocks.OAK_DOOR.getDefaultState();
        assert SwitchType.DOOR.key(door.with(DoorBlock.HALF, DoubleBlockHalf.UPPER), BlockPos.ORIGIN.up())
                .equals(SwitchType.DOOR.key(door, BlockPos.ORIGIN));
        BlockState lever = Blocks.LEVER.getDefaultState();
        check(lever, lever.with(Properties.POWERED, true));
        BlockState comparator = Blocks.COMPARATOR.getDefaultState();
        check(comparator, comparator.with(ComparatorBlock.MODE, ComparatorMode.SUBTRACT));
        BlockState detector = Blocks.DAYLIGHT_DETECTOR.getDefaultState();
        check(detector, detector.with(DaylightDetectorBlock.INVERTED, true));
        BlockState dot = Blocks.REDSTONE_WIRE.getDefaultState();
        BlockState cross = dot;
        for (var side : RedstoneWireBlock.DIRECTION_TO_WIRE_CONNECTION_PROPERTY.values()) {
            cross = cross.with(side, WireConnection.SIDE);
        }
        check(dot, cross);
        assert !SwitchType.WIRE.needsClick(dot.with(RedstoneWireBlock.WIRE_CONNECTION_EAST, WireConnection.SIDE),
                Rule.OPEN, Mode.OPEN, true);
        System.out.println("Auto Switch checks passed for " + count + " block variants");
    }

    private static void check(BlockState off, BlockState on) {
        SwitchType type = SwitchType.of(off);
        assert type.needsClick(off, Rule.FOLLOW, Mode.OPEN, true);
        assert type.needsClick(on, Rule.FOLLOW, Mode.CLOSE, true);
        assert !type.needsClick(on, Rule.FOLLOW, Mode.OPEN, true);
        assert !type.needsClick(off, Rule.FOLLOW, Mode.CLOSE, true);
        assert type.needsClick(off, Rule.OPEN, Mode.CLOSE, true);
        assert type.needsClick(on, Rule.CLOSE, Mode.OPEN, true);
        assert !type.needsClick(on, Rule.IGNORE, Mode.CLOSE, true);
        if (type == SwitchType.WIRE || type == SwitchType.COMPARATOR || type == SwitchType.DETECTOR) {
            assert !type.needsClick(off, Rule.OPEN, Mode.OPEN, false);
        }
    }
}
