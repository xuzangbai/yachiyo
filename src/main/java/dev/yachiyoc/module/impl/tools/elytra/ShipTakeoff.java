package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.function.Predicate;

final class ShipTakeoff {
    private static final int[] TURNS = {0, 30, -30, 60, -60, 90, -90, 120, -120, 150, -150, 180};
    private static final int LOOKAHEAD_TICKS = 18;
    private static final double CLEARANCE_HEIGHT = 12;

    record Course(float yaw, float pitch) {}

    private final double launchY;
    private final Predicate<Box> clear;
    private Course course;

    ShipTakeoff(double launchY, Predicate<Box> clear) {
        this.launchY = launchY;
        this.clear = clear;
    }

    Course choose(Box body, Vec3d velocity, float targetYaw, float climbPitch, boolean grounded) {
        // Reserve headroom for the standing jump before the elytra opens.
        Box launchBody = grounded ? body.stretch(0, 1.25, 0) : body;
        if (!clear.test(launchBody)) return null;
        if (course != null && clearAhead(launchBody, velocity, course)) return course;
        for (float pitch : new float[]{climbPitch, -85, -30}) {
            for (int turn : TURNS) {
                Course candidate = new Course(targetYaw + turn, pitch);
                if (clearAhead(launchBody, velocity, candidate)) {
                    course = candidate;
                    return course;
                }
            }
        }
        // A narrow shaft can have clear sky directly overhead with no diagonal exit.
        Course vertical = new Course(targetYaw, -90);
        course = clearAhead(launchBody, velocity, vertical) ? vertical : null;
        return course;
    }

    boolean canJoinCruise(Box body, Vec3d velocity, float targetYaw, float cruisePitch) {
        return body.minY >= launchY + CLEARANCE_HEIGHT
                && clearAhead(body, velocity, new Course(targetYaw, 0))
                && clearAhead(body, velocity, new Course(targetYaw, cruisePitch));
    }

    private boolean clearAhead(Box body, Vec3d velocity, Course heading) {
        // A rocket turns existing momentum toward the look vector over several ticks.
        Vec3d boosted = Vec3d.fromPolar(heading.pitch(), heading.yaw()).multiply(1.7);
        Box previous = body;
        for (int tick = 0; tick < LOOKAHEAD_TICKS; tick++) {
            velocity = velocity.lerp(boosted, 0.5);
            body = body.offset(velocity);
            Box padded = body.expand(0.15, 0, 0.15).stretch(0, 0.15, 0);
            if (!clear.test(previous.union(padded))) return false;
            previous = padded;
        }
        return true;
    }
}
