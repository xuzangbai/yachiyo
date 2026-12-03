package dev.yachiyoc.render.v1_21_11;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderSetup;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;

public final class ModelLayers {
    private static final RenderLayer VISIBLE = layer("chams", DepthTestFunction.LEQUAL_DEPTH_TEST);
    private static final RenderLayer THROUGH_WALLS = layer("chams_through_walls", DepthTestFunction.NO_DEPTH_TEST);

    private ModelLayers() { }

    public static RenderLayer chams(boolean throughWalls) {
        return throughWalls ? THROUGH_WALLS : VISIBLE;
    }

    private static RenderLayer layer(String name, DepthTestFunction depth) {
        var pipeline = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.POSITION_COLOR_SNIPPET)
                .withLocation(Identifier.of("yachiyoc", "pipeline/" + name))
                .withVertexShader(Identifier.of("yachiyoc", "core/chams"))
                .withFragmentShader(Identifier.of("yachiyoc", "core/chams"))
                .withVertexFormat(VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL, VertexFormat.DrawMode.QUADS)
                .withBlend(BlendFunction.TRANSLUCENT).withDepthTestFunction(depth)
                .withCull(true).withDepthWrite(false).build());
        return RenderLayer.of("yachiyoc:" + name, RenderSetup.builder(pipeline).translucent().build());
    }
}
