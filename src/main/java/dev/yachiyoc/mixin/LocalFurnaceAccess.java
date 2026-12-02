package dev.yachiyoc.mixin;

import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.screen.PropertyDelegate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractFurnaceBlockEntity.class)
public interface LocalFurnaceAccess {
    @Accessor("propertyDelegate") PropertyDelegate yachiyoc$progress();
}
