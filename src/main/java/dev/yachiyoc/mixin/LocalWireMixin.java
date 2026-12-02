package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.block.BlockState;
import net.minecraft.block.RedstoneWireBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RedstoneWireBlock.class)
abstract class LocalWireMixin {
    @Inject(method = {"getWeakRedstonePower","getStrongRedstonePower"}, at = @At("HEAD"), cancellable = true)
    private void yachiyoc$excludeDust(BlockState state, BlockView view, BlockPos pos, Direction direction, CallbackInfoReturnable<Integer> ci) {
        var s = FakeAdmin.local();
        if (s != null && s.world == view && s.measuringExternalPower) ci.setReturnValue(0);
    }
}
