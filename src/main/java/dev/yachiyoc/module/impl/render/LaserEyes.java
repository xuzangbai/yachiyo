package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.render.LaserBeam;
import dev.yachiyoc.render.LaserEyesRenderer;
import dev.yachiyoc.render.LaserPreset;
import dev.yachiyoc.ui.LaserEyesScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.*;

public final class LaserEyes extends RenderModule {
    public static final String SELF = "yachiyoc:self";
    public static final String PLAYERS = "minecraft:player";
    private final BoolSetting self, players, firstPerson;
    private final DoubleSetting length, glow, range, speed, firstPersonDistance;
    private final EnumSetting<LaserPreset> preset;
    private final RegistryListSetting entities;
    private final LaserLayoutSetting layouts;

    private final Map<EntityType<?>, List<LaserBeam>> enabledTypes = new IdentityHashMap<>();
    private List<String> cachedIds = List.of();
    private Map<String, List<LaserBeam>> cachedLayouts;
    private static final List<LaserBeam> PLAYER_PAIR = LaserBeam.defaults(PLAYERS, .6);

    public LaserEyes() {
        super("laser_eyes");
        add(new ButtonSetting(id(), "editor", () -> LaserEyesScreen.open(this),
                () -> Text.translatable("selectServer.edit")));
        preset = choice("preset", LaserPreset.class, LaserPreset.FLOW);
        speed = number("speed", 1, .1, 3, .1);
        speed.visibleWhen(() -> preset.get() != LaserPreset.CLASSIC);
        self = toggle("self", true);
        players = toggle("players", false);
        firstPerson = toggle("first_person", true);
        firstPersonDistance = number("first_person_distance", 1.5, .2, 8, .1);
        firstPersonDistance.visibleWhen(firstPerson::get);
        length = number("length", 32, 1, 128, 1);
        glow = number("glow", 75, 0, 100, 1);
        range = number("range", 96, 8, 512, 1);
        for (var s : settings()) {
            if (s.owner().equals(id())) s.description(() -> Text.translatable(s.translationKey() + ".description"));
        }
        // The editor owns both the complete type picker and the per-type offsets.
        entities = selection("entities", RegistryKind.ENTITY);
        entities.visibleWhen(() -> false);
        layouts = add(new LaserLayoutSetting(id()));
    }

    public Set<String> targets() {
        var result = new LinkedHashSet<>(entities.selected());
        result.remove(SELF);
        result.remove(PLAYERS);
        if (self.get()) result.add(SELF);
        if (players.get()) result.add(PLAYERS);
        return result;
    }

    public Map<String, List<LaserBeam>> layouts() { return layouts.get(); }
    public double length() { return length.get(); }
    public double glow() { return glow.get() / 100; }
    public double speed() { return speed.get(); }
    public LaserPreset preset() { return preset.get(); }

    public void apply(Set<String> targets, Map<String, List<LaserBeam>> overrides, LaserPreset style) {
        apply(targets, overrides);
        preset.set(style);
    }

    public void apply(Set<String> targets, Map<String, List<LaserBeam>> overrides) {
        self.set(targets.contains(SELF));
        players.set(targets.contains(PLAYERS));
        entities.clear();
        for (String id : targets) {
            if (!id.equals(SELF) && !id.equals(PLAYERS)) entities.selected().add(id);
        }
        var snapshot = new LinkedHashMap<String, List<LaserBeam>>();
        overrides.forEach((id, beams) -> snapshot.put(id, List.copyOf(beams)));
        layouts.set(Map.copyOf(snapshot));
    }

    @Override public void renderWorld(MinecraftClient client) {
        var frame = preset().frame(glow(), speed());
        if (self.get()) draw(client, client.player, layouts.get().getOrDefault(SELF, PLAYER_PAIR), frame);
        if (!players.get() && entities.count() == 0) return;

        if (entities.count() != 0 && (cachedLayouts != layouts.get() || !cachedIds.equals(entities.selected())))
            refreshTypes();
        var others = layouts.get().getOrDefault(PLAYERS, PLAYER_PAIR);
        double maxSq = range.get() >= range.max() ? Double.POSITIVE_INFINITY : range.get() * range.get();
        Iterable<? extends Entity> candidates = entities.count() == 0 ? client.world.getPlayers() : client.world.getEntities();
        for (var entity : candidates) {
            if (entity == client.player) continue;
            var beams = entity.getType() == EntityType.PLAYER
                    ? (players.get() ? others : null) : enabledTypes.get(entity.getType());
            if (beams != null && entity.squaredDistanceTo(client.player) <= maxSq) draw(client, entity, beams, frame);
        }
    }

    private void refreshTypes() {
        cachedLayouts = layouts.get();
        cachedIds = List.copyOf(entities.selected());
        enabledTypes.clear();
        for (String id : cachedIds) {
            var key = Identifier.tryParse(id);
            if (key == null) continue;
            var type = Registries.ENTITY_TYPE.getOptionalValue(key).orElse(null);
            if (type == null || type == EntityType.PLAYER) continue;
            var custom = cachedLayouts.get(id);
            enabledTypes.put(type, custom != null ? custom : LaserBeam.defaults(id, type.getWidth()));
        }
    }

    private void draw(MinecraftClient client, Entity entity, List<LaserBeam> beams, LaserPreset.Frame frame) {
        if (!entity.isAlive()) return;
        var camera = client.gameRenderer.getCamera();
        if (!firstPerson.get() && camera.getFocusedEntity() == entity && !camera.isThirdPerson()) return;
        LaserEyesRenderer.draw(client, entity, beams, length(), firstPersonDistance.get(), frame);
    }
}
