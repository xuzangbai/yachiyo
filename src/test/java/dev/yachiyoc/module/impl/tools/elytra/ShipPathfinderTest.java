package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.*;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.*;
import net.minecraft.world.EmptyBlockView;
import java.io.IOException;
import java.util.*;

public final class ShipPathfinderTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        var loader = new net.fabricmc.loader.impl.launch.knot.Knot(net.fabricmc.api.EnvType.CLIENT).init(args);
        loader.loadClass(ShipPathfinderTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws IOException {
        if (!ShipPathfinderTest.class.desiredAssertionStatus()) throw new IllegalStateException();
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        Map<BlockPos,List<Box>> blocks = new HashMap<>();
        try (var in = ShipPathfinderTest.class.getResourceAsStream("/data/minecraft/structure/end_city/ship.nbt")) {
            var ship = NbtIo.readCompressed(Objects.requireNonNull(in),NbtSizeTracker.ofUnlimitedBytes());
            var palette = ship.getListOrEmpty("palette");
            for (var entry : ship.getListOrEmpty("blocks")) {
                var block = (NbtCompound)entry;
                var pos = block.getListOrEmpty("pos");
                var p = new BlockPos(pos.getInt(0,0),pos.getInt(1,0),pos.getInt(2,0));
                var state = NbtHelper.toBlockState(Registries.BLOCK,palette.getCompoundOrEmpty(block.getInt("state",0)));
                blocks.put(p,state.getCollisionShape(EmptyBlockView.INSTANCE,p).getBoundingBoxes());
                boolean mast = ShipLanding.mast(new BlockPos(6,11,7),Direction.SOUTH,p,state);
                assert mast == (!state.isAir() && p.getY()>=11 && p.getZ()>=12 && p.getZ()<=16)
                        : "Unexpected mast classification at "+p+" "+state;
            }
        }
        var skull = blocks.get(new BlockPos(6,8,0)).getFirst();
        for (Direction aft:Direction.Type.HORIZONTAL) {
            BlockPos roof=new BlockPos(25,88,-12), mast=roof.offset(aft,7);
            var pillar=net.minecraft.block.Blocks.PURPUR_PILLAR.getDefaultState();
            assert ShipLanding.mast(roof,aft,mast.up(6),pillar);
            assert !ShipLanding.mast(roof,aft,mast.up(6),net.minecraft.block.Blocks.STONE.getDefaultState());
            assert !ShipLanding.mast(roof,aft,mast.up(6).offset(aft.rotateYClockwise()),pillar);
        }
        var target = new Vec3d(6.5,8+skull.maxY,skull.getCenter().z-.22);
        var mount = new BlockPos(6,8,1);
        var deck = new Vec3d(6.5,11,7.5);
        var hull = blocks.entrySet().stream()
                .flatMap(entry -> entry.getValue().stream().map(box -> box.offset(entry.getKey()))).toList();
        var shipTakeoff = new ShipTakeoff(deck.y, area -> hull.stream().noneMatch(area::intersects));
        var deckBody = new Box(6.2,11,7.2,6.8,12.8,7.8);
        assert shipTakeoff.choose(deckBody, Vec3d.ZERO, 180, -65, true) != null : "No departure from the vanilla deck";
        checkTakeoff();
        checkCruiseAvoidance();
        var path = search(blocks).path(deck,target,mount,Set.of());
        System.out.println("Vanilla ship route " + path);
        assert !path.isEmpty() && path.getLast().equals(target);
        assert path.get(path.size()-2).equals(new Vec3d(6.5,13,1.5));
        var ledge = path.get(path.size()-2);
        var terrain = search(blocks);
        Vec3d north = new Vec3d(0,0,-1);
        assert !terrain.nearEdge(ledge.add(0,0,1),north.multiply(.1),north);
        assert terrain.nearEdge(ledge,north.multiply(.1),north);
        assert terrain.nearEdge(ledge.add(.3,0,1),Vec3d.ZERO,north);
        assert !ShipWalker.steer(deck,deck.add(north),deck,Vec3d.ZERO,true,false).sneak();
        assert ShipWalker.steer(deck,deck.add(north),deck,Vec3d.ZERO,true,true).sneak();
        assert ShipWalker.straight(ledge.add(0,0,2),ledge.add(0,0,1),ledge);
        assert !ShipWalker.straight(ledge.add(0,0,1),ledge,target);
        assert !ShipWalker.straight(ledge.add(0,0,1),ledge,ledge.add(1,0,0));
        assert search(blocks).path(deck,target,mount,Set.of(new ShipPathfinder.Edge(ledge,target))).isEmpty();
        checkDescent();
        assert !search(blocks).path(new Vec3d(6.5,8,2.5),target,mount,Set.of()).isEmpty();
        blocks.remove(new BlockPos(6,8,0));
        assert search(blocks).path(deck,target,mount,Set.of()).isEmpty();

        blocks.clear();
        var solid = List.of(new Box(0,0,0,1,1,1));
        Vec3d a = new Vec3d(.5,1,.5), b = new Vec3d(3.5,1,.5);
        for (int x=0;x<=3;x++) blocks.put(new BlockPos(x,0,0),solid);
        blocks.put(new BlockPos(1,0,0),List.of(new Box(0,0,0,1,.5,1)));
        assert search(blocks).path(a,b,null,Set.of()).get(1).y==.5;
        blocks.remove(new BlockPos(1,0,0));
        assert search(blocks).path(a,b,null,Set.of()).isEmpty();
        blocks.put(new BlockPos(1,1,0),solid);
        assert search(blocks).path(a,b,null,Set.of()).get(1).y==2;
        blocks.put(new BlockPos(0,3,0),solid);
        assert search(blocks).path(a,b,null,Set.of()).isEmpty();
        for (int x=0;x<=3;x++) blocks.put(new BlockPos(x,0,1),solid);
        assert search(blocks).path(a,b,null,Set.of()).get(1).z==1.5;
    }

    private static void checkTakeoff() {
        var obstacles = new ArrayList<Box>();
        var takeoff = new ShipTakeoff(70, area -> obstacles.stream().noneMatch(area::intersects));
        var body = new Box(.2,70,.2,.8,71.8,.8);
        var direct = new ShipTakeoff.Course(0, -65);
        var preview = new FlightPreview();
        assert direct.equals(takeoff.choose(body, Vec3d.ZERO, 0, -65, true, preview));
        assert preview.forward.points.size() == 19 && preview.forward.points.getFirst().equals(body.getCenter());
        assert !preview.forward.blocked && preview.detour.points.isEmpty();
        assert !takeoff.canJoinCruise(body.offset(0, 11, 0), Vec3d.ZERO, 0, -65);

        // A wall on the route must change the launch heading and delay the turn back.
        obstacles.add(new Box(-4, 70, 2, 4, 94, 3));
        var detour = takeoff.choose(body, Vec3d.ZERO, 0, -65, true, preview);
        assert detour != null && detour.yaw() != 0;
        assert preview.forward.blocked && !preview.detour.blocked && preview.detour.points.size() == 19;
        assert detour.equals(takeoff.choose(body, Vec3d.ZERO, 5, -65, false, preview));
        assert preview.forward.blocked && !preview.detour.points.isEmpty();
        assert !takeoff.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65);
        assert takeoff.canJoinCruise(body.offset(0, 25, 0), Vec3d.ZERO, 0, -65);

        // The player's side clips this thin wall even though the center line misses it.
        obstacles.clear();
        obstacles.add(new Box(.77, 81, 4, .9, 110, 5));
        assert !takeoff.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65);
        obstacles.clear();
        obstacles.add(new Box(1.1, 81, 2, 2, 94, 4));
        assert takeoff.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65);
        assert !takeoff.canJoinCruise(body.offset(0, 12, 0), new Vec3d(1.5, 0, 0), 0, -65);

        // A standing player fits below this ceiling but there is no room for the launch jump.
        obstacles.clear();
        obstacles.add(new Box(-2, 72.5, -2, 2, 73, 2));
        assert takeoff.choose(body, Vec3d.ZERO, 0, -65, true) == null;

        var shaft = new ShipTakeoff(70, area -> area.minY >= 90
                || area.minX >= 0 && area.maxX <= 1 && area.minZ >= 0 && area.maxZ <= 1);
        var vertical = shaft.choose(body, Vec3d.ZERO, 0, -65, true);
        assert vertical != null && vertical.pitch() == -90;
        assert !shaft.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65);
        assert shaft.canJoinCruise(body.offset(0, 21, 0), Vec3d.ZERO, 0, -65);
    }

    private static void checkCruiseAvoidance() {
        flyPastTower(false);
        flyPastTower(true);
        checkLandingPrediction();
        checkCruiseRoute();
        checkSmallCorrection();

        var body = new Box(-.3, 102, -.3, .3, 102.6, .3);
        var motion = new FlightAvoidance.Motion(body, new Vec3d(0, -.45, 1.2), .08, false, false);
        var direct = new FlightAvoidance.Course(0, 20, false);
        var approach = new FlightAvoidance(area -> area.minY >= 100);
        // The landing surface is a valid destination. Seeing the same floor en route requires a turn.
        var landing = new FlightAvoidance.Landing(new Vec3d(0, 100, 6.5),20,true,.4);
        var preview = new FlightPreview();
        assert approach.steer(motion, direct, landing, preview).equals(direct) : "Avoided the intended touchdown";
        assert !preview.forward.blocked && preview.forward.points.size() < 29 && preview.detour.points.isEmpty();
        approach.reset();
        assert !approach.steer(motion, direct, null).equals(direct) : "Ignored terrain below a descending glide";

        var blind = new FlightAvoidance(area -> false);
        assert !blind.steer(motion, new FlightAvoidance.Course(0, -65, true), null).boost()
                : "Fired a rocket without a clear escape";
    }

    private static void checkLandingPrediction() {
        // Momentum carries the player past the lock. Turning back each tick brings the feet
        // onto the target, whereas extrapolating the first heading would hit unrelated ground.
        Box body = new Box(-.3,106.35,-.3,.3,106.95,.3);
        var motion = new FlightAvoidance.Motion(body,new Vec3d(0,-.45,1.2),.08,false,false);
        var direct = new FlightAvoidance.Course(0,0,false);
        var landing = new FlightAvoidance.Landing(new Vec3d(0,100,1.1),20,true,.4);
        var walls = new ArrayList<Box>();
        var planner = new FlightAvoidance(b -> b.minY>=100 && walls.stream().noneMatch(b::intersects));
        var preview = new FlightPreview();
        assert planner.steer(motion,direct,landing,preview).equals(direct);
        var points = preview.forward.points;
        assert !preview.forward.blocked && points.size()>20 && points.get(10).z>4;
        assert Math.abs(points.getLast().z-1.1)<.75 && Math.abs(points.getLast().y-100.3)<1e-6
                : "Expected a return to the lock followed by touchdown";
        walls.add(new Box(-.5,103,3,.5,107,3.5));
        assert !planner.steer(motion,direct,landing,preview).equals(direct) && preview.forward.blocked
                : "Crossing the lock must not hide a wall beyond it";
        walls.clear();
        assert planner.steer(motion,direct,landing,preview).equals(direct) && preview.detour.points.isEmpty()
                : "Return control immediately when the tracked approach clears";

        // Replay the live eye-height lock independently, including the high-to-low transition
        // and rocket acceleration. Neither the short coast check nor preview may mutate the lock.
        var floor = new BlockPos(0,100,10);
        var high = new FlightAvoidance.Landing(floor.toBottomCenterPos(),20,false,.4);
        Box simulated = body.offset(.5,15,0);
        Vec3d velocity = new Vec3d(0,0,1.4);
        var powered = new FlightAvoidance.Motion(simulated,velocity,.08,true,false);
        boolean low = false;
        for (int tick=0;tick<28;tick++) {
            Vec3d eyes = simulated.getCenter().add(0,.1,0);
            if (eyes.distanceTo(new Vec3d(.5,eyes.y,10.5))<=8 && eyes.y>=101 && eyes.y<=123) low = true;
            Vec3d delta = ShipLanding.lock(floor,low ? 0 : 20,eyes.y).subtract(eyes);
            float yaw = (float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
            float pitch = (float)-Math.toDegrees(Math.atan2(delta.y,delta.horizontalLength()));
            if (tick==0) {
                var initial = new FlightAvoidance.Course(yaw,pitch,false);
                assert planner.steer(powered,initial,high,preview).equals(initial);
                assert preview.forward.points.size()==29;
            }
            Vec3d look = Vec3d.fromPolar(pitch,yaw);
            velocity = FlightAvoidance.glide(velocity,Vec3d.fromPolar(0,yaw),.08,
                    look.horizontalLengthSquared(),Math.max(0,look.y));
            simulated = simulated.offset(velocity);
            assert preview.forward.points.get(tick+1).squaredDistanceTo(simulated.getCenter())<1e-10
                    : "Landing prediction diverged at tick "+tick;
            velocity = velocity.lerp(look.multiply(1.7),.5);
        }
        assert low;
    }

    private static void checkSmallCorrection() {
        Box body = new Box(-.3,116,-.3,.3,116.6,.3);
        var motion = new FlightAvoidance.Motion(body,new Vec3d(0,0,1),.08,false,false);
        var direct = new FlightAvoidance.Course(0,0,false);
        var landing = new FlightAvoidance.Landing(new Vec3d(0,100,7),20,true,.4);
        Box margin = new Box(.46,110,7,1,120,8);
        assert new FlightAvoidance(b -> !margin.intersects(b)).steer(motion,direct,landing).equals(direct)
                : "Cruise padding alone should not steer a locked descent";
        Box edge = new Box(.29,110,4,1,120,5);
        var planner = new FlightAvoidance(b -> !edge.intersects(b));
        var preview = new FlightPreview();
        var corrected = planner.steer(motion,direct,landing,preview);
        assert preview.forward.blocked && !preview.detour.blocked && !preview.detour.points.isEmpty();
        assert Math.abs(corrected.yaw())<=8 && !corrected.boost() : "Oversteered at a grazing obstacle: "+corrected;
        assert preview.detour.points.getLast().z<preview.detour.points.get(17).z : "Did not simulate relocking";
    }

    private static void checkCruiseRoute() {
        // The only exit is behind the player. The top and bottom are closed.
        Box body = new Box(-.3,100,-.3,.3,100.6,.3);
        Vec3d target = new Vec3d(0,100,96);
        var walls = List.of(new Box(-22,0,12,22,200,15),new Box(-22,0,-36,-19,200,12),
                new Box(19,0,-36,22,200,12));
        var route = new FlightRoute(b -> b.minY>98 && b.maxY<103 && walls.stream().noneMatch(b::intersects),p -> true);
        var preview = new FlightPreview();
        Vec3d exit = null;
        for (int i=0;i<60 && exit==null;i++) exit=route.update(body,target,false,preview);
        assert exit!=null && exit.z<0 && preview.route.stream().anyMatch(p -> p.z < -36)
                : "Did not search back through the opening: "+preview.route;
        assert preview.route.getLast().z==96;
        for (int i=1;i<preview.route.size();i++) {
            Vec3d a=preview.route.get(i-1), b=preview.route.get(i);
            for (Box wall:walls) assert wall.expand(.3).raycast(a,b).isEmpty();
        }
        var frontier = new FlightRoute(b -> b.maxZ<48 && !walls.getFirst().intersects(b),p -> p.z<48);
        preview.clear();
        Vec3d turn=null;
        for (int i=0;i<50 && turn==null;i++) turn=frontier.update(body,target,false,preview);
        assert turn!=null && preview.route.getLast().z<48 && preview.route.getLast().z>15;

        // Exercise steering as well as the graph. A rocket can carry the player past a corner.
        var planner = new FlightAvoidance(b -> b.minY>90 && b.maxY<110 && walls.stream().noneMatch(b::intersects));
        Vec3d velocity=new Vec3d(0,0,.4);
        boolean left=false;
        for (int tick=0;tick<280 && body.getCenter().z<85;tick++) {
            Vec3d delta=target.subtract(body.getCenter());
            float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
            var c=planner.steer(new FlightAvoidance.Motion(body,velocity,.08,true,false),
                    new FlightAvoidance.Course(yaw,0,false),null,preview,target);
            Vec3d look=Vec3d.fromPolar(c.pitch(),c.yaw());
            velocity=FlightAvoidance.glide(velocity,Vec3d.fromPolar(0,c.yaw()),.08,
                    look.horizontalLengthSquared(),Math.max(0,look.y));
            Box next=body.offset(velocity);
            Box swept=body.union(next);
            assert walls.stream().noneMatch(swept::intersects) && swept.minY>90 && swept.maxY<110
                    : "Hit enclosure at "+tick+" "+next+" "+preview.route;
            body=next;
            left |= body.getCenter().z < -36;
            velocity=velocity.lerp(look.multiply(1.7),.5);
        }
        assert left && body.getCenter().z>=85 : "Failed to fly out of enclosure: "+body+" "+preview.route;
    }

    private static void flyPastTower(boolean powered) {
        var towers = List.of(new Box(-6, 0, 24, 6, 175, 37), new Box(-17, 0, 51, -1, 175, 62));
        var planner = new FlightAvoidance(area -> towers.stream().noneMatch(area::intersects));
        var withoutPreview = new FlightAvoidance(area -> towers.stream().noneMatch(area::intersects));
        var preview = new FlightPreview();
        Box body = new Box(-.3, 100, -.3, .3, 100.6, .3);
        Vec3d velocity = new Vec3d(0, 0, 1.8);
        Vec3d target = new Vec3d(0, 100, 95);
        boolean avoided = false, rejoined = false;
        for (int tick = 0; tick < 180 && body.getCenter().z < 90; tick++) {
            Vec3d to = target.subtract(body.getCenter());
            float yaw = (float)Math.toDegrees(Math.atan2(-to.x, to.z));
            var direct = new FlightAvoidance.Course(yaw, 0, powered);
            var motion = new FlightAvoidance.Motion(body, velocity, .08, powered, false);
            var course = planner.steer(motion, direct, null, preview,target);
            assert course.equals(withoutPreview.steer(motion, direct, null,null,target)) : "Rendering changed the selected course";
            assert preview.forward.points.getFirst().equals(body.getCenter());
            assert preview.detour.points.isEmpty() == course.equals(direct);
            var selected = course.equals(direct) ? preview.forward : preview.detour;
            if (!course.equals(direct)) avoided = true;
            if (body.minZ > towers.getLast().maxZ && course.equals(direct)) rejoined = true;
            Vec3d look = Vec3d.fromPolar(course.pitch(), course.yaw());
            velocity = FlightAvoidance.glide(velocity, Vec3d.fromPolar(0, course.yaw()), .08,
                    look.horizontalLengthSquared(), Math.max(0, look.y));
            Box next = body.offset(velocity);
            assert selected.points.get(1).squaredDistanceTo(next.getCenter()) < 1e-12 : "Preview and selected motion differ";
            assert towers.stream().noneMatch(body.union(next)::intersects) : "Collided with a tower on tick " + tick;
            body = next;
            if (powered) velocity = velocity.lerp(look.multiply(1.7), .5);
        }
        assert avoided && rejoined && body.getCenter().z >= 90 : "Did not return to the waypoint after the tower";
    }

    private static void checkDescent() {
        for (Direction direction : Direction.Type.HORIZONTAL) {
            Vec3d axis = Vec3d.of(direction.getVector());
            Vec3d side = Vec3d.of(direction.rotateYClockwise().getVector());
            Vec3d target = axis.multiply(.97).add(0,-4.25,0);
            var align = ShipWalker.steer(Vec3d.ZERO,target,axis.multiply(.74).add(side.multiply(.1)),Vec3d.ZERO,true,true);
            assert align.sneak() && align.aim().dotProduct(side)<0;
            var step = ShipWalker.steer(Vec3d.ZERO,target,axis.multiply(.74),Vec3d.ZERO,true,true);
            assert !step.sneak() && step.aim().dotProduct(axis)>0;
            var coast = ShipWalker.steer(Vec3d.ZERO,target,axis.multiply(.81),axis.multiply(.1),true,true);
            assert coast.aim().horizontalLength()==0;
            var brake = ShipWalker.steer(Vec3d.ZERO,target,axis.multiply(.86).add(0,-.2,0),axis.multiply(.1),false,true);
            assert brake.aim().dotProduct(axis)<0 && !brake.jump();
        }
    }

    private static ShipPathfinder search(Map<BlockPos,List<Box>> blocks) {
        return new ShipPathfinder(p -> blocks.getOrDefault(p,List.of()));
    }
}
