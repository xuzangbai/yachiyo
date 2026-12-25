package dev.yachiyoc.item;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;

import java.util.function.Function;
import java.util.function.Predicate;

/** One instance per caller. For instantaneous actions only. Retry WAIT next tick with fresh inputs. */
public final class SilentItemUse {
    public enum Result { USED, WAIT, MISSING, REJECTED }

    private final SwitchSource source;
    private final ItemSwitchController inventory;

    public SilentItemUse(SwitchSource source) {
        if (!source.supports(SwitchSource.Channel.HOTBAR)) throw new IllegalArgumentException(source.moduleId);
        this.source = source;
        inventory = new ItemSwitchController(source);
    }

    public void cancel() { inventory.cancel(); }

    public Result use(MinecraftClient mc, Predicate<ItemStack> matches, boolean allowInventory,
                      Function<Hand, ActionResult> action) {
        var player = mc.player;
        if (player == null || !player.isAlive() || player.isSpectator() || mc.world == null || mc.interactionManager == null) {
            cancel();
            return Result.REJECTED;
        }
        var inv = player.getInventory();
        var handler = player.currentScreenHandler;
        if (player.isUsingItem() || mc.isPaused() || !HotbarSwitchController.available(mc)
                || handler != player.playerScreenHandler) {
            cancel();
            return Result.WAIT;
        }

        int slot = find(inv, matches, HotbarSwitchController.settings().enabled(), allowInventory);
        if (slot < 0) {
            cancel();
            return Result.MISSING;
        }
        if (player.getItemCooldownManager().isCoolingDown(inv.getStack(slot))) {
            cancel();
            return Result.WAIT;
        }
        if (slot == PlayerInventory.OFF_HAND_SLOT || PlayerInventory.isValidHotbarIndex(slot)) {
            cancel();
            boolean offhand = slot == PlayerInventory.OFF_HAND_SLOT;
            return result(HotbarSwitchController.withSlot(source, mc, offhand ? inv.getSelectedSlot() : slot,
                    () -> action.apply(offhand ? Hand.OFF_HAND : Hand.MAIN_HAND)));
        }
        return fromInventory(mc, inv, slot, action);
    }

    static int find(PlayerInventory inv, Predicate<ItemStack> matches, boolean hotbar, boolean backpack) {
        if (matches.test(inv.getSelectedStack())) return inv.getSelectedSlot();
        if (matches.test(inv.getStack(PlayerInventory.OFF_HAND_SLOT))) return PlayerInventory.OFF_HAND_SLOT;
        int first = hotbar ? 0 : PlayerInventory.HOTBAR_SIZE;
        int end = backpack ? PlayerInventory.MAIN_SIZE : PlayerInventory.HOTBAR_SIZE;
        for (int i = first; i < end; i++) if (matches.test(inv.getStack(i))) return i;
        return -1;
    }

    private Result fromInventory(MinecraftClient mc, PlayerInventory inv, int slot, Function<Hand, ActionResult> action) {
        var player = mc.player;
        var handler = player.playerScreenHandler;
        int hand = inv.getSelectedSlot();
        int sourceSlot = handler.getSlotIndex(inv, slot).orElse(-1);
        int target = handler.getSlotIndex(inv, hand).orElse(-1);
        if (sourceSlot < 0 || target < 0 || !fits(handler.getSlot(sourceSlot), inv.getStack(hand))
                || !fits(handler.getSlot(target), inv.getStack(slot))) {
            cancel();
            return Result.REJECTED;
        }
        // Only a backpack transfer needs a free cursor. Never take over a visible drag.
        var cursor = handler.getCursorStack();
        Slot empty = cursor.isEmpty() ? null : emptyBackpackSlot(inv, handler);
        if (!cursor.isEmpty() && (mc.currentScreen != null || empty == null)) {
            cancel();
            return Result.WAIT;
        }
        if (!inventory.acquire()) return Result.WAIT;

        var original = inv.getSelectedStack().copy();
        var item = inv.getStack(slot).copy();
        if (empty != null) {
            var carried = cursor.copy();
            if (!inventory.click(handler, empty.id, 0, SlotActionType.PICKUP)) return Result.WAIT;
            if (player.currentScreenHandler != handler || !handler.getCursorStack().isEmpty()
                    || !ItemStack.areEqual(empty.getStack(), carried) || inv.getSelectedSlot() != hand
                    || !ItemStack.areEqual(inv.getSelectedStack(), original)
                    || !ItemStack.areEqual(inv.getStack(slot), item)) return Result.REJECTED;
        }
        if (!inventory.swap(handler, sourceSlot, hand)) return Result.WAIT;
        try {
            if (inv.getSelectedSlot() != hand || !ItemStack.areEqual(inv.getStack(slot), original)
                    || !ItemStack.areEqual(inv.getStack(hand), item)) return Result.REJECTED;
            return result(HotbarSwitchController.withSlot(source, mc, hand, () -> action.apply(Hand.MAIN_HAND)));
        } finally {
            // Only exchange the original pair. Never put a new stack, or a cursor held by the user, away.
            if (mc.player == player && handler == player.currentScreenHandler && handler.getCursorStack().isEmpty()
                    && canReturn(inv.getStack(slot), inv.getStack(hand), original, item)) {
                inventory.swap(handler, sourceSlot, hand);
            }
        }
    }

    static Slot emptyBackpackSlot(PlayerInventory inv, PlayerScreenHandler handler) {
        var carried = handler.getCursorStack();
        if (carried.isEmpty()) return null;
        for (Slot slot : handler.slots) {
            if (slot.inventory == inv && slot.getIndex() >= PlayerInventory.HOTBAR_SIZE
                    && slot.getIndex() < PlayerInventory.MAIN_SIZE && !slot.hasStack() && fits(slot, carried))
                return slot;
        }
        return null;
    }

    private static boolean fits(Slot slot, ItemStack stack) {
        return slot.isEnabled() && (stack.isEmpty() || slot.canInsert(stack) && stack.getCount() <= slot.getMaxItemCount(stack));
    }

    static boolean canReturn(ItemStack source, ItemStack held, ItemStack original, ItemStack used) {
        if (!ItemStack.areEqual(source, original)) return false;
        if (held.isEmpty()) return !original.isEmpty();
        return ItemStack.areItemsAndComponentsEqual(held, used) && held.getCount() <= used.getCount();
    }

    private static Result result(ActionResult action) { return action.isAccepted() ? Result.USED : Result.REJECTED; }
}
