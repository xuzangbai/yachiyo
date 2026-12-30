package dev.yachiyoc.module.impl.movement;

import dev.yachiyoc.rotation.GlideMotion;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.Vec3d;

import static dev.yachiyoc.module.impl.movement.ElytraCourse.Mode.CONTROL;
import static dev.yachiyoc.module.impl.movement.ElytraCourse.Mode.ROTATION;

public final class ElytraControlTest {
    public static void main(String[] args) {
        if (!ElytraControlTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        for (float yaw : new float[]{0, 90, 179, -179, 730}) {
            for (int bits = 0; bits < 64; bits++) {
                var input = new PlayerInput((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0,
                        (bits & 8) != 0, (bits & 16) != 0, (bits & 32) != 0, false);
                for (var mode : ElytraCourse.Mode.values()) {
                    for (float pitch : new float[]{-90, -36, 0, 68, 90}) {
                        Vec3d forward = Vec3d.fromPolar(mode == CONTROL ? 0 : pitch, yaw);
                        Vec3d left = Vec3d.fromPolar(0, yaw - 90);
                        Vec3d expected = forward.multiply(Boolean.compare(input.forward(), input.backward()))
                                .add(left.multiply(Boolean.compare(input.left(), input.right())))
                                .add(0, Boolean.compare(input.jump(), input.sneak()), 0);
                        var course = ElytraCourse.from(input, mode, yaw, pitch);
                        if (expected.length() < 1e-6) {
                            assert course == null : input;
                        } else {
                            assert course != null : input;
                            assert course.velocity(1.7).distanceTo(expected.normalize().multiply(1.7)) < 0.0005
                                    : mode + " " + input + " " + course;
                            if (expected.horizontalLength() < 1e-6) assert course.yaw() == yaw;
                        }
                    }
                }
            }
        }
        var level = new ElytraCourse(0, 0);
        for (Vec3d start : new Vec3d[]{Vec3d.ZERO, new Vec3d(1.4, -0.4, 0.6), new Vec3d(-1, 0.8, 0),
                new Vec3d(0, 1.59, 0), new Vec3d(0, -1.7, 0)}) {
            for (int count : new int[]{1, 2, 3}) {
                double y = 0;
                Vec3d v = start;
                for (int tick = 0; tick < 32; tick++) {
                    float pitch = level.levelPitch(v, 0.08, count, -y);
                    Vec3d look = Vec3d.fromPolar(pitch, 0);
                    v = GlideMotion.step(v, look, 0.08);
                    y += v.y;
                    for (int i = 0; i < count; i++) v = v.multiply(0.5).add(look.multiply(0.85));
                }
                assert Math.abs(y) < 0.002 : start + " " + count + " " + y;
            }
        }
        assert level.levelPitch(Vec3d.ZERO, 0.08, 0, 1) == 0;
        var climb = ElytraCourse.from(new PlayerInput(true, false, false, false, false, false, false),
                ROTATION, 0, -45);
        assert climb.levelPitch(Vec3d.ZERO, 0.08, 1, -1) == -45;
    }
}
