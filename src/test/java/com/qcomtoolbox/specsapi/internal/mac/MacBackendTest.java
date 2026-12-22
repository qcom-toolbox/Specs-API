package com.qcomtoolbox.specsapi.internal.mac;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MacBackendTest {
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" "
            + "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n<plist version=\"1.0\">";

    private static String kv(String k, String v) {
        return "<key>" + k + "</key><string>" + v + "</string>";
    }

    private static String section(String type, String items) {
        return "<dict>" + kv("_dataType", type) + "<key>_items</key><array>" + items + "</array></dict>";
    }

    @Test
    void profile() throws Exception {
        String xml = HEAD + "<array>"
                + section("SPHardwareDataType", "<dict>" + kv("machine_name", "MacBook Pro") + kv("machine_model", "MacBookPro8,2") + "</dict>")
                + section("SPDisplaysDataType", "<dict>" + kv("_name", "x") + kv("sppci_model", "AMD Radeon HD 6750M")
                + kv("spdisplays_vendor", "sppci_vendor_amd") + kv("spdisplays_vram", "1024 MB")
                + "<key>spdisplays_ndrvs</key><array><dict>" + kv("_name", "Color LCD") + kv("_spdisplays_resolution", "1680 x 1050 @ 60.00Hz")
                + kv("spdisplays_main", "spdisplays_yes") + "</dict></array></dict>")
                + section("SPMemoryDataType", "<dict><key>_items</key><array><dict>" + kv("_name", "BANK 0/DIMM0") + kv("dimm_size", "4 GB")
                + kv("dimm_speed", "1333 MHz") + kv("dimm_type", "DDR3") + "</dict><dict>" + kv("dimm_size", "empty") + "</dict></array></dict>")
                + "</array></plist>";
        Hardware hw = new Hardware();
        MacBackend.profile(Plist.parse(xml), hw);
        assertEquals("MacBookPro8,2", hw.board.model);
        assertEquals(1L << 30, hw.gpus.get(0).vramBytes);
        assertEquals(1680, hw.displays.get(0).width);
        assertEquals(60, hw.displays.get(0).refreshHz);
        assertEquals(2, hw.memory.slots);
        assertEquals(1, hw.memory.modules.size());
        assertEquals(1333, hw.memory.modules.get(0).configuredMts);
    }

    @Test
    void memoryOnLionAndLater() {
        Live old = new Live();
        MacBackend.memoryLive("Mach Virtual Memory Statistics: (page size of 4096 bytes)\nPages free:   10.\nPages active:   100.\nPages wired down:   50.\n", old);
        assertEquals(150 * 4096, old.memoryUsed);
        Live now = new Live();
        MacBackend.memoryLive("Mach Virtual Memory Statistics: (page size of 16384 bytes)\nPages active: 999.\nPages wired down: 50.\n"
                + "Pages purgeable: 10.\nFile-backed pages: 30.\nAnonymous pages: 110.\nPages occupied by compressor: 5.\n", now);
        assertEquals(155 * 16384, now.memoryUsed);
        assertEquals(40 * 16384, now.memoryCached);
    }

    @Test
    void battery() {
        Live.BatteryLive b = MacBackend.batteryLive("Now drawing from 'Battery Power'\n -InternalBattery-0\t73%; discharging; 4:12 remaining present: true\n");
        assertEquals(73, b.percent);
        assertFalse(b.pluggedIn);
        assertFalse(b.charging);
        assertEquals(4 * 3600 + 12 * 60, b.secondsLeft);
    }
}
