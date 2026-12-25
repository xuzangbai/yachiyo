package dev.yachiyoc.item;

import com.mojang.authlib.GameProfile;
import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.module.impl.player.SilentFirework;
import dev.yachiyoc.module.impl.tools.structure.StructureFixtures;
import dev.yachiyoc.module.setting.BindSetting;
import dev.yachiyoc.platform.Keybinds;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.common.SyncedClientOptions;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.UUID;
import java.util.function.Predicate;

public final class SilentItemTest {
    public static void main(String[] args) throws Exception {
        var loader = new Knot(EnvType.CLIENT).init(new String[]{"--gameDir", "."});
        loader.loadClass(SilentItemTest.class.getName()).getMethod("verify").invoke(null);
    }

    public static void verify() throws Exception {
        if (!SilentItemTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        for (var type : new String[]{"Keyboard", "Mouse", "network.ClientPlayerEntity",
                "network.ClientPlayerInteractionManager", "network.ClientPlayNetworkHandler"})
            Class.forName("net.minecraft.client." + type, false, SilentItemTest.class.getClassLoader());
        StructureFixtures.withWorld(world -> {
            var registry = new ModuleRegistry();
            var module = new SilentFirework();
            registry.register(module);
            assert module.category() == ModuleCategory.PLAYER && !module.toggleable();
            var key = (BindSetting) module.settings().stream().filter(s -> s.id().equals("launch")).findFirst().orElseThrow();
            var config = new ConfigData();
            key.setKey(86);
            registry.save(config);
            key.reset();
            registry.load(config);
            assert key.get() == 86;
            assert Keybinds.input(key.get()).getCategory() == InputUtil.Type.KEYSYM;
            assert Keybinds.mouseCode(0) == -1 && Keybinds.mouseCode(1) == -1 && Keybinds.mouseCode(8) == -1;
            var inventory = module.settings().stream().filter(s -> s.id().equals("inventory")).findFirst().orElseThrow();
            for (int button = 2; button <= 7; button++) {
                int code = Keybinds.mouseCode(button);
                assert code > 0 && Keybinds.isMouse(code);
                assert Keybinds.input(code).getCategory() == InputUtil.Type.MOUSE && Keybinds.input(code).getCode() == button;
                key.setKey(code);
                module.setBind(inventory, code);
                registry.save(config);
                key.reset();
                module.setBind(inventory, -1);
                registry.load(config);
                assert key.get() == code && module.bindOf(inventory) == code;
            }
            var player = new ServerPlayerEntity(world.getServer(), world, new GameProfile(UUID.randomUUID(), "Tester"),
                    SyncedClientOptions.createDefault());
            var inv = player.getInventory();
            var rockets = new ItemStack(Items.FIREWORK_ROCKET, 4);
            var original = Items.COMPASS.getDefaultStack();
            Predicate<ItemStack> match = item -> item.isOf(Items.FIREWORK_ROCKET);
            inv.setSelectedSlot(7);
            inv.setStack(7, original);
            assert SilentItemUse.find(inv, match, true, true) < 0;
            inv.setStack(26, rockets.copy());
            assert SilentItemUse.find(inv, match, true, false) < 0;
            inv.setStack(4, rockets.copy());
            assert SilentItemUse.find(inv, match, false, true) == 26;
            assert SilentItemUse.find(inv, match, false, false) < 0;
            assert SilentItemUse.find(inv, match, true, true) == 4;
            inv.setStack(PlayerInventory.OFF_HAND_SLOT, rockets.copy());
            assert SilentItemUse.find(inv, match, true, true) == PlayerInventory.OFF_HAND_SLOT;
            inv.setStack(7, rockets.copy());
            assert SilentItemUse.find(inv, match, true, true) == 7;
            assert SilentItemUse.canReturn(original, rockets.copyWithCount(3), original, rockets);
            assert SilentItemUse.canReturn(original, ItemStack.EMPTY, original, rockets.copyWithCount(1));
            assert !SilentItemUse.canReturn(ItemStack.EMPTY, rockets, original, rockets);
            assert !SilentItemUse.canReturn(original, Items.DIAMOND.getDefaultStack(), original, rockets);
            assert !SilentItemUse.canReturn(original, rockets.copyWithCount(5), original, rockets);
            checkCursor(player);
        });
        System.out.println("Silent item source selection, cursor storage, binding, restoration and mixins passed");
    }

    private static void checkCursor(ServerPlayerEntity player) {
        var inv = player.getInventory();
        var handler = player.playerScreenHandler;
        assert SilentItemUse.emptyBackpackSlot(inv, handler) == null;
        var carried = new ItemStack(Items.DIAMOND, 3);
        handler.setCursorStack(carried.copy());
        inv.setStack(9, Items.DIAMOND.getDefaultStack());
        var empty = SilentItemUse.emptyBackpackSlot(inv, handler);
        assert empty != null && empty.inventory == inv && empty.getIndex() == 10;
        handler.onSlotClick(empty.id, 0, SlotActionType.PICKUP, player);
        assert handler.getCursorStack().isEmpty() && ItemStack.areEqual(inv.getStack(10), carried);
        assert inv.getStack(9).getCount() == 1 : "must not merge with an occupied stack";
        for (int i = 9; i < 36; i++) inv.setStack(i, Items.STONE.getDefaultStack());
        handler.setCursorStack(carried.copy());
        assert inv.getStack(0).isEmpty() && SilentItemUse.emptyBackpackSlot(inv, handler) == null;
        assert ItemStack.areEqual(handler.getCursorStack(), carried);
        inv.setStack(35, ItemStack.EMPTY);
        assert SilentItemUse.emptyBackpackSlot(inv, handler).getIndex() == 35;
        handler.setCursorStack(new ItemStack(Items.DIAMOND, 65));
        assert SilentItemUse.emptyBackpackSlot(inv, handler) == null : "must fit in full";
    }
}
