package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Live;

/** Per-thread CPU load from cumulative busy and total ticks. */
public final class LoadTracker {
    private long[] lastBusy;
    private long[] lastTotal;

    public void update(long[] busy, long[] total, Live live) {
        if (lastBusy != null && lastBusy.length == busy.length) {
            double[] loads = new double[busy.length];
            double b = 0;
            double t = 0;
            for (int i = 0; i < busy.length; i++) {
                double db = Math.max(0, busy[i] - lastBusy[i]);
                double dt = Math.max(0, total[i] - lastTotal[i]);
                loads[i] = dt == 0 ? 0 : Math.min(100, db * 100 / dt);
                b += db;
                t += dt;
            }
            live.threadLoads = loads;
            live.cpuLoad = t == 0 ? 0 : Math.min(100, b * 100 / t);
        }
        lastBusy = busy;
        lastTotal = total;
    }
}
