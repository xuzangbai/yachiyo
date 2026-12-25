package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.item.HotbarSwitchSettings;
import dev.yachiyoc.item.ItemSwitchSettings;
import dev.yachiyoc.item.SwitchBoard;
import dev.yachiyoc.item.SwitchSource;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.ui.render.Render2D;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

import static dev.yachiyoc.item.ItemSwitchSettings.MAX_TICKS;
import static dev.yachiyoc.ui.ItemSwitchScreen.*;

/** Source rows, optional per-source controls and shared mode nodes in a zoomable viewport. */
final class ItemSwitchGraph<M extends Enum<M> & SwitchBoard.Mode> {
    private static final int TOP = 64, BOTTOM = 438, CX = WIDTH / 2, CY = (TOP + BOTTOM) / 2;
    private static final int LEFT = 34, OUT = 222, SPLIT = OUT - 25, STEP = 70;
    private static final int BRANCH = 264, END = 414, MID = (BRANCH + END) / 2;
    private static final int IN = 536, RIGHT = WIDTH - LEFT, SLIDER = IN + 24, GAP = 22;
    private static final int RANGE = GAP * (MAX_TICKS - 1);

    final SwitchBoard<M> board;
    final Label summary;
    private final Consumer<Runnable> change;
    private final List<Row> rows = new ArrayList<>();
    private final List<Node> nodes = new ArrayList<>();
    private final Label[] counts, times = new Label[MAX_TICKS], ticks = new Label[MAX_TICKS];
    private final Label usage = new Label("usage"), dragHint = new Label("drag_hint");
    private final Label splitHint = new Label("split_hint"), mergeHint = new Label("merge_hint");
    private final Label sharedHint = new Label("shared_hint"), branchHint = new Label("branch_hint");
    private final Label individual = new Label("individual"), panHint = new Label("pan_hint");
    private final Label selectHint = new Label("select_hint"), replaceHint = new Label("replace_hint");
    private final Anim dim = new Anim(0);
    private Label hint = usage;
    private Row grabbed, selected, branchFocus;
    private Node sliding, sliderFocus;
    private float mx, my, scale = 1, panX, panY, startX, startY;
    private boolean panning, dragging, hasBranches;
    private int extent;

    private record Style(String key, String icon, int color, String detail) {}

    private static Style style(SwitchBoard.Mode mode) {
        return switch (mode) {
            case ItemSwitchSettings.Mode.PLAYER_FIRST -> new Style("player", "sprint", Theme.ROTATION_BLUE, null);
            case ItemSwitchSettings.Mode.ITEM_FIRST -> new Style("item", "toolbox", Theme.ACCENT, null);
            case ItemSwitchSettings.Mode.LEGACY -> new Style("legacy", "RotateCcw", Theme.ROTATION_MINT, "legacy_detail");
            case HotbarSwitchSettings.Mode.NEXT_TICK -> new Style("next_tick", "Sparkle", Theme.ROTATION_MINT, "next_detail");
            case HotbarSwitchSettings.Mode.TRANSACTION -> new Style("transaction", "Globe", Theme.ROTATION_BLUE, "sync_detail");
            case HotbarSwitchSettings.Mode.DELAYED -> new Style("delayed", "RotateCcw", Theme.ACCENT, null);
            default -> throw new IllegalArgumentException("Unknown mode " + mode);
        };
    }

    private final class Node {
        final M mode;
        final Style style;
        final Label name, description, detail;
        final Anim hover = new Anim(0), thumb;
        final int y;
        int count;

        Node(M mode, int y) {
            this.mode = mode;
            this.y = y;
            style = style(mode);
            name = new Label(style.key);
            description = new Label(style.key + "_hint");
            detail = mode.timed() ? null : new Label(style.detail);
            thumb = new Anim(board.ticks(mode));
        }

        boolean slider() { return mode.timed() && near(SLIDER + RANGE / 2, y + 30, RANGE / 2 + 12, 16); }
    }

    private final class Row {
        final SwitchSource source;
        final String icon;
        final Label name;
        final Anim position = new Anim(0, 240, Easing.OUT_QUART);
        final Anim port = new Anim(0, 220, Easing.OUT_QUART);
        final Anim hover = new Anim(0), reveal = new Anim(0);
        Node node;
        int y, socket;
        boolean custom;

        Row(SwitchSource source) {
            this.source = source;
            icon = switch (source) {
                case FOOD -> "cat_player";
                case ELYTRA -> "sprint";
                default -> source.moduleId;
            };
            name = new Label(Text.translatable("module.yachiyoc." + source.moduleId));
        }

        boolean splitButton() { return !custom && node.mode.timed() && near(SPLIT, y, 13, 15); }
        boolean port() { return custom && (near(END, y, 10, 10) || near(BRANCH, y, 10, 10)); }
        boolean branch() { return custom && !port() && near(MID, y, (END - BRANCH) / 2, 28); }
        boolean remove() { return custom && near(END - 17, y - 13, 12, 12); }
        int step() {
            if (near(BRANCH + 24, y + 10, 14, 13)) return -1;
            if (near(END - 24, y + 10, 14, 13)) return 1;
            return 0;
        }

        void sample() {
            y = Math.round(position.value());
            socket = Math.round(port.value());
        }
    }

    ItemSwitchGraph(SwitchBoard<M> board, Consumer<Runnable> change) {
        this.board = board;
        this.change = change;
        for (var source : board.sources()) {
            if (YachiyoC.modules().byId(source.moduleId) != null) rows.add(new Row(source));
        }
        for (var mode : board.modes()) nodes.add(new Node(mode, CY + (mode.ordinal() - 1) * 117));
        summary = new Label(Text.translatable(PREFIX + "summary", rows.size(), nodes.size()));
        counts = new Label[rows.size() + 1];
        for (int i = 0; i < counts.length; i++) counts[i] = new Label(Text.translatable(PREFIX + "links", i));
        for (int i = 0; i < MAX_TICKS; i++) {
            times[i] = new Label(Text.translatable(PREFIX + (i == 0 ? "time_one" : "time"), i + 1, 50 * (i + 1)));
            ticks[i] = new Label(Text.translatable(PREFIX + (i == 0 ? "tick_one" : "ticks"), i + 1));
        }
        layout(true);
        fit();
    }

    // Order by destination and fan out the input sockets so no two settled wires intersect.
    private void layout(boolean initial) {
        hasBranches = false;
        for (Node node : nodes) node.count = 0;
        for (Row row : rows) {
            row.node = nodes.get(board.mode(row.source).ordinal());
            row.node.count++;
            row.custom = board.separate(row.source);
            hasBranches |= row.custom;
            if (initial) row.reveal.snap(row.custom ? 1 : 0);
            else row.reveal.set(row.custom ? 1 : 0);
        }
        rows.sort(Comparator.comparingInt((Row row) -> row.node.y).thenComparing(row -> row.source));
        int index = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (i == 0 || rows.get(i - 1).node != row.node) index = 0;
            int count = row.node.count;
            int y = CY + STEP * (2 * i + 1 - rows.size()) / 2;
            float socket = row.node.y + (index++ - (count - 1) / 2F) * Math.min(15F, 76F / Math.max(1, count - 1));
            if (initial) {
                row.position.snap(y);
                row.port.snap(socket);
            } else {
                row.position.set(y);
                row.port.set(socket);
            }
            row.sample();
        }
        extent = Math.max(174, (rows.size() - 1) * STEP / 2 + 34);
    }

    void reset() {
        board.reset();
        selected = branchFocus = null;
        sliderFocus = null;
        layout(false);
        fit();
    }

    Label hint() { return hint; }

    private boolean near(float x, float y, float dx, float dy) {
        return Math.abs(mx - x) <= dx && Math.abs(my - y) <= dy;
    }

    private boolean inside(float x, float y) {
        return x >= 14 && x <= WIDTH - 14 && y >= TOP && y <= BOTTOM;
    }

    private void pointer(float x, float y) {
        mx = CX + (x - CX - panX) / scale;
        my = CY + (y - CY - panY) / scale;
    }

    private Node nodeAt() {
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            if (mx >= IN - 13 && mx <= RIGHT + 4 && Math.abs(my - node.y) <= 53) return node;
        }
        return null;
    }

    private Row rowAt() {
        Row best = null;
        float nearest = 7;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if ((mx >= LEFT && mx <= OUT + 11 && Math.abs(my - row.y) <= 27) || row.branch()
                    || near(IN, row.socket, 10, 6) || row.port()) return row;
            if (mx < OUT || mx > IN) continue;
            // Match the smoothstep curve in the link shader, including steep segments.
            int start = hasBranches ? END : OUT;
            float t = Math.max(0, (mx - start) / (IN - start));
            float dy = row.socket - row.y;
            float slope = dy * 6 * t * (1 - t) / (IN - start);
            float distance = Math.abs(my - row.y - dy * t * t * (3 - 2 * t)) / (float)Math.sqrt(1 + slope * slope);
            if (distance < nearest) {
                nearest = distance;
                best = row;
            }
        }
        return best;
    }

    void draw(DrawContext ctx, float x, float y) {
        Render2D.roundedBox(ctx, 12, TOP, WIDTH - 24, BOTTOM - TOP, 18, Theme.SEPARATOR, Theme.CONTENT);
        Render2D.scissor(ctx, 14, TOP + 2, WIDTH - 28, BOTTOM - TOP - 4);
        Render2D.pushScaledOrigin(ctx, CX * (1 - scale) + panX, CY * (1 - scale) + panY, scale);
        Render2D.dotGrid(ctx, CX - 1200, CY - 3 * extent - 600, 2400, 6 * extent + 1200, 14,
                Render2D.withAlpha(Theme.ACCENT, .18F));
        if (inside(x, y) && board.enabled() && !panning) pointer(x, y);
        else mx = my = -10000;
        for (int i = 0; i < rows.size(); i++) rows.get(i).sample();
        Row hot = rowAt();
        Node target = nodeAt();
        Row focus = grabbed != null ? grabbed : hot != null ? hot : target == null ? selected : null;
        Node lit = dragging ? target : focus != null ? focus.node : target;
        hint = usage;
        if (panning) hint = panHint;
        else if (dragging) hint = grabbed.custom ? replaceHint : dragHint;
        else if (hot != null && hot.splitButton()) hint = splitHint;
        else if (hot != null && hot.branch()) hint = hot.remove() ? mergeHint : branchHint;
        else if (selected != null) hint = selected.custom ? replaceHint : selectHint;
        else if (target != null && target.mode.timed()) hint = sharedHint;
        else if (inside(x, y) && hot == null && target == null && scale != 1) hint = panHint;

        dim.set(focus == null && lit == null ? 0 : 1);
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            row.hover.set(row == focus || focus == null && row.node == lit ? 1 : 0);
            if (row != focus) wire(ctx, row);
        }
        if (dragging && grabbed.custom) Render2D.link(ctx, OUT, grabbed.y, BRANCH, grabbed.y, grabbed.node.style.color);
        else if (focus != null && !dragging) wire(ctx, focus);
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            node.hover.set(node == lit ? 1 : 0);
            drawNode(ctx, node, dragging && node == target);
        }
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            int color = row.node.style.color;
            drawSource(ctx, row);
            if (row.custom) drawBranch(ctx, row);
            if (row != grabbed || !dragging) socket(ctx, IN, row.socket, color, row == focus);
        }
        if (dragging) {
            pointer(x, y);
            int color = target == null ? grabbed.node.style.color : target.style.color;
            int endX = target != null ? IN : Math.round(mx);
            int endY = target != null ? target.y : Math.round(my);
            int start = grabbed.custom ? END : OUT;
            if (target != null && hasBranches && !grabbed.custom) {
                Render2D.link(ctx, start, grabbed.y, END, grabbed.y, color);
                start = END;
            }
            if (endX > start) Render2D.link(ctx, start, grabbed.y, endX, endY, color);
            else if (endX < start) Render2D.link(ctx, endX, endY, start, grabbed.y, color);
            else Render2D.roundedRect(ctx, start - 1, Math.min(grabbed.y, endY), 2, Math.abs(grabbed.y - endY), 1, color);
            socket(ctx, endX, endY, color, true);
        }
        Render2D.popScale(ctx);
        Render2D.unscissor(ctx);
    }

    private void wire(DrawContext ctx, Row row) {
        int color = Render2D.withAlpha(row.node.style.color, .78F - .59F * dim.value() + .83F * row.hover.value());
        // Reserve a straight run behind the inline nodes. Other paths cannot cross their controls.
        if (hasBranches) Render2D.link(ctx, OUT, row.y, END, row.y, color);
        Render2D.link(ctx, hasBranches ? END : OUT, row.y, IN, row.socket, color);
    }

    private void socket(DrawContext ctx, int x, int y, int color, boolean active) {
        if (active) Render2D.roundedRect(ctx, x - 10, y - 10, 20, 20, 10, Render2D.withAlpha(color, .18F));
        int r = active ? 7 : 6;
        Render2D.roundedRect(ctx, x - r, y - r, r * 2, r * 2, r, Theme.CARD);
        r -= 2;
        Render2D.roundedRect(ctx, x - r, y - r, r * 2, r * 2, r, color);
    }

    private void drawSource(DrawContext ctx, Row row) {
        int y = row.y, color = row.node.style.color;
        float t = row.hover.value();
        boolean split = row.node.mode.timed() && !row.custom;
        int bg = Render2D.mix(Theme.CARD, color, .07F * t);
        Render2D.roundedBox(ctx, LEFT, y - 27, OUT - LEFT, 54, 13,
                Render2D.mix(Theme.OUTLINE, color, .22F + .78F * t), bg);
        Render2D.roundedRect(ctx, LEFT + 11, y - 16, 32, 32, 10, Render2D.mix(bg, color, .13F + .87F * t));
        MoonArt.icon(ctx, row.icon, LEFT + 27, y, 18, Render2D.mix(color, Theme.KNOB, t));
        int room = (split ? SPLIT - 16 : OUT - 14) - LEFT - 53;
        row.name.draw(ctx, LEFT + 53, y - 9, room, 12.5F, Theme.TEXT, false);
        int ink = Render2D.mix(Theme.TEXT, color, .65F);
        int slot = board.ticks(row.source) - 1;
        if (row.node.mode.timed()) {
            row.node.name.draw(ctx, LEFT + 53, y + 10, room - 36, 10, ink, false);
            ticks[slot].draw(ctx, LEFT + 53 + room - 16, y + 10, 32, 10, ink, true);
        } else row.node.name.draw(ctx, LEFT + 53, y + 10, room, 10, ink, false);
        if (split) stepButton(ctx, SPLIT, y, color, true, row.splitButton());
        socket(ctx, OUT, y, color, row == grabbed || row == selected);
    }

    private void stepButton(DrawContext ctx, int x, int y, int color, boolean plus, boolean over) {
        int ink = over ? Theme.KNOB : color;
        Render2D.roundedRect(ctx, x - 11, y - 11, 22, 22, 7, over ? color : Render2D.mix(Theme.CARD, color, .14F));
        Render2D.roundedRect(ctx, x - 5, y - 1, 10, 2, 1, ink);
        if (plus) Render2D.roundedRect(ctx, x - 1, y - 5, 2, 10, 1, ink);
    }

    private void drawBranch(DrawContext ctx, Row row) {
        int y = row.y, color = row.node.style.color;
        int ink = Render2D.mix(Theme.TEXT, color, .6F);
        Render2D.pushScale(ctx, MID, y, .84F + .16F * row.reveal.value());
        Render2D.roundedBox(ctx, BRANCH, y - 27, END - BRANCH, 54, 12,
                Render2D.mix(Theme.OUTLINE, color, .58F + .42F * row.hover.value()), Theme.CARD);
        Render2D.roundedRect(ctx, BRANCH + 1, y - 26, END - BRANCH - 2, 22, 11, Render2D.mix(Theme.CARD, color, .15F));
        individual.draw(ctx, BRANCH + 13, y - 15, 100, 10, ink, false);
        MoonArt.icon(ctx, "X", END - 17, y - 14, 14, row.remove() ? Theme.DANGER : ink);
        stepButton(ctx, BRANCH + 24, y + 10, color, false, row.step() == -1);
        stepButton(ctx, END - 24, y + 10, color, true, row.step() == 1);
        ticks[board.ticks(row.source) - 1].draw(ctx, MID, y + 10, 70, 12, Theme.TEXT, true);
        socket(ctx, BRANCH, y, color, false);
        socket(ctx, END, y, color, row == grabbed);
        Render2D.popScale(ctx);
    }

    private void drawNode(DrawContext ctx, Node node, boolean target) {
        int y = node.y, color = node.style.color;
        float t = node.hover.value();
        int ink = Render2D.mix(Theme.TEXT, color, .62F);
        int bg = Render2D.mix(Theme.CARD, color, .025F + .055F * t);
        if (target) Render2D.elevation(ctx, IN, y - 52, RIGHT - IN, 104, 15, color);
        Render2D.roundedBox(ctx, IN, y - 52, RIGHT - IN, 104, 15, Render2D.mix(Theme.OUTLINE, color, .4F + .6F * t), bg);
        Render2D.roundedRect(ctx, IN + 1, y - 51, RIGHT - IN - 2, 38, 14, Render2D.mix(bg, color, .13F + .11F * t));
        MoonArt.icon(ctx, node.style.icon, IN + 26, y - 32, 18, color);
        node.name.draw(ctx, IN + 43, y - 32, 122, 13, Theme.TEXT, false);
        Render2D.roundedRect(ctx, RIGHT - 72, y - 43, 60, 22, 8, node.count > 0 ? color : bg);
        counts[node.count].draw(ctx, RIGHT - 42, y - 32, 52, 10, node.count > 0 ? Theme.KNOB : Theme.TEXT_DIM, true);
        if (!node.mode.timed()) {
            node.description.draw(ctx, IN + 19, y + 5, 210, 11.5F, Theme.TEXT, false);
            node.detail.draw(ctx, IN + 19, y + 29, 210, 10.5F, Theme.TEXT_DIM, false);
        } else {
            int ticks = board.ticks(node.mode);
            node.description.draw(ctx, IN + 19, y + 6, 105, 11, Theme.TEXT_DIM, false);
            times[ticks - 1].draw(ctx, RIGHT - 67, y + 6, 108, 11, ink, true);
            node.thumb.set(ticks);
            int cx = SLIDER + Math.round((node.thumb.value() - 1) * GAP);
            int cy = y + 30;
            Render2D.roundedRect(ctx, SLIDER, cy - 2, RANGE, 4, 2, Theme.OUTLINE);
            Render2D.roundedRect(ctx, SLIDER, cy - 2, cx - SLIDER, 4, 2, color);
            for (int i = 0; i < MAX_TICKS; i++) {
                int dx = SLIDER + i * GAP;
                Render2D.roundedRect(ctx, dx - 3, cy - 3, 6, 6, 3,
                        i < ticks || near(dx, cy, 10, 12) ? color : Theme.OUTLINE_STRONG);
            }
            Render2D.roundedRect(ctx, cx - 10, cy - 10, 20, 20, 10, Render2D.withAlpha(color, .2F));
            Render2D.roundedRect(ctx, cx - 7, cy - 7, 14, 14, 7, color);
            Render2D.roundedRect(ctx, cx - 3, cy - 3, 6, 6, 3, Theme.KNOB);
        }
        if (node.count == 0) socket(ctx, IN, y, color, target);
    }

    void press(float x, float y) {
        if (!inside(x, y)) return;
        pointer(x, y);
        Row row = rowAt();
        Node node = nodeAt();
        if (selected != null && node != null && !node.slider()) {
            connect(selected, node);
        } else if (row != null) {
            if (row.splitButton()) {
                change.accept(() -> {
                    board.split(row.source);
                    selected = null;
                    branchFocus = row;
                    layout(false);
                });
            } else if (row.remove()) {
                connect(row, row.node);
            } else if (row.branch()) {
                selected = null;
                branchFocus = row;
                if (row.step() != 0) nudge(row.step());
            } else {
                startX = x;
                startY = y;
                grabbed = row;
            }
        } else if (node != null && node.slider()) {
            selected = branchFocus = null;
            sliderFocus = sliding = node;
            seek(node);
        } else if (node != null) {
            branchFocus = null;
            sliderFocus = node.mode.timed() ? node : null;
        } else {
            selected = null;
            pan(x, y);
        }
    }

    private void connect(Row row, Node node) {
        selected = null;
        if (row.node == node && !row.custom) return;
        change.accept(() -> {
            board.connect(row.source, node.mode);
            branchFocus = null;
            sliderFocus = node.mode.timed() ? node : null;
            layout(false);
        });
    }

    private void seek(Node node) {
        int ticks = 1 + Math.round((mx - SLIDER) / GAP);
        if (ticks != board.ticks(node.mode)) change.accept(() -> board.setTicks(node.mode, ticks));
    }

    void nudge(int delta) {
        if (branchFocus != null && branchFocus.custom) {
            SwitchSource source = branchFocus.source;
            change.accept(() -> board.setTicks(source, board.ticks(source) + delta));
        } else if (sliderFocus != null) {
            M mode = sliderFocus.mode;
            change.accept(() -> board.setTicks(mode, board.ticks(mode) + delta));
        }
    }

    void drag(float x, float y) {
        if (panning) {
            panX = x - startX;
            panY = y - startY;
            clampPan();
        } else if (sliding != null) {
            pointer(x, y);
            seek(sliding);
        } else if (grabbed != null && (Math.abs(x - startX) > 3 || Math.abs(y - startY) > 3)) {
            dragging = true;
        }
    }

    void release(float x, float y) {
        if (grabbed != null) {
            pointer(x, y);
            Node target = nodeAt();
            if (!dragging && Math.abs(x - startX) <= 3 && Math.abs(y - startY) <= 3) {
                selected = selected == grabbed ? null : grabbed;
            } else if (inside(x, y) && target != null) {
                connect(grabbed, target);
            }
        }
        cancelDrag();
    }

    boolean cancelDrag() {
        boolean active = grabbed != null || sliding != null || panning;
        grabbed = null;
        sliding = null;
        panning = dragging = false;
        return active;
    }

    void pan(float x, float y) {
        if (!inside(x, y) || grabbed != null || sliding != null) return;
        panning = true;
        startX = x - panX;
        startY = y - panY;
    }

    void zoom(float x, float y, float amount) {
        if (!inside(x, y) || grabbed != null || panning || sliding != null) return;
        float next = Math.clamp(scale * (float)Math.pow(1.13, amount), Math.min(.7F, 174F / extent), 2.2F);
        panX = x - CX - (x - CX - panX) * next / scale;
        panY = y - CY - (y - CY - panY) * next / scale;
        scale = next;
        clampPan();
    }

    private void clampPan() {
        float dx = Math.max(0, (scale - 1) * (CX - LEFT)) + 96;
        float dy = Math.max(0, extent * scale - 174) + 72;
        panX = Math.clamp(panX, -dx, dx);
        panY = Math.clamp(panY, -dy, dy);
    }

    void fit() {
        cancelDrag();
        scale = Math.min(1, 174F / extent);
        panX = panY = 0;
    }
}
