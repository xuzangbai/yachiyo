package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.item.HotbarSwitchController;
import dev.yachiyoc.item.HotbarSwitchSettings;
import dev.yachiyoc.item.ItemSwitchController;
import dev.yachiyoc.item.ItemSwitchSettings;
import dev.yachiyoc.item.SwitchBoard;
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

/** The live controller only reads saved settings. Keep the entire edit session local to this screen. */
public final class ItemSwitchScreen extends Screen {
    static final String PREFIX = "ui.yachiyoc.item_switch.";
    static final int WIDTH = 816, HEIGHT = 502;
    private final Screen parent;
    private final SwitchBoard<ItemSwitchSettings.Mode> inventory = ItemSwitchController.settings().board();
    private final SwitchBoard<HotbarSwitchSettings.Mode> hotbar = HotbarSwitchController.settings().board();
    private final ItemSwitchGraph<ItemSwitchSettings.Mode> inventoryGraph = new ItemSwitchGraph<>(inventory, this::change);
    private final ItemSwitchGraph<HotbarSwitchSettings.Mode> hotbarGraph = new ItemSwitchGraph<>(hotbar, this::change);
    private ItemSwitchGraph<?> page = inventoryGraph;
    private Runnable proposal;
    private boolean editing;
    private float scale, mx, my;

    private final Anim appear = new Anim(0, 280, Easing.OUT_BACK);
    private final Anim dialog = new Anim(0, 200, Easing.OUT_BACK);
    private final Anim toggle = new Anim(inventory.enabled() ? 1 : 0);
    private final Anim tab = new Anim(0, 170, Easing.OUT_QUART);
    private final Label heading = new Label(title);
    private final Label inventoryTab = new Label("inventory_tab"), hotbarTab = new Label("hotbar_tab");
    private final Label on = new Label("on"), off = new Label("off");
    private final Label warning = new Label("warning"), hotbarRisk = new Label("hotbar_risk");
    private final Label fall = new Label("fall"), delay = new Label("delay"), reject = new Label("reject");
    private final Label disabled = new Label("disabled_hint"), hotbarOff = new Label("hotbar_off_hint");
    private final Button back = new Button(594, 454, 76, "back", false);
    private final Button edit = new Button(680, 454, 112, "edit", true);
    private final Button reset = new Button(478, 454, 106, "reset", false);
    private final Button cancel = new Button(594, 454, 76, "cancel", false);
    private final Button save = new Button(680, 454, 112, "save", true);
    private final Button fit = new Button(24, 454, 92, "fit", false);
    private final Button decline = new Button(412, 313, 82, "cancel", false);
    private final Button confirm = new Button(504, 313, 112, "confirm", true);

    private boolean enabled() { return page.board.enabled(); }

    public static void open() {
        var client = MinecraftClient.getInstance();
        client.setScreen(new ItemSwitchScreen(client.currentScreen));
    }

    public ItemSwitchScreen(Screen parent) {
        super(Text.translatable(PREFIX + "title"));
        this.parent = parent;
    }

    record Label(Text text, int width) {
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

    @Override protected void init() {
        scale = Math.min(width / (WIDTH + 54F), height / (HEIGHT + 40F));
        appear.set(1);
        page.cancelDrag();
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
        header(ctx);
        if (!enabled()) Render2D.pushOpacity(.52F);
        page.draw(ctx, mx, my);
        if (!enabled()) Render2D.popOpacity();
        fit.draw(ctx);
        var hint = enabled() ? page.hint() : page == hotbarGraph ? hotbarOff : disabled;
        hint.draw(ctx, 130, 470, editing ? 336 : 450, 11, Theme.TEXT_DIM, false);
        if (editing) reset.draw(ctx);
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

    private void header(DrawContext ctx) {
        Render2D.roundedRect(ctx, 24, 14, 36, 36, 12, Theme.PRIMARY_CONTAINER);
        MoonArt.icon(ctx, "tunnels", 42, 32, 22, Theme.ACCENT);
        heading.draw(ctx, 72, 23, 190, 16, Theme.TEXT, false);
        page.summary.draw(ctx, 72, 43, 195, 10.5F, Theme.TEXT_DIM, false);
        boolean second = page == hotbarGraph;
        tab.set(second ? 1 : 0);
        Render2D.roundedBox(ctx, 268, 13, 280, 38, 13, Theme.OUTLINE, Theme.CARD);
        Render2D.roundedRect(ctx, 272 + 136 * tab.value(), 17, 136, 30, 10, Theme.PRIMARY_CONTAINER);
        tab(ctx, inventoryTab, 340, !second);
        tab(ctx, hotbarTab, 476, second);
        toggle.set(enabled() ? 1 : 0);
        float t = toggle.value();
        (enabled() ? on : off).draw(ctx, 694, 32, 82, 12, Theme.TEXT, true);
        Render2D.roundedRect(ctx, 744, 20, 48, 24, 12, Render2D.mix(Theme.OUTLINE_STRONG, Theme.ACCENT, t));
        Render2D.roundedRect(ctx, 747 + 24 * t, 23, 18, 18, 9, Theme.KNOB);
    }

    private void tab(DrawContext ctx, Label text, int x, boolean active) {
        int color = active ? Theme.ACCENT : hit(x - 68, 17, 136, 30) ? Theme.TEXT : Theme.TEXT_DIM;
        text.draw(ctx, x, 32, 118, 12, color, true);
    }

    private void drawWarning(DrawContext ctx, float pop) {
        Render2D.roundedRect(ctx, 0, 0, WIDTH, HEIGHT, 24, Render2D.withAlpha(Theme.OVERLAY_TOP, .68F));
        Render2D.pushScale(ctx, WIDTH / 2F, HEIGHT / 2F, pop);
        Render2D.elevation(ctx, 178, 137, 460, 228, 19, Theme.SHADOW);
        Render2D.roundedBox(ctx, 178, 137, 460, 228, 19, Theme.WINDOW_BORDER, Theme.WINDOW);
        Render2D.roundedRect(ctx, 199, 164, 28, 28, 10, Theme.SECONDARY_CONTAINER);
        MoonArt.icon(ctx, "hole_esp", 213, 178, 18, Theme.DANGER);
        warning.draw(ctx, 239, 178, 369, 15, Theme.TEXT, false);
        fall.draw(ctx, 200, 209, 416, 11.5F, Theme.TEXT, false);
        delay.draw(ctx, 200, 232, 416, 11.5F, Theme.TEXT, false);
        reject.draw(ctx, 200, 255, 416, 11.5F, Theme.TEXT, false);
        hotbarRisk.draw(ctx, 200, 278, 416, 11.5F, Theme.TEXT, false);
        decline.draw(ctx);
        confirm.draw(ctx);
        Render2D.popScale(ctx);
    }

    private void change(Runnable value) {
        if (editing) value.run();
        else {
            page.cancelDrag();
            proposal = value;
            dialog.snap(0);
            dialog.set(1);
        }
    }

    private void saveChanges() {
        var config = YachiyoC.config();
        var data = config.data();
        var items = new ItemSwitchSettings(inventory);
        var slots = new HotbarSwitchSettings(hotbar);
        if (!items.equals(data.itemSwitch)) {
            data.itemSwitch = items;
            ItemSwitchController.configure(data);
        }
        if (!slots.equals(data.hotbarSwitch)) {
            data.hotbarSwitch = slots;
            HotbarSwitchController.configure(data);
        }
        config.save();
        close();
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        pointer(click.x(), click.y(), zoom() * (proposal != null ? popupZoom() : 1));
        if (click.button() != 0) {
            if (proposal == null && click.button() == 2) page.pan(mx, my);
            return true;
        }
        if (proposal != null) {
            if (decline.over()) proposal = null;
            else if (confirm.over()) {
                editing = true;
                proposal.run();
                proposal = null;
            }
        } else if (hit(268, 13, 280, 38)) {
            page.cancelDrag();
            page = mx >= WIDTH / 2F ? hotbarGraph : inventoryGraph;
        } else if ((editing ? cancel : back).over()) {
            close();
        } else if ((editing ? save : edit).over()) {
            if (!editing) change(() -> {});
            else saveChanges();
        } else if (fit.over()) {
            page.fit();
        } else if (editing && reset.over()) {
            page.reset();
        } else if (hit(652, 10, 144, 44)) {
            change(page.board::toggle);
        } else if (enabled()) {
            page.press(mx, my);
        }
        return true;
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) {
        if (proposal == null && (click.button() == 0 || click.button() == 2)) {
            pointer(click.x(), click.y(), zoom());
            page.drag(mx, my);
        }
        return true;
    }

    @Override public boolean mouseReleased(Click click) {
        if (proposal == null && (click.button() == 0 || click.button() == 2)) {
            pointer(click.x(), click.y(), zoom());
            page.release(mx, my);
        }
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (proposal == null) {
            pointer(x, y, zoom());
            page.zoom(mx, my, (float)vertical);
        }
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        if (proposal != null) {
            if (input.isEscape()) proposal = null;
            return true;
        }
        if (input.isEscape() && page.cancelDrag()) return true;
        if (input.key() == GLFW.GLFW_KEY_HOME) { page.fit(); return true; }
        if (editing && enabled()) {
            if (input.key() == GLFW.GLFW_KEY_LEFT) { page.nudge(-1); return true; }
            if (input.key() == GLFW.GLFW_KEY_RIGHT) { page.nudge(1); return true; }
        }
        return super.keyPressed(input);
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
