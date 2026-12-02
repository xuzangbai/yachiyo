package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(World.class)
abstract class LocalWorldViewMixin {
    @ModifyReturnValue(method = "getTimeOfDay", at = @At("RETURN"))
    private long yachiyoc$localTime(long value) {
        var s = FakeAdmin.local();
        return s != null && s.world == (Object)this ? value + s.dayOffset : value;
    }
    @ModifyReturnValue(method = "getRainGradient", at = @At("RETURN"))
    private float yachiyoc$localRain(float value) {
        var s = FakeAdmin.local();
        return s != null && s.world == (Object)this && s.rain != null ? s.rain : value;
    }
    @ModifyReturnValue(method = "getThunderGradient", at = @At("RETURN"))
    private float yachiyoc$localThunder(float value) {
        var s = FakeAdmin.local();
        return s != null && s.world == (Object)this && s.thunder != null ? s.thunder : value;
    }
}
