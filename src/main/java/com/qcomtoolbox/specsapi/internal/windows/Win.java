package com.qcomtoolbox.specsapi.internal.windows;

import com.qcomtoolbox.specsapi.internal.Util;
import com.sun.jna.Function;
import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Calls Windows functions by name. Each is looked up when it is first used, so a function that an older
 * Windows lacks only costs the detail it provides.
 */
final class Win {
    static final int P = Native.POINTER_SIZE;
    private static final Map<String, ?> STDCALL =
            Collections.singletonMap(Library.OPTION_CALLING_CONVENTION, StdCallLibrary.STDCALL_CONVENTION);
    /** JNA unloads a library nobody refers to, and with it every handle it gave out, so keep them all. */
    private static final Map<String, NativeLibrary> LOADED = new HashMap<String, NativeLibrary>();
    private static final Pointer HKLM = Pointer.createConstant(P == 8 ? 0xFFFFFFFF80000002L : 0x80000002L);

    private Win() {
    }

    static Function function(String dll, String name) {
        NativeLibrary library;
        synchronized (LOADED) {
            library = LOADED.get(dll);
            if (library == null) {
                library = NativeLibrary.getInstance(dll, STDCALL);
                LOADED.put(dll, library);
            }
        }
        return library.getFunction(name);
    }

    static int call(String dll, String name, Object... args) {
        return function(dll, name).invokeInt(args);
    }

    static Pointer pointer(String dll, String name, Object... args) {
        return function(dll, name).invokePointer(args);
    }

    static WString w(String s) {
        return new WString(s);
    }

    static Memory zeroed(long size) {
        Memory m = new Memory(size);
        m.clear();
        return m;
    }

    /** Calls method {@code index} of a COM object. */
    static int com(Pointer object, int index, Object... args) {
        Object[] all = new Object[args.length + 1];
        all[0] = object;
        System.arraycopy(args, 0, all, 1, args.length);
        return Function.getFunction(object.getPointer(0).getPointer((long) index * P), Function.ALT_CONVENTION)
                .invokeInt(all);
    }

    static void release(Pointer object) {
        if (object != null) {
            com(object, 2);
        }
    }

    static Memory guid(String s) {
        String h = s.replace("-", "");
        Memory m = new Memory(16);
        m.setInt(0, (int) Long.parseLong(h.substring(0, 8), 16));
        m.setShort(4, (short) Integer.parseInt(h.substring(8, 12), 16));
        m.setShort(6, (short) Integer.parseInt(h.substring(12, 16), 16));
        for (int i = 0; i < 8; i++) {
            m.setByte(8 + i, (byte) Integer.parseInt(h.substring(16 + i * 2, 18 + i * 2), 16));
        }
        return m;
    }

    // ---- registry (HKEY_LOCAL_MACHINE) ----

    private static Pointer open(String path) {
        PointerByReference key = new PointerByReference();
        // KEY_READ | KEY_WOW64_64KEY: the real registry, even from a 32-bit Java.
        return call("advapi32", "RegOpenKeyExW", HKLM, w(path), 0, 0x20019 | 0x100, key) == 0 ? key.getValue() : null;
    }

    static byte[] regBytes(String path, String name) {
        Pointer key = open(path);
        if (key == null) {
            return null;
        }
        try {
            IntByReference size = new IntByReference();
            if (call("advapi32", "RegQueryValueExW", key, w(name), null, null, null, size) != 0 || size.getValue() == 0) {
                return null;
            }
            Memory data = new Memory(size.getValue());
            return call("advapi32", "RegQueryValueExW", key, w(name), null, null, data, size) == 0
                    ? data.getByteArray(0, size.getValue()) : null;
        } finally {
            call("advapi32", "RegCloseKey", key);
        }
    }

    static String regString(String path, String name) {
        byte[] b = regBytes(path, name);
        if (b == null) {
            return null;
        }
        StringBuilder s = new StringBuilder();
        for (int i = 0; i + 1 < b.length; i += 2) {
            char c = (char) (b[i] & 0xFF | (b[i + 1] & 0xFF) << 8);
            if (c == 0) {
                break;
            }
            s.append(c);
        }
        return Util.clean(s.toString());
    }

    static Long regNumber(String path, String name) {
        byte[] b = regBytes(path, name);
        if (b == null || b.length != 4 && b.length != 8) {
            return null;
        }
        long v = 0;
        for (int i = b.length - 1; i >= 0; i--) {
            v = v << 8 | b[i] & 0xFF;
        }
        return v;
    }

    static List<String> regKeys(String path) {
        List<String> out = new ArrayList<String>();
        Pointer key = open(path);
        if (key != null) {
            Memory name = new Memory(512);
            for (int i = 0; ; i++) {
                IntByReference length = new IntByReference(256);
                if (call("advapi32", "RegEnumKeyExW", key, i, name, length, null, null, null, null) != 0) {
                    break;
                }
                out.add(name.getWideString(0));
            }
            call("advapi32", "RegCloseKey", key);
        }
        return out;
    }

    // ---- devices ----

    static final class Handle {
        private final Pointer handle;

        private Handle(Pointer handle) {
            this.handle = handle;
        }

        /** Null when it does not exist or may not be opened. */
        static Handle open(String path, int access) {
            Pointer h = pointer("kernel32", "CreateFileW", w(path), access, 3, null, 3, 0, null);
            return h == null || Pointer.nativeValue(h) == (P == 8 ? -1L : 0xFFFFFFFFL) || Pointer.nativeValue(h) == -1L
                    ? null : new Handle(h);
        }

        boolean control(int code, Memory in, Memory out) {
            IntByReference returned = new IntByReference();
            return call("kernel32", "DeviceIoControl", handle, code, in, in == null ? 0 : (int) in.size(),
                    out, (int) out.size(), returned, null) != 0;
        }

        void close() {
            call("kernel32", "CloseHandle", handle);
        }
    }

    /** Splits a list of zero-terminated strings that ends with an empty one. */
    static List<String> multi(Memory m) {
        List<String> out = new ArrayList<String>();
        long at = 0;
        while (at < m.size()) {
            String s = m.getWideString(at);
            if (s.length() == 0) {
                break;
            }
            out.add(s);
            at += (s.length() + 1) * 2L;
        }
        return out;
    }

    /** Ids of the devices that are plugged in right now, for one enumerator such as "PCI". */
    static List<String> presentDevices(String enumerator) {
        IntByReference size = new IntByReference();
        int flags = 0x1 | 0x100; // by enumerator, present only (Windows 7 and later)
        if (call("cfgmgr32", "CM_Get_Device_ID_List_SizeW", size, w(enumerator), flags) != 0) {
            return Collections.emptyList();
        }
        Memory m = zeroed(size.getValue() * 2L + 4);
        return call("cfgmgr32", "CM_Get_Device_ID_ListW", w(enumerator), m, size.getValue(), flags) == 0
                ? multi(m) : Collections.<String>emptyList();
    }

    /** A 32-bit device property, or null. */
    static Integer deviceProperty(String deviceId, String category, int property) {
        IntByReference node = new IntByReference();
        if (call("cfgmgr32", "CM_Locate_DevNodeW", node, w(deviceId), 0) != 0) {
            return null;
        }
        Memory key = new Memory(20);
        key.write(0, guid(category).getByteArray(0, 16), 0, 16);
        key.setInt(16, property);
        IntByReference type = new IntByReference();
        IntByReference size = new IntByReference(4);
        Memory out = zeroed(4);
        return call("cfgmgr32", "CM_Get_DevNode_PropertyW", node.getValue(), key, type, out, size, 0) == 0
                && size.getValue() == 4 ? Integer.valueOf(out.getInt(0)) : null;
    }
}
