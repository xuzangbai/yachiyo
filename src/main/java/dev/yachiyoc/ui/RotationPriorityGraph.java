package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.rotation.RotationEditor;
import dev.yachiyoc.rotation.RotationSource;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.ui.render.Render2D;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;

import static dev.yachiyoc.rotation.RotationEditor.State.EDIT;
import static dev.yachiyoc.ui.RotationPriorityScreen.*;

/** The graph owns presentation and selection only. Every index comes from the editor's draft. */
final class RotationPriorityGraph {
    private static final int COUNT = RotationSource.DEFAULTS.size(), STEP = 36;
    static final int HEIGHT = COUNT * STEP + 34;
    private static final int FIRST = HEADER + 17 + STEP / 2;
    private static final int LEFT = WIDTH / 2 - 114, RIGHT = WIDTH - LEFT;
    private static final int NODE_W = 144, NODE_H = 56, MARGIN = 28;
    private static final int UP = RIGHT - 43, DOWN = RIGHT - 19;

    private final RotationEditor editor;
    private final List<Group> groups = new ArrayList<>();
    private final EnumMap<RotationSource, Row> rows = new EnumMap<>(RotationSource.class);
    private final Label[] ranks = new Label[COUNT];
    private final Label regular = new Label("regular");
    private final Label up = new Label(Text.literal("↑")), down = new Label(Text.literal("↓"));
    private final Anim dim = new Anim(0, 155, Easing.OUT_CUBIC);
    private Group pinned;
    private Row selected, grabbed;
    private float grabOffset;
    private boolean dragging;

    private static final class Group {
        final Module module;
        final boolean left;
        final int x, color;
        final String icon;
        final Label name, enabled, disabled;
        final List<Row> entries = new ArrayList<>();
        final Anim position = new Anim(0, 270, Easing.OUT_BACK);
        final Anim hover = new Anim(0, 190, Easing.OUT_BACK);
        int y;
        float emphasis;

        Group(String id, boolean left) {
            module = YachiyoC.modules().byId(id);
            this.left = left;
            x = left ? MARGIN : WIDTH - MARGIN - NODE_W;
            name = new Label(Text.translatable("module.yachiyoc." + id));
            enabled = status("active");
            disabled = status("inactive");
            color = switch (id) {
                case "aura" -> Theme.ROTATION_ROSE;
                case "packet_mine_plus" -> Theme.ROTATION_BLUE;
                case "auto_fence_gate" -> Theme.ROTATION_AMBER;
                case "auto_fill" -> Theme.ROTATION_MINT;
                case "map_art" -> Theme.ROTATION_BLUE;
                case "schematic_printer" -> Theme.ROTATION_ORCHID;
                default -> Theme.ACCENT;
            };
            icon = switch (id) {
                case "auto_elytra" -> "sprint";
                case "auto_fence_gate" -> "tunnels";
                case "schematic_printer" -> "phase_esp";
                default -> id;
            };
        }

        private Label status(String key) {
            Text state = Text.translatable(PREFIX + key);
            return new Label(module == null ? state : Text.translatable(PREFIX + "status", module.category().label(), state));
        }

        int middleRank() { return entries.get(entries.size() / 2).rank; }
        int socketX() { return left ? x + NODE_W : x; }
        float scale() { return 1 + .026F * emphasis; }
    }

    private static final class Row {
        final Group group;
        final Label action;
        final Anim position = new Anim(0, 220, Easing.OUT_BACK);
        final Anim port = new Anim(0, 200, Easing.OUT_CUBIC);
        final Anim lift = new Anim(0, 200, Easing.OUT_BACK);
        int rank, y;

        Row(Group group, RotationSource source) {
            this.group = group;
            action = source.isAction() ? new Label("action." + source.id) : null;
        }

        float scale() { return 1 + .045F * lift.value(); }
        float localX(float x) { return WIDTH / 2F + (x - WIDTH / 2F) / scale(); }
    }

    RotationPriorityGraph(RotationEditor editor) {
        this.editor = editor;
        var byId = new LinkedHashMap<String, Group>();
        for (var source : RotationSource.DEFAULTS) {
            var group = byId.computeIfAbsent(source.moduleId, id -> new Group(id, byId.size() % 2 == 0));
            rows.put(source, new Row(group, source));
        }
        groups.addAll(byId.values());
        for (int i = 0; i < COUNT; i++) ranks[i] = new Label(Text.literal(Integer.toString(i + 1)));
        layout(true);
    }

    int moduleCount() { return groups.size(); }
    private static int slot(int rank) { return FIRST + rank * STEP; }
    private Row at(int rank) { return rows.get(editor.at(rank)); }

    // Keep every module on its original side. Sort each side by its median action to reduce crossings.
    private void layout(boolean initial) {
        for (Group group : groups) group.entries.clear();
        for (int i = 0; i < COUNT; i++) {
            Row row = at(i);
            row.rank = i;
            row.group.entries.add(row);
            if (initial) row.position.snap(slot(i));
            else if (row != grabbed) {
                boolean nearby = Math.abs(row.position.value() - slot(i)) <= STEP * 2;
                row.position.set(slot(i), 220, nearby ? Easing.OUT_BACK : Easing.OUT_QUART);
            }
        }
        groups.sort(Comparator.comparingInt(Group::middleRank));
        int left = 0, right = 0;
        for (Group group : groups) {
            int n = (groups.size() + (group.left ? 1 : 0)) / 2;
            int index = group.left ? left++ : right++;
            int y = FIRST - STEP / 2 + (2 * index + 1) * COUNT * STEP / (2 * n);
            if (initial) group.position.snap(y);
            else group.position.set(y);
            int count = group.entries.size();
            float spread = Math.min(13, (NODE_H - 22F) / Math.max(1, count - 1));
            for (int i = 0; i < count; i++) {
                Row row = group.entries.get(i);
                float offset = (i - (count - 1) / 2F) * spread;
                if (initial) row.port.snap(offset);
                else row.port.set(offset);
            }
        }
    }

    private Row rowAt(float x, float y) {
        for (int i = 0; i < COUNT; i++) {
            Row row = at(i);
            float scale = row.scale();
            if (Math.abs(x - WIDTH / 2F) <= (RIGHT - LEFT) * scale / 2
                    && Math.abs(y - row.position.value()) <= 15 * scale) return row;
        }
        return null;
    }

    private Group groupAt(float x, float y) {
        for (int i = 0; i < groups.size(); i++) {
            Group group = groups.get(i);
            if (Math.abs(x - group.x - NODE_W / 2F) <= NODE_W * group.scale() / 2
                    && Math.abs(y - group.position.value()) <= NODE_H * group.scale() / 2)
                return group;
        }
        return null;
    }

    void draw(DrawContext ctx, float mx, float my) {
        Render2D.roundedBox(ctx, 10, HEADER, WIDTH - 20, HEIGHT, 18, Theme.SEPARATOR,
                Render2D.withAlpha(Theme.CONTENT, .86F));
        Render2D.dotGrid(ctx, 16, HEADER + 5, WIDTH - 32, HEIGHT - 10, 12, Render2D.withAlpha(Theme.ACCENT, .16F));
        Row hot = grabbed != null ? grabbed : rowAt(mx, my);
        Group focus = hot != null ? hot.group : groupAt(mx, my);
        if (focus == null) focus = pinned;
        dim.set(focus == null ? 0 : 1);

        for (int i = 0; i < groups.size(); i++) {
            Group group = groups.get(i);
            group.hover.set(group == focus ? 1 : 0);
            group.emphasis = group.hover.value();
            group.y = Math.round(group.position.value());
        }
        for (int i = 0; i < COUNT; i++) {
            Row row = at(i);
            row.y = Math.round(row.position.value());
            row.lift.set(row == grabbed && dragging ? 1 : row == hot ? .55F : 0);
            if (row.group != focus) wire(ctx, row);
        }
        // Draw the focused path over any crossings and the lifted row over its neighbours.
        if (focus != null) {
            for (int i = 0; i < focus.entries.size(); i++) wire(ctx, focus.entries.get(i));
        }
        for (int i = 0; i < groups.size(); i++) node(ctx, groups.get(i));
        for (int i = 0; i < COUNT; i++) {
            Row row = at(i);
            if (row != hot) card(ctx, row, -1);
        }
        if (hot != null) card(ctx, hot, grabbed == null ? hot.localX(mx) : -1);
    }

    private void wire(DrawContext ctx, Row row) {
        Group group = row.group;
        int nodeY = group.y + Math.round(row.port.value());
        int color = Render2D.withAlpha(group.color, .65F - .43F * dim.value() + .78F * group.emphasis);
        if (group.left) Render2D.link(ctx, group.socketX(), nodeY, LEFT, row.y, color);
        else Render2D.link(ctx, RIGHT, row.y, group.socketX(), nodeY, color);
    }

    private void socket(DrawContext ctx, int x, int y, Group group) {
        Render2D.roundedRect(ctx, x - 5, y - 5, 10, 10, 5, Theme.CARD);
        Render2D.roundedRect(ctx, x - 3, y - 3, 6, 6, 3, group.color);
    }

    private void node(DrawContext ctx, Group group) {
        int x = group.x, y = group.y, color = group.color;
        float t = group.emphasis;
        boolean on = group.module != null && group.module.enabled();
        Render2D.pushScale(ctx, x + NODE_W / 2F, y, group.scale());
        Render2D.elevation(ctx, x, y - NODE_H / 2, NODE_W, NODE_H, 16, Render2D.withAlpha(color, .28F));
        Render2D.roundedBox(ctx, x, y - NODE_H / 2, NODE_W, NODE_H, 16,
                Render2D.mix(Theme.CARD, color, .32F + .68F * t), Render2D.mix(Theme.CARD, color, .06F * t));
        Render2D.roundedRect(ctx, x + 11, y - 16, 32, 32, 11, Render2D.mix(Theme.CARD, color, .16F + .84F * t));
        MoonArt.icon(ctx, group.icon, x + 27, y, 18 + t, Render2D.mix(color, Theme.KNOB, t));
        group.name.draw(ctx, x + 51, y - 8, NODE_W - 61, 12, Theme.TEXT, false);
        (on ? group.enabled : group.disabled).draw(ctx, x + 51, y + 9, NODE_W - 61, 9.5F,
                on ? Render2D.mix(Theme.TEXT, color, .62F) : Theme.TEXT_DIM, false);
        for (int i = 0; i < group.entries.size(); i++) {
            socket(ctx, group.socketX(), y + Math.round(group.entries.get(i).port.value()), group);
        }
        Render2D.popScale(ctx);
    }

    private void card(DrawContext ctx, Row row, float mouseX) {
        Group group = row.group;
        int y = row.y, color = group.color;
        boolean editing = editor.state() == EDIT;
        float lift = row.lift.value();
        float t = Math.max(group.emphasis * .7F, row == selected ? 1 : lift);
        Render2D.pushScale(ctx, WIDTH / 2F, y, row.scale());
        if (lift > .05F) Render2D.elevation(ctx, LEFT, y - 15, RIGHT - LEFT, 30, 10,
                Render2D.withAlpha(color, .5F * lift));
        Render2D.roundedBox(ctx, LEFT, y - 15, RIGHT - LEFT, 30, 10,
                Render2D.mix(Theme.CARD_BORDER, color, t), Render2D.mix(Theme.CARD, color, .11F * t));
        int rankX = LEFT + 22;
        boolean first = row.rank == 0;
        Render2D.roundedRect(ctx, rankX - 12, y - 10, 24, 20, 7,
                first ? color : Render2D.mix(Theme.CARD, color, .15F + .1F * t));
        ranks[row.rank].draw(ctx, rankX, y, 18, 11, first ? Theme.KNOB : Theme.TEXT, true);
        int end = editing ? UP - 20 : RIGHT - 14;
        if (editing) {
            arrow(ctx, UP, y, up, mouseX, row.rank > 0);
            arrow(ctx, DOWN, y, down, mouseX, row.rank < COUNT - 1);
            for (int i = -1; i <= 1; i++) {
                Render2D.fill(ctx, end - 6, y + i * 4 - 1, 2, 2, Theme.TEXT_MUTED);
                Render2D.fill(ctx, end - 2, y + i * 4 - 1, 2, 2, Theme.TEXT_MUTED);
            }
            end -= 13;
        }
        caption(ctx, row, LEFT + 44, end);
        socket(ctx, group.left ? LEFT : RIGHT, y, group);
        Render2D.popScale(ctx);
    }

    private void caption(DrawContext ctx, Row row, int start, int end) {
        Group group = row.group;
        Label action = row.action != null ? row.action : group.entries.size() > 1 ? regular : null;
        if (action != null) {
            int w = Math.clamp(Math.round(action.widthAt(10)) + 12, 40, 68);
            int ink = Render2D.mix(Theme.TEXT, group.color, .58F);
            // Long translated labels need both lines when the editing controls take up space.
            if (group.name.widthAt(9.5F) + w + 6 > end - start) {
                group.name.draw(ctx, start, row.y - 6, end - start, 10, Theme.TEXT, false);
                action.draw(ctx, start, row.y + 6, end - start, 10, ink, false);
                return;
            }
            Render2D.roundedRect(ctx, end - w, row.y - 9, w, 18, 8, Render2D.mix(Theme.CARD, group.color, .16F));
            action.draw(ctx, end - w / 2F, row.y, w - 8, 10, ink, true);
            end -= w + 6;
        }
        group.name.draw(ctx, start, row.y, end - start, 11.5F, Theme.TEXT, false);
    }

    private void arrow(DrawContext ctx, int x, int y, Label label, float mx, boolean enabled) {
        boolean hover = enabled && Math.abs(mx - x) < 12;
        Render2D.roundedRect(ctx, x - 10, y - 10, 20, 20, 7, hover ? Theme.ACCENT : Theme.SURFACE_LOW);
        label.draw(ctx, x, y, 14, 13, hover ? Theme.KNOB : enabled ? Theme.TEXT : Theme.TEXT_MUTED, true);
    }

    void click(float x, float y) {
        Row row = rowAt(x, y);
        if (row == null) {
            Group group = groupAt(x, y);
            pinned = pinned == group ? null : group;
            selected = null;
            return;
        }
        pinned = row.group;
        selected = row;
        if (editor.state() != EDIT) return;
        x = row.localX(x);
        if (Math.abs(x - UP) < 12) nudge(-1);
        else if (Math.abs(x - DOWN) < 12) nudge(1);
        else {
            grabbed = row;
            grabOffset = y - row.position.value();
        }
    }

    boolean nudge(int step) {
        if (selected == null || grabbed != null) return false;
        move(selected, selected.rank + step);
        return true;
    }

    private void move(Row row, int to) {
        if (to < 0 || to >= COUNT || to == row.rank) return;
        editor.move(row.rank, to);
        layout(false);
    }

    void drag(float y) {
        if (grabbed == null) return;
        float cy = Math.clamp(y - grabOffset, FIRST, slot(COUNT - 1));
        if (!dragging && Math.abs(cy - grabbed.position.value()) < 2) return;
        dragging = true;
        grabbed.position.snap(cy);
        move(grabbed, Math.round((cy - FIRST) / STEP));
    }

    void release() {
        if (grabbed != null) grabbed.position.set(slot(grabbed.rank));
        grabbed = null;
        dragging = false;
    }

    void defaults() {
        release();
        pinned = null;
        selected = null;
        editor.defaults();
        layout(false);
    }
}
