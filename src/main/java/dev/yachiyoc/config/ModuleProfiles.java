package dev.yachiyoc.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleRegistry;
import net.minecraft.text.Text;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Named module snapshots. All access to live modules occurs on the client thread. */
public final class ModuleProfiles {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).setPrettyPrinting().create();
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_-][\\p{L}\\p{N}_.-]{0,47}");
    private static final Pattern DEVICE = Pattern.compile("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?");
    private final ConfigManager config;
    private final ModuleRegistry registry;
    private final Path directory;

    public ModuleProfiles(ConfigManager config, ModuleRegistry registry) {
        this.config = config;
        this.registry = registry;
        this.directory = config.path().resolveSibling("yachiyoc").resolve("profiles");
    }

    public static Text message(String key, Object... args) {
        return Text.translatable("profile.yachiyoc." + key, args);
    }

    public static final class Problem extends RuntimeException {
        private final Text text;

        public Problem(String key, Object... args) {
            super(key);
            text = message(key, args);
        }

        public Text text() { return text; }
    }

    public static Text error(Exception e) {
        if (e instanceof Problem problem) return problem.text();
        LoggerFactory.getLogger("yachiyoc/profiles").warn("Profile operation failed", e);
        return message("io");
    }

    public Path folder() throws IOException {
        return Files.createDirectories(directory);
    }

    public static String name(String input) {
        String name = input.strip();
        if (name.toLowerCase(Locale.ROOT).endsWith(".json")) name = name.substring(0, name.length() - 5);
        if (!NAME.matcher(name).matches() || name.endsWith(".") || name.contains("..")
                || name.toLowerCase(Locale.ROOT).endsWith(".json") || DEVICE.matcher(name).matches()) {
            throw new Problem("invalid_name");
        }
        return name;
    }

    public List<String> files() throws IOException {
        if (Files.notExists(directory)) return List.of();
        try (var paths = Files.list(directory)) {
            return paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.getFileName().toString()).filter(s -> s.endsWith(".json"))
                    .filter(s -> {
                        try { return s.equals(name(s) + ".json"); }
                        catch (Problem ignored) { return false; }
                    })
                    .map(ModuleProfiles::name).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        }
    }

    public boolean exists(String input) {
        return Files.exists(directory.resolve(name(input) + ".json"), LinkOption.NOFOLLOW_LINKS);
    }

    public int save(String input, Set<String> selection) throws IOException {
        Path path = directory.resolve(name(input) + ".json");
        JsonObject modules = new JsonObject();
        for (Module module : registry.all()) {
            if (selection.contains(module.id())) modules.add(module.id(), ProfileValues.capture(module));
        }
        if (modules.isEmpty()) throw new Problem("empty");
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        root.add("modules", modules);
        byte[] bytes = JSON.toJson(root).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new Problem("too_large");
        ConfigManager.write(path, bytes);
        return modules.size();
    }

    private JsonObject read(String input) throws IOException {
        String name = name(input);
        Path path = directory.resolve(name + ".json");
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new Problem("missing", name);
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new Problem("too_large");
            JsonObject root = JSON.fromJson(new String(bytes, StandardCharsets.UTF_8), JsonObject.class);
            if (root == null || !root.has("version") || !"1".equals(root.get("version").toString())
                    || !root.has("modules") || !root.get("modules").isJsonObject()) throw new Problem("invalid_file");
            return root.getAsJsonObject("modules");
        } catch (JsonParseException e) {
            throw new Problem("invalid_file");
        }
    }

    /** Limit the load editor to modules present in both the current build and the file. */
    public Set<String> contents(String input) throws IOException {
        var available = new LinkedHashSet<>(read(input).keySet());
        available.removeIf(id -> registry.byId(id) == null);
        if (available.isEmpty()) throw new Problem("empty");
        return available;
    }

    public int load(String input, Set<String> selection, boolean keys) throws IOException {
        JsonObject entries = read(input);
        var targets = new ArrayList<Module>();
        var changes = new ArrayList<ProfileValues.Change>();
        for (Module module : registry.all()) {
            JsonElement entry = entries.get(module.id());
            if (entry == null || !selection.contains(module.id())) continue;
            if (!entry.isJsonObject()) throw new Problem("invalid_file");
            if (ProfileValues.plan(module, entry.getAsJsonObject(), keys, changes)) targets.add(module);
        }
        if (targets.isEmpty()) throw new Problem("empty");

        // Validate everything before firing a single setting listener. Save only the selected
        // modules into the existing DTO so other modules, HUD and client preferences stay intact.
        ConfigData data = config.data();
        var oldStates = new LinkedHashMap<>(data.moduleStates);
        var oldSettings = new LinkedHashMap<>(data.moduleSettings);
        int applied = 0;
        try {
            for (var change : changes) {
                applied++;
                change.apply().run();
            }
            for (Module module : targets) ModuleRegistry.saveModule(data, module);
            config.saveChecked();
        } catch (IOException | RuntimeException e) {
            while (applied > 0) {
                try { changes.get(--applied).undo().run(); }
                catch (RuntimeException rollback) { e.addSuppressed(rollback); }
            }
            data.moduleStates = oldStates;
            data.moduleSettings = oldSettings;
            throw e;
        }
        for (Module module : targets) YachiyoC.resetKeyState(module);
        return targets.size();
    }
}
