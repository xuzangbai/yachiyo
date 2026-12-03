package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.HudEffects;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameOptions.class)
abstract class VisualGuiOptionsMixin {
    @Inject(method = "getMenuBackgroundBlurrinessValue", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$guiBlur(CallbackInfoReturnable<Integer> cir) {
        var blur = RenderModule.active("blur", HudEffects.Blur.class);
        var client = MinecraftClient.getInstance();
        if (blur != null && client.world != null && client.currentScreen != null) cir.setReturnValue(blur.radius());
    }
}
