package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

/** Commands that macOS and the BSDs share. */
public final class UnixTools {
    private UnixTools() {
    }

    /** Traffic counters from "netstat -ibn". Columns vary by system, so they are found by their headings. */
    public static void traffic(String netstat, Rates rates, Live live) {
        String[] lines = netstat.split("\n");
        String[] head = lines[0].trim().split("\\s+");
        int in = -1;
        int out = -1;
        for (int i = 0; i < head.length; i++) {
            in = head[i].equals("Ibytes") ? head.length - i : in;
            out = head[i].equals("Obytes") ? head.length - i : out;
        }
        Set<String> seen = new HashSet<String>();
        for (int i = 1; i < lines.length && in > 0 && out > 0; i++) {
            String[] p = lines[i].trim().split("\\s+");
            String id = p[0].replace("*", "");
            // The address column can be blank, so count from the right.
            if (p.length < in || !lines[i].contains("<Link#") || id.startsWith("lo") || !seen.add(id)) {
                continue;
            }
            Double down = Util.parseDouble(p[p.length - in]);
            Double up = Util.parseDouble(p[p.length - out]);
            if (down != null && up != null) {
                live.networks.add(new Live.NetworkLive(id, rates.perSecond("in" + id, down), rates.perSecond("out" + id, up)));
            }
        }
    }

    /** Kind, speed and link state from "ifconfig". */
    public static void media(String ifconfig, Hardware hw) {
        for (String block : ifconfig.split("\n(?=\\S)")) {
            String id = Util.find(block, "^([\\w.]+): ");
            for (Hardware.Network n : hw.networks) {
                if (!n.id.equals(id)) {
                    continue;
                }
                String media = first(Util.find(block, "^\\s*media: (.*)$"), "");
                String status = Util.find(block, "^\\s*status: (.*)$");
                n.connected = status == null ? n.connected : Boolean.valueOf(status.matches("active|associated"));
                if (n.kind == null) {
                    n.kind = media.contains("802.11") || block.contains("ssid ") ? "Wi-Fi" : media.contains("Ethernet") ? "Ethernet"
                            : media.contains("base") ? "Ethernet" : "Virtual";
                }
                Double rate = Util.parseDouble(Util.find(media, "(\\d+)G?[bB]ase"));
                if (rate != null && Boolean.TRUE.equals(n.connected)) {
                    n.bitsPerSecond = (long) (rate * (media.matches(".*\\dG[bB]ase.*") ? 1e9 : 1e6));
                }
            }
        }
    }

    private static String first(String a, String b) {
        return Util.first(a, b);
    }

    /** Mounted file systems from "mount", whose lines read "/dev/ada0p2 on / (ufs, local)". */
    public static void volumes(String mount, Hardware hw) {
        for (String line : mount.split("\n")) {
            int on = line.indexOf(" on ");
            int paren = line.lastIndexOf(" (");
            if (on < 0 || paren < on) {
                continue;
            }
            String device = line.substring(0, on);
            String at = line.substring(on + 4, paren);
            String type = line.substring(paren + 2).split("[,)]")[0];
            boolean systemPart = (at.startsWith("/System/") || at.startsWith("/private/")) && !at.equals("/System/Volumes/Data")
                    || at.equals("/") && mount.contains(" on /System/Volumes/Data ");
            boolean zfsPart = type.equals("zfs") && !at.equals("/") && device.indexOf('/') != device.lastIndexOf('/');
            if (!(device.startsWith("/dev/") || type.equals("zfs")) || type.equals("devfs") || systemPart || zfsPart) {
                continue;
            }
            File f = new File(at);
            Hardware.Volume v = new Hardware.Volume();
            v.mount = at.equals("/System/Volumes/Data") ? "/" : at;
            v.fileSystem = type;
            v.totalBytes = f.getTotalSpace();
            v.freeBytes = f.getUsableSpace();
            v.driveId = Util.find(device, "^/dev/(disk\\d+|[a-z]+\\d+)");
            if (v.totalBytes > 0) {
                hw.volumes.add(v);
            }
        }
    }
}
