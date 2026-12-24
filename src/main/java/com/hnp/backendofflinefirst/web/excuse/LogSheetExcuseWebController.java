package com.hnp.backendofflinefirst.web.excuse;

import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseKind;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseReason;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseText;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries;
import com.hnp.backendofflinefirst.excuse.service.ExcuseEvents;
import com.hnp.backendofflinefirst.excuse.service.ExcuseReader;
import com.hnp.backendofflinefirst.excuse.service.RoundExcuses;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.LogSheetAccessService;
import com.hnp.backendofflinefirst.service.OperationalUnitScopeService;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.DateUtils;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * «عذر موجه» in the panel (V79): the queue, the events that excuse whole units, and the steps taken on a
 * round's own page. The authority opens the action; the unit is checked by the services, and a round is
 * always read through {@link LogSheetAccessService} first.
 */
@Controller
@RequiredArgsConstructor
public class LogSheetExcuseWebController {

    private static final int UNIT_OPTIONS = 50;

    private final ExcuseReader reader;
    private final RoundExcuses roundExcuses;
    private final ExcuseEvents events;
    private final LogSheetAccessService logSheetAccess;
    private final OperationalUnitRepository units;
    private final OperationalUnitScopeService unitScope;
    private final ListExportSupport exportSupport;
    private final DateUtils dateUtils;

    // ------------------------------------------------------------------ the queue

    @GetMapping("/log-sheet-excuses")
    @PreAuthorize("hasAuthority('GET:/log-sheet-excuses')")
    public String list(@RequestParam(required = false) String state, @RequestParam(required = false) String kind,
                       @RequestParam(required = false) String reason, @RequestParam(required = false) Long eventId,
                       @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size, Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        var rows = reader.list(filter(state, kind, reason, eventId, q), WebListSupport.unsortedPageable(page, pageSize));
        model.addAttribute("activePage", "log-sheet-excuses");
        model.addAttribute("rows", rows.getContent());
        model.addAttribute("waiting", reader.waiting());
        model.addAttribute("states", ExcuseState.values());
        model.addAttribute("kinds", ExcuseKind.values());
        model.addAttribute("reasons", ExcuseReason.values());
        model.addAttribute("stateFilter", state);
        model.addAttribute("kindFilter", kind);
        model.addAttribute("reasonFilter", reason);
        model.addAttribute("eventFilter", eventId);
        WebListSupport.addPagination(model, rows, q, page, pageSize);
        return "log-sheet-excuses";
    }

    @GetMapping("/log-sheet-excuses/export")
    @PreAuthorize("hasAuthority('GET:/log-sheet-excuses')")
    public void export(@RequestParam(required = false) String state, @RequestParam(required = false) String kind,
                       @RequestParam(required = false) String reason, @RequestParam(required = false) Long eventId,
                       @RequestParam(required = false) String q, HttpServletResponse response) throws IOException {
        var rows = reader.list(filter(state, kind, reason, eventId, q), exportSupport.unsorted());
        exportSupport.write(response, "log-sheet-excuses-export.xlsx", "excuses", new String[]{
                "شناسه", "شمارهٔ لاگ‌شیت", "لاگ‌شیت", "واحد", "مهلت", "نوع", "وضعیت", "دلیل", "توضیح", "منبع", "رویداد",
                "درخواست‌دهنده", "زمان ثبت", "زمان در دستگاه", "دارایی خوانده‌شده", "کل دارایی", "آخرین قرائت",
                "تصمیم‌گیرنده", "زمان تصمیم", "توضیح تصمیم", "تصمیم توسط خود درخواست‌دهنده"
        }, ListExportSupport.rows(rows, r -> new Object[]{
                r.id(), r.logSheetId(), r.templateName(), r.unitName(), exportSupport.date(r.dueAt()), r.kind().label(),
                r.state().label(), r.reason().label(), r.comment(), r.source().label(), r.eventTitle(), r.requestedBy(),
                exportSupport.date(r.requestedAt()), exportSupport.date(r.deviceAt()), r.assetsRead(), r.assetsTotal(),
                exportSupport.date(r.lastReadingAt()), r.decidedBy(), exportSupport.date(r.decidedAt()),
                r.decisionComment(), ListExportSupport.yesNo(r.selfDecided())}));
    }

    private static ExcuseQueries.Filter filter(String state, String kind, String reason, Long eventId, String q) {
        return new ExcuseQueries.Filter(named(ExcuseState.values(), state), named(ExcuseKind.values(), kind),
                named(ExcuseReason.values(), reason), eventId, WebListSupport.searchTerm(q));
    }

    /** An unknown filter value in the address is no filter, as on the other lists. */
    private static <E extends Enum<E>> E named(E[] values, String name) {
        return Arrays.stream(values).filter(value -> value.name().equals(name)).findFirst().orElse(null);
    }

    // ------------------------------------------------------------------ one round

    @PostMapping("/log-sheet-excuses")
    @PreAuthorize("hasAuthority('POST:/log-sheet-excuses')")
    public String record(@RequestParam Long logSheetId, @RequestParam(required = false) String reasonCode,
                         @RequestParam(required = false) String comment, RedirectAttributes ra) {
        logSheetAccess.requireVisibleLogSheet(logSheetId);
        roundExcuses.recordDecided(logSheetId, ExcuseText.typed(reasonCode, comment), SecurityUtils.currentUserId());
        return backToRound(logSheetId, "عذر این لاگ‌شیت ثبت و پذیرفته شد.", ra);
    }

    /** By the person holding the round; reuses the authority to complete it (security.md §4). */
    @PostMapping("/log-sheets/{id}/not-done")
    @PreAuthorize("hasAuthority('POST:/log-sheets/{id}/complete')")
    public String notDone(@PathVariable Long id, @RequestParam(required = false) String reasonCode,
                          @RequestParam(required = false) String comment, RedirectAttributes ra) {
        logSheetAccess.requireVisibleLogSheet(id);
        roundExcuses.notDone(id, ExcuseText.typed(reasonCode, comment), RoundExcuses.Speaker.web(SecurityUtils.currentUserId()));
        return backToRound(id, "دلیل انجام نشدن ثبت شد و منتظر تصمیم سرپرست است.", ra);
    }

    @PostMapping("/log-sheet-excuses/{id}/decide")
    @PreAuthorize("hasAuthority('POST:/log-sheet-excuses')")
    public String decide(@PathVariable Long id, @RequestParam Long logSheetId, @RequestParam boolean approve,
                         @RequestParam(required = false) String comment, RedirectAttributes ra) {
        logSheetAccess.requireVisibleLogSheet(logSheetId);
        roundExcuses.decide(id, approve, comment, SecurityUtils.currentUserId());
        return backToRound(logSheetId, approve ? "عذر پذیرفته شد." : "عذر رد شد.", ra);
    }

    @PostMapping("/log-sheet-excuses/{id}/withdraw")
    @PreAuthorize("hasAuthority('POST:/log-sheet-excuses')")
    public String withdraw(@PathVariable Long id, @RequestParam Long logSheetId,
                           @RequestParam(required = false) String comment, RedirectAttributes ra) {
        logSheetAccess.requireVisibleLogSheet(logSheetId);
        roundExcuses.withdraw(id, comment, SecurityUtils.currentUserId());
        return backToRound(logSheetId, "عذر این لاگ‌شیت برداشته شد.", ra);
    }

    private static String backToRound(Long sheetId, String message, RedirectAttributes ra) {
        ra.addFlashAttribute("successMessage", message);
        return "redirect:/log-sheets/" + sheetId;
    }

    // ------------------------------------------------------------------ events

    @GetMapping("/log-sheet-excuse-events")
    @PreAuthorize("hasAuthority('GET:/log-sheet-excuses')")
    public String events(@RequestParam(defaultValue = "0") int page, @RequestParam(required = false) Integer size, Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        var rows = reader.events(WebListSupport.unsortedPageable(page, pageSize));
        model.addAttribute("activePage", "log-sheet-excuses");
        model.addAttribute("rows", rows.getContent());
        model.addAttribute("reasons", ExcuseReason.values());
        model.addAttribute("now", System.currentTimeMillis());
        WebListSupport.addPagination(model, rows, null, page, pageSize);
        return "log-sheet-excuse-events";
    }

    @GetMapping("/log-sheet-excuse-events/export")
    @PreAuthorize("hasAuthority('GET:/log-sheet-excuses')")
    public void exportEvents(HttpServletResponse response) throws IOException {
        exportSupport.write(response, "log-sheet-excuse-events-export.xlsx", "events", new String[]{
                "شناسه", "عنوان", "دلیل", "توضیح", "از", "تا", "واحدها", "توقف تولید", "لاگ‌شیت موجه‌شده", "نوبت صادرنشده",
                "ثبت‌کننده", "زمان ثبت", "لغو", "لغوکننده", "دلیل لغو"
        }, ListExportSupport.rows(reader.events(exportSupport.unsorted()), e -> new Object[]{
                e.id(), e.title(), e.reason().label(), e.comment(), exportSupport.date(e.fromAt()), exportSupport.date(e.toAt()),
                e.units(), ListExportSupport.yesNo(e.suspendGeneration()), e.excused(), e.skippedRuns(), e.createdBy(),
                exportSupport.date(e.createdAt()), exportSupport.date(e.cancelledAt()), e.cancelledBy(), e.cancelComment()}));
    }

    @PostMapping("/log-sheet-excuse-events")
    @PreAuthorize("hasAuthority('POST:/log-sheet-excuse-events')")
    public String recordEvent(@RequestParam(required = false) String title, @RequestParam(required = false) String reasonCode,
                              @RequestParam(required = false) String comment, @RequestParam(required = false) String fromAt,
                              @RequestParam(required = false) String toAt, @RequestParam(required = false) Set<Long> unitIds,
                              @RequestParam(defaultValue = "false") boolean suspendGeneration, RedirectAttributes ra) {
        int excused = events.record(new ExcuseEvents.NewEvent(title, reasonCode, comment, dateUtils.parseInput(fromAt),
                dateUtils.parseInput(toAt), suspendGeneration, unitIds), SecurityUtils.currentUserId());
        return backToEvents("رویداد ثبت شد و " + excused + " لاگ‌شیت منقضی موجه شد.", ra);
    }

    @PostMapping("/log-sheet-excuse-events/{id}/end")
    @PreAuthorize("hasAuthority('POST:/log-sheet-excuse-events')")
    public String changeEnd(@PathVariable Long id, @RequestParam(required = false) String toAt, RedirectAttributes ra) {
        events.changeEnd(id, dateUtils.parseInput(toAt), SecurityUtils.currentUserId());
        return backToEvents("پایان رویداد تغییر کرد و لاگ‌شیت‌ها با بازهٔ جدید سنجیده شدند.", ra);
    }

    @PostMapping("/log-sheet-excuse-events/{id}/cancel")
    @PreAuthorize("hasAuthority('POST:/log-sheet-excuse-events')")
    public String cancelEvent(@PathVariable Long id, @RequestParam(required = false) String comment, RedirectAttributes ra) {
        events.cancel(id, comment, SecurityUtils.currentUserId());
        return backToEvents("رویداد لغو شد و عذرهای آن برداشته شد.", ra);
    }

    private static String backToEvents(String message, RedirectAttributes ra) {
        ra.addFlashAttribute("successMessage", message);
        return "redirect:/log-sheet-excuse-events";
    }

    /** Units the reader may record an event for: the branch they supervise, or every unit. */
    @GetMapping("/log-sheet-excuse-events/options/units")
    @PreAuthorize("hasAuthority('POST:/log-sheet-excuse-events')")
    @ResponseBody
    public List<SelectOptionDto> unitOptions(@RequestParam(required = false) String q) {
        String text = WebListSupport.searchTerm(q);
        Set<Long> supervised = SecurityUtils.isUnitScopedOnly()
                ? unitScope.getSupervisorScopeUnitIds(SecurityUtils.currentUserId()) : null;
        return units.findAll().stream()
                .filter(unit -> supervised == null || supervised.contains(unit.getId()))
                .filter(unit -> text == null || contains(unit.getName(), text) || contains(unit.getCode(), text))
                .sorted(java.util.Comparator.comparing(unit -> String.valueOf(unit.getName())))
                .limit(UNIT_OPTIONS)
                .map(unit -> SelectOptionDto.of(String.valueOf(unit.getId()), unit.getName() + " (" + unit.getCode() + ")"))
                .toList();
    }

    private static boolean contains(String value, String text) {
        return value != null && value.toLowerCase(java.util.Locale.ROOT).contains(text.toLowerCase(java.util.Locale.ROOT));
    }
}
