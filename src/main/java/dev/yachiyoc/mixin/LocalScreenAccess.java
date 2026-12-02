package dev.yachiyoc.mixin;

import net.minecraft.client.gui.screen.ingame.HandledScreens;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(HandledScreens.class)
public interface LocalScreenAccess {
    @Invoker("getProvider")
    static <T extends ScreenHandler> HandledScreens.Provider<T, ?> yachiyoc$provider(ScreenHandlerType<T> type) {
        throw new AssertionError();
    }
}
