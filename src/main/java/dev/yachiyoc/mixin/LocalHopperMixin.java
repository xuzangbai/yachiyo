package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.block.BlockState;
import net.minecraft.block.HopperBlock;
import net.minecraft.block.entity.Hopper;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;

@Mixin(HopperBlockEntity.class)
abstract class LocalHopperMixin {
    @ModifyExpressionValue(method = "insertAndExtract", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isClient()Z"))
    private static boolean yachiyoc$tick(boolean client, World world) {
        return client && !FakeAdmin.tickingHopper(world);
    }
    @ModifyReturnValue(method = "getEntityInventoryAt", at = @At("RETURN"))
    private static Inventory yachiyoc$localVehicle(Inventory inventory, World world) {
        var s = FakeAdmin.local();
        return s != null && s.world == world && inventory instanceof Entity entity && !s.isSimulated(entity) ? null : inventory;
    }
    @ModifyReturnValue(method = "getInputItemEntities", at = @At("RETURN"))
    private static List<ItemEntity> yachiyoc$localDrops(List<ItemEntity> items, World world, Hopper hopper) {
        var s = FakeAdmin.local();
        return s != null && FakeAdmin.tickingHopper(world)
                ? items.stream().map(s::hopperPickup).filter(item -> !item.isRemoved()).toList() : items;
    }
    @ModifyReturnValue(method = "insertAndExtract", at = @At("RETURN"))
    private static boolean yachiyoc$transfer(boolean moved, World world, BlockPos pos, BlockState state) {
        if (moved && FakeAdmin.tickingHopper(world)) {
            var s = FakeAdmin.local();
            s.changed(pos);
            s.changed(pos.up());
            s.changed(pos.offset(state.get(HopperBlock.FACING)));
        }
        return moved;
    }
}
