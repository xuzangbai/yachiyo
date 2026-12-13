package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;

/** A bounded withdrawal from one supply slot. ShipService reopens and checks both sides before continuing. */
final class ShipWithdrawal {
    private static final int MAX_SINGLES = 6;

    @FunctionalInterface
    interface Click {
        void send(int slot, int button, SlotActionType type);
    }

    private record Room(int capacity, int target, int space, int empty) {}

    static int capacity(ScreenHandler h, ItemStack incoming, boolean ender) {
        return room(h,incoming,ender).capacity;
    }

    private static Room room(ScreenHandler h, ItemStack incoming, boolean ender) {
        int reserve = 1, empty = 0, firstEmpty = -1, merge = 0, target = -1, space = 0;
        for (int i=h.slots.size()-1; i>=27; i--) {
            var slot = h.getSlot(i);
            if (!slot.isEnabled() || !slot.canInsert(incoming)) continue;
            var s = slot.getStack();
            if (s.isEmpty()) {
                empty++;
                if (firstEmpty < 0) firstEmpty = i;
            } else if (ender && s.isOf(Items.ENDER_CHEST) && s.getComponentChanges().isEmpty()
                    && s.getCount() < s.getMaxCount()) {
                reserve = 0;
            } else if (ItemStack.areItemsAndComponentsEqual(s,incoming)) {
                int gap = slot.getMaxItemCount(incoming)-s.getCount();
                if (gap <= 0) continue;
                merge += gap;
                if (gap > space) { target = i; space = gap; }
            }
        }
        if (empty < reserve) return new Room(0,-1,0,empty);
        int available = empty-reserve;
        if (target < 0 && available > 0) {
            target = firstEmpty;
            space = h.getSlot(target).getMaxItemCount(incoming);
        }
        return new Room(merge+available*incoming.getMaxCount(),target,space,empty);
    }

    static int move(MinecraftClient mc, ScreenHandler h, int source, int limit, boolean ender) {
        if (mc.player == null || mc.player.currentScreenHandler != h || mc.interactionManager == null
                || source < 0 || source >= 27 || !h.getSlot(source).canTakeItems(mc.player)) return 0;
        return move(h,source,limit,ender,(slot,button,type) -> {
            if (mc.player != null && mc.player.currentScreenHandler == h && mc.interactionManager != null)
                mc.interactionManager.clickSlot(h.syncId,slot,button,type,mc.player);
        });
    }

    static int move(ScreenHandler h, int source, int limit, boolean ender, Click click) {
        if (limit <= 0 || source < 0 || source >= 27 || !h.getCursorStack().isEmpty()) return 0;
        var slot = h.getSlot(source);
        if (!slot.isEnabled() || !slot.hasStack()) return 0;
        var transfer = ShipTransfer.start(h,source);
        var stack = transfer.source();
        var room = room(h,stack,ender);
        if (room.capacity <= 0) return 0;
        int count = stack.getCount();
        // A quick move may spill into the reserved slot unless the full source fits.
        if (count <= limit && count <= room.capacity || room.empty == 0 && room.capacity <= limit) {
            click.send(source,0,SlotActionType.QUICK_MOVE);
        } else {
            int wanted = Math.min(limit,room.space);
            int half = (count+1)/2;
            // Prefer a half stack to many single clicks. The next snapshot supplies the remainder.
            boolean split = wanted <= half || wanted < room.space && count-wanted > 2
                    || room.empty == 0 && count > room.capacity;
            int held = split ? half : count;
            if (!slot.canInsert(stack) || room.empty == 0 && held > room.capacity) return 0;
            try {
                click.send(source,split ? 1 : 0,SlotActionType.PICKUP);
                if (!ItemStack.areEqual(h.getCursorStack(),stack.copyWithCount(held))) return 0;
                // A left click can fill a partial stack exactly. Otherwise, count out
                // whichever side is smaller, leaving at most six single-item clicks.
                boolean fill = held <= wanted || wanted == room.space;
                boolean giveBack = !fill && held-wanted < wanted && held-wanted <= MAX_SINGLES;
                int singles = fill ? 0 : giveBack ? held-wanted : Math.min(wanted,MAX_SINGLES);
                for (int i=0; i<singles; i++) {
                    click.send(giveBack ? source : room.target,1,SlotActionType.PICKUP);
                    if (h.getCursorStack().getCount() != held-i-1) return 0;
                }
                if (fill || giveBack) click.send(room.target,0,SlotActionType.PICKUP);
            } finally {
                // On an interrupted click only return our own pickup to its original slot.
                var cursor = h.getCursorStack();
                var left = slot.getStack();
                if (!cursor.isEmpty() && ItemStack.areItemsAndComponentsEqual(cursor,stack)
                        && (left.isEmpty() || ItemStack.areItemsAndComponentsEqual(left,stack))
                        && cursor.getCount()+left.getCount() <= count && slot.canInsert(cursor))
                    click.send(source,0,SlotActionType.PICKUP);
            }
        }
        return h.getCursorStack().isEmpty() ? transfer.confirmed(h) : 0;
    }
}
