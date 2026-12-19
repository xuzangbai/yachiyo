package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.yachiyoc.ui.loading.LoadingScreenRenderer;
import dev.yachiyoc.ui.loading.LoadingTimeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.SplashOverlay;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replace only visuals; vanilla render/tick keep completion, callbacks and error handling. */
@Mixin(SplashOverlay.class)
public abstract class SplashOverlayMixin {
    @Shadow @Final private MinecraftClient client;
    @Shadow @Final private boolean reloading;
    @Shadow private long reloadCompleteTime;
    @Shadow private long reloadStartTime;
    @Shadow private float progress;
    @Unique private final LoadingScreenRenderer yachiyoc$loading = new LoadingScreenRenderer();
    @Unique private boolean yachiyoc$clipped;

    // Each fade branch reads the brand color after drawing the screen underneath. Leave Puzzle's
    // color redirect intact and clip just the splash graphics, including resource-pack backgrounds.
    @Inject(method = "render", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/gui/screen/SplashOverlay;BRAND_ARGB:Ljava/util/function/IntSupplier;"), require = 0)
    private void yachiyoc$beginSplash(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (yachiyoc$clipped || !yachiyoc$loading.prepare(Util.getMeasuringTimeMs(), reloadCompleteTime >= 0)) return;
        context.enableScissor(0, 0, 0, 0);
        yachiyoc$clipped = true;
    }

    @WrapMethod(method = "render")
    private void yachiyoc$draw(DrawContext context, int mouseX, int mouseY, float delta, Operation<Void> original) {
        boolean custom;
        try {
            original.call(context, mouseX, mouseY, delta);
        } finally {
            custom = yachiyoc$clipped;
            yachiyoc$clipped = false;
            if (custom) context.disableScissor();
        }
        if (!custom) return;
        if (client.getOverlay() != (Object) this) { yachiyoc$loading.close(); return; }
        long now = Util.getMeasuringTimeMs();
        float opacity = LoadingTimeline.opacity(now, reloadCompleteTime, reloadStartTime, reloading);
        yachiyoc$loading.draw(context, progress, opacity, now);
    }
}
