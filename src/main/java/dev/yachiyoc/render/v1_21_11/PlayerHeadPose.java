package dev.yachiyoc.render.v1_21_11;

import dev.yachiyoc.mixin.PlayerEntityRendererAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.Dilation;
import net.minecraft.client.model.TexturedModelData;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/** 玩家眼睛跟随渲染模型的头部骨骼，局部坐标以格为单位，依次朝自身右、上、前。 */
public record PlayerHeadPose(Vec3d base, Matrix4f transform) {
    private static final float MODEL_SCALE = 15 / 16F;
    private static final float EYE_ABOVE_PIVOT = 3.5F / 16;

    // 普通和纤细皮肤共用相同的头部。独立模型只在渲染线程复用，避免改动原版渲染队列。
    private static final class Scratch {
        static final PlayerEntityModel MODEL = new PlayerEntityModel(TexturedModelData.of(
                PlayerEntityModel.getTexturedModelData(Dilation.NONE, false), 64, 64).createModel(), false);
        static final MatrixStack MATRICES = new MatrixStack();
    }

    public static PlayerHeadPose world(MinecraftClient client, PlayerEntity player, float tick) {
        if (!(player instanceof AbstractClientPlayerEntity avatar)) return null;
        var dispatcher = client.getEntityRenderDispatcher();
        if (dispatcher.camera == null) return null;
        var renderer = dispatcher.getPlayerRenderer(avatar);
        if (renderer == null) return null;
        // 只更新模型快照，省去 getAndUpdateRenderState 对地面阴影的额外采样。
        var state = renderer.createRenderState();
        renderer.updateRenderState(avatar, state, tick);
        Vec3d base = new Vec3d(state.x, state.y, state.z).add(renderer.getPositionOffset(state));
        Matrix4f transform = headTransform(state, renderer);
        return transform == null ? null : new PlayerHeadPose(base, transform);
    }

    /** PreviewModels 已将玩家设置为正面站姿，无需世界渲染器或相机。 */
    public static Matrix4f preview(EntityRenderState state) {
        return state instanceof PlayerEntityRenderState player ? headTransform(player, null) : null;
    }

    private static Matrix4f headTransform(PlayerEntityRenderState state, PlayerEntityRenderer<?> renderer) {
        var matrices = Scratch.MATRICES;
        matrices.loadIdentity();
        float scale = state.baseScale;
        if (state.isInPose(EntityPose.SLEEPING) && state.sleepingDirection != null) {
            float offset = (1.501F + EYE_ABOVE_PIVOT) * MODEL_SCALE * scale - .1F;
            matrices.translate(-state.sleepingDirection.getOffsetX() * offset, 0,
                    -state.sleepingDirection.getOffsetZ() * offset);
        }
        matrices.scale(scale, scale, scale);
        if (renderer != null) {
            // 原版处理身体转向、滑翔倾角、游泳过渡和激流旋转。
            ((PlayerEntityRendererAccessor) renderer).yachiyoc$setupTransforms(state, matrices, state.bodyYaw, scale);
        } else {
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180 - state.bodyYaw));
        }
        matrices.scale(-MODEL_SCALE, -MODEL_SCALE, MODEL_SCALE);
        matrices.translate(0, -1.501F, 0);
        var model = Scratch.MODEL;
        model.setAngles(state);
        model.getRootPart().applyTransform(matrices);
        model.head.applyTransform(matrices);
        // 眼睛中心在头部转轴上方 3.5 像素，抵消皮肤缩放后再应用编辑器的方块偏移。
        var result = new Matrix4f(matrices.peek().getPositionMatrix())
                .translate(0, -EYE_ABOVE_PIVOT, 0).scale(-1 / MODEL_SCALE);
        return result.isFinite() ? result : null;
    }
}
