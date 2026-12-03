package dev.yachiyoc.ui.moon;

import java.util.HashSet;
import dev.yachiyoc.config.ConfigData;
import com.google.gson.Gson;

public final class MoonLayoutTest {
    public static void main(String[] args) {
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
