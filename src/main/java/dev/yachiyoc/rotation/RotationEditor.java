package dev.yachiyoc.rotation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/** A screen-local draft. Opening the dialog never grants permission to edit or save. */
public final class RotationEditor {
    public enum State { VIEW, WARNING, EDIT }

    private final List<RotationSource> draft;
    private State state = State.VIEW;

    public RotationEditor(List<RotationSource> order) {
        draft = new ArrayList<>(order);
    }

    public State state() { return state; }
    public RotationSource at(int index) { return draft.get(index); }
    public int rankOf(RotationSource source) { return draft.indexOf(source); }

    /** A read-only index of the same draft. Grouping must never change a saved rank. */
    public List<RotationSource> byModule() {
        var groups = new LinkedHashMap<String, List<RotationSource>>();
        for (var source : draft) groups.computeIfAbsent(source.moduleId, key -> new ArrayList<>()).add(source);
        return groups.values().stream().flatMap(List::stream).toList();
    }

    public void requestEdit() {
        if (state == State.VIEW) state = State.WARNING;
    }

    public void confirm(boolean accepted) {
        if (state == State.WARNING) state = accepted ? State.EDIT : State.VIEW;
    }

    public void move(int from, int to) {
        if (state != State.EDIT || from < 0 || from >= draft.size() || to < 0 || to >= draft.size() || from == to) return;
        draft.add(to, draft.remove(from));
    }

    public void defaults() {
        if (state != State.EDIT) return;
        draft.clear();
        draft.addAll(RotationSource.DEFAULTS);
    }

    public Optional<List<String>> savedOrder() {
        return state == State.EDIT ? Optional.of(RotationSource.ids(draft)) : Optional.empty();
    }
}
