package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.*;
import java.util.*;

final class ShipWalker {
    enum Result { MOVING, ARRIVED, FAILED }
    private final ShipActions actions;
    private final MinecraftClient mc;
    private final Set<ShipPathfinder.Edge> blocked = new HashSet<>();
    private List<Vec3d> path = List.of();
    private int index, stalled, retries;
    private double best = Double.MAX_VALUE;
    private boolean active;

    ShipWalker(ShipActions actions) { this.actions=actions; mc=actions.mc; }

    List<Vec3d> remaining() { return path.subList(index,path.size()); }

    private ShipPathfinder terrain() {
        return new ShipPathfinder(p -> mc.world.getChunkManager().isChunkLoaded(p.getX()>>4,p.getZ()>>4)
                ? mc.world.getBlockState(p).getCollisionShape(mc.world,p).getBoundingBoxes() : List.of());
    }

    private void keys(boolean forward,boolean sneak,boolean jump) {
        mc.options.forwardKey.setPressed(forward);
        mc.options.sneakKey.setPressed(sneak);
        mc.options.jumpKey.setPressed(jump);
    }

    void stop() {
        if (active) keys(false,false,false);
        active=false;
        blocked.clear();
        retries=0;
        resetPath();
    }

    private void resetPath() {
        path=List.of();
        index=stalled=0;
        best=Double.MAX_VALUE;
    }

    private Result retry() {
        if (index>0 && index<path.size()) blocked.add(new ShipPathfinder.Edge(path.get(index-1),path.get(index)));
        resetPath();
        return ++retries>4 ? Result.FAILED : Result.MOVING;
    }

    record Input(Vec3d aim, boolean sneak, boolean jump) {}

    Result tick(Vec3d target,BlockPos mount) {
        var player=mc.player;
        active=true;
        player.setSprinting(false);
        Vec3d feet=player.getEntityPos(), velocity=player.getVelocity();
        boolean grounded=player.isOnGround();
        ShipPathfinder terrain=terrain();
        keys(false,grounded && terrain.nearEdge(feet,velocity,Vec3d.ZERO),false);
        if (path.isEmpty()) {
            if (!grounded) return Result.MOVING;
            path=terrain.path(feet,target,mount,blocked);
            if (path.isEmpty()) return Result.FAILED;
        }
        Vec3d to=path.get(index);
        // Keep momentum through straight, level waypoints. Still settle before turns and drops.
        if (grounded && index>0 && index+1<path.size() && feet.distanceTo(to)<.24
                && straight(path.get(index-1),to,path.get(index+1))) {
            to=path.get(++index);
            stalled=0;
            best=Double.MAX_VALUE;
        }
        double gap=Math.hypot(to.x-feet.x,to.z-feet.z);
        double distance=feet.distanceTo(to);
        if (grounded && gap<.14 && Math.abs(feet.y-to.y)<.12) {
            if (velocity.horizontalLength()>.045) return Result.MOVING;
            stalled=0;
            best=Double.MAX_VALUE;
            if (index+1==path.size()) return Result.ARRIVED;
            index++;
            return Result.MOVING;
        }
        if (distance<best-.035) { best=distance; stalled=0; }
        if (++stalled>45) return retry();
        Vec3d from=index==0 ? to : path.get(index-1);
        boolean skull=mount!=null && index==path.size()-1;
        if (grounded && index>0 && !terrain.passable(from,to,skull)) return retry();
        if (feet.y<Math.min(from.y,to.y)-.35 || gap>1.65) return retry();

        boolean edge=grounded && terrain.nearEdge(feet,velocity,to.subtract(feet));
        Input input=steer(from,to,feet,velocity,grounded,edge);
        boolean forward=input.aim.horizontalLength()>.035;
        if (forward) actions.yaw(feet.add(input.aim));
        keys(forward,input.sneak,input.jump);
        return Result.MOVING;
    }

    static boolean straight(Vec3d from,Vec3d at,Vec3d next) {
        return from.y==at.y && at.y==next.y && at.subtract(from).dotProduct(next.subtract(at))>.99;
    }

    static Input steer(Vec3d from,Vec3d to,Vec3d feet,Vec3d velocity,boolean grounded,boolean edge) {
        Vec3d aim=to.subtract(feet);
        if (!grounded) return new Input(aim.subtract(velocity.multiply(4,0,4)),false,false);
        if (to.y-feet.y>.6) return new Input(aim,false,true);
        if (from.y-to.y>.6 && feet.y>to.y+.6) {
            // At .8 the rear of the player's hitbox clears the edge. Coast after each tap
            // even if the server still reports ground contact for another tick.
            Vec3d axis=new Vec3d(to.x-from.x,0,to.z-from.z).normalize();
            Vec3d offset=feet.subtract(from);
            double along=offset.dotProduct(axis);
            Vec3d lateral=offset.subtract(axis.multiply(along));
            if (along>=.80) return new Input(Vec3d.ZERO,false,false);
            if (lateral.horizontalLength()>.045)
                return new Input(lateral.negate().subtract(velocity.multiply(1.1,0,1.1)),true,false);
            if (along<.72) return new Input(axis,true,false);
            if (velocity.horizontalLength()>.025) return new Input(Vec3d.ZERO,false,false);
            return new Input(axis,false,false);
        }
        if (aim.subtract(velocity.multiply(2,0,2)).horizontalLength()<.12)
            return new Input(Vec3d.ZERO,edge,false);
        return new Input(aim.subtract(velocity.multiply(1.1,0,1.1)),edge,false);
    }
}
