package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.ui.Theme;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;

import java.io.IOException;
import java.util.*;

import static dev.yachiyoc.module.impl.tools.AutoFill.tr;

final class FillEditor extends Screen {
    private final AutoFill module;
    private final Screen parent;
    private final Map<String, List<ItemStack>> edits = new LinkedHashMap<>();
    private final List<FillContainer> types = new ArrayList<>();
    private final List<ItemStack> catalog = new ArrayList<>(), matches = new ArrayList<>();
    private FillContainer selected;
    private int slot, top, left, mid, right, bottom, cols, typeRow, itemRow;
    private int mx, my;
    private String query = "";
    private TextFieldWidget search, count;
    private Text tooltip, error;
    private record Region(int x, int y, int w, int h, Runnable primary, Runnable secondary) {
        boolean contains(double px, double py) { return px >= x && px < x + w && py >= y && py < y + h; }
    }
    private final List<Region> regions = new ArrayList<>();

    FillEditor(AutoFill module, Screen parent, Map<String, List<ItemStack>> rules) {
        super(tr("title"));
        this.module = module;
        this.parent = parent;
        rules.forEach((id, items) -> edits.put(id, new ArrayList<>(items)));
        for (var block : Registries.BLOCK) {
            var type = FillContainer.of(block.getDefaultState());
            if (type == null) continue;
            types.add(type);
            if (block instanceof ChestBlock)
                types.add(FillContainer.of(block.getDefaultState().with(ChestBlock.CHEST_TYPE, ChestType.RIGHT)));
        }
        types.sort(Comparator.comparingInt(t -> edits.containsKey(t.id()) ? 0 :
                t.block() == Blocks.DISPENSER ? 1 : t.block() == Blocks.DROPPER ? 2 : 3));
        selected = types.getFirst();
    }

    @Override protected void init() {
        int w = Math.min(520, width - 8), h = Math.min(310, height - 8);
        left = (width - w) / 2;
        top = (height - h) / 2;
        bottom = top + h;
        right = left + w - 168;
        mid = left + Math.min(134, (w - 168) / 2);
        cols = Math.max(1, (right - mid - 6) / 18);
        search = addDrawableChild(new TextFieldWidget(textRenderer, mid + 3, top + 24, right - mid - 6, 16, tr("search")));
        search.setPlaceholder(tr("search").copy().formatted(net.minecraft.util.Formatting.GRAY));
        search.setMaxLength(128);
        search.setText(query);
        search.setChangedListener(this::filter);
        count = addDrawableChild(new TextFieldWidget(textRenderer, right + 82, top + 155, 33, 16, tr("qty")));
        count.setMaxLength(3);
        count.setTextPredicate(s -> s.isEmpty() || (s.matches("[1-9][0-9]{0,2}")
                && Integer.parseInt(s) <= current().getMaxCount()));
        count.setChangedListener(s -> {
            var stack = current();
            if (!s.isEmpty() && !stack.isEmpty())
                put(stack.copyWithCount(Math.clamp(Integer.parseInt(s), 1, stack.getMaxCount())));
        });
        catalog.clear();
        if (client.player != null) {
            for (int i = 0; i < 36; i++) {
                var stack = client.player.getInventory().getStack(i);
                if (!stack.isEmpty()) catalog.add(stack.copyWithCount(1));
            }
        }
        for (var item : Registries.ITEM) {
            var stack = item.getDefaultStack();
            if (!stack.isEmpty()) catalog.add(stack);
        }
        filter(query);
        typeRow = Math.min(typeRow, Math.max(0, types.size() - typeRows()));
        syncCount();
    }

    private int typeRows() { return (bottom - top - 63) / 18; }
    private int itemRows() { return (bottom - top - 83) / 18; }

    private void filter(String text) {
        query = text;
        String q = text.strip().toLowerCase(Locale.ROOT);
        matches.clear();
        for (var stack : catalog)
            if (q.isEmpty() || Registries.ITEM.getId(stack.getItem()).toString().contains(q)
                    || stack.getName().getString().toLowerCase(Locale.ROOT).contains(q)) matches.add(stack);
        itemRow = 0;
    }

    private List<ItemStack> slots() { return edits.get(selected.id()); }
    private ItemStack current() { return slots() == null ? ItemStack.EMPTY : slots().get(slot); }
    private void put(ItemStack stack) {
        edits.computeIfAbsent(selected.id(), id -> selected.empty()).set(slot, stack);
    }
    private void syncCount() {
        count.setEditable(!current().isEmpty());
        count.setText(current().isEmpty() ? "" : Integer.toString(current().getCount()));
    }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        mx = mouseX;
        my = mouseY;
        regions.clear();
        tooltip = null;
        int end = right + 168;
        ctx.fill(left, top, end, bottom, Theme.WINDOW);
        ctx.fill(left, top, mid, bottom - 37, Theme.SIDEBAR);
        ctx.fill(right, top, end, bottom - 37, Theme.SURFACE_HIGH);
        label(ctx, tr("types", edits.size()).getString(), left + 4, top + 7, mid - left - 8);
        label(ctx, tr("items").getString(), mid + 4, top + 7, right - mid - 8);
        label(ctx, selected.name(), right + 4, top + 7, 110);
        button(ctx, right + 118, top + 3, 46, tr(slots() == null ? "add" : "remove"), () -> {
            if (slots() == null) edits.put(selected.id(), selected.empty());
            else edits.remove(selected.id());
            syncCount();
        });
        for (int i = 0; i < typeRows() && typeRow + i < types.size(); i++) {
            var type = types.get(typeRow + i);
            int y = top + 23 + i * 18;
            if (box(ctx, left + 2, y, mid - left - 4, 17, type == selected, () -> {
                selected = type; slot = 0; syncCount();
            }, null)) tooltip = Text.literal(type.name());
            label(ctx, (edits.containsKey(type.id()) ? "✓ " : "+ ") + type.name(), left + 5, y + 4, mid - left - 10);
        }
        for (int i = 0; i < itemRows() * cols && itemRow * cols + i < matches.size(); i++) {
            var stack = matches.get(itemRow * cols + i);
            int x = mid + 3 + i % cols * 18, y = top + 44 + i / cols * 18;
            if (box(ctx, x, y, 18, 18, false, () -> {
                put(stack.copyWithCount(Math.clamp(current().getCount(), 1, stack.getMaxCount())));
                syncCount();
            }, null)) ctx.drawItemTooltip(textRenderer, stack, mx, my);
            ctx.drawItem(stack, x + 1, y + 1);
        }
        int n = selected.size(), columns = n == 9 ? 3 : Math.min(n, 9);
        scrollBar(ctx, mid - 2, top + 23, typeRow, typeRows(), types.size());
        scrollBar(ctx, right - 2, top + 44, itemRow, itemRows(), Math.ceilDiv(matches.size(), cols));
        for (int i = 0; i < n; i++) {
            int index = i;
            int x = right + (168 - columns * 18) / 2 + i % columns * 18;
            int y = top + 25 + (6 - n / columns) * 9 + i / columns * 18;
            if (n == 3) {
                x = right + (i == 2 ? 105 : 45);
                y = top + (i == 2 ? 70 : 52 + i * 36);
            } else if (selected.block() == Blocks.BREWING_STAND) {
                x = right + (i < 3 ? 57 + 18 * i : i == 3 ? 75 : 36);
                y = top + (i < 3 ? 88 : 52);
            }
            var stack = slots() == null ? ItemStack.EMPTY : slots().get(i);
            if (box(ctx, x, y, 18, 18, slot == i, () -> { slot = index; syncCount(); },
                    () -> { slot = index; if (slots() != null) put(ItemStack.EMPTY); syncCount(); })) {
                if (!stack.isEmpty()) ctx.drawItemTooltip(textRenderer, stack, mx, my);
                else tooltip = tr("slot", i + 1);
            }
            if (!stack.isEmpty()) {
                ctx.drawItem(stack, x + 1, y + 1);
                ctx.drawStackOverlay(textRenderer, stack, x + 1, y + 1);
            }
        }
        label(ctx, tr("slot", slot + 1).getString() + "  " + (current().isEmpty() ? "—" : current().getName().getString()), right + 5, top + 139, 158);
        label(ctx, tr("qty").getString(), right + 5, top + 159, 74);
        button(ctx, right + 119, top + 155, 45, Text.literal("MAX"), () -> {
            if (!current().isEmpty()) { put(current().copyWithCount(current().getMaxCount())); syncCount(); }
        });
        label(ctx, tr("help").getString(), right + 5, top + 179, 160);
        String prefix = tr("path").getString() + "  ";
        String path = FillStore.CACHE.toAbsolutePath().toString();
        int room = end - left - 10 - textRenderer.getWidth(prefix);
        if (textRenderer.getWidth(path) > room)
            path = "…" + textRenderer.trimToWidth(path, room - textRenderer.getWidth("…"), true);
        label(ctx, error == null ? prefix + path : error.getString(), left + 5, bottom - 33, end - left - 10);
        if (my >= bottom - 36 && my < bottom - 21) tooltip = error == null ? Text.literal(FillStore.CACHE.toAbsolutePath().toString()) : error;
        button(ctx, left + 4, bottom - 20, 70, tr("copy"), () -> client.keyboard.setClipboard(FillStore.CACHE.toAbsolutePath().toString()));
        button(ctx, left + 78, bottom - 20, 70, tr("clear"), module::confirmClear);
        button(ctx, end - 128, bottom - 20, 59, Text.translatable("gui.cancel"), this::close);
        button(ctx, end - 65, bottom - 20, 61, tr("save"), this::save);
        super.render(ctx, mouseX, mouseY, delta);
        if (tooltip != null) ctx.drawTooltip(textRenderer, tooltip, mx, my);
    }

    private void scrollBar(DrawContext ctx, int x, int y, int start, int rows, int total) {
        if (total <= rows) return;
        int h = rows * 18, thumb = Math.max(8, h * rows / total);
        ctx.fill(x, y, x + 2, y + h, Theme.OUTLINE);
        y += (h - thumb) * start / (total - rows);
        ctx.fill(x, y, x + 2, y + thumb, Theme.ACCENT);
    }

    private boolean box(DrawContext ctx, int x, int y, int w, int h, boolean active, Runnable a, Runnable b) {
        var region = new Region(x, y, w, h, a, b);
        regions.add(region);
        boolean hover = region.contains(mx, my);
        ctx.fill(x, y, x + w, y + h, active ? Theme.ACCENT : Theme.OUTLINE);
        ctx.fill(x + 1, y + 1, x + w - 1, y + h - 1, hover ? Theme.CARD_HOVER : active ? Theme.PRIMARY_CONTAINER : Theme.CARD);
        return hover;
    }

    private void label(DrawContext ctx, String s, int x, int y, int w) {
        ctx.drawText(textRenderer, textRenderer.trimToWidth(s, w), x, y, Theme.TEXT, false);
    }

    private void button(DrawContext ctx, int x, int y, int w, Text caption, Runnable action) {
        box(ctx, x, y, w, 16, false, action, null);
        label(ctx, caption.getString(), x + Math.max(2, (w - textRenderer.getWidth(caption)) / 2), y + 4, w - 4);
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        for (var r : regions) {
            if (!r.contains(click.x(), click.y())) continue;
            Runnable action = click.button() == 0 ? r.primary : click.button() == 1 ? r.secondary : null;
            if (action != null) {
                setFocused(null);
                syncCount();
                action.run();
                regions.clear();
                return true;
            }
        }
        return super.mouseClicked(click, doubled);
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        int step = -(int) Math.signum(dy);
        if (x < mid) typeRow = Math.clamp(typeRow + step, 0, Math.max(0, types.size() - typeRows()));
        else if (x < right) itemRow = Math.clamp(itemRow + step, 0, Math.max(0, Math.ceilDiv(matches.size(), cols) - itemRows()));
        else return false;
        return true;
    }

    private void save() {
        try {
            module.store.saveRules(edits);
            module.refresh();
            close();
        } catch (IOException | RuntimeException e) { error = tr("error", e.toString()); }
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
