package dev.yachiyoc.item;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import static dev.yachiyoc.item.SwitchSource.Channel.*;

/** Only actual controller clients belong here. An independent slot implementation needs no entry. */
public enum SwitchSource {
    AURA("aura", INVENTORY),
    FOOD("auto_eat", INVENTORY),
    ELYTRA("auto_elytra", INVENTORY),
    FILL("auto_fill", INVENTORY),
    FIREWORK("silent_firework", INVENTORY, HOTBAR),
    ELYTRA_CONTROL("elytra_control", INVENTORY, HOTBAR);

    public enum Channel { INVENTORY, HOTBAR }

    public final String moduleId;
    private final EnumSet<Channel> channels;

    SwitchSource(String moduleId, Channel first, Channel... others) {
        this.moduleId = moduleId;
        channels = EnumSet.of(first, others);
    }

    public boolean supports(Channel channel) { return channels.contains(channel); }

    public static List<SwitchSource> forChannel(Channel channel) {
        return Arrays.stream(values()).filter(source -> source.supports(channel)).toList();
    }
}
