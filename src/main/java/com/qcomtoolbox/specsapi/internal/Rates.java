package com.qcomtoolbox.specsapi.internal;

import java.util.HashMap;
import java.util.Map;

/** Turns ever-growing counters into per-second rates. */
public final class Rates {
    private static final class Point {
        final long nanos;
        final double value;

        Point(long nanos, double value) {
            this.nanos = nanos;
            this.value = value;
        }
    }

    private final Map<String, Point> last = new HashMap<String, Point>();

    public double perSecond(String key, double counter) {
        long now = System.nanoTime();
        Point p = last.put(key, new Point(now, counter));
        // A counter that went backwards was reset; there is no meaningful rate for that interval.
        return p == null || counter < p.value || now == p.nanos ? 0 : (counter - p.value) * 1e9 / (now - p.nanos);
    }
}
