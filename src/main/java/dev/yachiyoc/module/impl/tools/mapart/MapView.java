package dev.yachiyoc.module.impl.tools.mapart;

import dev.yachiyoc.ui.Theme;
import dev.yachiyoc.ui.moon.MoonArt;
import dev.yachiyoc.rotation.ClientSilentRotation;
import dev.yachiyoc.render.Render;
import dev.yachiyoc.render.ShapeMode;
import dev.yachiyoc.ui.render.Render2D;
import dev.yachiyoc.ui.render.Text2D;
import net.minecraft.block.DyedCarpetBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import static dev.yachiyoc.module.impl.tools.mapart.MapProgress.*;
import static dev.yachiyoc.module.impl.tools.mapart.MapSheet.*;

/** One shared texture per view, updated on observations rather than drawing 16,384 GUI rectangles per frame. */
final class MapView {
    static final int MINT = 0xFF73E6CF, INK = MoonArt.WHITE, DIM = MoonArt.PALE, BLUE = 0xFF87B1FF,
            RED = 0xFFFF7590, GOLD = 0xFFFFCB85, EDGE = MoonArt.STROKE, PANEL = MoonArt.PANEL;
    private static final MapView LIVE = new MapView("live"), DESIGN = new MapView("design");
    private final Identifier id;
    private NativeImageBackedTexture texture;
    private MapProgress last;
    private int revision = -1;

    private MapView(String name) { id = Identifier.of("yachiyoc", "dynamic/map_" + name); }

    static Text percent(MapProgress p) {
        int tenths = p == null ? 0 : p.done * 1000 / p.sheet.total();
        return Text.literal(tenths / 10 + "." + tenths % 10 + "%");
    }

    static void bar(DrawContext ctx, MapProgress p, int x, int y, int width) {
        Render2D.roundedRect(ctx, x, y, width, 4, 2, Theme.HOME_BUTTON_BORDER);
        if (p != null && p.done > 0)
            Render2D.roundedRect(ctx, x, y, Math.max(2, width * p.done / p.sheet.total()), 4, 2, MINT);
    }

    static void times(DrawContext ctx, MapArt job, int x, int y, int width) {
        var times = job.times();
        long now = System.currentTimeMillis();
        String sheet = times == null ? "--:--" : times.sheet(job.number() - 1, now);
        String total = times == null ? "--:--" : times.total(now);
        Text2D.draw(ctx, MapArt.text("sheet_time"), x, y, DIM, false);
        Text2D.drawRight(ctx, Text.literal(sheet), x + width, y, INK, false);
        Text2D.draw(ctx, MapArt.text("total_time"), x, y + 13, DIM, false);
        Text2D.drawRight(ctx, Text.literal(total), x + width, y + 13, MINT, false);
    }

    static void outline(DrawContext ctx, int x, int y, int width, int color) {
        Render2D.fill(ctx, x, y, width, 1, color);
        Render2D.fill(ctx, x, y + width - 1, width, 1, color);
        Render2D.fill(ctx, x, y + 1, 1, width - 2, color);
        Render2D.fill(ctx, x + width - 1, y + 1, 1, width - 2, color);
    }

    private void upload(MapProgress p) {
        if (last == p && p.revision == revision) return;
        if (texture == null) {
            texture = new NativeImageBackedTexture(() -> "map_art", new NativeImage(SIDE, SIDE, false));
            MinecraftClient.getInstance().getTextureManager().registerTexture(id, texture);
        }
        var image = texture.getImage();
        for (int i = 0; i < AREA; i++) {
            int x = i & 127, z = i >> 7;
            int color = ((x / 4 + z / 4) & 1) == 0 ? 0xFF2C2447 : 0xFF372953;
            if (p.sheet.blocks()[i] instanceof DyedCarpetBlock block) {
                int rgb = block.getDyeColor().getMapColor().color;
                color = switch (this == DESIGN ? RIGHT : p.pixels[i]) {
                    case RIGHT -> 0xFF000000 | rgb;
                    case MISSING -> 0xFF1D234D + ((rgb >>> 2) & 0x3F3F3F);
                    case WRONG -> RED;
                    case BLOCKED -> GOLD;
                    default -> ((x + z) & 3) == 0 ? 0xFF74668C : 0xFF443955;
                };
            }
            image.setColorArgb(x, z, color);
        }
        texture.upload();
        last = p;
        revision = p.revision;
    }

    static void draw(DrawContext ctx, MapArt job, int x, int y, int side, boolean grid, boolean design) {
        var p = job.progress();
        var view = design ? DESIGN : LIVE;
        Render2D.fill(ctx, x, y, side, side, Theme.HOME_BACKGROUND);
        if (p != null) {
            view.upload(p);
            Render2D.texture(ctx, view.id, x, y, side, side, SIDE, SIDE);
        }
        if (grid && !design) {
            for (int n = 1; n < 8; n++) {
                int color = n == 4 ? 0x55344555 : 0x34222E3D;
                Render2D.fill(ctx, x + side * n / 8, y, 1, side, color);
                Render2D.fill(ctx, x, y + side * n / 8, side, 1, color);
            }
        }
        if (p == null || design) return;
        var team = job.assignment();
        if (team != null) {
            for (int i = 0; i < p.lanes(); i++) {
                boolean mine = i == team.tile();
                if (!mine && !team.others().get(i)) continue;
                int top = y + p.row(i) * side / SIDE;
                int h = y + p.row(i + 1) * side / SIDE - top;
                int color = mine ? MINT : BLUE;
                Render2D.fill(ctx, x, top, side, h, 0x23000000 | color & 0xffffff);
                Render2D.fill(ctx, x, top, side, 1, color);
                Render2D.fill(ctx, x, top + h - 1, side, 1, color);
                Render2D.fill(ctx, x, top, 1, h, color);
                Render2D.fill(ctx, x + side - 1, top, 1, h, color);
            }
            var point = job.destination();
            if (point != null) {
                int sx = x + (int)(Math.clamp(point.x - p.origin.getX(), .5, SIDE - .5) * side / SIDE);
                int sy = y + (int)(Math.clamp(point.z - p.origin.getZ(), .5, SIDE - .5) * side / SIDE);
                Render2D.roundedBox(ctx, sx - 2, sy - 2, 5, 5, 2, 0xFF182334, GOLD);
            }
        }
        var player = MinecraftClient.getInstance().player;
        if (player == null) return;
        double dx = (player.getX() - p.origin.getX()) / SIDE, dz = (player.getZ() - p.origin.getZ()) / SIDE;
        if (dx < 0 || dz < 0 || dx >= 1 || dz >= 1) return;
        float px = x + (float) dx * side, pz = y + (float) dz * side;
        var facing = Vec3d.fromPolar(0, ClientSilentRotation.viewYaw(player, player.getYaw()));
        Render2D.line(ctx, px, pz, px + (float) facing.x * 6, pz + (float) facing.z * 6, 2, 0xFF182334);
        Render2D.roundedRect(ctx, px - 3, pz - 3, 6, 6, 3, 0xFF182334);
        Render2D.roundedRect(ctx, px - 2, pz - 2, 4, 4, 2, MINT);
    }

    static void world(MapArt job, MapActions actions) {
        var api = Render.api();
        boolean through = api.throughWalls();
        api.throughWalls(false);
        try {
            var origin = actions.origin;
            Vec3d corner = Vec3d.of(origin).add(0, .09, 0);
            for (int n = 0; n <= 8; n++) {
                int color = n == 0 || n == 8 ? 0xAF65E6C2 : 0x457DB3F7;
                api.line(corner.add(16 * n, 0, 0), corner.add(16 * n, 0, 128), color, 1);
                api.line(corner.add(0, 0, 16 * n), corner.add(128, 0, 16 * n), color, 1);
            }
            var p = job.progress();
            int c = job.tile();
            if (c >= 0) {
                BlockPos start = pos(origin, p.first(c));
                api.box(new Box(start).stretch(127, 0, p.row(c + 1) - p.row(c) - 1).withMaxY(start.getY() + .11), 0, MINT, ShapeMode.LINES);
                MapRoute route = job.route();
                if (route != null && route.target != null) {
                    var pt = route.target.add(0, .12, 0);
                    api.box(new Box(pt, pt).expand(.11, .018, .11), 0, GOLD, ShapeMode.LINES);
                    api.line(pt, new Vec3d(origin.getX() + (route.east ? 127.5 : .5), pt.y, pt.z), 0x995FE0C4, 1);
                }
                var player = actions.mc.player;
                for (int i = p.first(c); i < p.first(c + 1); i++) {
                    if (p.pixels[i] == RIGHT || p.pixels[i] == UNKNOWN) continue;
                    var at = pos(origin, i);
                    if (!player.getBlockPos().isWithinDistance(at, 9)) continue;
                    int rgb = p.pixels[i] >= WRONG ? RED : ((DyedCarpetBlock)p.sheet.blocks()[i]).getDyeColor().getMapColor().color;
                    var box = new Box(at).withMaxY(at.getY() + .055).contract(.055, 0, .055);
                    api.box(box, 0x4D000000 | (rgb & 0xFFFFFF), 0x88000000 | (rgb & 0xFFFFFF), ShapeMode.BOTH);
                }
            }
            api.throughWalls(true);
            actions.stations.labels.forEach((at, item) -> {
                if (actions.mc.player.getBlockPos().isWithinDistance(at, 18))
                    api.box(new Box(at).expand(.005), 0, item == Items.WATER_BUCKET ? BLUE : item == Items.REDSTONE ? GOLD
                            : item == Items.REDSTONE_BLOCK ? MINT : BLUE, ShapeMode.LINES);
            });
            if (actions.target != null) {
                var box = new Box(actions.target);
                if (actions.target.getY() == origin.getY()) box = box.withMaxY(origin.getY() + .1);
                api.box(box.expand(.01), 0x2565E6C2, MINT, ShapeMode.BOTH);
            }
        } finally { api.throughWalls(through); }
    }
}
