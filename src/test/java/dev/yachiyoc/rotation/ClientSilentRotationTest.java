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
        checkPreciseMovement();
        checkMeasuredOffset();
        checkReturnToCourse();
        checkLiftOff();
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

    private static void checkPreciseMovement() {
        var choice = new PreciseMovement.Sample(0, 0, .098, .1);
        for (String direction : DIRECTIONS) {
            PlayerInput raw = keys(direction);
            for (int i = -12; i <= 12; i++) {
                assert choice.choose(raw, i * 45).equals(ClientSilentRotation.compensate(raw, i * 45));
            }
            for (float yaw : new float[]{75, 80, 105, -75, 22.5F, -179, 359.5F, 0}) {
                walk(raw, yaw, 1, .546, .098, .1);
            }
        }
        for (String idle : new String[]{"", "AD", "WS", "WASD"}) {
            assert choice.choose(keys(idle), 75).equals(keys(idle));
        }
        walk(keys("W"), 75, 12, .546, .098, .1); // sparse turns between attacks
        walk(keys("W"), 75, 1, .546, .0294, .0294 * Math.sqrt(2)); // sneaking
        walk(keys("WD"), -70, 1, .91, .0196, .02); // falling

        var track = new PreciseMovement();
        var w = keys("W");
        assert track.sample(w, 0, Vec3d.ZERO, Vec3d.ZERO, .098, .1).choose(w, 75).equals(keys("A"));
        var next = track.sample(w, 0, new Vec3d(.025, 0, .095), new Vec3d(.014, 0, .052), .098, .1);
        assert Math.abs(next.offset() + .025) < 1e-8;
        assert Math.abs(next.sideways() + .014) < 1e-8;
        for (int i = 0; i < 4; i++) {
            next.choose(w, -135 + i * 40);
            assert next.choose(w, 75).equals(keys("WA")) : "Preview consumed the correction";
            assert next.choose(w, 90).equals(keys("A")) : "Exact alignment must stay exact";
        }
        var reverse = track.sample(keys("S"), 0, new Vec3d(.052, 0, 1.5), Vec3d.ZERO, .098, .1);
        assert reverse.choose(keys("S"), 105).equals(keys("WD")) : "Reversing must retain the line";
        assert reverse.choose(keys("S"), 90).equals(keys("D"));
        assert track.sample(keys("D"), 0, Vec3d.ZERO, Vec3d.ZERO, .098, .1).offset() == 0;
        assert track.sample(keys("D"), 90, new Vec3d(0, 0, .2), Vec3d.ZERO, .098, .1).offset() == 0;
        track.reset();
        assert track.sample(keys("D"), 90, new Vec3d(.2, 0, .2), Vec3d.ZERO, .098, .1).offset() == 0;
        System.out.println("Precise movement: eight directions, changing aim, sparse turns, sneak and fall passed");
    }

    private static void checkMeasuredOffset() {
        var track = new PreciseMovement();
        var raw = keys("W");
        Vec3d start = new Vec3d(800, 70, -400);
        track.sample(raw, 0, start, Vec3d.ZERO, .098, .1);
        var displaced = track.sample(raw, 360, start.add(.03, 8, 13), new Vec3d(.01, .1, .2), .0196, .02);
        assert Math.abs(displaced.offset() + .03) < 1e-9;
        assert Math.abs(displaced.sideways() + .01) < 1e-9;
        // Neither a change of target nor an earlier sideways velocity moves the origin.
        displaced.choose(raw, 75);
        displaced.choose(raw, -120);
        var actual = track.sample(raw, -360, start.add(-.02, 0, 14), Vec3d.ZERO, .098, .1);
        assert Math.abs(actual.offset() - .02) < 1e-9 && actual.adjust(raw).yaw() < 0;
        assert track.sample(raw, 10, start.add(-.02, 0, 15), Vec3d.ZERO, .098, .1).settled();
    }

    private static void checkReturnToCourse() {
        double drag = .546;
        for (int i = 0; i < DIRECTIONS.length; i++) {
            PlayerInput raw = keys(DIRECTIONS[i]);
            double yaw = Math.toRadians(179 - i * 45);
            Vec3d course = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
            Vec3d side = new Vec3d(course.z, 0, -course.x);
            for (double deviation : new double[]{-.025, .025}) {
                var track = new PreciseMovement();
                track.sample(raw, 179, Vec3d.ZERO, Vec3d.ZERO, .098, .1);
                Vec3d position = course.multiply(.095).add(side.multiply(deviation));
                Vec3d velocity = position.multiply(drag);
                for (int tick = 0; tick < 6; tick++) {
                    var sample = track.sample(raw, 179, position, velocity, .098, .1);
                    var adjustment = sample.adjust(raw);
                    assert Math.abs(adjustment.yaw()) < 22.5F;
                    var input = adjustment.keys();
                    int left = Boolean.compare(input.left(), input.right());
                    int forward = Boolean.compare(input.forward(), input.backward());
                    double speed = left * forward == 0 ? .098 : .1;
                    double aim = Math.toRadians(179 + adjustment.yaw()) - Math.atan2(left, forward);
                    velocity = velocity.add(new Vec3d(-Math.sin(aim), 0, Math.cos(aim)).multiply(speed));
                    position = position.add(velocity);
                    velocity = velocity.multiply(drag);
                    assert Math.abs(position.dotProduct(side)) < .002 : "Return missed the line " + DIRECTIONS[i];
                }
                assert Math.abs(position.dotProduct(side)) < .0003 && Math.abs(velocity.dotProduct(side)) < .0002;
            }
        }
        var w = keys("W");
        assert new PreciseMovement.Sample(.0001, 0, .098, .1).adjust(w).keys() == w;
        var bounded = new PreciseMovement.Sample(.1, 0, .098, .1).adjust(w);
        assert bounded.yaw() == 0 && bounded.keys().equals(keys("WA"));
        assert new PreciseMovement.Sample(-.1, 0, .098, .1).adjust(w).keys().equals(keys("WD"));
        // Same position, opposite motion. If we are already moving back too fast, brake.
        assert new PreciseMovement.Sample(.01, .02, .098, .1).adjust(w).yaw() < 0;
        assert new PreciseMovement.Sample(.01, -.02, .098, .1).adjust(w).yaw() > 0;
        assert new PreciseMovement.Sample(.35, -.05, .0196, .02).choose(w, 0).equals(keys("WD"));
        assert !new PreciseMovement.Sample(.01, -.01, .098, .1).settled();
        assert !new PreciseMovement.Sample(0, .01, .098, .1).settled();
    }

    private static void checkLiftOff() {
        var raw = new PlayerInput(true, false, false, false, false, false, false);
        for (int sign : new int[]{-1, 1}) {
            var track = new PreciseMovement();
            Vec3d position = Vec3d.ZERO, velocity = Vec3d.ZERO;
            track.sample(raw, 0, position, velocity, .098, .1);
            // A sideways hit arrives before the last grounded movement. Keep the same
            // line when the player lifts off and air control becomes much weaker.
            velocity = new Vec3d(sign * .2184, 0, 0);
            boolean returning = true;
            for (int tick = 0; tick < 80; tick++) {
                double drag = tick == 0 ? .546 : .91;
                double speed = tick == 0 ? .1 : .02;
                PlayerInput input = raw;
                float yaw = 0;
                if (tick < 10) {
                    input = track.sample(raw, 0, position, velocity, .98 * speed, speed).choose(raw, 0);
                    assert input.forward();
                    if (tick == 0) assert sign > 0 ? input.right() : input.left();
                } else if (returning) {
                    var sample = track.sample(raw, 0, position, velocity, .98 * speed, speed);
                    var adjustment = sample.adjust(raw);
                    yaw = adjustment.yaw();
                    input = adjustment.keys();
                    returning = !sample.settled();
                    assert Math.abs(yaw) < 22.5F;
                }
                int side = Boolean.compare(input.left(), input.right());
                var acceleration = new Vec3d(side, 0, 1).normalize().multiply(side == 0 ? .98 * speed : speed)
                        .rotateY(-yaw * MathHelper.RADIANS_PER_DEGREE);
                velocity = velocity.add(acceleration);
                position = position.add(velocity);
                velocity = velocity.multiply(drag);
                assert Math.abs(position.x) < .32 : "Lost the line at lift-off " + position;
            }
            assert !returning && Math.abs(position.x) < .01 : "Did not settle after lift-off " + position;
        }
    }

    // Reconstruct travel from the discrete output keys, independently of the steering calculation.
    private static void walk(PlayerInput raw, float delta, int interval, double drag, double straight, double diagonal) {
        var track = new PreciseMovement();
        Vec3d position = Vec3d.ZERO, velocity = Vec3d.ZERO;
        float view = 179;
        Vec3d course = new Vec3d(Boolean.compare(raw.left(), raw.right()), 0,
                Boolean.compare(raw.forward(), raw.backward())).normalize().rotateY(-view * MathHelper.RADIANS_PER_DEGREE);
        int supplements = 0;
        for (int tick = 0; tick < 240; tick++) {
            // Zero means the target changes every tick, including across the yaw wrap.
            float aim = MathHelper.wrapDegrees(view + (delta == 0 ? tick * 137.25F : delta));
            PlayerInput result = raw;
            if (tick % interval == 0) {
                var step = track.sample(raw, view, position, velocity, straight, diagonal);
                result = step.choose(raw, aim - view);
                if (!result.equals(ClientSilentRotation.compensate(raw, aim - view))) supplements++;
            } else aim = view;
            assert result.jump() && result.sneak() && result.sprint();
            int side = Boolean.compare(result.left(), result.right());
            int forward = Boolean.compare(result.forward(), result.backward());
            var acceleration = new Vec3d(side, 0, forward).normalize()
                    .multiply(side * forward == 0 ? straight : diagonal).rotateY(-aim * MathHelper.RADIANS_PER_DEGREE);
            assert acceleration.dotProduct(course) >= .7 * straight;
            velocity = velocity.add(acceleration);
            position = position.add(velocity);
            velocity = velocity.multiply(drag);
            double lateral = Math.abs(position.x * course.z - position.z * course.x);
            assert lateral < .1 : raw + " offset " + lateral + " at " + delta + " tick " + tick;
        }
        if (delta == 75 && interval == 1 && raw.equals(keys("W")) && straight == .098) {
            assert supplements >= 79 && supplements <= 82 : "Expected about one W every three ticks, got " + supplements;
        }
    }

    private static void checkRetargeting() {
        PlayerInput raw = keys("W");
        Input keyboard = new Input();
        float viewYaw = 179;
        Vec3d intended = Vec3d.fromPolar(0, viewYaw);
        for (int delta : new int[]{0, 180, 90, -135, 45, -90, 180, 0}) {
            float aimYaw = MathHelper.wrapDegrees(viewYaw + delta);
            var input = ClientSilentRotation.movementInput(keyboard, raw, viewYaw, aimYaw);
            var world = new Vec3d(input.x, 0, input.y).rotateY(-aimYaw * MathHelper.RADIANS_PER_DEGREE);
            assert world.squaredDistanceTo(intended) < 1.0e-6 : "Held W drifted after retargeting by " + delta;
            if (delta == 180) assert input.x == 0 && input.y == -1 : "W must become S when facing back";
        }
        assert ClientSilentRotation.movementInput(keyboard, keys("AD"), viewYaw, 45).lengthSquared() == 0;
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
        assert p.idle() && p.claim(AURA) && !p.idle();
        p.steer(AUTO_ELYTRA);
        assert p.steering() && p.owns(AURA) : "reserve the course for the next turn without overriding the attack";
        p.release(AURA);
        assert p.owns(AUTO_ELYTRA) && p.conflicts(AUTO_FILL) : "cancelled attacks return control to flight";
        p.beginTick();
        assert !p.steering() && p.available(AUTO_FILL) && p.idle();
        p.steer(AUTO_ELYTRA);
        assert !p.idle();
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
        assert migrated.stream().filter(s -> !s.isAction() && s != ELYTRA_CONTROL).toList().equals(old);
        assert migrated.subList(0, 3).equals(List.of(MAP_PRINT, MAP_PATH, PRINTER));
        assert migrated.subList(4, 7).equals(List.of(ELYTRA_TAKEOFF, ELYTRA_AVOIDANCE, AURA));
        var previous = DEFAULTS.stream().filter(s -> s != MAP_PRINT && s != MAP_PATH).toList();
        assert RotationSource.normalize(RotationSource.ids(previous)).equals(DEFAULTS);
        var legacy = new java.util.ArrayList<>(RotationSource.ids(previous));
        legacy.add("map_art");
        var upgraded = RotationSource.normalize(legacy);
        assert upgraded.subList(0, previous.size()).equals(previous);
        assert upgraded.subList(previous.size(), upgraded.size()).equals(List.of(MAP_PRINT, MAP_PATH));
        p.configure(null);
        p.beginTick();
        assert p.ahead(MAP_PRINT, MAP_PATH) && p.claim(MAP_PRINT) && !p.claim(MAP_PATH);
        p.configure(List.of(MAP_PATH.id, PRINTER.id, MAP_PRINT.id));
        p.beginTick();
        assert p.claim(MAP_PATH) && p.conflicts(MAP_PRINT) && !p.claim(MAP_PRINT);
        p.release(MAP_PATH);
        assert p.claim(MAP_PRINT) && p.claim(PRINTER);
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
        assert RotationManager.resolve(RotationChoice.PRECISE_CLIENT_SILENT) == RotationMode.PRECISE_CLIENT_SILENT;
        RotationManager.setDefaultMode(RotationMode.PRECISE_CLIENT_SILENT);
        assert RotationManager.resolve(RotationChoice.FOLLOW) == RotationMode.PRECISE_CLIENT_SILENT;
        assert RotationManager.resolve(RotationChoice.CLIENT_SILENT) == RotationMode.CLIENT_SILENT;
        RotationManager.setDefaultMode(null);
        assert RotationManager.resolve(null) == RotationMode.CLIENT_SILENT;
    }

    private static void checkLegacySilentSync() {
        assert !RotationManager.usesAirborneSync(RotationMode.LEGACY_SILENT, true);
        try {
            RotationManager.setDefaultMode(RotationMode.LEGACY_SILENT);
            for (boolean sync : new boolean[]{false, true, false}) {
                RotationManager.setLegacySilentMovementSync(sync);
                var synced = EnumSet.of(RotationMode.CLIENT_SILENT, RotationMode.PRECISE_CLIENT_SILENT, RotationMode.DELAY_MOVEMENT,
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
