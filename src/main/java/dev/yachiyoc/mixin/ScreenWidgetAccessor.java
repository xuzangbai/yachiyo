package dev.yachiyoc.mixin;

import net.minecraft.client.gui.Drawable;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.Selectable;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Screen.class)
public interface ScreenWidgetAccessor {
    // Append to each list independently. Mods can add drawable-only widgets, so their indices may differ.
    @Invoker("addDrawableChild")
    <T extends Element & Drawable & Selectable> T yachiyoc$addDrawableChild(T widget);
}
