package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.ui.Theme;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import static dev.yachiyoc.module.impl.tools.mapart.MapArt.text;
import static dev.yachiyoc.module.impl.tools.mapart.MapView.*;

/** North-up inspector. The design toggle and hover coordinates never alter the live print job. */
final class MapArtScreen extends Screen {
    private static final int W = 464, H = 312;
    private static final int[] SWATCH = { DIM, BLUE, MINT, RED, GOLD };
    private final Screen previous;
    private final MapArt job;
    private boolean design;
    private float scale, left, top;

    MapArtScreen(Screen previous, MapArt job) {
        super(Text.translatable("module.yachiyoc.map_art"));
        this.previous = previous;
        this.job = job;
    }

    @Override protected void init() {
        scale = Math.min(2, Math.min((width - 16f) / W, (height - 16f) / H));
        left = (width - W * scale) / 2;
        top = (height - H * scale) / 2;
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        Render2D.fill(ctx, 0, 0, width, height, 0x8016102A);
    }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        Render2D.pushScaledOrigin(ctx, left, top, scale);
        int x = (int)((mx - left) / scale), y = (int)((my - top) / scale);
        var p = job.progress();
        Render2D.roundedBox(ctx, 0, 0, W, H, 12, EDGE, Theme.HOME_PANEL | 0xFF000000);
        MoonArt.icon(ctx, "map_art", 21, 18, 12, MoonArt.PINK);
        Text2D.draw(ctx, title, 31, 14, MoonArt.PINK, false);
        if (p != null) {
            Text2D.draw(ctx, Text2D.trim(Text.literal(p.sheet.name()), 180), 119, 14, INK, false);
            Text2D.drawRight(ctx, Text.literal(job.number() + " / " + job.size()), 448, 14, DIM, false);
        }
        MapView.draw(ctx, job, 16, 34, 256, !design, design);
        Render2D.roundedRect(ctx, 284, 34, 164, 92, 7, PANEL);
        Text2D.draw(ctx, text("progress"), 294, 43, DIM, false);
        Text2D.drawRight(ctx, percent(p), 438, 43, MINT, false);
        bar(ctx, p, 294, 57, 144);
        if (p != null) Text2D.draw(ctx, Text.literal(p.done + " / " + p.sheet.total()), 294, 67, INK, false);
        var team = job.assignment();
        Text2D.draw(ctx, Text2D.trim(text("peers", team == null ? 0 : team.players(), job.stations()), 144),
                294, 80, DIM, false);
        times(ctx, job, 294, 93, 144);
        for (int i = 0; i < 5; i++) {
            int color = SWATCH[i];
            int row = 135 + 12 * i;
            Render2D.roundedRect(ctx, 288, row + 1, 6, 6, 2, color);
            Text2D.draw(ctx, text("state_" + i), 301, row, INK, false);
            if (p != null) Text2D.drawRight(ctx, Text.literal(Integer.toString(p.count(i))), 444, row, color, false);
        }
        boolean hover = p != null && x >= 16 && x < 272 && y >= 34 && y < 290;
        if (hover) {
            int col = (x - 16) / 2, row = (y - 34) / 2, index = row * 128 + col;
            var point = MapSheet.pos(p.origin, index);
            outline(ctx, 14 + 2 * col, 32 + 2 * row, 6, 0xFF102030);
            outline(ctx, 15 + 2 * col, 33 + 2 * row, 4, MINT);
            Text2D.draw(ctx, Text.literal(point.toShortString()), 288, 196, DIM, false);
            Text2D.draw(ctx, Text2D.trim(p.sheet.blocks()[index].getName(), 156), 288, 210, INK, false);
            Text2D.draw(ctx, text("state_" + p.pixels[index]), 288, 224, SWATCH[p.pixels[index]], false);
        } else {
            if (p != null) {
                Text2D.draw(ctx, Text2D.trim(text("origin", p.origin.toShortString()), 158), 288, 196, DIM, false);
                Text2D.draw(ctx, Text2D.trim(text("counts", p.wrong, p.unknown), 158), 288, 210, DIM, false);
            }
            Text2D.draw(ctx, Text2D.trim(job.message(), 158), 288, 224, GOLD, false);
        }
        button(ctx, x, y, 284, 244, 80, text(design ? "live" : "design"));
        button(ctx, x, y, 368, 244, 80, text(job.pinned() ? "unpin" : "pin"));
        button(ctx, x, y, 284, 269, 164, Text.translatable("gui.done"));
        Text2D.draw(ctx, text("key"), 16, 296, DIM, false);
        Render2D.popScale(ctx);
    }

    private static void button(DrawContext ctx, int mx, int my, int x, int y, int w, Text label) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + 21;
        Render2D.roundedBox(ctx, x, y, w, 21, 5, hover ? MoonArt.LIT : Theme.HOME_BUTTON_BORDER,
                hover ? Theme.HOME_BUTTON_HOVER : PANEL);
        Text2D.drawCentered(ctx, label, x + w / 2f, y + 6, hover ? MoonArt.PINK : INK, false);
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        double x = (click.x() - left) / scale, y = (click.y() - top) / scale;
        if (click.button() != 0 || x < 284 || x >= 448) return false;
        if (y >= 269 && y < 290) close();
        else if (y >= 244 && y < 265) {
            if (x < 364) design = !design;
            else if (x >= 368) job.togglePin();
        } else return false;
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (job.enabled() || job.progress() == null || job.size() < 2) return false;
        job.select(Math.floorMod(job.number() - 1 - (int)Math.signum(dy), job.size()));
        job.status("preview");
        return true;
    }

    @Override public void close() { client.setScreen(previous); }
    @Override public boolean shouldPause() { return false; }
}
