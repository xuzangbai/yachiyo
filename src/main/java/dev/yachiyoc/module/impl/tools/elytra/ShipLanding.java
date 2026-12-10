package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Direction;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PillarBlock;

import java.util.function.Predicate;

final class ShipLanding {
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
        double y = offset == 0 ? eyeY : landing.getY() + offset;
        return new Vec3d(landing.getX()+0.5, y, landing.getZ()+0.5);
    }
}
