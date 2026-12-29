package dev.yachiyoc.easteregg;

import com.google.gson.JsonParser;
import dev.yachiyoc.command.CommandCompleter;
import dev.yachiyoc.command.CommandManager;
import net.minecraft.util.math.Vec3d;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;

public final class HimTest {
    public static void main(String[] args) throws IOException {
        if (!HimTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        standing();
        discovery();
        resources();
        var commands = new CommandManager();
        commands.bootstrap();
        assert commands.find("him") == null;
        assert !commands.commandNames().contains("him");
        assert !commands.suggestionsFor("help", 0).contains("him");
        assert commands.suggestionsFor("him", 0).containsAll(List.of("off", "on", "status", "spawn"));
        assert labels(commands, "--", "--hi").equals(List.of("him"));
        assert labels(commands, "--", "--him ").equals(List.of("off", "on", "spawn", "status"));
        assert labels(commands, "--", "--him s").equals(List.of("spawn", "status"));
        assert labels(commands, "--", "--him off ").isEmpty();
        assert labels(commands, "!!", "!!him sp").equals(List.of("spawn"));
        assert labels(commands, "!!", "--h").equals(List.of("him"));
        assert labels(commands, "!!", "--him o").equals(List.of("off", "on"));
        assert CommandCompleter.suggest(commands, "!!", "--help", 6) == null;
        assert CommandCompleter.suggest(commands, "--", "/tell", 5) == null;
        assert CommandCompleter.suggest(commands, "--", "hello", 5) == null;
        assert labels(commands, "--", "--g").contains("gui");
        assert labels(commands, "--", "--wp r").equals(List.of("remove"));
        assert labels(commands, "--", "--config l").containsAll(List.of("load", "list"));
        assert labels(commands, "--", "--debug all o").equals(List.of("off", "on"));
        String mid = "--lang   zh suffix";
        var result = CommandCompleter.suggest(commands, "--", mid, mid.indexOf(" suffix"));
        assert result.getList().getFirst().apply(mid).equals("--lang   zh_cn suffix");
    }

    private static List<String> labels(CommandManager manager, String prefix, String text) {
        return CommandCompleter.suggest(manager, prefix, text, text.length()).getList().stream()
                .map(s -> s.getText()).toList();
    }

    private static void standing() {
        assert HimTiming.COOLDOWN_MS == 60 * 60 * 1000;
        var timing = new HimTiming();
        var random = new Random(317);
        var expected = new Random(317);
        var start = new Vec3d(11.99, 64, 4);
        for (int i = 0; i < 100; i++) {
            timing.reset();
            assert timing.secondsUntilReady(0) == -1;
            long delay = expected.nextLong(30_000, 120_001);
            assert !timing.ready(start, 0, random);
            assert timing.secondsUntilReady(delay - 1) == 1;
            assert !timing.ready(start.add(0.02, 0, 0), delay - 1, random);
            assert timing.ready(start, delay, random);
            assert timing.secondsUntilReady(delay) == 0;
            assert !timing.ready(start, delay + 999, random);
            assert timing.ready(start, delay + 1_000, random);
        }
        timing.reset();
        assert !timing.ready(start, 0, random);
        assert !timing.ready(start.add(0.04, 0, 0), 29_000, random);
        assert !timing.ready(start.add(0.08, 0, 0), 120_000, random) : "Slow drift resets the timer";
        assert !timing.ready(start.add(0.08, 0, 0), 149_999, random);
    }

    private static void discovery() {
        Vec3d eye = new Vec3d(10, 66, -15);
        Vec3d forward = new Vec3d(0, 0, 1);
        assert Him.inView(eye, forward, eye.add(0.3, -0.6, 15));
        assert !Him.inView(eye, forward, eye.add(2, 0, 10));
        assert !Him.inView(eye, forward, eye.add(0, 0, -12));
        var timing = new HimTiming();
        assert timing.fov(80, 0) == 80;
        timing.notice(100);
        assert timing.fov(80, 100) == 80;
        assert timing.fov(80, 190) < 80 && timing.fov(80, 190) > timing.fov(80, 280);
        assert timing.fov(15, 190) == 15;
        timing.notice(200);
        assert !timing.shouldVanish(279) && timing.shouldVanish(280);
        timing.vanish(280);
        assert !timing.shouldVanish(281);
        assert timing.fov(80, 440) > timing.fov(80, 280);
        assert timing.finished(600) && timing.fov(80, 600) == 80;
        timing.reset();
        timing.notice(1000);
        timing.reset();
        assert !timing.focusing() && timing.fov(80, 1100) == 80;
    }

    private static void resources() throws IOException {
        try (var stream = resource("textures/entity/him.png")) {
            var skin = ImageIO.read(stream);
            assert skin.getWidth() == 64 && skin.getHeight() == 64;
            assert skin.getRGB(10, 12) == 0xffffffff && skin.getRGB(14, 12) == 0xffffffff;
        }
        var events = JsonParser.parseString(text("sounds.json")).getAsJsonObject();
        for (String sound : new String[]{"appear", "vanish"}) {
            String name = events.getAsJsonObject("him." + sound).getAsJsonArray("sounds")
                    .get(0).getAsJsonObject().get("name").getAsString();
            assert name.equals("yachiyoc:him/" + sound);
            try (var stream = resource("sounds/him/" + sound + ".ogg")) {
                assert new String(stream.readNBytes(4), StandardCharsets.US_ASCII).equals("OggS");
            }
        }
        assert !text("sound_list.txt").contains("him");
    }

    private static InputStream resource(String path) {
        var stream = HimTest.class.getResourceAsStream("/assets/yachiyoc/" + path);
        assert stream != null : path;
        return stream;
    }

    private static String text(String path) throws IOException {
        try (var stream = resource(path)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
