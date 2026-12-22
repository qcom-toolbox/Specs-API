package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.qcomtoolbox.specsapi.internal.Util.first;
import static com.qcomtoolbox.specsapi.internal.Util.pick;
import static com.qcomtoolbox.specsapi.internal.Util.real;

/**
 * Reads the SMBIOS table the firmware leaves in memory. It is the same format on every PC, so one
 * parser serves Windows, Linux, FreeBSD and Intel Macs.
 */
public final class Smbios {

    private static final class Entry {
        final int type;
        final byte[] raw;
        final int start;
        final int length;
        final List<String> strings;

        Entry(int type, byte[] raw, int start, int length, List<String> strings) {
            this.type = type;
            this.raw = raw;
            this.start = start;
            this.length = length;
            this.strings = strings;
        }

        boolean has(int offset, int size) {
            return offset + size <= length;
        }

        int u8(int o) {
            return has(o, 1) ? raw[start + o] & 0xFF : 0;
        }

        int u16(int o) {
            return has(o, 2) ? u8(o) | u8(o + 1) << 8 : 0;
        }

        long u32(int o) {
            return has(o, 4) ? (u16(o) | (long) u16(o + 2) << 16) & 0xFFFFFFFFL : 0;
        }

        long u64(int o) {
            return has(o, 8) ? u32(o) | u32(o + 4) << 32 : 0;
        }

        String string(int o) {
            int i = u8(o);
            return i == 0 || i > strings.size() ? null : real(strings.get(i - 1));
        }
    }

    private Smbios() {
    }

    private static List<Entry> split(byte[] t) {
        List<Entry> out = new ArrayList<Entry>();
        int p = 0;
        while (p + 4 <= t.length) {
            int type = t[p] & 0xFF;
            int length = t[p + 1] & 0xFF;
            if (length < 4 || p + length > t.length) {
                break;
            }
            List<String> strings = new ArrayList<String>();
            int s = p + length;
            while (s < t.length && t[s] != 0) {
                int e = s;
                while (e < t.length && t[e] != 0) e++;
                strings.add(Util.latin1(t, s, e - s));
                s = e + 1;
            }
            // With no strings the area is two zero bytes; otherwise one more after the last terminator.
            out.add(new Entry(type, t, p, length, strings));
            p = strings.isEmpty() ? s + 2 : s + 1;
            if (type == 127) {
                break;
            }
        }
        return out;
    }

    /** Fills in whatever the table knows. Values already set by the operating system win. */
    public static void apply(byte[] table, Hardware hw) {
        int slots = 0;
        int sockets = 0;
        for (Entry e : split(table)) {
            Hardware.Board b = hw.board;
            switch (e.type) {
                case 0:
                    bios(e, b);
                    break;
                case 1:
                    b.systemVendor = first(e.string(4), b.systemVendor);
                    b.systemModel = first(e.string(5), b.systemModel);
                    b.systemSerial = first(e.string(7), b.systemSerial);
                    break;
                case 2:
                    b.vendor = first(b.vendor, e.string(4));
                    b.model = first(b.model, e.string(5));
                    b.version = first(b.version, e.string(6));
                    b.serial = first(b.serial, e.string(7));
                    break;
                case 3:
                    b.chassis = first(b.chassis, chassis(e.u8(5) & 0x7F));
                    break;
                case 4:
                    sockets++;
                    cpu(e, hw.cpu);
                    break;
                case 9:
                    slot(e, b);
                    break;
                case 16:
                    array(e, hw.memory);
                    break;
                case 17:
                    slots++;
                    module(e, hw.memory);
                    break;
                default:
                    break;
            }
        }
        if (hw.cpu.caches.isEmpty()) {
            caches(split(table), hw.cpu);
        }
        if (sockets > 0) {
            hw.cpu.sockets = sockets;
        }
        if (slots > 0) {
            hw.memory.slots = slots;
        }
    }

    private static void bios(Entry e, Hardware.Board b) {
        b.biosVendor = first(e.string(4), b.biosVendor);
        b.biosVersion = first(e.string(5), b.biosVersion);
        b.biosDate = first(isoDate(e.string(8)), b.biosDate);
    }

    /** SMBIOS dates are month first: 03/21/2024. */
    public static String isoDate(String d) {
        if (d != null && d.matches("\\d{2}/\\d{2}/\\d{4}")) {
            return d.substring(6) + "-" + d.substring(0, 2) + "-" + d.substring(3, 5);
        }
        return d;
    }

    private static void cpu(Entry e, Hardware.Cpu c) {
        if ((e.u8(0x18) & 0x40) == 0) {
            return; // empty socket
        }
        String socket = e.string(4);
        c.socket = first(c.socket, socket == null || socket.matches("(?i)(CPU|Proc|Processor|P)[ _]?\\d*") ? null : socket);
        c.name = first(c.name, e.string(0x10));
        c.vendor = first(c.vendor, e.string(7));
        if (c.busHz == null && e.u16(0x12) > 0) {
            c.busHz = e.u16(0x12) * 1000000L;
        }
        if (c.maxHz == null && e.u16(0x14) > 0) {
            c.maxHz = e.u16(0x14) * 1000000L;
        }
        if (c.baseHz == null && e.u16(0x16) > 0) {
            c.baseHz = e.u16(0x16) * 1000000L;
        }
    }

    private static void caches(List<Entry> entries, Hardware.Cpu cpu) {
        for (Entry e : entries) {
            if (e.type != 7 || (e.u16(5) & 0x80) == 0) {
                continue; // disabled or not a cache
            }
            long size = e.u32(0x17);
            long bytes = size == 0 ? kib(e.u16(9), 15) : kib(size, 31);
            if (bytes > 0) {
                String type = Util.first(pick(e.u8(0x11),
                3, "Instruction", 4, "Data"), "Unified");
                // Firmware reports the total for the level, so this is one entry rather than one per core.
                cpu.caches.add(new Hardware.Cache((e.u16(5) & 7) + 1, type, bytes, 1, null, null));
            }
        }
    }

    private static long kib(long v, int granularityBit) {
        long mask = (1L << granularityBit) - 1;
        return (v & mask) * ((v >> granularityBit & 1) == 1 ? 65536 : 1024);
    }

    private static void slot(Entry e, Hardware.Board b) {
        int type = e.u8(5);
        String generation = type >= 0xA5 && type <= 0xAA ? "PCIe" + lanes(type - 0xA5)
                : type >= 0xAB && type <= 0xB0 ? "PCIe 2.0" + lanes(type - 0xAB)
                : type >= 0xB1 && type <= 0xB6 ? "PCIe 3.0" + lanes(type - 0xB1)
                : type >= 0xB8 && type <= 0xBD ? "PCIe 4.0" + lanes(type - 0xB8)
                : type >= 0xBE && type <= 0xC3 ? "PCIe 5.0" + lanes(type - 0xBE)
                : pick(type,
                6, "PCI", 0x14, "M.2", 0x15, "M.2", 0x16, "M.2", 0x17, "M.2", 0x1F, "U.2 / Mini PCIe",
                0x20, "U.2 / Mini PCIe", 0x21, "U.2 / Mini PCIe", 0x22, "U.2 / Mini PCIe",
                0x23, "U.2 / Mini PCIe", 0x24, "U.2 / Mini PCIe", 0x25, "U.2 / Mini PCIe");
        int usage = e.u8(7);
        Boolean used = usage == 3 ? Boolean.FALSE : usage == 4 ? Boolean.TRUE : null;
        String name = e.string(4);
        if (name != null) {
            b.slots.add(new Hardware.Slot(name, generation, used));
        }
    }

    private static String lanes(int i) {
        return new String[]{"", " x1", " x2", " x4", " x8", " x16"}[i];
    }

    private static void array(Entry e, Hardware.Memory m) {
        if (e.u8(5) != 3) {
            return; // not system memory
        }
        m.errorCorrection = first(m.errorCorrection, pick(e.u8(6),
                3, "None", 4, "Parity", 5, "Single-bit ECC", 6, "Multi-bit ECC", 7, "CRC"));
        long kb = e.u32(7);
        long bytes = kb == 0x80000000L ? e.u64(0x0F) : kb * 1024;
        if (bytes > 0) {
            m.maxCapacityBytes = (m.maxCapacityBytes == null ? 0 : m.maxCapacityBytes) + bytes;
        }
    }

    private static void module(Entry e, Hardware.Memory mem) {
        int size = e.u16(0x0C);
        if (size == 0) {
            return; // empty slot
        }
        Hardware.Module m = new Hardware.Module();
        if (size == 0x7FFF) {
            m.bytes = (e.u32(0x1C) & 0x7FFFFFFF) * Util.MIB;
        } else if (size != 0xFFFF) {
            m.bytes = (size & 0x8000) != 0 ? (size & 0x7FFF) * 1024L : size * Util.MIB;
        }
        m.slot = e.string(0x10);
        m.bank = e.string(0x11);
        m.formFactor = pick(e.u8(0x0E),
                0x09, "DIMM", 0x0D, "SO-DIMM", 0x0F, "FB-DIMM", 0x05, "Soldered", 0x0B, "Soldered",
                0x10, "Soldered", 0x11, "CAMM");
        m.type = pick(e.u8(0x12),
                0x12, "DDR", 0x13, "DDR2", 0x18, "DDR3", 0x1A, "DDR4", 0x1B, "LPDDR", 0x1C, "LPDDR2",
                0x1D, "LPDDR3", 0x1E, "LPDDR4", 0x20, "HBM", 0x21, "HBM2", 0x22, "DDR5", 0x23, "LPDDR5",
                0x24, "HBM3");
        m.ratedMts = speed(e, 0x15, 0x54);
        m.configuredMts = speed(e, 0x20, 0x58);
        m.partNumber = e.string(0x1A);
        m.serial = e.string(0x18);
        String maker = e.string(0x17);
        if (maker != null && maker.matches("[0-9A-Fa-f]{4}([0-9A-Fa-f]{8})?")) {
            maker = first(jedec(Integer.parseInt(maker.substring(0, 2), 16), Integer.parseInt(maker.substring(2, 4), 16)), maker);
        }
        m.manufacturer = first(maker, jedec(e.u8(0x2C), e.u8(0x2D)));
        int ranks = e.u8(0x1B) & 0x0F;
        m.ranks = ranks == 0 ? null : ranks;
        int mv = e.u16(0x26);
        m.voltage = mv == 0 ? null : mv / 1000.0;
        int width = e.u16(0x0A);
        m.dataWidthBits = width == 0 || width == 0xFFFF ? null : width;
        mem.modules.add(m);
    }

    private static Integer speed(Entry e, int offset, int extended) {
        int v = e.u16(offset);
        if (v == 0xFFFF) {
            v = (int) (e.u32(extended) & 0x7FFFFFFF);
        }
        return v == 0 ? null : v;
    }

    private static final Map<Integer, String> JEDEC = new LinkedHashMap<Integer, String>();

    static {
        Object[] ids = {0x002C, "Micron", 0x00CE, "Samsung", 0x00AD, "SK hynix", 0x0198, "Kingston", 0x029E, "Corsair",
                0x04CD, "G.Skill", 0x059B, "Crucial", 0x04CB, "ADATA", 0x04EF, "Team Group", 0x0502, "Patriot",
                0x030B, "Nanya", 0x014F, "Transcend", 0x0194, "SMART Modular", 0x02FE, "Elpida", 0x0A91, "CXMT"};
        for (int i = 0; i < ids.length; i += 2) {
            JEDEC.put((Integer) ids[i], (String) ids[i + 1]);
        }
    }

    /** JEDEC maker code. The top bit of each byte in the bank number is parity. */
    private static String jedec(int bank, int code) {
        return JEDEC.get((bank & 0x7F) << 8 | code);
    }

    private static String chassis(int t) {
        return pick(t,
                3, "Desktop", 4, "Tower", 5, "Tower", 6, "Tower", 7, "Tower", 8, "Laptop", 9, "Laptop",
                10, "Laptop", 14, "Laptop", 11, "Handheld", 13, "All-in-one", 15, "Mini PC", 16, "Mini PC",
                35, "Mini PC", 36, "Mini PC", 17, "Server", 23, "Server", 28, "Server", 29, "Server",
                30, "Tablet", 31, "Convertible", 32, "Convertible");
    }
}
