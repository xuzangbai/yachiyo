package dev.yachiyoc.ui.home;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.mixin.ScreenWidgetAccessor;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.lang.ref.WeakReference;

/** Select the home before initialization. Only the active screen receives Fabric's screen events. */
public final class HomeScreens {
    private static final Text SHOW_YACHIYO = Text.translatable("ui.yachiyoc.home.yachiyo");
    private static WeakReference<Screen> replacement = new WeakReference<>(null);

    private HomeScreens() { }

    public static Screen route(Screen requested) {
        if (YachiyoC.config().data().vanillaHomeScreen) {
            return requested instanceof YachiyoHomeScreen home ? home.classic() : requested;
        }
        if (requested == null || requested instanceof TitleScreen || isReplacement(requested)) {
            return new YachiyoHomeScreen(requested);
        }
        return requested;
    }

    public static boolean isReplacement(Screen screen) {
        return screen != null && (screen == replacement.get()
                || screen instanceof TitleScreen && screen.getClass() != TitleScreen.class);
    }

    public static void afterOpen(MinecraftClient client, Screen target) {
        // Some mods replace the title with an unrelated Screen during setScreen or AFTER_INIT.
        if (target != null && !(target instanceof TitleScreen)) return;
        Screen actual = client.currentScreen;
        if (actual == null || actual instanceof TitleScreen || actual instanceof YachiyoHomeScreen
                || actual == replacement.get() || client.world != null) return;
        replacement = new WeakReference<>(actual);
        installSwitch(client, actual);
    }

    public static void registerScreenEntry() {
        var phase = Identifier.of(YachiyoC.MOD_ID, "home_switch");
        ScreenEvents.AFTER_INIT.addPhaseOrdering(Event.DEFAULT_PHASE, phase);
        ScreenEvents.AFTER_INIT.register(phase, (client, screen, width, height) -> {
            if (client.currentScreen == screen && client.world == null
                    && (screen instanceof TitleScreen || isReplacement(screen))) {
                installSwitch(client, screen);
            }
        });
    }

    private static void installSwitch(MinecraftClient client, Screen screen) {
        int width = Math.clamp(client.textRenderer.getWidth(SHOW_YACHIYO) + 16, 1, Math.max(1, screen.width - 12));
        var toggle = screen.children().stream().filter(HomeSwitch.class::isInstance)
                .map(HomeSwitch.class::cast).findFirst().orElseGet(() ->
                        ((ScreenWidgetAccessor) screen).yachiyoc$addDrawableChild(new HomeSwitch(width,
                                button -> switchTo(client, new YachiyoHomeScreen(screen), false))));
        toggle.setWidth(width);
        toggle.place(screen);
        // A replacement may implement its own rendering and input without calling Screen's methods.
        ScreenEvents.afterRender(screen).register((current, context, x, y, delta) -> {
            if (!toggle.drawn) toggle.render(context, x, y, delta);
            toggle.drawn = false;
        });
        ScreenMouseEvents.allowMouseClick(screen).register((current, click) -> !toggle.mouseClicked(click, false));
    }

    private static final class HomeSwitch extends ButtonWidget.Text {
        private boolean drawn;

        HomeSwitch(int width, PressAction action) {
            super(6, 6, width, 20, SHOW_YACHIYO, action, DEFAULT_NARRATION_SUPPLIER);
        }

        private void place(Screen screen) {
            for (int y = 6; y + getHeight() <= screen.height; y += getHeight() + 4) {
                setY(y);
                if (screen.children().stream().noneMatch(child -> child != this
                        && child instanceof ClickableWidget widget && widget.visible
                        && widget.getNavigationFocus().intersects(getNavigationFocus()))) return;
            }
            setY(6);
        }

        @Override
        protected void drawIcon(DrawContext context, int x, int y, float delta) {
            drawn = true;
            super.drawIcon(context, x, y, delta);
        }
    }

    public static void toggleLayout() {
        setClassicLayout(!YachiyoC.config().data().vanillaHomeScreen);
    }

    private static void setClassicLayout(boolean useClassic) {
        YachiyoC.config().data().vanillaHomeScreen = useClassic;
        YachiyoC.config().save();
    }

    static void switchTo(MinecraftClient client, Screen screen, boolean useClassic) {
        setClassicLayout(useClassic);
        client.setScreen(screen);
    }
}
