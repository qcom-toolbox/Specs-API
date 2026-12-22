package com.qcomtoolbox.specsapi;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Locale;

/** Turns {@link Hardware} into labelled, human-readable lines, and into text or JSON. */
public final class Report {

    /** One fact. {@code sensitive} marks what identifies this particular machine: serial numbers and addresses. */
    public static final class Row {
        public final String label;
        public final String value;
        public final boolean sensitive;

        Row(String label, String value, boolean sensitive) {
            this.label = label;
            this.value = value;
            this.sensitive = sensitive;
        }
    }

    /** A titled group of facts. Topic is one of system, board, cpu, gpu, memory, storage, network, display, device, battery. */
    public static final class Section {
        public final String topic;
        public final String title;
        public final List<Row> rows = new ArrayList<Row>();

        Section(String topic, String title) {
            this.topic = topic;
            this.title = title;
        }

        Section add(String label, Object value) {
            return add(label, value, false);
        }

        Section secret(String label, Object value) {
            return add(label, value, true);
        }

        private Section add(String label, Object value, boolean sensitive) {
            if (value != null) {
                String s = value instanceof Boolean ? (Boolean) value ? "Yes" : "No" : String.valueOf(value);
                if (s.length() > 0) {
                    rows.add(new Row(label, s, sensitive));
                }
            }
            return this;
        }
    }

    private Report() {
    }

    // ------------------------------------------------------------------ formatting

    /** Memory-style size: 1 GB is 1024 MB. */
    public static String bytes(Long b) {
        return b == null ? null : scaled(b, 1024);
    }

    /** Size as printed on a drive's label: 1 TB is 1000 GB. */
    public static String driveBytes(Long b) {
        return b == null ? null : scaled(b, 1000);
    }

    private static String scaled(double v, int base) {
        String[] units = {"B", "KB", "MB", "GB", "TB", "PB"};
        int u = 0;
        while (v >= base && u < units.length - 1) {
            v /= base;
            u++;
        }
        return number(v, v < 10 ? 2 : v < 100 ? 1 : 0) + " " + units[u];
    }

    public static String rate(double bytesPerSecond) {
        return scaled(bytesPerSecond, 1000) + "/s";
    }

    public static String hertz(Number hz) {
        if (hz == null) {
            return null;
        }
        double v = hz.doubleValue();
        return v >= 1e9 ? number(v / 1e9, 2) + " GHz" : number(v / 1e6, 0) + " MHz";
    }

    public static String bits(Long b) {
        return b == null ? null : b >= 1000000000L ? number(b / 1e9, 1) + " Gb/s" : number(b / 1e6, 0) + " Mb/s";
    }

    /** Fixed decimals without trailing zeros, always with a point. */
    public static String number(double v, int decimals) {
        String s = String.format(Locale.ENGLISH, "%." + decimals + "f", v);
        return s.indexOf('.') < 0 ? s : s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    public static String duration(Long seconds) {
        if (seconds == null) {
            return null;
        }
        long d = seconds / 86400;
        long h = seconds / 3600 % 24;
        long m = seconds / 60 % 60;
        return d > 0 ? d + " d " + h + " h" : h > 0 ? h + " h " + m + " min" : m + " min";
    }

    private static String hex(Integer v) {
        return v == null ? null : String.format("%04X", v & 0xFFFF);
    }

    private static String join(List<String> l, String separator) {
        StringBuilder s = new StringBuilder();
        for (String x : l) {
            s.append(s.length() == 0 ? "" : separator).append(x);
        }
        return s.toString();
    }

    private static String pair(String a, String b) {
        return a == null ? b : b == null || a.toLowerCase().contains(b.toLowerCase()) ? a
                : b.toLowerCase().startsWith(a.toLowerCase()) ? b : a + " " + b;
    }

    private static String resolution(Integer w, Integer h) {
        return w == null || h == null ? null : w + " \u00D7 " + h;
    }

    // ------------------------------------------------------------------ sections

    public static List<Section> sections(Hardware hw) {
        List<Section> out = new ArrayList<Section>();
        Hardware.Os os = hw.os;
        out.add(new Section("system", "Operating system").add("Name", os.name).add("Version", os.version).add("Build", os.build)
                .add("Kernel", os.kernel).add("Architecture", os.architecture).secret("Computer name", os.hostname)
                .add("Desktop", os.desktop).add("Display server", os.displayServer).add("Runs inside", os.hypervisor)
                .add("Installed", os.installedEpochSeconds == null ? null
                        : new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date(os.installedEpochSeconds * 1000))));
        out.add(new Section("system", "Startup and security").add("Firmware mode", os.firmwareMode)
                .add("Secure Boot", os.secureBoot == null ? null : os.secureBoot ? "On" : "Off").add("Security chip", os.tpm));

        Hardware.Board b = hw.board;
        out.add(new Section("board", "Computer").add("Maker", b.systemVendor).add("Model", b.systemModel)
                .add("Form", b.chassis).secret("Serial number", b.systemSerial));
        out.add(new Section("board", "Motherboard").add("Maker", b.vendor).add("Model", b.model).add("Version", b.version)
                .secret("Serial number", b.serial));
        out.add(new Section("board", "Firmware").add("Maker", b.biosVendor).add("Version", b.biosVersion).add("Date", b.biosDate)
                .add("SMBIOS", b.smbiosVersion));
        Section slots = new Section("board", "Expansion slots");
        for (Hardware.Slot s : b.slots) {
            slots.add(s.name, (s.type == null ? "Slot" : s.type) + (s.inUse == null ? "" : s.inUse ? ", in use" : ", free"));
        }
        out.add(slots);

        Hardware.Cpu c = hw.cpu;
        out.add(new Section("cpu", "Processor").add("Name", c.name).add("Maker", c.vendor).add("Design", c.microarchitecture)
                .add("Architecture", c.architecture).add("Socket", c.socket)
                .add("Processors", c.packages != null && c.packages > 1 ? c.packages : null)
                .add("Processor sockets", c.sockets != null && c.sockets > 1 ? c.sockets : null)
                .add("Cores", c.cores == null ? null : c.performanceCores == null ? c.cores.toString()
                        : c.cores + " (" + c.performanceCores + " performance + " + c.efficiencyCores + " efficiency)")
                .add("Threads", c.threads).add("Base clock", hertz(c.baseHz)).add("Maximum clock", hertz(c.maxHz))
                .add("Bus clock", hertz(c.busHz)));
        Section caches = new Section("cpu", "Cache");
        for (Hardware.Cache k : c.caches) {
            String label = "Level " + k.level + (k.type.equals("Unified") ? "" : " " + k.type.toLowerCase());
            caches.add(label, (k.count > 1 ? k.count + " \u00D7 " : "") + bytes(k.bytes) + (k.ways == null ? "" : ", " + k.ways + "-way"));
        }
        out.add(caches);
        out.add(new Section("cpu", "Identity").add("Family", c.family).add("Model", c.model).add("Stepping", c.stepping)
                .add("Microcode", c.microcode).add("Virtualization", c.virtualization)
                .add("Instructions", join(c.features, ", ")));

        for (Hardware.Gpu g : hw.gpus) {
            Section s = new Section("gpu", g.name == null ? "Graphics" : g.name);
            s.add("Maker", g.vendor).add("Design", g.architecture)
                    .add("Memory", g.vramBytes == null ? null : g.sharedMemory() ? "Shared with system" : bytes(g.vramBytes))
                    .add("Can borrow", g.sharedBytes == null || g.sharedBytes == 0 ? null : bytes(g.sharedBytes) + " of system memory")
                    .add("Memory type", pair(g.memoryMaker, g.memoryType))
                    .add("Memory bandwidth", g.memoryBytesPerSecond == null ? null : Math.round(g.memoryBytesPerSecond / 1e9) + " GB/s")
                    .add("Memory bus", g.busWidthBits == null ? null : g.busWidthBits + "-bit").add("Shader cores", g.cores)
                    .add("Maximum core clock", hertz(g.maxCoreHz)).add("Maximum memory clock", hertz(g.maxMemoryHz))
                    .add("Power limit", g.powerLimitWatts == null ? null : number(g.powerLimitWatts, 0) + " W")
                    .add("Slot link now", g.pcieCurrent).add("Slot link maximum", g.pcieMax).add("Graphics API", g.api)
                    .add("Driver", g.driver).add("Driver version", g.driverVersion).add("Driver date", g.driverDate)
                    .add("Video BIOS", g.biosVersion)
                    .add("Device ID", g.vendorId == null || g.deviceId == null ? null : hex(g.vendorId) + ":" + hex(g.deviceId));
            out.add(s);
        }

        Hardware.Memory m = hw.memory;
        out.add(new Section("memory", "Memory").add("Usable", bytes(m.totalBytes))
                .add("Slots", m.slots == null ? null : m.modules.size() + " of " + m.slots + " in use")
                .add("Board supports up to", bytes(m.maxCapacityBytes)).add("Error correction", m.errorCorrection)
                .add("Channels in use", m.channels));
        for (Hardware.Module x : m.modules) {
            out.add(new Section("memory", x.slot == null ? "Module" : pair(x.slot, x.bank)).add("Size", bytes(x.bytes))
                    .add("Type", pair(x.type, x.formFactor)).add("Running at", x.configuredMts == null ? null : x.configuredMts + " MT/s")
                    .add("Rated for", x.ratedMts == null ? null : x.ratedMts + " MT/s")
                    .add("Rated latency", x.ratedCasLatency == null ? null
                            : "CL" + x.ratedCasLatency + (x.latencyNs == null ? "" : " (" + number(x.latencyNs, 1) + " ns)"))
                    .add("Voltage", x.voltage == null ? null : number(x.voltage, 2) + " V").add("Ranks", x.ranks)
                    .add("Maker", x.manufacturer).add("Part number", x.partNumber).secret("Serial number", x.serial));
        }

        for (Hardware.Drive d : hw.drives) {
            out.add(new Section("storage", d.model == null ? "Drive " + d.id : pair(d.vendor, d.model))
                    .add("Size", driveBytes(d.bytes)).add("Kind", pair(d.bus, d.kind)).add("Link", d.link)
                    .add("Health", d.healthPercent == null ? null : d.healthPercent + "%")
                    .add("Temperature", d.temperature == null ? null : number(d.temperature, 0) + " \u00B0C")
                    .add("Powered on", d.powerOnHours == null ? null : d.powerOnHours + " hours").add("Power cycles", d.powerCycles)
                    .add("Total read", driveBytes(d.bytesRead)).add("Total written", driveBytes(d.bytesWritten))
                    .add("Unsafe shutdowns", d.unsafeShutdowns).add("Media errors", d.mediaErrors).add("TRIM", d.trim)
                    .add("Removable", Boolean.TRUE.equals(d.removable) ? true : null)
                    .add("Firmware", d.firmware).secret("Serial number", d.serial));
        }
        Section volumes = new Section("storage", "Volumes");
        for (Hardware.Volume v : hw.volumes) {
            volumes.add(v.mount + (v.label == null ? "" : " " + v.label), bytes(v.freeBytes) + " free of " + bytes(v.totalBytes)
                    + (v.fileSystem == null ? "" : ", " + v.fileSystem));
        }
        out.add(volumes);

        for (Hardware.Network n : hw.networks) {
            out.add(new Section("network", n.name).add("Adapter", n.description).add("Kind", n.kind).add("Connected", n.connected)
                    .add("Link speed", bits(n.bitsPerSecond)).add("MTU", n.mtu).secret("MAC address", n.mac)
                    .secret("IP address", join(n.addresses, ", ")));
        }
        for (Hardware.Display d : hw.displays) {
            out.add(new Section("display", d.name == null ? "Display" : pair(d.manufacturer, d.name))
                    .add("Running at", d.width == null ? null : resolution(d.width, d.height)
                            + (d.refreshHz == null ? "" : ", " + number(d.refreshHz, 2) + " Hz"))
                    .add("Native resolution", resolution(d.nativeWidth, d.nativeHeight))
                    .add("Size", d.diagonalInches == null ? null : number(d.diagonalInches, 1) + "\u2033")
                    .add("Connection", d.connection).add("Colour depth", d.bitsPerPixel == null ? null : d.bitsPerPixel + "-bit")
                    .add("Made in", d.year).add("Main display", d.primary).secret("Serial number", d.serial));
        }
        String[] buses = {"PCI", "USB", "Audio"};
        String[] titles = {"Internal devices", "USB devices", "Audio devices"};
        for (int i = 0; i < buses.length; i++) {
            Section s = new Section("device", titles[i]);
            // Real devices first, plumbing such as bridges last, and identical ones on a single line.
            Map<String, Integer> plumbing = new LinkedHashMap<String, Integer>();
            Map<String, Integer> shown = new LinkedHashMap<String, Integer>();
            for (Hardware.Device d : hw.devices) {
                if (d.bus.equals(buses[i])) {
                    String line = (d.name == null ? "Unnamed device" : d.name) + '\t' + (d.link != null
                            ? pair(d.category, "\u00B7 " + d.link)
                            : d.category != null ? d.category : d.vendor != null ? d.vendor : "Connected");
                    Map<String, Integer> to = "System".equals(d.category) ? plumbing : shown;
                    Integer n = to.get(line);
                    to.put(line, n == null ? 1 : n + 1);
                }
            }
            shown.putAll(plumbing);
            for (Map.Entry<String, Integer> e : shown.entrySet()) {
                String[] line = e.getKey().split("\t", 2);
                s.add((e.getValue() == 1 ? "" : e.getValue() + " \u00D7 ") + line[0], line[1]);
            }
            out.add(s);
        }
        if (hw.battery != null) {
            Hardware.Battery p = hw.battery;
            out.add(new Section("battery", "Battery").add("Name", p.name).add("Maker", p.manufacturer).add("Chemistry", p.chemistry)
                    .add("Health", p.healthPercent() == null ? null : p.healthPercent() + "%")
                    .add("Holds", p.fullWh == null ? null : number(p.fullWh, 1) + " Wh")
                    .add("Held when new", p.designWh == null ? null : number(p.designWh, 1) + " Wh").add("Charge cycles", p.cycles));
        }
        for (int i = out.size() - 1; i >= 0; i--) {
            if (out.get(i).rows.isEmpty()) {
                out.remove(i);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ export

    /** @param includeSensitive whether serial numbers, addresses and the computer's name may appear */
    public static String text(Hardware hw, Live live, boolean includeSensitive) {
        StringBuilder s = new StringBuilder();
        String nl = System.getProperty("line.separator");
        for (Section section : sections(hw)) {
            s.append(section.title).append(nl);
            for (Row r : section.rows) {
                if (includeSensitive || !r.sensitive) {
                    s.append(String.format("  %-24s %s", r.label, r.value)).append(nl);
                }
            }
            s.append(nl);
        }
        if (live != null) {
            s.append("Sensors").append(nl);
            for (Sensor x : live.sensors) {
                s.append(String.format("  %-24s %s", x.name, number(x.value, 2) + " " + x.unit + "  (" + x.device + ")")).append(nl);
            }
        }
        return s.toString();
    }

    private static final List<String> SENSITIVE = java.util.Arrays.asList("serial", "systemSerial", "hostname", "mac", "addresses");

    public static String json(Hardware hw, Live live, boolean includeSensitive) {
        StringBuilder s = new StringBuilder("{\"hardware\":");
        write(hw, s, includeSensitive);
        s.append(",\"live\":");
        write(live, s, includeSensitive);
        return s.append('}').toString();
    }

    private static void write(Object o, StringBuilder s, boolean sensitive) {
        if (o == null) {
            s.append("null");
        } else if (o instanceof Double) {
            double d = (Double) o;
            s.append(Double.isNaN(d) || Double.isInfinite(d) ? "null" : String.valueOf(d));
        } else if (o instanceof Number || o instanceof Boolean) {
            s.append(o);
        } else if (o instanceof String || o instanceof Enum) {
            quote(o.toString(), s);
        } else if (o instanceof double[]) {
            List<Object> l = new ArrayList<Object>();
            for (double d : (double[]) o) {
                l.add(d);
            }
            write(l, s, sensitive);
        } else if (o instanceof List) {
            s.append('[');
            String comma = "";
            for (Object x : (List<?>) o) {
                s.append(comma);
                write(x, s, sensitive);
                comma = ",";
            }
            s.append(']');
        } else {
            s.append('{');
            String comma = "";
            for (Field f : o.getClass().getFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !sensitive && SENSITIVE.contains(f.getName())) {
                    continue;
                }
                s.append(comma);
                quote(f.getName(), s);
                s.append(':');
                try {
                    write(f.get(o), s, sensitive);
                } catch (IllegalAccessException e) {
                    s.append("null");
                }
                comma = ",";
            }
            s.append('}');
        }
    }

    private static void quote(String v, StringBuilder s) {
        s.append('"');
        for (char ch : v.toCharArray()) {
            if (ch == '"' || ch == '\\') {
                s.append('\\').append(ch);
            } else if (ch < 32) {
                s.append(String.format("\\u%04x", (int) ch));
            } else {
                s.append(ch);
            }
        }
        s.append('"');
    }
}
