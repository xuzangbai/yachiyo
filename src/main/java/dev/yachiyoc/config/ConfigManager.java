package dev.yachiyoc.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON configuration. Writes through a temp file + atomic move so a crash cannot
 * leave a half-written config behind.
 */
public final class ConfigManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("yachiyoc/config");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Path path;
    private ConfigData data = new ConfigData();

    public ConfigManager() {
        this(FabricLoader.getInstance().getConfigDir().resolve("yachiyoc.json"));
    }

    ConfigManager(Path path) {
        this.path = path;
    }

    public ConfigData data() {
        return data;
    }

    public Path path() {
        return path;
    }

    public void load() {
        if (!Files.exists(path)) {
            // Stamp the empty config before a first-run profile can supply values that
            // happen to match legacy defaults (for example, a 2 px tracer width).
            normalize();
            return;
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            ConfigData loaded = GSON.fromJson(reader, ConfigData.class);
            if (loaded != null) {
                data = loaded;
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read {}, using defaults", path, e);
            backupBrokenFile();
        }
        normalize();
    }

    public void save() {
        try {
            saveChecked();
        } catch (Exception e) {
            LOGGER.error("Failed to save {}", path, e);
        }
    }

    void saveChecked() throws IOException {
        write(path, GSON.toJson(data).getBytes(StandardCharsets.UTF_8));
    }

    static void write(Path path, byte[] json) throws IOException {
        Files.createDirectories(path.getParent());
        Path tmp = Files.createTempFile(path.getParent(), "yachiyoc-", ".tmp");
        try {
            Files.write(tmp, json);
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException atomicFailed) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private void normalize() {
        if (data.moonFavorites == null) data.moonFavorites = new ConfigData().moonFavorites;
        if (data.prefix == null || data.prefix.isBlank()) {
            data.prefix = "--";
        }
        if (data.openKey <= 0) {
            data.openKey = 265;
        }
        if (data.language == null || data.language.isBlank()) {
            data.language = "zh_cn";
        }
        if (data.moduleStates == null) {
            data.moduleStates = new java.util.LinkedHashMap<>();
        }
        if (data.moduleSettings == null) {
            data.moduleSettings = new java.util.LinkedHashMap<>();
        }
        // Earlier Moon builds stored only the toolbar mute switch.
        if (data.moonMuted) {
            data.moduleSettings.computeIfAbsent("config", ignored -> new LinkedHashMap<>())
                    .putIfAbsent("moon_sound", new JsonPrimitive(false));
            data.moonMuted = false;
        }
        if (data.hudElements == null) {
            data.hudElements = new java.util.ArrayList<>();
        }
        migrateLineWidthDefaults();
        migrateTracerRangeDefault();
        migrateNameTagRangeDefault();
        migrateHandRender();
        migrateTargetEsp();
    }

    /** 连线宽度默认值从 2.0 改为 0.5；只迁移旧默认值，用户后来设置的 2.0 会保留。 */
    private void migrateLineWidthDefaults() {
        if (data.configVersion >= 1) {
            return;
        }
        data.configVersion = 1;
        migrateLineWidth("tracers", "width");
        migrateLineWidth("storage_esp", "line_width");
    }

    private void migrateLineWidth(String module, String key) {
        Map<String, JsonElement> settings = data.moduleSettings.get(module);
        if (settings == null) {
            return;
        }
        JsonElement element = settings.get(key);
        if (element instanceof JsonPrimitive primitive && primitive.isNumber()
                && Math.abs(primitive.getAsDouble() - 2.0D) < 1.0E-6D) {
            settings.put(key, new JsonPrimitive(0.5D));
        }
    }

    /** 实体连线的旧默认 96 / 旧上限 192 改成 512（最大值 = 全量已加载）。 */
    private void migrateTracerRangeDefault() {
        if (data.configVersion >= 2) {
            return;
        }
        data.configVersion = 2;
        Map<String, JsonElement> settings = data.moduleSettings.get("tracers");
        if (settings == null) {
            return;
        }
        JsonElement element = settings.get("range");
        if (element instanceof JsonPrimitive primitive && primitive.isNumber()) {
            double value = primitive.getAsDouble();
            if (Math.abs(value - 96.0D) < 1.0E-6D || Math.abs(value - 192.0D) < 1.0E-6D) {
                settings.put("range", new JsonPrimitive(512.0D));
            }
        }
    }

    /** 名字标签旧默认 96 改成 512（最大值 = 全量已加载）。 */
    private void migrateNameTagRangeDefault() {
        if (data.configVersion >= 3) {
            return;
        }
        data.configVersion = 3;
        Map<String, JsonElement> settings = data.moduleSettings.get("nametags");
        if (settings == null) {
            return;
        }
        JsonElement element = settings.get("range");
        if (element instanceof JsonPrimitive primitive && primitive.isNumber()
                && Math.abs(primitive.getAsDouble() - 96.0D) < 1.0E-6D) {
            settings.put("range", new JsonPrimitive(512.0D));
        }
    }

    private void migrateTargetEsp() {
        Boolean wasEnabled = data.moduleStates.remove("target_esp");
        var legacy = data.moduleSettings.remove("target_esp");
        if (wasEnabled == null && legacy == null) return;

        var aura = data.moduleSettings.computeIfAbsent("aura", id -> new LinkedHashMap<>());
        if (wasEnabled != null) aura.putIfAbsent("esp_enabled", new JsonPrimitive(wasEnabled));
        if (legacy == null) return;

        // Existing Aura settings take precedence over data from the standalone module.
        legacy.forEach((key, value) -> {
            if (key.startsWith("esp_") || key.startsWith("key:esp_")) aura.putIfAbsent(key, value);
        });
        var binding = legacy.get("bind");
        if (binding instanceof JsonPrimitive key && key.isNumber() && key.getAsInt() > 0) {
            aura.putIfAbsent("key:esp_enabled", key);
        }
    }

    private void migrateHandRender() {
        Boolean wasEnabled = data.moduleStates.remove("hand_render");
        Map<String, JsonElement> legacy = data.moduleSettings.remove("hand_render");
        if (wasEnabled == null && legacy == null) return;
        if (legacy == null) legacy = Map.of();
        var handView = data.moduleSettings.computeIfAbsent("hand_view", id -> new LinkedHashMap<>());

        JsonElement balloon = handView.get("balloon");
        if (balloon == null || balloon.isJsonNull()) {
            JsonElement oldBalloon = legacy.get("balloon");
            boolean showBalloon = Boolean.TRUE.equals(wasEnabled)
                    && (oldBalloon == null || !oldBalloon.isJsonPrimitive() || oldBalloon.getAsBoolean());
            handView.put("balloon", new JsonPrimitive(showBalloon));
            if (showBalloon) data.moduleStates.put("hand_view", true);
        }

        for (String key : List.of("balloon_size", "rope_length", "can_pop", "respawn_delay",
                "key:balloon", "key:can_pop")) {
            JsonElement value = legacy.get(key);
            if (value != null && value.isJsonPrimitive()) handView.putIfAbsent(key, value);
        }

        JsonElement oldBind = legacy.get("bind");
        JsonElement handViewBind = handView.get("bind");
        if (oldBind instanceof JsonPrimitive key && key.isNumber() && key.getAsInt() > 0
                && (handViewBind == null || !handViewBind.isJsonPrimitive() || handViewBind.getAsInt() <= 0)) {
            handView.put("bind", oldBind);
            JsonElement trigger = legacy.get("trigger");
            if (trigger != null && trigger.isJsonPrimitive()) handView.put("trigger", trigger);
        }
    }

    private void backupBrokenFile() {
        try {
            String name = path.getFileName() + ".broken-" + LocalDateTime.now().format(STAMP);
            Files.move(path, path.resolveSibling(name), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) {
        }
    }
}
