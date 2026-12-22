package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;

import static com.qcomtoolbox.specsapi.internal.Util.pick;

/** Names that chips identify only by number. */
public final class CpuNames {
    private CpuNames() {
    }

    public static void describe(Hardware.Cpu c) {
        // The name wins: virtual machines put their own maker in the vendor field.
        if (c.vendor != null || c.name != null) {
            String v = (c.name != null && c.name.matches("(?i)(amd|intel|apple)\\b.*") ? c.name : "" + c.vendor).toLowerCase();
            c.vendor = v.contains("intel") ? "Intel" : v.contains("amd") || v.contains("advanced micro") ? "AMD"
                    : v.contains("apple") ? "Apple" : v.contains("qualcomm") ? "Qualcomm" : c.vendor;
        }
        if (c.microarchitecture == null && c.family != null && c.model != null) {
            c.microarchitecture = "AMD".equals(c.vendor) ? amd(c.family, c.model)
                    : "Intel".equals(c.vendor) && c.family == 6 ? intel(c.model) : null;
        }
    }

    static String amd(int family, int model) {
        return pick(family,
                0x10, "K10",
                0x15, model < 0x10 ? "Bulldozer / Piledriver" : model < 0x30 ? "Piledriver"
                    : model < 0x60 ? "Steamroller" : "Excavator",
                0x16, model < 0x30 ? "Jaguar" : "Puma",
                0x17, model == 0x08 || model == 0x18 ? "Zen+" : model < 0x30 ? "Zen" : "Zen 2",
                0x19, model < 0x10 ? "Zen 3" : model < 0x20 ? "Zen 4" : model < 0x40 ? "Zen 3"
                    : model < 0x50 ? "Zen 3+" : model < 0x60 ? "Zen 3" : "Zen 4",
                0x1A, model < 0x50 || model >= 0x60 && model < 0x80 ? "Zen 5" : null);
    }

    static String intel(int model) {
        return pick(model,
                0x0F, "Core", 0x17, "Penryn", 0x1D, "Penryn", 0x1A, "Nehalem", 0x1E, "Nehalem",
                0x2E, "Nehalem", 0x25, "Westmere", 0x2C, "Westmere", 0x2F, "Westmere",
                0x2A, "Sandy Bridge", 0x2D, "Sandy Bridge", 0x3A, "Ivy Bridge", 0x3E, "Ivy Bridge",
                0x3C, "Haswell", 0x3F, "Haswell", 0x45, "Haswell", 0x46, "Haswell", 0x3D, "Broadwell",
                0x47, "Broadwell", 0x4F, "Broadwell", 0x56, "Broadwell", 0x4E, "Skylake", 0x5E, "Skylake",
                0x55, "Skylake", 0x8E, "Kaby Lake / Coffee Lake", 0x9E, "Kaby Lake / Coffee Lake",
                0xA5, "Comet Lake", 0xA6, "Comet Lake", 0x6A, "Ice Lake", 0x6C, "Ice Lake",
                0x7D, "Ice Lake", 0x7E, "Ice Lake", 0x8C, "Tiger Lake", 0x8D, "Tiger Lake",
                0xA7, "Rocket Lake", 0x97, "Alder Lake", 0x9A, "Alder Lake", 0xBE, "Alder Lake-N",
                0xB7, "Raptor Lake", 0xBA, "Raptor Lake", 0xBF, "Raptor Lake", 0xAA, "Meteor Lake",
                0xAC, "Meteor Lake", 0xC5, "Arrow Lake", 0xC6, "Arrow Lake", 0xB5, "Arrow Lake",
                0xBD, "Lunar Lake", 0xCC, "Panther Lake", 0x8F, "Sapphire Rapids", 0xCF, "Emerald Rapids",
                0xAD, "Granite Rapids", 0xAE, "Granite Rapids", 0xAF, "Sierra Forest",
                0x7A, "Goldmont Plus", 0x5C, "Goldmont", 0x5F, "Goldmont", 0x96, "Tremont",
                0x9C, "Tremont", 0x37, "Silvermont / Airmont", 0x4D, "Silvermont / Airmont",
                0x4C, "Silvermont / Airmont");
    }

    /** ARM cores name themselves by implementer and part number. */
    public static String armPart(int implementer, int part) {
        if (implementer == 0x41) {
            return pick(part,
                0xD03, "Cortex-A53", 0xD04, "Cortex-A35", 0xD05, "Cortex-A55", 0xD07, "Cortex-A57",
                0xD08, "Cortex-A72", 0xD09, "Cortex-A73", 0xD0A, "Cortex-A75", 0xD0B, "Cortex-A76",
                0xD0C, "Neoverse N1", 0xD0D, "Cortex-A77", 0xD40, "Neoverse V1", 0xD41, "Cortex-A78",
                0xD44, "Cortex-X1", 0xD46, "Cortex-A510", 0xD47, "Cortex-A710", 0xD48, "Cortex-X2",
                0xD49, "Neoverse N2", 0xD4F, "Neoverse V2");
        }
        return implementer == 0x51 ? "Qualcomm Kryo / Oryon" : implementer == 0x61 ? "Apple Silicon" : null;
    }
}
