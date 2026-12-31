package dev.yachiyoc.module.impl.tools.printer;

import com.google.gson.JsonElement;
import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.combat.GhostHand;
import dev.yachiyoc.item.AirPlacement;
import dev.yachiyoc.mixin.ClientWorldAccessor;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.impl.combat.Aura;
import dev.yachiyoc.module.impl.tools.AutoFill;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import dev.yachiyoc.module.impl.tools.PrintProjection;
import dev.yachiyoc.module.impl.tools.SchematicView;
import dev.yachiyoc.module.impl.tools.mapart.MapArt;
import dev.yachiyoc.module.impl.tools.elytra.AutoElytra;
import dev.yachiyoc.module.impl.tools.printer.PrintInventory.RefillMode;
import dev.yachiyoc.module.impl.tools.printer.PrintInventory.RefillWindow;
import dev.yachiyoc.module.impl.tools.printer.PrintInventory.Source;
import dev.yachiyoc.module.impl.tools.printer.PrintInventory.SwitchMode;
import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Plan;
import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Target;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.net.ServerMovementState;
import dev.yachiyoc.platform.Debug;
import dev.yachiyoc.platform.Chat;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.render.Render;
import dev.yachiyoc.render.Render3DCallbacks;
import dev.yachiyoc.render.ShapeMode;
import dev.yachiyoc.rotation.RotationChoice;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import dev.yachiyoc.rotation.RotationSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

public final class SchematicPrinter extends Module {
    private static final String ID = "schematic_printer";
    private static final int PROBE_LIMIT = 16;
    private enum Order { BOTTOM_UP, NEAREST }
    private final EnumSetting<RotationChoice> rotation = add(new EnumSetting<>(ID, "rotation",
            RotationChoice.class, RotationChoice.FOLLOW));
    private final DoubleSetting rotationDelay = add(new DoubleSetting(ID, "rotation_delay", 1, 0, 1, 1));
    private final DoubleSetting range = add(new DoubleSetting(ID, "range", 5, 1, 5, 0.1));
    private final DoubleSetting delay = add(new DoubleSetting(ID, "delay", 5, 0, 20, 1));
    private final DoubleSetting batchSize = add(new DoubleSetting(ID, "multiply", 1, 1, 6, 1));
    private final BoolSetting splitBatch = add(new BoolSetting(ID, "split_batch", true));
    private final EnumSetting<Order> order = add(new EnumSetting<>(ID, "order", Order.class, Order.BOTTOM_UP));
    private final BoolSetting layers = add(new BoolSetting(ID, "layers", true));
    private final RegistryListSetting filter = add(new RegistryListSetting(ID, "filter", RegistryKind.BLOCK, List.of()));
    private final BoolSetting sneak = add(new BoolSetting(ID, "sneak", true));
    private final BoolSetting airPlace = add(new BoolSetting(ID, "air_place", false));
    private final BoolSetting preferAirSupport = add(new BoolSetting(ID, "prefer_air_support", true));
    private final BoolSetting throughWalls = add(new BoolSetting(ID, "through_walls", false));
    private final BoolSetting adjust = add(new BoolSetting(ID, "adjust", true));
    private final BoolSetting correctFacing = add(new BoolSetting(ID, "correct_facing", true));
    private final BoolSetting liquids = add(new BoolSetting(ID, "liquids", true));
    private final BoolSetting swing = add(new BoolSetting(ID, "swing", true));
    private final EnumSetting<SwitchMode> switchMode = add(new EnumSetting<>(ID, "switch_mode",
            SwitchMode.class, SwitchMode.SILENT));
    private final BoolSetting hotbarSilent = add(new BoolSetting(ID, "hotbar_silent", true));
    private final BoolSetting swapInventory = add(new BoolSetting(ID, "swap_inventory", true));
    private final BoolSetting autoRefill = add(new BoolSetting(ID, "auto_refill", true));
    private final BoolSetting refillToHand = add(new BoolSetting(ID, "refill_to_hand", true));
    private final BoolSetting refillFreeSlot = add(new BoolSetting(ID, "refill_free_slot", true));
    private final BoolSetting legacySwitch = add(new BoolSetting(ID, "legacy_switch", false));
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
    private MapArt map;
    private boolean mapDelay;
    private final PrintInventory inventory = new PrintInventory();
    private final Map<BlockPos, Long> retry = new HashMap<>();
    private record Miss(Vec3d eye, long until) {}
    private final Map<BlockPos, Miss> misses = new HashMap<>();
    private final Map<BlockPos, Marker> markers = new HashMap<>();
    private record Marker(Box box, int color, long until) {}
    private final PrintBatch batch = new PrintBatch();
    private ClientWorld world;
    private ClientPlayerEntity player;
    private Plan plan;
    private Target supply;
    private int neededHotbarSlots;
    private Plan continuation;
    private List<Target> candidates = List.of();
    private boolean crouch;
    private boolean pause;
    private int scanOffset;
    private long ticks, next, idleUntil, expires;

    public SchematicPrinter() {
        super(ID, ModuleCategory.TOOLS);
        instance = this;
        group("printer_place", rotation, rotationDelay, correctFacing, sneak, airPlace, preferAirSupport,
                throughWalls, adjust, liquids, swing);
        preferAirSupport.visibleWhen(airPlace::get);
        rotationDelay.visibleWhen(() -> rotationMode().isClientSilent());
        correctFacing.visibleWhen(() -> rotationMode() != RotationMode.NONE);
        group("printer_items", switchMode, hotbarSilent, swapInventory, autoRefill, refillToHand, refillFreeSlot, legacySwitch, refillSlot, restore,
                similar, custom, edit, autoFill);
        group("printer_scan", range, delay, batchSize, splitBatch, order, layers, filter);
        splitBatch.visibleWhen(() -> batchSize.get() > 1);
        group("printer_render", render, successColor, failColor);
        hotbarSilent.visibleWhen(() -> switchMode.get() == SwitchMode.SILENT);
        swapInventory.visibleWhen(() -> switchMode.get() != SwitchMode.HAND);
        autoRefill.visibleWhen(() -> switchMode.get() == SwitchMode.SILENT && swapInventory.get());
        refillToHand.visibleWhen(() -> refillMode().automatic());
        refillFreeSlot.visibleWhen(() -> refillMode().automatic() && refillToHand.get());
        legacySwitch.visibleWhen(() -> refillMode().automatic());
        refillSlot.visibleWhen(() -> refillMode().usesCache());
        restore.visibleWhen(() -> switchMode.get() == SwitchMode.NORMAL);
        edit.visibleWhen(custom::get);
        successColor.visibleWhen(render::get);
        failColor.visibleWhen(render::get);
        for (var setting : settings()) if (setting.owner().equals(ID) && setting != replacements)
            setting.description(() -> Text.translatable(setting.translationKey() + ".description"));
        RotationManager.register(RotationSource.PRINTER, mc -> {
            if (map == null) tick(mc);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            inventory.disconnected();
            onDisable();
        });
        Render3DCallbacks.register(this::draw);
    }

    // Moon calls toggle() directly. Use the same chat feedback as keybinds and the standard GUI.
    @Override public void toggle() { YachiyoC.toggleModuleFromGui(this); }

    public static RotationMode rotationMode() {
        return RotationManager.resolve(instance == null ? RotationChoice.FOLLOW : instance.rotation.get());
    }

    private Source source() {
        if (switchMode.get() == SwitchMode.HAND) return Source.HAND;
        return swapInventory.get() ? Source.INVENTORY : Source.HOTBAR;
    }

    private RefillMode refillMode() {
        if (source() != Source.INVENTORY) return RefillMode.NONE;
        if (switchMode.get() == SwitchMode.NORMAL) return RefillMode.NORMAL;
        if (!autoRefill.get()) return RefillMode.NONE;
        if (!refillToHand.get()) return RefillMode.SILENT_CACHE;
        return refillFreeSlot.get() ? RefillMode.SELECT_FREE : RefillMode.MAIN_HAND;
    }

    private int refillDestination(RefillMode mode) {
        return PrintInventory.refillDestination(player.getInventory(), refillSlot.get().intValue() - 1, mode, neededHotbarSlots);
    }

    private boolean switchOnPlace() {
        return legacySwitch.get() && refillMode().automatic();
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
        return instance != null && instance.map == null && instance.enabled() && instance.autoFill.get();
    }

    public static boolean busy() {
        return instance != null && instance.running()
                && (instance.plan != null || instance.supply != null || !instance.batch.isEmpty());
    }

    // A map temporarily owns the existing planner, rotation, inventory and acknowledgement pipeline.
    // Keep the user's normal toggle and loaded Litematica placements intact.
    public static void mapJob(MapArt job) {
        if (instance == null || instance.map == job) return;
        instance.onDisable();
        instance.map = job;
    }

    public static void tickMap(MinecraftClient mc, MapArt job) {
        if (instance != null && instance.map == job) instance.tick(mc);
    }

    public static boolean prepareMapStack(MinecraftClient mc, int source, int slot) {
        var printer = instance;
        if (printer == null || printer.map == null || busy() || printer.inventory.restoring()
                || printer.refillMode() != RefillMode.SELECT_FREE || printer.switchOnPlace()
                || mc.currentScreen != null || mc.player.currentScreenHandler != mc.player.playerScreenHandler
                || PrintInventory.refillWindow(mc.player) != RefillWindow.READY) return false;
        return printer.inventory.refill(mc, source, slot, RefillMode.SILENT_CACHE);
    }

    private RotationSource placementSource() {
        return map == null ? RotationSource.PRINTER : RotationSource.MAP_PRINT;
    }

    private boolean delayedPlacement() { return rotationDelay.get() > 0 || mapDelay; }

    private int placementInterval() { return map == null ? delay.get().intValue() : map.interval(); }

    private boolean running() { return enabled() || map != null; }

    private PrintProjection streamView() throws ReflectiveOperationException {
        return map != null ? map : projection();
    }

    public static SchematicView projection() throws ReflectiveOperationException {
        return instance == null || !instance.enabled() ? null : SchematicView.current(instance.layers.get());
    }

    public static PlayerInput printerInput(Input input) {
        var keys = input.playerInput;
        var printer = instance;
        if (printer == null || !printer.running() || printer.player == null || printer.player.input != input) return keys;
        if (printer.pause) {
            // Only suppress this sample. Vanilla reads the actual keys again next tick.
            printer.pause = false;
            if (printer.ready(MinecraftClient.getInstance()) && !printer.inventory.overridden(printer.player.getInventory()))
                return PlayerInput.DEFAULT;
            return keys;
        }
        if (!printer.crouch || keys.sneak()) return keys;
        return new PlayerInput(keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(), true, keys.sprint());
    }

    public static void acknowledge(int sequence) {
        if (instance != null) instance.batch.acknowledge(sequence);
    }

    private static AutoFill fill() {
        return (AutoFill) YachiyoC.modules().byId("auto_fill");
    }

    private void release() {
        plan = null;
        supply = null;
        neededHotbarSlots = 0;
        candidates = List.of();
        crouch = false;
        pause = false;
        inventory.release(player, restore.get());
    }

    @Override public void onDisable() {
        RotationManager.release(placementSource());
        mapDelay = false;
        release();
        continuation = null;
        batch.clear();
        retry.clear();
        misses.clear();
        markers.clear();
        next = idleUntil = 0;
        scanOffset = 0;
        world = null;
        player = null;
    }

    private boolean ready(MinecraftClient mc) {
        if (!running() || map != null && !map.printing() || mc.world != world || mc.player != player || player == null || world == null
                || mc.interactionManager == null || mc.getCameraEntity() != player || mc.isPaused()
                || player.isSpectator() || !player.isAlive()
                || player.hasVehicle() || player.isGliding() || player.isSleeping() || !player.getAbilities().allowModifyWorld
                || player.isUsingItem() || (mc.currentScreen == null && mc.getOverlay() == null
                    && (mc.options.useKey.isPressed() || mc.options.attackKey.isPressed()))
                || mc.interactionManager.isBreakingBlock() || FakeAdmin.isLocalManager(mc.interactionManager)
                || GhostHand.silentBusy(player) || fill().busy()) return false;
        var modules = YachiyoC.modules();
        return !(RotationManager.ahead(RotationSource.AURA, placementSource())
                && modules.byId("aura") instanceof Aura aura && aura.hasAttackTarget())
                && !(modules.byId("auto_elytra") instanceof AutoElytra ship && ship.needsHand());
    }

    private void tick(MinecraftClient mc) {
        if (world != mc.world || player != mc.player || !running()) {
            if (world != null || player != null) onDisable();
            if (!running()) return;
            world = mc.world;
            player = mc.player;
        }
        if (world == null || player == null) return;
        pause = false;
        ticks++;
        markers.values().removeIf(marker -> marker.until <= ticks);
        try {
            settle();
            // Movement can open a side face before an idle scan is due. Never shorten a placement cooldown.
            if (ticks < idleUntil && !moving()) return;
            idleUntil = 0;
            Plan previous = continuation;
            continuation = null;
            if (ticks < next || !batch.canStart(placementInterval(), batchSize.get().intValue())
                    || inventory.restoring() && !canAimDuringRestore()) {
                if (previous != null) holdAim(mc, previous, null);
                return;
            }
            if (!ready(mc)) release();
            else print(mc, previous);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            fail(error);
        }
    }

    // Client Silent starts earlier so KeyboardInput.tick can compensate for the new facing.
    private static boolean aimsOnMovement(RotationMode mode) {
        return mode == RotationMode.DELAY_MOVEMENT || mode == RotationMode.MOVEMENT_POST
                || mode == RotationMode.SILENT_MOVEMENT;
    }

    private void print(MinecraftClient mc, Plan previous) {
        try {
            if (inventory.overridden(player.getInventory())) {
                release();
                next = ticks + 8;
                return;
            }
            if (!ready(mc) || RotationManager.blocked(placementSource())) {
                release();
                return;
            }
            var view = streamView();
            if (view == null) {
                release();
                next = ticks + 10;
                return;
            }
            var planner = planner();
            var window = source() == Source.INVENTORY ? PrintInventory.refillWindow(player) : RefillWindow.READY;
            if (supply != null && (switchOnPlace() || refillMode() == RefillMode.NONE)) release();
            boolean resuming = plan != null;
            boolean collectBatch = !split(mc) && batchSize.get() > 1;
            if (plan == null && supply == null) {
                plan = search(view, planner, collectBatch, window);
                if (plan == null && supply == null) {
                    release();
                    if (moving()) {
                        if (previous != null) holdAim(mc, previous, view);
                    } else if (window == RefillWindow.READY && scanOffset == 0 && batch.isEmpty()) idleUntil = ticks + 4;
                    return;
                }
                expires = ticks + 50;
            }
            if (supply != null) {
                if (!refill(mc, view, window)) return;
                // Rebuild the target and any batch candidates against the updated slots. No second refill this tick.
                plan = search(view, planner, collectBatch, RefillWindow.HOTBAR_ONLY);
                if (plan == null) return;
                resuming = false;
            }
            prepare(mc, view, planner, resuming);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            fail(error);
        }
    }

    private void fail(Throwable error) {
        Debug.log("printer", "Printer stopped: %s", error);
        if (map != null) map.printerFailed();
        else setEnabled(false);
    }

    private double reach() { return Math.min(range.get(), player.getBlockInteractionRange()); }

    public static double mapReach(ClientPlayerEntity player) {
        return Math.min(instance.range.get(), player.getBlockInteractionRange());
    }

    private boolean moving() {
        var velocity = player.getVelocity();
        return player.isSprinting() || velocity.horizontalLengthSquared() > 1.0e-5
                || !player.isOnGround() && Math.abs(velocity.y) > .003;
    }

    // Keep the look only while walking across the last block toward another projected block.
    // The next click still needs a fresh placement plan.
    private boolean extendingPlatform(Plan previous, PrintProjection view) throws ReflectiveOperationException {
        var t = previous.target();
        var direction = previous.face();
        if (!player.isOnGround() || previous.sneak()
                || !direction.getAxis().isHorizontal() || !simplePlacement(t)
                || !player.getBlockPos().down().equals(t.pos())
                || player.getVelocity().dotProduct(direction.getDoubleVector()) <= 0
                || !PrintInventory.usable(stack(t), t.step().item())) return false;
        var nextPos = t.pos().offset(direction);
        if (view == null) view = streamView();
        return view != null && world.isAir(nextPos) && allowed(view, nextPos, t.projected())
                && view.state(nextPos) == t.projected();
    }

    private void holdAim(MinecraftClient mc, Plan previous, PrintProjection view) throws ReflectiveOperationException {
        var t = previous.target();
        var state = world.getBlockState(t.pos());
        var mode = rotationMode();
        if (!ready(mc) || mode == RotationMode.NONE || mode == RotationMode.LEGACY_SILENT
                || inventory.overridden(player.getInventory()) || !state.isOf(t.wanted().getBlock())) return;
        boolean sameBlock = adjust.get() && PrintStates.canAdjust(t.wanted(), state) || PrintStates.canBuildOn(t.wanted(), state);
        if (!sameBlock && !(mode.isClientSilent() && extendingPlatform(previous, view))) return;
        boolean held = mode.isClientSilent()
                ? RotationManager.run(placementSource(), mode, previous.yaw(), previous.pitch(), () -> {})
                : RotationManager.runAfterMovementAim(placementSource(), previous.yaw(), previous.pitch(), () -> {});
        if (held) continuation = previous;
    }

    private PrintPlanner.AirMode airMode() {
        if (!airPlace.get()) return PrintPlanner.AirMode.OFF;
        return preferAirSupport.get() ? PrintPlanner.AirMode.FIRST : PrintPlanner.AirMode.FALLBACK;
    }

    private PrintPlanner planner() {
        return new PrintPlanner(player, reach(), sneak.get() && player.isOnGround()
                && !player.getAbilities().flying && !player.isSwimming(), rotationMode() == RotationMode.NONE,
                correctFacing.get(), airMode(), throughWalls.get(), batch::reserved);
    }

    private boolean simplePlacement(Target t) {
        return t.step().kind() == PrintStep.Kind.PLACE && t.before().isAir()
                && !t.wanted().hasBlockEntity() && t.wanted().isFullCube(world, t.pos());
    }

    private boolean allowed(PrintProjection view, BlockPos pos, BlockState state) {
        return view.includes(pos) && !state.isAir() && (!state.isLiquid() || liquids.get()) && world.isInBuildLimit(pos)
                && world.getWorldBorder().contains(pos) && world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)
                && (map != null || filter.count() == 0 || filter.contains(Registries.BLOCK.getId(state.getBlock()).toString()));
    }

    private BlockState material(BlockState projected, BlockState actual, Predicate<Item> available) {
        if (map != null || !similar.get() && !custom.get()) return projected;
        return PrintMaterials.resolve(projected, actual, available,
                similar.get(), custom.get() ? replacements : null);
    }

    private boolean split(MinecraftClient mc) {
        return mc.getServer() == null && splitBatch.get() && batchSize.get() > 1;
    }

    // A delayed aim can share the slot restoration tick. Switching stacks still waits for the return.
    private boolean canAimDuringRestore() {
        return !batch.isEmpty() && switchMode.get() == SwitchMode.SILENT && hotbarSilent.get()
                && rotationMode().isClientSilent() && delayedPlacement();
    }

    private Plan search(PrintProjection view, PrintPlanner planner, boolean collectBatch, RefillWindow window) {
        var origin = player.getEyePos();
        boolean silent = rotationMode().isClientSilent();
        boolean travel = silent && moving() && !player.isSwimming() && !player.isClimbing();
        // Include cells about to enter reach. Fresh input refines this estimate before travel.
        var eye = travel ? PrintMotion.scanEye(player) : origin;
        var forecast = travel ? planner.fromEye(eye) : planner;
        var handler = PrintInventory.inventoryHandler(player);
        double r = reach(), reachSq = r * r;
        retry.values().removeIf(time -> time <= ticks);
        misses.values().removeIf(m -> m.until <= ticks || origin.squaredDistanceTo(m.eye) > .75 * .75);
        List<Target> options = new ArrayList<>();
        boolean preAimHotbar = canAimDuringRestore();
        // Every cell of a material shares the same lookup until the next scan (including after refill).
        var slots = new IdentityHashMap<Item, Integer>();
        var source = source();
        Function<Item, Integer> locate = item -> PrintInventory.find(player.getInventory(), source, item);
        Predicate<Item> available = item -> slots.computeIfAbsent(item, locate) >= 0;
        neededHotbarSlots = 0;
        for (var at : BlockPos.iterate(BlockPos.ofFloored(eye.subtract(r, r, r)), BlockPos.ofFloored(eye.add(r, r, r)))) {
            if (!view.includes(at) || retry.containsKey(at) || batch.reserved(at)) continue;
            var projected = view.state(at);
            if (!allowed(view, at, projected) || new Box(at).squaredMagnitude(eye) > reachSq) continue;
            var before = world.getBlockState(at);
            var wanted = material(projected, before, available);
            if (wanted == before) continue;
            PrintStep step = PrintStep.choose(wanted, before, adjust.get(), liquids.get());
            if (step == null) {
                if (!PrintStates.matches(wanted, before)) mark(at, failColor.argb(), 10);
                continue;
            }
            if (step.kind() == PrintStep.Kind.PLACE && !PrintPlanner.complete(view, world, at, projected, step.wanted()))
                continue;
            int slot = step.item() == null ? -1 : slots.computeIfAbsent(step.item(), locate);
            if (slot >= PlayerInventory.HOTBAR_SIZE && (window == RefillWindow.HOTBAR_ONLY
                    || handler.getSlotIndex(player.getInventory(), slot).isEmpty())) continue;
            if (step.item() != null && slot < 0) {
                mark(at, failColor.argb(), 10);
                continue;
            }
            var target = new Target(at.toImmutable(), projected, step, before, slot, eye.squaredDistanceTo(at.toCenterPos()));
            if (!collectBatch && !planner.canProbe(target)) continue;
            if (!batch.isEmpty()) {
                // Let outstanding clicks settle before the next backpack swap. Continuously
                // placing a different colour here could starve a trailing pixel indefinitely.
                if (map != null && slot >= PlayerInventory.HOTBAR_SIZE && refillMode().automatic()
                        && map.needsStackNow(at, eye.x)) return null;
                if (slot != player.getInventory().getSelectedSlot()
                        && !(preAimHotbar && PlayerInventory.isValidHotbarIndex(slot))) continue;
                if (!batch.independentPlacement(target, world)) continue;
            }
            if (PlayerInventory.isValidHotbarIndex(slot)) neededHotbarSlots |= 1 << slot;
            options.add(target);
        }
        // Use materials already on the hotbar until one of the nine reserved slots becomes available.
        if (neededHotbarSlots == (1 << PlayerInventory.HOTBAR_SIZE) - 1 && refillMode() != RefillMode.NONE) {
            options.removeIf(t -> t.slot() >= PlayerInventory.HOTBAR_SIZE);
            window = RefillWindow.HOTBAR_ONLY;
        }
        Comparator<Target> byDistance = Comparator.comparingDouble(Target::distance);
        if (!misses.isEmpty())
            byDistance = Comparator.comparing((Target t) -> misses.containsKey(t.pos())).thenComparing(byDistance);
        if (map != null) {
            boolean pauseForSlot = window == RefillWindow.PAUSE;
            byDistance = Comparator.comparingDouble((Target t) -> misses.containsKey(t.pos())
                    ? Double.POSITIVE_INFINITY : map.placementOrder(t.pos(), eye.x,
                    preAimHotbar && waitingForStack(t) || pauseForSlot && t.slot() >= PlayerInventory.HOTBAR_SIZE
                            && !map.needsStackNow(t.pos(), eye.x)))
                    .thenComparing(byDistance);
        } else if (preAimHotbar) {
            byDistance = Comparator.comparing(this::waitingForStack).thenComparing(byDistance);
        }
        var priority = order.get() == Order.NEAREST ? byDistance :
                Comparator.comparingInt((Target t) -> t.pos().getY()).thenComparing(byDistance);
        if (map == null && window == RefillWindow.PAUSE)
            priority = Comparator.comparing((Target t) -> t.slot() >= PlayerInventory.HOTBAR_SIZE).thenComparing(priority);
        options.sort(priority);
        // Only count costly face probes. A whole floating layer can precede the first
        // usable support, and the order can change on every tick while sprinting.
        int index = scanOffset >= options.size() ? 0 : scanOffset;
        scanOffset = 0;
        int probes = 0;
        Plan fallback = null;
        int budget = travel ? PROBE_LIMIT * 2 : PROBE_LIMIT;
        while (index < options.size() && probes < budget) {
            var t = options.get(index++);
            var stack = stack(t);
            if (player.getItemCooldownManager().isCoolingDown(stack)) continue;
            if (!collectBatch || planner.canProbe(t)) {
                probes++;
                var result = (t.airCandidate() ? forecast : planner).find(t, stack);
                if (result != null) {
                    if (!batch.isEmpty() && (result.sneak() || result.correction() != null)) continue;
                    // Keep sprinting if another target has a usable non-interactive face.
                    if (fallback == null) fallback = result;
                    if (player.isSprinting() && result.sneak()) continue;
                    fallback = result;
                    break;
                }
            }
            mark(t.pos(), failColor.argb(), 12);
        }
        if (window != RefillWindow.HOTBAR_ONLY && !switchOnPlace() && refillMode() != RefillMode.NONE && batch.isEmpty())
            supply = supplyTarget(view, planner, options, fallback);
        if (fallback != null) {
            if (collectBatch || silent) candidates = options;
            return fallback;
        }
        if (index < options.size()) scanOffset = index;
        return null;
    }

    // A platform side can become visible only after walking over its edge. Get the material
    // ready while the player is still on the preceding block, without changing the placement ray.
    private Target supplyTarget(PrintProjection view, PrintPlanner planner, List<Target> options, Plan selected) {
        Target t = selected == null ? null : selected.target();
        if (t != null && t.slot() >= PlayerInventory.HOTBAR_SIZE) return t;
        if (!refillMode().automatic() || options.isEmpty()) return null;
        var velocity = player.getVelocity();
        Direction ahead = Math.abs(velocity.x) > Math.abs(velocity.z)
                ? (velocity.x > 0 ? Direction.EAST : Direction.WEST)
                : (velocity.z > 0 ? Direction.SOUTH : Direction.NORTH);
        var nextFloor = player.getBlockPos().down().offset(ahead);
        boolean walking = player.isOnGround() && velocity.horizontalLengthSquared() > 1.0e-5;
        if (t == null && walking) {
            for (var candidate : options) {
                if (candidate.pos().equals(nextFloor) && simplePlacement(candidate) && planner.canProbe(candidate)) {
                    t = candidate;
                    break;
                }
            }
        }
        if (t == null || t.slot() < 0 || t.step().kind() != PrintStep.Kind.PLACE) return null;
        if (t.slot() >= PlayerInventory.HOTBAR_SIZE) return t;
        var inv = player.getInventory();
        int remaining = inv.getStack(t.slot()).getCount();
        if (remaining > PrintInventory.LOW_STACK || PrintInventory.reserve(inv, t.slot()) < 0) return null;
        // Avoid swapping the last few blocks of a finished projection. On a bridge the
        // next few cells can extend beyond the current interaction range.
        int needed = 0;
        for (var candidate : options) {
            if (candidate.slot() == t.slot() && candidate.step().kind() == PrintStep.Kind.PLACE
                    && ++needed > remaining) return t;
        }
        if (!walking || !nextFloor.equals(t.pos())) return null;
        for (int i = 1; i <= remaining; i++) {
            var at = nextFloor.offset(ahead, i);
            if (!view.includes(at) || !world.isAir(at) || view.state(at) != t.projected()) return null;
        }
        return t;
    }

    private ItemStack stack(Target t) {
        return t.slot() < 0 ? player.getMainHandStack() : player.getInventory().getStack(t.slot());
    }

    private boolean valid(PrintProjection view, Target t) {
        return !inventory.overridden(player.getInventory()) && valid(view, t, stack(t));
    }

    private boolean valid(PrintProjection view, Target t, ItemStack materialStack) {
        if (view == null || batch.reserved(t.pos()) || !allowed(view, t.pos(), t.projected()) || view.state(t.pos()) != t.projected()
                || world.getBlockState(t.pos()) != t.before()
                || player.getItemCooldownManager().isCoolingDown(materialStack))
            return false;
        var wanted = material(t.projected(), t.before(), item -> PrintInventory.find(player.getInventory(), source(), item) >= 0);
        if (!t.step().equals(PrintStep.choose(wanted, t.before(), adjust.get(), liquids.get()))) return false;
        if (t.slot() < 0) return true;
        return PrintInventory.usable(materialStack, t.step().item())
                && (source() == Source.INVENTORY || PlayerInventory.isValidHotbarIndex(t.slot()))
                && (source() != Source.HAND || t.slot() == player.getInventory().getSelectedSlot())
                && (t.step().kind() != PrintStep.Kind.PLACE
                    || PrintPlanner.complete(view, world, t.pos(), t.projected(), t.wanted()));
    }

    // Return true only when a fresh aim can start now and placement will wait until the next tick.
    private boolean refill(MinecraftClient mc, PrintProjection view, RefillWindow window) {
        var t = supply;
        if (!valid(view, t) || ticks >= expires) {
            release();
            return false;
        }
        var inv = player.getInventory();
        var refill = refillMode();
        boolean early = PlayerInventory.isValidHotbarIndex(t.slot());
        int source = early ? PrintInventory.reserve(inv, t.slot()) : t.slot();
        int destination = refillDestination(refill);
        int index = PrintInventory.backpackIndex(PrintInventory.inventoryHandler(player), inv, source, destination);
        if (early && (!refill.automatic() || index < 0)) {
            release();
            return true;
        }
        if (window == RefillWindow.PAUSE) {
            if (index >= 0) {
                inventory.watch(inv);
                pause = true;
            } else release();
            return false;
        }
        boolean moved = inventory.refill(mc, source, destination, refill);
        release();
        if (!moved) retry.put(t.pos(), ticks + 20);
        if (moved && refill.automatic() && rotationMode().isClientSilent() && delayedPlacement()
                && !mc.options.sneakKey.isPressed() && !player.isInSneakingPose()) return true;
        next = ticks + (refill.automatic() && moved ? 1 : 3);
        return false;
    }

    private boolean waitingForStack(Target t) {
        return t.slot() != player.getInventory().getSelectedSlot() && batch.needsStackAck(t);
    }

    private boolean alternative(Target first, Target other) {
        return first != other && first.slot() == other.slot() && first.step().item() == other.step().item()
                && !batch.reserved(other.pos()) && batch.independentPlacement(other, world);
    }

    // Keep the original request as the callback's identity even when we find a better cell.
    private final class MovingAim implements RotationManager.InputAim {
        private final PrintPlanner planner;
        private final Plan original;
        private Plan selected;

        MovingAim(PrintPlanner planner, Plan request) {
            this.planner = planner;
            original = selected = request;
        }

        @Override public float[] resolve(PlayerInput keys, float viewYaw) {
            if (plan != original) return null;
            try {
                var motion = new PrintMotion(player, keys, viewYaw);
                var eye = motion.eye(original.yaw());
                selected = original;
                if (eye.squaredDistanceTo(player.getEyePos()) > 1.0e-8 || moving()) {
                    var predicted = planner.fromEye(eye);
                    var first = original.target();
                    var material = stack(first);
                    var result = predicted.movingAim(first, material, motion);
                    if (result == null || !predicted.stable(result)) {
                        int probes = 0;
                        for (var other : candidates) {
                            if (!alternative(first, other)) continue;
                            var backup = predicted.movingAim(other, material, motion);
                            if (backup != null && predicted.stable(backup)) {
                                result = backup;
                                break;
                            }
                            if (result == null) result = backup;
                            if (++probes >= PROBE_LIMIT) break;
                        }
                    }
                    if (result != null) selected = result;
                }
                return new float[]{selected.yaw(), selected.pitch()};
            } catch (LinkageError | RuntimeException error) {
                fail(error);
                return null;
            }
        }
    }

    private void prepare(MinecraftClient mc, PrintProjection view, PrintPlanner planner, boolean resuming) {
        Target t = plan.target();
        if (!valid(view, t) || ticks >= expires) {
            release();
            return;
        }
        var inv = player.getInventory();
        if (t.slot() >= 0 && switchMode.get() == SwitchMode.NORMAL) {
            if (inventory.select(inv, t.slot())) return; // Wait for vanilla slot sync.
        } else {
            inventory.watch(inv);
        }
        if (crouch && (!player.isInSneakingPose() || !player.getLastPlayerInput().sneak())) return;
        // A saved plan may have a different eye height or support after slot sync or sneaking.
        if (resuming) {
            plan = planner.find(t, stack(t));
            if (plan == null) {
                release();
                return;
            }
        }
        RotationMode turn = rotationMode();
        if (t.slot() >= PlayerInventory.HOTBAR_SIZE && !crouch) {
            int destination = switchOnPlace() ? refillDestination(refillMode()) : inv.getSelectedSlot();
            if (PrintInventory.backpackIndex(PrintInventory.inventoryHandler(player), inv, t.slot(), destination) < 0) {
                release();
                return;
            }
            if (plan.sneak() || turn == RotationMode.NONE || RotationManager.isImmediateLegacy(turn, player)) {
                if (PrintInventory.refillWindow(player) == RefillWindow.PAUSE) {
                    pause = true;
                    return;
                }
            } else {
                // The swap runs after this input sample. Keep it neutral even when the
                // previous aim missed because releasing sneak changed the eye height.
                pause = true;
            }
        }
        if (plan.sneak() && !player.isSneaking()) {
            if (!sneak.get() || !player.isOnGround() || player.getAbilities().flying || player.isSwimming()) {
                release();
                return;
            }
            crouch = true;
            return;
        }
        Plan request = plan;
        SwitchMode hand = switchMode.get();
        var aim = turn.isClientSilent() && t.airCandidate() && !request.sneak() && request.correction() == null
                && !pause && !crouch && !player.isSwimming() && !player.isClimbing()
                ? new MovingAim(planner, request) : null;
        Runnable place = () -> {
            if (plan == null || plan.target() != t) return;
            try {
                if (!ready(mc) || turn != rotationMode() || hand != switchMode.get()) {
                    release();
                    return;
                }
                if (aim != null) plan = aim.selected;
                click(mc, streamView(), turn);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
                fail(error);
            }
        };
        if (turn.isClientSilent()) {
            // Direction correction needs its own turn before movement, so keep the original callback for it.
            if (!delayedPlacement() && request.correction() == null)
                RotationManager.runOnMovement(placementSource(), turn, request.yaw(), request.pitch(), aim, place);
            else RotationManager.run(placementSource(), turn, request.yaw(), request.pitch(), aim, place);
        } else if (aimsOnMovement(turn)) {
            // Reserve only a real placement, so an idle printer never blocks a lower priority turn.
            RotationManager.runAfterMovementAim(placementSource(), () -> {
                if (plan != request || !ready(mc) || rotationMode() != turn) return null;
                try {
                    var updated = planner().find(t, stack(t));
                    if (updated == null || updated.sneak() && !player.isSneaking()) return null;
                    plan = updated;
                    return new float[]{updated.yaw(), updated.pitch()};
                } catch (LinkageError | RuntimeException error) {
                    fail(error);
                    return null;
                }
            }, place);
        } else RotationManager.run(placementSource(), turn, request.yaw(), request.pitch(), place);
    }

    private BlockHitResult checkedHit(PrintProjection view, RotationMode turn) {
        var first = plan.target();
        var material = stack(first);
        var planner = planner();
        var hit = planner.check(plan, material);
        if (hit != null || !turn.isClientSilent() || !first.airCandidate() || plan.sneak()
                || plan.correction() != null || player.isSneaking() != player.getLastPlayerInput().sneak()) return hit;

        // No new look or item change here. A different face is useful only if the actual state still matches.
        hit = planner.onRay(first, material);
        Target selected = first;
        if (hit == null) {
            misses.put(first.pos(), new Miss(player.getEyePos(), ticks + (misses.containsKey(first.pos()) ? 4 : 2)));
            var eye = player.getEyePos();
            var end = eye.add(Vec3d.fromPolar(plan.pitch(), plan.yaw()).multiply(reach()));
            for (var other : candidates) {
                if (!alternative(first, other) || new Box(other.pos()).raycast(eye, end).isEmpty()
                        || !valid(view, other, material)) continue;
                hit = planner.onRay(other, material);
                if (hit != null) {
                    selected = other;
                    break;
                }
            }
        }
        if (hit != null)
            plan = new Plan(selected, hit.getBlockPos().toImmutable(), hit.getSide(), plan.yaw(), plan.pitch(), false, null);
        return hit;
    }

    private void click(MinecraftClient mc, PrintProjection view, RotationMode turn) {
        Target t = plan.target();
        float yaw = turn == RotationMode.NONE ? player.getYaw() : plan.yaw();
        float pitch = turn == RotationMode.NONE ? player.getPitch() : plan.pitch();
        if ((inventory.restoring() && !(canAimDuringRestore() && batch.sameStack(t) && inventory.canRepeat(mc, t.slot())))
                || waitingForStack(t) || !valid(view, t)
                || (t.slot() >= PlayerInventory.HOTBAR_SIZE && refillMode() != RefillMode.NONE && !switchOnPlace())
                || !ServerMovementState.hasSnapshot(player)
                || ServerMovementState.rotationDiffers(yaw, pitch)) {
            release();
            return;
        }
        batch.begin();
        try {
            RotationManager.withLocalLook(player, yaw, pitch, () -> {
                var hit = checkedHit(view, turn);
                if (hit == null) return;
                var target = plan.target();
                if (target.slot() >= 0 && switchMode.get() == SwitchMode.SILENT) {
                    if (target.slot() >= PlayerInventory.HOTBAR_SIZE && switchOnPlace() && !switchNow(mc, target)) return;
                    inventory.withHand(mc, plan.target().slot(), hotbarSilent.get(), () -> placeBatch(mc, view, hit));
                } else if (target.slot() < 0 || player.getInventory().getSelectedSlot() == target.slot()) {
                    placeBatch(mc, view, hit);
                }
            });
        } finally {
            if (batch.placed() == 0) release();
            else {
                next = batch.nextTick(ticks, placementInterval(), batchSize.get().intValue(), split(mc));
                continuation = batch.placed() == 1 && plan.correction() == null ? plan : null;
                plan = null;
                candidates = List.of();
                crouch = false;
            }
        }
    }

    private boolean switchNow(MinecraftClient mc, Target t) {
        var mode = refillMode();
        int destination = refillDestination(mode);
        if (!inventory.refill(mc, t.slot(), destination, mode)) {
            retry.put(t.pos(), ticks + 20);
            return false;
        }
        // The slot belongs to the whole stack. Keep subsequent batch clicks and the bridge aim on that stack.
        plan = new Plan(t.inSlot(destination), plan.support(), plan.face(), plan.yaw(), plan.pitch(), plan.sneak(), plan.correction());
        if (!candidates.isEmpty()) candidates = candidates.stream()
                .map(c -> c.slot() == t.slot() ? c.inSlot(destination) : c).toList();
        return true;
    }

    private void placeBatch(MinecraftClient mc, PrintProjection view, BlockHitResult hit) {
        int slot = player.getInventory().getSelectedSlot();
        int limit = split(mc) ? 1 : batchSize.get().intValue();
        if (!interact(mc, plan, hit) || limit <= 1 || plan.correction() != null || candidates.isEmpty()) return;

        // Keep the synchronized orientation and the same hand for the entire batch. Check
        // each new ray against the world as predicted after the preceding placement.
        var fixed = new PrintPlanner(player, reach(), false, true, false, airMode(), throughWalls.get(),
                pos -> batch.awaitingEarlierBatch(pos, ticks));
        int probes = 0;
        for (int i = 0; i < candidates.size() && batch.placed() < limit && probes < PROBE_LIMIT; i++) {
            var target = candidates.get(i);
            if (!batch.canAppend(target, limit)) continue;
            if (!ready(mc) || player.getInventory().getSelectedSlot() != slot
                    || ServerMovementState.rotationDiffers(player.getYaw(), player.getPitch())) break;
            var held = player.getMainHandStack();
            if (!PrintInventory.usable(held, target.step().item())) break;
            if (!valid(view, target, held) || !fixed.canProbe(target)) continue;
            probes++;
            var extra = fixed.find(target, held);
            if (extra == null) continue;
            var extraHit = fixed.check(extra, held);
            if (extraHit == null) continue;
            if (!interact(mc, extra, extraHit)) break;
            // Building towards the player can give an earlier, nearer candidate its first support.
            i = -1;
        }
    }

    private boolean interact(MinecraftClient mc, Plan request, BlockHitResult hit) {
        Target t = request.target();
        if (t.slot() >= 0 && !PrintInventory.usable(player.getMainHandStack(), t.step().item())) return false;
        var updates = ((ClientWorldAccessor) world).yachiyoc$getPendingUpdateManager();
        var correction = request.correction();
        if (correction != null) {
            if (!correctFacing.get() || !PrintPlanner.canCorrect(player.getMainHandStack())) return false;
            if (!RotationManager.look(placementSource(), player, correction.yaw(), correction.pitch())) return false;
            int sequence = updates.getSequence();
            var use = mc.interactionManager.interactItem(player, Hand.MAIN_HAND);
            if (updates.getSequence() == sequence) return false;
            ServerMovementState.onItemRotation(player);
            if (use.isAccepted() || player.isUsingItem() || !PrintInventory.usable(player.getMainHandStack(), t.step().item()))
                return false;
        }
        int previous = updates.getSequence();
        // The printer owns swinging and tracks the same vanilla sequence for the whole batch.
        ActionResult result;
        if (request.airPlacement()) result = AirPlacement.place(mc, t.pos(), Hand.MAIN_HAND, false, throughWalls.get(), hit).action();
        else if (t.bucket()) result = mc.interactionManager.interactItem(player, Hand.MAIN_HAND);
        else result = mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        if (result.isAccepted() && swing.get()) player.swingHand(Hand.MAIN_HAND);
        int sequence = updates.getSequence();
        Debug.log("printer", "Click %s on %s/%s yaw=%.2f pitch=%.2f sequence=%d accepted=%s",
                t.pos(), hit.getBlockPos(), hit.getSide(), player.getYaw(), player.getPitch(), sequence, result.isAccepted());
        if (sequence == previous) {
            retry.put(t.pos(), ticks + 20);
            return false;
        }
        boolean independent = result.isAccepted() && !request.sneak() && correction == null
                && batch.independentPlacement(t, world) && PrintStates.matches(t.wanted(), world.getBlockState(t.pos()))
                && (switchMode.get() != SwitchMode.NORMAL || !restore.get());
        batch.sent(t, sequence, ticks, linking(), independent);
        return result.isAccepted();
    }

    private void settle() throws ReflectiveOperationException {
        PrintBatch.Pending sent;
        while ((sent = batch.poll(ticks)) != null) {
            if (batch.isEmpty() && plan == null) release();
            settle(sent);
        }
    }

    private void settle(PrintBatch.Pending sent) throws ReflectiveOperationException {
        var t = sent.target();
        var state = world.getBlockState(t.pos());
        boolean success = batch.acknowledged() >= sent.sequence() && t.step().confirmed(t.before(), state);
        Debug.log("printer", "Result %s sequence=%d ack=%d state=%s success=%s",
                t.pos(), sent.sequence(), batch.acknowledged(), state, success);
        if (success) {
            mark(t.pos(), successColor.argb(), 12);
            if (sent.fill() && linking() && !t.adjust() && state.hasBlockEntity() && PrintStates.matches(t.wanted(), state)) {
                var view = streamView();
                if (view != null && view.state(t.pos()) == t.wanted() && allowed(view, t.pos(), t.wanted()))
                    fill().printed(t.pos());
            }
        } else {
            continuation = null;
            // Same-tick placement is experimental. Keep subsequent inventory changes and
            // clicks in the next input phase if the server disagrees with a map placement.
            if (map != null && !delayedPlacement() && rotationMode().isClientSilent()) {
                mapDelay = true;
                Chat.info(Text.translatable("map.yachiyoc.delayed"));
            }
            mark(t.pos(), failColor.argb(), 20);
            retry.put(t.pos(), ticks + 40);
        }
    }

    private void mark(BlockPos pos, int color, int life) {
        if (!render.get() || markers.size() >= 64 && !markers.containsKey(pos)) return;
        markers.put(pos.toImmutable(), new Marker(new Box(pos).expand(0.002), color, ticks + life));
    }

    private void draw() {
        if (!running() || !render.get() || markers.isEmpty() || MinecraftClient.getInstance().world != world) return;
        var api = Render.api();
        boolean previous = api.throughWalls();
        api.throughWalls(false);
        try {
            for (var mark : markers.values())
                api.box(mark.box, 0, mark.color, ShapeMode.LINES);
        } finally { api.throughWalls(previous); }
    }
}
