package dev.yachiyoc.module.impl.tools.elytra;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

/** Uses vanilla slot insertion, removal and quick-move with a simulated empty cursor. */
final class ShipWithdrawalChecks {
    static void verify() {
        var player = new PlayerInventory(null,new EntityEquipment());
        var container = new SimpleInventory(27);
        var box = new ShulkerBoxScreenHandler(1,player,container);
        var ender = GenericContainerScreenHandler.createGeneric9x3(2,player,container);
        for (int count=1; count<=64; count++) {
            for (int amount=1; amount<=count; amount++) {
                player.clear();
                player.setStack(0,rockets(44));
                player.setStack(1,rockets(59));
                container.setStack(0,rockets(count));
                int left = amount;
                while (left > 0) {
                    int moved = withdraw(box,0,left);
                    assert moved > 0 && moved <= left : "Bad withdrawal for "+count+" / "+amount;
                    left -= moved;
                }
                assert container.getStack(0).getCount() == count-amount;
                assert player.count(Items.FIREWORK_ROCKET) == 103+amount;
            }
        }
        player.clear();
        for (int i=0;i<4;i++) container.setStack(i,rockets(64));
        for (int i=0;i<4;i++) assert withdraw(ender,i,256-i*64) == 64;
        assert player.count(Items.FIREWORK_ROCKET) == 256;

        for (int i=0;i<35;i++) player.setStack(i,new ItemStack(Items.STONE,64));
        container.setStack(3,rockets(64));
        assert withdraw(box,3,20) == 0 : "Must keep the final free slot for the shulker";
        player.setStack(1,rockets(56));
        player.setStack(2,rockets(55));
        var custom = rockets(2);
        custom.set(DataComponentTypes.CUSTOM_NAME,Text.literal("personal"));
        player.setStack(3,custom);
        assert ShipWithdrawal.capacity(box,container.getStack(3),false) == 17;
        assert withdraw(box,3,20) == 9;
        assert withdraw(box,3,11) == 8;
        assert withdraw(box,3,3) == 0;
        assert player.getStack(35).isEmpty() && custom.getCount() == 2;
        player.setStack(4,new ItemStack(Items.ENDER_CHEST));
        assert withdraw(ender,3,47) == 47 : "The ender chest can stack on pickup";
        assert container.getStack(3).isEmpty();

        player.clear();
        container.setStack(1,new ItemStack(Items.TOTEM_OF_UNDYING));
        assert withdraw(box,1,1) == 1 && player.count(Items.TOTEM_OF_UNDYING) == 1;
        container.setStack(2,rockets(64));
        box.setCursorStack(custom);
        assert ShipWithdrawal.move(box,2,16,false,(s,b,t) -> { throw new AssertionError(); }) == 0;
        assert box.getCursorStack() == custom;
        box.setCursorStack(ItemStack.EMPTY);
        // Simulate a rejected destination click after splitting the stack.
        assert ShipWithdrawal.move(box,2,32,false,(s,b,t) -> {
            if (s == 2) click(box,s,b,t);
        }) == 0;
        assert box.getCursorStack().isEmpty() && container.getStack(2).getCount() == 64;
    }

    private static ItemStack rockets(int count) {
        return new ItemStack(Items.FIREWORK_ROCKET,count);
    }

    private static int withdraw(ScreenHandler h, int slot, int limit) {
        var receipt = ShipTransfer.start(h,slot);
        int[] clicks = {0};
        int moved = ShipWithdrawal.move(h,slot,limit,h instanceof GenericContainerScreenHandler,(s,b,t) -> {
            clicks[0]++;
            click(h,s,b,t);
        });
        assert clicks[0] <= 8 && h.getCursorStack().isEmpty();
        assert moved == receipt.confirmed(h);
        return moved;
    }

    private static void click(ScreenHandler h, int id, int button, SlotActionType type) {
        assert id >= 0 && id < 63;
        if (type == SlotActionType.QUICK_MOVE) {
            h.quickMove(null,id);
            return;
        }
        assert type == SlotActionType.PICKUP;
        var slot = h.getSlot(id);
        var cursor = h.getCursorStack();
        if (cursor.isEmpty()) {
            int n = slot.getStack().getCount();
            h.setCursorStack(slot.takeStack(button == 0 ? n : (n+1)/2));
        } else {
            assert !slot.hasStack() || ItemStack.areItemsAndComponentsEqual(slot.getStack(),cursor);
            h.setCursorStack(slot.insertStack(cursor,button == 0 ? cursor.getCount() : 1));
        }
    }
}
