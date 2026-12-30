package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.yachiyoc.module.impl.tools.mapart.MapArt;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.option.KeyBinding;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Feed map walking into vanilla's key sample, before the existing camera-relative input correction. */
@Mixin(KeyboardInput.class)
abstract class MapWalkInputMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/option/KeyBinding;isPressed()Z"))
    private boolean yachiyoc$mapWalk(KeyBinding key, Operation<Boolean> original) {
        return original.call(key) || MapArt.walkKey((KeyboardInput) (Object) this, key);
    }
}
