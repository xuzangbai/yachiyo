package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BoolSetting;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.command.permission.LeveledPermissionPredicate;
import net.minecraft.entity.Entity;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.*;
import net.minecraft.network.packet.c2s.play.*;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import java.util.UUID;

public final class FakeAdmin extends Module {
    private static volatile Session current;
    private Session prepared;
    private LocalArchive archive;
    private static FakeAdmin module;
    private final BoolSetting showBody = add(new BoolSetting("fake_admin", "show_body", true));
    private final BoolSetting longTermSave = add(new BoolSetting("fake_admin", "long_term_save", false));

    public FakeAdmin() {
        super("fake_admin", ModuleCategory.TOOLS);
        module = this;
        longTermSave.description(() -> net.minecraft.text.Text.translatable(longTermSave.translationKey() + ".description"));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            archive = new LocalArchive(client, handler);
            if (longTermSave.get()) archive.preload();
            if (client.world != null && client.player != null && client.interactionManager != null)
                prepared = new Session(client);
        });
        dev.yachiyoc.render.Render3DCallbacks.register(() -> {
            Session s = current;
            if (s != null && showBody.get() && s.client.world == s.world)
                dev.yachiyoc.render.Render.api().box(s.body.getBoundingBox(), 0x2030c9ff, 0xff30c9ff,
                        dev.yachiyoc.render.ShapeMode.BOTH);
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (current != null) current.tick();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            prepared = null;
            if (current != null && current.handler == handler) setEnabled(false);
            archive = null;
            LocalRecipes.release();
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (current != null) current.saveOnExit();
            LocalArchive.flush();
        });
    }

    // A preview belongs to a play session. Config loading restores keybinds/settings only.
    @Override public void setEnabled(boolean value, boolean notify) {
        if (value && (!notify || MinecraftClient.getInstance().player == null)) return;
        if (!value && !notify && current != null) onDisable();
        super.setEnabled(value, notify);
    }

    @Override public void onEnable() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null || client.interactionManager == null) {
            setEnabled(false);
            return;
        }
        Session session = prepared;
        prepared = null;
        if (archive == null) archive = new LocalArchive(client, client.player.networkHandler);
        if (session == null || session.body != client.player || session.world != client.world
                || session.originalManager != client.interactionManager) session = new Session(client);
        current = session;
        session.attach();
    }

    @Override public void onDisable() {
        Session session = current;
        if (session == null) return;
        try { session.detach(); }
        finally { current = null; }
    }

    public static boolean isBody(Entity entity) { return current != null && current.body == entity; }
    public static boolean freezeBody(Entity entity) {
        Session s = current;
        return s != null && s.body == entity && !s.receiving;
    }
    public static boolean isLocalManager(Object manager) { return current != null && current.manager == manager; }
    public static boolean tickingHopper(net.minecraft.world.World world) {
        var s = local();
        return s != null && s.world == world && s.manager.hoppers.ticking;
    }
    public static boolean hidesCart(net.minecraft.entity.vehicle.AbstractMinecartEntity cart) {
        Session s = local();
        return s != null && s.world == cart.getEntityWorld() && s.manager.cartCopies.hides(cart);
    }
    public static Session local() {
        Session s = current;
        return s != null && !s.receiving && s.client.player == s.actor ? s : null;
    }

    public static boolean blocks(ClientConnection connection, Packet<?> packet) {
        Session s = current;
        if (s == null || s.connection != connection) return false;
        if (s.serverReply == packet) return false;
        // Only protocol responses. No play input, item use, chat, commands or mod payloads.
        return !(packet instanceof KeepAliveC2SPacket || packet instanceof CommonPongC2SPacket
                || packet instanceof CookieResponseC2SPacket || packet instanceof ResourcePackStatusC2SPacket
                || packet instanceof AcknowledgeChunksC2SPacket || packet instanceof MessageAcknowledgmentC2SPacket
                || packet instanceof TeleportConfirmC2SPacket || packet instanceof PlayerLoadedC2SPacket
                || packet instanceof AcknowledgeReconfigurationC2SPacket);
    }

    public static void serverReply(Packet<?> reply, Runnable send) {
        Session s = current;
        if (s == null || !s.receiving || s.client.player != s.body) { send.run(); return; }
        Packet<?> previous = s.serverReply;
        s.serverReply = reply;
        try { send.run(); } finally { s.serverReply = previous; }
    }

    public static <T extends PacketListener> void receive(Packet<T> packet, T listener, Runnable apply) {
        Session s = current;
        if (s == null || s.handler != listener || s.receiving) { apply.run(); return; }
        MinecraftClient client = s.client;
        s.receiving = true;
        client.player = s.body;
        client.interactionManager = s.originalManager;
        try {
            apply.run();
        } finally {
            if (current == s) {
                if (client.player == s.body && client.world == s.world) {
                    client.player = s.actor;
                    client.interactionManager = s.manager;
                    if (client.getCameraEntity() != s.actor) {
                        s.originalCamera = client.getCameraEntity();
                        client.setCameraEntity(s.actor);
                    }
                } else {
                    // Respawn/dimension changes are real. Anchor the preview in the new view.
                    s.removeLocalState();
                    current = null;
                    if (client.player != null && client.world != null && client.interactionManager != null) {
                        module.onEnable();
                    } else module.setEnabled(false);
                }
            }
            s.receiving = false;
        }
    }

    public static Session session(ClientWorld world) {
        Session s = current;
        return s != null && s.world == world ? s : null;
    }
    public static boolean captureBodyScreen(Screen screen) {
        Session s = current;
        if (s == null || !s.receiving || s.closing || s.client.player != s.body) return false;
        if (screen instanceof HandledScreen<?> || (screen == null && (s.bodyScreen != null
                || s.client.currentScreen instanceof HandledScreen<?>))) {
            s.bodyScreen = screen;
            return true;
        }
        return false;
    }

    public static final class Session {
        public final MinecraftClient client;
        final ClientPlayerEntity body;
        final ClientPlayNetworkHandler handler;
        final ClientConnection connection;
        final ClientPlayerInteractionManager originalManager;
        public final ClientWorld world;
        public final LocalPlayer actor;
        final LocalInteraction manager;
        public final LocalChanges changes;
        final LocalArchive.View archiveView;
        private boolean saved;
        private LocalCommands commands;
        boolean receiving;
        private Packet<?> serverReply;
        private boolean closing;
        private Screen openingScreen, bodyScreen;
        private Vec3d lastLoaded;
        public long dayOffset;
        public boolean measuringExternalPower;
        public Float rain, thunder;
        private Entity originalCamera;
        private final java.util.Set<net.minecraft.text.Text> feedback =
                java.util.Collections.newSetFromMap(new com.google.common.collect.MapMaker().weakKeys().makeMap());

        public com.mojang.brigadier.CommandDispatcher<net.minecraft.client.network.ClientCommandSource> dispatcher() {
            return commands().dispatcher;
        }
        private LocalCommands commands() {
            if (commands == null) commands = new LocalCommands(this);
            return commands;
        }
        public void execute(String command) { commands().execute(command); }
        int executeAt(String command, Vec3d origin) { return commands().executeAt(command, origin); }
        public void localAction(Packet<?> packet) {
            if (packet instanceof ChangeGameModeC2SPacket mode) changeMode(mode.mode());
            else if (packet instanceof CommandExecutionC2SPacket cmd) execute(cmd.command());
            else if (packet instanceof ChatCommandSignedC2SPacket cmd) execute(cmd.command());
            else if (packet instanceof UpdateCommandBlockC2SPacket edit) manager.editCommandBlock(edit);
            else if (packet instanceof UpdateSignC2SPacket sign) manager.editSign(sign);
            else if (packet instanceof ClientCommandC2SPacket action && action.getMode() == ClientCommandC2SPacket.Mode.STOP_SLEEPING && actor.isSleeping())
                actor.wakeUp(false,true);
            else if (packet instanceof SlotChangedStateC2SPacket slot && actor.currentScreenHandler instanceof net.minecraft.screen.CrafterScreenHandler menu
                    && menu.syncId == slot.screenHandlerId() && slot.slotId() >= 0 && slot.slotId() < 9 &&
                    menu.getInputInventory() instanceof net.minecraft.block.entity.CrafterBlockEntity machine) {
                changes.remember(machine.getPos());
                machine.setSlotEnabled(slot.slotId(),slot.newState());
                changed(machine.getPos());
            }
        }
        void changeMode(GameMode mode) {
            manager.setGameMode(mode);
            actor.onGameModeChanged(mode);
        }
        public void say(net.minecraft.text.Text message) {
            feedback.add(message);
            client.inGameHud.getChatHud().addMessage(message);
        }
        public void changed(BlockPos pos) {
            manager.redstone.changed(pos);
            manager.hoppers.near(pos);
        }
        public void addMinecart(net.minecraft.entity.vehicle.AbstractMinecartEntity cart) { manager.spawn(cart); }
        public void spawnLocal(Entity entity) { manager.spawn(entity); }
        public net.minecraft.entity.ItemEntity hopperPickup(net.minecraft.entity.ItemEntity item) { return manager.hoppers.pickup(item); }
        public net.minecraft.item.ItemStack visibleDrop(net.minecraft.entity.ItemEntity item, net.minecraft.item.ItemStack real) {
            return manager.hoppers.visibleStack(item,real);
        }
        public void updateCraft(net.minecraft.screen.AbstractCraftingScreenHandler menu) { manager.recipes.updateCraft(menu); }
        public void returnStack(net.minecraft.item.ItemStack stack) {
            collectStack(stack);
            if (!stack.isEmpty()) manager.drop(stack);
        }
        void collectStack(net.minecraft.item.ItemStack stack) {
            var inventory = actor.getInventory();
            while (!stack.isEmpty()) {
                int slot = inventory.getOccupiedSlotWithRoomForStack(stack);
                if (slot < 0) slot = inventory.getEmptySlot();
                if (slot < 0) return;
                // Creative insertStack consumes overflow. Insert only what the chosen slot can hold.
                int space = inventory.getMaxCount(stack) - inventory.getStack(slot).getCount();
                if (space <= 0) return;
                inventory.insertStack(slot, stack.split(Math.min(space, stack.getCount())));
            }
        }
        public boolean isSimulated(Entity entity) {
            return world == entity.getEntityWorld() && (entity == actor || manager.owns(entity));
        }
        public void serverChanged(BlockPos pos) {
            manager.redstone.cancelAt(pos);
            // Source circuitry already receives its outputs and entities from the server.
            for (var side : net.minecraft.util.math.Direction.values()) {
                BlockPos adjacent = pos.offset(side);
                if (changes.contains(adjacent)) manager.redstone.editedNeighbor(adjacent,pos);
            }
        }
        public void replacing(BlockPos pos, net.minecraft.block.BlockState old, net.minecraft.block.BlockState next) {
            manager.fluids.changed(pos,old.getFluidState(),next.getFluidState());
            manager.redstone.replacing(pos,old,next);
        }

        Session(MinecraftClient client) {
            this.client = client;
            world = client.world;
            body = client.player;
            handler = body.networkHandler;
            connection = handler.getConnection();
            originalManager = client.interactionManager;
            changes = new LocalChanges(world);
            manager = new LocalInteraction(this);
            actor = new LocalPlayer(this);
            archiveView = new LocalArchive.View(module.archive, this);
        }

        void attach() {
            originalCamera = client.getCameraEntity();
            openingScreen = client.currentScreen;
            dev.yachiyoc.net.PostManager.clear();
            actor.setUuid(savesEdits() ? archiveView.actorId() : UUID.randomUUID());
            // Entity IDs from the server occupy the positive range.
            int id = -1;
            while (world.getEntityById(id) != null) id--;
            actor.setId(id);
            actor.copyPositionAndRotation(body);
            actor.resetPosition();
            actor.input = new KeyboardInput(client.options);
            actor.setPermissions(LeveledPermissionPredicate.OWNERS);
            var inventory = actor.getInventory();
            for (int slot = 0; slot < inventory.size(); slot++)
                inventory.setStack(slot, body.getInventory().getStack(slot).copy());
            inventory.setSelectedSlot(body.getInventory().getSelectedSlot());
            actor.setHealth(body.getHealth());
            actor.setExperience(body.experienceProgress, body.totalExperience, body.experienceLevel);
            lastLoaded = actor.getEntityPos();
            client.player = actor;
            client.interactionManager = manager;
            manager.setGameMode(GameMode.CREATIVE);
            world.addEntity(actor);
            client.setCameraEntity(actor);
            if (savesEdits()) archiveView.open();
        }

        boolean savesEdits() { return module.longTermSave.get(); }

        public void loadChunk(int x, int z) {
            changes.afterReload(x, z);
            if (tracksChunk(x, z)) archiveView.loadChunk(net.minecraft.util.math.ChunkPos.toLong(x, z));
        }

        public void unloadChunk(int x, int z) {
            if (savesEdits()) manager.unloadEntities(net.minecraft.util.math.ChunkPos.toLong(x, z), archiveView);
            changes.unload(x, z);
        }

        private void saveOnExit() {
            if (saved || !savesEdits()) return;
            saved = true;
            var menu = actor.currentScreenHandler;
            var cursor = menu.getCursorStack();
            menu.setCursorStack(net.minecraft.item.ItemStack.EMPTY);
            returnStack(cursor);
            if (menu instanceof net.minecraft.screen.AbstractCraftingScreenHandler crafting)
                for (var slot : crafting.getInputSlots())
                    if (slot.hasStack()) returnStack(slot.takeStack(slot.getStack().getCount()));
            try { archiveView.save(); }
            catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger("Yachiyo/FakeAdmin").warn("Could not snapshot the local session", e);
            }
        }

        void tick() {
            if (client.world != world || client.player != actor) return;
            if (loaded(actor.getBlockPos())) lastLoaded = actor.getEntityPos();
            else {
                Vec3d safe = loaded(BlockPos.ofFloored(lastLoaded)) ? lastLoaded : body.getEntityPos();
                if (actor.hasVehicle()) actor.stopRiding();
                actor.refreshPositionAfterTeleport(safe);
                actor.setVelocity(Vec3d.ZERO);
            }
            manager.tickLocal();
            if (actor.isSleeping() && actor.getSleepTimer() >= 100) {
                dayOffset += 24000 - Math.floorMod(world.getTimeOfDay(),24000L);
                actor.wakeUp(false,true);
            }
        }

        public boolean loaded(BlockPos pos) {
            return !world.isOutOfHeightLimit(pos) && tracksChunk(pos.getX() >> 4, pos.getZ() >> 4);
        }

        boolean tracksChunk(int x, int z) { return world.getChunkManager().isChunkLoaded(x, z); }

        void removeLocalState() {
            saveOnExit();
            if (actor.hasVehicle()) actor.stopRiding();
            ((dev.yachiyoc.platform.ChatHudAccessor)client.inGameHud.getChatHud()).yachiyoc$removeLocal(feedback);
            changes.restore();
            manager.removeLocalEntities();
            world.removeEntity(actor.getId(), Entity.RemovalReason.DISCARDED);
        }

        void detach() {
            saveOnExit();
            closing = true;
            receiving = true;
            dev.yachiyoc.net.PostManager.clear();
            boolean same = client.world == world;
            if (same && client.player == actor && client.currentScreen != null && client.currentScreen != openingScreen
                    && !(client.currentScreen instanceof dev.yachiyoc.ui.ClickGuiScreen)) client.setScreen(null);
            if (same && (client.player == actor || client.player == body)) {
                client.player = body;
                client.interactionManager = originalManager;
                client.setCameraEntity(originalCamera != null && !originalCamera.isRemoved() ? originalCamera : body);
                if (bodyScreen != null && connection.isOpen()) client.setScreen(bodyScreen);
            }
            removeLocalState();
        }
    }

    public static final class LocalPlayer extends ClientPlayerEntity {
        private final Session session;
        LocalPlayer(Session session) {
            super(session.client, session.world, session.handler, session.body.getStatHandler(),
                    session.body.getRecipeBook(), PlayerInput.DEFAULT, false);
            this.session = session;
        }
        @Override public GameMode getGameMode() {
            return session == null ? GameMode.CREATIVE : session.manager.getCurrentGameMode();
        }
        @Override public net.minecraft.entity.player.SkinTextures getSkin() {
            return session == null ? super.getSkin() : session.body.getSkin();
        }
        @Override public boolean dropSelectedItem(boolean all) {
            var stack = getInventory().dropSelectedItem(all);
            session.manager.drop(stack);
            return !stack.isEmpty();
        }
        @Override protected void tickGliding() {
            super.tickGliding();
            if (!isGliding()) return;
            if (!canGlide() || isTouchingWater()) {
                stopGliding();
                return;
            }
            if (isCreative() || (getGlidingTicks() + 1) % 20 != 0) return;
            var slots = net.minecraft.entity.EquipmentSlot.VALUES.stream()
                    .filter(slot -> canGlideWith(getEquippedStack(slot), slot)).toList();
            if (slots.isEmpty()) return;
            var stack = getEquippedStack(slots.get(random.nextInt(slots.size())));
            var unbreaking = getRegistryManager().getOrThrow(net.minecraft.registry.RegistryKeys.ENCHANTMENT)
                    .getOrThrow(net.minecraft.enchantment.Enchantments.UNBREAKING);
            int level = net.minecraft.enchantment.EnchantmentHelper.getLevel(unbreaking, stack);
            if (stack.isDamageable() && random.nextInt(level + 1) == 0) stack.setDamage(stack.getDamage() + 1);
        }
        @Override public void pushAwayFrom(Entity other) {
            if (other != session.body) super.pushAwayFrom(other);
        }
    }
}
