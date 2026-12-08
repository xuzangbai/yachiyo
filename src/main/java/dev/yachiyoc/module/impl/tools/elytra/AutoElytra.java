package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.Chat;
import dev.yachiyoc.render.Render3DCallbacks;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.item.*;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.hit.BlockHitResult;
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
    private final EnumSetting<Flight> flight = add(new EnumSetting<>(ID,"flight",Flight.class,Flight.ROCKET_GLIDE));
    final DoubleSetting low = number("low",180,60,1000), high = number("high",350,100,1500);
    final DoubleSetting angle = number("angle",10,1,35), climbAngle = number("climb_angle",65,30,85);
    private final DoubleSetting landingHeight = number("landing_height",0,0,256);
    final DoubleSetting minDur = number("durability",40,5,95), minRocket = number("rockets",32,1,256),
            minFood = number("food",16,0,192), minTotem = number("totems",1,0,10), minXp = number("xp",0,0,192);
    final StringSetting cargoName = add(new StringSetting(ID,"cargo_name","鞘翅盒子")),
            supplyName = add(new StringSetting(ID,"supply_name","补给盒"));
    final BoolSetting heads = add(new BoolSetting(ID,"heads",false));
    private final ExpeditionLog log = new ExpeditionLog(FabricLoader.getInstance().getConfigDir());
    private final ShipOverlay overlay = new ShipOverlay();
    private ClientWorld previewWorld;
    private ExpeditionLog.Trip preview;
    ExpeditionLog.Trip trip;
    private MinecraftClient mc;
    private ClientWorld world;
    private Phase phase;
    private ShipActions a;
    private ShipService service;
    private ItemFrameEntity frame;
    private BlockPos land, deck, head, bay, pickup;
    private Vec3d approachPoint;
    private int landingTimeout;
    private boolean approachAtCurrentHeight;
    private final Set<BlockPos> completedHeads = new HashSet<>();
    private int age, groundTicks, rocketDelay, baseline, generation, repairSearch, scanTicks;
    private boolean climbing, pitchUp, approachLow, atShip, calculating;
    private boolean edgingToHead;
    private boolean takeoffJump;
    private Block supportBlock;

    public AutoElytra() {
        super(ID, ModuleCategory.TOOLS);
        var calculate = add(new ButtonSetting(ID,"calculate",this::calculate,() -> label("calculate")));
        group("elytra_route",calculate,source,algorithm,revisit,showRoute);
        group("elytra_flight",flight,high,low,climbAngle,angle,landingHeight,showLanding);
        group("elytra_stock",minRocket,minFood,minTotem,minXp,minDur,cargoName,supplyName,heads);
        angle.visibleWhen(() -> flight.get() == Flight.ROCKET_GLIDE);
        ClientTickEvents.START_CLIENT_TICK.register(this::tick);
        Render3DCallbacks.register(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null || client.world == null || client.world != previewWorld) return;
            overlay.draw(client, showRoute.get() ? preview : null,
                    showLanding.get() && phase == Phase.LAND && world == client.world ? land : null);
        });
    }
    private DoubleSetting number(String id,int value,int min,int max) { return add(new DoubleSetting(ID,id,value,min,max,1)); }
    private static Text label(String key,Object... args) { return Text.translatable("elytra.yachiyoc."+key,args); }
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
            Set<Long> visited = revisit.get() ? Set.of() : Set.copyOf(log.trip(key).visited);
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
                    t.route = points; t.origin = start; t.next = 0; log.save();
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
        try { trip = log.trip(scope(mc)); }
        catch (Exception e) { fail("io",e.getMessage()); return; }
        if (calculating || trip.route == null || trip.next < 0 || trip.next >= trip.route.size()) { fail("need_route"); return; }
        if (!FabricLoader.getInstance().isModLoaded("baritone-meteor") && !FabricLoader.getInstance().isModLoaded("baritone")) { fail("baritone"); return; }
        if (high.get() <= low.get()+20) { fail("heights"); return; }
        if (cargoName.get().isBlank() || supplyName.get().isBlank() || cargoName.get().equals(supplyName.get())) { fail("names"); return; }
        world = mc.world; a = new ShipActions(mc); service = new ShipService(this,a);
        climbing = true; pitchUp = false; atShip = false;
        head = land = deck = bay = pickup = null; frame = null;
        completedHeads.clear();
        repairSearch = rocketDelay = scanTicks = 0;
        change(trip.placed != null ? Phase.SERVICE : Phase.START);
        Chat.info(label("started",trip.next+1,trip.route.size()));
    }
    @Override public void onDisable() {
        if (a != null) {
            releaseJump();
            releaseHeadMovement();
            a.stopWalking();
            if (mc.player != null && mc.world == world) {
                if (service != null) service.close();
                if (mc.interactionManager != null && (phase == Phase.BREAK_HEAD || service != null && service.step == ShipService.Step.BREAK))
                    mc.interactionManager.cancelBlockBreaking();
            }
        }
        a = null; world = null; phase = null; service = null;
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
    private void change(Phase p) { phase = p; age = groundTicks = 0; }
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
            age++; if (rocketDelay > 0) rocketDelay--;
            if (age > 1800 && phase != Phase.CRUISE && phase != Phase.SERVICE && phase != Phase.LAND) {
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
                case COLLECT -> collect(false);
                case SERVICE -> { if (service.tick()) afterService(); }
                case HEAD -> reachHead();
                case SUPPORT -> support();
                case BREAK_HEAD -> breakHead();
                case PICK_HEAD -> collect(true);
                case EXIT -> leave();
            }
        } catch (RuntimeException e) {
            fail("io",e.toString());
        }
    }
    private BlockPos target() {
        var p = trip.route.get(trip.next);
        return new BlockPos(p.x(),p.y(),p.z());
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
            if (scanShip()) {
                if (horizontal(deck) <= 12 && Math.abs(mc.player.getY()-deck.getY()) <= 5) {
                    beginLanding(deck,true); return;
                }
            } else if (horizontal(target()) <= 32) {
                if (age >= 60 && world.getChunkManager().isChunkLoaded(target().getX()>>4,target().getZ()>>4)) advance();
                return;
            }
        }
        if (mc.player.isGliding()) change(Phase.CRUISE);
        else change(Phase.TAKEOFF);
    }
    private void boost() {
        if (rocketDelay != 0) return;
        var hand = a.prepare(Items.FIREWORK_ROCKET);
        if (hand != null && mc.interactionManager.interactItem(mc.player,hand).isAccepted()) rocketDelay = 26;
    }
    private void takeoff() {
        if (mc.player.isGliding()) {
            releaseJump();
            a.yaw(target().toCenterPos());
            mc.player.setPitch(-climbAngle.get().floatValue()); boost();
            if (rocketDelay > 0) { climbing = true; change(Phase.CRUISE); }
            return;
        }
        if (mc.player.isOnGround() && needsService()) { releaseJump(); beginService(); return; }
        // Let the vanilla input handler perform both the jump and the airborne second press.
        takeoffJump = true;
        mc.options.jumpKey.setPressed((age - 1) % 6 < 2);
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
            if (age % 10 == 1 && scanShip()) { beginLanding(deck,true); return; }
            if (horizontal(p) <= 32 && world.getChunkManager().isChunkLoaded(p.getX()>>4,p.getZ()>>4)) {
                if (++scanTicks >= 60) { advance(); return; }
                a.yaw(p.toCenterPos()); mc.player.setPitch(0); return;
            }
        }
        a.yaw(p.toCenterPos());
        if (flight.get() == Flight.ROCKET_GLIDE) {
            if (mc.player.getY() <= low.get()) climbing = true;
            if (mc.player.getY() >= high.get()) climbing = false;
            mc.player.setPitch(climbing ? -climbAngle.get().floatValue() : angle.get().floatValue());
            if (climbing) boost();
        } else {
            if (climbing && mc.player.getY() < high.get()) { mc.player.setPitch(-climbAngle.get().floatValue()); boost(); return; }
            climbing = false;
            float pitch = mc.player.getPitch();
            if (mc.player.getY() <= low.get() && pitch >= 32) pitchUp = true;
            if (pitch <= -54 || mc.player.getY() >= high.get()) pitchUp = false;
            mc.player.setPitch(pitchUp ? Math.max(-55,pitch-5.5f) : Math.min(38,pitch+0.9f));
        }
    }

    private boolean scanShip() {
        BlockPos found = a.shipHead(target(), completedHeads);
        if (found == null) return false;
        var state = world.getBlockState(found);
        // In the vanilla ship template the treasure frame sits seven blocks aft and three below the bow.
        BlockPos room = state.isOf(Blocks.DRAGON_WALL_HEAD)
                ? found.offset(state.get(WallSkullBlock.FACING).getOpposite(),7).down(3) : found;
        deck = a.shipDeck(found, room);
        if (deck == null) return false;
        head = found; bay = room; frame = null;
        return true;
    }

    private void beginLanding(BlockPos ground, boolean ship) {
        land = ground; approachLow = false; atShip = ship;
        landingTimeout = 2400;
        if (atShip) {
            approachAtCurrentHeight = landingHeight.get() == 0;
            double y = approachAtCurrentHeight ? mc.player.getEyeY() : land.getY()+landingHeight.get();
            approachPoint = new Vec3d(land.getX()+0.5,Math.max(land.getY()+2,y),land.getZ()+0.5);
            // Level-pitch descent trades speed for accuracy, especially with a high cruise altitude.
            landingTimeout += (int)(Math.max(mc.player.getEyeY(),approachPoint.y)-land.getY()) * 15;
        }
        if (!atShip) Chat.info(label("landing",ground.getX(),ground.getY(),ground.getZ()));
        change(Phase.LAND);
    }
    private void descend() {
        if (age > landingTimeout) { fail("timeout","LAND"); return; }
        if (mc.player.isOnGround()) {
            if (horizontal(land) > (atShip ? 1.25 : 2) || Math.abs(mc.player.getY()-land.getY()) > 1) {
                groundTicks = 0;
                if (atShip && (horizontal(land) > 14 || Math.abs(mc.player.getY()-land.getY()) > 7)) {
                    a.stopWalking(); atShip = false; change(Phase.TAKEOFF); return;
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
        double h = horizontal(land), above = mc.player.getY()-land.getY();
        if (atShip) {
            if (h <= 8 && mc.player.getEyeY() >= land.getY()+1
                    && (approachAtCurrentHeight || Math.abs(mc.player.getEyeY()-approachPoint.y) <= 3)) approachLow = true;
            if (approachLow) {
                a.yaw(approachPoint);
                mc.player.setPitch(0);
            } else {
                a.face(approachPoint);
                if (mc.player.isGliding() && mc.player.getEyeY() < approachPoint.y-3 && age % 60 == 1) boost();
            }
            return;
        }
        // Approach the point 50 blocks above the surface, then turn inward in a shrinking circle.
        if (!approachLow && h < 14 && above <= 60) approachLow = true;
        Vec3d center = land.toBottomCenterPos();
        if (h < 20 && above > 4) {
            double az = Math.atan2(mc.player.getZ()-center.z,mc.player.getX()-center.x)+1.05;
            double radius = Math.clamp(above*0.16,1.5,12);
            a.yaw(center.add(Math.cos(az)*radius,0,Math.sin(az)*radius));
            mc.player.setPitch(above > 18 ? 18 : 8);
        } else {
            a.face(center.add(0,approachLow ? 0 : Math.min(50,Math.max(0,above-4)),0));
            mc.player.setPitch(Math.clamp(mc.player.getPitch(),-15,32));
        }
    }

    private void visitFrame() {
        if (frame == null) {
            if (!world.getChunkManager().isChunkLoaded(bay.getX()>>4,bay.getZ()>>4)) return;
            // The wall head gives us the original treasure-frame cell even if its item or frame was removed.
            Box room = new Box(bay).expand(head.equals(bay) ? 10 : 1);
            var frames = world.getEntitiesByClass(ItemFrameEntity.class,room, f -> true);
            frame = frames.stream().min(Comparator.comparingDouble(f -> f.getBlockPos().getSquaredDistance(bay))).orElse(null);
        }
        if (frame == null || frame.isRemoved() || !frame.getHeldItemStack().isOf(Items.ELYTRA)) {
            if (age < 20) { frame = null; return; }
            a.stopWalking(); finishShip(); return;
        }
        if (a.find(ItemStack::isEmpty) < 0) { fail("no_space"); return; }
        if (!mc.player.canInteractWithEntity(frame,0) || !mc.player.canSee(frame)) {
            a.walk(frame.getBlockPos().offset(frame.getHorizontalFacing()).down(),0); return;
        }
        a.stopWalking(); pickup = frame.getBlockPos();
        baseline = a.count(s -> s.isOf(Items.ELYTRA));
        if (!a.aimed(frame.getBoundingBox().getCenter())) return;
        mc.interactionManager.attackEntity(mc.player,frame);
        mc.player.swingHand(Hand.MAIN_HAND);
        change(Phase.COLLECT);
    }

    private void collect(boolean dragon) {
        Item wanted = dragon ? Items.DRAGON_HEAD : Items.ELYTRA;
        if (a.count(s -> s.isOf(wanted)) > baseline) {
            a.stopWalking();
            if (dragon) change(Phase.EXIT); else beginService();
            return;
        }
        if (!dragon && age % 25 == 0 && !frame.isRemoved() && frame.getHeldItemStack().isOf(Items.ELYTRA)) { change(Phase.FRAME); return; }
        var drops = world.getEntitiesByClass(ItemEntity.class,new Box(pickup).expand(8),e -> e.getStack().isOf(wanted));
        if (!drops.isEmpty()) a.walk(drops.getFirst().getBlockPos(),0);
        else if (age > 12) a.walk(pickup,1);
    }
    private void beginService() { a.stopWalking(); service = new ShipService(this,a); change(Phase.SERVICE); }
    private void afterService() {
        if (!atShip) { change(Phase.START); return; }
        finishShip();
    }
    private void finishShip() {
        change(heads.get() && ShipActions.isDragonHead(world.getBlockState(head)) ? Phase.HEAD : Phase.EXIT);
    }
    private void reachHead() {
        var state = world.getBlockState(head);
        if (!ShipActions.isDragonHead(state)) { releaseHeadMovement(); change(Phase.EXIT); return; }
        var shape = state.getCollisionShape(world,head);
        if (shape.isEmpty()) { fail("no_site"); return; }
        var bounds = shape.getBoundingBox().offset(head);
        var center = bounds.getCenter();
        if (state.isOf(Blocks.DRAGON_WALL_HEAD)) {
            // Clear the player's 0.3-block half-width from the higher deck behind the skull.
            center = center.add(Vec3d.of(state.get(WallSkullBlock.FACING).getVector()).multiply(0.22));
        }
        double distance = Math.hypot(center.x-mc.player.getX(),center.z-mc.player.getZ());
        if (distance < 0.30 && mc.player.isOnGround() && Math.abs(mc.player.getY()-bounds.maxY) < 0.12) {
            releaseHeadMovement(); a.stopWalking();
            a.watch(head.down()); supportBlock = null; change(Phase.SUPPORT); return;
        }
        // Baritone treats a wall skull over air as an unreachable standing cell.
        // Route to the deck block behind it, then take the last step onto its collision shape.
        BlockPos approach = state.isOf(Blocks.DRAGON_WALL_HEAD)
                ? head.offset(state.get(WallSkullBlock.FACING).getOpposite()).up() : head.up();
        if (!edgingToHead && (horizontal(approach) > 0.72 || Math.abs(mc.player.getY()-approach.getY()) > 0.6)) {
            a.walk(approach,0);
            return;
        }
        a.stopWalking(); edgingToHead = true;
        a.yaw(center);
        mc.options.sneakKey.setPressed(true);
        mc.options.forwardKey.setPressed(distance >= 0.07);
    }
    private void releaseHeadMovement() {
        if (!edgingToHead) return;
        mc.options.forwardKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
        edgingToHead = false;
    }
    private void support() {
        BlockPos below = head.down();
        if (supportBlock == null && world.getBlockState(below).isSideSolidFullSquare(world,below,Direction.UP)
            || supportBlock != null && a.confirmed(s -> s.isOf(supportBlock))) {
            a.watch(head); baseline = a.count(s -> s.isOf(Items.DRAGON_HEAD)); change(Phase.BREAK_HEAD); return;
        }
        if (age % 12 != 1) return;
        int slot = a.find(s -> s.getItem() instanceof BlockItem b && (b.getBlock() == Blocks.END_STONE
                || b.getBlock() == Blocks.COBBLESTONE || b.getBlock() == Blocks.NETHERRACK || b.getBlock() == Blocks.DIRT
                || b.getBlock() == Blocks.STONE || b.getBlock() == Blocks.PURPUR_BLOCK));
        if (slot < 0) { fail("no_support"); return; }
        if (!a.equip(slot)) return;
        if (!world.getBlockState(below).isReplaceable()) { fail("no_site"); return; }
        supportBlock = ((BlockItem)mc.player.getMainHandStack().getItem()).getBlock();
        BlockHitResult hit = a.placementHit(below);
        if (hit == null) hit = new BlockHitResult(head.toCenterPos().add(0,-0.5,0),Direction.DOWN,head,false);
        if (a.click(hit)) a.sent();
    }
    private void breakHead() {
        if (a.confirmed(BlockState::isAir)) { pickup = head; change(Phase.PICK_HEAD); return; }
        if (ShipActions.isDragonHead(world.getBlockState(head)) && world.getBlockState(head.down()).isSideSolidFullSquare(world,head.down(),Direction.UP)) a.mine(head);
    }
    private void leave() {
        var top = a.surface(mc.player.getBlockX(),mc.player.getBlockZ());
        if (deck != null && top != null && top.getY() >= mc.player.getY()+1) {
            a.walk(deck,0); return;
        }
        a.stopWalking(); advance();
    }
    private void advance() {
        trip.visited.add(trip.route.get(trip.next).column());
        if (atShip && head != null) completedHeads.add(head);
        trip.next++; persist(); scanTicks = 0; atShip = false; deck = head = bay = null; frame = null;
        if (trip.next == trip.route.size()) { Chat.info(label("complete")); setEnabled(false); }
        else {
            Chat.info(label("next",trip.next+1,trip.route.size()));
            change(mc.player.isGliding() ? Phase.CRUISE : Phase.TAKEOFF);
        }
    }

    public void block(BlockPos pos,BlockState state) { if (a != null) a.update(pos,state); }
    public void acknowledged(int sequence) { if (a != null) a.ack(sequence); }
    public void contents(int syncId) { if (service != null) service.received(syncId); }
}
