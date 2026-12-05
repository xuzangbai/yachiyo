package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.render.Render;
import dev.yachiyoc.render.ShapeMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Box;
import net.minecraft.world.chunk.ChunkStatus;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

final class FillOverlay {
    private record Marker(Box box, FillStore.Status status) {}
    private final Map<String, Marker> markers = new HashMap<>();

    void clear() {
        markers.clear();
    }

    // Scan loaded block entities only. Limit cold reads and keep disk access out of the render pass.
    void update(MinecraftClient mc, FillStore store, String scope) throws IOException {
        clear();
        var center = mc.player.getChunkPos();
        var eye = mc.player.getEyePos();
        int reads = 0;
        for (int x = center.x - 2; x <= center.x + 2; x++) {
            for (int z = center.z - 2; z <= center.z + 2; z++) {
                var chunk = mc.world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                for (var entity : chunk.getBlockEntities().values()) {
                    var pos = entity.getPos();
                    if (eye.squaredDistanceTo(pos.toCenterPos()) > 32 * 32) continue;
                    var state = entity.getCachedState();
                    var type = FillContainer.of(state);
                    if (type == null) continue;
                    var key = FillStore.key(scope, type.anchor(state, pos), type);
                    if (!store.loaded(key) && ++reads > 24) continue;
                    var entry = store.entry(key);
                    if (entry == null) continue;
                    var shape = state.getOutlineShape(mc.world, pos);
                    if (shape.isEmpty()) continue;
                    var box = shape.getBoundingBox().offset(pos);
                    var otherHalf = markers.get(key);
                    if (otherHalf != null) box = box.union(otherHalf.box);
                    markers.put(key, new Marker(box, entry.status()));
                }
            }
        }
    }

    void draw() {
        var api = Render.api();
        boolean previous = api.throughWalls();
        api.throughWalls(false);
        try {
            for (var marker : markers.values()) {
                int rgb = switch (marker.status) {
                    case VERIFIED -> 0x43ED9D;
                    case UNCHECKED -> 0xFFD054;
                    case MISMATCH -> 0xFF5369;
                };
                api.box(marker.box.expand(0.003), 0x42000000 | rgb, 0xFF000000 | rgb, ShapeMode.BOTH);
            }
        } finally {
            api.throughWalls(previous);
        }
    }
}
