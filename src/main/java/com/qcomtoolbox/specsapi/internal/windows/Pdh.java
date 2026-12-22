package com.qcomtoolbox.specsapi.internal.windows;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Windows performance counters, by their English names whatever the system language. */
final class Pdh {
    private static final int DOUBLE_NO_CAP = 0x200 | 0x8000;
    private final Pointer query;
    private final Map<String, Pointer> counters = new HashMap<String, Pointer>();

    Pdh(String... paths) {
        PointerByReference q = new PointerByReference();
        Win.call("pdh", "PdhOpenQueryW", null, Pointer.NULL, q);
        query = q.getValue();
        for (String path : paths) {
            PointerByReference c = new PointerByReference();
            if (Win.call("pdh", "PdhAddEnglishCounterW", query, Win.w(path), Pointer.NULL, c) == 0) {
                counters.put(path, c.getValue());
            }
        }
        collect();
    }

    void collect() {
        Win.call("pdh", "PdhCollectQueryData", query);
    }

    /** Current value of every instance the path's wildcard matches. */
    Map<String, Double> values(String path) {
        Map<String, Double> out = new LinkedHashMap<String, Double>();
        Pointer counter = counters.get(path);
        if (counter == null) {
            return out;
        }
        IntByReference size = new IntByReference();
        IntByReference count = new IntByReference();
        Win.call("pdh", "PdhGetFormattedCounterArrayW", counter, DOUBLE_NO_CAP, size, count, null);
        if (size.getValue() <= 0) {
            return out;
        }
        Memory items = new Memory(size.getValue());
        if (Win.call("pdh", "PdhGetFormattedCounterArrayW", counter, DOUBLE_NO_CAP, size, count, items) != 0) {
            return out;
        }
        for (int i = 0; i < count.getValue(); i++) {
            long at = i * 24L; // name pointer, status and a double: 24 bytes on 32 and 64 bits alike
            int status = items.getInt(at + 8);
            if (status == 0 || status == 1) {
                String name = items.getPointer(at).getWideString(0);
                Double before = out.get(name);
                out.put(name, items.getDouble(at + 16) + (before == null ? 0 : before));
            }
        }
        return out;
    }
}
