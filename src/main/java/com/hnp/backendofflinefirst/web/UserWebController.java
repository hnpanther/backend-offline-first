package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.dto.ImportResult;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserAuthType;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.otp.service.OtpSettingsService;
import com.hnp.backendofflinefirst.service.ExcelExportService;
import com.hnp.backendofflinefirst.service.ExcelImportService;
import com.hnp.backendofflinefirst.service.RoleService;
import com.hnp.backendofflinefirst.service.UserService;
import com.hnp.backendofflinefirst.service.UserUnitMembershipService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.ui.ImportWebSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserWebController {

    private final UserService userService;
    private final UserRepository userRepository;
    private final RoleService roleService;
    private final UserUnitMembershipService userUnitMembershipService;
    private final ExcelImportService excelImportService;
    private final ExcelExportService excelExportService;
    private final OtpSettingsService otpSettings;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/users')")
    public String list(@RequestParam(required = false) Long editId,
                       @RequestParam(required = false) Long changePasswordId,
                       @RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Pageable pageable = WebListSupport.pageable(page, pageSize);
        var result = WebListSupport.pagedList(q, pageable,
                userRepository::findAll,
                userRepository::search);
        model.addAttribute("activePage", "users");
        model.addAttribute("users", result.getContent());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        model.addAttribute("roles", roleService.findAllRoles());
        model.addAttribute("otpSwitchedOn", otpSettings.isEnabled());
        model.addAttribute("otpScopeLabel", otpSettings.current().getScope().getLabel());
        model.addAttribute("authTypes", UserAuthType.values());
        model.addAttribute("userRoleLabels", buildUserRoleLabels(result.getContent()));
        // Which operational units each person belongs to, and as what. Three queries for
        // the whole page, keyed by user id — every id asked for is a key, so the template
        // indexes it without a null check (SpEL throws on a null map index).
        model.addAttribute("userUnitMemberships", userUnitMembershipService.findForUsers(
                result.getContent().stream().map(com.hnp.backendofflinefirst.entity.User::getId).toList()));
        // Ids on this page that cannot be deleted because doing so would leave the system with
        // no administrator. Two queries for the page; it used to be two per row, because
        // isLastActiveAdministrator asks per user.
        model.addAttribute("undeletableUserIds", userService.lastActiveAdministratorIds(
                result.getContent().stream().map(User::getId).toList()));

        if (editId != null) {
            userService.findById(editId).ifPresent(u -> {
                model.addAttribute("editEntity", u);
                model.addAttribute("selectedRoleIds", roleService.getRoleIdsForUser(u.getId()));
            });
        }
        if (changePasswordId != null) {
            userService.findById(changePasswordId).ifPresent(u -> model.addAttribute("passwordEntity", u));
        }
        return "users";
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/users')")
    public void export(HttpServletResponse response) throws IOException {
        excelExportService.exportUsers(response);
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('POST:/users/import')")
    public String importExcel(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        try {
            ImportResult result = excelImportService.importUsers(file);
            ImportWebSupport.applyImportResult(result, ra);
        } catch (Exception e) {
            ImportWebSupport.applyFileError(e, ra);
        }
        return "redirect:/users";
    }

    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('GET:/users/import-template')")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        // Column order must stay in lock-step with ExcelImportService.importUsers and the
        // modal prose in users.html — see the Excel layout rules in AGENTS.md.
        //
        // orgUnit, orgPosition (and email, otpEnabled — V82) were **appended**, not slotted in beside `shift` where they
        // belong logically. Anything inserted mid-layout silently shifts every later column of
        // a file an administrator already had: their `password` would be read as `orgUnit` and
        // their `roleCodes` as `active`, and the import would report success. Appending keeps
        // every previously downloaded template importable.
        ExcelUtils.writeTemplate(response, "users-template.xlsx",
                new String[]{"username", "personnelCode", "fullName", "nationalCode", "phoneNumber", "nfcTag",
                        "shift", "password", "authType", "active", "roleCodes", "orgUnit", "orgPosition",
                        "email", "otpEnabled"});
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/users')")
    public String create(@RequestParam String username,
                         @RequestParam(required = false) String fullName,
                         @RequestParam(required = false) String personnelCode,
                         @RequestParam(required = false) String shift,
                         @RequestParam(required = false) String nationalCode,
                         @RequestParam(required = false) String phoneNumber,
                         @RequestParam(required = false) String email,
                         @RequestParam(defaultValue = "false") boolean otpEnabled,
                         @RequestParam(required = false) String nfcTagId,
                         @RequestParam(required = false) String orgUnit,
                         @RequestParam(required = false) String orgPosition,
                         @RequestParam(required = false) String password,
                         @RequestParam(defaultValue = "LOCAL") String authType,
                         @RequestParam(defaultValue = "false") boolean active,
                         @RequestParam(required = false) List<Long> roleIds,
                         RedirectAttributes ra) {
        try {
            userService.create(username, fullName, personnelCode, shift, nationalCode, phoneNumber, email, otpEnabled, nfcTagId,
                    orgUnit, orgPosition, password, UserService.parseAuthType(authType), active, roleIds);
            ra.addFlashAttribute("successMessage", FaMessages.userCreated());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/users";
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/users/{id}')")
    public String update(@PathVariable Long id,
                         @RequestParam String username,
                         @RequestParam(required = false) String fullName,
                         @RequestParam(required = false) String personnelCode,
                         @RequestParam(required = false) String shift,
                         @RequestParam(required = false) String nationalCode,
                         @RequestParam(required = false) String phoneNumber,
                         @RequestParam(required = false) String email,
                         @RequestParam(defaultValue = "false") boolean otpEnabled,
                         @RequestParam(required = false) String nfcTagId,
                         @RequestParam(required = false) String orgUnit,
                         @RequestParam(required = false) String orgPosition,
                         @RequestParam(defaultValue = "LOCAL") String authType,
                         @RequestParam(defaultValue = "false") boolean active,
                         @RequestParam(required = false) List<Long> roleIds,
                         RedirectAttributes ra) {
        try {
            UserService.UserUpdateOutcome outcome = userService.update(
                    id, username, fullName, personnelCode, shift, nationalCode, phoneNumber, email, otpEnabled, nfcTagId,
                    orgUnit, orgPosition, UserService.parseAuthType(authType), active, roleIds);
            ra.addFlashAttribute("successMessage", outcome.deactivated()
                    ? FaMessages.userDeactivatedAndSessionsClosed(
                            outcome.revokedApiSessions(), outcome.expiredWebSessions())
                    : FaMessages.userUpdated());
            // A role change does NOT log the user out — see UserService.update for why. Saying
            // so here is the whole of the contract: an administrator who needs it immediate has
            // to revoke the sessions, and this is the only moment they will think to.
            if (outcome.needsSessionWarning()) {
                ra.addFlashAttribute("warningMessage", FaMessages.rolesChangedWebSessionStillOpen());
            }
            // IllegalStateException covers "you just deactivated, or un-admined, the last
            // administrator" — a 500 white page there would be the worst possible feedback.
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/users";
    }

    @PostMapping("/{id}/change-password")
    @PreAuthorize("hasAuthority('POST:/users/{id}/change-password')")
    public String changePassword(@PathVariable Long id,
                                 @RequestParam String newPassword,
                                 @RequestParam String confirmPassword,
                                 RedirectAttributes ra) {
        if (!newPassword.equals(confirmPassword)) {
            ra.addFlashAttribute("errorMessage", FaMessages.passwordMismatch());
            return "redirect:/users?changePasswordId=" + id;
        }
        if (newPassword.length() < UserService.MIN_PASSWORD_LENGTH) {
            ra.addFlashAttribute("errorMessage", FaMessages.passwordTooShort());
            return "redirect:/users?changePasswordId=" + id;
        }
        try {
            userService.changePassword(id, newPassword);
            ra.addFlashAttribute("successMessage", FaMessages.passwordChanged());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/users";
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/users/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try {
            userService.delete(id);
            ra.addFlashAttribute("successMessage", FaMessages.userDeleted());
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/users";
    }

    /**
     * The roles column, for the rows actually on the page.
     *
     * <p>Two things changed here. It used to call {@code userService.findAll()} and build labels
     * for every user in the system to render one page of them; and it asked
     * {@code getRoleIdsForUser} per user, which is one query each. Both are now scoped and
     * batched — three queries for the page, whatever its size.
     *
     * <p>A user with no roles is absent from the grouped map, so it maps to an empty string, which
     * the template already renders as «—».
     */
    private java.util.Map<Long, String> buildUserRoleLabels(java.util.List<User> pageUsers) {
        var roleNames = roleService.roleNameById();
        var roleIdsByUser = roleService.roleIdsByUserId(
                pageUsers.stream().map(User::getId).toList());
        return pageUsers.stream().collect(Collectors.toMap(
                User::getId,
                u -> roleIdsByUser.getOrDefault(u.getId(), java.util.List.of()).stream()
                        .map(roleNames::get)
                        .filter(n -> n != null)
                        .collect(Collectors.joining("، "))
        ));
    }
}
