package dev.yachiyoc.module.impl.combat;

import dev.yachiyoc.combat.AttackScheduler;
import dev.yachiyoc.combat.GhostHand;
import dev.yachiyoc.module.impl.tools.elytra.AutoElytra;
import dev.yachiyoc.combat.GrimReach;
import dev.yachiyoc.combat.NeutralMobFilter;
import dev.yachiyoc.combat.TargetPriority;
import dev.yachiyoc.combat.TargetSelector;
import dev.yachiyoc.combat.WeaponCategory;
import dev.yachiyoc.combat.WeaponSwitchMode;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.module.setting.Setting;
import dev.yachiyoc.net.ServerMovementState;
import dev.yachiyoc.platform.Debug;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.render.Render3DCallbacks;
import dev.yachiyoc.render.esp.EspMode;
import dev.yachiyoc.render.esp.EspRenderer;
import dev.yachiyoc.render.esp.EspStyle;
import dev.yachiyoc.rotation.ClientSilentRotation;
import dev.yachiyoc.rotation.ManualBlockUse;
import dev.yachiyoc.rotation.RotationChoice;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import dev.yachiyoc.rotation.RotationSource;
import net.minecraft.registry.Registries;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.ShulkerEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.BlockPos;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.Set;

/** Module entrypoint only; target and attack logic lives in combat/. */
public final class Aura extends Module {
    private static final List<String> DEFAULT_TARGETS = List.of(
            "minecraft:player",
            "minecraft:zombie",
            "minecraft:skeleton",
            "minecraft:creeper",
            "minecraft:spider",
            "minecraft:enderman",
            "minecraft:witch",
            "minecraft:slime",
            "minecraft:blaze",
            "minecraft:pillager",
            "minecraft:vindicator",
            "minecraft:ravager");

    private final DoubleSetting range =
            add(new DoubleSetting("aura", "range", 3.0, 1.0, 6.0, 0.1));
    private final RegistryListSetting targets = add(new RegistryListSetting(
            "aura", "targets", RegistryKind.ENTITY_TARGET, DEFAULT_TARGETS));
    private final BoolSetting filterNeutral = add(new BoolSetting("aura", "filter_neutral", true));
    private final NeutralMobFilter neutralMobs = new NeutralMobFilter();
    private final RegistryListSetting priorityTargets = add(new RegistryListSetting(
            "aura", "priority_targets", RegistryKind.ENTITY_TARGET,
            List.of("minecraft:shulker_bullet", "minecraft:fireball")));
    private final BoolSetting throughWalls =
            add(new BoolSetting("aura", "through_walls", false));
    /**
     * Grim 眼高判定：开 = 按它可能假设的三只候选眼（1.62 / 1.27 / 0.4）各算一遍取最优；
     * 关 = 只认真实眼高，瞄准方向和距离门限一起退回单眼口径。
     */
    private final BoolSetting grimEyeHeight =
            add(new BoolSetting("aura", "grim_eye_height", true));
    /** 多目标优先级：离准心最近 / 离自己最近。 */
    private final EnumSetting<TargetPriority> targetPriority =
            add(new EnumSetting<>("aura", "target_priority", TargetPriority.class, TargetPriority.CROSSHAIR));
    private final BoolSetting targetPrediction = add(new BoolSetting("aura", "target_prediction", true));
    /**
     * 出手门限的安全余量（格）：门限按 {@code 范围 - 余量} 判。
     *
     * <p>Grim 量的是"服务端那份几何"，我们量的是本地推算的，永远会有十几厘米的差；
     * 0.15 能吃掉大多数情况（SLM 那边等价于 0.09）。贴着火线打就调大，想多要射程就调小。
     */
    private final DoubleSetting reachMargin =
            add(new DoubleSetting("aura", "reach_margin", 0.15, 0.0, 0.5, 0.01));

    private final BoolSetting espEnabled = add(new BoolSetting("aura", "esp_enabled", true));
    private final EnumSetting<EspMode> espStyle =
            add(new EnumSetting<>("aura", "esp_style", EspMode.class, EspMode.HALO));
    private final BoolSetting espThroughWalls = add(new BoolSetting("aura", "esp_through_walls", true));
    private final DoubleSetting espThickness = add(new DoubleSetting("aura", "esp_thickness", 2.5, 0.5, 6.0, 0.5));
    private final ColorSetting espSonarColor = add(new ColorSetting("aura", "esp_sonar_color", 0xCCFF2A2A));
    private final DoubleSetting espSonarRadius = add(new DoubleSetting("aura", "esp_sonar_radius", 2.0, 0.5, 4.0, 0.1));
    private final DoubleSetting espSonarPeriod = add(new DoubleSetting("aura", "esp_sonar_period", 1.6, 0.8, 3.0, 0.1));
    private final DoubleSetting espSonarSpacing = add(new DoubleSetting("aura", "esp_sonar_spacing", 0.3, 0.1, 1.0, 0.05));
    private final DoubleSetting espSonarSpokes = add(new DoubleSetting("aura", "esp_sonar_spokes", 12.0, 3.0, 24.0, 1.0));
    private final ColorSetting espHaloColor = add(new ColorSetting("aura", "esp_halo_color", 0xD9C9A0FF));
    private final DoubleSetting espHaloAmplitude = add(new DoubleSetting("aura", "esp_halo_amplitude", 0.6, 0.0, 1.0, 0.05));
    private final DoubleSetting espHaloTrail = add(new DoubleSetting("aura", "esp_halo_trail", 5.0, 0.0, 8.0, 1.0));
    private final EspRenderer espRenderer = new EspRenderer();
    private Entity attackTarget;
    private ProjectileEntity justAttackedProjectile;
    private ShulkerEntity cabinGuard;
    private BlockPos guardPosition;

    /** Includes priority targets and the cooldown between swings, independently of ESP. */
    public boolean hasAttackTarget() {
        return enabled() && attackTarget != null;
    }

    public void cabinGuard(ShulkerEntity guard) {
        cabinGuard = guard;
        guardPosition = guard == null ? null : guard.getBlockPos();
    }

    private final EnumSetting<RotationChoice> rotation = add(new EnumSetting<>(
            "aura", "rotation", RotationChoice.class, RotationChoice.FOLLOW));
    /** 0 = 跟随武器冷却；>0 = 固定间隔（毫秒）。 */
    private final DoubleSetting attackDelay =
            add(new DoubleSetting("aura", "attack_delay", 0.0, 0.0, 1000.0, 10.0));
    private final BoolSetting autoSwap =
            add(new BoolSetting("aura", "auto_swap", true));
    /** 自动切换的目标武器种类（同类里按伤害挑最好的那把）。 */
    private final EnumSetting<WeaponCategory> weaponType = add(new EnumSetting<>(
            "aura", "weapon_type", WeaponCategory.class, WeaponCategory.SWORD));
    /** 什么时候切过去。 */
    private final EnumSetting<WeaponSwitchMode> switchMode = add(new EnumSetting<>(
            "aura", "switch_mode", WeaponSwitchMode.class, WeaponSwitchMode.SWAP_BACK));
    /** 快捷栏没有武器时，允许从背包（9..35）换。 */
    private final BoolSetting swapInventory =
            add(new BoolSetting("aura", "swap_inventory", true));
    /** 按“要用的那把武器”的攻速算冷却，而不是按手上拿的东西（静默切刀时手里是镐子）。 */
    private final BoolSetting weaponCooldown =
            add(new BoolSetting("aura", "weapon_cooldown", true));
    /** 吃东西 / 喝药 / 举盾时不打，并且把手换回去。 */
    private final BoolSetting pauseEating =
            add(new BoolSetting("aura", "pause_eating", true));
    /** 切锤：下落途中把锤换到手上打重击（打完换回原武器）。 */
    private final BoolSetting maceSwap =
            add(new BoolSetting("aura", "mace_swap", false));
    /** 掉落多少格才切锤；0 = 只要有锤就每一刀都切。 */
    private final DoubleSetting maceFall =
            add(new DoubleSetting("aura", "mace_fall", 1.5, 0.0, 30.0, 0.5));
    /** 伪造下落（服务端会以为你在高处掉下来）——只建议单人 / 无反作弊服。 */
    private final BoolSetting maceSpoof =
            add(new BoolSetting("aura", "mace_spoof", false));
    /** 切锤固定用静默换手，不受“切换模式”影响。 */
    private final BoolSetting maceSilent =
            add(new BoolSetting("aura", "mace_silent", true));
    /** 伪造的下落格数。 */
    private final DoubleSetting maceSpoofHeight =
            add(new DoubleSetting("aura", "mace_spoof_height", 25.0, 3.0, 100.0, 1.0));

    public Aura() {
        super("aura", ModuleCategory.COMBAT, true);
        group("targeting", range, targets, filterNeutral, priorityTargets, targetPriority, targetPrediction,
                throughWalls, grimEyeHeight, reachMargin);
        group("attack", rotation, attackDelay, pauseEating);
        group("weapons", autoSwap, weaponType, switchMode, swapInventory, weaponCooldown);
        group("mace", maceSwap, maceFall, maceSpoof, maceSilent, maceSpoofHeight);
        group("visuals", espEnabled, espStyle, espThroughWalls, espThickness, espSonarColor, espSonarRadius,
                espSonarPeriod, espSonarSpacing, espSonarSpokes, espHaloColor, espHaloAmplitude, espHaloTrail);

        targets.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.targets.description"));
        rotation.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.rotation.description"));
        grimEyeHeight.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.grim_eye_height.description"));
        attackDelay.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.attack_delay.description"));
        autoSwap.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.auto_swap.description"));
        weaponType.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.weapon_type.description"));
        switchMode.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.switch_mode.description"));
        swapInventory.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.swap_inventory.description"));
        weaponCooldown.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.weapon_cooldown.description"));
        pauseEating.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.pause_eating.description"));
        maceSwap.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.mace_swap.description"));
        maceFall.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.mace_fall.description"));
        maceSpoof.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.mace_spoof.description"));
        maceSilent.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.mace_silent.description"));
        maceSpoofHeight.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.mace_spoof_height.description"));
        weaponType.visibleWhen(autoSwap::get);
        switchMode.visibleWhen(autoSwap::get);
        swapInventory.visibleWhen(autoSwap::get);
        weaponCooldown.visibleWhen(() -> autoSwap.get() && attackDelay.get() <= 0.0);
        maceSwap.visibleWhen(autoSwap::get);
        maceFall.visibleWhen(() -> autoSwap.get() && maceSwap.get() && !maceSpoof.get());
        maceSpoof.visibleWhen(() -> autoSwap.get() && maceSwap.get());
        maceSilent.visibleWhen(() -> autoSwap.get() && maceSwap.get());
        maceSpoofHeight.visibleWhen(() -> autoSwap.get() && maceSwap.get() && maceSpoof.get());
        maceSpoofHeight.description(() -> net.minecraft.text.Text.translatable(
                "setting.yachiyoc.aura.mace_spoof_height.description"));
        for (Setting<?> setting : List.of(filterNeutral, priorityTargets, targetPrediction, espEnabled, espStyle, espThroughWalls,
                espThickness, espSonarRadius, espSonarPeriod, espSonarSpacing, espSonarSpokes, espHaloAmplitude)) {
            setting.description(() -> Text.translatable(setting.translationKey() + ".description"));
        }
        espStyle.visibleWhen(espEnabled::get);
        espThroughWalls.visibleWhen(espEnabled::get);
        espThickness.visibleWhen(espEnabled::get);
        for (Setting<?> setting : List.of(espSonarColor, espSonarRadius, espSonarPeriod, espSonarSpacing, espSonarSpokes)) {
            setting.visibleWhen(() -> espEnabled.get() && espStyle.get() == EspMode.SONAR);
        }
        espHaloColor.visibleWhen(() -> espEnabled.get() && espStyle.get() != EspMode.SONAR);
        espHaloAmplitude.visibleWhen(() -> espEnabled.get() && espStyle.get() == EspMode.HALO);
        espHaloTrail.visibleWhen(() -> espEnabled.get() && espStyle.get() == EspMode.HALO);
        RotationManager.register(RotationSource.AURA, this::tick);
        // The callback also handles fade-out and config loads that skip onEnable().
        Render3DCallbacks.register(this::renderEsp);
    }

    @Override
    public void onDisable() {
        attackTarget = null;
        justAttackedProjectile = null;
        neutralMobs.trackLocalPlayer(null);
        RotationManager.release(RotationSource.AURA);
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (player != null) {
            // 只“申请收刀”：静默切刀的那把刀由 GhostHand 在 tick 末尾自己点回背包，
            // 这里不能 forget()，否则刀就永远留在手上了。
            GhostHand.release(player);
        }
    }

    /**
     * 两份候选瞄准里取"距离更大的"那份 —— 门限要按最坏情况算。
     *
     * <p>任一份打不进箱子（{@code null}）就用另一份；两份都打不进才返回 {@code null}。
     */
    private static GrimReach.Aim worse(GrimReach.Aim a, GrimReach.Aim b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.distance() >= b.distance() ? a : b;
    }

    /**
     * 把「服务端已知位置」的箱子并进来。
     *
     * <p>Grim 量距离用的是它手里的目标位置（{@code getPossibleHitboxCombined()}，覆盖旧位置→新位置）；
     * 客户端屏幕上的位置比服务端新或旧都有可能。两边不一致时就会出现"我们算 2.9、Grim 算 3.4"——
     * 并集之后我们的口径至少不会比它小，就不会放行它要报的刀。
     */
    private static Box serverAwareBox(Box box, Entity target) {
        Vec3d tracked = target.getTrackedPosition().getPos();
        if (tracked == null) {
            return box;
        }
        Vec3d delta = tracked.subtract(target.getEntityPos());
        double lengthSquared = delta.lengthSquared();
        if (lengthSquared < 1.0E-6D || lengthSquared > 4.0D) {
            // 位置一致，或者是传送级别的差（含"未知位置 = ZERO"）：不并，免得把方向带歪
            return box;
        }
        return box.union(box.offset(delta));
    }

    private void renderEsp() {
        if (!espEnabled.get() || !hasAttackTarget()) {
            espRenderer.fadeOut();
            return;
        }
        var style = new EspStyle(espSonarColor.argb(), espHaloColor.argb(),
                espThickness.get().floatValue(), espSonarRadius.get().floatValue(), espSonarPeriod.get().floatValue(),
                espSonarSpacing.get().floatValue(), (int) Math.round(espSonarSpokes.get()),
                espHaloAmplitude.get().floatValue(), (int) Math.round(espHaloTrail.get()));
        espRenderer.renderTarget(attackTarget, espStyle.get(), style, espThroughWalls.get());
    }

    private void tick(MinecraftClient client) {
        neutralMobs.trackLocalPlayer(enabled() && filterNeutral.get() && client.getServer() != null
                && client.player != null ? client.player.getUuid() : null);
        // 注意：这里刻意不检查 currentScreen —— 开着背包/箱子/聊天/ClickGUI 时也要继续打。
        // 只在世界被暂停（单机暂停菜单、/tick freeze）时停手，否则请求会一直堆在集成服务端那边。
        if (!enabled() || client.player == null || client.world == null
                || client.interactionManager == null || !client.world.getTickManager().shouldTick()) {
            return;
        }
        ClientPlayerEntity player = client.player;
        aimAndAttack(client, player);
    }

    private RotationMode priorityRotation() {
        RotationMode mode = RotationManager.resolve(rotation.get());
        // Priority targets always require a turn, even when regular attacks have rotation off.
        return mode == RotationMode.NONE ? RotationMode.CLIENT_SILENT : mode;
    }

    private Entity priorityTarget(ClientPlayerEntity player, List<Entity> nearby, ProjectileEntity retry) {
        if (priorityTargets.count() == 0) return null;
        boolean clientSilent = priorityRotation() == RotationMode.CLIENT_SILENT;
        var filter = TargetSelector.Filter.priority(clientSilent ? clientReach(player) : range.get(),
                Set.copyOf(priorityTargets.selected()), !clientSilent && grimEyeHeight.get());
        return TargetSelector.findBest(player, nearby, filter, retry);
    }

    private double clientReach(ClientPlayerEntity player) {
        return Math.min(range.get(), player.getEntityInteractionRange());
    }

    private static boolean expeditionUsingHand() {
        var modules = dev.yachiyoc.YachiyoC.modules();
        return modules != null && modules.byId("auto_elytra") instanceof AutoElytra ship && ship.needsHand();
    }

    // 延迟动作在下一次 Aura.tick 之前执行，补给接管主手时也要取消已排队的普通攻击。
    private boolean canFinishAttack(MinecraftClient client, ClientPlayerEntity player, Entity target) {
        if (ManualBlockUse.requested()) return false;
        if (!enabled() || client.player != player || client.world != target.getEntityWorld() || expeditionUsingHand()) return false;
        if (filterNeutral.get() && !neutralMobs.allows(target)) return false;
        return priorityTargets.count() == 0 || priorityTarget(player, TargetSelector.nearby(player, range.get()), null) == null;
    }

    /** No weapon, cooldown, visibility or ordinary target gates. Only attack after the winning turn. */
    private void attackPriority(MinecraftClient client, ClientPlayerEntity player, Entity target) {
        RotationMode mode = priorityRotation();
        boolean deferred = !RotationManager.isImmediateLegacy(mode, player);
        RotationManager.InputAim aim = (keys, viewYaw) ->
                clientAngles(player, target, clientReach(player), true, keys, viewYaw);
        float[] angles;
        if (deferred) {
            angles = aim.resolve(PlayerInput.DEFAULT, player.getYaw());
        } else {
            Vec3d direction = GrimReach.directionFor(player.getEyePos(), target.getBoundingBox(), range.get());
            angles = RotationManager.anglesTo(direction.x, direction.y, direction.z);
        }
        boolean accepted = angles != null && RotationManager.run(RotationSource.AURA, mode, angles[0], angles[1], aim, () -> {
            if (!enabled() || client.player != player || target.getEntityWorld() != client.world
                    || !target.isAlive() || priorityRotation() != mode
                    || !priorityTargets.contains(Registries.ENTITY_TYPE.getId(target.getType()).toString())) return;
            // A correction or sudden turn can invalidate the prediction. Re-aim on the next request.
            if (deferred && !lookIntersects(player, target)) return;
            if (!AttackScheduler.attackNow(client, player, target)) return;
            if (target instanceof ProjectileEntity projectile) justAttackedProjectile = projectile;
        });
        attackTarget = accepted ? target : null;
        if (!accepted) logGate("priority target %s waiting for rotation", target.getType());
    }

    private void aimAndAttack(MinecraftClient client, ClientPlayerEntity player) {
        if (RotationManager.blocked(RotationSource.AURA)) {
            attackTarget = null;
            justAttackedProjectile = null;
            return;
        }
        List<Entity> nearby = TargetSelector.nearby(player, range.get());
        Entity priority = priorityTarget(player, nearby, justAttackedProjectile);
        justAttackedProjectile = null;
        if (priority != null) {
            attackPriority(client, player, priority);
            return;
        }
        if (expeditionUsingHand()) {
            RotationManager.release(RotationSource.AURA);
            GhostHand.release(player);
            attackTarget = null;
            return;
        }
        RotationMode rotationMode = RotationManager.resolve(rotation.get());
        if (ManualBlockUse.blocksNewTurn(rotationMode, player)) {
            attackTarget = null;
            return;
        }
        boolean swap = autoSwap.get();
        WeaponSwitchMode mode = switchMode.get();
        if (pauseEating.get() && isConsuming(player)) {
            // 吃 / 喝（只认消耗品）：暂停普通攻击 —— 不锁定目标、不转头、不出手，
            // 也不动玩家的手（这里刻意不 release：快捷栏换手的收尾会把选中格拨回去，
            // 那样会把正在吃的食物换掉，等于打断进食）。
            RotationManager.release(RotationSource.AURA);
            attackTarget = null;
            logGate("paused (eating)");
            return;
        }
        boolean clientSilent = rotationMode == RotationMode.CLIENT_SILENT
                || RotationManager.usesAirborneSync(rotationMode, player);
        boolean multipleEyes = !clientSilent && grimEyeHeight.get();
        // 避免普通目标在射程余量内一直抢占更近、可以实际命中的目标。
        double selectionRange = clientSilent
                ? Math.min(clientReach(player), range.get() - reachMargin.get()) : range.get();
        Entity target;
        if (cabinGuard != null) {
            var filter = new TargetSelector.Filter(selectionRange, Set.of("minecraft:shulker"), false,
                    multipleEyes, targetPriority.get(), entity -> entity == cabinGuard);
            target = cabinGuard.getBlockPos().equals(guardPosition)
                    ? TargetSelector.findBest(player, nearby, filter) : null;
        } else {
            target = TargetSelector.findBest(player, nearby,
                    new TargetSelector.Filter(selectionRange, Set.copyOf(targets.selected()),
                            throughWalls.get(), multipleEyes, targetPriority.get(),
                            entity -> !filterNeutral.get() || neutralMobs.allows(entity)));
        }
        if (target == null) {
            RotationManager.release(RotationSource.AURA);
            attackTarget = null;
            logNearestDistances(client, player, multipleEyes, selectionRange);
            // 没有目标了才把手切回去（“攻击后切回”模式的语义：范围里还有人就一直拿着刀）
            if (swap) {
                GhostHand.release(player);
            }
            return;
        }
        // 渲染层画的就是这一个（换目标时框会直接跟过去）
        attackTarget = target;
        Debug.logThrottled("aura", 2000L, "target %s %s (range %.2f)",
                target.getType(), TargetSelector.describeDistances(player, target), selectionRange);
        // 切锤：满足条件时这一 tick 用锤，否则用配置的武器种类
        WeaponCategory category = maceMode(player) ? WeaponCategory.MACE : weaponType.get();
        // 切锤固定走静默换手（换上去 → 打 → 同一 tick 换回），不受“切换模式”影响
        boolean silentMace = category == WeaponCategory.MACE && maceSilent.get();
        if (swap && mode == WeaponSwitchMode.SWAP_BACK && !silentMace) {
            // 不管冷却好没好，只要范围内还有目标就一直拿着武器
            GhostHand.hold(player, category, swapInventory.get(), true);
        }

        double delay = attackDelay.get();
        if (!cooldownReady(player, delay)) return;

        boolean deferredAttack = clientSilent || rotationMode == RotationMode.SILENT_MOVEMENT
                || rotationMode == RotationMode.DELAY_MOVEMENT;
        RotationManager.InputAim aim = clientSilent
                ? (keys, viewYaw) -> clientAngles(player, target, selectionRange, false, keys, viewYaw) : null;
        float[] angles = aim != null
                ? aim.resolve(PlayerInput.DEFAULT, player.getYaw())
                : predictedAngles(player, target, deferredAttack, multipleEyes);
        if (angles == null) return;
        RotationManager.run(RotationSource.AURA, rotationMode, angles[0], angles[1], aim, () -> {
            if ((deferredAttack || rotationMode == RotationMode.MOVEMENT_POST)
                    && (RotationManager.resolve(rotation.get()) != rotationMode || !canFinishAttack(client, player, target))) {
                return;
            }
            if (clientSilent && !stillAimedAt(player, target)) {
                logGate("wait — aim changed before attack, target=%s eye=%.3f yaw=%.1f pitch=%.1f",
                        target.getType(), TargetSelector.reach(player.getEyePos(), target), player.getYaw(), player.getPitch());
                return;
            }
            try {
                // 客户端静默交给原版移动同步，其他模式保留原来的发包时序。
                if (!clientSilent && rotationMode != RotationMode.NONE) RotationManager.snapAim(player, angles[0], angles[1]);
                if (!swap) {
                    AttackScheduler.attack(client, player, target, delay);
                    return;
                }
                if (silentMace) {
                    attackSilent(client, player, target, category);
                    return;
                }
                switch (mode) {
                    case SILENT -> attackSilent(client, player, target, category);
                    case PER_ATTACK -> {
                        // 每次攻击切换：只负责切过去，之后不管换回原快捷栏
                        GhostHand.hold(player, category, swapInventory.get(), false);
                        applyMaceSpoof(player, category);
                        AttackScheduler.attackNow(client, player, target);
                    }
                    case SWAP_BACK -> {
                        applyMaceSpoof(player, category);
                        AttackScheduler.attackNow(client, player, target);
                    }
                }
            } finally {
                if (!clientSilent && rotationMode != RotationMode.NONE) RotationManager.snapAfterAttack(player, angles[0], angles[1]);
            }
        });
    }

    /** 在采样按键时重新求解这一刻的朝向。每次试算都从相同的眼位、速度和原始按键开始。 */
    private float[] clientAngles(ClientPlayerEntity player, Entity target, double reach, boolean priority,
                                 PlayerInput keys, float viewYaw) {
        if (!target.isAlive() || target.getEntityWorld() != player.getEntityWorld()) return null;
        Box box = GrimReach.aimBox(target, targetPrediction.get());
        if (player.isGliding()) {
            Vec3d dir = TargetSelector.glidingDirection(player.getEyePos(), player.getVelocity(),
                    player.getFinalGravity(), box, reach);
            return dir == null ? null : RotationManager.anglesTo(dir.x, dir.y, dir.z);
        }
        Vec3d base = GrimReach.nextEye(player);
        Vec3d eye = base;
        float speed = ClientSilentRotation.inputSpeed(player, keys);
        for (int step = 0; ; step++) {
            Vec3d dir = priority ? GrimReach.directionFor(eye, box, reach) : GrimReach.clientDirection(eye, box, reach);
            if (dir == null) {
                logGate("wait — target=%s predicted eye distance=%.3f (limit %.3f)",
                        target.getType(), Math.sqrt(box.squaredMagnitude(eye)), reach);
                return null;
            }
            float[] angles = RotationManager.anglesTo(dir.x, dir.y, dir.z);
            if (speed == 0) return angles;
            double radius = Math.min(box.getLengthX(), box.getLengthZ()) * 0.25;
            double distance = box.getCenter().subtract(eye).horizontalLength();
            float allowance = (float) Math.toDegrees(Math.atan2(radius, distance));
            float aligned = ClientSilentRotation.alignYaw(viewYaw, angles[0], allowance);
            if (!Double.isNaN(GrimReach.entry(eye, GrimReach.look(aligned, angles[1]), box, reach))) {
                angles[0] = aligned;
            }
            if (step == 3) return angles;
            Vec3d next = base.add(ClientSilentRotation.inputAcceleration(player, keys, viewYaw, angles[0], speed));
            if (eye.squaredDistanceTo(next) < 1.0E-8) return angles;
            eye = next;
        }
    }

    /** 其余旋转模式沿用原有的距离预测和眼高设置。 */
    private float[] predictedAngles(ClientPlayerEntity player, Entity target, boolean deferredAttack, boolean multipleEyes) {
        Vec3d feet = deferredAttack ? player.getEntityPos().add(player.getVelocity()) : player.getEntityPos();
        boolean predict = targetPrediction.get();
        Box box = target.getBoundingBox();
        if (predict && deferredAttack) box = box.offset(target.getVelocity());
        Box boxNow = predict ? serverAwareBox(box, target) : box;
        double[] eyes = multipleEyes ? GrimReach.GRIM_EYES : new double[]{player.getEyeHeight(player.getPose())};
        GrimReach.Aim aim = GrimReach.bestAim(feet, boxNow, range.get(), eyes);
        if (predict) aim = worse(aim, GrimReach.bestAim(feet, boxNow.offset(target.getVelocity()), range.get(), eyes));
        if (aim == null) {
            logGate(multipleEyes ? "wait — 三只候选眼都打不进箱子" : "wait — 真实眼打不进箱子");
            return null;
        }
        float[] angles = RotationManager.anglesTo(aim.dir().x, aim.dir().y, aim.dir().z);
        if (!(aim.distance() <= range.get() - reachMargin.get())) {
            logGate("wait — grimReach=%.3f (limit %.3f, eye=%.2f, eyes=%s, yaw=%.1f pitch=%.1f, deferred=%s)",
                    aim.distance(), range.get() - reachMargin.get(), aim.eyeHeight(), multipleEyes ? "grim" : "single",
                    angles[0], angles[1], deferredAttack);
            return null;
        }
        return angles;
    }

    /** Movement or the target may have changed since the turn was requested. */
    private boolean stillAimedAt(ClientPlayerEntity player, Entity target) {
        if (!target.isAlive() || (!throughWalls.get() && !player.canSee(target))) return false;
        return lookIntersects(player, target);
    }

    private boolean lookIntersects(ClientPlayerEntity player, Entity target) {
        return !Double.isNaN(GrimReach.entry(player.getEyePos(), player.getRotationVec(1.0F),
                target.getBoundingBox(), clientReach(player)));
    }

    /**
     * 没选到目标时，把“最近的生物三个口径的距离”打出来（只在 {@code --debug aura true} 时）。
     *
     * <p>{@code eye} = 真实眼睛(脚+1.62) → 箱子最近点；{@code bestEye} = 候选眼高里最近的；
     * {@code boxes} = 两个碰撞箱之间。哪个数超过 {@code 范围}，就是哪个口径在卡我们。
     */
    private void logNearestDistances(MinecraftClient client, ClientPlayerEntity player,
                                     boolean multipleEyes, double selectionRange) {
        if (!Debug.enabled("aura") || client.world == null) {
            return;
        }
        Entity nearest = null;
        double best = Double.MAX_VALUE;
        for (Entity entity : client.world.getEntities()) {
            if (entity == player || entity.isRemoved()
                    || !(entity instanceof net.minecraft.entity.LivingEntity living)
                    || living.isDead() || living.getHealth() <= 0.0F) {
                continue;
            }
            double distance = TargetSelector.nearest(player, entity, multipleEyes);
            if (distance < best) {
                best = distance;
                nearest = entity;
            }
        }
        if (nearest != null) {
            Debug.logThrottled("aura", 2000L, "no target — nearest %s %s (range %.2f)",
                    nearest.getType(), TargetSelector.describeDistances(player, nearest), selectionRange);
        }
    }

    /**
     * 这一 tick 要不要切锤。
     *
     * <p>条件：开了切锤、有锤可用、<b>不是滑翔状态</b>（原版滑翔时没有重击加成），
     * 并且服务端视角的下落距离够 {@code 切锤下落高度}（默认 0 = 每一刀都切）。
     * 开了伪造下落之后不再看真实下落。
     */
    private boolean maceMode(ClientPlayerEntity player) {
        if (!maceSwap.get() || player.isGliding()) {
            return false;
        }
        if (!maceSpoof.get() && ServerMovementState.fallDistance() < maceFall.get()) {
            return false;
        }
        return !GhostHand.findWeaponStack(player, WeaponCategory.MACE, swapInventory.get()).isEmpty();
    }

    /** 伪造下落：真正出手前给服务端塞一段假的掉落位移（锤子重击用）。 */
    private void applyMaceSpoof(ClientPlayerEntity player, WeaponCategory category) {
        if (category != WeaponCategory.MACE || !maceSpoof.get()) {
            return;
        }
        ServerMovementState.spoofFall(player, maceSpoofHeight.get());
    }

    /**
     * 出手冷却判定。
     *
     * <p>默认按<b>要用的那把武器</b>的 {@code ATTACK_SPEED} 算（{@code 按武器冷却} 开关，默认开）：
     * 静默切刀时手里拿的是镐子、真正出手的是背包里换进来的刀，按手上物品算会让节奏跟着镐子走
     * —— 刀比镐子快就白白少打，比镐子慢就一刀一刀等。
     *
     * <p>`攻击延迟` 大于 0 时永远走固定间隔，这个开关不起作用（UI 里也会隐藏）。
     */
    private boolean cooldownReady(ClientPlayerEntity player, double delay) {
        boolean weaponMode = weaponCooldown.get() && autoSwap.get() && delay <= 0.0;
        ItemStack weapon = weaponMode
                ? GhostHand.findWeaponStack(player, weaponType.get(), swapInventory.get())
                : ItemStack.EMPTY;
        boolean ready = weaponMode
                ? AttackScheduler.canAttack(player, delay, weapon)
                : AttackScheduler.canAttack(player, delay);
        if (!ready) {
            logGate("wait — weapon=%s speed=%s progress=%s using=%s delay=%s sinceLastHit=%sms age=%s",
                    weapon.isEmpty() ? "<none>" : weapon.getItem(),
                    weapon.isEmpty() ? 0.0D : AttackScheduler.attackSpeedOf(player, weapon),
                    player.getAttackCooldownProgress(0.5F),
                    player.isUsingItem(), delay,
                    AttackScheduler.millisSinceLastAttack(), player.age);
        }
        return ready;
    }

    /**
     * 为什么这一 tick 没出手（2 秒一条，只在 {@code --debug} 打开时写）。
     * 排查“光环不开刀”时先看这里。
     */
    private void logGate(String format, Object... args) {
        Debug.logThrottled("aura", 2000L, format, args);
    }

    /** 正在吃 / 喝：只认消耗品，举盾、拉弓、长矛蓄力不算。 */
    private static boolean isConsuming(ClientPlayerEntity player) {
        return player.isUsingItem() && player.getActiveItem().contains(DataComponentTypes.CONSUMABLE);
    }

    /**
     * 静默出手。
     *
     * <p>和 SLM 的 {@code Attack#attackWithSettings} 一致：
     * <pre>
     * Runnable restore = GhostHand.swapInSilent(...);   // 点一下，把背包里的刀换进手
     * AttackScheduler.attackNow(...);                   // 立刻出手（冷却已在换手前判过）
     * if (restore != null) restore.run();               // 同一个 tick 点回去
     * </pre>
     * 点击在本地是预测生效的，所以“刀在手上”只存在于这一个 tick 的中间态，一帧都渲染不到；
     * 服务端按包序处理，先应用换手再收攻击，那一刀用的就是刀。
     *
     * <p>冷却在换手<b>之前</b>判（进到这里之前 {@link #cooldownReady} 已经按要用的那把武器算过）：
     * 换进来的刀会改 {@code ATTACK_SPEED} 属性，换完再判一次就变成“刀拿在手上等 cd”。
     */
    private void attackSilent(MinecraftClient client, ClientPlayerEntity player, Entity target,
                              WeaponCategory category) {
        int hotbar = GhostHand.findHotbarSlot(player, category);
        if (hotbar >= 0) {
            // 快捷栏本来就有这把武器：只给服务端发切手包，本地手持完全不动
            applyMaceSpoof(player, category);
            AttackScheduler.attackSilent(client, player, target, hotbar);
            return;
        }
        Runnable restore = swapInventory.get() && !GhostHand.silentBusy(player)
                ? GhostHand.swapInSilent(player, category)
                : null;
        if (restore == null) {
            // 背包里没有这一类武器（或上一轮换手还没收干净）：就用现在的手打
            applyMaceSpoof(player, category);
            AttackScheduler.attackNow(client, player, target);
            return;
        }
        try {
            applyMaceSpoof(player, category);
            AttackScheduler.attackNow(client, player, target);
        } finally {
            // 打没打中都要换回去：换手这件事不能留在手上过 tick
            restore.run();
        }
    }
}
