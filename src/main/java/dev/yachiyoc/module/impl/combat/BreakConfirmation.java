package dev.yachiyoc.module.impl.combat;

/** One outstanding primary break. Only a server block update can confirm air. */
final class BreakConfirmation {
    private final int sequence;
    private boolean acknowledged;
    private boolean solid;

    BreakConfirmation(int sequence) {
        this.sequence = sequence;
    }

    void solidUpdate() {
        solid = true;
    }

    void acknowledge(int through) {
        if (acknowledged) return;
        if (through >= sequence) {
            acknowledged = true;
        } else {
            // The placement can echo the new block twice before its own acknowledgement.
            solid = false;
        }
    }

    boolean corrected() {
        return acknowledged && solid;
    }
}
