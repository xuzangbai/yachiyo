package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/** Extract just the top layer of one connected patch. The landing block stays intact. */
final class ShipQuarry {
    private final ShipActions a;
    private final MinecraftClient mc;
    private final List<BlockPos> candidates;
    private final int goal;
    private int stalled, before, resumeDelay;
    private BlockPos digging;
    String problem;

    private ShipQuarry(ShipActions a,List<BlockPos> candidates) {
        this.a = a;
        mc = a.mc;
        this.candidates = candidates;
        goal = stones() + a.stock.mineBlocks.get().intValue();
    }

    static ShipQuarry tryStart(ShipActions a) {
        if (!a.needsBlocks() || !a.mc.player.isOnGround()) return null;
        BlockPos floor = a.mc.player.getSteppingPos();
        var cells = targets(a,floor);
        return cells.isEmpty() ? null : new ShipQuarry(a,cells);
    }

    // Sample a 25-block-wide footprint. Allow the sides of a real island to slope
    // down, but reject thin platforms, narrow ridges, ship decks and unloaded edges.
    static boolean largeIsland(BlockPos floor,Predicate<BlockPos> stone) {
        if (!stone.test(floor) || !stone.test(floor.down())) return false;
        for (int x=-12; x<=12; x+=4) for (int z=-12; z<=12; z+=4) {
            if (x*x+z*z > 144) continue;
            var below = floor.add(x,-1,z);
            if (!stone.test(below) && !stone.test(below.down(3)) && !stone.test(below.down(6))) return false;
        }
        return true;
    }

    static boolean canLand(ShipActions a,BlockPos floor) {
        return !targets(a,floor).isEmpty();
    }

    private static List<BlockPos> targets(ShipActions a,BlockPos floor) {
        if (!largeIsland(floor,a::endStoneAt)) return List.of();
        return patch(floor,a.stock.mineBlocks.get().intValue(),a::endStoneAt,a.mc.world::isAir);
    }

    static List<BlockPos> patch(BlockPos floor,int count,Predicate<BlockPos> stone,Predicate<BlockPos> air) {
        var seen = new HashSet<BlockPos>();
        var open = new ArrayList<BlockPos>();
        seen.add(floor);
        open.add(floor);
        for (int i=0; i<open.size(); i++) {
            for (var d : Direction.Type.HORIZONTAL) {
                var cell = open.get(i).offset(d);
                if (Math.abs(cell.getX()-floor.getX()) > 5 || Math.abs(cell.getZ()-floor.getZ()) > 5
                        || !seen.add(cell) || !exposed(cell,stone,air)) continue;
                open.add(cell);
                if (open.size() > count) {
                    open.removeFirst();
                    return open;
                }
            }
        }
        return List.of();
    }

    private static boolean exposed(BlockPos cell,Predicate<BlockPos> stone,Predicate<BlockPos> air) {
        return stone.test(cell) && air.test(cell.up()) && air.test(cell.up(2))
                && ShipActions.supportedArea(cell,stone);
    }

    // An off-centre player may be standing across two or four blocks.
    static boolean underfoot(BlockPos pos,Box body) {
        return body.minX < pos.getX()+1 && body.maxX > pos.getX()
                && body.minZ < pos.getZ()+1 && body.maxZ > pos.getZ();
    }

    static int capacity(IntFunction<ItemStack> inventory) {
        ItemStack stone = Items.END_STONE.getDefaultStack();
        int free = 0;
        for (int i=0; i<36; i++) {
            var s = inventory.apply(i);
            if (s.isEmpty()) free += stone.getMaxCount();
            else if (ItemStack.areItemsAndComponentsEqual(stone,s)) free += s.getMaxCount()-s.getCount();
        }
        return free;
    }

    private int stones() { return a.carried(s -> s.isOf(Items.END_STONE)); }

    private static boolean pick(ItemStack s) {
        return s.isIn(ItemTags.PICKAXES) && s.isSuitableFor(Blocks.END_STONE.getDefaultState())
                && (!s.isDamageable() || s.getDamage()+1 < s.getMaxDamage());
    }

    private boolean fail(String key) { problem = key; return true; }

    boolean tick(boolean combatBusy) {
        var player = mc.player;
        if (!a.stock.miningEnabled()) return true;
        // Yield before pathing, aiming or equipping. Keep any pending break and
        // pickup receipt so an interruption cannot count a block twice.
        if (combatBusy) {
            if (resumeDelay == 0) stop();
            resumeDelay = 3;
            return false;
        }
        // Give the hotbar restore at tick end time to settle between targets.
        if (resumeDelay > 0) {
            resumeDelay--;
            return false;
        }
        if (++stalled > 240) return fail("quarry_stalled");
        if (digging != null && a.confirmed(BlockState::isAir)) {
            // Only count a block after both the break and its inventory receipt.
            if (stones() > before) {
                a.stopWalking();
                candidates.remove(digging);
                digging = null;
                stalled = 0;
                return stones() >= goal;
            }
            if (!ShipActions.supportedArea(digging,a::endStoneAt)) return fail("quarry_stalled");
            a.walkInCabin(digging);
            return false;
        }
        if (!player.isOnGround()) return false;
        if (digging == null) {
            int needed = goal - stones();
            if (needed <= 0) return true;
            if (capacity(player.getInventory()::getStack) < needed) return fail("no_space");
            if (!chooseTarget()) return false;
        }
        if (mc.world.isAir(digging)) return false; // predicted break, pending server update
        if (!exposed(digging,a::endStoneAt,mc.world::isAir)) return fail("quarry_stalled");
        if (underfoot(digging,player.getBoundingBox()) || a.hit(digging) == null) {
            // A shove can move the player onto the selected block mid-swing.
            mc.interactionManager.cancelBlockBreaking();
            digging = null;
            return false;
        }
        if (player.getVelocity().horizontalLength() > .03) return false;
        if (a.find(ShipQuarry::pick) < 0) return fail("quarry_pickaxe");
        if (a.equipMatching(ShipQuarry::pick)) a.mine(digging);
        return false;
    }

    private boolean chooseTarget() {
        var player = mc.player;
        candidates.sort(java.util.Comparator.comparingDouble(p -> p.getSquaredDistance(player.getBlockPos())));
        for (var cell : candidates) {
            if (underfoot(cell,player.getBoundingBox()) || a.hit(cell) == null) continue;
            a.stopWalking();
            if (player.getVelocity().horizontalLength() > .03) return false;
            digging = cell;
            before = stones();
            a.watch(cell);
            return true;
        }
        // Move without allowing Baritone to excavate a shortcut or place scaffolding.
        for (var cell : candidates) for (var d : Direction.Type.HORIZONTAL) {
            var next = cell.offset(d);
            var feet = a.endStoneAt(next) ? next.up() : next;
            if (!feet.equals(player.getBlockPos()) && a.clearSpace(feet) && ShipActions.supportedArea(next,a::endStoneAt)) {
                a.walkInCabin(feet);
                return false;
            }
        }
        return false;
    }

    void stop() {
        a.stopWalking();
        if (digging != null && mc.player != null && mc.interactionManager != null)
            mc.interactionManager.cancelBlockBreaking();
    }
}
