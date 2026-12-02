package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.mixin.LocalFlowAccess;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FluidBlock;
import net.minecraft.fluid.FlowableFluid;
import net.minecraft.fluid.FluidState;
import net.minecraft.fluid.Fluids;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.TreeMap;

/** Water and lava propagate only from cells affected by an edit inside the tracked chunks. */
final class LocalFluids {
    private final FakeAdmin.Session s;
    private final TreeMap<Integer, LinkedHashSet<BlockPos>> due = new TreeMap<>();
    private final Map<BlockPos,Integer> scheduled = new HashMap<>();
    private int clock;

    LocalFluids(FakeAdmin.Session s) { this.s = s; }
    void changed(BlockPos pos, FluidState previous, FluidState next) {
        int delay = Math.min(delay(previous),delay(next));
        if (delay == Integer.MAX_VALUE) {
            for (Direction side : Direction.values()) delay = Math.min(delay,delay(s.world.getFluidState(pos.offset(side))));
        }
        if (delay == Integer.MAX_VALUE) return;
        schedule(pos,delay);
        for (Direction side : Direction.values()) schedule(pos.offset(side),delay);
    }
    private int delay(FluidState state) {
        return state.getFluid() instanceof FlowableFluid fluid ? Math.max(1,fluid.getTickRate(s.world)) : Integer.MAX_VALUE;
    }
    private void schedule(BlockPos pos, int delay) {
        if (!s.loaded(pos)) return;
        pos = pos.toImmutable();
        int time = clock + delay;
        Integer old = scheduled.get(pos);
        if (old != null) {
            if (old <= time) return;
            due.get(old).remove(pos);
        }
        scheduled.put(pos,time);
        due.computeIfAbsent(time, unused -> new LinkedHashSet<>()).add(pos);
    }
    void tick() {
        clock++;
        int remaining = 512;
        while (remaining > 0 && !due.isEmpty() && due.firstKey() <= clock) {
            var batch = due.firstEntry().getValue();
            if (batch.isEmpty()) { due.pollFirstEntry(); continue; }
            var pos = batch.removeFirst();
            scheduled.remove(pos);
            remaining--;
            if (s.loaded(pos)) flow(pos);
        }
    }
    private void flow(BlockPos pos) {
        BlockState target = s.world.getBlockState(pos);
        FluidState here = target.getFluidState();
        if (!target.isAir() && !(target.getBlock() instanceof FluidBlock) && !target.isReplaceable()) return;
        if (here.getFluid().matchesType(Fluids.LAVA)) {
            for (Direction side : Direction.values()) {
                if (side != Direction.DOWN && s.world.getFluidState(pos.offset(side)).getFluid().matchesType(Fluids.WATER)) {
                    put(pos,here.isStill() ? Blocks.OBSIDIAN.getDefaultState() : Blocks.COBBLESTONE.getDefaultState());
                    return;
                }
            }
        }
        if (!here.isEmpty() && here.isStill()) return;
        var abovePos = pos.up();
        var above = s.world.getBlockState(abovePos);
        if (above.getFluidState().getFluid() instanceof FlowableFluid fluid && open(Direction.DOWN,abovePos,above,pos,target)) {
            if (fluid.matchesType(Fluids.LAVA) && here.getFluid().matchesType(Fluids.WATER)) put(pos,Blocks.STONE.getDefaultState());
            else put(pos,fluid.getFlowing(8,true).getBlockState());
            return;
        }
        FluidState best = Fluids.EMPTY.getDefaultState();
        int level = 0;
        int waterSources = 0;
        for (Direction side : Direction.Type.HORIZONTAL) {
            var from = pos.offset(side);
            var block = s.world.getBlockState(from);
            var neighbor = block.getFluidState();
            if (!(neighbor.getFluid() instanceof FlowableFluid fluid) || !open(side.getOpposite(),from,block,pos,target)) continue;
            if (neighbor.isStill() && fluid.matchesType(Fluids.WATER)) waterSources++;
            var below = s.world.getBlockState(from.down());
            if (!neighbor.isStill() && (below.isAir() || below.getFluidState().getFluid().matchesType(fluid))
                    && open(Direction.DOWN,from,block,from.down(),below)) continue;
            int power = neighbor.getLevel() - ((LocalFlowAccess)fluid).yachiyoc$loss(s.world);
            if (power > level) { best = fluid.getFlowing(power,false); level = power; }
        }
        if (waterSources >= 2 && s.world.getBlockState(pos.down()).isSolidBlock(s.world,pos.down())) best = Fluids.WATER.getStill(false);
        if (!best.isEmpty() || !here.isEmpty()) put(pos,best.getBlockState());
    }
    private boolean open(Direction side, BlockPos from, BlockState a, BlockPos to, BlockState b) {
        return LocalFlowAccess.yachiyoc$open(side,s.world,from,a,to,b);
    }
    private void put(BlockPos pos, BlockState state) {
        if (s.world.getBlockState(pos) != state) s.world.setBlockState(pos,state,Block.NOTIFY_ALL);
    }
}
