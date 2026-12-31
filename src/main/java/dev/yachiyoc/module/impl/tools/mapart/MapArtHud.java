package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.hud.HudElement;
import dev.yachiyoc.hud.HudEditorScreen;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

import static dev.yachiyoc.module.impl.tools.mapart.MapView.*;

public final class MapArtHud extends HudElement {
    private static final int HEIGHT = 202;
    private static final MapArtHud TEMPORARY = new MapArtHud();
    private final DoubleSetting scale = add(new DoubleSetting("hud.map_art", "scale", 1, .5, 3, .1));
    private final BoolSetting grid = add(new BoolSetting("hud.map_art", "grid", true));

    public MapArtHud() { super(MapArt.ID); }

    static float defaultX(int windowWidth) { return Math.max(0, windowWidth - 154); }

    public static void temporary(DrawContext ctx) {
        var job = MapArt.instance();
        if (job == null || !job.temporaryHud() || MinecraftClient.getInstance().currentScreen instanceof HudEditorScreen)
            return;
        TEMPORARY.layout();
        TEMPORARY.setPosition(defaultX(ctx.getScaledWindowWidth()), 10);
        TEMPORARY.render(ctx);
    }

    @Override public void layout() {
        width = 144 * scale.get().floatValue();
        height = HEIGHT * scale.get().floatValue();
    }

    @Override public void render(DrawContext ctx) {
        var job = MapArt.instance();
        if (job == null || MinecraftClient.getInstance().currentScreen instanceof MapArtScreen) return;
        var p = job.progress();
        Render2D.pushScaledOrigin(ctx, x, y, scale.get().floatValue());
        Render2D.roundedBox(ctx, 0, 0, 144, HEIGHT, 8, EDGE, PANEL);
        Text heading = p == null ? name() : Text.literal(p.sheet.name());
        Text2D.draw(ctx, Text2D.trim(heading, 86), 8, 7, INK, false);
        Text2D.drawRight(ctx, percent(p), 136, 7, MINT, false);
        MapView.draw(ctx, job, 8, 21, 128, grid.get(), false);
        if (p == null) Text2D.drawCentered(ctx, name(), 72, 80, DIM, true);
        bar(ctx, p, 8, 154, 128);
        Text2D.draw(ctx, Text2D.trim(job.message(), 94), 8, 162, p != null && p.wrong > 0 ? GOLD : DIM, false);
        if (p != null) Text2D.drawRight(ctx, Text.literal(job.number() + "/" + job.size()), 136, 162, INK, false);
        times(ctx, job, 8, 175, 128);
        Render2D.popScale(ctx);
    }
}
