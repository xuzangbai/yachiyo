package dev.yachiyoc.ui.home;

import dev.yachiyoc.platform.Debug;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerWarningScreen;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.client.realms.gui.screen.RealmsMainScreen;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.server.MinecraftServer;
import net.minecraft.text.Text;
import net.minecraft.world.gen.GeneratorOptions;
import net.minecraft.world.gen.WorldPresets;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** All destinations return to the screen that opened them, including demo-world prompts. */
record HomeAction(Text label, Runnable press, boolean active, Text disabledReason) {
    private static final String DEMO = "Demo_World";

    HomeAction(String key, Runnable press) {
        this(Text.translatable(key), press, true, null);
    }

    static List<HomeAction> play(MinecraftClient client, Screen home) {
        var actions = new ArrayList<HomeAction>();
        if (client.isDemo()) {
            boolean exists = demoExists(client);
            actions.add(new HomeAction("menu.playdemo", () -> {
                var loader = client.createIntegratedServerLoader();
                if (exists) loader.start(DEMO, () -> client.setScreen(home));
                else loader.createAndStart(DEMO, MinecraftServer.DEMO_LEVEL_INFO, GeneratorOptions.DEMO_OPTIONS,
                        WorldPresets::createDemoOptions, home);
            }));
            actions.add(new HomeAction(Text.translatable("menu.resetdemo"), () -> confirmReset(client, home), exists, null));
        } else {
            actions.add(new HomeAction("menu.singleplayer", () -> client.setScreen(new SelectWorldScreen(home))));
            Text reason = multiplayerDisabled(client);
            actions.add(new HomeAction(Text.translatable("menu.multiplayer"), () -> client.setScreen(
                    client.options.skipMultiplayerWarning ? new MultiplayerScreen(home) : new MultiplayerWarningScreen(home)),
                    reason == null, reason));
            actions.add(new HomeAction(Text.translatable("menu.online"),
                    () -> client.setScreen(new RealmsMainScreen(home)), reason == null, reason));
        }
        if (FabricLoader.getInstance().isModLoaded("modmenu")) {
            actions.add(new HomeAction("modmenu.title", () -> openMods(client, home)));
        }
        if (SharedConstants.isDevelopment) {
            actions.add(new HomeAction("ui.yachiyoc.home.test_world",
                    () -> CreateWorldScreen.showTestWorld(client, () -> client.setScreen(home))));
        }
        return actions;
    }

    private static Text multiplayerDisabled(MinecraftClient client) {
        if (client.isMultiplayerEnabled()) return null;
        if (client.isUsernameBanned()) return Text.translatable("title.multiplayer.disabled.banned.name");
        var ban = client.getMultiplayerBanDetails();
        if (ban == null) return Text.translatable("title.multiplayer.disabled");
        return Text.translatable(ban.expires() == null
                ? "title.multiplayer.disabled.banned.permanent" : "title.multiplayer.disabled.banned.temporary");
    }

    private static void openMods(MinecraftClient client, Screen home) {
        try {
            var type = Class.forName("com.terraformersmc.modmenu.gui.ModsScreen").asSubclass(Screen.class);
            client.setScreen(type.getConstructor(Screen.class).newInstance(home));
        } catch (ReflectiveOperationException | LinkageError e) {
            Debug.log("home", "Cannot open Mod Menu: %s", e);
        }
    }

    private static boolean demoExists(MinecraftClient client) {
        try (var session = client.getLevelStorage().createSessionWithoutSymlinkCheck(DEMO)) {
            return session.levelDatExists();
        } catch (IOException e) {
            SystemToast.addWorldAccessFailureToast(client, DEMO);
            return false;
        }
    }

    private static void confirmReset(MinecraftClient client, Screen home) {
        if (!demoExists(client)) return;
        client.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                try (var session = client.getLevelStorage().createSessionWithoutSymlinkCheck(DEMO)) {
                    session.deleteSessionLock();
                } catch (IOException e) {
                    SystemToast.addWorldDeleteFailureToast(client, DEMO);
                }
            }
            client.setScreen(home);
        }, Text.translatable("selectWorld.deleteQuestion"),
                Text.translatable("selectWorld.deleteWarning", MinecraftServer.DEMO_LEVEL_INFO.getLevelName()),
                Text.translatable("selectWorld.deleteButton"), ScreenTexts.CANCEL));
    }
}
