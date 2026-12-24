package dev.yachiyoc.item;

import com.google.gson.Gson;
import dev.yachiyoc.config.ConfigData;

import static dev.yachiyoc.item.ItemSwitchSettings.Mode.*;

public final class ItemSwitchTest {
    private static final Object FOOD = new Object(), GEAR = new Object();

    public static void main(String[] args) {
        if (!ItemSwitchTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        for (int ticks = 1; ticks <= ItemSwitchSettings.MAX_TICKS; ticks++) {
            itemFirst(ticks, false);
            itemFirst(ticks, true);
            playerFirst(ticks);
        }
        cancellation();
        fairness();
        automatedSneak();
        legacySprint();
        direct();
        config();
        System.out.println("Item switching passed: tick boundaries, movement, arbitration, cancellation and config");
    }

    // Poll from the same phase each tick. The first sample can happen after a
    // start-of-tick request or before an end-of-tick request.
    private static void itemFirst(int ticks, boolean end) {
        var gate = new SwitchGate(new ItemSwitchSettings(true, ITEM_FIRST, ticks));
        gate.beginTick();
        if (end) assert !gate.sample(true);
        assert !gate.acquire(FOOD, true);
        for (int n = 1; n <= ticks; n++) {
            if (end) gate.beginTick();
            assert !gate.acquire(GEAR, true);
            assert gate.sample(true) : "missing pause " + n;
            assert !gate.sample(true) : "duplicate sample advanced the counter";
            if (!end) gate.beginTick();
            assert gate.acquire(FOOD, false) == (n == ticks) : "early or late grant";
        }
        assert gate.acquire(FOOD, false) : "cannot finish multi-click transfer";
        assert !gate.acquire(GEAR, false) : "two independent modules in one tick";
        gate.beginTick();
        assert !gate.sample(true) : "held keys did not resume";
    }

    private static void playerFirst(int ticks) {
        var gate = new SwitchGate(new ItemSwitchSettings(true, PLAYER_FIRST, ticks));
        for (int n = 0; n < 16; n++) {
            gate.beginTick();
            assert !gate.acquire(FOOD, true);
            assert !gate.sample(true) : "suppressed player input";
        }
        for (int n = 1; n <= ticks; n++) {
            gate.beginTick();
            assert !gate.sample(false);
            assert gate.acquire(FOOD, false) == (n == ticks);
        }
        gate.beginTick();
        assert !gate.acquire(FOOD, true) : "new movement invalidates quiet period";
    }

    private static void cancellation() {
        var gate = new SwitchGate(ItemSwitchSettings.DEFAULT);
        gate.beginTick();
        assert !gate.acquire(FOOD, true);
        gate.cancel(FOOD);
        assert !gate.sample(true);
        assert !gate.acquire(GEAR, true);
        gate.beginTick();
        assert gate.sample(true);
        // Abandoned operations never replay and cannot keep pausing input.
        gate.beginTick();
        assert !gate.sample(false);
        assert gate.acquire(FOOD, false);
        gate.beginTick();
        assert !gate.sample(true);
    }

    private static void fairness() {
        var gate = new SwitchGate(ItemSwitchSettings.DEFAULT);
        var third = new Object();
        gate.beginTick();
        gate.sample(false);
        assert gate.acquire(FOOD, false);
        assert !gate.acquire(GEAR, false);
        assert !gate.acquire(third, false);
        assert gate.acquire(FOOD, false) : "a waiting caller split an active transfer";
        gate.beginTick();
        gate.sample(false);
        assert !gate.acquire(FOOD, false) : "early tick phase starved the previous waiter";
        assert gate.acquire(GEAR, false);
        assert !gate.acquire(third, false);
        gate.beginTick();
        gate.sample(false);
        assert gate.acquire(third, false);
        gate.beginTick();
        gate.sample(false);
        assert gate.acquire(GEAR, false) : "abandoned request blocked a later caller";
        assert !gate.acquire(FOOD, false, true);
        gate.beginTick();
        assert !gate.acquire(FOOD, false, true) : "sprint had not stopped";
        assert gate.sample(false);
        assert gate.acquire(FOOD, false, false);
    }

    private static void automatedSneak() {
        for (var mode : ItemSwitchSettings.Mode.values()) {
            var gate = new SwitchGate(new ItemSwitchSettings(true, mode, 3));
            for (int tick = 0; tick <= 3; tick++) {
                gate.beginTick();
                boolean granted = gate.acquire(GEAR, tick == 0);
                assert granted == (mode == LEGACY || tick == 3);
                assert gate.needsIdleInput() != granted;
                assert gate.sample(!gate.needsIdleInput()) == (mode == ITEM_FIRST && !granted);
                assert !gate.needsIdleInput();
            }
        }
        var gate = new SwitchGate(new ItemSwitchSettings(true, PLAYER_FIRST, 1));
        gate.beginTick();
        assert !gate.acquire(GEAR, true);
        assert gate.needsIdleInput();
        assert !gate.sample(true) : "physical sneak must remain active";
        gate.beginTick();
        assert !gate.acquire(GEAR, true);
        gate.cancel(GEAR);
        assert !gate.needsIdleInput() : "cancelled operation still inhibits automatic sneak";
    }

    private static void legacySprint() {
        var gate = new SwitchGate(new ItemSwitchSettings(true, LEGACY, 10));
        gate.beginTick();
        assert !gate.acquire(FOOD, true, true) : "swapped while sprinting";
        assert !gate.needsIdleInput() : "legacy must keep automatic sneak";
        assert gate.sample(true) : "missing sprint pause";
        assert !gate.acquire(FOOD, true, true) : "sprint had not stopped";
        assert gate.acquire(FOOD, true, false) : "walking should not add a delay";
        assert gate.acquire(FOOD, true, false) : "cannot finish a grouped transfer";
        gate.beginTick();
        assert !gate.sample(true) : "sprint pause leaked into the next tick";
        assert !gate.acquire(GEAR, false, true) : "missed sprint without direction keys";
        gate.beginTick();
        assert gate.sample(true);
        assert gate.acquire(GEAR, true, false);
        gate.beginTick();
        assert !gate.acquire(FOOD, true, true);
        gate.cancel(FOOD);
        assert !gate.sample(true);
        assert new SwitchGate(new ItemSwitchSettings(false, LEGACY, 10)).acquire(FOOD, true, true);
    }

    private static void direct() {
        for (boolean enabled : new boolean[]{true, false}) {
            var gate = new SwitchGate(new ItemSwitchSettings(enabled, enabled ? LEGACY : ITEM_FIRST, 10));
            gate.beginTick();
            assert gate.acquire(FOOD, true);
            assert !gate.sample(true);
            assert gate.acquire(GEAR, true) != enabled : "legacy still coordinates callers";
            gate.beginTick();
            assert gate.acquire(GEAR, true);
        }
    }

    private static void config() {
        var gson = new Gson();
        var data = gson.fromJson("{}", ConfigData.class);
        assert data.itemSwitch.equals(ItemSwitchSettings.DEFAULT);
        assert new ItemSwitchSettings(true, null, 0).equals(ItemSwitchSettings.DEFAULT);
        assert new ItemSwitchSettings(true, LEGACY, 200).ticks() == ItemSwitchSettings.MAX_TICKS;
        data.itemSwitch = new ItemSwitchSettings(false, PLAYER_FIRST, 7);
        assert gson.fromJson(gson.toJson(data), ConfigData.class).itemSwitch.equals(data.itemSwitch);
    }
}
