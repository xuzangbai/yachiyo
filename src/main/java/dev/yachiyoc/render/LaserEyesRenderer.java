package dev.yachiyoc.render;

import dev.yachiyoc.render.v1_21_11.DragonHeadPose;
import dev.yachiyoc.render.v1_21_11.PlayerHeadPose;
import net.minecraft.block.ShapeContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ExplosiveProjectileEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.projectile.ShulkerBulletEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix4fc;

import java.util.List;

/** Client-only eye beams. Offsets follow the head, independently of body yaw. */
public final class LaserEyesRenderer {
    private LaserEyesRenderer() { }

    public static void draw(MinecraftClient client, Entity entity, List<LaserBeam> beams, double length,
                            double nearDistance, LaserPreset.Frame frame) {
        RenderApi render = Render.api();
        if (!render.inWorld() || client.world == null || beams.isEmpty() || !(length > 0)) return;
        var camera = client.gameRenderer.getCamera();
        boolean firstPerson = camera.getFocusedEntity() == entity && !camera.isThirdPerson();
        Pose pose = firstPerson
                ? Pose.at(render.cameraPos(), camera.getYaw(), camera.getPitch(), 1)
                : entityPose(client, entity, render.tickDelta());
        if (pose == null) return;
        Vec3d view = firstPerson ? pose.forward() : Vec3d.fromPolar(camera.getPitch(), camera.getYaw());
        Vec3d span = pose.forward().multiply(length);
        double forwardReach = Math.max(0, span.dotProduct(view));
        int seed = entity == client.player ? 0 : entity.getId() * 17;
        for (LaserBeam beam : beams) {
            int beamSeed = seed++ & 32767;
            if ((beam.color() >>> 24) == 0) continue;
            Vec3d origin = pose.origin(beam);
            if (origin.subtract(render.cameraPos()).dotProduct(view) + forwardReach < -beam.width() * 6) continue;
            Vec3d end = origin.add(span);
            // Test from the eye plane BEFORE clipping the camera end. A nearby wall must hide the whole beam.
            Vec3d rayStart = beam.z() > 0 ? origin.subtract(pose.forward().multiply(beam.z() * pose.scale())) : origin;
            var hit = client.world.raycast(new RaycastContext(rayStart, end, RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE, ShapeContext.absent()));
            boolean blocked = hit.getType() == HitResult.Type.BLOCK;
            if (blocked) end = hit.getPos().subtract(pose.forward().multiply(.003));
            Vec3d start = pose.visibleStart(beam, origin, end, firstPerson ? nearDistance : 0);
            if (start != null) drawBeam(render, beam, start, end, frame, beamSeed, firstPerson, blocked);
        }
    }

    private static Pose entityPose(MinecraftClient client, Entity entity, float tick) {
        if (entity instanceof PlayerEntity player) {
            var head = PlayerHeadPose.world(client, player, tick);
            return head == null ? null : Pose.model(head.base(), head.transform());
        }
        if (entity instanceof EnderDragonEntity dragon) {
            var head = DragonHeadPose.world(client, dragon, tick);
            return head == null ? null : Pose.model(head.base(), head.transform());
        }
        float yaw = entity instanceof LivingEntity living
                ? MathHelper.lerpAngleDegrees(tick, living.lastHeadYaw, living.headYaw) : entity.getLerpedYaw(tick);
        float pitch = entity.getLerpedPitch(tick);
        if (entity instanceof ExplosiveProjectileEntity || entity instanceof ShulkerBulletEntity) {
            // ProjectileUtil.setRotationFromVelocity uses the opposite horizontal axis.
            yaw += 180;
        } else if (entity instanceof ProjectileEntity) {
            // Arrow and thrown-item rotations use atan2(vx, vz) and positive pitch up.
            yaw = -yaw;
            pitch = -pitch;
        }
        // Match the editor's neutral reference for entities without a head bone adapter.
        // Pose changes and debug hitboxes must never resize or translate a configured layout.
        double scale = entity instanceof LivingEntity living ? living.getScale() : 1;
        double eye = entity.getType().getDimensions().eyeHeight() * scale;
        return Pose.at(entity.getLerpedPos(tick).add(0, eye, 0), yaw, pitch, scale);
    }

    static void drawBeam(RenderApi render, LaserBeam beam, Vec3d start, Vec3d end,
                         LaserPreset.Frame frame, int seed, boolean firstPerson, boolean blocked) {
        float width = (float) beam.width();
        float near = firstPerson ? Math.min(width * .38F, (float) render.cameraPos().distanceTo(start) * .012F) : width;
        float far = firstPerson ? Math.min(width, (float) render.cameraPos().distanceTo(end) * .03F) : width;
        render.laser(start, end, near, far, beam.color(), frame, seed, firstPerson,
                blocked || firstPerson && beam.x() == 0 && beam.y() == 0);
    }

    record Pose(Vec3d center, Vec3d right, Vec3d up, Vec3d forward, double scale) {
        static Pose model(Vec3d base, Matrix4fc m) {
            // Scale the eye offsets with the model. Direction and ray length stay in world units.
            Vec3d z = new Vec3d(m.m20(), m.m21(), m.m22());
            return new Pose(base.add(m.m30(), m.m31(), m.m32()),
                    new Vec3d(m.m00(), m.m01(), m.m02()).normalize(),
                    new Vec3d(m.m10(), m.m11(), m.m12()).normalize(),
                    z.normalize(), z.length());
        }

        static Pose at(Vec3d eyes, float yaw, float pitch, double scale) {
            // Derive right directly from yaw so eye spacing survives looking straight up or down.
            double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
            Vec3d right = new Vec3d(-Math.cos(y), 0, -Math.sin(y));
            Vec3d forward = new Vec3d(right.z * Math.cos(p), -Math.sin(p), -right.x * Math.cos(p));
            Vec3d up = right.crossProduct(forward);
            return new Pose(eyes, right, up, forward, scale);
        }

        Vec3d origin(LaserBeam beam) {
            return center.add(right.multiply(beam.x() * scale)).add(up.multiply(beam.y() * scale))
                    .add(forward.multiply(beam.z() * scale));
        }

        Vec3d visibleStart(LaserBeam beam, Vec3d origin, Vec3d end, double nearDistance) {
            if (nearDistance > 0 && beam.z() * scale < nearDistance) {
                origin = origin.add(forward.multiply(nearDistance - beam.z() * scale));
            }
            return end.subtract(origin).dotProduct(forward) > .001 ? origin : null;
        }
    }
}
