package com.hnp.backendofflinefirst.util;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssignmentType;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.AssetScanMode;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseKind;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Thymeleaf helper for rendering log-sheet enums as Persian labels/badges. */
@Component("logSheetView")
public class LogSheetViewHelper {

    public String statusLabel(LogSheetStatus status) {
        if (status == null) return "—";
        return switch (status) {
            case PENDING -> "در انتظار پیک‌آپ";
            case ASSIGNED -> "انتساب‌شده";
            case IN_PROGRESS -> "در حال انجام";
            case SUBMITTED -> "تکمیل‌شده";
            case APPROVED -> "تأییدشده";
            case VOIDED -> "ابطال‌شده";
            case EXPIRED -> "منقضی";
            case CANCELLED -> "لغو‌شده";
        };
    }

    /** What an excuse says about a round, in the words of every list and page; null when there is none. */
    public String excuseLabel(ExcuseKind kind, ExcuseState state) {
        if (kind == null || state == null || state == ExcuseState.WITHDRAWN) return null;
        boolean unfinished = kind == ExcuseKind.UNFINISHED;
        return switch (state) {
            case REQUESTED -> unfinished ? "ناتمام، در انتظار سرپرست" : "عذر، در انتظار سرپرست";
            case APPROVED -> unfinished ? "ناتمامِ موجه" : "موجه";
            case REJECTED -> unfinished ? "ناتمام، عذر رد شد" : "عذر رد شد";
            case WITHDRAWN -> null;
        };
    }

    public String excuseBadge(ExcuseState state) {
        if (state == null) return "bg-secondary";
        return switch (state) {
            case REQUESTED -> "bg-warning text-dark";
            case APPROVED -> "bg-info text-dark";
            case REJECTED -> "bg-danger";
            case WITHDRAWN -> "bg-secondary";
        };
    }

    public String statusBadge(LogSheetStatus status) {
        if (status == null) return "bg-secondary";
        return switch (status) {
            case PENDING -> "bg-warning text-dark";
            case ASSIGNED -> "bg-info text-dark";
            case IN_PROGRESS -> "bg-primary";
            case SUBMITTED -> "bg-success";
            // A darker green than SUBMITTED, not a different hue: approval is the same work one
            // step further along, and a colour from another family would read as another kind of
            // outcome.
            case APPROVED -> "bg-success-dark";
            case VOIDED -> "bg-dark";
            case EXPIRED -> "bg-danger";
            case CANCELLED -> "bg-secondary";
        };
    }

    public String assignmentLabel(AssignmentType type) {
        if (type == null) return "—";
        return switch (type) {
            case SELF_CLAIMED -> "پیک‌آپ توسط اپراتور";
            case SUPERVISOR_ASSIGNED -> "انتساب توسط سرپرست";
        };
    }

    public String actionLabel(LogSheetActionType action) {
        if (action == null) return "—";
        return switch (action) {
            case GENERATE -> "تولید";
            case CLAIM -> "پیک‌آپ";
            case RELEASE -> "برگرداندن";
            case ASSIGN -> "انتساب";
            case REASSIGN -> "بازانتساب";
            case TAKEOVER -> "تصاحب توسط سرپرست";
            case EXTEND -> "تمدید مهلت";
            case ADMIN_REOPEN -> "باز کردن مجدد";
            case APPROVE -> "تأیید";
            case UNAPPROVE -> "لغو تأیید";
            case VOID -> "ابطال";
            case UNVOID -> "لغو ابطال";
            case CANCEL -> "لغو کار";
            case START -> "شروع";
            case COMPLETE -> "تکمیل";
            case SUBMIT -> "ارسال/سینک";
            case EXPIRE -> "انقضا";
            case SUPERSEDE -> "ابطال (تکمیل توسط دیگری)";
            case ACCEPT_SUBMISSION -> "پذیرش به‌عنوان ثبت اصلی";
            case READING_DECISION -> "بررسی ثبت یک تجهیز";
            case EXCUSE_REQUEST -> "اعلام عذر";
            case EXCUSE_APPROVE -> "پذیرش عذر";
            case EXCUSE_REJECT -> "رد عذر";
            case EXCUSE_WITHDRAW -> "برداشتن عذر";
            case EXTERNAL_REQUEST -> "درخواست به سامانهٔ دیگر";
        };
    }

    /**
     * How a round identifies its assets, in words.
     *
     * <p>Null is read as NFC, the same way the enum reads it: every round raised before V11 was
     * an NFC round, and describing one as «نامشخص» would invent a doubt that does not exist.
     */
    public String scanModeLabel(AssetScanMode mode) {
        return switch (AssetScanMode.orDefault(mode)) {
            case NFC -> "اسکن تگ NFC";
            case QR -> "اسکن QR Code";
            case NFC_OR_QR -> "اسکن NFC یا QR Code";
            case NONE -> "بدون اسکن — انتخاب دارایی توسط اپراتور";
        };
    }

    public String entrySourceLabel(LogSheetEntrySource source) {
        if (source == null) return "—";
        return switch (source) {
            case WEB -> "وب";
            case PWA_NFC -> "موبایل (اسکن NFC)";
            // Named apart from an NFC scan rather than merged into «اسکن»: a chip read can be
            // checked against a hardware serial and a QR read cannot, so a supervisor reading
            // this column is entitled to know which evidence they are looking at.
            case PWA_QR -> "موبایل (اسکن QR)";
            case PWA_MANUAL -> "موبایل (دستی)";
        };
    }

    /**
     * Whether this round was completed — {@code SUBMITTED} or {@code APPROVED}.
     *
     * <p>Exists so a template can ask the question without naming either status. Every
     * {@code status.name() == 'SUBMITTED'} in a Thymeleaf expression was a place that silently
     * stopped being true the day approval was added: the action buttons, the operations column
     * and the entry table's column count all vanished on an approved sheet.
     */
    public boolean isCompleted(LogSheetStatus status) {
        return status != null && status.isCompleted();
    }

    /**
     * A completed round that nobody has reviewed yet.
     *
     * <p>The precondition for approving, voiding and reopening — all three refuse an approved
     * round, so a supervisor has to withdraw the approval first and that step shows in the action
     * log. Named for the business question rather than the status so the template does not have
     * to know that "awaiting approval" happens to be spelled {@code SUBMITTED}, and so the
     * completed-status guard has nothing to catch here.
     */
    public boolean isAwaitingApproval(LogSheetStatus status) {
        return status == LogSheetStatus.SUBMITTED;
    }

    /**
     * The list's {@code status} value for «در انتظار تأیید» — the dashboard's tile counts it and
     * links to it (2026-12-13; {@code DashboardWorkPanel.awaitingApprovalStatus}). Named here for the
     * same reason as {@link #isAwaitingApproval}: neither the controller nor the template has to
     * spell the one status, and
     * {@code CompletedStatusConditionTest} keeps it that way.
     */
    public static final String AWAITING_APPROVAL_STATUS = LogSheetStatus.SUBMITTED.name();

    /** A round a supervisor has accepted. The precondition for withdrawing that approval. */
    public boolean isApproved(LogSheetStatus status) {
        return status == LogSheetStatus.APPROVED;
    }

    /**
     * Which surface performed an action, for the value-history panel.
     *
     * <p>Deliberately separate from {@link #entrySourceLabel}: {@code entry_source} says how a
     * reading was <em>captured</em> (a scan, a manual entry, a desk), while this says where a
     * request came <em>from</em>. They overlap on «وب» and diverge everywhere else, and one
     * label serving both would eventually claim a reading was NFC-scanned by the scheduler.
     */
    public String actionSourceLabel(ActionSource source) {
        if (source == null) return "—";
        return switch (source) {
            case WEB -> "وب";
            case MOBILE -> "موبایل";
            case SERVER -> "سامانه";
        };
    }

    /**
     * Why a submission was voided, in Persian.
     *
     * <h2>Translated on the way out, never on the way in</h2>
     *
     * <p>{@code log_sheet_void_submissions.reason} is written in English by
     * {@code LogSheetService.voidSubmission} and the same sentence is handed to the tablet as the
     * submission's error — it is part of the mobile contract and part of a stored record, so it
     * is not the string to localise. This maps it for display only; the row keeps what it always
     * said.
     *
     * <p>An unrecognised reason is <b>returned as it stands</b> rather than replaced with
     * "unknown". A voided submission is the record of somebody's lost work, and a reason nobody
     * has translated yet is still the truth about why — swallowing it would leave the reader with
     * less than they had before.
     */
    public String voidReasonLabel(String reason) {
        if (reason == null || reason.isBlank()) return "—";
        return switch (reason.trim()) {
            case "Conflicting offline evidence." -> "اطلاعات آفلاین با نسخهٔ سرور تفاوت دارد.";
            case "This log sheet is already completed." -> "این لاگ‌شیت قبلاً تکمیل شده است.";
            case "This log sheet was already completed by someone else." ->
                    "این لاگ‌شیت را پیش‌تر شخص دیگری تکمیل کرده بود.";
            case "This log sheet is no longer assigned to you." ->
                    "این لاگ‌شیت دیگر به این اپراتور تخصیص نداشت.";
            case LogSheetVoidSubmission.DISPLACED_REASON ->
                    "ثبت اصلی پیشین؛ سرپرست ثبت دیگری را به‌جای آن پذیرفت.";
            case "This log sheet was cancelled." ->
                    "این لاگ‌شیت لغو شده بود.";
            case "This log sheet completion deadline has passed." ->
                    "مهلت تکمیل این لاگ‌شیت گذشته بود.";
            // V25, issue B-02: readings of a round nobody finished, delivered after the deadline.
            // Not applied to the round; extending the deadline lets the operator's tablet send
            // them again as ordinary progress.
            case "Arrived after the deadline (unfinished round)." ->
                    "پس از مهلت رسید — راند ناتمام (خوانش‌ها روی لاگ‌شیت اعمال نشده‌اند).";
            default -> reason;
        };
    }

    /**
     * Whether {@link #voidReasonLabel} actually translated the reason.
     *
     * <p>The page shows the original English underneath a translated one, so a supervisor and
     * whoever reads the server log are looking at the same sentence. Repeating it under an
     * untranslated reason would just print the same line twice.
     */
    public boolean voidReasonWasTranslated(String reason) {
        return reason != null && !reason.isBlank() && !voidReasonLabel(reason).equals(reason.trim());
    }

    // ---------------------------------------------------------------- the device clock (V28, B-17)

    /** Below this, a clock correction is drift and not worth a line on the page. */
    static final long CLOCK_NOTE_THRESHOLD_MS = 2 * 60_000L;

    /**
     * How long after its completion a round may reach the server before the page says so.
     * Field-level default so a plain {@code new LogSheetViewHelper()} in a test is usable.
     */
    @Value("${app.sync.late-delivery-notice-hours:72}")
    private long lateDeliveryNoticeHours = 72;

    /**
     * A sentence about the correction the app applied to the tablet's clock when it completed the
     * round, or {@code null} when there was none worth mentioning. The offset is server minus
     * device, so a positive one means the tablet's clock was behind.
     */
    public String clockOffsetNote(Long clientClockOffsetMs) {
        if (clientClockOffsetMs == null || Math.abs(clientClockOffsetMs) < CLOCK_NOTE_THRESHOLD_MS) {
            return null;
        }
        return "ساعت تبلت " + durationFa(Math.abs(clientClockOffsetMs))
                + (clientClockOffsetMs > 0 ? " عقب" : " جلو")
                + " بود و برنامه زمان تکمیل را با ساعت سرور اصلاح کرد.";
    }

    /**
     * The tablet's own claim, when the server refused it for lying in the server's future — the
     * sign of a clock running fast that the app could not correct.
     */
    public String reportedCompletionNote(Long completedAtReported, Long storedCompletedAt) {
        if (completedAtReported == null) {
            return null;
        }
        String gap = storedCompletedAt == null ? "" : " (" + durationFa(completedAtReported - storedCompletedAt) + " جلوتر)";
        return "تبلت زمانی در آینده گزارش کرد" + gap
                + "؛ ساعت تبلت درست نبود و زمان دریافت سرور به‌جای آن ثبت شد.";
    }

    /** Finished offline while the tablet showed a time before its last contact with the server (V81). */
    public String uncertainCompletionNote(boolean uncertain) {
        return uncertain ? "زمان تکمیل قطعی نیست؛ ساعت تبلت عقب بود و زمان آخرین تماس آن با سرور ثبت شد." : null;
    }

    /** A round that reached the server long after it was completed — offline work arriving late. */
    public String lateDeliveryNote(Long completedAt, Long syncedAt) {
        if (completedAt == null || syncedAt == null) {
            return null;
        }
        long gap = syncedAt - completedAt;
        if (gap < lateDeliveryNoticeHours * 3_600_000L) {
            return null;
        }
        return "این راند " + durationFa(gap) + " پس از تکمیل به سرور رسید (کار آفلاینِ دیرارسال‌شده؛"
                + " زمان تکمیل گفتهٔ تبلت است).";
    }

    /** «۳ ساعت و ۱۲ دقیقه», «۲ روز و ۴ ساعت», «۵ دقیقه» — the two largest units, to the nearest minute, Persian digits. */
    public static String durationFa(long ms) {
        // Rounded, not truncated: a claim two days ahead arrives a moment later and is still «two days».
        long minutes = Math.round(Math.max(0, ms) / 60_000d);
        long days = minutes / (24 * 60);
        long hours = (minutes / 60) % 24;
        long mins = minutes % 60;
        String text;
        if (days > 0) {
            text = days + " روز" + (hours > 0 ? " و " + hours + " ساعت" : "");
        } else if (hours > 0) {
            text = hours + " ساعت" + (mins > 0 ? " و " + mins + " دقیقه" : "");
        } else {
            text = Math.max(1, mins) + " دقیقه";
        }
        return toPersianDigits(text);
    }

    private static String toPersianDigits(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            out.append(c >= '0' && c <= '9' ? (char) ('۰' + (c - '0')) : c);
        }
        return out.toString();
    }

    /** Why an expired sheet was left incomplete, for reporting. */
    public String incompleteReason(LogSheet sheet) {
        if (sheet == null || sheet.getStatus() != LogSheetStatus.EXPIRED) return "";
        return sheet.getAssigneeUserId() == null
                ? "کسی برنداشت"
                : "برداشته شد ولی تکمیل نشد";
    }
}
