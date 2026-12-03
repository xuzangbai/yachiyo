package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.yachiyoc.module.impl.render.PlaceEcho;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ClientPlayerInteractionManager.class)
abstract class RenderActionMixin {
    @WrapMethod(method = "interactBlock")
    private ActionResult yachiyoc$placementEcho(ClientPlayerEntity player, Hand hand, BlockHitResult hit,
                                                 Operation<ActionResult> original) {
        var echo = RenderModule.active("place_echo", PlaceEcho.class);
        var world = MinecraftClient.getInstance().world;
        if (echo == null || world == null || !(player.getStackInHand(hand).getItem() instanceof BlockItem)) {
            return original.call(player, hand, hit);
        }
        var pos = new ItemPlacementContext(player, hand, player.getStackInHand(hand), hit).getBlockPos();
        var before = world.getBlockState(pos);
        var result = original.call(player, hand, hit);
        if (result.isAccepted()) echo.attempt(pos, before);
        return result;
    }
}
