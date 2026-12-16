package dev.yachiyoc.module.impl.tools.printer;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.CakeBlock;
import net.minecraft.block.CandleBlock;
import net.minecraft.block.CandleCakeBlock;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.block.FlowerPotBlock;
import net.minecraft.block.HangingSignBlock;
import net.minecraft.block.MultifaceBlock;
import net.minecraft.block.NoteBlock;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.RailShape;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.IntProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;
import net.minecraft.util.math.Direction;

import java.util.Set;

final class PrintStates {
    private static final Set<Property<?>> PLACEMENT = Set.of(
            Properties.ORIENTATION, Properties.ROTATION, Properties.BLOCK_FACE, Properties.ATTACHMENT,
            Properties.HANGING, Properties.BLOCK_HALF, Properties.DOUBLE_BLOCK_HALF, Properties.DOOR_HINGE,
            Properties.BED_PART, Properties.CHEST_TYPE, Properties.WATERLOGGED, Properties.SLAB_TYPE);
    private static final Set<IntProperty> AMOUNTS = Set.of(Properties.LAYERS, Properties.CANDLES,
            Properties.PICKLES, Properties.EGGS, Properties.FLOWER_AMOUNT, Properties.SEGMENT_AMOUNT);

    private PrintStates() {
    }

    // 墙、楼梯和红石线的连接形状会随后续方块变化，只比较放置时能确定的属性。
    static boolean matches(BlockState wanted, BlockState placed) {
        if (wanted == null || placed == null || !placed.isOf(wanted.getBlock())) return false;
        if (wanted == placed) return true;
        for (var property : wanted.getProperties()) {
            if (wanted.get(property).equals(placed.get(property))) continue;
            if (property.getType() == Direction.class || property.getType() == Direction.Axis.class
                    || PLACEMENT.contains(property) || AMOUNTS.contains(property)) return false;
            if (property == Properties.ATTACHED && wanted.getBlock() instanceof HangingSignBlock) return false;
            if (wanted.getBlock() instanceof MultifaceBlock || wanted.isOf(Blocks.VINE)) return false;
            if (property == Properties.RAIL_SHAPE && !railMatches(wanted.get(Properties.RAIL_SHAPE),
                    placed.get(Properties.RAIL_SHAPE))) return false;
            if (property == Properties.STRAIGHT_RAIL_SHAPE && !railMatches(wanted.get(Properties.STRAIGHT_RAIL_SHAPE),
                    placed.get(Properties.STRAIGHT_RAIL_SHAPE))) return false;
        }
        return true;
    }

    // 轨道的坡度和转弯取决于相邻轨道，直轨的初始轴向由水平视角决定。
    private static boolean railMatches(RailShape wanted, RailShape placed) {
        return switch (wanted) {
            case ASCENDING_EAST, ASCENDING_WEST, EAST_WEST -> placed == RailShape.EAST_WEST;
            case ASCENDING_NORTH, ASCENDING_SOUTH, NORTH_SOUTH -> placed == RailShape.NORTH_SOUTH;
            default -> true;
        };
    }

    // As in SLM PrinterRewrite, place the base first. Only a later scan may insert an item.
    static BlockState next(BlockState wanted, BlockState actual) {
        if (wanted == null || actual == null || !(actual.isAir() || actual.isReplaceable())) return wanted;
        if (wanted.getBlock() instanceof CandleCakeBlock) return Blocks.CAKE.getDefaultState();
        if (wanted.getBlock() instanceof FlowerPotBlock pot && pot.getContent() != Blocks.AIR)
            return Blocks.FLOWER_POT.getDefaultState();
        return wanted;
    }

    static Item interactionItem(BlockState wanted, BlockState actual) {
        if (wanted == null || actual == null) return null;
        if (actual.isOf(Blocks.FLOWER_POT) && wanted.getBlock() instanceof FlowerPotBlock pot
                && pot.getContent() != Blocks.AIR) {
            var item = pot.getContent().asItem();
            return item instanceof BlockItem plant && plant.getBlock() == pot.getContent() ? item : null;
        }
        if (actual.isOf(Blocks.CAKE) && actual.get(CakeBlock.BITES) == 0
                && wanted.getBlock() instanceof CandleCakeBlock) {
            // SLM InteractUtils maps red_candle_cake to red_candle, including the uncolored candle.
            var id = Registries.BLOCK.getId(wanted.getBlock());
            String path = id.getPath();
            if (!path.endsWith("_cake")) return null;
            var item = Registries.ITEM.get(id.withPath(path.substring(0, path.length() - "_cake".length())));
            return item instanceof BlockItem block && block.getBlock() instanceof CandleBlock ? item : null;
        }
        return null;
    }

    static boolean canAdjust(BlockState wanted, BlockState actual) {
        if (wanted == null || actual == null || wanted == actual) return false;
        if (!actual.isOf(wanted.getBlock())) return interactionItem(wanted, actual) != null;
        if (!matches(wanted, actual)) return false;
        if (actual.isOf(Blocks.NOTE_BLOCK)) return !wanted.get(NoteBlock.NOTE).equals(actual.get(NoteBlock.NOTE));
        if (actual.isOf(Blocks.REPEATER)) return !wanted.get(Properties.DELAY).equals(actual.get(Properties.DELAY));
        if (actual.isOf(Blocks.COMPARATOR)) {
            return wanted.get(Properties.COMPARATOR_MODE) != actual.get(Properties.COMPARATOR_MODE);
        }
        if (actual.isOf(Blocks.LEVER)) return wanted.get(Properties.POWERED) != actual.get(Properties.POWERED);
        if (actual.isOf(Blocks.DAYLIGHT_DETECTOR)) {
            return wanted.get(Properties.INVERTED) != actual.get(Properties.INVERTED);
        }

        var block = actual.getBlock();
        boolean manual = block instanceof DoorBlock door && door.getBlockSetType().canOpenByHand()
                || block instanceof TrapdoorBlock && block != Blocks.IRON_TRAPDOOR
                || block instanceof FenceGateBlock;
        return manual && !actual.get(Properties.POWERED) && !wanted.get(Properties.POWERED)
                && wanted.get(Properties.OPEN) != actual.get(Properties.OPEN);
    }

    // A single interaction advances exactly one step, even if power or instrument also changed.
    static boolean adjusted(BlockState wanted, BlockState before, BlockState after) {
        if (!matches(wanted, after) || !canAdjust(wanted, before)) return false;
        if (before.isOf(Blocks.NOTE_BLOCK)) return advanced(before, after, NoteBlock.NOTE);
        if (before.isOf(Blocks.REPEATER)) return advanced(before, after, Properties.DELAY);
        return canAdjust(after, before);
    }

    private static boolean advanced(BlockState before, BlockState after, IntProperty property) {
        return after.get(property).equals(before.cycle(property).get(property));
    }

    static boolean canBuildOn(BlockState wanted, BlockState actual) {
        if (wanted == null || actual == null || wanted.isAir() || wanted.isLiquid() || wanted == actual) return false;
        if (!actual.isOf(wanted.getBlock())) {
            if (actual.isOf(Blocks.SNOW)) return actual.get(Properties.LAYERS) == 1;
            return actual.isAir() || actual.isReplaceable();
        }
        if (wanted.contains(Properties.SLAB_TYPE)) {
            return wanted.get(Properties.SLAB_TYPE) == SlabType.DOUBLE && !wanted.get(Properties.WATERLOGGED)
                    && actual.get(Properties.SLAB_TYPE) != SlabType.DOUBLE;
        }
        var amount = amountProperty(wanted);
        return amount != null && actual.get(amount) < wanted.get(amount)
                && matches(wanted, actual.with(amount, wanted.get(amount)));
    }

    static boolean progress(BlockState wanted, BlockState before, BlockState after) {
        if (!canBuildOn(wanted, before) || after == null || !after.isOf(wanted.getBlock())) return false;
        if (matches(wanted, after)) return true;
        // 双箱第一格会先成为单箱，第二格放好后原版再把两格连接起来。
        if (wanted.contains(Properties.CHEST_TYPE) && after.get(Properties.CHEST_TYPE) == ChestType.SINGLE) {
            return matches(wanted, after.with(Properties.CHEST_TYPE, wanted.get(Properties.CHEST_TYPE)));
        }
        if (!canBuildOn(wanted, after)) return false;
        // 从空格开始时允许先放一层或一块半砖。已有半砖时只有合成双半砖才算成功。
        if (!before.isOf(wanted.getBlock())) return true;
        var amount = amountProperty(wanted);
        return amount != null && after.get(amount) > before.get(amount);
    }

    private static IntProperty amountProperty(BlockState state) {
        for (var amount : AMOUNTS) {
            if (state.contains(amount)) return amount;
        }
        return null;
    }
}
