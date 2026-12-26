package dev.yachiyoc.ui.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import dev.yachiyoc.platform.FontManagerAccessor;
import dev.yachiyoc.platform.MinecraftClientAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.EffectGlyph;
import net.minecraft.client.font.FontManager;
import net.minecraft.client.font.FontStorage;
import net.minecraft.client.font.GlyphProvider;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.TextGuiElementRenderState;
import net.minecraft.text.StringVisitable;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

public final class Text2D {
    private static FontChoice currentFont = FontChoice.VANILLA;
    private static TextRenderer customRenderer;
    private static ExternalFontRenderer externalRenderer;
    private static int fontRevision;

    private Text2D() {
    }

    public static void setFont(FontChoice choice) {
        currentFont = choice == null ? FontChoice.VANILLA : choice;
        customRenderer = null;
        externalRenderer = null;
        fontRevision++;
    }

    public static void setExternalFont(java.nio.file.Path path) {
        currentFont = FontChoice.EXTERNAL;
        customRenderer = null;
        externalRenderer = ExternalFontRenderer.load(path, 9.5F);
        fontRevision++;
    }

    public static int fontRevision() {
        return fontRevision;
    }

    private static TextRenderer renderer() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (currentFont == FontChoice.VANILLA || currentFont == FontChoice.EXTERNAL) {
            return client.textRenderer;
        }
        if (customRenderer != null) {
            return customRenderer;
        }
        FontManager manager = ((MinecraftClientAccessor) client).yachiyoc$fontManager();
        FontStorage storage = ((FontManagerAccessor) manager).yachiyoc$getStorage(currentFont.fontId());
        if (storage == null) {
            return client.textRenderer;
        }
        customRenderer = new TextRenderer(new StorageGlyphs(storage));
        return customRenderer;
    }

    private static boolean external() {
        return currentFont == FontChoice.EXTERNAL && externalRenderer != null;
    }

    public static int width(Text text) {
        if (external()) {
            return externalRenderer.width(text.getString());
        }
        return renderer().getWidth(text);
    }

    public static int height() {
        if (external()) {
            return externalRenderer.height();
        }
        return renderer().fontHeight;
    }

    public static void draw(DrawContext ctx, Text text, float x, float y, int color, boolean shadow) {
        color = Render2D.applyOpacity(color);
        if ((color >>> 24) < 4) return;
        if (external()) {
            externalRenderer.draw(ctx, text, x, y, color, shadow);
            return;
        }
        ctx.drawText(renderer(), text, (int) x, (int) y, color, shadow);
    }

    public static void drawRight(DrawContext ctx, Text text, float rightX, float y, int color, boolean shadow) {
        draw(ctx, text, rightX - width(text), y, color, shadow);
    }

    public static void drawCentered(DrawContext ctx, Text text, float centerX, float y, int color, boolean shadow) {
        draw(ctx, text, centerX - width(text) / 2.0F, y, color, shadow);
    }

    public static void drawScaled(DrawContext ctx, Text text, float x, float y, float scale, int color, boolean shadow) {
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(x, y);
        ctx.getMatrices().scale(scale, scale);
        draw(ctx, text, 0, 0, color, shadow);
        ctx.getMatrices().popMatrix();
    }

    /**
     * A per-draw marker, carried through Minecraft's deferred glyph preparation.
     * Checking currentScreen instead would also change chat, HUD and popup text.
     */
    public static final class SmoothPose extends Matrix3x2f {
        // Vanilla intensity text multiplies both RGB and alpha by coverage. That
        // darkens thin strokes once bilinear sampling produces partial coverage.
        public static final RenderPipeline INTENSITY =
                RenderPipeline.builder(RenderPipelines.GUI_TEXT_SNIPPET)
                        .withLocation(Identifier.of("yachiyoc", "pipeline/moon_text"))
                        .withVertexShader("core/rendertype_text_intensity")
                        .withFragmentShader(Identifier.of("yachiyoc", "core/moon_text"))
                        .withSampler("Sampler0").withSampler("Sampler2").build();
        // Unihex (including vanilla Chinese) uses an RGBA atlas.
        public static final RenderPipeline RGBA =
                RenderPipeline.builder(RenderPipelines.GUI_TEXT_SNIPPET)
                        .withLocation(Identifier.of("yachiyoc", "pipeline/moon_text_rgba"))
                        .withVertexShader("core/rendertype_text")
                        .withFragmentShader(Identifier.of("yachiyoc", "core/moon_text"))
                        .withShaderDefine("MOON_RGBA")
                        .withSampler("Sampler0").withSampler("Sampler2").build();

        private SmoothPose(Matrix3x2fc pose) { super(pose); }
    }

    public static void drawSmoothScaled(DrawContext ctx, Text text, float x, float y, float scale, int color) {
        color = Render2D.applyOpacity(color);
        if ((color >>> 24) < 4) return;
        SmoothPose pose = new SmoothPose(ctx.getMatrices());
        pose.translate(x, y).scale(scale, scale);
        if (external()) {
            externalRenderer.drawSmooth(ctx, text, pose, color);
            return;
        }
        ctx.state.addText(new TextGuiElementRenderState(renderer(), text.asOrderedText(), pose,
                0, 0, color, 0, false, false, ctx.scissorStack.peekLast()));
    }

    public static Text trim(Text text, int maxWidth) {
        if (width(text) <= maxWidth) {
            return text;
        }
        if (external()) {
            return Text.literal(externalRenderer.trim(text.getString(), maxWidth));
        }
        StringVisitable trimmed = renderer().trimToWidth(text, maxWidth - 6);
        return Text.literal(trimmed.getString() + "…");
    }

    private record StorageGlyphs(FontStorage storage) implements TextRenderer.GlyphsProvider {
        @Override
        public GlyphProvider getGlyphs(StyleSpriteSource source) {
            return storage.getGlyphs(false);
        }

        @Override
        public EffectGlyph getRectangleGlyph() {
            return storage.getRectangleBakedGlyph();
        }
    }
}
