package dev.yachiyoc.render.v1_21_11;

import dev.yachiyoc.module.impl.render.HandView;
import dev.yachiyoc.net.ServerMovementState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

public final class HandViewRenderer {
    private HandViewRenderer() { }

    public static void applyServerRotation(HandView view, ClientPlayerEntity player, MatrixStack matrices) {
        if (view.serverRotations() && ServerMovementState.hasSnapshot(player)) {
            rotate(matrices, RotationAxis.POSITIVE_X, player.getPitch() - ServerMovementState.pitch());
            rotate(matrices, RotationAxis.POSITIVE_Y, MathHelper.wrapDegrees(player.getYaw() - ServerMovementState.yaw()));
        }
    }

    public static void applyTransform(MatrixStack matrices, HandView.Transform transform) {
        rotate(matrices, RotationAxis.POSITIVE_X, transform.rotationX().get().floatValue());
        rotate(matrices, RotationAxis.POSITIVE_Y, transform.rotationY().get().floatValue());
        rotate(matrices, RotationAxis.POSITIVE_Z, transform.rotationZ().get().floatValue());
        float scaleX = transform.scaleX().get().floatValue();
        float scaleY = transform.scaleY().get().floatValue();
        float scaleZ = transform.scaleZ().get().floatValue();
        if (scaleX != 1 || scaleY != 1 || scaleZ != 1) matrices.scale(scaleX, scaleY, scaleZ);
        matrices.translate(transform.positionX().get(), transform.positionY().get(), transform.positionZ().get());
    }

    private static void rotate(MatrixStack matrices, RotationAxis axis, float degrees) {
        if (degrees != 0) matrices.multiply(axis.rotationDegrees(degrees));
    }
}
