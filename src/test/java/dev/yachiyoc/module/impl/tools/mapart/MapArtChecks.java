package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.module.setting.BoolSetting;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static dev.yachiyoc.module.impl.tools.mapart.MapSheet.*;

public final class MapArtChecks {
    private MapArtChecks() {}

    public static void verify() {
        assert align(-193) == -320 && align(-192) == -192 && align(-65) == -192;
        assert align(-64) == -64 && align(63) == -64 && align(64) == 64;
        var anchor = origin(new BlockPos(64, 73, -65), -1);
        assert anchor.equals(new BlockPos(64, 72, -192));
        var visited = new BitSet();
        for (int c = 0; c < 64; c++) for (int k = 0; k < 256; k++) {
            int i = cell(c, k);
            assert !visited.get(i) && chunk(i) == c && index(anchor, pos(anchor, i)) == i;
            visited.set(i);
        }
        assert visited.cardinality() == AREA && index(anchor, anchor.up()) == -1;
        assert index(anchor, anchor.add(0, 0, 128)) == -1;
        assert index(anchor, anchor.west()) == -1;
        try {
            Path temp = Files.createTempDirectory("map-art-test");
            var a = temp.resolve("map_2_0.litematic");
            var b = temp.resolve("map_10_0.litematic");
            var sample = sample();
            NbtIo.writeCompressed(sample, a);
            NbtIo.writeCompressed(sample, b);
            var queue = MapSheet.load(temp, "");
            assert queue.size() == 2 && queue.getFirst().name().equals("map_2_0");
            assert MapSheet.load(temp, "map_10_0, map_2_0.litematic").getFirst().name().equals("map_10_0");
            library(temp, a, b);
            var sheet = queue.getFirst();
            assert sheet.total() == AREA;
            for (int i = 0; i < AREA; i++) {
                assert sheet.blocks()[i] == (i % 3 == 0 ? Blocks.WHITE_CARPET : Blocks.BLUE_CARPET) : i;
            }
            var region = sample.getCompoundOrEmpty("Regions").getCompoundOrEmpty("map");
            region.putLongArray("BlockStates", new long[]{-1});
            try {
                decode("broken", sample);
                throw new AssertionError("Truncated state array");
            } catch (IOException expected) {}
            walking();
            passes(queue.getFirst(), anchor);
            stock(queue.getFirst(), anchor);
            surplusStock();
            carpetIds();
            finishingStock();
            supplies(anchor);
            shortages();
            timing();
            team(temp, queue, anchor);
            resume(temp, queue, anchor);
            Files.delete(a);
            Files.delete(b);
            Files.delete(temp);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void finishingStock() {
        var items = new ItemStack[41];
        Arrays.fill(items, new ItemStack(Items.STONE));
        items[0] = new ItemStack(Items.FILLED_MAP);
        items[1] = new ItemStack(Items.MOSS_CARPET);
        items[40] = new ItemStack(Items.RED_CARPET); // Offhand
        assert MapStock.finishDiscardSlot(Items.MAP, i -> items[i], true) == -1;
        items[3] = new ItemStack(Items.BLUE_CARPET, 6);
        items[20] = new ItemStack(Items.WHITE_CARPET, 64);
        items[35] = new ItemStack(Items.BLACK_CARPET, 2);
        assert MapStock.finishDiscardSlot(Items.ANVIL, i -> items[i], true) == -1;
        var supplies = List.of(Items.MAP, Items.GLASS_PANE, Items.EXPERIENCE_BOTTLE);
        int[] expected = {35, 3, 20};
        for (int n = 0; n < supplies.size(); n++) {
            var supply = supplies.get(n);
            assert MapStock.finishDiscardSlot(supply, i -> items[i], false) == -1;
            int slot = MapStock.finishDiscardSlot(supply, i -> items[i], true);
            assert slot == expected[n];
            items[slot] = ItemStack.EMPTY;
            assert MapStock.finishDiscardSlot(supply, i -> items[i], true) == -1;
            items[slot] = new ItemStack(supply);
        }
        assert MapStock.finishDiscardSlot(Items.MAP, i -> items[i], true) == -1;
    }

    private static void library(Path root, Path a, Path b) throws IOException {
        var base = Files.createDirectory(root.resolve("schematics"));
        var old = Files.createDirectories(base.resolve("lotus/map"));
        Files.copy(a, old.resolve(a.getFileName()));
        Files.copy(b, old.resolve(b.getFileName()));
        Files.writeString(old.resolve("note.txt"), "ignored");
        Path folder = MapLibrary.resolve(base, "lotus\\map");
        assert folder.equals(base.resolve("map"));
        assert MapLibrary.resolve(base, "custom").equals(base.resolve("custom"));
        assert MapLibrary.resolve(base, root.toString()).equals(root);
        var gallery = MapLibrary.scan(base, folder, "");
        assert gallery.automatic() && gallery.queue.equals(List.of("map_2_0", "map_10_0"));
        assert gallery.entries.get("map_2_0").palette().length == 2;
        assert !Files.exists(folder.resolve("note.txt")) && Files.exists(old.resolve(a.getFileName()));
        gallery.move(0, 1);
        assert !gallery.automatic() && MapSheet.load(folder, gallery.selection()).getFirst().name().equals("map_10_0");
        gallery.clear();
        assert !gallery.canSave() && MapSheet.order(gallery.selection()).isEmpty();
        gallery.toggle("map_10_0");
        assert gallery.canSave() && gallery.queue.size() == 1;
        var saved = gallery.selection();
        Files.writeString(folder.resolve(b.getFileName()), "broken");
        Files.copy(a, folder.resolve("图,1.litematic"));
        var changed = MapLibrary.scan(base, folder, saved);
        assert !changed.canSave() && !changed.available("map_10_0");
        changed.remove(0);
        changed.toggle("图,1");
        assert MapSheet.load(folder, changed.selection()).getFirst().name().equals("图,1");
        changed.all();
        assert !changed.automatic() && changed.queue.equals(List.of("map_2_0", "图,1"));
        assert MapSheet.load(folder, changed.selection()).size() == 2;
        Files.delete(folder.resolve(a.getFileName()));
        assert !MapLibrary.scan(base, folder, "").available("map_2_0");
        Files.delete(folder.resolve(b.getFileName()));
        Files.delete(folder.resolve("图,1.litematic"));
        Files.delete(folder);
        Files.delete(old.resolve("note.txt"));
        Files.delete(old.resolve(a.getFileName()));
        Files.delete(old.resolve(b.getFileName()));
        Files.delete(old);
        Files.delete(old.getParent());
        Files.delete(base);
    }

    private static void walking() {
        var job = new MapArt();
        var options = new HashMap<String, BoolSetting>();
        for (var setting : job.settings()) if (setting instanceof BoolSetting flag) options.put(flag.id(), flag);
        assert options.get("resume").get() && options.get("cooperate").get();
        var walk = options.get("walk");
        var turn = options.get("walk_turn");
        var sprint = options.get("sprint");
        assert walk.get() && turn.isVisible() && !turn.get() && !sprint.isVisible() && !sprint.get();
        turn.set(true);
        assert sprint.isVisible() && !sprint.get();
        sprint.set(true);
        walk.set(false);
        assert !turn.isVisible() && !sprint.isVisible();
        walk.set(true);
        turn.set(false);
        assert !sprint.isVisible();
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            if (x != 0 || z != 0) assert MapWalk.directions(x, z, MapWalk.heading(x, z)) == 1;
        }
    }

    private static void passes(MapSheet sheet, BlockPos anchor) {
        assert MapRoute.width(4.5, 1.70, 0) == 9;
        assert MapRoute.width(4.5, 1.70, 7) == 7;
        assert MapRoute.width(3.5, 1.70, 9) == 6;
        assert MapRoute.width(1, 1.70, 0) == 1;
        var progress = new MapProgress(sheet, anchor, 9);
        for (int i = 0; i < AREA; i++) progress.update(i, MapProgress.MISSING);
        var taken = new BitSet();
        assert progress.lanes() == 15;
        progress.resize(1);
        taken.set(127);
        assert progress.nextLane(127, taken, true) == 126;
        assert progress.nextLane(62, taken, false) == 63;
        taken.clear();
        for (int width = 1; width <= 10; width++) {
            progress.resize(width);
            for (int i = 0; i < AREA; i++) {
                int lane = progress.lane(i);
                assert i >= progress.first(lane) && i < progress.first(lane + 1);
                assert progress.row(lane + 1) - progress.row(lane) <= width;
            }
        }
        progress.resize(9);
        int previous = -1;
        for (int lane = progress.lanes() - 1; lane >= 0; lane--) {
            assert progress.nextLane(previous, taken, true) == lane;
            boolean east = lane % 2 == 0;
            var route = new MapRoute(progress, lane, 4.5, 1.70, anchor.getX() + (east ? 0 : SIDE), true);
            assert route.east == east;
            var behind = anchor.add(east ? 62 : 65, 0, progress.row(lane));
            var ahead = anchor.add(east ? 65 : 62, 0, progress.row(lane));
            double player = anchor.getX() + 64;
            assert route.priority(behind, player, true) < route.priority(ahead, player, false);
            assert route.priority(behind, player, true) > route.priority(behind.add(east ? 1 : -1, 0, 0), player, false);
            int size = progress.first(lane + 1) - progress.first(lane);
            assert progress.targets(lane) == size;
            assert route.demand(true).values().stream().mapToInt(Integer::intValue).sum() == size;
            double last = east ? -Double.MAX_VALUE : Double.MAX_VALUE;
            for (int k = 0; k < size; k++) {
                route.update(true);
                assert progress.lane(route.first) == lane;
                assert east ? route.target.x >= last : route.target.x <= last;
                last = route.target.x;
                assert route.target.add(0, 1.70, 0).distanceTo(pos(anchor, route.first).toBottomCenterPos()) <= 4.500001;
                progress.update(route.first, MapProgress.RIGHT);
            }
            route.update(true);
            assert progress.finished(lane) && route.target == null;
            previous = lane;
        }
        assert progress.done == AREA && progress.nextLane(previous, taken, true) < 0;
        progress.resize(8);
        for (int lane : new int[]{15, 11, 10, 9}) progress.update(progress.first(lane), MapProgress.MISSING);
        assert progress.nextLane(-1, taken, true) == 15;
        assert progress.nextLane(-1, taken, false) == 9;
        taken.set(15);
        assert progress.nextLane(-1, taken, true) == 10;
        assert progress.nextLane(15, taken, true) == 11;
        taken.set(10);
        assert progress.nextLane(11, taken, true) == 9;
        var sparse = new MapRoute(progress, 15, 4.5, 1.7, anchor.getX(), true);
        sparse.update(true);
        assert sparse.first == progress.first(15);
        progress.update(sparse.first, MapProgress.RIGHT);
        sparse.update(true);
        assert sparse.target == null;
        progress.update(0, MapProgress.WRONG);
        progress.update(1, MapProgress.BLOCKED);
        var narrow = new MapRoute(progress, 0, 4.5, 1.7, anchor.getX(), true);
        assert narrow.demand(false).isEmpty();
        assert narrow.demand(true).values().stream().mapToInt(Integer::intValue).sum() == 1;
        narrow.update(false);
        assert narrow.first < 0 && narrow.blocked >= 0;
        assert MapWalk.directions(0, 1, 0) == 1 && MapWalk.directions(1, 0, 0) == 4;
        assert MapWalk.directions(0, 1, 90) == 4 && MapWalk.directions(1, 0, 90) == 2;
    }

    private static void stock(MapSheet sheet, BlockPos anchor) {
        var p = new MapProgress(sheet, anchor, 9);
        var route = new MapRoute(p, 0, 4.5, 1.7, anchor.getX() + SIDE, true);
        assert route.demand(true).values().stream().allMatch(n -> n == 0) && route.exploring();
        p.update(0, MapProgress.MISSING);
        assert route.demand(true).get(Items.WHITE_CARPET) == 1 && !route.exploring();
        assert route.demand(true).get(Items.BLUE_CARPET) == 0;
        // One confirmed white and 64 unseen whites need both stacks, but no trip to the blue chest.
        for (int i = 193; i < p.first(1); i++) p.update(i, MapProgress.RIGHT);
        var unseen = new ItemStack[36];
        Arrays.fill(unseen, ItemStack.EMPTY);
        unseen[0] = new ItemStack(Items.WHITE_CARPET, 64);
        unseen[1] = new ItemStack(Items.WHITE_CARPET, 64);
        var keep = new MapStock(route.toKeep(true), i -> unseen[i], true);
        route.visitMaterials(keep::reserve);
        assert keep.discardSlot() == -1 && keep.target(Items.BLUE_CARPET, 0) == 0;
        assert route.demand(true).get(Items.WHITE_CARPET) == 1;
        p.update(3, MapProgress.RIGHT);
        assert new MapStock(route.toKeep(true), i -> unseen[i], true).discardSlot() >= 0;
        for (int i = 0; i < p.first(1); i++) p.update(i, MapProgress.MISSING);
        var demand = route.demand(true);
        var first = route.firstItem();
        var second = first == Items.BLUE_CARPET ? Items.WHITE_CARPET : Items.BLUE_CARPET;
        var items = new ItemStack[36];
        Arrays.fill(items, new ItemStack(Items.STONE, 64));
        items[1] = new ItemStack(Items.PINK_WOOL);
        items[6] = new ItemStack(Items.RED_CARPET, 13);
        items[32] = new ItemStack(Items.ORANGE_CARPET, 3);
        NbtComponent.set(DataComponentTypes.CUSTOM_DATA, items[32], tag -> tag.putInt("server", 1));
        var full = new MapStock(demand, i -> items[i], false);
        route.visitMaterials(full::reserve);
        assert full.discardSlot() == -1 && full.limited() && full.target(first, 32) == 0;
        var partial = new MapStock(demand, i -> items[i], true);
        route.visitMaterials(partial::reserve);
        assert partial.discardSlot() == 32 && partial.limited();
        assert partial.target(first, 256) == 64 && partial.target(second, 0) == 64;
        items[32] = new ItemStack(second, 64);
        items[6] = ItemStack.EMPTY;
        var available = new MapStock(demand, i -> items[i], true);
        route.visitMaterials(available::reserve);
        assert available.discardSlot() == -1 && available.target(first, 32) == 64;
        assert available.target(second, 32) == 0;
        assert route.selectAvailable(available::has) && route.firstItem() == second;
        assert route.demand(true).equals(demand) && demand.size() == 2;
        items[6] = new ItemStack(first, 62);
        var small = new MapStock(Map.of(first, 63, second, 64), i -> items[i], true);
        for (int i = 0; i < 63; i++) small.reserve(first);
        assert small.has(first) && small.has(first, 62) && !small.has(first, 63);
        assert !small.limited() && small.target(first, 32) == 64 && small.discardSlot() == -1;
        var one = new MapStock(Map.of(first, 65, second, 64), i -> items[i], true);
        for (int i = 0; i < 65; i++) one.reserve(first);
        assert one.limited() && one.target(first, 32) == 64;
        Arrays.fill(items, ItemStack.EMPTY);
        var all = new MapStock(demand, i -> items[i], true);
        route.visitMaterials(all::reserve);
        assert !all.limited() && all.target(first, 32) == demand.get(first) + 32;
        Arrays.fill(items, new ItemStack(Items.STONE));
        items[2] = new ItemStack(first, 64);
        items[3] = new ItemStack(first, 32);
        items[9] = new ItemStack(Items.RED_CARPET);
        items[23] = new ItemStack(second, 64);
        var move = MapStock.prepare(demand, i -> items[i]);
        assert move.source() == 23 && move.hotbar() == 3;
        items[3] = items[23];
        assert MapStock.prepare(demand, i -> items[i]) == null;
        items[3] = new ItemStack(Items.PINK_CARPET);
        items[3].set(DataComponentTypes.CUSTOM_NAME, Text.literal("spare"));
        assert MapStock.prepare(demand, i -> items[i]).hotbar() == 3;
        items[8] = ItemStack.EMPTY;
        assert MapStock.prepare(demand, i -> items[i]).hotbar() == 8;
    }

    private static void surplusStock() {
        var red = Items.RED_CARPET;
        var blue = Items.BLUE_CARPET;
        var white = Items.WHITE_CARPET;
        var black = Items.BLACK_CARPET;
        var need = Map.of(red, 1, blue, 10, white, 128, black, 64);
        var items = new ItemStack[36];
        Arrays.fill(items, new ItemStack(Items.STONE));
        for (int i = 0; i < 3; i++) items[i] = new ItemStack(red, 64);
        items[3] = new ItemStack(blue, 64);
        items[4] = new ItemStack(blue, 64);
        var disabled = new MapStock(need, i -> items[i], false);
        assert !disabled.space() && disabled.discardSlot() == -1;

        // Replan after each whole-stack throw, just as we do at the chest.
        for (var next : List.of(white, white, black)) {
            var stock = new MapStock(need, i -> items[i], true);
            for (int i = 0; i < 128; i++) stock.reserve(white);
            for (int i = 0; i < 64; i++) stock.reserve(black);
            stock.reserve(red);
            for (int i = 0; i < 10; i++) stock.reserve(blue);
            assert !stock.limited() : "Three surplus stacks should cover both missing colours";
            assert stock.target(white, 32) == (next == white ? 128 : 0);
            assert stock.target(black, 32) == 64;
            int slot = stock.discardSlot();
            assert slot >= 0 && (items[slot].isOf(red) || items[slot].isOf(blue));
            items[slot] = new ItemStack(next, 64);
        }
        var filled = new MapStock(need, i -> items[i], true);
        assert !filled.space() && filled.discardSlot() == -1 && filled.has(red) && filled.has(blue);

        // Either small stack fits the surplus on its own, but discarding both would leave only 64.
        items[0] = new ItemStack(red, 5);
        items[1] = new ItemStack(red, 3);
        items[1].set(DataComponentTypes.CUSTOM_NAME, Text.literal("spare"));
        items[2] = new ItemStack(red, 64);
        items[3] = new ItemStack(Items.STONE);
        items[4] = new ItemStack(Items.STONE);
        var partial = new MapStock(Map.of(red, 65, white, 128), i -> items[i], true);
        for (int i = 0; i < 128; i++) partial.reserve(white);
        assert partial.discardSlot() == 1 && partial.limited() && partial.target(white, 32) == 64;
        items[1] = new ItemStack(white, 64);
        assert new MapStock(Map.of(red, 65, white, 128), i -> items[i], true).discardSlot() == -1;
    }

    private static void carpetIds() {
        var items = new ItemStack[41];
        Arrays.fill(items, new ItemStack(Items.STONE));
        items[0] = new ItemStack(Items.MOSS_CARPET);
        items[1] = new ItemStack(Items.PALE_MOSS_CARPET);
        items[2] = new ItemStack(Items.WHITE_WOOL);
        items[2].set(DataComponentTypes.CUSTOM_NAME, Text.literal("minecraft:white_carpet"));
        items[40] = new ItemStack(Items.RED_CARPET); // Offhand
        assert !new MapStock(Map.of(), i -> items[i], true).space();

        for (var dye : DyeColor.values()) {
            var carpet = Registries.ITEM.get(Identifier.ofVanilla(dye.asString() + "_carpet"));
            var missing = carpet == Items.WHITE_CARPET ? Items.BLACK_CARPET : Items.WHITE_CARPET;
            var need = Map.of(missing, 64);
            items[9] = new ItemStack(carpet, 3);
            items[9].set(DataComponentTypes.CUSTOM_NAME, Text.literal("renamed"));
            NbtComponent.set(DataComponentTypes.CUSTOM_DATA, items[9], tag -> {
                tag.putBoolean("VV|custom_data", true);
                tag.putString("server", "arbitrary");
            });
            var original = items[9].copy();
            var stock = new MapStock(need, i -> items[i], true);
            for (int i = 0; i < 64; i++) stock.reserve(missing);
            assert stock.discardSlot() == 9 && stock.target(missing, 32) == 64 && !stock.limited() : dye;
            assert !new MapStock(need, i -> items[i], false).space();
            assert !new MapStock(Map.of(carpet, 1), i -> items[i], true).space();

            // One colour can span stacks with different components. Keep the required total.
            items[10] = new ItemStack(carpet, 64);
            assert new MapStock(Map.of(carpet, 64), i -> items[i], true).discardSlot() == 9;
            assert new MapStock(Map.of(carpet, 65), i -> items[i], true).discardSlot() == -1;
            items[10] = new ItemStack(Items.STONE);
            assert ItemStack.areEqual(original, items[9]);
        }
    }

    private static void supplies(BlockPos anchor) {
        var stations = new MapStations(anchor);
        var center = anchor.add(64, 0, 64);
        var white = Blocks.WHITE_CARPET.asItem();
        assert stations.unexplored(center, anchor.toBottomCenterPos(), white).getX() < center.getX();
        var west = anchor.add(-1, 1, 81);
        var east = anchor.add(128, 1, 81);
        for (var pos : List.of(west, east, west.north(65), east.north(65))) stations.labels.put(pos, white);
        assert stations.find(white, anchor.add(8, 0, 64)).equals(west);
        assert stations.find(white, anchor.add(123, 0, 20)).equals(east.north(65));
        stations.empty(west);
        assert stations.find(white, west).equals(west.north(65));
        stations.empty(west.north(65));
        assert stations.find(white, west).equals(east);
        assert stations.unexplored(west, west.toCenterPos(), white).getX() > center.getX();
        stations.empty(east);
        stations.empty(east.north(65));
        assert stations.find(white, west) == null;
        assert stations.unexplored(west, west.toCenterPos(), white) == null;
        var boxes = List.of(east, east.south(2), east.south(4), east.south(6));
        var eye = anchor.toBottomCenterPos().add(64, 1.7, 64);
        var point = stations.access(east, boxes, eye);
        assert point != null && point.x < anchor.getX() + SIDE;
        for (var box : boxes) assert point.add(0, 1.7, 0).distanceTo(box.toCenterPos()) < 4.25;
        assert stations.access(east, List.of(east, west), eye) == null;
    }

    private static void shortages() {
        var job = new MapArt();
        var carpets = List.of(Items.WHITE_CARPET, Items.BLUE_CARPET);
        assert job.recordShortages(carpets).equals(carpets);
        assert job.recordShortages(carpets.reversed()).isEmpty();
        assert job.recordShortages(List.of(Items.BLUE_CARPET, Items.RED_CARPET)).equals(List.of(Items.RED_CARPET));
        job.supplied(Items.WHITE_CARPET);
        assert job.recordShortages(carpets).equals(List.of(Items.WHITE_CARPET));
        assert job.recordShortages(List.of(Items.MAP)).equals(List.of(Items.MAP));
        assert job.recordShortages(List.of(Items.MAP)).isEmpty();
        job.supplied(Items.MAP);
        assert job.recordShortages(List.of(Items.MAP)).equals(List.of(Items.MAP));
    }

    private static void timing() {
        long start = 1_000_000;
        var times = new MapTimes(start);
        assert times.sheet(0, start - 1).equals("00:00");
        assert times.total(start + 3_599_999).equals("59:59");
        times.finish(0, start + 3_600_000, false);
        assert times.sheet(0, start + 3_620_000).equals("01:00:00");
        assert times.total(start + 3_620_000).equals("01:00:20");
        times.next(start + 3_620_000);
        assert times.sheet(1, start + 3_620_000).equals("00:00");
        times.finish(1, start + 3_685_000, true);
        times.finish(1, start + 4_000_000, true);
        assert times.sheet(0, start + 5_000_000).equals("01:00:00");
        assert times.sheet(1, start + 5_000_000).equals("01:05");
        assert times.sheet(2, start + 5_000_000).equals("--:--");
        assert times.total(start + 5_000_000).equals("01:01:25");

        var paused = new MapTimes(start);
        paused.finish(0, start + 5000, false);
        paused.finish(0, start + 9000, true);
        assert paused.sheet(0, start + 10000).equals("00:05");
        assert paused.total(start + 10000).equals("00:09");
    }

    private static void team(Path root, List<MapSheet> queue, BlockPos anchor) throws IOException {
        var p = new MapProgress(queue.getFirst(), anchor, 8);
        var dir = MapTeam.directory(root, "world");
        var a = new MapTeam(dir, queue, true, "a");
        var b = new MapTeam(dir, queue, true, "b");
        var c = new MapTeam(dir, queue, true, "c");
        long now = 100000;
        var south = anchor.south(100);
        var one = a.sync(0, p, south, false, true, now);
        var two = b.sync(0, p, south, false, true, now);
        var three = c.sync(0, p, south, false, true, now);
        assert one.tile() == 15 && two.tile() == 7 && three.tile() == 11 && three.players() == 3;
        assert two.tile() != one.tile() && three.tile() != two.tile() && three.tile() != one.tile();
        assert three.others().cardinality() == 2;
        try {
            var different = new MapProgress(queue.getFirst(), anchor, 9);
            new MapTeam(dir, queue, true, "d").sync(0, different, south, false, true, now);
            throw new AssertionError("Different widths admitted");
        } catch (MapTeam.Conflict expected) {}
        try {
            new MapTeam(dir, List.of(queue.getFirst()), true, "d").sync(0, p, anchor, false, true, now);
            throw new AssertionError("Different queue admitted");
        } catch (MapTeam.Conflict expected) {}
        b.leave(now);
        now += MapTeam.LEASE;
        assert !a.valid(now);
        assert c.sync(0, p, south, false, true, now).players() == 1;
        assert c.sync(0, p, anchor, false, true, now).tile() == 15;
        for (int i = 0; i < AREA; i++) p.update(i, MapProgress.RIGHT);
        p.update(12, MapProgress.WRONG);
        assert !p.finished(0) && p.done == AREA - 1 && p.wrong == 1 && p.unknown == 0;
        assert p.count(MapProgress.WRONG) == 1 && p.count(MapProgress.RIGHT) == AREA - 1;
        p.update(12, MapProgress.BLOCKED);
        assert p.count(MapProgress.WRONG) == 0 && p.count(MapProgress.BLOCKED) == 1 && p.wrong == 1;
        p.update(12, MapProgress.RIGHT);
        assert p.finished(0) && p.done == AREA && p.wrong == 0;
        assert !c.sync(0, p, anchor, true, true, now + 100).leader();
        assert !c.sync(0, p, anchor, false, true, now + 1500).leader();
        assert c.sync(0, p, anchor, false, true, now + 2600).leader();
        assert !a.sync(0, p, anchor, false, true, now + 2700).leader();
        c.finish(0, now + 2800, now + 3200);
        var wait = c.sync(0, p, anchor, false, true, now + 3000);
        assert wait.nextAt() == now + 3200;
        assert wait.times().sheet(0, now + 3000).equals("00:08");
        assert wait.times().total(now + 3000).equals("00:09");
        var next = a.sync(0, p, anchor, false, true, now + 3300);
        assert next.index() == 1;
        assert next.times().sheet(0, now + 3300).equals("00:08");
        assert next.times().sheet(1, now + 3300).equals("00:00");
        assert next.times().total(now + 3300).equals("00:09");
        var peer = c.sync(0, p, anchor, false, true, now + 3500);
        assert peer.index() == 1 && peer.times().sheet(1, now + 4300).equals("00:01");
        assert !c.sync(1, p, anchor, false, true, now + 3600).leader();
        assert c.sync(1, p, anchor, false, true, now + 4700).leader();
        c.finish(1, now + 4900, now + 4900);
        var done = c.sync(1, p, anchor, false, true, now + 5100);
        assert done.index() == queue.size();
        var other = a.sync(1, p, anchor, false, true, now + 5500);
        assert other.times().sheet(1, now + 9000).equals("00:01");
        assert other.times().total(now + 9000).equals("00:10");
        c.leave(now + 5500);
        a.leave(now + 5500);
        Files.delete(dir.resolve("lock"));
        Files.delete(dir);
    }

    private static void resume(Path root, List<MapSheet> queue, BlockPos anchor) throws IOException {
        var dir = MapTeam.directory(root, "server/dimension/" + anchor.asLong());
        var p = new MapProgress(queue.getFirst(), anchor, 8);
        for (int i = 0; i < AREA; i++) p.update(i, MapProgress.RIGHT);
        var a = new MapTeam(dir, queue, true, "a");
        long now = 100_000;
        assert a.join(p.lanes(), now).index() == 0;
        a.sync(0, p, anchor, false, true, now);
        assert a.sync(0, p, anchor, false, true, now + 1100).leader();
        var delivery = new MapCheckpoint.Delivery("a", 123, anchor.asLong(), false);
        a.delivering(0, delivery, now + 1200);
        a.leave(now + 1300);
        assert Files.notExists(dir.resolve("board.json"));
        assert MapCheckpoint.read(dir).delivery.equals(delivery);

        // Only the client that moved the locked map can verify its inventory.
        now += 100_000;
        var b = new MapTeam(dir, queue, true, "b");
        assert b.join(p.lanes(), now).delivery().equals(delivery);
        assert !b.sync(0, p, anchor, false, true, now).leader();
        a = new MapTeam(dir, queue, true, "a");
        assert a.sync(0, p, anchor, false, true, now).leader();
        try {
            b.finish(0, now, now);
            throw new AssertionError("Non-leader committed handoff");
        } catch (MapTeam.Conflict expected) {}
        a.clearing(0, now + 100);
        a.leave(now + 200);
        b.leave(now + 200);
        now += 100_000;
        var c = new MapTeam(dir, queue, true, "c");
        var washed = new MapProgress(queue.getFirst(), anchor, 8);
        var clearing = c.sync(0, washed, anchor, false, true, now);
        assert clearing.leader() && clearing.stage() == MapCheckpoint.Stage.CLEARING && clearing.tile() == -1;
        c.finish(0, now + 500, now + 4500);
        c.leave(now + 500); // No sync after finish.
        assert MapCheckpoint.read(dir).stage == MapCheckpoint.Stage.WAITING;
        a = new MapTeam(dir, queue, true, "a");
        var waiting = a.join(p.lanes(), now + 3500);
        assert waiting.nextAt() == now + 4500 && waiting.times().sheet(0, now + 3500).equals("00:02");
        assert a.sync(0, washed, anchor, false, true, now + 4000).index() == 0;
        assert a.sync(0, washed, anchor, false, true, now + 4500).index() == 1;
        assert MapCheckpoint.read(dir).index == 1;
        b = new MapTeam(dir, queue, false, "b");
        assert b.join(p.lanes(), now + 5000).index() == 1; // Live team wins over local preference.
        try {
            MapTeam.reset(dir, now + 5000);
            throw new AssertionError("Reset a live canvas");
        } catch (MapTeam.Active expected) {}
        a.leave(now + 5000);
        b.leave(now + 6500);
        assert Files.notExists(dir.resolve("board.json"));
        assert MapCheckpoint.read(dir).index == 1;
        now += 900_000;
        var original = Files.readString(dir.resolve(MapCheckpoint.FILE));
        var first = queue.getFirst();
        var edited = new MapSheet(first.name(), first.blocks(), first.total(), "changed", first.colors());
        for (var different : List.of(queue.reversed(), List.of(edited, queue.getLast()), List.of(first))) {
            try {
                new MapTeam(dir, different, true, "b").join(p.lanes(), now);
                throw new AssertionError("Accepted a different saved queue");
            } catch (MapTeam.Changed expected) {}
            assert Files.readString(dir.resolve(MapCheckpoint.FILE)).equals(original);
        }
        var d = new MapTeam(dir, queue, true, "d");
        var resumed = d.join(p.lanes(), now);
        assert resumed.index() == 1 && resumed.times().sheet(1, now).equals("00:02");
        assert resumed.times().total(now).equals("00:05");
        assert resumed.times().sheet(0, now).equals("00:02");
        assert MapCheckpoint.read(MapTeam.directory(root, "other")) == null;
        // Simulate a client crash. Its stale lanes disappear and offline time is excluded.
        d.sync(1, washed, anchor, false, true, now + 1500);
        now += 90_000;
        var e = new MapTeam(dir, queue, true, "e");
        var crash = e.join(p.lanes(), now);
        assert crash.index() == 1 && crash.players() == 1;
        assert crash.times().total(now).equals("00:06");
        e.leave(now);
        var expired = Files.writeString(dir.resolve("board.json"), "{truncated");
        Files.setLastModifiedTime(expired, java.nio.file.attribute.FileTime.fromMillis(1));
        var recovered = new MapTeam(dir, queue, true, "b");
        assert recovered.join(p.lanes(), now).index() == 1;
        recovered.leave(now);
        var restart = new MapTeam(dir, queue, false, "a");
        assert restart.join(p.lanes(), now).index() == 0;
        try {
            d.sync(1, washed, anchor, false, true, now);
            throw new AssertionError("Stale worker rejoined a replacement run");
        } catch (MapTeam.Conflict expected) {}
        restart.leave(now);
        Files.writeString(dir.resolve(MapCheckpoint.FILE), "{broken");
        try {
            new MapTeam(dir, queue, true, "a").join(p.lanes(), now);
            throw new AssertionError("Overwrote malformed progress");
        } catch (MapCheckpoint.Invalid expected) {}
        MapTeam.reset(dir, now);
        assert MapCheckpoint.read(dir) == null;
        Files.delete(dir.resolve("lock"));
        Files.delete(dir);
    }

    private static NbtCompound sample() {
        var root = new NbtCompound();
        var regions = new NbtCompound();
        root.put("Regions", regions);
        var region = new NbtCompound();
        regions.put("map", region);
        var size = new NbtCompound();
        size.putInt("x", -SIDE);
        size.putInt("y", 1);
        size.putInt("z", SIDE);
        region.put("Size", size);
        var palette = new NbtList();
        for (String name : List.of("air", "white_carpet", "red_carpet", "cyan_carpet", "blue_carpet")) {
            var entry = new NbtCompound();
            entry.putString("Name", "minecraft:" + name);
            palette.add(entry);
        }
        region.put("BlockStatePalette", palette);
        long[] words = new long[AREA * 3 / 64];
        for (int i = 0; i < AREA; i++) {
            int bit = i * 3 + (i % 3 == 0 ? 0 : 2);
            words[bit >> 6] |= 1L << (bit & 63);
        }
        region.putLongArray("BlockStates", words);
        return root;
    }
}
