package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class FirmwareTablesTest {

    static byte[] entry(int type, int length, int[][] fields, String... strings) {
        byte[] body = new byte[length];
        body[0] = (byte) type;
        body[1] = (byte) length;
        for (int[] f : fields) { // offset, size, value
            for (int i = 0; i < f[1]; i++) {
                body[f[0] + i] = (byte) (f[2] >> 8 * i);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(body, 0, body.length);
        for (String s : strings) {
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            out.write(b, 0, b.length);
            out.write(0);
        }
        if (strings.length == 0) out.write(0);
        out.write(0);
        return out.toByteArray();
    }

    static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    @Test
    void readsBoardAndMemory() {
        Hardware hw = new Hardware();
        Smbios.apply(join(
                entry(0, 0x18, new int[][]{{4, 1, 1}, {5, 1, 2}, {8, 1, 3}}, "Acme BIOS", "F1", "03/21/2024"),
                entry(1, 0x1B, new int[][]{{4, 1, 1}, {5, 1, 2}}, "To Be Filled By O.E.M.", "Rocket 9"),
                entry(16, 0x17, new int[][]{{5, 1, 3}, {6, 1, 5}, {7, 4, 64 << 20}}),
                entry(17, 0x5C, new int[][]{{0x0C, 2, 0x7FFF}, {0x1C, 4, 32768}, {0x0E, 1, 9}, {0x10, 1, 1}, {0x12, 1, 0x22},
                        {0x15, 2, 6000}, {0x1B, 1, 2}, {0x20, 2, 5600}, {0x26, 2, 1100}, {0x2C, 2, 0xCE80}}, "DIMM_A2"),
                entry(17, 0x5C, new int[][]{{0x10, 1, 1}}, "DIMM_B2"),
                entry(127, 4, new int[0][])), hw);
        assertEquals("2024-03-21", hw.board.biosDate);
        assertNull(hw.board.systemVendor, "firmware filler is not a maker");
        assertEquals("Rocket 9", hw.board.systemModel);
        assertEquals(2, hw.memory.slots);
        assertEquals("Single-bit ECC", hw.memory.errorCorrection);
        assertEquals(64L << 30, hw.memory.maxCapacityBytes);
        assertEquals(1, hw.memory.modules.size());
        Hardware.Module m = hw.memory.modules.get(0);
        assertEquals(32L << 30, m.bytes);
        assertEquals("DDR5", m.type);
        assertEquals("DIMM", m.formFactor);
        assertEquals(5600, m.configuredMts);
        assertEquals(6000, m.ratedMts);
        assertEquals(2, m.ranks);
        assertEquals("Samsung", m.manufacturer);
        assertEquals(1.1, m.voltage, 1e-9);
    }

    @Test
    void survivesGarbage() {
        Random r = new Random(1);
        for (int i = 0; i < 3000; i++) {
            byte[] junk = new byte[r.nextInt(300)];
            r.nextBytes(junk);
            Smbios.apply(junk, new Hardware());
            Edid.apply(junk, new Hardware.Display());
        }
    }

    @Test
    void readsMonitor() {
        byte[] e = new byte[128];
        for (int i = 1; i < 7; i++) e[i] = (byte) 0xFF;
        int id = ('D' - '@') << 10 | ('E' - '@') << 5 | ('L' - '@');
        e[8] = (byte) (id >> 8);
        e[9] = (byte) id;
        e[17] = 33;
        e[21] = 60;
        e[22] = 34;
        int[] timing = {0x00, 0x57, 0x00, 0, 0xF0, 0x70, 0, 0x80, 0, 0, 0, 0, 0x55, 0x50, 0x21};
        for (int i = 0; i < timing.length; i++) e[54 + i] = (byte) timing[i];
        byte[] name = "U2723QE\n     ".getBytes(StandardCharsets.ISO_8859_1);
        e[75] = (byte) 0xFC;
        System.arraycopy(name, 0, e, 77, 13);
        Hardware.Display d = new Hardware.Display();
        assertTrue(Edid.apply(e, d));
        assertEquals("Dell", d.manufacturer);
        assertEquals("U2723QE", d.name);
        assertEquals(3840, d.nativeWidth);
        assertEquals(2160, d.nativeHeight);
        assertEquals(2023, d.year);
        assertEquals(27, d.diagonalInches, 0.5);
    }

    @Test
    void naturalOrderAndNumbers() {
        assertTrue(Util.naturalCompare("cpu2", "cpu10") < 0);
        assertEquals(0x10DE, Util.parseLong("0x10de"));
        assertNull(Util.parseLong("none"));
        assertEquals("PCIe 4.0 x16", Util.pcie("16.0 GT/s PCIe", "16"));
    }
}
