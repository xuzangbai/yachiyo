package dev.yachiyoc.module.impl.tools.structure;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.vehicle.VehicleInventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.loot.context.*;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtOps;
import net.minecraft.registry.*;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.structure.StructureStart;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.*;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Records container writes during the owning start's placement, including shared and overlapping chunks. */
public final class ContainerTrace {
    private record Owner(String dimension, String type, long chunk) {}
    private record Cart(BlockPos pos, String type, String table, long seed) {}
    private record Writes(Set<BlockPos> blocks, Set<Cart> carts) {
        Writes() { this(ConcurrentHashMap.newKeySet(), ConcurrentHashMap.newKeySet()); }
    }
    private static final ThreadLocal<Writes> ACTIVE = new ThreadLocal<>();
    private final Map<Owner, Writes> byStart = new ConcurrentHashMap<>();

    public static boolean begin(StructureWorldAccess region, StructureStart start) {
        var world = region.toServerWorld();
        if (!(world.getServer() instanceof PredictionServer server)) return false;
        ACTIVE.set(server.trace.byStart.computeIfAbsent(owner(world, start), ignored -> new Writes()));
        return true;
    }

    private static Owner owner(ServerWorld world, StructureStart start) {
        var type = world.getRegistryManager().getOrThrow(RegistryKeys.STRUCTURE).getId(start.getStructure());
        return new Owner(world.getRegistryKey().getValue().toString(), type.toString(), start.getPos().toLong());
    }

    public static void end() { ACTIVE.remove(); }

    public static void block(BlockPos pos, BlockState state) {
        if (!state.hasBlockEntity()) return;
        var writes = ACTIVE.get();
        if (writes != null) writes.blocks.add(pos.toImmutable());
    }

    public static void entity(Entity entity) {
        var writes = ACTIVE.get();
        if (writes != null && entity instanceof VehicleInventory cart && cart.getLootTable() != null) {
            writes.carts.add(new Cart(entity.getBlockPos(), Registries.ENTITY_TYPE.getId(entity.getType()).toString(),
                    cart.getLootTable().getValue().toString(), cart.getLootTableSeed()));
        }
    }

    List<StructureResult.Container> read(ServerWorld world, StructureSearch.Hit hit, Runnable check) {
        var start = hit.start();
        var bounds = hit.lootBounds();
        // Generating each intersecting chunk makes vanilla place every piece with its real decoration RNG.
        Set<Long> chunks = new LinkedHashSet<>();
        for (var piece : start.getChildren()) {
            BlockBox box = piece.getBoundingBox();
            if (bounds != null && !bounds.equals(box)) continue;
            for (int x = box.getMinX() >> 4; x <= box.getMaxX() >> 4; x++)
                for (int z = box.getMinZ() >> 4; z <= box.getMaxZ() >> 4; z++) chunks.add(ChunkPos.toLong(x, z));
        }
        for (long chunk : chunks) {
            check.run();
            world.getChunk(ChunkPos.getPackedX(chunk), ChunkPos.getPackedZ(chunk), ChunkStatus.FEATURES);
            world.getChunkManager().tick(() -> true, false);
        }
        var owner = owner(world, start);
        var writes = byStart.get(owner);
        if (writes == null) throw new IllegalStateException("Missing structure placement: " + owner);
        var out = new ArrayList<StructureResult.Container>();
        for (BlockPos pos : writes.blocks) {
            if (bounds != null && !bounds.contains(pos)) continue;
            check.run();
            var chunk = world.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FEATURES);
            var nbt = chunk.getPackedBlockEntityNbt(pos, world.getRegistryManager());
            if (nbt == null) continue;
            String type = Registries.BLOCK.getId(chunk.getBlockState(pos).getBlock()).toString();
            int slots = switch (type) {
                case "minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel" -> 27;
                case "minecraft:dispenser", "minecraft:dropper" -> 9;
                case "minecraft:decorated_pot" -> 1;
                default -> 0;
            };
            if (slots == 0) continue;
            String table = nbt.getString("LootTable", "");
            long seed = nbt.getLong("LootTableSeed", 0);
            List<StructureResult.Item> items = table.isEmpty() ? storedItems(world, nbt)
                    : roll(world, pos, table, seed, slots);
            out.add(new StructureResult.Container(StructureResult.Position.of(pos), type, table, seed, items));
        }
        for (var cart : writes.carts) {
            if (bounds != null && !bounds.contains(cart.pos)) continue;
            out.add(new StructureResult.Container(StructureResult.Position.of(cart.pos), cart.type, cart.table, cart.seed,
                    roll(world, cart.pos, cart.table, cart.seed, 27)));
        }
        out.sort(Comparator.comparingInt((StructureResult.Container c) -> c.position().x())
                .thenComparingInt(c -> c.position().z()).thenComparingInt(c -> c.position().y()));
        return List.copyOf(out);
    }

    private static List<StructureResult.Item> roll(ServerWorld world, BlockPos pos, String table, long seed, int slots) {
        var key = RegistryKey.of(RegistryKeys.LOOT_TABLE, Identifier.of(table));
        var inventory = new SimpleInventory(slots);
        var context = new LootWorldContext.Builder(world).add(LootContextParameters.ORIGIN, Vec3d.ofCenter(pos))
                .build(LootContextTypes.CHEST);
        world.getServer().getReloadableRegistries().getLootTable(key).supplyInventory(inventory, context, seed);
        var out = new ArrayList<StructureResult.Item>();
        for (int i = 0; i < slots; i++) {
            var stack = inventory.getStack(i);
            if (!stack.isEmpty()) out.add(item(world, stack));
        }
        return out;
    }

    private static List<StructureResult.Item> storedItems(ServerWorld world, NbtCompound nbt) {
        var ops = world.getRegistryManager().getOps(NbtOps.INSTANCE);
        var items = new ArrayList<StructureResult.Item>();
        for (var tag : nbt.getListOrEmpty("Items")) ItemStack.CODEC.parse(ops, tag).result()
                .ifPresent(stack -> items.add(item(world, stack)));
        nbt.get("item", ItemStack.CODEC, ops).ifPresent(stack -> items.add(item(world, stack)));
        return items;
    }

    private static StructureResult.Item item(ServerWorld world, ItemStack stack) {
        var encoded = ItemStack.CODEC.encodeStart(world.getRegistryManager().getOps(JsonOps.INSTANCE), stack)
                .getOrThrow().getAsJsonObject();
        JsonElement components = encoded.get("components");
        return new StructureResult.Item(Registries.ITEM.getId(stack.getItem()).toString(), stack.getCount(),
                components == null ? "" : components.toString());
    }
}
