package com.hnp.backendofflinefirst.ui;

import org.springframework.dao.DataIntegrityViolationException;

import java.util.Map;

/**
 * Maps English exception / validation messages from the service layer to Persian for end users.
 */
public final class ErrorTranslator {

    /** Refusals with no variable part, word for word. {@code EveryRefusalIsInPersianTest} names a missing one. */
    private static final Map<String, String> PLAIN = Map.ofEntries(
            Map.entry("The asset card is not shown for this field.", "وضعیت این تجهیز در این فیلد نشان داده نمی‌شود."),
            Map.entry("Choose at least one unit for this field.", "برای این فیلد دست‌کم یک واحد انتخاب کنید."),
            Map.entry("A unit field may list at most 500 units.", "یک فیلد واحد حداکثر ۵۰۰ واحد می‌پذیرد."),
            Map.entry("One of the chosen units no longer exists.", "یکی از واحدهای انتخاب‌شده دیگر وجود ندارد."),
            Map.entry("Choose a field of type operational unit.", "یک فیلد از نوع «واحد عملیاتی» انتخاب کنید."),
            Map.entry("This field decides which unit sees the filing. Switch that setting off first.", "این فیلد تعیین می‌کند کدام واحد فرم را ببیند. ابتدا آن تنظیم را در «تأیید و استعلام فرم» خاموش کنید."),
            Map.entry("This filing was referred to your unit to follow up; only its own unit changes it.", "این فرم برای پیگیری به واحد شما ارجاع شده است؛ تغییر آن فقط با واحد ثبت‌کننده است."),
            Map.entry("Choose the equipment.", "تجهیز را انتخاب کنید."),
            Map.entry("This equipment has already been identified.", "تجهیز این فرم پیش‌تر مشخص شده است؛ صفحه را تازه کنید."),
            Map.entry("Only the equipment of a submitted form can be identified.", "فقط تجهیز فرم ثبت نهایی‌شده یا تأییدشده را می‌توان مشخص کرد."),
            Map.entry("This unit is named by a form, a filing or a maintenance need and cannot be deleted.", "این واحد در فیلد یک فرم، در یک فرم ثبت‌شده یا در یک نیاز نگهداری آمده و قابل حذف نیست."),
            Map.entry("Asset history is not shown for this field.", "سابقهٔ این تجهیز در این فیلد نشان داده نمی‌شود."),
            Map.entry("Choose a reason for the excuse.", "یک دلیل انتخاب کنید."),
            Map.entry("Explain the reason when it is «سایر».", "برای دلیل «سایر» توضیح لازم است."),
            Map.entry("This log sheet is no longer assigned to you.", "این لاگ شیت دیگر به نام شما نیست."),
            Map.entry("The supervisor has already rejected the excuse of this log sheet.", "سرپرست عذر این لاگ شیت را قبلاً رد کرده است."),
            Map.entry("This log sheet already has an excuse. Decide that one.", "این لاگ شیت عذر ثبت‌شده دارد. همان را بپذیرید یا رد کنید."),
            Map.entry("Write why the excuse is rejected.", "دلیل رد عذر را بنویسید."),
            Map.entry("This excuse was already decided this way.", "این تصمیم قبلاً برای این عذر گرفته شده است."),
            Map.entry("Excuse not found.", "این عذر پیدا نشد."),
            Map.entry("This excuse was taken back. Open the log sheet again.", "این عذر برداشته شده است. صفحهٔ لاگ شیت را تازه کنید."),
            Map.entry("This log sheet is already completed.", "این لاگ شیت قبلاً تکمیل شده است."),
            Map.entry("A cancelled or voided log sheet needs no excuse.", "لاگ شیت لغوشده یا ابطال‌شده عذر نمی‌خواهد."),
            Map.entry("Give the event a title of at most 150 characters.", "برای رویداد عنوانی تا ۱۵۰ نویسه بنویسید."),
            Map.entry("Choose at least one unit for the event.", "دست‌کم یک واحد انتخاب کنید."),
            Map.entry("Write why the event is cancelled.", "دلیل لغو رویداد را بنویسید."),
            Map.entry("Event not found.", "این رویداد پیدا نشد."),
            Map.entry("This event was cancelled.", "این رویداد لغو شده است."),
            Map.entry("The end of the event must be after its start.", "پایان رویداد باید بعد از شروع آن باشد."),
            Map.entry("An event may last at most 92 days.", "بازهٔ رویداد حداکثر ۹۲ روز است."),
            Map.entry("The event must start within the last year or the next 31 days.", "شروع رویداد باید در یک سال گذشته یا ۳۱ روز آینده باشد."),
            Map.entry("Delivery key already used.", "این درخواست با شناسهٔ تکراری فرستاده شده است."),
            Map.entry("This submission was already accepted.", "این ثبت قبلاً به‌عنوان ثبت اصلی پذیرفته شده است."),
            Map.entry("Withdraw the approval of this log sheet before accepting another submission.", "این لاگ شیت تأیید شده است. اول تأیید آن را پس بگیرید، بعد ثبت دیگری را بپذیرید."),
            Map.entry("This log sheet is being filled. Release it before accepting another submission.", "این لاگ شیت در دست تکمیل است. اول آن را برگردانید (رها کنید)، بعد این ثبت را بپذیرید."),
            Map.entry("Withdraw the approval of this log sheet before changing which reading stands.", "این لاگ شیت تأیید شده است. اول تأیید آن را پس بگیرید، بعد ثبت تجهیز را بررسی کنید."),
            Map.entry("Restore this voided log sheet before changing which reading stands.", "این لاگ شیت ابطال شده است. اول ابطال آن را لغو کنید."),
            Map.entry("Only a completed log sheet has readings to decide about.", "ثبت تجهیز فقط در لاگ شیت تکمیل‌شده و تأییدنشده بررسی می‌شود."),
            Map.entry("A reason is required to change which reading stands.", "دلیل را بنویسید."),
            Map.entry("This asset has no reading to reject.", "این تجهیز ثبت معتبری ندارد که رد شود."),
            Map.entry("This is the only reading of the log sheet. Void the log sheet instead.", "این تنها ثبت این لاگ شیت است. به‌جای رد آن، خود لاگ شیت را ابطال کنید."),
            Map.entry("This earlier reading was not found on this asset.", "این ثبت پیشین برای این تجهیز پیدا نشد."),
            Map.entry("This reading already stands.", "همین ثبت الان معتبر است."),
            Map.entry("This submission holds no other reading of this asset.", "این ثبت برای این تجهیز مقدار دیگری ندارد."),
            Map.entry("A correction needs at least one value. Reject the reading instead.", "دست‌کم یک مقدار لازم است. اگر هیچ مقداری درست نیست، ثبت را رد کنید."),
            Map.entry("No value was changed.", "هیچ مقداری عوض نشده است."),
            Map.entry("Log sheet entry not found.", "این تجهیز در لاگ شیت پیدا نشد."),
            Map.entry("Void submission not found.", "این ثبت پیدا نشد یا به این لاگ شیت تعلق ندارد."),
            Map.entry("This log sheet changed after the page was opened. Compare again.", "این لاگ شیت بعد از باز شدن صفحه تغییر کرده است. صفحه را تازه کنید و دوباره مقایسه کنید."),
            Map.entry("Choose at least one asset or the round's answers to accept.", "دست‌کم یک دارایی یا «پرسش‌های این کار» را برای پذیرش انتخاب کنید."),
            Map.entry("Type the digits shown in the picture.", "رقم‌های داخل تصویر را وارد کنید."),
            Map.entry("The digits typed are not the ones in the picture. A new picture is shown.",
                    "رقم‌های واردشده با تصویر یکی نیست. رقم‌های تصویر جدید را وارد کنید."),
            Map.entry("The picture has expired. Type the digits of the new one.",
                    "مهلت تصویر تمام شده است. رقم‌های تصویر جدید را وارد کنید."),
            Map.entry("The captcha is not allowed by the server's configuration.",
                    "کپچا در پیکربندی سرور مجاز نشده است (app.login.captcha.enabled)."),
            Map.entry("The one-time code is not allowed by the server's configuration.",
                    "کد یک‌بارمصرف در پیکربندی سرور غیرفعال شده است (app.login.otp.enabled)."),
            Map.entry("A reason is required to void a log sheet.", "برای ابطال لاگ‌شیت، نوشتن دلیل لازم است."),
            Map.entry("A reason is required to void a form filing.", "برای ابطال ارسال فرم، نوشتن دلیل لازم است."),
            Map.entry("A reason is required to accept a submission.", "برای پذیرش این ثبت، نوشتن دلیل لازم است."),
            Map.entry("Report not found.", "این گزارش پیدا نشد یا به شما داده نشده است."),
            Map.entry("You may not change the print formats of this owner.", "اجازهٔ تغییر فرمت‌های چاپ این مورد را ندارید."),
            Map.entry("This report is waiting for its author.", "این گزارش پس از تغییر فرم‌ها باید بازبینی شود. به سازندهٔ گزارش خبر دهید."),
            Map.entry("Withdraw the report before deleting it.", "گزارش منتشرشده حذف نمی‌شود؛ اول آن را جمع کنید."),
            Map.entry("This filter has no list.", "این فیلتر فهرست انتخاب ندارد."),
            Map.entry("The report filters could not be read.", "فیلترهای گزارش خوانده نشد. صفحه را تازه کنید."),
            Map.entry("Print format not found.", "این فرمت چاپ پیدا نشد یا دیگر فعال نیست."),
            Map.entry("Print format owner is invalid.", "فرم یا قالب این فرمت چاپ مشخص نیست."),
            Map.entry("This owner already has a standard print format.", "برگهٔ استاندارد برای این مورد از قبل وجود دارد."),
            Map.entry("The Word template of this format is missing.", "فایل ورد این فرمت چاپ پیدا نشد. نسخهٔ تازه‌ای از آن را ثبت کنید."),
            Map.entry("Another print file is being built.", "فایل دیگری در حال ساخته شدن است. چند ثانیه بعد دوباره امتحان کنید."),
            Map.entry("This record does not belong to the format's owner.", "این سند از همین فرم یا قالب نیست."),
            Map.entry("A revoked API key cannot be changed.", "این کلید باطل شده و دیگر قابل تغییر نیست."),
            Map.entry("A class cannot be its own parent.", "یک کلاس نمی‌تواند والد خودش باشد."),
            Map.entry("A state condition must read another parameter, not the field it is on.", "شرط وضعیت باید پارامتر دیگری را بخواند، نه همین فیلد را."),
            Map.entry("Only a round-level question may sign for the whole round.", "فقط پرسش سطح لاگ‌شیت می‌تواند امضای کل کار باشد."),
            Map.entry("The asset status field cannot accept typed answers.", "فیلد وضعیت دارایی پاسخ تایپی نمی‌پذیرد."),
            Map.entry("This class already has sub-classes and cannot itself become one.", "این کلاس خودش زیرکلاس دارد و نمی‌تواند زیرکلاس شود."),
            Map.entry("Asset name is required.", "نام دارایی الزامی است."),
            Map.entry("Location cannot be its own parent", "مکان نمی‌تواند والد خودش باشد."),
            Map.entry("Location parent chain would create a cycle", "این والد باعث حلقه در زنجیرهٔ مکان‌ها می‌شود."),
            Map.entry("Main function cannot be its own parent", "تابع اصلی نمی‌تواند والد خودش باشد."),
            Map.entry("Main function parent chain would create a cycle", "این والد باعث حلقه در زنجیرهٔ توابع اصلی می‌شود."),
            Map.entry("Plant system cannot be its own parent", "سیستم نمی‌تواند والد خودش باشد."),
            Map.entry("Plant system parent chain would create a cycle", "این والد باعث حلقه در زنجیرهٔ سیستم‌ها می‌شود."),
            Map.entry("Sub function cannot be its own parent", "تابع فرعی نمی‌تواند والد خودش باشد."),
            Map.entry("Sub function parent chain would create a cycle", "این والد باعث حلقه در زنجیرهٔ توابع فرعی می‌شود."),
            Map.entry("Asset is outside reporting scope.", "این دارایی در محدودهٔ گزارش شما نیست."),
            Map.entry("No reporting scope.", "هیچ واحدی در محدودهٔ گزارش شما نیست."),
            Map.entry("Only a supervisor or administrator may decide asset status changes.", "فقط سرپرست یا مدیر سامانه می‌تواند دربارهٔ تغییر وضعیت دارایی تصمیم بگیرد."),
            Map.entry("Attachment id must be a UUID.", "شناسهٔ پیوست نامعتبر است."),
            Map.entry("Attachment id is required.", "شناسهٔ پیوست ارسال نشده است."),
            Map.entry("Attachment kind is required.", "نوع پیوست مشخص نشده است."),
            Map.entry("Attachment asset and field are required.", "دارایی و فیلد پیوست مشخص نشده است."),
            Map.entry("Attachment count limit reached for this field.", "تعداد پیوست‌های این فیلد به حد مجاز رسیده است."),
            Map.entry("Attachment exceeds the maximum allowed size.", "حجم پیوست بیشتر از حد مجاز است."),
            Map.entry("Attachment file is empty.", "فایل پیوست خالی است."),
            Map.entry("Attachment file is missing from storage.", "فایل این پیوست در مخزن فایل‌های سرور پیدا نشد؛ به مسئول سامانه اطلاع دهید."),
            Map.entry("The field changed while its file was being uploaded.",
                    "هنگام ارسال فایل، نوع این فیلد تغییر کرد. دوباره ارسال کنید."),
            Map.entry("Attachment not found.", "پیوست پیدا نشد."),
            Map.entry("Attachment does not belong to this log sheet.", "این پیوست به این لاگ‌شیت تعلق ندارد."),
            Map.entry("Unsupported attachment file type.", "این نوع فایل برای پیوست پذیرفته نمی‌شود."),
            Map.entry("A stage photograph recorded with a use cannot be deleted.", "عکسی که همراه یک مرحله ثبت شده حذف نمی‌شود."),
            Map.entry("This log sheet has no round-level questions to attach to.", "این لاگ‌شیت پرسش سطح کار ندارد که پیوست به آن وصل شود."),
            Map.entry("fieldKey is required.", "فیلد پیوست مشخص نشده است."),
            Map.entry("formSubmissionId is required.", "شناسهٔ فرم ارسال نشده است."),
            Map.entry("An attachment sweep is already running.", "پاک‌سازی پیوست‌ها هم‌اکنون در حال اجراست."),
            Map.entry("No attachment sweep is running.", "پاک‌سازی پیوستی در حال اجرا نیست."),
            Map.entry("A custom log sheet is either without assets or has them, not both.", "لاگ‌شیت سفارشی یا بدون دارایی است یا با دارایی؛ هر دو با هم ممکن نیست."),
            Map.entry("Log sheet is required.", "لاگ‌شیت مشخص نشده است."),
            Map.entry("You may only edit questions on custom log sheets for units you supervise.", "فقط پرسش‌های لاگ‌شیت‌های سفارشی واحدهای تحت سرپرستی خود را می‌توانید تغییر دهید."),
            Map.entry("Form code is too long.", "کد فرم بیش از حد طولانی است."),
            Map.entry("Draft belongs to a different form definition.", "این پیش‌نویس متعلق به فرم دیگری است."),
            Map.entry("Unsupported review action.", "این اقدام برای فرم شناخته نشد."),
            Map.entry("formDefinitionId is required to create on submit.", "فرم مشخص نشده است."),
            Map.entry("checkId is required.", "شناسهٔ استعلام ارسال نشده است."),
            Map.entry("clientActionId is required.", "شناسهٔ درخواست ارسال نشده است."),
            Map.entry("submissionId is required.", "شناسهٔ فرم ارسال نشده است."),
            Map.entry("This log sheet is not yours to change.", "این لاگ‌شیت در اختیار شما نیست و نمی‌توانید آن را تغییر دهید."),
            Map.entry("operatorId is required.", "اپراتور انتخاب نشده است."),
            Map.entry("This log sheet cannot be completed.", "این لاگ‌شیت در وضعیت فعلی قابل ثبت نهایی نیست."),
            Map.entry("Access to this template is not allowed.", "دسترسی به این قالب مجاز نیست."),
            Map.entry("Asset history is not shown on the tablet.", "نمایش سابقهٔ تجهیز در تبلت برای شما فعال نیست."),
            Map.entry("Reference documents are not shown on the tablet.", "نمایش مستندات در تبلت برای شما فعال نیست."),
            Map.entry("Only admin or senior supervisor may create or edit log sheet templates.", "فقط مدیر سامانه یا سرپرست ارشد می‌تواند قالب لاگ‌شیت بسازد یا ویرایش کند."),
            Map.entry("Only admin or senior supervisor may edit or delete log sheet templates.", "فقط مدیر سامانه یا سرپرست ارشد می‌تواند قالب لاگ‌شیت را ویرایش یا حذف کند."),
            Map.entry("This template already has a hand-picked asset list.", "فهرست دارایی‌های این قالب از قبل دستی انتخاب شده است."),
            Map.entry("You may only manage templates for units you supervise.", "فقط قالب‌های واحدهای تحت سرپرستی خود را می‌توانید مدیریت کنید."),
            Map.entry("This reference list is not available.", "این فهرست مرجع در دسترس نیست."),
            Map.entry("Asset is not part of this log sheet.", "این دارایی جزو این لاگ‌شیت نیست."),
            Map.entry("NFC fault report not found.", "گزارش خرابی NFC پیدا نشد."),
            Map.entry("NFC fault report reason must be at most 2000 characters.", "شرح خرابی NFC حداکثر ۲۰۰۰ نویسه می‌پذیرد."),
            Map.entry("Only a system administrator can review NFC fault reports.", "فقط مدیر سامانه می‌تواند گزارش‌های خرابی NFC را بررسی کند."),
            Map.entry("ownerType is required.", "نوع مالک سند مشخص نشده است."),
            Map.entry("ownerId is required.", "مالک سند مشخص نشده است."));

    /**
     * The round-level half, which has a different prefix from the per-asset one.
     *
     * <p>Its own method because the per-asset detail begins by naming an asset — {@code (asset
     * 'P-101' / ...): field 'x': ...} — and every replacement in {@link
     * #translateFormDataValidationDetail} is anchored to that shape. Run over a sheet-level
     * message, which has no asset at all, half of them miss: the operator was shown
     * {@code field 'پرسش» اجباری است}, an English word and a quote that never opened. Found by
     * pressing the save button, not by any test.
     */
    private static String translateSheetFormDetail(String english) {
        return translateEntryLimits(english)
                .replace("': is not a valid choice from its list", "» انتخاب معتبری از فهرست مرجع نیست")
                .replace("': takes one choice only", "» فقط یک انتخاب می‌پذیرد")
                .replace("': has too many choices", "» بیش از حد مجاز انتخاب دارد")
                .replace("field '", "پرسش «")
                .replace("': required field is missing", "» اجباری است")
                .replace("': is outside the danger range", "» خارج از بازه خطر است")
                .replace("': must be a number", "» باید عدد باشد")
                .replace("': has an invalid option", "» گزینه نامعتبر دارد")
                .replace("': must be a boolean value", "» باید مقدار بولین باشد")
                // Anything this build has not learned to word yet still has its quote closed, so
                // the sentence reads as one rather than trailing off mid-word.
                .replace("': ", "»: ");
    }

    /**
     * A number outside its entry limit (roadmap §40), worded with the limit itself.
     *
     * <p>Run FIRST in both detail translators, on the raw sentence: each pattern is anchored on
     * the {@code ': } that closes the field name, which the later replacements rewrite. The
     * numbers come from {@code FieldValidationSupport.formatLimit}, which never writes an
     * exponent, so this pattern sees all of them — {@code 1.0E10} would leave half of the
     * sentence in English on an operator's screen.
     */
    private static String translateEntryLimits(String english) {
        String number = "(-?[0-9]+(?:\\.[0-9]+)?)";
        return english
                // Free text (§62): before «must be at most N», which would otherwise take the number
                // and leave the English word «characters» behind it.
                .replaceAll("': must be at most ([0-9]+) characters", "» حداکثر $1 نویسه می‌پذیرد")
                .replace("': must be plain text", "» باید متن ساده باشد")
                .replace("': unit is not readable", "» باید یک واحد عملیاتی باشد")
                .replace("': must be a whole number", "» باید عدد صحیح باشد")
                .replaceAll("': must be between " + number + " and " + number,
                        "» باید بین $1 و $2 باشد")
                .replaceAll("': must be at least " + number, "» باید حداقل $1 باشد")
                .replaceAll("': must be at most " + number, "» باید حداکثر $1 باشد");
    }

    private static String translateLineGroup(String english) {
        return english
                .replace("Line group value must be a list of rows", "زیرقلم باید فهرستی از ردیف‌ها باشد")
                .replaceAll("Line group allows at most (\\d+) rows", "زیرقلم حداکثر $1 ردیف می‌پذیرد")
                .replaceAll("Line group needs at least (\\d+) rows", "زیرقلم حداقل $1 ردیف لازم دارد")
                .replace("Line group minimum is above its maximum.", "حداقل ردیف از حداکثر بیشتر است.")
                .replace("A line group needs at least one column.", "زیرقلم حداقل یک ستون لازم دارد.")
                .replaceAll("Row (\\d+) needs the parameter value", "ردیف $1 مقدار پارامتر لازم دارد")
                .replace("A line column cannot use this type:", "این نوع برای ستون زیرقلم مجاز نیست:")
                .replace("Line column key is reserved:", "کلید ستون رزرو شده است:")
                .replace("Line column needs a key and a type.", "ستون زیرقلم کلید و نوع لازم دارد.")
                .replace("Duplicate line column key:", "کلید ستون تکراری است:")
                .replace("Lookup column needs a reference list:", "ستون فهرست مرجع بدون فهرست است:")
                .replace("Select column needs options:", "ستون انتخابی گزینه لازم دارد:")
                .replace("Only one column can follow the asset parameter.", "فقط یک ستون می‌تواند مقدار پارامتر باشد.")
                .replace("Only an asset-parameter group can follow a parameter.",
                        "فقط زیرقلم پارامترهای تجهیز می‌تواند مقدار پارامتر داشته باشد.")
                .replace("Asset-parameter lines need the header asset field:",
                        "زیرقلم پارامترها به فیلد تجهیز در سربرگ نیاز دارد:")
                .replace("Asset parameters need a resolved asset:", "پارامترها به تجهیز شناسایی‌شده نیاز دارند:")
                .replace("Asset parameter is repeated:", "پارامتر تجهیز تکراری است:")
                .replace("Asset parameter is not on this equipment:", "این پارامتر روی این تجهیز نیست:")
                .replace("Asset parameter is no longer on this equipment:", "این پارامتر دیگر روی این تجهیز نیست و مقدار قبلی باید بماند:")
                .replace("Line row needs an id:", "ردیف قلم شناسه ندارد:")
                .replace("Line row id is repeated:", "شناسه ردیف قلم تکراری است:")
                .replace("Row needs a parameter:", "ردیف پارامتر لازم دارد:")
                .replace("Unknown line group kind:", "نوع زیرقلم ناشناخته است:")
                .replace("Unknown asset criticality:", "اهمیت تجهیز نامعتبر است:")
                // Roadmap §64: a calculated field's formula, refused at the editor.
                .replace("A calculated field needs a formula.", "فیلد محاسباتی فرمول لازم دارد.")
                .replace("Unknown formula version.", "نسخهٔ فرمول ناشناخته است.")
                .replace("A calculated field needs one of: sum, subtract, multiply, divide, min, max, average.",
                        "عملیات فرمول را انتخاب کنید: جمع، تفریق، ضرب، تقسیم، کمینه، بیشینه یا میانگین.")
                .replace("A group cannot hold another group.", "داخل یک گروه نمی‌توان گروه دیگری گذاشت.")
                .replace("A formula takes at most three groups.", "فرمول حداکثر سه گروه می‌پذیرد.")
                .replace("A filled group is not used in the formula.",
                        "یکی از گروه‌ها پر شده ولی در ورودی‌های فرمول انتخاب نشده است؛ آن را انتخاب یا خالی کنید.")
                .replace("Only an average, a minimum or a maximum can leave out empty inputs.",
                        "فقط میانگین، کمینه و بیشینه می‌توانند ورودی خالی را نادیده بگیرند.")
                .replace("Say how many answers are enough: at least one and at most the number of inputs.",
                        "بنویسید دست‌کم چند ورودی باید پاسخ داشته باشد: از یک تا تعداد ورودی‌ها.")
                .replace("Decimals must be between 0 and 6.", "تعداد رقم اعشار باید بین ۰ و ۶ باشد.")
                .replace("A calculated field needs its operands.", "فیلد محاسباتی ورودی لازم دارد.")
                .replace("Subtract and divide take exactly two operands.", "تفریق و تقسیم دقیقاً دو ورودی می‌گیرند.")
                .replace("A formula takes two to eight operands.", "فرمول باید بین ۲ تا ۸ ورودی داشته باشد.")
                .replace("A formula needs at least one field; constants alone are not a reading.",
                        "فرمول دست‌کم یک فیلد لازم دارد؛ فقط عدد ثابت قرائت نیست.")
                .replace("A constant must be a number of at most 15 digits and 6 decimals.",
                        "عدد ثابت باید عددی با حداکثر ۱۵ رقم و ۶ رقم اعشار باشد.")
                .replace("An operand is a field or a constant.", "هر ورودی فرمول یا یک فیلد است یا یک عدد ثابت.")
                .replace("An operand names a field.", "ورودی فرمول باید یک فیلد را نام ببرد.")
                .replace("A calculated field cannot use itself.", "فیلد محاسباتی نمی‌تواند از خودش استفاده کند.")
                .replace("Formula field not found:", "فیلد فرمول پیدا نشد:")
                .replace("A formula may only use number fields:", "فرمول فقط فیلد عددی می‌پذیرد:")
                .replace("A calculated field belongs to the class, not to one asset.",
                        "فیلد محاسباتی را در کلاس تعریف کنید؛ روی یک تجهیز تنها تعریف نمی‌شود.")
                .replace("A calculated field cannot be required.", "فیلد محاسباتی اجباری نمی‌شود؛ سرور مقدارش را حساب می‌کند.")
                .replace("A formula field is used by a calculated field:", "این فیلد در فرمول یک فیلد محاسباتی به کار رفته است:")
                .replace("Rate of change limit must be greater than zero.",
                        "حد تغییر نسبت به قرائت قبلی باید بزرگ‌تر از صفر باشد.")
                .replace("Line media needs a row and a column.", "تصویر زیرقلم به ردیف و ستون نیاز دارد.")
                .replace("Line group has no such column:", "زیرقلم این ستون را ندارد:");
    }

    private static String translateFormDataValidationDetail(String english) {
        return translateEntryLimits(english)
                // Roadmap §31 Phase 2: a lookup answer whose SHAPE is wrong. A code the list does
                // not know is never refused — it is stored and flagged — so these are client bugs.
                .replace("': is not a valid choice from its list", "» انتخاب معتبری از فهرست مرجع نیست")
                .replace("': takes one choice only", "» فقط یک انتخاب می‌پذیرد")
                .replace("': has too many choices", "» بیش از حد مجاز انتخاب دارد")
                .replaceAll("Form data validation failed \\(assetId=(\\d+)\\):", "دارایی با شناسه $1:")
                .replace("Form data validation failed (asset '", "دارایی «")
                .replace("' / ", "» (کد ")
                .replace("'): field '", "»: فیلد «")
                .replace("): field '", "): فیلد «")
                // The second and later fields of one asset, which formatIssues joins with "; ".
                // Without this every field after the first kept an English word and a quote that
                // never opened — visible since an asset can now fail on two entry limits at once.
                .replace("; field '", "؛ فیلد «")
                .replace("': required field is missing", "» اجباری است")
                .replace("': is outside the danger range", "» خارج از بازه خطر است")
                .replace("': must be a number", "» باید عدد باشد")
                .replace("': has an invalid option", "» گزینه نامعتبر دارد")
                .replace("': must be a boolean value", "» باید مقدار بولین باشد");
    }

    private ErrorTranslator() {}

    public static String toFa(String english) {
        String plain = english == null ? null : PLAIN.get(english);
        if (plain != null) {
            return plain;
        }
        if ("Invalid history cursor or page size.".equals(english)) {
            return "محدوده یا اندازهٔ صفحهٔ سوابق فرم نامعتبر است.";
        }
        if ("The form has changed since it was opened. Review the latest server answers.".equals(english)) {
            return "نسخهٔ سرور تغییر کرده است. پاسخ‌های فعلی سرور را پیش از ذخیرهٔ مجدد بررسی کنید.";
        }
        if ("Original offline form schema could not be verified.".equals(english)) {
            return "تعریف اصلی فرم قدیمی قابل تأیید نیست. پاسخ‌ها روی دستگاه محفوظ‌اند؛ فرم جدید را با بازبینی پاسخ‌های قدیمی تکمیل کنید.";
        }
        if ("Referenced form attachments have not been delivered.".equals(english)) {
            return "پیوست ثبت‌شده برای این فیلد به سرور نرسیده است. پیوست را بررسی یا جایگزین کنید.";
        }
        if ("This reference list has no parent list.".equals(english)) {
            return "این فهرست مرجع والد ندارد؛ گزینهٔ فیلتر بر اساس والد را غیرفعال کنید.";
        }
        if (english != null && (english.contains("must fall inside the allowed dates")
                || english.contains("minutes before now") || english.contains("minutes after now"))) {
            return "تاریخ و ساعت واردشده خارج از بازهٔ مجاز فیلد است.";
        }
        if (english != null && (english.startsWith("The earliest date")
                || english.startsWith("The date and time range") || english.startsWith("The minutes before"))) {
            return "بازهٔ تاریخ نامعتبر است؛ ترتیب تاریخ‌ها و تعداد دقیقه‌های غیرمنفی را بررسی کنید.";
        }

        if ("Form schema version is not available.".equals(english)) {
            return "نسخهٔ تعریف فرم در دسترس نیست؛ اطلاعات محلی را نگه دارید و با مسئول سامانه تماس بگیرید.";
        }
        if ("Form schema version does not match the saved draft.".equals(english)) {
            return "تعریف فرم با پیش‌نویس ذخیره‌شده سازگار نیست؛ اطلاعات محلی حفظ شده است.";
        }
        if ("This form needs a newer app.".equals(english)) {
            return "برای این فرم نسخهٔ جدید برنامه لازم است.";
        }
        if ("Signing in with a one-time code needs a newer app.".equals(english)) {
            return "حساب شما با کد یک‌بارمصرف وارد می‌شود و این نسخهٔ برنامه جایی برای کد ندارد. برنامه را به‌روزرسانی کنید.";
        }
        if ("This round needs a newer app.".equals(english)) {
            return "برای این کار نسخهٔ جدید برنامه لازم است.";
        }
        if ("Instruction text is required.".equals(english)) {
            return "متن فقط‌خواندنی را بنویسید.";
        }
        if ("Instruction text is too long.".equals(english)) {
            return "متن فقط‌خواندنی بلندتر از ۲۰۰۰ نویسه است.";
        }
        if ("A form can have at most 20 read-only texts.".equals(english)) {
            return "هر فرم حداکثر ۲۰ متن فقط‌خواندنی دارد.";
        }
        if ("At most 20 read-only texts.".equals(english)) {
            return "حداکثر ۲۰ متن فقط‌خواندنی می‌توان گذاشت.";
        }
        if ("Instruction was not found.".equals(english)) {
            return "این متن فقط‌خواندنی پیدا نشد.";
        }
        if ("Instruction order is not a number.".equals(english)) {
            return "ترتیب متن فقط‌خواندنی باید عدد باشد.";
        }
        if ("Form schema contains unknown answer fields. Refresh the form definition.".equals(english)) {
            return "پاسخ‌هایی خارج از تعریف فرم وجود دارد؛ اطلاعات را نگه دارید و تعریف فرم را بررسی کنید.";
        }
        if (english != null) {
            english = translateLineGroup(english);
        }

        if ("Tablet tag is required.".equals(english)) {
            return "کد اموال الزامی است.";
        }
        if ("Field help text is too long.".equals(english)) {
            return "راهنمای فیلد بلندتر از ۵۰۰ نویسه است.";
        }
        if ("Tablet tag is too long.".equals(english)) {
            return "کد اموال بلندتر از حد مجاز است.";
        }
        if ("A tablet field is too long.".equals(english)) {
            return "یکی از مشخصات تبلت بلندتر از حد مجاز است.";
        }
        if ("Tablet notes are too long.".equals(english)) {
            return "یادداشت تبلت بلندتر از حد مجاز است.";
        }
        if ("Tablet type is required.".equals(english)) {
            return "نوع دستگاه الزامی است.";
        }
        if ("Tablet lifecycle is required.".equals(english)) {
            return "وضعیت تبلت الزامی است.";
        }
        if ("Tablet installation channel is not recognised.".equals(english)) {
            return "نحوهٔ استفاده از تبلت شناخته نشد.";
        }
        if ("An APK version is required when the tablet uses the APK.".equals(english)) {
            return "وقتی نحوهٔ استفاده APK است، نسخهٔ فعلی الزامی است.";
        }
        if ("APK version is too long.".equals(english)) {
            return "نسخهٔ APK بلندتر از حد مجاز است.";
        }
        if ("A SIM serial is required when the tablet has a SIM.".equals(english)) {
            return "وقتی دستگاه سیم‌کارت دارد، سریال سیم‌کارت باید ۱۸ تا ۲۲ رقم باشد.";
        }
        if ("IMEI must be 15 digits.".equals(english)) {
            return "IMEI باید ۱۵ رقم باشد.";
        }
        if ("The two IMEIs must be different.".equals(english)) {
            return "دو IMEI باید متفاوت باشند.";
        }
        if ("IMEI and SIM serial must be digits.".equals(english)) {
            return "سریال سیم‌کارت و IMEI فقط رقم هستند.";
        }
        if ("A tablet in service must be assigned to an operational unit.".equals(english)) {
            return "تبلتی که در خدمت است باید به یک واحد عملیاتی تحویل شده باشد.";
        }
        if ("A tablet's inventory tag cannot be changed.".equals(english)) {
            return "کد اموال بعد از ثبت تغییر نمی‌کند.";
        }
        if ("Tablet not found.".equals(english)) {
            return "تبلت پیدا نشد.";
        }
        if ("Operational unit not found.".equals(english)) {
            return "واحد عملیاتی پیدا نشد.";
        }
        if ("You cannot assign this tablet to that unit.".equals(english)
                || "You cannot leave a tablet outside a unit you can see.".equals(english)) {
            return "این واحد در محدودهٔ دسترسی شما نیست.";
        }
        if ("Custodian not found.".equals(english)) {
            return "تحویل‌گیرنده پیدا نشد.";
        }
        if ("Custodian is not an active user.".equals(english)) {
            return "تحویل‌گیرنده باید کاربر فعال باشد.";
        }
        if ("This tablet was changed by someone else. Reload and try again.".equals(english)) {
            return "این تبلت هم‌زمان توسط شخص دیگری تغییر کرده است. صفحه را تازه کنید و دوباره ذخیره کنید.";
        }
        if ("Device enrolment is off, so a tablet cannot be linked to an enrolled device.".equals(english)) {
            return "ثبت دستگاه خاموش است؛ تا وقتی روشن نشود تبلت به دستگاه ثبت‌شده وصل نمی‌شود.";
        }
        if ("Enrolled device not found.".equals(english)) {
            return "دستگاه ثبت‌شده پیدا نشد.";
        }
        if ("Only an approved device can be linked.".equals(english)) {
            return "فقط دستگاه تأییدشده را می‌توان وصل کرد.";
        }
        if ("That enrolled device is already linked to another tablet.".equals(english)) {
            return "این دستگاه ثبت‌شده قبلاً به تبلت دیگری وصل شده است.";
        }
        if (english == null || english.isBlank()) {
            return FaMessages.genericError();
        }
        if (english.startsWith("Duplicate tablet tag:")) {
            return "کد اموال تکراری است:" + english.substring("Duplicate tablet tag:".length());
        }
        if (english.startsWith("Duplicate tablet serial:")) {
            return "سریال دستگاه تکراری است:" + english.substring("Duplicate tablet serial:".length());
        }
        if (english.startsWith("Duplicate IMEI:")) {
            return "این IMEI قبلاً ثبت شده است:" + english.substring("Duplicate IMEI:".length());
        }
        if ("This unit has tablets and cannot be deleted.".equals(english)) {
            return "این واحد تبلت تحویل‌شده دارد و قابل حذف نیست.";
        }
        // Carries two numbers (actual, maximum), so it is matched by prefix and rewritten
        // rather than looked up: the person reading it needs to know how far over they are —
        // "too many" alone does not say whether to drop one asset or rethink the scope.
        if (english.startsWith("Parameter not issued:") || english.startsWith("Missing parameter binding:")
                || english.startsWith("Empty parameter list:") || english.startsWith("Missing conditional parameter:")) {
            return english.replace("Parameter not issued:", "پارامتر خارج از تعریف صادرشده:")
                    .replace("Missing parameter binding:", "پارامتر انتخابی دیگر موجود نیست:")
                    .replace("Empty parameter list:", "فهرست پارامترهای تجهیز خالی است:")
                    .replace("Missing conditional parameter:", "پارامتر وابسته را هم انتخاب کنید:")
                    .replace("class ", "کلاس ").replace("asset ", "تجهیز ");
        }
        if (english.equals("Parameter target outside template scope.")) return "کلاس یا تجهیز خارج از محدودهٔ قالب است.";
        if (english.equals("Parameter rules have changed. Reload the template.")) return "انتخاب‌ها تغییر کرده‌اند. صفحه را تازه کنید.";
        if (english.equals("Invalid parameter rules.")) return "تنظیمات پارامترها معتبر نیست.";
        if (english.equals("Update the app to open this parameter round.")) return "برای دریافت این لاگ‌شیت برنامه را به‌روز کنید.";
        if (english.startsWith("Log sheet asset count exceeds the limit:")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("([0-9]+) assets, maximum is ([0-9]+)")
                    .matcher(english);
            if (m.find()) {
                return "این لاگ‌شیت شامل " + m.group(1) + " دارایی می‌شود و از حداکثر مجاز ("
                        + m.group(2) + " دارایی) بیشتر است. محدوده را کوچک‌تر کنید یا تعداد "
                        + "دارایی‌های انتخاب‌شده را کم کنید.";
            }
            return "تعداد دارایی‌های این لاگ‌شیت از حداکثر مجاز بیشتر است.";
        }
        // A custom sheet's own questions. Each says what to do instead, because each refusal
        // has a different right next step: go to the template, accept that the round is over, or
        // leave the list alone because answers already depend on it.
        if (english.startsWith("A template-raised log sheet gets its questions from its template")) {
            return "این لاگ شیت از یک قالب ساخته شده است؛ پرسش‌هایش در همان قالب ویرایش می‌شوند.";
        }
        if (english.startsWith("This ") && english.endsWith(" is outside the operational units you administer.")) {
            return "این مورد جزو محدودهٔ واحدهای تحت مدیریت شما نیست.";
        }
        if (english.startsWith("This log sheet is finished")) {
            return "کار این لاگ شیت تمام شده و پرسش‌هایش دیگر قابل تغییر نیستند.";
        }
        if (english.startsWith("This log sheet's questions are already answered")) {
            return "به پرسش‌های این لاگ شیت پاسخ داده شده و فهرست آن‌ها قطعی شده است؛ "
                    + "تغییر این فهرست، پاسخ‌های ثبت‌شده را بی‌صاحب می‌کند.";
        }
        // Ad-hoc field forms (V29 / carrier 3).
        if (english.startsWith("Duplicate form code:")) {
            return "کد فرم تکراری است:" + english.substring("Duplicate form code:".length());
        }
        if (english.startsWith("Form definition not found:")) {
            return "فرم پیدا نشد.";
        }
        if (english.startsWith("Form code is required.")) {
            return "کد فرم الزامی است.";
        }
        if (english.startsWith("Form title is required.")) {
            return "عنوان فرم الزامی است.";
        }
        if (english.startsWith("At least one operational unit is required.")) {
            return "حداقل یک واحد عملیاتی الزامی است.";
        }
        if (english.startsWith("Form code cannot change once a submission exists.")) {
            return "کد فرم پس از اولین ارسال قابل تغییر نیست.";
        }
        if (english.startsWith("Form definition cannot be deleted while submissions exist")) {
            return "فرمی که ارسال دارد حذف نمی‌شود؛ آن را غیرفعال کنید.";
        }
        if (english.startsWith("Form field not found:")) {
            return "فیلد فرم پیدا نشد.";
        }
        if (english.startsWith("Form field key cannot change once a submission exists.")) {
            return "کلید فیلد پس از اولین ارسال قابل تغییر نیست.";
        }
        if (english.startsWith("Form field cannot be deleted once a submission exists")) {
            return "فیلد پس از اولین ارسال حذف نمی‌شود؛ آن را غیرفعال کنید.";
        }
        if (english.startsWith("Form submission not found:")) {
            return "ارسال فرم پیدا نشد.";
        }
        // V74: the approval policy and the number a verifier looks a filing up by.
        if (english.startsWith("Form submission validation: a form number is required")) {
            int colon = english.indexOf("): ");
            return "شمارهٔ فرم لازم است (فقط حرف و رقم، حداکثر ۶۴ نویسه)"
                    + (colon > 0 ? ": " + english.substring(colon + 3) : ".");
        }
        if (english.startsWith("Form submission validation: this form number is already used")) {
            return "این شماره قبلاً برای ثبت دیگری از همین فرم به کار رفته است؛ شمارهٔ دیگری وارد کنید.";
        }
        if (english.startsWith("Form submission validation: the end of validity must be after its start.")) {
            return "پایان اعتبار باید بعد از شروع آن باشد.";
        }
        if (english.startsWith("Form submission validation: the start of validity is required")) {
            return "تاریخ و ساعت شروع اعتبار لازم است" + english.substring(english.indexOf("required") + 8);
        }
        if (english.startsWith("Form submission validation: the end of validity is required")) {
            return "تاریخ و ساعت پایان اعتبار لازم است" + english.substring(english.indexOf("required") + 8);
        }
        if (english.startsWith("Form submission validation:") && english.endsWith("is not in this filing's form version.")) {
            return "فیلد شماره یا اعتبار در نسخهٔ این فرم نیست؛ با مسئول سامانه تماس بگیرید.";
        }
        switch (english) {
            case "This form is filed from the panel only." -> {
                return "این فرم فقط از پنل ثبت می‌شود و از تبلت پذیرفته نشد؛ آنچه پر کرده‌اید روی همین دستگاه می‌ماند.";
            }
            case "This form is not approved: its filings are final when submitted." -> {
                return "این فرم تأیید ندارد؛ ارسال آن نهایی است.";
            }
            case "A filing that requires approval cannot be approved by the person who filed or last edited it." -> {
                return "فرمی را که نیازمند تأیید است، ثبت‌کننده یا آخرین ویرایش‌کنندهٔ آن نمی‌تواند تأیید کند.";
            }
            case "A reason is required to return a filing that requires approval." -> {
                return "برای بازگرداندن فرمی که نیازمند تأیید است، دلیل را بنویسید.";
            }
            case "Unknown verification method." -> {
                return "روش استعلام نامعتبر است.";
            }
            case "The form number is not valid." -> {
                return "شمارهٔ واردشده معتبر نیست؛ فقط حرف و رقم وارد کنید.";
            }
            case "Too many lookups in the last minute. Wait a moment and try again." -> {
                return "تعداد استعلام‌ها در یک دقیقهٔ اخیر زیاد است؛ کمی صبر کنید و دوباره تلاش کنید.";
            }
            case "Too many data purge reports in one day. Try again later." -> {
                return "تعداد گزارش‌های دیتای پاک‌شده در یک شبانه‌روز زیاد است؛ بعداً دوباره تلاش می‌شود.";
            }
            case "The note is too long." -> {
                return "توضیح طولانی است (حداکثر ۱۰۰۰ نویسه).";
            }
            case "Recording a use is not enabled for this form." -> {
                return "ثبت استفاده برای این فرم فعال نیست.";
            }
            case "Choose one of the actions this form records." -> {
                return "یکی از موارد ثبتِ تعریف‌شده برای این فرم را انتخاب کنید.";
            }
            case "The lookup does not belong to this filing." -> {
                return "این استعلام مربوط به همین فرم نیست؛ دوباره استعلام کنید.";
            }
            case "clientActionId was already used for another filing." -> {
                return "شناسهٔ این ثبت قبلاً برای فرم دیگری به کار رفته است.";
            }
            default -> {
            }
        }
        if (english.startsWith("Form submission validation failed:")) {
            return "اعتبارسنجی فرم ناموفق: "
                    + translateSheetFormDetail(english.substring("Form submission validation failed:".length()).trim());
        }
        if (english.startsWith("Submitted form is immutable.")
                || english.startsWith("Submitted form cannot be edited.")) {
            return "ارسال نهایی‌شده قابل ویرایش نیست.";
        }
        if (english.startsWith("Only the author may edit a draft form submission.")) {
            return "فقط نویسنده می‌تواند پیش‌نویس را ویرایش کند.";
        }
        if (english.startsWith("Only the author may discard a draft form submission.")) {
            return "فقط نویسنده می‌تواند پیش‌نویس را لغو کند.";
        }
        if (english.equals("The draft has changed or has review history.")) return "پیش‌نویس تغییر کرده یا سابقهٔ بررسی دارد.";
        if (english.equals("Delivery key already used.")) return "شناسهٔ ارسال قبلاً استفاده شده است.";
        if (english.equals("Conflicting offline evidence.")) return "اطلاعات آفلاین با نسخهٔ سرور تفاوت دارد.";
        if (english.startsWith("Only a draft can be discarded.")) {
            return "فقط پیش‌نویس را می‌توان لغو کرد.";
        }
        if (english.startsWith("Form is not available for filling.")) {
            return "این فرم برای تکمیل در دسترس نیست.";
        }
        if (english.startsWith("Filing unit is not linked to this form.")
                || english.startsWith("Subject unit is not linked to this form.")) {
            return "واحد ثبت‌کننده به این فرم متصل نیست.";
        }
        if (english.startsWith("Reporter unit is outside the caller's scope.")) {
            return "واحد ثبت‌کننده خارج از محدودهٔ دسترسی شماست.";
        }
        if (english.startsWith("Reporter unit is required.")
                || english.startsWith("Reporter unit and subject unit are required.")) {
            return "انتخاب واحد ثبت‌کننده الزامی است.";
        }
        if (english.startsWith("Form submission is not visible.")) {
            return "این ارسال فرم در محدودهٔ دسترسی شما نیست.";
        }
        if (english.startsWith("This unit is not offered by the field: ")) {
            return "این واحد در فیلد «" + english.substring("This unit is not offered by the field: ".length()) + "» قابل انتخاب نیست.";
        }
        if (english.startsWith("Asset is outside this field's coverage:")) {
            return "این تجهیز در محدودهٔ این فیلد نیست:" + english.substring("Asset is outside this field's coverage:".length());
        }
        if (english.startsWith("Only submitted form submissions can be approved.")) {
            return "فقط ارسال نهایی‌شده را می‌توان تأیید کرد.";
        }
        if (english.startsWith("Only approved form submissions can have their approval withdrawn.")) {
            return "فقط ارسال تأییدشده را می‌توان از حالت تأیید خارج کرد.";
        }
        if (english.startsWith("Only submitted form submissions can be voided.")) {
            return "فقط ارسال نهایی‌شده را می‌توان ابطال کرد.";
        }
        if (english.startsWith("Only voided form submissions can be restored to submitted.")) {
            return "فقط ارسال ابطال‌شده را می‌توان به ثبت نهایی بازگرداند.";
        }
        if (english.startsWith("Attachment does not belong to this form submission.")) {
            return "این پیوست به این ارسال فرم تعلق ندارد.";
        }
        if (english.startsWith("Unknown form submission status:")) {
            return "وضعیت ارسال فرم نامعتبر است.";
        }
        if (english.startsWith("clientActionId is required for final submit.")) {
            return "شناسهٔ عملیات برای ثبت نهایی الزامی است.";
        }
        if (english.startsWith("Provide either logSheetId or formSubmissionId")) {
            return "یکی از شناسهٔ لاگ‌شیت یا شناسهٔ ارسال فرم را بفرستید، نه هر دو را.";
        }
        if (english.startsWith("logSheetId or formSubmissionId is required.")) {
            return "شناسهٔ لاگ‌شیت یا شناسهٔ ارسال فرم الزامی است.";
        }
        if (english.startsWith("Duplicate asset code:")) {
            return "کد دارایی تکراری است:" + english.substring("Duplicate asset code:".length());
        }
        if (english.startsWith("Duplicate asset class name in file:")) {
            return "نام کلاس در همین فایل تکراری است:" + english.substring("Duplicate asset class name in file:".length());
        }
        if (english.startsWith("Duplicate asset class name:")) {
            return "نام کلاس دارایی تکراری است:" + english.substring("Duplicate asset class name:".length());
        }
        if (english.startsWith("Asset class name is too long.")) {
            return "نام کلاس دارایی بیش از ۲۵۵ کاراکتر است.";
        }
        if (english.startsWith("Duplicate NFC tag in file:")) {
            return "تگ NFC تکراری در همین فایل:" + english.substring("Duplicate NFC tag in file:".length());
        }
        if (english.startsWith("Duplicate NFC tag:")) {
            return "شناسه NFC تکراری است:" + english.substring("Duplicate NFC tag:".length());
        }
        if (english.startsWith("A reason is required to cancel a log sheet.")) {
            return "برای لغو کار، نوشتن دلیل لازم است.";
        }
        if (english.startsWith("Action comment is too long.")) {
            return "توضیح واردشده بیش از حد طولانی است (حداکثر ۱۰۰۰ کاراکتر).";
        }
        // The dashboard refuses an unrecognised window instead of silently showing another one.
        // The value itself is deliberately not echoed: it came from the query string, and this
        // sentence is rendered into the page.
        // The log-sheet list's filters (roadmap §26). The offending value is not echoed: it came
        // from the query string and this sentence is rendered into the page.
        if (english.startsWith("Invalid log sheet filter:")) {
            return "یکی از فیلترهای فهرست لاگ‌شیت نامعتبر است؛ فیلترها را پاک کنید و دوباره انتخاب کنید.";
        }
        if (english.startsWith("Unknown log sheet date field:")) {
            return "ستون تاریخِ فیلتر شناخته نشد؛ یکی از «تاریخ ایجاد»، «مهلت تکمیل» یا «زمان تکمیل» را انتخاب کنید.";
        }
        if (english.startsWith("Log sheet date range is empty")) {
            return "بازه تاریخ خالی است: «از» باید پیش از «تا» باشد.";
        }
        // Reference data — lookup lists, items and their Excel import (V22, roadmap §31). Each
        // refusal names the next step; a value echoed back came from the administrator's own
        // form or file, and every page renders it escaped.
        if (english.startsWith("Lookup list not found.")) {
            return "فهرست مرجع پیدا نشد.";
        }
        if (english.startsWith("Duplicate lookup list code:")) {
            return "کد فهرست مرجع تکراری است:" + english.substring("Duplicate lookup list code:".length());
        }
        if (english.startsWith("Invalid lookup list code.")) {
            return "کد فهرست فقط می‌تواند حروف انگلیسی، رقم، خط تیره و زیرخط باشد (حداکثر ۵۰ نویسه)؛ مثلاً PERSONNEL.";
        }
        if (english.startsWith("A lookup list's code cannot be changed.")) {
            return "کد فهرست مرجع بعد از ساخت قابل تغییر نیست؛ فرم‌ها و سامانه‌های بیرونی با همین کد به آن اشاره می‌کنند.";
        }
        if (english.startsWith("Lookup list name is required.")) {
            return "نام فهرست مرجع الزامی است.";
        }
        if (english.startsWith("Lookup list name is too long.")) {
            return "نام فهرست مرجع بیش از حد طولانی است (حداکثر ۲۵۵ نویسه).";
        }
        if (english.startsWith("Lookup list description is too long.")) {
            return "توضیح فهرست مرجع بیش از حد طولانی است (حداکثر ۱۰۰۰ نویسه).";
        }
        if (english.startsWith("A lookup list cannot be its own parent.")) {
            return "یک فهرست نمی‌تواند والد خودش باشد.";
        }
        if (english.startsWith("This parent list would make a cycle of lookup lists.")) {
            return "با این انتخاب، فهرست‌ها والد یکدیگر می‌شوند (حلقه)؛ فهرست والد دیگری انتخاب کنید.";
        }
        if (english.startsWith("The parent list cannot change while items name a parent.")) {
            return "تا وقتی موردی از این فهرست والد دارد، فهرست والد عوض نمی‌شود؛ ابتدا والد موردها را خالی کنید.";
        }
        // Roadmap §31 Phase 2 — the guards that keep a delete from losing anything. Each says what
        // to do instead: deactivate, which keeps every recorded answer and every device's copy whole.
        if (english.startsWith("A form field draws from this lookup list.")) {
            return "فیلدی از این فهرست مرجع استفاده می‌کند و حذف آن ممکن نیست. فهرست را غیرفعال کنید.";
        }
        if (english.startsWith("This lookup list has been downloaded to a device.")) {
            return "این فهرست مرجع به دستگاهی ارسال شده و سابقهٔ آن باید بماند؛ حذف ممکن نیست. فهرست را غیرفعال کنید.";
        }
        if (english.startsWith("This lookup item may be on a device.")) {
            return "این مورد ممکن است روی دستگاهی باشد و پاسخی آفلاین به آن اشاره کند؛ حذف ممکن نیست. آن را غیرفعال کنید.";
        }
        if (english.startsWith("A recorded answer names this lookup item.")) {
            return "پاسخ ثبت‌شده‌ای به این مورد اشاره می‌کند؛ حذف ممکن نیست. آن را غیرفعال کنید.";
        }
        if (english.startsWith("The device lease must be between")) {
            return "مدت نگهداری روی دستگاه باید بین ۱ تا ۷۲۰ ساعت باشد.";
        }
        if (english.startsWith("A lookup field needs a reference list.")) {
            return "برای فیلد «فهرست مرجع» باید یک فهرست انتخاب شود.";
        }
        if (english.startsWith("Reference list not found:")) {
            return "فهرست مرجع پیدا نشد:" + english.substring("Reference list not found:".length());
        }
        if (english.startsWith("The asset status field cannot be a lookup field.")) {
            return "فیلد «status» دارایی نمی‌تواند از نوع فهرست مرجع باشد.";
        }
        if (english.contains("datetime must hold a valid date and time")) {
            return "تاریخ و ساعت معتبر نیست.";
        }
        if (english.startsWith("This reference list is not needed by any round assigned to you.")) {
            return "این فهرست مرجع برای هیچ لاگ‌شیت بازِ واگذارشده به شما لازم نیست.";
        }
        if (english.startsWith("This lookup list still has items.")) {
            return "این فهرست مورد دارد و حذف نمی‌شود؛ به‌جای حذف، آن را غیرفعال کنید.";
        }
        if (english.startsWith("This lookup list is the parent of another list.")) {
            return "این فهرست والد فهرست دیگری است و حذف نمی‌شود؛ ابتدا والد آن فهرست را عوض کنید.";
        }
        if (english.startsWith("A lookup list may declare at most")) {
            return "هر فهرست حداکثر ۳۰ ستون می‌تواند داشته باشد.";
        }
        if (english.startsWith("Invalid lookup column key.")) {
            return "کلید ستون باید با حرف انگلیسی شروع شود و فقط حروف انگلیسی، رقم و زیرخط داشته باشد (حداکثر ۵۰ نویسه)؛ مثلاً unit.";
        }
        if (english.startsWith("This lookup column key is reserved.")) {
            return "این کلید رزرو شده است (code، label، parentCode، sortOrder و active)؛ کلید دیگری انتخاب کنید.";
        }
        if (english.startsWith("Duplicate lookup column key:")) {
            return "ستونی با همین کلید وجود دارد:" + english.substring("Duplicate lookup column key:".length());
        }
        if (english.startsWith("Lookup column label is required.")) {
            return "عنوان ستون الزامی است.";
        }
        if (english.startsWith("Lookup column label is too long.")) {
            return "عنوان ستون بیش از حد طولانی است (حداکثر ۱۰۰ نویسه).";
        }
        if (english.startsWith("Lookup column not found.")) {
            return "ستون پیدا نشد.";
        }
        if (english.startsWith("Unknown lookup column:")) {
            return "ستونی با این کلید در فهرست تعریف نشده است:" + english.substring("Unknown lookup column:".length());
        }
        if (english.startsWith("Lookup item not found.")) {
            return "مورد پیدا نشد.";
        }
        if (english.startsWith("Duplicate lookup item code:")) {
            return "در این فهرست موردی با همین کد ثبت شده است:" + english.substring("Duplicate lookup item code:".length());
        }
        if (english.startsWith("Lookup item code is required.")) {
            return "کد مورد الزامی است.";
        }
        if (english.startsWith("Lookup item code is too long.")) {
            return "کد مورد بیش از حد طولانی است (حداکثر ۱۰۰ نویسه).";
        }
        if (english.startsWith("Invalid lookup item code.")) {
            return "کد مورد نمی‌تواند فاصله یا نویسه‌ی نامرئی داشته باشد.";
        }
        if (english.startsWith("A lookup item's code cannot be changed.")) {
            return "کد مورد بعد از ثبت تغییر نمی‌کند؛ سوابقی که این کد را ثبت کرده‌اند به همین کد تکیه دارند.";
        }
        if (english.startsWith("Lookup item label is required.")) {
            return "عنوان مورد الزامی است.";
        }
        if (english.startsWith("Lookup item label is too long.")) {
            return "عنوان مورد بیش از حد طولانی است (حداکثر ۲۵۵ نویسه).";
        }
        if (english.startsWith("Lookup item value is too long:")) {
            return "مقدار ستون بیش از حد طولانی است (حداکثر ۵۰۰ نویسه):" + english.substring("Lookup item value is too long:".length());
        }
        if (english.startsWith("Lookup item values may not contain control characters.")) {
            return "مقدارها نمی‌توانند نویسه‌ی کنترلی (مانند شکست خط) داشته باشند.";
        }
        if (english.startsWith("An anonymised lookup item cannot be changed.")) {
            return "این مورد ناشناس شده و دیگر قابل ویرایش یا فعال‌سازی نیست.";
        }
        if (english.startsWith("This lookup item is already anonymised.")) {
            return "این مورد قبلاً ناشناس شده است.";
        }
        if (english.startsWith("This lookup item is the parent of other items.")) {
            return "موردهای فهرست دیگری این مورد را والد خود دارند و حذف نمی‌شود؛ به‌جای حذف، آن را غیرفعال کنید.";
        }
        if (english.startsWith("This lookup list has no parent list.")) {
            return "این فهرست فهرست والد ندارد؛ «کد والد» را خالی بگذارید یا ابتدا فهرست والد را تعیین کنید.";
        }
        if (english.startsWith("Parent item not found in the parent list:")) {
            return "این کد در فهرست والد پیدا نشد:" + english.substring("Parent item not found in the parent list:".length());
        }
        if (english.startsWith("Sort order must be a whole number:")) {
            return "ترتیب باید عدد صحیح باشد:" + english.substring("Sort order must be a whole number:".length());
        }
        if (english.startsWith("Unknown lookup import mode.")) {
            return "حالت ایمپورت شناخته نشد.";
        }
        if (english.startsWith("Choose an Excel file to import.")) {
            return "یک فایل اکسل برای ایمپورت انتخاب کنید.";
        }
        if (english.startsWith("The import preview has expired.")) {
            return "پیش‌نمایش منقضی شده یا کنار گذاشته شده است؛ فایل را دوباره بارگذاری کنید.";
        }
        if (english.startsWith("The file is not a readable Excel workbook.")) {
            return "فایل یک کارپوشه‌ی اکسل (xlsx) خوانا نیست.";
        }
        if (english.startsWith("The import file has no sheet.")) {
            return "فایل سرستون ندارد؛ از «دریافت قالب خالی» شروع کنید.";
        }
        if (english.startsWith("The import file has no header row.")) {
            return "فایل سرستون ندارد؛ از «دریافت قالب خالی» شروع کنید.";
        }
        if (english.startsWith("A column appears twice in the import file:")) {
            return "این سرستون دو بار در فایل آمده است:" + english.substring("A column appears twice in the import file:".length());
        }
        if (english.startsWith("The import file must have a «code» and a «label» column.")) {
            return "فایل باید ستون‌های «code» و «label» را داشته باشد.";
        }
        if (english.startsWith("Formulas are not accepted in an import file.")) {
            return "فرمول در فایل ایمپورت پذیرفته نیست؛ مقدار را به‌صورت متن وارد کنید.";
        }
        if (english.startsWith("A value sits under a column with no header.")) {
            return "مقداری زیر ستونی بدون سرستون آمده است.";
        }
        if (english.startsWith("An anonymised lookup item cannot be imported:")) {
            return "این مورد ناشناس شده و با ایمپورت تغییر نمی‌کند:" + english.substring("An anonymised lookup item cannot be imported:".length());
        }
        if (english.startsWith("The import file is not the one that was previewed.")) {
            return "فایل با فایلِ پیش‌نمایش‌شده یکی نیست؛ دوباره بارگذاری کنید.";
        }
        if (english.startsWith("The import file has errors; nothing was applied.")) {
            return "فایل خطا دارد و هیچ تغییری اعمال نشد.";
        }
        if (english.startsWith("The lookup list changed since the preview.")) {
            return "از زمان پیش‌نمایش، فهرست تغییر کرده است؛ پیش‌نمایش را تازه کنید و دوباره بررسی کنید.";
        }
        if (english.startsWith("Confirm the number of items this import deactivates.")) {
            return "تعداد موردهایی که غیرفعال می‌شوند باید تأیید شود.";
        }
        if (english.startsWith("The import file changes nothing in this lookup list.")) {
            return "این فایل چیزی را در فهرست تغییر نمی‌دهد؛ چیزی اعمال نشد.";
        }
        if (english.startsWith("Unknown column in the import file:")) {
            return "سرستون ناشناخته در فایل:" + english.substring("Unknown column in the import file:".length())
                    + " — سرستون‌ها باید همان کلیدهای قالب باشند؛ هیچ تغییری اعمال نشد.";
        }
        if (english.startsWith("Duplicate code in the file:")) {
            return "کد تکراری در همین فایل:" + english.substring("Duplicate code in the file:".length())
                    .replace("(row ", "(ردیف ");
        }
        if (english.startsWith("Unrecognised value in «active»:")) {
            return "مقدار ستون «active» شناخته نشد (فعال/غیرفعال، بله/خیر، true/false یا ۱/۰):"
                    + english.substring("Unrecognised value in «active»:".length());
        }
        // Log-sheet categories (V19, roadmap §28). Each refusal names the next step.
        if (english.startsWith("Log sheet category not found.")) {
            return "دسته لاگ‌شیت پیدا نشد.";
        }
        if (english.startsWith("Duplicate log sheet category code:")) {
            return "کد دسته تکراری است:" + english.substring("Duplicate log sheet category code:".length());
        }
        if (english.startsWith("Invalid log sheet category code.")) {
            return "کد دسته فقط می‌تواند حروف انگلیسی، رقم، خط تیره و زیرخط باشد (حداکثر ۵۰ نویسه)؛ مثلاً SAFETY.";
        }
        if (english.startsWith("A log sheet category's code cannot be changed.")) {
            return "کد دسته بعد از ساخت قابل تغییر نیست؛ گزارش‌ها و سامانه‌های بیرونی با همین کد گروه‌بندی می‌کنند.";
        }
        if (english.startsWith("Log sheet category name is required.")) {
            return "نام دسته الزامی است.";
        }
        if (english.startsWith("Log sheet category name is too long.")) {
            return "نام دسته بیش از حد طولانی است (حداکثر ۲۵۵ نویسه).";
        }
        if (english.startsWith("This log sheet category is used by a template.")) {
            return "این دسته در دست‌کم یک قالب انتخاب شده و حذف نمی‌شود؛ می‌توانید آن را غیرفعال کنید.";
        }
        if (english.startsWith("This log sheet category is used by log sheets.")) {
            return "لاگ‌شیت‌هایی با این دسته ثبت شده‌اند و حذف آن تاریخچه را بی‌دسته می‌کند؛ به‌جای حذف، آن را غیرفعال کنید.";
        }
        if (english.startsWith("This asset entry has form readings or alarms and cannot be deleted.")) {
            return "برای این دارایی مقدار فرم، هشدار، سابقهٔ وضعیت یا نیاز نگهداری ثبت شده است "
                    + "و حذف آن این سوابق را پاک می‌کند؛ به‌جای حذف، دارایی را غیرفعال کنید.";
        }
        if (english.startsWith("This asset entry has recorded history and cannot be deleted.")) {
            return "برای این دارایی تاریخچه ثبت شده است (تغییر وضعیت، فعال/غیرفعال‌سازی یا درخواست تغییر وضعیت) "
                    + "و حذف آن این تاریخچه را پاک می‌کند؛ به‌جای حذف، دارایی را غیرفعال کنید.";
        }
        if (english.startsWith("This log sheet template has raised log sheets and cannot be deleted.")) {
            return "با این قالب لاگ‌شیت تولید شده است و حذف نمی‌شود؛ به‌جای حذف، زمان‌بندی آن را غیرفعال کنید.";
        }
        if (english.startsWith("This log sheet category is used by an integration API key.")) {
            return "دست‌کم یک کلید یکپارچه‌سازی به این دسته محدود شده است؛ ابتدا محدوده آن کلید را تغییر دهید یا دسته را غیرفعال کنید.";
        }
        if (english.startsWith("This log sheet category is inactive.")) {
            return "این دسته غیرفعال است و برای قالب یا لاگ‌شیت جدید قابل انتخاب نیست.";
        }
        if (english.startsWith("Unknown dashboard period:")) {
            return "بازه زمانی درخواست‌شده شناخته نشد؛ داشبورد با بازه پیش‌فرض نمایش داده شد.";
        }
        if (english.startsWith("Duplicate NFC serial in file:")) {
            return "سریال NFC تکراری در همین فایل:" + english.substring("Duplicate NFC serial in file:".length());
        }
        if (english.startsWith("Duplicate NFC serial:")) {
            return "سریال NFC تکراری است:" + english.substring("Duplicate NFC serial:".length());
        }
        if (english.startsWith("This sub function is already assigned to another active asset")) {
            return "این تابع فرعی قبلاً به یک دارایی فعال دیگر وصل شده است. ابتدا آن دارایی را غیرفعال کنید.";
        }
        if (english.startsWith("This sub function is already assigned to another asset")) {
            return "این تابع فرعی قبلاً به دارایی دیگری وصل شده است.";
        }
        if (english.startsWith("Duplicate sub function in file:")) {
            return "تابع فرعی تکراری در همین فایل:" + english.substring("Duplicate sub function in file:".length());
        }
        if (english.startsWith("System roles cannot be edited.")) {
            return "نقش‌های سیستمی قابل ویرایش نیستند. برای سفارشی‌سازی، از «ساخت نقش مشابه» استفاده کنید و کپی را ویرایش کنید.";
        }
        if (english.startsWith("This is the last active administrator and cannot be deleted.")) {
            return "این تنها مدیر سیستمِ فعال است و قابل حذف نیست. ابتدا یک مدیر سیستم دیگر تعریف کنید.";
        }
        if (english.startsWith("This is the last active administrator and must keep the ADMIN role")) {
            return "این تنها مدیر سیستمِ فعال است؛ نمی‌توان آن را غیرفعال کرد یا نقش «مدیر سیستم» را از آن گرفت. ابتدا یک مدیر سیستم دیگر تعریف کنید.";
        }
        if (english.startsWith("Duplicate role code:")) {
            return "کد نقش تکراری است:" + english.substring("Duplicate role code:".length());
        }
        if (english.startsWith("Duplicate username:")) {
            return "نام کاربری تکراری است:" + english.substring("Duplicate username:".length());
        }
        if (english.startsWith("Duplicate personnel code:")) {
            return "کد پرسنلی تکراری است:" + english.substring("Duplicate personnel code:".length());
        }
        if (english.equals("Personnel code is required.")) {
            return "کد پرسنلی الزامی است.";
        }
        if (english.startsWith("Personnel code must be at most")) {
            return "کد پرسنلی حداکثر ۵۰ کاراکتر می‌تواند باشد.";
        }
        if (english.startsWith("Shift must be at most")) {
            return "شیفت حداکثر ۱۰۰ کاراکتر می‌تواند باشد.";
        }
        if (english.startsWith("Duplicate national code:")) {
            return "کد ملی تکراری است:" + english.substring("Duplicate national code:".length());
        }
        if (english.startsWith("Duplicate phone number:")) {
            return "شماره تماس تکراری است:" + english.substring("Duplicate phone number:".length());
        }
        if (english.startsWith("Duplicate e-mail address:")) {
            return "ایمیل تکراری است:" + english.substring("Duplicate e-mail address:".length());
        }
        if (english.startsWith("Invalid otpEnabled value:")) {
            return "مقدار ستون otpEnabled باید true یا false باشد:" + english.substring("Invalid otpEnabled value:".length());
        }
        if (english.startsWith("Invalid e-mail address:")) {
            return "نشانی ایمیل درست نیست:" + english.substring("Invalid e-mail address:".length());
        }
        if (english.startsWith("E-mail address must be at most")) {
            return "ایمیل حداکثر ۲۵۴ کاراکتر می‌تواند باشد.";
        }
        if (english.startsWith("Unknown marker in the message text:")) {
            return "نشانهٔ ناشناخته در متن پیام:" + english.substring("Unknown marker in the message text:".length())
                    + " — فقط {code}، {name} و {minutes} پذیرفته می‌شود.";
        }
        if (english.startsWith("The message text must be at most")) {
            return "متن پیام حداکثر ۵۰۰ نویسه می‌تواند باشد.";
        }
        if (english.startsWith("National code must be at most")) {
            return "کد ملی حداکثر ۱۵ کاراکتر می‌تواند باشد.";
        }
        if (english.startsWith("Phone number must be at most")) {
            return "شماره تماس حداکثر ۱۵ کاراکتر می‌تواند باشد.";
        }
        if (english.startsWith("NFC tag must be at most")) {
            return "تگ NFC حداکثر ۵۰ کاراکتر می‌تواند باشد.";
        }
        if (english.startsWith("Duplicate code in file:")) {
            return "کد تکراری در همین فایل:" + english.substring("Duplicate code in file:".length());
        }
        if (english.startsWith("Duplicate tag in file:")) {
            return "تگ تکراری در همین فایل:" + english.substring("Duplicate tag in file:".length());
        }
        if (english.contains(" tag:")) {
            int idx = english.indexOf(" tag:");
            return "تگ تکراری (" + english.substring(9, idx).trim() + "):" + english.substring(idx + " tag:".length());
        }
        if (english.startsWith("Duplicate field key:")) {
            return "کلید فیلد تکراری است:" + english.substring("Duplicate field key:".length());
        }
        if (english.contains(" name:")) {
            int idx = english.indexOf(" name:");
            return "نام تکراری (" + english.substring(9, idx).trim() + "):" + english.substring(idx + " name:".length());
        }
        if (english.contains(" code:")) {
            int idx = english.indexOf(" code:");
            return "کد تکراری (" + english.substring(9, idx).trim() + "):" + english.substring(idx + " code:".length());
        }
        if (english.startsWith("Password cannot be changed for Active Directory users.")) {
            return "برای کاربران اکتیو دایرکتوری امکان تغییر رمز محلی وجود ندارد.";
        }
        if ("Current password is incorrect.".equals(english)) {
            return "رمز عبور فعلی درست نیست.";
        }
        if ("New password must differ from the current one.".equals(english)) {
            return "رمز عبور جدید باید با رمز فعلی متفاوت باشد.";
        }
        if (english.startsWith("Password is required for LOCAL and HYBRID users.")) {
            return "برای کاربران محلی و ترکیبی، رمز عبور الزامی است.";
        }
        if ("Only .xlsx files are supported.".equals(english)) {
            return "فقط فایل‌های اکسل با پسوند xlsx پشتیبانی می‌شوند.";
        }
        if (english.startsWith("No permission to import ")) {
            return "مجوز ورود این نوع داده را ندارید.";
        }
        if (english.startsWith("Excel file has ") && english.contains(" data rows; maximum allowed is ")) {
            int rowsIdx = "Excel file has ".length();
            int mid = english.indexOf(" data rows; maximum allowed is ");
            int end = english.lastIndexOf('.');
            String rows = english.substring(rowsIdx, mid);
            String max = english.substring(mid + " data rows; maximum allowed is ".length(),
                    end > mid ? end : english.length());
            return "فایل اکسل " + rows + " ردیف داده دارد؛ حداکثر مجاز " + max + " ردیف است. فایل را کوچک‌تر کنید و به‌ترتیب وارد کنید.";
        }
        if (english.startsWith("Batch has ") && english.contains(" items; maximum allowed is ")) {
            int itemsIdx = "Batch has ".length();
            int mid = english.indexOf(" items; maximum allowed is ");
            int end = english.lastIndexOf('.');
            String items = english.substring(itemsIdx, mid);
            String max = english.substring(mid + " items; maximum allowed is ".length(),
                    end > mid ? end : english.length());
            return "این دسته " + items + " آیتم دارد؛ حداکثر مجاز " + max
                    + " آیتم است. آن را به دسته‌های کوچک‌تر تقسیم کرده و به‌ترتیب ارسال کنید.";
        }
        if ("Invalid entity type.".equals(english)) {
            return "نوع داده انتخاب‌شده معتبر نیست.";
        }
        if (english.startsWith("Missing assets on server (ids:")) {
            String suffix = english.substring("Missing assets on server (ids:".length());
            return "یک یا چند دارایی این لاگ‌شیت روی سرور وجود ندارد (شناسه‌ها:" + suffix
                    .replace("). Sync the app online to refresh asset lists.",
                            "). اپ را آنلاین کنید تا لیست دارایی‌ها به‌روز شود.");
        }
        if (english.contains("Form data validation failed (")) {
            return "داده‌های فرم معتبر نیست — " + translateFormDataValidationDetail(english);
        }
        if (english.startsWith("Sheet form validation failed: ")) {
            // The round's own questions, which belong to no asset — so the message names no
            // asset either, and the per-asset translator's replacements do not fit it.
            return "پاسخ پرسش‌های لاگ‌شیت معتبر نیست — "
                    + translateSheetFormDetail(
                            english.substring("Sheet form validation failed: ".length()));
        }
        if (english.startsWith("Required round questions are not answered: ")) {
            return "این پرسش‌های اجباری لاگ‌شیت پاسخ ندارند: "
                    + english.substring("Required round questions are not answered: ".length());
        }
        if (english.startsWith("Asset(s) not part of this log sheet (ids:")) {
            String suffix = english.substring("Asset(s) not part of this log sheet (ids:".length());
            return "یک یا چند دارایی ارسالی جزو این لاگ‌شیت نیست (شناسه‌ها:" + suffix
                    .replace(").", ").");
        }
        if (english.startsWith("Template is inactive:")) {
            return "قالب غیرفعال است: " + english.substring("Template is inactive:".length());
        }
        // The field editors' refusals of an entry limit (roadmap §40). Each says what to change.
        if (english.startsWith("Entry range minimum (")) {
            return "حداقل حد ورود نمی‌تواند بیشتر از حداکثر آن باشد.";
        }
        if ("The entry range must be a finite number.".equals(english)) {
            return "حد ورود باید یک عدد معمولی باشد.";
        }
        if (english.startsWith("The entry range of a whole-number field must itself be whole numbers")) {
            return "این فیلد فقط عدد صحیح می‌پذیرد، پس حداقل و حداکثر حد ورود هم باید عدد صحیح باشند.";
        }
        // The same three on the asset parameter screen, which names the parameter.
        java.util.regex.Matcher entryOverride = java.util.regex.Pattern
                .compile("^The entry range of '(.+)' must be whole numbers").matcher(english);
        if (entryOverride.find()) {
            return "حد ورود «" + entryOverride.group(1)
                    + "» باید عدد صحیح باشد، چون این پارامتر فقط عدد صحیح می‌پذیرد.";
        }
        java.util.regex.Matcher entryInverted = java.util.regex.Pattern
                .compile("^The entryRange minimum of '(.+)' \\(").matcher(english);
        if (entryInverted.find()) {
            return "حداقل حد ورود «" + entryInverted.group(1) + "» نمی‌تواند بیشتر از حداکثر آن باشد.";
        }
        if (english.startsWith("Warning range minimum (") || english.startsWith("Danger range minimum (")) {
            String rangeFa = english.startsWith("Warning") ? "بازه هشدار" : "بازه خطر";
            return "حداقل " + rangeFa + " نمی‌تواند بیشتر از حداکثر آن باشد.";
        }
        if (english.contains(" must be within ") && english.endsWith(" years from now.")) {
            int idx = english.indexOf(" must be within ");
            String label = english.substring(0, idx);
            String years = english.substring(idx + " must be within ".length(), english.length() - " years from now.".length());
            String labelFa = switch (label) {
                case "Schedule start date" -> "تاریخ شروع زمان‌بندی";
                case "New deadline" -> "مهلت جدید";
                case "Custom log sheet due date" -> "مهلت تکمیل لاگ‌شیت سفارشی";
                default -> label;
            };
            return labelFa + " نباید بیش از " + years + " سال از حالا جلوتر باشد.";
        }
        if (english.startsWith("Excel export max rows must be between")) {
            return "حداکثر ردیف خروجی باید بین " + english.replace("Excel export max rows must be between ", "")
                    .replace(" and ", " و ").replace(".", "") + " باشد.";
        }
        if (english.startsWith("Audit retention days must be between")) {
            return "مدت نگهداری audit باید بین " + english.replace("Audit retention days must be between ", "")
                    .replace(" and ", " و ").replace(" days.", " روز باشد.");
        }
        if ("Bad credentials".equals(english) || "Invalid credentials".equals(english)) {
            return FaMessages.apiBadCredentials();
        }
        // AppAuthenticationProvider.DIRECTORY_UNAVAILABLE. Not a wrong password: the directory
        // could not be asked, and a HYBRID account's local password still works.
        if ("Active Directory is unreachable".equals(english)) {
            return "سرویس اکتیو دایرکتوری در دسترس نیست. اگر برای حساب خود رمز عبور محلی دارید با آن "
                    + "وارد شوید؛ در غیر این صورت کمی بعد دوباره تلاش کنید.";
        }
        if (english.startsWith("Too many failed login attempts. Try again in ")) {
            String minutes = english.substring("Too many failed login attempts. Try again in ".length())
                    .replaceAll("[^0-9]", "");
            return "نام کاربری شما به‌دلیل تلاش‌های ناموفق در ورود قفل شده است. لطفاً "
                    + minutes + " دقیقه دیگر دوباره امتحان کنید.";
        }
        if ("Access is denied".equals(english) || "Access Denied".equals(english)) {
            return FaMessages.apiAccessDenied();
        }
        return switch (english) {
            case "A one-time code needs a phone number or an e-mail address." ->
                    "برای ورود با کد یک‌بارمصرف، کاربر باید شمارهٔ تماس یا ایمیل داشته باشد.";
            case "The one-time code is switched off in its settings." ->
                    "ورود با کد یک‌بارمصرف در تنظیمات غیرفعال است؛ تا فعال نشود، برای کاربر تازه‌ای انتخاب نمی‌شود.";
            case "At least one active administrator must sign in without a one-time code." ->
                    "دست‌کم یک مدیر سیستم فعال باید بدون کد یک‌بارمصرف وارد شود تا اگر ارسال پیام قطع شد، سامانه در دسترس بماند.";
            case "The message text is required." -> "متن پیام را بنویسید.";
            case "The message text must contain {code} exactly once." -> "متن پیام باید {code} را دقیقاً یک بار داشته باشد.";
            case "The address, both header fields and the message text are required to switch the code on." ->
                    "برای فعال شدن، نشانی، نام هدر، مقدار هدر و متن پیام همه لازم‌اند.";
            case "The settings are incomplete." -> "تنظیمات کامل نیست.";
            case "A one-time code is required." -> "کد یک‌بارمصرف را وارد کنید.";
            case "The one-time code is wrong." -> "کد واردشده درست نیست.";
            case "This one-time code is no longer valid. Sign in again." -> "اعتبار این کد تمام شده است. دوباره وارد شوید.";
            case "A new one-time code cannot be sent yet." -> "هنوز نمی‌توان کد تازه فرستاد. کمی صبر کنید.";
            case "Too many one-time codes were sent to this account. Try again later." ->
                    "برای این حساب کدهای زیادی فرستاده شده است. حداکثر تا یک ساعت دیگر دوباره تلاش کنید.";
            case "The one-time code could not be sent. Try again later or contact the administrator." ->
                    "ارسال کد ممکن نشد. کمی بعد دوباره تلاش کنید یا با مدیر سامانه تماس بگیرید.";
            case "Asset code is required." -> "کد دارایی اجباری است.";
            case "location code is required." -> "کد مکان اجباری است.";
            case "plant system code is required." -> "کد سیستم واحد اجباری است.";
            case "plant system name is required." -> "نام سیستم واحد اجباری است.";
            case "main function code is required." -> "کد تابع اصلی اجباری است.";
            case "main function name is required." -> "نام تابع اصلی اجباری است.";
            case "sub function code is required." -> "کد تابع فرعی اجباری است.";
            case "sub function tag is required." -> "تگ تابع فرعی اجباری است.";
            case "Tag is required." -> "تگ اجباری است.";
            case "asset class name is required." -> "نام کلاس دارایی اجباری است.";
            case "field definition class is required." -> "کلاس دارایی برای تعریف فیلد اجباری است.";
            case "field key is required." -> "کلید فیلد اجباری است.";
            case "API session not found." -> "نشست موردنظر یافت نشد.";
            // Alarm webhook endpoints (V21). The address rules come from AlarmWebhookTargetPolicy.
            case "Webhook endpoint not found." -> "وب‌هوک یافت نشد.";
            case "Webhook name is required." -> "نام وب‌هوک الزامی است.";
            case "Webhook name is too long." -> "نام وب‌هوک حداکثر ۱۰۰ نویسه است.";
            case "Duplicate webhook name." -> "وب‌هوک دیگری با همین نام ثبت شده است.";
            case "Webhook URL is required." -> "نشانی وب‌هوک الزامی است.";
            case "Webhook URL must be an absolute http(s) URL." ->
                    "نشانی وب‌هوک باید یک نشانی کامل http یا https باشد؛ مثلاً https://sms.example.com/hooks/alarm";
            case "Webhook URL must not contain a user name or password." ->
                    "نام کاربری یا گذرواژه را در نشانی ننویسید؛ برای اعتبارسنجی گیرنده از «کلید API» استفاده کنید.";
            case "Webhook URL is too long." -> "نشانی وب‌هوک بیش از حد طولانی است (حداکثر ۲۰۰۰ نویسه).";
            case "Webhook host is not in app.alarm.webhook.allowed-hosts." ->
                    "این میزبان در فهرست میزبان‌های مجاز سرور (app.alarm.webhook.allowed-hosts) نیست؛ "
                            + "برای افزودن آن با مسئول استقرار سرور هماهنگ کنید.";
            case "Webhook host cannot be resolved." -> "نام میزبان وب‌هوک از روی سرور پیدا نمی‌شود (DNS)؛ نشانی را بررسی کنید.";
            case "Webhook deliveries need app.alarm.webhook.allowed-hosts." ->
                    "این سرور هیچ وب‌هوکی نمی‌فرستد تا فهرست میزبان‌های مجاز (app.alarm.webhook.allowed-hosts) "
                            + "تنظیم شود؛ با مسئول استقرار سرور هماهنگ کنید.";
            case "Webhook host resolves to a link-local, unspecified or multicast address." ->
                    "این نشانی به یک نشانی link-local (مانند 169.254.169.254 که فرادادهٔ سرور ابری را می‌دهد)، "
                            + "نشانی نامشخص (0.0.0.0) یا چندپخشی می‌رسد و پذیرفته نمی‌شود. نشانی‌های خود سرور "
                            + "(localhost / 127.0.0.1) و شبکهٔ داخلی مجازند.";
            case "Webhook API key must be printable ASCII without spaces." ->
                    "کلید API فقط می‌تواند نویسه‌های چاپ‌پذیر لاتین و بدون فاصله باشد (حداکثر ۵۰۰ نویسه).";
            case "Unknown webhook event type." -> "نوع رویداد انتخاب‌شده معتبر نیست.";
            case "Webhook endpoint is inactive." -> "این وب‌هوک غیرفعال است؛ برای ارسال آزمایشی ابتدا آن را فعال کنید.";
            case "Select at least one alarm rule for this webhook." ->
                    "برای «فقط آلارم‌های قواعد انتخاب‌شده» دست‌کم یک قاعده انتخاب کنید؛ "
                            + "وب‌هوکی که برای هیچ قاعده‌ای نباشد بی‌صدا می‌ماند.";
            case "Alarm rule not found." -> "قاعده آلارم انتخاب‌شده پیدا نشد.";
            // Integration API keys. Every message the admin page can surface has an entry here;
            // a missing one shows the operator raw English (see AGENTS.md §4).
            case "API key not found." -> "کلید یکپارچه‌سازی یافت نشد.";
            case "Client name is required." -> "نام سیستم مقصد اجباری است.";
            case "Client name is too long." -> "نام سیستم مقصد طولانی‌تر از حد مجاز است.";
            // Three separate sentences on purpose: the rule that blocks all three is the same
            // (one non-revoked key per client), but the administrator's next step is not.
            case "An active API key already exists for this client." ->
                    "برای این سیستم یک کلید فعال وجود دارد. ابتدا کلید فعلی را ابطال کنید، سپس کلید تازه بسازید.";
            case "An expired API key already exists for this client." ->
                    "کلید قبلی این سیستم منقضی شده است. کلید منقضی قابل تمدید نیست؛ "
                            + "ابتدا آن را ابطال کنید، سپس کلید تازه بسازید.";
            case "A disabled API key already exists for this client." ->
                    "برای این سیستم یک کلید غیرفعال وجود دارد. اگر هنوز معتبر است می‌توانید "
                            + "همان را دوباره فعال کنید؛ در غیر این صورت ابطالش کنید و کلید تازه بسازید.";
            case "API key expiry must be in the future." -> "تاریخ انقضای کلید باید در آینده باشد.";
            case "This API key is revoked and cannot be changed." ->
                    "این کلید ابطال شده است و قابل تغییر نیست؛ برای دسترسی مجدد کلید تازه بسازید.";
            case "This API key is already revoked." -> "این کلید قبلاً ابطال شده است.";
            case "Invalid API key status scope." ->
                    "وضعیت انتخاب‌شده برای محدوده کلید معتبر نیست؛ فقط وضعیت‌های پایانی (ارسال‌شده، تأییدشده، باطل، منقضی، لغوشده) قابل انتخاب‌اند.";
            case "Invalid API key form scope." -> "دسترسی انتخاب‌شده به فرم‌ها معتبر نیست.";
            case "Choose at least one form for this API key." ->
                    "برای «فرم‌های انتخاب‌شده» دست‌کم یک فرم را علامت بزنید؛ "
                            + "اگر کلید نباید هیچ فرمی را بخواند «بدون دسترسی به فرم‌ها» را برگزینید.";
            case "Form definition not found." -> "فرم پیدا نشد.";
            case "formDefinitionId is required." -> "فرم مشخص نشده است.";
            case "The full form history is no longer served; update the app, which reads the changes feed." ->
                    "این نسخهٔ برنامه قدیمی است؛ برای دیدن سوابق فرم‌ها برنامه را به‌روز کنید.";
            case "This API key is already active." -> "این کلید هم‌اکنون فعال است.";
            case "This API key is already disabled." -> "این کلید هم‌اکنون غیرفعال است.";
            case "Web session not found." -> "نشست وب موردنظر یافت نشد؛ احتمالاً همین حالا بسته شده است.";
            case "This API session is already revoked." -> "این نشست قبلاً ابطال شده است.";
            case "Field key may contain only English letters, digits, - and _ (no spaces)." ->
                    "کلید فیلد فقط می‌تواند شامل حروف انگلیسی، ارقام، - و _ باشد؛ فاصله و کاراکترهای دیگر مجاز نیست "
                            + "(مثال: V-1 یا inlet_temp). نام فارسی را در «برچسب نمایشی» بنویسید.";
            case "Audit purge is already running." -> "پاکسازی audit در حال اجراست.";
            case "No audit purge is running." -> "عملیات پاکسازی در حال اجرا نیست.";
            case "Log sheet server id was not provided." -> "شناسه سروری لاگ‌شیت ارسال نشده است.";
            case "Log sheet not found on server." -> "لاگ‌شیت روی سرور یافت نشد.";
            case "Confirm the latest device inventory count." -> "مجموع موارد آخرین گزارش دستگاه را برای تأیید پاک‌سازی وارد کنید.";
            case "Invalid backlog report." -> "گزارش راندهای ارسال‌نشده‌ی دستگاه نامعتبر است.";
            case "This tablet is no longer in the list." ->
                    "این تبلت دیگر در فهرست نیست؛ دوباره با آن وارد شده‌اند یا مجوزش لغو شده است. صفحه را تازه کنید.";
            case "The tablet note is too long." -> "توضیح تبلت حداکثر ۲۵۵ نویسه است.";
            case "Invalid data purge report." -> "گزارش دیتای پاک‌شده از دستگاه نامعتبر است.";
            case "This NFC fault report could not be processed." ->
                    "این گزارش خرابی NFC روی سرور ثبت نشد؛ بقیه‌ی گزارش‌ها ثبت شدند.";
            case "Attachment id is already used by another file." ->
                    "شناسه‌ی این پیوست پیش‌تر برای فایل دیگری ثبت شده است؛ دستگاه آن را با شناسه‌ی تازه دوباره می‌فرستد.";
            case "Log sheet not found." -> "لاگ‌شیت یافت نشد.";
            case "This log sheet was already completed by someone else." -> "این لاگ‌شیت قبلاً توسط شخص دیگری تکمیل شده است.";
            case "This log sheet is no longer assigned to you." -> "این لاگ‌شیت دیگر به شما تخصیص ندارد.";
            case "This log sheet completion deadline has passed." -> "مهلت تکمیل این لاگ‌شیت به پایان رسیده است.";
            case "This log sheet was cancelled." -> "این لاگ‌شیت توسط سرپرست لغو شده است.";
            case "This log sheet is already completed." -> "این لاگ‌شیت قبلاً تکمیل شده است.";
            case "Only submitted log sheets can be approved." ->
                    "فقط لاگ‌شیت تکمیل‌شده قابل تأیید است.";
            case "Only approved log sheets can have their approval withdrawn." ->
                    "فقط لاگ‌شیت تأییدشده قابل لغو تأیید است.";
            case "This log sheet is not open for progress updates." ->
                    "این لاگ‌شیت برای ثبت پیشرفت باز نیست.";
            case "Web completion is only allowed for the supervisor who claimed the sheet." ->
                    "تکمیل در وب فقط برای سرپرستی که خودش کار را برداشته مجاز است.";
            case "Log sheets can only be completed in the mobile app." ->
                    FaMessages.mobileAppCompletionOnly();
            case "You may only create templates for units you supervise." ->
                    "فقط برای واحد تحت سرپرستی خود می‌توانید قالب ایجاد کنید.";
            case "You may only create custom log sheets for units you supervise." ->
                    "فقط برای واحد تحت سرپرستی خود می‌توانید لاگ‌شیت سفارشی بسازید.";
            case "Log sheet name is required." -> "نام لاگ‌شیت اجباری است.";
            case "Operational unit is required for a custom log sheet." ->
                    "انتخاب واحد عملیاتی برای لاگ‌شیت سفارشی الزامی است.";
            case "Select at least one asset for the custom log sheet." ->
                    "برای لاگ‌شیت سفارشی حداقل یک دارایی انتخاب کنید.";
            case "Some selected assets are not available in this operational unit." ->
                    "برخی از دارایی‌های انتخاب‌شده در این واحد عملیاتی در دسترس نیستند.";
            case "Custom log sheet due date must be in the future." ->
                    "مهلت تکمیل لاگ‌شیت سفارشی باید در آینده باشد.";
            case "Schedule start date must be in the future." -> "تاریخ شروع زمان‌بندی باید در آینده باشد.";
            case "Log sheet template not found." -> "قالب لاگ‌شیت یافت نشد.";
            case "This log sheet template is inactive." -> "این قالب لاگ‌شیت غیرفعال است.";
            case "Log sheet template name is required." -> "نام قالب لاگ‌شیت اجباری است.";
            case "Asset class is required for log sheet template." -> "انتخاب کلاس دارایی برای قالب لاگ‌شیت الزامی است.";
            case "Select at least one asset for the log sheet template." -> "برای قالب لاگ‌شیت حداقل یک دارایی انتخاب کنید.";
            case "This template has no hand-picked asset list." -> "این قالب فهرست دستی تجهیز ندارد.";
            case "This asset is no longer an inactive member of the template." -> "این تجهیز دیگر عضو غیرفعال فهرست این قالب نیست. صفحه را دوباره باز کنید.";
            case "The active asset at this position has changed. Open the page again." -> "تجهیز فعال این جایگاه عوض شده است. صفحه را دوباره باز کنید.";
            case "Some selected assets are not available for this template." -> "برخی از دارایی‌های انتخاب‌شده در دسترس این قالب نیستند (غیرفعال یا خارج از محدوده دسترسی شما).";
            case "Asset class not found." -> "کلاس دارایی یافت نشد.";
            case "Sub function is required." -> "انتخاب تابع فرعی برای دارایی الزامی است.";
            case "Sub function not found." -> "تابع فرعی یافت نشد.";
            case "This sub function is already assigned to another asset." ->
                    "این تابع فرعی قبلاً به دارایی دیگری وصل شده است.";
            case "This sub function is already assigned to another active asset." ->
                    "این تابع فرعی قبلاً به یک دارایی فعال دیگر وصل شده است. ابتدا آن دارایی را غیرفعال کنید.";
            case "Operational unit is required for log sheet template." -> "انتخاب واحد عملیاتی برای قالب لاگ‌شیت الزامی است.";
            case "Scope type is required for log sheet template." -> "انتخاب نوع محدوده برای قالب لاگ‌شیت الزامی است.";
            case "Scope is required for log sheet template." -> "انتخاب محدوده برای قالب لاگ‌شیت الزامی است.";
            case "Scope not found." -> "محدوده انتخاب‌شده یافت نشد.";
            case "Scope does not belong to the selected operational unit." ->
                    "محدوده انتخاب‌شده متعلق به واحد عملیاتی انتخاب‌شده نیست.";
            case "Access to this log sheet is not allowed." -> "دسترسی به این لاگ شیت مجاز نیست.";
            case "Selected operational unit is not allowed." -> "واحد عملیاتی انتخاب‌شده مجاز نیست.";
            case "Operational unit not found." -> "واحد عملیاتی یافت نشد.";
            case "Operational unit code is required." -> "کد واحد عملیاتی اجباری است.";
            case "Unit cannot be its own parent." -> "واحد نمی‌تواند والد خودش باشد.";
            case "Unit parent chain would create a cycle" ->
                    "این واحد والد نمی‌تواند انتخاب شود: زیرمجموعه‌ی همین واحد است و حلقه ایجاد می‌کند.";
            case "This unit has child units and cannot be deleted." -> "این واحد دارای زیرمجموعه است و قابل حذف نیست.";
            case "This unit has locations and cannot be deleted." -> "این واحد دارای مکان است و قابل حذف نیست.";
            case "This unit has log sheet templates and cannot be deleted." -> "این واحد دارای قالب لاگ‌شیت است و قابل حذف نیست.";
            case "This unit has log sheets and cannot be deleted." -> "این واحد دارای لاگ‌شیت است و قابل حذف نیست.";
            case "Role not found." -> "نقش یافت نشد.";
            case "System roles cannot be deleted." -> "نقش سیستمی قابل حذف نیست.";
            case "This role is assigned to users and cannot be deleted." -> "این نقش به کاربران اختصاص داده شده و قابل حذف نیست.";
            case "User not found." -> "کاربر یافت نشد.";
            case "This user is assigned to operational units and cannot be deleted." ->
                    "این کاربر به واحد عملیاتی اختصاص داده شده و قابل حذف نیست.";
            case "This user has performed actions in the app and cannot be deleted. Deactivate the user instead." ->
                    "این کاربر در اپ فعالیت داشته و قابل حذف نیست. به‌جای حذف، کاربر را غیرفعال کنید.";
            case "Password and confirmation do not match." -> "رمز عبور و تکرار آن یکسان نیست.";
            case "Password must be at least 6 characters." -> "رمز عبور باید حداقل ۶ کاراکتر باشد.";
            case "This log sheet cannot be claimed." -> "این لاگ‌شیت قابل پیک‌آپ نیست.";
            case "This log sheet is outside your unit scope." -> "این لاگ‌شیت در محدوده واحد شما نیست.";
            case "This log sheet cannot be released." -> "این لاگ‌شیت قابل برگرداندن نیست.";
            case "Only the claimer can release this sheet." -> "فقط پیک‌آپ‌کننده می‌تواند این کار را برگرداند.";
            case "Only the unit supervisor can release an assigned sheet." ->
                    "کار انتساب‌شده را فقط سرپرست واحد می‌تواند برگرداند.";
            case "This log sheet has no assignee to release." -> "این لاگ‌شیت مسئولی برای برگرداندن ندارد.";
            case "Only the assignee or the unit supervisor can release this sheet." ->
                    "این لاگ‌شیت را فقط مسئول آن یا سرپرست واحد می‌تواند برگرداند.";
            case "Only unassigned pending sheets can be assigned." -> "فقط لاگ‌شیت در انتظار قابل انتساب است.";
            case "Only supervisor-assigned in-progress sheets can be reassigned." ->
                    "فقط کاری که سرپرست انتساب داده قابل بازانتساب است.";
            case "This log sheet cannot be taken over." -> "این لاگ‌شیت قابل تصاحب نیست.";
            case "You are not the supervisor of this unit." -> "شما سرپرست این واحد نیستید.";
            case "This log sheet cannot be extended." -> "این لاگ‌شیت قابل تمدید نیست.";
            case "Only submitted log sheets can be reopened." ->
                    "فقط لاگ‌شیت‌های تکمیل‌شده قابل باز کردن مجدد هستند.";
            case "Only submitted log sheets can be voided." -> "فقط لاگ‌شیت تکمیل‌شده را می‌توان ابطال کرد.";
            case "Only voided log sheets can be restored to submitted." ->
                    "فقط لاگ‌شیت ابطال‌شده را می‌توان به وضعیت تکمیل‌شده برگرداند.";
            case "Only pending, assigned, or in-progress log sheets can be cancelled." ->
                    "فقط لاگ‌شیت‌های در انتظار پیک‌آپ، انتساب‌شده یا در حال انجام قابل لغو هستند.";
            case "This log sheet cannot be edited." -> "این لاگ‌شیت قابل ویرایش نیست.";
            case "Log sheet notes must be at most 4000 characters." ->
                    "توضیحات لاگ‌شیت حداکثر ۴۰۰۰ نویسه می‌تواند باشد.";
            case "New deadline must be in the future." -> "مهلت جدید باید در آینده باشد.";
            case "Target user is not an operator of this unit." -> "کاربر مقصد اپراتور این واحد نیست.";
            case "Web completion is not allowed." -> FaMessages.logSheetWebCompletionDenied();
            case "Template not found." -> "قالب یافت نشد.";
            case "Import job not found." -> "عملیات ورود یافت نشد.";
            case "Import job is not active." -> "این عملیات در حال اجرا نیست.";
            case "Stop the import job before deleting it." -> "ابتدا عملیات را متوقف کنید، سپس حذف کنید.";
            case "Cancelled by user." -> "توسط کاربر متوقف شد.";
            case "Another import is already queued or running. Wait for it to finish, then submit the next file." ->
                    "یک ورود دیگر در صف یا در حال اجراست. پس از اتمام، فایل بعدی را ارسال کنید.";
            case "Import was not started before server restart." -> "قبل از راه‌اندازی مجدد سرور، پردازش شروع نشده بود.";
            case "Import file missing after server restart." -> "فایل ورود پس از راه‌اندازی مجدد سرور یافت نشد.";
            case "Import interrupted by server restart." -> "پردازش به‌دلیل راه‌اندازی مجدد سرور قطع شد.";
            case "Import abandoned by user; the worker was no longer responding." ->
                    "عملیات توسط کاربر رها شد (پردازشگر پاسخ‌گو نبود).";
            case "Import stopped reporting progress and was declared failed." ->
                    "پردازش گزارش پیشرفت را متوقف کرد و ناموفق اعلام شد.";
            case "This location has child locations and cannot be deleted." -> "این مکان دارای زیرمکان است. ابتدا زیرمکان‌ها را حذف کنید.";
            case "This location has plant systems and cannot be deleted." -> "این مکان دارای سیستم وابسته است. ابتدا سیستم‌ها را حذف کنید.";
            case "This location is referenced by functions and cannot be deleted." -> "این مکان در توابع اصلی/فرعی استفاده شده و قابل حذف نیست.";
            case "This plant system has child systems and cannot be deleted." -> "این سیستم دارای زیرسیستم است. ابتدا زیرسیستم‌ها را حذف کنید.";
            case "This plant system is referenced by functions and cannot be deleted." -> "این سیستم در توابع اصلی/فرعی استفاده شده و قابل حذف نیست.";
            case "This main function has child main functions and cannot be deleted." -> "این تابع اصلی دارای زیرتابع اصلی است. ابتدا زیرتابع‌ها را حذف کنید.";
            case "This main function has sub functions and cannot be deleted." -> "این تابع اصلی دارای توابع فرعی است. ابتدا توابع فرعی را حذف کنید.";
            case "This sub function has child sub functions and cannot be deleted." -> "این تابع فرعی دارای زیرتابع فرعی است. ابتدا زیرتابع‌ها را حذف کنید.";
            case "This sub function has asset entries and cannot be deleted." -> "این تابع فرعی دارای دارایی است. ابتدا دارایی‌ها را حذف کنید.";
            case "This asset entry is referenced by log sheets and cannot be deleted." -> "این دارایی در لاگ‌شیت استفاده شده و قابل حذف نیست.";
            case "This asset entry is used by a fixed-list log sheet template and cannot be deleted." -> "این دارایی در فهرست ثابت یک قالب لاگ‌شیت استفاده شده و قابل حذف نیست.";
            default -> english;
        };
    }

    /** Maps DB constraint violations (duplicate key, foreign key, etc.) to Persian. */
    public static String dataIntegrityViolation(DataIntegrityViolationException ex) {
        String detail = deepestMessage(ex);
        if (detail == null) {
            return FaMessages.referentialIntegrityError();
        }
        String specific = constraintSpecificMessage(detail);
        if (specific != null) {
            return specific;
        }
        String lower = detail.toLowerCase();
        if (lower.contains("duplicate") || lower.contains("unique constraint") || lower.contains("already exists")) {
            return "مقدار تکراری — این شناسه یا کد قبلاً ثبت شده است.";
        }
        if (lower.contains("foreign key") || (lower.contains("violates") && lower.contains("constraint"))) {
            return FaMessages.referentialIntegrityError();
        }
        return FaMessages.referentialIntegrityError();
    }

    private static String constraintSpecificMessage(String detail) {
        if (detail.contains("ux_plant_systems_code_lower") || detail.contains("uk_plant_systems_code")) {
            return "کد سیستم واحد تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_main_functions_code_lower") || detail.contains("uk_main_functions_code")) {
            return "کد تابع اصلی تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_mobile_inventory_items_tag_lower")) {
            return "کد اموال تکراری است.";
        }
        if (detail.contains("ux_mobile_inventory_items_serial_lower")) {
            return "سریال دستگاه تکراری است.";
        }
        if (detail.contains("ux_mobile_inventory_items_imei1")
                || detail.contains("ux_mobile_inventory_items_imei2")) {
            return "این IMEI قبلاً ثبت شده است.";
        }
        if (detail.contains("ux_mobile_inventory_enrolments_active_device")
                || detail.contains("ux_mobile_inventory_enrolments_active_item")) {
            return "این اتصال قبلاً ثبت شده است.";
        }
        if (detail.contains("ux_alarm_webhook_endpoints_name_lower")) {
            return "وب‌هوک دیگری با همین نام ثبت شده است.";
        }
        if (detail.contains("uq_alarm_rule_asset_exceptions_asset_field")) {
            return "برای این دارایی و پارامتر قبلاً استثنا ثبت شده است.";
        }
        // Reference data (V22). The services check each of these first and say it with a next
        // step; these fire only when two administrators raced past the check.
        if (detail.contains("ux_lookup_lists_code_lower")) {
            return "کد فهرست مرجع تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_lookup_items_list_code_lower")) {
            return "در این فهرست موردی با همین کد ثبت شده است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("fk_lookup_items_list") || detail.contains("fk_lookup_lists_parent")) {
            return "این فهرست مرجع هنوز مورد دارد یا والد فهرست دیگری است و حذف نمی‌شود؛ می‌توانید آن را غیرفعال کنید.";
        }
        if (detail.contains("fk_lookup_items_parent")) {
            return "موردهای فهرست دیگری این مورد را والد خود دارند و حذف نمی‌شود؛ می‌توانید آن را غیرفعال کنید.";
        }
        if (detail.contains("ux_log_sheet_categories_code_lower")) {
            return "کد دسته لاگ‌شیت تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        // The delete guard runs first and says this with a next step; these only fire if a
        // template or a round picked the category up between that check and the delete.
        if (detail.contains("fk_log_sheet_templates_category") || detail.contains("fk_log_sheets_category")
                || detail.contains("fk_api_key_categories_category")) {
            return "این دسته هم‌اکنون استفاده می‌شود و حذف نمی‌شود؛ می‌توانید آن را غیرفعال کنید.";
        }
        if (detail.contains("ux_operational_units_code_lower")) {
            return "کد واحد عملیاتی تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_locations_code_lower") || detail.contains("uk_locations_code")) {
            return "کد مکان تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_sub_functions_code_lower") || detail.contains("uk_sub_functions_code")) {
            return "کد تابع فرعی تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_sub_functions_tag_lower")) {
            return "تگ تابع فرعی تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_asset_classes_name_lower")) {
            return "نام کلاس دارایی تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_asset_entries_asset_code_lower") || detail.contains("uk_asset_entries_asset_code")) {
            return "کد دارایی تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_asset_entries_nfc_tag_id_lower") || detail.contains("uk_asset_entries_nfc_tag_id")) {
            return "تگ NFC تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_users_personnel_code_lower")) {
            return "کد پرسنلی تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_users_national_code")) {
            return "کد ملی تکراری است.";
        }
        if (detail.contains("ux_users_phone_number")) {
            return "شماره تماس تکراری است.";
        }
        if (detail.contains("ux_users_email_lower")) {
            return "ایمیل تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_users_nfc_tag_id_lower")) {
            return "تگ NFC تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("ux_asset_entries_active_sub_function")) {
            return "این تابع فرعی قبلاً به یک دارایی فعال دیگر وصل شده است. ابتدا آن دارایی را غیرفعال کنید.";
        }
        if (detail.contains("ux_field_definitions_class_key_lower")) {
            return "کلید فیلد در این کلاس تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("fk_locations_parent")) {
            return "این مکان دارای زیرمکان است. ابتدا زیرمکان‌ها را حذف کنید.";
        }
        if (detail.contains("fk_plant_systems_parent")) {
            return "این سیستم دارای زیرسیستم است. ابتدا زیرسیستم‌ها را حذف کنید.";
        }
        if (detail.contains("fk_plant_systems_location")) {
            return "این مکان دارای سیستم وابسته است. ابتدا سیستم‌ها را حذف کنید.";
        }
        if (detail.contains("fk_main_functions_parent")) {
            return "این تابع اصلی دارای زیرتابع اصلی است. ابتدا زیرتابع‌ها را حذف کنید.";
        }
        if (detail.contains("fk_main_functions_location") || detail.contains("fk_sub_functions_location")) {
            return "این مکان در توابع اصلی/فرعی استفاده شده و قابل حذف نیست.";
        }
        if (detail.contains("fk_main_functions_system") || detail.contains("fk_sub_functions_system")) {
            return "این سیستم در توابع اصلی/فرعی استفاده شده و قابل حذف نیست.";
        }
        if (detail.contains("fk_sub_functions_main_function")) {
            return "این تابع اصلی دارای توابع فرعی است. ابتدا توابع فرعی را حذف کنید.";
        }
        if (detail.contains("fk_sub_functions_parent")) {
            return "این تابع فرعی دارای زیرتابع فرعی است. ابتدا زیرتابع‌ها را حذف کنید.";
        }
        if (detail.contains("fk_asset_entries_sub_function")) {
            return "این تابع فرعی دارای دارایی است. ابتدا دارایی‌ها را حذف کنید.";
        }
        if (detail.contains("ux_log_sheet_templates_name_lower")) {
            return "نام قالب لاگ‌شیت تکراری است (بدون توجه به حروف بزرگ/کوچک).";
        }
        if (detail.contains("fk_field_definitions_class")
                || detail.contains("fk_asset_entries_class")
                || detail.contains("fk_log_sheet_templates_class")) {
            return "این کلاس دارایی در فیلدها، دارایی‌ها یا قالب‌ها استفاده شده و قابل حذف نیست.";
        }
        if (detail.contains("fk_log_sheet_templates_unit")
                || detail.contains("fk_log_sheets_unit")
                || detail.contains("fk_locations_unit")) {
            return "این واحد عملیاتی هنوز مکان، قالب یا لاگ‌شیت دارد و قابل حذف نیست.";
        }
        if (detail.contains("fk_operational_units_parent")) {
            return "این واحد دارای زیرواحد است. ابتدا زیرواحدها را حذف کنید.";
        }
        if (detail.contains("fk_import_jobs_submitted_by_user")
                || detail.contains("fk_audit_log_actor_user")
                || detail.contains("fk_log_sheets_assignee_user")
                || detail.contains("fk_log_sheets_assigned_by_user")
                || detail.contains("fk_log_sheets_completed_by_user")
                || detail.contains("fk_lsal_actor_user")
                || detail.contains("fk_lsal_from_user")
                || detail.contains("fk_lsal_to_user")
                || detail.contains("fk_lsvs_submitted_by_user")) {
            return "این کاربر در اپ فعالیت داشته و قابل حذف نیست. به‌جای حذف، کاربر را غیرفعال کنید.";
        }
        if (detail.contains("fk_log_sheets_template")) {
            return "این قالب لاگ‌شیت در لاگ‌شیت‌های تولیدشده استفاده شده و قابل حذف نیست.";
        }
        if (detail.contains("fk_log_sheet_entries_asset")) {
            return "این دارایی در لاگ‌شیت استفاده شده و قابل حذف نیست.";
        }
        return null;
    }

    private static String deepestMessage(Throwable ex) {
        Throwable cur = ex;
        String last = null;
        while (cur != null) {
            if (cur.getMessage() != null && !cur.getMessage().isBlank()) {
                last = cur.getMessage();
            }
            cur = cur.getCause();
        }
        return last;
    }
}
