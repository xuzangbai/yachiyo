package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.hud.HudEditorScreen;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.SoundSetting;
import dev.yachiyoc.module.setting.StringSetting;
import dev.yachiyoc.platform.Keybinds;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.render.UiTextures;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import dev.yachiyoc.ui.widget.CategoryTab;
import dev.yachiyoc.ui.widget.ColorPickerPopup;
import dev.yachiyoc.ui.widget.EnumDropdownPopup;
import dev.yachiyoc.ui.widget.FontDropdownPopup;
import dev.yachiyoc.ui.widget.HudRailButton;
import dev.yachiyoc.ui.widget.ModuleCard;
import dev.yachiyoc.ui.widget.ModuleSettingsWindow;
import dev.yachiyoc.ui.widget.SearchField;
import dev.yachiyoc.ui.widget.SettingDescriptionOverlay;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ClickGUI: rounded window, logo top-left, vertical category rail on the right,
 * horizontal module cards in the center.
 */
public final class ClickGuiScreen extends Screen {
    private final List<CategoryTab> tabs = new ArrayList<>();
    private final Map<ModuleCategory, List<ModuleCard>> cardsByCategory = new LinkedHashMap<>();
    private final List<ModuleCard> visibleCards = new ArrayList<>();
    private final HudRailButton hudRail = new HudRailButton("hud.yachiyoc.editor.short");
    private final HudRailButton rotationRail = new HudRailButton("ui.yachiyoc.rotation_priority.title");
    private final HudRailButton itemRail = new HudRailButton("ui.yachiyoc.item_switch.title");
    private ModuleSettingsWindow moduleWindow;
    private final Anim open = new Anim(0.0F, 280L, Easing.OUT_EXPO);
    private final Anim switchAnim = new Anim(1.0F, 240L, Easing.OUT_EXPO);
    private final Anim railY = new Anim(0.0F, 210L, Easing.OUT_QUART);
    private final Anim railHeight = new Anim(0.0F, 210L, Easing.OUT_QUART);
    private final Anim closeHover = new Anim(0.0F, 120L, Easing.OUT_CUBIC);

    private SearchField search;
    private ModuleCategory selected = ModuleCategory.COMBAT;
    private float contentScroll;
    private float sidebarScroll;
    private final Anim contentMotion = new Anim(0, 150L, Easing.OUT_CUBIC);
    private final Anim sidebarMotion = new Anim(0, 150L, Easing.OUT_CUBIC);
    private float positionX = 0.5F, positionY = 0.5F;
    private float preferredWidth = 760, preferredHeight = 440;
    private boolean draggingWindow, resizingWindow, closing;
    private float dragOffsetX, dragOffsetY;

    private float windowX;
    private float windowY;
    private float windowWidth;
    private float windowHeight;
    private float contentX;
    private float contentY;
    private float contentWidth;
    private float contentHeight;
    private float cardsY;
    private float cardsHeight;
    private float sidebarX;
    private float sidebarY;
    private float sidebarWidth;
    private float sidebarHeight;
    private float railActionsY;

    public ClickGuiScreen() {
        super(Text.literal("YachiyoC"));
    }

    @Override
    protected void init() {
        positionX = YachiyoC.config().data().guiX < 0 ? 0.5F : YachiyoC.config().data().guiX;
        positionY = YachiyoC.config().data().guiY < 0 ? 0.5F : YachiyoC.config().data().guiY;
        preferredWidth = YachiyoC.config().data().guiWidth;
        preferredHeight = YachiyoC.config().data().guiHeight;
        closing = draggingWindow = resizingWindow = false;
        tabs.clear();
        cardsByCategory.clear();
        for (ModuleCategory category : ModuleCategory.values()) {
            List<Module> modules = YachiyoC.modules().byCategory(category);
            tabs.add(new CategoryTab(category, modules.size()));
            List<ModuleCard> cards = new ArrayList<>();
            for (Module module : modules) {
                cards.add(new ModuleCard(module));
            }
            cardsByCategory.put(category, cards);
        }
        search = new SearchField(0.0F, 0.0F, 100.0F, Theme.SEARCH_HEIGHT);
        open.snap(0.0F);
        open.set(1.0F);
        switchAnim.snap(1.0F);
        selectCategory(selected, false);
        relayout();
    }

    private void selectCategory(ModuleCategory category, boolean animate) {
        this.selected = category;
        this.contentScroll = 0.0F;
        contentMotion.snap(0);
        visibleCards.clear();
        visibleCards.addAll(cardsByCategory.getOrDefault(category, List.of()));
        for (CategoryTab tab : tabs) {
            tab.setActive(tab.category() == category);
        }
        if (animate) {
            switchAnim.snap(0.0F);
            switchAnim.set(1.0F);
        }
    }

    private void relayout() {
        float openOffset = (1.0F - open.value()) * 24.0F;
        windowWidth = Math.min(width - 32.0F, Math.max(460, preferredWidth));
        windowHeight = Math.min(height - 32.0F, Math.max(280, preferredHeight));
        windowX = 8 + Math.clamp(positionX, 0, 1) * Math.max(0, width - windowWidth - 16);
        windowY = 8 + Math.clamp(positionY, 0, 1) * Math.max(0, height - windowHeight - 16) + openOffset;

        float padding = Theme.PADDING;
        float headerHeight = Theme.HEADER_HEIGHT;
        float footerHeight = Theme.FOOTER_HEIGHT;
        contentX = windowX + padding;
        // 往下让 5px：头部那条 1px 分隔线画在 headerHeight-1，面板从 headerHeight+1 开始，
        // 这样线不会被内容面板盖住（以前面板顶到 headerHeight-4，把线吃掉了）。
        contentY = windowY + headerHeight + 5.0F;
        float contentBottom = windowY + windowHeight - footerHeight - 8.0F;
        contentHeight = contentBottom - contentY;

        sidebarWidth = Theme.SIDEBAR_WIDTH;
        sidebarX = windowX + windowWidth - padding - sidebarWidth;
        sidebarY = contentY - 4.0F;
        sidebarHeight = contentHeight + 8.0F;
        contentWidth = sidebarX - contentX - Theme.GAP;

        cardsY = contentY + 38.0F;
        cardsHeight = contentBottom - cardsY;

        search.setBounds(contentX + contentWidth - 176.0F, contentY + 4.0F, 172.0F, Theme.SEARCH_HEIGHT);

        float tabTop = sidebarY + 24.0F;
        // Scroll only the category list. Both rows of editor shortcuts remain pinned.
        railActionsY = sidebarY + sidebarHeight - 60.0F;
        float available = railActionsY - 6.0F - tabTop;
        float tabHeight = Math.clamp((available + Theme.TAB_GAP) / tabs.size() - Theme.TAB_GAP,
                21.0F, (float) Theme.TAB_HEIGHT);
        float tabTotal = tabs.size() * (tabHeight + Theme.TAB_GAP) - Theme.TAB_GAP;
        float tabMaxScroll = Math.min(0.0F, available - tabTotal);
        sidebarScroll = Math.min(0.0F, Math.max(tabMaxScroll, sidebarScroll));
        sidebarMotion.set(sidebarScroll);

        float tabY = tabTop + sidebarMotion.value();
        float tabX = sidebarX + 8.0F;
        float tabWidth = sidebarWidth - 16.0F;
        for (CategoryTab tab : tabs) {
            tab.setBounds(tabX, tabY, tabWidth, tabHeight);
            if (tab.category() == selected) {
                railY.set(tabY);
                railHeight.set(tabHeight);
            }
            tabY += tabHeight + Theme.TAB_GAP;
        }
        float hudWidth = tabWidth * .30F;
        hudRail.setBounds(tabX, railActionsY, hudWidth, 24);
        rotationRail.setBounds(tabX + hudWidth + 4, railActionsY, tabWidth - hudWidth - 4, 24);
        itemRail.setBounds(tabX, railActionsY + 28, tabWidth, 24);

        List<ModuleCard> filtered = visibleCards.stream().filter(card -> search.matches(card.module())).toList();
        float total = 0.0F;
        for (ModuleCard card : filtered) {
            total += card.height() + Theme.CARD_GAP;
        }
        if (total > 0.0F) {
            total -= Theme.CARD_GAP;
        }
        float maxScroll = Math.min(0.0F, cardsHeight - total);
        contentScroll = Math.min(0.0F, Math.max(maxScroll, contentScroll));
        contentMotion.set(contentScroll);

        float cardY = cardsY + contentMotion.value();
        for (ModuleCard card : filtered) {
            card.setBounds(contentX, cardY, contentWidth);
            cardY += card.height() + Theme.CARD_GAP;
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        Render2D.background(ctx, width, height, open.value());
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        if (closing && open.value() <= 0.002F) {
            super.close();
            return;
        }
        SettingDescriptionOverlay.beginFrame();
        relayout();
        List<ModuleCard> filtered = visibleCards.stream().filter(card -> search.matches(card.module())).toList();
        Render2D.pushOpacity(open.value());

        // window
        Render2D.elevation(ctx, windowX, windowY, windowWidth, windowHeight,
                Theme.WINDOW_RADIUS, Theme.SHADOW);
        Render2D.surface(ctx, windowX, windowY, windowWidth, windowHeight,
                Theme.WINDOW_RADIUS, Theme.WINDOW_BORDER, Theme.WINDOW, mouseX, mouseY);

        // header logo
        float logoHeight = 36.0F;
        float logoWidth = 117.0F;
        Identifier logoMask = UiTextures.logoMask();
        if (logoMask != null) {
            Render2D.invertTexture(ctx, logoMask, windowX + Theme.PADDING, windowY + 16.0F,
                    logoWidth, logoHeight, 720, 221);
        } else {
            Identifier logo = UiTextures.logo();
            if (logo != null) {
                Render2D.texture(ctx, logo, windowX + Theme.PADDING, windowY + 16.0F,
                        logoWidth, logoHeight, 720, 221);
            }
        }
        Text version = Text.literal("v" + YachiyoC.version());
        float versionX = windowX + Theme.PADDING + logoWidth + 10.0F;
        Render2D.roundedRect(ctx, versionX - 6.0F, windowY + 25.0F,
                Text2D.width(version) + 12.0F, 16.0F, 8.0F,
                Render2D.withAlpha(Theme.ACCENT, 0.10F));
        Text2D.draw(ctx, version, versionX, windowY + 30.0F, Theme.TEXT_DIM, false);
        Render2D.horizontalLine(ctx, windowX + Theme.PADDING, windowY + Theme.HEADER_HEIGHT - 1.0F,
                windowWidth - Theme.PADDING * 2.0F, Theme.SEPARATOR);

        float closeSize = 22.0F;
        float closeX = windowX + windowWidth - Theme.PADDING - closeSize;
        float closeY = windowY + 18.0F;
        boolean moonHover = mouseX >= closeX - 62 && mouseX < closeX - 6
                && mouseY >= closeY && mouseY <= closeY + closeSize;
        Render2D.roundedRect(ctx, closeX - 62, closeY, 56, closeSize, 8,
                moonHover ? Theme.CARD_HOVER : Theme.PRIMARY_CONTAINER);
        Text2D.drawCentered(ctx, Text.translatable("moon.yachiyoc.moon"), closeX - 34,
                closeY + 7, Theme.TEXT, false);
        boolean closeHovered = mouseX >= closeX && mouseX <= closeX + closeSize
                && mouseY >= closeY && mouseY <= closeY + closeSize;
        closeHover.set(closeHovered ? 1.0F : 0.0F);
        Render2D.roundedRect(ctx, closeX, closeY, closeSize, closeSize, 7.0F,
                Render2D.withAlpha(0xFFFF5A5A, 0.10F + closeHover.value() * 0.18F));
        int crossColor = closeHovered ? 0xFFFF9A9A : Theme.TEXT_MUTED;
        int cx = (int) closeX + 7;
        int cy = (int) closeY + 7;
        for (int i = 0; i < 8; i++) {
            Render2D.fill(ctx, cx + i, cy + i, 1.0F, 1.0F, crossColor);
            Render2D.fill(ctx, cx + 7 - i, cy + i, 1.0F, 1.0F, crossColor);
        }

        // content background
        Render2D.surface(ctx, contentX - 6.0F, contentY - 4.0F,
                contentWidth + 12.0F, contentHeight + 8.0F, Theme.PANEL_RADIUS,
                Render2D.withAlpha(Theme.OUTLINE, 0.55F), Theme.CONTENT, mouseX, mouseY);

        Text categoryName = selected.label().copy().formatted(Formatting.BOLD);
        Text2D.draw(ctx, categoryName, contentX + 2.0F, contentY + 10.0F, Theme.TEXT, false);
        Text2D.draw(ctx, Text.literal(" / " + visibleCards.size()),
                contentX + 8.0F + Text2D.width(categoryName), contentY + 10.0F,
                Theme.TEXT_MUTED, false);
        Render2D.horizontalLine(ctx, contentX + 2.0F, contentY + 30.0F,
                Math.min(60.0F, contentWidth - 190.0F), Theme.ACCENT);
        search.render(ctx, mouseX, mouseY);

        // module cards
        float switchOffset = (1.0F - switchAnim.value()) * 16.0F;
        Render2D.scissor(ctx, contentX - 4.0F, cardsY - 2.0F, contentWidth + 8.0F, cardsHeight + 4.0F);
        if (filtered.isEmpty()) {
            Text2D.drawCentered(ctx, Text.translatable("ui.yachiyoc.no_results"),
                    contentX + contentWidth / 2.0F, cardsY + 40.0F, Theme.TEXT_MUTED, false);
        } else {
            float cardY = cardsY + contentMotion.value();
            for (ModuleCard card : filtered) {
                // shift, then restore, so scissor stays in screen space
                card.setBounds(contentX + switchOffset, cardY, contentWidth);
                boolean blocked = moduleWindow != null && moduleWindow.blocksPointer(mouseX, mouseY);
                card.render(ctx, blocked ? -1000 : mouseX, blocked ? -1000 : mouseY, selected.accent());
                cardY += card.height() + Theme.CARD_GAP;
            }
        }
        Render2D.unscissor(ctx);

        // right category rail
        Render2D.surface(ctx, sidebarX, sidebarY, sidebarWidth, sidebarHeight,
                Theme.PANEL_RADIUS, Render2D.withAlpha(Theme.OUTLINE, 0.55F), Theme.SIDEBAR, mouseX, mouseY);
        Text2D.draw(ctx, Text.translatable("ui.yachiyoc.categories"),
                sidebarX + 12.0F, sidebarY + 8.0F, Theme.TEXT_MUTED, false);
        Render2D.scissor(ctx, sidebarX + 2.0F, sidebarY + 20.0F,
                sidebarWidth - 4.0F, Math.max(0, railActionsY - sidebarY - 24.0F));
        Render2D.roundedRect(ctx, sidebarX + 5.0F, railY.value(), 3.0F, railHeight.value(),
                1.5F, selected.accent());
        for (CategoryTab tab : tabs) {
            tab.render(ctx, mouseX, mouseY, tab.category().accent());
        }
        Render2D.unscissor(ctx);
        hudRail.render(ctx, mouseX, mouseY);
        rotationRail.render(ctx, mouseX, mouseY);
        itemRail.render(ctx, mouseX, mouseY);

        // footer
        Render2D.horizontalLine(ctx, windowX + Theme.PADDING, windowY + windowHeight - 24.0F,
                windowWidth - Theme.PADDING * 2.0F, Theme.SEPARATOR);
        Text openText = Text.translatable("ui.yachiyoc.open",
                Keybinds.label(), YachiyoC.prefix() + "clickgui").formatted(Formatting.DARK_GRAY);
        Text2D.draw(ctx, openText, windowX + Theme.PADDING, windowY + windowHeight - 17.0F,
                Theme.TEXT_MUTED, false);
        Text count = Text.translatable("ui.yachiyoc.modules", YachiyoC.modules().count())
                .formatted(Formatting.DARK_GRAY);
        Text2D.drawRight(ctx, count, windowX + windowWidth - Theme.PADDING,
                windowY + windowHeight - 17.0F, Theme.TEXT_MUTED, false);
        for (int i = 0; i < 3; i++) {
            Render2D.horizontalLine(ctx, windowX + windowWidth - 11 - i * 3,
                    windowY + windowHeight - 7 - i * 3, 4 + i * 3, Theme.OUTLINE_STRONG);
        }
        Render2D.popOpacity();
        if (moduleWindow != null) {
            moduleWindow.render(ctx, mouseX, mouseY, width, height);
            // 关闭动画播完再销毁
            if (moduleWindow.finishedClosing()) {
                moduleWindow.cancelListening();
                moduleWindow = null;
                YachiyoC.config().save();
            }
        }
        ColorPickerPopup.render(ctx, mouseX, mouseY);
        EnumDropdownPopup.render(ctx, mouseX, mouseY);
        FontDropdownPopup.render(ctx, mouseX, mouseY);
        SoundSetting.renderOpen(ctx, mouseX, mouseY, width, height);
        SettingDescriptionOverlay.render(ctx, width);
    }

    private void openModuleWindow(Module module, Click click) {
        search.unfocus();
        ColorPickerPopup.close();
        EnumDropdownPopup.close();
        FontDropdownPopup.close();
        SoundSetting.closeOpen();
        if (moduleWindow != null) {
            moduleWindow.cancelListening();
        }
        DoubleSetting.stopAllEditing();
        moduleWindow = new ModuleSettingsWindow(module,
                (float) click.x() + 10.0F, (float) click.y() + 8.0F);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (closing) return true;
        int code = Keybinds.mouseCode(click.button());
        if (code > 0) {
            if (moduleWindow != null && moduleWindow.acceptBinding(code)) return true;
            if (code == Keybinds.code()) { close(); return true; }
        } else if (moduleWindow != null) {
            moduleWindow.cancelListening();
        }
        if (FontDropdownPopup.mouseClicked(click)) {
            return true;
        }
        if (EnumDropdownPopup.mouseClicked(click)) {
            return true;
        }
        if (ColorPickerPopup.mouseClicked(click)) {
            return true;
        }
        if (SoundSetting.mouseClickedOpen(click, width, height)) {
            return true;
        }
        if (moduleWindow != null && moduleWindow.mouseClicked(click, width, height)) {
            if (moduleWindow.closeRequested()) {
                moduleWindow.cancelListening();
                // 不立刻销毁：播关闭动画，上一段 render 里收尾
                moduleWindow.beginClose();
            }
            return true;
        }
        StringSetting.stopAllEditing();
        float closeSize = 22.0F;
        float closeX = windowX + windowWidth - Theme.PADDING - closeSize;
        float closeY = windowY + 18.0F;
        if (click.button() == 0 && click.x() >= closeX - 62 && click.x() < closeX - 6
                && click.y() >= closeY && click.y() <= closeY + closeSize) {
            YachiyoC.switchClickGui(true);
            return true;
        }
        if (click.x() >= closeX && click.x() <= closeX + closeSize
                && click.y() >= closeY && click.y() <= closeY + closeSize) {
            close();
            return true;
        }
        if (click.button() == 0 && click.x() >= windowX + windowWidth - 18 && click.x() <= windowX + windowWidth
                && click.y() >= windowY + windowHeight - 18 && click.y() <= windowY + windowHeight) {
            resizingWindow = true;
            dragOffsetX = (float) click.x() - windowWidth;
            dragOffsetY = (float) click.y() - windowHeight;
            return true;
        }
        if (click.button() == 0 && click.x() >= windowX && click.x() <= windowX + windowWidth
                && click.y() >= windowY && click.y() < windowY + Theme.HEADER_HEIGHT) {
            draggingWindow = true;
            dragOffsetX = (float) click.x() - windowX;
            dragOffsetY = (float) click.y() - windowY;
            return true;
        }
        if (search.mouseClicked(click)) {
            return true;
        }
        search.unfocus();

        if (click.x() >= sidebarX && click.x() <= sidebarX + sidebarWidth
                && click.y() >= sidebarY && click.y() <= sidebarY + sidebarHeight) {
            if (click.y() >= sidebarY + 20 && click.y() < railActionsY - 4) {
                for (CategoryTab tab : tabs) {
                    if (tab.mouseClicked(click)) {
                        selectCategory(tab.category(), true);
                        return true;
                    }
                }
            }
            if (hudRail.mouseClicked(click)) {
                YachiyoC.config().save();
                this.client.setScreen(new HudEditorScreen());
                return true;
            }
            if (rotationRail.mouseClicked(click)) {
                this.client.setScreen(new RotationPriorityScreen(this));
                return true;
            }
            if (itemRail.mouseClicked(click)) {
                ItemSwitchScreen.open();
                return true;
            }
        }

        if (click.x() >= contentX && click.x() <= contentX + contentWidth
                && click.y() >= cardsY && click.y() <= cardsY + cardsHeight) {
            for (int i = visibleCards.size() - 1; i >= 0; i--) {
                ModuleCard card = visibleCards.get(i);
                if (!search.matches(card.module()) || !card.contains(click.x(), click.y())) {
                    continue;
                }
                if (click.button() == 1 || !card.module().toggleable()) {
                    openModuleWindow(card.module(), click);
                    return true;
                }
                if (card.mouseClicked(click)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(Click click, double deltaX, double deltaY) {
        if (ColorPickerPopup.mouseDragged(click)) {
            return true;
        }
        if (moduleWindow != null && moduleWindow.mouseDragged(click, deltaX, deltaY)) {
            return true;
        }
        if (draggingWindow) {
            positionX = Math.clamp(((float) click.x() - dragOffsetX - 8) / Math.max(1, width - windowWidth - 16), 0, 1);
            positionY = Math.clamp(((float) click.y() - dragOffsetY - 8) / Math.max(1, height - windowHeight - 16), 0, 1);
            return true;
        }
        if (resizingWindow) {
            float oldX = windowX, oldY = windowY;
            preferredWidth = Math.clamp((float) click.x() - dragOffsetX, Math.min(460, width - 32), width - 32);
            preferredHeight = Math.clamp((float) click.y() - dragOffsetY, Math.min(280, height - 32), height - 32);
            positionX = Math.clamp((oldX - 8) / Math.max(1, width - preferredWidth - 16), 0, 1);
            positionY = Math.clamp((oldY - 8) / Math.max(1, height - preferredHeight - 16), 0, 1);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(Click click) {
        ColorPickerPopup.mouseReleased(click);
        if (moduleWindow != null && moduleWindow.mouseReleased(click)) {
            YachiyoC.config().save();
        }
        if (draggingWindow || resizingWindow) saveLayout();
        draggingWindow = resizingWindow = false;
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (closing || ColorPickerPopup.isOpen() || EnumDropdownPopup.open() || FontDropdownPopup.open()) return true;
        if (moduleWindow != null && moduleWindow.mouseScrolled(mouseX, mouseY, verticalAmount)) {
            return true;
        }
        if (mouseX >= sidebarX && mouseX <= sidebarX + sidebarWidth
                && mouseY >= sidebarY && mouseY <= sidebarY + sidebarHeight) {
            sidebarScroll += (float) verticalAmount * 20.0F;
            relayout();
            return true;
        }
        if (mouseX >= contentX && mouseX <= contentX + contentWidth
                && mouseY >= cardsY && mouseY <= cardsY + cardsHeight) {
            contentScroll += (float) verticalAmount * 26.0F;
            relayout();
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (ColorPickerPopup.keyPressed(input)) return true;
        DoubleSetting editingNumber = DoubleSetting.active();
        if (editingNumber != null) {
            if (input.key() == GLFW.GLFW_KEY_ESCAPE) {
                editingNumber.cancel();
            } else if (input.key() == GLFW.GLFW_KEY_ENTER || input.key() == GLFW.GLFW_KEY_KP_ENTER) {
                editingNumber.commit();
                YachiyoC.config().save();
            } else if (input.key() == GLFW.GLFW_KEY_BACKSPACE) {
                editingNumber.backspace();
            }
            return true;
        }
        StringSetting editing = StringSetting.active();
        if (editing != null) {
            if (input.key() == GLFW.GLFW_KEY_ESCAPE || input.key() == GLFW.GLFW_KEY_ENTER) {
                editing.stopEditing();
            } else if (input.key() == GLFW.GLFW_KEY_BACKSPACE) {
                editing.backspace();
            }
            return true;
        }
        if (moduleWindow != null && moduleWindow.keyPressed(input)) {
            return true;
        }
        if (search.focused() && search.keyPressed(input)) {
            return true;
        }
        if (input.key() == GLFW.GLFW_KEY_ESCAPE && moduleWindow != null) {
            moduleWindow.beginClose();
            return true;
        }
        if (input.key() == GLFW.GLFW_KEY_ESCAPE || input.key() == Keybinds.code()) {
            close();
            return true;
        }
        return false;
    }

    @Override
    public boolean charTyped(CharInput input) {
        if (ColorPickerPopup.charTyped(input)) return true;
        if (moduleWindow != null && moduleWindow.charTyped(input)) return true;
        DoubleSetting editingNumber = DoubleSetting.active();
        if (editingNumber != null) {
            editingNumber.typeChar((char) input.codepoint());
            return true;
        }
        StringSetting editing = StringSetting.active();
        if (editing != null) {
            editing.append((char) input.codepoint());
            return true;
        }
        return search.charTyped(input);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        SoundSetting.closeOpen();
        StringSetting.stopAllEditing();
        DoubleSetting.stopAllEditing();
        if (moduleWindow != null) {
            moduleWindow.cancelListening();
        }
        ColorPickerPopup.dismiss();
        EnumDropdownPopup.dismiss();
        FontDropdownPopup.dismiss();
        saveLayout();
        super.removed();
    }

    @Override
    public void close() {
        if (closing) return;
        saveLayout();
        closing = true;
        draggingWindow = resizingWindow = false;
        open.set(0, 160L, Easing.OUT_CUBIC);
        if (moduleWindow != null) moduleWindow.beginClose();
    }

    private void saveLayout() {
        YachiyoC.config().data().guiX = positionX;
        YachiyoC.config().data().guiY = positionY;
        YachiyoC.config().data().guiWidth = preferredWidth;
        YachiyoC.config().data().guiHeight = preferredHeight;
        YachiyoC.saveAll();
    }
}

