package dev.yachiyoc.mixin;

import com.mojang.brigadier.suggestion.Suggestions;
import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.command.CommandCompleter;
import dev.yachiyoc.ui.CommandSuggestionPanel;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatInputSuggestor;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

@Mixin(ChatInputSuggestor.class)
abstract class ChatInputSuggestorMixin {
    @Shadow @Final private MinecraftClient client;
    @Shadow @Final private Screen owner;
    @Shadow @Final private TextFieldWidget textField;
    @Shadow private boolean completingSuggestions;
    @Shadow private boolean windowActive;
    @Shadow private ChatInputSuggestor.SuggestionWindow window;
    @Shadow private CompletableFuture<Suggestions> pendingSuggestions;
    @Shadow public abstract void show(boolean narrate);

    @Unique private boolean yachiyoc$local;
    @Unique private CommandSuggestionPanel yachiyoc$panel;

    // Vanilla has already invalidated the old parse, preview and window here.
    @Inject(method = "refresh", at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V",
            shift = At.Shift.AFTER), cancellable = true)
    private void yachiyoc$localSuggestions(CallbackInfo ci) {
        if (!(owner instanceof ChatScreen) || YachiyoC.commands() == null) return;
        if (completingSuggestions) {
            // setText fires refresh synchronously. Keep the original range for Tab cycling.
            if (yachiyoc$local) ci.cancel();
            return;
        }
        yachiyoc$panel = null;
        Suggestions options = CommandCompleter.suggest(YachiyoC.commands(), YachiyoC.prefix(),
                textField.getText(), textField.getCursor());
        yachiyoc$local = options != null;
        if (!yachiyoc$local) return;
        pendingSuggestions = CompletableFuture.completedFuture(options);
        if (windowActive && client.options.getAutoSuggestions().getValue()) show(false);
        ci.cancel();
    }

    @Inject(method = "show", at = @At("RETURN"))
    private void yachiyoc$panelStyle(boolean narrate, CallbackInfo ci) {
        if (yachiyoc$local && window != null) yachiyoc$panel = new CommandSuggestionPanel(window);
    }

    @Inject(method = "tryRenderWindow", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$drawPanel(DrawContext context, int x, int y, CallbackInfoReturnable<Boolean> cir) {
        if (window == null || yachiyoc$panel == null) return;
        yachiyoc$panel.render(context, textField, x, y);
        cir.setReturnValue(true);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$clickPanel(Click click, CallbackInfoReturnable<Boolean> cir) {
        if (window != null && yachiyoc$panel != null) cir.setReturnValue(yachiyoc$panel.click(click));
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$scrollPanel(double amount, CallbackInfoReturnable<Boolean> cir) {
        if (window == null || yachiyoc$panel == null) return;
        var screen = client.getWindow();
        cir.setReturnValue(yachiyoc$panel.scroll(client.mouse.getScaledX(screen), client.mouse.getScaledY(screen), amount));
    }
}
