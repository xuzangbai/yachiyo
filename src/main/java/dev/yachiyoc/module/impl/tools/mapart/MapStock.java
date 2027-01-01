package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

/** Assign slots in walking order, independently of the order in which chests are opened. */
final class MapStock {
    record Move(int source, int hotbar) {}

    // Only these registered items can be discarded, regardless of stack name or components.
    private static final Set<Item> CARPETS = Set.of(
            Items.WHITE_CARPET, Items.ORANGE_CARPET, Items.MAGENTA_CARPET, Items.LIGHT_BLUE_CARPET,
            Items.YELLOW_CARPET, Items.LIME_CARPET, Items.PINK_CARPET, Items.GRAY_CARPET,
            Items.LIGHT_GRAY_CARPET, Items.CYAN_CARPET, Items.PURPLE_CARPET, Items.BLUE_CARPET,
            Items.BROWN_CARPET, Items.GREEN_CARPET, Items.RED_CARPET, Items.BLACK_CARPET);

    // The sheet is complete. There is no unfinished lane whose colours need reserving.
    static int finishDiscardSlot(Item supply, IntFunction<ItemStack> inventory, boolean drop) {
        if (!drop || (supply != Items.MAP && supply != Items.GLASS_PANE && supply != Items.EXPERIENCE_BOTTLE))
            return -1;
        var stock = new MapStock(Map.of(), inventory, true);
        return stock.free == 0 ? stock.discardSlot() : -1;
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
            } else if (CARPETS.contains(stack.getItem())) {
                boolean keep = demand.containsKey(stack.getItem()) && present.add(stack.getItem());
                if (!keep && spare < 0) spare = i;
            }
        }
        if (spare < 0) return null;
        int best = -1, most = 0;
        for (int i = PlayerInventory.HOTBAR_SIZE; i < PlayerInventory.MAIN_SIZE; i++) {
            var stack = inventory.apply(i);
            int need = demand.getOrDefault(stack.getItem(), 0);
            if (need > most && !present.contains(stack.getItem()) && CARPETS.contains(stack.getItem())) {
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

    MapStock(Map<Item, Integer> keep, IntFunction<ItemStack> inventory, boolean drop) {
        for (var item : keep.keySet()) colours.put(item, new Colour());
        var candidates = new ArrayList<Integer>();
        for (int i = 0; i < PlayerInventory.MAIN_SIZE; i++) {
            var stack = inventory.apply(i);
            if (stack.isEmpty()) {
                free++;
                continue;
            }
            var item = stack.getItem();
            var colour = colours.get(item);
            if (colour != null) {
                colour.have += stack.getCount();
                colour.capacity += stack.getMaxCount();
            }
            if (drop && CARPETS.contains(item)) candidates.add(i);
        }

        // Plan whole stacks together. Two stacks may each be safe to drop, but not both.
        candidates.sort(Comparator.comparingInt(i -> inventory.apply(i).getCount()));
        for (int i : candidates) {
            var stack = inventory.apply(i);
            var colour = colours.get(stack.getItem());
            if (colour != null) {
                if (colour.have - stack.getCount() < keep.get(stack.getItem())) continue;
                colour.have -= stack.getCount();
                colour.capacity -= stack.getMaxCount();
            }
            spare++;
            if (discard < 0) discard = i;
        }
    }

    int discardSlot() { return discard; }
    boolean has(Item item) { return has(item, 1); }
    boolean has(Item item, int amount) { return colours.get(item).have >= amount; }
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
