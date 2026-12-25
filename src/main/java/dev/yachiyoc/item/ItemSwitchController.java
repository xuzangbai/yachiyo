package dev.yachiyoc.item;

import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.mixin.ClientPlayerEntityAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.PlayerInput;

/**
 * One handle per caller. Call acquire before committing any transfer bookkeeping.
 * A false result means retry the operation next tick with freshly validated slots.
 * Hotbar selections and manual screen clicks never request an input pause.
 */
public final class ItemSwitchController {
    public static final ItemSwitchController AURA = new ItemSwitchController(SwitchSource.AURA);
    public static final ItemSwitchController FOOD = new ItemSwitchController(SwitchSource.FOOD);
    public static final ItemSwitchController ELYTRA = new ItemSwitchController(SwitchSource.ELYTRA);
    public static final ItemSwitchController FILL = new ItemSwitchController(SwitchSource.FILL);

    private final SwitchSource source;

    public ItemSwitchController(SwitchSource source) {
        if (!source.supports(SwitchSource.Channel.INVENTORY)) throw new IllegalArgumentException(source.moduleId);
        this.source = source;
    }

    private static ItemSwitchSettings settings = ItemSwitchSettings.DEFAULT;
    private static SwitchGate gate = new SwitchGate(settings);
    private static ClientPlayerEntity player;
    private static ClientWorld world;

    public static void initialize() {
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (mc.player != player || mc.world != world || player != null && !player.isAlive()) {
                reset(mc.player, mc.world);
            }
            gate.beginTick();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> reset(null, null));
    }

    private static void reset(ClientPlayerEntity current, ClientWorld level) {
        player = current;
        world = level;
        gate = new SwitchGate(settings);
    }

    public static void configure(ConfigData data) {
        if (data.itemSwitch == null) data.itemSwitch = ItemSwitchSettings.DEFAULT;
        settings = data.itemSwitch;
        gate = new SwitchGate(settings);
    }

    public static ItemSwitchSettings settings() { return settings; }

    /** Automatic input providers should yield to a pending inventory operation before input is sampled. */
    public static boolean needsIdleInput() { return gate.needsIdleInput(); }

    /** Called once after keyboard/pathfinding input and before vanilla applies it. */
    public static ItemSwitchSettings.Mode pauseSample(ClientPlayerEntity current) {
        if (player != current || world == null || !current.isAlive() || !settings.enabled()) return null;
        // The sprint flag here still belongs to the previous tick. Check it at the point of use.
        return gate.sample(!PlayerInput.DEFAULT.equals(current.input.playerInput)) ? gate.pauseMode() : null;
    }

    public boolean acquire() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (player == null || mc.player != player || world == null || world != mc.world
                || mc.interactionManager == null || !player.isAlive() || mc.isPaused()) return false;
        if (!settings.enabled()) return true;
        boolean active = player.isSneaking() || !PlayerInput.DEFAULT.equals(player.input.playerInput)
                || !PlayerInput.DEFAULT.equals(player.getLastPlayerInput());
        // Holding the sprint key while sneaking or standing still does not imply sprinting.
        boolean sprinting = player.isSprinting() || ((ClientPlayerEntityAccessor) player).yachiyoc$lastSprinting();
        return gate.acquire(source, active, sprinting);
    }

    public void cancel() { gate.cancel(source); }

    public boolean swap(ScreenHandler handler, int slot, int hotbar) {
        return PlayerInventory.isValidHotbarIndex(hotbar) && click(handler, slot, hotbar, SlotActionType.SWAP);
    }

    public boolean click(ScreenHandler handler, int slot, int button, SlotActionType type) {
        if (player == null || handler != player.currentScreenHandler || slot < 0 || slot >= handler.slots.size()
                || !acquire()) return false;
        MinecraftClient.getInstance().interactionManager.clickSlot(handler.syncId, slot, button, type, player);
        return true;
    }
}
