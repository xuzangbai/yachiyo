package dev.yachiyoc.mixin;

import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.Map;

@Mixin(MinecraftServer.class)
public interface PredictionWorldsAccessor {
    @Accessor("worlds") Map<RegistryKey<World>, ServerWorld> yachiyoc$worlds();
}
