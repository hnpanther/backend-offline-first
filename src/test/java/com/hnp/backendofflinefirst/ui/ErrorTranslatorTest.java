package com.hnp.backendofflinefirst.ui;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorTranslatorTest {

    @Test
    void translatesFormDataValidationErrorsWithAssetIdFallback() {
        String fa = ErrorTranslator.toFa(
                "Form data validation failed (assetId=50): field 'temp': required field is missing");

        assertThat(fa).startsWith("داده‌های فرم معتبر نیست");
        assertThat(fa).contains("50");
        assertThat(fa).contains("اجباری");
    }

    @Test
    void translatesFormDataValidationErrorsWithAssetNameAndCode() {
        String fa = ErrorTranslator.toFa(
                "Form data validation failed (asset 'Pump A' / PUMP-01): field 'Temperature': required field is missing");

        assertThat(fa).startsWith("داده‌های فرم معتبر نیست");
        assertThat(fa).contains("Pump A");
        assertThat(fa).contains("PUMP-01");
        assertThat(fa).contains("Temperature");
        assertThat(fa).contains("اجباری");
        assertThat(fa).doesNotContain("assetId");
    }

    @Test
    void translatesJoinedFormDataValidationErrors() {
        String fa = ErrorTranslator.toFa(
                "Form data validation failed (asset 'Bar Asset' / B-2): field 'Bar': must be a number"
                        + " | Form data validation failed (asset 'Pump' / P-6): field 'Temperature': required field is missing");

        assertThat(fa).startsWith("داده‌های فرم معتبر نیست");
        assertThat(fa).contains("Bar Asset");
        assertThat(fa).contains("باید عدد باشد");
        assertThat(fa).contains("Pump");
        assertThat(fa).contains("اجباری");
    }

    @Test
    void translatesForeignLogSheetAssetErrorToPersian() {
        String fa = ErrorTranslator.toFa("Asset(s) not part of this log sheet (ids: 15, 48).");

        assertThat(fa).contains("15");
        assertThat(fa).contains("48");
        assertThat(fa).contains("لاگ");
    }

    @Test
    void translatesUserContactFieldLengthErrors() {
        assertThat(ErrorTranslator.toFa("National code must be at most 15 characters."))
                .contains("کد ملی");
        assertThat(ErrorTranslator.toFa("Phone number must be at most 15 characters."))
                .contains("شماره تماس");
        assertThat(ErrorTranslator.toFa("NFC tag must be at most 50 characters."))
                .contains("NFC");
    }

    @Test
    void translatesSubFunctionAlreadyAssigned() {
        assertThat(ErrorTranslator.toFa("This sub function is already assigned to another asset."))
                .contains("تابع فرعی");
        assertThat(ErrorTranslator.toFa("This sub function is already assigned to another asset: SF-01"))
                .contains("تابع فرعی");
        assertThat(ErrorTranslator.toFa("Duplicate sub function in file: SF-01"))
                .contains("فایل");
    }

    @Test
    void translatesUniqueSubFunctionConstraintViolation() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
                "could not execute statement [ERROR: duplicate key value violates unique constraint \"ux_asset_entries_active_sub_function\"]");
        assertThat(ErrorTranslator.dataIntegrityViolation(ex)).contains("تابع فرعی");
    }

    /** Issue R-64: two administrators saving one address at once get past the service's own check. */
    @Test
    void translatesUniqueEmailConstraintViolation() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
                "could not execute statement [ERROR: duplicate key value violates unique constraint \"ux_users_email_lower\"]");
        assertThat(ErrorTranslator.dataIntegrityViolation(ex)).isEqualTo("ایمیل تکراری است (بدون توجه به حروف بزرگ/کوچک).");
    }

    @Test
    void translatesCustomLogSheetValidationMessages() {
        assertThat(ErrorTranslator.toFa("Log sheet name is required.")).contains("نام لاگ‌شیت");
        assertThat(ErrorTranslator.toFa("Select at least one asset for the custom log sheet."))
                .contains("دارایی");
        assertThat(ErrorTranslator.toFa("Some selected assets are not available in this operational unit."))
                .contains("واحد عملیاتی");
        assertThat(ErrorTranslator.toFa("You may only create custom log sheets for units you supervise."))
                .contains("سرپرستی");
        assertThat(ErrorTranslator.toFa("Custom log sheet due date must be in the future."))
                .contains("آینده");
    }

    // Roadmap §62: the free-text ceiling reaches the operator in Persian, with the number, and the
    // English word «characters» is not left behind by the entry-limit pattern «must be at most N».
    @Test
    void aRecordOutsideTheEditorsUnitsIsRefusedInPersianWhateverItsKind() {
        assertThat(ErrorTranslator.toFa("This sub function is outside the operational units you administer."))
                .isEqualTo("این مورد جزو محدودهٔ واحدهای تحت مدیریت شما نیست.");
    }

    @Test
    void translatesTheFreeTextCeilingAndPlainTextRefusal() {
        String fa = ErrorTranslator.toFa(
                "Form data validation failed (asset 'Pump' / P-6): field 'یادداشت': must be at most 8000 characters"
                        + "; field 'شرح': must be plain text");

        assertThat(fa).contains("یادداشت» حداکثر 8000 نویسه می‌پذیرد");
        assertThat(fa).contains("شرح» باید متن ساده باشد");
        assertThat(fa).doesNotContain("characters").doesNotContain("plain text");
    }
}
