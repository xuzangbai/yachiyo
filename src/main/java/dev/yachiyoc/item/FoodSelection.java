package dev.yachiyoc.item;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;

import java.util.List;

/** Shared by the food editor and automated item use. Indices are player inventory indices. */
public final class FoodSelection {
    private FoodSelection() {}

    public static boolean isFood(ItemStack stack) {
        return !stack.isEmpty() && stack.contains(DataComponentTypes.FOOD)
                && stack.contains(DataComponentTypes.CONSUMABLE);
    }

    /** List order wins. For equal foods prefer the hands, then hotbar, then backpack. */
    public static int find(PlayerEntity player, List<String> allowed, boolean inventory) {
        if (allowed.isEmpty()) return -1;
        var inv = player.getInventory();
        int best = -1, rank = Integer.MAX_VALUE;
        int limit = inventory ? PlayerInventory.MAIN_SIZE : PlayerInventory.getHotbarSize();
        for (int i = -2; i < limit; i++) {
            if (i == inv.getSelectedSlot()) continue;
            int slot = i == -2 ? inv.getSelectedSlot() : i == -1 ? PlayerInventory.OFF_HAND_SLOT : i;
            var stack = inv.getStack(slot);
            if (!isFood(stack)) continue;
            int index = allowed.indexOf(Registries.ITEM.getId(stack.getItem()).toString());
            if (index < 0 || index >= rank || player.getItemCooldownManager().isCoolingDown(stack)
                    || !stack.get(DataComponentTypes.CONSUMABLE).canConsume(player, stack)) continue;
            best = slot;
            rank = index;
            if (rank == 0) break;
        }
        return best;
    }
}
