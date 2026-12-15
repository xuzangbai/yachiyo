package dev.yachiyoc.module.impl.player;

import com.mojang.authlib.GameProfile;
import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.item.FoodChecks;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.module.impl.tools.structure.StructureFixtures;
import dev.yachiyoc.module.setting.RegistryListSetting;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;
import net.minecraft.network.packet.c2s.common.SyncedClientOptions;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.List;
import java.util.UUID;

public final class AutoEatTest {
    public static void main(String[] args) throws Exception {
        var loader = new Knot(EnvType.CLIENT).init(new String[]{"--gameDir", "."});
        loader.loadClass(AutoEatTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws Exception {
        if (!AutoEatTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        // Apply the input and interaction mixins, including their injection points, without opening a window.
        for (String type : List.of("MinecraftClient", "Mouse", "option.KeyBinding", "network.ClientPlayerInteractionManager"))
            Class.forName("net.minecraft.client." + type, false, AutoEatTest.class.getClassLoader());
        checkThresholds();
        StructureFixtures.withWorld(world -> {
            checkSettings();
            var player = new ServerPlayerEntity(world.getServer(), world, new GameProfile(UUID.randomUUID(), "Tester"),
                    SyncedClientOptions.createDefault());
            FoodChecks.verify(player);
        });
        System.out.println("Auto Eat threshold, priority, delay, inventory, configuration and mixin checks passed");
    }

    private static void checkThresholds() {
        var limits = new AutoEat.Thresholds();
        assert !limits.needsFood(20, 15, 10, 14);
        assert limits.needsFood(20, 14, 10, 14);
        limits.ate();
        assert limits.needsFood(20, 14, 10, 14);
        assert !limits.needsFood(20, 15, 10, 14) : "Stop short of full hunger";
        assert limits.needsFood(10, 17, 10, 14);
        limits.ate();
        assert !limits.needsFood(10, 18, 10, 14) : "Allow regeneration before consuming more";
        assert limits.needsFood(9, 18, 10, 14);
        limits.ate();
        assert limits.needsFood(9, 12, 10, 14);
        assert !limits.needsFood(9, 15, 10, 14);
        limits.reset();
        assert !limits.needsFood(1, 15, 0, 14);
    }

    private static void checkSettings() {
        var registry = new ModuleRegistry();
        var module = new AutoEat();
        registry.register(module);
        assert module.category() == ModuleCategory.PLAYER && !module.enabled() && module.implemented();
        var data = new ConfigData();
        registry.save(data);
        var settings = data.moduleSettings.get("auto_eat");
        assert settings.get("inventory").getAsBoolean();
        assert !settings.get("pause_baritone").getAsBoolean();
        assert !settings.containsKey("pause_aura") : "Aura owns the existing pause setting";
        assert settings.get("retry").getAsDouble() == 5;
        var foods = (RegistryListSetting) module.settings().stream().filter(s -> s.id().equals("foods"))
                .findFirst().orElseThrow();
        assert foods.count() > 0 && !foods.contains("minecraft:enchanted_golden_apple");
        foods.clear();
        foods.toggle("minecraft:apple");
        foods.toggle("minecraft:bread");
        registry.save(data);
        foods.reset();
        registry.load(data);
        assert foods.selected().equals(List.of("minecraft:apple", "minecraft:bread"));
        foods.clear();
        registry.save(data);
        foods.reset();
        registry.load(data);
        assert foods.count() == 0;
    }
}
