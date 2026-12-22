package com.qcomtoolbox.specsapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReportTest {
    @Test
    void units() {
        assertEquals("16 GB", Report.bytes(16L << 30));
        assertEquals("1 TB", Report.driveBytes(1000204886016L));
        assertEquals("3.4 GHz", Report.hertz(3_400_000_000L));
        assertEquals("1 d 2 h", Report.duration(93600L + 5));
        assertEquals("100", Report.number(100, 2));
    }

    @Test
    void privateDetailsStayOutUnlessAsked() {
        Hardware hw = new Hardware();
        hw.board.systemSerial = "SN-SECRET";
        hw.os.hostname = "HOST-SECRET";
        Hardware.Network n = new Hardware.Network();
        n.name = "eth0";
        n.mac = "MAC-SECRET";
        n.addresses.add("IP-SECRET");
        hw.networks.add(n);
        assertFalse(Report.text(hw, new Live(), false).contains("SECRET"));
        assertFalse(Report.json(hw, new Live(), false).contains("SECRET"));
        assertTrue(Report.json(hw, new Live(), true).contains("SN-SECRET"));
        assertTrue(Report.text(hw, new Live(), true).contains("MAC-SECRET"));
    }

    @Test
    void thisMachineAnswers() throws Exception {
        Hardware hw = SpecsApi.hardware();
        SpecsApi.live();
        Thread.sleep(300);
        Live live = SpecsApi.live();
        assertNotNull(hw.cpu.name, "processor name");
        assertTrue(hw.cpu.threads > 0);
        assertNotNull(hw.memory.totalBytes, "memory size");
        assertNotNull(hw.os.name, "system name");
        assertFalse(hw.volumes.isEmpty(), "volumes");
        assertNotNull(live.cpuLoad, "processor load");
        assertTrue(live.cpuLoad >= 0 && live.cpuLoad <= 100);
        assertTrue(live.memoryUsed > 0 && live.memoryUsed <= live.memoryTotal, "memory use");
    }

    /** Garbage collection once unloaded the system library behind the counters, and the readings with it. */
    @Test
    void liveReadingsSurviveGarbageCollection() throws Exception {
        SpecsApi.live();
        for (int i = 0; i < 5; i++) {
            System.gc();
            Thread.sleep(200);
            assertNotNull(SpecsApi.live().cpuLoad, "processor load after collection " + i);
        }
    }
}
