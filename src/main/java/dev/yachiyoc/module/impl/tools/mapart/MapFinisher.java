package dev.yachiyoc.module.impl.tools.mapart;

import net.minecraft.block.AnvilBlock;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.MapIdComponent;
import net.minecraft.item.FilledMapItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.RenameItemC2SPacket;
import net.minecraft.screen.AnvilScreenHandler;
import net.minecraft.screen.CartographyTableScreenHandler;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Only the elected client makes a map. Existing filled maps are never candidates for a workstation. */
final class MapFinisher {
    private enum Step { CENTER, SUPPLY, DRAW, EXPLORE, LOCK, VERIFY, RENAME, OUTPUT, CHECK, CLEAR }
    private final MapActions actions;
    private final MinecraftClient mc;
    private final MapArt job;
    private final BlockPos center;
    private final String name;
    private final Set<MapIdComponent> existing = new HashSet<>();
    private MapIdComponent id;
    private Step step = Step.CENTER;
    private int wait, settling, retries;
    private BlockPos table, output, anvil;
    private boolean triggered, clearing;

    boolean triggered() { return triggered; }

    MapFinisher(MapActions actions, String name, MapTeam.Assignment assignment) {
        this.actions = actions;
        mc = actions.mc;
        job = actions.job;
        center = actions.origin.add(64, 0, 64);
        this.name = name.substring(0, Math.min(name.length(), AnvilScreenHandler.MAX_NAME_LENGTH));
        clearing = assignment.stage() == MapCheckpoint.Stage.CLEARING;
        var pending = assignment.delivery();
        if (pending != null) {
            id = new MapIdComponent(pending.map());
            output = BlockPos.fromLong(pending.box());
            triggered = pending.triggered();
            step = Step.CHECK;
            wait = 10;
        }
    }

    private boolean center() {
        if (center.toBottomCenterPos().squaredDistanceTo(mc.player.getEntityPos()) > 4) {
            actions.approach(center, 1);
            return false;
        }
        actions.stop();
        return true;
    }

    boolean tick() throws IOException {
        if (wait > 0) { wait--; return false; }
        job.status("finish_" + step.name().toLowerCase(java.util.Locale.ROOT));
        var stations = actions.stations;
        switch (step) {
            case CENTER -> {
                if ((clearing || job.output() == MapArt.Output.PRINT) && !job.flushNext()) return true;
                if (!center() || ++settling < 25) return false;
                if (settling == 25) stations.scanCenter(mc.world);
                if (clearing) {
                    step = Step.CLEAR;
                    return false;
                }
                output = stations.find(Items.REDSTONE_BLOCK, center);
                if (job.output() == MapArt.Output.PRINT || output == null && job.output() == MapArt.Output.AUTO
                        && !stations.labels.containsValue(Items.REDSTONE)) {
                    if (!job.flushNext()) return true;
                    job.clearing();
                    step = Step.CLEAR;
                    return false;
                }
                table = stations.table(center);
                anvil = stations.anvil(center);
                if (output == null || table == null || job.rename() && anvil == null) {
                    job.status("station");
                    return false;
                }
                step = Step.SUPPLY;
            }
            case SUPPLY -> {
                if (!need(Items.MAP) || !need(Items.GLASS_PANE)) return false;
                boolean needsLevel = job.rename() && !mc.player.isCreative() && mc.player.experienceLevel < 1;
                if (needsLevel && !need(Items.EXPERIENCE_BOTTLE)) return false;
                if (mc.player.currentScreenHandler != mc.player.playerScreenHandler) {
                    actions.close();
                    return false;
                }
                if (needsLevel) {
                    experience();
                    return false;
                }
                step = Step.DRAW;
            }
            case DRAW -> {
                if (!center()) return false;
                int emptyMap = actions.find(s -> s.isOf(Items.MAP) && s.getCount() == 1);
                if (emptyMap < 0) emptyMap = actions.find(s -> s.isOf(Items.MAP));
                if (emptyMap < 0) { step = Step.SUPPLY; return false; }
                if (!actions.hold(emptyMap)) return false;
                // In survival the last blank map is replaced in hand. Otherwise the result needs a slot.
                if ((mc.player.isCreative() || mc.player.getMainHandStack().getCount() > 1)
                        && actions.find(ItemStack::isEmpty) < 0) {
                    actions.freeFinishSlot(mc.player.playerScreenHandler, Items.MAP);
                    return false;
                }
                rememberMaps();
                mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
                step = Step.EXPLORE;
                wait = 10;
            }
            case EXPLORE -> {
                int map = newMap();
                if (map < 0 || !actions.hold(map)) return false;
                var state = FilledMapItem.getMapState(mc.player.getMainHandStack(), mc.world);
                if (state == null || state.scale != 0) return false;
                // Wait for the map packet, including the far corners, before inserting the pane.
                for (int i = 0; i < MapSheet.AREA; i++) {
                    if (state.colors[i] == 0 && job.progress().sheet.blocks()[i] != Blocks.AIR) {
                        if (++retries > 80) actions.approach(MapSheet.pos(actions.origin, i), 8);
                        return false;
                    }
                }
                actions.stop();
                step = Step.LOCK;
            }
            case LOCK -> lock();
            case VERIFY -> {
                int map = newMap();
                if (map < 0) return false;
                // The server assigns the locked copy a new ID via the table's slot update.
                // Closing before that update leaves the client looking at the old map.
                actions.close();
                if (!actions.hold(map)) return false;
                var state = FilledMapItem.getMapState(mc.player.getMainHandStack(), mc.world);
                if (state == null || !state.locked) return false;
                step = job.rename() ? Step.RENAME : Step.OUTPUT;
            }
            case RENAME -> rename();
            case OUTPUT -> {
                var handler = actions.open(output);
                if (handler == null) return false;
                if (mc.world.getBlockState(output).isOf(Blocks.TRAPPED_CHEST)) triggered = true;
                int map = actions.find(this::mine);
                if (map < 0 || job.rename() && !named(mc.player.getInventory().getStack(map))) {
                    job.status("map_missing");
                    return false;
                }
                // Save the exact locked map before the transfer. Only its owner can check the result.
                job.delivering(new MapCheckpoint.Delivery(mc.player.getUuidAsString(), id.id(), output.asLong(), triggered));
                actions.quick(handler, actions.inventorySlot(handler, map));
                wait = 8;
                step = Step.CHECK;
            }
            case CHECK -> {
                if (actions.find(this::mine) < 0) {
                    actions.close();
                    if (triggered || !job.flushNext()) return true;
                    job.clearing();
                    // A restored transfer started at CHECK and has not surveyed the wash trigger yet.
                    clearing = true;
                    step = settling == 0 ? Step.CENTER : Step.CLEAR;
                } else {
                    // Keep the lid open when full. Reopening a trapped output would send another pulse.
                    job.status("output_full");
                    wait = 60;
                    step = Step.OUTPUT;
                }
            }
            case CLEAR -> {
                if (triggered || !job.flushNext()) return true;
                BlockPos trigger = stations.trigger(center);
                if (trigger == null) return true;
                if (!mc.world.isChunkLoaded(trigger)) {
                    actions.approach(trigger, 1);
                    return false;
                }
                if (!mc.world.getBlockState(trigger).isOf(Blocks.TRAPPED_CHEST)) return false;
                // Direct interaction also reaches the Lotus trigger below the glass and carpet layer.
                if (actions.open(trigger) == null) return false;
                triggered = true;
                actions.close();
                return true;
            }
        }
        return false;
    }

    private boolean need(Item item) {
        if (actions.count(item) > 0) {
            job.supplied(item);
            return true;
        }
        BlockPos box = actions.stations.find(Items.REDSTONE, mc.player.getBlockPos());
        if (box == null) {
            actions.close();
            job.reportShortage(List.of(item));
        } else actions.request(item, 1, box);
        return false;
    }

    private void experience() {
        if (!actions.hold(actions.find(s -> s.isOf(Items.EXPERIENCE_BOTTLE)))) return;
        actions.aim(mc.player.getEntityPos(), () -> {
            if (mc.player.getMainHandStack().isOf(Items.EXPERIENCE_BOTTLE)) {
                mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
                wait = 20;
            }
        });
    }

    private void rememberMaps() {
        for (int i = 0; i < 36; i++) {
            var component = mc.player.getInventory().getStack(i).get(DataComponentTypes.MAP_ID);
            if (component != null) existing.add(component);
        }
    }

    private int newMap() {
        if (id == null) {
            int index = actions.find(s -> s.isOf(Items.FILLED_MAP) && s.contains(DataComponentTypes.MAP_ID)
                    && !existing.contains(s.get(DataComponentTypes.MAP_ID)));
            if (index >= 0) id = mc.player.getInventory().getStack(index).get(DataComponentTypes.MAP_ID);
        }
        return actions.find(this::mine);
    }

    private boolean mine(ItemStack stack) {
        return id != null && stack.isOf(Items.FILLED_MAP) && id.equals(stack.get(DataComponentTypes.MAP_ID));
    }

    private void lock() {
        var handler = actions.open(table);
        if (!(handler instanceof CartographyTableScreenHandler h)) return;
        if (h.getSlot(0).getStack().isEmpty()) {
            actions.quick(h, actions.inventorySlot(h, actions.find(this::mine)));
        } else if (mine(h.getSlot(0).getStack())) {
            if (h.getSlot(1).getStack().isEmpty()) {
                actions.quick(h, actions.inventorySlot(h, actions.find(s -> s.isOf(Items.GLASS_PANE))));
            } else if (h.getSlot(1).getStack().isOf(Items.GLASS_PANE) && h.getSlot(2).getStack().isOf(Items.FILLED_MAP)) {
                existing.add(id);
                actions.quick(h, 2);
                id = null;
                wait = 8;
                step = Step.VERIFY;
            }
        }
    }

    private boolean named(ItemStack stack) {
        var label = stack.getCustomName();
        return label != null && label.getString().equals(name);
    }

    private void rename() {
        if (mc.world.isChunkLoaded(anvil) && mc.world.getBlockState(anvil).isAir()) {
            if (!need(Items.ANVIL) || !actions.hold(actions.find(s -> s.isOf(Items.ANVIL)))) return;
            if (!actions.inRange(anvil)) { actions.approach(anvil, 1); return; }
            var point = anvil.toBottomCenterPos();
            actions.aim(point, () -> {
                if (!mc.world.isAir(anvil) || !mc.player.getMainHandStack().isOf(Items.ANVIL)) return;
                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND,
                        new BlockHitResult(point, Direction.UP, anvil.down(), false));
                wait = 10;
            });
            return;
        }
        if (mc.world.isChunkLoaded(anvil) && !(mc.world.getBlockState(anvil).getBlock() instanceof AnvilBlock)) {
            job.status("station");
            return;
        }
        var handler = actions.open(anvil);
        if (!(handler instanceof AnvilScreenHandler h)) return;
        if (h.getSlot(0).getStack().isEmpty()) {
            actions.quick(h, actions.inventorySlot(h, actions.find(this::mine)));
        } else if (mine(h.getSlot(0).getStack())) {
            if (named(h.getSlot(2).getStack()) && h.getSlot(2).canTakeItems(mc.player)) {
                actions.quick(h, 2);
                actions.close();
                step = Step.OUTPUT;
                wait = 8;
            } else {
                h.setNewItemName(name);
                mc.player.networkHandler.sendPacket(new RenameItemC2SPacket(name));
                wait = 10;
            }
        }
    }
}
