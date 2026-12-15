package dev.yachiyoc.platform;

import baritone.api.process.IBaritoneProcess;
import baritone.api.process.PathingCommandType;

public final class BaritonePauseTest {
    public static void main(String[] args) {
        if (!BaritonePauseTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        var process = new BaritonePause.PauseProcess();
        assert !process.isActive();
        assert process.isTemporary();
        assert process.priority() > IBaritoneProcess.DEFAULT_PRIORITY;

        // Equal objects may still belong to independent callers.
        Object first = new String("owner");
        Object second = new String("owner");
        process.setPaused(first, true);
        process.setPaused(first, true);
        process.setPaused(second, false);
        assert process.isActive();
        var command = process.onTick(false, true);
        assert command.commandType == PathingCommandType.REQUEST_PAUSE;
        assert command.goal == null;

        process.setPaused(second, true);
        process.onLostControl();
        process.setPaused(first, false);
        assert process.isActive();
        process.setPaused(second, false);
        assert !process.isActive();
    }
}
