package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.util.DyeColor;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** One directory snapshot and its unsaved selection. Never mutates a running print job. */
final class MapLibrary {
    static final String DEFAULT = "map";
    private static final String LEGACY = "lotus/map";

    static String normalize(String value) {
        String path = value.strip().replace('\\', '/');
        return path.isBlank() || path.replaceFirst("/+$", "").equalsIgnoreCase(LEGACY) ? DEFAULT : value;
    }

    static Path resolve(Path base, String folder) {
        return base.resolve(normalize(folder).strip()).toAbsolutePath().normalize();
    }

    // Only populate a new default directory. Leaving it empty later is a user choice.
    static Path prepare(Path base, Path folder) throws IOException {
        if (folder.equals(resolve(base, DEFAULT)) && Files.notExists(folder)) {
            Path old = base.resolve(LEGACY);
            Files.createDirectories(base);
            try {
                Files.createDirectory(folder);
            } catch (FileAlreadyExistsException concurrent) {
                if (!Files.isDirectory(folder)) throw concurrent;
                return folder;
            }
            if (Files.isDirectory(old)) {
                for (Path source : MapSheet.files(old).values()) {
                    try { Files.copy(source, folder.resolve(source.getFileName())); }
                    catch (FileAlreadyExistsException ignored) { /* Keep the user's newer file. */ }
                }
            }
        }
        return folder;
    }

    record Preview(String name, byte[] pixels, int[] palette) {
        private static final DyeColor[] DYES = DyeColor.values();

        static Preview read(String name, Path path) {
            try {
                byte[] pixels = MapSheet.read(name, path).colors();
                int[] counts = new int[DYES.length];
                for (byte id : pixels) if (id != 0) counts[id - 1]++;
                int[] colors = Arrays.stream(DYES).filter(d -> counts[d.ordinal()] > 0)
                        .sorted(Comparator.comparingInt(d -> -counts[d.ordinal()]))
                        .mapToInt(Preview::rgb).toArray();
                return new Preview(name, pixels, colors);
            } catch (IOException badFile) {
                return new Preview(name, null, new int[0]);
            }
        }

        private static int rgb(DyeColor color) { return 0xFF000000 | color.getMapColor().color; }
        boolean valid() { return pixels != null; }
        int color(int index) {
            int id = pixels[index];
            return id == 0 ? ((index / 4 + index / 512) % 2 == 0 ? 0xFFF6F1FC : 0xFFE6DFF0) : rgb(DYES[id - 1]);
        }
    }

    final Map<String, Preview> entries = new LinkedHashMap<>();
    final List<String> queue = new ArrayList<>();
    private boolean automatic;

    static MapLibrary scan(Path base, Path folder, String selected) throws IOException {
        var library = new MapLibrary();
        var files = MapSheet.files(prepare(base, folder));
        files.forEach((name, file) -> library.entries.put(name, Preview.read(name, file)));
        if (selected.isBlank()) library.all();
        else library.queue.addAll(MapSheet.order(selected));
        return library;
    }

    boolean available(String name) {
        var entry = entries.get(name);
        return entry != null && entry.valid();
    }

    boolean canSave() {
        return automatic || !queue.isEmpty() && queue.stream().allMatch(this::available);
    }

    boolean automatic() { return automatic; }
    String selection() { return automatic ? "" : MapSheet.encode(queue); }

    void all() {
        queue.clear();
        entries.values().stream().filter(Preview::valid).map(Preview::name).forEach(queue::add);
        // A folder containing a broken file needs an explicit list of the readable files.
        automatic = queue.size() == entries.size();
    }

    void clear() {
        queue.clear();
        automatic = false;
    }

    void toggle(String name) {
        if (!available(name)) return;
        if (!queue.remove(name)) queue.add(name);
        automatic = false;
    }

    void remove(int index) {
        queue.remove(index);
        automatic = false;
    }

    void move(int index, int offset) {
        int next = index + offset;
        if (next < 0 || next >= queue.size()) return;
        Collections.swap(queue, index, next);
        automatic = false;
    }
}
