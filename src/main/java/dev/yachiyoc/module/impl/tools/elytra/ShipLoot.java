package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/** One packing run covers a single item type. A partially filled box can split that run. */
final class ShipLoot {
    private final ShipStock stock;
    private final List<ItemStack> receipts = new ArrayList<>();
    private ItemStack packing = ItemStack.EMPTY;
    private int remaining;

    ShipLoot(ShipStock stock) {
        this.stock = stock;
    }

    // Never sweep up the player's own tools, named valuables, or travel supplies just
    // because a similar item is on the chest list. Require a matching chest receipt.
    private static boolean protectedStack(ItemStack s) {
        return s.getMaxCount() == 1 || s.contains(DataComponentTypes.CUSTOM_NAME)
                || ShipStock.food(s) || s.isOf(Items.FIREWORK_ROCKET) || s.isOf(Items.EXPERIENCE_BOTTLE)
                || s.isOf(Items.ENDER_CHEST) || ShipActions.supportBlock(s) != null;
    }

    void received(ItemStack s,int count) {
        if (!protectedStack(s)) return;
        ItemStack previous = receipt(s);
        if (previous.isEmpty()) receipts.add(s.copyWithCount(count));
        else previous.increment(count);
    }

    private ItemStack receipt(ItemStack s) {
        for (var r : receipts) if (ItemStack.areItemsAndComponentsEqual(r,s)) return r;
        return ItemStack.EMPTY;
    }

    private boolean eligible(ItemStack s) {
        if (s.isEmpty()) return false;
        if (s.isOf(Items.DRAGON_HEAD) && stock.heads.get() && !s.contains(DataComponentTypes.CUSTOM_NAME)) return true;
        return stock.take(s) && (!protectedStack(s) || receipt(s).getCount() >= s.getCount());
    }

    /** Prefer a complete stack over a small remainder in an earlier slot. */
    int next(IntFunction<ItemStack> inventory, Predicate<ItemStack> fits) {
        if (remaining > 0) {
            for (int i=0; i<36; i++) {
                var s = inventory.apply(i);
                if (ItemStack.areItemsAndComponentsEqual(s,packing) && eligible(s))
                    return fits.test(s) ? i : -1;
            }
            remaining = 0;
        }
        for (int i=0; i<36; i++) {
            var s = inventory.apply(i);
            if (!eligible(s) || !fits.test(s)) continue;
            if (s.getCount() >= stock.batch(s)) return i;
            int total = s.getCount();
            boolean larger = false;
            for (int j=0; j<36; j++) {
                if (j == i) continue;
                var other = inventory.apply(j);
                if (!ItemStack.areItemsAndComponentsEqual(s,other)) continue;
                if (other.getCount() > s.getCount()) { larger = true; break; }
                total += other.getCount();
            }
            if (!larger && total >= stock.batch(s)
                    && (!protectedStack(s) || receipt(s).getCount() >= stock.batch(s))) return i;
        }
        return -1;
    }

    void packed(ItemStack source,int moved) {
        if (remaining <= 0 || !ItemStack.areItemsAndComponentsEqual(packing,source)) {
            packing = source.copy();
            remaining = Math.max(stock.batch(source),source.getCount());
        }
        remaining -= moved;
        var r = receipt(source);
        if (!r.isEmpty()) {
            r.decrement(moved);
            receipts.removeIf(ItemStack::isEmpty);
        }
    }
}
