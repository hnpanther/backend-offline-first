package com.hnp.backendofflinefirst.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issue B-08: the forwarded client address is believed only from a trusted proxy, read from the
 * nearest hop, and never resolved as a name.
 */
class ClientAddressResolverTest {

    private final ClientAddressResolver nativeInstall =
            new ClientAddressResolver(ClientAddressResolver.DEFAULT_TRUSTED_PROXIES);

    private static MockHttpServletRequest from(String remote, String forwarded) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remote);
        if (forwarded != null) {
            request.addHeader("X-Forwarded-For", forwarded);
        }
        return request;
    }

    @Test
    void aClientConnectingDirectlyCannotChooseItsAddress() {
        assertThat(nativeInstall.resolve(from("10.20.0.55", "10.99.99.99"))).isEqualTo("10.20.0.55");
    }

    @Test
    void theAddressNginxForwardsIsUsed() {
        assertThat(nativeInstall.resolve(from("127.0.0.1", "10.20.0.55"))).isEqualTo("10.20.0.55");
        assertThat(nativeInstall.resolve(from("0:0:0:0:0:0:0:1", "10.20.0.55"))).isEqualTo("10.20.0.55");
        assertThat(nativeInstall.resolve(from("127.0.0.1", null))).isEqualTo("127.0.0.1");
    }

    @Test
    void theNearestUntrustedHopWinsOverAnythingTheClientPrepended() {
        assertThat(nativeInstall.resolve(from("127.0.0.1", "1.2.3.4, 10.20.0.55"))).isEqualTo("10.20.0.55");
        assertThat(nativeInstall.resolve(from("127.0.0.1", "10.20.0.55, 127.0.0.1"))).isEqualTo("10.20.0.55");
    }

    @Test
    void aValueThatIsNotALiteralAddressIsNeverStoredOrResolved() {
        assertThat(nativeInstall.resolve(from("127.0.0.1", "evil.example"))).isEqualTo("127.0.0.1");
        assertThat(nativeInstall.resolve(from("127.0.0.1", "abc"))).isEqualTo("127.0.0.1");
        assertThat(ClientAddressResolver.isLiteralAddress("fd00::5")).isTrue();
        assertThat(ClientAddressResolver.isLiteralAddress("x".repeat(46))).isFalse();
    }

    @Test
    void theDockerBridgeIsTrustedOnlyWhenConfigured() {
        ClientAddressResolver docker = new ClientAddressResolver("127.0.0.0/8,::1/128,172.16.0.0/12");
        assertThat(docker.resolve(from("172.18.0.1", "10.20.0.55"))).isEqualTo("10.20.0.55");
        assertThat(nativeInstall.resolve(from("172.18.0.1", "10.20.0.55"))).isEqualTo("172.18.0.1");
    }

    @Test
    void aMisconfiguredRangeStopsStartup() {
        assertThatThrownBy(() -> new ClientAddressResolver("127.0.0.1,nginx.local"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nginx.local");
    }
}
