package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.entity.AuditLog;
import com.hnp.backendofflinefirst.repository.AuditLogRepository;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/audit-logs")
@RequiredArgsConstructor
public class AuditLogWebController {

    private final AuditLogRepository auditLogRepository;
    private final ListExportSupport exportSupport;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/audit-logs')")
    public String list(@RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        var result = query(q, WebListSupport.pageable(page, pageSize));
        model.addAttribute("activePage", "audit-logs");
        model.addAttribute("logs", result.getContent());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        return "audit-logs";
    }

    /**
     * «خروجی اکسل» (roadmap §67): the page's own query with its search and order, every page of
     * it up to the export ceiling. {@code changes} is written as one line per field, cut at the
     * cell limit; reusing {@code GET:/audit-logs}, as every export reuses its list's authority.
     */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/audit-logs')")
    public void export(@RequestParam(required = false) String q, HttpServletResponse response) throws IOException {
        Page<AuditLog> logs = query(q, exportSupport.newestFirst());
        exportSupport.write(response, "audit-logs-export.xlsx", "audit", new String[]{
                "شناسه", "زمان", "کاربر", "عملیات", "موجودیت", "شناسهٔ موجودیت", "منبع", "شناسهٔ درخواست", "تغییرات"
        }, ListExportSupport.rows(logs, row -> new Object[]{
                row.getId(),
                exportSupport.date(row.getRecordedAt()),
                row.getActorUsername(),
                row.getAction() == null ? "" : row.getAction().name(),
                row.getEntityType(),
                row.getEntityId(),
                row.getSource(),
                row.getRequestId(),
                changesText(row.getChanges())
        }));
    }

    private Page<AuditLog> query(String q, Pageable pageable) {
        return WebListSupport.pagedList(q, pageable, auditLogRepository::findAll, auditLogRepository::search);
    }

    /** One line per changed field, «field: old → new», as the page lists them. */
    static String changesText(List<Map<String, String>> changes) {
        if (changes == null || changes.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (Map<String, String> change : changes) {
            if (change == null) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append('\n');
            }
            out.append(nullToEmpty(change.get("field"))).append(": ")
                    .append(nullToEmpty(change.get("oldValue"))).append(" → ")
                    .append(nullToEmpty(change.get("newValue")));
        }
        return out.toString();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
