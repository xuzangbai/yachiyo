package dev.yachiyoc.module.impl.tools.elytra;

import java.nio.file.*;
import java.util.*;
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
            if (!trip.visited.contains(new ShipRoute.Point(10,81,0).column()) || !log.trip("other").visited.isEmpty())
                throw new AssertionError("completed stops must survive migration and be world-specific");
            if (!trip.excludedHeads().isEmpty()) throw new AssertionError("legacy stops are not head coordinates");
            var first = new ShipRoute.Point(-123456,82,345678);
            var second = new ShipRoute.Point(first.x(),83,first.z());
            trip.recordHead(first);
            trip.recordHead(first);
            trip.plan(balanced,start,false);
            log.save();
            log = new ExpeditionLog(temp);
            trip = log.trip("world");
            if (trip.visited.size() != 1 || !trip.excludedHeads().equals(Set.of(first)))
                throw new AssertionError("restart or replanning lost completed stops or heads");
            if (!log.trip("other").excludedHeads().isEmpty())
                throw new AssertionError("head history leaked across worlds");
            trip.plan(balanced,start,true);
            if (!trip.excludedHeads().isEmpty()) throw new AssertionError("explicit revisit should allow old heads");
            trip.recordHead(second);
            log.save();
            log = new ExpeditionLog(temp);
            trip = log.trip("world");
            if (!trip.excludedHeads().equals(Set.of(second)))
                throw new AssertionError("restart lost current revisit progress");
            trip.plan(balanced,start,false);
            log.save();
            if (!new ExpeditionLog(temp).trip("world").excludedHeads().equals(Set.of(first,second)))
                throw new AssertionError("revisit erased history or merged different heights");
            System.out.println("Dragon head history migration, restart, isolation and revisit passed");
            checkShipQueue(temp);
            checkCollectedWaypoints(temp);
            checkDataManagement(temp);
        } finally { Files.deleteIfExists(journal); Files.deleteIfExists(file); Files.deleteIfExists(temp); }
    }

    private static void checkDataManagement(Path temp) throws Exception {
        var log = new ExpeditionLog(temp);
        var trip = log.trip("manage");
        var first = new ShipRoute.Point(1,80,2);
        var second = new ShipRoute.Point(30,90,40);
        var box = new ExpeditionLog.Placed("CARGO",3,80,4,"minecraft:shulker_box",1,"cargo");
        trip.plan(List.of(first,second),first,true);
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
        trip.plan(List.of(stop),stop,false);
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
        trip.plan(List.of(stop),stop,true);
        trip.enqueue(List.of(first,far));
        trip.selectHead(stop);
        trip.plan(List.of(stop),stop,false);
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
        trip.plan(stops,start,false);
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
        trip.plan(stops,start,true);
        trip.advanceIfEmpty();
        if (trip.next!=1) throw new AssertionError("Old ship history blocked an explicit revisit");
        trip.recordHead(northBow,Direction.NORTH);
        if (!trip.skipHandledStops() || trip.next!=2) throw new AssertionError("Lost progress inside this revisit");

        var westCenter = new ShipRoute.Point(eastBow.x()-14,eastBow.y()+4,eastBow.z());
        trip.plan(List.of(eastCenter,westCenter),start,false);
        if (!trip.skipHandledStops() || trip.next!=1) throw new AssertionError("Ignored recorded ship orientation");

        // An older journal has bow coordinates but no facing. Resolve only exact,
        // unambiguous template matches; an adjacent ship or a different Y stays on the route.
        trip = log.trip("old-queue");
        trip.plan(List.of(start,northCenter,eastCenter,westCenter),start,false);
        trip.recordHead(northBow);
        trip.recordHead(eastBow);
        if (!trip.advanceIfEmpty() || trip.next!=2) throw new AssertionError("Ambiguous legacy waypoint was skipped");
        var above = new ShipRoute.Point(northCenter.x(),northCenter.y()+1,northCenter.z());
        trip.plan(List.of(northBow,northCenter,above),start,false);
        if (!trip.skipHandledStops() || trip.next!=2) throw new AssertionError("Incorrect bow or height matching");
        trip=log.clear("old-queue",ExpeditionLog.Clear.HEADS);
        trip.plan(List.of(northCenter),start,false);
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

        timer.launched(0, 3, 150);
        if (timer.ready(54, 0) || !timer.ready(65, 0.5))
            throw new AssertionError("An unobserved rocket must allow for its flight duration and latency");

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
