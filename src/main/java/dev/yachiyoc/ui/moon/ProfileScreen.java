package dev.yachiyoc.ui.moon;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.config.ModuleProfiles;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.impl.client.Config;
import dev.yachiyoc.ui.Theme;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.render.Render2D;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.*;

import static dev.yachiyoc.config.ModuleProfiles.message;
import static dev.yachiyoc.ui.moon.MoonArt.icon;
import static dev.yachiyoc.ui.moon.MoonArt.round;
import static dev.yachiyoc.ui.moon.ProfileWidgets.*;

/** File and module selection only. Editing the selection never changes the actual modules. */
public final class ProfileScreen extends Screen {
    private static final int W = 900, H = 548;
    private static final int COLS = 3, PITCH = 197, ROW = 53, FILE_ROW = 45;
    private static final int TILE_W = 187, TILE_H = 45;
    private final Screen parent;
    private final ModuleProfiles profiles = YachiyoC.profiles();
    private final Config audio = (Config) YachiyoC.modules().byId("config");
    private final List<Tile> tiles = YachiyoC.modules().all().stream().map(Tile::new).toList();
    private final Set<String> selected = new LinkedHashSet<>();
    private final List<Tile> visible = new ArrayList<>();
    private final Map<String, Label> labels = new HashMap<>();
    private final Scroll grid = new Scroll(280, 596), library = new Scroll(24, 218);
    private final Field name = new Field(24, 125, 218, "name_hint", "Star");
    private final Field search = new Field(280, 97, 315, "search", "Search");
    private final Anim appear = new Anim(0, 390, Easing.OUT_BACK);
    private final Anim tab, progress = new Anim(0, 260, Easing.OUT_QUART);
    private final Anim keySwitch = new Anim(1, 280, Easing.OUT_BACK);
    private final Anim submitHover = new Anim(0, 240, Easing.OUT_BACK);
    private final Anim notice = new Anim(0, 280, Easing.OUT_BACK);
    private List<Label> files = List.of();
    private List<Tile> available = List.of();
    private String chosen = "";
    private boolean loading, importKeys = true, confirm, error, initialized;
    private Label count, fileCount, status, target;
    private float scale, mx, my;

    public ProfileScreen(Screen parent, boolean loading) {
        super(message("title"));
        this.parent = parent;
        this.loading = loading;
        tab = new Anim(loading ? 1 : 0, 320, Easing.OUT_BACK);
    }

    @Override protected void init() {
        scale = Math.min(width / (W + 92F), height / (H + 72F));
        if (initialized) return;
        initialized = true;
        name.widget.setChangedListener(v -> {
            chosen = v;
            resetStatus();
        });
        search.widget.setChangedListener(v -> filter());
        refresh();
        if (!loading) name.widget.setFocused(true);
        appear.set(1);
        audio.playMoonSound("expand");
    }

    private Label label(String key) {
        return labels.computeIfAbsent(key, k -> new Label(message(k)));
    }

    private void resetStatus() {
        confirm = false;
        status = null;
        String file = chosen.strip();
        if (file.toLowerCase(Locale.ROOT).endsWith(".json")) file = file.substring(0, file.length() - 5);
        target = file.isBlank() ? null : new Label(message("target", file));
    }

    private void show(Text text, boolean failed) {
        status = new Label(text);
        error = failed;
        notice.snap(0);
        notice.set(1);
    }

    private void refresh() {
        resetStatus();
        try {
            listFiles(profiles.files());
            if (loading) chooseFile(chosen);
            else populate(tiles);
        } catch (IOException | RuntimeException e) {
            listFiles(List.of());
            populate(loading ? List.of() : tiles);
            show(ModuleProfiles.error(e), true);
        }
    }

    private void listFiles(List<String> names) {
        files = names.stream().map(Label::new).toList();
        fileCount = new Label(message("files", files.size()));
        if (loading && !names.contains(chosen)) chosen = names.isEmpty() ? "" : names.getFirst();
        library.layout(loading ? 135 : 212, FILE_ROW, loading ? 6 : 4, files.size());
        library.reveal(names.indexOf(chosen));
    }

    private void chooseFile(String file) {
        if (!loading) {
            name.widget.setText(file);
            return;
        }
        chosen = file;
        resetStatus();
        try {
            if (file.isEmpty()) populate(List.of());
            else {
                var ids = profiles.contents(file);
                populate(tiles.stream().filter(t -> ids.contains(t.id)).toList());
            }
        } catch (IOException | RuntimeException e) {
            populate(List.of());
            show(ModuleProfiles.error(e), true);
        }
    }

    private void mode(boolean load) {
        if (loading == load) return;
        loading = load;
        tab.set(loading ? 1 : 0);
        search.widget.setText("");
        if (!loading) chosen = name.value();
        refresh();
        audio.playMoonSound("category");
    }

    private void populate(List<Tile> modules) {
        available = modules;
        selected.clear();
        for (var tile : modules) {
            selected.add(tile.id);
            tile.check.snap(1);
        }
        updateCount();
        filter();
    }

    private void filter() {
        String query = search.value().strip().toLowerCase(Locale.ROOT);
        visible.clear();
        for (Tile tile : available) if (tile.keywords.contains(query)) visible.add(tile);
        grid.layout(149, ROW, 6, Math.ceilDiv(visible.size(), COLS));
    }

    private void updateCount() {
        count = new Label(message("selected", selected.size(), available.size()));
        progress.set(available.isEmpty() ? 0 : selected.size() / (float) available.size());
    }

    private void select(Tile tile, boolean value) {
        if (value) selected.add(tile.id);
        else selected.remove(tile.id);
        tile.check.set(value ? 1 : 0);
    }

    private void bulk(int action) {
        for (Tile tile : available) select(tile, action == 0 || action == 2 && !selected.contains(tile.id));
        updateCount();
        resetStatus();
        audio.playMoonSound("tick");
    }

    private void submit() {
        if (selected.isEmpty()) return;
        try {
            String file = ModuleProfiles.name(chosen);
            if (!loading && !confirm && profiles.exists(file)) {
                confirm = true;
                show(message("replace", file), false);
                return;
            }
            confirm = false;
            int total;
            if (loading) total = profiles.load(file, selected, importKeys);
            else {
                total = profiles.save(file, selected);
                name.widget.setText(file);
                listFiles(profiles.files());
            }
            show(message(loading ? importKeys ? "loaded" : "kept_keys" : "saved", file, total), false);
            audio.playMoonSound("save");
        } catch (IOException | RuntimeException e) {
            show(ModuleProfiles.error(e), true);
        }
    }

    private float zoom() { return scale * (.86F + .14F * appear.value()); }

    private void pointer(double x, double y, float zoom) {
        mx = W / 2F + (float)(x - width / 2F) / zoom;
        my = H / 2F + (float)(y - height / 2F) / zoom;
    }

    private boolean hit(float x, float y, float w, float h) { return inside(mx, my, x, y, w, h); }

    @Override public void renderBackground(DrawContext ctx, int x, int y, float delta) {
        Render2D.background(ctx, width, height, Math.min(1, appear.value()));
    }

    @Override public void render(DrawContext ctx, int x, int y, float delta) {
        float zoom = zoom();
        pointer(x, y, zoom);
        Render2D.pushScaledOrigin(ctx, (width - W * zoom) / 2, (height - H * zoom) / 2, zoom);
        Render2D.pushOpacity(Math.min(1, appear.value()));
        try {
            Render2D.elevation(ctx, 0, 0, W, H, 26, Theme.SHADOW);
            Render2D.floatingSurface(ctx, 0, 0, W, H, 26, Theme.WINDOW_BORDER, Theme.WINDOW, mx, my);
            Render2D.roundedBox(ctx, 12, 78, W - 24, 403, 18, Theme.SEPARATOR, Theme.CONTENT);
            Render2D.verticalLine(ctx, 260, 98, 363, Theme.OUTLINE);
            header(ctx);
            sidebar(ctx);
            modules(ctx);
            footer(ctx);
        } finally {
            Render2D.popOpacity();
            Render2D.popScale(ctx);
        }
    }

    private void header(DrawContext ctx) {
        Render2D.roundedRect(ctx, 26, 18, 42, 42, Theme.SMALL_RADIUS, Theme.PRIMARY_CONTAINER);
        icon(ctx, "phase_esp", 47, 39, 24, Theme.ACCENT);
        label("title").draw(ctx, 81, 28, 221, 18, Theme.TEXT, false);
        label(loading ? "load_hint" : "save_hint").draw(ctx, 81, 53, 238, 11, Theme.TEXT_DIM, false);
        Render2D.roundedBox(ctx, 336, 18, 228, 42, 14, Theme.OUTLINE, Theme.CARD);
        float left = 340 + 110 * tab.value();
        Render2D.roundedRect(ctx, left, 22, 110, 34, 11, Theme.PRIMARY_CONTAINER);
        int tabInk = Render2D.mix(Theme.ACCENT, Theme.TEXT, .2F);
        label("save_tab").draw(ctx, 395, 39, 87, 14, loading ? Theme.TEXT_DIM : tabInk, true);
        label("load_tab").draw(ctx, 505, 39, 87, 14, loading ? tabInk : Theme.TEXT_DIM, true);
        boolean hot = hit(838, 20, 38, 38);
        if (hot) round(ctx, 857, 39, 36, 36, Theme.SECONDARY_CONTAINER);
        icon(ctx, "X", 857, 39, 18, hot ? Theme.DANGER : Theme.TEXT_DIM);
    }

    private void sidebar(DrawContext ctx) {
        if (!loading) {
            label("file_name").draw(ctx, 25, 106, 205, 13, Theme.TEXT, false);
            name.draw(ctx, mx, my);
        }
        int y = library.y - 25;
        fileCount.draw(ctx, 25, y, 140, 13, Theme.TEXT, false);
        int refresh = hit(170, y - 16, 72, 32) ? Theme.ACCENT : Theme.TEXT_DIM;
        icon(ctx, "RotateCcw", 180, y, 13, refresh);
        label("refresh").draw(ctx, 213, y, 48, 11, refresh, true);
        if (files.isEmpty()) {
            float center = library.y + library.height / 2F;
            round(ctx, 132, center - 24, 46, 46, Theme.PRIMARY_CONTAINER);
            icon(ctx, "MoonStar", 132, center - 24, 25, Theme.ACCENT);
            label("no_files").draw(ctx, 132, center + 14, 197, 13, Theme.TEXT, true);
            label("no_files_hint").draw(ctx, 132, center + 39, 197, 11, Theme.TEXT_DIM, true);
        }
        Render2D.scissor(ctx, library.x, library.y, library.width, library.height);
        float offset = library.offset();
        int first = (int)(offset / FILE_ROW);
        for (int i = first; i < files.size() && i * FILE_ROW < offset + library.height; i++) {
            float top = library.y + i * FILE_ROW - offset + 4;
            Label file = files.get(i);
            boolean active = file.text.getString().equalsIgnoreCase(chosen);
            boolean hot = library.contains(mx, my) && hit(24, top, 206, 36);
            Render2D.roundedBox(ctx, 24, top, 206, 36, 11, active || hot ? Theme.ACCENT : Theme.OUTLINE,
                    active ? Theme.CARD_ACTIVE : hot ? Theme.CARD_HOVER : Theme.CARD);
            icon(ctx, active ? "Check" : "Star", 43, top + 18, 16, active ? Theme.ACCENT : Theme.TEXT_MUTED);
            file.draw(ctx, 61, top + 18, 158, 12, Theme.TEXT, false);
        }
        Render2D.unscissor(ctx);
        library.draw(ctx);
        button(ctx, 24, 423, 218, "folder");
    }

    private void button(DrawContext ctx, int x, int y, int width, String caption) {
        boolean hot = hit(x, y, width, 36);
        Render2D.roundedBox(ctx, x, y, width, 36, 11, hot ? Theme.ACCENT : Theme.OUTLINE,
                hot ? Theme.PRIMARY_CONTAINER : Theme.CARD);
        label(caption).draw(ctx, x + width / 2F, y + 18, width - 16, 12, Theme.TEXT, true);
    }

    private void modules(DrawContext ctx) {
        search.draw(ctx, mx, my);
        button(ctx, 610, 97, 82, "all");
        button(ctx, 702, 97, 82, "clear");
        button(ctx, 794, 97, 82, "invert");
        if (visible.isEmpty()) {
            label(available.isEmpty() ? "choose" : "no_results").draw(ctx, 577, 300, 480, 15, Theme.TEXT_DIM, true);
            return;
        }
        float offset = grid.offset();
        Render2D.scissor(ctx, grid.x - 4, grid.y, grid.width + 4, grid.height);
        for (int i = (int)(offset / ROW) * COLS; i < visible.size() && i / COLS * ROW < offset + grid.height; i++) {
            float x = grid.x + i % COLS * PITCH;
            float y = grid.y + 4 + i / COLS * ROW - offset;
            visible.get(i).draw(ctx, x, y, grid.contains(mx, my) && hit(x, y, TILE_W, TILE_H));
        }
        Render2D.unscissor(ctx);
        grid.draw(ctx);
    }

    private static final class Tile {
        final String id, keywords;
        final Label title, subtitle;
        final Anim check = new Anim(1, 305, Easing.OUT_BACK);
        final Anim hover = new Anim(0, 215, Easing.OUT_BACK);

        Tile(Module module) {
            id = module.id();
            title = new Label(module.name());
            subtitle = new Label(id);
            keywords = id + " " + module.name().getString().toLowerCase(Locale.ROOT);
        }

        void draw(DrawContext ctx, float x, float y, boolean hot) {
            hover.set(hot ? 1 : 0);
            float t = check.value(), h = hover.value(), cy = y + TILE_H / 2F;
            Render2D.pushScale(ctx, x + TILE_W / 2F, cy, 1 + h * .024F);
            int border = Render2D.mix(Render2D.mix(Theme.OUTLINE, Theme.ACCENT, .27F * t), Theme.ACCENT, h);
            int fill = Render2D.mix(Render2D.mix(Theme.CARD, Theme.CARD_ACTIVE, .32F * t), Theme.CARD_HOVER, h);
            Render2D.roundedBox(ctx, x, y, TILE_W, TILE_H, Theme.SMALL_RADIUS, border, fill);
            int tint = Render2D.mix(Theme.TEXT_MUTED, Theme.ACCENT, t);
            Render2D.roundedRect(ctx, x + 7, cy - 14, 28, 28, 9, Render2D.mix(fill, tint, .13F + .87F * h));
            icon(ctx, id, x + 21, cy, 17, Render2D.mix(tint, Theme.KNOB, h));
            title.draw(ctx, x + 41, y + 15, 112, 13, Render2D.mix(Theme.TEXT_DIM, Theme.TEXT, t), false);
            subtitle.draw(ctx, x + 41, y + 32, 112, 9.5F, Theme.TEXT_DIM, false);
            float size = 16 + 2 * t + 24 * Math.max(0, t - 1);
            round(ctx, x + 167, cy, size, size, Render2D.mix(Theme.OUTLINE_STRONG, Theme.ACCENT, t));
            if (t < 1) round(ctx, x + 167, cy, 13 * (1 - t), 13 * (1 - t), fill);
            if (t > 0) icon(ctx, "Check", x + 167, cy, 13 * t, Theme.KNOB);
            Render2D.popScale(ctx);
        }
    }

    private void footer(DrawContext ctx) {
        count.draw(ctx, 25, 503, 217, 12, Theme.TEXT, false);
        Render2D.roundedRect(ctx, 25, 522, 216, 5, 2.5F, Theme.TRACK_OFF);
        Render2D.roundedRect(ctx, 25, 522, 216 * progress.value(), 5, 2.5F, Theme.ACCENT);
        if (status != null) {
            float t = notice.value();
            int tone = error || confirm ? Theme.DANGER : Theme.ROTATION_MINT;
            status.draw(ctx, 280, 514 + 9 * (1 - t), loading ? 293 : 420, 12,
                    Render2D.mix(tone, Theme.TEXT, .44F), false);
        } else if (target != null) {
            target.draw(ctx, 280, 514, loading ? 293 : 420, 12, Theme.TEXT_DIM, false);
        }
        if (loading) {
            label("keys").draw(ctx, 625, 514, 81, 12, hit(581, 494, 136, 40) ? Theme.ACCENT : Theme.TEXT, true);
            float a = keySwitch.value();
            Render2D.roundedRect(ctx, 671, 502, 42, 24, 12, Render2D.mix(Theme.OUTLINE_STRONG, Theme.ACCENT, a));
            round(ctx, 683 + 18 * a, 514, 18, 18, Theme.KNOB);
        }
        boolean enabled = !selected.isEmpty() && !chosen.isBlank();
        submitHover.set(enabled && hit(734, 494, 142, 40) ? 1 : 0);
        float t = submitHover.value();
        Render2D.pushScale(ctx, 805, 514, 1 + .045F * t);
        int primary = confirm ? Theme.DANGER : Theme.ACCENT;
        Render2D.roundedRect(ctx, 734, 494, 142, 40, Theme.SMALL_RADIUS,
                enabled ? Render2D.mix(primary, Theme.TEXT, t * .16F) : Theme.TRACK_OFF);
        label(loading ? "load" : confirm ? "confirm" : "save").draw(ctx, 805, 514, 116, 14,
                enabled ? Theme.KNOB : Theme.TEXT_DIM, true);
        Render2D.popScale(ctx);
    }

    private void blurFields() {
        name.widget.setFocused(false);
        search.widget.setFocused(false);
    }

    @Override public boolean mouseClicked(Click click, boolean twice) {
        if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return true;
        pointer(click.x(), click.y(), zoom());
        blurFields();
        if (hit(838, 20, 38, 38)) { close(); return true; }
        if (hit(336, 18, 228, 42)) { mode(mx >= W / 2F); return true; }
        if (hit(734, 494, 142, 40)) {
            if (!chosen.isBlank() && !(twice && confirm)) submit();
            return true;
        }
        if (confirm) resetStatus();
        if (search.click(click, twice, mx, my) || !loading && name.click(click, twice, mx, my)) return true;
        if (loading && hit(581, 494, 136, 40)) {
            importKeys = !importKeys;
            keySwitch.set(importKeys ? 1 : 0);
            audio.playMoonSound(importKeys ? "on" : "off");
            resetStatus();
            return true;
        }
        if (hit(170, library.y - 41, 72, 32)) {
            refresh();
            return true;
        }
        if (hit(24, 423, 218, 36)) {
            try { Util.getOperatingSystem().open(profiles.folder()); }
            catch (IOException | RuntimeException e) { show(ModuleProfiles.error(e), true); }
            return true;
        }
        if (grid.grab(mx, my) || library.grab(mx, my)) return true;
        if (library.contains(mx, my)) {
            float dy = my - library.y + library.offset();
            int row = (int)(dy / FILE_ROW);
            if (row < files.size() && mx < 230 && dy % FILE_ROW >= 4 && dy % FILE_ROW < 40) {
                chooseFile(files.get(row).text.getString());
                audio.playMoonSound("tick");
            }
            return true;
        }
        for (int i = 0; i < 3; i++) {
            if (hit(610 + 92 * i, 97, 82, 36)) { bulk(i); return true; }
        }
        if (grid.contains(mx, my)) {
            float dx = mx - grid.x, dy = my - grid.y + grid.offset();
            int col = (int)(dx / PITCH), index = (int)(dy / ROW) * COLS + col;
            if (col < COLS && index < visible.size() && dx % PITCH < TILE_W
                    && dy % ROW >= 4 && dy % ROW < 4 + TILE_H) {
                Tile tile = visible.get(index);
                select(tile, !selected.contains(tile.id));
                audio.playMoonSound(selected.contains(tile.id) ? "on" : "off");
                updateCount();
                resetStatus();
            }
        }
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        pointer(x, y, zoom());
        if (grid.contains(mx, my)) grid.scroll(-vertical);
        else if (library.contains(mx, my)) library.scroll(-vertical);
        return true;
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) {
        pointer(click.x(), click.y(), zoom());
        grid.drag(my);
        library.drag(my);
        return true;
    }

    @Override public boolean mouseReleased(Click click) {
        grid.release();
        library.release();
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        if (input.isEscape()) {
            if (confirm) resetStatus();
            else if (search.widget.isFocused() && !search.value().isEmpty()) search.widget.setText("");
            else close();
        } else if (input.isTab() || input.hasCtrlOrCmd() && input.key() == GLFW.GLFW_KEY_F) {
            boolean toName = !loading && input.isTab() && search.widget.isFocused();
            blurFields();
            (toName ? name : search).widget.setFocused(true);
        } else if (input.isEnter()) {
            if (search.widget.isFocused()) blurFields();
            else if (!chosen.isBlank()) submit();
        } else if (search.widget.isFocused()) search.widget.keyPressed(input);
        else if (!loading && name.widget.isFocused()) name.widget.keyPressed(input);
        return true;
    }

    @Override public boolean charTyped(CharInput input) {
        if (search.widget.isFocused()) search.widget.charTyped(input);
        else if (!loading && name.widget.isFocused()) name.widget.charTyped(input);
        return true;
    }

    @Override public boolean shouldPause() { return false; }

    @Override public void close() {
        audio.playMoonSound("back");
        client.setScreen(parent);
    }
}
