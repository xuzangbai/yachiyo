package dev.yachiyoc.mixin;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.platform.Keybinds;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mouse.class)
abstract class MouseMixin {
    @Inject(method = "onMouseButton", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$mouseButton(long window, MouseInput input, int action, CallbackInfo ci) {
        int code = Keybinds.mouseCode(input.button());
        if (code < 0) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (window != mc.getWindow().getHandle()) return;
        // A hold may end after a screen opened. Never start a new action in that screen.
        if (action == GLFW.GLFW_RELEASE) {
            YachiyoC.onMouseButton(mc, code, false);
            return;
        }
        if (action != GLFW.GLFW_PRESS || mc.currentScreen != null || mc.getOverlay() != null || mc.player == null) return;
        if (code == Keybinds.code()) {
            YachiyoC.openClickGui();
            ci.cancel();
            return;
        }
        // A bound middle click must not also pick a block and change the selected slot.
        if (YachiyoC.onMouseButton(mc, code, true)
                && KeyBindingHelper.getBoundKeyOf(mc.options.pickItemKey).equals(Keybinds.input(code))) {
            ci.cancel();
        }
    }
}
