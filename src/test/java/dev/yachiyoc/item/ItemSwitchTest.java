package dev.yachiyoc.item;

import com.google.gson.Gson;
import dev.yachiyoc.config.ConfigData;

import static dev.yachiyoc.item.ItemSwitchSettings.Mode.*;

public final class ItemSwitchTest {
    private static final SwitchSource FOOD = SwitchSource.FOOD, GEAR = SwitchSource.ELYTRA;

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
        hotbar();
        config();
        routing();
        mixedModes();
        System.out.println("Item switching passed: tick boundaries, movement, arbitration, routing, branches and config");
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
        var third = SwitchSource.FILL;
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

    private static void hotbar() {
        for (int delay = 1; delay <= HotbarSwitchSettings.MAX_TICKS; delay++) {
            var pending = new HotbarReturn(0, 5, delay);
            assert pending.valid(0, 5);
            assert !pending.valid(1, 5) : "manual changes must win";
            assert !pending.valid(0, 6) : "a new packet supersedes a borrowed slot";
            for (int i = 1; i <= delay; i++) assert pending.due() == (i == delay);
        }
        assert new HotbarSwitchSettings(true, null, 0).equals(HotbarSwitchSettings.DEFAULT);
        assert !HotbarSwitchSettings.DEFAULT.usesTickDelay();
        assert new HotbarSwitchSettings(true, HotbarSwitchSettings.Mode.NEXT_TICK, 8).returnTicks() == 1;
        assert new HotbarSwitchSettings(true, HotbarSwitchSettings.Mode.TRANSACTION, 8).returnTicks() == 3;
        assert new HotbarSwitchSettings(true, HotbarSwitchSettings.Mode.DELAYED, 8).returnTicks() == 8;
        assert !new HotbarSwitchSettings(false, HotbarSwitchSettings.Mode.DELAYED, 4).usesTickDelay();
        assert new HotbarSwitchSettings(true, HotbarSwitchSettings.Mode.DELAYED, 100).ticks() == 10;
    }

    private static void config() {
        var gson = new Gson();
        var data = gson.fromJson("{}", ConfigData.class);
        assert data.itemSwitch.equals(ItemSwitchSettings.DEFAULT);
        assert data.hotbarSwitch.equals(HotbarSwitchSettings.DEFAULT);
        for (var mode : HotbarSwitchSettings.Mode.values()) {
            data.hotbarSwitch = new HotbarSwitchSettings(true, mode, 7);
            var saved = gson.fromJson(gson.toJson(data), ConfigData.class);
            assert saved.hotbarSwitch.equals(data.hotbarSwitch);
            assert saved.itemSwitch.equals(ItemSwitchSettings.DEFAULT);
        }
        assert new ItemSwitchSettings(true, null, 0).equals(ItemSwitchSettings.DEFAULT);
        assert new ItemSwitchSettings(true, LEGACY, 200).ticks() == ItemSwitchSettings.MAX_TICKS;
        data.itemSwitch = new ItemSwitchSettings(false, PLAYER_FIRST, 7);
        assert gson.fromJson(gson.toJson(data), ConfigData.class).itemSwitch.equals(data.itemSwitch);
    }

    private static void routing() {
        var gson = new Gson();
        var data = gson.fromJson("""
                {"itemSwitch":{"enabled":true,"mode":"PLAYER_FIRST","ticks":6},
                 "hotbarSwitch":{"enabled":true,"mode":"DELAYED","ticks":4}}
                """, ConfigData.class);
        var board = data.itemSwitch.board();
        var hotbar = data.hotbarSwitch.board();
        var firework = SwitchSource.FIREWORK;
        assert board.sources().equals(java.util.List.of(SwitchSource.values()));
        assert hotbar.sources().equals(java.util.List.of(firework, SwitchSource.ELYTRA_CONTROL));
        for (var source : board.sources()) {
            assert board.mode(source) == PLAYER_FIRST && board.ticks(source) == 6;
            assert !board.separate(source);
        }
        board.connect(GEAR, ITEM_FIRST);
        board.split(FOOD);
        assert board.ticks(FOOD) == 6;
        board.setTicks(PLAYER_FIRST, 3);
        board.setTicks(ITEM_FIRST, 5);
        assert board.ticks(FOOD) == 6 && board.ticks(firework) == 3 && board.ticks(GEAR) == 5;
        board.setTicks(FOOD, -1);
        assert board.ticks(FOOD) == 1;
        board.setTicks(FOOD, 3);
        board.connect(SwitchSource.AURA, LEGACY);
        board.split(SwitchSource.AURA);
        assert !board.separate(SwitchSource.AURA);
        hotbar.split(firework);
        hotbar.setTicks(firework, 20);
        assert data.itemSwitch.board().ticks(FOOD) == 6 && data.hotbarSwitch.board().ticks(firework) == 4;
        data.itemSwitch = new ItemSwitchSettings(board);
        data.hotbarSwitch = new HotbarSwitchSettings(hotbar);
        var saved = gson.fromJson(gson.toJson(data), ConfigData.class);
        board = saved.itemSwitch.board();
        hotbar = saved.hotbarSwitch.board();
        assert board.ticks(GEAR) == 5 && board.mode(GEAR) == ITEM_FIRST;
        assert board.mode(SwitchSource.AURA) == LEGACY;
        assert board.separate(FOOD) : "equal values must not collapse a branch";
        board.setTicks(PLAYER_FIRST, 8);
        assert board.ticks(FOOD) == 3;
        board.connect(FOOD, PLAYER_FIRST);
        assert !board.separate(FOOD) && board.ticks(FOOD) == 8;
        assert board.ticks(firework) == 8 && hotbar.ticks(firework) == 10;
        assert hotbar.mode(firework).returnTicks(hotbar.ticks(firework)) == 10;
        hotbar.connect(firework, HotbarSwitchSettings.Mode.TRANSACTION);
        hotbar = new HotbarSwitchSettings(hotbar).board();
        assert hotbar.mode(firework).returnTicks(hotbar.ticks(firework)) == 3;
        assert hotbar.mode(SwitchSource.ELYTRA_CONTROL) == HotbarSwitchSettings.Mode.DELAYED;
        assert hotbar.ticks(SwitchSource.ELYTRA_CONTROL) == 4;
        hotbar.connect(SwitchSource.ELYTRA_CONTROL, HotbarSwitchSettings.Mode.TRANSACTION);
        assert !hotbar.separate(firework) && new HotbarSwitchSettings(hotbar).returnTicks() == 3;
        board.toggle();
        assert !new ItemSwitchSettings(board).enabled() && hotbar.enabled();
        board.reset();
        assert new ItemSwitchSettings(board).equals(ItemSwitchSettings.DEFAULT);
        assert hotbar.mode(firework) == HotbarSwitchSettings.Mode.TRANSACTION;
        var stale = gson.fromJson("""
                {"links":{"modules":{"auto_eat":{"mode":"UNKNOWN","ticks":8},
                   "schematic_printer":{"mode":"LEGACY"},"aura":null},"shared":{"PLAYER_FIRST":70}}}
                """, ItemSwitchSettings.class).board();
        assert !stale.separate(FOOD) && stale.mode(FOOD) == ITEM_FIRST && stale.ticks(PLAYER_FIRST) == 10;
        assert new ItemSwitchSettings(stale).links().modules().isEmpty();
    }

    private static void mixedModes() {
        var board = ItemSwitchSettings.DEFAULT.board();
        board.connect(FOOD, PLAYER_FIRST);
        board.setTicks(PLAYER_FIRST, 2);
        board.split(GEAR);
        board.setTicks(GEAR, 3);
        board.connect(SwitchSource.FILL, LEGACY);
        var gate = new SwitchGate(new ItemSwitchSettings(board));
        for (int i = 1; i <= 3; i++) {
            gate.beginTick();
            assert !gate.acquire(FOOD, true);
            assert !gate.acquire(GEAR, true);
            assert gate.sample(true) && gate.pauseMode() == ITEM_FIRST;
            assert !gate.acquire(FOOD, false) : "forced pause counted as natural idle";
            assert gate.acquire(GEAR, false) == (i == 3) : "private pause delay";
        }
        gate.beginTick();
        assert !gate.sample(false) && !gate.acquire(FOOD, false);
        gate.beginTick();
        assert !gate.sample(false) && gate.acquire(FOOD, false);
        assert !gate.acquire(SwitchSource.FILL, true);
        gate.beginTick();
        assert !gate.acquire(SwitchSource.FILL, true, true);
        assert !gate.needsIdleInput() && gate.sample(true) && gate.pauseMode() == LEGACY;
        assert gate.acquire(SwitchSource.FILL, true, false);
        assert !gate.acquire(GEAR, false);

        // Two player-first clients can use different lengths of the same natural idle window.
        board.connect(GEAR, PLAYER_FIRST);
        board.split(GEAR);
        board.setTicks(GEAR, 1);
        gate = new SwitchGate(new ItemSwitchSettings(board));
        gate.beginTick();
        assert !gate.acquire(FOOD, true);
        assert !gate.acquire(GEAR, true);
        assert !gate.sample(false);
        assert gate.acquire(GEAR, false);
        assert !gate.acquire(FOOD, false);
        gate.beginTick();
        assert !gate.sample(false);
        assert !gate.acquire(GEAR, false) : "earlier eligible caller lost its place";
        assert gate.acquire(FOOD, false);
    }
}
