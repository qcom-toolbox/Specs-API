package com.qcomtoolbox.specsapi.internal.windows;

import com.qcomtoolbox.specsapi.internal.Util;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

import java.util.LinkedHashMap;
import java.util.Map;

/** The kind and maker of the memory on NVIDIA cards, which their management library does not tell. */
final class Nvapi {
    /** Kept, because JNA unloads a library nobody refers to. */
    private static NativeLibrary library;
    private static Function query;

    private Nvapi() {
    }

    private static int call(int function, Object... args) {
        Pointer p = query.invokePointer(new Object[]{function});
        return p == null ? -1 : Function.getFunction(p, Function.C_CONVENTION).invokeInt(args);
    }

    private static int number(int function, Pointer card) {
        IntByReference out = new IntByReference();
        return call(function, card, out) == 0 ? out.getValue() : -1;
    }

    /** By PCI bus number: {type, maker}, either of which can be null. Empty without an NVIDIA driver. */
    static Map<Integer, String[]> memory() {
        Map<Integer, String[]> cards = new LinkedHashMap<Integer, String[]>();
        try {
            if (query == null) {
                library = NativeLibrary.getInstance(Win.P == 8 ? "nvapi64" : "nvapi");
                query = library.getFunction("nvapi_QueryInterface");
                if (call(0x0150E828) != 0) { // Initialize
                    query = null;
                    return cards;
                }
            }
            Memory handles = new Memory(64 * Win.P);
            handles.clear();
            IntByReference count = new IntByReference();
            if (call(0xE5AC921F, handles, count) != 0) { // EnumPhysicalGPUs
                return cards;
            }
            for (int i = 0; i < Math.min(64, count.getValue()); i++) {
                Pointer card = handles.getPointer((long) i * Win.P);
                int bus = number(0x1BE0B8E5, card);
                // GetRamType and GetRamMaker are not documented. 16 was read from a GeForce RTX 5070 Ti, which has GDDR7.
                String type = Util.pick(number(0x57F7CAAC, card), 1, "SDRAM", 2, "DDR", 3, "DDR2", 4, "GDDR2", 5, "GDDR3", 6, "GDDR4",
                        7, "DDR3", 8, "GDDR5", 9, "LPDDR2", 10, "GDDR5X", 12, "HBM2", 14, "GDDR6", 15, "GDDR6X", 16, "GDDR7");
                String maker = Util.pick(number(0x42AEA16A, card), 1, "Samsung", 2, "Qimonda", 3, "Elpida", 4, "Etron", 5, "Nanya",
                        6, "SK hynix", 7, "Mosel", 8, "Winbond", 9, "Elite", 10, "Micron");
                cards.put(bus, new String[]{type, maker});
            }
        } catch (Throwable ignored) {
            // No NVIDIA driver, or one from before these functions.
        }
        return cards;
    }
}
