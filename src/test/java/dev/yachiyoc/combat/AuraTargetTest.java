package dev.yachiyoc.combat;

import com.mojang.authlib.GameProfile;
import dev.yachiyoc.module.impl.combat.Aura;
import dev.yachiyoc.rotation.GlideMotion;
import dev.yachiyoc.module.impl.tools.structure.StructureFixtures;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LazyEntityReference;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.passive.PandaEntity;
import net.minecraft.network.packet.c2s.common.SyncedClientOptions;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.level.ServerWorldProperties;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class AuraTargetTest {
    public static void main(String[] args) throws Exception {
        var loader = new Knot(EnvType.CLIENT).init(new String[]{"--gameDir", "."});
        loader.loadClass(AuraTargetTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws Exception {
        if (!AuraTargetTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        // Verify both on-foot and mounted rotation hooks against the mapped 1.21.11 client.
        Class.forName("net.minecraft.client.network.ClientPlayerEntity", false, AuraTargetTest.class.getClassLoader());
        StructureFixtures.withWorld(AuraTargetTest::checkTargets);
    }

    private static void checkTargets(ServerWorld world) {
        var player = new ServerPlayerEntity(world.getServer(), world,
                new GameProfile(UUID.randomUUID(), "Tester"), SyncedClientOptions.createDefault());
        player.setPosition(0, 64, 0);
        player.setYaw(0);
        player.setPitch(0);
        checkClientAim(world, player.getEyePos());
        checkMovingAim(world, player);
        var aura = new Aura();
        var settings = aura.settings();
        var switchMode = settings.stream().filter(s -> s.id().equals("switch_mode")).findFirst().orElseThrow();
        assert switchMode.get() == WeaponSwitchMode.SWAP_BACK;
        switchMode.fromJson(new com.google.gson.JsonPrimitive("SILENT"));
        assert switchMode.get() == WeaponSwitchMode.SILENT : "Preserve a saved weapon switch mode";
        switchMode.reset();
        assert switchMode.get() == WeaponSwitchMode.SWAP_BACK;
        var prediction = (BoolSetting) settings.stream().filter(s -> s.id().equals("target_prediction"))
                .findFirst().orElseThrow();
        assert prediction.get() && prediction.group().equals("targeting") && prediction.isVisible();
        prediction.set(false);
        var disabled = prediction.toJson();
        prediction.reset();
        assert prediction.get();
        prediction.fromJson(disabled);
        assert !prediction.get() : "Saved prediction choice must survive a reload";
        assert settings.stream().anyMatch(s -> s.id().equals("filter_neutral") && Boolean.TRUE.equals(s.get()));
        var list = (RegistryListSetting) settings.stream().filter(s -> s.id().equals("priority_targets"))
                .findFirst().orElseThrow();
        assert Set.copyOf(list.selected()).equals(Set.of("minecraft:fireball", "minecraft:shulker_bullet"));
        var priority = TargetSelector.Filter.priority(3, Set.copyOf(list.selected()), true);
        var fireball = EntityType.FIREBALL.create(world, SpawnReason.COMMAND);
        var bullet = EntityType.SHULKER_BULLET.create(world, SpawnReason.COMMAND);
        var zombie = EntityType.ZOMBIE.create(world, SpawnReason.COMMAND);
        assert fireball.canHit() && bullet.canHit();
        fireball.setPosition(0, 65.2, 3.5);
        bullet.setPosition(2, 65.5, 0);
        zombie.setPosition(0, 64, 1);
        assert TargetSelector.findBest(player, List.of(zombie, fireball, bullet), priority) == bullet;
        assert TargetSelector.findBest(player, List.of(bullet, fireball, zombie), priority) == bullet;
        assert TargetSelector.findBest(player, List.of(bullet, fireball, zombie), priority, bullet) == fireball
                : "Aim at the other projectile while the first attack is pending";
        assert TargetSelector.findBest(player, List.of(bullet, zombie), priority, bullet) == bullet
                : "A lone projectile stays ahead of ordinary targets";
        var eye = player.getEyePos();
        var box = bullet.getBoundingBox();
        Vec3d velocity = new Vec3d(.65, -.5, .85);
        var aim = TargetSelector.glidingDirection(eye, velocity, .08, box, 3);
        assert aim != null;
        var moved = eye.add(GlideMotion.step(velocity, aim, .08));
        assert !Double.isNaN(GrimReach.entry(moved, aim, box, 3)) : "glide and aim must use the same look";
        assert TargetSelector.glidingDirection(eye, new Vec3d(-1.8,-1.2,0), .08, box, 3) == null;
        bullet.setPosition(4, 65.5, 0);
        assert TargetSelector.findBest(player, List.of(bullet), priority, bullet) == null;
        assert TargetSelector.glidingDirection(eye, Vec3d.ZERO, .08, bullet.getBoundingBox(), 3) == null;
        assert TargetSelector.findBest(player, List.of(bullet, fireball, zombie), priority) == fireball
                : "Fireball hitbox touches the range boundary";
        fireball.discard();
        assert TargetSelector.findBest(player, List.of(bullet, fireball, zombie), priority) == null;
        list.clear();
        var empty = list.toJson();
        list.reset();
        assert list.count() == 2;
        list.fromJson(empty);
        assert list.count() == 0;

        var neutral = new NeutralMobFilter();
        var spider = EntityType.SPIDER.create(world, SpawnReason.COMMAND);
        spider.setPosition(1.2, 64, 0);
        var ids = Set.of("minecraft:zombie", "minecraft:spider");
        var nearest = new TargetSelector.Filter(3, ids, true, true, TargetPriority.NEAREST, neutral::allows);
        var crosshair = new TargetSelector.Filter(3, ids, true, true, TargetPriority.CROSSHAIR, nearest.allowed());
        var candidates = List.of(zombie, spider);
        assert TargetSelector.findBest(player, candidates, nearest) == zombie;
        spider.setTarget(zombie);
        assert TargetSelector.findBest(player, candidates, nearest) == spider;
        spider.setTarget(player);
        assert TargetSelector.findBest(player, candidates, nearest) == spider;
        assert TargetSelector.findBest(player, candidates, crosshair) == zombie;
        spider.setTarget(null);
        assert TargetSelector.findBest(player, candidates, nearest) == zombie;
        spider.setAttacking(true);
        assert TargetSelector.findBest(player, candidates, nearest) == spider;
        spider.setAttacking(false);
        var override = TargetSelector.Filter.priority(3, Set.of("minecraft:spider", "minecraft:player"), false);
        assert TargetSelector.findBest(player, List.of(player, spider), override) == spider;
        spider.setHealth(0);
        assert TargetSelector.findBest(player, List.of(player, spider), override) == null;

        // 模拟联机。只同步原版实体数据，副本既没有 AI 目标，也没有受到过伤害。
        var enderman = EntityType.ENDERMAN.create(world, SpawnReason.COMMAND);
        var copy = EntityType.ENDERMAN.create(world, SpawnReason.COMMAND);
        assert !neutral.allows(copy);
        enderman.setTarget(zombie);
        syncFlags(enderman, copy);
        assert copy.isAngry() && neutral.allows(copy);
        enderman.setTarget(null);
        syncFlags(enderman, copy);
        assert !neutral.allows(copy);
        enderman.setProvoked();
        syncFlags(enderman, copy);
        assert neutral.allows(copy);

        var wolf = EntityType.WOLF.create(world, SpawnReason.COMMAND);
        assert !neutral.allows(wolf);
        wolf.setAngerDuration(100);
        assert neutral.allows(wolf);
        wolf.setAngryAt(LazyEntityReference.of(zombie));
        assert neutral.allows(wolf);
        var bee = EntityType.BEE.create(world, SpawnReason.COMMAND);
        bee.setAngerDuration(100);
        assert neutral.allows(bee);
        ((ServerWorldProperties) world.getLevelProperties()).setTime(world.getTime() + 101);
        assert !neutral.allows(bee) && !neutral.allows(wolf);

        for (var type : List.of(EntityType.PIGLIN, EntityType.ZOMBIFIED_PIGLIN, EntityType.WOLF,
                EntityType.SPIDER, EntityType.CAVE_SPIDER, EntityType.DOLPHIN, EntityType.IRON_GOLEM,
                EntityType.POLAR_BEAR, EntityType.PANDA)) {
            var mob = type.create(world, SpawnReason.COMMAND);
            var mirror = type.create(world, SpawnReason.COMMAND);
            if (mob instanceof PandaEntity panda) {
                panda.setMainGene(PandaEntity.Gene.AGGRESSIVE);
                assert panda.isAttacking() && !neutral.allows(panda) : "Gene alone is not aggression";
            }
            assert !neutral.allows(mirror) : type;
            mob.setAttacking(true);
            syncFlags(mob, mirror);
            assert neutral.allows(mirror) : type;
            mob.setAttacking(false);
            syncFlags(mob, mirror);
            assert !neutral.allows(mirror) : type;
        }
        assert neutral.allows(EntityType.PIGLIN_BRUTE.create(world, SpawnReason.COMMAND));
        var golem = EntityType.IRON_GOLEM.create(world, SpawnReason.COMMAND);
        player.onDamaged(world.getDamageSources().mobAttack(golem));
        golem.onDamaged(world.getDamageSources().playerAttack(player));
        assert !neutral.allows(golem) : "Recent damage alone must not keep a calm mob selected";
        System.out.println("Aura priority and neutral mob checks passed");
    }

    private static void checkMovingAim(ServerWorld world, ServerPlayerEntity player) {
        var bullet = EntityType.SHULKER_BULLET.create(world, SpawnReason.COMMAND);
        var eye = player.getEyePos();
        boolean grounded = player.isOnGround();
        var velocity = player.getVelocity();
        player.setOnGround(true);
        player.setVelocity(0, -.0784, .118);
        var predicted = GrimReach.nextEye(player);
        assert predicted.equals(eye.add(0, 0, .118));
        // A ground step includes input acceleration in addition to the previous velocity.
        Vec3d moved = eye.add(0, 0, .216);
        bullet.setPosition(.68, player.getY() - 1.38, .35);
        var below = bullet.getBoundingBox();
        var stale = GrimReach.directionFor(eye, below, 3);
        assert Double.isNaN(GrimReach.entry(moved, stale, below, 3));
        var fixed = GrimReach.directionFor(predicted, GrimReach.nextBox(bullet), 3);
        assert !Double.isNaN(GrimReach.entry(moved, fixed, below, 3)) : "Aim below the player before moving";

        bullet.setPosition(-.88, player.getY() + 1.3, 1.89);
        bullet.setVelocity(.32, 0, 0);
        var current = GrimReach.aimBox(bullet, false);
        assert current.equals(bullet.getBoundingBox());
        var crossing = GrimReach.directionFor(predicted, GrimReach.aimBox(bullet, true), 3);
        var next = bullet.getBoundingBox().offset(bullet.getVelocity());
        var direct = GrimReach.directionFor(predicted, current, 3);
        assert !Double.isNaN(GrimReach.entry(moved, direct, current, 3));
        assert Double.isNaN(GrimReach.entry(moved, direct, next, 3)) : "Prediction off must not lead the projectile";
        assert !Double.isNaN(GrimReach.entry(moved, crossing, next, 3)) : "Lead a crossing projectile";
        assert Double.isNaN(GrimReach.entry(moved, crossing, next.offset(-.64, 0, 0), 3))
                : "An unexpected reversal invalidates the scheduled turn";
        player.setOnGround(false);
        assert GrimReach.nextEye(player).equals(eye.add(player.getVelocity()));
        player.setVelocity(velocity);
        player.setOnGround(grounded);

        var mob = EntityType.ZOMBIE.create(world, SpawnReason.COMMAND);
        mob.setPosition(0, 64, 2);
        mob.setLastPositionAndAngles(mob.getEntityPos(), 0, 0);
        mob.getInterpolator().refreshPositionAndAngles(new Vec3d(.6, 64, 2), 0, 0);
        assert GrimReach.aimBox(mob, false).equals(mob.getBoundingBox());
        var expected = GrimReach.aimBox(mob, true);
        mob.getInterpolator().tick();
        assert expected.getCenter().squaredDistanceTo(mob.getBoundingBox().getCenter()) < 1e-8;
        mob.getInterpolator().clear();
        mob.setVelocity(.6, 0, 0);
        assert GrimReach.nextBox(mob).equals(mob.getBoundingBox()) : "Do not lead a stopped mob";
    }

    private static void checkClientAim(ServerWorld world, Vec3d eye) {
        var zombie = EntityType.ZOMBIE.create(world, SpawnReason.COMMAND);
        var chicken = EntityType.CHICKEN.create(world, SpawnReason.COMMAND);
        zombie.setPosition(0, 64, 1.3);
        chicken.setPosition(0, 64, 0.48);
        for (var target : List.of(zombie, chicken)) {
            var basic = GrimReach.clientDirection(eye, target, 3);
            assert basic != null;
            target.setVelocity(0.25, 0, 0);
            var dir = GrimReach.clientDirection(eye, target, 3);
            assert basic.equals(dir) : "Residual knockback must not move a stationary target";
            assert !Double.isNaN(GrimReach.entry(eye, dir, target.getBoundingBox(), 3));
            assert Double.isNaN(GrimReach.entry(eye, dir, target.getBoundingBox().offset(2, 0, 0), 3))
                    : "Recheck the actual box if the target moves away during the turn";
        }

        // Only the near corner is reachable. Aiming at the center misses at this distance.
        zombie.setPosition(2.4, 64, 2.4);
        var box = zombie.getBoundingBox();
        assert Double.isNaN(GrimReach.entry(eye, box.getCenter().subtract(eye).normalize(), box, 3));
        var dir = GrimReach.clientDirection(eye, zombie, 3);
        assert dir != null && !Double.isNaN(GrimReach.entry(eye, dir, box, 3));
        assert GrimReach.clientDirection(eye, zombie, 2.85) == null : "Respect the reach margin";
        assert GrimReach.clientDirection(box.getCenter(), zombie, 3).lengthSquared() > 0;
    }

    private static void syncFlags(MobEntity source, MobEntity mirror) {
        var updates = source.getDataTracker().getDirtyEntries();
        assert updates != null;
        mirror.getDataTracker().writeUpdatedEntries(updates);
        assert mirror.getTarget() == null && mirror.getRecentDamageSource() == null;
    }
}
