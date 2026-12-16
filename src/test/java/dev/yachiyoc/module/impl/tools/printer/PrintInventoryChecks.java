package dev.yachiyoc.module.impl.tools.printer;

import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.PlayerScreenHandler;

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

        for (int i = 0; i < 9; i++) inv.setStack(i, new ItemStack(Items.DIAMOND_PICKAXE));
        inv.setStack(0, new ItemStack(Items.TOTEM_OF_UNDYING));
        assert PrintInventory.findHotbarCacheSlot(inv) == -1;
        inv.setStack(2, new ItemStack(Items.STONE));
        inv.setStack(3, new ItemStack(Items.STONE));
        inv.setStack(8, ItemStack.EMPTY);
        assert PrintInventory.findHotbarCacheSlot(inv) == 8;
        inv.setStack(8, new ItemStack(Items.DIRT));
        assert PrintInventory.findHotbarCacheSlot(inv) == 3;
        inv.setStack(3, new ItemStack(Items.TOTEM_OF_UNDYING));
        PrintInventory.recordUse(inv, Items.STONE);
        assert PrintInventory.findHotbarCacheSlot(inv) == 8;
        for (int i = 0; i < 27; i++) PrintInventory.recordUse(inv, Items.GLASS);
        assert PrintInventory.findHotbarCacheSlot(inv) == 2;
    }

    private static void swap(PlayerInventory inv) {
        var held = inv.getStack(4);
        inv.setStack(4, inv.getStack(35));
        inv.setStack(35, held);
    }
}
