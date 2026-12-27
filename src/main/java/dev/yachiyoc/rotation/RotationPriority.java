package dev.yachiyoc.rotation;

import java.util.List;
import java.util.Objects;

/**
 * One rotation owner per movement update. Higher ranked late requests (e.g. printing)
 * can displace a scheduled turn, but never an interaction that has already happened.
 */
final class RotationPriority {
    private List<RotationSource> order = RotationSource.DEFAULTS;
    private RotationSource owner;
    private boolean committed;
    private RotationSource steering;

    List<RotationSource> order() { return order; }

    void configure(List<String> ids) {
        order = RotationSource.normalize(ids);
    }

    boolean ahead(RotationSource a, RotationSource b) {
        return order.indexOf(a) < order.indexOf(b);
    }

    void beginTick() {
        owner = null;
        committed = false;
        steering = null;
    }

    boolean available(RotationSource source) {
        return owner == null || (!committed && ahead(source, owner));
    }

    // A callback can still use the turn it just committed, but cannot queue it twice.
    boolean conflicts(RotationSource source) {
        return !owns(source) && !available(source);
    }

    boolean claim(RotationSource source) {
        if (!available(source)) return false;
        owner = Objects.requireNonNull(source);
        return true;
    }

    boolean owns(RotationSource source) { return owner == source; }

    void commit() { committed = true; }

    void release(RotationSource source) {
        if (steering != null && steering.belongsTo(source)) steering = null;
        if (owner != null && owner.belongsTo(source)) {
            owner = steering;
            committed = false;
        }
    }

    // Keep the planned course as a fallback if a higher turn is cancelled before travel.
    void steer(RotationSource source) {
        steering = source;
        if (available(source)) claim(source);
    }

    boolean steering() { return steering != null; }

    boolean idle() { return owner == null && steering == null && !committed; }
}
