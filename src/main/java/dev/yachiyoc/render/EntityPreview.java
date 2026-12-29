package dev.yachiyoc.render;

import dev.yachiyoc.render.v1_21_11.PreviewModels;
import dev.yachiyoc.ui.render.Render2D;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.EntityType;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * 每个预览窗口持有一个实例。传入 GUI 绝对坐标和角度（度），返回同一帧的正交投影供编辑器叠加标注。
 * 正面为零度，正 yaw 朝屏幕右转，正 pitch 朝下转。zoom=1 适配窗口，放大后逐渐聚焦眼睛。
 */
public final class EntityPreview {
    private final PreviewModels models = new PreviewModels();

    public View draw(DrawContext ctx, EntityType<?> type, int x, int y, int width, int height,
                     float yaw, float pitch, float zoom) {
        var model = models.prepare(type);
        var view = frame(model, x, y, width, height, yaw, pitch, zoom);
        if (width <= 0 || height <= 0) return view;
        if (model.visible()) {
            model.submit(ctx, view.scale(), view.translation(), view.rotation(), view.camera(), x, y, width, height);
        } else {
            Render2D.scissor(ctx, x, y, width, height);
            try {
                drawBounds(ctx, view);
            } finally {
                Render2D.unscissor(ctx);
            }
        }
        return view;
    }

    static View frame(PreviewModels.Model model, int x, int y, int width, int height,
                      float yaw, float pitch, float zoom) {
        var camera = new Quaternionf().rotationX((float) Math.toRadians(-pitch)).rotateY((float) Math.toRadians(yaw));
        var rotation = new Quaternionf().rotationZ((float) Math.PI).mul(camera);
        var bounds = model.framing();
        float fit = 0.78F * Math.min(width / bounds.width(), height / bounds.height());
        zoom = Math.max(0.01F, zoom);
        var anchor = model.eyeTransform();
        var focus = anchor.getTranslation(new Vector3f()).lerp(new Vector3f(0, bounds.centerY(), 0),
                1 / Math.max(1, zoom * zoom));
        return new View(model.width(), model.height(), model.eyeHeight(), model.visible(),
                x + width * 0.5F, y + height * 0.5F, focus, fit * zoom, rotation, camera, anchor);
    }

    /** width、height、eyeHeight 为实体的物理尺寸，scale 是每格对应的 GUI 像素数。 */
    public record View(float width, float height, float eyeHeight, boolean visible,
                       float centerX, float centerY, Vector3fc focus, float scale, Quaternionfc rotation,
                       Quaternionfc camera, Matrix4fc anchor) {
        // 原版的 GUI 实体先旋转再平移，平移量也要跟着镜头转。
        Vector3f translation() {
            return rotation.transform(new Vector3f(focus).negate());
        }

        /** 原点为眼睛中心，单位为格，x 朝实体自身右侧，y 朝上，z 朝前。 */
        public Vector2f project(double x, double y, double z) {
            var v = anchor.transformPosition((float) x, (float) y, (float) z, new Vector3f());
            rotation.transform(v.sub(focus));
            return new Vector2f(centerX + v.x * scale, centerY + v.y * scale);
        }
    }

    /** 原版的标记、交互实体和区域效果云没有模型，仍然提供可旋转的定位参考。 */
    private static void drawBounds(DrawContext ctx, View view) {
        float radius = view.width() > 0 ? view.width() / 2 : 0.25F;
        float bottom = view.height() > 0 ? -view.eyeHeight() : -radius;
        float top = view.height() > 0 ? bottom + view.height() : radius;
        var corners = new Vector2f[8];
        for (int i = 0; i < corners.length; i++) {
            corners[i] = view.project((i & 1) == 0 ? -radius : radius,
                    (i & 2) == 0 ? bottom : top, (i & 4) == 0 ? -radius : radius);
            for (int bit = 1; bit <= 4; bit <<= 1) {
                if ((i & bit) == 0) continue;
                var a = corners[i ^ bit];
                var b = corners[i];
                Render2D.line(ctx, a.x, a.y, b.x, b.y, 1F, 0xA899BBD6);
            }
        }
    }
}
