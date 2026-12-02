package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.mixin.LocalCartAccess;
import dev.yachiyoc.mixin.LocalFurnaceCartAccess;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.RailShape;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.vehicle.*;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/** Runs only for carts created in the preview. Tracked carts keep their network interpolation. */
final class LocalMinecarts {
    static void tick(FakeAdmin.Session session, AbstractMinecartEntity cart) {
        Vec3d before = cart.getEntityPos();
        BlockPos pos = cart.getRailOrMinecartPos();
        var state = session.world.getBlockState(pos);
        cart.applyGravity();
        boolean onRail = AbstractRailBlock.isRail(state);
        cart.setOnRail(onRail);
        if (onRail) {
            moveOnRail(session,cart,pos,state);
            if (state.isOf(Blocks.DETECTOR_RAIL)) session.manager.redstone.detectCart(pos);
            if (state.isOf(Blocks.ACTIVATOR_RAIL)) {
                boolean powered = state.get(Properties.POWERED);
                if (cart instanceof HopperMinecartEntity hopper) hopper.setEnabled(!powered);
                if (powered && cart instanceof MinecartEntity && cart.hasPassenger(session.actor)) session.actor.stopRiding();
                if (powered && cart instanceof TntMinecartEntity tnt && tnt.getFuseTicks() < 0) tnt.prime(null);
            }
        } else {
            Vec3d v = cart.getVelocity();
            v = new Vec3d(MathHelper.clamp(v.x,-0.4,0.4),v.y,MathHelper.clamp(v.z,-0.4,0.4));
            if (cart.isOnGround()) v = v.multiply(0.5);
            cart.setVelocity(v);
            cart.move(MovementType.SELF,v);
            if (!cart.isOnGround()) cart.setVelocity(cart.getVelocity().multiply(0.95));
        }
        if (cart instanceof FurnaceMinecartEntity furnace) {
            var fuel = (LocalFurnaceCartAccess)furnace;
            int remaining = Math.max(0,fuel.yachiyoc$fuel()-1);
            fuel.yachiyoc$setFuel(remaining);
            fuel.yachiyoc$setLit(remaining > 0);
            if (remaining == 0) furnace.pushVec = Vec3d.ZERO;
        }
        Vec3d delta = cart.getEntityPos().subtract(before);
        if (delta.horizontalLengthSquared() > 0.001) {
            float yaw = (float)Math.toDegrees(Math.atan2(-delta.z,-delta.x));
            if (Math.abs(MathHelper.wrapDegrees(yaw-cart.getYaw())) > 90) yaw += 180;
            cart.setYaw(yaw);
        }
        if (cart.hasPassenger(session.actor)) cart.updatePassengerPosition(session.actor);
        for (var other : session.world.getEntitiesByClass(AbstractMinecartEntity.class,
                cart.getBoundingBox().expand(0.2,0,0.2),other -> other.getId() < cart.getId() && session.manager.owns(other))) {
            cart.pushAwayFrom(other);
        }
    }

    private static void moveOnRail(FakeAdmin.Session session, AbstractMinecartEntity cart, BlockPos pos, BlockState state) {
        RailShape shape = state.get(((AbstractRailBlock)state.getBlock()).getShapeProperty());
        var ends = AbstractMinecartEntity.getAdjacentRailPositionsByShape(shape);
        Vec3d segment = Vec3d.of(ends.getSecond()).subtract(Vec3d.of(ends.getFirst()));
        Vec3d tangent = segment.getHorizontal().normalize();
        Vec3d velocity = cart.getVelocity().getHorizontal();
        if (shape.isAscending()) velocity = velocity.add(tangent.multiply(-Math.signum(segment.y) *
                (cart.isTouchingWater() ? 0.0015625 : 0.0078125)));
        if (cart.hasPassenger(session.actor) && velocity.horizontalLengthSquared() < 0.01) {
            var input = session.actor.input.getMovementInput();
            var push = new Vec3d(input.x,0,input.y).rotateY(-session.actor.getYaw()*MathHelper.RADIANS_PER_DEGREE);
            velocity = velocity.add(push.multiply(0.1));
        }
        double speed = Math.copySign(Math.min(2,velocity.horizontalLength()),velocity.dotProduct(tangent));
        boolean poweredTrack = state.isOf(Blocks.POWERED_RAIL);
        if (poweredTrack && !state.get(Properties.POWERED)) speed = Math.abs(speed) < 0.03 ? 0 : speed*0.5;
        var geometry = cart.getController() instanceof DefaultMinecartController controller
                ? controller : new DefaultMinecartController(cart);
        Vec3d start = geometry.snapPositionToRail(cart.getX(),cart.getY(),cart.getZ());
        if (start == null) return;
        cart.setPosition(start.x,shape.isAscending() ? pos.getY()+1 : start.y,start.z);
        double limit = cart instanceof FurnaceMinecartEntity ? 0.2 : 0.4;
        if (cart.isTouchingWater()) limit = cart instanceof FurnaceMinecartEntity ? 0.15 : 0.2;
        Vec3d step = tangent.multiply(MathHelper.clamp(speed * (cart.hasPassengers() ? 0.75 : 1),-limit,limit));
        cart.setVelocity(tangent.multiply(speed));
        cart.move(MovementType.SELF,step);
        var end = geometry.snapPositionToRail(cart.getX(),cart.getY(),cart.getZ());
        Vec3d retained = ((LocalCartAccess)cart).yachiyoc$applySlowdown(cart.getVelocity());
        if (end != null) {
            cart.setPosition(end);
            retained = retained.add(retained.getHorizontal().normalize().multiply((start.y-end.y)*0.05));
        }
        if (poweredTrack && state.get(Properties.POWERED)) {
            retained = retained.horizontalLength() > 0.01
                    ? retained.add(retained.getHorizontal().normalize().multiply(0.06))
                    : cart.getLaunchDirection(pos).multiply(0.02);
        }
        cart.setVelocity(retained);
    }
    private LocalMinecarts() {}
}
