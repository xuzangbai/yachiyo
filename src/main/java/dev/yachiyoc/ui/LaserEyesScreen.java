package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.impl.render.LaserEyes;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.platform.RegistryCatalog;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.render.EntityPreview;
import dev.yachiyoc.render.LaserBeam;
import dev.yachiyoc.render.LaserPreset;
import dev.yachiyoc.ui.LaserDraft.Axis;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import dev.yachiyoc.ui.widget.ColorPickerPopup;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.entity.EntityType;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.joml.Vector2f;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Browse a type without enabling it. The checkbox and the preview toggle edit the same draft. */
public final class LaserEyesScreen extends Screen {
    private static final int ROW = 20;
    private static final Pattern NUMBER = Pattern.compile("-?\\d*\\.?\\d{0,3}");
    private static final Axis[] AXES = Axis.values();
    private static final LaserPreset[] PRESETS = LaserPreset.values();
    private static final int STAGE_FOOTER = 48;
    private record Target(String id, EntityType<?> type, Text name, String search) {}
    private record Button(int x, int y, int w, Text label, Runnable action, BooleanSupplier enabled, boolean primary) {}

    private final Screen parent;
    private final LaserEyes module;
    private final LaserDraft draft;
    private final Text[] presetLabels = new Text[PRESETS.length];
    private LaserPreset preset;
    private boolean compactPresets;
    private final EntityPreview preview = new EntityPreview();
    private EntityPreview.View view;
    private final Map<String, Target> catalog = new LinkedHashMap<>();
    private final List<Target> filtered = new ArrayList<>();
    private final List<Button> buttons = new ArrayList<>();
    private final TextFieldWidget[] fields = new TextFieldWidget[AXES.length];
    private final Text[] labels = {tr("width"), tr("x"), tr("y"), tr("z")};
    private final Text[] shortLabels = {tr("short_width"), Text.literal("X"), Text.literal("Y"), Text.literal("Z")};
    private final Text[] hints = {tr("width_hint"), tr("x_hint"), tr("y_hint"), tr("z_hint")};
    private TextFieldWidget search;
    private Target selected;
    private Text hint, beamTitle, count, hex;
    private String query = "";
    private int left, right, top, body, bottom, listWidth, rows, scroll, mx, my;
    private int stage, stageWidth, controls, controlWidth, track, trackWidth;
    private float yaw = 32, pitch = 9, zoom = 1;
    private Axis dragging;
    private boolean rotating, moving, updating;
    private LaserBeam start;
    private double startX, startY;
    private int lastColor;

    public static void open(LaserEyes module) {
        var mc = MinecraftClient.getInstance();
        mc.setScreen(new LaserEyesScreen(mc.currentScreen, module));
    }

    private LaserEyesScreen(Screen parent, LaserEyes module) {
        super(tr("title"));
        this.parent = parent;
        this.module = module;
        draft = new LaserDraft(module);
        preset = module.preset();
        for (var option : PRESETS) presetLabels[option.ordinal()] = Text.translatable(presetKey(option));
        register(LaserEyes.SELF, EntityType.PLAYER, tr("self"));
        register(LaserEyes.PLAYERS, EntityType.PLAYER, tr("players"));
        for (var entry : RegistryCatalog.entries(RegistryKind.ENTITY)) {
            if (entry.id().equals(LaserEyes.PLAYERS)) continue;
            Registries.ENTITY_TYPE.getOptionalValue(Identifier.of(entry.id()))
                    .ifPresent(type -> register(entry.id(), type, type.getName()));
        }
        select(LaserEyes.SELF);
        updateCount();
    }

    private void register(String id, EntityType<?> type, Text name) {
        catalog.put(id, new Target(id, type, name, id + " " + name.getString().toLowerCase(Locale.ROOT)));
    }

    private static Text tr(String key, Object... args) {
        return Text.translatable("ui.yachiyoc.laser_eyes." + key, args);
    }

    private static String presetKey(LaserPreset option) {
        return "setting.yachiyoc.laser_eyes.preset.value." + option.name().toLowerCase(Locale.ROOT);
    }

    private void cyclePreset(int delta) {
        preset = PRESETS[Math.floorMod(preset.ordinal() + delta, PRESETS.length)];
    }

    @Override protected void init() {
        ColorPickerPopup.dismiss();
        dragging = null;
        rotating = moving = false;
        int w = Math.min(width - 24, 660), h = Math.min(height - 12, 380);
        left = (width - w) / 2;
        right = left + w;
        top = (height - h) / 2;
        body = top + 32;
        bottom = top + h - 22;
        listWidth = Math.max(78, w * 23 / 100);
        controlWidth = Math.max(112, w * 30 / 100);
        stage = left + listWidth + 6;
        controls = right - controlWidth;
        stageWidth = controls - stage - 6;
        int segment = (stageWidth - 8) / PRESETS.length;
        compactPresets = Arrays.stream(presetLabels).anyMatch(label -> Text2D.width(label) + 8 > segment);
        track = controls + (controlWidth >= 154 ? 49 : 20);
        trackWidth = right - 53 - track;
        rows = Math.max(1, (bottom - body - 46) / ROW);
        search = field(left + 5, body + 11, listWidth - 10, tr("search"));
        search.setMaxLength(96);
        search.setText(query);
        search.setChangedListener(value -> { query = value; scroll = 0; filter(); });
        filter();
        for (var axis : AXES) {
            int i = axis.ordinal();
            var f = fields[i] = field(right - 48, center(i + 3), 43, labels[i]);
            f.setCentered(true);
            f.setMaxLength(7);
            f.setTextPredicate(s -> NUMBER.matcher(s).matches());
            f.setChangedListener(s -> {
                if (!updating && !s.isBlank() && !s.equals("-") && !s.equals(".") && !s.equals("-."))
                    draft.set(axis, Double.parseDouble(s));
            });
        }
        sync();
        buttons.clear();
        button(right - 111, top + 6, 52, Text.translatable("gui.cancel"), this::close);
        buttons.add(new Button(right - 54, top + 6, 54, tr("save"), this::save, () -> true, true));
        int half = (listWidth - 3) / 2;
        button(left, body + 23, half, tr("all"), () -> bulk(true));
        button(left + listWidth - half, body + 23, half, tr("clear"), () -> bulk(false));
        button(controls + 4, center(0) - 9, 19, Text.literal("<"), () -> pick(draft.index() - 1));
        button(right - 23, center(0) - 9, 19, Text.literal(">"), () -> pick(draft.index() + 1));
        int part = (controlWidth - 12) / 2;
        buttons.add(new Button(controls + 4, center(1) - 9, part, tr("add"), () -> { draft.add(); sync(); },
                () -> draft.beams().size() < LaserBeam.MAX_BEAMS, true));
        buttons.add(new Button(right - 4 - part, center(1) - 9, part, tr("remove"), () -> { draft.remove(); sync(); },
                () -> draft.beams().size() > 1, false));
        button(controls + 4, center(7) - 9, part, tr("match"), draft::matchStyle);
        button(right - 4 - part, center(7) - 9, part, tr("reset"), () -> { draft.reset(); sync(); });
        int third = (stageWidth - 12) / 3;
        button(stage + 4, bottom - 22, third, tr("front"), () -> { yaw = pitch = 0; });
        button(stage + (stageWidth - third) / 2, bottom - 22, third, tr("side"), () -> { yaw = 90; pitch = 0; });
        button(stage + stageWidth - third - 4, bottom - 22, third, tr("view_reset"),
                () -> { yaw = 32; pitch = 9; zoom = 1; });
        if (compactPresets) {
            button(stage + 4, presetTop(), 19, Text.literal("<"), () -> cyclePreset(-1));
            button(stage + stageWidth - 23, presetTop(), 19, Text.literal(">"), () -> cyclePreset(1));
        }
    }

    private int center(int row) { return body + (bottom - body) * (row * 2 + 1) / 16; }

    private void button(int x, int y, int w, Text label, Runnable action) {
        buttons.add(new Button(x, y, w, label, action, () -> true, false));
    }

    private TextFieldWidget field(int x, int cy, int w, Text label) {
        var f = addDrawableChild(new TextFieldWidget(textRenderer, x + 3, cy - 4, w - 6, 10, label));
        f.setDrawsBackground(false);
        f.setEditableColor(Theme.TEXT);
        f.setTextShadow(false);
        return f;
    }

    private void filter() {
        filtered.clear();
        String needle = query.strip().toLowerCase(Locale.ROOT);
        for (var entry : catalog.values()) if (entry.search.contains(needle)) filtered.add(entry);
        scroll = Math.clamp(scroll, 0, Math.max(0, filtered.size() - rows));
    }

    private void select(String id) {
        selected = catalog.get(id);
        draft.select(id, selected.type.getWidth());
        view = null;
        zoom = 1;
        sync();
    }

    private void pick(int index) { draft.pick(index); sync(); }

    private void sync() {
        beamTitle = tr("beam", draft.index() + 1, draft.beams().size());
        updating = true;
        for (var axis : AXES) {
            var f = fields[axis.ordinal()];
            if (f != null) f.setText(Double.toString(axis.value(draft.beam())));
        }
        updating = false;
    }

    private void updateCount() {
        count = Text.translatable("selector.yachiyoc.selected", draft.targets.size());
    }

    private void toggle(String id) {
        if (!draft.targets.remove(id)) draft.targets.add(id);
        updateCount();
    }

    private void bulk(boolean add) {
        for (var t : filtered) {
            if (add) draft.targets.add(t.id);
            else draft.targets.remove(t.id);
        }
        updateCount();
    }

    private void save() {
        module.apply(draft.targets, draft.overrides, preset);
        YachiyoC.saveAll();
        close();
    }

    @Override public void renderBackground(DrawContext ctx, int x, int y, float delta) {
        Render2D.background(ctx, width, height, 1);
    }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        mx = mouseX;
        my = mouseY;
        hint = tr("hint");
        int w = right - left;
        Render2D.elevation(ctx, left - 7, top, w + 14, bottom - top + 22, 15, Theme.SHADOW);
        Render2D.floatingSurface(ctx, left - 7, top, w + 14, bottom - top + 22, 15,
                Theme.WINDOW_BORDER, Theme.WINDOW, mx, my);
        MoonArt.icon(ctx, "laser_eyes", left + 10, top + 15, 16, Theme.ACCENT);
        Text2D.draw(ctx, Text2D.trim(title, w - 210), left + 23, top + 11, Theme.TEXT, false);
        Text2D.drawRight(ctx, count, right - 121, top + 11, Theme.TEXT_DIM, false);
        drawCatalog(ctx);
        drawStage(ctx);
        drawControls(ctx);
        drawPresets(ctx);
        for (var b : buttons) {
            boolean active = b.enabled.getAsBoolean();
            boolean hot = active && over(b.x, b.y, b.w, 18);
            int fill = !active ? Theme.TRACK_OFF : b.primary
                    ? (hot ? Render2D.mix(Theme.ACCENT, Theme.TEXT, .18f) : Theme.ACCENT)
                    : (hot ? Theme.CARD_HOVER : Theme.PRIMARY_CONTAINER);
            Render2D.roundedRect(ctx, b.x, b.y, b.w, 18, 6, fill);
            Text2D.drawCentered(ctx, Text2D.trim(b.label, b.w - 4), b.x + b.w / 2f, b.y + 5,
                    !active ? Theme.TEXT_MUTED : b.primary ? Theme.KNOB : Theme.TEXT, false);
        }
        Text2D.draw(ctx, Text2D.trim(hint, w - 6), left + 3, bottom + 7, Theme.TEXT_DIM, false);
        super.render(ctx, mouseX, mouseY, delta);
        ColorPickerPopup.render(ctx, mouseX, mouseY);
    }

    private void drawCatalog(DrawContext ctx) {
        frame(ctx, search);
        if (query.isEmpty() && !search.isFocused())
            Text2D.draw(ctx, Text2D.trim(tr("search"), listWidth - 15), left + 7, body + 7, Theme.TEXT_MUTED, false);
        if (over(left, body + 23, listWidth, 18)) hint = tr("bulk_hint");
        int y0 = body + 45;
        Render2D.roundedRect(ctx, left, y0, listWidth, bottom - y0, 9, Theme.CARD);
        if (filtered.isEmpty())
            Text2D.drawCentered(ctx, tr("empty"), left + listWidth / 2f, y0 + 8, Theme.TEXT_MUTED, false);
        for (int i = 0; i < rows && i + scroll < filtered.size(); i++) {
            Target t = filtered.get(i + scroll);
            int y = y0 + i * ROW;
            boolean hot = over(left, y, listWidth, ROW);
            if (selected == t || hot)
                Render2D.roundedRect(ctx, left + 2, y + 1, listWidth - 4, ROW - 1, 6,
                        selected == t ? Theme.CARD_ACTIVE : Theme.CARD_HOVER);
            if (hot) hint = tr("target_hint", t.name, t.id);
            Text2D.draw(ctx, Text2D.trim(t.name, listWidth - 30), left + 6, y + 6,
                    selected == t ? Theme.ACCENT : Theme.TEXT, false);
            check(ctx, left + listWidth - 15, y + 10, draft.targets.contains(t.id));
        }
        if (filtered.size() > rows) {
            int thumb = Math.max(9, rows * ROW * rows / filtered.size());
            Render2D.roundedRect(ctx, left + listWidth - 3, y0 + (rows * ROW - thumb) * scroll /
                    (filtered.size() - rows), 2, thumb, 1, Theme.OUTLINE_STRONG);
        }
    }

    private void check(DrawContext ctx, int x, int y, boolean on) {
        Render2D.roundedBox(ctx, x - 6, y - 6, 12, 12, 4, on ? Theme.ACCENT : Theme.OUTLINE_STRONG,
                on ? Theme.ACCENT : Theme.FIELD);
        if (on) MoonArt.icon(ctx, "Check", x, y, 10, Theme.KNOB);
    }

    private void frame(DrawContext ctx, TextFieldWidget f) {
        Render2D.roundedBox(ctx, f.getX() - 3, f.getY() - 5, f.getWidth() + 6, 18, 6,
                f.isFocused() ? Theme.ACCENT : Theme.SEARCH_BORDER, f.isFocused() ? Theme.SEARCH_FILL_FOCUS : Theme.FIELD);
    }

    private int presetTop() { return bottom - STAGE_FOOTER + 4; }

    private boolean overPresets() { return over(stage + 4, presetTop(), stageWidth - 8, 18); }

    private int presetEdge(int i) {
        return stage + 4 + (stageWidth - 8) * i / PRESETS.length;
    }

    private int presetIndexAtMouse() {
        for (int i = 0; i < PRESETS.length; i++) if (mx < presetEdge(i + 1)) return i;
        return PRESETS.length - 1;
    }

    private void drawPresets(DrawContext ctx) {
        int y = presetTop();
        if (compactPresets) {
            Render2D.roundedRect(ctx, stage + 25, y, stageWidth - 50, 18, 6, Theme.ACCENT);
            Text2D.drawCentered(ctx, Text2D.trim(presetLabels[preset.ordinal()], stageWidth - 54),
                    stage + stageWidth / 2f, y + 5, Theme.KNOB, false);
            if (overPresets()) hint = Text.translatable(presetKey(preset) + ".description");
            return;
        }
        int hovered = overPresets() ? presetIndexAtMouse() : -1;
        Render2D.roundedRect(ctx, stage + 4, y, stageWidth - 8, 18, 6, Theme.TRACK_OFF);
        for (int i = 0; i < PRESETS.length; i++) {
            int x = presetEdge(i), w = presetEdge(i + 1) - x;
            if (i == hovered) hint = Text.translatable(presetKey(PRESETS[i]) + ".description");
            if (i == preset.ordinal() || i == hovered) {
                Render2D.roundedRect(ctx, x, y, w, 18, 6, i == preset.ordinal() ? Theme.ACCENT : Theme.ACCENT_SOFT);
            }
            Text2D.drawCentered(ctx, presetLabels[i], x + w / 2f, y + 5, Theme.KNOB, false);
        }
    }

    private void drawStage(DrawContext ctx) {
        Render2D.roundedRect(ctx, stage, body, stageWidth, bottom - body, 11, Theme.HOME_BACKGROUND);
        boolean enabled = draft.targets.contains(selected.id);
        check(ctx, stage + 14, body + 13, enabled);
        Text2D.draw(ctx, Text2D.trim(selected.name, stageWidth - 31), stage + 25, body + 9, Theme.KNOB, false);
        int x = stage + 2, y = body + 24, w = stageWidth - 4, h = bottom - y - STAGE_FOOTER;
        Render2D.dotGrid(ctx, x, y, w, h, 14, Render2D.withAlpha(Theme.OUTLINE, .18f));
        view = preview.draw(ctx, selected.type, x, y, w, h, yaw, pitch, zoom);
        if (!view.visible()) hint = tr("bounds");
        Render2D.scissor(ctx, x, y, w, h);
        try {
            var frame = preset.frame(module.glow(), module.speed());
            int seed = 0;
            for (var b : draft.beams()) {
                Vector2f a = view.project(b.x(), b.y(), b.z());
                Vector2f end = view.project(b.x(), b.y(), b.z() + module.length());
                float size = Math.max(1, (float) b.width() * view.scale());
                Render2D.laser(ctx, a.x, a.y, end.x, end.y, size, (float) module.length(),
                        b.color(), frame, seed++);
            }
            var point = origin(draft.beam());
            // Leave the colour and exact emission point visible between the tick marks.
            for (int sign = -1; sign <= 1; sign += 2) {
                Render2D.line(ctx, point.x + sign * 4, point.y, point.x + sign * 7, point.y, 1, Theme.KNOB);
                Render2D.line(ctx, point.x, point.y + sign * 4, point.x, point.y + sign * 7, 1, Theme.KNOB);
            }
        } finally {
            Render2D.unscissor(ctx);
        }
    }

    private Vector2f origin(LaserBeam b) { return view.project(b.x(), b.y(), b.z()); }

    private double max(Axis axis) {
        return axis == Axis.WIDTH ? LaserBeam.MAX_WIDTH : Math.clamp(selected.type.getWidth(), .5, LaserBeam.LIMIT);
    }

    private double min(Axis axis) { return axis == Axis.WIDTH ? LaserBeam.MIN_WIDTH : -max(axis); }

    private void drawControls(DrawContext ctx) {
        Render2D.roundedBox(ctx, controls, body, controlWidth, bottom - body, 10, Theme.CARD_BORDER, Theme.CARD);
        Text2D.drawCentered(ctx, Text2D.trim(beamTitle, controlWidth - 49), controls + controlWidth / 2f,
                center(0) - 4, Theme.TEXT, false);
        int color = draft.beam().color();
        if (hex == null || color != lastColor) {
            lastColor = color;
            hex = Text.literal(String.format(Locale.ROOT, "#%08X", color));
        }
        boolean hot = over(controls + 5, center(2) - 10, controlWidth - 10, 20);
        if (hot) hint = tr("color_hint");
        Render2D.roundedBox(ctx, controls + 5, center(2) - 9, controlWidth - 10, 18, 6,
                hot ? Theme.ACCENT : Theme.OUTLINE, Theme.FIELD);
        int swatch = controlWidth - 80;
        Render2D.checkerboard(ctx, controls + 9, center(2) - 5, swatch, 10, 5);
        Render2D.fill(ctx, controls + 9, center(2) - 5, swatch, 10, color);
        Text2D.drawCentered(ctx, hex, right - 38, center(2) - 4, Theme.TEXT, false);
        for (var axis : AXES) {
            int i = axis.ordinal(), cy = center(i + 3);
            if (dragging == axis || fields[i].isFocused() || over(controls, cy - 10, controlWidth, 20)) hint = hints[i];
            Text label = controlWidth >= 154 ? labels[i] : shortLabels[i];
            Text2D.draw(ctx, label, controls + 7, cy - 4, Theme.TEXT_DIM, false);
            double t = (axis.value(draft.beam()) - min(axis)) / (max(axis) - min(axis));
            float len = trackWidth * (float) Math.clamp(t, 0, 1);
            Render2D.roundedRect(ctx, track, cy - 2, trackWidth, 4, 2, Theme.TRACK_OFF);
            Render2D.roundedRect(ctx, track, cy - 2, len, 4, 2, Theme.TRACK_ON);
            Render2D.roundedBox(ctx, track + len - 4, cy - 4, 8, 8, 4, Theme.ACCENT, Theme.KNOB);
            frame(ctx, fields[i]);
        }
        if (over(controls, center(7) - 10, controlWidth, 20))
            hint = tr(mx < controls + controlWidth / 2 ? "match_hint" : "reset_hint");
    }

    private boolean over(int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (ColorPickerPopup.isOpen()) return ColorPickerPopup.mouseClicked(click);
        if (click.button() != 0) return super.mouseClicked(click, doubled);
        mx = (int) click.x();
        my = (int) click.y();
        if (focusField(search, click, doubled)) return true;
        for (var f : fields) if (focusField(f, click, doubled)) return true;
        setFocused(null);
        sync();
        for (var b : buttons) {
            if (over(b.x, b.y, b.w, 18)) {
                if (b.enabled.getAsBoolean()) b.action.run();
                return true;
            }
        }
        if (over(left, body + 45, listWidth, rows * ROW)) {
            int row = scroll + (my - body - 45) / ROW;
            if (row < filtered.size()) {
                String id = filtered.get(row).id;
                if (mx >= left + listWidth - 25) toggle(id);
                if (!selected.id.equals(id)) select(id);
            }
            return true;
        }
        if (over(stage, body, stageWidth, 24)) { toggle(selected.id); return true; }
        if (overPresets()) {
            if (!compactPresets) preset = PRESETS[presetIndexAtMouse()];
            return true;
        }
        if (over(stage, body + 24, stageWidth, bottom - body - 24 - STAGE_FOOTER) && view != null) {
            int nearest = -1;
            float distance = 8;
            for (int i = 0; i < draft.beams().size(); i++) {
                float d = origin(draft.beams().get(i)).distance(mx, my);
                // In side view both eyes overlap. Respect the active beam in that case.
                if (d < distance || i == draft.index() && d <= distance + .01f) { distance = d; nearest = i; }
            }
            if (nearest >= 0) {
                pick(nearest);
                moving = true;
                start = draft.beam();
                startX = click.x();
                startY = click.y();
            } else rotating = true;
            return true;
        }
        if (over(controls + 5, center(2) - 10, controlWidth - 10, 20)) {
            ColorPickerPopup.toggle(new ColorSetting(module.id(), "color", draft.beam().color(), draft::color),
                    controls, center(2) - 42, width, height);
            return true;
        }
        for (var axis : AXES) {
            if (over(track - 4, center(axis.ordinal() + 3) - 9, trackWidth + 8, 18)) {
                dragging = axis;
                slide(click.x());
                return true;
            }
        }
        return false;
    }

    private boolean focusField(TextFieldWidget f, Click click, boolean doubled) {
        if (!over(f.getX() - 3, f.getY() - 5, f.getWidth() + 6, 18)) return false;
        boolean selectAll = f != search && !f.isFocused();
        if (getFocused() != f) sync();
        setFocused(f);
        f.mouseClicked(click, doubled);
        if (selectAll) { f.setCursorToStart(false); f.setCursorToEnd(true); }
        return true;
    }

    private void slide(double x) {
        double t = Math.clamp((x - track) / trackWidth, 0, 1);
        draft.set(dragging, min(dragging) + t * (max(dragging) - min(dragging)));
        sync();
    }

    private void move(double dx, double dy) {
        // Solve the two best visible axes. A side view naturally edits depth instead of spacing.
        var zero = view.project(0, 0, 0);
        var x = view.project(1, 0, 0).sub(zero);
        var y = view.project(0, 1, 0).sub(zero);
        var z = view.project(0, 0, 1).sub(zero);
        double xy = x.x * y.y - x.y * y.x, zy = z.x * y.y - z.y * y.x;
        boolean side = Math.abs(zy) > Math.abs(xy);
        var h = side ? z : x;
        double det = side ? zy : xy;
        if (Math.abs(det) < 1e-6) return;
        double du = (dx * y.y - dy * y.x) / det, dv = (dy * h.x - dx * h.y) / det;
        draft.move(start.x() + (side ? 0 : du), start.y() + dv, start.z() + (side ? du : 0));
        sync();
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) {
        if (ColorPickerPopup.isOpen()) return ColorPickerPopup.mouseDragged(click);
        if (dragging != null) slide(click.x());
        else if (moving && view != null) move(click.x() - startX, click.y() - startY);
        else if (rotating) {
            yaw = (float) ((yaw + dx) % 360);
            pitch = (float) Math.clamp(pitch + dy, -65, 65);
        } else return super.mouseDragged(click, dx, dy);
        return true;
    }

    @Override public boolean mouseReleased(Click click) {
        if (ColorPickerPopup.isOpen()) return ColorPickerPopup.mouseReleased(click);
        if (rotating || moving || dragging != null) {
            rotating = moving = false;
            dragging = null;
            return true;
        }
        return super.mouseReleased(click);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (ColorPickerPopup.isOpen()) return true;
        mx = (int) x;
        my = (int) y;
        if (over(left, body, listWidth, bottom - body))
            scroll = Math.clamp(scroll - (int) Math.signum(vertical) * 3, 0, Math.max(0, filtered.size() - rows));
        else if (overPresets()) cyclePreset(-(int) Math.signum(vertical));
        else if (over(stage, body, stageWidth, bottom - body - STAGE_FOOTER))
            zoom = (float) Math.clamp(zoom * Math.pow(1.16, vertical), .35, 8);
        else {
            for (var axis : AXES) {
                if (over(controls, center(axis.ordinal() + 3) - 10, controlWidth, 20)) {
                    draft.set(axis, axis.value(draft.beam()) + Math.signum(vertical) * .005);
                    sync();
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    @Override public boolean charTyped(CharInput input) {
        return ColorPickerPopup.isOpen() ? ColorPickerPopup.charTyped(input) : super.charTyped(input);
    }

    @Override public boolean keyPressed(KeyInput input) {
        if (ColorPickerPopup.isOpen()) return ColorPickerPopup.keyPressed(input);
        if ((input.isEscape() || input.isEnter()) && getFocused() != null) {
            setFocused(null);
            sync();
            return true;
        }
        return super.keyPressed(input);
    }

    @Override public void removed() { ColorPickerPopup.dismiss(); }
    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
