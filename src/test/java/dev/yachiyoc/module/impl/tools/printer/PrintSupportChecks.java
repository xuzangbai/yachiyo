package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Facing;
import dev.yachiyoc.module.impl.tools.printer.PrintPlanner.Plan;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.SlabType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;

import java.util.function.Predicate;

final class PrintSupportChecks {
    private static final Plan PLAIN = new Plan(null, BlockPos.ORIGIN, Direction.NORTH, 0, 0, false, null);

    static void verify() {
        movingSlab();
        // Looking down on the lower step while below the upper step's top.
        var stairs = VoxelShapes.union(VoxelShapes.cuboid(0, 0, 0, 1, .5, 1),
                VoxelShapes.cuboid(0, .5, 0, .5, 1, 1));
        assert visible(stairs, new Vec3d(.8, .9, -2), Direction.UP, 4,
                p -> p.x > .5 && Math.abs(p.y - .5) < 1e-6);

        var front = new Vec3d(.5, .5, -2);
        var posts = VoxelShapes.union(VoxelShapes.cuboid(0, 0, .4, .0625, 1, .6),
                VoxelShapes.cuboid(.9375, 0, .4, 1, 1, .6));
        assert visible(posts, front, Direction.NORTH, 4, p -> p.x > .9375);
        assert !visible(posts, front, Direction.NORTH, 4, p -> p.x > .2 && p.x < .8);

        var cube = VoxelShapes.fullCube();
        var nearEdge = new Vec3d(1.12, .62, -.32);
        assert cube.raycast(nearEdge, BlockPos.ORIGIN.toCenterPos(), BlockPos.ORIGIN).getSide() == Direction.NORTH;
        assert visible(cube, nearEdge, Direction.EAST, 4, p -> true);
        assert !visible(cube, new Vec3d(1, .62, -.32), Direction.EAST, 4, p -> true);
        assert PrintPlanner.probeFaces(cube, BlockPos.ORIGIN, Direction.EAST, new Vec3d(1, .62, -.32),
                4, true, (face, point) -> PLAIN) == PLAIN;
        assert PrintPlanner.probeFaces(cube, BlockPos.ORIGIN, Direction.EAST, new Vec3d(.999, .62, -.32),
                4, true, (face, point) -> PLAIN) == null;
        assert !visible(cube, new Vec3d(.545, .62, -.32), Direction.EAST, 4, p -> true);
        assert !visible(cube, new Vec3d(.545, .62, -2.5), Direction.EAST, 4, p -> true);
        var left = new Box(-1, -1, -.05, .94, 2, -.01);
        var bottom = new Box(-1, -1, -.05, 2, .94, -.01);
        assert visible(cube, front, Direction.NORTH, 4, p -> p.x > .94 && p.y > .94, left, bottom);
        assert !visible(cube, front, Direction.NORTH, 4, p -> true, new Box(-1, -1, -.05, 2, 2, -.01));
        assert !visible(cube, front, Direction.SOUTH, 4, p -> true);
        // Near the reach limit, only the projection onto the face is close enough.
        var eye = new Vec3d(.34, .63, -4);
        assert visible(cube, eye, Direction.NORTH, 4.00001, p -> true);
        assert !visible(cube, eye, Direction.NORTH, 3.99, p -> true);

        // Keep both side-hit heights available for upper/lower slabs and stairs.
        assert visible(cube, front, Direction.NORTH, 4, p -> p.y > .1 && p.y < .4);
        assert visible(cube, front, Direction.NORTH, 4, p -> p.y > .6 && p.y < .9);

        var correction = new Plan(null, BlockPos.ORIGIN, Direction.NORTH, 0, 0, false, new Facing(90, 0));
        var crouch = new Plan(null, BlockPos.ORIGIN, Direction.NORTH, 0, 0, true, null);
        assert PrintPlanner.cost(PLAIN, false) < PrintPlanner.cost(correction, false);
        assert PrintPlanner.cost(correction, false) < PrintPlanner.cost(crouch, false);
        assert PrintPlanner.cost(crouch, true) < PrintPlanner.cost(correction, true);
        assert PrintPlanner.probeFaces(cube, BlockPos.ORIGIN, Direction.NORTH, front, 4,
                (face, point) -> point.y < .4 ? PLAIN : correction) == PLAIN;
        int[] attempts = { 0 };
        assert PrintPlanner.probeFaces(posts, BlockPos.ORIGIN, Direction.NORTH, front, 4, (face, point) -> {
            attempts[0]++;
            return correction;
        }) == correction;
        assert attempts[0] > 1 && attempts[0] <= 32;
    }

    // A side hit must stay on the intended half even when the eye moves across the seam.
    private static void movingSlab() {
        var pos = new BlockPos(4, 82, 12);
        var shape = VoxelShapes.fullCube();
        for (var type : new SlabType[]{SlabType.BOTTOM, SlabType.TOP}) {
            var state = Blocks.BIRCH_SLAB.getDefaultState().with(Properties.SLAB_TYPE, type);
            for (var eye : new Vec3d[]{new Vec3d(4.5, 82.5, 10), new Vec3d(7, 82.5, 12.5)}) {
                var ray = PrintPlanner.airPoint(pos, state, eye).subtract(eye).normalize().multiply(4);
                for (double error : new double[]{-.15, 0, .15}) {
                    var actual = eye.add(0, error, 0);
                    var hit = shape.raycast(actual, actual.add(ray), pos);
                    assert hit != null && hit.getSide().getAxis().isHorizontal();
                    assert (hit.getPos().y - pos.getY() > .5) == (type == SlabType.TOP);
                }
            }
        }
    }

    private static boolean visible(VoxelShape shape, Vec3d eye, Direction required, double reach,
                                   Predicate<Vec3d> accept, Box... obstacles) {
        return PrintPlanner.probeFaces(shape, BlockPos.ORIGIN, required, eye, reach, (face, point) -> {
            var hit = shape.raycast(eye, eye.add(point.subtract(eye).multiply(1.01)), BlockPos.ORIGIN);
            if (hit == null || hit.getSide() != face || hit.isInsideBlock()) return null;
            for (Box obstacle : obstacles)
                if (obstacle.raycast(eye, hit.getPos()).isPresent()) return null;
            return accept.test(hit.getPos()) ? PLAIN : null;
        }) != null;
    }
}
