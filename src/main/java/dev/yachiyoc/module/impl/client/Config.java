package dev.yachiyoc.module.impl.client;

import dev.yachiyoc.YachiyoC;

import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ButtonSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.FontSetting;
import dev.yachiyoc.module.setting.StringSetting;
import dev.yachiyoc.platform.Chat;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import dev.yachiyoc.ui.render.Text2D;
import dev.yachiyoc.ui.UiStyle;
import dev.yachiyoc.ui.ItemSwitchScreen;
import dev.yachiyoc.ui.loading.LoadingPreferences;
import dev.yachiyoc.ui.home.HomeScreens;
import dev.yachiyoc.ui.menuvideo.MenuBackgroundSettingsScreen;
import net.minecraft.text.Text;

/**
 * Client chat display settings. This is a settings-only module; it has no
 * toggle capsule and opens the floating settings window.
 */
public final class Config extends Module {
    public final BoolSetting smoothMotion = add(new BoolSetting("client.config", "smooth_motion", true));
    public final ButtonSetting itemSwitch = add(new ButtonSetting("client.config", "item_switch",
            ItemSwitchScreen::open, () -> Text.translatable("ui.yachiyoc.item_switch.open")));
    public final ButtonSetting menuBackground = add(new ButtonSetting(
            "client.config", "menu_background", MenuBackgroundSettingsScreen::open));
    public final ButtonSetting homeLayout = add(new ButtonSetting(
            "client.config", "home_layout", HomeScreens::toggleLayout,
            () -> Text.translatable(YachiyoC.config().data().vanillaHomeScreen
                    ? "ui.yachiyoc.home.layout.vanilla" : "ui.yachiyoc.home.layout.yachiyo")));
    public final BoolSetting liquidGlass = add(new BoolSetting("client.config", "liquid_glass", true));
    public final DoubleSetting glassStrength = add(new DoubleSetting(
            "client.config", "glass_strength", 0.65, 0.1, 1.0, 0.05));
    public final BoolSetting moonSound = add(new BoolSetting("client.config", "moon_sound", true));
    public final DoubleSetting moonVolume = add(new DoubleSetting("client.config", "moon_volume", 85, 0, 100, 1));
    public final DoubleSetting moonHover = add(new DoubleSetting("client.config", "moon_hover", 90, 0, 100, 1));
    public final DoubleSetting moonActions = add(new DoubleSetting("client.config", "moon_actions", 100, 0, 100, 1));
    public final ButtonSetting moonPreview = add(new ButtonSetting("client.config", "moon_preview",
            () -> playMoonSound("open"), () -> Text.translatable("moon.yachiyoc.preview")));
    public final BoolSetting loadingAnimation = add(new BoolSetting("client.config", "loading_animation", true));
    public final BoolSetting loadingSound = add(new BoolSetting("client.config", "loading_sound", true));
    public final DoubleSetting loadingVolume = add(new DoubleSetting("client.config", "loading_volume", 0.5, 0, 1, 0.05));
    public final EnumSetting<RotationMode> rotationMode = add(new EnumSetting<>(
            "client.config", "rotation_mode", RotationMode.class,
            RotationManager.DEFAULT_MODE, RotationManager::setDefaultMode));
    public final BoolSetting legacySilentMovementSync = add(new BoolSetting(
            "client.config", "legacy_silent_movement_sync", false, this::applyLegacySilentMovementSync));
    public final FontSetting font = add(new FontSetting("client.config", "font"));
    public final StringSetting displayPrefix =
            add(new StringSetting("client.config", "chat_prefix", "YachiyoC", Chat::setDisplayName));
    public final ColorSetting prefixColor =
            add(new ColorSetting("client.config", "prefix_color", 0xFFFF69B4, Chat::setPrefixColor));
    public final ColorSetting moduleNameColor =
            add(new ColorSetting("client.config", "module_name_color", 0xFFFFFFFF, Chat::setNameColor));
    public final ColorSetting enabledColor =
            add(new ColorSetting("client.config", "enabled_color", 0xFF4FA3FF, Chat::setEnabledColor));
    public final ColorSetting disabledColor =
            add(new ColorSetting("client.config", "disabled_color", 0xFFFF5555, Chat::setDisabledColor));

    private void applyLegacySilentMovementSync() {
        RotationManager.setLegacySilentMovementSync(legacySilentMovementSync.get());
    }

    public void playMoonSound(String name) {
        if (!moonSound.get()) return;
        double level = name.startsWith("hover") ? moonHover.get() : moonActions.get();
        float volume = (float) (moonVolume.get() * level / 10000);
        if (volume > 0) dev.yachiyoc.platform.SoundPlayer.play("moon_" + name, volume);
    }

    public Config() {
        super("config", ModuleCategory.CLIENT, true, false);
        UiStyle.configure(smoothMotion, liquidGlass, glassStrength);
        LoadingPreferences.configure(loadingAnimation, loadingSound, loadingVolume);
        glassStrength.visibleWhen(liquidGlass::get);
        group("appearance", smoothMotion, menuBackground, homeLayout, liquidGlass, glassStrength, font);
        group("item_switch", itemSwitch);
        itemSwitch.description(() -> Text.translatable(itemSwitch.translationKey() + ".description"));
        group("moon_audio", moonSound, moonVolume, moonHover, moonActions, moonPreview);
        homeLayout.description(() -> Text.translatable("setting.yachiyoc.client.config.home_layout.description"));
        menuBackground.description(() -> Text.translatable("setting.yachiyoc.client.config.menu_background.description"));
        group("loading", loadingAnimation, loadingSound, loadingVolume);
        loadingSound.visibleWhen(loadingAnimation::get);
        loadingVolume.visibleWhen(() -> loadingAnimation.get() && loadingSound.get());
        loadingAnimation.description(() -> Text.translatable("setting.yachiyoc.client.config.loading_animation.description"));
        loadingSound.description(() -> Text.translatable("setting.yachiyoc.client.config.loading_sound.description"));
        loadingVolume.description(() -> Text.translatable("setting.yachiyoc.client.config.loading_volume.description"));
        group("chat", displayPrefix, prefixColor, moduleNameColor, enabledColor, disabledColor);
        group("rotation", rotationMode, legacySilentMovementSync);
        smoothMotion.description(() -> Text.translatable("setting.yachiyoc.client.config.smooth_motion.description"));
        liquidGlass.description(() -> Text.translatable("setting.yachiyoc.client.config.liquid_glass.description"));
        glassStrength.description(() -> Text.translatable("setting.yachiyoc.client.config.glass_strength.description"));
        RotationManager.setDefaultMode(rotationMode.get());
        applyLegacySilentMovementSync();
        rotationMode.description(() -> Text.translatable("setting.yachiyoc.client.config.rotation_mode.description"));
        legacySilentMovementSync.description(() -> Text.translatable(legacySilentMovementSync.translationKey() + ".description"));
        font.description(() -> Text.translatable("setting.yachiyoc.client.config.font.description",
                FontSetting.folder().toString()));
        Text2D.setFont(dev.yachiyoc.ui.render.FontChoice.VANILLA);
        Chat.setDisplayName(displayPrefix.get());
        Chat.setPrefixColor(prefixColor.get());
        Chat.setNameColor(moduleNameColor.get());
        Chat.setEnabledColor(enabledColor.get());
        Chat.setDisabledColor(disabledColor.get());
    }
}
