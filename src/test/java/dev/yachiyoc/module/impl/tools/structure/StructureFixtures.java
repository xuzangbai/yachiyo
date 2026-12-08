package dev.yachiyoc.module.impl.tools.structure;

import com.mojang.authlib.yggdrasil.ServicesKeySet;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.ApiServices;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkStatus;
import java.nio.file.Files;
import java.util.*;

public final class StructureFixtures {
    public static void run() throws Exception {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        net.minecraft.registry.Registries.bootstrap();
        // A connected client has already received static registry tags from its server.
        var packs = net.minecraft.resource.VanillaDataPackProvider.createClientManager();
        var data = new net.minecraft.server.SaveLoading.DataPacks(packs,
                net.minecraft.resource.DataConfiguration.SAFE_MODE, true, false).load();
        try (var resources = data.getSecond()) {
            var shared = net.minecraft.registry.ServerDynamicRegistryType.createCombinedDynamicRegistries()
                    .get(net.minecraft.registry.ServerDynamicRegistryType.STATIC);
            net.minecraft.registry.tag.TagGroupLoader.startReload(resources, shared).forEach(load -> load.apply());
        }
        var services = new ApiServices(null, ServicesKeySet.EMPTY, null, null, null);
        try (var server = PredictionServer.open(42L, Map.of(), services)) {
            var end = server.getWorld(World.END);
            var ids = end.getRegistryManager().getOrThrow(RegistryKeys.STRUCTURE).getIds();
            if (ids.size() != 34) throw new AssertionError(ids);
            var finder = new StructureSearch(end, 1600, 1600, StructureFilter.of(List.of("end_city")), () -> {});
            var hits = finder.find(1800, 0, Set.of());
            var ship = hits.stream().filter(h -> h.result().ship() != null).findFirst().orElseThrow();
            var city = hits.stream().filter(h -> h.result().ship() == null).findFirst().orElseThrow();
            var both = StructureFilter.of(StructureFilter.END);
            if (!both.matches(ship.result()) || !both.matches(city.result())
                    || StructureFilter.of(List.of(StructureFilter.WITH_SHIP)).matches(city.result())
                    || StructureFilter.of(List.of(StructureFilter.NO_SHIP)).matches(ship.result()))
                throw new AssertionError("End ship selection");
            var catalog = new HashSet<String>();
            for (var dimension : StructureFilter.DIMENSIONS) catalog.addAll(StructureFilter.of(StructureFilter.choices(dimension)).ids());
            if (!catalog.equals(ids.stream().map(Object::toString).collect(java.util.stream.Collectors.toSet())))
                throw new AssertionError("The picker must cover every registered vanilla structure");
            for (var hit : List.of(ship, city)) {
                var r = hit.result();
                var start = end.getChunk(r.chunkX(), r.chunkZ(), ChunkStatus.STRUCTURE_STARTS)
                        .getStructureStart(hit.start().getStructure());
                if (start == null || !start.hasChildren()) throw new AssertionError(r);
            }
            if (!finder.find(0, 1, Set.of()).getFirst().result().equals(hits.getFirst().result()))
                throw new AssertionError("Nearest disagrees with range");
            var excluded = Set.of(hits.getFirst().result().key());
            if (!finder.find(0, 1, excluded).getFirst().result().equals(hits.get(1).result()))
                throw new AssertionError("Previously returned structure repeated");
            var overworld = server.getOverworld();
            var treasure = new StructureSearch(overworld, 0, 0, StructureFilter.of(List.of("buried_treasure")),
                    () -> {}).find(0, 1, Set.of()).getFirst();
            var chests = server.trace.read(overworld, treasure.start(), treasure.result(), () -> {});
            if (chests.size() != 1 || !chests.getFirst().lootTable().equals("minecraft:chests/buried_treasure")
                    || chests.getFirst().items().stream().noneMatch(i -> i.id().equals("minecraft:heart_of_the_sea")))
                throw new AssertionError(chests);
            var recorded = treasure.result().withLoot(chests);
            var nether = server.getWorld(World.NETHER);
            var twoTypes = StructureFilter.of(List.of("fortress", "bastion_remnant"));
            var mixed = new StructureSearch(nether, -256, 384, twoTypes, () -> {}).find(700, 0, Set.of());
            var separately = new HashSet<String>();
            for (String id : twoTypes.ids()) {
                var one = new StructureSearch(nether, -256, 384, StructureFilter.of(List.of(id)), () -> {}).find(700, 0, Set.of());
                if (one.isEmpty()) throw new AssertionError("Missing fixture for " + id);
                one.forEach(hit -> separately.add(hit.result().key()));
            }
            if (mixed.size() != separately.size() || mixed.stream().anyMatch(h -> !separately.contains(h.result().key())))
                throw new AssertionError("Multi-select range differs from the union");
            var fortress = new StructureSearch(nether, -500, 750, StructureFilter.of(List.of("fortress")),
                    () -> {}).find(0, 1, Set.of()).getFirst();
            var shipChests = server.trace.read(end, ship.start(), ship.result(), () -> {});
            if (shipChests.stream().filter(c -> c.lootTable().equals("minecraft:chests/end_city_treasure")).count() < 2)
                throw new AssertionError(shipChests);
            var path = Files.createTempDirectory("finder-fixture-");
            try {
                var archive = new StructureArchive(path, "fixture", 42);
                archive.save(List.of(ship.result(), city.result(), recorded));
                if (!archive.load().get(recorded.key()).equals(recorded)) throw new AssertionError("Archive round trip");
                if (!new StructureArchive(path, "fixture", 43).load().isEmpty()) throw new AssertionError("Seed isolation");
                var folder = path.resolve("fixture");
                Files.createDirectories(folder.resolve("dim%0"));
                var points = folder.resolve("dim%0/waypoints.txt");
                Files.writeString(points, "waypoint:Home:H:0:64:0:1:false:0:gui.xaero_default:false:0:0:false\n");
                XaeroExport.write(path, "fixture", true, World.OVERWORLD, List.of(recorded));
                XaeroExport.write(path, "fixture", true, World.OVERWORLD, List.of(recorded));
                if (Files.readAllLines(points).size() != 3 || !Files.readString(points).contains("waypoint:Home:"))
                    throw new AssertionError("Duplicate points or lost user marker");
                XaeroExport.write(path, "fixture", true, World.NETHER, List.of(fortress.result()));
                XaeroExport.write(path, "fixture", true, World.END, List.of(ship.result().withLoot(shipChests), city.result()));
                if (!Files.readString(folder.resolve("dim%-1/waypoints.txt")).contains("YC/fortress")
                        || !Files.readString(folder.resolve("dim%1/waypoints.txt")).contains("YC/end_ship"))
                    throw new AssertionError("Wrong dimension");
            } finally {
                try (var entries = Files.walk(path)) {
                    for (var file : entries.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                }
            }
            System.out.println("Seed 42: ship " + ship.result().ship() + ", shipless city " + city.result().position()
                    + ", verified treasure chest " + chests.getFirst().position());
        }
        net.minecraft.util.Util.shutdownExecutors();
    }
}
