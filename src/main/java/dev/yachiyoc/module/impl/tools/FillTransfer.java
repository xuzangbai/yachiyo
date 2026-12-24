package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.item.ItemSwitchController;

import net.minecraft.client.MinecraftClient;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

import java.util.List;

final class FillTransfer {
    enum Handling { SKIP, TAKE, DROP }

    record Move(int from, int to, int count) {
        boolean drop() { return to == -1; }
    }

    static boolean equal(List<ItemStack> a, List<ItemStack> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++)
            if (!ItemStack.areEqual(a.get(i), b.get(i))) return false;
        return true;
    }

    // Reserve supplies across all slots before moving anything. Re-plan after each transaction.
    static Move next(MinecraftClient mc, ScreenHandler h, List<ItemStack> goal, Handling handling) {
        int[] available = new int[h.slots.size()];
        for (int j = goal.size(); j < available.length; j++) {
            var slot = h.getSlot(j);
            available[j] = slot.inventory == mc.player.getInventory() && slot.isEnabled()
                    && slot.canTakeItems(mc.player) ? slot.getStack().getCount() : -1;
        }
        return plan(h.slots, goal, available, handling, i -> h.getSlot(i).canTakeItems(mc.player));
    }

    static Move plan(List<Slot> slots, List<ItemStack> goal, int[] available) {
        return plan(slots, goal, available, Handling.SKIP, i -> false);
    }

    static Move plan(List<Slot> slots, List<ItemStack> goal, int[] available, Handling handling,
                     java.util.function.IntPredicate canTake) {
        var stacks = slots.stream().map(Slot::getStack).toArray(ItemStack[]::new);
        Move first = null;
        // Simulate returning misplaced items first. Recovered items count toward the refill.
        // Never touch live stacks until the entire layout and all return slots fit.
        if (handling != Handling.SKIP) {
            for (int i = 0; i < goal.size(); i++) {
                ItemStack have = stacks[i], want = goal.get(i);
                if (have.isEmpty()) continue;
                int keep = ItemStack.areItemsAndComponentsEqual(have, want) ? want.getCount() : 0;
                int excess = have.getCount() - keep;
                if (excess <= 0) continue;
                var source = slots.get(i);
                if (!source.isEnabled() || !canTake.test(i) || !source.canInsert(have))
                    throw new IllegalArgumentException(AutoFill.tr("conflict", i + 1).getString());
                if (handling == Handling.DROP && !configured(goal, have)) {
                    if (first == null) first = new Move(i, -1, have.getCount());
                    stacks[i] = ItemStack.EMPTY;
                    continue;
                }
                // Merge compatible stacks before using an empty player slot.
                for (int pass = 0; pass < 2 && excess > 0; pass++) {
                    for (int j = goal.size(); j < available.length && excess > 0; j++) {
                        ItemStack bag = stacks[j];
                        var dest = slots.get(j);
                        if (available[j] < 0 || bag.isEmpty() != (pass == 1) || !dest.canInsert(have)
                                || (!bag.isEmpty() && !ItemStack.areItemsAndComponentsEqual(have, bag))) continue;
                        int count = Math.min(excess, dest.getMaxItemCount(have) - bag.getCount());
                        if (count <= 0) continue;
                        if (first == null) first = new Move(i, j, count);
                        available[j] += count;
                        stacks[j] = have.copyWithCount(available[j]);
                        excess -= count;
                    }
                }
                if (excess > 0) throw new IllegalArgumentException(AutoFill.tr("noRoom", i + 1).getString());
                stacks[i] = keep == 0 ? ItemStack.EMPTY : have.copyWithCount(keep);
            }
        }
        for (int i = 0; i < goal.size(); i++) {
            var slot = slots.get(i);
            ItemStack want = goal.get(i), have = stacks[i];
            if (ItemStack.areEqual(want, have)) continue;
            int need = want.getCount() - have.getCount();
            if (need <= 0 || (!have.isEmpty() && !ItemStack.areItemsAndComponentsEqual(want, have))
                    || !slot.isEnabled() || !slot.canInsert(want) || want.getCount() > slot.getMaxItemCount(want))
                throw new IllegalArgumentException(AutoFill.tr("conflict", i + 1).getString());
            for (int j = goal.size(); j < available.length && need > 0; j++) {
                if (available[j] <= 0 || !ItemStack.areItemsAndComponentsEqual(want, stacks[j])) continue;
                int take = Math.min(available[j], need);
                if (first == null) first = new Move(j, i, take);
                available[j] -= take;
                need -= take;
            }
            if (need > 0) throw new IllegalArgumentException(AutoFill.tr("missing", want.getName(), need).getString());
        }
        return first;
    }

    private static boolean configured(List<ItemStack> goal, ItemStack item) {
        // Protect configured item types even when misplaced, renamed or in excess.
        return goal.stream().anyMatch(want -> !want.isEmpty() && want.isOf(item.getItem()));
    }

    static boolean drop(MinecraftClient mc, ScreenHandler h, Move move, List<ItemStack> goal) {
        int from = move.from();
        if (!move.drop() || from < 0 || from >= goal.size() || !h.getCursorStack().isEmpty()) return false;
        var slot = h.getSlot(from);
        var item = slot.getStack();
        if (slot.inventory == mc.player.getInventory() || !slot.canTakeItems(mc.player)
                || item.isEmpty() || item.getCount() != move.count() || configured(goal, item)) return false;
        // Ctrl+Q on the container slot. Never pick up the stack or click outside the window.
        if (!ItemSwitchController.FILL.click(h, from, 1, SlotActionType.THROW)) return false;
        return !slot.hasStack() && h.getCursorStack().isEmpty();
    }

    static boolean wholeReturn(ScreenHandler h, Move move, List<ItemStack> goal) {
        return move.from() < goal.size() && !ItemStack.areItemsAndComponentsEqual(
                h.getSlot(move.from()).getStack(), goal.get(move.from()));
    }

    private static int carried(MinecraftClient mc, ScreenHandler h, ItemStack item) {
        int count = 0;
        for (var slot : h.slots) {
            if (slot.inventory == mc.player.getInventory() && ItemStack.areItemsAndComponentsEqual(slot.getStack(), item))
                count += slot.getStack().getCount();
        }
        return count;
    }

    // Only deposit a known pickup in an empty player slot. Never swap, throw or clear the cursor locally.
    static boolean stowCursor(MinecraftClient mc, ScreenHandler h, ItemStack pickedUp) {
        var slot = recoverySlot(h.slots, mc.player.getInventory(), h.getCursorStack(), pickedUp);
        if (slot == null) return false;
        return ItemSwitchController.FILL.click(h, slot.id, 0, SlotActionType.PICKUP);
    }

    static Slot recoverySlot(List<Slot> slots, Inventory player, ItemStack cursor, ItemStack pickedUp) {
        if (cursor.isEmpty() || pickedUp.isEmpty() || cursor.getCount() > pickedUp.getCount()
                || !ItemStack.areItemsAndComponentsEqual(cursor, pickedUp)) return null;
        for (var slot : slots) {
            if (slot.inventory == player && slot.isEnabled() && !slot.hasStack()
                    && slot.canInsert(cursor) && slot.getMaxItemCount(cursor) >= cursor.getCount()) return slot;
        }
        return null;
    }

    static boolean move(MinecraftClient mc, ScreenHandler h, Move move, boolean quick) {
        int from = move.from(), to = move.to(), need = move.count();
        ItemStack original = h.getSlot(from).getStack().copy();
        if (quick) {
            // Vanilla picks the destination(s) for a complete return without ever holding an item.
            int before = carried(mc, h, original);
            if (!ItemSwitchController.FILL.click(h, from, 0, SlotActionType.QUICK_MOVE)) return false;
            return h.getCursorStack().isEmpty() && !h.getSlot(from).hasStack()
                    && carried(mc, h, original) == before + original.getCount();
        }
        int before = h.getSlot(to).getStack().getCount();
        int half = (original.getCount() + 1) / 2;
        boolean split = need < original.getCount() && half <= need;
        int held = split ? half : original.getCount();
        int amount = held <= need ? held : Math.min(need, 4);
        click(h, from, split ? 1 : 0);
        if (!ItemStack.areEqual(h.getCursorStack(), original.copyWithCount(held))) return false;
        if (held == amount) click(h, to, 0);
        else {
            for (int n = 0; n < amount; n++) {
                click(h, to, 1);
                if (h.getCursorStack().getCount() != held - n - 1) break;
            }
        }
        if (!h.getCursorStack().isEmpty() && ItemStack.areItemsAndComponentsEqual(h.getCursorStack(), original))
            click(h, from, 0);
        return h.getCursorStack().isEmpty()
                && ItemStack.areEqual(h.getSlot(to).getStack(), original.copyWithCount(before + amount))
                && h.getSlot(from).getStack().getCount() == original.getCount() - amount;
    }

    private static void click(ScreenHandler h, int slot, int button) {
        ItemSwitchController.FILL.click(h, slot, button, SlotActionType.PICKUP);
    }
}
