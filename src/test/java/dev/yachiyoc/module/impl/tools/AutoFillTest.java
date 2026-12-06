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
        checkPlacementDelay();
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
        checkRepair(inv, slots, goal);
        checkInitialContents(inv, slots, goal);
        checkCursorRecovery();
    }

    private static void checkInitialContents(SimpleInventory inv, List<Slot> slots, List<ItemStack> goal) {
        inv.clear();
        inv.setStack(0, new ItemStack(Items.STONE, 12));
        inv.setStack(9, new ItemStack(Items.STICK, 10));
        rejected(slots, goal);
        assert repair(slots, goal).equals(new FillTransfer.Move(0, 10, 12));
        inv.setStack(10, new ItemStack(Items.DIAMOND, 64));
        assert dropPlan(slots, goal).equals(new FillTransfer.Move(0, -1, 12));
        inv.getStack(9).decrement(1);
        try {
            dropPlan(slots, goal);
            throw new AssertionError("Shortage must prevent dropping items");
        } catch (IllegalArgumentException expected) {
            assert inv.getStack(0).getCount() == 12;
        }
        inv.setStack(0, ItemStack.EMPTY);
        inv.setStack(4, new ItemStack(Items.STICK, 3));
        assert dropPlan(slots, goal).equals(new FillTransfer.Move(4, 9, 3));
        inv.getStack(9).increment(1);
        inv.setStack(10, ItemStack.EMPTY);
        inv.getStack(4).set(DataComponentTypes.CUSTOM_NAME, Text.literal("named"));
        assert dropPlan(slots, goal).equals(new FillTransfer.Move(4, 10, 3));
    }

    private static FillTransfer.Move dropPlan(List<Slot> slots, List<ItemStack> goal) {
        int[] available = slots.stream().mapToInt(s -> s.getStack().getCount()).toArray();
        return FillTransfer.plan(slots, goal, available, FillTransfer.Handling.DROP, i -> true);
    }

    private static void checkCursorRecovery() {
        var bag = new SimpleInventory(1);
        var dest = new Slot(bag, 0, 0, 0);
        var slots = List.of(new Slot(new SimpleInventory(1), 0, 0, 0), dest);
        var original = new ItemStack(Items.STICK, 5);
        var cursor = original.copyWithCount(3);
        assert FillTransfer.recoverySlot(slots, bag, cursor, original) == dest;
        assert FillTransfer.recoverySlot(slots, bag, cursor, ItemStack.EMPTY) == null;
        assert FillTransfer.recoverySlot(slots, bag, cursor.copyWithCount(6), original) == null;
        bag.setStack(0, new ItemStack(Items.DIAMOND));
        assert FillTransfer.recoverySlot(slots, bag, cursor, original) == null;
        bag.clear();
        cursor.set(DataComponentTypes.CUSTOM_NAME, Text.literal("filter"));
        assert FillTransfer.recoverySlot(slots, bag, cursor, original) == null;
    }

    private static void checkRepair(SimpleInventory inv, List<Slot> slots, List<ItemStack> goal) {
        inv.clear();
        inv.setStack(0, new ItemStack(Items.STICK, 10));
        // Three surplus items can supply the missing stack in the last slot.
        assert repair(slots, goal).equals(new FillTransfer.Move(0, 9, 3));
        inv.setStack(8, new ItemStack(Items.DIAMOND));
        assert repair(slots, goal).equals(new FillTransfer.Move(0, 9, 3));
        inv.setStack(9, new ItemStack(Items.STONE, 64));
        try {
            repair(slots, goal);
            throw new AssertionError("Not enough room to recover both items");
        } catch (IllegalArgumentException expected) {
            assert inv.getStack(0).getCount() == 10 && inv.getStack(10).isEmpty();
        }
        inv.setStack(9, ItemStack.EMPTY);
        inv.getStack(0).set(DataComponentTypes.CUSTOM_NAME, Text.literal("filter"));
        try {
            repair(slots, goal);
            throw new AssertionError("Named sticks cannot supply the missing plain sticks");
        } catch (IllegalArgumentException expected) {
            assert inv.getStack(8).isOf(Items.DIAMOND) && inv.getStack(9).isEmpty();
        }
    }

    private static FillTransfer.Move repair(List<Slot> slots, List<ItemStack> goal) {
        int[] available = slots.stream().mapToInt(s -> s.getStack().getCount()).toArray();
        return FillTransfer.plan(slots, goal, available, FillTransfer.Handling.TAKE, i -> true);
    }

    private static void checkPlacementDelay() {
        var module = new AutoFill();
        assert module.settings().stream().noneMatch(s -> s.id().equals("repair"));
        var initial = (dev.yachiyoc.module.setting.BoolSetting) module.settings().stream()
                .filter(s -> s.id().equals("process_initial")).findFirst().orElseThrow();
        var initialMode = module.settings().stream().filter(s -> s.id().equals("initial_mode")).findFirst().orElseThrow();
        assert !initial.get() && !initialMode.isVisible();
        assert initialMode.get() == AutoFill.InitialMode.TAKE;
        initial.set(true);
        assert initialMode.isVisible();
        initialMode.fromJson(new com.google.gson.JsonPrimitive("DROP"));
        assert initialMode.get() == AutoFill.InitialMode.DROP;
        initial.set(false);
        assert !initialMode.isVisible();
        var delay = (dev.yachiyoc.module.setting.DoubleSetting) module.settings().stream()
                .filter(s -> s.id().equals("place_delay")).findFirst().orElseThrow();
        assert delay.get() == 2;
        for (int interval = 1; interval <= 20; interval++) {
            delay.set((double) interval);
            assert module.placementDue(1, 0);
            for (int elapsed = 0; elapsed < interval; elapsed++)
                assert !module.placementDue(37 + elapsed, 37);
            assert module.placementDue(37 + interval, 37);
            assert module.placementDue(38 + interval, 37);
        }
        delay.set(7.4);
        var saved = delay.toJson();
        delay.set(0.0);
        assert delay.get() == 1;
        delay.set(21.0);
        assert delay.get() == 20;
        delay.fromJson(saved);
        assert delay.get() == 7;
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
