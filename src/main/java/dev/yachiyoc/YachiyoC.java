package dev.yachiyoc;

import dev.yachiyoc.command.CommandManager;
import dev.yachiyoc.config.ConfigManager;
import dev.yachiyoc.config.ModuleProfiles;
import dev.yachiyoc.easteregg.Him;
import dev.yachiyoc.hud.HudManager;
import dev.yachiyoc.item.ItemSwitchController;
import dev.yachiyoc.item.HotbarSwitchController;
import dev.yachiyoc.net.PacketOrderManager;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationSource;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.module.TriggerMode;
import dev.yachiyoc.module.impl.player.SilentFirework;
import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.Setting;
import dev.yachiyoc.platform.Chat;
import dev.yachiyoc.platform.Keybinds;
import dev.yachiyoc.ui.ClickGuiScreen;
import dev.yachiyoc.ui.moon.MoonScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * YachiyoC client entry point.
 *
 * <p>Boot order matters: config is read first, then modules restore their state,
 * then keybinds/commands are registered. UI never touches disk directly.</p>
 */
public final class YachiyoC implements ClientModInitializer {
    public static final String MOD_ID = "yachiyoc";
    public static final String NAME = "YachiyoC";

    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final Map<String, Boolean> KEY_STATE = new HashMap<>();
    private static final Map<String, Boolean> HOLD_BASELINE = new HashMap<>();

    private static ConfigManager config;
    private static ModuleProfiles profiles;
    private static ModuleRegistry modules;
    private static CommandManager commands;

    public static ConfigManager config() {
        return config;
    }

    public static ModuleProfiles profiles() {
        return profiles;
    }

    /** A held key from the previous profile must not switch the restored module back on release. */
    public static void resetKeyState(Module module) {
        HOLD_BASELINE.remove(module.id());
        KEY_STATE.remove(module.id());
        String prefix = module.id() + "#";
        KEY_STATE.keySet().removeIf(id -> id.startsWith(prefix));
    }

    public static ModuleRegistry modules() {
        return modules;
    }

    public static CommandManager commands() {
        return commands;
    }

    public static String prefix() {
        return config.data().prefix;
    }

    public static String version() {
        return FabricLoader.getInstance()
                .getModContainer(MOD_ID)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("dev");
    }

    @Override
    public void onInitializeClient() {
        long start = System.currentTimeMillis();
        config = new ConfigManager();
        config.load();
        dev.yachiyoc.platform.Debug.setAll(config.data().debugFeatures);

        PacketOrderManager.initialize();
        ItemSwitchController.configure(config.data());
        ItemSwitchController.initialize();
        HotbarSwitchController.configure(config.data());
        HotbarSwitchController.initialize();
        modules = new ModuleRegistry();
        modules.bootstrap();
        modules.load(config.data());
        profiles = new ModuleProfiles(config, modules);
        RotationManager.configure(config.data().rotationPriority);

        HudManager.bootstrap();
        HudManager.load(config.data());
        HudElementRegistry.addLast(Identifier.of("yachiyoc", "hud"),
                (context, tickCounter) -> HudManager.render(context));
        dev.yachiyoc.render.WorldRenderHook.register();

        commands = new CommandManager();
        commands.bootstrap();

        Keybinds.init();
        Keybinds.apply(config.data().openKey);
        dev.yachiyoc.ui.menuvideo.MenuBackground.registerScreenEntry();
        dev.yachiyoc.ui.home.HomeScreens.registerScreenEntry();

        ClientLifecycleEvents.CLIENT_STARTED.register(YachiyoC::onClientStarted);
        ClientTickEvents.END_CLIENT_TICK.register(YachiyoC::onEndTick);
        ClientTickEvents.END_CLIENT_TICK.register(Him::tick);
        ClientSendMessageEvents.ALLOW_CHAT.register(commands::handle);
        Runtime.getRuntime().addShutdownHook(new Thread(YachiyoC::saveAll, "YachiyoC-save"));

        LOGGER.info("{} {} ready in {} ms ({} modules)",
                NAME, version(), System.currentTimeMillis() - start, modules.count());
    }

    private static void onEndTick(MinecraftClient client) {
        dev.yachiyoc.ui.menuvideo.MenuBackground.tick(client);
        while (Keybinds.OPEN_GUI != null && Keybinds.OPEN_GUI.wasPressed()) {
            if (client.currentScreen == null) {
                openClickGui();
            }
        }
        if (client.currentScreen == null) {
            pollModuleKeys(client);
        } else {
            releaseHeldModules(client);
        }
    }

    private static void pollModuleKeys(MinecraftClient client) {
        for (Module module : modules.all()) {
            int key = module.bind.get();
            if (!Keybinds.isMouse(key)) updateModuleKey(module, Keybinds.isPressed(client.getWindow(), key));
            pollSettingKeys(client, module);
        }
    }

    private static void updateModuleKey(Module module, boolean down) {
        if (down == KEY_STATE.getOrDefault(module.id(), false)) return;
        KEY_STATE.put(module.id(), down);
        if (!down) {
            releaseModuleKey(module, true);
        } else if (module.trigger.get() == TriggerMode.HOLD) {
            setFromKey(module, true);
        } else if (module.trigger.get() == TriggerMode.HOLD_TOGGLE) {
            boolean baseline = module.enabled();
            HOLD_BASELINE.put(module.id(), baseline);
            setFromKey(module, !baseline);
        } else {
            setFromKey(module, !module.enabled());
        }
    }

    // Mouse taps can start and end within one tick. Only gameplay presses start actions.
    public static boolean onMouseButton(MinecraftClient client, int code, boolean down) {
        if (modules == null || !Keybinds.isMouse(code)) return false;
        if (down && (client.currentScreen != null || client.getOverlay() != null || client.player == null)) return false;
        boolean handled = false;
        for (Module module : modules.all()) {
            if (module.bind.get() == code) {
                updateModuleKey(module, down);
                handled = true;
            }
            if (!down) continue;
            if (module instanceof SilentFirework rocket && rocket.press(client, code)) handled = true;
            if (module.settingBinds().isEmpty()) continue;
            for (Setting<?> setting : module.settings()) {
                if (Module.bindable(setting) && module.bindOf(setting) == code) {
                    toggleSetting(module, setting);
                    handled = true;
                }
            }
        }
        return handled;
    }

    /**
     * 模块内单个功能的按键（和模块键完全独立）：
     * 一个键可以同时绑到多个功能上，按下去各自切一次，不做冲突检查。
     */
    private static void pollSettingKeys(MinecraftClient client, Module module) {
        for (Setting<?> setting : module.settings()) {
            if (!Module.bindable(setting)) {
                continue;
            }
            int key = module.bindOf(setting);
            if (key <= 0 || Keybinds.isMouse(key)) {
                continue;
            }
            String stateKey = module.id() + "#" + setting.id();
            boolean wasDown = KEY_STATE.getOrDefault(stateKey, false);
            boolean down = Keybinds.isPressed(client.getWindow(), key);
            if (down && !wasDown) {
                toggleSetting(module, setting);
            }
            KEY_STATE.put(stateKey, down);
        }
    }

    /** 切换模块里的一个功能（不动模块开关），并在聊天栏报一行。 */
    private static void toggleSetting(Module module, Setting<?> setting) {
        if (setting instanceof BoolSetting bool) {
            bool.set(!bool.get());
            notifySetting(module, setting,
                    Text.literal(bool.get() ? " + " : " - ")
                            .withColor(bool.get() ? Chat.enabledColor() : Chat.disabledColor()),
                    Text.translatable(bool.get()
                            ? "command.yachiyoc.state.on"
                            : "command.yachiyoc.state.off"));
        } else if (setting instanceof EnumSetting<?> enumSetting) {
            cycleEnum(enumSetting);
            notifySetting(module, setting,
                    Chat.name(Text.literal(" = ")),
                    Text.literal(enumSetting.displayValue()));
        }
        config.save();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void cycleEnum(EnumSetting<?> setting) {
        ((EnumSetting) setting).cycle();
    }

    /**
     * {@code [YachiyoC] + 杀戮光环 <切锤 + 开> 已开启}
     *
     * <p>开头的 +/- 和结尾的状态是**整个模块**的（和原来的模块提示一致），
     * 尖括号里是这次被切换的功能名 + 它的新状态。
     */
    private static void notifySetting(Module module, Setting<?> setting, Text sign, Text state) {
        if (!module.toggleFeedback()) return;
        boolean moduleOn = module.enabled();
        Text line = Chat.prefix()
                .append(Text.literal(moduleOn ? "+ " : "- ")
                        .withColor(moduleOn ? Chat.enabledColor() : Chat.disabledColor()))
                .append(Chat.name(module.name()))
                .append(Text.literal(" <"))
                .append(setting.label())
                .append(sign)
                .append(state)
                .append(Text.literal("> "))
                .append(Chat.status(moduleOn, Text.translatable(moduleOn
                        ? "module.yachiyoc.toggle.on"
                        : "module.yachiyoc.toggle.off")));
        Chat.replaceRaw("setting_toggle:" + module.id() + ":" + setting.id(), line);
    }

    public static void toggleModuleFromGui(Module module) {
        setModuleEnabled(module, !module.enabled());
    }

    private static void setFromKey(Module module, boolean enabled) {
        setModuleEnabled(module, enabled);
    }

    private static void setModuleEnabled(Module module, boolean enabled) {
        boolean before = module.enabled();
        module.setEnabled(enabled);
        if (before != module.enabled() && module.toggleFeedback()) {
            Text status = Chat.status(enabled, Text.translatable(enabled
                    ? "module.yachiyoc.toggle.on"
                    : "module.yachiyoc.toggle.off"));
            Text line = Chat.prefix()
                    .append(Text.literal(enabled ? "+ " : "- ")
                            .withColor(enabled ? Chat.enabledColor() : Chat.disabledColor()))
                    .append(Chat.name(module.name()))
                    .append(Text.literal(" "))
                    .append(status);
            Chat.replaceRaw("module_toggle:" + module.id(), line);
        }
    }

    private static void releaseModuleKey(Module module, boolean feedback) {
        Boolean target = switch (module.trigger.get()) {
            case HOLD -> false;
            case HOLD_TOGGLE -> HOLD_BASELINE.remove(module.id());
            case TOGGLE -> null;
        };
        if (target == null) return;
        if (feedback) setFromKey(module, target);
        else module.setEnabled(target);
    }

    private static void releaseHeldModules(MinecraftClient client) {
        for (Module module : modules.all()) {
            if (!KEY_STATE.getOrDefault(module.id(), false)) continue;
            // Only track an existing printer press. Typing a new key in chat must not start it.
            boolean printer = module instanceof SchematicPrinter;
            if (printer) {
                int key = module.bind.get();
                if (Keybinds.isPressed(client.getWindow(), key)) continue;
            }
            releaseModuleKey(module, printer);
            KEY_STATE.put(module.id(), false);
        }
    }

    public static void openClickGui() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (isClickGui(client.currentScreen)) {
            return;
        }
        client.setScreen(config.data().moonGui ? new MoonScreen() : new ClickGuiScreen());
    }

    public static boolean isClickGui(net.minecraft.client.gui.screen.Screen screen) {
        return screen instanceof ClickGuiScreen || screen instanceof MoonScreen;
    }

    public static void switchClickGui(boolean moon) {
        config.data().moonGui = moon;
        MinecraftClient.getInstance().setScreen(moon ? new MoonScreen() : new ClickGuiScreen());
        saveAll();
    }

    public static void saveAll() {
        if (config == null || modules == null) {
            return;
        }
        try {
            modules.save(config.data());
            config.data().rotationPriority = RotationSource.ids(RotationManager.order());
            HudManager.save(config.data());
            config.save();
        } catch (Throwable t) {
            LOGGER.error("Failed to save client state", t);
        }
    }

    public static void reloadAll() {
        config.load();
        ItemSwitchController.configure(config.data());
        HotbarSwitchController.configure(config.data());
        MinecraftClient client = MinecraftClient.getInstance();
        if (applyConfiguredLanguage(client)) {
            client.reloadResources();
        }
        modules.load(config.data());
        RotationManager.configure(config.data().rotationPriority);
        HudManager.load(config.data());
        Keybinds.apply(config.data().openKey);
    }

    private static void onClientStarted(MinecraftClient client) {
        if (applyConfiguredLanguage(client)) {
            client.reloadResources();
        }
    }

    /**
     * Applies the language from config once Minecraft's options are available.
     * During mod init {@code client.options} is still null, so this must run from
     * CLIENT_STARTED (or later).
     *
     * @return true when a resource reload is required
     */
    public static boolean applyConfiguredLanguage(MinecraftClient client) {
        String language = config.data().language;
        if (language == null || language.equalsIgnoreCase("auto") || client.options == null) {
            return false;
        }
        if (!language.equals(client.options.language)) {
            client.options.language = language;
            client.options.write();
            return true;
        }
        return false;
    }
}
