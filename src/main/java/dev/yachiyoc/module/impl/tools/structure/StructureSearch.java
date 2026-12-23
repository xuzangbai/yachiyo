package dev.yachiyoc.module.impl.tools.structure;

import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.structure.*;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.*;
import net.minecraft.world.chunk.*;
import net.minecraft.world.gen.chunk.placement.*;

import java.util.*;
import java.util.function.Consumer;

final class StructureSearch {
    static final int WORLD_EDGE = 29_999_984;
    // ChunkGenerator.addStructureReferences only links starts within this square (8 chunks in 1.21.11).
    private static final int REFERENCE_REACH = ChunkSectionPos.getBlockCoord(ChunkGenerationSteps.GENERATION
            .get(ChunkStatus.STRUCTURE_REFERENCES).getAdditionalLevel(ChunkStatus.STRUCTURE_STARTS));
    // Vanilla end cities recurse at most eight levels. A level's horizontal pieces plus
    // the final bridge-to-ship offset fit conservatively within 128 blocks per level.
    private static final int SHIP_SEARCH_MARGIN = 8 * 128;
    record Hit(StructureStart start, StructureResult result, BlockBox lootBounds) {}

    private final ServerWorld world;
    private final StructurePlacementCalculator calculator;
    private final List<StructurePlacement> placements;
    private final StructureFilter filter;
    private final int x, z;
    private final Runnable check;

    StructureSearch(ServerWorld world, int x, int z, StructureFilter filter, Runnable check) {
        this.world = world;
        this.x = x;
        this.z = z;
        this.check = check;
        this.filter = filter;
        calculator = world.getChunkManager().getStructurePlacementCalculator();
        var registry = world.getRegistryManager().getOrThrow(RegistryKeys.STRUCTURE);
        for (var id : filter.ids())
            if (!registry.containsId(Identifier.of(id))) throw new IllegalArgumentException(id);
        var biomes = world.getChunkManager().getChunkGenerator().getBiomeSource().getBiomes();
        placements = calculator.getStructureSets().stream().map(entry -> entry.value())
                .filter(set -> set.structures().stream()
                        .anyMatch(e -> filter.includes(e.structure().getKey().orElseThrow().getValue().toString())
                                && e.structure().value().getValidBiomes().stream().anyMatch(biomes::contains)))
                .map(StructureSet::placement).distinct().toList();
    }

    List<Hit> find(int range, int count, Set<String> excluded) {
        return find(List.of(this), range, count, excluded);
    }

    static List<Hit> find(List<StructureSearch> dimensions, int range, int count, Set<String> excluded) {
        if (dimensions.isEmpty()) return List.of();
        var hits = new ArrayList<Hit>();
        var origin = dimensions.getFirst();
        int limit = count == 0 ? range : dimensions.stream().mapToInt(StructureSearch::maxRadius).max().orElse(0);
        int previous = -1;
        for (int radius = Math.min(count == 0 ? range : 128, limit); ; radius = Math.min(radius * 2, limit)) {
            for (var scan : dimensions) {
                int margin = scan.filter.ships() ? SHIP_SEARCH_MARGIN : 0;
                scan.collect(previous < 0 ? -1 : previous + margin, radius + margin, excluded, hits);
            }
            long radiusSq = (long)radius * radius;
            // Starts in the margin can own a nearer ship, or a ship outside this disk.
            if (radius >= limit || hits.stream().filter(h -> h.result.position().distanceSq(origin.x, origin.z) <= radiusSq)
                    .limit(count).count() >= count) {
                hits.removeIf(h -> h.result.position().distanceSq(origin.x, origin.z) > radiusSq);
                break;
            }
            previous = radius;
        }
        hits.sort(Comparator.comparingLong((Hit h) -> h.result.position().distanceSq(origin.x, origin.z)).thenComparing(h -> h.result.key()));
        return count > 0 && hits.size() > count ? List.copyOf(hits.subList(0, count)) : hits;
    }

    private int maxRadius() {
        long furthest = 0;
        for (var placement : placements) {
            if (!(placement instanceof ConcentricRingsStructurePlacement rings))
                return (int)Math.ceil(Math.hypot(WORLD_EDGE + Math.abs((long)x), WORLD_EDGE + Math.abs((long)z)));
            for (var pos : calculator.getPlacementPositions(rings)) furthest = Math.max(furthest, distance(pos));
        }
        return (int)Math.ceil(Math.sqrt(furthest));
    }

    private void collect(int previous, int radius, Set<String> excluded, List<Hit> hits) {
        long outer = (long)radius * radius, inner = previous < 0 ? -1L : (long)previous * previous;
        Set<Long> tested = new HashSet<>();
        for (var placement : placements) {
            candidates(placement, radius, pos -> {
                long distance = distance(pos);
                if (distance <= inner || distance > outer || !tested.add(pos.toLong())) return;
                check.run();
                var proto = new ProtoChunk(pos, UpgradeData.NO_UPGRADE_DATA, world, world.getPalettesFactory(), null);
                world.getChunkManager().getChunkGenerator().setStructureStarts(world.getRegistryManager(),
                        calculator, world.getStructureAccessor(), proto, world.getStructureTemplateManager(), world.getRegistryKey());
                for (var start : proto.getStructureStarts().values()) {
                    if (!start.hasChildren()) continue;
                    addTargets(start, excluded, hits);
                }
            });
        }
    }

    private long distance(ChunkPos pos) {
        long dx = (long)pos.getCenterX() - x, dz = (long)pos.getCenterZ() - z;
        return dx * dx + dz * dz;
    }

    private void candidates(StructurePlacement p, int radius, Consumer<ChunkPos> accept) {
        if (p instanceof ConcentricRingsStructurePlacement rings) {
            for (var pos : calculator.getPlacementPositions(rings)) accept.accept(pos);
            return;
        }
        int minX = Math.max(-WORLD_EDGE, x - radius) >> 4, maxX = Math.min(WORLD_EDGE - 1, x + radius) >> 4;
        int minZ = Math.max(-WORLD_EDGE, z - radius) >> 4, maxZ = Math.min(WORLD_EDGE - 1, z + radius) >> 4;
        int step = p instanceof RandomSpreadStructurePlacement spread ? spread.getSpacing() : 1;
        for (int cx = Math.floorDiv(minX, step) * step; cx <= maxX; cx += step) {
            check.run();
            for (int cz = Math.floorDiv(minZ, step) * step; cz <= maxZ; cz += step) {
                if ((cz & 255) == 0) check.run();
                var pos = p instanceof RandomSpreadStructurePlacement spread ? spread.getStartChunk(world.getSeed(), cx, cz)
                        : new ChunkPos(cx, cz);
                if (pos.x >= minX && pos.x <= maxX && pos.z >= minZ && pos.z <= maxZ
                        && p.shouldGenerate(calculator, pos.x, pos.z)) accept.accept(pos);
            }
        }
    }

    private static boolean canPlacePiece(ChunkPos start, BlockBox box) {
        // A long bridge can put the entire ship outside the city's reach. Edge chunks can still place part of it.
        return box.intersectsXZ(start.getStartX() - REFERENCE_REACH, start.getStartZ() - REFERENCE_REACH,
                start.getEndX() + REFERENCE_REACH, start.getEndZ() + REFERENCE_REACH);
    }

    private void addTargets(StructureStart start, Set<String> excluded, List<Hit> hits) {
        var registry = world.getRegistryManager().getOrThrow(RegistryKeys.STRUCTURE);
        String id = registry.getId(start.getStructure()).toString();
        if (!filter.includes(id)) return;
        var chunk = start.getPos();
        BlockBox shipBox = null;
        if (id.equals("minecraft:end_city")) {
            for (var piece : start.getChildren()) {
                String template = piece.toNbt(StructureContext.from(world)).getString("Template", "");
                if ((template.equals("ship") || template.endsWith("/ship")) && canPlacePiece(chunk, piece.getBoundingBox())) {
                    shipBox = piece.getBoundingBox();
                    break;
                }
            }
        }
        var pos = chunk.getCenterAtY(start.getChildren().getFirst().getBoundingBox().getCenter().getY());
        String dimension = world.getRegistryKey().getValue().toString();
        var ship = shipBox == null ? null : StructureResult.Position.of(shipBox.getCenter());
        var parent = new StructureResult(dimension, id, chunk.x, chunk.z,
                StructureResult.Position.of(pos), ship, false, List.of());
        // Saved city entries already include their ship waypoint, including archives from older versions.
        if (excluded.contains(parent.key())) return;
        if (filter.matches(parent)) hits.add(new Hit(start, parent, null));
        if (filter.ships() && shipBox != null) {
            var vessel = new StructureResult(dimension, StructureFilter.SHIP_ID, chunk.x, chunk.z,
                    ship, null, false, List.of());
            if (!excluded.contains(vessel.key())) hits.add(new Hit(start, vessel, shipBox));
        }
    }
}
