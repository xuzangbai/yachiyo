package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.block.Blocks;
import net.minecraft.block.DyedCarpetBlock;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;

import java.util.BitSet;

import static dev.yachiyoc.module.impl.tools.mapart.MapSheet.*;

final class MapProgress {
    static final byte UNKNOWN = 0, MISSING = 1, RIGHT = 2, WRONG = 3, BLOCKED = 4;
    final MapSheet sheet;
    final BlockPos origin;
    final byte[] pixels = new byte[AREA];
    private int[] targets, remaining;
    private long loaded, water;
    private final int[] counts = new int[5];
    private int cursor;
    int done, wrong, unknown, revision;

    MapProgress(MapSheet sheet, BlockPos origin, int width) {
        this.sheet = sheet;
        this.origin = origin;
        unknown = sheet.total();
        counts[UNKNOWN] = unknown;
        resize(width);
    }

    void resize(int width) {
        remaining = new int[Math.ceilDiv(SIDE, width)];
        targets = new int[remaining.length];
        for (int i = 0; i < AREA; i++) {
            if (sheet.blocks()[i] == Blocks.AIR) continue;
            int lane = lane(i);
            targets[lane]++;
            if (pixels[i] != RIGHT) remaining[lane]++;
        }
    }

    // Spread the remainder across passes so neither edge needs a separate thin strip.
    int lanes() { return remaining.length; }
    int row(int lane) { return lane * SIDE / lanes(); }
    int first(int lane) { return row(lane) * SIDE; }
    int lane(int pixel) { return ((pixel / SIDE + 1) * lanes() - 1) / SIDE; }

    boolean finished(int lane) { return remaining[lane] == 0; }
    int targets(int lane) { return targets[lane]; }
    int remaining(int lane) { return remaining[lane]; }
    boolean loaded(int chunk) { return (loaded & (1L << chunk)) != 0; }
    boolean wet() { return (loaded & water) != 0; }
    int count(int state) { return counts[state]; }

    void scan(ClientWorld world, int current) {
        // Do not read fallback air from an unloaded chunk. Keep the last verified observation.
        for (int n = 0; n < 8; n++) {
            scanChunk(world, cursor);
            cursor = (cursor + 1) & 63;
        }
        if (current >= 0) {
            int start = row(current) / 16 * 8;
            int end = Math.ceilDiv(row(current + 1), 16) * 8;
            for (int c = start; c < end; c++) scanChunk(world, c);
        }
    }

    private void scanChunk(ClientWorld world, int chunk) {
        int cx = (origin.getX() >> 4) + (chunk & 7), cz = (origin.getZ() >> 4) + (chunk >> 3);
        var data = world.getChunkManager().getWorldChunk(cx, cz);
        if (data == null) {
            loaded &= ~(1L << chunk);
            return;
        }
        loaded |= 1L << chunk;
        water &= ~(1L << chunk);
        var pos = new BlockPos.Mutable();
        for (int k = 0; k < 256; k++) {
            int index = cell(chunk, k);
            var target = sheet.blocks()[index];
            if (target == Blocks.AIR) continue;
            pos.set(origin.getX() + (index & 127), origin.getY(), origin.getZ() + (index >> 7));
            var state = data.getBlockState(pos);
            if (state.getFluidState().isIn(FluidTags.WATER)) water |= 1L << chunk;
            update(index, state.isOf(target) ? RIGHT : state.isAir() ? MISSING
                    : state.getBlock() instanceof DyedCarpetBlock ? WRONG : BLOCKED);
        }
    }

    void update(int index, byte value) {
        byte old = pixels[index];
        if (old == value || sheet.blocks()[index] == Blocks.AIR) return;
        pixels[index] = value;
        counts[old]--;
        counts[value]++;
        int change = (value == RIGHT ? 1 : 0) - (old == RIGHT ? 1 : 0);
        done += change;
        remaining[lane(index)] -= change;
        unknown += (value == UNKNOWN ? 1 : 0) - (old == UNKNOWN ? 1 : 0);
        wrong += (value >= WRONG ? 1 : 0) - (old >= WRONG ? 1 : 0);
        revision++;
    }

    void share(byte[] shared, BitSet ownedByOthers) {
        for (int c = 0; c < 64; c++) {
            for (int k = 0; k < 256; k++) {
                int i = cell(c, k);
                if (loaded(c) && !ownedByOthers.get(lane(i))) shared[i] = pixels[i];
                else if (shared[i] != UNKNOWN) update(i, shared[i]);
            }
        }
    }

    int nextLane(int previous, BitSet taken, boolean north) {
        // New workers split the longest available run. Returning workers continue
        // in their chosen direction so adjacent rows meet at the same edge.
        int best = -1, longest = 0, length = 0, fallback = -1;
        int direction = north ? -1 : 1;
        for (int lane = north ? lanes() - 1 : 0; lane >= 0 && lane < lanes(); lane += direction) {
            if (finished(lane) || taken.get(lane)) { length = 0; continue; }
            if (previous >= 0) {
                if ((lane - previous) * direction > 0) return lane;
                fallback = lane;
                continue;
            }
            if (taken.isEmpty()) return lane;
            if (++length > longest) {
                longest = length;
                best = lane - direction * ((length - 1) / 2);
            }
        }
        return previous >= 0 ? fallback : best;
    }
}
