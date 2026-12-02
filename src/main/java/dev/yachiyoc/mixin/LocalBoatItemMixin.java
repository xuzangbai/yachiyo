package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BoatItem;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BoatItem.class)
abstract class LocalBoatItemMixin {
    @WrapOperation(method = "use", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getOtherEntities(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/Box;Ljava/util/function/Predicate;)Ljava/util/List;"))
    private java.util.List<Entity> yachiyoc$ignoreBody(World world, Entity player, net.minecraft.util.math.Box box,
            java.util.function.Predicate<? super Entity> filter, Operation<java.util.List<Entity>> original) {
        var s = FakeAdmin.local();
        if (s != null && s.actor == player) return original.call(world,player,box,
                (java.util.function.Predicate<Entity>)(entity -> !FakeAdmin.isBody(entity) && filter.test(entity)));
        return original.call(world,player,box,filter);
    }
    @ModifyExpressionValue(method = "use", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isClient()Z"))
    private boolean yachiyoc$place(boolean client, World world, PlayerEntity player) {
        var s = FakeAdmin.local();
        return client && (s == null || player != s.actor || world != s.world);
    }
    @WrapOperation(method = "use", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;spawnEntity(Lnet/minecraft/entity/Entity;)Z"))
    private boolean yachiyoc$spawn(World world, Entity entity, Operation<Boolean> original) {
        var s = FakeAdmin.local();
        if (s != null && world == s.world) { s.spawnLocal(entity); return true; }
        return original.call(world,entity);
    }
}
