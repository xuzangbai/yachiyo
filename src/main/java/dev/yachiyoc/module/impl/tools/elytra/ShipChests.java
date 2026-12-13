package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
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
    private final Window window = new Window();
    private int index, ticks, nextSlot, retryAt;
    private boolean verifying;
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

    /** Only accept a full inventory for the particular open request we made. */
    static final class Window {
        boolean requested;
        private int id = -1;
        private ScreenHandler synced;

        void reset() {
            requested = false;
            id = -1;
            synced = null;
        }

        boolean open(ScreenHandlerType<?> type,int syncId) {
            boolean accept = requested && type == ScreenHandlerType.GENERIC_9X3 && syncId > 0;
            reset();
            if (accept) id = syncId;
            return accept;
        }

        boolean owns(ScreenHandler h) {
            return h.syncId == id && h instanceof GenericContainerScreenHandler chest && chest.getRows() == 3
                    && (synced == null || synced == h);
        }

        void received(ScreenHandler h,int syncId) {
            if (syncId == id && owns(h)) synced = h;
        }

        boolean ready(ScreenHandler h) {
            return h == synced && h.getCursorStack().isEmpty();
        }

        boolean busy(PlayerScreenHandler inventory,ScreenHandler current) {
            if (!current.getCursorStack().isEmpty()) return true;
            return current == inventory ? !inventory.getCraftingInput().isEmpty() : !owns(current);
        }
    }

    boolean busy() {
        var player = mc.player;
        var h = player.currentScreenHandler;
        if (window.owns(h) && !h.getCursorStack().isEmpty()) {
            // Quick moves never use the cursor. Give control back if the server supplied one.
            close();
            return true;
        }
        return window.busy(player.playerScreenHandler,h);
    }

    boolean open(ScreenHandlerType<?> type,int id) {
        if (!window.open(type,id) || mc.player == null || mc.world == null) return false;
        var player = mc.player;
        if (player.currentScreenHandler != player.playerScreenHandler) {
            window.reset();
            return false;
        }
        if (window.busy(player.playerScreenHandler,player.currentScreenHandler)) {
            // The user started dragging or crafting while the request was in flight.
            player.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(id));
            window.reset();
            return true;
        }
        if (mc.currentScreen == null) return false; // Keep the ordinary visible chest in gameplay.
        // Keep chat, ClickGUI and an idle inventory in place while vanilla synchronizes the chest.
        player.currentScreenHandler = GenericContainerScreenHandler.createGeneric9x3(id,player.getInventory());
        return true;
    }

    void received(int id) {
        if (mc.player != null) window.received(mc.player.currentScreenHandler,id);
    }

    void close() {
        var player = mc.player;
        var h = player.currentScreenHandler;
        if (window.owns(h)) {
            boolean displayed = mc.currentScreen instanceof HandledScreen<?> screen && screen.getScreenHandler() == h;
            if (!h.getCursorStack().isEmpty()) {
                if (!displayed && player.isAlive())
                    mc.setScreen(new GenericContainerScreen((GenericContainerScreenHandler)h,
                            player.getInventory(),Text.translatable("container.chest")));
            } else if (displayed) player.closeHandledScreen();
            else {
                player.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(h.syncId));
                player.currentScreenHandler = player.playerScreenHandler;
            }
        }
        window.reset();
        retryAt = 0;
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
            if (window.requested && !a.confirmed(s -> s.isOf(Blocks.CHEST))) return false;
            window.reset();
            if (ticks < retryAt) return false;
            var hit = a.hullHit(pos);
            if (hit == null) { a.walkInCabin(cabin); return false; }
            a.stopWalking();
            if (!a.aimed(hit.getPos())) return false;
            a.watch(pos);
            if (a.interact(hit)) {
                a.sent();
                window.requested = true;
                retryAt = ticks + 12;
            }
            return false;
        }
        if (!window.ready(h)) return false;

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
