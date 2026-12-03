package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.List;

public final class TerrainOverlay extends WorldOverlay {
    public enum Kind { HOLE, TUNNEL, VOID }

    private final Kind kind;
    private final DoubleSetting range = number("range", 16, 4, 32, 1);
    private final ColorSetting color;
    private final ColorSetting mixed;
    private List<Marker> markers = List.of();
    private int nextScan;

    public TerrainOverlay(Kind kind) {
        super(switch (kind) {
            case HOLE -> "hole_esp";
            case TUNNEL -> "tunnels";
            case VOID -> "void_esp";
        });
        this.kind = kind;
        color = color("color", switch (kind) {
            case HOLE -> 0xFF77FF9F;
            case TUNNEL -> 0xFF52DFFF;
            case VOID -> 0xFFFF5C8A;
        });
        mixed = kind == Kind.HOLE ? color("mixed_color", 0xFFFFC061) : null;
    }

    @Override
    public void onDisable() {
        markers = List.of();
        nextScan = 0;
    }

    @Override
    public void tickWorld(MinecraftClient client) {
        if (nextScan-- > 0) return;
        nextScan = 8;
        var world = client.world;
        var center = client.player.getBlockPos();
        int radius = range.get().intValue();
        int minY = kind == Kind.VOID ? world.getBottomY() : Math.max(world.getBottomY() + 1, center.getY() - 5);
        int maxY = kind == Kind.VOID ? minY : Math.min(world.getBottomY() + world.getHeight() - 3, center.getY() + 5);
        List<Marker> found = new ArrayList<>();
        var cursor = new BlockPos.Mutable();
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (x * x + z * z > radius * radius) continue;
                int bx = center.getX() + x;
                int bz = center.getZ() + z;
                if (!world.isChunkLoaded(bx >> 4, bz >> 4)) continue;
                for (int y = minY; y <= maxY; y++) {
                    cursor.set(bx, y, bz);
                    if (!empty(world, cursor)) continue;
                    switch (kind) {
                        case HOLE -> {
                            int safety = hole(world, cursor);
                            if (safety > 0) found.add(new Marker(cursor.toImmutable(), safety == 1));
                        }
                        case TUNNEL -> {
                            if (tunnel(world, cursor)) found.add(new Marker(cursor.toImmutable(), false));
                        }
                        case VOID -> found.add(new Marker(cursor.toImmutable(), false));
                    }
                }
            }
        }
        markers = found;
    }

    private static int hole(ClientWorld world, BlockPos pos) {
        if (!empty(world, pos.up()) || !empty(world, pos.up(2))) return 0;
        int floor = resistance(world, pos.down());
        if (floor == 0) return 0;
        for (var side : Direction.Type.HORIZONTAL) {
            int wall = resistance(world, pos.offset(side));
            if (wall == 0) return 0;
            floor = Math.min(floor, wall);
        }
        return floor;
    }

    static int resistance(ClientWorld world, BlockPos pos) {
        var state = world.getBlockState(pos);
        if (state.isOf(Blocks.BEDROCK)) return 2;
        return state.getBlock().getBlastResistance() >= 600 ? 1 : 0;
    }

    private static boolean empty(ClientWorld world, BlockPos pos) {
        return world.getBlockState(pos).isAir();
    }

    private static boolean tunnel(ClientWorld world, BlockPos pos) {
        if (!empty(world, pos.up()) || empty(world, pos.down()) || empty(world, pos.up(2))) return false;
        return tunnelAlong(world, pos, Direction.NORTH, Direction.EAST)
                || tunnelAlong(world, pos, Direction.EAST, Direction.NORTH);
    }

    private static boolean tunnelAlong(ClientWorld world, BlockPos pos, Direction along, Direction wall) {
        for (var side : List.of(wall, wall.getOpposite())) {
            if (empty(world, pos.offset(side)) || empty(world, pos.up().offset(side))) return false;
        }
        for (var side : List.of(along, along.getOpposite())) {
            if (!empty(world, pos.offset(side)) || !empty(world, pos.up().offset(side))) return false;
        }
        return true;
    }

    @Override
    protected void draw(MinecraftClient client) {
        for (var marker : markers) {
            if (!empty(client.world, marker.pos())) continue;
            var bounds = new Box(marker.pos());
            if (kind != Kind.TUNNEL) bounds = bounds.withMaxY(bounds.minY + 0.04);
            else bounds = bounds.withMaxY(bounds.minY + 2);
            box(bounds, marker.mixed() ? mixed.argb() : color.argb());
        }
    }

    private record Marker(BlockPos pos, boolean mixed) { }
}
