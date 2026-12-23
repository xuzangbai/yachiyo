package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Predicate;

final class ShipTakeoff {
    private static final int[] TURNS = {0, 30, -30, 60, -60, 90, -90, 120, -120, 150, -150, 180};
    private static final int LOOKAHEAD_TICKS = 18;
    private static final double LAUNCH_CLEARANCE = 12;

    record Course(float yaw, float pitch) {}

    /** Search outwards in small batches. Baritone can choose any reachable site in a batch. */
    static final class SiteSearch {
        private final BlockPos origin;
        private final Vec3d standingVelocity;
        private final Iterator<BlockPos> remaining;
        private final List<BlockPos> sites = new ArrayList<>();
        private int walkingTicks;

        SiteSearch(BlockPos origin, double gravity) {
            this.origin = origin;
            // Grounded movement retains gravity and drag. Zero would admit level
            // paths along the floor that the real takeoff rejects on arrival.
            standingVelocity = new Vec3d(0,-gravity*.98,0);
            remaining = BlockPos.iterateOutwards(origin,16,12,16).iterator();
        }

        boolean searching() { return sites.size() < 8 && remaining.hasNext() && walkingTicks == 0; }

        void scan(Predicate<BlockPos> standable, Predicate<Box> clear, Vec3d destination, float climbPitch) {
            int probes = 0;
            for (int i=0; i<512 && probes<4 && searching(); i++) {
                BlockPos at = remaining.next();
                if (at.equals(origin) || at.getY()<origin.getY()-3 || !standable.test(at)) continue;
                probes++;
                Vec3d feet = at.toBottomCenterPos();
                Vec3d delta = destination.subtract(feet);
                float yaw = (float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
                Box body = Box.of(feet.add(0,.9,0),.6,1.8,.6);
                // Probe on a separate instance so speculative sites never become the real launch.
                if (new ShipTakeoff(clear).choose(body,standingVelocity,yaw,climbPitch,true) != null)
                    sites.add(at.toImmutable());
            }
        }

        List<BlockPos> sites() { return sites; }

        void reject(BlockPos site) {
            sites.remove(site);
            walkingTicks = 0;
        }

        boolean walkTimedOut() {
            if (++walkingTicks <= 180) return false;
            sites.clear();
            walkingTicks = 0;
            return true;
        }
    }

    private final Predicate<Box> clear;
    private Course course;
    private Box launchSite;
    private boolean guidingLaunch, opened;

    ShipTakeoff(Predicate<Box> clear) {
        this.clear = clear;
    }

    Course launchCourse() { return guidingLaunch ? course : null; }
    boolean initialJump() { return guidingLaunch && !opened; }

    static boolean readyToDeploy(double verticalSpeed, boolean jumpedLastTick) {
        // At the highest position gravity has already made the next step non-positive.
        // Vanilla opens the wings only on a fresh jump press.
        return verticalSpeed <= 0 && !jumpedLastTick;
    }

    void updateLaunch(Box body, boolean gliding) {
        if (!guidingLaunch) return;
        if (gliding) opened = true;
        Vec3d displacement = body.getCenter().subtract(launchSite.getCenter());
        if (displacement.y >= 8 || displacement.horizontalLengthSquared() >= 8*8) guidingLaunch = false;
    }

    // Leave enough room for a correction before returning to the interrupted approach.
    static boolean recovered(double y, double threshold, boolean grounded, boolean gliding) {
        return !grounded && gliding && y >= threshold + LAUNCH_CLEARANCE;
    }

    Course choose(Box body, Vec3d velocity, float targetYaw, float climbPitch, boolean grounded) {
        return choose(body, velocity, targetYaw, climbPitch, grounded, null);
    }

    Course choose(Box body, Vec3d velocity, float targetYaw, float climbPitch, boolean grounded, FlightPreview preview) {
        if (preview != null) preview.clear();
        // Reserve headroom for the standing jump before the elytra opens.
        double headroom = grounded ? 1.25 : 0;
        if (!clear.test(body.stretch(0, headroom, 0))) return null;
        if (grounded) {
            launchSite = body;
            guidingLaunch = true;
            opened = false;
        }
        Course direct = new Course(targetYaw, climbPitch);
        if (course != null && !course.equals(direct)
                && clearAhead(body, velocity, course, headroom, preview == null ? null : preview.candidate)) {
            if (preview != null) {
                clearAhead(body, velocity, direct, headroom, preview.forward);
                preview.selectCandidate(true);
            }
            return course;
        }
        course = findCourse(targetYaw,climbPitch,candidate -> clearAhead(body,velocity,candidate,headroom,
                preview == null ? null : candidate.equals(direct) ? preview.forward : preview.candidate));
        if (preview != null && course != null) preview.selectCandidate(!course.equals(direct));
        return course;
    }

    static Course findCourse(float targetYaw, float climbPitch, Predicate<Course> allowed) {
        for (float pitch : new float[]{climbPitch, -85, -30, 0}) {
            for (int turn : TURNS) {
                Course candidate = new Course(turn == 0 ? targetYaw : targetYaw + turn, pitch);
                if (allowed.test(candidate)) return candidate;
            }
        }
        // A narrow shaft can have clear sky directly overhead with no diagonal exit.
        Course vertical = new Course(targetYaw, -90);
        return allowed.test(vertical) ? vertical : null;
    }

    boolean canJoinCruise(Box body, Vec3d velocity, float targetYaw, float cruisePitch, boolean followingRoute) {
        // Opening the wings in midair has no launch surface to clear.
        if (launchSite == null) return true;
        Vec3d offset = body.getCenter().subtract(launchSite.getCenter());
        if (body.minY < launchSite.minY + LAUNCH_CLEARANCE
                && offset.horizontalLengthSquared() < LAUNCH_CLEARANCE * LAUNCH_CLEARANCE) {
            return false;
        }
        // Cruise continues an existing detour. Only a direct handoff turns toward the waypoint.
        if (followingRoute) return true;
        return clearAhead(body, velocity, new Course(targetYaw, 0), 0, null)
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
