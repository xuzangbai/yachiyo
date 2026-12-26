package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.yachiyoc.hud.HudManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
abstract class BlockPlacementMixin {
    // The successful return has the final position, even when scaffolding redirects the click.
    @Inject(method = "place(Lnet/minecraft/item/ItemPlacementContext;)Lnet/minecraft/util/ActionResult;", at = @At("TAIL"))
    private void yachiyoc$placed(ItemPlacementContext context, CallbackInfoReturnable<ActionResult> result,
                                 @Local BlockPos pos) {
        if (!result.getReturnValue().isAccepted() || !(context.getWorld() instanceof ClientWorld world)) return;
        var client = MinecraftClient.getInstance();
        if (client.isOnThread() && client.world == world && client.player != null && client.player == context.getPlayer()) {
            HudManager.onBlockPlaced(world, pos);
        }
    }
}
