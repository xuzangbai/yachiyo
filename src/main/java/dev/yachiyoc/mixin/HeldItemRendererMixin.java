package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.yachiyoc.module.impl.render.HandView;
import dev.yachiyoc.render.v1_21_11.BalloonWrist;
import dev.yachiyoc.render.v1_21_11.HandViewRenderer;
import dev.yachiyoc.rotation.ClientSilentRotation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HeldItemRenderer.class)
public abstract class HeldItemRendererMixin {
    @Shadow @Final private MinecraftClient client;

    private static final String YACHIYOC_RENDER_HANDS = "renderItem(FLnet/minecraft/client/util/math/MatrixStack;"
            + "Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;"
            + "Lnet/minecraft/client/network/ClientPlayerEntity;I)V";

    @ModifyExpressionValue(method = YACHIYOC_RENDER_HANDS, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;getYaw(F)F"))
    private float yachiyoc$handYaw(float yaw) {
        return ClientSilentRotation.viewYaw(client.player, yaw);
    }

    @ModifyExpressionValue(method = YACHIYOC_RENDER_HANDS, at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/network/ClientPlayerEntity;getPitch(F)F"),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/network/ClientPlayerEntity;getLerpedPitch(F)F")})
    private float yachiyoc$handPitch(float pitch) {
        return ClientSilentRotation.viewPitch(client.player, pitch);
    }

    @ModifyVariable(method = YACHIYOC_RENDER_HANDS, at = @At("STORE"), ordinal = 0)
    private Hand yachiyoc$displayedSwingHand(Hand original) {
        HandView view = HandView.activeFor(client.player);
        return view == null ? original : view.displayedSwingHand(original);
    }

    @ModifyVariable(method = "renderFirstPersonItem", at = @At("HEAD"), argsOnly = true, index = 5)
    private float yachiyoc$adjustSwing(float original, AbstractClientPlayerEntity player, float tickDelta,
                                       float pitch, Hand hand, float swing, ItemStack item) {
        HandView view = HandView.activeFor(player);
        return view == null ? original : view.swingProgress(hand, item, original);
    }

    @ModifyVariable(method = "renderFirstPersonItem", at = @At("HEAD"), argsOnly = true, index = 7)
    private float yachiyoc$skipEquipOffset(float original, AbstractClientPlayerEntity player) {
        HandView view = HandView.activeFor(player);
        return view != null && view.skipSwapping() ? 0.0F : original;
    }

    @Inject(method = "renderFirstPersonItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/util/math/MatrixStack;push()V", shift = At.Shift.AFTER))
    private void yachiyoc$followServerRotation(AbstractClientPlayerEntity player, float tickDelta, float pitch,
                                             Hand hand, float swing, ItemStack item, float equip,
                                             MatrixStack matrices, OrderedRenderCommandQueue queue, int light,
                                             CallbackInfo ci) {
        HandView view = HandView.activeFor(player);
        if (view != null) HandViewRenderer.applyServerRotation(view, client.player, matrices);
    }

    @Inject(method = "renderFirstPersonItem", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/render/item/HeldItemRenderer;renderItem(Lnet/minecraft/entity/LivingEntity;"
                    + "Lnet/minecraft/item/ItemStack;Lnet/minecraft/item/ItemDisplayContext;"
                    + "Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;I)V"),
            require = 2)
    private void yachiyoc$transformHeldItem(AbstractClientPlayerEntity player, float tickDelta, float pitch, Hand hand,
                                           float swing, ItemStack item, float equip, MatrixStack matrices,
                                           OrderedRenderCommandQueue queue, int light, CallbackInfo ci) {
        HandView view = HandView.activeFor(player);
        if (view != null) HandViewRenderer.applyTransform(matrices, view.itemTransform(hand));
        if (hand == Hand.MAIN_HAND) BalloonWrist.captureItem(client, player.getMainArm(), matrices, queue, light);
    }

    @Inject(method = "renderFirstPersonItem", at = {
            @At(value = "INVOKE", target =
                    "Lnet/minecraft/client/render/item/HeldItemRenderer;renderMapInOneHand("
                            + "Lnet/minecraft/client/util/math/MatrixStack;"
                            + "Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;"
                            + "IFLnet/minecraft/util/Arm;FLnet/minecraft/item/ItemStack;)V"),
            @At(value = "INVOKE", target =
                    "Lnet/minecraft/client/render/item/HeldItemRenderer;renderMapInBothHands("
                            + "Lnet/minecraft/client/util/math/MatrixStack;"
                            + "Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;IFFF)V")}, require = 2)
    private void yachiyoc$transformHeldMap(AbstractClientPlayerEntity player, float tickDelta, float pitch, Hand hand,
                                          float swing, ItemStack item, float equip, MatrixStack matrices,
                                          OrderedRenderCommandQueue queue, int light, CallbackInfo ci) {
        HandView view = HandView.activeFor(player);
        if (view != null) HandViewRenderer.applyTransform(matrices, view.itemTransform(hand));
    }

    @Inject(method = "applyEatOrDrinkTransformation", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideEatingAnimation(MatrixStack matrices, float tickDelta, Arm arm, ItemStack item,
                                              PlayerEntity player, CallbackInfo ci) {
        HandView view = HandView.activeFor(player);
        if (view != null && view.disableEating()) ci.cancel();
    }

    @ModifyReturnValue(method = "shouldSkipHandAnimationOnSwap", at = @At("RETURN"))
    private boolean yachiyoc$skipHeldItemSwapping(boolean original) {
        HandView view = HandView.activeFor(client.player);
        return original || (view != null && view.skipSwapping());
    }

    @ModifyExpressionValue(method = "updateHeldItems", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/network/ClientPlayerEntity;getHandEquippingProgress(F)F"))
    private float yachiyoc$useOldEquippingAnimation(float original) {
        HandView view = HandView.activeFor(client.player);
        return view != null && view.oldAnimations(client.player.getMainHandStack()) ? 1.0F : original;
    }
}
