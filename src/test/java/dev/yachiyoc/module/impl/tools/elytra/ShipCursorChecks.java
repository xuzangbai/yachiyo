package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.text.Text;

import java.util.function.IntConsumer;

final class ShipCursorChecks {
    private static final IntConsumer NO_CLICK = slot -> { throw new AssertionError("Unexpected click at "+slot); };

    static void run() {
        var inv = new PlayerInventory(null,new EntityEquipment());
        var inventory = new PlayerScreenHandler(inv,false,null) {
            @Override public void onContentChanged(Inventory input) {}
        };
        checkRetries(inv,inventory);
        checkSpace(inv,inventory);
        checkWindow(inv,inventory);
        checkWings(inv,inventory);
    }

    private static void checkRetries(PlayerInventory inv, PlayerScreenHandler inventory) {
        var cursor = new ShipCursor();
        inv.setStack(12,new ItemStack(Items.FIREWORK_ROCKET));
        inventory.setCursorStack(new ItemStack(Items.END_STONE,4));
        assert ShipActions.useSlot(inv,inventory,Items.FIREWORK_ROCKET) < 0;
        assert !cursor.recover(inv,inventory,inventory,null,false,false,NO_CLICK);
        int[] clicks = {0};
        // A rejected pickup must keep retrying beyond three attempts, spaced apart.
        for (int tick=0;tick<20;tick++) {
            assert !cursor.recover(inv,inventory,inventory,null,false,false,slot -> clicks[0]++);
            assert clicks[0] == tick/5+1;
        }
        assert !cursor.recover(inv,inventory,inventory,null,false,false,slot -> stow(inventory,slot));
        assert cursor.recover(inv,inventory,inventory,null,false,false,NO_CLICK);
        assert inv.count(Items.END_STONE) == 4 && inventory.getCursorStack().isEmpty();
        assert ShipActions.useSlot(inv,inventory,Items.FIREWORK_ROCKET) == 12;

        inventory.setCursorStack(new ItemStack(Items.END_STONE,4));
        for (int i=0;i<30;i++) assert !cursor.recover(inv,inventory,inventory,null,true,true,NO_CLICK);
        for (int i=0;i<19;i++) assert !cursor.recover(inv,inventory,inventory,null,true,false,NO_CLICK);
        assert !cursor.recover(inv,inventory,inventory,null,true,false,slot -> stow(inventory,slot));
        assert inv.count(Items.END_STONE) == 8;
        inv.clear();
    }

    private static void checkSpace(PlayerInventory inv, PlayerScreenHandler inventory) {
        for (int i=0;i<PlayerInventory.MAIN_SIZE;i++) inv.setStack(i,new ItemStack(Items.STONE,64));
        var named = new ItemStack(Items.END_STONE);
        named.set(DataComponentTypes.CUSTOM_NAME,Text.literal("personal"));
        inv.setStack(8,named);
        inventory.setCursorStack(new ItemStack(Items.END_STONE,6));
        var cursor = new ShipCursor();
        for (int i=0;i<10;i++) assert !cursor.recover(inv,inventory,inventory,null,false,false,NO_CLICK);
        assert cursor.full : "Never use empty crafting, equipment or offhand slots";
        inv.setStack(18,new ItemStack(Items.ELYTRA));
        inv.setStack(19,new ItemStack(Items.FIREWORK_ROCKET));
        inv.setStack(20,new ItemStack(Items.DIAMOND_PICKAXE));
        assert ShipActions.useSlot(inv,inventory,ShipActions::usableWing,cursor.blocked(inventory)) == 18;
        assert ShipActions.useSlot(inv,inventory,s -> s.isOf(Items.FIREWORK_ROCKET),cursor.blocked(inventory)) == 19;
        assert ShipActions.useSlot(inv,inventory,s -> s.isOf(Items.DIAMOND_PICKAXE),cursor.blocked(inventory)) < 0;
        assert !cursor.recover(inv,inventory,inventory,null,true,true,NO_CLICK);
        assert !cursor.blocked(inventory) : "A manual drag must cancel the emergency swap permission";
        assert !cursor.recover(inv,inventory,inventory,null,false,false,NO_CLICK);
        inv.setStack(19,new ItemStack(Items.END_STONE,62));
        assert !cursor.recover(inv,inventory,inventory,null,false,false,slot -> stow(inventory,slot));
        assert !cursor.full && inventory.getCursorStack().getCount() == 4;
        assert named.getCount() == 1 && inv.getStack(19).getCount() == 64;
        inv.setStack(2,ItemStack.EMPTY);
        for (int i=0;i<5;i++) assert !cursor.recover(inv,inventory,inventory,null,false,false,slot -> stow(inventory,slot));
        assert inventory.getCursorStack().isEmpty() && inv.getStack(2).getCount() == 4;
        inv.clear();
    }

    private static void checkWindow(PlayerInventory inv, PlayerScreenHandler inventory) {
        var window = new ShipWindow();
        var chest = GenericContainerScreenHandler.createGeneric9x3(4,inv);
        var cursor = new ShipCursor();
        chest.setCursorStack(new ItemStack(Items.DIAMOND));
        for (int i=0;i<10;i++) assert !cursor.recover(inv,inventory,chest,window,false,false,NO_CLICK);
        window.request(ScreenHandlerType.GENERIC_9X3);
        assert window.open(ScreenHandlerType.GENERIC_9X3,4);
        for (int i=0;i<10;i++) assert !cursor.recover(inv,inventory,chest,window,false,false,NO_CLICK);
        window.received(chest,4);
        inv.setStack(17,new ItemStack(Items.DIAMOND));
        assert !cursor.recover(inv,inventory,chest,window,false,false,NO_CLICK);
        assert !cursor.recover(inv,inventory,chest,window,false,false,slot -> {
            assert slot == 35 : "Map player slots through the current handler";
            stow(chest,slot);
        });
        assert inv.getStack(17).getCount() == 2;

        // A split succeeded but the server rejected both the deposit and the immediate return.
        chest.getSlot(2).setStack(new ItemStack(Items.FIREWORK_ROCKET,64));
        window.pickup = ShipTransfer.start(chest,2);
        assert ShipWithdrawal.move(chest,2,32,false,(slot,button,type) -> {
            if (slot == 2 && chest.getCursorStack().isEmpty()) chest.setCursorStack(chest.getSlot(2).takeStack(32));
        }) == 0;
        assert chest.getCursorStack().getCount() == 32;
        var replacement = GenericContainerScreenHandler.createGeneric9x3(4,inv);
        replacement.setCursorStack(chest.getCursorStack().copy());
        for (int i=0;i<10;i++) assert !cursor.recover(inv,inventory,replacement,window,false,false,NO_CLICK);
        assert !cursor.recover(inv,inventory,chest,window,false,false,NO_CLICK);
        assert !cursor.recover(inv,inventory,chest,window,false,false,slot -> {
            assert slot == 2;
            stow(chest,slot);
        });
        assert window.pickup.confirmed(chest) == 0 && chest.getSlot(2).getStack().getCount() == 64;
        chest.setCursorStack(new ItemStack(Items.FIREWORK_ROCKET,2));
        assert ShipCursor.destination(inv,chest,window.pickup) >= 27 : "Do not overfill the original slot";
        chest.getSlot(2).setStack(new ItemStack(Items.TOTEM_OF_UNDYING));
        assert ShipCursor.destination(inv,chest,window.pickup) >= 27 : "Never swap with a changed source";
        window.reset();
        assert window.pickup == null;
        inv.clear();
    }

    private static void checkWings(PlayerInventory inv, PlayerScreenHandler inventory) {
        var broken = new ItemStack(Items.ELYTRA);
        broken.setDamage(broken.getMaxDamage()-1);
        inv.setStack(0,broken);
        inv.setStack(23,new ItemStack(Items.ELYTRA));
        assert ShipActions.useSlot(inv,inventory,ShipActions::usableWing,false) == 23;
        inventory.setCursorStack(new ItemStack(Items.STONE));
        assert ShipActions.useSlot(inv,inventory,ShipActions::usableWing,false) == -1;
        inv.setStack(PlayerInventory.OFF_HAND_SLOT,new ItemStack(Items.ELYTRA));
        assert ShipActions.useSlot(inv,inventory,ShipActions::usableWing,false) == PlayerInventory.OFF_HAND_SLOT;
    }

    private static void stow(ScreenHandler h, int slot) {
        h.setCursorStack(h.getSlot(slot).insertStack(h.getCursorStack()));
    }
}
