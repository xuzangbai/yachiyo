package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.mob.ShulkerEntity;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import net.minecraft.util.hit.HitResult;
import java.util.*;

/** Runs the existing Aura module against a cabin guard and restores the player's selection afterward. */
final class ShipGuard {
    private static final List<String> SHULKER = List.of("minecraft:shulker");
    private final MinecraftClient mc;
    private final Module aura;
    private final RegistryListSetting targets;
    private final DoubleSetting range, margin;
    private List<String> savedTargets;
    private boolean enabledHere;
    private ShulkerEntity target;
    private BlockPos stance, guardPosition;
    private final Set<BlockPos> tried = new HashSet<>();
    private int stalled, stalledPath;
    private double bestDistance;
    private float health;

    ShipGuard(MinecraftClient mc) {
        this.mc = mc;
        aura = YachiyoC.modules().byId("aura");
        targets = (RegistryListSetting)aura.settings().stream().filter(s -> s.id().equals("targets")).findFirst().orElseThrow();
        range = (DoubleSetting)aura.settings().stream().filter(s -> s.id().equals("range")).findFirst().orElseThrow();
        margin = (DoubleSetting)aura.settings().stream().filter(s -> s.id().equals("reach_margin")).findFirst().orElseThrow();
    }

    void release() {
        if (savedTargets != null) {
            if (enabledHere) aura.setEnabled(false);
            if (targets.selected().equals(SHULKER)) targets.set(new ArrayList<>(savedTargets));
        }
        savedTargets = null; target = null; stance = null; tried.clear();
    }

    boolean engage(AutoElytra owner, ShipActions actions, BlockPos cabin, boolean openingReady) {
        var guards = mc.world.getEntitiesByClass(ShulkerEntity.class,new Box(cabin).expand(3.5,2.5,3.5),ShulkerEntity::isAlive);
        if (target == null || !target.isAlive()) {
            if (guards.isEmpty()) { if (savedTargets != null) actions.stopWalking(); release(); return false; }
            target = guards.stream().min(Comparator.comparingDouble(e -> e.squaredDistanceTo(cabin.toCenterPos()))).orElseThrow();
            guardPosition = null;
        }
        if (!target.getBlockPos().equals(guardPosition)) {
            guardPosition = target.getBlockPos();
            health = target.getHealth(); stalled = 0; stance = null; tried.clear();
            if (!guardPosition.isWithinDistance(cabin,32)) { owner.fail("guard_unreachable"); return true; }
        }
        if (savedTargets == null) {
            savedTargets = List.copyOf(targets.selected()); enabledHere = !aura.enabled();
            targets.set(new ArrayList<>(SHULKER));
            if (enabledHere) aura.setEnabled(true);
        }
        double reach = Math.max(0.5, Math.min(mc.player.getEntityInteractionRange(),range.get())-margin.get()-0.05);
        if (target.getHealth() < health) { stalled = 0; tried.clear(); }
        health = target.getHealth();
        boolean inRange = target.getBoundingBox().squaredMagnitude(mc.player.getEyePos()) <= reach*reach;
        if (inRange && mc.player.canSee(target) && ++stalled < 60) {
            actions.stopWalking();
            int sword = actions.find(s -> s.isIn(ItemTags.SWORDS));
            if (sword>=0 && !mc.player.getMainHandStack().isIn(ItemTags.SWORDS)) actions.equip(sword);
            return true;
        }
        if (!openingReady) return false;
        if (stance == null || !goodStance(stance,reach) || mc.player.getBlockPos().equals(stance) || stalledPath>70) {
            if (stance != null) tried.add(stance);
            stance = null;
            double best = Double.MAX_VALUE;
            for (BlockPos p : BlockPos.iterate(guardPosition.add(-3,-3,-3),guardPosition.add(3,3,3))) {
                double distance = p.getSquaredDistance(mc.player.getBlockPos());
                if (distance>=best || tried.contains(p) || p.equals(mc.player.getBlockPos()) || !goodStance(p,reach)) continue;
                best = distance; stance = p.toImmutable();
            }
            if (stance == null) { owner.fail("guard_unreachable"); return true; }
            bestDistance = Double.MAX_VALUE; stalledPath = 0; stalled = 0;
        }
        double distance = mc.player.getEntityPos().distanceTo(stance.toBottomCenterPos());
        if (distance < bestDistance-0.2) { bestDistance = distance; stalledPath = 0; }
        else stalledPath++;
        actions.walkInCabin(stance);
        return true;
    }

    private boolean goodStance(BlockPos at,double reach) {
        if (!mc.world.isAir(at) || !mc.world.isAir(at.up()) || !mc.world.getBlockState(at.down()).isSideSolidFullSquare(mc.world,at.down(),Direction.UP)) return false;
        if (target.getBoundingBox().intersects(new Box(at))) return false;
        Vec3d eye = at.toBottomCenterPos().add(0,mc.player.getStandingEyeHeight(),0);
        return target.getBoundingBox().squaredMagnitude(eye)<=reach*reach &&
                mc.world.raycast(new RaycastContext(eye,target.getEyePos(),RaycastContext.ShapeType.COLLIDER,
                        RaycastContext.FluidHandling.NONE,mc.player)).getType()==HitResult.Type.MISS;
    }
}
