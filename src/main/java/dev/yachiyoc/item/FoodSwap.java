package dev.yachiyoc.item;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.util.Hand;

/** One reversible hand change. Never swap an unrelated stack back over another action. */
record FoodSwap(int source, int originalSlot, ItemStack original, ItemStack food) {
    static boolean available(ClientPlayerEntity player) {
        var screen = MinecraftClient.getInstance().currentScreen;
        return available(player, screen instanceof HandledScreen<?> handled ? handled.getScreenHandler() : null);
    }

    // A menu or chat leaves the player inventory active. A hidden container belongs to another module.
    static boolean available(PlayerEntity player, ScreenHandler visible) {
        var handler = player.currentScreenHandler;
        return handler == (visible == null ? player.playerScreenHandler : visible)
                && handler.getCursorStack().isEmpty();
    }

    static FoodSwap prepare(ClientPlayerEntity player, int source) {
        var inv = player.getInventory();
        var change = new FoodSwap(source, inv.getSelectedSlot(), inv.getSelectedStack().copy(), inv.getStack(source).copy());
        if (change.fromInventory()) {
            if (!change.swap(player)) return null;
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

    boolean restore(ClientPlayerEntity player) {
        var inv = player.getInventory();
        if (canSwapBack(inv)) {
            // Recheck the cursor and resolve slots again if the UI changed during the meal.
            return available(player) && swap(player);
        } else if (selected() != originalSlot && inv.getSelectedSlot() == selected()) {
            inv.setSelectedSlot(originalSlot);
        }
        return true;
    }

    int sourceSlot(ScreenHandler handler, PlayerInventory inv) {
        int from = handler.getSlotIndex(inv, source).orElse(-1);
        int to = handler.getSlotIndex(inv, originalSlot).orElse(-1);
        if (from < 0 || to < 0 || !handler.getSlot(from).isEnabled() || !handler.getSlot(to).isEnabled()) return -1;
        return from;
    }

    private boolean swap(ClientPlayerEntity player) {
        var handler = player.currentScreenHandler;
        int slot = sourceSlot(handler, player.getInventory());
        return slot >= 0 && ItemSwitchController.FOOD.swap(handler, slot, originalSlot);
    }
}
