package com.qcomtoolbox.specsapi.internal.mac;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.internal.Backend;
import com.qcomtoolbox.specsapi.internal.Health;
import com.qcomtoolbox.specsapi.internal.Networks;
import com.qcomtoolbox.specsapi.internal.Rates;
import com.qcomtoolbox.specsapi.internal.Sysctl;
import com.qcomtoolbox.specsapi.internal.UnixTools;
import com.qcomtoolbox.specsapi.internal.Util;
import com.qcomtoolbox.specsapi.internal.Util.Task;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.qcomtoolbox.specsapi.internal.Util.attempt;
import static com.qcomtoolbox.specsapi.internal.Util.first;
import static com.qcomtoolbox.specsapi.internal.mac.Plist.list;
import static com.qcomtoolbox.specsapi.internal.mac.Plist.map;
import static com.qcomtoolbox.specsapi.internal.mac.Plist.text;

/** Mac OS X 10.7 to current macOS, Intel and Apple silicon. */
public final class MacBackend implements Backend {
    private final Rates rates = new Rates();
    private final MacNative mach = Util.nativeAvailable() ? MacNative.open() : null;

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
        hw.memory.totalBytes = Sysctl.number("hw.memsize");
        attempt("system_profiler", new Task() {
            @Override
            public void run() throws Exception {
                // One run for everything: the tool is slow to start.
                Object root = Plist.parse(Util.run("system_profiler", "-xml", "SPHardwareDataType", "SPDisplaysDataType",
                        "SPMemoryDataType", "SPNVMeDataType", "SPSerialATADataType", "SPUSBDataType", "SPPowerDataType",
                        "SPAudioDataType", "SPPCIDataType"));
                profile(root, hw);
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
                networkNames(hw);
                UnixTools.media(Util.run("ifconfig", "-a"), hw);
            }
        });
    }

    private void os(Hardware.Os os) {
        os.version = first(Util.clean(Util.run("sw_vers", "-productVersion")), System.getProperty("os.version"));
        Integer major = Util.parseInt(os.version);
        String minor = Util.find(first(os.version, ""), "^10\\.(\\d+)");
        os.name = major != null && major == 10 && minor != null && Integer.parseInt(minor) < 12
                ? Integer.parseInt(minor) < 8 ? "Mac OS X" : "OS X" : "macOS";
        os.build = Util.clean(Util.run("sw_vers", "-buildVersion"));
        os.kernel = "Darwin " + Sysctl.text("kern.osrelease");
        os.hostname = Sysctl.text("kern.hostname");
        os.architecture = Util.architecture();
        os.desktop = "Aqua";
        os.displayServer = "Quartz";
        Long vm = Sysctl.number("kern.hv_vmm_present");
        os.hypervisor = vm != null && vm == 1 ? "Virtual machine" : null;
    }

    private void cpu(Hardware.Cpu c) {
        c.name = first(Sysctl.text("machdep.cpu.brand_string"), Sysctl.text("hw.model"));
        c.vendor = first(Sysctl.text("machdep.cpu.vendor"), c.name != null && c.name.startsWith("Apple") ? "Apple" : null);
        c.family = Util.toInt(Sysctl.number("machdep.cpu.family"));
        c.model = Util.toInt(Sysctl.number("machdep.cpu.model"));
        c.stepping = Util.toInt(Sysctl.number("machdep.cpu.stepping"));
        c.cores = Util.toInt(Sysctl.number("hw.physicalcpu"));
        c.threads = Util.toInt(Sysctl.number("hw.logicalcpu"));
        c.packages = Util.toInt(Sysctl.number("hw.packages"));
        c.baseHz = Sysctl.number("hw.cpufrequency");
        c.maxHz = Sysctl.number("hw.cpufrequency_max");
        c.busHz = Sysctl.number("hw.busfrequency");
        Long microcode = Sysctl.number("machdep.cpu.microcode_version");
        c.microcode = microcode == null ? null : String.format("0x%X", microcode);
        Integer fast = Util.toInt(Sysctl.number("hw.perflevel0.physicalcpu"));
        Integer slow = Util.toInt(Sysctl.number("hw.perflevel1.physicalcpu"));
        if (fast != null && slow != null && slow > 0) {
            c.performanceCores = fast;
            c.efficiencyCores = slow;
            for (int level = 0; level < 2; level++) {
                String p = "hw.perflevel" + level + ".";
                int n = level == 0 ? fast : slow;
                Long sharing = Sysctl.number(p + "cpusperl2");
                cache(c, 1, "Data", Sysctl.number(p + "l1dcachesize"), n);
                cache(c, 1, "Instruction", Sysctl.number(p + "l1icachesize"), n);
                cache(c, 2, "Unified", Sysctl.number(p + "l2cachesize"), sharing == null || sharing == 0 ? 1 : Math.max(1, (int) (n / sharing)));
            }
        } else {
            int n = c.cores == null ? 1 : c.cores;
            cache(c, 1, "Data", Sysctl.number("hw.l1dcachesize"), n);
            cache(c, 1, "Instruction", Sysctl.number("hw.l1icachesize"), n);
            // Core 2 chips share level 2 between cores; everything with a level 3 has one level 2 per core.
            cache(c, 2, "Unified", Sysctl.number("hw.l2cachesize"), Sysctl.number("hw.l3cachesize") == null ? 1 : n);
            cache(c, 3, "Unified", Sysctl.number("hw.l3cachesize"), 1);
        }
        String flags = " " + Sysctl.text("machdep.cpu.features") + " " + Sysctl.text("machdep.cpu.leaf7_features") + " ";
        String[] known = {"MMX", "MMX", "SSE", "SSE", "SSE2", "SSE2", "SSE3", "SSE3", "SSSE3", "SSSE3", "SSE4.1", "SSE4.1",
                "SSE4.2", "SSE4.2", "AVX1.0", "AVX", "AVX2", "AVX2", "AVX512F", "AVX-512", "FMA", "FMA3", "F16C", "F16C",
                "BMI1", "BMI1", "BMI2", "BMI2", "AES", "AES", "RDRAND", "RDRAND", "VMX", "VT-x"};
        for (int i = 0; i < known.length; i += 2) {
            if (flags.contains(" " + known[i] + " ")) {
                c.features.add(known[i + 1]);
            }
        }
        String[] arm = {"AdvSIMD", "NEON", "arm.FEAT_AES", "AES", "arm.FEAT_SHA256", "SHA-256", "arm.FEAT_SHA512", "SHA-512",
                "armv8_crc32", "CRC32", "arm.FEAT_LSE", "LSE atomics", "arm.FEAT_DotProd", "Dot product",
                "arm.FEAT_FP16", "FP16", "arm.FEAT_BF16", "BF16", "arm.FEAT_I8MM", "I8MM", "arm.FEAT_SME", "SME"};
        for (int i = 0; "arm64".equals(Util.architecture()) && i < arm.length; i += 2) {
            Long v = Sysctl.number("hw.optional." + arm[i]);
            if (v != null && v == 1) {
                c.features.add(arm[i + 1]);
            }
        }
        Long hypervisor = Sysctl.number("kern.hv_support");
        c.virtualization = hypervisor == null ? null : Boolean.valueOf(hypervisor == 1);
    }

    private static void cache(Hardware.Cpu c, int level, String type, Long bytes, int count) {
        if (bytes != null && bytes > 0) {
            c.caches.add(new Hardware.Cache(level, type, bytes, count, null, null));
        }
    }

    static void profile(Object root, Hardware hw) {
        for (Object section : list(root)) {
            Map<String, Object> s = map(section);
            String type = String.valueOf(text(s, "_dataType"));
            for (Object item : list(s.get("_items"))) {
                Map<String, Object> m = map(item);
                if (type.equals("SPHardwareDataType")) {
                    hardware(m, hw);
                } else if (type.equals("SPDisplaysDataType")) {
                    graphics(m, hw);
                } else if (type.equals("SPMemoryDataType")) {
                    memory(m, hw);
                } else if (type.equals("SPNVMeDataType") || type.equals("SPSerialATADataType")) {
                    for (Object d : list(m.get("_items"))) {
                        drive(map(d), type.equals("SPNVMeDataType"), text(m, "spsata_physical_interconnect"), hw);
                    }
                } else if (type.equals("SPUSBDataType")) {
                    usb(m, hw);
                } else if (type.equals("SPPowerDataType")) {
                    power(m, hw);
                } else if (type.equals("SPAudioDataType")) {
                    for (Object d : list(m.get("_items"))) {
                        Map<String, Object> a = map(d);
                        hw.devices.add(new Hardware.Device("Audio", text(a, "_name"), text(a, "coreaudio_device_manufacturer"),
                                a.containsKey("coreaudio_device_input") ? "Input" : "Output", null, null, null));
                    }
                } else if (type.equals("SPPCIDataType")) {
                    String speed = text(m, "sppci_link-speed");
                    String width = text(m, "sppci_link-width");
                    hw.devices.add(new Hardware.Device("PCI", text(m, "_name"), null, text(m, "sppci_device_type"),
                            text(m, "sppci_device-id"), text(m, "sppci_driver_installed"),
                            Util.pcie(speed, width)));
                }
            }
        }
    }

    private static void hardware(Map<String, Object> m, Hardware hw) {
        hw.board.systemVendor = "Apple";
        hw.board.systemModel = text(m, "machine_name");
        hw.board.model = text(m, "machine_model");
        hw.board.vendor = "Apple";
        hw.board.systemSerial = text(m, "serial_number");
        hw.board.biosVendor = "Apple";
        hw.board.biosVersion = text(m, "boot_rom_version");
        if (hw.cpu.name == null || hw.cpu.name.matches("[A-Za-z]+\\d+,\\d+")) {
            hw.cpu.name = text(m, "chip_type", "cpu_type");
        }
    }

    private static Long bytes(String s) {
        Double n = Util.parseDouble(s);
        if (n == null) {
            return null;
        }
        String u = s.toUpperCase(Locale.ENGLISH);
        return (long) (n * (u.contains("TB") ? 1024 * 1024 * Util.MIB : u.contains("GB") ? 1024 * Util.MIB
                : u.contains("MB") ? Util.MIB : 1024));
    }

    private static void graphics(Map<String, Object> m, Hardware hw) {
        Hardware.Gpu g = new Hardware.Gpu();
        g.name = text(m, "sppci_model", "_name");
        String vendor = first(text(m, "spdisplays_vendor"), "");
        g.vendor = first(Util.find(vendor, "sppci_vendor_(\\w+)"), Util.find(vendor, "^(\\w+)"));
        g.vendor = g.vendor != null && g.vendor.matches("(?i)intel|nvidia|apple") && !g.vendor.equals("NVIDIA")
                ? g.vendor.equalsIgnoreCase("nvidia") ? "NVIDIA" : Character.toUpperCase(g.vendor.charAt(0)) + g.vendor.substring(1) : g.vendor;
        Long id = Util.parseLong(text(m, "spdisplays_device-id"));
        g.deviceId = Util.toInt(id);
        String own = text(m, "spdisplays_vram", "_spdisplays_vram");
        String shared = text(m, "spdisplays_vram_shared", "_spdisplays_vram_shared");
        g.vramBytes = own != null ? bytes(own) : shared != null || "Apple".equals(g.vendor) ? Long.valueOf(0) : null;
        g.sharedBytes = shared == null ? null : bytes(shared);
        g.cores = Util.parseInt(text(m, "sppci_cores"));
        String metal = text(m, "spdisplays_mtlgpufamilysupport", "spdisplays_metalfamily", "spdisplays_metal");
        String version = metal == null ? null : Util.find(metal, "metal(\\d+)$");
        g.api = metal == null ? null : version != null ? "Metal " + version : "Metal";
        g.id = "gpu" + hw.gpus.size();
        hw.gpus.add(g);
        for (Object o : list(m.get("spdisplays_ndrvs"))) {
            Map<String, Object> s = map(o);
            Hardware.Display d = new Hardware.Display();
            d.name = text(s, "_name");
            String now = first(text(s, "_spdisplays_resolution", "spdisplays_resolution"), "");
            String pixels = first(text(s, "_spdisplays_pixels", "spdisplays_pixels"), now);
            d.width = Util.parseInt(Util.find(now, "(\\d+) x"));
            d.height = Util.parseInt(Util.find(now, "x (\\d+)"));
            d.refreshHz = Util.parseDouble(Util.find(now, "@ ([\\d.]+)"));
            d.nativeWidth = Util.parseInt(Util.find(pixels, "(\\d+) x"));
            d.nativeHeight = Util.parseInt(Util.find(pixels, "x (\\d+)"));
            d.primary = "spdisplays_yes".equals(text(s, "spdisplays_main"));
            d.serial = text(s, "_spdisplays_display-serial-number");
            d.connection = "spdisplays_internal".equals(text(s, "spdisplays_connection_type")) ? "Built-in" : null;
            hw.displays.add(d);
        }
    }

    private static void memory(Map<String, Object> m, Hardware hw) {
        List<Object> modules = list(m.get("_items"));
        if (modules.isEmpty()) {
            // Apple silicon: one block, part of the chip.
            Hardware.Module x = new Hardware.Module();
            x.type = Util.real(text(m, "dimm_type"));
            x.manufacturer = Util.real(text(m, "dimm_manufacturer"));
            x.bytes = hw.memory.totalBytes;
            x.formFactor = "Soldered";
            if (x.type != null) {
                hw.memory.modules.add(x);
            }
            return;
        }
        hw.memory.slots = modules.size();
        for (Object o : modules) {
            Map<String, Object> s = map(o);
            String size = first(text(s, "dimm_size"), "");
            if (!size.matches("\\d+ .*")) {
                continue; // empty slot
            }
            Hardware.Module x = new Hardware.Module();
            x.slot = "Location".equals(text(s, "_name")) ? null : text(s, "_name"); // what virtual Macs answer
            x.bytes = bytes(size);
            x.type = Util.real(text(s, "dimm_type"));
            x.configuredMts = Util.parseInt(text(s, "dimm_speed"));
            x.manufacturer = Util.real(text(s, "dimm_manufacturer"));
            x.partNumber = Util.real(text(s, "dimm_part_number"));
            x.serial = Util.real(text(s, "dimm_serial_number"));
            hw.memory.modules.add(x);
        }
    }

    private static void drive(Map<String, Object> m, boolean nvme, String interconnect, Hardware hw) {
        String id = text(m, "bsd_name");
        Long size = Util.parseLong(text(m, "size_in_bytes"));
        if (id == null || size == null) {
            return; // optical drives and empty ports
        }
        Hardware.Drive d = new Hardware.Drive();
        d.id = id;
        d.model = Util.clean(text(m, "device_model", "_name"));
        d.serial = Util.clean(text(m, "device_serial"));
        d.firmware = Util.clean(text(m, "device_revision"));
        d.bytes = size;
        d.bus = nvme ? "NVMe" : interconnect == null || interconnect.contains("sata") ? "SATA" : interconnect;
        String medium = first(text(m, "spsata_medium_type"), "");
        d.kind = nvme || medium.toLowerCase().contains("solid") ? "SSD" : medium.toLowerCase().contains("rotational") ? "HDD" : null;
        String trim = text(m, "spnvme_trim_support", "spsata_trim_support");
        d.trim = trim == null ? null : Boolean.valueOf(trim.equalsIgnoreCase("yes"));
        Health.smartctl("/dev/" + id, d);
        hw.drives.add(d);
    }

    private static void usb(Map<String, Object> m, Hardware hw) {
        if (m.containsKey("vendor_id")) {
            String speed = text(m, "device_speed");
            hw.devices.add(new Hardware.Device("USB", text(m, "_name"), text(m, "manufacturer"), null,
                    text(m, "vendor_id") + " " + text(m, "product_id"), null,
                    speed == null ? null : speed.replace("_speed", "").replace('_', ' ')));
        }
        for (Object child : list(m.get("_items"))) {
            usb(map(child), hw);
        }
    }

    private static void power(Map<String, Object> m, Hardware hw) {
        Map<String, Object> charge = map(m.get("sppower_battery_charge_info"));
        if (charge.isEmpty()) {
            return;
        }
        Map<String, Object> model = map(m.get("sppower_battery_model_info"));
        Map<String, Object> health = map(m.get("sppower_battery_health_info"));
        Hardware.Battery b = new Hardware.Battery();
        b.name = text(model, "sppower_battery_device_name");
        b.manufacturer = text(model, "sppower_battery_manufacturer");
        b.chemistry = "Li-ion";
        b.cycles = Util.parseInt(text(health, "sppower_battery_cycle_count"));
        hw.battery = b;
        // Capacity is only given in mAh; the gauge has both the design value and the voltage.
        try {
            Map<String, Object> gauge = map(list(Plist.parse(Util.run("ioreg", "-r", "-c", "AppleSmartBattery", "-a"))).get(0));
            Double volts = Util.parseDouble(text(gauge, "Voltage"));
            Double design = Util.parseDouble(text(gauge, "DesignCapacity"));
            Double full = Util.parseDouble(text(gauge, "AppleRawMaxCapacity", "NominalChargeCapacity", "MaxCapacity"));
            if (volts != null && design != null && full != null && full > 100) {
                b.designWh = design * volts / 1e6;
                b.fullWh = full * volts / 1e6;
            }
        } catch (Exception e) {
            Util.debug("battery gauge", e);
        }
    }

    private static void networkNames(Hardware hw) {
        String ports = Util.run("networksetup", "-listallhardwareports");
        for (Hardware.Network n : hw.networks) {
            String port = Util.find(ports, "Hardware Port: (.*)\\nDevice: " + n.id + "$");
            if (port != null) {
                n.description = port;
                n.kind = port.matches("(?i)wi-?fi|airport") ? "Wi-Fi" : port.contains("Bluetooth") ? "Bluetooth" : null;
            } else {
                n.kind = "Virtual";
            }
        }
    }

    // ------------------------------------------------------------------ live

    @Override
    public void poll(final Hardware hw, final Live live) {
        attempt("cpu load", new Task() {
            @Override
            public void run() {
                if (mach != null) {
                    mach.cpuLoad(live);
                } else {
                    double sum = 0;
                    for (String line : Util.run("ps", "-A", "-o", "%cpu").split("\n")) {
                        Double v = Util.parseDouble(line);
                        sum += v == null ? 0 : v;
                    }
                    live.cpuLoad = Math.min(100, sum / (hw.cpu.threads == null ? 1 : hw.cpu.threads));
                }
            }
        });
        attempt("sensors", new Task() {
            @Override
            public void run() {
                if (mach != null) {
                    mach.sensors(live);
                }
            }
        });
        attempt("memory", new Task() {
            @Override
            public void run() {
                memoryLive(Util.run("vm_stat"), live);
                live.memoryTotal = hw.memory.totalBytes;
                live.memoryAvailable = live.memoryTotal == null || live.memoryUsed == null ? null
                        : Long.valueOf(Math.max(0, live.memoryTotal - live.memoryUsed));
                byte[] swap = Sysctl.bytes("vm.swapusage");
                if (swap != null && swap.length >= 24) {
                    live.swapTotal = Sysctl.number(swap, 0, 8);
                    live.swapUsed = Sysctl.number(swap, 16, 8);
                }
                byte[] boot = Sysctl.bytes("kern.boottime");
                if (boot != null && boot.length >= 8) {
                    live.uptimeSeconds = System.currentTimeMillis() / 1000 - Sysctl.number(boot, 0, 8);
                }
            }
        });
        attempt("gpu", new Task() {
            @Override
            public void run() throws Exception {
                graphicsLive(Plist.parse(Util.run("ioreg", "-r", "-c", "IOAccelerator", "-d", "1", "-a")), live);
            }
        });
        attempt("drives", new Task() {
            @Override
            public void run() {
                drivesLive(hw, live);
            }
        });
        attempt("network", new Task() {
            @Override
            public void run() {
                UnixTools.traffic(Util.run("netstat", "-ibn"), rates, live);
            }
        });
        attempt("battery", new Task() {
            @Override
            public void run() {
                if (hw.battery != null) {
                    live.battery = batteryLive(Util.run("pmset", "-g", "batt"));
                }
            }
        });
    }

    /** Counts memory the way Activity Monitor does: apps + wired + compressed. */
    static void memoryLive(String vmStat, Live live) {
        Long page = Util.parseLong(Util.find(vmStat, "page size of (\\d+)"));
        Map<String, Long> v = new HashMap<String, Long>();
        for (String line : vmStat.split("\n")) {
            int colon = line.indexOf(':');
            Long n = colon < 0 ? null : Util.parseLong(line.substring(colon + 1));
            if (n != null) {
                v.put(line.substring(0, colon).replace("\"", ""), n);
            }
        }
        if (page == null || !v.containsKey("Pages wired down")) {
            return;
        }
        long wired = v.get("Pages wired down");
        long compressed = or0(v.get("Pages occupied by compressor"));
        Long anonymous = v.get("Anonymous pages");
        // Before 10.9 there was no breakdown, so everything in active use counts.
        long apps = anonymous == null ? or0(v.get("Pages active")) : Math.max(0, anonymous - or0(v.get("Pages purgeable")));
        live.memoryUsed = (apps + wired + compressed) * page;
        live.memoryCached = (or0(v.get("File-backed pages")) + or0(v.get("Pages purgeable"))) * page;
    }

    private static long or0(Long v) {
        return v == null ? 0 : v;
    }

    private static void graphicsLive(Object root, Live live) {
        int i = 0;
        for (Object o : list(root)) {
            Map<String, Object> p = map(map(o).get("PerformanceStatistics"));
            if (p.isEmpty() || i >= live.gpus.size()) {
                continue;
            }
            Live.GpuLive g = live.gpus.get(i++);
            g.load = Util.parseDouble(text(p, "Device Utilization %", "GPU Activity(%)", "Device Unit 0 Utilization %"));
            g.memoryUsed = Util.parseLong(text(p, "In use system memory", "vramUsedBytes", "inUseVidMemoryBytes"));
        }
    }

    private void drivesLive(Hardware hw, Live live) {
        for (Hardware.Drive d : hw.drives) {
            String out = Util.run("ioreg", "-r", "-c", "IOBlockStorageDriver", "-w", "0", "-l");
            for (String block : out.split("(?=\\+-o IOBlockStorageDriver)")) {
                if (!block.contains("\"BSD Name\" = \"" + d.id + "\"")) {
                    continue;
                }
                Double read = Util.parseDouble(Util.find(block, "\"Bytes \\(Read\\)\"=(\\d+)"));
                Double write = Util.parseDouble(Util.find(block, "\"Bytes \\(Write\\)\"=(\\d+)"));
                if (read != null && write != null) {
                    live.drives.add(new Live.DriveLive(d.id, rates.perSecond("r" + d.id, read), rates.perSecond("w" + d.id, write), null));
                }
                break;
            }
        }
    }

    static Live.BatteryLive batteryLive(String pmset) {
        Live.BatteryLive b = new Live.BatteryLive();
        b.percent = Util.parseDouble(Util.find(pmset, "(\\d+)%"));
        b.pluggedIn = pmset.contains("'AC Power'");
        b.charging = pmset.contains("; charging") || pmset.contains("; finishing charge");
        String left = Util.find(pmset, "(\\d+:\\d+) remaining");
        if (left != null && !b.pluggedIn) {
            String[] p = left.split(":");
            b.secondsLeft = Long.parseLong(p[0]) * 3600 + Long.parseLong(p[1]) * 60;
        }
        return b;
    }
}
