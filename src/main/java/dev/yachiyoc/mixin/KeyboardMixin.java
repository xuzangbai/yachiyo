package dev.yachiyoc.mixin;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.impl.player.SilentFirework;
import net.minecraft.client.Keyboard;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Keyboard.class)
abstract class KeyboardMixin {
    // Catch short taps between game ticks. Repeats and the key used to bind in a GUI are ignored.
    @Inject(method = "onKey", at = @At("HEAD"))
    private void yachiyoc$pressFirework(long window, int action, KeyInput input, CallbackInfo ci) {
        if (action != GLFW.GLFW_PRESS) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen != null || window != mc.getWindow().getHandle()) return;
        var modules = YachiyoC.modules();
        if (modules != null && modules.byId(SilentFirework.ID) instanceof SilentFirework rocket)
            rocket.press(mc, input.key());
    }
}
