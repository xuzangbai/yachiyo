package dev.yachiyoc.module.impl.player;

import dev.yachiyoc.item.SilentItemUse;
import dev.yachiyoc.item.SwitchSource;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BindSetting;
import dev.yachiyoc.module.setting.BoolSetting;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

/** A key press owns one short-lived launch request. Opening a screen or landing cancels a boost. */
public final class SilentFirework extends Module {
    public static final String ID = "silent_firework";
    private static final int MAX_WAIT = 40;
    private final BindSetting launchKey = add(new BindSetting(ID, "launch", -1));
    private final BoolSetting inventory = add(new BoolSetting(ID, "inventory", true));
    private final BoolSetting onBlock = add(new BoolSetting(ID, "block", false));
    private final SilentItemUse use = new SilentItemUse(SwitchSource.FIREWORK);
    private ClientPlayerEntity owner;
    private BlockPos target;
    private int remaining;

    public SilentFirework() {
        super(ID, ModuleCategory.PLAYER, true, false);
        for (var setting : java.util.List.of(launchKey, inventory, onBlock)) {
            setting.description(() -> Text.translatable(setting.translationKey() + ".description"));
        }
        ClientTickEvents.START_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> cancel());
    }

    public boolean press(MinecraftClient mc, int key) {
        if (key <= 0 || key != launchKey.get() || mc.currentScreen != null || mc.player == null
                || !mc.player.isAlive() || mc.player.isSpectator() || mc.world == null || mc.isPaused()) return false;
        if (owner != null) return true;
        if (!mc.player.isGliding()) {
            if (!onBlock.get() || !(mc.crosshairTarget instanceof BlockHitResult hit)
                    || hit.getType() != HitResult.Type.BLOCK) {
                message(mc, onBlock.get() ? "aim" : "glide");
                return true;
            }
            target = hit.getBlockPos();
        }
        owner = mc.player;
        remaining = MAX_WAIT;
        return true;
    }

    private void tick(MinecraftClient mc) {
        if (owner == null) return;
        if (mc.player != owner || owner.getEntityWorld() != mc.world || !owner.isAlive() || owner.isSpectator()
                || mc.currentScreen != null || mc.isPaused() || owner.isGliding() != (target == null)) {
            cancel();
            return;
        }
        BlockHitResult block = mc.crosshairTarget instanceof BlockHitResult hit ? hit : null;
        if (target != null && (!onBlock.get() || block == null || block.getType() != HitResult.Type.BLOCK
                || !target.equals(block.getBlockPos()))) {
            cancel();
            return;
        }
        var result = use.use(mc, stack -> stack.isOf(Items.FIREWORK_ROCKET), inventory.get(),
                hand -> target == null ? mc.interactionManager.interactItem(owner, hand)
                        : mc.interactionManager.interactBlock(owner, hand, block));
        if (result == SilentItemUse.Result.WAIT && --remaining > 0) return;
        cancel();
        switch (result) {
            case MISSING -> message(mc, "missing");
            case WAIT -> message(mc, "busy");
            case REJECTED -> message(mc, "rejected");
            case USED -> { }
        }
    }

    private static void message(MinecraftClient mc, String reason) {
        mc.player.sendMessage(Text.translatable("message.yachiyoc.silent_firework." + reason), true);
    }

    private void cancel() {
        use.cancel();
        owner = null;
        target = null;
        remaining = 0;
    }
}
