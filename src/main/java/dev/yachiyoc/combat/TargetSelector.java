package dev.yachiyoc.combat;

import dev.yachiyoc.easteregg.HimPlayer;
import dev.yachiyoc.rotation.GlideMotion;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Target filtering/sorting independent of any module entrypoint.
 *
 * <p>距离一律按<b>碰撞箱</b>算：量到“箱子上离眼睛最近的一点”，不是量到箱子中心。
 * 实体大多是 0.6×1.8 这种长方体，拿中心点当标的会把贴脸的目标算得老远
 * （手动点得到、光环却判定“超出范围”），宽大的目标（船、劫掠兽、末影龙）偏差更大。
 *
 * <p><b>量距离时用多只候选眼高，任意一只够得着就算在范围内</b>（SLM 的
 * {@code TargetSelector#isWithinAttackRange} 就是 {@code anyMatch} 这个口径，
 * 配置项叫 {@code use-grim-expand-eye-height}）：
 * 我们自己的眼睛固定在“脚 + 1.62”，站在目标上方/下方时这段高度差会全算进距离里 ——
 * 头顶 4 格时眼到箱子 3.83 格、明明两个箱子挨着，光环却先把自己判出射程。
 * 换 1.27 / 0.4 这些更低的眼高再量一遍就能覆盖到，平行对拼的判定不变。
 *
 * <p>判定用的仍是服务端校验攻击距离的同一套算法（{@code Box#squaredMagnitude}），
 * 只是把“从哪只眼睛量”放宽了 —— 服务端自己也是从它的 {@code getEyePos()} 量。
 */
public final class TargetSelector {
    /** 站立 / 走路时的候选眼高（相对脚底）。 */
    private static final double[] STANDING_EYES = {1.62D, 1.27D, 0.4D};
    /** 滑翔 / 游泳 / 激流时真实眼高掉到 0.4，候选顺序跟着换。 */
    private static final double[] GLIDING_EYES = {0.4D, 1.62D, 1.27D};

    private TargetSelector() {
    }

    /**
     * @param grimEyeHeight 是否按 Grim 的三只候选眼高判定（关掉 = 只认真实眼高，和瞄准/出手门限保持一致）
     * @param priority      多目标时怎么排：纯距离 / 纯准心
     */
    public record Filter(double range, Set<String> entityIds, boolean throughWalls,
                         boolean grimEyeHeight, TargetPriority priority, Predicate<Entity> allowed) {
        public static Filter priority(double range, Set<String> ids, boolean grimEyeHeight) {
            return new Filter(range, ids, true, grimEyeHeight, TargetPriority.NEAREST, entity -> true);
        }
    }

    /** 两份名单共用一次空间查询，优先名单无目标才处理普通名单。 */
    public static List<Entity> nearby(LivingEntity player, double range) {
        return player.getEntityWorld().getEntitiesByClass(Entity.class, player.getBoundingBox().expand(range),
                entity -> entity != player && entity.isAlive());
    }

    public static Entity findBest(LivingEntity player, List<? extends Entity> candidates, Filter filter) {
        return findBest(player, candidates, filter, null);
    }

    /** Keep a just-attacked projectile eligible while its removal is still in transit. */
    public static Entity findBest(LivingEntity player, List<? extends Entity> candidates, Filter filter, Entity retry) {
        if (filter.entityIds().isEmpty()) return null;
        boolean crosshair = filter.priority() == TargetPriority.CROSSHAIR;
        Vec3d eye = crosshair ? player.getEyePos() : null;
        Vec3d look = crosshair ? player.getRotationVec(1.0F) : null;
        Entity best = null;
        Entity fallback = null;
        double bestAngle = Double.MAX_VALUE;
        double bestDistance = Double.MAX_VALUE;
        for (Entity entity : candidates) {
            if (entity == player || entity instanceof HimPlayer || !entity.isAlive()
                    || !filter.entityIds().contains(Registries.ENTITY_TYPE.getId(entity.getType()).toString())) {
                continue;
            }
            double distance = nearest(player, entity, filter.grimEyeHeight());
            if (distance > filter.range() || !filter.allowed().test(entity)
                    || (!filter.throughWalls() && !player.canSee(entity))) {
                continue;
            }
            if (entity == retry) {
                fallback = entity;
                continue;
            }
            // 最近优先时角度恒等，准心优先时保留原来的 0.5° 平局规则。
            double angle = crosshair ? crosshairAngle(eye, look, entity.getBoundingBox()) : 0.0D;
            boolean better = best == null || angle < bestAngle - 0.5D
                    || (angle <= bestAngle + 0.5D && distance < bestDistance);
            if (better) {
                best = entity;
                bestAngle = angle;
                bestDistance = distance;
            }
        }
        return best != null ? best : fallback;
    }

    /**
     * 准心到目标的"角度距离"（度）——目标身上离准心最近的那一点偏了多少度。
     *
     * <ol>
     *   <li>视线直接穿过碰撞箱 → <b>0°</b>（正中，快路径）；</li>
     *   <li>否则取碰撞箱的 <b>8 个角 + 中心 + 眼到箱最近点</b>共 10 个点，
     *       各自算"眼睛→该点"的方向与视线的夹角，取<b>最小</b>的那个。</li>
     * </ol>
     *
     * <p>只取"最近点"一个点是错的：准心没落在任何人身上时，那个点的方向经常歪在侧面，
     * 会挑中你觉得莫名其妙的目标。按整箱的 8 个角算，才是"哪个人离我的准心最近"。
     */
    public static double crosshairAngle(Vec3d eye, Vec3d look, Box box) {
        if (look == null || look.lengthSquared() < 1.0E-6D) {
            return 0.0D;
        }
        Vec3d dir = look.normalize();
        if (!Double.isNaN(GrimReach.entry(eye, dir, box, 8.0D))) {
            return 0.0D;
        }
        double best = Double.MAX_VALUE;
        for (int i = 0; i < 10; i++) {
            Vec3d point = switch (i) {
                case 8 -> box.getCenter();
                case 9 -> GrimReach.closestPoint(eye, box);
                default -> new Vec3d(
                        (i & 1) == 0 ? box.minX : box.maxX,
                        (i & 2) == 0 ? box.minY : box.maxY,
                        (i & 4) == 0 ? box.minZ : box.maxZ);
            };
            Vec3d to = point.subtract(eye);
            if (to.lengthSquared() < 1.0E-6D) {
                return 0.0D;
            }
            double cos = dir.dotProduct(to.normalize());
            double angle = Math.toDegrees(Math.acos(Math.max(-1.0D, Math.min(1.0D, cos))));
            if (angle < best) {
                best = angle;
            }
        }
        return best;
    }

    /**
     * 候选眼高里离实体碰撞箱最近的那个距离 —— 选目标 / 判定射程都用它。
     *
     * @see #eyeHeights(LivingEntity, boolean)
     */
    public static double nearest(LivingEntity player, Entity entity) {
        return nearest(player, entity, true);
    }

    public static double nearest(LivingEntity player, Entity entity, boolean expandEyes) {
        return nearest(player, entity.getBoundingBox(), expandEyes);
    }

    public static double nearest(LivingEntity player, Box box) {
        return nearest(player, box, true);
    }

    public static double nearest(LivingEntity player, Box box, boolean expandEyes) {
        Vec3d feet = player.getEntityPos();
        double best = Double.MAX_VALUE;
        for (double height : eyeHeights(player, expandEyes)) {
            double distance = Math.sqrt(box.squaredMagnitude(feet.add(0.0D, height, 0.0D)));
            if (distance < best) {
                best = distance;
            }
        }
        return best;
    }

    /**
     * 候选眼高。
     *
     * @param expand {@code true}：1.62 / 1.27 / 0.4（× 玩家 scale）+ 站立眼高 + 当前姿势眼高
     *               （潜行 1.27、游泳 0.4 …），和 Grim 的 {@code getPossibleEyeHeights()} 对齐；
     *               {@code false}：只有真实眼高，退回单眼口径
     */
    private static double[] eyeHeights(LivingEntity player, boolean expand) {
        if (!expand) {
            return new double[]{player.getEyeHeight(player.getPose())};
        }
        double[] base = player.isGliding() || player.isSwimming() || player.isUsingRiptide()
                ? GLIDING_EYES
                : STANDING_EYES;
        double scale = player.getScale();
        double[] heights = new double[base.length + 2];
        for (int i = 0; i < base.length; i++) {
            heights[i] = base[i] * scale;
        }
        heights[base.length] = player.getStandingEyeHeight();
        heights[base.length + 1] = player.getEyeHeight(player.getPose());
        return heights;
    }

    /**
     * 三个口径的距离，<b>只给调试日志用</b>（不改任何判定）：
     * <ul>
     *   <li>{@code eye} —— 真实眼睛（脚 + 1.62）到箱子最近点，原版判定用的就是这个</li>
     *   <li>{@code bestEye} —— 候选眼高里最近的那个（1.27 / 0.4 …）</li>
     *   <li>{@code boxes} —— 两个碰撞箱之间的距离（比眼距小一大截）</li>
     * </ul>
     */
    public static String describeDistances(LivingEntity player, Entity entity) {
        Box box = entity.getBoundingBox();
        return String.format("eye=%.2f bestEye=%.2f boxes=%.2f",
                reach(player.getEyePos(), entity),
                nearest(player, box),
                Math.sqrt(player.getBoundingBox().squaredMagnitude(box)));
    }

    /**
     * 眼睛到实体碰撞箱的最近距离（单眼版本，保留给“已知从哪只眼睛量”的调用方）。
     *
     * <p>用的是 {@code Box#squaredMagnitude(Vec3d)}，和服务端校验攻击距离
     * （{@code PlayerEntity#canInteractWithEntityIn}）完全同一套算法。
     */
    public static double reach(Vec3d eye, Entity entity) {
        return Math.sqrt(entity.getBoundingBox().squaredMagnitude(eye));
    }

    /** Turning changes the glide itself. Refine the expected eye position before vanilla moves. */
    public static Vec3d glidingDirection(Vec3d eye, Vec3d velocity, double gravity, Box target, double reach) {
        Vec3d nextEye = eye.add(velocity);
        for (int step = 0; step < 3; step++) {
            Vec3d look = GrimReach.directionFor(nextEye, target, reach);
            nextEye = eye.add(GlideMotion.step(velocity, look, gravity));
        }
        if (target.squaredMagnitude(nextEye) > reach * reach) return null;
        return GrimReach.directionFor(nextEye, target, reach);
    }
}
