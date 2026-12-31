package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.captcha.service.CaptchaSettings;
import com.hnp.backendofflinefirst.domain.SignInScope;
import com.hnp.backendofflinefirst.otp.domain.OtpMessage;
import com.hnp.backendofflinefirst.otp.service.OtpSender;
import com.hnp.backendofflinefirst.otp.service.OtpSettingsService;
import com.hnp.backendofflinefirst.otp.service.OtpSignIn;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.UserService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.service.outbound.OutboundSecretCipher;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * «امنیت ورود»: where the captcha (V86) and the one-time code (V82) are asked, and for the code its
 * receiver, credential and text. The credential is never shown again.
 */
@Controller
@RequestMapping("/otp-settings")
@RequiredArgsConstructor
public class OtpSettingsWebController {

    /** What «ارسال آزمایشی» sends. No sign-in waits for it. */
    private static final String SAMPLE = "123456";

    private final OtpSettingsService settings;
    private final OtpSender sender;
    private final CaptchaSettings captcha;
    private final UserService userService;
    private final OutboundSecretCipher cipher;
    private final AlarmWebhookTargetPolicy targetPolicy;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/otp-settings')")
    public String page(Model model) {
        // After a refused save the form comes back with what was typed, except the credential.
        if (!model.containsAttribute("form")) {
            var current = settings.current();
            model.addAttribute("form", new OtpSettingsService.Form(current.getScope(), current.getUrl(),
                    current.getHeaderName(), null, current.getMessage() == null ? OtpMessage.DEFAULT : current.getMessage()));
        }
        var current = settings.current();
        model.addAttribute("activePage", "otp-settings");
        model.addAttribute("scopes", SignInScope.values());
        model.addAttribute("captchaAllowed", captcha.isAllowed());
        model.addAttribute("captchaScope", captcha.scope());
        model.addAttribute("otpAllowed", settings.isAllowed());
        model.addAttribute("savedScope", current.getScope());
        model.addAttribute("credentialStored", current.getHeaderValueEnc() != null);
        model.addAttribute("usersWithCode", settings.usersWithCode());
        model.addAttribute("minutes", OtpSignIn.VALID_MINUTES);
        model.addAttribute("maxMessage", OtpMessage.MAX_LENGTH);
        model.addAttribute("secretsKeyProblem", cipher.keyProblem());
        model.addAttribute("allowedHosts", targetPolicy.allowedHosts());
        return "otp-settings";
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/otp-settings')")
    public String save(@RequestParam(defaultValue = "NONE") SignInScope scope,
                       @RequestParam(required = false) String url,
                       @RequestParam(required = false) String headerName,
                       @RequestParam(required = false) String headerSecret,
                       @RequestParam(required = false) String message,
                       RedirectAttributes ra) {
        var form = new OtpSettingsService.Form(scope, url, headerName, headerSecret, message);
        try {
            settings.save(form, SecurityUtils.currentUserId(), System.currentTimeMillis());
            ra.addFlashAttribute("successMessage", "تنظیمات ورود با کد یک‌بارمصرف ذخیره شد.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            ra.addFlashAttribute("form", new OtpSettingsService.Form(scope, url, headerName, null, message));
        }
        return "redirect:/otp-settings";
    }

    @PostMapping("/captcha")
    @PreAuthorize("hasAuthority('POST:/otp-settings/captcha')")
    public String saveCaptcha(@RequestParam SignInScope scope, RedirectAttributes ra) {
        try {
            captcha.save(scope, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "تنظیم کپچای ورود ذخیره شد.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/otp-settings";
    }

    /** With the saved settings, wherever the code is asked, to the person who pressed it. */
    @PostMapping("/test")
    @PreAuthorize("hasAuthority('POST:/otp-settings/test')")
    public String test(RedirectAttributes ra) {
        User me = userService.findById(SecurityUtils.currentUserId()).orElseThrow();
        if (me.getPhoneNumber() == null && me.getEmail() == null) {
            ra.addFlashAttribute("errorMessage", "برای ارسال آزمایشی، اول شمارهٔ تماس یا ایمیل خودتان را در صفحهٔ کاربران ثبت کنید.");
            return "redirect:/otp-settings";
        }
        String problem = sender.send(me, SAMPLE, OtpSignIn.VALID_MINUTES);
        if (problem == null) {
            ra.addFlashAttribute("successMessage", "سامانهٔ پیام‌رسان پیام آزمایشی را پذیرفت. رسیدن آن را روی گوشی یا ایمیل خودتان ببینید.");
        } else {
            ra.addFlashAttribute("errorMessage", "پیام آزمایشی فرستاده نشد: " + ErrorTranslator.toFa(problem));
        }
        return "redirect:/otp-settings";
    }
}
