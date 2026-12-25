package dev.yachiyoc.item;

/** A queued return only owns the slot it borrowed, while the visible selection is unchanged. */
final class HotbarReturn {
    private final int original, borrowed;
    private int remaining;

    HotbarReturn(int original, int borrowed, int ticks) {
        this.original = original;
        this.borrowed = borrowed;
        this.remaining = ticks;
    }

    boolean valid(int selected, int lastSent) {
        return original == selected && lastSent == borrowed;
    }

    boolean due() { return --remaining <= 0; }
}
