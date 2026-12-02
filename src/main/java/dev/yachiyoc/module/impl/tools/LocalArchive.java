package dev.yachiyoc.module.impl.tools;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.*;
import net.minecraft.storage.NbtWriteView;
import net.minecraft.util.ErrorReporter;
import net.minecraft.util.Uuids;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Private client data. Published NBT snapshots are immutable while the writer uses them. */
final class LocalArchive {
    private static final Logger LOG = LoggerFactory.getLogger("Yachiyo/FakeAdmin");
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r ->
            Thread.ofPlatform().name("Yachiyo fake admin saves").daemon(true).unstarted(r));
    private static final int VERSION = 1;
    private final Path file;
    private CompletableFuture<NbtCompound> latest;

    LocalArchive(MinecraftClient client, ClientPlayNetworkHandler handler) {
        String source;
        if (client.getServer() != null) {
            source = "world/" + client.getServer().getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize();
        } else if (handler.getServerInfo() != null) {
            var address = ServerAddress.parse(handler.getServerInfo().address);
            source = "server/" + address.getAddress().toLowerCase(Locale.ROOT) + "/" + address.getPort();
        } else if (handler.getConnection().getAddress() instanceof InetSocketAddress address) {
            source = "server/" + address.getHostString().toLowerCase(Locale.ROOT) + "/" + address.getPort();
        } else {
            file = null;
            return;
        }
        String key = handler.getProfile().id() + "/" + source;
        var id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        file = FabricLoader.getInstance().getConfigDir().resolve("yachiyoc/fake-admin").resolve(id + ".nbt");
    }

    void preload() {
        if (latest != null || file == null) return;
        latest = CompletableFuture.supplyAsync(() -> {
            try {
                if (Files.notExists(file)) return new NbtCompound();
                var root = NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes());
                if (root.getInt("Version", 0) != VERSION) throw new IOException("Unsupported archive version");
                return root;
            } catch (Exception e) {
                LOG.warn("Could not open fake admin save {}", file, e);
                return null;
            }
        }, IO);
    }

    private NbtCompound data() {
        preload();
        return latest == null ? null : latest.join();
    }

    private void write(NbtCompound root) {
        latest = CompletableFuture.completedFuture(root);
        CompletableFuture.runAsync(() -> {
            Path temp = null;
            try {
                Files.createDirectories(file.getParent());
                temp = Files.createTempFile(file.getParent(), "save-", ".tmp");
                NbtIo.writeCompressed(root, temp);
                try { Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
            } catch (Exception e) {
                LOG.warn("Could not write fake admin save {}", file, e);
            } finally {
                if (temp != null) try { Files.deleteIfExists(temp); }
                catch (IOException e) { LOG.warn("Could not remove temporary save {}", temp, e); }
            }
        }, IO);
    }

    static void flush() { CompletableFuture.runAsync(() -> {}, IO).join(); }

    static final class View {
        private final LocalArchive archive;
        private final FakeAdmin.Session s;
        private final String dimension;
        // Chunks outside the server's tracking range stay here until their real terrain arrives.
        private final Map<Long,NbtList> blocks = new HashMap<>(), entities = new HashMap<>();

        View(LocalArchive archive, FakeAdmin.Session session) {
            this.archive = archive;
            s = session;
            dimension = s.world.getRegistryKey().getValue().toString();
        }

        UUID actorId() {
            var root = archive.data();
            if (root == null) return UUID.randomUUID();
            return root.get("Actor", Uuids.CODEC).filter(id -> s.world.getEntity(id) == null).orElseGet(UUID::randomUUID);
        }

        void open() {
            var root = archive.data();
            if (root == null) return;
            var inventory = s.actor.getInventory();
            root.get("Items", ItemStack.OPTIONAL_CODEC.listOf(), s.world.getRegistryManager().getOps(NbtOps.INSTANCE))
                    .filter(items -> items.size() == inventory.size()).ifPresent(items -> {
                        for (int i = 0; i < items.size(); i++) inventory.setStack(i, items.get(i));
                        int selected = root.getInt("Selected", 0);
                        if (selected >= 0 && selected < 9) inventory.setSelectedSlot(selected);
                    });
            var saved = root.getCompoundOrEmpty("Dimensions").getCompoundOrEmpty(dimension);
            readPages(saved.getCompoundOrEmpty("Blocks"), blocks);
            readPages(saved.getCompoundOrEmpty("Entities"), entities);
            var keys = new HashSet<>(blocks.keySet());
            keys.addAll(entities.keySet());
            for (long key : keys) {
                var pos = new ChunkPos(key);
                if (s.tracksChunk(pos.x, pos.z)) loadChunk(key);
            }
        }

        private static void readPages(NbtCompound data, Map<Long,NbtList> pages) {
            for (String key : data.getKeys()) {
                // Only list membership changes in this view. Published entry tags stay immutable.
                var list = new NbtList();
                list.addAll(data.getListOrEmpty(key));
                try { pages.put(Long.parseLong(key), list); }
                catch (NumberFormatException e) { LOG.warn("Invalid saved chunk coordinate {}", key); }
            }
        }

        void loadChunk(long key) {
            var edits = blocks.remove(key);
            if (edits != null) edits.streamCompounds().forEach(tag -> {
                var pos = BlockPos.fromLong(tag.getLong("Pos", 0));
                var before = cell(tag.getCompoundOrEmpty("Before"));
                var after = cell(tag.getCompoundOrEmpty("After"));
                if (before == null || after == null || ChunkPos.toLong(pos) != key || !s.loaded(pos)) return;
                if (s.changes.resume(pos, before, after)) {
                    s.manager.fluids.changed(pos, before.state().getFluidState(), after.state().getFluidState());
                    s.manager.redstone.changed(pos);
                    if (s.world.getBlockEntity(pos) instanceof AbstractFurnaceBlockEntity) s.manager.recipes.openFurnace(pos);
                }
            });
            var parked = entities.remove(key);
            if (parked == null) return;
            var riders = new HashMap<Entity,UUID>();
            parked.streamCompounds().forEach(tag -> {
                var entity = EntityType.loadEntityWithPassengers(tag, s.world, SpawnReason.LOAD, e -> e);
                if (entity == null || s.world.getEntity(entity.getUuid()) != null || !s.loaded(entity.getBlockPos())) return;
                s.manager.spawn(entity);
                tag.get("LocalVehicle", Uuids.CODEC).ifPresent(vehicle -> riders.put(entity, vehicle));
            });
            riders.forEach((entity, uuid) -> {
                var vehicle = s.world.getEntity(uuid);
                if (vehicle != null && s.manager.owns(vehicle)) entity.startRiding(vehicle, true, true);
            });
        }

        private static LocalChanges.Cell cell(NbtCompound tag) {
            return tag.get("State", BlockState.CODEC)
                    .map(state -> new LocalChanges.Cell(state, tag.getCompound("Data").orElse(null))).orElse(null);
        }

        private static NbtCompound encode(LocalChanges.Cell cell) {
            var tag = new NbtCompound();
            tag.put("State", BlockState.CODEC, cell.state());
            if (cell.entity() != null) tag.put("Data", cell.entity());
            return tag;
        }

        void park(Entity entity) { addEntity(entities, entity); }

        private void addEntity(Map<Long,NbtList> pages, Entity entity) {
            var view = NbtWriteView.create(ErrorReporter.EMPTY, s.world.getRegistryManager());
            if (!entity.saveSelfData(view)) return;
            var tag = view.getNbt();
            tag.remove("Passengers");
            if (entity.getVehicle() != null && s.manager.owns(entity.getVehicle()))
                tag.put("LocalVehicle", Uuids.CODEC, entity.getVehicle().getUuid());
            pages.computeIfAbsent(entity.getChunkPos().toLong(), unused -> new NbtList()).add(tag);
        }

        private static NbtCompound pages(Map<Long,NbtList> map) {
            var tag = new NbtCompound();
            map.forEach((key, list) -> tag.put(Long.toString(key), list));
            return tag;
        }

        void save() {
            var previous = archive.data();
            if (previous == null) return;
            var root = new NbtCompound();
            root.putInt("Version", VERSION);
            root.put("Actor", Uuids.CODEC, s.actor.getUuid());
            var inventory = s.actor.getInventory();
            var items = new ArrayList<ItemStack>(inventory.size());
            for (int i = 0; i < inventory.size(); i++) items.add(inventory.getStack(i));
            root.put("Items", ItemStack.OPTIONAL_CODEC.listOf(), s.world.getRegistryManager().getOps(NbtOps.INSTANCE), items);
            root.putInt("Selected", inventory.getSelectedSlot());
            var savedBlocks = new HashMap<>(blocks);
            s.changes.forEachEdit((pos, edit) -> {
                var tag = new NbtCompound();
                tag.putLong("Pos", pos.asLong());
                tag.put("Before", encode(edit.original()));
                tag.put("After", encode(edit.local()));
                savedBlocks.computeIfAbsent(ChunkPos.toLong(pos), unused -> new NbtList()).add(tag);
            });
            var savedEntities = new HashMap<Long,NbtList>();
            entities.forEach((key, list) -> {
                var snapshot = new NbtList();
                snapshot.addAll(list);
                savedEntities.put(key, snapshot);
            });
            s.manager.forEachSavedEntity(entity -> addEntity(savedEntities, entity));
            var saved = new NbtCompound();
            saved.put("Blocks", pages(savedBlocks));
            saved.put("Entities", pages(savedEntities));
            var dimensions = new NbtCompound();
            var old = previous.getCompoundOrEmpty("Dimensions");
            for (String key : old.getKeys()) dimensions.put(key, old.get(key));
            dimensions.put(dimension, saved);
            root.put("Dimensions", dimensions);
            archive.write(root);
        }
    }
}
