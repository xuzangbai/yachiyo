package dev.yachiyoc.item;

import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.mixin.ClientPlayerInteractionManagerAccessor;
import dev.yachiyoc.net.PostManager;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.network.ClientConnection;
import net.minecraft.util.ActionResult;

import java.util.function.Supplier;

/** Client-thread, one-shot actions. Only opted-in callers borrow the main hand. */
public final class HotbarSwitchController {
    private static HotbarSwitchSettings settings = HotbarSwitchSettings.DEFAULT;
    private static SwitchBoard<HotbarSwitchSettings.Mode> board = settings.board();
    private static ClientPlayerEntity player;
    private static ClientPlayerInteractionManager manager;
    private static ClientWorld world;
    private static int lastSlot = -1;
    private static boolean occupied;
    private static HotbarReturn pending;

    private HotbarSwitchController() {}

    public static void initialize() {
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (!sameSession(mc)) reset(mc.player, mc.interactionManager, mc.world);
            occupied = false;
            if (pending != null && pending.due()) restore(pending);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> reset(null, null, null));
    }

    private static boolean sameSession(MinecraftClient mc) {
        return mc.player == player && mc.world == world && mc.interactionManager == manager
                && (player == null || player.isAlive());
    }

    private static void reset(ClientPlayerEntity current, ClientPlayerInteractionManager interaction, ClientWorld level) {
        player = current;
        manager = interaction;
        world = level;
        lastSlot = -1;
        pending = null;
        occupied = false;
    }

    public static HotbarSwitchSettings settings() { return settings; }

    public static void configure(ConfigData data) {
        if (data.hotbarSwitch == null) data.hotbarSwitch = HotbarSwitchSettings.DEFAULT;
        settings = data.hotbarSwitch;
        board = settings.board();
        if (pending != null) restore(pending);
    }

    /** A later selection (including a server correction) supersedes any outstanding return. */
    public static void observe(ClientConnection connection, int slot) {
        if (player == null || !MinecraftClient.getInstance().isOnThread()
                || player.networkHandler.getConnection() != connection || !PlayerInventory.isValidHotbarIndex(slot)) return;
        lastSlot = slot;
        pending = null;
    }

    private static ClientPlayerInteractionManagerAccessor sync() {
        return (ClientPlayerInteractionManagerAccessor) manager;
    }

    /** Read the last observed selection, including a server correction, without claiming the hand. */
    public static boolean stillSelected(MinecraftClient mc, int slot) {
        return player != null && sameSession(mc) && !occupied && pending == null
                && PlayerInventory.isValidHotbarIndex(slot) && lastSlot == slot;
    }

    public static boolean deferTickSync(ClientPlayerInteractionManager current) {
        if (pending == null || current != manager) return false;
        if (sameSession(MinecraftClient.getInstance()) && pending.valid(player.getInventory().getSelectedSlot(), lastSlot)
                && sync().yachiyoc$lastSelectedSlot() == lastSlot) return true;
        pending = null;
        return false;
    }

    private static void restore(HotbarReturn expected) {
        if (pending != expected || !deferTickSync(manager)) return;
        pending = null;
        sync().yachiyoc$syncSelectedSlot();
    }

    // While an existing module holds a different server-side slot, let it finish on its own.
    static boolean available(MinecraftClient mc) {
        return !occupied && pending == null && player != null && manager != null && sameSession(mc)
                && (lastSlot < 0 || lastSlot == sync().yachiyoc$lastSelectedSlot());
    }

    /**
     * Invoke one synchronous action with a live hotbar slot selected. Callers must recheck the
     * item immediately before calling. The visible selection is restored before this returns.
     */
    public static ActionResult withSlot(SwitchSource source, MinecraftClient mc, int slot, Supplier<ActionResult> action) {
        if (!source.supports(SwitchSource.Channel.HOTBAR)) throw new IllegalArgumentException(source.moduleId);
        if (!available(mc) || !PlayerInventory.isValidHotbarIndex(slot)) return ActionResult.FAIL;
        var inv = player.getInventory();
        int original = inv.getSelectedSlot();
        if (slot != original && !settings.enabled()) return ActionResult.FAIL;
        occupied = true;
        if (slot == original) return action.get();
        boolean success = false;
        inv.setSelectedSlot(slot);
        try {
            sync().yachiyoc$syncSelectedSlot();
            var result = action.get();
            success = result.isAccepted();
            return result;
        } finally {
            if (mc.player != null && mc.player.getInventory() == inv && inv.getSelectedSlot() == slot) {
                inv.setSelectedSlot(original);
                if (sameSession(mc) && lastSlot == slot) schedule(source, original, slot, success);
            }
        }
    }

    private static void schedule(SwitchSource source, int original, int borrowed, boolean success) {
        // Keep the use and return on separate ticks, including failed/predicted interactions.
        var mode = board.mode(source);
        HotbarReturn ticket = new HotbarReturn(original, borrowed, success ? mode.returnTicks(board.ticks(source)) : 1);
        pending = ticket;
        if (success && mode == HotbarSwitchSettings.Mode.TRANSACTION)
            PostManager.queueNextTransaction(() -> restore(ticket));
    }
}
