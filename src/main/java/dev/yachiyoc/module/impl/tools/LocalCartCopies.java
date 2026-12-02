package dev.yachiyoc.module.impl.tools;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.util.math.Vec3d;

/** The network handler keeps the real entity. Local input acts on the copy. */
final class LocalCartCopies {
    private static final class Copy {
        final AbstractMinecartEntity cart;
        Vec3d lastSourcePosition;
        Copy(AbstractMinecartEntity cart, Vec3d position) {
            this.cart = cart;
            lastSourcePosition = position;
        }
    }
    private final Map<AbstractMinecartEntity,Copy> copies = new HashMap<>();

    AbstractMinecartEntity forInput(FakeAdmin.Session s, AbstractMinecartEntity source) {
        Copy existing = copies.get(source);
        if (existing != null) return existing.cart;
        if (!(source.getType().create(s.world,SpawnReason.COMMAND) instanceof AbstractMinecartEntity cart)) return null;
        cart.copyFrom(source);
        cart.setUuid(UUID.randomUUID());
        cart.copyPositionAndRotation(source);
        cart.setVelocity(source.getMovement());
        s.manager.spawn(cart);
        copies.put(source,new Copy(cart,source.getEntityPos()));
        return cart;
    }

    boolean hides(AbstractMinecartEntity source) { return copies.containsKey(source) && !source.hasPassengers(); }
    void clear() { copies.clear(); }
    boolean isCopy(net.minecraft.entity.Entity entity) {
        return entity instanceof AbstractMinecartEntity && copies.values().stream().anyMatch(copy -> copy.cart == entity);
    }

    void update(FakeAdmin.LocalPlayer rider) {
        copies.entrySet().removeIf(entry -> {
            var source = entry.getKey();
            var copy = entry.getValue();
            if (source.isRemoved() || source.hasPassengers()) {
                copy.cart.discard();
                return true;
            }
            Vec3d position = source.getEntityPos();
            if (!position.equals(copy.lastSourcePosition)) {
                // A real position update supersedes locally simulated travel, including local destruction.
                if (copy.cart.isRemoved()) return true;
                copy.cart.copyPositionAndRotation(source);
                copy.cart.setVelocity(position.subtract(copy.lastSourcePosition));
                if (copy.cart.hasPassenger(rider)) copy.cart.updatePassengerPosition(rider);
                copy.lastSourcePosition = position;
            }
            return false;
        });
    }
}
