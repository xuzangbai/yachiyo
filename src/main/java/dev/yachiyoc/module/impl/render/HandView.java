package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.render.Render3DCallbacks;
import dev.yachiyoc.render.balloon.WristBalloon;
import dev.yachiyoc.render.v1_21_11.BalloonWrist;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;

import java.util.List;

/** First-person view controls based on Meteor Client's HandView (GPL-3.0). */
public final class HandView extends Module {
    private static final String ID = "hand_view";

    private final BoolSetting serverRotations = add(new BoolSetting(ID, "server_rotations", false));
    private final BoolSetting oldAnimations = add(new BoolSetting(ID, "old_animations", false));
    private final BoolSetting skipSwapping = add(new BoolSetting(ID, "skip_swapping", false));
    private final BoolSetting disableEating = add(new BoolSetting(ID, "disable_eating", false));
    private final BoolSetting swordSlash = add(new BoolSetting(ID, "sword_slash", false));
    private final EnumSetting<SwingHand> swingHand = add(new EnumSetting<>(ID, "swing_hand",
            SwingHand.class, SwingHand.VANILLA));
    private final DoubleSetting swingDuration = add(new DoubleSetting(ID, "swing_duration", 0, 0, 20, 1));
    private final DoubleSetting mainSwing = add(new DoubleSetting(ID, "main_swing_progress", 0, 0, 1, 0.1));
    private final DoubleSetting offSwing = add(new DoubleSetting(ID, "off_swing_progress", 0, 0, 1, 0.1));
    private final DoubleSetting viewFov = add(new DoubleSetting(ID, "view_fov", 0, 0, 120, 1));

    private final Transform mainHand = createTransform("main_hand");
    private final Transform offHand = createTransform("off_hand");
    private final Transform arm = createTransform("arm");

    private final BoolSetting balloon = add(new BoolSetting(ID, "balloon", false));
    private final DoubleSetting balloonSize = add(new DoubleSetting(ID, "balloon_size", 0.48, 0.20, 1.60, 0.01));
    private final DoubleSetting ropeLength = add(new DoubleSetting(ID, "rope_length", 1.08, 0.20, 2.50, 0.01));
    private final BoolSetting canPop = add(new BoolSetting(ID, "can_pop", true));
    private final DoubleSetting respawnDelay = add(new DoubleSetting(ID, "respawn_delay", 5, 0, 90, 0.1));
    private final WristBalloon wristBalloon = new WristBalloon();

    public HandView() {
        super(ID, ModuleCategory.RENDER);
        group("balloon", balloon, balloonSize, ropeLength, canPop, respawnDelay);
        for (var setting : List.of(serverRotations, oldAnimations, skipSwapping, disableEating,
                swordSlash, swingHand, swingDuration, mainSwing, offSwing, balloon, balloonSize, canPop, respawnDelay)) {
            setting.description(() -> Text.translatable(setting.translationKey() + ".description"));
        }
        BalloonWrist.register();
        ClientTickEvents.END_CLIENT_TICK.register(client ->
                wristBalloon.tick(client, balloonEnabled(), balloonSize.get(), ropeLength.get(), respawnDelay.get()));
        Render3DCallbacks.register(() -> {
            if (balloonEnabled()) wristBalloon.render(MinecraftClient.getInstance());
        });
    }

    public static HandView activeFor(Entity player) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (player == null || player != client.player || player != client.getCameraEntity()
                || !client.options.getPerspective().isFirstPerson()) return null;
        HandView view = instance();
        return view != null && view.enabled() ? view : null;
    }

    public static HandView activeBalloon() {
        HandView view = instance();
        return view != null && view.balloonEnabled() ? view : null;
    }

    private static HandView instance() {
        var modules = YachiyoC.modules();
        return modules != null && modules.byId(ID) instanceof HandView view ? view : null;
    }

    private boolean balloonEnabled() {
        return enabled() && balloon.get();
    }

    public boolean tetherVisible() {
        return wristBalloon.tetherVisible();
    }

    public boolean attackBalloon(MinecraftClient client) {
        return wristBalloon.attack(client, canPop.get());
    }

    @Override
    public void onDisable() {
        wristBalloon.clear();
    }

    private Transform createTransform(String part) {
        var transform = new Transform(
                axis(part, "position_x", 0, -3, 3, 0.1),
                axis(part, "position_y", 0, -3, 3, 0.1),
                axis(part, "position_z", 0, -3, 3, 0.1),
                axis(part, "rotation_x", 0, -180, 180, 1),
                axis(part, "rotation_y", 0, -180, 180, 1),
                axis(part, "rotation_z", 0, -180, 180, 1),
                axis(part, "scale_x", 1, 0.1, 5, 0.1),
                axis(part, "scale_y", 1, 0.1, 5, 0.1),
                axis(part, "scale_z", 1, 0.1, 5, 0.1));
        group("hand_view_" + part, transform.positionX(), transform.positionY(), transform.positionZ(),
                transform.rotationX(), transform.rotationY(), transform.rotationZ(),
                transform.scaleX(), transform.scaleY(), transform.scaleZ());
        return transform;
    }

    private DoubleSetting axis(String part, String axis, double initial, double min, double max, double step) {
        var setting = add(new DoubleSetting(ID, part + "_" + axis, initial, min, max, step));
        setting.description(() -> Text.translatable("setting.yachiyoc.hand_view." + axis + ".description"));
        return setting;
    }

    public Transform itemTransform(Hand hand) {
        return hand == Hand.MAIN_HAND ? mainHand : offHand;
    }

    public Transform armTransform() {
        return arm;
    }

    public boolean serverRotations() {
        return serverRotations.get();
    }

    public boolean oldAnimations(ItemStack mainItem) {
        return oldAnimations.get() && !swordSlash(mainItem);
    }

    public boolean skipSwapping() {
        return skipSwapping.get();
    }

    public float itemFov(float vanilla) {
        return viewFov.get() == 0 ? vanilla : Math.max(20, viewFov.get().floatValue());
    }

    public boolean disableEating() {
        return disableEating.get();
    }

    public Hand displayedSwingHand(Hand original) {
        return switch (swingHand.get()) {
            case VANILLA -> original;
            case MAIN_HAND -> Hand.MAIN_HAND;
            case OFF_HAND -> Hand.OFF_HAND;
        };
    }

    public int swingDuration(int original) {
        int duration = swingDuration.get().intValue();
        return duration == 0 ? original : duration;
    }

    public float swingProgress(Hand hand, ItemStack item, float original) {
        if (item.isEmpty()) return original;
        if (hand == Hand.MAIN_HAND && swordSlash(item)) return 0.0F;
        float offset = (hand == Hand.MAIN_HAND ? mainSwing : offSwing).get().floatValue();
        return offset == 0.0F ? original : MathHelper.clamp(original + offset, 0.0F, 1.0F);
    }

    private boolean swordSlash(ItemStack item) {
        return swordSlash.get() && item.isIn(ItemTags.SWORDS);
    }

    private enum SwingHand {
        VANILLA, MAIN_HAND, OFF_HAND
    }

    public record Transform(DoubleSetting positionX, DoubleSetting positionY, DoubleSetting positionZ,
                            DoubleSetting rotationX, DoubleSetting rotationY, DoubleSetting rotationZ,
                            DoubleSetting scaleX, DoubleSetting scaleY, DoubleSetting scaleZ) { }
}
