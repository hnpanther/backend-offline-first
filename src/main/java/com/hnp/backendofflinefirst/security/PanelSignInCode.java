package com.hnp.backendofflinefirst.security;

import com.hnp.backendofflinefirst.otp.domain.OtpChallenge;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.otp.service.OtpSignIn;
import com.hnp.backendofflinefirst.otp.service.OtpSignInException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.WebAttributes;
import org.springframework.security.web.authentication.AbstractAuthenticationProcessingFilter;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

import java.io.IOException;

/**
 * The panel's second step for a person with a one-time code (V82).
 *
 * <p>The password step ends as a refusal that carries the awaited sign-in, so nothing that follows a
 * sign-in has happened yet: the browser stays anonymous and the person's other session stays open.
 * The code is then an authentication of its own, through the same session rules (a new session id,
 * one session per person) and the same success handler as the form.
 */
public class PanelSignInCode extends AbstractHttpConfigurer<PanelSignInCode, HttpSecurity> {

    public static final String PAGE = "/login/otp";
    /** The awaited sign-in's id, in the anonymous session of the browser that typed the password. */
    public static final String SESSION_ATTRIBUTE = "otpChallengeId";
    public static final String PARAMETER = "otpCode";

    private final OtpSignIn otpSignIn;
    private final AppUserDetailsService users;
    private final AuthenticationSuccessHandler successHandler;

    public PanelSignInCode(OtpSignIn otpSignIn, AppUserDetailsService users, AuthenticationSuccessHandler successHandler) {
        this.otpSignIn = otpSignIn;
        this.users = users;
        this.successHandler = successHandler;
    }

    /** The password step: right for a person with a code is not signed in. */
    public AuthenticationManager afterPassword(AuthenticationManager passwords) {
        return attempt -> {
            Authentication accepted = passwords.authenticate(attempt);
            if (accepted.getPrincipal() instanceof AppUserDetails user && otpSignIn.isRequiredFor(user.getUser(), SignInChannel.PANEL)) {
                throw OtpSignInException.codeRequired(otpSignIn.start(user.getUser(), SignInChannel.PANEL, null));
            }
            return accepted;
        };
    }

    /** Where both steps go when they do not end in a session. */
    public static void failed(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        HttpSession session = request.getSession();
        String page = "/login?error";
        if (e instanceof OtpSignInException code) {
            switch (code.reason()) {
                case CODE_REQUIRED -> {
                    session.setAttribute(SESSION_ATTRIBUTE, code.challenge().id());
                    session.removeAttribute(WebAttributes.AUTHENTICATION_EXCEPTION);
                    response.sendRedirect(request.getContextPath() + PAGE);
                    return;
                }
                case WRONG_CODE -> page = PAGE + "?error";
                default -> session.removeAttribute(SESSION_ATTRIBUTE);
            }
        }
        session.setAttribute(WebAttributes.AUTHENTICATION_EXCEPTION, e);
        response.sendRedirect(request.getContextPath() + page);
    }

    @Override
    public void configure(HttpSecurity http) {
        CodeFilter filter = new CodeFilter();
        filter.setSessionAuthenticationStrategy(http.getSharedObject(SessionAuthenticationStrategy.class));
        filter.setSecurityContextRepository(http.getSharedObject(SecurityContextRepository.class));
        filter.setAuthenticationSuccessHandler(successHandler);
        filter.setAuthenticationFailureHandler(PanelSignInCode::failed);
        http.addFilterAfter(filter, UsernamePasswordAuthenticationFilter.class);
    }

    /** Not a bean: it answers requests, and Boot would register it for every path. */
    private final class CodeFilter extends AbstractAuthenticationProcessingFilter {

        private CodeFilter() {
            super(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, PAGE), attempt -> attempt);
        }

        @Override
        public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response) {
            HttpSession session = request.getSession(false);
            Object id = session == null ? null : session.getAttribute(SESSION_ATTRIBUTE);
            OtpChallenge done = otpSignIn.verify(id == null ? null : id.toString(), SignInChannel.PANEL,
                    request.getParameter(PARAMETER));
            session.removeAttribute(SESSION_ATTRIBUTE);
            // Read again: the account may have been closed while its code was on the way.
            AppUserDetails user = users.loadById(done.userId()).filter(AppUserDetails::isEnabled)
                    .orElseThrow(OtpSignInException::ended);
            UsernamePasswordAuthenticationToken signedIn =
                    UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities());
            signedIn.setDetails(authenticationDetailsSource.buildDetails(request));
            return signedIn;
        }
    }
}
