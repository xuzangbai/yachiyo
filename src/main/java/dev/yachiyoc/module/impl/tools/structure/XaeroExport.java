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

    static void write(Path minimap, String worldFolder, boolean singleplayer, RegistryKey<World> dimension,
                      List<StructureResult> structures) throws Exception {
        var points = new LinkedHashSet<Point>();
        for (var s : structures) {
            String id = s.structure().replace("minecraft:", "").replace(':', '/');
            if (s.structure().equals("minecraft:end_city")) id += s.ship() == null ? "/no_ship" : "/with_ship";
            points.add(new Point(PREFIX + id, s.position(), "S", 11));
            if (s.ship() != null) points.add(new Point(SHIP, s.ship(), "E", 13));
            for (var c : s.containers())
                points.add(new Point(PREFIX + c.type().replace("minecraft:", "").replace(':','/'), c.position(), "C", 6));
        }
        if (points.isEmpty()) return;
        if (FabricLoader.getInstance().isModLoaded("xaerominimap")) writeLive(dimension, points);
        else {
            String dir = dimension == World.OVERWORLD ? "dim%0" : dimension == World.NETHER ? "dim%-1" : "dim%1";
            Path root = minimap.toAbsolutePath().normalize();
            Path folder = root.resolve(worldFolder).normalize();
            if (!root.equals(folder.getParent())) throw new IOException("Invalid Xaero world path");
            mergeFile(folder.resolve(dir).resolve(singleplayer ? "waypoints.txt" : "mw$default_1.txt"), points);
        }
    }

    private static void writeLive(RegistryKey<World> dim, Set<Point> points) throws Exception {
        var api = Class.forName("xaero.common.XaeroMinimapSession");
        var current = api.getMethod("getCurrentSession").invoke(null);
        if (current == null) throw new IOException("Xaero Minimap session unavailable");
        var session = get(get(current, "getMinimapProcessor"), "getSession");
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
            if (node == null) throw new IOException("Xaero dimension unavailable: " + dim.getValue());
            Object path = resolve.invoke(container, node);
            world = manager.getClass().getMethod("getWorld", path.getClass()).invoke(manager, path);
            if (world == null) {
                world = manager.getClass().getMethod("addWorld", path.getClass()).invoke(manager, path);
                world.getClass().getMethod("setDimId", RegistryKey.class).invoke(world, dim);
            }
        }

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
        Path tmp = Files.createTempFile(file.getParent(), "waypoints-", ".tmp");
        try {
            Files.write(tmp, lines);
            try { Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }
}
