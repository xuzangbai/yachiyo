package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.render.Render;
import dev.yachiyoc.render.RenderApi;
import dev.yachiyoc.render.ShapeMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;

final class ShipOverlay {
    private static final int ROUTE = 0xDD52A9E8, NEXT = 0xFF55E6FF, VISITED = 0x887F94A4;
    private static final int LOCK = 0xFFFFBF56, FLOOR = 0xFF75F099;
    private static final int PREDICTED = 0xE6F5F5F5, DETOUR = 0xFF39E89F, BLOCKED = 0xFFFF5852;
    private final RenderApi render = Render.api();
    private List<ShipRoute.Point> route;
    private Vec3d[] vertices = {};
    private Box[] legBounds = {};

    void draw(MinecraftClient client, ExpeditionLog.Trip trip, RealtimeRoute.Leg live, Vec3d landing, Vec3d lock, List<Vec3d> walk,
              FlightPreview flight) {
        if (trip == null && live == null && landing == null && walk.isEmpty() && (flight == null || flight.forward.points.isEmpty())) return;
        boolean previous = render.throughWalls();
        render.throughWalls(true);
        try {
            if (trip != null && trip.route != null && !trip.route.isEmpty()) drawRoute(client,trip);
            if (live != null) {
                var camera = render.cameraPos();
                var to = center(live.center());
                double range = Math.max(96,client.options.getViewDistance().getValue()*16.0);
                drawLeg(center(live.origin()),to,camera,range,NEXT,2.5f);
                if (camera.squaredDistanceTo(to) <= range*range)
                    render.box(Box.of(to,1,1,1),0x4455E6FF,NEXT,ShapeMode.BOTH);
                drawMarker(camera,to,Text.translatable("elytra.yachiyoc.live_marker",Math.round(camera.distanceTo(to))));
            }
            if (landing != null) drawLanding(landing,lock);
            if (flight != null) {
                for (int i=1;i<flight.route.size();i++)
                    render.line(flight.route.get(i-1),flight.route.get(i),0xFFCA90FF,2);
                drawFlightPath(flight.forward, PREDICTED, 2);
                drawFlightPath(flight.detour, DETOUR, 3);
            }
            if (!walk.isEmpty() && client.player != null) {
                Vec3d from = client.player.getEntityPos().add(0,.08,0);
                for (Vec3d point : walk) {
                    Vec3d to = point.add(0,.08,0);
                    // Show the checked sweep: climb before crossing, descend after clearing the lip.
                    if (Math.abs(from.y-to.y)>.01 && from.subtract(to).horizontalLength()>.01) {
                        Vec3d corner = from.y<to.y ? new Vec3d(from.x,to.y,from.z) : new Vec3d(to.x,from.y,to.z);
                        render.line(from,corner,FLOOR,2);
                        from = corner;
                    }
                    if (from.squaredDistanceTo(to) > .0001) render.line(from,to,FLOOR,2);
                    render.box(Box.of(to,.16,.10,.16),0x8855E6FF,NEXT,ShapeMode.BOTH);
                    from = to;
                }
            }
        } finally {
            render.throughWalls(previous);
        }
    }

    private void drawFlightPath(FlightPreview.Trace path, int color, float pixels) {
        if (path.points.size() < 2) return;
        Vec3d from = path.points.getFirst();
        float width = render.billboardPixelSize(from) * pixels;
        for (int i = 1; i < path.points.size(); i++) {
            Vec3d to = path.points.get(i);
            float nextWidth = render.billboardPixelSize(to) * pixels;
            render.ribbon(from, to, width, nextWidth, color);
            from = to;
            width = nextWidth;
        }
        if (path.blocked) render.box(Box.of(from, .45, .45, .45), 0x55FF5852, BLOCKED, ShapeMode.BOTH);
        else render.box(Box.of(from, .16, .16, .16), 0, color, ShapeMode.LINES);
    }

    private void drawRoute(MinecraftClient client, ExpeditionLog.Trip trip) {
        if (route != trip.route) {
            route = trip.route;
            vertices = new Vec3d[route.size()+1];
            legBounds = new Box[route.size()];
            vertices[0] = trip.origin != null ? center(trip.origin) : null;
            for (int i = 0; i < route.size(); i++) {
                vertices[i+1] = center(route.get(i));
                if (vertices[i] != null) legBounds[i] = new Box(vertices[i],vertices[i+1]).expand(0.01);
            }
        }
        Vec3d camera = render.cameraPos();
        double range = Math.max(96,client.options.getViewDistance().getValue()*16.0);
        Box visible = new Box(camera,camera).expand(range);
        for (int i = 0; i < route.size(); i++) {
            Vec3d from = vertices[i], to = vertices[i+1];
            int color = i == trip.next ? NEXT : i < trip.next ? VISITED : ROUTE;
            if (legBounds[i] != null && visible.intersects(legBounds[i])) {
                drawLeg(from,to,camera,range,color,i == trip.next ? 2.5f : 1.5f);
            }
            if (visible.contains(to)) render.box(Box.of(to,1,1,1),(color & 0xFFFFFF) | 0x44000000,color,ShapeMode.BOTH);
            if (i == trip.next) drawMarker(camera,to,Text.translatable("elytra.yachiyoc.route_marker",
                    i+1,route.size(),Math.round(camera.distanceTo(to))));
        }
    }

    private void drawMarker(Vec3d camera, Vec3d to, Text label) {
        Vec3d offset = to.subtract(camera);
        double distance = offset.length();
        double labelDistance = Math.min(distance,64);
        Vec3d anchor = distance > 64 ? camera.add(offset.multiply(64/distance)) : to;
        render.text(label,anchor.add(0,Math.max(1,labelDistance*0.025),0),
                Math.max(1,(float)labelDistance/16),NEXT,true,true);
    }

    private static Vec3d center(ShipRoute.Point point) {
        return new Vec3d(point.x()+0.5,point.y()+0.5,point.z()+0.5);
    }

    private void drawLeg(Vec3d from, Vec3d to, Vec3d camera, double range, int color, float pixels) {
        Vec3d delta = to.subtract(from);
        double length = delta.length();
        if (length < 0.001) return;
        Vec3d direction = delta.multiply(1.0/length);
        double along = camera.subtract(from).dotProduct(direction);
        Vec3d nearest = from.add(direction.multiply(along));
        double remaining = range*range - nearest.squaredDistanceTo(camera);
        if (remaining <= 0) return;
        double half = Math.sqrt(remaining);
        double begin = Math.max(0,along-half), end = Math.min(length,along+half);
        if (begin >= end) return;
        Vec3d a = from.add(direction.multiply(begin)), b = from.add(direction.multiply(end));
        render.ribbon(a,b,Math.max(0.07f,render.billboardPixelSize(a)*pixels),
                Math.max(0.07f,render.billboardPixelSize(b)*pixels),color);
    }

    private void drawLanding(Vec3d landing, Vec3d lock) {
        Vec3d floor = landing.add(0,0.035,0);
        render.box(Box.of(lock,1.25,0.42,1.25),0x32FFBF56,LOCK,ShapeMode.BOTH);
        render.line(lock,floor,LOCK,2);
        render.box(Box.of(floor,1.8,0.07,1.8),0x7075F099,FLOOR,ShapeMode.BOTH);
        render.line(floor.add(-1.2,0.05,0),floor.add(1.2,0.05,0),FLOOR,2);
        render.line(floor.add(0,0.05,-1.2),floor.add(0,0.05,1.2),FLOOR,2);
    }
}
