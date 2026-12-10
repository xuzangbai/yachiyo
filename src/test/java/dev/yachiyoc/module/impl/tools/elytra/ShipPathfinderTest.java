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
            }
        }
        var skull = blocks.get(new BlockPos(6,8,0)).getFirst();
        var target = new Vec3d(6.5,8+skull.maxY,skull.getCenter().z-.22);
        var mount = new BlockPos(6,8,1);
        var deck = new Vec3d(6.5,11,7.5);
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
