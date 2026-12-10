package dev.yachiyoc.module.impl.tools.structure;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.registry.RegistryKey;
import net.minecraft.world.World;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Uses Xaero's live world manager while installed, so its next autosave preserves our additions. */
final class XaeroExport {
    static final String PREFIX = "YC/";
    static final String SHIP = "YC/end_ship";
    private static final String DEFAULT_SET = "gui.xaero_default";
    private record Point(String name, StructureResult.Position pos, String symbol, int color) {}
    enum Clear { CONTAINERS, ALL }

    private static boolean matches(String name, String symbol, Clear kind) {
        if (!name.startsWith(PREFIX)) return false;
        String id = name.substring(PREFIX.length());
        if ("C".equals(symbol)) return switch (id) {
            case "chest", "trapped_chest", "barrel", "dispenser", "dropper", "decorated_pot", "chest_minecart",
                 "hopper_minecart" -> true;
            default -> id.endsWith("_chest_boat") || id.endsWith("_chest_raft");
        };
        if (kind == Clear.CONTAINERS) return false;
        if ("E".equals(symbol)) return SHIP.equals(name);
        return "S".equals(symbol) && (StructureFilter.OVERWORLD.contains(id)
                || StructureFilter.NETHER.contains(id) || StructureFilter.END.contains(id));
    }

    static void write(Path minimap, String worldFolder, boolean singleplayer, RegistryKey<World> dimension,
                      List<StructureResult> structures) throws Exception {
        var points = new LinkedHashSet<Point>();
        for (var s : structures) {
            String id = s.structure().replace("minecraft:", "").replace(':', '/');
            if (s.structure().equals("minecraft:end_city")) id += s.ship() == null ? "/no_ship" : "/with_ship";
            if (s.structure().equals(StructureFilter.SHIP_ID)) points.add(new Point(SHIP, s.position(), "E", 13));
            else points.add(new Point(PREFIX + id, s.position(), "S", 11));
            if (s.ship() != null) points.add(new Point(SHIP, s.ship(), "E", 13));
            for (var c : s.containers())
                points.add(new Point(PREFIX + c.type().replace("minecraft:", "").replace(':','/'), c.position(), "C", 6));
        }
        if (points.isEmpty()) return;
        if (FabricLoader.getInstance().isModLoaded("xaerominimap")) {
            Object session = session();
            writeLive(session, world(session, dimension, true), points);
        } else mergeFile(file(minimap, worldFolder, singleplayer, dimension), points);
    }

    private static Path file(Path minimap, String worldFolder, boolean singleplayer, RegistryKey<World> dimension) throws IOException {
        String dir = dimension == World.OVERWORLD ? "dim%0" : dimension == World.NETHER ? "dim%-1" : "dim%1";
        Path root = minimap.toAbsolutePath().normalize();
        Path folder = root.resolve(worldFolder).normalize();
        if (!root.equals(folder.getParent())) throw new IOException("Invalid Xaero world path");
        return folder.resolve(dir).resolve(singleplayer ? "waypoints.txt" : "mw$default_1.txt");
    }

    private static Object session() throws Exception {
        var api = Class.forName("xaero.common.XaeroMinimapSession");
        var current = api.getMethod("getCurrentSession").invoke(null);
        if (current == null) throw new IOException("Xaero Minimap session unavailable");
        return get(get(current, "getMinimapProcessor"), "getSession");
    }

    private static Object world(Object session, RegistryKey<World> dim, boolean create) throws Exception {
        var manager = get(session, "getWorldManager");
        var auto = get(manager, "getAutoWorld");
        if (auto == null) throw new IOException("Xaero Minimap world unavailable");
        Object world = auto;
        if (!dim.equals(get(auto, "getDimId"))) {
            var state = get(session, "getWorldState");
            var root = get(state, "getAutoRootContainerPath");
            var helper = get(session, "getDimensionHelper");
            String directory = (String)helper.getClass().getMethod("getDimensionDirectoryName", RegistryKey.class).invoke(helper, dim);
            var resolve = root.getClass().getMethod("resolve", String.class);
            Object container = resolve.invoke(root, directory);
            var updater = get(session, "getWorldStateUpdater");
            var getNode = updater.getClass().getMethod("getPotentialWorldNode", RegistryKey.class, boolean.class);
            Object node = getNode.invoke(updater, dim, FabricLoader.getInstance().isModLoaded("xaeroworldmap"));
            if (node == null) node = getNode.invoke(updater, dim, false);
            if (node == null) {
                if (!create) return null;
                throw new IOException("Xaero dimension unavailable: " + dim.getValue());
            }
            if (!create) {
                var existing = manager.getClass().getMethod("getWorldContainerNullable", container.getClass()).invoke(manager, container);
                if (existing != null) {
                    for (Object candidate : (Iterable<?>)get(existing, "getWorlds"))
                        if (node.equals(get(candidate, "getNode"))) return candidate;
                }
                return null;
            }
            Object path = resolve.invoke(container, node);
            world = manager.getClass().getMethod("addWorld", path.getClass()).invoke(manager, path);
            world.getClass().getMethod("setDimId", RegistryKey.class).invoke(world, dim);
        }
        return world;
    }

    private static void writeLive(Object session, Object world, Set<Point> points) throws Exception {
        var set = get(world, "getCurrentWaypointSet");
        var waypoint = Class.forName("xaero.common.minimap.waypoints.Waypoint");
        var constructor = waypoint.getConstructor(int.class, int.class, int.class, String.class, String.class, int.class);
        var getX = waypoint.getMethod("getX");
        var getY = waypoint.getMethod("getY");
        var getZ = waypoint.getMethod("getZ");
        var getName = waypoint.getMethod("getName");
        var seen = new HashSet<String>();
        for (Object w : (Iterable<?>)get(set, "getWaypoints"))
            seen.add(getName.invoke(w) + ":" + getX.invoke(w) + ":" + getY.invoke(w) + ":" + getZ.invoke(w));
        var add = set.getClass().getMethod("add", waypoint);
        for (var point : points) {
            var p = point.pos;
            if (seen.add(point.name + ":" + p.x() + ":" + p.y() + ":" + p.z()))
                add.invoke(set, constructor.newInstance(p.x(), p.y(), p.z(), point.name, point.symbol, point.color));
        }
        saveWorld(session, world);
    }

    static int clear(Path minimap, String worldFolder, boolean singleplayer, Clear kind) throws Exception {
        boolean live = FabricLoader.getInstance().isModLoaded("xaerominimap");
        Object session = live ? session() : null;
        int removed = 0;
        for (var dim : StructureFilter.DIMENSIONS) {
            if (live) {
                Object target = world(session, dim, false);
                if (target != null) removed += clearLive(session, target, kind);
            } else {
                var target = file(minimap, worldFolder, singleplayer, dim);
                if (Files.notExists(target)) continue;
                var lines = Files.readAllLines(target);
                int before = lines.size();
                if (lines.removeIf(line -> {
                    var f = line.split(":", 4);
                    return f.length == 4 && f[0].equals("waypoint") && matches(f[1], f[2], kind);
                })) {
                    writeLines(target, lines);
                    removed += before - lines.size();
                }
            }
        }
        return removed;
    }

    private static int clearLive(Object session, Object world, Clear kind) throws Exception {
        var waypoint = Class.forName("xaero.common.minimap.waypoints.Waypoint");
        var name = waypoint.getMethod("getName");
        var initials = waypoint.getMethod("getInitials");
        int removed = 0;
        for (var set : (Iterable<?>)get(world, "getIterableWaypointSets")) {
            var toRemove = new ArrayList<>();
            for (var w : (Iterable<?>)get(set, "getWaypoints"))
                if (matches((String)name.invoke(w), (String)initials.invoke(w), kind)) toRemove.add(w);
            if (!toRemove.isEmpty()) {
                set.getClass().getMethod("removeAll", Collection.class).invoke(set, toRemove);
                removed += toRemove.size();
            }
        }
        if (removed > 0) saveWorld(session, world);
        return removed;
    }

    private static void saveWorld(Object session, Object world) throws Exception {
        var io = get(session, "getWorldManagerIO");
        io.getClass().getMethod("saveWorld", world.getClass()).invoke(io, world);
    }

    private static Object get(Object receiver, String name) throws ReflectiveOperationException {
        return receiver.getClass().getMethod(name).invoke(receiver);
    }

    private static void mergeFile(Path file, Set<Point> points) throws IOException {
        Files.createDirectories(file.getParent());
        var lines = Files.exists(file) ? Files.readAllLines(file) : new ArrayList<String>();
        var seen = new HashSet<String>();
        for (String line : lines) {
            var f = line.split(":", -1);
            if (f.length >= 6 && f[0].equals("waypoint")) seen.add(f[1] + ":" + f[3] + ":" + f[4] + ":" + f[5]);
        }
        for (var point : points) {
            var p = point.pos;
            if (seen.add(point.name + ":" + p.x() + ":" + p.y() + ":" + p.z()))
                lines.add("waypoint:" + point.name + ":" + point.symbol + ":" + p.x() + ":" + p.y() + ":" + p.z()
                        + ":" + point.color + ":false:0:" + DEFAULT_SET + ":false:0:0:false");
        }
        writeLines(file, lines);
    }

    private static void writeLines(Path file, List<String> lines) throws IOException {
        Path tmp = Files.createTempFile(file.getParent(), "waypoints-", ".tmp");
        try {
            Files.write(tmp, lines);
            try { Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }
}
