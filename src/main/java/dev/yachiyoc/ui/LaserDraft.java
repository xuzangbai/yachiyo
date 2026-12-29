package dev.yachiyoc.ui;

import dev.yachiyoc.module.impl.render.LaserEyes;
import dev.yachiyoc.render.LaserBeam;

import java.util.*;

/** The live renderer only sees a saved snapshot, including when switching types mid-edit. */
final class LaserDraft {
    final Set<String> targets;
    final Map<String, List<LaserBeam>> overrides;
    private List<LaserBeam> defaults;
    private String id;
    private int index;

    LaserDraft(LaserEyes module) {
        targets = module.targets();
        overrides = new LinkedHashMap<>(module.layouts());
    }

    void select(String id, double width) {
        this.id = id;
        defaults = LaserBeam.defaults(id, width);
        index = 0;
    }

    String id() { return id; }
    int index() { return index; }
    List<LaserBeam> beams() { return overrides.getOrDefault(id, defaults); }
    LaserBeam beam() { return beams().get(index); }

    void pick(int next) { index = Math.floorMod(next, beams().size()); }

    void add() {
        if (beams().size() == LaserBeam.MAX_BEAMS) return;
        var next = new ArrayList<>(beams());
        var b = beam();
        // Prefer the centre of the forehead, then fan out without stacking emitters.
        double gap = Math.max(.065, b.width() * 1.25);
        for (int i = 0; i < LaserBeam.MAX_BEAMS; i++) {
            int side = (i + 1) / 2 * (i % 2 == 0 ? -1 : 1);
            var candidate = new LaserBeam(round(side * gap), round(gap), b.z(), b.width(), b.color());
            if (next.stream().noneMatch(p -> p.x() == candidate.x() && p.y() == candidate.y())) {
                index = next.size();
                next.add(candidate);
                store(next);
                return;
            }
        }
    }

    void remove() {
        if (beams().size() <= 1) return;
        var next = new ArrayList<>(beams());
        next.remove(index);
        index = Math.min(index, next.size() - 1);
        store(next);
    }

    void reset() {
        overrides.remove(id);
        index = 0;
    }

    void matchStyle() {
        var source = beam();
        store(beams().stream().map(b -> new LaserBeam(b.x(), b.y(), b.z(), source.width(), source.color())).toList());
    }

    void color(int color) {
        var b = beam();
        if (color != b.color()) replace(new LaserBeam(b.x(), b.y(), b.z(), b.width(), color));
    }

    void move(double x, double y, double z) {
        var b = beam();
        replace(new LaserBeam(offset(x), offset(y), offset(z), b.width(), b.color()));
    }

    enum Axis {
        WIDTH, X, Y, Z;

        double value(LaserBeam b) {
            return switch (this) {
                case WIDTH -> b.width();
                case X -> b.x();
                case Y -> b.y();
                case Z -> b.z();
            };
        }
    }

    void set(Axis axis, double number) {
        if (!Double.isFinite(number)) return;
        var b = beam();
        switch (axis) {
            case WIDTH -> replace(new LaserBeam(b.x(), b.y(), b.z(),
                    Math.clamp(round(number), LaserBeam.MIN_WIDTH, LaserBeam.MAX_WIDTH), b.color()));
            case X -> move(number, b.y(), b.z());
            case Y -> move(b.x(), number, b.z());
            case Z -> move(b.x(), b.y(), number);
        }
    }

    private static double offset(double v) { return Math.clamp(round(v), -LaserBeam.LIMIT, LaserBeam.LIMIT); }
    private static double round(double v) { return Math.round(v * 1000) / 1000.0; }

    private void replace(LaserBeam replacement) {
        if (replacement.equals(beam())) return;
        var next = new ArrayList<>(beams());
        next.set(index, replacement);
        store(next);
    }

    private void store(List<LaserBeam> next) {
        if (next.equals(defaults)) overrides.remove(id);
        else overrides.put(id, List.copyOf(next));
    }
}
