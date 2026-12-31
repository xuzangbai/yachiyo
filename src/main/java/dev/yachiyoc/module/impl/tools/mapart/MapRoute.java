package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.block.Blocks;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import static dev.yachiyoc.module.impl.tools.mapart.MapProgress.*;
import static dev.yachiyoc.module.impl.tools.mapart.MapSheet.*;

/** A continuous pass. A pixel's deadline is the last X along the pass that can reach its support. */
final class MapRoute {
    private final MapProgress progress;
    final int lane;
    final double reach, center;
    private final double[] span;
    private int[] order;
    private final Map<Item, Integer> demand = new LinkedHashMap<>();
    private final Map<Item, Integer> unobserved = new IdentityHashMap<>();
    private int revision = -1, remaining;
    private boolean repairing;
    boolean east, stocked, limited;
    int first = -1, blocked = -1, stalled, preparations;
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
        order = IntStream.range(progress.first(lane), progress.first(lane + 1)).boxed()
                .sorted(Comparator.comparingDouble(i -> deadline(i % SIDE, i / SIDE)))
                .mapToInt(Integer::intValue).toArray();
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

    double priority(BlockPos at, double playerX, boolean waiting) {
        double ahead = (at.getX() + .5 - playerX) * (east ? 1 : -1);
        // Spend the current stack on nearby work during a pending switch, but never
        // sweep a full colour ahead of the player while a trailing edge is due.
        double exit = deadline(at.getX() - progress.origin.getX(), at.getZ() - progress.origin.getZ());
        return exit + Math.max(ahead, 0) * 1.5 + (waiting ? 3 : 0);
    }

    void update(boolean repair) {
        if (revision == progress.revision && repairing == repair) return;
        revision = progress.revision;
        repairing = repair;
        int next = -1, unseen = -1;
        blocked = -1;
        demand.clear();
        unobserved.clear();
        for (int i : order) {
            if (!needed(i, repair)) {
                if (progress.pixels[i] >= WRONG) blocked = i;
                continue;
            }
            var item = material(i);
            if (progress.pixels[i] == UNKNOWN) {
                // Protect stock for unseen cells without sending the player to fetch it.
                unobserved.merge(item, 1, Integer::sum);
                demand.putIfAbsent(item, 0);
                if (unseen < 0) unseen = i;
                continue;
            }
            demand.merge(item, 1, Integer::sum);
            if (next < 0) next = i;
        }
        if (remaining != progress.remaining(lane)) stalled = 0;
        remaining = progress.remaining(lane);
        select(next >= 0 ? next : unseen);
    }

    private void select(int next) {
        if (first != next) stalled = 0;
        first = next;
        if (first < 0) {
            target = null;
            return;
        }
        double earliest = deadline(first % SIDE, first / SIDE);
        double x = Math.clamp(east ? earliest : -earliest, .55, SIDE - .55);
        target = new Vec3d(progress.origin.getX() + x, progress.origin.getY(), center);
    }

    private Item material(int cell) { return progress.sheet.blocks()[cell].asItem(); }
    Item firstItem() { return material(first); }
    boolean exploring() { return first >= 0 && progress.pixels[first] == UNKNOWN; }

    void visitMaterials(Consumer<Item> visitor) {
        for (int i : order) if (progress.pixels[i] != UNKNOWN && needed(i, repairing)) visitor.accept(material(i));
    }

    // Keep the full demand intact, even when there is only room for part of this pass.
    boolean selectAvailable(Predicate<Item> has) {
        for (int i : order) {
            if (progress.pixels[i] == UNKNOWN || !needed(i, repairing) || !has.test(material(i))) continue;
            select(i);
            return true;
        }
        return false;
    }

    Map<Item, Integer> demand(boolean repair) {
        update(repair);
        return demand;
    }

    Map<Item, Integer> toKeep(boolean repair) {
        update(repair);
        if (unobserved.isEmpty()) return demand;
        var keep = new IdentityHashMap<>(demand);
        unobserved.forEach((item, count) -> keep.merge(item, count, Integer::sum));
        return keep;
    }
}
