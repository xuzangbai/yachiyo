package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ChargedProjectilesComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

public final class Trajectories extends WorldOverlay {
    private final BoolSetting held = toggle("held", true);
    private final BoolSetting inFlight = toggle("in_flight", false);
    private final BoolSetting entities = toggle("entity_collision", true);
    private final ColorSetting color = color("color", 0xFF77EFFF);
    private final ColorSetting impact = color("impact_color", 0xFFFFB06F);

    public Trajectories() {
        super("trajectories");
    }

    @Override
    protected void draw(MinecraftClient client) {
        var player = client.player;
        if (held.get()) {
            ItemStack stack = player.isUsingItem() ? player.getActiveItem() : player.getMainHandStack();
            Shot shot = shot(stack, player.getItemUseTime());
            if (shot == null && !player.isUsingItem()) shot = shot(player.getOffHandStack(), 0);
            if (shot != null) {
                float delta = render.tickDelta();
                Vec3d start = player.getCameraPosVec(delta).subtract(0, 0.1, 0);
                Vec3d velocity = Vec3d.fromPolar(player.getPitch(delta) + shot.pitch(), player.getYaw(delta))
                        .multiply(shot.speed());
                Vec3d movement = player.getVelocity();
                velocity = velocity.add(movement.x, player.isOnGround() ? 0 : movement.y, movement.z);
                simulate(client, player, start, velocity, shot.gravity(), shot.drag(), shot.waterDrag());
            }
        }
        if (inFlight.get()) {
            int count = 0;
            for (var entity : client.world.getEntities()) {
                if (!(entity instanceof ProjectileEntity) || entity.squaredDistanceTo(player) > 64 * 64
                        || entity.getVelocity().lengthSquared() < 0.001) continue;
                boolean arrow = entity instanceof PersistentProjectileEntity;
                simulate(client, entity, entity.getLerpedPos(render.tickDelta()), entity.getVelocity(),
                        arrow ? 0.05 : 0.03, 0.99, arrow ? 0.6 : 0.8);
                if (++count >= 32) break;
            }
        }
    }

    private void simulate(MinecraftClient client, Entity source, Vec3d start, Vec3d velocity,
                          double gravity, double drag, double waterDrag) {
        for (int tick = 0; tick < 160; tick++) {
            Vec3d end = start.add(velocity);
            if (end.y < client.world.getBottomY() - 4
                    || !client.world.isChunkLoaded(BlockPos.ofFloored(end).getX() >> 4, BlockPos.ofFloored(end).getZ() >> 4)) break;
            var block = client.world.raycast(new RaycastContext(start, end, RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE, source));
            HitResult hit = block.getType() == HitResult.Type.MISS ? null : block;
            if (hit != null) end = hit.getPos();
            if (entities.get()) {
                var entity = ProjectileUtil.raycast(source, start, end, new Box(start, end).expand(1),
                        target -> target != client.player && !target.isSpectator() && target.canHit(),
                        start.squaredDistanceTo(end));
                if (entity != null) {
                    hit = entity;
                    end = entity.getPos();
                }
            }
            render.line(start, end, color.argb(), 1.5F);
            if (hit != null) {
                box(new Box(end.subtract(0.095, 0.095, 0.095), end.add(0.095, 0.095, 0.095)), impact.argb());
                break;
            }
            start = end;
            boolean water = client.world.getFluidState(BlockPos.ofFloored(start)).isIn(FluidTags.WATER);
            velocity = velocity.multiply(water ? waterDrag : drag).subtract(0, gravity, 0);
        }
    }

    private static Shot shot(ItemStack item, int useTime) {
        if (item.isOf(Items.BOW)) {
            double charge = useTime == 0 ? 1 : BowItem.getPullProgress(useTime);
            return charge < 0.1 ? null : new Shot(3 * charge, 0.05, 0, 0.99, 0.6);
        }
        if (item.isOf(Items.CROSSBOW) && CrossbowItem.isCharged(item)) {
            var ammo = item.getOrDefault(DataComponentTypes.CHARGED_PROJECTILES, ChargedProjectilesComponent.DEFAULT);
            return ammo.contains(Items.FIREWORK_ROCKET)
                    ? new Shot(1.6, 0, 0, 1, 1) : new Shot(3.15, 0.05, 0, 0.99, 0.6);
        }
        if (item.isOf(Items.TRIDENT)) return new Shot(2.5, 0.05, 0, 0.99, 0.99);
        if (item.isOf(Items.EXPERIENCE_BOTTLE)) return new Shot(0.7, 0.07, -20, 0.99, 0.8);
        if (item.isOf(Items.SPLASH_POTION) || item.isOf(Items.LINGERING_POTION)) return new Shot(0.5, 0.05, -20, 0.99, 0.8);
        if (item.isOf(Items.SNOWBALL) || item.isOf(Items.EGG) || item.isOf(Items.ENDER_PEARL))
            return new Shot(1.5, 0.03, 0, 0.99, 0.8);
        if (item.isOf(Items.WIND_CHARGE)) return new Shot(1.5, 0, 0, 1, 1);
        if (item.isOf(Items.FISHING_ROD)) return new Shot(1.5, 0.03, 0, 0.92, 0.8);
        return null;
    }

    private record Shot(double speed, double gravity, float pitch, double drag, double waterDrag) { }
}
