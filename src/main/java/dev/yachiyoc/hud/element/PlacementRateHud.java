package dev.yachiyoc.hud.element;

import dev.yachiyoc.hud.HudEditorScreen;
import dev.yachiyoc.hud.HudElement;
import dev.yachiyoc.mixin.ClientWorldAccessor;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Language;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;

public final class PlacementRateHud extends HudElement {
    private static final String OWNER = "hud.placement_rate";
    private final PlacementCounter counter = new PlacementCounter();
    private final DoubleSetting window = add(new DoubleSetting(OWNER, "window", 1, 1, PlacementCounter.MAX_SECONDS, 1));
    private final BoolSetting confirmed = add(new BoolSetting(OWNER, "confirmed", false, counter::reset));
    private final BoolSetting hideZero = add(new BoolSetting(OWNER, "hide_zero", false));
    private final BoolSetting icon = add(new BoolSetting(OWNER, "icon", true));
    private final DoubleSetting scale = add(new DoubleSetting(OWNER, "scale", 1, 0.5, 3, 0.1));
    private final ColorSetting textColor = add(new ColorSetting(OWNER, "text_color", 0xFFF3F5F8));
    private final BoolSetting background = add(new BoolSetting(OWNER, "background", true));
    private final ColorSetting backgroundColor = add(new ColorSetting(OWNER, "background_color", 0xCC10141C));

    private final Text unit = Text.translatable("hud.yachiyoc.placement_rate.unit");
    private Text number;
    private int tenths = -1;
    private int fontRevision, fontHeight, numberWidth, unitWidth;
    private int unitX, rowHeight;
    private Language language;

    public PlacementRateHud() {
        super("placement_rate");
        window.description(() -> Text.translatable(window.translationKey() + ".description"));
        confirmed.description(() -> Text.translatable(confirmed.translationKey() + ".description"));
        backgroundColor.visibleWhen(background::get);
    }

    public void placed(ClientWorld world, BlockPos pos) {
        long now = Util.getMeasuringTimeMs();
        if (!confirmed.get()) {
            counter.placed(world, pos, now);
            return;
        }
        var updates = ((ClientWorldAccessor) world).yachiyoc$getPendingUpdateManager();
        if (updates.hasPendingSequence()) {
            counter.predict(world, updates.getSequence(), pos, now);
        }
    }

    public void acknowledge(int sequence) {
        if (confirmed.get()) {
            counter.acknowledge(MinecraftClient.getInstance().world, sequence, Util.getMeasuringTimeMs());
        }
    }

    @Override
    public void layout() {
        var client = MinecraftClient.getInstance();
        // Saved HUDs are constructed before the client's text renderer is ready.
        if (client == null || client.textRenderer == null) return;
        int seconds = window.get().intValue();
        int rate = counter.tenthsPerSecond(client.world, Util.getMeasuringTimeMs(), seconds);
        if (language != Language.getInstance() || fontRevision != Text2D.fontRevision()) {
            language = Language.getInstance();
            fontRevision = Text2D.fontRevision();
            fontHeight = Text2D.height();
            unitWidth = Text2D.width(unit);
            tenths = -1;
        }
        if (rate != tenths) {
            tenths = rate;
            number = Text.literal(rate % 10 == 0 ? Integer.toString(rate / 10) : rate / 10 + "." + rate % 10);
            numberWidth = Text2D.width(number);
        }
        // Reserve two digits so the panel and unit stay steady as the count moves through ten.
        unitX = (showIcon() ? 22 : 6) + Math.max(seconds == 1 ? 12 : 16, numberWidth) + 4;
        rowHeight = Math.max(showIcon() ? 22 : 18, fontHeight + 8);
        float s = scale.get().floatValue();
        width = (unitX + unitWidth + 6) * s;
        height = rowHeight * s;
    }

    private boolean showIcon() {
        return icon.get() && !counter.lastIcon().isEmpty();
    }

    @Override
    public void render(DrawContext context) {
        if (hideZero.get() && tenths == 0 && !(MinecraftClient.getInstance().currentScreen instanceof HudEditorScreen)) {
            return;
        }
        float s = scale.get().floatValue();
        if (background.get()) {
            Render2D.roundedRect(context, x, y, width, height, 6 * s, backgroundColor.argb());
        }
        Render2D.pushScaledOrigin(context, x, y, s);
        if (showIcon()) Render2D.item(context, counter.lastIcon(), 4, (rowHeight - 16) / 2);
        int textY = (rowHeight - fontHeight + 1) / 2;
        Text2D.draw(context, number, unitX - 4 - numberWidth, textY, textColor.argb(), !background.get());
        Text2D.draw(context, unit, unitX, textY, Render2D.withAlpha(textColor.argb(), 0.8F), !background.get());
        Render2D.popScale(context);
    }
}
