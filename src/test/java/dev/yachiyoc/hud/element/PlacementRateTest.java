package dev.yachiyoc.hud.element;

import com.google.gson.JsonPrimitive;
import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.hud.HudManager;
import dev.yachiyoc.module.impl.tools.structure.StructureFixtures;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

public final class PlacementRateTest {
    public static void main(String[] args) throws Exception {
        var loader = new Knot(EnvType.CLIENT).init(new String[]{"--gameDir", "."});
        loader.loadClass(PlacementRateTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws Exception {
        if (!PlacementRateTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        StructureFixtures.withWorld(world -> {
            checkWindow(world);
            checkConfirmations(world);
            checkSettings();
        });
        System.out.println("Placement rate windows, confirmations and HUD settings passed");
    }

    private static void checkWindow(ServerWorld world) {
        var counter = new PlacementCounter();
        var pos = new BlockPos(8, 240, 8);
        world.getChunk(0, 0);
        assert counter.lastIcon().isEmpty();
        world.setBlockState(pos, Blocks.STONE.getDefaultState());
        counter.placed(world, pos, 0);
        counter.placed(world, pos, 0);
        assert counter.lastIcon().isOf(Items.STONE);
        world.setBlockState(pos, Blocks.OAK_PLANKS.getDefaultState());
        counter.placed(world, pos, 500);
        assert counter.lastIcon().isOf(Items.OAK_PLANKS);
        assert counter.tenthsPerSecond(world, 999, 1) == 30;
        assert counter.tenthsPerSecond(world, 1000, 1) == 10;
        assert counter.tenthsPerSecond(world, 1000, 2) == 15 : "Widening restores recent placements";
        assert counter.tenthsPerSecond(world, 1500, 1) == 0;
        assert counter.tenthsPerSecond(world, 2000, 3) == 10;
        assert counter.tenthsPerSecond(world, 10000, 10) == 1;
        assert counter.tenthsPerSecond(world, 10500, 10) == 0;
        counter.placed(world, pos, 11000);
        assert counter.tenthsPerSecond(world.getServer().getWorld(World.NETHER), 11000, 1) == 0;
        assert counter.lastIcon().isEmpty();
    }

    private static void checkConfirmations(ServerWorld world) {
        var counter = new PlacementCounter();
        var pos = new BlockPos(8, 240, 8);
        world.getChunk(0, 0);
        world.setBlockState(pos, Blocks.STONE.getDefaultState());
        world.setBlockState(pos.east(), Blocks.OAK_PLANKS.getDefaultState());
        counter.predict(world, 3, pos, 100);
        counter.predict(world, 4, pos.east(), 100);
        counter.acknowledge(world, 2, 150);
        assert counter.lastIcon().isEmpty();
        assert counter.tenthsPerSecond(world, 150, 1) == 0;
        counter.acknowledge(world, 5, 200);
        counter.acknowledge(world, 5, 250);
        assert counter.lastIcon().isOf(Items.OAK_PLANKS);
        assert counter.tenthsPerSecond(world, 250, 1) == 20 : "One reply covers both placements exactly once";
        assert counter.tenthsPerSecond(world, 1199, 1) == 20;
        assert counter.tenthsPerSecond(world, 1200, 1) == 0;

        counter.predict(world, 6, pos, 1200);
        var slab = Blocks.OAK_SLAB.getDefaultState();
        world.setBlockState(pos, slab.with(Properties.SLAB_TYPE, SlabType.DOUBLE));
        counter.predict(world, 7, pos, 1201);
        world.setBlockState(pos, slab);
        counter.acknowledge(world, 7, 1250);
        assert counter.lastIcon().isOf(Items.OAK_PLANKS) : "A rejected placement must not change the icon";
        assert counter.tenthsPerSecond(world, 1250, 1) == 0 : "Server corrected both placements";
        counter.predict(world, 8, pos, 1300);
        counter.acknowledge(world, 8, 3300);
        assert counter.tenthsPerSecond(world, 3300, 1) == 0 : "Late response";
        counter.predict(world, 9, pos, 3400);
        counter.reset();
        counter.acknowledge(world, 9, 3500);
        assert counter.tenthsPerSecond(world, 3500, 10) == 0 : "Changing mode clears history and pending requests";
    }

    private static void checkSettings() {
        HudManager.bootstrap();
        var data = new ConfigData();
        data.hudInitialized = true;
        var hud = HudManager.add("placement_rate", 25, 50);
        assert hud instanceof PlacementRateHud;
        HudManager.save(data);
        var settings = data.hudElements.getFirst().settings;
        assert settings.get("window").getAsDouble() == 1 && !settings.get("confirmed").getAsBoolean();
        settings.put("window", new JsonPrimitive(100));
        settings.put("confirmed", new JsonPrimitive(true));
        HudManager.load(data);
        HudManager.save(data);
        var saved = data.hudElements.getFirst();
        assert saved.x == 25 && saved.y == 50;
        assert saved.settings.get("window").getAsDouble() == PlacementCounter.MAX_SECONDS;
        assert saved.settings.get("confirmed").getAsBoolean();
    }
}
