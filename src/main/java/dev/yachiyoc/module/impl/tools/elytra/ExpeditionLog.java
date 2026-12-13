package dev.yachiyoc.module.impl.tools.elytra;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class ExpeditionLog {
    private static final Gson JSON = new Gson();
    record Placed(String kind, int x, int y, int z, String item, int before, String name) {}
    enum Clear { ROUTE, QUEUE, STOPS, HEADS, ALL }
    static final class Trip {
        // All routes saved before the source selector came from Xaero.
        ShipRoute.Source routeSource = ShipRoute.Source.XAERO;
        List<ShipRoute.Point> route = List.of();
        ShipRoute.Point origin;
        int next;
        // Switching modes must preserve both the manual itinerary and the current batch.
        RealtimeRoute.Batch live;
        Placed placed;
        // Null identifies legacy journals that only stored the route cursor.
        Set<Long> visited;
        Set<ShipRoute.Point> completedHeads = new LinkedHashSet<>();
        // Only a deliberately replanned revisit has its own deduplication set.
        Set<ShipRoute.Point> revisitHeads;
        Set<ShipRoute.Point> pendingHeads = new LinkedHashSet<>();
        ShipRoute.Point activeHead;
        // Keep the orientation after the bow block has been collected or its chunk unloaded.
        private Map<Long,Direction> sternDirections = new HashMap<>();
        private transient Set<ShipRoute.Point> handledStops;

        void plan(List<ShipRoute.Point> points, ShipRoute.Point start, boolean revisit, ShipRoute.Source source) {
            routeSource = source;
            route = points;
            origin = start;
            next = 0;
            pendingHeads.clear();
            activeHead = null;
            revisitHeads = revisit ? new LinkedHashSet<>() : null;
            handledStops = null;
        }

        Set<ShipRoute.Point> excludedHeads() {
            return revisitHeads == null ? completedHeads : revisitHeads;
        }

        Direction recordedStern(BlockPos head) {
            return sternDirections.get(head.asLong());
        }

        boolean handledShip(ShipRoute.Point center) {
            if (visited.contains(center.column())) return true;
            for (var stern : Direction.Type.HORIZONTAL) {
                var head = ShipRoute.shipHead(center,stern);
                if (!completedHeads.contains(head)) continue;
                var recorded = sternDirections.get(BlockPos.asLong(head.x(),head.y(),head.z()));
                if (recorded == null || recorded == stern) return true;
            }
            return false;
        }

        void recordHead(ShipRoute.Point head) {
            recordHead(head,null);
        }

        void recordHead(ShipRoute.Point head, Direction stern) {
            pendingHeads.remove(head);
            if (head.equals(activeHead)) activeHead = null;
            completedHeads.add(head);
            if (revisitHeads != null) revisitHeads.add(head);
            if (stern != null) {
                sternDirections.put(BlockPos.asLong(head.x(),head.y(),head.z()),stern);
                var center=ShipRoute.shipCenter(head,stern);
                if (route.contains(center)) visited.add(center.column());
            }
            if (route.contains(head)) visited.add(head.column());
            handledStops = null;
        }

        boolean enqueue(Collection<ShipRoute.Point> found) {
            boolean changed = false;
            for (var p : found) if (!excludedHeads().contains(p)) changed |= pendingHeads.add(p);
            return changed;
        }

        ShipRoute.Point selectHead(ShipRoute.Point origin) {
            if (activeHead == null) {
                activeHead = pendingHeads.stream().min(Comparator.comparingDouble(p -> {
                    double dx = (double)p.x()-origin.x(), dy = (double)p.y()-origin.y(), dz = (double)p.z()-origin.z();
                    return dx*dx + dy*dy + dz*dz;
                })).orElse(null);
            }
            return activeHead;
        }

        boolean advanceIfEmpty() {
            if (!pendingHeads.isEmpty() || activeHead != null) return false;
            visited.add(route.get(next).column());
            next++;
            skipHandledStops();
            return true;
        }

        boolean skipHandledStops() {
            if (activeHead!=null || !pendingHeads.isEmpty() || route==null || next<0 || next>=route.size()) return false;
            if (handledStops==null) handledStops=handledWaypoints();
            int before=next;
            while (next<route.size() && handledStops.contains(route.get(next))) {
                visited.add(route.get(next).column());
                next++;
            }
            return next!=before;
        }

        private Set<ShipRoute.Point> handledWaypoints() {
            var stops=new HashSet<>(route);
            var handled=new HashSet<>(excludedHeads()); // A waypoint may mark the bow itself.
            for (var head:excludedHeads()) {
                Direction stern=sternDirections.get(BlockPos.asLong(head.x(),head.y(),head.z()));
                var center=stern!=null ? ShipRoute.shipCenter(head,stern) : legacyCenter(head,stops);
                if (center!=null) handled.add(center);
            }
            return handled;
        }

        private static ShipRoute.Point legacyCenter(ShipRoute.Point head, Set<ShipRoute.Point> stops) {
            // Older journals have only bow positions. Do not guess between two
            // waypoints that both fit a possible rotation of the vanilla ship.
            ShipRoute.Point match=null;
            for (Direction dir:Direction.Type.HORIZONTAL) {
                var center=ShipRoute.shipCenter(head,dir);
                if (stops.contains(center)) {
                    if (match!=null) return null;
                    match=center;
                }
            }
            return match;
        }
    }
    private final Path file;
    private Map<String, Trip> worlds;

    ExpeditionLog(Path config) { file = config.resolve("yachiyoc-elytra.json"); }

    Path file() { return file; }

    Trip trip(String world) throws IOException {
        if (worlds == null) {
            if (!Files.exists(file)) worlds = new LinkedHashMap<>();
            else {
                try (var reader = Files.newBufferedReader(file)) {
                    worlds = JSON.fromJson(reader, new TypeToken<Map<String, Trip>>() {}.getType());
                    if (worlds == null) throw new IOException("Empty route data");
                }
            }
        }
        var trip = worlds.computeIfAbsent(world, ignored -> new Trip());
        if (trip.visited == null) {
            trip.visited = new LinkedHashSet<>();
            if (trip.route != null) for (int i = 0; i < Math.min(trip.next,trip.route.size()); i++)
                trip.visited.add(trip.route.get(i).column());
        }
        if (trip.completedHeads == null) trip.completedHeads = new LinkedHashSet<>();
        if (trip.pendingHeads == null) trip.pendingHeads = new LinkedHashSet<>();
        if (trip.activeHead != null) trip.pendingHeads.add(trip.activeHead);
        trip.pendingHeads.removeAll(trip.excludedHeads());
        if (!trip.pendingHeads.contains(trip.activeHead)) trip.activeHead = null;
        return trip;
    }

    // Only on enable. Dropping the batch must not mark its remaining ships as visited.
    void prepareRealtime(Trip trip, boolean replan) throws IOException {
        if (!replan || trip.live == null) return;
        var previous = trip.live;
        trip.live = null;
        try { save(); }
        catch (IOException | RuntimeException e) {
            trip.live = previous;
            throw e;
        }
    }

    Trip replan(String world, List<ShipRoute.Point> points, ShipRoute.Point start, boolean revisit,
                ShipRoute.Source source) throws IOException {
        Trip previous = trip(world);
        Trip updated = JSON.fromJson(JSON.toJsonTree(previous),Trip.class);
        updated.plan(points,start,revisit,source);
        return replace(world,previous,updated);
    }

    Trip clear(String world, Clear what) throws IOException {
        Trip previous = trip(world);
        if (what == Clear.ALL) return replace(world,previous,null);
        Trip updated = JSON.fromJson(JSON.toJsonTree(previous),Trip.class);
        switch (what) {
            case ROUTE -> {
                updated.plan(List.of(),null,false,updated.routeSource);
                updated.live = null;
            }
            case QUEUE -> {
                updated.pendingHeads.clear();
                updated.activeHead = null;
                if (updated.live != null) updated.live = updated.live.withHead(null);
            }
            case STOPS -> updated.visited.clear();
            case HEADS -> {
                updated.completedHeads.clear();
                if (updated.revisitHeads != null) updated.revisitHeads.clear();
                updated.sternDirections.clear();
            }
        }
        return replace(world,previous,updated);
    }

    // Keep the live preview and cached journal intact if the atomic save fails.
    private Trip replace(String world, Trip previous, Trip updated) throws IOException {
        if (updated == null) worlds.remove(world);
        else worlds.put(world,updated);
        try { save(); }
        catch (IOException | RuntimeException e) {
            worlds.put(world,previous);
            throw e;
        }
        return trip(world);
    }

    void save() throws IOException {
        Path tmp = Files.createTempFile(file.getParent(), "yachiyo-elytra-", ".tmp");
        try {
            Files.writeString(tmp, JSON.toJson(worlds));
            try { Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }
}
