package com.qcomtoolbox.specsapi.internal.windows;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;
import com.qcomtoolbox.specsapi.internal.Backend;
import com.qcomtoolbox.specsapi.internal.Networks;
import com.qcomtoolbox.specsapi.internal.NvidiaSmi;
import com.qcomtoolbox.specsapi.internal.Rates;
import com.qcomtoolbox.specsapi.internal.Smbios;
import com.qcomtoolbox.specsapi.internal.Util;

import java.io.File;
import java.util.Iterator;
import java.util.List;

import static com.qcomtoolbox.specsapi.internal.Util.first;
import static com.qcomtoolbox.specsapi.internal.Util.pick;

/**
 * Windows without native calls: the way in for Windows 2000 and XP. It only fills what is still empty, so
 * it also completes {@link WindowsNative} on systems where some newer function is missing.
 */
final class WindowsWmi implements Backend {
    private static final String CIM = "root\\cimv2";
    private final Wmi wmi = new Wmi();
    private final NvidiaSmi nvidia = new NvidiaSmi();
    private final Rates rates = new Rates();

    @Override
    public void inventory(Hardware hw) {
        os(hw.os);
        for (Wmi.Row r : wmi.query("root\\wmi", "MSSmBios_RawSMBiosTables", "", "SMBiosData,SmbiosMajorVersion,SmbiosMinorVersion")) {
            Smbios.apply(Wmi.bytes(r.get("SMBiosData")), hw);
            hw.board.smbiosVersion = first(hw.board.smbiosVersion, r.get("SmbiosMajorVersion") + "." + r.get("SmbiosMinorVersion"));
        }
        board(hw.board);
        cpu(hw.cpu);
        memory(hw.memory);
        if (hw.gpus.isEmpty()) {
            gpus(hw);
        }
        if (hw.drives.isEmpty()) {
            drives(hw);
        }
        if (hw.volumes.isEmpty()) {
            volumes(hw);
        }
        if (hw.networks.isEmpty()) {
            networks(hw);
        }
        if (hw.devices.isEmpty()) {
            devices(hw);
        }
        if (hw.battery == null) {
            Wmi.Row b = wmi.one(CIM, "Win32_Battery", "Name,DeviceID,Chemistry");
            if (!b.isEmpty()) {
                hw.battery = new Hardware.Battery();
                hw.battery.name = b.text("Name");
                Integer chemistry = b.integer("Chemistry");
                hw.battery.chemistry = chemistry == null ? null : pick(chemistry, 3, "Lead acid", 4, "NiCd", 5, "NiMH",
                        6, "Li-ion", 7, "Zinc air", 8, "Li-polymer");
            }
        }
    }

    private void os(Hardware.Os os) {
        Wmi.Row r = wmi.one(CIM, "Win32_OperatingSystem", "Caption,Version,BuildNumber,CSDVersion,CSName");
        String caption = r.text("Caption");
        if (os.name == null && caption != null) {
            os.name = Util.clean(caption.replaceAll("\\((R|TM)\\)|[\u00AE\u2122]", "").replace("Microsoft ", ""));
        }
        os.version = first(os.version, first(r.text("CSDVersion"), r.text("Version")));
        os.build = first(os.build, r.text("BuildNumber"));
        os.kernel = first(os.kernel, r.text("Version"));
        os.hostname = first(os.hostname, r.text("CSName"));
        os.architecture = first(os.architecture, Util.architecture());
    }

    private void board(Hardware.Board b) {
        if (b.model == null) {
            Wmi.Row r = wmi.one(CIM, "Win32_BaseBoard", "Manufacturer,Product,Version,SerialNumber");
            b.vendor = first(b.vendor, r.text("Manufacturer"));
            b.model = r.text("Product");
            b.version = first(b.version, r.text("Version"));
            b.serial = first(b.serial, r.text("SerialNumber"));
        }
        if (b.systemModel == null) {
            Wmi.Row r = wmi.one(CIM, "Win32_ComputerSystem", "Manufacturer,Model");
            b.systemVendor = first(b.systemVendor, r.text("Manufacturer"));
            b.systemModel = r.text("Model");
        }
        if (b.biosVersion == null) {
            Wmi.Row r = wmi.one(CIM, "Win32_BIOS", "Manufacturer,SMBIOSBIOSVersion,Version,ReleaseDate");
            b.biosVendor = first(b.biosVendor, r.text("Manufacturer"));
            b.biosVersion = first(r.text("SMBIOSBIOSVersion"), r.text("Version"));
            String d = r.text("ReleaseDate");
            if (b.biosDate == null && d != null && d.length() >= 8) {
                b.biosDate = d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8);
            }
        }
    }

    private void cpu(Hardware.Cpu c) {
        if (c.name != null && c.cores != null) {
            return;
        }
        List<Wmi.Row> rows = wmi.query(CIM, "Win32_Processor", "", "Name,Manufacturer,Description,MaxClockSpeed,ExtClock,"
                + "SocketDesignation,NumberOfCores,NumberOfLogicalProcessors,L2CacheSize,L3CacheSize");
        if (rows.isEmpty()) {
            return;
        }
        Wmi.Row r = rows.get(0);
        c.name = first(r.text("Name"), c.name);
        c.vendor = first(r.text("Manufacturer"), c.vendor);
        identify(first(r.text("Description"), ""), c);
        c.socket = first(c.socket, r.text("SocketDesignation"));
        Long mhz = r.number("MaxClockSpeed");
        c.baseHz = first(c.baseHz, mhz == null ? null : Long.valueOf(mhz * 1000000));
        Integer cores = r.integer("NumberOfCores");
        if (cores != null && c.cores == null) {
            c.cores = cores * rows.size();
            Integer threads = r.integer("NumberOfLogicalProcessors");
            c.threads = threads == null ? null : Integer.valueOf(threads * rows.size());
            c.packages = rows.size();
        }
        // Before Vista a row is a logical processor, so the core count is genuinely not known here.
        if (c.caches.isEmpty()) {
            Long l2 = r.number("L2CacheSize");
            Long l3 = r.number("L3CacheSize");
            if (l2 != null && l2 > 0) {
                c.caches.add(new Hardware.Cache(2, "Unified", l2 * 1024, 1, null, null));
            }
            if (l3 != null && l3 > 0) {
                c.caches.add(new Hardware.Cache(3, "Unified", l3 * 1024, 1, null, null));
            }
        }
    }

    /** From "AMD64 Family 25 Model 33 Stepping 2". */
    static void identify(String description, Hardware.Cpu c) {
        c.family = first(c.family, Util.parseInt(Util.find(description, "Family (\\d+)")));
        c.model = first(c.model, Util.parseInt(Util.find(description, "Model (\\d+)")));
        c.stepping = first(c.stepping, Util.parseInt(Util.find(description, "Stepping (\\d+)")));
    }

    private void memory(Hardware.Memory m) {
        if (m.totalBytes == null) {
            m.totalBytes = kilobytes(wmi.one(CIM, "Win32_OperatingSystem", "TotalVisibleMemorySize"), "TotalVisibleMemorySize");
        }
        if (!m.modules.isEmpty()) {
            return;
        }
        for (Wmi.Row r : wmi.query(CIM, "Win32_PhysicalMemory", "",
                "Capacity,DeviceLocator,BankLabel,Manufacturer,PartNumber,SerialNumber,Speed,FormFactor,MemoryType")) {
            Hardware.Module x = new Hardware.Module();
            x.bytes = r.number("Capacity");
            x.slot = r.text("DeviceLocator");
            x.bank = r.text("BankLabel");
            x.manufacturer = r.text("Manufacturer");
            x.partNumber = r.text("PartNumber");
            x.serial = r.text("SerialNumber");
            x.ratedMts = r.integer("Speed");
            Integer form = r.integer("FormFactor");
            Integer type = r.integer("MemoryType");
            x.formFactor = form == null ? null : pick(form, 7, "SIMM", 8, "DIMM", 11, "RIMM", 12, "SO-DIMM");
            x.type = type == null ? null : pick(type, 9, "RAM", 11, "Flash", 16, "Rambus", 17, "SDRAM", 19, "RDRAM",
                    20, "DDR", 21, "DDR2", 24, "DDR3");
            m.modules.add(x);
        }
        Integer slots = wmi.one(CIM, "Win32_PhysicalMemoryArray", "MemoryDevices").integer("MemoryDevices");
        m.slots = first(m.slots, slots);
    }

    private static Long kilobytes(Wmi.Row r, String property) {
        Long kb = r.number(property);
        return kb == null ? null : Long.valueOf(kb * 1024);
    }

    private void gpus(Hardware hw) {
        for (Wmi.Row r : wmi.query(CIM, "Win32_VideoController", "", "Name,AdapterRAM,DriverVersion,DriverDate,PNPDeviceID,"
                + "CurrentHorizontalResolution,CurrentVerticalResolution,CurrentRefreshRate,CurrentBitsPerPixel")) {
            Hardware.Gpu g = new Hardware.Gpu();
            g.name = r.text("Name");
            g.id = "gpu" + hw.gpus.size();
            pciIds(r.get("PNPDeviceID"), g);
            if (g.vendorId == null) {
                continue; // remote-desktop mirrors and other drivers without a card
            }
            g.vendor = Util.gpuVendor(g.vendorId);
            Long ram = r.number("AdapterRAM");
            // The field is 32 bits wide, so for cards of 4 GB and up it only says "a lot".
            g.vramBytes = ram == null || ram <= 0 || ram >= 4000L * Util.MIB ? null : ram;
            g.driverVersion = r.text("DriverVersion");
            hw.gpus.add(g);
            if (hw.displays.isEmpty() && r.integer("CurrentHorizontalResolution") != null) {
                Hardware.Display d = new Hardware.Display();
                d.name = wmi.one(CIM, "Win32_DesktopMonitor", "Name").text("Name");
                d.width = r.integer("CurrentHorizontalResolution");
                d.height = r.integer("CurrentVerticalResolution");
                d.bitsPerPixel = r.integer("CurrentBitsPerPixel");
                Integer hz = r.integer("CurrentRefreshRate");
                d.refreshHz = hz == null || hz <= 1 ? null : Double.valueOf(hz);
                hw.displays.add(d);
            }
        }
        nvidia.inventory(hw);
    }

    /** From "PCI\VEN_10DE&amp;DEV_2C05&amp;SUBSYS_...". */
    static void pciIds(String pnp, Hardware.Gpu g) {
        String v = Util.find(pnp, "VEN_([0-9A-Fa-f]{4})");
        String d = Util.find(pnp, "DEV_([0-9A-Fa-f]{4})");
        g.vendorId = v == null ? null : Integer.valueOf(v, 16);
        g.deviceId = d == null ? null : Integer.valueOf(d, 16);
    }

    private void drives(Hardware hw) {
        for (Wmi.Row r : wmi.query(CIM, "Win32_DiskDrive", "", "Index,Model,Size,InterfaceType,MediaType,SerialNumber,FirmwareRevision")) {
            Hardware.Drive d = new Hardware.Drive();
            d.id = r.get("Index");
            d.model = r.text("Model");
            d.bytes = r.number("Size");
            d.bus = r.text("InterfaceType");
            d.serial = r.text("SerialNumber");
            d.firmware = r.text("FirmwareRevision");
            String media = r.text("MediaType");
            d.removable = media == null ? null : Boolean.valueOf(media.startsWith("Removable"));
            hw.drives.add(d);
        }
    }

    private void volumes(Hardware hw) {
        for (Wmi.Row r : wmi.query(CIM, "Win32_LogicalDisk", "WHERE DriveType=3 OR DriveType=2",
                "DeviceID,VolumeName,FileSystem,Size,FreeSpace")) {
            Long size = r.number("Size");
            if (size != null && size > 0) {
                Hardware.Volume v = new Hardware.Volume();
                v.mount = r.get("DeviceID") + File.separator;
                v.label = r.text("VolumeName");
                v.fileSystem = r.text("FileSystem");
                v.totalBytes = size;
                Long free = r.number("FreeSpace");
                v.freeBytes = free == null ? 0 : free;
                hw.volumes.add(v);
            }
        }
    }

    private void networks(Hardware hw) {
        try {
            Networks.addAll(hw);
        } catch (Exception e) {
            Util.debug("network", e);
        }
        for (Iterator<Hardware.Network> i = hw.networks.iterator(); i.hasNext(); ) {
            Hardware.Network n = i.next();
            if (n.mac == null || n.description == null
                    || n.description.matches("(?i).*(WAN Miniport|RAS Async|Filter-\\d+|Wi-Fi Direct|Tunneling|6to4).*")) {
                i.remove(); // plumbing, not adapters
                continue;
            }
            n.id = plain(n.description);
            n.kind = n.description.toLowerCase().matches(".*(wireless|wi-?fi|802\\.11).*")
                    ? "Wi-Fi" : null;
        }
    }

    /** WMI and Java spell the same adapter's punctuation differently. */
    private static String plain(String s) {
        return s == null ? null : s.toLowerCase().replaceAll("[^a-z0-9]", "");
    }

    private void devices(Hardware hw) {
        for (Wmi.Row r : wmi.query(CIM, "Win32_PnPEntity", "", "Name,Manufacturer,DeviceID,Service")) {
            String id = r.get("DeviceID");
            String bus = id == null ? null : id.startsWith("PCI\\") ? "PCI" : id.startsWith("USB\\") ? "USB"
                    : id.startsWith("HDAUDIO\\") ? "Audio" : null;
            if (bus != null) {
                hw.devices.add(new Hardware.Device(bus, r.text("Name"), r.text("Manufacturer"), null, id,
                        r.text("Service"), null));
            }
        }
    }

    @Override
    public void poll(Hardware hw, Live live) {
        double sum = 0;
        double clock = 0;
        int n = 0;
        for (Wmi.Row r : wmi.exactly(CIM, "Win32_Processor", "LoadPercentage,CurrentClockSpeed")) {
            Long load = r.number("LoadPercentage");
            Long mhz = r.number("CurrentClockSpeed");
            sum += load == null ? 0 : load;
            clock += mhz == null ? 0 : mhz;
            n++;
        }
        if (n > 0) {
            live.cpuLoad = sum / n;
            live.cpuHz = clock > 0 ? Double.valueOf(clock / n * 1e6) : null;
        }
        List<Wmi.Row> rows = wmi.exactly(CIM, "Win32_OperatingSystem", "FreePhysicalMemory,TotalVisibleMemorySize,"
                + "FreeSpaceInPagingFiles,SizeStoredInPagingFiles,NumberOfProcesses");
        if (!rows.isEmpty()) {
            Wmi.Row r = rows.get(0);
            live.memoryTotal = kilobytes(r, "TotalVisibleMemorySize");
            live.memoryAvailable = kilobytes(r, "FreePhysicalMemory");
            live.memoryUsed = live.memoryTotal == null || live.memoryAvailable == null ? null
                    : Long.valueOf(live.memoryTotal - live.memoryAvailable);
            live.swapTotal = kilobytes(r, "SizeStoredInPagingFiles");
            Long free = kilobytes(r, "FreeSpaceInPagingFiles");
            live.swapUsed = live.swapTotal == null || free == null ? null : Long.valueOf(live.swapTotal - free);
            live.processes = r.integer("NumberOfProcesses");
        }
        for (Wmi.Row r : wmi.query(CIM, "Win32_PerfRawData_Tcpip_NetworkInterface", "", "Name,BytesReceivedPersec,BytesSentPersec")) {
            String id = plain(r.get("Name"));
            Long in = r.number("BytesReceivedPersec");
            Long out = r.number("BytesSentPersec");
            if (in != null && out != null) {
                live.networks.add(new Live.NetworkLive(id, rates.perSecond("in" + id, in), rates.perSecond("out" + id, out)));
            }
        }
        for (Wmi.Row r : wmi.query(CIM, "Win32_PerfRawData_PerfDisk_PhysicalDisk", "", "Name,DiskReadBytesPersec,DiskWriteBytesPersec")) {
            Long read = r.number("DiskReadBytesPersec");
            Long write = r.number("DiskWriteBytesPersec");
            String id = Util.find(r.get("Name"), "^(\\d+)");
            if (id != null && read != null && write != null) {
                live.drives.add(new Live.DriveLive(id, rates.perSecond("r" + id, read), rates.perSecond("w" + id, write), null));
            }
        }
        nvidia.poll(hw, live);
    }
}
