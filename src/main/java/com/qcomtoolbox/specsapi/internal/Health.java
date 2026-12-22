package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;

/** Drive health: the NVMe health log, and smartctl for everything else when it is installed. */
public final class Health {
    private Health() {
    }

    /** Parses NVMe log page 02h, which has the same layout whatever the drive or operating system. */
    public static void nvme(byte[] log, Hardware.Drive d) {
        int kelvin = u(log, 1) | u(log, 2) << 8;
        if (kelvin > 200 && kelvin < 450) {
            d.temperature = kelvin - 273.0;
        }
        d.healthPercent = Math.max(0, 100 - u(log, 5));
        // Counted in thousands of 512-byte sectors.
        d.bytesRead = u64(log, 32) * 512000;
        d.bytesWritten = u64(log, 48) * 512000;
        d.powerCycles = u64(log, 112);
        d.powerOnHours = u64(log, 128);
        d.unsafeShutdowns = u64(log, 144);
        d.mediaErrors = u64(log, 160);
    }

    /** Asks smartctl without waking a sleeping drive. Does nothing when it is missing or not permitted. */
    public static void smartctl(String device, Hardware.Drive d) {
        String json = Util.run("smartctl", "-n", "standby", "-a", "-j", device);
        if (json.isEmpty()) {
            return;
        }
        d.powerOnHours = Util.first(d.powerOnHours, Util.parseLong(Util.find(json, "\"power_on_time\"\\s*:\\s*\\{\\s*\"hours\"\\s*:\\s*(\\d+)")));
        d.powerCycles = Util.first(d.powerCycles, Util.parseLong(Util.find(json, "\"power_cycle_count\"\\s*:\\s*(\\d+)")));
        d.temperature = Util.first(d.temperature, Util.parseDouble(Util.find(json, "\"temperature\"\\s*:\\s*\\{\\s*\"current\"\\s*:\\s*(\\d+)")));
        Long used = Util.parseLong(Util.find(json, "\"percentage_used\"\\s*:\\s*(\\d+)"));
        if (d.healthPercent == null && used != null) {
            d.healthPercent = (int) Math.max(0, 100 - used.longValue());
        }
        Long read = Util.parseLong(Util.find(json, "\"data_units_read\"\\s*:\\s*(\\d+)"));
        Long written = Util.parseLong(Util.find(json, "\"data_units_written\"\\s*:\\s*(\\d+)"));
        d.bytesRead = Util.first(d.bytesRead, read == null ? null : Long.valueOf(read * 512000));
        d.bytesWritten = Util.first(d.bytesWritten, written == null ? null : Long.valueOf(written * 512000));
        d.mediaErrors = Util.first(d.mediaErrors, Util.parseLong(Util.find(json, "\"media_errors\"\\s*:\\s*(\\d+)")));
    }

    private static int u(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    private static long u64(byte[] b, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) {
            v = v << 8 | u(b, o + i);
        }
        return v;
    }
}
