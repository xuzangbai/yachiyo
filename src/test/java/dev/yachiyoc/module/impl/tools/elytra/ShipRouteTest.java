package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.item.RocketBoostTimer;
import dev.yachiyoc.module.impl.tools.elytra.RealtimeRoute.Status;
import dev.yachiyoc.module.impl.tools.elytra.ShipRoute.Algorithm;
import dev.yachiyoc.module.impl.tools.elytra.ShipRoute.Point;
import dev.yachiyoc.module.impl.tools.elytra.ShipRoute.Source;
import dev.yachiyoc.module.impl.tools.structure.StructureResult;
import dev.yachiyoc.module.impl.tools.structure.StructureResult.Position;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

public final class ShipRouteTest {
    public static void main(String[] args) throws Exception {
        checkLanding();
        checkRocketInterval();
        checkContainerFooting();
        Path temp = Files.createTempDirectory("xaero-route-test");
        Path file = temp.resolve("waypoints.txt");
        Path journal = temp.resolve("yachiyoc-elytra.json");
        try {
            List<String> lines = new ArrayList<>();
            for (int x : new int[]{10,-12,20,-22,30,-32,40,-42,50,-52})
                lines.add("waypoint:ship:S:" + x + ":81:0:1:false:0");
            lines.add("waypoint:duplicate:D:10:88:0:1:false:0");
            lines.add("waypoint:gui.xaero_deathpoint:D:240:80:120:0:false:1");
            lines.add("waypoint:disabled:D:241:80:121:0:true:0");
            lines.add("waypoint:bad:B:x:81:0:1:false:0");
            Files.write(file, lines);
            var stops = ShipRoute.read(temp);
            if (stops.size() != 10) throw new AssertionError("Xaero import");
            var start = new ShipRoute.Point(0,81,0);
            var nearest = ShipRoute.plan(start,stops,ShipRoute.Algorithm.NEAREST);
            var balanced = ShipRoute.plan(start,stops,ShipRoute.Algorithm.BALANCED);
            for (var algorithm : ShipRoute.Algorithm.values()) {
                var route = ShipRoute.plan(start,stops,algorithm);
                if (route.size() != stops.size() || !new HashSet<>(route).containsAll(stops))
                    throw new AssertionError("lost or repeated stop: " + algorithm);
            }
            double oldMax = longest(start,nearest), newMax = longest(start,balanced);
            if (newMax > 22 || oldMax < 60) throw new AssertionError("longest leg " + oldMax + " -> " + newMax);
            System.out.println("Xaero import passed; longest leg " + oldMax + " -> " + newMax);
            Files.writeString(journal,"{\"world\":{\"route\":[{\"x\":10,\"y\":81,\"z\":0}],\"next\":1}}");
            var log = new ExpeditionLog(temp);
            var trip = log.trip("world");
            if (trip.routeSource != Source.XAERO) throw new AssertionError("Legacy routes came from Xaero");
            if (!trip.visited.contains(new ShipRoute.Point(10,81,0).column()) || !log.trip("other").visited.isEmpty())
                throw new AssertionError("completed stops must survive migration and be world-specific");
            if (!trip.excludedHeads().isEmpty()) throw new AssertionError("legacy stops are not head coordinates");
            var first = new ShipRoute.Point(-123456,82,345678);
            var second = new ShipRoute.Point(first.x(),83,first.z());
            trip.recordHead(first);
            trip.recordHead(first);
            trip.plan(balanced,start,false,Source.XAERO);
            log.save();
            log = new ExpeditionLog(temp);
            trip = log.trip("world");
            if (trip.visited.size() != 1 || !trip.excludedHeads().equals(Set.of(first)))
                throw new AssertionError("restart or replanning lost completed stops or heads");
            if (!log.trip("other").excludedHeads().isEmpty())
                throw new AssertionError("head history leaked across worlds");
            trip.plan(balanced,start,true,Source.XAERO);
            if (!trip.excludedHeads().isEmpty()) throw new AssertionError("explicit revisit should allow old heads");
            trip.recordHead(second);
            log.save();
            log = new ExpeditionLog(temp);
            trip = log.trip("world");
            if (!trip.excludedHeads().equals(Set.of(second)))
                throw new AssertionError("restart lost current revisit progress");
            trip.plan(balanced,start,false,Source.XAERO);
            log.save();
            if (!new ExpeditionLog(temp).trip("world").excludedHeads().equals(Set.of(first,second)))
                throw new AssertionError("revisit erased history or merged different heights");
            System.out.println("Dragon head history migration, restart, isolation and revisit passed");
            checkStructureRoute(temp);
            checkRealtimeRoute(temp);
            checkRealtimeRetry(temp);
            checkRealtimeResume(temp);
            checkReplanOnEnable(temp);
            checkShipQueue(temp);
            checkCollectedWaypoints(temp);
            checkDataManagement(temp);
        } finally { Files.deleteIfExists(journal); Files.deleteIfExists(file); Files.deleteIfExists(temp); }
    }

    private static void checkStructureRoute(Path temp) throws Exception {
        String end = "minecraft:the_end";
        var city = new Position(40,80,-24);
        var ship = new Position(86,104,-15);
        var other = new Position(-346,91,248);
        var stops = ShipRoute.fromStructures(List.of(
                new StructureResult(end,"minecraft:end_city",2,-2,city,ship,false,List.of()),
                new StructureResult(end,"minecraft:end_ship",2,-2,ship,null,false,List.of()),
                new StructureResult(end,"minecraft:end_ship",-22,15,other,null,false,List.of()),
                new StructureResult(end,"minecraft:end_city",4,9,city,null,false,List.of()),
                new StructureResult("minecraft:overworld","minecraft:end_ship",2,-2,city,null,false,List.of()),
                new StructureResult(end,"minecraft:shipwreck",2,-2,city,null,false,List.of()),
                new StructureResult(end,"minecraft:end_ship",4,9,new Position(86,115,-15),null,false,List.of()),
                new StructureResult(end,"minecraft:end_ship",3,2,new Position(Integer.MIN_VALUE,90,0),null,false,List.of())));
        var first = new ShipRoute.Point(86,104,-15);
        var second = new ShipRoute.Point(-346,91,248);
        if (!stops.equals(List.of(first,second))) throw new AssertionError("Incorrect ship centers: " + stops);
        var log = new ExpeditionLog(temp);
        var trip = log.trip("sources");
        trip.plan(List.of(first),first,false,Source.XAERO);
        trip.advanceIfEmpty();
        stops.removeIf(p -> trip.visited.contains(p.column()));
        log.replan("sources",ShipRoute.plan(first,stops,ShipRoute.Algorithm.BALANCED),first,false,Source.STRUCTURE_JSON);
        var restored = new ExpeditionLog(temp).trip("sources");
        if (restored.routeSource != Source.STRUCTURE_JSON || !restored.route.equals(List.of(second))
                || !restored.visited.contains(first.column()))
            throw new AssertionError("Source change lost progress or restored the previous route");
        System.out.println("Structure finder ship centers, deduplication, shared visits and route source reload passed");
    }

    private static List<StructureResult> ships(Point... points) {
        return Arrays.stream(points).map(p -> new StructureResult("minecraft:the_end","minecraft:end_ship",
                p.x() >> 4,p.z() >> 4,new Position(p.x(),p.y(),p.z()),null,false,List.of())).toList();
    }

    private static Status pollBatch(RealtimeRoute route, BlockPos pos, int radius, Algorithm method, int limit)
            throws InterruptedException {
        long deadline = System.nanoTime()+5_000_000_000L;
        Status status;
        while ((status = route.poll(pos,radius,method,limit)) == Status.WAITING) {
            if (System.nanoTime()-deadline >= 0) throw new AssertionError("Timed out waiting for a real-time batch");
            Thread.sleep(1);
        }
        return status;
    }

    private static void checkRealtimeRoute(Path temp) throws Exception {
        var archive = UUID.randomUUID();
        var start = new BlockPos(0,90,0);
        var arrival = new BlockPos(-25,90,0);
        var visited = new Point(30,95,40);
        var old = new Point(-146,112,-85);
        // The same layout gives different orders under nearest-neighbor and balanced planning.
        var first = List.of(new Point(10,90,0),new Point(-12,90,0),new Point(20,90,0),new Point(-22,90,0));
        var second = first.stream().map(p -> new Point(p.x()-25,p.y(),p.z())).toList();
        for (int limit : List.of(1,2)) {
            var trip = new ExpeditionLog(temp).trip("realtime");
            trip.visited.add(visited.column());
            trip.recordHead(new Point(-160,108,-85),Direction.EAST);
            var delayed = new CompletableFuture<List<StructureResult>>();
            var calls = new ArrayList<BlockPos>();
            var radii = new ArrayList<Integer>();
            var route = new RealtimeRoute(trip,() -> archive,(pos,radius) -> {
                calls.add(pos);
                radii.add(radius);
                if (calls.size()==1) return delayed;
                return CompletableFuture.completedFuture(ships(first.getFirst(),second.get(0),second.get(1),
                        second.get(2),second.get(3)));
            });
            if (route.poll(start,256,Algorithm.NEAREST,limit) != Status.WAITING
                    || route.poll(arrival,512,Algorithm.BALANCED,limit) != Status.WAITING
                    || route.calculations()!=1 || calls.size()!=1 || trip.live!=null)
                throw new AssertionError("A pending search must count once and keep its original parameters");
            delayed.complete(ships(visited,old,first.get(0),first.get(1),first.get(2),first.get(3),first.get(0)));
            for (int batch=1; batch<=limit; batch++) {
                var origin = new Point(batch==1 ? 0 : -25,90,0);
                var expected = batch==1 ? ShipRoute.plan(origin,first,Algorithm.NEAREST)
                        : ShipRoute.plan(origin,second,Algorithm.BALANCED);
                for (int i=0; i<expected.size(); i++) {
                    if (pollBatch(route,arrival,512,Algorithm.BALANCED,limit)!=Status.READY
                            || calls.size()!=batch || route.calculations()!=batch || trip.live.next()!=i
                            || !origin.equals(trip.live.origin()) || !expected.equals(trip.live.route())
                            || !expected.get(i).equals(trip.live.center()))
                        throw new AssertionError("Wrong real-time route or quota at batch " + batch + ", stop " + i);
                    route.finish();
                    if (!trip.visited.contains(expected.get(i).column())) throw new AssertionError("Lost visited ship");
                }
            }
            if (pollBatch(route,arrival,512,Algorithm.BALANCED,limit)!=Status.LIMIT || trip.live!=null
                    || !calls.equals(List.of(start,arrival).subList(0,limit))
                    || !radii.equals(List.of(256,512).subList(0,limit)))
                throw new AssertionError("Each allowed range search must run exactly once and finish all its ships");
        }

        var trip = new ExpeditionLog(temp).trip("realtime-cancel");
        var pending = new CompletableFuture<List<StructureResult>>();
        var interrupted = new RealtimeRoute(trip,() -> archive,(pos,radius) -> pending);
        if (interrupted.poll(start,256,Algorithm.NEAREST,0)!=Status.WAITING)
            throw new AssertionError("Expected an outstanding search");
        interrupted.cancel();
        if (!pending.isCancelled() || trip.live!=null || interrupted.calculations()!=0)
            throw new AssertionError("Did not release the original request");
    }

    private static void checkRealtimeRetry(Path temp) throws Exception {
        var trip = new ExpeditionLog(temp).trip("realtime-retry");
        var archive = UUID.randomUUID();
        var first = new Point(20,90,0);
        var second = new Point(45,90,0);
        var failed = new CompletableFuture<List<StructureResult>>();
        var cancelled = new CompletableFuture<List<StructureResult>>();
        var requests = new ArrayDeque<>(List.of(CompletableFuture.completedFuture(ships(first)),failed,
                cancelled,CompletableFuture.completedFuture(ships(first,second))));
        var route = new RealtimeRoute(trip,() -> archive,(pos,radius) -> requests.remove());
        if (pollBatch(route,BlockPos.ORIGIN,256,Algorithm.NEAREST,2)!=Status.READY)
            throw new AssertionError("Missing first batch");
        route.finish();
        for (var pending : List.of(failed,cancelled)) {
            if (route.poll(BlockPos.ORIGIN,256,Algorithm.NEAREST,2)!=Status.WAITING || route.calculations()!=2)
                throw new AssertionError("A retry should reserve the remaining calculation");
            if (pending==failed) pending.completeExceptionally(new IllegalStateException("search unavailable"));
            else pending.cancel(false);
            try {
                route.poll(BlockPos.ORIGIN,256,Algorithm.NEAREST,2);
                throw new AssertionError("A failed search must report its cause to the module");
            } catch (CompletionException | CancellationException expected) {
                if (route.calculations()!=1 || trip.live!=null || !trip.visited.equals(Set.of(first.column())))
                    throw new AssertionError("Retry lost progress or spent a calculation");
            }
        }
        if (pollBatch(route,BlockPos.ORIGIN,256,Algorithm.NEAREST,2)!=Status.READY
                || !trip.live.route().equals(List.of(second)) || route.calculations()!=2)
            throw new AssertionError("Failed and cancelled searches must allow a replacement batch");
        route.finish();
        if (route.poll(BlockPos.ORIGIN,256,Algorithm.NEAREST,2)!=Status.LIMIT)
            throw new AssertionError("Successful retries must honor the original limit");
    }

    private static void checkRealtimeResume(Path temp) throws Exception {
        var log = new ExpeditionLog(temp);
        var archive = UUID.randomUUID();
        var manual = List.of(new Point(7,95,9),new Point(45,98,-22));
        var origin = new Point(30,110,80);
        var center = new Point(250,91,414);
        var bow = ShipRoute.shipHead(center,Direction.NORTH);
        var batch = List.of(new Point(70,99,113),center,new Point(270,91,502));
        var original = log.trip("live-resume");
        original.live = new RealtimeRoute.Batch(archive,origin,batch);
        var before = new RealtimeRoute(original,() -> archive,(pos,radius) -> {
            throw new AssertionError("Unexpected request while resuming");
        });
        before.finish();
        original.live = original.live.withHead(bow);
        before.cancel();
        var trip = log.replan("live-resume",manual,manual.getFirst(),false,Source.STRUCTURE_JSON);
        trip.advanceIfEmpty();
        trip.enqueue(List.of(manual.getLast()));
        trip.selectHead(manual.getFirst());
        log.save();
        var reopened = new ExpeditionLog(temp);
        var restored = reopened.trip("live-resume");
        reopened.prepareRealtime(restored,false);
        var unlimited = new RealtimeRoute(restored,() -> archive,(pos,radius) -> CompletableFuture.completedFuture(
                ships(new Point(pos.getX()+100,88,50))));
        if (pollBatch(unlimited,BlockPos.ORIGIN,512,Algorithm.NEAREST,0)!=Status.READY
                || !batch.equals(restored.live.route()) || restored.live.next()!=1 || !bow.equals(restored.live.head())
                || !center.equals(restored.live.center()) || unlimited.calculations()!=0)
            throw new AssertionError("Reload discarded the unfinished batch or queried Finder again");
        unlimited.finish();
        if (pollBatch(unlimited,BlockPos.ORIGIN,512,Algorithm.NEAREST,0)!=Status.READY
                || !batch.getLast().equals(restored.live.center()) || restored.live.head()!=null || unlimited.calculations()!=0)
            throw new AssertionError("Lost the next saved stop or reused the preceding bow");
        unlimited.finish();
        for (int i=1; i<=5; i++) {
            if (pollBatch(unlimited,new BlockPos(i*100,90,50),512,Algorithm.CHRISTOFIDES,0)!=Status.READY
                    || unlimited.calculations()!=i)
                throw new AssertionError("Zero must allow calculation " + i);
            unlimited.finish();
        }
        if (pollBatch(unlimited,new BlockPos(500,90,50),512,Algorithm.NEAREST,0)!=Status.EMPTY
                || unlimited.calculations()!=6 || restored.live!=null || !restored.visited.contains(center.column())
                || restored.routeSource!=Source.STRUCTURE_JSON || !restored.route.equals(manual) || restored.next!=1
                || !manual.getLast().equals(restored.activeHead) || !restored.pendingHeads.contains(manual.getLast()))
            throw new AssertionError("An already visited batch must stop without changing the manual itinerary");

        var changed = new ExpeditionLog(temp).trip("live-resume");
        var otherSeed = UUID.randomUUID();
        var corrected = new RealtimeRoute(changed,() -> otherSeed,(pos,radius) -> CompletableFuture.completedFuture(List.of()));
        if (pollBatch(corrected,BlockPos.ORIGIN,512,Algorithm.NEAREST,1)!=Status.EMPTY
                || changed.live!=null || corrected.calculations()!=1)
            throw new AssertionError("An empty search should count once and discard the previous seed's batch");

        var folder = Files.createTempDirectory(temp,"legacy-live");
        var legacy = new ExpeditionLog(folder);
        try {
            Files.writeString(legacy.file(),"""
                    {"legacy":{"live":{"archive":"%s","origin":{"x":30,"y":110,"z":80},
                    "center":{"x":250,"y":91,"z":414},"head":{"x":250,"y":87,"z":428}}}}
                    """.formatted(archive));
            var loaded = legacy.trip("legacy").live;
            if (!new RealtimeRoute.Batch(archive,origin,List.of(center)).withHead(bow).equals(loaded))
                throw new AssertionError("Old single-ship journals must resume as one-stop batches");
        } finally { Files.deleteIfExists(legacy.file()); Files.deleteIfExists(folder); }
        System.out.println("Real-time batches, calculation limits, cancellation, resume and manual route coexistence passed");
    }

    private static void checkReplanOnEnable(Path temp) throws Exception {
        var archive = UUID.randomUUID();
        var log = new ExpeditionLog(temp);
        var trip = log.trip("replan-on-enable");
        var visited = new Point(10000,90,10000);
        var pending = new Point(10200,90,10000);
        var bow = ShipRoute.shipHead(pending,Direction.EAST);
        var local = new Point(50100,90,50000);
        trip.plan(List.of(bow),visited,false,Source.XAERO);
        trip.enqueue(List.of(bow));
        trip.selectHead(visited);
        trip.visited.add(visited.column());
        trip.live = new RealtimeRoute.Batch(archive,visited,List.of(pending)).withHead(bow);
        log.save();

        log.prepareRealtime(trip,true);
        var saved = new ExpeditionLog(temp).trip("replan-on-enable");
        if (trip.live!=null || saved.live!=null || !saved.visited.equals(Set.of(visited.column()))
                || saved.handledShip(pending) || !saved.route.equals(List.of(bow)) || !bow.equals(saved.activeHead))
            throw new AssertionError("Replanning must discard only the saved real-time batch and its bow lock");

        var far = new BlockPos(50000,100,50000);
        var nearby = new BlockPos(11000,100,10000);
        for (var start : List.of(far,nearby)) {
            var route = new RealtimeRoute(trip,() -> archive,(position,radius) -> {
                if (!position.equals(start) || radius!=2000) throw new AssertionError("Wrong search area after restart");
                return CompletableFuture.completedFuture(start.equals(far) ? ships(local) : ships(visited,pending));
            });
            var expected = start.equals(far) ? local : pending;
            if (pollBatch(route,start,2000,Algorithm.NEAREST,1)!=Status.READY || route.calculations()!=1
                    || !trip.live.route().equals(List.of(expected)) || trip.live.head()!=null)
                throw new AssertionError("Replanning must allow unvisited ships only from the new search");
            log.prepareRealtime(trip,true);
        }
        System.out.println("Real-time replan on enable, distant restart and nearby rediscovery passed");
    }

    private static void checkDataManagement(Path temp) throws Exception {
        var log = new ExpeditionLog(temp);
        var trip = log.trip("manage");
        var first = new ShipRoute.Point(1,80,2);
        var second = new ShipRoute.Point(30,90,40);
        var box = new ExpeditionLog.Placed("CARGO",3,80,4,"minecraft:shulker_box",1,"cargo");
        trip.plan(List.of(first,second),first,true,Source.XAERO);
        trip.advanceIfEmpty();
        trip.recordHead(first);
        trip.enqueue(List.of(second));
        trip.selectHead(first);
        trip.placed = box;
        log.trip("neighbor").recordHead(second);
        log.save();

        log.clear("manage",ExpeditionLog.Clear.STOPS);
        log = new ExpeditionLog(temp);
        trip = log.trip("manage");
        if (!trip.visited.isEmpty() || trip.next!=1 || !trip.completedHeads.contains(first))
            throw new AssertionError("legacy migration restored cleared history or changed progress");
        trip = log.clear("manage",ExpeditionLog.Clear.HEADS);
        if (!trip.completedHeads.isEmpty() || !trip.excludedHeads().isEmpty() || !second.equals(trip.activeHead))
            throw new AssertionError("head reset must clear both histories and keep the queue");
        trip = log.clear("manage",ExpeditionLog.Clear.QUEUE);
        if (!trip.pendingHeads.isEmpty() || trip.activeHead!=null || trip.next!=1)
            throw new AssertionError("queue reset changed progress or kept the lock");
        trip.recordHead(first);
        trip.enqueue(List.of(second));
        trip.selectHead(first);
        log.clear("manage",ExpeditionLog.Clear.ROUTE);
        log = new ExpeditionLog(temp);
        trip = log.trip("manage");
        if (!trip.route.isEmpty() || trip.next!=0 || trip.origin!=null || trip.activeHead!=null
                || !trip.pendingHeads.isEmpty() || !trip.completedHeads.contains(first) || !box.equals(trip.placed))
            throw new AssertionError("route reset must keep history and container recovery");
        log.clear("manage",ExpeditionLog.Clear.ALL);
        log = new ExpeditionLog(temp);
        trip = log.trip("manage");
        if (trip.placed!=null || !trip.completedHeads.isEmpty() || !log.trip("neighbor").completedHeads.contains(second))
            throw new AssertionError("full reset must only remove the selected world");
        var unavailable = new ExpeditionLog(temp.resolve("missing-directory"));
        unavailable.trip("manage").recordHead(first);
        var previous = unavailable.trip("manage");
        previous.plan(List.of(first),first,true,Source.XAERO);
        previous.enqueue(List.of(second));
        previous.selectHead(first);
        var savedBatch = new RealtimeRoute.Batch(UUID.randomUUID(),first,List.of(second));
        previous.live = savedBatch;
        try {
            unavailable.prepareRealtime(previous,true);
            throw new AssertionError("Discarding a batch in a missing directory unexpectedly succeeded");
        } catch (java.io.IOException expected) {
            if (previous.live!=savedBatch) throw new AssertionError("Failed save lost the real-time batch");
        }
        try {
            unavailable.replan("manage",List.of(second),first,false,Source.STRUCTURE_JSON);
            throw new AssertionError("Replanning in a missing directory unexpectedly succeeded");
        } catch (java.io.IOException expected) {
            if (unavailable.trip("manage") != previous || previous.routeSource != Source.XAERO
                    || !previous.route.equals(List.of(first)) || !second.equals(previous.activeHead))
                throw new AssertionError("Failed source change replaced the saved trip or dropped the active ship");
        }
        try {
            unavailable.clear("manage",ExpeditionLog.Clear.HEADS);
            throw new AssertionError("save in missing directory unexpectedly succeeded");
        } catch (java.io.IOException expected) {
            if (!unavailable.trip("manage").completedHeads.contains(first))
                throw new AssertionError("failed save changed cached history");
        }
        System.out.println("Scoped data clearing, recovery preservation and reload passed");
    }

    private static void checkShipQueue(Path temp) throws Exception {
        var log = new ExpeditionLog(temp);
        var trip = log.trip("queue");
        var stop = new ShipRoute.Point(0,80,0);
        var first = new ShipRoute.Point(5,80,0);
        var far = new ShipRoute.Point(-60,80,0);
        var near = new ShipRoute.Point(12,80,0);
        trip.plan(List.of(stop),stop,false,Source.XAERO);
        trip.enqueue(List.of(far,first,first));
        if (!first.equals(trip.selectHead(stop))) throw new AssertionError("first ship should follow waypoint");
        trip.enqueue(List.of(near));
        if (!first.equals(trip.selectHead(near)) || trip.pendingHeads.size()!=3)
            throw new AssertionError("new discovery switched target or duplicated a ship");
        log.save();
        log = new ExpeditionLog(temp);
        trip = log.trip("queue");
        if (!first.equals(trip.activeHead) || trip.pendingHeads.size()!=3 || !log.trip("other").pendingHeads.isEmpty())
            throw new AssertionError("queue or lock did not survive restart in the correct world");
        trip.recordHead(first);
        if (trip.enqueue(List.of(first,near)) || trip.advanceIfEmpty() || !near.equals(trip.selectHead(first)))
            throw new AssertionError("skipping one ship must preserve the waypoint and choose the nearest remaining ship");
        trip.recordHead(near);
        log.save();
        trip = new ExpeditionLog(temp).trip("queue");
        if (!far.equals(trip.selectHead(near)) || trip.next!=0 || !trip.visited.isEmpty())
            throw new AssertionError("lost remaining ship or advanced waypoint early");
        trip.recordHead(far);
        if (!trip.advanceIfEmpty() || trip.next!=1 || !trip.visited.contains(stop.column()))
            throw new AssertionError("last ship must finish the waypoint");
        trip.plan(List.of(stop),stop,true,Source.XAERO);
        trip.enqueue(List.of(first,far));
        trip.selectHead(stop);
        trip.plan(List.of(stop),stop,false,Source.XAERO);
        if (trip.activeHead!=null || !trip.pendingHeads.isEmpty() || trip.enqueue(List.of(first,far)))
            throw new AssertionError("new route inherited stale queue or lost history");
        System.out.println("Ship queue ordering, locking, restart, deduplication and waypoint completion passed");
    }

    private static void checkCollectedWaypoints(Path temp) throws Exception {
        var log = new ExpeditionLog(temp);
        var trip = log.trip("direct");
        var start = new ShipRoute.Point(10,100,-12);
        var northBow = new ShipRoute.Point(-60,104,164);
        var northCenter = new ShipRoute.Point(-60,108,150);
        var eastBow = new ShipRoute.Point(-160,108,-85);
        var eastCenter = new ShipRoute.Point(-146,112,-85);
        var other = new ShipRoute.Point(eastCenter.x()+1,eastCenter.y(),eastCenter.z());
        var stops = List.of(start,northCenter,other,eastCenter);
        trip.plan(stops,start,false,Source.XAERO);
        trip.enqueue(List.of(northBow,eastBow));
        trip.recordHead(northBow,Direction.NORTH);
        if (trip.advanceIfEmpty() || trip.next!=0) throw new AssertionError("Abandoned the remaining ship");
        trip.recordHead(eastBow,Direction.EAST);
        log.save();
        trip = new ExpeditionLog(temp).trip("direct");
        if (!trip.advanceIfEmpty() || trip.next!=2 || !trip.visited.contains(northCenter.column()))
            throw new AssertionError("Flew back to the ship already collected at the next waypoint");
        if (!trip.advanceIfEmpty() || trip.next!=stops.size() || !trip.visited.contains(eastCenter.column()))
            throw new AssertionError("Failed to skip the nonconsecutive ship at the end of the route");
        trip.plan(stops,start,true,Source.XAERO);
        trip.advanceIfEmpty();
        if (trip.next!=1) throw new AssertionError("Old ship history blocked an explicit revisit");
        trip.recordHead(northBow,Direction.NORTH);
        if (!trip.skipHandledStops() || trip.next!=2) throw new AssertionError("Lost progress inside this revisit");

        var westCenter = new ShipRoute.Point(eastBow.x()-14,eastBow.y()+4,eastBow.z());
        trip.plan(List.of(eastCenter,westCenter),start,false,Source.XAERO);
        if (!trip.skipHandledStops() || trip.next!=1) throw new AssertionError("Ignored recorded ship orientation");

        // An older journal has bow coordinates but no facing. Resolve only exact,
        // unambiguous template matches; an adjacent ship or a different Y stays on the route.
        trip = log.trip("old-queue");
        trip.plan(List.of(start,northCenter,eastCenter,westCenter),start,false,Source.XAERO);
        trip.recordHead(northBow);
        trip.recordHead(eastBow);
        if (!trip.advanceIfEmpty() || trip.next!=2) throw new AssertionError("Ambiguous legacy waypoint was skipped");
        var above = new ShipRoute.Point(northCenter.x(),northCenter.y()+1,northCenter.z());
        trip.plan(List.of(northBow,northCenter,above),start,false,Source.XAERO);
        if (!trip.skipHandledStops() || trip.next!=2) throw new AssertionError("Incorrect bow or height matching");
        trip=log.clear("old-queue",ExpeditionLog.Clear.HEADS);
        trip.plan(List.of(northCenter),start,false,Source.XAERO);
        if (trip.skipHandledStops()) throw new AssertionError("Cleared head history still suppressed a ship");
    }

    private static void checkContainerFooting() {
        BlockPos site = new BlockPos(15,137,-16);
        Set<BlockPos> floor = new HashSet<>();
        for (int x=-1; x<=1; x++) for (int z=-1; z<=1; z++) floor.add(site.add(x,-1,z));
        if (!ShipActions.supportedArea(site,floor::contains)) throw new AssertionError("Safe deck rejected");
        for (BlockPos gap : Set.copyOf(floor)) {
            floor.remove(gap);
            if (ShipActions.supportedArea(site,floor::contains)) throw new AssertionError("Unsafe deck gap " + gap);
            floor.add(gap);
        }
    }

    private static void checkRocketInterval() {
        var timer = new RocketBoostTimer();
        if (!timer.ready(0, 0.5)) throw new AssertionError("The first rocket should fire immediately");

        // Continuous climb requests a boost every tick. Missing or very brief tracking
        // must keep the full burn estimate even when inventory updates are delayed.
        for (int duration = 0; duration <= 3; duration++) {
            for (boolean briefTracking : new boolean[]{false,true}) {
                var delayed = new RocketBoostTimer();
                int period = 10 * (1 + duration) + 12 + 3 + 10; // burn + 125 ms round trip + 0.5 s interval
                for (int tick = 0; tick < period * 3; tick++) {
                    if (briefTracking && tick % period == 2) delayed.observeActive(tick);
                    if (delayed.ready(tick,0.5) != (tick % period == 0))
                        throw new AssertionError("Unexpected launch opportunity at tick " + tick + " for duration " + duration);
                    if (delayed.ready(tick,0.5)) delayed.launched(tick,duration,125);
                }
            }
        }

        timer.launched(0, 2, 150);
        for (int tick = 3; tick < 40; tick++) {
            timer.observeActive(tick);
            if (timer.ready(tick, 0)) throw new AssertionError("A zero interval must still finish the active boost");
        }
        if (!timer.ready(40, 0) || timer.ready(49, 0.5) || !timer.ready(50, 0.5)
                || timer.ready(50, 1) || !timer.ready(60, 1))
            throw new AssertionError("The chosen interval must start at the observed end of the boost");

        // A rocket used manually during the interval starts a new wait when it ends.
        timer.observeActive(48);
        if (timer.ready(58, 0.5) || !timer.ready(59, 0.5))
            throw new AssertionError("An additional boost must postpone the next rocket");

        timer.launched(60,1,0);
        timer.observeActive(61);
        if (timer.ready(66,0) || timer.ready(91,0) || !timer.ready(92,0))
            throw new AssertionError("Zero interval must not allow an early retry after a tracking gap");
        timer.launched(100,1,0);
        timer.observeActive(119);
        if (timer.ready(120,0) || !timer.ready(121,0))
            throw new AssertionError("A one-tick observation gap must respect the minimum burn without waiting 11 extra ticks");
        timer.launched(100,1,0);
        for (int tick = 101; tick <= 120; tick++) timer.observeActive(tick);
        if (!timer.ready(121,0) || timer.ready(130,0.5) || !timer.ready(131,0.5))
            throw new AssertionError("A fully observed short burn should not wait for the longest burn");
        timer.launched(140,1,0);
        for (int tick = 141; tick <= 190; tick++) {
            timer.observeActive(tick);
            if (timer.ready(tick,0)) throw new AssertionError("Live thrust outlasted the fallback");
        }
        if (timer.ready(200,0.5) || !timer.ready(201,0.5))
            throw new AssertionError("Late removal must postpone the next launch");
    }

    private static void checkLanding() {
        BlockPos site = new BlockPos(-12,80,9);
        var lock = ShipLanding.lock(site,20,180);
        if (lock.x != -11.5 || lock.z != 9.5 || lock.y != 100
                || !lock.equals(ShipLanding.lock(site,20,115)) || ShipLanding.lock(site,0,95).y != 95)
            throw new AssertionError("Landing lock must stay centered and follow the selected altitude");
        for (int dy : new int[]{-1,0,1,50,100,101}) {
            BlockPos block = site.up(dy);
            if (ShipLanding.blocked(site,p -> !p.equals(block)) != (dy >= 0 && dy <= 100))
                throw new AssertionError("Landing obstruction at " + dy);
        }
        if (ShipLanding.blocked(site,p -> !p.equals(site.east().up(20))))
            throw new AssertionError("Adjacent columns must not block landing");
    }

    private static double longest(ShipRoute.Point start, List<ShipRoute.Point> route) {
        double max = 0;
        for (var point : route) { max = Math.max(max,start.distance(point)); start = point; }
        return max;
    }
}
