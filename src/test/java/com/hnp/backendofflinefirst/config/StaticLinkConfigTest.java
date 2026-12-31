package com.hnp.backendofflinefirst.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.resource.ResourceUrlProvider;
import org.springframework.web.util.UrlPathHelper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Only a link into {@code static/} is looked up, and every such link still gets its hash. */
class StaticLinkConfigTest {

    private final List<String> asked = new ArrayList<>();

    @Test
    void aPageLinkIsNeverLookedUpAndAStaticOneIsHashed() throws Exception {
        assertThat(encoded("", "/js/app.js", "/log-sheets/12", "/jsx", "/css/app.css?x=1"))
                .containsExactly("/js/app-HASH.js", "/log-sheets/12", "/jsx", "/css/app-HASH.css?x=1");
        assertThat(asked).containsExactly("/js/app.js", "/css/app.css");
    }

    @Test
    void theContextPathOfAnInstallationIsPartOfTheLink() throws Exception {
        assertThat(encoded("/panel", "/panel/js/app.js", "/panel/log-sheets/12"))
                .containsExactly("/panel/js/app-HASH.js", "/panel/log-sheets/12");
    }

    /** A folder added to {@code static/} without its path here would be cached for a year under a fixed name. */
    @Test
    void everythingInTheStaticFolderIsCovered() throws Exception {
        try (Stream<Path> entries = Files.list(Path.of("src/main/resources/static"))) {
            assertThat(entries.map(entry -> "/" + entry.getFileName() + (Files.isDirectory(entry) ? "/" : "")))
                    .allSatisfy(path -> assertThat(StaticLinkConfig.STATIC_PATHS).contains(path));
        }
    }

    private List<String> encoded(String contextPath, String... links) throws Exception {
        ResourceUrlProvider hashing = mock(ResourceUrlProvider.class);
        when(hashing.getUrlPathHelper()).thenReturn(new UrlPathHelper());
        when(hashing.getForLookupPath(anyString())).thenAnswer(call -> {
            String path = call.getArgument(0);
            asked.add(path);
            return path.replaceFirst("\\.(\\w+)$", "-HASH.$1");
        });
        MockHttpServletRequest request = new MockHttpServletRequest("GET", contextPath + "/page");
        request.setContextPath(contextPath);
        List<String> result = new ArrayList<>();
        new StaticLinkConfig().resourceUrlEncodingFilter().getFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            // What ResourceUrlProviderExposingInterceptor does on every request.
            ((HttpServletRequest) req).setAttribute("org.springframework.web.servlet.resource.ResourceUrlProvider", hashing);
            for (String link : links) {
                result.add(((HttpServletResponse) res).encodeURL(link));
            }
        });
        return result;
    }
}
