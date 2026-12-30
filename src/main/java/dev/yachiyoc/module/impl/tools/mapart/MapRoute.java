package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.block.Blocks;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.LinkedHashMap;
import java.util.Map;

import static dev.yachiyoc.module.impl.tools.mapart.MapProgress.*;
import static dev.yachiyoc.module.impl.tools.mapart.MapSheet.*;

/** A continuous pass. A pixel's deadline is the last X along the pass that can reach its support. */
final class MapRoute {
    private final MapProgress progress;
    final int lane;
    final double reach, center;
    private final double[] span;
    private final Map<Item, Integer> demand = new LinkedHashMap<>();
    private int revision = -1, remaining;
    private boolean repairing;
    boolean east, stocked;
    int first = -1, blocked = -1, stalled;
    Vec3d target;

    private static double radius(double reach, double height) {
        return Math.sqrt(Math.max(0, reach * reach - height * height));
    }

    static int width(double reach, double height, int limit) {
        // Use the centre of the outermost carpet with room for small steering corrections.
        int automatic = Math.max(1, 1 + (int) Math.floor(2 * (radius(reach, height) - .10)));
        return limit > 0 ? Math.min(automatic, limit) : automatic;
    }

    MapRoute(MapProgress progress, int lane, double reach, double height, double x, boolean repair) {
        this.progress = progress;
        this.lane = lane;
        this.reach = reach;
        int start = progress.row(lane), end = progress.row(lane + 1);
        center = progress.origin.getZ() + (start + end) * .5;
        span = new double[end - start];
        double radius = radius(reach, height);
        for (int k = 0; k < span.length; k++) {
            double dz = k + .5 - span.length * .5;
            span[k] = Math.sqrt(Math.max(0, radius * radius - dz * dz));
        }
        orient(x, repair);
    }

    void orient(double x, boolean repair) {
        int left = SIDE, right = -1;
        for (int i = progress.first(lane); i < progress.first(lane + 1); i++) {
            if (!needed(i, repair)) continue;
            left = Math.min(left, i % SIDE);
            right = Math.max(right, i % SIDE);
        }
        east = x - progress.origin.getX() <= (left + right + 1) * .5;
        revision = -1;
    }

    private boolean needed(int i, boolean repair) {
        byte state = progress.pixels[i];
        return progress.sheet.blocks()[i] != Blocks.AIR && state != RIGHT && state != BLOCKED
                && (state != WRONG || repair);
    }

    // Measured along the direction of travel so the smallest value always leaves reach first.
    private double deadline(int x, int z) {
        return (east ? x + .5 : -x - .5) + span[z - progress.row(lane)];
    }

    double priority(BlockPos at) {
        return deadline(at.getX() - progress.origin.getX(), at.getZ() - progress.origin.getZ());
    }

    void update(boolean repair) {
        if (revision == progress.revision && repairing == repair) return;
        revision = progress.revision;
        repairing = repair;
        double earliest = Double.POSITIVE_INFINITY;
        int next = -1;
        blocked = -1;
        demand.clear();
        for (int i = progress.first(lane); i < progress.first(lane + 1); i++) {
            if (!needed(i, repair)) {
                if (progress.pixels[i] >= WRONG) blocked = i;
                continue;
            }
            demand.merge(progress.sheet.blocks()[i].asItem(), 1, Integer::sum);
            double exit = deadline(i % SIDE, i / SIDE);
            if (exit < earliest) {
                earliest = exit;
                next = i;
            }
        }
        // A different colour may be filled first while the printer waits for a stack acknowledgement.
        if (first != next || remaining != progress.remaining(lane)) stalled = 0;
        remaining = progress.remaining(lane);
        first = next;
        if (first < 0) {
            target = null;
            return;
        }
        double x = Math.clamp(east ? earliest : -earliest, .55, SIDE - .55);
        target = new Vec3d(progress.origin.getX() + x, progress.origin.getY(), center);
    }

    Map<Item, Integer> demand(boolean repair) {
        update(repair);
        return demand;
    }

    static boolean needsStock(boolean stocked, int have, int need) {
        return need > 0 && (stocked ? have == 0 : have < need);
    }
}
