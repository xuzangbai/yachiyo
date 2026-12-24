package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.Setting;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.fluid.FluidState;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.*;
import net.minecraft.registry.Registries;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.BlockView;
import net.minecraft.world.EmptyBlockView;
import net.minecraft.world.RaycastContext;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;

public final class ShipPathfinderTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        var loader = new net.fabricmc.loader.impl.launch.knot.Knot(net.fabricmc.api.EnvType.CLIENT).init(args);
        loader.loadClass(ShipPathfinderTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws IOException {
        if (!ShipPathfinderTest.class.desiredAssertionStatus()) throw new IllegalStateException();
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        checkRealtimeSettings();
        Map<BlockPos,List<Box>> blocks = new HashMap<>();
        Map<BlockPos,BlockState> bow = new HashMap<>();
        Set<BlockPos> chests = new HashSet<>();
        Set<BlockPos> bowHull = new HashSet<>();
        try (var in = ShipPathfinderTest.class.getResourceAsStream("/data/minecraft/structure/end_city/ship.nbt")) {
            var ship = NbtIo.readCompressed(Objects.requireNonNull(in),NbtSizeTracker.ofUnlimitedBytes());
            var size = ship.getListOrEmpty("size");
            var center = new BlockBox(0,0,0,size.getInt(0,0)-1,size.getInt(1,0)-1,size.getInt(2,0)-1).getCenter();
            var waypoint = new ShipRoute.Point(center.getX(),center.getY(),center.getZ());
            var palette = ship.getListOrEmpty("palette");
            for (var entry : ship.getListOrEmpty("blocks")) {
                var block = (NbtCompound)entry;
                var pos = block.getListOrEmpty("pos");
                var p = new BlockPos(pos.getInt(0,0),pos.getInt(1,0),pos.getInt(2,0));
                var state = NbtHelper.toBlockState(Registries.BLOCK,palette.getCompoundOrEmpty(block.getInt("state",0)));
                if (state.isOf(Blocks.DRAGON_WALL_HEAD)) {
                    var stern = state.get(net.minecraft.block.WallSkullBlock.FACING).getOpposite();
                    assert ShipRoute.shipHead(waypoint,stern).equals(new ShipRoute.Point(p.getX(),p.getY(),p.getZ()))
                            : "Real-time ship center " + center + " missed dragon head " + p;
                }
                if (state.isOf(Blocks.CHEST)) chests.add(p);
                if (p.getZ()<=2 && Math.abs(p.getX()-6)<=1 && !state.isAir()) bow.put(p,state);
                blocks.put(p,state.getCollisionShape(EmptyBlockView.INSTANCE,p).getBoundingBoxes());
                if (Registries.BLOCK.getId(state.getBlock()).getPath().startsWith("purpur_")
                        || state.isOf(net.minecraft.block.Blocks.END_ROD)) bowHull.add(p);
                boolean mast = ShipLanding.mast(new BlockPos(6,11,7),Direction.SOUTH,p,state);
                assert mast == (!state.isAir() && p.getY()>=11 && p.getZ()>=12 && p.getZ()<=16)
                        : "Unexpected mast classification at "+p+" "+state;
            }
        }
        ShipStockChecks.verify(chests);
        checkServiceBow(bowHull,chests);
        ShipChestChecks.verify();
        ShipQuarryChecks.verify();
        ShipWithdrawalChecks.verify();
        ShipCursorChecks.run();
        checkBoxUnderBeam();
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
        checkBowDetours();
        // Standing on the bottom half of the first stair after a short jump.
        var stair = new Vec3d(6.5,11.5,6.86);
        var rejoined = search(blocks).path(stair,target,mount,Set.of());
        assert !rejoined.isEmpty() && rejoined.getLast().equals(target) : "Lost the bow from the lower stair";
        assert search(blocks).walkable(stair,rejoined.getFirst(),false);
        checkMiningRoute(blocks,bowHull,deck,target,mount);
        checkMiningDetour(blocks,bowHull,deck,target,mount);
        checkFallLanding(blocks,target);
        // A false airborne tick after touchdown must not restart the glide, including on a skull.
        var feet = Box.of(target.add(0,.3,0),.6,.6,.6);
        Vec3d contact = ShipLanding.floorBelow(feet,6,p -> blocks.getOrDefault(p,List.of()));
        assert ShipLanding.touchingFloor(feet.minY,contact);
        assert !ShipLanding.touchingFloor(feet.minY+.05,contact);
        assert !ShipLanding.touchingFloor(feet.minY,null);
        assert ShipLanding.touchingFloor(120,new Vec3d(392.5,120,-7.5));
        var hull = blocks.entrySet().stream()
                .flatMap(entry -> entry.getValue().stream().map(box -> box.offset(entry.getKey()))).toList();
        Predicate<Box> clearOfHull = area -> hull.stream().noneMatch(area::intersects);
        checkCabinExit(blocks,bowHull,BlockPos.ofFloored(deck),clearOfHull);
        checkLaunchSearch();
        var shipTakeoff = new ShipTakeoff(clearOfHull);
        var deckBody = new Box(6.2,11,7.2,6.8,12.8,7.8);
        var launch = shipTakeoff.choose(deckBody, Vec3d.ZERO, 180, -65, true);
        assert launch != null : "No departure from the vanilla deck";
        var gliding = new FlightAvoidance.Motion(Box.of(deck.add(0,1.413,0),.6,.6,.6),
                new Vec3d(0,-.1393,-.002),.08,false,true);
        assert new FlightAvoidance(clearOfHull).steerLaunch(gliding,new FlightAvoidance.Course(180,-65,true),
                launch,null,null).boost() : "No ignition from the vanilla deck";
        checkTakeoff();
        checkAirborneShipArrival(BlockPos.ofFloored(deck), clearOfHull);
        checkBowSafety(blocks,target);
        checkSupportAim(bow);
        checkReturnFlights(deck,target,clearOfHull);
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
        assert !ShipWalker.steer(deck,deck.add(north),deck,Vec3d.ZERO,true,terrain).sneak();
        assert ShipWalker.steer(ledge,ledge.add(north),ledge,Vec3d.ZERO,true,terrain).sneak();
        assert ShipWalker.straight(ledge.add(0,0,2),ledge.add(0,0,1),ledge);
        assert !ShipWalker.straight(ledge.add(0,0,1),ledge,target);
        assert !ShipWalker.straight(ledge.add(0,0,1),ledge,ledge.add(1,0,0));
        assert search(blocks).path(deck,target,mount,Set.of(new ShipPathfinder.Edge(ledge,target))).isEmpty();
        checkDescent(blocks.get(new BlockPos(6,9,4)));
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

    private static void checkRealtimeSettings() {
        var registry = new ModuleRegistry();
        var module = new AutoElytra();
        registry.register(module);
        var settings = new HashMap<String,Setting<?>>();
        for (var setting : module.settings()) settings.put(setting.id(),setting);
        var mode = (EnumSetting<?>)settings.get("route_source");
        var limit = (DoubleSetting)settings.get("calculation_limit");
        var radius = (DoubleSetting)settings.get("search_radius");
        var replan = (BoolSetting)settings.get("replan_on_enable");
        var verifyContents = (BoolSetting)settings.get("verify_contents");
        assert verifyContents == module.stock.verifyContents && verifyContents.isVisible()
                && verifyContents.group().equals("elytra_stock") && !verifyContents.get();
        var algorithm = (EnumSetting<?>)settings.get("algorithm");
        assert mode.get() == ShipRoute.Source.XAERO && !limit.isVisible() && limit.get() == 0;
        assert !radius.isVisible() && !replan.isVisible() && algorithm.isVisible();
        mode.cycle();
        assert mode.get() == ShipRoute.Source.STRUCTURE_JSON && settings.get("calculate").isVisible();
        assert !radius.isVisible() && !limit.isVisible() && !replan.isVisible() && algorithm.isVisible();
        mode.cycle();
        assert mode.get() == ShipRoute.Source.REALTIME && limit.isVisible();
        assert replan.isVisible() && !replan.get();
        assert radius.isVisible() && radius.get() == 2048 && radius.min() == 16 && radius.max() == 8192;
        assert algorithm.isVisible() && algorithm.get() == ShipRoute.Algorithm.BALANCED;
        for (String name : List.of("source","revisit","calculate"))
            assert !settings.get(name).isVisible() : name;
        radius.set(4096.0);
        replan.toggle();
        verifyContents.toggle();
        algorithm.cycle();
        limit.startEditing();
        limit.backspace();
        limit.typeChar('3');
        limit.commit();
        var config = new ConfigData();
        registry.save(config);
        mode.reset();
        limit.reset();
        radius.reset();
        replan.reset();
        verifyContents.reset();
        assert !replan.get() && !verifyContents.get();
        algorithm.reset();
        registry.load(config);
        assert mode.get() == ShipRoute.Source.REALTIME && limit.get() == 3;
        assert replan.isVisible() && replan.get() && verifyContents.get();
        assert radius.get() == 4096 && algorithm.get() == ShipRoute.Algorithm.NEAREST;
    }

    private static void checkBowDetours() {
        var solid = List.of(new Box(0,0,0,1,1,1));
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos origin = new BlockPos(-97,70,-23);
            Direction side = d.rotateYClockwise();
            BlockPos mount = origin.offset(d,4), skull = mount.offset(d);
            Vec3d start = origin.up().toBottomCenterPos(), target = skull.up().toBottomCenterPos();
            var blocks = new HashMap<BlockPos,List<Box>>();
            for (int i=0; i<=5; i++) blocks.put(origin.offset(d,i),solid);
            // A two-high obstruction forces the first move away from the direct line.
            BlockPos wall = origin.offset(d);
            blocks.put(wall.up(),solid);
            blocks.put(wall.up(2),solid);
            for (int i=0; i<=2; i++) blocks.put(origin.offset(d,i).offset(side),solid);
            var mine = new ShipPathfinder(p -> blocks.getOrDefault(p,List.of()),p -> false);
            var around = mine.path(start,target,mount,Set.of());
            assert !around.isEmpty() && around.get(1).equals(origin.offset(side).up().toBottomCenterPos())
                    && around.getLast().equals(target) : "Missed a walkable detour "+d+" "+around;
            for (int i=1;i<around.size();i++)
                assert search(blocks).passage(around.get(i-1),around.get(i),i==around.size()-1,Set.of());
            var cutter = new ShipPathfinder(p -> blocks.getOrDefault(p,List.of()),p -> p.equals(wall.up()) || p.equals(wall.up(2)));
            var direct = cutter.path(start,target,mount,Set.of());
            assert direct.size()==6 && cutter.walkablePrefix(direct,true)==1 : direct;
            assert !cutter.walkable(start,direct.get(1),false);
            var badStep = new ShipPathfinder.Edge(start,direct.get(1));
            var bypass = cutter.path(start,target,mount,Set.of(badStep));
            assert !bypass.isEmpty() && !bypass.get(1).equals(badStep.to()) : bypass;
            // The block under the player's center can be air while the feet still overlap the deck.
            Vec3d outside = start.add(Vec3d.of(side.getOpposite().getVector()).multiply(.67));
            var edge = search(blocks).path(outside,target,mount,Set.of());
            assert !edge.isEmpty() && edge.getFirst().equals(start) : "Could not recenter from "+outside;
            // The block behind the head is inaccessible. Approach from supported side blocks.
            blocks.put(mount.up(),solid);
            blocks.put(mount.up(2),solid);
            for (int i=3; i<=5; i++) blocks.put(origin.offset(d,i).offset(side),solid);
            var lateral = search(blocks).path(start,target,mount,Set.of());
            assert !lateral.isEmpty() && lateral.get(lateral.size()-2).equals(skull.offset(side).up().toBottomCenterPos())
                    : "No side approach to the head "+lateral;
            blocks.remove(skull.offset(side));
            assert search(blocks).path(start,target,mount,Set.of()).isEmpty();
        }
        var corner = new HashMap<BlockPos,List<Box>>();
        corner.put(BlockPos.ORIGIN,solid);
        corner.put(BlockPos.ORIGIN.east(),solid);
        corner.put(new BlockPos(1,1,1),solid);
        Vec3d at = new Vec3d(.5,1,.5), next = at.add(1,0,0);
        assert search(corner).walkable(at,next,false);
        assert !search(corner).walkable(at.add(0,0,.4),next,false) : "Would clip a corner after drift";
        corner.put(BlockPos.ORIGIN.up().east(),solid);
        assert !search(corner).walkable(at,next,false) : "Would walk through a new obstruction";
    }

    private static void checkCabinExit(Map<BlockPos,List<Box>> blocks, Set<BlockPos> hull,
                                       BlockPos deck, Predicate<Box> clear) {
        var actions = new ShipActions(null,new ShipStock());
        assert actions.supportBlock(ItemStack.EMPTY)==null;
        assert actions.supportBlock(new ItemStack(Items.DIAMOND_SWORD))==null;
        assert actions.supportBlock(new ItemStack(Items.SHULKER_BOX))==null;
        assert actions.supportBlock(new ItemStack(Items.END_STONE))==Blocks.END_STONE;
        assert actions.supportBlock(new ItemStack(Items.PURPUR_PILLAR))==Blocks.PURPUR_PILLAR;
        Predicate<BlockPos> standable = at -> blocks.getOrDefault(at.down(),List.of()).stream()
                .anyMatch(b -> b.maxY==1 && b.getLengthX()==1 && b.getLengthZ()==1)
                && clear.test(Box.of(at.toBottomCenterPos().add(0,.9,0),.6,1.8,.6));
        BlockPos roof = new BlockPos(6,7,8);
        assert hull.contains(roof) && hull.contains(deck.down());
        for (BlockPos opening : List.of(roof,roof.east(),roof.west())) {
            var sites = ShipActions.deckSites(opening,deck,hull::contains,standable);
            assert sites.contains(deck) && sites.size()>1 : sites;
            assert sites.stream().allMatch(p -> p.getY()>opening.getY() && standable.test(p)
                    && !p.equals(opening.up())) : sites;
        }
        var search = new ShipTakeoff.SiteSearch(roof.down(3),.08);
        while (search.searching()) search.scan(standable,clear,deck.toBottomCenterPos(),-65);
        assert search.sites().stream().anyMatch(p -> p.getY()>roof.getY()) : search.sites();
    }

    private static void checkLaunchSearch() {
        BlockPos start = new BlockPos(0,70,0), low = start.east(), open = start.east(4);
        Box ceiling = new Box(-2,72,-2,3,74,3);
        Predicate<Box> clear = box -> !ceiling.intersects(box);
        var search = new ShipTakeoff.SiteSearch(start,.08);
        Set<BlockPos> supported = Set.of(start,low,open);
        Vec3d target = new Vec3d(0,130,100);
        int scans = 0;
        while (search.searching()) {
            search.scan(supported::contains,clear,target,-65);
            assert ++scans<100 : "Launch search never finished";
        }
        assert search.sites().equals(List.of(open)) : search.sites();
        search.reject(open);
        assert !search.searching() && search.sites().isEmpty();

        var alternatives = new ShipTakeoff.SiteSearch(start,.08);
        while (alternatives.searching()) alternatives.scan(p -> p.getY()==70,clear,target,-65);
        Set<BlockPos> unreachable = Set.copyOf(alternatives.sites());
        assert !unreachable.isEmpty();
        for (int tick=0;tick<180;tick++) assert !alternatives.walkTimedOut();
        assert alternatives.walkTimedOut() && alternatives.searching();
        while (alternatives.searching()) alternatives.scan(p -> p.getY()==70,clear,target,-65);
        assert !alternatives.sites().isEmpty() && Collections.disjoint(unreachable,alternatives.sites());

        // A level probe with zero vertical speed would approve every spot under this roof.
        var covered = new Box(-7,74,-7,8,75,8);
        var outside = start.east(9);
        var sites = new ShipTakeoff.SiteSearch(start,.08);
        while (sites.searching()) sites.scan(Set.of(low,outside)::contains,
                b -> b.minY >= 70 && !covered.intersects(b),target,-65);
        assert sites.sites().equals(List.of(outside)) : "Selected a site that rejects ignition on arrival";
    }

    private static void checkMiningDetour(Map<BlockPos,List<Box>> ship, Set<BlockPos> hull,
                                          Vec3d deck, Vec3d target, BlockPos mount) {
        var blocks = new HashMap<>(ship);
        // A player-built walkway along one side of the real bow.
        for (int z=0; z<=5; z++)
            blocks.put(new BlockPos(7,Math.min(11,9+z),z),List.of(new Box(0,0,0,1,1,1)));
        var denied = new HashSet<BlockPos>();
        Predicate<BlockPos> canMine = p -> hull.contains(p) && !p.equals(mount) && !denied.contains(p);
        var planner = new ShipPathfinder(p -> blocks.getOrDefault(p,List.of()),canMine);
        var original = planner.path(deck,target,mount,Set.of());
        int firstCut = planner.walkablePrefix(original,true);
        assert firstCut>0 && firstCut<original.size() : original;
        var failed = new ShipPathfinder.Edge(original.get(firstCut-1),original.get(firstCut));
        assert planner.passage(failed.from(),failed.to(),false,denied) && !denied.isEmpty();
        var rerouted = planner.path(failed.from(),target,mount,Set.of(failed));
        assert !rerouted.isEmpty() && rerouted.getLast().equals(target)
                && rerouted.stream().anyMatch(p -> p.x==7.5) : "Still trying to mine "+denied+" via "+rerouted;
        assert planner.walkablePrefix(rerouted,true)==rerouted.size() : "Walkway needs no mining "+rerouted;
    }

    private static void checkMiningRoute(Map<BlockPos,List<Box>> ship, Set<BlockPos> hull, Vec3d feet, Vec3d target, BlockPos mount) {
        var blocks=new HashMap<>(ship);
        int broken=0;
        for (int tick=0;tick<32 && !feet.equals(target);tick++) {
            ShipPathfinder planner=new ShipPathfinder(p -> blocks.getOrDefault(p,List.of()),
                    p -> hull.contains(p) && !p.equals(mount));
            var path=planner.path(feet,target,mount,Set.of());
            assert path.size()>1 : "No direct mining route from "+feet;
            Vec3d next=path.get(1);
            assert next.x==feet.x && next.z<feet.z && feet.y-next.y<=3 : path;
            var cuts=new LinkedHashSet<BlockPos>();
            assert planner.passage(feet,next,next.equals(target),cuts);
            assert planner.walkable(feet,next,next.equals(target))==cuts.isEmpty();
            assert (planner.walkablePrefix(path,true)>1)==cuts.isEmpty();
            if (cuts.isEmpty()) {
                feet=next;
            } else {
                Vec3d eye=feet.add(0,1.27,0); // Sneaking on the narrow beam.
                var cut=cuts.stream().filter(p -> visibleCut(blocks,eye,p)).findFirst().orElseThrow(
                        () -> new AssertionError("Cannot reach any hull obstruction from "+eye+": "+cuts));
                assert hull.contains(cut) && !cut.equals(mount);
                blocks.remove(cut);
                broken++;
            }
        }
        assert feet.equals(target) && broken>0;
        // Rejoin from the lip of the real bow rod after the route's actual cuts.
        var cleared = new ShipPathfinder(p -> blocks.getOrDefault(p,List.of()),p -> false);
        Vec3d rod = new Vec3d(6.5,10,4.5), lip = rod.add(0,0,-.39);
        var resumed = cleared.path(lip,target,mount,Set.of());
        assert resumed.size()>1 && resumed.getFirst().equals(rod) && resumed.getLast().equals(target)
                && cleared.walkablePrefix(resumed,true)==resumed.size() : "Lost the skull from the rod "+resumed;
        Vec3d next = resumed.get(1);
        assert !ShipWalker.unexpectedDrop(rod,next,lip);
        assert cleared.walkable(lip,next,false);
        var leave = ShipWalker.steer(rod,next,lip,Vec3d.ZERO,true,cleared);
        assert !leave.sneak() && leave.aim().z<0 : "Could not step off the vanilla bow rod";
        assert new ShipPathfinder(p -> ship.getOrDefault(p,List.of()),p -> false)
                .path(new Vec3d(6.5,11,7.5),target,mount,Set.of()).isEmpty();
    }

    private static boolean visibleCut(Map<BlockPos,List<Box>> blocks, Vec3d eye, BlockPos cut) {
        Vec3d center=blocks.get(cut).stream().reduce(Box::union).orElseThrow().offset(cut).getCenter();
        if (eye.distanceTo(center)>4.5) return false;
        for (var entry : blocks.entrySet()) {
            if (entry.getKey().equals(cut)) continue;
            for (Box box : entry.getValue()) if (box.offset(entry.getKey()).raycast(eye,center).isPresent()) return false;
        }
        return true;
    }

    private static void checkFallLanding(Map<BlockPos,List<Box>> blocks, Vec3d skull) {
        for (var target : List.of(skull,new Vec3d(3.5,5,-2.5))) {
            boolean bow=target.equals(skull);
            double drop=bow ? 13-skull.y : 4;
            Vec3d feet=target.add(0,drop-.08,bow ? .13 : 0), velocity=new Vec3d(0,-.155,bow ? -.08 : 0);
            Box body=Box.of(feet.add(0,.9,0),.6,1.8,.6);
            Vec3d floor=ShipLanding.floorBelow(body,0,p -> bow ? blocks.getOrDefault(p,List.of())
                    : p.equals(BlockPos.ofFloored(target).down()) ? List.of(new Box(0,0,0,1,1,1)) : List.of());
            assert floor!=null && floor.y==target.y : floor;
            assert ShipLanding.damaging(.08,feet.y-floor.y,3,1);
            double fallen=.08;
            for (int tick=0;tick<60 && feet.y>floor.y;tick++) {
                if (velocity.y>-.5) fallen=Math.min(fallen,1);
                Vec3d aim=ShipLanding.glideAim(target,velocity).subtract(feet).multiply(1,0,1).normalize();
                velocity=FlightAvoidance.glide(velocity,aim,.08,1,0);
                feet=feet.add(velocity);
                fallen-=velocity.y;
                assert feet.subtract(target).horizontalLength()<.21;
            }
            assert feet.y<=floor.y && !ShipLanding.damaging(fallen,0,3,1);
        }
        assert !ShipLanding.damaging(.5,2.5,3,1);
        assert ShipLanding.floorBelow(new Box(0,8,0,1,10,1),0,p -> List.of())==null;
    }

    private static void checkServiceBow(Set<BlockPos> hull,Set<BlockPos> chests) {
        var journal = new ExpeditionLog.Trip();
        journal.visited = new HashSet<>();
        var next = new ShipRoute.Point(2000,85,-3000);
        journal.activeHead = next;
        for (var rotation : BlockRotation.values()) {
            var feet = new BlockPos(6,8,0).rotate(rotation);
            var aft = rotation.rotate(Direction.SOUTH);
            var ship = new HashSet<BlockPos>();
            var boxes = new HashSet<BlockPos>();
            hull.forEach(p -> ship.add(p.rotate(rotation)));
            chests.forEach(p -> boxes.add(p.rotate(rotation)));
            var bow = ShipActions.serviceBow(feet,null,ship::contains,boxes::contains);
            assert bow != null && bow.aft() == aft : "Unrecognized mined bow " + rotation;
            assert bow.room().up(6).equals(new BlockPos(6,11,7).rotate(rotation));
            assert ShipActions.serviceBow(bow.room().up(6),null,ship::contains,boxes::contains) == null;
            assert ShipActions.serviceBow(feet,null,ship::contains,p -> false) == null;
            assert ShipActions.serviceBow(feet,null,p -> true,p -> true) == null : "Ambiguous ship";
            journal.recordHead(new ShipRoute.Point(feet.getX(),feet.getY(),feet.getZ()),aft);
            var known = journal.recordedStern(feet);
            assert known == aft && journal.activeHead.equals(next);
            assert bow.equals(ShipActions.serviceBow(feet,known,ship::contains,p -> false));
            assert ShipActions.serviceBow(feet,known,p -> false,p -> true) == null : "Missing roof";
        }
    }

    private static void checkTakeoff() {
        checkLaunchJump(.42,6);
        checkLaunchJump(.62,8); // Jump Boost II
        assert !ShipTakeoff.readyToDeploy(-.1,true) : "Release jump before trying to open the wings again";
        assert ShipTakeoff.readyToDeploy(0,false) : "A flat apex is already high enough";
        assert ShipTakeoff.readyToDeploy(-.4,false) : "No extra jump when already falling";
        checkLaunchBoost();
        checkLaunchClearance();
        var obstacles = new ArrayList<Box>();
        var takeoff = new ShipTakeoff(area -> obstacles.stream().noneMatch(area::intersects));
        var body = new Box(.2,70,.2,.8,71.8,.8);
        var direct = new ShipTakeoff.Course(0, -65);
        var preview = new FlightPreview();
        assert direct.equals(takeoff.choose(body, Vec3d.ZERO, 0, -65, true, preview));
        assert preview.forward.points.size() == 19 && preview.forward.points.getFirst().equals(body.getCenter());
        assert !preview.forward.blocked && preview.detour.points.isEmpty();
        assert !takeoff.canJoinCruise(body.offset(0, 11, 0), Vec3d.ZERO, 0, -65, false);
        assert !takeoff.canJoinCruise(body.offset(8, 1, 0), Vec3d.ZERO, 0, -65, true);
        assert takeoff.canJoinCruise(body.offset(12, 1, 0), Vec3d.ZERO, 0, -65, false);

        // A wall on the route must change the launch heading and delay the turn back.
        obstacles.add(new Box(-4, 70, 2, 4, 94, 3));
        var detour = takeoff.choose(body, Vec3d.ZERO, 0, -65, true, preview);
        assert detour != null && detour.yaw() != 0;
        assert preview.forward.blocked && !preview.detour.blocked && preview.detour.points.size() == 19;
        assert detour.equals(takeoff.choose(body, Vec3d.ZERO, 5, -65, false, preview));
        assert preview.forward.blocked && !preview.detour.points.isEmpty();
        assert !takeoff.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65, false);
        assert takeoff.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65, true);
        assert takeoff.canJoinCruise(body.offset(0, 25, 0), Vec3d.ZERO, 0, -65, false);

        // The player's side clips this thin wall even though the center line misses it.
        obstacles.clear();
        obstacles.add(new Box(.77, 81, 4, .9, 110, 5));
        assert !takeoff.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65, false);
        obstacles.clear();
        obstacles.add(new Box(1.1, 81, 2, 2, 94, 4));
        assert takeoff.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65, false);
        assert !takeoff.canJoinCruise(body.offset(0, 12, 0), new Vec3d(1.5, 0, 0), 0, -65, false);

        // A standing player fits below this ceiling but there is no room for the launch jump.
        obstacles.clear();
        obstacles.add(new Box(-2, 72.5, -2, 2, 73, 2));
        assert takeoff.choose(body, Vec3d.ZERO, 0, -65, true) == null;

        obstacles.clear();
        obstacles.add(new Box(-90,78,-96,40,96,120));
        var launch=takeoff.choose(body,Vec3d.ZERO,0,-65,true);
        assert launch!=null && launch.pitch()==0 : "No level launch underneath a low island";

        var shaft = new ShipTakeoff(area -> area.minY >= 90
                || area.minX >= 0 && area.maxX <= 1 && area.minZ >= 0 && area.maxZ <= 1);
        var vertical = shaft.choose(body, Vec3d.ZERO, 0, -65, true);
        assert vertical != null && vertical.pitch() == -90;
        assert !shaft.canJoinCruise(body.offset(0, 12, 0), Vec3d.ZERO, 0, -65, false);
        assert shaft.canJoinCruise(body.offset(0, 21, 0), Vec3d.ZERO, 0, -65, false);
    }

    private static void checkLaunchJump(double speed,int apexTick) {
        for (int tick=1;tick<=apexTick;tick++) {
            speed = (speed-.08)*.98;
            assert ShipTakeoff.readyToDeploy(speed,tick==1) == (tick==apexTick)
                    : "Wrong wing timing at jump tick "+tick+" of "+apexTick;
        }
    }

    private static void checkLaunchClearance() {
        var direct = new FlightAvoidance.Course(0,-65,true);
        var target = new Vec3d(.5,70,500);
        var preview = new FlightPreview();
        var wall = new Box(1,70,-2,2,79,6);
        Predicate<Box> clear = box -> box.minY >= 70 && !wall.intersects(box);
        // Reproduce a parallel departure with 0.165 blocks to spare and one only 0.01 from the wall.
        for (double x : new double[]{.535,.69}) {
            var takeoff = new ShipTakeoff(clear);
            var deck = Box.of(new Vec3d(x,70.9,.5),.6,1.8,.6);
            var heading = takeoff.choose(deck,new Vec3d(0,-.0784,0),0,-65,true);
            assert heading != null;
            var planner = new FlightAvoidance(clear);
            var body = Box.of(new Vec3d(x,71.412903,.5),.6,.6,.6);
            var first = new FlightAvoidance.Motion(body,new Vec3d(0,-.1393,.002),.08,false,true);
            var course = planner.steerLaunch(first,direct,heading,preview,target);
            assert course.boost() && course.yaw()>0 && !preview.detour.blocked : "No powered exit beside wall: "+course;
            assert preview.detour.points.size()==29 && !planner.followingRoute();
            // Thrust may not be visible yet. Restarting the full delay here predicts a false floor hit.
            var pending = new FlightAvoidance.Motion(body.offset(0,-.201,.005),new Vec3d(0,-.201,.005),.08,true,false);
            assert course.equals(planner.steerLaunch(pending,direct,heading,preview,target));
            assert !preview.detour.blocked;

            var towardsWall = new FlightAvoidance.Motion(body,new Vec3d(.25,-.1393,0),.08,false,true);
            planner.reset();
            assert !planner.steerLaunch(towardsWall,direct,heading,preview,target).boost()
                    : "A real collision must prevent ignition";
            assert planner.launchBlocked() : "Don't retry the same obstructed launch site";
            planner.reset();
            assert !planner.launchBlocked() && planner.steerLaunch(first,direct,heading,null,target).boost();
        }
        // A distant wall appears beyond the ground probe, but within the powered glide.
        var tower = new Box(-2,98,14,3,114,15);
        var planner = new FlightAvoidance(b -> b.minY>=70 && !tower.intersects(b));
        var motion = new FlightAvoidance.Motion(Box.of(new Vec3d(.5,71.412903,.5),.6,.6,.6),
                new Vec3d(0,-.1393,.002),.08,false,true);
        var course = planner.steerLaunch(motion,direct,new ShipTakeoff.Course(0,-65),preview,target);
        assert course.boost() && course.yaw()!=0 && course.pitch()==-65 && preview.forward.blocked
                && !preview.detour.blocked : "Must be able to turn and boost before leaving the deck";
    }

    private static void checkLaunchBoost() {
        // An ordinary jump has only about one block of altitude when the wings open.
        // Waiting for a six-tick unpowered glide to clear the floor suppresses ignition.
        Box body=Box.of(new Vec3d(.5,71.25,.5),.6,.6,.6);
        var motion=new FlightAvoidance.Motion(body,new Vec3d(0,-.17,0),.08,false,true);
        var direct=new FlightAvoidance.Course(0,-65,true);
        var preview=new FlightPreview();
        var planner=new FlightAvoidance(b -> b.minY>=70);
        Vec3d target=new Vec3d(.5,80,500);
        var launch=new ShipTakeoff.Course(0,-65);
        var course=planner.steerLaunch(motion,direct,launch,preview,target);
        assert course.equals(direct) && !preview.forward.blocked : "Failed to ignite on a clear launch: "+course;

        // Follow the side selected on the deck even though the target points at a wall.
        var wall=new Box(-4,70,2,4,96,3);
        var takeoff=new ShipTakeoff(b -> b.minY>=70 && !wall.intersects(b));
        var deck=new Box(.2,70,.2,.8,71.8,.8);
        var selected=takeoff.choose(deck,Vec3d.ZERO,0,-65,true);
        assert selected!=null && selected.yaw()!=0 && takeoff.launchCourse().equals(selected);
        planner=new FlightAvoidance(b -> b.minY>=70 && !wall.intersects(b));
        Vec3d velocity=motion.velocity();
        for (int tick=0;tick<22;tick++) {
            takeoff.updateLaunch(body,true);
            var flying=new FlightAvoidance.Motion(body,velocity,.08,tick>0,tick==0);
            course=planner.steerLaunch(flying,direct,takeoff.launchCourse(),preview,target);
            if (tick==0) {
                assert course.boost() && course.yaw()==selected.yaw();
                assert preview.forward.blocked && !preview.detour.blocked && preview.detour.points.size()==29;
            }
            Vec3d look=Vec3d.fromPolar(course.pitch(),course.yaw());
            velocity=FlightAvoidance.glide(velocity,Vec3d.fromPolar(0,course.yaw()),.08,
                    look.horizontalLengthSquared(),Math.max(0,look.y));
            Box swept=body.stretch(velocity);
            assert swept.minY>=70 && !wall.intersects(swept) : "Hit terrain during the launch handoff";
            body=body.offset(velocity);
            if (tick>=2) velocity=velocity.lerp(look.multiply(1.7),.5);
        }
        assert takeoff.launchCourse()==null && body.minY>82 : "Never cleared the launch site";

        // Terrain can change after the jump. No part of ignition bypasses the ceiling check.
        var roof=new Box(-80,74,-80,80,80,80);
        planner=new FlightAvoidance(b -> b.minY>=70 && !roof.intersects(b));
        course=planner.steerLaunch(motion,direct,launch,preview,target);
        assert !course.equals(direct) && preview.forward.blocked : "Boosted into a low ceiling";

        // Failed launches must remain retryable, including after repeated server corrections.
        for (int attempt=1;attempt<=20;attempt++) {
            assert takeoff.choose(deck,Vec3d.ZERO,0,-65,true)!=null;
            takeoff.updateLaunch(deck.offset(0,.8,0),false);
            assert takeoff.initialJump();
            takeoff.updateLaunch(deck,false);
            assert takeoff.launchCourse()!=null;
            assert !takeoff.canJoinCruise(deck,Vec3d.ZERO,0,-65,false);
        }
        takeoff.updateLaunch(deck.offset(0,1.2,0),true);
        takeoff.updateLaunch(deck.offset(0,2,0),false);
        assert !takeoff.initialJump() && takeoff.launchCourse()!=null : "Reopen mid-boost without waiting for an apex";
        takeoff.updateLaunch(deck.offset(0,12,0),true);
        assert takeoff.launchCourse()==null;
        assert !ShipTakeoff.recovered(5,5,false,true);
        assert !ShipTakeoff.recovered(17,5,false,false);
        assert !ShipTakeoff.recovered(17,5,true,true);
        assert ShipTakeoff.recovered(17,5,false,true);
        assert !ShipTakeoff.recovered(17,32,false,true);
        assert ShipTakeoff.recovered(44,32,false,true);
    }

    private static void checkAirborneShipArrival(BlockPos deck, Predicate<Box> clear) {
        Box body = new Box(1.2, 363.68, .2, 1.8, 364.28, .8).offset(deck.getX(), 0, deck.getZ());
        Vec3d velocity = new Vec3d(0, -.4, 1.2);
        var takeoff = new ShipTakeoff(clear);
        assert takeoff.canJoinCruise(body, velocity, 90, 10, false)
                : "Opening the wings above the ship must release takeoff immediately";
        checkTouchdown(deck.toBottomCenterPos(),20,clear,body,velocity);
    }

    private static void checkBowSafety(Map<BlockPos,List<Box>> blocks, Vec3d skull) {
        assert ShipWalker.onSkull(skull.add(.08,0,.05),skull);
        assert !ShipWalker.onSkull(skull.add(.24,0,0),skull);
        assert !ShipWalker.onSkull(skull.add(0,-.75,0),skull);
        Vec3d resting = new Vec3d(0,-.0784,0);
        assert ShipWalker.stationary(true,resting);
        assert !ShipWalker.stationary(false,resting);
        assert !ShipWalker.stationary(true,resting.add(.035,0,0));
        var idle = net.minecraft.util.PlayerInput.DEFAULT;
        var manual = ShipWalker.withSneak(idle,false);
        assert manual.sneak() && ShipWalker.withSneak(manual,true) == manual;
        assert ShipWalker.withSneak(idle,true) == idle : "release only automatic sneak for inventory";
        assert ShipWalker.withSneak(idle,false).sneak() : "resume after inventory";
        var walking = new net.minecraft.util.PlayerInput(true,false,false,false,false,false,false);
        assert ShipWalker.withSneak(walking,true).sneak() : "protect moving players at the edge";
        assert ShipWalker.still(true,true,resting);
        assert !ShipWalker.still(true,false,resting);
        assert !ShipWalker.still(false,true,resting);
        assert !ShipWalker.still(true,true,resting.add(.035,0,0));
        assert !ShipWalker.still(true,true,new Vec3d(0,.3,0));

        BlockPos head=BlockPos.ofFloored(skull);
        Box falling=Box.of(skull.add(0,3,0),.6,.6,.6);
        Vec3d floor=ShipLanding.floorBelow(falling,head.getY()-2,p -> blocks.getOrDefault(p,List.of()));
        assert !ShipLanding.offBow(head.getY(),floor) : "Interrupted a planned drop onto the skull";
        for (Direction side : new Direction[]{Direction.NORTH,Direction.EAST,Direction.WEST}) {
            Box displaced=falling.offset(Vec3d.of(side.getVector()).multiply(1.2));
            floor=ShipLanding.floorBelow(displaced,head.getY()-2,p -> blocks.getOrDefault(p,List.of()));
            assert ShipLanding.offBow(head.getY(),floor) : "Failed to recover over the void";
        }
        assert !ShipLanding.offBow(head.getY(),head.toBottomCenterPos()) : "The placed support is safe";
        assert ShipLanding.offBow(head.getY(),head.down(30).toBottomCenterPos());
    }

    private record Bow(Map<BlockPos,BlockState> blocks) implements BlockView {
        public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        public BlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos,Blocks.AIR.getDefaultState()); }
        public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        public int getBottomY() { return 0; }
        public int getHeight() { return 256; }

        BlockHitResult ray(Vec3d eyes, Vec3d end) {
            return raycast(new RaycastContext(eyes,end,RaycastContext.ShapeType.OUTLINE,
                    RaycastContext.FluidHandling.NONE,ShapeContext.absent()));
        }

        BlockHitResult support(BlockPos head, Vec3d eyes) {
            return ShipActions.supportHit(this,head,eyes,ShapeContext.absent(),p -> true);
        }
    }

    private static void checkBoxUnderBeam() {
        var box = new BlockPos(1,136,0);
        var beam = box.west().up();
        var deck = new Bow(Map.of(box,Blocks.SHULKER_BOX.getDefaultState(),beam,Blocks.PURPUR_PILLAR.getDefaultState()));
        var eyes = new Vec3d(.115,137.62,1.594);
        assert deck.ray(eyes,box.toCenterPos()).getBlockPos().equals(beam);
        var hit = ShipActions.exposedFace(box,deck.getBlockState(box).getOutlineShape(deck,box),point -> {
            var ray = deck.ray(eyes,point);
            return ray.getType() == HitResult.Type.BLOCK && ray.getBlockPos().equals(box) ? ray : null;
        });
        assert hit != null : "The reachable lower face of a supply box was missed";
    }

    private static void checkSupportAim(Map<BlockPos,BlockState> template) {
        var origin = new BlockPos(6,8,0);
        var head = new BlockPos(-36,78,21);
        for (BlockRotation rotation : BlockRotation.values()) {
            var bow = new Bow(new HashMap<>());
            template.forEach((p,state) -> bow.blocks.put(head.add(p.subtract(origin).rotate(rotation)),state.rotate(rotation)));
            Direction aft = rotation.rotate(Direction.SOUTH);
            BlockPos target = head.down(), pillar = target.offset(aft);
            assert bow.getBlockState(pillar).isOf(Blocks.PURPUR_PILLAR);
            var skull = bow.getBlockState(head).getCollisionShape(bow,head).getBoundingBox().offset(head);
            var eyes = skull.getCenter().withAxis(Direction.Axis.Y,skull.maxY+1.27)
                    .subtract(Vec3d.of(aft.getVector()).multiply(.22));
            var center = pillar.toCenterPos().subtract(Vec3d.of(aft.getVector()).multiply(.499));
            var blocked = bow.ray(eyes,center);
            assert blocked.getBlockPos().equals(head) : "The skull hides the center of the pillar face";
            var corner = center.add(0,.44,0).add(Vec3d.of(aft.rotateYClockwise().getVector()).multiply(.44));
            var exposed = bow.ray(eyes,corner);
            assert exposed.getBlockPos().equals(pillar) && exposed.getSide()==aft.getOpposite();
            assert ShipActions.supportRay(bow,head,eyes,corner,ShapeContext.absent()).getPos().equals(exposed.getPos());
            assert ShipActions.supportHit(bow,head,eyes,ShapeContext.absent(),p -> false)==null : "Out of reach";
            for (int dx=-19; dx<=19; dx++) {
                for (int dz=-19; dz<=19; dz++) {
                    if (dx*dx+dz*dz>=400) continue;
                    var eye = eyes.add(dx/100.0,0,dz/100.0);
                    var hit = bow.support(head,eye);
                    assert hit != null && hit.getBlockPos().equals(pillar) && hit.getSide()==aft.getOpposite()
                            : "Missed the pillar behind the skull from "+eye+" on "+rotation;
                    assert hit.getPos().distanceTo(center)<.02 : "The hidden face center should be usable";
                    var delta = hit.getPos().subtract(eye);
                    float yaw = (float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
                    float pitch = (float)-Math.toDegrees(Math.atan2(delta.y,delta.horizontalLength()));
                    var end = eye.add(Vec3d.fromPolar(pitch,yaw).multiply(4.5));
                    var actual = ShipActions.supportRay(bow,head,eye,end,ShapeContext.absent());
                    assert actual.getType()==HitResult.Type.BLOCK && actual.getBlockPos().offset(actual.getSide()).equals(target)
                            : "View missed the planned face from "+eye+" on "+rotation+" aiming at "+hit+" but hit "+actual;
                    assert actual.getPos().distanceTo(hit.getPos())<.005 : "Sent view and click point disagree";
                    assert ShipActions.aimedSupport(null,hit,actual,true)==null : "The first tick must only aim";
                    assert ShipActions.aimedSupport(hit,hit,actual,false)==null : "Rotation has not been sent";
                    assert ShipActions.aimedSupport(hit,hit,blocked,true)==null : "The skull must not be the anchor";
                    assert ShipActions.aimedSupport(blocked,hit,actual,true)==null : "Changed target needs a new aim tick";
                    assert ShipActions.aimedSupport(hit,hit,actual.withSide(Direction.UP),true)==null;
                    assert ShipActions.aimedSupport(hit,hit,actual,true)==actual : "Use the intersection with the sent view";
                }
            }
            var original = bow.blocks.put(head,Blocks.STONE.getDefaultState());
            assert bow.support(head,eyes)==null : "A solid block cannot be ignored in place of a skull";
            bow.blocks.put(head,original);
            bow.blocks.remove(pillar);
            assert bow.support(head,eyes)==null : "The skull alone cannot serve as a support";
            var other = target.offset(aft.getOpposite());
            bow.blocks.put(other,Blocks.END_STONE.getDefaultState());
            var alternate = bow.support(head,eyes);
            assert alternate != null && alternate.getBlockPos().equals(other) && alternate.getSide()==aft;
        }
    }

    private static void checkReturnFlights(Vec3d deck, Vec3d skull, Predicate<Box> clear) {
        Vec3d sliding = new Vec3d(1.4,-.1,0);
        Vec3d past = new Vec3d(2,1.5,0);
        assert ShipLanding.missed(past,sliding,false,true,true,false,true);
        assert !ShipLanding.missed(past,sliding.negate(),false,true,true,false,true);
        assert ShipLanding.missed(past,sliding,true,false,true,false,false);
        assert !ShipLanding.missed(past,Vec3d.ZERO,true,false,true,false,false);
        assert ShipLanding.missed(new Vec3d(7,0,0),Vec3d.ZERO,true,false,false,false,false);
        assert ShipLanding.missed(new Vec3d(1,-2,0),new Vec3d(0,-.3,0),false,false,true,false,false);
        assert !ShipLanding.missed(new Vec3d(1,4,0),Vec3d.ZERO,true,false,true,true,false);
        assert ShipLanding.missed(new Vec3d(1,-8,0),Vec3d.ZERO,true,false,true,true,false);
        assert !ShipLanding.readyToDescend(15,true,false);
        assert !ShipLanding.readyToDescend(15,false,true);
        assert !ShipLanding.readyToDescend(8,false,false);

        checkReturnFlight(deck,20,clear,past,sliding,16);
        Vec3d supply = new BlockPos(-54,70,231).toBottomCenterPos();
        checkReturnFlight(supply,35,box -> box.minY>=supply.getY(),past,sliding,30);
        // Knockback below the bow requires opening and boosting before climbing back.
        checkReturnFlight(skull,20,clear,new Vec3d(0,-1.5,-2),new Vec3d(0,-.28,-.35),0);
    }

    private static void checkReturnFlight(Vec3d site, double offset, Predicate<Box> clear, Vec3d displacement,
                                          Vec3d velocity, int burn) {
        Box body=Box.of(site.add(displacement).add(0,.3,0),.6,.6,.6);
        var avoidance=new FlightAvoidance(clear);
        for (int tick=0;tick<150;tick++) {
            if (ShipLanding.readyToDescend(body.minY-site.y,burn>0,avoidance.followingRoute())) {
                checkTouchdown(site,offset,clear,body,velocity);
                return;
            }
            Vec3d delta=site.subtract(body.getCenter());
            float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
            var course=avoidance.steerLaunch(new FlightAvoidance.Motion(body,velocity,.08,burn>0,burn==0),
                    new FlightAvoidance.Course(yaw,-70,true),null,null,site);
            if (course.boost() && burn==0) burn=24;
            Vec3d look=Vec3d.fromPolar(course.pitch(),course.yaw());
            velocity=FlightAvoidance.glide(velocity,Vec3d.fromPolar(0,course.yaw()),.08,
                    look.horizontalLengthSquared(),Math.max(0,look.y));
            assert clear.test(body.stretch(velocity)) : "Hit terrain returning to "+site;
            body=body.offset(velocity);
            if (burn>0) {
                velocity=velocity.lerp(look.multiply(1.7),.5);
                burn--;
            }
        }
        throw new AssertionError("Failed to climb for a new approach to "+site);
    }

    private static void checkTouchdown(Vec3d deck, double offset, Predicate<Box> clear, Box body, Vec3d velocity) {
        double eyeHeight = .4;

        var avoidance = new FlightAvoidance(clear);
        boolean low = false;
        for (int tick = 0; tick < 1800; tick++) {
            Vec3d eyes = body.getCenter().withAxis(Direction.Axis.Y, body.minY + eyeHeight);
            double horizontal = eyes.subtract(deck).horizontalLength();
            Vec3d relative = eyes.subtract(deck).add(0,-eyeHeight,0);
            assert !ShipLanding.missed(relative,velocity,false,true,low,false,false)
                    : "Unnecessary second approach at "+relative+" toward "+deck;
            low |= ShipLanding.enterLow(horizontal, eyes.y, deck.getY(), offset);
            Vec3d delta = ShipLanding.lock(deck, low ? 0 : offset, eyes.y).subtract(eyes);
            float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalLength()));
            var course = avoidance.steer(new FlightAvoidance.Motion(body, velocity, .08, false, false),
                    new FlightAvoidance.Course(yaw, pitch, false),
                    new FlightAvoidance.Landing(deck, offset, low, eyeHeight));
            Vec3d look = Vec3d.fromPolar(course.pitch(), course.yaw());
            velocity = FlightAvoidance.glide(velocity, Vec3d.fromPolar(0, course.yaw()), .08,
                    look.horizontalLengthSquared(), Math.max(0, look.y));
            body = body.offset(velocity);
            if (body.minY <= deck.getY()) {
                assert low && body.getCenter().subtract(deck).horizontalLength() <= 1.25
                        : "Missed the ship landing cell";
                Box resting = body.offset(0, deck.getY() - body.minY, 0);
                assert clear.test(resting) && !clear.test(resting.offset(0, -.01, 0)) : "No deck beneath player at "+deck;
                return;
            }
            assert clear.test(body) : "Hit the ship before reaching "+deck+" at "+body;
        }
        throw new AssertionError("Still circling above the ship after the takeoff timeout");
    }

    private static void checkCruiseAvoidance() {
        checkIslandAscent();
        flyPastTower(false);
        flyPastTower(true);
        checkLandingPrediction();
        checkCruiseRoute();
        checkRouteRefresh();
        checkCruiseHorizon();
        flyPastWall(new Box(-66,0,78,66,260,238),true);
        flyPastWall(new Box(-66,0,78,66,260,238),false);
        flyPastWall(new Box(-192,-100,78,192,340,238),true);
        flyPastWall(new Box(-256,0,78,256,165,238),true);
        flyPastWall(new Box(-256,0,78,256,165,238),false);
        checkSmallCorrection();

        var body = new Box(-.3, 102, -.3, .3, 102.6, .3);
        var motion = new FlightAvoidance.Motion(body, new Vec3d(0, -.45, 1.2), .08, false, false);
        var direct = new FlightAvoidance.Course(0, 20, false);
        var approach = new FlightAvoidance(area -> area.minY >= 100);
        // The landing surface is a valid destination. Seeing the same floor en route requires a turn.
        var landing = new FlightAvoidance.Landing(new Vec3d(0, 100, 6.5),20,true,.4);
        var preview = new FlightPreview();
        assert approach.steer(motion, direct, landing, preview).equals(direct) : "Avoided the intended touchdown";
        assert !approach.avoiding() : "The landing surface should not request obstacle priority";
        assert !preview.forward.blocked && preview.forward.points.size() < 29 && preview.detour.points.isEmpty();
        approach.reset();
        assert !approach.steer(motion, direct, null).equals(direct) : "Ignored terrain below a descending glide";
        assert approach.avoiding();
        approach.reset();
        assert !approach.avoiding();

        var blind = new FlightAvoidance(area -> false);
        assert !blind.steer(motion, new FlightAvoidance.Course(0, -65, true), null).boost()
                : "Fired a rocket without a clear escape";
    }

    private static void checkIslandAscent() {
        // The destination lies deeper under the island. The nearest sky is to the
        // side, and a second case puts solid terrain between us and that opening.
        Box roof=new Box(-136,54,-150,24,78,250);
        Box rib=new Box(7,0,-10,11,55,160);
        Box longRib=new Box(7,-16,-29,11,55,161);
        flyFromUnderIsland(roof,List.of(roof),44,.85,false);
        flyFromUnderIsland(roof,List.of(roof,rib),44,.85,false);
        flyFromUnderIsland(roof,List.of(roof,longRib),44,.85,false);
        flyFromUnderIsland(roof,List.of(roof,rib),44,.85,true);
        flyFromUnderIsland(roof,List.of(roof),50,1.4,false);
        flyFromUnderIsland(roof,List.of(roof),51.4,1.45,false);
        flyFromUnderIsland(roof,List.of(roof,longRib),51.4,1.45,false);
    }

    private static void flyFromUnderIsland(Box roof,List<Box> terrain,double startY,double speedY,boolean approaching) {
        Box body=Box.of(new Vec3d(0,startY,0),.6,.6,.6);
        Vec3d velocity=new Vec3d(0,speedY,1.1);
        var planner=new FlightAvoidance(b -> terrain.stream().noneMatch(b::intersects));
        var preview=new FlightPreview();
        Vec3d target=approaching ? new Vec3d(0,80,12) : new Vec3d(0,80,900);
        var landing=approaching ? new FlightAvoidance.Landing(target,20,false,.4) : null;
        boolean climbed=false, escaped=false, sawExit=false;
        int burn=8, cooldown=0;
        for (int tick=0;tick<160;tick++) {
            Vec3d p=body.getCenter(), delta=target.subtract(p);
            float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
            float pitch=approaching ? (float)-Math.toDegrees(Math.atan2(target.y+20-p.y,delta.horizontalLength())) : -65;
            if (!approaching && tick==6) pitch=0; // A brief level command must not discard the escape.
            var direct=new FlightAvoidance.Course(yaw,pitch,true);
            var course=planner.steer(new FlightAvoidance.Motion(body,velocity,.08,burn>0,cooldown==0 && burn==0),
                    direct,landing,preview,approaching ? null : target);
            if (!preview.route.isEmpty()) {
                for (int i=1;i<preview.route.size();i++) for (Box obstacle:terrain)
                    assert obstacle.expand(.3).raycast(preview.route.get(i-1),preview.route.get(i)).isEmpty()
                            : "Planned a shortcut through the island: "+preview.route;
                Vec3d exit=preview.route.getLast();
                if (exit.y>roof.maxY && exit.x>roof.maxX) sawExit=true;
            }
            if (sawExit && p.x<roof.maxX && p.y<roof.minY)
                assert !preview.route.isEmpty() : "Released the escape under the overhang";
            if (tick==45) assert sawExit : "Did not plan to the nearby opening above the island: "+terrain;
            if (p.x>roof.maxX+.3) escaped=true;
            if (p.y>roof.maxY+4 && escaped && course.equals(direct)) { climbed=true; break; }
            if (course.boost() && burn==0 && cooldown==0) burn=22;
            Vec3d look=Vec3d.fromPolar(course.pitch(),course.yaw());
            velocity=FlightAvoidance.glide(velocity,Vec3d.fromPolar(0,course.yaw()),.08,
                    look.horizontalLengthSquared(),Math.max(0,look.y));
            assert terrain.stream().noneMatch(body.stretch(velocity)::intersects) : "Flew into the island at "+p+" "+course;
            body=body.offset(velocity);
            if (burn>0) {
                velocity=velocity.lerp(look.multiply(1.7),.5);
                if (--burn==0) cooldown=10;
            } else if (cooldown>0) cooldown--;
        }
        assert sawExit && climbed : "Never cleared the island to resume climbing: "+body;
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
        assert planner.avoiding() : "An actual landing correction should request obstacle priority";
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

    private static void checkRouteRefresh() {
        // New chunks reveal a dead end. A* has to search back through the opening
        // while the player can still follow the current leg.
        int[] limit = {64};
        var walls = new ArrayList<>(List.of(new Box(-25,0,68,25,200,72),
                new Box(-25,0,-16,-22,200,68),new Box(22,0,-16,25,200,68)));
        var route = new FlightRoute(b -> b.maxZ<limit[0] && b.minY>98 && b.maxY<103
                && walls.stream().noneMatch(b::intersects),p -> p.z<limit[0]);
        var preview = new FlightPreview();
        Vec3d target = new Vec3d(0,100,500);
        Box body = Box.of(new Vec3d(0,100,0),.6,.6,.6);
        var initial = route.update(body,target,false,preview);
        assert initial!=null && initial.z==56;
        limit[0]=148;
        body=body.offset(0,0,34);
        boolean replaced=false;
        for (int i=0;i<60;i++) {
            preview.clear();
            var next = route.update(body,target,false,preview);
            assert next!=null && preview.route.get(1).equals(next) : "Dropped a valid leg while replanning";
            if (next.z<0) { replaced=true; break; }
            assert next.equals(initial);
        }
        assert replaced : "Failed to replace the old leg";

        // A change inside a previously clear segment invalidates only its blocked tail.
        walls.add(new Box(-25,0,10,25,200,12));
        preview.clear();
        var prefix = route.update(body,target,false,preview);
        assert prefix!=null && prefix.z>12 && prefix.z<34 && preview.route.size()==2
                : "Followed an obstructed old route: "+preview.route;
        preview.clear();
        assert route.update(body,new Vec3d(0,100,55),false,preview).z==55 : "Retained the wrong destination";
    }

    private static void checkCruiseHorizon() {
        // Long-range probing must not steer away from unloaded chunks or change
        // the normal 28-tick preview. Keep the near-field collision checks active.
        var body=Box.of(new Vec3d(0,120,0),.6,.6,.6);
        Vec3d target=new Vec3d(0,120,1200);
        var direct=new FlightAvoidance.Course(0,0,false);
        var motion=new FlightAvoidance.Motion(body,new Vec3d(0,0,1.7),.08,true,false);
        var preview=new FlightPreview();
        int[] queries={0};
        var planner=new FlightAvoidance(b -> { queries[0]++; return b.maxZ<84; },p -> p.z<84);
        for (int tick=0;tick<8;tick++) {
            queries[0]=0;
            assert planner.steer(motion,direct,null,preview,target).equals(direct);
            assert preview.route.isEmpty() && !preview.forward.blocked && preview.forward.points.size()==29;
            assert queries[0]<=70 : "Repeated the direct prediction for a cruise probe";
        }
        var near=new FlightAvoidance(b -> b.maxZ<36,p -> p.z<36);
        near.steer(motion,direct,null,preview,target);
        assert preview.forward.blocked : "Short-range collision checks ignored an unloaded chunk";
    }

    private static void flyPastWall(Box wall,boolean powered) {
        // The projected chunk edge starts INSIDE the wall. Keep flying along its side
        // as more chunks arrive, without dropping the route between planning windows.
        Vec3d target = new Vec3d(0,120,1200);
        Vec3d[] center = {new Vec3d(0,120,0)};
        var planner = new FlightAvoidance(b -> Math.abs(b.minX-center[0].x)<112 && Math.abs(b.maxX-center[0].x)<112
                && Math.abs(b.minZ-center[0].z)<112 && Math.abs(b.maxZ-center[0].z)<112 && !b.intersects(wall),
                p -> Math.abs(p.x-center[0].x)<112 && Math.abs(p.z-center[0].z)<112);
        var preview = new FlightPreview();
        Vec3d velocity = new Vec3d(0,0,1.7);
        boolean routed = false, rejoined = false;
        for (int tick=0;tick<520 && center[0].z<300;tick++) {
            Vec3d p = center[0], delta = target.subtract(p);
            Box body = Box.of(p,.6,.6,.6);
            float yaw = (float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
            var direct = new FlightAvoidance.Course(yaw,0,false);
            var course = planner.steer(new FlightAvoidance.Motion(body,velocity,.08,powered,false),direct,null,preview,target);
            if (!preview.route.isEmpty()) {
                routed = true;
                assert preview.route.getFirst().equals(body.getCenter());
                for (int i=1;i<preview.route.size();i++)
                    assert wall.expand(.3).raycast(preview.route.get(i-1),preview.route.get(i)).isEmpty()
                            : "Route crossed wall at "+tick+" "+preview.route;
            }
            if (tick==10) assert routed : "Waited until the wall was inside the short turn prediction";
            if (routed && wall.expand(.3).raycast(p,new Vec3d(target.x,p.y,target.z)).isPresent())
                assert !preview.route.isEmpty() : "Lost the route while bypassing the wall at "+tick+" "+p;
            if (p.z>wall.maxZ && preview.route.isEmpty() && course.equals(direct)) rejoined=true;
            Vec3d look=Vec3d.fromPolar(course.pitch(),course.yaw());
            velocity=FlightAvoidance.glide(velocity,Vec3d.fromPolar(0,course.yaw()),.08,
                    look.horizontalLengthSquared(),Math.max(0,look.y));
            assert !body.stretch(velocity).intersects(wall) : "Hit the wall at "+tick+" "+p;
            center[0]=p.add(velocity);
            if (powered) velocity=velocity.lerp(look.multiply(1.7),.5);
        }
        assert rejoined && center[0].z>=300 : "Failed to pass the wall and resume cruise: "+center[0];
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

    private static void checkDescent(List<Box> bowRod) {
        var solid = List.of(new Box(0,0,0,1,1,1));
        var full = search(Map.of(BlockPos.ORIGIN,solid));
        Vec3d start = BlockPos.ORIGIN.up().toBottomCenterPos();
        for (Direction direction : Direction.Type.HORIZONTAL) {
            Vec3d axis = Vec3d.of(direction.getVector());
            Vec3d side = Vec3d.of(direction.rotateYClockwise().getVector());
            Vec3d target = start.add(axis.multiply(.97)).add(0,-4.25,0);
            var align = ShipWalker.steer(start,target,start.add(axis.multiply(.74)).add(side.multiply(.1)),Vec3d.ZERO,true,full);
            assert align.sneak() && align.aim().dotProduct(side)<0;
            var step = ShipWalker.steer(start,target,start.add(axis.multiply(.74)),Vec3d.ZERO,true,full);
            assert !step.sneak() && step.aim().dotProduct(axis)>0;
            var coast = ShipWalker.steer(start,target,start.add(axis.multiply(.81)),axis.multiply(.1),true,full);
            assert coast.aim().horizontalLength()==0;
            var brake = ShipWalker.steer(start,target,start.add(axis.multiply(.86)).add(0,-.2,0),axis.multiply(.1),false,full);
            assert brake.aim().dotProduct(axis)<0 && !brake.jump();

            // The vanilla bow rod sits on a full block, one level above the next floor.
            BlockPos mount = BlockPos.ORIGIN.down().offset(direction);
            var blocks = Map.of(BlockPos.ORIGIN,solid,BlockPos.ORIGIN.up(),bowRod,mount,solid,mount.offset(direction),solid);
            var terrain = new ShipPathfinder(p -> blocks.getOrDefault(p,List.of()),p -> false);
            Vec3d rod = start.add(0,1,0), next = mount.up().toBottomCenterPos(), skull = next.add(axis);
            Vec3d lip = rod.add(axis.multiply(.39));
            assert ShipWalker.unexpectedDrop(start,next,lip);
            assert !ShipWalker.unexpectedDrop(start,start,start.add(0,.5,0));
            assert terrain.path(lip,skull,mount,Set.of()).equals(List.of(rod,next,skull));
            assert terrain.walkable(lip,next,false);
            assert ShipWalker.steer(rod,next,rod,Vec3d.ZERO,true,terrain).sneak();
            assert ShipWalker.steer(rod,next,lip.add(side.multiply(.10)),Vec3d.ZERO,true,terrain).sneak();
            var leave = ShipWalker.steer(rod,next,lip,Vec3d.ZERO,true,terrain);
            assert !leave.sneak() && leave.aim().dotProduct(axis)>0 && !leave.jump() : "Stuck on end rod "+direction;
            // Landing on the wider base must reactivate crouching until its own edge.
            assert ShipWalker.steer(rod,next,start.add(axis.multiply(.54)),Vec3d.ZERO,true,terrain).sneak();
            assert !ShipWalker.steer(rod,next,start.add(axis.multiply(.74)),Vec3d.ZERO,true,terrain).sneak();
            assert !terrain.walkable(lip,next.add(side),false) : "Missing floor must not permit a drop";
        }
    }

    private static ShipPathfinder search(Map<BlockPos,List<Box>> blocks) {
        return new ShipPathfinder(p -> blocks.getOrDefault(p,List.of()));
    }
}
