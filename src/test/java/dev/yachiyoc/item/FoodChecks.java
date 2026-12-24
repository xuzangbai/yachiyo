package dev.yachiyoc.item;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;

import java.util.List;

public final class FoodChecks {
    public static void verify(PlayerEntity player) {
        long start = 1_000_000_000L;
        assert !EatingController.waiting(start, 0, 5);
        assert EatingController.waiting(start + 4_999_999_999L, start, 5);
        assert !EatingController.waiting(start + 5_000_000_000L, start, 5);
        EatingController.interrupt(); // No meal in progress. Do not extend the timer.
        assert !EatingController.waiting(start + 6_000_000_000L, start, 5);
        assert !EatingController.waiting(start + 100_000_000L, start, 0.1);
        assert !FoodSelection.isFood(Items.POTION.getDefaultStack());
        var stack = Items.BREAD.getDefaultStack();
        assert FoodSelection.isFood(stack);
        stack.remove(DataComponentTypes.CONSUMABLE);
        assert !FoodSelection.isFood(stack);
        var inv = player.getInventory();
        inv.setSelectedSlot(5);
        inv.setStack(5, Items.STICK.getDefaultStack());
        inv.setStack(2, Items.BREAD.getDefaultStack());
        inv.setStack(16, new ItemStack(Items.COOKED_BEEF, 3));
        inv.setStack(PlayerInventory.OFF_HAND_SLOT, Items.BREAD.getDefaultStack());
        var allowed = List.of("minecraft:cooked_beef", "minecraft:bread");
        player.getHungerManager().setFoodLevel(14);
        assert FoodSelection.find(player, List.of(), true) == -1;
        assert FoodSelection.find(player, allowed, true) == 16;
        assert FoodSelection.find(player, allowed, false) == PlayerInventory.OFF_HAND_SLOT;
        inv.setStack(PlayerInventory.OFF_HAND_SLOT, ItemStack.EMPTY);
        assert FoodSelection.find(player, allowed, false) == 2;
        assert FoodSelection.find(player, allowed.reversed(), true) == 2;
        player.getHungerManager().setFoodLevel(20);
        assert FoodSelection.find(player, allowed, true) == -1;
        inv.setStack(8, Items.GOLDEN_APPLE.getDefaultStack());
        assert FoodSelection.find(player, List.of("minecraft:golden_apple"), true) == 8;

        var swapped = new FoodSwap(16, 5, inv.getStack(5).copy(), inv.getStack(16).copy());
        var handler = player.playerScreenHandler;
        assert FoodSwap.available(player, null) && FoodSwap.available(player, handler);
        var barrel = GenericContainerScreenHandler.createGeneric9x3(8, inv);
        assert !FoodSwap.available(player, barrel) : "stale container screen";
        player.currentScreenHandler = barrel;
        assert !FoodSwap.available(player, null) : "hidden container belongs to another module";
        assert FoodSwap.available(player, barrel);
        barrel.getSlot(16).setStack(Items.DIAMOND.getDefaultStack());
        barrel.setCursorStack(Items.STONE.getDefaultStack());
        assert !FoodSwap.available(player, barrel) : "wait for the user's cursor";
        barrel.setCursorStack(ItemStack.EMPTY);
        assert FoodSwap.available(player, barrel);
        int inBarrel = swapped.sourceSlot(barrel, inv);
        assert inBarrel == 34 : "food must come from the player inventory";
        barrel.onSlotClick(inBarrel, 5, SlotActionType.SWAP, player);
        assert swapped.ready(inv) && barrel.getSlot(16).getStack().isOf(Items.DIAMOND);
        player.currentScreenHandler = handler;
        assert swapped.sourceSlot(handler, inv) == 16;
        handler.onSlotClick(swapped.sourceSlot(handler, inv), 5, SlotActionType.SWAP, player);
        assert inv.getStack(5).isOf(Items.STICK) && inv.getStack(16).getCount() == 3;
        int source = handler.getSlotIndex(inv, 16).orElseThrow();
        handler.onSlotClick(source, 5, SlotActionType.SWAP, player);
        assert swapped.ready(inv) && swapped.canSwapBack(inv) && !swapped.consumed(inv);
        inv.getStack(5).decrement(1);
        assert swapped.consumed(inv) && swapped.canSwapBack(inv);
        handler.onSlotClick(source, 5, SlotActionType.SWAP, player);
        assert inv.getStack(5).isOf(Items.STICK) && inv.getStack(16).getCount() == 2;
        inv.setStack(16, Items.MUSHROOM_STEW.getDefaultStack());
        var stew = new FoodSwap(16, 5, inv.getStack(5).copy(), inv.getStack(16).copy());
        handler.onSlotClick(source, 5, SlotActionType.SWAP, player);
        inv.setStack(5, Items.BOWL.getDefaultStack());
        assert stew.consumed(inv) && stew.canSwapBack(inv);
        inv.setStack(5, Items.STONE.getDefaultStack());
        assert !stew.canSwapBack(inv);
        inv.setStack(5, Items.MUSHROOM_STEW.getDefaultStack());
        inv.setStack(16, Items.DIAMOND.getDefaultStack());
        assert !stew.canSwapBack(inv) : "A different action owns the original slot";
    }
}
