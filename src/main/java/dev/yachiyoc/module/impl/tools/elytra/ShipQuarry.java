package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.platform.Chat;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/** Extract only the top layer at each site and keep the original pickup goal across moves. */
final class ShipQuarry {
    private static final int MAX_MOVES = 4;
    private static final int STALL_TICKS = 240;
    private final ShipActions a;
    private final MinecraftClient mc;
    private final List<BlockPos> sites = new ArrayList<>();
    private List<BlockPos> candidates;
    private final int goal;
    private int stalled, before, resumeDelay;
    private BlockPos currentSite, digging, walkingTo;
    private SiteSearch search;
    private double bestDistance;
    String problem;

    private ShipQuarry(ShipActions a,List<BlockPos> candidates) {
        this.a = a;
        mc = a.mc;
        currentSite = mc.player.getSteppingPos();
        sites.add(currentSite);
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
        var cells = available(floor,count,stone,air);
        return cells.size() == count ? cells : List.of();
    }

    // The landing requires a full batch. A replacement site can contribute part of the remainder.
    private static List<BlockPos> available(BlockPos floor,int count,Predicate<BlockPos> stone,Predicate<BlockPos> air) {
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
        open.removeFirst();
        return open;
    }

    private static boolean exposed(BlockPos cell,Predicate<BlockPos> stone,Predicate<BlockPos> air) {
        return stone.test(cell) && air.test(cell.up()) && air.test(cell.up(2))
                && ShipActions.supportedArea(cell,stone);
    }

    /** Walk the connected surface in batches, so a flat spot across the void cannot win. */
    static final class SiteSearch {
        private static final int RANGE = 160; // Same upper bound as the supply landing search.
        private final Vec3d origin;
        private final BlockPos start;
        private final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        private final HashSet<BlockPos> seen = new HashSet<>();
        private int bestRank = -1;
        private BlockPos best;

        SiteSearch(Vec3d origin,BlockPos start) {
            this.origin = origin;
            this.start = start;
            queue.add(start);
            seen.add(start);
        }

        boolean scan(List<BlockPos> sites,Predicate<BlockPos> stone,Predicate<BlockPos> air,Predicate<BlockPos> clearFeet) {
            for (int i=0; i<512 && !queue.isEmpty(); i++) {
                BlockPos floor = queue.remove();
                if (consider(floor,sites,stone,air)) return true;
                for (var dir : Direction.Type.HORIZONTAL) {
                    var next = floor.offset(dir);
                    if (seen.contains(next) || Math.abs(next.getX()-start.getX()) > RANGE
                            || Math.abs(next.getZ()-start.getZ()) > RANGE) continue;
                    // One-block steps, with headroom over the higher part of the step.
                    if (!clearFeet.test(next.up())) {
                        if (clearFeet.test(next.up(2)) && air.test(floor.up(3))) next = next.up();
                        else if (clearFeet.test(next) && air.test(next.up(2))) next = next.down();
                        else continue;
                    }
                    if (seen.add(next)) queue.add(next);
                }
            }
            return queue.isEmpty();
        }

        private boolean consider(BlockPos floor,List<BlockPos> sites,Predicate<BlockPos> stone,Predicate<BlockPos> air) {
            double dx = floor.getX()+.5-origin.x, dz = floor.getZ()+.5-origin.z;
            double distance = dx*dx+dz*dz;
            if (distance < 5*5) return false;
            // Even an uneven site in a farther band beats a flat site in a nearer one.
            int rank = distance >= 20*20 ? 4 : distance >= 10*10 ? 2 : 0;
            if (rank+1 <= bestRank || !stone.test(floor)) return false;
            for (var site : sites) {
                int x = site.getX()-floor.getX(), z = site.getZ()-floor.getZ();
                if (x*x+z*z < 5*5) return false;
            }
            if (openGround(floor,stone,air)) rank++;
            if (rank <= bestRank || !largeIsland(floor,stone) || !exposed(floor,stone,air)
                    || patch(floor,1,stone,air).isEmpty()) return false;
            bestRank = rank;
            best = floor;
            return rank == 5;
        }

        private static boolean openGround(BlockPos floor,Predicate<BlockPos> stone,Predicate<BlockPos> air) {
            for (var p : BlockPos.iterate(floor.add(-2,0,-2),floor.add(2,0,2))) {
                if (!stone.test(p) || !air.test(p.up()) || !air.test(p.up(2))) return false;
            }
            return true;
        }

        BlockPos result() { return best; }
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

    void retryAfterFailure() {
        stop();
        problem = null;
        digging = walkingTo = null;
        search = null;
        stalled = resumeDelay = 0;
        // Restart the search budget without increasing the original pickup goal.
        sites.clear();
        sites.add(currentSite);
        int needed = goal - stones();
        if (needed > 0 && candidates.isEmpty() && largeIsland(currentSite,a::endStoneAt))
            candidates = available(currentSite,needed,a::endStoneAt,mc.world::isAir);
    }

    BlockPos returnSite() {
        return returnSite(currentSite,a::clearSpace);
    }

    // A walking destination may still be unreachable. Return to the last site
    // we actually reached, adjusting for any changes to its surface.
    static BlockPos returnSite(BlockPos floor,Predicate<BlockPos> clearFeet) {
        BlockPos feet = floor.up();
        for (var p : BlockPos.iterateOutwards(feet,5,1,5))
            if (clearFeet.test(p)) return p.toImmutable();
        return feet; // Keep the known location while the island is out of view.
    }

    private boolean retry() {
        stop();
        digging = walkingTo = null;
        candidates.clear();
        stalled = 0;
        return stones() >= goal;
    }

    private boolean relocate(int needed) {
        var player = mc.player;
        if (walkingTo == null) {
            // Only count new destinations. Reissuing a path after combat costs no attempt.
            if (sites.size()-1 >= MAX_MOVES) return fail("quarry_stalled");
            if (!player.isOnGround() || player.getVelocity().horizontalLength() > .03) return false;
            if (search == null || !search.origin.equals(player.getEntityPos()))
                search = new SiteSearch(player.getEntityPos(),player.getSteppingPos());
            if (!search.scan(sites,a::endStoneAt,mc.world::isAir,a::clearSpace)) return false;
            walkingTo = search.result();
            search = null;
            if (walkingTo == null) return fail("quarry_no_site");
            sites.add(walkingTo);
            bestDistance = Double.POSITIVE_INFINITY;
            Chat.info(Text.translatable("elytra.yachiyoc.quarry_retry",sites.size()-1,MAX_MOVES,
                    walkingTo.getX(),walkingTo.getY()+1,walkingTo.getZ()));
        }
        if (player.isOnGround() && walkingTo.equals(player.getSteppingPos())) {
            a.stopWalking();
            // Recheck terrain and inventory after walking. A late pickup reduces the work here.
            if (!largeIsland(walkingTo,a::endStoneAt) || !exposed(walkingTo,a::endStoneAt,mc.world::isAir))
                return retry();
            currentSite = walkingTo;
            candidates = available(walkingTo,needed,a::endStoneAt,mc.world::isAir);
            walkingTo = null;
            stalled = 0;
            return false;
        }
        double distance = player.getBlockPos().getSquaredDistance(walkingTo.up());
        if (distance < bestDistance) {
            bestDistance = distance;
            stalled = 0;
        }
        if (++stalled > STALL_TICKS) return retry();
        a.walkInCabin(walkingTo.up());
        return false;
    }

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
        if (digging == null) {
            int needed = goal - stones();
            if (needed <= 0) return true;
            if (capacity(player.getInventory()::getStack) < needed) return fail("no_space");
            if (candidates.isEmpty()) return relocate(needed);
        }
        if (++stalled > STALL_TICKS) return retry();
        if (digging != null && a.confirmed(BlockState::isAir)) {
            // Only count a block after both the break and its inventory receipt.
            if (stones() > before) {
                a.stopWalking();
                candidates.remove(digging);
                digging = null;
                stalled = 0;
                return stones() >= goal;
            }
            if (!ShipActions.supportedArea(digging,a::endStoneAt)) return retry();
            a.walkInCabin(digging);
            return false;
        }
        if (!player.isOnGround()) return false;
        if (digging == null && !chooseTarget()) return false;
        if (mc.world.isAir(digging)) return false; // predicted break, pending server update
        if (!exposed(digging,a::endStoneAt,mc.world::isAir)) return retry();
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
