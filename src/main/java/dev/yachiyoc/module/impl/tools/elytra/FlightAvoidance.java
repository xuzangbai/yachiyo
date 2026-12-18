package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

final class FlightAvoidance {
    private static final int LOOKAHEAD = 28;
    private static final int CRUISE_LOOKAHEAD = 64;
    private static final int[] SIDE_TURNS = {30, -30, 60, -60};
    private static final int[] ESCAPE_TURNS = {0, 45, -45, 90, -90, 135, -135, 180};

    record Course(float yaw, float pitch, boolean boost) {}
    record Motion(Box body, Vec3d velocity, double gravity, boolean rocketActive, boolean rocketAvailable) {}
    record Landing(Vec3d floor, double offset, boolean low, double eyeHeight) {}

    private final Predicate<Box> clear;
    private final Predicate<Vec3d> loaded;
    private Course detour;
    private ShipTakeoff.Course ignition;
    private boolean launchBlocked;
    private int clearTicks, probeTicks;
    private final FlightRoute route;
    private final FlightPreview.Trace trial = new FlightPreview.Trace();

    FlightAvoidance(Predicate<Box> clear) { this(clear,p -> true); }

    FlightAvoidance(Predicate<Box> clear, Predicate<Vec3d> loaded) {
        this.clear = clear;
        this.loaded = loaded;
        route = new FlightRoute(clear,loaded);
    }

    void reset() {
        detour = null;
        ignition = null;
        launchBlocked = false;
        clearTicks = probeTicks = 0;
        route.reset();
    }

    boolean followingRoute() { return route.active(); }
    boolean launchBlocked() { return launchBlocked; }

    Course steerLaunch(Motion m, Course direct, ShipTakeoff.Course launch, FlightPreview preview, Vec3d destination) {
        if (launch==null || route.active() || !m.rocketAvailable && !m.rocketActive)
            return steer(m,direct,null,preview,destination);
        if (preview!=null) preview.clear();
        if (m.rocketAvailable) {
            // Recheck the deck heading with the actual glide velocity. Try other powered
            // exits before cruise steering demands six ticks of unpowered coasting.
            ignition = ShipTakeoff.findCourse(launch.yaw(),launch.pitch(),c -> clearLaunch(m,c,direct,preview));
            launchBlocked = ignition == null;
            if (launchBlocked) {
                // Glide back down without firing. On touchdown we'll seek another launch site.
                var glide = new Motion(m.body,m.velocity,m.gravity,false,false);
                return steer(glide,new Course(direct.yaw,0,false),null,preview,null);
            }
        } else {
            // Once fired, keep the selected exit without restarting the ignition delay.
            if (ignition == null) ignition = launch;
            if (!clearLaunch(m,ignition,direct,preview)) return steer(m,direct,null,preview,destination);
        }
        Course powered = new Course(ignition.yaw(),ignition.pitch(),true);
        if (preview!=null && !powered.equals(direct)) traceLaunch(m,direct,preview.forward,0);
        return powered;
    }

    private boolean clearLaunch(Motion m, ShipTakeoff.Course heading, Course direct, FlightPreview preview) {
        Course c = new Course(heading.yaw(),heading.pitch(),true);
        if (!m.rocketActive && (!traceLaunch(m,c,null,2) || !traceLaunch(m,c,null,1))) return false;
        FlightPreview.Trace path = preview == null ? null : c.equals(direct) ? preview.forward : preview.candidate;
        if (!traceLaunch(m,c,path,0)) return false;
        if (preview!=null) preview.selectCandidate(!c.equals(direct));
        return true;
    }

    private boolean traceLaunch(Motion m, Course course, FlightPreview.Trace path, int delay) {
        return trace(m,course,null,null,LOOKAHEAD,m.rocketActive || course.boost,path,delay,true)==LOOKAHEAD;
    }

    Course steer(Motion motion, Course direct, Landing landing) {
        return steer(motion, direct, landing, null);
    }

    Course steer(Motion motion, Course direct, Landing landing, FlightPreview preview) {
        return steer(motion,direct,landing,preview,null);
    }

    Course steer(Motion motion, Course direct, Landing landing, FlightPreview preview, Vec3d destination) {
        if (preview != null) preview.clear();
        // Occasionally extend the same direct trace, without changing the short
        // turn prediction or making the rendered line jump in length.
        boolean probe = landing==null && destination!=null && probeTicks--<=0;
        if (probe) {
            probeTicks=FlightRoute.PROBE_INTERVAL-1;
            probe=destination.subtract(motion.body.getCenter()).horizontalLengthSquared()>=48*48;
        }
        FlightPreview.Trace forward = preview!=null ? preview.forward : probe ? trial : null;
        int available = clearance(motion,direct,landing,null,forward,probe ? CRUISE_LOOKAHEAD : LOOKAHEAD);
        boolean directClear = available >= LOOKAHEAD;
        boolean belowLanding = landing!=null && !landing.low && landing.offset>0 &&
                (route.climbing() || landing.floor.y>motion.body.maxY+2 && direct.pitch < -15 && !directClear);
        if (belowLanding) destination=landing.floor.add(0,landing.offset,0);
        else if (landing != null) {
            detour = null;
            if (directClear) {
                if (route.active()) route.reset();
                return direct;
            }
            return correctLanding(motion,direct,landing,available,preview);
        }
        if (destination != null) {
            boolean blocked = !directClear || probe && available<CRUISE_LOOKAHEAD && distantObstacle(forward,destination);
            if (probe && directClear && preview!=null) {
                forward.points.subList(LOOKAHEAD+1,forward.points.size()).clear();
                forward.blocked=false;
            }
            var mode = motion.rocketActive || motion.rocketAvailable ? FlightRoute.Mode.POWERED : FlightRoute.Mode.GLIDE;
            boolean climb = route.climbing() || direct.pitch < -15 && blocked;
            Vec3d climbLeg = climb ? Vec3d.fromPolar(direct.pitch,direct.yaw).multiply(1.7*CRUISE_LOOKAHEAD) : null;
            Vec3d waypoint = blocked || route.active() ? route.update(motion.body,destination,!blocked,preview,mode,climbLeg) : null;
            if (waypoint != null) {
                Course guided = guide(motion,direct,waypoint,preview,true);
                if (guided != null) { detour = null; clearTicks = 0; return guided; }
            }
        }
        if (directClear && detour == null) {
            return direct;
        }
        clearTicks = directClear ? clearTicks + 1 : 0;
        if (clearTicks >= 4) {
            detour = null;
            return direct;
        }
        if (detour != null && clearance(motion, detour, null, null, preview == null ? null : preview.candidate) == LOOKAHEAD) {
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
            if (route.climbing()) options.add(new Course(yaw, 45, false));
            options.add(new Course(yaw, -35, false));
            if (motion.rocketAvailable || motion.rocketActive) options.add(new Course(yaw, -65, true));
        }
        // In a tight passage keep steering along the longest visible exit and recheck next tick.
        int bestTicks = -1;
        Course braking = null;
        int coastBeforeImpact = -1;
        for (Course option : options) {
            int ticks = clearance(motion, option, null, null, preview == null ? null : preview.candidate);
            if (ticks>coastBeforeImpact && canBrakeWithRocket(motion,option,ticks,null)) {
                braking=option;
                coastBeforeImpact=ticks;
            }
            if (ticks == LOOKAHEAD || !option.boost && ticks > bestTicks) {
                if (preview != null) preview.selectCandidate(!option.equals(direct));
                bestTicks = ticks;
                detour = option;
                if (ticks == LOOKAHEAD) return option;
            }
        }
        if (braking!=null) {
            detour=braking;
            if (preview!=null) {
                if (braking.equals(direct)) preview.detour.points.clear();
                else trace(motion,braking,null,null,LOOKAHEAD,true,preview.detour);
            }
        }
        return detour;
    }

    // When already rising into a low ceiling, coasting may be physically
    // impossible. An attached rocket can still turn the player down in time.
    private boolean canBrakeWithRocket(Motion m,Course c,int coast,FlightPreview.Trace path) {
        return route.climbing() && m.rocketActive && coast<6 && trace(m,c,null,null,LOOKAHEAD,true,path)==LOOKAHEAD;
    }

    private boolean distantObstacle(FlightPreview.Trace trace, Vec3d destination) {
        Vec3d start=trace.points.getFirst(), hit=trace.points.getLast();
        if (hit.subtract(start).horizontalLengthSquared()>=destination.subtract(start).horizontalLengthSquared()) return false;
        // A sweep may clip an unloaded chunk before its center gets there.
        Vec3d from=trace.points.get(trace.points.size()-2);
        Box sweep=new Box(from,hit).expand(.5);
        return loaded.test(new Vec3d(sweep.minX,hit.y,sweep.minZ)) && loaded.test(new Vec3d(sweep.maxX,hit.y,sweep.maxZ))
                && loaded.test(new Vec3d(sweep.minX,hit.y,sweep.maxZ)) && loaded.test(new Vec3d(sweep.maxX,hit.y,sweep.minZ));
    }

    private record Correction(float yaw, float pitch, int duration, int delay) {
        Course apply(Course lock) {
            return new Course(lock.yaw+yaw,Math.max(-90,Math.min(90,lock.pitch+pitch)),lock.boost);
        }
    }

    private Course correctLanding(Motion m, Course direct, Landing landing, int available, FlightPreview preview) {
        // Score a short correction AND the subsequent return to the moving eye-height lock.
        // If every option collides, keep the lock unless a turn actually buys time.
        Correction best = null;
        int longest = available;
        double cost = Double.POSITIVE_INFINITY;
        for (int angle : new int[]{1,2,3,5,8,12,18,25,35,50,75,105,150,180}) {
            for (int duration : new int[]{1,3,5}) {
                if (duration > available+1 && duration != 1) break;
                for (int axis=0;axis<(angle<=50 ? 4 : 2);axis++) {
                    int signed = axis%2==0 ? angle : -angle;
                    Correction c = new Correction(axis<2 ? signed : 0,axis>=2 ? signed : 0,duration,0);
                    int ticks = clearance(m,direct,landing,c,trial);
                    if (ticks < longest || ticks == available) continue;
                    double farthest = 0, end = 0;
                    for (Vec3d p : trial.points) {
                        end = Math.hypot(p.x-landing.floor.x,p.z-landing.floor.z);
                        farthest = Math.max(farthest,end);
                    }
                    double score = angle*(1+.18*(duration-1)) + 2*farthest + end;
                    if (ticks>longest || score<cost) { best=c; longest=ticks; cost=score; }
                }
            }
            if (longest==LOOKAHEAD) break;
        }
        if (longest<LOOKAHEAD) {
            // Only leave the lock for a larger obstacle when short corrections cannot clear it.
            Vec3d goal=landing.floor.add(0,landing.low || landing.offset==0 ? 2 : landing.offset,0);
            Vec3d waypoint=route.update(m.body,goal,false,preview,FlightRoute.Mode.APPROACH);
            if (waypoint!=null) {
                Course guided=guide(m,direct,waypoint,preview,!landing.low);
                if (guided!=null) return guided;
            }
        } else if (route.active()) route.reset();
        if (best==null) return direct;
        // Only postpone a distant correction if simulation confirms we can still turn next tick.
        if (available>=15 && longest==LOOKAHEAD && clearance(m,direct,landing,
                new Correction(best.yaw,best.pitch,best.duration,1),null)==LOOKAHEAD) return direct;
        if (preview!=null) clearance(m,direct,landing,best,preview.detour);
        return best.apply(direct);
    }

    private Course guide(Motion m, Course direct, Vec3d waypoint, FlightPreview preview, boolean allowBoost) {
        Vec3d delta = waypoint.subtract(m.body.getCenter());
        float yaw = (float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        float pitch = (float)-Math.toDegrees(Math.atan2(delta.y,delta.horizontalLength()));
        Course best = null;
        double score = Double.POSITIVE_INFINITY;
        int bestClearance = -1;
        float[] tilts = route.climbing() ? new float[]{pitch,direct.pitch,0,-35,15,40,70} : new float[]{pitch,direct.pitch,0,-35};
        for (int turn : new int[]{0,25,-25,55,-55,90,-90}) {
            for (int i=0;i<tilts.length;i++) {
                float tilt=tilts[i];
                if (i>0 && tilt==pitch || i>1 && tilt==direct.pitch) continue;
                for (int power=0;power<=(allowBoost && m.rocketAvailable ? 1 : 0);power++) {
                    Course c = new Course(yaw+turn,tilt,power==1);
                    int safeTicks = clearance(m,c,null,null,trial);
                    if (safeTicks!=LOOKAHEAD && !canBrakeWithRocket(m,c,safeTicks,trial)) continue;
                    if (safeTicks<bestClearance) continue;
                    double nearest = Double.POSITIVE_INFINITY;
                    for (Vec3d p : trial.points) nearest = Math.min(nearest,p.squaredDistanceTo(waypoint));
                    double value = Math.sqrt(nearest) + .2*trial.points.get(10).distanceTo(waypoint)
                            + .01*Math.abs(turn) + (c.boost && !direct.boost ? .5 : 0);
                    if (safeTicks>bestClearance || value<score) {
                        bestClearance=safeTicks;
                        score=value;
                        best=c;
                    }
                }
            }
        }
        if (best!=null && preview!=null && !best.equals(direct)) {
            if (bestClearance<LOOKAHEAD) trace(m,best,null,null,LOOKAHEAD,true,preview.detour);
            else clearance(m,best,null,null,preview.detour);
        }
        return best;
    }

    private int clearance(Motion motion, Course course, Landing landing, Correction correction, FlightPreview.Trace path) {
        return clearance(motion,course,landing,correction,path,LOOKAHEAD);
    }

    private int clearance(Motion motion, Course course, Landing landing, Correction correction, FlightPreview.Trace path, int horizon) {
        boolean powered = motion.rocketActive || course.boost && motion.rocketAvailable;
        // A rocket can expire or arrive late. Check the immediate unpowered turn as well.
        int coastTicks = powered ? 6 : horizon;
        int coast = trace(motion, course, landing, correction, coastTicks, false, path);
        if (!powered || coast < coastTicks) return coast;
        return trace(motion, course, landing, correction, horizon, true, path);
    }

    private int trace(Motion motion, Course course, Landing landing, Correction correction, int ticks, boolean powered, FlightPreview.Trace path) {
        return trace(motion,course,landing,correction,ticks,powered,path,0,false);
    }

    private int trace(Motion motion, Course course, Landing landing, Correction correction, int ticks, boolean powered,
                      FlightPreview.Trace path, int boostDelay, boolean launching) {
        if (correction!=null && correction.delay==0) course = correction.apply(course);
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
            // from the simulated eyes thereafter, including the return after a short correction.
            if (tick > 0 && landing != null) {
                Vec3d center = body.getCenter();
                double eyeY = body.minY + landing.eyeHeight;
                double dx = landing.floor.x-center.x, dz = landing.floor.z-center.z;
                double distance = Math.hypot(dx,dz);
                low |= ShipLanding.enterLow(distance,eyeY,landing.floor.y,landing.offset);
                double dy = low || landing.offset == 0 ? 0 : landing.floor.y+landing.offset-eyeY;
                float yaw = (float)Math.toDegrees(Math.atan2(-dx,dz));
                float pitch = (float)-Math.toDegrees(Math.atan2(dy,Math.sqrt(dx*dx+dz*dz)));
                if (correction!=null && tick>=correction.delay && tick<correction.delay+correction.duration) {
                    yaw += correction.yaw;
                    pitch = Math.max(-90,Math.min(90,pitch+correction.pitch));
                }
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
            if (!open && launching && tick <= boostDelay + 1) {
                // A wall alongside the starting position may already lie inside the
                // cruise margin. Keep the entire swept body and both vertical margins.
                open = clear.test(segment.expand(0,0.05,0));
            }
            if (!open && landing!=null && low) {
                // The cruise margin and a diagonal union can both clip a nearby corner even
                // when the actual gliding body passes it. Check shorter sweeps before turning.
                Vec3d step=next.getCenter().subtract(body.getCenter()).multiply(.25);
                Box previous=body;
                open=true;
                for (int i=1;i<=4;i++) {
                    Box part=i==4 ? next : body.offset(step.multiply(i));
                    if (!clear.test(previous.union(part))) { open=false; break; }
                    previous=part;
                }
            }
            if (path != null) path.step(next.getCenter(), open);
            if (!open) return tick;
            if (touchdown) return ticks;
            body = next;
            if (powered && tick>=boostDelay) velocity = velocity.lerp(boosted, 0.5);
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
