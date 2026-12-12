package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.module.impl.tools.structure.StructureResult;
import net.minecraft.util.math.Direction;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

final class ShipRoute {
    enum Source { XAERO, STRUCTURE_JSON, REALTIME }
    enum Algorithm { BALANCED, NEAREST, CHRISTOFIDES }
    record Point(int x, int y, int z) {
        double distance(Point b) { return Math.hypot((double) x - b.x, (double) z - b.z); }
        long column() { return ((long)x << 32) | (z & 0xffffffffL); }
    }

    // XaeroExport uses the ship piece's bounding-box center. In the vanilla
    // ship template this is 14 blocks aft and four blocks above the dragon head.
    static Point shipCenter(Point head, Direction stern) {
        return new Point(head.x()+14*stern.getOffsetX(),head.y()+4,head.z()+14*stern.getOffsetZ());
    }

    static Point shipHead(Point center, Direction stern) {
        return new Point(center.x()-14*stern.getOffsetX(),center.y()-4,center.z()-14*stern.getOffsetZ());
    }

    private static void addPoint(Map<Long, Point> points, Point point) {
        if (Math.abs((long)point.x()) > 30_000_000 || Math.abs((long)point.z()) > 30_000_000) return;
        points.putIfAbsent(point.column(), point);
    }

    static List<Point> fromStructures(List<StructureResult> results) {
        Map<Long, Point> points = new LinkedHashMap<>();
        for (var result : results) {
            if (!"minecraft:the_end".equals(result.dimension())) continue;
            // The same ship can be archived independently and as part of its city.
            var ship = switch (result.structure()) {
                case "minecraft:end_ship" -> result.position();
                case "minecraft:end_city" -> result.ship();
                default -> null;
            };
            if (ship != null) addPoint(points, new Point(ship.x(), ship.y(), ship.z()));
        }
        return new ArrayList<>(points.values());
    }

    static List<Point> read(Path source) throws IOException {
        List<Path> files;
        if (Files.isDirectory(source)) {
            try (var entries = Files.list(source)) {
                files = entries.filter(p -> p.getFileName().toString().endsWith(".txt")).sorted().toList();
            }
        } else files = List.of(source);
        Map<Long, Point> points = new LinkedHashMap<>();
        for (Path file : files) {
            for (String line : Files.readAllLines(file)) {
                String[] f = line.strip().split(":", -1);
                if (f.length < 6 || !f[0].equals("waypoint")) continue;
                // Finder exports cities and their containers alongside the physical ship.
                if (f[1].startsWith("YC/") && !f[1].equals("YC/end_ship")) continue;
                if (f.length > 7 && Boolean.parseBoolean(f[7])) continue;
                if (f.length > 8 && f[8].equals("1") || f[1].equals("gui.xaero_deathpoint")) continue;
                try {
                    int x = Integer.parseInt(f[3]), z = Integer.parseInt(f[5]);
                    int y = f[4].equals("~") ? 80 : Integer.parseInt(f[4]);
                    addPoint(points, new Point(x, y, z));
                } catch (NumberFormatException ignored) { }
            }
        }
        return new ArrayList<>(points.values());
    }

    static List<Point> plan(Point start, List<Point> points, Algorithm algorithm) {
        if (algorithm == Algorithm.CHRISTOFIDES) return treeRoute(start, points);
        List<Point> remaining = new ArrayList<>(points);
        List<Point> path = new ArrayList<>(points.size() + 1);
        path.add(start);
        while (!remaining.isEmpty()) {
            Point from = path.getLast();
            int best = 0;
            for (int i = 1; i < remaining.size(); i++) {
                if (from.distance(remaining.get(i)) < from.distance(remaining.get(best))) best = i;
            }
            path.add(remaining.remove(best));
        }
        if (algorithm == Algorithm.BALANCED) {
            // Open-path 2-opt. Include reversals ending at the last stop, which can
            // move an isolated final leg into the middle without moving the start.
            for (int pass = 0; pass < 20; pass++) {
                boolean changed = false;
                for (int a = 1; a < path.size() - 1; a++) {
                    Point before = path.get(a - 1);
                    for (int b = a + 1; b < path.size(); b++) {
                        Point first = path.get(a), last = path.get(b);
                        Point after = b + 1 == path.size() ? null : path.get(b + 1);
                        double oldA = before.distance(first), newA = before.distance(last);
                        double oldB = after == null ? 0 : last.distance(after);
                        double newB = after == null ? 0 : first.distance(after);
                        double oldMax = Math.max(oldA, oldB), newMax = Math.max(newA, newB);
                        if (newMax < oldMax - 0.001 || Math.abs(newMax - oldMax) < 0.001
                                && newA * newA + newB * newB + 0.001 < oldA * oldA + oldB * oldB) {
                            Collections.reverse(path.subList(a, b + 1));
                            changed = true;
                            break;
                        }
                    }
                }
                if (!changed) break;
            }
        }
        return List.copyOf(path.subList(1, path.size()));
    }

    // Same approximation as the addon's Christofides option: MST, greedy
    // matching of odd vertices, Euler walk, then shortcut repeated vertices.
    private static List<Point> treeRoute(Point start, List<Point> stops) {
        List<Point> vertices = new ArrayList<>();
        vertices.add(start);
        vertices.addAll(stops);
        int n = vertices.size();
        List<Deque<Integer>> edges = new ArrayList<>(n);
        for (int i = 0; i < n; i++) edges.add(new ArrayDeque<>());
        int[] parent = new int[n];
        boolean[] used = new boolean[n];
        double[] cost = new double[n];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        cost[0] = 0;
        for (int i = 0; i < n; i++) {
            int u = -1;
            for (int j = 0; j < n; j++) if (!used[j] && (u < 0 || cost[j] < cost[u])) u = j;
            used[u] = true;
            if (u != 0) connect(edges, u, parent[u]);
            for (int j = 0; j < n; j++) {
                double d = vertices.get(u).distance(vertices.get(j));
                if (!used[j] && d < cost[j]) { cost[j] = d; parent[j] = u; }
            }
        }
        List<Integer> odd = new ArrayList<>();
        for (int i = 0; i < n; i++) if (edges.get(i).size() % 2 != 0) odd.add(i);
        while (!odd.isEmpty()) {
            int u = odd.removeLast();
            int closest = Collections.min(odd, Comparator.comparingDouble(v -> vertices.get(u).distance(vertices.get(v))));
            odd.remove(Integer.valueOf(closest));
            connect(edges, u, closest);
        }
        Deque<Integer> stack = new ArrayDeque<>(), tour = new ArrayDeque<>();
        stack.push(0);
        while (!stack.isEmpty()) {
            int u = stack.peek();
            if (edges.get(u).isEmpty()) tour.push(stack.pop());
            else {
                int v = edges.get(u).pop();
                edges.get(v).remove(u);
                stack.push(v);
            }
        }
        Set<Integer> order = new LinkedHashSet<>(tour);
        order.remove(0);
        return order.stream().map(vertices::get).toList();
    }

    private static void connect(List<Deque<Integer>> edges, int a, int b) {
        edges.get(a).add(b);
        edges.get(b).add(a);
    }
}
