package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.client.MinecraftClient;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.*;
import java.util.*;
import java.util.function.Predicate;

final class ShipWalker {
    enum Result { MOVING, ARRIVED, FAILED }
    private final ShipActions actions;
    private final MinecraftClient mc;
    private final Set<ShipPathfinder.Edge> blocked = new HashSet<>();
    private final Set<BlockPos> blockedCuts = new HashSet<>();
    private List<Vec3d> path = List.of();
    private int index, visibleEnd, stalled, retries, settleTicks;
    private double best = Double.MAX_VALUE;
    private boolean active;
    private BlockPos digging;
    private int digTicks;

    ShipWalker(ShipActions actions) { this.actions=actions; mc=actions.mc; }

    List<Vec3d> remaining() {
        return index>=visibleEnd ? List.of() : path.subList(index,visibleEnd);
    }

    private ShipPathfinder terrain(Predicate<BlockPos> mineable) {
        var context=ShapeContext.of(mc.player);
        return new ShipPathfinder(p -> mc.world.getChunkManager().isChunkLoaded(p.getX()>>4,p.getZ()>>4)
                ? mc.world.getBlockState(p).getCollisionShape(mc.world,p,context).getBoundingBoxes() : List.of(),
                mineable==null ? null : p -> !blockedCuts.contains(p) && mineable.test(p));
    }

    private void keys(boolean forward,boolean sneak,boolean jump) {
        mc.options.forwardKey.setPressed(forward);
        actions.sneakRequested = sneak;
        mc.options.jumpKey.setPressed(jump);
    }

    // Merge the walker's request with live input without touching the player's
    // sneak binding or its toggle. Keep edge protection while still moving.
    static PlayerInput withSneak(PlayerInput keys, boolean needsIdle) {
        if (keys.sneak() || needsIdle && keys.equals(PlayerInput.DEFAULT)) return keys;
        return new PlayerInput(keys.forward(),keys.backward(),keys.left(),keys.right(),keys.jump(),true,keys.sprint());
    }

    void holdSneak() {
        if (!path.isEmpty() || digging!=null || retries>0) stop();
        active=true;
        mc.player.setSprinting(false);
        keys(false,true,false);
    }

    static boolean onSkull(Vec3d feet, Vec3d target) {
        return Math.abs(feet.y-target.y)<.12 && feet.subtract(target).horizontalLength()<.20;
    }

    static boolean still(boolean grounded, boolean sneaking, Vec3d velocity) {
        return sneaking && stationary(grounded,velocity);
    }

    static boolean stationary(boolean grounded, Vec3d velocity) {
        // Vanilla keeps a small downward velocity even while resting on a block.
        return grounded && velocity.y<=0 && velocity.y>=-.08 && velocity.horizontalLength()<.01;
    }

    void stop() {
        if (active) keys(false,false,false);
        if (digging!=null && mc.player!=null && mc.interactionManager!=null) mc.interactionManager.cancelBlockBreaking();
        digging=null;
        active=false;
        blocked.clear();
        blockedCuts.clear();
        retries=settleTicks=0;
        resetPath();
    }

    private void resetPath() {
        path=List.of();
        index=visibleEnd=stalled=0;
        best=Double.MAX_VALUE;
    }

    private Result retry(boolean avoidStep) {
        if (avoidStep && index>0 && index<path.size())
            blocked.add(new ShipPathfinder.Edge(path.get(index-1),path.get(index)));
        resetPath();
        // Let the player brake and the world settle before sampling a new start.
        settleTicks=4;
        return ++retries>5 ? Result.FAILED : Result.MOVING;
    }

    record Input(Vec3d aim, boolean sneak, boolean jump) {}

    Result tick(Vec3d target,BlockPos mount,Predicate<BlockPos> mineable) {
        var player=mc.player;
        active=true;
        player.setSprinting(false);
        Vec3d feet=player.getEntityPos(), velocity=player.getVelocity();
        boolean grounded=player.isOnGround();
        ShipPathfinder terrain=terrain(mineable);
        // Crouching on the high lip would prevent stepping off. Hold it as soon
        // as the feet reach the skull, including the last part of a short drop.
        boolean atSkull=mount!=null && Math.abs(feet.y-target.y)<.6
                && feet.subtract(target).horizontalLength()<.7;
        keys(false,atSkull || grounded && terrain.nearEdge(feet,velocity,Vec3d.ZERO),false);
        if (settleTicks>0) {
            settleTicks--;
            return Result.MOVING;
        }
        if (digging!=null) {
            if (actions.confirmed(BlockState::isAir)) {
                digging=null;
                blocked.clear();
                blockedCuts.clear();
                retries=0;
                resetPath();
            } else {
                boolean waiting = mc.world.isAir(digging);
                var hit = waiting ? null : actions.hullHit(digging);
                if (++digTicks>200 || !waiting && (mineable==null || !mineable.test(digging)
                        || digging.equals(player.getSteppingPos()) || hit==null)) {
                    mc.interactionManager.cancelBlockBreaking();
                    blockedCuts.add(digging);
                    digging=null;
                    return retry(true);
                }
                if (grounded && hit!=null) {
                    int pick=actions.find(s -> s.isIn(ItemTags.PICKAXES));
                    if (pick<0 || actions.equip(pick)) actions.mine(hit);
                }
                return Result.MOVING;
            }
        }
        if (path.isEmpty()) {
            if (!grounded) return Result.MOVING;
            path=terrain.path(feet,target,mount,blocked);
            if (path.isEmpty()) {
                // A transient collision must not blacklist the only link to the bow forever.
                blocked.clear();
                blockedCuts.clear();
                return retry(false);
            }
            visibleEnd=mineable==null ? path.size() : terrain.walkablePrefix(path,mount!=null);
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
        if (++stalled>45 || grounded && player.horizontalCollision && stalled>10) return retry(true);
        Vec3d from=index==0 ? to : path.get(index-1);
        boolean skull=mount!=null && index==path.size()-1;
        if (feet.y<Math.min(from.y,to.y)-.35 || gap>1.65
                || grounded && unexpectedDrop(from,to,feet)) return retry(false);
        // Validate the actual approach, including the first recentering move. Drift
        // at a corner must never authorize cutting an extra block off the route.
        if (grounded && !terrain.walkable(feet,to,skull)) {
            if (index==0) return retry(false);
            if (mineable==null) return retry(!terrain.walkable(from,to,skull));
            var cuts=new LinkedHashSet<BlockPos>();
            if (!terrain.passage(from,to,skull,cuts)) return retry(true);
            var actual=new LinkedHashSet<BlockPos>();
            if (!terrain.passage(feet,to,skull,actual) || !cuts.containsAll(actual)) return retry(false);
            visibleEnd=index;
            for (BlockPos cut : actual) {
                if (cut.equals(player.getSteppingPos()) || actions.hullHit(cut)==null) continue;
                digging=cut;
                digTicks=0;
                actions.watch(cut);
                return Result.MOVING;
            }
            // Different heights in the same column can require the very same hidden cut.
            blockedCuts.addAll(actual);
            return retry(true);
        }

        Input input=steer(from,to,feet,velocity,grounded,terrain);
        boolean forward=input.aim.horizontalLength()>.035;
        if (forward && !actions.yaw(feet.add(input.aim))) {
            keys(false, true, false);
            return Result.MOVING;
        }
        keys(forward,atSkull || input.sneak,input.jump);
        return Result.MOVING;
    }

    static boolean straight(Vec3d from,Vec3d at,Vec3d next) {
        return from.y==at.y && at.y==next.y && at.subtract(from).dotProduct(next.subtract(at))>.99;
    }

    // Rejoin from a rod above the planned route, but allow a normal step
    // down when recentering on a lower stair at the start of a path.
    static boolean unexpectedDrop(Vec3d from,Vec3d to,Vec3d feet) {
        return feet.y>to.y+.6 && feet.y>from.y+.001;
    }

    static Input steer(Vec3d from,Vec3d to,Vec3d feet,Vec3d velocity,boolean grounded,ShipPathfinder terrain) {
        Vec3d aim=to.subtract(feet);
        if (!grounded) return new Input(aim.subtract(velocity.multiply(4,0,4)),false,false);
        if (to.y-feet.y>.6) return new Input(aim,false,true);
        if (from.y-to.y>.6 && feet.y>to.y+.6) {
            // Coast once clear of a full block. A narrower support can end
            // sooner, so use the current footprint to time the uncrouched tap.
            Vec3d axis=new Vec3d(to.x-from.x,0,to.z-from.z).normalize();
            Vec3d offset=feet.subtract(from);
            double along=offset.dotProduct(axis);
            Vec3d lateral=offset.subtract(axis.multiply(along));
            if (along>=.80) return new Input(Vec3d.ZERO,false,false);
            if (lateral.horizontalLength()>.045)
                return new Input(lateral.negate().subtract(velocity.multiply(1.1,0,1.1)),true,false);
            if (terrain.canSneakForward(feet,axis)) return new Input(axis,true,false);
            if (velocity.horizontalLength()>.025) return new Input(Vec3d.ZERO,false,false);
            return new Input(axis,false,false);
        }
        boolean edge=terrain.nearEdge(feet,velocity,aim);
        if (aim.subtract(velocity.multiply(2,0,2)).horizontalLength()<.12)
            return new Input(Vec3d.ZERO,edge,false);
        return new Input(aim.subtract(velocity.multiply(1.1,0,1.1)),edge,false);
    }
}
