package dev.yachiyoc.hud.element;

import net.minecraft.block.BlockState;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.ItemStack;
import net.minecraft.state.property.IntProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;

/** Each HUD instance can measure either local placements or server confirmations. */
final class PlacementCounter {
    static final int MAX_SECONDS = 10;
    private static final long CONFIRM_TIMEOUT_MS = 2_000L;

    private static final IntProperty[] AMOUNTS = {Properties.LAYERS, Properties.CANDLES, Properties.PICKLES,
            Properties.EGGS, Properties.FLOWER_AMOUNT, Properties.SEGMENT_AMOUNT};

    private record Pending(int sequence, BlockPos pos, BlockState expected, long sentAt) {}

    private final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private final ArrayDeque<Long> history = new ArrayDeque<>();
    private final ArrayDeque<Long> window = new ArrayDeque<>();
    private WeakReference<BlockView> world = new WeakReference<>(null);
    private ItemStack lastIcon = ItemStack.EMPTY;

    void reset() {
        pending.clear();
        history.clear();
        window.clear();
        lastIcon = ItemStack.EMPTY;
    }

    private void advance(BlockView current, long now) {
        if (!world.refersTo(current)) {
            reset();
            world = new WeakReference<>(current);
        }
        while (!pending.isEmpty() && now - pending.getFirst().sentAt() >= CONFIRM_TIMEOUT_MS) pending.removeFirst();
        while (!history.isEmpty() && now - history.getFirst() >= MAX_SECONDS * 1000L) history.removeFirst();
        while (!window.isEmpty() && now - window.getFirst() >= MAX_SECONDS * 1000L) window.removeFirst();
    }

    void placed(BlockView current, BlockPos pos, long now) {
        advance(current, now);
        record(current.getBlockState(pos), now);
    }

    private void record(BlockState state, long now) {
        window.addLast(now);
        var item = state.getBlock().asItem();
        if (!lastIcon.isOf(item)) lastIcon = item.getDefaultStack();
    }

    ItemStack lastIcon() {
        return lastIcon;
    }

    void predict(BlockView current, int sequence, BlockPos pos, long now) {
        advance(current, now);
        var state = current.getBlockState(pos);
        if (!state.isAir()) pending.addLast(new Pending(sequence, pos.toImmutable(), state, now));
    }

    void acknowledge(BlockView current, int sequence, long now) {
        if (pending.isEmpty() || current == null) return;
        advance(current, now);
        // Vanilla has reconciled all predictions through this sequence. A single reply can cover a batch.
        while (!pending.isEmpty() && pending.getFirst().sequence() <= sequence) {
            var sent = pending.removeFirst();
            if (matches(sent.expected(), current.getBlockState(sent.pos()))) record(sent.expected(), now);
        }
    }

    // A rejected second slab or snow layer leaves the same block type. Later additions in a batch are OK.
    private static boolean matches(BlockState expected, BlockState actual) {
        if (actual == expected) return true;
        if (!actual.isOf(expected.getBlock())) return false;
        if (expected.contains(Properties.SLAB_TYPE) && expected.get(Properties.SLAB_TYPE) == SlabType.DOUBLE) {
            return actual.get(Properties.SLAB_TYPE) == SlabType.DOUBLE;
        }
        for (var amount : AMOUNTS) {
            if (expected.contains(amount)) return actual.get(amount) >= expected.get(amount);
        }
        return true;
    }

    int tenthsPerSecond(BlockView current, long now, int seconds) {
        advance(current, now);
        // Keep older timestamps so lengthening the window takes effect immediately.
        long cutoff = now - seconds * 1000L;
        while (!window.isEmpty() && window.getFirst() <= cutoff) history.addLast(window.removeFirst());
        while (!history.isEmpty() && history.getLast() > cutoff) window.addFirst(history.removeLast());
        return (int) Math.round(window.size() * 10.0 / seconds);
    }
}
