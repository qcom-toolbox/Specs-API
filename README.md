# Specs API

A Java library that tells you what a computer is made of and what it is doing right now, on Windows, Linux, macOS and
FreeBSD. It powers [Specs](https://github.com/qcom-toolbox/Specs).

It talks to the operating system itself. Its only dependency is [JNA](https://github.com/java-native-access/jna), and
where even that cannot load, it falls back to what the system's own tools report.

## Use it

```java
import com.qcomtoolbox.specsapi.*;

Hardware pc = SpecsApi.hardware();      // read once, then remembered
System.out.println(pc.cpu.name + ", " + pc.cpu.cores + " cores");
for (Hardware.Gpu gpu : pc.gpus) {
    System.out.println(gpu.name + ", " + Report.bytes(gpu.vramBytes));
}

SpecsApi.live();                        // loads are measured between two calls
Thread.sleep(1000);
Live now = SpecsApi.live();
System.out.println("CPU " + now.cpuLoad + " %");
for (Sensor s : now.sensors) {
    System.out.println(s);
}
```

- A field that is `null` was not reported by that computer. The library never fills gaps with guesses.
- Sizes are in bytes and frequencies in hertz. `Report` turns them into readable text.
- Both calls wait for the hardware, so keep them off your user-interface thread.
- `SpecsApi.rescan()` looks again after something was plugged in.

Or run it from a terminal:

```bash
java -jar specs-api-3.0.0-all.jar            # readable report
java -jar specs-api-3.0.0-all.jar --json     # for other programs
java -jar specs-api-3.0.0-all.jar --private  # include serial numbers and network addresses
```

Reports leave out serial numbers, network addresses and the computer's name unless you add `--private`.

## What it reads

| | Facts | Live |
|---|---|---|
| **System** | name, version, build, kernel, desktop, Secure Boot, TPM, virtual machine | uptime, programs, threads |
| **Motherboard** | maker, model, BIOS, slots | |
| **Processor** | name, design, socket, cores, threads, clocks, every cache, instructions, microcode | load and clock per thread, temperature, power |
| **Memory** | each module: size, type, speed, voltage, ranks, maker, part number | used, available, cached, swap |
| **Graphics** | name, design, memory, driver, video BIOS, PCIe link, power limit | load, temperature, power, clocks, fan, memory |
| **Storage** | model, kind, firmware, health, hours, data written, volumes | read, write, temperature |
| **Network** | adapter, kind, speed, addresses | received, sent |
| **Displays** | model, resolution, refresh rate, size, year | |
| **Battery** | health, capacity, chemistry, cycles | charge, power, time left |
| **Devices** | PCI, USB and audio | |

How much of this you get depends on the system and its age.

## Where it runs

The code is compiled for Java 6, so it follows Java as far back as Java goes on each system.

| System | Meant to work from | Tested on real systems |
|---|---|---|
| Windows | Windows 2000 | Windows 11 and Windows Server 2025 |
| macOS | Mac OS X 10.7 | macOS 15 (Intel) and macOS 26 (Apple silicon) |
| Linux | kernel 2.4 | Ubuntu 24.04 (ARM) and 26.04 (x64) |
| FreeBSD | any version that runs Java 6 | FreeBSD 13.5 and 14.3 |
| Java | Java 6 | Java 6, 7, 8, 17 and 21 |

The oldest systems have not been tested on real machines. **If you have one, please open an issue with the report it
prints.** What to expect there:

- **Windows 2000 and XP:** JNA cannot load, so everything comes from WMI. You get fewer details and a first read that
  can take 10 to 20 seconds. This path is tested, but on newer Windows with native calls switched off (`-Dspecsapi.native=false`).
- **Old Linux and FreeBSD:** the older the kernel, the fewer sensors it offers.

## What it cannot read

HWiNFO installs its own kernel driver. This library does not, so a few readings stay out of reach:

- **Fan speeds, motherboard voltages and per-core temperatures on Windows.** Windows only gives these to drivers. If
  HWiNFO is running with *Shared Memory Support* on, the library picks up its sensors too.
- **Memory timings.** They are stored on the modules, behind the same kind of driver.
- **Memory modules on Linux and FreeBSD** need root. Everything else works as a normal user.

## Build it

```bash
mvn package
```

This makes `target/specs-api.jar` (add JNA yourself) and `target/specs-api-3.0.0-all.jar` (everything included).
You need JDK 17 or newer to build, not to run.

Something looks wrong? `-Dspecsapi.debug=true` prints what failed.

## Coming from the OSHI version

Version 3 is a rewrite without OSHI. The static `Specs` methods are gone:

| Before | Now |
|---|---|
| `Specs.getOperatingSystemName()` | `SpecsApi.hardware().os.name` |
| `Specs.getCpuName()`, `getCpuCores()`, `getCpuThreads()` | `SpecsApi.hardware().cpu.name`, `.cores`, `.threads` |
| `Specs.getGpuName()`, `getGpuVram()` | `SpecsApi.hardware().gpus.get(0).name`, `.vramBytes` |
| `Specs.getRamSize()` | `SpecsApi.hardware().memory.totalBytes` |
| `Specs.getRamUsed()`, `getRamFree()` | `SpecsApi.live().memoryUsed`, `.memoryAvailable` |

## Licence

GNU General Public License v3.0. Programs that include this library must be released under it too. See [LICENSE](LICENSE) and [THIRD-PARTY-LICENSES](THIRD-PARTY-LICENSES).
