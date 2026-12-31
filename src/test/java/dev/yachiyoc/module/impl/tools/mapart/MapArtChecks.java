package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.text.Text;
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
            passes(queue.getFirst(), anchor);
            stock(queue.getFirst(), anchor);
            supplies(anchor);
            timing();
            team(temp, queue, anchor);
            Files.delete(a);
            Files.delete(b);
            Files.delete(temp);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
        for (int i = 0; i < p.first(1); i++) p.update(i, MapProgress.MISSING);
        var demand = route.demand(true);
        var first = route.firstItem();
        var second = first == Items.BLUE_CARPET ? Items.WHITE_CARPET : Items.BLUE_CARPET;
        var items = new ItemStack[36];
        Arrays.fill(items, new ItemStack(Items.STONE, 64));
        items[1] = new ItemStack(Items.PINK_CARPET);
        items[1].set(DataComponentTypes.CUSTOM_NAME, Text.literal("keep"));
        items[6] = new ItemStack(Items.RED_CARPET, 13);
        items[32] = new ItemStack(Items.ORANGE_CARPET, 3);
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
        items[3].set(DataComponentTypes.CUSTOM_NAME, Text.literal("keep"));
        assert MapStock.prepare(demand, i -> items[i]) == null;
        items[8] = ItemStack.EMPTY;
        assert MapStock.prepare(demand, i -> items[i]).hotbar() == 8;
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
        var a = new MapTeam(root, "world", queue);
        var b = new MapTeam(root, "world", queue);
        var c = new MapTeam(root, "world", queue);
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
            new MapTeam(root, "world", queue).sync(0, different, south, false, true, now);
            throw new AssertionError("Different widths admitted");
        } catch (MapTeam.Conflict expected) {}
        try {
            new MapTeam(root, "world", List.of(queue.getFirst())).sync(0, p, anchor, false, true, now);
            throw new AssertionError("Different queue admitted");
        } catch (MapTeam.Conflict expected) {}
        b.leave();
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
        c.finish(now + 2800, now + 3200);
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
        c.finish(now + 4900, now + 4900);
        var done = c.sync(1, p, anchor, false, true, now + 5100);
        assert done.index() == queue.size();
        var other = a.sync(1, p, anchor, false, true, now + 5500);
        assert other.times().sheet(1, now + 9000).equals("00:01");
        assert other.times().total(now + 9000).equals("00:10");
        c.leave();
        a.leave();
        try (var dirs = Files.list(root)) {
            for (var directory : dirs.filter(Files::isDirectory).toList()) {
                Files.delete(directory.resolve("lock"));
                Files.delete(directory);
            }
        }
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
