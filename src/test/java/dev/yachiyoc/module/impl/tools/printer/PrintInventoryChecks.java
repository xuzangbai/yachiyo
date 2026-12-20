package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.module.impl.tools.printer.PrintInventory.RefillMode;
import dev.yachiyoc.module.impl.tools.printer.PrintInventory.RefillWindow;
import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.util.PlayerInput;

import java.util.ArrayList;
import java.util.List;

final class PrintInventoryChecks {
    static void verify() {
        var inv = new PlayerInventory(null, new EntityEquipment());
        var switches = new PrintInventory();
        for (var item : List.of(Items.FLOWER_POT, Items.DANDELION, Items.CAKE, Items.CANDLE, Items.RED_CANDLE,
                Items.WATER_BUCKET, Items.LAVA_BUCKET)) {
            assert PrintInventory.usable(new ItemStack(item), item) : item;
        }
        for (var item : List.of(Items.BUCKET, Items.MILK_BUCKET, Items.COD_BUCKET)) {
            assert !PrintInventory.usable(new ItemStack(item), item) : item;
        }
        inv.setSelectedSlot(3);
        inv.setStack(8, new ItemStack(Items.STONE));
        inv.setStack(35, new ItemStack(Items.DIRT));
        assert PrintInventory.find(inv, PrintInventory.Source.HAND, Items.STONE) == -1;
        assert PrintInventory.find(inv, PrintInventory.Source.HOTBAR, Items.STONE) == 8;
        assert PrintInventory.find(inv, PrintInventory.Source.HOTBAR, Items.DIRT) == -1;
        assert PrintInventory.find(inv, PrintInventory.Source.INVENTORY, Items.DIRT) == 35;
        var handler = new PlayerScreenHandler(inv, false, null) {
            @Override public void onContentChanged(Inventory input) {}
        };
        assert PrintInventory.backpackIndex(handler, inv, 35, 8) == 35;
        assert PrintInventory.backpackIndex(handler, inv, 8, 8) == -1;
        assert PrintInventory.backpackIndex(handler, inv, 36, 8) == -1;
        assert PrintInventory.backpackIndex(handler, inv, 35, 9) == -1;
        var chest = GenericContainerScreenHandler.createGeneric9x3(17, inv);
        chest.getSlot(9).setStack(new ItemStack(Items.DIAMOND));
        chest.setCursorStack(new ItemStack(Items.APPLE, 2));
        assert PrintInventory.backpackIndex(chest, inv, 9, 0) == 27;
        assert PrintInventory.backpackIndex(chest, inv, 35, 8) == 53;
        assert chest.getSlot(9).getStack().isOf(Items.DIAMOND);
        assert chest.getCursorStack().getCount() == 2;
        var large = GenericContainerScreenHandler.createGeneric9x6(18, inv);
        assert PrintInventory.backpackIndex(large, inv, 9, 0) == 54;
        assert PrintInventory.backpackIndex(large, inv, 35, 8) == 80;
        inv.setStack(0, new ItemStack(Items.STONE, 65));
        assert PrintInventory.backpackIndex(handler, inv, 35, 0) == -1;
        switches.watch(inv);
        var synced = new ArrayList<Integer>();
        PrintInventory.withHotbar(inv, 8, () -> synced.add(inv.getSelectedSlot()), () -> {
            assert inv.getSelectedStack().isOf(Items.STONE);
        });
        assert synced.equals(List.of(8, 3)) && !switches.overridden(inv);
        PrintInventory.withHotbar(inv, 8, () -> {}, () -> inv.setSelectedSlot(4));
        switches.watch(inv);
        assert inv.getSelectedSlot() == 4 && switches.overridden(inv);
        switches.release(null, true);
        assert !switches.overridden(inv);

        for (var held : List.of(ItemStack.EMPTY, new ItemStack(Items.DIAMOND_PICKAXE))) {
            for (int amount : new int[]{1, 64}) {
                inv.setStack(4, held);
                inv.setStack(35, new ItemStack(Items.DIRT, amount));
                assert PrintInventory.withBackpack(inv, 35, () -> swap(inv), () -> {
                    assert inv.getSelectedStack().isOf(Items.DIRT);
                    inv.getSelectedStack().decrement(1);
                });
                assert ItemStack.areEqual(inv.getSelectedStack(), held);
                assert inv.getStack(35).getCount() == amount - 1;
            }
        }
        assert !PrintInventory.withBackpack(inv, 35, () -> {}, () -> {
            throw new AssertionError("A rejected swap must not trigger placement");
        });
        try {
            PrintInventory.withBackpack(inv, 35, () -> swap(inv), () -> { throw new IllegalStateException(); });
            throw new AssertionError("Expected callback failure");
        } catch (IllegalStateException expected) {
            assert inv.getSelectedStack().isOf(Items.DIAMOND_PICKAXE) && inv.getStack(35).isOf(Items.DIRT);
        }
        PrintInventory.withBackpack(inv, 35, () -> swap(inv), () -> inv.setStack(35, new ItemStack(Items.APPLE)));
        assert inv.getStack(35).isOf(Items.APPLE) : "Do not undo someone else's inventory change";

        for (var held : List.of(ItemStack.EMPTY, new ItemStack(Items.DIAMOND_PICKAXE))) {
            for (var fluid : List.of(Items.WATER_BUCKET, Items.LAVA_BUCKET, Items.POWDER_SNOW_BUCKET)) {
                inv.setStack(4, held);
                inv.setStack(35, new ItemStack(fluid));
                assert PrintInventory.find(inv, PrintInventory.Source.INVENTORY, fluid) == 35;
                assert PrintInventory.withBackpack(inv, 35, () -> swap(inv), () -> {});
                assert ItemStack.areEqual(inv.getSelectedStack(), held) && inv.getStack(35).isOf(fluid);
                assert PrintInventory.withBackpack(inv, 35, () -> swap(inv), () -> {
                    assert inv.getSelectedStack().isOf(fluid);
                    inv.setStack(4, new ItemStack(Items.BUCKET));
                });
                assert ItemStack.areEqual(inv.getSelectedStack(), held) && inv.getStack(35).isOf(Items.BUCKET);
            }
        }

        verifyRefillWindow();
        verifyReserve();
        verifyFreeSlot();
    }

    private static void verifyFreeSlot() {
        var inv = new PlayerInventory(null, new EntityEquipment());
        var mode = RefillMode.SELECT_FREE;
        assert mode.automatic() && !mode.usesCache();
        inv.setSelectedSlot(0);
        assert PrintInventory.refillDestination(inv, 8, mode, 0) == 1 : "Prefer another empty slot";
        inv.setStack(0, new ItemStack(Items.STONE_BRICKS, 3));
        inv.setStack(1, new ItemStack(Items.DIRT));
        assert PrintInventory.refillDestination(inv, 1, mode, 0) == 2 : "A hidden cache setting must not force a swap";
        for (int i = 2; i < 9; i++) inv.setStack(i, new ItemStack(Items.DIAMOND_PICKAXE));
        inv.setStack(3, new ItemStack(Items.TOTEM_OF_UNDYING));
        inv.setStack(4, new ItemStack(Items.SHULKER_BOX));
        inv.setStack(8, new ItemStack(Items.GLASS));
        assert PrintInventory.refillDestination(inv, 8, mode, 0) == 1;
        assert PrintInventory.refillDestination(inv, 0, mode, 1 << 1) == 2 : "Tools can be exchanged";
        assert PrintInventory.refillDestination(inv, 1, RefillMode.NONE, 0) == -1;
        assert PrintInventory.refillDestination(inv, 2, RefillMode.MAIN_HAND, 0) == 0;
        assert PrintInventory.refillDestination(inv, 3, RefillMode.SILENT_CACHE, 0) == 3;
        assert PrintInventory.refillDestination(inv, 3, RefillMode.NORMAL, 1 << 3) == 1;
        int all = (1 << PlayerInventory.HOTBAR_SIZE) - 1;
        for (var refill : RefillMode.values()) {
            if (refill == RefillMode.NONE) continue;
            assert PrintInventory.refillDestination(inv, 4, refill, all) == -1;
            for (int i = 0; i < PlayerInventory.HOTBAR_SIZE; i++) {
                int reserved = all ^ (1 << i);
                assert PrintInventory.refillDestination(inv, -1, refill, reserved) == i : refill + " slot " + i;
            }
        }
        var switches = new PrintInventory();
        switches.watch(inv);
        inv.setStack(8, new ItemStack(Items.STONE_BRICKS, 64));
        switches.selectForUse(inv, 8);
        assert !switches.overridden(inv) && inv.getSelectedSlot() == 8;
        assert inv.getStack(0).getCount() == 3 && inv.getSelectedStack().getCount() == 64;
        assert PrintInventory.find(inv, PrintInventory.Source.INVENTORY, Items.STONE_BRICKS) == 8;
        PrintInventory.withHotbar(inv, 1, () -> {}, () -> { assert inv.getSelectedSlot() == 1; });
        assert inv.getSelectedSlot() == 8 && !switches.overridden(inv);
        switches.selectForUse(inv, 1);
        assert inv.getSelectedSlot() == 1 && !switches.overridden(inv) && !switches.restoring();
        switches.selectForUse(inv, 8);
        assert inv.getSelectedSlot() == 8 && !switches.overridden(inv) && !switches.restoring();
        inv.setSelectedSlot(2);
        assert switches.overridden(inv);
    }

    private static void verifyReserve() {
        var inv = new PlayerInventory(null, new EntityEquipment());
        inv.setStack(0, new ItemStack(Items.STONE_BRICKS, 4));
        inv.setStack(9, new ItemStack(Items.STONE_BRICKS, 16));
        inv.setStack(20, new ItemStack(Items.STONE_BRICKS, 64));
        assert PrintInventory.reserve(inv, 0) == -1;
        inv.getStack(0).decrement(1);
        assert PrintInventory.reserve(inv, 0) == 20;
        inv.setStack(8, new ItemStack(Items.STONE_BRICKS, 4));
        assert PrintInventory.reserve(inv, 0) == -1 : "Another stack is already on the hotbar";
        inv.setStack(8, ItemStack.EMPTY);
        inv.getStack(20).set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME, net.minecraft.text.Text.literal("Keep"));
        assert PrintInventory.reserve(inv, 0) == 9;
        inv.setStack(9, new ItemStack(Items.STONE_BRICKS, 3));
        assert PrintInventory.reserve(inv, 0) == -1;
        assert PrintInventory.reserve(inv, -1) == -1;
        assert PrintInventory.reserve(inv, 9) == -1;
    }

    private static void verifyRefillWindow() {
        var idle = PlayerInput.DEFAULT;
        assert PrintInventory.refillInput(idle, idle, false) == RefillWindow.READY;
        assert PrintInventory.refillInput(idle, idle, true) == RefillWindow.PAUSE;
        // Include sneak + movement, jump and transitions on either side of the input sample.
        for (int mask = 1; mask < 128; mask++) {
            var input = new PlayerInput((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0, (mask & 8) != 0,
                    (mask & 16) != 0, (mask & 32) != 0, (mask & 64) != 0);
            assert PrintInventory.refillInput(input, idle, false) == RefillWindow.PAUSE : input;
            assert PrintInventory.refillInput(idle, input, false) == RefillWindow.PAUSE : input;
            assert PrintInventory.refillInput(input, input, false) == RefillWindow.PAUSE : input;
        }
    }

    private static void swap(PlayerInventory inv) {
        var held = inv.getStack(4);
        inv.setStack(4, inv.getStack(35));
        inv.setStack(35, held);
    }
}
