package dev.yachiyoc.mixin;

import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LivingEntity.class)
public interface LivingEntityMovementAccessor {
    @Invoker("getMovementSpeed")
    float yachiyoc$movementSpeed(float slipperiness);
}
