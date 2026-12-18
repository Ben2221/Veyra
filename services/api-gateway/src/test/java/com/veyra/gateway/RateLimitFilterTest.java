package com.veyra.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RateLimitFilterTest {

    private static final Set<InetAddress> PROXIES = Set.of(InetAddress.ofLiteral("172.30.250.10"));

    private static InetSocketAddress from(String address) {
        return new InetSocketAddress(InetAddress.ofLiteral(address), 40000);
    }

    @Test
    void aClientIsKeyedByItsOwnAddress() {
        assertThat(RateLimitFilter.clientAddress(from("203.0.113.7"), null, PROXIES)).isEqualTo("203.0.113.7");
    }

    @Test
    void aClientCannotChooseItsKeyWithTheHeader() {
        assertThat(RateLimitFilter.clientAddress(from("203.0.113.7"), "198.51.100.1", PROXIES))
                .isEqualTo("203.0.113.7");
    }

    @Test
    void aTrustedProxyNamesTheClient() {
        assertThat(RateLimitFilter.clientAddress(from("172.30.250.10"), "198.51.100.1", PROXIES))
                .isEqualTo("198.51.100.1");
        assertThat(RateLimitFilter.clientAddress(from("172.30.250.10"), "2001:db8::1", PROXIES))
                .isEqualTo("2001:db8::1");
    }

    @Test
    void aProxyThatSendsNoUsableAddressIsItselfTheKey() {
        assertThat(RateLimitFilter.clientAddress(from("172.30.250.10"), null, PROXIES)).isEqualTo("172.30.250.10");
        assertThat(RateLimitFilter.clientAddress(from("172.30.250.10"), "not an address", PROXIES))
                .isEqualTo("172.30.250.10");
        assertThat(RateLimitFilter.clientAddress(from("172.30.250.10"), "1".repeat(60), PROXIES))
                .isEqualTo("172.30.250.10");
    }

    @Test
    void withNoTrustedProxiesTheHeaderIsNeverUsed() {
        assertThat(RateLimitFilter.clientAddress(from("172.30.250.10"), "198.51.100.1", Set.of()))
                .isEqualTo("172.30.250.10");
    }

    @Test
    void anUnknownPeerHasOneSharedKey() {
        assertThat(RateLimitFilter.clientAddress(null, "198.51.100.1", PROXIES)).isEqualTo("unknown");
        assertThat(RateLimitFilter.clientAddress(InetSocketAddress.createUnresolved("proxy", 1), "198.51.100.1",
                PROXIES)).isEqualTo("unknown");
    }
}
