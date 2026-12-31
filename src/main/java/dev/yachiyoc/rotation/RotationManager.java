package dev.yachiyoc.rotation;

import dev.yachiyoc.mixin.ClientPlayerEntityAccessor;
import dev.yachiyoc.net.ServerMovementState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

import java.util.EnumMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Coordinates modules before vanilla samples input, then commits the winning look on movement. */
public final class RotationManager {
    private static final double POSITION_TRUST_SQ = 3.0D * 3.0D;
    public static final RotationMode DEFAULT_MODE = RotationMode.CLIENT_SILENT;
    private static RotationMode defaultMode = DEFAULT_MODE;
    private static boolean legacySilentMovementSync;
    private static final RotationPriority priority = new RotationPriority();
    private static final EnumMap<RotationSource, Consumer<MinecraftClient>> ticks =
            new EnumMap<>(RotationSource.class);
    private static Turn turn;
    private static boolean returningToView;
    private static boolean collecting;
    private static boolean moved;
    private static boolean legacyAirAction;
    private static Predicate<MinecraftClient> flightActive = client -> false;
    private static boolean planningFlight;
    private static FlightCourse flightCourse;

    private record FlightCourse(RotationSource source, ClientPlayerEntity player, float yaw, float pitch, Runnable boost) {}

    @FunctionalInterface
    public interface InputAim {
        float[] resolve(PlayerInput keys, float viewYaw);
    }

    private static final class Turn {
        final RotationSource source;
        final ClientPlayerEntity player;
        final World world;
        final RotationMode mode;
        float yaw, pitch;
        final Supplier<float[]> placementAim;
        InputAim inputAim;
        final Runnable action;
        final boolean onlyOnSend;
        float oldYaw, oldPitch, oldHead, oldBody;
        boolean applied, sent, appliedAtSend, airborne, pathInput, finishOnSend;

        Turn(RotationSource source, ClientPlayerEntity player, RotationMode mode,
             float yaw, float pitch, boolean onlyOnSend, Supplier<float[]> placementAim,
             InputAim inputAim, Runnable action) {
            this.source = source;
            this.player = player;
            this.world = player.getEntityWorld();
            this.mode = mode;
            this.yaw = continuousYaw(player, yaw);
            this.pitch = MathHelper.clamp(pitch, -90F, 90F);
            this.onlyOnSend = onlyOnSend;
            this.placementAim = placementAim;
            this.inputAim = inputAim;
            this.action = action;
        }

        boolean updateAim(float[] aim) {
            if (turn != this) return false;
            if (aim == null) {
                release(source);
                return false;
            }
            yaw = continuousYaw(player, aim[0]);
            pitch = MathHelper.clamp(aim[1], -90F, 90F);
            return true;
        }

        void apply(boolean sending) {
            if (!applied) {
                if (!sending) {
                    if (player.hasVehicle()) return;
                    airborne |= usesAirborneSync(mode, player);
                    if (onlyOnSend && !airborne) return;
                }
                // Resolve a placement on first use. Travel and movement sync must share that look.
                if (placementAim != null && !updateAim(placementAim.get())) return;
                oldYaw = player.getYaw();
                oldPitch = player.getPitch();
                oldHead = player.getHeadYaw();
                oldBody = player.getBodyYaw();
                applied = true;
                appliedAtSend = sending;
                if (!sending && (mode.isClientSilent() || airborne)) {
                    ClientSilentRotation.begin(player, yaw, pitch);
                    return;
                }
                if (!sending && mode == RotationMode.SILENT_MOVEMENT) {
                    player.setHeadYaw(yaw);
                    player.setBodyYaw(yaw);
                }
            }
            // A pathfinder can update the actor between sampling input and sending movement.
            player.setYaw(yaw);
            player.setPitch(pitch);
        }

        void restore() {
            if (!applied) return;
            applied = false;
            if (ClientSilentRotation.controls(player)) {
                ClientSilentRotation.cancel();
            } else {
                player.setYaw(yawNear(player.getYaw(), oldYaw));
                player.setPitch(oldPitch);
                if (mode == RotationMode.SILENT_MOVEMENT && !appliedAtSend) {
                    player.setHeadYaw(oldHead);
                    player.setBodyYaw(oldBody);
                }
            }
        }

        void finish(MinecraftClient client) {
            if (action == null || !sent || client.player != player || client.world != world || player.getEntityWorld() != world
                    || !player.isAlive() || player.isRemoved() || client.interactionManager == null
                    || !ServerMovementState.hasSnapshot(player) || ServerMovementState.rotationDiffers(yaw, pitch)) return;
            // The local actor may already be back on its flight course. Replay only for the action.
            withLocalLook(player, yaw, pitch, action);
        }
    }

    static {
        ClientTickEvents.START_CLIENT_TICK.register(RotationManager::startTick);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (turn == null) return;
            if (client.player != turn.player || !turn.sent) {
                reset();
            } else if (!turn.airborne && turn.mode == RotationMode.SILENT_MOVEMENT) turn.restore();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
    }

    private RotationManager() {}

    public static void register(RotationSource source, Consumer<MinecraftClient> tick) {
        ticks.put(source, tick);
    }

    // The walk rank may come before the printer has chosen this tick's waypoint.
    public static void registerMapPath(Predicate<MinecraftClient> driving) {
        register(RotationSource.MAP_PATH, client -> {
            if (driving.test(client)) priority.claim(RotationSource.MAP_PATH);
        });
    }

    /** Collect a movement heading after the map printer has had a chance to aim. */
    public static boolean steerMapPath(ClientPlayerEntity player, RotationMode mode, float yaw) {
        var source = RotationSource.MAP_PATH;
        if (!collecting || moved || turn != null || mode == RotationMode.NONE
                || !priority.owns(source) && !priority.claim(source)) return false;
        ServerMovementState.ensure(player);
        if (mode != RotationMode.PRECISE_CLIENT_SILENT) ClientSilentRotation.resetMovement();
        // All modes need the heading during travel. There is no click to send on a legacy turn.
        turn = new Turn(source, player, mode, yaw, player.getPitch(), false, null, null, null);
        turn.pathInput = true;
        return true;
    }

    public static boolean steeringMapPath(ClientPlayerEntity player) {
        return turn != null && turn.player == player && turn.source == RotationSource.MAP_PATH && !turn.sent;
    }

    public static void registerFlight(Predicate<MinecraftClient> active, Consumer<MinecraftClient> tick) {
        flightActive = active;
        register(RotationSource.AUTO_ELYTRA, tick);
    }

    public static List<RotationSource> order() { return priority.order(); }

    public static void configure(List<String> ids) {
        reset();
        priority.configure(ids);
    }

    public static boolean ahead(RotationSource source, RotationSource other) {
        return priority.ahead(source, other);
    }

    private static void startTick(MinecraftClient client) {
        Turn previous = turn;
        // Keep measuring on free ticks until both lateral drift and sideways speed settle.
        boolean keepReturning = returningToView && ClientSilentRotation.controls(client.player);
        discardTurn();
        returningToView = keepReturning || (previous != null && previous.sent
                && previous.mode == RotationMode.PRECISE_CLIENT_SILENT && !previous.pathInput
                && previous.player == client.player && previous.world == client.world);
        priority.beginTick();
        legacyAirAction = false;
        moved = false;
        ManualBlockUse.beginTick(client, previous != null && previous.source == RotationSource.AURA);
        collecting = true;
        try {
            boolean planned = false;
            for (var source : priority.order()) {
                if (previous != null && !previous.finishOnSend && previous.source == source && priority.available(source)) {
                    previous.finish(client);
                }
                // Plan once at the first flight rank. Only the selected action can turn or fire a rocket.
                if (source.belongsTo(RotationSource.AUTO_ELYTRA)) {
                    if (!planned && (source == RotationSource.AUTO_ELYTRA || flightActive.test(client))) {
                        planned = true;
                        planningFlight = true;
                        var handler = ticks.get(RotationSource.AUTO_ELYTRA);
                        if (handler != null) handler.accept(client);
                        planningFlight = false;
                    }
                    if (flightCourse != null && flightCourse.source == source) applyCourse(flightCourse);
                    continue;
                }
                var handler = ticks.get(source);
                if (handler != null) handler.accept(client);
            }
        } finally {
            planningFlight = false;
            flightCourse = null;
            collecting = false;
        }
        if (turn != null) turn.apply(false);
    }

    public static RotationMode defaultMode() {
        return defaultMode;
    }

    public static void setDefaultMode(RotationMode mode) {
        defaultMode = mode == null ? DEFAULT_MODE : mode;
    }

    public static void setLegacySilentMovementSync(boolean enabled) {
        legacySilentMovementSync = enabled;
        // A turn queued while sync was on must not also fire after switching to immediate actions.
        if (!enabled && turn != null && turn.mode == RotationMode.LEGACY_SILENT) release(turn.source);
    }

    public static RotationMode resolve(RotationChoice choice) {
        if (choice == null || choice == RotationChoice.FOLLOW) {
            return defaultMode;
        }
        return switch (choice) {
            case FOLLOW -> defaultMode;
            case NONE -> RotationMode.NONE;
            case DELAY_MOVEMENT -> RotationMode.DELAY_MOVEMENT;
            case MOVEMENT_POST -> RotationMode.MOVEMENT_POST;
            case LEGACY_SILENT -> RotationMode.LEGACY_SILENT;
            case SILENT_MOVEMENT -> RotationMode.SILENT_MOVEMENT;
            case CLIENT_SILENT -> RotationMode.CLIENT_SILENT;
            case PRECISE_CLIENT_SILENT -> RotationMode.PRECISE_CLIENT_SILENT;
        };
    }

    /** Requests are collected in priority order. Only an actual request consumes a turn. */
    public static boolean run(RotationSource owner, RotationMode mode, float yaw, float pitch, Runnable action) {
        return run(owner, mode, yaw, pitch, null, action);
    }

    /** The initial look also serves clients without keyboard input. Only the winning turn can refine it. */
    public static boolean run(RotationSource owner, RotationMode mode, float yaw, float pitch,
                              InputAim inputAim, Runnable action) {
        if (mode == RotationMode.NONE) {
            if (blocked(owner)) return false;
            action.run();
            return true;
        }
        return request(owner, mode, yaw, pitch, false, null, inputAim, action);
    }

    /** Opt in to a single client-silent action immediately after vanilla synchronizes this turn. */
    public static boolean runOnMovement(RotationSource owner, float yaw, float pitch, InputAim inputAim, Runnable action) {
        return runOnMovement(owner, RotationMode.CLIENT_SILENT, yaw, pitch, inputAim, action);
    }

    public static boolean runOnMovement(RotationSource owner, RotationMode mode, float yaw, float pitch,
                                        InputAim inputAim, Runnable action) {
        if (!mode.isClientSilent() || !run(owner, mode, yaw, pitch, inputAim, action)) return false;
        turn.finishOnSend = true;
        return true;
    }

    public static boolean runAfterMovementAim(RotationSource owner, float yaw, float pitch, Runnable action) {
        return request(owner, RotationMode.DELAY_MOVEMENT, yaw, pitch, true, null, null, action);
    }

    /** Calculate a placement ray after ground travel, or before travel when airborne. */
    public static boolean runAfterMovementAim(RotationSource owner, Supplier<float[]> aim, Runnable action) {
        return request(owner, RotationMode.DELAY_MOVEMENT, 0, 0, true, aim, null, action);
    }

    private static boolean request(RotationSource owner, RotationMode mode, float yaw, float pitch,
                                   boolean onSend, Supplier<float[]> placementAim, InputAim inputAim, Runnable action) {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (player == null || moved || !priority.claim(owner)) return false;
        ServerMovementState.ensure(player);
        discardTurn();
        if (mode != RotationMode.PRECISE_CLIENT_SILENT) ClientSilentRotation.resetMovement();
        if (isImmediateLegacy(mode, player)) {
            priority.commit();
            legacyAirAction = isAirborne(player);
            snapAim(player, yaw, pitch);
            action.run();
            return true;
        }
        Turn pending = new Turn(owner, player, mode, yaw, pitch, onSend, placementAim, inputAim, action);
        turn = pending;
        if (!collecting) pending.apply(false);
        return turn == pending;
    }

    /** Direct, visible turns used for walking and interacting with the ship. */
    public static boolean look(RotationSource owner, ClientPlayerEntity player, float yaw, float pitch) {
        if (moved || (!priority.owns(owner) && !priority.claim(owner))) return false;
        discardTurn();
        priority.commit();
        player.setYaw(continuousYaw(player, yaw));
        player.setPitch(pitch);
        return true;
    }

    /** Manual flight keeps the camera independent. Launch with the winning look before vanilla travels. */
    public static boolean steerSilent(RotationSource source, float yaw, float pitch, Runnable boost) {
        if (!request(source, RotationMode.CLIENT_SILENT, yaw, pitch, false, null, null, null)) return false;
        if (boost != null) {
            priority.commit();
            withLocalLook(turn.player, turn.yaw, turn.pitch, boost);
        }
        return true;
    }

    /** Set the desired course before collecting ends. A higher turn takes over before physics. */
    public static void steer(ClientPlayerEntity player, float yaw, float pitch) {
        steer(RotationSource.AUTO_ELYTRA, player, yaw, pitch, null);
    }

    public static void steer(RotationSource source, ClientPlayerEntity player, float yaw, float pitch, Runnable boost) {
        var course = new FlightCourse(source, player, yaw, pitch, boost);
        if (planningFlight) flightCourse = course;
        else applyCourse(course);
    }

    private static void applyCourse(FlightCourse course) {
        var player = course.player;
        float yaw = course.yaw;
        priority.steer(course.source);
        boolean flying = priority.owns(course.source);
        if (flying) discardTurn();
        // An immediate legacy action owns the interaction, but leaves the flight course free.
        if (flying || collecting && (legacyAirAction || turn != null && !turn.applied)) {
            // Keep the course continuous across a temporary look in the opposite direction.
            player.setYaw(legacyAirAction ? yawNear(player.getYaw(), yaw) : continuousYaw(player, yaw));
            player.setPitch(course.pitch);
        }
        if (flying && course.boost != null) course.boost.run();
    }

    /** Preserve the turn count when changing between a canonical course and a continuous camera. */
    static float yawNear(float previous, float desired) {
        float delta = desired - previous;
        return Math.abs(delta) <= 180F ? desired : previous + MathHelper.wrapDegrees(delta);
    }

    private static float continuousYaw(ClientPlayerEntity player, float desired) {
        float previous = ServerMovementState.hasSnapshot(player) ? ServerMovementState.yaw() : player.getYaw();
        return yawNear(previous, desired);
    }

    public static boolean isAirborne(ClientPlayerEntity player) {
        return !player.hasVehicle() && (player.isGliding() || !player.isOnGround());
    }

    static boolean usesAirborneSync(RotationMode mode, boolean airborne) {
        return airborne && mode != RotationMode.NONE && (mode != RotationMode.LEGACY_SILENT || legacySilentMovementSync);
    }

    public static boolean usesAirborneSync(RotationMode mode, ClientPlayerEntity player) {
        return usesAirborneSync(mode, isAirborne(player));
    }

    public static boolean isImmediateLegacy(RotationMode mode, ClientPlayerEntity player) {
        return mode == RotationMode.LEGACY_SILENT && !usesAirborneSync(mode, player);
    }

    /** Finalize the look before vanilla derives both its movement vector and its input packet. */
    static boolean beforeInput(ClientPlayerEntity player, PlayerInput keys, float viewYaw) {
        Turn pending = turn;
        if (pending == null || pending.player != player || !pending.applied || pending.sent
                || pending.world != player.getEntityWorld()) return false;
        if (pending.mode == RotationMode.PRECISE_CLIENT_SILENT) {
            ClientSilentRotation.sampleMovement(player, keys, viewYaw);
        }
        if (pending.inputAim != null) {
            if (!pending.updateAim(pending.inputAim.resolve(keys, viewYaw))) return false;
            priority.commit();
            player.setHeadYaw(pending.yaw);
            player.setBodyYaw(pending.yaw);
        }
        pending.apply(false);
        return true;
    }

    // Baritone's forward key is relative to its course, which can differ from both camera and aim.
    static void beforePathInput(ClientPlayerEntity player, float courseYaw) {
        PlayerInput raw = player.input.playerInput;
        if (!beforeInput(player, raw, courseYaw)) return; // A rejected aim releases the turn.
        ClientSilentRotation.applyPathInput(player.input, raw, courseYaw, turn.yaw);
        turn.pathInput = true;
        priority.commit();
    }

    static boolean controlsPathInput(ClientPlayerEntity player) {
        return turn != null && turn.pathInput && !turn.sent && turn.player == player
                && ClientSilentRotation.controls(player);
    }

    static void yieldToPath(ClientPlayerEntity player) {
        if (turn != null && turn.player == player && !turn.sent && ClientSilentRotation.controls(player)) {
            release(turn.source);
        }
    }

    // Take a free tick only before vanilla derives its movement vector and synced keys.
    static PlayerInput returnInput(Input input, PlayerInput raw) {
        if (!returningToView || turn != null || moved || !priority.idle() || !(input instanceof KeyboardInput)) return raw;
        var mc = MinecraftClient.getInstance();
        var player = mc.player;
        if (player == null || player.input != input || mc.currentScreen != null || player.isUsingItem()
                || ManualBlockUse.requested() || mc.options.useKey.isPressed() || mc.options.attackKey.isPressed()) return raw;
        return ClientSilentRotation.finishMovement(player, raw);
    }

    /** A jump, glide or landing can start mid-tick. Keep the turn used by vanilla until the next tick. */
    public static void beforeTravel(ClientPlayerEntity player) {
        if (turn == null || turn.player != player || turn.sent || turn.world != player.getEntityWorld()) return;
        turn.airborne |= usesAirborneSync(turn.mode, player);
        if (!turn.airborne && !turn.applied) return;
        // A second keyboard poll after travel must not replace the angle used by physics.
        turn.inputAim = null;
        priority.commit();
        turn.apply(false);
    }

    public static boolean blocked(RotationSource owner) {
        return moved || priority.conflicts(owner);
    }

    public static boolean hasPendingAttack() { return turn != null && turn.source != RotationSource.MAP_PATH; }

    static boolean auraOwnsTurn() { return priority.owns(RotationSource.AURA); }

    public static void release(RotationSource owner) {
        if (flightCourse != null && flightCourse.source.belongsTo(owner)) flightCourse = null;
        if (turn != null && turn.source.belongsTo(owner)) discardTurn();
        priority.release(owner);
    }

    public static void reset() {
        discardTurn();
        ClientSilentRotation.resetMovement();
        ManualBlockUse.reset();
        flightCourse = null;
        priority.beginTick();
        legacyAirAction = false;
        moved = false;
    }

    private static void discardTurn() {
        if (turn != null) turn.restore();
        else if (returningToView) ClientSilentRotation.cancel();
        returningToView = false;
        turn = null;
    }

    /** Scoped local prediction or replay. Never occupies a new turn or leaves the actor rotated. */
    public static void withLocalLook(ClientPlayerEntity player, float yaw, float pitch, Runnable action) {
        withLocalLook(player, yaw, pitch, () -> {
            action.run();
            return null;
        });
    }

    public static <T> T withLocalLook(ClientPlayerEntity player, float yaw, float pitch, Supplier<T> action) {
        float oldYaw = player.getYaw();
        float oldPitch = player.getPitch();
        try {
            player.setYaw(yaw);
            player.setPitch(pitch);
            return action.get();
        } finally {
            player.setYaw(oldYaw);
            player.setPitch(oldPitch);
        }
    }

    /**
     * Sends a movement packet that makes the server look at {@code (yaw, pitch)} without moving the
     * player and without touching the client camera.
     *
     * @return true when a packet was actually sent (the server rotation changed)
     */
    public static boolean snapAim(ClientPlayerEntity player, float yaw, float pitch) {
        if (player == null || player.networkHandler == null) {
            return false;
        }
        if (player.hasVehicle()) {
            // 骑乘时位置由载具同步，服务端只读旋转，发纯 look 包就够了。
            return sendLook(player, yaw, pitch);
        }
        ServerMovementState.ensure(player);
        float safePitch = MathHelper.clamp(pitch, -90.0F, 90.0F);
        // Keep the yaw continuous with what the server already has, so the server side unwrap
        // (and every "rotation diff" check built on top of it) sees a small delta.
        float safeYaw = ServerMovementState.yaw()
                + MathHelper.wrapDegrees(yaw - ServerMovementState.yaw());
        if (!ServerMovementState.rotationDiffers(safeYaw, safePitch)) {
            return false;
        }
        // Anchor the packet at the position the server already has: a low version server would
        // read any delta as a movement and answer with a set back. If the mirror is obviously
        // out of sync (teleport / respawn), fall back to the real position instead of replaying
        // a stale one.
        double px = ServerMovementState.x();
        double py = ServerMovementState.y();
        double pz = ServerMovementState.z();
        double dx = player.getX() - px;
        double dy = player.getY() - py;
        double dz = player.getZ() - pz;
        if (dx * dx + dy * dy + dz * dz > POSITION_TRUST_SQ) {
            px = player.getX();
            py = player.getY();
            pz = player.getZ();
        }
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.Full(
                px, py, pz,
                safeYaw, safePitch, ServerMovementState.onGround(), player.horizontalCollision));
        return true;
    }

    /**
     * 出刀之后<b>无条件</b>补一包「服务端位置 + 瞄准角」。
     *
     * <p>Grim 的 Reach 检查挂在"攻击之后第一个移动/转向包"上，候选朝向是
     * {@code (当前角, lastYaw+当前pitch, lastYaw+lastPitch)}。如果那一包迟迟不来
     * （站着不动、相机又正好等于瞄准角时，原版一个朝向包都不发，只发 OnGroundOnly），
     * 检查会被拖到后面，那时瞄准角已经掉出候选窗口 —— 它就拿相机角去量距离，
     * 偏十几度就能把 2.85 量成 3.0x，也就是那种"刚超一点"的报警。
     *
     * <p>所以出刀后立刻补这一包：它就是"攻击后的第一个 update 包"，且当前角就是瞄准角，
     * 三个候选全是瞄准角，量出来的必然是我们门限里算的那个数。
     */
    public static void snapAfterAttack(ClientPlayerEntity player, float yaw, float pitch) {
        if (player == null || player.networkHandler == null) {
            return;
        }
        ServerMovementState.ensure(player);
        float safePitch = MathHelper.clamp(pitch, -90.0F, 90.0F);
        // 和 snapAim 一样：yaw 以服务端已有的角为基准做连续性，避免 ±360 的跳变
        float safeYaw = ServerMovementState.yaw() + MathHelper.wrapDegrees(yaw - ServerMovementState.yaw());
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.Full(
                ServerMovementState.x(), ServerMovementState.y(), ServerMovementState.z(),
                safeYaw, safePitch, ServerMovementState.onGround(), player.horizontalCollision));
    }

    /**
     * Called at the head of {@code ClientPlayerEntity#sendMovementPackets}.
     *
     * <p>Vanilla decides "do I have to send a rotation" by comparing the entity rotation with
     * {@code lastYawClient/lastPitchClient}, which it only updates when it sent a packet itself.
     * After a silent snap those fields still describe the camera, so vanilla would keep quiet and
     * the server would stay rotated at the aim - that is what makes movement get corrected and
     * attacks land on a stale rotation. Re-pointing them at the rotation the server really holds
     * makes vanilla push the camera rotation at exactly the right moment, for every mode.
     */
    public static void beforeMovementPacket(ClientPlayerEntity player) {
        syncClientRotation(player);
        if (turn == null || turn.sent) return;
        if (turn.player != player || turn.world != player.getEntityWorld()) {
            reset();
            return;
        }
        priority.commit();
        turn.apply(true);
    }

    private static void syncClientRotation(ClientPlayerEntity player) {
        if (player == null || player.networkHandler == null) {
            return;
        }
        ServerMovementState.ensure(player);
        if (player instanceof ClientPlayerEntityAccessor accessor) {
            accessor.yachiyoc$setLastYawClient(ServerMovementState.yaw());
            accessor.yachiyoc$setLastPitchClient(ServerMovementState.pitch());
        }
    }

    public static void afterMovementPacket(ClientPlayerEntity player) {
        moved = true;
        if (turn == null || turn.player != player || !turn.applied) return;
        boolean firstSend = !turn.sent;
        turn.sent = true;
        if (turn.finishOnSend) {
            // Keep the camera and movement correction alive until the usual restore next tick.
            if (firstSend) turn.finish(MinecraftClient.getInstance());
            return;
        }
        // Attached rockets can sample the actor after sendMovementPackets in the same tick.
        if (turn.airborne) return;
        if (turn.appliedAtSend || turn.onlyOnSend
                || turn.source == RotationSource.MAP_PATH && turn.mode == RotationMode.LEGACY_SILENT
                || turn.mode == RotationMode.DELAY_MOVEMENT || turn.mode == RotationMode.MOVEMENT_POST) {
            turn.restore();
        }
    }

    /**
     * Rotates the server side only, with a look-only movement packet: no position is re-sent and the
     * client camera / entity rotation are untouched.
     *
     * @return true when a packet was actually sent (the server rotation changed)
     */
    private static boolean sendLook(ClientPlayerEntity player, float yaw, float pitch) {
        if (player == null || player.networkHandler == null) {
            return false;
        }
        ServerMovementState.ensure(player);
        float base = ServerMovementState.yaw();
        float safeYaw = base + MathHelper.wrapDegrees(yaw - base);
        float safePitch = MathHelper.clamp(pitch, -90.0F, 90.0F);
        if (!ServerMovementState.rotationDiffers(safeYaw, safePitch)) {
            return false;
        }
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                safeYaw, safePitch, ServerMovementState.onGround(), player.horizontalCollision));
        return true;
    }

    public static float[] anglesTo(double dx, double dy, double dz) {
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float canonical = MathHelper.wrapDegrees(
                (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        float base = player == null ? canonical : player.getYaw();
        float yaw = base + MathHelper.wrapDegrees(canonical - base);
        return new float[]{yaw, MathHelper.clamp(pitch, -90.0F, 90.0F)};
    }
}
