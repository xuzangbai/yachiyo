package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.combat.GhostHand;
import dev.yachiyoc.hud.HudManager;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.impl.tools.FakeAdmin;
import dev.yachiyoc.module.impl.tools.PrintProjection;
import dev.yachiyoc.module.impl.tools.printer.SchematicPrinter;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.Chat;
import dev.yachiyoc.platform.Debug;
import dev.yachiyoc.render.Render3DCallbacks;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import dev.yachiyoc.rotation.RotationSource;
import dev.yachiyoc.ui.RotationPriorityScreen;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.text.Text;
import net.minecraft.text.Texts;
import net.minecraft.util.Util;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static dev.yachiyoc.module.impl.tools.mapart.MapProgress.*;
import static dev.yachiyoc.module.impl.tools.mapart.MapSheet.*;

public final class MapArt extends Module implements PrintProjection {
    static final String ID = "map_art";
    private static final URI GENERATOR_URL = URI.create("https://xuzangbai.github.io/Better-Map-Art-Generation/");
    enum Output { AUTO, LOCK, PRINT }
    private static MapArt instance;

    private final ButtonSetting show = add(new ButtonSetting(ID, "show", this::show,
            () -> text("view")));
    private final BoolSetting display = add(new BoolSetting(ID, "display", true));
    private final ButtonSetting pin = add(new ButtonSetting(ID, "pin", this::togglePin,
            () -> text(pinned() ? "unpin" : "pin")));
    private final BoolSetting overlay = add(new BoolSetting(ID, "overlay", true));
    private final StringSetting folder = add(new StringSetting(ID, "folder", MapLibrary.DEFAULT, this::normalizeFolder).localOnly());
    private final StringSetting files = add(new StringSetting(ID, "files", "").localOnly());
    private final ButtonSetting open = add(new ButtonSetting(ID, "open", this::openFolder, () -> text("browse")));
    final ButtonSetting generator = add(new ButtonSetting(ID, "generator",
            () -> Util.getOperatingSystem().open(GENERATOR_URL), () -> text("open_site")));
    private final DoubleSetting offset = add(new DoubleSetting(ID, "offset", 0, -8, 8, 1));
    private final BoolSetting next = add(new BoolSetting(ID, "next", true));
    private final BoolSetting resume = add(new BoolSetting(ID, "resume", true));
    private final ButtonSetting saved = add(new ButtonSetting(ID, "saved", this::show, this::savedNumber));
    private final ButtonSetting resetProgress = add(new ButtonSetting(ID, "reset_progress", this::confirmReset,
            () -> text("reset_progress")));
    private final BoolSetting clear = add(new BoolSetting(ID, "clear", true));
    private final DoubleSetting pause = add(new DoubleSetting(ID, "pause", 200, 0, 2400, 20));
    private final BoolSetting cooperate = add(new BoolSetting(ID, "cooperate", true));
    private final BoolSetting walk = add(new BoolSetting(ID, "walk", true));
    private final BoolSetting walkTurn = add(new BoolSetting(ID, "walk_turn", false));
    private final BoolSetting sprint = add(new BoolSetting(ID, "sprint", false));
    private final DoubleSetting width = add(new DoubleSetting(ID, "width", 0, 0, 10, 1));
    private final BoolSetting routeOnly = add(new BoolSetting(ID, "route_only", true));
    private final DoubleSetting interval = add(new DoubleSetting(ID, "interval", 0, 0, 20, 1));
    private final ButtonSetting priority = add(new ButtonSetting(ID, "priority", () -> {
        var mc = MinecraftClient.getInstance();
        mc.setScreen(new RotationPriorityScreen(mc.currentScreen));
    }, () -> text(printFirst() ? "print_first" : "path_first")));
    private final BoolSetting repair = add(new BoolSetting(ID, "repair", true));
    private final BoolSetting refill = add(new BoolSetting(ID, "refill", true));
    private final BoolSetting drop = add(new BoolSetting(ID, "drop", true));
    private final DoubleSetting extra = add(new DoubleSetting(ID, "extra", 32, 0, 256, 16));
    private final EnumSetting<Output> output = add(new EnumSetting<>(ID, "output", Output.class, Output.AUTO));
    private final BoolSetting rename = add(new BoolSetting(ID, "rename", false));

    private ClientWorld world;
    private CompletableFuture<List<MapSheet>> reading;
    private List<MapSheet> queue = List.of();
    private MapProgress progress;
    private MapTeam team;
    private MapTeam.Assignment assignment;
    private MapTimes times;
    private MapActions actions;
    private MapFinisher finisher;
    private BlockPos anchor;
    private int index, ticks, syncAt, stockAt, yieldUntil;
    private MapRoute route;
    private MapStations stations;
    private final Set<Item> reportedMissing = new HashSet<>();
    private boolean printing, submitted;
    private Text message = text("idle");
    private long refreshAt;
    private MapCheckpoint savedProgress;

    public MapArt() {
        super(ID, ModuleCategory.TOOLS);
        instance = this;
        group("map_view", show, display, pin, overlay);
        group("map_queue", folder, files, open, generator, offset, next, resume, saved, resetProgress, clear, pause);
        group("map_build", cooperate, walk, walkTurn, sprint, width, routeOnly, interval, priority, repair, refill, drop, extra);
        group("map_output", output, rename);
        folder.visibleWhen(() -> false);
        files.visibleWhen(() -> false);
        walkTurn.visibleWhen(walk::get);
        sprint.visibleWhen(() -> walk.get() && walkTurn.get());
        extra.visibleWhen(refill::get);
        drop.visibleWhen(refill::get);
        clear.visibleWhen(next::get);
        pause.visibleWhen(next::get);
        rename.visibleWhen(() -> output.get() != Output.PRINT);
        for (var setting : settings()) if (setting.owner().equals(ID))
            setting.description(() -> Text.translatable(setting.translationKey() + ".description"));
        saved.description(this::savedDescription);
        RotationManager.register(RotationSource.MAP_PRINT, mc -> {
            tick(mc);
            SchematicPrinter.tickMap(mc, this);
            // On the return trip the printer can scan long before a carpet comes into reach.
            if (actions != null) {
                boolean travel = walk.get() && walkTurn.get() && !SchematicPrinter.busy() && canAct(actions);
                actions.walk.steer(travel ? SchematicPrinter.rotationMode() : RotationMode.NONE, sprint.get());
            }
        });
        RotationManager.registerMapPath(mc -> enabled() && actions != null && mc.world == world
                && walk.get() && actions.driving());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> disconnect());
        Render3DCallbacks.register(() -> {
            if (enabled() && overlay.get() && actions != null && MinecraftClient.getInstance().world == world)
                MapView.world(this, actions);
        });
    }

    static MapArt instance() { return instance; }
    public static boolean walkingInput(KeyboardInput input) {
        var job = instance;
        if (job == null || !job.enabled() || job.actions == null || !job.walking()) return false;
        var mc = job.actions.mc;
        return mc.world == job.world && mc.player != null && mc.player.input == input && !mc.player.hasVehicle()
                && job.actions.driving() && !job.actions.walk.manual();
    }

    public static boolean walkKey(KeyboardInput input, KeyBinding key) {
        return walkingInput(input) && instance.actions.walk.pressed(key);
    }
    MapRoute route() { return route; }
    Vec3d destination() {
        if (actions != null && actions.target != null) return actions.target.toBottomCenterPos();
        return route == null ? null : route.target;
    }
    public static boolean repairing() {
        return instance != null && instance.enabled() && instance.actions != null && instance.actions.repairing();
    }
    MapProgress progress() { return progress; }
    MapTeam.Assignment assignment() { return assignment; }
    MapTimes times() { return times; }
    Text message() { return message; }
    int number() { return index + 1; }
    int size() { return queue.size(); }
    int tile() { return assignment == null ? -1 : assignment.tile(); }
    int stations() { return actions == null ? 0 : actions.stations.labels.size(); }
    boolean walking() { return walk.get(); }
    private static boolean printFirst() {
        return RotationManager.ahead(RotationSource.MAP_PRINT, RotationSource.MAP_PATH);
    }
    public boolean printing() { return printing; }
    public int interval() { return interval.get().intValue(); }
    boolean rename() { return rename.get(); }
    boolean flushNext() { return clear.get() && index + 1 < size(); }
    Output output() { return output.get(); }
    boolean temporaryHud() { return enabled() && display.get() && !pinned(); }
    static Text text(String key, Object... args) { return Text.translatable("map.yachiyoc." + key, args); }
    void status(String key, Object... args) { message = text(key, args); }
    void full() { stockAt = ticks + 100; status("full"); }

    void reportShortage(List<Item> items) {
        status("missing", items.getLast().getName());
        var fresh = recordShortages(items);
        if (!fresh.isEmpty()) Chat.info(text("shortage", Texts.join(fresh, Item::getName)));
    }

    // Trying another box or yielding a lane should not repeat the same chat warning.
    List<Item> recordShortages(List<Item> items) {
        if (reportedMissing.containsAll(items)) return List.of();
        var fresh = new ArrayList<>(items);
        fresh.removeAll(reportedMissing);
        reportedMissing.addAll(fresh);
        return fresh;
    }

    void supplied(Item item) { reportedMissing.remove(item); }

    private void normalizeFolder(String value) {
        String normalized = MapLibrary.normalize(value);
        if (!normalized.equals(value)) folder.set(normalized);
    }

    private static Path schematics(MinecraftClient mc) {
        return mc.runDirectory.toPath().resolve("schematics").toAbsolutePath().normalize();
    }

    private void openFolder() {
        var mc = MinecraftClient.getInstance();
        mc.setScreen(new MapLibraryScreen(mc.currentScreen, this, schematics(mc), folder.get(), files.get()));
    }

    void saveLibrary(String directory, String selection) {
        folder.set(directory);
        files.set(selection);
        if (!enabled()) {
            reading = null;
            progress = null;
            times = null;
            queue = List.of();
            index = 0;
            status("idle");
        }
        YachiyoC.saveAll();
    }

    private void show() {
        var mc = MinecraftClient.getInstance();
        if (!enabled() && mc.world != null && mc.player != null && reading == null) load(mc);
        mc.setScreen(new MapArtScreen(mc.currentScreen, this));
    }

    private Path directory(MinecraftClient mc, BlockPos corner) {
        var server = mc.getCurrentServerEntry();
        String scope = server != null ? server.address.toLowerCase(Locale.ROOT)
                : mc.getServer() != null ? mc.getServer().getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize().toString()
                : mc.getNetworkHandler().getConnection().getAddress().toString();
        scope += "/" + mc.world.getRegistryKey().getValue() + "/" + corner.asLong();
        if (!cooperate.get()) scope += "/solo/" + mc.player.getUuidAsString();
        return MapTeam.directory(Path.of(System.getProperty("user.home"), ".yachiyoc", "map-art"), scope);
    }

    private MapCheckpoint savedProgress() {
        var mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null) return null;
        long now = Util.getMeasuringTimeMs();
        if (now >= refreshAt) {
            refreshAt = now + 1000;
            try {
                savedProgress = MapCheckpoint.read(directory(mc, origin(mc.player.getBlockPos(), offset.get().intValue())));
            } catch (IOException e) { savedProgress = null; }
        }
        return savedProgress != null && savedProgress.stage != MapCheckpoint.Stage.COMPLETE ? savedProgress : null;
    }

    private Text savedNumber() {
        if (team != null && progress != null) return Text.literal(number() + "/" + size());
        var state = savedProgress();
        return Text.literal(state == null ? "—" : (state.index + 1) + "/" + state.queue.size());
    }

    private Text savedDescription() {
        if (team != null && progress != null) return text("saved_detail", savedNumber(), message, progress.sheet.name());
        var state = savedProgress();
        if (state == null) return Text.translatable(saved.translationKey() + ".description");
        return text("saved_detail", savedNumber(), stageName(state.stage), state.queue.get(state.index).name());
    }

    private static Text stageName(MapCheckpoint.Stage stage) {
        return text("stage_" + stage.name().toLowerCase(Locale.ROOT));
    }

    private void confirmReset() {
        var mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) { Chat.error(text("reset_world")); return; }
        if (enabled()) { Chat.error(text("reset_active")); return; }
        var corner = origin(mc.player.getBlockPos(), offset.get().intValue());
        var directory = directory(mc, corner);
        var parent = mc.currentScreen;
        mc.setScreen(new ConfirmScreen(ok -> {
            mc.setScreen(parent);
            if (!ok) return;
            try {
                if (enabled()) throw new MapTeam.Active();
                MapTeam.reset(directory, System.currentTimeMillis());
                refreshAt = 0;
                reading = null;
                times = null;
                progress = null;
                index = 0;
                status("idle");
                Chat.info(text("reset_done", corner.toShortString()));
            } catch (MapTeam.Active e) {
                Chat.error(text("reset_active"));
            } catch (IOException e) {
                Chat.error(text("error", e.getClass().getSimpleName()));
            }
        }, text("reset_title"), text("reset_confirm", corner.toShortString())));
    }

    boolean pinned() {
        return HudManager.elements().stream().anyMatch(e -> e.id().equals(ID));
    }

    void togglePin() {
        if (pinned()) HudManager.elements().stream().filter(e -> e.id().equals(ID)).forEach(HudManager::remove);
        else HudManager.add(ID, MapArtHud.defaultX(MinecraftClient.getInstance().getWindow().getScaledWidth()), 10);
        YachiyoC.saveAll();
    }

    @Override public void onEnable() {
        SchematicPrinter.mapJob(this);
        reading = null;
        progress = null;
        times = null;
        queue = List.of();
        status("loading");
    }

    @Override public void onDisable() {
        long now = System.currentTimeMillis();
        if (times != null) times = times.paused(index, now);
        printing = false;
        reading = null;
        if (actions != null) actions.reset();
        actions = null;
        route = null;
        SchematicPrinter.mapJob(null);
        if (team != null) {
            try { team.leave(now); }
            catch (IOException e) {
                Debug.log("map_art", "Leave: %s", e);
                Chat.error(text("save_failed"));
            }
        }
        refreshAt = 0;
        team = null;
        assignment = null;
        finisher = null;
        status("paused");
    }

    private void disconnect() {
        setEnabled(false);
        world = null;
        stations = null;
        times = null;
        reading = null;
        progress = null;
        queue = List.of();
        savedProgress = null;
        refreshAt = 0;
        status("idle");
    }

    public void printerFailed() { fail("printer"); }

    private void fail(String reason, Object... args) {
        setEnabled(false);
        reading = null;
        status(reason, args);
        Chat.error(message);
    }

    private void load(MinecraftClient mc) {
        var start = origin(mc.player.getBlockPos(), offset.get().intValue());
        if (world != mc.world || !start.equals(anchor)) {
            stations = null;
            times = null;
        }
        world = mc.world;
        anchor = start;
        status("loading");
        progress = null;
        index = 0;
        var names = files.get();
        try {
            var base = schematics(mc);
            var path = MapLibrary.resolve(base, folder.get());
            reading = CompletableFuture.supplyAsync(() -> {
                try { return MapSheet.load(MapLibrary.prepare(base, path), names); }
                catch (IOException e) { throw new CompletionException(e); }
            });
        } catch (RuntimeException e) { fail("invalid", folder.get()); }
    }

    private void start(MinecraftClient mc) throws IOException {
        var loaded = reading.join();
        // Keep the last run available while browsing its sheets, never attach it to different files.
        if (times != null && !sameSheets(loaded)) times = null;
        queue = loaded;
        reading = null;
        if (!world.isInBuildLimit(anchor) || !world.getWorldBorder().contains(anchor)
                || !world.getWorldBorder().contains(anchor.add(127, 0, 127))) {
            fail("bounds");
            return;
        }
        var directory = directory(mc, anchor);
        var selected = next.get() ? queue : List.of(queue.getFirst());
        if (!enabled()) {
            var state = MapCheckpoint.read(directory);
            if (state != null && state.stage != MapCheckpoint.Stage.COMPLETE
                    && state.queue.equals(MapCheckpoint.describe(selected))) {
                select(state.index);
                times = state.times.paused(index, state.savedAt);
                message = text("saved_preview", number(), selected.size(), stageName(state.stage));
            } else {
                select(0);
                status(state != null && state.stage != MapCheckpoint.Stage.COMPLETE ? "changed_preview" : "preview");
            }
            return;
        }
        queue = selected;
        team = new MapTeam(directory, queue, resume.get(), mc.player.getUuidAsString());
    }

    private void join(MinecraftClient mc) throws IOException {
        var active = team.join(Math.ceilDiv(SIDE, laneWidth(mc)), System.currentTimeMillis());
        if (active == null) return;
        if (active.index() >= size()) {
            setEnabled(false);
            status("complete", size());
            return;
        }
        times = active.times();
        select(active.index());
        if (stations == null) stations = new MapStations(anchor);
        actions = new MapActions(mc, this, anchor, stations);
        SchematicPrinter.mapJob(this);
        Chat.info(text("start", progress.sheet.name(), anchor.toShortString(), number(), size(), stageName(active.stage())));
    }

    private boolean sameSheets(List<MapSheet> loaded) {
        // With auto advance off the run contains only the first file, but preview lists all files.
        if (queue.size() != loaded.size() && (next.get() || queue.size() != 1)) return false;
        for (int i = 0; i < queue.size(); i++) {
            var a = queue.get(i);
            var b = loaded.get(i);
            if (!a.name().equals(b.name()) || !a.fingerprint().equals(b.fingerprint())) return false;
        }
        return true;
    }

    void select(int number) {
        if (actions != null) actions.reset();
        reportedMissing.clear();
        index = number;
        progress = new MapProgress(queue.get(index), anchor, laneWidth(MinecraftClient.getInstance()));
        assignment = null;
        finisher = null;
        printing = submitted = false;
        ticks = stockAt = yieldUntil = 0;
        route = null;
        syncAt = 8;
        status("scan");
    }

    private void tick(MinecraftClient mc) {
        if (world != null && world != mc.world) { disconnect(); return; }
        if (mc.world == null || mc.player == null || mc.interactionManager == null || mc.isPaused()) return;
        if (!enabled() && reading == null) {
            if (progress != null && (mc.currentScreen instanceof MapArtScreen || pinned())) progress.scan(world, -1);
            return;
        }
        try {
            if (reading == null && team == null) load(mc);
            if (reading != null) {
                if (!reading.isDone()) return;
                start(mc);
            }
            if (team != null && actions == null) join(mc);
            if (actions != null) work(mc);
        } catch (CompletionException e) {
            Debug.log("map_art", "Read: %s", e.getCause());
            fail("invalid", e.getCause().getMessage());
        } catch (MapTeam.Conflict e) {
            fail("conflict");
        } catch (MapTeam.Changed e) {
            fail("changed");
        } catch (MapCheckpoint.Invalid e) {
            fail("invalid_progress");
        } catch (IOException | RuntimeException | LinkageError e) {
            Debug.log("map_art", "Stopped: %s %s", e, Arrays.toString(e.getStackTrace()));
            fail("error", e.getClass().getSimpleName());
        }
    }

    private void work(MinecraftClient mc) throws IOException {
        printing = false;
        var player = mc.player;
        long now = System.currentTimeMillis();
        actions.stations.scan(world, player.getBlockPos(), ticks);
        int width = laneWidth(mc);
        if (Math.ceilDiv(SIDE, width) != progress.lanes() && !SchematicPrinter.busy()
                && !actions.supplying() && finisher == null) {
            actions.reset();
            progress.resize(width);
            assignment = null;
            route = null;
            syncAt = ticks;
        }
        progress.scan(world, tile());
        ticks++;
        if (ticks >= syncAt) {
            var update = team.sync(index, progress, player.getBlockPos(), SchematicPrinter.busy(),
                    player.isAlive() && !player.isSpectator() && ticks >= yieldUntil, now);
            if (update != null) {
                syncAt = ticks + 8;
                times = update.times();
                if (update.index() >= size()) {
                    setEnabled(false);
                    status("complete", size());
                    Chat.info(text("summary", size(), times.total(now)));
                    return;
                }
                if (update.index() != index) { select(update.index()); return; }
                if (!update.leader()) finisher = null;
                if (tile() != update.tile()) {
                    actions.reset();
                    route = null;
                }
                assignment = update;
            }
        }
        if (assignment == null || !team.valid(now) || !canAct(actions)) {
            actions.stop();
            return;
        }
        if (assignment.nextAt() != 0 || submitted) {
            actions.stop();
            if (progress.wet()) status("drain");
            else status("wait", Math.max(0, (assignment.nextAt() - now + 999) / 1000));
            return;
        }
        if (!assignment.leader() && assignment.delivery() != null) {
            actions.stop();
            status("delivery_owner");
            return;
        }
        if (!actions.ready()) return;
        if (actions.supplying()) {
            actions.restock();
            printing = printOnSupplyTrip();
            return;
        }
        if (assignment.leader()) {
            if (finisher == null) finisher = new MapFinisher(actions, progress.sheet.name(), assignment);
            if (finisher.tick()) {
                long after = index + 1 < size() ? 50L * pause.get().intValue() : 0;
                if (finisher.triggered() && index + 1 < size()) after = Math.max(2000, after);
                team.finish(index, now, now + after);
                submitted = true;
                syncAt = ticks + 1;
                Chat.info(text("finished", progress.sheet.name(), times.sheet(index, now)));
            }
            return;
        }
        int c = tile();
        if (c < 0 || progress.finished(c)) {
            actions.stop();
            if (ticks >= yieldUntil) status("waiting");
            return;
        }
        build(mc, c);
    }

    void delivering(MapCheckpoint.Delivery delivery) throws IOException {
        team.delivering(index, delivery, System.currentTimeMillis());
        syncAt = ticks + 1;
    }

    void clearing() throws IOException {
        team.clearing(index, System.currentTimeMillis());
        syncAt = ticks + 1;
    }

    boolean canAct(MapActions caller) {
        var mc = MinecraftClient.getInstance();
        return enabled() && caller == actions && team != null && team.valid(System.currentTimeMillis())
                && mc.world == world && mc.player != null && mc.interactionManager != null
                && mc.player.isAlive() && !mc.player.isSpectator() && mc.player.getAbilities().allowModifyWorld
                && !mc.player.hasVehicle() && !mc.player.isUsingItem() && !mc.player.isGliding()
                && !FakeAdmin.isLocalManager(mc.interactionManager) && !GhostHand.silentBusy(mc.player);
    }

    private boolean printOnSupplyTrip() {
        return !routeOnly.get() && route != null && finisher == null && actions.driving() && printFirst();
    }

    private double eyeHeight(MinecraftClient mc) {
        // Crouching over dispensers and jumping must not reassign a shared lane.
        return mc.player.getEyeHeight(EntityPose.STANDING) + .08;
    }

    private int laneWidth(MinecraftClient mc) {
        return MapRoute.width(SchematicPrinter.mapReach(mc.player), eyeHeight(mc), width.get().intValue());
    }

    private void build(MinecraftClient mc, int lane) {
        var player = mc.player;
        var here = player.getEntityPos();
        double reach = SchematicPrinter.mapReach(player);
        if (route == null || route.reach != reach) {
            stations.beginPass();
            route = new MapRoute(progress, lane, reach, eyeHeight(mc), here.x, repair.get());
            Debug.log(ID, "Lane %d rows=%d..%d reach=%.2f", lane, progress.row(lane), progress.row(lane + 1) - 1, reach);
        }
        route.update(repair.get());
        if (route.first < 0) {
            actions.stop();
            if (route.blocked >= 0) {
                actions.target = pos(anchor, route.blocked);
                status("blocked", actions.target.toShortString());
            }
            return;
        }
        if (route.exploring()) {
            route.stocked = false;
            status("scan");
            actions.approach(pos(anchor, route.first), 1);
            return;
        }
        if (!stock(player.getBlockPos())) {
            printing = printOnSupplyTrip();
            return;
        }

        var at = pos(anchor, route.first);
        Vec3d point = route.target;
        double distance = MapWalk.distanceSq(here, point);
        double eyeDistanceSq = player.getEyePos().squaredDistanceTo(at.toBottomCenterPos());
        boolean reachable = eyeDistanceSq <= reach * reach;
        boolean underfoot = player.getBoundingBox().intersects(new Box(at).withMaxY(at.getY() + .0625));
        if (reachable && progress.pixels[route.first] == WRONG && repair.get()) {
            if (SchematicPrinter.busy()) {
                actions.stop();
                return;
            }
            if (actions.repair(at)) {
                status("repair");
                return;
            }
        }
        if (distance < .36 || route.stalled > 24) route.stalled++;
        if ((underfoot && distance < .64) || route.stalled > 24) {
            // Free the final cell underfoot or change the angle on a real miss, without replaying a pass.
            double shift = at.getX() - anchor.getX() < SIDE / 2 ? 1.35 : -1.35;
            point = at.toBottomCenterPos().add(shift, 0, 0);
            distance = MapWalk.distanceSq(here, point);
        }
        int length = progress.targets(lane);
        status("pass", progress.row(lane + 1) - progress.row(lane), length - progress.remaining(lane), length);
        if (!walk.get()) {
            actions.stop();
            actions.target = BlockPos.ofFloored(point);
            status("manual", actions.target.toShortString());
        } else if (distance < .18 * .18 || route.stalled > 120) {
            actions.stop();
            if (route.stalled > 120) status("stalled", at.toShortString());
        } else {
            actions.target = BlockPos.ofFloored(point);
            // A corner can be placed before the cell centre is reachable. Brake one step ahead.
            actions.walk.follow(point, eyeDistanceSq <= (reach + 1) * (reach + 1));
            if (!actions.driving()) status("manual", actions.target.toShortString());
        }
        printing = !actions.driving() || printFirst();
    }

    private MapStock inventoryStock() {
        return new MapStock(route.toKeep(repair.get()), actions.mc.player.getInventory()::getStack,
                refill.get() && drop.get());
    }

    int finishDiscardSlot(Item supply) {
        return MapStock.finishDiscardSlot(supply, actions.mc.player.getInventory()::getStack,
                finisher != null && refill.get() && drop.get());
    }

    private boolean stock(BlockPos player) {
        if (route.stocked && actions.count(route.firstItem()) > 0) return true;
        var need = route.demand(repair.get());
        var stock = inventoryStock();
        if (route.stocked && !stock.space() && refill.get()) return useAvailable(stock);
        if (SchematicPrinter.busy()) {
            actions.stop();
            return false;
        }
        route.visitMaterials(stock::reserve);
        route.limited |= stock.limited();
        var sources = new ArrayList<BlockPos>();
        var missing = new ArrayList<Item>();
        Item fetch = null;
        BlockPos box = null;
        for (var entry : need.entrySet()) {
            if (entry.getValue() <= 0) continue;
            Item item = entry.getKey();
            if (stock.has(item, refill.get() ? entry.getValue() : 1)) {
                supplied(item);
                continue;
            }
            // Lack of room is not a shortage and does not resolve a previous one.
            if (refill.get() && stock.target(item, 0) == 0) continue;
            missing.add(item);
            if (!refill.get()) continue;
            var station = stations.find(item, player);
            if (station == null) continue;
            sources.add(station);
            if (box == null || player.getSquaredDistance(station) < player.getSquaredDistance(box)) {
                fetch = item;
                box = station;
            }
        }
        if (box != null && ticks >= stockAt) {
            var access = actions.inRange(box) ? null : stations.access(box, sources, actions.mc.player.getEyePos());
            Debug.log(ID, "Restock lane=%d item=%s from=%s box=%s access=%s", route.lane, fetch, player, box, access);
            // A mid-pass refill must check the other colours after fetching the next pixel's colour.
            route.stocked = false;
            actions.request(fetch, stock.target(fetch, extra.get().intValue()), box, access);
            return false;
        }
        if (!missing.isEmpty()) {
            if (refill.get() && ticks >= stockAt && walk.get()) {
                Item item = missing.getLast();
                BlockPos look = stations.unexplored(player, route.target, item);
                if (look != null) {
                    status("search", item.getName());
                    actions.approach(look, 4);
                    return false;
                }
            }
            actions.stop();
            if (assignment.players() > 1) yieldUntil = ticks + 80;
            if (ticks < stockAt) status("full");
            else reportShortage(missing);
            return false;
        }
        if (!route.stocked && route.preparations < PlayerInventory.HOTBAR_SIZE && refill.get()) {
            var move = MapStock.prepare(need, actions.mc.player.getInventory()::getStack);
            if (move != null && SchematicPrinter.prepareMapStack(actions.mc, move.source(), move.hotbar())) {
                route.preparations++;
                actions.stop();
                status("prepare");
                return false;
            }
        }
        if (!route.stocked && !route.limited) {
            route.orient(actions.mc.player.getX(), repair.get());
            route.update(repair.get());
        }
        route.stocked = true;
        return useAvailable(stock);
    }

    private boolean useAvailable(MapStock stock) {
        if (stock.has(route.firstItem()) || route.selectAvailable(stock::has)) return true;
        actions.stop();
        status("full");
        return false;
    }

    // Called only after checking every matching stack in a stocked chest against a full inventory.
    int discardOrResume(Item item, int have) {
        if (route == null || !refill.get() || tile() != route.lane) return -1;
        if (have >= route.demand(repair.get()).getOrDefault(item, 0)) return -1; // Optional buffer.
        int slot = drop.get() ? inventoryStock().discardSlot() : -1;
        if (slot < 0 && have > 0) {
            // The partial stack cannot merge. Use it before trying this chest again.
            route.limited = true;
            route.stocked = true;
        }
        return slot;
    }

    boolean owns(BlockPos pos) {
        if (progress == null || assignment == null || tile() < 0 || team == null
                || !team.valid(System.currentTimeMillis())) return false;
        int i = index(anchor, pos);
        return i >= 0 && progress.lane(i) == tile() && progress.sheet.blocks()[i] != Blocks.AIR;
    }

    @Override public boolean includes(BlockPos pos) {
        if (!printing || route == null || !team.valid(System.currentTimeMillis())) return false;
        int i = index(anchor, pos);
        if (i < 0 || progress.sheet.blocks()[i] == Blocks.AIR) return false;
        if (progress.lane(i) == tile()) return true;
        if (routeOnly.get() || assignment.players() > 1) return false;
        // The inventory can change every tick, including while walking back from a supply chest.
        Item item = progress.sheet.blocks()[i].asItem();
        int reserved = route.demand(repair.get()).getOrDefault(item, 0);
        return reserved == 0 || actions.count(item) > reserved;
    }

    public double placementOrder(BlockPos pos, double playerX, boolean waiting) {
        return progress.lane(index(anchor, pos)) == tile()
                ? route.priority(pos, playerX, waiting) : Double.POSITIVE_INFINITY;
    }

    public boolean needsStackNow(BlockPos pos, double playerX) {
        return route != null && route.target != null && index(anchor, pos) == route.first
                && Math.abs(route.target.x - playerX) < 1;
    }

    @Override public BlockState state(BlockPos pos) {
        int i = index(anchor, pos);
        return (i < 0 ? Blocks.AIR : progress.sheet.blocks()[i]).getDefaultState();
    }
}
