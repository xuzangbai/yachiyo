package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.List;

/** The only two single chests in the vanilla ship template, relative to the elytra marker. */
final class ShipChests {
    private final ShipActions a;
    private final MinecraftClient mc;
    private final ShipStock stock;
    private final ShipLoot loot;
    private final List<BlockPos> targets;
    private final BlockPos cabin;
    private final List<ShipTransfer> transfers = new ArrayList<>();
    private int index, ticks, synced = -1, nextSlot;
    private boolean requested, verifying;
    boolean skipped;

    ShipChests(ShipActions a, ShipStock stock, ShipLoot loot, BlockPos bay, Direction aft) {
        this.a = a;
        this.mc = a.mc;
        this.stock = stock;
        this.loot = loot;
        targets = positions(bay,aft);
        cabin = bay.down().offset(aft);
    }

    static List<BlockPos> positions(BlockPos bay,Direction aft) {
        return List.of(bay.down().offset(aft.rotateYClockwise()),bay.down().offset(aft.rotateYCounterclockwise()));
    }

    private static boolean singleChest(ScreenHandler h) {
        return h instanceof GenericContainerScreenHandler chest && chest.getRows() == 3;
    }

    void received(int id) {
        var h = mc.player.currentScreenHandler;
        if (requested && h.syncId == id && singleChest(h)) synced = id;
    }

    void close() {
        var h = mc.player.currentScreenHandler;
        if (requested && singleChest(h) && (synced < 0 || h.syncId == synced)) mc.player.closeHandledScreen();
        requested = false;
        synced = -1;
    }

    private boolean advance(boolean missed) {
        skipped |= missed;
        close();
        transfers.clear();
        a.stopWalking();
        ticks = nextSlot = 0;
        verifying = false;
        return ++index == targets.size();
    }

    boolean tick() {
        BlockPos pos = targets.get(index);
        if (++ticks > 180) return advance(true);
        if (!mc.world.getChunkManager().isChunkLoaded(pos.getX() >> 4,pos.getZ() >> 4)) return false;
        var state = mc.world.getBlockState(pos);
        if (!state.isOf(Blocks.CHEST) || state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) return advance(true);
        var h = mc.player.currentScreenHandler;
        if (h == mc.player.playerScreenHandler) {
            var hit = a.hullHit(pos);
            if (hit == null) { a.walkInCabin(cabin); return false; }
            a.stopWalking();
            if (mc.currentScreen == null && (!requested || ticks % 30 == 0) && a.click(hit)) requested = true;
            return false;
        }
        if (h.syncId != synced || !singleChest(h) || !h.getCursorStack().isEmpty()) return false;

        // Reopen once after the batch, even if all predicted clicks were accepted silently.
        if (verifying) {
            for (var transfer : transfers) {
                int moved = transfer.confirmed(h);
                if (moved > 0) loot.received(transfer.source(),moved);
                else skipped = true;
            }
            return advance(false);
        }
        while (nextSlot < 27) {
            int slot = nextSlot++;
            var stack = h.getSlot(slot).getStack();
            if (!stock.take(stack)) continue;
            if (!space(h,stack)) { skipped = true; continue; }
            transfers.add(ShipTransfer.start(h,slot));
            mc.interactionManager.clickSlot(h.syncId,slot,0,SlotActionType.QUICK_MOVE,mc.player);
            return false;
        }
        if (transfers.isEmpty()) return advance(false);
        verifying = true;
        close();
        ticks = 0;
        return false;
    }

    // Leave a slot for withdrawing a missing box before the first deposit.
    static boolean space(ScreenHandler h,ItemStack incoming) {
        int empty = 0, merge = 0;
        for (int i=27;i<h.slots.size();i++) {
            var s = h.getSlot(i).getStack();
            if (s.isEmpty()) empty++;
            else if (ItemStack.areItemsAndComponentsEqual(s,incoming)) merge += s.getMaxCount()-s.getCount();
        }
        return merge >= incoming.getCount() || empty >= 2;
    }
}
