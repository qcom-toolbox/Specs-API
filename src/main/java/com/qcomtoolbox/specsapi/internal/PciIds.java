package com.qcomtoolbox.specsapi.internal;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Looks names up in the pci.ids file that Linux and FreeBSD ship. Only the vendors present are kept. */
public final class PciIds {
    private final Map<Integer, String> vendors = new HashMap<Integer, String>();
    private final Map<Long, String> devices = new HashMap<Long, String>();

    public PciIds(File root, Set<Integer> wanted) {
        String[] places = {"usr/share/hwdata/pci.ids", "usr/share/misc/pci.ids", "usr/local/share/pciids/pci.ids",
                "usr/share/pci.ids", "run/current-system/sw/share/pci.ids"};
        for (String place : places) {
            File file = new File(root, place);
            if (file.canRead()) {
                try {
                    load(file, wanted);
                } catch (Exception e) {
                    // Names are a nicety; the numeric ids are still shown.
                }
                return;
            }
        }
    }

    private void load(File file, Set<Integer> wanted) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "ISO-8859-1"));
        try {
            String line;
            int vendor = -1;
            while ((line = r.readLine()) != null) {
                if (line.length() < 6 || line.charAt(0) == '#') {
                    continue;
                }
                if (line.charAt(0) == 'C' && line.charAt(1) == ' ') {
                    break; // class names follow
                }
                if (line.charAt(0) != '\t') {
                    int id = Integer.parseInt(line.substring(0, 4), 16);
                    vendor = wanted.contains(id) ? id : -1;
                    if (vendor >= 0) {
                        vendors.put(id, line.substring(4).trim());
                    }
                } else if (vendor >= 0 && line.charAt(1) != '\t') {
                    devices.put((long) vendor << 16 | Integer.parseInt(line.substring(1, 5), 16), line.substring(5).trim());
                }
            }
        } finally {
            r.close();
        }
    }

    public String vendor(int id) {
        return vendors.get(id);
    }

    public String device(int vendor, int device) {
        return devices.get((long) vendor << 16 | device);
    }

    /** "GA102 [GeForce RTX 3080]" becomes "GeForce RTX 3080": the bracketed name is the one on the box. */
    public static String marketing(String s) {
        if (s == null) {
            return null;
        }
        int a = s.indexOf('[');
        int b = s.lastIndexOf(']');
        return a >= 0 && b > a ? s.substring(a + 1, b) : s;
    }

    public static String category(int classCode) {
        int base = classCode >> 16 & 0xFF;
        int sub = classCode >> 8 & 0xFF;
        switch (base) {
            case 1:
                return sub == 8 ? "NVMe storage" : sub == 6 ? "SATA storage" : "Storage";
            case 0x0C:
                return sub == 3 ? "USB controller" : sub == 5 ? "SMBus" : "Serial bus";
            default:
                return Util.first(Util.pick(base, 2, "Network", 3, "Graphics", 4, "Audio and media", 5, "Memory",
                        6, "Bridge", 7, "Communication", 8, "System", 0x0D, "Wireless", 0x10, "Encryption",
                        0x12, "Accelerator"), "Other");
        }
    }
}
