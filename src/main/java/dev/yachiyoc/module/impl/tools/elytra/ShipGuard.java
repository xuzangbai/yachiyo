package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.combat.GhostHand;
import dev.yachiyoc.module.impl.combat.Aura;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationSource;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.mob.ShulkerEntity;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.*;
import java.util.*;

/** Temporarily limit Aura to the guard without changing the player's target settings. */
final class ShipGuard {
    private final MinecraftClient mc;
    private final Aura aura;
    private final DoubleSetting range, margin;
    private boolean enabledHere;
    private ShulkerEntity target;
    private BlockPos guardPosition;
    private final Set<UUID> ignored = new HashSet<>();
    private ShulkerEntity attacker;
    private BlockPos attackPosition;
    private int stalled;
    private float health;

    ShipGuard(MinecraftClient mc) {
        this.mc = mc;
        aura = (Aura)YachiyoC.modules().byId("aura");
        range = (DoubleSetting)aura.settings().stream().filter(s -> s.id().equals("range")).findFirst().orElseThrow();
        margin = (DoubleSetting)aura.settings().stream().filter(s -> s.id().equals("reach_margin")).findFirst().orElseThrow();
    }

    boolean combatBusy() {
        return RotationManager.blocked(RotationSource.AUTO_ELYTRA) || GhostHand.silentBusy(mc.player)
                || (RotationManager.ahead(RotationSource.AURA, RotationSource.AUTO_ELYTRA) && aura.hasAttackTarget());
    }

    void release() {
        if (target != null) aura.cabinGuard(null);
        if (enabledHere) aura.setEnabled(false);
        enabledHere = false;
        target = null;
    }

    void reset() {
        release();
        ignored.clear();
        attacker = null;
    }

    void attackedBy(ShulkerEntity guard) {
        attacker = guard;
        attackPosition = guard.getBlockPos();
    }

    boolean engage(ShipActions actions, BlockPos cabin) {
        // A teleport ends the encounter even if the new position is still in the room.
        if (target != null && !target.getBlockPos().equals(guardPosition)) {
            ignored.add(target.getUuid());
            release();
        }
        if (attacker != null && (!attacker.isAlive() || !attacker.getBlockPos().equals(attackPosition))) attacker = null;
        double reach = Math.max(0.5, Math.min(mc.player.getEntityInteractionRange(),range.get())-margin.get()-0.05);
        ShulkerEntity nearby = attacker != null && reachable(attacker,reach) ? attacker :
                mc.world.getEntitiesByClass(ShulkerEntity.class,new Box(cabin),g ->
                        g.getBlockPos().equals(cabin) && !ignored.contains(g.getUuid()) && reachable(g,reach))
                        .stream().findFirst().orElse(null);
        if (nearby == null) { release(); return false; }
        if (nearby != target) {
            release();
            target = nearby;
            guardPosition = target.getBlockPos();
            health = target.getHealth();
            stalled = 0;
            aura.cabinGuard(target);
            enabledHere = !aura.enabled();
            if (enabledHere) aura.setEnabled(true);
        }
        if (target.getHealth() < health) stalled = 0;
        health = target.getHealth();
        if (++stalled >= 60) {
            ignored.add(target.getUuid());
            if (attacker == target) attacker = null;
            release();
            return false;
        }
        actions.stopWalking();
        int sword = actions.find(s -> s.isIn(ItemTags.SWORDS));
        if (sword>=0 && !mc.player.getMainHandStack().isIn(ItemTags.SWORDS)) actions.equip(sword);
        return true;
    }

    private boolean reachable(ShulkerEntity guard,double reach) {
        return guard.isAlive() && guard.getBoundingBox().squaredMagnitude(mc.player.getEyePos()) <= reach*reach
                && mc.player.canSee(guard);
    }
}
