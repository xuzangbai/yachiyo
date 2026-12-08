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
    private final String scope;
    private final long seed;
    private record Document(int version, String world, long seed, List<StructureResult> structures) {}

    StructureArchive(Path directory, String scope, long seed) {
        this.scope = scope;
        this.seed = seed;
        var id = UUID.nameUUIDFromBytes(("1.21.11/" + scope + "/" + seed).getBytes(StandardCharsets.UTF_8));
        file = directory.resolve(id + ".json");
    }

    Map<String, StructureResult> load() throws IOException {
        Map<String, StructureResult> entries = new LinkedHashMap<>();
        if (Files.notExists(file)) return entries;
        try (var reader = Files.newBufferedReader(file)) {
            var doc = JSON.fromJson(reader, Document.class);
            if (doc == null || doc.version != 1 || doc.seed != seed || !scope.equals(doc.world))
                throw new IOException("Invalid structure archive: " + file);
            for (var result : doc.structures) entries.put(result.key(), result);
        }
        return entries;
    }

    void save(Collection<StructureResult> entries) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), "structures-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(tmp)) {
                JSON.toJson(new Document(1, scope, seed, List.copyOf(entries)), writer);
            }
            try { Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }
}
