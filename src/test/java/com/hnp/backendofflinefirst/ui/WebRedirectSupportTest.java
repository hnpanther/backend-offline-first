package com.hnp.backendofflinefirst.ui;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class WebRedirectSupportTest {

    private static final String FALLBACK = "/nfc-fault-reports";

    @Test
    void stripsActionSuffixFromLogSheetUri() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/log-sheets/42/takeover");
        request.setServerName("localhost");
        request.setServerPort(8081);

        assertThat(WebRedirectSupport.backUrl(request)).isEqualTo("/log-sheets/42");
    }

    @Test
    void prefersSameOriginReferer() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/log-sheets/42/takeover");
        request.setServerName("localhost");
        request.setServerPort(8081);
        request.addHeader("Referer", "http://localhost:8081/log-sheets/42?tab=1");

        assertThat(WebRedirectSupport.backUrl(request)).isEqualTo("/log-sheets/42?tab=1");
    }

    @Test
    void aSameHostRefererWhosePathNamesAnotherSiteIsNotFollowed() {
        // Found by the 2026-12-17 penetration pass: the path //evil.example/x came back verbatim
        // as Location, which a browser reads as a protocol-relative URL to another site.
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/log-sheets/42/takeover");
        request.setServerName("localhost");
        request.setServerPort(8081);
        request.addHeader("Referer", "http://localhost:8081//evil.example/x");

        assertThat(WebRedirectSupport.backUrl(request)).isEqualTo("/log-sheets/42");
    }

    // --- A refused page is never sent to itself (found live 2026-12-24) -------------------------

    @Test
    void aRefusedPageFallsBackToAHomeTheReaderMayOpen() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/users");

        assertThat(WebRedirectSupport.backUrl(request, "/my-inbox", "/account/password")).isEqualTo("/my-inbox");
    }

    @Test
    void aPageRefusedOnReloadOrAsHomeItselfDoesNotLoop() {
        MockHttpServletRequest reload = new MockHttpServletRequest("GET", "/reports/overview");
        reload.setQueryString("days=30");
        reload.setServerPort(8081);
        reload.addHeader("Referer", "http://localhost:8081/reports/overview?days=30");
        assertThat(WebRedirectSupport.backUrl(reload, "/my-inbox")).isEqualTo("/my-inbox");

        MockHttpServletRequest home = new MockHttpServletRequest("GET", "/my-inbox");
        assertThat(WebRedirectSupport.backUrl(home, "/my-inbox", "/account/password")).isEqualTo("/account/password");
    }

    @Test
    void aRefusedFilterReturnsToThePageWithoutItAndAPostToItsOwnPage() {
        MockHttpServletRequest filter = new MockHttpServletRequest("GET", "/log-sheets");
        filter.setQueryString("from=nonsense");
        filter.setServerPort(8081);
        filter.addHeader("Referer", "http://localhost:8081/log-sheets");
        assertThat(WebRedirectSupport.backUrl(filter, "/")).isEqualTo("/log-sheets");

        MockHttpServletRequest post = new MockHttpServletRequest("POST", "/integration-keys");
        post.setServerPort(8081);
        post.addHeader("Referer", "http://localhost:8081/integration-keys");
        assertThat(WebRedirectSupport.backUrl(post, "/")).isEqualTo("/integration-keys");
    }

    // --- Issue B-11: returnTo may only point inside this application ------------------------

    @Test
    void anInAppReturnToIsKept() {
        assertThat(WebRedirectSupport.safeReturn("/log-sheets/42?tab=history", FALLBACK))
                .isEqualTo("/log-sheets/42?tab=history");
    }

    @Test
    void aReturnToThatCouldLeaveTheApplicationFallsBack() {
        String[] hostile = {
                "https://evil.example/",
                "//evil.example/path",
                "/\\evil.example",
                "\\\\evil.example",
                "/redirect?to=https://evil.example",
                "javascript:alert(1)",
                "log-sheets/42",
                "",
                null};
        for (String returnTo : hostile) {
            assertThat(WebRedirectSupport.safeReturn(returnTo, FALLBACK))
                    .as(String.valueOf(returnTo))
                    .isEqualTo(FALLBACK);
        }
    }

    @Test
    void redirectToBuildsTheViewName() {
        assertThat(WebRedirectSupport.redirectTo("https://evil.example", FALLBACK))
                .isEqualTo("redirect:" + FALLBACK);
        assertThat(WebRedirectSupport.redirectTo("/alarms/7", FALLBACK)).isEqualTo("redirect:/alarms/7");
    }
}
