package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.item.HotbarSwitchController;
import dev.yachiyoc.mixin.ClientPlayerInteractionManagerAccessor;
import dev.yachiyoc.net.PostManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.PlayerInput;

final class PrintInventory {
    enum Source { HAND, HOTBAR, INVENTORY }
    enum SwitchMode { SILENT, NORMAL, HAND }
    enum RefillWindow { READY, PAUSE, HOTBAR_ONLY }
    enum RefillMode {
        NONE, NORMAL, SILENT_CACHE, MAIN_HAND, SELECT_FREE;

        boolean automatic() { return this == SILENT_CACHE || this == MAIN_HAND || this == SELECT_FREE; }
        boolean usesCache() { return this == SILENT_CACHE || this == NORMAL; }
    }

    static final int LOW_STACK = 3;
    private int original = -1, selected = -1;
    private record Restore(ClientPlayerEntity player, ClientPlayerInteractionManager manager, int hand, int slot) {}
    private Restore restoreTicket;

    static boolean usable(ItemStack stack, Item item) {
        if (stack.isEmpty() || !stack.isOf(item) || !(item instanceof BlockItem || placeableBucket(item))) return false;
        var contents = stack.get(DataComponentTypes.CONTAINER);
        return contents == null || !contents.iterateNonEmpty().iterator().hasNext();
    }

    private static boolean placeableBucket(Item item) {
        return item == Items.WATER_BUCKET || item == Items.LAVA_BUCKET || item == Items.POWDER_SNOW_BUCKET;
    }

    static int find(PlayerInventory inv, Source source, Item item) {
        if (usable(inv.getSelectedStack(), item)) return inv.getSelectedSlot();
        if (source == Source.HAND) return -1;
        int limit = source == Source.HOTBAR ? PlayerInventory.HOTBAR_SIZE : PlayerInventory.MAIN_SIZE;
        for (int i = 0; i < limit; i++) {
            if (usable(inv.getStack(i), item)) return i;
        }
        return -1;
    }

    // Replace a nearly empty building stack only with a larger, identical one.
    // A second usable hotbar stack already serves as a reserve.
    static int reserve(PlayerInventory inv, int slot) {
        if (!PlayerInventory.isValidHotbarIndex(slot)) return -1;
        var stack = inv.getStack(slot);
        if (stack.getCount() > LOW_STACK || !(stack.getItem() instanceof BlockItem)
                || !usable(stack, stack.getItem())) return -1;
        for (int i = 0; i < PlayerInventory.HOTBAR_SIZE; i++) {
            if (i != slot && usable(inv.getStack(i), stack.getItem())) return -1;
        }
        int best = -1, amount = LOW_STACK;
        for (int i = PlayerInventory.HOTBAR_SIZE; i < PlayerInventory.MAIN_SIZE; i++) {
            var candidate = inv.getStack(i);
            if (candidate.getCount() > amount && ItemStack.areItemsAndComponentsEqual(candidate, stack)) {
                best = i;
                amount = candidate.getCount();
            }
        }
        return best;
    }

    static RefillWindow refillInput(PlayerInput current, PlayerInput sent, boolean sprinting) {
        // Pause one input sample even when the player has just pressed or released a key.
        return sprinting || !PlayerInput.DEFAULT.equals(current) || !PlayerInput.DEFAULT.equals(sent)
                ? RefillWindow.PAUSE : RefillWindow.READY;
    }

    static RefillWindow refillWindow(ClientPlayerEntity player) {
        return refillInput(player.input.playerInput, player.getLastPlayerInput(), player.isSprinting());
    }

    static int refillDestination(PlayerInventory inv, int requested, RefillMode mode, int neededSlots) {
        if (mode == RefillMode.NONE) return -1;
        int held = inv.getSelectedSlot();
        if (mode == RefillMode.MAIN_HAND && (neededSlots & (1 << held)) == 0) return held;
        if (mode.usesCache() && PlayerInventory.isValidHotbarIndex(requested)
                && (neededSlots & (1 << requested)) == 0) return requested;

        // Any stack may be moved into the backpack. Only slots in the current print plan are reserved.
        int first = -1;
        for (int i = 0; i < PlayerInventory.HOTBAR_SIZE; i++) {
            if (i == held || (neededSlots & (1 << i)) != 0) continue;
            if (inv.getStack(i).isEmpty()) return i;
            if (first < 0) first = i;
        }
        if (first >= 0) return first;
        return (neededSlots & (1 << held)) == 0 ? held : -1;
    }

    private static boolean ready(MinecraftClient mc) {
        var player = mc.player;
        return player != null && mc.interactionManager != null && !player.isUsingItem();
    }

    static ScreenHandler inventoryHandler(ClientPlayerEntity player) {
        // Creative's item catalogue is client-only. Vanilla edits the underlying player inventory.
        if (player.currentScreenHandler instanceof CreativeInventoryScreen.CreativeScreenHandler
                && player.getAbilities().creativeMode) return player.playerScreenHandler;
        return player.currentScreenHandler;
    }

    static int backpackIndex(ScreenHandler handler, PlayerInventory inv, int slot, int hotbar) {
        if (slot < PlayerInventory.HOTBAR_SIZE || slot >= PlayerInventory.MAIN_SIZE
                || !PlayerInventory.isValidHotbarIndex(hotbar)) return -1;
        int index = handler.getSlotIndex(inv, slot).orElse(-1);
        if (index < 0) return -1;
        var source = handler.getSlot(index);
        // A vanilla SWAP can split an oversized stack. Require a full swap in both directions.
        return source.isEnabled() && source.canTakeItems(inv.player)
                && fits(source, inv.getStack(hotbar)) && fits(source, inv.getStack(slot)) ? index : -1;
    }

    private static boolean fits(Slot slot, ItemStack stack) {
        return stack.isEmpty() || slot.canInsert(stack) && stack.getCount() <= slot.getMaxItemCount(stack);
    }

    private static void swap(MinecraftClient mc, ScreenHandler handler, int index, int hotbar) {
        var player = mc.player;
        // SWAP uses the mapped player slot and a hotbar number. It never picks up the cursor stack.
        if (handler == player.currentScreenHandler) {
            mc.interactionManager.clickSlot(handler.syncId, index, hotbar, SlotActionType.SWAP, player);
        } else {
            handler.onSlotClick(index, hotbar, SlotActionType.SWAP, player);
            handler.sendContentUpdates(); // CreativeInventoryListener syncs the changed player slots.
        }
    }

    boolean refill(MinecraftClient mc, int source, int destination, RefillMode mode) {
        if (!ready(mc)) return false;
        var player = mc.player;
        var inv = player.getInventory();
        if (overridden(inv)) return false;
        var handler = inventoryHandler(player);
        int index = backpackIndex(handler, inv, source, destination);
        if (index < 0) return false;
        var material = inv.getStack(source).copy();
        if (!usable(material, material.getItem())) return false;
        swap(mc, handler, index, destination);
        if (!ItemStack.areEqual(inv.getStack(destination), material)) return false;
        if (mode == RefillMode.SELECT_FREE || mode == RefillMode.MAIN_HAND) selectForUse(inv, destination);
        return true;
    }

    void selectForUse(PlayerInventory inv, int slot) {
        // Treat this selection like a number key. Vanilla syncs it at the start of the interaction.
        inv.setSelectedSlot(slot);
        original = selected = slot;
    }

    void watch(PlayerInventory inv) {
        if (selected < 0) original = selected = inv.getSelectedSlot();
    }

    boolean canRepeat(MinecraftClient mc, int slot) {
        var ticket = restoreTicket;
        return ticket != null && ticket.player == mc.player && ticket.manager == mc.interactionManager
                && ticket.slot == slot && ticket.hand == mc.player.getInventory().getSelectedSlot()
                && ((ClientPlayerInteractionManagerAccessor) ticket.manager).yachiyoc$lastSelectedSlot() == ticket.hand
                && HotbarSwitchController.stillSelected(mc, slot);
    }

    boolean withHand(MinecraftClient mc, int slot, boolean silentHotbar, Runnable click) {
        if (!ready(mc) || slot < 0 || slot >= PlayerInventory.MAIN_SIZE) return false;
        var player = mc.player;
        var manager = mc.interactionManager;
        var inv = player.getInventory();
        var stack = inv.getStack(slot);
        if (overridden(inv) || !usable(stack, stack.getItem())) return false;
        int hand = inv.getSelectedSlot();
        if (restoring()) {
            if (!silentHotbar || !canRepeat(mc, slot)) return false;
            // The same stack is still selected remotely. Mirror it locally only for this use.
            // Keep the original return transaction, even on a rejected interaction.
            var sync = (ClientPlayerInteractionManagerAccessor) manager;
            withHotbar(inv, slot, () -> {
                int current = inv.getSelectedSlot();
                if (current == hand || current == slot) sync.yachiyoc$setLastSelectedSlot(current);
                else sync.yachiyoc$syncSelectedSlot();
            }, click);
            return true;
        }
        if (slot == hand) {
            click.run();
            return true;
        }
        if (PlayerInventory.isValidHotbarIndex(slot)) {
            if (!silentHotbar) {
                selectForUse(inv, slot);
                click.run();
                return true;
            }
            // Like GhostHand, restore the local slot immediately and sync it on the next transaction.
            var sync = (ClientPlayerInteractionManagerAccessor) manager;
            withHotbar(inv, slot, () -> {
                if (mc.player != player || mc.interactionManager != manager) return;
                if (inv.getSelectedSlot() != hand) {
                    sync.yachiyoc$syncSelectedSlot();
                    return;
                }
                var ticket = restoreTicket = new Restore(player, manager, hand, slot);
                sync.yachiyoc$setLastSelectedSlot(hand);
                PostManager.queueNextTransaction(() -> {
                    if (restoreTicket != ticket) return;
                    restoreTicket = null;
                    if (mc.player == player && mc.interactionManager == manager && inv.getSelectedSlot() == hand) {
                        sync.yachiyoc$setLastSelectedSlot(slot);
                        sync.yachiyoc$syncSelectedSlot();
                    }
                });
            }, click);
            return true;
        }
        var handler = inventoryHandler(player);
        int index = backpackIndex(handler, inv, slot, hand);
        if (index < 0) return false;
        return withBackpack(inv, slot, () -> {
            if (mc.player == player && mc.interactionManager == manager && inventoryHandler(player) == handler) {
                swap(mc, handler, index, hand);
            }
        }, click);
    }

    boolean restoring() { return restoreTicket != null; }

    void disconnected() { restoreTicket = null; }

    static void withHotbar(PlayerInventory inv, int slot, Runnable sync, Runnable click) {
        int hand = inv.getSelectedSlot();
        try {
            inv.setSelectedSlot(slot);
            sync.run();
            click.run();
        } finally {
            if (inv.getSelectedSlot() == slot) inv.setSelectedSlot(hand);
            sync.run();
        }
    }

    static boolean withBackpack(PlayerInventory inv, int slot, Runnable swap, Runnable click) {
        int hand = inv.getSelectedSlot();
        var oldHand = inv.getSelectedStack().copy();
        var material = inv.getStack(slot).copy();
        try {
            swap.run();
            if (inv.getSelectedSlot() != hand || !ItemStack.areEqual(inv.getStack(slot), oldHand)
                    || !ItemStack.areEqual(inv.getStack(hand), material)) return false;
            click.run();
            return true;
        } finally {
            // Restore the two original slots, including the predicted remainder after placement.
            if (canRestore(inv.getStack(slot), inv.getStack(hand), oldHand, material)) swap.run();
        }
    }

    private static boolean canRestore(ItemStack source, ItemStack hand, ItemStack oldHand, ItemStack material) {
        if (!ItemStack.areEqual(source, oldHand)) return false;
        if (hand.isEmpty()) return !oldHand.isEmpty();
        // Survival returns an empty bucket. Creative keeps the original material.
        if (placeableBucket(material.getItem()) && hand.isOf(Items.BUCKET)) return hand.getCount() == 1;
        return ItemStack.areItemsAndComponentsEqual(hand, material) && hand.getCount() <= material.getCount();
    }

    boolean overridden(PlayerInventory inv) {
        return selected >= 0 && inv.getSelectedSlot() != selected;
    }

    boolean select(PlayerInventory inv, int slot) {
        if (original < 0) original = inv.getSelectedSlot();
        selected = slot;
        if (slot == inv.getSelectedSlot()) return false;
        inv.setSelectedSlot(slot);
        return true;
    }

    void release(ClientPlayerEntity player, boolean restore) {
        if (player != null && selected != original && restore && !overridden(player.getInventory())
                && !player.isUsingItem()) player.getInventory().setSelectedSlot(original);
        original = selected = -1;
    }
}
