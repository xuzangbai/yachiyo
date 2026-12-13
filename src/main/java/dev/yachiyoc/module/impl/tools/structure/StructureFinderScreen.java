package dev.yachiyoc.module.impl.tools.structure;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.ui.Theme;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.*;
import net.minecraft.registry.*;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import static dev.yachiyoc.module.impl.tools.structure.StructureFinder.tr;

final class StructureFinderScreen extends Screen {
    private enum View { RESULTS, TYPES, STRUCTURE, ITEMS, MANAGE }
    private enum Reset { CACHE, WAYPOINTS }
    private enum Style { CONTROL, PRIMARY, ROW, CHECKED, UNCHECKED, LABEL }
    private record Row(Text label, Runnable action, Text tooltip, Style style) {}
    private record Field(TextFieldWidget widget, Text label) {}

    private final Screen parent;
    private final StructureFinder finder;
    private final boolean moon = YachiyoC.config().data().moonGui;
    private final Set<String> draft = new LinkedHashSet<>();
    private final List<Field> fields = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private RegistryKey<World> pickerDimension = World.OVERWORLD;
    private String x, z, seed = "", radius;
    private List<StructureResult> results = List.of();
    private StructureResult selected;
    private StructureResult.Container container;
    private Text status = Text.empty();
    private View view = View.RESULTS;
    private int page, pages, operation;
    private boolean busy;
    private boolean calculating;
    private boolean displayedLoot;
    private Reset confirmation;
    private java.nio.file.Path exportedFile;
    private int left, top, area, bottom, listTop;

    StructureFinderScreen(Screen parent, StructureFinder finder) {
        super(tr("open"));
        this.parent = parent;
        this.finder = finder;
        radius = Integer.toString(finder.radius.get().intValue());
    }

    @Override protected void init() {
        if (x == null) {
            var pos = client.player == null ? BlockPos.ORIGIN : client.player.getBlockPos();
            x = Integer.toString(pos.getX());
            z = Integer.toString(pos.getZ());
            if (client.world != null && StructureFilter.DIMENSIONS.contains(client.world.getRegistryKey()))
                pickerDimension = client.world.getRegistryKey();
            try { seed = finder.seedText(client); } catch (Exception e) { status = Text.literal(e.getMessage()); }
            if (!seed.isBlank()) watch(finder.history(), true);
        }
        layout();
    }

    private void watch(CompletableFuture<List<StructureResult>> task, boolean history) {
        calculating = !history;
        watch(task, tr(history ? "loading" : "calculating"), list -> {
            results = list;
            page = 0;
            return tr(history ? "saved_count" : "exported", list.size());
        });
    }

    private <T> void watch(CompletableFuture<T> task, Text progress, java.util.function.Function<T, Text> success) {
        int id = ++operation;
        busy = true;
        status = progress;
        task.whenComplete((value, error) -> client.execute(() -> {
            if (id != operation) return;
            busy = false;
            calculating = false;
            if (error != null) {
                Throwable cause = error;
                while (cause.getCause() != null) cause = cause.getCause();
                status = cause instanceof java.util.concurrent.CancellationException ? tr("cancelled")
                        : tr("error", Objects.toString(cause.getMessage(), cause.getClass().getSimpleName()));
            } else status = success.apply(value);
            if (client.currentScreen == this) layout();
        }));
    }

    private void calculate() {
        try {
            finder.rememberSeed(client, seed);
            var origin = new BlockPos(Integer.parseInt(x), 0, Integer.parseInt(z));
            if (finder.mode.get() == StructureFinder.Mode.RANGE) {
                int range = Integer.parseInt(radius);
                if (range < finder.radius.min() || range > finder.radius.max()) throw StructureFinder.failure("radius_invalid");
                finder.radius.set((double)range);
            }
            YachiyoC.saveAll();
            watch(finder.searchSelection(origin, finder.mode.get() == StructureFinder.Mode.RANGE ? 0 : 1), false);
        } catch (NumberFormatException e) { status = tr("numbers"); }
        catch (Exception e) { status = tr("error", e.getMessage()); }
        layout();
    }

    private void layout() {
        clearChildren(); fields.clear(); rows.clear();
        displayedLoot = finder.loot.get();
        area = Math.min(520, width - 38);
        left = (width - area) / 2;
        top = Math.max(5, (height - 370) / 2);
        bottom = height - top - 25;
        listTop = top + 38;
        if (view == View.RESULTS) resultsPanel();
        else if (view == View.TYPES) picker();
        else if (view == View.MANAGE) management();
        else details();

        int columns = view == View.TYPES ? 2 : 1;
        int capacity = columns * Math.max(1, (bottom - 5 - listTop) / 21);
        pages = Math.max(1, (rows.size() + capacity - 1) / capacity);
        page = Math.clamp(page, 0, pages - 1);
        int cellWidth = (area + 3) / columns;
        for (int i = page * capacity; i < Math.min(rows.size(), (page + 1) * capacity); i++) {
            var row = rows.get(i);
            int n = i % capacity;
            var button = button(left + n % columns * cellWidth, listTop + n / columns * 21,
                    columns == 1 ? area : cellWidth - 3, row.label, row.style, row.action);
            if (row.tooltip != null) button.setTooltip(Tooltip.of(row.tooltip));
            if (view == View.MANAGE && busy) button.active = false;
        }
        button(left, bottom, 24, Text.literal("‹"), Style.CONTROL, () -> turnPage(-1)).active = page > 0;
        button(left + 76, bottom, 24, Text.literal("›"), Style.CONTROL, () -> turnPage(1)).active = page + 1 < pages;
        if (view == View.TYPES) {
            button(left + area - 152, bottom, 72, Text.translatable("gui.cancel"), Style.CONTROL, this::close);
            button(left + area - 76, bottom, 76, tr("apply"), Style.PRIMARY, () -> {
                finder.saveSelection(draft); open(View.RESULTS);
            });
        } else button(left + area - 68, bottom, 68, Text.translatable("gui.back"), Style.CONTROL, this::close);
    }

    private void resultsPanel() {
        int manageWidth = Math.min(105, (area - 106) / 2);
        button(left + area - manageWidth, top + 5, manageWidth, tr("manage"), Style.CONTROL,
                () -> open(View.MANAGE)).active = !busy && client.world != null;
        if (client.world != null && client.getServer() == null && client.getCurrentServerEntry() != null) {
            boolean fixed = finder.fixesEndRings(client);
            var rings = button(left + area - 2 * manageWidth - 3, top + 5, manageWidth,
                    tr(fixed ? "end_fixed" : "end_vanilla"), fixed ? Style.PRIMARY : Style.CONTROL,
                    this::toggleEndRingsFix);
            rings.active = !busy;
            rings.setTooltip(Tooltip.of(tr("end_hint")));
        }
        int third = area / 3;
        int controls = top + 32;
        button(left, controls, third - 2, tr("selected_count", finder.selectedTypes().size()), Style.PRIMARY, () -> {
            draft.clear(); draft.addAll(finder.selectedTypes()); open(View.TYPES);
        }).active = !busy;
        button(left + third, controls, third - 2, Text.literal(finder.mode.displayValue()), Style.CONTROL, () -> {
            finder.mode.cycle(); YachiyoC.saveAll(); layout();
        }).active = !busy;
        button(left + third * 2, controls, area - third * 2, tr(finder.loot.get() ? "loot_on" : "loot_off"),
                finder.loot.get() ? Style.PRIMARY : Style.CONTROL, () -> {
                    finder.loot.set(!finder.loot.get()); YachiyoC.saveAll(); layout();
                }).active = !busy;
        int unit = area / 6;
        field(left, unit, "x", x, s -> x = s, !busy);
        field(left + unit, unit, "z", z, s -> z = s, !busy);
        field(left + unit * 2, unit, "radius", radius, s -> radius = s, !busy && finder.mode.get() == StructureFinder.Mode.RANGE);
        field(left + unit * 3, area - unit * 3, "seed", seed, s -> seed = s, !busy && client.getServer() == null);
        int w = Math.min(96, area / 4);
        button(left + area - w * 2 - 3, top + 90, w, tr("history"), Style.CONTROL, () -> {
            try { finder.rememberSeed(client, seed); watch(finder.history(), true); }
            catch (Exception e) { status = tr("error", e.getMessage()); }
            layout();
        }).active = !busy;
        var search = button(left + area - w, top + 90, w, tr(calculating ? "cancel" : "search"), Style.PRIMARY, () -> {
            if (calculating) finder.cancel(); else calculate();
        });
        search.active = calculating || (!busy && !finder.selectedTypes().isEmpty() && client.world != null);
        if (!search.active) search.setTooltip(Tooltip.of(tr("none_selected")));
        listTop = top + 115;
        for (var result : results) {
            var dim = RegistryKey.of(RegistryKeys.WORLD, Identifier.of(result.dimension()));
            var label = tr("result_row", dimName(dim), resultName(result), result.position());
            rows.add(new Row(label, () -> { selected = result; open(View.STRUCTURE); }, label, Style.ROW));
        }
    }

    private void toggleEndRingsFix() {
        finder.toggleEndRingsFix(client);
        results = List.of();
        exportedFile = null;
        status = Text.empty();
        if (!seed.isBlank() && seed.strip().equals(finder.seedText(client))) watch(finder.history(), true);
        layout();
    }

    private void management() {
        if (confirmation != null) {
            String warning = confirmation == Reset.CACHE ? "confirm_cache" : "confirm_points";
            info(tr(warning));
            rows.add(new Row(tr("confirm"), this::performReset, tr(warning), Style.PRIMARY));
            rows.add(new Row(Text.translatable("gui.cancel"), () -> open(View.MANAGE), null, Style.CONTROL));
            return;
        }
        info(tr("positions_group"));
        rows.add(new Row(tr("export_positions"), () -> {
            try {
                finder.rememberSeed(client, seed);
                watch(finder.exportPositions(), tr("writing"), path -> {
                    exportedFile = path.toAbsolutePath();
                    return tr("positions_written", exportedFile);
                });
            } catch (Exception e) { status = tr("error", e.getMessage()); }
            layout();
        }, tr("export_hint"), Style.ROW));
        if (exportedFile != null) rows.add(new Row(tr("open_folder"),
                () -> net.minecraft.util.Util.getOperatingSystem().open(exportedFile.getParent()),
                Text.literal(exportedFile.toString()), Style.ROW));
        rows.add(new Row(tr("clear_cache"), () -> confirm(Reset.CACHE), tr("confirm_cache"), Style.ROW));
        info(tr("points_group"));
        rows.add(new Row(tr("clear_points"), () -> confirm(Reset.WAYPOINTS), tr("confirm_points"), Style.ROW));
    }

    private void confirm(Reset action) { confirmation = action; page = 0; layout(); }

    private void performReset() {
        var action = confirmation;
        confirmation = null;
        try {
            if (action == Reset.CACHE) {
                finder.rememberSeed(client, seed);
                watch(finder.clearCache(), tr("writing"), count -> {
                    results = List.of();
                    return tr("cache_cleared", count);
                });
            } else status = tr("points_cleared", finder.clearWaypoints());
        } catch (Exception e) { status = tr("error", e.getMessage()); }
        layout();
    }

    private void picker() {
        int tabWidth = area / 3;
        for (int i = 0; i < StructureFilter.DIMENSIONS.size(); i++) {
            var dim = StructureFilter.DIMENSIONS.get(i);
            button(left + i * tabWidth, top + 32, (i == 2 ? area - 2 * tabWidth : tabWidth) - 2, dimName(dim),
                    dim == pickerDimension ? Style.PRIMARY : Style.CONTROL, () -> { pickerDimension = dim; page = 0; layout(); });
        }
        var choices = StructureFilter.choices(pickerDimension);
        int w = Math.min(88, area / 4);
        button(left + area - w * 2 - 3, top + 58, w, tr("select_dimension"), Style.CONTROL, () -> {
            draft.addAll(choices); layout();
        });
        button(left + area - w, top + 58, w, tr("clear_dimension"), Style.CONTROL, () -> {
            draft.removeAll(choices); layout();
        });
        listTop = top + 82;
        for (String id : choices) {
            rows.add(new Row(typeName(id), () -> {
                if (!draft.remove(id)) draft.add(id);
                layout();
            }, Text.literal("minecraft:" + id), draft.contains(id) ? Style.CHECKED : Style.UNCHECKED));
        }
    }

    private void details() {
        if (view == View.STRUCTURE) {
            info(tr("at", resultName(selected), selected.position()));
            if (selected.ship() != null) info(tr("at", tr("ship"), selected.ship()));
            if (!finder.loot.get()) { info(tr("loot_off")); return; }
            if (!selected.lootComputed()) info(tr("not_scanned"));
            else if (selected.containers().isEmpty()) info(tr("no_containers"));
            for (var c : selected.containers()) rows.add(new Row(tr("at", blockName(c.type()), c.position()),
                    () -> { container = c; open(View.ITEMS); }, Text.literal(c.lootTable()), Style.ROW));
        } else {
            info(tr("at", blockName(container.type()), container.position()));
            if (!container.lootTable().isEmpty()) info(Text.literal(container.lootTable()));
            if (container.items().isEmpty()) info(tr("empty"));
            for (var item : container.items()) {
                var name = Registries.ITEM.get(Identifier.of(item.id())).getName();
                rows.add(new Row(tr("stack", name, item.count()), null,
                        Text.literal(item.id() + " " + item.components()), Style.LABEL));
            }
        }
    }

    private void info(Text text) { rows.add(new Row(text, null, text, Style.LABEL)); }
    private Text typeName(String id) { return tr("type." + id.replace('/', '.')); }
    private Text resultName(StructureResult s) {
        if (s.structure().equals(StructureFilter.SHIP_ID)) return tr("ship");
        return typeName(s.structure().equals("minecraft:end_city") ? s.ship() == null ? StructureFilter.NO_SHIP : StructureFilter.WITH_SHIP
                : Identifier.of(s.structure()).getPath());
    }
    private Text dimName(RegistryKey<World> dim) { return tr(dim == World.END ? "end" : dim == World.NETHER ? "nether" : "overworld"); }
    private Text blockName(String id) {
        return Text.translatable(Identifier.of(id).toTranslationKey(id.endsWith("minecart") ? "entity" : "block"));
    }

    private ButtonWidget button(int x, int y, int w, Text text, Style style, Runnable action) {
        return addDrawableChild(new FinderButton(x, y, w, text, style, action));
    }

    private final class FinderButton extends ButtonWidget {
        private final Style style;
        FinderButton(int x, int y, int width, net.minecraft.text.Text text, Style style, Runnable action) {
            super(x, y, width, 18, text, b -> { if (action != null) action.run(); }, DEFAULT_NARRATION_SUPPLIER);
            this.style = style;
        }
        @Override protected void drawIcon(DrawContext ctx, int mx, int my, float delta) {
            boolean check = style == Style.CHECKED || style == Style.UNCHECKED;
            boolean on = style == Style.PRIMARY || style == Style.CHECKED;
            boolean hot = active && isSelected() && style != Style.LABEL;
            int fill = moon ? MoonArt.PANEL : Theme.CARD;
            if (on || hot) fill = Render2D.mix(fill, accent(), on ? .36f : .18f);
            int border = on || hot ? accent() : moon ? Render2D.withAlpha(MoonArt.STROKE, .65f) : Theme.CARD_BORDER;
            Render2D.roundedBox(ctx, getX(), getY(), getWidth(), getHeight(), 7, border, fill);
            int center = getY() + getHeight() / 2;
            if (check) {
                Render2D.roundedBox(ctx, getX() + 6, center - 5, 10, 10, 3, on ? accent() : border, on ? accent() : fill);
                if (on) Text2D.drawCentered(ctx, net.minecraft.text.Text.literal("✓"), getX() + 11, center - 4, moon ? MoonArt.PANEL : Theme.KNOB, false);
            }
            var label = Text2D.trim(getMessage(), getWidth() - (check ? 25 : 12));
            int color = active ? ink() : dimInk();
            if (check || style == Style.ROW || style == Style.LABEL)
                Text2D.draw(ctx, label, getX() + (check ? 21 : 8), center - Text2D.height() / 2f, color, false);
            else Text2D.drawCentered(ctx, label, getX() + getWidth() / 2f, center - Text2D.height() / 2f, color, false);
        }
    }

    private void field(int x, int width, String key, String value, java.util.function.Consumer<String> changed, boolean editable) {
        var widget = new TextFieldWidget(textRenderer, x + 5, top + 72, width - 13, 12, tr(key));
        widget.setMaxLength(22); widget.setText(value); widget.setChangedListener(changed);
        widget.setDrawsBackground(false); widget.setTextShadow(false);
        widget.setEditableColor(ink()); widget.setUneditableColor(dimInk()); widget.setEditable(editable);
        fields.add(new Field(addDrawableChild(widget), tr(key)));
        if (key.equals("x") || key.equals("z")) widget.setTooltip(Tooltip.of(tr("native_coords")));
    }
    private int ink() { return moon ? MoonArt.WHITE : Theme.TEXT; }
    private int dimInk() { return moon ? MoonArt.PALE : Theme.TEXT_DIM; }
    private int accent() { return moon ? MoonArt.LIT : Theme.ACCENT; }
    private void turnPage(int delta) { page = Math.clamp(page + delta, 0, pages - 1); layout(); }
    private void open(View next) { view = next; confirmation = null; page = 0; layout(); }
    @Override public void tick() {
        super.tick();
        if (displayedLoot != finder.loot.get()) {
            if (!finder.loot.get() && view == View.ITEMS) open(View.STRUCTURE);
            else layout();
        }
    }
    @Override public boolean shouldPause() { return false; }
    @Override public void close() {
        if (confirmation != null) open(View.MANAGE);
        else if (view == View.ITEMS) open(View.STRUCTURE);
        else if (view != View.RESULTS) open(View.RESULTS);
        else client.setScreen(parent);
    }
    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (my >= listTop && my < bottom && vertical != 0 && pages > 1) {
            turnPage(vertical > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        if (moon && (YachiyoC.config().data().moonLake || client.world == null)) {
            float w = Math.max(width, height * 1672f / 941);
            MoonArt.image(ctx, "lake", width / 2f, height / 2f, w, w * 941 / 1672);
        }
        Render2D.background(ctx, width, height, 1);
    }
    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        Render2D.floatingSurface(ctx, left - 10, top, area + 20, bottom - top + 24,
                14, moon ? MoonArt.STROKE : Theme.WINDOW_BORDER, moon ? MoonArt.PANEL : Theme.WINDOW, mx, my);
        var heading = switch (view) {
            case RESULTS -> title;
            case TYPES -> tr("choose");
            case STRUCTURE -> resultName(selected);
            case ITEMS -> tr("items");
            case MANAGE -> tr("manage");
        };
        if (moon) MoonArt.icon(ctx, "Globe", left + 9, top + 16, 17);
        Text2D.draw(ctx, heading, left + (moon ? 23 : 2), top + 12, ink(), false);
        Render2D.horizontalLine(ctx, left, top + 27, area, moon ? Render2D.withAlpha(MoonArt.STROKE, .5f) : Theme.SEPARATOR);
        for (var field : fields) {
            var w = field.widget;
            Render2D.roundedBox(ctx, w.getX() - 5, w.getY() - 4, w.getWidth() + 10, 18, 6,
                    w.isFocused() ? accent() : moon ? MoonArt.STROKE : Theme.SEARCH_BORDER, moon ? MoonArt.PANEL : Theme.FIELD);
            Text2D.draw(ctx, field.label, w.getX() - 3, top + 55, dimInk(), false);
        }
        if (view == View.RESULTS) {
            int available = area - 2 * Math.min(96, area / 4) - 10;
            Text2D.draw(ctx, Text2D.trim(status, available), left, top + 96, dimInk(), false);
            if (mx >= left && mx < left + available && my >= top + 90 && my < top + 108 && !status.getString().isEmpty())
                ctx.drawTooltip(textRenderer, status, mx, my);
        } else if (view == View.TYPES) {
            Text2D.draw(ctx, tr("checked_count", draft.size()), left, top + 63, dimInk(), false);
        } else if (view == View.MANAGE) {
            int available = area - 176;
            Text2D.draw(ctx, Text2D.trim(status, available), left + 105, bottom + 5, dimInk(), false);
            if (mx >= left + 102 && mx < left + area - 68 && my >= bottom && my < bottom + 18)
                ctx.drawTooltip(textRenderer, status, mx, my);
        }
        Text2D.drawCentered(ctx, Text.literal((page + 1) + " / " + pages), left + 50, bottom + 5, dimInk(), false);
        super.render(ctx, mx, my, delta);
    }
}
