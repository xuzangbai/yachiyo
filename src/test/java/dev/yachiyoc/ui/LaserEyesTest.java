package dev.yachiyoc.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.module.impl.render.LaserEyes;
import dev.yachiyoc.module.setting.LaserLayoutSetting;
import dev.yachiyoc.module.setting.Setting;
import dev.yachiyoc.render.LaserBeam;
import dev.yachiyoc.render.LaserGeometryChecks;
import dev.yachiyoc.render.LaserPreset;
import dev.yachiyoc.ui.LaserDraft.Axis;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.yachiyoc.module.impl.render.LaserEyes.PLAYERS;
import static dev.yachiyoc.module.impl.render.LaserEyes.SELF;

public final class LaserEyesTest {
    private static final String GUARDIAN = "minecraft:guardian";
    private static final int BLUE = 0xC04488FF;

    public static void main(String[] args) {
        if (!LaserEyesTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        draftAndPersistence();
        presetPersistence();
        limits();
        invalidLayouts();
        LaserGeometryChecks.verify();
        dev.yachiyoc.render.EntityPreviewChecks.run();
        System.out.println("Laser eyes passed for target selection, editing, presets, persistence, validation and geometry");
    }

    private static void draftAndPersistence() {
        var module = new LaserEyes();
        assert !module.enabled() && module.targets().equals(Set.of(SELF)) && module.layouts().isEmpty();
        var draft = new LaserDraft(module);
        draft.select(SELF, .6);
        var pair = draft.beams();
        assert pair.size() == 2 && pair.getFirst().x() < 0 && pair.getFirst().x() == -pair.getLast().x();
        draft.pick(-1);
        assert draft.index() == 1;
        draft.move(.1276, -.0412, .312);
        draft.set(Axis.WIDTH, .0762);
        draft.color(BLUE);
        var right = new LaserBeam(.128, -.041, .312, .076, BLUE);
        assert draft.beam().equals(right) && draft.beams().getFirst().equals(pair.getFirst());
        draft.matchStyle();
        var left = pair.getFirst();
        var custom = List.of(new LaserBeam(left.x(), left.y(), left.z(), .076, BLUE), right);
        assert draft.beams().equals(custom);

        draft.select(PLAYERS, .6);
        assert draft.index() == 0 && draft.beams().equals(pair);
        draft.add();
        assert draft.index() == 2;
        draft.reset();
        assert draft.index() == 0 && draft.beams().equals(pair) && !draft.overrides.containsKey(PLAYERS);
        draft.select(GUARDIAN, .85);
        assert draft.beams().size() == 1 && draft.beam().x() == 0;
        draft.color(0xFF22DD88);
        var guardian = draft.beams();
        draft.select(SELF, .6);
        assert draft.beams().equals(custom);
        draft.targets.remove(SELF);
        var targets = Set.of(PLAYERS, GUARDIAN, "minecraft:minecart", "example:custom_entity");
        draft.targets.addAll(targets);
        assert module.targets().equals(Set.of(SELF)) && module.layouts().isEmpty();
        module.apply(draft.targets, draft.overrides);
        draft.targets.clear();
        draft.reset();
        var layouts = Map.of(SELF, custom, GUARDIAN, guardian);
        assert module.targets().equals(targets) && module.layouts().equals(layouts);

        var data = new ConfigData();
        module.setEnabled(true);
        ModuleRegistry.saveModule(data, module);
        var settings = data.moduleSettings.get(module.id());
        assert !settings.get("self").getAsBoolean() && settings.get("players").getAsBoolean();
        assert settings.get("entities").getAsJsonArray().size() == 3;
        settings.put("length", new JsonPrimitive(45));
        settings.put("glow", new JsonPrimitive(20));
        var registry = new ModuleRegistry();
        var restored = new LaserEyes();
        registry.register(restored);
        registry.load(data);
        assert restored.enabled() && restored.length() == 45 && restored.glow() == .2;
        assert restored.targets().equals(targets) && restored.layouts().equals(layouts);
        var next = new LaserDraft(restored);
        next.targets.add(SELF);
        next.select(SELF, .6);
        assert next.beams().equals(custom) : "Disabling a target must preserve its layout";
        next.reset();
        assert next.beams().equals(pair) && next.overrides.equals(Map.of(GUARDIAN, guardian));
        assert restored.layouts().equals(layouts);
    }

    private static Setting<?> setting(LaserEyes module, String id) {
        return module.settings().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    private static void presetPersistence() {
        var module = new LaserEyes();
        var distance = setting(module, "first_person_distance");
        var speed = setting(module, "speed");
        assert module.preset() == LaserPreset.FLOW && module.speed() == 1 && speed.isVisible();
        assert distance.isVisible() && distance.get().equals(1.5);
        var targets = Set.of(SELF, GUARDIAN);
        var layouts = Map.of(SELF, List.of(new LaserBeam(.14, .02, .25, .06, BLUE)),
                PLAYERS, LaserBeam.defaults(PLAYERS, .6));
        module.apply(targets, layouts);
        speed.fromJson(new JsonPrimitive(2.5));
        distance.fromJson(new JsonPrimitive(3.5));
        setting(module, "first_person").fromJson(new JsonPrimitive(false));
        assert !distance.isVisible();

        var data = new ConfigData();
        for (var preset : LaserPreset.values()) {
            var draft = new LaserDraft(module);
            module.apply(draft.targets, draft.overrides, preset);
            assert module.preset() == preset && speed.isVisible() == (preset != LaserPreset.CLASSIC);
            assert module.targets().equals(targets) && module.layouts().equals(layouts);
            ModuleRegistry.saveModule(data, module);
            var saved = data.moduleSettings.get(module.id());
            assert saved.get("preset").getAsString().equals(preset.name());
            assert saved.get("speed").getAsDouble() == 2.5;
            assert saved.get("first_person_distance").getAsDouble() == 3.5;
            var registry = new ModuleRegistry();
            var restored = new LaserEyes();
            registry.register(restored);
            registry.load(data);
            assert restored.preset() == preset && restored.speed() == 2.5;
            var restoredDistance = setting(restored, "first_person_distance");
            assert !restoredDistance.isVisible() && restoredDistance.get().equals(3.5);
            assert restored.length() == 32 : "First-person visibility must not change beam length";
            assert restored.targets().equals(targets) && restored.layouts().equals(layouts);
        }

        // Older configurations have no preset or camera-distance settings.
        data.moduleSettings.get(module.id()).keySet().removeAll(Set.of("preset", "speed", "first_person_distance"));
        var registry = new ModuleRegistry();
        var legacy = new LaserEyes();
        registry.register(legacy);
        registry.load(data);
        assert legacy.preset() == LaserPreset.FLOW && legacy.speed() == 1;
        assert setting(legacy, "first_person_distance").get().equals(1.5);
        assert legacy.targets().equals(targets) && legacy.layouts().equals(layouts);
    }

    private static void limits() {
        var draft = new LaserDraft(new LaserEyes());
        draft.select(SELF, .6);
        draft.set(Axis.WIDTH, -1);
        assert draft.beam().width() == LaserBeam.MIN_WIDTH;
        draft.set(Axis.WIDTH, 20);
        draft.set(Axis.X, -50);
        draft.set(Axis.Y, 50);
        draft.set(Axis.Z, -.1378);
        var bounded = draft.beam();
        assert bounded.x() == -LaserBeam.LIMIT && bounded.y() == LaserBeam.LIMIT;
        assert bounded.z() == -.138 && bounded.width() == LaserBeam.MAX_WIDTH;
        for (var axis : Axis.values()) {
            draft.set(axis, Double.NaN);
            draft.set(axis, Double.POSITIVE_INFINITY);
        }
        assert draft.beam().equals(bounded);
        draft.color(BLUE);
        for (int i = 2; i < LaserBeam.MAX_BEAMS; i++) {
            draft.add();
            assert draft.index() == i && draft.beam().color() == BLUE && draft.beam().width() == bounded.width();
        }
        draft.add();
        assert draft.beams().size() == LaserBeam.MAX_BEAMS;
        assert draft.beams().stream().map(b -> List.of(b.x(), b.y())).distinct().count() == LaserBeam.MAX_BEAMS;
        draft.pick(LaserBeam.MAX_BEAMS);
        assert draft.index() == 0;
        draft.pick(-1);
        for (int i = LaserBeam.MAX_BEAMS; i >= 1; i--) {
            draft.remove();
            assert draft.beams().size() == Math.max(1, i - 1) && draft.index() == draft.beams().size() - 1;
        }
    }

    private static void invalidLayouts() {
        var setting = new LaserLayoutSetting("laser_eyes");
        setting.set(Map.of(SELF, LaserBeam.defaults(SELF, .6)));
        var valid = setting.toJson().getAsJsonObject();
        assert LaserLayoutSetting.valid(valid);
        for (String json : List.of("null", "[]", "{\"minecraft:cow\":{}}", "{\"minecraft:cow\":[]}",
                "{\"minecraft:cow\":[null]}", "{\"minecraft:cow\":[\"minecraft:stone\"]}")) {
            reject(setting, JsonParser.parseString(json));
        }
        var beams = valid.getAsJsonArray(SELF);
        for (String id : List.of("cow", "invalid id")) {
            var invalid = new JsonObject();
            invalid.add(id, beams);
            reject(setting, invalid);
        }
        var excessive = new JsonArray();
        for (int i = 0; i <= LaserBeam.MAX_BEAMS; i++) excessive.add(beams.get(0));
        var over = valid.deepCopy();
        over.add(GUARDIAN, excessive);
        reject(setting, over);
        for (String key : List.of("x", "y", "z", "width", "color")) {
            var bad = valid.deepCopy();
            var row = bad.getAsJsonArray(SELF).get(1).getAsJsonObject();
            row.remove(key);
            reject(setting, bad);
            row.addProperty(key, "1");
            reject(setting, bad);
            row.addProperty(key, 2147483648L);
            reject(setting, bad);
            row.add(key, JsonParser.parseString(key.equals("color") ? "2.5" : "1e999"));
            reject(setting, bad);
        }
        setting.fromJson(new JsonObject());
        assert setting.get().isEmpty();
    }

    private static void reject(LaserLayoutSetting setting, JsonElement invalid) {
        var before = setting.toJson();
        assert !LaserLayoutSetting.valid(invalid) : invalid;
        setting.fromJson(invalid);
        assert setting.toJson().equals(before) : "A bad beam changed the previous layout";
    }
}
