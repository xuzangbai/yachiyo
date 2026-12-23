package dev.yachiyoc.module.impl.tools.structure;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** One atomically replaced document per world, game version and seed. */
final class StructureArchive {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private final Path positionsFile;
    private final String scope;
    private final long seed;
    // Older archives used every stored structure as the real-time exclusion list.
    private record Document(int version, String world, long seed, List<StructureResult> structures, Set<String> cached) {}
    record State(Map<String, StructureResult> structures, Set<String> cached) {
        void remember(StructureResult result) {
            cached.add(result.key());
            structures.merge(result.key(), result, (old, fresh) -> old.lootComputed() && !fresh.lootComputed()
                    ? fresh.withLoot(old.containers()) : fresh);
        }
    }
    private record Location(StructureResult.Position position, StructureResult.Position ship) {}
    private record Positions(int version, String world, long seed, Map<String, Map<String, List<Location>>> dimensions) {}

    static UUID id(String scope, long seed) {
        return UUID.nameUUIDFromBytes(("1.21.11/" + scope + "/" + seed).getBytes(StandardCharsets.UTF_8));
    }

    StructureArchive(Path directory, String scope, long seed) {
        this.scope = scope;
        this.seed = seed;
        var id = id(scope,seed);
        file = directory.resolve(id + ".json");
        positionsFile = directory.resolve(id + ".positions.json");
    }

    State load() throws IOException {
        Map<String, StructureResult> entries = new LinkedHashMap<>();
        if (Files.notExists(file)) return new State(entries, new LinkedHashSet<>());
        try (var reader = Files.newBufferedReader(file)) {
            var doc = JSON.fromJson(reader, Document.class);
            if (doc == null || doc.version != 1 || doc.seed != seed || !scope.equals(doc.world) || doc.structures == null)
                throw new IOException("Invalid structure archive: " + file);
            for (var result : doc.structures) entries.put(result.key(), result);
            return new State(entries, new LinkedHashSet<>(doc.cached == null ? entries.keySet() : doc.cached));
        }
    }

    void save(State state) throws IOException {
        var cached = state.cached.equals(state.structures.keySet()) ? null : state.cached;
        write(file, new Document(1, scope, seed, List.copyOf(state.structures.values()), cached));
    }

    int clearCache() throws IOException {
        var state = load();
        int count = state.cached.size();
        if (count > 0) {
            state.cached.clear();
            save(state);
        }
        return count;
    }

    Path exportPositions() throws IOException {
        Map<String, Map<String, List<Location>>> dimensions = new TreeMap<>();
        for (var s : load().structures.values()) {
            var types = dimensions.computeIfAbsent(s.dimension(), key -> new TreeMap<>());
            String type = s.structure();
            if (type.equals("minecraft:end_city")) type += s.ship() == null ? "/no_ship" : "/with_ship";
            types.computeIfAbsent(type, key -> new ArrayList<>()).add(new Location(s.position(), s.ship()));
        }
        write(positionsFile, new Positions(1, scope, seed, dimensions));
        return positionsFile;
    }

    private static void write(Path target, Object document) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), "structures-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(tmp)) {
                JSON.toJson(document, writer);
            }
            try { Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }
}
