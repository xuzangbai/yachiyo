package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.yachiyoc.item.EatingController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
abstract class AutoEatMixin {
    // Vanilla discards queued clicks while using an item. Give the player the hand first.
    @Inject(method = "handleInputEvents", at = @At("HEAD"))
    private void yachiyoc$yieldMeal(CallbackInfo ci) {
        if (!EatingController.ownsUse()) return;
        var keys = ((MinecraftClient) (Object) this).options;
        if (yachiyoc$pressed(keys.attackKey) || yachiyoc$pressed(keys.useKey) || yachiyoc$pressed(keys.pickItemKey)
                || yachiyoc$pressed(keys.swapHandsKey) || yachiyoc$pressed(keys.dropKey)) {
            EatingController.interrupt();
        }
    }

    @Unique private static boolean yachiyoc$pressed(KeyBinding key) {
        return key.isPressed() || ((KeyBindingAccessor) key).yachiyoc$timesPressed() > 0;
    }

    // Keep a meal going without pressing the user's use key.
    @WrapWithCondition(method = "handleInputEvents", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerInteractionManager;stopUsingItem(Lnet/minecraft/entity/player/PlayerEntity;)V"))
    private boolean yachiyoc$releaseUse(ClientPlayerInteractionManager manager, PlayerEntity player) {
        return !EatingController.ownsUse();
    }
}
