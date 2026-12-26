package dev.yachiyoc.ui.moon;

import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;

/** Artwork uses the prototype's design coordinates, independently of Minecraft's GUI scale. */
public final class MoonArt {
    public static final int WHITE = 0xFFF8F2FF, PALE = 0xFFDCD0F6, PINK = 0xFFFFC7E6;
    public static final int PANEL = 0xF62E274A, STROKE = 0xFF8774A9, LIT = 0xFFAE87EB;
    private static final Map<String, Identifier> TEXTURES = new HashMap<>();
    private static final Map<String, Integer> ICONS = new HashMap<>();

    // Cell order of the Lucide atlas, 16 columns, 64px per cell.
    static {
        String ids = """
                aura packet_mine_plus sprint autotool scaffold nametags hand_view toolbox fake_admin config colors example via_fix block_highlight search borders
                break_highlight esp tracers skeleton shader hole_esp tunnels void_esp phase_esp storage_esp trails trajectories waypoints logout_spots place_echo pop_chams
                kill_effects xray no_render particles zoom view_clip free_look aspect_ratio no_bob anti_aliasing chams true_sight animations crystal_model glint ambience
                skybox fullbright crosshair hitmarker better_hotbar blur tooltips cat_fav cat_combat cat_movement cat_player cat_world cat_render cat_misc cat_tools cat_client
                Volume2 VolumeX Play Pause X Check Star RotateCcw Search Power MoonStar Globe Sparkle
                """;
        for (String id : ids.strip().split("\\s+")) ICONS.put(id, ICONS.size());
        ICONS.put("auto_fence_gate", ICONS.get("borders"));
        ICONS.put("auto_fill", ICONS.get("storage_esp"));
        ICONS.put("air_place", ICONS.get("place_echo"));
        ICONS.put("auto_eat", ICONS.get("blur"));
        ICONS.put("auto_elytra", ICONS.get("trajectories"));
        ICONS.put("schematic_printer", ICONS.get("phase_esp"));
        ICONS.put("silent_firework", ICONS.get("Sparkle"));
        ICONS.put("structure_finder", ICONS.get("Globe"));
    }

    static String tr(String key) { return Text.translatable("moon.yachiyoc." + key).getString(); }

    private static Identifier texture(String name) {
        return TEXTURES.computeIfAbsent(name, n -> Identifier.of("yachiyoc", "textures/moon/" + n + ".png"));
    }

    public static void image(DrawContext ctx, String name, float x, float y, float w, float h) {
        quad(ctx,texture(name),x,y,w,h,0,0,1,1,1,1,-1);
    }

    public static void icon(DrawContext ctx, String name, float x, float y, float size) {
        icon(ctx, name, x, y, size, -1);
    }

    public static void icon(DrawContext ctx, String name, float x, float y, float size, int color) {
        int i = ICONS.getOrDefault(name, ICONS.get("Sparkle"));
        quad(ctx,texture("icons"),x,y,size,size,i%16*64,i/16*64,64,64,1024,512,color);
    }

    // DrawContext takes integer vertices. Keep all positions and sizes in the floating-point
    // transform so the orb, its label, icon and badge travel together at subpixel speed.
    private static void quad(DrawContext ctx,Identifier texture,float x,float y,float w,float h,
                             int u,int v,int rw,int rh,int aw,int ah,int color) {
        if(w<=0 || h<=0)return;
        var matrix=ctx.getMatrices();
        matrix.pushMatrix();
        matrix.translate(x,y);
        matrix.scale(w/128,h/128);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED,texture,-64,-64,u,v,128,128,rw,rh,aw,ah,
                Render2D.applyOpacity(color));
        matrix.popMatrix();
    }

    // Four atlas rows: capsule / card, each with flat and glass masks. A box takes two
    // quads instead of fourteen, reducing Minecraft's UI overlap and layer checks.
    private static void mask(DrawContext ctx,float x,float y,float w,float h,int row,int color) {
        float ratio=w/h;
        int col=ratio<1.16?0:ratio<1.53?1:ratio<2.04?2:ratio<2.8?3:ratio<3.6?4:ratio<5.3?5:ratio<10?6:7;
        quad(ctx,texture("glass"),x,y,w,h,col*256+4,row*192+4,248,184,2048,1024,color);
    }

    static void round(DrawContext ctx,float x,float y,float w,float h,int color){
        mask(ctx,x,y,w,h,0,color);
    }

    static final int HALO=0, STAR=1, PETAL=2, KNOB=3, RIPPLE=4;
    static void fx(DrawContext ctx,int sprite,float x,float y,float w,float h,int color){
        quad(ctx,texture("glass"),x,y,w,h,sprite*256,768,256,256,2048,1024,color);
    }

    static void label(DrawContext ctx, String value, float x, float y, float size, float maxWidth, int color) {
        if (value.isEmpty()) return;
        Text text = Text.literal(value);
        float scale = size / Text2D.height();
        int pixels=Text2D.width(text);
        if (pixels*scale > maxWidth) {
            scale = Math.max(scale*.77F, maxWidth/pixels);
            text = Text2D.trim(text, Math.round(maxWidth/scale));
            pixels=Text2D.width(text);
        }
        Text2D.drawSmoothScaled(ctx, text, x-pixels*scale/2, y-Text2D.height()*scale/2, scale, color);
    }

    static void box(DrawContext ctx, float x, float y, float w, float h, float radius, int line, int fill) {
        int row=radius<h*.37F?2:0;
        mask(ctx,x,y,w,h,row,line);
        mask(ctx,x,y,w-2.6F,h-2.6F,row+1,fill);
    }

    static void sky(DrawContext ctx, float x, float y, float core, boolean simple, float phase,
                    MoonLayout.Ring[] rings) {
        image(ctx,"mist",x,y,880,880);
        for (var ring : rings) {
            float diameter = ring.radius()*880/390F;
            image(ctx,"orbit",x,y,diameter,diameter);
        }
        var matrix = ctx.getMatrices();
        matrix.pushMatrix();
        matrix.translate(x,y);
        matrix.rotate(phase);
        image(ctx,simple?"rim":"dial",0,0,880,880);
        matrix.rotate(-phase*2.45F);
        Render2D.pushOpacity(simple?.52F:1F);
        image(ctx,"stars",0,0,880,880);
        Render2D.popOpacity();
        matrix.popMatrix();
        float diameter = core*880/(169*2.25F);
        image(ctx,"core",x,y,diameter,diameter);
    }

    private MoonArt() {}
}
