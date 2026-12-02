package dev.yachiyoc.module.impl.tools;

import net.minecraft.block.*;
import dev.yachiyoc.mixin.LocalComparatorAccess;
import dev.yachiyoc.mixin.LocalGateAccess;
import dev.yachiyoc.mixin.LocalPistonAccess;
import dev.yachiyoc.mixin.LocalTorchAccess;
import dev.yachiyoc.mixin.LocalPlateAccess;
import dev.yachiyoc.mixin.LocalRailAccess;
import net.minecraft.world.tick.TickPriority;
import net.minecraft.block.entity.ComparatorBlockEntity;
import net.minecraft.block.piston.PistonHandler;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.PriorityQueue;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Local scheduled work is seeded by edited cells, never by every block in view. */
final class LocalRedstone {
    private record Scheduled(int tick, TickPriority priority, long order, BlockPos pos, Block block) implements Comparable<Scheduled> {
        @Override public int compareTo(Scheduled other) {
            int byTick = Integer.compare(tick, other.tick);
            if (byTick != 0) return byTick;
            int byPriority = priority.compareTo(other.priority);
            return byPriority != 0 ? byPriority : Long.compare(order, other.order);
        }
    }
    private final FakeAdmin.Session session;
    private final ArrayDeque<BlockPos> pending = new ArrayDeque<>();
    private final Set<BlockPos> queued = new HashSet<>();
    private final PriorityQueue<Scheduled> scheduled = new PriorityQueue<>();
    private final Map<BlockPos,Scheduled> byPosition = new HashMap<>();
    private long order;
    private final net.minecraft.world.DefaultRedstoneController dust;
    private final Set<BlockPos> repeating = new HashSet<>();
    private record TorchOff(int tick, BlockPos pos) {}
    private final ArrayDeque<TorchOff> torchHistory = new ArrayDeque<>();
    private final Map<BlockPos,Integer> switches = new HashMap<>();
    private final Map<BlockPos,Integer> burntUntil = new HashMap<>();
    private record PairCheck(BlockPos base, Direction facing, BlockState head, boolean removedBase) {}
    private final Set<PairCheck> pistonChecks = new HashSet<>();
    private int time;

    LocalRedstone(FakeAdmin.Session session) {
        this.session = session;
        dust = new net.minecraft.world.DefaultRedstoneController((RedstoneWireBlock)Blocks.REDSTONE_WIRE) {
            @Override protected int getStrongPowerAt(net.minecraft.world.World world, BlockPos pos) {
                // Vanilla temporarily disables wire output on its shared Block singleton.
                // Limit the exclusion to this client view so a running server is unaffected.
                session.measuringExternalPower = true;
                try { return world.getReceivedRedstonePower(pos); }
                finally { session.measuringExternalPower = false; }
            }
        };
    }
    void changed(BlockPos pos) {
        queue(pos);
        for (Direction side : Direction.values()) {
            BlockPos neighbor = pos.offset(side);
            queue(neighbor);
            var state = session.world.getBlockState(neighbor);
            if (state.isOf(Blocks.OBSERVER) && state.get(Properties.FACING) == side.getOpposite() && !state.get(Properties.POWERED))
                schedule(neighbor,state.getBlock(),2);
            if (state.isSolidBlock(session.world,neighbor)) {
                for (Direction output : Direction.values()) if (output != side.getOpposite()) queue(neighbor.offset(output));
            }
            if (side.getAxis().isHorizontal()) {
                queue(neighbor.up());
                queue(neighbor.down());
            }
        }
    }
    private void queue(BlockPos pos) {
        if (session.world.getBlockState(pos).isAir()) { repeating.remove(pos); return; }
        BlockPos key = pos.toImmutable();
        if (queued.add(key)) pending.add(key);
    }
    void replacing(BlockPos pos, BlockState old, BlockState next) {
        if (next.isOf(Blocks.CRAFTER) && next.get(CrafterBlock.TRIGGERED) &&
                (!old.isOf(Blocks.CRAFTER) || !old.get(CrafterBlock.TRIGGERED))) schedule(pos,Blocks.CRAFTER,4);
        if (old.getBlock() == next.getBlock()) return;
        if (old.getBlock() instanceof PistonBlock && old.get(PistonBlock.EXTENDED)) {
            pistonChecks.add(new PairCheck(pos.toImmutable(),old.get(Properties.FACING),null,true));
        } else {
            BlockState head = headAt(pos,old);
            if (head == null) return;
            Direction facing = head.get(Properties.FACING);
            pistonChecks.add(new PairCheck(pos.offset(facing.getOpposite()),facing,head,false));
        }
    }
    private BlockState headAt(BlockPos pos, BlockState state) {
        if (state.isOf(Blocks.PISTON_HEAD)) return state;
        if (state.isOf(Blocks.MOVING_PISTON)
                && session.world.getBlockEntity(pos) instanceof net.minecraft.block.entity.PistonBlockEntity motion
                && motion.isSource() && motion.isExtending() && motion.getPushedBlock().isOf(Blocks.PISTON_HEAD))
            return motion.getPushedBlock();
        return null;
    }
    private void checkPiston(PairCheck check) {
        var world = session.world;
        BlockPos front = check.base.offset(check.facing);
        if (!session.loaded(front) || !session.loaded(check.base)) return;
        BlockState head = headAt(front,world.getBlockState(front));
        if (check.removedBase) {
            if (head != null && head.get(Properties.FACING) == check.facing && !head.canPlaceAt(world,front))
                set(front,Blocks.AIR.getDefaultState());
        } else if (head == null && world.getBlockState(check.base).getBlock() instanceof PistonBlock
                && check.head.canPlaceAt(world,front)) {
            set(check.base,Blocks.AIR.getDefaultState());
        }
    }
    void cancelAt(BlockPos pos) {
        byPosition.remove(pos);
        repeating.remove(pos);
        if (!pistonChecks.isEmpty()) pistonChecks.removeIf(check ->
                check.base.equals(pos) || check.base.offset(check.facing).equals(pos));
    }
    void editedNeighbor(BlockPos pos, BlockPos source) {
        queue(pos);
        var state = session.world.getBlockState(pos);
        if (state.isOf(Blocks.OBSERVER) && !state.get(Properties.POWERED) && pos.offset(state.get(Properties.FACING)).equals(source))
            schedule(pos,state.getBlock(),2);
    }
    private void schedule(BlockPos pos, Block block, int ticks) {
        schedule(pos,block,ticks,TickPriority.NORMAL);
    }
    private void schedule(BlockPos pos, Block block, int ticks, TickPriority priority) {
        Scheduled existing = byPosition.get(pos);
        if (existing != null && existing.block == block) return;
        var task = new Scheduled(time+ticks,priority,order++,pos.toImmutable(),block);
        byPosition.put(task.pos,task);
        scheduled.add(task);
    }
    void releaseButton(BlockPos pos, BlockState state) {
        int duration = state.isIn(net.minecraft.registry.tag.BlockTags.WOODEN_BUTTONS) ? 30 : 20;
        schedule(pos,state.getBlock(),duration);
    }
    void detectCart(BlockPos pos) {
        var state = session.world.getBlockState(pos);
        if (!state.get(Properties.POWERED)) {
            set(pos,state.with(Properties.POWERED,true));
            schedule(pos,state.getBlock(),20);
        }
    }

    void tick() {
        time++;
        if (!pistonChecks.isEmpty()) {
            var checks = Set.copyOf(pistonChecks);
            pistonChecks.clear();
            checks.forEach(this::checkPiston);
        }
        while (!torchHistory.isEmpty() && time - torchHistory.peek().tick > 60) {
            var old = torchHistory.removeFirst();
            switches.computeIfPresent(old.pos,(pos,count) -> count == 1 ? null : count - 1);
        }
        if (!session.actor.isSpectator()) {
            var box = session.actor.getBoundingBox();
            for (var pos : BlockPos.iterate(BlockPos.ofFloored(box.minX,box.minY,box.minZ),
                    BlockPos.ofFloored(box.maxX,box.minY,box.maxZ))) {
                var state = session.world.getBlockState(pos);
                if (state.getBlock() instanceof AbstractPressurePlateBlock) {
                    var plate = (LocalPlateAccess)state.getBlock();
                    if (plate.yachiyoc$signal(state) == 0) updatePlate(pos,state,plate);
                }
            }
        }
        for (BlockPos command : Set.copyOf(repeating)) queue(command);
        while (!scheduled.isEmpty() && scheduled.peek().tick <= time) {
            var task = scheduled.remove();
            if (!byPosition.remove(task.pos,task) || !session.loaded(task.pos)) continue;
            var state = session.world.getBlockState(task.pos);
            if (state.getBlock() == task.block) runScheduled(task.pos,state);
        }
        for (int i=0; i<2048 && !pending.isEmpty(); i++) {
            BlockPos pos = pending.removeFirst();
            queued.remove(pos);
            if (session.loaded(pos)) update(pos);
        }
    }

    private void update(BlockPos pos) {
        var world = session.world;
        var state = world.getBlockState(pos);
        Block block = state.getBlock();
        if (block instanceof CommandBlock && world.getBlockEntity(pos) instanceof net.minecraft.block.entity.CommandBlockBlockEntity command) {
            boolean powered = world.isReceivingRedstonePower(pos);
            boolean repeat = state.isOf(Blocks.REPEATING_COMMAND_BLOCK);
            boolean wasPowered = command.isPowered();
            session.changes.remember(pos);
            command.setPowered(powered);
            if (repeat && (powered || command.isAuto())) repeating.add(pos.toImmutable());
            else repeating.remove(pos);
            if (!state.isOf(Blocks.CHAIN_COMMAND_BLOCK) && (repeat ? (powered || command.isAuto()) : powered && !wasPowered)) {
                runCommands(pos, state, command);
            }
        } else if (block instanceof RedstoneWireBlock) {
            dust.update(world,pos,state,null,false);
        } else if (block instanceof AbstractRedstoneGateBlock gate) {
            boolean locked = gate.isLocked(world,pos,state);
            if (block instanceof RepeaterBlock && state.get(Properties.LOCKED) != locked) {
                state = state.with(Properties.LOCKED,locked);
                set(pos,state);
            }
            var logic = (LocalGateAccess)gate;
            boolean needsTick = logic.yachiyoc$input(world,pos,state) != state.get(Properties.POWERED);
            if (block instanceof ComparatorBlock && world.getBlockEntity(pos) instanceof ComparatorBlockEntity be)
                needsTick |= be.getOutputSignal() != ((LocalComparatorAccess)block).yachiyoc$output(world,pos,state);
            if (!locked && needsTick) {
                TickPriority priority = state.get(Properties.POWERED) ? TickPriority.VERY_HIGH : TickPriority.HIGH;
                if (gate.isTargetNotAligned(world,pos,state)) priority = TickPriority.EXTREMELY_HIGH;
                schedule(pos,block,logic.yachiyoc$delay(state),priority);
            }
        } else if (block instanceof AbstractRailBlock rail) {
            var shape = state.get(rail.getShapeProperty());
            var track = new RailPlacementHelper(world,pos,state)
                    .updateBlockState(world.isReceivingRedstonePower(pos),false,shape).getBlockState();
            if (block instanceof PoweredRailBlock)
                ((LocalRailAccess)block).yachiyoc$update(track,world,pos,block);
        } else if (block instanceof RedstoneTorchBlock) {
            if (time >= burntUntil.getOrDefault(pos,0)
                    && state.get(Properties.LIT) == ((LocalTorchAccess)block).yachiyoc$shouldUnpower(world,pos,state)) schedule(pos,block,2);
        } else if (block instanceof TntBlock && world.isReceivingRedstonePower(pos)) {
            session.manager.blast.prime(pos,false);
        } else if (block instanceof CrafterBlock && world.getBlockEntity(pos) instanceof net.minecraft.block.entity.CrafterBlockEntity machine) {
            boolean powered = world.isReceivingRedstonePower(pos);
            if (state.get(CrafterBlock.TRIGGERED) != powered) {
                session.changes.remember(pos);
                var next = state.with(CrafterBlock.TRIGGERED,powered);
                set(pos,powered ? next : next.with(CrafterBlock.CRAFTING,false));
                machine.setTriggered(powered);
            }
        } else if (block instanceof HopperBlock) {
            boolean enabled = !world.isReceivingRedstonePower(pos);
            if (state.get(HopperBlock.ENABLED) != enabled) set(pos,state.with(HopperBlock.ENABLED,enabled));
        } else if (block instanceof DragonEggBlock && FallingBlock.canFallThrough(world.getBlockState(pos.down()))) {
            schedule(pos,block,5);
        } else if (block instanceof DispenserBlock) {
            boolean powered = world.isReceivingRedstonePower(pos) || world.isReceivingRedstonePower(pos.up());
            if (powered != state.get(DispenserBlock.TRIGGERED)) {
                set(pos,state.with(DispenserBlock.TRIGGERED,powered));
                if (powered) schedule(pos,block,4);
            }
        } else if (block instanceof NetherPortalBlock) {
            if (!net.minecraft.world.dimension.NetherPortal.getOnAxis(world,pos,state.get(Properties.HORIZONTAL_AXIS)).wasAlreadyValid())
                set(pos,Blocks.AIR.getDefaultState());
        } else if (block instanceof RedstoneLampBlock) {
            boolean on = world.isReceivingRedstonePower(pos);
            if (!on && state.get(Properties.LIT)) schedule(pos,block,4);
            if (on && !state.get(Properties.LIT)) set(pos,state.with(Properties.LIT,true));
        } else if (block instanceof DoorBlock || block instanceof TrapdoorBlock || block instanceof FenceGateBlock) {
            if (block instanceof DoorBlock && !state.canPlaceAt(world,pos)) {
                set(pos,Blocks.AIR.getDefaultState());
                return;
            }
            boolean on = world.isReceivingRedstonePower(pos);
            if (block instanceof DoorBlock)
                on |= world.isReceivingRedstonePower(state.get(Properties.DOUBLE_BLOCK_HALF) == net.minecraft.block.enums.DoubleBlockHalf.LOWER ? pos.up() : pos.down());
            if (state.get(Properties.POWERED) != on) set(pos, state.with(Properties.POWERED, on).with(Properties.OPEN, on));
        } else if (block instanceof PistonBlock) {
            boolean on = ((LocalPistonAccess)block).yachiyoc$shouldExtend(world,pos,state.get(Properties.FACING));
            if (state.get(PistonBlock.EXTENDED) != on) movePiston(pos, state, on);
        } else repeating.remove(pos);
    }

    private void runScheduled(BlockPos pos, BlockState state) {
        var world = session.world;
        var block = state.getBlock();
        if (block instanceof AbstractPressurePlateBlock) {
            updatePlate(pos,state,(LocalPlateAccess)block);
        } else if (block instanceof CrafterBlock) {
            session.manager.recipes.craft(pos);
        } else if (block instanceof DragonEggBlock && session.loaded(pos.down()) && FallingBlock.canFallThrough(world.getBlockState(pos.down()))) {
            var falling = dev.yachiyoc.mixin.LocalFallingAccess.yachiyoc$create(world,pos.getX()+0.5,pos.getY(),pos.getZ()+0.5,state);
            if (world.removeBlock(pos,false)) session.manager.spawn(falling);
        } else if (block instanceof DispenserBlock) {
            LocalDispenser.fire(session,pos,state);
        } else if (block instanceof ComparatorBlock) {
            session.changes.remember(pos);
            var be = world.getBlockEntity(pos);
            int before = be instanceof ComparatorBlockEntity comparator ? comparator.getOutputSignal() : 0;
            ((LocalComparatorAccess)block).yachiyoc$update(world,pos,state);
            if (be instanceof ComparatorBlockEntity comparator && before != comparator.getOutputSignal()) changed(pos);
        } else if (block instanceof RepeaterBlock repeater && !repeater.isLocked(world,pos,state)) {
            var logic = (LocalGateAccess)repeater;
            boolean wasOn = state.get(Properties.POWERED);
            boolean input = logic.yachiyoc$input(world,pos,state);
            if (!wasOn || !input) set(pos,state.with(Properties.POWERED,!wasOn));
            if (!wasOn && !input) schedule(pos,block,logic.yachiyoc$delay(state),TickPriority.VERY_HIGH);
        } else if (block instanceof ObserverBlock) {
            boolean on = !state.get(Properties.POWERED);
            set(pos,state.with(Properties.POWERED,on));
            if (on) schedule(pos,block,2);
        } else if (block instanceof RedstoneTorchBlock) {
            if (time < burntUntil.getOrDefault(pos,0)) return;
            burntUntil.remove(pos);
            boolean lit = !((LocalTorchAccess)block).yachiyoc$shouldUnpower(world,pos,state);
            if (state.get(Properties.LIT) != lit) {
                set(pos,state.with(Properties.LIT,lit));
                if (!lit) {
                    var key = pos.toImmutable();
                    torchHistory.addLast(new TorchOff(time,key));
                    if (switches.merge(key,1,Integer::sum) >= 8) {
                        burntUntil.put(key,time+160);
                        schedule(key,block,160);
                        world.syncWorldEvent(null,net.minecraft.world.WorldEvents.REDSTONE_TORCH_BURNS_OUT,key,0);
                    }
                }
            }
        } else if (block instanceof DetectorRailBlock) {
            var area = new net.minecraft.util.math.Box(pos).contract(0.2,0,0.2);
            boolean occupied = !world.getEntitiesByClass(net.minecraft.entity.vehicle.AbstractMinecartEntity.class,
                    area,cart -> !cart.isRemoved()).isEmpty();
            if (occupied) schedule(pos,block,20);
            else set(pos,state.with(Properties.POWERED,false));
        } else if (block instanceof ButtonBlock) {
            set(pos,state.with(Properties.POWERED,false));
        } else if (block instanceof RedstoneLampBlock && !world.isReceivingRedstonePower(pos)) {
            set(pos,state.with(Properties.LIT,false));
        }
    }
    private void updatePlate(BlockPos pos, BlockState state, LocalPlateAccess plate) {
        plate.yachiyoc$update(session.actor,session.world,pos,state,plate.yachiyoc$signal(state));
        var next = session.world.getBlockState(pos);
        if (next.getBlock() == state.getBlock() && plate.yachiyoc$signal(next)>0)
            schedule(pos,next.getBlock(),plate.yachiyoc$interval());
    }

    private void runCommands(BlockPos pos, BlockState state, net.minecraft.block.entity.CommandBlockBlockEntity command) {
        Set<BlockPos> visited = new HashSet<>();
        boolean passed = true;
        while (visited.size() < 256 && visited.add(pos)) {
            session.changes.remember(pos);
            var executor = command.getCommandExecutor();
            int result = !executor.getCommand().isBlank() && (!command.isConditionalCommandBlock() || passed)
                    ? session.executeAt(executor.getCommand(), net.minecraft.util.math.Vec3d.ofCenter(pos)) : 0;
            executor.setSuccessCount(result);
            passed = result > 0;
            pos = pos.offset(state.get(Properties.FACING));
            state = session.world.getBlockState(pos);
            if (!state.isOf(Blocks.CHAIN_COMMAND_BLOCK) ||
                    !(session.world.getBlockEntity(pos) instanceof net.minecraft.block.entity.CommandBlockBlockEntity next) ||
                    (!next.isAuto() && !session.world.isReceivingRedstonePower(pos))) return;
            command = next;
        }
    }

    private void movePiston(BlockPos pos, BlockState piston, boolean extend) {
        var world = session.world;
        Direction facing = piston.get(Properties.FACING);
        BlockPos head = pos.offset(facing);
        if (!session.loaded(head)) return;
        var move = new PistonHandler(world,pos,facing,extend);
        if (move.calculatePush()) {
            var direction = extend ? facing : facing.getOpposite();
            for (var from : move.getMovedBlocks()) if (!session.loaded(from.offset(direction))) return;
        } else if (extend) {
            return;
        }
        piston.onSyncedBlockEvent(world,pos,extend ? 0 : 1,facing.getIndex());
    }

    private void set(BlockPos pos, BlockState state) {
        session.world.setBlockState(pos, state, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
    }
}
