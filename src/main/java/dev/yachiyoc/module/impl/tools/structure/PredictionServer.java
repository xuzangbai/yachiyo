package dev.yachiyoc.module.impl.tools.structure;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import dev.yachiyoc.mixin.PredictionWorldsAccessor;
import net.minecraft.command.permission.LeveledPermissionPredicate;
import net.minecraft.datafixer.Schemas;
import net.minecraft.registry.*;
import net.minecraft.registry.tag.TagGroupLoader;
import net.minecraft.resource.*;
import net.minecraft.server.*;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.*;
import net.minecraft.util.profiler.MultiValueDebugSampleLogImpl;
import net.minecraft.util.profiler.log.DebugSampleLog;
import net.minecraft.world.*;
import net.minecraft.world.chunk.LoggingChunkLoadProgress;
import net.minecraft.world.biome.source.BiomeAccess;
import net.minecraft.world.dimension.DimensionOptions;
import net.minecraft.world.gen.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.storage.LevelStorage;
import net.minecraft.world.rule.GameRules;

import java.io.IOException;
import java.net.Proxy;
import java.nio.file.*;
import java.util.Comparator;
import java.util.Map;

/** Offline vanilla generation context owned by the search thread. No server loop or listening socket. */
final class PredictionServer extends MinecraftServer {
    private final Path temporaryRoot;
    private final DataPackContents resources;
    private final SaveLoader loader;
    final ContainerTrace trace = new ContainerTrace();
    private final DebugSampleLog sampleLog = new MultiValueDebugSampleLogImpl(4);

    private PredictionServer(LevelStorage.Session session, ResourcePackManager packs, SaveLoader loader,
                             ApiServices services, Path root) {
        super(Thread.currentThread(), session, packs, loader, Proxy.NO_PROXY, Schemas.getFixer(), services,
                LoggingChunkLoadProgress.withoutPlayer());
        temporaryRoot = root;
        this.loader = loader;
        resources = loader.dataPackContents();
        setPlayerManager(new PlayerManager(this, getCombinedDynamicRegistries(), saveHandler, getManagementListener()) {});
    }

    static PredictionServer open(long seed, Map<RegistryKey<DimensionOptions>, JsonElement> generators,
                                 ApiServices services, boolean fixEndRings) throws Exception {
        Path root = Files.createTempDirectory("yachiyoc-structure-");
        LevelStorage.Session session = null;
        SaveLoader loader = null;
        PredictionServer server = null;
        try {
            session = LevelStorage.create(root).createSession("prediction");
            var packs = VanillaDataPackProvider.createManager(session);
            loader = loadGenerationData(packs, seed, generators);
            server = new PredictionServer(session, packs, loader, services, root);
            server.createPredictionWorlds(seed, fixEndRings);
            return server;
        } catch (Exception | Error error) {
            if (server != null) server.close();
            else {
                if (loader != null) loader.close();
                if (session != null) session.close();
                removeTemporaryRoot(root);
            }
            throw error;
        }
    }

    private void createPredictionWorlds(long seed, boolean fixEndRings) {
        var entries = ((PredictionWorldsAccessor)(Object)this).yachiyoc$worlds();
        var registry = getRegistryManager().getOrThrow(RegistryKeys.DIMENSION);
        var properties = getSaveProperties().getMainWorldProperties();
        for (var key : java.util.List.of(World.OVERWORLD, World.NETHER, World.END)) {
            var options = registry.get(RegistryKey.of(RegistryKeys.DIMENSION, key.getValue()));
            var world = new ServerWorld(this, Util.getMainWorkerExecutor(), session, properties, key, options,
                    false, BiomeAccess.hashSeed(seed), java.util.List.of(), false,
                    key == World.OVERWORLD ? null : getOverworld().getRandomSequences());
            // The search owns these worlds. Publishing Fabric world-load events would notify the active game's mods.
            entries.put(key, world);
            if (key == World.END && fixEndRings)
                EndIslandPrediction.enable(world.getChunkManager().getNoiseConfig().getNoiseRouter());
        }
    }

    private static SaveLoader loadGenerationData(ResourcePackManager packs, long seed,
                                                  Map<RegistryKey<DimensionOptions>, JsonElement> generators) throws Exception {
        var loaded = new SaveLoading.DataPacks(packs, DataConfiguration.SAFE_MODE, true, false).load();
        var data = loaded.getFirst();
        var resources = loaded.getSecond();
        try {
            var layers = ServerDynamicRegistryType.createCombinedDynamicRegistries();
            var shared = layers.get(ServerDynamicRegistryType.STATIC);
            // The connected client already has bound static tags. A second pending load would create
            // unbound references or overwrite those tags while the real world is still running.
            java.util.List<Registry.PendingTagLoad<?>> tags = java.util.List.of();
            var worldgen = RegistryLoader.loadFromResource(resources, TagGroupLoader.collectRegistries(shared, tags),
                    RegistryLoader.DYNAMIC_REGISTRIES);
            layers = layers.with(ServerDynamicRegistryType.WORLDGEN, worldgen);
            var dimensions = new SimpleRegistry<>(RegistryKeys.DIMENSION, Lifecycle.stable());
            var ops = layers.getCombinedRegistryManager().getOps(JsonOps.INSTANCE);
            generators.forEach((key, json) -> Registry.register(dimensions, key,
                    DimensionOptions.CODEC.parse(ops, json).getOrThrow()));
            var preset = worldgen.getOrThrow(RegistryKeys.WORLD_PRESET).getOrThrow(WorldPresets.DEFAULT).value();
            var selected = preset.createDimensionsRegistryHolder().toConfig(dimensions.freeze());
            layers = layers.with(ServerDynamicRegistryType.DIMENSIONS, selected.toDynamicRegistryManager());
            var contents = DataPackContents.reload(resources, layers, tags, data.enabledFeatures(),
                    CommandManager.RegistrationEnvironment.INTEGRATED, LeveledPermissionPredicate.OWNERS,
                    Util.getMainWorkerExecutor(), Runnable::run).get();
            var info = new LevelInfo("Prediction", GameMode.SURVIVAL, false, Difficulty.NORMAL, false,
                    new GameRules(data.enabledFeatures()), data);
            var properties = new LevelProperties(info, new GeneratorOptions(seed, true, false),
                    selected.specialWorldProperty(), selected.getLifecycle());
            properties.setInitialized(true);
            return new SaveLoader(resources, contents, layers, properties);
        } catch (Exception | Error error) {
            resources.close();
            throw error;
        }
    }

    @Override public void close() {
        try {
            try (session; loader) {
                getPacketApplyBatcher().close();
                getNetworkIo().stop();
                IOException failure = null;
                for (var world : getWorlds()) {
                    try { world.close(); }
                    catch (IOException e) { if (failure == null) failure = e; else failure.addSuppressed(e); }
                }
                if (failure != null) throw failure;
            } finally { removeTemporaryRoot(temporaryRoot); }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void removeTemporaryRoot(Path root) throws IOException {
        try (var entries = Files.walk(root)) {
            for (Path path : entries.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    @Override protected boolean setupServer() { return false; }
    @Override public LeveledPermissionPredicate getOpPermissionLevel() { return LeveledPermissionPredicate.OWNERS; }
    @Override public LeveledPermissionPredicate getFunctionPermissions() { return LeveledPermissionPredicate.OWNERS; }
    @Override public boolean shouldBroadcastRconToOps() { return false; }
    @Override public boolean shouldPushTickTimeLog() { return false; }
    @Override protected DebugSampleLog getDebugSampleLog() { return sampleLog; }
    @Override public SystemDetails addExtraSystemDetails(SystemDetails details) { return details; }
    @Override public boolean isDedicated() { return false; }
    @Override public int getRateLimit() { return 0; }
    @Override public int getMaxPlayerCount() { return 0; }
    @Override public <T> T getOrThrow(net.fabricmc.fabric.api.resource.v1.DataResourceStore.Key<T> key) {
        return ((net.fabricmc.fabric.impl.resource.FabricDataResourceStoreHolder) resources)
                .fabric$getDataResourceStore().getOrThrow(key);
    }
    @Override public boolean isUsingNativeTransport() { return false; }
    @Override public boolean isRemote() { return false; }
    @Override public boolean shouldBroadcastConsoleToOps() { return false; }
    @Override public boolean isHost(PlayerConfigEntry player) { return false; }
}
