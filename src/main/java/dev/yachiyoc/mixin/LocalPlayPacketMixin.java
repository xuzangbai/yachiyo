package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.network.PacketApplyBatcher$Entry")
abstract class LocalPlayPacketMixin {
    @WrapOperation(method = "apply", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/packet/Packet;apply(Lnet/minecraft/network/listener/PacketListener;)V"))
    private <T extends PacketListener> void yachiyoc$receive(Packet<T> packet, T listener, Operation<Void> original) {
        FakeAdmin.receive(packet, listener, () -> original.call(packet, listener));
    }
}
