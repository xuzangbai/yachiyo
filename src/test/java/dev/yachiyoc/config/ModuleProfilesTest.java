package dev.yachiyoc.config;

import com.google.gson.JsonParser;
import dev.yachiyoc.command.ProfileFilters;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.module.TriggerMode;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

public final class ModuleProfilesTest {
    private static final class Sample extends Module {
        final BoolSetting visible = add(new BoolSetting(id(), "visible", false));
        final DoubleSetting radius = add(new DoubleSetting(id(), "radius", 2, 1, 6, .1));
        final BindSetting action = add(new BindSetting(id(), "action", -1));
        final StringSetting local = add(new StringSetting(id(), "local", "private").localOnly());
        final RegistryListSetting list = add(new RegistryListSetting(id(), "items", RegistryKind.ITEM, List.of()));
        int starts, stops;
        Sample(String id) {
            super(id, ModuleCategory.PLAYER);
            list.visibleWhen(() -> false);
            add(new ButtonSetting(id, "button", () -> { throw new AssertionError(); }));
        }
        @Override public Text name() { return Text.literal(id().equals("aura") ? "杀戮光环" : "Auto Eat"); }
        @Override public void onEnable() { starts++; }
        @Override public void onDisable() { stops++; }
    }

    public static void main(String[] args) throws IOException {
        if (!ModuleProfilesTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        Path dir = Files.createTempDirectory(Path.of("."), "profiles-");
        firstLaunch(dir.resolve("fresh/yachiyoc.json"));
        var config = new ConfigManager(dir.resolve("yachiyoc.json"));
        var registry = new ModuleRegistry();
        var first = new Sample("aura");
        var second = new Sample("auto_eat");
        registry.register(first);
        registry.register(second);
        ProfileFilters.verify(registry.all());
        var profiles = new ModuleProfiles(config, registry);
        var all = Set.of("aura", "auto_eat");
        first.setEnabled(true);
        first.bind.setKey(70);
        first.trigger.set(TriggerMode.HOLD);
        first.action.setKey(1003);
        first.visible.set(true);
        first.list.toggle("minecraft:apple");
        second.radius.set(5.0);
        assert profiles.save("副本", all) == 2;
        assert profiles.save("单个.json", Set.of(first.id())) == 1;
        assert profiles.contents("单个").equals(Set.of(first.id()));
        assert profiles.files().size() == 2;
        assert !Files.exists(config.path());
        Path file = profiles.folder().resolve("副本.json");
        String json = Files.readString(file);
        for (String key : List.of("local", "private", "button", "hudElements", "openKey", "prefix", "moduleStates"))
            assert !json.contains("\"" + key + "\"") : key;

        first.setEnabled(false);
        first.bind.setKey(71);
        first.trigger.set(TriggerMode.TOGGLE);
        first.action.setKey(1004);
        first.setBind(first.visible, 82);
        first.visible.set(false);
        first.list.clear();
        first.local.set("keep");
        second.radius.set(3.0);
        config.data().prefix = "!!";
        config.data().guiWidth = 421;
        registry.save(config.data());
        assert profiles.load("副本", Set.of("aura"), false) == 1;
        assert first.enabled() && first.starts == 2 && first.stops == 1;
        assert first.visible.get() && first.list.contains("minecraft:apple") && first.local.get().equals("keep");
        assert first.bind.get() == 71 && first.action.get() == 1004 && first.trigger.get() == TriggerMode.TOGGLE;
        assert first.bindOf(first.visible) == 82 && second.radius.get() == 3.0;
        var reloaded = new ConfigManager(config.path());
        reloaded.load();
        var data = reloaded.data();
        assert data.prefix.equals("!!") && data.guiWidth == 421 && data.moduleStates.get("aura");
        assert data.moduleSettings.get("aura").get("key:visible").getAsInt() == 82;
        assert data.moduleSettings.get("auto_eat").get("radius").getAsDouble() == 3.0;
        assert profiles.load("单个", all, true) == 1;
        assert first.bindOf(first.visible) == -1 && first.bind.get() == 70 && first.action.get() == 1003;
        assert first.trigger.get() == TriggerMode.HOLD && first.starts == 2 && second.radius.get() == 3.0;
        assert !config.data().moduleSettings.get("aura").containsKey("key:visible");

        var root = JsonParser.parseString(json).getAsJsonObject();
        var modules = root.getAsJsonObject("modules");
        var fields = modules.getAsJsonObject("aura").getAsJsonObject("settings");
        fields.addProperty("local", "other");
        fields.addProperty("bind", 90);
        fields.addProperty("visible", false);
        fields.remove("radius");
        modules.getAsJsonObject("auto_eat").getAsJsonObject("settings").addProperty("radius", "bad");
        Files.writeString(file, root.toString());
        String before = Files.readString(config.path());
        reject(() -> profiles.load("副本", all, true));
        assert first.visible.get() && Files.readString(config.path()).equals(before);
        first.radius.set(4.2);
        assert profiles.load("副本", Set.of("aura"), false) == 1;
        assert !first.visible.get() && first.radius.get() == 4.2 && first.bind.get() == 70 && first.local.get().equals("keep");
        reject(() -> profiles.load("单个", Set.of("auto_eat"), true));
        reject(() -> profiles.save("单个", Set.of()));
        reject(() -> profiles.load("missing", all, false));
        for (String name : List.of("../escape", "x\\y", "C:abc", "a/../b", "NUL", "", "a.", "com1.json"))
            reject(() -> profiles.save(name, all));
        for (String bad : List.of("[", "{}", "{\"version\":2,\"modules\":{}}", "x".repeat(2 * 1024 * 1024 + 1))) {
            Files.writeString(file, bad);
            reject(() -> profiles.load("副本", all, true));
        }

        // A failed main-config write must not leave the live client half switched.
        Files.writeString(file, json);
        Files.delete(config.path());
        Files.createDirectory(config.path());
        try {
            profiles.load("副本", all, true);
            throw new AssertionError("Save failure was swallowed");
        } catch (IOException expected) {
            assert first.radius.get() == 4.2 && !first.visible.get() && second.radius.get() == 3.0;
            assert !config.data().moduleSettings.get("aura").get("visible").getAsBoolean();
        }
        System.out.println("Module profiles passed: filters, persistence, local settings, keybinds, validation and rollback");
    }

    private static void firstLaunch(Path path) throws IOException {
        var fresh = new ConfigManager(path);
        fresh.load();
        var registry = new ModuleRegistry();
        var lines = new Module("tracers", ModuleCategory.RENDER) {
            final DoubleSetting width = add(new DoubleSetting(id(), "width", .5, .1, 12, .1));
        };
        registry.register(lines);
        var profiles = new ModuleProfiles(fresh, registry);
        lines.width.set(2.0);
        profiles.save("lines", Set.of("tracers"));
        lines.width.set(.5);
        profiles.load("lines", Set.of("tracers"), true);
        var nextLaunch = new ConfigManager(path);
        nextLaunch.load();
        assert nextLaunch.data().moduleSettings.get("tracers").get("width").getAsDouble() == 2.0
                : "First-run import was mistaken for a legacy default";
    }

    private interface Operation { void run() throws IOException; }
    private static void reject(Operation op) throws IOException {
        try { op.run(); throw new AssertionError("Invalid profile operation accepted"); }
        catch (ModuleProfiles.Problem expected) { }
    }
}
