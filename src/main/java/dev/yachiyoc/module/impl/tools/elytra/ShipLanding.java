package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.function.Predicate;

final class ShipLanding {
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
