package dev.yachiyoc.item;

/** Persisted independently of the modules that request an inventory operation. */
public record ItemSwitchSettings(boolean enabled, Mode mode, int ticks, SwitchBoard.Links<Mode> links) {
    public enum Mode implements SwitchBoard.Mode {
        PLAYER_FIRST, ITEM_FIRST, LEGACY;
        public boolean timed() { return this != LEGACY; }
    }

    public static final int MAX_TICKS = 10;
    public static final ItemSwitchSettings DEFAULT = new ItemSwitchSettings(true, Mode.ITEM_FIRST, 1);

    public ItemSwitchSettings(boolean enabled, Mode mode, int ticks) { this(enabled, mode, ticks, null); }

    public ItemSwitchSettings(SwitchBoard<Mode> board) {
        this(board.enabled(), board.defaultMode(), board.ticks(board.defaultMode()), board.links());
    }

    public ItemSwitchSettings {
        if (mode == null) mode = Mode.ITEM_FIRST;
        ticks = Math.clamp(ticks, 1, MAX_TICKS);
        if (links == null) links = new SwitchBoard.Links<>(null, null);
    }

    public SwitchBoard<Mode> board() {
        return new SwitchBoard<>(SwitchSource.Channel.INVENTORY, Mode.ITEM_FIRST, enabled, mode, ticks, links);
    }

    public boolean usesTickDelay() {
        return enabled && mode.timed();
    }
}
