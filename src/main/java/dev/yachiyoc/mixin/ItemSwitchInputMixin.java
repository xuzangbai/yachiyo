package dev.yachiyoc.mixin;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.item.ItemSwitchController;
import dev.yachiyoc.item.ItemSwitchSettings;
import dev.yachiyoc.module.impl.tools.elytra.AutoElytra;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.Vec2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientPlayerEntity.class, priority = 850)
abstract class ItemSwitchInputMixin {
    @Unique private ItemSwitchSettings.Mode yachiyoc$inventoryPause;

    @Inject(method = "tickMovement", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/input/Input;tick()V", shift = At.Shift.AFTER))
    private void yachiyoc$pauseInventoryInput(CallbackInfo ci) {
        var player = (ClientPlayerEntity) (Object) this;
        // Merge automatic sneak before pauseSample consumes this tick's request.
        var modules = YachiyoC.modules();
        if (modules != null && modules.byId("auto_elytra") instanceof AutoElytra ship)
            player.input.playerInput = ship.walkingInput(player.input.playerInput);
        yachiyoc$inventoryPause = ItemSwitchController.pauseSample(player);
        if (yachiyoc$inventoryPause != null) yachiyoc$applyInventoryPause(player);
    }

    // Older protocol adapters can read the physical sprint key again after Input.tick().
    // Keep the actual speed and jump impulse in sync with the paused input.
    @Inject(method = "tickMovement", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/AbstractClientPlayerEntity;tickMovement()V"))
    private void yachiyoc$beforeInventoryTravel(CallbackInfo ci) {
        if (yachiyoc$inventoryPause == null) return;
        var player = (ClientPlayerEntity) (Object) this;
        if (player.isSprinting()) player.setSprinting(false);
    }

    @Inject(method = "tickMovement", at = @At("RETURN"))
    private void yachiyoc$finishInventoryInput(CallbackInfo ci) {
        if (yachiyoc$inventoryPause == null) return;
        // Sprint decisions and automatic jumps happen after Input.tick().
        yachiyoc$applyInventoryPause((ClientPlayerEntity) (Object) this);
        yachiyoc$inventoryPause = null;
    }

    @Unique
    private void yachiyoc$applyInventoryPause(ClientPlayerEntity player) {
        // Leave key bindings and momentum untouched. Read fresh keys next tick.
        if (player.isSprinting()) player.setSprinting(false);
        if (yachiyoc$inventoryPause == ItemSwitchSettings.Mode.LEGACY) {
            PlayerInput keys = player.input.playerInput;
            if (keys.sprint()) {
                player.input.playerInput = new PlayerInput(keys.forward(), keys.backward(), keys.left(),
                        keys.right(), keys.jump(), keys.sneak(), false);
            }
        } else {
            player.input.playerInput = PlayerInput.DEFAULT;
            ((InputAccessor) player.input).yachiyoc$setMovementVector(Vec2f.ZERO);
        }
    }
}
