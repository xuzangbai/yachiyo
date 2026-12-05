package dev.yachiyoc.module.impl.tools;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public final class AutoFillTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        var loader = new net.fabricmc.loader.impl.launch.knot.Knot(net.fabricmc.api.EnvType.CLIENT).init(args);
        loader.loadClass(AutoFillTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws IOException {
        if (!AutoFillTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        var dispenser = FillContainer.of(Blocks.DISPENSER.getDefaultState());
        assert dispenser.size() == 9;
        assert !dispenser.equals(FillContainer.of(Blocks.DROPPER.getDefaultState()));
        assert FillContainer.of(Blocks.ENDER_CHEST.getDefaultState()) == null;
        var left = Blocks.CHEST.getDefaultState().with(ChestBlock.CHEST_TYPE, ChestType.LEFT);
        var right = left.with(ChestBlock.CHEST_TYPE, ChestType.RIGHT);
        var chest = FillContainer.of(left);
        assert chest.size() == 54;
        assert chest.anchor(left, BlockPos.ORIGIN).equals(
                chest.anchor(right, BlockPos.ORIGIN.offset(ChestBlock.getFacing(left))));

        var inv = new SimpleInventory(11);
        List<Slot> slots = new ArrayList<>();
        for (int i = 0; i < inv.size(); i++) slots.add(new Slot(inv, i, 0, 0));
        var goal = dispenser.empty();
        goal.set(0, new ItemStack(Items.STICK, 7));
        goal.set(8, new ItemStack(Items.STICK, 3));
        inv.setStack(0, new ItemStack(Items.STICK, 2));
        inv.setStack(9, new ItemStack(Items.STICK, 4));
        inv.setStack(10, new ItemStack(Items.STICK, 4));
        assert next(slots, goal).equals(new FillTransfer.Move(9, 0, 4));
        inv.getStack(10).decrement(1);
        rejected(slots, goal);
        inv.getStack(10).increment(1);
        inv.getStack(10).set(DataComponentTypes.CUSTOM_NAME, Text.literal("filter"));
        rejected(slots, goal);
        inv.setStack(10, new ItemStack(Items.STICK, 4));
        inv.setStack(7, new ItemStack(Items.STONE));
        rejected(slots, goal);
        inv.setStack(7, ItemStack.EMPTY);
        inv.setStack(0, new ItemStack(Items.STICK, 8));
        rejected(slots, goal);
        inv.setStack(0, goal.get(0).copy());
        inv.setStack(8, goal.get(8).copy());
        assert next(slots, goal) == null;
        assert FillTransfer.equal(goal, slots.subList(0, 9).stream().map(Slot::getStack).toList());
        checkRecords(dispenser, goal);
    }

    private static void checkRecords(FillContainer type, List<ItemStack> goal) throws IOException {
        var store = new FillStore();
        String key = FillStore.key(java.util.UUID.randomUUID().toString(), BlockPos.ORIGIN, type);
        var path = FillStore.path(key);
        try {
            assert store.entry(key) == null;
            store.record(key, goal, goal, false);
            store.unload();
            assert store.entry(key).status() == FillStore.Status.UNCHECKED;
            for (int i = 0; i < 2; i++) {
                store.record(key, store.entry(key).goal(), type.empty(), true);
                store.unload();
                var result = store.entry(key);
                assert result.status() == FillStore.Status.MISMATCH;
                assert FillTransfer.equal(result.goal(), goal);
                assert FillTransfer.equal(result.slots(), type.empty());
            }
            store.record(key, store.entry(key).goal(), goal, true);
            assert store.entry(key).status() == FillStore.Status.VERIFIED;
            var legacy = com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            legacy.remove("status");
            Files.writeString(path, legacy.toString());
            store.unload();
            assert store.entry(key).status() == FillStore.Status.VERIFIED;
            assert FillTransfer.equal(store.entry(key).goal(), goal);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static FillTransfer.Move next(List<Slot> slots, List<ItemStack> goal) {
        return FillTransfer.plan(slots, goal, slots.stream().mapToInt(s -> s.getStack().getCount()).toArray());
    }

    private static void rejected(List<Slot> slots, List<ItemStack> goal) {
        try {
            next(slots, goal);
            throw new AssertionError("Unsafe layout accepted");
        } catch (IllegalArgumentException expected) {
            assert !expected.getMessage().isEmpty();
        }
    }
}
