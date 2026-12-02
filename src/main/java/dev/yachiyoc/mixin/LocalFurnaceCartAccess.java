package dev.yachiyoc.mixin;

import net.minecraft.entity.vehicle.FurnaceMinecartEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(FurnaceMinecartEntity.class)
public interface LocalFurnaceCartAccess {
    @Accessor("fuel") int yachiyoc$fuel();
    @Accessor("fuel") void yachiyoc$setFuel(int ticks);
    @Invoker("setLit") void yachiyoc$setLit(boolean lit);
}
