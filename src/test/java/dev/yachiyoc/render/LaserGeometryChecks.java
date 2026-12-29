package dev.yachiyoc.render;

import dev.yachiyoc.render.LaserEyesRenderer.Pose;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** Exercises head-relative offsets, clipping and drawing without a client or world. */
public final class LaserGeometryChecks {
    private LaserGeometryChecks() { }

    public static void verify() {
        Vec3d eyes = new Vec3d(10, 70, -30);
        LaserBeam beam = new LaserBeam(.125, .1, .25, .05, 0x80FF1820);
        Pose level = Pose.at(eyes, 0, 0, 1);
        check(level.origin(beam).distanceTo(eyes.add(-.125, .1, .25)) < 1e-9, "Right, up, forward at yaw 0");
        Pose down = Pose.at(eyes, 90, 90, 1);
        check(down.origin(beam).distanceTo(eyes.add(-.1, -.25, -.125)) < 1e-9, "Camera stays at lens while pitching");
        var head = new Matrix4f().translation(0, 1.25F, .125F).scale(-2, 2, 2);
        Pose model = Pose.model(eyes, head);
        check(model.origin(beam).distanceTo(eyes.add(-.25, 1.45, .625)) < 1e-9, "Eye offsets follow head transform");
        check(model.forward().length() == 1, "Model scale must not change reach");
        for (int yaw = -360; yaw <= 360; yaw += 15) {
            for (int pitch = -90; pitch <= 90; pitch += 5) {
                Pose pose = Pose.at(eyes, yaw, pitch, 1);
                Vec3d offset = pose.origin(beam).subtract(pose.center());
                check(pose.forward().distanceTo(Vec3d.fromPolar(pitch, yaw)) < .00025, "Vanilla look direction");
                check(Math.abs(offset.dotProduct(pose.right()) - beam.x()) < 1e-9, "Eye spacing");
                check(Math.abs(offset.dotProduct(pose.up()) - beam.y()) < 1e-9, "Vertical offset");
                check(Math.abs(offset.dotProduct(pose.forward()) - beam.z()) < 1e-9, "Forward offset");
                Vec3d origin = pose.origin(beam);
                Vec3d end = origin.add(pose.forward().multiply(5));
                Vec3d clipped = pose.visibleStart(beam, origin, end, 1.5);
                check(clipped != null && clipped.distanceTo(origin.add(pose.forward().multiply(1.5 - beam.z()))) < 1e-9,
                        "Near clipping follows the view axis and preserves eye spacing");
            }
        }

        Vec3d start = level.origin(beam), end = start.add(0, 0, 5);
        Vec3d nearWall = start.add(0, 0, 1);
        check(level.visibleStart(beam, start, start.add(0, 0, -.1), 0) == null, "Wall before face");
        check(start.equals(level.visibleStart(beam, start, nearWall, 0)), "Third person starts at the face");
        check(level.visibleStart(beam, start, nearWall, 1.5) == null, "Near wall hides first-person beam");
        Vec3d clipped = level.visibleStart(beam, start, end, 1.5);
        check(eyes.add(-beam.x(), beam.y(), 1.5).equals(clipped), "First person starts 1.5 blocks from eyes");
        check(level.visibleStart(beam, start, clipped, 1.5) == null, "Wall at the clipping plane hides the beam");
        LaserBeam behind = new LaserBeam(.1, 0, -1, .05, beam.color());
        Vec3d back = level.origin(behind);
        check(back.equals(level.visibleStart(behind, back, end, 0)), "Third person preserves negative offsets");
        check(back.add(0, 0, 2.5).equals(level.visibleStart(behind, back, end, 1.5)),
                "An emitter behind the camera is clipped to the same plane");
        LaserBeam beyond = new LaserBeam(.1, 0, 2, .05, beam.color());
        Vec3d front = level.origin(beyond);
        check(front.equals(level.visibleStart(beyond, front, end, 1.5)), "Never pull a distant emitter closer");

        List<Object[]> draws = new ArrayList<>();
        RenderApi render = (RenderApi) Proxy.newProxyInstance(RenderApi.class.getClassLoader(),
                new Class<?>[]{RenderApi.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "cameraPos" -> eyes;
                    case "laser" -> { draws.add(args); yield null; }
                    default -> throw new AssertionError(method.getName());
                });
        for (LaserPreset preset : LaserPreset.values()) {
            var frame = new LaserPreset.Frame(preset, .75F, 1200);
            for (int flags = 0; flags < 4; flags++) {
                boolean firstPerson = (flags & 1) != 0, blocked = (flags & 2) != 0;
                Vec3d from = firstPerson ? clipped : start;
                int seed = 37 + flags;
                draws.clear();
                LaserEyesRenderer.drawBeam(render, beam, from, end, frame, seed, firstPerson, blocked);
                check(draws.size() == 1, "One shader submission per beam for " + preset);
                Object[] line = draws.getFirst();
                check(from.equals(line[0]) && end.equals(line[1]), "Shader receives clipped endpoints");
                float near = (float) line[2], far = (float) line[3];
                if (firstPerson) check(near > 0 && near <= far && far <= beam.width() + 1e-8, "First-person widths");
                else check(near == (float) beam.width() && near == far, "Configured uniform world width");
                check((int) line[4] == beam.color(), "Shader receives exact ARGB including opacity");
                check(frame.equals(line[5]) && (int) line[6] == seed, "Preset, glow, clock and seed");
                check((boolean) line[7] == firstPerson && (boolean) line[8] == blocked, "Camera and impact flags");
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
