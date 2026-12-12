package dev.yachiyoc.combat;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ai.brain.MemoryModuleType;
import net.minecraft.entity.mob.Angerable;
import net.minecraft.entity.mob.EndermanEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PiglinEntity;
import net.minecraft.entity.mob.SpiderEntity;
import net.minecraft.entity.passive.AbstractNautilusEntity;
import net.minecraft.entity.passive.BeeEntity;
import net.minecraft.entity.passive.DolphinEntity;
import net.minecraft.entity.passive.IronGolemEntity;
import net.minecraft.entity.passive.LlamaEntity;
import net.minecraft.entity.passive.PandaEntity;
import net.minecraft.entity.passive.PolarBearEntity;
import net.minecraft.server.MinecraftServer;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 普通名单里的中立生物只看当前敌对状态，不限制仇恨对象。 */
public final class NeutralMobFilter {
    private volatile UUID localPlayer;
    private volatile Set<UUID> localThreats = Set.of();

    public NeutralMobFilter() {
        ServerTickEvents.END_SERVER_TICK.register(this::updateLocalThreats);
    }

    public void trackLocalPlayer(UUID playerId) {
        if (!Objects.equals(localPlayer, playerId)) {
            localThreats = Set.of();
            localPlayer = playerId;
        }
    }

    // 单人世界额外读取未同步的 AI 状态。玩家 UUID 只用于确定扫描位置。
    private void updateLocalThreats(MinecraftServer server) {
        UUID id = localPlayer;
        if (id == null) return;
        var player = server.getPlayerManager().getPlayer(id);
        if (player == null) {
            localThreats = Set.of();
            return;
        }
        var threats = new HashSet<UUID>();
        // 覆盖光环最大范围 6 格，另留两格给移动和客户端插值。
        for (var mob : player.getEntityWorld().getEntitiesByClass(MobEntity.class,
                player.getBoundingBox().expand(8.0), NeutralMobFilter::isNeutral)) {
            if (isHostile(mob)) threats.add(mob.getUuid());
        }
        localThreats = Set.copyOf(threats);
    }

    public boolean allows(Entity entity) {
        if (!(entity instanceof MobEntity mob) || !isNeutral(mob)) return true;
        return isHostile(mob) || (localPlayer != null && localThreats.contains(mob.getUuid()));
    }

    private static boolean isNeutral(MobEntity mob) {
        // Angerable 包括末影人、僵尸猪灵、狼、蜜蜂、北极熊和铁傀儡。
        return mob instanceof Angerable || mob instanceof SpiderEntity || mob instanceof PiglinEntity
                || mob instanceof DolphinEntity || mob instanceof LlamaEntity || mob instanceof PandaEntity
                || mob instanceof AbstractNautilusEntity;
    }

    private static boolean isHostile(MobEntity mob) {
        if (mob instanceof BeeEntity bee && bee.hasStung()) return false;
        // 联机可直接读同步状态，即使客户端没有 AI 目标，双方也没有造成伤害。
        if (mob instanceof EndermanEntity enderman && (enderman.isAngry() || enderman.isProvoked())) return true;
        if (mob instanceof Angerable angry && angry.hasAngerTime()) return true;
        if (mob instanceof PolarBearEntity bear && bear.isWarning()) return true;
        if (mob instanceof IronGolemEntity golem && golem.getAttackTicksLeft() > 0) return true;
        if (mob.getTarget() != null) return true;
        if (mob instanceof AbstractNautilusEntity && (mob.getBrain().hasMemoryModule(MemoryModuleType.ATTACK_TARGET)
                || mob.getBrain().hasMemoryModule(MemoryModuleType.ANGRY_AT))) return true;
        // 熊猫重写了 isAttacking() 来判断攻击型基因，实际攻击状态仍由近战 AI 写入 MOB_FLAGS。
        if (mob instanceof PandaEntity) {
            return (mob.getDataTracker().get(MobEntity.MOB_FLAGS) & MobEntity.ATTACKING_FLAG) != 0;
        }
        return mob.isAttacking();
    }
}
