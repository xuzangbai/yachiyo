package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.rotation.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket;
import net.minecraft.screen.ScreenHandler;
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
    private final EnumSetting<Mode> mode = add(new EnumSetting<>(ID, "mode", Mode.class, Mode.AUTO));
    private final DoubleSetting range = add(new DoubleSetting(ID, "range", 4, 1, 5, 0.1));
    private final EnumSetting<RotationChoice> rotation = add(new EnumSetting<>(
            ID, "rotation", RotationChoice.class, RotationChoice.FOLLOW));
    private final BoolSetting render = add(new BoolSetting(ID, "render", true));
    private final BoolSetting check = add(new BoolSetting(ID, "check", true));
    private final BoolSetting recheck = add(new BoolSetting(ID, "recheck", false));
    private final FillOverlay overlay = new FillOverlay();
    private final Set<String> inspected = new HashSet<>();
    private boolean inspecting;
    final FillStore store = new FillStore();
    private record Target(BlockPos pos, FillContainer type, String key, List<ItemStack> goal) {}
    private final Map<String, Long> retry = new HashMap<>();
    private final Set<String> verify = new HashSet<>();
    private ClientWorld world;
    private ClientPlayerEntity player;
    private Mode active;
    private String scope;
    private Target seed, pending;
    private ScreenHandler handler;
    private List<ItemStack> received;
    private List<ItemStack> expected;
    private long ticks, deadline, generation, scanAt;
    private boolean changed, interacting;
    private Text lastHint;

    public AutoFill() {
        super(ID, ModuleCategory.TOOLS);
        render.description(() -> tr("legend"));
        check.description(() -> tr("checkHelp"));
        recheck.description(() -> tr("inspectHelp"));
        dev.yachiyoc.render.Render3DCallbacks.register(() -> {
            if (enabled() && render.get() && world != null && world == MinecraftClient.getInstance().world)
                overlay.draw();
        });
        add(new ButtonSetting(ID, "edit", this::edit, () -> tr("edit")));
        add(new ButtonSetting(ID, "clear", this::confirmClear, () -> tr("clear")));
        ClientTickEvents.START_CLIENT_TICK.register(this::tick);
        UseBlockCallback.EVENT.register((user, level, hand, hit) -> {
            if (enabled() && !interacting && level == world && user == player && hand == Hand.MAIN_HAND) {
                generation++;
                forget();
                if (!recheck.get() && active == Mode.AUTO && seed == null && !user.isSneaking()) {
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
        generation++;
        retry.clear();
        verify.clear();
        inspected.clear();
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
        closeOwnedScreen();
        inspecting = false;
        refresh();
        seed = null;
        world = null;
        player = null;
        store.unload();
    }

    private void say(Text message) {
        var mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.sendMessage(Text.literal("[" + name().getString() + "] ").append(message), false);
    }

    private void hint(Text message) {
        if (!message.equals(lastHint)) say(message);
        lastHint = message;
    }

    void failure(Exception e) {
        say(tr("error", e.toString()));
        setEnabled(false);
    }

    private String key(FillContainer type, BlockState state, BlockPos pos) {
        return FillStore.key(scope, type.anchor(state, pos), type);
    }

    private void begin(Target target) {
        pending = target;
        deadline = ticks + 60;
    }

    private void forget() {
        pending = null;
        handler = null;
        received = null;
        expected = null;
        changed = false;
        scanAt = ticks + 5;
    }

    // Only a full server inventory can authorize clicks or mark a record verified.
    public void inventory(InventoryS2CPacket packet) {
        if (!enabled() || pending == null || player == null || packet.syncId() == 0 || handler != null) return;
        var h = player.currentScreenHandler;
        if (h.syncId != packet.syncId() || h.getType() != pending.type.handler()
                || packet.contents().size() != h.slots.size() || !packet.cursorStack().isEmpty()) return;
        handler = h;
        received = packet.contents().subList(0, pending.type.size()).stream().map(ItemStack::copy).toList();
    }

    private void tick(MinecraftClient mc) {
        if (!enabled()) return;
        ticks++;
        if (world != mc.world || player != mc.player || active != mode.get()) {
            onDisable();
            world = mc.world;
            player = mc.player;
            active = mode.get();
            if (world != null && player != null) {
                scope = FillStore.scope(mc);
                if (active == Mode.AUTO && !recheck.get()) say(tr("choose"));
            }
        }
        if (world == null || player == null || mc.interactionManager == null) return;
        try {
            if (inspecting != recheck.get()) {
                closeOwnedScreen();
                refresh();
                inspecting = recheck.get();
                if (inspecting) say(tr("inspectHelp"));
                else if (active == Mode.AUTO && seed == null) say(tr("choose"));
            }
            if (!check.get()) verify.clear();
            if (render.get() && ticks % 5 == 0) overlay.update(mc, store, scope);
            if (pending != null) process(mc);
            else if (ticks >= scanAt && ready(mc) && !RotationManager.hasPendingAttack()) {
                scanAt = ticks + 5;
                scan(mc);
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            say(tr("mod"));
            setEnabled(false);
        } catch (IOException | RuntimeException e) { failure(e); }
    }

    private boolean ready(MinecraftClient mc) {
        return enabled() && mc.world == world && mc.player == player && mode.get() == active && recheck.get() == inspecting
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
        if (!inspecting && active == Mode.AUTO && seed == null) return;
        World projection = !inspecting && active == Mode.PROJECTION ? FillContainer.projection() : null;
        if (!inspecting && active == Mode.SETUP && store.rules().values().stream().allMatch(AutoFill::empty)) {
            hint(tr("configure"));
            return;
        }
        retry.values().removeIf(time -> time <= ticks);
        Vec3d eye = player.getEyePos();
        double r = reach(), best = Double.MAX_VALUE;
        Target target = null;
        Vec3d aim = null;
        boolean projected = false;
        for (BlockPos pos : BlockPos.iterate(BlockPos.ofFloored(eye.subtract(r,r,r)), BlockPos.ofFloored(eye.add(r,r,r)))) {
            BlockState state = world.getBlockState(pos);
            FillContainer type = FillContainer.of(state);
            if (type == null) continue;
            String key = key(type, state, pos);
            List<ItemStack> goal;
            if (inspecting) {
                if (inspected.contains(key)) continue;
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
        if (!inspecting && active == Mode.PROJECTION && !projected) hint(tr("noData"));
        if (target != null) open(mc, target, aim);
    }

    private static boolean empty(List<ItemStack> items) {
        return items == null || items.stream().allMatch(ItemStack::isEmpty);
    }

    private void open(MinecraftClient mc, Target target, Vec3d aim) {
        var state = world.getBlockState(target.pos);
        long request = ++generation;
        var turn = RotationManager.resolve(rotation.get());
        float[] angles = RotationManager.anglesTo(aim.x, aim.y, aim.z);
        Runnable click = () -> {
            if (generation != request || !ready(mc) || pending != null || world.getBlockState(target.pos) != state
                    || !player.canInteractWithBlockAt(target.pos, 0)) return;
            var hit = ray(target.pos, Vec3d.fromPolar(angles[1], angles[0]));
            if (hit == null) return;
            begin(target);
            interacting = true;
            try {
                if (mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit).isAccepted())
                    player.swingHand(Hand.MAIN_HAND);
            } finally { interacting = false; }
        };
        if (turn == RotationMode.DELAY_MOVEMENT || turn == RotationMode.MOVEMENT_POST)
            RotationManager.runAfterMovementAim(angles[0], angles[1], click);
        else RotationManager.run(turn, angles[0], angles[1], click);
    }

    private void process(MinecraftClient mc) throws IOException, ReflectiveOperationException {
        Target t = pending;
        var state = world.getBlockState(t.pos);
        if (!player.isAlive() || player.isSpectator() || !player.canInteractWithBlockAt(t.pos, 0)
                || !t.type.equals(FillContainer.of(state)) || !t.key.equals(key(t.type, state, t.pos))) {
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
        if (!(mc.currentScreen instanceof HandledScreen<?> screen) || screen.getScreenHandler() != handler
                || handler != player.currentScreenHandler || !handler.getCursorStack().isEmpty()) {
            retry.put(t.key, ticks + 200);
            forget();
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
        // Read-only review is independent of the active mode, supplies and current schematic.
        if (inspecting) {
            store.record(t.key, t.goal, received, true);
            inspected.add(t.key);
            if (FillTransfer.equal(t.goal, received))
                player.sendMessage(tr("done", t.type.name(), t.pos.toShortString()), true);
            else say(tr("different", t.type.name(), t.pos.toShortString()));
            finish();
            return;
        }
        if (active == Mode.PROJECTION && !FillTransfer.equal(t.goal,
                t.type.projected(FillContainer.projection(), t.pos, state))) {
            finish();
            return;
        }
        if (received != null) {
            boolean verifying = verify.remove(t.key);
            if (verifying || FillTransfer.equal(received, t.goal)) {
                store.record(t.key, t.goal, received, true);
                if (!FillTransfer.equal(received, t.goal)) skip(tr("rejected").getString());
                else player.sendMessage(tr("done", t.type.name(), t.pos.toShortString()), true);
                finish();
                return;
            }
            expected = received;
            received = null;
            deadline = ticks + 2400;
        }
        if (ticks % 2 != 0) return;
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
            next = FillTransfer.next(mc, handler, t.goal);
        } catch (IllegalArgumentException e) {
            skip(e.getMessage());
            finish();
            return;
        }
        if (next == null || ticks >= deadline) {
            if (next == null && changed) {
                store.record(t.key, t.goal, expected, false);
                if (!check.get()) player.sendMessage(tr("placed", t.type.name(), t.pos.toShortString()), true);
            }
            finish();
            return;
        }
        changed = true;
        if (!FillTransfer.move(mc, handler, next)) {
            say(tr("interrupted"));
            setEnabled(false);
        } else {
            expected = handler.slots.subList(0, t.type.size()).stream().map(s -> s.getStack().copy()).toList();
        }
    }

    private void skip(String reason) {
        hint(tr("skip", pending.pos.toShortString(), reason));
        retry.put(pending.key, ticks + 200);
    }

    private void finish() {
        if (changed && check.get()) verify.add(pending.key);
        player.closeHandledScreen();
        forget();
    }
}
