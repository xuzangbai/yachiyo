package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.module.impl.tools.elytra.ShipRoute.Point;
import dev.yachiyoc.module.impl.tools.structure.StructureResult;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** One search and one destination at a time. The quota belongs to this activation. */
final class RealtimeRoute {
    record Leg(UUID archive, Point origin, Point center, Point head) {
        Leg withHead(Point bow) { return new Leg(archive,origin,center,bow); }
    }
    enum Status { WAITING, READY, EMPTY, LIMIT }

    private final ExpeditionLog.Trip trip;
    private final Supplier<UUID> archive;
    private final Function<BlockPos, CompletableFuture<List<StructureResult>>> find;
    private CompletableFuture<List<StructureResult>> request;
    private UUID requestArchive;
    private BlockPos origin;
    private final IntSupplier limit;
    private int completed;

    RealtimeRoute(ExpeditionLog.Trip trip, IntSupplier limit, Supplier<UUID> archive,
                  Function<BlockPos, CompletableFuture<List<StructureResult>>> find) {
        this.trip = trip;
        this.limit = limit;
        this.archive = archive;
        this.find = find;
    }

    int completed() { return completed; }

    // Poll only from the client tick. Finder may need that same thread to export waypoints.
    Status poll(BlockPos position) {
        int max = limit.getAsInt();
        if (max > 0 && completed >= max) return Status.LIMIT;
        if (request == null) {
            requestArchive = archive.get();
            if (trip.live != null) {
                if (requestArchive.equals(trip.live.archive()) && !trip.handledShip(trip.live.center())) return Status.READY;
                trip.live = null;
            }
            origin = position.toImmutable();
            request = find.apply(origin);
        }
        if (!request.isDone()) return Status.WAITING;
        if (!requestArchive.equals(archive.get())) {
            request = null;
            return Status.WAITING;
        }
        return accept();
    }

    private Status accept() {
        var results = request.getNow(List.of());
        request = null;
        var ships = ShipRoute.fromStructures(results);
        if (ships.isEmpty()) return Status.EMPTY;
        Point center = ships.getFirst();
        // A manually visited ship may be new to Finder, especially after a cache reset.
        if (trip.handledShip(center)) return Status.WAITING;
        trip.live = new Leg(requestArchive,new Point(origin.getX(),origin.getY(),origin.getZ()),center,null);
        return Status.READY;
    }

    void finish() {
        trip.visited.add(trip.live.center().column());
        trip.live = null;
        completed++;
    }

    boolean cancel() {
        if (request == null) return false;
        // A result committed between client ticks has already entered Finder's cache.
        // Preserve it for resumption without starting a flight while disabled.
        if (!request.cancel(false) && !request.isCompletedExceptionally()) return accept() == Status.READY;
        request = null;
        return false;
    }
}
