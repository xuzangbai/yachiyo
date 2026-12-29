package dev.yachiyoc.render;

import dev.yachiyoc.render.balloon.BalloonPhysics;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/**
 * 世界（3D）渲染接口，**业务代码只认这一层**。
 *
 * <p>存在的唯一目的：把「会随版本变的东西」全部关在 {@code render.v1_21_11} 里。
 * 这个接口的参数只用 {@link Box} / {@link Vec3d} / {@link Text} / int / float 这类跨版本稳定的类型，
 * 绝不出现 {@code RenderLayer}、{@code RenderPipelines}、{@code VertexConsumer}、{@code MatrixStack}。
 *
 * <p>升级 MC 时要做的事：新建 {@code render.v1_22_x.RenderApiImpl} 照检查单调通，业务侧零改动。
 */
public interface RenderApi {
    /** 一帧开始：由世界渲染钩子调用，把当前帧的相机与缓冲交给实现。 */
    void beginWorld(MatrixStack matrices, VertexConsumerProvider consumers, Matrix4f projection,
                    Matrix4f positionMatrix, float tickDelta);

    /** 一帧结束：把攒下来的顶点提交掉。 */
    void endWorld();

    /**
     * 打开后，之后画的四边形（{@link #quad} / {@link #ribbon} / {@link #ribbonOnPlane} /
     * {@link #box} 的面 / {@link #billboardRect}）一律关掉深度测试，也就是<b>穿墙可见</b>。
     *
     * <p>默认关。用完记得关回去——它是这一帧的全局状态，留着会把别的模块也一起变成穿墙。
     * 线条也遵循此开关。文字使用各自的 {@code throughWalls} 参数。
     */
    void throughWalls(boolean enabled);

    /** 当前是否处于穿墙模式（只读，给实现层自己判断用）。 */
    boolean throughWalls();

    /** 画一个方框。 */
    void box(Box box, int sideColor, int lineColor, ShapeMode mode);

    /** 画一条线。 */
    void line(Vec3d from, Vec3d to, int color, float width);

    /**
     * 画一条<b>有宽度</b>的线（面向相机的四边形带子）。
     *
     * <p>{@link #line} 走 {@code RenderLayers.LINES}，{@code lineWidth} 在核心 profile 上基本被显卡
     * 忽略（只保证 1px）；要画 2px 以上、或者要 ESP 那种发光边框，都用这个。
     *
     * @param width 世界坐标下的宽度（单位是格）；想按"屏幕像素"稳粗细，调用方自己按距离换算
     */
    void ribbon(Vec3d from, Vec3d to, float width, int color);

    /**
     * 画一条<b>两端宽度不同</b>的面向相机线带。
     *
     * <p>屏幕像素宽度模式专用：两端分别按 {@link #billboardPixelSize(Vec3d)} 换算成世界宽度，
     * 靠近镜头的一端自然收窄，不会像等宽线带那样在镜头附近被透视拉成一个巨大的楔形。
     */
    void ribbon(Vec3d from, Vec3d to, float fromWidth, float toWidth, int color);

    /** Depth-tested laser with an animated core and optional surface impact. */
    void laser(Vec3d start, Vec3d end, float nearWidth, float farWidth, int color,
               LaserPreset.Frame frame, int seed, boolean firstPerson, boolean impact);

    /**
     * 画一条<b>躺在指定平面内</b>的有宽度线段（贴面扫描线、方块面上的波带）。
     *
     * <p>和 {@link #ribbon} 的区别只在"宽度往哪个方向铺"：这个用的是 {@code 段方向 × 平面法线}，
     * 所以带子始终贴在面上，不会从地板里立起来一堵墙。贴面绘制记得自己沿着法线偏移一点点
     * （调用方负责，通常 0.004 格就够），否则会和方块本体打架。
     *
     * @param normal 平面法线（要求单位向量、轴对齐）
     */
    void ribbonOnPlane(Vec3d from, Vec3d to, float width, Vec3d normal, int color);

    /** 画一个四边形（四个角按顺序给）。 */
    void quad(Vec3d a, Vec3d b, Vec3d c, Vec3d d, int color);

    /** A surface shaded by a spherical sonar pulse; positions stay in world coordinates. */
    void sonarQuad(Vec3d a, Vec3d b, Vec3d c, Vec3d d, Vec3d origin,
                   float radius, float bandWidth, float gridSpacing, int detail, int color);

    void balloon(BalloonPhysics.Frame frame, Vec3d wrist, float light);

    void balloonBurst(Vec3d center, double radius, float age, float light);

    /**
     * 在世界上贴一段正对镜头的文字。
     *
     * @param pos        文字中心的世界坐标
     * @param scale      缩放（1.0 ≈ 原版名牌大小）
     * @param color      ARGB
     * @param shadow     要不要阴影
     * @param throughWalls 关掉深度测试（穿墙可见）
     */
    void text(Text text, Vec3d pos, float scale, int color, boolean shadow, boolean throughWalls);

    /** 文字在世界里的宽度（已按 scale 换算，单位是方块）。 */
    float textWidth(Text text, float scale);

    /** 在世界上贴一块正对镜头的小方片（血条、底板都用它）。 */
    void billboardRect(Vec3d center, float width, float height, int color);

    /** World units corresponding to one GUI pixel at the anchor's view depth. */
    float billboardPixelSize(Vec3d anchor);

    /** Rounded, antialiased label surface using the current depth mode. */
    void billboardPanel(Vec3d center, float width, float height, int color);

    /** 在世界上画一个物品（3D 模型，和物品栏里一样）。{@code scale} 单位是方块。 */
    void item(net.minecraft.item.ItemStack stack, Vec3d pos, float scale);

    /** 把"相机右/上方向"的偏移换算成世界坐标，用来把多个 billboard 排成一行。 */
    Vec3d billboardOffset(Vec3d origin, float right, float up);

    /** 同上，额外带一个朝向相机的前向偏移：给叠在一起的 billboard 分层，避免深度打架。 */
    Vec3d billboardOffset(Vec3d origin, float right, float up, float forward);
    /** 在世界上贴一张正对镜头的贴图（药水图标之类）。 */
    void billboardImage(net.minecraft.util.Identifier texture, Vec3d center, float width, float height);

    /** 世界坐标 → 屏幕坐标（GUI 坐标）。点在相机背后时返回 {@code null}。 */
    Vec3d project(Vec3d world);

    /** 本帧的相机位置。 */
    Vec3d cameraPos();

    /** 本帧的部分 tick（插值用）。 */
    float tickDelta();

    /** 本帧是否处在世界渲染阶段。 */
    boolean inWorld();
}
