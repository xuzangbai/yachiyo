package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import dev.yachiyoc.module.impl.render.HudEffects;
import dev.yachiyoc.module.impl.render.NoRender;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
abstract class VisualHudMixin {
    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$crosshair(DrawContext context, RenderTickCounter tick, CallbackInfo ci) {
        var crosshair = RenderModule.active("crosshair", HudEffects.Crosshair.class);
        if (crosshair != null && crosshair.draw(context, MinecraftClient.getInstance())) ci.cancel();
    }

    @WrapOperation(method = "renderHotbar", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/DrawContext;drawGuiTexture(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/util/Identifier;IIII)V", ordinal = 1))
    private void yachiyoc$hotbarSelection(DrawContext context, RenderPipeline pipeline, Identifier sprite,
                                        int x, int y, int width, int height, Operation<Void> original) {
        var hotbar = RenderModule.active("better_hotbar", HudEffects.BetterHotbar.class);
        if (hotbar != null) x = hotbar.position(x, context.getScaledWindowWidth() / 2 - 92);
        original.call(context, pipeline, sprite, x, y, width, height);
    }

    @Inject(method = "renderVignetteOverlay", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideVignette(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.VIGNETTE)) ci.cancel();
    }

    @Inject(method = "renderSpyglassOverlay", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideSpyglass(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.SPYGLASS)) ci.cancel();
    }

    @Inject(method = "renderOverlay(Lnet/minecraft/client/gui/DrawContext;Lnet/minecraft/util/Identifier;F)V",
            at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hidePumpkin(DrawContext context, Identifier texture, float opacity, CallbackInfo ci) {
        if (texture != null && texture.getPath().contains("pumpkinblur")
                && NoRender.hides(NoRender.Part.PUMPKIN)) ci.cancel();
    }

    @Inject(method = "renderPortalOverlay", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hidePortal(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.PORTAL)) ci.cancel();
    }

    @Inject(method = "renderNauseaOverlay", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideNausea(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.NAUSEA)) ci.cancel();
    }

    @Inject(method = "renderScoreboardSidebar(Lnet/minecraft/client/gui/DrawContext;Lnet/minecraft/client/render/RenderTickCounter;)V",
            at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideScoreboard(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.SCOREBOARD)) ci.cancel();
    }

    @Inject(method = "renderBossBarHud", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideBossBar(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.BOSS_BAR)) ci.cancel();
    }

    @Inject(method = "renderStatusEffectOverlay", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hidePotionIcons(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.POTIONS)) ci.cancel();
    }

    @Inject(method = "renderOverlayMessage", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideActionBar(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.ACTION_BAR)) ci.cancel();
    }

    @Inject(method = "renderHeldItemTooltip", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideHeldName(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.HELD_TOOLTIP)) ci.cancel();
    }
}
