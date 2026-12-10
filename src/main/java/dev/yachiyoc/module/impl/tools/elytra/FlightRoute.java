package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.*;
import java.util.function.Predicate;

/** Incremental cruise search. World reads stay on the client thread and the frontier survives ticks. */
final class FlightRoute {
    private record Cell(int x,int y,int z) {}
    private record Node(Cell cell,Vec3d point,Node parent,double cost,double priority) {}
    private final Predicate<Box> clear;
    private final Predicate<Vec3d> loaded;
    private final PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::priority));
    private final Map<Cell,Double> costs = new HashMap<>();
    private final List<Vec3d> path = new ArrayList<>();
    private Vec3d goal, origin, rejected, target;
    private Box hull;
    private Node nearest;
    private int step, stale, penaltyTicks, retry, age;
    private double bestDistance;

    FlightRoute(Predicate<Box> clear, Predicate<Vec3d> loaded) {
        this.clear=clear;
        this.loaded=loaded;
    }

    boolean active() { return goal!=null; }

    void reset() {
        goal=origin=rejected=null;
        nearest=null;
        open.clear();
        costs.clear();
        path.clear();
        penaltyTicks=retry=age=stale=0;
        bestDistance=Double.POSITIVE_INFINITY;
    }

    private void begin(Vec3d start,int spacing) {
        origin=start;
        step=spacing;
        open.clear();
        costs.clear();
        path.clear();
        nearest=new Node(new Cell(0,0,0),start,null,0,start.distanceTo(goal));
        open.add(nearest);
        costs.put(nearest.cell,0.0);
        stale=retry=age=0;
        bestDistance=Double.POSITIVE_INFINITY;
    }

    Vec3d update(Box body,Vec3d destination,boolean directSafe,FlightPreview preview) {
        return update(body,destination,directSafe,preview,false);
    }

    Vec3d update(Box body,Vec3d destination,boolean directSafe,FlightPreview preview,boolean approach) {
        Vec3d start=body.getCenter();
        hull=body.offset(start.multiply(-1)).expand(.2,.12,.2);
        if (goal==null || !destination.equals(target) || age%10==0 && !approach && start.distanceTo(goal)<24
                && horizontalChange(loadedGoal(start,target),goal)>12) {
            reset();
            target=destination;
            goal=approach ? target : loadedGoal(start,target);
            begin(start,approach ? 2 : 4);
        }
        if (penaltyTicks>0 && --penaltyTicks==0) rejected=null;
        if (directSafe && (age%5==0 || !path.isEmpty() && path.size()==1) && visible(start,goal)) {
            reset();
            return null;
        }
        age++;
        if (retry>0 && --retry==0) begin(start,4);
        if (path.isEmpty() && retry==0) expand();
        if (path.isEmpty()) return null;
        // Skip as many corners as the full player box can safely see from its current position.
        int next=path.size()-1;
        while (next>=0 && !visible(start,path.get(next))) next--;
        if (next<0) {
            begin(start,step);
            return null;
        }
        if (next>0) {
            path.subList(0,next).clear();
            bestDistance=Double.POSITIVE_INFINITY;
            stale=0;
        }
        Vec3d waypoint=path.getFirst();
        double distance=start.distanceTo(waypoint);
        if (distance<2 && path.size()==1) {
            reset();
            return null;
        }
        if (distance<bestDistance-.75) { bestDistance=distance; stale=0; }
        else if (++stale>=55) {
            rejected=waypoint;
            penaltyTicks=160;
            begin(start,Math.max(1,step/2));
            return null;
        }
        if (preview!=null) {
            preview.route.add(start);
            preview.route.addAll(path);
        }
        return waypoint;
    }

    private static double horizontalChange(Vec3d a,Vec3d b) {
        return Math.hypot(a.x-b.x,a.z-b.z);
    }

    private Vec3d loadedGoal(Vec3d start,Vec3d target) {
        Vec3d end=new Vec3d(target.x,start.y,target.z);
        Vec3d direction=end.subtract(start).normalize();
        double distance=start.distanceTo(end);
        for (double d=4;d<distance+4;d+=4) {
            if (!loaded.test(start.add(direction.multiply(Math.min(d,distance)))))
                return start.add(direction.multiply(Math.max(0,d-8)));
        }
        return end;
    }

    private void expand() {
        // No fixed search radius. Loaded-region checks in the collision predicate bound the graph.
        // Limit work per tick and retain partial progress when the goal is beyond a chunk boundary.
        for (int remaining=96;remaining>0 && !open.isEmpty() && costs.size()<48000;remaining--) {
            Node n=open.poll();
            if (n.cost>costs.get(n.cell)) continue;
            if (n.point.squaredDistanceTo(goal)<nearest.point.squaredDistanceTo(goal)) nearest=n;
            if (n.point.distanceTo(goal)<=step*2 && visible(n.point,goal)) {
                finish(n,true);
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
        if (nearest.parent!=null && nearest.point.distanceTo(goal)+8<origin.distanceTo(goal)) finish(nearest,false);
        else if (step>1) begin(origin,step/2);
        else retry=20;
    }

    private void finish(Node end,boolean reached) {
        List<Vec3d> raw=new ArrayList<>();
        if (reached) raw.add(goal);
        for (Node n=end;n!=null;n=n.parent) raw.add(n.point);
        // Smooth from the far end. Keep only bends where the swept hull loses sight.
        for (int i=0;i<raw.size()-1;) {
            path.add(raw.get(i));
            int j=i+1;
            while (j+1<raw.size() && j-i<16 && visible(raw.get(i),raw.get(j+1))) j++;
            i=j;
        }
        Collections.reverse(path);
        open.clear();
        costs.clear();
        nearest=null;
    }

    private boolean visible(Vec3d from,Vec3d to) {
        Vec3d delta=to.subtract(from);
        int count=Math.max(1,(int)Math.ceil(delta.length()/2));
        Vec3d move=delta.multiply(1.0/count);
        Box box=hull.offset(from);
        for (int i=0;i<count;i++) {
            if (!clear.test(box.stretch(move))) return false;
            box=box.offset(move);
        }
        return true;
    }
}
