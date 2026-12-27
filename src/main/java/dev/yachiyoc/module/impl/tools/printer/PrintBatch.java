package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Target;
import net.minecraft.block.CarpetBlock;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.StairsBlock;
import net.minecraft.block.enums.SlabType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;

import java.util.LinkedHashMap;

/** Counts placements per hand/aim and tracks server results across outstanding batches. */
final class PrintBatch {
    record Pending(Target target, int sequence, long sent, boolean fill) {}

    private final LinkedHashMap<BlockPos, Pending> pending = new LinkedHashMap<>();
    private int acknowledged = -1;
    private int placed;
    private boolean waitForResult;
    private int inBatch;
    private long lastPlacement;

    boolean isEmpty() { return pending.isEmpty(); }
    boolean reserved(BlockPos pos) { return pending.containsKey(pos); }
    boolean awaitingEarlierBatch(BlockPos pos, long tick) {
        var sent = pending.get(pos);
        return sent != null && sent.sent < tick;
    }
    int placed() { return placed; }
    int acknowledged() { return acknowledged; }

    // A carpet needs a confirmed floor even when the placement ray clicks air.
    private boolean waitingForFloor(Target target) {
        return target.wanted().getBlock() instanceof CarpetBlock && reserved(target.pos().down());
    }

    boolean independentPlacement(Target target, BlockView world) {
        var state = target.wanted();
        if (!target.airCandidate() || state.hasBlockEntity() || waitingForFloor(target)) return false;
        if (state.getBlock() instanceof SlabBlock) return state.get(Properties.SLAB_TYPE) != SlabType.DOUBLE;
        return state.getBlock() instanceof CarpetBlock || state.getBlock() instanceof StairsBlock
                || state.isFullCube(world, target.pos());
    }

    boolean sameStack(Target next) {
        if (pending.isEmpty()) return false;
        var previous = pending.lastEntry().getValue().target;
        return previous.slot() == next.slot() && previous.step().item() == next.step().item();
    }

    // Clicks run just before the printer drains the previous tick's acknowledgements.
    boolean needsStackAck(Target next) {
        return !pending.isEmpty() && !sameStack(next) && pending.lastEntry().getValue().sequence > acknowledged;
    }

    // A split batch can also use consecutive ticks. Keep the outstanding limit
    // even if the server stops acknowledging clicks.
    boolean canStart(int delay, int limit) {
        return isEmpty() || (delay == 0 || inBatch > 0) && !waitForResult && pending.size() <= 2 * limit;
    }

    void begin() { placed = 0; }

    // Count sends separately from acknowledgements. A short wait for the next
    // support or slot sync should not reset a partially completed batch.
    long nextTick(long tick, int delay, int limit, boolean split) {
        if (tick > lastPlacement + 1 && tick - lastPlacement >= delay) inBatch = 0;
        lastPlacement = tick;
        if (split && !waitForResult && ++inBatch < limit) return tick + 1;
        inBatch = 0;
        return tick + delay;
    }

    void clear() {
        pending.clear();
        acknowledged = -1;
        placed = 0;
        waitForResult = false;
        inBatch = 0;
    }

    void sent(Target target, int sequence, long tick, boolean fill, boolean independent) {
        if (pending.isEmpty()) acknowledged = -1;
        pending.put(target.pos(), new Pending(target, sequence, tick, fill));
        placed++;
        if (!independent) waitForResult = true;
    }

    void acknowledge(int sequence) {
        if (!pending.isEmpty()) acknowledged = Math.max(acknowledged, sequence);
    }

    Pending poll(long tick) {
        if (pending.isEmpty()) return null;
        var first = pending.firstEntry().getValue();
        if (first.sequence > acknowledged && tick - first.sent < 40) return null;
        pending.remove(first.target.pos());
        if (pending.isEmpty()) waitForResult = false;
        return first;
    }

    // Auto Fill takes one confirmed container at a time. Keep state changes, buckets and
    // linked containers separate, and never advance a stacked block twice before its ack.
    boolean canAppend(Target next, int limit) {
        if (placed == 0 || placed >= limit || !sameStack(next) || reserved(next.pos()) || waitingForFloor(next)) return false;
        var last = pending.lastEntry().getValue();
        return last.target.step().kind() == PrintStep.Kind.PLACE && next.step().kind() == PrintStep.Kind.PLACE
                && !(last.fill && (last.target.wanted().hasBlockEntity() || next.wanted().hasBlockEntity()));
    }
}
