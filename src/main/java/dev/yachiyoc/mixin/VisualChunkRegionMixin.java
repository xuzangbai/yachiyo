package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.XRay;
import dev.yachiyoc.module.impl.render.NoRender;
import net.minecraft.block.BlockState;
import net.minecraft.client.render.chunk.ChunkRendererRegion;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkRendererRegion.class)
abstract class VisualChunkRegionMixin {
    @Inject(method = "getBlockState", at = @At("RETURN"), cancellable = true)
    private void yachiyoc$filterRenderedState(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
        BlockState vanilla = cir.getReturnValue();
        BlockState filtered = XRay.renderState(NoRender.renderState(vanilla));
        if (filtered != vanilla) cir.setReturnValue(filtered);
    }
}
