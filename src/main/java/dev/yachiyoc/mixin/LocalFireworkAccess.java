package dev.yachiyoc.mixin;

import net.minecraft.entity.projectile.FireworkRocketEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(FireworkRocketEntity.class)
public interface LocalFireworkAccess {
    @Accessor("life") int yachiyoc$life();
    @Accessor("lifeTime") int yachiyoc$lifetime();
}
