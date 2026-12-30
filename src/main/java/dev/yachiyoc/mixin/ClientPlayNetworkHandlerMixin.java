package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.hud.HudManager;
import dev.yachiyoc.item.AirPlacement;
import dev.yachiyoc.item.HotbarSwitchController;
import net.minecraft.network.packet.s2c.play.UpdateSelectedSlotS2CPacket;
import dev.yachiyoc.module.impl.combat.PacketMine;
import dev.yachiyoc.module.impl.movement.ElytraControl;
import dev.yachiyoc.module.impl.tools.AutoFill;
import dev.yachiyoc.module.impl.tools.elytra.AutoElytra;
import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import dev.yachiyoc.rotation.RotationManager;
import net.minecraft.network.packet.s2c.play.PlayerActionResponseS2CPacket;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.s2c.play.BlockUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkDeltaUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.entity.mob.ShulkerEntity;
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket;
import net.minecraft.network.packet.s2c.play.ScreenHandlerSlotUpdateS2CPacket;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 容器 revision 快同步（端口自 SLM 的 {@code InvDesyncFix#fastAsyncUpdateRevision}）。
 *
 * <p>{@code ClickSlotC2SPacket} 会带上客户端容器的 {@code revision}，服务端按它校验；
 * 一但客户端本地预测把 revision 推得比服务端"超前"（鬼手连续换手时很常见），
 * 后续点击就会被服务端整条丢掉 —— 表现就是"换上去的武器再也换不回来"。
 *
 * <p>SLM 的做法是在每个格子更新包到达后直接把 handler 的 revision 覆盖成服务端给的值；
 * 这里照做：syncId 0（玩家自己的背包）走 {@code playerScreenHandler}，其它走当前打开的容器。
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class ClientPlayNetworkHandlerMixin {
    @Inject(method = "onUpdateSelectedSlot", at = @At("TAIL"))
    private void yachiyoc$serverSelection(UpdateSelectedSlotS2CPacket packet, CallbackInfo ci) {
        HotbarSwitchController.observe(((ClientPlayNetworkHandler)(Object)this).getConnection(), packet.slot());
    }

    // Let vanilla apply absolute or relative corrections to the user's current view.
    @Inject(method = {"onPlayerPositionLook", "onPlayerRotation"}, at = @At(value = "INVOKE", target =
            "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/network/PacketApplyBatcher;)V",
            shift = At.Shift.AFTER))
    private void yachiyoc$releaseCamera(CallbackInfo ci) {
        RotationManager.reset();
    }

    @Inject(method = "onPlayerPositionLook", at = @At("RETURN"))
    private void yachiyoc$acceptGliderPosition(CallbackInfo ci) {
        ElytraControl.acceptServerPosition(MinecraftClient.getInstance());
    }

    private static AutoElytra yachiyoc$expedition() {
        var modules = YachiyoC.modules();
        return modules != null && modules.byId("auto_elytra") instanceof AutoElytra e && e.enabled() ? e : null;
    }

    @Inject(method = "onEntityDamage", at = @At("TAIL"))
    private void yachiyoc$expeditionDamage(EntityDamageS2CPacket packet, CallbackInfo ci) {
        var client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null || packet.entityId() != client.player.getId()) return;
        var expedition = yachiyoc$expedition();
        if (expedition != null && packet.createDamageSource(client.world).getAttacker() instanceof ShulkerEntity guard)
            expedition.attackedBy(guard);
    }

    @Inject(method = "onPlayerActionResponse", at = @At("TAIL"))
    private void yachiyoc$ackAction(PlayerActionResponseS2CPacket packet, CallbackInfo ci) {
        PacketMine mine = PacketMine.active();
        if (mine != null) mine.onActionResponse(packet.sequence());
        var e = yachiyoc$expedition();
        if (e != null) e.acknowledged(packet.sequence());
        SchematicPrinter.acknowledge(packet.sequence());
        AirPlacement.acknowledge(packet.sequence());
        HudManager.onActionResponse(packet.sequence());
    }

    @Inject(method = "onBlockUpdate", at = @At("TAIL"))
    private void yachiyoc$onBlockUpdate(BlockUpdateS2CPacket packet, CallbackInfo ci) {
        PacketMine mine = PacketMine.active();
        if (mine != null) mine.onServerBlockUpdate(packet.getPos(), packet.getState());
        var e = yachiyoc$expedition();
        if (e != null) e.block(packet.getPos(),packet.getState());
    }

    @Inject(method = "onChunkDeltaUpdate", at = @At("TAIL"))
    private void yachiyoc$onChunkDeltaUpdate(ChunkDeltaUpdateS2CPacket packet, CallbackInfo ci) {
        PacketMine mine = PacketMine.active();
        if (mine != null) packet.visitUpdates(mine::onServerBlockUpdate);
        var e = yachiyoc$expedition();
        if (e != null) packet.visitUpdates(e::block);
    }

    @Inject(method = "onScreenHandlerSlotUpdate", at = @At("TAIL"))
    private void yachiyoc$syncRevision(ScreenHandlerSlotUpdateS2CPacket packet, CallbackInfo ci) {
        yachiyoc$applyRevision(packet.getSyncId(), packet.getRevision());
    }

    // Intercept after vanilla's packet-thread check, before setScreen releases the mouse.
    @WrapWithCondition(method = "onOpenScreen", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/gui/screen/ingame/HandledScreens;open(Lnet/minecraft/screen/ScreenHandlerType;Lnet/minecraft/client/MinecraftClient;ILnet/minecraft/text/Text;)V"))
    private boolean yachiyoc$showContainer(ScreenHandlerType<?> type, MinecraftClient client, int syncId, Text title) {
        var expedition = yachiyoc$expedition();
        if (expedition != null && expedition.openShipChest(type,syncId)) return false;
        var modules = YachiyoC.modules();
        return modules == null || !(modules.byId("auto_fill") instanceof AutoFill fill)
                || !fill.trySilentOpen(client, type, syncId, title);
    }

    @Inject(method = "onInventory", at = @At("TAIL"))
    private void yachiyoc$syncRevisionFromInventory(InventoryS2CPacket packet, CallbackInfo ci) {
        yachiyoc$applyRevision(packet.syncId(), packet.revision());
        var e = yachiyoc$expedition();
        if (e != null) e.contents(packet.syncId());
        var modules = YachiyoC.modules();
        if (modules != null && modules.byId("auto_fill") instanceof AutoFill fill) {
            fill.inventory(packet);
        }
    }

    private static void yachiyoc$applyRevision(int syncId, int revision) {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (player == null) {
            return;
        }
        ScreenHandler handler = syncId == 0 ? player.playerScreenHandler : player.currentScreenHandler;
        if (handler == null || handler.syncId != syncId) {
            return;
        }
        if (handler instanceof ScreenHandlerAccessor accessor
                && accessor.yachiyoc$getRevision() != revision) {
            accessor.yachiyoc$setRevision(revision);
        }
    }
}
