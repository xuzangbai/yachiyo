package dev.yachiyoc.item;

/** Applies only to clients of HotbarSwitchController. The local selection is restored immediately. */
public record HotbarSwitchSettings(boolean enabled, Mode mode, int ticks, SwitchBoard.Links<Mode> links) {
    public enum Mode implements SwitchBoard.Mode {
        NEXT_TICK, TRANSACTION, DELAYED;
        public boolean timed() { return this == DELAYED; }

        int returnTicks(int ticks) {
            return switch (this) {
                case NEXT_TICK -> 1;
                case TRANSACTION -> 3;
                case DELAYED -> ticks;
            };
        }
    }

    public static final int MAX_TICKS = ItemSwitchSettings.MAX_TICKS;
    public static final HotbarSwitchSettings DEFAULT = new HotbarSwitchSettings(true, Mode.NEXT_TICK, 1);

    public HotbarSwitchSettings(boolean enabled, Mode mode, int ticks) { this(enabled, mode, ticks, null); }

    public HotbarSwitchSettings(SwitchBoard<Mode> board) {
        this(board.enabled(), board.defaultMode(), board.ticks(board.defaultMode()), board.links());
    }

    public HotbarSwitchSettings {
        if (mode == null) mode = Mode.NEXT_TICK;
        ticks = Math.clamp(ticks, 1, MAX_TICKS);
        if (links == null) links = new SwitchBoard.Links<>(null, null);
    }

    public SwitchBoard<Mode> board() {
        return new SwitchBoard<>(SwitchSource.Channel.HOTBAR, Mode.NEXT_TICK, enabled, mode, ticks, links);
    }

    public boolean usesTickDelay() { return enabled && mode.timed(); }

    int returnTicks() { return mode.returnTicks(ticks); }
}
