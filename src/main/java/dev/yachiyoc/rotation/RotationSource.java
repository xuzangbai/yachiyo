package dev.yachiyoc.rotation;

import java.util.ArrayList;
import java.util.List;

/** One global rank per module or action. Plain module IDs keep their old saved positions. */
public enum RotationSource {
    ELYTRA_TAKEOFF("auto_elytra", "takeoff"),
    ELYTRA_AVOIDANCE("auto_elytra", "avoidance"),
    AURA("aura"),
    AUTO_ELYTRA("auto_elytra"),
    PACKET_MINE("packet_mine_plus"),
    AUTO_FENCE_GATE("auto_fence_gate"),
    AUTO_FILL("auto_fill"),
    MAP_PRINT("map_art", "print"),
    MAP_PATH("map_art", "path"),
    PRINTER("schematic_printer"),
    ELYTRA_CONTROL("elytra_control");

    public static final List<RotationSource> DEFAULTS = List.of(values());
    public final String id;
    public final String moduleId;

    RotationSource(String id) {
        this(id, null);
    }

    RotationSource(String moduleId, String action) {
        this.moduleId = moduleId;
        id = action == null ? moduleId : moduleId + "." + action;
    }

    public boolean isAction() { return !id.equals(moduleId); }
    public boolean belongsTo(RotationSource source) { return this == source || moduleId.equals(source.id); }

    public static List<RotationSource> normalize(List<String> ids) {
        var ordered = new ArrayList<RotationSource>();
        if (ids != null) {
            for (String id : ids) {
                if (MAP_PRINT.moduleId.equals(id)) id = MAP_PRINT.id;
                for (var item : DEFAULTS) if (item.id.equals(id) && !ordered.contains(item)) ordered.add(item);
            }
        }
        // Insert a new action before its next existing default neighbour without reordering old entries.
        for (var item : DEFAULTS) {
            if (ordered.contains(item)) continue;
            int at = ordered.size();
            if (item == MAP_PATH) {
                // Keep the old map rank even when it was moved below the ordinary printer.
                at = ordered.indexOf(MAP_PRINT) + 1;
            } else if (item.isAction()) {
                for (int i = item.ordinal() + 1; i < DEFAULTS.size(); i++) {
                    int anchor = ordered.indexOf(DEFAULTS.get(i));
                    if (anchor >= 0) { at = anchor; break; }
                }
            }
            ordered.add(at, item);
        }
        return List.copyOf(ordered);
    }

    public static List<String> ids(List<RotationSource> sources) {
        return sources.stream().map(source -> source.id).toList();
    }
}
