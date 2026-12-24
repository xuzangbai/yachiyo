package dev.yachiyoc.item;

import dev.yachiyoc.platform.BaritonePause;
import dev.yachiyoc.rotation.RotationManager;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.ItemStack;

import java.util.List;

/** One controller per caller. Only the controller currently eating can hold vanilla item use. */
public final class EatingController {
    private static EatingController active;
    private static ReturnMeal returning;
    private ClientPlayerEntity player;
    private ClientWorld world;
    private FoodSwap change;
    private long interruptedAt;
    private int timeout;

    // A meal may end on a key press, or the module may turn off while the player is moving.
    // Release use immediately. Only the verified inverse swap can outlive the meal.
    private record ReturnMeal(ClientPlayerEntity player, ClientWorld world, FoodSwap swap) {
        boolean valid(MinecraftClient mc) {
            return mc.player == player && mc.world == world && mc.interactionManager != null
                    && player.isAlive() && player.networkHandler.getConnection().isOpen()
                    && swap.canSwapBack(player.getInventory());
        }
    }

    static {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> returning = null);
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (returning == null) return;
            if (!returning.valid(mc) || returning.swap.restore(returning.player)) {
                returning = null;
                ItemSwitchController.FOOD.cancel();
            }
        });
    }

    public static boolean ownsUse() {
        return active != null && active.usingFood();
    }

    private boolean usingFood() {
        return player.isUsingItem() && player.getActiveHand() == change.hand()
                && ItemStack.areItemsAndComponentsEqual(player.getActiveItem(), change.food());
    }

    public static void interrupt() {
        if (active == null) return;
        active.interruptedAt = System.nanoTime();
        active.stop();
    }

    static boolean waiting(long now, long interruptedAt, double seconds) {
        return interruptedAt != 0 && now - interruptedAt < Math.round(seconds * 1_000_000_000d);
    }

    /** Tick before vanilla input handling. Return true once for each completed serving. */
    public boolean tick(MinecraftClient mc, boolean requested, List<String> allowed,
                        boolean inventory, boolean pauseBaritone, double retrySeconds) {
        if (returning != null || active != null && active != this) return false;
        var current = mc.player;
        if (current == null || mc.world == null || mc.interactionManager == null || !current.isAlive()
                || current.isSpectator() || current.isCreative()
                || active == this && (current != player || mc.world != world)) {
            stop();
            return false;
        }

        boolean busy = mc.getOverlay() != null || mc.isPaused()
                || !mc.world.getTickManager().shouldTick() || current.isSleeping()
                || mc.interactionManager.isBreakingBlock()
                || mc.options.attackKey.isPressed() || mc.options.useKey.isPressed();
        if (active == this) {
            var inv = current.getInventory();
            if (change.consumed(inv)) {
                stop();
                return true;
            }
            if (busy || !change.ready(inv) || !usingFood() || --timeout <= 0) {
                interrupt();
            } else if (!requested || allowed.isEmpty() || !inventory && change.fromInventory()) {
                stop();
            } else {
                BaritonePause.setPaused(this, pauseBaritone);
            }
            return false;
        }

        // An occupied hand delays the start but never starts or extends the interruption timer.
        if (!requested || busy || !FoodSwap.available(current) || current.isUsingItem() || RotationManager.hasPendingAttack()
                || waiting(System.nanoTime(), interruptedAt, retrySeconds)) return false;
        int slot = FoodSelection.find(current, allowed, inventory);
        if (slot < 0) return false;

        change = FoodSwap.prepare(current, slot);
        if (change == null) return false;
        player = current;
        world = mc.world;
        try {
            if (!change.ready(current.getInventory())
                    || !mc.interactionManager.interactItem(current, change.hand()).isAccepted()) return false;
            if (change.consumed(current.getInventory())) return true;
            if (!usingFood()) return false;
            timeout = current.getItemUseTimeLeft() + 60;
            active = this;
            BaritonePause.setPaused(this, pauseBaritone);
            return false;
        } finally {
            // A failed start or instant consumption has no active meal to interrupt.
            if (active != this) stop();
        }
    }

    public void stop() {
        if (active == null && returning == null) ItemSwitchController.FOOD.cancel();
        if (change == null) return;
        var mc = MinecraftClient.getInstance();
        if (active == this) active = null;
        try {
            if (mc.player == player && mc.world == world && player.isAlive() && mc.interactionManager != null
                    && player.networkHandler.getConnection().isOpen()) {
                if (usingFood()) mc.interactionManager.stopUsingItem(player);
                if (!change.restore(player)) {
                    returning = new ReturnMeal(player, world, change);
                }
            }
        } finally {
            BaritonePause.setPaused(this, false);
            player = null;
            world = null;
            change = null;
        }
    }
}
