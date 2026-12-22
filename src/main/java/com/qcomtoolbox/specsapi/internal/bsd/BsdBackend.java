package com.qcomtoolbox.specsapi.internal.bsd;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.Sensor;
import com.qcomtoolbox.specsapi.Sensor.Kind;
import com.qcomtoolbox.specsapi.internal.Backend;
import com.qcomtoolbox.specsapi.internal.Health;
import com.qcomtoolbox.specsapi.internal.LoadTracker;
import com.qcomtoolbox.specsapi.internal.Networks;
import com.qcomtoolbox.specsapi.internal.NvidiaSmi;
import com.qcomtoolbox.specsapi.internal.Nvml;
import com.qcomtoolbox.specsapi.internal.PciIds;
import com.qcomtoolbox.specsapi.internal.Rates;
import com.qcomtoolbox.specsapi.internal.Smbios;
import com.qcomtoolbox.specsapi.internal.Sysctl;
import com.qcomtoolbox.specsapi.internal.UnixTools;
import com.qcomtoolbox.specsapi.internal.Util;
import com.qcomtoolbox.specsapi.internal.Util.Task;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static com.qcomtoolbox.specsapi.internal.Util.attempt;
import static com.qcomtoolbox.specsapi.internal.Util.first;

/** FreeBSD and its relatives. NetBSD, OpenBSD and DragonFly get whatever they share with it. */
public final class BsdBackend implements Backend {
    private final LoadTracker load = new LoadTracker();
    private final Rates rates = new Rates();
    private final NvidiaSmi smi = new NvidiaSmi();
    private Nvml nvml;

    // ------------------------------------------------------------------ inventory

    @Override
    public void inventory(final Hardware hw) {
        attempt("os", new Task() {
            @Override
            public void run() {
                os(hw.os);
            }
        });
        attempt("cpu", new Task() {
            @Override
            public void run() {
                cpu(hw.cpu);
            }
        });
        attempt("smbios", new Task() {
            @Override
            public void run() throws Exception {
                board(hw);
            }
        });
        attempt("memory", new Task() {
            @Override
            public void run() {
                hw.memory.totalBytes = first(Sysctl.number("hw.physmem64"), Sysctl.number("hw.physmem"));
            }
        });
        attempt("pci", new Task() {
            @Override
            public void run() {
                pci(Util.run("pciconf", "-lv"), hw);
            }
        });
        attempt("nvidia", new Task() {
            @Override
            public void run() {
                if (nvml == null && Util.nativeAvailable()) {
                    nvml = Nvml.open("libnvidia-ml.so", "nvidia-ml");
                }
                if (nvml != null) {
                    nvml.inventory(hw);
                } else {
                    smi.inventory(hw);
                }
            }
        });
        attempt("usb", new Task() {
            @Override
            public void run() {
                usb(Util.run("usbconfig"), hw);
            }
        });
        attempt("drives", new Task() {
            @Override
            public void run() {
                drives(Util.run("geom", "disk", "list"), hw);
                for (Hardware.Drive d : hw.drives) {
                    Health.smartctl("/dev/" + d.id, d);
                }
            }
        });
        attempt("volumes", new Task() {
            @Override
            public void run() {
                UnixTools.volumes(Util.run("mount"), hw);
            }
        });
        attempt("network", new Task() {
            @Override
            public void run() throws Exception {
                Networks.addAll(hw);
                for (Hardware.Network n : hw.networks) {
                    String unit = n.id.replaceFirst("(\\d+)$", ".$1");
                    n.description = first(Sysctl.text("dev." + unit + ".%desc"), n.id);
                }
                UnixTools.media(Util.run("ifconfig", "-a"), hw);
            }
        });
        attempt("battery", new Task() {
            @Override
            public void run() {
                Long units = Sysctl.number("hw.acpi.battery.units");
                if (units != null && units > 0) {
                    hw.battery = battery(Util.run("acpiconf", "-i", "0"));
                }
            }
        });
    }

    private void os(Hardware.Os os) {
        String release = Util.text(new File("/etc/os-release"));
        os.name = first(Util.find(release, "^NAME=\"?([^\"\\n]+)\"?"), System.getProperty("os.name"));
        os.version = first(Util.find(release, "^VERSION=\"?([^\"\\n]+)\"?"), System.getProperty("os.version"));
        os.kernel = first(Sysctl.text("kern.osrelease"), System.getProperty("os.version"));
        os.hostname = Sysctl.text("kern.hostname");
        os.architecture = Util.architecture();
        os.desktop = Util.clean(System.getenv("XDG_CURRENT_DESKTOP"));
        os.displayServer = System.getenv("WAYLAND_DISPLAY") != null ? "Wayland" : System.getenv("DISPLAY") != null ? "X11" : null;
        String boot = Sysctl.text("machdep.bootmethod");
        os.firmwareMode = "BIOS".equals(boot) ? "Legacy BIOS" : boot;
        String vm = Sysctl.text("kern.vm_guest");
        os.hypervisor = vm == null || vm.equals("none") ? null : vm.equals("kvm") ? "KVM" : vm.equals("hv") ? "Hyper-V" : vm;
    }

    private void cpu(Hardware.Cpu c) {
        c.name = Sysctl.text("hw.model");
        c.threads = Util.toInt(first(Sysctl.number("hw.ncpuonline"), Sysctl.number("hw.ncpu")));
        c.cores = Util.toInt(Sysctl.number("kern.smp.cores"));
        Integer perCore = Util.toInt(Sysctl.number("kern.smp.threads_per_core"));
        if (c.cores == null && perCore != null && perCore > 0 && c.threads != null) {
            c.cores = c.threads / perCore;
        }
        String levels = Sysctl.text("dev.cpu.0.freq_levels");
        Long max = Util.parseLong(levels); // "3400/3740 2800/2800": the first is the fastest
        c.baseHz = max == null ? null : Long.valueOf(max * 1000000);
        // The boot messages keep what the processor said about itself, and anyone may read them.
        String boot = Util.text(new File("/var/run/dmesg.boot"));
        describe(boot.contains("Origin=") ? boot : Util.run("dmesg"), c);
    }

    static void describe(String dmesg, Hardware.Cpu c) {
        c.vendor = Util.find(dmesg, "Origin=\"([^\"]+)\"");
        c.family = hex(Util.find(dmesg, "Family=0x([0-9a-f]+)"));
        c.model = hex(Util.find(dmesg, "Model=0x([0-9a-f]+)"));
        c.stepping = Util.parseInt(Util.find(dmesg, "Stepping=(\\d+)"));
        if (c.baseHz == null) {
            Double mhz = Util.parseDouble(Util.find(dmesg, "^CPU: .*\\((\\d+\\.\\d+)-MHz"));
            c.baseHz = mhz == null ? null : Long.valueOf(Math.round(mhz * 1e6));
        }
        if (c.cores == null) {
            Long cores = Util.parseLong(Util.find(dmesg, "package\\(s\\) x (\\d+) core"));
            c.cores = Util.toInt(cores);
        }
        StringBuilder flags = new StringBuilder(",");
        for (String line : dmesg.split("\n")) {
            if (line.matches("\\s+(AMD |Structured Extended )?Features\\d?=0x.*|\\s+(VT-x|SVM): .*")) {
                flags.append(line.replaceAll(".*<|>.*", "")).append(line.contains("VT-x:") ? ",VMX" : "").append(',');
            }
        }
        String[] known = {"MMX", "MMX", "3DNow!", "3DNow!", "SSE", "SSE", "SSE2", "SSE2", "SSE3", "SSE3", "SSSE3", "SSSE3",
                "SSE4.1", "SSE4.1", "SSE4.2", "SSE4.2", "AVX", "AVX", "AVX2", "AVX2", "AVX512F", "AVX-512", "FMA", "FMA3",
                "F16C", "F16C", "BMI1", "BMI1", "BMI2", "BMI2", "AESNI", "AES", "SHA", "SHA", "RDRAND", "RDRAND", "NX", "NX",
                "VMX", "VT-x", "SVM", "AMD-V"};
        for (int i = 0; i < known.length; i += 2) {
            if (flags.indexOf("," + known[i] + ",") >= 0 && !c.features.contains(known[i + 1])) {
                c.features.add(known[i + 1]);
            }
        }
        c.virtualization = c.features.contains("VT-x") || c.features.contains("AMD-V") ? Boolean.TRUE : null;
    }

    private static Integer hex(String s) {
        return s == null ? null : Integer.valueOf(s, 16);
    }

    private void board(Hardware hw) throws Exception {
        String env = Util.run("kenv", "-q");
        Hardware.Board b = hw.board;
        Long at = Util.parseLong(Util.find(env, "^hint\\.smbios\\.0\\.mem=\"([^\"]+)\""));
        File mem = new File("/dev/mem");
        if (at != null && mem.canRead()) {
            byte[] table = table(mem, at);
            if (table != null) {
                Smbios.apply(table, hw);
            }
        } else if (env.length() > 0) {
            hw.notes.add("Memory module details (maker, speed, slots) are only readable by root. Run once as root to see them.");
        }
        b.systemVendor = first(b.systemVendor, env(env, "smbios.system.maker"));
        b.systemModel = first(b.systemModel, env(env, "smbios.system.product"));
        b.vendor = first(b.vendor, env(env, "smbios.planar.maker"));
        b.model = first(b.model, env(env, "smbios.planar.product"));
        b.version = first(b.version, env(env, "smbios.planar.version"));
        b.biosVendor = first(b.biosVendor, env(env, "smbios.bios.vendor"));
        b.biosVersion = first(b.biosVersion, env(env, "smbios.bios.version"));
        b.biosDate = first(b.biosDate, Smbios.isoDate(env(env, "smbios.bios.reldate")));
        b.smbiosVersion = env(env, "smbios.version");
    }

    private static String env(String all, String name) {
        return Util.real(Util.find(all, "^" + name.replace(".", "\\.") + "=\"([^\"]*)\""));
    }

    /** Follows the SMBIOS entry point to the table itself. */
    private static byte[] table(File mem, long entry) throws Exception {
        RandomAccessFile f = new RandomAccessFile(mem, "r");
        try {
            byte[] e = new byte[32];
            f.seek(entry);
            f.readFully(e);
            boolean v3 = e[0] == '_' && e[1] == 'S' && e[2] == 'M' && e[3] == '3';
            long address = v3 ? Sysctl.number(e, 16, 8) : Sysctl.number(e, 24, 4) & 0xFFFFFFFFL;
            long length = v3 ? Sysctl.number(e, 12, 4) : (e[22] & 0xFF) | (e[23] & 0xFF) << 8;
            if (length <= 0 || length > Util.MIB) {
                return null;
            }
            byte[] t = new byte[(int) length];
            f.seek(address);
            f.readFully(t);
            return t;
        } finally {
            f.close();
        }
    }

    static void pci(String pciconf, Hardware hw) {
        String[] blocks = pciconf.split("\n(?=\\S)");
        Set<Integer> vendors = new LinkedHashSet<Integer>();
        for (String b : blocks) {
            int[] id = ids(b);
            if (id != null) {
                vendors.add(id[0]);
            }
        }
        PciIds names = new PciIds(new File("/"), vendors);
        for (String b : blocks) {
            int[] id = ids(b);
            if (id == null) {
                continue;
            }
            String driver = Util.find(b, "^(\\w+?)\\d*@");
            String name = first(Util.find(b, "^\\s+device\\s+= '(.*)'"), names.device(id[0], id[1]));
            String maker = first(Util.find(b, "^\\s+vendor\\s+= '(.*)'"), names.vendor(id[0]));
            Long cls = Util.parseLong(Util.find(b, "class=(0x[0-9a-f]+)"));
            String at = Util.find(b, "^\\S+@(pci[\\d:]+):\\s");
            hw.devices.add(new Hardware.Device("PCI", first(name, String.format("Device %04X:%04X", id[0], id[1])), maker,
                    PciIds.category(cls == null ? 0 : cls.intValue()), at, "none".equals(driver) ? null : driver, null));
            if (cls != null && cls >> 16 == 3) {
                Hardware.Gpu g = new Hardware.Gpu();
                g.id = at;
                g.vendorId = id[0];
                g.deviceId = id[1];
                g.vendor = first(Util.gpuVendor(id[0]), maker);
                String marketing = PciIds.marketing(name);
                g.name = marketing == null ? first(g.vendor, "Unknown") + String.format(" graphics (%04X:%04X)", id[0], id[1])
                        : g.vendor == null || marketing.startsWith(g.vendor) ? marketing : g.vendor + " " + marketing;
                g.driver = driver;
                hw.gpus.add(g);
            }
        }
    }

    private static int[] ids(String b) {
        Long vendor = Util.parseLong(Util.find(b, "\\bvendor=(0x[0-9a-f]+)"));
        Long device = Util.parseLong(Util.find(b, "\\bdevice=(0x[0-9a-f]+)"));
        if (vendor != null && device != null) {
            return new int[]{vendor.intValue(), device.intValue()};
        }
        Long chip = Util.parseLong(Util.find(b, "\\bchip=(0x[0-9a-f]+)")); // FreeBSD 12 and older
        return chip == null ? null : new int[]{(int) (chip & 0xFFFF), (int) (chip >> 16 & 0xFFFF)};
    }

    static void usb(String usbconfig, Hardware hw) {
        for (String line : usbconfig.split("\n")) {
            String name = Util.find(line, "^ugen\\d+\\.\\d+: <(.*?)>");
            if (name != null && !name.contains("root HUB") && !name.contains("Root Hub")) {
                hw.devices.add(new Hardware.Device("USB", name, null, null, Util.find(line, "^(ugen[\\d.]+)"), null,
                        Util.find(line, "spd=(\\w+)")));
            }
        }
    }

    static void drives(String geom, Hardware hw) {
        for (String b : geom.split("(?=Geom name: )")) {
            String id = Util.find(b, "^Geom name: (\\S+)");
            Long size = Util.parseLong(Util.find(b, "Mediasize: (\\d+)"));
            if (id == null || size == null || size == 0 || id.startsWith("cd")) {
                continue;
            }
            Hardware.Drive d = new Hardware.Drive();
            d.id = id;
            d.bytes = size;
            d.model = Util.real(Util.find(b, "descr: (.*)$"));
            d.serial = Util.real(Util.find(b, "ident: (.*)$"));
            String rotation = Util.find(b, "rotationrate: (\\S+)");
            d.kind = rotation == null || rotation.equals("unknown") ? id.matches("n[vd]\\w*\\d+") ? "SSD" : null : rotation.equals("0") ? "SSD" : "HDD";
            d.bus = id.matches("(nvd|nda)\\d+") ? "NVMe" : id.startsWith("ada") ? "SATA" : id.startsWith("vtbd") ? "Virtual"
                    : id.startsWith("mmcsd") ? "MMC / SD" : id.startsWith("ad") ? "IDE" : id.startsWith("da") ? "SCSI / USB" : null;
            hw.drives.add(d);
        }
    }

    static Hardware.Battery battery(String acpiconf) {
        Hardware.Battery b = new Hardware.Battery();
        Double volts = Util.parseDouble(Util.find(acpiconf, "Design voltage:\\s*(\\d+) mV"));
        b.designWh = capacity(acpiconf, "Design capacity", volts);
        b.fullWh = capacity(acpiconf, "Last full capacity", volts);
        b.name = Util.real(Util.find(acpiconf, "Model number:\\s*(.*)$"));
        b.manufacturer = Util.real(Util.find(acpiconf, "OEM info:\\s*(.*)$"));
        b.chemistry = Util.real(Util.find(acpiconf, "Type:\\s*(.*)$"));
        return b;
    }

    private static Double capacity(String s, String name, Double millivolts) {
        Double mwh = Util.parseDouble(Util.find(s, name + ":\\s*(\\d+) mWh"));
        Double mah = Util.parseDouble(Util.find(s, name + ":\\s*(\\d+) mAh"));
        return mwh != null ? Double.valueOf(mwh / 1000) : mah != null && millivolts != null
                ? Double.valueOf(mah * millivolts / 1e6) : null;
    }

    // ------------------------------------------------------------------ live

    @Override
    public void poll(final Hardware hw, final Live live) {
        attempt("cpu", new Task() {
            @Override
            public void run() {
                cpuLive(hw, live);
            }
        });
        attempt("memory", new Task() {
            @Override
            public void run() {
                memoryLive(hw, live);
            }
        });
        attempt("sensors", new Task() {
            @Override
            public void run() {
                openBsdSensors(live);
            }
        });
        attempt("nvidia", new Task() {
            @Override
            public void run() {
                if (nvml != null) {
                    nvml.poll(hw, live);
                } else {
                    smi.poll(hw, live);
                }
            }
        });
        attempt("network", new Task() {
            @Override
            public void run() {
                UnixTools.traffic(Util.run("netstat", "-ibn"), rates, live);
            }
        });
        attempt("drives", new Task() {
            @Override
            public void run() {
                drivesLive(Util.run("iostat", "-Ix"), hw, live);
            }
        });
        attempt("battery", new Task() {
            @Override
            public void run() {
                batteryLive(hw, live);
            }
        });
    }

    private void cpuLive(Hardware hw, Live live) {
        long[] ticks = numbers("kern.cp_times"); // since FreeBSD 7
        if (ticks.length < 5) {
            ticks = numbers("kern.cp_time");
        }
        int n = ticks.length / 5;
        long[] busy = new long[n];
        long[] total = new long[n];
        for (int i = 0; i < n; i++) { // user, nice, system, interrupt, idle
            for (int k = 0; k < 5; k++) {
                total[i] += ticks[i * 5 + k];
                busy[i] += k < 4 ? ticks[i * 5 + k] : 0;
            }
        }
        if (n > 0) {
            load.update(busy, total, live);
        }
        Long mhz = Sysctl.number("dev.cpu.0.freq");
        live.cpuHz = mhz == null ? null : Double.valueOf(mhz * 1e6);
        String cpu = first(hw.cpu.name, "Processor");
        double hottest = 0;
        for (int i = 0; i < (hw.cpu.threads == null ? 0 : hw.cpu.threads); i++) {
            Double c = temperature("dev.cpu." + i + ".temperature");
            if (c == null) {
                break; // coretemp or amdtemp is not loaded
            }
            hottest = Math.max(hottest, c);
            live.sensors.add(new Sensor(cpu, "Thread " + (i + 1) + " temperature", Kind.TEMPERATURE, c));
        }
        live.cpuTemperature = hottest > 0 ? Double.valueOf(hottest) : null;
        for (int i = 0; i < 8; i++) {
            Double c = temperature("hw.acpi.thermal.tz" + i + ".temperature");
            if (c == null) {
                break;
            }
            live.sensors.add(new Sensor("Motherboard", "Thermal zone " + i, Kind.TEMPERATURE, c));
            live.cpuTemperature = first(live.cpuTemperature, c);
        }
        byte[] boot = Sysctl.bytes("kern.boottime");
        if (boot != null && boot.length >= 8) {
            live.uptimeSeconds = System.currentTimeMillis() / 1000 - Sysctl.number(boot, 0, 8);
        }
    }

    /** The kernel stores tenths of a kelvin; the command prints "45.0C". */
    private Double temperature(String name) {
        byte[] raw = Sysctl.bytes(name);
        if (raw != null && raw.length == 4) {
            double c = Sysctl.number(raw, 0, 4) / 10.0 - 273.15;
            return c > 0 && c < 130 ? Double.valueOf(c) : null;
        }
        return Util.nativeAvailable() ? null : Util.parseDouble(Util.run("sysctl", "-n", name));
    }

    private static long[] numbers(String name) {
        byte[] b = Sysctl.bytes(name);
        if (b != null) {
            int word = "x86".equals(Util.architecture()) ? 4 : 8;
            long[] out = new long[b.length / word];
            for (int i = 0; i < out.length; i++) {
                out[i] = Sysctl.number(b, i * word, word);
            }
            return out;
        }
        String s = Util.run("sysctl", "-n", name).trim();
        if (!s.matches("\\d+( \\d+)+")) {
            return new long[0];
        }
        String[] p = s.split(" ");
        long[] out = new long[p.length];
        for (int i = 0; i < p.length; i++) {
            out[i] = Long.parseLong(p[i]);
        }
        return out;
    }

    private static long pages(String name) {
        Long v = Sysctl.number("vm.stats.vm." + name);
        return v == null ? 0 : v;
    }

    private void memoryLive(Hardware hw, Live live) {
        live.memoryTotal = hw.memory.totalBytes;
        Long page = Sysctl.number("hw.pagesize");
        long free = pages("v_free_count");
        if (page != null && free > 0 && live.memoryTotal != null) {
            Long arc = Sysctl.number("kstat.zfs.misc.arcstats.size"); // the ZFS cache looks "wired" but shrinks on demand
            long reclaimable = pages("v_inactive_count") + pages("v_laundry_count") + pages("v_cache_count");
            live.memoryCached = reclaimable * page + (arc == null ? 0 : arc);
            live.memoryAvailable = Math.min(live.memoryTotal, free * page + live.memoryCached);
            live.memoryUsed = live.memoryTotal - live.memoryAvailable;
        }
        String[] swap = Util.run("swapinfo", "-k").trim().split("\n");
        String[] last = swap[swap.length - 1].trim().split("\\s+");
        if (last.length >= 4 && last[1].matches("\\d+") && last[2].matches("\\d+")) {
            live.swapTotal = Long.parseLong(last[1]) * 1024;
            live.swapUsed = Long.parseLong(last[2]) * 1024;
        }
        String[] processes = Util.run("ps", "-ax", "-o", "pid").trim().split("\n");
        live.processes = processes.length > 1 ? processes.length - 1 : null;
    }

    /** OpenBSD gathers every sensor in one place: "hw.sensors.cpu0.temp0=45.00 degC". */
    private void openBsdSensors(Live live) {
        if (!System.getProperty("os.name", "").equals("OpenBSD")) {
            return;
        }
        for (String line : Util.run("sysctl", "hw.sensors").split("\n")) {
            String device = Util.find(line, "^hw\\.sensors\\.(\\w+)\\.");
            String name = Util.find(line, "^hw\\.sensors\\.\\w+\\.(\\w+)=");
            Double v = Util.parseDouble(line.substring(line.indexOf('=') + 1));
            Kind kind = line.contains(" degC") ? Kind.TEMPERATURE : line.contains(" RPM") ? Kind.FAN
                    : line.contains(" VDC") ? Kind.VOLTAGE : line.contains(" W") ? Kind.POWER : null;
            if (device != null && name != null && v != null && kind != null) {
                live.sensors.add(new Sensor(device, name, kind, v));
                if (kind == Kind.TEMPERATURE && device.startsWith("cpu")) {
                    live.cpuTemperature = first(live.cpuTemperature, v);
                }
            }
        }
    }

    private void drivesLive(String iostat, Hardware hw, Live live) {
        Map<String, Integer> column = new HashMap<String, Integer>();
        for (String line : iostat.split("\n")) {
            String[] p = line.trim().split("\\s+");
            if (p[0].equals("device")) {
                for (int i = 0; i < p.length; i++) {
                    column.put(p[i], i);
                }
                continue;
            }
            Integer r = column.get("kr/i");
            Integer w = column.get("kw/i");
            if (r == null || w == null || p.length <= Math.max(r, w)) {
                continue;
            }
            for (Hardware.Drive d : hw.drives) {
                if (d.id.equals(p[0])) {
                    live.drives.add(new Live.DriveLive(d.id, rates.perSecond("r" + d.id, Double.parseDouble(p[r]) * 1024),
                            rates.perSecond("w" + d.id, Double.parseDouble(p[w]) * 1024), null));
                }
            }
        }
    }

    private void batteryLive(Hardware hw, Live live) {
        if (hw.battery == null) {
            return;
        }
        Live.BatteryLive b = new Live.BatteryLive();
        Long percent = Sysctl.number("hw.acpi.battery.life");
        Long state = Sysctl.number("hw.acpi.battery.state");
        Long minutes = Sysctl.number("hw.acpi.battery.time");
        Long line = Sysctl.number("hw.acpi.acline");
        b.percent = percent == null || percent < 0 ? null : Double.valueOf(percent);
        b.charging = state == null ? null : Boolean.valueOf((state & 2) != 0);
        b.pluggedIn = line == null ? null : Boolean.valueOf(line == 1);
        b.secondsLeft = minutes == null || minutes < 0 ? null : Long.valueOf(minutes * 60);
        live.battery = b;
    }
}
