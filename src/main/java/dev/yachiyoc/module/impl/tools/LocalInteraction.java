package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.mixin.LocalScreenAccess;
import net.minecraft.block.*;
import net.minecraft.block.entity.CommandBlockBlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.entity.vehicle.*;
import net.minecraft.inventory.Inventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.entity.projectile.thrown.*;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.text.Text;
import net.minecraft.network.packet.c2s.play.UpdateCommandBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSignC2SPacket;
import java.util.LinkedHashSet;
import java.util.Set;

final class LocalInteraction extends ClientPlayerInteractionManager {
    private final FakeAdmin.Session session;
    final LocalRedstone redstone;
    final LocalBlast blast;
    final LocalRecipes recipes;
    final LocalHoppers hoppers;
    final LocalFluids fluids;
    final LocalCartCopies cartCopies = new LocalCartCopies();
    private final Set<Entity> spawned = new LinkedHashSet<>();
    private final java.util.Map<StorageMinecartEntity,Inventory> cartInventories = new java.util.WeakHashMap<>();
    private int nextEntityId = -2;
    LocalInteraction(FakeAdmin.Session session) {
        super(session.client, session.handler);
        this.session = session;
        redstone = new LocalRedstone(session);
        blast = new LocalBlast(session);
        recipes = new LocalRecipes(session);
        fluids = new LocalFluids(session);
        hoppers = new LocalHoppers(session);
    }

    @Override public ActionResult interactBlock(ClientPlayerEntity player, Hand hand, BlockHitResult hit) {
        BlockPos pos = hit.getBlockPos();
        if (!session.loaded(pos)) return ActionResult.FAIL;
        var world = session.world;
        var state = world.getBlockState(pos);
        var held = player.getStackInHand(hand);
        if (!player.isSpectator() && held.isOf(Items.END_CRYSTAL)) {
            var above = pos.up();
            if (!(state.isOf(Blocks.OBSIDIAN) || state.isOf(Blocks.BEDROCK)) || !session.loaded(above)
                    || !world.isAir(above) || !world.getOtherEntities(null,
                    new net.minecraft.util.math.Box(above).stretch(0,1,0)).isEmpty()) return ActionResult.FAIL;
            var crystal = new net.minecraft.entity.decoration.EndCrystalEntity(world,pos.getX()+0.5,pos.getY()+1,pos.getZ()+0.5);
            crystal.setShowBottom(false);
            spawn(crystal);
            held.decrementUnlessCreative(1,player);
            return ActionResult.SUCCESS;
        }
        if (!player.isSpectator() && state.isOf(Blocks.TNT) && (held.isOf(Items.FLINT_AND_STEEL) || held.isOf(Items.FIRE_CHARGE))) {
            blast.prime(pos,false);
            if (!player.isCreative()) {
                if (held.isOf(Items.FIRE_CHARGE)) held.decrement(1);
                else if (held.getDamage()+1 >= held.getMaxDamage()) held.decrement(1);
                else held.setDamage(held.getDamage()+1);
            }
            return ActionResult.SUCCESS;
        }
        if (!player.shouldCancelInteraction() || player.getStackInHand(hand).isEmpty()) {
            if (world.getBlockEntity(pos) instanceof CommandBlockBlockEntity command && player.isCreativeLevelTwoOp()) {
                player.openCommandBlockScreen(command);
                if (session.client.currentScreen instanceof net.minecraft.client.gui.screen.ingame.CommandBlockScreen screen)
                    screen.updateCommandBlock();
                return ActionResult.SUCCESS;
            }
            var factory = state.createScreenHandlerFactory(world, pos);
            if (factory != null) {
                hoppers.near(pos);
                session.changes.remember(pos);
                if (state.getBlock() instanceof ChestBlock) {
                    for (Direction dir : Direction.Type.HORIZONTAL) {
                        var adjacent = pos.offset(dir);
                        if (world.getBlockState(adjacent).getBlock() == state.getBlock()) session.changes.remember(adjacent);
                    }
                }
                var menu = factory.createMenu(1, player.getInventory(), player);
                if (menu != null) {
                    if (world.getBlockEntity(pos) instanceof net.minecraft.block.entity.AbstractFurnaceBlockEntity)
                        recipes.openFurnace(pos);
                    show(menu, factory.getDisplayName());
                    return ActionResult.SUCCESS;
                }
            }
            if (!player.isSpectator()) {
                if (state.getBlock() instanceof BedBlock) return useBed(pos,state);
                if (state.getBlock() instanceof LeverBlock lever) {
                    lever.togglePower(state,world,pos,player);
                    return ActionResult.SUCCESS;
                }
                if (state.getBlock() instanceof ButtonBlock button) {
                    if (!state.get(Properties.POWERED)) {
                        button.powerOn(state,world,pos,player);
                        redstone.releaseButton(pos,state);
                    }
                    return ActionResult.SUCCESS;
                }
            }
        }
        ItemStack stack = player.getStackInHand(hand);
        if (!player.isSpectator() && stack.isOf(Items.FIREWORK_ROCKET) && !player.isGliding()) {
            Vec3d origin = hit.getPos().add(Vec3d.of(hit.getSide().getVector()).multiply(0.15));
            spawn(new FireworkRocketEntity(world,player,origin.x,origin.y,origin.z,stack));
            stack.decrementUnlessCreative(1,player);
            return ActionResult.SUCCESS;
        }
        if (!player.isSpectator() && stack.getItem() instanceof net.minecraft.item.SpawnEggItem egg) {
            var target = pos.offset(hit.getSide());
            if (!session.loaded(target)) return ActionResult.FAIL;
            var entity = egg.getEntityType(stack).create(world, net.minecraft.entity.SpawnReason.SPAWN_ITEM_USE);
            if (entity == null) return ActionResult.FAIL;
            entity.refreshPositionAndAngles(Vec3d.ofBottomCenter(target), player.getYaw(), 0);
            spawn(entity);
            stack.decrementUnlessCreative(1, player);
            return ActionResult.SUCCESS;
        }
        return super.interactBlock(player, hand, hit);
    }

    private ActionResult useBed(BlockPos clicked, BlockState state) {
        var world = session.world;
        var head = state.get(BedBlock.PART) == net.minecraft.block.enums.BedPart.HEAD
                ? clicked : clicked.offset(state.get(BedBlock.FACING));
        var pillow = world.getBlockState(head);
        if (!pillow.isOf(state.getBlock()) || pillow.get(BedBlock.PART) != net.minecraft.block.enums.BedPart.HEAD)
            return ActionResult.PASS;
        var rule = world.getEnvironmentAttributes().getAttributeValue(net.minecraft.world.attribute.EnvironmentAttributes.BED_RULE_GAMEPLAY,head);
        var foot = head.offset(pillow.get(BedBlock.FACING).getOpposite());
        if (rule.explodes()) {
            world.removeBlock(head,false);
            blast.explode(Vec3d.ofCenter(head),5);
        } else if (pillow.get(BedBlock.OCCUPIED)) {
            session.actor.sendMessage(Text.translatable("block.minecraft.bed.occupied"),true);
        } else if (!withinBedRange(head) && !withinBedRange(foot)) {
            session.actor.sendMessage(Text.translatable("block.minecraft.bed.too_far_away"),true);
        } else if (world.getBlockState(head.up()).shouldSuffocate(world,head.up()) || world.getBlockState(foot.up()).shouldSuffocate(world,foot.up())) {
            session.actor.sendMessage(Text.translatable("block.minecraft.bed.obstructed"),true);
        } else if (!rule.canSleep(world)) {
            rule.errorMessage().ifPresentOrElse(msg -> session.actor.sendMessage(msg,true),
                    () -> session.actor.sendMessage(Text.translatable("block.minecraft.bed.no_sleep"),true));
        } else session.actor.trySleep(head);
        return ActionResult.SUCCESS;
    }

    private boolean withinBedRange(BlockPos pos) {
        var delta = session.actor.getEntityPos().subtract(Vec3d.ofBottomCenter(pos));
        return Math.abs(delta.x) <= 3 && Math.abs(delta.y) <= 2 && Math.abs(delta.z) <= 3;
    }

    void editSign(UpdateSignC2SPacket edit) {
        var pos = edit.getPos();
        if (!(session.world.getBlockEntity(pos) instanceof SignBlockEntity sign) || sign.isWaxed()) return;
        session.changes.remember(pos);
        var text = sign.getText(edit.isFront());
        String[] lines = edit.getText();
        for (int i = 0; i < lines.length; i++) text = text.withMessage(i, Text.literal(lines[i]));
        sign.setText(text, edit.isFront());
    }

    void editCommandBlock(UpdateCommandBlockC2SPacket edit) {
        var pos = edit.getPos();
        var world = session.world;
        if (!session.actor.isCreativeLevelTwoOp() || !(world.getBlockEntity(pos) instanceof CommandBlockBlockEntity)) return;
        session.changes.remember(pos);
        Block block = switch (edit.getType()) {
            case AUTO -> Blocks.REPEATING_COMMAND_BLOCK;
            case SEQUENCE -> Blocks.CHAIN_COMMAND_BLOCK;
            case REDSTONE -> Blocks.COMMAND_BLOCK;
        };
        world.setBlockState(pos, block.getDefaultState().with(Properties.FACING, world.getBlockState(pos).get(Properties.FACING))
                .with(CommandBlock.CONDITIONAL, edit.isConditional()), Block.NOTIFY_LISTENERS);
        if (world.getBlockEntity(pos) instanceof CommandBlockBlockEntity entity) {
            entity.getCommandExecutor().setCommand(edit.getCommand());
            entity.getCommandExecutor().setTrackOutput(edit.shouldTrackOutput());
            entity.setAuto(edit.isAlwaysActive());
            redstone.changed(pos);
        }
    }

    @SuppressWarnings("unchecked")
    private <T extends ScreenHandler> void show(T menu, Text title) {
        var provider = LocalScreenAccess.yachiyoc$provider((ScreenHandlerType<T>)menu.getType());
        if (provider != null) {
            session.actor.currentScreenHandler = menu;
            session.client.setScreen(provider.create(menu, session.actor.getInventory(), title));
        }
    }

    @Override public void clickButton(int syncId, int button) {
        if (session.actor.currentScreenHandler.syncId == syncId)
            session.actor.currentScreenHandler.onButtonClick(session.actor, button);
    }

    @Override public boolean breakBlock(BlockPos pos) {
        if (!session.loaded(pos)) return false;
        BlockState state = session.world.getBlockState(pos);
        ItemStack drop = state.getPickStack(session.world, pos, false);
        boolean broken = super.breakBlock(pos);
        if (broken && !session.actor.isCreative() && !drop.isEmpty())
            spawn(new ItemEntity(session.world, pos.getX()+0.5, pos.getY()+0.5, pos.getZ()+0.5, drop));
        return broken;
    }

    @Override public void pickItemFromBlock(BlockPos pos, boolean copyData) {
        if (!session.loaded(pos)) return;
        ItemStack stack = session.world.getBlockState(pos).getPickStack(session.world, pos, copyData);
        if (!stack.isEmpty()) session.actor.getInventory().swapStackWithHotbar(stack);
    }

    @Override public void clickCreativeStack(ItemStack stack, int slot) {
        var menu = session.actor.playerScreenHandler;
        if (session.actor.isCreative() && slot >= 1 && slot < menu.slots.size())
            menu.getSlot(slot).setStack(stack.copy());
    }

    @Override public void dropCreativeStack(ItemStack stack) { drop(stack.copy()); }

    void drop(ItemStack stack) {
        if (stack.isEmpty()) return;
        var player = session.actor;
        var item = new ItemEntity(session.world, player.getX(), player.getEyeY()-0.2, player.getZ(), stack);
        item.setVelocity(player.getRotationVec(1).multiply(0.3));
        item.setPickupDelay(30);
        spawn(item);
    }

    @Override public ActionResult interactItem(PlayerEntity player, Hand hand) {
        if (player.isSpectator()) return ActionResult.PASS;
        ItemStack stack = player.getStackInHand(hand);
        if (stack.isOf(Items.FIREWORK_ROCKET) && player.isGliding()) {
            spawn(new FireworkRocketEntity(session.world,stack,player));
            stack.decrementUnlessCreative(1,player);
            return ActionResult.SUCCESS;
        }
        ProjectileEntity projectile;
        if (stack.isOf(Items.SNOWBALL)) projectile = new SnowballEntity(session.world, player, stack);
        else if (stack.isOf(Items.EGG)) projectile = new EggEntity(session.world, player, stack);
        else if (stack.isOf(Items.ENDER_PEARL)) projectile = new EnderPearlEntity(session.world, player, stack);
        else if (stack.isOf(Items.EXPERIENCE_BOTTLE)) projectile = new ExperienceBottleEntity(session.world, player, stack);
        else if (stack.isOf(Items.SPLASH_POTION)) projectile = new SplashPotionEntity(session.world, player, stack);
        else if (stack.isOf(Items.LINGERING_POTION)) projectile = new LingeringPotionEntity(session.world, player, stack);
        else return super.interactItem(player, hand);
        projectile.setVelocity(player, player.getPitch(), player.getYaw(), 0, 1.5F, 1);
        spawn(projectile);
        stack.decrementUnlessCreative(1, player);
        return ActionResult.SUCCESS;
    }

    @Override public void stopUsingItem(PlayerEntity player) {
        var bow = player.getActiveItem();
        if (bow.getItem() instanceof net.minecraft.item.BowItem) {
            var arrow = player.getProjectileType(bow);
            float charge = net.minecraft.item.BowItem.getPullProgress(player.getItemUseTime());
            if (charge >= 0.1F && (player.isCreative() || !arrow.isEmpty())) {
                var projectile = new net.minecraft.entity.projectile.ArrowEntity(session.world, player,
                        arrow.isEmpty() ? new ItemStack(Items.ARROW) : arrow.copyWithCount(1), bow);
                projectile.setVelocity(player, player.getPitch(), player.getYaw(), 0, charge * 3, 1);
                projectile.setCritical(charge >= 1);
                spawn(projectile);
                arrow.decrementUnlessCreative(1, player);
            }
        }
        super.stopUsingItem(player);
    }

    @Override public ActionResult interactEntity(PlayerEntity player, Entity target, Hand hand) {
        if (target instanceof AbstractBoatEntity boat && spawned.contains(boat)) {
            if (boat instanceof AbstractChestBoatEntity chest && (player.shouldCancelInteraction() || boat.hasPassengers())) {
                show(net.minecraft.screen.GenericContainerScreenHandler.createGeneric9x3(1,player.getInventory(),chest),chest.getDisplayName());
                return ActionResult.SUCCESS;
            }
            if (!player.isSpectator() && !player.shouldCancelInteraction() && player.startRiding(boat)) return ActionResult.SUCCESS;
            return ActionResult.PASS;
        }
        if (!(target instanceof AbstractMinecartEntity cart)) return super.interactEntity(player,target,hand);
        if (cart instanceof StorageMinecartEntity storage) {
            Inventory inventory = spawned.contains(cart) ? storage : cartInventories.computeIfAbsent(storage, source -> {
                var copy = new SimpleInventory(source.size());
                for (int i=0; i<source.size(); i++) copy.setStack(i,source.getStack(i).copy());
                return copy;
            });
            var menu = cart instanceof HopperMinecartEntity
                    ? new net.minecraft.screen.HopperScreenHandler(1,player.getInventory(),inventory)
                    : net.minecraft.screen.GenericContainerScreenHandler.createGeneric9x3(1,player.getInventory(),inventory);
            show(menu,cart.getDisplayName());
            return ActionResult.SUCCESS;
        }
        if (player.isSpectator()) return ActionResult.PASS;
        if (!spawned.contains(cart)) {
            if (cart.hasPassengers() || player.shouldCancelInteraction()
                    || !(cart instanceof MinecartEntity || cart instanceof FurnaceMinecartEntity)) return ActionResult.PASS;
            cart = cartCopies.forInput(session,cart);
            if (cart == null || cart.isRemoved()) return ActionResult.PASS;
        }
        if (cart instanceof MinecartEntity) {
            if (!player.shouldCancelInteraction() && !cart.hasPassengers() && player.startRiding(cart))
                return ActionResult.SUCCESS;
            return ActionResult.PASS;
        }
        return super.interactEntity(player,cart,hand);
    }

    @Override public void attackEntity(PlayerEntity player, Entity target) {
        // A tracked entity continues to belong to the server even during a preview.
        if (spawned.contains(target) && !player.isSpectator()) {
            if (target instanceof net.minecraft.entity.decoration.EndCrystalEntity crystal) {
                crystal.discard();
                blast.explode(crystal.getEntityPos(),6.0F);
            } else if (target instanceof AbstractMinecartEntity cart) {
                cart.setDamageWobbleTicks(10);
                cart.setDamageWobbleSide(-cart.getDamageWobbleSide());
                cart.setDamageWobbleStrength(cart.getDamageWobbleStrength() +
                        10*(float)player.getAttributeValue(net.minecraft.entity.attribute.EntityAttributes.ATTACK_DAMAGE));
                if (player.isCreative() || cart.getDamageWobbleStrength() > 40) {
                    if (!player.isCreative()) {
                        var stack = cart.getPickBlockStack();
                        if (stack != null) dropAt(cart,stack);
                    }
                    if (cart instanceof StorageMinecartEntity storage) {
                        for (int i=0; i<storage.size(); i++) dropAt(cart,storage.removeStack(i));
                    }
                    cart.discard();
                }
            } else if (target instanceof net.minecraft.entity.LivingEntity living)
                living.setHealth(Math.max(0, living.getHealth() - (float) player.getAttributeValue(
                        net.minecraft.entity.attribute.EntityAttributes.ATTACK_DAMAGE)));
            else target.discard();
        }
    }

    private void dropAt(Entity entity, ItemStack stack) {
        if (!stack.isEmpty()) spawn(new ItemEntity(session.world,entity.getX(),entity.getY(),entity.getZ(),stack));
    }

    boolean owns(Entity entity) { return spawned.contains(entity); }

    void forEachSavedEntity(java.util.function.Consumer<Entity> consumer) {
        for (Entity entity : spawned)
            if (!entity.isRemoved() && !cartCopies.isCopy(entity)) consumer.accept(entity);
    }

    void unloadEntities(long chunk, LocalArchive.View view) {
        var parked = spawned.stream().filter(entity -> entity.getChunkPos().toLong() == chunk
                && !entity.isRemoved() && !cartCopies.isCopy(entity)).toList();
        parked.forEach(view::park);
        parked.forEach(Entity::discard);
        spawned.removeAll(parked);
    }

    void spawn(Entity entity) {
        while (session.world.getEntityById(nextEntityId) != null) nextEntityId--;
        entity.setId(nextEntityId--);
        session.world.addEntity(entity);
        spawned.add(entity);
    }

    void tickLocal() {
        recipes.tick();
        redstone.tick();
        hoppers.tick();
        fluids.tick();
        var detonated = new java.util.ArrayList<net.minecraft.entity.TntEntity>();
        var cartBlasts = new java.util.ArrayList<TntMinecartEntity>();
        if (session.actor.hasVehicle() && session.actor.input.playerInput.sneak()) session.actor.stopRiding();
        spawned.removeIf(entity -> {
            if (entity instanceof net.minecraft.entity.TntEntity tnt && tnt.getFuse() <= 0) {
                detonated.add(tnt);
                return true;
            }
            if (entity.isRemoved()) return true;
            if (!session.loaded(entity.getBlockPos())) {
                if (session.savesEdits() && !session.world.isOutOfHeightLimit(entity.getBlockPos()) && !cartCopies.isCopy(entity))
                    session.archiveView.park(entity);
                entity.discard();
                return true;
            }
            if (entity instanceof AbstractMinecartEntity cart) {
                LocalMinecarts.tick(session,cart);
                if (cart instanceof TntMinecartEntity tnt && tnt.getFuseTicks() == 0) {
                    cartBlasts.add(tnt);
                    tnt.discard();
                }
                if (cart instanceof HopperMinecartEntity hopper && hopper.isEnabled()) {
                    for (ItemEntity item : session.world.getEntitiesByClass(ItemEntity.class,
                            cart.getBoundingBox().expand(0.25,0.5,0.25),spawned::contains))
                        if (net.minecraft.block.entity.HopperBlockEntity.extract(hopper,item)) break;
                }
            }
            if (entity instanceof FireworkRocketEntity rocket) {
                var timer = (dev.yachiyoc.mixin.LocalFireworkAccess)rocket;
                if (timer.yachiyoc$life() > timer.yachiyoc$lifetime()) {
                    rocket.handleStatus(net.minecraft.entity.EntityStatuses.EXPLODE_FIREWORK_CLIENT);
                    rocket.discard();
                }
            }
            if (entity instanceof net.minecraft.entity.FallingBlockEntity egg && egg.isOnGround()) {
                var pos = egg.getBlockPos();
                if (session.world.getBlockState(pos).isReplaceable() && !FallingBlock.canFallThrough(session.world.getBlockState(pos.down())))
                    session.world.setBlockState(pos,egg.getBlockState(),Block.NOTIFY_ALL);
                egg.discard();
            }
            if (entity instanceof ItemEntity loose) {
                hoppers.track(loose.getBlockPos());
                hoppers.track(loose.getBlockPos().down());
            }
            if (entity instanceof ItemEntity item && !item.cannotPickup() && item.getBoundingBox().intersects(
                    session.actor.getBoundingBox().expand(0.5))) {
                session.collectStack(item.getStack());
                if (item.getStack().isEmpty()) item.discard();
            }
            if (entity instanceof ThrownItemEntity projectile) {
                Vec3d from = projectile.getEntityPos();
                var hit = session.world.raycast(new net.minecraft.world.RaycastContext(from, from.add(projectile.getVelocity()),
                        net.minecraft.world.RaycastContext.ShapeType.COLLIDER, net.minecraft.world.RaycastContext.FluidHandling.NONE, projectile));
                if (hit.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK) {
                    if (projectile instanceof EnderPearlEntity) session.actor.refreshPositionAfterTeleport(hit.getPos());
                    projectile.discard();
                }
            }
            return entity.isRemoved();
        });
        cartCopies.update(session.actor);
        detonated.forEach(blast::explode);
        for (var tnt : cartBlasts) {
            double speed = Math.min(5,tnt.getVelocity().horizontalLength());
            blast.explode(tnt.getEntityPos(),(float)(4 + session.world.random.nextDouble()*1.5*speed));
        }
    }

    void removeLocalEntities() {
        spawned.forEach(Entity::discard);
        spawned.clear();
        cartCopies.clear();
        cartInventories.clear();
    }
}
