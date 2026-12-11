package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.*;
import java.util.function.Predicate;

/** Incremental cruise search. World reads stay on the client thread and the frontier survives ticks. */
final class FlightRoute {
    enum Mode { GLIDE, POWERED, APPROACH }
    static final int PROBE_INTERVAL = 4;
    private static final int MAX_LEG = 160;
    private static final int EXTEND_AT = 56;
    private static final int[] OFFSETS = {8,16,24,32,48,64,80,96,128};
    private record Cell(int x,int y,int z) {}
    private record Node(Cell cell,Vec3d point,Node parent,double cost,double priority) {}
    private final Predicate<Box> clear;
    private final Predicate<Vec3d> loaded;
    private final PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::priority));
    private final Map<Cell,Double> costs = new HashMap<>();
    private final List<Vec3d> path = new ArrayList<>();
    private Vec3d goal, origin, rejected, target, bypassDirection;
    private Box hull;
    private Node nearest;
    private int step, stale, penaltyTicks, retry, age, clearTicks;
    private boolean approach, climbing;
    private double bestDistance;

    FlightRoute(Predicate<Box> clear, Predicate<Vec3d> loaded) {
        this.clear=clear;
        this.loaded=loaded;
    }

    boolean active() { return target!=null; }
    boolean climbing() { return active() && climbing; }

    void reset() {
        goal=origin=rejected=target=bypassDirection=null;
        clearSearch();
        path.clear();
        penaltyTicks=retry=age=stale=clearTicks=0;
        bestDistance=Double.POSITIVE_INFINITY;
    }

    private void clearSearch() {
        nearest=null;
        open.clear();
        costs.clear();
    }

    private void begin(Vec3d start,int spacing) {
        clearSearch();
        origin=start;
        step=spacing;
        nearest=new Node(new Cell(0,0,0),start,null,0,start.distanceTo(goal));
        open.add(nearest);
        costs.put(nearest.cell,0.0);
        retry=0;
    }

    Vec3d update(Box body,Vec3d destination,boolean directSafe,FlightPreview preview) {
        return update(body,destination,directSafe,preview,Mode.POWERED);
    }

    Vec3d update(Box body,Vec3d destination,boolean directSafe,FlightPreview preview,Mode mode) {
        return update(body,destination,directSafe,preview,mode,null);
    }

    Vec3d update(Box body,Vec3d destination,boolean directSafe,FlightPreview preview,Mode mode,Vec3d climbLeg) {
        boolean approach=mode==Mode.APPROACH;
        Vec3d start=body.getCenter();
        hull=body.offset(start.multiply(-1)).expand(.2,.12,.2);
        boolean wantsClimb=climbLeg!=null;
        if (!destination.equals(target) || this.approach!=approach || climbing!=wantsClimb) {
            reset();
            target=destination;
            this.approach=approach;
            climbing=wantsClimb;
        }
        if (penaltyTicks>0 && --penaltyTicks==0) rejected=null;
        age++;
        // A turn can make the old chunk-edge goal visible while the actual course
        // still crosses the wall. Confirm the current heading over a full probe interval.
        clearTicks=directSafe ? clearTicks+1 : 0;
        if (clearTicks>=PROBE_INTERVAL && canResume(start,climbLeg)) {
            reset();
            return null;
        }
        boolean repair=follow(start);
        if (retry>0) retry--;
        if (!approach && nearest!=null && (!loaded.test(origin) || !loaded.test(goal))) {
            clearSearch();
            repair=true;
        }
        boolean extend=!approach && !climbing && !path.isEmpty() && age%PROBE_INTERVAL==0 && start.distanceTo(path.getLast())<EXTEND_AT;
        if (nearest==null && retry==0 && (repair || path.isEmpty() || extend)) {
            if (climbing) planAscent(start,climbLeg);
            else planLeg(start,mode,repair);
        }
        if (nearest!=null) expand(start);
        if (path.isEmpty()) return null;
        if (preview!=null) {
            preview.route.add(start);
            preview.route.addAll(path);
        }
        return path.getFirst();
    }

    private void planLeg(Vec3d start, Mode mode, boolean repair) {
        Vec3d end=approach ? target : loadedGoal(start,target);
        if (end.distanceTo(start)<2) {
            if (path.isEmpty()) reset();
        } else if (repair || path.isEmpty() || horizontalChange(end,goal)>12) {
            goal=end;
            if (approach || !bypass(start,mode)) begin(start,approach ? 2 : 4);
        }
    }

    // Search for a place to gain height, including beside and behind the player.
    // Keep the selected exit until it is reached or its geometry changes.
    private void planAscent(Vec3d start,Vec3d climbLeg) {
        double rise=Math.max(48,climbLeg.y+8);
        double top = goal!=null && goal.y>start.y+3 ? goal.y : start.y+rise;
        if (clear.test(hull.offset(start).stretch(0,top-start.y,0))) {
            goal=new Vec3d(start.x,top,start.z);
            install(List.of(goal),0);
            return;
        }
        Vec3d hint = null;
        double yaw = Math.atan2(target.x-start.x,target.z-start.z);
        for (int radius : OFFSETS) {
            for (int i=0;i<16;i++) {
                int turn = (i+1)/2 * (i%2==0 ? -1 : 1);
                double bearing=yaw+turn*Math.PI/8;
                Vec3d entry=start.add(radius*Math.sin(bearing),0,radius*Math.cos(bearing));
                if (!loaded.test(entry) || !openColumn(entry,top)) continue;
                Vec3d exit=new Vec3d(entry.x,top,entry.z);
                if (hint==null) hint=exit;
                if (rejected!=null && entry.squaredDistanceTo(rejected)<64 || !visible(start,entry)) continue;
                goal=exit;
                install(List.of(entry,exit),0);
                return;
            }
        }
        // A solid rib may require several bends to reach open air. Guide A* toward
        // a known opening but accept any reachable column with enough headroom.
        goal=hint!=null ? hint : new Vec3d(start.x,top,start.z);
        begin(start,4);
    }

    private boolean openColumn(Vec3d entry,double top) {
        return clear.test(hull.offset(entry).expand(1,0,1).stretch(0,Math.max(0,top-entry.y),0));
    }

    private boolean canResume(Vec3d start,Vec3d climbLeg) {
        if (climbing) {
            if (goal==null) return false;
            if (start.y>=goal.y-3) return true;
            // Once inside the opening, a safe departure can curve back onto the
            // real course before the top waypoint (also useful between rockets).
            return horizontalChange(start,goal)<8 && openColumn(start,goal.y) && visible(start,start.add(climbLeg));
        }
        Vec3d end=approach ? target : loadedGoal(start,target);
        if (!visible(start,end)) return false;
        // Near a long wall, a barely clear line to the loaded edge often cuts
        // straight back into the wall in the very next chunk.
        if (bypassDirection==null || end.distanceTo(start)<12) return true;
        Vec3d margin=end.subtract(bypassDirection.multiply(6));
        return !loaded.test(margin) || visible(start,margin);
    }

    // The live path is independent of the A* frontier. Keep every usable segment
    // during replanning, but never fly or draw through a newly discovered obstacle.
    private boolean follow(Vec3d start) {
        if (path.isEmpty()) return false;
        int next=visibleIndex(start,path);
        if (next>0) {
            path.subList(0,next).clear();
            resetProgress();
        }
        for (int i=next<0 ? 0 : 1;i<path.size();i++) {
            Vec3d from=i==0 ? start : path.get(i-1);
            Vec3d to=path.get(i), last=clearUntil(from,to);
            if (last.equals(to)) continue;
            path.subList(i,path.size()).clear();
            if (last.distanceTo(from)>6) path.add(last);
            resetProgress();
            return true;
        }
        Vec3d waypoint=path.getFirst();
        double distance=start.distanceTo(waypoint);
        if (distance<2 && path.size()==1) {
            path.clear();
            resetProgress();
            return true;
        }
        if (distance<bestDistance-.75) { bestDistance=distance; stale=0; }
        else if (++stale>=55) {
            rejected=waypoint;
            penaltyTicks=160;
            resetProgress();
            return true;
        }
        return false;
    }

    private void resetProgress() {
        bestDistance=Double.POSITIVE_INFINITY;
        stale=0;
    }

    private int visibleIndex(Vec3d start,List<Vec3d> points) {
        for (int i=points.size()-1;i>=0;i--) if (visible(start,points.get(i))) return i;
        return -1;
    }

    private void install(List<Vec3d> points,int first) {
        path.clear();
        path.addAll(points.subList(first,points.size()));
        resetProgress();
    }

    private static double horizontalChange(Vec3d a,Vec3d b) {
        return Math.hypot(a.x-b.x,a.z-b.z);
    }

    private Vec3d loadedGoal(Vec3d start,Vec3d target) {
        Vec3d end=new Vec3d(target.x,start.y,target.z);
        Vec3d direction=end.subtract(start).normalize();
        double distance=Math.min(MAX_LEG,start.distanceTo(end));
        for (double d=4;d<distance+4;d+=4) {
            if (!loaded.test(start.add(direction.multiply(Math.min(d,distance)))))
                return start.add(direction.multiply(Math.max(0,d-8)));
        }
        return start.add(direction.multiply(distance));
    }

    // A solid face can occupy thousands of grid cells, and the projected end of
    // a long leg may itself be inside it. Probe parallel corridors on both sides,
    // above and below, then let A* handle concave or obstructed approaches.
    private boolean bypass(Vec3d start,Mode mode) {
        Vec3d front=clearUntil(start,goal);
        if (front.equals(goal)) {
            if (rejected!=null && rejected.distanceTo(goal)<8) return false;
            install(List.of(goal),0);
            return true;
        }
        Vec3d forward=goal.subtract(start).normalize();
        Vec3d side=new Vec3d(forward.z,0,-forward.x);
        Vec3d up=new Vec3d(0,1,0);
        Vec3d turn=start.add(forward.multiply(Math.max(0,start.distanceTo(front)-12)));
        Box face=hull.offset(front).stretch(forward.multiply(2));
        Vec3d[] directions={side,side.multiply(-1),up,up.multiply(-1)};
        for (int distance:OFFSETS) for (Vec3d direction:directions) {
            // A glide cannot sustain a long climb or recover the height of a deep dive.
            if (direction.y!=0 && mode==Mode.GLIDE && distance>8) continue;
            Vec3d offset=direction.multiply(distance);
            Vec3d corner=turn.add(offset);
            if (direction.y<0 && corner.y<0) continue;
            if (rejected!=null && corner.distanceTo(rejected)<8) continue;
            if (!clear.test(face.offset(offset)) || !visible(start,corner)) continue;
            if (visible(corner,goal)) {
                bypassDirection=direction;
                install(List.of(corner,goal),0);
                return true;
            }
            Vec3d far=goal.add(offset);
            Vec3d end=clearUntil(corner,far);
            if (!end.equals(far) && (loaded.test(end.add(forward.multiply(4))) || end.distanceTo(corner)<24)) continue;
            bypassDirection=direction;
            install(visible(end,goal) ? List.of(corner,end,goal) : List.of(corner,end),0);
            return true;
        }
        // Neither end of the wall is loaded. Advance along its face, retaining
        // the chosen side when the next planning window opens up.
        if (bypassDirection!=null && bypassDirection.y==0) side=bypassDirection;
        for (int sign:new int[]{1,-1}) {
            Vec3d direction=side.multiply(sign);
            Vec3d far=turn.add(direction.multiply(MAX_LEG));
            Vec3d edge=clearUntil(turn,far);
            if (edge.distanceTo(turn)<32 || !edge.equals(far) && loaded.test(edge.add(direction.multiply(4)))) continue;
            Vec3d next=edge.subtract(direction.multiply(8));
            if (!visible(start,next) || rejected!=null && next.distanceTo(rejected)<8) continue;
            bypassDirection=direction;
            install(List.of(next),0);
            return true;
        }
        return false;
    }

    private void expand(Vec3d start) {
        // No fixed search radius. Loaded-region checks in the collision predicate bound the graph.
        // Limit work per tick and retain partial progress when the goal is beyond a chunk boundary.
        for (int remaining=96;remaining>0 && !open.isEmpty() && costs.size()<48000;remaining--) {
            Node n=open.poll();
            if (n.cost>costs.get(n.cell)) continue;
            if (n.point.squaredDistanceTo(goal)<nearest.point.squaredDistanceTo(goal)) nearest=n;
            if (climbing && openColumn(n.point,goal.y)) {
                goal=new Vec3d(n.point.x,Math.max(goal.y,n.point.y),n.point.z);
                finish(n,true,start);
                return;
            }
            if (!climbing && n.point.distanceTo(goal)<=step*2 && visible(n.point,goal)) {
                finish(n,true,start);
                return;
            }
            for (int axis=0;axis<3;axis++) for (int sign=-1;sign<=1;sign+=2) {
                Cell c=new Cell(n.cell.x+(axis==0?sign:0),n.cell.y+(axis==1?sign:0),n.cell.z+(axis==2?sign:0));
                Vec3d p=origin.add(c.x*step,c.y*step,c.z*step);
                double cost=n.cost+step*(axis==1 ? 1.12 : 1);
                if (rejected!=null && p.squaredDistanceTo(rejected)<64) cost+=12;
                if (cost>=costs.getOrDefault(c,Double.POSITIVE_INFINITY)) continue;
                if (!clear.test(hull.offset(n.point).stretch(p.subtract(n.point)))) continue;
                costs.put(c,cost);
                double remainingDistance=Math.abs(p.x-goal.x)+Math.abs(p.z-goal.z)+1.12*Math.abs(p.y-goal.y);
                open.add(new Node(c,p,n,cost,cost+1.15*remainingDistance));
            }
        }
        if (!open.isEmpty() && costs.size()<48000) return;
        if (!climbing && nearest.parent!=null && nearest.point.distanceTo(goal)+8<origin.distanceTo(goal)) finish(nearest,false,start);
        else if (step>1) begin(origin,step/2);
        else {
            clearSearch();
            retry=20;
        }
    }

    private void finish(Node end,boolean reached,Vec3d start) {
        List<Vec3d> raw=new ArrayList<>();
        List<Vec3d> candidate=new ArrayList<>();
        if (reached) raw.add(goal);
        for (Node n=end;n!=null;n=n.parent) raw.add(n.point);
        // Smooth from the far end. Keep only bends where the swept hull loses sight.
        for (int i=0;i<raw.size()-1;) {
            candidate.add(raw.get(i));
            int j=i+1;
            while (j+1<raw.size() && j-i<16 && visible(raw.get(i),raw.get(j+1))) j++;
            i=j;
        }
        Collections.reverse(candidate);
        clearSearch();
        // The player moved while this search ran. Only swap in a route that
        // still connects from here and whose remaining bends are still clear.
        int first=visibleIndex(start,candidate);
        if (first<0) { begin(start,step); return; }
        for (int i=first+1;i<candidate.size();i++) {
            if (!visible(candidate.get(i-1),candidate.get(i))) { begin(start,step); return; }
        }
        bypassDirection=null;
        install(candidate,first);
    }

    private boolean visible(Vec3d from,Vec3d to) {
        return clearUntil(from,to).equals(to);
    }

    private Vec3d clearUntil(Vec3d from,Vec3d to) {
        Vec3d delta=to.subtract(from);
        int count=Math.max(1,(int)Math.ceil(delta.length()/2));
        Vec3d move=delta.multiply(1.0/count);
        Box box=hull.offset(from);
        for (int i=0;i<count;i++) {
            if (!clear.test(box.stretch(move))) return from.add(move.multiply(i));
            box=box.offset(move);
        }
        return to;
    }
}
