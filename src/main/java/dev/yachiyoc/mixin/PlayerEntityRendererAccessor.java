package dev.yachiyoc.mixin;

import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(PlayerEntityRenderer.class)
public interface PlayerEntityRendererAccessor {
    @Invoker("setupTransforms")
    void yachiyoc$setupTransforms(PlayerEntityRenderState state, MatrixStack matrices, float bodyYaw, float scale);
}
