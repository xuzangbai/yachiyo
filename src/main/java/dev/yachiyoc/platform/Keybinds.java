package dev.yachiyoc.platform;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.Window;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public final class Keybinds {
    // Keep existing keyboard codes and -1 (unbound) in integer configs. GLFW mouse buttons are zero-based.
    private static final int MOUSE_BASE = 1000;
    public static KeyBinding OPEN_GUI;

    private Keybinds() {
    }

    public static void init() {
        OPEN_GUI = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.yachiyoc.clickgui",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_UP,
                KeyBinding.Category.create(Identifier.of("yachiyoc", "main"))
        ));
    }

    public static int mouseCode(int button) {
        return button >= GLFW.GLFW_MOUSE_BUTTON_MIDDLE && button <= GLFW.GLFW_MOUSE_BUTTON_LAST
                ? MOUSE_BASE + button : -1;
    }

    public static boolean isMouse(int code) {
        return code >= MOUSE_BASE + GLFW.GLFW_MOUSE_BUTTON_MIDDLE && code <= MOUSE_BASE + GLFW.GLFW_MOUSE_BUTTON_LAST;
    }

    public static InputUtil.Key input(int code) {
        return isMouse(code) ? InputUtil.Type.MOUSE.createFromCode(code - MOUSE_BASE)
                : InputUtil.Type.KEYSYM.createFromCode(code);
    }

    public static boolean isPressed(Window window, int code) {
        if (isMouse(code)) return GLFW.glfwGetMouseButton(window.getHandle(), code - MOUSE_BASE) == GLFW.GLFW_PRESS;
        return code > 0 && code <= GLFW.GLFW_KEY_LAST && InputUtil.isKeyPressed(window, code);
    }

    public static void apply(int keyCode) {
        if (OPEN_GUI == null) {
            return;
        }
        OPEN_GUI.setBoundKey(input(keyCode));
        KeyBinding.updateKeysByCode();
    }

    public static int code() {
        if (OPEN_GUI == null) return GLFW.GLFW_KEY_UP;
        InputUtil.Key key = KeyBindingHelper.getBoundKeyOf(OPEN_GUI);
        return key.getCategory() == InputUtil.Type.MOUSE ? mouseCode(key.getCode()) : key.getCode();
    }

    public static Text label() {
        return OPEN_GUI == null ? Text.literal("UP") : OPEN_GUI.getBoundKeyLocalizedText();
    }
}
