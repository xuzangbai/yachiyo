package dev.yachiyoc.rotation;

import com.google.gson.Gson;
import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.mixin.InputAccessor;
import net.minecraft.client.input.Input;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import static dev.yachiyoc.rotation.RotationSource.*;

/** Check all eight keyboard directions, including yaw wrap and simultaneous modifiers. */
public final class ClientSilentRotationTest {
    private static final String[] DIRECTIONS = {"W", "WA", "A", "SA", "S", "SD", "D", "WD"};

    public static void main(String[] args) {
        if (!ClientSilentRotationTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        checkDefaultMode();
        checkLegacySilentSync();
        checkPriority();
        checkRetargeting();
        checkPathInput();
        assert RotationManager.yawNear(179, -179) == 181;
        assert RotationManager.yawNear(-179, 179) == -181;
        float previousYaw = 720;
        for (float desired : new float[] {-170, 164, -179, 179, 360, -358, 88, 361, -950, 1440}) {
            float next = RotationManager.yawNear(previousYaw, desired);
            assert Math.abs(next - previousYaw) <= 180;
            assert (next - desired) % 360 == 0;
            previousYaw = next;
        }
        checkEditor();
        for (int i = 0; i < DIRECTIONS.length; i++) {
            PlayerInput keys = keys(DIRECTIONS[i]);
            for (int steps = -16; steps <= 16; steps++) {
                PlayerInput expected = keys(DIRECTIONS[Math.floorMod(i + steps, 8)]);
                for (float error : new float[] {-22.49F, 0, 22.49F}) {
                    float yaw = steps * 45 + error;
                    assert ClientSilentRotation.compensate(keys, yaw).equals(expected) : DIRECTIONS[i] + " at " + yaw;
                }
            }
        }
        assert ClientSilentRotation.compensate(keys("W"), 179 - (-179)).equals(keys("W"));
        assert ClientSilentRotation.compensate(keys("W"), -90).equals(keys("D"));
        assert ClientSilentRotation.alignYaw(0, 93, 4) == 90;
        assert ClientSilentRotation.alignYaw(0, 105, 4) == 101;
        assert ClientSilentRotation.alignYaw(179, -179, 4) == -181;
        assert ClientSilentRotation.alignYaw(-90, 179, 2) == 180;
        for (String idle : new String[]{"", "AD", "WS", "WASD"}) {
            PlayerInput input = keys(idle);
            assert ClientSilentRotation.compensate(input, 135) == input;
        }
        PlayerInput forward = new PlayerInput(true, false, false, false, false, false, false);
        assert ClientSilentRotation.compensate(forward, 90)
                .equals(new PlayerInput(false, false, true, false, false, false, false));
    }

    private static void checkRetargeting() {
        PlayerInput raw = keys("W");
        float viewYaw = 179;
        Vec3d intended = Vec3d.fromPolar(0, viewYaw);
        for (int delta : new int[]{0, 180, 90, -135, 45, -90, 180, 0}) {
            float aimYaw = MathHelper.wrapDegrees(viewYaw + delta);
            var input = ClientSilentRotation.movementInput(raw, viewYaw, aimYaw);
            var world = new Vec3d(input.x, 0, input.y).rotateY(-aimYaw * MathHelper.RADIANS_PER_DEGREE);
            assert world.squaredDistanceTo(intended) < 1.0e-6 : "Held W drifted after retargeting by " + delta;
            if (delta == 180) assert input.x == 0 && input.y == -1 : "W must become S when facing back";
        }
        assert ClientSilentRotation.movementInput(keys("AD"), viewYaw, 45).lengthSquared() == 0;
    }

    private static final class PathInput extends Input implements InputAccessor {
        @Override public void yachiyoc$setMovementVector(Vec2f value) { movementVector = value; }
    }

    private static void checkPathInput() {
        var input = new PathInput();
        for (int i = 0; i < DIRECTIONS.length; i++) {
            for (int step = -8; step <= 8; step++) {
                // The pathfinder re-samples its own keys each tick, regardless of the previous turn.
                var raw = keys(DIRECTIONS[i]);
                input.playerInput = raw;
                float course = 179, aim = MathHelper.wrapDegrees(course + step * 45);
                ClientSilentRotation.applyPathInput(input, raw, course, aim);
                var expected = keys(DIRECTIONS[Math.floorMod(i + step, 8)]);
                assert input.playerInput.equals(expected) : "Wrong path input at " + step;
                Vec2f actual = input.getMovementInput();
                assert Math.abs(actual.lengthSquared() - 1) < 1.0E-5;
                Vec3d travel = new Vec3d(actual.x, 0, actual.y).rotateY(-aim * MathHelper.RADIANS_PER_DEGREE);
                assert travel.squaredDistanceTo(Vec3d.fromPolar(0, course - i * 45)) < 1.0E-6;
            }
        }
        // Baritone 1.21.11 has already scaled a sneaking direction before vanilla applies slow-down.
        var sneak = new PlayerInput(true, false, false, false, false, true, false);
        input.yachiyoc$setMovementVector(new Vec2f(0, .3F));
        ClientSilentRotation.setPathKeys(input, sneak);
        assert input.playerInput == sneak && input.getMovementInput().y == 1;
        ClientSilentRotation.applyPathInput(input, PlayerInput.DEFAULT, 0, 90);
        assert input.playerInput.equals(PlayerInput.DEFAULT) && input.getMovementInput().lengthSquared() == 0;
    }

    private static void checkPriority() {
        var p = new RotationPriority();
        assert p.order().subList(0, 4).equals(List.of(ELYTRA_TAKEOFF, ELYTRA_AVOIDANCE, AURA, AUTO_ELYTRA));
        // Every pair is resolved by rank, including a request arriving at the movement hook.
        for (var winner : DEFAULTS) for (var loser : DEFAULTS) {
            if (winner == loser) continue;
            p.configure(List.of(winner.id, loser.id));
            p.beginTick();
            assert p.claim(loser) && p.claim(winner) && p.owns(winner);
            if (!winner.belongsTo(loser)) p.release(loser);
            assert p.owns(winner) && !p.claim(loser);
            p.beginTick();
            assert p.claim(winner) && !p.claim(loser);
            p.release(winner);
            assert p.claim(loser);
            p.commit();
            assert !p.conflicts(loser) && !p.claim(loser) : "own action remains valid, duplicate request is rejected";
            assert p.conflicts(winner);
            assert !p.claim(winner) : "cannot undo an already sent interaction";
        }
        p.configure(null);
        p.beginTick();
        assert p.claim(AURA);
        p.steer(AUTO_ELYTRA);
        assert p.steering() && p.owns(AURA) : "reserve the course for the next turn without overriding the attack";
        p.release(AURA);
        assert p.owns(AUTO_ELYTRA) && p.conflicts(AUTO_FILL) : "cancelled attacks return control to flight";
        p.beginTick();
        assert !p.steering() && p.available(AUTO_FILL);
        p.steer(AUTO_ELYTRA);
        assert p.claim(AURA) && p.steering();
        p.configure(List.of(AUTO_ELYTRA.id, AURA.id));
        p.beginTick();
        p.steer(AUTO_ELYTRA);
        assert !p.claim(AURA) && p.owns(AUTO_ELYTRA);
        p.release(AUTO_ELYTRA);
        assert p.claim(AURA) && !p.steering();
        assert RotationSource.normalize(Arrays.asList(null, "old_module", AURA.id, AURA.id)).equals(DEFAULTS);
        assert RotationSource.normalize(List.of()).equals(DEFAULTS);
        var old = List.of(PRINTER, AUTO_FILL, AURA, AUTO_ELYTRA, PACKET_MINE, AUTO_FENCE_GATE);
        var migrated = RotationSource.normalize(RotationSource.ids(old));
        assert migrated.stream().filter(s -> !s.isAction()).toList().equals(old);
        assert migrated.subList(2, 5).equals(List.of(ELYTRA_TAKEOFF, ELYTRA_AVOIDANCE, AURA));
        p.configure(null);
        for (var source : List.of(ELYTRA_TAKEOFF, ELYTRA_AVOIDANCE)) {
            p.beginTick();
            p.steer(source);
            assert p.owns(source) && !p.claim(AURA);
            p.release(AUTO_ELYTRA);
            assert !p.steering() && p.claim(AURA);
        }
        p.configure(List.of(ELYTRA_AVOIDANCE.id, AURA.id, ELYTRA_TAKEOFF.id, AUTO_ELYTRA.id));
        p.beginTick();
        assert p.claim(AURA);
        p.steer(ELYTRA_TAKEOFF);
        assert p.owns(AURA);
        p.release(AURA);
        assert p.owns(ELYTRA_TAKEOFF);
        p.beginTick();
        p.steer(ELYTRA_AVOIDANCE);
        assert !p.claim(AURA);
        assert ManualBlockUse.due(1, false, 4);
        assert ManualBlockUse.due(0, true, 1);
        assert !ManualBlockUse.due(0, true, 2);
        assert !ManualBlockUse.due(0, false, 0);
    }

    private static void checkEditor() {
        var editor = new RotationEditor(DEFAULTS);
        editor.confirm(true);
        editor.move(0, 1);
        assert editor.at(0) == ELYTRA_TAKEOFF && editor.savedOrder().isEmpty();
        editor.requestEdit();
        editor.move(1, 0);
        assert editor.at(0) == ELYTRA_TAKEOFF && editor.savedOrder().isEmpty();
        editor.confirm(false);
        assert editor.state() == RotationEditor.State.VIEW;
        editor.requestEdit();
        editor.confirm(true);
        editor.move(0, -1);
        editor.move(0, DEFAULTS.size());
        assert editor.at(0) == ELYTRA_TAKEOFF;
        editor.move(DEFAULTS.indexOf(PRINTER), 0);
        assert editor.at(0) == PRINTER && editor.at(1) == ELYTRA_TAKEOFF;
        editor.move(editor.rankOf(ELYTRA_TAKEOFF), editor.rankOf(AURA));
        assert editor.byModule().subList(1, 4).equals(List.of(ELYTRA_AVOIDANCE, ELYTRA_TAKEOFF, AUTO_ELYTRA));
        assert editor.rankOf(AURA) == 2 && editor.rankOf(ELYTRA_TAKEOFF) == 3;
        assert RotationManager.order().equals(DEFAULTS) : "a draft cannot alter live priorities";
        var data = new ConfigData();
        data.rotationPriority = editor.savedOrder().orElseThrow();
        var gson = new Gson();
        var saved = gson.fromJson(gson.toJson(data), ConfigData.class);
        RotationManager.configure(saved.rotationPriority);
        assert RotationManager.ahead(PRINTER, AURA);
        assert RotationManager.ahead(ELYTRA_AVOIDANCE, AURA);
        assert RotationManager.ahead(AURA, ELYTRA_TAKEOFF);
        var reopened = new RotationEditor(RotationManager.order());
        reopened.defaults();
        assert reopened.at(0) == PRINTER && reopened.savedOrder().isEmpty();
        reopened.requestEdit();
        reopened.confirm(true);
        reopened.defaults();
        RotationManager.configure(reopened.savedOrder().orElseThrow());
        assert RotationManager.order().equals(DEFAULTS);
        System.out.println("Rotation arbitration, flight steering, confirmation and save/reload checks passed");
    }

    private static void checkDefaultMode() {
        assert RotationManager.defaultMode() == RotationMode.CLIENT_SILENT;
        assert RotationManager.resolve(RotationChoice.FOLLOW) == RotationMode.CLIENT_SILENT;
        assert RotationManager.resolve(RotationChoice.SILENT_MOVEMENT) == RotationMode.SILENT_MOVEMENT;
        RotationManager.setDefaultMode(RotationMode.LEGACY_SILENT);
        assert RotationManager.resolve(RotationChoice.FOLLOW) == RotationMode.LEGACY_SILENT;
        RotationManager.setDefaultMode(null);
        assert RotationManager.resolve(null) == RotationMode.CLIENT_SILENT;
    }

    private static void checkLegacySilentSync() {
        assert !RotationManager.usesAirborneSync(RotationMode.LEGACY_SILENT, true);
        try {
            RotationManager.setDefaultMode(RotationMode.LEGACY_SILENT);
            for (boolean sync : new boolean[]{false, true, false}) {
                RotationManager.setLegacySilentMovementSync(sync);
                var synced = EnumSet.of(RotationMode.CLIENT_SILENT, RotationMode.DELAY_MOVEMENT,
                        RotationMode.MOVEMENT_POST, RotationMode.SILENT_MOVEMENT);
                if (sync) synced.add(RotationMode.LEGACY_SILENT);
                for (RotationMode mode : RotationMode.values()) {
                    assert !RotationManager.usesAirborneSync(mode, false) : mode;
                    assert RotationManager.usesAirborneSync(mode, true) == synced.contains(mode) : mode;
                }
                assert RotationManager.usesAirborneSync(RotationManager.resolve(RotationChoice.FOLLOW), true) == sync;
                assert RotationManager.usesAirborneSync(RotationManager.resolve(RotationChoice.CLIENT_SILENT), true);
            }
        } finally {
            RotationManager.setDefaultMode(null);
            RotationManager.setLegacySilentMovementSync(false);
        }
    }

    private static PlayerInput keys(String keys) {
        return new PlayerInput(keys.contains("W"), keys.contains("S"), keys.contains("A"),
                keys.contains("D"), true, true, true);
    }
}
