package dev.yachiyoc.ui;

import dev.yachiyoc.mixin.SuggestionWindowAccessor;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatInputSuggestor;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.List;

/** Native selection and completion, with hit testing for Yachiyo's eight 16-pixel rows. */
public final class CommandSuggestionPanel {
    private static final int ROW = 16;
    private final ChatInputSuggestor.SuggestionWindow window;
    private final SuggestionWindowAccessor state;
    private final List<Text> labels;
    private final int shown;
    private int x, y, first, lastSelection = -1;
    private int lastMouseX = Integer.MIN_VALUE, lastMouseY;
    private float width;

    public CommandSuggestionPanel(ChatInputSuggestor.SuggestionWindow window) {
        this.window = window;
        state = (SuggestionWindowAccessor) window;
        labels = state.yachiyoc$suggestions().stream().<Text>map(s -> Text.literal(s.getText())).toList();
        shown = Math.min(labels.size(), 8);
    }

    public void render(DrawContext context, TextFieldWidget field, int mouseX, int mouseY) {
        int selected = state.yachiyoc$selection();
        if (selected != lastSelection) {
            first = Math.clamp(selected - shown / 2, 0, labels.size() - shown);
        }
        int height = shown * ROW + 8;
        x = field.getX();
        y = Math.max(4, field.getY() - height - 4);
        width = 120;
        for (int i = 0; i < shown; i++) {
            width = Math.max(width, Text2D.width(labels.get(first + i)) + 24);
        }
        width = Math.min(width, Math.min(300, context.getScaledWindowWidth() - x - 4));

        // A stationary pointer must not override keyboard selection.
        if (lastMouseX != Integer.MIN_VALUE && (mouseX != lastMouseX || mouseY != lastMouseY)) {
            int hovered = rowAt(mouseX, mouseY);
            if (hovered >= 0 && hovered != selected) {
                selected = hovered;
                window.select(selected);
            }
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        lastSelection = selected;

        Render2D.roundedBox(context, x, y, width, height, 6.0F, Theme.WINDOW_BORDER, Theme.WINDOW);
        for (int i = 0; i < shown; i++) {
            boolean active = first + i == selected;
            if (active) {
                Render2D.roundedRect(context, x + 3, y + 2 + i * ROW, width - 6, ROW, 3,
                        Render2D.withAlpha(Theme.ACCENT, 0.18F));
            }
            Text2D.draw(context, Text2D.trim(labels.get(first + i), (int) width - 16),
                    x + 8, y + 4 + i * ROW, active ? Theme.ACCENT : Theme.TEXT_DIM, false);
        }
    }

    private int rowAt(double mouseX, double mouseY) {
        double dy = mouseY - y - 4;
        if (mouseX < x || mouseX >= x + width || dy < 0 || dy >= ROW * shown) return -1;
        return first + (int) dy / ROW;
    }

    public boolean click(Click click) {
        int row = rowAt(click.x(), click.y());
        if (row < 0 || click.button() != 0) return false;
        window.select(row);
        window.complete();
        return true;
    }

    public boolean scroll(double mouseX, double mouseY, double amount) {
        if (rowAt(mouseX, mouseY) < 0) return false;
        first = Math.clamp(first - (int) Math.signum(amount), 0, labels.size() - shown);
        return true;
    }
}
