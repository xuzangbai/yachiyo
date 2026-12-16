package dev.yachiyoc.ui;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.impl.tools.elytra.ShipStock;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.module.setting.StringSetting;
import dev.yachiyoc.platform.RegistryCatalog;
import dev.yachiyoc.platform.RegistryCatalog.Entry;
import dev.yachiyoc.platform.RegistryKind;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;

import java.util.*;
import java.util.function.Predicate;

/** A draft stays local across page switches and resizes. Only Save affects the expedition. */
public final class ShipStockScreen extends Screen {
    private enum Page { SUPPLIES, BLOCKS, CHESTS, BOXES }
    private static final Page[] PAGES = Page.values();
    private static final int ITEM_HEIGHT = 21;
    private final ShipStock live, draft = new ShipStock();
    private final Screen parent;
    private final Anim tab = new Anim(0);
    private final Text[] tabs = {tr("supplies"),tr("blocks"),tr("chests"),tr("boxes")};
    private final ItemStack[] icons = {Items.FIREWORK_ROCKET.getDefaultStack(),Items.GOLDEN_CARROT.getDefaultStack(),
            Items.TOTEM_OF_UNDYING.getDefaultStack(),Items.EXPERIENCE_BOTTLE.getDefaultStack(),Items.ELYTRA.getDefaultStack(),
            Items.LIGHT_BLUE_SHULKER_BOX.getDefaultStack(),Items.PURPLE_SHULKER_BOX.getDefaultStack(),
            Items.PINK_SHULKER_BOX.getDefaultStack(),Items.DIAMOND.getDefaultStack(),Items.DRAGON_HEAD.getDefaultStack(),
            Items.CHEST.getDefaultStack(),Items.END_STONE.getDefaultStack(),Items.SHULKER_BOX.getDefaultStack()};
    private final DoubleSetting[] supplies = {draft.minRocket,draft.minFood,draft.minTotem,draft.minXp,draft.minDur};
    private final DoubleSetting[] amounts = {draft.takeRocket,draft.takeFood,draft.takeTotem,draft.takeXp};
    private final StringSetting[] names = {draft.supplyName,draft.cargoName,draft.miscName};
    private final Text[] supplyTitles = {tr("rockets"),tr("food"),tr("totems"),tr("xp"),tr("durability")};
    private final Text[] boxTitles = {tr("supply_box"),tr("cargo_box"),tr("misc_box")};
    private final Text[] boxContents = {tr("supply_contents"),tr("cargo_contents"),tr("misc_contents")};
    private final TextFieldWidget[] fields = new TextFieldWidget[9];
    private final List<Entry> available = new ArrayList<>(), selected = new ArrayList<>();
    private List<Entry> catalog;
    private final int[] scroll = new int[2];
    private String query = "";
    private Page page = Page.SUPPLIES;
    private int left, right, top, bottom, body, row, col, listTop, visibleRows, mx, my;
    private int dragging = -1;
    private Text hint;

    public static void open(ShipStock stock) {
        var client = MinecraftClient.getInstance();
        client.setScreen(new ShipStockScreen(client.currentScreen,stock));
    }

    private ShipStockScreen(Screen parent,ShipStock live) {
        super(tr("title"));
        this.parent = parent;
        this.live = live;
        draft.copyFrom(live);
    }

    private static Text tr(String key,Object... args) {
        return Text.translatable("ui.yachiyoc.stock."+key,args);
    }

    @Override protected void init() {
        int w = Math.min(width-12,554), h = Math.min(height-12,350);
        left = (width-w)/2+12;
        right = left+w-24;
        top = (height-h)/2;
        bottom = top+h;
        body = top+(page == Page.SUPPLIES ? 73 : 61);
        row = (bottom-body-33)/(page == Page.BOXES ? 6 : 5);
        col = (right-left-8)/2;
        listTop = body+(page == Page.BLOCKS ? 77 : 50);
        visibleRows = Math.max(1,(bottom-36-listTop)/ITEM_HEIGHT);
        Arrays.fill(fields,null);
        switch (page) {
            case SUPPLIES -> {
                for (int i=0;i<5;i++) number(i,supplies[i],minimumEnd(),center(i));
                for (int i=0;i<4;i++) number(i+5,amounts[i],right,center(i));
            }
            case BOXES -> {
                for (int i=0;i<3;i++) {
                    var name = names[i];
                    var field = field(i,right-col+6,col-12,center(i),name.label());
                    field.setMaxLength(256);
                    field.setText(name.get());
                    field.setChangedListener(name::set);
                }
                number(3,draft.threshold,right,center(3));
            }
            case CHESTS, BLOCKS -> {
                if (page == Page.BLOCKS) {
                    number(1,draft.minBlocks,left+col,body+11);
                    number(2,draft.mineBlocks,right,body+11);
                }
                if (catalog == null) {
                    var common = page == Page.BLOCKS ? List.of(Items.END_STONE,Items.COBBLESTONE,Items.NETHERRACK,
                            Items.DIRT,Items.STONE,Items.PURPUR_BLOCK,Items.PURPUR_PILLAR)
                            : List.of(Items.DIAMOND,Items.EMERALD,Items.GOLD_INGOT,Items.IRON_INGOT,
                            Items.SPIRE_ARMOR_TRIM_SMITHING_TEMPLATE,Items.BEETROOT_SEEDS);
                    catalog = RegistryCatalog.entries(RegistryKind.ITEM).stream().filter(e -> page == Page.BLOCKS
                                    ? ShipStock.supportCandidate(e.stack()) : ShipStock.selectable(e.stack()))
                            .sorted(Comparator.comparingInt(e -> {
                                int index = common.indexOf(e.stack().getItem());
                                return index < 0 ? common.size() : index;
                            })).toList();
                }
                var search = field(0,right-col+3,col-22,listTop-38,tr("search"));
                search.setMaxLength(128);
                search.setText(query);
                search.setChangedListener(value -> { query = value; scroll[0] = 0; filter(); });
                filter();
                setInitialFocus(search);
            }
        }
    }

    private int center(int i) { return body+i*row+(row-3)/2; }
    private int tabWidth() { return (right-left)/PAGES.length; }
    private int minimumEnd() { return page == Page.SUPPLIES ? right-94 : right; }
    private int trackX() { return left+Math.min(180,(right-left)*40/100); }
    private int trackWidth() { return minimumEnd()-103-trackX(); }
    private RegistryListSetting selection() { return page == Page.BLOCKS ? draft.blocks : draft.loot; }

    private TextFieldWidget field(int i,int x,int w,int y,Text title) {
        var f = addDrawableChild(new TextFieldWidget(textRenderer,x+4,y-4,w-8,10,title));
        f.setDrawsBackground(false);
        f.setEditableColor(Theme.TEXT);
        f.setTextShadow(false);
        fields[i] = f;
        return f;
    }

    private void number(int i,DoubleSetting setting,int end,int cy) {
        var field = field(i,end-69,38,cy,setting.label());
        field.setMaxLength(3);
        field.setCentered(true);
        field.setTextPredicate(s -> s.chars().allMatch(c -> c >= '0' && c <= '9'));
        field.setText(setting.displayValue());
        field.setChangedListener(s -> {
            if (!s.isEmpty()) setting.set(Double.parseDouble(s));
        });
    }

    private DoubleSetting numeric(int i) {
        if (page == Page.SUPPLIES) return i < 5 ? supplies[i] : amounts[i-5];
        if (page == Page.BLOCKS) return i == 1 ? draft.minBlocks : i == 2 ? draft.mineBlocks : null;
        return page == Page.BOXES && i == 3 ? draft.threshold : null;
    }

    private void normalize() {
        for (int i=0;i<fields.length;i++) {
            var value = numeric(i);
            if (value != null) fields[i].setText(value.displayValue());
        }
    }

    private void filter() {
        available.clear();
        selected.clear();
        String needle = query.strip().toLowerCase(Locale.ROOT);
        var ids = new HashSet<>(selection().selected());
        for (var e : catalog) {
            if (ids.contains(e.id())) selected.add(e);
            else if (needle.isEmpty() || e.id().contains(needle) || e.name().toLowerCase(Locale.ROOT).contains(needle))
                available.add(e);
        }
        scroll[0] = Math.clamp(scroll[0],0,Math.max(0,available.size()-visibleRows));
        scroll[1] = Math.clamp(scroll[1],0,Math.max(0,selected.size()-visibleRows));
    }

    @Override public void renderBackground(DrawContext ctx,int mouseX,int mouseY,float delta) {
        Render2D.background(ctx,width,height,1);
    }

    @Override public void render(DrawContext ctx,int mouseX,int mouseY,float delta) {
        mx = mouseX; my = mouseY;
        int w = right-left;
        Render2D.elevation(ctx,left-12,top,w+24,bottom-top,16,Theme.SHADOW);
        Render2D.floatingSurface(ctx,left-12,top,w+24,bottom-top,16,Theme.WINDOW_BORDER,Theme.WINDOW,mx,my);
        Render2D.item(ctx,icons[4],left+2,top+7);
        Text2D.draw(ctx,title,left+24,top+11,Theme.TEXT,false);
        button(ctx,right-76,top+6,76,tr("defaults"),false);
        Render2D.roundedRect(ctx,left,top+30,w,23,9,Theme.SIDEBAR);
        Render2D.roundedBox(ctx,left+tabWidth()*tab.value()+2,top+32,tabWidth()-4,19,7,Theme.CARD_BORDER,Theme.CARD);
        for (int i=0;i<PAGES.length;i++) {
            int x = left+i*tabWidth();
            int tint = i == page.ordinal() ? Theme.ACCENT : over(x,top+30,tabWidth(),23) ? Theme.TEXT : Theme.TEXT_DIM;
            Text2D.drawCentered(ctx,tabs[i],x+tabWidth()/2f,top+37,tint,false);
        }
        hint = switch (page) {
            case SUPPLIES -> tr("supply_hint");
            case BLOCKS -> tr(draft.miningEnabled() ? "block_hint" : "block_off");
            case CHESTS -> tr(draft.chests.get() ? "loot_hint" : "loot_off");
            case BOXES -> tr("box_hint");
        };
        switch (page) {
            case SUPPLIES -> {
                Text2D.drawCentered(ctx,tr("minimum"),minimumEnd()-50,body-14,Theme.TEXT_DIM,false);
                Text2D.drawCentered(ctx,tr("amount"),right-50,body-14,Theme.ACCENT,false);
                for (int i=0;i<5;i++) drawNumber(ctx,i,supplies[i],icons[i],supplyTitles[i]);
            }
            case BOXES -> drawBoxes(ctx);
            case CHESTS, BLOCKS -> drawCatalog(ctx);
        }
        boolean invalid = page == Page.BOXES && !draft.validNames();
        if (invalid) hint = tr("invalid");
        Text2D.draw(ctx,Text2D.trim(hint,w-126),left+2,bottom-21,invalid ? Theme.DANGER : Theme.TEXT_DIM,false);
        button(ctx,right-116,bottom-27,52,Text.translatable("gui.cancel"),false);
        button(ctx,right-58,bottom-27,58,tr("save"),true);
        for (var f : fields) {
            if (f == null) continue;
            int x = f.getX()-4, y = f.getY()-5, fw = f.getWidth()+8;
            Render2D.roundedBox(ctx,x,y,fw,18,6,f.isFocused() ? Theme.ACCENT : Theme.SEARCH_BORDER,
                    f.isFocused() ? Theme.SEARCH_FILL_FOCUS : Theme.FIELD);
            if ((page == Page.CHESTS || page == Page.BLOCKS) && f == fields[0] && query.isEmpty())
                Text2D.draw(ctx,Text2D.trim(tr("search"),fw-14),x+7,y+5,Theme.TEXT_MUTED,false);
        }
        super.render(ctx,mouseX,mouseY,delta);
    }

    private void button(DrawContext ctx,int x,int y,int w,Text label,boolean primary) {
        boolean hover = over(x,y,w,19);
        int fill = primary ? (hover ? Render2D.mix(Theme.ACCENT,Theme.TEXT,0.18f) : Theme.ACCENT)
                : (hover ? Theme.CARD_HOVER : Theme.PRIMARY_CONTAINER);
        Render2D.roundedRect(ctx,x,y,w,19,7,fill);
        Text2D.drawCentered(ctx,Text2D.trim(label,w-6),x+w/2f,y+5,primary ? Theme.KNOB : Theme.TEXT,false);
    }

    private void card(DrawContext ctx,int i,ItemStack icon,Text title,Text detail,int maxWidth,boolean low) {
        int cy = center(i);
        boolean hot = over(left,body+i*row,right-left,row-3);
        Render2D.roundedBox(ctx,left,body+i*row,right-left,row-3,9,
                hot ? Theme.CARD_BORDER_HOVER : Theme.CARD_BORDER,hot ? Theme.SURFACE_HIGH : Theme.CARD);
        if (row > 31) Render2D.roundedRect(ctx,left+5,cy-12,24,24,8,Theme.SURFACE_LOW);
        Render2D.item(ctx,icon,left+9,cy-8);
        boolean two = row >= 36 && detail != null;
        Text2D.draw(ctx,Text2D.trim(title,maxWidth),left+35,cy-(two ? 11 : 4),Theme.TEXT,false);
        if (two) Text2D.draw(ctx,Text2D.trim(detail,maxWidth),left+35,cy+2,low ? Theme.DANGER : Theme.TEXT_DIM,false);
    }

    private void drawNumber(DrawContext ctx,int i,DoubleSetting setting,ItemStack icon,Text title) {
        int cy = center(i);
        Text detail = null;
        boolean low = false;
        if (page == Page.SUPPLIES && client.player != null) {
            int count = carried(i == 1 ? ShipStock::food : s -> s.isOf(icon.getItem()));
            if (i == 4) {
                var wing = client.player.getEquippedStack(EquipmentSlot.CHEST);
                count = wing.isOf(Items.ELYTRA) ? 100*(wing.getMaxDamage()-wing.getDamage())/Math.max(1,wing.getMaxDamage()) : 0;
            }
            detail = tr(i == 4 ? "wearing" : "carried",count);
            low = count < setting.get();
        } else if (page == Page.BOXES) detail = tr("per_item");
        int x = trackX(), w = trackWidth();
        card(ctx,i,icon,title,detail,(w >= 24 ? x : minimumEnd()-92)-left-41,low);
        if (over(left,body+i*row,right-left,row)) {
            if (setting == draft.threshold) hint = tr("batch_hint");
            else hint = i < 4 && mx > minimumEnd() ? amounts[i].label() : setting.label();
        }
        if (w >= 24) {
            float end = x + w*(float)setting.ratio();
            Render2D.roundedRect(ctx,x,cy-2,w,4,2,Theme.TRACK_OFF);
            Render2D.roundedRect(ctx,x,cy-2,end-x,4,2,Theme.TRACK_ON);
            Render2D.roundedBox(ctx,end-4,cy-4,8,8,4,Theme.ACCENT,Theme.KNOB);
        }
        drawStepper(ctx,minimumEnd(),cy);
        if (page == Page.SUPPLIES) {
            if (i < 4) drawStepper(ctx,right,cy);
            else Text2D.drawCentered(ctx,tr("repair"),right-50,cy-4,Theme.TEXT_DIM,false);
        }
    }

    private void drawStepper(DrawContext ctx,int end,int cy) {
        button(ctx,end-92,cy-9,19,Text.literal("−"),false);
        button(ctx,end-27,cy-9,19,Text.literal("+"),false);
    }

    private int carried(Predicate<ItemStack> test) {
        if (client.player == null) return 0;
        int total = 0;
        for (int i=0;i<36;i++) {
            var stack = client.player.getInventory().getStack(i);
            if (test.test(stack)) total += stack.getCount();
        }
        var off = client.player.getOffHandStack();
        return total + (page != Page.BLOCKS && test.test(off) ? off.getCount() : 0);
    }

    private void drawBoxes(DrawContext ctx) {
        for (int i=0;i<3;i++) {
            card(ctx,i,icons[5+i],boxTitles[i],boxContents[i],col-41,false);
            if (over(left,body+i*row,right-left,row)) hint = names[i].label();
        }
        drawNumber(ctx,3,draft.threshold,icons[8],tr("batch"));
        int cy = center(4);
        Text progress = draft.heads.get() && client.player != null
                ? tr("progress",carried(s -> s.isOf(Items.DRAGON_HEAD)),draft.batch(icons[9])) : tr("head_hint");
        card(ctx,4,icons[9],tr("head"),progress,col-68,false);
        toggle(ctx,left+col-27,cy,draft.heads.get());
        if (draft.heads.get()) {
            button(ctx,right-col+6,cy-9,col-12,Text.literal(draft.headRoute.displayValue()),false);
            if (over(right-col,cy-11,col,22)) hint = draft.headRoute.label();
        } else Text2D.drawCentered(ctx,tr("off"),right-col/2f,cy-4,Theme.TEXT_MUTED,false);
        Text detail = live.verifyContents.description();
        card(ctx,5,icons[12],draft.verifyContents.label(),detail,right-left-80,false);
        toggle(ctx,right-35,center(5),draft.verifyContents.get());
        if (over(left,body+5*row,right-left,row-3)) hint = detail;
    }

    private void toggle(DrawContext ctx,int x,int cy,boolean on) {
        Render2D.roundedRect(ctx,x,cy-6,25,13,6.5f,on ? Theme.ACCENT : Theme.TRACK_OFF);
        Render2D.roundedRect(ctx,x+(on ? 14 : 2),cy-4,9,9,4.5f,Theme.KNOB);
    }

    private void drawCatalog(DrawContext ctx) {
        if (page == Page.BLOCKS) {
            for (int side=0;side<2;side++) {
                int x = side == 0 ? left : right-col;
                Render2D.roundedBox(ctx,x,body,col,23,8,Theme.CARD_BORDER,Theme.CARD);
                Text2D.draw(ctx,Text2D.trim(tr(side == 0 ? "minimum" : "mine"),col-102),x+7,body+7,Theme.TEXT,false);
                drawStepper(ctx,x+col,body+11);
                if (over(x,body,col,23)) hint = numeric(side+1).label();
            }
            int count = carried(draft::supports);
            Render2D.item(ctx,icons[11],left+5,listTop-46);
            Text2D.draw(ctx,Text2D.trim(tr(draft.miningEnabled() ? "block_total" : "mine_off",count),col-31),left+26,listTop-42,
                    draft.miningEnabled() && count < draft.minBlocks.get() ? Theme.DANGER : Theme.TEXT_DIM,false);
        } else {
            Render2D.item(ctx,icons[10],left+5,body+4);
            Text2D.draw(ctx,Text2D.trim(tr("collect"),col-60),left+26,body+8,Theme.TEXT,false);
            toggle(ctx,left+col-27,body+12,draft.chests.get());
        }
        if (!query.isEmpty()) button(ctx,right-17,listTop-47,17,Text.literal("×"),false);
        drawColumn(ctx,0,left,available);
        drawColumn(ctx,1,right-col,selected);
    }

    private void drawColumn(DrawContext ctx,int side,int x,List<Entry> entries) {
        boolean picking = side == 0;
        Render2D.roundedBox(ctx,x,listTop-22,col,bottom-listTop-11,10,Theme.CARD_BORDER,Theme.CARD);
        Text heading = tr(picking ? "available" : "selected",entries.size());
        Text2D.draw(ctx,Text2D.trim(heading,col-16),x+9,listTop-14,picking ? Theme.TEXT_DIM : Theme.ACCENT,false);
        if (entries.isEmpty()) {
            Text2D.drawCentered(ctx,Text2D.trim(tr(picking ? "none" : "empty"),col-12),
                    x+col/2f,listTop+12,Theme.TEXT_MUTED,false);
            return;
        }
        for (int i=0; i<visibleRows && scroll[side]+i<entries.size(); i++) {
            var entry = entries.get(scroll[side]+i);
            int y = listTop+i*ITEM_HEIGHT;
            boolean hover = over(x,y,col,ITEM_HEIGHT);
            if (hover) {
                Render2D.roundedRect(ctx,x+4,y,col-8,ITEM_HEIGHT-1,6,picking ? Theme.CARD_ACTIVE : Theme.CARD_HOVER);
                hint = Text.literal(entry.id());
            }
            Render2D.item(ctx,entry.stack(),x+8,y+2);
            int extra = !picking && col >= 170 ? 53 : 0;
            Text2D.draw(ctx,Text2D.trim(Text.literal(entry.name()),col-53-extra),x+29,y+6,Theme.TEXT,false);
            if (extra != 0) {
                Item item = entry.stack().getItem();
                int total = carried(s -> s.isOf(item));
                Text count = page == Page.BLOCKS ? Text.literal(Integer.toString(total)) : tr("progress",total,draft.batch(entry.stack()));
                Text2D.drawRight(ctx,count,x+col-26,y+6,Theme.TEXT_DIM,false);
            }
            Text2D.drawCentered(ctx,Text.literal(picking ? "+" : "−"),x+col-14,y+6,picking ? Theme.ACCENT : Theme.DANGER,false);
        }
        if (entries.size() > visibleRows) {
            int h = visibleRows*ITEM_HEIGHT;
            float thumb = Math.max(9f,(float)h*visibleRows/entries.size());
            float y = listTop+(h-thumb)*scroll[side]/(entries.size()-visibleRows);
            Render2D.roundedRect(ctx,x+col-4,y,2,thumb,1,Theme.TRACK_ON);
        }
    }

    private boolean over(int x,int y,int w,int h) {
        return mx >= x && my >= y && mx < x+w && my < y+h;
    }

    private void go(Page next) {
        dragging = -1;
        if (page != next) {
            query = ""; scroll[0] = scroll[1] = 0;
            catalog = null;
        }
        page = next;
        tab.set(next.ordinal());
        clearAndInit();
    }

    private void resetPage() {
        switch (page) {
            case SUPPLIES -> {
                for (var s : supplies) s.reset();
                for (var s : amounts) s.reset();
            }
            case BLOCKS -> {
                draft.minBlocks.reset(); draft.mineBlocks.reset(); draft.blocks.reset();
                query = ""; scroll[0] = scroll[1] = 0;
            }
            case CHESTS -> {
                draft.loot.reset(); draft.chests.reset();
                query = ""; scroll[0] = scroll[1] = 0;
            }
            case BOXES -> {
                for (var s : names) s.reset();
                draft.threshold.reset(); draft.heads.reset(); draft.headRoute.reset();
                draft.verifyContents.reset();
            }
        }
        go(page);
    }

    private void save() {
        for (var s : names) s.set(s.get().strip());
        if (!draft.validNames()) { go(Page.BOXES); return; }
        live.copyFrom(draft);
        YachiyoC.saveAll();
        close();
    }

    @Override public boolean mouseClicked(Click click,boolean doubled) {
        if (click.button() != 0) return super.mouseClicked(click,doubled);
        mx = (int)click.x(); my = (int)click.y();
        for (int i=0;i<fields.length;i++) {
            var f = fields[i];
            if (f == null || !over(f.getX()-4,f.getY()-5,f.getWidth()+8,18)) continue;
            boolean select = !f.isFocused() && numeric(i) != null;
            setFocused(f);
            f.mouseClicked(click,doubled);
            if (select) { f.setCursorToStart(false); f.setCursorToEnd(true); }
            return true;
        }
        setFocused(null);
        normalize();
        if (over(right-76,top+6,76,19)) { resetPage(); return true; }
        if (over(right-116,bottom-27,52,19)) { close(); return true; }
        if (over(right-58,bottom-27,58,19)) { save(); return true; }
        if (over(left,top+30,right-left,23)) {
            go(PAGES[Math.min(PAGES.length-1,(mx-left)/tabWidth())]);
            return true;
        }
        for (int i=0;i<fields.length;i++) {
            var setting = numeric(i);
            if (setting == null) continue;
            int end = fields[i].getX()+65, y = fields[i].getY()-5;
            if (over(end-92,y,19,19)) setting.set(setting.get()-1);
            else if (over(end-27,y,19,19)) setting.set(setting.get()+1);
            else continue;
            normalize();
            return true;
        }
        if (page == Page.CHESTS || page == Page.BLOCKS) return clickCatalog();
        if (page == Page.BOXES && over(left,body+5*row,right-left,row-3)) {
            draft.verifyContents.toggle();
            return true;
        }
        for (int i=0;i<5;i++) {
            int cy = center(i);
            if (!over(left,cy-10,right-left,21)) continue;
            var setting = numeric(i);
            if (setting != null) {
                if (trackWidth() >= 24 && over(trackX()-4,cy-10,trackWidth()+8,21)) { dragging = i; drag(mx); }
            } else if (i == 4) {
                if (mx <= left+col) draft.heads.toggle();
                else if (draft.heads.get()) draft.headRoute.cycle();
            }
            return true;
        }
        return false;
    }

    private boolean clickCatalog() {
        if (page == Page.CHESTS && over(left,body,col,24)) { draft.chests.toggle(); return true; }
        if (over(right-17,listTop-47,17,19)) { fields[0].setText(""); setFocused(fields[0]); return true; }
        for (int side=0;side<2;side++) {
            if (!over(side == 0 ? left : right-col,listTop,col,visibleRows*ITEM_HEIGHT)) continue;
            int index = scroll[side]+(my-listTop)/ITEM_HEIGHT;
            var entries = side == 0 ? available : selected;
            if (index < entries.size()) {
                var entry = entries.get(index);
                selection().toggle(entry.id());
                filter();
                if (side == 0) {
                    int added = selected.indexOf(entry);
                    if (added < scroll[1] || added >= scroll[1]+visibleRows) scroll[1] = Math.max(0,added-visibleRows+1);
                }
            }
            return true;
        }
        return false;
    }

    private void drag(double x) {
        var setting = numeric(dragging);
        setting.setFromRatio((x-trackX())/trackWidth());
        fields[dragging].setText(setting.displayValue());
    }

    @Override public boolean mouseDragged(Click click,double dx,double dy) {
        if (dragging >= 0) { drag(click.x()); return true; }
        return super.mouseDragged(click,dx,dy);
    }

    @Override public boolean mouseReleased(Click click) {
        if (dragging >= 0) { dragging = -1; return true; }
        return super.mouseReleased(click);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        if ((page != Page.CHESTS && page != Page.BLOCKS) || y < listTop || y >= bottom-33 || x < left || x >= right) return false;
        int side = x < left+col ? 0 : 1;
        int size = side == 0 ? available.size() : selected.size();
        scroll[side] = Math.clamp(scroll[side]-(int)Math.signum(vertical)*3,0,Math.max(0,size-visibleRows));
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        if (input.isEnter()) { normalize(); setFocused(null); return true; }
        if (input.isEscape() && getFocused() != null) { normalize(); setFocused(null); return true; }
        return super.keyPressed(input);
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
