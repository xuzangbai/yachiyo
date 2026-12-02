package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.TrappedChestBlockEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TrappedChestBlockEntity.class)
abstract class LocalTrappedChestMixin {
    @Inject(method = "onViewerCountUpdate", at = @At("RETURN"))
    private void yachiyoc$power(World world, BlockPos pos, BlockState state, int before, int after, CallbackInfo ci) {
        var s = FakeAdmin.local();
        if (s != null && s.world == world && before != after) s.changed(pos);
    }
}
