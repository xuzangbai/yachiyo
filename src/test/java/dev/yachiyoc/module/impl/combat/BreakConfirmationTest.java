package dev.yachiyoc.module.impl.combat;

public final class BreakConfirmationTest {
    public static void main(String[] args) {
        if (!BreakConfirmationTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");

        // The placement produced two solid updates. Its first update triggered the finish.
        var echo = new BreakConfirmation(12);
        echo.solidUpdate();
        assert !echo.corrected();
        echo.acknowledge(11);
        assert !echo.corrected();
        echo.acknowledge(12);
        assert !echo.corrected();

        // A second solid update after the placement ACK belongs to the break.
        var rejected = new BreakConfirmation(7);
        rejected.solidUpdate();
        rejected.acknowledge(6);
        rejected.solidUpdate();
        assert !rejected.corrected();
        rejected.acknowledge(7);
        assert rejected.corrected();

        // Cumulative ACKs can arrive before the server's block update.
        var cumulative = new BreakConfirmation(21);
        cumulative.acknowledge(23);
        assert !cumulative.corrected();
        cumulative.solidUpdate();
        assert cumulative.corrected();

        var next = new BreakConfirmation(24);
        next.acknowledge(23);
        next.solidUpdate();
        assert !next.corrected();
    }
}
