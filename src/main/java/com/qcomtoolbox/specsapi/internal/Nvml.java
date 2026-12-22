package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.Sensor;
import com.qcomtoolbox.specsapi.Sensor.Kind;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.util.ArrayList;
import java.util.List;

/** NVIDIA's own monitoring library, installed with the driver on Windows, Linux and FreeBSD. */
public final class Nvml {
    private static final class Card {
        final Pointer handle;
        final int vendorDevice;
        final int bus;

        Card(Pointer handle, int vendorDevice, int bus) {
            this.handle = handle;
            this.vendorDevice = vendorDevice;
            this.bus = bus;
        }
    }

    private final NativeLibrary lib;
    private final List<Card> cards = new ArrayList<Card>();

    private Nvml(NativeLibrary lib) {
        this.lib = lib;
    }

    /** Null when there is no NVIDIA driver. */
    public static Nvml open(String... names) {
        for (String name : names) {
            try {
                Nvml n = new Nvml(NativeLibrary.getInstance(name));
                if (n.call("nvmlInit_v2") != 0) {
                    continue;
                }
                IntByReference count = new IntByReference();
                n.call("nvmlDeviceGetCount_v2", count);
                for (int i = 0; i < count.getValue(); i++) {
                    PointerByReference h = new PointerByReference();
                    Memory pci = new Memory(128);
                    pci.clear();
                    if (n.call("nvmlDeviceGetHandleByIndex_v2", i, h) == 0
                            && n.call("nvmlDeviceGetPciInfo_v3", h.getValue(), pci) == 0) {
                        n.cards.add(new Card(h.getValue(), pci.getInt(28), pci.getInt(20)));
                    }
                }
                return n;
            } catch (Throwable ignored) {
                // Not installed under this name.
            }
        }
        return null;
    }

    private int call(String function, Object... args) {
        try {
            Function f = lib.getFunction(function);
            return f.invokeInt(args);
        } catch (UnsatisfiedLinkError e) {
            return -1; // older driver
        }
    }

    private Integer number(String function, Card c, Object... selector) {
        IntByReference out = new IntByReference();
        Object[] args = new Object[selector.length + 2];
        args[0] = c.handle;
        System.arraycopy(selector, 0, args, 1, selector.length);
        args[args.length - 1] = out;
        return call(function, args) == 0 ? out.getValue() : null;
    }

    private String text(String function, Card c) {
        Memory m = new Memory(96);
        m.clear();
        int r = c == null ? call(function, m, 96) : call(function, c.handle, m, 96);
        return r == 0 ? Util.clean(m.getString(0, "UTF-8")) : null;
    }

    /** Two identical cards are told apart by order, which both the driver and the system keep by bus number. */
    private Card match(Hardware hw, Hardware.Gpu g) {
        if (g.vendorId == null || g.vendorId != 0x10DE || g.deviceId == null) {
            return null;
        }
        int wanted = g.deviceId << 16 | g.vendorId;
        int skip = 0;
        for (Hardware.Gpu other : hw.gpus) {
            if (other == g) {
                break;
            }
            if (g.vendorId.equals(other.vendorId) && g.deviceId.equals(other.deviceId)) {
                skip++;
            }
        }
        for (Card c : cards) {
            if (c.vendorDevice == wanted && skip-- == 0) {
                return c;
            }
        }
        return null;
    }

    /** The PCI bus the card is on, or null when it is not one of NVIDIA's. */
    public Integer bus(Hardware hw, Hardware.Gpu g) {
        Card c = match(hw, g);
        return c == null ? null : Integer.valueOf(c.bus);
    }

    /** Adds cards the system did not list itself, which happens inside WSL and containers. */
    public void addMissing(Hardware hw) {
        if (!hw.gpus.isEmpty()) {
            return;
        }
        for (Card c : cards) {
            Hardware.Gpu g = new Hardware.Gpu();
            g.vendorId = c.vendorDevice & 0xFFFF;
            g.deviceId = c.vendorDevice >>> 16;
            g.vendor = "NVIDIA";
            g.id = "nvidia-" + c.bus;
            hw.gpus.add(g);
        }
    }

    public void inventory(Hardware hw) {
        for (Hardware.Gpu g : hw.gpus) {
            Card c = match(hw, g);
            if (c == null) {
                continue;
            }
            String name = text("nvmlDeviceGetName", c);
            if (name != null) {
                g.name = name.startsWith("NVIDIA") ? name : "NVIDIA " + name;
            }
            g.driverVersion = Util.first(text("nvmlSystemGetDriverVersion", null), g.driverVersion);
            g.biosVersion = text("nvmlDeviceGetVbiosVersion", c);
            g.cores = number("nvmlDeviceGetNumGpuCores", c);
            g.busWidthBits = number("nvmlDeviceGetMemoryBusWidth", c);
            g.pcieMax = Util.pcie(number("nvmlDeviceGetMaxPcieLinkGeneration", c), number("nvmlDeviceGetMaxPcieLinkWidth", c));
            g.pcieCurrent = Util.pcie(number("nvmlDeviceGetCurrPcieLinkGeneration", c), number("nvmlDeviceGetCurrPcieLinkWidth", c));
            g.maxCoreHz = hz(number("nvmlDeviceGetMaxClockInfo", c, 0));
            g.maxMemoryHz = hz(number("nvmlDeviceGetMaxClockInfo", c, 2));
            if (g.maxMemoryHz != null && g.busWidthBits != null) {
                g.memoryBytesPerSecond = g.maxMemoryHz * 2 * g.busWidthBits / 8; // two transfers per clock as NVIDIA counts it
            }
            Integer limit = number("nvmlDeviceGetEnforcedPowerLimit", c);
            g.powerLimitWatts = limit == null ? null : Double.valueOf(limit / 1000.0);
            Integer arch = number("nvmlDeviceGetArchitecture", c);
            g.architecture = arch == null ? null : Util.pick(arch, 2, "Kepler", 3, "Maxwell", 4, "Pascal",
                    5, "Volta", 6, "Turing", 7, "Ampere", 8, "Ada Lovelace", 9, "Hopper", 10, "Blackwell");
            Memory mem = new Memory(24);
            if (call("nvmlDeviceGetMemoryInfo", c.handle, mem) == 0) {
                g.vramBytes = mem.getLong(0);
            }
        }
    }

    private static Long hz(Integer mhz) {
        return mhz == null || mhz <= 0 ? null : Long.valueOf(mhz * 1000000L);
    }

    public void poll(Hardware hw, Live live) {
        for (Hardware.Gpu g : hw.gpus) {
            Card c = match(hw, g);
            Live.GpuLive l = c == null ? null : live.gpu(g.id);
            if (l == null) {
                continue;
            }
            Memory util = new Memory(8);
            boolean haveUtil = call("nvmlDeviceGetUtilizationRates", c.handle, util) == 0;
            if (haveUtil) {
                l.load = (double) util.getInt(0);
            }
            Integer temp = number("nvmlDeviceGetTemperature", c, 0);
            Integer mw = number("nvmlDeviceGetPowerUsage", c);
            Integer core = number("nvmlDeviceGetClockInfo", c, 0);
            Integer memory = number("nvmlDeviceGetClockInfo", c, 2);
            Integer video = number("nvmlDeviceGetClockInfo", c, 3);
            Integer fan = number("nvmlDeviceGetFanSpeed", c);
            l.temperature = temp == null ? l.temperature : Double.valueOf(temp);
            l.watts = mw == null ? null : Double.valueOf(mw / 1000.0);
            l.coreHz = core == null ? null : Double.valueOf(core * 1e6);
            l.memoryHz = memory == null ? null : Double.valueOf(memory * 1e6);
            l.fanPercent = fan == null ? null : Double.valueOf(fan);
            Memory rpm = new Memory(12);
            rpm.setInt(0, 12 | 1 << 24);
            rpm.setInt(4, 0);
            if (call("nvmlDeviceGetFanSpeedRPM", c.handle, rpm) == 0) {
                l.fanRpm = (double) rpm.getInt(8);
            }
            Memory mem = new Memory(24);
            if (call("nvmlDeviceGetMemoryInfo", c.handle, mem) == 0) {
                l.memoryUsed = mem.getLong(16);
            }
            if (haveUtil) {
                live.sensors.add(new Sensor(g.name, "Memory controller", Kind.LOAD, util.getInt(4)));
            }
            if (video != null) {
                live.sensors.add(new Sensor(g.name, "Video clock", Kind.CLOCK, video));
            }
            IntByReference load = new IntByReference();
            IntByReference period = new IntByReference();
            if (call("nvmlDeviceGetEncoderUtilization", c.handle, load, period) == 0) {
                live.sensors.add(new Sensor(g.name, "Video encode", Kind.LOAD, load.getValue()));
            }
            if (call("nvmlDeviceGetDecoderUtilization", c.handle, load, period) == 0) {
                live.sensors.add(new Sensor(g.name, "Video decode", Kind.LOAD, load.getValue()));
            }
        }
    }
}
