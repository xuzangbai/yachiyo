package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.Vec2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientPlayerEntity.class, priority = 900)
abstract class PrinterInputMixin {
    // Apply after the input provider (keyboard or pathfinder), before vanilla consumes movement.
    @Inject(method = "tickMovement", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/input/Input;tick()V", shift = At.Shift.AFTER))
    private void yachiyoc$printerInput(CallbackInfo ci) {
        var input = ((ClientPlayerEntity) (Object) this).input;
        var updated = SchematicPrinter.printerInput(input);
        if (updated == input.playerInput) return;
        input.playerInput = updated;
        if (!updated.forward() && !updated.backward() && !updated.left() && !updated.right())
            ((InputAccessor) input).yachiyoc$setMovementVector(Vec2f.ZERO);
    }
}
