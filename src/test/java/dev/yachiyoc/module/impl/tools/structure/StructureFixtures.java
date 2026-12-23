package dev.yachiyoc.module.impl.tools.structure;

import com.mojang.authlib.yggdrasil.ServicesKeySet;
import dev.yachiyoc.module.impl.tools.structure.StructureResult.Position;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ApiServices;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkStatus;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class StructureFixtures {
    private static PredictionServer openServer() throws Exception {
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
        return PredictionServer.open(42L, Map.of(), services, false);
    }

    private static void checkEndRings(ServerWorld vanilla) throws Exception {
        String address = "example.org:25565";
        var original = StructureFinder.Source.multiplayer(address, "");
        String enabled = "server/other.org\n" + original.scope();
        var patched = StructureFinder.Source.multiplayer(address, enabled);
        if (original.fixEndRings() || !patched.fixEndRings() || StructureFinder.Source.multiplayer("example.org", enabled).fixEndRings()
                || !original.scope().equals(patched.scope()) || !original.archiveScope().equals("server/" + address)
                || StructureArchive.id(original.archiveScope(), 42).equals(StructureArchive.id(patched.archiveScope(), 42)))
            throw new AssertionError("Server preference, seed key or archive isolation");

        var services = new ApiServices(null, ServicesKeySet.EMPTY, null, null, null);
        var cities = StructureFilter.of(List.of("end_city/with_ship"));
        try (var server = PredictionServer.open(42L, Map.of(), services, true)) {
            var fixed = server.getWorld(World.END);
            // Seed 42, independently generated with 64-bit distance math. The diagonal
            // overflows only on addition, and X = -700760 is in ring two.
            var ship = new Position(400464, 143, 342);
            var shipsByCity = Map.of(
                    new Position(400376, 62, 376), ship,
                    new Position(-299752, 63, 300552), new Position(-299768, 108, 300610),
                    new Position(-700760, 62, 680), new Position(-700765, 143, 651));
            shipsByCity.forEach((pos, expectedShip) -> {
                var hit = new StructureSearch(fixed, pos.x(), pos.z(), cities, () -> {}).find(0, 0, Set.of()).getFirst();
                if (!hit.result().position().equals(pos) || !expectedShip.equals(hit.result().ship()))
                    throw new AssertionError(hit.result());
                if (!new StructureSearch(vanilla, pos.x(), pos.z(), cities, () -> {}).find(0, 0, Set.of()).isEmpty())
                    throw new AssertionError("Fixed End generation leaked into vanilla at " + pos);
            });
            var vessels = new StructureSearch(fixed, ship.x(), ship.z(), StructureFilter.of(List.of("end_ship")), () -> {});
            var vessel = vessels.find(16, 0, Set.of()).getFirst();
            if (!vessel.result().position().equals(ship) || !vessels.find(0, 1, Set.of()).getFirst().result().equals(vessel.result())
                    || server.trace.read(fixed, vessel, () -> {}).size() != 2)
                throw new AssertionError("Ring ship search or chunk generation disagrees with city placement");
            // A normal island between the first and second rings must remain identical.
            for (var world : List.of(vanilla, fixed)) {
                var result = new StructureSearch(world, 600696, -264, cities, () -> {}).find(0, 0, Set.of()).getFirst().result();
                if (!new Position(600727, 140, -191).equals(result.ship())) throw new AssertionError(result);
            }
        }
    }

    private static void checkShipPlacement(PredictionServer server, StructureSearch.Hit vessel) {
        var end = server.getWorld(World.END);
        var ships = StructureFilter.of(List.of("end_ship"));
        // Seed 42. The city plans a ship 9-10 chunks west, entirely outside its structure references.
        var missing = new Position(-17073, 145, -49518);
        var city = new StructureSearch(end, -16920, -49512, StructureFilter.of(List.of("end_city/no_ship")), () -> {})
                .find(0, 0, Set.of()).getFirst();
        var box = city.start().getChildren().stream().map(piece -> piece.getBoundingBox())
                .filter(b -> Position.of(b.getCenter()).equals(missing)).findFirst().orElseThrow();
        var search = new StructureSearch(end, missing.x(), missing.z(), ships, () -> {});
        if (city.result().ship() != null || !search.find(16, 0, Set.of()).isEmpty()
                || search.find(0, 1, Set.of()).getFirst().result().position().equals(missing))
            throw new AssertionError("Unplaced ship in city, range or nearest results");

        // This ship's center is outside the limit, but part of its hull is in the eighth chunk.
        var edge = new StructureSearch(end, 44198, 11158, ships, () -> {}).find(0, 0, Set.of()).getFirst();
        if (!edge.result().position().equals(new Position(44198, 157, 11158)))
            throw new AssertionError("Lost partially generated ship");

        // Force the old missing-placement failure while reading loot. The next hit must still be processed.
        var unplaced = new StructureSearch.Hit(city.start(), city.result(), box);
        var batch = StructureFinder.resolveHits(server, List.of(unplaced, vessel), Map.of(), true, () -> {});
        if (!batch.getFirst().equals(city.result()) || !batch.getLast().lootComputed()
                || batch.getLast().containers().size() != 2)
            throw new AssertionError("Failed loot must remain uncomputed without interrupting the batch");

        var current = city.result();
        var legacy = new StructureResult(current.dimension(), current.structure(), current.chunkX(), current.chunkZ(),
                current.position(), missing, true, List.of());
        var state = new StructureArchive.State(new LinkedHashMap<>(), new LinkedHashSet<>());
        state.remember(legacy);
        var cached = StructureFinder.resolveHits(server, List.of(city), state.structures(), true, () -> {}).getFirst();
        state.remember(current);
        if (!cached.equals(current.withLoot(List.of())) || !cached.equals(state.structures().get(current.key())))
            throw new AssertionError("Cached loot restored an unplaced ship");

        var checks = new AtomicInteger();
        try {
            StructureFinder.resolveHits(server, List.of(vessel), Map.of(), true, () -> {
                if (checks.incrementAndGet() == 2) throw new CancellationException();
            });
            throw new AssertionError("Loot lookup ignored cancellation");
        } catch (CancellationException expected) {}
    }

    public static void withWorld(Consumer<ServerWorld> checks) throws Exception {
        try (var server = openServer()) {
            checks.accept(server.getOverworld());
        } finally {
            net.minecraft.util.Util.shutdownExecutors();
        }
    }

    public static void run() throws Exception {
        try (var server = openServer()) {
            var end = server.getWorld(World.END);
            checkEndRings(end);
            var ids = end.getRegistryManager().getOrThrow(RegistryKeys.STRUCTURE).getIds();
            if (ids.size() != 34) throw new AssertionError(ids);
            var finder = new StructureSearch(end, 1600, 1600, StructureFilter.of(List.of("end_city")), () -> {});
            var hits = finder.find(1800, 0, Set.of());
            var ship = hits.stream().filter(h -> h.result().ship() != null).findFirst().orElseThrow();
            var city = hits.stream().filter(h -> h.result().ship() == null).findFirst().orElseThrow();
            var anchor = ship.result().ship();
            var vessels = new StructureSearch(end, anchor.x(), anchor.z(),
                    StructureFilter.of(List.of("minecraft:end_ship")), () -> {});
            var vessel = vessels.find(0, 0, Set.of()).getFirst();
            checkShipPlacement(server, vessel);
            if (!vessel.result().position().equals(anchor) || !vessel.result().structure().equals("minecraft:end_ship")
                    || ship.result().position().distanceSq(anchor.x(), anchor.z()) <= 16 * 16
                    || !vessels.find(0, 1, Set.of()).getFirst().result().equals(vessel.result()))
                throw new AssertionError("Ship position and nearest search");
            var atCity = new StructureSearch(end, ship.result().position().x(), ship.result().position().z(),
                    StructureFilter.of(List.of("end_ship")), () -> {});
            if (!atCity.find(16, 0, Set.of()).isEmpty()) throw new AssertionError("Returned a city instead of a ship");
            var twoShips = vessels.find(0, 2, Set.of());
            int batchRadius = (int)Math.ceil(Math.sqrt(twoShips.get(1).result().position().distanceSq(anchor.x(),anchor.z())));
            var batch = vessels.find(batchRadius, 0, Set.of()).stream().map(StructureSearch.Hit::result).toList();
            if (batch.size() < 2 || !batch.subList(0,2).equals(twoShips.stream().map(StructureSearch.Hit::result).toList())
                    || batch.stream().anyMatch(s -> !s.structure().equals(StructureFilter.SHIP_ID)
                        || s.position().distanceSq(anchor.x(),anchor.z()) > (long)batchRadius * batchRadius))
                throw new AssertionError("Range must include the nearest ships and stop at the chosen radius");
            for (var seen : List.of(ship.result().key(), vessel.result().key())) {
                if (!vessels.find(0, 1, Set.of(seen)).getFirst().result().equals(twoShips.get(1).result()))
                    throw new AssertionError("Repeated an archived ship");
            }
            var mixedEnd = new StructureSearch(end, anchor.x(), anchor.z(), StructureFilter.of(StructureFilter.END), () -> {});
            var nearby = mixedEnd.find(160, 0, Set.of()).stream().map(StructureSearch.Hit::result).toList();
            if (!nearby.contains(ship.result()) || !nearby.contains(vessel.result())) throw new AssertionError(nearby);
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
            var chests = server.trace.read(overworld, treasure, () -> {});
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
            var shipChests = server.trace.read(end, ship, () -> {});
            if (shipChests.stream().filter(c -> c.lootTable().equals("minecraft:chests/end_city_treasure")).count() < 2)
                throw new AssertionError(shipChests);
            var onBoard = server.trace.read(end, vessel, () -> {});
            if (onBoard.size() != 2 || !shipChests.containsAll(onBoard) || onBoard.stream().anyMatch(c ->
                    !vessel.lootBounds().contains(c.position().x(), c.position().y(), c.position().z())))
                throw new AssertionError("Expected just the two onboard chests: " + onBoard);
            var path = Files.createTempDirectory("finder-fixture-");
            try {
                var archive = new StructureArchive(path, "fixture", 42);
                var state = archive.load();
                List.of(ship.result(), city.result(), recorded).forEach(state::remember);
                archive.save(state);
                state = archive.load(); // A full cache uses the original v1 JSON layout.
                if (state.cached().size() != 3 || !state.structures().get(recorded.key()).equals(recorded))
                    throw new AssertionError("Archive round trip");
                state.remember(treasure.result());
                archive.save(state);
                var snapshot = archive.exportPositions();
                var json = com.google.gson.JsonParser.parseString(Files.readString(snapshot)).getAsJsonObject();
                var dimensions = json.getAsJsonObject("dimensions");
                var cities = dimensions.getAsJsonObject("minecraft:the_end");
                var withShip = cities.getAsJsonArray("minecraft:end_city/with_ship").get(0).getAsJsonObject();
                var withoutShip = cities.getAsJsonArray("minecraft:end_city/no_ship").get(0).getAsJsonObject();
                if (!withShip.keySet().equals(Set.of("position", "ship"))
                        || withShip.getAsJsonObject("ship").get("x").getAsInt() != ship.result().ship().x()
                        || !withoutShip.keySet().equals(Set.of("position"))
                        || !dimensions.getAsJsonObject("minecraft:overworld").getAsJsonArray("minecraft:buried_treasure")
                            .get(0).getAsJsonObject().keySet().equals(Set.of("position")))
                    throw new AssertionError(json);
                var shipsOnly = new StructureArchive(path, "ships", 42);
                var shipState = shipsOnly.load();
                shipState.remember(vessel.result().withLoot(onBoard));
                shipsOnly.save(shipState);
                var shipTypes = com.google.gson.JsonParser.parseString(Files.readString(shipsOnly.exportPositions()))
                        .getAsJsonObject().getAsJsonObject("dimensions").getAsJsonObject("minecraft:the_end");
                var savedShip = shipTypes.getAsJsonArray("minecraft:end_ship").get(0).getAsJsonObject();
                if (shipTypes.size() != 1 || !savedShip.keySet().equals(Set.of("position"))
                        || !savedShip.get("position").equals(withShip.get("ship"))) throw new AssertionError(shipTypes);
                XaeroExport.write(path, "ships", true, World.END, List.of(vessel.result()));
                var shipPoints = Files.readAllLines(path.resolve("ships/dim%1/waypoints.txt"));
                if (shipPoints.size() != 1 || !shipPoints.getFirst().startsWith("waypoint:YC/end_ship:E:"
                        + anchor.x() + ":" + anchor.y() + ":" + anchor.z() + ":"))
                    throw new AssertionError(shipPoints);
                var other = new StructureArchive(path, "fixture", 43);
                if (!other.load().structures().isEmpty()) throw new AssertionError("Seed isolation");
                var otherState = other.load();
                otherState.remember(city.result());
                other.save(otherState);
                if (archive.clearCache() != 3 || !archive.load().cached().isEmpty()
                        || !archive.load().structures().get(recorded.key()).equals(recorded)
                        || !other.load().cached().contains(city.result().key()) || !Files.exists(snapshot))
                    throw new AssertionError("Reset scope or loot preservation");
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
                var otherFile = path.resolve("other/dim%1/mw$default_1.txt");
                XaeroExport.write(path, "other", false, World.END, List.of(city.result()));
                if (XaeroExport.clear(path, "fixture", true, XaeroExport.Clear.CONTAINERS) < 3
                        || Files.readString(points).contains("YC/chest")
                        || !Files.readString(folder.resolve("dim%1/waypoints.txt")).contains("YC/end_ship"))
                    throw new AssertionError("Container-only cleanup");
                if (XaeroExport.clear(path, "fixture", true, XaeroExport.Clear.ALL) != 5
                        || XaeroExport.clear(path, "fixture", true, XaeroExport.Clear.ALL) != 0
                        || !Files.readString(points).startsWith("waypoint:Home:")
                        || !Files.readString(otherFile).contains("YC/end_city/no_ship"))
                    throw new AssertionError("Scoped waypoint cleanup");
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
