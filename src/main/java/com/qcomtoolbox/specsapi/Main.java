package com.qcomtoolbox.specsapi;

import java.io.PrintStream;

/** Prints this machine's report: {@code java -jar specs-api-all.jar [--json] [--private]}. */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        boolean json = false;
        boolean serials = false;
        for (String a : args) {
            json |= a.equals("--json");
            serials |= a.equals("--private");
            if (a.equals("--help") || a.equals("-h")) {
                System.out.println("--json      machine-readable output\n--private   include serial numbers and network addresses");
                return;
            }
        }
        Hardware hw = SpecsApi.hardware();
        SpecsApi.live();
        Thread.sleep(1000); // rates need two measurements
        Live live = SpecsApi.live();
        new PrintStream(System.out, true, "UTF-8").println(json ? Report.json(hw, live, serials) : Report.text(hw, live, serials));
        System.exit(0);
    }
}
