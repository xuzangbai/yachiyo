package dev.yachiyoc.mixin;

import dev.yachiyoc.ui.menuvideo.MenuBackground;
import dev.yachiyoc.ui.menuvideo.MenuBackgroundPanel;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;
import java.util.List;

@Mixin(Screen.class)
public abstract class LobbyBackgroundMixin {
    // Draw underneath the classic menu so that a mod can still supply its own title background.
    @Inject(method = "renderWithTooltip", at = @At("HEAD"))
    private void yachiyoc$classicBackdrop(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        Screen screen = (Screen) (Object) this;
        if (screen.getClass() != TitleScreen.class) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (MenuBackground.canDraw(client, screen) && MenuBackground.isLobby(client)) MenuBackground.draw(context);
    }

    // Only replace the default background. Screens with their own implementation keep it.
    @Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$drawLobbyBackground(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!MenuBackground.canDraw(client, (Screen) (Object) this) || !MenuBackground.isLobby(client)) return;
        MenuBackground.draw(context);
        context.createNewRootLayer();
        context.fill(0, 0, context.getScaledWindowWidth(), context.getScaledWindowHeight(), 0x540A0E18);
        ci.cancel();
    }

    @Inject(method = "onFilesDropped", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$dropIntoBackgroundLibrary(List<Path> paths, CallbackInfo ci) {
        if (MenuBackgroundPanel.acceptFileDrop((Screen) (Object) this, paths)) ci.cancel();
    }
}
