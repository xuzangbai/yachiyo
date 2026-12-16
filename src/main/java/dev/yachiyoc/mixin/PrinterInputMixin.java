package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.util.PlayerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
abstract class PrinterInputMixin extends Input {
    @Inject(method = "tick", at = @At("TAIL"))
    private void yachiyoc$printerSneak(CallbackInfo ci) {
        var input = playerInput;
        if (!input.sneak() && SchematicPrinter.wantsSneak(this)) {
            playerInput = new PlayerInput(input.forward(), input.backward(), input.left(), input.right(),
                    input.jump(), true, input.sprint());
        }
    }
}
