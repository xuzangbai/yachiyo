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
    private Vec3d launchFrom;
    private boolean leftGround;
    private int failedJumps;

    ShipTakeoff(double launchY, Predicate<Box> clear) {
        this.launchY = launchY;
        this.clear = clear;
    }

    Course launchCourse() { return launchFrom==null ? null : course; }

    boolean landedBackThreeTimes(Box body, boolean grounded) {
        if (launchFrom==null) return false;
        Vec3d displacement=body.getCenter().subtract(launchFrom);
        if (displacement.y>=8 || displacement.horizontalLengthSquared()>=8*8) {
            launchFrom=null;
            leftGround=false;
            failedJumps=0;
        } else if (!grounded) leftGround=true;
        else if (leftGround) {
            leftGround=false;
            return ++failedJumps>=3;
        }
        return false;
    }

    Course choose(Box body, Vec3d velocity, float targetYaw, float climbPitch, boolean grounded) {
        return choose(body, velocity, targetYaw, climbPitch, grounded, null);
    }

    Course choose(Box body, Vec3d velocity, float targetYaw, float climbPitch, boolean grounded, FlightPreview preview) {
        if (preview != null) preview.clear();
        // Reserve headroom for the standing jump before the elytra opens.
        double headroom = grounded ? 1.25 : 0;
        if (!clear.test(body.stretch(0, headroom, 0))) return null;
        if (grounded) launchFrom=body.getCenter();
        Course direct = new Course(targetYaw, climbPitch);
        if (course != null && !course.equals(direct)
                && clearAhead(body, velocity, course, headroom, preview == null ? null : preview.candidate)) {
            if (preview != null) {
                clearAhead(body, velocity, direct, headroom, preview.forward);
                preview.selectCandidate(true);
            }
            return course;
        }
        for (float pitch : new float[]{climbPitch, -85, -30, 0}) {
            for (int turn : TURNS) {
                Course candidate = new Course(targetYaw + turn, pitch);
                boolean straight = turn == 0 && pitch == climbPitch;
                FlightPreview.Trace path = preview == null ? null : straight ? preview.forward : preview.candidate;
                if (clearAhead(body, velocity, candidate, headroom, path)) {
                    if (preview != null && !straight) preview.selectCandidate(true);
                    course = candidate;
                    return course;
                }
            }
        }
        // A narrow shaft can have clear sky directly overhead with no diagonal exit.
        Course vertical = new Course(targetYaw, -90);
        course = clearAhead(body, velocity, vertical, headroom, preview == null ? null : preview.candidate) ? vertical : null;
        if (preview != null && course != null) preview.selectCandidate(true);
        return course;
    }

    boolean canJoinCruise(Box body, Vec3d velocity, float targetYaw, float cruisePitch) {
        return body.minY >= launchY + CLEARANCE_HEIGHT
                && clearAhead(body, velocity, new Course(targetYaw, 0), 0, null)
                && clearAhead(body, velocity, new Course(targetYaw, cruisePitch), 0, null);
    }

    private boolean clearAhead(Box body, Vec3d velocity, Course heading, double headroom, FlightPreview.Trace path) {
        // A rocket turns existing momentum toward the look vector over several ticks.
        Vec3d boosted = Vec3d.fromPolar(heading.pitch(), heading.yaw()).multiply(1.7);
        Box previous = body;
        if (path != null) path.start(body.getCenter());
        for (int tick = 0; tick < LOOKAHEAD_TICKS; tick++) {
            velocity = velocity.lerp(boosted, 0.5);
            body = body.offset(velocity);
            Box padded = body.expand(0.15, 0, 0.15).stretch(0, 0.15, 0);
            boolean open = clear.test(previous.union(padded).stretch(0, headroom, 0));
            if (path != null) path.step(body.getCenter(), open);
            if (!open) return false;
            previous = padded;
        }
        return true;
    }
}
