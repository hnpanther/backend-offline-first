package com.hnp.backendofflinefirst.ui;

import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;

/**
 * Resolves safe redirect targets for the web panel: back to where a failed form POST came from
 * ({@link #backUrl}), and to a caller-supplied {@code returnTo} ({@link #safeReturn}).
 */
public final class WebRedirectSupport {

    private WebRedirectSupport() {}

    /**
     * {@code returnTo} when it is a path inside this application, otherwise {@code fallback}
     * (issue B-11).
     *
     * <p>Several panel actions take {@code returnTo} so the user lands back where they started.
     * Taken verbatim it is an open redirect: a crafted link could finish a supervisor's
     * legitimate action and then send them to another site. Every handler that honours it goes
     * through here — one rule, so it cannot be right in one controller and missing from the one
     * beside it, which is how B-11 was found.
     *
     * <p>Inside means: starts with a single {@code /}, and contains neither {@code //} at the
     * start (a protocol-relative URL), nor a backslash (which some browsers read as a slash), nor
     * {@code ://} anywhere.
     */
    public static String safeReturn(String returnTo, String fallback) {
        if (returnTo != null
                && returnTo.startsWith("/")
                && !returnTo.startsWith("//")
                && !returnTo.contains("\\")
                && !returnTo.contains("://")) {
            return returnTo;
        }
        return fallback;
    }

    /** The redirect view name for {@link #safeReturn}. */
    public static String redirectTo(String returnTo, String fallback) {
        return "redirect:" + safeReturn(returnTo, fallback);
    }

    /**
     * Where to send somebody whose request was refused: back to where they came from, or the first
     * of {@code homes} — and never to the very address that was just refused.
     *
     * <p>That last part is not theoretical. The fallback used to be a plain {@code /}, which the
     * three field roles may not open: an operator following any link they had no grant for was sent
     * from {@code /} to {@code /} until the browser gave up («too many redirects»). The same
     * happened to anybody who reloaded a page whose grant had been taken away.
     */
    public static String backUrl(HttpServletRequest request, String... homes) {
        String back = cameFrom(request);
        if (back != null && !isSameAddress(request, back)) {
            return back;
        }
        for (String home : homes) {
            if (!isSameAddress(request, home)) {
                return home;
            }
        }
        return "/";
    }

    /** A redirect is followed with GET, so only a refused GET can be sent to itself. */
    private static boolean isSameAddress(HttpServletRequest request, String target) {
        String query = request.getQueryString();
        return !"POST".equals(request.getMethod())
                && target.equals(request.getRequestURI() + (query == null ? "" : "?" + query));
    }

    /**
     * Prefer same-origin Referer; otherwise strip the action suffix from the request URI
     * (e.g. {@code /log-sheets/5/claim} → {@code /log-sheets/5}). Null when neither says.
     */
    private static String cameFrom(HttpServletRequest request) {
        String referer = request.getHeader("Referer");
        if (referer != null && !referer.isBlank()) {
            try {
                URI uri = URI.create(referer);
                if (isSameHost(request, uri)) {
                    String path = uri.getRawPath();
                    if (path != null && !path.isBlank()) {
                        // Same host is not enough: a Referer of http://host//evil.example/x has
                        // the path //evil.example/x, which a browser reads as another site.
                        String back = safeReturn(path + (uri.getRawQuery() != null ? "?" + uri.getRawQuery() : ""), null);
                        if (back != null) {
                            return back;
                        }
                    }
                }
            } catch (IllegalArgumentException ignored) {
                // fall through
            }
        }
        String uri = request.getRequestURI();
        if (uri != null && uri.matches(".*/log-sheets/\\d+/[^/]+$")) {
            return uri.replaceAll("/(claim|release|assign|reassign|takeover|extend|admin-reopen|reopen|void|unvoid|cancel|save-draft|complete)$", "");
        }
        if (uri != null && uri.matches(".*/log-sheets/\\d+/fill$")) {
            return uri.replace("/fill", "");
        }
        return null;
    }

    private static boolean isSameHost(HttpServletRequest request, URI refererUri) {
        String host = request.getServerName();
        int port = request.getServerPort();
        String refererHost = refererUri.getHost();
        int refererPort = refererUri.getPort();
        if (refererHost == null || !refererHost.equalsIgnoreCase(host)) {
            return false;
        }
        if (refererPort == -1) {
            return port == 80 || port == 443;
        }
        return refererPort == port;
    }
}
