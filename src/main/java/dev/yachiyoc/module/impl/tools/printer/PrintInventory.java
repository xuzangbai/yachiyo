package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.mixin.ClientPlayerInteractionManagerAccessor;
import dev.yachiyoc.net.PostManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.WeakHashMap;

final class PrintInventory {
    enum Source { HAND, HOTBAR, INVENTORY }
    enum SwitchMode { SILENT, NORMAL, HAND }
    private static final int USAGE_WINDOW = 27;
    private static final Map<PlayerInventory, ArrayDeque<Item>> recentUses = new WeakHashMap<>();
    private int original = -1, selected = -1;
    private Object restoreTicket;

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

    static void recordUse(PlayerInventory inv, Item item) {
        var recent = recentUses.computeIfAbsent(inv, ignored -> new ArrayDeque<>(USAGE_WINDOW));
        if (recent.size() == USAGE_WINDOW) recent.removeFirst();
        recent.addLast(item);
    }

    static int findHotbarCacheSlot(PlayerInventory inv) {
        for (int i = 0; i < PlayerInventory.HOTBAR_SIZE; i++) {
            if (inv.getStack(i).isEmpty()) return i;
        }
        var recent = recentUses.get(inv);
        var seen = new HashSet<Item>();
        int best = -1, least = Integer.MAX_VALUE;
        for (int i = 0; i < PlayerInventory.HOTBAR_SIZE; i++) {
            var stack = inv.getStack(i);
            if (stack.contains(DataComponentTypes.MAX_DAMAGE) || stack.isOf(Items.TOTEM_OF_UNDYING)) continue;
            if (!seen.add(stack.getItem())) return i;
            int uses = recent == null ? 0 : Collections.frequency(recent, stack.getItem());
            if (uses < least) {
                least = uses;
                best = i;
            }
        }
        return best;
    }

    private static boolean ready(MinecraftClient mc) {
        var player = mc.player;
        return player != null && mc.interactionManager != null && !player.isUsingItem()
                && player.currentScreenHandler == player.playerScreenHandler
                && player.playerScreenHandler.getCursorStack().isEmpty();
    }

    static int backpackIndex(PlayerScreenHandler handler, PlayerInventory inv, int slot, int hotbar) {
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

    static boolean refill(MinecraftClient mc, int source, int destination) {
        if (!ready(mc)) return false;
        var player = mc.player;
        var inv = player.getInventory();
        if (destination == -1) destination = findHotbarCacheSlot(inv);
        int index = backpackIndex(player.playerScreenHandler, inv, source, destination);
        if (index < 0) return false;
        var material = inv.getStack(source).copy();
        if (!usable(material, material.getItem())) return false;
        mc.interactionManager.clickSlot(player.playerScreenHandler.syncId, index, destination, SlotActionType.SWAP, player);
        return ItemStack.areEqual(inv.getStack(destination), material);
    }

    void watch(PlayerInventory inv) {
        if (selected < 0) original = selected = inv.getSelectedSlot();
    }

    boolean withSilentHand(MinecraftClient mc, int slot, Runnable click) {
        if (!ready(mc) || slot < 0 || slot >= PlayerInventory.MAIN_SIZE) return false;
        var player = mc.player;
        var manager = mc.interactionManager;
        var inv = player.getInventory();
        var stack = inv.getStack(slot);
        if (overridden(inv) || !usable(stack, stack.getItem())) return false;
        int hand = inv.getSelectedSlot();
        if (slot == hand) {
            click.run();
            return true;
        }
        if (PlayerInventory.isValidHotbarIndex(slot)) {
            // Like GhostHand, restore the local slot immediately and sync it on the next transaction.
            var sync = (ClientPlayerInteractionManagerAccessor) manager;
            withHotbar(inv, slot, () -> {
                if (mc.player != player || mc.interactionManager != manager) return;
                if (inv.getSelectedSlot() != hand) {
                    sync.yachiyoc$syncSelectedSlot();
                    return;
                }
                Object ticket = restoreTicket = new Object();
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
        var handler = player.playerScreenHandler;
        int index = backpackIndex(handler, inv, slot, hand);
        if (index < 0) return false;
        return withBackpack(inv, slot, () -> {
            if (mc.player == player && mc.interactionManager == manager && player.currentScreenHandler == handler
                    && handler.getCursorStack().isEmpty()) {
                manager.clickSlot(handler.syncId, index, hand, SlotActionType.SWAP, player);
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
