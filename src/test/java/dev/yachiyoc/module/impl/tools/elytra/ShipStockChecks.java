package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.command.CommandManager;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.component.type.FireworksComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtOps;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.text.Text;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static dev.yachiyoc.module.impl.tools.elytra.ShipService.Kind.*;

/** Runs under the same Fabric bootstrap and vanilla structure fixture as ShipPathfinderTest. */
final class ShipStockChecks {
    static void verify(Set<BlockPos> chests) {
        for (var rotation : BlockRotation.values()) {
            var bay = new BlockPos(6,5,7).rotate(rotation);
            var expected = chests.stream().map(p -> p.rotate(rotation)).collect(Collectors.toSet());
            assert Set.copyOf(ShipChests.positions(bay,rotation.rotate(Direction.SOUTH))).equals(expected);
        }
        var stock = new ShipStock();
        assert stock.validNames() && stock.miscName.get().equals("杂物盒");
        assert stock.chests.get() && stock.loot.count() == 1 && !stock.heads.get();
        assert stock.take(new ItemStack(Items.DIAMOND)) && !stock.take(new ItemStack(Items.EMERALD));
        assert !ShipStock.selectable(new ItemStack(Items.SHULKER_BOX));
        assert !ShipStock.selectable(new ItemStack(Items.ELYTRA));
        assert stock.batch(new ItemStack(Items.ENDER_PEARL)) == 16;
        assert stock.batch(new ItemStack(Items.DIAMOND_PICKAXE)) == 1;
        var draft = new ShipStock();
        draft.copyFrom(stock);
        draft.loot.toggle("minecraft:emerald");
        draft.threshold.set(12.0);
        draft.miscName.set("补给盒2");
        assert !draft.validNames() && !stock.take(new ItemStack(Items.EMERALD));
        assert stock.threshold.get() == 64 && stock.validNames();
        draft.takeRocket.set(23d);
        draft.minBlocks.set(4d);
        draft.mineBlocks.set(29d);
        draft.blocks.toggle("minecraft:obsidian");
        draft.miscName.reset();
        var copy = new ShipStock();
        copy.copyFrom(draft);
        assert copy.takeRocket.get() == 23 && copy.minRocket.get() == 32 && stock.takeRocket.get() == 64;
        assert copy.minBlocks.get() == 4 && copy.mineBlocks.get() == 29 && copy.blocks.contains("minecraft:obsidian");
        assert !stock.blocks.contains("minecraft:obsidian");
        assert copy.shortage(false,p -> 32) == null;
        assert copy.shortage(false,p -> 31).amount() == copy.takeRocket;
        var items = java.util.List.of(new ItemStack(Items.FIREWORK_ROCKET,32),new ItemStack(Items.GOLDEN_CARROT,9),
                new ItemStack(Items.BREAD,7),new ItemStack(Items.TOTEM_OF_UNDYING));
        java.util.function.ToIntFunction<Predicate<ItemStack>> count = p -> items.stream().filter(p).mapToInt(ItemStack::getCount).sum();
        assert copy.shortage(false,count) == null;
        assert copy.shortage(true,count).amount() == copy.takeXp;
        copy.minTotem.set(2d);
        assert copy.shortage(false,count).amount() == copy.takeTotem;
        copy.minFood.set(17d);
        assert copy.shortage(false,count).amount() == copy.takeFood;
        for (var item : net.minecraft.registry.Registries.ITEM) ShipStock.supportCandidate(item.getDefaultStack());
        assert copy.take(new ItemStack(Items.EMERALD)) && copy.batch(new ItemStack(Items.DIAMOND)) == 12;
        copy.chests.set(false);
        assert !copy.take(new ItemStack(Items.DIAMOND));
        checkPacking(stock);
        checkEquipment(stock);
        checkExchange(stock);
        checkBoxContents();
        checkCargoViaTags();
        checkSupplyViaTags();
        checkMiscViaTags();
        checkBoxDiagnostics();
        checkEnderPickup();
    }

    private static void checkBoxContents() {
        var stock = new ShipStock();
        var packed = DefaultedList.ofSize(27,ItemStack.EMPTY);
        packed.set(0,new ItemStack(Items.ELYTRA));
        var box = named("鞘翅盒子");
        box.remove(DataComponentTypes.CONTAINER);
        assert !stock.verifyContents.get() && ShipService.matchesContents(stock,box,packed);

        var draft = new ShipStock();
        draft.verifyContents.toggle();
        stock.copyFrom(draft);
        assert stock.verifyContents.get() && !ShipService.matchesContents(stock,box,packed);
        assert ShipService.matchesContents(stock,box,null) : "A resumed trip has no snapshot";
        box.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(packed));
        assert ShipService.matchesContents(stock,box,packed) : "A later inventory update can confirm the box";
        Collections.swap(packed,0,1);
        assert !ShipService.matchesContents(stock,box,packed) : "Strict mode checks slot positions";
        stock.verifyContents.reset();
        assert ShipService.matchesContents(stock,box,packed);
    }

    private static NbtComponent viaTags(int id,String component,int hash) {
        var hashes = new NbtCompound();
        hashes.putString("backup_tag","VB|Protocol1_21_5To1_21_4");
        hashes.putInt("id",id);
        hashes.putIntArray("removed",new int[0]);
        if (component != null) hashes.putInt(component,hash);
        var data = new NbtCompound();
        data.putBoolean("VV|custom_data",true);
        data.put("VV|original_hashes",hashes);
        return NbtComponent.of(data);
    }

    private static void checkCargoViaTags() {
        var stock = new ShipStock();
        stock.verifyContents.set(true);
        var packed = DefaultedList.ofSize(27,ItemStack.EMPTY);
        var after = DefaultedList.ofSize(27,ItemStack.EMPTY);
        for (int i=0;i<4;i++) {
            var wing = new ItemStack(Items.ELYTRA);
            wing.set(DataComponentTypes.CUSTOM_DATA,viaTags(809,i==0 ? "3" : null,-1726626450));
            packed.set(i,wing);
            after.set(i,new ItemStack(Items.ELYTRA));
        }
        var box = named("鞘翅盒子");
        box.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(after));
        assert ShipService.matchesContents(stock,box,packed);
        assert ShipService.sameContents(after,packed) : "Via tags can occur on either side";
        var raw = ShipBoxDebug.differences(packed,after,NbtOps.INSTANCE);
        assert raw.stream().filter(s -> s.contains("VV|custom_data") && s.contains("VV|original_hashes")).count() == 4 : raw;

        var wing = after.get(0);
        wing.setDamage(1);
        assert !ShipService.sameContents(packed,after);
        wing.setDamage(0);
        wing.set(DataComponentTypes.CUSTOM_NAME,Text.literal("Other"));
        assert !ShipService.sameContents(packed,after);
        wing.remove(DataComponentTypes.CUSTOM_NAME);
        after.set(0,ItemStack.EMPTY);
        assert !ShipService.sameContents(packed,after);
        after.set(0,wing);
        NbtComponent.set(DataComponentTypes.CUSTOM_DATA,packed.get(0),tag -> tag.putInt("owner",1));
        assert !ShipService.sameContents(packed,after) : "Preserve other custom data";
        NbtComponent.set(DataComponentTypes.CUSTOM_DATA,wing,tag -> tag.putInt("owner",1));
        assert ShipService.sameContents(packed,after);
        NbtComponent.set(DataComponentTypes.CUSTOM_DATA,wing,tag -> tag.putInt("VV|other",1));
        assert !ShipService.sameContents(packed,after) : "Only the two known keys are ignored";
    }

    private static void checkSupplyViaTags() {
        var stock = new ShipStock();
        stock.verifyContents.set(true);
        var packed = DefaultedList.ofSize(27,ItemStack.EMPTY);
        var after = DefaultedList.ofSize(27,ItemStack.EMPTY);
        var tags = viaTags(1174,"60",1830370249);
        for (int i=2;i<27;i++) {
            var rockets = new ItemStack(Items.FIREWORK_ROCKET,64);
            rockets.set(DataComponentTypes.FIREWORKS,new FireworksComponent(1,List.of()));
            after.set(i,rockets.copy());
            rockets.set(DataComponentTypes.CUSTOM_DATA,tags);
            packed.set(i,rockets);
        }
        var box = named("补给盒");
        box.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(after));
        assert ShipService.classify(stock,box) == SUPPLY;
        assert ShipService.matchesContents(stock,box,packed) : "25 stacks differing only in Via tags";
        assert !ItemStack.stacksEqual(packed,after) : "Comparison must preserve the original tags";
        var last = after.get(26);
        last.decrement(1);
        assert !ShipService.sameContents(packed,after) : "Missing rocket";
        last.increment(1);
        last.set(DataComponentTypes.FIREWORKS,new FireworksComponent(2,List.of()));
        assert !ShipService.sameContents(packed,after) : "Flight duration changed";
        last.set(DataComponentTypes.FIREWORKS,new FireworksComponent(1,List.of()));
        assert ShipService.sameContents(packed,after);
        NbtComponent.set(DataComponentTypes.CUSTOM_DATA,last,tag -> tag.putInt("owner",1));
        assert !ShipService.sameContents(packed,after) : "Other custom data still matters";
        box.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(after));
        assert !ShipService.matchesContents(stock,box,packed);
        stock.verifyContents.set(false);
        assert ShipService.matchesContents(stock,box,packed);
    }

    private static void checkMiscViaTags() {
        var stock = new ShipStock();
        var packed = DefaultedList.ofSize(27,ItemStack.EMPTY);
        var after = DefaultedList.ofSize(27,ItemStack.EMPTY);
        var gems = new ItemStack(Items.DIAMOND,3);
        after.set(0,gems.copy());
        NbtComponent.set(DataComponentTypes.CUSTOM_DATA,gems,tag -> tag.putBoolean("VV|custom_data",true));
        packed.set(0,gems);
        var box = named("杂物盒");
        box.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(after));
        assert ShipService.classify(stock,box) == MISC;
        stock.verifyContents.set(true);
        assert ShipService.matchesContents(stock,box,packed);
        Collections.swap(after,0,1);
        box.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(after));
        assert !ShipService.matchesContents(stock,box,packed) : "Moved loot";
        stock.verifyContents.reset();
        assert ShipService.matchesContents(stock,box,packed);
    }

    private static void checkBoxDiagnostics() {
        assert new CommandManager().suggestionsFor("debug",0).contains("auto_elytra");
        var before = DefaultedList.ofSize(27,ItemStack.EMPTY);
        before.set(0,new ItemStack(Items.ELYTRA));
        before.set(1,new ItemStack(Items.DIAMOND,3));
        var old = named("Wings");
        old.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(before));
        var after = ShipService.boxContents(old);
        assert ShipBoxDebug.differences(before,after,NbtOps.INSTANCE).isEmpty();
        after.get(0).setDamage(1);
        after.get(1).decrement(1);
        after.set(26,new ItemStack(Items.BREAD));
        for (var item : List.of(before.get(0),after.get(0))) {
            var tag = new NbtCompound();
            var nested = new NbtCompound();
            nested.putInt("test",item.getDamage()+3);
            tag.put("server",nested);
            item.set(DataComponentTypes.CUSTOM_DATA,NbtComponent.of(tag));
        }
        after.get(0).set(DataComponentTypes.CUSTOM_NAME,Text.literal("A\nB"));
        var lines = ShipBoxDebug.differences(before,after,NbtOps.INSTANCE);
        assert lines.contains("slot=1 component=minecraft:damage before=0 after=1") : lines;
        assert lines.contains("slot=1 component=minecraft:custom_data.server.test before=3 after=4") : lines;
        assert lines.stream().anyMatch(s -> s.contains("component=minecraft:custom_name before=<absent>")) : lines;
        assert lines.stream().noneMatch(s -> s.contains("\n"));
        assert lines.contains("slot=2 before=minecraft:diamond x3 after=minecraft:diamond x2") : lines;
        assert lines.contains("slot=27 before=empty after=minecraft:bread x1") : lines;
        assert before.get(0).getDamage() == 0 && before.get(1).getCount() == 3;
        var returned = named("Wings");
        returned.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(after));
        var existing = List.of(old,old.copy());
        var inventory = List.of(old.copy(),ItemStack.EMPTY,old.copy());
        assert ShipBoxDebug.addedSlot(existing,inventory,old.getItem(),"Wings") == -1;
        assert ShipBoxDebug.addedSlot(existing,List.of(old,old.copy(),returned),old.getItem(),"Wings") == 2;
        assert ShipBoxDebug.addedSlot(existing,List.of(returned,old,old.copy()),old.getItem(),"Wings") == 0;
    }

    private static void checkEnderPickup() {
        // The old trip placed one of 64. The player then put 11 away while disabled.
        var chest = new ShipService.EnderPickup();
        chest.beforeBreak(52,false);
        assert !chest.received(52);
        for (int tick=0; tick<80; tick++) assert !chest.expired(52,true,false);
        assert chest.received(53) : "One actual receipt is enough after an inventory change";
        chest.beforeBreak(80,false);
        assert !chest.received(80) && chest.received(81) : "An old lower total is not a receipt";
        chest.beforeBreak(0,true);
        assert chest.received(0) : "Creative breaks have no drop";

        var stale = new ShipService.EnderPickup();
        assert !stale.received(64);
        for (int tick=0; tick<80; tick++) assert !stale.expired(52,false,false);
        for (int tick=0; tick<39; tick++) assert !stale.expired(52,true,false);
        stale.resetWait(); // The chunk unloaded.
        for (int tick=0; tick<39; tick++) assert !stale.expired(52,true,false);
        assert stale.expired(52,true,false);

        var dropped = new ShipService.EnderPickup();
        for (int tick=0; tick<39; tick++) assert !dropped.expired(52,true,false);
        for (int tick=0; tick<80; tick++) assert !dropped.expired(52,true,true);
        assert !dropped.received(52) && dropped.received(53);
    }

    private static void checkPacking(ShipStock stock) {
        // Manually added diamonds must be enough even without a chest transfer or head pickup.
        var manual = new SimpleInventory(36);
        manual.setStack(0,new ItemStack(Items.DRAGON_HEAD,1));
        manual.setStack(1,new ItemStack(Items.DIAMOND,64));
        var copied = new ShipLoot(stock);
        assert !stock.heads.get() && copied.next(manual::getStack,s -> true) == 1;
        manual.getStack(1).decrement(1);
        assert copied.next(manual::getStack,s -> true) == -1;
        stock.heads.set(true);
        manual.getStack(0).setCount(64);
        assert copied.next(manual::getStack,s -> true) == 0;
        var loot = new ShipLoot(stock);
        var player = new PlayerInventory(null,new EntityEquipment());
        var box = new SimpleInventory(27);
        var shulker = new ShulkerBoxScreenHandler(1,player,box);
        player.setStack(0,new ItemStack(Items.DRAGON_HEAD,63));
        for (int count : new int[]{31,32}) {
            var chest = new SimpleInventory(27);
            chest.setStack(3,new ItemStack(Items.DIAMOND,count));
            chest.setStack(4,new ItemStack(Items.GOLD_INGOT,7));
            var h = GenericContainerScreenHandler.createGeneric9x3(2,player,chest);
            assert stock.take(chest.getStack(3)) && !stock.take(chest.getStack(4));
            assert ShipChests.space(h,chest.getStack(3));
            var receipt = ShipTransfer.start(h,3);
            assert receipt.confirmed(h) == 0;
            h.quickMove(null,3);
            assert receipt.confirmed(h) == count && chest.getStack(4).getCount() == 7;
            loot.received(receipt.source(),count);
        }
        assert player.count(Items.DIAMOND) == 63;
        assert ShipService.miscSlot(shulker,loot) < 0 : "Different types cannot share the threshold";
        player.setStack(2,new ItemStack(Items.DIAMOND,1));
        pack(shulker,loot);
        pack(shulker,loot);
        assert box.count(Items.DIAMOND) == 64 && box.count(Items.DRAGON_HEAD) == 0;
        assert ShipService.miscSlot(shulker,loot) < 0;
        player.getStack(0).increment(1);
        pack(shulker,loot);
        assert box.count(Items.DRAGON_HEAD) == 64 && box.count(Items.DIAMOND) == 64;
        for (int i=0; i<27; i++) box.setStack(i,new ItemStack(Items.DIAMOND,64));
        box.getStack(0).decrement(8);
        player.setStack(0,new ItemStack(Items.DIAMOND,64));
        pack(shulker,loot);
        assert player.count(Items.DIAMOND) == 56 && ShipService.miscSlot(shulker,loot) < 0;
        box.clear();
        pack(shulker,loot);
        assert box.count(Items.DIAMOND) == 56 : "A confirmed partial deposit must finish in the replacement box";
        stock.threshold.set(8.0);
        player.setStack(1,new ItemStack(Items.DRAGON_HEAD,7));
        assert ShipService.miscSlot(shulker,loot) < 0;
        player.getStack(1).increment(1);
        pack(shulker,loot);
        assert box.count(Items.DRAGON_HEAD) == 8;
        stock.threshold.reset();
        for (int i=0; i<35; i++) player.setStack(i,new ItemStack(Items.STONE,64));
        assert !ShipChests.space(shulker,new ItemStack(Items.DIAMOND));
        player.setStack(1,new ItemStack(Items.DIAMOND,55));
        assert ShipChests.space(shulker,new ItemStack(Items.DIAMOND,9));
    }

    private static void pack(ScreenHandler h,ShipLoot loot) {
        int slot = ShipService.miscSlot(h,loot);
        assert slot >= 27;
        var move = ShipTransfer.start(h,slot);
        h.quickMove(null,slot);
        int moved = move.confirmed(h);
        assert moved > 0;
        loot.packed(move.source(),moved);
    }

    private static void checkEquipment(ShipStock stock) {
        stock.loot.toggle("minecraft:diamond_pickaxe");
        var loot = new ShipLoot(stock);
        var inv = new SimpleInventory(36);
        inv.setStack(0,new ItemStack(Items.DIAMOND_PICKAXE));
        assert loot.next(inv::getStack,s -> true) < 0;
        var found = new ItemStack(Items.DIAMOND_PICKAXE);
        found.set(DataComponentTypes.CUSTOM_NAME,Text.literal("ship"));
        loot.received(found,1);
        inv.setStack(7,found);
        assert loot.next(inv::getStack,s -> true) == 7;
        loot.packed(found,1);
        assert loot.next(inv::getStack,s -> true) < 0;
    }

    private static ItemStack named(String name) {
        var s = new ItemStack(Items.PURPLE_SHULKER_BOX);
        s.set(DataComponentTypes.CUSTOM_NAME,Text.literal(name));
        return s;
    }

    private static void checkExchange(ShipStock stock) {
        var spare = named("杂物盒 02");
        var full = named("杂物盒 01");
        full.set(DataComponentTypes.CONTAINER,ContainerComponent.fromStacks(
                Collections.nCopies(27,new ItemStack(Items.DIAMOND,64))));
        assert ShipService.classify(stock,spare) == MISC;
        assert ShipService.classify(stock,named("杂物盒 补给盒")) == null;
        assert ShipService.classify(stock,named("补给盒")) == SUPPLY;
        assert ShipService.classify(stock,new ItemStack(Items.SHULKER_BOX)) == CARGO;
        Predicate<ItemStack> outgoing = s -> ShipService.classify(stock,s) == MISC && !ShipService.room(s);
        Predicate<ItemStack> incoming = s -> ShipService.classify(stock,s) == MISC && ShipService.room(s);
        var player = new PlayerInventory(null,new EntityEquipment());
        var ender = new SimpleInventory(27);
        var h = GenericContainerScreenHandler.createGeneric9x3(3,player,ender);
        ender.setStack(0,named("鞘翅盒子"));
        assert "no_misc".equals(ShipService.exchange(h,0,MISC,null,outgoing,incoming).problem());
        ender.setStack(6,spare.copy());
        assert ShipService.exchange(h,0,MISC,null,outgoing,incoming).slot() == 6;
        player.setStack(0,full.copy());
        var deposit = ShipService.exchange(h,0,MISC,null,outgoing,incoming);
        assert deposit.slot() == 54 && deposit.swapButton() < 0;
        h.quickMove(null,deposit.slot());
        var take = ShipService.exchange(h,0,MISC,null,outgoing,incoming);
        assert take.slot() == 6;
        h.quickMove(null,take.slot());
        assert ShipService.exchange(h,0,MISC,null,outgoing,incoming).slot() < 0;
        player.clear();
        for (int i=0; i<27; i++) ender.setStack(i,new ItemStack(Items.STONE,64));
        ender.setStack(6,spare);
        player.setStack(2,full);
        var swap = ShipService.exchange(h,0,MISC,null,outgoing,incoming);
        assert swap.slot() == 6 && swap.swapButton() == 2 : swap;
        player.setStack(2,named("补给盒"));
        ender.setStack(5,new ItemStack(Items.FIREWORK_ROCKET,64));
        var loose = ShipService.exchange(h,0,SUPPLY,s -> s.isOf(Items.FIREWORK_ROCKET),
                s -> ShipService.classify(stock,s) == SUPPLY,s -> false);
        assert loose.slot() == 5 && loose.swapButton() < 0 : loose;
    }
}
