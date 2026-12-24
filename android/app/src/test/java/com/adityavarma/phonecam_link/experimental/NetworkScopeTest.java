package com.adityavarma.phonecam_link.experimental;
import org.junit.Test;
import static org.junit.Assert.*;
public class NetworkScopeTest {
    private byte[] ip(int a, int b, int c, int d) { return new byte[] {(byte)a,(byte)b,(byte)c,(byte)d}; }
    @Test public void devicesOnTheAttachedSubnetMatch() {
        assertTrue(NetworkScope.matchesIpv4Prefix(ip(192,168,1,10),ip(192,168,1,200),24));
        assertTrue(NetworkScope.matchesIpv4Prefix(ip(10,20,1,10),ip(10,20,99,200),16));
    }
    @Test public void otherSubnetsAndDirectGroupAddressesAreExcluded() {
        assertFalse(NetworkScope.matchesIpv4Prefix(ip(192,168,1,10),ip(192,168,49,2),24));
        assertFalse(NetworkScope.matchesIpv4Prefix(ip(192,168,1,10),ip(8,8,8,8),24));
    }
    @Test public void prefixBoundariesDoNotAssumeClassCNetworks() {
        assertTrue(NetworkScope.matchesIpv4Prefix(ip(172,16,4,1),ip(172,16,5,254),23));
        assertFalse(NetworkScope.matchesIpv4Prefix(ip(172,16,4,1),ip(172,16,6,1),23));
        assertFalse(NetworkScope.matchesIpv4Prefix(ip(172,16,4,1),ip(172,16,4,2),32));
    }
    @Test public void invalidOrInternetWidePrefixesAndIpv6DoNotMatch() {
        assertFalse(NetworkScope.matchesIpv4Prefix(ip(1,2,3,4),ip(9,8,7,6),0));
        assertFalse(NetworkScope.matchesIpv4Prefix(ip(1,2,3,4),ip(1,2,3,4),33));
        assertFalse(NetworkScope.matchesIpv4Prefix(new byte[16],new byte[16],64));
    }
    @Test public void lanContextCannotBeMistakenForDirectSsid() {
        assertFalse(NetworkScope.LAN_CONTEXT.startsWith("DIRECT-"));
    }
}
