package com.adityavarma.phonecam_link.experimental;

/** LAN discovery has a distinct context and accepts only directly attached IPv4 subnets. */
public final class NetworkScope {
    public static final String LAN_CONTEXT = "@phonecam-lan";
    private NetworkScope() {}

    public static boolean matchesIpv4Prefix(byte[] local, byte[] remote, int prefix) {
        if (local == null || remote == null || local.length != 4 || remote.length != 4
                || prefix < 1 || prefix > 32) return false;
        int remaining = prefix;
        for (int i = 0; i < 4 && remaining > 0; i++) {
            int bits = Math.min(remaining, 8);
            int mask = (0xff << (8 - bits)) & 0xff;
            if ((local[i] & mask) != (remote[i] & mask)) return false;
            remaining -= bits;
        }
        return true;
    }
}
