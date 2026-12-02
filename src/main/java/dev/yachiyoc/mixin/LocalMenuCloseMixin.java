package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ScreenHandler.class)
abstract class LocalMenuCloseMixin {
    @Inject(method = "onClosed", at = @At("HEAD"))
    private void yachiyoc$returnCursor(PlayerEntity player, CallbackInfo ci) {
        var s = FakeAdmin.local();
        if (s == null || player != s.actor) return;
        var menu = (ScreenHandler)(Object)this;
        var stack = menu.getCursorStack();
        menu.setCursorStack(ItemStack.EMPTY);
        s.returnStack(stack);
    }
    @Inject(method = "offerOrDropStack", at = @At("HEAD"), cancellable = true)
    private static void yachiyoc$returnInputs(PlayerEntity player, ItemStack stack, CallbackInfo ci) {
        var s = FakeAdmin.local();
        if (s != null && player == s.actor) {
            s.returnStack(stack);
            ci.cancel();
        }
    }
}
