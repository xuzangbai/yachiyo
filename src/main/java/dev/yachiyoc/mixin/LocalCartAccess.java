package dev.yachiyoc.mixin;

import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractMinecartEntity.class)
public interface LocalCartAccess {
    @Invoker("applySlowdown") Vec3d yachiyoc$applySlowdown(Vec3d movement);
}
