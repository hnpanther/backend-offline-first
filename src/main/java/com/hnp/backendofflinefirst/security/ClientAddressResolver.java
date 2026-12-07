package com.hnp.backendofflinefirst.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The address a request came from, as recorded on sessions, enrolment requests, integration key
 * usage, the login throttle and the request log (issue B-08).
 *
 * <p>{@code X-Forwarded-For} is believed only when the connection itself comes from a trusted
 * proxy ({@code app.security.trusted-proxies}, CIDR ranges). Before this, four places read the
 * header's first entry from whoever connected. That was right only because the shipped nginx
 * overwrites the header and port 8081 was not reachable from the LAN. With 8081 published on a
 * LAN address, any client could choose the address recorded for its session, its enrolment
 * request and its failed logins.
 *
 * <p>The header is read from the right: the nearest hop the proxy saw is the one it vouches for.
 * Entries are parsed only when they are literal addresses, so a crafted value can never cause a
 * DNS lookup.
 *
 * <p>The default trusts loopback only, which is the native install with nginx on the same host.
 * The Docker deployment passes its bridge network, because there nginx reaches the application
 * through the container gateway (see {@code deploy/app/docker-compose.yml}).
 */
@Component
public class ClientAddressResolver {

    public static final String DEFAULT_TRUSTED_PROXIES = "127.0.0.0/8,::1/128";

    /** Longer than any IPv6 literal; a longer value is not an address and is not stored. */
    private static final int MAX_ADDRESS_LENGTH = 45;

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*");

    private final List<IpAddressMatcher> trustedProxies;

    public ClientAddressResolver(
            @Value("${app.security.trusted-proxies:" + DEFAULT_TRUSTED_PROXIES + "}") String trustedProxies) {
        this.trustedProxies = parse(trustedProxies);
    }

    /** The client address of this request, never longer than {@value #MAX_ADDRESS_LENGTH} characters. */
    public String resolve(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (!isTrusted(remote)) {
            return remote;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) {
            return remote;
        }
        String[] hops = forwarded.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String hop = hops[i].trim();
            if (hop.isEmpty()) {
                continue;
            }
            if (!isLiteralAddress(hop)) {
                // Not an address the proxy could have written; record the proxy rather than it.
                return remote;
            }
            if (!isTrusted(hop)) {
                return hop;
            }
        }
        return remote;
    }

    boolean isTrusted(String address) {
        if (!isLiteralAddress(address)) {
            return false;
        }
        for (IpAddressMatcher matcher : trustedProxies) {
            try {
                if (matcher.matches(address)) {
                    return true;
                }
            } catch (IllegalArgumentException e) {
                // An IPv4 range asked about an IPv6 address, or the reverse: not a match.
            }
        }
        return false;
    }

    static boolean isLiteralAddress(String value) {
        return value != null
                && value.length() <= MAX_ADDRESS_LENGTH
                && (IPV4.matcher(value).matches() || IPV6.matcher(value).matches());
    }

    private static List<IpAddressMatcher> parse(String ranges) {
        List<IpAddressMatcher> out = new ArrayList<>();
        if (ranges == null) {
            return out;
        }
        for (String range : ranges.split(",")) {
            String trimmed = range.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String address = trimmed.contains("/") ? trimmed.substring(0, trimmed.indexOf('/')) : trimmed;
            if (!isLiteralAddress(address)) {
                throw new IllegalArgumentException("app.security.trusted-proxies must list addresses or CIDR "
                        + "ranges, not \"" + trimmed + "\".");
            }
            out.add(new IpAddressMatcher(trimmed));
        }
        return out;
    }
}
