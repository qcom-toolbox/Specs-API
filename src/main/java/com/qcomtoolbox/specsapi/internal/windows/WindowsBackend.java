package com.qcomtoolbox.specsapi.internal.windows;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.internal.Backend;
import com.qcomtoolbox.specsapi.internal.Util;

/** Native calls where Windows allows them (Vista and later), WMI for the rest. */
public final class WindowsBackend implements Backend {
    private final Backend nativeCalls = Util.nativeAvailable() ? new WindowsNative() : null;
    private final WindowsWmi wmi = new WindowsWmi();

    @Override
    public void inventory(Hardware hw) {
        if (nativeCalls != null) {
            nativeCalls.inventory(hw);
        }
        if (nativeCalls == null || hw.cpu.cores == null || hw.gpus.isEmpty() || hw.drives.isEmpty()) {
            wmi.inventory(hw);
        }
    }

    @Override
    public void poll(Hardware hw, Live live) {
        if (nativeCalls != null) {
            nativeCalls.poll(hw, live);
        } else {
            wmi.poll(hw, live);
        }
    }
}
