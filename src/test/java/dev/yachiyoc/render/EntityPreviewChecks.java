package dev.yachiyoc.render;

import dev.yachiyoc.render.v1_21_11.PreviewModels;
import org.joml.Vector3f;

/** Checks the editor projection against the transform submitted to the vanilla GUI renderer. */
public final class EntityPreviewChecks {
    private EntityPreviewChecks() { }

    public static void run() {
        var player = new PreviewModels.Model(.6F, 1.8F, 1.62F, null);
        var front = EntityPreview.frame(player, 20, 10, 180, 240, 0, 0, 1);
        var eyes = front.project(0, 0, 0);
        check(Math.abs(eyes.x - 110) < .001 && eyes.y < 130, "Player above center");
        check(front.project(.1, 0, 0).x < eyes.x, "Player's right faces screen left");
        check(front.project(0, .1, 0).y < eyes.y, "Local up");
        var side = EntityPreview.frame(player, 20, 10, 180, 240, 90, 0, 1);
        check(side.project(0, 0, 1).x > 110, "Positive yaw faces right");
        var down = EntityPreview.frame(player, 20, 10, 180, 240, 0, 45, 1);
        check(down.project(0, 0, 1).y > down.project(0, 0, 0).y, "Positive pitch faces down");
        for (float zoom : new float[]{.25F, 1, 2, 4, 8}) {
            for (int yaw = -180; yaw <= 180; yaw += 30) {
                for (int pitch = -90; pitch <= 90; pitch += 15) {
                    var v = EntityPreview.frame(player, 20, 10, 180, 240, yaw, pitch, zoom);
                    var center = v.project(0, 0, 0);
                    check(center.y > 10 && center.y < 250, "Zoom keeps eyes in frame");
                    var mark = v.project(.125, -.02, .25);
                    var point = new Vector3f(.125F, player.eyeHeight() - .02F, -.25F);
                    point.rotate(v.rotation()).add(v.translation()).mul(v.scale());
                    check(mark.distance(110 + point.x, 130 + point.y) < .001F, "Projection matches GUI model");
                }
            }
        }
        var marker = EntityPreview.frame(new PreviewModels.Model(0, 0, 0, null), 0, 0, 115, 85, 0, 0, 1);
        check(!marker.visible() && Float.isFinite(marker.scale()), "Zero-size entity reference");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
