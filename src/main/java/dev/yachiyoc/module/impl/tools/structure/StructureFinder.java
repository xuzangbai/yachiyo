package dev.yachiyoc.module.impl.tools.structure;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.*;
import net.minecraft.text.Text;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.dimension.DimensionOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.nio.file.Path;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StructureFinder extends Module {
    private static final Logger LOGGER = LoggerFactory.getLogger(StructureFinder.class);
    public static final String ID = "structure_finder";
    public static final int MIN_RADIUS = 16, MAX_RADIUS = 8192;
    enum Mode { RANGE, REALTIME }
    final EnumSetting<Mode> mode = add(new EnumSetting<>(ID, "mode", Mode.class, Mode.RANGE));
    final BoolSetting loot = add(new BoolSetting(ID, "loot", false, this::lootChanged));
    final DoubleSetting radius = add(new DoubleSetting(ID, "radius", 512, MIN_RADIUS, MAX_RADIUS, 1));
    private final StringSetting serverSeeds = add(new StringSetting(ID, "seeds", "{}").localOnly());
    private final StringSetting fixedEndServers = add(new StringSetting(ID, "fixed_end_servers", "").localOnly());
    private final StringSetting selection = add(new StringSetting(ID, "structures", ""));
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, r -> {
        var thread = new Thread(r, "Yachiyo structure finder");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicInteger generation = new AtomicInteger();
    private final Path directory = FabricLoader.getInstance().getConfigDir().resolve("yachiyoc/structures");
    // Only the serial worker touches the prediction world or its idle timer.
    private record Context(Source source, long seed, Map<RegistryKey<DimensionOptions>, JsonElement> generators, int generation) {}
    private Context cachedContext;
    private PredictionServer cachedServer;
    private ScheduledFuture<?> idleClose;
    private boolean cleanLootPoints = true;
    private int retryCleanupTicks;

    public StructureFinder() {
        super(ID, ModuleCategory.TOOLS, true, false);
        worker.setRemoveOnCancelPolicy(true);
        serverSeeds.visibleWhen(() -> false);
        fixedEndServers.visibleWhen(() -> false);
        selection.visibleWhen(() -> false);
        add(new ButtonSetting(ID, "open", () -> {
            var mc = MinecraftClient.getInstance();
            mc.setScreen(new StructureFinderScreen(mc.currentScreen, this));
        }, () -> tr("open")));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            cleanLootPoints = true;
            retryCleanupTicks = 0;
            cancel();
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::cleanOldLootPoints);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            cancel();
            worker.shutdown();
        });
    }

    static Text tr(String id, Object... args) { return Text.translatable("finder.yachiyoc." + id, args); }
    private void lootChanged() {
        if (!loot.get()) {
            cancel();
            cleanLootPoints = true;
            retryCleanupTicks = 0;
        }
    }

    private void cleanOldLootPoints(MinecraftClient mc) {
        if (!cleanLootPoints || loot.get() || mc.world == null || mc.player == null) return;
        if (retryCleanupTicks > 0) { retryCleanupTicks--; return; }
        try {
            clearPoints(mc, XaeroExport.Clear.CONTAINERS);
            cleanLootPoints = false;
        } catch (Exception e) {
            // Xaero initializes its session after the connection opens.
            retryCleanupTicks = 200;
            LOGGER.debug("Waiting to clear container waypoints", e);
        }
    }

    private int clearPoints(MinecraftClient mc, XaeroExport.Clear kind) throws Exception {
        var src = source(mc);
        return XaeroExport.clear(mc.runDirectory.toPath().resolve("xaero/minimap"), src.folder, src.singleplayer, kind);
    }

    int clearWaypoints() throws Exception {
        var mc = MinecraftClient.getInstance();
        cancel();
        return clearPoints(mc, XaeroExport.Clear.ALL);
    }
    static IllegalStateException failure(String id) { return new IllegalStateException(tr(id).getString()); }
    public static StructureFinder instance() { return (StructureFinder)YachiyoC.modules().byId(ID); }
    Set<String> selectedTypes() {
        return selection.get().isEmpty() ? Set.of() : Set.copyOf(Arrays.asList(selection.get().split(",")));
    }

    void saveSelection(Set<String> types) {
        selection.set(String.join(",", new TreeSet<>(types)));
        YachiyoC.saveAll();
    }
    void cancel() {
        int ticket = generation.incrementAndGet();
        if (!worker.isShutdown()) worker.execute(() -> {
            if (cachedContext != null && cachedContext.generation < ticket) releasePrediction();
        });
    }

    private PredictionServer prediction(Context context, ApiServices services) throws Exception {
        if (idleClose != null) idleClose.cancel(false);
        if (!context.equals(cachedContext)) {
            releasePrediction();
            cachedServer = PredictionServer.open(context.seed, context.generators, services, context.source.fixEndRings);
            cachedContext = context;
        }
        return cachedServer;
    }

    private void releasePrediction() {
        if (idleClose != null) idleClose.cancel(false);
        idleClose = null;
        var old = cachedServer;
        cachedServer = null;
        cachedContext = null;
        if (old != null) old.close();
    }

    record Source(String scope, String folder, boolean singleplayer, boolean fixEndRings) {
        static Source multiplayer(String address, String fixedServers) {
            String scope = "server/" + address;
            return new Source(scope, "Multiplayer_" + address.replace(':','_'), false,
                    fixedServers.lines().anyMatch(scope::equals));
        }

        // Keep existing seeds and vanilla archives intact. A fixed-only ship must never
        // be restored as an on-demand destination when switching back to vanilla.
        String archiveScope() { return fixEndRings ? "fixed-end/" + scope : scope; }
    }

    private Source source(MinecraftClient mc) {
        if (mc.world == null || mc.getNetworkHandler() == null) throw failure("join");
        if (mc.getServer() != null) {
            Path save = mc.getServer().getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize();
            return new Source("save/" + save, save.getFileName().toString(), true, false);
        }
        var entry = mc.getCurrentServerEntry();
        if (entry == null) throw failure("join");
        return Source.multiplayer(entry.address, fixedEndServers.get());
    }

    boolean fixesEndRings(MinecraftClient mc) { return source(mc).fixEndRings; }

    void toggleEndRingsFix(MinecraftClient mc) {
        var src = source(mc);
        if (src.singleplayer) return;
        cancel();
        var servers = new TreeSet<>(fixedEndServers.get().lines().toList());
        if (!servers.remove(src.scope)) servers.add(src.scope);
        fixedEndServers.set(String.join("\n", servers));
        YachiyoC.saveAll();
    }

    String seedText(MinecraftClient mc) {
        var src = source(mc);
        if (src.singleplayer) return Long.toString(mc.getServer().getOverworld().getSeed());
        var seed = JsonParser.parseString(serverSeeds.get()).getAsJsonObject().get(src.scope);
        return seed == null ? "" : seed.getAsString();
    }

    void rememberSeed(MinecraftClient mc, String input) {
        if (mc.getServer() != null) return;
        String value = input.strip();
        try { Long.parseLong(value); } catch (NumberFormatException e) { throw failure("seed_needed"); }
        if (value.equals(seedText(mc))) return;
        cancel();
        var seeds = JsonParser.parseString(serverSeeds.get()).getAsJsonObject();
        seeds.addProperty(source(mc).scope, value);
        serverSeeds.set(seeds.toString());
        YachiyoC.saveAll();
    }

    private long seed(MinecraftClient mc) {
        try { return Long.parseLong(seedText(mc)); } catch (NumberFormatException e) { throw failure("seed_needed"); }
    }

    /** Client-thread identifier for resuming a result with the same world, seed and generation rules. */
    public UUID archiveId() {
        var mc = MinecraftClient.getInstance();
        return StructureArchive.id(source(mc).archiveScope(), seed(mc));
    }

    /** Returns the saved hierarchy for the current world and seed, across all three dimensions. */
    public CompletableFuture<List<StructureResult>> history() {
        return archiveTask(archive -> List.copyOf(archive.load().structures().values()));
    }

    /** Writes a snapshot grouped by dimension and structure type, with structure and ship positions only. */
    public CompletableFuture<Path> exportPositions() { return archiveTask(StructureArchive::exportPositions); }

    CompletableFuture<Integer> clearCache() {
        cancel();
        return archiveTask(StructureArchive::clearCache);
    }

    @FunctionalInterface
    private interface ArchiveAction<T> { T run(StructureArchive archive) throws IOException; }

    private <T> CompletableFuture<T> archiveTask(ArchiveAction<T> action) {
        var mc = MinecraftClient.getInstance();
        if (!mc.isOnThread()) return mc.submit(() -> archiveTask(action)).thenCompose(f -> f);
        try {
            var archive = new StructureArchive(directory, source(mc).archiveScope(), seed(mc));
            return CompletableFuture.supplyAsync(() -> {
                try { return action.run(archive); }
                catch (Exception e) { throw new CompletionException(e); }
            }, worker);
        } catch (Exception e) { return CompletableFuture.failedFuture(e); }
    }

    /**
     * Requests the next unseen structure independently of the screen's mode and selection.
     * Coordinates are native to the requested dimension.
     * Type accepts a registry ID, an empty string for all vanilla structures, end_city/with_ship,
     * end_city/no_ship, or end_ship for the ship itself.
     * Successful futures complete after Xaero export and atomic history commit. Requests are serialized.
     * From the client thread, cancel the returned future to stop only this search.
     */
    public CompletableFuture<List<StructureResult>> requestNext(RegistryKey<World> dimension, BlockPos origin, String type) {
        return requestNext(dimension, origin, type, 1);
    }

    public CompletableFuture<List<StructureResult>> requestNext(RegistryKey<World> dimension, BlockPos origin, String type, int count) {
        return requestNext(dimension, origin, List.of(type), count);
    }

    public CompletableFuture<List<StructureResult>> requestNext(RegistryKey<World> dimension, BlockPos origin, Collection<String> types) {
        return requestNext(dimension, origin, types, 1);
    }

    public CompletableFuture<List<StructureResult>> requestNext(RegistryKey<World> dimension, BlockPos origin, Collection<String> types, int count) {
        if (count < 1) return CompletableFuture.failedFuture(new IllegalArgumentException("count < 1"));
        try {
            return submit(Map.of(dimension, StructureFilter.of(types)), origin.toImmutable(), count, 0);
        } catch (Exception e) { return CompletableFuture.failedFuture(e); }
    }

    /**
     * Searches a horizontal disk without changing the screen's mode, selection or radius.
     * Includes previously archived results so the caller can apply its own visit history.
     * As with requestNext, the client can cancel the returned future before export.
     */
    public CompletableFuture<List<StructureResult>> searchRange(RegistryKey<World> dimension, BlockPos origin,
                                                                 String type, int radius) {
        if (radius < MIN_RADIUS || radius > MAX_RADIUS) return CompletableFuture.failedFuture(failure("radius_invalid"));
        try {
            return submit(Map.of(dimension, StructureFilter.of(List.of(type))), origin.toImmutable(), 0, radius);
        } catch (Exception e) { return CompletableFuture.failedFuture(e); }
    }

    /** Uses the user's saved selection across its native dimensions. Origin X/Z is expressed in each dimension. */
    public CompletableFuture<List<StructureResult>> requestNext(BlockPos origin) {
        var mc = MinecraftClient.getInstance();
        if (!mc.isOnThread()) return mc.submit(() -> requestNext(origin.toImmutable())).thenCompose(f -> f);
        return searchSelection(origin, 1);
    }

    CompletableFuture<List<StructureResult>> searchSelection(BlockPos origin, int count) {
        var selected = selectedTypes();
        var filters = new LinkedHashMap<RegistryKey<World>, StructureFilter>();
        for (var dim : StructureFilter.DIMENSIONS) {
            var types = StructureFilter.choices(dim).stream().filter(selected::contains).toList();
            if (!types.isEmpty()) filters.put(dim, StructureFilter.of(types));
        }
        if (filters.isEmpty()) return CompletableFuture.failedFuture(failure("none_selected"));
        if ((count > 0) != (mode.get() == Mode.REALTIME))
            return CompletableFuture.failedFuture(failure("mode_mismatch"));
        return submit(filters, origin.toImmutable(), count, radius.get().intValue());
    }

    static List<StructureResult> resolveHits(PredictionServer sim, List<StructureSearch.Hit> hits,
                                             Map<String, StructureResult> known, boolean calculateLoot, Runnable check) {
        var results = new ArrayList<StructureResult>(hits.size());
        for (var hit : hits) {
            check.run();
            var result = hit.result();
            if (!calculateLoot) {
                results.add(result);
                continue;
            }
            var previous = known.get(result.key());
            if (previous != null && previous.lootComputed()) {
                // An older archive may still list an unreachable ship. Reuse only the containers.
                results.add(result.withLoot(previous.containers()));
                continue;
            }
            var world = sim.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(result.dimension())));
            try {
                result = result.withLoot(sim.trace.read(world, hit, check));
            } catch (CancellationException e) {
                throw e;
            } catch (RuntimeException e) {
                // Keep the waypoint with lootComputed=false so a later scan can retry.
                LOGGER.warn("Could not predict loot for {} at {}", result.key(), result.position(), e);
            }
            results.add(result);
        }
        return results;
    }

    private CompletableFuture<List<StructureResult>> submit(Map<RegistryKey<World>, StructureFilter> filters,
                                                              BlockPos origin, int count, int blocks) {
        var mc = MinecraftClient.getInstance();
        if (!mc.isOnThread()) return mc.submit(() -> submit(filters, origin, count, blocks)).thenCompose(f -> f);
        try {
            if (Math.abs((long)origin.getX()) >= StructureSearch.WORLD_EDGE || Math.abs((long)origin.getZ()) >= StructureSearch.WORLD_EDGE)
                throw failure("origin_invalid");
            if (!StructureFilter.DIMENSIONS.containsAll(filters.keySet())) throw failure("dimension_invalid");
            var src = source(mc);
            long seed = seed(mc);
            int ticket = generation.get();
            boolean calculateLoot = loot.get();
            var generators = new LinkedHashMap<RegistryKey<DimensionOptions>, JsonElement>();
            var local = mc.getServer();
            if (local != null) {
                if (!local.getSaveProperties().getGeneratorOptions().shouldGenerateStructures())
                    return CompletableFuture.completedFuture(List.of());
                var registries = local.getRegistryManager();
                for (var entry : registries.getOrThrow(RegistryKeys.DIMENSION).getEntrySet())
                    generators.put(entry.getKey(), DimensionOptions.CODEC.encodeStart(registries.getOps(JsonOps.INSTANCE),
                            entry.getValue()).getOrThrow());
            }
            var services = mc.getApiServices();
            var minimap = mc.runDirectory.toPath().resolve("xaero/minimap");
            var request = new CompletableFuture<List<StructureResult>>();
            Runnable check = () -> {
                if (request.isCancelled() || generation.get() != ticket) throw new CancellationException();
            };
            return request.completeAsync(() -> {
                check.run();
                try {
                    var archive = new StructureArchive(directory, src.archiveScope(), seed);
                    var known = archive.load();
                    check.run();
                    List<StructureResult> results;
                    var sim = prediction(new Context(src, seed, generators, ticket), services);
                    try {
                        check.run();
                        var scans = new ArrayList<StructureSearch>();
                        for (var entry : filters.entrySet()) {
                            scans.add(new StructureSearch(sim.getWorld(entry.getKey()), origin.getX(), origin.getZ(), entry.getValue(), check));
                        }
                        var hits = StructureSearch.find(scans, blocks, count, count == 0 ? Set.of() : known.cached());
                        results = resolveHits(sim, hits, known.structures(), calculateLoot, check);
                    } finally {
                        if (count == 0 || ticket != generation.get() || worker.isShutdown()) releasePrediction();
                        else idleClose = worker.schedule(this::releasePrediction, 45, TimeUnit.SECONDS);
                    }
                    check.run();
                    if (!results.isEmpty()) {
                        var exported = mc.submit(() -> {
                            check.run();
                            try {
                                for (var dim : filters.keySet()) {
                                    var group = results.stream().filter(s -> s.dimension().equals(dim.getValue().toString())).toList();
                                    XaeroExport.write(minimap, src.folder, src.singleplayer, dim, group);
                                }
                            }
                            catch (Exception e) { throw new CompletionException(e); }
                        });
                        while (!exported.isDone()) {
                            check.run();
                            try { exported.get(200, TimeUnit.MILLISECONDS); }
                            catch (TimeoutException ignored) {}
                        }
                        exported.join();
                        for (var result : results) known.remember(result);
                        check.run();
                        archive.save(known);
                    }
                    return List.copyOf(results);
                } catch (Exception e) { throw new CompletionException(e); }
            }, worker);
        } catch (Exception e) { return CompletableFuture.failedFuture(e); }
    }
}
