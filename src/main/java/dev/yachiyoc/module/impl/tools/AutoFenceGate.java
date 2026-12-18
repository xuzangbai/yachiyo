package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.module.impl.tools.SwitchType.Mode;
import dev.yachiyoc.module.impl.tools.SwitchType.Rule;
import dev.yachiyoc.rotation.RotationChoice;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import dev.yachiyoc.rotation.RotationSource;
import net.minecraft.block.BlockState;
import net.minecraft.registry.Registries;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.HashMap;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class AutoFenceGate extends Module {
    // Keep the original config and keybind ID.
    private static final String ID = "auto_fence_gate";
    private final EnumSetting<Mode> mode = add(new EnumSetting<>(ID, "mode", Mode.class, Mode.OPEN));
    private final DoubleSetting range = add(new DoubleSetting(ID, "range", 2.5, 1.5, 5, 0.1));
    private final EnumSetting<RotationChoice> rotation =
            add(new EnumSetting<>(ID, "rotation", RotationChoice.class, RotationChoice.FOLLOW));
    private final RegistryListSetting filter = add(new RegistryListSetting(ID, "filter", RegistryKind.BLOCK, List.of()));
    private final Map<SwitchType, EnumSetting<Rule>> rules = new EnumMap<>(SwitchType.class);
    private enum ButtonRule { IGNORE, FOLLOW, OPEN }
    private final EnumSetting<ButtonRule> button =
            add(new EnumSetting<>(ID, "button", ButtonRule.class, ButtonRule.IGNORE));
    private final Map<BlockPos, Long> retryAt = new HashMap<>();
    private final Set<BlockPos> pressed = new HashSet<>();
    private ClientWorld world;
    private long generation;

    public AutoFenceGate() {
        super(ID, ModuleCategory.TOOLS);
        for (SwitchType type : SwitchType.values()) {
            if (type == SwitchType.BUTTON) continue;
            rules.put(type, add(new EnumSetting<>(ID, type.name().toLowerCase(Locale.ROOT), Rule.class,
                    type == SwitchType.GATE ? Rule.FOLLOW : Rule.IGNORE)));
        }
        RotationManager.register(RotationSource.AUTO_FENCE_GATE, this::tick);
    }

    @Override
    public void onDisable() {
        RotationManager.release(RotationSource.AUTO_FENCE_GATE);
        reset(null);
    }

    private void reset(ClientWorld next) {
        generation++;
        world = next;
        retryAt.clear();
        pressed.clear();
    }

    private boolean ready(MinecraftClient mc) {
        return enabled() && mc.world != null && mc.player != null && mc.interactionManager != null
                && mc.currentScreen == null && mc.getOverlay() == null && mc.player.isAlive()
                && !mc.player.isSpectator() && !mc.player.isSneaking() && !mc.player.isUsingItem()
                && !mc.options.sneakKey.isPressed() && !mc.options.useKey.isPressed();
    }

    private double reach(MinecraftClient mc) {
        return Math.min(range.get(), mc.player.getBlockInteractionRange());
    }

    private boolean eligible(MinecraftClient mc, BlockPos pos, BlockState state) {
        SwitchType type = SwitchType.of(state);
        if (type == null) return false;
        Rule rule = type == SwitchType.BUTTON ? Rule.valueOf(button.get().name()) : rules.get(type).get();
        if (!type.needsClick(state, rule, mode.get(), mc.player.getAbilities().allowModifyWorld)) return false;
        // A connected wire can decline the click, falling through to the held item's action.
        if (type == SwitchType.WIRE && !mc.player.getMainHandStack().isEmpty()) return false;
        if (type == SwitchType.BUTTON && pressed.contains(pos)) return false;
        return !retryAt.containsKey(type.key(state, pos)) && (filter.count() == 0
                || filter.contains(Registries.BLOCK.getId(state.getBlock()).toString()));
    }

    private BlockHitResult hitBlock(MinecraftClient mc, BlockPos pos, Vec3d direction) {
        Vec3d eye = mc.player.getEyePos();
        var hit = world.raycast(new RaycastContext(eye, eye.add(direction.multiply(reach(mc))),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, mc.player));
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos) ? hit : null;
    }

    private void tick(MinecraftClient mc) {
        if (!enabled()) return;
        if (world != mc.world) reset(mc.world);
        if (world == null || mc.player == null) return;
        Vec3d eye = mc.player.getEyePos();
        double radius = reach(mc);
        // Allow some margin at the edge so small movements won't repeatedly press a button.
        pressed.removeIf(pos -> eye.squaredDistanceTo(pos.toCenterPos()) > (radius + 1) * (radius + 1)
                || SwitchType.of(world.getBlockState(pos)) != SwitchType.BUTTON);
        if (!ready(mc) || RotationManager.blocked(RotationSource.AUTO_FENCE_GATE)) return;
        retryAt.values().removeIf(time -> time <= world.getTime());
        double nearest = Double.POSITIVE_INFINITY;
        BlockPos target = null;
        Vec3d aim = null;
        for (BlockPos pos : BlockPos.iterate(BlockPos.ofFloored(eye.subtract(radius, radius, radius)),
                BlockPos.ofFloored(eye.add(radius, radius, radius)))) {
            var state = world.getBlockState(pos);
            if (!eligible(mc, pos, state)) continue;
            var shape = state.getOutlineShape(world, pos);
            if (shape.isEmpty()) continue;
            Vec3d delta = shape.getBoundingBox().offset(pos).getCenter().subtract(eye);
            var hit = hitBlock(mc, pos, delta.normalize());
            if (hit == null) continue;
            double distance = eye.squaredDistanceTo(hit.getPos());
            if (distance < nearest) {
                nearest = distance;
                target = pos.toImmutable();
                aim = delta;
            }
        }
        if (target != null) interact(mc, target, aim);
    }

    private void interact(MinecraftClient mc, BlockPos pos, Vec3d aim) {
        var player = mc.player;
        BlockState state = world.getBlockState(pos);
        long request = generation;
        RotationMode mode = RotationManager.resolve(rotation.get());
        float[] angles = RotationManager.anglesTo(aim.x, aim.y, aim.z);
        Runnable interact = () -> {
            // Rotation can defer the click until the next tick.
            if (request != generation || mc.world != world || mc.player != player || !ready(mc)
                    || RotationManager.resolve(rotation.get()) != mode || world.getBlockState(pos) != state
                    || !eligible(mc, pos, state)
                    || !player.canInteractWithBlockAt(pos, 0)) return;
            var hit = hitBlock(mc, pos, Vec3d.fromPolar(angles[1], angles[0]));
            if (hit == null) return;
            SwitchType type = SwitchType.of(state);
            retryAt.put(type.key(state, pos), world.getTime() + 20);
            if (mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit).isAccepted()) {
                if (type == SwitchType.BUTTON) pressed.add(pos);
                player.swingHand(Hand.MAIN_HAND);
            }
        };
        if (mode == RotationMode.DELAY_MOVEMENT || mode == RotationMode.MOVEMENT_POST) {
            RotationManager.runAfterMovementAim(RotationSource.AUTO_FENCE_GATE, angles[0], angles[1], interact);
        } else {
            RotationManager.run(RotationSource.AUTO_FENCE_GATE, mode, angles[0], angles[1], interact);
        }
    }
}
