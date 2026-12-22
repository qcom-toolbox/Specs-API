package com.qcomtoolbox.specsapi.internal.linux;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.internal.Util;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.NativeLong;
import com.sun.jna.Pointer;

import java.io.File;

/** Asks the amdgpu driver for what it does not put in /sys. The numbers are those of the kernel's amdgpu_drm.h. */
final class AmdGpu {
    private static final long INFO = 0x40206445L; // DRM_IOCTL_AMDGPU_INFO
    private static final int DEVICE_INFO = 0x16;

    private AmdGpu() {
    }

    static void memory(File device, Hardware.Gpu g) {
        String[] nodes = new File(device, "drm").list();
        for (String node : nodes == null ? new String[0] : nodes) {
            if (!node.startsWith("renderD")) {
                continue;
            }
            try {
                NativeLibrary c = NativeLibrary.getInstance("c");
                int fd = c.getFunction("open").invokeInt(new Object[]{"/dev/dri/" + node, 2});
                if (fd < 0) {
                    return;
                }
                try {
                    Memory answer = new Memory(440);
                    answer.clear();
                    Memory request = new Memory(32);
                    request.clear();
                    request.setLong(0, Pointer.nativeValue(answer));
                    request.setInt(8, 440);
                    request.setInt(12, DEVICE_INFO);
                    if (c.getFunction("ioctl").invokeInt(new Object[]{fd, new NativeLong(INFO), request}) == 0) {
                        g.memoryType = type(answer.getInt(176));
                        int width = answer.getInt(180);
                        g.busWidthBits = width > 0 && width <= 16384 ? Integer.valueOf(width) : g.busWidthBits;
                    }
                } finally {
                    c.getFunction("close").invokeInt(new Object[]{fd});
                }
            } catch (Throwable ignored) {
                // Not allowed, or a kernel without this.
            }
            return;
        }
    }

    private static String type(int code) {
        return Util.pick(code, 1, "GDDR", 2, "DDR2", 3, "GDDR3", 4, "GDDR4", 5, "GDDR5", 6, "HBM", 7, "DDR3", 8, "DDR4", 9, "GDDR6",
                10, "DDR5", 11, "LPDDR4", 12, "LPDDR5", 13, "HBM3E", 14, "HBM4");
    }
}
