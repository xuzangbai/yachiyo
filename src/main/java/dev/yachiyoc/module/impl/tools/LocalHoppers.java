package dev.yachiyoc.module.impl.tools;

import net.minecraft.block.*;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.inventory.Inventory;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import java.util.LinkedHashSet;
import java.util.Set;

final class LocalHoppers {
    private final FakeAdmin.Session s;
    private final Set<BlockPos> active = new LinkedHashSet<>();
    private record GroundStack(ItemStack original, ItemEntity remaining) {}
    private final java.util.Map<ItemEntity,GroundStack> ground = new java.util.WeakHashMap<>();
    boolean ticking;
    LocalHoppers(FakeAdmin.Session s) { this.s = s; }

    void near(BlockPos pos) {
        track(pos);
        for (Direction side : Direction.values()) track(pos.offset(side));
    }
    void track(BlockPos pos) {
        if (s.world.getBlockState(pos).isOf(Blocks.HOPPER)) active.add(pos.toImmutable());
    }
    void rememberInventory(BlockPos pos) {
        if (!s.loaded(pos)) return;
        var state = s.world.getBlockState(pos);
        if (!(s.world.getBlockEntity(pos) instanceof Inventory) && !(state.getBlock() instanceof InventoryProvider)) return;
        if (!s.changes.contains(pos)) s.changes.remember(pos);
        if (state.getBlock() instanceof ChestBlock && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) {
            var other = pos.offset(ChestBlock.getFacing(state));
            if (s.loaded(other) && s.world.getBlockState(other).isOf(state.getBlock()) && !s.changes.contains(other))
                s.changes.remember(other);
        }
    }

    ItemEntity pickup(ItemEntity item) {
        if (s.manager.owns(item)) return item;
        var copy = ground.get(item);
        if (copy == null || !ItemStack.areEqual(copy.original,item.getStack())) {
            var remaining = new ItemEntity(s.world,item.getX(),item.getY(),item.getZ(),item.getStack().copy());
            copy = new GroundStack(item.getStack().copy(),remaining);
            ground.put(item,copy);
        }
        return copy.remaining;
    }
    ItemStack visibleStack(ItemEntity item, ItemStack real) {
        var copy = ground.get(item);
        return copy != null && ItemStack.areEqual(copy.original,real) ? copy.remaining.getStack() : real;
    }
    void tick() {
        if (active.isEmpty()) return;
        for (var pos : java.util.List.copyOf(active)) {
            if (!s.loaded(pos) || !(s.world.getBlockEntity(pos) instanceof HopperBlockEntity hopper)) {
                active.remove(pos);
                continue;
            }
            var state = hopper.getCachedState();
            rememberInventory(pos);
            if (state.get(HopperBlock.ENABLED)) {
                rememberInventory(pos.up());
                rememberInventory(pos.offset(state.get(HopperBlock.FACING)));
            }
            ticking = true;
            try { HopperBlockEntity.serverTick(s.world,pos,state,hopper); }
            finally { ticking = false; }
        }
    }
}
