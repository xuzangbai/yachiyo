package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.impl.combat.PacketMine;
import dev.yachiyoc.module.impl.player.AirPlace;
import dev.yachiyoc.module.impl.render.HandView;
import dev.yachiyoc.module.impl.tools.elytra.AutoElytra;
import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import dev.yachiyoc.platform.MinecraftClientAccessor;
import dev.yachiyoc.rotation.ManualBlockUse;
import dev.yachiyoc.ui.home.HomeScreens;
import dev.yachiyoc.ui.loading.LoadingScreenRenderer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.FontManager;
import net.minecraft.client.gui.screen.Overlay;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin implements MinecraftClientAccessor {
    @Shadow
    @Final
    private FontManager fontManager;
    @Shadow private int itemUseCooldown;
    @Shadow private boolean disconnecting;
    @Shadow private void doItemUse() { throw new AssertionError(); }

    @Override public int yachiyoc$itemUseCooldown() { return itemUseCooldown; }

    @Override
    public FontManager yachiyoc$fontManager() {
        return fontManager;
    }

    @ModifyExpressionValue(method = "render", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screen/Screen;shouldPause()Z"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screen/Overlay;pausesGame()Z")
    })
    private boolean yachiyoc$pauseForScreen(boolean pause) {
        return pause && !SchematicPrinter.keepWorldTicking((MinecraftClient) (Object) this);
    }

    @WrapMethod(method = "setScreen")
    private void yachiyoc$home(Screen requested, Operation<Void> original) {
        MinecraftClient client = (MinecraftClient) (Object) this;
        // Vanilla opens the title for null outside a world, except during disconnection.
        if (client.world != null || (requested == null && disconnecting) || YachiyoC.config() == null) {
            original.call(requested);
            return;
        }
        Screen previous = client.currentScreen;
        Screen target = HomeScreens.route(requested);
        original.call(target);
        if (client.currentScreen != previous) HomeScreens.afterOpen(client, target);
    }

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$bodyMenu(Screen screen, CallbackInfo ci) {
        if (dev.yachiyoc.module.impl.tools.FakeAdmin.captureBodyScreen(screen)) ci.cancel();
    }

    @Inject(method = "setOverlay", at = @At("HEAD"))
    private void yachiyoc$releaseLoadingOverlay(Overlay overlay, CallbackInfo ci) {
        if (((MinecraftClient) (Object) this).getOverlay() != overlay) LoadingScreenRenderer.overlayChanging();
    }

    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hitLocalBalloon(CallbackInfoReturnable<Boolean> cir) {
        HandView hand = HandView.activeBalloon();
        // A handled press also suppresses vanilla's held-button block breaking on this tick.
        if (hand != null && hand.attackBalloon((MinecraftClient) (Object) this)) cir.setReturnValue(true);
    }

    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$coordinateManualUse(CallbackInfo ci) {
        if (ManualBlockUse.defer((MinecraftClient) (Object) this)) ci.cancel();
    }

    // Vanilla still owns the hand loop, click cooldown, swing and first-person animation.
    @WrapOperation(method = "doItemUse", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/network/ClientPlayerInteractionManager;interactItem(Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/util/Hand;)Lnet/minecraft/util/ActionResult;"))
    private ActionResult yachiyoc$airPlace(ClientPlayerInteractionManager manager, PlayerEntity player, Hand hand,
                                          Operation<ActionResult> original) {
        var mc = (MinecraftClient) (Object) this;
        if (mc.crosshairTarget != null && mc.crosshairTarget.getType() == HitResult.Type.MISS) {
            var action = AirPlace.use(mc, hand);
            if (action != ActionResult.PASS) return action;
        }
        return original.call(manager, player, hand);
    }

    @Inject(method = "handleInputEvents", at = @At("RETURN"))
    private void yachiyoc$retryManualUse(CallbackInfo ci) {
        if (ManualBlockUse.retry((MinecraftClient) (Object) this)) doItemUse();
    }

    // The second invocation is vanilla's held-key repeat. Leave fresh right clicks alone.
    @WrapWithCondition(method = "handleInputEvents", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/MinecraftClient;doItemUse()V", ordinal = 1))
    private boolean yachiyoc$repeatBlockUse(MinecraftClient client) {
        PacketMine mine = PacketMine.active();
        return mine == null || !mine.deferPlacementRepeat();
    }

    @Inject(method = "handleBlockBreaking", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$preserveShipMining(boolean breaking, CallbackInfo ci) {
        // The expedition already advanced mining this tick. Vanilla's unpressed
        // attack key would abort it before the next tick on multi-hit hull blocks.
        var modules = YachiyoC.modules();
        if (modules != null && modules.byId("auto_elytra") instanceof AutoElytra ship && ship.minedThisTick()) ci.cancel();
    }
}
