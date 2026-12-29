package dev.yachiyoc.render;

/** Stable shader IDs, shared by the world and the editor. The existing beam layout stays untouched. */
public enum LaserPreset {
    CLASSIC(0), FLOW(1), LIGHTNING(2), HELIX(3), NOVA(4);

    public final int shaderId;

    LaserPreset(int shaderId) {
        this.shaderId = shaderId;
    }

    // The shader uses whole numbers of cycles in 16 seconds. A short clock keeps sub-frame precision.
    public record Frame(LaserPreset preset, float glow, int timeMillis) { }

    public Frame frame(double glow, double speed) {
        double seconds = System.nanoTime() * 1e-9 * speed;
        int millis = this == CLASSIC ? 0 : Math.floorMod((long) (seconds * 1000), 16000);
        return new Frame(this, (float) glow, millis);
    }
}
