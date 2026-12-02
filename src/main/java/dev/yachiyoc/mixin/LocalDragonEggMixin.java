package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.DragonEggBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(DragonEggBlock.class)
abstract class LocalDragonEggMixin {
    @WrapOperation(method = "teleport", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/border/WorldBorder;contains(Lnet/minecraft/util/math/BlockPos;)Z"))
    private boolean yachiyoc$destination(WorldBorder border, BlockPos target, Operation<Boolean> original,
            BlockState state, World world, BlockPos source, @Share("destination") LocalRef<BlockPos> destination) {
        var s = FakeAdmin.local();
        if (s != null && s.world == world) {
            if (!s.loaded(target)) return false;
            destination.set(target);
        }
        return original.call(border,target);
    }
    @WrapOperation(method = "teleport", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isClient()Z"))
    private boolean yachiyoc$moveEgg(World world, Operation<Boolean> original, BlockState state, World ignored, BlockPos source,
                                     @Share("destination") LocalRef<BlockPos> destination) {
        if (destination.get() != null && world.setBlockState(destination.get(),state,Block.NOTIFY_ALL))
            world.removeBlock(source,false);
        return original.call(world);
    }
}
