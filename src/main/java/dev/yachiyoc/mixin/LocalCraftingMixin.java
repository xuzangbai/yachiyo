package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.inventory.Inventory;
import net.minecraft.screen.AbstractCraftingScreenHandler;
import net.minecraft.screen.CraftingScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({CraftingScreenHandler.class,PlayerScreenHandler.class})
abstract class LocalCraftingMixin {
    @Inject(method = "onContentChanged", at = @At("RETURN"))
    private void yachiyoc$recipe(Inventory inventory, CallbackInfo ci) {
        var s = FakeAdmin.local();
        if (s != null && s.actor.currentScreenHandler == (Object)this)
            s.updateCraft((AbstractCraftingScreenHandler)(Object)this);
    }
}
