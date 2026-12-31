package com.hnp.backendofflinefirst.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.resource.ResourceUrlEncodingFilter;

import java.io.IOException;
import java.util.List;

/**
 * Puts the content hash into the links of static files, and leaves every other link alone.
 *
 * <p>Spring's own filter asks about every {@code @{...}} on a page whether it is a static file. For
 * {@code /log-sheets/12} the answer is found by looking for that name in every JAR on the class path, and a
 * miss is not remembered. A round of 300 assets has 900 such links, and a fifth of the time spent building
 * the page went there. Only a link into a folder of {@code static/} is asked about now.
 */
@Configuration
public class StaticLinkConfig {

    /** What {@code static/} holds, and the libraries of the {@code webjars}. */
    public static final List<String> STATIC_PATHS =
            List.of("/css/", "/js/", "/fonts/", "/vendor/", "/webjars/", "/favicon.png");

    /** Takes the place of Spring Boot's registration of the same filter, with its dispatcher types. */
    @Bean
    FilterRegistrationBean<ResourceUrlEncodingFilter> resourceUrlEncodingFilter() {
        FilterRegistrationBean<ResourceUrlEncodingFilter> registration =
                new FilterRegistrationBean<>(new StaticLinksOnly());
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
        return registration;
    }

    static boolean isStatic(String contextPath, String url) {
        return STATIC_PATHS.stream().anyMatch(path -> url.startsWith(contextPath + path));
    }

    static final class StaticLinksOnly extends ResourceUrlEncodingFilter {

        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (!(request instanceof HttpServletRequest http) || !(response instanceof HttpServletResponse plain)) {
                super.doFilter(request, response, chain);
                return;
            }
            String contextPath = http.getContextPath();
            super.doFilter(request, response, (wrappedRequest, encoding) -> chain.doFilter(wrappedRequest,
                    new HttpServletResponseWrapper((HttpServletResponse) encoding) {
                        @Override
                        public String encodeURL(String url) {
                            return isStatic(contextPath, url) ? super.encodeURL(url) : plain.encodeURL(url);
                        }
                    }));
        }
    }
}
