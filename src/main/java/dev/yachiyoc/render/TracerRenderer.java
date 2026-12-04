package dev.yachiyoc.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/**
 * 可复用的 3D 连线渲染器。
 *
 * <p>把「从起点画一条可调宽度 / 颜色 / 渐变 / 虚线 / 发光的线到目标」从模块里抽出来：
 * 实体连线、箱子渲染，以及以后任何需要连线的模块都只持有一个 {@link Options}，
 * 每帧把设置同步进去再调用 {@link #draw}，不必各自重写 ribbon 循环。
 *
 * <p>穿墙由 {@link RenderApi#throughWalls(boolean)} 控制（和盒子 / 骨架保持一致）；
 * 这里只算几何，不碰 {@code RenderLayer}，保持 {@code render} 门面的分层约定。
 */
public final class TracerRenderer {
    public enum Origin { CAMERA, CROSSHAIR, EYE }
    public enum Anchor { TOP, MIDDLE, BOTTOM }
    public enum Style { SOLID, DASHED, FLOW }
    public enum WidthMode { SCREEN, WORLD }

    /**
     * 每个模块复用一个实例，每帧改字段；不要在世界渲染循环里 new。
     * 字段都是 public 的纯配置，渲染器只读不写。
     */
    public static final class Options {
        public Origin origin = Origin.CROSSHAIR;
        public Anchor anchor = Anchor.MIDDLE;
        public Style style = Style.SOLID;
        public WidthMode widthMode = WidthMode.SCREEN;
        /** widthMode = SCREEN 时的线宽，单位是 GUI 像素。 */
        public float pixelWidth = 0.5F;
        /** widthMode = WORLD 时的线宽，单位是方块。 */
        public float worldWidth = 0.02F;
        public int color = 0xFFFFFFFF;
        /** 渐变终点颜色；只有 gradient = true 时才参与。 */
        public int endColor = 0xFFFFFFFF;
        public boolean gradient;
        /** 在线条下面再铺一条更宽、更淡的底带。 */
        public boolean glow;
        /** 虚线段长和间隔，单位是方块。 */
        public float dashLength = 0.4F;
        public float gapLength = 0.25F;
        /** 流动虚线的速度，单位是方块/秒。 */
        public float flowSpeed = 1.5F;
        /** 0 = 不淡化；1 = 到 maxDistance 时完全透明。 */
        public float distanceFade;
        /** 距离淡化的参考距离，通常填模块的距离范围。 */
        public float maxDistance = 96.0F;
    }

    private static final double MIN_LENGTH = 1.0E-4D;
    private static final int MAX_GRADIENT_STEPS = 16;
    /** 单条线最多画多少段虚线，防止段长调到最小时一帧刷出几千个四边形。 */
    private static final double MAX_DASHES = 96.0D;

    private TracerRenderer() {
    }

    /** 起点：相机 / 准星前方 0.35 格 / 玩家眼睛。 */
    public static Vec3d origin(RenderApi render, MinecraftClient client, Origin mode) {
        if (render == null) {
            return Vec3d.ZERO;
        }
        Vec3d camera = render.cameraPos();
        if (mode == null || mode == Origin.CAMERA) {
            return camera;
        }
        if (mode == Origin.CROSSHAIR) {
            if (client == null || client.gameRenderer == null || client.gameRenderer.getCamera() == null) {
                return camera;
            }
            var view = client.gameRenderer.getCamera();
            return camera.add(Vec3d.fromPolar(view.getPitch(), view.getYaw()).multiply(0.35D));
        }
        if (client == null || client.player == null) {
            return camera;
        }
        var player = client.player;
        return player.getLerpedPos(render.tickDelta()).add(0.0D, player.getStandingEyeHeight(), 0.0D);
    }

    /** 实体目标点：按插值位置取上 / 中 / 下。 */
    public static Vec3d target(Entity entity, float tickDelta, Anchor anchor) {
        if (entity == null) {
            return Vec3d.ZERO;
        }
        Vec3d base = entity.getLerpedPos(tickDelta);
        double height = Math.max(0.0D, entity.getHeight());
        double y = switch (anchor == null ? Anchor.MIDDLE : anchor) {
            case TOP -> Math.max(0.0D, height - 0.1D);
            case MIDDLE -> height * 0.5D;
            case BOTTOM -> Math.min(0.05D, height * 0.5D);
        };
        return base.add(0.0D, y, 0.0D);
    }

    /** 方块 / 容器目标点：按碰撞箱取上 / 中 / 下，内缩避免正好落在面上。 */
    public static Vec3d target(Box box, Anchor anchor) {
        if (box == null) {
            return Vec3d.ZERO;
        }
        double height = Math.max(0.0D, box.maxY - box.minY);
        double inset = Math.min(0.08D, height * 0.5D);
        double y = switch (anchor == null ? Anchor.MIDDLE : anchor) {
            case TOP -> box.maxY - inset;
            case MIDDLE -> (box.minY + box.maxY) * 0.5D;
            case BOTTOM -> box.minY + inset;
        };
        return new Vec3d((box.minX + box.maxX) * 0.5D, y, (box.minZ + box.maxZ) * 0.5D);
    }

    /** 画一条线；from / to 是世界坐标。 */
    public static void draw(RenderApi render, Vec3d from, Vec3d to, Options options) {
        if (render == null || options == null || from == null || to == null || !render.inWorld()) {
            return;
        }
        Vec3d delta = to.subtract(from);
        double length = delta.length();
        if (length < MIN_LENGTH) {
            return;
        }
        float fade = alphaScale(options, length);
        int startColor = fadeAlpha(options.color, fade);
        if ((startColor >>> 24) == 0) {
            return;
        }
        int endColor = fadeAlpha(options.endColor, fade);
        if (options.widthMode == WidthMode.WORLD && options.worldWidth <= 0.0F) {
            return;
        }
        if (options.widthMode == WidthMode.SCREEN && options.pixelWidth <= 0.0F) {
            return;
        }
        float fromWidth = widthAt(render, from, options);
        float toWidth = widthAt(render, to, options);
        if (options.widthMode == WidthMode.SCREEN && fromWidth <= 0.0F && toWidth <= 0.0F) {
            fromWidth = toWidth = Math.max(0.0F, options.worldWidth);
        }
        if (fromWidth <= 0.0F && toWidth <= 0.0F) {
            return;
        }
        if (options.style == Style.DASHED || options.style == Style.FLOW) {
            drawDashed(render, from, delta, length, fromWidth, toWidth, startColor, endColor, options);
        } else {
            drawSolid(render, from, to, length, fromWidth, toWidth, startColor, endColor, options);
        }
    }

    private static void drawSolid(RenderApi render, Vec3d from, Vec3d to, double length,
                                  float fromWidth, float toWidth, int startColor, int endColor, Options options) {
        int steps = options.gradient
                ? Math.max(1, Math.min(MAX_GRADIENT_STEPS, (int) Math.ceil(length / 0.75D)))
                : 1;
        for (int i = 0; i < steps; i++) {
            double t0 = (double) i / steps;
            double t1 = (double) (i + 1) / steps;
            float mid = (float) ((t0 + t1) * 0.5D);
            piece(render, from.lerp(to, t0), from.lerp(to, t1),
                    lerpWidth(fromWidth, toWidth, t0), lerpWidth(fromWidth, toWidth, t1),
                    colorAt(startColor, endColor, options.gradient, mid), options.glow);
        }
    }

    private static void drawDashed(RenderApi render, Vec3d from, Vec3d delta, double length,
                                   float fromWidth, float toWidth, int startColor, int endColor, Options options) {
        double requestedDash = Math.max(0.02D, options.dashLength);
        double requestedGap = Math.max(0.01D, options.gapLength);
        double period = requestedDash + requestedGap;
        double dash = requestedDash;
        if (length / period > MAX_DASHES) {
            period = length / MAX_DASHES;
            dash = period * (requestedDash / (requestedDash + requestedGap));
        }
        double phase = 0.0D;
        if (options.style == Style.FLOW) {
            double seconds = (System.currentTimeMillis() % 3_600_000L) / 1000.0D;
            phase = (seconds * options.flowSpeed) % period;
        }
        // 从 phase - period 开始，首段可能是从镜头外接进来的半截虚线，流动时才不会在起点突然长出来。
        for (double start = phase - period; start < length; start += period) {
            double a = Math.max(0.0D, start);
            double b = Math.min(length, start + dash);
            if (b - a < 0.01D) {
                continue;
            }
            double t0 = a / length;
            double t1 = b / length;
            float mid = (float) ((t0 + t1) * 0.5D);
            piece(render, from.add(delta.multiply(t0)), from.add(delta.multiply(t1)),
                    lerpWidth(fromWidth, toWidth, t0), lerpWidth(fromWidth, toWidth, t1),
                    colorAt(startColor, endColor, options.gradient, mid), options.glow);
        }
    }

    private static void piece(RenderApi render, Vec3d from, Vec3d to,
                              float fromWidth, float toWidth, int color, boolean glow) {
        if (glow) {
            render.ribbon(from, to, fromWidth * 2.6F, toWidth * 2.6F, scaleAlpha(color, 0.28F));
        }
        render.ribbon(from, to, fromWidth, toWidth, color);
    }

    private static float widthAt(RenderApi render, Vec3d point, Options options) {
        if (options.widthMode == WidthMode.WORLD) {
            return Math.max(0.0F, options.worldWidth);
        }
        float unitsPerPixel = render.billboardPixelSize(point);
        return unitsPerPixel > 0.0F ? unitsPerPixel * options.pixelWidth : 0.0F;
    }

    private static float lerpWidth(float from, float to, double t) {
        return (float) (from + (to - from) * t);
    }

    private static float alphaScale(Options options, double distance) {
        if (options.distanceFade <= 0.0F || options.maxDistance <= 0.0F) {
            return 1.0F;
        }
        double ratio = Math.clamp(distance / options.maxDistance, 0.0D, 1.0D);
        return (float) Math.max(0.0D, 1.0D - options.distanceFade * ratio * ratio);
    }

    private static int colorAt(int start, int end, boolean gradient, float t) {
        return gradient ? lerpColor(start, end, t) : start;
    }

    private static int lerpColor(int from, int to, float t) {
        float f = Math.max(0.0F, Math.min(1.0F, t));
        int a = lerpChannel((from >>> 24) & 0xFF, (to >>> 24) & 0xFF, f);
        int r = lerpChannel((from >>> 16) & 0xFF, (to >>> 16) & 0xFF, f);
        int g = lerpChannel((from >>> 8) & 0xFF, (to >>> 8) & 0xFF, f);
        int b = lerpChannel(from & 0xFF, to & 0xFF, f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int lerpChannel(int from, int to, float t) {
        return Math.round(from + (to - from) * t);
    }

    private static int fadeAlpha(int color, float factor) {
        if (factor >= 1.0F) {
            return color;
        }
        return scaleAlpha(color, factor);
    }

    private static int scaleAlpha(int color, float factor) {
        int alpha = Math.round(((color >>> 24) & 0xFF) * Math.max(0.0F, Math.min(1.0F, factor)));
        return (alpha << 24) | (color & 0xFFFFFF);
    }
}
