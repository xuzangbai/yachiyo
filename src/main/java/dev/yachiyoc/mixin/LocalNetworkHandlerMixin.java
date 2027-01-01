package dev.yachiyoc.mixin;

import com.mojang.brigadier.CommandDispatcher;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import dev.yachiyoc.net.ServerMovementState;
import net.minecraft.client.network.ClientCommandSource;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkDataS2CPacket;
import net.minecraft.network.packet.s2c.play.UnloadChunkS2CPacket;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayNetworkHandler.class)
abstract class LocalNetworkHandlerMixin {
    @com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation(method = {"onPlayerPositionLook","onPlayerRotation"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/ClientConnection;send(Lnet/minecraft/network/packet/Packet;)V"))
    private void yachiyoc$acknowledgeServerPosition(net.minecraft.network.ClientConnection connection,
            net.minecraft.network.packet.Packet<?> reply, com.llamalad7.mixinextras.injector.wrapoperation.Operation<Void> send) {
        FakeAdmin.serverReply(reply, () -> {
            send.call(connection, reply);
            // Vanilla replies directly on the connection, bypassing ClientCommonNetworkHandler.sendPacket.
            if (reply instanceof PlayerMoveC2SPacket move) ServerMovementState.onCorrection(move);
        });
    }
    @Inject(method = "getCommandDispatcher", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$localTree(CallbackInfoReturnable<CommandDispatcher<ClientCommandSource>> ci) {
        var s = FakeAdmin.local();
        if (s != null) ci.setReturnValue(s.dispatcher());
    }

    @Inject(method = "sendChatCommand", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$command(String command, CallbackInfo ci) {
        var s = FakeAdmin.local();
        if (s != null) { ci.cancel(); s.execute(command); }
    }

    @Inject(method = "sendChatMessage", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$localChat(String message, CallbackInfo ci) {
        var s = FakeAdmin.local();
        if (s != null) { ci.cancel(); s.say(Text.translatable("chat.type.text", s.actor.getName(), Text.literal(message))); }
    }

    @Inject(method = "onChunkData", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/network/PacketApplyBatcher;)V", shift = At.Shift.AFTER))
    private void yachiyoc$beforeChunk(ChunkDataS2CPacket packet, CallbackInfo ci) {
        var s = FakeAdmin.session(((ClientPlayNetworkHandler)(Object)this).getWorld());
        if (s != null) s.changes.beforeReload(packet.getChunkX(), packet.getChunkZ());
    }
    @Inject(method = "onChunkData", at = @At("TAIL"))
    private void yachiyoc$chunk(ChunkDataS2CPacket packet, CallbackInfo ci) {
        var s = FakeAdmin.session(((ClientPlayNetworkHandler)(Object)this).getWorld());
        if (s != null) s.loadChunk(packet.getChunkX(), packet.getChunkZ());
    }
    @Inject(method = "onUnloadChunk", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/network/PacketApplyBatcher;)V", shift = At.Shift.AFTER))
    private void yachiyoc$unload(UnloadChunkS2CPacket packet, CallbackInfo ci) {
        var s = FakeAdmin.session(((ClientPlayNetworkHandler)(Object)this).getWorld());
        if (s != null) s.unloadChunk(packet.pos().x, packet.pos().z);
    }
    @Inject(method = "onBlockEntityUpdate", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/network/PacketApplyBatcher;)V", shift = At.Shift.AFTER))
    private void yachiyoc$blockEntity(BlockEntityUpdateS2CPacket packet, CallbackInfo ci) {
        var s = FakeAdmin.session(((ClientPlayNetworkHandler)(Object)this).getWorld());
        if (s != null) s.changes.serverBlock(packet.getPos());
    }
}
