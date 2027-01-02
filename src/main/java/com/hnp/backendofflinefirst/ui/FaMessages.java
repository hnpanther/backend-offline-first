package com.hnp.backendofflinefirst.ui;

import com.hnp.backendofflinefirst.dto.AuditRetentionProgress;
import com.hnp.backendofflinefirst.dto.ImportResult;

import java.util.List;

/**
 * Persian user-facing strings for web flash messages, summaries, and UI helpers.
 * Service layer must use English only.
 */
public final class FaMessages {

    private FaMessages() {}

    public static final String UNKNOWN = "نامشخص";

    public static String apiUnauthorized() {
        return "لطفاً وارد شوید.";
    }

    public static String apiAccessDenied() {
        return "دسترسی مجاز نیست.";
    }

    public static String apiBadCredentials() {
        return "نام کاربری یا رمز عبور نادرست است.";
    }

    /** The file store (disk or S3, roadmap §63) did not answer; nothing was lost, try again later. */
    public static String storageUnavailable() {
        return "فضای ذخیره‌سازی فایل در دسترس نیست. چند دقیقه بعد دوباره تلاش کنید.";
    }

    /** The tablet acts on the code and shows nothing; the text is for a person reading the log. */
    public static String historyResync() {
        return "پایگاه داده از نسخهٔ پشتیبان بازیابی شده است؛ سابقهٔ فرم‌ها از نو دریافت می‌شود.";
    }

    public static String genericError() {
        return "خطای نامشخص.";
    }

    /**
     * A request that never bound — a missing parameter, an unreadable body, the wrong method.
     * Deliberately says nothing about which: a binding failure names parameters and types, and
     * the caller may not be authenticated.
     */
    public static String apiMalformedRequest() {
        return "درخواست نامعتبر است.";
    }

    /** Past the multipart ceiling. The operator can act on this one: send a smaller file. */
    public static String apiPayloadTooLarge() {
        return "حجم فایل بیش از حد مجاز است.";
    }

    public static String referentialIntegrityError() {
        return "این رکورد به داده‌های وابسته متصل است و قابل حذف نیست. ابتدا وابستگی‌ها را حذف کنید.";
    }

    public static String fileProcessingError(Throwable e) {
        String detail = e.getMessage() != null ? ErrorTranslator.toFa(e.getMessage()) : genericError();
        return "خطا در پردازش فایل: " + detail;
    }

    public static String assetCreated() {
        return "دارایی با موفقیت ثبت شد.";
    }

    /** Said after an asset that hand-picked templates name was made inactive (issue R-88). */
    public static String assetRetiredFromTemplates(java.util.List<String> templates, int others) {
        String named = templates.stream().map(name -> "«" + name + "»").collect(java.util.stream.Collectors.joining("، "));
        String more = others == 0 ? "" : (named.isEmpty() ? "" : " و ") + others + " قالب از واحدهای دیگر";
        return "دارایی غیرفعال شد و از راندهای بعدی این قالب‌ها بیرون رفت: " + named + more
                + ". اگر تجهیز دیگری در همین جایگاه نصب می‌شود، در «پیش‌نمایش دارایی‌ها»ی قالب جایگزینش کنید.";
    }

    public static String templateAssetReplaced() {
        return "تجهیز تازه جای تجهیز غیرفعال را در فهرست قالب گرفت و در راند بعدی می‌آید. راندهای صادرشده تغییر نکردند.";
    }

    public static String assetUpdated() {
        return "دارایی با موفقیت به‌روزرسانی شد.";
    }

    /** The asset's own parameter / band layer was stored. */
    public static String assetParametersSaved() {
        return "پارامترها و بازه‌های این دارایی ذخیره شد. لاگ‌شیت‌هایی که از قبل ساخته شده‌اند تغییر نمی‌کنند.";
    }

    public static String assetDeleted() {
        return "دارایی حذف شد.";
    }

    public static String locationCreated() {
        return "مکان با موفقیت ثبت شد.";
    }

    public static String locationUpdated() {
        return "مکان با موفقیت به‌روزرسانی شد.";
    }

    public static String locationDeleted() {
        return "مکان حذف شد.";
    }

    public static String unitCreated() {
        return "واحد عملیاتی با موفقیت ثبت شد.";
    }

    public static String unitUpdated() {
        return "واحد عملیاتی با موفقیت به‌روزرسانی شد.";
    }

    public static String unitDeleted() {
        return "واحد عملیاتی حذف شد.";
    }

    public static String systemCreated() {
        return "سیستم با موفقیت ثبت شد.";
    }

    public static String systemUpdated() {
        return "سیستم با موفقیت به‌روزرسانی شد.";
    }

    public static String systemDeleted() {
        return "سیستم حذف شد.";
    }

    public static String mainFunctionCreated() {
        return "تابع اصلی با موفقیت ثبت شد.";
    }

    public static String mainFunctionUpdated() {
        return "تابع اصلی با موفقیت به‌روزرسانی شد.";
    }

    public static String mainFunctionDeleted() {
        return "تابع اصلی حذف شد.";
    }

    public static String subFunctionCreated() {
        return "زیرتابع با موفقیت ثبت شد.";
    }

    public static String subFunctionUpdated() {
        return "زیرتابع با موفقیت به‌روزرسانی شد.";
    }

    public static String subFunctionDeleted() {
        return "زیرتابع حذف شد.";
    }

    public static String userCreated() {
        return "کاربر با موفقیت ثبت شد.";
    }

    public static String userUpdated() {
        return "کاربر با موفقیت به‌روزرسانی شد.";
    }

    public static String userDeleted() {
        return "کاربر حذف شد.";
    }

    public static String roleCreated() {
        return "نقش با موفقیت ثبت شد.";
    }

    public static String roleUpdated() {
        return "نقش با موفقیت به‌روزرسانی شد.";
    }

    public static String roleDeleted() {
        return "نقش حذف شد.";
    }

    public static String templateCreated() {
        return "قالب با موفقیت ثبت شد.";
    }

    public static String templateUpdated() {
        return "قالب با موفقیت به‌روزرسانی شد.";
    }

    /** The scoped template now carries a hand-picked list and no longer follows the plant. */
    public static String templateConvertedToExplicit() {
        return "فهرست تجهیزات ثابت شد و قالب به حالت «دستی» تبدیل شد. "
                + "از این پس تجهیز تازه‌نصب به‌طور خودکار به این راند اضافه نمی‌شود.";
    }

    public static String templateScheduleOverlapWarning() {
        return "توجه: مهلت تکمیل تنظیم‌شده از بازه‌ی تکرار زمان‌بندی بیشتر است؛ ممکن است چند لاگ‌شیت هم‌زمان و باز برای همین قالب انباشته شود.";
    }

    public static String templateDeleted() {
        return "قالب حذف شد.";
    }

    public static String assetClassCreated() {
        return "کلاس دارایی با موفقیت ثبت شد.";
    }

    public static String assetClassUpdated() {
        return "کلاس دارایی با موفقیت به‌روزرسانی شد.";
    }

    public static String assetClassDeleted() {
        return "کلاس دارایی حذف شد.";
    }

    public static String fieldDefinitionCreated() {
        return "فیلد با موفقیت ثبت شد.";
    }

    public static String fieldDefinitionUpdated() {
        return "فیلد با موفقیت به‌روزرسانی شد.";
    }

    public static String fieldDefinitionDeleted() {
        return "فیلد حذف شد.";
    }

    public static String fieldDefinitionDisabled() {
        return "فیلد غیرفعال شد. در لاگ شیت‌های جدید نمایش داده نمی‌شود، "
                + "ولی در لاگ شیت‌های قبلی و گزارش‌ها باقی می‌ماند.";
    }

    public static String fieldDefinitionEnabled() {
        return "فیلد فعال شد و از این پس در لاگ شیت‌های جدید نمایش داده می‌شود.";
    }

    /**
     * Why a hard delete was refused, and what to do instead.
     *
     * <p>Deliberately explicit about the alternative. A bare "cannot delete" teaches an
     * administrator that the page is broken; this one names the reason and points at the
     * control one column to the left, which does what they wanted without losing a reading.
     */
    public static String fieldDefinitionInUseUseDisable() {
        return "این فیلد در داده‌های ثبت‌شده استفاده شده و حذف آن، آن داده‌ها را بی‌صاحب می‌کند. "
                + "به‌جای حذف، آن را «غیرفعال» کنید تا در لاگ شیت‌های جدید نیاید "
                + "ولی سوابق و گزارش‌ها دست‌نخورده بمانند.";
    }

    public static String fieldDefinitionNotInClass() {
        return "این فیلد متعلق به این کلاس دارایی نیست.";
    }

    /**
     * Names the rejected value so a mistyped import or a stale form is diagnosable.
     *
     * <p>The value is submitted input. Thymeleaf's {@code th:text} escapes it, so echoing it is
     * safe, but its length is unbounded — clipped here so a huge POST cannot turn into a huge
     * toast.
     */
    public static String fieldDefinitionInvalidDataType(String dataType) {
        String shown = dataType == null ? "" : dataType;
        if (shown.length() > 40) {
            shown = shown.substring(0, 40) + "…";
        }
        return "نوع دادهٔ «" + shown + "» معتبر نیست و فیلد ذخیره نشد.";
    }

    // ---- a log sheet's own questions (round-level fields) ----
    //
    // Worded apart from the class-field messages above on purpose: these are «پرسش» asked
    // once per round, not «فیلد» read on each asset, and an operator who sees the wrong noun
    // goes looking on the wrong screen.

    public static String logSheetFieldCreated() {
        return "پرسش لاگ شیت ثبت شد.";
    }

    public static String logSheetFieldUpdated() {
        return "پرسش لاگ شیت به‌روزرسانی شد.";
    }

    public static String logSheetFieldDeleted() {
        return "پرسش لاگ شیت حذف شد.";
    }

    public static String logSheetFieldDisabled() {
        return "پرسش غیرفعال شد. در لاگ شیت‌های جدید پرسیده نمی‌شود، "
                + "ولی در لاگ شیت‌های قبلی باقی می‌ماند.";
    }

    public static String logSheetFieldEnabled() {
        return "پرسش فعال شد و از این پس در لاگ شیت‌های جدید پرسیده می‌شود.";
    }

    /** After a supervisor's decision about one asset's reading (V87). */
    public static String readingDecided(com.hnp.backendofflinefirst.domain.ReadingDecisionKind kind) {
        return switch (kind) {
            case REJECT -> "ثبت این تجهیز رد شد؛ در گزارش‌ها قرائت‌نشده حساب می‌شود و مقدار آن در «مقادیر پیشین» مانده است.";
            case RESTORE -> "ثبت انتخاب‌شده بازگردانده شد و مقدار معتبر این تجهیز است.";
            case TAKE -> "ثبت انتخاب‌شده مقدار معتبر این تجهیز شد.";
            case CORRECT -> "مقدار اصلاح‌شده به نام شما ثبت شد.";
        };
    }

    public static String logSheetSubmissionAccepted() {
        return "ثبت انتخاب‌شده ثبت اصلی این لاگ شیت شد. مقدارهای قبلی در «مقادیر پیشین» مانده‌اند.";
    }

    /** V79: whether leaving a required round-level question empty stops a completion. */
    public static String roundCompletionRuleSaved(boolean required) {
        return required
                ? "از این پس لاگ شیت بدون پاسخ پرسش‌های اجباری تکمیل نمی‌شود."
                : "از این پس لاگ شیت بدون پاسخ پرسش‌های اجباری هم تکمیل می‌شود.";
    }

    public static String logSheetFieldNotInTemplate() {
        return "این پرسش متعلق به این قالب نیست.";
    }

    public static String logSheetFieldNotOnThisSheet() {
        return "این پرسش متعلق به این لاگ شیت نیست.";
    }

    public static String logSheetFieldInUseUseDisable() {
        return "به این پرسش در لاگ شیت‌هایی پاسخ داده شده و حذف آن، آن پاسخ‌ها را بی‌صاحب می‌کند. "
                + "به‌جای حذف، آن را «غیرفعال» کنید تا در لاگ شیت‌های جدید نیاید ولی سوابق دست‌نخورده بماند.";
    }

    public static String logSheetFieldSaved() {
        return "پاسخ پرسش‌های لاگ شیت ذخیره شد.";
    }

    public static String settingsSaved() {
        return "تنظیمات ذخیره شد.";
    }

    public static String deviceRevoked(int sessionsEnded) {
        return deviceRevoked(sessionsEnded, true);
    }

    /**
     * What a revoke did — and, with device enrolment switched off, what it does <b>not</b> do: the
     * login then reads no device field, so the tablet can still sign in (security.md §3c).
     */
    public static String deviceRevoked(int sessionsEnded, boolean enrollmentEnabled) {
        if (!enrollmentEnabled) {
            return "مجوز دستگاه لغو شد"
                    + (sessionsEnded == 0 ? "" : " و " + sessionsEnded + " نشست فعال روی آن بسته شد")
                    + ". ثبت دستگاه خاموش است، پس این لغو جلوی ورود دوباره با این تبلت را نمی‌گیرد؛"
                    + " برای بیرون کردن آن، ثبت دستگاه را روشن کنید یا دستور پاک‌سازی بدهید.";
        }
        return sessionsEnded == 0
                ? "مجوز دستگاه لغو شد. دیگر هیچ کاربری با این دستگاه وارد نمی‌شود."
                : "مجوز دستگاه لغو شد و " + sessionsEnded
                  + " نشست فعال روی آن بسته شد؛ دستگاه در اولین ارتباط با سرور خارج می‌شود.";
    }

    /**
     * When a wipe order takes effect (V28): at the tablet's next contact with the server — within
     * half an hour while it is online and signed in, at once on its login page.
     */
    static final String WIPE_TAKES_EFFECT =
            "تبلت در اولین تماس با سرور — اگر کاربری روی آن وارد است حداکثر نیم ساعت پس از آنلاین بودن،"
            + " و اگر نه همان لحظه در صفحهٔ ورود — همهٔ داده‌های برنامه را پاک می‌کند";

    /** V28: revoked, and ordered to delete what the app holds on it. */
    public static String deviceRevokedWithWipe(int sessionsEnded) {
        return deviceRevokedWithWipe(sessionsEnded, true);
    }

    public static String deviceRevokedWithWipe(int sessionsEnded, boolean enrollmentEnabled) {
        String revoked = enrollmentEnabled
                ? deviceRevoked(sessionsEnded, true)
                : "مجوز دستگاه لغو شد" + (sessionsEnded == 0 ? "" : " و " + sessionsEnded + " نشست فعال روی آن بسته شد") + ".";
        return revoked + " دستور پاک‌سازی هم ثبت شد: " + WIPE_TAKES_EFFECT + ".";
    }

    public static String deviceWipeOrdered() {
        return "دستور پاک‌سازی ثبت شد. " + WIPE_TAKES_EFFECT + " و پاک‌سازی را تأیید می‌کند.";
    }

    public static String deviceWipeCancelled() {
        return "دستور پاک‌سازی لغو شد؛ به تبلت ابلاغ نشده بود.";
    }

    public static String deviceRequestRejected() {
        return "درخواست ثبت دستگاه رد شد.";
    }

    public static String devicePendingRequestsRejected(int count) {
        return count == 0
                ? "درخواستی در انتظار نبود."
                : count + " درخواست ثبت دستگاه رد شد.";
    }

    public static String apiSessionRevoked() {
        return "نشست ابطال شد؛ دستگاه در اولین ارتباط با سرور خارج می‌شود.";
    }

    public static String apiSessionsRevokedForUser(int count) {
        return count == 0
                ? "این کاربر نشست فعالی ندارد."
                : count + " نشست فعال این کاربر ابطال شد.";
    }

    /**
     * Deactivation closed the account's live sessions — said plainly, with the counts.
     *
     * <p>The numbers matter: "0 نشست" tells an administrator the person was not logged in
     * anywhere, which is a different situation from having just kicked them off a tablet
     * mid-round, and they should not have to guess which one happened.
     */
    public static String userDeactivatedAndSessionsClosed(int apiSessions, int webSessions) {
        int total = apiSessions + webSessions;
        if (total == 0) {
            return "کاربر غیرفعال شد. نشست فعالی برای این کاربر وجود نداشت.";
        }
        StringBuilder message = new StringBuilder("کاربر غیرفعال شد و دسترسی او بلافاصله قطع شد (");
        if (apiSessions > 0) {
            message.append(apiSessions).append(" نشست اپ موبایل");
            if (webSessions > 0) {
                message.append(" و ");
            }
        }
        if (webSessions > 0) {
            message.append(webSessions).append(" نشست وب");
        }
        return message.append(" بسته شد).").toString();
    }

    /**
     * A role change reaches the two kinds of session at different moments, and the
     * administrator has to be told which is which.
     *
     * <p>Mobile is immediate: an API request resolves its authorities from the database every
     * time, so the next request the tablet makes already has the new access — no re-login, and
     * nothing to revoke. The browser is not: a web session holds the {@code AppUserDetails}
     * captured at login, and keeps it until the person logs out or the session times out.
     *
     * <p>This used to say that <em>neither</em> applied until the next login, which was true when
     * a mobile token carried its permissions as claims. It no longer is.
     */
    public static String rolesChangedWebSessionStillOpen() {
        return "نقش‌های این کاربر تغییر کرد. نشست‌های اپ موبایل از همان درخواست بعدی، "
                + "دسترسی جدید را اعمال می‌کنند. اما اگر او مرورگری باز دارد، آن نشست تا خروج "
                + "یا پایان مهلت با دسترسی قبلی ادامه می‌دهد؛ برای اعمال فوری، نشست وب او را از "
                + "صفحه «نشست‌های وب» ببندید.";
    }

    public static String integrationKeyCreated(String clientName) {
        return "کلید یکپارچه‌سازی برای «" + clientName + "» ساخته شد. "
                + "این کلید فقط همین یک بار نمایش داده می‌شود؛ آن را ذخیره کنید.";
    }

    public static String integrationKeyEnabled() {
        return "کلید فعال شد.";
    }

    public static String integrationKeyDisabled() {
        return "کلید غیرفعال شد؛ درخواست‌های بعدی با این کلید رد می‌شوند.";
    }

    public static String integrationKeyScopeUpdated() {
        return "محدوده دسترسی کلید ذخیره شد؛ از درخواست بعدی سامانه مقصد اعمال می‌شود.";
    }

    public static String integrationKeyRevoked() {
        return "کلید برای همیشه ابطال شد و دیگر قابل فعال‌سازی نیست.";
    }

    public static String webSessionExpired() {
        return "نشست وب ابطال شد؛ کاربر در اولین درخواست بعدی خارج می‌شود.";
    }

    public static String loginAttemptUnlocked(String username) {
        return "قفل کاربر «" + username + "» باز شد.";
    }

    public static String auditPurgeStarted() {
        return "پاکسازی audit شروع شد.";
    }

    public static String auditPurgeCancelled() {
        return "درخواست توقف پاکسازی ثبت شد.";
    }

    /**
     * Refusing to remove evidence from a round a supervisor has signed off.
     *
     * <p>Says what to do about it, because there is something: withdrawing the approval is a
     * deliberate, recorded act, and the deletion is possible again afterwards.
     */
    /** A file delivered as a void's evidence (V15) is the record of refused work, not the round's. */
    public static String attachmentIsVoidEvidence() {
        return "این فایل مدرکِ یک سینک ابطال‌شده است و قابل حذف نیست.";
    }

    public static String attachmentFrozenByApproval() {
        return "این لاگ‌شیت تأیید شده است و پیوست‌های آن قابل حذف نیستند. "
             + "برای حذف، ابتدا تأیید لاگ‌شیت را لغو کنید.";
    }

    public static String logSheetCompletedUnfinished() {
        return "لاگ شیت «ناتمام» ثبت شد و دلیل آن منتظر تصمیم سرپرست است.";
    }

    public static String logSheetCompleted() {
        return "لاگ‌شیت با موفقیت تکمیل شد.";
    }

    public static String logSheetClaimed() {
        return "لاگ‌شیت به شما اختصاص یافت.";
    }

    public static String logSheetReleased() {
        return "لاگ‌شیت برگردانده شد.";
    }

    public static String logSheetAssigned() {
        return "لاگ‌شیت به اپراتور انتساب داده شد.";
    }

    public static String logSheetReassigned() {
        return "لاگ‌شیت بازانتساب شد.";
    }

    public static String logSheetExtended() {
        return "مهلت لاگ‌شیت تمدید شد.";
    }

    public static String logSheetAdminReopened() {
        return "لاگ‌شیت تکمیل‌شده باز شد و مهلت جدید تنظیم گردید.";
    }

    public static String formDraftSaved() {
        return "پیش‌نویس فرم ذخیره شد.";
    }

    public static String formSubmitted() {
        return "فرم با موفقیت ثبت نهایی شد.";
    }

    public static String formSubmissionApproved() {
        return "ارسال فرم تأیید شد.";
    }

    public static String formSubmissionUnapproved() {
        return "تأیید ارسال فرم لغو شد و وضعیت به ثبت نهایی بازگشت.";
    }

    public static String formSubmissionVoided() {
        return "ارسال فرم ابطال شد.";
    }

    public static String formSubmissionReopened() {
        return "ارسال فرم برای ویرایش باز شد.";
    }

    public static String formSubmissionUnvoided() {
        return "ابطال ارسال فرم لغو شد و وضعیت دوباره ثبت نهایی شد.";
    }

    public static String logSheetApproved() {
        return "لاگ‌شیت تأیید شد.";
    }

    public static String logSheetUnapproved() {
        return "تأیید لاگ‌شیت لغو شد و وضعیت به تکمیل‌شده بازگشت.";
    }

    /**
     * Why a withdrawal was refused, rather than the bare «دسترسی مجاز نیست.» every other
     * denial produces.
     *
     * <p>Since V8 this is the one lifecycle action a supervisor can see the consequences of and
     * not perform. The button is gone, so the only way to reach the endpoint is an old bookmark
     * or a tab left open — and in both cases the reader is somebody who could do this last
     * week. A generic refusal reads as a bug in the panel; naming the restriction also names the
     * next step, which is to ask an administrator.
     */
    public static String logSheetUnapproveRestrictedToAdmin() {
        return "لغو تأیید لاگ‌شیت فقط در اختیار مدیر سیستم است؛ با مدیر سیستم تماس بگیرید.";
    }

    public static String logSheetVoided() {
        return "لاگ‌شیت ابطال شد و از گزارش‌های پارامتر خارج گردید.";
    }

    public static String logSheetUnvoided() {
        return "ابطال لاگ‌شیت لغو شد و وضعیت دوباره تکمیل‌شده شد.";
    }

    public static String logSheetCancelled() {
        return "لاگ‌شیت لغو شد.";
    }

    public static String nfcFaultReportCreated() {
        return "گزارش خرابی NFC ثبت شد؛ ثبت دستی برای این دارایی در همین لاگ‌شیت باز شد.";
    }

    public static String nfcFaultReportDeleted() {
        return "گزارش خرابی NFC حذف شد.";
    }

    public static String logSheetTakenOver() {
        return "لاگ‌شیت توسط سرپرست تصاحب شد.";
    }

    public static String auditPurgeStartedBackground() {
        return "پاکسازی audit در پس‌زمینه شروع شد. وضعیت را در همین صفحه می‌توانید ببینید.";
    }

    public static String auditPurgeCancelRequested() {
        return "درخواست توقف ثبت شد. عملیات پس از اتمام دستهٔ جاری متوقف می‌شود.";
    }

    public static String importJobCancelRequested() {
        return "درخواست توقف ثبت شد. عملیات پس از اتمام دستهٔ جاری متوقف می‌شود.";
    }

    public static String importJobDeleted() {
        return "عملیات ورود حذف شد.";
    }

    public static String importJobAbandoned() {
        return "عملیات رها شد و وضعیت آن «خطا» ثبت گردید. اکنون می‌توانید ورود جدیدی را شروع کنید.";
    }

    public static String bulkDeleted(int count, String entityLabelFa) {
        return count + " " + entityLabelFa + " حذف شد.";
    }

    public static String bulkDeletedPartial(int success, int failed, String entityLabelFa) {
        return success + " " + entityLabelFa + " حذف شد؛ " + failed + " مورد به‌دلیل وابستگی یا خطا حذف نشد.";
    }

    public static String logSheetFromTemplateCreated() {
        return "لاگ‌شیت با موفقیت از قالب ساخته شد.";
    }

    public static String customLogSheetCreated() {
        return "لاگ‌شیت سفارشی با موفقیت ساخته شد.";
    }

    public static String logSheetDraftSaved() {
        return "پیش‌نویس ذخیره شد.";
    }

    public static String mobileAppCompletionOnly() {
        return "تکمیل این لاگ‌شیت فقط از طریق اپ موبایل امکان‌پذیر است.";
    }

    public static String logSheetWebCompletionDenied() {
        return "تکمیل در وب برای شما مجاز نیست.";
    }

    /** An attachment id that is not on the sheet in the path — a stale page, or a forged id. */
    public static String attachmentNotOnThisLogSheet() {
        return "این پیوست به این لاگ‌شیت تعلق ندارد. صفحه را تازه کنید.";
    }

    /** A fill dialog naming an entry that is not on this sheet — a stale page, or a forged id. */
    public static String logSheetEntryNotFound() {
        return "این دارایی به این لاگ‌شیت تعلق ندارد. صفحه را تازه کنید.";
    }

    public static String logSheetTakenOverNotice() {
        return "لاگ‌شیت تصاحب شد؛ سینک بعدی اپراتور ابطال خواهد شد.";
    }

    public static String passwordChanged() {
        return "رمز عبور با موفقیت تغییر کرد.";
    }

    /** A tablet login refused while the account still has the shipped password (issue R-12). */
    public static String passwordChangeRequiredBeforeAppLogin() {
        return "رمز عبور این حساب هنوز رمز پیش‌فرض است. ابتدا در پنل وب وارد شوید و رمز را تغییر دهید.";
    }

    public static String passwordMismatch() {
        return "رمز عبور و تکرار آن یکسان نیست.";
    }

    public static String passwordTooShort() {
        return "رمز عبور باید حداقل ۶ کاراکتر باشد.";
    }

    public static String generationStarted(int count) {
        return count + " لاگ‌شیت ایجاد شد.";
    }

    public static String exportTruncated(int maxRows) {
        return "توجه: خروجی به " + maxRows + " ردیف محدود شد.";
    }

    public static String importSummary(ImportResult result) {
        return ImportDisplay.summary(result);
    }

    public static String error(Throwable e) {
        return ErrorTranslator.toFa(e.getMessage());
    }

    public static String auditRetentionMessage(AuditRetentionProgress progress) {
        if (progress == null || progress.getMessage() == null) {
            return "";
        }
        return AuditRetentionViewHelper.messageFa(progress);
    }
}
