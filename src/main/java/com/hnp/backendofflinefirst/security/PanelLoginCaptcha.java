package com.hnp.backendofflinefirst.security;

import com.hnp.backendofflinefirst.captcha.service.CaptchaException;
import com.hnp.backendofflinefirst.captcha.service.CaptchaGate;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * The picture on the panel's login page: checked before the password filter, so a wrong one never
 * reaches the password.
 *
 * <p>Not a bean: it answers requests, and Boot would register it for every path.
 */
public class PanelLoginCaptcha extends OncePerRequestFilter {

    public static final String IMAGE_PATH = "/login/captcha";
    /** The picture on the page this browser has open; a second tab replaces it. */
    public static final String SESSION_ATTRIBUTE = "loginCaptchaId";
    /** The name that was typed beside a wrong picture, given back once so it is not typed twice. */
    public static final String TYPED_NAME = "loginCaptchaTypedName";
    public static final String PARAMETER = "captchaAnswer";
    private static final int MAX_NAME = 100;

    private final RequestMatcher passwordStep = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/login");
    private final CaptchaGate gate;

    public PanelLoginCaptcha(CaptchaGate gate) {
        this.gate = gate;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !passwordStep.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        Object id = session == null ? null : session.getAttribute(SESSION_ATTRIBUTE);
        try {
            gate.check(SignInChannel.PANEL, id == null ? null : id.toString(), request.getParameter(PARAMETER));
        } catch (CaptchaException e) {
            String name = request.getParameter("username");
            if (name != null && name.length() <= MAX_NAME) {
                request.getSession().setAttribute(TYPED_NAME, name);
            }
            PanelSignInCode.failed(request, response, e);
            return;
        } finally {
            if (session != null && id != null) {
                session.removeAttribute(SESSION_ATTRIBUTE);
            }
        }
        chain.doFilter(request, response);
    }
}
