package dev.yachiyoc.module.impl.tools.structure;

import net.minecraft.registry.RegistryKey;
import net.minecraft.util.Identifier;
import net.minecraft.world.World;
import java.util.*;

/** OR of registered structures and optional end-city variants. An empty selection matches nothing. */
record StructureFilter(Set<String> ids, boolean all, boolean withShip, boolean withoutShip, boolean ships) {
    static final String END_SHIP = "end_ship";
    static final String SHIP_ID = "minecraft:" + END_SHIP;
    static final String WITH_SHIP = "end_city/with_ship", NO_SHIP = "end_city/no_ship";
    static final List<RegistryKey<World>> DIMENSIONS = List.of(World.OVERWORLD, World.NETHER, World.END);
    static final List<String> OVERWORLD = List.of("ancient_city", "buried_treasure", "desert_pyramid", "igloo",
            "jungle_pyramid", "mansion", "mineshaft", "mineshaft_mesa", "monument", "ocean_ruin_cold", "ocean_ruin_warm",
            "pillager_outpost", "ruined_portal", "ruined_portal_desert", "ruined_portal_jungle", "ruined_portal_mountain",
            "ruined_portal_ocean", "ruined_portal_swamp", "shipwreck", "shipwreck_beached", "stronghold", "swamp_hut",
            "trail_ruins", "trial_chambers", "village_desert", "village_plains", "village_savanna", "village_snowy", "village_taiga");
    static final List<String> NETHER = List.of("bastion_remnant", "fortress", "nether_fossil", "ruined_portal_nether");
    static final List<String> END = List.of(WITH_SHIP, NO_SHIP, END_SHIP);

    static List<String> choices(RegistryKey<World> dim) {
        if (dim == World.OVERWORLD) return OVERWORLD;
        if (dim == World.NETHER) return NETHER;
        if (dim == World.END) return END;
        throw new IllegalArgumentException(dim.toString());
    }

    static StructureFilter of(Collection<String> selection) {
        var ids = new LinkedHashSet<String>();
        boolean all = false, with = false, without = false, ships = false;
        for (String value : selection) {
            if (value.isBlank()) { all = true; with = true; without = true; continue; }
            String id = Identifier.of(value.strip()).toString();
            switch (id) {
                case SHIP_ID -> { ships = true; ids.add("minecraft:end_city"); }
                case "minecraft:" + WITH_SHIP -> { with = true; ids.add("minecraft:end_city"); }
                case "minecraft:" + NO_SHIP -> { without = true; ids.add("minecraft:end_city"); }
                case "minecraft:end_city" -> { with = true; without = true; ids.add(id); }
                default -> ids.add(id);
            }
        }
        return new StructureFilter(Set.copyOf(ids), all, with, without, ships);
    }

    boolean includes(String type) { return all || ids.contains(type); }
    boolean matches(StructureResult result) {
        if (!includes(result.structure())) return false;
        if (!result.structure().equals("minecraft:end_city")) return true;
        return result.ship() == null ? withoutShip : withShip;
    }
}
