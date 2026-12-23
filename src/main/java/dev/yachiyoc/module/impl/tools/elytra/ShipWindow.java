package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.ShulkerBoxScreen;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;

/** Only operate on the full inventory received for the container we just opened. */
final class ShipWindow {
    private ScreenHandlerType<?> expected;
    private int id = -1;
    private ScreenHandler synced;
    ShipTransfer pickup;

    void reset() {
        expected = null;
        id = -1;
        synced = null;
        pickup = null;
    }

    boolean interact(ShipActions a,BlockHitResult hit,ScreenHandlerType<?> type) {
        a.watch(hit.getBlockPos());
        if (!a.click(hit)) return false;
        a.sent();
        request(type);
        return true;
    }

    void request(ScreenHandlerType<?> type) {
        reset();
        expected = type;
    }

    boolean requested() { return expected != null && id < 0; }

    boolean open(ScreenHandlerType<?> type,int syncId) {
        if (!requested() || type != expected || syncId <= 0) {
            reset();
            return false;
        }
        id = syncId;
        return true;
    }

    boolean owns(ScreenHandler h) {
        return id > 0 && h.syncId == id && (synced == null || synced == h)
                && (expected == ScreenHandlerType.SHULKER_BOX ? h instanceof ShulkerBoxScreenHandler
                : h instanceof GenericContainerScreenHandler chest && chest.getRows() == 3);
    }

    void received(ScreenHandler h,int syncId) {
        if (syncId == id && owns(h)) synced = h;
    }

    boolean synced(ScreenHandler h) { return h == synced; }

    boolean ready(ScreenHandler h) { return synced(h) && h.getCursorStack().isEmpty(); }

    boolean busy(PlayerScreenHandler inventory,ScreenHandler current) {
        return !inventory.getCursorStack().isEmpty() || !inventory.getCraftingInput().isEmpty()
                || current != inventory && (!owns(current) || !current.getCursorStack().isEmpty());
    }

    boolean busy(MinecraftClient mc) {
        var player = mc.player;
        var h = player.currentScreenHandler;
        if (!busy(player.playerScreenHandler,h)) return false;
        // Keep a stuck cursor in its original window until it can be returned safely.
        if (owns(h) && h.getCursorStack().isEmpty()) close(mc);
        return true;
    }

    boolean open(MinecraftClient mc,ScreenHandlerType<?> type,int syncId) {
        var player = mc.player;
        if (player == null || mc.world == null || !open(type,syncId)) return false;
        if (player.currentScreenHandler != player.playerScreenHandler) {
            reset();
            return false;
        }
        if (busy(player.playerScreenHandler,player.currentScreenHandler)) {
            // The user started dragging or crafting while the request was in flight.
            player.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(syncId));
            reset();
            return true;
        }
        if (mc.currentScreen == null) return false; // Use vanilla's visible screen in gameplay.
        // Keep chat, ClickGUI and an idle inventory in place while vanilla synchronizes the slots.
        player.currentScreenHandler = type.create(syncId,player.getInventory());
        return true;
    }

    void close(MinecraftClient mc) {
        var player = mc.player;
        var h = player.currentScreenHandler;
        if (owns(h)) {
            boolean displayed = mc.currentScreen instanceof HandledScreen<?> screen && screen.getScreenHandler() == h;
            if (!h.getCursorStack().isEmpty()) {
                if (!displayed && player.isAlive()) {
                    var inv = player.getInventory();
                    mc.setScreen(h instanceof ShulkerBoxScreenHandler box
                            ? new ShulkerBoxScreen(box,inv,Text.translatable("container.shulkerBox"))
                            : new GenericContainerScreen((GenericContainerScreenHandler)h,inv,Text.translatable("container.chest")));
                }
            } else if (displayed) player.closeHandledScreen();
            else {
                player.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(h.syncId));
                player.currentScreenHandler = player.playerScreenHandler;
            }
        }
        reset();
    }
}
