package dev.yachiyoc.module.impl.tools.mapart;

import baritone.api.BaritoneAPI;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.calc.AStarPathFinder;
import baritone.pathing.movement.CalculationContext;
import baritone.utils.pathing.Favoring;
import dev.yachiyoc.platform.Debug;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Optional Baritone planner only. The executor would install its own input and look behavior. */
final class MapDetour {
    static CompletableFuture<List<BlockPos>> find(BlockPos start, BlockPos target) {
        try {
            var bot = BaritoneAPI.getProvider().getPrimaryBaritone();
            var context = new CalculationContext(bot, true);
            var search = new AStarPathFinder(new BetterBlockPos(start), start.getX(), start.getY(), start.getZ(),
                    new GoalBlock(target), new Favoring(bot.getPlayerContext(), null, context), context);
            return CompletableFuture.supplyAsync(() -> search.calculate(100, 250).getPath()
                    .map(path -> path.positions().stream().map(p -> new BlockPos(p.x, target.getY(), p.z)).toList())
                    .orElse(List.of())).exceptionally(error -> {
                Debug.logThrottled("map_art", 5000, "Detour failed: %s", error);
                return List.of();
            });
        } catch (LinkageError | RuntimeException e) {
            Debug.logThrottled("map_art", 5000, "Detour unavailable: %s", e);
            return CompletableFuture.completedFuture(List.of());
        }
    }
}
