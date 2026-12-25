package dev.yachiyoc.ui.moon;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.module.setting.*;
import dev.yachiyoc.platform.Keybinds;
import dev.yachiyoc.ui.RegistrySelectionScreen;
import dev.yachiyoc.ui.anim.Anim;
import dev.yachiyoc.ui.anim.Easing;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.widget.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static dev.yachiyoc.ui.moon.MoonArt.*;

/** Hit coordinates are in design units. Only existing Minecraft popups need scaled GUI units. */
final class MoonEditor {
    private final MoonScreen screen;
    private final Map<Setting<?>,Anim> switches=new IdentityHashMap<>();
    private final Map<Setting<?>,Anim> highlights=new IdentityHashMap<>();
    private DoubleSetting dragging;
    private float dragStart, dragWidth;
    private Module bindingOwner;
    private Setting<?> binding;
    private boolean replaceNumber;

    MoonEditor(MoonScreen screen){this.screen=screen;}

    private String title(Setting<?> s){
        String title=s.label().getString();
        return title.startsWith("setting.yachiyoc.")?s.id():title;
    }

    void tile(DrawContext ctx,Module m,Setting<?> s,int n,float x,float y){
        float w=n>22?108:n>10?142:n>8?166:182;
        float h=n>22?94:n>10?106:112;
        String name=title(s);
        int code=m.bindOf(s);
        String shortcut=binding==s?"...":code>0?Keybinds.input(code).getLocalizedText().getString():"";
        String hint=shortcut.isEmpty()?name:name+" ["+shortcut+"]";
        float track=w*.64F;
        boolean hot=screen.hit(x,y,w,h,hint+"  ·  "+s.displayValue(),(b,px,py)->{
            if(special(m,s,b))return;
            if(s instanceof DoubleSetting number)numberClick(number,px,py>y+14,x-track/2,track);
            else activate(s,x,y+h/2);
        });
        if(hot)screen.describe(s.description());
        Anim glow=highlights.computeIfAbsent(s,k->new Anim(0,180,Easing.OUT_CUBIC));
        glow.set(hot?1:0);
        float light=glow.value();
        if(light>.01F)fx(ctx,HALO,x,y,w*1.6F,h*1.75F,Render2D.withAlpha(0xCCDF9BFF,light));
        box(ctx,x,y,w,h,n>10?42:32,Render2D.mix(STROKE,PINK,light),Render2D.mix(PANEL,0xFF53406D,light));
        if(!shortcut.isEmpty()&&Module.bindable(s)){
            float badgeWidth=Math.min(104,w-40),badgeY=y-h/2+8;
            box(ctx,x,badgeY,badgeWidth,20,10,STROKE,0xFF594571);
            label(ctx,shortcut,x,badgeY,14,badgeWidth-6,PINK);
        }
        boolean numeric=s instanceof DoubleSetting;
        float labelY=y-(numeric?28:16);
        label(ctx,name,numeric?x-6:x,labelY,n>22?16:18,numeric?w-38:w-14,hot?PINK:WHITE);
        if(s instanceof DoubleSetting number){
            value(ctx,number,x,y,75);
            bar(ctx,number,x,y+28,track);
        }else if(s instanceof BoolSetting flag){
            float on=flag.get()?1:0;
            Anim anim=switches.computeIfAbsent(flag,k->new Anim(on,170,Easing.OUT_CUBIC));
            anim.set(on);
            float a=anim.value();
            box(ctx,x,y+18,52,28,14,STROKE,Render2D.mix(0xFF1C1631,LIT,a));
            fx(ctx,KNOB,x-12+24*a,y+18,43,43,WHITE);
        }else{
            String v=s instanceof ButtonSetting btn?btn.caption().getString():s.displayValue();
            if(s instanceof RegistryListSetting list)
                v=net.minecraft.text.Text.translatable("selector.yachiyoc.button",list.count()).getString();
            if(s instanceof StringSetting text&&text.editing())v+="|";
            float inner=w-19;
            box(ctx,x,y+17,inner,33,16,0xFF675280,0xFF372D51);
            if(s instanceof ColorSetting color){
                round(ctx,x-inner/2+16,y+17,18,18,color.argb()|0xFF000000);
                v=String.format("#%06X",color.argb()&0xFFFFFF);
                label(ctx,v,x+12,y+17,16,inner-32,WHITE);
            }else label(ctx,v,x,y+17,17,inner-10,PALE);
        }
        if(!(s instanceof ButtonSetting))resetButton(ctx,m,s,x+w/2-14,y-h/2+10);
    }

    // Registered after the parent so the same click cannot also flip a switch or edit a value.
    private void resetButton(DrawContext ctx,Module m,Setting<?> s,float x,float y){
        String title=tr("reset_one")+" · "+s.label().getString();
        boolean hot=screen.hit(x,y,29,29,title,(b,px,py)->{if(b==0||b==2)reset(m,s);});
        boolean changed=!java.util.Objects.equals(s.get(),s.defaultValue())||m.bindOf(s)>0;
        if(hot)screen.describe(net.minecraft.text.Text.literal(title));
        round(ctx,x,y,25,25,hot?0xFFB45F97:changed?0xFF906AC2:0xFF514367);
        icon(ctx,"RotateCcw",x,y,hot?19:16);
    }

    private void reset(Module m,Setting<?> s){
        s.reset();
        m.setBind(s,-1);
        screen.play("save");
    }

    void axes(DrawContext ctx,Module m,List<Setting<?>> axes,int card,float x,float y){
        box(ctx,x,y,256,168,29,STROKE,PANEL);
        label(ctx,tr(new String[]{"position","rotation","scale"}[card]),x,y-58,20,180,WHITE);
        for(int j=0;j<3;j++){
            DoubleSetting s=(DoubleSetting)axes.get(j);
            float row=y-22+j*38;
            boolean hot=screen.hit(x-15,row,202,34,title(s),(b,px,py)->{
                if(!special(m,s,b))numberClick(s,px,px<x+20,x-78,88);
            });
            label(ctx,"XYZ".substring(j,j+1),x-101,row,18,25,hot?PINK:PALE);
            bar(ctx,s,x-34,row,88);
            value(ctx,s,x+53,row,60);
            resetButton(ctx,m,s,x+102,row);
        }
    }

    private void value(DrawContext ctx,DoubleSetting s,float x,float y,float w){
        box(ctx,x,y,w,26,12,s.editing()?PINK:0xFF675280,0xFF211C38);
        label(ctx,s.editing()?s.buffer()+"|":s.displayValue(),x,y,16,w-6,PINK);
    }

    private void bar(DrawContext ctx,DoubleSetting s,float x,float y,float w){
        float fill=w*(float)s.ratio();
        round(ctx,x,y,w,6,0xFF75698D);
        round(ctx,x-w/2+fill/2,y,fill,6,LIT);
        fx(ctx,KNOB,x-w/2+fill,y,35,35,WHITE);
    }

    private boolean special(Module m,Setting<?> s,int button){
        if(button==0)return false;
        if(button==2&&!(s instanceof ButtonSetting)){
            reset(m,s);
        }else if(button==1&&Module.bindable(s)){
            bindingOwner=m;binding=s;screen.play("expand");
        }
        return true;
    }

    private void numberClick(DoubleSetting s,float x,boolean track,float start,float w){
        if(track){
            dragging=s;dragStart=start;dragWidth=w;drag(x);
        }else{
            s.startEditing();replaceNumber=true;screen.play("tick");
        }
    }

    boolean drag(float x){
        if(dragging==null)return false;
        double previous=dragging.get();
        dragging.setFromRatio((x-dragStart)/dragWidth);
        if(previous!=dragging.get())screen.play("tick");
        return true;
    }
    void release(){
        if(dragging!=null && dragging.id().equals("moon_hover"))screen.play("hover2");
        dragging=null;
    }

    private void activate(Setting<?> s,float px,float py){
        float x=px*screen.scale,y=py*screen.scale;
        int w=screen.width,h=screen.height;
        if(s instanceof BoolSetting flag){
            flag.toggle();screen.play(flag.get()?"on":"off");return;
        }
        if(!s.id().equals("moon_preview"))screen.play("expand");
        if(s instanceof EnumSetting<?> e)EnumDropdownPopup.toggle(e,x-65,y,130,w,h);
        else if(s instanceof FontSetting f)FontDropdownPopup.toggle(f,x-80,y,160,w,h);
        else if(s instanceof ColorSetting c)ColorPickerPopup.toggle(c,x,y,w,h);
        else if(s instanceof StringSetting t)t.startEditing();
        else if(s instanceof SoundSetting a){a.setAnchor(x,y);a.toggleOpen();}
        else if(s instanceof BindSetting b){binding=b;b.startListening();}
        else if(s instanceof RegistryListSetting list)
            MinecraftClient.getInstance().setScreen(new RegistrySelectionScreen(list,screen));
        else if(s instanceof ButtonSetting button)button.run();
    }

    boolean listening(){return binding!=null;}
    boolean popup(){
        return ColorPickerPopup.isOpen()||EnumDropdownPopup.open()||FontDropdownPopup.open()||SoundSetting.hasOpen();
    }
    boolean busy(){return popup()||dragging!=null||listening();}

    boolean popupClick(Click click){
        if(!popup())return false;
        if(ColorPickerPopup.isOpen())ColorPickerPopup.mouseClicked(click);
        else if(EnumDropdownPopup.open())EnumDropdownPopup.mouseClicked(click);
        else if(FontDropdownPopup.open())FontDropdownPopup.mouseClicked(click);
        else SoundSetting.mouseClickedOpen(click,screen.width,screen.height);
        return true;
    }

    boolean acceptBinding(int code){
        if(binding==null)return false;
        if(bindingOwner!=null)bindingOwner.setBind(binding,code);
        else if(binding instanceof BindSetting b)b.setKey(code);
        binding=null;bindingOwner=null;screen.play("save");YachiyoC.saveAll();return true;
    }

    boolean key(KeyInput event){
        int k=event.key();
        boolean esc=k==GLFW.GLFW_KEY_ESCAPE,enter=k==GLFW.GLFW_KEY_ENTER||k==GLFW.GLFW_KEY_KP_ENTER;
        if(popup()){
            if(!ColorPickerPopup.keyPressed(event)&&esc)finish();
            return true;
        }
        if(acceptBinding(esc?-1:k))return true;
        DoubleSetting number=DoubleSetting.active();
        if(number!=null){
            if(esc)number.cancel();
            else if(enter){number.commit();screen.play("save");}
            else if(k==GLFW.GLFW_KEY_BACKSPACE){replaceNumber=false;number.backspace();}
            return true;
        }
        StringSetting text=StringSetting.active();
        if(text==null)return false;
        if(enter||esc)text.stopEditing();
        else if(k==GLFW.GLFW_KEY_BACKSPACE)text.backspace();
        return true;
    }

    boolean character(CharInput input){
        if(popup()){ColorPickerPopup.charTyped(input);return true;}
        char c=(char)input.codepoint();
        DoubleSetting number=DoubleSetting.active();
        if(number!=null){
            if(replaceNumber&&"0123456789.-".indexOf(c)>=0){
                replaceNumber=false;
                for(int n=number.buffer().length();n>0;n--)number.backspace();
            }
            number.typeChar(c);return true;
        }
        if(StringSetting.active()!=null){StringSetting.active().append(c);return true;}
        return listening();
    }

    void finish(){
        release();
        if(binding instanceof BindSetting b)b.cancelListening();
        binding=null;bindingOwner=null;
        DoubleSetting.stopAllEditing();StringSetting.stopAllEditing();
        SoundSetting.closeOpen();ColorPickerPopup.dismiss();EnumDropdownPopup.dismiss();FontDropdownPopup.dismiss();
    }
}
