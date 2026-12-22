package com.qcomtoolbox.specsapi.internal.windows;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DriverTextTest {
    @Test
    void fillsBlanks() {
        assertEquals("AMD USB 3.10 Host - 1.10", WindowsNative.driverText("@usb.inf,%x%;%1 USB %2 Host - %3;(AMD,3.10,1.10)"));
        assertEquals("PCI bridge", WindowsNative.driverText("@pci.inf,%b%;PCI bridge"));
        assertEquals("Plain", WindowsNative.driverText("Plain"));
        assertNull(WindowsNative.driverText(null));
    }

    @Test
    void wmiEscapes() {
        assertEquals("\u00E9t\u00E9", Wmi.unescape("\\u00E9t\\u00E9"));
        assertArrayEquals(new byte[]{1, (byte) 255}, Wmi.bytes("1,255"));
    }
}
