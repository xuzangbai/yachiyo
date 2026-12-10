package dev.yachiyoc.mixin;

import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.OptionalInt;

@Mixin(FireworkRocketEntity.class)
public interface LocalFireworkAccess {
    @Accessor("life") int yachiyoc$life();
    @Accessor("lifeTime") int yachiyoc$lifetime();
    @Accessor("SHOOTER_ENTITY_ID")
    static TrackedData<OptionalInt> yachiyoc$shooterEntityId() { throw new AssertionError(); }
}
