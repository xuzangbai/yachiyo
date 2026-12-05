package dev.yachiyoc.module.impl.tools;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class FillStore {
    static final Path ROOT = FabricLoader.getInstance().getConfigDir().resolve("yachiyoc/auto-fill");
    static final Path CACHE = ROOT.resolve("cache");
    private static final Path RULES = ROOT.resolve("templates.json");
    enum Status { VERIFIED, UNCHECKED, MISMATCH }
    record Entry(List<ItemStack> goal, List<ItemStack> slots, Status status) {}
    // The overlay encounters unrecorded containers too. Bound the in-memory index while exploring.
    private final Map<String, Entry> snapshots = new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, FillStore.Entry> eldest) {
            return size() > 8192;
        }
    };
    private final Map<String, List<ItemStack>> rules = new LinkedHashMap<>();
    private boolean loaded;

    Map<String, List<ItemStack>> rules() throws IOException {
        if (!loaded) {
            if (Files.exists(RULES)) {
                var data = read(RULES);
                for (var entry : data.entrySet()) {
                    var items = ItemStack.OPTIONAL_CODEC.listOf().parse(ops(), entry.getValue()).getOrThrow();
                    if (!entry.getKey().endsWith("/" + items.size()))
                        throw new IOException("Invalid slot count in " + RULES);
                    rules.put(entry.getKey(), new ArrayList<>(items));
                }
            }
            loaded = true;
        }
        return rules;
    }

    void saveRules(Map<String, List<ItemStack>> edits) throws IOException {
        var data = new JsonObject();
        edits.forEach((id, items) -> data.add(id, ItemStack.OPTIONAL_CODEC.listOf()
                .encodeStart(ops(), items).getOrThrow()));
        write(RULES, data);
        rules.clear();
        rules.putAll(edits);
        loaded = true;
    }

    private static com.mojang.serialization.DynamicOps<com.google.gson.JsonElement> ops() {
        var client = MinecraftClient.getInstance();
        var world = client == null ? null : client.world;
        return world == null ? JsonOps.INSTANCE : world.getRegistryManager().getOps(JsonOps.INSTANCE);
    }

    static String scope(MinecraftClient mc) {
        String server = mc.getServer() != null ? mc.getServer().getSavePath(WorldSavePath.ROOT)
                .toAbsolutePath().normalize().toString() : mc.getCurrentServerEntry() != null
                ? mc.getCurrentServerEntry().address : mc.getNetworkHandler().getConnection().getAddress().toString();
        return server + "|" + mc.player.getUuid() + "|" + mc.world.getRegistryKey().getValue();
    }

    static String key(String scope, BlockPos anchor, FillContainer type) {
        return scope + "|" + anchor.toShortString() + "|" + type.id();
    }

    static Path path(String key) {
        return CACHE.resolve(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)) + ".json");
    }

    boolean loaded(String key) {
        return snapshots.containsKey(key);
    }

    Entry entry(String key) throws IOException {
        if (!snapshots.containsKey(key)) {
            Path path = path(key);
            if (Files.exists(path)) {
                var data = read(path);
                var codec = ItemStack.OPTIONAL_CODEC.listOf();
                var items = codec.parse(ops(), data.get("slots")).getOrThrow();
                var goal = data.has("goal") ? codec.parse(ops(), data.get("goal")).getOrThrow() : items;
                // Before status tracking, slots were always a server snapshot.
                var status = data.has("status") ? Status.valueOf(data.get("status").getAsString()) : Status.VERIFIED;
                if (items.size() != goal.size() || !key.endsWith("/" + items.size()))
                    throw new IOException("Invalid slot count in " + path);
                snapshots.put(key, new Entry(goal, items, status));
            } else snapshots.put(key, null);
        }
        return snapshots.get(key);
    }

    void record(String key, List<ItemStack> goal, List<ItemStack> items, boolean checked) throws IOException {
        boolean matches = FillTransfer.equal(goal, items);
        Status status = !checked ? Status.UNCHECKED : matches ? Status.VERIFIED : Status.MISMATCH;
        var data = new JsonObject();
        data.addProperty("location", key);
        data.addProperty("status", status.name());
        data.add("slots", ItemStack.OPTIONAL_CODEC.listOf().encodeStart(ops(), items).getOrThrow());
        if (!matches) data.add("goal", ItemStack.OPTIONAL_CODEC.listOf().encodeStart(ops(), goal).getOrThrow());
        write(path(key), data);
        snapshots.put(key, new Entry(goal, items, status));
    }

    void unload() {
        snapshots.clear();
        rules.clear();
        loaded = false;
    }

    void clear() throws IOException {
        snapshots.clear();
        if (!Files.isDirectory(CACHE)) return;
        try (var files = Files.newDirectoryStream(CACHE, "*.json")) {
            for (Path f : files) {
                if (f.getFileName().toString().matches("[0-9a-f-]{36}\\.json")) Files.delete(f);
            }
        }
    }

    private static JsonObject read(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    private static void write(Path path, JsonObject data) throws IOException {
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "fill-", ".tmp");
        try {
            Files.writeString(temp, data.toString());
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
