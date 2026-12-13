package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;

final class ShipChestChecks {
    static void verify() {
        var player = new PlayerInventory(null,new EntityEquipment());
        var inventory = new PlayerScreenHandler(player,false,null);
        var chest = GenericContainerScreenHandler.createGeneric9x3(4,player);
        var other = GenericContainerScreenHandler.createGeneric9x3(5,player);
        var window = new ShipChests.Window();
        assert !window.busy(inventory,inventory) : "An idle player inventory should allow looting";
        inventory.setCursorStack(new ItemStack(Items.EMERALD));
        assert window.busy(inventory,inventory);
        inventory.setCursorStack(ItemStack.EMPTY);
        assert !window.open(ScreenHandlerType.GENERIC_9X3,4) : "No interaction was sent";
        assert window.busy(inventory,chest);
        window.requested = true;
        assert !window.open(ScreenHandlerType.GENERIC_9X6,4);
        assert !window.open(ScreenHandlerType.GENERIC_9X3,4) : "Rejected request must expire";
        window.requested = true;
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
    }
}
