package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.client.MinecraftClient;

import java.util.List;

public abstract class RenderModule extends Module {
    protected RenderModule(String id) {
        super(id, ModuleCategory.RENDER);
    }

    public static <T extends Module> T active(String id, Class<T> type) {
        var registry = YachiyoC.modules();
        if (registry == null) return null;
        Module module = registry.byId(id);
        return type.isInstance(module) && module.enabled() ? type.cast(module) : null;
    }

    protected final BoolSetting toggle(String id, boolean value) {
        return add(new BoolSetting(id(), id, value));
    }

    protected final DoubleSetting number(String id, double value, double min, double max, double step) {
        return add(new DoubleSetting(id(), id, value, min, max, step));
    }

    protected final ColorSetting color(String id, int value) {
        return add(new ColorSetting(id(), id, value));
    }

    protected final <T extends Enum<T>> EnumSetting<T> choice(String id, Class<T> type, T value) {
        return add(new EnumSetting<>(id(), id, type, value));
    }

    protected final RegistryListSetting selection(String id, RegistryKind kind, String... defaults) {
        return add(new RegistryListSetting(id(), id, kind, List.of(defaults)));
    }

    @Override
    public void setEnabled(boolean value, boolean notify) {
        boolean restoringDisabled = !notify && enabled() && !value;
        super.setEnabled(value, notify);
        if (restoringDisabled) onDisable();
    }

    public void renderWorld(MinecraftClient client) { }

    public void tickWorld(MinecraftClient client) { }
}
