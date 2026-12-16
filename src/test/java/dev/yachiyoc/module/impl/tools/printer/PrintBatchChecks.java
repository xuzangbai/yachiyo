package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Target;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;

final class PrintBatchChecks {
    private static Target target(Block block, int x, int slot) {
        var before = Blocks.AIR.getDefaultState();
        var wanted = block.getDefaultState();
        return new Target(new BlockPos(x, 70, 0), wanted, PrintStep.choose(wanted, before, true, true),
                before, slot, x * x);
    }

    static void verify() {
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
    }
}
