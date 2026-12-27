package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.rotation.ClientSilentRotation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.Vec3d;

/** One travel step between sampling raw input and using the synchronized placement angle. */
final class PrintMotion {
    private final ClientPlayerEntity player;
    private final PlayerInput keys;
    private final float viewYaw;
    private final Vec3d velocity;
    private final float speed;

    // A preliminary scan runs before KeyboardInput.tick. Reading the keys here lets a descending
    // flyer pre-aim the first block coming into reach. InputAim later gets the definitive sample.
    static Vec3d scanEye(ClientPlayerEntity player) {
        PlayerInput keys = PlayerInput.DEFAULT;
        if (player.getAbilities().flying && player.input instanceof KeyboardInput) {
            var options = MinecraftClient.getInstance().options;
            keys = new PlayerInput(options.forwardKey.isPressed(), options.backKey.isPressed(),
                    options.leftKey.isPressed(), options.rightKey.isPressed(), options.jumpKey.isPressed(),
                    options.sneakKey.isPressed(), options.sprintKey.isPressed());
        }
        float yaw = player.getYaw();
        return new PrintMotion(player, keys, yaw).eye(yaw);
    }

    PrintMotion(ClientPlayerEntity player, PlayerInput keys, float viewYaw) {
        this.player = player;
        this.keys = keys;
        this.viewYaw = viewYaw;
        var v = player.getVelocity();
        var abilities = player.getAbilities();
        if (abilities.flying) {
            float fly = abilities.getFlySpeed();
            velocity = v.add(0, Boolean.compare(keys.jump(), keys.sneak()) * fly * 3F, 0);
            speed = player.isSprinting() ? 2 * fly : fly;
        } else {
            double y = player.isOnGround() ? Math.max(0, v.y) : v.y;
            if (player.isOnGround() && keys.jump()) {
                y = Math.max(y, player.getAttributeValue(EntityAttributes.JUMP_STRENGTH)
                        + player.getJumpBoostVelocityModifier());
            }
            velocity = new Vec3d(v.x, y, v.z);
            speed = ClientSilentRotation.inputSpeed(player, keys);
        }
    }

    Vec3d eye(float yaw) {
        var movement = velocity;
        if (speed > 0 && (keys.forward() != keys.backward() || keys.left() != keys.right())) {
            movement = movement.add(ClientSilentRotation.inputAcceleration(player, keys, viewYaw, yaw, speed));
        }
        var eye = player.getEyePos();
        if (movement.lengthSquared() < 1.0e-8) return eye;
        var box = player.getBoundingBox();
        var world = player.getEntityWorld();
        var entities = world.getEntityCollisions(player, box.stretch(movement));
        return eye.add(Entity.adjustMovementForCollisions(player, movement, box, world, entities));
    }
}
