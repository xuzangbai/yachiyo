package dev.yachiyoc.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.Keybinds;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;
import java.util.List;

/** A field's local definition determines whether it can be imported and which section owns it. */
final class ProfileValues {
    record Change(Runnable apply, Runnable undo) {}

    private static boolean included(Module module, Setting<?> setting) {
        if (setting instanceof ButtonSetting || setting instanceof StringSetting text && text.isLocalOnly()) return false;
        return module.toggleable() || setting != module.bind && setting != module.trigger;
    }

    private static boolean key(Module module, Setting<?> setting) {
        return setting instanceof BindSetting || setting == module.trigger;
    }

    static JsonObject capture(Module module) {
        var entry = new JsonObject();
        if (module.toggleable()) entry.addProperty("enabled", module.enabled());
        var settings = new JsonObject();
        var keys = new JsonObject();
        for (var setting : module.settings()) {
            if (!included(module, setting)) continue;
            (key(module, setting) ? keys : settings).add(setting.id(), setting.toJson());
            // Explicit -1 clears an old binding. Missing fields in an older file keep their values.
            if (Module.bindable(setting)) keys.addProperty("key:" + setting.id(), module.bindOf(setting));
        }
        entry.add("settings", settings);
        entry.add("keys", keys);
        return entry;
    }

    private static JsonObject section(JsonObject entry, String id) {
        if (!entry.has(id)) return new JsonObject();
        if (!entry.get(id).isJsonObject()) throw new ModuleProfiles.Problem("invalid_file");
        return entry.getAsJsonObject(id);
    }

    static boolean plan(Module module, JsonObject entry, boolean importKeys, List<Change> changes) {
        var settings = section(entry, "settings");
        var keys = importKeys ? section(entry, "keys") : new JsonObject();
        boolean matched = false;
        for (var setting : module.settings()) {
            if (!included(module, setting)) continue;
            JsonElement next = (key(module, setting) ? keys : settings).get(setting.id());
            if (next != null) {
                JsonElement old = setting.toJson();
                if (!valid(setting, next, old)) throw new ModuleProfiles.Problem("invalid_value", module.id(), setting.id());
                if (!old.equals(next)) changes.add(new Change(() -> setting.fromJson(next), () -> setting.fromJson(old)));
                matched = true;
            }
            JsonElement binding = keys.get("key:" + setting.id());
            if (Module.bindable(setting) && binding != null) {
                if (!keyCode(binding)) throw new ModuleProfiles.Problem("invalid_value", module.id(), "key:" + setting.id());
                int old = module.bindOf(setting), code = binding.getAsInt();
                if (old != code) changes.add(new Change(() -> module.setBind(setting, code), () -> module.setBind(setting, old)));
                matched = true;
            }
        }
        if (module.toggleable() && entry.has("enabled")) {
            JsonElement state = entry.get("enabled");
            if (!(state instanceof JsonPrimitive p && p.isBoolean())) {
                throw new ModuleProfiles.Problem("invalid_value", module.id(), "enabled");
            }
            boolean old = module.enabled(), next = p.getAsBoolean();
            if (old != next) changes.add(new Change(() -> module.setEnabled(next), () -> module.setEnabled(old)));
            matched = true;
        }
        return matched;
    }

    private static boolean valid(Setting<?> setting, JsonElement value, JsonElement old) {
        if (setting instanceof RegistryListSetting) return identifiers(value);
        if (setting instanceof LaserLayoutSetting) return LaserLayoutSetting.valid(value);
        // The printer stores a map of block ids to replacement lists.
        if (old.isJsonObject()) return value.isJsonObject() && value.getAsJsonObject().entrySet().stream()
                .allMatch(row -> Identifier.tryParse(row.getKey()) != null && identifiers(row.getValue()));
        if (!(value instanceof JsonPrimitive p)) return false;
        if (setting instanceof BindSetting) return keyCode(value);
        if (setting instanceof BoolSetting) return p.isBoolean();
        if (setting instanceof ColorSetting) return integer(value);
        if (setting instanceof DoubleSetting number) {
            if (!p.isNumber()) return false;
            double v = p.getAsDouble();
            return Double.isFinite(v) && v >= number.min() && v <= number.max();
        }
        if (!p.isString()) return false;
        if (setting instanceof EnumSetting<?> choice)
            return Arrays.stream(choice.values()).anyMatch(e -> e.name().equalsIgnoreCase(p.getAsString()));
        if (setting instanceof FontSetting font)
            return font.options().stream().anyMatch(option -> option.id().equals(p.getAsString()));
        return setting instanceof StringSetting;
    }

    private static boolean identifiers(JsonElement element) {
        if (!element.isJsonArray()) return false;
        for (JsonElement item : element.getAsJsonArray()) {
            if (!(item instanceof JsonPrimitive p && p.isString()) || Identifier.tryParse(p.getAsString()) == null)
                return false;
        }
        return true;
    }

    private static boolean integer(JsonElement value) {
        if (!(value instanceof JsonPrimitive p && p.isNumber())) return false;
        try { Integer.parseInt(p.getAsString()); return true; }
        catch (NumberFormatException e) { return false; }
    }

    private static boolean keyCode(JsonElement value) {
        if (!integer(value)) return false;
        int code = value.getAsInt();
        return code == -1 || code > 0 && code <= GLFW.GLFW_KEY_LAST || Keybinds.isMouse(code);
    }

    private ProfileValues() {}
}
