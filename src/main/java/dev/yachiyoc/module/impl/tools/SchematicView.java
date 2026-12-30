package dev.yachiyoc.module.impl.tools;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

import java.lang.reflect.Method;

/** A single scan's Litematica world and layer bounds. No mod classes are linked at startup. */
public final class SchematicView implements PrintProjection {
    private static Method schematicWorld;
    private static PrinterAccess printer;

    private final World world;
    private final Direction.Axis axis;
    private final int min;
    private final int max;

    private SchematicView(World world, Direction.Axis axis, int min, int max) {
        this.world = world;
        this.axis = axis;
        this.min = min;
        this.max = max;
    }

    // AutoFill reads container contents independently of the printer's rendering filters.
    static World projection() throws ReflectiveOperationException {
        if (schematicWorld == null) {
            FabricLoader loader = FabricLoader.getInstance();
            if (!loader.isModLoaded("litematica")) throw new ClassNotFoundException("litematica");
            if (!loader.isModLoaded("malilib")) throw new ClassNotFoundException("malilib");
            schematicWorld = Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler")
                    .getMethod("getSchematicWorld");
        }
        return (World) schematicWorld.invoke(null);
    }

    public static SchematicView current(boolean respectLayers) throws ReflectiveOperationException {
        World world = projection();
        if (world == null) return null;
        if (printer == null) printer = new PrinterAccess();
        if (!printer.active()) return null;
        if (!respectLayers) return new SchematicView(world, Direction.Axis.Y, Integer.MIN_VALUE, Integer.MAX_VALUE);

        // MaLiLib normalizes all five layer modes to inclusive bounds along the current axis.
        Object range = printer.range.invoke(null);
        if (range == null || !(printer.axis.invoke(range) instanceof Direction.Axis axis)) return null;
        return new SchematicView(world, axis, (int) printer.min.invoke(range), (int) printer.max.invoke(range));
    }

    public World world() { return world; }

    @Override public BlockState state(BlockPos pos) { return world.getBlockState(pos); }

    @Override
    public boolean includes(BlockPos pos) {
        int value = pos.getComponentAlongAxis(axis);
        return value >= min && value <= max;
    }

    // Cache only mod entry points and config handles. Worlds, placements and ranges can be replaced.
    private static final class PrinterAccess {
        private final Object rendering;
        private final Object schematics;
        private final Method enabled;
        private final Method placements;
        private final Method touchedChunks;
        private final Method range;
        private final Method axis;
        private final Method min;
        private final Method max;

        private PrinterAccess() throws ReflectiveOperationException {
            Class<?> visuals = Class.forName("fi.dy.masa.litematica.config.Configs$Visuals");
            rendering = visuals.getField("ENABLE_RENDERING").get(null);
            schematics = visuals.getField("ENABLE_SCHEMATIC_RENDERING").get(null);
            enabled = rendering.getClass().getMethod("getBooleanValue");
            Class<?> data = Class.forName("fi.dy.masa.litematica.data.DataManager");
            placements = data.getMethod("getSchematicPlacementManager");
            touchedChunks = placements.getReturnType().getMethod("getTouchedChunksCount");
            range = data.getMethod("getRenderLayerRange");
            axis = range.getReturnType().getMethod("getAxis");
            min = range.getReturnType().getMethod("getLayerMin");
            max = range.getReturnType().getMethod("getLayerMax");
        }

        private boolean active() throws ReflectiveOperationException {
            if (!(boolean) enabled.invoke(rendering) || !(boolean) enabled.invoke(schematics)) return false;
            Object manager = placements.invoke(null);
            return manager != null && (int) touchedChunks.invoke(manager) > 0;
        }
    }
}
