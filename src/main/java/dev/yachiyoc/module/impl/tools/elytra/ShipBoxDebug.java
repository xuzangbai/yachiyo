package dev.yachiyoc.module.impl.tools.elytra;

import com.mojang.serialization.DynamicOps;
import dev.yachiyoc.platform.Debug;
import net.minecraft.component.ComponentType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.*;
import net.minecraft.registry.Registries;

import java.util.*;

/** Compare the last open window with the inventory receipt, independently of the pickup decision. */
final class ShipBoxDebug {
    private static final String FEATURE = "auto_elytra";
    private static final int MAX_LINES = 80;
    private final List<ItemStack> existing;
    private ItemStack last = ItemStack.EMPTY;
    private int reports, followTicks, followSlot;
    private boolean failed;

    ShipBoxDebug(ShipService service,boolean beforeBreak) {
        existing = beforeBreak ? service.mc.player.getInventory().getMainStacks().stream()
                .filter(s -> s.isOf(service.item)).map(ItemStack::copy).toList() : List.of();
        Debug.log(FEATURE,"BoxCheck %s kind=%s box=%s expected=%d snapshot=%s",
                beforeBreak ? "BREAK" : "RESUME",service.kind,Registries.ITEM.getId(service.item),service.before,
                service.packed == null ? "unavailable" : summary(service.packed));
    }

    // Subtract each pre-existing box once, even when inventory sorting has moved it.
    static int addedSlot(List<ItemStack> existing,List<ItemStack> inventory,Item item,String name) {
        var remaining = new ArrayList<>(existing);
        int fallback = -1;
        next: for (int i=0;i<inventory.size();i++) {
            var box = inventory.get(i);
            if (!box.isOf(item)) continue;
            for (int j=0;j<remaining.size();j++) {
                if (ItemStack.areEqual(remaining.get(j),box)) {
                    remaining.remove(j);
                    continue next;
                }
            }
            if (name == null || name.equals(box.getName().getString())) return i;
            fallback = i;
        }
        return fallback;
    }

    void observe(ShipService service,boolean accepted,int held,boolean air,boolean verify) {
        if (failed) return;
        try {
            var inventory = service.mc.player.getInventory().getMainStacks();
            int slot = addedSlot(existing,inventory,service.item,service.placedName);
            if (slot < 0) return;
            var box = inventory.get(slot);
            if (ItemStack.areEqual(box,last)) {
                if (accepted) Debug.log(FEATURE,"BoxCheck accepted unchanged box verify=%s",verify);
                return;
            }
            if (++reports > 8 && !accepted) return;
            Debug.log(FEATURE,"BoxCheck PICKUP tick=%d kind=%s inventorySlot=%d held=%d/%d air=%s verify=%s accepted=%s",
                    service.age,service.kind,slot+1,held,service.before,air,verify,accepted);
            String name = box.getName().getString();
            if (!Objects.equals(service.placedName,name))
                Debug.log(FEATURE,"BoxCheck boxName before=%s after=%s",safe(service.placedName),safe(name));
            if (compare(service,box) && accepted && !verify) {
                followSlot = slot;
                followTicks = 40;
            }
        } catch (RuntimeException e) {
            failed = true;
            Debug.log(FEATURE,"BoxCheck diagnostics unavailable (%s)",e.getClass().getSimpleName());
        }
    }

    // With verification off the expedition can already be flying when a late slot update arrives.
    void followUp(ShipService service) {
        if (followTicks <= 0) return;
        if (!Debug.enabled(FEATURE)) { followTicks = 0; return; }
        try {
            var box = service.mc.player.getInventory().getStack(followSlot);
            if (!box.isOf(last.getItem()) || !box.getName().getString().equals(last.getName().getString())) {
                followTicks = 0;
                return;
            }
            followTicks--;
            if (ItemStack.areEqual(box,last)) return;
            Debug.log(FEATURE,"BoxCheck UPDATE ticksAfterPickup=%d inventorySlot=%d",40-followTicks,followSlot+1);
            if (!compare(service,box) || ++reports >= 8) followTicks = 0;
        } catch (RuntimeException e) {
            followTicks = 0;
            Debug.log(FEATURE,"BoxCheck update unavailable (%s)",e.getClass().getSimpleName());
        }
    }

    private boolean compare(ShipService service,ItemStack box) {
        last = box.copy();
        var packed = service.packed;
        var actual = ShipService.boxContents(box);
        boolean rawDiff = packed != null && !ItemStack.stacksEqual(packed,actual);
        boolean different = rawDiff && !ShipService.sameContents(packed,actual);
        Debug.log(FEATURE,"BoxCheck container=%s result=%s%s",
                box.contains(DataComponentTypes.CONTAINER) ? "present" : "missing",
                packed == null ? "NO_SNAPSHOT" : different ? "DIFF" : "MATCH",
                rawDiff && !different ? " ignored=Via" : "");
        if (rawDiff) {
            var ops = service.mc.world.getRegistryManager().getOps(NbtOps.INSTANCE);
            for (String diff : differences(packed,actual,ops)) Debug.log(FEATURE,"BoxCheck %s",diff);
        }
        return different;
    }

    private static String summary(List<ItemStack> stacks) {
        var slots = new StringJoiner(", ","[","]");
        for (int i=0;i<stacks.size();i++) if (!stacks.get(i).isEmpty()) slots.add((i+1)+"="+item(stacks.get(i)));
        return slots.toString();
    }

    private static String item(ItemStack stack) {
        return stack.isEmpty() ? "empty" : Registries.ITEM.getId(stack.getItem())+" x"+stack.getCount();
    }

    static List<String> differences(List<ItemStack> before,List<ItemStack> after,DynamicOps<NbtElement> ops) {
        var lines = new ArrayList<String>();
        for (int i=0;i<before.size() && lines.size()<MAX_LINES;i++) {
            var a = before.get(i);
            var b = after.get(i);
            if (ItemStack.areEqual(a,b)) continue;
            String slot = "slot="+(i+1);
            lines.add(slot+" before="+item(a)+" after="+item(b));
            if (a.isEmpty() || !a.isOf(b.getItem())) continue;
            var types = new LinkedHashSet<>(a.getComponents().getTypes());
            types.addAll(b.getComponents().getTypes());
            var left = a.getComponentChanges();
            var right = b.getComponentChanges();
            left.entrySet().forEach(e -> types.add(e.getKey()));
            right.entrySet().forEach(e -> types.add(e.getKey()));
            for (var type : types) {
                if (lines.size() >= MAX_LINES) break;
                boolean sameValue = Objects.equals(a.get(type),b.get(type));
                if (sameValue && Objects.equals(left.get(type),right.get(type))) continue;
                String path = slot+" component="+Registries.DATA_COMPONENT_TYPE.getId(type);
                var from = encode(a,type,ops);
                var to = encode(b,type,ops);
                if (Objects.equals(from,to)) {
                    // Explicit overrides can differ even if the effective values serialize identically.
                    lines.add(path+" before="+safe(from)+" after="+safe(to)+" sameValue="+sameValue
                            +" overrideBefore="+a.hasChangedComponent(type)+" overrideAfter="+b.hasChangedComponent(type));
                } else diffTag(lines,path,from,to,0);
            }
        }
        if (lines.size() >= MAX_LINES) lines.add("Difference output limited to "+MAX_LINES+" lines");
        return lines;
    }

    private static <T> NbtElement encode(ItemStack stack,ComponentType<T> type,DynamicOps<NbtElement> ops) {
        T value = stack.get(type);
        if (value == null) return null;
        var codec = type.getCodec();
        if (codec != null) {
            try {
                var encoded = codec.encodeStart(ops,value).result();
                if (encoded.isPresent()) return encoded.get();
            } catch (RuntimeException ignored) {
                // A modded component may not support the current registry context.
            }
        }
        return NbtString.of(safe(value));
    }

    private static void diffTag(List<String> lines,String path,NbtElement a,NbtElement b,int depth) {
        if (lines.size() >= MAX_LINES || Objects.equals(a,b)) return;
        if (depth < 8 && a instanceof NbtCompound left && b instanceof NbtCompound right) {
            var keys = new TreeSet<>(left.getKeys());
            keys.addAll(right.getKeys());
            for (String key : keys) {
                if (lines.size() >= MAX_LINES) break;
                diffTag(lines,path+"."+safe(key),left.get(key),right.get(key),depth+1);
            }
        } else if (depth < 8 && a instanceof NbtList left && b instanceof NbtList right) {
            for (int i=0;i<Math.max(left.size(),right.size()) && lines.size()<MAX_LINES;i++)
                diffTag(lines,path+"["+i+"]",i<left.size()?left.get(i):null,i<right.size()?right.get(i):null,depth+1);
        } else lines.add(path+" before="+safe(a)+" after="+safe(b));
    }

    private static String safe(Object value) {
        if (value == null) return "<absent>";
        String s = value.toString().replace("\r","\\r").replace("\n","\\n");
        return s.length() <= 512 ? s : s.substring(0,512)+"…";
    }
}
