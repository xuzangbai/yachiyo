package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;

final class ShipChestChecks {
    static void verify() {
        var player = new PlayerInventory(null,new EntityEquipment());
        var inventory = new PlayerScreenHandler(player,false,null) {
            @Override public void onContentChanged(Inventory input) {} // No world for recipe lookup.
        };
        var chest = GenericContainerScreenHandler.createGeneric9x3(4,player);
        var other = GenericContainerScreenHandler.createGeneric9x3(5,player);
        verifyFlightInventory(player,inventory,chest);
        var window = new ShipWindow();
        assert !window.busy(inventory,inventory) : "An idle player inventory should allow looting";
        inventory.setCursorStack(new ItemStack(Items.EMERALD));
        assert window.busy(inventory,inventory);
        inventory.setCursorStack(ItemStack.EMPTY);
        inventory.getCraftingInput().setStack(0,new ItemStack(Items.STICK));
        assert window.busy(inventory,inventory);
        inventory.getCraftingInput().clear();
        assert !window.open(ScreenHandlerType.GENERIC_9X3,4) : "No interaction was sent";
        assert window.busy(inventory,chest);
        window.request(ScreenHandlerType.GENERIC_9X3);
        assert !window.open(ScreenHandlerType.GENERIC_9X6,4);
        assert !window.open(ScreenHandlerType.GENERIC_9X3,4) : "Rejected request must expire";
        window.request(ScreenHandlerType.GENERIC_9X3);
        assert window.open(ScreenHandlerType.GENERIC_9X3,4);
        assert !window.busy(inventory,chest) && !window.ready(chest);
        window.received(chest,5);
        window.received(other,4);
        assert !window.ready(chest) : "An unrelated inventory cannot authorize a click";
        window.received(chest,4);
        assert window.ready(chest);
        assert window.busy(inventory,other) && !window.ready(other);
        assert !window.owns(GenericContainerScreenHandler.createGeneric9x3(4,player));
        chest.setCursorStack(new ItemStack(Items.DIAMOND));
        assert !window.ready(chest) && window.busy(inventory,chest);
        chest.setCursorStack(ItemStack.EMPTY);
        window.reset();
        window.received(chest,4);
        assert !window.ready(chest) && !window.owns(chest) : "Late snapshot after close";

        var box = ScreenHandlerType.SHULKER_BOX.create(4,player);
        window.received(box,4);
        assert window.busy(inventory,box) && !window.ready(box) : "A manually opened supply box is not ours";
        window.request(ScreenHandlerType.SHULKER_BOX);
        assert !window.open(ScreenHandlerType.GENERIC_9X3,4) && !window.requested();
        window.request(ScreenHandlerType.SHULKER_BOX);
        assert window.open(ScreenHandlerType.SHULKER_BOX,4) && !window.requested();
        assert !window.busy(inventory,box) && !window.ready(box);
        window.received(chest,4);
        assert !window.ready(chest) && !window.ready(box) : "Same ID but wrong container type";
        window.received(box,4);
        assert window.ready(box);
        assert !window.ready(inventory) && !window.busy(inventory,inventory) : "Can reopen after manual close";
        var replacement = ScreenHandlerType.SHULKER_BOX.create(4,player);
        window.received(replacement,4);
        assert window.busy(inventory,replacement) && !window.ready(replacement);
        window.request(ScreenHandlerType.SHULKER_BOX);
        assert window.open(ScreenHandlerType.SHULKER_BOX,4) && !window.ready(box);
        window.received(replacement,4);
        assert window.ready(replacement) && !window.ready(box);
        inventory.setCursorStack(new ItemStack(Items.EMERALD));
        assert window.busy(inventory,replacement) : "A hidden container must respect the inventory cursor";
    }

    private static void verifyFlightInventory(PlayerInventory player,PlayerScreenHandler inventory,
                                              GenericContainerScreenHandler chest) {
        var rocket = Items.FIREWORK_ROCKET;
        chest.getSlot(12).setStack(new ItemStack(rocket,64));
        assert ShipActions.useSlot(player,chest,rocket) < 0 : "Only use the player's own rockets";
        player.setStack(12,new ItemStack(rocket,32));
        assert ShipActions.useSlot(player,inventory,rocket) == 12;
        assert ShipActions.swapSlot(player,inventory,12) == 12;
        assert ShipActions.useSlot(player,chest,rocket) == 12;
        assert ShipActions.swapSlot(player,chest,12) == 30 : "The same player slot moves in container layouts";
        chest.setCursorStack(new ItemStack(Items.EMERALD));
        assert ShipActions.useSlot(player,chest,rocket) < 0 : "Wait to swap while the player is dragging";
        player.setStack(2,new ItemStack(rocket,8));
        assert ShipActions.useSlot(player,chest,rocket) == 2 : "Hotbar selection needs no container click";
        player.setStack(6,new ItemStack(rocket,16));
        player.setSelectedSlot(6);
        assert ShipActions.useSlot(player,inventory,rocket) == 6 : "Keep a matching main hand";
        player.setStack(PlayerInventory.OFF_HAND_SLOT,new ItemStack(rocket,1));
        assert ShipActions.useSlot(player,chest,rocket) == PlayerInventory.OFF_HAND_SLOT;
        assert chest.getCursorStack().isOf(Items.EMERALD);
        chest.setCursorStack(ItemStack.EMPTY);
        player.clear();
        inventory.setCursorStack(new ItemStack(rocket,32));
        inventory.getCraftingInput().setStack(0,new ItemStack(Items.END_STONE,5));
        assert ShipActions.inTransit(inventory,s -> s.isOf(rocket)) == 32;
        assert ShipActions.inTransit(inventory,s -> s.isOf(Items.END_STONE)) == 5;
        assert ShipActions.useSlot(player,inventory,rocket) < 0 : "Cursor stock is not a usable rocket";
        inventory.setCursorStack(ItemStack.EMPTY);
        inventory.getCraftingInput().clear();
    }
}
