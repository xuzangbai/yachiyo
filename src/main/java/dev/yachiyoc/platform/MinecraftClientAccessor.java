package dev.yachiyoc.platform;

import net.minecraft.client.font.FontManager;

public interface MinecraftClientAccessor {
    FontManager yachiyoc$fontManager();
    int yachiyoc$itemUseCooldown();
}
