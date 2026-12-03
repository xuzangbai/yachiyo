package dev.yachiyoc.render.v1_21_11;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.yachiyoc.module.impl.render.WorldAtmosphere;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;

public final class SkyLayers {
    private static final RenderPipeline GRADIENT = pipeline("sky_gradient", false);
    private static final RenderPipeline STARS = pipeline("sky_stars", true);

    private SkyLayers() { }

    public static RenderPipeline style(WorldAtmosphere.Skybox.Style style, RenderPipeline vanilla) {
        return switch (style) {
            case TINT -> vanilla;
            case GRADIENT -> GRADIENT;
            case STARS -> STARS;
        };
    }

    private static RenderPipeline pipeline(String path, boolean stars) {
        var builder = RenderPipeline.builder(RenderPipelines.TRANSFORMS_PROJECTION_FOG_SNIPPET)
                .withLocation(Identifier.of("yachiyoc", "pipeline/" + path))
                .withVertexShader(Identifier.of("yachiyoc", "core/sky_gradient"))
                .withFragmentShader(Identifier.of("yachiyoc", "core/sky_gradient"))
                .withVertexFormat(VertexFormats.POSITION, VertexFormat.DrawMode.TRIANGLE_FAN)
                .withDepthWrite(false);
        if (stars) builder.withShaderDefine("CUSTOM_STARS");
        return RenderPipelines.register(builder.build());
    }
}
