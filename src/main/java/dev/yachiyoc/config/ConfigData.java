package dev.yachiyoc.config;

import com.google.gson.JsonElement;
import dev.yachiyoc.item.HotbarSwitchSettings;
import dev.yachiyoc.item.ItemSwitchSettings;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Plain data model persisted as {@code config/yachiyoc.json}.
 * Keep this class free of Minecraft types so it stays stable across versions.
 */
public final class ConfigData {
    /** 配置结构版本，用于只跑一次的数据迁移。 */
    public int configVersion;
    public String prefix = "--";
    public int openKey = 265; // GLFW_KEY_UP
    /** Normalized ClickGUI position; negative means centered. */
    public float guiX = -1.0F;
    public float guiY = -1.0F;
    public float guiWidth = 760.0F;
    public float guiHeight = 440.0F;
    /** Highest priority first. Missing modules are appended in default order. */
    public java.util.List<String> rotationPriority = new java.util.ArrayList<>();
    public ItemSwitchSettings itemSwitch = ItemSwitchSettings.DEFAULT;
    public HotbarSwitchSettings hotbarSwitch = HotbarSwitchSettings.DEFAULT;
    public boolean moonGui = true;
    public boolean moonMuted, moonPaused, moonLake;
    public Set<String> moonFavorites = new LinkedHashSet<>(java.util.List.of(
            "crosshair", "zoom", "fullbright", "free_look", "skybox",
            "particles", "waypoints", "nametags", "sprint", "block_highlight"));
    /** auto | en_us | zh_cn */
    public String language = "zh_cn";
    public boolean vanillaHomeScreen;
    /** Library ID or absolute file path. Null picks the first entry, empty picks the built-in shader. */
    public String menuBackgroundVideo;
    public String menuBackgroundScene;
    public float menuBackgroundVolume = 0.1F;
    /** --debug 开着的功能名，默认空（全关）。 */
    public Set<String> debugFeatures = new LinkedHashSet<>();
    /** Local to this client, shared across worlds and excluded from module profiles. */
    public boolean himEnabled = true;
    public long himNextAllowedAtMs;

    public Map<String, Boolean> moduleStates = new LinkedHashMap<>();
    public Map<String, Map<String, JsonElement>> moduleSettings = new LinkedHashMap<>();
    public java.util.List<HudData> hudElements = new java.util.ArrayList<>();
    public boolean hudInitialized;

    public static final class HudData {
        public String type;
        public float x;
        public float y;
        public Map<String, JsonElement> settings = new LinkedHashMap<>();
    }
}
