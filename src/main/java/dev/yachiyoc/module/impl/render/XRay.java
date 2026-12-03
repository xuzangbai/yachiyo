package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

import java.util.HashSet;
import java.util.Set;

public final class XRay extends RenderModule {
    private static volatile Filter filter;

    private final RegistryListSetting blocks = selection("blocks", RegistryKind.BLOCK,
            "minecraft:diamond_ore", "minecraft:deepslate_diamond_ore", "minecraft:ancient_debris",
            "minecraft:gold_ore", "minecraft:deepslate_gold_ore", "minecraft:emerald_ore",
            "minecraft:deepslate_emerald_ore", "minecraft:spawner");
    private final BoolSetting fluids = toggle("fluids", false);

    public XRay() {
        super("xray");
    }

    public static boolean filtering() {
        return filter != null;
    }

    public static BlockState renderState(BlockState state) {
        Filter current = filter;
        if (current == null || state.isAir() || current.blocks().contains(state.getBlock())) return state;
        var fluid = state.getFluidState();
        return current.fluids() && !fluid.isEmpty() ? fluid.getBlockState() : Blocks.AIR.getDefaultState();
    }

    public static boolean showsFluid() {
        Filter current = filter;
        return current == null || current.fluids();
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        Set<Block> requested = new HashSet<>();
        for (String name : blocks.selected()) {
            var id = Identifier.tryParse(name);
            if (id != null) Registries.BLOCK.getOptionalValue(id).ifPresent(requested::add);
        }
        setFilter(client, new Filter(Set.copyOf(requested), fluids.get()));
    }

    @Override
    public void onDisable() {
        setFilter(MinecraftClient.getInstance(), null);
    }

    private static void setFilter(MinecraftClient client, Filter next) {
        if (java.util.Objects.equals(next, filter)) return;
        filter = next;
        if (client != null && client.world != null && client.worldRenderer != null) client.worldRenderer.reload();
    }

    private record Filter(Set<Block> blocks, boolean fluids) { }
}
