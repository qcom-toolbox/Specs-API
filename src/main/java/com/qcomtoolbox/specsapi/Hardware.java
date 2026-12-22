package com.qcomtoolbox.specsapi;

import java.util.ArrayList;
import java.util.List;

/**
 * What the machine is made of: everything that does not change from one second to the next.
 *
 * <p>Every field that is {@code null} means "this machine did not report it". Nothing here is ever guessed.
 * Sizes are bytes, frequencies are hertz.
 */
public final class Hardware {
    public final Os os = new Os();
    public final Board board = new Board();
    public final Cpu cpu = new Cpu();
    public final Memory memory = new Memory();
    public final List<Gpu> gpus = new ArrayList<Gpu>();
    public final List<Drive> drives = new ArrayList<Drive>();
    public final List<Volume> volumes = new ArrayList<Volume>();
    public final List<Network> networks = new ArrayList<Network>();
    public final List<Display> displays = new ArrayList<Display>();
    public final List<Device> devices = new ArrayList<Device>();
    /** Null when the machine has no battery. */
    public Battery battery;
    /** Plain-language explanations of anything that could not be read, e.g. because it needs administrator rights. */
    public final List<String> notes = new ArrayList<String>();

    public static final class Os {
        public String name;
        public String version;
        public String build;
        public String kernel;
        public String architecture;
        public String hostname;
        public String desktop;
        public String displayServer;
        public String firmwareMode;
        public Boolean secureBoot;
        public String tpm;
        public String hypervisor;
        public Long installedEpochSeconds;
    }

    public static final class Board {
        public String systemVendor;
        public String systemModel;
        public String systemSerial;
        public String chassis;
        public String vendor;
        public String model;
        public String version;
        public String serial;
        public String biosVendor;
        public String biosVersion;
        public String biosDate;
        public String smbiosVersion;
        public final List<Slot> slots = new ArrayList<Slot>();
    }

    public static final class Slot {
        public final String name;
        public final String type;
        public final Boolean inUse;

        public Slot(String name, String type, Boolean inUse) {
            this.name = name;
            this.type = type;
            this.inUse = inUse;
        }
    }

    public static final class Cpu {
        public String name;
        public String vendor;
        public String microarchitecture;
        public String architecture;
        public String socket;
        public Integer family;
        public Integer model;
        public Integer stepping;
        public String microcode;
        public Integer packages;
        /** Places for a processor on the board, used or not. */
        public Integer sockets;
        public Integer cores;
        public Integer threads;
        /** Both null unless the CPU mixes two kinds of core. */
        public Integer performanceCores;
        public Integer efficiencyCores;
        public Long baseHz;
        public Long maxHz;
        public Long busHz;
        public Boolean virtualization;
        public final List<Cache> caches = new ArrayList<Cache>();
        public final List<String> features = new ArrayList<String>();

        /** Total size of one cache level over the whole chip, or null. For level 1, data and instruction are added. */
        public Long cacheTotal(int level) {
            long total = 0;
            for (Cache c : caches) {
                if (c.level == level) {
                    total += c.bytes * c.count;
                }
            }
            return total == 0 ? null : Long.valueOf(total);
        }
    }

    /** {@code count} identical caches of {@code bytes} each. Type is "Data", "Instruction" or "Unified". */
    public static final class Cache {
        public final int level;
        public final String type;
        public final long bytes;
        public final int count;
        public final Integer ways;
        public final Integer lineBytes;

        public Cache(int level, String type, long bytes, int count, Integer ways, Integer lineBytes) {
            this.level = level;
            this.type = type;
            this.bytes = bytes;
            this.count = count;
            this.ways = ways;
            this.lineBytes = lineBytes;
        }
    }

    public static final class Memory {
        public Long totalBytes;
        public Integer slots;
        public Long maxCapacityBytes;
        public String errorCorrection;
        /** Memory channels in use over all processors, where the board names them. */
        public Integer channels;
        public final List<Module> modules = new ArrayList<Module>();
    }

    public static final class Module {
        public String slot;
        public String bank;
        public Long bytes;
        public String type;
        public String formFactor;
        public String manufacturer;
        public String partNumber;
        public String serial;
        /** Megatransfers per second: what the module is rated for, and what it is running at. */
        public Integer ratedMts;
        public Integer configuredMts;
        /** The CL its maker sells it with, from the part number. The board may run it differently. */
        public Integer ratedCasLatency;
        /** The same in nanoseconds, only when the module runs at the speed it is sold for. */
        public Double latencyNs;
        public Double voltage;
        public Integer ranks;
        public Integer dataWidthBits;
    }

    public static final class Gpu {
        public String name;
        public String vendor;
        public String architecture;
        public Integer vendorId;
        public Integer deviceId;
        public Integer subsystemId;
        public Integer revision;
        /** Memory only this GPU uses. Null when unknown, zero when it shares system memory. */
        public Long vramBytes;
        public Long sharedBytes;
        public Integer cores;
        public Integer busWidthBits;
        /** "GDDR6", "HBM2"..., and who made the chips. */
        public String memoryType;
        public String memoryMaker;
        public Long memoryBytesPerSecond;
        public Long maxCoreHz;
        public Long maxMemoryHz;
        public Double powerLimitWatts;
        public String driver;
        public String driverVersion;
        public String driverDate;
        public String biosVersion;
        public String pcieCurrent;
        public String pcieMax;
        public String api;
        /** Key that joins this GPU to {@link Live.GpuLive#id}. */
        public String id;

        public boolean sharedMemory() {
            return vramBytes != null && vramBytes == 0;
        }
    }

    public static final class Drive {
        public String id;
        public String model;
        public String vendor;
        public String serial;
        public String firmware;
        public String bus;
        /** "SSD", "HDD" or null. */
        public String kind;
        public Boolean removable;
        public Long bytes;
        public Boolean trim;
        public String link;
        public Integer healthPercent;
        public Long powerOnHours;
        public Long powerCycles;
        public Long bytesRead;
        public Long bytesWritten;
        public Long unsafeShutdowns;
        public Long mediaErrors;
        public Double temperature;
    }

    public static final class Volume {
        public String mount;
        public String label;
        public String fileSystem;
        public String driveId;
        public long totalBytes;
        public long freeBytes;
    }

    public static final class Network {
        /** Key that joins this adapter to {@link Live.NetworkLive#id}. */
        public String id;
        public String name;
        public String description;
        /** "Ethernet", "Wi-Fi", "Cellular", "Virtual"... */
        public String kind;
        public String mac;
        public Boolean connected;
        public Long bitsPerSecond;
        public Integer mtu;
        public final List<String> addresses = new ArrayList<String>();
    }

    public static final class Display {
        public String name;
        public String manufacturer;
        public String serial;
        public String connection;
        public Integer width;
        public Integer height;
        public Double refreshHz;
        public Integer bitsPerPixel;
        public Integer nativeWidth;
        public Integer nativeHeight;
        public Double diagonalInches;
        public Integer year;
        public Boolean primary;
    }

    /** An expansion card, controller, or peripheral. Bus is "PCI", "USB" or "Audio". */
    public static final class Device {
        public final String bus;
        public final String name;
        public final String vendor;
        public final String category;
        public final String id;
        public final String driver;
        public final String link;

        public Device(String bus, String name, String vendor, String category, String id, String driver, String link) {
            this.bus = bus;
            this.name = name;
            this.vendor = vendor;
            this.category = category;
            this.id = id;
            this.driver = driver;
            this.link = link;
        }
    }

    public static final class Battery {
        public String name;
        public String manufacturer;
        public String chemistry;
        public Double designWh;
        public Double fullWh;
        public Integer cycles;

        public Integer healthPercent() {
            return designWh == null || fullWh == null || designWh <= 0
                    ? null : Integer.valueOf((int) Math.round(Math.min(100, fullWh * 100 / designWh)));
        }
    }
}
