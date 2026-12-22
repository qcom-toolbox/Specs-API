package com.qcomtoolbox.specsapi.internal.linux;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.Sensor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LinuxBackendTest {
    @TempDir
    Path root;

    private void put(String path, String text) throws IOException {
        Path p = root.resolve(path);
        Files.createDirectories(p.getParent());
        Files.write(p, text.getBytes(StandardCharsets.UTF_8));
    }

    private Hardware scan() {
        Hardware hw = new Hardware();
        new LinuxBackend(root.toFile()).inventory(hw);
        return hw;
    }

    private void soc(String compatible, String name, String vendor) throws IOException {
        put("proc/device-tree/compatible", compatible.replace('|', '\0') + "\0");
        Hardware hw = scan();
        assertEquals(name, hw.cpu.name);
        assertEquals(vendor, hw.cpu.vendor);
    }

    @Test
    void systemsOnAChip() throws IOException {
        put("proc/cpuinfo", "processor\t: 0\nCPU implementer\t: 0x41\nCPU part\t: 0xd0b\n");
        soc("raspberrypi,5-model-b|brcm,bcm2712", "Broadcom BCM2712", "Broadcom");
        soc("apple,j314s|apple,t6000|apple,arm-platform", "Apple M1 Pro", "Apple");
        soc("nvidia,p3737-0000+p3701-0000|nvidia,p3701-0000|nvidia,tegra234", "NVIDIA TEGRA234", "NVIDIA");
        soc("sprd,ums512-1h10|sprd,ums512", "Unisoc UMS512", "Unisoc");
        soc("newcomer,board|newcomer,nc100", "Newcomer NC100", "Newcomer");
        soc("linux,dummy-virt", "Cortex-A76", "ARM");
        put("proc/cpuinfo", "processor\t: 0\nhart\t: 1\nisa\t: rv64imafdc\nuarch\t: sifive,u74-mc\n");
        soc("starfive,visionfive-2-v1.3b|starfive,jh7110", "StarFive JH7110", "StarFive");
    }

    @Test
    void boardWithRockchipProcessor() throws IOException {
        put("proc/cpuinfo", "processor\t: 0\nCPU implementer\t: 0x41\nCPU part\t: 0xd05\n\nprocessor\t: 1\nCPU implementer\t: 0x41\nCPU part\t: 0xd0b\n");
        put("proc/device-tree/compatible", "radxa,rock-5b\0rockchip,rk3588\0");
        Hardware hw = scan();
        assertEquals("Rockchip RK3588", hw.cpu.name);
        assertEquals("Rockchip", hw.cpu.vendor);
    }

    @Test
    void modernHybridLaptop() throws IOException {
        put("etc/os-release", "NAME=\"Fedora Linux\"\nVERSION=\"41 (Workstation)\"\n");
        put("proc/sys/kernel/osrelease", "6.11.4\n");
        StringBuilder info = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            info.append("processor\t: ").append(i).append("\nvendor_id\t: GenuineIntel\ncpu family\t: 6\nmodel\t\t: 154\n"
                    + "model name\t: 12th Gen Intel(R) Core(TM) i5-1240P\nstepping\t: 3\nflags\t\t: sse sse2 avx2 aes vmx\n\n");
            // cpu0-3 are two performance cores with two threads each, cpu4-5 efficiency cores
            String siblings = i < 4 ? i / 2 * 2 + "-" + (i / 2 * 2 + 1) : "" + i;
            String cpu = "sys/devices/system/cpu/cpu" + i + "/";
            put(cpu + "topology/thread_siblings_list", siblings);
            put(cpu + "topology/physical_package_id", "0");
            put(cpu + "cpufreq/cpuinfo_max_freq", i < 4 ? "4400000" : "3300000");
            put(cpu + "cpufreq/scaling_cur_freq", "" + (1000000 + i * 100000));
            put(cpu + "cache/index3/level", "3");
            put(cpu + "cache/index3/type", "Unified");
            put(cpu + "cache/index3/size", "12288K");
            put(cpu + "cache/index3/shared_cpu_list", "0-5");
        }
        put("proc/cpuinfo", info.toString());
        put("sys/devices/cpu_core/cpus", "0-3");
        put("sys/devices/cpu_atom/cpus", "4-5");
        put("proc/meminfo", "MemTotal: 16000000 kB\nMemFree: 1000000 kB\nMemAvailable: 9000000 kB\nCached: 5000000 kB\nSwapTotal: 100 kB\nSwapFree: 60 kB\n");
        String gpu = "sys/bus/pci/devices/0000_03_00.0/";
        put(gpu + "class", "0x030000");
        put(gpu + "vendor", "0x1002");
        put(gpu + "device", "0x73bf");
        put(gpu + "mem_info_vram_total", "17163091968");
        put(gpu + "gpu_busy_percent", "37");
        put(gpu + "pp_dpm_sclk", "0: 500Mhz\n1: 2100Mhz *\n");
        put("usr/share/hwdata/pci.ids", "# comment\n1002  Advanced Micro Devices, Inc. [AMD/ATI]\n\t73bf  Navi 21 [Radeon RX 6800 XT]\n\t\t1002 0e3a  Sub\nC 03  Display\n");
        put("sys/class/hwmon/hwmon0/name", "coretemp");
        put("sys/class/hwmon/hwmon0/temp1_input", "54000");
        put("sys/class/hwmon/hwmon0/temp1_label", "Package id 0");
        put("sys/class/hwmon/hwmon0/temp2_input", "61000");
        put("sys/class/hwmon/hwmon1/name", "nct6798");
        put("sys/class/hwmon/hwmon1/fan2_input", "1250");
        put("sys/class/hwmon/hwmon1/in0_input", "1104");
        put("sys/block/nvme0n1/size", "1953525168");
        put("sys/block/nvme0n1/device/model", "Fast SSD 1TB");
        put("sys/block/nvme0n1/queue/rotational", "0");
        put("sys/block/loop0/size", "100");
        put("sys/class/power_supply/BAT0/type", "Battery");
        put("sys/class/power_supply/BAT0/energy_full", "40000000");
        put("sys/class/power_supply/BAT0/energy_full_design", "50000000");
        put("sys/class/power_supply/BAT0/capacity", "80");

        Hardware hw = scan();
        assertEquals("Fedora Linux", hw.os.name);
        assertEquals(4, hw.cpu.cores);
        assertEquals(6, hw.cpu.threads);
        assertEquals(2, hw.cpu.performanceCores);
        assertEquals(2, hw.cpu.efficiencyCores);
        assertEquals(4_400_000_000L, hw.cpu.maxHz);
        assertEquals(12L << 20, hw.cpu.cacheTotal(3));
        assertTrue(hw.cpu.features.contains("VT-x"));
        assertEquals("AMD Radeon RX 6800 XT", hw.gpus.get(0).name);
        assertEquals(1, hw.drives.size());
        assertEquals("SSD", hw.drives.get(0).kind);
        assertEquals(80, hw.battery.healthPercent());

        Live live = new Live();
        Live.GpuLive g = new Live.GpuLive();
        g.id = hw.gpus.get(0).id;
        live.gpus.add(g);
        new LinuxBackend(root.toFile()).poll(hw, live);
        assertEquals(37, g.load);
        assertEquals(2.1e9, g.coreHz);
        assertEquals(54, live.cpuTemperature, "the package sensor wins over a single core");
        assertEquals(7000000L * 1024, live.memoryUsed);
        assertEquals(40L * 1024, live.swapUsed);
        assertEquals(1.5e9, live.cpuHz, 1);
        assertTrue(live.sensors.stream().anyMatch(s -> s.kind == Sensor.Kind.FAN && s.value == 1250));
        assertTrue(live.sensors.stream().anyMatch(s -> s.kind == Sensor.Kind.VOLTAGE && s.value == 1.104));
    }

    /** No /sys at all, as on Red Hat Linux 7 to 9. */
    @Test
    void kernel24() throws IOException {
        put("etc/redhat-release", "Red Hat Linux release 9 (Shrike)\n");
        put("proc/sys/kernel/osrelease", "2.4.20-8\n");
        put("proc/cpuinfo", "processor\t: 0\nvendor_id\t: AuthenticAMD\ncpu family\t: 6\nmodel\t\t: 6\nmodel name\t: AMD Athlon(tm) XP 1800+\nstepping\t: 2\ncpu MHz\t\t: 1533.401\nflags\t\t: fpu mmx sse 3dnow\n");
        put("proc/meminfo", "        total:    used:    free:\nMem:  527433728 519000064  8433664\nMemTotal:       515072 kB\nMemFree:          8236 kB\nBuffers:         40000 kB\nCached:         300000 kB\nSwapTotal:     1052248 kB\nSwapFree:      1052248 kB\n");
        put("proc/pci", "PCI devices found:\n  Bus  1, device   5, function  0:\n    VGA compatible controller: nVidia Corporation NV20 [GeForce3] (rev 163).\n      IRQ 11.\n");
        put("proc/ide/hda/media", "disk\n");
        put("proc/ide/hda/model", "IBM-DTLA-307030\n");
        put("proc/ide/hda/capacity", "60036480\n");
        Hardware hw = scan();
        assertEquals("Red Hat Linux release 9 (Shrike)", hw.os.name);
        assertEquals(1, hw.cpu.cores);
        assertEquals(1_533_401_000L, hw.cpu.baseHz);
        assertTrue(hw.cpu.features.contains("3DNow!"));
        assertEquals("nVidia Corporation NV20 [GeForce3]", hw.gpus.get(0).name);
        assertEquals("IBM-DTLA-307030", hw.drives.get(0).model);
        assertEquals(60036480L * 512, hw.drives.get(0).bytes);
        assertNull(hw.os.firmwareMode, "unknown is not the same as BIOS");
        Live live = new Live();
        new LinuxBackend(root.toFile()).poll(hw, live);
        assertEquals((8236L + 340000) * 1024, live.memoryAvailable);
    }

    @Test
    void emptyMachineDoesNotThrow() {
        Hardware hw = scan();
        new LinuxBackend(new File(root.toFile(), "missing")).poll(hw, new Live());
        assertNull(hw.cpu.name);
        assertTrue(hw.gpus.isEmpty());
    }

    @Test
    void ranges() {
        assertEquals(5, LinuxBackend.range("0-3,8").size());
    }
}
