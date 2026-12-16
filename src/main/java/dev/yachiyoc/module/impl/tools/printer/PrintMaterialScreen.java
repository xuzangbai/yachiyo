package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.ui.RegistrySelectionScreen;
import dev.yachiyoc.ui.Theme;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.block.Block;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.util.List;

/** Both the source list and each row's ordered alternatives use the client's normal block selector. */
final class PrintMaterialScreen extends Screen {
    private static final int ROW = 22;
    private final Screen parent;
    private final PrintMaterials materials;
    private final Text editSources;
    private List<Block> sources;
    private Block editing;
    private RegistryListSetting selection;
    private int x, y, w, rows, offset;

    PrintMaterialScreen(Screen parent, PrintMaterials materials) {
        super(materials.button().label());
        this.parent = parent;
        this.materials = materials;
        editSources = Text.translatable("setting.yachiyoc." + materials.owner() + ".replacement_sources");
    }

    private void select(Block source) {
        editing = source;
        var blocks = source == null ? sources : materials.get().get(source);
        selection = new RegistryListSetting(materials.owner(), "replacement_sources", RegistryKind.BLOCK,
                blocks.stream().map(PrintMaterials::id).toList());
        client.setScreen(new RegistrySelectionScreen(selection, this));
    }

    @Override protected void init() {
        if (selection != null) {
            materials.update(editing, selection.selected());
            selection = null;
            YachiyoC.config().save();
        }
        sources = List.copyOf(materials.get().keySet());
        rows = Math.min(sources.size(), Math.clamp((height - 88) / ROW, 1, 14));
        offset = Math.min(offset, sources.size() - rows);
        w = Math.min(460, width - 44);
        x = (width - w) / 2;
        y = (height - rows * ROW - 56) / 2;
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        ctx.fill(0, 0, width, height, 0x66000000);
    }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        Render2D.roundedBox(ctx, x - 12, y - 10, w + 24, rows * ROW + 76, 10, Theme.WINDOW_BORDER, Theme.WINDOW);
        Text2D.draw(ctx, title, x, y + 4, Theme.TEXT, true);
        int controls = y + 27 + rows * ROW;
        boolean hover = my >= controls && my < controls + ROW;
        button(ctx, editSources, x, controls, w - 84, hover && mx >= x && mx < x + w - 84);
        button(ctx, Text.translatable("gui.done"), x + w - 78, controls, 78, hover && mx >= x + w - 78 && mx < x + w);

        for (int i = 0; i < rows; i++) {
            int top = y + 22 + i * ROW;
            var source = sources.get(offset + i);
            var targets = materials.get().get(source);
            boolean over = mx >= x && mx < x + w && my >= top && my < top + ROW;
            Render2D.roundedRect(ctx, x, top, w, ROW - 1, 4, over ? Theme.CARD_HOVER : Theme.CARD);
            ctx.drawItem(source.asItem().getDefaultStack(), x + 3, top + 2);
            Text2D.draw(ctx, Text2D.trim(source.getName(), w / 2 - 38), x + 22, top + 6, Theme.TEXT, false);
            Text2D.draw(ctx, Text.literal("→"), x + w / 2 - 12, top + 6, Theme.ACCENT, false);
            int shown = Math.min(targets.size(), (w / 2 - 40) / 18);
            for (int j = 0; j < shown; j++) {
                int left = x + w / 2 + j * 18;
                var item = targets.get(j).asItem().getDefaultStack();
                ctx.drawItem(item, left, top + 2);
                if (over && mx >= left && mx < left + 18) ctx.drawItemTooltip(textRenderer, item, mx, my);
            }
            if (shown == 0 || shown < targets.size()) {
                String extra = targets.isEmpty() ? "+" : "+" + (targets.size() - shown);
                Text2D.draw(ctx, Text.literal(extra), x + w / 2 + shown * 18 + 3, top + 6, Theme.ACCENT, false);
            }
        }
        if (sources.size() > rows) Text2D.drawRight(ctx, Text.literal((offset + 1) + "–" + (offset + rows)
                + " / " + sources.size()), x + w, y + 4, Theme.TEXT_DIM, false);
    }

    private static void button(DrawContext ctx, Text text, int x, int y, int w, boolean over) {
        Render2D.roundedRect(ctx, x, y, w, ROW, 5, over ? Theme.CARD_HOVER : Theme.CARD_ACTIVE);
        Text2D.drawCentered(ctx, text, x + w / 2f, y + 7, Theme.TEXT, false);
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() != 0 || click.x() < x || click.x() >= x + w) return false;
        int relative = (int) click.y() - y - 22;
        int controls = rows * ROW + 5;
        if (relative >= 0 && relative < rows * ROW) select(sources.get(offset + relative / ROW));
        else if (relative >= controls && relative < controls + ROW) {
            if (click.x() < x + w - 84) select(null);
            else if (click.x() >= x + w - 78) close();
        } else return false;
        return true;
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        offset = Math.clamp(offset - (int) Math.signum(vertical), 0, sources.size() - rows);
        return true;
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
