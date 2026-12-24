package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.item.ItemSwitchController;
import dev.yachiyoc.item.ItemSwitchSettings;
import dev.yachiyoc.item.ItemSwitchSettings.Mode;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import static dev.yachiyoc.item.ItemSwitchSettings.MAX_TICKS;

/** The live controller only reads saved settings. Keep the entire edit session local to this screen. */
public final class ItemSwitchScreen extends Screen {
    private static final String PREFIX = "ui.yachiyoc.item_switch.";
    private static final int WIDTH = 620, HEIGHT = 366;
    private static final int START = 234, STEP = 36, TRACK = 245;
    private final Screen parent;
    private ItemSwitchSettings draft = ItemSwitchController.settings();
    private ItemSwitchSettings proposal;
    private boolean editing, dragging;
    private float scale, mx, my;

    private final Anim appear = new Anim(0, 280, Easing.OUT_BACK);
    private final Anim dialog = new Anim(0, 200, Easing.OUT_BACK);
    private final Anim toggle = new Anim(draft.enabled() ? 1 : 0);
    private final Anim thumb = new Anim(draft.ticks(), 150, Easing.OUT_QUART);
    private final Label heading = new Label("title"), subtitle = new Label("subtitle");
    private final Label on = new Label("on"), off = new Label("off");
    private final Label pause = new Label("pause"), idle = new Label("idle");
    private final Label pauseHint = new Label("pause_hint"), idleHint = new Label("idle_hint");
    private final Label sprintOnly = new Label("sprint_only"), disabled = new Label("disabled");
    private final Label sprintOnlyHint = new Label("sprint_only_hint"), disabledHint = new Label("disabled_hint");
    private final Label note = new Label("note"), warning = new Label("warning");
    private final Label fall = new Label("fall"), delay = new Label("delay"), reject = new Label("reject");
    private final Label[] times = new Label[MAX_TICKS], numbers = new Label[MAX_TICKS];
    private final Choice[] choices = {
            new Choice(Mode.PLAYER_FIRST, 24, "player", "sprint", Theme.ROTATION_BLUE),
            new Choice(Mode.ITEM_FIRST, 218, "item", "toolbox", Theme.ACCENT),
            new Choice(Mode.LEGACY, 412, "legacy", "RotateCcw", Theme.ROTATION_MINT)
    };
    private final Button back = new Button(398, 314, 76, "back", false);
    private final Button edit = new Button(484, 314, 112, "edit", true);
    private final Button reset = new Button(24, 314, 108, "reset", false);
    private final Button cancel = new Button(398, 314, 76, "cancel", false);
    private final Button save = new Button(484, 314, 112, "save", true);
    private final Button decline = new Button(314, 231, 82, "cancel", false);
    private final Button confirm = new Button(406, 231, 112, "confirm", true);

    public static void open() {
        var client = MinecraftClient.getInstance();
        client.setScreen(new ItemSwitchScreen(client.currentScreen));
    }

    public ItemSwitchScreen(Screen parent) {
        super(Text.translatable(PREFIX + "title"));
        this.parent = parent;
        for (int i = 0; i < MAX_TICKS; i++) {
            times[i] = new Label(Text.translatable(PREFIX + (i == 0 ? "time_one" : "time"), i + 1, 50 * (i + 1)));
            numbers[i] = new Label(Text.literal(Integer.toString(i + 1)));
        }
    }

    private record Label(Text text, int width) {
        Label(String key) { this(Text.translatable(PREFIX + key)); }
        Label(Text text) { this(text, Math.max(1, Text2D.width(text))); }

        void draw(DrawContext ctx, float x, float y, float room, float size, int color, boolean center) {
            float zoom = Math.min(size / Text2D.height(), room / width);
            Text2D.drawSmoothScaled(ctx, text, center ? x - width * zoom / 2 : x,
                    y - (Text2D.height() - 1) * zoom / 2, zoom, color);
        }
    }

    private boolean hit(float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private final class Button {
        final int x, y, w;
        final Label label;
        final boolean primary;
        final Anim hover = new Anim(0);

        Button(int x, int y, int w, String key, boolean primary) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.primary = primary;
            label = new Label(key);
        }

        boolean over() { return hit(x, y, w, 32); }

        void draw(DrawContext ctx) {
            hover.set(over() ? 1 : 0);
            float t = hover.value();
            int bg = primary ? Render2D.mix(Theme.ACCENT, Theme.TEXT, t * .16F)
                    : Render2D.mix(Theme.CARD, Theme.PRIMARY_CONTAINER, t);
            Render2D.roundedBox(ctx, x, y, w, 32, 11, primary ? bg : Render2D.mix(Theme.OUTLINE, Theme.ACCENT, t), bg);
            label.draw(ctx, x + w / 2F, y + 16, w - 14, 12, primary ? Theme.KNOB : Theme.TEXT, true);
        }
    }

    private final class Choice {
        final Mode mode;
        final int x, accent;
        final String icon;
        final Label name, hint;
        final Anim hover = new Anim(0), selected;

        Choice(Mode mode, int x, String key, String icon, int accent) {
            this.mode = mode;
            this.x = x;
            this.icon = icon;
            this.accent = accent;
            name = new Label(key);
            hint = new Label(key + "_hint");
            selected = new Anim(draft.mode() == mode ? 1 : 0);
        }

        boolean over() { return hit(x, 78, 184, 108); }

        void draw(DrawContext ctx) {
            hover.set(over() && draft.enabled() ? 1 : 0);
            selected.set(draft.mode() == mode ? 1 : 0);
            float t = selected.value(), h = hover.value();
            int line = Render2D.mix(Theme.OUTLINE, accent, Math.max(t, h * .6F));
            int bg = Render2D.mix(Theme.CARD, accent, .085F * t + .04F * h);
            Render2D.roundedBox(ctx, x, 78, 184, 108, 16, line, bg);
            Render2D.roundedRect(ctx, x + 14, 91, 30, 30, 10, Render2D.mix(bg, accent, .15F));
            MoonArt.icon(ctx, icon, x + 29, 106, 18, accent);
            Render2D.roundedBox(ctx, x + 152, 96, 17, 17, 8.5F, line, Render2D.mix(bg, accent, t));
            if (t > .5F) MoonArt.icon(ctx, "Check", x + 160.5F, 104.5F, 12, Theme.KNOB);
            name.draw(ctx, x + 15, 140, 154, 14, Theme.TEXT, false);
            hint.draw(ctx, x + 15, 164, 154, 11, Theme.TEXT_DIM, false);
        }
    }

    @Override protected void init() {
        scale = Math.min(width / (WIDTH + 54F), height / (HEIGHT + 40F));
        appear.set(1);
        dragging = false;
    }

    private float zoom() { return scale * (.94F + .06F * appear.value()); }
    private float popupZoom() { return .92F + .08F * dialog.value(); }

    private void pointer(double x, double y, float zoom) {
        mx = WIDTH / 2F + (float)(x - width / 2F) / zoom;
        my = HEIGHT / 2F + (float)(y - height / 2F) / zoom;
    }

    @Override public void renderBackground(DrawContext ctx, int x, int y, float delta) {
        Render2D.background(ctx, width, height, appear.value());
    }

    @Override public void render(DrawContext ctx, int x, int y, float delta) {
        float zoom = zoom();
        pointer(x, y, zoom);
        Render2D.pushScaledOrigin(ctx, (width - WIDTH * zoom) / 2, (height - HEIGHT * zoom) / 2, zoom);
        Render2D.elevation(ctx, 0, 0, WIDTH, HEIGHT, 24, Theme.SHADOW);
        Render2D.floatingSurface(ctx, 0, 0, WIDTH, HEIGHT, 24, Theme.WINDOW_BORDER, Theme.WINDOW, mx, my);
        if (proposal != null) mx = my = -1;
        Render2D.roundedRect(ctx, 24, 18, 40, 40, 13, Theme.PRIMARY_CONTAINER);
        MoonArt.icon(ctx, "storage_esp", 44, 38, 24, Theme.ACCENT);
        heading.draw(ctx, 77, 28, 360, 17, Theme.TEXT, false);
        subtitle.draw(ctx, 77, 50, 371, 11, Theme.TEXT_DIM, false);
        toggle.set(draft.enabled() ? 1 : 0);
        float t = toggle.value();
        (draft.enabled() ? on : off).draw(ctx, 506, 38, 70, 12, Theme.TEXT, true);
        Render2D.roundedRect(ctx, 548, 26, 48, 24, 12, Render2D.mix(Theme.OUTLINE_STRONG, Theme.ACCENT, t));
        Render2D.roundedRect(ctx, 551 + 24 * t, 29, 18, 18, 9, Theme.KNOB);

        if (!draft.enabled()) Render2D.pushOpacity(.53F);
        for (Choice choice : choices) choice.draw(ctx);
        if (!draft.enabled()) Render2D.popOpacity();
        timing(ctx);
        Render2D.horizontalLine(ctx, 24, 299, WIDTH - 48, Theme.SEPARATOR);
        if (editing) reset.draw(ctx);
        else note.draw(ctx, 24, 330, 354, 10.5F, Theme.TEXT_DIM, false);
        (editing ? cancel : back).draw(ctx);
        (editing ? save : edit).draw(ctx);
        if (proposal != null) {
            float pop = popupZoom();
            pointer(x, y, zoom * pop);
            drawWarning(ctx, pop);
        }
        Render2D.popScale(ctx);
        super.render(ctx, x, y, delta);
    }

    private void timing(DrawContext ctx) {
        Render2D.roundedBox(ctx, 24, 198, 572, 86, 16, Theme.OUTLINE, Theme.CARD);
        if (!draft.usesTickDelay()) {
            MoonArt.icon(ctx, draft.enabled() ? "RotateCcw" : "Power", 58, 241, 23, Theme.TEXT_DIM);
            (draft.enabled() ? sprintOnly : disabled).draw(ctx, 88, 229, 486, 13, Theme.TEXT, false);
            (draft.enabled() ? sprintOnlyHint : disabledHint).draw(ctx, 88, 254, 486, 11, Theme.TEXT_DIM, false);
            return;
        }
        boolean playerFirst = draft.mode() == Mode.PLAYER_FIRST;
        (playerFirst ? idle : pause).draw(ctx, 41, 222, 164, 13, Theme.TEXT, false);
        times[draft.ticks() - 1].draw(ctx, 41, 251, 164, 14, Theme.ACCENT, false);
        (playerFirst ? idleHint : pauseHint).draw(ctx, START - 5, 220, 346, 10.5F, Theme.TEXT_DIM, false);
        thumb.set(draft.ticks());
        float pos = START + STEP * (thumb.value() - 1);
        Render2D.roundedRect(ctx, START, TRACK - 2, (MAX_TICKS - 1) * STEP, 4, 2, Theme.OUTLINE);
        if (pos > START) Render2D.roundedRect(ctx, START, TRACK - 2, pos - START, 4, 2, Theme.ACCENT);
        for (int i = 0; i < MAX_TICKS; i++) {
            int x = START + STEP * i;
            boolean hot = hit(x - 13, TRACK - 11, 26, 42);
            int fg = i < draft.ticks() || hot ? Theme.ACCENT : Theme.OUTLINE_STRONG;
            Render2D.roundedRect(ctx, x - 4, TRACK - 4, 8, 8, 4, fg);
            numbers[i].draw(ctx, x, TRACK + 21, 28, 10.5F, hot || i == draft.ticks() - 1 ? Theme.ACCENT : Theme.TEXT_DIM, true);
        }
        Render2D.roundedRect(ctx, pos - 10, TRACK - 10, 20, 20, 10, Theme.ACCENT_SOFT);
        Render2D.roundedRect(ctx, pos - 7, TRACK - 7, 14, 14, 7, Theme.ACCENT);
        Render2D.roundedRect(ctx, pos - 3, TRACK - 3, 6, 6, 3, Theme.KNOB);
    }

    private void drawWarning(DrawContext ctx, float pop) {
        Render2D.roundedRect(ctx, 0, 0, WIDTH, HEIGHT, 24, Render2D.withAlpha(Theme.OVERLAY_TOP, .68F));
        Render2D.pushScale(ctx, WIDTH / 2F, HEIGHT / 2F, pop);
        Render2D.elevation(ctx, 80, 87, 460, 192, 19, Theme.SHADOW);
        Render2D.roundedBox(ctx, 80, 87, 460, 192, 19, Theme.WINDOW_BORDER, Theme.WINDOW);
        Render2D.roundedRect(ctx, 101, 116, 28, 28, 10, Theme.SECONDARY_CONTAINER);
        MoonArt.icon(ctx, "hole_esp", 115, 130, 18, Theme.DANGER);
        warning.draw(ctx, 141, 130, 369, 15, Theme.TEXT, false);
        fall.draw(ctx, 102, 161, 416, 11.5F, Theme.TEXT, false);
        delay.draw(ctx, 102, 184, 416, 11.5F, Theme.TEXT, false);
        reject.draw(ctx, 102, 207, 416, 11.5F, Theme.TEXT, false);
        decline.draw(ctx);
        confirm.draw(ctx);
        Render2D.popScale(ctx);
    }

    private void change(ItemSwitchSettings value) {
        if (editing) draft = value;
        else {
            proposal = value;
            dialog.snap(0);
            dialog.set(1);
        }
    }

    private void setTicks(int ticks) { change(new ItemSwitchSettings(draft.enabled(), draft.mode(), ticks)); }
    private void seek() { setTicks(1 + Math.round((mx - START) / STEP)); }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() != 0) return true;
        pointer(click.x(), click.y(), zoom() * (proposal != null ? popupZoom() : 1));
        if (proposal != null) {
            if (decline.over()) proposal = null;
            else if (confirm.over()) {
                editing = true;
                draft = proposal;
                proposal = null;
            }
        } else if ((editing ? cancel : back).over()) {
            close();
        } else if ((editing ? save : edit).over()) {
            if (!editing) change(draft);
            else {
                var config = YachiyoC.config();
                config.data().itemSwitch = draft;
                ItemSwitchController.configure(config.data());
                config.save();
                close();
            }
        } else if (editing && reset.over()) {
            change(ItemSwitchSettings.DEFAULT);
        } else if (hit(465, 17, 134, 42)) {
            change(new ItemSwitchSettings(!draft.enabled(), draft.mode(), draft.ticks()));
        } else if (draft.enabled()) {
            for (Choice choice : choices) {
                if (choice.over()) {
                    change(new ItemSwitchSettings(true, choice.mode, draft.ticks()));
                    return true;
                }
            }
            if (draft.usesTickDelay() && hit(START - 15, TRACK - 12, STEP * (MAX_TICKS - 1) + 30, 45)) {
                dragging = editing;
                seek();
            }
        }
        return true;
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) {
        if (dragging && click.button() == 0) {
            pointer(click.x(), click.y(), zoom());
            seek();
        }
        return true;
    }

    @Override public boolean mouseReleased(Click click) {
        dragging = false;
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        if (proposal != null) {
            if (input.isEscape()) proposal = null;
            return true;
        }
        if (editing && draft.usesTickDelay()) {
            if (input.key() == GLFW.GLFW_KEY_LEFT) { setTicks(draft.ticks() - 1); return true; }
            if (input.key() == GLFW.GLFW_KEY_RIGHT) { setTicks(draft.ticks() + 1); return true; }
        }
        return super.keyPressed(input);
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
