package dev.yachiyoc.module.impl.tools;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.TntEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.explosion.ExplosionImpl;

import java.util.HashSet;
import java.util.Set;

/** TNT uses the game's entity for its fuse and motion. The resulting blast is confined to the local journal. */
final class LocalBlast {
    private final FakeAdmin.Session session;

    LocalBlast(FakeAdmin.Session session) { this.session = session; }

    void prime(BlockPos pos, boolean chain) {
        var world = session.world;
        if (!session.loaded(pos) || !world.getBlockState(pos).isOf(Blocks.TNT)) return;
        if (!world.setBlockState(pos,Blocks.AIR.getDefaultState(),Block.NOTIFY_ALL)) return;
        spawnPrimed(pos,chain);
    }

    void spawnPrimed(BlockPos pos, boolean chain) {
        var world = session.world;
        var tnt = new TntEntity(world,pos.getX()+0.5,pos.getY(),pos.getZ()+0.5,session.actor);
        if (chain) {
            int fuse = tnt.getFuse();
            tnt.setFuse(world.random.nextInt(fuse/4)+fuse/8);
        } else {
            world.playSoundClient(tnt.getX(),tnt.getY(),tnt.getZ(),SoundEvents.ENTITY_TNT_PRIMED,
                    SoundCategory.BLOCKS,1,1,false);
        }
        session.manager.spawn(tnt);
    }

    void explode(TntEntity tnt) {
        Vec3d center = new Vec3d(tnt.getX(),tnt.getBodyY(0.0625),tnt.getZ());
        explode(center,4.0F);
    }

    void explode(Vec3d center, float power) {
        var world = session.world;
        if (!session.loaded(BlockPos.ofFloored(center))) return;
        var affected = new HashSet<BlockPos>();
        // Vanilla casts from each cell on the outer shell of a 16-cell cube.
        for (int x=0; x<16; x++) for (int y=0; y<16; y++) for (int z=0; z<16; z++) {
            if (x==0 || x==15 || y==0 || y==15 || z==0 || z==15)
                trace(center,new Vec3d(x*2-15,y*2-15,z*2-15).normalize().multiply(0.3),power,affected);
        }
        var player = session.actor;
        if (!player.isSpectator()) {
            double distance = player.getEntityPos().distanceTo(center)/(2*power);
            if (distance <= 1) {
                double impact = (1-distance)*ExplosionImpl.calculateReceivedDamage(center,player);
                if (!player.isCreative()) player.setHealth(Math.max(0,player.getHealth()-(float)((impact*impact+impact)*7*power+1)));
                if (!player.getAbilities().flying)
                    player.addVelocity(player.getEyePos().subtract(center).normalize().multiply(impact));
            }
        }
        for (BlockPos pos : affected) {
            if (world.getBlockState(pos).isOf(Blocks.TNT)) prime(pos,true);
            else world.setBlockState(pos,Blocks.AIR.getDefaultState(),Block.NOTIFY_ALL);
        }
        float pitch = (1 + (world.random.nextFloat()-world.random.nextFloat())*0.2F)*0.7F;
        world.playSoundClient(center.x,center.y,center.z,SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                SoundCategory.BLOCKS,4,pitch,false);
        world.addImportantParticleClient(ParticleTypes.EXPLOSION_EMITTER,center.x,center.y,center.z,0,0,0);
    }

    private void trace(Vec3d start, Vec3d step, float power, Set<BlockPos> affected) {
        var world = session.world;
        double x=start.x, y=start.y, z=start.z;
        float energy = power*(0.7F+world.random.nextFloat()*0.6F);
        for (; energy>0; energy-=0.225F) {
            var pos = BlockPos.ofFloored(x,y,z);
            if (!session.loaded(pos)) return;
            var state = world.getBlockState(pos);
            var fluid = state.getFluidState();
            if (!state.isAir() || !fluid.isEmpty()) {
                energy -= (Math.max(state.getBlock().getBlastResistance(),fluid.getBlastResistance())+0.3F)*0.3F;
                if (energy>0) affected.add(pos);
            }
            x+=step.x; y+=step.y; z+=step.z;
        }
    }
}
