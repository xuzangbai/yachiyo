package dev.yachiyoc.module.impl.combat;

import dev.yachiyoc.combat.PacketMineTools;
import dev.yachiyoc.mixin.ClientPlayerInteractionManagerAccessor;
import dev.yachiyoc.mixin.ClientWorldAccessor;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.net.PacketOrderManager;
import dev.yachiyoc.render.Render;
import dev.yachiyoc.render.Render3DCallbacks;
import dev.yachiyoc.render.RenderApi;
import dev.yachiyoc.render.ShapeMode;
import dev.yachiyoc.rotation.RotationChoice;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import dev.yachiyoc.rotation.RotationSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PendingUpdateManager;
import net.minecraft.client.network.SequencedPacketCreator;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.function.Consumer;

public final class PacketMine extends Module {
    private static final String ID = "packet_mine_plus";
    private static final long BLOCK_BREAK_COOLDOWN_MS = 300;
    private static final long CONFIRM_TIMEOUT_MS = 1_250;
    private static final long LOOK_TIMEOUT_MS = 2_000;
    private static final long NANOS_PER_TICK = 50_000_000L;
    private static final int MAX_RETRY_TICKS = 200;
    private static final long SECONDARY_PAUSE_NANOS = NANOS_PER_TICK;
    private static PacketMine instance;
    private final MinecraftClient mc = MinecraftClient.getInstance();

    private final BoolSetting usingPause = add(new BoolSetting(ID, "using_pause", true));
    private final BoolSetting onlyMain = add(new BoolSetting(ID, "only_main", true));
    private final BoolSetting switchReset = add(new BoolSetting(ID, "switch_reset", true));
    private final BoolSetting preferAnchor = add(new BoolSetting(ID, "prefer_anchor", true));
    private final BoolSetting preferWeb = add(new BoolSetting(ID, "prefer_web", true));
    private final BoolSetting farCancel = add(new BoolSetting(ID, "far_cancel", true));
    private final BoolSetting swing = add(new BoolSetting(ID, "swing", true));
    private final BoolSetting instantMine = add(new BoolSetting(ID, "instant_mine", false));
    private final BoolSetting grim = add(new BoolSetting(ID, "fast_bypass", true));
    private final BoolSetting doubleBreak = add(new BoolSetting(ID, "double_break", false));
    private final BoolSetting rotate = add(new BoolSetting(ID, "rotate", false));
    private final EnumSetting<RotationChoice> rotation =
            add(new EnumSetting<>(ID, "rotation", RotationChoice.class, RotationChoice.FOLLOW));
    private final BoolSetting renderProgress = add(new BoolSetting(ID, "render_progress", true));
    private final BoolSetting clientSwitch = add(new BoolSetting(ID, "client_switch", true));
    private final DoubleSetting range = add(new DoubleSetting(ID, "range", 6, 0, 12, 1));
    private final DoubleSetting instantDelay = add(new DoubleSetting(ID, "instant_delay", 0, 0, 1000, 1));
    private final DoubleSetting switchTime = add(new DoubleSetting(ID, "switch_time", 100, 0, 1000, 1));
    private final DoubleSetting mineDelay = add(new DoubleSetting(ID, "mine_delay", 300, 0, 1000, 1));
    private final DoubleSetting packetDelay = add(new DoubleSetting(ID, "packet_delay", 0, 0, 1000, 1));
    private final DoubleSetting mineDamage = add(new DoubleSetting(ID, "damage", 1, 0.6, 2, 0.01));
    private final DoubleSetting animationExp = add(new DoubleSetting(ID, "animation_exponent", 3, 0, 10, 0.1));
    private final EnumSetting<MineSwitchMode> autoSwitch =
            add(new EnumSetting<>(ID, "auto_switch", MineSwitchMode.class, MineSwitchMode.Silent));
    private final EnumSetting<SwingMode> attackSwing =
            add(new EnumSetting<>(ID, "attack_swing", SwingMode.class, SwingMode.Packet));
    private final EnumSetting<HandMode> handMode =
            add(new EnumSetting<>(ID, "hand_mode", HandMode.class, HandMode.MainHand));
    private final EnumSetting<ShapeMode> shapeMode =
            add(new EnumSetting<>(ID, "shape_mode", ShapeMode.class, ShapeMode.BOTH));
    private final ColorSetting targetColor = add(new ColorSetting(ID, "target_color", 0xFF8C8EFF));
    private final ColorSetting secondColor = add(new ColorSetting(ID, "second_color", 0xFF8C8EFF));
    private final ColorSetting sideStartColor = add(new ColorSetting(ID, "side_start", 0x328C8EFF));
    private final ColorSetting sideEndColor = add(new ColorSetting(ID, "side_end", 0x328C8EFF));
    private final ColorSetting lineStartColor = add(new ColorSetting(ID, "line_start", 0xFF8C8EFF));
    private final ColorSetting lineEndColor = add(new ColorSetting(ID, "line_end", 0xFF8C8EFF));
    private final ColorSetting secondSideStartColor = add(new ColorSetting(ID, "second_side_start", 0x328C8EFF));
    private final ColorSetting secondSideEndColor = add(new ColorSetting(ID, "second_side_end", 0x328C8EFF));
    private final ColorSetting secondLineStartColor = add(new ColorSetting(ID, "second_line_start", 0xFF8C8EFF));
    private final ColorSetting secondLineEndColor = add(new ColorSetting(ID, "second_line_end", 0xFF8C8EFF));

    public BlockPos anchorTarget;
    public BlockPos webTarget;

    public BlockPos selfClickPos;
    public int publicProgress;
    public boolean completed;
    public BlockPos targetPos, secondPos;
    private float progress;
    private float secondProgress;
    private ClientWorld miningWorld;
    private long secondTickNanos;
    private long secondFinishNanos;
    private long startNanos;
    private long attemptId;
    private float fastestDelta;
    private boolean started;
    private boolean expedition;
    private BreakConfirmation pendingBreak;
    private Direction startSide;
    private boolean extraCandidate;
    private boolean extraPrepared;
    private boolean extraRejected;
    private boolean secondaryPending, secondaryFinishing;
    private Direction secondSide;
    private long recoveryStartedNanos;
    private long toolReadyNanos;
    private boolean reusableStart;
    private BlockState confirmedRefill;
    private boolean secondToolHeld;
    private int toolSlot = -1;
    private int primaryHeldSlot = -1;
    private int extraHeldSlot = -1;
    private ItemStack miningTool = ItemStack.EMPTY;
    private int serverSlot = -1;
    private int switchedSlot = -1;
    private int oldSlot = -1;
    private final Timer timer = new Timer();
    private final Timer mineTimer = new Timer();
    private final Timer stateTimer = new Timer();
    private boolean hasSwitch;
    private boolean changedClientSlot;

    public PacketMine() {
        super(ID, ModuleCategory.COMBAT);
        instance = this;
        onlyMain.visibleWhen(usingPause::get);
        packetDelay.visibleWhen(doubleBreak::get);
        grim.description(() -> Text.translatable(grim.translationKey() + ".description"));
        rotation.visibleWhen(rotate::get);
        preferAnchor.description(() -> Text.translatable(preferAnchor.translationKey() + ".description"));
        preferWeb.description(() -> Text.translatable(preferWeb.translationKey() + ".description"));
        group("visuals", animationExp, renderProgress, targetColor, secondColor, shapeMode,
                sideStartColor, sideEndColor, lineStartColor, lineEndColor,
                secondSideStartColor, secondSideEndColor, secondLineStartColor, secondLineEndColor);
        reset();
        RotationManager.register(RotationSource.PACKET_MINE, client -> {
            if (ready() && !expedition) tickMining();
        });
        Render3DCallbacks.register(this::renderMining);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
    }

    public static PacketMine active() {
        return instance != null && instance.ready() ? instance : null;
    }

    private boolean ready() {
        return enabled() && mc.world != null && mc.player != null && mc.getNetworkHandler() != null;
    }

    @Override
    public void onEnable() {
        reset();
    }

    @Override
    public void onDisable() {
        RotationManager.release(RotationSource.PACKET_MINE);
        if (mc.player != null && mc.world == miningWorld && mc.getNetworkHandler() != null) abortPrimary();
        reset();
    }

    public void onSelectedSlot(int slot) {
        serverSlot = slot;
        if (hasSwitch && slot != switchedSlot) hasSwitch = false;
    }

    public boolean deferPlacementRepeat() {
        // Ignore held-key repeats against the occupied spot. Fresh clicks still work.
        return instantMine.get() && (confirmedRefill != null || pendingBreak != null && !stateTimer.passedMs(150))
                && mc.world == miningWorld && mc.player.getMainHandStack().getItem() instanceof BlockItem
                && mc.crosshairTarget instanceof BlockHitResult hit && isTargetHit(hit, targetPos);
    }

    public void beforeBlockUse() {
        if (!hasSwitch || changedClientSlot || mc.world != miningWorld) return;
        int selected = mc.player.getInventory().getSelectedSlot();
        if (selected == serverSlot) return;
        // Vanilla remembers the visible slot and cannot see a silent tool switch.
        boolean resume = started && pendingBreak == null && selected == oldSlot;
        restoreSlot();
        ((ClientPlayerInteractionManagerAccessor) mc.interactionManager).yachiyoc$setLastSelectedSlot(selected);
        if (resume) primaryHeldSlot = selected;
        toolReadyNanos = 0;
    }

    public void onActionResponse(int sequence) {
        if (mc.world == miningWorld && pendingBreak != null) pendingBreak.acknowledge(sequence);
    }

    public void onServerBlockUpdate(BlockPos pos, BlockState state) {
        if (mc.world != miningWorld) return;
        if (pos.equals(targetPos) && (completed || confirmedRefill != null && !started)) {
            if (state.equals(confirmedRefill)) return;
            // Coalesce the placement echoes. Only the regular client tick starts mining,
            // after vanilla has applied the block, inventory and attribute updates.
            attemptId++;
            confirmedRefill = state.isAir() ? null : state;
            completed = state.isAir();
            publicProgress = completed ? 100 : 0;
            progress = 0;
            toolReadyNanos = 0;
            stateTimer.reset();
            return;
        }
        if (!state.isAir()) {
            if (grim.get() && pos.equals(secondPos) && !started && !secondaryFinishing) {
                secondaryPending = true;
            }
            if (started && pos.equals(targetPos)) {
                if (confirmedRefill != null && !state.isOf(confirmedRefill.getBlock())) {
                    // A different material at the same position needs a fresh tool and progress.
                    selectPrimary(pos);
                } else if (pendingBreak != null) {
                    pendingBreak.solidUpdate();
                } else if (grim.get() && extraPrepared) {
                    extraRejected = true;
                }
            }
            return;
        }
        if ((started || recoveryStartedNanos != 0) && pos.equals(targetPos)) confirmBreak();
        if (pos.equals(secondPos)) clearSecondary();
    }

    private boolean canTakeOver(BlockPos pos) {
        return !mc.player.isCreative() && !mc.player.isSpectator() && PacketMineTools.canBreak(mc, pos);
    }

    // The expedition already aimed at this face and equipped its required tool.
    // Advance only on its request, regardless of which module runs first in the tick.
    public boolean mineForExpedition(BlockHitResult hit) {
        BlockPos pos = hit.getBlockPos();
        if (!canTakeOver(pos)) return false;
        checkWorld();
        if (!expedition || !pos.equals(targetPos)) {
            if (!expedition && pendingBreak != null && !pendingBreak.corrected()) return true;
            // Taking over a vanilla dig or a temporary tool swap must leave the
            // expedition's selected slot intact.
            mc.interactionManager.cancelBlockBreaking();
            changedClientSlot = false;
            abortPrimary();
            clearSecondary();
            selectPrimary(pos);
            expedition = true;
        }
        startSide = hit.getSide();
        ((ClientPlayerInteractionManagerAccessor) mc.interactionManager).yachiyoc$syncSelectedSlot();
        tickMining();
        return true;
    }

    public void releaseExpedition() {
        if (!expedition) return;
        expedition = false;
        if (ready() && mc.world == miningWorld) abortPrimary();
        else reset();
    }

    public boolean onStartBreakingBlock(BlockPos pos, Direction side) {
        if (!canTakeOver(pos)) return false;
        checkWorld();
        if (expedition) return true;
        if (pos.equals(targetPos) || pos.equals(secondPos) || pendingBreak != null && !pendingBreak.corrected()) return true;
        if (doubleBreak.get() && secondPos == null && started && pendingBreak == null && extraCandidate && canContinue(targetPos)) {
            secondPos = targetPos;
            secondSide = startSide;
            secondaryPending = !extraPrepared || extraRejected;
            float displayedProgress = (float) MathHelper.clamp(progress / mineDamage.get(), 0, 1);
            secondProgress = Math.min(progress, displayedProgress * 0.90F);
            secondTickNanos = System.nanoTime() + SECONDARY_PAUSE_NANOS;
            extraHeldSlot = primaryHeldSlot;
        } else {
            abortPrimary();
        }
        selectPrimary(pos);
        startSide = side;
        selfClickPos = targetPos;
        if (!secondaryPending && !paused() && cooldownElapsed()) actOnTarget(this::startPrimary);
        return true;
    }

    public String getInfoString() {
        if (targetPos == null) return null;
        return completed ? "[100%]" : "[" + publicProgress + "%]";
    }

    private void tickMining() {
        checkWorld();
        if (!doubleBreak.get() || secondPos != null && !canContinue(secondPos)) clearSecondary();
        if (targetPos != null) {
            if (pendingBreak != null) {
                awaitBreak();
            } else if (outOfRange(targetPos) || (!mc.world.isAir(targetPos) && !canContinue(targetPos))) {
                abandonUnconfirmed();
            } else if (completed || confirmedRefill != null && !started) {
                tryRebreak();
            } else if (mc.world.isAir(targetPos)) {
                // Local prediction alone must never arm same-position mining.
                if (!started || stateTimer.passedMs(CONFIRM_TIMEOUT_MS)) abandonUnconfirmed();
            } else {
                advancePrimary();
            }
        }

        if (secondPos != null) advanceSecondary();
        if (hasSwitch && !started && pendingBreak == null && !secondaryPending && !secondaryFinishing && !secondToolHeld && toolReadyNanos == 0
                && timer.passedMs(switchTime.get().longValue())) restoreSlot();
    }

    private void checkWorld() {
        if (miningWorld != mc.world) reset();
    }

    private double progressThreshold() {
        return recoveryStartedNanos == 0 ? mineDamage.get() : 1.0;
    }

    private void advancePrimary() {
        if (!started) {
            if (secondaryPending || paused()) {
                stateTimer.reset();
                return;
            }
            if (cooldownElapsed() && actOnTarget(this::startPrimary)) return;
            if (stateTimer.passedMs(LOOK_TIMEOUT_MS)) {
                abandonUnconfirmed();
            }
            return;
        }

        if (recoveryStartedNanos != 0 && System.nanoTime() - recoveryStartedNanos >
                MAX_RETRY_TICKS * NANOS_PER_TICK + LOOK_TIMEOUT_MS * 1_000_000L) {
            abortPrimary();
            return;
        }
        int heldSlot = currentServerSlot();
        int expectedSlot = primaryHeldSlot >= 0 ? primaryHeldSlot : toolSlot;
        if (heldSlot != expectedSlot || !sameTool(mc.player.getInventory().getStack(toolSlot))) {
            if (switchReset.get()) {
                BlockPos pos = targetPos;
                abortPrimary();
                selectPrimary(pos);
                return;
            }
            toolSlot = autoSwitch.get() == MineSwitchMode.None ? heldSlot : getTool(targetPos);
            primaryHeldSlot = heldSlot;
            miningTool = mc.player.getInventory().getStack(toolSlot).copy();
            fastestDelta = PacketMineTools.breakingDelta(mc, targetPos, toolSlot);
        }

        long now = System.nanoTime();
        if (paused()) return;

        if (extraCandidate && doubleBreak.get() && !extraPrepared && secondPos == null && progress < mineDamage.get()
                && now - startNanos >= packetDelay.get().longValue() * 1_000_000L) {
            prepareExtra(startSide);
        }

        double threshold = progressThreshold();
        if (progress < threshold) {
            float delta = PacketMineTools.breakingDelta(mc, targetPos, toolSlot);
            fastestDelta = Math.max(fastestDelta, delta);
            // One update per game tick. Frame jitter must not discard part of a tick.
            // The elapsed-time guard below also covers catch-up ticks after a stall.
            progress += delta;
            publicProgress = MathHelper.clamp((int) (progress / threshold * 100), 0, 99);
            stateTimer.reset();
            if (progress < threshold) return;
        }
        double requiredTicks = Math.ceil(threshold / fastestDelta);
        if (threshold < 1) requiredTicks++;
        if (now - startNanos < requiredTicks * NANOS_PER_TICK) return;
        if (!finishToolReady()) return;
        boolean canFinish = !finishBlocked() && actOnTarget(this::sendFinish);
        if (!canFinish && stateTimer.passedMs(LOOK_TIMEOUT_MS)) abandonUnconfirmed();
    }

    private void startPrimary(Direction side) {
        secondaryFinishing = false;
        toolSlot = getTool(targetPos);
        miningTool = mc.player.getInventory().getStack(toolSlot).copy();
        fastestDelta = PacketMineTools.breakingDelta(mc, targetPos, toolSlot);
        startSide = side;
        reusableStart = fastestDelta < 1;
        extraCandidate = !expedition && recoveryStartedNanos == 0 && reusableStart && doubleBreak.get() && secondPos == null;
        if (!grim.get() && secondPos != null && reusableStart) {
            primaryHeldSlot = extraHeldSlot;
        } else if (!grim.get() && extraCandidate) {
            primaryHeldSlot = slowerSlot(targetPos, fastestDelta);
        }
        if (primaryHeldSlot >= 0) equipTool(primaryHeldSlot, false, true);
        else equipTool(toolSlot);
        int sequence = sendAction(PlayerActionC2SPacket.Action.START_DESTROY_BLOCK, side);
        mc.player.swingHand(Hand.MAIN_HAND);
        started = true;
        startNanos = System.nanoTime();
        stateTimer.reset();
        if (fastestDelta >= 1) waitForConfirmation(sequence);
        else if (packetDelay.get() == 0) prepareExtra(side);
    }

    private boolean sameTool(ItemStack current) {
        if (ItemStack.areItemsAndComponentsEqual(miningTool, current)) return true;
        if (!current.isOf(miningTool.getItem()) || !current.isDamageable() || current.getDamage() == miningTool.getDamage()) {
            return false;
        }
        ItemStack comparison = current.copy();
        comparison.setDamage(miningTool.getDamage());
        if (!ItemStack.areItemsAndComponentsEqual(miningTool, comparison)) return false;
        miningTool = current.copy();
        return true;
    }

    private void prepareExtra(Direction side) {
        if (extraCandidate && doubleBreak.get() && secondPos == null && !extraPrepared) {
            sendAction(PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, side);
            extraPrepared = true;
        }
    }

    private void sendFinish(Direction side) {
        equipTool(toolSlot, true, false);
        int sequence = sendAction(PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, side);
        if (swing.get()) attackSwingHand();
        waitForConfirmation(sequence);
    }

    private void waitForConfirmation(int sequence) {
        pendingBreak = new BreakConfirmation(sequence);
        stateTimer.reset();
        mineTimer.reset();
    }

    private void awaitBreak() {
        if (outOfRange(targetPos) || stateTimer.passedMs(CONFIRM_TIMEOUT_MS)) {
            abandonUnconfirmed();
            return;
        }
        if (mc.world.isAir(targetPos) || !pendingBreak.corrected()) return;
        if (!canContinue(targetPos) || !grim.get() || !reusableStart || recoveryStartedNanos != 0) return;

        // A rejected first dig has no confirmed progress. Start one normal attempt
        // with the original face, even when the configured threshold is below 1.
        if (confirmedRefill == null) {
            selectPrimary(targetPos);
            recoveryStartedNanos = System.nanoTime();
            return;
        }

        // The immediate refill attempt already reset progress for this block.
        attemptId++;
        pendingBreak = null;
        recoveryStartedNanos = System.nanoTime();
        extraCandidate = extraPrepared = extraRejected = false;
        toolSlot = getTool(targetPos);
        miningTool = mc.player.getInventory().getStack(toolSlot).copy();
        primaryHeldSlot = currentServerSlot();
        toolReadyNanos = 0;
        stateTimer.reset();
        advancePrimary();
    }

    private void confirmBreak() {
        attemptId++;
        confirmedRefill = null;
        toolReadyNanos = 0;
        pendingBreak = null;
        recoveryStartedNanos = 0;
        progress = 0;
        if (!expedition && instantMine.get()) {
            completed = true;
            started = false;
            publicProgress = 100;
            stateTimer.reset();
            selfClickPos = null;
        } else {
            clearPrimary();
        }
        timer.reset();
        mineTimer.reset();
    }

    private void tryRebreak() {
        if (!instantMine.get()) {
            clearPrimary();
            return;
        }
        // A locally predicted placement can still roll back. Wait for the real block.
        if (confirmedRefill == null || !confirmedRefill.equals(mc.world.getBlockState(targetPos))
                || !canContinue(targetPos) || paused()) {
            toolReadyNanos = 0;
            return;
        }
        if (!mineTimer.passedMs(instantDelay.get().longValue())) return;
        // A freshly placed block can arrive before the selected tool's enchantments.
        // Keep the immediate path when the server has already synced the efficiency.
        if (reusableStart && grim.get() && !hasMiningEfficiency(getTool(targetPos)) && !finishToolReady()) return;
        if (toolReadyNanos != 0 && stateTimer.passedMs(LOOK_TIMEOUT_MS)) {
            abandonUnconfirmed();
            return;
        }
        actOnTarget(side -> {
            if (started || !instantMine.get() || confirmedRefill == null
                    || !confirmedRefill.equals(mc.world.getBlockState(targetPos))) return;
            if (!reusableStart) {
                selectPrimary(targetPos);
                startPrimary(side);
            } else {
                toolSlot = getTool(targetPos);
                toolReadyNanos = 0;
                fastestDelta = PacketMineTools.breakingDelta(mc, targetPos, toolSlot);
                startNanos = System.nanoTime();
                started = true;
                sendFinish(side);
            }
        });
    }

    private boolean hasMiningEfficiency(int slot) {
        return mc.player.getAttributeValue(EntityAttributes.MINING_EFFICIENCY)
                >= PacketMineTools.miningEfficiency(mc.player.getInventory().getStack(slot));
    }

    // A right click can return the hand to a block between the first finish and a retry.
    private boolean finishToolReady() {
        if (!grim.get() || autoSwitch.get() == MineSwitchMode.None) return true;
        int slot = getTool(targetPos);
        if (currentServerSlot() == slot) {
            if (toolReadyNanos == 0) return true;
            long elapsed = System.nanoTime() - toolReadyNanos;
            if (elapsed < 0) return false;
            // Allow for the equipment attribute packet to arrive after the slot change.
            return elapsed >= NANOS_PER_TICK || hasMiningEfficiency(slot);
        }
        equipTool(slot);
        if (started) primaryHeldSlot = slot;
        toolReadyNanos = System.nanoTime() + NANOS_PER_TICK;
        stateTimer.reset();
        return false;
    }

    private void advanceSecondary() {
        long now = System.nanoTime();
        if (now <= secondTickNanos) return;
        if (secondFinishNanos != 0 && now - secondFinishNanos >= CONFIRM_TIMEOUT_MS * 1_000_000L) {
            clearSecondary();
            return;
        }
        int slot = getTool(secondPos);
        double ticks = Math.min(1.0, (now - secondTickNanos) / (double) NANOS_PER_TICK);
        secondTickNanos = now;
        if (paused()) return;
        secondProgress = Math.min(1, secondProgress + (float) (PacketMineTools.breakingDelta(mc, secondPos, slot) * ticks));
        if (secondProgress < 1 || started || pendingBreak != null || secondaryFinishing) return;

        if (secondaryPending) {
            if (secondFinishNanos == 0) secondFinishNanos = now;
            actOnBlock(secondPos, secondSide, side -> {
                int slow = slowerSlot(secondPos, PacketMineTools.breakingDelta(mc, secondPos, slot));
                if (slow >= 0) equipTool(slow, false, false);
                sendSequencedPacket(id -> new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, secondPos, side, id));
                if (swing.get()) attackSwingHand();
                secondaryPending = false;
                secondaryFinishing = true;
                secondFinishNanos = 0;
                mineTimer.reset();
                stateTimer.reset();
            });
            return;
        }

        if (secondFinishNanos == 0) secondFinishNanos = now;
        if (!secondToolHeld) {
            equipTool(slot);
            secondToolHeld = hasSwitch;
        }
    }

    private boolean cooldownElapsed() {
        return mineTimer.passedMs(Math.max(BLOCK_BREAK_COOLDOWN_MS, mineDelay.get().longValue()));
    }

    private boolean actOnTarget(Consumer<Direction> action) {
        return actOnBlock(targetPos, startSide, action);
    }

    private boolean actOnBlock(BlockPos pos, Direction face, Consumer<Direction> action) {
        if (!mc.player.canInteractWithBlockAt(pos, 0)) return false;
        RotationMode mode = expedition ? RotationMode.NONE : miningRotation();
        if (mode == RotationMode.NONE) {
            action.accept(face);
            return true;
        }
        if (RotationManager.blocked(RotationSource.PACKET_MINE)) return false;

        HitResult aimed = mc.player.raycast(mc.player.getBlockInteractionRange(), 1, false);
        if (aimed instanceof BlockHitResult hit && isTargetHit(hit, pos)) {
            action.accept(hit.getSide());
            return true;
        }
        BlockHitResult hit = PacketMineTools.reachableHit(mc, pos);
        if (hit == null) return false;

        Vec3d delta = hit.getPos().subtract(mc.player.getEyePos());
        float[] angles = RotationManager.anglesTo(delta.x, delta.y, delta.z);
        long scheduledAttempt = attemptId;
        Runnable finish = () -> {
            if (ready() && scheduledAttempt == attemptId && mc.world == miningWorld && pendingBreak == null && !paused()
                    && (pos.equals(targetPos) || pos.equals(secondPos) && secondaryPending)
                    && miningRotation() == mode && canContinue(pos) && mc.player.canInteractWithBlockAt(pos, 0)) {
                Vec3d eye = mc.player.getEyePos();
                Vec3d end = eye.add(Vec3d.fromPolar(angles[1], angles[0]).multiply(mc.player.getBlockInteractionRange()));
                BlockHitResult current = PacketMineTools.raycast(mc, eye, end);
                if (isTargetHit(current, pos)) action.accept(current.getSide());
            }
        };
        if (mode == RotationMode.DELAY_MOVEMENT || mode == RotationMode.MOVEMENT_POST) {
            return RotationManager.runAfterMovementAim(RotationSource.PACKET_MINE, angles[0], angles[1], finish);
        }
        return RotationManager.run(RotationSource.PACKET_MINE, mode, angles[0], angles[1], finish);
    }

    private RotationMode miningRotation() {
        return rotate.get() ? RotationManager.resolve(rotation.get()) : RotationMode.NONE;
    }

    private static boolean isTargetHit(BlockHitResult hit, BlockPos pos) {
        return hit.getType() == HitResult.Type.BLOCK && pos.equals(hit.getBlockPos());
    }

    private boolean finishBlocked() {
        return preferAnchor.get() && anchorTarget != null || preferWeb.get() && targetPos.equals(webTarget)
                && mc.world.getBlockState(targetPos).isOf(Blocks.COBWEB);
    }

    private boolean canContinue(BlockPos pos) {
        return !mc.world.isAir(pos) && !outOfRange(pos) && PacketMineTools.canBreak(mc, pos);
    }

    private boolean outOfRange(BlockPos pos) {
        return farCancel.get() && mc.player.getEyePos().squaredDistanceTo(pos.toCenterPos()) > range.get() * range.get();
    }

    private boolean paused() {
        RotationSource owner = expedition ? RotationSource.AUTO_ELYTRA : RotationSource.PACKET_MINE;
        if (grim.get() && (PacketOrderManager.attackThisTick() || RotationManager.blocked(owner))) return true;
        return usingPause.get() && checkPause(onlyMain.get());
    }

    private void selectPrimary(BlockPos pos) {
        clearPrimary();
        targetPos = pos.toImmutable();
        stateTimer.reset();
    }

    private void clearPrimary() {
        attemptId++;
        targetPos = null;
        started = false;
        pendingBreak = null;
        completed = false;
        extraCandidate = false;
        extraPrepared = false;
        extraRejected = false;
        recoveryStartedNanos = 0;
        toolReadyNanos = 0;
        reusableStart = false;
        confirmedRefill = null;
        publicProgress = 0;
        progress = 0;
        selfClickPos = null;
        toolSlot = -1;
        primaryHeldSlot = -1;
        miningTool = ItemStack.EMPTY;
    }

    private void abortPrimary() {
        if (started && pendingBreak == null && !extraPrepared && !mc.world.isAir(targetPos)) {
            sendPacket(new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.ABORT_DESTROY_BLOCK, targetPos, Direction.DOWN));
        }
        clearPrimary();
        restoreSlot();
    }

    private void abandonUnconfirmed() {
        abortPrimary();
        clearSecondary();
    }

    private void clearSecondary() {
        if (secondaryPending) stateTimer.reset();
        if (secondToolHeld) timer.reset();
        secondPos = null;
        secondaryPending = false;
        secondaryFinishing = false;
        secondProgress = 0;
        extraHeldSlot = -1;
        secondFinishNanos = 0;
        secondToolHeld = false;
    }

    private int sendAction(PlayerActionC2SPacket.Action action, Direction side) {
        return sendSequencedPacket(id -> new PlayerActionC2SPacket(action, targetPos, side, id));
    }

    private void renderMining() {
        if (!ready() || (targetPos == null && secondPos == null)) return;
        RenderApi render = Render.api();
        boolean throughWalls = render.throughWalls();
        render.throughWalls(true);
        try {
            if (targetPos != null) renderAnimation(render, targetPos, completed ? 1 : progress / progressThreshold(),
                    sideStartColor.argb(), sideEndColor.argb(), lineStartColor.argb(), lineEndColor.argb());
            if (secondPos != null) renderAnimation(render, secondPos, secondProgress,
                    secondSideStartColor.argb(), secondSideEndColor.argb(), secondLineStartColor.argb(), secondLineEndColor.argb());
        } finally {
            render.throughWalls(throughWalls);
        }
        if (renderProgress.get() && !mc.options.hudHidden) renderProgressText(render);
    }

    private void renderAnimation(RenderApi render, BlockPos pos, double fraction,
                                 int sideStart, int sideEnd, int lineStart, int lineEnd) {
        double p = 1 - Math.pow(1 - MathHelper.clamp(fraction, 0, 1), animationExp.get());
        double size = Math.max(0.025, p / 2);
        Box box = new Box(pos.toCenterPos(), pos.toCenterPos()).expand(size);
        render.box(box, getColor(sideStart, sideEnd, p), getColor(lineStart, lineEnd, p), shapeMode.get());
    }

    private void renderProgressText(RenderApi render) {
        if (targetPos != null) {
            Text label = completed ? Text.translatable("yachiyoc.packet_mine.done") : pendingBreak != null
                    ? Text.translatable("yachiyoc.packet_mine.confirming") : Text.literal(publicProgress + "%");
            renderLabel(render, targetPos, label, targetColor.argb());
        }
        if (secondPos != null) {
            Text label = secondFinishNanos == 0 ? Text.literal(Math.min(99, (int) (secondProgress * 100)) + "%")
                    : Text.translatable("yachiyoc.packet_mine.confirming");
            renderLabel(render, secondPos, label, secondColor.argb());
        }
    }

    private void renderLabel(RenderApi render, BlockPos pos, Text label, int color) {
        Vec3d anchor = pos.toCenterPos();
        float pixelSize = render.billboardPixelSize(anchor);
        if (pixelSize <= 0) return;
        float size = 1.5F * pixelSize * (float) Math.max(0.5, 1 - render.cameraPos().distanceTo(anchor) * 0.01);
        Vec3d origin = render.billboardOffset(anchor, 0, mc.textRenderer.fontHeight * size / 2);
        render.text(label, origin, size / 0.025F, color, true, true);
    }

    private static int getColor(int start, int end, double progress) {
        int alpha = lerp(start >>> 24, end >>> 24, progress);
        int red = lerp(start >>> 16 & 255, end >>> 16 & 255, progress);
        int green = lerp(start >>> 8 & 255, end >>> 8 & 255, progress);
        int blue = lerp(start & 255, end & 255, progress);
        return alpha << 24 | red << 16 | green << 8 | blue;
    }

    private static int lerp(double start, double end, double d) {
        return (int) Math.round(start + (end - start) * d);
    }
    private int getTool(BlockPos pos) {
        int selected = mc.player.getInventory().getSelectedSlot();
        // In particular, a faster pick without Silk Touch would destroy an ender chest.
        if (expedition || autoSwitch.get() == MineSwitchMode.None) return selected;
        int bestSlot = selected;
        float bestDamage = PacketMineTools.breakingDelta(mc, pos, selected);
        for (int slot = 0; slot < 9; slot++) {
            if (slot == selected || mc.player.getInventory().getStack(slot).isEmpty()) continue;
            float damage = PacketMineTools.breakingDelta(mc, pos, slot);
            if (damage > bestDamage) {
                bestDamage = damage;
                bestSlot = slot;
            }
        }
        return bestSlot;
    }

    private int slowerSlot(BlockPos pos, float fastest) {
        if (autoSwitch.get() == MineSwitchMode.None) return -1;
        int selected = mc.player.getInventory().getSelectedSlot();
        int slowestSlot = selected;
        float slowest = PacketMineTools.breakingDelta(mc, pos, selected);
        for (int slot = 0; slot < 9; slot++) {
            if (slot == selected) continue;
            float delta = PacketMineTools.breakingDelta(mc, pos, slot);
            if (delta < slowest) {
                slowest = delta;
                slowestSlot = slot;
            }
        }
        return slowest < fastest ? slowestSlot : -1;
    }
    private int sendSequencedPacket(SequencedPacketCreator packetCreator) {
        try (PendingUpdateManager pendingUpdateManager = ((ClientWorldAccessor) mc.world).yachiyoc$getPendingUpdateManager().incrementSequence()) {
            int i = pendingUpdateManager.getSequence();
            mc.getNetworkHandler().sendPacket(packetCreator.predict(i));
            return i;
        }
    }
    public boolean checkPause(boolean onlyMain) {
        return mc.player.isUsingItem() && (!onlyMain || mc.player.getActiveHand() == Hand.MAIN_HAND);
    }

    private void equipTool(int slot) {
        equipTool(slot, true, true);
    }

    private void equipTool(int slot, boolean updateClient, boolean flush) {
        if (autoSwitch.get() == MineSwitchMode.None) return;
        int selected = mc.player.getInventory().getSelectedSlot();
        if (serverSlot < 0) serverSlot = selected;
        if (!hasSwitch && serverSlot == slot && selected == slot) return;

        if (!hasSwitch) {
            oldSlot = selected;
            changedClientSlot = false;
        }
        if (updateClient && autoSwitch.get() == MineSwitchMode.Delay && clientSwitch.get() && selected != slot) {
            setClientSlot(slot);
            changedClientSlot = true;
        }
        hasSwitch = true;
        switchedSlot = slot;
        sendSlot(slot, flush);
        timer.reset();
    }

    private int currentServerSlot() {
        return serverSlot < 0 ? mc.player.getInventory().getSelectedSlot() : serverSlot;
    }

    private void restoreSlot() {
        if (!hasSwitch) return;
        int selected = mc.player.getInventory().getSelectedSlot();
        hasSwitch = false;
        if (changedClientSlot && selected == switchedSlot) {
            selected = oldSlot;
            setClientSlot(selected);
        }
        changedClientSlot = false;
        sendSlot(selected, true);
    }

    private void setClientSlot(int slot) {
        mc.player.getInventory().setSelectedSlot(slot);
        ((ClientPlayerInteractionManagerAccessor) mc.interactionManager).yachiyoc$setLastSelectedSlot(slot);
    }

    private void sendSlot(int slot, boolean flush) {
        if (serverSlot == slot) return;
        serverSlot = slot;
        mc.getNetworkHandler().getConnection().send(new UpdateSelectedSlotC2SPacket(slot), null, flush);
    }

    private void attackSwingHand() {
        Hand hand = handMode.get() == HandMode.MainHand ? Hand.MAIN_HAND : Hand.OFF_HAND;
        if (attackSwing.get() != SwingMode.Packet && attackSwing.get() != SwingMode.None) {
            mc.player.swingHand(hand, false);
        }
        if (attackSwing.get() != SwingMode.Client && attackSwing.get() != SwingMode.None) {
            sendPacket(new HandSwingC2SPacket(hand));
        }
    }

    private void sendPacket(Packet<?> packet) {
        mc.getNetworkHandler().sendPacket(packet);
    }

    public void reset() {
        expedition = false;
        hasSwitch = false;
        changedClientSlot = false;
        serverSlot = -1;
        switchedSlot = -1;
        miningWorld = mc.world;
        mineTimer.setMs(999999);
        clearPrimary();
        clearSecondary();
    }
    private enum MineSwitchMode { Delay, Silent, None }
    private enum SwingMode { Both, Packet, Client, None }
    private enum HandMode { MainHand, OffHand }

    private static final class Timer {
        private long time = System.nanoTime();

        private void reset() {
            time = System.nanoTime();
        }

        private boolean passedMs(long ms) {
            return System.nanoTime() - time >= ms * 1_000_000L;
        }

        private void setMs(long ms) {
            time = System.nanoTime() - ms * 1_000_000L;
        }
    }
}
