package dev.yachiyoc.module.impl.tools.mapart;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import net.minecraft.block.Block;
import net.minecraft.block.DyedCarpetBlock;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/** A level-zero map. Indexing matches MapState.colors, north up, X fastest. */
record MapSheet(String name, Block[] blocks, int total, String fingerprint, byte[] colors) {
    static final int SIDE = 128, AREA = SIDE * SIDE;
    private static final String EXT = ".litematic";

    static int align(int coordinate) {
        return Math.floorDiv(coordinate + 64, SIDE) * SIDE - 64;
    }

    static BlockPos origin(BlockPos feet, int offset) {
        return new BlockPos(align(feet.getX()), feet.getY() + offset, align(feet.getZ()));
    }

    static int chunk(int index) { return (index >> 11) * 8 + ((index & 127) >> 4); }
    static int first(int chunk) { return (chunk >> 3) * 2048 + (chunk & 7) * 16; }
    static int cell(int chunk, int offset) { return first(chunk) + (offset >> 4) * SIDE + (offset & 15); }
    static BlockPos pos(BlockPos origin, int index) { return origin.add(index & 127, 0, index >> 7); }

    static int index(BlockPos origin, BlockPos pos) {
        int x = pos.getX() - origin.getX(), z = pos.getZ() - origin.getZ();
        if (pos.getY() != origin.getY() || x < 0 || x >= SIDE || z < 0 || z >= SIDE) return -1;
        return z * SIDE + x;
    }

    // Numeric runs sort as numbers so ..._10_0 follows ..._9_0.
    static int compare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i), y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int u = i++, v = j++;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                int diff = Integer.compare(i - u, j - v);
                if (diff == 0) diff = a.substring(u, i).compareTo(b.substring(v, j));
                if (diff != 0) return diff;
            } else {
                if (x != y) return x - y;
                i++;
                j++;
            }
        }
        return Integer.compare(a.length(), b.length());
    }

    static Map<String, Path> files(Path folder) throws IOException {
        Map<String, Path> files = new TreeMap<>(MapSheet::compare);
        try (Stream<Path> paths = Files.list(folder)) {
            paths.filter(Files::isRegularFile).forEach(file -> {
                String name = file.getFileName().toString();
                if (name.toLowerCase(Locale.ROOT).endsWith(EXT))
                    files.put(name.substring(0, name.length() - EXT.length()), file);
            });
        }
        return files;
    }

    // Keep reading the old free-text list. The picker can also select names containing commas.
    static List<String> order(String names) {
        if (names.equals("[]") || names.startsWith("[\"") && names.endsWith("\"]")) {
            try {
                var result = new ArrayList<String>();
                for (var value : JsonParser.parseString(names).getAsJsonArray()) result.add(value.getAsString());
                return result;
            } catch (RuntimeException ignored) { /* Legacy file name. */ }
        }
        return Arrays.stream(names.split("[,，]")).map(s -> s.strip().replaceFirst("(?i)\\.litematic$", ""))
                .filter(s -> !s.isEmpty()).toList();
    }

    static String encode(List<String> names) {
        var array = new JsonArray();
        names.forEach(array::add);
        return array.toString();
    }

    static MapSheet read(String name, Path file) throws IOException {
        try {
            return decode(name, NbtIo.readCompressed(file, NbtSizeTracker.of(8L << 20)));
        } catch (RuntimeException | IOException e) {
            throw new IOException(file.getFileName().toString(), e);
        }
    }

    static List<MapSheet> load(Path folder, String names) throws IOException {
        var files = files(folder);
        List<MapSheet> queue = new ArrayList<>();
        Collection<String> order = names.isBlank() ? files.keySet() : order(names);
        for (String name : order) {
            Path file = files.get(name);
            if (file == null) throw new IOException(name + EXT);
            queue.add(read(name, file));
        }
        if (queue.isEmpty()) throw new IOException(folder.toString());
        return List.copyOf(queue);
    }

    static MapSheet decode(String name, NbtCompound root) throws IOException {
        var regions = root.getCompoundOrEmpty("Regions");
        Block[] blocks = new Block[AREA];
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, level = 0;
        List<Region> parts = new ArrayList<>();
        for (String key : regions.getKeys()) {
            var region = regions.getCompoundOrEmpty(key);
            var size = region.getCompoundOrEmpty("Size");
            var pos = region.getCompoundOrEmpty("Position");
            int x = size.getInt("x", 0), z = size.getInt("z", 0);
            if (x < -SIDE || x > SIDE || z < -SIDE || z > SIDE || x == 0 || z == 0
                    || Math.abs(size.getInt("y", 0)) != 1) throw new IOException(name);
            if (parts.isEmpty()) level = pos.getInt("y", 0);
            if (level != pos.getInt("y", 0)) throw new IOException(name);
            // Negative sizes describe the selection corner. Packed states still start at the minimum.
            int left = pos.getInt("x", 0) + Math.min(0, x + 1);
            int top = pos.getInt("z", 0) + Math.min(0, z + 1);
            parts.add(new Region(region, left, top, Math.abs(x), Math.abs(z)));
            minX = Math.min(minX, left);
            minZ = Math.min(minZ, top);
        }
        for (Region part : parts) part.read(blocks, minX, minZ);
        int total = 0;
        byte[] colors = new byte[AREA];
        for (int i = 0; i < AREA; i++) {
            if (blocks[i] == null) throw new IOException(name);
            if (blocks[i] instanceof DyedCarpetBlock carpet) {
                colors[i] = (byte) (1 + carpet.getDyeColor().ordinal());
                total++;
            }
        }
        if (total == 0) throw new IOException(name);
        return new MapSheet(name, blocks, total, UUID.nameUUIDFromBytes(colors).toString(), colors);
    }

    private record Region(NbtCompound data, int x, int z, int width, int depth) {
        void read(Block[] target, int minX, int minZ) throws IOException {
            int left = Math.subtractExact(x, minX), top = Math.subtractExact(z, minZ);
            if (left > SIDE - width || top > SIDE - depth) throw new IOException("Bounds");
            var palette = data.getListOrEmpty("BlockStatePalette");
            if (palette.isEmpty() || palette.size() > AREA + 1) throw new IOException("Palette");
            Block[] entries = new Block[palette.size()];
            for (int i = 0; i < entries.length; i++) {
                String id = palette.getCompoundOrEmpty(i).getString("Name", "");
                Block block = Registries.BLOCK.get(Identifier.of(id));
                if (!id.equals("minecraft:air") && !(block instanceof DyedCarpetBlock)) throw new IOException(id);
                entries[i] = block;
            }
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(entries.length - 1));
            long[] packed = data.getLongArray("BlockStates").orElseThrow();
            if (packed.length != (width * depth * bits + 63) / 64) throw new IOException("BlockStates");
            for (int i = 0; i < width * depth; i++) {
                int bit = i * bits, word = bit >>> 6, shift = bit & 63;
                long value = packed[word] >>> shift;
                if (shift + bits > 64) value |= packed[word + 1] << (64 - shift);
                int entry = (int) (value & ((1 << bits) - 1));
                int at = (top + i / width) * SIDE + left + i % width;
                if (entry >= entries.length || target[at] != null) throw new IOException("Region");
                target[at] = entries[entry];
            }
        }
    }
}
