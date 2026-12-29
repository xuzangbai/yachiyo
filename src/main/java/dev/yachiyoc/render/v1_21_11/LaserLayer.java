package dev.yachiyoc.render.v1_21_11;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.yachiyoc.render.LaserPreset;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderSetup;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/** One camera-facing strip and up to two flares. The preview uses the same dimensions and clock. */
public final class LaserLayer {
    private static final float RADIUS = 6; // Maximum halo extent, in beam widths
    static final RenderLayer WORLD = RenderLayer.of("yachiyoc:laser",
            RenderSetup.builder(pipeline("laser_world", DepthTestFunction.LEQUAL_DEPTH_TEST)).build());
    private static final RenderPipeline PREVIEW = pipeline("laser_preview", DepthTestFunction.NO_DEPTH_TEST);

    private LaserLayer() { }

    private static RenderPipeline pipeline(String name, DepthTestFunction depth) {
        var shader = Identifier.of("yachiyoc", "core/laser");
        return RenderPipelines.register(RenderPipeline.builder(RenderPipelines.POSITION_COLOR_SNIPPET)
                .withLocation(Identifier.of("yachiyoc", "pipeline/" + name))
                .withVertexShader(shader).withFragmentShader(shader)
                .withVertexFormat(VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL, VertexFormat.DrawMode.QUADS)
                .withDepthTestFunction(depth).withDepthWrite(false).withCull(false)
                .withBlend(BlendFunction.TRANSLUCENT).build());
    }

    static void draw(VertexConsumer sink, Matrix4f matrix, Camera camera, Vec3d start, Vec3d end,
                     float near, float far, int color, LaserPreset.Frame frame, int seed,
                     boolean firstPerson, boolean impact) {
        Vec3d a = start.subtract(camera.getCameraPos()), b = end.subtract(camera.getCameraPos());
        Vec3d delta = b.subtract(a);
        var beam = new Beam(sink, color, frame, seed, (float) delta.length());
        Vec3d side = a.crossProduct(delta);
        if (side.lengthSquared() > 1e-12) {
            beam.strip(matrix, a, b, side.normalize(), near, far, firstPerson);
        }
        if (!firstPerson) beam.flare(billboard(a, camera), near);
        if (impact) beam.flare(billboard(b, camera), far);
    }

    private static Matrix4f billboard(Vec3d pos, Camera camera) {
        return new Matrix4f().translation((float) pos.x, (float) pos.y, (float) pos.z).rotate(camera.getRotation());
    }

    /** Coordinates are absolute GUI pixels inside the editor's scissored stage. */
    public record Preview(float x, float y, float endX, float endY, float width, float length, int color,
                          LaserPreset.Frame frame, int seed, ScreenRect scissorArea) implements SimpleGuiElementRenderState {
        @Override public ScreenRect bounds() { return scissorArea; }
        @Override public RenderPipeline pipeline() { return PREVIEW; }
        @Override public TextureSetup textureSetup() { return TextureSetup.empty(); }

        @Override public void setupVertices(VertexConsumer sink) {
            var beam = new Beam(sink, color, frame, seed, length);
            var matrix = new Matrix4f().translation(x, y, 0);
            Vec3d delta = new Vec3d(endX - x, endY - y, 0);
            if (delta.lengthSquared() > 1e-6) {
                beam.strip(matrix, Vec3d.ZERO, delta, new Vec3d(-delta.y, delta.x, 0).normalize(), width, width, false);
            }
            beam.flare(matrix, width);
        }
    }

    private record Beam(VertexConsumer sink, int color, LaserPreset.Frame frame, int seed, float length) {
        void strip(Matrix4f matrix, Vec3d a, Vec3d b, Vec3d side, float near, float far, boolean firstPerson) {
            Vec3d left = side.multiply(near * RADIUS), right = side.multiply(far * RADIUS);
            float kind = firstPerson ? 1 : 0;
            // Interpolate signed distance and radius separately so a tapered strip has no diagonal seam.
            float ratio = near / far;
            vertex(matrix, a.add(left), 0, RADIUS * ratio, kind, ratio);
            vertex(matrix, a.subtract(left), 0, -RADIUS * ratio, kind, ratio);
            vertex(matrix, b.subtract(right), length, -RADIUS, kind, 1);
            vertex(matrix, b.add(right), length, RADIUS, kind, 1);
        }

        void flare(Matrix4f matrix, float width) {
            float r = RADIUS * width;
            vertex(matrix, new Vec3d(-r, -r, 0), -RADIUS, -RADIUS, -1, 1);
            vertex(matrix, new Vec3d(-r, r, 0), -RADIUS, RADIUS, -1, 1);
            vertex(matrix, new Vec3d(r, r, 0), RADIUS, RADIUS, -1, 1);
            vertex(matrix, new Vec3d(r, -r, 0), RADIUS, -RADIUS, -1, 1);
        }

        // UV0 = local coordinates, UV1 = style and milliseconds, UV2 = length and random seed.
        // Normal is normalized signed byte data. Its components encode glow, primitive kind and taper.
        private void vertex(Matrix4f matrix, Vec3d p, float u, float v, float kind, float ratio) {
            sink.vertex(matrix, (float) p.x, (float) p.y, (float) p.z)
                    .color(color).texture(u, v).overlay(frame.preset().shaderId, frame.timeMillis())
                    .light(Math.round(length * 200), seed & 32767).normal(frame.glow(), kind, ratio);
        }
    }
}
