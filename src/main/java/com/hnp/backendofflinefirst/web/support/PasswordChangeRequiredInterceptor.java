package com.hnp.backendofflinefirst.web.support;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Set;

/**
 * Keeps a panel session on the password page until its user chooses a new password (issue R-12).
 *
 * <p>The login handler marks the session when the account is flagged {@code must_change_password}.
 * After that, every panel request other than the password page, sign-out and the error page is
 * redirected there. The mark lives in the session rather than being read from the database on each
 * request: the flag can only be cleared by a password change, and that change removes the mark in
 * the same request. So a page costs no extra query, and the measured per-page query counts in
 * {@code performance.md} are unchanged.
 *
 * <p>Registered for panel paths only, in {@code WebMvcConfig}. The tablet API is stateless and
 * refuses a flagged account at login instead.
 */
@Component
public class PasswordChangeRequiredInterceptor implements HandlerInterceptor {

    /** Session attribute set at login for a flagged account; removed by a successful change. */
    public static final String SESSION_ATTRIBUTE = "passwordChangeRequired";

    /** The one page a flagged session may open. */
    public static final String PASSWORD_PAGE = "/account/password";

    private static final Set<String> ALLOWED = Set.of(PASSWORD_PAGE, "/logout", "/login", "/error");

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        HttpSession session = request.getSession(false);
        if (session == null || !Boolean.TRUE.equals(session.getAttribute(SESSION_ATTRIBUTE))) {
            return true;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (ALLOWED.contains(path)) {
            return true;
        }
        response.sendRedirect(request.getContextPath() + PASSWORD_PAGE);
        return false;
    }
}
