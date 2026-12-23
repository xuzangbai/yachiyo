package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PillarBlock;

import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

final class ShipLanding {
    // Use the top of the first collision surface under the feet, including slabs
    // and wall heads. A ship's heightmap sees the roof even from inside the shaft.
    static Vec3d floorBelow(Box body, int bottom, Function<BlockPos,List<Box>> shapes) {
        Vec3d feet = body.getCenter().withAxis(Direction.Axis.Y,body.minY);
        Vec3d best = null;
        for (int y=MathHelper.floor(body.minY); y>=bottom; y--) {
            if (best!=null && y+2 < best.y) break;
            for (int x=MathHelper.floor(body.minX); x<=MathHelper.floor(body.maxX); x++)
                for (int z=MathHelper.floor(body.minZ); z<=MathHelper.floor(body.maxZ); z++) {
                    BlockPos pos=new BlockPos(x,y,z);
                    for (Box shape : shapes.apply(pos)) {
                        Box box=shape.offset(pos);
                        if (box.maxY>feet.y+.00001 || box.minX>=body.maxX || box.maxX<=body.minX
                                || box.minZ>=body.maxZ || box.maxZ<=body.minZ) continue;
                        double marginX=Math.min(.2,box.getLengthX()/2), marginZ=Math.min(.2,box.getLengthZ()/2);
                        Vec3d top=new Vec3d(MathHelper.clamp(feet.x,box.minX+marginX,box.maxX-marginX),box.maxY,
                                MathHelper.clamp(feet.z,box.minZ+marginZ,box.maxZ-marginZ));
                        if (best==null || top.y>best.y || top.y==best.y && top.squaredDistanceTo(feet)<best.squaredDistanceTo(feet))
                            best=top;
                    }
                }
        }
        return best;
    }

    static boolean damaging(double fallen, double remaining, double safeDistance, double multiplier) {
        return (fallen + remaining + 1.0e-6 - safeDistance) * multiplier >= 1;
    }

    // The tick after a glide touches down can have onGround=false even while
    // the feet still rest exactly on the collision surface. Do not re-open there.
    static boolean touchingFloor(double feetY, Vec3d floor) {
        return floor != null && Math.abs(feetY-floor.y) < 1.0e-4;
    }

    static Vec3d glideAim(Vec3d anchor, Vec3d velocity) {
        // Counter lateral momentum before crossing the landing point.
        return anchor.subtract(velocity.multiply(4,0,4));
    }

    static boolean missed(Vec3d offset, Vec3d velocity, boolean grounded, boolean gliding,
                          boolean low, boolean bow, boolean boosted) {
        double distance = offset.horizontalLength();
        boolean movingAway = offset.x*velocity.x + offset.z*velocity.z > 0;
        boolean sweptAway = distance > 1.25 && movingAway && (boosted || velocity.horizontalLength() > .45);
        if (grounded) {
            // The raised beam above the skull is a valid place to resume walking.
            return sweptAway || distance > 4 || offset.y < -1 || offset.y > (bow ? 5 : 2);
        }
        if (velocity.y < 0 && offset.y < -1 && (!gliding || distance <= 8)) return true;
        if (sweptAway && distance <= 8 && offset.y < 4) return true;
        return low && (offset.y < -1 || distance > 8);
    }

    static boolean readyToDescend(double heightAboveTarget, boolean boosted, boolean avoiding) {
        return heightAboveTarget >= 12 && !boosted && !avoiding;
    }

    static boolean offBow(int headY, Vec3d floor) {
        // The intended drop onto the skull, and the shorter one onto its
        // support after mining, both have a collision surface at bow height.
        return floor == null || floor.y < headY - .5;
    }

    // Vanilla ship.nbt, relative to the roof landing cell (6,11,7).
    static boolean mast(BlockPos deck, Direction aft, BlockPos p, BlockState state) {
        if (aft == null) return false;
        BlockPos base = deck.offset(aft,7);
        int dx = p.getX()-base.getX(), dz = p.getZ()-base.getZ(), y = p.getY()-base.getY();
        int along = dx*aft.getOffsetX()+dz*aft.getOffsetZ();
        int side = Math.abs(dx*aft.getOffsetZ()-dz*aft.getOffsetX());
        if (side==0 && along==0)
            return y==12 ? state.isOf(Blocks.PURPUR_BLOCK) : y>=0 && y<12
                    && state.isOf(Blocks.PURPUR_PILLAR) && state.get(PillarBlock.AXIS)==Direction.Axis.Y;
        if (side==0 && along==1 && y>=0 && y<=10) return state.isOf(Blocks.LADDER);
        if (y==9 && side==1 && Math.abs(along)<=1) return state.isOf(Blocks.PURPUR_SLAB);
        return y==10 && Math.max(side,Math.abs(along))==2 && state.isOf(Blocks.PURPUR_STAIRS);
    }

    static boolean enterLow(double horizontal, double eyeY, double floorY, double offset) {
        return horizontal <= 8 && eyeY >= floorY+1 && (offset == 0 || eyeY <= floorY+offset+3);
    }

    static boolean blocked(BlockPos landing, Predicate<BlockPos> air) {
        for (int dy = 0; dy <= 100; dy++) {
            if (!air.test(landing.up(dy))) return true;
        }
        return false;
    }

    static Vec3d lock(BlockPos landing, double offset, double eyeY) {
        return lock(landing.toBottomCenterPos(),offset,eyeY);
    }

    static Vec3d lock(Vec3d landing, double offset, double eyeY) {
        return new Vec3d(landing.x,offset == 0 ? eyeY : landing.y + offset,landing.z);
    }
}
