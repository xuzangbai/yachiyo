package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

import java.util.HashSet;
import java.util.function.Predicate;

/** Runs with the Fabric bootstrap in ShipPathfinderTest. */
final class ShipQuarryChecks {
    static void verify() {
        var stock = new ShipStock();
        var actions = new ShipActions(null,stock);
        assert stock.minBlocks.get() == 5 && stock.mineBlocks.get() == 20;
        assert stock.blocks.count() == 7;
        assert stock.needsBlocks(p -> 4) && !stock.needsBlocks(p -> 5);
        var mixed = java.util.List.of(new ItemStack(Items.DIRT,2),new ItemStack(Items.STONE,3),new ItemStack(Items.SAND,64));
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

        var inventory = new SimpleInventory(36);
        for (int i=0; i<36; i++) inventory.setStack(i,new ItemStack(Items.DIRT,64));
        assert ShipQuarry.capacity(inventory::getStack) == 0;
        inventory.setStack(8,new ItemStack(Items.END_STONE,44));
        assert ShipQuarry.capacity(inventory::getStack) == 20;
        inventory.getStack(8).set(DataComponentTypes.CUSTOM_NAME,Text.literal("named"));
        inventory.setStack(2,ItemStack.EMPTY);
        assert ShipQuarry.capacity(inventory::getStack) == 64;
    }
}
