package dev.yachiyoc.easteregg;

import dev.yachiyoc.YachiyoC;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.Camera;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Vector3f;

import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/** A client-only encounter. Deliberately has no module, keybind or GUI entry. */
public final class Him {
    private static final HimTiming TIMING = new HimTiming();
    private static final double LOOK_COS = Math.cos(Math.toRadians(5));
    private static final double SPAWN_COS = Math.cos(Math.toRadians(40));
    private static final double GOLDEN_ANGLE = Math.PI * (3 - Math.sqrt(5));
    private static final int[] HEIGHTS = {0, 1, -1, 2, -2, 3, -3, 4, -4, 5, -5};
    private static ClientPlayerEntity observer;
    private static ClientWorld world;
    private static HimPlayer actor;
    private static SoundInstance cue;

    private Him() { }

    public static void setEnabled(boolean enabled) {
        var config = YachiyoC.config();
        config.data().himEnabled = enabled;
        if (!enabled) clear(MinecraftClient.getInstance());
        config.save();
    }

    public static float worldFov(float fov) {
        return TIMING.focusing() ? TIMING.fov(fov, Util.getMeasuringTimeMs()) : fov;
    }

    public static Text status(MinecraftClient client) {
        var config = YachiyoC.config().data();
        long seconds = Math.ceilDiv(config.himNextAllowedAtMs - System.currentTimeMillis(), 1000L);
        boolean present = world == client.world && actor != null && !actor.isRemoved();
        if (seconds > 0) {
            var line = Text.translatable("command.yachiyoc.him.cooldown", seconds / 60, seconds % 60);
            if (!config.himEnabled) return Text.translatable("command.yachiyoc.him.off").append(" ").append(line);
            return present ? Text.translatable("command.yachiyoc.him.present").append(" ").append(line) : line;
        }
        if (!config.himEnabled) return Text.translatable("command.yachiyoc.him.off");
        if (present) return Text.translatable("command.yachiyoc.him.present");
        long remaining = TIMING.secondsUntilReady(Util.getMeasuringTimeMs());
        if (remaining < 0) return Text.translatable("command.yachiyoc.him.stand");
        if (remaining == 0) return Text.translatable("command.yachiyoc.him.ready");
        return Text.translatable("command.yachiyoc.him.wait", remaining);
    }

    /** 手动触发与自然触发共用实体和特效，不读写自然触发冷却。 */
    public static Text spawn(MinecraftClient client) {
        if (!YachiyoC.config().data().himEnabled) {
            return Text.translatable("command.yachiyoc.him.disabled", YachiyoC.prefix());
        }
        if (!canObserve(client) || !client.gameRenderer.getCamera().isReady()) {
            return Text.translatable("command.yachiyoc.him.world");
        }
        bindWorld(client);
        if (actor != null && !actor.isRemoved()) return Text.translatable("command.yachiyoc.him.present");
        return Text.translatable(appear(client, true) ? "command.yachiyoc.him.spawned" : "command.yachiyoc.him.no_spot");
    }

    private static boolean canObserve(MinecraftClient client) {
        var player = client.player;
        return player != null && client.world != null && player.isAlive() && !player.isSpectator() && !player.isSleeping();
    }

    private static void bindWorld(MinecraftClient client) {
        if (world != client.world || observer != client.player) {
            clear(client);
            observer = client.player;
            world = client.world;
        }
    }

    public static void tick(MinecraftClient client) {
        var config = YachiyoC.config().data();
        var player = client.player;
        if (!config.himEnabled || !canObserve(client)) {
            if (observer != null) clear(client);
            return;
        }
        bindWorld(client);
        long now = Util.getMeasuringTimeMs();
        if (TIMING.finished(now)) TIMING.reset();
        if (client.isPaused()) {
            if (actor == null) TIMING.reset();
            return;
        }

        Camera camera = client.gameRenderer.getCamera();
        boolean playing = client.currentScreen == null && client.getOverlay() == null && client.isWindowFocused()
                && camera.isReady() && camera.getFocusedEntity() == player;
        if (actor != null) {
            if (actor.isRemoved() || world.getEntityById(actor.getId()) != actor
                    || !world.getChunkManager().isChunkLoaded(actor.getBlockX() >> 4, actor.getBlockZ() >> 4)
                    || player.squaredDistanceTo(actor) > 36 * 36) {
                clear(client);
                return;
            }
            actor.watch(player);
            if (TIMING.shouldVanish(now)) {
                Vec3d feet = actor.getEntityPos();
                removeActor();
                TIMING.vanish(now);
                smoke(feet);
                play(client, "vanish", feet);
            } else if (playing && !TIMING.focusing() && spotted(camera)) {
                TIMING.notice(now);
            }
            return;
        }

        if (System.currentTimeMillis() < config.himNextAllowedAtMs || TIMING.focusing()) return;
        if (!player.isOnGround() || player.hasVehicle()) {
            TIMING.reset();
            return;
        }
        if (TIMING.ready(player.getEntityPos(), now, ThreadLocalRandom.current()) && playing) appear(client, false);
    }

    private static boolean appear(MinecraftClient client, boolean manual) {
        Vec3d feet = findSpot(client.gameRenderer.getCamera(), ThreadLocalRandom.current());
        if (feet == null) return false;
        var candidate = new HimPlayer(world, feet, observer);
        world.addEntity(candidate);
        if (world.getEntityById(candidate.getId()) != candidate) return false;
        actor = candidate;
        TIMING.reset();
        if (!manual) {
            YachiyoC.config().data().himNextAllowedAtMs = System.currentTimeMillis() + HimTiming.COOLDOWN_MS;
            YachiyoC.config().save();
        }
        play(client, "appear", feet);
        return true;
    }

    private static Vec3d forward(Camera camera) {
        return new Vec3d(camera.getRotation().transform(new Vector3f(0, 0, -1))).normalize();
    }

    private static Vec3d findSpot(Camera camera, RandomGenerator random) {
        Vec3d eye = camera.getCameraPos();
        Vec3d forward = forward(camera);
        double angle = random.nextDouble(Math.PI * 2);
        // Cover all directions, trying more distant ground first and small rooms last.
        for (int i = 0; i < 48; i++, angle += GOLDEN_ANGLE) {
            double radius = i < 32 ? random.nextDouble(10, 21) : random.nextDouble(4, 10);
            BlockPos center = BlockPos.ofFloored(observer.getX() + Math.cos(angle) * radius,
                    observer.getY(), observer.getZ() + Math.sin(angle) * radius);
            if (!world.getChunkManager().isChunkLoaded(center.getX() >> 4, center.getZ() >> 4)
                    || !world.getWorldBorder().contains(center)) continue;
            for (int dy : HEIGHTS) {
                BlockPos feet = center.up(dy);
                BlockPos floor = feet.down();
                if (world.isOutOfHeightLimit(floor) || world.isOutOfHeightLimit(feet.up())
                        || !world.getBlockState(floor).isSideSolidFullSquare(world, floor, Direction.UP)
                        || !world.getFluidState(feet).isEmpty() || !world.getFluidState(feet.up()).isEmpty()) continue;
                Vec3d pos = feet.toBottomCenterPos();
                Vec3d head = pos.add(0, 1.62, 0);
                if (head.subtract(eye).normalize().dotProduct(forward) > SPAWN_COS) continue;
                Box body = Box.of(pos.add(0, 0.9, 0), 0.6, 1.8, 0.6);
                if (world.isSpaceEmpty(body) && world.getOtherEntities(null, body).isEmpty()
                        && visible(eye, head)) return pos;
            }
        }
        return null;
    }

    private static boolean spotted(Camera camera) {
        Vec3d eye = camera.getCameraPos();
        Vec3d forward = forward(camera);
        return lookingAt(eye, forward, actor.getEyePos()) || lookingAt(eye, forward, actor.getBoundingBox().getCenter());
    }

    private static boolean lookingAt(Vec3d eye, Vec3d forward, Vec3d target) {
        return inView(eye, forward, target) && visible(eye, target);
    }

    static boolean inView(Vec3d eye, Vec3d forward, Vec3d target) {
        return target.subtract(eye).normalize().dotProduct(forward) >= LOOK_COS;
    }

    private static boolean visible(Vec3d eye, Vec3d target) {
        return world.raycast(new RaycastContext(eye, target, RaycastContext.ShapeType.VISUAL,
                RaycastContext.FluidHandling.NONE, observer)).getType() == HitResult.Type.MISS;
    }

    private static void smoke(Vec3d pos) {
        var random = ThreadLocalRandom.current();
        for (int i = 0; i < 32; i++) {
            world.addImportantParticleClient(i % 4 == 0 ? ParticleTypes.LARGE_SMOKE : ParticleTypes.SMOKE,
                    pos.x + random.nextGaussian() * 0.23, pos.y + random.nextDouble(0.1, 1.85),
                    pos.z + random.nextGaussian() * 0.23, random.nextGaussian() * 0.025,
                    random.nextDouble(0.015, 0.09), random.nextGaussian() * 0.025);
        }
    }

    private static void play(MinecraftClient client, String name, Vec3d pos) {
        var sounds = client.getSoundManager();
        if (cue != null) sounds.stop(cue);
        cue = new PositionedSoundInstance(SoundEvent.of(Identifier.of(YachiyoC.MOD_ID, "him." + name)),
                SoundCategory.AMBIENT, 0.85F, 1F, SoundInstance.createRandom(), pos.x, pos.y + 1.4, pos.z);
        sounds.play(cue);
    }

    private static void removeActor() {
        if (actor != null && world.getEntityById(actor.getId()) == actor) {
            world.removeEntity(actor.getId(), Entity.RemovalReason.DISCARDED);
        }
        actor = null;
    }

    private static void clear(MinecraftClient client) {
        removeActor();
        if (cue != null) client.getSoundManager().stop(cue);
        cue = null;
        observer = null;
        world = null;
        TIMING.reset();
    }
}
