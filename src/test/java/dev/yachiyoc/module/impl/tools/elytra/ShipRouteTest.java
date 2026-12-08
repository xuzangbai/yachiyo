package dev.yachiyoc.module.impl.tools.elytra;

import java.nio.file.*;
import java.util.*;

public final class ShipRouteTest {
    public static void main(String[] args) throws Exception {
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
            trip.route = balanced; trip.next = 0;
            log.save();
            if (new ExpeditionLog(temp).trip("world").visited.size() != 1)
                throw new AssertionError("replanning lost completed stops");
        } finally { Files.deleteIfExists(journal); Files.deleteIfExists(file); Files.deleteIfExists(temp); }
    }

    private static double longest(ShipRoute.Point start, List<ShipRoute.Point> route) {
        double max = 0;
        for (var point : route) { max = Math.max(max,start.distance(point)); start = point; }
        return max;
    }
}
