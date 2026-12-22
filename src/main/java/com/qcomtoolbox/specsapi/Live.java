package com.qcomtoolbox.specsapi;

import java.util.ArrayList;
import java.util.List;

/** One moment in time: loads, clocks, temperatures and throughput. Null means "not reported". */
public final class Live {
    public final long timestampMillis = System.currentTimeMillis();

    /** Percentages, 0 to 100. */
    public Double cpuLoad;
    public double[] threadLoads = {};
    /** Hertz, per hardware thread; empty when unavailable. */
    public double[] threadHz = {};
    public Double cpuHz;
    public Double cpuTemperature;
    public Double cpuWatts;

    public Long memoryTotal;
    public Long memoryUsed;
    /** What programs can still claim, counting cache the system would give back. */
    public Long memoryAvailable;
    public Long memoryCached;
    public Long swapTotal;
    public Long swapUsed;

    public Long uptimeSeconds;
    public Integer processes;
    public Integer threads;

    public final List<GpuLive> gpus = new ArrayList<GpuLive>();
    public final List<DriveLive> drives = new ArrayList<DriveLive>();
    public final List<NetworkLive> networks = new ArrayList<NetworkLive>();
    public BatteryLive battery;
    /** Every reading of every kind, in a stable order. */
    public final List<Sensor> sensors = new ArrayList<Sensor>();

    public static final class GpuLive {
        public String id;
        public Double load;
        public Double temperature;
        public Double watts;
        public Double coreHz;
        public Double memoryHz;
        public Double fanPercent;
        public Double fanRpm;
        public Long memoryUsed;
    }

    public static final class DriveLive {
        public final String id;
        public final double readBytesPerSecond;
        public final double writeBytesPerSecond;
        public final Double busyPercent;

        public DriveLive(String id, double readBytesPerSecond, double writeBytesPerSecond, Double busyPercent) {
            this.id = id;
            this.readBytesPerSecond = readBytesPerSecond;
            this.writeBytesPerSecond = writeBytesPerSecond;
            this.busyPercent = busyPercent;
        }
    }

    public static final class NetworkLive {
        public final String id;
        public final double downBytesPerSecond;
        public final double upBytesPerSecond;

        public NetworkLive(String id, double downBytesPerSecond, double upBytesPerSecond) {
            this.id = id;
            this.downBytesPerSecond = downBytesPerSecond;
            this.upBytesPerSecond = upBytesPerSecond;
        }
    }

    public static final class BatteryLive {
        public Double percent;
        public Boolean pluggedIn;
        public Boolean charging;
        public Double watts;
        public Double volts;
        public Long secondsLeft;
    }

    public DriveLive drive(String id) {
        for (DriveLive d : drives) {
            if (d.id != null && d.id.equals(id)) {
                return d;
            }
        }
        return null;
    }

    public NetworkLive network(String id) {
        for (NetworkLive n : networks) {
            if (n.id != null && n.id.equals(id)) {
                return n;
            }
        }
        return null;
    }

    public GpuLive gpu(String id) {
        for (GpuLive g : gpus) {
            if (g.id != null && g.id.equals(id)) {
                return g;
            }
        }
        return null;
    }
}
