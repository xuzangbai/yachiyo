package dev.yachiyoc.module.impl.tools.elytra;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class ExpeditionLog {
    private static final Gson JSON = new Gson();
    record Placed(String kind, int x, int y, int z, String item, int before, String name) {}
    static final class Trip {
        List<ShipRoute.Point> route = List.of();
        ShipRoute.Point origin;
        int next;
        Placed placed;
        Set<Long> visited = new LinkedHashSet<>();
    }
    private final Path file;
    private Map<String, Trip> worlds;

    ExpeditionLog(Path config) { file = config.resolve("yachiyoc-elytra.json"); }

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
        if (trip.visited == null) trip.visited = new LinkedHashSet<>();
        // Older route files stored only the cursor. Preserve their completed prefix.
        if (trip.route != null) for (int i = 0; i < Math.min(trip.next,trip.route.size()); i++)
            trip.visited.add(trip.route.get(i).column());
        return trip;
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
