package dev.yachiyoc.rotation;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.event.events.RotationMoveEvent;
import baritone.api.event.listener.AbstractGameEventListener;
import baritone.api.utils.input.Input;
import dev.yachiyoc.platform.Debug;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.network.ClientPlayerEntity;

/** Coordinates an active client-silent turn with the primary pathfinder, without changing its goal. */
public final class BaritoneMovement {
    private static final boolean INSTALLED = FabricLoader.getInstance().isModLoaded("baritone-meteor")
            || FabricLoader.getInstance().isModLoaded("baritone");

    private BaritoneMovement() {}

    public static void afterInput(ClientPlayerEntity player) {
        if (!INSTALLED || player.hasVehicle()) return;
        if (!ClientSilentRotation.controls(player) && !player.input.playerInput.sneak()) return;
        try {
            Listener.sample(player);
        } catch (LinkageError | RuntimeException error) {
            RotationManager.yieldToPath(player);
            Debug.logThrottled("baritone", 5000, "Cannot coordinate movement: %s", error);
        }
    }

    // Keep optional Baritone classes out of the mixin and the outer class's method signatures.
    private static final class Listener implements AbstractGameEventListener {
        private static IBaritone primary;

        static void sample(ClientPlayerEntity player) {
            var bot = BaritoneAPI.getProvider().getPrimaryBaritone();
            if (bot.getPlayerContext().player() != player || !bot.getPathingBehavior().isPathing()) return;
            var keys = player.input.playerInput;
            if (keys.sneak() && bot.getInputOverrideHandler().isInputForcedDown(Input.SNEAK)) {
                // PlayerMovementInput pre-scales to 0.3. Vanilla 1.21.11 applies the sneak attribute
                // later, so start from the same unit vector as KeyboardInput, even between attacks.
                ClientSilentRotation.setPathKeys(player.input, keys);
            }
            if (!ClientSilentRotation.controls(player)) return;
            if (requiresCourse(bot, player)) {
                RotationManager.yieldToPath(player);
                return;
            }
            if (primary != bot) {
                bot.getGameEventHandler().registerEventListener(new Listener());
                primary = bot;
            }

            // LookBehavior previews the actual course (including mouse rounding) via peekRotation.
            // Only query that behavior, never dispatch a second movement event to the event bus.
            var course = new RotationMoveEvent(RotationMoveEvent.Type.MOTION_UPDATE,
                    ClientSilentRotation.viewYaw(player, player.getYaw()),
                    ClientSilentRotation.viewPitch(player, player.getPitch()));
            bot.getLookBehavior().onPlayerRotationMove(course);
            RotationManager.beforePathInput(player, course.getYaw());
        }

        private static boolean requiresCourse(IBaritone bot, ClientPlayerEntity player) {
            var keys = player.input.playerInput;
            var inputs = bot.getInputOverrideHandler();
            if (keys.sneak() || (keys.jump() && player.isOnGround())
                    || inputs.isInputForcedDown(Input.CLICK_LEFT) || inputs.isInputForcedDown(Input.CLICK_RIGHT)) {
                return true;
            }
            var executor = bot.getPathingBehavior().getCurrent();
            if (executor == null) return false;
            var movements = executor.getPath().movements();
            int index = executor.getPosition();
            return index >= 0 && index < movements.size() && !movements.get(index).safeToCancel();
        }

        @Override
        public void onPlayerRotationMove(RotationMoveEvent event) {
            if (!RotationManager.controlsPathInput(primary.getPlayerContext().player())) return;
            // LookBehavior runs first. The original angles are the actor's committed turn at physics entry.
            event.setYaw(event.getOriginal().getYaw());
            event.setPitch(event.getOriginal().getPitch());
        }
    }
}
