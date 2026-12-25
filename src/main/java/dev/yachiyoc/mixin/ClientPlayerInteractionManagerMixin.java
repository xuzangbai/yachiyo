package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.yachiyoc.item.HotbarSwitchController;
import dev.yachiyoc.module.impl.combat.PacketMine;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    // Defer only the routine tick sync. An actual attack or use still syncs the live hand first.
    @WrapWithCondition(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerInteractionManager;syncSelectedSlot()V"))
    private boolean yachiyoc$syncIdleHand(ClientPlayerInteractionManager manager) {
        return !HotbarSwitchController.deferTickSync(manager);
    }

    @Inject(method = "interactBlock", at = @At("HEAD"))
    private void yachiyoc$restoreHandForPlacement(ClientPlayerEntity player, Hand hand, BlockHitResult hit,
                                                  CallbackInfoReturnable<ActionResult> cir) {
        if (hand != Hand.MAIN_HAND) return;
        PacketMine mine = PacketMine.active();
        if (mine != null && !dev.yachiyoc.module.impl.tools.FakeAdmin.isLocalManager(this)) {
            mine.beforeBlockUse();
        }
    }

    @Inject(method = "sendSequencedPacket", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$localPrediction(net.minecraft.client.world.ClientWorld world,
            net.minecraft.client.network.SequencedPacketCreator factory, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (dev.yachiyoc.module.impl.tools.FakeAdmin.isLocalManager(this)) {
            factory.predict(0);
            ci.cancel();
        }
    }
    @Inject(method = "attackBlock", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$startPacketMine(BlockPos pos, Direction side, CallbackInfoReturnable<Boolean> cir) {
        PacketMine mine = PacketMine.active();
        if (mine != null && !dev.yachiyoc.module.impl.tools.FakeAdmin.isLocalManager(this) && mine.onStartBreakingBlock(pos, side)) {
            cir.setReturnValue(false);
        }
    }
}
