package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

final class FlightAvoidance {
    private static final int LOOKAHEAD = 28;
    private static final int[] SIDE_TURNS = {30, -30, 60, -60};
    private static final int[] ESCAPE_TURNS = {0, 45, -45, 90, -90, 135, -135, 180};

    record Course(float yaw, float pitch, boolean boost) {}
    record Motion(Box body, Vec3d velocity, double gravity, boolean rocketActive, boolean rocketAvailable) {}
    record Landing(Vec3d floor, double offset, boolean low, double eyeHeight) {}

    private final Predicate<Box> clear;
    private Course detour;
    private int clearTicks;

    FlightAvoidance(Predicate<Box> clear) { this.clear = clear; }

    void reset() {
        detour = null;
        clearTicks = 0;
    }

    Course steer(Motion motion, Course direct, Landing landing) {
        return steer(motion, direct, landing, null);
    }

    Course steer(Motion motion, Course direct, Landing landing, FlightPreview preview) {
        if (preview != null) preview.clear();
        boolean directClear = clearance(motion, direct, landing, true, preview == null ? null : preview.forward) == LOOKAHEAD;
        if (directClear && (detour == null || landing != null)) {
            reset();
            return direct;
        }
        clearTicks = directClear ? clearTicks + 1 : 0;
        if (clearTicks >= 4) {
            detour = null;
            return direct;
        }
        if (detour != null && clearance(motion, detour, landing, false, preview == null ? null : preview.candidate) == LOOKAHEAD) {
            if (preview != null) preview.selectCandidate(!detour.equals(direct));
            return detour;
        }
        if (directClear) { detour = null; return direct; }

        // Keep the cruise pitch through small side turns before considering a powered climb.
        List<Course> options = new ArrayList<>();
        for (int turn : SIDE_TURNS) options.add(new Course(direct.yaw + turn, direct.pitch, direct.boost));
        for (int turn : ESCAPE_TURNS) {
            float yaw = direct.yaw + turn;
            options.add(new Course(yaw, 0, false));
            options.add(new Course(yaw, -35, false));
            if (motion.rocketAvailable || motion.rocketActive) options.add(new Course(yaw, -65, true));
        }
        // In a tight passage keep steering along the longest visible exit and recheck next tick.
        int bestTicks = -1;
        for (Course option : options) {
            int ticks = clearance(motion, option, landing, false, preview == null ? null : preview.candidate);
            if (ticks == LOOKAHEAD || !option.boost && ticks > bestTicks) {
                if (preview != null) preview.selectCandidate(!option.equals(direct));
                bestTicks = ticks;
                detour = option;
                if (ticks == LOOKAHEAD) return option;
            }
        }
        return detour;
    }

    private int clearance(Motion motion, Course course, Landing landing, boolean followLock, FlightPreview.Trace path) {
        boolean powered = motion.rocketActive || course.boost && motion.rocketAvailable;
        // A rocket can expire or arrive late. Check the immediate unpowered turn as well.
        int coastTicks = powered ? 6 : LOOKAHEAD;
        int coast = trace(motion, course, landing, followLock, coastTicks, false, path);
        if (!powered || coast < coastTicks) return coast;
        return trace(motion, course, landing, followLock, LOOKAHEAD, true, path);
    }

    private int trace(Motion motion, Course course, Landing landing, boolean followLock, int ticks, boolean powered, FlightPreview.Trace path) {
        Vec3d look = Vec3d.fromPolar(course.pitch, course.yaw);
        Vec3d forward = Vec3d.fromPolar(0, course.yaw);
        Vec3d boosted = look.multiply(1.7);
        double lift = look.horizontalLengthSquared();
        Vec3d velocity = motion.velocity;
        Box body = motion.body;
        boolean low = landing != null && landing.low;
        if (path != null) path.start(body.getCenter());
        for (int tick = 0; tick < ticks; tick++) {
            // Tick zero already has the real controller's angles. Replay descend()/face()
            // from the simulated eyes thereafter. Detours deliberately hold their own heading.
            if (tick > 0 && followLock && landing != null) {
                Vec3d center = body.getCenter();
                double eyeY = body.minY + landing.eyeHeight;
                double dx = landing.floor.x-center.x, dz = landing.floor.z-center.z;
                double distance = Math.hypot(dx,dz);
                low |= ShipLanding.enterLow(distance,eyeY,landing.floor.y,landing.offset);
                double dy = low || landing.offset == 0 ? 0 : landing.floor.y+landing.offset-eyeY;
                float yaw = (float)Math.toDegrees(Math.atan2(-dx,dz));
                float pitch = (float)-Math.toDegrees(Math.atan2(dy,Math.sqrt(dx*dx+dz*dz)));
                look = Vec3d.fromPolar(pitch,yaw);
                forward = Vec3d.fromPolar(0,yaw);
                lift = look.horizontalLengthSquared();
                if (powered) boosted = look.multiply(1.7);
            }
            velocity = glide(velocity, forward, motion.gravity, lift, Math.max(0, look.y));
            Box next = body.offset(velocity);
            boolean touchdown = false;
            if (landing != null && velocity.y < 0 && body.minY >= landing.floor.y && next.minY <= landing.floor.y) {
                double fraction = (landing.floor.y - body.minY) / velocity.y;
                Box contact = body.offset(velocity.multiply(fraction));
                if (nearColumn(contact, landing.floor)) {
                    next = contact;
                    touchdown = true;
                }
            }
            Box segment = body.union(next);
            Box swept = segment.expand(0.18, 0.05, 0.18);
            // Only the intended landing surface may meet the feet. Still test the body above it.
            if (touchdown || landing != null && segment.minY >= landing.floor.y && nearColumn(next, landing.floor)) {
                swept = swept.withMinY(Math.max(landing.floor.y, swept.minY));
            }
            boolean open = clear.test(swept);
            if (path != null) path.step(next.getCenter(), open);
            if (!open) return tick;
            if (touchdown) return ticks;
            body = next;
            if (powered) velocity = velocity.lerp(boosted, 0.5);
        }
        return ticks;
    }

    private static boolean nearColumn(Box body, Vec3d floor) {
        Vec3d center = body.getCenter();
        return Math.abs(center.x - floor.x) < 0.75 && Math.abs(center.z - floor.z) < 0.75;
    }

    // Vanilla elytra gravity, lift, yaw response and drag for a tick at a fixed look angle.
    static Vec3d glide(Vec3d velocity, Vec3d forward, double gravity, double lift, double noseUp) {
        double speed = velocity.horizontalLength();
        double y = velocity.y + gravity * (0.75 * lift - 1);
        double dive = Math.max(0, -y) * 0.1 * lift;
        double climb = speed * noseUp * 0.04;
        double x = velocity.x + forward.x * (dive - climb);
        double z = velocity.z + forward.z * (dive - climb);
        return new Vec3d((x + (forward.x * speed - x) * 0.1) * 0.99,
                (y + dive + climb * 3.2) * 0.98, (z + (forward.z * speed - z) * 0.1) * 0.99);
    }
}
