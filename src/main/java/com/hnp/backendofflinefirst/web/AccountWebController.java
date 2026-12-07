package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.entity.UserAuthType;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.UserService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.web.support.PasswordChangeRequiredInterceptor;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The signed-in user's own password (issue R-12).
 *
 * <p>Open to every signed-in user, with no permission code of its own: it can change only the
 * caller's password, and only after the current one is typed again. It is also the one page a
 * session flagged by {@link PasswordChangeRequiredInterceptor} may open. Active Directory accounts
 * have no local password and are told so.
 */
@Controller
@RequestMapping(PasswordChangeRequiredInterceptor.PASSWORD_PAGE)
@RequiredArgsConstructor
public class AccountWebController {

    private final UserService userService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public String form(HttpSession session, Model model) {
        model.addAttribute("passwordChangeRequired",
                Boolean.TRUE.equals(session.getAttribute(PasswordChangeRequiredInterceptor.SESSION_ATTRIBUTE)));
        model.addAttribute("minPasswordLength", UserService.MIN_PASSWORD_LENGTH);
        model.addAttribute("localPassword", hasLocalPassword());
        return "account-password";
    }

    /** An Active Directory account signs in against the domain and has nothing to change here. */
    private static boolean hasLocalPassword() {
        return !(SecurityContextHolder.getContext().getAuthentication() != null
                && SecurityContextHolder.getContext().getAuthentication().getPrincipal() instanceof AppUserDetails user
                && user.getUser() != null
                && user.getUser().getAuthType() == UserAuthType.ACTIVE_DIRECTORY);
    }

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    public String change(@RequestParam String currentPassword,
                         @RequestParam String newPassword,
                         @RequestParam String confirmPassword,
                         HttpSession session,
                         RedirectAttributes ra) {
        if (!newPassword.equals(confirmPassword)) {
            ra.addFlashAttribute("errorMessage", FaMessages.passwordMismatch());
            return "redirect:" + PasswordChangeRequiredInterceptor.PASSWORD_PAGE;
        }
        if (newPassword.length() < UserService.MIN_PASSWORD_LENGTH) {
            ra.addFlashAttribute("errorMessage", FaMessages.passwordTooShort());
            return "redirect:" + PasswordChangeRequiredInterceptor.PASSWORD_PAGE;
        }
        try {
            userService.changeOwnPassword(SecurityUtils.currentUserId(), currentPassword, newPassword);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:" + PasswordChangeRequiredInterceptor.PASSWORD_PAGE;
        }
        session.removeAttribute(PasswordChangeRequiredInterceptor.SESSION_ATTRIBUTE);
        ra.addFlashAttribute("successMessage", FaMessages.passwordChanged());
        return "redirect:" + SecurityUtils.homePath();
    }
}
