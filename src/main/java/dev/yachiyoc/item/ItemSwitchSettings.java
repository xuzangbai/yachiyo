package dev.yachiyoc.item;

/** Persisted independently of the modules that request an inventory operation. */
public record ItemSwitchSettings(boolean enabled, Mode mode, int ticks) {
    public enum Mode { PLAYER_FIRST, ITEM_FIRST, LEGACY }

    public static final int MAX_TICKS = 10;
    public static final ItemSwitchSettings DEFAULT = new ItemSwitchSettings(true, Mode.ITEM_FIRST, 1);

    public ItemSwitchSettings {
        if (mode == null) mode = Mode.ITEM_FIRST;
        ticks = Math.clamp(ticks, 1, MAX_TICKS);
    }

    public boolean usesTickDelay() {
        return enabled && mode != Mode.LEGACY;
    }
}
