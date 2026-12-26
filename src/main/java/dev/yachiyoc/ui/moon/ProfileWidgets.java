package dev.yachiyoc.ui.moon;

import dev.yachiyoc.ui.Theme;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import static dev.yachiyoc.config.ModuleProfiles.message;

final class ProfileWidgets {
    /** Keep text measurements out of the render loop, even for a full page of module IDs. */
    static final class Label {
        final Text text;
        private int revision = -1;
        private float width;

        Label(Text text) { this.text = text; }
        Label(String literal) { this(Text.literal(literal)); }

        void draw(DrawContext ctx, float x, float y, float room, float size, int color, boolean center) {
            if (revision != Text2D.fontRevision()) {
                width = Math.max(1, Text2D.width(text));
                revision = Text2D.fontRevision();
            }
            float scale = Math.min(size / Text2D.height(), room / width);
            Text2D.drawSmoothScaled(ctx, text, center ? x - width * scale / 2 : x,
                    y - (Text2D.height() - 1) * scale / 2, scale, color);
        }
    }

    static boolean inside(float mx, float my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    /** Let Minecraft handle selection, IME input, cursor navigation and clipboard shortcuts. */
    static final class Field {
        private static final float ZOOM = 1.35F;
        final TextFieldWidget widget;
        final int x, y, w;
        final String icon;
        final Label placeholder;
        private final Anim focus = new Anim(0);

        Field(int x, int y, int w, String hint, String icon) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.icon = icon;
            placeholder = new Label(message(hint));
            widget = new TextFieldWidget(MinecraftClient.getInstance().textRenderer, 0, 0,
                    (int)((w - 69) / ZOOM), 12, placeholder.text);
            widget.setDrawsBackground(false);
            widget.setTextShadow(false);
            widget.setMaxLength(53);
        }

        String value() { return widget.getText(); }

        void draw(DrawContext ctx, float mx, float my) {
            boolean active = widget.isFocused();
            focus.set(active ? 1 : inside(mx, my, x, y, w, 36) ? .38F : 0);
            float t = focus.value();
            Render2D.roundedBox(ctx, x, y, w, 36, Theme.SMALL_RADIUS,
                    Render2D.mix(Theme.SEARCH_BORDER, Theme.ACCENT, t),
                    Render2D.mix(Theme.SEARCH_FILL, Theme.SEARCH_FILL_FOCUS, t));
            MoonArt.icon(ctx, icon, x + 18, y + 18, 16, active ? Theme.ACCENT : Theme.TEXT_DIM);
            if (!active && value().isEmpty()) {
                placeholder.draw(ctx, x + 35, y + 18, w - 50, 12, Theme.TEXT_DIM, false);
            } else {
                widget.setEditableColor(Theme.TEXT);
                Render2D.pushScaledOrigin(ctx, x + 35, y + 12, ZOOM);
                widget.render(ctx, -1, -1, 0);
                Render2D.popScale(ctx);
            }
            if (!value().isEmpty()) MoonArt.icon(ctx, "X", x + w - 17, y + 18, 13,
                    inside(mx, my, x + w - 31, y, 31, 36) ? Theme.ACCENT : Theme.TEXT_DIM);
        }

        boolean click(Click click, boolean twice, float mx, float my) {
            if (!inside(mx, my, x, y, w, 36)) return false;
            widget.setFocused(true);
            if (mx >= x + w - 31) widget.setText("");
            else widget.onClick(new Click((mx - x - 35) / ZOOM, 5, click.buttonInfo()), twice);
            return true;
        }
    }

    static final class Scroll {
        private final Anim offset = new Anim(0, 190, Easing.OUT_QUART);
        final int x, width;
        int y, height, step;
        private float max, thumb, grab, wheel;
        private boolean dragging;

        Scroll(int x, int width) {
            this.x = x;
            this.width = width;
        }

        void layout(int top, int rowHeight, int rowsOnScreen, int rows) {
            y = top;
            step = rowHeight;
            height = rowsOnScreen * step;
            max = Math.max(0, rows - rowsOnScreen) * step;
            thumb = Math.max(24, height * height / (max + height));
            dragging = false;
            wheel = 0;
            offset.snap(0);
        }

        boolean contains(float mx, float my) { return inside(mx, my, x, y, width, height); }
        float offset() { return offset.value(); }
        private float thumbY() { return y + (height - thumb) * offset() / max; }

        void draw(DrawContext ctx) {
            if (max <= 0) return;
            Render2D.roundedRect(ctx, x + width - 4, y, 4, height, 2, Theme.TRACK_OFF);
            Render2D.roundedRect(ctx, x + width - 4, thumbY(), 4, thumb, 2, dragging ? Theme.ACCENT : Theme.TRACK_ON);
        }

        void scroll(double rows) {
            if (Math.signum(wheel) != Math.signum(rows)) wheel = 0;
            wheel += (float) rows;
            int lines = (int) wheel;
            wheel -= lines;
            offset.set(Math.clamp(offset.target() + lines * step, 0, max));
        }

        void reveal(int index) {
            if (index >= 0) offset.snap(Math.clamp((index + 1) * step - height, 0, max));
        }

        boolean grab(float mx, float my) {
            if (max <= 0 || !inside(mx, my, x + width - 9, y, 14, height)) return false;
            dragging = true;
            grab = my >= thumbY() && my <= thumbY() + thumb ? my - thumbY() : thumb / 2;
            drag(my);
            return true;
        }

        void drag(float my) {
            if (dragging) offset.snap(Math.clamp((my - y - grab) * max / (height - thumb), 0, max));
        }

        void release() {
            if (dragging) offset.set(Math.round(offset.value() / step) * step);
            dragging = false;
        }
    }

    private ProfileWidgets() {}
}
