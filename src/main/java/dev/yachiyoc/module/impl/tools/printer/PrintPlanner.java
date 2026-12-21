package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.item.AirPlacement;
import dev.yachiyoc.mixin.BlockItemAccessor;
import dev.yachiyoc.module.impl.tools.SchematicView;
import dev.yachiyoc.rotation.ClientSilentRotation;
import dev.yachiyoc.rotation.RotationManager;
import net.minecraft.block.*;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.BlockStateComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.state.property.Properties;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import net.minecraft.world.attribute.EnvironmentAttributes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/** A placement is usable only when the item predicts the requested state. */
final class PrintPlanner {
    enum AirMode { OFF, FALLBACK, FIRST }
    record Target(BlockPos pos, BlockState projected, PrintStep step, BlockState before, int slot, double distance) {
        boolean adjust() { return step.kind() == PrintStep.Kind.ADJUST; }
        boolean bucket() { return step.kind() == PrintStep.Kind.BUCKET; }
        boolean airCandidate() { return step.kind() == PrintStep.Kind.PLACE && before.isAir(); }
        BlockState wanted() { return step.wanted(); }
        Target inSlot(int destination) { return new Target(pos, projected, step, before, destination, distance); }
    }
    record Facing(float yaw, float pitch) {}
    record Plan(Target target, BlockPos support, Direction face, float yaw, float pitch, boolean sneak, Facing correction) {
        // Only an air placement clicks the empty cell itself instead of a neighboring face.
        boolean airPlacement() { return target.airCandidate() && target.pos.equals(support); }
    }

    private static final Direction[] FACES = { Direction.UP, Direction.NORTH, Direction.SOUTH,
            Direction.WEST, Direction.EAST, Direction.DOWN };
    private static final int MAX_RAYS_PER_SUPPORT = 32;
    private static final double EDGE = 1.0 / 64, FAR = 1 - EDGE;
    private static final double[][] SAMPLES = {
            { .5, .24 }, { .5, .76 }, { .24, .5 }, { .76, .5 },
            { EDGE, .5 }, { FAR, .5 }, { .5, EDGE }, { .5, FAR },
            { EDGE, EDGE }, { FAR, EDGE }, { EDGE, FAR }, { FAR, FAR },
            { .24, .24 }, { .76, .24 }, { .24, .76 }, { .76, .76 }
    };
    private final ClientPlayerEntity player;
    private final World world;
    private final Vec3d eye;
    private final double reach;
    private final boolean autoSneak;
    private final boolean noRotation;
    private final boolean correctFacing;
    private final AirMode airMode;
    private final boolean throughWalls;
    private final Predicate<BlockPos> awaitingConfirmation;

    PrintPlanner(ClientPlayerEntity player, double reach, boolean autoSneak, boolean noRotation, boolean correctFacing,
                 AirMode airMode, boolean throughWalls, Predicate<BlockPos> awaitingConfirmation) {
        this.player = player;
        this.world = player.getEntityWorld();
        this.eye = player.getEyePos();
        this.reach = reach;
        this.autoSneak = autoSneak;
        this.noRotation = noRotation;
        this.correctFacing = correctFacing && !noRotation;
        this.airMode = airMode;
        this.throughWalls = throughWalls;
        this.awaitingConfirmation = awaitingConfirmation;
    }

    // Check both halves before placing a multi-cell block or joining a double chest.
    static boolean complete(SchematicView view, World world, BlockPos pos, BlockState projected, BlockState wanted) {
        BlockPos other;
        BlockState partner;
        if (wanted.contains(Properties.BED_PART)) {
            if (wanted.get(Properties.BED_PART) != BedPart.FOOT) return false;
            other = pos.offset(wanted.get(Properties.HORIZONTAL_FACING));
            partner = wanted.with(Properties.BED_PART, BedPart.HEAD);
        } else if (wanted.contains(Properties.DOUBLE_BLOCK_HALF)) {
            if (wanted.get(Properties.DOUBLE_BLOCK_HALF) != DoubleBlockHalf.LOWER) return false;
            other = pos.up();
            partner = wanted.with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
        } else if (wanted.contains(Properties.CHEST_TYPE) && wanted.get(Properties.CHEST_TYPE) != ChestType.SINGLE) {
            other = pos.offset(ChestBlock.getFacing(wanted));
            partner = wanted.with(Properties.CHEST_TYPE, wanted.get(Properties.CHEST_TYPE).getOpposite());
        } else return true;
        if (!view.includes(other) || !world.isInBuildLimit(other) || !world.getWorldBorder().contains(other)
                || !world.getChunkManager().isChunkLoaded(other.getX() >> 4, other.getZ() >> 4)) return false;
        var second = view.world().getBlockState(other);
        if (!second.isOf(projected.getBlock())) return false;
        if (wanted.getBlock() != projected.getBlock())
            second = SimilarBlockUtils.copyProperties(second, wanted.getBlock());
        var actual = world.getBlockState(other);
        if (partner.contains(Properties.CHEST_TYPE)) {
            // Each half can have a different waterlogged state.
            partner = partner.with(Properties.WATERLOGGED, second.getOrEmpty(Properties.WATERLOGGED).orElse(false));
            if (!actual.isReplaceable() && !PrintStates.matches(partner.with(Properties.CHEST_TYPE, ChestType.SINGLE), actual))
                return false;
        } else if (!actual.isReplaceable()) return false;
        return PrintStates.matches(partner, second);
    }

    // Cheap scan filter. Non-air targets may be clickable themselves.
    boolean canProbe(Target t) {
        if (!t.before.isAir() || t.bucket() && noRotation || airMode != AirMode.OFF && t.airCandidate()) return true;
        var neighbor = new BlockPos.Mutable();
        for (Direction face : FACES)
            if (canSupport(neighbor.set(t.pos, face.getOpposite()))) return true;
        return false;
    }

    private boolean canSupport(BlockPos pos) {
        return !world.getBlockState(pos).isReplaceable() && !awaitingConfirmation.test(pos);
    }

    static int cost(Plan plan, boolean sneaking) {
        if (plan == null) return 4;
        return (plan.sneak && !sneaking ? 2 : 0) + (plan.correction != null ? 1 : 0);
    }

    Plan find(Target t, ItemStack stack) {
        if (t.bucket() && noRotation) {
            var hit = ray(t, t.pos, player.getYaw(), player.getPitch());
            return validHit(hit) ? test(t, stack, hit, player.getYaw(), player.getPitch()) : null;
        }
        if (airMode == AirMode.FIRST && t.airCandidate()) {
            var air = findAir(t, stack);
            if (air != null) return air;
        }
        boolean sneaking = player.isSneaking();
        // Adjustments require a direct click. For replacement or stacking, compare
        // direct and neighboring hits before asking the player to crouch.
        Plan best = t.before.isAir() ? null : probe(t, stack, t.pos, null);
        if (t.adjust() || cost(best, sneaking) == 0) return best;
        for (Direction face : FACES) {
            BlockPos support = t.pos.offset(face.getOpposite());
            if (!canSupport(support)) continue;
            Plan plan = probe(t, stack, support, face);
            if (cost(plan, sneaking) == 0) return plan;
            if (cost(plan, sneaking) < cost(best, sneaking)) best = plan;
        }
        if (best != null || airMode != AirMode.FALLBACK || !t.airCandidate()) return best;
        return findAir(t, stack);
    }

    private Plan findAir(Target t, ItemStack stack) {
        // Most blocks work on the center ray. Sample other faces and heights only if needed.
        var delta = t.pos.toCenterPos().subtract(eye);
        var angles = RotationManager.anglesTo(delta.x, delta.y, delta.z);
        var hit = airHit(t, angles[0], angles[1], null);
        if (hit != null) {
            var center = test(t, stack, hit, angles[0], angles[1]);
            if (center != null) return center;
        }
        return probe(t, stack, t.pos, null);
    }

    private BlockHitResult airHit(Target t, float yaw, float pitch, Direction face) {
        if (airMode == AirMode.OFF) return null;
        var end = eye.add(Vec3d.fromPolar(pitch, yaw).multiply(reach));
        var hit = AirPlacement.previewHit(player, t.pos, throughWalls, end, face);
        return hit != null && eye.squaredDistanceTo(hit.getPos()) <= reach * reach ? hit : null;
    }

    private Plan probe(Target t, ItemStack stack, BlockPos pos, Direction required) {
        if (!player.canInteractWithBlockAt(pos, 0) || !world.getWorldBorder().contains(pos)) return null;
        boolean air = t.airCandidate() && pos.equals(t.pos);
        var outline = air ? VoxelShapes.fullCube() : world.getBlockState(pos).getOutlineShape(world, pos, ShapeContext.of(player));
        if (outline.isEmpty()) return null;
        return probeFaces(outline, pos, required, eye, reach, air, (face, point) -> {
            Vec3d delta = point.subtract(eye);
            var angles = RotationManager.anglesTo(delta.x, delta.y, delta.z);
            float yaw = angles[0], pitch = angles[1];
            var hit = air ? airHit(t, yaw, pitch, face) : ray(t, pos, yaw, pitch);
            if (!validHit(hit) || !pos.equals(hit.getBlockPos()) || hit.getSide() != face) return null;
            return test(t, stack, hit, yaw, pitch);
        });
    }

    private record Surface(Box box, Direction face, Vec3d center, Vec3d nearest) {
        Vec3d point(int pass) {
            if (pass == 0) return center;
            if (pass == 1) return center.equals(nearest) ? null : nearest;
            var uv = SAMPLES[pass - 2];
            var p = sample(box, face, uv[0], uv[1]);
            return p.equals(nearest) ? null : p;
        }
    }

    static Plan probeFaces(VoxelShape outline, BlockPos pos, Direction required, Vec3d eye, double reach,
                           BiFunction<Direction, Vec3d, Plan> tryHit) {
        return probeFaces(outline, pos, required, eye, reach, false, tryHit);
    }

    static Plan probeFaces(VoxelShape outline, BlockPos pos, Direction required, Vec3d eye, double reach,
                           boolean air, BiFunction<Direction, Vec3d, Plan> tryHit) {
        double reachSq = reach * reach;
        var surfaces = new ArrayList<Surface>();
        for (Box local : outline.getBoundingBoxes()) {
            Box box = local.offset(pos);
            if (box.squaredMagnitude(eye) > reachSq) continue;
            for (Direction face : FACES) {
                if (required != null && face != required) continue;
                Vec3d center = sample(box, face, .5, .5);
                double offset = eye.subtract(center).dotProduct(face.getDoubleVector());
                if (offset < 0 || offset == 0 && !air) continue;
                double u = face.getAxis() == Direction.Axis.X
                        ? inset(eye.z, box.minZ, box.maxZ) : inset(eye.x, box.minX, box.maxX);
                double v = face.getAxis() == Direction.Axis.Y
                        ? inset(eye.z, box.minZ, box.maxZ) : inset(eye.y, box.minY, box.maxY);
                surfaces.add(new Surface(box, face, center, sample(box, face, u, v)));
            }
        }
        // Try every sub-box's center first so a hidden face cannot consume the
        // whole budget before we reach a stair tread or a narrow fence rail.
        int rays = 0;
        Plan fallback = null;
        for (int pass = 0; pass < SAMPLES.length + 2; pass++) {
            for (Surface surface : surfaces) {
                Vec3d point = surface.point(pass);
                if (point == null || eye.squaredDistanceTo(point) > reachSq) continue;
                if (++rays > MAX_RAYS_PER_SUPPORT) return fallback;
                var plan = tryHit.apply(surface.face, point);
                if (plan != null && plan.correction == null) return plan;
                if (fallback == null) fallback = plan;
            }
        }
        return fallback;
    }

    private static double inset(double value, double min, double max) {
        return MathHelper.clamp((value - min) / (max - min), EDGE, FAR);
    }

    static Vec3d sample(Box box, Direction face, double u, double v) {
        double d = face.getDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        return switch (face.getAxis()) {
            case X -> new Vec3d(MathHelper.lerp(d, box.minX, box.maxX), MathHelper.lerp(v, box.minY, box.maxY),
                    MathHelper.lerp(u, box.minZ, box.maxZ));
            case Y -> new Vec3d(MathHelper.lerp(u, box.minX, box.maxX), MathHelper.lerp(d, box.minY, box.maxY),
                    MathHelper.lerp(v, box.minZ, box.maxZ));
            case Z -> new Vec3d(MathHelper.lerp(u, box.minX, box.maxX), MathHelper.lerp(v, box.minY, box.maxY),
                    MathHelper.lerp(d, box.minZ, box.maxZ));
        };
    }

    private BlockHitResult ray(Target target, BlockPos support, float yaw, float pitch) {
        var end = eye.add(Vec3d.fromPolar(pitch, yaw).multiply(reach));
        var context = new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player);
        if (!throughWalls || target.step.kind() != PrintStep.Kind.PLACE) return world.raycast(context);
        // Keep the same aim and reach. Only the chosen support participates in the block raycast.
        var state = world.getBlockState(support);
        return world.raycastBlock(eye, end, support, context.getBlockShape(state, world, support), state);
    }

    private boolean validHit(BlockHitResult hit) {
        return hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.isInsideBlock() && !hit.isAgainstWorldBorder()
                && world.getWorldBorder().contains(hit.getBlockPos()) && player.canInteractWithBlockAt(hit.getBlockPos(), 0);
    }

    // At a platform edge the side may only just be visible. Aim at the same point
    // from the expected post-travel eye. check() still raycasts from the real eye.
    Plan movingAim(Plan plan, PlayerInput keys, float viewYaw) {
        var hit = plan.airPlacement() ? airHit(plan.target, plan.yaw, plan.pitch, plan.face)
                : ray(plan.target, plan.support, plan.yaw, plan.pitch);
        if (!validHit(hit) || !plan.support.equals(hit.getBlockPos()) || plan.face != hit.getSide()) return plan;
        var velocity = player.getVelocity();
        var base = eye.add(velocity.x, 0, velocity.z);
        float speed = ClientSilentRotation.inputSpeed(player, keys);
        float yaw = plan.yaw;
        float pitch = plan.pitch;
        for (int i = 0; i < 2; i++) {
            var predicted = base.add(ClientSilentRotation.inputAcceleration(player, keys, viewYaw, yaw, speed));
            var delta = hit.getPos().subtract(predicted);
            var angles = RotationManager.anglesTo(delta.x, delta.y, delta.z);
            yaw = angles[0];
            pitch = angles[1];
        }
        return new Plan(plan.target, plan.support, plan.face, yaw, pitch, plan.sneak, plan.correction);
    }

    // Reconstruct the hit from the actual view. Movement, the new crouching eye height and
    // neighbor changes can all invalidate an apparently good plan between two client ticks.
    BlockHitResult check(Plan plan, ItemStack stack) {
        boolean plannedRay = noRotation && !plan.target.bucket();
        float yaw = plannedRay ? plan.yaw : player.getYaw();
        float pitch = plannedRay ? plan.pitch : player.getPitch();
        var hit = plan.airPlacement() ? airHit(plan.target, yaw, pitch, plan.face) : ray(plan.target, plan.support, yaw, pitch);
        if (!validHit(hit) || !plan.support.equals(hit.getBlockPos()) || plan.face != hit.getSide()
                || player.isSneaking() != player.getLastPlayerInput().sneak()
                || plan.sneak && !player.shouldCancelInteraction()) return null;
        var checked = test(plan.target, stack, hit, player.getYaw(), player.getPitch());
        if (checked == null || checked.sneak && !player.shouldCancelInteraction()
                || !java.util.Objects.equals(checked.correction, plan.correction)) return null;
        return hit;
    }

    private Plan test(Target t, ItemStack stack, BlockHitResult hit, float yaw, float pitch) {
        // NONE keeps the real view for directional placement, independently of the face being clicked.
        float facingYaw = noRotation ? player.getYaw() : yaw;
        float facingPitch = noRotation ? player.getPitch() : pitch;
        Facing correction = null;
        // Stacking an identical item (notably candles) requires normal use, even on an
        // interactive block. canBuildOn already restricts this to supported stack types.
        boolean stacking = t.pos.equals(hit.getBlockPos()) && t.before.isOf(t.wanted().getBlock());
        boolean sneak = !t.adjust() && !stacking && !t.bucket() && interactive(world.getBlockState(hit.getBlockPos()));
        if (sneak && !player.isSneaking() && !autoSneak) return null;
        if (t.bucket()) {
            if (!bucketHit(t, hit)) return null;
        } else if (t.adjust()) {
            if (!hit.getBlockPos().equals(t.pos) || player.shouldCancelInteraction()) return null;
            if (t.before.isOf(Blocks.NOTE_BLOCK) && hit.getSide() == Direction.UP
                    && stack.isIn(ItemTags.NOTEBLOCK_TOP_INSTRUMENTS)) return null;
            // Opening a gate from behind would also reverse it.
            if (t.before.getBlock() instanceof FenceGateBlock && t.wanted().get(Properties.OPEN)
                    && t.wanted().get(Properties.HORIZONTAL_FACING) == Direction.fromHorizontalDegrees(facingYaw).getOpposite())
                return null;
        } else if (!predict(t, stack, hit, facingYaw, facingPitch)) {
            if (!correctFacing || !canCorrect(stack)) return null;
            correction = placementFacing(t, stack, hit, yaw);
            if (correction == null) return null;
        }
        var end = hit.getPos();
        if (ProjectileUtil.raycast(player, eye, end, new Box(eye, end).expand(1),
                e -> !e.isSpectator() && e.canHit(), eye.squaredDistanceTo(end)) != null) return null;
        return new Plan(t, hit.getBlockPos().toImmutable(), hit.getSide(), yaw, pitch, sneak, correction);
    }

    // A placement-facing item use must be inert. Exclude buckets, food, equipment and custom use actions.
    static boolean canCorrect(ItemStack stack) {
        return stack.getItem().getClass() == BlockItem.class && !stack.contains(DataComponentTypes.CONSUMABLE)
                && !stack.contains(DataComponentTypes.EQUIPPABLE) && !stack.contains(DataComponentTypes.KINETIC_WEAPON);
    }

    // SLM BlockRotate separates the clicked face from the yaw used to orient the block.
    // Try both conventions (stairs face forward, furnaces face back) and keep only a vanilla match.
    private Facing placementFacing(Target t, ItemStack stack, BlockHitResult hit, float yaw) {
        var state = t.wanted();
        var direction = state.getOrEmpty(Properties.HORIZONTAL_FACING)
                .or(() -> state.getOrEmpty(Properties.FACING)).orElse(null);
        if (direction != null && direction.getAxis().isVertical()) {
            if (predict(t, stack, hit, yaw, 90)) return new Facing(yaw, 90);
            if (predict(t, stack, hit, yaw, -90)) return new Facing(yaw, -90);
            return null;
        }
        float base;
        if (direction != null) base = direction.getPositiveHorizontalDegrees();
        else if (state.contains(Properties.ROTATION)) base = state.get(Properties.ROTATION) * 22.5f;
        else if (state.getBlock() instanceof AbstractRailBlock) base = 0;
        else return null;
        float first = yaw + MathHelper.wrapDegrees(base - yaw);
        if (predict(t, stack, hit, first, 0)) return new Facing(first, 0);
        float second = yaw + MathHelper.wrapDegrees(base + (state.getBlock() instanceof AbstractRailBlock ? 90 : 180) - yaw);
        return predict(t, stack, hit, second, 0) ? new Facing(second, 0) : null;
    }

    private boolean bucketHit(Target t, BlockHitResult hit) {
        if (t.step.item() == Items.WATER_BUCKET) {
            if (world.getEnvironmentAttributes().getAttributeValue(EnvironmentAttributes.WATER_EVAPORATES_GAMEPLAY, t.pos))
                return false;
            var state = world.getBlockState(hit.getBlockPos());
            if (state.getBlock() instanceof FluidFillable fillable
                    && fillable.canFillWithFluid(player, world, hit.getBlockPos(), state, Fluids.WATER))
                return t.pos.equals(hit.getBlockPos()) && !t.wanted().isLiquid();
        }
        return t.wanted().isLiquid() && t.pos.equals(hit.getBlockPos().offset(hit.getSide()));
    }

    private boolean predict(Target t, ItemStack stack, BlockHitResult hit, float yaw, float pitch) {
        if (!(stack.getItem() instanceof BlockItem item) || !stack.isOf(t.step.item())
                || !item.isEnabled(world.getEnabledFeatures())) return false;
        // Some blocks consult the entity directly. Restore both angles before any input or network work.
        return RotationManager.withLocalLook(player, yaw, pitch, () -> {
            var input = new ItemPlacementContext(player, Hand.MAIN_HAND, stack, hit);
            if (!input.canPlace()) return false;
            var context = item.getPlacementContext(input);
            if (context == null || !context.getBlockPos().equals(t.pos)) return false;
            var result = ((BlockItemAccessor) item).yachiyoc$placementState(context);
            if (result == null) return false;
            result = stack.getOrDefault(DataComponentTypes.BLOCK_STATE, BlockStateComponent.DEFAULT).applyToState(result);
            if (t.wanted().contains(Properties.CHEST_TYPE) && t.wanted().get(Properties.CHEST_TYPE) != ChestType.SINGLE
                    && result.isOf(t.wanted().getBlock()) && result.get(Properties.CHEST_TYPE) == ChestType.SINGLE
                    && !world.getBlockState(t.pos.offset(ChestBlock.getFacing(t.wanted()))).isReplaceable()) return false;
            return PrintStates.progress(t.wanted(), t.before, result);
        });
    }

    // Calling onUse to test a support could open a menu or flip a switch. Detect overrides by
    // their types once per block class, independent of Yarn/intermediary names.
    private static final ClassValue<Boolean> USE_ACTION = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            for (Class<?> c = type; c != Block.class && c != AbstractBlock.class; c = c.getSuperclass()) {
                for (var method : c.getDeclaredMethods()) {
                    if (method.getReturnType() != ActionResult.class) continue;
                    var args = method.getParameterTypes();
                    if (Arrays.equals(args, new Class<?>[]{BlockState.class, World.class, BlockPos.class,
                            PlayerEntity.class, BlockHitResult.class})
                            || Arrays.equals(args, new Class<?>[]{ItemStack.class, BlockState.class, World.class,
                            BlockPos.class, PlayerEntity.class, Hand.class, BlockHitResult.class})) return true;
                }
            }
            return false;
        }
    };

    static boolean interactive(BlockState state) {
        return state.hasBlockEntity() || USE_ACTION.get(state.getBlock().getClass());
    }
}
