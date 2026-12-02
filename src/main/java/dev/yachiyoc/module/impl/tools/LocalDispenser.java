package dev.yachiyoc.module.impl.tools;

import net.minecraft.block.*;
import net.minecraft.block.entity.DispenserBlockEntity;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.item.*;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/** A rising power edge schedules the dispense action independently of the length of the pulse. */
final class LocalDispenser {
    static void fire(FakeAdmin.Session s, BlockPos pos, BlockState state) {
        if (!(s.world.getBlockEntity(pos) instanceof DispenserBlockEntity inventory)) return;
        int slot = inventory.chooseNonEmptySlot(s.world.random);
        Direction facing = state.get(DispenserBlock.FACING);
        BlockPos target = pos.offset(facing);
        if (slot < 0 || !s.loaded(target)) return;
        s.changes.remember(pos);
        var stack = inventory.getStack(slot);
        var front = s.world.getBlockState(target);
        Vec3d direction = Vec3d.of(facing.getVector());
        Vec3d origin = Vec3d.ofCenter(pos).add(direction.multiply(0.7));
        if (state.getBlock() instanceof DropperBlock) {
            var output = HopperBlockEntity.getInventoryAt(s.world,target);
            if (output != null) {
                s.changes.remember(target);
                if (HopperBlockEntity.transfer(inventory,output,stack.copyWithCount(1),facing.getOpposite()).isEmpty())
                    stack.decrement(1);
            } else eject(s,stack,origin,direction);
        } else if (stack.isOf(Items.TNT)) {
            s.manager.blast.spawnPrimed(target,false);
            stack.decrement(1);
        } else if (stack.isOf(Items.FLINT_AND_STEEL)) {
            if (front.isOf(Blocks.TNT)) s.manager.blast.prime(target,false);
            else if (AbstractFireBlock.canPlaceAt(s.world,target,facing)) {
                s.world.setBlockState(target,AbstractFireBlock.getState(s.world,target),Block.NOTIFY_ALL);
            } else if (CampfireBlock.canBeLit(front) || CandleBlock.canBeLit(front) || CandleCakeBlock.canBeLit(front)) {
                s.world.setBlockState(target,front.with(net.minecraft.state.property.Properties.LIT,true),Block.NOTIFY_ALL);
            } else return;
            if (stack.getDamage()+1 >= stack.getMaxDamage()) stack.decrement(1);
            else stack.setDamage(stack.getDamage()+1);
        } else if (stack.getItem() instanceof ProjectileItem item) {
            var settings = item.getProjectileSettings();
            var projectile = item.createEntity(s.world,origin,stack.copyWithCount(1),facing);
            item.initializeProjectile(projectile,direction.x,direction.y+0.1,direction.z,settings.power(),settings.uncertainty());
            s.manager.spawn(projectile);
            stack.decrement(1);
        } else if (stack.getItem() instanceof SpawnEggItem egg) {
            var mob = egg.getEntityType(stack).create(s.world,SpawnReason.DISPENSER);
            if (mob != null) { mob.refreshPositionAfterTeleport(Vec3d.ofBottomCenter(target)); s.manager.spawn(mob); stack.decrement(1); }
        } else {
            eject(s,stack,origin,direction);
        }
        inventory.markDirty();
        s.changed(pos);
        s.world.playSoundClient(pos.getX()+0.5,pos.getY()+0.5,pos.getZ()+0.5,SoundEvents.BLOCK_DISPENSER_DISPENSE,
                SoundCategory.BLOCKS,1,1,false);
    }

    private static void eject(FakeAdmin.Session s, ItemStack stack, Vec3d origin, Vec3d direction) {
        var entity = new ItemEntity(s.world,origin.x,origin.y-0.15,origin.z,stack.split(1));
        entity.setVelocity(direction.multiply(0.25).add(0,0.2,0));
        s.manager.spawn(entity);
    }
    private LocalDispenser() {}
}
