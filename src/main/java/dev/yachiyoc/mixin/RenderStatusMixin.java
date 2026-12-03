package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.PlayerEffects;
import dev.yachiyoc.module.impl.render.HudEffects;
import dev.yachiyoc.module.impl.render.NameTags;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.EntityStatuses;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
abstract class RenderStatusMixin {
    @Inject(method = "onEntityDamage", at = @At("TAIL"))
    private void yachiyoc$damageHitmarker(EntityDamageS2CPacket packet, CallbackInfo ci) {
        var client = MinecraftClient.getInstance();
        var marker = RenderModule.active("hitmarker", HudEffects.Hitmarker.class);
        var kills = RenderModule.active("kill_effects", PlayerEffects.class);
        if (marker == null && kills == null || client.player == null || client.world == null
                || packet.createDamageSource(client.world).getAttacker() != client.player) return;
        if (marker != null) marker.hit();
        if (kills != null && client.world.getEntityById(packet.entityId()) instanceof PlayerEntity player) kills.recordHit(player);
    }

    @Inject(method = "onEntityStatus", at = @At("TAIL"))
    private void yachiyoc$renderPlayerEffect(EntityStatusS2CPacket packet, CallbackInfo ci) {
        String id = switch (packet.getStatus()) {
            case EntityStatuses.USE_TOTEM_OF_UNDYING -> "pop_chams";
            case EntityStatuses.PLAY_DEATH_SOUND_OR_ADD_PROJECTILE_HIT_PARTICLES -> "kill_effects";
            default -> null;
        };
        if (id == null) return;
        var effect = RenderModule.active(id, PlayerEffects.class);
        var nameTags = RenderModule.active("nametags", NameTags.class);
        var client = MinecraftClient.getInstance();
        if (effect == null && nameTags == null || client.world == null
                || !(packet.getEntity(client.world) instanceof PlayerEntity player)) return;
        if (effect != null) effect.addEffect(client, player);
        if (nameTags == null) return;
        if (packet.getStatus() == EntityStatuses.USE_TOTEM_OF_UNDYING) nameTags.recordTotem(player);
        else nameTags.clearTotems(player);
    }
}
