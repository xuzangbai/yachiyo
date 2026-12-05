package dev.yachiyoc.module.impl.tools;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

import java.util.List;

final class FillTransfer {
    record Move(int from, int to, int count) {}

    static boolean equal(List<ItemStack> a, List<ItemStack> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++)
            if (!ItemStack.areEqual(a.get(i), b.get(i))) return false;
        return true;
    }

    // Reserve supplies across all slots before moving anything. Re-plan after each transaction.
    static Move next(MinecraftClient mc, ScreenHandler h, List<ItemStack> goal) {
        int[] available = new int[h.slots.size()];
        for (int j = goal.size(); j < available.length; j++) {
            var slot = h.getSlot(j);
            if (slot.inventory == mc.player.getInventory() && slot.canTakeItems(mc.player))
                available[j] = slot.getStack().getCount();
        }
        return plan(h.slots, goal, available);
    }

    static Move plan(List<Slot> slots, List<ItemStack> goal, int[] available) {
        Move first = null;
        for (int i = 0; i < goal.size(); i++) {
            var slot = slots.get(i);
            ItemStack want = goal.get(i), have = slot.getStack();
            if (ItemStack.areEqual(want, have)) continue;
            int need = want.getCount() - have.getCount();
            if (need <= 0 || (!have.isEmpty() && !ItemStack.areItemsAndComponentsEqual(want, have))
                    || !slot.isEnabled() || !slot.canInsert(want) || want.getCount() > slot.getMaxItemCount(want))
                throw new IllegalArgumentException(AutoFill.tr("conflict", i + 1).getString());
            for (int j = goal.size(); j < available.length && need > 0; j++) {
                if (available[j] == 0 || !ItemStack.areItemsAndComponentsEqual(want, slots.get(j).getStack())) continue;
                int take = Math.min(available[j], need);
                if (first == null) first = new Move(j, i, take);
                available[j] -= take;
                need -= take;
            }
            if (need > 0) throw new IllegalArgumentException(AutoFill.tr("missing", want.getName(), need).getString());
        }
        return first;
    }

    // Leave the cursor empty between ticks. Use half stacks where possible.
    static boolean move(MinecraftClient mc, ScreenHandler h, Move move) {
        int from = move.from(), to = move.to(), need = move.count();
        ItemStack original = h.getSlot(from).getStack().copy();
        int before = h.getSlot(to).getStack().getCount();
        int half = (original.getCount() + 1) / 2;
        boolean split = need < original.getCount() && half <= need;
        int held = split ? half : original.getCount();
        int amount = held <= need ? held : Math.min(need, 4);
        click(mc, h, from, split ? 1 : 0);
        if (!ItemStack.areEqual(h.getCursorStack(), original.copyWithCount(held))) return false;
        if (held == amount) click(mc, h, to, 0);
        else {
            for (int n = 0; n < amount; n++) {
                click(mc, h, to, 1);
                if (h.getCursorStack().getCount() != held - n - 1) break;
            }
        }
        if (!h.getCursorStack().isEmpty() && ItemStack.areItemsAndComponentsEqual(h.getCursorStack(), original))
            click(mc, h, from, 0);
        return h.getCursorStack().isEmpty()
                && ItemStack.areEqual(h.getSlot(to).getStack(), original.copyWithCount(before + amount))
                && h.getSlot(from).getStack().getCount() == original.getCount() - amount;
    }

    private static void click(MinecraftClient mc, ScreenHandler h, int slot, int button) {
        mc.interactionManager.clickSlot(h.syncId, slot, button, SlotActionType.PICKUP, mc.player);
    }
}
