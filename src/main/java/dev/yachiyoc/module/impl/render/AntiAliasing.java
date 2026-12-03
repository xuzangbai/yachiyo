package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.EnumSetting;
import net.minecraft.util.Identifier;

public final class AntiAliasing extends RenderModule {
    private enum Mode { FXAA, FXAA_SOFT }

    private static final Identifier NORMAL = Identifier.of("yachiyoc", "fxaa");
    private static final Identifier SOFT = Identifier.of("yachiyoc", "fxaa_soft");
    private final EnumSetting<Mode> mode = choice("mode", Mode.class, Mode.FXAA);

    public AntiAliasing() { super("anti_aliasing"); }

    public Identifier effect() { return mode.get() == Mode.FXAA ? NORMAL : SOFT; }
}
