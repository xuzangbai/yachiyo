package dev.yachiyoc.render;

import java.util.List;

/** Local offsets from eye height in blocks. Positive axes point right, up and forward. */
public record LaserBeam(double x, double y, double z, double width, int color) {
    public static final double LIMIT = 16;
    public static final double MIN_WIDTH = .005, MAX_WIDTH = .5;
    public static final int MAX_BEAMS = 16;
    private static final int RED = 0xFFFF183A;

    public LaserBeam {
        if (!(Math.abs(x) <= LIMIT && Math.abs(y) <= LIMIT && Math.abs(z) <= LIMIT
                && width >= MIN_WIDTH && width <= MAX_WIDTH)) {
            throw new IllegalArgumentException("Invalid laser dimensions");
        }
    }

    /** Start with a pair on the face, or one centered beam for single-eyed models. */
    public static List<LaserBeam> defaults(String id, double bodyWidth) {
        double scale = Math.clamp(bodyWidth / .6, .25, 8);
        double spacing = Math.round(.125 * scale * 1000) / 1000.0;
        double front = Math.round(.25 * scale * 1000) / 1000.0;
        return switch (id) {
            case "minecraft:guardian", "minecraft:elder_guardian" ->
                    List.of(new LaserBeam(0, 0, Math.round(bodyWidth * 510) / 1000.0, .055, RED));
            case "minecraft:eye_of_ender" -> List.of(new LaserBeam(0, -.09, 0, .035, RED));
            case "minecraft:armor_stand" -> pair(.04, 0, .065);
            case "minecraft:experience_orb" -> pair(.032, -.325, 0);
            case "minecraft:item" -> pair(.06, .16, 0);
            case "minecraft:small_fireball", "minecraft:fishing_bobber" -> pair(.04, -.12, 0);
            case "minecraft:arrow", "minecraft:spectral_arrow", "minecraft:trident" -> pair(.035, -.13, .35);
            // Eye height is a gameplay reference. Long snouts and tall heads need model offsets.
            case "minecraft:chicken" -> pair(.094, .19, .375);
            case "minecraft:cow", "minecraft:mooshroom" -> pair(.188, .045, .75);
            case "minecraft:sheep" -> pair(.156, .015, .625);
            case "minecraft:pig" -> pair(.188, .035, .625);
            case "minecraft:wolf" -> pair(.125, .05, .56);
            case "minecraft:cat" -> pair(.094, .13, .625);
            case "minecraft:ocelot" -> pair(.094, -.12, .625);
            case "minecraft:fox" -> pair(.156, .025, .625);
            case "minecraft:horse", "minecraft:zombie_horse", "minecraft:skeleton_horse",
                    "minecraft:mule", "minecraft:donkey" -> pair(.188, .39, 1.08);
            case "minecraft:llama", "minecraft:trader_llama" -> pair(.125, .125, .69);
            case "minecraft:camel", "minecraft:camel_husk" -> pair(.22, .23, 1.35);
            case "minecraft:spider" -> pair(.125, .06, .94);
            case "minecraft:cave_spider" -> pair(.088, .04, .66);
            case "minecraft:strider" -> pair(.41, -.25, .44);
            case "minecraft:sniffer" -> pair(.42, .05, 1.75);
            case "minecraft:phantom" -> pair(.16, -.035, .82);
            case "minecraft:fireball", "minecraft:dragon_fireball" -> pair(.15, -.35, .42);
            case "minecraft:ghast", "minecraft:happy_ghast" -> pair(.875, -.125, 2.01);
            case "minecraft:ender_dragon" -> pair(.265, 0, .63);
            default -> pair(spacing, 0, front);
        };
    }

    private static List<LaserBeam> pair(double spacing, double y, double front) {
        return List.of(new LaserBeam(-spacing, y, front, .035, RED),
                new LaserBeam(spacing, y, front, .035, RED));
    }
}
