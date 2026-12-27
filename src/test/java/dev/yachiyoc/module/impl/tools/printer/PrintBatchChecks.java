package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Target;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.SlabType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;

final class PrintBatchChecks {
    private static Target target(Block block, int x, int slot) {
        return target(block.getDefaultState(), Blocks.AIR.getDefaultState(), new BlockPos(x, 70, 0), slot);
    }

    private static Target target(BlockState wanted, BlockState before, BlockPos pos, int slot) {
        return new Target(pos, wanted, PrintStep.choose(wanted, before, true, true),
                before, slot, pos.getSquaredDistance(BlockPos.ORIGIN));
    }

    private static void independentPlacements() {
        var batch = new PrintBatch();
        var world = EmptyBlockView.INSTANCE;
        var air = Blocks.AIR.getDefaultState();
        var bottom = Blocks.BIRCH_SLAB.getDefaultState();
        var top = bottom.with(Properties.SLAB_TYPE, SlabType.TOP);
        var both = bottom.with(Properties.SLAB_TYPE, SlabType.DOUBLE);
        var a = target(bottom, air, BlockPos.ORIGIN, 3);
        var b = target(top, air, BlockPos.ORIGIN.east(), 3);
        assert batch.independentPlacement(a, world) && batch.independentPlacement(b, world);
        assert batch.independentPlacement(target(Blocks.OAK_STAIRS, 1, 3), world);
        assert !batch.independentPlacement(target(both, air, a.pos(), 3), world);
        assert !batch.independentPlacement(target(both, top, b.pos(), 3), world);
        assert !batch.independentPlacement(target(Blocks.CHEST, 1, 3), world);
        assert !batch.independentPlacement(target(Blocks.REPEATER, 1, 3), world);
        assert !batch.independentPlacement(target(Blocks.WATER, 1, 3), world);
        batch.sent(a, 1, 2, false, batch.independentPlacement(a, world));
        assert batch.canStart(0, 4) && batch.reserved(a.pos()) && batch.sameStack(b);
        assert !batch.sameStack(b.inSlot(4)) && !batch.sameStack(target(Blocks.STONE, 1, 3));
        assert !batch.needsStackAck(b) && batch.needsStackAck(b.inSlot(4));
        assert batch.needsStackAck(target(Blocks.STONE, 1, 3));
        var carpet = target(Blocks.WHITE_CARPET.getDefaultState(), air, a.pos().up(), 3);
        assert !batch.independentPlacement(carpet, world);
        assert batch.independentPlacement(target(Blocks.WHITE_CARPET, 1, 3), world);
        batch.acknowledge(1);
        assert !batch.needsStackAck(b.inSlot(4)) && batch.reserved(a.pos());
        assert batch.poll(3).target() == a && batch.independentPlacement(carpet, world);
        assert !batch.sameStack(b);
        batch.sent(carpet, 2, 3, false, true);
        var above = target(carpet.wanted(), air, carpet.pos().up(), 3);
        assert !batch.canAppend(above, 4);
    }

    static void verify() {
        independentPlacements();
        var batch = new PrintBatch();
        var a = target(Blocks.STONE, 1, 4);
        var b = target(Blocks.STONE, 2, 4);
        var c = target(Blocks.STONE, 3, 4);
        assert batch.isEmpty() && batch.poll(0) == null;
        batch.begin();
        batch.sent(a, 10, 5, false, true);
        assert !batch.canAppend(a, 3) && !batch.canAppend(b, 1);
        assert !batch.canAppend(target(Blocks.STONE, 2, 3), 3);
        assert !batch.canAppend(target(Blocks.DIRT, 2, 4), 3);
        assert batch.canAppend(b, 3);
        batch.sent(b, 12, 5, false, true);
        assert !batch.canAppend(b, 3) && batch.canAppend(c, 3);
        batch.sent(c, 13, 5, false, true);
        assert !batch.canAppend(target(Blocks.STONE, 4, 4), 3);
        assert batch.poll(6) == null;
        batch.acknowledge(12);
        batch.acknowledge(10);
        assert batch.poll(7).target() == a && batch.poll(7).target() == b;
        assert batch.poll(7) == null && batch.reserved(c.pos()) && !batch.reserved(b.pos());
        batch.acknowledge(15);
        assert batch.poll(8).target() == c && batch.isEmpty();

        // A later batch cannot inherit an ack, even after changing worlds.
        batch.begin();
        batch.sent(a, 1, 9, false, false);
        assert !batch.canStart(0, 1);
        assert batch.poll(48) == null;
        var expired = batch.poll(49);
        assert expired.target() == a && expired.sequence() > batch.acknowledged();
        var chest = target(Blocks.CHEST, 1, 1);
        var other = target(Blocks.CHEST, 2, 1);
        batch.begin();
        batch.sent(chest, 2, 50, true, false);
        assert !batch.canAppend(other, 3);
        batch.clear();
        batch.sent(chest, 3, 51, false, false);
        assert batch.canAppend(other, 3);
        batch.clear();
        batch.sent(target(Blocks.WATER, 1, 0), 4, 52, false, false);
        assert !batch.canAppend(target(Blocks.WATER, 2, 0), 3);
        batch.clear();
        assert batch.isEmpty() && batch.poll(100) == null;

        // Three successive ticks at zero delay with no server response. Count each
        // batch separately but keep its targets reserved until the corresponding ack.
        batch.sent(a, 5, 100, false, true);
        assert !batch.canStart(1, 1) && batch.canStart(0, 1);
        assert !batch.awaitingEarlierBatch(a.pos(), 100) && batch.awaitingEarlierBatch(a.pos(), 101);
        batch.begin();
        batch.sent(b, 6, 101, false, true);
        assert batch.placed() == 1 && !batch.canAppend(a, 2) && batch.canAppend(c, 2);
        assert batch.canStart(0, 1);
        batch.begin();
        batch.sent(c, 7, 102, false, true);
        assert !batch.canStart(0, 1);
        batch.acknowledge(5);
        assert batch.poll(103).target() == a && batch.poll(103) == null && batch.canStart(0, 1);
        assert !batch.reserved(a.pos()) && batch.reserved(b.pos()) && batch.reserved(c.pos());
        batch.acknowledge(7);
        assert batch.poll(104).target() == b && batch.poll(104).target() == c && batch.isEmpty();

        // Split batches aim once per tick. Receiving an ack between two clicks
        // must not reset the counter or insert the full delay mid-batch.
        batch.begin();
        batch.sent(a, 8, 110, false, true);
        assert batch.nextTick(110, 5, 3, true) == 111 && batch.canStart(5, 3);
        batch.acknowledge(8);
        assert batch.poll(111).target() == a && batch.isEmpty();
        batch.begin();
        batch.sent(b, 9, 111, false, true);
        assert batch.nextTick(111, 5, 3, true) == 112 && batch.canStart(5, 3);
        batch.begin();
        batch.sent(c, 10, 112, false, true);
        assert batch.nextTick(112, 5, 3, true) == 117 && !batch.canStart(5, 3);
        batch.clear();
        batch.sent(a, 11, 120, false, true);
        assert batch.nextTick(120, 5, 3, false) == 125 && !batch.canStart(5, 3);
        batch.clear();
        batch.sent(a, 12, 130, false, true);
        assert batch.nextTick(130, 5, 2, true) == 131;
        batch.sent(b, 13, 132, false, true);
        assert batch.nextTick(132, 5, 2, true) == 137;
        batch.sent(chest, 14, 137, true, false);
        assert batch.nextTick(137, 5, 6, true) == 142 && !batch.canStart(0, 6);
        batch.clear();
        batch.sent(a, 15, 143, false, true);
        assert batch.nextTick(143, 5, 1, true) == 148;
    }
}
