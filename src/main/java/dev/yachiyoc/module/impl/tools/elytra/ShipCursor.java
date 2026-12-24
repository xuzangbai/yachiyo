package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;

import java.util.function.IntConsumer;

/** Recover a stuck stack with ordinary inventory clicks. Never clear or throw a cursor stack. */
final class ShipCursor {
    private ScreenHandler observed;
    private ItemStack seen = ItemStack.EMPTY;
    private int stable, retry;
    boolean full;

    // No click took place. Revalidate the stack next tick without the retry cooldown.
    void deferred() { retry = 0; }

    boolean recover(PlayerInventory inv, PlayerScreenHandler inventory, ScreenHandler h, ShipWindow window,
                    boolean visible, boolean dragging, IntConsumer click) {
        full = false;
        if (retry > 0) retry--;
        var stack = h.getCursorStack();
        if (stack.isEmpty() || dragging || h != inventory && (window == null || !window.synced(h))) {
            observed = null;
            seen = ItemStack.EMPTY;
            return stack.isEmpty() && inventory.getCursorStack().isEmpty();
        }
        if (observed != h || !ItemStack.areEqual(stack,seen)) {
            observed = h;
            seen = stack.copy();
            stable = 0;
        }
        // Give an active screen time for a second click and let transient packet corrections settle.
        if (++stable < (visible ? 20 : 2) || retry > 0) return false;
        int slot = destination(inv,h,h == inventory ? null : window.pickup);
        if (slot < 0) full = true;
        else {
            retry = 5;
            click.accept(slot);
        }
        // A click predicts an empty cursor locally. Recheck the actual handler next tick.
        return false;
    }

    boolean blocked(ScreenHandler h) {
        return full && h == observed && ItemStack.areEqual(h.getCursorStack(),seen);
    }

    static int destination(PlayerInventory inv, ScreenHandler h, ShipTransfer pickup) {
        var stack = h.getCursorStack();
        if (stack.isEmpty()) return -1;
        if (pickup != null && canReturn(h.getSlot(pickup.slot()),stack,pickup.source())) return pickup.slot();
        int empty = -1, partial = -1, capacity = 0;
        for (var slot : h.slots) {
            // Exclude equipment, offhand, recipe slots and the contents of an open box.
            if (slot.inventory != inv || slot.getIndex() < 0 || slot.getIndex() >= PlayerInventory.MAIN_SIZE
                    || !slot.isEnabled() || !slot.canInsert(stack)) continue;
            var there = slot.getStack();
            int room = slot.getMaxItemCount(stack)-there.getCount();
            if (there.isEmpty()) {
                if (empty < 0 && room >= stack.getCount()) empty = slot.id;
            } else if (room > capacity && ItemStack.areItemsAndComponentsEqual(there,stack)) {
                if (room >= stack.getCount()) return slot.id;
                partial = slot.id;
                capacity = room;
            }
        }
        return empty >= 0 ? empty : partial;
    }

    static boolean canReturn(Slot slot, ItemStack stack, ItemStack original) {
        var left = slot.getStack();
        return !stack.isEmpty() && ItemStack.areItemsAndComponentsEqual(stack,original)
                && (left.isEmpty() || ItemStack.areItemsAndComponentsEqual(left,stack))
                && stack.getCount()+left.getCount() <= Math.min(original.getCount(),slot.getMaxItemCount(stack))
                && slot.isEnabled() && slot.canInsert(stack);
    }
}
