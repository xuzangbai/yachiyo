package dev.yachiyoc.module.impl.tools.printer;

import com.google.gson.JsonParser;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.item.Items;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.Direction;

import java.util.List;

final class PrintMaterialChecks {
    static void verify() {
        var rules = new PrintMaterials("schematic_printer");
        assert !rules.isVisible() && rules.button().isVisible();
        assert rules.get().isEmpty();
        rules.update(null, List.of("minecraft:oak_stairs", "minecraft:oak_log"));
        rules.update(Blocks.OAK_STAIRS, List.of("minecraft:brick_stairs", "minecraft:stone_stairs"));
        rules.update(Blocks.OAK_LOG, List.of("minecraft:stone"));
        var saved = rules.toJson();
        rules.reset();
        assert rules.get().isEmpty();
        rules.fromJson(saved);
        assert rules.toJson().equals(saved);
        assert rules.get().get(Blocks.OAK_STAIRS).equals(List.of(Blocks.BRICK_STAIRS, Blocks.STONE_STAIRS));

        var air = Blocks.AIR.getDefaultState();
        var projected = Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST)
                .with(Properties.BLOCK_HALF, BlockHalf.TOP).with(Properties.WATERLOGGED, true);
        var brick = Blocks.BRICK_STAIRS.getDefaultState();
        var spruce = Blocks.SPRUCE_STAIRS.getDefaultState();
        assert PrintMaterials.resolve(projected, air, item -> true, true, rules) == projected;
        assert PrintMaterials.resolve(projected, air, item -> false, true, rules) == projected;
        assert PrintMaterials.resolve(projected, air, item -> item != Items.OAK_STAIRS, false, null) == projected;
        assert PrintMaterials.resolve(projected, air, item -> item != Items.OAK_STAIRS, true, rules)
                .isOf(Blocks.BRICK_STAIRS);
        assert PrintMaterials.resolve(projected, air, item -> item == Items.STONE_STAIRS, false, rules)
                .isOf(Blocks.STONE_STAIRS);
        assert PrintMaterials.resolve(projected, air, item -> item != Items.OAK_STAIRS, true, null)
                .isOf(Blocks.SPRUCE_STAIRS);
        assert PrintMaterials.resolve(projected, air, item -> item == Items.BIRCH_STAIRS, true, rules)
                .isOf(Blocks.BIRCH_STAIRS);
        assert PrintMaterials.resolve(projected, brick, item -> true, false, null) == projected;
        assert PrintMaterials.resolve(projected, spruce, item -> true, false, rules) == projected;
        for (var actual : List.of(spruce, brick)) {
            var target = PrintMaterials.resolve(projected, actual, item -> true, true, rules);
            assert target.isOf(actual.getBlock());
            assert target.get(Properties.HORIZONTAL_FACING) == Direction.WEST;
            assert target.get(Properties.BLOCK_HALF) == BlockHalf.TOP;
            assert target.get(Properties.WATERLOGGED);
        }
        var log = Blocks.OAK_LOG.getDefaultState().with(Properties.AXIS, Direction.Axis.X);
        assert PrintMaterials.resolve(log, air, item -> item == Items.STONE, false, rules)
                == Blocks.STONE.getDefaultState();
        assert PrintMaterials.resolve(log, air, item -> item == Items.CRIMSON_STEM, true, rules)
                == Blocks.CRIMSON_STEM.getDefaultState().with(Properties.AXIS, Direction.Axis.X);
        assert PrintMaterials.resolve(log, air, item -> item == Items.STRIPPED_OAK_LOG, true, rules) == log;
        assert SimilarBlockUtils.getSimilarBlocks(Blocks.GLASS).size() == 16;
        assert SimilarBlockUtils.getSimilarBlocks(Blocks.GLASS).contains(Blocks.GREEN_STAINED_GLASS);
        assert !SimilarBlockUtils.getSimilarBlocks(Blocks.GLASS).contains(Blocks.GLASS_PANE);
        assert SimilarBlockUtils.getSimilarBlocks(Blocks.OAK_LOG).contains(Blocks.BAMBOO_BLOCK);
        assert SimilarBlockUtils.getSimilarBlocks(Blocks.STONE).isEmpty();

        rules.update(null, List.of("minecraft:oak_log"));
        assert rules.get().size() == 1 && rules.get().get(Blocks.OAK_LOG).equals(List.of(Blocks.STONE));
        rules.fromJson(JsonParser.parseString("""
                {"bad id": [], "minecraft:air": ["minecraft:stone"], "minecraft:stone":
                [null, {}, 3, "stone", "missing", "air", "cave_air", "dirt", "minecraft:dirt"]}
                """));
        assert rules.get().size() == 1 && rules.get().get(Blocks.STONE).equals(List.of(Blocks.DIRT));
    }
}
