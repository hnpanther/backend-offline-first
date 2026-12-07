package com.hnp.backendofflinefirst.config;

import com.hnp.backendofflinefirst.web.support.ListStateRedirectInterceptor;
import com.hnp.backendofflinefirst.web.support.PasswordChangeRequiredInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * MVC wiring for the admin web panel.
 *
 * <p>Deliberately scoped away from {@code /api/**}: the mobile API is stateless JSON and returns
 * no views at all, so nothing here can reach it. Keeping the exclusion explicit rather than
 * relying on that is the point — an interceptor that quietly started applying to the sync
 * endpoints would be a bad day.
 */
@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    /** Static assets the login and password pages need before anything else is allowed. */
    private static final String[] STATIC_PATHS = {
            "/css/**", "/js/**", "/fonts/**", "/vendor/**", "/webjars/**", "/favicon.png"
    };

    private final ListStateRedirectInterceptor listStateRedirectInterceptor;
    private final PasswordChangeRequiredInterceptor passwordChangeRequiredInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(listStateRedirectInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns("/api/**", "/actuator/**");
        registry.addInterceptor(passwordChangeRequiredInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns("/api/**", "/integration/**", "/actuator/**")
                .excludePathPatterns(STATIC_PATHS);
    }
}
