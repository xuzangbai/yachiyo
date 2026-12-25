package dev.yachiyoc.module;

import dev.yachiyoc.module.setting.BindSetting;
import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.EnumSetting;
import dev.yachiyoc.module.setting.Setting;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Base module. A module is intentionally a plain state holder plus lifecycle
 * hooks; gameplay logic will live in subclasses later. The UI never calls
 * Minecraft APIs on behalf of a module, it only flips {@link #setEnabled(boolean)}.
 */
public abstract class Module {
    private final String id;
    private final ModuleCategory category;
    private final boolean implemented;
    private final boolean toggleable;
    private final List<Setting<?>> settings = new ArrayList<>();
    /** 模块内单个功能（设置项）的按键，沿用 Keybinds 的键盘和鼠标编码。 */
    private final Map<String, Integer> settingBinds = new LinkedHashMap<>();
    private boolean enabled;

    public final BindSetting bind = add(new BindSetting("client", "bind", -1));
    public final EnumSetting<TriggerMode> trigger =
            add(new EnumSetting<>("client", "trigger", TriggerMode.class, TriggerMode.TOGGLE));

    protected Module(String id, ModuleCategory category) {
        this(id, category, true);
    }

    protected Module(String id, ModuleCategory category, boolean implemented) {
        this(id, category, implemented, true);
    }

    protected Module(String id, ModuleCategory category, boolean implemented, boolean toggleable) {
        this.id = Objects.requireNonNull(id);
        this.category = Objects.requireNonNull(category);
        this.implemented = implemented;
        this.toggleable = toggleable;
        if (!toggleable) {
            // Settings-only modules have no on/off state and no hotkey/trigger row.
            bind.visibleWhen(() -> false);
            trigger.visibleWhen(() -> false);
        }
    }

    protected final <S extends Setting<?>> S add(S setting) {
        settings.add(setting);
        return setting;
    }

    protected final void group(String name, Setting<?>... members) {
        for (Setting<?> setting : members) {
            setting.group(name);
        }
    }

    public String id() {
        return id;
    }

    public ModuleCategory category() {
        return category;
    }

    public boolean implemented() {
        return implemented;
    }

    public boolean toggleable() {
        return toggleable;
    }

    /**
     * Whether the keybind dispatcher should print a generic on/off chat message.
     * Modules that send their own feedback can override this.
     */
    public boolean toggleFeedback() {
        return true;
    }

    public boolean enabled() {
        return enabled;
    }

    public List<Setting<?>> settings() {
        return Collections.unmodifiableList(settings);
    }

    /** 只有开关类和枚举类设置值得绑键（数字/文本/列表按一下没有明确语义）。 */
    public static boolean bindable(Setting<?> setting) {
        return setting instanceof BoolSetting || setting instanceof EnumSetting<?>;
    }

    /** 这个设置单独绑的键；-1 = 没绑。 */
    public int bindOf(Setting<?> setting) {
        return settingBinds.getOrDefault(setting.id(), -1);
    }

    public void setBind(Setting<?> setting, int keyCode) {
        setBindById(setting.id(), keyCode);
    }

    public void setBindById(String settingId, int keyCode) {
        if (keyCode <= 0) {
            settingBinds.remove(settingId);
        } else {
            settingBinds.put(settingId, keyCode);
        }
    }

    /** 只读视图，给存档用。 */
    public Map<String, Integer> settingBinds() {
        return Collections.unmodifiableMap(settingBinds);
    }

    public Text name() {
        return Text.translatable("module.yachiyoc." + id);
    }

    public Text description() {
        return Text.translatable("module.yachiyoc." + id + ".description");
    }

    public void toggle() {
        setEnabled(!enabled);
    }

    public void setEnabled(boolean value) {
        setEnabled(value, true);
    }

    public void setEnabled(boolean value, boolean notify) {
        if (enabled == value) {
            return;
        }
        enabled = value;
        if (!notify) {
            return;
        }
        if (value) {
            onEnable();
        } else {
            onDisable();
        }
    }

    public void onEnable() {
    }

    public void onDisable() {
    }

    @Override
    public String toString() {
        return id;
    }
}
