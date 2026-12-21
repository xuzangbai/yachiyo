package dev.yachiyoc.item;

import com.mojang.authlib.GameProfile;
import com.google.gson.JsonPrimitive;
import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.module.impl.player.AirPlace;
import dev.yachiyoc.module.impl.tools.structure.StructureFixtures;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.common.SyncedClientOptions;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.UUID;

public final class AirPlacementTest {
    public static void main(String[] args) throws Exception {
        var loader = new Knot(EnvType.CLIENT).init(new String[]{"--gameDir", "."});
        loader.loadClass(AirPlacementTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws Exception {
        if (!AirPlacementTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        Class.forName("net.minecraft.client.MinecraftClient", false, AirPlacementTest.class.getClassLoader());
        Class.forName("net.minecraft.client.network.ClientPlayNetworkHandler", false, AirPlacementTest.class.getClassLoader());
        StructureFixtures.withWorld(AirPlacementTest::check);
        System.out.println("Air placement settings, targeting, collisions, item checks and mixins passed");
    }

    private static void check(ServerWorld world) {
        var registry = new ModuleRegistry();
        var module = new AirPlace();
        registry.register(module);
        assert module.category() == ModuleCategory.PLAYER && module.implemented() && !module.enabled();
        var config = new ConfigData();
        registry.save(config);
        var settings = config.moduleSettings.get("air_place");
        assert settings.get("distance").getAsDouble() == 3 && settings.get("preview").getAsBoolean();
        settings.put("distance", new JsonPrimitive(2.5));
        settings.put("preview", new JsonPrimitive(false));
        config.moduleStates.put("air_place", true);
        registry.load(config);
        registry.save(config);
        assert module.enabled() && !config.moduleSettings.get("air_place").get("preview").getAsBoolean();
        assert config.moduleSettings.get("air_place").get("distance").getAsDouble() == 2.5;
        module.setEnabled(false);

        var player = new ServerPlayerEntity(world.getServer(), world, new GameProfile(UUID.randomUUID(), "Tester"),
                SyncedClientOptions.createDefault());
        world.getChunk(0, 0);
        player.setPosition(8.5, 240, 8.5);
        var eye = player.getEyePos();
        var target = new BlockPos(8, 241, 11);
        var end = eye.add(0, 0, 4.5);
        var miss = BlockHitResult.createMissed(end, Direction.NORTH, BlockPos.ofFloored(end));
        assert target.equals(AirPlacement.alongRay(player, miss, 3));
        assert target.south().equals(AirPlacement.alongRay(player, miss, 6)) : "Stay inside strict reach";
        assert AirPlacement.alongRay(player, new BlockHitResult(end, Direction.NORTH, target, false), 3) == null;
        assert AirPlacement.alongRay(player, new EntityHitResult(player), 3) == null;
        assert AirPlacement.alongRay(player, null, 3) == null;
        assert AirPlacement.alongRay(player, miss, -1) == null;
        var preview = AirPlacement.previewHit(player, target);
        assert preview != null && preview.getBlockPos().equals(target) : "Plan before switching to the building stack";
        assert AirPlacement.check(player, target, Hand.MAIN_HAND) == null;
        player.setStackInHand(Hand.MAIN_HAND, Items.STONE.getDefaultStack());
        player.setStackInHand(Hand.OFF_HAND, Items.TORCH.getDefaultStack());
        assert AirPlacement.check(player, target, Hand.OFF_HAND) == null : "Torch needs support";
        assert AirPlacement.check(player, target.south(4), Hand.MAIN_HAND) == null;
        assert AirPlacement.check(player, BlockPos.ofFloored(eye), Hand.MAIN_HAND) == null;
        var mutable = target.mutableCopy();
        var hit = AirPlacement.check(player, mutable, Hand.MAIN_HAND);
        mutable.move(Direction.DOWN);
        assert hit != null && hit.getBlockPos().equals(target) && hit.getSide() == Direction.NORTH;
        assert world.isAir(target) && player.getMainHandStack().getCount() == 1 : "Preview is read-only";
        player.setStackInHand(Hand.OFF_HAND, Items.OAK_PLANKS.getDefaultStack());
        assert AirPlacement.check(player, target, Hand.OFF_HAND) != null;
        assert AirPlacement.check(player, new BlockPos(8, 244, 8), Hand.MAIN_HAND).getSide() == Direction.DOWN;
        checkSideHit(player, target);
        checkSharedEdge(player, target);
        player.setPosition(8.5, 240, 8.5);
        player.setStackInHand(Hand.MAIN_HAND, Items.STONE.getDefaultStack());
        player.getAbilities().allowModifyWorld = false;
        assert AirPlacement.check(player, target, Hand.MAIN_HAND) == null;
        player.getAbilities().allowModifyWorld = true;
        world.setBlockState(target.north(), Blocks.STONE.getDefaultState());
        assert AirPlacement.previewHit(player, target) == null;
        assert AirPlacement.previewHit(player, target.north()) == null;
        assert AirPlacement.check(player, target, Hand.MAIN_HAND) == null : "No placement through a wall";
        assert AirPlacement.check(player, target.north(), Hand.MAIN_HAND) == null : "Occupied cell";
        var through = AirPlacement.check(player, target, Hand.MAIN_HAND, true);
        assert through != null && through.getBlockPos().equals(target);
        assert through.getSide() == hit.getSide() && through.getPos().equals(hit.getPos());
        assert AirPlacement.check(player, target.north(), Hand.MAIN_HAND, true) == null : "Keep the wall intact";
        assert AirPlacement.check(player, target.south(4), Hand.MAIN_HAND, true) == null : "Keep the reach limit";
        assert AirPlacement.previewHit(player, target) == null : "Manual placement still checks occlusion";
        assert AirPlacement.check(player, target, Hand.MAIN_HAND, true, hit) != null;
        assert AirPlacement.check(player, target, Hand.MAIN_HAND, true, hit.withSide(Direction.SOUTH)) == null;
    }

    private static void checkSideHit(ServerPlayerEntity player, BlockPos target) {
        // Stand 0.32 blocks in front and 0.12 beyond the east edge. The center ray only sees north.
        player.setPosition(9.12, 240, 10.68);
        player.setStackInHand(Hand.MAIN_HAND, Items.END_ROD.getDefaultStack());
        var center = AirPlacement.check(player, target, Hand.MAIN_HAND);
        assert center != null && center.getSide() == Direction.NORTH;
        var point = target.toCenterPos().add(.5, 0, 0);
        var planned = AirPlacement.previewHit(player, target, false, point, null);
        assert planned != null && planned.getSide() == Direction.EAST;
        var side = AirPlacement.check(player, target, Hand.MAIN_HAND, false, planned);
        assert side != null && side.getSide() == Direction.EAST && side.getPos().squaredDistanceTo(point) < 1e-12;
        var context = new ItemPlacementContext(player, Hand.MAIN_HAND, player.getMainHandStack(), side);
        assert Blocks.END_ROD.getPlacementState(context).get(Properties.FACING) == Direction.EAST;
        player.setStackInHand(Hand.MAIN_HAND, Items.OAK_LOG.getDefaultStack());
        var log = AirPlacement.check(player, target, Hand.MAIN_HAND, false, planned);
        assert log != null;
        context = new ItemPlacementContext(player, Hand.MAIN_HAND, player.getMainHandStack(), log);
        assert Blocks.OAK_LOG.getPlacementState(context).get(Properties.AXIS) == Direction.Axis.X;
        assert AirPlacement.check(player, target, Hand.MAIN_HAND, false, planned.withSide(Direction.NORTH)) == null;
        assert AirPlacement.check(player, target.east(), Hand.MAIN_HAND, false, planned) == null;
        player.setPosition(8.545, 240, 10.68);
        assert AirPlacement.check(player, target, Hand.MAIN_HAND, false, planned) == null : "Side no longer exposed";
        assert AirPlacement.check(player, target, Hand.MAIN_HAND).getSide() == Direction.NORTH;
    }

    private static void checkSharedEdge(ServerPlayerEntity player, BlockPos target) {
        player.setPosition(8, 240, 12.301);
        player.setStackInHand(Hand.MAIN_HAND, Items.END_ROD.getDefaultStack());
        var west = target.toCenterPos().add(-.5, 0, 0);
        var first = AirPlacement.previewHit(player, target, false, west, null);
        var edge = AirPlacement.previewHit(player, target, false, west, Direction.WEST);
        assert first != null && first.getSide() == Direction.SOUTH;
        assert edge != null && edge.getSide() == Direction.WEST && edge.getPos().equals(first.getPos());
        assert AirPlacement.check(player, target, Hand.MAIN_HAND, false, edge) != null;
        assert AirPlacement.previewHit(player, target, false, west, Direction.EAST) == null;
        player.setPosition(8.001, 240, 12.301);
        assert AirPlacement.check(player, target, Hand.MAIN_HAND, false, edge) == null : "Behind the west face";

        player.setPosition(8.75, 240, 12);
        player.setStackInHand(Hand.MAIN_HAND, Items.OAK_SLAB.getDefaultStack());
        var above = target.up();
        var south = above.toCenterPos().add(0, 0, .5);
        var lower = AirPlacement.previewHit(player, above, false, south, Direction.SOUTH);
        assert lower != null && lower.getSide() == Direction.SOUTH;
        assert AirPlacement.check(player, above, Hand.MAIN_HAND, false, lower) != null;
        var context = new ItemPlacementContext(player, Hand.MAIN_HAND, player.getMainHandStack(), lower);
        assert Blocks.OAK_SLAB.getPlacementState(context).get(Properties.SLAB_TYPE) == SlabType.BOTTOM;
        player.setPosition(8.75, 240, 11.999);
        assert AirPlacement.check(player, above, Hand.MAIN_HAND, false, lower) == null : "Hidden side stays hidden";
    }
}
