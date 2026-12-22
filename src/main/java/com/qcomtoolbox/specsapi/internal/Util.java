package com.qcomtoolbox.specsapi.internal;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small helpers. Everything here must work on Java 6. */
public final class Util {
    public static final long MIB = 1024L * 1024;

    private Util() {
    }

    public interface Task {
        void run() throws Throwable;
    }

    /**
     * Runs one probe. Hardware answers in unexpected ways, and one missing driver, library or
     * permission must never take the other probes down with it.
     */
    public static void attempt(String what, Task task) {
        long start = System.nanoTime();
        try {
            task.run();
        } catch (Throwable t) {
            debug(what, t);
        }
        if (Boolean.getBoolean("specsapi.timing")) {
            System.err.println("[specs-api] " + what + ": " + (System.nanoTime() - start) / 1000000 + " ms");
        }
    }

    public static void debug(String what, Throwable t) {
        if (Boolean.getBoolean("specsapi.debug")) {
            System.err.println("[specs-api] " + what + ": " + t);
            t.printStackTrace();
        }
    }

    /** Whether C functions can be called. Set -Dspecsapi.native=false to behave as on a system where they cannot. */
    public static boolean nativeAvailable() {
        return NativeCheck.OK;
    }

    private static final class NativeCheck {
        static final boolean OK = check();

        private static boolean check() {
            if ("false".equals(System.getProperty("specsapi.native"))) {
                return false;
            }
            try {
                return Class.forName("com.sun.jna.Native").getField("POINTER_SIZE").getInt(null) > 0;
            } catch (Throwable t) {
                debug("JNA", t);
                return false;
            }
        }
    }

    /** Collects a stream on its own thread, so a full pipe can never block the command that fills it. */
    private static final class Drain extends Thread {
        private final InputStream in;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Drain(InputStream in) {
            super("specs-api-reader");
            this.in = in;
            setDaemon(true);
            start();
        }

        @Override
        public void run() {
            byte[] buffer = new byte[8192];
            try {
                int n;
                while ((n = in.read(buffer)) > 0) {
                    synchronized (out) {
                        out.write(buffer, 0, n);
                    }
                }
            } catch (IOException e) {
                // The command was stopped.
            }
        }

        byte[] bytes() {
            synchronized (out) {
                return out.toByteArray();
            }
        }
    }

    /** Output of a command, or "" if it is missing, fails or takes longer than ten seconds. */
    public static String run(String... command) {
        Process p = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.environment().put("LC_ALL", "C");
            p = builder.start();
            p.getOutputStream().close();
            Drain out = new Drain(p.getInputStream());
            new Drain(p.getErrorStream());
            out.join(10000);
            return out.isAlive() ? "" : new String(out.bytes(), "UTF-8");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        } catch (IOException e) {
            return "";
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
    }

    public static byte[] bytes(File file) {
        FileInputStream in = null;
        try {
            // Files under /proc and /sys claim to be empty or 4096 bytes long, so read until the end.
            in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        } finally {
            close(in);
        }
    }

    public static void close(Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException e) {
                // Nothing left to do with it.
            }
        }
    }

    /** Whole file as text; "" if unreadable. */
    public static String text(File file) {
        try {
            return new String(bytes(file), "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    /** One-line file, trimmed; null if unreadable or blank. */
    public static String read(File file) {
        return clean(text(file));
    }

    public static String read(File dir, String name) {
        return read(new File(dir, name));
    }

    public static Long readLong(File dir, String name) {
        return parseLong(read(dir, name));
    }

    public static List<File> list(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return Collections.emptyList();
        }
        List<File> out = new ArrayList<File>(Arrays.asList(files));
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return naturalCompare(a.getName(), b.getName());
            }
        });
        return out;
    }

    /** Orders "cpu2" before "cpu10". */
    public static int naturalCompare(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            if (Character.isDigit(a.charAt(i)) && Character.isDigit(b.charAt(j))) {
                int si = i;
                int sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                int c = new BigInteger(a.substring(si, i)).compareTo(new BigInteger(b.substring(sj, j)));
                if (c != 0) return c;
            } else {
                int c = a.charAt(i++) - b.charAt(j++);
                if (c != 0) return c;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }

    private static final Pattern INTEGER = Pattern.compile("-?\\d+");
    private static final Pattern DECIMAL = Pattern.compile("-?\\d+(\\.\\d+)?");

    /** First whole number in the text, decimal or 0x-prefixed. */
    public static Long parseLong(String s) {
        if (s == null) {
            return null;
        }
        s = s.trim();
        try {
            if (s.startsWith("0x") || s.startsWith("0X")) {
                return new BigInteger(s.substring(2), 16).longValue();
            }
            Matcher m = INTEGER.matcher(s);
            return m.find() ? Long.valueOf(m.group()) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Integer parseInt(String s) {
        return toInt(parseLong(s));
    }

    public static Double parseDouble(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = DECIMAL.matcher(s);
        return m.find() ? Double.valueOf(m.group()) : null;
    }

    public static Integer toInt(Long v) {
        return v == null ? null : Integer.valueOf(v.intValue());
    }

    /** First capture group of the first match, cleaned. */
    public static String find(String text, String regex) {
        if (text == null) {
            return null;
        }
        Matcher m = Pattern.compile(regex, Pattern.MULTILINE).matcher(text);
        return m.find() ? clean(m.group(1)) : null;
    }

    /** Looks a number up in a list of number, name, number, name... */
    public static String pick(int key, Object... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            if (((Integer) pairs[i]).intValue() == key) {
                return (String) pairs[i + 1];
            }
        }
        return null;
    }

    public static String latin1(byte[] b, int offset, int length) {
        try {
            return new String(b, offset, length, "ISO-8859-1");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    private static final List<String> PLACEHOLDERS = Arrays.asList(
            "to be filled by o.e.m.", "to be filled by o.e.m", "default string", "system product name",
            "system manufacturer", "system version", "system serial number", "not specified", "not available",
            "none", "(null)", "0x0000", "n/a", "unknown", "o.e.m.", "oem", "empty", "undefined", "no asset tag", "x.x", "0", "00000000",
            "chassis serial number", "base board serial number", "filled by oem", "invalid", "type1productconfigid");

    /** Trims and collapses spaces; blank becomes null. */
    public static String clean(String s) {
        if (s == null) {
            return null;
        }
        int nul = s.indexOf('\0');
        if (nul >= 0) {
            s = s.substring(0, nul);
        }
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() == 0 ? null : s;
    }

    /** Like {@link #clean}, and also turns firmware filler such as "To Be Filled By O.E.M." into null. */
    public static String real(String s) {
        s = clean(s);
        return s == null || PLACEHOLDERS.contains(s.toLowerCase(Locale.ENGLISH)) ? null : s;
    }

    public static <T> T first(T a, T b) {
        return a != null ? a : b;
    }

    public static String gpuVendor(Integer id) {
        return id == null ? null : pick(id, 0x10DE, "NVIDIA", 0x1002, "AMD", 0x1022, "AMD", 0x8086, "Intel",
                0x106B, "Apple", 0x5143, "Qualcomm", 0x4D4F4351, "Qualcomm", 0x15AD, "VMware", 0x80EE, "VirtualBox",
                0x1AF4, "Red Hat", 0x1B36, "Red Hat", 0x1414, "Microsoft", 0x13B5, "ARM", 0x1A03, "ASPEED",
                0x102B, "Matrox", 0x5333, "S3", 0x1039, "SiS", 0x1106, "VIA", 0x121A, "3dfx", 0x1013, "Cirrus Logic");
    }

    /** "PCIe 4.0 x16" from a generation and a lane count. */
    public static String pcie(Integer generation, Integer lanes) {
        return generation == null || lanes == null || generation <= 0 || lanes <= 0
                ? null : "PCIe " + generation + ".0 x" + lanes;
    }

    /** Lanes and speed as Linux prints them, e.g. "16.0 GT/s PCIe" and "16". */
    public static String pcie(String gigatransfers, String lanes) {
        Double gt = parseDouble(gigatransfers);
        Long width = parseLong(lanes);
        if (gt == null || width == null) {
            return null;
        }
        int gen = gt >= 64 ? 6 : gt >= 32 ? 5 : gt >= 16 ? 4 : gt >= 8 ? 3 : gt >= 5 ? 2 : 1;
        return pcie(Integer.valueOf(gen), Integer.valueOf(width.intValue()));
    }

    public static String architecture() {
        String a = System.getProperty("os.arch", "").toLowerCase(Locale.ENGLISH);
        if (a.equals("amd64") || a.equals("x86_64") || a.equals("x64")) return "x64";
        if (a.equals("aarch64") || a.equals("arm64")) return "arm64";
        if (a.equals("x86") || a.matches("i\\d86")) return "x86";
        return a.length() == 0 ? null : a;
    }
}
