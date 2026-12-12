package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.*;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** Cardinal steps between actual collision surfaces. Only the final skull may be a long drop. */
final class ShipPathfinder {
    record Edge(Vec3d from, Vec3d to) {}
    private record Visit(Vec3d at, double cost, double estimate) {}
    private final Function<BlockPos,List<Box>> shapes;
    private final Predicate<BlockPos> mineable;
    private final Map<BlockPos,List<Box>> cache = new HashMap<>();

    ShipPathfinder(Function<BlockPos,List<Box>> shapes) { this(shapes,null); }

    ShipPathfinder(Function<BlockPos,List<Box>> shapes, Predicate<BlockPos> mineable) {
        this.shapes = shapes;
        this.mineable = mineable;
    }

    private List<Box> boxes(BlockPos p) {
        return cache.computeIfAbsent(p, k -> shapes.apply(k).stream().map(b -> b.offset(k)).toList());
    }

    private boolean clear(Box area) {
        for (BlockPos p : BlockPos.iterate(BlockPos.ofFloored(area.minX,area.minY-1,area.minZ),
                BlockPos.ofFloored(area.maxX,area.maxY,area.maxZ))) {
            for (Box b : boxes(p.toImmutable())) if (area.intersects(b)) return false;
        }
        return true;
    }

    // Check the projected footprint, so a centered player can walk normally on a narrow beam.
    boolean nearEdge(Vec3d feet, Vec3d velocity, Vec3d toward) {
        Vec3d heading = new Vec3d(toward.x,0,toward.z).normalize();
        Vec3d ahead = feet.add(velocity.multiply(2,0,2)).add(heading.multiply(.28));
        for (int dx : new int[]{-1,1}) for (int dz : new int[]{-1,1}) {
            double x = ahead.x + dx*.23, z = ahead.z + dz*.23;
            if (clear(new Box(x-.01,feet.y-.61,z-.01,x+.01,feet.y+.01,z+.01))) return true;
        }
        return false;
    }

    // A crouching player can advance while any part of the footprint remains
    // supported within step height. Probe the next tap, including on thin rods.
    boolean canSneakForward(Vec3d feet, Vec3d axis) {
        Vec3d next = feet.add(axis.multiply(.08));
        return !clear(new Box(next.x-.30,next.y-.60,next.z-.30,next.x+.30,next.y,next.z+.30));
    }

    private static Box body(Vec3d p) {
        return new Box(p.x-.30,p.y+.001,p.z-.30,p.x+.30,p.y+1.80,p.z+.30);
    }

    private List<Vec3d> floors(double x,double z,double low,double high) {
        List<Vec3d> result = new ArrayList<>();
        for (int y = MathHelper.floor(low)-2; y <= MathHelper.floor(high); y++) {
            for (Box b : boxes(BlockPos.ofFloored(x,y,z))) {
                if (b.maxY < low || b.maxY > high || x < b.minX-.05 || x > b.maxX+.05
                        || z < b.minZ-.05 || z > b.maxZ+.05) continue;
                Vec3d p = new Vec3d(x,b.maxY,z);
                if (!result.contains(p) && (mineable != null || clear(body(p)))) result.add(p);
            }
        }
        return result;
    }

    // A proposed mining step is not walkable until its entire sweep is clear.
    boolean walkable(Vec3d from, Vec3d to, boolean skull) {
        return passage(from,to,skull,null);
    }

    int walkablePrefix(List<Vec3d> route, boolean toSkull) {
        for (int i=1; i<route.size(); i++) {
            if (!walkable(route.get(i-1),route.get(i),toSkull && i==route.size()-1)) return i;
        }
        return route.size();
    }

    // Collect only the hull blocks intersecting this step. Both supporting blocks
    // must survive cutting, including a partial stair that also intersects the body.
    boolean passage(Vec3d from, Vec3d to, boolean skull, Set<BlockPos> cuts) {
        double dy = to.y-from.y;
        if (dy > 1 || dy < (mineable != null ? -3 : skull ? -4.75 : -1)) return false;
        if (floors(to.x,to.z,to.y-.01,to.y+.01).isEmpty()) return false;
        double top = dy > .6 ? from.y+1.26 : Math.max(from.y,to.y);
        Vec3d a = new Vec3d(from.x,top,from.z), b = new Vec3d(to.x,top,to.z);
        Box up=body(from).union(body(a)), across=body(a).union(body(b)), down=body(b).union(body(to));
        if (mineable == null || cuts == null) return clear(up) && clear(across) && clear(down);
        BlockPos startFloor=BlockPos.ofFloored(from.add(0,-.001,0)), endFloor=BlockPos.ofFloored(to.add(0,-.001,0));
        Box sweep=up.union(across).union(down);
        for (BlockPos cell : BlockPos.iterate(BlockPos.ofFloored(sweep.minX,sweep.minY-1,sweep.minZ),
                BlockPos.ofFloored(sweep.maxX,sweep.maxY,sweep.maxZ))) {
            BlockPos pos=cell.toImmutable();
            for (Box box : boxes(pos)) {
                if (!box.intersects(up) && !box.intersects(across) && !box.intersects(down)) continue;
                if (pos.equals(startFloor) || pos.equals(endFloor) || !mineable.test(pos)) return false;
                cuts.add(pos);
                break;
            }
        }
        return true;
    }

    List<Vec3d> path(Vec3d feet, Vec3d target, BlockPos mount, Set<Edge> blocked) {
        if (!clear(body(feet)) || clear(body(feet).offset(0,-.015,0))) return List.of();
        // A fallback flight may land off-center on the skull itself.
        if (mount!=null && Math.abs(feet.y-target.y)<.12 && feet.distanceTo(target)<.62
                && walkable(feet,target,true)) return List.of(target);
        // Keep the direct mining route on intact ships. If it is obstructed,
        // allow backtracking around protected blocks, missing floors or failed steps.
        if (mineable!=null) {
            var direct = search(feet,target,mount,blocked,true);
            if (!direct.isEmpty()) return direct;
        }
        return search(feet,target,mount,blocked,false);
    }

    private List<Vec3d> search(Vec3d feet, Vec3d target, BlockPos mount, Set<Edge> blocked, boolean direct) {
        // A null mount means walking to a supported dropped item.
        Predicate<Vec3d> goal = mount == null
                ? p -> Math.abs(p.x-target.x)<1.1 && Math.abs(p.z-target.z)<1.1
                        && target.y>=p.y-.45 && target.y<=p.y+2
                : target::equals;
        var queue = new PriorityQueue<>(Comparator.comparingDouble(Visit::estimate));
        Map<Vec3d,Double> costs = new HashMap<>();
        Map<Vec3d,Vec3d> parent = new HashMap<>();
        // The player's footprint can straddle a stair or extend past the deck.
        // Only join centers touching that footprint, without jumping or mining.
        for (int x=MathHelper.floor(feet.x-.30); x<=MathHelper.floor(feet.x+.30); x++) {
            for (int z=MathHelper.floor(feet.z-.30); z<=MathHelper.floor(feet.z+.30); z++) {
                for (Vec3d start : floors(x+.5,z+.5,feet.y-.6,feet.y+.6)) {
                    if (!walkable(feet,start,false)) continue;
                    double cost = feet.distanceTo(start);
                    costs.put(start,cost);
                    queue.add(new Visit(start,cost,cost+start.distanceTo(target)));
                }
            }
        }
        while (!queue.isEmpty() && costs.size()<1200) {
            Visit v = queue.remove();
            Vec3d p = v.at;
            if (v.cost > costs.get(p)) continue;
            if (goal.test(p)) {
                LinkedList<Vec3d> route = new LinkedList<>();
                for (; p!=null; p=parent.get(p)) route.addFirst(p);
                return route;
            }
            List<Vec3d> next = new ArrayList<>();
            if (mount != null) {
                int dx = Math.abs(MathHelper.floor(p.x)-MathHelper.floor(target.x));
                int dz = Math.abs(MathHelper.floor(p.z)-MathHelper.floor(target.z));
                if (dx+dz==1) next.add(target);
            }
            for (Direction d : Direction.Type.HORIZONTAL) {
                double nx=p.x+d.getOffsetX(), nz=p.z+d.getOffsetZ();
                if (direct && (Math.abs(nx-target.x)>Math.abs(p.x-target.x)
                        || Math.abs(nz-target.z)>Math.abs(p.z-target.z))) continue;
                if (Math.abs(nx-target.x)>12 || Math.abs(nz-target.z)>12) continue;
                if (mount!=null && Math.floor(nx)==Math.floor(target.x) && Math.floor(nz)==Math.floor(target.z)) continue;
                next.addAll(floors(nx,nz,p.y-(mineable!=null ? 3 : 1),p.y+1));
            }
            for (Vec3d q : next) {
                boolean skull = mount!=null && q.equals(target);
                Set<BlockPos> cuts=mineable == null ? Set.of() : new LinkedHashSet<>();
                if (Math.abs(q.y-target.y)>6 || blocked.contains(new Edge(p,q)) || !passage(p,q,skull,cuts)) continue;
                // Reserve the glide penalty for a damaging drop. A short descent onto
                // the skull should not cause an extra tunnel through the bow.
                double cost=v.cost+1+Math.abs(q.y-p.y)*.35+(q.y-p.y>.6 ? .4 : 0)
                        +(skull && p.y-q.y>3 ? 24 : 0)+cuts.size()*2;
                if (cost>=costs.getOrDefault(q,Double.POSITIVE_INFINITY)) continue;
                parent.put(q,p);
                costs.put(q,cost);
                queue.add(new Visit(q,cost,cost+Math.hypot(q.x-target.x,q.z-target.z)));
            }
        }
        return List.of();
    }
}
