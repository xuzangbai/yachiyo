package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.block.DyedCarpetBlock;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.IntFunction;

/** Assign slots in walking order, independently of the order in which chests are opened. */
final class MapStock {
    record Move(int source, int hotbar) {}

    private static boolean plain(ItemStack stack) {
        return stack.getItem() instanceof BlockItem item && item.getBlock() instanceof DyedCarpetBlock
                && stack.getComponentChanges().isEmpty();
    }

    // A chest quick-move can fill all nine slots with a single colour. Keep one
    // stack per colour and put the most used missing colour in a spare slot.
    static Move prepare(Map<Item, Integer> demand, IntFunction<ItemStack> inventory) {
        var present = new HashSet<Item>();
        int spare = -1;
        for (int i = 0; i < PlayerInventory.HOTBAR_SIZE; i++) {
            var stack = inventory.apply(i);
            if (stack.isEmpty()) {
                spare = i;
            } else if (plain(stack)) {
                boolean keep = demand.containsKey(stack.getItem()) && present.add(stack.getItem());
                if (!keep && spare < 0) spare = i;
            }
        }
        if (spare < 0) return null;
        int best = -1, most = 0;
        for (int i = PlayerInventory.HOTBAR_SIZE; i < PlayerInventory.MAIN_SIZE; i++) {
            var stack = inventory.apply(i);
            int need = demand.getOrDefault(stack.getItem(), 0);
            if (need > most && !present.contains(stack.getItem()) && plain(stack)) {
                best = i;
                most = need;
            }
        }
        return best < 0 ? null : new Move(best, spare);
    }

    private static final class Colour {
        int have, capacity, used;
    }

    private final Map<Item, Colour> colours = new IdentityHashMap<>();
    private int free, spare;
    private int discard = -1;

    MapStock(Map<Item, Integer> demand, IntFunction<ItemStack> inventory, boolean drop) {
        for (var item : demand.keySet()) colours.put(item, new Colour());
        for (int i = 0; i < PlayerInventory.MAIN_SIZE; i++) {
            var stack = inventory.apply(i);
            if (stack.isEmpty()) {
                free++;
                continue;
            }
            var colour = colours.get(stack.getItem());
            if (colour != null) {
                colour.have += stack.getCount();
                colour.capacity += stack.getComponentChanges().isEmpty() ? stack.getMaxCount() : stack.getCount();
            } else if (drop && plain(stack)) {
                spare++;
                if (discard < 0 || inventory.apply(discard).getCount() > stack.getCount()) discard = i;
            }
        }
    }

    int discardSlot() { return discard; }
    boolean has(Item item) { return colours.get(item).have > 0; }
    boolean space() { return free + spare > 0; }

    void reserve(Item item) {
        var colour = colours.get(item);
        if (++colour.used <= colour.capacity || !space()) return;
        if (free > 0) free--;
        else spare--;
        colour.capacity += item.getMaxCount();
    }

    int target(Item item, int extra) {
        var colour = colours.get(item);
        if (colour.have >= colour.used) return 0;
        // Only genuinely empty, unreserved slots can be used for optional extras.
        int target = Math.min(colour.used + extra, colour.capacity + free * item.getMaxCount());
        return target > colour.have ? target : 0;
    }

    boolean limited() {
        for (var c : colours.values()) if (c.capacity < c.used) return true;
        return false;
    }
}
