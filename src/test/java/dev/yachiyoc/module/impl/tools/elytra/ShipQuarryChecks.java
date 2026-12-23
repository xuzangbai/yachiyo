package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;

/** Runs with the Fabric bootstrap in ShipPathfinderTest. */
final class ShipQuarryChecks {
    static void verify() {
        var stock = new ShipStock();
        var actions = new ShipActions(null,stock);
        assert stock.minBlocks.get() == 5 && stock.mineBlocks.get() == 20;
        assert stock.blocks.count() == 7;
        assert stock.needsBlocks(p -> 4) && !stock.needsBlocks(p -> 5);
        var mixed = List.of(new ItemStack(Items.DIRT,2),new ItemStack(Items.STONE,3),new ItemStack(Items.SAND,64));
        assert !stock.needsBlocks(p -> mixed.stream().filter(p).mapToInt(ItemStack::getCount).sum());
        stock.minBlocks.set(6d);
        assert stock.needsBlocks(p -> mixed.stream().filter(p).mapToInt(ItemStack::getCount).sum());
        assert actions.supportBlock(new ItemStack(Items.END_STONE)) == Blocks.END_STONE;
        stock.blocks.toggle("minecraft:end_stone");
        assert actions.supportBlock(new ItemStack(Items.END_STONE)) == null;
        assert !actions.needsBlocks() : "No auto-mining if the user excluded end stone";
        stock.blocks.toggle("minecraft:obsidian");
        assert actions.supportBlock(new ItemStack(Items.OBSIDIAN)) == Blocks.OBSIDIAN;
        for (var bad : new net.minecraft.item.Item[]{Items.SAND,Items.SHULKER_BOX,Items.CHEST,Items.MAGMA_BLOCK,Items.STONE_SLAB})
            assert !ShipStock.supportCandidate(new ItemStack(bad));
        stock.blocks.reset();
        stock.minBlocks.set(0d);
        assert !actions.needsBlocks();

        BlockPos origin = new BlockPos(0,70,0);
        Predicate<BlockPos> island = p -> p.getY() <= 70 && p.getY() >= 65;
        Predicate<BlockPos> air = p -> p.getY() > 70;
        assert ShipQuarry.largeIsland(origin,island);
        assert !ShipQuarry.largeIsland(origin,p -> island.test(p) && Math.abs(p.getX()) <= 6 && Math.abs(p.getZ()) <= 6);
        assert !ShipQuarry.largeIsland(origin,p -> island.test(p) && p.getX() <= 8) : "Island edge accepted";
        assert !ShipQuarry.largeIsland(origin,p -> p.getY() == 70) : "Thin platform accepted";
        assert !ShipQuarry.largeIsland(origin,p -> island.test(p) && !p.equals(origin)) : "Ship floor accepted";

        for (int count : new int[]{1,20,64}) {
            var cells = ShipQuarry.patch(origin,count,island,air);
            assert cells.size() == count;
            var connected = new HashSet<BlockPos>();
            connected.add(origin);
            for (var cell : cells) {
                assert cell.getY() == origin.getY() : "Would dig a second layer";
                assert connected.stream().anyMatch(p -> p.getManhattanDistance(cell) == 1);
                assert connected.add(cell) : "Would mine a duplicate or the landing block";
            }
        }
        var hole = origin.east().down();
        var safe = ShipQuarry.patch(origin,20,p -> island.test(p) && !p.equals(hole),air);
        assert safe.size() == 20 && safe.stream().allMatch(p -> ShipActions.supportedArea(p,q -> !q.equals(hole)));
        assert ShipQuarry.patch(origin,20,island,p -> air.test(p) && Math.abs(p.getX()) <= 1 && Math.abs(p.getZ()) <= 1)
                .isEmpty() : "Not enough reachable surface blocks";
        var feet = new Box(.68,71,.25,1.28,72.8,.85);
        assert ShipQuarry.underfoot(origin,feet) && ShipQuarry.underfoot(origin.east(),feet);
        assert !ShipQuarry.underfoot(origin.south(),feet);
        checkReplacementSites(origin,air);
        assert ShipQuarry.returnSite(origin,p -> air.test(p) && island.test(p.down())).equals(origin.up());
        var nearby = origin.east(2).up();
        assert ShipQuarry.returnSite(origin,nearby::equals).equals(nearby) : "Return to a clear cell if the site changed";
        assert ShipQuarry.returnSite(origin,p -> false).equals(origin.up()) : "Keep the target outside render distance";

        var inventory = new SimpleInventory(36);
        for (int i=0; i<36; i++) inventory.setStack(i,new ItemStack(Items.DIRT,64));
        assert ShipQuarry.capacity(inventory::getStack) == 0;
        inventory.setStack(8,new ItemStack(Items.END_STONE,44));
        assert ShipQuarry.capacity(inventory::getStack) == 20;
        inventory.getStack(8).set(DataComponentTypes.CUSTOM_NAME,Text.literal("named"));
        inventory.setStack(2,ItemStack.EMPTY);
        assert ShipQuarry.capacity(inventory::getStack) == 64;
    }

    // Leave a 12-block island margin around the rectangle of possible mining sites.
    private static Predicate<BlockPos> ground(int east,int south) {
        return p -> p.getY() <= 70 && p.getY() >= 65 && p.getX() >= -12 && p.getX() <= east+12
                && p.getZ() >= -12 && p.getZ() <= south+12;
    }

    private static BlockPos replacement(Vec3d feet,List<BlockPos> tried,Predicate<BlockPos> stone,Predicate<BlockPos> air) {
        var search = new ShipQuarry.SiteSearch(feet,BlockPos.ofFloored(feet).down());
        Predicate<BlockPos> clear = p -> stone.test(p.down()) && air.test(p) && air.test(p.up());
        for (int tick=0; tick<20; tick++) {
            if (search.scan(tried,stone,air,clear)) return search.result();
        }
        throw new AssertionError("Replacement search did not finish");
    }

    private static void checkReplacementSites(BlockPos origin,Predicate<BlockPos> air) {
        Vec3d feet = origin.up().toBottomCenterPos();
        var tried = List.of(origin);
        assert replacement(feet,tried,ground(20,0),air).equals(origin.east(20));
        assert replacement(feet,tried,ground(19,0),air).equals(origin.east(10));
        assert replacement(feet,tried,ground(9,0),air).equals(origin.east(5));
        assert replacement(feet,tried,ground(4,0),air) == null;
        assert replacement(feet,tried,ground(16,12),air).equals(origin.add(16,0,12)) : "Diagonal distance";
        assert replacement(feet.add(.4,0,0),tried,ground(20,0),air).equals(origin.east(11))
                : "Use player position, not the center of the block underfoot";

        // An obstruction two blocks up on a corner spoils the first 5x5 pad only.
        var corner = origin.add(18,2,2);
        Predicate<BlockPos> obstructed = p -> air.test(p) && !corner.equals(p);
        assert replacement(feet,tried,ground(21,0),obstructed).equals(origin.east(21));
        assert replacement(feet,tried,ground(20,0),obstructed).equals(origin.east(20))
                : "A usable 20-block site outranks a closer flat one";
        assert replacement(feet,tried,ground(21,0),p -> air.test(p) && p.getX()!=14).equals(origin.east(10))
                : "Do not plan through a wall";
        var flat = ground(20,0);
        var unsupported = origin.east(20).down();
        assert replacement(feet,tried,p -> flat.test(p) && !p.equals(unsupported),air).equals(origin.east(10))
                : "A hollow floor cannot be a replacement site";
        for (int step : new int[]{-1,1}) {
            Predicate<BlockPos> slope = p -> flat.test(p.getX() < 12 ? p : p.up(-step));
            Predicate<BlockPos> sky = p -> p.getY() > (p.getX() < 12 ? 70 : 70+step);
            assert replacement(feet,tried,slope,sky).equals(origin.east(20).up(step))
                    : "The search must handle a one-block change in elevation";
        }
        assert replacement(feet.add(20,0,0),List.of(origin,origin.east(20)),ground(40,0),air)
                .equals(origin.east(40)) : "Do not walk back to the first failed site";
    }
}
