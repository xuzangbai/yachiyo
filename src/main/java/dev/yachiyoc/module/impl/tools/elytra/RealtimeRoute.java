package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.module.impl.tools.elytra.ShipRoute.Point;
import dev.yachiyoc.module.impl.tools.structure.StructureResult;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/** Finish the whole route from one range search before spending another calculation. */
final class RealtimeRoute {
    record Batch(UUID archive, Point origin, List<Point> route, int next, Point head, Point center) {
        Batch {
            // Older journals only have the current center and optional locked bow.
            route = route == null ? List.of(center) : List.copyOf(route);
            center = route.get(next);
        }
        Batch(UUID archive, Point origin, List<Point> route) {
            this(archive,origin,route,0,null,null);
        }
        Batch withHead(Point bow) { return new Batch(archive,origin,route,next,bow,null); }
        Batch advance() {
            return next+1 < route.size() ? new Batch(archive,origin,route,next+1,null,null) : null;
        }
    }
    enum Status { WAITING, READY, EMPTY, LIMIT }

    private final ExpeditionLog.Trip trip;
    private final Supplier<UUID> archive;
    private final BiFunction<BlockPos, Integer, CompletableFuture<List<StructureResult>>> find;
    private CompletableFuture<List<StructureResult>> request;
    private CompletableFuture<List<Point>> planning;
    private UUID requestArchive;
    private Point origin;
    private ShipRoute.Algorithm method;
    private int radius, calculations;

    RealtimeRoute(ExpeditionLog.Trip trip, Supplier<UUID> archive,
                  BiFunction<BlockPos, Integer, CompletableFuture<List<StructureResult>>> find) {
        this.trip = trip;
        this.archive = archive;
        this.find = find;
    }

    int calculations() { return calculations; }
    int radius() { return radius; }

    // Poll only from the client tick. Finder may need that same thread to export waypoints.
    Status poll(BlockPos position, int searchRadius, ShipRoute.Algorithm algorithm, int limit) {
        if (request == null && planning == null) {
            requestArchive = archive.get();
            if (trip.live != null && !requestArchive.equals(trip.live.archive())) trip.live = null;
            while (trip.live != null && trip.handledShip(trip.live.center())) trip.live = trip.live.advance();
            if (trip.live != null) return Status.READY;
            if (limit > 0 && calculations >= limit) return Status.LIMIT;

            origin = new Point(position.getX(),position.getY(),position.getZ());
            radius = searchRadius;
            method = algorithm;
            request = find.apply(position.toImmutable(),radius);
            calculations++;
        }
        if (request != null) {
            if (!request.isDone()) return Status.WAITING;
            var results = request.getNow(List.of());
            request = null;
            if (!requestArchive.equals(archive.get())) return Status.WAITING;
            var ships = ShipRoute.fromStructures(results);
            // Range searches include prior results. Filter on the client thread, then
            // hand only the snapshot to the route optimizer, never the live journal.
            ships.removeIf(trip::handledShip);
            if (ships.isEmpty()) return Status.EMPTY;
            Point start = origin;
            var selected = method;
            planning = CompletableFuture.supplyAsync(() -> ShipRoute.plan(start,ships,selected));
        }
        if (!planning.isDone()) return Status.WAITING;
        var route = planning.getNow(List.of());
        planning = null;
        if (!requestArchive.equals(archive.get())) return Status.WAITING;
        trip.live = new Batch(requestArchive,origin,route);
        return Status.READY;
    }

    void finish() {
        trip.visited.add(trip.live.center().column());
        trip.live = trip.live.advance();
    }

    void cancel() {
        if (request != null) request.cancel(false);
        if (planning != null) planning.cancel(false);
        request = null;
        planning = null;
    }
}
