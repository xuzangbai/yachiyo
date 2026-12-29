package dev.yachiyoc.render.v1_21_11;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.entity.DragonEntityModel;
import net.minecraft.client.render.entity.state.EnderDragonEntityRenderState;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/** 龙的眼睛跟随整条脖子的动画。世界坐标单独保留双精度，矩阵只处理模型内的偏移。 */
public record DragonHeadPose(Vec3d base, Matrix4f transform) {
    // 仅在渲染线程首次遇到龙时建模，避免修改渲染器正在使用的原版模型。
    private static final class Scratch {
        static final DragonEntityModel MODEL = new DragonEntityModel(DragonEntityModel.createTexturedModelData().createModel());
        static final MatrixStack MATRICES = new MatrixStack();
    }

    public static DragonHeadPose world(MinecraftClient client, EnderDragonEntity dragon, float tick) {
        var dispatcher = client.getEntityRenderDispatcher();
        if (dispatcher.camera == null) return null;
        var renderer = dispatcher.getRenderer(dragon);
        if (renderer == null) return null;
        var state = renderer.getAndUpdateRenderState(dragon, tick);
        var matrix = preview(state);
        return matrix == null ? null : new DragonHeadPose(new Vec3d(state.x, state.y, state.z), matrix);
    }

    /** 把眼高处的右、上、前三轴变换到实体渲染坐标。非龙模型继续使用常规眼高。 */
    public static Matrix4f preview(EntityRenderState state) {
        if (!(state instanceof EnderDragonEntityRenderState dragon)) return null;
        // 与 EnderDragonEntityRenderer 的根变换一致，转身和俯冲都由历史帧决定。
        float yaw = dragon.getLerpedFrame(7).yRot();
        float rise = (float) (dragon.getLerpedFrame(5).y() - dragon.getLerpedFrame(10).y());
        var matrices = Scratch.MATRICES;
        matrices.loadIdentity();
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-yaw));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(rise * 10));
        matrices.translate(0, 0, 1);
        matrices.scale(-1, -1, 1);
        matrices.translate(0, -1.501F, 0);
        var model = Scratch.MODEL;
        model.setAngles(dragon);
        var root = model.getRootPart();
        root.applyTransform(matrices);
        root.getChild("head").applyTransform(matrices);
        // 眼睛在头部原点上方 3 个模型像素，前表面的深度由用户的 Z 偏移控制。
        var transform = new Matrix4f(matrices.peek().getPositionMatrix())
                .translate(0, -3 / 16F, 0).scale(-1, -1, -1);
        return transform.isFinite() ? transform : null;
    }
}
