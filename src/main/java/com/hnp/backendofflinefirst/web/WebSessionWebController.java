package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.ListExportSupport;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.WebSessionService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Admin view over live web-panel (form-login) sessions: who is logged in, and expiring them. */
@Controller
@RequestMapping("/web-sessions")
@RequiredArgsConstructor
public class WebSessionWebController {

    private final WebSessionService webSessionService;
    private final ListExportSupport exportSupport;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/web-sessions')")
    public String list(HttpServletRequest request, Model model) {
        HttpSession session = request.getSession(false);
        String currentSessionId = session != null ? session.getId() : null;
        var sessions = webSessionService.listActiveSessions(currentSessionId);
        model.addAttribute("activePage", "web-sessions");
        model.addAttribute("sessions", sessions);
        model.addAttribute("activeCount", sessions.size());
        return "web-sessions";
    }

    /**
     * «خروجی اکسل» (roadmap §67): the live sessions the page lists. {@code شناسه} is the page's
     * digest of the session id — the raw id never leaves the server. An IP address is personal
     * data: the file needs exactly the page's authority, {@code GET:/web-sessions}, nothing more.
     */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/web-sessions')")
    public void export(HttpServletRequest request, HttpServletResponse response) throws IOException {
        HttpSession session = request.getSession(false);
        var sessions = webSessionService.listActiveSessions(session != null ? session.getId() : null);
        exportSupport.write(response, "web-sessions-export.xlsx", "web-sessions", new String[]{
                "شناسه", "کاربر", "نام کامل", "مرورگر / دستگاه", "IP", "ورود", "آخرین فعالیت", "نشست جاری"
        }, ListExportSupport.rows(exportSupport.capped(sessions), s -> new Object[]{
                s.shortKey(), s.username(), s.fullName(), s.userAgent(), s.ipAddress(),
                exportSupport.date(s.loginAt()), exportSupport.date(s.lastRequestAt()),
                ListExportSupport.yesNo(s.currentSession())
        }));
    }

    @PostMapping("/{key}/expire")
    @PreAuthorize("hasAuthority('POST:/web-sessions/{key}/expire')")
    public String expire(@PathVariable String key, RedirectAttributes ra) {
        try {
            webSessionService.expireByKey(key, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", FaMessages.webSessionExpired());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/web-sessions";
    }
}
