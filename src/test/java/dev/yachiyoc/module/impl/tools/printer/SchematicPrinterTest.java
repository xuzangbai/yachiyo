package dev.yachiyoc.module.impl.tools.printer;

import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.module.impl.tools.AutoFill;
import dev.yachiyoc.module.impl.tools.SchematicView;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.Setting;
import dev.yachiyoc.rotation.RotationChoice;
import dev.yachiyoc.rotation.RotationManager;
import dev.yachiyoc.rotation.RotationMode;
import com.google.gson.JsonPrimitive;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class SchematicPrinterTest {
    public static void main(String[] args) throws ReflectiveOperationException {
        var loader = new net.fabricmc.loader.impl.launch.knot.Knot(net.fabricmc.api.EnvType.CLIENT).init(args);
        loader.loadClass(SchematicPrinterTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws ReflectiveOperationException {
        if (!SchematicPrinterTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        PrintStateChecks.verify();
        PrintInventoryChecks.verify();
        PrintMaterialChecks.verify();
        PrintSupportChecks.verify();
        PrintBatchChecks.verify();
        verifySteps();
        for (var face : Direction.values()) {
            var point = PrintPlanner.sample(new Box(0, 0, 0, 1, 1, 1), face, .5, .5);
            assert point.subtract(.5, .5, .5).equals(face.getDoubleVector().multiply(.5)) : face;
        }
        var slab = new Box(0, 0, 0, 1, .5, 1);
        assert PrintPlanner.sample(slab, Direction.UP, .5, .5).y == .5;
        assert PrintPlanner.sample(slab, Direction.WEST, .5, .76).y == .38;
        assert PrintPlanner.interactive(Blocks.CHEST.getDefaultState());
        assert PrintPlanner.interactive(Blocks.CRAFTING_TABLE.getDefaultState());
        assert PrintPlanner.interactive(Blocks.OAK_BUTTON.getDefaultState());
        assert !PrintPlanner.interactive(Blocks.STONE.getDefaultState());
        var box = new ItemStack(Items.SHULKER_BOX);
        assert PrintInventory.usable(box, Items.SHULKER_BOX);
        box.set(DataComponentTypes.CONTAINER, ContainerComponent.fromStacks(List.of(new ItemStack(Items.STICK))));
        assert !PrintInventory.usable(box, Items.SHULKER_BOX);
        assert !PrintInventory.usable(ItemStack.EMPTY, Items.AIR);
        assert !PrintInventory.usable(new ItemStack(Items.STONE), Items.COBBLESTONE);
        var modules = new ModuleRegistry();
        modules.register(new AutoFill());
        modules.register(new SchematicPrinter());
        var printer = modules.byId("schematic_printer");
        assert printer.category() == ModuleCategory.TOOLS && !printer.enabled() && !SchematicPrinter.busy();
        assert printer.toggleFeedback();
        var settings = printer.settings().stream().collect(Collectors.toMap(Setting::id, Function.identity()));
        var delay = (DoubleSetting) settings.get("delay");
        var count = (DoubleSetting) settings.get("multiply");
        var rotationDelay = (DoubleSetting) settings.get("rotation_delay");
        var split = (BoolSetting) settings.get("split_batch");
        var airPlace = (BoolSetting) settings.get("air_place");
        assert airPlace.isVisible() && !airPlace.get();
        airPlace.set(true);
        assert rotationDelay.get() == 1 && rotationDelay.min() == 0 && rotationDelay.max() == 1;
        assert split.get() && !split.isVisible();
        assert delay.get() == 5 && delay.min() == 0 && delay.max() == 20;
        assert count.get() == 1 && count.min() == 1 && count.max() == 6;
        delay.set(-1.0);
        count.set(10.0);
        assert delay.get() == 0 && count.get() == 6;
        count.set(0.0);
        assert count.get() == 1;
        count.set(3.2);
        assert count.get() == 3 && split.isVisible();
        rotationDelay.set(-1.0);
        assert rotationDelay.get() == 0;
        split.set(false);
        var rotation = settings.get("rotation");
        assert rotation.get() == RotationChoice.FOLLOW;
        var saved = RotationManager.defaultMode();
        for (RotationMode mode : RotationMode.values()) {
            RotationManager.setDefaultMode(mode);
            assert SchematicPrinter.rotationMode() == mode;
            assert rotationDelay.isVisible() == (mode == RotationMode.CLIENT_SILENT);
        }
        for (RotationMode mode : RotationMode.values()) {
            rotation.fromJson(new JsonPrimitive(mode.name()));
            assert SchematicPrinter.rotationMode() == mode;
            assert rotationDelay.isVisible() == (mode == RotationMode.CLIENT_SILENT);
        }
        rotation.reset();
        RotationManager.setDefaultMode(saved);
        var hand = settings.get("switch_mode");
        var silentHotbar = (BoolSetting) settings.get("hotbar_silent");
        var backpack = (BoolSetting) settings.get("swap_inventory");
        var refill = (BoolSetting) settings.get("auto_refill");
        var direct = (BoolSetting) settings.get("refill_to_hand");
        var free = (BoolSetting) settings.get("refill_free_slot");
        var legacySwitch = (BoolSetting) settings.get("legacy_switch");
        var slot = settings.get("refill_slot");
        assert hand.get() == PrintInventory.SwitchMode.SILENT && backpack.get();
        assert silentHotbar.get() && silentHotbar.isVisible();
        silentHotbar.set(false);
        assert hand.get() == PrintInventory.SwitchMode.SILENT && !silentHotbar.get();
        assert !settings.get("restore").isVisible() && refill.get() && refill.isVisible();
        assert direct.get() && direct.isVisible() && !slot.isVisible();
        assert free.get() && free.isVisible();
        assert legacySwitch.isVisible() && !legacySwitch.get();
        legacySwitch.set(true);
        assert free.isVisible() && free.get();
        free.set(false);
        assert free.isVisible() && direct.get() && !slot.isVisible();
        assert rotation.get() == RotationChoice.FOLLOW && rotationDelay.get() == 0 && !split.get();
        direct.set(false);
        assert !free.isVisible();
        assert direct.isVisible() && slot.isVisible() && legacySwitch.isVisible();
        backpack.set(false);
        assert silentHotbar.isVisible();
        assert !refill.isVisible() && !direct.isVisible() && !slot.isVisible() && !legacySwitch.isVisible();
        assert !free.isVisible();
        backpack.reset();
        refill.set(false);
        assert refill.isVisible() && !direct.isVisible() && !slot.isVisible() && !legacySwitch.isVisible();
        hand.fromJson(new JsonPrimitive("NORMAL"));
        assert !silentHotbar.isVisible();
        assert !legacySwitch.isVisible() && !free.isVisible();
        assert settings.get("restore").isVisible() && slot.isVisible() && !refill.isVisible() && !direct.isVisible();
        backpack.set(false);
        assert !slot.isVisible();
        backpack.reset();
        hand.fromJson(new JsonPrimitive("HAND"));
        assert !silentHotbar.isVisible();
        assert !legacySwitch.isVisible() && !free.isVisible();
        assert !backpack.isVisible() && !slot.isVisible() && !refill.isVisible() && !direct.isVisible();
        hand.reset();
        var link = (BoolSetting) settings.get("auto_fill");
        assert !link.get();
        printer.setEnabled(true, false);
        assert !SchematicPrinter.linking();
        link.set(true);
        assert SchematicPrinter.linking() && !modules.byId("auto_fill").enabled();
        var data = new ConfigData();
        modules.save(data);
        airPlace.reset();
        silentHotbar.reset();
        free.reset();
        legacySwitch.reset();
        refill.reset();
        direct.reset();
        link.reset();
        delay.reset();
        count.reset();
        rotationDelay.reset();
        split.reset();
        modules.load(data);
        assert airPlace.get();
        assert legacySwitch.get();
        assert !silentHotbar.get();
        assert !free.get();
        assert delay.get() == 0 && count.get() == 3;
        assert rotationDelay.get() == 0 && !split.get() && !refill.get() && !direct.get();
        assert link.get() && !modules.byId("auto_fill").enabled();
        var values = data.moduleSettings.get(printer.id());
        values.remove("air_place");
        airPlace.reset();
        values.remove("switch_mode");
        values.remove("hotbar_silent");
        silentHotbar.reset();
        values.remove("swap_inventory");
        values.remove("auto_refill");
        values.remove("refill_to_hand");
        values.remove("refill_free_slot");
        free.reset();
        values.remove("legacy_switch");
        legacySwitch.reset();
        refill.reset();
        direct.reset();
        values.put("source", new JsonPrimitive("HOTBAR"));
        values.put("rotation", new JsonPrimitive("SMOOTH"));
        modules.load(data);
        assert rotation.get() == RotationChoice.FOLLOW && !backpack.get();
        assert !airPlace.get();
        assert silentHotbar.get() && silentHotbar.isVisible();
        assert !legacySwitch.get() && !legacySwitch.isVisible();
        assert free.get() && !free.isVisible();
        assert refill.get() && direct.get() && !refill.isVisible() && !direct.isVisible() && !slot.isVisible();
        printer.setEnabled(false);
        assert !SchematicPrinter.linking() && !SchematicPrinter.busy();
        if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("litematica")) {
            try {
                SchematicView.current(true);
                throw new AssertionError("Missing mod was not reported");
            } catch (ClassNotFoundException expected) {
                assert expected.getMessage().equals("litematica");
            }
        }
        System.out.println("Schematic printer state, aim, inventory and Auto Fill link checks passed");
    }

    private static void verifySteps() {
        var air = Blocks.AIR.getDefaultState();
        var water = Blocks.WATER.getDefaultState();
        var lava = Blocks.LAVA.getDefaultState();
        var slab = Blocks.OAK_SLAB.getDefaultState();
        var wet = slab.with(Properties.WATERLOGGED, true);
        assert PrintStep.choose(water, air, true, false) == null;
        assert PrintStep.choose(water.with(Properties.LEVEL_15, 2), air, true, true) == null;
        assert PrintStep.choose(water, lava, true, true) == null;
        assert PrintStep.choose(lava, air, false, true).item() == Items.LAVA_BUCKET;
        var base = PrintStep.choose(wet, air, true, true);
        assert base.wanted() == slab && base.confirmed(air, slab);
        var pos = BlockPos.ORIGIN;
        var build = new PrintPlanner.Target(pos, wet, base, air, 9, 1);
        assert new PrintPlanner.Plan(build.inSlot(1), pos, Direction.UP, 0, 90, false, null).airPlacement();
        assert !new PrintPlanner.Plan(build, pos.down(), Direction.UP, 0, 90, false, null).airPlacement();
        var source = PrintStep.choose(water, air, true, true);
        assert !new PrintPlanner.Target(pos, water, source, air, 0, 1).airCandidate();
        var pour = PrintStep.choose(wet, slab, true, true);
        assert !new PrintPlanner.Target(pos, wet, pour, slab, 0, 1).airCandidate();
        assert pour.item() == Items.WATER_BUCKET && pour.confirmed(slab, wet);
        assert !pour.confirmed(slab, water) && !pour.confirmed(slab, slab);
        var plant = Blocks.POTTED_DANDELION.getDefaultState();
        var pot = Blocks.FLOWER_POT.getDefaultState();
        assert PrintStep.choose(plant, air, false, true) == null;
        assert PrintStep.choose(plant, air, true, true).item() == Items.FLOWER_POT;
        assert PrintStep.choose(plant, pot, true, true).item() == Items.DANDELION;
        assert PrintStep.choose(plant, pot, true, true).confirmed(pot, plant);
        var cake = Blocks.BLUE_CANDLE_CAKE.getDefaultState();
        assert PrintStep.choose(cake, air, true, true).item() == Items.CAKE;
        assert PrintStep.choose(cake, Blocks.CAKE.getDefaultState(), true, true).item() == Items.BLUE_CANDLE;
    }
}
