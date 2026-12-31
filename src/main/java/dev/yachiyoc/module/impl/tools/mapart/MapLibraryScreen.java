package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.ui.Theme;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import dev.yachiyoc.ui.widget.SearchField;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static dev.yachiyoc.module.impl.tools.mapart.MapArt.text;

/** Pick a folder, inspect the actual map pixels and edit a queue without starting the printer. */
final class MapLibraryScreen extends Screen {
    private static final int W = 688, H = 456, PAGE = 4, ROWS = 6;
    private final Screen parent;
    private final MapArt job;
    private final Path base;
    private final MapThumbnails thumbnails = new MapThumbnails();
    private final SearchField search = new SearchField(148, 64, 168, 25);
    private final List<Hit> hits = new ArrayList<>();
    private final String initialFolder, initialSelection;
    private CompletableFuture<MapLibrary> reading;
    private MapLibrary library;
    private Path folder, original;
    private String selection;
    private List<MapLibrary.Preview> filtered = List.of();
    private MapLibrary.Preview zoom;
    private Text warning, detail;
    private float scale, left, top;
    private int page, offset, mx, my;

    MapLibraryScreen(Screen parent, MapArt job, Path base, String directory, String selection) {
        super(text("library"));
        this.parent = parent;
        this.job = job;
        this.base = base;
        this.initialFolder = directory;
        this.initialSelection = selection;
        search.setPlaceholder(text("library_search"));
    }

    @Override protected void init() {
        scale = Math.min(width / (W + 36f), height / (H + 32f));
        left = (width - W * scale) / 2;
        top = (height - H * scale) / 2;
        if (folder != null) return;
        try {
            original = MapLibrary.resolve(base, initialFolder);
            scan(original, initialSelection);
        } catch (IllegalArgumentException badPath) {
            scan(base.resolve(MapLibrary.DEFAULT), "");
            warning = text("folder_error");
        }
    }

    private void scan(Path path, String names) {
        folder = path;
        selection = names;
        warning = null;
        library = null;
        zoom = null;
        filtered = List.of();
        search.clear();
        offset = page = 0;
        hits.clear();
        reading = CompletableFuture.supplyAsync(() -> {
            try { return MapLibrary.scan(base, path, names); }
            catch (IOException e) { throw new CompletionException(e); }
        });
    }

    @Override public void tick() {
        if (reading == null || !reading.isDone()) return;
        try {
            library = reading.join();
            filter();
        } catch (CompletionException error) {
            warning = text("folder_error");
        } finally {
            reading = null;
        }
    }

    private void filter() {
        if (library == null) return;
        String needle = search.query().strip().toLowerCase(Locale.ROOT);
        filtered = library.entries.values().stream()
                .filter(e -> e.name().toLowerCase(Locale.ROOT).contains(needle)).toList();
        page = 0;
    }

    private void refresh() {
        scan(folder, library == null ? selection : library.selection());
    }

    private void choose() {
        try {
            String chosen = TinyFileDialogs.tinyfd_selectFolderDialog(text("choose").getString(), folder.toString());
            if (chosen != null) changeFolder(Path.of(chosen).toAbsolutePath().normalize());
        } catch (RuntimeException | LinkageError e) {
            warning = text("folder_error");
        }
    }

    private void changeFolder(Path path) {
        if (path.equals(folder)) refresh();
        else scan(path, path.equals(original) ? initialSelection : "");
    }

    private void open() {
        try {
            Util.getOperatingSystem().open(Files.createDirectories(folder));
        } catch (RuntimeException | IOException e) {
            warning = text("folder_error");
        }
    }

    private String setting() {
        if (!folder.startsWith(base) || folder.equals(base)) return folder.toString();
        String relative = base.relativize(folder).toString().replace('\\', '/');
        return relative.equals(MapLibrary.normalize(relative)) ? relative : folder.toString();
    }

    private void save() {
        if (library == null || !library.canSave()) return;
        job.saveLibrary(setting(), library.selection());
        close();
    }

    private record Hit(int x, int y, int w, int h, Runnable action) {
        boolean contains(int px, int py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private boolean hit(int x, int y, int w, int h, Runnable action) {
        var area = new Hit(x, y, w, h, action);
        if (action != null) hits.add(area);
        return area.contains(mx, my);
    }

    private static void label(DrawContext ctx, Text caption, int x, int y, int room, int size, int color) {
        drawText(ctx, caption, x, y, room, size, color, 0);
    }

    private static void centered(DrawContext ctx, Text caption, float x, int y, int room, int color) {
        drawText(ctx, caption, x, y, room, 10.5f, color, .5f);
    }

    private static void drawText(DrawContext ctx, Text value, float x, int y, int room, float size, int color, float align) {
        float height = Text2D.height();
        var text = Text2D.trim(value, Math.round(room * height / 9));
        int width = Math.max(1, Text2D.width(text));
        float zoom = Math.min(size / height, room / (float) width);
        Text2D.drawSmoothScaled(ctx, text, x - align * width * zoom, y - (height - 1) * zoom / 2, zoom, color);
    }

    private void button(DrawContext ctx, int x, int y, int w, Text caption, boolean primary, Runnable action) {
        boolean hot = hit(x, y, w, 28, action) && action != null;
        int bg = action == null ? Theme.CONTENT : primary ? Theme.ACCENT : hot ? Theme.CARD_ACTIVE : Theme.CARD;
        if (primary && hot) bg = Render2D.mix(bg, Theme.TEXT, .14f);
        Render2D.roundedBox(ctx, x, y, w, 28, 10, primary ? bg : hot ? Theme.ACCENT : Theme.SEARCH_BORDER, bg);
        centered(ctx, caption, x + w / 2f, y + 14, w - 10,
                action == null ? Theme.TEXT_MUTED : primary ? Theme.KNOB : hot ? Theme.ACCENT : Theme.TEXT);
    }

    private void icon(DrawContext ctx, String name, int x, int y, Runnable action) {
        boolean hot = hit(x - 10, y - 10, 20, 20, action) && action != null;
        if (hot) Render2D.roundedRect(ctx, x - 10, y - 10, 20, 20, 7, Theme.CARD_ACTIVE);
        int color = action == null ? Theme.TEXT_MUTED : hot ? Theme.ACCENT : Theme.TEXT_DIM;
        switch (name) {
            case "up", "down", "prev", "next" -> {
                int dx = name.equals("prev") ? -1 : name.equals("next") ? 1 : 0;
                int dy = name.equals("up") ? -1 : name.equals("down") ? 1 : 0;
                for (int sign = -1; sign <= 1; sign += 2)
                    Render2D.line(ctx, x - 2 * dx + sign * 4 * dy, y - 2 * dy + sign * 4 * dx,
                            x + 2 * dx, y + 2 * dy, 1.4f, color);
            }
            default -> MoonArt.icon(ctx, name, x, y, 13, color);
        }
    }

    @Override public void renderBackground(DrawContext ctx, int x, int y, float delta) {
        Render2D.background(ctx, width, height, 1);
    }

    @Override public void render(DrawContext ctx, int x, int y, float delta) {
        mx = zoom == null ? (int) ((x - left) / scale) : -1;
        my = zoom == null ? (int) ((y - top) / scale) : -1;
        hits.clear();
        detail = null;
        Render2D.pushScaledOrigin(ctx, left, top, scale);
        Render2D.elevation(ctx, 0, 0, W, H, 22, Theme.SHADOW);
        Render2D.floatingSurface(ctx, 0, 0, W, H, 22, Theme.WINDOW_BORDER, Theme.WINDOW, mx, my);
        header(ctx);
        gallery(ctx);
        queue(ctx);
        footer(ctx);
        if (zoom != null) enlarged(ctx);
        Render2D.popScale(ctx);
        thumbnails.trim();
    }

    private void header(DrawContext ctx) {
        Render2D.roundedRect(ctx, 20, 14, 35, 35, 12, Theme.ACCENT);
        MoonArt.icon(ctx, "map_art", 37.5f, 31.5f, 21, Theme.KNOB);
        label(ctx, title, 66, 23, 144, 15, Theme.TEXT);
        Text generator = job.generator.label();
        int linkX = 66 + Math.min(144, Math.round(Text2D.width(title) * 15f / Text2D.height())) + 12;
        int linkWidth = 36 + Math.min(104, Math.round(Text2D.width(generator) * 11f / Text2D.height()));
        boolean hot = hit(linkX, 11, linkWidth, 22, job.generator::run);
        if (hot) detail = job.generator.description();
        Render2D.roundedRect(ctx, linkX, 11, linkWidth, 22, 9, hot ? Theme.CARD_ACTIVE : Theme.CARD);
        MoonArt.icon(ctx, "Globe", linkX + 14, 22, 13, Theme.ACCENT);
        label(ctx, generator, linkX + 26, 23, 104, 11, hot ? Theme.TEXT : Theme.ACCENT);
        String path = setting();
        if (!Path.of(path).isAbsolute()) path = "schematics/" + path;
        if (hit(62, 34, 300, 17, null)) detail = Text.literal(folder.toString());
        label(ctx, Text.literal(path), 66, 42, 298, 10, Theme.TEXT_DIM);
        if (!folder.equals(base.resolve(MapLibrary.DEFAULT)))
            button(ctx, 371, 17, 78, text("reset_folder"), false, () -> changeFolder(base.resolve(MapLibrary.DEFAULT)));
        button(ctx, 455, 17, 82, text("choose"), false, this::choose);
        button(ctx, 543, 17, 91, text("open"), false, reading == null ? this::open : null);
        icon(ctx, "RotateCcw", 654, 31, reading == null ? this::refresh : null);
    }

    private int pages() { return Math.max(1, (filtered.size() + PAGE - 1) / PAGE); }

    private void gallery(DrawContext ctx) {
        label(ctx, text(search.query().isBlank() ? "catalog" : "results", filtered.size()), 22, 77, 119, 12, Theme.TEXT);
        search.render(ctx, mx, my);
        icon(ctx, "prev", 339, 77, page > 0 ? () -> page-- : null);
        centered(ctx, Text.literal((page + 1) + " / " + pages()), 376, 77, 52, Theme.TEXT_DIM);
        icon(ctx, "next", 411, 77, page + 1 < pages() ? () -> page++ : null);
        if (filtered.isEmpty()) {
            Render2D.roundedRect(ctx, 20, 100, 402, 298, 14, Theme.CARD);
            MoonArt.icon(ctx, "map_art", 221, 218, 33, Theme.ACCENT);
            String state = reading != null ? "loading" : library == null ? "folder_error"
                    : search.query().isBlank() ? "empty" : "no_match";
            centered(ctx, text(state), 221, 253, 370, Theme.TEXT_DIM);
            if (library != null && library.entries.isEmpty())
                button(ctx, 171, 278, 100, text("open"), true, this::open);
            return;
        }
        for (int i = 0; i < PAGE && page * PAGE + i < filtered.size(); i++) {
            var entry = filtered.get(page * PAGE + i);
            card(ctx, entry, 20 + i % 2 * 206, 100 + i / 2 * 154);
        }
    }

    private void card(DrawContext ctx, MapLibrary.Preview entry, int x, int y) {
        String name = entry.name();
        int rank = library.queue.indexOf(name);
        boolean selected = rank >= 0;
        boolean hot = hit(x, y, 196, 144, entry.valid() ? () -> {
            library.toggle(name);
            if (!selected) offset = Math.max(0, library.queue.size() - ROWS);
        } : null);
        if (hot) detail = Text.literal(name + ".litematic");
        int border = !entry.valid() ? Theme.DANGER : selected || hot ? Theme.ACCENT : Theme.WINDOW_BORDER;
        Render2D.roundedBox(ctx, x, y, 196, 144, 14, border, hot ? Theme.CARD_HOVER : selected ? Theme.CARD_ACTIVE : Theme.CARD);
        Render2D.roundedRect(ctx, x + 6, y + 6, 184, 111, 10, 0xFFFFFFFF);
        if (entry.valid()) {
            MapView.outline(ctx, x + 43, y + 7, 110, 0xFFECE5F6);
            thumbnails.draw(ctx, entry, x + 44, y + 8, 108);
            icon(ctx, "Search", x + 175, y + 21, () -> zoom = entry);
            int[] colors = entry.palette();
            int size = Math.min(6, colors.length);
            for (int i = 0; i < size; i++)
                Render2D.roundedBox(ctx, x + 170, y + 39 + i * 12, 10, 10, 4, 0xFFE1DBE9, colors[i]);
            drawText(ctx, text("palette", colors.length), x + 185, y + 130, 55, 10, Theme.TEXT_DIM, 1);
        } else {
            centered(ctx, text("unsupported"), x + 98, y + 63, 165, Theme.DANGER);
        }
        Render2D.roundedBox(ctx, x + 12, y + 12, 23, 18, 7, selected ? Theme.ACCENT : Theme.SEARCH_BORDER,
                selected ? Theme.ACCENT : Theme.FIELD);
        centered(ctx, Text.literal(selected ? Integer.toString(rank + 1) : entry.valid() ? "+" : "×"),
                x + 23.5f, y + 21, 21, selected ? Theme.KNOB : Theme.TEXT_DIM);
        label(ctx, Text.literal(name), x + 12, y + 130, 116, 11, Theme.TEXT);
    }

    private void enlarged(DrawContext ctx) {
        Render2D.roundedRect(ctx, 0, 0, W, H, 22, 0xA0201536);
        Render2D.roundedBox(ctx, 141, 10, 406, 436, 15, Theme.WINDOW_BORDER, Theme.WINDOW);
        thumbnails.draw(ctx, zoom, 152, 21, 384);
        label(ctx, Text.literal(zoom.name()), 158, 424, 286, 11, Theme.TEXT);
        drawText(ctx, text("palette", zoom.palette().length), 508, 424, 58, 10, Theme.TEXT_DIM, 1);
        MoonArt.icon(ctx, "X", 525, 424, 14, Theme.TEXT_DIM);
    }

    private void queue(DrawContext ctx) {
        Render2D.roundedBox(ctx, 436, 62, 232, 336, 15, Theme.CARD_BORDER_HOVER, Theme.CARD);
        int total = library == null ? 0 : library.queue.size();
        label(ctx, text("queue", total), 449, 81, 113, 12, Theme.TEXT);
        if (library == null) return;
        boolean all = hit(565, 69, 51, 23, () -> { library.all(); offset = 0; });
        boolean clear = hit(618, 69, 41, 23, library::clear);
        centered(ctx, text("all"), 590, 81, 48, all ? Theme.TEXT : Theme.ACCENT);
        centered(ctx, text("clear_queue"), 639, 81, 38, clear ? Theme.DANGER : Theme.TEXT_DIM);
        if (total == 0) {
            MoonArt.icon(ctx, "phase_esp", 552, 205, 32, Theme.TEXT_MUTED);
            centered(ctx, text("add_hint"), 552, 241, 211, Theme.TEXT_DIM);
        }
        offset = Math.clamp(offset, 0, Math.max(0, total - ROWS));
        for (int i = 0; i < ROWS && i + offset < total; i++) row(ctx, offset + i, 102 + i * 42);
        Render2D.fill(ctx, 450, 357, 204, 1, Theme.SEPARATOR);
        if (total > ROWS) {
            icon(ctx, "up", 460, 377, offset > 0 ? () -> offset-- : null);
            icon(ctx, "down", 644, 377, offset + ROWS < total ? () -> offset++ : null);
        }
        centered(ctx, text(library.automatic() ? "automatic" : "custom"), 552, 377, 160, Theme.TEXT_DIM);
    }

    private void move(int index, int step) {
        library.move(index, step);
        offset = Math.clamp(offset, index + step - ROWS + 1, index + step);
    }

    private void row(DrawContext ctx, int index, int y) {
        var name = library.queue.get(index);
        var entry = library.entries.get(name);
        boolean valid = library.available(name);
        boolean hot = hit(446, y, 146, 37, valid ? () -> zoom = entry : null);
        if (hot) detail = Text.literal(name + ".litematic");
        Render2D.roundedRect(ctx, 446, y, 212, 37, 9, hot ? Theme.CARD_HOVER : Theme.CONTENT);
        centered(ctx, Text.literal(Integer.toString(index + 1)), 458, y + 18, 22, Theme.ACCENT);
        if (valid) thumbnails.draw(ctx, entry, 470, y + 6, 25);
        else centered(ctx, Text.literal("!"), 482, y + 18, 20, Theme.DANGER);
        label(ctx, Text.literal(name), 502, y + 18, 88, 10, valid ? Theme.TEXT : Theme.DANGER);
        icon(ctx, "up", 603, y + 18, index > 0 ? () -> move(index, -1) : null);
        icon(ctx, "down", 624, y + 18, index + 1 < library.queue.size() ? () -> move(index, 1) : null);
        icon(ctx, "X", 645, y + 18, () -> library.remove(index));
    }

    private void footer(DrawContext ctx) {
        boolean valid = library != null && library.canSave();
        Text hint = warning;
        if (hint == null && library != null && !valid)
            hint = text(library.queue.isEmpty() ? "add_hint" : "missing_files");
        if (hint == null) hint = job.enabled() ? text("apply_next") : detail == null ? text("library_hint") : detail;
        label(ctx, hint, 23, 426, 412, 10, warning != null || library != null && !valid
                ? Theme.DANGER : Theme.TEXT_DIM);
        button(ctx, 462, 412, 80, Text.translatable("gui.cancel"), false, this::close);
        button(ctx, 550, 412, 118, text("save_queue"), true, valid ? this::save : null);
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (zoom != null) { zoom = null; return true; }
        int x = (int) ((click.x() - left) / scale), y = (int) ((click.y() - top) / scale);
        if (click.button() != 0) return false;
        if (search.mouseClicked(new Click(x, y, click.buttonInfo()))) return true;
        search.unfocus();
        // Small buttons are registered after their parent cards, so test them first.
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit area = hits.get(i);
            if (!area.contains(x, y)) continue;
            hits.clear();
            area.action.run();
            return true;
        }
        return false;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (library == null || zoom != null || dy == 0) return false;
        int step = dy < 0 ? 1 : -1;
        if ((x - left) / scale >= 436) offset = Math.clamp(offset + step, 0, Math.max(0, library.queue.size() - ROWS));
        else page = Math.clamp(page + step, 0, pages() - 1);
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        if (zoom != null) {
            if (input.key() == GLFW.GLFW_KEY_ESCAPE) zoom = null;
            return true;
        }
        if (search.keyPressed(input)) { filter(); return true; }
        if (input.key() == GLFW.GLFW_KEY_F5) { refresh(); return true; }
        return super.keyPressed(input);
    }

    @Override public boolean charTyped(CharInput input) {
        if (zoom != null || !search.charTyped(input)) return false;
        filter();
        return true;
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public void removed() { thumbnails.close(); }
    @Override public boolean shouldPause() { return false; }
}
