package com.hnp.backendofflinefirst.security;

/**
 * Permission codes — one per HTTP endpoint ({@code METHOD:path}).
 * <p>
 * Example: {@code GET:/locations} guards the list page;
 * {@code POST:/locations/{id}/delete} guards delete action.
 * Used in {@code @PreAuthorize("hasAuthority('GET:/locations')")} and seeded in {@code permissions}.
 */
public final class PermissionCodes {

    private PermissionCodes() {}

    /** Builds the authority string stored in DB and checked by Spring Security. */
    public static String code(String method, String path) {
        return method + ":" + path;
    }

    // ── General ───────────────────────────────────────────────────────────────
    public static final String GET_DASHBOARD = code("GET", "/");

    // ── Users (admin) ───────────────────────────────────────────────────────────
    public static final String GET_USERS = code("GET", "/users");
    public static final String POST_USERS = code("POST", "/users");
    public static final String POST_USERS_ID = code("POST", "/users/{id}");
    public static final String POST_USERS_CHANGE_PASSWORD = code("POST", "/users/{id}/change-password");
    public static final String POST_USERS_DELETE = code("POST", "/users/{id}/delete");

    // ── Roles (admin) ───────────────────────────────────────────────────────────
    public static final String GET_ROLES = code("GET", "/roles");
    public static final String POST_ROLES = code("POST", "/roles");
    public static final String POST_ROLES_ID = code("POST", "/roles/{id}");
    public static final String POST_ROLES_DELETE = code("POST", "/roles/{id}/delete");

    // ── Settings (admin) ───────────────────────────────────────────────────────
    public static final String GET_SETTINGS = code("GET", "/settings");
    public static final String POST_SETTINGS = code("POST", "/settings");

    // ── Mobile API sessions (admin) ────────────────────────────────────────────
    public static final String GET_API_SESSIONS = code("GET", "/api-sessions");
    public static final String GET_DEVICE_DATA_PURGES = code("GET", "/device-data-purges");
    public static final String GET_OTP_SETTINGS = code("GET", "/otp-settings");
    public static final String POST_OTP_SETTINGS = code("POST", "/otp-settings");
    public static final String POST_OTP_SETTINGS_TEST = code("POST", "/otp-settings/test");
    public static final String GET_CLOCK_REPORTS = code("GET", "/clock-reports");
    public static final String GET_SILENT_TABLETS = code("GET", "/silent-tablets");
    public static final String POST_SILENT_TABLETS_OPERATIONAL = code("POST", "/silent-tablets/operational");
    public static final String POST_API_SESSIONS_REVOKE = code("POST", "/api-sessions/{id}/revoke");
    public static final String POST_API_SESSIONS_REVOKE_USER = code("POST", "/api-sessions/revoke-user/{userId}");

    // ── Integration API keys (admin) ───────────────────────────────────────────
    // These guard the PAGE that manages keys. The integration endpoints themselves
    // (/integration/**) deliberately have no permission row: they are reached with an API key
    // on their own filter chain, where no user principal exists, so there is nothing a role
    // could be granted. See docs/security.md §"The fourth authentication surface".
    public static final String GET_INTEGRATION_KEYS = code("GET", "/integration-keys");
    public static final String POST_INTEGRATION_KEYS = code("POST", "/integration-keys");
    public static final String POST_INTEGRATION_KEYS_STATUS = code("POST", "/integration-keys/{id}/status");
    public static final String POST_INTEGRATION_KEYS_REVOKE = code("POST", "/integration-keys/{id}/revoke");

    // ── Web panel sessions (admin) ─────────────────────────────────────────────
    public static final String GET_WEB_SESSIONS = code("GET", "/web-sessions");
    public static final String POST_WEB_SESSIONS_EXPIRE = code("POST", "/web-sessions/{key}/expire");

    // ── Login-attempt throttle (admin) ─────────────────────────────────────────
    public static final String GET_LOGIN_ATTEMPTS = code("GET", "/login-attempts");
    public static final String POST_LOGIN_ATTEMPTS_UNLOCK = code("POST", "/login-attempts/{username}/unlock");

    // ── Tablet inventory (the physical item; enrolment stays on /devices) ──────
    public static final String GET_TABLETS = code("GET", "/tablets");
    public static final String POST_TABLETS = code("POST", "/tablets");
    public static final String POST_TABLETS_ID = code("POST", "/tablets/{id}");
    public static final String POST_TABLETS_LINK = code("POST", "/tablets/{id}/link");

    // ── Operational units ───────────────────────────────────────────────────────
    public static final String GET_OPERATIONAL_UNITS = code("GET", "/operational-units");
    public static final String POST_OPERATIONAL_UNITS = code("POST", "/operational-units");
    public static final String POST_OPERATIONAL_UNITS_ID = code("POST", "/operational-units/{id}");
    public static final String POST_OPERATIONAL_UNITS_DELETE = code("POST", "/operational-units/{id}/delete");
    public static final String POST_OPERATIONAL_UNITS_IMPORT = code("POST", "/operational-units/import");
    public static final String POST_OPERATIONAL_UNITS_IMPORT_STAFF = code("POST", "/operational-units/import-staff");

    // ── Batch import ────────────────────────────────────────────────────────────
    public static final String GET_BATCH_IMPORT = code("GET", "/batch-import");
    public static final String POST_BATCH_IMPORT = code("POST", "/batch-import");
    public static final String GET_BATCH_IMPORT_JOBS = code("GET", "/batch-import/jobs");

    // ── Locations ─────────────────────────────────────────────────────────────
    public static final String GET_LOCATIONS = code("GET", "/locations");
    public static final String POST_LOCATIONS = code("POST", "/locations");
    public static final String POST_LOCATIONS_ID = code("POST", "/locations/{id}");
    public static final String POST_LOCATIONS_DELETE = code("POST", "/locations/{id}/delete");
    public static final String POST_LOCATIONS_IMPORT = code("POST", "/locations/import");
    public static final String GET_LOCATIONS_IMPORT_TEMPLATE = code("GET", "/locations/import-template");

    // ── Plant systems ───────────────────────────────────────────────────────────
    public static final String GET_PLANT_SYSTEMS = code("GET", "/plant-systems");
    public static final String POST_PLANT_SYSTEMS = code("POST", "/plant-systems");
    public static final String POST_PLANT_SYSTEMS_ID = code("POST", "/plant-systems/{id}");
    public static final String POST_PLANT_SYSTEMS_DELETE = code("POST", "/plant-systems/{id}/delete");
    public static final String POST_PLANT_SYSTEMS_IMPORT = code("POST", "/plant-systems/import");
    public static final String GET_PLANT_SYSTEMS_IMPORT_TEMPLATE = code("GET", "/plant-systems/import-template");

    // ── Main functions ──────────────────────────────────────────────────────────
    public static final String GET_MAIN_FUNCTIONS = code("GET", "/main-functions");
    public static final String POST_MAIN_FUNCTIONS = code("POST", "/main-functions");
    public static final String POST_MAIN_FUNCTIONS_ID = code("POST", "/main-functions/{id}");
    public static final String POST_MAIN_FUNCTIONS_DELETE = code("POST", "/main-functions/{id}/delete");
    public static final String POST_MAIN_FUNCTIONS_IMPORT = code("POST", "/main-functions/import");
    public static final String GET_MAIN_FUNCTIONS_IMPORT_TEMPLATE = code("GET", "/main-functions/import-template");

    // ── Sub functions ───────────────────────────────────────────────────────────
    public static final String GET_SUB_FUNCTIONS = code("GET", "/sub-functions");
    public static final String POST_SUB_FUNCTIONS = code("POST", "/sub-functions");
    public static final String POST_SUB_FUNCTIONS_ID = code("POST", "/sub-functions/{id}");
    public static final String POST_SUB_FUNCTIONS_DELETE = code("POST", "/sub-functions/{id}/delete");
    public static final String POST_SUB_FUNCTIONS_IMPORT = code("POST", "/sub-functions/import");
    public static final String GET_SUB_FUNCTIONS_IMPORT_TEMPLATE = code("GET", "/sub-functions/import-template");

    // ── Asset classes ───────────────────────────────────────────────────────────
    public static final String GET_ASSET_CLASSES = code("GET", "/asset-classes");
    public static final String POST_ASSET_CLASSES = code("POST", "/asset-classes");
    public static final String POST_ASSET_CLASSES_IMPORT = code("POST", "/asset-classes/import");
    public static final String GET_ASSET_CLASSES_IMPORT_TEMPLATE = code("GET", "/asset-classes/import-template");
    public static final String POST_ASSET_CLASSES_ID = code("POST", "/asset-classes/{id}");
    public static final String POST_ASSET_CLASSES_DELETE = code("POST", "/asset-classes/{id}/delete");
    public static final String GET_ASSET_CLASS_FIELDS = code("GET", "/asset-classes/{classId}/fields");
    public static final String POST_ASSET_CLASS_FIELDS = code("POST", "/asset-classes/{classId}/fields");
    public static final String POST_ASSET_CLASS_FIELD_ID = code("POST", "/asset-classes/{classId}/fields/{fieldId}");
    public static final String POST_ASSET_CLASS_FIELD_DELETE = code("POST", "/asset-classes/{classId}/fields/{fieldId}/delete");
    /** Switching a class parameter off and back on — see {@code docs/security.md} §2. */
    public static final String POST_ASSET_CLASS_FIELD_STATE = code("POST", "/asset-classes/{classId}/fields/{fieldId}/state");

    // ── Asset entries ───────────────────────────────────────────────────────────
    public static final String GET_ASSET_ENTRIES = code("GET", "/asset-entries");
    public static final String POST_ASSET_ENTRIES = code("POST", "/asset-entries");
    public static final String POST_ASSET_ENTRIES_ID = code("POST", "/asset-entries/{id}");
    public static final String POST_ASSET_ENTRIES_DELETE = code("POST", "/asset-entries/{id}/delete");
    public static final String POST_ASSET_ENTRIES_IMPORT = code("POST", "/asset-entries/import");
    public static final String GET_ASSET_ENTRIES_IMPORT_TEMPLATE = code("GET", "/asset-entries/import-template");

    // ── Log sheet templates ─────────────────────────────────────────────────────
    public static final String GET_LOG_SHEET_TEMPLATES = code("GET", "/log-sheet-templates");
    public static final String POST_LOG_SHEET_TEMPLATES = code("POST", "/log-sheet-templates");
    public static final String POST_LOG_SHEET_TEMPLATES_ID = code("POST", "/log-sheet-templates/{id}");
    public static final String POST_LOG_SHEET_TEMPLATES_DELETE = code("POST", "/log-sheet-templates/{id}/delete");

    // Log-sheet categories (V19, roadmap §28) — granted to whoever may create a template.
    public static final String GET_LOG_SHEET_CATEGORIES = code("GET", "/log-sheet-categories");
    public static final String POST_LOG_SHEET_CATEGORIES = code("POST", "/log-sheet-categories");
    public static final String POST_LOG_SHEET_CATEGORIES_ID = code("POST", "/log-sheet-categories/{id}");
    public static final String POST_LOG_SHEET_CATEGORIES_DELETE = code("POST", "/log-sheet-categories/{id}/delete");

    // Ad-hoc field forms (V29, roadmap §39 carrier 3). DEFINE = ADMIN-like (derived from
    // POST:/users); FILL/VIEW mobile derived from batch; panel VIEW from GET:/log-sheets.
    public static final String GET_FORMS = code("GET", "/forms");
    public static final String POST_FORMS = code("POST", "/forms");
    public static final String POST_FORMS_ID = code("POST", "/forms/{id}");
    public static final String POST_FORMS_DELETE = code("POST", "/forms/{id}/delete");
    public static final String GET_FORMS_FIELDS = code("GET", "/forms/{id}/fields");
    public static final String POST_FORMS_FIELDS = code("POST", "/forms/{id}/fields");
    public static final String POST_FORMS_FIELD_ID = code("POST", "/forms/{id}/fields/{fieldId}");
    public static final String POST_FORMS_FIELD_DELETE = code("POST", "/forms/{id}/fields/{fieldId}/delete");
    public static final String POST_FORMS_FIELD_STATE = code("POST", "/forms/{id}/fields/{fieldId}/state");

    // Reference documents (V60, roadmap §61 A). Managing one also needs the right to edit its
    // owner; reading one is the owner's read rule and has no permission of its own.
    public static final String POST_REFERENCE_DOCUMENTS = code("POST", "/reference-documents");
    public static final String GET_FORM_SUBMISSIONS = code("GET", "/form-submissions");
    /** Unfiltered «همهٔ ارسال‌های فرم». ADMIN by default (V32); not a separate URL. */
    public static final String GET_FORM_SUBMISSIONS_ALL = code("GET", "/form-submissions/all");
    public static final String GET_FORM_SUBMISSIONS_ID = code("GET", "/form-submissions/{id}");
    public static final String POST_FORM_SUBMISSIONS_DRAFT = code("POST", "/form-submissions/draft");
    public static final String POST_FORM_SUBMISSIONS_SUBMIT = code("POST", "/form-submissions/submit");
    public static final String POST_FORM_SUBMISSIONS_APPROVE = code("POST", "/form-submissions/{id}/approve");
    public static final String POST_FORM_SUBMISSIONS_UNAPPROVE = code("POST", "/form-submissions/{id}/unapprove");
    public static final String POST_FORM_SUBMISSIONS_VOID = code("POST", "/form-submissions/{id}/void");
    public static final String POST_FORM_SUBMISSIONS_UNVOID = code("POST", "/form-submissions/{id}/unvoid");
    public static final String POST_FORM_SUBMISSIONS_REOPEN = code("POST", "/form-submissions/{id}/reopen");
    public static final String GET_API_FORMS = code("GET", "/api/forms");
    public static final String GET_API_FORMS_ID = code("GET", "/api/forms/{id}");
    public static final String POST_API_FORMS_DRAFTS = code("POST", "/api/forms/drafts");
    public static final String POST_API_FORMS_SUBMIT = code("POST", "/api/forms/submit");
    public static final String GET_API_FORM_SUBMISSIONS = code("GET", "/api/form-submissions");
    public static final String GET_API_FORM_SUBMISSIONS_ID = code("GET", "/api/form-submissions/{id}");

    // Reference data — lookup lists and their items (V22, roadmap §31). Granted to whoever
    // manages user accounts: a list may hold personal data.
    public static final String GET_LOOKUP_LISTS = code("GET", "/lookup-lists");
    public static final String POST_LOOKUP_LISTS = code("POST", "/lookup-lists");
    public static final String POST_LOOKUP_LISTS_ID = code("POST", "/lookup-lists/{id}");
    public static final String POST_LOOKUP_LISTS_DELETE = code("POST", "/lookup-lists/{id}/delete");
    public static final String POST_LOOKUP_LISTS_ITEMS = code("POST", "/lookup-lists/{id}/items");
    public static final String POST_LOOKUP_LISTS_ITEMS_ID = code("POST", "/lookup-lists/{id}/items/{itemId}");
    /** Hard delete and anonymisation of an item — the two actions that remove data. */
    public static final String POST_LOOKUP_LISTS_ITEMS_DELETE = code("POST", "/lookup-lists/{id}/items/{itemId}/delete");
    /** Upload, preview, apply and discard of an Excel import. */
    public static final String POST_LOOKUP_LISTS_IMPORT = code("POST", "/lookup-lists/{id}/import");

    // ── Operational data ──────────────────────────────────────────────────────────
    public static final String GET_LOG_SHEETS = code("GET", "/log-sheets");
    public static final String GET_LOG_SHEETS_ID = code("GET", "/log-sheets/{id}");
    public static final String POST_LOG_SHEETS_CUSTOM = code("POST", "/log-sheets/custom");
    public static final String GET_LOG_SHEETS_OPTIONS_ASSETS = code("GET", "/log-sheets/options/assets");
    /**
     * Approving a completed round, and withdrawing that approval.
     *
     * <p>Their own rows rather than a reuse of {@code POST:/log-sheets/{id}/void}, even though the
     * same people hold both today: reviewing work and invalidating it are different authorities,
     * and a site that wants a separate reviewer role has to be able to grant one without the
     * other. V6 grants them to whoever already holds void, so the default behaviour is unchanged.
     */
    public static final String POST_LOG_SHEETS_APPROVE = code("POST", "/log-sheets/{id}/approve");
    public static final String POST_LOG_SHEETS_UNAPPROVE = code("POST", "/log-sheets/{id}/unapprove");
    public static final String POST_LOG_SHEETS_VOID = code("POST", "/log-sheets/{id}/void");
    public static final String POST_LOG_SHEETS_UNVOID = code("POST", "/log-sheets/{id}/unvoid");
    /** «بررسی ثبت‌ها» (V87): the page. Each decision made on it has a permission of its own (V88). */
    public static final String GET_ENTRY_READINGS = code("GET", "/log-sheets/{id}/entries/{entryId}/readings");
    public static final String POST_ENTRY_READING_TAKE = code("POST", "/log-sheets/{id}/entries/{entryId}/readings/take");
    public static final String POST_ENTRY_READING_RESTORE = code("POST", "/log-sheets/{id}/entries/{entryId}/readings/restore");
    public static final String POST_ENTRY_READING_REJECT = code("POST", "/log-sheets/{id}/entries/{entryId}/readings/reject");
    /** Writing a new value rather than choosing between the recorded ones: ADMIN only until granted. */
    public static final String POST_ENTRY_READING_CORRECT = code("POST", "/log-sheets/{id}/entries/{entryId}/readings/correct");
    public static final String POST_LOG_SHEETS_REOPEN = code("POST", "/log-sheets/{id}/reopen");
    public static final String POST_LOG_SHEETS_CANCEL = code("POST", "/log-sheets/{id}/cancel");
    public static final String GET_REPORTS = code("GET", "/reports");
    /** V78: opening and running a report somebody wrote in SQL; which ones is decided per report. */
    public static final String GET_CUSTOM_REPORTS = code("GET", "/custom-reports");
    public static final String GET_REPORT_BUILDER = code("GET", "/report-builder");
    public static final String POST_REPORT_BUILDER = code("POST", "/report-builder");

    // ── NFC fault reports ──────────────────────────────────────────────────────
    public static final String GET_NFC_FAULT_REPORTS = code("GET", "/nfc-fault-reports");
    public static final String POST_NFC_FAULT_REPORTS = code("POST", "/nfc-fault-reports");
    public static final String POST_NFC_FAULT_REPORTS_DELETE = code("POST", "/nfc-fault-reports/{id}/delete");

    // ── Ops / monitoring (admin) ───────────────────────────────────────────────
    /** Guards everything under /actuator/** except the public liveness/readiness probes. */
    public static final String GET_ACTUATOR = code("GET", "/actuator/**");
    /** Guards the OpenAPI spec and Swagger UI (/v3/api-docs/**, /swagger-ui/**, /swagger-ui.html). */
    public static final String GET_API_DOCS = code("GET", "/v3/api-docs/**");

    // ── Mobile API ────────────────────────────────────────────────────────────────
    public static final String GET_API_BOOTSTRAP = code("GET", "/api/bootstrap");
    public static final String POST_API_LOG_SHEETS_BATCH = code("POST", "/api/log-sheets/batch");
    /**
     * Partial values from a round still being walked — see {@code LogSheetService.saveProgressBatch}.
     *
     * <p>Its own row rather than a reuse of {@code POST:/api/log-sheets/batch}, because the two
     * answer different questions: batch delivers finished work and progress publishes unfinished
     * work. A site that wants supervisors to see live progress everywhere but one unit, or that
     * wants to turn the traffic off entirely without stopping anybody delivering a round, needs
     * to be able to say so.
     */
    public static final String POST_API_LOG_SHEETS_PROGRESS = code("POST", "/api/log-sheets/progress");
    /**
     * A reference list's items for a tablet (V23, roadmap §31 Phase 2). Its own row rather than a
     * reuse of batch, for the same kind of reason as progress: a list may be personal data, and an
     * administrator must be able to keep it off a role's devices while that role still delivers
     * rounds (its lookup fields then take a code). Necessary, never sufficient — the service also
     * requires an open round assigned to the caller that draws from the list.
     */
    public static final String GET_API_LOOKUPS_ITEMS = code("GET", "/api/lookups/{code}/items");
    public static final String GET_API_LOG_SHEETS_BUNDLE = code("GET", "/api/log-sheets/{id}/bundle");
    public static final String GET_API_ASSET_ENTRIES_NFC = code("GET", "/api/asset-entries/nfc/{nfcTagId}");
    public static final String POST_API_ASSET_ENTRIES_NFC_SERIAL = code("POST", "/api/asset-entries/{id}/nfc-serial");
    public static final String POST_API_NFC_FAULT_REPORTS_BATCH = code("POST", "/api/nfc-fault-reports/batch");

    /** Default endpoint permissions for the USER system role. */
    public static final String[] USER_DEFAULT = {
            GET_LOG_SHEETS, GET_LOG_SHEETS_ID,
            GET_API_BOOTSTRAP, POST_API_LOG_SHEETS_BATCH
    };
}
