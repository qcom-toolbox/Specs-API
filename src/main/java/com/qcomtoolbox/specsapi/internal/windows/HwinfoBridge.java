package com.qcomtoolbox.specsapi.internal.windows;

import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.Sensor;
import com.qcomtoolbox.specsapi.Sensor.Kind;
import com.qcomtoolbox.specsapi.internal.Util;
import com.sun.jna.Pointer;

/**
 * Fan speeds, voltages and per-core temperatures sit behind chips that only a kernel driver may touch.
 * When the user already runs HWiNFO with "Shared Memory Support" on, it publishes those readings; this reads them.
 */
final class HwinfoBridge {
    private HwinfoBridge() {
    }

    static void read(Live live) {
        Pointer mapping = Win.pointer("kernel32", "OpenFileMappingW", 4, 0, Win.w("Global\\HWiNFO_SENS_SM2"));
        if (mapping == null) {
            return;
        }
        Pointer m = Win.pointer("kernel32", "MapViewOfFile", mapping, 4, 0, 0, null);
        try {
            if (m == null || m.getInt(0) != 0x53695748) { // "HWiS", absent while HWiNFO is shutting down
                return;
            }
            long sensors = m.getInt(20) & 0xFFFFFFFFL;
            int sensorSize = m.getInt(24);
            int sensorCount = m.getInt(28);
            long readings = m.getInt(32) & 0xFFFFFFFFL;
            int readingSize = m.getInt(36);
            int readingCount = m.getInt(40);
            if (sensorSize < 264 || readingSize < 284) {
                return;
            }
            Kind[] kinds = {Kind.OTHER, Kind.TEMPERATURE, Kind.VOLTAGE, Kind.FAN, Kind.CURRENT, Kind.POWER, Kind.CLOCK,
                    Kind.LOAD, Kind.OTHER};
            for (int i = 0; i < readingCount; i++) {
                long at = readings + (long) i * readingSize;
                int type = m.getInt(at);
                int sensor = m.getInt(at + 4);
                if (type <= 0 || type >= kinds.length || sensor < 0 || sensor >= sensorCount) {
                    continue;
                }
                String device = Util.clean(m.getString(sensors + (long) sensor * sensorSize + 136, "windows-1252"));
                String name = Util.clean(m.getString(at + 140, "windows-1252"));
                String unit = Util.clean(m.getString(at + 268, "windows-1252"));
                double value = m.getDouble(at + 284);
                if (device == null || name == null) {
                    continue;
                }
                live.sensors.add(new Sensor("HWiNFO: " + device, name, kinds[type], value, unit == null ? "" : unit));
                if (live.cpuTemperature == null && type == 1 && (name.startsWith("CPU (Tctl/Tdie)") || name.equals("CPU Package"))) {
                    live.cpuTemperature = value;
                }
                if (live.cpuWatts == null && type == 5 && name.startsWith("CPU Package Power")) {
                    live.cpuWatts = value;
                }
            }
        } finally {
            if (m != null) {
                Win.call("kernel32", "UnmapViewOfFile", m);
            }
            Win.call("kernel32", "CloseHandle", mapping);
        }
    }
}
