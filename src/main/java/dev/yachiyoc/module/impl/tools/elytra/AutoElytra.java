package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.Chat;
import dev.yachiyoc.render.Render3DCallbacks;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.NoticeScreen;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EquipmentSlot;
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
import java.util.concurrent.CompletableFuture;

public final class AutoElytra extends Module {
    private static final String ID = "auto_elytra";
    private enum Flight { ROCKET_GLIDE, PITCH40 }
    private enum Phase { START, TAKEOFF, CRUISE, LAND, FRAME, COLLECT, SERVICE, HEAD, SUPPORT, BREAK_HEAD, PICK_HEAD, EXIT }
    private final EnumSetting<ShipRoute.Algorithm> algorithm = add(new EnumSetting<>(ID,"algorithm",ShipRoute.Algorithm.class,ShipRoute.Algorithm.BALANCED));
    private final StringSetting source = add(new StringSetting(ID,"source",""));
    private final BoolSetting revisit = add(new BoolSetting(ID,"revisit",false));
    private final BoolSetting showRoute = add(new BoolSetting(ID,"show_route",true));
    private final BoolSetting showLanding = add(new BoolSetting(ID,"show_landing",true));
    private final BoolSetting showFlightPaths = add(new BoolSetting(ID,"show_flight_paths",true));
    private final EnumSetting<Flight> flight = add(new EnumSetting<>(ID,"flight",Flight.class,Flight.ROCKET_GLIDE));
    final DoubleSetting low = number("low",180,60,1000), high = number("high",350,100,1500);
    final DoubleSetting angle = number("angle",10,1,35), climbAngle = number("climb_angle",65,30,85);
    private final DoubleSetting rocketInterval = add(new DoubleSetting(ID,"rocket_interval",0.5,0,10,0.1));
    private final DoubleSetting shipLandingHeight = number("landing_height",20,0,256);
    private final DoubleSetting supplyLandingHeight = number("supply_landing_height",35,0,256);
    final DoubleSetting minDur = number("durability",40,5,95), minRocket = number("rockets",32,1,256),
            minFood = number("food",16,0,192), minTotem = number("totems",1,0,10), minXp = number("xp",0,0,192);
    final StringSetting cargoName = add(new StringSetting(ID,"cargo_name","鞘翅盒子")),
            supplyName = add(new StringSetting(ID,"supply_name","补给盒"));
    final BoolSetting heads = add(new BoolSetting(ID,"heads",false));
    private final ExpeditionLog log = new ExpeditionLog(FabricLoader.getInstance().getConfigDir());
    private final ShipOverlay overlay = new ShipOverlay();
    private final FlightPreview flightPreview = new FlightPreview();
    private ClientWorld previewWorld;
    private ExpeditionLog.Trip preview;
    ExpeditionLog.Trip trip;
    private MinecraftClient mc;
    private ClientWorld world;
    private Phase phase;
    private ShipActions a;
    private ShipService service;
    private ItemFrameEntity frame;
    private ItemEntity wingDrop;
    private BlockPos land, deck, head, bay;
    private Vec3d approachPoint;
    private int landingTimeout;
    private double approachOffset;
    private int age, groundTicks, baseline, generation, repairSearch, scanTicks;
    private boolean climbing, pitchUp, approachLow, atShip, calculating;
    private float plannedCruisePitch;
    private ShipWalker walker;
    private ShipTakeoff departure;
    private final Map<Long,List<Box>> flightTiles = new HashMap<>();
    private int flightQueries;
    private final FlightAvoidance flightAvoidance = new FlightAvoidance(this::predictedSpaceClear,
            p -> world.getChunkManager().isChunkLoaded(MathHelper.floor(p.x)>>4,MathHelper.floor(p.z)>>4));
    private boolean takeoffJump;
    private Block supportBlock;
    private BlockPos cutColumn, cutting, liftAnchor, bowApproach, climbStep;
    private BlockPos cabinFloor;
    private Direction aft;
    private ShipGuard guard;
    private int rimY;
    private int wingBaseline, frameHits, lastFrameHit, missingTicks;
    private boolean sawWing, shaftOpen;
    private int climbAttempts;
    private Block climbBlock;
    private int liftTicks;
    private boolean recoveringLift, movingToLedge, returningToDeck, landingAtBow, returnToLaunch;
    private int bowFlights;

    public AutoElytra() {
        super(ID, ModuleCategory.TOOLS);
        var calculate = add(new ButtonSetting(ID,"calculate",this::calculate,() -> label("calculate")));
        group("elytra_route",calculate,source,algorithm,revisit,showRoute);
        group("elytra_flight",flight,high,low,climbAngle,rocketInterval,angle,shipLandingHeight,supplyLandingHeight,showLanding,showFlightPaths);
        showFlightPaths.description(() -> label("flight_path_colors"));
        group("elytra_stock",minRocket,minFood,minTotem,minXp,minDur,cargoName,supplyName,heads);
        group("elytra_data",
                add(new ButtonSetting(ID,"open_data",this::openData,() -> label("open"))),
                add(new ButtonSetting(ID,"data_summary",this::showData,() -> label("view"))),
                clearButton(ExpeditionLog.Clear.QUEUE),clearButton(ExpeditionLog.Clear.ROUTE),
                clearButton(ExpeditionLog.Clear.STOPS),clearButton(ExpeditionLog.Clear.HEADS),
                clearButton(ExpeditionLog.Clear.ALL));
        angle.visibleWhen(() -> flight.get() == Flight.ROCKET_GLIDE);
        ClientTickEvents.START_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client) -> { if (enabled()) setEnabled(false); });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> { if (enabled()) setEnabled(false); });
        Render3DCallbacks.register(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null || client.world == null || client.world != previewWorld) return;
            overlay.draw(client, showRoute.get() ? preview : null,
                    showLanding.get() && phase == Phase.LAND && world == client.world ? land : null, approachPoint,
                    showRoute.get() && walker != null ? walker.remaining() : List.of(),
                    enabled() && showFlightPaths.get() && world == client.world ? flightPreview : null);
        });
    }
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
    private Path sourcePath(MinecraftClient c) throws IOException {
        Path base = c.runDirectory.toPath();
        if (!source.get().isBlank()) return base.resolve(source.get().strip()).normalize();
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
        if (!inEnd(c)) { Chat.error(label("end")); return; }
        if (enabled() || calculating) { Chat.error(label("busy")); return; }
        try {
            String key = scope(c);
            Path file = sourcePath(c);
            boolean includeCompleted = revisit.get();
            Set<Long> visited = includeCompleted ? Set.of() : Set.copyOf(log.trip(key).visited);
            var start = point(c.player.getBlockPos());
            var method = algorithm.get();
            var currentWorld = c.world;
            int attempt = ++generation;
            calculating = true;
            CompletableFuture.supplyAsync(() -> {
                try {
                    var stops = ShipRoute.read(file);
                    stops.removeIf(p -> visited.contains(p.column()));
                    return ShipRoute.plan(start,stops,method);
                }
                catch (IOException e) { throw new UncheckedIOException(e); }
            }).whenComplete((points,error) -> c.execute(() -> {
                if (attempt != generation) return;
                calculating = false;
                if (currentWorld != c.world) return;
                if (error != null || points.isEmpty()) { Chat.error(label("no_points",file)); return; }
                try {
                    var t = log.trip(key);
                    t.plan(points,start,includeCompleted); log.save();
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
        try {
            trip = log.trip(scope(mc));
            if (trip.placed==null && resumePastHandledStops()) return;
        }
        catch (Exception e) { fail("io",e.getMessage()); return; }
        if (calculating || trip.route == null || trip.next < 0 || trip.next >= trip.route.size()) { fail("need_route"); return; }
        if (!FabricLoader.getInstance().isModLoaded("baritone-meteor") && !FabricLoader.getInstance().isModLoaded("baritone")) { fail("baritone"); return; }
        if (high.get() <= low.get()+20) { fail("heights"); return; }
        if (cargoName.get().isBlank() || supplyName.get().isBlank() || cargoName.get().equals(supplyName.get())) { fail("names"); return; }
        world = mc.world; a = new ShipActions(mc); walker = new ShipWalker(a); service = new ShipService(this,a);
        climbing = true; pitchUp = false; atShip = false;
        head = land = deck = bay = null; frame = null;
        recoveringLift = returningToDeck = landingAtBow = returnToLaunch = false;
        cutColumn = cutting = bowApproach = climbStep = null;
        guard = new ShipGuard(mc);
        repairSearch = scanTicks = 0;
        if (trip.activeHead == null && !trip.pendingHeads.isEmpty()) {
            trip.selectHead(point(mc.player.getBlockPos()));
            try { log.save(); } catch (IOException e) { fail("io",e.getMessage()); return; }
        }
        change(trip.placed != null ? Phase.SERVICE : Phase.START);
        Chat.info(label("started",trip.next+1,trip.route.size()));
    }
    @Override public void onDisable() {
        flightPreview.clear();
        if (a != null) {
            if (guard != null) guard.release();
            releaseJump();
            walker.stop();
            releaseLedge();
            a.stopWalking();
            if (mc.player != null && mc.world == world) {
                if (service != null) service.close();
                if (mc.interactionManager != null && (cutting != null || phase == Phase.BREAK_HEAD || service != null && service.step == ShipService.Step.BREAK))
                    mc.interactionManager.cancelBlockBreaking();
            }
        }
        walker = null; a = null; world = null; phase = null; service = null;
    }
    void persist() { try { log.save(); } catch (IOException e) { throw new UncheckedIOException(e); } }
    void fail(String key,Object... args) {
        var message = label(key,args);
        if (a != null && trip != null && trip.placed != null) {
            var p = trip.placed;
            Chat.error(label("paused_at",message,p.x(),p.y(),p.z()));
        } else Chat.error(message);
        setEnabled(false);
    }
    private void change(Phase p) {
        if (phase != Phase.TAKEOFF || p != Phase.CRUISE) {
            flightAvoidance.reset();
            flightPreview.clear();
        }
        phase = p; age = groundTicks = 0;
        departure = null;
        if (p == Phase.CRUISE) plannedCruisePitch = mc.player.getPitch();
        if (guard != null && p != Phase.FRAME && p != Phase.COLLECT) guard.reset();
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
        try {
            flightPreview.clear();
            a.updateRocketBoost();
            if (recoverFromLift()) return;
            age++;
            if ((atShip || trip.activeHead != null) && mc.player.age % 60 == 0 && discoverNearby()) persist();
            if (age > 1800 && phase != Phase.CRUISE && phase != Phase.SERVICE && phase != Phase.LAND) {
                if (phase == Phase.HEAD || landingAtBow) { skipHead(); return; }
                fail("timeout",phase.name()); return;
            }
            if (age == 1 && (phase == Phase.START || phase == Phase.SERVICE)
                    && mc.currentScreen != null && mc.currentScreen.getClass().getName().startsWith("dev.yachiyoc.ui.")) mc.setScreen(null);
            switch (phase) {
                case START -> start();
                case TAKEOFF -> takeoff();
                case CRUISE -> cruise();
                case LAND -> descend();
                case FRAME -> visitFrame();
                case COLLECT -> visitFrame();
                case SERVICE -> { if (service.tick()) afterService(); }
                case HEAD -> reachHead();
                case SUPPORT -> support();
                case BREAK_HEAD -> breakHead();
                case PICK_HEAD -> collectHead();
                case EXIT -> leave();
            }
        } catch (RuntimeException e) {
            fail("io",e.toString());
        }
    }

    private boolean recoverFromLift() {
        boolean lifted = mc.player.hasStatusEffect(StatusEffects.LEVITATION);
        if (!lifted && !recoveringLift) return false;
        if (!recoveringLift) {
            guard.release();
            recoveringLift = true; liftTicks = 0;
            liftAnchor = (phase == Phase.SERVICE && mc.player.isOnGround()) ? mc.player.getBlockPos()
                    : atShip && deck != null ? deck : phase == Phase.LAND ? land : mc.player.getBlockPos();
            if ((phase == Phase.FRAME || phase == Phase.COLLECT) && cutColumn != null)
                liftAnchor = horizontal(cutColumn) < 1 ? cutColumn : mc.player.getBlockPos();
            if (phase == Phase.SERVICE && service.pos != null && liftAnchor.getSquaredDistance(service.pos) > 36)
                liftAnchor = service.pos;
            a.stopWalking(); releaseJump(); walker.stop(); releaseLedge();
            mc.interactionManager.cancelBlockBreaking();
            if (phase == Phase.SERVICE) service.interruptedByLift();
        }
        if (!lifted && mc.player.isOnGround()) {
            releaseJump(); releaseLedge(); recoveringLift = false; groundTicks = 0;
            if (phase == Phase.SUPPORT || phase == Phase.BREAK_HEAD) {
                if (phase == Phase.BREAK_HEAD && a.confirmed(BlockState::isAir)) {
                    walker.stop(); change(Phase.PICK_HEAD);
                } else if (ShipActions.isDragonHead(world.getBlockState(head))) {
                    bowApproach = null; change(Phase.HEAD);
                }
            }
            return false;
        }
        liftTicks++;
        if (lifted) {
            // Stay over the ship while vertical movement is controlled by the status effect.
            if (horizontal(liftAnchor) > 1 && (atShip || phase == Phase.SERVICE || phase == Phase.LAND)) {
                a.yaw(liftAnchor.toCenterPos()); movingToLedge = true; mc.options.forwardKey.setPressed(true);
            } else releaseLedge();
            return true;
        }
        releaseLedge();
        if (mc.player.isGliding()) {
            releaseJump();
            if (phase == Phase.CRUISE || phase == Phase.TAKEOFF) { recoveringLift = false; return false; }
            a.yaw(liftAnchor.toCenterPos()); mc.player.setPitch(0);
        } else if (mc.player.getVelocity().y < 0 && (mc.player.getY() > liftAnchor.getY()+3 || !atShip)) {
            takeoffJump = true; mc.options.jumpKey.setPressed(liftTicks%6 < 2);
        }
        return true;
    }
    private BlockPos target() {
        var p = trip.activeHead != null ? trip.activeHead : trip.route.get(trip.next);
        return new BlockPos(p.x(),p.y(),p.z());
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
    private boolean needsService() { return a.durability() < minDur.get() || service.shortage(false) != null
            || a.find(ShipActions::looseWing) >= 0 || a.find(s -> service.cargo(s) && !service.room(s)) >= 0; }
    private void start() {
        if (!mc.player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA)) {
            int wing = a.find(s -> s.isOf(Items.ELYTRA) && s.getDamage() < s.getMaxDamage()-1);
            if (wing < 0) { fail("wear"); return; }
            if (age % 10 == 1 && a.equip(wing)) mc.interactionManager.interactItem(mc.player,Hand.MAIN_HAND);
            return;
        }
        if (needsService() && mc.player.isOnGround()) { beginService(); return; }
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
        if (landingAtBow && returnToLaunch) {
            if (horizontal(deck)>0.8 || Math.abs(mc.player.getY()-deck.getY())>0.75 || !mc.player.isOnGround()) {
                a.walk(deck,0); return;
            }
            a.stopWalking(); returnToLaunch = false;
        }
        boolean grounded = mc.player.isOnGround();
        boolean gliding = mc.player.isGliding();
        if (!landingAtBow && grounded && needsService()) { releaseJump(); beginService(); return; }
        if (landingAtBow && gliding && !flightAvoidance.followingRoute() && mc.player.getY() >= bowApproach.getY()+12) {
            releaseJump(); beginLanding(bowApproach,true); return;
        }

        if (departure == null) departure = new ShipTakeoff(this::flightSpaceClear);
        Vec3d toward = landingAtBow ? deck.toCenterPos().subtract(head.toCenterPos())
                : target().toCenterPos().subtract(mc.player.getEntityPos());
        float targetYaw = toward.horizontalLengthSquared() < 1e-6 ? mc.player.getYaw()
                : (float)Math.toDegrees(Math.atan2(-toward.x, toward.z));
        float climbPitch = landingAtBow ? -70 : -climbAngle.get().floatValue();
        var body = mc.player.getBoundingBox();
        var velocity = mc.player.getVelocity();
        if (departure.landedBackThreeTimes(body,grounded)) { fail("takeoff_stalled"); return; }
        float cruisePitch = mc.player.getY() >= high.get() && flight.get() == Flight.ROCKET_GLIDE
                ? angle.get().floatValue() : climbPitch;
        if (grounded) {
            if (!a.rocketReady(rocketInterval.get())) { releaseJump(); return; }
            var course = departure.choose(body,velocity,targetYaw,climbPitch,true,showFlightPaths.get() ? flightPreview : null);
            if (course==null) { fail("takeoff_blocked"); return; }
            mc.player.setYaw(course.yaw());
            mc.player.setPitch(course.pitch());
            takeoffJump=true;
            mc.options.jumpKey.setPressed(true);
            return;
        }
        releaseJump();
        if (!gliding && !a.openWings()) return;
        if (!landingAtBow && departure.canJoinCruise(body,velocity,targetYaw,cruisePitch,flightAvoidance.followingRoute())) {
            climbing=true;
            change(Phase.CRUISE);
            cruise();
            return;
        }
        mc.player.setYaw(targetYaw);
        mc.player.setPitch(landingAtBow ? climbPitch : cruisePitch);
        steerFlight(mc.player.getPitch()<0);
    }
    private boolean flightSpaceClear(Box box) {
        return world.isRegionLoaded(MathHelper.floor(box.minX), MathHelper.floor(box.minZ),
                        MathHelper.floor(box.maxX), MathHelper.floor(box.maxZ))
                && !world.getBlockCollisions(mc.player, box).iterator().hasNext();
    }

    private boolean ignoreLandingShape(Box bounds) {
        if (phase!=Phase.LAND || !approachLow || !atShip || landingAtBow || aft==null
                || !land.equals(deck) || !deck.equals(head.offset(aft,7).up(3))) return false;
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
    private void releaseJump() {
        if (takeoffJump) mc.options.jumpKey.setPressed(false);
        takeoffJump = false;
    }

    private void cruise() {
        if (!mc.player.isGliding()) { change(Phase.START); return; }
        BlockPos p = target();
        if (needsService()) {
            if (repairSearch-- <= 0) {
                repairSearch = 60;
                BlockPos ground = a.landingSite();
                if (ground != null) { beginLanding(ground,false); return; }
            }
        } else if (horizontal(p) <= (mc.options.getViewDistance().getValue()+1)*16 + 84) {
            boolean scanning = age % 10 == 0;
            if (scanning && tryShipLanding()) return;
            if (horizontal(p) <= 32 && world.getChunkManager().isChunkLoaded(p.getX()>>4,p.getZ()>>4)) {
                if (scanning && retryScan(p)) return;
                a.yaw(p.toCenterPos()); mc.player.setPitch(0); steerFlight(false); return;
            }
        }
        a.yaw(p.toCenterPos());
        boolean boost;
        if (flight.get() == Flight.ROCKET_GLIDE) {
            if (mc.player.getY() <= low.get()) climbing = true;
            if (mc.player.getY() >= high.get()) climbing = false;
            mc.player.setPitch(climbing ? -climbAngle.get().floatValue() : angle.get().floatValue());
            boost = climbing;
        } else if (climbing && mc.player.getY() < high.get()) {
            mc.player.setPitch(-climbAngle.get().floatValue());
            boost = true;
        } else {
            climbing = false;
            float pitch = plannedCruisePitch;
            if (mc.player.getY() <= low.get() && pitch >= 32) pitchUp = true;
            if (pitch <= -54 || mc.player.getY() >= high.get()) pitchUp = false;
            mc.player.setPitch(pitchUp ? Math.max(-55,pitch-5.5f) : Math.min(38,pitch+0.9f));
            boost = false;
        }
        steerFlight(boost);
    }

    private void steerFlight(boolean boost) {
        flightTiles.clear();
        flightQueries=0;
        var player = mc.player;
        if (phase == Phase.CRUISE) plannedCruisePitch = player.getPitch();
        var direct = new FlightAvoidance.Course(player.getYaw(), player.getPitch(), boost);
        var motion = new FlightAvoidance.Motion(player.getBoundingBox(), player.getVelocity(), player.getFinalGravity(),
                a.rocketActive(), a.rocketAvailable(rocketInterval.get()));
        var landing = phase == Phase.LAND ? new FlightAvoidance.Landing(land.toBottomCenterPos(),
                approachOffset, approachLow, player.getEyeY()-player.getBoundingBox().minY) : null;
        Vec3d destination = landing==null ? (landingAtBow ? bowApproach : target()).toCenterPos() : null;
        var preview = showFlightPaths.get() ? flightPreview : null;
        var course = phase==Phase.TAKEOFF
                ? flightAvoidance.steerLaunch(motion,direct,departure.launchCourse(),preview,destination)
                : flightAvoidance.steer(motion,direct,landing,preview,destination);
        player.setYaw(course.yaw());
        player.setPitch(course.pitch());
        if (course.boost()) a.boost(rocketInterval.get());
    }

    private boolean tryShipLanding() {
        if (trip.activeHead == null) {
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
        head = found; bay = room; frame = null; cutColumn = cutting = bowApproach = climbStep = null;
        sawWing = shaftOpen = false; wingDrop = null;
        missingTicks = frameHits = 0; lastFrameHit = -100;
        wingBaseline = a.carried(s -> s.isOf(Items.ELYTRA));
        beginLanding(deck,true);
        return true;
    }

    private void skipBlockedShip(BlockPos found) {
        Chat.info(label("blocked_ship",deck.getX(),deck.getY(),deck.getZ()));
        trip.recordHead(point(found),aft);
        a.stopWalking();
        advance();
    }

    private boolean retryScan(BlockPos pos) {
        // Only discard a stale candidate after approaching its loaded chunk and retrying the deck scan.
        if (!pos.equals(target()) || !world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)) return false;
        var state = world.getBlockState(pos);
        if (trip.activeHead != null && ShipActions.isDragonHead(state)) {
            var room = ShipActions.treasureRoom(pos,state);
            if (!world.getChunkManager().isChunkLoaded(room.getX()>>4,room.getZ()>>4)) return false;
        }
        if (++scanTicks < 7) return false;
        if (trip.activeHead != null) {
            var p = trip.activeHead;
            Chat.info(label("missing_ship",p.x(),p.y(),p.z()));
            trip.recordHead(p);
        }
        advance();
        return true;
    }

    private void beginLanding(BlockPos ground, boolean ship) {
        land = ground; approachLow = false; atShip = ship;
        landingTimeout = 2400;
        approachOffset = ship ? shipLandingHeight.get() : supplyLandingHeight.get();
        approachPoint = ShipLanding.lock(land,approachOffset,mc.player.getEyeY());
        landingTimeout += (int)(Math.max(mc.player.getEyeY(),approachPoint.y)-land.getY()) * 15;
        if (!atShip) Chat.info(label("landing",ground.getX(),ground.getY(),ground.getZ()));
        change(Phase.LAND);
    }
    private void descend() {
        if (atShip && !landingAtBow && age % 10 == 1 && a.blockedAbove(land)) {
            skipBlockedShip(head);
            return;
        }
        if (age > landingTimeout) {
            if (landingAtBow) skipHead();
            else if (atShip) {
                Chat.info(label("timeout","LAND"));
                trip.recordHead(point(head),aft);
                a.stopWalking();
                advance();
            } else fail("timeout","LAND");
            return;
        }
        if (mc.player.isOnGround()) {
            if (landingAtBow) {
                if (++groundTicks >= 5) {
                    a.stopWalking(); landingAtBow = false; bowApproach = null; change(Phase.HEAD);
                }
                return;
            }
            if (horizontal(land) > 1.25 || Math.abs(mc.player.getY()-land.getY()) > 1) {
                groundTicks = 0;
                if (atShip && (horizontal(land) > 14 || Math.abs(mc.player.getY()-land.getY()) > 7)) {
                    a.stopWalking();
                    atShip = false; change(Phase.TAKEOFF);
                    return;
                }
                a.walk(land,0);
                return;
            }
            if (++groundTicks >= 10) {
                a.stopWalking();
                if (atShip) change(Phase.FRAME); else beginService();
            }
            return;
        }
        groundTicks = 0;
        if (ShipLanding.enterLow(horizontal(land),mc.player.getEyeY(),land.getY(),approachOffset)) approachLow = true;
        // Once over the site, lower the lock with the player to avoid climbing back to the approach height.
        approachPoint = ShipLanding.lock(land,approachLow ? 0 : approachOffset,mc.player.getEyeY());
        a.face(approachPoint);
        if (mc.player.isGliding()) steerFlight(!approachLow && mc.player.getEyeY() < approachPoint.y-3 && age % 60 == 1);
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
            a.stopWalking(); releaseLedge(); returningToDeck = true; change(Phase.EXIT); return;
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
                a.stopWalking(); a.yaw(cutColumn.toCenterPos()); movingToLedge = true;
                mc.options.sneakKey.setPressed(false); mc.options.forwardKey.setPressed(true);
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
        a.yaw(point); movingToLedge = true;
        mc.options.sneakKey.setPressed(true); mc.options.forwardKey.setPressed(true);
        return false;
    }

    private void releaseLedge() {
        if (!movingToLedge) return;
        movingToLedge = false;
        mc.options.sneakKey.setPressed(false); mc.options.forwardKey.setPressed(false);
    }


    private void collectHead() {
        if (a.count(s -> s.isOf(Items.DRAGON_HEAD)) > baseline) {
            finishHead(); return;
        }
        if (age > 120) { skipHead(); return; }
        if (age < 12) return;
        var drop = a.newDrop(head,s -> s.isOf(Items.DRAGON_HEAD));
        if (drop == null || !drop.isOnGround() || drop.getY() < head.getY()-1) {
            walker.stop();
            return;
        }
        if (walker.tick(drop.getEntityPos(),null) == ShipWalker.Result.FAILED) skipHead();
    }
    private void beginService() { a.stopWalking(); service = new ShipService(this,a); change(Phase.SERVICE); }
    private void afterService() {
        if (!atShip) {
            if (!resumePastHandledStops()) change(mc.player.isGliding() ? Phase.TAKEOFF : Phase.START);
            return;
        }
        finishShip();
    }
    private void finishShip() {
        a.stopWalking(); walker.stop(); bowFlights = 0; bowApproach = null; landingAtBow = false;
        if (heads.get() && ShipActions.isDragonHead(world.getBlockState(head))) change(Phase.HEAD);
        else finishHead();
    }

    private void finishHead() {
        walker.stop();
        trip.recordHead(point(head),aft);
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
        if (!ShipActions.isDragonHead(state)) { finishHead(); return; }
        var shape = state.getCollisionShape(world,head);
        if (shape.isEmpty()) { fail("no_site"); return; }
        var bounds = shape.getBoundingBox().offset(head);
        var center = bounds.getCenter();
        if (state.isOf(Blocks.DRAGON_WALL_HEAD)) {
            // Clear the player's 0.3-block half-width from the higher deck behind the skull.
            center = center.add(Vec3d.of(state.get(WallSkullBlock.FACING).getVector()).multiply(0.22));
        }
        Vec3d target = new Vec3d(center.x,bounds.maxY,center.z);
        double distance = Math.hypot(target.x-mc.player.getX(),target.z-mc.player.getZ());
        if (distance < .20 && mc.player.isOnGround() && Math.abs(mc.player.getY()-bounds.maxY) < .12
                && mc.player.getVelocity().horizontalLength() < .045) {
            walker.stop(); a.stopWalking();
            a.watch(head.down()); supportBlock = null; change(Phase.SUPPORT); return;
        }
        BlockPos mount = state.isOf(Blocks.DRAGON_WALL_HEAD)
                ? head.offset(state.get(WallSkullBlock.FACING).getOpposite()) : head;
        // If knocked below the skull, start gliding immediately instead of trying to walk back in midair.
        boolean falling = !mc.player.isOnGround() && mc.player.getY() < head.getY()-1
                && mc.player.getVelocity().y < 0;
        if (!falling && walker.tick(target,mount) != ShipWalker.Result.FAILED) return;
        walker.stop(); a.stopWalking();
        if (bowFlights++ >= 2) { skipHead(); return; }
        bowApproach = head.up();
        landingAtBow = true;
        returnToLaunch = !falling;
        change(Phase.TAKEOFF);
    }
    private void support() {
        BlockPos below = head.down();
        if (supportBlock == null && world.getBlockState(below).isSideSolidFullSquare(world,below,Direction.UP)
            || supportBlock != null && a.confirmed(s -> s.isOf(supportBlock))) {
            a.watch(head); a.expectDrop(head,s -> s.isOf(Items.DRAGON_HEAD));
            baseline = a.count(s -> s.isOf(Items.DRAGON_HEAD)); change(Phase.BREAK_HEAD); return;
        }
        if (age % 12 != 1) return;
        int slot = supportSlot();
        if (slot < 0) { fail("no_support"); return; }
        if (!a.equip(slot)) return;
        if (!world.getBlockState(below).isReplaceable()) { fail("no_site"); return; }
        supportBlock = ((BlockItem)mc.player.getMainHandStack().getItem()).getBlock();
        BlockHitResult hit = a.placementHit(below);
        if (hit == null) hit = new BlockHitResult(head.toCenterPos().add(0,-0.5,0),Direction.DOWN,head,false);
        if (a.click(hit)) a.sent();
    }
    private int supportSlot() {
        return a.find(s -> s.getItem() instanceof BlockItem b && (b.getBlock() == Blocks.END_STONE
                || b.getBlock() == Blocks.COBBLESTONE || b.getBlock() == Blocks.NETHERRACK || b.getBlock() == Blocks.DIRT
                || b.getBlock() == Blocks.STONE || b.getBlock() == Blocks.PURPUR_BLOCK || b.getBlock() == Blocks.PURPUR_PILLAR));
    }

    private boolean climbOut() {
        if (cutColumn == null) return false;
        if (climbStep != null) {
            if (a.confirmed(s -> s.isOf(climbBlock))) {
                releaseJump(); climbStep = null;
                return true;
            }
            // Never build on a client prediction or resend while the server is deciding.
            if (!world.isAir(climbStep) || !a.canRetryPlacement()) { releaseJump(); return true; }
            if (mc.player.isOnGround()) {
                if (climbAttempts >= 4) { fail("pillar_failed"); return true; }
                if (!edgeTo(climbStep.toBottomCenterPos(),0.16)) return true;
                int slot = a.find(s -> s.getItem() instanceof BlockItem b && b.getBlock()==climbBlock);
                if (slot < 0) { climbStep = null; return true; }
                if (!a.equip(slot)) return true;
                climbAttempts++;
                takeoffJump = true;
                mc.options.jumpKey.setPressed(true);
            } else releaseJump();
            // Aim vertically from takeoff. Near the apex even the preceding movement
            // update has cleared the block, so the server can place it under our feet.
            mc.player.setPitch(90);
            double height = mc.player.getBoundingBox().minY-climbStep.getY();
            if (height < 1.15 || mc.player.getVelocity().y < -0.08 || horizontal(climbStep)>0.29) return true;
            if (!(mc.player.raycast(mc.player.getBlockInteractionRange(),1,false) instanceof BlockHitResult hit)
                    || hit.getSide()!=Direction.UP || !hit.getBlockPos().equals(climbStep.down())) return true;
            if (mc.player.getMainHandStack().getItem() instanceof BlockItem b && b.getBlock()==climbBlock
                    && a.interact(hit)) a.sent();
            return true;
        }
        if (!mc.player.isOnGround()) return true;
        if (mc.player.getY() >= rimY-0.05) {
            a.stopWalking();
            deck = world.isAir(cutColumn) ? a.besideOpening(cutColumn) : cutColumn.up();
            if (deck == null) { fail("hull_access"); return true; }
            cutColumn = null;
            return false;
        }
        BlockPos top = cutColumn;
        while (top.getY()>cabinFloor.getY()-1 && world.isAir(top)) top = top.down();
        if (supportSlot() < 0) {
            // Without building material use the ship's stairs, keeping the frame intact.
            BlockPos beside = a.besideOpening(cutColumn);
            if (beside == null) { fail("hull_access"); return true; }
            releaseLedge(); a.walkInCabin(beside); return true;
        }
        if (horizontal(cutColumn)>0.75 || Math.abs(mc.player.getY()-top.getY()-1)>0.4) {
            releaseLedge(); a.walkInCabin(top.up()); return true;
        }
        a.stopWalking();
        if (!edgeTo(top.up().toBottomCenterPos(),0.16)) return true;
        if (!a.equip(supportSlot())) return true;
        climbStep = top.up(); climbBlock = ((BlockItem)mc.player.getMainHandStack().getItem()).getBlock();
        climbAttempts = 0;
        a.watch(climbStep);
        return true;
    }

    private void breakHead() {
        if (a.confirmed(BlockState::isAir)) { walker.stop(); change(Phase.PICK_HEAD); return; }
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
        var top = a.surface(mc.player.getBlockX(),mc.player.getBlockZ());
        if (deck != null && top != null && top.getY() >= mc.player.getY()+1) {
            a.walk(deck,0); return;
        }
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
        // Catch ships loaded during landing, service or departure before consuming the waypoint.
        discoverNearby();
        scanTicks = 0; atShip = false; deck = head = bay = null; frame = null;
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
        if (phase == Phase.FRAME || phase == Phase.COLLECT) guard.attackedBy(shulker);
    }
    public void block(BlockPos pos,BlockState state) { if (a != null) a.update(pos,state); }
    public void acknowledged(int sequence) { if (a != null) a.ack(sequence); }
    public void contents(int syncId) { if (service != null) service.received(syncId); }
}
