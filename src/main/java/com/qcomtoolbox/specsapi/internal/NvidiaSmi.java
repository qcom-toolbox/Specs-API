package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;

/** The command-line face of {@link Nvml}, for systems where C functions cannot be called. */
public final class NvidiaSmi {
    private static final String FIELDS = "pci.device_id,name,driver_version,vbios_version,memory.total,memory.used,"
            + "temperature.gpu,utilization.gpu,power.draw,clocks.gr,clocks.mem,fan.speed";
    private boolean missing;

    private String[][] query() {
        if (missing) {
            return new String[0][];
        }
        String out = Util.run("nvidia-smi", "--query-gpu=" + FIELDS, "--format=csv,noheader,nounits").trim();
        if (out.length() == 0) {
            missing = true;
            return new String[0][];
        }
        String[] lines = out.split("\r?\n");
        String[][] rows = new String[lines.length][];
        for (int i = 0; i < lines.length; i++) {
            rows[i] = lines[i].split("\\s*,\\s*");
        }
        return rows;
    }

    private static Hardware.Gpu match(Hardware hw, String[] row, int nth) {
        Long id = Util.parseLong(row[0]);
        for (Hardware.Gpu g : hw.gpus) {
            if (id != null && g.vendorId != null && g.vendorId == 0x10DE
                    && (g.deviceId == null || g.deviceId == (int) (id >>> 16 & 0xFFFF)) && nth-- == 0) {
                return g;
            }
        }
        return null;
    }

    public void inventory(Hardware hw) {
        int i = 0;
        for (String[] r : query()) {
            Hardware.Gpu g = r.length < 12 ? null : match(hw, r, i++);
            if (g != null) {
                g.name = r[1].startsWith("NVIDIA") ? r[1] : "NVIDIA " + r[1];
                g.driverVersion = r[2];
                g.biosVersion = r[3];
                Long mib = Util.parseLong(r[4]);
                g.vramBytes = mib == null ? g.vramBytes : Long.valueOf(mib * Util.MIB);
            }
        }
    }

    public void poll(Hardware hw, Live live) {
        int i = 0;
        for (String[] r : query()) {
            Hardware.Gpu g = r.length < 12 ? null : match(hw, r, i++);
            Live.GpuLive l = g == null ? null : live.gpu(g.id);
            if (l != null) {
                Long mib = Util.parseLong(r[5]);
                Double core = Util.parseDouble(r[9]);
                Double memory = Util.parseDouble(r[10]);
                l.memoryUsed = mib == null ? null : Long.valueOf(mib * Util.MIB);
                l.temperature = Util.parseDouble(r[6]);
                l.load = Util.parseDouble(r[7]);
                l.watts = Util.parseDouble(r[8]);
                l.coreHz = core == null ? null : Double.valueOf(core * 1e6);
                l.memoryHz = memory == null ? null : Double.valueOf(memory * 1e6);
                l.fanPercent = Util.parseDouble(r[11]);
            }
        }
    }
}
