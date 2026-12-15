package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.item.FoodSelection;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.module.setting.Setting;
import dev.yachiyoc.platform.RegistryCatalog;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import dev.yachiyoc.ui.widget.SettingDescriptionOverlay;
import dev.yachiyoc.ui.widget.SettingRow;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The right column always follows the saved eating order, even during a search. */
public final class FoodConfigScreen extends Screen {
    private record Food(String id, ItemStack icon, Text name, Text nutrition, Text details) {}

    private static final int ROW = 22;
    private static final int ACTION = 17;
    private static final Text ADD = Text.literal("+"), REMOVE = Text.literal("−");
    private static final Text UP = Text.literal("↑"), DOWN = Text.literal("↓");
    private final Screen parent;
    private final RegistryListSetting foods;
    private final List<SettingRow> options = new ArrayList<>();
    private final Text auraLabel = Text.translatable("module.yachiyoc.aura");
    private SettingRow auraPause;
    private int auraY;
    private final Map<String, Food> catalog = new LinkedHashMap<>();
    private final List<Food> available = new ArrayList<>(), selected = new ArrayList<>();
    private final int[] scroll = new int[2];
    private final Anim tab = new Anim(0);
    private final ItemStack icon = Items.GOLDEN_CARROT.getDefaultStack();
    private final Text defaults = tr("defaults"), done = Text.translatable("gui.done");
    private final Text priority = tr("priority"), settings = Text.translatable("ui.yachiyoc.settings");
    private final Text searchHint = tr("search"), clear = tr("clear"), hint = tr("hint");
    private final Text empty = tr("empty"), none = tr("none"), moveHint = tr("move");
    private Text selectedTitle;
    private boolean showSettings;
    private String query = "";
    private TextFieldWidget search;
    private int left, right, top, bottom, col, listTop, visibleRows, mx, my;

    /** The settings page shares the module's numeric and boolean settings. */
    public static void open(RegistryListSetting foods, Setting<?>... settings) {
        var client = MinecraftClient.getInstance();
        client.setScreen(new FoodConfigScreen(client.currentScreen, foods, settings));
    }

    private FoodConfigScreen(Screen parent, RegistryListSetting foods, Setting<?>[] settings) {
        super(tr("title"));
        this.parent = parent;
        this.foods = foods;
        for (var setting : settings) options.add(new SettingRow(null, setting));
        // Share Aura's existing preference. Automatic meals never change it.
        var aura = YachiyoC.modules().byId("aura");
        if (aura != null) for (var setting : aura.settings()) {
            if (setting.id().equals("pause_eating")) {
                auraPause = new SettingRow(null, setting);
                options.add(auraPause);
                break;
            }
        }
        for (var entry : RegistryCatalog.entries(RegistryKind.ITEM)) {
            if (!FoodSelection.isFood(entry.stack())) continue;
            var food = entry.stack().get(DataComponentTypes.FOOD);
            String saturation = String.format(Locale.ROOT, "%.1f", food.saturation());
            catalog.put(entry.id(), new Food(entry.id(), entry.stack(), Text.literal(entry.name()),
                    Text.literal("+" + food.nutrition()), tr("nutrition", entry.name(), food.nutrition(), saturation)));
        }
    }

    private static Text tr(String key, Object... args) {
        return Text.translatable("ui.yachiyoc.food." + key, args);
    }

    @Override protected void init() {
        int w = Math.min(width - 12, 552), h = Math.min(height - 12, 350);
        left = (width - w) / 2 + 12;
        right = left + w - 24;
        top = (height - h) / 2;
        bottom = top + h;
        col = (right - left - 8) / 2;
        listTop = top + 82;
        visibleRows = Math.max(1, (bottom - listTop - 21) / ROW);
        if (showSettings) {
            int step = (h - 62) / Math.max(1, options.size());
            for (int i = 0; i < options.size(); i++) {
                int inset = options.get(i) == auraPause ? Text2D.width(auraLabel) + 6 : 0;
                int y = top + 57 + step * i + (step - Theme.SETTING_HEIGHT) / 2;
                if (options.get(i) == auraPause) auraY = y;
                options.get(i).setBounds(left + inset, y, right - left - inset);
            }
            return;
        }
        search = addDrawableChild(new TextFieldWidget(textRenderer, left + 6, top + 63, col - 12, 10, searchHint));
        search.setDrawsBackground(false);
        search.setEditableColor(Theme.TEXT);
        search.setTextShadow(false);
        search.setMaxLength(128);
        search.setText(query);
        search.setChangedListener(value -> {
            query = value;
            scroll[0] = 0;
            refresh();
        });
        setInitialFocus(search);
        refresh();
    }

    private void refresh() {
        var needle = query.strip().toLowerCase(Locale.ROOT);
        available.clear();
        selected.clear();
        for (var food : catalog.values()) {
            if (!foods.contains(food.id()) && (food.id().contains(needle)
                    || food.name().getString().toLowerCase(Locale.ROOT).contains(needle))) available.add(food);
        }
        // Keep missing mod items visible and removable without shifting the saved indices.
        for (String id : foods.selected()) {
            var food = catalog.get(id);
            selected.add(food != null ? food : new Food(id, ItemStack.EMPTY, Text.literal(id), Text.empty(), tr("missing", id)));
        }
        selectedTitle = tr("selected", selected.size());
        scroll[0] = clampScroll(scroll[0], available);
        scroll[1] = clampScroll(scroll[1], selected);
    }

    private int clampScroll(int value, List<Food> list) {
        return Math.clamp(value, 0, Math.max(0, list.size() - visibleRows));
    }

    @Override public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        Render2D.background(ctx, width, height, 1);
    }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        mx = mouseX;
        my = mouseY;
        int w = right - left;
        Render2D.elevation(ctx, left - 12, top, w + 24, bottom - top, 16, Theme.SHADOW);
        Render2D.floatingSurface(ctx, left - 12, top, w + 24, bottom - top, 16, Theme.WINDOW_BORDER, Theme.WINDOW, mx, my);
        Render2D.item(ctx, icon, left + 2, top + 7);
        Text2D.draw(ctx, Text2D.trim(title, w - 158), left + 23, top + 11, Theme.TEXT, false);
        button(ctx, right - 128, top + 6, 72, defaults, false);
        button(ctx, right - 51, top + 6, 51, done, true);
        Render2D.roundedRect(ctx, left, top + 30, w, 23, 9, Theme.SIDEBAR);
        Render2D.roundedBox(ctx, left + w / 2f * tab.value() + 2, top + 32, w / 2f - 4, 19, 7, Theme.CARD_BORDER, Theme.CARD);
        Text2D.drawCentered(ctx, priority, left + w / 4f, top + 37, showSettings ? Theme.TEXT_DIM : Theme.ACCENT, false);
        Text2D.drawCentered(ctx, settings, right - w / 4f, top + 37, showSettings ? Theme.ACCENT : Theme.TEXT_DIM, false);
        if (showSettings) {
            SettingDescriptionOverlay.beginFrame();
            if (auraPause != null) Text2D.draw(ctx, auraLabel, left + 8, auraY + 7, Theme.TEXT_DIM, false);
            for (var row : options) row.render(ctx, mx, my, Theme.ACCENT);
            SettingDescriptionOverlay.render(ctx, width);
        } else {
            Render2D.roundedBox(ctx, left, top + 58, col, 19, 7,
                    search.isFocused() ? Theme.ACCENT : Theme.SEARCH_BORDER, Theme.FIELD);
            if (query.isEmpty()) Text2D.draw(ctx, Text2D.trim(searchHint, col - 16), left + 8, top + 63, Theme.TEXT_MUTED, false);
            Text2D.draw(ctx, Text2D.trim(selectedTitle, col - 54), right - col + 4, top + 63, Theme.ACCENT, false);
            button(ctx, right - 44, top + 58, 44, clear, false);
            Text first = column(ctx, available, 0, left);
            Text second = column(ctx, selected, 1, right - col);
            Text detail = first != null ? first : second != null ? second : hint;
            Text2D.draw(ctx, Text2D.trim(detail, w - 4), left + 2, bottom - 15, Theme.TEXT_DIM, false);
        }
        super.render(ctx, mouseX, mouseY, delta);
    }

    private void button(DrawContext ctx, int x, int y, int w, Text label, boolean primary) {
        boolean hover = over(x, y, w, 19);
        int fill = primary ? (hover ? Render2D.mix(Theme.ACCENT, Theme.TEXT, 0.18f) : Theme.ACCENT)
                : hover ? Theme.CARD_HOVER : Theme.PRIMARY_CONTAINER;
        Render2D.roundedRect(ctx, x, y, w, 19, 7, fill);
        Text2D.drawCentered(ctx, Text2D.trim(label, w - 6), x + w / 2f, y + 5, primary ? Theme.KNOB : Theme.TEXT, false);
    }

    private Text column(DrawContext ctx, List<Food> list, int side, int x) {
        boolean ordered = side == 1;
        int height = visibleRows * ROW, end = x + col - 5;
        Render2D.roundedRect(ctx, x, listTop, col, height, 9, Theme.SIDEBAR);
        if (list.isEmpty()) Text2D.drawCentered(ctx, Text2D.trim(ordered ? empty : none, col - 12),
                x + col / 2f, listTop + height / 2f - 4, Theme.TEXT_MUTED, false);
        Text detail = null;
        for (int row = 0; row < visibleRows && scroll[side] + row < list.size(); row++) {
            int i = scroll[side] + row, y = listTop + ROW * row;
            Food food = list.get(i);
            boolean hover = over(x, y, col, ROW);
            if (hover) detail = food.details();
            Render2D.roundedRect(ctx, x + 1, y + 1, col - 5, ROW - 2, 7, hover ? Theme.CARD_HOVER : Theme.CARD);
            Render2D.item(ctx, food.icon(), x + 5, y + 3);
            int actionX = end - (ordered ? 3 : 1) * ACTION;
            boolean nutrition = !ordered || col >= 200;
            int nameWidth = actionX - x - 27 - (nutrition ? 24 : 0);
            Text2D.draw(ctx, Text2D.trim(food.name(), nameWidth), x + 25, y + 7, Theme.TEXT, false);
            if (nutrition) Text2D.drawRight(ctx, food.nutrition(), actionX - 4, y + 7, Theme.TEXT_DIM, false);
            if (ordered) {
                action(ctx, actionX, y, UP, i > 0 ? Theme.ACCENT : Theme.TEXT_MUTED);
                action(ctx, actionX + ACTION, y, DOWN, i + 1 < list.size() ? Theme.ACCENT : Theme.TEXT_MUTED);
                if (over(actionX, y, ACTION * 2, ROW)) detail = moveHint;
            }
            action(ctx, end - ACTION, y, ordered ? REMOVE : ADD, ordered ? Theme.DANGER : Theme.ACCENT);
        }
        if (list.size() > visibleRows) {
            float thumb = Math.max(9f, height * (float) visibleRows / list.size());
            float y = listTop + (height - thumb) * scroll[side] / (list.size() - visibleRows);
            Render2D.roundedRect(ctx, x + col - 3, y, 2, thumb, 1, Theme.TRACK_ON);
        }
        return detail;
    }

    private void action(DrawContext ctx, int x, int y, Text label, int color) {
        if (over(x, y, ACTION, ROW)) Render2D.roundedRect(ctx, x, y + 3, ACTION, 16, 5, Theme.STATE_LAYER_STRONG);
        Text2D.drawCentered(ctx, label, x + ACTION / 2f, y + 7, color, false);
    }

    private boolean over(int x, int y, int w, int h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() != 0) return super.mouseClicked(click, doubled);
        mx = (int) click.x();
        my = (int) click.y();
        DoubleSetting.stopAllEditing();
        if (over(right - 51, top + 6, 51, 19)) { close(); return true; }
        if (over(right - 128, top + 6, 72, 19)) {
            if (showSettings) {
                for (var row : options) if (row != auraPause) row.setting().reset();
            } else {
                foods.reset();
                search.setText("");
                scroll[0] = scroll[1] = 0;
                refresh();
            }
            return true;
        }
        if (over(left, top + 30, right - left, 23)) {
            showSettings = mx >= (left + right) / 2;
            tab.set(showSettings ? 1 : 0);
            clearAndInit();
            return true;
        }
        if (showSettings) {
            for (var row : options) if (row.mouseClicked(click)) return true;
            return false;
        }
        if (over(left, top + 58, col, 19)) {
            setFocused(search);
            search.mouseClicked(click, doubled);
            return true;
        }
        setFocused(null);
        if (over(right - 44, top + 58, 44, 19)) {
            foods.clear();
        } else if (over(left, listTop, col - 4, visibleRows * ROW)) {
            int i = scroll[0] + (my - listTop) / ROW;
            if (i >= available.size()) return false;
            foods.toggle(available.get(i).id());
            scroll[1] = Math.max(0, foods.count() - visibleRows);
        } else if (over(right - col, listTop, col - 5, visibleRows * ROW)) {
            int i = scroll[1] + (my - listTop) / ROW;
            if (i >= selected.size()) return false;
            int action = (right - 6 - mx) / ACTION;
            if (action == 0) foods.selected().remove(i);
            else if (action <= 2) {
                int last = selected.size() - 1;
                int dest = action == 2 ? (click.hasShift() ? 0 : i - 1) : (click.hasShift() ? last : i + 1);
                if (dest < 0 || dest > last || dest == i) return true;
                foods.selected().add(dest, foods.selected().remove(i));
                scroll[1] = Math.clamp(scroll[1], Math.max(0, dest - visibleRows + 1), dest);
            } else return false;
        } else return false;
        refresh();
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (showSettings || y < listTop || y >= listTop + visibleRows * ROW || x < left || x >= right) return false;
        int side = x < left + col ? 0 : 1;
        scroll[side] = clampScroll(scroll[side] - (int) Math.signum(vertical) * 3, side == 0 ? available : selected);
        return true;
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) {
        if (showSettings) for (var row : options) if (row.mouseDragged(click, dx, dy)) return true;
        return super.mouseDragged(click, dx, dy);
    }

    @Override public boolean mouseReleased(Click click) {
        if (showSettings) for (var row : options) row.mouseReleased(click);
        return super.mouseReleased(click);
    }

    @Override public boolean keyPressed(KeyInput input) {
        var number = DoubleSetting.active();
        if (number == null) return super.keyPressed(input);
        if (input.isEscape()) number.cancel();
        else if (input.isEnter()) number.commit();
        else if (input.key() == GLFW.GLFW_KEY_BACKSPACE) number.backspace();
        return true;
    }

    @Override public boolean charTyped(CharInput input) {
        var number = DoubleSetting.active();
        if (number == null) return super.charTyped(input);
        number.typeChar((char) input.codepoint());
        return true;
    }

    @Override public void removed() {
        DoubleSetting.stopAllEditing();
        YachiyoC.saveAll();
        super.removed();
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
