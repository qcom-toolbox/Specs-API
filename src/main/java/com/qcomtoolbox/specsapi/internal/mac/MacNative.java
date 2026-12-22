package com.qcomtoolbox.specsapi.internal.mac;

import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.Sensor;
import com.qcomtoolbox.specsapi.Sensor.Kind;
import com.qcomtoolbox.specsapi.internal.LoadTracker;
import com.qcomtoolbox.specsapi.internal.Util;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.LongByReference;
import com.sun.jna.ptr.PointerByReference;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/** Kernel statistics, and the System Management Controller that owns a Mac's thermometers and fans. */
final class MacNative {
    private static final int SMC_INDEX = 2;

    private static final class Key {
        final int code;
        final int size;
        final int type;
        final String device;
        final String name;
        final Kind kind;

        Key(int code, int size, int type, String device, String name, Kind kind) {
            this.code = code;
            this.size = size;
            this.type = type;
            this.device = device;
            this.name = name;
            this.kind = kind;
        }
    }

    private final NativeLibrary c = NativeLibrary.getInstance("c");
    private final int host = c.getFunction("mach_host_self").invokeInt(new Object[0]);
    private final int self = c.getGlobalVariableAddress("mach_task_self_").getInt(0);
    private final LoadTracker load = new LoadTracker();
    private Function smcCall;
    private int smc;
    private List<Key> keys;

    void cpuLoad(Live live) {
        IntByReference count = new IntByReference();
        IntByReference infoCount = new IntByReference();
        PointerByReference info = new PointerByReference();
        if (c.getFunction("host_processor_info").invokeInt(new Object[]{host, 2, count, info, infoCount}) != 0) {
            return;
        }
        int[] ticks = info.getValue().getIntArray(0, infoCount.getValue());
        c.getFunction("vm_deallocate").invokeInt(new Object[]{self, Pointer.nativeValue(info.getValue()), infoCount.getValue() * 4L});
        long[] busy = new long[count.getValue()];
        long[] total = new long[busy.length];
        for (int i = 0; i < busy.length; i++) { // user, system, idle, nice
            long b = (ticks[i * 4] & 0xFFFFFFFFL) + (ticks[i * 4 + 1] & 0xFFFFFFFFL) + (ticks[i * 4 + 3] & 0xFFFFFFFFL);
            busy[i] = b;
            total[i] = b + (ticks[i * 4 + 2] & 0xFFFFFFFFL);
        }
        load.update(busy, total, live);
    }

    // ---- SMC ----

    private static int code(String s) {
        return s.charAt(0) << 24 | s.charAt(1) << 16 | s.charAt(2) << 8 | s.charAt(3);
    }

    private static String text(int code) {
        return "" + (char) (code >>> 24) + (char) (code >> 16 & 0xFF) + (char) (code >> 8 & 0xFF) + (char) (code & 0xFF);
    }

    private Memory smc(int command, int key, int index, int size) {
        Memory in = new Memory(80);
        in.clear();
        in.setInt(0, key);
        in.setInt(28, size);
        in.setByte(42, (byte) command);
        in.setInt(44, index);
        Memory out = new Memory(80);
        out.clear();
        LongByReference outSize = new LongByReference(80);
        return smcCall.invokeInt(new Object[]{smc, SMC_INDEX, in, 80L, out, outSize}) == 0 && out.getByte(40) == 0 ? out : null;
    }

    private void discover() {
        keys = new ArrayList<Key>();
        NativeLibrary io = NativeLibrary.getInstance("IOKit");
        Pointer match = io.getFunction("IOServiceMatching").invokePointer(new Object[]{"AppleSMC"});
        int service = io.getFunction("IOServiceGetMatchingService").invokeInt(new Object[]{0, match});
        IntByReference connection = new IntByReference();
        if (service == 0 || io.getFunction("IOServiceOpen").invokeInt(new Object[]{service, self, 0, connection}) != 0) {
            return;
        }
        smc = connection.getValue();
        smcCall = io.getFunction("IOConnectCallStructMethod");
        Memory n = smc(5, code("#KEY"), 0, 4);
        int count = n == null ? 0 : Integer.reverseBytes(n.getInt(48));
        for (int i = 0; i < Math.min(count, 5000); i++) {
            Memory k = smc(8, 0, i, 0);
            if (k == null) {
                continue;
            }
            int code = k.getInt(0);
            String name = text(code);
            boolean fan = name.matches("F\\dAc");
            boolean total = name.equals("PSTR") || name.equals("PCPC") || name.equals("PCPT");
            if (!name.startsWith("T") && !fan && !total) {
                continue;
            }
            Memory info = smc(9, code, 0, 0);
            if (info == null) {
                continue;
            }
            int size = info.getInt(28);
            int type = info.getInt(32);
            Double now = read(code, size, type);
            if (now == null) {
                continue;
            }
            if (fan) {
                keys.add(new Key(code, size, type, "Fans", "Fan " + (name.charAt(1) - '0' + 1), Kind.FAN));
            } else if (total) {
                keys.add(new Key(code, size, type, "Power", name.equals("PSTR") ? "Whole system" : "Processor " + name, Kind.POWER));
            } else if (now > 5 && now < 125) {
                keys.add(new Key(code, size, type, place(name), name, Kind.TEMPERATURE));
            }
        }
    }

    /** The second letter of a thermometer's key says where it sits. */
    private static String place(String key) {
        switch (key.charAt(1)) {
            case 'C':
            case 'c':
                return "Processor";
            case 'p':
                return "Performance cores";
            case 'e':
                return "Efficiency cores";
            case 'G':
            case 'g':
                return "Graphics";
            case 'M':
            case 'm':
                return "Memory";
            case 'B':
                return "Battery";
            case 'A':
            case 'a':
                return "Air flow";
            case 'H':
            case 'N':
                return "Storage";
            case 'W':
                return "Wireless";
            default:
                return "Other temperatures";
        }
    }

    private Double read(int code, int size, int type) {
        Memory m = smc(5, code, 0, size);
        if (m == null) {
            return null;
        }
        String t = text(type);
        byte[] b = m.getByteArray(48, 32);
        if (t.equals("flt ")) {
            return (double) ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getFloat();
        }
        int unsigned = (b[0] & 0xFF) << 8 | b[1] & 0xFF;
        if (t.startsWith("sp") && size == 2) {
            return (double) (short) unsigned / (1 << Character.digit(t.charAt(3), 16));
        }
        if (t.startsWith("fp") && size == 2) {
            return (double) unsigned / (1 << Character.digit(t.charAt(3), 16));
        }
        return null;
    }

    void sensors(Live live) {
        if (keys == null) {
            discover();
        }
        double cpu = 0;
        int cpuCount = 0;
        double gpu = 0;
        int gpuCount = 0;
        for (Key k : keys) {
            Double v = read(k.code, k.size, k.type);
            if (v == null || k.kind == Kind.TEMPERATURE && (v < 5 || v > 125)) {
                continue;
            }
            live.sensors.add(new Sensor(k.device, k.name, k.kind, v));
            if (k.kind == Kind.TEMPERATURE && (k.device.equals("Processor") || k.device.endsWith("cores"))) {
                cpu = Math.max(cpu, v);
                cpuCount++;
            } else if (k.device.equals("Graphics")) {
                gpu = Math.max(gpu, v);
                gpuCount++;
            } else if (k.name.startsWith("Processor PCP") && live.cpuWatts == null) {
                live.cpuWatts = v;
            }
        }
        live.cpuTemperature = cpuCount == 0 ? null : cpu; // the hottest spot is the one that throttles
        if (gpuCount > 0 && !live.gpus.isEmpty()) {
            live.gpus.get(0).temperature = gpu;
        }
    }

    static MacNative open() {
        try {
            return new MacNative();
        } catch (Throwable t) {
            Util.debug("mach", t);
            return null;
        }
    }
}
