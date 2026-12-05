package dev.yachiyoc.module.impl.tools;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.*;
import net.minecraft.block.enums.ChestType;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

record FillContainer(Block block, int size, ScreenHandlerType<?> handler) {
    private static Method schematicWorld;

    static FillContainer of(BlockState state) {
        Block b = state.getBlock();
        if (b instanceof DispenserBlock) return new FillContainer(b, 9, ScreenHandlerType.GENERIC_3X3);
        if (b instanceof HopperBlock) return new FillContainer(b, 5, ScreenHandlerType.HOPPER);
        if (b instanceof ShulkerBoxBlock) return new FillContainer(b, 27, ScreenHandlerType.SHULKER_BOX);
        if (b instanceof ChestBlock && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE)
            return new FillContainer(b, 54, ScreenHandlerType.GENERIC_9X6);
        if (b instanceof ChestBlock || b instanceof BarrelBlock)
            return new FillContainer(b, 27, ScreenHandlerType.GENERIC_9X3);
        if (b instanceof CrafterBlock) return new FillContainer(b, 9, ScreenHandlerType.CRAFTER_3X3);
        if (b instanceof BrewingStandBlock) return new FillContainer(b, 5, ScreenHandlerType.BREWING_STAND);
        if (b instanceof FurnaceBlock) return new FillContainer(b, 3, ScreenHandlerType.FURNACE);
        if (b instanceof BlastFurnaceBlock) return new FillContainer(b, 3, ScreenHandlerType.BLAST_FURNACE);
        if (b instanceof SmokerBlock) return new FillContainer(b, 3, ScreenHandlerType.SMOKER);
        return null;
    }

    String id() {
        return Registries.BLOCK.getId(block) + "/" + size;
    }

    String name() {
        return block.getName().getString() + (size == 54 ? " ×2" : "");
    }

    List<ItemStack> empty() {
        return new ArrayList<>(Collections.nCopies(size, ItemStack.EMPTY));
    }

    BlockPos anchor(BlockState state, BlockPos pos) {
        return size == 54 && state.get(ChestBlock.CHEST_TYPE) == ChestType.LEFT
                ? pos.offset(ChestBlock.getFacing(state)) : pos.toImmutable();
    }

    // Only the mod's stable entry point needs reflection. All vanilla calls are remapped by Loom.
    static World projection() throws ReflectiveOperationException {
        if (!FabricLoader.getInstance().isModLoaded("litematica")) throw new ClassNotFoundException();
        if (schematicWorld == null) schematicWorld = Class.forName(
                "fi.dy.masa.litematica.world.SchematicWorldHandler").getMethod("getSchematicWorld");
        return (World) schematicWorld.invoke(null);
    }

    List<ItemStack> projected(World projection, BlockPos pos, BlockState actual) {
        if (projection == null) return null;
        BlockState state = projection.getBlockState(pos);
        if (!equals(of(state))) return null;
        Inventory inventory;
        if (size == 54) {
            if (ChestBlock.getFacing(state) != ChestBlock.getFacing(actual)
                    || state.get(ChestBlock.CHEST_TYPE) != actual.get(ChestBlock.CHEST_TYPE)) return null;
            inventory = ChestBlock.getInventory((ChestBlock) block, state, projection, pos, true);
        } else inventory = projection.getBlockEntity(pos) instanceof Inventory inv ? inv : null;
        if (inventory == null || inventory.size() != size) return null;
        var items = empty();
        for (int i = 0; i < size; i++) items.set(i, inventory.getStack(i).copy());
        return items;
    }
}
