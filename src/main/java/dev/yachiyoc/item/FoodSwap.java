package dev.yachiyoc.item;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;

/** One reversible hand change. Never swap an unrelated stack back over another action. */
record FoodSwap(int source, int originalSlot, ItemStack original, ItemStack food) {
    static FoodSwap prepare(ClientPlayerEntity player, ClientPlayerInteractionManager manager, int source) {
        var inv = player.getInventory();
        var change = new FoodSwap(source, inv.getSelectedSlot(), inv.getSelectedStack().copy(), inv.getStack(source).copy());
        if (change.fromInventory()) {
            change.swap(player, manager);
        } else if (source != PlayerInventory.OFF_HAND_SLOT && source != change.originalSlot) {
            inv.setSelectedSlot(source);
        }
        return change;
    }

    Hand hand() {
        return source == PlayerInventory.OFF_HAND_SLOT ? Hand.OFF_HAND : Hand.MAIN_HAND;
    }

    boolean fromInventory() {
        return source >= PlayerInventory.getHotbarSize() && source < PlayerInventory.MAIN_SIZE;
    }

    private int selected() {
        return PlayerInventory.isValidHotbarIndex(source) ? source : originalSlot;
    }

    boolean ready(PlayerInventory inv) {
        return inv.getSelectedSlot() == selected() && ItemStack.areEqual(inv.getStack(foodSlot()), food)
                && (!fromInventory() || ItemStack.areEqual(inv.getStack(source), original));
    }

    private int foodSlot() {
        return fromInventory() ? originalSlot : source;
    }

    boolean consumed(PlayerInventory inv) {
        ItemStack current = inv.getStack(foodSlot());
        if (food.getCount() > 1) return current.getCount() == food.getCount() - 1
                && ItemStack.areItemsAndComponentsEqual(food, current);
        var remainder = food.get(DataComponentTypes.USE_REMAINDER);
        return remainder == null ? current.isEmpty() : ItemStack.areEqual(remainder.convertInto(), current);
    }

    boolean canSwapBack(PlayerInventory inv) {
        return fromInventory() && ItemStack.areEqual(inv.getStack(source), original)
                && (ItemStack.areEqual(inv.getStack(originalSlot), food) || consumed(inv));
    }

    void restore(ClientPlayerEntity player, ClientPlayerInteractionManager manager) {
        var inv = player.getInventory();
        if (canSwapBack(inv)) {
            swap(player, manager);
        } else if (selected() != originalSlot && inv.getSelectedSlot() == selected()) {
            inv.setSelectedSlot(originalSlot);
        }
    }

    private void swap(ClientPlayerEntity player, ClientPlayerInteractionManager manager) {
        var handler = player.currentScreenHandler;
        if (!handler.getCursorStack().isEmpty()) return;
        int slot = handler.getSlotIndex(player.getInventory(), source).orElse(-1);
        if (slot >= 0) manager.clickSlot(handler.syncId, slot, originalSlot, SlotActionType.SWAP, player);
    }
}
