package dev.yachiyoc.module.impl.player;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.item.AirPlacement;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.render.Render;
import dev.yachiyoc.render.Render3DCallbacks;
import dev.yachiyoc.render.ShapeMode;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.BlockItem;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

/** Manual use-key and preview only. Module callers use AirPlacement directly. */
public final class AirPlace extends Module {
    private static final String ID = "air_place";
    private final DoubleSetting distance = add(new DoubleSetting(ID, "distance", 3, 1, 6, 0.1));
    private final BoolSetting preview = add(new BoolSetting(ID, "preview", true));
    private final ColorSetting color = add(new ColorSetting(ID, "color", 0xFF82DEFF));
    private boolean waitForRelease;

    public AirPlace() {
        super(ID, ModuleCategory.PLAYER);
        distance.description(() -> Text.translatable(distance.translationKey() + ".description"));
        color.visibleWhen(preview::get);
        group("visuals", preview, color);
        Render3DCallbacks.register(this::draw);
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (waitForRelease && (!enabled() || mc.player == null || !mc.options.useKey.isPressed()))
                waitForRelease = false;
        });
    }

    private static AirPlace active() {
        var modules = YachiyoC.modules();
        return modules != null && modules.byId(ID) instanceof AirPlace module && module.enabled() ? module : null;
    }

    private static Hand placementHand(MinecraftClient mc) {
        return mc.player.getMainHandStack().isEmpty() ? Hand.OFF_HAND : Hand.MAIN_HAND;
    }

    private BlockPos position(MinecraftClient mc, HitResult pick) {
        var player = mc.player;
        if (waitForRelease || player == null || mc.getCameraEntity() != player || mc.currentScreen != null
                || mc.getOverlay() != null || mc.isPaused() || player.isRiding()
                || !(player.getStackInHand(placementHand(mc)).getItem() instanceof BlockItem)) return null;
        return AirPlacement.alongRay(player, pick, distance.get());
    }

    /** Let the existing manual-click coordinator defer a valid miss just like a supported placement. */
    public static BlockHitResult target(MinecraftClient mc, HitResult pick) {
        var module = active();
        if (module == null) return null;
        var pos = module.position(mc, pick);
        return pos == null ? null : AirPlacement.findHit(mc, pos, placementHand(mc));
    }

    public static ActionResult use(MinecraftClient mc, Hand hand) {
        var module = active();
        if (module == null || mc.player == null || hand != placementHand(mc)) return ActionResult.PASS;
        // A rejected held use must not fall through to an unrelated offhand action on the next repeat.
        if (module.waitForRelease && mc.player.getStackInHand(hand).getItem() instanceof BlockItem)
            return ActionResult.CONSUME;
        var pos = module.position(mc, mc.crosshairTarget);
        if (pos == null) return ActionResult.PASS;
        var attempt = AirPlacement.place(mc, pos, hand, false);
        attempt.confirmation().thenAccept(outcome -> {
            if (!module.enabled() || mc.player == null) return;
            if (outcome == AirPlacement.Outcome.REJECTED || outcome == AirPlacement.Outcome.TIMED_OUT) {
                module.waitForRelease = mc.options.useKey.isPressed();
                mc.player.sendMessage(Text.translatable("message.yachiyoc.air_place.unconfirmed"), true);
            }
        });
        return attempt.action();
    }

    private void draw() {
        if (!enabled() || !preview.get()) return;
        var mc = MinecraftClient.getInstance();
        var hit = target(mc, mc.crosshairTarget);
        if (hit == null) return;
        var api = Render.api();
        boolean previous = api.throughWalls();
        api.throughWalls(false);
        try {
            int line = color.argb();
            int fill = (line >>> 24) / 7 << 24 | (line & 0xFFFFFF);
            api.box(new Box(hit.getBlockPos()), fill, line, ShapeMode.BOTH);
        } finally {
            api.throughWalls(previous);
        }
    }
}
