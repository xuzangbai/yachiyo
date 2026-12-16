package dev.yachiyoc.module.impl.tools.printer;

import com.google.gson.JsonElement;
import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.combat.GhostHand;
import dev.yachiyoc.mixin.ClientWorldAccessor;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.impl.combat.Aura;
import dev.yachiyoc.module.impl.tools.AutoFill;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import dev.yachiyoc.module.impl.tools.SchematicView;
import dev.yachiyoc.module.impl.tools.elytra.AutoElytra;
import dev.yachiyoc.module.impl.tools.printer.PrintInventory.Source;
import dev.yachiyoc.module.impl.tools.printer.PrintInventory.SwitchMode;
import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Plan;
import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Target;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.net.ServerMovementState;
import dev.yachiyoc.platform.Debug;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.render.Render;
import dev.yachiyoc.render.Render3DCallbacks;
import dev.yachiyoc.render.ShapeMode;
import dev.yachiyoc.rotation.RotationChoice;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

import java.util.*;

public final class SchematicPrinter extends Module {
    private static final String ID = "schematic_printer";
    private enum Order { BOTTOM_UP, NEAREST }
    private final EnumSetting<RotationChoice> rotation = add(new EnumSetting<>(ID, "rotation",
            RotationChoice.class, RotationChoice.FOLLOW));
    private final DoubleSetting range = add(new DoubleSetting(ID, "range", 5, 1, 5, 0.1));
    private final DoubleSetting delay = add(new DoubleSetting(ID, "delay", 5, 1, 20, 1));
    private final EnumSetting<Order> order = add(new EnumSetting<>(ID, "order", Order.class, Order.BOTTOM_UP));
    private final BoolSetting layers = add(new BoolSetting(ID, "layers", true));
    private final RegistryListSetting filter = add(new RegistryListSetting(ID, "filter", RegistryKind.BLOCK, List.of()));
    private final BoolSetting sneak = add(new BoolSetting(ID, "sneak", true));
    private final BoolSetting adjust = add(new BoolSetting(ID, "adjust", true));
    private final BoolSetting correctFacing = add(new BoolSetting(ID, "correct_facing", true));
    private final BoolSetting liquids = add(new BoolSetting(ID, "liquids", true));
    private final BoolSetting swing = add(new BoolSetting(ID, "swing", true));
    private final EnumSetting<SwitchMode> switchMode = add(new EnumSetting<>(ID, "switch_mode",
            SwitchMode.class, SwitchMode.SILENT));
    private final BoolSetting swapInventory = add(new BoolSetting(ID, "swap_inventory", true));
    private final DoubleSetting refillSlot = add(new DoubleSetting(ID, "refill_slot", 0, 0, 9, 1));
    private final BoolSetting restore = add(new BoolSetting(ID, "restore", false));
    private final BoolSetting similar = add(new BoolSetting(ID, "similar", false));
    private final BoolSetting custom = add(new BoolSetting(ID, "custom", false));
    private final PrintMaterials replacements = add(new PrintMaterials(ID));
    private final ButtonSetting edit = add(replacements.button());
    private final BoolSetting autoFill = add(new BoolSetting(ID, "auto_fill", false));
    private final BoolSetting render = add(new BoolSetting(ID, "render", true));
    private final ColorSetting successColor = add(new ColorSetting(ID, "success_color", 0xFF00FF00));
    private final ColorSetting failColor = add(new ColorSetting(ID, "fail_color", 0xFFFF0000));

    private static SchematicPrinter instance;
    private final PrintInventory inventory = new PrintInventory();
    private final Map<BlockPos, Long> retry = new HashMap<>();
    private final Map<BlockPos, Marker> markers = new HashMap<>();
    private record Marker(Box box, int color, long until) {}
    private record Pending(Target target, int sequence, long sent, boolean fill) {}
    private ClientWorld world;
    private ClientPlayerEntity player;
    private Plan plan;
    private Plan continuation;
    private Pending pending;
    private boolean crouch;
    private int acknowledged;
    private int scanOffset;
    private long ticks, next, expires;

    public SchematicPrinter() {
        super(ID, ModuleCategory.TOOLS);
        instance = this;
        group("printer_place", rotation, correctFacing, sneak, adjust, liquids, swing);
        correctFacing.visibleWhen(() -> rotationMode() != RotationMode.NONE);
        group("printer_items", switchMode, swapInventory, refillSlot, restore, similar, custom, edit, autoFill);
        group("printer_scan", range, delay, order, layers, filter);
        group("printer_render", render, successColor, failColor);
        swapInventory.visibleWhen(() -> switchMode.get() != SwitchMode.HAND);
        refillSlot.visibleWhen(() -> switchMode.get() == SwitchMode.NORMAL && swapInventory.get());
        restore.visibleWhen(() -> switchMode.get() == SwitchMode.NORMAL);
        edit.visibleWhen(custom::get);
        successColor.visibleWhen(render::get);
        failColor.visibleWhen(render::get);
        for (var setting : settings()) if (setting.owner().equals(ID) && setting != replacements)
            setting.description(() -> Text.translatable(setting.translationKey() + ".description"));
        ClientTickEvents.START_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            inventory.disconnected();
            onDisable();
        });
        Render3DCallbacks.register(this::draw);
    }

    @Override public boolean toggleFeedback() { return false; }

    public static RotationMode rotationMode() {
        return RotationManager.resolve(instance == null ? RotationChoice.FOLLOW : instance.rotation.get());
    }

    private Source source() {
        if (switchMode.get() == SwitchMode.HAND) return Source.HAND;
        return swapInventory.get() ? Source.INVENTORY : Source.HOTBAR;
    }

    // Old profiles used a single source enum. Never silently broaden an explicit material restriction.
    public void loadLegacySettings(Map<String, JsonElement> values) {
        var oldSource = values.get("source");
        if (oldSource != null && oldSource.isJsonPrimitive() && !values.containsKey("switch_mode")) {
            String name = oldSource.getAsString();
            switchMode.set("HAND".equals(name) ? SwitchMode.HAND : SwitchMode.SILENT);
            if (!values.containsKey("swap_inventory")) swapInventory.set("INVENTORY".equals(name));
        }
        var oldRotation = values.get("rotation");
        if (oldRotation != null && oldRotation.isJsonPrimitive()) {
            switch (oldRotation.getAsString()) {
                case "SMOOTH" -> rotation.set(RotationChoice.FOLLOW);
                case "SILENT" -> rotation.set(RotationChoice.DELAY_MOVEMENT);
                case "MANUAL" -> rotation.set(RotationChoice.NONE);
            }
        }
    }

    public static boolean linking() {
        return instance != null && instance.enabled() && instance.autoFill.get();
    }

    public static boolean busy() {
        return instance != null && instance.enabled() && (instance.plan != null || instance.pending != null);
    }

    public static SchematicView projection() throws ReflectiveOperationException {
        return instance == null || !instance.enabled() ? null : SchematicView.current(instance.layers.get());
    }

    public static boolean wantsSneak(Input input) {
        return instance != null && instance.enabled() && instance.crouch && instance.player != null
                && instance.player.input == input && MinecraftClient.getInstance().currentScreen == null;
    }

    public static void acknowledge(int sequence) {
        if (instance != null && instance.pending != null && sequence >= instance.pending.sequence)
            instance.acknowledged = sequence;
    }

    private static AutoFill fill() {
        return (AutoFill) YachiyoC.modules().byId("auto_fill");
    }

    private void release() {
        plan = null;
        crouch = false;
        inventory.release(player, restore.get());
    }

    @Override public void onDisable() {
        release();
        continuation = null;
        pending = null;
        retry.clear();
        markers.clear();
        next = 0;
        scanOffset = 0;
        world = null;
        player = null;
    }

    private boolean ready(MinecraftClient mc) {
        if (!enabled() || mc.world != world || mc.player != player || player == null || world == null
                || mc.interactionManager == null || mc.getCameraEntity() != player || mc.isPaused()
                || mc.currentScreen != null || mc.getOverlay() != null || player.isSpectator() || !player.isAlive()
                || player.hasVehicle() || player.isGliding() || player.isSleeping() || !player.getAbilities().allowModifyWorld
                || player.isUsingItem() || mc.options.useKey.isPressed() || mc.options.attackKey.isPressed()
                || player.currentScreenHandler != player.playerScreenHandler || !player.playerScreenHandler.getCursorStack().isEmpty()
                || mc.interactionManager.isBreakingBlock() || FakeAdmin.isLocalManager(mc.interactionManager)
                || GhostHand.silentBusy(player) || fill().busy()) return false;
        var modules = YachiyoC.modules();
        return !(modules.byId("aura") instanceof Aura aura && aura.hasAttackTarget())
                && !(modules.byId("auto_elytra") instanceof AutoElytra ship && ship.needsHand());
    }

    private void tick(MinecraftClient mc) {
        if (world != mc.world || player != mc.player || !enabled()) {
            if (world != null || player != null) onDisable();
            if (!enabled()) return;
            world = mc.world;
            player = mc.player;
        }
        if (world == null || player == null) return;
        ticks++;
        markers.values().removeIf(marker -> marker.until <= ticks);
        try {
            if (pending != null) {
                settle();
                holdAim(mc);
                return;
            }
            if (ticks < next || inventory.restoring()) {
                holdAim(mc);
                return;
            }
            continuation = null;
            if (inventory.overridden(player.getInventory())) {
                release();
                next = ticks + 8;
                return;
            }
            if (!ready(mc) || RotationManager.hasPendingAttack()) {
                release();
                return;
            }
            var view = projection();
            if (view == null) {
                release();
                next = ticks + 10;
                return;
            }
            var planner = planner();
            if (plan == null) {
                plan = search(view, planner);
                if (plan == null) {
                    release();
                    next = ticks + (scanOffset == 0 ? 4 : 1);
                    return;
                }
                expires = ticks + 50;
            }
            prepare(mc, view, planner);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            fail(error);
        }
    }

    private void fail(Throwable error) {
        Debug.log("printer", "Printer stopped: %s", error);
        setEnabled(false);
    }

    private double reach() { return Math.min(range.get(), player.getBlockInteractionRange()); }

    // Use one continuous aim when tuning the same block or adding another layer.
    private void holdAim(MinecraftClient mc) {
        if (continuation == null) return;
        var t = continuation.target();
        var state = world.getBlockState(t.pos());
        var mode = rotationMode();
        if (!ready(mc) || mode == RotationMode.NONE || mode == RotationMode.LEGACY_SILENT
                || inventory.overridden(player.getInventory()) || !state.isOf(t.wanted().getBlock())
                || !(adjust.get() && PrintStates.canAdjust(t.wanted(), state) || PrintStates.canBuildOn(t.wanted(), state))) {
            continuation = null;
            return;
        }
        RotationManager.runAfterMovementAim(continuation.yaw(), continuation.pitch(), () -> {});
    }

    private PrintPlanner planner() {
        return new PrintPlanner(player, reach(), sneak.get() && player.isOnGround()
                && !player.getAbilities().flying && !player.isSwimming(), rotationMode() == RotationMode.NONE, correctFacing.get());
    }

    private boolean allowed(SchematicView view, BlockPos pos, BlockState state) {
        return view.includes(pos) && !state.isAir() && (!state.isLiquid() || liquids.get()) && world.isInBuildLimit(pos)
                && world.getWorldBorder().contains(pos) && world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)
                && (filter.count() == 0 || filter.contains(Registries.BLOCK.getId(state.getBlock()).toString()));
    }

    private BlockState material(BlockState projected, BlockState actual) {
        if (!similar.get() && !custom.get()) return projected;
        return PrintMaterials.resolve(projected, actual,
                item -> PrintInventory.find(player.getInventory(), source(), item) >= 0,
                similar.get(), custom.get() ? replacements : null);
    }

    private Plan search(SchematicView view, PrintPlanner planner) {
        var eye = player.getEyePos();
        double r = reach(), reachSq = r * r;
        retry.values().removeIf(time -> time <= ticks);
        List<Target> options = new ArrayList<>();
        for (var at : BlockPos.iterate(BlockPos.ofFloored(eye.subtract(r, r, r)), BlockPos.ofFloored(eye.add(r, r, r)))) {
            if (!view.includes(at) || retry.containsKey(at)) continue;
            var projected = view.world().getBlockState(at);
            if (!allowed(view, at, projected) || new Box(at).squaredMagnitude(eye) > reachSq) continue;
            var before = world.getBlockState(at);
            var wanted = material(projected, before);
            if (wanted == before) continue;
            PrintStep step = PrintStep.choose(wanted, before, adjust.get(), liquids.get());
            if (step == null) {
                if (!PrintStates.matches(wanted, before)) mark(at, failColor.argb(), 10);
                continue;
            }
            if (step.kind() == PrintStep.Kind.PLACE && !PrintPlanner.complete(view, world, at, projected, step.wanted()))
                continue;
            int slot = step.item() == null ? -1 : PrintInventory.find(player.getInventory(), source(), step.item());
            if (step.item() != null && slot < 0) {
                mark(at, failColor.argb(), 10);
                continue;
            }
            options.add(new Target(at.toImmutable(), projected, step, before, slot, eye.squaredDistanceTo(at.toCenterPos())));
        }
        Comparator<Target> byDistance = Comparator.comparingDouble(Target::distance);
        options.sort(order.get() == Order.NEAREST ? byDistance :
                Comparator.comparingInt((Target t) -> t.pos().getY()).thenComparing(byDistance));
        // A dense lower layer may have no usable supports. Continue beyond it on the
        // next scan instead of repeatedly trying the first few unobtainable positions.
        int start = scanOffset >= options.size() ? 0 : scanOffset;
        int end = Math.min(start + 16, options.size());
        scanOffset = 0;
        for (int i = start; i < end; i++) {
            var t = options.get(i);
            var stack = stack(t);
            if (player.getItemCooldownManager().isCoolingDown(stack)) continue;
            var result = planner.find(t, stack);
            if (result != null) return result;
            mark(t.pos(), failColor.argb(), 12);
        }
        if (end < options.size()) scanOffset = end;
        return null;
    }

    private ItemStack stack(Target t) {
        return t.slot() < 0 ? player.getMainHandStack() : player.getInventory().getStack(t.slot());
    }

    private boolean valid(SchematicView view, Target t) {
        if (view == null || !allowed(view, t.pos(), t.projected()) || view.world().getBlockState(t.pos()) != t.projected()
                || world.getBlockState(t.pos()) != t.before() || inventory.overridden(player.getInventory())
                || !t.step().equals(PrintStep.choose(material(t.projected(), t.before()), t.before(), adjust.get(), liquids.get()))
                || player.getItemCooldownManager().isCoolingDown(stack(t)))
            return false;
        if (t.slot() < 0) return true;
        return PrintInventory.usable(stack(t), t.step().item())
                && (source() == Source.INVENTORY || PlayerInventory.isValidHotbarIndex(t.slot()))
                && (source() != Source.HAND || t.slot() == player.getInventory().getSelectedSlot())
                && (t.step().kind() != PrintStep.Kind.PLACE
                    || PrintPlanner.complete(view, world, t.pos(), t.projected(), t.wanted()));
    }

    private void prepare(MinecraftClient mc, SchematicView view, PrintPlanner planner) {
        Target t = plan.target();
        if (!valid(view, t) || ticks >= expires) {
            release();
            return;
        }
        var inv = player.getInventory();
        if (t.slot() >= 0 && switchMode.get() == SwitchMode.NORMAL) {
            if (!PlayerInventory.isValidHotbarIndex(t.slot())) {
                boolean moved = PrintInventory.refill(mc, t.slot(), refillSlot.get().intValue() - 1);
                release();
                if (!moved) retry.put(t.pos(), ticks + 20);
                next = ticks + 3;
                return;
            }
            if (inventory.select(inv, t.slot())) return; // Wait for vanilla slot sync.
        } else {
            inventory.watch(inv);
        }
        if (plan.sneak() && !player.isSneaking()) {
            if (!sneak.get() || !player.isOnGround() || player.getAbilities().flying || player.isSwimming()) {
                release();
                return;
            }
            crouch = true;
            return;
        }
        if (crouch && (!player.isInSneakingPose() || !player.getLastPlayerInput().sneak())) return;
        // Recompute from the current eye height after moving, selecting or crouching.
        plan = planner.find(t, stack(t));
        if (plan == null) {
            retry.put(t.pos(), ticks + 4);
            release();
            return;
        }
        Plan request = plan;
        RotationMode turn = rotationMode();
        SwitchMode hand = switchMode.get();
        Runnable place = () -> {
            if (plan != request) return;
            try {
                if (!ready(mc) || turn != rotationMode() || hand != switchMode.get()) {
                    release();
                    return;
                }
                click(mc, projection(), turn);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
                fail(error);
            }
        };
        if (turn == RotationMode.DELAY_MOVEMENT || turn == RotationMode.MOVEMENT_POST)
            RotationManager.runAfterMovementAim(request.yaw(), request.pitch(), place);
        else RotationManager.run(turn, request.yaw(), request.pitch(), place);
    }

    private void click(MinecraftClient mc, SchematicView view, RotationMode turn) {
        Target t = plan.target();
        float yaw = turn == RotationMode.NONE ? player.getYaw() : plan.yaw();
        float pitch = turn == RotationMode.NONE ? player.getPitch() : plan.pitch();
        if (!valid(view, t) || !ServerMovementState.hasSnapshot(player)
                || ServerMovementState.rotationDiffers(yaw, pitch)) {
            release();
            return;
        }
        // LEGACY_SILENT only turns the server. Vanilla item prediction must see that same view.
        var actor = player;
        float oldYaw = actor.getYaw(), oldPitch = actor.getPitch();
        try {
            if (turn == RotationMode.LEGACY_SILENT) {
                actor.setYaw(yaw);
                actor.setPitch(pitch);
            }
            var hit = planner().check(plan, stack(t));
            if (hit == null) return;
            if (t.slot() >= 0 && switchMode.get() == SwitchMode.SILENT) {
                inventory.withSilentHand(mc, t.slot(), () -> interact(mc, t, hit));
            } else if (t.slot() < 0 || actor.getInventory().getSelectedSlot() == t.slot()) {
                interact(mc, t, hit);
            }
        } finally {
            if (turn == RotationMode.LEGACY_SILENT || actor.getYaw() != oldYaw || actor.getPitch() != oldPitch) {
                actor.setYaw(oldYaw);
                actor.setPitch(oldPitch);
            }
            if (pending == null) release();
        }
    }

    private void interact(MinecraftClient mc, Target t, BlockHitResult hit) {
        if (t.slot() >= 0 && !PrintInventory.usable(player.getMainHandStack(), t.step().item())) return;
        var updates = ((ClientWorldAccessor) world).yachiyoc$getPendingUpdateManager();
        var correction = plan.correction();
        if (correction != null) {
            if (!correctFacing.get() || !PrintPlanner.canCorrect(player.getMainHandStack())) return;
            player.setYaw(correction.yaw());
            player.setPitch(correction.pitch());
            int sequence = updates.getSequence();
            var use = mc.interactionManager.interactItem(player, Hand.MAIN_HAND);
            if (updates.getSequence() == sequence) return;
            ServerMovementState.onItemRotation(player);
            if (use.isAccepted() || player.isUsingItem() || !PrintInventory.usable(player.getMainHandStack(), t.step().item()))
                return;
        }
        int previous = updates.getSequence();
        var result = t.bucket() ? mc.interactionManager.interactItem(player, Hand.MAIN_HAND)
                : mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        if (result.isAccepted()) {
            if (t.slot() >= 0) PrintInventory.recordUse(player.getInventory(), t.step().item());
            if (swing.get()) player.swingHand(Hand.MAIN_HAND);
        }
        int sequence = updates.getSequence();
        next = ticks + delay.get().intValue();
        Debug.log("printer", "Click %s on %s/%s yaw=%.2f pitch=%.2f sequence=%d accepted=%s",
                t.pos(), hit.getBlockPos(), hit.getSide(), player.getYaw(), player.getPitch(), sequence, result.isAccepted());
        if (sequence == previous) {
            retry.put(t.pos(), ticks + 20);
            return;
        }
        pending = new Pending(t, sequence, ticks, linking());
        acknowledged = -1;
        continuation = plan.correction() == null ? plan : null;
        plan = null;
        crouch = false;
    }

    private void settle() throws ReflectiveOperationException {
        Pending sent = pending;
        if (acknowledged < sent.sequence && ticks - sent.sent < 40) return;
        var t = sent.target;
        var state = world.getBlockState(t.pos());
        boolean success = acknowledged >= sent.sequence && t.step().confirmed(t.before(), state);
        pending = null;
        release();
        Debug.log("printer", "Result %s sequence=%d ack=%d state=%s success=%s",
                t.pos(), sent.sequence, acknowledged, state, success);
        if (success) {
            mark(t.pos(), successColor.argb(), 12);
            if (sent.fill && linking() && !t.adjust() && state.hasBlockEntity() && PrintStates.matches(t.wanted(), state)) {
                var view = projection();
                if (view != null && view.world().getBlockState(t.pos()) == t.wanted() && allowed(view, t.pos(), t.wanted()))
                    fill().printed(t.pos());
            }
        } else {
            continuation = null;
            mark(t.pos(), failColor.argb(), 20);
            retry.put(t.pos(), ticks + 40);
        }
    }

    private void mark(BlockPos pos, int color, int life) {
        if (!render.get() || markers.size() >= 64 && !markers.containsKey(pos)) return;
        markers.put(pos.toImmutable(), new Marker(new Box(pos).expand(0.002), color, ticks + life));
    }

    private void draw() {
        if (!enabled() || !render.get() || markers.isEmpty() || MinecraftClient.getInstance().world != world) return;
        var api = Render.api();
        boolean previous = api.throughWalls();
        api.throughWalls(false);
        try {
            for (var mark : markers.values())
                api.box(mark.box, 0, mark.color, ShapeMode.LINES);
        } finally { api.throughWalls(previous); }
    }
}
