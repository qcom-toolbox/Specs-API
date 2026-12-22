package com.qcomtoolbox.specsapi.internal.windows;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.Sensor;
import com.qcomtoolbox.specsapi.Sensor.Kind;
import com.qcomtoolbox.specsapi.internal.Backend;
import com.qcomtoolbox.specsapi.internal.Edid;
import com.qcomtoolbox.specsapi.internal.Health;
import com.qcomtoolbox.specsapi.internal.Networks;
import com.qcomtoolbox.specsapi.internal.Nvml;
import com.qcomtoolbox.specsapi.internal.Rates;
import com.qcomtoolbox.specsapi.internal.Smbios;
import com.qcomtoolbox.specsapi.internal.Util;
import com.qcomtoolbox.specsapi.internal.Util.Task;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.io.File;
import java.net.NetworkInterface;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.qcomtoolbox.specsapi.internal.Util.attempt;
import static com.qcomtoolbox.specsapi.internal.Util.first;
import static com.qcomtoolbox.specsapi.internal.Util.pick;

/** Windows Vista to 11 through its own functions. No administrator rights and no driver of ours are involved. */
final class WindowsNative implements Backend {
    private static final String NT = "SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion";
    private static final String CPU0 = "HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0";
    private static final String CONTROL = "SYSTEM\\CurrentControlSet\\Control\\";
    private static final String ENUM = "SYSTEM\\CurrentControlSet\\Enum\\";
    private static final String DISPLAY_CLASS = CONTROL + "Class\\{4d36e968-e325-11ce-bfc1-08002be10318}\\";
    private static final String PCI_PROPERTIES = "3ab22e31-8264-4b4e-9af5-a8d2d8e33e62";

    private static final String LOAD = "\\Processor Information(*)\\% Processor Time";
    private static final String PERFORMANCE = "\\Processor Information(*)\\% Processor Performance";
    private static final String FREQUENCY = "\\Processor Information(*)\\Processor Frequency";
    private static final String GPU_ENGINE = "\\GPU Engine(*)\\Utilization Percentage";
    private static final String GPU_MEMORY = "\\GPU Adapter Memory(*)\\Dedicated Usage";
    private static final String ENERGY = "\\Energy Meter(*)\\Power";
    private static final String THERMAL = "\\Thermal Zone Information(*)\\High Precision Temperature";
    private static final String DISK_READ = "\\PhysicalDisk(*)\\Disk Read Bytes/sec";
    private static final String DISK_WRITE = "\\PhysicalDisk(*)\\Disk Write Bytes/sec";
    private static final String DISK_IDLE = "\\PhysicalDisk(*)\\% Idle Time";

    private final Rates rates = new Rates();
    private Nvml nvml;
    private Pdh pdh;
    private final Map<String, Double> lastLoad = new HashMap<String, Double>();
    private final Map<String, Double> lastPerformance = new HashMap<String, Double>();
    private String batteryPath;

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
        attempt("topology", new Task() {
            @Override
            public void run() {
                topology(hw.cpu);
            }
        });
        attempt("cpu features", new Task() {
            @Override
            public void run() {
                features(hw.cpu);
            }
        });
        attempt("smbios", new Task() {
            @Override
            public void run() {
                smbios(hw);
            }
        });
        attempt("memory", new Task() {
            @Override
            public void run() {
                Memory m = memoryStatus();
                hw.memory.totalBytes = m.getLong(8);
            }
        });
        attempt("gpus", new Task() {
            @Override
            public void run() {
                gpus(hw);
            }
        });
        attempt("nvml", new Task() {
            @Override
            public void run() {
                if (nvml == null) {
                    nvml = Nvml.open("nvml", System.getenv("ProgramFiles") + "\\NVIDIA Corporation\\NVSMI\\nvml.dll");
                }
                if (nvml != null) {
                    nvml.inventory(hw);
                    Map<Integer, String[]> memory = Nvapi.memory();
                    for (Hardware.Gpu g : hw.gpus) {
                        String[] m = memory.get(nvml.bus(hw, g));
                        if (m != null) {
                            g.memoryType = m[0];
                            g.memoryMaker = m[1];
                        }
                    }
                }
            }
        });
        attempt("drives", new Task() {
            @Override
            public void run() {
                drives(hw);
            }
        });
        attempt("volumes", new Task() {
            @Override
            public void run() {
                volumes(hw);
            }
        });
        attempt("networks", new Task() {
            @Override
            public void run() throws Exception {
                networks(hw);
            }
        });
        attempt("displays", new Task() {
            @Override
            public void run() {
                displays(hw);
            }
        });
        attempt("devices", new Task() {
            @Override
            public void run() {
                devices(hw, "PCI", "PCI");
                devices(hw, "USB", "USB");
                devices(hw, "HDAUDIO", "Audio");
            }
        });
        attempt("battery", new Task() {
            @Override
            public void run() {
                battery(hw);
            }
        });
        hw.notes.add("Windows only hands fan speeds, core voltages and per-core temperatures to kernel drivers. "
                + "If HWiNFO is running with \"Shared Memory Support\" on, its sensors appear here too.");
    }

    private void os(Hardware.Os os) {
        String product = Win.regString(NT, "ProductName");
        Long build = Util.parseLong(Win.regString(NT, "CurrentBuildNumber"));
        Long revision = Win.regNumber(NT, "UBR");
        // Windows 11 still introduces itself as Windows 10 in the registry.
        os.name = product != null && build != null && build >= 22000 ? product.replace("Windows 10", "Windows 11") : product;
        os.version = first(first(Win.regString(NT, "DisplayVersion"), Win.regString(NT, "ReleaseId")),
                Win.regString(NT, "CSDVersion"));
        os.build = build == null ? null : build + (revision == null ? "" : "." + revision);
        os.kernel = "NT " + System.getProperty("os.version");
        os.architecture = Util.architecture();
        os.hostname = System.getenv("COMPUTERNAME");
        os.installedEpochSeconds = Win.regNumber(NT, "InstallDate");
        os.displayServer = "Desktop Window Manager";
        Long secure = Win.regNumber(CONTROL + "SecureBoot\\State", "UEFISecureBootEnabled");
        os.secureBoot = secure == null ? null : Boolean.valueOf(secure == 1);
        IntByReference type = new IntByReference();
        try {
            if (Win.call("kernel32", "GetFirmwareType", type) != 0) {
                os.firmwareMode = pick(type.getValue(), 1, "Legacy BIOS", 2, "UEFI");
            }
        } catch (UnsatisfiedLinkError e) {
            os.firmwareMode = null; // before Windows 8
        }
        try {
            Memory tpm = Win.zeroed(16);
            os.tpm = Win.call("tbs", "Tbsi_GetDeviceInfo", 16, tpm) == 0
                    ? pick(tpm.getInt(4), 1, "TPM 1.2", 2, "TPM 2.0") : "None";
        } catch (UnsatisfiedLinkError e) {
            os.tpm = null;
        }
    }

    private void cpu(Hardware.Cpu c) {
        c.name = Win.regString(CPU0, "ProcessorNameString");
        c.vendor = Win.regString(CPU0, "VendorIdentifier");
        WindowsWmi.identify(first(Win.regString(CPU0, "Identifier"), ""), c);
        Long mhz = Win.regNumber(CPU0, "~MHz");
        c.baseHz = mhz == null ? null : Long.valueOf(Math.round(mhz / 100.0) * 100000000L);
        byte[] micro = Win.regBytes(CPU0, "Update Revision");
        if (micro != null && micro.length == 8) {
            // Intel keeps the revision in the upper half, AMD in the lower.
            int o = micro[4] == 0 && micro[5] == 0 && micro[6] == 0 && micro[7] == 0 ? 0 : 4;
            c.microcode = String.format("0x%X", (micro[o] & 0xFFL) | (micro[o + 1] & 0xFFL) << 8
                    | (micro[o + 2] & 0xFFL) << 16 | (micro[o + 3] & 0xFFL) << 24);
        }
    }

    private void topology(Hardware.Cpu c) {
        IntByReference size = new IntByReference();
        Win.call("kernel32", "GetLogicalProcessorInformationEx", 0xFFFF, null, size);
        Memory m = new Memory(size.getValue());
        if (Win.call("kernel32", "GetLogicalProcessorInformationEx", 0xFFFF, m, size) == 0) {
            return;
        }
        int cores = 0;
        int threads = 0;
        int packages = 0;
        TreeMap<Integer, Integer> classes = new TreeMap<Integer, Integer>();
        Map<String, int[]> cacheCount = new TreeMap<String, int[]>();
        for (int at = 0; at < size.getValue(); at += m.getInt(at + 4)) {
            int b = at + 8;
            switch (m.getInt(at)) {
                case 0:
                    cores++;
                    int groups = m.getShort(b + 22);
                    for (int g = 0; g < groups; g++) {
                        long mask = Win.P == 8 ? m.getLong(b + 24 + g * 16) : m.getInt(b + 24 + g * 12) & 0xFFFFFFFFL;
                        threads += Long.bitCount(mask);
                    }
                    int cls = m.getByte(b + 1);
                    Integer n = classes.get(cls);
                    classes.put(cls, n == null ? 1 : n + 1);
                    break;
                case 2:
                    String key = String.format("%d|%d|%012d|%d|%d", m.getByte(b), m.getInt(b + 8), m.getInt(b + 4),
                            m.getByte(b + 1) & 0xFF, m.getShort(b + 2));
                    int[] count = cacheCount.get(key);
                    if (count == null) {
                        cacheCount.put(key, count = new int[1]);
                    }
                    count[0]++;
                    break;
                case 3:
                    packages++;
                    break;
                default:
                    break;
            }
        }
        c.cores = cores;
        c.threads = threads;
        c.packages = packages;
        if (classes.size() > 1) {
            c.performanceCores = classes.lastEntry().getValue();
            c.efficiencyCores = cores - c.performanceCores;
        }
        for (Map.Entry<String, int[]> e : cacheCount.entrySet()) {
            String[] k = e.getKey().split("\\|");
            String type = pick(Integer.parseInt(k[1]), 0, "Unified", 1, "Instruction", 2, "Data");
            if (type != null) {
                int ways = Integer.parseInt(k[3]);
                c.caches.add(new Hardware.Cache(Integer.parseInt(k[0]), type, Long.parseLong(k[2]), e.getValue()[0],
                        ways == 0 || ways == 0xFF ? null : Integer.valueOf(ways), Integer.valueOf(k[4])));
            }
        }
    }

    private void features(Hardware.Cpu c) {
        boolean arm = "arm64".equals(Util.architecture());
        Object[] list = arm
                ? new Object[]{19, "NEON", 30, "AES", 31, "CRC32", 34, "LSE atomics", 43, "Dot product", 46, "SVE", 47, "SVE2"}
                : new Object[]{3, "MMX", 6, "SSE", 10, "SSE2", 13, "SSE3", 36, "SSSE3", 37, "SSE4.1", 38, "SSE4.2",
                39, "AVX", 40, "AVX2", 41, "AVX-512", 60, "BMI2", 28, "RDRAND", 12, "NX", 20, "SLAT"};
        for (int i = 0; i < list.length; i += 2) {
            if (Win.call("kernel32", "IsProcessorFeaturePresent", list[i]) != 0) {
                c.features.add((String) list[i + 1]);
            }
        }
        // Windows reports the firmware switch as off while its own hypervisor is holding it, so only "on" is certain.
        c.virtualization = Win.call("kernel32", "IsProcessorFeaturePresent", 21) != 0 ? Boolean.TRUE : null;
    }

    private void smbios(Hardware hw) {
        int provider = 0x52534D42; // 'RSMB'
        int size = Win.call("kernel32", "GetSystemFirmwareTable", provider, 0, null, 0);
        if (size <= 8) {
            return;
        }
        Memory m = new Memory(size);
        Win.call("kernel32", "GetSystemFirmwareTable", provider, 0, m, size);
        hw.board.smbiosVersion = m.getByte(1) + "." + m.getByte(2);
        Smbios.apply(m.getByteArray(8, Math.min(size - 8, m.getInt(4))), hw);
    }

    private static Memory memoryStatus() {
        Memory m = Win.zeroed(64);
        m.setInt(0, 64);
        Win.call("kernel32", "GlobalMemoryStatusEx", m);
        return m;
    }

    private void gpus(Hardware hw) {
        PointerByReference ref = new PointerByReference();
        if (Win.call("dxgi", "CreateDXGIFactory1", Win.guid("770aae78-f26f-4dba-a829-253c83d1b387"), ref) != 0) {
            return;
        }
        Pointer factory = ref.getValue();
        for (int i = 0; Win.com(factory, 12, i, ref) == 0; i++) {
            Pointer adapter = ref.getValue();
            Memory d = Win.zeroed(320);
            int sizes = 272;
            int luid = sizes + 3 * Win.P;
            if (Win.com(adapter, 10, d) == 0 && (d.getInt(luid + 8) & 2) == 0 && d.getInt(256) != 0x1414) {
                Hardware.Gpu g = new Hardware.Gpu();
                g.name = Util.clean(d.getWideString(0));
                g.vendorId = d.getInt(256);
                g.deviceId = d.getInt(260);
                g.subsystemId = d.getInt(264);
                g.revision = d.getInt(268);
                g.vendor = Util.gpuVendor(g.vendorId);
                g.vramBytes = size(d, sizes);
                g.sharedBytes = size(d, sizes + 2 * Win.P);
                g.id = String.format("luid_0x%08X_0x%08X", d.getInt(luid + 4), d.getInt(luid));
                direct3d(adapter, g);
                driver(g);
                boolean seen = false;
                for (Hardware.Gpu other : hw.gpus) {
                    seen |= other.id.equals(g.id);
                }
                if (!seen) {
                    hw.gpus.add(g);
                }
            }
            Win.release(adapter);
        }
        Win.release(factory);
    }

    private static long size(Memory m, long at) {
        return Win.P == 8 ? m.getLong(at) : m.getInt(at) & 0xFFFFFFFFL;
    }

    private void direct3d(Pointer adapter, Hardware.Gpu g) {
        try {
            int[] levels = {0xC200, 0xC100, 0xC000, 0xB100, 0xB000};
            for (int level : levels) {
                // With no place to put a device, this only answers whether one could be made.
                if (Win.call("d3d12", "D3D12CreateDevice", adapter, level,
                        Win.guid("189819f1-1db6-4b57-be54-1821339b85f7"), null) >= 0) {
                    g.api = "Direct3D 12 (feature level " + (level >> 12) + "_" + (level >> 8 & 15) + ")";
                    return;
                }
            }
        } catch (UnsatisfiedLinkError e) {
            g.api = null; // before Windows 10
        }
    }

    private void driver(Hardware.Gpu g) {
        String wanted = String.format("ven_%04x&dev_%04x", g.vendorId, g.deviceId);
        for (String key : Win.regKeys(DISPLAY_CLASS)) {
            String path = DISPLAY_CLASS + key;
            String match = key.matches("\\d{4}") ? Win.regString(path, "MatchingDeviceId") : null;
            if (match == null || !match.toLowerCase(Locale.ENGLISH).contains(wanted)) {
                continue;
            }
            g.driver = Win.regString(path, "ProviderName");
            g.driverVersion = Win.regString(path, "DriverVersion");
            String date = Win.regString(path, "DriverDate");
            Matcher m = Pattern.compile("(\\d+)-(\\d+)-(\\d{4})").matcher(date == null ? "" : date);
            if (m.matches()) {
                g.driverDate = String.format("%s-%02d-%02d", m.group(3), Integer.valueOf(m.group(1)), Integer.valueOf(m.group(2)));
            }
            return;
        }
    }

    private static Memory storageQuery(Win.Handle h, int property, int outSize) {
        Memory in = Win.zeroed(12);
        in.setInt(0, property);
        Memory out = Win.zeroed(outSize);
        return h.control(0x2D1400, in, out) ? out : null;
    }

    private void drives(Hardware hw) {
        for (int i = 0; i < 64; i++) {
            Win.Handle h = Win.Handle.open("\\\\.\\PhysicalDrive" + i, 0);
            if (h == null) {
                continue;
            }
            try {
                Memory m = storageQuery(h, 0, 1024);
                if (m == null) {
                    continue;
                }
                Hardware.Drive d = new Hardware.Drive();
                d.id = String.valueOf(i);
                d.vendor = field(m, 12);
                d.model = field(m, 16);
                d.firmware = field(m, 20);
                d.serial = field(m, 24);
                d.removable = m.getByte(10) != 0;
                d.bus = pick(m.getInt(28), 1, "SCSI", 2, "ATAPI", 3, "ATA", 4, "FireWire", 6, "Fibre Channel", 7, "USB",
                        8, "RAID", 9, "iSCSI", 10, "SAS", 11, "SATA", 12, "SD", 13, "MMC", 14, "Virtual", 15, "Virtual",
                        16, "Storage Spaces", 17, "NVMe", 18, "SCM", 19, "UFS");
                if ("Virtual".equals(d.bus) && d.model == null) {
                    continue;
                }
                Memory geometry = Win.zeroed(256);
                if (h.control(0x700A0, null, geometry)) {
                    d.bytes = geometry.getLong(24);
                }
                Memory seek = storageQuery(h, 7, 12);
                d.kind = seek != null ? seek.getByte(8) != 0 ? "HDD" : "SSD" : "NVMe".equals(d.bus) ? "SSD" : null;
                Memory trim = storageQuery(h, 8, 12);
                d.trim = trim == null ? null : Boolean.valueOf(trim.getByte(8) != 0);
                d.temperature = temperature(h);
                nvmeHealth(h, d);
                if (d.powerOnHours == null) {
                    Health.smartctl("/dev/pd" + i, d);
                }
                hw.drives.add(d);
            } finally {
                h.close();
            }
        }
    }

    private static String field(Memory m, int offsetAt) {
        int o = m.getInt(offsetAt);
        return o <= 0 || o >= m.size() ? null : Util.real(m.getString(o, "ISO-8859-1"));
    }

    private static Double temperature(Win.Handle h) {
        Memory t = storageQuery(h, 52, 256);
        if (t == null || t.getShort(12) == 0) {
            return null;
        }
        int c = t.getShort(26);
        return c <= 0 || c > 150 ? null : Double.valueOf(c);
    }

    private static void nvmeHealth(Win.Handle h, Hardware.Drive d) {
        Memory q = Win.zeroed(8 + 40 + 512);
        q.setInt(0, 50); // device protocol property
        q.setInt(8, 3);  // NVMe
        q.setInt(12, 2); // log page
        q.setInt(16, 2); // health
        q.setInt(24, 40);
        q.setInt(28, 512);
        if (h.control(0x2D1400, q, q)) {
            byte[] log = q.getByteArray(48, 512);
            if ((log[1] | log[2]) != 0) {
                Health.nvme(log, d);
            }
        }
    }

    private void volumes(Hardware hw) {
        for (File root : File.listRoots()) {
            String path = root.getPath();
            int type = Win.call("kernel32", "GetDriveTypeW", Win.w(path));
            if (type != 2 && type != 3 || root.getTotalSpace() == 0) {
                continue;
            }
            Hardware.Volume v = new Hardware.Volume();
            v.mount = path;
            v.totalBytes = root.getTotalSpace();
            v.freeBytes = root.getUsableSpace();
            Memory label = Win.zeroed(524);
            Memory fs = Win.zeroed(524);
            if (Win.call("kernel32", "GetVolumeInformationW", Win.w(path), label, 261, null, null, null, fs, 261) != 0) {
                v.label = Util.clean(label.getWideString(0));
                v.fileSystem = Util.clean(fs.getWideString(0));
            }
            Win.Handle h = Win.Handle.open("\\\\.\\" + path.substring(0, 2), 0);
            if (h != null) {
                Memory extents = Win.zeroed(256);
                if (h.control(0x560000, null, extents) && extents.getInt(0) > 0) {
                    v.driveId = String.valueOf(extents.getInt(8));
                }
                h.close();
            }
            hw.volumes.add(v);
        }
    }

    private interface RowVisitor {
        void row(Pointer table, long at) throws Exception;
    }

    private static void interfaces(RowVisitor visitor) throws Exception {
        PointerByReference ref = new PointerByReference();
        if (Win.call("iphlpapi", "GetIfTable2", ref) != 0) {
            return;
        }
        Pointer table = ref.getValue();
        try {
            int count = table.getInt(0);
            for (int i = 0; i < count; i++) {
                long at = 8 + i * 1352L;
                int type = table.getInt(at + 1128);
                boolean filter = (table.getByte(at + 1152) & 2) != 0;
                // Loopback, tunnels and the filter layers Windows stacks on each adapter are not adapters.
                if (!filter && type != 24 && type != 131) {
                    visitor.row(table, at);
                }
            }
        } finally {
            Win.call("iphlpapi", "FreeMibTable", table);
        }
    }

    private void networks(final Hardware hw) throws Exception {
        final Map<Integer, NetworkInterface> byIndex = new HashMap<Integer, NetworkInterface>();
        final Map<String, NetworkInterface> byMac = new HashMap<String, NetworkInterface>();
        for (NetworkInterface n : java.util.Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (n.getInetAddresses().hasMoreElements()) {
                byMac.put(String.valueOf(Networks.mac(n.getHardwareAddress())), n);
                try {
                    // Java 7 added getIndex(); on Java 6 the MAC address has to do.
                    byIndex.put((Integer) NetworkInterface.class.getMethod("getIndex").invoke(n), n);
                } catch (NoSuchMethodException e) {
                    continue;
                }
            }
        }
        interfaces(new RowVisitor() {
            @Override
            public void row(Pointer t, long at) {
                boolean hardware = (t.getByte(at + 1152) & 1) != 0;
                boolean up = t.getInt(at + 1156) == 1;
                if (!hardware && !byIndex.isEmpty() && !byIndex.containsKey(t.getInt(at + 8))) {
                    return; // plumbing: a virtual adapter without an address does nothing visible
                }
                Hardware.Network n = new Hardware.Network();
                n.id = String.valueOf(t.getInt(at + 8));
                n.name = Util.clean(t.getWideString(at + 28));
                n.description = Util.clean(t.getWideString(at + 542));
                int type = t.getInt(at + 1128);
                int medium = t.getInt(at + 1140);
                n.kind = !hardware ? "Virtual" : medium == 10 ? "Bluetooth"
                        : pick(type, 6, "Ethernet", 71, "Wi-Fi", 243, "Cellular", 244, "Cellular", 23, "VPN", 53, "Virtual");
                n.mac = Networks.mac(t.getByteArray(at + 1060, 6));
                n.mtu = t.getInt(at + 1124);
                n.connected = up;
                long speed = t.getLong(at + 1192);
                n.bitsPerSecond = !up || speed <= 0 ? null : speed;
                NetworkInterface j = byIndex.get(t.getInt(at + 8));
                if (j == null && byIndex.isEmpty() && n.mac != null) {
                    j = byMac.get(n.mac);
                }
                if (j != null) {
                    Networks.addresses(j, n);
                }
                hw.networks.add(n);
            }
        });
    }

    private void displays(Hardware hw) {
        for (int i = 0; ; i++) {
            Memory adapter = Win.zeroed(840);
            adapter.setInt(0, 840);
            if (Win.call("user32", "EnumDisplayDevicesW", null, i, adapter, 0) == 0) {
                break;
            }
            int flags = adapter.getInt(324);
            if ((flags & 1) == 0) {
                continue; // not part of the desktop
            }
            String name = adapter.getWideString(4);
            Hardware.Display d = new Hardware.Display();
            d.primary = (flags & 4) != 0;
            Memory mode = Win.zeroed(220);
            mode.setShort(68, (short) 220);
            if (Win.call("user32", "EnumDisplaySettingsExW", Win.w(name), -1, mode, 0) != 0) {
                d.bitsPerPixel = mode.getInt(168);
                d.width = mode.getInt(172);
                d.height = mode.getInt(176);
                d.refreshHz = mode.getInt(184) <= 1 ? null : Double.valueOf(mode.getInt(184));
            }
            Memory monitor = Win.zeroed(840);
            monitor.setInt(0, 840);
            if (Win.call("user32", "EnumDisplayDevicesW", Win.w(name), 0, monitor, 1) != 0) {
                // \\?\DISPLAY#GSM5B7F#5&1234#{guid} points at the registry key that keeps the monitor's EDID.
                String[] id = monitor.getWideString(328).split("#");
                if (id.length >= 3) {
                    Edid.apply(Win.regBytes(ENUM + "DISPLAY\\" + id[1] + "\\" + id[2] + "\\Device Parameters", "EDID"), d);
                }
                d.name = first(d.name, Util.clean(monitor.getWideString(68)));
            }
            hw.displays.add(d);
        }
    }

    /**
     * Driver texts read "@file.inf,%key%;Some name", and sometimes "...;%1 controller %2;(AMD,3.10)" with the
     * values for the blanks at the end.
     */
    static String driverText(String s) {
        if (s == null || !s.startsWith("@")) {
            return Util.clean(s);
        }
        String[] parts = s.split(";", 3);
        if (parts.length < 2) {
            return null;
        }
        String text = parts[1];
        if (parts.length == 3 && parts[2].startsWith("(") && parts[2].endsWith(")") && text.contains("%1")) {
            String[] values = parts[2].substring(1, parts[2].length() - 1).split(",");
            for (int i = 0; i < values.length; i++) {
                text = text.replace("%" + (i + 1), values[i]);
            }
        }
        return Util.clean(text);
    }

    /** Set-up class names, in words. */
    private static String category(String cls) {
        String[] names = {"Display", "Graphics", "Net", "Network", "MEDIA", "Audio and media", "SCSIAdapter", "Storage",
                "HDC", "Storage", "USB", "USB", "USBDevice", "USB", "HIDClass", "Input", "Keyboard", "Keyboard", "Mouse", "Mouse",
                "DiskDrive", "Drive", "WPD", "Portable device", "Camera", "Camera", "Image", "Camera or scanner",
                "AudioEndpoint", "Audio", "Ports", "Serial port", "SecurityDevices", "Security", "SoftwareDevice", "Software"};
        for (int i = 0; i < names.length; i += 2) {
            if (names[i].equalsIgnoreCase(cls)) {
                return names[i + 1];
            }
        }
        return cls;
    }

    private void devices(Hardware hw, String enumerator, String bus) {
        for (String id : Win.presentDevices(enumerator)) {
            String path = ENUM + id;
            String name = first(driverText(Win.regString(path, "FriendlyName")), driverText(Win.regString(path, "DeviceDesc")));
            String guid = Win.regString(path, "ClassGUID");
            String category = guid == null ? null : category(Win.regString(CONTROL + "Class\\" + guid, "Class"));
            String link = null;
            if (bus.equals("PCI")) {
                try {
                    link = Util.pcie(Win.deviceProperty(id, PCI_PROPERTIES, 9), Win.deviceProperty(id, PCI_PROPERTIES, 10));
                    String max = Util.pcie(Win.deviceProperty(id, PCI_PROPERTIES, 11), Win.deviceProperty(id, PCI_PROPERTIES, 12));
                    pciLinks(hw, id, link, max);
                    if (link != null && max != null && !link.equals(max)) {
                        link = link + " (max " + max.substring(5) + ")";
                    }
                } catch (UnsatisfiedLinkError e) {
                    link = null; // before Windows 7
                }
            }
            hw.devices.add(new Hardware.Device(bus, name, driverText(Win.regString(path, "Mfg")), category, id,
                    Win.regString(path, "Service"), link));
        }
    }

    /** Gives a graphics card the link its slot negotiated, when its own driver did not say. */
    private static void pciLinks(Hardware hw, String id, String link, String max) {
        Hardware.Gpu probe = new Hardware.Gpu();
        WindowsWmi.pciIds(id, probe);
        for (Hardware.Gpu g : hw.gpus) {
            if (g.pcieCurrent == null && g.vendorId.equals(probe.vendorId) && g.deviceId.equals(probe.deviceId)) {
                g.pcieCurrent = link;
                g.pcieMax = max;
            }
        }
    }

    private void battery(Hardware hw) {
        Memory power = Win.zeroed(12);
        if (Win.call("kernel32", "GetSystemPowerStatus", power) == 0 || (power.getByte(1) & 0xFF) >= 128) {
            return;
        }
        hw.battery = new Hardware.Battery();
        Memory cls = Win.guid("72631e54-78a4-11d0-bcf7-00aa00b7b32a");
        IntByReference size = new IntByReference();
        if (Win.call("cfgmgr32", "CM_Get_Device_Interface_List_SizeW", size, cls, null, 0) != 0) {
            return;
        }
        Memory list = Win.zeroed(size.getValue() * 2L + 4);
        Win.call("cfgmgr32", "CM_Get_Device_Interface_ListW", cls, null, list, size.getValue(), 0);
        for (String path : Win.multi(list)) {
            Win.Handle h = Win.Handle.open(path, 0xC0000000);
            if (h == null) {
                continue;
            }
            try {
                Integer tag = batteryTag(h);
                Memory query = Win.zeroed(12);
                Memory info = Win.zeroed(36);
                if (tag == null) {
                    continue;
                }
                query.setInt(0, tag);
                if (h.control(0x294044, query, info)) {
                    batteryPath = path;
                    String chemistry = Util.clean(Util.latin1(info.getByteArray(8, 4), 0, 4));
                    hw.battery.chemistry = chemistry == null ? null : chemistry.toUpperCase().startsWith("LI") ? "Li-ion" : chemistry;
                    if ((info.getInt(0) & 0x40000000) == 0) { // not in relative units
                        hw.battery.designWh = info.getInt(12) / 1000.0;
                        hw.battery.fullWh = info.getInt(16) / 1000.0;
                    }
                    hw.battery.cycles = info.getInt(32) == 0 ? null : info.getInt(32);
                }
                hw.battery.name = batteryText(h, tag, 4);
                hw.battery.manufacturer = batteryText(h, tag, 6);
                return;
            } finally {
                h.close();
            }
        }
    }

    private static Integer batteryTag(Win.Handle h) {
        Memory tag = Win.zeroed(4);
        return h.control(0x294040, Win.zeroed(4), tag) && tag.getInt(0) != 0 ? Integer.valueOf(tag.getInt(0)) : null;
    }

    private static String batteryText(Win.Handle h, int tag, int what) {
        Memory q = Win.zeroed(12);
        q.setInt(0, tag);
        q.setInt(4, what);
        Memory out = Win.zeroed(512);
        return h.control(0x294044, q, out) ? Util.real(out.getWideString(0)) : null;
    }

    // ------------------------------------------------------------------ live

    @Override
    public void poll(final Hardware hw, final Live live) {
        attempt("counters", new Task() {
            @Override
            public void run() {
                if (pdh == null) {
                    pdh = new Pdh(LOAD, PERFORMANCE, FREQUENCY, GPU_ENGINE, GPU_MEMORY, ENERGY, THERMAL,
                            DISK_READ, DISK_WRITE, DISK_IDLE);
                } else {
                    pdh.collect();
                    counters(hw, live);
                }
            }
        });
        attempt("memory", new Task() {
            @Override
            public void run() {
                memory(live);
            }
        });
        attempt("gpu sensors", new Task() {
            @Override
            public void run() {
                gpuSensors(hw, live);
            }
        });
        attempt("nvml", new Task() {
            @Override
            public void run() {
                if (nvml != null) {
                    nvml.poll(hw, live);
                }
            }
        });
        attempt("network", new Task() {
            @Override
            public void run() throws Exception {
                interfaces(new RowVisitor() {
                    @Override
                    public void row(Pointer t, long at) {
                        String id = String.valueOf(t.getInt(at + 8));
                        live.networks.add(new Live.NetworkLive(id, rates.perSecond("in" + id, t.getLong(at + 1208)),
                                rates.perSecond("out" + id, t.getLong(at + 1280))));
                    }
                });
            }
        });
        attempt("drive temperatures", new Task() {
            @Override
            public void run() {
                driveTemperatures(hw, live);
            }
        });
        attempt("battery", new Task() {
            @Override
            public void run() {
                if (hw.battery != null) {
                    batteryLive(live);
                }
            }
        });
        attempt("HWiNFO", new Task() {
            @Override
            public void run() {
                HwinfoBridge.read(live);
            }
        });
    }

    private void counters(Hardware hw, Live live) {
        Map<String, Double> load = threads(pdh.values(LOAD));
        Map<String, Double> performance = threads(pdh.values(PERFORMANCE));
        Map<String, Double> frequency = threads(pdh.values(FREQUENCY));
        fillGaps(load, lastLoad);
        fillGaps(performance, lastPerformance);
        live.threadLoads = new double[load.size()];
        double sum = 0;
        int i = 0;
        for (Double v : load.values()) {
            sum += live.threadLoads[i++] = Math.max(0, Math.min(100, v));
        }
        live.cpuLoad = load.isEmpty() ? null : Double.valueOf(sum / load.size());
        if (!performance.isEmpty() && performance.keySet().equals(frequency.keySet())) {
            // Performance is how far above or below the nominal clock a thread really ran.
            live.threadHz = new double[performance.size()];
            double max = 0;
            i = 0;
            for (Map.Entry<String, Double> e : performance.entrySet()) {
                live.threadHz[i] = frequency.get(e.getKey()) * 1e6 * e.getValue() / 100;
                max = Math.max(max, live.threadHz[i++]);
            }
            live.cpuHz = max > 0 ? Double.valueOf(max) : null;
        }

        for (Hardware.Gpu g : hw.gpus) {
            Live.GpuLive l = live.gpu(g.id);
            Map<String, Double> engines = new HashMap<String, Double>();
            for (Map.Entry<String, Double> e : pdh.values(GPU_ENGINE).entrySet()) {
                if (e.getKey().contains(g.id)) {
                    String engine = e.getKey().substring(e.getKey().indexOf("_phys_"));
                    Double before = engines.get(engine);
                    engines.put(engine, e.getValue() + (before == null ? 0 : before));
                }
            }
            for (Double v : engines.values()) {
                l.load = Math.min(100, Math.max(l.load == null ? 0 : l.load, v)); // the busiest engine, like Task Manager
            }
            for (Map.Entry<String, Double> e : pdh.values(GPU_MEMORY).entrySet()) {
                if (e.getKey().contains(g.id)) {
                    l.memoryUsed = (l.memoryUsed == null ? 0 : l.memoryUsed) + e.getValue().longValue();
                }
            }
        }

        Map<Integer, Double> coreWatts = new TreeMap<Integer, Double>();
        for (Map.Entry<String, Double> e : pdh.values(ENERGY).entrySet()) {
            double watts = e.getValue() / 1000;
            if (e.getKey().equals("_Total") || watts <= 0 || watts > 5000) {
                continue;
            }
            if (e.getKey().toUpperCase(Locale.ENGLISH).matches("RAPL_PACKAGE\\d+_PKG")) {
                live.cpuWatts = (live.cpuWatts == null ? 0 : live.cpuWatts) + watts;
            } else {
                String core = Util.find(e.getKey(), "(?i)_Core(\\d+)_CORE$");
                if (core != null) {
                    coreWatts.put(Integer.valueOf(core), watts);
                } else {
                    live.sensors.add(new Sensor("Energy meter", e.getKey().replace('_', ' '), Kind.POWER, watts));
                }
            }
        }
        for (Map.Entry<Integer, Double> e : coreWatts.entrySet()) {
            live.sensors.add(new Sensor(first(hw.cpu.name, "Processor"), "Core " + (e.getKey() + 1) + " power", Kind.POWER, e.getValue()));
        }
        for (Map.Entry<String, Double> e : pdh.values(THERMAL).entrySet()) {
            double c = e.getValue() / 10 - 273.15;
            // Boards without a real thermometer answer exactly 290 K for ever.
            if (c > 1 && c < 130 && Math.round(e.getValue()) != 2900) {
                live.sensors.add(new Sensor("Motherboard", "Thermal zone " + e.getKey().replaceAll(".*\\.", ""), Kind.TEMPERATURE, c));
            }
        }
        Map<String, Double> read = pdh.values(DISK_READ);
        Map<String, Double> write = pdh.values(DISK_WRITE);
        Map<String, Double> idle = pdh.values(DISK_IDLE);
        for (Map.Entry<String, Double> e : read.entrySet()) {
            String id = Util.find(e.getKey(), "^(\\d+)");
            if (id != null) {
                Double w = write.get(e.getKey());
                Double free = idle.get(e.getKey());
                live.drives.add(new Live.DriveLive(id, e.getValue(), w == null ? 0 : w,
                        free == null ? null : Double.valueOf(Math.max(0, Math.min(100, 100 - free)))));
            }
        }
    }

    /** Keeps "group,number" instances and puts them in processor order. */
    /** Windows now and then rejects one thread's sample; its previous one keeps the others in their places. */
    private static void fillGaps(Map<String, Double> now, Map<String, Double> last) {
        if (now.isEmpty()) {
            return;
        }
        last.putAll(now);
        now.putAll(last);
    }

    private static Map<String, Double> threads(Map<String, Double> all) {
        Map<String, Double> out = new TreeMap<String, Double>(new java.util.Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return Util.naturalCompare(a, b);
            }
        });
        for (Map.Entry<String, Double> e : all.entrySet()) {
            if (e.getKey().matches("\\d+,\\d+")) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private void memory(Live live) {
        Memory m = memoryStatus();
        live.memoryTotal = m.getLong(8);
        live.memoryAvailable = m.getLong(16);
        live.memoryUsed = live.memoryTotal - live.memoryAvailable;
        live.uptimeSeconds = Win.function("kernel32", "GetTickCount64").invokeLong(new Object[0]) / 1000;
        int p = Win.P;
        int size = 4 + (p - 4) + 10 * p + 12 + (p == 8 ? 4 : 0);
        Memory i = Win.zeroed(size);
        i.setInt(0, size);
        if (Win.call("psapi", "GetPerformanceInfo", i, size) != 0) {
            long page = size(i, p * 10L);
            live.memoryCached = size(i, p * 6L) * page;
            live.processes = i.getInt(p * 11L + 4);
            live.threads = i.getInt(p * 11L + 8);
            long commitTotal = size(i, p) * page;
            long commitLimit = size(i, p * 2L) * page;
            live.swapTotal = Math.max(0, commitLimit - live.memoryTotal);
            live.sensors.add(new Sensor("Memory", "Committed", Kind.LOAD, commitTotal * 100.0 / commitLimit));
        }
    }

    /** Temperature, fan and memory clock as the graphics driver reports them to Windows, whatever the brand. */
    private void gpuSensors(Hardware hw, Live live) {
        for (Hardware.Gpu g : hw.gpus) {
            Live.GpuLive l = live.gpu(g.id);
            String[] parts = g.id.split("_0x");
            Memory open = Win.zeroed(12);
            open.setInt(0, (int) Long.parseLong(parts[2], 16));
            open.setInt(4, (int) Long.parseLong(parts[1], 16));
            if (Win.call("gdi32", "D3DKMTOpenAdapterFromLuid", open) != 0) {
                continue;
            }
            Memory data = Win.zeroed(64);
            Memory query = Win.zeroed(8 + Win.P * 2L);
            query.setInt(0, open.getInt(8));
            query.setInt(4, 62); // adapter performance data
            query.setPointer(8, data);
            query.setInt(8 + Win.P, 64);
            if (Win.call("gdi32", "D3DKMTQueryAdapterInfo", query) == 0) {
                int decidegrees = data.getInt(56);
                l.temperature = decidegrees > 0 && decidegrees < 1500 ? Double.valueOf(decidegrees / 10.0) : null;
                l.fanRpm = data.getInt(48) > 0 ? Double.valueOf(data.getInt(48)) : null;
                l.memoryHz = data.getLong(8) > 0 ? Double.valueOf(data.getLong(8)) : null;
            }
            Memory close = Win.zeroed(4);
            close.setInt(0, open.getInt(8));
            Win.call("gdi32", "D3DKMTCloseAdapter", close);
        }
    }

    private void driveTemperatures(Hardware hw, Live live) {
        for (Hardware.Drive d : hw.drives) {
            if (d.temperature == null) {
                continue;
            }
            Win.Handle h = Win.Handle.open("\\\\.\\PhysicalDrive" + d.id, 0);
            if (h != null) {
                Double t = temperature(h);
                h.close();
                if (t != null) {
                    live.sensors.add(new Sensor(d.model == null ? "Drive " + d.id : d.model + " (disk " + d.id + ")",
                            "Temperature", Kind.TEMPERATURE, t));
                }
            }
        }
    }

    private void batteryLive(Live live) {
        Memory m = Win.zeroed(12);
        Win.call("kernel32", "GetSystemPowerStatus", m);
        Live.BatteryLive b = new Live.BatteryLive();
        live.battery = b;
        int percent = m.getByte(2) & 0xFF;
        b.percent = percent > 100 ? null : Double.valueOf(percent);
        b.pluggedIn = m.getByte(0) == 1;
        b.charging = (m.getByte(1) & 8) != 0;
        b.secondsLeft = m.getInt(4) < 0 ? null : Long.valueOf(m.getInt(4));
        Win.Handle h = batteryPath == null ? null : Win.Handle.open(batteryPath, 0xC0000000);
        if (h != null) {
            Integer tag = batteryTag(h);
            Memory wait = Win.zeroed(20);
            Memory status = Win.zeroed(16);
            if (tag != null) {
                wait.setInt(0, tag);
                if (h.control(0x29404C, wait, status)) {
                    b.volts = status.getInt(8) <= 0 ? null : Double.valueOf(status.getInt(8) / 1000.0);
                    b.watts = status.getInt(12) == 0x80000000 ? null : Double.valueOf(status.getInt(12) / 1000.0);
                }
            }
            h.close();
        }
    }
}
