package dev.yachiyoc.item;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One editable page. Shared values live on modes. An optional tick value on an edge
 * detaches just that source, even when its current value equals the shared value.
 */
public final class SwitchBoard<M extends Enum<M> & SwitchBoard.Mode> {
    public interface Mode {
        boolean timed();
    }

    public record Link<M>(M mode, Integer ticks) {}
    public record Links<M>(Map<String, Integer> shared, Map<String, Link<M>> modules) {
        public Links {
            shared = snapshot(shared);
            modules = snapshot(modules);
        }

        private static <V> Map<String, V> snapshot(Map<String, V> values) {
            if (values == null || values.isEmpty()) return Map.of();
            return Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }
    }

    private final List<SwitchSource> sources;
    private final List<M> modes;
    private final M initial;
    private final EnumMap<M, Integer> shared;
    private final EnumMap<SwitchSource, M> targets = new EnumMap<>(SwitchSource.class);
    private final EnumMap<SwitchSource, Integer> branches = new EnumMap<>(SwitchSource.class);
    private M fallback;
    private boolean enabled;

    SwitchBoard(SwitchSource.Channel channel, M initial, boolean enabled, M fallback, int ticks, Links<M> links) {
        sources = SwitchSource.forChannel(channel);
        modes = List.of(initial.getDeclaringClass().getEnumConstants());
        shared = new EnumMap<>(initial.getDeclaringClass());
        this.initial = initial;
        this.enabled = enabled;
        this.fallback = fallback;
        for (M mode : modes) {
            Integer value = links.shared().get(mode.name());
            shared.put(mode, value == null || mode == fallback ? ticks : clamp(value));
        }
        for (var source : sources) {
            Link<M> link = links.modules().get(source.moduleId);
            if (link == null || link.mode() == null) continue;
            targets.put(source, link.mode());
            if (link.mode().timed() && link.ticks() != null) branches.put(source, clamp(link.ticks()));
        }
    }

    private static int clamp(int ticks) { return Math.clamp(ticks, 1, ItemSwitchSettings.MAX_TICKS); }

    public List<SwitchSource> sources() { return sources; }
    public List<M> modes() { return modes; }
    public boolean enabled() { return enabled; }
    public void toggle() { enabled = !enabled; }
    public M mode(SwitchSource source) {
        if (!sources.contains(source)) throw new IllegalArgumentException("Unregistered switch source " + source);
        return targets.getOrDefault(source, fallback);
    }
    public int ticks(M mode) { return shared.get(mode); }
    public int ticks(SwitchSource source) {
        Integer custom = branches.get(source);
        return custom == null ? ticks(mode(source)) : custom;
    }
    public boolean separate(SwitchSource source) { return branches.containsKey(source); }

    public void connect(SwitchSource source, M mode) {
        if (!sources.contains(source) || !shared.containsKey(mode)) throw new IllegalArgumentException();
        targets.put(source, mode);
        branches.remove(source);
    }

    public void split(SwitchSource source) {
        if (mode(source).timed()) branches.put(source, ticks(source));
    }

    public void setTicks(SwitchSource source, int value) {
        if (separate(source)) branches.put(source, clamp(value));
    }

    public void setTicks(M mode, int value) {
        if (mode.timed()) shared.put(mode, clamp(value));
    }

    public void reset() {
        enabled = true;
        fallback = initial;
        targets.clear();
        branches.clear();
        shared.replaceAll((mode, ticks) -> 1);
    }

    // Retain the old mode/ticks fields as the default for old files and newly registered clients.
    M defaultMode() {
        if (sources.isEmpty()) return fallback;
        M first = mode(sources.getFirst());
        for (var source : sources) if (mode(source) != first) return fallback;
        return first;
    }

    Links<M> links() {
        M base = defaultMode();
        var params = new LinkedHashMap<String, Integer>();
        var edges = new LinkedHashMap<String, Link<M>>();
        for (M mode : modes) {
            if (mode.timed() && ticks(mode) != ticks(base)) params.put(mode.name(), ticks(mode));
        }
        for (var source : sources) {
            if (mode(source) != base || separate(source))
                edges.put(source.moduleId, new Link<>(mode(source), branches.get(source)));
        }
        return new Links<>(params, edges);
    }
}
