package com.qcomtoolbox.specsapi.internal.windows;

import com.qcomtoolbox.specsapi.internal.Util;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Asks Windows Management Instrumentation through the script host. Both are part of every Windows since
 * 2000, and nothing native has to be loaded. One helper process is kept and reused.
 */
final class Wmi {
    /** Property names compare without regard to case, as they do in WMI. */
    static final class Row extends TreeMap<String, String> {
        private static final long serialVersionUID = 1L;

        Row() {
            super(String.CASE_INSENSITIVE_ORDER);
        }

        String text(String name) {
            return Util.real(get(name));
        }

        Long number(String name) {
            return Util.parseLong(get(name));
        }

        Integer integer(String name) {
            return Util.toInt(number(name));
        }
    }

    private static final String END = "#";
    private Process process;
    private Writer in;
    private BlockingQueue<String> lines;
    private boolean broken;

    private void start() throws Exception {
        final File script = File.createTempFile("specs-api", ".vbs");
        script.deleteOnExit();
        InputStream resource = Wmi.class.getResourceAsStream("query.vbs");
        FileOutputStream out = new FileOutputStream(script);
        try {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = resource.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
        } finally {
            out.close();
            resource.close();
        }
        process = new ProcessBuilder("cscript", "//Nologo", "//E:vbscript", script.getPath())
                .redirectErrorStream(true).start();
        in = new OutputStreamWriter(process.getOutputStream(), "US-ASCII");
        lines = new LinkedBlockingQueue<String>();
        final BlockingQueue<String> sink = lines;
        final BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "US-ASCII"));
        Thread t = new Thread("specs-api-wmi") {
            @Override
            public void run() {
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        sink.add(line);
                    }
                } catch (Exception e) {
                    // The helper was stopped.
                }
                sink.add(END);
            }
        };
        t.setDaemon(true);
        t.start();
        final Process p = process;
        Runtime.getRuntime().addShutdownHook(new Thread() {
            @Override
            public void run() {
                p.destroy();
            }
        });
    }

    /** Rows of a WMI class. {@code condition} is empty or starts with "WHERE". Unknown classes give no rows. */
    List<Row> query(String namespace, String wmiClass, String condition, String properties) {
        return ask(namespace, "SELECT * FROM " + wmiClass + (condition.length() == 0 ? "" : " " + condition), properties);
    }

    /** Fetches only the named properties: faster, but fails if this Windows does not know one of them. */
    List<Row> exactly(String namespace, String wmiClass, String properties) {
        return ask(namespace, "SELECT " + properties + " FROM " + wmiClass, properties);
    }

    private List<Row> ask(String namespace, String query, String properties) {
        List<Row> rows = new ArrayList<Row>();
        if (broken) {
            return rows;
        }
        try {
            if (process == null) {
                start();
            }
            in.write(namespace + "|" + query + "|" + properties + "\r\n");
            in.flush();
            String line;
            while ((line = lines.poll(30, TimeUnit.SECONDS)) != null && !line.equals(END)) {
                int eq = line.indexOf('=');
                if (line.equals("@")) {
                    rows.add(new Row());
                } else if (eq > 0 && !rows.isEmpty()) {
                    rows.get(rows.size() - 1).put(line.substring(0, eq), unescape(line.substring(eq + 1)));
                }
            }
            if (line == null) {
                throw new IllegalStateException("WMI did not answer: " + query);
            }
        } catch (Exception e) {
            Util.debug("WMI", e);
            broken = true;
            if (process != null) {
                process.destroy();
            }
        }
        return rows;
    }

    Row one(String namespace, String wmiClass, String properties) {
        List<Row> rows = query(namespace, wmiClass, "", properties);
        return rows.isEmpty() ? new Row() : rows.get(0);
    }

    static String unescape(String s) {
        int at = s.indexOf("\\u");
        if (at < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        int from = 0;
        while (at >= 0 && at + 6 <= s.length()) {
            out.append(s, from, at).append((char) Integer.parseInt(s.substring(at + 2, at + 6), 16));
            from = at + 6;
            at = s.indexOf("\\u", from);
        }
        return out.append(s.substring(from)).toString();
    }

    static byte[] bytes(String list) {
        if (list == null) {
            return new byte[0];
        }
        String[] parts = list.split(",");
        byte[] out = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = (byte) Integer.parseInt(parts[i].trim());
        }
        return out;
    }
}
