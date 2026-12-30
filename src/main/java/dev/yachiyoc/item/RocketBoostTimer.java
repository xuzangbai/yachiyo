package dev.yachiyoc.item;

import dev.yachiyoc.mixin.LocalFireworkAccess;
import dev.yachiyoc.platform.Debug;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;

/** One session per pilot. A launch can be pending before the attached rocket reaches the client. */
public final class RocketBoostTimer {
    private long endTick = Long.MIN_VALUE;
    private long earliestEndTick = Long.MIN_VALUE;

    public boolean ready(long tick, double intervalSeconds) {
        return tick >= endTick + Math.round(intervalSeconds * 20);
    }

    public void launched(long tick, int flightDuration, int latencyMillis) {
        // Vanilla removes the rocket when life exceeds the base duration plus 0..11 random ticks.
        // Inventory updates and interaction acknowledgements cannot establish when thrust ended.
        earliestEndTick = tick + 10L * (1 + flightDuration) + 1;
        endTick = earliestEndTick + 11 + Math.ceilDiv(Math.max(0, latencyMillis), 50);
    }

    public void observeActive(long tick) {
        // Keep the full fallback if tracking stops before the shortest possible burn.
        // Otherwise the first tick without an attached rocket starts the configured interval.
        // A launch just before the server tick can be observed one tick shorter on the client.
        if (tick + 2 >= earliestEndTick) endTick = Math.max(tick + 1, earliestEndTick);
    }

    public int observe(ClientPlayerEntity player) {
        if (!player.isGliding()) return 0;
        var rockets = player.getEntityWorld().getEntitiesByClass(FireworkRocketEntity.class,
                player.getBoundingBox().expand(8), rocket -> !rocket.isRemoved()
                        && rocket.getDataTracker().get(LocalFireworkAccess.yachiyoc$shooterEntityId())
                        .orElse(-1) == player.getId());
        if (!rockets.isEmpty()) observeActive(player.age);
        return rockets.size();
    }

    public ActionResult launch(MinecraftClient mc, Hand hand, String moduleId) {
        var player = mc.player;
        var fireworks = player.getStackInHand(hand).get(DataComponentTypes.FIREWORKS);
        var result = mc.interactionManager.interactItem(player, hand);
        if (!result.isAccepted()) return result;
        var entry = player.networkHandler.getPlayerListEntry(player.getUuid());
        int latency = entry == null ? 0 : entry.getLatency();
        int duration = fireworks == null ? 0 : fireworks.flightDuration();
        launched(player.age, duration, latency);
        Debug.log(moduleId, "Rocket use tick=%s hand=%s slot=%s flight=%s latency=%sms",
                player.age, hand, player.getInventory().getSelectedSlot(), duration, latency);
        return result;
    }
}
