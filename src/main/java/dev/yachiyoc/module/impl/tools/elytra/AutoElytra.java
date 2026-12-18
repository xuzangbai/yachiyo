package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.impl.tools.structure.StructureFinder;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.Chat;
import dev.yachiyoc.platform.Debug;
import dev.yachiyoc.render.Render3DCallbacks;
import dev.yachiyoc.ui.ShipStockScreen;
import dev.yachiyoc.module.impl.tools.elytra.ShipStock.HeadRoute;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.NoticeScreen;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.mob.ShulkerEntity;
import net.minecraft.item.*;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Util;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.World;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public final class AutoElytra extends Module {
    private static final String ID = "auto_elytra";
    private enum Flight { ROCKET_GLIDE, PITCH40 }
    private enum Phase { FIND_SHIP, START, TAKEOFF, CRUISE, RETURN, LAND, FRAME, COLLECT, CHESTS, SERVICE, QUARRY, HEAD, SUPPORT, BREAK_HEAD, PICK_HEAD, EXIT }
    private final EnumSetting<ShipRoute.Source> routeSource = add(new EnumSetting<>(ID,"route_source",ShipRoute.Source.class,ShipRoute.Source.XAERO));
    private final DoubleSetting searchRadius = number("search_radius",2048,StructureFinder.MIN_RADIUS,StructureFinder.MAX_RADIUS);
    private final DoubleSetting calculationLimit = number("calculation_limit",0,0,10000);
    private final BoolSetting replanOnEnable = add(new BoolSetting(ID,"replan_on_enable",false));
    private final StringSetting xaeroPath = add(new StringSetting(ID,"source",""));
    private final EnumSetting<ShipRoute.Algorithm> algorithm = add(new EnumSetting<>(ID,"algorithm",ShipRoute.Algorithm.class,ShipRoute.Algorithm.BALANCED));
    private final BoolSetting revisit = add(new BoolSetting(ID,"revisit",false));
    private final BoolSetting showRoute = add(new BoolSetting(ID,"show_route",true));
    private final BoolSetting showLanding = add(new BoolSetting(ID,"show_landing",true));
    private final BoolSetting showFlightPaths = add(new BoolSetting(ID,"show_flight_paths",true));
    private final EnumSetting<Flight> flight = add(new EnumSetting<>(ID,"flight",Flight.class,Flight.ROCKET_GLIDE));
    final DoubleSetting low = number("low",180,60,1000), high = number("high",350,100,1500);
    final DoubleSetting angle = number("angle",10,1,35), climbAngle = number("climb_angle",65,30,85);
    private final DoubleSetting rocketInterval = add(new DoubleSetting(ID,"rocket_interval",0.5,0,10,0.1));
    private final DoubleSetting shipLandingHeight = number("landing_height",28,0,256);
    private final DoubleSetting supplyLandingHeight = number("supply_landing_height",35,0,256);
    final ShipStock stock = new ShipStock();
    ShipLoot loot;
    private ShipChests chests;
    private final ExpeditionLog log = new ExpeditionLog(FabricLoader.getInstance().getConfigDir());
    private final ShipOverlay overlay = new ShipOverlay();
    private final FlightPreview flightPreview = new FlightPreview();
    private ClientWorld previewWorld;
    private ExpeditionLog.Trip preview;
    ExpeditionLog.Trip trip;
    private RealtimeRoute realtime;
    private boolean finishingRealtime;
    private MinecraftClient mc;
    private ClientWorld world;
    private Phase phase;
    private ShipActions a;
    private ShipService service;
    private ShipQuarry quarry;
    private ItemFrameEntity frame;
    private ItemEntity wingDrop;
    private BlockPos deck, head, bay;
    private Vec3d land, approachPoint;
    private int landingTicksLeft;
    private double approachOffset;
    private int age, groundTicks, baseline, generation, repairSearch, scanTicks;
    private boolean climbing, pitchUp, approachLow, atShip, calculating, starting;
    private float plannedCruisePitch;
    private ShipWalker walker;
    private ShipTakeoff departure;
    private ShipTakeoff.SiteSearch launchSearch;
    private final Map<Long,List<Box>> flightTiles = new HashMap<>();
    private int flightQueries;
    private final FlightAvoidance flightAvoidance = new FlightAvoidance(this::predictedSpaceClear,
            p -> world.getChunkManager().isChunkLoaded(MathHelper.floor(p.x)>>4,MathHelper.floor(p.z)>>4));
    private boolean takeoffJump;
    private Block supportBlock;
    private BlockHitResult supportAim;
    private BlockPos cutColumn, cutting, climbStep;
    private Vec3d recoveryLanding;
    private BlockPos cabinFloor;
    private Direction aft;
    private ShipGuard guard;
    private int rimY;
    private int wingBaseline, frameHits, lastFrameHit, missingTicks;
    private boolean sawWing, shaftOpen;
    private int climbAttempts, lastClimbProgress, deckWalkTicks;
    private boolean placedThisJump;
    private List<BlockPos> deckSites = List.of();
    private Block climbBlock;
    private boolean movingToLedge, returningToDeck, landingAtBow, returnToLaunch, trackingHeadDrop;
    private boolean serviceDetour;
    private int bowFlights;
    private HeadRoute activeHeadRoute;

    public AutoElytra() {
        super(ID, ModuleCategory.TOOLS);
        var calculate = add(new ButtonSetting(ID,"calculate",this::calculate,() -> label("calculate")));
        group("elytra_route",routeSource,searchRadius,calculationLimit,replanOnEnable,xaeroPath,algorithm,revisit,showRoute,calculate);
        routeSource.description(() -> label(realtimeSelected() ? "realtime_hint" : "route_source_hint"));
        searchRadius.visibleWhen(this::realtimeSelected).description(() -> label("search_radius_hint"));
        calculationLimit.visibleWhen(this::realtimeSelected).description(() -> label("calculation_limit_hint"));
        replanOnEnable.visibleWhen(this::realtimeSelected).description(() -> label("replan_on_enable_hint"));
        xaeroPath.visibleWhen(() -> routeSource.get() == ShipRoute.Source.XAERO);
        revisit.visibleWhen(() -> !realtimeSelected());
        calculate.visibleWhen(() -> !realtimeSelected());
        group("elytra_flight",flight,high,low,climbAngle,rocketInterval,angle,shipLandingHeight,supplyLandingHeight,showLanding,showFlightPaths);
        showFlightPaths.description(() -> label("flight_path_colors"));
        var editor = add(new ButtonSetting(ID,"stock_editor",() -> ShipStockScreen.open(stock),() -> label("edit")));
        editor.description(() -> label("stock_hint"));
        group("elytra_stock",editor);
        for (var setting : stock.settings) group("elytra_stock",add(setting));
        stock.headRoute.visibleWhen(stock.heads::get);
        stock.loot.visibleWhen(stock.chests::get);
        stock.blocks.visibleWhen(() -> false); // The stock editor filters out unsafe scaffolding.
        stock.threshold.description(() -> label("batch_hint"));
        stock.verifyContents.description(() -> label("verify_contents_hint"));
        group("elytra_data",
                add(new ButtonSetting(ID,"open_data",this::openData,() -> label("open"))),
                add(new ButtonSetting(ID,"data_summary",this::showData,() -> label("view"))),
                clearButton(ExpeditionLog.Clear.QUEUE),clearButton(ExpeditionLog.Clear.ROUTE),
                clearButton(ExpeditionLog.Clear.STOPS),clearButton(ExpeditionLog.Clear.HEADS),
                clearButton(ExpeditionLog.Clear.ALL));
        angle.visibleWhen(() -> flight.get() == Flight.ROCKET_GLIDE);
        RotationManager.registerFlight(this::planningFlight, this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client) -> { if (enabled()) setEnabled(false); });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> { if (enabled()) setEnabled(false); });
        Render3DCallbacks.register(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null || client.world == null || client.world != previewWorld) return;
            boolean showPlan = showRoute.get() && preview != null && (enabled() || preview.routeSource == routeSource.get());
            boolean live = enabled() ? realtime != null : realtimeSelected();
            overlay.draw(client, showPlan && !live ? preview : null,
                    live && showRoute.get() && preview != null ? preview.live : null,
                    showLanding.get() && (phase == Phase.LAND || phase == Phase.RETURN) && world == client.world ? land : null, approachPoint,
                    showRoute.get() && walker != null ? walker.remaining() : List.of(),
                    enabled() && showFlightPaths.get() && world == client.world ? flightPreview : null);
        });
    }
    private boolean realtimeSelected() { return routeSource.get() == ShipRoute.Source.REALTIME; }
    private DoubleSetting number(String id,int value,int min,int max) { return add(new DoubleSetting(ID,id,value,min,max,1)); }
    private static Text label(String key,Object... args) { return Text.translatable("elytra.yachiyoc."+key,args); }

    private ButtonSetting clearButton(ExpeditionLog.Clear what) {
        String id = "clear_"+what.name().toLowerCase(Locale.ROOT);
        var button = add(new ButtonSetting(ID,id,() -> confirmClear(what,id),() -> label("clear")));
        button.description(() -> label(id+"_detail"));
        return button;
    }

    private void openData() {
        try {
            Path file = log.file().toAbsolutePath();
            Util.getOperatingSystem().open(Files.createDirectories(file.getParent()));
            Chat.info(label("data_file",file.toString()));
        } catch (IOException | RuntimeException e) { Chat.error(label("io",e.getMessage())); }
    }

    private boolean dataAvailable(MinecraftClient c, boolean editing) {
        if (c.world == null || c.getCurrentServerEntry() == null && c.getServer() == null) {
            Chat.error(label("data_world")); return false;
        }
        if (editing && (enabled() || calculating)) {
            Chat.error(label("data_busy")); return false;
        }
        return true;
    }

    private void showData() {
        var c = MinecraftClient.getInstance();
        if (!dataAvailable(c,false)) return;
        try {
            String key = scope(c);
            var t = log.trip(key);
            var body = Text.literal(key).append("\n").append(label("data_counts",t.next,
                    t.route == null ? 0 : t.route.size(),t.pendingHeads.size(),t.visited.size(),t.completedHeads.size()));
            if (t.route != null && !t.route.isEmpty())
                body.append("\n").append(label("data_source",routeSource.displayValue(t.routeSource)));
            if (t.live != null) {
                var center = t.live.center();
                body.append("\n").append(label("data_live",t.live.next()+1,t.live.route().size(),center.x(),center.y(),center.z()));
            }
            var head = t.activeHead;
            if (head != null) body.append("\n").append(label("data_target",head.x(),head.y(),head.z()));
            var box = t.placed;
            if (box != null) body.append("\n").append(label("data_box",box.x(),box.y(),box.z()));
            body.append("\n").append(label("data_file",log.file().toAbsolutePath().toString()));
            var parent = c.currentScreen;
            c.setScreen(new NoticeScreen(() -> c.setScreen(parent),Text.translatable("ui.yachiyoc.group.elytra_data"),body));
        } catch (IOException | RuntimeException e) { Chat.error(label("io",e.getMessage())); }
    }

    private void confirmClear(ExpeditionLog.Clear what,String id) {
        var c = MinecraftClient.getInstance();
        if (!dataAvailable(c,true)) return;
        var parent = c.currentScreen;
        var currentWorld = c.world;
        try {
            String key = scope(c);
            var box = log.trip(key).placed;
            var action = Text.translatable("setting.yachiyoc."+ID+"."+id);
            var body = Text.literal(key).append("\n").append(label(id+"_detail"));
            if (box != null && what == ExpeditionLog.Clear.ALL)
                body.append("\n").append(label("forget_box",box.x(),box.y(),box.z()).copy().formatted(net.minecraft.util.Formatting.RED));
            c.setScreen(new ConfirmScreen(ok -> {
                if (c.world != currentWorld) return;
                c.setScreen(parent);
                if (!ok || !dataAvailable(c,true) || !key.equals(scope(c))) return;
                try {
                    var updated = log.clear(key,what);
                    trip = null;
                    previewWorld = currentWorld;
                    preview = inEnd(c) ? updated : null;
                    Chat.info(label("data_cleared",action));
                } catch (IOException | RuntimeException e) { Chat.error(label("io",e.getMessage())); }
            },label("confirm_clear",action),body));
        } catch (IOException | RuntimeException e) { Chat.error(label("io",e.getMessage())); }
    }
    private String scope(MinecraftClient c) {
        var server = c.getCurrentServerEntry();
        return server != null ? "server/"+server.address : "save/"+c.getServer().getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize();
    }
    private boolean inEnd(MinecraftClient c) { return c.player != null && c.world != null && c.world.getRegistryKey().equals(World.END); }
    private Path xaeroSourcePath(MinecraftClient c) throws IOException {
        Path base = c.runDirectory.toPath();
        if (!xaeroPath.get().isBlank()) return base.resolve(xaeroPath.get().strip()).normalize();
        var entry = c.getCurrentServerEntry();
        String name = entry != null ? "Multiplayer_"+entry.address.replace(':','_')
                : c.getServer().getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize().getFileName().toString();
        var root = base.resolve("xaero/minimap");
        for (String candidate : List.of(name, "Singleplayer_"+name)) {
            Path folder = root.resolve(candidate).resolve("dim%1");
            if (Files.isDirectory(folder)) return folder;
        }
        throw new IOException(root.resolve(name).resolve("dim%1").toString());
    }
    private void calculate() {
        MinecraftClient c = MinecraftClient.getInstance();
        if (realtimeSelected()) { Chat.info(label("realtime_hint")); return; }
        if (!inEnd(c)) { Chat.error(label("end")); return; }
        if (enabled() || calculating) { Chat.error(label("busy")); return; }
        try {
            String key = scope(c);
            var selected = routeSource.get();
            boolean includeCompleted = revisit.get();
            Set<Long> visited = includeCompleted ? Set.of() : Set.copyOf(log.trip(key).visited);
            var start = point(c.player.getBlockPos());
            var method = algorithm.get();
            var currentWorld = c.world;
            CompletableFuture<List<ShipRoute.Point>> waypoints;
            Text empty;
            if (selected == ShipRoute.Source.STRUCTURE_JSON) {
                empty = label("no_ships");
                waypoints = StructureFinder.instance().history().thenApplyAsync(ShipRoute::fromStructures);
            } else {
                Path file = xaeroSourcePath(c);
                empty = label("no_points",file.toString());
                waypoints = CompletableFuture.supplyAsync(() -> {
                    try { return ShipRoute.read(file); }
                    catch (IOException e) { throw new UncheckedIOException(e); }
                });
            }
            int attempt = ++generation;
            calculating = true;
            waypoints.thenApplyAsync(stops -> {
                stops.removeIf(p -> visited.contains(p.column()));
                return ShipRoute.plan(start,stops,method);
            }).whenComplete((points,error) -> c.execute(() -> {
                if (attempt != generation) return;
                calculating = false;
                if (currentWorld != c.world) return;
                if (selected != routeSource.get()) { Chat.info(label("source_changed")); return; }
                if (error != null) {
                    Throwable cause = error;
                    while (cause.getCause() != null) cause = cause.getCause();
                    Chat.error(label("io",Objects.toString(cause.getMessage(),cause.getClass().getSimpleName())));
                    return;
                }
                if (points.isEmpty()) { Chat.error(empty); return; }
                try {
                    var t = log.replan(key,points,start,includeCompleted,selected);
                    trip = null;
                    previewWorld = currentWorld; preview = t;
                    Chat.info(label("calculated",points.size()));
                } catch (Exception e) { Chat.error(label("io",e.getMessage())); }
            }));
        } catch (Exception e) { Chat.error(label("io",e.getMessage())); }
    }
    private static ShipRoute.Point point(BlockPos p) { return new ShipRoute.Point(p.getX(),p.getY(),p.getZ()); }

    @Override public void onEnable() {
        mc = MinecraftClient.getInstance();
        if (!inEnd(mc)) { fail("end"); return; }
        if (calculating) { fail("busy"); return; }
        boolean live = realtimeSelected();
        try {
            trip = log.trip(scope(mc));
            if (!live && trip.route != null && !trip.route.isEmpty() && trip.routeSource != routeSource.get()) {
                fail("wrong_source",routeSource.displayValue(trip.routeSource)); return;
            }
        }
        catch (Exception e) { fail("io",e.getMessage()); return; }
        if (!FabricLoader.getInstance().isModLoaded("baritone-meteor") && !FabricLoader.getInstance().isModLoaded("baritone")) { fail("baritone"); return; }
        if (high.get() <= low.get()+20) { fail("heights"); return; }
        if (!stock.validNames()) { fail("names"); return; }
        if (live) {
            try { log.prepareRealtime(trip,replanOnEnable.get()); }
            catch (IOException | RuntimeException e) { fail("io",e.getMessage()); return; }
        }
        loot = new ShipLoot(stock);
        world = mc.world; a = new ShipActions(mc,stock); walker = new ShipWalker(a); service = new ShipService(this,a);
        climbing = true; pitchUp = false; atShip = false; starting = true;
        head = deck = bay = null; land = null; frame = null; aft = null; serviceDetour = false;
        recoveryLanding = null;
        returningToDeck = landingAtBow = returnToLaunch = trackingHeadDrop = false;
        deckSites = List.of();
        cutColumn = cutting = climbStep = null;
        guard = new ShipGuard(mc);
        repairSearch = scanTicks = 0;
        // Packing at a previously mined bow must also work after the last waypoint.
        boolean packFirst = trip.placed == null && service.needsMisc() && a.serviceBow(trip) != null;
        if (live) {
            var finder = StructureFinder.instance();
            realtime = new RealtimeRoute(trip,finder::archiveId,
                    (origin,radius) -> finder.searchRange(World.END,origin,"end_ship",radius));
            change(trip.placed != null ? Phase.SERVICE : packFirst ? Phase.START : Phase.FIND_SHIP);
            return;
        }
        if (!packFirst && trip.placed == null) {
            try { if (resumePastHandledStops()) return; }
            catch (UncheckedIOException e) { fail("io",e.getMessage()); return; }
        }
        if (trip.route == null || trip.next < 0 || trip.next >= trip.route.size() && !packFirst && trip.placed == null) {
            fail("need_route"); return;
        }
        if (trip.activeHead == null && !trip.pendingHeads.isEmpty()) {
            trip.selectHead(point(mc.player.getBlockPos()));
            try { log.save(); } catch (IOException e) { fail("io",e.getMessage()); return; }
        }
        change(trip.placed != null ? Phase.SERVICE : Phase.START);
        if (trip.next < trip.route.size()) Chat.info(label("started",trip.next+1,trip.route.size()));
    }
    @Override public void onDisable() {
        RotationManager.release(RotationSource.AUTO_ELYTRA);
        if (realtime != null) {
            realtime.cancel();
            realtime = null;
            finishingRealtime = false;
        }
        flightPreview.clear();
        if (a != null) {
            a.releasePacketMine();
            if (guard != null) guard.release();
            releaseJump();
            walker.stop();
            releaseLedge();
            a.stopWalking();
            if (mc.player != null && mc.world == world) {
                if (service != null) service.close();
                if (quarry != null) quarry.stop();
                if (chests != null) chests.close();
                if (mc.interactionManager != null && (cutting != null || phase == Phase.BREAK_HEAD || service != null && service.step == ShipService.Step.BREAK))
                    mc.interactionManager.cancelBlockBreaking();
            }
        }
        walker = null; a = null; world = null; phase = null; service = null; quarry = null; chests = null; loot = null;
    }
    void persist() { try { log.save(); } catch (IOException e) { throw new UncheckedIOException(e); } }
    void missingEnderChest(BlockPos pos) {
        Chat.info(label("ender_missing",pos.getX(),pos.getY(),pos.getZ()));
    }
    void fail(String key,Object... args) {
        var message = label(key,args);
        if (a != null && trip != null && trip.placed != null) {
            var p = trip.placed;
            Chat.error(label("paused_at",message,p.x(),p.y(),p.z()));
        } else Chat.error(message);
        setEnabled(false);
    }
    private void change(Phase p) {
        if (launchSearch != null) {
            a.stopWalking();
            launchSearch = null;
        }
        if (phase != Phase.TAKEOFF || p != Phase.CRUISE) {
            flightAvoidance.reset();
            flightPreview.clear();
        }
        phase = p; age = groundTicks = 0;
        departure = null;
        if (p == Phase.CRUISE) plannedCruisePitch = mc.player.getPitch();
        if (guard != null && !inCabin()) guard.reset();
    }
    private boolean inCabin() { return phase == Phase.FRAME || phase == Phase.COLLECT || phase == Phase.CHESTS; }
    private boolean planningFlight(MinecraftClient client) {
        if (!enabled() || phase == null || client.player == null || client.world != world) return false;
        // Levitation recovery walks back over the deck at the ordinary module rank.
        if (client.player.hasStatusEffect(StatusEffects.LEVITATION)) return false;
        return switch (phase) {
            case TAKEOFF, RETURN, CRUISE -> true;
            case FIND_SHIP, START, LAND -> !client.player.isOnGround() || client.player.isGliding();
            default -> false;
        };
    }

    private void tick(MinecraftClient client) {
        if (previewWorld != client.world && (client.world == null || client.player != null)) {
            previewWorld = client.world;
            preview = null;
            if (inEnd(client)) {
                try { preview = log.trip(scope(client)); }
                catch (IOException | RuntimeException ignored) { /* Enable or calculate reports unreadable route data. */ }
            }
        }
        if (!enabled()) return;
        if (phase == null) { if (client.player != null) onEnable(); return; }
        if (client.world != world || mc.player == null || !mc.player.isAlive()) { setEnabled(false); return; }
        // START_CLIENT_TICK also fires while the integrated server is paused.
        if (client.isPaused()) return;
        try {
            if (starting) {
                starting = false;
                if (mc.currentScreen != null && mc.currentScreen.getClass().getName().startsWith("dev.yachiyoc.ui."))
                    mc.setScreen(null);
            }
            flightPreview.clear();
            a.minedThisTick = false;
            a.updateRocketBoost();
            service.checkLatePickup();
            if (!mc.player.hasStatusEffect(StatusEffects.LEVITATION)) checkDisplacement();
            if (recoverLanding()) return;
            if (phase == Phase.CHESTS && chests.busy()) return;
            if (phase == Phase.SERVICE && service.busy()) return;
            age++;
            if (realtime == null && !serviceDetour && (atShip || trip.activeHead != null) && mc.player.age % 60 == 0 && discoverNearby()) persist();
            if (phase == Phase.LAND || phase == Phase.RETURN) {
                if (--landingTicksLeft < 0) { landingTimedOut(); return; }
            } else if (age > 1800 && phase != Phase.CRUISE && phase != Phase.SERVICE && phase != Phase.QUARRY && phase != Phase.FIND_SHIP) {
                if (phase == Phase.HEAD) { skipHead(); return; }
                fail("timeout",phase.name()); return;
            }
            if (phase == Phase.START && age == 1) checkCabinOnResume();
            if (!deckSites.isEmpty() && !reachDeck()) return;
            switch (phase) {
                case FIND_SHIP -> findShip();
                case START -> start();
                case TAKEOFF, RETURN -> takeoff();
                case CRUISE -> cruise();
                case LAND -> descend();
                case FRAME, COLLECT -> visitFrame();
                case CHESTS -> visitChests();
                case SERVICE -> { if (service.tick()) afterService(); }
                case QUARRY -> mineBlocks();
                case HEAD -> reachHead();
                case SUPPORT, BREAK_HEAD -> workOnHead();
                case PICK_HEAD -> collectHead();
                case EXIT -> leave();
            }
        } catch (RuntimeException e) {
            fail("io",e.toString());
        } finally {
            // Mining permission lasts one tick, including when combat or a fall interrupts it.
            if (a != null && !a.minedThisTick) a.releasePacketMine();
        }
    }

    private Vec3d liftLanding() {
        BlockPos anchor = (phase == Phase.SERVICE && mc.player.isOnGround()) ? mc.player.getBlockPos()
                : atShip && deck != null ? deck : phase == Phase.LAND ? BlockPos.ofFloored(land) : mc.player.getBlockPos();
        if (inCabin() && cutColumn != null)
            anchor = horizontal(cutColumn) < 1 ? cutColumn : mc.player.getBlockPos();
        if (phase == Phase.SERVICE && service.pos != null && anchor.getSquaredDistance(service.pos) > 36)
            anchor = service.pos;
        return anchor.toBottomCenterPos();
    }

    private boolean flyingRoute() {
        return phase == Phase.FIND_SHIP || phase == Phase.CRUISE || phase == Phase.START && deckSites.isEmpty()
                || launchSearch == null && (phase == Phase.TAKEOFF || phase == Phase.RETURN && !returnToLaunch);
    }

    private Vec3d floorUnderPlayer(int bottom) {
        return ShipLanding.floorBelow(mc.player.getBoundingBox(),bottom,
                p -> world.getBlockState(p).getCollisionShape(world,p).getBoundingBoxes());
    }

    private void checkDisplacement() {
        var player = mc.player;
        if (phase == Phase.LAND) {
            Vec3d offset = player.getEntityPos().subtract(land);
            if (ShipLanding.missed(offset,player.getVelocity(),player.isOnGround(),player.isGliding(),
                    approachLow,landingAtBow,a.rocketActive())) returnToLanding();
            return;
        }
        if (phase != Phase.HEAD && phase != Phase.SUPPORT && phase != Phase.BREAK_HEAD && phase != Phase.PICK_HEAD
                && !(phase == Phase.RETURN && returnToLaunch)) return;
        if (player.isOnGround() || player.getVelocity().y >= 0) return;
        // Intercept knockback before ordinary fall protection locks onto an island far below.
        if (ShipLanding.offBow(head.getY(),floorUnderPlayer(head.getY()-2))) {
            if (phase == Phase.RETURN) returnToLanding();
            else flyToBow(false);
        }
    }

    private Vec3d fallLanding() {
        var player = mc.player;
        if (player.isOnGround() || player.isGliding() || player.getVelocity().y >= 0 || player.isClimbing()
                || player.hasVehicle() || player.getAbilities().flying || player.getAbilities().invulnerable
                || player.isTouchingWater() || player.hasStatusEffect(StatusEffects.SLOW_FALLING) || flyingRoute()) return null;
        Vec3d floor = floorUnderPlayer(world.getBottomY());
        if (floor == null || !ShipLanding.damaging(player.fallDistance,player.getY()-floor.y,
                player.getAttributeValue(EntityAttributes.SAFE_FALL_DISTANCE),
                player.getAttributeValue(EntityAttributes.FALL_DAMAGE_MULTIPLIER))) return null;
        if (phase == Phase.HEAD) {
            var state = world.getBlockState(head);
            Vec3d skull = ShipActions.isDragonHead(state) ? skullTop(state) : null;
            if (skull != null && Math.abs(floor.y-skull.y)<.01 && floor.distanceTo(skull)<1) return skull;
        }
        return floor;
    }

    private boolean recoverLanding() {
        var player = mc.player;
        boolean lifted = player.hasStatusEffect(StatusEffects.LEVITATION);
        if (recoveryLanding == null) {
            Vec3d anchor = lifted ? liftLanding() : fallLanding();
            if (anchor == null || !lifted && !a.openWings()) return false;
            recoveryLanding = anchor;
            guard.release();
            a.stopWalking(); releaseJump(); walker.stop(); releaseLedge();
            mc.interactionManager.cancelBlockBreaking();
            if (phase == Phase.SERVICE) service.interruptedByFall();
            if (chests != null) chests.close();
        }
        if (!lifted && player.isOnGround()) {
            releaseJump(); releaseLedge(); recoveryLanding = null; groundTicks = 0;
            if (phase == Phase.SUPPORT || phase == Phase.BREAK_HEAD) {
                if (phase == Phase.BREAK_HEAD && a.confirmed(BlockState::isAir)) {
                    walker.stop(); change(Phase.PICK_HEAD);
                } else if (ShipActions.isDragonHead(world.getBlockState(head))) {
                    change(Phase.HEAD);
                }
            }
            return false;
        }
        if (lifted) {
            // Stay over the ship while vertical movement is controlled by the status effect.
            if (recoveryLanding.subtract(player.getEntityPos()).horizontalLength() > 1 && (atShip || phase == Phase.SERVICE || phase == Phase.QUARRY || phase == Phase.LAND)) {
                if (!a.yaw(recoveryLanding)) { releaseLedge(); return true; }
                movingToLedge = true; mc.options.forwardKey.setPressed(true);
            } else releaseLedge();
            return true;
        }
        releaseLedge();
        if (player.getVelocity().y < 0 && !player.isGliding()) a.openWings();
        if (player.isGliding()) {
            if (flyingRoute()) { recoveryLanding = null; return false; }
            if (player.getY() < recoveryLanding.y-1) {
                recoveryLanding = floorUnderPlayer(world.getBottomY());
                if (recoveryLanding == null) return false;
            }
            if (phase == Phase.HEAD && horizontal(head) < .7 && player.getY() < head.getY()+1.5)
                walker.holdSneak();
            RotationManager.steer(player, a.yawTo(ShipLanding.glideAim(recoveryLanding,player.getVelocity())), 0);
        }
        return true;
    }
    private void findShip() {
        if (!realtimeSelected()) { setEnabled(false); return; }
        if (finishingRealtime) { finishRealtime(); return; }
        RealtimeRoute.Status result;
        var previous = trip.live;
        int before = realtime.calculations();
        int limit = calculationLimit.get().intValue();
        try {
            result = realtime.poll(mc.player.getBlockPos(),searchRadius.get().intValue(),algorithm.get(),limit);
        } catch (CompletionException | IllegalStateException e) {
            Throwable cause = e;
            while (cause.getCause() != null) cause = cause.getCause();
            if (cause instanceof CancellationException) fail("search_cancelled");
            else fail("search_failed",Objects.toString(cause.getMessage(),cause.getClass().getSimpleName()));
            return;
        }
        if (trip.live != previous) persist();
        if (before != realtime.calculations()) {
            int number = realtime.calculations();
            var progress = limit == 0 ? Integer.toString(number) : number+" / "+limit;
            Chat.info(label("searching_ship",progress,realtime.radius()));
        }
        switch (result) {
            case LIMIT, EMPTY -> {
                Chat.info(result == RealtimeRoute.Status.LIMIT ? label("limit_reached",realtime.calculations())
                        : label("no_next_ship",realtime.radius()));
                finishRealtime();
            }
            case READY -> {
                var center = trip.live.center();
                Chat.info(label("realtime_ship",trip.live.next()+1,trip.live.route().size(),center.x(),center.y(),center.z()));
                change(Phase.START);
            }
            case WAITING -> {
                // Skipping a missing ship can leave us airborne during a cold prediction.
                // Circle with collision avoidance, without steering at the old waypoint.
                waitInFlight(true);
            }
        }
    }

    private void waitInFlight(boolean circle) {
        if (mc.player.isOnGround() || !mc.player.isGliding() && !a.openWings()) return;
        boolean climb = mc.player.getY() < low.get();
        steerFlight(mc.player.getYaw() + (circle ? 2 : 0), climb ? -climbAngle.get().floatValue() : 0, climb);
    }

    private void finishRealtime() {
        if (mc.player.isOnGround()) {
            setEnabled(false);
            return;
        }
        // A missing or obstructed final ship may leave us over the void.
        if (!finishingRealtime) {
            finishingRealtime = true;
            Chat.info(label("realtime_landing"));
            repairSearch = 0;
        }
        if (repairSearch-- <= 0) {
            repairSearch = 40;
            var ground = a.landingSite(false);
            if (ground != null) {
                setLandingTarget(ground.toBottomCenterPos(),false);
                change(Phase.LAND);
                return;
            }
        }
        waitInFlight(false);
    }

    private ShipRoute.Point activeHead() {
        if (realtime == null) return trip.activeHead;
        return trip.live == null ? null : trip.live.head();
    }

    private BlockPos target() {
        var p = activeHead();
        if (p == null) p = realtime == null ? trip.route.get(trip.next) : trip.live.center();
        return new BlockPos(p.x(),p.y(),p.z());
    }

    private void recordHead(ShipRoute.Point bow, Direction stern) {
        trip.recordHead(bow,stern);
        if (realtime != null) trip.live = trip.live.withHead(null);
    }

    private boolean discoverNearby() {
        int radius = (mc.options.getViewDistance().getValue()+1)*16;
        return trip.enqueue(a.shipHeads(mc.player.getBlockPos(),radius,true));
    }

    private void announceShip() {
        var p = trip.activeHead;
        Chat.info(label("queued_ship",p.x(),p.y(),p.z(),trip.pendingHeads.size()-1));
    }
    private double horizontal(BlockPos pos) { return Math.hypot(pos.getX()+0.5-mc.player.getX(),pos.getZ()+0.5-mc.player.getZ()); }
    private boolean needsService() { return a.durability() < stock.minDur.get() || service.needsSupplies()
            || service.storage() != null; }
    private void start() {
        if (!mc.player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA)) {
            int wing = a.find(s -> s.isOf(Items.ELYTRA) && s.getDamage() < s.getMaxDamage()-1);
            if (wing < 0) { fail("wear"); return; }
            if (age % 10 == 1 && a.equip(wing)) mc.interactionManager.interactItem(mc.player,Hand.MAIN_HAND);
            return;
        }
        if (needsService() && mc.player.isOnGround()) { beginService(); return; }
        if (realtime == null ? trip.next >= trip.route.size() : trip.live == null) { resumeRoute(); return; }
        if (mc.player.isOnGround() && beginQuarry()) return;
        if (mc.player.isOnGround() && horizontal(target()) < 96) {
            if (age % 10 != 1) return;
            if (tryShipLanding()) return;
            if (horizontal(target()) <= 32) {
                retryScan(target());
                return;
            }
        }
        if (mc.player.isGliding()) {
            change(Phase.CRUISE);
            cruise();
        }
        else change(Phase.TAKEOFF);
    }
    private void takeoff() {
        boolean returning = phase == Phase.RETURN;
        if (returning && returnToLaunch) {
            if (horizontal(deck)>0.8 || Math.abs(mc.player.getY()-deck.getY())>0.75 || !mc.player.isOnGround()) {
                a.walk(deck,0); return;
            }
            a.stopWalking(); returnToLaunch = false;
        }
        boolean grounded = mc.player.isOnGround();
        boolean gliding = mc.player.isGliding();
        float climbPitch = returning ? -70 : -climbAngle.get().floatValue();
        Vec3d destination = returning ? land : target().toCenterPos();
        if (launchSearch != null && !reachLaunchSite(destination,climbPitch)) return;
        if (!returning && grounded && needsService()) { releaseJump(); beginService(); return; }
        if (returning && gliding && ShipLanding.readyToDescend(mc.player.getY()-land.y,
                a.rocketActive(),flightAvoidance.followingRoute())) {
            releaseJump();
            change(Phase.LAND);
            descend();
            return;
        }

        if (departure == null) departure = new ShipTakeoff(this::flightSpaceClear);
        Vec3d toward = destination.subtract(mc.player.getEntityPos());
        float targetYaw = toward.horizontalLengthSquared() < 1e-6 ? mc.player.getYaw()
                : (float)Math.toDegrees(Math.atan2(-toward.x, toward.z));
        var body = mc.player.getBoundingBox();
        var velocity = mc.player.getVelocity();
        if (departure.landedBackThreeTimes(body,grounded)) { fail("takeoff_stalled"); return; }
        float cruisePitch = mc.player.getY() >= high.get() && flight.get() == Flight.ROCKET_GLIDE
                ? angle.get().floatValue() : climbPitch;
        if (grounded) {
            // A landing can be reported one tick before the gliding pose ends.
            if (gliding) { releaseJump(); return; }
            if (!a.prepareLaunchRocket(rocketInterval.get())) { releaseJump(); return; }
            var course = flightAvoidance.launchBlocked() ? null
                    : departure.choose(body,velocity,targetYaw,climbPitch,true,showFlightPaths.get() ? flightPreview : null);
            flightAvoidance.reset();
            if (course==null) {
                releaseJump();
                a.stopWalking();
                departure = null;
                if (launchSearch == null) {
                    launchSearch = new ShipTakeoff.SiteSearch(mc.player.getBlockPos(),mc.player.getFinalGravity());
                    Chat.info(label("seek_launch"));
                } else launchSearch.reject(mc.player.getBlockPos());
                return;
            }
            launchSearch = null;
            RotationManager.steer(RotationSource.ELYTRA_TAKEOFF, mc.player, course.yaw(), course.pitch(), null);
            pressJump();
            return;
        }
        releaseJump();
        if (!gliding) {
            // Hold the chosen exit between the first jump and the tick that opens the wings.
            var exit = departure.launchCourse();
            RotationManager.steer(RotationSource.ELYTRA_TAKEOFF, mc.player, exit == null ? mc.player.getYaw() : exit.yaw(),
                    exit == null ? mc.player.getPitch() : exit.pitch(), null);
            if (!ShipTakeoff.readyToDeploy(velocity.y,mc.player.input.playerInput.jump())) return;
            // Let vanilla handle the second press and wait for gliding before using a rocket.
            // Double-tapping jump with creative flight available would toggle flying instead.
            if (!mc.player.getAbilities().allowFlying) {
                pressJump();
                return;
            }
            if (!a.openWings()) return;
        }
        if (!returning && departure.canJoinCruise(body,velocity,targetYaw,cruisePitch,flightAvoidance.followingRoute())) {
            climbing=true;
            change(Phase.CRUISE);
            cruise();
            return;
        }
        float pitch = returning ? climbPitch : cruisePitch;
        steerFlight(targetYaw, pitch, pitch < 0);
    }

    private boolean reachLaunchSite(Vec3d destination, float climbPitch) {
        var player = mc.player;
        if (player.isGliding() || !player.isOnGround() && player.getVelocity().y < 0
                && floorUnderPlayer(player.getBlockY()-4) == null) {
            // Losing footing over the void takes priority over the walk to a launch site.
            a.stopWalking();
            launchSearch = null;
            return true;
        }
        if (launchSearch.searching()) {
            launchSearch.scan(p -> world.getChunkManager().isChunkLoaded(p.getX()>>4,p.getZ()>>4)
                    && a.clearSpace(p),this::flightSpaceClear,destination,climbPitch);
            if (launchSearch.searching()) return false;
        }
        var sites = launchSearch.sites();
        if (sites.isEmpty()) { fail("takeoff_blocked"); return false; }
        if (player.isOnGround() && sites.contains(player.getBlockPos())) {
            a.stopWalking();
            return player.getVelocity().horizontalLength()<.05;
        }
        if (launchSearch.walkTimedOut()) a.stopWalking();
        else a.walkToAny(sites,true);
        return false;
    }
    private boolean flightSpaceClear(Box box) {
        return world.isRegionLoaded(MathHelper.floor(box.minX), MathHelper.floor(box.minZ),
                        MathHelper.floor(box.maxX), MathHelper.floor(box.maxZ))
                && !world.getBlockCollisions(mc.player, box).iterator().hasNext();
    }

    private boolean ignoreLandingShape(Box bounds) {
        if (phase!=Phase.LAND || !approachLow || !atShip || landingAtBow || aft==null
                || !deck.equals(head.offset(aft,7).up(3))) return false;
        BlockPos p=BlockPos.ofFloored(bounds.getCenter());
        return ShipLanding.mast(deck,aft,p,world.getBlockState(p));
    }

    private boolean predictedSpaceClear(Box box) {
        if (!world.isRegionLoaded(MathHelper.floor(box.minX),MathHelper.floor(box.minZ),
                MathHelper.floor(box.maxX),MathHelper.floor(box.maxZ))) return false;
        // Straight flight usually needs just one trace. Cache nearby shapes only for repeated
        // candidate checks, and never carry geometry or the mast exception across ticks.
        if (++flightQueries<=36) {
            for (var shape:world.getBlockCollisions(mc.player,box))
                if (!ignoreLandingShape(shape.getBoundingBox())) return false;
            return true;
        }
        for (int x=MathHelper.floor(box.minX)&~3;x<box.maxX;x+=4)
            for (int y=MathHelper.floor(box.minY)&~3;y<box.maxY;y+=4)
                for (int z=MathHelper.floor(box.minZ)&~3;z<box.maxZ;z+=4) {
                    long key=BlockPos.asLong(x,y,z);
                    List<Box> shapes=flightTiles.get(key);
                    if (shapes==null) {
                        shapes=new ArrayList<>();
                        for (var shape:world.getBlockCollisions(mc.player,new Box(x,y,z,x+4,y+4,z+4)))
                            if (!ignoreLandingShape(shape.getBoundingBox())) shapes.addAll(shape.getBoundingBoxes());
                        flightTiles.put(key,shapes);
                    }
                    for (Box obstacle:shapes) if (box.intersects(obstacle)) return false;
                }
        return true;
    }
    private void pressJump() {
        takeoffJump = true;
        mc.options.jumpKey.setPressed(true);
    }
    private void releaseJump() {
        if (takeoffJump) mc.options.jumpKey.setPressed(false);
        takeoffJump = false;
    }

    private void cruise() {
        if (!mc.player.isGliding()) { change(Phase.START); return; }
        BlockPos p = target();
        boolean mining = a.needsBlocks(), serviceDue = needsService();
        if (serviceDue || mining) {
            if (repairSearch-- <= 0) {
                repairSearch = 60;
                BlockPos ground = a.landingSite(true);
                if (ground != null) { beginLanding(ground,false); return; }
            }
        }
        // A ship over the void may have no mineable island in render distance.
        // Keep the waypoint usable and resume the block search on departure.
        if (!serviceDue && (!mining || horizontal(p) <= 32)
                && horizontal(p) <= (mc.options.getViewDistance().getValue()+1)*16 + 84) {
            boolean scanning = age % 10 == 0;
            if (scanning && tryShipLanding()) return;
            if (horizontal(p) <= 32 && world.getChunkManager().isChunkLoaded(p.getX()>>4,p.getZ()>>4)) {
                if (scanning && retryScan(p)) return;
                steerFlight(a.yawTo(p.toCenterPos()), 0, false); return;
            }
        }
        float cruisePitch;
        boolean boost;
        if (flight.get() == Flight.ROCKET_GLIDE) {
            if (mc.player.getY() <= low.get()) climbing = true;
            if (mc.player.getY() >= high.get()) climbing = false;
            cruisePitch = climbing ? -climbAngle.get().floatValue() : angle.get().floatValue();
            boost = climbing;
        } else if (climbing && mc.player.getY() < high.get()) {
            cruisePitch = -climbAngle.get().floatValue();
            boost = true;
        } else {
            climbing = false;
            float pitch = plannedCruisePitch;
            if (mc.player.getY() <= low.get() && pitch >= 32) pitchUp = true;
            if (pitch <= -54 || mc.player.getY() >= high.get()) pitchUp = false;
            cruisePitch = pitchUp ? Math.max(-55,pitch-5.5f) : Math.min(38,pitch+0.9f);
            boost = false;
        }
        steerFlight(a.yawTo(p.toCenterPos()), cruisePitch, boost);
    }

    private void steerFlight(float yaw, float pitch, boolean boost) {
        flightTiles.clear();
        flightQueries=0;
        var player = mc.player;
        if (phase == Phase.CRUISE) plannedCruisePitch = pitch;
        var direct = new FlightAvoidance.Course(yaw, pitch, boost);
        var motion = new FlightAvoidance.Motion(player.getBoundingBox(), player.getVelocity(), player.getFinalGravity(),
                a.rocketActive(), a.rocketAvailable(rocketInterval.get()));
        var landing = phase == Phase.LAND ? new FlightAvoidance.Landing(land,
                approachOffset, approachLow, player.getEyeY()-player.getBoundingBox().minY) : null;
        Vec3d destination = landing != null || phase == Phase.FIND_SHIP ? null
                : phase == Phase.RETURN ? land : target().toCenterPos();
        var preview = showFlightPaths.get() ? flightPreview : null;
        boolean launching = phase == Phase.TAKEOFF || phase == Phase.RETURN;
        var course = launching
                ? flightAvoidance.steerLaunch(motion,direct,departure.launchCourse(),preview,destination)
                : flightAvoidance.steer(motion,direct,landing,preview,destination);
        if (Debug.enabled(ID)) {
            Debug.logThrottled(ID,1000,"Flight %s y=%.1f pitch=%.1f boost=%s active=%s available=%s rockets=%s screen=%s focused=%s",
                    phase,player.getY(),course.pitch(),course.boost(),motion.rocketActive(),motion.rocketAvailable(),
                    player.getInventory().count(Items.FIREWORK_ROCKET),
                    mc.currentScreen == null ? "-" : mc.currentScreen.getClass().getSimpleName(),mc.isWindowFocused());
        }
        var source = flightAvoidance.avoiding() ? RotationSource.ELYTRA_AVOIDANCE
                : launching ? RotationSource.ELYTRA_TAKEOFF : RotationSource.AUTO_ELYTRA;
        RotationManager.steer(source, player, course.yaw(), course.pitch(),
                course.boost() ? () -> a.boost(rocketInterval.get()) : null);
    }

    private boolean lockRealtimeShip() {
        // A nearby End city may have its own ship. Only lock the predicted hull.
        for (Direction stern : Direction.Type.HORIZONTAL) {
            var bow = ShipRoute.shipHead(trip.live.center(),stern);
            var pos = new BlockPos(bow.x(),bow.y(),bow.z());
            if (!world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)) continue;
            var state = world.getBlockState(pos);
            if (!ShipActions.isDragonHead(state)) continue;
            if (state.isOf(Blocks.DRAGON_WALL_HEAD) && state.get(WallSkullBlock.FACING) != stern.getOpposite()) continue;
            trip.live = trip.live.withHead(bow);
            scanTicks = 0;
            persist();
            return true;
        }
        return false;
    }

    private boolean tryShipLanding() {
        if (realtime != null) {
            if (activeHead() == null && !lockRealtimeShip()) return false;
        } else if (trip.activeHead == null) {
            // Preserve the original waypoint priority, then collect other visible ships without retargeting.
            trip.enqueue(a.shipHeads(target(),84,false));
            if (trip.selectHead(trip.route.get(trip.next)) == null) return false;
            discoverNearby();
            scanTicks = 0;
            persist();
            announceShip();
        }
        BlockPos found = target();
        if (!world.getChunkManager().isChunkLoaded(found.getX()>>4,found.getZ()>>4)) return false;
        var state = world.getBlockState(found);
        if (!ShipActions.isDragonHead(state)) return false;
        // In the vanilla ship template the treasure frame sits seven blocks aft and three below the bow.
        BlockPos room = ShipActions.treasureRoom(found,state);
        if (!world.getChunkManager().isChunkLoaded(room.getX()>>4,room.getZ()>>4)) return false;
        deck = a.shipDeck(found, room);
        if (deck == null) return false;
        aft = state.isOf(Blocks.DRAGON_WALL_HEAD) ? state.get(WallSkullBlock.FACING).getOpposite() : null;
        if (a.blockedAbove(deck)) {
            skipBlockedShip(found);
            return true;
        }
        if (mc.player.isOnGround() && (horizontal(deck) > 12 || Math.abs(mc.player.getY()-deck.getY()) > 5)) {
            change(Phase.TAKEOFF);
            return true;
        }
        head = found; bay = room; frame = null; cutColumn = cutting = climbStep = null;
        sawWing = shaftOpen = false; wingDrop = null;
        missingTicks = frameHits = 0; lastFrameHit = -100;
        wingBaseline = a.carried(s -> s.isOf(Items.ELYTRA));
        beginLanding(deck,true);
        return true;
    }

    private void skipBlockedShip(BlockPos found) {
        Chat.info(label("blocked_ship",deck.getX(),deck.getY(),deck.getZ()));
        recordHead(point(found),aft);
        a.stopWalking();
        advance();
    }

    private boolean retryScan(BlockPos pos) {
        // Only discard a stale candidate after approaching its loaded chunk and retrying the deck scan.
        if (!pos.equals(target()) || !world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)) return false;
        var state = world.getBlockState(pos);
        if (activeHead() != null && ShipActions.isDragonHead(state)) {
            var room = ShipActions.treasureRoom(pos,state);
            if (!world.getChunkManager().isChunkLoaded(room.getX()>>4,room.getZ()>>4)) return false;
        }
        if (++scanTicks < 7) return false;
        var bow = activeHead();
        if (bow != null || realtime != null) Chat.info(label("missing_ship",pos.getX(),pos.getY(),pos.getZ()));
        if (bow != null) recordHead(bow,null);
        advance();
        return true;
    }

    private void setLandingTarget(Vec3d ground, boolean ship) {
        land = ground; approachLow = false; atShip = ship;
        approachOffset = ship ? shipLandingHeight.get() : supplyLandingHeight.get();
        approachPoint = ShipLanding.lock(land,approachOffset,mc.player.getEyeY());
        landingTicksLeft = 2400 + (int)(Math.max(mc.player.getEyeY(),approachPoint.y)-land.y) * 15;
    }

    private void beginLanding(BlockPos ground, boolean ship) {
        setLandingTarget(ground.toBottomCenterPos(),ship);
        landingAtBow = false;
        if (!atShip) Chat.info(label("landing",ground.getX(),ground.getY(),ground.getZ()));
        change(Phase.LAND);
    }

    private void returnToLanding() {
        a.stopWalking();
        walker.stop();
        releaseLedge();
        releaseJump();
        if (phase == Phase.BREAK_HEAD) mc.interactionManager.cancelBlockBreaking();
        recoveryLanding = null;
        returnToLaunch = false;
        approachLow = false;
        approachPoint = ShipLanding.lock(land,approachOffset,mc.player.getEyeY());
        // Keep the selected site and its remaining timeout through the entire retry.
        change(Phase.RETURN);
    }

    private void landingTimedOut() {
        releaseJump();
        if (landingAtBow) skipHead();
        else if (atShip && (serviceDetour || activeHead() == null)) fail("timeout","LAND");
        else if (atShip) {
            Chat.info(label("timeout","LAND"));
            recordHead(point(head),aft);
            a.stopWalking();
            advance();
        } else fail("timeout","LAND");
    }

    private void descend() {
        if (atShip && !landingAtBow && age % 10 == 1 && a.blockedAbove(deck)) {
            if (serviceDetour || activeHead() == null) { fail("no_site"); return; }
            skipBlockedShip(head);
            return;
        }
        double distance = mc.player.getEntityPos().subtract(land).horizontalLength();
        if (mc.player.isOnGround()) {
            if (landingAtBow) {
                walker.holdSneak();
                if (a.rocketActive() || !ShipWalker.still(true,mc.player.isSneaking(),mc.player.getVelocity())) {
                    groundTicks = 0;
                    return;
                }
                if (++groundTicks >= 5) {
                    landingAtBow = false;
                    change(Phase.HEAD);
                }
                return;
            }
            if (distance > 1.25 || Math.abs(mc.player.getY()-land.y) > 1) {
                groundTicks = 0;
                a.walk(BlockPos.ofFloored(land),0);
                return;
            }
            a.stopWalking();
            if (a.rocketActive() || mc.player.getVelocity().horizontalLength() > .05) {
                groundTicks = 0;
                return;
            }
            if (++groundTicks >= 10) {
                if (finishingRealtime) finishRealtime();
                else if (atShip && !serviceDetour && activeHead() != null) change(Phase.FRAME);
                else beginService();
            }
            return;
        }
        groundTicks = 0;
        if (landingAtBow && distance < .7 && mc.player.getY() < land.y+.6) walker.holdSneak();
        if (ShipLanding.enterLow(distance,mc.player.getEyeY(),land.y,approachOffset)) approachLow = true;
        // Once over the site, lower the lock with the player to avoid climbing back to the approach height.
        approachPoint = ShipLanding.lock(land,approachLow ? 0 : approachOffset,mc.player.getEyeY());
        float yaw = a.yawTo(approachPoint), pitch = a.pitchTo(approachPoint);
        if (mc.player.isGliding()) steerFlight(yaw, pitch,
                !approachLow && mc.player.getEyeY() < approachPoint.y-3 && age % 60 == 1);
        else RotationManager.steer(mc.player, yaw, pitch);
    }

    private void visitFrame() {
        if (!world.getChunkManager().isChunkLoaded(bay.getX()>>4,bay.getZ()>>4)) return;
        if (frame == null || frame.isRemoved()) {
            frame = world.getEntitiesByClass(ItemFrameEntity.class,new Box(bay).expand(head.equals(bay) ? 10 : 1),f -> true)
                    .stream().min(Comparator.comparingDouble(f -> f.getBlockPos().getSquaredDistance(bay))).orElse(null);
        }
        if (frame != null && aft == null) { aft = frame.getHorizontalFacing(); bay = frame.getBlockPos(); }
        boolean displayed = frame != null && frame.getHeldItemStack().isOf(Items.ELYTRA);
        if (wingDrop == null || !wingDrop.isAlive() || !wingDrop.getStack().isOf(Items.ELYTRA)) {
            wingDrop = world.getEntitiesByClass(ItemEntity.class,new Box(bay).expand(7,5,7),
                    e -> e.isAlive() && e.getStack().isOf(Items.ELYTRA)).stream()
                    .min(Comparator.comparingDouble(e -> e.squaredDistanceTo(bay.toCenterPos()))).orElse(null);
        }
        if (displayed || wingDrop != null) sawWing = true;
        boolean received = a.carried(s -> s.isOf(Items.ELYTRA)) > wingBaseline;
        if (!received && !displayed && wingDrop == null) {
            if (++missingTicks < (sawWing ? 100 : 30)) return;
            a.stopWalking(); releaseLedge();
            if (sawWing) fail("frame_receipt"); else finishShip();
            return;
        }
        missingTicks = 0;
        if (!received && a.find(ItemStack::isEmpty)<0) { fail("no_space"); return; }
        if (aft == null) { fail("hull_access"); return; }
        if (cutColumn == null && !shaftOpen) {
            cabinFloor = bay.offset(aft).down();
            cutColumn = a.cabinEntrance(cabinFloor,aft);
            if (cutColumn == null) { fail("hull_access"); return; }
            rimY = cutColumn.getY()+1;
        }
        // Levitation can put us back above the opening. Re-enter through the same hole.
        if (!received && shaftOpen && mc.player.getY() >= rimY-0.1) shaftOpen = false;
        if (!shaftOpen && !received) { openShaft(); return; }
        if (guard.engage(a,cabinFloor)) { releaseLedge(); return; }
        if (received) {
            a.stopWalking(); releaseLedge();
            if (stock.chests.get() && stock.loot.count() > 0) {
                chests = new ShipChests(a,stock,loot,bay,aft);
                change(Phase.CHESTS);
            } else exitCabin();
            return;
        }
        if (wingDrop != null) { releaseLedge(); a.followDrop(wingDrop); return; }
        Vec3d point = a.visiblePoint(frame);
        if (point == null) { releaseLedge(); a.walkInCabin(cabinFloor); return; }
        a.stopWalking(); releaseLedge();
        if (!a.aimed(point) || !(mc.crosshairTarget instanceof EntityHitResult hit) || hit.getEntity()!=frame) return;
        if (frameHits>0 && mc.player.age-lastFrameHit<30) return;
        if (frameHits>=3) { fail("frame_retained"); return; }
        mc.interactionManager.attackEntity(mc.player,frame);
        mc.player.swingHand(Hand.MAIN_HAND);
        lastFrameHit=mc.player.age; frameHits++;
        if (phase!=Phase.COLLECT) change(Phase.COLLECT);
    }

    private void visitChests() {
        if (mc.player.currentScreenHandler == mc.player.playerScreenHandler && guard.engage(a,cabinFloor)) return;
        if (!chests.tick()) return;
        if (chests.skipped) Chat.info(label("chest_skipped"));
        chests = null;
        exitCabin();
    }

    private void exitCabin() {
        returningToDeck = true;
        lastClimbProgress = 0;
        change(Phase.EXIT);
    }

    private void openShaft() {
        BlockPos floor = cutColumn.down(4);
        if (!world.getBlockState(floor).isSideSolidFullSquare(world,floor,Direction.UP)) { fail("hull_access"); return; }
        if (cutting != null) {
            if (!a.confirmed(BlockState::isAir)) {
                int pick = a.find(s -> s.isIn(ItemTags.PICKAXES));
                if (a.hull(cutting) && (pick<0 || a.equip(pick))) a.mine(cutting);
                return;
            }
            cutting = null;
        }
        if (!mc.player.isOnGround()) { releaseLedge(); return; }
        BlockPos top = cutColumn;
        while (top.getY()>floor.getY() && world.isAir(top)) top = top.down();
        if (top.equals(floor) && horizontal(top)<0.74 && Math.abs(mc.player.getY()-floor.getY()-1)<0.35) {
            releaseLedge(); a.stopWalking(); shaftOpen = true; return;
        }
        if (top.equals(floor) && mc.player.getY() >= rimY-0.05) {
            // Approach the rim first. A path to the cabin floor can go around the ship.
            BlockPos beside = a.besideOpening(cutColumn);
            if (beside == null) { fail("hull_access"); return; }
            if (horizontal(cutColumn)>1.2 || mc.player.getY()>rimY+0.1) {
                releaseLedge(); a.walkInCabin(beside);
            } else {
                a.stopWalking();
                if (!a.yaw(cutColumn.toCenterPos())) { releaseLedge(); return; }
                movingToLedge = true;
                a.sneak(false); mc.options.forwardKey.setPressed(true);
            }
            return;
        }
        if (horizontal(top)>0.7 || Math.abs(mc.player.getY()-top.getY()-1)>0.6) {
            releaseLedge(); a.walkInCabin(top.up()); return;
        }
        a.stopWalking();
        if (!edgeTo(top.up().toBottomCenterPos(),0.15)) return;
        if (top.equals(floor) || !a.hull(top)) { fail("hull_access"); return; }
        int pick = a.find(s -> s.isIn(ItemTags.PICKAXES));
        if (pick>=0 && !a.equip(pick)) return;
        cutting = top; a.watch(top); a.mine(top);
    }

    private boolean edgeTo(Vec3d point,double tolerance) {
        if (Math.hypot(mc.player.getX()-point.x,mc.player.getZ()-point.z) <= tolerance) {
            releaseLedge(); return true;
        }
        if (!a.yaw(point)) { releaseLedge(); return false; }
        movingToLedge = true;
        a.sneak(true); mc.options.forwardKey.setPressed(true);
        return false;
    }

    private void releaseLedge() {
        if (!movingToLedge) return;
        movingToLedge = false;
        a.sneak(false); mc.options.forwardKey.setPressed(false);
    }


    private void collectHead() {
        if (a.count(s -> s.isOf(Items.DRAGON_HEAD)) > baseline) {
            if (mc.player.isOnGround()) finishHead();
            else walker.holdSneak();
            return;
        }
        if (ShipActions.isDragonHead(world.getBlockState(head))) {
            walker.stop();
            change(Phase.HEAD);
            return;
        }
        if (age > 120) { skipHead(); return; }
        if (age < 12) { walker.holdSneak(); return; }
        var drop = a.newDrop(head,s -> s.isOf(Items.DRAGON_HEAD));
        if (drop == null || !drop.isOnGround() || drop.getY() < head.getY()-1) {
            walker.holdSneak();
            return;
        }
        if (walkToHead(drop.getEntityPos(),null) == ShipWalker.Result.FAILED) skipHead();
    }
    private void beginService() {
        a.stopWalking();
        if (!atShip && trip.placed == null) {
            var bow = a.serviceBow(trip);
            if (bow != null) {
                // These coordinates belong to the previous ship. Leave the new
                // route target untouched, including an already locked live head.
                head = bow.head();
                aft = bow.aft();
                bay = bow.room();
                serviceDetour = true;
                flyToServiceDeck();
                return;
            }
        }
        service = new ShipService(this,a);
        change(Phase.SERVICE);
    }

    private void flyToServiceDeck() {
        deck = a.shipDeck(head,bay);
        if (deck == null || a.blockedAbove(deck)) { fail("no_site"); return; }
        if (a.carried(s -> s.isOf(Items.FIREWORK_ROCKET)) == 0) { fail("deck_rocket"); return; }
        Chat.info(label("fly_to_deck"));
        beginLanding(deck,true);
        returnToLanding();
    }
    private boolean beginQuarry() {
        quarry = ShipQuarry.tryStart(a);
        if (quarry == null) return false;
        a.stopWalking();
        change(Phase.QUARRY);
        Chat.info(label("quarry_start",stock.mineBlocks.get().intValue()));
        return true;
    }
    private void mineBlocks() {
        if (!quarry.tick(guard.combatBusy())) return;
        String problem = quarry.problem;
        quarry.stop();
        quarry = null;
        if (problem != null) fail(problem);
        else resumeRoute();
    }
    private void resumeRoute() {
        if (realtime != null) change(Phase.FIND_SHIP);
        else if (trip.next >= trip.route.size()) { Chat.info(label("complete")); setEnabled(false); }
        else if (!resumePastHandledStops()) change(mc.player.isGliding() ? Phase.TAKEOFF : Phase.START);
    }
    private void afterService() {
        if (serviceDetour) {
            serviceDetour = atShip = false;
            head = bay = deck = null;
            aft = null;
            resumeRoute();
            return;
        }
        if (!atShip) {
            if (!beginQuarry()) resumeRoute();
            return;
        }
        if (activeHead() == null) change(Phase.EXIT);
        else finishShip();
    }
    private void finishShip() {
        a.stopWalking(); walker.stop(); bowFlights = 0; trackingHeadDrop = landingAtBow = false;
        activeHeadRoute = stock.headRoute.get();
        if (stock.heads.get() && ShipActions.isDragonHead(world.getBlockState(head))) change(Phase.HEAD);
        else finishHead();
    }

    private void finishHead() {
        walker.stop();
        recordHead(point(head),aft);
        persist();
        change(Phase.EXIT);
    }

    private void skipHead() {
        Chat.info(label(phase == Phase.PICK_HEAD ? "head_not_collected" : "head_unreachable"));
        releaseJump();
        a.stopWalking(); landingAtBow = false; finishHead();
    }
    private void reachHead() {
        var state = world.getBlockState(head);
        if (!ShipActions.isDragonHead(state)) {
            // The server can complete the last hit while we are flying back.
            if (trackingHeadDrop) change(Phase.PICK_HEAD);
            else finishHead();
            return;
        }
        Vec3d target = skullTop(state);
        if (target == null) { fail("no_site"); return; }
        if (mc.player.isOnGround() && ShipWalker.onSkull(mc.player.getEntityPos(),target)) {
            a.stopWalking();
            walker.holdSneak();
            if (!ShipWalker.still(true,mc.player.isSneaking(),mc.player.getVelocity())) groundTicks = 0;
            else groundTicks++;
            if (groundTicks < 5) return;
            a.watch(head.down());
            supportBlock = null;
            supportAim = null;
            change(Phase.SUPPORT);
            return;
        }
        groundTicks = 0;
        BlockPos mount = state.isOf(Blocks.DRAGON_WALL_HEAD)
                ? head.offset(state.get(WallSkullBlock.FACING).getOpposite()) : head;
        if (walkToHead(target,mount) != ShipWalker.Result.FAILED) return;
        if (activeHeadRoute == HeadRoute.MINE_THROUGH || bowFlights++ >= 2) { skipHead(); return; }
        flyToBow(true);
    }

    private void flyToBow(boolean fromDeck) {
        var state = world.getBlockState(head);
        Vec3d skull = ShipActions.isDragonHead(state) ? skullTop(state) : null;
        setLandingTarget(skull != null ? skull : head.toBottomCenterPos(),true);
        landingAtBow = true;
        returnToLanding();
        returnToLaunch = fromDeck;
    }

    private void workOnHead() {
        walker.holdSneak();
        var state = world.getBlockState(head);
        if (!ShipActions.isDragonHead(state)) {
            if (phase == Phase.BREAK_HEAD) breakHead();
            else change(Phase.HEAD);
            return;
        }
        Vec3d target = skullTop(state);
        if (target == null || !ShipWalker.onSkull(mc.player.getEntityPos(),target)
                || !ShipWalker.still(mc.player.isOnGround(),mc.player.isSneaking(),mc.player.getVelocity())) {
            if (phase == Phase.BREAK_HEAD) mc.interactionManager.cancelBlockBreaking();
            change(Phase.HEAD);
            return;
        }
        if (phase == Phase.SUPPORT) support();
        else breakHead();
    }

    private Vec3d skullTop(BlockState state) {
        var shape = state.getCollisionShape(world,head);
        if (shape.isEmpty()) return null;
        var bounds = shape.getBoundingBox().offset(head);
        var center = bounds.getCenter();
        if (state.isOf(Blocks.DRAGON_WALL_HEAD))
            center = center.add(Vec3d.of(state.get(WallSkullBlock.FACING).getVector()).multiply(.22));
        return new Vec3d(center.x,bounds.maxY,center.z);
    }

    private ShipWalker.Result walkToHead(Vec3d target, BlockPos mount) {
        return walker.tick(target,mount,activeHeadRoute == HeadRoute.MINE_THROUGH ? this::canCutBow : null);
    }

    private boolean canCutBow(BlockPos pos) {
        return a.hull(pos) && !pos.equals(head.down()) && (aft == null || !pos.equals(head.offset(aft)));
    }
    private void support() {
        BlockPos below = head.down();
        if (supportBlock == null && world.getBlockState(below).isSideSolidFullSquare(world,below,Direction.UP)
            || supportBlock != null && a.confirmed(s -> s.isOf(supportBlock))) {
            a.watch(head);
            if (!trackingHeadDrop) {
                a.expectDrop(head,s -> s.isOf(Items.DRAGON_HEAD));
                baseline = a.count(s -> s.isOf(Items.DRAGON_HEAD));
                trackingHeadDrop = true;
            }
            change(Phase.BREAK_HEAD); return;
        }
        if ((supportAim == null && age % 12 != 1) || !a.canRetryPlacement()) return;
        Block block = a.findSupport();
        if (block == null) { fail("no_support"); return; }
        if (!a.equipMatching(stack -> a.supportBlock(stack)==block)) {
            supportAim = null;
            return;
        }
        if (!world.getBlockState(below).isReplaceable()) { fail("no_site"); return; }
        BlockHitResult hit = a.supportHit(head);
        if (hit == null) { fail("no_site"); return; }
        // START_CLIENT_TICK runs before vanilla sends the new view angles.
        BlockHitResult actual = a.aimedSupport(head,supportAim,hit);
        if (actual == null) {
            supportAim = a.face(hit.getPos()) ? hit : null;
            return;
        }
        supportAim = null;
        if (a.interact(actual)) { supportBlock = block; a.sent(); }
    }

    private boolean climbOut() {
        if (cutColumn == null) return false;
        if (climbStep != null && a.confirmed(s -> s.isOf(climbBlock))) {
            releaseJump();
            climbStep = null;
            lastClimbProgress = age;
            return true;
        }
        // This also bounds stuck alignment, missed jump windows and missing block updates.
        if (age-lastClimbProgress > 180) return walkOutOfCabin();
        if (climbStep != null) {
            // Never build on a client prediction or resend while the server is deciding.
            if (!world.isAir(climbStep) || !a.canRetryPlacement()) { releaseJump(); return true; }
            boolean grounded = mc.player.isOnGround();
            if (grounded) {
                if (climbAttempts >= 4) return walkOutOfCabin();
                if (!edgeTo(climbStep.toBottomCenterPos(),0.16)) return true;
                placedThisJump = false;
            } else releaseJump();
            // Another module can change slots after takeoff. Reacquire the intended
            // material in midair, before consuming a placement attempt.
            if (placedThisJump) return true;
            if (!a.equipMatching(stack -> a.supportBlock(stack)==climbBlock)) {
                releaseJump();
                if (grounded && a.find(stack -> a.supportBlock(stack)==climbBlock)<0) climbStep = null;
                return true;
            }
            if (!a.lookDown()) { releaseJump(); return true; }
            if (grounded) pressJump();
            // Aim vertically from takeoff. Near the apex even the preceding movement
            // update has cleared the block, so the server can place it under our feet.
            double height = mc.player.getBoundingBox().minY-climbStep.getY();
            if (height < 1.15 || mc.player.getVelocity().y < -0.08 || horizontal(climbStep)>0.29) return true;
            if (!(mc.player.raycast(mc.player.getBlockInteractionRange(),1,false) instanceof BlockHitResult hit)
                    || hit.getSide()!=Direction.UP || !hit.getBlockPos().equals(climbStep.down())) return true;
            if (a.supportBlock(mc.player.getMainHandStack()) != climbBlock) return true;
            placedThisJump = true;
            climbAttempts++;
            if (a.interact(hit)) a.sent();
            return true;
        }
        if (!mc.player.isOnGround()) return true;
        if (mc.player.getY() >= rimY-0.05) {
            a.stopWalking();
            BlockPos exit = world.isAir(cutColumn) ? a.besideOpening(cutColumn) : cutColumn.up();
            if (exit == null) return walkOutOfCabin();
            deck = exit;
            cutColumn = null;
            return false;
        }
        BlockPos top = cutColumn;
        while (top.getY()>cabinFloor.getY()-1 && world.isAir(top)) top = top.down();
        Block material = a.findSupport();
        if (material == null) return walkOutOfCabin();
        if (horizontal(cutColumn)>0.75 || Math.abs(mc.player.getY()-top.getY()-1)>0.4) {
            releaseLedge(); a.walkInCabin(top.up()); return true;
        }
        a.stopWalking();
        if (!edgeTo(top.up().toBottomCenterPos(),0.16)) return true;
        climbStep = top.up();
        climbBlock = material;
        climbAttempts = 0;
        placedThisJump = false;
        a.watch(climbStep);
        return true;
    }

    private boolean walkOutOfCabin() {
        releaseJump();
        releaseLedge();
        a.stopWalking();
        deckSites = ShipActions.deckSites(cutColumn,deck,a::hull,a::clearSpace);
        climbStep = cutColumn = null;
        climbBlock = null;
        deckWalkTicks = 0;
        if (deckSites.isEmpty()) { fail("pillar_failed"); return true; }
        Chat.info(label("walk_to_deck"));
        return true;
    }

    private void checkCabinOnResume() {
        if (activeHead() == null || !mc.player.isOnGround()) return;
        BlockPos bow = target();
        if (horizontal(bow)>14 || mc.player.getY()>=bow.getY() || mc.player.getY()<bow.getY()-5) return;
        var state = world.getBlockState(bow);
        if (!state.isOf(Blocks.DRAGON_WALL_HEAD)) return;
        BlockPos room = ShipActions.treasureRoom(bow,state);
        BlockPos roof = room.offset(state.get(WallSkullBlock.FACING).getOpposite()).up(2);
        if (horizontal(roof)>5 || !a.hull(roof) || !a.hull(room.up(5))) return;
        // A restart loses the original shaft and the held block. Rejoin the deck
        // before looking for a place to unpack cargo or launch from the cabin.
        deckSites = ShipActions.deckSites(roof,room.up(6),a::hull,a::clearSpace);
        deckWalkTicks = 0;
        if (!deckSites.isEmpty()) Chat.info(label("walk_to_deck"));
    }

    private boolean reachDeck() {
        if (mc.player.isOnGround() && deckSites.contains(mc.player.getBlockPos())) {
            a.stopWalking();
            if (returningToDeck) deck = mc.player.getBlockPos();
            deckSites = List.of();
            return true;
        }
        if (++deckWalkTicks > 480) { fail("pillar_failed"); return false; }
        // Prefer the stairs. A partial pillar may require the user's normal path settings.
        if (deckWalkTicks == 181) a.stopWalking();
        a.walkToAny(deckSites,deckWalkTicks <= 180);
        return false;
    }

    private void breakHead() {
        if (a.confirmed(BlockState::isAir)) { change(Phase.PICK_HEAD); return; }
        if (ShipActions.isDragonHead(world.getBlockState(head)) && world.getBlockState(head.down()).isSideSolidFullSquare(world,head.down(),Direction.UP)) a.mine(head);
    }
    private void leave() {
        if (returningToDeck) {
            if (climbOut()) return;
            releaseJump(); releaseLedge();
            if (horizontal(deck)>1.1 || Math.abs(mc.player.getY()-deck.getY())>1 || !mc.player.isOnGround()) {
                a.walk(deck,0); return;
            }
            a.stopWalking(); returningToDeck = false; beginService(); return;
        }
        // A batch may have filled after PICK_HEAD, including a manual inventory
        // change. The single block below the head cannot support a box or a walk back.
        if (mc.player.isOnGround() && head != null && horizontal(head) < 4 && service.needsMisc()) {
            flyToServiceDeck();
            return;
        }
        var top = a.surface(mc.player.getBlockX(),mc.player.getBlockZ());
        if (deck != null && top != null && top.getY() >= mc.player.getY()+1) {
            a.walk(deck,0); return;
        }
        // A head can finish the batch on the very last ship of a route.
        if (mc.player.isOnGround() && service.needsMisc()) { beginService(); return; }
        a.stopWalking(); advance();
    }
    private boolean resumePastHandledStops() {
        if (!trip.skipHandledStops()) return false;
        persist();
        if (trip.next<trip.route.size()) return false;
        Chat.info(label("complete"));
        setEnabled(false);
        return true;
    }

    private void advance() {
        landingAtBow = false;
        Phase airborne = phase == Phase.EXIT ? Phase.TAKEOFF : Phase.CRUISE;
        scanTicks = 0; atShip = false; deck = head = bay = null; frame = null;
        if (realtime != null) {
            realtime.finish();
            persist();
            change(Phase.FIND_SHIP);
            return;
        }
        // Catch ships loaded during landing, service or departure before consuming the waypoint.
        discoverNearby();
        if (!trip.advanceIfEmpty()) {
            trip.selectHead(point(mc.player.getBlockPos()));
            persist();
            announceShip();
            change(mc.player.isGliding() ? airborne : Phase.START);
            return;
        }
        persist();
        if (trip.next == trip.route.size()) { Chat.info(label("complete")); setEnabled(false); }
        else {
            Chat.info(label("next",trip.next+1,trip.route.size()));
            change(mc.player.isGliding() ? airborne : Phase.TAKEOFF);
        }
    }

    public void attackedBy(ShulkerEntity shulker) {
        if (inCabin()) guard.attackedBy(shulker);
    }
    public void block(BlockPos pos,BlockState state) { if (a != null) a.update(pos,state); }
    public void acknowledged(int sequence) { if (a != null) a.ack(sequence); }
    public boolean openShipChest(net.minecraft.screen.ScreenHandlerType<?> type,int id) {
        if (phase == Phase.SERVICE) return service.open(type,id);
        return chests != null && chests.open(type,id);
    }
    public boolean needsHand() {
        return enabled() && mc != null && mc.world == world && recoveryLanding == null
                && phase == Phase.SERVICE && service.needsHand();
    }
    public void contents(int syncId) {
        if (chests != null) chests.received(syncId);
        else if (phase == Phase.SERVICE) service.received(syncId);
    }
    public boolean minedThisTick() { return enabled() && a != null && a.minedThisTick; }
}
