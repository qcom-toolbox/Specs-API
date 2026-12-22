package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Enumeration;

/** What Java itself knows about network adapters: names, addresses and MAC. */
public final class Networks {
    private Networks() {
    }

    public static String mac(byte[] b) {
        if (b == null || b.length != 6) {
            return null;
        }
        StringBuilder s = new StringBuilder();
        int any = 0;
        for (byte x : b) {
            s.append(s.length() == 0 ? "" : ":").append(String.format("%02X", x));
            any |= x;
        }
        return any == 0 ? null : s.toString();
    }

    public static void addresses(NetworkInterface n, Hardware.Network out) {
        for (InetAddress a : Collections.list(n.getInetAddresses())) {
            String s = a.getHostAddress();
            int zone = s.indexOf('%');
            out.addresses.add(zone < 0 ? s : s.substring(0, zone));
        }
    }

    /** Adds every adapter except loopback, keyed by interface name. */
    public static void addAll(Hardware hw) throws Exception {
        Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
        if (all == null) {
            return;
        }
        for (NetworkInterface n : Collections.list(all)) {
            // Windows also lists every filter driver stacked on an adapter, e.g. "...-QoS Packet Scheduler-0000".
            if (n.isLoopback() || n.getDisplayName() != null && n.getDisplayName().matches(".*-\\d{4}")) {
                continue;
            }
            Hardware.Network a = new Hardware.Network();
            a.id = n.getName();
            a.name = n.getName();
            a.description = n.getDisplayName();
            a.mac = mac(n.getHardwareAddress());
            a.mtu = n.getMTU() > 0 ? n.getMTU() : null;
            addresses(n, a);
            a.connected = n.isUp() && !a.addresses.isEmpty();
            hw.networks.add(a);
        }
    }
}
