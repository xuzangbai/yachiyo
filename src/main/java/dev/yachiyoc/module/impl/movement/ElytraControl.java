package dev.yachiyoc.module.impl.movement;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.item.RocketBoostTimer;
import dev.yachiyoc.item.SilentItemUse;
import dev.yachiyoc.item.SwitchSource;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.List;

/** Manual control starts after vanilla deploys the wings. It never claims ground input. */
public final class ElytraControl extends Module {
    private static final String ID = "elytra_control";
    private static final RotationSource SOURCE = RotationSource.ELYTRA_CONTROL;
    private enum Power { GLIDE, FIREWORK, DIRECT }

    private final EnumSetting<ElytraCourse.Mode> mode = add(new EnumSetting<>(
            ID, "mode", ElytraCourse.Mode.class, ElytraCourse.Mode.CONTROL));
    private final BoolSetting hover = add(new BoolSetting(ID, "hover", true));
    private final EnumSetting<Power> power = add(new EnumSetting<>(ID, "power", Power.class, Power.GLIDE));
    private final BoolSetting autoRocket = add(new BoolSetting(ID, "auto_rocket", true));
    private final BoolSetting inventory = add(new BoolSetting(ID, "inventory", true));
    private final BoolSetting level = add(new BoolSetting(ID, "level", true));
    private final DoubleSetting speed = add(new DoubleSetting(ID, "speed", 1.7, 0.1, 5, 0.1));
    private final BoolSetting landClose = add(new BoolSetting(ID, "land_close", false));
    private final SilentItemUse use = new SilentItemUse(SwitchSource.ELYTRA_CONTROL);
    private RocketBoostTimer boost;
    private ClientPlayerEntity pilot;
    private ClientWorld world;
    private Vec3d heldVelocity, directVelocity;
    private double levelY = Double.NaN;
    private int waitForThrustUntil;
    private boolean warned;

    public ElytraControl() {
        super(ID, ModuleCategory.MOVEMENT);
        for (var setting : List.of(mode, hover, power, autoRocket, inventory, level, speed, landClose))
            setting.description(() -> Text.translatable(setting.translationKey() + ".description"));
        autoRocket.visibleWhen(() -> power.get() == Power.FIREWORK);
        inventory.visibleWhen(() -> autoRocket.isVisible() && autoRocket.get());
        level.visibleWhen(() -> power.get() == Power.FIREWORK);
        speed.visibleWhen(() -> power.get() == Power.DIRECT);
        RotationManager.register(SOURCE, this::tick);
        ClientTickEvents.END_WORLD_TICK.register(this::afterEntities);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> reset());
    }

    private static boolean gliding(ClientPlayerEntity player) {
        return player != null && player.isGliding() && player.isAlive() && !player.isRemoved()
                && !player.isSpectator() && !player.hasVehicle() && !player.getAbilities().flying
                && !player.isOnGround() && !player.isClimbing() && !player.isTouchingWater() && !player.isInLava();
    }

    private static PlayerInput input(GameOptions options) {
        return new PlayerInput(options.forwardKey.isPressed(), options.backKey.isPressed(),
                options.leftKey.isPressed(), options.rightKey.isPressed(), options.jumpKey.isPressed(),
                options.sneakKey.isPressed(), false);
    }

    private void tick(MinecraftClient mc) {
        if (!enabled() && pilot == null) return;
        var player = mc.player;
        if (pilot != null && (pilot != player || world != mc.world)) reset();
        if (!enabled() || !gliding(player) || mc.world == null || mc.interactionManager == null
                || mc.world.getRegistryKey().equals(World.END) && YachiyoC.modules().byId("auto_elytra").enabled()) {
            if (pilot != null && player.isOnGround() && landClose.get()) setEnabled(false);
            if (pilot != null) reset();
            return;
        }
        if (mc.isPaused()) return;
        boolean resuming = heldVelocity != null;
        heldVelocity = directVelocity = null;
        if (pilot == null) {
            pilot = player;
            world = mc.world;
            boost = new RocketBoostTimer();
        }
        int attached = power.get() == Power.FIREWORK ? boost.observe(player) : 0;
        if (attached > 0) waitForThrustUntil = 0;
        // RotationManager restored the independent camera before calling the registered handlers.
        ElytraCourse course = mc.currentScreen == null
                ? ElytraCourse.from(input(mc.options), mode.get(), player.getYaw(), player.getPitch()) : null;
        if (course == null || !course.horizontal() || power.get() != Power.FIREWORK || !level.get())
            levelY = Double.NaN;
        if (course == null) {
            use.cancel();
            warned = false;
            // Opening the wings and moving can share a server tick. Let the first airborne
            // updates finish so the server has a glide step after the jump before we pause.
            if (hover.get() && player.getGlidingTicks() >= 3) heldVelocity = player.getVelocity();
            return;
        }
        if (power.get() == Power.GLIDE) {
            use.cancel();
            waitForThrustUntil = 0;
            RotationManager.steerSilent(SOURCE, course.yaw(), course.pitch(), null);
            return;
        }
        if (power.get() == Power.DIRECT) {
            use.cancel();
            directVelocity = course.velocity(speed.get());
            return;
        }

        float pitch = course.pitch();
        if (level.get() && course.horizontal()) {
            // Re-anchor after a teleport or sustained unpowered glide.
            if (!Double.isFinite(levelY) || Math.abs(levelY - player.getY()) > 6) levelY = player.getY();
            pitch = course.levelPitch(player.getVelocity(), player.getFinalGravity(), attached, levelY - player.getY());
        }
        boolean ready = autoRocket.get() && boost.ready(player.age, 0);
        if (!RotationManager.steerSilent(SOURCE, course.yaw(), pitch, ready ? () -> launch(mc, resuming) : null)) {
            use.cancel();
            levelY = Double.NaN;
            return;
        }
        if (!ready) use.cancel();
        if (hover.get() && player.age < waitForThrustUntil) heldVelocity = player.getVelocity();
    }

    private void launch(MinecraftClient mc, boolean resuming) {
        var result = use.use(mc, stack -> stack.isOf(Items.FIREWORK_ROCKET), inventory.get(),
                hand -> boost.launch(mc, hand, ID));
        if (result == SilentItemUse.Result.MISSING && !warned) {
            mc.player.sendMessage(Text.translatable("message.yachiyoc.elytra_control.missing"), true);
            warned = true;
        } else if (result == SilentItemUse.Result.USED) {
            warned = false;
            // Give the server a few ticks to attach the rocket before releasing stored momentum.
            if (resuming) waitForThrustUntil = pilot.age + 4;
        }
    }

    private static ElytraControl active(ClientPlayerEntity player) {
        var modules = YachiyoC.modules();
        return modules != null && modules.byId(ID) instanceof ElytraControl control && control.enabled()
                && control.pilot == player && control.world == player.getEntityWorld() && gliding(player) ? control : null;
    }

    /** Keep the module enabled and resume from the position and velocity applied by vanilla. */
    public static void acceptServerPosition(MinecraftClient mc) {
        var modules = YachiyoC.modules();
        if (mc.player == null || modules == null || !(modules.byId(ID) instanceof ElytraControl control)
                || control.pilot != mc.player || control.world != mc.world
                || control.power.get() != Power.GLIDE) return;
        control.reset();
    }

    public static boolean hovering(ClientPlayerEntity player) {
        var control = active(player);
        return control != null && control.heldVelocity != null;
    }

    public static Vec3d glideVelocity(ClientPlayerEntity player, Vec3d vanilla) {
        var control = active(player);
        return control != null && control.directVelocity != null ? control.directVelocity : vanilla;
    }

    private void afterEntities(ClientWorld level) {
        // Rockets tick independently of travel. Do not accumulate their thrust while hovering.
        if (heldVelocity != null && world == level && hovering(pilot)) pilot.setVelocity(heldVelocity);
    }

    private void reset() {
        RotationManager.release(SOURCE);
        use.cancel();
        pilot = null;
        world = null;
        boost = null;
        heldVelocity = directVelocity = null;
        waitForThrustUntil = 0;
        levelY = Double.NaN;
        warned = false;
    }

    @Override public void onDisable() { reset(); }
}
