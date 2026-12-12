package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;

/** Compare both sides of a quick move against a new, server-supplied 27-slot container snapshot. */
record ShipTransfer(int slot, ItemStack source, int before) {
    static ShipTransfer start(ScreenHandler h,int slot) {
        ItemStack s = h.getSlot(slot).getStack().copy();
        return new ShipTransfer(slot,s,destination(h,slot,s));
    }

    int confirmed(ScreenHandler h) {
        var now = h.getSlot(slot).getStack();
        int left = ItemStack.areItemsAndComponentsEqual(now,source) ? now.getCount() : 0;
        int moved = source.getCount() - left;
        return moved > 0 && destination(h,slot,source) - before >= moved ? moved : 0;
    }

    private static int destination(ScreenHandler h,int slot,ItemStack source) {
        int total = 0;
        for (int i = slot < 27 ? 27 : 0, end = slot < 27 ? h.slots.size() : 27; i < end; i++) {
            var stack = h.getSlot(i).getStack();
            if (ItemStack.areItemsAndComponentsEqual(stack,source)) total += stack.getCount();
        }
        return total;
    }
}
