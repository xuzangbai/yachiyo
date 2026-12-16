package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.block.Blocks;
import net.minecraft.block.FallingBlock;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Shared by the module and the editor's uncommitted copy. Keep existing config keys. */
public final class ShipStock {
    public enum HeadRoute { CLIMB_AND_GLIDE, MINE_THROUGH }

    private static final String ID = "auto_elytra";
    public final DoubleSetting minRocket = number("rockets",32,1,256),
            minFood = number("food",16,0,192), minTotem = number("totems",1,0,10),
            minXp = number("xp",0,0,192), minDur = number("durability",40,5,95),
            takeRocket = number("take_rockets",64,1,256), takeFood = number("take_food",64,1,192),
            takeTotem = number("take_totems",1,1,10), takeXp = number("take_xp",64,1,192),
            minBlocks = number("min_blocks",5,0,64), mineBlocks = number("mine_blocks",20,1,64),
            threshold = number("misc_threshold",64,1,64);
    public final StringSetting cargoName = new StringSetting(ID,"cargo_name","鞘翅盒子"),
            supplyName = new StringSetting(ID,"supply_name","补给盒"),
            miscName = new StringSetting(ID,"misc_name","杂物盒");
    public final BoolSetting chests = new BoolSetting(ID,"chests",true),
            heads = new BoolSetting(ID,"heads",false),
            verifyContents = new BoolSetting(ID,"verify_contents",false);
    public final RegistryListSetting loot = new RegistryListSetting(ID,"loot",RegistryKind.ITEM,List.of("minecraft:diamond"));
    public final RegistryListSetting blocks = new RegistryListSetting(ID,"support_blocks",RegistryKind.ITEM,List.of(
            "minecraft:end_stone","minecraft:cobblestone","minecraft:netherrack","minecraft:dirt",
            "minecraft:stone","minecraft:purpur_block","minecraft:purpur_pillar"));
    public final EnumSetting<HeadRoute> headRoute = new EnumSetting<>(ID,"head_route",HeadRoute.class,HeadRoute.CLIMB_AND_GLIDE);

    final List<Setting<?>> settings = List.of(minRocket,takeRocket,minFood,takeFood,minTotem,takeTotem,
            minXp,takeXp,minDur,minBlocks,mineBlocks,blocks,
            chests,loot,heads,headRoute,threshold,supplyName,cargoName,miscName,verifyContents);

    record Supply(Predicate<ItemStack> matches, DoubleSetting minimum, DoubleSetting amount) {}
    private final Supply bottles = new Supply(s -> s.isOf(Items.EXPERIENCE_BOTTLE),minXp,takeXp);
    private final List<Supply> supplies = List.of(new Supply(s -> s.isOf(Items.FIREWORK_ROCKET),minRocket,takeRocket),
            new Supply(ShipStock::food,minFood,takeFood),
            new Supply(s -> s.isOf(Items.TOTEM_OF_UNDYING),minTotem,takeTotem),bottles);

    Supply shortage(boolean repairing,ToIntFunction<Predicate<ItemStack>> count) {
        for (var supply : supplies) if (low(supply,repairing,count)) return supply;
        return null;
    }

    boolean low(Supply supply,boolean repairing,ToIntFunction<Predicate<ItemStack>> count) {
        int minimum = supply.minimum.get().intValue();
        if (repairing && supply == bottles) minimum = Math.max(1,minimum);
        return minimum > 0 && count.applyAsInt(supply.matches) < minimum;
    }

    public static boolean supportCandidate(ItemStack s) {
        if (s.isEmpty() || !(s.getItem() instanceof BlockItem item)) return false;
        var block = item.getBlock();
        var state = block.getDefaultState();
        return !(block instanceof FallingBlock) && !state.hasBlockEntity() && block != Blocks.MAGMA_BLOCK
                && !state.isReplaceable() && state.isFullCube(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
    }

    public boolean supports(ItemStack s) {
        return s.getItem() instanceof BlockItem && blocks.contains(Registries.ITEM.getId(s.getItem()).toString())
                && supportCandidate(s);
    }

    public boolean miningEnabled() {
        return minBlocks.get() > 0 && blocks.contains("minecraft:end_stone");
    }

    boolean needsBlocks(ToIntFunction<Predicate<ItemStack>> count) {
        return miningEnabled() && count.applyAsInt(this::supports) < minBlocks.get();
    }

    private static DoubleSetting number(String id,int initial,int min,int max) {
        return new DoubleSetting(ID,id,initial,min,max,1);
    }

    public void copyFrom(ShipStock source) {
        for (int i=0; i<settings.size(); i++) settings.get(i).fromJson(source.settings.get(i).toJson());
    }

    public boolean validNames() {
        var names = List.of(supplyName.get().strip(),cargoName.get().strip(),miscName.get().strip());
        for (int i=0; i<names.size(); i++) {
            if (names.get(i).isEmpty()) return false;
            for (int j=0; j<i; j++)
                if (names.get(i).contains(names.get(j)) || names.get(j).contains(names.get(i))) return false;
        }
        return true;
    }

    public static boolean food(ItemStack s) {
        return s.isOf(Items.GOLDEN_CARROT) || s.isOf(Items.BREAD) || s.isOf(Items.COOKED_BEEF) || s.isOf(Items.COOKED_PORKCHOP);
    }

    public static boolean selectable(ItemStack s) {
        return !s.isEmpty() && s.getItem().canBeNested() && !s.isOf(Items.ELYTRA);
    }

    boolean take(ItemStack s) {
        return chests.get() && selectable(s) && loot.contains(Registries.ITEM.getId(s.getItem()).toString());
    }

    public int batch(ItemStack s) {
        return Math.min(threshold.get().intValue(),s.getMaxCount());
    }
}
