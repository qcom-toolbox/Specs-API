package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MemoryFactsTest {
    private static Hardware.Module module(String part, Integer mts, String slot, String bank) {
        Hardware.Module m = new Hardware.Module();
        m.partNumber = part;
        m.configuredMts = mts;
        m.slot = slot;
        m.bank = bank;
        return m;
    }

    private static Hardware.Module complete(String part, Integer mts) {
        Hardware hw = new Hardware();
        hw.memory.modules.add(module(part, mts, null, null));
        MemoryFacts.complete(hw);
        assertNull(hw.memory.channels);
        return hw.memory.modules.get(0);
    }

    @Test
    void latencyFromPartNumbers() {
        Object[] parts = {"CMK16GX4M2E3200C16", 16, "CMT32GX5M2X7200C34", 34, "CMK32GX5M2B6000Z30", 30, "F4-3200C16-8GVKB", 16, "F5-6000J3038F16G", 30, "KF560C36-16", 36,
                "KF432C16BB/8", 16, "HX426C13PB3/8", 13, "KVR32N22S8/8", 22, "BL8G32C16U4B.8FE", 16, "CP16G60C36U5B", 36, "AX4U320038G16A-DT60", 16,
                "CT8G4DFRA32A", null, "M378A1K43CB2-CTD", null, "HMA81GU6CJR8N-VK", null, "9905702-010.A00G", null, "TEAMGROUP-UD4-3200", null, "", null};
        for (int i = 0; i < parts.length; i += 2) {
            assertEquals(parts[i + 1], complete((String) parts[i], 3200).ratedCasLatency, (String) parts[i]);
        }
        assertNull(complete(null, 3200).ratedCasLatency);
    }

    @Test
    void nanosecondsOnlyAtTheRatedSpeed() {
        assertEquals(10.0, complete("CMK16GX4M2E3200C16", 3200).latencyNs);
        assertEquals(10.0, complete("F5-6000J3038F16G", 6000).latencyNs);
        assertNull(complete("CMK16GX4M2E3200C16", 2133).latencyNs);
        assertNull(complete("CMK16GX4M2E3200C16", null).latencyNs);
    }

    @Test
    void channels() {
        Object[][] boards = {
                {2, "DIMM 0", "P0 CHANNEL A", "DIMM 1", "P0 CHANNEL A", "DIMM 0", "P0 CHANNEL B", "DIMM 1", "P0 CHANNEL B"},
                {2, "ChannelA-DIMM0", "BANK 0", "ChannelB-DIMM0", "BANK 2"},
                {1, "Controller0-ChannelA-DIMM0", "BANK 0"},
                {4, "DIMM 0", "P0 CHANNEL A", "DIMM 0", "P0 CHANNEL B", "DIMM 0", "P1 CHANNEL A", "DIMM 0", "P1 CHANNEL B"},
                {null, "DIMM_A1", "BANK 0"}, {null, "DIMM 0", "P0 CHANNEL A", "Slot 2", null}};
        for (Object[] board : boards) {
            Hardware hw = new Hardware();
            for (int i = 1; i < board.length; i += 2) {
                hw.memory.modules.add(module(null, null, (String) board[i], (String) board[i + 1]));
            }
            MemoryFacts.complete(hw);
            assertEquals(board[0], hw.memory.channels, (String) board[1]);
        }
    }
}
