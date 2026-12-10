package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

final class FlightPreview {
    static final class Trace {
        final List<Vec3d> points = new ArrayList<>();
        boolean blocked;

        void start(Vec3d position) {
            points.clear();
            points.add(position);
            blocked = false;
        }

        void step(Vec3d position, boolean clear) {
            points.add(position);
            blocked = !clear;
        }
    }

    final Trace forward = new Trace();
    final List<Vec3d> route = new ArrayList<>();
    Trace detour = new Trace();
    Trace candidate = new Trace();

    void clear() {
        route.clear();
        forward.points.clear();
        detour.points.clear();
    }

    void selectCandidate(boolean differentFromForward) {
        if (!differentFromForward) {
            detour.points.clear();
            return;
        }
        Trace previous = detour;
        detour = candidate;
        candidate = previous;
    }
}
