package dev.yachiyoc.ui.moon;

/** Each ring consumes a contiguous part of the source list. Settings settle after opening. */
final class MoonLayout {
    record Ring(int count, int radius, int speed, double phase) {
        double angle(int index, double turn) {
            return phase + Math.TAU*index/count + speed*turn + (count == 2 ? Math.PI/2 : 0);
        }
    }

    static Ring[] modules(int n) {
        if (n <= 13) return new Ring[]{new Ring(n,n<4?270:301,1,0)};
        int inner = Math.round(n*.36F);
        if (n <= 30) return new Ring[]{new Ring(inner,214,1,0),new Ring(n-inner,355,1,0)};
        inner = Math.round(n*.18F);
        int middle = Math.round(n*.34F);
        return new Ring[]{new Ring(inner,157,1,0),new Ring(middle,267,-1,0),new Ring(n-inner-middle,377,1,0)};
    }

    static Ring[] settings(int n) {
        if (n <= 10) return new Ring[]{new Ring(n,n<=8?270:303,0,0)};
        int inner = Math.round(n*.36F);
        if (n <= 22) return new Ring[]{new Ring(inner,199,0,0),new Ring(n-inner,363,0,Math.PI/(n-inner))};
        inner = Math.round(n*.18F);
        int middle = Math.round(n*.34F);
        return new Ring[]{new Ring(inner,155,0,0),new Ring(middle,270,0,Math.PI/middle),
                new Ring(n-inner-middle,385,0,0)};
    }

    static double arc(int index, int current, int count) {
        int d = index-current;
        if (d > count/2) d -= count;
        if (d < -count/2) d += count;
        if (count>2 && d*2 == -count) d = -d;
        return Math.toRadians(d*Math.min(31,73.0/Math.max(1,count/2)));
    }

    private MoonLayout() {}
}
