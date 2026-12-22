package com.qcomtoolbox.specsapi.internal.bsd;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.internal.Rates;
import com.qcomtoolbox.specsapi.internal.UnixTools;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BsdBackendTest {
    @Test
    void pciconfOldAndNew() {
        Hardware hw = new Hardware();
        BsdBackend.pci("vgapci0@pci0:0:2:0:\tclass=0x030000 rev=0x02 hdr=0x00 vendor=0x8086 device=0x5916 subvendor=0x17aa subdevice=0x2238\n"
                + "    vendor     = 'Intel Corporation'\n    device     = 'HD Graphics 620'\n    class      = display\n"
                + "vgapci1@pci0:1:0:0:\tclass=0x030000 card=0x11111111 chip=0x1b8010de rev=0xa1 hdr=0x00\n"
                + "    vendor     = 'NVIDIA Corporation'\n    device     = 'GP104 [GeForce GTX 1080]'\n", hw);
        assertEquals("Intel HD Graphics 620", hw.gpus.get(0).name);
        assertEquals("NVIDIA GeForce GTX 1080", hw.gpus.get(1).name);
        assertEquals(0x1b80, hw.gpus.get(1).deviceId);
    }

    @Test
    void disks() {
        Hardware hw = new Hardware();
        BsdBackend.drives("Geom name: ada0\nProviders:\n1. Name: ada0\n   Mediasize: 500107862016 (466G)\n   descr: WDC WD5000\n   ident: ABC\n   rotationrate: 7200\n\n"
                + "Geom name: nda0\nProviders:\n1. Name: nda0\n   Mediasize: 1000204886016 (932G)\n   descr: Fast SSD\n   rotationrate: 0\n", hw);
        assertEquals(2, hw.drives.size());
        assertEquals("HDD", hw.drives.get(0).kind);
        assertEquals("NVMe", hw.drives.get(1).bus);
        assertEquals("SSD", hw.drives.get(1).kind);
    }

    @Test
    void processorFromBootMessages() {
        Hardware.Cpu c = new Hardware.Cpu();
        BsdBackend.describe("CPU: Intel(R) Core(TM) i7-7500U CPU @ 2.70GHz (2712.00-MHz K8-class CPU)\n"
                + "  Origin=\"GenuineIntel\"  Id=0x806e9  Family=0x6  Model=0x8e  Stepping=9\n"
                + "  Features=0xbfebfbff<FPU,VME,MMX,SSE,SSE2>\n  Features2=0x7ffafbff<SSE3,VMX,AESNI,AVX>\n"
                + "  VT-x: PAT,HLT,MTF\nFreeBSD/SMP: 1 package(s) x 2 core(s) x 2 hardware threads\n", c);
        assertEquals(0x8e, c.model);
        assertEquals(2, c.cores);
        assertEquals(2_712_000_000L, c.baseHz);
        assertTrue(c.features.contains("AES"));
        assertTrue(c.virtualization);
    }

    @Test
    void trafficWithBlankAddress() {
        Live live = new Live();
        UnixTools.traffic("Name    Mtu Network       Address              Ipkts Ierrs Idrop     Ibytes    Opkts Oerrs     Obytes  Coll\n"
                + "em0    1500 <Link#1>      00:11:22:33:44:55     1000     0     0     500000      900     0     100000     0\n"
                + "em0       - 10.0.0.0/8    10.0.0.2               999     -     -     499999      899     -      99999     -\n"
                + "tun0   1500 <Link#3>                              10     0     0        700        5     0        300     0\n", new Rates(), live);
        assertEquals(2, live.networks.size());
        assertNotNull(live.network("tun0"));
    }
}
