package com.qcomtoolbox.specsapi.internal;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.ptr.LongByReference;

import java.nio.ByteOrder;

/** Reads kernel values on macOS and the BSDs: straight from the C library, or through the sysctl command. */
public final class Sysctl {
    private Sysctl() {
    }

    /** Keeps every reference to JNA out of the outer class, which must load without it. */
    private static final class Direct {
        static byte[] get(String name) {
            Function f = NativeLibrary.getInstance("c").getFunction("sysctlbyname");
            LongByReference size = new LongByReference(0);
            if (f.invokeInt(new Object[]{name, null, size, null, 0L}) != 0 || size.getValue() <= 0) {
                return null;
            }
            Memory m = new Memory(size.getValue());
            return f.invokeInt(new Object[]{name, m, size, null, 0L}) == 0
                    ? m.getByteArray(0, (int) size.getValue()) : null;
        }
    }

    /** Raw bytes, or null. Only available when C functions can be called. */
    public static byte[] bytes(String name) {
        if (!Util.nativeAvailable()) {
            return null;
        }
        try {
            return Direct.get(name);
        } catch (Throwable t) {
            Util.debug("sysctl " + name, t);
            return null;
        }
    }

    public static Long number(String name) {
        byte[] b = bytes(name);
        if (b != null && (b.length == 4 || b.length == 8)) {
            return number(b, 0, b.length);
        }
        return Util.nativeAvailable() && b == null ? null : Util.parseLong(Util.run("sysctl", "-n", name));
    }

    public static long number(byte[] b, int offset, int size) {
        long v = 0;
        for (int i = 0; i < size; i++) {
            int at = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN ? offset + size - 1 - i : offset + i;
            v = v << 8 | b[at] & 0xFF;
        }
        return size == 4 ? (int) v : v;
    }

    public static String text(String name) {
        byte[] b = bytes(name);
        if (b != null) {
            return Util.clean(Util.latin1(b, 0, b.length));
        }
        return Util.nativeAvailable() ? null : Util.clean(Util.run("sysctl", "-n", name));
    }
}
