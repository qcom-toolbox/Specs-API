package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What can be worked out about memory from what every system reports: timings from part numbers, channels from slot names. */
public final class MemoryFacts {
    private MemoryFacts() {
    }

    /** Makers who write the CAS latency in their part numbers. Group 1 is the speed where they write it in full, group 2 the latency. */
    private static final Pattern[] PARTS = {
            Pattern.compile("^CM[A-Z]\\w+?[A-Z](\\d{4})[CZ](\\d{2})"),           // Corsair CMK16GX4M2E3200C16
            Pattern.compile("^F[345]-(\\d{4,5})[CJ](\\d{2})"),                    // G.Skill F4-3200C16-8GVK, F5-6000J3038F16G
            Pattern.compile("^(?:KF|HX)[345]()\\d{2}[CS](\\d{2})"),               // Kingston KF560C36, HX432C16
            Pattern.compile("^KVR()\\d{2}[A-Z](\\d{2})"),                         // Kingston KVR32N22
            Pattern.compile("^(?:BL|CP)\\w*?G()\\w*?C(\\d{2})"),                  // Crucial BL8G32C16U4B, CP16G60C36U5B
            Pattern.compile("^AX[45][US](\\d{4})\\d+G(\\d{2})[A-Z]"),             // ADATA AX4U320038G16A
    };

    public static void complete(Hardware hw) {
        Set<String> channels = new HashSet<String>();
        boolean allNamed = !hw.memory.modules.isEmpty();
        for (Hardware.Module m : hw.memory.modules) {
            latency(m);
            String channel = Util.find(m.slot + " " + m.bank, "(?i)channel[ _-]?([A-P]|\\d{1,2})(?![A-Z])");
            // Two processors both have a channel A.
            String node = Util.find(m.slot + " " + m.bank, "(?i)\\b(?:P|CPU|NODE|PROC)[ _]?(\\d)(?!\\d)");
            allNamed &= channel != null;
            channels.add(node + "/" + (channel == null ? null : channel.toUpperCase()));
        }
        if (allNamed) {
            hw.memory.channels = channels.size();
        }
    }

    private static void latency(Hardware.Module m) {
        if (m.partNumber == null) {
            return;
        }
        for (Pattern p : PARTS) {
            Matcher x = p.matcher(m.partNumber.trim().toUpperCase());
            if (!x.find()) {
                continue;
            }
            int cl = Integer.parseInt(x.group(2));
            if (cl < 5 || cl > 60) {
                return;
            }
            m.ratedCasLatency = cl;
            // The rating is for one speed. Only when the module runs at it does the delay in nanoseconds follow.
            if (x.group(1).length() > 0 && m.configuredMts != null && Math.abs(Integer.parseInt(x.group(1)) - m.configuredMts) <= 34) {
                m.latencyNs = Math.round(cl * 20000.0 / m.configuredMts) / 10.0;
            }
            return;
        }
    }
}
