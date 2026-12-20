package dev.yachiyoc.rotation;

import dev.yachiyoc.mixin.KeyBindingAccessor;
import dev.yachiyoc.module.impl.player.AirPlace;
import dev.yachiyoc.platform.MinecraftClientAccessor;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Item;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/** Coordinates vanilla use-key input with Aura. Never stores or resends a network packet. */
public final class ManualBlockUse {
    private static final int REPEAT_TICKS = 4;
    private static boolean requested, repeatNextTick, restoringView;
    private static Pending pending;

    private record Pending(ClientPlayerEntity player, ClientWorld world, BlockPos pos, Direction face,
                           BlockState state, int slot, Item main, Item off, int age) {
        boolean matches(MinecraftClient mc, BlockHitResult hit) {
            return mc.player == player && mc.world == world && player.age - age <= REPEAT_TICKS
                    && pos.equals(hit.getBlockPos()) && face == hit.getSide() && world.getBlockState(pos) == state
                    && slot == player.getInventory().getSelectedSlot()
                    && player.getMainHandStack().isOf(main) && player.getOffHandStack().isOf(off);
        }
    }

    private ManualBlockUse() {}

    static void reset() {
        requested = repeatNextTick = restoringView = false;
        pending = null;
    }

    private static boolean ready(MinecraftClient mc) {
        return mc.player != null && mc.world != null && mc.interactionManager != null && mc.player.isAlive()
                && mc.currentScreen == null && mc.getOverlay() == null && !mc.isPaused()
                && !mc.player.isUsingItem() && !mc.interactionManager.isBreakingBlock();
    }

    static boolean due(int presses, boolean held, int cooldown) {
        // Vanilla decrements the cooldown between START_CLIENT_TICK and handleInputEvents.
        return presses > 0 || held && cooldown <= 1;
    }

    private static BlockHitResult target(MinecraftClient mc, HitResult pick) {
        if (pick instanceof BlockHitResult block && pick.getType() == HitResult.Type.BLOCK) return block;
        return pick != null && pick.getType() == HitResult.Type.MISS ? AirPlace.target(mc, pick) : null;
    }

    static void beginTick(MinecraftClient mc, boolean previousAura) {
        if (!ready(mc) || mc.getCameraEntity() == null) {
            reset();
            return;
        }
        restoringView = previousAura;
        requested = repeatNextTick = false;
        var key = mc.options.useKey;
        int cooldown = ((MinecraftClientAccessor) mc).yachiyoc$itemUseCooldown();
        boolean due = due(((KeyBindingAccessor) key).yachiyoc$timesPressed(), key.isPressed(), cooldown);
        boolean next = !due && key.isPressed() && cooldown == 2;
        if (!due && !next && pending == null) return;
        // Last frame's crosshair can be stale. The previous silent camera has already been restored.
        var block = target(mc, mc.player.getCrosshairTarget(1.0F, mc.getCameraEntity()));
        if (block != null) {
            if (pending != null && !pending.matches(mc, block)) pending = null;
            requested = due || pending != null;
            repeatNextTick = next;
        } else pending = null;
    }

    public static boolean requested() { return requested; }

    // A deferred look started now would still be active at the next vanilla repeat.
    // Let an already aimed attack finish this tick without queuing one across that input.
    public static boolean blocksNewTurn(RotationMode mode, ClientPlayerEntity player) {
        return requested || repeatNextTick && mode != RotationMode.NONE && !RotationManager.isImmediateLegacy(mode, player);
    }

    // A real click supersedes a delayed click. A held key still follows vanilla's cooldown.
    public static boolean defer(MinecraftClient mc) {
        pending = null;
        if ((!restoringView && !RotationManager.auraOwnsTurn()) || !ready(mc)) return false;
        var hit = target(mc, mc.crosshairTarget);
        if (hit == null) return false;
        var player = mc.player;
        var pos = hit.getBlockPos().toImmutable();
        pending = new Pending(player, mc.world, pos, hit.getSide(), mc.world.getBlockState(pos),
                player.getInventory().getSelectedSlot(), player.getMainHandStack().getItem(),
                player.getOffHandStack().getItem(), player.age);
        return true;
    }

    public static boolean retry(MinecraftClient mc) {
        if (pending == null || restoringView || RotationManager.auraOwnsTurn()) return false;
        var click = pending;
        pending = null;
        if (!ready(mc)) return false;
        var hit = target(mc, mc.crosshairTarget);
        return hit != null && click.matches(mc, hit);
    }
}
