package dev.yachiyoc.ui.moon;

import java.util.HashSet;
import dev.yachiyoc.config.ConfigData;
import com.google.gson.Gson;

public final class MoonLayoutTest {
    public static void main(String[] args) {
        for (float width : new float[]{320, 854, 1024, 1280, 1920, 3440}) {
            for (float height : new float[]{240, 480, 720, 1080, 1440}) {
                float scale = Math.min(width / MoonLayout.MIN_WIDTH, height / MoonLayout.MIN_HEIGHT);
                float w = width / scale, h = height / scale;
                assert MoonLayout.PROFILE_X - MoonLayout.PROFILE_WIDTH / 2 > 899;
                assert MoonLayout.searchWidth(w) >= 145;
                assert w - 253 - MoonLayout.searchWidth(w) > MoonLayout.PROFILE_X + MoonLayout.PROFILE_WIDTH / 2;
                float cy = MoonLayout.centerY(h, true);
                assert cy - 385 - 49 > 88 : "Top settings overlap the toolbar";
                assert cy + 385 + 49 < h - 54 : "Bottom settings overlap the footer";
            }
        }
        for (int n = 0; n <= 55; n++) {
            check(MoonLayout.modules(n), n, false);
            check(MoonLayout.settings(n), n, true);
        }
        for (int n = 1; n <= 6; n++) {
            for (int selected = 0; selected < n; selected++) {
                var positions = new HashSet<Double>();
                for (int i = 0; i < n; i++) {
                    double a = MoonLayout.arc(i, selected, n);
                    assert Math.abs(a) < Math.PI / 2;
                    assert (a == 0) == (selected == i);
                    assert positions.add(a);
                }
            }
        }
        var gson = new Gson();
        var old = gson.fromJson("{\"guiWidth\":612}", ConfigData.class);
        assert old.moonGui && old.guiWidth == 612 && !old.moonFavorites.isEmpty();
        old.moonGui = false;
        old.moonFavorites.clear();
        var copy = gson.fromJson(gson.toJson(old), ConfigData.class);
        assert !copy.moonGui && copy.moonFavorites.isEmpty() && copy.guiWidth == 612;
    }

    private static void check(MoonLayout.Ring[] rings, int expected, boolean stationary) {
        int total = 0, previous = 0;
        for (var ring : rings) {
            assert ring.radius() > previous;
            previous = ring.radius();
            assert (ring.speed() == 0) == stationary;
            for (int i = 0; i < ring.count(); i++) {
                assert Double.isFinite(ring.angle(i, 0));
                total++;
            }
        }
        assert total == expected;
    }
}
