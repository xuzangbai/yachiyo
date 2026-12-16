package dev.yachiyoc.module.impl.tools.printer;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.CakeBlock;
import net.minecraft.block.CandleBlock;
import net.minecraft.block.CandleCakeBlock;
import net.minecraft.block.FlowerPotBlock;
import net.minecraft.block.NoteBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.RailShape;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.IntProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;

import static dev.yachiyoc.module.impl.tools.printer.PrintStates.adjusted;
import static dev.yachiyoc.module.impl.tools.printer.PrintStates.canAdjust;
import static dev.yachiyoc.module.impl.tools.printer.PrintStates.canBuildOn;
import static dev.yachiyoc.module.impl.tools.printer.PrintStates.interactionItem;
import static dev.yachiyoc.module.impl.tools.printer.PrintStates.matches;
import static dev.yachiyoc.module.impl.tools.printer.PrintStates.next;
import static dev.yachiyoc.module.impl.tools.printer.PrintStates.progress;

final class PrintStateChecks {
    static void verify() {
        checkPlacement();
        checkAdjustments();
        checkTuning();
        checkInsertions();
        checkStacking();
    }

    private static void checkPlacement() {
        var air = Blocks.AIR.getDefaultState();
        var stone = Blocks.STONE.getDefaultState();
        assert canBuildOn(stone, air);
        assert canBuildOn(stone, Blocks.SHORT_GRASS.getDefaultState());
        assert !canBuildOn(air, stone);
        assert !canBuildOn(stone, Blocks.DIRT.getDefaultState());
        assert !progress(stone, air, Blocks.DIRT.getDefaultState());
        assert !progress(stone, air, null);

        required(Blocks.OAK_LOG, Properties.AXIS);
        required(Blocks.PISTON, Properties.FACING);
        required(Blocks.HOPPER, Properties.HOPPER_FACING);
        required(Blocks.CRAFTER, Properties.ORIENTATION);
        required(Blocks.OAK_STAIRS, Properties.HORIZONTAL_FACING);
        required(Blocks.OAK_STAIRS, Properties.BLOCK_HALF);
        required(Blocks.OAK_STAIRS, Properties.WATERLOGGED);
        required(Blocks.OAK_DOOR, Properties.DOOR_HINGE);
        required(Blocks.OAK_DOOR, Properties.DOUBLE_BLOCK_HALF);
        required(Blocks.RED_BED, Properties.BED_PART);
        required(Blocks.LEVER, Properties.BLOCK_FACE);
        required(Blocks.BELL, Properties.ATTACHMENT);
        required(Blocks.LANTERN, Properties.HANGING);
        required(Blocks.OAK_HANGING_SIGN, Properties.ATTACHED);
        required(Blocks.OAK_SIGN, Properties.ROTATION);
        required(Blocks.GLOW_LICHEN, Properties.NORTH);
        var stairs = Blocks.OAK_STAIRS.getDefaultState();
        assert matches(stairs, stairs.cycle(Properties.STAIR_SHAPE));
        var wall = Blocks.COBBLESTONE_WALL.getDefaultState();
        assert matches(wall, wall.cycle(Properties.NORTH_WALL_SHAPE));
        var rail = Blocks.RAIL.getDefaultState().with(Properties.RAIL_SHAPE, RailShape.EAST_WEST);
        assert matches(rail.with(Properties.RAIL_SHAPE, RailShape.ASCENDING_EAST), rail);
        assert !matches(rail.with(Properties.RAIL_SHAPE, RailShape.NORTH_SOUTH), rail);
        var chest = Blocks.CHEST.getDefaultState();
        var left = chest.with(Properties.CHEST_TYPE, ChestType.LEFT);
        assert progress(left, air, chest);
        assert !progress(left, air, chest.cycle(Properties.HORIZONTAL_FACING));
        assert !progress(chest, air, left);
    }

    private static <T extends Comparable<T>> void required(Block block, Property<T> property) {
        var state = block.getDefaultState();
        assert !matches(state, state.cycle(property)) : block + " " + property;
        assert !progress(state, Blocks.AIR.getDefaultState(), state.cycle(property)) : block + " " + property;
    }

    private static void checkAdjustments() {
        var repeater = Blocks.REPEATER.getDefaultState();
        var delayed = repeater.with(Properties.DELAY, 4);
        assert matches(delayed, repeater);
        assert canAdjust(delayed, repeater);
        assert !canAdjust(delayed, delayed);
        assert !canAdjust(delayed, repeater.cycle(Properties.HORIZONTAL_FACING));
        assert !canAdjust(delayed, delayed.cycle(Properties.POWERED));
        assert !PrintStates.adjusted(delayed, repeater, repeater.cycle(Properties.POWERED));
        assert PrintStates.adjusted(delayed, repeater, repeater.with(Properties.DELAY, 2));
        assert !adjusted(delayed, repeater, delayed);
        assert adjusted(repeater, delayed, repeater);
        assert !PrintStates.adjusted(delayed, repeater, delayed.cycle(Properties.HORIZONTAL_FACING));
        var comparator = Blocks.COMPARATOR.getDefaultState();
        assert canAdjust(comparator, comparator.cycle(Properties.COMPARATOR_MODE));
        assert !canAdjust(comparator, repeater);
        var lever = Blocks.LEVER.getDefaultState();
        assert canAdjust(lever, lever.cycle(Properties.POWERED));
        assert !canAdjust(lever, lever.cycle(Properties.POWERED).cycle(Properties.BLOCK_FACE));
        var detector = Blocks.DAYLIGHT_DETECTOR.getDefaultState();
        assert canAdjust(detector, detector.cycle(Properties.INVERTED));
        assert !canAdjust(detector, detector.cycle(Properties.POWER));
        assert !PrintStates.adjusted(detector.cycle(Properties.INVERTED), detector, detector.cycle(Properties.POWER));
        var button = Blocks.STONE_BUTTON.getDefaultState();
        assert !canAdjust(button, button.cycle(Properties.POWERED));
        for (var block : new Block[]{Blocks.OAK_DOOR, Blocks.OAK_TRAPDOOR, Blocks.OAK_FENCE_GATE}) {
            var closed = block.getDefaultState();
            var open = closed.with(Properties.OPEN, true);
            assert canAdjust(open, closed) && canAdjust(closed, open);
            assert !canAdjust(closed, open.with(Properties.POWERED, true));
            assert !canAdjust(open.with(Properties.POWERED, true), closed);
            assert !canAdjust(open, closed.cycle(Properties.HORIZONTAL_FACING));
        }
        for (var block : new Block[]{Blocks.IRON_DOOR, Blocks.IRON_TRAPDOOR}) {
            var closed = block.getDefaultState();
            assert !canAdjust(closed, closed.cycle(Properties.OPEN));
        }
    }

    private static void checkTuning() {
        var note = Blocks.NOTE_BLOCK.getDefaultState();
        for (int pitch = 0; pitch < 25; pitch++) {
            var before = note.with(NoteBlock.NOTE, pitch);
            var after = note.with(NoteBlock.NOTE, (pitch + 1) % 25);
            var target = after.cycle(NoteBlock.NOTE);
            assert next(target, before) == target && canAdjust(target, before);
            assert interactionItem(target, before) == null;
            assert adjusted(target, before, after);
            assert adjusted(target, before, after.cycle(NoteBlock.POWERED));
            assert !adjusted(target, before, target);
            assert !adjusted(target, before, before.cycle(NoteBlock.POWERED));
            assert !canAdjust(before, before.cycle(NoteBlock.INSTRUMENT));
            assert !canAdjust(before, before.cycle(NoteBlock.POWERED));
        }
    }

    private static void checkInsertions() {
        var air = Blocks.AIR.getDefaultState();
        var grass = Blocks.SHORT_GRASS.getDefaultState();
        var pot = Blocks.FLOWER_POT.getDefaultState();
        var poppy = Blocks.POTTED_POPPY.getDefaultState();
        var cake = Blocks.CAKE.getDefaultState();
        var bitten = cake.with(CakeBlock.BITES, 1);
        var red = Blocks.RED_CANDLE_CAKE.getDefaultState();
        assert next(poppy, grass) == pot && next(red, grass) == cake;
        assert next(poppy, cake) == poppy && next(red, pot) == red;
        assert next(pot, air) == pot && next(cake, air) == cake;
        assert interactionItem(poppy, air) == null && interactionItem(red, air) == null;
        assert interactionItem(poppy, pot) == Items.POPPY && interactionItem(red, cake) == Items.RED_CANDLE;
        assert !adjusted(poppy, pot, Blocks.POTTED_DANDELION.getDefaultState());
        assert !adjusted(red, cake, Blocks.BLUE_CANDLE_CAKE.getDefaultState());
        assert !canAdjust(pot, poppy) && !canAdjust(poppy, Blocks.POTTED_DANDELION.getDefaultState());
        assert !canAdjust(red, bitten) && !canAdjust(bitten, cake) && !canAdjust(cake, red);
        assert interactionItem(red, bitten) == null && !adjusted(red, bitten, red);
        for (var block : Registries.BLOCK) {
            if (!Registries.BLOCK.getId(block).getNamespace().equals("minecraft")) continue;
            if (block instanceof FlowerPotBlock flower && flower.getContent() != Blocks.AIR) {
                var potted = block.getDefaultState();
                assert next(potted, air) == pot && next(potted, pot) == potted;
                assert interactionItem(potted, pot) == flower.getContent().asItem() : block;
                assert canAdjust(potted, pot) && adjusted(potted, pot, potted);
            }
            if (block instanceof CandleBlock candle) {
                var decorated = CandleCakeBlock.getCandleCakeFromCandle(candle);
                assert next(decorated, air) == cake && next(decorated, cake) == decorated;
                assert interactionItem(decorated, cake) == candle.asItem() : block;
                assert canAdjust(decorated, cake) && adjusted(decorated, cake, decorated);
            }
        }
    }

    private static void checkStacking() {
        var air = Blocks.AIR.getDefaultState();
        var bottom = Blocks.OAK_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.BOTTOM);
        var top = bottom.with(Properties.SLAB_TYPE, SlabType.TOP);
        var full = bottom.with(Properties.SLAB_TYPE, SlabType.DOUBLE);
        assert !matches(bottom, top) && !canBuildOn(bottom, top);
        assert progress(full, air, bottom) && progress(full, air, top);
        assert progress(full, top, full);
        assert progress(full, bottom.with(Properties.WATERLOGGED, true), full);
        assert !progress(full, bottom, top);
        assert !progress(top, air, full);
        assert !canBuildOn(full, full);
        checkAmount(Blocks.SNOW, Properties.LAYERS);
        checkAmount(Blocks.CANDLE, Properties.CANDLES);
        checkAmount(Blocks.SEA_PICKLE, Properties.PICKLES);
        checkAmount(Blocks.TURTLE_EGG, Properties.EGGS);
        checkAmount(Blocks.PINK_PETALS, Properties.FLOWER_AMOUNT);
        checkAmount(Blocks.LEAF_LITTER, Properties.SEGMENT_AMOUNT);
        var petals = Blocks.PINK_PETALS.getDefaultState().with(Properties.FLOWER_AMOUNT, 1);
        var four = petals.with(Properties.FLOWER_AMOUNT, 4);
        assert !canBuildOn(four, petals.cycle(Properties.HORIZONTAL_FACING));
        assert !progress(four, air, petals.cycle(Properties.HORIZONTAL_FACING));
        assert !progress(four, petals, petals.cycle(Properties.HORIZONTAL_FACING).with(Properties.FLOWER_AMOUNT, 2));
    }

    private static void checkAmount(Block block, IntProperty amount) {
        var one = block.getDefaultState().with(amount, 1);
        var two = one.with(amount, 2);
        var three = one.with(amount, 3);
        assert !matches(three, one);
        assert canBuildOn(three, one) && !canBuildOn(one, three);
        assert progress(three, Blocks.AIR.getDefaultState(), one);
        assert progress(three, one, two) && progress(three, two, three);
        assert !progress(three, two, two) && !progress(three, two, one);
        assert !progress(two, one, three);
    }
}
