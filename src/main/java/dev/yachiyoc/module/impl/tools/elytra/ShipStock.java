package dev.yachiyoc.module.impl.tools.elytra;

import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;

import java.util.List;

/** Shared by the module and the editor's uncommitted copy. Keep existing config keys. */
public final class ShipStock {
    public enum HeadRoute { CLIMB_AND_GLIDE, MINE_THROUGH }

    private static final String ID = "auto_elytra";
    public final DoubleSetting minRocket = number("rockets",32,1,256),
            minFood = number("food",16,0,192), minTotem = number("totems",1,0,10),
            minXp = number("xp",0,0,192), minDur = number("durability",40,5,95),
            threshold = number("misc_threshold",64,1,64);
    public final StringSetting cargoName = new StringSetting(ID,"cargo_name","鞘翅盒子"),
            supplyName = new StringSetting(ID,"supply_name","补给盒"),
            miscName = new StringSetting(ID,"misc_name","杂物盒");
    public final BoolSetting chests = new BoolSetting(ID,"chests",true),
            heads = new BoolSetting(ID,"heads",false);
    public final RegistryListSetting loot = new RegistryListSetting(ID,"loot",RegistryKind.ITEM,List.of("minecraft:diamond"));
    public final EnumSetting<HeadRoute> headRoute = new EnumSetting<>(ID,"head_route",HeadRoute.class,HeadRoute.CLIMB_AND_GLIDE);

    final List<Setting<?>> settings = List.of(minRocket,minFood,minTotem,minXp,minDur,
            chests,loot,heads,headRoute,threshold,supplyName,cargoName,miscName);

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
