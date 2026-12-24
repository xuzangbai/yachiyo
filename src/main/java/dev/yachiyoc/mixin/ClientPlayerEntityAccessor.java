package dev.yachiyoc.mixin;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.Vec2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ClientPlayerEntity.class)
public interface ClientPlayerEntityAccessor {
    @Invoker("applyMovementSpeedFactors")
    Vec2f yachiyoc$movementFactors(Vec2f input);

    @Accessor("lastYawClient")
    void yachiyoc$setLastYawClient(float yaw);

    @Accessor("lastPitchClient")
    void yachiyoc$setLastPitchClient(float pitch);

    @Accessor("lastSprinting")
    boolean yachiyoc$lastSprinting();
}
