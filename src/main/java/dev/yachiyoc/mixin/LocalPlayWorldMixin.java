package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.tools.FakeAdmin;
import dev.yachiyoc.module.impl.tools.LocalPairs;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientWorld.class)
abstract class LocalPlayWorldMixin {
    @Inject(method = "setBlockState", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$record(BlockPos pos, BlockState state, int flags, int depth, CallbackInfoReturnable<Boolean> ci,
                                @Share("pairedState") LocalRef<BlockState> paired) {
        var session = FakeAdmin.local();
        if (session == null || session.world != (Object)this || session.changes.isRestoring()) return;
        if (!session.loaded(pos)) ci.setReturnValue(false);
        else {
            var previous = session.world.getBlockState(pos);
            if (previous != state) {
                if (LocalPairs.paired(previous)) paired.set(previous);
                session.changes.remember(pos);
                session.replacing(pos,previous,state);
            }
        }
    }

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void yachiyoc$neighbors(BlockPos pos, BlockState state, int flags, int depth, CallbackInfoReturnable<Boolean> ci,
                                   @Share("pairedState") LocalRef<BlockState> paired) {
        var s = FakeAdmin.local();
        if (s != null && s.world == (Object)this && !s.changes.isRestoring() && ci.getReturnValueZ()) {
            LocalPairs.changed(s,pos,paired.get(),s.world.getBlockState(pos));
            s.changed(pos);
            if (state.getBlock() instanceof net.minecraft.block.AbstractFireBlock
                    && (s.world.getRegistryKey() == net.minecraft.world.World.OVERWORLD || s.world.getRegistryKey() == net.minecraft.world.World.NETHER)) {
                net.minecraft.world.dimension.NetherPortal.getNewPortal(s.world,pos,net.minecraft.util.math.Direction.Axis.X)
                        .ifPresent(portal -> portal.createPortal(s.world));
            }
        }
    }

    @Inject(method = "handleBlockUpdate", at = @At("HEAD"))
    private void yachiyoc$authoritative(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        var session = FakeAdmin.session((ClientWorld)(Object)this);
        if (session != null) session.changes.serverBlock(pos);
    }
    @Inject(method = "handleBlockUpdate", at = @At("RETURN"))
    private void yachiyoc$realNeighbors(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        var session = FakeAdmin.session((ClientWorld)(Object)this);
        if (session != null) session.serverChanged(pos);
    }
}
