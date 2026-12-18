package dev.yachiyoc.ui.widget;

import dev.yachiyoc.ui.Theme;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

/** Rail actions that open a separate editor without switching module category. */
public final class HudRailButton {
    private final Text label;

    public HudRailButton(String translationKey) {
        label = Text.translatable(translationKey);
    }

    private final Anim hover = new Anim(0.0F, 120L, Easing.OUT_CUBIC);
    private float x;
    private float y;
    private float width;
    private float height;

    public void setBounds(float x, float y, float width, float height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public void render(DrawContext ctx, float mouseX, float mouseY) {
        boolean hovered = contains(mouseX, mouseY);
        hover.set(hovered ? 1.0F : 0.0F);
        Render2D.roundedBox(ctx, x, y, width, height, Theme.SMALL_RADIUS,
                Render2D.mix(Theme.OUTLINE, Theme.ACCENT, hover.value()),
                Render2D.mix(Theme.CARD, Theme.PRIMARY_CONTAINER, hover.value()));
        float textWidth = Math.max(1, Text2D.width(label));
        float scale = Math.min(1, (width - 8) / textWidth);
        Text2D.drawScaled(ctx, label, x + (width - textWidth * scale) / 2,
                y + (height - Text2D.height() * scale) / 2 + 1, scale, Theme.TEXT, false);
    }

    public boolean mouseClicked(Click click) {
        return click.button() == 0 && contains(click.x(), click.y());
    }

    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }
}
