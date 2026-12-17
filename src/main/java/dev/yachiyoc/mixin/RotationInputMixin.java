package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.yachiyoc.rotation.ClientSilentRotation;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.util.PlayerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(KeyboardInput.class)
abstract class RotationInputMixin extends Input {
    // Intercept before vanilla normalizes the movement vector and checks sprint eligibility.
    @ModifyExpressionValue(method = "tick", at = @At(value = "NEW", target = "net/minecraft/util/PlayerInput"))
    private PlayerInput yachiyoc$cameraRelativeInput(PlayerInput keys) {
        return ClientSilentRotation.movement(this, keys);
    }
}
