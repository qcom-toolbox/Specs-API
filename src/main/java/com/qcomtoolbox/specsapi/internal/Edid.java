package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;

import java.util.HashMap;
import java.util.Map;

/** Reads the identity block every monitor sends to the computer. */
public final class Edid {
    private static final Map<String, String> MAKERS = new HashMap<String, String>();

    static {
        String[] pairs = {
                "AAA", "Avolites", "ACI", "ASUS", "AUS", "ASUS", "ACR", "Acer", "AOC", "AOC", "APP", "Apple",
                "AUO", "AU Optronics", "BNQ", "BenQ", "BOE", "BOE", "CMN", "Innolux", "CSO", "CSOT", "DEL", "Dell",
                "ENC", "EIZO", "GBT", "Gigabyte", "GSM", "LG", "LGD", "LG Display", "HPN", "HP", "HWP", "HP",
                "HKC", "HKC", "IVM", "iiyama", "LEN", "Lenovo", "MSI", "MSI", "NEC", "NEC", "PHL", "Philips",
                "SAM", "Samsung", "SDC", "Samsung Display", "SHP", "Sharp", "SNY", "Sony", "VSC", "ViewSonic",
                "XMI", "Xiaomi", "HEC", "Hisense", "TCL", "TCL", "PAN", "Panasonic", "MEI", "Panasonic"
        };
        for (int i = 0; i < pairs.length; i += 2) {
            MAKERS.put(pairs[i], pairs[i + 1]);
        }
    }

    private Edid() {
    }

    public static boolean apply(byte[] e, Hardware.Display d) {
        if (e == null || e.length < 128 || u(e, 0) != 0 || u(e, 1) != 0xFF || u(e, 7) != 0) {
            return false;
        }
        int id = u(e, 8) << 8 | u(e, 9);
        String code = "" + (char) ('@' + (id >> 10 & 31)) + (char) ('@' + (id >> 5 & 31)) + (char) ('@' + (id & 31));
        d.manufacturer = Util.first(MAKERS.get(code), code);
        if (u(e, 17) > 0) {
            d.year = 1990 + u(e, 17);
        }
        int cmW = u(e, 21);
        int cmH = u(e, 22);
        if (cmW > 0 && cmH > 0) {
            d.diagonalInches = Math.hypot(cmW, cmH) / 2.54;
        }
        for (int o = 54; o <= 108; o += 18) {
            int clock = u(e, o) | u(e, o + 1) << 8;
            if (clock != 0) {
                if (d.nativeWidth == null) {
                    d.nativeWidth = u(e, o + 2) | (u(e, o + 4) & 0xF0) << 4;
                    d.nativeHeight = u(e, o + 5) | (u(e, o + 7) & 0xF0) << 4;
                    int mmW = u(e, o + 12) | (u(e, o + 14) & 0xF0) << 4;
                    int mmH = u(e, o + 13) | (u(e, o + 14) & 0x0F) << 8;
                    // More precise than the whole centimetres above, when it is really a size and not an aspect ratio.
                    if (mmW > 60 && mmH > 30 && Math.abs(mmW - cmW * 10) <= 10) {
                        d.diagonalInches = Math.hypot(mmW, mmH) / 25.4;
                    }
                }
            } else if (u(e, o + 3) == 0xFC) {
                d.name = text(e, o + 5);
            } else if (u(e, o + 3) == 0xFF) {
                d.serial = text(e, o + 5);
            }
        }
        return true;
    }

    private static int u(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    private static String text(byte[] e, int o) {
        String s = Util.latin1(e, o, 13);
        int end = s.indexOf('\n');
        return Util.real(end >= 0 ? s.substring(0, end) : s);
    }
}
