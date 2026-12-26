package dev.yachiyoc.ui.moon;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.config.ConfigData;
import dev.yachiyoc.hud.HudEditorScreen;
import dev.yachiyoc.ui.RotationPriorityScreen;
import dev.yachiyoc.ui.ItemSwitchScreen;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.ModuleCategory;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.Keybinds;
import dev.yachiyoc.module.impl.client.Config;
import dev.yachiyoc.ui.UiStyle;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.widget.*;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.*;
import static dev.yachiyoc.ui.moon.MoonArt.*;

/** Native radial view of the same registry and setting instances as the classic ClickGUI. */
public final class MoonScreen extends Screen {
    interface Action { void run(int button, float x, float y); }
    private record Hit(float x, float y, float w, float h, String hint, Action action) {
        boolean contains(float px, float py) {
            return Math.abs(px-x)<=w/2 && Math.abs(py-y)<=h/2;
        }
    }
    private final List<Hit> hits = new ArrayList<>();
    private final Map<Module, Anim> hovers = new IdentityHashMap<>();
    private final Map<Module, Anim> lights = new IdentityHashMap<>();
    private record Position(Anim x, Anim y) {
        Position(float x, float y) {
            this(new Anim(x,240,Easing.OUT_CUBIC),new Anim(y,240,Easing.OUT_CUBIC));
        }
    }
    private final Map<Setting<?>, Position> positions = new IdentityHashMap<>();
    private final Map<ModuleCategory,List<Module>> categories = new EnumMap<>(ModuleCategory.class);
    private final SearchField search = new SearchField(0,0,0,0);
    private final MoonEditor editor = new MoonEditor(this);
    private final ConfigData prefs = YachiyoC.config().data();
    private final Config audio = (Config) YachiyoC.modules().byId("config");
    private ModuleCategory category;
    private Module detail, hoveredModule;
    private List<Module> displayed;
    private final List<String> groups = new ArrayList<>();
    private int group, tone;
    private double[] arcPositions, arcStart;
    private float velocity, hotX, hotY, hotRadius, flashRadius;
    private boolean pulse;
    private boolean confirm, closing, first = true;
    private float sw, sh, cx, cy, mx, my, phase, progress, flashX, flashY;
    float scale;
    private double angle, scroll;
    private long started, frame, flashTime, lastSoft, lastScroll, closeTime;
    private String hovered = "", hint = "", description = "";

    public MoonScreen() {
        super(Text.translatable("moon.yachiyoc.moon"));
        for (var cat : ModuleCategory.values()) categories.put(cat,YachiyoC.modules().byCategory(cat));
    }

    @Override protected void init() {
        scale = Math.min(width/MoonLayout.MIN_WIDTH,height/MoonLayout.MIN_HEIGHT);
        sw=width/scale; sh=height/scale;
        if (first) { play("open"); first=false; }
        closing=false;
        rebuild();
    }

    private List<Module> favorites() {
        return prefs.moonFavorites.stream().map(YachiyoC.modules()::byId).filter(Objects::nonNull).toList();
    }

    private void rebuild() {
        displayed = !search.query().isBlank() ? YachiyoC.modules().all().stream().filter(search::matches).toList()
                : category==null ? favorites() : categories.get(category);
        started=System.nanoTime();
        positions.clear();
        hits.clear();
        hoveredModule=null;
    }

    private void select(ModuleCategory cat) {
        editor.finish();
        category=cat; detail=null; angle=0; search.clear(); search.unfocus();
        rebuild(); play("category");
    }

    private String groupOf(Setting<?> s) {
        return s==detail.bind || s==detail.trigger ? "keybinds" : s.group();
    }

    private void open(Module module) {
        editor.finish(); search.unfocus(); detail=module;
        groups.clear();
        for (var s:module.settings()) {
            String key=groupOf(s);
            if (!key.equals("keybinds") && !groups.contains(key)) groups.add(key);
        }
        if (module.toggleable()) groups.add("keybinds");
        if (groups.isEmpty()) groups.add("general");
        group=0; scroll=0;
        arcPositions=new double[groups.size()];
        for(int i=0;i<groups.size();i++)arcPositions[i]=MoonLayout.arc(i,group,groups.size());
        arcStart=arcPositions.clone();
        rebuild(); play("expand");
    }

    private void choose(int index) {
        if (index==group) return;
        editor.finish();
        arcStart=arcPositions.clone(); group=index;
        rebuild(); play("category");
    }

    private void favorite(Module m) {
        if (!prefs.moonFavorites.remove(m.id())) prefs.moonFavorites.add(m.id());
        if (category==null && detail==null) rebuild();
        play("save");
    }

    private void toggle(Module m) {
        if (!m.toggleable()) { open(m); return; }
        m.toggle();
        play(m.enabled()?"on":"off");
    }

    void play(String sound) {
        if (!audio.moonSound.get()) return;
        if (sound.equals("hover") || sound.equals("tick")) {
            long now=System.nanoTime();
            if (now-lastSoft<80_000_000) return;
            lastSoft=now;
            if (sound.equals("hover")) sound=switch (tone++%4) {
                case 0 -> "hover"; case 2 -> "hover3"; default -> "hover2";
            };
        }
        audio.playMoonSound(sound);
    }

    boolean hit(float x,float y,float w,float h,String description,Action action) {
        Hit hit=new Hit(x,y,w,h,description,action);
        hits.add(hit);
        if (!hit.contains(mx,my)) return false;
        hotX=x;hotY=y;hotRadius=Math.min(w,h)*.45F;
        hint=description;
        return true;
    }

    void describe(Text text) {
        String value=text.getString();
        if(!value.startsWith("module.yachiyoc.")&&!value.equals(Text.translatable("ui.yachiyoc.no_description").getString()))
            description=value;
    }

    private void pill(DrawContext ctx,float x,float y,float w,float h,String glyph,String title,
                      String description,boolean active,Runnable action) {
        boolean hot=hit(x,y,w,h,description,(b,px,py)->{if(b==0)action.run();});
        box(ctx,x,y,w,h,h/2,hot||active?PINK:STROKE,active?0xFF785698:hot?0xFF594571:PANEL);
        if (glyph!=null) icon(ctx,glyph,x,y,Math.min(23,h-10));
        else label(ctx,title,x,y,18,w-14,hot?PINK:WHITE);
    }

    @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {}

    @Override public void render(DrawContext ctx,int mouseX,int mouseY,float delta) {
        long now=System.nanoTime();
        float dt=Math.min(.04F,(now-frame)/1e9F); frame=now;
        boolean motion=UiStyle.animationsEnabled();
        float alpha=closing && motion ? Math.max(0,1-(now-closeTime)/180e6F) : 1;
        if (closing && (!motion || alpha<=0)) { super.close(); return; }
        boolean popup=editor.popup();
        if (motion && !prefs.moonPaused && !closing) {
            phase+=dt*.037F;
            boolean moving=detail==null && hoveredModule==null && !search.focused();
            // Ease into motion after leaving a node, braking within a pixel on hover.
            velocity+=( (moving?1:0)-velocity )*(float)(1-Math.exp(-dt*(moving?4:24)));
            if(detail==null)angle+=dt*velocity*.038;
        } else {
            velocity=0;
        }
        progress=motion?Math.clamp((now-started)/(detail==null?620e6F:420e6F),0,1):1;
        mx=popup||confirm?-1000:mouseX/scale; my=popup||confirm?-1000:mouseY/scale;
        hits.clear(); hint=""; description=""; hoveredModule=null;
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().scale(scale,scale);
        Render2D.pushOpacity(alpha);
        try {
            background(ctx);
            cx=detail==null?sw*.515F:Math.max(982,sw*.59F);
            cy=MoonLayout.centerY(sh, detail!=null || displayed.size()>13);
            navigation(ctx);
            if (detail==null) modules(ctx); else settings(ctx);
            toolbar(ctx);
            feedback(ctx,now,motion);
            if (confirm) {
                hits.clear(); mx=mouseX/scale; my=mouseY/scale;
                confirmation(ctx);
            }
        } finally {
            Render2D.popOpacity();
            ctx.getMatrices().popMatrix();
        }
        // Existing picker widgets use Minecraft's untransformed GUI coordinates.
        ColorPickerPopup.render(ctx,mouseX,mouseY);
        EnumDropdownPopup.render(ctx,mouseX,mouseY);
        FontDropdownPopup.render(ctx,mouseX,mouseY);
        SoundSetting.renderOpen(ctx,mouseX,mouseY,width,height);
    }

    private void background(DrawContext ctx) {
        boolean lake=prefs.moonLake || client.world==null;
        if (lake) {
            float w=Math.max(sw,sh*1672/941);
            image(ctx,"lake",sw/2,sh/2,w,w*941/1672);
        }
        Render2D.fill(ctx,0,0,sw+1,sh+1,lake?0x82181031:0xC71B1538);
        for (int i=0;i<26;i++) {
            float t=(phase*(1+i%3*.24F)+i*.618F)%1;
            float x=((i*.391F+1-.18F*t)%1)*sw+20*(float)Math.sin(i+t*13);
            float size=8+i%9;
            var mat=ctx.getMatrices();
            mat.pushMatrix();mat.translate(x,t*(sh+28)-14);mat.rotate(t*11+i);
            fx(ctx,PETAL,0,0,size,size*(.35F+.65F*Math.abs((float)Math.cos(i+t*17))),0xCCFFE4F6);
            mat.popMatrix();
        }
        image(ctx,"crest",81,67,72,72);
        image(ctx,"brand",216,68,180,75);
    }

    private void navigation(DrawContext ctx) {
        for (int i=-1;i<ModuleCategory.values().length;i++) {
            ModuleCategory cat=i<0?null:ModuleCategory.values()[i];
            String name=cat==null?tr("favorites"):cat.label().getString();
            float y=sh*.49F+(i-3)*57+(i<0?-14:5);
            boolean hot=hit(149,y,198,52,name,(b,x,py)->{if(b==0)select(cat);});
            boolean active=cat==category && search.query().isBlank();
            if (active||hot) box(ctx,149,y,198,52,26,active?0xFFCEA6EF:STROKE,active?0xF36B508E:PANEL);
            icon(ctx,"cat_"+(cat==null?"fav":cat.id()),80,y,23);
            label(ctx,name,148,y,20,97,WHITE);
            label(ctx,""+(cat==null?favorites().size():categories.get(cat).size()),221,y,16,30,PALE);
        }
        if (detail==null) return;
        float base=sh*.49F;
        if(groups.size()>1)image(ctx,"arc",387,base,155,520);
        for(int i=0;i<groups.size();i++){
            final int index=i;
            double a=MoonLayout.arc(i,group,groups.size()),from=arcStart[i];
            boolean wrap=Math.abs(a-from)>=1.5;
            if(!wrap)a=from+(a-from)*ease(progress);
            arcPositions[i]=a;
            if(wrap)Render2D.pushOpacity(ease(progress));
            float x=310+145*(float)Math.cos(a),y=base+253*(float)Math.sin(a);
            String name=groupName(i);
            boolean hot=hit(x,y,134,44,name,(b,px,py)->{if(b==0)choose(index);});
            boolean active=i==group;
            if(active)fx(ctx,HALO,x,y,207,94,0x9EFFB1E8);
            box(ctx,x,y,active?140:132,44,22,hot||active?PINK:STROKE,active?0xFFF3CAEA:PANEL);
            label(ctx,name,x,y,18,119,active?0xFF40264F:WHITE);
            if(wrap)Render2D.popOpacity();
        }
    }

    private String groupName(int index) {
        return Text.translatable("ui.yachiyoc.group."+groups.get(index)).getString();
    }

    private void toolbar(DrawContext ctx) {
        pill(ctx,369,66,112,44,null,tr("classic"),tr("classic"),false,()->YachiyoC.switchClickGui(false));
        pill(ctx,474,66,78,44,null,"HUD","HUD",false,()->client.setScreen(new HudEditorScreen()));
        String priorities = Text.translatable("ui.yachiyoc.rotation_priority.title").getString();
        pill(ctx,611,66,174,44,null,priorities,priorities,false,()->client.setScreen(new RotationPriorityScreen(this)));
        String items = Text.translatable("ui.yachiyoc.item_switch.title").getString();
        pill(ctx,804,66,190,44,null,items,items,false,ItemSwitchScreen::open);
        String profiles = dev.yachiyoc.config.ModuleProfiles.message("title").getString();
        pill(ctx,MoonLayout.PROFILE_X,66,MoonLayout.PROFILE_WIDTH,44,null,profiles,profiles,false,
                ()->client.setScreen(new ProfileScreen(this, false)));
        float x=sw-56;
        pill(ctx,x,62,44,44,"X",null,tr("close"),false,this::close);
        pill(ctx,x-54,62,44,44,prefs.moonPaused?"Play":"Pause",null,tr("pause"),prefs.moonPaused,()->{
            prefs.moonPaused=!prefs.moonPaused; play("tick");
        });
        pill(ctx,x-108,62,44,44,audio.moonSound.get()?"Volume2":"VolumeX",null,tr("sound"),false,()->{
            audio.moonSound.toggle(); play("on");
        });
        pill(ctx,x-162,62,44,44,prefs.moonLake?"Globe":"MoonStar",null,tr("background"),false,()->{
            prefs.moonLake=!prefs.moonLake; play("category");
        });
        if(detail==null){
            String q=search.query();
            float searchWidth = MoonLayout.searchWidth(sw);
            pill(ctx,x-197-searchWidth/2,62,searchWidth,44,null,q.isEmpty()&&!search.focused()?tr("search"):q+(search.focused()?"|":""),
                    tr("search"),search.focused(),search::focus);
        }
    }

    private static float ease(float t) { return 1-(1-t)*(1-t)*(1-t)*(1-t); }

    private interface NodePainter { void draw(int index,float x,float y); }

    private void orbit(DrawContext ctx,MoonLayout.Ring[] rings,int count,NodePainter painter) {
        int j=0;
        for(var ring:rings)for(int i=0;i<ring.count();i++,j++){
            float p=ease(Math.clamp(progress*1.25F-.25F*j/count,0,1));
            if(p<.01F)continue;
            double a=ring.angle(i,angle)-.48*(1-p);
            float r=ring.radius()*(.18F+.82F*p);
            float x=cx+r*(float)Math.sin(a),y=cy-r*(float)Math.cos(a);
            Render2D.pushOpacity(p);
            Render2D.pushScale(ctx,x,y,.4F+.6F*p);
            painter.draw(j,x,y);
            Render2D.popScale(ctx);
            Render2D.popOpacity();
        }
    }

    private void modules(DrawContext ctx) {
        int n=displayed.size();
        boolean dense=n>13;
        var rings=MoonLayout.modules(n);
        sky(ctx,cx,cy,dense?99:169,dense,phase,rings);
        orbit(ctx,rings,n,(i,x,y)->{
            Module m=displayed.get(i);
            float d=n>44?43:dense?52:88;
            String name=m.name().getString();
            boolean hot=hit(x,y+9,d+8,d+20,name,(b,px,py)->{
                if(b==1)open(m);
                else if(b==2)favorite(m);
                else if(b==0)toggle(m);
            });
            if(hot){hoveredModule=m;hotY=y;hotRadius=d*.52F;describe(m.description());}
            Anim hover=hovers.computeIfAbsent(m,k->new Anim(0,180,Easing.OUT_CUBIC));
            hover.set(hot?1:0);
            float amount=hover.value();
            d*=1+amount*.10F;
            float textureSize=d*256/144;
            float target=m.enabled()?1:0;
            Anim lit=lights.computeIfAbsent(m,k->new Anim(target,240,Easing.OUT_CUBIC));
            lit.set(target);
            float on=lit.value();
            if(on<1)image(ctx,"idle",x,y,textureSize,textureSize);
            if(on>0){
                Render2D.pushOpacity(on);
                image(ctx,"lit",x,y,textureSize,textureSize);
                Render2D.popOpacity();
            }
            if(amount>.01F){
                Render2D.pushOpacity(amount*.76F);
                image(ctx,"glow",x,y,textureSize,textureSize);
                Render2D.popOpacity();
            }
            icon(ctx,m.id(),x,y,d*.45F);
            if(on>.15F){
                float badge=(dense?17:24)*on, bx=x+.36F*d,by=y+.36F*d;
                box(ctx,bx,by,badge,badge,badge/2,PINK,0xFFA168AB);
                icon(ctx,"Check",bx,by,badge*.74F);
            }
            label(ctx,name,x,y+d/2+(dense?14:23),dense?16:21,n>44?70:dense?86:140,hot?PINK:WHITE);
        });
        String title=category==null?tr("favorites"):category.label().getString();
        if(!search.query().isBlank())title=tr("results");
        String sub=tr("enabled")+"  "+displayed.stream().filter(Module::enabled).count()+" / "+n;
        if(n==0)sub=tr(search.query().isBlank()?"empty":"none");
        if(hoveredModule!=null){
            title=hoveredModule.name().getString();
            sub=tr(!hoveredModule.toggleable()?"settings":hoveredModule.enabled()?"enabled":"disabled");
        }
        float crestY=cy-(dense?34:49),size=dense?66:138;
        fx(ctx,HALO,cx,crestY,size*1.65F,size*1.65F,0x79CF9BFF);
        image(ctx,"crest",cx,crestY,size,size);
        label(ctx,title,cx,cy+(dense?17:57),dense?22:34,dense?163:266,WHITE);
        label(ctx,sub,cx,cy+(dense?49:103),18,dense?148:242,PINK);
    }

    private void settings(DrawContext ctx) {
        String key=groups.get(group);
        List<Setting<?>> visible=detail.settings().stream()
                .filter(s->groupOf(s).equals(key)&&s.isVisible()).toList();
        boolean axes=detail.id().equals("hand_view") && key.startsWith("hand_view_")
                && visible.size()==9 && visible.stream().allMatch(s->s instanceof DoubleSetting);
        int n=axes?3:visible.size();
        var rings=MoonLayout.settings(n);
        boolean tiny=n>22;
        sky(ctx,cx,cy,tiny?91:n>10?109:143,true,phase,rings);
        orbit(ctx,rings,n,(i,x,y)->{
            if(axes) editor.axes(ctx,detail,visible.subList(i*3,i*3+3),i,x,y);
            else {
                Setting<?> setting=visible.get(i);
                // Conditional settings may appear/disappear while this group is open.
                // Ease surviving tiles from their last positions, without replaying the opening.
                if(progress>=1){
                    Position pos=positions.computeIfAbsent(setting,k->new Position(x,y));
                    pos.x.set(x);pos.y.set(y);
                    editor.tile(ctx,detail,setting,n,pos.x.value(),pos.y.value());
                }else editor.tile(ctx,detail,setting,n,x,y);
            }
        });
        float y=cy-(tiny?48:n>10?58:75);
        if(detail instanceof dev.yachiyoc.module.impl.render.HudEffects.Crosshair preview){
            ctx.getMatrices().pushMatrix();
            ctx.getMatrices().translate(cx,y);
            ctx.getMatrices().scale(1.45F,1.45F);
            preview.drawPreview(ctx,Math.abs(mx-cx)<40&&Math.abs(my-y)<38);
            ctx.getMatrices().popMatrix();
        }else icon(ctx,detail.id(),cx,y,tiny?29:n>10?39:50);
        label(ctx,detail.name().getString(),cx,cy-12,tiny?20:24,tiny?153:187,WHITE);
        float gap=tiny?53:66;
        pill(ctx,cx-gap,cy+23,32,32,"Star",null,tr("favorite"),prefs.moonFavorites.contains(detail.id()),()->favorite(detail));
        if(detail.toggleable())pill(ctx,cx,cy+23,tiny?65:84,32,null,tr(detail.enabled()?"enabled":"disabled"),
                tr("toggle"),detail.enabled(),()->toggle(detail));
        pill(ctx,cx+gap,cy+23,32,32,"RotateCcw",null,tr("reset"),false,()->{confirm=true;hits.clear();});
        label(ctx,groupName(group)+" · "+visible.size(),cx,cy+(tiny?53:68),17,tiny?130:157,PINK);
        if(visible.isEmpty())label(ctx,tr("conditional"),cx,cy+214,20,360,PALE);
    }

    private void feedback(DrawContext ctx,long now,boolean motion) {
        if(!hint.equals(hovered)){
            hovered=hint;
            if(!hint.isEmpty()&&progress>.85F&&!editor.busy()&&(!pulse||now-flashTime>320_000_000L)){
                play("hover");flashX=hotX;flashY=hotY;flashTime=now;flashRadius=hotRadius;pulse=false;
            }
        }
        float t=(now-flashTime)/680e6F;
        if(motion&&t<1){
            Render2D.pushOpacity(1-t);
            int count=pulse?11:7;
            float distance=ease(t);
            if(pulse){
                float d=(flashRadius+distance*40)*2.2F;
                fx(ctx,RIPPLE,flashX,flashY,d,d,0xB2FFC8ED);
            }
            for(int i=0;i<count;i++){
                double a=i*Math.TAU/count + .12*Math.sin(i*4.1)+distance*.24;
                float r=flashRadius+distance*(18+i*17%42);
                float size=(12+i*7%15)*(1-.5F*t);
                fx(ctx,STAR,flashX+r*(float)Math.sin(a),flashY+r*(float)Math.cos(a),
                        size,size,i%2==0?PINK:WHITE);
            }
            Render2D.popOpacity();
        }
        String message=editor.listening()?tr("listen"):!hint.isEmpty()&&hoveredModule==null?hint
                :tr(detail==null?"modules":"params");
        if(!editor.busy()&&!description.isBlank()&&now-flashTime>900_000_000L)
            message=description;
        float textWidth=dev.yachiyoc.ui.render.Text2D.width(Text.literal(message))*18F/dev.yachiyoc.ui.render.Text2D.height();
        float fw=Math.min(sw-80,Math.max(530,textWidth+60));
        box(ctx,sw/2,sh-32,fw,43,21,STROKE,PANEL);
        label(ctx,message,sw/2,sh-32,18,fw-32,PALE);
        hit(sw/2,sh-32,fw,43,"",(b,x,y)->{if(b==0)back();});
    }

    private void confirmation(DrawContext ctx) {
        Render2D.fill(ctx,0,0,sw,sh,0x88100D24);
        box(ctx,cx,cy,490,160,28,STROKE,PANEL);
        label(ctx,Text.translatable("module.yachiyoc.reset_confirm",detail.name()).getString(),cx,cy-33,20,445,WHITE);
        pill(ctx,cx-80,cy+30,123,43,null,Text.translatable("module.yachiyoc.cancel").getString(),"",false,this::back);
        pill(ctx,cx+80,cy+30,123,43,null,Text.translatable("module.yachiyoc.confirm").getString(),"",true,()->{
            for(var s:detail.settings()){s.reset();detail.setBind(s,-1);}
            confirm=false;rebuild();play("save");YachiyoC.saveAll();
        });
    }

    @Override public boolean mouseClicked(Click click,boolean doubled) {
        if(closing)return true;
        int code=Keybinds.mouseCode(click.button());
        if(code>0){
            if(editor.acceptBinding(code))return true;
            if(code==Keybinds.code()){close();return true;}
        }
        if(editor.popupClick(click))return true;
        float x=(float)click.x()/scale,y=(float)click.y()/scale;
        editor.finish();search.unfocus();
        for(int i=hits.size()-1;i>=0;i--){
            Hit target=hits.get(i);
            if(target.contains(x,y)){
                flashX=target.x();flashY=target.y();flashRadius=Math.min(target.w(),target.h())*.44F;
                flashTime=System.nanoTime();pulse=true;
                target.action().run(click.button(),x,y);
                return true;
            }
        }
        if(confirm||click.button()==1&&detail!=null)back();
        return true;
    }

    @Override public boolean mouseDragged(Click click,double dx,double dy){
        return ColorPickerPopup.mouseDragged(click)||editor.drag((float)click.x()/scale);
    }

    @Override public boolean mouseReleased(Click click){
        if(ColorPickerPopup.mouseReleased(click))return true;
        editor.release();return true;
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        if(closing||confirm||detail==null||groups.size()<2||editor.busy()||vertical==0)return true;
        long now=System.nanoTime();
        if(now-lastScroll>200_000_000||Math.signum(vertical)!=Math.signum(scroll))scroll=0;
        scroll+=vertical;lastScroll=now;
        if(Math.abs(scroll)>=.6){
            choose(Math.floorMod(group-(int)Math.signum(scroll),groups.size()));scroll=0;
        }
        return true;
    }

    @Override public boolean keyPressed(KeyInput input){
        if(closing||editor.key(input))return true;
        int k=input.key();
        if(k==GLFW.GLFW_KEY_ESCAPE){back();return true;}
        if(confirm)return true;
        if(search.focused()){
            if(k==GLFW.GLFW_KEY_ENTER&&!displayed.isEmpty()){open(displayed.getFirst());return true;}
            if(search.keyPressed(input))rebuild();
            return true;
        }
        if(k==Keybinds.code()){close();return true;}
        if(k==GLFW.GLFW_KEY_SLASH&&detail==null){search.focus();return true;}
        return false;
    }

    @Override public boolean charTyped(CharInput input){
        if(editor.character(input))return true;
        if(input.codepoint()=='/'&&search.focused())return true;
        if(search.charTyped(input)){rebuild();return true;}
        return false;
    }

    private void back(){
        if(confirm)confirm=false;
        else if(detail!=null){editor.finish();detail=null;YachiyoC.saveAll();}
        else if(search.focused()||!search.query().isEmpty()){search.clear();search.unfocus();}
        else {close();return;}
        rebuild();play("back");
    }

    @Override public boolean shouldPause(){return false;}

    @Override public void close(){
        if(closing)return;
        editor.finish();closing=true;closeTime=System.nanoTime();play("close");
    }

    @Override public void removed(){
        editor.finish();YachiyoC.saveAll();super.removed();
    }
}
