package dev.yachiyoc.rotation;

/** Concrete rotation timing modes. */
public enum RotationMode {
    NONE,
    DELAY_MOVEMENT,
    MOVEMENT_POST,
    LEGACY_SILENT,
    SILENT_MOVEMENT,
    CLIENT_SILENT,
    PRECISE_CLIENT_SILENT;

    public boolean isClientSilent() {
        return this == CLIENT_SILENT || this == PRECISE_CLIENT_SILENT;
    }
}
