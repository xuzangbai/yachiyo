package dev.yachiyoc.platform;

import baritone.api.BaritoneAPI;
import baritone.api.process.IBaritoneProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import net.fabricmc.loader.api.FabricLoader;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Client-thread pause requests. Each caller releases its own request with the same owner instance. */
public final class BaritonePause {
    private BaritonePause() {}

    private static final boolean INSTALLED = FabricLoader.getInstance().isModLoaded("baritone-meteor")
            || FabricLoader.getInstance().isModLoaded("baritone");

    public static void setPaused(Object owner, boolean paused) {
        if (!INSTALLED) return;
        try {
            PauseProcess.update(owner, paused);
        } catch (LinkageError | RuntimeException error) {
            Debug.logThrottled("baritone", 5000, "Pause unavailable: %s", error);
        }
    }

    // Keep optional API references out of the outer class's fields and method signatures.
    static final class PauseProcess implements IBaritoneProcess {
        private static final PathingCommand PAUSE = new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        private static PauseProcess primary;
        private final Set<Object> owners = Collections.newSetFromMap(new IdentityHashMap<>());

        private static void update(Object owner, boolean paused) {
            if (primary == null) {
                if (!paused) return;
                var process = new PauseProcess();
                BaritoneAPI.getProvider().getPrimaryBaritone().getPathingControlManager().registerProcess(process);
                primary = process;
            }
            primary.setPaused(owner, paused);
        }

        void setPaused(Object owner, boolean paused) {
            if (paused) owners.add(owner);
            else owners.remove(owner);
        }

        // A temporary process leaves the underlying path and all other pause requests intact.
        @Override public boolean isTemporary() { return true; }
        @Override public boolean isActive() { return !owners.isEmpty(); }
        @Override public double priority() { return 0; } // Same as Baritone's manual pause.
        @Override public PathingCommand onTick(boolean calcFailed, boolean safeToCancel) { return PAUSE; }
        @Override public void onLostControl() {}
        @Override public String displayName0() { return "YachiyoC"; }
    }
}
