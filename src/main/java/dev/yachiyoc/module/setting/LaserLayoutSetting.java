package dev.yachiyoc.module.setting;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.yachiyoc.render.LaserBeam;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Persistent, independent overrides. Toggling a target never discards its layout. */
public final class LaserLayoutSetting extends Setting<Map<String, List<LaserBeam>>> {
    public LaserLayoutSetting(String owner) {
        super(owner, "layouts", Map.of());
        visibleWhen(() -> false);
    }

    @Override public String displayValue() {
        return Integer.toString(get().size());
    }

    @Override public JsonElement toJson() {
        var root = new JsonObject();
        get().forEach((id, beams) -> {
            var array = new JsonArray();
            for (var beam : beams) {
                var row = new JsonObject();
                row.addProperty("x", beam.x());
                row.addProperty("y", beam.y());
                row.addProperty("z", beam.z());
                row.addProperty("width", beam.width());
                row.addProperty("color", beam.color());
                array.add(row);
            }
            root.add(id, array);
        });
        return root;
    }

    @Override public void fromJson(JsonElement json) {
        var parsed = decode(json);
        if (parsed != null) set(parsed);
    }

    public static boolean valid(JsonElement json) {
        return decode(json) != null;
    }

    private static Map<String, List<LaserBeam>> decode(JsonElement json) {
        if (json == null || !json.isJsonObject()) return null;
        var result = new LinkedHashMap<String, List<LaserBeam>>();
        try {
            for (var entry : json.getAsJsonObject().entrySet()) {
                var id = Identifier.tryParse(entry.getKey());
                if (id == null || !id.toString().equals(entry.getKey()) || !entry.getValue().isJsonArray()) return null;
                var array = entry.getValue().getAsJsonArray();
                if (array.isEmpty() || array.size() > LaserBeam.MAX_BEAMS) return null;
                var beams = new ArrayList<LaserBeam>(array.size());
                for (var element : array) {
                    if (!element.isJsonObject()) return null;
                    var row = element.getAsJsonObject();
                    beams.add(new LaserBeam(number(row, "x").getAsDouble(), number(row, "y").getAsDouble(),
                            number(row, "z").getAsDouble(), number(row, "width").getAsDouble(),
                            Integer.parseInt(number(row, "color").getAsString())));
                }
                result.put(entry.getKey(), List.copyOf(beams));
            }
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        return Map.copyOf(result);
    }

    private static JsonPrimitive number(JsonObject row, String key) {
        if (row.get(key) instanceof JsonPrimitive p && p.isNumber()) return p;
        throw new IllegalArgumentException(key);
    }
}
