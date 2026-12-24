package dev.yachiyoc.module.impl.player;

import dev.yachiyoc.item.EatingController;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ButtonSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.ui.FoodConfigScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.List;

public final class AutoEat extends Module {
    private static final String ID = "auto_eat";
    private final BoolSetting inventory = add(new BoolSetting(ID, "inventory", true));
    private final DoubleSetting health = add(new DoubleSetting(ID, "health", 10, 0, 20, 0.5));
    private final DoubleSetting hunger = add(new DoubleSetting(ID, "hunger", 14, 0, 19, 1));
    private final DoubleSetting retry = add(new DoubleSetting(ID, "retry", 5, 0.1, 60, 0.1));
    private final BoolSetting pauseBaritone = add(new BoolSetting(ID, "pause_baritone", false));
    private final RegistryListSetting foods = add(new RegistryListSetting(ID, "foods", RegistryKind.ITEM, List.of(
            "minecraft:golden_carrot", "minecraft:cooked_beef", "minecraft:cooked_porkchop", "minecraft:bread",
            "minecraft:cooked_mutton", "minecraft:cooked_salmon", "minecraft:cooked_chicken", "minecraft:baked_potato",
            "minecraft:cooked_cod", "minecraft:cooked_rabbit", "minecraft:apple", "minecraft:carrot",
            "minecraft:pumpkin_pie", "minecraft:melon_slice", "minecraft:sweet_berries", "minecraft:beetroot")));
    private final EatingController eating = new EatingController();
    private final Thresholds thresholds = new Thresholds();
    private ClientPlayerEntity player;

    public AutoEat() {
        super(ID, ModuleCategory.PLAYER);
        foods.visibleWhen(() -> false);
        var edit = add(new ButtonSetting(ID, "edit",
                () -> FoodConfigScreen.open(foods, health, hunger, retry, inventory, pauseBaritone),
                () -> Text.translatable("ui.yachiyoc.food.edit", foods.count())));
        for (var setting : List.of(inventory, health, hunger, retry, pauseBaritone, edit))
            setting.description(() -> Text.translatable(setting.translationKey() + ".description"));
        // Choose the meal after rotation planning, before vanilla processes item use and movement.
        var phase = Identifier.of("yachiyoc", ID);
        ClientTickEvents.START_CLIENT_TICK.addPhaseOrdering(Event.DEFAULT_PHASE, phase);
        ClientTickEvents.START_CLIENT_TICK.register(phase, this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> onDisable());
    }

    @Override public void onDisable() {
        eating.stop();
        thresholds.reset();
        player = null;
    }

    private void tick(MinecraftClient mc) {
        if (player != null && (!enabled() || mc.player != player || !player.isAlive())) onDisable();
        if (!enabled() || mc.player == null || !mc.player.isAlive()) return;
        player = mc.player;
        float hp = player.getHealth();
        int food = player.getHungerManager().getFoodLevel();
        boolean needed = thresholds.needsFood(hp, food, health.get(), hunger.get());
        if (eating.tick(mc, needed, foods.selected(), inventory.get(), pauseBaritone.get(), retry.get())) {
            thresholds.ate();
        }
    }

    /** Health regenerates later than food. A low-health trigger gets one serving per injury. */
    static final class Thresholds {
        private float previous;
        private boolean fed;

        boolean needsFood(float hp, int food, double healthLimit, double foodLimit) {
            if (hp > healthLimit || hp < previous) fed = false;
            previous = hp;
            return food <= foodLimit || (!fed && hp <= healthLimit);
        }

        void ate() { fed = true; }
        void reset() { previous = 0; fed = false; }
    }
}
