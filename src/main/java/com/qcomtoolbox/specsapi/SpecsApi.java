package com.qcomtoolbox.specsapi;

import com.qcomtoolbox.specsapi.internal.MemoryFacts;
import com.qcomtoolbox.specsapi.internal.Backend;
import com.qcomtoolbox.specsapi.internal.CpuNames;
import com.qcomtoolbox.specsapi.internal.Util;
import com.qcomtoolbox.specsapi.internal.bsd.BsdBackend;
import com.qcomtoolbox.specsapi.internal.linux.LinuxBackend;
import com.qcomtoolbox.specsapi.internal.mac.MacBackend;
import com.qcomtoolbox.specsapi.internal.windows.WindowsBackend;

import java.io.File;
import java.util.Collections;
import java.util.Comparator;
import java.util.Locale;

/**
 * The entry point.
 *
 * <pre>
 * Hardware pc = SpecsApi.hardware();   // slow the first time (a second or so), then remembered
 * Live now = SpecsApi.live();          // fast; call it as often as you want fresh readings
 * </pre>
 *
 * <p>Loads and transfer rates are measured between two calls to {@link #live()}, so the very first
 * call reports no rates. Safe to use from any thread, but not from a user-interface thread: both calls wait
 * for the hardware.
 */
public final class SpecsApi {
    private static Backend backend;
    private static Hardware hardware;

    private SpecsApi() {
    }

    private static Backend backend() {
        if (backend == null) {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ENGLISH);
            if (os.startsWith("windows")) {
                backend = new WindowsBackend();
            } else if (os.contains("mac") || os.contains("darwin")) {
                backend = new MacBackend();
            } else if (os.contains("bsd") || os.contains("dragonfly")) {
                backend = new BsdBackend();
            } else {
                backend = new LinuxBackend(new File("/"));
            }
        }
        return backend;
    }

    /** What the machine is made of. Remembered after the first call. */
    public static synchronized Hardware hardware() {
        if (hardware == null) {
            hardware = scan();
        }
        return hardware;
    }

    /** Looks again, for example after a drive or monitor was plugged in. */
    public static synchronized Hardware rescan() {
        hardware = scan();
        return hardware;
    }

    private static Hardware scan() {
        Hardware hw = new Hardware();
        try {
            backend().inventory(hw);
            MemoryFacts.complete(hw);
        } catch (Throwable t) {
            Util.debug("inventory", t);
        }
        Hardware.Cpu c = hw.cpu;
        if (c.name != null) {
            c.name = Util.clean(c.name.replaceAll("\\((R|TM|r|tm)\\)", ""));
        }
        c.architecture = Util.first(c.architecture, Util.architecture());
        if (c.threads == null) {
            c.threads = Runtime.getRuntime().availableProcessors();
        }
        if (c.microcode != null && c.microcode.matches("(?i)0x(f+|0+)")) {
            c.microcode = null; // what virtual machines answer
        }
        if (c.maxHz != null && c.baseHz != null && c.maxHz < c.baseHz) {
            c.maxHz = null; // virtual machines make this one up
        }
        CpuNames.describe(c);
        java.util.List<Hardware.Module> modules = hw.memory.modules;
        int half = modules.size() / 2;
        if (hw.memory.totalBytes != null && half > 0 && modules.size() % 2 == 0) {
            // Hyper-V describes every module twice. Trust that only when the sizes say so too.
            long sum = 0;
            boolean twice = true;
            for (int i = 0; i < modules.size(); i++) {
                Hardware.Module m = modules.get(i);
                Hardware.Module other = modules.get((i + half) % modules.size());
                sum += m.bytes == null ? 0 : m.bytes;
                twice &= m.bytes != null && m.bytes.equals(other.bytes) && String.valueOf(m.slot).equals(String.valueOf(other.slot));
            }
            if (twice && sum > hw.memory.totalBytes * 3 / 2) {
                modules.subList(half, modules.size()).clear();
            }
        }
        for (Hardware.Drive d : hw.drives) {
            String model = (d.vendor + " " + d.model).toLowerCase(Locale.ENGLISH);
            if ("HDD".equals(d.kind) && (model.contains("virtual") || model.contains("vbox") || model.contains("qemu"))) {
                d.kind = null; // it claims to spin, but only on paper
            }
        }
        // The graphics card that does the work first: own memory before shared memory.
        Collections.sort(hw.gpus, new Comparator<Hardware.Gpu>() {
            @Override
            public int compare(Hardware.Gpu a, Hardware.Gpu b) {
                long x = a.vramBytes == null ? 0 : a.vramBytes;
                long y = b.vramBytes == null ? 0 : b.vramBytes;
                return x > y ? -1 : x < y ? 1 : 0;
            }
        });
        return hw;
    }

    /** What the machine is doing right now. */
    public static synchronized Live live() {
        Hardware hw = hardware();
        Live live = new Live();
        for (Hardware.Gpu g : hw.gpus) {
            Live.GpuLive l = new Live.GpuLive();
            l.id = g.id;
            live.gpus.add(l);
        }
        try {
            backend().poll(hw, live);
        } catch (Throwable t) {
            Util.debug("poll", t);
        }
        summarise(hw, live);
        return live;
    }

    /** Puts the headline values into the sensor list too, so that list alone is complete. */
    private static void summarise(Hardware hw, Live live) {
        String cpu = hw.cpu.name == null ? "Processor" : hw.cpu.name;
        java.util.List<Sensor> head = new java.util.ArrayList<Sensor>();
        add(head, cpu, "Total load", Sensor.Kind.LOAD, live.cpuLoad, 1);
        add(head, cpu, "Clock", Sensor.Kind.CLOCK, live.cpuHz, 1e-6);
        add(head, cpu, "Temperature", Sensor.Kind.TEMPERATURE, live.cpuTemperature, 1);
        add(head, cpu, "Power", Sensor.Kind.POWER, live.cpuWatts, 1);
        for (int i = 0; i < live.threadLoads.length; i++) {
            head.add(new Sensor(cpu, "Thread " + (i + 1) + " load", Sensor.Kind.LOAD, live.threadLoads[i]));
        }
        for (int i = 0; i < live.threadHz.length; i++) {
            head.add(new Sensor(cpu, "Thread " + (i + 1) + " clock", Sensor.Kind.CLOCK, live.threadHz[i] / 1e6));
        }
        for (int i = 0; i < hw.gpus.size(); i++) {
            Live.GpuLive g = live.gpus.get(i);
            String name = hw.gpus.get(i).name == null ? "Graphics" : hw.gpus.get(i).name;
            add(head, name, "Load", Sensor.Kind.LOAD, g.load, 1);
            add(head, name, "Temperature", Sensor.Kind.TEMPERATURE, g.temperature, 1);
            add(head, name, "Power", Sensor.Kind.POWER, g.watts, 1);
            add(head, name, "Core clock", Sensor.Kind.CLOCK, g.coreHz, 1e-6);
            add(head, name, "Memory clock", Sensor.Kind.CLOCK, g.memoryHz, 1e-6);
            add(head, name, "Fan", Sensor.Kind.FAN, g.fanRpm, 1);
            add(head, name, "Fan speed", Sensor.Kind.LOAD, g.fanPercent, 1);
        }
        if (live.battery != null) {
            add(head, "Battery", "Charge", Sensor.Kind.LOAD, live.battery.percent, 1);
            add(head, "Battery", "Power", Sensor.Kind.POWER, live.battery.watts, 1);
            add(head, "Battery", "Voltage", Sensor.Kind.VOLTAGE, live.battery.volts, 1);
        }
        live.sensors.addAll(0, head);
    }

    private static void add(java.util.List<Sensor> to, String device, String name, Sensor.Kind kind, Double value,
                            double scale) {
        if (value != null) {
            to.add(new Sensor(device, name, kind, value * scale));
        }
    }
}
