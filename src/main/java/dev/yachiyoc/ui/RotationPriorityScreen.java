package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.rotation.RotationEditor;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationSource;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;

import java.util.EnumMap;
import java.util.List;

import static dev.yachiyoc.rotation.RotationEditor.State.*;

public final class RotationPriorityScreen extends Screen {
    private static final int WIDTH = 384, ROW = 34, FIRST = 88;
    private static final int COUNT = RotationSource.DEFAULTS.size();
    private static final int VISIBLE = Math.min(8, COUNT);
    private static final int FOOTER = FIRST + ROW * VISIBLE + 10, HEIGHT = FOOTER + 39;
    private static final int DIALOG_TOP = (HEIGHT - 144) / 2;
    private static final String PREFIX = "ui.yachiyoc.rotation_priority.";
    private final Screen parent;
    private final RotationEditor editor = new RotationEditor(RotationManager.order());
    private final EnumMap<RotationSource, Text> names = new EnumMap<>(RotationSource.class);
    private final EnumMap<RotationSource, Text> actions = new EnumMap<>(RotationSource.class);
    private final Text[] ranks = new Text[COUNT];
    private final Text globalTab = tr("global"), moduleTab = tr("by_module"), groupHint = tr("group_hint");
    private final Text totals = Text.translatable(PREFIX + "totals",
            RotationSource.DEFAULTS.stream().filter(s -> !s.isAction()).count(), COUNT);
    private List<RotationSource> grouped;
    private int first, focus = -1;
    private final Text editingLabel = tr("editing"), edit = tr("edit"), hint = tr("hint"), reorder = tr("reorder"),
            active = tr("active"), inactive = tr("inactive"), up = tr("up"), down = tr("down"),
            back = tr("back"), save = tr("save"), reset = tr("defaults"), confirm = tr("confirm"),
            warning = tr("warning"), risk = tr("risk"), question = tr("question"),
            cancel = Text.translatable("module.yachiyoc.cancel");
    private int left, top, drag = -1;
    private float scale, labelScale;
    private double mx, my;

    public RotationPriorityScreen(Screen parent) {
        super(tr("title"));
        this.parent = parent;
        for (var source : RotationSource.DEFAULTS) {
            names.put(source, Text.translatable("module.yachiyoc." + source.moduleId));
            if (source.isAction()) actions.put(source, tr("action." + source.id));
            else if (RotationSource.DEFAULTS.stream().anyMatch(s -> s.isAction() && s.belongsTo(source)))
                actions.put(source, tr("regular"));
        }
        for (int i = 0; i < COUNT; i++) ranks[i] = Text.literal(Integer.toString(i + 1));
    }

    private static Text tr(String key) { return Text.translatable(PREFIX + key); }

    private void showOrder(int rank) {
        grouped = null;
        focus = rank;
        first = Math.clamp(rank - VISIBLE / 2, 0, COUNT - VISIBLE);
        drag = -1;
    }

    private void move(int from, int to) {
        if (to < 0 || to >= COUNT || from == to) return;
        editor.move(from, to);
        focus = to;
        first = Math.clamp(first, to - VISIBLE + 1, to);
    }

    @Override protected void init() {
        scale = Math.min(1F, Math.min(width / (WIDTH + 20F), height / (HEIGHT + 20F)));
        // Keep Chinese glyphs readable when the panel is scaled down on a small window.
        labelScale = Math.clamp(2F / (scale * client.getWindow().getScaleFactor()), 1F, 1.55F);
        left = (width - WIDTH) / 2;
        top = (height - HEIGHT) / 2;
        drag = -1;
    }

    private void pointer(double x, double y) {
        mx = (x - width / 2F) / scale + width / 2F - left;
        my = (y - height / 2F) / scale + height / 2F - top;
    }

    private boolean inside(int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private void label(DrawContext ctx, Text text, int x, int y, int room, int color, boolean center) {
        int width = Text2D.width(text);
        float size = Math.min(labelScale, room / (float)Math.max(1, width));
        float offset = center ? width * size / 2 : 0;
        Text2D.drawSmoothScaled(ctx, text, left + x - offset, top + y - Text2D.height() * size / 2 + 1, size, color);
    }

    private void button(DrawContext ctx, Text text, int x, int y, int w, boolean primary, boolean enabled) {
        boolean hot = enabled && inside(x, y, w, 24);
        int fill = primary ? (hot ? Render2D.mix(Theme.ACCENT, Theme.TEXT, .16F) : Theme.ACCENT)
                : hot ? Theme.PRIMARY_CONTAINER : Theme.SURFACE_HIGH;
        Render2D.roundedBox(ctx, left+x, top+y, w, 24, 8, hot || primary ? Theme.ACCENT : Theme.OUTLINE, fill);
        label(ctx, text, x+w/2, y+12, w-8, !enabled ? Theme.TEXT_MUTED : primary ? Theme.KNOB : Theme.TEXT, true);
    }

    private void panel(DrawContext ctx, int x, int y, int w, int h) {
        Render2D.elevation(ctx, left+x, top+y, w, h, 16, Theme.SHADOW);
        Render2D.floatingSurface(ctx, left+x, top+y, w, h, 16, Theme.WINDOW_BORDER, Theme.WINDOW,
                (float)(left+mx), (float)(top+my));
    }

    @Override public void renderBackground(DrawContext ctx, int x, int y, float delta) {
        Render2D.background(ctx, width, height, 1);
    }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        pointer(mouseX, mouseY);
        boolean editing = editor.state() == EDIT;
        Render2D.pushScale(ctx, width/2F, height/2F, scale);
        panel(ctx, 0, 0, WIDTH, HEIGHT);
        float titleSize = 1.25F * labelScale;
        Text2D.drawSmoothScaled(ctx, title, left+18, top+22-Text2D.height()*titleSize/2, titleSize, Theme.TEXT);
        button(ctx, globalTab, 15, 39, 88, grouped == null, true);
        button(ctx, moduleTab, 108, 39, 88, grouped != null, true);
        label(ctx, totals, 292, 51, 142, Theme.TEXT_DIM, true);
        label(ctx, grouped != null ? groupHint : editing ? reorder : hint, 18, 75, WIDTH-36, Theme.TEXT_DIM, false);
        if (!editing) button(ctx, edit, WIDTH-111, 9, 95, true, true);
        else label(ctx, editingLabel, WIDTH-68, 21, 98, Theme.ACCENT, true);

        for (int row = 0; row < VISIBLE; row++) {
            int i = first + row, y = FIRST + row*ROW;
            var source = grouped == null ? editor.at(i) : grouped.get(i);
            int rank = editor.rankOf(source);
            boolean hot = (editing || grouped != null) && inside(14, y, WIDTH-28, ROW-3);
            boolean marked = grouped == null && focus == i;
            Render2D.roundedBox(ctx, left+14, top+y, WIDTH-28, ROW-3, 10,
                    drag == i || hot || marked ? Theme.ACCENT : Theme.CARD_BORDER,
                    drag == i || hot ? Theme.CARD_HOVER : marked ? Theme.PRIMARY_CONTAINER : Theme.CARD);
            Render2D.roundedRect(ctx, left+21, top+y+5, 21, 21, 7,
                    rank == 0 ? Theme.ACCENT : Theme.SIDEBAR);
            label(ctx, ranks[rank], 31, y+15, 16, rank == 0 ? Theme.KNOB : Theme.TEXT_DIM, true);
            var action = actions.get(source);
            boolean child = grouped != null && row > 0 && grouped.get(i-1).moduleId.equals(source.moduleId);
            if (child) {
                Render2D.roundedRect(ctx, left+57, top+y+6, 2, 10, 1, Theme.OUTLINE_STRONG);
                Render2D.horizontalLine(ctx, left+57, top+y+15, 104, Theme.OUTLINE_STRONG);
            } else label(ctx, names.get(source), 52, y+15, action == null ? 182 : 113, Theme.TEXT, false);
            if (action != null) {
                Render2D.roundedRect(ctx, left+172, top+y+6, 64, 19, 7,
                        source.isAction() ? Theme.PRIMARY_CONTAINER : Theme.SURFACE_LOW);
                label(ctx, action, 204, y+15, 56, source.isAction() ? Theme.ACCENT : Theme.TEXT_DIM, true);
            }
            if (editing && grouped == null) {
                for (int line = -1; line <= 1; line++)
                    Render2D.horizontalLine(ctx, left+245, top+y+15+line*3, 10, Theme.TEXT_MUTED);
                button(ctx, up, 265, y+3, 46, false, i > 0);
                button(ctx, down, 317, y+3, 46, false, i < COUNT-1);
            } else {
                var module = YachiyoC.modules().byId(source.moduleId);
                boolean on = module != null && module.enabled();
                int color = on ? Theme.ACCENT : Theme.TEXT_MUTED;
                Render2D.roundedRect(ctx, left+288, top+y+13, 5, 5, 2.5F, color);
                label(ctx, on ? active : inactive, 301, y+15, 62, on ? Theme.ACCENT : Theme.TEXT_DIM, false);
            }
        }
        if (COUNT > VISIBLE) {
            int track = VISIBLE * ROW - 3;
            Render2D.roundedRect(ctx, left+375, top+FIRST, 3, track, 1.5F, Theme.OUTLINE);
            Render2D.roundedRect(ctx, left+375, top+FIRST+first*track/COUNT, 3,
                    VISIBLE*track/COUNT, 1.5F, Theme.ACCENT);
        }
        Render2D.horizontalLine(ctx, left+16, top+FOOTER-6, WIDTH-32, Theme.SEPARATOR);
        if (editing) {
            button(ctx, reset, 16, FOOTER, 100, false, true);
            button(ctx, cancel, 198, FOOTER, 71, false, true);
            button(ctx, save, 277, FOOTER, 91, true, true);
        } else button(ctx, back, 277, FOOTER, 91, false, true);
        if (editor.state() == WARNING) {
            Render2D.roundedRect(ctx, left, top, WIDTH, HEIGHT, 16, Render2D.withAlpha(Theme.OVERLAY_TOP, .64F));
            Render2D.roundedRect(ctx, left+18, top+DIALOG_TOP, WIDTH-36, 144, 16, Theme.WINDOW | 0xFF000000);
            panel(ctx, 18, DIALOG_TOP, WIDTH-36, 144);
            Render2D.roundedRect(ctx, left+35, top+DIALOG_TOP+16, 4, 14, 2, Theme.DANGER);
            label(ctx, warning, 46, DIALOG_TOP+23, 294, Theme.TEXT, false);
            label(ctx, risk, 35, DIALOG_TOP+52, 314, Theme.TEXT, false);
            label(ctx, question, 35, DIALOG_TOP+72, 314, Theme.TEXT_DIM, false);
            button(ctx, cancel, 154, DIALOG_TOP+102, 76, false, true);
            button(ctx, confirm, 238, DIALOG_TOP+102, 110, true, true);
        }
        Render2D.popScale(ctx);
        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() != 0) return true;
        pointer(click.x(), click.y());
        if (editor.state() == WARNING) {
            if (inside(154, DIALOG_TOP+102, 76, 24)) editor.confirm(false);
            else if (inside(238, DIALOG_TOP+102, 110, 24)) {
                editor.confirm(true);
                if (grouped != null) showOrder(-1);
            }
            return true;
        }
        if (inside(15, 39, 88, 24)) { showOrder(-1); return true; }
        if (inside(108, 39, 88, 24)) {
            grouped = editor.byModule();
            first = 0;
            drag = -1;
            return true;
        }
        if (grouped != null && inside(14, FIRST, WIDTH-28, VISIBLE*ROW)) {
            showOrder(editor.rankOf(grouped.get(first + (int)((my-FIRST)/ROW))));
            return true;
        }
        if (editor.state() == VIEW) {
            if (inside(273, 9, 95, 24)) editor.requestEdit();
            else if (inside(277, FOOTER, 91, 24)) close();
            return true;
        }
        if (inside(16, FOOTER, 100, 24)) { editor.defaults(); showOrder(-1); }
        else if (inside(198, FOOTER, 71, 24)) close();
        else if (inside(277, FOOTER, 91, 24)) {
            editor.savedOrder().ifPresent(ids -> {
                RotationManager.configure(ids);
                YachiyoC.config().data().rotationPriority = ids;
                YachiyoC.config().save();
                close();
            });
        } else if (grouped == null) {
            for (int row = 0; row < VISIBLE; row++) {
                int i = first + row, y = FIRST + row*ROW;
                if (inside(265, y+3, 46, 24)) move(i, i-1);
                else if (inside(317, y+3, 46, 24)) move(i, i+1);
                else if (inside(14, y, 248, ROW-3)) drag = i;
            }
        }
        return true;
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) {
        if (editor.state() == EDIT && drag >= 0 && click.button() == 0) {
            pointer(click.x(), click.y());
            int index = Math.clamp(first + (int)Math.floor((my-FIRST)/ROW), 0, COUNT-1);
            move(drag, index);
            drag = index;
        }
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (editor.state() != WARNING && drag < 0)
            first = Math.clamp(first - (int)Math.signum(vertical), 0, COUNT - VISIBLE);
        return true;
    }

    @Override public boolean mouseReleased(Click click) {
        drag = -1;
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        if (editor.state() == WARNING) {
            if (input.isEscape()) editor.confirm(false);
            return true;
        }
        return super.keyPressed(input);
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
