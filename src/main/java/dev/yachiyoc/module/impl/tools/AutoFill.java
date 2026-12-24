package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.item.ItemSwitchController;

import dev.yachiyoc.mixin.LocalScreenAccess;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.net.ServerMovementState;
import dev.yachiyoc.platform.Debug;
import dev.yachiyoc.rotation.*;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.io.IOException;
import java.util.*;

public final class AutoFill extends Module {
    private static final String ID = "auto_fill";
    enum Mode { AUTO, SETUP, PROJECTION }
    enum InitialMode { TAKE, DROP }
    private final EnumSetting<Mode> mode = add(new EnumSetting<>(ID, "mode", Mode.class, Mode.AUTO));
    private final DoubleSetting range = add(new DoubleSetting(ID, "range", 4, 1, 5, 0.1));
    private final DoubleSetting placeDelay = add(new DoubleSetting(ID, "place_delay", 2, 1, 20, 1));
    private final BoolSetting silent = add(new BoolSetting(ID, "silent", false));
    private final BoolSetting processInitial = add(new BoolSetting(ID, "process_initial", false));
    private final EnumSetting<InitialMode> initialMode =
            add(new EnumSetting<>(ID, "initial_mode", InitialMode.class, InitialMode.TAKE));
    private FillTransfer.Handling handling = FillTransfer.Handling.SKIP;
    private final EnumSetting<RotationChoice> rotation = add(new EnumSetting<>(
            ID, "rotation", RotationChoice.class, RotationChoice.FOLLOW));
    private final BoolSetting render = add(new BoolSetting(ID, "render", true));
    private final BoolSetting check = add(new BoolSetting(ID, "check", true));
    private final BoolSetting recheck = add(new BoolSetting(ID, "recheck", false));
    private final Set<String> attempted = new HashSet<>();
    private boolean repairing;
    private final Set<String> recovered = new HashSet<>();
    private ItemStack pickedUp = ItemStack.EMPTY;
    private long settleAt;
    private boolean failedPickup, returning;
    private final FillOverlay overlay = new FillOverlay();
    private final Set<String> inspected = new HashSet<>();
    private boolean inspecting;
    final FillStore store = new FillStore();
    private record Target(BlockPos pos, FillContainer type, String key, List<ItemStack> goal) {}
    private record Printed(Target target, List<BlockPos> positions, World projection, BlockState wanted,
                           BlockEntity container) {}
    private boolean linked;
    private Printed job;
    private long openUntil;
    private final Map<String, Long> retry = new HashMap<>();
    private final Set<String> verify = new HashSet<>();
    private ClientWorld world;
    private ClientPlayerEntity player;
    private Mode active;
    private String scope;
    private Target seed, pending;
    private ScreenHandler handler;
    private HandledScreen<?> hidden;
    private List<ItemStack> received;
    private List<ItemStack> expected;
    private long ticks, deadline, generation, scanAt, lastPlacement;
    private boolean changed, interacting, finishing;
    private Text lastHint;

    public AutoFill() {
        super(ID, ModuleCategory.TOOLS);
        placeDelay.description(() -> tr("delayHelp"));
        silent.description(() -> tr("silentHelp"));
        processInitial.description(() -> tr("initialHelp"));
        initialMode.visibleWhen(processInitial::get).description(() -> tr("initialModeHelp"));
        render.description(() -> tr("legend"));
        check.description(() -> tr("checkHelp"));
        recheck.description(() -> tr("inspectHelp"));
        dev.yachiyoc.render.Render3DCallbacks.register(() -> {
            if (enabled() && render.get() && world != null && world == MinecraftClient.getInstance().world)
                overlay.draw();
        });
        add(new ButtonSetting(ID, "edit", this::edit, () -> tr("edit")));
        add(new ButtonSetting(ID, "clear", this::confirmClear, () -> tr("clear")));
        RotationManager.register(RotationSource.AUTO_FILL, this::tick);
        UseBlockCallback.EVENT.register((user, level, hand, hit) -> {
            if (running() && !interacting && !SchematicPrinter.busy()
                    && level == world && user == player && hand == Hand.MAIN_HAND) {
                forget();
                if (!linked && !recheck.get() && active == Mode.AUTO && seed == null && !user.isSneaking()) {
                    var pos = hit.getBlockPos().toImmutable();
                    var state = world.getBlockState(pos);
                    var type = FillContainer.of(state);
                    if (type != null) begin(new Target(pos, type, key(type, state, pos), null));
                }
            }
            return ActionResult.PASS;
        });
    }

    static Text tr(String id, Object... args) {
        return Text.translatable("ui.yachiyoc.fill." + id, args);
    }

    public boolean busy() {
        return job != null || pending != null || interacting;
    }

    // The printer hands off one confirmed container and waits for us to release it.
    public void printed(BlockPos pos) {
        var mc = MinecraftClient.getInstance();
        if (!SchematicPrinter.linking() || !session(mc) || busy()) return;
        var state = world.getBlockState(pos);
        var type = FillContainer.of(state);
        if (type == null) return;
        try {
            var view = SchematicPrinter.projection();
            if (view == null || !view.includes(pos)) return;
            var goal = type.projected(view.world(), pos, state);
            if (empty(goal)) return;
            pos = pos.toImmutable();
            var positions = type.size() == 54 ? List.of(pos, pos.offset(ChestBlock.getFacing(state))) : List.of(pos);
            var target = new Target(pos, type, key(type, state, pos), goal);
            job = new Printed(target, positions, view.world(), view.world().getBlockState(pos), world.getBlockEntity(pos));
            // The same position may have been rebuilt since the last successful fill.
            verify.clear();
            attempted.clear();
            recovered.clear();
            retry.clear();
            scanAt = ticks + 1;
            openUntil = ticks + 20;
        } catch (ReflectiveOperationException | LinkageError e) {
            hint(tr("mod"));
        }
    }

    private boolean validJob() {
        try {
            if (!check.get() && !verify.isEmpty()) return false;
            var view = SchematicPrinter.projection();
            var t = job.target;
            if (view == null || view.world() != job.projection || view.world().getBlockState(t.pos) != job.wanted
                    || job.container == null || world.getBlockEntity(t.pos) != job.container) return false;
            for (var pos : job.positions) {
                var state = world.getBlockState(pos);
                if (!view.includes(pos) || !t.type.equals(FillContainer.of(state))
                        || !t.key.equals(key(t.type, state, pos))) return false;
            }
            return FillTransfer.equal(t.goal, t.type.projected(view.world(), t.pos, world.getBlockState(t.pos)));
        } catch (ReflectiveOperationException | LinkageError e) {
            hint(tr("mod"));
            return false;
        } catch (RuntimeException e) {
            hint(tr("error", e.toString()));
            return false;
        }
    }

    private void edit() {
        var mc = MinecraftClient.getInstance();
        try {
            mc.setScreen(new FillEditor(this, mc.currentScreen, store.rules()));
        } catch (IOException | RuntimeException e) { failure(e); }
    }

    void confirmClear() {
        var mc = MinecraftClient.getInstance();
        var parent = mc.currentScreen;
        mc.setScreen(new net.minecraft.client.gui.screen.ConfirmScreen(ok -> {
            if (ok) {
                try {
                    store.clear();
                    refresh();
                    say(tr("cleared"));
                } catch (IOException e) { failure(e); }
            }
            mc.setScreen(parent);
        }, tr("confirm"), Text.literal(FillStore.CACHE.toAbsolutePath().toString())));
    }

    void refresh() {
        lastPlacement = 0;
        retry.clear();
        verify.clear();
        inspected.clear();
        attempted.clear();
        recovered.clear();
        overlay.clear();
        lastHint = null;
        forget();
    }

    private void closeOwnedScreen() {
        var mc = MinecraftClient.getInstance();
        if (handler != null && pending != null && pending.goal != null
                && player == mc.player && world == mc.world && player.currentScreenHandler == handler
                && mc.currentScreen instanceof HandledScreen<?> screen && screen.getScreenHandler() == handler
                && handler.getCursorStack().isEmpty()) player.closeHandledScreen();
    }

    @Override public void onDisable() {
        RotationManager.release(RotationSource.AUTO_FILL);
        closeOwnedScreen();
        inspecting = false;
        refresh();
        linked = false; // Keep cursor recovery quiet while releasing a linked screen.
        seed = null;
        world = null;
        player = null;
        store.unload();
    }

    private void say(Text message) {
        if (linked) {
            if (Debug.enabled("printer")) Debug.log("printer", "Auto Fill: %s", message.getString());
            return;
        }
        var mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.sendMessage(Text.literal("[" + name().getString() + "] ").append(message), false);
    }

    private void status(String id, Target target) {
        if (!linked) player.sendMessage(tr(id, target.type.name(), target.pos.toShortString()), true);
    }

    private void hint(Text message) {
        if (!message.equals(lastHint)) say(message);
        lastHint = message;
    }

    void failure(Exception e) {
        say(tr("error", e.toString()));
        stop();
    }

    private void stop() {
        if (linked) {
            closeOwnedScreen();
            forget();
        } else setEnabled(false);
    }

    private String key(FillContainer type, BlockState state, BlockPos pos) {
        return FillStore.key(scope, type.anchor(state, pos), type);
    }

    private void begin(Target target) {
        pending = target;
        deadline = ticks + 60;
    }

    private void forget() {
        ItemSwitchController.FILL.cancel();
        generation++;
        releaseHidden();
        job = null;
        pending = null;
        handler = null;
        received = null;
        expected = null;
        changed = finishing = false;
        repairing = false;
        handling = FillTransfer.Handling.SKIP;
        pickedUp = ItemStack.EMPTY;
        settleAt = 0;
        failedPickup = returning = false;
        scanAt = ticks + 5;
    }

    public <T extends ScreenHandler> boolean trySilentOpen(MinecraftClient mc, ScreenHandlerType<T> type,
                                                         int syncId, Text title) {
        if (!running() || !silent.get() || pending == null || pending.goal == null || hidden != null
                || handler != null || ticks >= deadline || syncId == 0 || type != pending.type.handler()
                || mc.player != player || mc.world != world || mc.currentScreen != null
                || player.currentScreenHandler != player.playerScreenHandler) return false;
        var provider = LocalScreenAccess.yachiyoc$provider(type);
        if (provider == null) return false;
        var inventory = player.getInventory();
        var screen = provider.create(type.create(syncId, inventory), inventory, title);
        if (!(screen instanceof HandledScreen<?> container)) return false;
        // Keep the normal screen for cursor recovery, but never install or render it.
        hidden = container;
        player.currentScreenHandler = container.getScreenHandler();
        return true;
    }

    private void releaseHidden() {
        if (hidden == null) return;
        var screen = hidden;
        hidden = null;
        var mc = MinecraftClient.getInstance();
        var h = screen.getScreenHandler();
        if (mc.world != world || mc.player != player || player.currentScreenHandler != h) return;
        if (!h.getCursorStack().isEmpty() && player.isAlive()) {
            mc.setScreen(screen);
            say(tr("cursorRecovery"));
        } else {
            // Vanilla closeHandledScreen also closes unrelated screens (chat, inventory, etc.).
            player.networkHandler.sendPacket(new CloseHandledScreenC2SPacket(h.syncId));
            player.currentScreenHandler = player.playerScreenHandler;
        }
    }

    // Only a full server inventory can authorize clicks or mark a record verified.
    public void inventory(InventoryS2CPacket packet) {
        if (!running() || pending == null || player == null || packet.syncId() == 0 || handler != null) return;
        var h = player.currentScreenHandler;
        if (h.syncId != packet.syncId() || h.getType() != pending.type.handler()
                || packet.contents().size() != h.slots.size() || !packet.cursorStack().isEmpty()) return;
        handler = h;
        received = packet.contents().subList(0, pending.type.size()).stream().map(ItemStack::copy).toList();
    }

    private boolean running() {
        return linked == SchematicPrinter.linking() && (linked || enabled());
    }

    private boolean session(MinecraftClient mc) {
        boolean link = SchematicPrinter.linking();
        if (!enabled() && !link) {
            if (linked) onDisable();
            return false;
        }
        boolean reset = world != mc.world || player != mc.player || (!link && active != mode.get());
        if (reset || linked != link) {
            if (reset) onDisable();
            else {
                // Switching the printer link suspends the standalone sample without replacing it.
                closeOwnedScreen();
                refresh();
                inspecting = false;
            }
            linked = link;
            world = mc.world;
            player = mc.player;
            active = mode.get();
            if (world != null && player != null) {
                scope = FillStore.scope(mc);
                if (!linked && active == Mode.AUTO && seed == null && !recheck.get()) say(tr("choose"));
            }
        }
        return world != null && player != null && mc.interactionManager != null;
    }

    private void tick(MinecraftClient mc) {
        if (!session(mc)) return;
        ticks++;
        try {
            if (linked) {
                if (job == null) return;
                if ((pending == null && ticks >= openUntil) || !validJob()) {
                    closeOwnedScreen();
                    forget();
                    return;
                }
            } else if (inspecting != recheck.get()) {
                closeOwnedScreen();
                refresh();
                inspecting = recheck.get();
                if (inspecting) say(tr("inspectHelp"));
                else if (active == Mode.AUTO && seed == null) say(tr("choose"));
            }
            if (!check.get()) verify.clear();
            if (!linked && render.get() && ticks % 5 == 0) overlay.update(mc, store, scope);
            if (pending != null) process(mc);
            else if (ticks >= scanAt && ready(mc) && !RotationManager.blocked(RotationSource.AUTO_FILL)) {
                scanAt = ticks + 5;
                scan(mc);
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            say(tr("mod"));
            stop();
        } catch (IOException | RuntimeException e) { failure(e); }
    }

    private boolean ready(MinecraftClient mc) {
        if (!running() || SchematicPrinter.busy() || mc.world != world || mc.player != player
                || mc.interactionManager == null) return false;
        if (linked && (job == null || mc.isPaused() || mc.getCameraEntity() != player || player.hasVehicle()
                || player.isGliding() || player.isSleeping() || mc.interactionManager.isBreakingBlock())) return false;
        return (linked || mode.get() == active && recheck.get() == inspecting)
                && mc.currentScreen == null && mc.getOverlay() == null && player.isAlive()
                && player.currentScreenHandler == player.playerScreenHandler
                && player.currentScreenHandler.getCursorStack().isEmpty()
                && !player.isSneaking() && !player.isUsingItem() && !player.isSpectator()
                && !mc.options.sneakKey.isPressed() && !mc.options.useKey.isPressed()
                && !mc.options.attackKey.isPressed();
    }

    private double reach() { return Math.min(range.get(), player.getBlockInteractionRange()); }

    private BlockHitResult ray(BlockPos pos, Vec3d direction) {
        Vec3d eye = player.getEyePos();
        var hit = world.raycast(new RaycastContext(eye, eye.add(direction.multiply(reach())),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos) ? hit : null;
    }

    private void scan(MinecraftClient mc) throws ReflectiveOperationException, IOException {
        boolean standalone = !linked && !inspecting;
        if (standalone && active == Mode.AUTO && seed == null) return;
        World projection = standalone && active == Mode.PROJECTION ? FillContainer.projection() : null;
        if (standalone && active == Mode.SETUP && store.rules().values().stream().allMatch(AutoFill::empty)) {
            hint(tr("configure"));
            return;
        }
        retry.values().removeIf(time -> time <= ticks);
        Vec3d eye = player.getEyePos();
        double r = reach(), best = Double.MAX_VALUE;
        Target target = null;
        Vec3d aim = null;
        boolean projected = false;
        var positions = linked ? job.positions
                : BlockPos.iterate(BlockPos.ofFloored(eye.subtract(r,r,r)), BlockPos.ofFloored(eye.add(r,r,r)));
        for (BlockPos pos : positions) {
            BlockState state = world.getBlockState(pos);
            FillContainer type = FillContainer.of(state);
            if (type == null) continue;
            String key = key(type, state, pos);
            List<ItemStack> goal;
            if (linked) {
                goal = job.target.goal;
            } else if (inspecting) {
                if (inspected.contains(key) && !verify.contains(key)) continue;
                var record = store.entry(key);
                if (record == null) continue;
                goal = record.goal();
            } else {
                goal = switch (active) {
                    case AUTO -> type.equals(seed.type) && !key.equals(seed.key) ? seed.goal : null;
                    case SETUP -> store.rules().get(type.id());
                    case PROJECTION -> type.projected(projection, pos, state);
                };
                if (empty(goal) || goal.size() != type.size()) continue;
                projected = true;
                var record = store.entry(key);
                if (record != null && !FillTransfer.equal(record.goal(), goal)) {
                    verify.remove(key);
                    attempted.remove(key);
                } else if (!verify.contains(key) && record != null && record.status() == FillStore.Status.MISMATCH
                        && (!check.get() || attempted.contains(key))) continue;
                if (!verify.contains(key) && record != null && record.status() != FillStore.Status.MISMATCH
                        && FillTransfer.equal(record.slots(), goal)) continue;
            }
            if (retry.containsKey(key)) continue;
            var shape = state.getOutlineShape(world, pos);
            if (shape.isEmpty()) continue;
            var delta = shape.getBoundingBox().offset(pos).getCenter().subtract(eye);
            var hit = ray(pos, delta.normalize());
            if (hit == null) continue;
            double score = eye.squaredDistanceTo(hit.getPos()) - (verify.contains(key) ? 100 : 0);
            if (score < best) {
                best = score;
                aim = delta;
                target = new Target(pos.toImmutable(), type, key, goal);
            }
        }
        if (standalone && active == Mode.PROJECTION && !projected) hint(tr("noData"));
        if (target != null) open(mc, target, aim);
    }

    private static boolean empty(List<ItemStack> items) {
        return items == null || items.stream().allMatch(ItemStack::isEmpty);
    }

    private void open(MinecraftClient mc, Target target, Vec3d aim) {
        var state = world.getBlockState(target.pos);
        long request = ++generation;
        var turn = linked ? SchematicPrinter.rotationMode() : RotationManager.resolve(rotation.get());
        float[] angles = RotationManager.anglesTo(aim.x, aim.y, aim.z);
        Runnable click = () -> {
            if (generation != request || !ready(mc) || pending != null || world.getBlockState(target.pos) != state
                    || !player.canInteractWithBlockAt(target.pos, 0)) return;
            if (linked && (turn != SchematicPrinter.rotationMode() || !validJob()
                    || turn != RotationMode.NONE && (!ServerMovementState.hasSnapshot(player)
                    || ServerMovementState.rotationDiffers(angles[0], angles[1])))) return;
            var hit = ray(target.pos, linked && turn != RotationMode.NONE ? Vec3d.fromPolar(ServerMovementState.pitch(), ServerMovementState.yaw())
                    : Vec3d.fromPolar(angles[1], angles[0]));
            if (hit == null) return;
            begin(target);
            interacting = true;
            try {
                if (mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit).isAccepted())
                    player.swingHand(Hand.MAIN_HAND);
                else if (linked) forget();
            } finally { interacting = false; }
        };
        if (turn == RotationMode.DELAY_MOVEMENT || turn == RotationMode.MOVEMENT_POST)
            RotationManager.runAfterMovementAim(RotationSource.AUTO_FILL, angles[0], angles[1], click);
        else RotationManager.run(RotationSource.AUTO_FILL, turn, angles[0], angles[1], click);
    }

    private void process(MinecraftClient mc) throws IOException, ReflectiveOperationException {
        Target t = pending;
        if (hidden != null && (mc.currentScreen != null || player.currentScreenHandler != hidden.getScreenHandler())) {
            forget();
            return;
        }
        var state = world.getBlockState(t.pos);
        if (!player.isAlive() || player.isSpectator() || !player.canInteractWithBlockAt(t.pos, 0)
                || !t.type.equals(FillContainer.of(state)) || !t.key.equals(key(t.type, state, t.pos))) {
            if (linked) closeOwnedScreen();
            forget();
            return;
        }
        if (handler == null) {
            if (ticks >= deadline || (mc.currentScreen != null && (!(mc.currentScreen instanceof HandledScreen<?>)
                    || player.currentScreenHandler == player.playerScreenHandler
                    || player.currentScreenHandler.getType() != t.type.handler()))) {
                retry.put(t.key, ticks + 200);
                forget();
            }
            return;
        }
        var current = hidden == null ? mc.currentScreen : hidden;
        if (!(current instanceof HandledScreen<?> screen) || screen.getScreenHandler() != handler
                || handler != player.currentScreenHandler) {
            retry.put(t.key, ticks + 200);
            forget();
            return;
        }
        if (!handler.getCursorStack().isEmpty() || settleAt != 0) {
            settleCursor(mc);
            return;
        }
        if (finishing) {
            finish();
            return;
        }
        if (t.goal == null) {
            if (empty(received)) {
                say(tr("empty"));
                forget();
                return;
            }
            store.record(t.key, received, received, true);
            seed = new Target(t.pos, t.type, t.key, received);
            say(tr("learned", t.type.name(), t.pos.toShortString()));
            finish();
            return;
        }
        if (!linked && !inspecting && active == Mode.PROJECTION && !FillTransfer.equal(t.goal,
                t.type.projected(FillContainer.projection(), t.pos, state))) {
            finish();
            return;
        }
        if (received != null) {
            boolean verifying = verify.remove(t.key);
            if (inspecting) inspected.add(t.key);
            if (FillTransfer.equal(received, t.goal)) {
                store.record(t.key, t.goal, received, true);
                attempted.remove(t.key);
                recovered.remove(t.key);
                status("done", t);
                finish();
                return;
            }
            var record = linked ? null : store.entry(t.key);
            boolean knownError = record != null && record.status() == FillStore.Status.MISMATCH
                    && FillTransfer.equal(record.goal(), t.goal);
            if (inspecting || verifying || knownError) {
                store.record(t.key, t.goal, received, true);
                if ((!inspecting && !check.get()) || empty(t.goal) || attempted.contains(t.key)) {
                    say(tr(attempted.contains(t.key) ? "repairFailed" : "different", t.type.name(), t.pos.toShortString()));
                    finish();
                    return;
                }
                repairing = true;
                if (!linked) handling = FillTransfer.Handling.TAKE;
            } else if (!linked && record == null) {
                handling = initialHandling();
            }
            expected = received;
            received = null;
            deadline = ticks + 2400;
        }
        if (repairing && !inspecting && !check.get()) {
            finish();
            return;
        }
        if (!repairing && handling != FillTransfer.Handling.SKIP && handling != initialHandling()) {
            finish();
            return;
        }
        // The placement interval applies only to transfers.
        if (!placementDue(ticks, lastPlacement) && !FillTransfer.equal(expected, t.goal)) {
            // Extra waiting beyond the original two-tick cadence must not exhaust the fill timeout.
            if (ticks - lastPlacement >= 2) deadline++;
            return;
        }
        if (expected != null) {
            for (int i = 0; i < expected.size(); i++) {
                if (!ItemStack.areEqual(expected.get(i), handler.getSlot(i).getStack())) {
                    skip(tr("rejected").getString());
                    finish();
                    return;
                }
            }
        }
        FillTransfer.Move next;
        try {
            next = FillTransfer.next(mc, handler, t.goal, handling);
        } catch (IllegalArgumentException e) {
            skip(e.getMessage());
            finish();
            return;
        }
        if (next == null || ticks >= deadline) {
            if (next == null && changed) {
                store.record(t.key, t.goal, expected, false);
                if (!check.get()) status("placed", t);
            }
            finish();
            return;
        }
        // Reserve the whole move before changing verification state or picking up a stack.
        if (!ItemSwitchController.FILL.acquire()) {
            deadline++;
            return;
        }
        if (repairing && !changed) {
            attempted.add(t.key);
            status("repairing", t);
        }
        changed = true;
        boolean moved;
        if (next.drop()) {
            pickedUp = ItemStack.EMPTY;
            moved = handling == FillTransfer.Handling.DROP && FillTransfer.drop(mc, handler, next, t.goal);
        } else {
            boolean quick = FillTransfer.wholeReturn(handler, next, t.goal);
            pickedUp = quick ? ItemStack.EMPTY : handler.getSlot(next.from()).getStack().copy();
            moved = FillTransfer.move(mc, handler, next, quick);
        }
        if (!moved) {
            if (!handler.getCursorStack().isEmpty()) {
                failedPickup = true;
                settleCursor(mc);
                return;
            }
            say(tr("interrupted"));
            stop();
        } else {
            lastPlacement = ticks;
            expected = handler.slots.subList(0, t.type.size()).stream().map(s -> s.getStack().copy()).toList();
        }
    }

    private FillTransfer.Handling initialHandling() {
        if (!processInitial.get()) return FillTransfer.Handling.SKIP;
        return initialMode.get() == InitialMode.DROP ? FillTransfer.Handling.DROP : FillTransfer.Handling.TAKE;
    }

    private void settleCursor(MinecraftClient mc) {
        // Never take over a player's cursor in a visible screen. A failed synchronous
        // pickup is ours; late server corrections are only recoverable in silent mode.
        if (hidden == null && !failedPickup) {
            forget();
            return;
        }
        if (settleAt == 0) settleAt = ticks + 5;
        if (ticks < settleAt) return;
        if (handler.getCursorStack().isEmpty()) {
            settleAt = 0;
            if (!returning && !failedPickup) return; // Transient server update cleared itself.
            if (!recovered.add(pending.key)) {
                say(tr("interrupted"));
                stop();
                return;
            }
            // Reload authoritative slots before resuming. Never cache the interrupted batch.
            inspected.remove(pending.key);
            attempted.remove(pending.key);
            if (hidden == null) player.closeHandledScreen();
            forget();
            return;
        }
        if (!returning && !recovered.contains(pending.key) && !ItemSwitchController.FILL.acquire()) return;
        if (!returning && !recovered.contains(pending.key)
                && FillTransfer.stowCursor(mc, handler, pickedUp)) {
            returning = true;
            settleAt = ticks + 5;
            return;
        }
        // No safe destination or rejected return: expose the original screen instead of dropping items.
        retry.put(pending.key, ticks + 200);
        if (hidden == null) say(tr("cursorRecovery"));
        forget();
    }

    boolean placementDue(long now, long previous) {
        return previous == 0 || now - previous >= placeDelay.get().intValue();
    }

    private void skip(String reason) {
        hint(tr("skip", pending.pos.toShortString(), reason));
        retry.put(pending.key, ticks + 200);
    }

    private void finish() {
        // An automated close is also a container operation. Do not repeat a
        // verification or a completed transfer while waiting for quiet input.
        if (hidden != null && !ItemSwitchController.FILL.acquire()) {
            finishing = true;
            return;
        }
        boolean recheck = changed && check.get() && (!linked || !retry.containsKey(pending.key));
        if (recheck) verify.add(pending.key);
        var next = recheck ? job : null;
        if (hidden == null) player.closeHandledScreen();
        forget();
        if (next != null) {
            job = next;
            openUntil = ticks + 20;
        }
    }
}
