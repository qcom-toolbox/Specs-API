package com.qcomtoolbox.specsapi.internal.linux;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.Sensor;
import com.qcomtoolbox.specsapi.Sensor.Kind;
import com.qcomtoolbox.specsapi.internal.Backend;
import com.qcomtoolbox.specsapi.internal.CpuNames;
import com.qcomtoolbox.specsapi.internal.Edid;
import com.qcomtoolbox.specsapi.internal.Health;
import com.qcomtoolbox.specsapi.internal.LoadTracker;
import com.qcomtoolbox.specsapi.internal.Networks;
import com.qcomtoolbox.specsapi.internal.NvidiaSmi;
import com.qcomtoolbox.specsapi.internal.Nvml;
import com.qcomtoolbox.specsapi.internal.PciIds;
import com.qcomtoolbox.specsapi.internal.Rates;
import com.qcomtoolbox.specsapi.internal.Smbios;
import com.qcomtoolbox.specsapi.internal.Util;
import com.qcomtoolbox.specsapi.internal.Util.Task;

import java.io.File;
import java.io.IOException;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.qcomtoolbox.specsapi.internal.Util.attempt;
import static com.qcomtoolbox.specsapi.internal.Util.first;
import static com.qcomtoolbox.specsapi.internal.Util.list;
import static com.qcomtoolbox.specsapi.internal.Util.read;
import static com.qcomtoolbox.specsapi.internal.Util.readLong;

/**
 * Linux, by reading what the kernel publishes under /proc and /sys. Kernels before 2.6 have no /sys,
 * so the older /proc files stand in where they exist. No commands are needed for the essentials.
 */
public final class LinuxBackend implements Backend {
    private final File root;
    private final boolean real;
    private final LoadTracker load = new LoadTracker();
    private final Rates rates = new Rates();
    private final NvidiaSmi smi = new NvidiaSmi();
    private Nvml nvml;

    /** @param root normally "/"; tests point it at a copy of another machine's files */
    public LinuxBackend(File root) {
        this.root = root;
        this.real = root.getPath().equals(File.separator);
    }

    private File f(String path) {
        return new File(root, path);
    }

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
        attempt("board", new Task() {
            @Override
            public void run() {
                board(hw);
            }
        });
        attempt("memory", new Task() {
            @Override
            public void run() {
                hw.memory.totalBytes = meminfo().get("MemTotal");
            }
        });
        attempt("pci", new Task() {
            @Override
            public void run() {
                pci(hw);
            }
        });
        attempt("usb", new Task() {
            @Override
            public void run() {
                usb(hw);
            }
        });
        attempt("nvidia", new Task() {
            @Override
            public void run() {
                nvidia(hw);
            }
        });
        attempt("displays", new Task() {
            @Override
            public void run() {
                displays(hw);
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
        attempt("battery", new Task() {
            @Override
            public void run() {
                battery(hw);
            }
        });
    }

    private void os(Hardware.Os os) {
        String release = Util.text(f("etc/os-release"));
        if (release.length() == 0) {
            release = Util.text(f("usr/lib/os-release"));
        }
        os.name = unquote(Util.find(release, "^NAME=(.*)$"));
        os.version = unquote(first(Util.find(release, "^VERSION=(.*)$"), Util.find(release, "^BUILD_ID=(.*)$")));
        if (os.name == null) {
            // Distributions older than os-release (2012) each left a file of their own.
            String[] files = {"etc/redhat-release", "etc/SuSE-release", "etc/slackware-version", "etc/gentoo-release",
                    "etc/mandrake-release"};
            for (String file : files) {
                String text = Util.text(f(file)).trim();
                if (os.name == null && text.length() > 0) {
                    os.name = Util.clean(text.split("\n")[0]);
                }
            }
            String lsb = Util.text(f("etc/lsb-release"));
            os.name = first(os.name, unquote(Util.find(lsb, "^DISTRIB_DESCRIPTION=(.*)$")));
            String debian = read(f("etc/debian_version"));
            os.name = first(first(os.name, debian == null ? null : "Debian " + debian), "Linux");
        }
        os.kernel = first(read(f("proc/sys/kernel/osrelease")), System.getProperty("os.version"));
        os.hostname = read(f("proc/sys/kernel/hostname"));
        os.architecture = Util.architecture();
        if (real) {
            os.desktop = Util.clean(System.getenv("XDG_CURRENT_DESKTOP"));
            os.displayServer = System.getenv("WAYLAND_DISPLAY") != null ? "Wayland" : System.getenv("DISPLAY") != null ? "X11" : null;
        }
        if (f("sys").isDirectory()) {
            boolean uefi = f("sys/firmware/efi").isDirectory();
            os.firmwareMode = uefi ? "UEFI" : "x64".equals(os.architecture) || "x86".equals(os.architecture) ? "Legacy BIOS" : null;
            byte[] secure = Util.bytes(f("sys/firmware/efi/efivars/SecureBoot-8be4df61-93ca-11d2-aa0d-00e098032b8c"));
            os.secureBoot = secure.length == 5 ? Boolean.valueOf(secure[4] == 1) : null;
            String tpm = read(f("sys/class/tpm/tpm0/tpm_version_major"));
            os.tpm = tpm == null ? null : tpm.equals("2") ? "TPM 2.0" : "TPM 1.2";
        }
        if (os.kernel != null && os.kernel.toLowerCase().contains("microsoft")) {
            os.hypervisor = "Windows Subsystem for Linux";
        }
    }

    private static String unquote(String s) {
        return s == null ? null : Util.clean(s.replaceAll("^[\"']|[\"']$", ""));
    }

    private List<Map<String, String>> cpuinfo() {
        List<Map<String, String>> out = new ArrayList<Map<String, String>>();
        Map<String, String> tail = new LinkedHashMap<String, String>();
        for (String block : Util.text(f("proc/cpuinfo")).split("\n\\s*\n")) {
            Map<String, String> m = new LinkedHashMap<String, String>();
            for (String line : block.split("\n")) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    m.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
                }
            }
            if (m.containsKey("processor")) {
                out.add(m);
            } else {
                tail.putAll(m); // ARM boards describe themselves in a last block
            }
        }
        if (out.isEmpty() && !tail.isEmpty()) {
            out.add(tail);
        } else if (!out.isEmpty()) {
            for (Map.Entry<String, String> e : tail.entrySet()) {
                if (!out.get(0).containsKey(e.getKey())) {
                    out.get(0).put(e.getKey(), e.getValue());
                }
            }
        }
        return out;
    }

    private void cpu(Hardware.Cpu c) {
        List<Map<String, String>> info = cpuinfo();
        Map<String, String> a = info.isEmpty() ? new LinkedHashMap<String, String>() : info.get(0);
        c.vendor = a.get("vendor_id");
        c.name = first(Util.real(a.get("model name")), first(Util.real(a.get("cpu model")), Util.real(a.get("cpu"))));
        c.family = Util.parseInt(a.get("cpu family"));
        c.model = Util.parseInt(a.get("model"));
        c.stepping = Util.parseInt(a.get("stepping"));
        c.microcode = a.get("microcode");
        if (a.containsKey("CPU part")) {
            arm(c, info);
        }
        soc(c, first(a.get("Hardware"), a.get("system type")));
        c.threads = info.isEmpty() ? null : Integer.valueOf(info.size());

        Set<String> cores = new HashSet<String>();
        Set<String> packages = new HashSet<String>();
        File cpus = f("sys/devices/system/cpu");
        for (File cpu : list(cpus)) {
            if (!cpu.getName().matches("cpu\\d+")) {
                continue;
            }
            String pkg = read(cpu, "topology/physical_package_id");
            String siblings = first(read(cpu, "topology/thread_siblings_list"), read(cpu, "topology/thread_siblings"));
            if (siblings != null) {
                cores.add(siblings);
                packages.add(pkg);
            }
        }
        if (cores.isEmpty()) {
            for (Map<String, String> p : info) {
                if (p.containsKey("core id")) {
                    cores.add(p.get("physical id") + "/" + p.get("core id"));
                    packages.add(p.get("physical id"));
                }
            }
        }
        if (cores.isEmpty() && info.size() == 1) {
            cores.add("0");
            packages.add("0");
        }
        c.cores = cores.isEmpty() ? null : Integer.valueOf(cores.size());
        c.packages = packages.isEmpty() ? null : Integer.valueOf(packages.size());

        hybrid(c, cpus);
        c.maxHz = kilohertz(new File(cpus, "cpu0/cpufreq/cpuinfo_max_freq"));
        for (File cpu : list(cpus)) {
            Long max = kilohertz(new File(cpu, "cpufreq/cpuinfo_max_freq"));
            c.maxHz = max != null && (c.maxHz == null || max > c.maxHz) ? max : c.maxHz;
        }
        c.baseHz = kilohertz(new File(cpus, "cpu0/cpufreq/base_frequency"));
        if (c.baseHz == null) {
            Double ghz = Util.parseDouble(Util.find(a.get("model name"), "@ ([\\d.]+)GHz"));
            c.baseHz = ghz == null ? null : Long.valueOf(Math.round(ghz * 1e9));
        }
        if (c.baseHz == null && !new File(cpus, "cpu0/cpufreq").isDirectory()) {
            // Without frequency scaling the clock is constant, so the current one is the base one.
            Double mhz = Util.parseDouble(a.get("cpu MHz"));
            c.baseHz = mhz == null ? null : Long.valueOf(Math.round(mhz * 1e6));
        }
        caches(c, cpus);
        String flags = first(a.get("flags"), a.get("Features"));
        if (flags != null) {
            features(c, " " + flags + " ");
        }
    }

    private static Long kilohertz(File file) {
        Long khz = Util.parseLong(read(file));
        return khz == null ? null : Long.valueOf(khz * 1000);
    }

    private void arm(Hardware.Cpu c, List<Map<String, String>> info) {
        Map<String, Integer> kinds = new LinkedHashMap<String, Integer>();
        for (Map<String, String> p : info) {
            Long implementer = Util.parseLong(p.get("CPU implementer"));
            Long part = Util.parseLong(p.get("CPU part"));
            String name = implementer == null || part == null ? null : CpuNames.armPart(implementer.intValue(), part.intValue());
            if (name != null) {
                Integer n = kinds.get(name);
                kinds.put(name, n == null ? 1 : n + 1);
            }
            c.vendor = first(c.vendor, implementer == null ? null : Util.pick(implementer.intValue(), 0x41, "ARM", 0x51,
                    "Qualcomm", 0x61, "Apple", 0x4E, "NVIDIA", 0xC0, "Ampere", 0x48, "HiSilicon", 0x42, "Broadcom"));
        }
        StringBuilder cores = new StringBuilder();
        for (Map.Entry<String, Integer> e : kinds.entrySet()) {
            cores.append(cores.length() == 0 ? "" : " + ").append(kinds.size() == 1 ? "" : e.getValue() + "x ").append(e.getKey());
        }
        c.microarchitecture = cores.length() == 0 ? null : cores.toString();
    }

    /** Names a system on a chip, such as "Rockchip RK3588". Boards describe theirs in the device tree, PCs have none. */
    private void soc(Hardware.Cpu c, String hardwareLine) {
        String[] parts = Util.text(f("proc/device-tree/compatible")).split("\0");
        String maker = null;
        String soc = null;
        // From the board to the chip: "radxa,rock-5b", "rockchip,rk3588".
        for (int i = parts.length - 1; i >= 0 && soc == null; i--) {
            String[] pair = parts[i].trim().split(",", 2);
            if (pair.length == 2 && pair[1].matches(".*\\d.*") && !pair[0].equals("linux") && !pair[0].equals("qemu")) {
                maker = socMaker(pair[0]);
                soc = "apple".equals(pair[0]) ? Util.first(appleChip(pair[1]), pair[1].toUpperCase(Locale.ENGLISH))
                        : pair[1].toUpperCase(Locale.ENGLISH);
            }
        }
        if (soc == null) {
            soc = Util.real(read(f("sys/devices/soc0/machine")));
        }
        if (maker != null) {
            c.vendor = maker; // whoever made the chip, rather than ARM, who designed its cores
            soc = maker + " " + soc;
        }
        c.name = first(c.name, first(soc, first(Util.real(hardwareLine), c.microarchitecture)));
    }

    private static String appleChip(String code) {
        String[] known = {"t8103", "M1", "t6000", "M1 Pro", "t6001", "M1 Max", "t6002", "M1 Ultra", "t8112", "M2",
                "t6020", "M2 Pro", "t6021", "M2 Max", "t6022", "M2 Ultra", "t8122", "M3", "t6030", "M3 Pro", "t8132", "M4"};
        for (int i = 0; i < known.length; i += 2) {
            if (known[i].equals(code)) {
                return known[i + 1];
            }
        }
        return null;
    }

    /** Chip makers by the prefix they use in the device tree. */
    private static String socMaker(String prefix) {
        String[] known = {"rockchip", "Rockchip", "allwinner", "Allwinner", "amlogic", "Amlogic", "brcm", "Broadcom",
                "mediatek", "MediaTek", "qcom", "Qualcomm", "sprd", "Unisoc", "unisoc", "Unisoc", "samsung", "Samsung",
                "hisilicon", "HiSilicon", "nvidia", "NVIDIA", "google", "Google", "apple", "Apple", "marvell", "Marvell",
                "cavium", "Cavium", "fsl", "NXP", "nxp", "NXP", "ti", "Texas Instruments", "st", "STMicroelectronics",
                "renesas", "Renesas", "xlnx", "Xilinx", "altr", "Altera", "intel", "Intel", "amd", "AMD", "atmel", "Microchip",
                "microchip", "Microchip", "socionext", "Socionext", "realtek", "Realtek", "phytium", "Phytium",
                "actions", "Actions", "nuvoton", "Nuvoton", "aspeed", "Aspeed", "sifive", "SiFive", "starfive", "StarFive",
                "sophgo", "Sophgo", "thead", "T-Head", "spacemit", "SpacemiT", "canaan", "Canaan", "eswin", "ESWIN",
                "loongson", "Loongson", "ingenic", "Ingenic", "ralink", "MediaTek", "tesla", "Tesla", "ampere", "Ampere"};
        for (int i = 0; i < known.length; i += 2) {
            if (known[i].equals(prefix)) {
                return known[i + 1];
            }
        }
        // One we have not heard of still gets a name.
        return prefix.length() <= 3 ? prefix.toUpperCase(Locale.ENGLISH)
                : prefix.substring(0, 1).toUpperCase(Locale.ENGLISH) + prefix.substring(1);
    }

    private void hybrid(Hardware.Cpu c, File cpus) {
        Set<Integer> fast = range(read(f("sys/devices/cpu_core/cpus")));
        Set<Integer> slow = range(read(f("sys/devices/cpu_atom/cpus")));
        if (fast.isEmpty() || slow.isEmpty()) {
            Map<Long, Integer> byCapacity = new TreeMap<Long, Integer>();
            for (File cpu : list(cpus)) {
                Long capacity = readLong(cpu, "cpu_capacity");
                if (capacity != null) {
                    Integer n = byCapacity.get(capacity);
                    byCapacity.put(capacity, n == null ? 1 : n + 1);
                }
            }
            if (byCapacity.size() > 1 && c.cores != null) {
                c.efficiencyCores = byCapacity.values().iterator().next();
                c.performanceCores = c.cores - c.efficiencyCores;
            }
            return;
        }
        Set<String> cores = new HashSet<String>();
        for (int cpu : fast) {
            cores.add(read(new File(cpus, "cpu" + cpu + "/topology/thread_siblings_list")));
        }
        c.performanceCores = cores.size();
        c.efficiencyCores = slow.size();
    }

    /** "0-3,8" as a set of numbers. */
    static Set<Integer> range(String s) {
        Set<Integer> out = new HashSet<Integer>();
        if (s != null) {
            for (String part : s.split(",")) {
                String[] ends = part.trim().split("-");
                for (int i = Integer.parseInt(ends[0]); i <= Integer.parseInt(ends[ends.length - 1]); i++) {
                    out.add(i);
                }
            }
        }
        return out;
    }

    private void caches(Hardware.Cpu c, File cpus) {
        Set<String> seen = new HashSet<String>();
        Map<String, int[]> counts = new TreeMap<String, int[]>();
        for (File cpu : list(cpus)) {
            for (File index : list(new File(cpu, "cache"))) {
                String level = read(index, "level");
                String type = read(index, "type");
                String size = read(index, "size");
                String shared = first(read(index, "shared_cpu_list"), read(index, "shared_cpu_map"));
                Long amount = Util.parseLong(size);
                if (level == null || type == null || amount == null || !seen.add(level + type + shared)) {
                    continue;
                }
                long bytes = amount * (size.endsWith("M") ? Util.MIB : 1024);
                String key = String.format("%s|%s|%012d|%s|%s", level, type, bytes,
                        read(index, "ways_of_associativity"), read(index, "coherency_line_size"));
                int[] n = counts.get(key);
                if (n == null) {
                    counts.put(key, n = new int[1]);
                }
                n[0]++;
            }
        }
        for (Map.Entry<String, int[]> e : counts.entrySet()) {
            String[] k = e.getKey().split("\\|");
            Integer ways = Util.parseInt(k[3]);
            c.caches.add(new Hardware.Cache(Integer.parseInt(k[0]), k[1], Long.parseLong(k[2]), e.getValue()[0],
                    ways == null || ways == 0 ? null : ways, Util.parseInt(k[4])));
        }
    }

    private static void features(Hardware.Cpu c, String flags) {
        String[] known = {"mmx", "MMX", "3dnow", "3DNow!", "sse", "SSE", "sse2", "SSE2", "pni", "SSE3", "ssse3", "SSSE3",
                "sse4_1", "SSE4.1", "sse4_2", "SSE4.2", "sse4a", "SSE4a", "avx", "AVX", "avx2", "AVX2", "avx512f", "AVX-512",
                "avx_vnni", "AVX-VNNI", "amx_tile", "AMX", "fma", "FMA3", "f16c", "F16C", "bmi1", "BMI1", "bmi2", "BMI2",
                "aes", "AES", "sha_ni", "SHA", "rdrand", "RDRAND", "nx", "NX", "vmx", "VT-x", "svm", "AMD-V",
                "asimd", "NEON", "neon", "NEON", "crc32", "CRC32", "atomics", "LSE atomics", "asimddp", "Dot product",
                "sve", "SVE", "sve2", "SVE2"};
        for (int i = 0; i < known.length; i += 2) {
            if (flags.contains(" " + known[i] + " ")) {
                c.features.add(known[i + 1]);
            }
        }
        c.virtualization = flags.contains(" vmx ") || flags.contains(" svm ") ? Boolean.TRUE : null;
    }

    private void board(Hardware hw) {
        File dmi = f("sys/class/dmi/id");
        Hardware.Board b = hw.board;
        byte[] table = Util.bytes(f("sys/firmware/dmi/tables/DMI"));
        if (table.length > 0) {
            Smbios.apply(table, hw);
        } else if (dmi.isDirectory()) {
            hw.notes.add("Memory module details (maker, speed, slots) are only readable by root. Run once with sudo to see them.");
        }
        b.systemVendor = first(b.systemVendor, Util.real(read(dmi, "sys_vendor")));
        b.systemModel = first(b.systemModel, Util.real(read(dmi, "product_name")));
        b.vendor = first(b.vendor, Util.real(read(dmi, "board_vendor")));
        b.model = first(b.model, Util.real(read(dmi, "board_name")));
        b.version = first(b.version, Util.real(read(dmi, "board_version")));
        b.biosVendor = first(b.biosVendor, Util.real(read(dmi, "bios_vendor")));
        b.biosVersion = first(b.biosVersion, Util.real(read(dmi, "bios_version")));
        b.biosDate = first(b.biosDate, Smbios.isoDate(Util.real(read(dmi, "bios_date"))));
        b.systemModel = first(b.systemModel, Util.real(read(f("proc/device-tree/model"))));
        String vm = first(b.systemModel, "") + " " + first(b.systemVendor, "");
        if (hw.os.hypervisor == null && vm.matches("(?i).*(VirtualBox|VMware|KVM|QEMU|Bochs|Xen|Virtual Machine|Amazon EC2|Google Compute).*")) {
            hw.os.hypervisor = vm.contains("Microsoft") ? "Hyper-V" : Util.clean(vm);
        }
    }

    private void pci(Hardware hw) {
        List<File> found = list(f("sys/bus/pci/devices"));
        Set<Integer> vendors = new HashSet<Integer>();
        for (File d : found) {
            Long v = readLong(d, "vendor");
            if (v != null) {
                vendors.add(v.intValue());
            }
        }
        PciIds names = new PciIds(root, vendors);
        for (File d : found) {
            Long vendor = readLong(d, "vendor");
            Long device = readLong(d, "device");
            Long cls = readLong(d, "class");
            if (vendor == null || device == null || cls == null) {
                continue;
            }
            String name = names.device(vendor.intValue(), device.intValue());
            String maker = names.vendor(vendor.intValue());
            String driver = linkName(new File(d, "driver"));
            String link = Util.pcie(read(d, "current_link_speed"), read(d, "current_link_width"));
            String max = Util.pcie(read(d, "max_link_speed"), read(d, "max_link_width"));
            String shown = link != null && max != null && !link.equals(max) ? link + " (max " + max.substring(5) + ")" : link;
            hw.devices.add(new Hardware.Device("PCI", first(name, String.format("Device %04X:%04X", vendor, device)), maker,
                    PciIds.category(cls.intValue()), d.getName(), driver, shown));
            if (cls >> 16 == 3) {
                Hardware.Gpu g = new Hardware.Gpu();
                g.id = d.getName();
                g.vendorId = vendor.intValue();
                g.deviceId = device.intValue();
                g.vendor = first(Util.gpuVendor(g.vendorId), maker);
                Long subVendor = readLong(d, "subsystem_vendor");
                Long subDevice = readLong(d, "subsystem_device");
                g.subsystemId = subVendor == null || subDevice == null ? null : Integer.valueOf((int) (subDevice << 16 | subVendor));
                g.revision = Util.toInt(readLong(d, "revision"));
                String marketing = PciIds.marketing(name);
                g.name = marketing == null ? first(g.vendor, "Unknown") + String.format(" graphics (%04X:%04X)", vendor, device)
                        : g.vendor == null || marketing.startsWith(g.vendor) ? marketing : g.vendor + " " + marketing;
                g.driver = driver;
                g.driverVersion = read(f("sys/module/" + driver + "/version"));
                g.biosVersion = read(d, "vbios_version");
                g.pcieCurrent = link;
                g.pcieMax = max;
                g.vramBytes = first(readLong(d, "mem_info_vram_total"), "i915".equals(driver) ? Long.valueOf(0) : null);
                g.sharedBytes = readLong(d, "mem_info_gtt_total");
                String chips = read(d, "mem_info_vram_vendor");
                g.memoryMaker = chips == null || chips.equals("unknown") ? null : chips.equals("hynix") ? "SK hynix"
                        : chips.substring(0, 1).toUpperCase(Locale.ENGLISH) + chips.substring(1);
                if (real && "amdgpu".equals(driver) && Util.nativeAvailable()) {
                    AmdGpu.memory(d, g);
                }
                hw.gpus.add(g);
            }
        }
        if (found.isEmpty()) {
            platformGpu(hw);
            oldPci(hw);
        }
    }

    /** Phones and single-board computers: the GPU is not on a PCI bus. */
    private void platformGpu(Hardware hw) {
        for (File card : list(f("sys/class/drm"))) {
            String driver = card.getName().matches("card\\d+") ? linkName(new File(card, "device/driver")) : null;
            String name = driver == null ? null : driver.startsWith("v3d") || driver.startsWith("vc4") ? "Broadcom VideoCore"
                    : driver.startsWith("msm") ? "Qualcomm Adreno" : driver.matches("panfrost|panthor|lima|mali.*") ? "ARM Mali" : null;
            if (name != null && hw.gpus.isEmpty()) {
                Hardware.Gpu g = new Hardware.Gpu();
                g.id = card.getName();
                g.name = name;
                g.vendor = name.split(" ")[0];
                g.vramBytes = 0L;
                g.driver = driver;
                hw.gpus.add(g);
            }
        }
    }

    /** Kernel 2.4: /proc/pci already spells the names out. */
    private void oldPci(Hardware hw) {
        for (String line : Util.text(f("proc/pci")).split("\n")) {
            String category = Util.find(line, "^\\s{4}([^:]+): .+\\(rev");
            String name = Util.find(line, "^\\s{4}[^:]+: (.+?)\\s*\\(rev");
            if (category == null || name == null) {
                continue;
            }
            hw.devices.add(new Hardware.Device("PCI", name, null, category, null, null, null));
            if (category.startsWith("VGA")) {
                Hardware.Gpu g = new Hardware.Gpu();
                g.id = "gpu" + hw.gpus.size();
                g.name = name;
                hw.gpus.add(g);
            }
        }
    }

    private static String linkName(File link) {
        try {
            return link.exists() ? link.getCanonicalFile().getName() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private void usb(Hardware hw) {
        for (File d : list(f("sys/bus/usb/devices"))) {
            String vendor = read(d, "idVendor");
            if (vendor == null || d.getName().startsWith("usb")) {
                continue; // interfaces and root hubs
            }
            Double mbit = Util.parseDouble(read(d, "speed"));
            String speed = mbit == null ? null : mbit >= 1000 ? Math.round(mbit / 1000) + " Gb/s" : mbit + " Mb/s";
            String id = vendor + ":" + read(d, "idProduct");
            hw.devices.add(new Hardware.Device("USB", first(read(d, "product"), "USB device " + id), read(d, "manufacturer"),
                    null, id, null, speed));
        }
    }

    private void nvidia(Hardware hw) {
        if (!real) {
            return;
        }
        if (nvml == null && Util.nativeAvailable()) {
            nvml = Nvml.open("libnvidia-ml.so.1", "nvidia-ml", "/usr/lib/wsl/lib/libnvidia-ml.so.1");
        }
        if (nvml != null) {
            nvml.addMissing(hw);
            nvml.inventory(hw);
        } else {
            smi.inventory(hw);
        }
    }

    private void displays(Hardware hw) {
        for (File c : list(f("sys/class/drm"))) {
            if (!"connected".equals(read(c, "status"))) {
                continue;
            }
            Hardware.Display d = new Hardware.Display();
            d.connection = c.getName().replaceFirst("^card\\d+-", "");
            Edid.apply(Util.bytes(new File(c, "edid")), d);
            String[] modes = Util.text(new File(c, "modes")).split("\n");
            if (d.nativeWidth == null && modes[0].matches("\\d+x\\d+.*")) {
                d.nativeWidth = Util.parseInt(modes[0]);
                d.nativeHeight = Util.parseInt(modes[0].substring(modes[0].indexOf('x') + 1));
            }
            hw.displays.add(d);
        }
    }

    private void drives(Hardware hw) {
        for (File b : list(f("sys/block"))) {
            String name = b.getName();
            Long sectors = readLong(b, "size");
            if (name.matches("(loop|ram|zram|dm-|md|sr|fd|nbd|zd).*") || sectors == null || sectors == 0
                    || name.matches("mmcblk\\d+(boot|rpmb).*")) {
                continue;
            }
            Hardware.Drive d = new Hardware.Drive();
            d.id = name;
            d.bytes = sectors * 512;
            d.model = first(Util.real(read(b, "device/model")), Util.real(read(b, "device/name")));
            String vendor = Util.real(read(b, "device/vendor"));
            d.vendor = vendor == null || vendor.equals("ATA") || vendor.startsWith("0x") ? null : vendor;
            d.serial = Util.real(read(b, "device/serial"));
            d.firmware = first(Util.real(read(b, "device/firmware_rev")), Util.real(read(b, "device/rev")));
            String rotational = read(b, "queue/rotational");
            d.kind = rotational == null ? null : rotational.equals("1") ? "HDD" : "SSD";
            Long discard = readLong(b, "queue/discard_max_bytes");
            d.trim = discard == null ? null : Boolean.valueOf(discard > 0);
            d.removable = "1".equals(read(b, "removable"));
            String path = canonical(b);
            d.bus = name.startsWith("nvme") ? "NVMe" : path.contains("/usb") ? "USB" : path.contains("/ata") ? "SATA"
                    : name.startsWith("mmcblk") ? "MMC / SD" : path.contains("/virtio") || name.startsWith("xvd") ? "Virtual"
                    : name.startsWith("hd") ? "IDE" : null;
            if (name.startsWith("nvme")) {
                File pci = new File(b, "device/device");
                d.link = Util.pcie(read(pci, "current_link_speed"), read(pci, "current_link_width"));
            }
            if (real) {
                Health.smartctl("/dev/" + name, d);
            }
            hw.drives.add(d);
        }
        if (hw.drives.isEmpty()) {
            for (File ide : list(f("proc/ide"))) {
                if (ide.getName().matches("hd[a-z]") && "disk".equals(read(ide, "media"))) {
                    Hardware.Drive d = new Hardware.Drive();
                    d.id = ide.getName();
                    d.model = Util.real(read(ide, "model"));
                    Long capacity = readLong(ide, "capacity");
                    d.bytes = capacity == null ? null : Long.valueOf(capacity * 512);
                    d.bus = "IDE";
                    hw.drives.add(d);
                }
            }
        }
    }

    private static String canonical(File f) {
        try {
            return f.getCanonicalPath();
        } catch (IOException e) {
            return f.getPath();
        }
    }

    private void volumes(Hardware hw) {
        Set<String> seen = new HashSet<String>();
        for (String line : Util.text(f("proc/mounts")).split("\n")) {
            String[] p = line.split(" ");
            if (p.length < 3 || !(p[0].startsWith("/dev/") || p[2].equals("zfs") || p[2].equals("btrfs"))
                    || p[2].matches("squashfs|iso9660|overlay") || p[0].startsWith("/dev/loop") || !seen.add(p[0])) {
                continue;
            }
            String mount = p[1].replace("\\040", " ");
            File at = f(mount);
            Hardware.Volume v = new Hardware.Volume();
            v.mount = mount;
            v.fileSystem = p[2];
            v.totalBytes = at.getTotalSpace();
            v.freeBytes = at.getUsableSpace();
            String device = canonical(new File(p[0])).replaceFirst(".*/", "");
            for (Hardware.Drive d : hw.drives) {
                if (device.startsWith(d.id)) {
                    v.driveId = d.id;
                }
            }
            if (v.totalBytes > 0) {
                hw.volumes.add(v);
            }
        }
    }

    private void networks(Hardware hw) throws Exception {
        List<File> found = list(f("sys/class/net"));
        if (found.isEmpty() && real) {
            Networks.addAll(hw);
            return;
        }
        for (File d : found) {
            String type = read(d, "type");
            if ("772".equals(type)) {
                continue; // loopback
            }
            Hardware.Network n = new Hardware.Network();
            n.id = d.getName();
            n.name = d.getName();
            n.mac = first(read(d, "address"), "").matches("(00:?)*") ? null : read(d, "address").toUpperCase();
            n.mtu = Util.toInt(readLong(d, "mtu"));
            n.connected = "1".equals(read(d, "carrier"));
            Long speed = readLong(d, "speed");
            n.bitsPerSecond = !n.connected || speed == null || speed <= 0 ? null : Long.valueOf(speed * 1000000);
            boolean hardware = new File(d, "device").exists();
            n.kind = new File(d, "wireless").exists() || new File(d, "phy80211").exists() ? "Wi-Fi"
                    : !hardware ? "Virtual" : d.getName().startsWith("ww") ? "Cellular" : "Ethernet";
            String address = hardware ? canonical(new File(d, "device")).replaceFirst(".*/", "") : null;
            for (Hardware.Device pci : hw.devices) {
                if (address != null && address.equals(pci.id)) {
                    n.description = pci.vendor == null ? pci.name : pci.vendor + " " + pci.name;
                }
            }
            if (real) {
                NetworkInterface j = NetworkInterface.getByName(d.getName());
                if (j != null) {
                    Networks.addresses(j, n);
                }
            }
            hw.networks.add(n);
        }
    }

    private void battery(Hardware hw) {
        for (File s : list(f("sys/class/power_supply"))) {
            // A mouse or headset also reports a battery, but with "Device" as its scope.
            if (!"Battery".equals(read(s, "type")) || "Device".equals(read(s, "scope"))) {
                continue;
            }
            Hardware.Battery b = new Hardware.Battery();
            b.name = Util.real(read(s, "model_name"));
            b.manufacturer = Util.real(read(s, "manufacturer"));
            b.chemistry = Util.real(read(s, "technology"));
            b.designWh = wattHours(s, "energy_full_design", "charge_full_design");
            b.fullWh = wattHours(s, "energy_full", "charge_full");
            Integer cycles = Util.toInt(readLong(s, "cycle_count"));
            b.cycles = cycles == null || cycles <= 0 ? null : cycles;
            hw.battery = b;
            return;
        }
    }

    private static Double wattHours(File s, String energy, String charge) {
        Long microWh = readLong(s, energy);
        if (microWh != null) {
            return microWh / 1e6;
        }
        Long microAh = readLong(s, charge);
        Long microV = first(readLong(s, "voltage_min_design"), readLong(s, "voltage_now"));
        return microAh == null || microV == null ? null : Double.valueOf(microAh / 1e6 * microV / 1e6);
    }

    // ------------------------------------------------------------------ live

    @Override
    public void poll(final Hardware hw, final Live live) {
        attempt("cpu load", new Task() {
            @Override
            public void run() {
                cpuLoad(live);
            }
        });
        attempt("clocks", new Task() {
            @Override
            public void run() {
                clocks(live);
            }
        });
        attempt("memory", new Task() {
            @Override
            public void run() {
                memory(live);
            }
        });
        attempt("hwmon", new Task() {
            @Override
            public void run() {
                hwmon(hw, live);
            }
        });
        attempt("power", new Task() {
            @Override
            public void run() {
                rapl(live);
            }
        });
        attempt("gpu", new Task() {
            @Override
            public void run() {
                gpus(hw, live);
            }
        });
        attempt("io", new Task() {
            @Override
            public void run() {
                io(hw, live);
            }
        });
        attempt("battery", new Task() {
            @Override
            public void run() {
                batteryLive(live);
            }
        });
    }

    private void cpuLoad(Live live) {
        List<long[]> rows = new ArrayList<long[]>();
        for (String line : Util.text(f("proc/stat")).split("\n")) {
            if (line.matches("cpu\\d+ .*")) {
                String[] p = line.split("\\s+");
                long idle = Long.parseLong(p[4]) + (p.length > 5 ? Long.parseLong(p[5]) : 0); // idle + waiting for disks
                long total = 0;
                for (int i = 1; i < Math.min(p.length, 9); i++) {
                    total += Long.parseLong(p[i]);
                }
                rows.add(new long[]{total - idle, total});
            }
        }
        long[] busy = new long[rows.size()];
        long[] total = new long[rows.size()];
        for (int i = 0; i < busy.length; i++) {
            busy[i] = rows.get(i)[0];
            total[i] = rows.get(i)[1];
        }
        load.update(busy, total, live);
        Double uptime = Util.parseDouble(read(f("proc/uptime")));
        live.uptimeSeconds = uptime == null ? null : Long.valueOf(uptime.longValue());
        live.threads = Util.parseInt(Util.find(first(read(f("proc/loadavg")), ""), "/(\\d+)"));
        int processes = 0;
        String[] names = f("proc").list();
        for (String n : names == null ? new String[0] : names) {
            processes += Character.isDigit(n.charAt(0)) ? 1 : 0;
        }
        live.processes = processes == 0 ? null : processes;
    }

    private void clocks(Live live) {
        List<Double> hz = new ArrayList<Double>();
        for (File cpu : list(f("sys/devices/system/cpu"))) {
            Long khz = cpu.getName().matches("cpu\\d+") ? readLong(cpu, "cpufreq/scaling_cur_freq") : null;
            if (khz != null) {
                hz.add(khz * 1000.0);
            }
        }
        if (hz.isEmpty()) {
            for (Map<String, String> p : cpuinfo()) {
                Double mhz = Util.parseDouble(p.get("cpu MHz"));
                if (mhz != null) {
                    hz.add(mhz * 1e6);
                }
            }
        }
        live.threadHz = new double[hz.size()];
        double max = 0;
        for (int i = 0; i < hz.size(); i++) {
            live.threadHz[i] = hz.get(i);
            max = Math.max(max, hz.get(i));
        }
        live.cpuHz = max == 0 ? null : max;
    }

    private Map<String, Long> meminfo() {
        Map<String, Long> m = new LinkedHashMap<String, Long>();
        for (String line : Util.text(f("proc/meminfo")).split("\n")) {
            int colon = line.indexOf(':');
            Long kb = colon < 0 || !line.trim().endsWith("kB") ? null : Util.parseLong(line.substring(colon + 1));
            if (kb != null) {
                m.put(line.substring(0, colon), kb * 1024);
            }
        }
        return m;
    }

    private static long or0(Long v) {
        return v == null ? 0 : v;
    }

    private void memory(Live live) {
        Map<String, Long> m = meminfo();
        live.memoryTotal = m.get("MemTotal");
        live.memoryCached = or0(m.get("Cached")) + or0(m.get("Buffers")) + or0(m.get("SReclaimable"));
        live.memoryAvailable = m.get("MemAvailable");
        if (live.memoryAvailable == null && m.containsKey("MemFree")) {
            live.memoryAvailable = m.get("MemFree") + live.memoryCached; // before kernel 3.14
        }
        live.memoryUsed = live.memoryTotal == null || live.memoryAvailable == null ? null
                : Long.valueOf(live.memoryTotal - live.memoryAvailable);
        live.swapTotal = m.get("SwapTotal");
        live.swapUsed = live.swapTotal == null || !m.containsKey("SwapFree") ? null
                : Long.valueOf(live.swapTotal - m.get("SwapFree"));
    }

    private void hwmon(Hardware hw, Live live) {
        boolean any = false;
        for (File h : list(f("sys/class/hwmon"))) {
            File dir = new File(h, "name").exists() ? h : new File(h, "device");
            String chip = first(read(dir, "name"), h.getName());
            boolean cpu = chip.matches("coretemp|k10temp|k8temp|zenpower|cpu_thermal|via_cputemp|fam15h_power");
            String device = cpu ? first(hw.cpu.name, "Processor") : chip.equals("nvme") || chip.equals("drivetemp")
                    ? first(read(h, "device/model"), first(read(h, "device/device/model"), "Drive"))
                    : chip.matches("BAT.*") ? "Battery" : chip;
            String gpuId = linkName(new File(h, "device"));
            Live.GpuLive gpu = live.gpu(gpuId);
            if (gpu != null) {
                for (Hardware.Gpu g : hw.gpus) {
                    device = gpuId.equals(g.id) ? g.name : device;
                }
            }
            for (File input : list(dir)) {
                String n = input.getName();
                if (!n.matches("(temp|fan|in|power|curr)\\d+_(input|average)")
                        || n.endsWith("_average") && new File(dir, n.replace("_average", "_input")).exists()) {
                    continue;
                }
                Long raw = readLong(dir, n);
                if (raw == null) {
                    continue; // a sensor nothing is wired to
                }
                String stem = n.substring(0, n.indexOf('_'));
                String label = read(dir, stem + "_label");
                String number = stem.replaceAll("\\D", "");
                if (n.startsWith("temp")) {
                    double c = raw / 1000.0;
                    if (c <= -40 || c >= 150 || raw == 0) {
                        continue; // unconnected inputs report extremes
                    }
                    live.sensors.add(new Sensor(device, first(label, "Temperature " + number), Kind.TEMPERATURE, c));
                    any = true;
                    if (cpu && (live.cpuTemperature == null || label != null && label.matches("Package id 0|Tdie"))) {
                        live.cpuTemperature = c;
                    }
                    if (gpu != null && gpu.temperature == null) {
                        gpu.temperature = c;
                    }
                } else if (n.startsWith("fan")) {
                    live.sensors.add(new Sensor(device, first(label, "Fan " + number), Kind.FAN, raw));
                    if (gpu != null) {
                        gpu.fanRpm = Double.valueOf(raw);
                    }
                } else if (n.startsWith("in")) {
                    live.sensors.add(new Sensor(device, first(label, "Voltage " + number), Kind.VOLTAGE, raw / 1000.0));
                } else if (n.startsWith("power")) {
                    live.sensors.add(new Sensor(device, first(label, "Power " + number), Kind.POWER, raw / 1e6));
                    if (gpu != null) {
                        gpu.watts = raw / 1e6;
                    }
                } else {
                    live.sensors.add(new Sensor(device, first(label, "Current " + number), Kind.CURRENT, raw / 1000.0));
                }
            }
        }
        if (!any) {
            for (File z : list(f("sys/class/thermal"))) {
                Long milli = z.getName().startsWith("thermal_zone") ? readLong(z, "temp") : null;
                String type = first(read(z, "type"), z.getName());
                if (milli != null && milli > 0 && milli < 150000) {
                    live.sensors.add(new Sensor("Thermal zones", type, Kind.TEMPERATURE, milli / 1000.0));
                    if (live.cpuTemperature == null && type.matches("(?i).*(cpu|soc|x86_pkg).*")) {
                        live.cpuTemperature = milli / 1000.0;
                    }
                }
            }
            String acpi = Util.find(Util.text(f("proc/acpi/thermal_zone/THRM/temperature")), "(\\d+) C");
            live.cpuTemperature = first(live.cpuTemperature, Util.parseDouble(acpi)); // kernel 2.4 and early 2.6
        }
    }

    private void rapl(Live live) {
        for (File zone : list(f("sys/class/powercap"))) {
            Long microjoules = zone.getName().matches("intel-rapl:\\d+") ? readLong(zone, "energy_uj") : null;
            if (microjoules != null) {
                double w = rates.perSecond(zone.getName(), microjoules) / 1e6;
                if (w > 0) {
                    live.cpuWatts = (live.cpuWatts == null ? 0 : live.cpuWatts) + w;
                }
            }
        }
    }

    private void gpus(Hardware hw, Live live) {
        for (Hardware.Gpu g : hw.gpus) {
            Live.GpuLive l = live.gpu(g.id);
            File d = f("sys/bus/pci/devices/" + g.id);
            Long busy = readLong(d, "gpu_busy_percent");
            l.load = busy == null ? null : Double.valueOf(busy);
            l.memoryUsed = readLong(d, "mem_info_vram_used");
            Double core = Util.parseDouble(Util.find(Util.text(new File(d, "pp_dpm_sclk")), "(\\d+)Mhz \\*"));
            Double memory = Util.parseDouble(Util.find(Util.text(new File(d, "pp_dpm_mclk")), "(\\d+)Mhz \\*"));
            for (File card : list(new File(d, "drm"))) {
                core = first(core, Util.parseDouble(read(card, "gt_cur_freq_mhz")));
            }
            l.coreHz = core == null ? null : Double.valueOf(core * 1e6);
            l.memoryHz = memory == null ? null : Double.valueOf(memory * 1e6);
        }
        if (nvml != null) {
            nvml.poll(hw, live);
        } else if (real) {
            smi.poll(hw, live);
        }
    }

    private void io(Hardware hw, Live live) {
        for (Hardware.Drive d : hw.drives) {
            String stat = read(f("sys/block/" + d.id + "/stat"));
            String[] p = stat == null ? new String[0] : stat.split(" ");
            if (p.length >= 10) {
                live.drives.add(new Live.DriveLive(d.id, rates.perSecond("r" + d.id, Long.parseLong(p[2]) * 512.0),
                        rates.perSecond("w" + d.id, Long.parseLong(p[6]) * 512.0),
                        Math.min(100, rates.perSecond("b" + d.id, Long.parseLong(p[9])) / 10)));
            }
        }
        for (String line : Util.text(f("proc/net/dev")).split("\n")) {
            int colon = line.indexOf(':');
            String id = colon < 0 ? null : line.substring(0, colon).trim();
            if (id == null || id.equals("lo")) {
                continue;
            }
            String[] p = line.substring(colon + 1).trim().split("\\s+");
            live.networks.add(new Live.NetworkLive(id, rates.perSecond("in" + id, Double.parseDouble(p[0])),
                    rates.perSecond("out" + id, Double.parseDouble(p[8]))));
        }
    }

    private void batteryLive(Live live) {
        Live.BatteryLive b = null;
        Boolean plugged = null;
        for (File s : list(f("sys/class/power_supply"))) {
            String type = read(s, "type");
            if ("Mains".equals(type)) {
                plugged = "1".equals(read(s, "online"));
            } else if ("Battery".equals(type) && !"Device".equals(read(s, "scope")) && b == null) {
                b = new Live.BatteryLive();
                Long percent = readLong(s, "capacity");
                b.percent = percent == null ? null : Double.valueOf(percent);
                String status = read(s, "status");
                b.charging = "Charging".equals(status);
                Long volts = readLong(s, "voltage_now");
                Long power = readLong(s, "power_now");
                Long amps = readLong(s, "current_now");
                b.volts = volts == null ? null : Double.valueOf(volts / 1e6);
                b.watts = power != null ? Double.valueOf(Math.abs(power) / 1e6)
                        : amps != null && volts != null ? Double.valueOf(Math.abs(amps) / 1e6 * volts / 1e6) : null;
                Double now = wattHours(s, "energy_now", "charge_now");
                if ("Discharging".equals(status) && now != null && b.watts != null && b.watts > 0.1) {
                    b.secondsLeft = Math.round(now / b.watts * 3600);
                }
            }
        }
        if (b != null) {
            b.pluggedIn = plugged;
            live.battery = b;
        }
    }
}
