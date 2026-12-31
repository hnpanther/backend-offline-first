package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.captcha.domain.IssuedCaptcha;
import com.hnp.backendofflinefirst.captcha.service.CaptchaException;
import com.hnp.backendofflinefirst.captcha.service.CaptchaGate;
import com.hnp.backendofflinefirst.otp.domain.OtpChallenge;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.otp.service.OtpSignIn;
import com.hnp.backendofflinefirst.otp.service.OtpSignInException;
import com.hnp.backendofflinefirst.security.AppAuthenticationProvider;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.AppUserDetailsService;
import com.hnp.backendofflinefirst.security.ClientAddressResolver;
import com.hnp.backendofflinefirst.security.PanelLoginCaptcha;
import com.hnp.backendofflinefirst.security.PanelSignInCode;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.web.WebAttributes;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.io.IOException;

@Controller
@RequiredArgsConstructor
public class LoginController {

    private final OtpSignIn otpSignIn;
    private final AppUserDetailsService users;
    private final CaptchaGate captchaGate;
    private final ClientAddressResolver clientAddressResolver;

    /** The picture of the login page, and the only thing that knows which one this browser has open. */
    @GetMapping(PanelLoginCaptcha.IMAGE_PATH)
    public ResponseEntity<byte[]> captcha(HttpServletRequest request) {
        if (!captchaGate.isAsked(SignInChannel.PANEL)) {
            return ResponseEntity.notFound().build();
        }
        IssuedCaptcha fresh = captchaGate.issue(SignInChannel.PANEL, clientAddressResolver.resolve(request));
        request.getSession().setAttribute(PanelLoginCaptcha.SESSION_ATTRIBUTE, fresh.id());
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore()).body(fresh.png());
    }

    @GetMapping("/login")
    public String login(HttpServletRequest request, Model model) {
        HttpSession session = request.getSession(false);
        model.addAttribute("captchaAsked", captchaGate.isAsked(SignInChannel.PANEL));
        if (session != null) {
            model.addAttribute("typedName", session.getAttribute(PanelLoginCaptcha.TYPED_NAME));
            session.removeAttribute(PanelLoginCaptcha.TYPED_NAME);
            Object lastException = session.getAttribute(WebAttributes.AUTHENTICATION_EXCEPTION);
            // Only a few reasons are surfaced specifically — the lockout, and the directory being
            // unreachable, which tells a HYBRID operator to use the local password instead. Other
            // failures (bad password, disabled account) keep the generic message in login.html to
            // avoid revealing account state to a caller who may not even own the username.
            if (lastException instanceof LockedException lockedException) {
                model.addAttribute("loginErrorMessage", ErrorTranslator.toFa(lockedException.getMessage()));
            } else if (lastException instanceof OtpSignInException code) {
                // The password was right, so this tells the person at the keyboard nothing about others.
                model.addAttribute("loginErrorMessage", ErrorTranslator.toFa(code.getMessage()));
            } else if (lastException instanceof CaptchaException captcha) {
                // About the picture only: the password was not looked at.
                model.addAttribute("loginErrorMessage", ErrorTranslator.toFa(captcha.getMessage()));
            } else if (isDirectoryUnavailable(lastException)) {
                model.addAttribute("loginErrorMessage",
                        ErrorTranslator.toFa(AppAuthenticationProvider.DIRECTORY_UNAVAILABLE));
            }
            session.removeAttribute(WebAttributes.AUTHENTICATION_EXCEPTION);
        }
        return "login";
    }

    /** Where the one-time code is typed; its POST is {@link PanelSignInCode}'s. */
    @GetMapping(PanelSignInCode.PAGE)
    public String code(HttpServletRequest request, HttpServletResponse response, Model model) throws IOException {
        HttpSession session = request.getSession(false);
        Object id = session == null ? null : session.getAttribute(PanelSignInCode.SESSION_ATTRIBUTE);
        if (id == null) {
            return "redirect:/login";
        }
        try {
            OtpChallenge waiting = otpSignIn.find(id.toString(), SignInChannel.PANEL);
            long now = System.currentTimeMillis();
            model.addAttribute("sentTo", waiting.sentTo());
            model.addAttribute("validSeconds", Math.max(0, (waiting.expiresAt() - now) / 1000));
            model.addAttribute("resendSeconds", Math.max(0, (waiting.resendAt() - now + 999) / 1000));
        } catch (OtpSignInException e) {
            PanelSignInCode.failed(request, response, e);
            return null;
        }
        Object last = session.getAttribute(WebAttributes.AUTHENTICATION_EXCEPTION);
        if (last instanceof OtpSignInException e) {
            model.addAttribute("codeError", ErrorTranslator.toFa(e.getMessage()));
        }
        session.removeAttribute(WebAttributes.AUTHENTICATION_EXCEPTION);
        return "login-otp";
    }

    @PostMapping(PanelSignInCode.PAGE + "/resend")
    public String resendCode(HttpServletRequest request, HttpServletResponse response) throws IOException {
        HttpSession session = request.getSession(false);
        Object id = session == null ? null : session.getAttribute(PanelSignInCode.SESSION_ATTRIBUTE);
        if (id == null) {
            return "redirect:/login";
        }
        try {
            OtpChallenge waiting = otpSignIn.find(id.toString(), SignInChannel.PANEL);
            otpSignIn.resend(waiting.id(), SignInChannel.PANEL, users.loadById(waiting.userId())
                    .filter(AppUserDetails::isEnabled).orElseThrow(OtpSignInException::ended).getUser());
            return "redirect:" + PanelSignInCode.PAGE + "?resent";
        } catch (OtpSignInException e) {
            if (e.reason() == OtpSignInException.Reason.ENDED) {
                PanelSignInCode.failed(request, response, e);
                return null;
            }
            // The code already sent still works, so the page stays.
            session.setAttribute(WebAttributes.AUTHENTICATION_EXCEPTION, e);
            return "redirect:" + PanelSignInCode.PAGE + "?error";
        }
    }

    /**
     * Matched on the exact message, not the type: {@code InternalAuthenticationServiceException}
     * is a subclass, and its message is whatever the database or JNDI threw — never something to
     * print on a public page.
     */
    private static boolean isDirectoryUnavailable(Object exception) {
        return exception instanceof AuthenticationServiceException e
                && AppAuthenticationProvider.DIRECTORY_UNAVAILABLE.equals(e.getMessage());
    }
}
