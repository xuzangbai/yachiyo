package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.rotation.RotationEditor;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationSource;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import static dev.yachiyoc.rotation.RotationEditor.State.*;

public final class RotationPriorityScreen extends Screen {
    static final int WIDTH = 704, HEADER = 60;
    private static final int HEIGHT = HEADER + RotationPriorityGraph.HEIGHT + 10;
    private static final int DIALOG_W = 424, DIALOG_H = 152;
    private static final int DX = (WIDTH - DIALOG_W) / 2, DY = (HEIGHT - DIALOG_H) / 2;
    static final String PREFIX = "ui.yachiyoc.rotation_priority.";

    private final Screen parent;
    private final RotationEditor editor = new RotationEditor(RotationManager.order());
    private final RotationPriorityGraph graph = new RotationPriorityGraph(editor);
    private final Anim open = new Anim(0, 300, Easing.OUT_BACK);
    private final Anim dialog = new Anim(0, 250, Easing.OUT_BACK);
    private final Label heading = new Label(title);
    private final Label totals = new Label(Text.translatable(PREFIX + "totals",
            graph.moduleCount(), RotationSource.DEFAULTS.size()));
    private final Label hint = new Label("hint"), reorder = new Label("reorder");
    private final Label warning = new Label("warning"), risk = new Label("risk"), question = new Label("question");
    private final Label cancel = new Label(Text.translatable("module.yachiyoc.cancel"));
    private final Button back = new Button(486, 15, 72, new Label("back"), null, false);
    private final Button edit = new Button(568, 15, 116, new Label("edit"), "tunnels", true);
    private final Button reset = new Button(367, 15, 109, new Label("defaults"), "RotateCcw", false);
    private final Button discard = new Button(486, 15, 72, cancel, null, false);
    private final Button save = new Button(568, 15, 116, new Label("save"), "Check", true);
    private final Button decline = new Button(DX + 196, DY + 104, 76, cancel, null, false);
    private final Button confirm = new Button(DX + 282, DY + 104, 122, new Label("confirm"), null, true);
    private float scale, mx, my;

    public RotationPriorityScreen(Screen parent) {
        super(Text.translatable(PREFIX + "title"));
        this.parent = parent;
    }

    /** Cache font measurements for the lifetime of this screen. */
    record Label(Text text, int width) {
        Label(String key) { this(Text.translatable(PREFIX + key)); }
        Label(Text text) { this(text, Math.max(1, Text2D.width(text))); }

        float widthAt(float size) { return width * size / Text2D.height(); }

        void draw(DrawContext ctx, float x, float y, float room, float size, int color, boolean centered) {
            float fontScale = Math.min(size / Text2D.height(), room / width);
            float start = centered ? x - width * fontScale / 2 : x;
            Text2D.drawSmoothScaled(ctx, text, start, y - (Text2D.height() - 1) * fontScale / 2, fontScale, color);
        }
    }

    private static final class Button {
        final int x, y, width;
        final Label label;
        final String icon;
        final boolean primary;
        final Anim hover = new Anim(0, 175, Easing.OUT_BACK);

        Button(int x, int y, int width, Label label, String icon, boolean primary) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.label = label;
            this.icon = icon;
            this.primary = primary;
        }

        boolean hit(float mx, float my) {
            float scale = 1 + .035F * hover.value();
            return Math.abs(mx - (x + width / 2F)) <= width * scale / 2 && Math.abs(my - (y + 15)) <= 15 * scale;
        }

        void draw(DrawContext ctx, float mx, float my) {
            hover.set(hit(mx, my) ? 1 : 0);
            float t = hover.value();
            int bg = primary ? Render2D.mix(Theme.ACCENT, Theme.TEXT, t * .14F)
                    : Render2D.mix(Theme.CARD, Theme.PRIMARY_CONTAINER, t);
            int fg = primary ? Theme.KNOB : Theme.TEXT;
            int line = primary ? bg : Render2D.mix(Theme.OUTLINE, Theme.ACCENT, t);
            int cx = x + width / 2, cy = y + 15;
            Render2D.pushScale(ctx, cx, cy, 1 + .035F * t);
            Render2D.roundedBox(ctx, x, y, width, 30, 11, line, bg);
            int gap = icon == null ? 0 : 19;
            float room = width - gap - 16;
            if (icon != null) {
                float start = cx - (gap + Math.min(room, label.widthAt(11.5F))) / 2;
                MoonArt.icon(ctx, icon, start + 6.5F, cy, 13, fg);
            }
            label.draw(ctx, cx + gap / 2F, cy, room, 11.5F, fg, true);
            Render2D.popScale(ctx);
        }
    }

    @Override protected void init() {
        scale = Math.min(width / (WIDTH + 64F), height / (HEIGHT + 48F));
        open.set(1);
        graph.release();
    }

    private float panelScale() { return scale * (.94F + .06F * open.value()); }
    private float dialogScale() { return .9F + .1F * dialog.value(); }

    private void pointer(double x, double y, float zoom) {
        mx = WIDTH / 2F + (float)(x - width / 2F) / zoom;
        my = HEIGHT / 2F + (float)(y - height / 2F) / zoom;
    }

    @Override public void renderBackground(DrawContext ctx, int x, int y, float delta) {
        Render2D.background(ctx, width, height, open.value());
    }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        float zoom = panelScale();
        boolean modal = editor.state() == WARNING;
        pointer(mouseX, mouseY, zoom);
        Render2D.pushScaledOrigin(ctx, (width - WIDTH * zoom) / 2, (height - HEIGHT * zoom) / 2, zoom);
        Render2D.elevation(ctx, 0, 0, WIDTH, HEIGHT, 24, Theme.SHADOW);
        Render2D.floatingSurface(ctx, 0, 0, WIDTH, HEIGHT, 24, Theme.WINDOW_BORDER, Theme.WINDOW, mx, my);
        if (modal) mx = my = -1;
        header(ctx);
        graph.draw(ctx, mx, my);
        if (modal) {
            float pop = dialogScale();
            pointer(mouseX, mouseY, zoom * pop);
            drawWarning(ctx, pop);
        }
        Render2D.popScale(ctx);
        super.render(ctx, mouseX, mouseY, delta);
    }

    private void header(DrawContext ctx) {
        boolean editing = editor.state() == EDIT;
        Render2D.roundedRect(ctx, 20, 13, 34, 34, 12, Theme.PRIMARY_CONTAINER);
        MoonArt.icon(ctx, "trails", 37, 30, 21, Theme.ACCENT);
        float titleWidth = Math.min(164, heading.widthAt(16));
        heading.draw(ctx, 66, 21, titleWidth, 16, Theme.TEXT, false);
        totals.draw(ctx, 80 + titleWidth, 22, 270 - titleWidth, 10, Theme.TEXT_DIM, false);
        (editing ? reorder : hint).draw(ctx, 66, 40, editing ? 286 : 404, 10.5F, Theme.TEXT_DIM, false);
        if (editing) reset.draw(ctx, mx, my);
        (editing ? discard : back).draw(ctx, mx, my);
        (editing ? save : edit).draw(ctx, mx, my);
    }

    private void drawWarning(DrawContext ctx, float pop) {
        Render2D.roundedRect(ctx, 0, 0, WIDTH, HEIGHT, 24, Render2D.withAlpha(Theme.OVERLAY_TOP, .68F));
        Render2D.pushScale(ctx, WIDTH / 2F, HEIGHT / 2F, pop);
        Render2D.elevation(ctx, DX, DY, DIALOG_W, DIALOG_H, 18, Theme.SHADOW);
        Render2D.roundedBox(ctx, DX, DY, DIALOG_W, DIALOG_H, 18, Theme.WINDOW_BORDER, Theme.WINDOW | 0xFF000000);
        Render2D.roundedRect(ctx, DX + 20, DY + 16, 26, 26, 9, Theme.SECONDARY_CONTAINER);
        MoonArt.icon(ctx, "hole_esp", DX + 33, DY + 29, 16, Theme.DANGER);
        warning.draw(ctx, DX + 56, DY + 29, DIALOG_W - 76, 14, Theme.TEXT, false);
        risk.draw(ctx, DX + 20, DY + 59, DIALOG_W - 40, 11.5F, Theme.TEXT, false);
        question.draw(ctx, DX + 20, DY + 80, DIALOG_W - 40, 11, Theme.TEXT_DIM, false);
        decline.draw(ctx, mx, my);
        confirm.draw(ctx, mx, my);
        Render2D.popScale(ctx);
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() != 0) return true;
        boolean modal = editor.state() == WARNING;
        pointer(click.x(), click.y(), panelScale() * (modal ? dialogScale() : 1));
        if (modal) {
            if (decline.hit(mx, my)) editor.confirm(false);
            else if (confirm.hit(mx, my)) editor.confirm(true);
        } else if (editor.state() == VIEW && edit.hit(mx, my)) {
            editor.requestEdit();
            dialog.snap(0);
            dialog.set(1);
        } else if ((editor.state() == EDIT ? discard : back).hit(mx, my)) {
            close();
        } else if (editor.state() == EDIT && reset.hit(mx, my)) {
            graph.defaults();
        } else if (editor.state() == EDIT && save.hit(mx, my)) {
            editor.savedOrder().ifPresent(ids -> {
                RotationManager.configure(ids);
                YachiyoC.config().data().rotationPriority = ids;
                YachiyoC.config().save();
                close();
            });
        } else {
            graph.click(mx, my);
        }
        return true;
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) {
        if (editor.state() == EDIT && click.button() == 0) {
            pointer(click.x(), click.y(), panelScale());
            graph.drag(my);
        }
        return true;
    }

    @Override public boolean mouseReleased(Click click) {
        if (click.button() == 0) graph.release();
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        if (editor.state() == WARNING) {
            if (input.isEscape()) editor.confirm(false);
            return true;
        }
        if (editor.state() == EDIT) {
            if (input.key() == GLFW.GLFW_KEY_UP) return graph.nudge(-1);
            if (input.key() == GLFW.GLFW_KEY_DOWN) return graph.nudge(1);
        }
        return super.keyPressed(input);
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
