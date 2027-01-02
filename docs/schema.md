# Database Schema

The complete PostgreSQL schema, table by table: the DDL, what each column is for, and why
each index exists.

> **This file describes the schema as it is *now*, not as it was built.** Migrations are a
> history of edits; a table's definition is spread across however many of them touched it.
> When you want to know what `log_sheets` looks like today, reading `V1 → V2 → V3` and
> replaying them in your head is the slow, error-prone way. Read this instead — and when you
> add a migration, update the affected section here in the same commit.

**Migration files:** [`src/main/resources/db/migration/`](../src/main/resources/db/migration/)

**The whole schema as DDL:** [Appendix — every table as `CREATE TABLE`](#appendix--every-table-as-create-table)
at the end of this file — generated from a migrated database, never edited by hand, and kept
equal to the migrations by `SchemaDdlDocumentationTest`.

| Version | File | What it did |
|---|---|---|
| V1 | `V1__initial_schema.sql` | Everything below except where noted. **Closed — never edit it.** |
| V2 | `V2__reading_time_and_import_heartbeat.sql` | Two changes, consolidated while the schema was still development-only: `asset_status_change_requests.reading_recorded_at`, and `import_jobs.heartbeat_at` + `ix_import_jobs_status_heartbeat` (lets a wedged import be detected without a restart). **Applied — do not merge into it again; the next change is V3.** |
| V3 | `V3__capabilities_integration_api_and_answered_form_data.sql` | **Everything between the V2 release and the next one.** Seven parts, in one file because production has run none of them — it is still on V2, so it advances by one version instead of several for changes it has never seen. **(a)** Eleven `CAP:*` rows in `permissions` (`category = 'capability'`, null method/path) plus the `role_permissions` grants that reproduce the previous role-code behaviour exactly — this is what makes a duplicated role behave like its original, see [security.md](security.md#3-capabilities--access-that-is-not-about-an-endpoint). **(b)** `users.org_unit` and `users.org_position`: optional free-text personnel attributes (150 chars, nullable, not unique), deliberately unrelated to `operational_units`. **(c)** Seeds `attachments.image_annotation_enabled`, `nfc.strict_serial_match` and `nfc.manual_entry_enabled` (all `true`) into `app_settings`, `ON CONFLICT DO NOTHING` so an installation that already chose a value keeps it. **(d)** The Integration API: `api_keys`, `api_key_usage`, four `/integration-keys` admin permissions granted to `ADMIN` only, and `idx_log_sheets_status_finalized_at`. **(e)** Drops `fk_audit_log_actor_user` entirely, so `audit_log.actor_user_id` has **no foreign key** — an audit row is written whether or not its actor still exists (gotcha #84). **(f)** Rewrites every `log_sheet_entries.form_data` without its **unanswered** keys — JSON null, blank or whitespace-only strings, empty arrays, and attachment references with no ids — so an asset nobody filled stores `{}`; repairs the rows the web fill form contaminated by posting every field of every entry on every save, and is idempotent. **(g)** `api_sessions` gains **`ux_api_sessions_one_active`**, a UNIQUE partial index on `(user_id) WHERE revoked_at IS NULL`, replacing V1's non-unique `idx_api_sessions_active`; duplicates the old race left behind are superseded first, newest row per user surviving. **Applied.** Consolidated twice: first from `V3__role_capabilities.sql` + a user-fields migration, then from four unreleased files. Both times development databases were repaired by hand, because Flyway validates `description` and `script` as well as the checksum — see AGENTS.md gotcha #86 for the exact procedure, including the stale copies under `target/classes` that otherwise stop the boot. |
| V4 | `V4__entry_revisions_progress_sync_and_approval.sql` | **Everything between the V3 release and the next one**, in one file because production has run none of it — it is still on V3, so it advances by one version instead of three. Three sections, each keeping its own header. **(1)** `log_sheet_entry_revisions` — the reading a correction replaced, append-only, with the two indexes the entry and sheet panels read it by. Before it, a supervisor editing a delivered round destroyed the operator's measurement with no trace anywhere on the server. **(2)** Progress reporting from a round still being walked: `log_sheets.draft_saved_by_user_id` and `draft_source`, the `POST:/api/log-sheets/progress` permission granted *derived from the existing `batch` grant* so a duplicated role inherits it, and `idx_log_sheet_entries_filled` (partial, `WHERE max_severity IS NOT NULL`) so the «پیشرفت» column costs one indexed count per sheet instead of a scan. **(3)** Approval and the two review queues: `log_sheets.approved_at` + `approved_by_user_id` with the `/approve` and `/unapprove` permissions granted *derived from the existing `void` grant*, `idx_log_sheets_awaiting_approval` (partial, `WHERE status = 'SUBMITTED'`) — **no backfill**, existing `SUBMITTED` rows stayed `SUBMITTED` because nobody approved them; `log_sheet_entry_revisions.attachment_snapshot JSONB`, what each attachment a replaced value referenced actually *was*, so a photo the correction deleted can be described rather than reported missing; and `idx_nfc_fault_reports_created_at (created_at DESC, id DESC)` for the now-paginated fault-report queue. Applied migrations are immutable. Consolidated from three unreleased files (`V4__log_sheet_entry_revisions`, `V5__log_sheet_progress_sync`, `V6__log_sheet_approval_and_attachment_snapshots`); development databases were repaired by hand, see AGENTS.md gotcha #86. |
| V5 | `V5__class_hierarchy_and_per_asset_field_overrides.sql` | **Per-asset parameters and bands** — [roadmap §20](roadmap.md). `asset_classes.parent_id` with a partial index and `trg_asset_classes_single_level`, a trigger because the Excel import writes this table too and a one-level cap enforced only in Java is not a cap. `asset_entries.field_source VARCHAR(16) NOT NULL DEFAULT 'INHERIT'` + `field_overrides JSONB` with two CHECK constraints tying them together, and `log_sheets.field_overrides_snapshot JSONB` so a re-banded machine freezes its own thresholds beside the schema. Measured on a clone of the operational database: ~25 ms, 10,900 assets unchanged. |
| V6 | `V6__rename_field_keys_that_are_not_identifiers.sql` | **A data migration, not a schema change.** Four pump parameters had been created with spaces in their `field_key`; the key is an identity and appears in seven places, so renaming one in the panel orphaned every reading taken under the old name — 1,201 entries for one of them. Renames the definition and carries all seven places with it, one pair at a time inside a loop (`UPDATE … FROM` applies at most one source row per target row, so a joined version renamed one key of four and looked plausible — AGENTS.md #158), and ends with a verification block that raises if any old key survived. Nothing is deleted; a value moves from one key to another. |
| V7 | `V7__field_definition_disable_permission.sql` | **The permission behind switching a class parameter off** — `POST:/asset-classes/{classId}/fields/{fieldId}/state`, category `master-data`. `field_definitions.deleted` had been inert since V1: eight readers honoured it and nothing wrote it. One row in `permissions`, granted *derived from the existing `…/delete` grant* so a duplicated role inherits it and ADMIN is reached by the same rule (V1's blanket CROSS JOIN was a one-time snapshot). No schema change — the column already exists and defaults to `false`. |
| V8 | `V8__restrict_approval_withdrawal_to_admin.sql` | **Withdrawing an approval becomes the system administrator's alone.** No schema change and no row of data touched: it `DELETE`s the `role_permissions` rows for `POST:/log-sheets/{id}/unapprove` belonging to every role **except** `ADMIN`. `approve` is untouched — a supervisor still reviews their own unit's rounds; only the door back closes. Revoked from "everything that is not ADMIN" rather than from a list of role codes, because a duplicated `SUPERVISOR` has a new code and the same grants ([security.md](security.md#3-capabilities--access-that-is-not-about-an-endpoint)) and a code list would leave the copy holding exactly what this removes. It also removes grants an administrator made by hand, deliberately: `role_permissions` records that a role *has* a permission, never *why*. Granting it back takes **two** things — this permission **and** `CAP:SUPERVISE_ANY_UNIT` or a real `unit_supervisors` row, because `requireSupervisorOrAdmin` asks a second question underneath (AGENTS.md #161). |
| V9 | `V9__sheet_level_fields.sql` | **A log sheet's own questions** — asked once per round rather than once per asset ([roadmap §24](roadmap.md)). `log_sheet_fields` (the columns of `field_definitions` with a polymorphic owner: a template *or* a sheet, one CHECK enforcing exactly one, and a **non-partial-on-`deleted`** unique index per owner for the reason §23 records). `log_sheets` gains `sheet_field_definitions_snapshot` + `sheet_form_data`, and `sheet_form_filled_by_user_id` / `sheet_form_updated_at` / `sheet_form_source` — **its own** attribution, because `draft_saved_by_user_id` moves on every per-asset save. `log_sheet_revisions` is the sheet-level twin of `log_sheet_entry_revisions`. Five `master-data` permissions for the editor, granted *derived from the existing template-edit grant*. Nothing is required in this release and no completion is blocked. |
| V10 | `V10__sheet_form_media_and_custom_sheet_questions.sql` | **A round-level question may carry media, and a custom sheet may ask questions of its own** ([roadmap §24](roadmap.md), phases D and E). Three additive changes, no stored row touched: `attachments.asset_id` becomes **nullable** (NULL means "this media answers the round's own question" — the one thing besides an asset that a log sheet's attachment can belong to) with a partial index `idx_attachments_sheet_field` serving it; five `log-sheet` permissions for `/log-sheets/{id}/fields`, granted *derived from* `POST:/log-sheets/custom` so a duplicated role keeps both halves; and nothing at all for `AssetSelectionMode.NONE`, because `asset_selection_mode` is `VARCHAR(20)` with no CHECK. |
| V11 | `V11__asset_scan_mode.sql` | **How a round identifies its assets — NFC, QR, either, or nothing** ([roadmap §25](roadmap.md)). `log_sheet_templates.scan_mode` and `log_sheets.scan_mode`, both `NOT NULL DEFAULT 'NFC'` so every template and round that exists today is *explicitly* what it already was; the sheet's copy is **frozen at generation**, never read back through the template. Plus `PWA_QR` admitted by `ck_lser_entry_source`, which would otherwise have refused the first **correction** of a QR reading while accepting the reading itself. |
| V12 | `V12__asset_less_rounds_require_no_scan.sql` | **A round with no equipment cannot require a scan.** V11's `NOT NULL DEFAULT 'NFC'` was right for rounds that had assets and wrong for the asset-less ones (V10): the tablet showed a «شروع اسکن NFC» card on a round with nothing to point it at. Backfills `scan_mode = 'NONE'` for every template whose `asset_selection_mode` is `NONE` and every sheet with no entries — finished ones included, because a default that was never true of them is not history. See AGENTS.md #170. |
| V13 | `V13__device_enrollment.sql` | **Which handheld may use the mobile app** ([security.md §3c](security.md#3c-device-enrolment--which-handheld-may-use-the-mobile-app), [roadmap §30](roadmap.md)). Additive only: `devices` (one row per physical device — its ECDSA P-256 public key, its standing, and the one-time code of a pending request, stored as a SHA-256 hash), `device_auth_challenges` (single-use login nonces), a nullable `api_sessions.device_id`, the switch `auth.device_enrollment.enabled` seeded **`false`**, and three `admin` permissions granted *derived from* `POST:/api-sessions/{id}/revoke`. With the switch off nothing reads any of it and every existing session — all of which have `device_id = NULL` — is untouched. |
| V14 | `V14__void_submission_round_answers.sql` | **A voided sync keeps the round's own answers** ([roadmap §34](roadmap.md)). `log_sheet_void_submissions` gains a nullable `sheet_form_data JSONB`: before it, the void path kept `payload` (the per-asset readings) and discarded the `sheetFormData` the tablet sent in the same request, so a takeover, cancellation or double completion of a round with questions lost those answers without trace — and an asset-less round lost everything. A column of its own rather than a reshaped `payload`, which every reader iterates as assets. No backfill: what was discarded is not anywhere to copy from. |
| V15 | `V15__void_submission_evidence.sql` | **A voided sync's photographs can reach the server, as that void's evidence** ([roadmap §35](roadmap.md)). `attachments.void_submission_id` (nullable, FK to `log_sheet_void_submissions`, cascade). Before it every such upload was refused with 403 once the sheet had moved on, so the review page showed «فایل پیوست در دسترس نیست» and the files stayed on the tablet. A marked row is left out of everything that reads the live round — the per-field ceiling, reference adoption, the bundle, the integration API — and cannot be deleted. |
| V16 | `V16__dashboard_reaches_whoever_reads_reports.sql` | **The landing dashboard reaches whoever may already read a report** ([security.md §2a](security.md), [reports.md §0](reports.md)). **No schema change at all** — seed data only: it grants `GET:/` to every role already holding `GET:/reports`, which on the seeded roles means `SUPERVISOR`. Derived from that existing grant rather than from a list of role codes, so a role duplicated from `SUPERVISOR` inherits the reports and the landing page together instead of getting the reports and an access-denied home. `ADMIN` and `HIGH_USER` already held it, so for them it inserts nothing. The page itself changed from an inventory counter to a per-unit periodic dashboard, whose two grouped aggregates read `log_sheets` and `log_sheet_entries` through plans the report suite already measured — nothing needed an index. |
| V17 | `V17__alarms.sql` | **Alarms** ([alarms.md](alarms.md), roadmap §11). Five new tables, nothing existing altered: `alarm_rules` (which field definition raises an alarm — one rule per definition), `alarms` (one row per asset × rule condition, OPEN → ACKNOWLEDGED → CLOSED, with a partial unique index allowing one live alarm per condition), `alarm_events` (its timeline), `alarm_evaluation_requests` (the durable queue a completion writes into instead of evaluating inline) and `alarm_webhook_deliveries` (the outbox). Eight permissions, granted *derived from* `GET:/asset-status-requests`, `POST:/asset-status-requests/{id}/decide` and `GET:/integration-keys`. No foreign key to `users` on any actor column, like `audit_log`. |
| V18 | `V18__alarm_rules_cover_many_parameters.sql` | **One alarm rule for many parameters, and one default for all of them** ([alarms.md](alarms.md) §2). `alarm_rules` gains `scope` (`FIELDS` / `ALL_FIELDS`, at most one of the latter — `ux_alarm_rules_one_default`) and `name`; its single `field_definition_id` moves into the new `alarm_rule_fields` (a parameter in at most one rule — `uq_alarm_rule_fields_field`). An alarm's identity becomes (`asset_id`, `field_definition_id`) — `ux_alarms_one_live_per_asset_and_field` replaces the per-rule index, and `alarms.field_definition_id` becomes NOT NULL after a back-fill. A new migration rather than an edit because V17 had already been applied; every V17 rule, alarm and event is carried across unchanged, proven by `AlarmRuleMigrationIntegrationTest` against a schema that really ran V17. |
| V19 | `V19__log_sheet_categories.sql` | **What kind of work a round is** ([roadmap §28](roadmap.md)). `log_sheet_categories` (code fixed once created, `ux_log_sheet_categories_code_lower`, active flag); `log_sheet_templates.category_id`; `log_sheets.category_id` **and** `category_name`, frozen onto the round when it is raised, tied together by `ck_log_sheets_category_frozen`; two partial indexes for the list filter and the delete guard. Every key to the category is NO ACTION — a category still named by a template, a round or (V20) an integration key is refused, never cascaded. Four `master-data` permissions granted *derived from* `POST:/log-sheet-templates`. |
| V20 | `V20__integration_key_scopes.sql` | **What one integration API key may read.** `api_keys.scope_statuses` (comma-separated finished statuses, NULL = all; `ck_api_keys_scope_statuses` pins it to the five the API exposes) and `api_key_categories` (no rows = every category; RESTRICT to the category so a key never widens silently). The permission `POST:/integration-keys/{id}/scope` granted *derived from* `POST:/integration-keys`. Every existing key has neither, and reads exactly what it read before. |
| V21 | `V21__alarm_webhook_endpoints.sql` | **Alarm webhooks configured in the panel, several of them** ([alarms.md §7](alarms.md)). `alarm_webhook_endpoints` (address, optional `api_key`, generated `signing_secret`, events, contact-details switch, `rule_scope`), `alarm_webhook_endpoint_rules` (the rules a `SELECTED` receiver is for; RESTRICT to `alarm_rules`), and `alarm_webhook_deliveries.endpoint_id` (SET NULL) + `endpoint_name` (frozen) — the event id becomes unique **per endpoint** (`ux_alarm_webhook_deliveries_event_endpoint` replaces `uq_alarm_webhook_event`). Six `admin` permissions: the page *derived from* `GET:/alarm-rules`, the writes *derived from* `POST:/integration-keys`. The old `app.alarm.webhook.url` is imported once, at the first start, by `AlarmWebhookLegacyImportRunner` (a migration cannot read configuration). |
| V22 | `V22__lookup_lists.sql` | **Reference data — lookup lists and their items** ([§4b below](#4b-reference-data--lookup-lists), roadmap §31 Phase 2). Three new tables, nothing existing altered: `lookup_lists` (code fixed once created, its own declared `columns` as jsonb, an optional parent list, a `revision` counter moved only by an SQL increment), `lookup_items` (code unique per list case-insensitively, `attributes` jsonb, `deactivated_at` tied to `active` by a CHECK, `anonymised_at`, a derived `search_text`, and the `(list_id, updated_at, id)` index a device cursor will need) and `lookup_list_imports` (one row per applied Excel import; cascades with its list on purpose). Eight `master-data` permissions granted *derived from* `POST:/users`, because a list may hold personal data. (V22 alone pointed no field at a list; V23 and the `lookup` field types do — below.) |
| V23 | `V23__lookup_lists_on_devices.sql` | **Reference lists on a device** ([§4b](#4b-reference-data--lookup-lists), roadmap §31 Phase 2 — «the device lease»). `lookup_lists.device_lease_hours` (1–720, default 24: how long a tablet keeps a list after its **last sync**, not after login), `lookup_downloads` (one row per page a device fetched — list, user, API session `jti`, revision, count, cursor, time; RESTRICT to its list, so a list a device ever held is deactivated, never deleted) and `GET:/api/lookups/{code}/items`, granted *derived from* `POST:/api/log-sheets/batch` — a permission of its own so an administrator can keep personal lists off a role's tablets and leave its rounds deliverable. No existing row is touched. |
| V24 | `V24__device_retention_settings.sql` | **How long a round stays on the tablet** (roadmap §41, [`app_settings` below](#app_settings)). No table changes: three `app_settings` rows seeded `ON CONFLICT DO NOTHING` — `device.synced_retention_hours` (`24`, 1–720), `device.unsynced_purge_enabled` (**`false`**) and `device.unsynced_retention_hours` (`168`, 72–8760). They reach every tablet on `/api/bootstrap` (`deviceRetention`) and are read by the PWA's local purge; the server purges nothing with them. **Seeding the switch off is a behaviour change on the tablets**: a round the server refused, or a draft past its deadline, is no longer deleted from the device after 7 days / 24 hours (PWA issue P-01). |
| V25 | `V25__late_work_kept_and_device_backlog.sql` | **Late work is kept, and a tablet reports what it has not delivered** (issue.md B-01/B-02/B-03; the PWA's P-01/P-02/P-03). `log_sheet_void_submissions.late_progress` (boolean, default false) with the partial unique index `ux_lsvs_late_progress_per_user` — one *late-progress* row per (sheet, operator) for readings of an unfinished round that arrived after its deadline ([§ log_sheet_void_submissions](#log_sheet_void_submissions)). `api_sessions.undelivered_count` / `undelivered_oldest_at` / `backlog_reported_at` with `ck_api_sessions_undelivered_count` ([§ api_sessions](#api_sessions)). The permission `POST:/api/sync/backlog`, granted *derived from* `POST:/api/log-sheets/batch`. No existing row is rewritten. |
| V26 | `V26__bounded_void_submissions.sql` | **What one person can leave on a sheet is bounded** (issue.md B-04 §2–§3). `log_sheet_void_submissions.payload_hash` (`VARCHAR(64)`, nullable — SHA-256 of the submission's canonical content) and `idx_lsvs_sheet_submitter (log_sheet_id, submitted_by_user_id)`. An identical refused submission updates the existing row instead of adding one; past five different ones per person per sheet the next is answered `kept: false` and stored nowhere ([§ log_sheet_void_submissions](#log_sheet_void_submissions)). No existing row is rewritten; their `payload_hash` stays NULL. |
| V27 | `V27__reject_all_pending_devices_permission.sql` | **«رد همه» on the devices page** (issue.md B-12). The permission `POST:/devices/pending/reject`, granted *derived from* `POST:/devices/{id}/revoke` (ADMIN in the seed). No table changes. |
| V28 | `V28__device_wipe_clock_guard_offline_session.sql` | **Wipe on revoke, the device clock at completion, and the offline-session ceiling** (roadmap §42; issue.md B-17; the PWA's roadmap §7). Additive only, every new column nullable. `devices.wipe_requested_at` / `wipe_requested_by` (FK `users`, RESTRICT) / `wipe_signalled_at` / `wipe_confirmed_at` with four CHECKs (an order only on a `REVOKED` row, always attributed, nothing signalled or confirmed that was never ordered); the permissions `POST:/devices/{id}/wipe` and `POST:/devices/{id}/wipe/cancel`, granted *derived from* `POST:/devices/{id}/revoke`; `log_sheets.completed_at_reported` + `client_clock_offset_ms` and the same two on `log_sheet_void_submissions`; two `app_settings` rows, `device.offline_session_limit_enabled` (`false`) and `device.offline_session_limit_hours` (`72`). [§ `devices`](#devices-v13), [§ `log_sheets`](#log_sheets), [§ `app_settings`](#app_settings). |
| V29 | `V29__ad_hoc_field_forms.sql` | **Ad-hoc field forms (carrier 3)** ([§ form_definitions](#form_definitions-v29), roadmap §39). Tables: `form_definitions`, `form_definition_units` (allowed filing units), `form_fields` (sibling of `log_sheet_fields`, non-partial unique key index), `form_submissions` (`DRAFT`\|`SUBMITTED`, `reporter_unit_id` + `subject_unit_id` with subject mirrored from reporter on write, freeze-on-first-draft snapshot, unique `client_action_id`). Attachments: `log_sheet_id` nullable; `form_submission_id` added; `ck_attachments_one_owner` XOR; void evidence still requires a log sheet. Permissions: DEFINE derived from `POST:/users`; panel VIEW from `GET:/log-sheets`; FILL mobile from `POST:/api/log-sheets/batch`. Lookup grant widened to fillable forms ([security.md](security.md)). |
| V30 | `V30__form_submission_review_and_panel_fill.sql` | **Form review + panel FILL.** Status CHECK widened to `DRAFT`\|`SUBMITTED`\|`APPROVED`\|`VOIDED`; `approved_at` / `approved_by_user_id`; `form_submission_action_log` (APPROVE/UNAPPROVE/VOID/UNVOID). Panel draft/submit authorities derived from mobile FILL; approve/void/unvoid from log-sheet void holders; unapprove from log-sheet unapprove (ADMIN after V8). VIEW list remains subject-unit scoped (behaviour in services, not a new column). |
| V31 | `V31__form_submission_reopen_and_revisions.sql` | **Form reopen + answer revisions.** `form_submission_action_log` gains `REOPEN`; `form_submission_revisions` (append-only old `form_data`, twin of `log_sheet_revisions`); permission `POST:/form-submissions/{id}/reopen` derived from log-sheet reopen. SUBMITTED → DRAFT for subject-unit supervisors; prior answers snapshotted before edit. |
| V32 | `V32__form_submissions_all_permission.sql` | **«همهٔ ارسال‌های فرم» is its own authority.** `GET:/form-submissions/all`, granted derived from `POST:/users` (ADMIN today). Not a new URL: `GET /form-submissions` with no `formId` checks it; `?formId=` stays on `GET:/form-submissions` so unit VIEW is unchanged. No table change. |
| V33 | `V33__form_submission_submit_action_and_attachment_snapshot.sql` | **Form history parity with log sheets.** `form_submission_action_log` gains `SUBMIT` (logged on every successful final submit). `form_submission_revisions.attachment_snapshot` — same role as `log_sheet_entry_revisions` (describe removed media in «مقادیر پیشین»). |
| V34 | `V34__form_schema_versions.sql` | Immutable form definitions for offline delivery. |
| V35 | `V35__form_last_answer_saver.sql` | Last answer saver on a filing, recovered where existing history identifies the actor. |
| V36 | `V36__form_submission_receipts.sql` | Nullable `form_submission_action_log.client_action_id varchar(255)`, unique when present. Only SUBMIT can hold a key. The current filing's action key identifies its active delivery cycle. |
| V37 | `V37__form_history_cursor.sql` | `form_history_counters(reporter_id bigint primary key references users on delete cascade, position bigint not null)` and `form_submissions.history_position bigint not null default 0`. The insert/update trigger advances the reporter's counter inside the writing transaction. Unique index `ux_form_history_position(reported_by_user_id, history_position)` supports keyset reads. Historical filings start at their existing id. |
| V38 | `V38__template_parameter_selection.sql` | Stable source bindings, versioned equipment selection on templates and a frozen per-equipment dictionary on issued rounds. |
| V39 | `V39__form_line_attachments.sql` | A photo on one row of a repeating form group. `attachments.line_row_id` and `attachments.line_column_key` are null for every header field and every log-sheet file. |
| V40 | `V40__criticality_rate_of_change_and_form_alarm_samples.sql` | `asset_entries.criticality` (`CRITICAL` / `IMPORTANT` / `NORMAL`, or null). `alarms.form_submission_id`. `alarm_evaluation_requests.form_submission_id`, with `log_sheet_id` nullable and exactly one of the two set. `form_parameter_readings`: one accepted asset-parameter line, inactive after void or reopen. |
| V41 | `V41__reading_breach_cause_and_asset_rate.sql` | Why a reading breached: `log_sheet_entries.breach_causes` and the same column on `log_sheet_entry_revisions`; `form_parameter_readings.breach_cause`; `alarms.last_breach_cause`; `alarm_events.breach_cause`. Codes are `BAND_WARNING`, `BAND_DANGER`, `RATE`, `BAND_WARNING_AND_RATE`, `BAND_DANGER_AND_RATE`. The asset rate limit is not a new column: it is `validation.rateOfChange` on the asset's own override. |
| V42 | `V42__alarm_rule_asset_exceptions.sql` | One asset of a ruled parameter may use a different consecutive count, and optionally a different clear-after. `alarm_rule_asset_exceptions` hangs on the rule that governs the parameter. `uq_alarm_rule_asset_exceptions_asset_field` is one row per asset and parameter. |
| V43 | `V43__asset_class_excel_import.sql` | **Excel import of asset classes by name.** Two `master-data` permissions, `POST:/asset-classes/import` and `GET:/asset-classes/import-template`, granted *derived from* `POST:/asset-classes`. No table change — a row creates a top-level class from the single `name` column. |
| V44 | `V44__log_sheet_delivery_fingerprint.sql` | Adds round delivery fingerprints, promoted replay keys and the superseded marker for retired form parameter samples. |
| V45 | `V45__device_wipe_inventory.sql` | Adds nullable `api_sessions.wipe_inventory` (varchar(512)) for the latest six device-reported counts. |
| V46 | `V46__offline_asset_directory_revision.sql` | Adds `asset_directory_revision(source_table text PRIMARY KEY, revision uuid NOT NULL)`. Statement triggers rotate the affected source token in the writing transaction. |
| V47 | `V47__accepted_entry_history_and_attachment_quarantine.sql` | Accepted entry history projection and attachment quarantine |
| V48 | `V48__accepted_history_planner_statistics.sql` | Planner statistics for accepted answer history |
| V49 | `V49__asset_directory_revision_on_change.sql` | Replaces V46's triggers. A token now rotates only when a statement actually inserts, deletes or changes a row, and the scheduler cursor (`log_sheet_templates.next_run_at`, `last_run_at`) is ignored. TRUNCATE still always rotates. See «Offline equipment directory revision (V46, V49)» below. |
| V50 | `V50__users_must_change_password.sql` | `users.must_change_password boolean NOT NULL DEFAULT false`. Set on the bootstrap administrator and on any active local administrator still on the shipped password; cleared by any password change. While set, the panel shows only the password page and the tablet API issues no token (issue R-12). |
| V51 | `V51__form_submission_list_order.sql` | `idx_form_submissions_updated (updated_at DESC, id DESC)` and `idx_form_submissions_form_updated (form_definition_id, updated_at DESC, id DESC)`, the two orders the panel's form-submission list reads (issue R-20). |
| V52 | `V52__api_session_app_version.sql` | `api_sessions.app_version varchar(64)`, the app build the tablet reported with its last backlog; null from an older build. |
| V53 | `V53__mobile_inventory.sql` | Physical tablet register ([roadmap §59](roadmap.md#mobile-fleet-register), increment 1 and the manual link). `mobile_inventory_items`, `mobile_inventory_enrolments`, `mobile_inventory_events`, and four `/tablets` permissions granted *derived from* `GET:/devices`. Does not report an app version and does not import old enrolment history. |
| V54 | `V54__field_help_text.sql` | Optional plain-text hint on a field ([roadmap §58 B](roadmap.md#field-hints)). Nullable `help_text VARCHAR(500)` on `field_definitions`, `log_sheet_fields` and `form_fields`. A line-group column stores the same text as `validation.columns[].helpText` and omits the key when there is none. A blank hint is SQL NULL. It is not an answer and it is not a validation rule. |
| V55 | `V55__offline_session_token_expiry_lock.sql` | Two `app_settings` rows (issue R-13): `device.offline_session_end_at_token_expiry` (`false`) and `device.offline_session_token_grace_minutes` (`60`). Read by the tablet only; the server never acts on them. |
| V56 | `V56__plant_wide_asset_search.sql` | Plant-wide asset search for a connected filer ([roadmap §58 A](roadmap.md#global-asset-picker)). The SQL function `asset_search_norm(text)` (`PersianSearchNormalizer` in SQL), two partial `"C"`-collation prefix indexes on the lower-cased code and tag of active assets, and — when `pg_trgm` can be created — a partial GIN trigram index over the normalised code, names and tag. Without `pg_trgm` the migration still succeeds and a contains search reads the table. |
| V57 | `V57__asset_card_recent_rounds.sql` | One `app_settings` row, `asset_card.recent_rounds` (`3`, bounds 0–10): how many accepted rounds the asset card carries per asset in a round's bundle. No new storage: the history is read through V47's `idx_entries_accepted_history`. |
| V58 | `V58__maintenance_needs_and_asset_condition.sql` | Maintenance needs raised from form filings, and one condition per asset ([roadmap §57](roadmap.md)). `form_definitions.maintenance_need_mapping` (jsonb object or null), `asset_maintenance_needs`, `asset_maintenance_need_events`, `asset_conditions`, `asset_condition_events`, and four permissions granted *derived from* `GET:/alarms` and `POST:/alarms/{id}/close`. See [Maintenance needs and asset condition (V58)](#maintenance-needs-and-asset-condition-v58). |
| V59 | `V59__asset_condition_backfill.sql` | Writes `asset_conditions` (and one `SUGGESTED` event) for every asset that has a live alarm and no row. V58 started the table empty, so an alarm already live at the upgrade left its asset reading NORMAL until that alarm next changed. It is `AssetConditionService.suggest` in SQL and never touches an existing row; `AssetConditionBackfillIntegrationTest` runs it and then the Java refresh, and fails if the refresh would change anything. |
| V60 | `V60__reference_documents.sql` | **Reference documents** (roadmap §61 A): `reference_documents` (one published PDF; a replacement is a new row) and `reference_document_links` (a document on a template, a form, an asset or an asset class). Folds `log_sheet_template_guides` in — refusing to run if any of its rows is not a PDF — and drops it. Adds `POST:/reference-documents` «مدیریت اسناد مرجع», granted to every role holding `POST:/asset-classes/{id}`. See [§ Reference documents](#reference_documents-and-reference_document_links). |
| V61 | `V61__log_sheet_alarm_indexes.sql` | Partial indexes `idx_alarms_log_sheet` and `idx_alarm_events_log_sheet` on `log_sheet_id` where it is not null. The log-sheet page lists alarms tied to that round by these two lookups, then loads those ids. |
| V62 | `V62__form_instruction_blocks.sql` | Read-only instruction text on a form. `instruction_blocks` (owner `FORM`, body at most 2000 characters, at most 20 active, retired rather than deleted). Nullable `form_schema_versions.layout` and `form_submissions.layout_snapshot`. A form with no instruction keeps `layout` null, so an existing schema version is unchanged. |
| V63 | `V63__instruction_block_owners.sql` | The same texts on a class, an asset, a template and a custom log sheet. Drops the form-only foreign key, widens the owner check to `FORM`, `CLASS`, `ASSET`, `TEMPLATE`, `LOG_SHEET`, and adds nullable `log_sheets.layout_snapshot`. A round with no instruction keeps that column null. |
| V64 | `V64__reference_document_images.sql` | A reference document may be a **JPG or PNG picture** as well as a PDF. Replaces `ck_reference_documents_pdf` with `ck_reference_documents_type` (`application/pdf`, `image/jpeg`, `image/png`). The type is the one the file's signature proved at upload. Every existing row is a PDF and stays valid. See [§ Reference documents](#reference_documents-and-reference_document_links). |
| V65 | `V65__alarm_rules_for_one_asset.sql` | **An alarm rule for one asset, and whether an asset still follows the general rules** ([alarms.md](alarms.md) §2). `alarm_rules` gains the scope `ASSET_FIELDS` and a nullable `asset_id` (CASCADE), set exactly for that scope (`ck_alarm_rules_asset_scope`), with `uq_alarm_rules_id_asset` as the target of a composite key. `alarm_rule_asset_fields` lists an asset rule's parameters, one asset rule per pair (`uq_alarm_rule_asset_fields_asset_field`). `alarm_asset_settings.own_rules_only` says whether the asset's other parameters raise nothing. No row anywhere is exactly the V18 behaviour, so nothing existing changes meaning. |
| V66 | `V66__asset_history_ceiling_and_form_alarm_links.sql` | Two changes of the 2026-12-12 request in one version. (1) One `app_settings` row, `asset_card.history_max_rounds` (`10`, bounds 0–100, never below `asset_card.recent_rounds`): how far back the asset card's «سوابق بیشتر» may reach, counted from the asset's newest accepted round ([log-sheets.md](log-sheets.md) §3). (2) `alarm_events.form_submission_id` (FK SET NULL): the form filing whose reading an event is about, as `log_sheet_id` names the round — events written before V66 keep it null, because which filing each came from was never recorded. Partial indexes `idx_alarms_form_submission` and `idx_alarm_events_form_submission` for a filing's page, the form twin of V61. |
| V67 | `V67__form_readings_in_history_and_alarm_needs.sql` | Two changes of the 2026-12-13 request in one version. (1) **Form readings in an asset's history**: one partial index, `idx_form_parameter_readings_asset_history` (`asset_id`, `read_at DESC`, `form_submission_id DESC`) WHERE `active`, so the asset card, «سوابق بیشتر», the asset-parameter report and the asset history read an asset's accepted filings newest first by a bounded index scan — the form twin of V47's `idx_entries_accepted_history`. No column: a filing's samples already are `form_parameter_readings` (V40). (2) **A maintenance need raised from an alarm** ([roadmap §66](roadmap.md) phase 1): `asset_maintenance_needs.form_submission_id` and `form_definition_id` become nullable, `alarm_id` (FK RESTRICT) is added, `ck_maintenance_needs_one_source` keeps exactly one of filing and alarm, `ck_maintenance_needs_filing_has_form` keeps the filing and its form together, and `ux_maintenance_needs_alarm_type` allows one need per (alarm, type). One `app_settings` row, `maintenance.need_type_list` (blank = free text), and the permission `POST:/alarms/{id}/maintenance-need`, granted *derived from* `POST:/alarms/{id}/close`. See [Maintenance needs and asset condition (V58)](#maintenance-needs-and-asset-condition-v58). |
| V68 | `V68__integration_form_scope.sql` | **Form filings on the integration API** (roadmap §52 / §68). `api_keys.form_scope` `NONE` (default — every existing key) / `ALL` / `SELECTED` with `ck_api_keys_form_scope`; `api_key_forms (api_key_id, form_definition_id)`, both FKs `ON DELETE CASCADE`, with `idx_api_key_forms_form`; and `idx_form_submissions_submitted (submitted_at, id)` and `idx_form_submissions_form_submitted (form_definition_id, submitted_at, id)`, both partial `WHERE submitted_at IS NOT NULL`, for the list windowed on `submitted_at`. No permission: the scope is set through the existing `POST:/integration-keys/{id}/scope` ([security.md](security.md) §7). |
| V69 | `V69__integration_attachment_access.sql` | **Attachment files on the integration API.** `api_keys.attachment_access BOOLEAN NOT NULL DEFAULT FALSE` — whether the key may download files at the `contentPath` each attachment carries; false for every existing key. No index (read on the row authentication loads), no permission (set through `POST:/integration-keys/{id}/scope`). Also, without a migration, `api_key_usage.outcome` gains `THROTTLED` (429) ([security.md](security.md) §7, [integration-api.md](integration-api.md) §9). |
| V70 | `V70__alarm_rounds_and_webhook_attempts.sql` | Two changes of the 2026-12-13 request in one version. (1) `log_sheets.source_alarm_id` (FK `alarms`, `ON DELETE SET NULL`, never updated): the alarm a custom round was raised from with «صدور لاگ‌شیت برای این تجهیز» ([log-sheets.md](log-sheets.md), [alarms.md](alarms.md) §5c); NULL for every other round and for every round that existed before. Partial `idx_log_sheets_source_alarm (source_alarm_id, id) WHERE source_alarm_id IS NOT NULL` for the alarm page's list. (2) One `app_settings` row, `alarm.webhook.max_attempts`, seeded **empty** — empty means `app.alarm.webhook.max-attempts` (10), so the upgrade changes nothing until an administrator types a number (bounds 1–50) — and `idx_alarm_webhook_deliveries_state_id (state, id)` for the new «ارسال‌های وب‌هوک» list ([alarms.md](alarms.md) §7). No permission: the list and its file reuse `GET:/alarm-webhooks`, «ارسال دوبارهٔ همهٔ ناموفق‌ها» reuses `POST:/alarm-deliveries/{id}/retry` ([security.md](security.md) §4). |
| V71 | `V71__outbound_actions_to_other_systems.sql` | **«ارتباط با سامانه‌های دیگر» — a maintenance need's request to another system** (roadmap §66 phases 2, 2b and 3). `outbound_targets` (a registered system: URL behind the SSRF guard, a generated signing secret, a credential `NONE`/`API_KEY_HEADER`/`BEARER`/`BASIC` whose secret is AES-GCM under `APP_OUTBOUND_SECRETS_KEY`) with up to five `outbound_target_headers`; `outbound_actions` (the buttons an administrator names — «صدور درخواست کار», «درخواست کالا» — each with filters, up to five questions, a `STANDARD` or `MAPPED` body and how to read the answer, all JSON validated by one class; `subject` is `MAINTENANCE_NEED` only, a column so another subject can be added later); `need_action_requests` (one press: the body built at the press and sent verbatim on every attempt, its own outbox, `ux_need_action_requests_open` for one open request of an exclusive button per need). The need's event CHECK gains seven `ACTION_*` types; `unit_supervisors.is_primary` («سرپرست اصلی», at most one per unit); `api_keys.need_status_write`, the first thing an integration key may write. Four permissions, all derived ([security.md](security.md) §4). [§ Requests to other systems](#requests-to-other-systems-v71) below. |
| V72 | `V72__outbound_body_shape_both.sql` | **A button may send the standard envelope and mapped keys together** («استاندارد + نگاشت‌شده», 2026-12-14). Widens `ck_outbound_actions_body_shape` and `ck_outbound_requests_body_shape` to `STANDARD`, `MAPPED`, `BOTH`; nothing else. `BOTH` is the envelope at the top level, unchanged, with the mapped keys beside it — a row may not start with one of the envelope's keys. Every existing row stays valid. [§ Requests to other systems](#requests-to-other-systems-v71) below; receiver's view in [outbound-requests.md](outbound-requests.md) §3.2. |
| V73 | `V73__log_sheets_created_at_index.sql` | **An index on `log_sheets.created_at`** (2026-12-17). The dashboard, the compliance report and the overview's twelve-month trend (one query per month) window rounds by `created_at`, and nothing indexed it, so each read the whole table, snapshots included. Measured on five years at 40 rounds a day, 50 users at once: the dashboard 3.9 s → 0.9 s, the 30-day overview 23 s → 7.9 s ([performance.md](performance.md#4n-measured-five-years-at-40-rounds-and-80-filings-a-day-2026-12-17)). Nothing else. |
| V74 | `V74__form_approval_policy_and_verification.sql` | **A form's approval policy and looking an approved filing up by number** (2026-12-19, roadmap §60). `form_definitions.approval_policy` (`NONE`/`OPTIONAL`/`REQUIRED`, default `OPTIONAL` — every earlier form) and `verification_profile` (jsonb, only with `REQUIRED`: `ck_form_definitions_verification_requires_approval`). On `form_submissions`: the policy frozen at final submit, `verification_number` (as written) and `verification_key` (folded, unique per form for ever: `ux_form_submissions_verification_key`), the validity window in epoch ms with its CHECKs, and the partial `idx_form_submissions_awaiting_approval`. Two tables: `form_verification_checks`, the audit of every lookup (never the typed text), and `form_verification_uses`, «استفاده شد» recorded at server time, idempotent by (person, `client_action_id`). Two permissions derived from `GET:/api/forms`. Behaviour in [forms.md](forms.md#approval-policy-v74). |
| V75 | `V75__form_verification_stages.sql` | **Stages recorded after a lookup, with their own fields and photographs** (2026-12-19, roadmap §60). `form_verification_uses.stage_values` (the use's answers by field key) and `stage_fields` (a copy of the stage's fields then). `form_submissions.verification_closed_at` / `verification_closed_by_use_id` (→ the use, RESTRICT; `ck_form_submissions_verification_closed` keeps the two together), set by a closing stage. `CLOSED` added to `ck_form_verification_checks_verdict`. A third attachment owner: `attachments.verification_check_id` (the lookup a stage photograph was taken on, RESTRICT), `verification_use_id` (the use that claimed it, RESTRICT) and `verification_stage`; `ck_attachments_one_owner` becomes exactly one of log sheet, filing and lookup, `ck_attachments_verification_shape` keeps the three together, and two partial indexes serve a use's photographs and the sweep of unclaimed ones. The profile's `useActions` becomes `stages` (jsonb, no migration of rows: a V74 profile is read as stages without fields). Behaviour in [forms.md](forms.md#recording-a-use--a-stage-with-its-own-fields-v75). |
| V76 | `V76__form_filing_place_and_filer_approval.sql` | **Where a form is filed, and whether its filer may approve it** (2026-12-20, roadmap §60). Two booleans on `form_definitions`, both `NOT NULL DEFAULT TRUE`: `tablet_filing_allowed` («محل ثبت»: false = panel only; the mobile API refuses a **new** filing, a draft the server already holds still saves and submits) and `approval_by_filer_allowed` (true = whoever filed or last edited a `REQUIRED` filing may approve it, still as a supervisor of its unit; false = four eyes, V74's only behaviour). Read at the moment of filing and of approval, never frozen onto a filing. The one data change: every form that already has a `verification_profile` becomes panel-only, because a permit was never meant to be issued from a handheld; an administrator switches one back in the form's settings. Behaviour in [forms.md](forms.md#where-a-form-is-filed-and-who-approves-it-v76). |
| V77 | `V77__device_data_age_ceiling.sql` | **A hard age ceiling for data on the tablet, and what it deleted** (2026-12-22, roadmap §42 Option 2). Two `app_settings` rows, `device.max_data_age_enabled` (**`false`**) and `device.max_data_age_days` (`30`, 7–365), delivered on bootstrap inside `deviceRetention`; the table [`device_data_purges`](#device_data_purges), one row per piece of **undelivered** work a tablet removed; and two derived permissions, `POST:/api/sync/purges` (from `POST:/api/sync/backlog`) and `GET:/device-data-purges` (from `GET:/api-sessions`). Nothing changes on an existing installation until an administrator switches it on. Behaviour in [log-sheets.md](log-sheets.md#data-age-ceiling). |

| V78 | `V78__print_formats_and_sql_reports.sql` | **Print formats, and reports an administrator writes in SQL** (2026-12-23, roadmap §74, §75). Nine tables in two groups, [printing](#print-formats-v78) and [reporting](#sql-reports-v78), and three permissions: `GET:/custom-reports` (derived from `GET:/reports`), `GET:/report-builder` and `POST:/report-builder` (ADMIN). No existing table changes. Nothing appears in the panel until an administrator adds a format, or reports are switched on. |

| V79 | `V79__required_answers_accepted_submissions_and_excuses.sql` | **Three rules about how a round ends** (2026-12-24, roadmap §44, §47). `require_round_answers` on `log_sheet_templates` and frozen onto `log_sheets` (**false** everywhere: nothing changes until it is switched on). On `log_sheet_void_submissions`, `origin`, the three `accepted_*` columns and `displaced_round`, so a supervisor can make a kept submission the main one. [Four tables of excuses](#excuses-v79), the two columns that mirror the current excuse on the round, and `idx_log_sheets_expired_due`. Five permissions, each derived from one a role already holds ([security.md](security.md#round-endings-v79)). |
| V80 | `V80__silent_tablets_and_persian_asset_search.sql` | **Tablets that stopped contacting the server, and a Persian-aware asset search** (2026-12-24, PWA roadmap §9, issue R-32). [`tablet_watch_exclusions`](#silent-tablets-v80), the setting `device.silent_alert_hours` (24, 1–720), and two permissions granted to **ADMIN only**. On `asset_entries`, the stored generated column `search_text` and one trigram index over it, `idx_asset_entries_search_trgm`, in place of V56's index over active assets. On `api_sessions`, `idx_api_sessions_user_newest` and `idx_api_sessions_device_newest` replace the two single-column indexes they contain. Adding the column **rewrites `asset_entries`** ([deployment.md](deployment.md#v80-upgrade)). |
| V81 | `V81__device_clock_reports.sql` | **Work recorded while a tablet's clock was wrong** (2026-12-26, roadmap §72). [`device_clock_reports`](#clock-reports-v81), filled once from what V28 had already kept on rounds and void submissions, and one permission for **ADMIN only**. |
| V82 | `V82__sign_in_code.sql` | **A one-time code after the password** (2026-12-26, roadmap §73). `users.email` (unique without regard to case) and `users.otp_enabled`, which needs a phone number or an e-mail address; the one-row table [`otp_settings`](#otp-settings-v82); three permissions for **ADMIN only**. Off until it is switched on and a user is ticked. Codes are in no table. |
| V83 | `V83__tablet_history_and_documents.sql` | **An asset's history and the reference documents, closed on the tablet** (2026-12-27). Rows only, no table changes: two `app_settings` rows, `tablet.asset_history_enabled` and `tablet.documents_enabled` (both `true`), and the capabilities `CAP:TABLET_ASSET_HISTORY` and `CAP:TABLET_DOCUMENTS`, granted to every role that already read a round's bundle or the form catalogue ([security.md](security.md#tablet-visibility)). |
| V84 | `V84__repeated_alarm_event_and_main_supervisors.sql` | **A repeated breach is sent, and a unit has several main supervisors** (2026-12-29). `ck_alarm_webhook_endpoints_events` accepts `ALARM_REPEATED`; `ux_unit_supervisors_primary` is dropped, so `unit_supervisors.is_primary` may be true for several people of a unit. No row is changed ([alarms.md](alarms.md) §7). |
| V85 | `V85__form_removals_and_capture_quality.sql` | **Removed form drafts in the history feed, capture quality, and ids after a restore** (2026-12-31; issues R-66, R-67, R-72, roadmap §87). `form_submission_removals` and the trigger `trg_form_submission_removal`: a deleted filing takes the next position of its author's feed. Three `app_settings` rows, `capture.photo_quality`, `capture.video_quality` and `capture.audio_quality` (all `STANDARD`). Two functions: `database_life()`, a mark that changes when the database is restored, and `skip_ids_after_restore()`, which then moves every id counter 100,000 further. No existing row is changed. |

| V86 | `V86__record_delete_guard_and_sign_in_channels.sql` | **Records nothing deletes by accident, and what a sign-in asks, per door** (2026-12-31; roadmap §70, §77, §80). `refuse_record_delete()` and four triggers refuse a `DELETE` or `TRUNCATE` on `log_sheets` and `form_submissions`, a draft filing excepted ([below](#record-delete-guard)). `otp_settings.enabled` becomes `scope` (`NONE` / `PANEL` / `TABLET` / `BOTH`); what was on stays on for both. One `app_settings` row, `login.captcha_scope` (`NONE`), and the ADMIN permission `POST:/otp-settings/captcha`. No existing record is changed. |
| V87 | `V87__reading_decisions.sql` | **Which reading of an asset stands** (2026-12-31; roadmap §83). The table [`log_sheet_reading_decisions`](#reading-decisions-table), `log_sheet_entry_revisions.reading_created_at`, and the permission `POST:/log-sheets/{id}/entries/{entryId}/readings` for every role that may accept a kept submission. No existing row is changed. |
| V88 | `V88__reading_decision_permissions.sql` | **Each action on an asset's reading has its own permission** (2026-12-31). V87's single row becomes `GET:/log-sheets/{id}/entries/{entryId}/readings` with its grants; `…/take`, `…/restore` and `…/reject` go to the same roles, `…/correct` to ADMIN only. No table changes. |
| V89 | `V89__buttons_on_every_record.sql` | **Buttons to other systems on every record** (2026-12-31, roadmap §86). `outbound_actions` gains where a button is shown (`on_panel`, `on_tablet`), to whom (`all_roles`, the table `outbound_action_roles`), its form and the answers it sends; `need_action_requests` **is renamed `outbound_requests`** and takes any of five records; a filing's history gains `EXTERNAL_REQUEST`; eleven permissions, one per endpoint. Buttons and requests made before it keep their meaning: on the panel, on a need, for everybody who may press. |
| V90 | `V90__outbound_request_binding.sql` | **A request keeps what it was made with** (2027-01-02, issues R-74 to R-77). `outbound_requests` gains `destination`, `answer_mapping`, `answer_max_bytes` and `content_digest`; existing rows take the address of their system and the rules of their button on the day of the upgrade. One permission, `POST:/outbound-requests/{id}/readdress`, for every role that may configure the systems. |

| V91 | `V91__restore_jump_and_change_window.sql` | **Ids after a second restore, and the change window of the integration API** (2027-01-02, issues R-79, R-80). `skip_ids_after_restore()` adds the seconds since 2027-01-01 to its jump. `log_sheets` gains `reopened_at`, `reopened_from`, `files_changed_at` and the generated `changed_at`, two partial indexes, and a trigger on `attachments`. Rounds reopened before it have no `reopened_at`. The generated column rewrites `log_sheets` once, so the first start takes longer on a large database. |
| V92 | `V92__form_units_need_owners_and_round_keys.sql` | **Units on a form and owners of a need, and a key of its own for each round** (2027-01-02, [roadmap §89](roadmap.md#form-equipment-and-units), issues R-85, R-88 and the durable half of S-61). `skip_ids_after_restore()` also moves a counter nobody had used yet. `log_sheets.round_key`. `form_definitions.follow_up_unit_field`, `form_submissions.follow_up_unit_id` and `awaiting_asset`. The table `maintenance_need_units`, filled with one owner for each need that had a unit, and `asset_maintenance_needs.close_note_shared`. Seven permissions. `round_key` rewrites `log_sheets` once, so the first start takes longer on a large database. |

**The next new change is `V93__*.sql`.** Which of V4–V92 a given installation has actually run is `flyway_schema_history`'s answer, not this table's — check there before assuming one is still editable.

**V1 is a baseline.** Flyway records a checksum for every applied migration; editing an
applied file makes the checksum disagree with the database and the application refuses to
boot. Every schema change from now on is a **new** `V{n}__description.sql`.

`spring.jpa.hibernate.ddl-auto=validate` is set, so a successful boot is itself proof that
every entity matches the schema. A boot failure naming a column is almost always a migration
that was written but not applied, or an entity field with no matching column.

## Conventions used everywhere

- **`id BIGINT GENERATED BY DEFAULT AS IDENTITY`** — surrogate primary key. `BY DEFAULT`
  rather than `ALWAYS` so a data load can supply explicit ids.
- **Timestamps are `BIGINT`, epoch milliseconds, UTC.** Not `TIMESTAMP`. The mobile app
  works offline and sends times it recorded itself; an epoch integer crosses JSON, Dexie and
  JDBC without a timezone or a formatter getting a vote. Display-time conversion to the
  Jalali calendar happens in `DateUtils` / `persian-datetime-picker.js`, never in the database.
- **`ux_*` = unique index, `idx_*` = non-unique index, `uk_*` = unique *constraint*,
  `fk_*` = foreign key, `ck_*` = check constraint.**
- **`lower(col)` unique indexes.** Business codes are matched case-insensitively everywhere
  (`findByCodeIgnoreCase`), so uniqueness has to be case-insensitive too or `PUMP-01` and
  `pump-01` become two assets that every lookup treats as one.
- **`ON DELETE RESTRICT` is the default choice.** `CASCADE` appears only where the child row
  has no meaning without its parent (a log sheet's entries, an import job's errors). History
  and audit rows use RESTRICT so deleting a user cannot silently erase the record of what
  they did.
- **Enums are stored as `VARCHAR` with a `CHECK` constraint**, not as PostgreSQL enum types.
  Adding a value to a PG enum requires DDL and cannot be done in a transaction on older
  versions; a check constraint is a one-line migration. The Java side is a real `enum`.

---

# 1. Identity and access

## `users`

```sql
CREATE TABLE users (
    id             BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    username       VARCHAR(255) NOT NULL,
    password_hash  VARCHAR(255) NOT NULL,
    auth_type      VARCHAR(32)  NOT NULL DEFAULT 'LOCAL',
    full_name      VARCHAR(255),
    personnel_code VARCHAR(50)  NOT NULL,
    shift          VARCHAR(100),
    national_code  VARCHAR(15),
    phone_number   VARCHAR(15),
    nfc_tag_id     VARCHAR(50),
    org_unit       VARCHAR(150),                 -- V3
    org_position   VARCHAR(150),                 -- V3
    active         BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at     BIGINT,
    updated_at     BIGINT,
    CONSTRAINT uk_users_username UNIQUE (username),
    CONSTRAINT ck_users_auth_type CHECK (auth_type IN ('LOCAL','ACTIVE_DIRECTORY','HYBRID'))
);

CREATE UNIQUE INDEX ux_users_personnel_code_lower ON users (lower(personnel_code));
CREATE UNIQUE INDEX ux_users_nfc_tag_id_lower     ON users (lower(nfc_tag_id));
CREATE UNIQUE INDEX ux_users_national_code        ON users (national_code);
CREATE UNIQUE INDEX ux_users_phone_number         ON users (phone_number);
```

| Column | Meaning |
|---|---|
| `username` | Login name. For AD users this is the sAMAccountName. |
| `password_hash` | BCrypt. For `ACTIVE_DIRECTORY` users it holds an unusable placeholder — the password never lives here. |
| `auth_type` | `LOCAL` = check the hash. `ACTIVE_DIRECTORY` = bind against LDAP. `HYBRID` = try AD, fall back to the local hash (for the transition period, and so an AD outage does not lock the plant out). |
| `personnel_code` | The plant's own staff number. **Required and unique** — it is how operators are identified on paper, and reports group by it. |
| `shift` | Free text (e.g. "شیفت A"). Used for workforce reporting only; no logic depends on it. |
| `national_code`, `phone_number` | Optional; unique **when present** (a NULL never collides in a B-tree unique index). |
| `nfc_tag_id` | An operator badge, if the site uses them. Unique, case-insensitive. |
| `org_unit` | **V3.** Organizational unit from the org chart, free text, optional. |
| `org_position` | **V3.** Job title, free text, optional. |
| `active` | Soft delete. Users are never hard-deleted — every history table points at them with RESTRICT. |

**Why the `lower()` indexes:** logins and imports match case-insensitively. Without them
`A-1234` and `a-1234` would be two staff records that every lookup collapses into one.

**`org_unit` is not `operational_units`, and the resemblance is the hazard.** One is a label on
a person; the other is the structure that decides which log sheets that person can see, reached
through `unit_supervisors` / `unit_operators`. These two columns are deliberately free text with
no foreign key and no uniqueness: a whole department shares one unit and one title, and — more
importantly — a typo in an HR spreadsheet must not be able to change anybody's access scope.
Nothing in the application branches on either value; they exist for lists, exports and reports.

## `roles`, `permissions`, `role_permissions`, `user_roles`

```sql
CREATE TABLE roles (
    id          BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code        VARCHAR(255) NOT NULL,
    name        VARCHAR(255),
    description VARCHAR(255),
    system_role BOOLEAN NOT NULL DEFAULT FALSE,
    created_at  BIGINT,
    updated_at  BIGINT,
    CONSTRAINT uk_roles_code UNIQUE (code)
);

CREATE TABLE permissions (
    id            BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code          VARCHAR(255) NOT NULL,
    name          VARCHAR(255),
    category      VARCHAR(255),
    http_method   VARCHAR(10),
    endpoint_path VARCHAR(512),
    CONSTRAINT uk_permissions_code UNIQUE (code)
);

CREATE TABLE role_permissions (
    role_id       BIGINT NOT NULL REFERENCES roles(id)       ON DELETE RESTRICT,
    permission_id BIGINT NOT NULL REFERENCES permissions(id) ON DELETE RESTRICT,
    PRIMARY KEY (role_id, permission_id)
);
CREATE INDEX idx_role_permissions_permission_id ON role_permissions (permission_id);

CREATE TABLE user_roles (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    role_id BIGINT NOT NULL REFERENCES roles(id) ON DELETE RESTRICT,
    PRIMARY KEY (user_id, role_id)
);
CREATE INDEX idx_user_roles_user_id ON user_roles (user_id);
```

**`permissions.code` is the endpoint itself** — `GET:/reports`,
`POST:/asset-status-requests/{id}/decide`, including the literal `{id}` braces. That exact
string appears in `@PreAuthorize("hasAuthority('…')")` and in `sec:authorize` in the
templates. There is no separate mapping layer: the permission *is* the route. Adding an
endpoint means inserting a permission row in a migration, or nobody but a superuser can
reach it.

**Not every row is an endpoint.** Rows with `category = 'capability'` carry a `CAP:` code and
leave `http_method` / `endpoint_path` null. They answer "what may this person do" rather than
"which route may they call" — plant-wide sight, completing an unassigned sheet, reviewing a
fault report. They live in this table so that duplicating a role copies them along with
everything else, which is what makes roles copyable at all. See
[security.md](security.md#3-capabilities--access-that-is-not-about-an-endpoint).

`system_role = true` marks roles the application depends on; the UI refuses to delete them, and
`RoleService` additionally refuses to remove a system role's **capabilities** — otherwise an
administrator could untick `CAP:SCOPE_PLANT_WIDE` from `ADMIN` and lock everybody out of the
plant-wide view with no way back through the page that did it.

**The two extra indexes exist because both directions are queried.** The composite primary
key serves `role → permissions`; `idx_role_permissions_permission_id` serves "who can do
this?" on the permission admin screen. Same reasoning for `idx_user_roles_user_id`, which is
hit on **every request** to build the authenticated principal.

## `api_sessions`

```sql
CREATE TABLE api_sessions (
    backlog_reported_at bigint,
    undelivered_oldest_at bigint,
    undelivered_count integer,
    device_id bigint REFERENCES devices(id) ON DELETE RESTRICT,
    id            BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    jti           VARCHAR(64)  NOT NULL,
    user_id       BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    username      VARCHAR(255),
    device_label  VARCHAR(255),
    user_agent    VARCHAR(512),
    ip_address    VARCHAR(64),
    issued_at     BIGINT NOT NULL,
    expires_at    BIGINT NOT NULL,
    last_seen_at  BIGINT,
    revoked_at    BIGINT,
    revoked_by    BIGINT,
    revoke_reason VARCHAR(32),
    CONSTRAINT uk_api_sessions_jti UNIQUE (jti)
);

CREATE INDEX idx_api_sessions_user_newest ON api_sessions (user_id, id DESC);   -- V80, replaces (user_id)
CREATE INDEX idx_api_sessions_expires_at ON api_sessions (expires_at);

-- V3. Replaces V1's non-unique idx_api_sessions_active: same columns and predicate, so it still
-- serves the login lookup, plus the guarantee.
CREATE UNIQUE INDEX ux_api_sessions_one_active
    ON api_sessions (user_id) WHERE revoked_at IS NULL;
```

**`ux_api_sessions_one_active` is the one-device rule, enforced.** It used to live only in
`ApiSessionService.register()`, which read the user's live sessions, revoked them and inserted the
new one — a read-then-write with nothing holding the three steps together. Under READ COMMITTED
two concurrent logins both read "nothing active", neither seeing the other's uncommitted insert,
and both inserted; the index was not unique, so the database had no opinion. Reproduced: eight
simultaneous logins left **eight** live tokens for one operator.

Two things follow from the predicate, and both are load-bearing:

- **A partial index cannot consult the clock**, so an *expired but unrevoked* row is still in it.
  `ApiSessionService` therefore supersedes **every** unrevoked row, not only the unexpired ones
  that `findActiveByUserId` returns — otherwise an expired row would block the user's next login
  forever. Marking it superseded changes nothing observable: a session past its expiry already
  authenticates nothing.
- **The index alone would turn the race into a failed login**, because the loser's insert violates
  it. `register()` takes a transaction-scoped advisory lock per user first, so the loser waits,
  sees the winner's row, supersedes it and succeeds. Last login wins, which is what the rule
  promises. Covered by `ApiSessionConcurrencyIntegrationTest`, which runs the logins on real
  threads because a single-threaded test cannot fail here.

One row per issued mobile JWT. The token carries `jti`; this table is what makes a **stateless
token revocable** — an admin can sign a lost tablet out without waiting for expiry.

**V25 adds the tablet's backlog report** — three nullable columns written only by
`POST /api/sync/backlog`, onto the row of the session whose token made the call (`WHERE jti = ?
AND user_id = ?`, so a token can describe only its own row):

```sql
undelivered_count     INTEGER,   -- CHECK (undelivered_count IS NULL OR undelivered_count >= 0)
undelivered_oldest_at BIGINT,    -- device time; NULL when the count is 0
backlog_reported_at   BIGINT     -- server time of the last report
```

«Undelivered» means rounds on that tablet whose readings the server has received in **no form** —
neither applied nor kept as a void submission (the PWA's `services/sync/undelivered.ts` is the one
definition). NULL means the app never reported (older than V25), which «نشست‌های اپ موبایل» shows
as «گزارش نشده», never as zero. On the session rather than the device because a session exists
whether or not enrolment is on; `device_id` names the device when it is. The value is the
device's own word and drives nothing on the server.

**`device_id` (V13)** — the enrolled device the session was issued on, `REFERENCES devices(id) ON
DELETE RESTRICT`, partial index `idx_api_sessions_device_newest (device_id, id DESC)` on the non-null rows (V80). **NULL for every
session issued while device enrolment is off**, which is every row that existed before V13. Those
stay valid until they expire, because enrolment is enforced at login and never by cutting a
running session off. Revoking a device revokes the sessions that name it
(`revoke_reason = DEVICE_REVOKED`), and that is the whole of how a revocation takes effect: the
per-request check still asks only whether the `jti` has a live row.

`ON DELETE CASCADE` here (unlike everywhere else) because a session has no meaning or
audit value once its user is gone; the audit trail records the login separately.

**`ux_api_sessions_one_active` is partial.** The common query is "live sessions for this
user", and revoked rows accumulate forever. A partial index stays small no matter how much
history builds up — and here the same predicate is what carries the uniqueness, so one index
does both jobs.

`device_label`, `user_agent`, `ip_address` exist so the admin session list is legible —
"which of these five tablets am I about to sign out?"

---

# 2. Organisational structure


## `devices` (V13)

```sql
CREATE TABLE devices (
    id                   BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    public_key           TEXT         NOT NULL,   -- ECDSA P-256, SPKI DER, base64
    key_fingerprint      VARCHAR(64)  NOT NULL,   -- SHA-256 of the SPKI DER, hex — UNIQUE
    label                VARCHAR(255),            -- what the operator typed, for the approver
    user_agent           VARCHAR(512),
    request_ip           VARCHAR(64),
    status               VARCHAR(16)  NOT NULL,   -- PENDING | APPROVED | REVOKED
    requested_at         BIGINT       NOT NULL,
    request_expires_at   BIGINT       NOT NULL,
    code_hash            VARCHAR(64),             -- SHA-256 of the one-time code; never the code
    code_issued_at       BIGINT,
    code_expires_at      BIGINT,
    code_issued_by       BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    code_failed_attempts INTEGER      NOT NULL DEFAULT 0,
    approved_at          BIGINT,
    approved_by          BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    revoked_at           BIGINT,
    revoked_by           BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    revoke_reason        VARCHAR(16),             -- ADMIN | REJECTED
    last_seen_at         BIGINT,
    wipe_requested_at    BIGINT,                  -- V28: an order to wipe the tablet; its identity
    wipe_requested_by    BIGINT REFERENCES users(id) ON DELETE RESTRICT,   -- V28
    wipe_signalled_at    BIGINT,                  -- V28: first handed to the tablet
    wipe_confirmed_at    BIGINT                   -- V28: the tablet's signed confirmation arrived
);
-- V28
--   ck_devices_wipe_only_when_revoked     wipe_requested_at IS NULL OR status = 'REVOKED'
--   ck_devices_wipe_attributed            (wipe_requested_at IS NULL) = (wipe_requested_by IS NULL)
--   ck_devices_wipe_signal_needs_order    wipe_signalled_at IS NULL OR wipe_requested_at IS NOT NULL
--   ck_devices_wipe_confirm_needs_order   wipe_confirmed_at IS NULL OR wipe_requested_at IS NOT NULL
```

One row per physical handheld. **It belongs to no user**: a tablet is shared between shifts by
design, so what is trusted is the device, and who is using it is still decided by the password at
every login. The two lifetimes are separate — a session expiring or being revoked never touches
this row; revoking this row ends every session issued on it.

**Never deleted.** A device that must stop is `REVOKED`, so who approved it and who withdrew it
stays on record. There is no way back from `REVOKED`: a device to be trusted again makes a new key
and a new request.

**Why the code lives on the row.** A one-time code exists only for one pending request — it is
accepted only alongside a signature by *that request's* key. A separate codes table would allow a
code with no request, which is the shape the design refuses. The CHECKs state what a status
implies: an `APPROVED` row has `approved_at`; a `REVOKED` row has `revoked_at` and a reason; and
`ck_devices_code_only_when_pending` forbids a code on anything but a pending row.

**`code_hash` is masked in the audit trail** (`AuditEntitySupport.MASKED_FIELDS`). An eight-digit
code's SHA-256 falls to an exhaustive search in seconds, so the hash is as good as the code to
anyone reading the trail; `code_issued_by` and `code_issued_at` record everything worth keeping.

The three user columns are `ON DELETE RESTRICT`, like every authorship column, and the user-delete
guard (`UserRepository.isReferencedAnywhere`) names all three — `UserDeleteReferenceIntegrityTest`
fails if it ever stops doing so.

Indexes: `uk_devices_key_fingerprint` (one row per key), `idx_devices_status_requested` (the panel's
lists), and `idx_devices_pending_ip`, partial on `status = 'PENDING'`, for the per-address cap on
pending requests.

**The wipe order (V28) — four columns, three states.** An administrator who revokes a device may also
order the tablet to delete everything the app holds on it ([security.md §3c](security.md#3c-device-enrolment--which-handheld-may-use-the-mobile-app),
«Wipe on revoke»). `wipe_requested_at` is the order's **identity** as well as its time: the tablet
signs this exact value back in its confirmation (`DeviceKeys.wipeMessage(deviceId, wipeOrderedAt)`),
so a confirmation can never be credited to another order — an order withdrawn and given again has a
new timestamp. `wipe_signalled_at` is the first time the server handed the order to the tablet, in
the answer to `/api/auth/challenge`; it keeps the *first* delivery (`COALESCE`) and from then on the
order cannot be withdrawn. `wipe_confirmed_at` is the tablet's signed «my data is gone».

The delivery is one conditional `UPDATE … SET wipe_signalled_at = COALESCE(wipe_signalled_at, :now)
WHERE id = :id AND status = 'REVOKED' AND wipe_requested_at = :orderedAt`, and the order is told to
the tablet **only if that updated a row**; a withdrawal holds the row `FOR UPDATE` and refuses once
`wipe_signalled_at` is set. PostgreSQL re-checks the `WHERE` on the row version it updates, so a
withdrawal and a delivery racing each other cannot both succeed: either the tablet is never told, or
the withdrawal is refused. Native, so a delivery writes no audit row of its own — the order itself
(who, when) is audited where it was given.

`wipe_requested_by` is `RESTRICT` like every authorship column, and `UserRepository.isReferencedAnywhere`
names it — the device row is never deleted, so the attribution must outlive the person.

## `mobile_inventory_items`, `mobile_inventory_enrolments`, `mobile_inventory_events` (V53)

The physical tablet, apart from the enrolment credential in `devices`. A row here is the item an
administrator handed to a unit. `devices` is still the key a handheld proved it holds. Registering
an item does not approve it for the mobile app, and linking the two does not revoke or wipe the
credential. Rows are retired, never deleted, so an inventory tag is not reused.

```sql
CREATE TABLE mobile_inventory_items (
    id                   BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    tag                  VARCHAR(64)  NOT NULL,
    display_name         VARCHAR(120),
    device_class         VARCHAR(16)  NOT NULL,   -- TABLET | PHONE
    manufacturer         VARCHAR(80),
    model                VARCHAR(80),
    serial_number        VARCHAR(80),
    has_sim              BOOLEAN      NOT NULL DEFAULT FALSE,
    sim_serial           VARCHAR(22),
    imei_1               VARCHAR(15),
    imei_2               VARCHAR(15),
    installation_channel VARCHAR(8),              -- NULL | PWA | APK, entered by hand
    installed_version    VARCHAR(64),             -- required exactly when the channel is APK
    operational_unit_id  BIGINT REFERENCES operational_units(id) ON DELETE RESTRICT,
    custodian_user_id    BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    lifecycle            VARCHAR(16)  NOT NULL,   -- SPARE | IN_SERVICE | REPAIR | RETIRED
    notes                VARCHAR(500),
    row_version          INTEGER      NOT NULL DEFAULT 0,
    created_at           BIGINT       NOT NULL,
    updated_at           BIGINT       NOT NULL,
    created_by_user_id   BIGINT       NOT NULL REFERENCES users(id) ON DELETE RESTRICT
);
```

`IN_SERVICE` requires a unit. A SIM requires a serial of 18–22 digits and a first IMEI of 15 digits;
the second IMEI is optional and must differ. Those digits are stored as ASCII. With no SIM, all three
are null. A version is stored only for `APK`. Tag, serial and each IMEI column are unique (tag and
serial case-insensitively; serial and IMEIs only when present). The same IMEI in the other column of
another row is refused in the service, because one unique index cannot cover both columns.

`row_version` is checked by the service on an edit and on a link that actually changes. It is an
ordinary integer, not a JPA `@Version`. An edit locks the row `FOR UPDATE`.

```sql
CREATE TABLE mobile_inventory_enrolments (
    id                  BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    inventory_id        BIGINT NOT NULL REFERENCES mobile_inventory_items(id) ON DELETE RESTRICT,
    device_id           BIGINT NOT NULL REFERENCES devices(id) ON DELETE RESTRICT,
    linked_at           BIGINT NOT NULL,
    unlinked_at         BIGINT,
    linked_by_user_id   BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    unlinked_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT
);
```

One open enrolment per item and per device (`unlinked_at IS NULL`). Ending one sets `unlinked_at`;
the row stays, so a later link does not erase which credential used to belong to the hardware.
Revoking or wiping that credential does not close the row.

```sql
CREATE TABLE mobile_inventory_events (
    id                  BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    inventory_id        BIGINT NOT NULL REFERENCES mobile_inventory_items(id) ON DELETE RESTRICT,
    event_type          VARCHAR(32) NOT NULL,
    occurred_at         BIGINT NOT NULL,
    actor_user_id       BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    enrolment_id        BIGINT REFERENCES mobile_inventory_enrolments(id) ON DELETE RESTRICT,
    device_id           BIGINT,
    unit_before_id      BIGINT,
    unit_before_name    VARCHAR(255),
    unit_after_id       BIGINT,
    unit_after_name     VARCHAR(255),
    custodian_before_id BIGINT,
    custodian_after_id  BIGINT,
    lifecycle_before    VARCHAR(16),
    lifecycle_after     VARCHAR(16)
);
```

`CREATED`, `SPECS_CHANGED`, `TRANSFERRED`, `CUSTODIAN_CHANGED`, `LIFECYCLE_CHANGED`, `LINKED`,
`UNLINKED`. A transfer stores the unit's name as it was at that moment. The timeline index is
`(inventory_id, occurred_at DESC, id DESC)`. The panel shows the latest 50. Events do not store SIM
or IMEI text.

Every user foreign key is `ON DELETE RESTRICT`, and `UserRepository.isReferencedAnywhere` names each
of them. A unit that still has a tablet cannot be deleted.

<a id="silent-tablets-v80"></a>
## `tablet_watch_exclusions` (V80)

```sql
CREATE TABLE tablet_watch_exclusions (
    id                  BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    device_id           BIGINT REFERENCES devices(id) ON DELETE RESTRICT,
    session_id          BIGINT REFERENCES api_sessions(id) ON DELETE CASCADE,
    note                VARCHAR(255),
    excluded_at         BIGINT NOT NULL,
    excluded_by_user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    ended_at            BIGINT,          -- NULL while the tablet is not operational
    ended_by_user_id    BIGINT REFERENCES users(id) ON DELETE RESTRICT
);
```

«This tablet is not operational, do not warn about it», for `/silent-tablets`. Exactly one of `device_id` and
`session_id` is set: an enrolled tablet is its `devices` row; without enrolment nothing names a tablet except the
last session of its user, and a new sign-in is a new session, so that mark ends by itself. At most one open row per
device and per session (two partial unique indexes). A row is ended, never deleted. A mark changes the warning and
nothing else: the tablet goes on working.

**Silence itself is stored nowhere.** `SilentTabletQuery` reads it from `devices`, `api_sessions`, the tablet
register and `log_sheets` when the page or the dashboard opens; what counts as silent is in
[reports.md](reports.md#silent-tablets).

<a id="clock-reports-v81"></a>
## `device_clock_reports` (V81)

One row per round completion or final form submit whose time was not simply the tablet's own clock; the full DDL is in the
appendix. Exactly one of `log_sheet_id` and `form_submission_id` is set, and the row goes with it.

| `issue` | Meaning | `stored_at` is |
|---|---|---|
| `BEHIND_SERVER` | offline, the tablet showed a time before its last contact with the server; `behind_ms` says how much | that last contact: **not the true time** |
| `FUTURE_REPLACED` | the reported time (`reported_at`) lay in the server's future | the receipt time |
| `CORRECTED` | the clock was wrong by five minutes or more and the app corrected it (`offset_ms`) | right |

`behind_ms` and `offset_ms` are the tablet's own account. `device_id` and `device_label` come from the sender's session, never
from the request body. `kept_for_review` marks a submission the round did not take. **No row changes a stored time, refuses
work or feeds a report**; it is written in the transaction that stores the work, so a retry adds none. Rows from before V81 have
no device, and `BEHIND_SERVER` is unknown for them. Read at [`/clock-reports`](reports.md#clock-reports).

<a id="otp-settings-v82"></a>
## `otp_settings` (V82)

One row (`id = 1`): where the code is asked (`scope`: `NONE`, `PANEL`, `TABLET` or `BOTH`; a yes/no `enabled` before V86), the address, the header name, the header value encrypted with
`APP_OUTBOUND_SECRETS_KEY` (`header_value_enc`) and the text of the message. A CHECK refuses any scope but `NONE` while one of them is
missing. What it does is in [sign-in-code.md](sign-in-code.md). **The codes themselves are in memory and in no table.**

## `device_auth_challenges` (V13)

```sql
CREATE TABLE device_auth_challenges (
    nonce      VARCHAR(64) PRIMARY KEY,
    device_id  BIGINT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    created_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL
);
```

Single-use login nonces, two minutes each, at most five outstanding per device. **A server nonce
rather than a signed timestamp because of the device clock**: a timestamp window would refuse
every login from a tablet whose clock is wrong, which the PWA's roadmap records as a real
condition here. Consumed by one `DELETE … WHERE nonce = ? AND device_id = ? AND expires_at > now`,
so the check and the consumption cannot be separated by a second login presenting the same
nonce. Expired rows are deleted on each issue, so no job is needed. Written and consumed only by
native queries, deliberately: through an entity, the repository audit aspect would put two rows in
`audit_log` per login for a value that is worthless a minute later. `CASCADE` is right here and
nowhere else in V13 — a challenge records nobody's work.

## `operational_units`

```sql
CREATE TABLE operational_units (
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code       VARCHAR(255) NOT NULL,
    name       VARCHAR(255),
    parent_id  BIGINT REFERENCES operational_units(id) ON DELETE RESTRICT,
    created_at BIGINT,
    updated_at BIGINT
);

CREATE UNIQUE INDEX ux_operational_units_code_lower ON operational_units (lower(code));
CREATE INDEX idx_operational_units_parent_id  ON operational_units (parent_id);
CREATE INDEX idx_operational_units_updated_at ON operational_units (updated_at);
```

The **org chart**, self-referencing to any depth. This is the axis all access control turns
on. `parent_id` cycles are prevented in the service layer (`OperationalUnitService`), not by
the database — PostgreSQL cannot express "no cycles" as a constraint.

`idx_*_updated_at` appears on every table the mobile bootstrap syncs: the PWA asks for
"everything changed since T" and this index is what keeps that cheap.

## `unit_supervisors`, `unit_operators`

```sql
CREATE TABLE unit_supervisors (
    unit_id BIGINT NOT NULL REFERENCES operational_units(id) ON DELETE RESTRICT,
    user_id BIGINT NOT NULL REFERENCES users(id)             ON DELETE RESTRICT,
    PRIMARY KEY (unit_id, user_id)
);
CREATE INDEX idx_unit_supervisors_user_id ON unit_supervisors (user_id);

CREATE TABLE unit_operators (
    unit_id BIGINT NOT NULL REFERENCES operational_units(id) ON DELETE RESTRICT,
    user_id BIGINT NOT NULL REFERENCES users(id)             ON DELETE RESTRICT,
    PRIMARY KEY (unit_id, user_id)
);
CREATE INDEX idx_unit_operators_user_id ON unit_operators (user_id);
```

Two tables, not one with a `kind` column, because **the two roles resolve scope differently**:

- **A supervisor inherits downward.** Supervising unit X means seeing X and every unit
  beneath it — that is what supervising means.
- **An operator does not.** Being an operator of X means X only. Otherwise attaching an
  operator to a high-level unit would silently hand them the whole plant.

That asymmetry is implemented in `AssetUnitScopeSql` as a recursive CTE for supervisors and a
flat match for operators. See [hierarchy.md](hierarchy.md).

`idx_*_user_id` serves the hot direction: "which units does the person making this request
belong to?", resolved on nearly every scoped query.

**`unit_supervisors.is_primary`** (V71) marks «سرپرست اصلی». Since V84 a unit may have several (the
unique index `ux_unit_supervisors_primary` is gone). An alarm's webhook names every one of them
whatever the shift ([alarms.md](alarms.md) «Which supervisors are named»), and a request to another
system puts them first: when it sends only one, that is the main supervisor with the lowest personnel
code, or the lowest code of all when nobody is marked (`UnitSupervisorResolver`). Chosen in the unit's
dialog, in a list of its own beside «سرپرستان»: the two lists are added together, and whoever is in
neither is not a supervisor. An edit that does not post the list keeps the stored marks. It changes no
access: a main supervisor sees exactly what any supervisor of the unit sees.

---

# 3. Physical hierarchy

Five levels: **Location → Plant System → Main Function → Sub Function → Asset.**
Each level except Location may also self-nest. See [hierarchy.md](hierarchy.md) for how the
levels combine and what happens on update; this section is just the storage.

## `locations`

```sql
CREATE TABLE locations (
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code       VARCHAR(255) NOT NULL,
    name       VARCHAR(255),
    name_fa    VARCHAR(255),
    parent_id  BIGINT REFERENCES locations(id) ON DELETE RESTRICT,
    status     VARCHAR(30),
    created_at BIGINT,
    updated_at BIGINT
);

CREATE UNIQUE INDEX ux_locations_code_lower ON locations (lower(code));
CREATE INDEX idx_locations_parent_id  ON locations (parent_id);
CREATE INDEX idx_locations_updated_at ON locations (updated_at);
```

`name` is the engineering name (usually English, from the P&ID); `name_fa` is the optional
Persian title shown in the UI. Both are kept because the drawings say one thing and the
operators say another, and reconciling them by hand loses the link to the drawing.

`status` is free text (`IN_SERVICE`, `OFF`, …) with no check constraint — sites label
equipment states differently and this must not need a migration to accommodate a new word.

## `location_units`

```sql
CREATE TABLE location_units (
    location_id BIGINT NOT NULL REFERENCES locations(id)         ON DELETE CASCADE,
    unit_id     BIGINT NOT NULL REFERENCES operational_units(id) ON DELETE RESTRICT,
    PRIMARY KEY (location_id, unit_id)
);
CREATE INDEX idx_location_units_unit_id ON location_units (unit_id);
```

**The join between the physical plant and the org chart, and the single most important table
for access control.** A location can belong to several operational units — a shared utilities
area is genuinely the responsibility of more than one team, and forcing a single owner meant
somebody had to be wrong.

`CASCADE` on the location side: the links are part of the location's own definition. RESTRICT
on the unit side: deleting a unit that still owns locations must fail loudly.

`idx_location_units_unit_id` drives the whole scoping direction — "which locations does this
unit own?" — which then walks down to assets.

## `plant_systems`, `main_functions`, `sub_functions`

```sql
CREATE TABLE plant_systems (
    id          BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code        VARCHAR(255) NOT NULL,
    name        VARCHAR(255) NOT NULL,
    name_fa     VARCHAR(255),
    parent_id   BIGINT REFERENCES plant_systems(id) ON DELETE RESTRICT,
    location_id BIGINT REFERENCES locations(id)     ON DELETE RESTRICT,
    status      VARCHAR(30),
    created_at  BIGINT,
    updated_at  BIGINT
);
CREATE UNIQUE INDEX ux_plant_systems_code_lower ON plant_systems (lower(code));
CREATE INDEX idx_plant_systems_location_id ON plant_systems (location_id);
CREATE INDEX idx_plant_systems_parent_id   ON plant_systems (parent_id);
CREATE INDEX idx_plant_systems_updated_at  ON plant_systems (updated_at);

CREATE TABLE main_functions (
    id          BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code        VARCHAR(255) NOT NULL,
    name        VARCHAR(255) NOT NULL,
    name_fa     VARCHAR(255),
    parent_id   BIGINT REFERENCES main_functions(id) ON DELETE RESTRICT,
    system_id   BIGINT REFERENCES plant_systems(id)  ON DELETE RESTRICT,
    location_id BIGINT REFERENCES locations(id)      ON DELETE RESTRICT,
    status      VARCHAR(30),
    created_at  BIGINT,
    updated_at  BIGINT
);
CREATE UNIQUE INDEX ux_main_functions_code_lower ON main_functions (lower(code));
CREATE INDEX idx_main_functions_location_id ON main_functions (location_id);
CREATE INDEX idx_main_functions_parent_id   ON main_functions (parent_id);
CREATE INDEX idx_main_functions_system_id   ON main_functions (system_id);
CREATE INDEX idx_main_functions_updated_at  ON main_functions (updated_at);

CREATE TABLE sub_functions (
    id               BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code             VARCHAR(255) NOT NULL,
    name             VARCHAR(255),
    name_fa          VARCHAR(255),
    tag              VARCHAR(255) NOT NULL,
    parent_id        BIGINT REFERENCES sub_functions(id)  ON DELETE RESTRICT,
    main_function_id BIGINT REFERENCES main_functions(id) ON DELETE RESTRICT,
    system_id        BIGINT REFERENCES plant_systems(id)  ON DELETE RESTRICT,
    location_id      BIGINT REFERENCES locations(id)      ON DELETE RESTRICT,
    status           VARCHAR(30),
    created_at       BIGINT,
    updated_at       BIGINT
);
CREATE UNIQUE INDEX ux_sub_functions_code_lower ON sub_functions (lower(code));
CREATE UNIQUE INDEX ux_sub_functions_tag_lower  ON sub_functions (lower(tag));
CREATE INDEX idx_sub_functions_location_id      ON sub_functions (location_id);
CREATE INDEX idx_sub_functions_main_function_id ON sub_functions (main_function_id);
CREATE INDEX idx_sub_functions_parent_id        ON sub_functions (parent_id);
CREATE INDEX idx_sub_functions_system_id        ON sub_functions (system_id);
CREATE INDEX idx_sub_functions_updated_at       ON sub_functions (updated_at);
```

**Each level carries every ancestor id, not just its immediate parent.** `sub_functions` has
`location_id`, `system_id` *and* `main_function_id`. This is deliberate denormalisation: the
alternative is a four-way join or a recursive CTE on every scoped asset query, on the hottest
path in the application. The service layer keeps them consistent — see
[hierarchy.md](hierarchy.md), which is required reading before you change a parent.

**`sub_functions.tag` is the NFC identity.** It is what the physical chip contains, unique and
case-insensitive across the whole plant. An asset inherits its parent sub-function's tag when
no explicit tag is given, which is how a chip survives an asset being replaced: the chip is
bolted to the *position*, not to the pump.

---

# 4. Assets

## `asset_classes` and `field_definitions`

```sql
CREATE TABLE asset_classes (
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    name       VARCHAR(255) NOT NULL,
    parent_id  BIGINT REFERENCES asset_classes(id) ON DELETE RESTRICT,   -- V5
    created_at BIGINT,
    updated_at BIGINT
);
CREATE UNIQUE INDEX ux_asset_classes_name_lower ON asset_classes (lower(name));
CREATE INDEX idx_asset_classes_updated_at ON asset_classes (updated_at);
CREATE INDEX idx_asset_classes_parent_id ON asset_classes (parent_id) WHERE parent_id IS NOT NULL;

-- Nesting is capped at ONE level, and it is capped in the database because the application is
-- not the only writer — the Excel import is another. A CHECK cannot express it (it may not read
-- other rows), so it is a trigger.
CREATE TRIGGER trg_asset_classes_single_level
    BEFORE INSERT OR UPDATE OF parent_id, id ON asset_classes
    FOR EACH ROW EXECUTE FUNCTION asset_classes_enforce_single_level();

CREATE TABLE field_definitions (
    binding_id UUID NOT NULL DEFAULT gen_random_uuid(),
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    class_id   BIGINT NOT NULL REFERENCES asset_classes(id) ON DELETE RESTRICT,
    field_key  VARCHAR(255) NOT NULL,
    label      VARCHAR(255),
    data_type  VARCHAR(255),
    unit       VARCHAR(255),
    help_text  VARCHAR(500),
    required   BOOLEAN NOT NULL,
    validation JSONB,
    sort_order INTEGER,
    version    INTEGER,
    deleted    BOOLEAN NOT NULL,
    synced     BOOLEAN NOT NULL,
    created_at BIGINT,
    updated_at BIGINT
);
CREATE UNIQUE INDEX ux_field_definitions_class_key_lower
    ON field_definitions (class_id, lower(field_key));
CREATE INDEX idx_field_definitions_class_id  ON field_definitions (class_id);
CREATE INDEX idx_field_definitions_updated_at ON field_definitions (updated_at);
```

`help_text` (V54) is an optional plain-text hint shown beside the control. It is trimmed, at most
500 Unicode code points, and NULL when the editor leaves it blank. A published snapshot omits
the property when it is null, so a definition that never had a hint keeps the fingerprint it had
before V54. Line-group columns keep the same text inside `validation.columns[].helpText` and
omit that key when it is blank. An asset may replace or clear that sentence in
`field_overrides.helpText` without leaving `RANGES_ONLY`. A posted sentence that still equals the
class is not stored. The frozen `field_overrides_snapshot` carries `helpText` only when this
asset's sentence differs, including an explicit null when the class has one and the asset cleared
it. The hint is not stored in `form_data`, not counted for completeness, and not part of an
answer export. `form_fields` has the same column.

A **class** is a kind of equipment ("centrifugal pump"); its **field definitions** are the
readings that kind of equipment produces. This is the form schema, and it is data, not code —
an engineer adds a field through the admin panel without a deployment.

`data_type` values, in the order the editor offers them: `number`, `text`, `select`,
`multiselect`, `checkbox`, `textarea`, `image`, `audio`, `video`, `location`. The one list is
`FieldDataTypes` — both dropdowns in the field editor are built from it, and writes are checked
against it.

> Earlier revisions of this file listed `boolean` and `date`, which the editor has never offered
> and no fill control renders; they fall through to a plain text input. A row that somehow holds
> one is **kept**: the edit dropdown appends the field's own type when it is not a standard one,
> and the write check accepts a type that equals what the field already had. So a legacy field
> stays editable, but nothing can newly introduce such a type. The PWA's `FieldDataType` union
> must carry the same ten values; `FieldDataTypesTest` reads it across the two repositories and
> fails on drift.
>
> That guard exists because the drift was not theoretical. The editor's create and edit modals
> each carried their own hardcoded list, and the edit one was missing the four media/location
> types — so reopening an `image` field found no matching option, the browser selected the first
> (`number`), and saving retyped the field. Readings already stored against it are attachment
> references, which a numeric field can neither validate nor render.

`validation` (JSONB) holds the warning/danger bands, select options, min/max, and so on. See
[log-sheets.md](log-sheets.md#4-validation-and-severity) for how those bands are evaluated and
where the resulting severity is stored.

**A choice field's thresholds are options, not a range.** Beside `options`, a `select` or
`multiselect` may carry `warningOptions` and `dangerOptions` — the choices that *are* the alert:

```json
{ "options": ["OF", "ON", "Idle"], "warningOptions": ["Idle"], "dangerOptions": ["OF"] }
```

> **The polarity is the opposite of `warning`/`danger`.** A numeric `warning` is a range a
> reading must stay *inside*; these are the values that raise the alert when chosen. Reading one
> as the other inverts every alert on the plant, which is why they are named for the severity
> rather than for the range.

Three properties are worth knowing, each of them load-bearing:

- **Two additive keys, not objects inside `options`.** The vocabulary is a list of plain strings
  in every stored row, in every frozen sheet snapshot, and on every tablet already in service —
  and the submit-time allow-list compares against those strings. Promoting it to
  `[{value, severity}]` would break `FormDataValidationSupport.selectOptions`, the fill
  fragment, the Excel export and every older PWA build at once. Two new keys leave all of it
  untouched: a client that does not know them paints nothing and still stores correct data.
- **Severities are narrowed to the vocabulary on every save**, and `DANGER` wins an option
  claimed by both lists. An option the administrator deleted cannot leave behind a rule nothing
  can match.
- **They are threaded through `FieldValidationSupport.build(...)`.** That method *rebuilds*
  `validation` from scratch on every field save, so a key it does not write disappears at the
  next edit of that field — see AGENTS.md on `allowNegative`. Adding anything to this column
  means adding it to that signature, and
  `FieldOptionSeverityEndpointIntegrationTest.anUnrelatedEditKeepsTheSeverities` is what fails
  if the next person forgets.

Both keys also travel in a per-asset override (`asset_entries.field_overrides` and the frozen
`log_sheets.field_overrides_snapshot`) under **`RANGES_ONLY` as well as `FULL`**: which choices
mean trouble on one machine is a threshold, not structure, so the class keeps owning the
vocabulary itself. An explicit empty list there means "this machine marks nothing", which is a
decision and not the same as inheriting.

### `conditions` — **when** those thresholds apply

A `number`, `select` or `multiselect` field may carry a `conditions` list: thresholds that are
judged only while **another answer on the same entry** says so.

```json
{
  "danger": { "min": 4.5, "max": 34.8 },
  "conditions": [
    { "when": { "field": "status", "op": "in", "values": ["روشن"] } }
  ]
}
```

**Why a key and not a band.** «Warn me when the pump is running and drawing no current» cannot be
written as a lower bound. The obvious attempt — a danger minimum of zero — does nothing at all,
because the interval is **closed** and `0 < 0` is false; and with a real threshold it fires on
every legitimately stopped machine, which is the nuisance alarm [alarms.md](alarms.md) exists to
avoid. The equipment's state lives in a different field of the same `form_data`, so the rule is
cross-field by nature. ISA-18.2 / IEC 62682 call the result **suppressed by design**.

`when` is a closed set of operators (`FieldGateOperators`), never an expression: `in` / `notIn`
take `values`, `gt` / `gte` / `lt` / `lte` take `value`, and `answered` / `notAnswered` take
neither. A fixed vocabulary validated on write is a configuration value; a parsed string would be
a scripting engine in a jsonb column.

The evaluation order is the whole of the semantics, and it is in
`FieldValidationSupport.KEY_CONDITIONS`:

| Stored shape | Verdict |
|---|---|
| no `conditions` key, or one that is not a list of objects | judged **exactly** as before this key existed — which is every field in service today |
| the first condition whose `when` holds | judged by **that** condition's thresholds; a condition that declares none of the four threshold keys uses the field's own bands, which is what the editor's single gate writes |
| no condition holds | `OK`, suppressed. The value is still **stored, synced, exported and trended** — only the judgement is withheld |

> **A condition is a complete statement about a state; an asset override is a layer.** That is
> why a threshold key a *condition* omits means «no such band in this state», while one an
> *override* omits means «keep the class's». The two look alike and must not be made consistent:
> a state the administrator described as «danger only» has no warning band, and inheriting one
> meant for the other state would alert on readings that state calls normal.

The key travels in a per-asset override in **both modes**, under the same rule as the option
severities: one machine of a fleet may be the one whose current is only meaningful while it runs,
and gating it must not require detaching the asset to `FULL`. A list there **replaces** the
class's whole list — it is an ordered first-match statement, and merging two would produce an
order nobody wrote — and an explicit `null` means «this machine has no condition», which drops
the class's gate rather than inheriting it. `AssetFieldResolver.prunedBandOverrides` carries it
into `field_overrides_snapshot`, so the device, the stored severity and the alarm evaluation all
read the same rule.

A **sheet-level question** (`log_sheet_fields`) cannot carry a gated band: it belongs to the round, not to
an asset, so there is no per-asset `form_data` to gate on. `FieldValidationSupport.build`'s
ten-argument overload is the one those two editors call, and it writes no gate.

### `dependsOn` — a field that waits for another answer (roadmap §84, no migration)

`validation.dependsOn` on a class field, an asset's own field, a form field or a round's question:

```json
{ "dependsOn": { "v": 1, "effect": "SHOW", "match": "ALL",
                 "when": [ { "field": "temp", "op": "severity", "values": ["WARNING", "DANGER"] } ] } }
```

| Key | Values |
|---|---|
| `effect` | `SHOW` (absent from the page until it holds), `ENABLE` (seen, locked, with the reason) or `REQUIRE` (optional until it holds) |
| `match` | `ALL` or `ANY` of the conditions |
| `when` | one to three conditions on **other answers of the same page**: the operators of a gate above, plus `severity`, whose `values` are the statuses `OK`, `WARNING`, `DANGER` of the other field's own bands |

The field's ordinary `required` keeps its meaning while the field can be answered: a shown field that is «اجباری» is
required once it is shown. `domain/FieldDependencies` is the only judge, on the panel's save and the tablet's alike:

- **An answer to a field that is not asked is removed on every write, never refused** (`StorableAnswers`). It then
  counts as unanswered for whatever depends on it, so a chain closes by itself.
- An unanswered source satisfies nothing but `notAnswered`. A tick box that is asked and not ticked is «خیر».
- A condition on a field the page does not have is not applied: an asset that leaves a parameter out is asked what
  depended on it.
- At save the editors refuse an unknown, disabled or calculated source, a comparison the source cannot answer, an option
  it does not offer, a circle, and a chain longer than three. A field others wait for cannot be deleted, disabled,
  renamed or retyped, and an option a condition names cannot be removed (`web/FieldRules`).
- It is frozen with the rest of the definition: a round already raised and a form version already published keep the
  condition they were made with.
- Not in a per-asset override: the condition of a class field applies to every asset of the class. Not in the columns of
  a line group nor in the fields of a stage after a lookup (§84, phase 3).

**`parent_id` makes a class a sub-class (V5).** A sub-class inherits its parent's field
definitions and overrides them **by `field_key`** — inheritance, not copying, so a field added
to the parent reaches every sub-class without anyone touching them. An asset points at the leaf
through its ordinary `class_id`, which is what keeps the whole chain invisible to everything
that already resolves a schema by class id, the PWA included.

**Depth is one, and the trigger is not decoration.** `findByClassOrSubClass` and the four scope
CTEs resolve "this class or its sub-classes" with a flat sub-select that looks exactly one level
down. A two-level chain would silently return the wrong assets, which is why the rule lives
beside the data rather than in the service that happens to write it today. Selecting a parent
class on a template therefore gathers its sub-classes' assets too; selecting a sub-class gathers
only that one.

### `allowCustom` — a choice field that also takes a typed answer (roadmap §31)

`validation.allowCustom: true` on a `select` / `multiselect` lets an operator type an answer the
list does not hold. **Off unless an administrator ticks it** — the editor posts a separately named
marker (`_allowCustom`, AGENTS.md #171), and a request without the marker clears it, so a form
that never rendered the box cannot switch it on. The server stays the boundary
(`FormDataValidationSupport.validateSelect`): a typed answer is accepted only when the flag is set,
at most 200 code points, with no control character; it is stored as typed, never added to
`options`, and **always evaluates `OK`** — a band is an option the administrator listed. Not
allowed on a class's `status` key. Search over a long list needs no setting at all: it appears
above eight options on both the panel and the tablet.

### `entryRange` and `integerOnly` — what a number may be **at all** (roadmap §40)

**What counts as a number is one rule, `domain/DecimalText`** (R-60): a JSON number, or text of at most 60
characters shaped `[+-]digits[.digits][e±1 to 3 digits]`, the same limits as the report function
`report.answer_number`. `NaN`, `Infinity`, `1d` and hexadecimal text are refused as not a number.

```json
{ "warning": { "max": 6 }, "entryRange": { "min": 0, "max": 32 }, "integerOnly": true }
```

A `number` field may say what can be entered at all: `entryRange` (`{min, max}`, either bound
optional) and `integerOnly` (stored only when `true`). **Not a band.** A band says what is *normal*
and never refuses — a value outside it is stored and judged. An entry limit says what is
*possible* — a count out of a fixed total, a dial's printed scale; ISA-51.1's instrument range as
against ISA-18.2's alarm limits — and a value outside it is a typing error, so it is **refused**
by `FormDataValidationSupport.validateNumber` on every write path: the panel's dialog and
completion, a round-level question, a tablet's progress push and its final submission (as
`VALIDATION_ERROR` — see [log-sheets.md](log-sheets.md#4-validation-and-severity)). It never reaches
`max_severity`, `breached_fields`, a report or an alarm, and `summaryFa` — the exception report's
«allowed range» — stays the thresholds alone. A band bound beyond the limit is merely unreachable.

| Property | Why |
|---|---|
| Named `entryRange`, not top-level `min` / `max` | those two names are already the **legacy warning band** (`FieldValidationSupport.range`). One word meaning two things in one blob is how a limit gets read as a threshold |
| Written by `build(...)` through `FieldBehaviour.entryLimit`, from all six field editors | `build` is a rebuild (AGENTS.md #154); `FieldBehaviour.fromForm` takes the limit as a parameter so no editor compiles without it. The checkbox carries its own marker, `_integerOnly` (AGENTS.md #171) — absent means false |
| Refused at save: a non-finite bound, min > max, a fractional bound with `integerOnly` | each is a limit nothing can satisfy — a field nobody can fill, a round nobody can finish |
| Read defensively: absent, malformed or inverted is **no limit** | the safe direction for a limit is the opposite of a gate's: an unreadable limit must not strand a round. The PWA reads it identically |
| A field without one refuses no number — `1e12` included | every number field in service is judged as before. `Infinity` was accepted too until R-60 (2026-12-26); it is not a number and no band can judge it |
| `entryRange` per asset, in **both** modes; `integerOnly` never | the bound so often belongs to the machine — an 8-lamp and a 32-lamp panel of one class — while whether a quantity is whole does not vary between assets. `AssetFieldOverrideService` validates it like a band and refuses a fractional bound when the class says whole numbers; an explicit `null` means «no limit on this asset» |
| Frozen with the sheet | the definition in `field_definitions_snapshot`, the asset's range in `field_overrides_snapshot`. A round is judged by the limit it was raised with, on the tablet and here alike, and a limit added later does not re-judge an open round |

Round-level questions (`log_sheet_fields`) carry it too — the same editor block, the same
validator. The fill page shows it as a «مجاز» chip before anything is typed and refuses as it is
typed; the tablet asks for a keypad without a separator when `integerOnly` is set.

### `lookupList` and the `lookup` / `lookupmulti` value (roadmap §31, Phase 2)

A field of type `lookup` (one choice) or `lookupmulti` (many) draws from a reference list
([§4b](#4b-reference-data--lookup-lists)) — personnel, contractors — too long and too changeable to
be a `select`'s options. Its definition names the list by **code**, never copies its items:

```json
{ "lookupList": "STAFF" }
```

The answer is **not a string**, which is why these are types of their own rather than a flag on a
`select` — every reader must know which shape to expect:

```json
lookup:      {"code": "1001", "label": "علی رضایی", "state": "ACTIVE"}
lookupmulti: [{"code": "1001", "label": "علی رضایی", "state": "ACTIVE"}, …]
```

| Property | Why |
|---|---|
| **The code is the identity; the label is what it read at entry** | reports group by code; the label keeps a record readable after the item is renamed, retired, anonymised — or removed from every device. It is what makes deleting a list from a tablet safe at all |
| **Stamped by the server** on every write path (`LookupAnswerService`, beside the signature stamp) | a known code takes the **list's** label, so a client cannot store a forged name against a real person's code; only an unknown code keeps the client's label, and its state says so |
| `state` — `ACTIVE`, `INACTIVE`, `UNKNOWN` — **never a refusal** | an item retired this morning was active when a tablet filled the round offline last night, and a code typed in code-only mode is resolved at sync; an operator cannot repair a refused offline submission (decided 2026-11-14). The flag is shown beside the answer («غیرفعال», «خارج از فهرست») on every surface |
| An unchanged answer keeps its stamp **byte for byte** | re-saving writes no revision, a rename afterwards does not rewrite the record, and «inactive at entry» stays what it was at entry |
| What *is* refused (`FormDataValidationSupport.validateLookup`, `VALIDATION_ERROR` at sync) | only the shape: a value that is not codes, a code no item could have (a space, a control character, over 100), a free-text answer with no code, two choices on a `lookup`, more than 50 on a `lookupmulti` |
| No severity, no band, no option severity on a lookup | a list of thousands cannot carry alerts; a `FULL` asset **may** add a lookup of its own when it names a real list (`lookupList` on the override, resolved through `LookupListService` like the class editor). A field keyed `status` is not one of them: the class editor refuses a lookup (and free entry) on that key, because the value is the equipment state a supervisor approves ([log-sheets.md](log-sheets.md) §5). The same key added on one asset is still read as that state, so it must stay a select |
| `datetime` value | `{ "type": "datetime", "epochMs": 1732420200000 }` — Jalali on the panel and the tablet; UTC epoch on the wire. Validated by `FormDataValidationSupport` / `DateTimeValues` on every write path (`VALIDATION_ERROR` when unparseable). Also accepts a bare epoch or the panel picker's `yyyy-MM-dd'T'HH:mm` (Asia/Tehran) and canonicalises on retain |
| Written by `build(...)` via `FieldBehaviour.lookupList`, checked by `LookupListService.listCodeForField` | the list must exist (an inactive one is accepted, so a field stays editable after its list is retired); stored as the list's canonical code. A lookup with no list is refused |
| `lookupAcceptsUnlistedCode: true` — «use this code» (roadmap §31, built 2026-11-17) | stored only when true, through `FieldBehaviour` with its own `_…` marker (absent = off). When a search finds nothing, the picker on the panel and the tablet offers one explicit row recording the typed code — for an item added after the tablet's last pull. It changes only what the form **offers**: the server accepts and flags an unknown code whatever it says, and code-only entry (no list on the device) is on for every lookup field. Off by default because every accepted typo is an `UNKNOWN` someone must review |
| Not in this release | free text with no code (`allowCustom` on a lookup); scanning a badge into the field |

Frozen with the sheet like every other key. A round's bundle declares the lists it needs
(`requiredLookups`, with each list's revision); the items reach a device separately, once
([log-sheets.md](log-sheets.md), [security.md](security.md)).

### `signatureScope` and the signature value (roadmap §32)

A `signature` field's drawing is an `IMAGE` attachment (PNG). What its answer stores is a typed
object, stamped **by the server only**:

```json
{"type": "signature", "ids": ["<attachment id>"], "signedByUserId": 12, "signedAt": 1794590164870,
 "scope": "FORM", "answersHash": "sha256:…", "hashAlgo": "v1"}
```

`validation.signatureScope` decides what the hash covers: `FORM` (default — the other answers of
the same form: the asset's readings, or the round's own questions), `ROUND` (round-level questions
only — those answers **and every asset's readings** on the round, so a reading changed after
signing shows), or `NONE` (who and when only; no verdict is ever shown). A client may send only the
attachment id and `signedAt`; signer, scope and hash are the server's (`SignatureValues.stamp`), and
an unchanged signature keeps its stamp byte for byte, so re-saving a form writes no revision. The
verdict — `VALID`, `STALE` («امضا پیش از تغییر … گرفته شده»), `NOT_BOUND` — is computed when read
(`SignatureVerificationService`), never stored, and travels to the tablet in the bundle's
`signatureStates`. Deleting the drawing removes the signature; the attachment sweep and the
reference scans recognise the value, so the drawing is never collected as an orphan.

### `calculation` and the calculated value (roadmap §64 and §85, no migration)

A field of `data_type` `calculated` keeps its formula in `validation.calculation` — beside the
`warning` / `danger` bands, which judge the result:

```json
{"calculation": {"v": 1, "op": "subtract", "scale": 2,
                 "operands": [{"field": "p_out"}, {"field": "p_in"}]},
 "warning": {"max": 1}, "danger": {"max": 2}}
```

`op` ∈ `sum` `subtract` `multiply` `divide` `min` `max` `average`; `scale` 0–6; `operands` 2–8 (exactly 2
for `subtract` and `divide`), each `{"field": key}`, `{"const": "1.5"}` or a bare key, at least
one a field. With a group, or with empty inputs left out, the shape is
`{"v": 2, "op": "grouped", "scale", "expr": {"op", "operands", "skipEmpty"?, "minAnswered"?}}`, where an operand may also be
`{"group": {…the same as expr, without groups}}`, at most three ([forms.md](forms.md#formula-groups)). Every other formula keeps `v: 1`.
The same shapes are used by `field_definitions`, `log_sheet_fields` and
`form_fields`, and is frozen with the rest of the definition into every snapshot. Its answer in
`form_data` / `sheet_form_data` is stamped by the server only (`CalculatedValues.stamp`):

```json
{"type": "calculated", "value": "0.85", "state": "OK", "formulaHash": "sha256:…"}
{"type": "calculated", "state": "UNAVAILABLE", "reason": "MISSING_OPERAND", "formulaHash": "sha256:…"}
```

The key is absent while no field operand is answered. The value is deterministic in its operands
and the frozen formula, so revisions, void submissions, reopen and exports carry it with no new
column and an unchanged re-save writes no revision. It is excluded from a signature's hash. See
[forms.md](forms.md) «A calculated field».

### `deleted` — switched off, not removed

`deleted` is the **disable switch**, written by `POST /asset-classes/{classId}/fields/{fieldId}/state`
(`disabled=true|false`) and honoured by every reader that resolves a live schema. It existed and
was inert from V1 until that endpoint was added; the write half is new, the read half never
changed.

What the flag does and does not reach:

| | A disabled parameter |
|---|---|
| A sheet raised from now on | **not captured** into `field_definitions_snapshot`, so it is never offered and never reaches a tablet |
| A sheet raised earlier | **unchanged** — it renders, validates and judges from its own frozen snapshot, which does not consult this table |
| A sub-class | stops inheriting it; `AssetFieldResolver.flattenClassChain` resolves the parent's *live* rows |
| A reading already stored | keeps its definition — the reports resolve through `LogSheetFieldDefinitionsService.resolveForReporting`, which carries disabled rows through *marked* so the history keeps its label, its unit and its severity |
| `validation` | untouched. Switching off and on again is a round trip, not a reset |
| `version` / `synced` | bumped and cleared, exactly as an edit does — this is an edit of the definition |
| A **status** parameter | switching off the field `AssetStatusService` recognises also removes the hand-filed status request for that class — `AssetStatusRequestService` resolves its options from live definitions. Correct, and worth knowing before switching that one off |

**The index must stay non-partial.** Adding `WHERE NOT deleted` to
`ux_field_definitions_class_key_lower` would allow two definitions of one key, one disabled and
one new, and a stored reading would then belong to neither in particular — the key would stop
being an identity and become a label, which is the failure [AGENTS.md](../AGENTS.md) #157 and
migration V6 exist to recover from. The practical consequence is correct: after disabling, a
parameter with that key cannot be *created* again, it must be **re-enabled**.

**A hard delete still exists, and is now guarded.** `AssetClassWebController.deleteField`
refuses when `FieldDefinitionRepository.isFieldKeyReferenced` finds the key in
`log_sheet_entries.form_data`, `log_sheet_entry_revisions.form_data` or
`asset_entries.field_overrides`, scoped to the class *and its sub-classes* (a parent's parameter
is inherited, so its readings carry the sub-class's id). A sheet's frozen
`field_definitions_snapshot` deliberately does **not** count: that sheet renders from its own
copy and never reads this row, and counting it would block the one case the hard delete is kept
for — a parameter created, never answered, and removed again. Before the guard, deleting a field
in use orphaned its readings silently; that is how three attachment readings on the operational
database came to belong to no definition.

An asset expresses the same idea with `"removed": true` in `asset_entries.field_overrides`
(`FULL` only) — see [roadmap §20](roadmap.md). The band and, for a parameter the asset added,
its label, unit, type and vocabulary are stored *alongside* the flag, so unticking the box
restores the asset's own configuration rather than falling back to the class's.

`synced` is a leftover flag from the master-data-editing era of the mobile app; the PWA
no longer writes class definitions.

**`ux_field_definitions_class_key_lower` scopes uniqueness to the class**, so two different
classes may both have a `pressure` field, which they obviously should.

**Renaming a key is a data migration, not an edit.** `field_key` is the key of every value in
`log_sheet_entries.form_data` and appears in six other places besides its own column — see
[AGENTS.md](../AGENTS.md) #157 for the list. Changing it in the panel alone orphans every
reading taken under the old name: nothing errors, the values stay in `form_data`, and they
simply stop being visible to anything that resolves a value by its key. `V6` renamed the four
pump parameters that had been created with spaces in them and carried all seven places with
them; it is the template for the next one.

## `asset_entries`

```sql
CREATE TABLE asset_entries (
    field_bindings JSONB NOT NULL DEFAULT '{}'::jsonb,
    id              BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    asset_code      VARCHAR(255) NOT NULL,
    nfc_tag_id      VARCHAR(255),
    nfc_serial      VARCHAR(255),
    class_id        BIGINT REFERENCES asset_classes(id) ON DELETE RESTRICT,
    field_source    VARCHAR(16) NOT NULL DEFAULT 'INHERIT',              -- V5
    field_overrides JSONB,                                               -- V5
    asset_name      VARCHAR(255),
    asset_name_fa   VARCHAR(255),
    sub_function_id BIGINT NOT NULL REFERENCES sub_functions(id) ON DELETE RESTRICT,
    description     VARCHAR(500),
    active          BOOLEAN NOT NULL DEFAULT TRUE,
    status          VARCHAR(30),
    criticality     VARCHAR(20),                                         -- V40: CRITICAL / IMPORTANT / NORMAL, or null
    created_at      BIGINT,
    updated_at      BIGINT,
    search_text     TEXT GENERATED ALWAYS AS (asset_search_norm(         -- V80
        asset_code || ' ' || coalesce(asset_name, '') || ' '
        || coalesce(asset_name_fa, '') || ' ' || coalesce(nfc_tag_id, ''))) STORED
);

CREATE UNIQUE INDEX ux_asset_entries_asset_code_lower ON asset_entries (lower(asset_code));
CREATE UNIQUE INDEX ux_asset_entries_nfc_tag_id_lower ON asset_entries (lower(nfc_tag_id));
CREATE UNIQUE INDEX ux_asset_entries_nfc_serial_lower ON asset_entries (lower(nfc_serial));
CREATE UNIQUE INDEX ux_asset_entries_active_sub_function
    ON asset_entries (sub_function_id) WHERE active;
CREATE INDEX idx_asset_entries_class_id             ON asset_entries (class_id);
CREATE INDEX idx_asset_entries_class_sub_function   ON asset_entries (class_id, sub_function_id);
CREATE INDEX idx_asset_entries_updated_at           ON asset_entries (updated_at);
CREATE INDEX idx_asset_entries_search_trgm          ON asset_entries USING gin (search_text gin_trgm_ops);  -- V80, with pg_trgm
```

**`search_text` (V80, issue R-32) is what every asset search compares.** PostgreSQL keeps it in step with the
row, so an import, a hand-written `UPDATE` and the panel all give the same result. A search normalises the typed
term with `PersianSearchNormalizer` and escapes it (`AssetSearchTerm`), then asks `search_text LIKE '%term%'`.
Arabic «ي»/«ك», a half space, vowel marks and Persian or Arabic digits therefore make no difference, on either
side. The column is for matching only and is never shown. `AssetEntry` does not map it (a generated column cannot
be written); JPQL reads it through the read-only entity `AssetSearchText`. Never call `asset_search_norm(…)` on a
row in a query: it costs 3.3 s over 235,000 assets where the column costs 2 ms.

| Column | Meaning |
|---|---|
| `asset_code` | The plant's equipment number. Unique, case-insensitive. |
| `nfc_tag_id` | The logical tag written into the chip's NDEF Record 1. Usually inherited from the sub-function. |
| `nfc_serial` | The chip's **hardware** UID, which cannot be rewritten. Verifying it defeats a cloned tag. |
| `criticality` | How important the equipment is: `CRITICAL` (حیاتی), `IMPORTANT` (مهم) or `NORMAL` (عادی). Null means it has not been classified. A label on the asset and on its alarms. It does not change a band and it does not raise an alarm. |
| `class_id` | Which form this asset produces. Nullable — an asset can exist before anyone defines its readings. |
| `active` | Whether it is the equipment currently installed at this position. |
| `status` | Operational state (`IN_SERVICE`, `OFF`, …). **Only changed through an approved request** — see [log-sheets.md](log-sheets.md#5-asset-status-requests). |

**There is deliberately no `parent_id`.** An asset is a leaf: its parent is always a sub-function, never another asset. A component that belongs to a piece of equipment — the GPU in a PC, a pump's bearing — has no place in this table today. The options for changing that, what each costs, and the blocker that decides between them (the NFC flow assumes **one scan = one asset**) are worked out in [roadmap.md §1](roadmap.md). The cheapest answer needs no schema change, so do not add the column before reading it.

### `field_source` and `field_overrides` — the per-asset layer (V5)

A warning or danger band used to belong to a class and to nothing finer, so every pump in the
plant was judged against one range. These two columns are the asset's own layer of the
resolution chain **class → sub-class → asset**.

| `field_source` | Fields come from | Bands come from | A field added to the class |
|---|---|---|---|
| `INHERIT` | class / sub-class | class / sub-class | reaches this asset |
| `RANGES_ONLY` | class / sub-class | `field_overrides` | **reaches this asset** |
| `FULL` | `field_overrides` | `field_overrides` | does **not** reach it |

`field_overrides` is keyed by `field_key`. For `RANGES_ONLY` each value carries the bands, and
may also carry `helpText` when this asset's hint differs from the class (an explicit null clears
the class sentence; a sentence equal to the class is not stored):

```json
{"Ampere": {"warning": {"min": 18, "max": 42}, "danger": {"min": 12, "max": 55}}}
```

For `FULL` it may also carry `label`, `dataType`, `unit`, `required`, `sortOrder`, `options`,
and `"removed": true` to drop one of the class's fields for this asset alone.

**Two CHECK constraints, and neither is cosmetic.** `ck_asset_entries_field_source` bounds the
enum. `ck_asset_entries_field_overrides_match_source` requires the two columns to agree —
`INHERIT` with overrides still stored, or a non-inheriting source with none, are both rejected.
An asset whose stored intent and stored data disagree would leave the resolver guessing, and
guessing about a danger band is how a dangerous reading records as OK. It also means **switching
an asset back to `INHERIT` discards its overrides**; the admin screen warns before it does.

**What `RANGES_ONLY` does when the class changes**, which is the mode's whole reason for
existing and is worth stating exactly:

| The class… | The asset… |
|---|---|
| gains a field | **gets it**, with the class's bands — the asset said nothing about it |
| loses a field | **loses it too**; an override cannot keep a field the class no longer has |
| loses a field, then regains the same key | the asset's stored override **applies again** — matching is by key, as everywhere else |
| loses a field, and the asset is re-saved meanwhile | the orphan is **dropped**, and a later return of the key carries the class's bands |

The last row is the only surprising one. Removing a field from a class does not reach into every
asset to tidy up, so the override simply sits there unused. But the asset's parameter screen
renders its rows from the *class*, so a removed field is not among them, is not posted, and is
gone from storage the next time anybody saves that asset — even if they changed something else.
That is the right trade: the alternative is a store that accumulates bands for fields nobody can
see, which is how an override comes back years later and surprises somebody.

`idx_asset_entries_field_source` is partial on `field_source <> 'INHERIT'`, because "which
assets override anything" is asked once per sheet generation against 10,900 rows of which almost
none do.

A JSONB column rather than a child table: the overrides are always read as a whole for one asset
and never queried individually, the `AssetEntry` row is already loaded when a sheet is generated
so resolution costs no extra query, and deletion cascades for free. The alternative weighed and
rejected — a private one-member class per asset, which would have needed no client change at all
— is [roadmap.md §20](roadmap.md), with the measurements that decided it.

**`ux_asset_entries_active_sub_function` is the important one and it is partial.** A
sub-function is a *position* in the plant; only one asset can be installed there at a time.
Making it partial on `WHERE active` is what lets the history stay: replace a pump and the old
row remains, deactivated, keeping every reading ever taken against it, while the new pump
takes the position. Without `WHERE active` you would have to delete the old asset — and its
readings with it.

**`idx_asset_entries_class_sub_function`** is composite because log sheet generation asks
exactly that pair: "assets of class C under these sub-functions."

## `asset_activation_history`

> **Deleting an asset never takes its history with it.** This table, `asset_status_history` and
> `asset_status_change_requests` are `ON DELETE CASCADE` from `asset_entries`, so the database would
> delete them with the asset rather than refuse. `MasterDataDeleteService` therefore refuses to
> delete an asset that has **any** status change, **any** activation toggle (the `CREATED` row
> every asset is born with does not count) or **any** status request — besides the RESTRICT keys
> from rounds, fixed template lists, attachments and revisions. Such an asset is deactivated.
> Since 2026-12-17 (§62, PWA issue S-12) the same refusal covers the four other cascades from
> field data: `form_parameter_readings`, `alarms`, `asset_condition_events` and
> `asset_maintenance_needs` (`AssetFieldRecords.existFor`) — before, an asset named only by a form
> filing's readings or an alarm could be deleted and took them with it.


```sql
CREATE TABLE asset_activation_history (
    id            BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    asset_id      BIGINT NOT NULL REFERENCES asset_entries(id) ON DELETE CASCADE,
    was_active    BOOLEAN,
    is_active     BOOLEAN NOT NULL,
    change_type   VARCHAR(20) NOT NULL,
    actor_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    changed_at    BIGINT NOT NULL,
    CONSTRAINT ck_asset_activation_history_change_type
        CHECK (change_type IN ('CREATED','ACTIVATED','DEACTIVATED'))
);
CREATE INDEX idx_asset_activation_history_asset
    ON asset_activation_history (asset_id, changed_at DESC);
```

Installed / removed, kept **separate from operational status**. An asset being switched off
for maintenance and an asset being physically removed from the plant are different facts, and
merging them into one column would make both unanswerable.

`was_active` is NULL for the `CREATED` row — there was no previous state. Every asset gets a
`CREATED` row at registration, including imported ones, so a timeline starts when the asset
arrived rather than the first time somebody happened to toggle it.

`actor_user_id` is nullable: the async Excel import runs on its own executor with no security
context. NULL renders as «سیستم», which is true, rather than a wrong name.

**`(asset_id, changed_at DESC)`** matches the only query — one asset's timeline, newest first.

## `asset_status_history`

```sql
CREATE TABLE asset_status_history (
    id                 BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    asset_id           BIGINT NOT NULL REFERENCES asset_entries(id) ON DELETE CASCADE,
    old_status         VARCHAR(30),
    new_status         VARCHAR(30),
    change_type        VARCHAR(20) NOT NULL,
    source             VARCHAR(20) NOT NULL,
    log_sheet_id       BIGINT REFERENCES log_sheets(id) ON DELETE SET NULL,
    log_sheet_entry_id BIGINT,
    field_key          VARCHAR(255),
    actor_user_id      BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    changed_at         BIGINT NOT NULL,
    reverted_at        BIGINT,
    request_id         BIGINT,
    CONSTRAINT ck_asset_status_history_change_type CHECK (change_type IN ('APPLIED','REVERTED')),
    CONSTRAINT ck_asset_status_history_source      CHECK (source IN ('LOG_SHEET','MANUAL'))
);
CREATE INDEX idx_asset_status_history_asset  ON asset_status_history (asset_id, changed_at DESC);
CREATE INDEX idx_asset_status_history_active ON asset_status_history (log_sheet_id)
    WHERE reverted_at IS NULL AND change_type = 'APPLIED';
```

Every operational-status transition, with its provenance: which log sheet, which entry, which
field, which approved request.

`changed_at` is **the time the reading was taken**, not the time it was approved. A supervisor
approving Monday's round on Wednesday must not stamp Wednesday onto the plant record. This is
what `asset_status_change_requests.reading_recorded_at` (V2) exists to carry.

`ON DELETE SET NULL` on the log sheet: deleting a sheet must not erase the fact that the
status changed — only the pointer to where it came from.

**`idx_asset_status_history_active` is partial** and answers the one question the revert logic
asks: "does this log sheet have a status change still standing?" Reverted rows and manual rows
are excluded from the index entirely, so it stays small.

## `asset_status_change_requests`

```sql
CREATE TABLE asset_status_change_requests (
    id                   BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    asset_id             BIGINT NOT NULL REFERENCES asset_entries(id) ON DELETE CASCADE,
    requested_status     VARCHAR(30),
    previous_status      VARCHAR(30),
    applied_old_status   VARCHAR(30),
    status               VARCHAR(20) NOT NULL,
    source               VARCHAR(20) NOT NULL,
    log_sheet_id         BIGINT REFERENCES log_sheets(id) ON DELETE SET NULL,
    log_sheet_entry_id   BIGINT,
    field_key            VARCHAR(255),
    reason               VARCHAR(1000),
    requested_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    requested_at         BIGINT NOT NULL,
    decided_by_user_id   BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    decided_at           BIGINT,
    decision_note        VARCHAR(1000),
    created_at           BIGINT,
    updated_at           BIGINT,
    reading_recorded_at  BIGINT,              -- V2; the entry's created_at, not updated_at
    CONSTRAINT ck_ascr_status CHECK (status IN ('PENDING','APPROVED','REJECTED')),
    CONSTRAINT ck_ascr_source CHECK (source IN ('LOG_SHEET','MANUAL'))
);
CREATE INDEX idx_ascr_asset     ON asset_status_change_requests (asset_id, id DESC);
CREATE INDEX idx_ascr_log_sheet ON asset_status_change_requests (log_sheet_id);
CREATE INDEX idx_ascr_pending   ON asset_status_change_requests (requested_at)
    WHERE status = 'PENDING';
```

**Completing a log sheet proposes a status change; it does not make one.** A reading taken in
the field is a claim. Only a supervisor's approval moves `asset_entries.status`.

The three status columns are not redundant:

| Column | Recorded when | Why it is separate |
|---|---|---|
| `previous_status` | the request is raised | what the asset read at the time of the **reading** — context for the decider |
| `requested_status` | the request is raised | the proposed new value |
| `applied_old_status` | the request is **approved** | what the approval actually **replaced** — the only safe value to restore on an undo |

`previous_status` and `applied_old_status` diverge whenever anything else moved the asset
between the reading and the decision, which is exactly when an undo would otherwise get it
wrong.

**`idx_ascr_asset (asset_id, id DESC)`** serves the *only-latest* guard: only an asset's newest
request may be undone, because undoing one in the middle would roll the asset back over
decisions taken since.

**`idx_ascr_pending` is partial** — the approval queue only ever asks for PENDING, and decided
requests accumulate forever.

`requested_by_user_id` is **nullable**, and this has bitten: a pool sheet with no assignee that
auto-submits at its deadline raises a request with no actor. Any template that renders the
name must guard the null. See the SpEL note in [AGENTS.md](../AGENTS.md).

---

# 4b. Reference data — lookup lists

Lists that forms draw from — personnel, contractors, violation types, symptom codes (V22,
[roadmap §31](roadmap.md) Phase 2): master data with a panel page and an Excel import, which a
`lookup` / `lookupmulti` field names by code ([the field's `lookupList`](#lookuplist-and-the-lookup--lookupmulti-value-roadmap-31-phase-2)),
and which reaches a tablet only for a round that needs it (V23). The pages are `/lookup-lists`
([security.md](security.md) for who reaches them).

**What deleting refuses, so that nothing is lost** — «deactivate» is always the way out:

| Delete | Refused when |
|---|---|
| An item | another item names it as parent; **any stored answer names its code** (`LookupItemRepository.anyAnswerNamesCode`: current answers, round answers, both revision tables, and both columns of a voided sync — six full scans, on an administrator's explicit request only); or **a device may hold it** — the list was downloaded at or after the item was created (`lookup_downloads`), because an offline draft can name any item a device ever received and the server cannot see it |
| A list | it still has items; another list names it as parent; **a field draws from it** (`field_definitions` or `log_sheet_fields`, `validation->>'lookupList'`); or **a device ever downloaded it** (and V23's RESTRICT says the same in SQL) |

## `lookup_lists`

```sql
CREATE TABLE lookup_lists (
    device_lease_hours integer NOT NULL DEFAULT 24,
    id             BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code           VARCHAR(50)   NOT NULL,      -- [A-Za-z0-9_-], upper-cased, never changes
    name           VARCHAR(255)  NOT NULL,
    description    VARCHAR(1000),
    columns        JSONB         NOT NULL DEFAULT '[]',
    parent_list_id BIGINT REFERENCES lookup_lists (id),
    revision       BIGINT        NOT NULL DEFAULT 0,
    active         BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at     BIGINT        NOT NULL,
    updated_at     BIGINT        NOT NULL,
    CHECK (btrim(code) <> ''), CHECK (btrim(name) <> ''),
    CHECK (jsonb_typeof(columns) = 'array'),
    CONSTRAINT ck_lookup_lists_parent_not_self CHECK (parent_list_id IS NULL OR parent_list_id <> id),
    CHECK (revision >= 0)
);
CREATE UNIQUE INDEX ux_lookup_lists_code_lower ON lookup_lists (lower(code));
CREATE INDEX idx_lookup_lists_parent_list_id ON lookup_lists (parent_list_id) WHERE parent_list_id IS NOT NULL;
```

**`columns` is how one table carries base data with several fields.** Each element is
`{"key","label","searchable","display","offline"}`; every item stores its values under those
keys in `attributes`. A table per kind of base data would be a migration, an importer, a sync
path, an admin page and a device store *each time*, and the second kind arrives within a month of
the first. A column's **key is an identity** — it names the value in every item and the header in
every import file — so it is fixed once created and may not be one of the five headers an import
file uses for the item itself (`code`, `label`, `parentCode`, `sortOrder`, `active`). At most 30.

| Flag | Meaning |
|---|---|
| `searchable` | the value is folded into the item's `search_text`; changing it rebuilds every item's |
| `display` | shown beside the label wherever an item is picked |
| `offline` | the value **may** leave the server for a device. Off by default; the next phase builds the device payload from flagged columns only, on the server — a national id never reaches a tablet unless an administrator ticks this deliberately |

**Removing a column removes its values from every item**, rather than leaving them stored and
invisible: a column removed because it should never have held personal data must not go on
holding it. The page states how many items hold a value before the administrator confirms.

**`revision` moves only through `UPDATE … SET revision = revision + 1`**
(`LookupListRepository.bumpRevision`); the entity maps the column `insertable = false,
updatable = false`. Every change to a list or any of its items adds exactly one, and an import adds
one however many rows it touched. A device of the next phase decides whether its copy is behind by
comparing this one number. An entity loaded earlier in the same transaction still holds the old
value — read it with `currentRevision`.

**`parent_list_id` names the list whose items this list's items may point at** — never this list
(`ck_lookup_lists_parent_not_self`), and the service refuses any change that would close a loop of
lists. With both, an item can never be its own ancestor, so nothing anywhere checks item cycles.
The parent list may change only while no item names a parent. It is a constraint on the data
(import, the item form, and delete: a parent item that a child names cannot be removed). A form
that picks one list and then another does **not** read it: choosing a management does not narrow
the unit picker to that management's children. Each lookup field searches its own list.

**Deleted only when empty** and not named as another list's parent; otherwise deactivated.

## `lookup_items`

```sql
CREATE TABLE lookup_items (
    id             BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    list_id        BIGINT        NOT NULL REFERENCES lookup_lists (id),
    code           VARCHAR(100)  NOT NULL,
    label          VARCHAR(255)  NOT NULL,
    attributes     JSONB         NOT NULL DEFAULT '{}',
    parent_item_id BIGINT REFERENCES lookup_items (id),
    sort_order     INTEGER       NOT NULL DEFAULT 0,
    active         BOOLEAN       NOT NULL DEFAULT TRUE,
    deactivated_at BIGINT,
    anonymised_at  BIGINT,
    search_text    TEXT          NOT NULL DEFAULT '',
    created_at     BIGINT        NOT NULL,
    updated_at     BIGINT        NOT NULL,
    CHECK (btrim(code) <> ''), CHECK (btrim(label) <> ''),
    CHECK (jsonb_typeof(attributes) = 'object'),
    CHECK (parent_item_id IS NULL OR parent_item_id <> id),
    CONSTRAINT ck_lookup_items_deactivated_at     CHECK (active = (deactivated_at IS NULL)),
    CONSTRAINT ck_lookup_items_anonymised_inactive CHECK (anonymised_at IS NULL OR NOT active)
);
CREATE UNIQUE INDEX ux_lookup_items_list_code_lower ON lookup_items (list_id, lower(code));
CREATE INDEX idx_lookup_items_list_sync ON lookup_items (list_id, updated_at, id);
CREATE INDEX idx_lookup_items_parent_item_id ON lookup_items (parent_item_id) WHERE parent_item_id IS NOT NULL;
```

Three rules, and the module rests on them:

- **`code` is the identity.** Unique per list case-insensitively, **never changed and never reused
  for another person**: a record that stores `{code, label}` must still mean the same entry next
  year. Before it is stored a code is trimmed and its Persian and Arabic-Indic digits become Latin —
  an identity rule, not a search rule, so «۱۲۳۴» and «1234» are one person — and it may hold no
  whitespace and no invisible character (`\p{Cc}`, `\p{Cf}`: ZWNJ, RLM, BOM), so «A12» and «A 12»
  cannot both exist.
- **«Delete» is deactivation.** `deactivated_at` is the instant the item left service, tied to
  `active` by `ck_lookup_items_deactivated_at`. It is kept apart from `updated_at` because every
  later edit moves that one, and the rule that will accept an offline record naming an item
  deactivated after it was filled needs exactly this instant. A **hard delete** is refused while
  anything names the item — today a child item (`fk_lookup_items_parent`); when a form field can
  store an item, the stored answers and the devices that fetched the list join that guard
  (`LookupListService.deleteItem`).
- **`anonymised_at` is erasure.** The label becomes «ناشناس‌شده», `attributes` becomes `{}`, the
  item is deactivated, and `ck_lookup_items_anonymised_inactive` keeps it so; the service refuses
  every later edit. The code stays, so a record that stored it still resolves to «an entry
  existed». **Not reached:** `audit_log`, which keeps the before-values of every change ever made
  to the row, and any record that stored the item's label — each under its own retention.

`attributes` holds only the list's declared keys, an empty value absent rather than `""`.
`search_text` is derived — the code, the label and every `searchable` value, through the Persian
normaliser the panel and the PWA already share (`PersianSearchNormalizer`, tested against
`src/test/js/persian-search-cases.json`) — and never shown. The list page's search is an infix
`LIKE` over it within one list: a sequential read of a few thousand rows, which needs no trigram
index at this size.

**`idx_lookup_items_list_sync`** is the device cursor of the next phase — half-open over
`(updated_at, id)`, the rule the integration API uses — and also serves «every item of this
list», which the import's diff reads once.

## `lookup_list_imports`

```sql
CREATE TABLE lookup_list_imports (
    id             BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    list_id        BIGINT       NOT NULL REFERENCES lookup_lists (id) ON DELETE CASCADE,
    mode           VARCHAR(20)  NOT NULL,     -- ADD_UPDATE | FULL_REPLACE
    file_name      VARCHAR(255),
    file_sha256    VARCHAR(64)  NOT NULL,
    rows_read      INTEGER NOT NULL, added INTEGER NOT NULL, updated INTEGER NOT NULL,
    unchanged      INTEGER NOT NULL, deactivated INTEGER NOT NULL, reactivated INTEGER NOT NULL,
    revision_after BIGINT       NOT NULL,
    actor_user_id  BIGINT       REFERENCES users (id),
    created_at     BIGINT       NOT NULL
);
CREATE INDEX idx_lookup_list_imports_list ON lookup_list_imports (list_id, created_at DESC);
```

One row per **applied** import — the numbers the administrator confirmed on the preview. Not
`import_jobs`: that table is the asynchronous batch machine, one job system-wide, row by row with
partial success, and this import is synchronous, previewed, and all-or-nothing. **`ON DELETE
CASCADE` deliberately** (AGENTS.md #197): a list can be deleted only once it holds no item, and the
history of how a now-empty list was filled describes nothing that still exists.
`actor_user_id` is RESTRICT like every other key to `users`, and is in
`UserRepository.isReferencedAnywhere`.

## `lookup_lists.device_lease_hours` and `lookup_downloads` (V23)

```sql
ALTER TABLE lookup_lists ADD COLUMN device_lease_hours INTEGER NOT NULL DEFAULT 24
    CHECK (device_lease_hours BETWEEN 1 AND 720);

CREATE TABLE lookup_downloads (
    id               BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    list_id          BIGINT NOT NULL REFERENCES lookup_lists (id),   -- RESTRICT, deliberately
    user_id          BIGINT REFERENCES users (id),                    -- RESTRICT; in isReferencedAnywhere
    session_jti      VARCHAR(64),                                     -- the API session: names the device
    revision         BIGINT NOT NULL,                                 -- read BEFORE the page
    item_count       INTEGER NOT NULL CHECK (item_count >= 0),
    since_updated_at BIGINT NOT NULL, since_id BIGINT NOT NULL,       -- the cursor it continued from
    fetched_at       BIGINT NOT NULL
);
CREATE INDEX idx_lookup_downloads_list ON lookup_downloads (list_id, fetched_at DESC);
CREATE INDEX idx_lookup_downloads_user ON lookup_downloads (user_id, fetched_at DESC);
```

**The lease** is counted from a device's last successful sync of the list, never from login: a
tablet syncing every few minutes never sees it lapse; one left in a drawer over a weekend loses the
list. Every page of `GET /api/lookups/{code}/items` returns `leaseUntil` and the server time; the
device deletes its copy when the lease ends, or when its clock is behind the last server time it
saw. Editable on the list's page (1–720 hours).

**The download log** answers two questions: what a lost tablet held (by user and API session), and
whether an item may still be hard-deleted. **RESTRICT to the list**, unlike the import history's
cascade: import history describes the list; this describes where personal data went, and must
outlive the list — so a list a device ever held is deactivated, not deleted.

---

# 5. Log sheets

The lifecycle, the states and the endpoints are in **[log-sheets.md](log-sheets.md)**. This
section is storage only.

## `log_sheet_categories` (V19)

```sql
CREATE TABLE log_sheet_categories (
    id          BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code        VARCHAR(50)  NOT NULL,        -- [A-Za-z0-9_-], upper-cased, never changes
    name        VARCHAR(255) NOT NULL,
    active      BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  BIGINT NOT NULL, updated_at BIGINT NOT NULL
);
CREATE UNIQUE INDEX ux_log_sheet_categories_code_lower ON log_sheet_categories (LOWER(code));

ALTER TABLE log_sheet_templates ADD COLUMN category_id BIGINT REFERENCES log_sheet_categories (id);
ALTER TABLE log_sheets ADD COLUMN category_id   BIGINT REFERENCES log_sheet_categories (id);
ALTER TABLE log_sheets ADD COLUMN category_name VARCHAR(255);
ALTER TABLE log_sheets ADD CONSTRAINT ck_log_sheets_category_frozen
    CHECK ((category_id IS NULL) = (category_name IS NULL));
```

**What kind of work a round is** — «چک‌لیست ایمنی», «گشت حراست». Chosen on a template or on a
custom sheet, and **frozen onto every round when it is raised**, name included: moving a template
to another category, or renaming the category, does not move or rename rounds already raised, so
a report, the list filter and the integration feed describe each round as it was. The **code** is
what groups — reports, the Excel column, the integration `category` filter — and it cannot change
once created, because a changed code silently splits one group into two.

**Nothing cascades from a category.** Every key to it is NO ACTION, and
`LogSheetCategoryService.delete` asks every referencing column first (AGENTS.md #167): a template,
a round, or an integration key limited to it (V20) each refuse the delete with a sentence; the
answer is to deactivate it, which keeps every round's history and removes it from the pickers. A
retired category cannot be newly chosen; a template that already names one keeps it through an
unrelated edit.

## `log_sheet_templates`

```sql
CREATE TABLE log_sheet_templates (
    category_id bigint REFERENCES log_sheet_categories(id),
    scan_mode character varying(20) NOT NULL DEFAULT 'NFC'::character varying,
    parameter_rules JSONB,
    parameter_revision BIGINT NOT NULL DEFAULT 0,
    id                        BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    name                      VARCHAR(255) NOT NULL,
    description               VARCHAR(255),
    scope_type                VARCHAR(255),
    scope_id                  BIGINT,
    class_id                  BIGINT REFERENCES asset_classes(id) ON DELETE RESTRICT,
    asset_selection_mode      VARCHAR(20) NOT NULL DEFAULT 'SCOPE',
    operational_unit_id       BIGINT REFERENCES operational_units(id) ON DELETE RESTRICT,
    restrict_scope_to_unit    BOOLEAN NOT NULL DEFAULT TRUE,
    generation_mode           VARCHAR(20) NOT NULL DEFAULT 'MANUAL',
    recurrence_unit           VARCHAR(20),
    recurrence_every          INTEGER,
    schedule_start_at         BIGINT,
    schedule_active           BOOLEAN NOT NULL DEFAULT FALSE,
    next_run_at               BIGINT,
    last_run_at               BIGINT,
    completion_window_minutes INTEGER,
    active                    BOOLEAN NOT NULL DEFAULT TRUE,
    created_at                BIGINT,
    updated_at                BIGINT
);
CREATE UNIQUE INDEX ux_log_sheet_templates_name_lower ON log_sheet_templates (lower(name));
CREATE INDEX idx_log_sheet_templates_next_run_at         ON log_sheet_templates (next_run_at);
CREATE INDEX idx_log_sheet_templates_operational_unit_id ON log_sheet_templates (operational_unit_id);
CREATE INDEX idx_log_sheet_templates_updated_at          ON log_sheet_templates (updated_at);
```

| Column | Meaning |
|---|---|
| `scope_type` / `scope_id` | Where the round happens: `LOCATION`, `SYSTEM`, `MAIN_FUNCTION`, `SUB_FUNCTION` + that row's id. |
| `class_id` | Which class of asset is read on this round. |
| `asset_selection_mode` | `SCOPE` = resolve assets from the scope at generation time (new equipment joins automatically). `EXPLICIT` = a frozen list in `log_sheet_template_assets`. `NONE` = no equipment at all — the round is its own questions (V10). |
| `scan_mode` | How the operator must identify each asset: `NFC` (the default, and what every round was before V11), `QR`, `NFC_OR_QR`, or `NONE` — no scan, the operator picks from the round's list. **Copied onto each sheet at generation**, so changing it here describes future rounds only. A `NONE` *asset* mode forces this to `NONE` whatever the form said: there is nothing to scan. |
| `operational_unit_id` | Who is responsible for the round. |
| `restrict_scope_to_unit` | Whether the resolved assets are additionally filtered to that unit's locations. Off for shared areas one team reads on everyone's behalf. |
| `generation_mode` | `MANUAL` or `SCHEDULED`. |
| `recurrence_unit` / `recurrence_every` | `MINUTE`/`HOUR`/`DAY`/`WEEK`/`MONTH` × N. |
| `next_run_at` | When the scheduler will next generate. **The scheduler's only query predicate.** |
| `completion_window_minutes` | How long a generated sheet stays open before it expires. |
| `active` | Templates are deactivated, never deleted — generated sheets reference them. |

**`idx_log_sheet_templates_next_run_at`** is hit every 60 seconds by
`LogSheetScheduler.generateDueSheets()`; without it that is a full scan on a timer forever.

## `log_sheet_template_assets`

```sql
CREATE TABLE log_sheet_template_assets (
    template_id BIGINT NOT NULL REFERENCES log_sheet_templates(id) ON DELETE CASCADE,
    asset_id    BIGINT NOT NULL REFERENCES asset_entries(id)       ON DELETE RESTRICT,
    PRIMARY KEY (template_id, asset_id)
);
CREATE INDEX idx_lsta_asset_id ON log_sheet_template_assets (asset_id);
```

`log_sheet_template_assets` is the frozen list used by `EXPLICIT` mode.

The V1 groundwork table `log_sheet_template_guides` (never served by any endpoint) was folded
into the reference-document tables below and dropped by V60.

## `reference_documents` and `reference_document_links`

Reference documents (V60, roadmap §61 A): PDF files shown on the thing they explain — a log-sheet
template («how to walk this round»), an ad-hoc form, an asset, or a whole asset class («the pump's
manual», shared by every pump of the class). One library with an owner link, not a table per owner.

```sql
CREATE TABLE reference_documents (
    id                     BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    title                  VARCHAR(255)  NOT NULL,
    description            VARCHAR(1000),
    file_name              VARCHAR(255)  NOT NULL,   -- the uploaded name; never a path
    mime_type              VARCHAR(100)  NOT NULL,   -- CHECK = 'application/pdf'
    size_bytes             BIGINT        NOT NULL,   -- CHECK > 0
    sha256                 VARCHAR(64),              -- NULL only on a row folded in from a guide
    storage_key            VARCHAR(255)  NOT NULL,   -- yyyy/MM/dd/<uuid>.pdf, UNIQUE
    revision               INTEGER       NOT NULL DEFAULT 1,  -- CHECK >= 1
    supersedes_document_id BIGINT REFERENCES reference_documents(id) ON DELETE RESTRICT,
    active                 BOOLEAN       NOT NULL DEFAULT TRUE,
    uploaded_by_user_id    BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    uploaded_at            BIGINT        NOT NULL,
    updated_at             BIGINT        NOT NULL
);
CREATE UNIQUE INDEX ux_reference_documents_supersedes
    ON reference_documents (supersedes_document_id) WHERE supersedes_document_id IS NOT NULL;

CREATE TABLE reference_document_links (
    id          BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    document_id BIGINT      NOT NULL REFERENCES reference_documents(id) ON DELETE CASCADE,
    owner_type  VARCHAR(20) NOT NULL,  -- CHECK IN ('TEMPLATE','FORM','ASSET','ASSET_CLASS')
    owner_id    BIGINT      NOT NULL,
    sort_order  INTEGER     NOT NULL DEFAULT 0,
    created_at  BIGINT      NOT NULL,
    CONSTRAINT uk_reference_document_links UNIQUE (owner_type, owner_id, document_id)
);
CREATE INDEX ix_reference_document_links_document ON reference_document_links (document_id);
```

| Rule | Why |
|---|---|
| **A replacement is a new row** (`revision + 1`, `supersedes_document_id`), every link moves to it, the old row goes `active = false` | A link never points at bytes that changed under it, and the record of what operators were shown stays. The partial unique index allows at most one later revision of a document. |
| **Withdrawing** deletes one link; a document left with no link goes `active = false` | Row and file stay as the record of what was published. Nothing in the application hard-deletes a document. |
| **The owner has no foreign key** (it is polymorphic) | Deleting a template, form, asset or class calls `ReferenceDocumentLinkCleaner.unlinkOwner`, which removes its links and retires any document left with none. A link whose owner is gone would be unreachable anyway: every read names its owner. |
| `uk_reference_document_links` leads with the owner | Every list is «the active documents of these owners» — the bundle reads three owner types in three queries whatever the size of the round. `ix_reference_document_links_document` serves replace and withdraw («which owners show this document»). |
| `uploaded_by_user_id` is `ON DELETE RESTRICT` and in `UserRepository.isReferencedAnywhere` | A user who published a document is deactivated, never hard-deleted. |

**The bytes** are in the `reference-documents/` namespace of the file store (roadmap §63): on the
filesystem under `app.reference-documents.storage-dir` (default: the old
`APP_TEMPLATE_GUIDES_STORAGE_DIR`, `./data/template-guides`), with `app.storage.type=s3` under
`<prefix>reference-documents/` of the bucket, at the row's `storage_key`
(`yyyy/MM/dd/<uuid>.pdf|jpg|png`). An upload is streamed to a request temporary, hashed, checked
for `app.reference-documents.max-file-size-bytes` (default 50 MB) and for its signature, and only
then written to the store, before the short transaction that records it; the object is deleted again if
that transaction rolls back.

**`mime_type`** is `application/pdf`, `image/jpeg` or `image/png` (`ck_reference_documents_type`,
V64; V60 allowed PDF only). It is what the file's signature proved — `%PDF-` in the first 1,024
bytes, `FF D8 FF`, or the eight-byte PNG signature at offset 0 — never the declared type or the
file name, so a PNG named `nameplate.pdf` is stored and served as `image/png`. GIF, WebP and SVG
are refused (an SVG can carry script). The server never parses, renders or thumbnails a file.

<a id="record-delete-guard"></a>
## Field records are not deleted (V86)

Most foreign keys into `log_sheets` and `form_submissions` are `ON DELETE CASCADE`, so one `DELETE` took a round's readings, revisions,
history and attachment rows with it, without a word. The application never deletes a round or a submitted filing; since V86 the
database refuses it too, from anybody, the owner of the tables included (SQLSTATE `23001`):

| Statement | Answer |
|---|---|
| `DELETE` on `log_sheets` | refused for every row (`trg_log_sheets_keep`) |
| `DELETE` on `form_submissions` | refused unless the row is a `DRAFT`, which its author may discard (`trg_form_submissions_keep`) |
| `TRUNCATE` on either, also by `CASCADE` from another table | refused (`…_keep_all`) |
| any of them after `SET LOCAL app.record_purge = 'on'` in the same transaction | done |

It stops an accident, not somebody who means it. A delete that reaches the two tables by cascade is refused as well. A restore with
`pg_restore` is not affected: triggers are created after the data, and `--clean` drops tables instead of emptying them. `UPDATE` is not
touched. Tests and seeds that clean up set the flag (AGENTS.md #381).

## `log_sheets`

```sql
CREATE TABLE log_sheets (
    category_name character varying(255),
    category_id bigint REFERENCES log_sheet_categories(id),
    sheet_form_source character varying(20),
    sheet_form_updated_at bigint,
    sheet_form_filled_by_user_id bigint REFERENCES users(id) ON DELETE RESTRICT,
    sheet_form_data jsonb,
    sheet_field_definitions_snapshot jsonb,
    entry_schema JSONB,
    id                         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    template_id                BIGINT REFERENCES log_sheet_templates(id) ON DELETE RESTRICT,
    template_name              VARCHAR(255),
    scope_summary              VARCHAR(255),
    scan_mode                  VARCHAR(20) NOT NULL DEFAULT 'NFC',   -- V11
    operational_unit_id        BIGINT REFERENCES operational_units(id) ON DELETE RESTRICT,
    status                     VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    origin                     VARCHAR(20) NOT NULL DEFAULT 'MANUAL',
    assignee_user_id           BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    assignment_type            VARCHAR(30),
    assigned_by_user_id        BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    completed_by_user_id       BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    operator_name              VARCHAR(255),
    notes                      VARCHAR(4000),
    due_at                     BIGINT,
    assigned_at                BIGINT,
    claimed_at                 BIGINT,
    started_at                 BIGINT,
    completed_at               BIGINT,
    expired_at                 BIGINT,
    cancelled_at               BIGINT,
    submitted_at               BIGINT,
    round_key                  UUID NOT NULL DEFAULT gen_random_uuid(),   -- V92, this round and no other
    reopened_at                BIGINT,                               -- V91, with reopened_from
    reopened_from              VARCHAR(30),
    files_changed_at           BIGINT,                               -- V91, by trigger
    changed_at                 BIGINT GENERATED ALWAYS AS (...) STORED,   -- V91, below
    approved_at                BIGINT,
    approved_by_user_id        BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    synced_at                  BIGINT,
    draft_saved_at             BIGINT,
    draft_saved_by_user_id     BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    draft_source               VARCHAR(20),
    sync_status                VARCHAR(255),
    field_definitions_snapshot JSONB,
    field_overrides_snapshot   JSONB,                 -- V5
    created_at                 BIGINT,
    updated_at                 BIGINT,
    completed_at_reported      BIGINT,                -- V28: the tablet's completion claim, when refused as future
    client_clock_offset_ms     BIGINT,                -- V28: server − device, as the app measured it
    source_alarm_id            BIGINT REFERENCES alarms(id) ON DELETE SET NULL  -- V70: the alarm a custom round answers
);
CREATE INDEX idx_log_sheets_assignee_user_id    ON log_sheets (assignee_user_id);
CREATE INDEX idx_log_sheets_due_at              ON log_sheets (due_at);
CREATE INDEX idx_log_sheets_operational_unit_id ON log_sheets (operational_unit_id);
CREATE INDEX idx_log_sheets_status              ON log_sheets (status);
CREATE INDEX idx_log_sheets_unit_status         ON log_sheets (operational_unit_id, status);

-- "Completed but not yet reviewed" is the supervisor's queue, and it is a small slice of a
-- table that grows with every round ever run. Partial, so the index stays proportional to the
-- backlog rather than to the history.
CREATE INDEX idx_log_sheets_awaiting_approval   ON log_sheets (operational_unit_id, completed_at)
    WHERE status = 'SUBMITTED';

-- V70: the rounds raised from one alarm, for the alarm's page. Partial: almost every round has none.
CREATE INDEX idx_log_sheets_source_alarm        ON log_sheets (source_alarm_id, id)
    WHERE source_alarm_id IS NOT NULL;
```

**`source_alarm_id` (V70)** is set once, when a supervisor saves the custom-sheet dialog opened
from an alarm's «صدور لاگ‌شیت برای این تجهیز», and never changed (`updatable = false` on the
entity). It is the alarm the round was raised **in answer to**, not a claim about its assets: the
supervisor may add equipment or drop the alarm's own asset and the link stays. The save checks that
the actor sees the alarm (`AlarmService.requireVisible`); the alarm page lists the linked rounds the
viewer may open. Every other round — template-raised, an ordinary custom round, every round before
V70 — holds NULL and its page says nothing about alarms. `ON DELETE SET NULL` because alarms are not
deleted by the application; a hand repair that removes one leaves the round a round.

**`require_round_answers` (V79)** is copied from the template when the round is raised and never follows it
afterwards. On a custom round it is set beside the questions until the first answer
(`LogSheetRepository.setRequireRoundAnswers`). **`excuse_kind` / `excuse_state` (V79)** mirror the round's
current row in [`log_sheet_excuses`](#excuses-v79), both or neither, so that lists, reports and the tablet's bundle need no
join. Only the excuse module writes them, in the transaction that writes the row. `idx_log_sheets_expired_due`
(`due_at, operational_unit_id`, partial on `EXPIRED`) is how an event finds its rounds.

`status` ∈ `PENDING`, `ASSIGNED`, `IN_PROGRESS`, `SUBMITTED`, `APPROVED`, `VOIDED`, `EXPIRED`,
`CANCELLED`. `origin` ∈ `MANUAL`, `SCHEDULED`. `assignment_type` ∈ `SELF_CLAIMED`,
`SUPERVISOR_ASSIGNED`.

**`completed_at` is the tablet's word, held to one rule (V28, issue B-17).** The deadline is judged on
it, because a round walked before its deadline and delivered after it was done in time. From V28 a
`completedAt` lying further than `app.sync.device-clock-future-tolerance-ms` (5 minutes) into the
**server's** future is not stored: the receipt time is, as the latest moment the work can truly have
been finished, and the claim is kept in **`completed_at_reported`** (NULL whenever the stored time is
the one the tablet sent). `submitted_at` is held to the same rule. A time in the past is never moved
— an old completion is legitimate offline work, and the server cannot tell a slow clock from that.
**`client_clock_offset_ms`** is the correction the app itself applied to the time it sent (server
minus device, as it last measured; the PWA's `serverClock.ts`), NULL from an app too old to send it.
Both are evidence for a supervisor and are never used to recompute anything; both are written after
every completion, nulls included, and cleared by a reopen, so a round completed again never carries
the note of an earlier completion. The same two columns on `log_sheet_void_submissions` carry the
same facts for a refusal — which is where a fast clock shows, as a round refused as late. The
round's page and the void page say all of it in a sentence (`LogSheetViewHelper.clockOffsetNote`,
`reportedCompletionNote`, and `lateDeliveryNote` for a round that reached the server
`app.sync.late-delivery-notice-hours` (72) or more after its completion — computed from
`completed_at` and `synced_at`, no column of its own).

**`changed_at` (V91)** is when a finished round last changed in anything the integration API publishes, a generated column: the later of `updated_at` and
`files_changed_at` while the round is finished, `reopened_at` while it is open again, and `NULL` for a round that was never finished. `files_changed_at` is written by the
trigger `trg_round_file_change` on `attachments`, because files come and go in several places; `updated_at` is left alone, because a supervisor's page compares it.
`reopened_at` and `reopened_from` (the finished status it had) stay after the round is finished again. `idx_log_sheets_changed_at` and `idx_log_sheets_approved_at` serve
`window=UPDATED` and `window=APPROVED`.

**`approved_at` / `approved_by_user_id` (V4)** are the companion timestamp for `APPROVED`, set
and cleared with the status exactly as `completed_at`, `expired_at` and `cancelled_at` are for
theirs. The approver **may** be the same person as `completed_by_user_id`: on a small site the
supervisor often walks the round themselves, and forbidding it would only push people to complete
rounds under someone else's login.

A round reaches `APPROVED` from `SUBMITTED` and returns only to `SUBMITTED`; `void`, `reopen` and
`extend` all refuse it. Because the status carries the fact, **every condition asking "was this
round completed" has to accept two values** — see
[log-sheets.md § Approval](log-sheets.md#approval--the-review-step-after-completion) for the
build-failing guard that keeps that mechanical rather than remembered.

No backfill: existing `SUBMITTED` rows stayed `SUBMITTED`, because nobody approved them.

**`template_name` and `scope_summary` are copies, not joins.** Renaming a template must not
rewrite the history of rounds already run under the old name.

**`field_overrides_snapshot` (JSONB) freezes the per-asset bands beside them**, keyed by asset
id as a string, then by field key:

```json
{"4711": {"source": "RANGES_ONLY", "fields": {"Ampere": {"warning": {"min": 18, "max": 42}}}}}
```

It is a **delta, not a copy**: under `RANGES_ONLY` only the fields whose bands actually differ
from the class are carried, so an asset re-banded on one field of eleven costs one key. Inlining
whole definitions per asset would put 135 KB on a 47-entry sheet instead of about 11 KB — stored,
and sent on every bundle fetch, uncompressed. Under `FULL` the whole override map is carried,
because an addition or a removal cannot be expressed as a difference in bands.

The `source` is stored rather than inferred: the read side replays the override through the same
`AssetFieldResolver.applyAssetOverrides` the live path uses, and that behaves differently for the
two modes. Null means the sheet predates V5 and resolves exactly as it did then.

**A value the class has and the asset removed is carried as an explicit `null`.** The delta holds
the per-asset keys (`AssetFieldResolver.PER_ASSET_KEYS`: the four thresholds, `conditions` and
`entryRange`) of every field that differs from the class — and a key the asset cleared is written
as `"warning": null`, because replaying a delta that does not *mention* a key keeps the class's
value. Until 2026-11-15 it was simply left out, so an asset whose administrator had removed the
class's warning band, gate or limit had it back on every round raised for it: the asset screen
said «no band», the tablet, the stored severity and the alarm evaluation used the class's.
Rounds raised before that date keep the snapshot they were raised with (AGENTS.md #210).

**`field_definitions_snapshot` (JSONB) is the same principle applied to the form.** The sheet
carries the field definitions as they were when it was generated. Change a warning band today
and last month's sheet still renders and re-validates exactly as the operator saw it. Without
this, historical data would silently re-interpret itself every time an engineer adjusts a limit.

**`draft_saved_at` has two writers, and `draft_source` says which.** It means "partial values
were stored on this sheet without a submission", and until V4 only the panel's «ذخیره پیش‌نویس»
ever wrote it. A tablet now writes it too, on every progress push from a round being walked —
which is what makes an in-flight round visible to a supervisor at all. `draft_saved_by_user_id`
names who; `draft_source` ∈ `WEB`, `MOBILE`.

> **The distinction is load-bearing, and it is why the column was not simply reused unlabelled.**
> The expiry scheduler used to branch on `draft_saved_at IS NOT NULL` and auto-submit the round.
> That branch is gone ([jobs.md](jobs.md#log-sheet-expiry)) — but if a site ever wants it back it
> must come back for `WEB` only. A mobile round that has merely reported its progress has not
> been "saved for later" by anybody, and finalising it at the deadline would close a round the
> operator is still walking.

All three are cleared together — by `reopen` and by every completion path — so the panel can
never name somebody for a save that no longer exists.

**The separate timestamp columns are the audit trail in situ** — `claimed_at` and
`assigned_at` distinguish a round somebody picked up from one they were given; `expired_at`
and `cancelled_at` distinguish a deadline that passed from a decision somebody made.

**`idx_log_sheets_unit_status` is composite** because that is the supervisor dashboard's exact
query: this unit's sheets in this state.

**`idx_log_sheets_created_at` (V73)** serves every report that windows rounds by when they were
raised: the landing dashboard, compliance, and the overview's twelve-month trend, which asks once
per month. Without it each of those read the whole table, and the table is wide — the frozen
snapshots are stored in the row — so at 73,000 rounds a scan was 87 MB. The window that reports
use for *readings*, `COALESCE(completed_at, submitted_at)`, was tried as an expression index too
and left out: the queries write `(:from IS NULL OR … >= :from)`, so a generic plan cannot use it,
and under load it was never chosen (performance.md, «Five years at 40 rounds and 80 filings a
day»).

**`idx_log_sheets_status_finalized_at` is an expression index**, added by V3 for the third-party
integration API:

```sql
CREATE INDEX idx_log_sheets_status_finalized_at
    ON log_sheets (status, (COALESCE(completed_at, expired_at, cancelled_at)));
```

That COALESCE is "when did this sheet finish", and it is a different column per state — each
written exactly once, so the fallback chain is a fact about the lifecycle rather than a guess:
`completed_at` for `SUBMITTED`/`VOIDED` (every completion path writes it), `expired_at` for
`EXPIRED`, `cancelled_at` for `CANCELLED`. The expression matches
`LogSheetRepository.findExposableToIntegration` exactly, which is what lets one index serve both
its date-range filter and its ordering.

It is deliberately **not** partial on status. A partial index's predicate has to be *proved*
implied by the query, and PostgreSQL cannot prove that for a bound parameter list — the index
would simply never be used, silently.

The read pattern it serves is unlike anything else here: a tablet syncs the handful of sheets it
owns, while an integration asks "everything that finished between these two instants", possibly
every minute.

## `log_sheet_entries`

```sql
CREATE TABLE log_sheet_entries (
    id                BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    log_sheet_id      BIGINT REFERENCES log_sheets(id)    ON DELETE CASCADE,
    asset_id          BIGINT REFERENCES asset_entries(id) ON DELETE RESTRICT,
    asset_name        VARCHAR(255),
    nfc_tag_id        VARCHAR(255),
    nfc_serial        VARCHAR(255),
    sub_function_code VARCHAR(255),
    sub_function_tag  VARCHAR(255),
    class_id          BIGINT REFERENCES asset_classes(id) ON DELETE RESTRICT,
    form_data         JSONB,
    max_severity      VARCHAR(10),
    breached_fields   JSONB,
    breach_causes     JSONB,                                           -- V41: key -> why it breached, or null
    entry_source      VARCHAR(20),
    filled_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    created_at        BIGINT,
    updated_at        BIGINT,
    CONSTRAINT ck_log_sheet_entries_max_severity
        CHECK (max_severity IS NULL OR max_severity IN ('OK','WARNING','DANGER'))
);
CREATE INDEX idx_log_sheet_entries_asset_id     ON log_sheet_entries (asset_id);
CREATE INDEX idx_log_sheet_entries_log_sheet_id ON log_sheet_entries (log_sheet_id);
CREATE INDEX idx_log_sheet_entries_asset_read   ON log_sheet_entries (asset_id)
    WHERE max_severity IS NOT NULL;
CREATE INDEX idx_log_sheet_entries_breaches     ON log_sheet_entries (max_severity)
    WHERE max_severity IN ('WARNING','DANGER');
```

One row per asset on the round. `form_data` is the readings as `{fieldKey: value}`.

**`max_severity IS NOT NULL` is the exact test for "this entry carries a reading."**
`EntrySeverityEvaluator` sets it on every submit and nulls it when `form_data` is empty.
Counting rows instead of using this predicate is what once made the data-quality report claim
a 2% manual-entry rate when the truth was 67%, and show zero silent assets when 46 had gone
uninspected. Two of the four indexes exist to make that predicate cheap:

- `idx_log_sheet_entries_asset_read` — "when was this asset last actually read?"
- `idx_log_sheet_entries_breaches` — the exceptions report, which only ever wants the small
  minority of rows that breached.
- `idx_log_sheet_entries_filled` (V4) — `ON log_sheet_entries (log_sheet_id) WHERE max_severity
  IS NOT NULL`, behind the «پیشرفت» column: "how many of this round's assets carry a reading",
  asked for a whole page of sheets in one grouped query rather than one per row.

Both are partial, so they stay proportional to what is asked for rather than to the table.

`entry_source` ∈ `WEB`, `PWA_NFC`, `PWA_QR`, `PWA_MANUAL` — whether the reading was typed in the
office, taken after a successful chip scan, read from a QR label (V11), or entered by hand on the
tablet because the chip failed. The data-quality report is built on this distinction.

**`PWA_QR` is kept apart from `PWA_NFC` rather than folded into a single «scanned».** A chip read
can be checked against a hardware serial — that is what `nfcStrictSerialMatch` does — and a QR
code is a printed string with no hardware behind it, clonable by photocopier. A column that
merged them would have every report overstate what half its rows prove.

**The column is what the client reported, and the server never witnessed the scan.** That has
always been true of this column; it is restated here because `scan_mode` makes it easy to read
as enforcement. A client that lies about scanning can equally lie about which kind, so the
submit path takes `LogSheetEntryDto.entrySource` when present, falls back to the older
`manualEntry` boolean when it is not, and falls back again for an unrecognised value or for
`WEB` — a label, never a credential, and an operator's readings are not refused over it.

`nfc_tag_id`, `nfc_serial`, `sub_function_code`, `asset_name` are again **copies**: what the
sheet was generated against, so re-tagging an asset does not rewrite what an operator scanned.

## `log_sheet_fields`

```sql
CREATE TABLE log_sheet_fields (
    id           BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    template_id  BIGINT REFERENCES log_sheet_templates(id) ON DELETE CASCADE,
    log_sheet_id BIGINT REFERENCES log_sheets(id)          ON DELETE CASCADE,
    field_key    VARCHAR(255) NOT NULL,
    label        VARCHAR(255),
    data_type    VARCHAR(255),
    unit         VARCHAR(255),
    help_text    VARCHAR(500),
    required     BOOLEAN NOT NULL DEFAULT FALSE,
    validation   JSONB,
    sort_order   INTEGER,
    version      INTEGER,
    deleted      BOOLEAN NOT NULL DEFAULT FALSE,
    created_at   BIGINT,
    updated_at   BIGINT,
    CONSTRAINT ck_log_sheet_fields_one_owner
        CHECK ((template_id IS NOT NULL) <> (log_sheet_id IS NOT NULL))
);
CREATE UNIQUE INDEX ux_log_sheet_fields_template_key_lower
    ON log_sheet_fields (template_id, lower(field_key)) WHERE template_id IS NOT NULL;
CREATE UNIQUE INDEX ux_log_sheet_fields_sheet_key_lower
    ON log_sheet_fields (log_sheet_id, lower(field_key)) WHERE log_sheet_id IS NOT NULL;
```

**A question that belongs to the round, not to an asset** (V9) — «آیا همه لوله‌ها بازدید شد؟»,
asked once per sheet rather than once per pump. Structurally a `field_definitions` row with a
different owner, which is why `FieldValidationSupport`, `FormDataValidationSupport`,
`FieldDefinitionSnapshot` and the fill controls all take it unchanged.

**Exactly one owner, and the database says so.** A row owned by both a template and a sheet would
be asked twice on one round and edited from two pages, and neither failure announces itself.

**The two unique indexes are partial on *which owner column is populated*, never on `deleted`.**
That distinction is the whole of [roadmap §23](roadmap.md): a partial-on-deleted index allows two
definitions of one key — one switched off, one new — and a stored answer then belongs to neither
in particular. The consequence is intended: after switching a question off, that key cannot be
*created* again, it must be switched back **on**.

`data_type` is **the full list** since V10 — including `image`, `audio`, `video` and `location`.
V9 narrowed it to the six non-media types for two reasons that both ended: `attachments.asset_id`
was NOT NULL, so a round-level photo had nowhere to live, and the web form's coordinate pairing
had no round-level twin. V10 made that column nullable and
`normaliseWebSheetFormValues` pairs the coordinate, so `FieldDataTypes.isValidFor` is now the
same list for both owners. This matters more than it sounds: an area inspection's *evidence is
the photograph*, so an asset-less round with no media types would have been a form that could not
record what it was for.

**`validation.scan` — a field filled from a label instead of a keyboard.** A `text` or `number`
field may declare `{"scan": {"sources": ["QR","BARCODE"], "manual": true}}`: which readers may
fill it, and whether typing is still allowed. It lives in `validation` rather than in a column of
its own because that blob is already per field, already frozen into
`field_definitions_snapshot`, already carried to the device in the bundle and already inherited
through the class → sub-class → per-asset chain — a column would have to be threaded through all
four and would buy nothing.

`manual` is **stored only when it is false**, because true is what every reader applies to a
missing or malformed key: a label in a plant is scratched, greasy, behind glass or missing, and a
field that can only be scanned is a round that cannot be finished. The editor posts it through a
separate `_scanManual` marker rather than a same-named hidden field, because Spring binds the
**first** of two values for one parameter — see AGENTS.md #171, which is the bug that made the
checkbox unsettable for its first release.

**It is not the round's `scan_mode`**, and conflating them is the mistake the two types exist to
prevent: `scan_mode` says how an operator reaches an *asset*, this says how one *question* may be
answered on an asset they already have open. A `NONE` round can still hold a field that wants a
barcode. A value read off a label is stored as the same string the operator would have typed, in
the same key, so nothing downstream — the merge, the submission, the reports, the export —
changed at all; and it never touches `entry_source`, which records how the entry was reached.

`manual` defaults to **true** and is stored only when false. Every unreadable shape resolves to
"not scannable, and you may type", because the opposite default turns a malformed blob into a
form nobody in a plant can complete.

`required` is written by the editor and honoured by the validator — **and judged on exactly one
request**: `POST /log-sheets/{id}/sheet-form/draft`, the round-level form's own save button. It is
*not* judged on the web draft, the web completion, the tablet's final submission or a progress
push, and that is the rule rather than an omission. A required question that could refuse a
submission would hold up a day's readings over an answer the operator can still supply, with no
way to resolve it while standing at the equipment. Enforced where somebody is answering these
questions and nowhere else, `required` is help instead of an obstruction — and switching it on
needs no rollout window at all. See `LogSheetService.validateSubmittedSheetForm`.

**A hard delete is refused once any answer names the key** — `isTemplateFieldKeyAnswered` over
that template's own rounds, `isSheetFieldKeyAnswered` over the one round for a sheet-owned
question, both reading `log_sheets.sheet_form_data` and `log_sheet_revisions.form_data`. A
sheet's frozen snapshot deliberately does not count — see the same rule on `field_definitions`.

**`log_sheet_id` got its writer in V10.** A template-raised round inherits its questions and
freezes them at generation; a **custom** sheet has no template, so it owns them directly, through
five endpoints under `/log-sheets/{id}/fields` that render the same page as the template editor.
Four rules guard every write, and each closes one way an edit could re-describe work already
done (`CustomLogSheetService.canEditOwnQuestions`):

| Rule | Why |
|---|---|
| A **custom** sheet only | A template-raised round already has an owner for its questions; a second editor would be two owners of one list |
| **Not terminal** | A finished round has been delivered. Covers a voided or cancelled round with no answers at all: it is still over |
| **Not yet frozen** | A custom sheet resolves its questions *live* until the first answer, and freezes them at that moment. After the freeze an edit here could not reach the round, so it is refused honestly rather than accepted and ignored |
| **A unit the actor may raise custom rounds for** | The permission reaches every supervisor; the unit narrows it to their own plant, checked by the same helper `createCustom` uses |

**A custom sheet freezes its own questions at the first answer**, from the very list that answer
was validated against (`LogSheetService.freezeOwnQuestionsIfCustom`, which hands
`LogSheetFieldService.freeze` the already-resolved definitions rather than re-reading the table).
Re-reading would open a window in which the accepted keys and the stored description came from
two different reads of an editable list. There remains one bounded gap, recorded rather than
hidden: a device that downloaded the round, had its questions edited behind it, and then answered
offline will lose an answer whose **key** was renamed in that window — relabelling is safe, and
the editor closes the moment any answer lands.

## `log_sheet_revisions`

```sql
CREATE TABLE log_sheet_revisions (
    id                    BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    log_sheet_id          BIGINT NOT NULL REFERENCES log_sheets(id) ON DELETE CASCADE,
    form_data             JSONB  NOT NULL,
    recorded_by_user_id   BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    recorded_at           BIGINT,
    superseded_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    superseded_at         BIGINT NOT NULL,
    superseded_source     VARCHAR(20),
    sheet_status          VARCHAR(30),
    CONSTRAINT ck_lsr_superseded_source
        CHECK (superseded_source IS NULL OR superseded_source IN ('WEB','MOBILE','SERVER'))
);
CREATE INDEX idx_lsr_sheet ON log_sheet_revisions (log_sheet_id, id DESC);
```

**What a correction to the round-level answers replaced** (V9). The sheet-level twin of
`log_sheet_entry_revisions`, keeping its three properties: append-only, holds the **old** value,
and writes nothing on a first fill.

**A sibling table rather than a nullable FK on the existing one.** What is worth sharing is the
renderer, and `form-data-display :: tableRevision` is already owner-agnostic — it takes a bare map
and a bare definition list. Making `log_sheet_entry_revisions.log_sheet_entry_id` nullable instead
would make every existing query say which kind of row it means, and `findForSheetByEntryId` groups
**by that id**, so sheet-level rows would land under a null key in a map the detail page reads by
entry id.

No `entry_source` — nobody scans a tag to answer a round-level question. No `attachment_snapshot`
— this release allows no attachment types at sheet level. Both are one nullable column if that
changes.

<a id="reading-decisions-table"></a>
## `log_sheet_reading_decisions` (V87)

A supervisor's decision about which reading of one asset stands ([log-sheets.md](log-sheets.md#reading-decisions)).
Append-only, and it holds **no reading**: what stands is in `log_sheet_entries`, what gave way is the revision
`removed_revision_id`, and what replaced it came from `source_revision_id` (`RESTORE`) or `source_submission_id` (`TAKE`).
`ck_reading_decisions_kind` lets each kind name only the source it has; a reason is never blank.

**There is no «rejected» column anywhere.** An asset is rejected while its row is empty and its newest decision is
`REJECT`. A flag would have to be cleared by every path that writes a reading, and the one that forgot would hide
a valid reading. For the same reason a rejected reading leaves the row instead of being marked in it.

`idx_reading_decisions_entry` serves the asset's page, `idx_reading_decisions_sheet` the round's page, the bundle and
the alarm evaluation. A round in which every asset was read and nothing decided asks only the second.

## `log_sheet_entry_revisions`

```sql
CREATE TABLE log_sheet_entry_revisions (
    id                    BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    log_sheet_entry_id    BIGINT NOT NULL REFERENCES log_sheet_entries(id) ON DELETE CASCADE,
    log_sheet_id          BIGINT NOT NULL REFERENCES log_sheets(id)        ON DELETE CASCADE,
    asset_id              BIGINT REFERENCES asset_entries(id) ON DELETE RESTRICT,
    form_data             JSONB NOT NULL,
    max_severity          VARCHAR(10),
    breached_fields       JSONB,
    breach_causes         JSONB,
    entry_source          VARCHAR(20),
    recorded_by_user_id   BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    recorded_at           BIGINT,
    superseded_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    superseded_at         BIGINT NOT NULL,
    superseded_source     VARCHAR(20),
    sheet_status          VARCHAR(30),
    attachment_snapshot   JSONB,
    reading_created_at    BIGINT,          -- V87: created_at of the replaced reading; null on older rows
    CONSTRAINT ck_lser_max_severity      CHECK (max_severity IS NULL OR max_severity IN ('OK','WARNING','DANGER')),
    CONSTRAINT ck_lser_entry_source      CHECK (entry_source IS NULL OR entry_source IN ('WEB','PWA_NFC','PWA_MANUAL')),
    CONSTRAINT ck_lser_superseded_source CHECK (superseded_source IS NULL OR superseded_source IN ('WEB','MOBILE','SERVER'))
);
CREATE INDEX idx_lser_entry ON log_sheet_entry_revisions (log_sheet_entry_id, id DESC);
CREATE INDEX idx_lser_sheet ON log_sheet_entry_revisions (log_sheet_id);
```

**Where a reading goes when a correction replaces it** (V4). Until this table existed, a
supervisor reopening a delivered round and editing an entry destroyed the operator's measurement
with no trace: the row kept the new value, and `entry_source`, `filled_by_user_id` and
`updated_at` all moved to the supervisor — attribution standing over a value nobody could see any
more.

It could not have been covered by `audit_log`. `LogSheetEntry` is in
`AuditEntitySupport.EXCLUDED_TYPES`, and even if it were not, `auditFields()` skips every
Map/Collection field, so `form_data` would never appear in a diff. Auditing the entity is also the
wrong shape: a mobile submit saves every entry on the sheet — up to 300 — on every push, which is
the volume problem that put `ImportJob` on that exclusion list. `LogSheetEntryRevision` is on it
too, for the opposite reason: it *is* the trail.

**`form_data` holds the value that was REPLACED, not the new one.** The current value is always in
`log_sheet_entries`, so an entry's full history is its revisions in `id` order followed by the
entry itself — no duplication, and no ambiguity about which end is current. Same reasoning as
`asset_status_change_requests.applied_old_status`: what a change actually replaced is the value
worth keeping, because it is the only one that cannot be read anywhere else.

**Filling an empty entry writes no row.** Nothing was replaced. A row exists only where a
non-empty answer was genuinely overwritten, so a normal round produces none at all and the table
grows with corrections rather than with readings. One writer —
`LogSheetEntryRevisionService.recordSupersededValue` — called from the three paths that mutate
`form_data` (mobile submit, mobile progress, web fill), each gated on the same `formDataChanged`
flag that decides re-attribution. Tying the two together is deliberate: an entry whose authorship
moved without a history row, and a row written for a save that changed nothing, are each a lie of
their own kind.

`recorded_at` is the **device** time of the replaced reading (the entry's own `updated_at`) — when
somebody was standing at the equipment. `superseded_at` is server time, because that is a fact
about the correction rather than about a measurement.

`ON DELETE CASCADE` from both parents: this is part of the sheet's record, not an independent fact
about the plant. It is **not** covered by `AuditRetentionService` — that purges audit noise, and
this is field data.

Rendered on the sheet's page as a «مقادیر پیشین» panel under each corrected asset, collapsed by
default and absent entirely where nothing was replaced.

### `attachment_snapshot` — what a photo was, after it is gone (V4)

The superseded `form_data` holds attachment **ids**, and `AttachmentService.delete` removes the
row and the file outright. So an id kept here resolves to nothing afterwards, and the history
panel could only ever say «فایل پیوست در دسترس نیست» — which cannot distinguish *a photo was
deleted here* from *the file is missing from storage*, and says nothing about what the evidence
was. That is precisely the case a reviewer is reading the panel to judge.

Shape — one entry per attachment id the replaced value referenced:

```json
{
  "9f1c…": {
    "kind": "AUDIO", "mimeType": "audio/webm",
    "sizeBytes": 40960, "durationMs": 20000,
    "width": null, "height": null,
    "uploadedAt": 1750000000000, "createdByUserId": 12
  }
}
```

**Written at revision time**, because by the time anybody reads the history the rows it describes
may be gone. **Null when the replaced value referenced no attachments** — the overwhelming
majority; a column of empty objects on every numeric correction would be pure noise in the one
table whose readability is the point. An id whose row was **already** missing is skipped rather
than recorded as an empty entry: this revision is not the place that lost it.

**The bytes are still gone.** Keeping those means soft-deleting attachments and owning a
disk-retention story, which is a larger change deliberately not taken on. What this buys is a
record that can say "a 20-second voice note recorded by X at 08:15 was removed" — enough to decide
something.

On the page, such an attachment renders through `form-data-display :: tableRevision` as a muted,
struck-through «حذف‌شده» chip carrying its kind, size and duration. It is deliberately **not** a
link and **not** an `<img>`: a thumbnail pointing at a 404 is worse than a description. A live
attachment still present wins over the snapshot — a correction that merely detached a photo from a
field left bytes that can still be opened.

## `log_sheet_action_log`

```sql
CREATE TABLE log_sheet_action_log (
    id               BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    log_sheet_id     BIGINT NOT NULL REFERENCES log_sheets(id) ON DELETE CASCADE,
    action           VARCHAR(30) NOT NULL,
    actor_user_id    BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    from_user_id     BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    to_user_id       BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    source           VARCHAR(20),
    action_at        BIGINT NOT NULL,
    recorded_at      BIGINT NOT NULL,
    client_action_id VARCHAR(255),
    payload_hash VARCHAR(64),
    accepted_replay_key VARCHAR(255),
    comment          VARCHAR(1000),
    CONSTRAINT uk_lsal_client_action_id UNIQUE (client_action_id)
);
CREATE INDEX idx_lsal_log_sheet_id ON log_sheet_action_log (log_sheet_id);
```

`action` ∈ `GENERATE`, `CLAIM`, `RELEASE`, `ASSIGN`, `REASSIGN`, `TAKEOVER`, `EXTEND`,
`ADMIN_REOPEN`, `VOID`, `UNVOID`, `CANCEL`, `START`, `COMPLETE`, `SUBMIT`, `EXPIRE`, `SUPERSEDE`, and since V79
`ACCEPT_SUBMISSION`, `EXCUSE_REQUEST`, `EXCUSE_APPROVE`, `EXCUSE_REJECT`, `EXCUSE_WITHDRAW`, V87 `READING_DECISION`, and V89
`EXTERNAL_REQUEST` (a request to another system: asked, answered, resent).
`source` ∈ `WEB`, `MOBILE`, `SERVER`.

**`action_at` vs `recorded_at` is the offline-first distinction that matters most here.**
`action_at` is when the operator did it, on the tablet, possibly with no network.
`recorded_at` is when the server heard about it. A round claimed at 08:00 and synced at 14:00
must report 08:00.

**`uk_lsal_client_action_id` is the idempotency key.** The tablet generates it. A sync that
times out and retries writes the action once — the unique constraint is what makes replay
safe, and it is the reason a flaky link does not produce duplicate history.

## `log_sheet_void_submissions`

```sql
CREATE TABLE log_sheet_void_submissions (
    id                   BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    log_sheet_id         BIGINT NOT NULL REFERENCES log_sheets(id) ON DELETE CASCADE,
    submitted_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    completed_at         BIGINT,
    synced_at            BIGINT,
    reason               VARCHAR(255),
    payload              JSONB,
    sheet_form_data      JSONB,         -- V14: the round's own answers, as sent; NULL = carried none
    late_progress        BOOLEAN NOT NULL DEFAULT FALSE,  -- V25
    payload_hash         VARCHAR(64),                     -- V26: SHA-256 of the canonical content
    completed_at_reported  BIGINT,                        -- V28: the tablet's claim, when it lay in the future
    client_clock_offset_ms BIGINT,                        -- V28: the clock correction the app applied
    origin               VARCHAR(10) NOT NULL DEFAULT 'REFUSED',  -- V79: or DISPLACED
    accepted_at          BIGINT,                          -- V79: all three or none
    accepted_by_user_id  BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    accept_reason        VARCHAR(1000),
    displaced_round      JSONB                            -- V79: on a DISPLACED row only
);
CREATE INDEX idx_lsvs_log_sheet_id ON log_sheet_void_submissions (log_sheet_id);
-- V25: at most one late-progress row per (sheet, operator); V79: an accepted one is finished.
CREATE UNIQUE INDEX ux_lsvs_late_progress_per_user
    ON log_sheet_void_submissions (log_sheet_id, submitted_by_user_id) WHERE late_progress AND accepted_at IS NULL;
-- V26: what one person left on one sheet — the dedupe and the cap read through it.
CREATE INDEX idx_lsvs_sheet_submitter
    ON log_sheet_void_submissions (log_sheet_id, submitted_by_user_id);
```

**Where a rejected submission goes instead of being dropped.** When a tablet syncs a round
the server will not accept — the sheet expired, was cancelled, or was already submitted by
somebody else — the entire payload is preserved here rather than discarded. The operator did
the work; refusing to store it would destroy real field data because of a timing problem.

`payload` is the per-asset half of the submission as it arrived — one element per asset — and
**`sheet_form_data` (V14) is the other half: the round's own answers**, exactly as sent, NULL when
the submission carried none. Until V14 the void path read only `dto.getEntries()`, so those
answers arrived and were discarded; on an asset-less round that was everything the operator did
(roadmap §34). They are a column of their own, not an element of `payload`, because both readers
of `payload` — the review page and the attachment protection — iterate it as assets. Both now
read `sheet_form_data` too: the review page shows it as «پرسش‌های این کار», and a round-level
photo it names is never reclaimed as a leftover. A supervisor can review the submission and, if it
should stand, make it the main one (V79, [log-sheets.md](log-sheets.md#accept-submission)).

**`origin` (V79).** `REFUSED` is what a tablet sent and the round did not take. `DISPLACED` is the round's own
submission, copied here whole when a supervisor accepted another one over it; `displaced_round` holds the
round's columns that described it (operator name, submit time, who answered the round's questions). The server writes such a row
itself, so its authorship and signatures are trusted, and it does not count towards the per-person limit
below. `accepted_at` is set once and never cleared.

**Since V25 every refusal on the submit path lands here** (issue B-01): a round finished after
`due_at` used to be answered `EXPIRED` and stored nowhere. The submit answer now says `kept: true`
whenever a row was written. A row is written only for somebody with a claim on the sheet (B-04 §1 —
`canView`, or `everHeldBy`), and a replayed `client_action_id` already recorded on the `SUPERSEDE`
row writes no second one (B-03).

**What one person can leave on a sheet is bounded (V26, issue B-04 §2–§3).** `payload_hash` is the
SHA-256 of the submission's content — the per-asset payload and the round's answers, serialised
with map keys sorted (`VoidPayloadFingerprint`), so the same content always hashes the same. A
refused submission whose hash matches one this person already has on this sheet writes nothing:
the existing row's `synced_at` moves and the answer is `kept: true` (a tablet re-queuing the same
completion under a new key after an extension it missed). Past
`LogSheetService.MAX_KEPT_SUBMISSIONS_PER_PERSON` (**5**) *different* refused submissions by one
person on one sheet, the next is answered with its outcome and **`kept: false`** and written
nowhere — said explicitly because `SUPERSEDED`/`CANCELLED` have implied "kept" since V14, and a
tablet that inferred it would treat its only copy as delivered (PWA issue P-05). Late-progress rows
are not counted (there is one per person by construction). A submission naming an asset the round
does not have is refused (`ERROR`) and not kept. NULL `payload_hash`: written before V26, or the
content could not be serialised — such rows never match, which only ever costs one extra row.

**`late_progress` (V25, issue B-02)** marks the other kind of row: readings of an **unfinished**
round that arrived as progress after the deadline. Not applied to the round; kept, one row per
(sheet, operator) and updated in place on every re-send — the payload merged by asset, the round's
answers merged by key, `completed_at` the latest device edit time among them, `synced_at` the
server time, reason `Arrived after the deadline (unfinished round).` The partial unique index makes
"one row" hold under two pushes racing from the same tablet (the loser's per-item transaction
fails and the device retries next pass, finding the row). Every existing reader treats it like any
other void row: the review page (labelled «پس از مهلت رسید — راند ناتمام»), the attachment
protection, and every exclusion from live-round readers.

<a id="excuses-v79"></a>
## Excuses of rounds (V79)

Four tables; the columns are in the appendix, the behaviour in [log-sheets.md](log-sheets.md#excuses).

| Table | One row is | Worth knowing |
|---|---|---|
| `log_sheet_excuses` | why one round was not done (`NOT_DONE`) or was finished in part (`UNFINISHED`), and the verdict | `ux_excuses_current`: one row per round that is not `WITHDRAWN`. `ux_excuses_client_action`: a repeated delivery is one request. `assets_total`, `assets_read` and `last_reading_at` are the evidence as it was when somebody asked. `withdrawn_by_user_id` is set only when a person took it back, and an event leaves such a round alone from then on |
| `log_sheet_excuse_events` | something that stopped whole units: title, reason, `[from_at, to_at]`, whether it suspends generation | cancelled, never deleted |
| `log_sheet_excuse_event_units` | one unit an event covers | resolved when the event is recorded, sub-units included, so a later change of the unit tree does not move an old storm |
| `log_sheet_excuse_skipped_runs` | one scheduled round that was not raised because an event suspended generation | unique on (template, occurrence) |

A round is deleted only by hand; its excuses go with it. People are `ON DELETE RESTRICT`, as everywhere a name is evidence.

---

# 6. Media

## `attachments`

```sql
CREATE TABLE attachments (
    id                 VARCHAR(36) PRIMARY KEY,
    log_sheet_id       BIGINT REFERENCES log_sheets(id) ON DELETE CASCADE,          -- nullable since V29
    form_submission_id BIGINT REFERENCES form_submissions(id) ON DELETE CASCADE,    -- V29
    asset_id           BIGINT REFERENCES asset_entries(id) ON DELETE RESTRICT,
    field_key          VARCHAR(255) NOT NULL,
    line_row_id        VARCHAR(64),             -- V39: one row of a form line group; null otherwise
    line_column_key    VARCHAR(100),            -- V39: the image column inside that row
    kind               VARCHAR(10)  NOT NULL,
    mime_type          VARCHAR(100) NOT NULL,
    size_bytes         BIGINT NOT NULL,
    sha256             VARCHAR(64),
    width              INTEGER,
    height             INTEGER,
    duration_ms        BIGINT,
    storage_key        VARCHAR(255) NOT NULL,
    uploaded_at        BIGINT NOT NULL,
    created_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    void_submission_id BIGINT REFERENCES log_sheet_void_submissions(id)
                              ON DELETE CASCADE,                -- V15: evidence for one void
    CONSTRAINT uk_attachments_storage_key UNIQUE (storage_key),
    CONSTRAINT ck_attachments_kind CHECK (kind IN ('IMAGE','AUDIO','VIDEO')),
    verification_check_id BIGINT REFERENCES form_verification_checks(id)
                              ON DELETE RESTRICT,               -- V75: a stage photograph's lookup
    verification_use_id   BIGINT REFERENCES form_verification_uses(id)
                              ON DELETE RESTRICT,               -- V75: the use that claimed it
    verification_stage    VARCHAR(100),                         -- V75
    CONSTRAINT ck_attachments_one_owner
        CHECK (num_nonnulls(log_sheet_id, form_submission_id, verification_check_id) = 1), -- V75
    CONSTRAINT ck_attachments_verification_shape                                    -- V75
        CHECK (verification_check_id IS NOT NULL
               OR (verification_use_id IS NULL AND verification_stage IS NULL)),
    CONSTRAINT ck_attachments_void_needs_log_sheet
        CHECK (void_submission_id IS NULL OR log_sheet_id IS NOT NULL)              -- V29
);
CREATE INDEX idx_attachments_log_sheet_id  ON attachments (log_sheet_id);
CREATE INDEX idx_attachments_asset_field   ON attachments (log_sheet_id, asset_id, field_key);
CREATE INDEX idx_attachments_sheet_field   ON attachments (log_sheet_id, field_key)
    WHERE asset_id IS NULL;                                     -- V10
CREATE INDEX idx_attachments_form_submission_id ON attachments (form_submission_id)
    WHERE form_submission_id IS NOT NULL;                       -- V29
CREATE INDEX idx_attachments_form_field ON attachments (form_submission_id, field_key)
    WHERE form_submission_id IS NOT NULL;                       -- V29
CREATE INDEX idx_attachments_verification_use ON attachments (verification_use_id)
    WHERE verification_use_id IS NOT NULL;                      -- V75
CREATE INDEX idx_attachments_verification_unclaimed ON attachments (verification_check_id, uploaded_at)
    WHERE verification_check_id IS NOT NULL AND verification_use_id IS NULL;   -- V75
```

**V29 — form submissions as a second owner.** Exactly one of `log_sheet_id` / `form_submission_id`
is set. Void evidence remains log-sheet-owned.

**V75 — a lookup as a third owner.** A photograph taken in a stage after a lookup belongs to the
lookup (`verification_check_id`), with `log_sheet_id` and `form_submission_id` both empty, so every
reader that finds a filing's or a round's attachments by those columns never sees it. A use claims
it by setting `verification_use_id`; an unclaimed one is the uploader's to delete and the sweep's
to remove after the grace period. The `field_key` is the stage field's key (`f1`, …).

### `form_definitions` (V29)

Ad-hoc forms (carrier 3). ADMIN authors; not a log-sheet template.

```sql
CREATE TABLE form_definitions (
    id, code UNIQUE(lower), title, description, active,
    created_at, updated_at, created_by_user_id
);
CREATE TABLE form_definition_units (
    form_definition_id, operational_unit_id, PRIMARY KEY (…)
);  -- allowed filing units (reporter_unit_id; subject mirrors reporter)
CREATE TABLE form_fields ( … same columns as log_sheet_fields … );
CREATE UNIQUE INDEX ux_form_fields_form_key_lower ON form_fields (form_definition_id, lower(field_key));
-- NON-partial on deleted (§23)
CREATE TABLE form_submissions (
    id, form_definition_id, status DRAFT|SUBMITTED|APPROVED|VOIDED,  -- V30
    reporter_unit_id, subject_unit_id,  -- on every write path: subject_unit_id = reporter_unit_id
    form_data, field_definitions_snapshot,  -- freeze on first draft
    reported_by_user_id, reported_by_name, source, history_position,  -- V37 unique (reporter, position)
    local_id, client_action_id UNIQUE, draft_client_action_id,
    last_saved_by_user_id, last_saved_by_name,  -- V35: nullable FK (ON DELETE RESTRICT), partial index idx_form_submissions_last_saved_by, display name at save
    created_at, updated_at, submitted_at,
    approved_at, approved_by_user_id,       -- V30
    synced_at, device_time_at,
    follow_up_unit_id → operational_units RESTRICT,  -- V92
    awaiting_asset BOOLEAN NOT NULL DEFAULT FALSE    -- V92
);
CREATE TABLE form_submission_action_log (   -- V30 review; REOPEN V31; SUBMIT V33
    id, form_submission_id, action APPROVE|UNAPPROVE|VOID|UNVOID|REOPEN|SUBMIT|EXTERNAL_REQUEST (V89)|IDENTIFY_ASSET (V92),
    source, actor_user_id, action_at, recorded_at, comment,
    client_action_id  -- V36 unique non-null SUBMIT receipt
);
CREATE TABLE form_history_counters (reporter_id PRIMARY KEY, position); -- V37
CREATE TABLE form_submission_removals (     -- V85: a deleted filing, at its place in the author's feed
    reporter_id, history_position,  -- PRIMARY KEY; the same counter as form_submissions.history_position
    submission_id, local_id, removed_at
);
CREATE TABLE form_submission_revisions (    -- V31, twin of log_sheet_revisions; attachment_snapshot V33
    id, form_submission_id, form_data,
    recorded_by_user_id, recorded_at,
    superseded_by_user_id, superseded_at, superseded_source,
    submission_status,
    attachment_snapshot   -- JSONB, optional (V33)
);
```

**Approval and number lookup (V74).** `form_definitions` gained `approval_policy` (VARCHAR(16),
NOT NULL, default `OPTIONAL`) and `verification_profile` (JSONB, null = no lookup; allowed only
with `REQUIRED`). The profile is a closed object written only by `FormVerificationProfile.toStored`:
`numberMode` (`FILING_ID`/`FIELD`), `numberField`, `validFromField`, `validUntilField`, `methods`
(`TYPED`/`QR`/`BARCODE`/`NFC`), `displayFields`, `stages` (V75; at most 8, each `{label, once,
requires, closes, fields:[{key, label, type, required, options, list}]}` — `type` from the closed
`VerificationStage.FIELD_TYPES`, widened on 2026-12-20 with no migration to `lookup`, `lookupmulti`
(`list` = the reference list's code), `asset`, `video`, `audio` and `signature`; V74 wrote
`useActions`, a list of labels, which is still read as stages without fields), `afterExpiry`
(`SHOW`/`HIDE`) and `verifierUnitIds`.

**Where it is filed and who approves (V76).** `tablet_filing_allowed` (BOOLEAN NOT NULL DEFAULT
TRUE) — false means the mobile API refuses a new filing of the form; `approval_by_filer_allowed`
(BOOLEAN NOT NULL DEFAULT TRUE) — false restores V74's four eyes on a `REQUIRED` filing. Neither is
frozen onto `form_submissions`: both are read when a filing is started and when it is approved. V76
set `tablet_filing_allowed = FALSE` on every form that had a `verification_profile`.

**The follow-up unit, and equipment nobody recognised (V92).** `form_definitions.follow_up_unit_field` is the key of a field of type `unit`; null, the default, means a
filing is seen as before. At final submit the server copies the unit of that answer to `form_submissions.follow_up_unit_id`, and a reopen clears it, so changing the
setting never opens or closes an older filing. `idx_form_submissions_follow_up` and `idx_form_submissions_form_follow_up` are partial, because most filings have none.
`awaiting_asset` is true while an equipment answer of a final filing has only its raw code or tag; `idx_form_submissions_awaiting_asset (submitted_at DESC, id DESC)
WHERE awaiting_asset` holds the list. V92 found the existing ones in the answers once; a list never reads `form_data`.

**What a stage stores (`form_verification_uses.stage_values`).** By field key, in the form's own
value shapes: a time as epoch ms, a number as a decimal, a choice as its text, a reference-list
answer as `{code, label, state}` (a list of them for `lookupmulti`, labels from the list at
recording), an asset as `AssetValues.resolved` (`assetId`, `code`, `label`, `tag`, `classId`,
`positionId`, `captureMethod`, `resolution`), and a file field (photograph, video, sound, signature)
as the claimed attachment ids — the rows themselves carry `kind` (`IMAGE` for a photograph and a
drawn signature, `VIDEO`, `AUDIO`) and `field_key`. `stage_fields` keeps `{key, label, type, list}`
as the stage was then, and for a number with limits also `validation` (its entry range and bands) and `severity` (`OK`, `WARNING`,
`DANGER`), judged once at recording ([forms.md](forms.md#stage-limits)). In the profile a stage may carry `blockedAfterDanger`, the
label of an earlier stage. A stored profile that no longer
makes sense (no number field, no method) parses as no profile, so the lookup answers «یافت نشد»
rather than guessing.

`form_submissions` gained, all null on a draft and before V74:

| Column | Written | Meaning |
|---|---|---|
| `approval_policy` | at final submit | the form's policy then; null reads as `OPTIONAL` |
| `verification_number` | at final submit (after the first save for `FILING_ID`) | the number as written, ≤ 64 characters, never cut |
| `verification_key` | with the number | `VerificationNumbers.key` of it; `ck_form_submissions_verification_pair` keeps the two together |
| `verification_valid_from` / `_until` | at final submit | epoch ms; `ck_form_submissions_verification_window` keeps from < until |
| `verification_closed_at` / `_by_use_id` | by a closing stage's use (V75) | server time and the use; `ck_form_submissions_verification_closed` keeps the two together. Every later lookup answers `CLOSED` |

`ux_form_submissions_verification_key (form_definition_id, verification_key) WHERE
verification_key IS NOT NULL` is **not** restricted by status: a voided filing keeps its number
for ever. `idx_form_submissions_awaiting_approval (subject_unit_id, submitted_at, id) WHERE status
= 'SUBMITTED' AND approval_policy = 'REQUIRED'` serves «در انتظار تأیید».

```sql
CREATE TABLE form_verification_checks (     -- V74: one row per lookup
    id, checked_at, user_id → users RESTRICT,
    method TYPED|QR|BARCODE|NFC,
    verdict VALID|NOT_YET_VALID|EXPIRED|PENDING_APPROVAL|UNDER_REVISION|REVOKED|CLOSED (V75)|NOT_FOUND|OUT_OF_SCOPE|AMBIGUOUS,
    form_definition_id, form_submission_id   -- both nullable, RESTRICT; never the typed text
);
CREATE TABLE form_verification_uses (       -- V74: «استفاده شد»
    id, form_submission_id RESTRICT, check_id → form_verification_checks RESTRICT (nullable),
    used_by_user_id RESTRICT, used_by_name, used_at,   -- server time
    action_label VARCHAR(100), note VARCHAR(1000),   -- the stage's label (V75)
    client_action_id VARCHAR(100), UNIQUE (used_by_user_id, client_action_id),
    stage_values JSONB,   -- V75: {key: value}, normalised by VerificationStage.normalise
    stage_fields JSONB    -- V75: [{key, label, type}] as the stage stood, so a later edit never relabels it
);
```

The audit records the verdict as judged (`OUT_OF_SCOPE`, `EXPIRED` under `afterExpiry=HIDE`), not
the one answered. Both tables grow by lookups: at a few hundred checks a day they stay small for
many years; nothing prunes them.

**Ownership for VIEW / review (V30 / V31).** `subject_unit_id` remains the unit-scope axis — the
same role `log_sheets.operational_unit_id` plays — so existing list SQL and approve/void/reopen
gates stay unchanged. On **write**, the server always sets `subject_unit_id = reporter_unit_id`
(the filing unit / «واحد ثبت‌کننده»); there is no separate subject picker. Observation location,
when needed, is an optional lookup field on the form definition. Panel lists filter on
`subject_unit_id ∈ OperationalUnitScopeService.getAccessibleUnitIds` (supervisor branch expanded
downward; operators stay on their own unit). Approve / void / reopen require a supervisor of that
unit (or `CAP:SUPERVISE_ANY_UNIT`). `form_definition_units` constrains which filing units may
FILL — never VIEW. The snapshot is written the first time it is empty: the first draft save, or
a submit that creates the row. Reopen (`SUBMITTED` → `DRAFT`) copies the current `form_data`
into `form_submission_revisions` first; a later edit that replaces answers which already held
data does the same, and the first fill of an empty map does not. Both revision user columns are
`ON DELETE RESTRICT` and are named by `UserRepository.isReferencedAnywhere`. A photo, audio or
video file uploaded after `SUBMITTED` or `APPROVED` is accepted only from the author, and only
when that attachment id is already in `form_data` for that field.


**`void_submission_id` (V15) separates a void's evidence from the live round.** A departed
operator's late submit is kept as a void whose readings name their photographs, and those files
arrive afterwards, when the sheet already belongs to somebody else. Such a row is stored with the
void's id. `Attachment.isLive()` is false for it, and every reader of the live round filters on
that: the per-field ceiling (`AttachmentService.attachmentsFor`), reference adoption on the web
fill page, the bundle, and the integration API. The void's review page resolves it like any other
file. It cannot be deleted. NULL for every ordinary attachment.

**The primary key is a `VARCHAR(36)` UUID, not a sequence** — and that is the whole design.
The tablet mints the id offline, stores the blob under it locally, and uploads later. A
server-generated id would mean the device could not name its own file until it had a network,
which is exactly the situation this system is built for.

**Files live outside the database.** `storage_key` is the path relative to
`app.attachments.storage-dir` (`yyyy/MM/dd/<uuid>-<hash>.<ext>`), or, with `app.storage.type=s3`, the
object name after `<prefix>attachments/` — the same string either way, so switching stores moves
files and never rewrites a row ([deployment.md](deployment.md#attachments-in-an-s3-bucket)).
`<hash>` is the first 12 characters of the content's SHA-256 (since 2026-12-26; an older row has no such
part and is read as it is): the bytes are stored before the row is written (issue R-48), so two different files
sent under one id must not share a name. `sha256` lets an upload be verified and a duplicate detected.

`idx_attachments_asset_field` is composite on exactly the render query: all media for one
asset's one field on one sheet.

**`asset_id` is nullable since V10, and NULL is an owner rather than a missing value**: the media
answers the **round's own question** — one asked once for the whole sheet instead of once per
asset. Inside a log sheet there are exactly two owners an attachment can have, and `log_sheet_id`
is NOT NULL either way, so `asset_id IS NULL` already carries the one bit that distinguishes
them. A separate `owner_type` discriminator would hold that same bit a second time and make every
existing query learn to read it; [roadmap §22c](roadmap.md) sketches the general
`owner_type`/`owner_id` shape for a form that is **not** a log sheet, and paying for it here would
be paying early. `idx_attachments_sheet_field` serves the round-level render and ceiling query and
is **partial**, so it stays proportional to round-level media rather than to the whole table.

Everything else is unchanged by that: `log_sheet_id` still cascades, the storage key never
mentioned the asset, and the nightly sweep reconciles disk against this table without reading
either owner column. `AttachmentService` carries the two owners through one private
`MediaOwner` record, so the per-field ceiling, the reclamation of unreferenced files and the
protection of files a revision still names are one implementation rather than two.

**Orphans are inevitable** — an upload that arrives after its sheet is deleted, or a row that
fails after the file lands. `AttachmentSweepService` reconciles disk against table nightly;
see [jobs.md](jobs.md#orphan-attachment-sweep).

---

# 7. Operations

## `nfc_fault_reports`

```sql
CREATE TABLE nfc_fault_reports (
    id                  BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    log_sheet_id        BIGINT NOT NULL REFERENCES log_sheets(id)    ON DELETE CASCADE,
    asset_id            BIGINT NOT NULL REFERENCES asset_entries(id) ON DELETE RESTRICT,
    operational_unit_id BIGINT REFERENCES operational_units(id) ON DELETE RESTRICT,
    reported_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    reported_by_name    VARCHAR(255),
    source              VARCHAR(20) NOT NULL,
    reason              VARCHAR(2000),
    status              VARCHAR(20) NOT NULL DEFAULT 'OPEN',
    created_at          BIGINT NOT NULL,
    synced_at           BIGINT,
    client_action_id    VARCHAR(255),
    local_id            VARCHAR(255),
    reviewed_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    reviewed_at         BIGINT,
    CONSTRAINT uk_nfc_fault_reports_client_action_id UNIQUE (client_action_id),
    CONSTRAINT ck_nfc_fault_reports_status CHECK (status IN ('OPEN','REVIEWED'))
);
CREATE INDEX idx_nfc_fault_reports_asset_id     ON nfc_fault_reports (asset_id);
CREATE INDEX idx_nfc_fault_reports_log_sheet_id ON nfc_fault_reports (log_sheet_id);
CREATE INDEX idx_nfc_fault_reports_unit_id      ON nfc_fault_reports (operational_unit_id);

-- The review queue's ordering, both columns in the query's own order (V4). `created_at` is the
-- reporting clock and repeats freely — a phone syncing a backlog files several reports in the
-- same millisecond — so the queue breaks ties on the id, and an index on `created_at` alone
-- would leave the database re-sorting each group of ties, which is exactly the boundary a page
-- break can fall inside.
CREATE INDEX idx_nfc_fault_reports_created_at   ON nfc_fault_reports (created_at DESC, id DESC);
```

**A broken chip must not stop a round.** When a tag will not read, the operator files one of
these and is then allowed to enter the reading manually. The report is what turns "the
operator bypassed the scan" from a silent hole in the data into a maintenance ticket.

`client_action_id` is the same idempotency mechanism as the action log — these are created
offline and synced in a batch.

Only an admin may mark one `REVIEWED`. `reported_by_name` is kept alongside the id because a
report may arrive from a device whose user has since been deactivated.

**`reviewed_by_user_id` is nullable, and the page has to survive that.** SpEL throws on a null map
index rather than yielding null, so `userById[r.reviewedByUserId]` in `nfc-fault-reports.html` was
a 500 on the *whole* queue for one such row rather than one blank cell — the null check on the id
now comes first. See AGENTS.md's trap list.

**The browse page reads one page of this table, never all of it** (V4). It used to load every
report ever filed: one row is written per broken chip, nothing deletes them, and the page is read
most on the days that history is longest. `NfcFaultReportRepository.search` now does scope, status
and free text in one query — the free text matching the report's own reason and reporter *and*,
through a subquery, the asset's code and name, which is what a reviewer actually knows.

## `import_jobs` and `import_job_errors`

```sql
CREATE TABLE import_jobs (
    id                   BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    job_uuid             VARCHAR(36)   NOT NULL,
    entity_type          VARCHAR(64)   NOT NULL,
    status               VARCHAR(32)   NOT NULL,
    file_name            VARCHAR(512)  NOT NULL,
    file_path            VARCHAR(1024) NOT NULL,   -- the key in the imports namespace (below)
    file_size            BIGINT  NOT NULL DEFAULT 0,
    total_rows           INTEGER NOT NULL DEFAULT 0,
    processed_rows       INTEGER NOT NULL DEFAULT 0,
    success_count        INTEGER NOT NULL DEFAULT 0,
    error_count          INTEGER NOT NULL DEFAULT 0,
    submitted_by_user_id BIGINT  NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    error_message        TEXT,
    created_at           BIGINT NOT NULL,
    started_at           BIGINT,
    completed_at         BIGINT,
    heartbeat_at         BIGINT,
    CONSTRAINT uk_import_jobs_uuid UNIQUE (job_uuid)
);
CREATE INDEX idx_import_jobs_status            ON import_jobs (status);
CREATE INDEX idx_import_jobs_user_created      ON import_jobs (submitted_by_user_id, created_at DESC);
CREATE INDEX ix_import_jobs_status_heartbeat   ON import_jobs (status, heartbeat_at);

CREATE TABLE import_job_errors (
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    job_id     BIGINT NOT NULL REFERENCES import_jobs(id) ON DELETE CASCADE,
    row_num    INTEGER NOT NULL,
    message_en VARCHAR(1024) NOT NULL
);
CREATE INDEX idx_import_job_errors_job_id ON import_job_errors (job_id);
```

`file_path` is the file's key in the `imports/` namespace of the file store (roadmap §63, 2026-12-12): `<job_uuid>-<safe name>.xlsx`, under `app.import.storage-path` on the filesystem or `<prefix>imports/` in the bucket. A row written before then holds the file's absolute path; `ImportFileStorageService.keyOf` turns one inside the import directory into the same key, and one outside it names nothing (the job then fails as «file missing»). The column keeps its name: renaming it would cost a migration for a value that lives minutes. A job reads its file from a request temporary, because POI needs random access.

`status` ∈ `PENDING`, `RUNNING`, `COMPLETED`, `FAILED`, `CANCELLED`.
`entity_type` ∈ `LOCATIONS`, `PLANT_SYSTEMS`, `MAIN_FUNCTIONS`, `SUB_FUNCTIONS`,
`ASSET_ENTRIES`, `USERS`, `OPERATIONAL_UNITS`, `UNIT_STAFF`.

`job_uuid` rather than the numeric id is what appears in URLs, so a job reference cannot be
guessed by counting.

**`idx_import_jobs_status` is what `assertNoActiveImport()` uses on every submission** —
imports are deliberately serialised system-wide. That guard also means a job stuck in
`PENDING`/`RUNNING` blocks all future imports **for every user**, which is what makes
`heartbeat_at` worth a column.

`heartbeat_at` (V2) is the last time the worker thread proved it was alive: written when the
job is marked `RUNNING` and refreshed on every progress tick (every 25 rows). It exists
because progress alone cannot distinguish a slow import from a dead one — a job that dies on
its first row never advances `processed_rows` either. `ImportJobWatchdog` fails jobs whose
heartbeat is older than `app.import.stale-timeout-minutes`, and
`ix_import_jobs_status_heartbeat` keeps that once-a-minute scan off the full job history.
Nullable, because rows written before that column existed have none; readers fall back to `started_at`.
See [jobs.md](jobs.md#excel-import-jobs).

`error_message` is `TEXT` and not `VARCHAR` because it holds whatever a stack trace produced.
The application truncates to 500 characters before writing — a stack-trace-length message
helps nobody in a table cell — so the column type is headroom, not an invitation.

## `audit_log`

```sql
CREATE TABLE audit_log (
    id             BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    entity_type    VARCHAR(100) NOT NULL,
    entity_id      VARCHAR(255),
    action         VARCHAR(20)  NOT NULL,
    actor_user_id  BIGINT,  -- deliberately NOT a foreign key; see below
    actor_username VARCHAR(255),
    source         VARCHAR(20),
    request_id     VARCHAR(64),
    changes        JSONB,
    recorded_at    BIGINT NOT NULL
);
CREATE INDEX idx_audit_log_entity      ON audit_log (entity_type, entity_id);
CREATE INDEX idx_audit_log_recorded_at ON audit_log (recorded_at DESC);
```

**Written automatically for every repository `save`/`delete`** by `RepositoryAuditAspect` —
you never call it. `changes` holds the field-level diff; `entity_type` is the *table* name so
the log reads in the same vocabulary as this document.

`actor_username` is denormalised alongside `actor_user_id` so the log stays readable after a
rename, and readable at all for a null actor (a background job).

**`actor_user_id` has no foreign key, and that is deliberate** (V3 drops the `RESTRICT` one
V1 created). Audit rows are written asynchronously, so one can still be queued when its actor's
account is deleted — `hasAppActivity` sees only rows already written — and the queued INSERT then
died on the foreign key with the row lost silently. A full suite run logged 42 such losses while
every test stayed green, because `AuditWriteService` catches the failure and warns.

`ON DELETE SET NULL` was tried first and does not fix it. A referential action fires when the
*parent* row is deleted and rewrites the children existing **at that moment**; these rows arrive
afterwards, naming an id that no longer resolves, so there is nothing for it to act on and the
INSERT fails exactly as under `RESTRICT`. It repairs only the already-written case — which is the
one case the delete guard already refuses.

Dropping the constraint is what closes it. `actor_user_id` is not a live reference but a statement
about the past — "this account did this, then" — which stays true after the account is gone. That
is the same reason `actor_username` sits denormalised beside it. Nothing dereferences the id:
`AuditLog.actorUserId` is a plain `Long`, not a `@ManyToOne`, no query joins through it, and the
audit screen renders the username. `ddl-auto=validate` checks tables, columns and types, not
foreign keys, so the boot-time check is unaffected.

Two consequences worth knowing. **The delete guard is untouched** — `UserService.hasAppActivity`
uses `existsByActorUserId`, an ordinary query that never needed a constraint behind it, so a user
with recorded activity is still refused. And **ids are not re-checked**: `users.id` is `GENERATED
BY DEFAULT`, so an explicit insert could in principle reuse a deleted id and make an old row
appear to name someone else. Read `actor_username`; it is the authoritative field.

`log_sheet_action_log` keeps its three `RESTRICT` keys (`fk_lsal_actor_user`, `fk_lsal_from_user`,
`fk_lsal_to_user`) — not because it is exempt, but because `LogSheetActionLogger` writes
**synchronously**, inside the caller's transaction. Its rows are always visible to the guard
before a delete is allowed, so no write can land after its actor is gone.

`request_id` is the MDC correlation id, which ties an audit row to the request that caused it
in the application log.

**This is the biggest table in the system by row count** — every import row writes one. See
[jobs.md](jobs.md#audit-writes) for the queue behind it and the failure mode it can cause,
and the audit retention purge for how it is trimmed.

## `api_keys`

```sql
CREATE TABLE api_keys (
    scope_statuses character varying(100),
    id                 BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    client_name        VARCHAR(255) NOT NULL,
    description        VARCHAR(1000),
    key_id             VARCHAR(64)  NOT NULL,
    secret_hash        VARCHAR(64)  NOT NULL,
    prefix             VARCHAR(32)  NOT NULL,
    active             BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at         BIGINT       NOT NULL,
    created_by_user_id BIGINT REFERENCES users(id),
    expires_at         BIGINT,
    revoked_at         BIGINT,
    revoked_by         BIGINT REFERENCES users(id),
    revoke_reason      VARCHAR(500),
    last_used_at       BIGINT,
    CONSTRAINT uk_api_keys_key_id UNIQUE (key_id)
);
CREATE UNIQUE INDEX ux_api_keys_client_name_live
    ON api_keys (LOWER(client_name)) WHERE revoked_at IS NULL;
CREATE INDEX idx_api_keys_revoked_at ON api_keys (revoked_at);
```

**One credential per third-party system, and it is not a user.** A service account would have
dragged in the whole user model — a role, unit assignments, a password policy, a login-attempt
lock, an `api_sessions` row — and every one of the three access layers in
[security.md](security.md#1-the-three-layers) assumes a human principal. The requirement is the
opposite of that, so a key is stored as its own thing. See
[security.md](security.md#7-the-fourth-authentication-surface--integration-api-keys).

**The key is shown once.** Presented format `lsk_<key_id>_<secret>`, where `key_id` is 16 hex
characters and `secret` is 256 bits of `SecureRandom` in base64url. Only `secret_hash` (SHA-256,
hex) is stored, so a lost key is re-issued and never recovered.

**Why the key has two halves.** `key_id` is public and indexed, so verifying a request is one
lookup on a unique index plus one hash comparison. Hashing the *whole* key instead would force
either a scan that hashes every row, or making the hash the primary key — and then no
administrator could be shown which key a usage row belongs to.

**SHA-256, not BCrypt, deliberately.** A slow KDF exists to make guessing a low-entropy password
expensive. There is no password here — the secret is 256 random bits — so brute force is not on
the table, and BCrypt's ~100 ms would be paid on every request of an integration that may poll
once a minute. Same reasoning as GitHub's and Stripe's key formats.

**Three independent ways a key stops working**, combined in one place (`ApiKey.isUsableAt`) so no
caller can check two of them and believe it has checked the key:

| State | Reversible? | Meaning |
|---|---|---|
| `active = false` | yes | paused — "stop this integration until their migration finishes" |
| `revoked_at` set | **no** | permanent — the key leaked; issue a new one |
| `expires_at` passed | n/a | the key aged out on its own |

**Revoke, never delete.** The row survives so past `api_key_usage` rows stay attributable, and so
one integration's revocation provably cannot touch another's — each key is an independent row
with no shared state between them.

`ux_api_keys_client_name_live` is **partial on non-revoked rows**: one live key per client, while
revoking and re-issuing for the same client — the normal rotation path — does not collide with
the retired row.

**"Live" here means only *not revoked*.** An expired key and a disabled key both still occupy
their client's slot, so both block re-issue until they are revoked. That is intentional — the
slot is about which row *represents* this client, not about which row currently works — but it
means the create path has to say which of the three it hit, because the next step differs:

| Blocking row | What the administrator does next |
|---|---|
| active and usable | nothing is wrong; the integration already has a working key |
| disabled | re-enable it, or revoke and issue a new one |
| expired | **revoke it, then issue a new one** — there is no extend |

`ApiKeyRepository.findLiveByClientName` returns the row rather than a boolean for exactly this
reason: a boolean could only ever produce one sentence, and the one it produced said "an active
key already exists" about a key that had expired weeks earlier.

`last_used_at` is throttled to one write a minute (`ApiKeyAuthenticator.LAST_USED_THROTTLE_MS`,
the same value and reasoning as `api_sessions.last_seen_at`) and written with a `@Modifying`
query rather than `save()`, so a polling integration does not produce an `audit_log` row per
request. `ApiKey` itself *is* audited — issuing and revoking a credential is exactly what that
table is for — with `secret_hash` in `AuditEntitySupport.MASKED_FIELDS`.

### Scope — what one key may read (V20)

```sql
ALTER TABLE api_keys ADD COLUMN scope_statuses VARCHAR(100);   -- NULL = every exposed status
ALTER TABLE api_keys ADD CONSTRAINT ck_api_keys_scope_statuses CHECK (
    scope_statuses IS NULL
    OR scope_statuses ~ '^(SUBMITTED|APPROVED|VOIDED|EXPIRED|CANCELLED)(,(SUBMITTED|APPROVED|VOIDED|EXPIRED|CANCELLED))*$');

CREATE TABLE api_key_categories (
    api_key_id  BIGINT NOT NULL REFERENCES api_keys (id) ON DELETE CASCADE,
    category_id BIGINT NOT NULL REFERENCES log_sheet_categories (id),   -- RESTRICT
    PRIMARY KEY (api_key_id, category_id)
);
CREATE INDEX idx_api_key_categories_category_id ON api_key_categories (category_id);
```

Two independent dimensions, each «no rows / NULL» for no restriction. **Categories are a table
and statuses a column** because a category is a row that can be renamed, retired or deleted —
the key must reference it, so that deleting a category a key is limited to is refused rather than
silently widening the key to every category — while the statuses are a closed list of five words
the API publishes, which a CHECK pins and which ride on the row the key's authentication already
loads. `ApiKeyScopeService` is the only place the two are assembled into an `IntegrationKeyScope`;
it is read on **every request**, so a narrowed scope applies to the consumer's next call. Rows are
written by difference, row by row, so `audit_log` records each change (AGENTS.md #192, #193).
A key is never hard-deleted (revocation keeps the row), so the cascade from `api_keys` is
theoretical.

### Attachment files — whether one key may download them (V69)

```sql
ALTER TABLE api_keys ADD COLUMN attachment_access BOOLEAN NOT NULL DEFAULT FALSE;
```

A column rather than a fourth table because it is one yes/no about the key, read on the row the
key's authentication already loaded, and saved with the key so the change is one audited `UPDATE`.
It narrows nothing and widens nothing: a file is served only through a round or filing the key
already reads in full, so the column decides only whether the bytes follow the metadata
(`IntegrationAttachmentService`). The files are `attachments` rows served from their
`storage_key`; their `sha256` (V1, written at upload) becomes the download's `ETag` and the
published `sha256`. A file stored without a digest is served without an `ETag`.

### Form scope — which form filings one key may read (V68)

```sql
ALTER TABLE api_keys ADD COLUMN form_scope VARCHAR(10) NOT NULL DEFAULT 'NONE';
ALTER TABLE api_keys ADD CONSTRAINT ck_api_keys_form_scope CHECK (form_scope IN ('NONE', 'ALL', 'SELECTED'));

CREATE TABLE api_key_forms (
    api_key_id         BIGINT NOT NULL REFERENCES api_keys (id) ON DELETE CASCADE,
    form_definition_id BIGINT NOT NULL REFERENCES form_definitions (id) ON DELETE CASCADE,
    PRIMARY KEY (api_key_id, form_definition_id)
);
CREATE INDEX idx_api_key_forms_form ON api_key_forms (form_definition_id);
```

A third dimension, independent of the two above and **closed by default**: `NONE` reads no
filing, and is what the column gave every key that existed when V68 ran. `api_key_forms` is read
only under `SELECTED`, and there «no rows» means **nothing**, never everything — the opposite of
`api_key_categories`, which is why this list may cascade when a form is deleted (a form can only be
deleted while nothing was filed on it) while a category must be refused. Leaving `SELECTED` deletes
the list, so switching back starts from what is ticked then. `ApiKeyScopeService.formScopeOf` is the
only reader; rows are written by difference, row by row, so each grant is one `audit_log` row.

## `api_key_usage`

```sql
CREATE TABLE api_key_usage (
    id           BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    api_key_id   BIGINT REFERENCES api_keys(id),
    key_id       VARCHAR(64),
    client_name  VARCHAR(255),
    method       VARCHAR(10)  NOT NULL,
    path         VARCHAR(512) NOT NULL,
    query_string VARCHAR(1000),
    status_code  INT          NOT NULL,
    outcome      VARCHAR(32)  NOT NULL,
    result_count INT,
    duration_ms  BIGINT,
    ip_address   VARCHAR(64),
    user_agent   VARCHAR(512),
    requested_at BIGINT       NOT NULL
);
CREATE INDEX idx_api_key_usage_requested_at  ON api_key_usage (requested_at);
CREATE INDEX idx_api_key_usage_key_requested ON api_key_usage (api_key_id, requested_at);
```

**One row per request that reached the integration chain, including the ones it refused.** The
refusals are the point, not a side effect: a run of `INVALID_KEY` from one address is the only
evidence anybody will get that somebody is guessing keys, and a `REVOKED_KEY` row is how you find
the integration nobody told about the rotation.

**`api_key_id` is nullable on purpose** — a request presenting an unknown key has no key to point
at, and those are exactly the rows an administrator wants to see. `key_id` and `client_name` are
denormalised so a row still reads correctly on its own and listing a day of traffic needs no join.

**`outcome` is finer-grained than `status_code`**, because every rejection answers 401 and the
code alone cannot tell "never sent a key" from "revoked last Tuesday and still polling":
`OK`, `MISSING_KEY`, `INVALID_KEY`, `DISABLED_KEY`, `REVOKED_KEY`, `EXPIRED_KEY`, `BAD_REQUEST`,
`FORBIDDEN` (since 2026-12-13: a 403 from the key's scope — a status outside it, a form filing
for a key with no form grant, or a file for a key with no file grant; it used to be recorded as
`BAD_REQUEST`, and older rows keep that), `THROTTLED` (V69: a file download refused with 429
because the key had as many running as allowed),
`NOT_FOUND`, `ERROR`. The column has no CHECK, so the new value needed no migration. The **caller** is told only `unauthorized` for all five key failures — the
real reason lives here, where an administrator can read it and the caller cannot.

**Not `audit_log`, and not negotiable.** That table records *changes*; an integration only reads,
so every row would be a change record for a change that did not happen. And an integration polling
once a minute writes ~1,400 rows a day, which mixed into `audit_log` drowns the record of who
edited what — the one question that table exists to answer. `ApiKeyUsage` is therefore in
`AuditEntitySupport.EXCLUDED_TYPES`: it *is* an audit trail, and auditing it would write two rows
per request.

`query_string` records the filters a caller asked for. The key itself can never appear there — it
travels in a header, which is the other reason it is a header.

Written asynchronously on `auditExecutor`; trimmed by a scheduled purge driven by
`audit.retention.days`. See [jobs.md](jobs.md#integration-usage-purge).

### `device_data_purges`

**V77.** One row for each piece of **undelivered** work a tablet removed because it passed the age
ceiling ([log-sheets.md](log-sheets.md#data-age-ceiling)). Delivered copies are removed without a
row. Written by `POST /api/sync/purges`, read at «دیتای پاک‌شده از تبلت‌ها» (`/device-data-purges`).
It says what was lost and whose it was, **never a reading**. Rows leave with the audit log, after
`audit.retention.days` ([jobs.md](jobs.md#audit-retention-purge-1)).

| Column | Notes |
|---|---|
| `client_id` | UNIQUE, minted on the tablet; a report sent again after a lost answer stores nothing twice |
| `kind` | `ROUND`, `ARCHIVE`, `FORM`, `FILE`, `NFC_FAULT`, `EDITOR` (unsaved form input) — CHECK |
| `log_sheet_id`, `form_submission_id` | what it belonged to, when the server had numbered it. **No foreign key**: the tablet's word, and the row must outlive what it names |
| `title`, `file_count` | the round's or form's title, at most 255 characters; undelivered files that went with it |
| `owner_user_id`, `owner_username` | who recorded the work, as the tablet knew; also without a foreign key |
| `last_activity_at`, `purged_at` | epoch ms, corrected by the tablet with the server clock it had measured |
| `received_at`, `reported_by_user_id`, `reported_by_username`, `device_id`, `device_label`, `app_version` | from the session that delivered the report, never from the body. The reporter may be somebody else than the owner; that column is a foreign key and in `UserRepository.isReferencedAnywhere`, so somebody who reported a deletion is deactivated, not deleted |

## `app_settings`

```sql
CREATE TABLE app_settings (
    setting_key VARCHAR(100) PRIMARY KEY,
    value       VARCHAR(500) NOT NULL,
    updated_at  BIGINT
);
```

Runtime configuration an admin can change without a restart — attachment size and count
ceilings, audit retention days. Anything the *operator of the plant* should be able to set
lives here; anything the *operator of the server* sets lives in `application.properties`.

| Key | Default | Seeded in |
|---|---|---|
| `excel.export.max_rows` | `10000` | V1 |
| `audit.retention.days` | `90` | V1 |
| `auth.jwt.expiry_minutes` | `480` | V1 |
| `attachments.max_images_per_field` / `max_audios_per_field` / `max_videos_per_field` | `3` / `1` / `1` | V1 |
| `nfc.manual_entry_enabled` | `true` | **V3** — site-wide switch **above** the manual-tag-entry permission (an AND, never an OR). Seeded on so an upgrade changes nothing; the code's fallback for a missing or unreadable row is **off**, because a value nobody can read is not an authorisation. |
| `attachments.max_audio_seconds` / `max_video_seconds` | `120` / `120` | V1 |
| `attachments.image_annotation_enabled` | `true` | V3 |
| `nfc.strict_serial_match` | `true` | V3 |
| `auth.device_enrollment.enabled` | `false` | **V13** — whether a mobile login must come from an enrolled device. Seeded **off**, and off is also the fallback for a missing or unreadable row: off means *inert* (device fields ignored, enrolment endpoints refuse), so a value nobody can read leaves the system exactly as it was rather than locking every tablet out. Enforced at login only. |
| `device.synced_retention_hours` | `24` | **V24** — how long a round the server **accepted** stays on the tablet as history. Bounds 1–720, refused outside them by the Settings page; a stored value that is unreadable or not positive reads as `24`, one beyond a bound is clamped to it. |
| `device.unsynced_purge_enabled` | `false` | **V24** — whether a round that **was not applied** (refused by the server, or a draft past its deadline) is ever purged from the tablet automatically. Seeded **off**, and off is also the fallback for a missing or unreadable row: those rows can hold the only copy of readings taken in the field, so a value nobody can read must not be what deletes them. **Even on, the tablet purges only such a round whose readings the server holds** (kept for review — `kept: true`, or a `SUPERSEDED`/`CANCELLED` outcome without `kept: false`); one whose readings exist only on the tablet is never purged automatically (PWA issue P-05, 2026-11-18). |
| `device.unsynced_retention_hours` | `168` | **V24** — used only when the switch above is on. Bounds 72–8760, read like `device.synced_retention_hours`. |
| `device.max_data_age_enabled` | `false` | **V77** — whether the tablet removes **everything** nobody has touched for the days below, work the server never received included. Seeded **off**, and off is the fallback for a missing or unreadable row: this is the one setting that deletes the only copy of field readings. |
| `device.max_data_age_days` | `30` | **V77** — used only when the switch above is on. Bounds 7–365, refused outside them by the Settings page; read clamped like the V24 rows. |
| `device.offline_session_limit_enabled` | `false` | **V28** — whether a signed-in tablet that has had **no answer from the server** for the hours below locks and asks for the password again. Seeded **off**, and off is the fallback for a missing or unreadable row: a lock deletes nothing, but it stops an operator in a dead zone working, and how long that may go on is the plant's decision. |
| `device.offline_session_limit_hours` | `72` | **V28** — counted from the last authenticated answer, on the server's clock as the tablet measured it. Bounds 8–720 (a shift at least), refused outside them by the Settings page; read clamped like the V24 rows. |
| `device.offline_session_end_at_token_expiry` | `false` | **V55** (issue R-13) — whether the tablet also ends a session, **offline too**, once its sign-in token has expired plus the grace below. Seeded **off**, and off is the fallback for a missing or unreadable row, for the same reason as the V28 switch. The lock signs out and deletes nothing; the token's own life is `auth.jwt.expiry_minutes`. |
| `device.offline_session_token_grace_minutes` | `60` | **V55** — minutes past the token's expiry before that lock, so an operator finishing a round at the end of a shift is not stopped mid-entry. Bounds 0–720, refused outside them by the Settings page; read clamped. Measured on the server's clock as the tablet measured it, like the V28 hours. |
| `asset_card.recent_rounds` | `3` | **V57** — how many accepted rounds the asset card carries per asset in a round's bundle (items 3 and 5 of the 2026-12-07 request). Bounds 0–10; 0 keeps the card without history. It is bounded because it multiplies: every round in an inbox, times every asset it names. |
| `tablet.asset_history_enabled` | `true` | **V83** — whether tablets show an asset's past readings at all. Off closes it for everybody; on leaves it to `CAP:TABLET_ASSET_HISTORY`. A missing or unreadable row counts as on |
| `tablet.documents_enabled` | `true` | **V83** — the same for reference documents and `CAP:TABLET_DOCUMENTS` |
| `asset_card.history_max_rounds` | `10` | **V66** — how far back «سوابق بیشتر» («more history») may reach, online only, counted from the asset's newest accepted round with the card's own rounds included. Bounds 0–100; the Settings page refuses a value below `asset_card.recent_rounds`, and `getAssetCardHistoryMaxRounds` reads it as never below that count, whatever the two rows hold. Since V67, with filings in the history (`source` `ALL` or `FORM`), it counts rounds and filings together in their one order. |
| `capture.photo_quality`, `capture.video_quality`, `capture.audio_quality` | `STANDARD` | **V85** — how finely tablets capture **new** media: `LOW`, `STANDARD` or `HIGH`. An unknown value reads as `STANDARD`; the Settings page refuses one. What a level means in pixels and bits is the app's ([roadmap.md §87](roadmap.md#media-quality)) |
| `login.captcha_scope` | `NONE` | **V86** — where the sign-in picture is asked: `NONE`, `PANEL`, `TABLET` or `BOTH`. Without `APP_LOGIN_CAPTCHA_ENABLED=true` it is asked nowhere. A missing or unknown value reads as `NONE` |
| `sync.database_life` | *(written at start-up)* | **V85** — the `database_life()` this database had when the application last started. Never edit or copy it: a restored database is recognised by the difference |
| `sync.form_history_generation` | *(absent)* | **V85** — any text an administrator writes after a restore the database cannot see itself ([backup.md](backup.md#ids-after-restore)). Changing it makes every tablet read its form history again **and** moves the ids |
| `alarm.webhook.max_attempts` | *(empty)* | **V70** — how many times an alarm webhook delivery is tried before it is left `FAILED` for a person to resend from «ارسال‌های وب‌هوک». Empty (the seed) means `app.alarm.webhook.max-attempts` (10); otherwise 1–50, refused outside that range by the Settings page. Read once per dispatcher pass (`AlarmWebhookDispatcher.maxAttempts`). Raising it never resends a row already failed. |
| `maintenance.need_type_list` | `''` | **V67** — the code of the reference list (`lookup_lists.code`) a need raised from an alarm takes its type from: its active items, at most 500, by sort order then label. Blank means the type is free text (≤ 255 characters; its first 120 are the code). The Settings page refuses a code no list has; a list deactivated or deleted later reads as free text rather than as an error. |

**A missing row is not an error.** `AppSettingsService` falls back to the same default the seed
carries, so a database restored from an older dump keeps working. The seed exists so the plant's
current policy is readable *from the database* — `SELECT * FROM app_settings` answers "what are
these tablets running under" without anyone reading Java — and so a `pg_dump` carries an explicit
value rather than an absence.

The two boolean policies are also deliberately **fallback-ON**: an unreadable or missing value
leaves the annotation step and the strict scan check enabled. A garbled row must never be the
thing that quietly relaxes an integrity rule.

The PWA receives the attachment limits **and both policies** through `/api/bootstrap`, so a
device enforces the same ceiling the server does — an operator learns a file is too big before
recording it, not after — and no tablet decides its own scan rule.

The `device.offline_session_*` rows (V28, V55) travel the same way, as `offlineSession`
(`limitEnabled`, `limitHours`, `endAtTokenExpiry`, `tokenGraceMinutes`), and the server never acts on them either: a token's own expiry is the
server's rule; this is the tablet's rule for the hours in which it cannot ask.

The three V24 rows (roadmap §41) and the two V77 rows (roadmap §42) travel the same way, as `deviceRetention`, and are
the only settings here that the server itself never acts on: they decide how long the **tablet**
keeps its own copy of a round, and nothing else. Both ends clamp — the server when it reads the
row, the PWA when it stores and again when it purges — so a hand-edited `0` can never reach a
device as «purge now». What no value changes is in [log-sheets.md](log-sheets.md) (mobile
contract) and the PWA's `docs/sync.md`.

---

# 8. Alarms (V17)

The behaviour — when an alarm is raised, kept, cleared and closed — is [alarms.md](alarms.md).
This section is the shape and the reasons for it.

## `alarm_rules`

One row per rule (V18 shape). A rule is either the **default** (`scope = 'ALL_FIELDS'`, at most one
— `ux_alarm_rules_one_default`, partial on that value), **specific** (`scope = 'FIELDS'`), listing
its parameters in `alarm_rule_fields`, or — since V65 — **for one asset** (`scope = 'ASSET_FIELDS'`),
listing that asset's parameters in `alarm_rule_asset_fields`.

| Column | Notes |
|---|---|
| `scope` | `ALL_FIELDS` / `FIELDS` / `ASSET_FIELDS` — CHECK; no default, so every writer states it |
| `asset_id` | V65. The asset of an `ASSET_FIELDS` rule, NULL for the other two — `ck_alarm_rules_asset_scope`. FK CASCADE to `asset_entries`. Never changed after insert (`updatable = false`). `uq_alarm_rules_id_asset (id, asset_id)` exists only as the target of the composite key on `alarm_rule_asset_fields`; `idx_alarm_rules_asset` is partial on NOT NULL |
| `name` | NOT NULL, not blank (CHECK). V18 named every V17 rule after its parameter's label |
| `trigger_severity` | `WARNING` (warning or worse) or `DANGER` — CHECK |
| `consecutive_readings`, `clear_after_readings` | 1–20 — CHECK |
| `window_days` | NULL or 1–365 — CHECK |
| `priority` | `LOW` / `MEDIUM` / `HIGH` — CHECK |
| `expected_action` | NOT NULL and not blank (CHECK): an alarm with no defined response is not an alarm |
| `active` | switching off closes the rule's live alarms (service rule, not DDL) |
| `created_by_user_id`, `updated_by_user_id` | no FK, like every actor column in V17 |

Audited in `audit_log` like any administrative change.

## `alarm_rule_fields` (V18)

The parameters of a specific rule: (`alarm_rule_id`, `field_definition_id`), PK on both.
**`uq_alarm_rule_fields_field`** — a parameter is listed by at most one rule, so «which rule governs
this parameter» is never a tie. Keyed by **field definition** rather than by key because a key is
unique within a class, not across classes, and a sub-class may redefine a parent's key (V5); an
inherited definition keeps its id through flattening (`AssetFieldResolver.copyOf`), so a rule on a
parent's field covers its sub-classes. CASCADE from `alarm_rules` (a rule that raised anything
cannot be deleted anyway) and from `field_definitions` (a field can only be hard-deleted while
nothing names its key, roadmap §23).

Mapped as its own entity, `AlarmRuleField`, not as a collection on `AlarmRule` — no entity here
declares a JPA association (AGENTS.md #192). `AlarmRuleService.all()` reads the rules and these rows
in two statements and attaches each list; the service rewrites a rule's rows **by difference**, so a
save that keeps a parameter never deletes and re-inserts its key in one flush. Audited, like the rule:
putting a parameter into a rule, or taking one out, is an administrative decision.

## `alarm_rule_asset_fields` (V65)

The parameters of an asset rule: (`alarm_rule_id`, `asset_id`, `field_definition_id`), PK on
(`alarm_rule_id`, `field_definition_id`). **`uq_alarm_rule_asset_fields_asset_field`** on
(`asset_id`, `field_definition_id`) is the asset-level twin of `uq_alarm_rule_fields_field`: a pair
is listed by at most one asset rule, so «which asset rule governs» is never a tie. The same
parameter may at the same time be listed by a class-wide rule; the asset rule wins on its asset.

The asset is repeated on the row so the foreign key can be composite:
**`fk_alarm_rule_asset_fields_rule (alarm_rule_id, asset_id) → alarm_rules (id, asset_id)`** refuses
a row whose asset is not its rule's, and cascades. The field definition FK cascades too, like
`alarm_rule_fields`. Mapped as `AlarmRuleAssetField`, written by difference, one audited row at a
time; that the parameter is one of the asset's effective, alarmable parameters is a service rule
(`AlarmRuleService.validatedAssetFields`), not DDL.

## `alarm_asset_settings` (V65)

One optional row per asset: (`asset_id` PK, FK CASCADE; `own_rules_only` NOT NULL;
`updated_by_user_id` without FK; `updated_at`). `own_rules_only = true` means only the asset's own
rules raise alarms on it; its other parameters raise nothing. **No row means `false`** — the class
and default rules apply as before V65 — and switching back to «follow the general rules» when no
row exists writes nothing. Read once per evaluation for the round's assets
(`findByAssetIdInAndOwnRulesOnlyTrue`).

## `alarm_rule_asset_exceptions` (V42)

One asset of a parameter the rule already governs may raise after a different run. The row is
(`alarm_rule_id`, `asset_id`, `field_definition_id`, `consecutive_readings`, `clear_after_readings`).
Consecutive is required, 1–20. Clear-after is nullable: null means the rule's own number, and a
value is also 1–20. **`uq_alarm_rule_asset_exceptions_asset_field`** is unique on
(`asset_id`, `field_definition_id`), so the pair has one exception whichever rule it sits on.
`idx_alarm_rule_asset_exceptions_rule` lists a rule's rows for the editor.

The exception is not a third kind of rule. The trigger, the window, the priority and the expected
action stay on `alarm_rules`. Evaluation reads the row only when `alarm_rule_id` is the rule that
governs that parameter now; a stale row left on another rule does not count. The numbers actually
used are copied onto the alarm, so a later edit of the exception changes the next raise only.
Both foreign keys to `alarm_rules` and `asset_entries` cascade. The service also deletes the rows
one by one before deleting a rule, so each removal is audited. A parameter cannot move into or out
of a specific rule while an exception still names it.

## `alarms`

One row per **condition** — (`asset_id`, `field_definition_id`) since V18 — and its lifecycle.

| Column | Notes |
|---|---|
| `alarm_rule_id` | FK **RESTRICT** — a rule that raised anything is switched off, not deleted |
| `asset_id` | FK `asset_entries`, CASCADE (unreachable: an asset with an alarm cannot be deleted — `AssetFieldRecords`, 2026-12-17; before that a form-line alarm on an asset no round named could be) |
| `field_definition_id` | **NOT NULL** (V18) — with `asset_id`, the alarm's identity. No FK: it is a frozen reference |
| `field_key`, `field_label`, `field_unit`, `asset_name` | frozen when raised — renaming a parameter later must not change what an old alarm was about |
| `operational_unit_id` | the unit responsible for the round that raised it; **fixed** thereafter. FK SET NULL |
| `log_sheet_id` | the round of the newest breaching reading. FK SET NULL |
| `form_submission_id` | V40 — the form filing of the newest breaching reading, when that reading is an accepted form line; `log_sheet_id` is then cleared. FK SET NULL |
| `state` | `OPEN` / `ACKNOWLEDGED` / `CLOSED` — CHECK |
| `severity` | the worst reading behind it — `WARNING` or `DANGER` |
| `trigger_severity`, `consecutive_readings`, `clear_after_readings`, `priority`, `expected_action` | the rule's parameters **frozen** onto the alarm |
| `occurrence_count` | breaching readings behind it, ≥ 1 |
| `condition_met_at`, `first_reading_at`, `last_reading_at` | reading times (the rounds' `completed_at` — device time). `last_reading_at` of a closed alarm is the **watermark**: readings at or before it cannot raise a new alarm for that condition unless the close reason was `EVIDENCE_WITHDRAWN` |
| `returned_to_normal_at` | set while an unacknowledged alarm has cleared and nobody has looked |
| `acknowledged_*`, `closed_*`, `close_reason`, `close_comment` | the decisions. `ck_alarms_closed_has_reason`: a closed alarm always has a reason and a time, a live one never does |
| `version` | optimistic lock — the evaluation and a supervisor both write live alarms |

| Index | Serves |
|---|---|
| `ux_alarms_one_live_per_asset_and_field` — UNIQUE (`asset_id`, `field_definition_id`) WHERE `state <> 'CLOSED'` (V18; replaced V17's per-rule index) | **the dedupe**: at most one live alarm per parameter per asset, whichever rule raised it. A lost race between two evaluators fails here and is retried |
| `idx_alarms_unit_state` (`operational_unit_id`, `state`) | the queue and the dashboard counts |
| `idx_alarms_asset_field_last_reading` (`asset_id`, `field_definition_id`, `last_reading_at`) | the watermark lookup, per (asset, parameter) |
| `idx_alarms_rule_state` (`alarm_rule_id`, `state`) | closing a switched-off rule's live alarms, and «has this rule ever raised anything» before a delete |
| `idx_alarms_log_sheet` (`log_sheet_id`) WHERE `log_sheet_id IS NOT NULL` (V61) | the alarms whose newest breaching round is this log sheet |
| `idx_alarms_form_submission` (`form_submission_id`) WHERE `form_submission_id IS NOT NULL` (V66) | the alarms whose newest breaching reading is this form filing — the filing's page |

Excluded from `audit_log` (`AuditEntitySupport`): its timeline is `alarm_events`.

## `alarm_events`

Append-only timeline: `event_type` (`RAISED`, `OCCURRED`, `ESCALATED`, `DEESCALATED`,
`RETURNED_TO_NORMAL`, `REACTIVATED`, `ACKNOWLEDGED`, `CLOSED`), `occurred_at`, `actor_user_id`
(NULL = the system), `log_sheet_id` (SET NULL), `form_submission_id` (V66, SET NULL), `severity`,
`value_text`, `comment`. CASCADE from `alarms`. An event about a reading names where it was read —
the round or, since V66, the form filing (`AlarmLifecycle.recordReading`); at most one of the two is
set, and both are null for an event that is not about a reading (an acknowledgement, a
de-escalation) and for every form-line event written before V66. Index (`alarm_id`, `occurred_at`).
Partial indexes `idx_alarm_events_log_sheet` (`log_sheet_id`, V61) and
`idx_alarm_events_form_submission` (`form_submission_id`, V66), each WHERE the column is not null —
the events that name one round, or one filing.

## `alarm_evaluation_requests`

The durable queue between a round and its alarms: `log_sheet_id` (FK **CASCADE**, so deleting a
round never waits on its request), `reason` (`COMPLETED` / `VOIDED` / `RESTORED`), `attempts`,
`next_attempt_at` (also the claim lease), `last_error`. **No unique key**: two requests for one
round are harmless because evaluation is a recomputation, and a unique key would be the one thing
in a completion transaction that could fail. Index (`next_attempt_at`, `id`); claimed with
`FOR UPDATE SKIP LOCKED`.

## `alarm_webhook_endpoints` and `alarm_webhook_endpoint_rules` (V21)

```sql
CREATE TABLE alarm_webhook_endpoints (
    id                       BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    name                     VARCHAR(100)  NOT NULL,           -- ux_..._name_lower
    url                      VARCHAR(2000) NOT NULL,           -- CHECK '^https?://'
    api_key                  VARCHAR(500),                     -- sent as X-API-Key; never shown again
    signing_secret           VARCHAR(100)  NOT NULL,           -- generated; HMAC key, never sent
    active                   BOOLEAN NOT NULL DEFAULT TRUE,
    include_contact_details  BOOLEAN NOT NULL DEFAULT TRUE,
    event_types              VARCHAR(100),                     -- NULL = every alarm event (ALARM_REPEATED since V84)
    rule_scope               VARCHAR(20) NOT NULL DEFAULT 'ALL', -- ALL | SELECTED
    created_at BIGINT NOT NULL, created_by_user_id BIGINT, updated_at BIGINT NOT NULL
);
CREATE TABLE alarm_webhook_endpoint_rules (
    endpoint_id   BIGINT NOT NULL REFERENCES alarm_webhook_endpoints (id) ON DELETE CASCADE,
    alarm_rule_id BIGINT NOT NULL REFERENCES alarm_rules (id),          -- RESTRICT
    PRIMARY KEY (endpoint_id, alarm_rule_id)
);
```

One row per receiver an administrator registers ([alarms.md §7](alarms.md)). **The two credentials
are stored as written**, because the server presents the key and computes the signature on every
request; so both are excluded from `toString`, masked in `audit_log`
(`AuditEntitySupport.MASKED_FIELDS`) and never rendered after they are saved — the signing secret
is shown once, as a flash attribute, when it is created or regenerated. `created_by_user_id` has
no foreign key, like every actor column since V17.

`rule_scope` is `ALL` (every alarm, including rules added later) or `SELECTED` (only alarms raised
by the rules in `alarm_webhook_endpoint_rules`). The default rule is a row of `alarm_rules` like
any other, so «only the default rule» and «the default rule and the boiler rule» are the same
list. A `SELECTED` receiver with an empty list is refused at save. **Deleting a rule a receiver
lists is refused** — RESTRICT here, and named first by `AlarmRuleService.delete` — because a
receiver whose only rule vanished would go silent with nothing to say so. Deleting the receiver
takes its list with it, row by row so the trail records it.

## `alarm_webhook_deliveries`

The outbox: `event_id` (UNIQUE, sent as `X-Event-Id`), `event_type`, `alarm_id` (CASCADE),
`payload` (**TEXT**, not jsonb — the receiver is promised the exact bytes, and jsonb would reorder
keys), `state` (`PENDING` / `DELIVERED` / `FAILED`), `attempts` (counted when claimed, before the
POST), `next_attempt_at`, `last_attempt_at`, `last_status_code`, `last_error`, `delivered_at`.
Index (`state`, `next_attempt_at`, `id`). The payload carries supervisors' phone numbers, so the
table is excluded from `audit_log` and its payload is never shown in the panel.

---


**Since V21: one row per receiver.** An event that reaches three endpoints is three rows sharing
one `event_id` — the same event, which each receiver deduplicates on — so the uniqueness moved
from `event_id` alone to `(event_id, endpoint_id)` (`ux_alarm_webhook_deliveries_event_endpoint`).
`endpoint_id` is `ON DELETE SET NULL` and `endpoint_name` is frozen beside it, so deleting a
receiver keeps the record of what was sent to it; its still-pending rows are failed by the delete
itself («Endpoint deleted before delivery.»), never left queued for an address that is gone, and a
row with no endpoint cannot be resent. `last_error` holds the status code (`HTTP 503`) or the
connection failure — **never the receiver's response body**, because the address is typed in a
page that also shows this log. Only rows whose endpoint is active are claimed: a paused receiver's
queue waits, unattempted.

**Since V70: the attempts are a setting, and the log is a page.** A row goes `FAILED` once
`attempts` reaches `alarm.webhook.max_attempts` (`app_settings`, 1–50), or
`app.alarm.webhook.max-attempts` while that row is empty — read once per dispatcher pass, so a
changed number applies to each pending row at its next attempt and never resends a row already
failed. «ارسال‌های وب‌هوک» (`/alarm-deliveries`) reads the table newest first, filtered by state
(`idx_alarm_webhook_deliveries_state_id (state, id)`), receiver
(`idx_alarm_webhook_deliveries_endpoint`) and alarm.

## Print formats (V78)

Behaviour: [printing.md](printing.md). The entities are in `printing.entity`.

| Table | Holds |
|---|---|
| `print_formats` | one format of one owner. `owner_type` is `FORM` (`form_definition_id`), `TEMPLATE` (`template_id`) or `CUSTOM_SHEET` (neither: every round without a template) and `ck_print_formats_owner` holds the three shapes. `kind` is `STANDARD` or `WORD`; one `STANDARD` per owner (`ux_print_formats_one_standard`), one name per owner (`ux_print_formats_owner_name`). Deleting the form or template deletes its formats |
| `print_format_versions` | settings, and for Word the file's name, size, SHA-256, markers and fonts. **Never updated.** `effective_from` decides which records print with it: the newest version in force at the record's own finishing time |
| `print_format_files` | the bytes of a Word template, apart so that no list reads them; `STORAGE EXTERNAL`, since a `.docx` is compressed already |
| `print_letterhead` | one row (`ck_print_letterhead_one_row`): the organisation's name and logo |

The bytes are in the database on purpose, see [printing.md](printing.md#storage-and-backup). The audit trail records the
rows and never the bytes.

## SQL reports (V78)

Behaviour: [sql-reports.md](sql-reports.md). The entities are in `reporting.entity`.

| Table | Holds |
|---|---|
| `custom_reports` | title (unique without case), description, category, `state` (`DRAFT` / `PUBLISHED` / `WITHDRAWN`), `published_version_id`, `all_units`, the review note, and `published_columns`: «view.column» → type of what the published statement read when it was published |
| `custom_report_versions` | the statement, its filters and its chart. **Never updated** |
| `custom_report_roles` | the roles a report was given to |
| `custom_report_runs` | who ran what, when, with which filters, how many rows, how long. Never a result. Kept `app.sql-reports.run-log-days`; deleting a report keeps its rows under its title |
| `custom_report_scopes` | the units a running report may read, by the SHA-256 of its token; the row is deleted when the run ends and expires by itself otherwise |

**The schema `report` is not in this file, and not in any migration.** Its views and functions are built by
`ReportSchemaService` from the forms and classes, and dropped before every migration. The schema itself is created
once by `deploy/postgres/report-role.sql`.

## Changing the schema

1. **Write a new `V{n}__short_description.sql`.** Never edit an applied file.
2. **Update the affected section here**, in the same commit.
3. Update the entity, and add `@Column(name = "…")` explicitly — implicit naming has bitten
   this project before.
4. Boot the app. `ddl-auto=validate` is your check that entity and schema agree.
4b. **Regenerate the DDL appendix** at the end of this file:
    `mvn -o test -Dtest=SchemaDdlDocumentationTest -Dschema.ddl.write=true`. Without it the full
    suite fails, naming the first line that differs.
5. If the change affects the mobile contract, update the PWA's Dexie schema and
   `docs/` on that side too.

## Related

- **[hierarchy.md](hierarchy.md)** — how the five levels combine, and what must happen on update
- **[log-sheets.md](log-sheets.md)** — the lifecycle these tables serve
- **[jobs.md](jobs.md)** — the background work that reads and writes them
- **[reports.md](reports.md)** — the queries built on them
- **[security.md](security.md)** — how `roles` / `permissions` / `role_permissions` are actually enforced
- **[AGENTS.md](../AGENTS.md)** — traps found the hard way


## form_schema_versions (V34)

Immutable server-owned definitions issued to offline clients by the form catalog. A submission
copies the chosen version into its existing `field_definitions_snapshot`; no submission FK is
needed and historical submissions remain self-contained.

| Column | Type / constraints | Meaning |
|---|---|---|
| id | BIGINT identity primary key | Opaque schemaVersionId sent to the client |
| form_definition_id | BIGINT NOT NULL, FK form_definitions(id), ON DELETE CASCADE | Version owner; cannot use another form's version |
| fields | JSONB NOT NULL | Ordered FieldDefinitionSnapshot array, including empty definitions |
| layout | JSONB, nullable (V62) | Field references and read-only instructions, in display order. Null when the form has no instruction, including every version published before V62 |
| created_at | BIGINT NOT NULL | Server epoch milliseconds |

Index `idx_form_schema_versions_form(form_definition_id, id DESC)` finds the latest publication.
Catalog reads reuse the latest version when the fields **and** the layout are equal; concurrent
first readers may publish equivalent versions, both valid. Old versions are retained for offline
delivery, not pruned by time. Version choice does not bypass active-form or filing-unit
authorization. No new permission is introduced. V1-V33 are unchanged.

An instruction is not a field. It has no key, so it is not an answer, not required, and not part
of completion, exports, alarms or a signature. The filing copies `layout` into
`form_submissions.layout_snapshot` at the same moment it freezes `field_definitions_snapshot`.
A later edit of the text publishes a new version and does not change a filing already saved.
See [forms.md](forms.md) «Read-only instruction text».

The same table holds a text on a class (`CLASS`), one asset (`ASSET`), a template (`TEMPLATE`) or a custom log sheet (`LOG_SHEET`). V63 drops the form-only foreign key, because one column cannot point at four tables, and widens the owner check. Deleting a form or a template deletes its texts in the same transaction. `log_sheets.layout_snapshot` is the copy frozen when the round is raised: `questions`, `classes` keyed by class id, and `assets` keyed by asset id only when that asset has a text of its own (that copy already includes the class texts). Null when the round has none. A custom sheet's questions stay live until the first answer; the bundle fills that part in and does not write it early. A later edit of the class, the asset or the template does not rewrite a round already raised.


### Form field behaviour JSON (2026-11-25)

Ad-hoc `form_fields.validation` and their immutable snapshots support
`lookupFilterByParent: true` with `lookupParentList: <list code>`, and datetime constraints
`dateTimeRange: {min?, max?}` (epoch milliseconds) / `dateTimeRelative: {beforeMinutes?, afterMinutes?}`.
Missing keys retain independent lookup / unrestricted date behaviour. These are JSON payload
extensions, not new columns or indexes; no migration is required. `LookupList.parentListCode`
is transient editor metadata. `DeviceItem.parentCode` is a derived API value, stored only in
PWA cache. See [forms.md](forms.md) for validation and offline recording-time semantics.

## Equipment parameter selection (V38)

| Table | Column | Contract |
|---|---|---|
| field_definitions | binding_id UUID NOT NULL | Generated UUID, unique via `ux_field_definition_binding`. Trigger rotates it on a change of owner, normalized key, type or unit. A rename of the label or a soft disable/enable keeps it. |
| asset_entries | field_bindings JSONB NOT NULL DEFAULT '{}' | Trigger-maintained map from normalized override key to its UUID and last type/unit. A removed marker keeps the binding, hard removal retires it. A compatible overlay uses the original class binding. An asset-only or incompatible definition uses the asset binding. |
| log_sheet_templates | parameter_rules JSONB NULL | Null means all effective fields. One atomic recipe contains the default mode, rules keyed by actual class id and exceptions keyed by asset id. UUID sets refer only to the target's selectable definitions. |
| log_sheet_templates | parameter_revision BIGINT NOT NULL DEFAULT 0 | Editing rules locks the template and compares the editor's revision, then increments it. Schedule cursor updates do not write this column. |
| log_sheets | entry_schema JSONB NULL | Version 1 stores distinct ordered lists in `definitions` and an index per issued asset in `byAsset`. Lists contain answer keys, bindings, presentation, units, requirements, order and validation. `filtered` gates mobile delivery. Null identifies the legacy format. |

The field key identifies the measuring point and direction when these distinguish measurements.
For example, give drive-end horizontal vibration and drive-end axial vibration different keys.
Changing a display label preserves the binding and the meaning of existing readings.

## V38 physical table and column inventory

Verified against PostgreSQL 16 after applying V1 through V38 in order. The earlier sections explain constraints and relationships. This inventory lists public application tables in physical column order. Flyway manages its own history separately. For operational examples see [administrator SQL](query.md).

| Table | Columns |
|---|---|
| `alarm_evaluation_requests` | `id`, `log_sheet_id`, `form_submission_id`, `reason`, `attempts`, `next_attempt_at`, `last_error`, `created_at` |
| `alarm_events` | `id`, `alarm_id`, `event_type`, `occurred_at`, `actor_user_id`, `log_sheet_id`, `severity`, `value_text`, `breach_cause`, `comment` |
| `alarm_rule_asset_exceptions` | `id`, `alarm_rule_id`, `asset_id`, `field_definition_id`, `consecutive_readings`, `clear_after_readings`, `created_at`, `updated_at` |
| `alarm_asset_settings` | `asset_id`, `own_rules_only`, `updated_by_user_id`, `updated_at` |
| `alarm_rule_asset_fields` | `alarm_rule_id`, `asset_id`, `field_definition_id` |
| `alarm_rule_fields` | `alarm_rule_id`, `field_definition_id` |
| `alarm_rules` | `id`, `trigger_severity`, `consecutive_readings`, `clear_after_readings`, `window_days`, `priority`, `expected_action`, `active`, `created_by_user_id`, `updated_by_user_id`, `created_at`, `updated_at`, `scope`, `name`, `asset_id` |
| `alarm_webhook_deliveries` | `id`, `event_id`, `event_type`, `alarm_id`, `payload`, `state`, `attempts`, `next_attempt_at`, `last_attempt_at`, `last_status_code`, `last_error`, `delivered_at`, `created_at`, `endpoint_id`, `endpoint_name` |
| `alarm_webhook_endpoint_rules` | `endpoint_id`, `alarm_rule_id` |
| `alarm_webhook_endpoints` | `id`, `name`, `url`, `api_key`, `signing_secret`, `active`, `include_contact_details`, `event_types`, `rule_scope`, `created_at`, `created_by_user_id`, `updated_at` |
| `alarms` | `id`, `alarm_rule_id`, `asset_id`, `field_definition_id`, `field_key`, `field_label`, `field_unit`, `asset_name`, `operational_unit_id`, `log_sheet_id`, `form_submission_id`, `state`, `severity`, `priority`, `trigger_severity`, `consecutive_readings`, `clear_after_readings`, `expected_action`, `occurrence_count`, `condition_met_at`, `first_reading_at`, `last_reading_at`, `last_value`, `last_breach_cause`, `returned_to_normal_at`, `acknowledged_by_user_id`, `acknowledged_at`, `ack_comment`, `closed_by_user_id`, `closed_at`, `close_reason`, `close_comment`, `created_at`, `updated_at`, `version` |
| `api_key_categories` | `api_key_id`, `category_id` |
| `api_key_usage` | `id`, `api_key_id`, `key_id`, `client_name`, `method`, `path`, `query_string`, `status_code`, `outcome`, `result_count`, `duration_ms`, `ip_address`, `user_agent`, `requested_at` |
| `api_keys` | `id`, `client_name`, `description`, `key_id`, `secret_hash`, `prefix`, `active`, `created_at`, `created_by_user_id`, `expires_at`, `revoked_at`, `revoked_by`, `revoke_reason`, `last_used_at`, `scope_statuses` |
| `api_sessions` | `id`, `jti`, `user_id`, `username`, `device_label`, `user_agent`, `ip_address`, `issued_at`, `expires_at`, `last_seen_at`, `revoked_at`, `revoked_by`, `revoke_reason`, `device_id`, `undelivered_count`, `undelivered_oldest_at`, `backlog_reported_at` |
| `app_settings` | `setting_key`, `value`, `updated_at` |
| `asset_activation_history` | `id`, `asset_id`, `was_active`, `is_active`, `change_type`, `actor_user_id`, `changed_at` |
| `asset_classes` | `id`, `name`, `created_at`, `updated_at`, `parent_id` |
| `asset_entries` | `id`, `asset_code`, `nfc_tag_id`, `nfc_serial`, `class_id`, `asset_name`, `asset_name_fa`, `sub_function_id`, `description`, `active`, `status`, `criticality`, `created_at`, `updated_at`, `field_source`, `field_overrides`, `field_bindings` |
| `asset_status_change_requests` | `id`, `asset_id`, `requested_status`, `previous_status`, `applied_old_status`, `status`, `source`, `log_sheet_id`, `log_sheet_entry_id`, `field_key`, `reason`, `requested_by_user_id`, `requested_at`, `decided_by_user_id`, `decided_at`, `decision_note`, `created_at`, `updated_at`, `reading_recorded_at` |
| `asset_status_history` | `id`, `asset_id`, `old_status`, `new_status`, `change_type`, `source`, `log_sheet_id`, `log_sheet_entry_id`, `field_key`, `actor_user_id`, `changed_at`, `reverted_at`, `request_id` |
| `attachments` | `id`, `log_sheet_id`, `asset_id`, `field_key`, `kind`, `mime_type`, `size_bytes`, `sha256`, `width`, `height`, `duration_ms`, `storage_key`, `uploaded_at`, `created_by_user_id`, `void_submission_id`, `form_submission_id` |
| `audit_log` | `id`, `entity_type`, `entity_id`, `action`, `actor_user_id`, `actor_username`, `source`, `request_id`, `changes`, `recorded_at` |
| `device_auth_challenges` | `nonce`, `device_id`, `created_at`, `expires_at` |
| `devices` | `id`, `public_key`, `key_fingerprint`, `label`, `user_agent`, `request_ip`, `status`, `requested_at`, `request_expires_at`, `code_hash`, `code_issued_at`, `code_expires_at`, `code_issued_by`, `code_failed_attempts`, `approved_at`, `approved_by`, `revoked_at`, `revoked_by`, `revoke_reason`, `last_seen_at`, `wipe_requested_at`, `wipe_requested_by`, `wipe_signalled_at`, `wipe_confirmed_at` |
| `field_definitions` | `id`, `class_id`, `field_key`, `label`, `data_type`, `unit`, `required`, `validation`, `sort_order`, `version`, `deleted`, `synced`, `created_at`, `updated_at`, `binding_id` |
| `form_definition_units` | `form_definition_id`, `operational_unit_id` |
| `form_definitions` | `id`, `code`, `title`, `description`, `active`, `created_at`, `updated_at`, `created_by_user_id` |
| `form_fields` | `id`, `form_definition_id`, `field_key`, `label`, `data_type`, `unit`, `required`, `validation`, `sort_order`, `version`, `deleted`, `created_at`, `updated_at` |
| `form_history_counters` | `reporter_id`, `position` |
| `form_parameter_readings` | `id`, `form_submission_id`, `asset_id`, `asset_name`, `field_definition_id`, `field_key`, `field_label`, `field_unit`, `data_type`, `value_text`, `numeric_value`, `severity`, `breach_cause`, `read_at`, `operational_unit_id`, `active`, `superseded` |
| `form_schema_versions` | `id`, `form_definition_id`, `fields`, `layout`, `created_at` |
| `form_submission_action_log` | `id`, `form_submission_id`, `action`, `source`, `actor_user_id`, `action_at`, `recorded_at`, `comment`, `client_action_id` |
| `form_submission_revisions` | `id`, `form_submission_id`, `form_data`, `recorded_by_user_id`, `recorded_at`, `superseded_by_user_id`, `superseded_at`, `superseded_source`, `submission_status`, `attachment_snapshot` |
| `form_submissions` | `id`, `form_definition_id`, `status`, `reporter_unit_id`, `subject_unit_id`, `form_data`, `field_definitions_snapshot`, `layout_snapshot`, `reported_by_user_id`, `reported_by_name`, `source`, `local_id`, `client_action_id`, `draft_client_action_id`, `created_at`, `updated_at`, `submitted_at`, `synced_at`, `device_time_at`, `approved_at`, `approved_by_user_id`, `last_saved_by_user_id`, `last_saved_by_name`, `history_position` |
| `import_job_errors` | `id`, `job_id`, `row_num`, `message_en` |
| `import_jobs` | `id`, `job_uuid`, `entity_type`, `status`, `file_name`, `file_path`, `file_size`, `total_rows`, `processed_rows`, `success_count`, `error_count`, `submitted_by_user_id`, `error_message`, `created_at`, `started_at`, `completed_at`, `heartbeat_at` |
| `instruction_blocks` | `id`, `owner_type`, `owner_id`, `body`, `sort_order`, `retired`, `created_at`, `updated_at` |
| `location_units` | `location_id`, `unit_id` |
| `locations` | `id`, `code`, `name`, `name_fa`, `parent_id`, `status`, `created_at`, `updated_at` |
| `log_sheet_action_log` | `id`, `log_sheet_id`, `action`, `actor_user_id`, `from_user_id`, `to_user_id`, `source`, `action_at`, `recorded_at`, `client_action_id`, `payload_hash`, `accepted_replay_key`, `comment` |
| `log_sheet_categories` | `id`, `code`, `name`, `active`, `created_at`, `updated_at` |
| `log_sheet_entries` | `id`, `log_sheet_id`, `asset_id`, `asset_name`, `nfc_tag_id`, `nfc_serial`, `sub_function_code`, `sub_function_tag`, `class_id`, `form_data`, `max_severity`, `breached_fields`, `breach_causes`, `entry_source`, `filled_by_user_id`, `created_at`, `updated_at` |
| `log_sheet_entry_revisions` | `id`, `log_sheet_entry_id`, `log_sheet_id`, `asset_id`, `form_data`, `max_severity`, `breached_fields`, `breach_causes`, `entry_source`, `recorded_by_user_id`, `recorded_at`, `superseded_by_user_id`, `superseded_at`, `superseded_source`, `sheet_status`, `attachment_snapshot`, `reading_created_at` |
| `log_sheet_reading_decisions` | `id`, `log_sheet_id`, `log_sheet_entry_id`, `kind`, `removed_revision_id`, `source_revision_id`, `source_submission_id`, `reason`, `decided_by_user_id`, `decided_at` |
| `log_sheet_fields` | `id`, `template_id`, `log_sheet_id`, `field_key`, `label`, `data_type`, `unit`, `required`, `validation`, `sort_order`, `version`, `deleted`, `created_at`, `updated_at` |
| `log_sheet_revisions` | `id`, `log_sheet_id`, `form_data`, `recorded_by_user_id`, `recorded_at`, `superseded_by_user_id`, `superseded_at`, `superseded_source`, `sheet_status` |
| `log_sheet_template_assets` | `template_id`, `asset_id` |
| `log_sheet_templates` | `id`, `name`, `description`, `scope_type`, `scope_id`, `class_id`, `asset_selection_mode`, `operational_unit_id`, `restrict_scope_to_unit`, `generation_mode`, `recurrence_unit`, `recurrence_every`, `schedule_start_at`, `schedule_active`, `next_run_at`, `last_run_at`, `completion_window_minutes`, `active`, `created_at`, `updated_at`, `scan_mode`, `category_id`, `parameter_rules`, `parameter_revision` |
| `log_sheet_void_submissions` | `id`, `log_sheet_id`, `submitted_by_user_id`, `completed_at`, `synced_at`, `reason`, `payload`, `sheet_form_data`, `late_progress`, `payload_hash`, `completed_at_reported`, `client_clock_offset_ms` |
| `log_sheets` | `id`, `template_id`, `template_name`, `scope_summary`, `operational_unit_id`, `status`, `origin`, `assignee_user_id`, `assignment_type`, `assigned_by_user_id`, `completed_by_user_id`, `operator_name`, `notes`, `due_at`, `assigned_at`, `claimed_at`, `started_at`, `completed_at`, `expired_at`, `cancelled_at`, `submitted_at`, `synced_at`, `draft_saved_at`, `sync_status`, `field_definitions_snapshot`, `created_at`, `updated_at`, `draft_saved_by_user_id`, `draft_source`, `approved_at`, `approved_by_user_id`, `field_overrides_snapshot`, `sheet_field_definitions_snapshot`, `layout_snapshot`, `sheet_form_data`, `sheet_form_filled_by_user_id`, `sheet_form_updated_at`, `sheet_form_source`, `scan_mode`, `category_id`, `category_name`, `completed_at_reported`, `client_clock_offset_ms`, `entry_schema`, `source_alarm_id`, `reopened_at`, `reopened_from`, `files_changed_at`, `changed_at` |
| `lookup_downloads` | `id`, `list_id`, `user_id`, `session_jti`, `revision`, `item_count`, `since_updated_at`, `since_id`, `fetched_at` |
| `lookup_items` | `id`, `list_id`, `code`, `label`, `attributes`, `parent_item_id`, `sort_order`, `active`, `deactivated_at`, `anonymised_at`, `search_text`, `created_at`, `updated_at` |
| `lookup_list_imports` | `id`, `list_id`, `mode`, `file_name`, `file_sha256`, `rows_read`, `added`, `updated`, `unchanged`, `deactivated`, `reactivated`, `revision_after`, `actor_user_id`, `created_at` |
| `lookup_lists` | `id`, `code`, `name`, `description`, `columns`, `parent_list_id`, `revision`, `active`, `created_at`, `updated_at`, `device_lease_hours` |
| `main_functions` | `id`, `code`, `name`, `name_fa`, `parent_id`, `system_id`, `location_id`, `status`, `created_at`, `updated_at` |
| `nfc_fault_reports` | `id`, `log_sheet_id`, `asset_id`, `operational_unit_id`, `reported_by_user_id`, `reported_by_name`, `source`, `reason`, `status`, `reviewed_by_user_id`, `reviewed_at`, `created_at`, `synced_at`, `client_action_id`, `local_id` |
| `operational_units` | `id`, `code`, `name`, `parent_id`, `created_at`, `updated_at` |
| `permissions` | `id`, `code`, `name`, `category`, `http_method`, `endpoint_path` |
| `plant_systems` | `id`, `code`, `name`, `name_fa`, `parent_id`, `location_id`, `status`, `created_at`, `updated_at` |
| `reference_document_links` | `id`, `document_id`, `owner_type`, `owner_id`, `sort_order`, `created_at` |
| `reference_documents` | `id`, `title`, `description`, `file_name`, `mime_type`, `size_bytes`, `sha256`, `storage_key`, `revision`, `supersedes_document_id`, `active`, `uploaded_by_user_id`, `uploaded_at`, `updated_at` |
| `role_permissions` | `role_id`, `permission_id` |
| `roles` | `id`, `code`, `name`, `description`, `system_role`, `created_at`, `updated_at` |
| `sub_functions` | `id`, `code`, `name`, `name_fa`, `tag`, `parent_id`, `main_function_id`, `system_id`, `location_id`, `status`, `created_at`, `updated_at` |
| `unit_operators` | `unit_id`, `user_id` |
| `unit_supervisors` | `unit_id`, `user_id` |
| `user_roles` | `user_id`, `role_id` |
| `users` | `id`, `username`, `password_hash`, `auth_type`, `full_name`, `personnel_code`, `shift`, `national_code`, `phone_number`, `nfc_tag_id`, `active`, `created_at`, `updated_at`, `org_unit`, `org_position` |

### Additional access paths in V38

These PostgreSQL definitions cover the queue polling, lookup, filing-history and deduplication indexes referenced by their consumers. Partial predicates determine which rows participate in uniqueness or lookup.

```sql
CREATE INDEX idx_alarm_eval_due ON public.alarm_evaluation_requests USING btree (next_attempt_at, id);
CREATE INDEX idx_alarm_events_alarm ON public.alarm_events USING btree (alarm_id, occurred_at);
CREATE INDEX idx_alarm_events_log_sheet ON public.alarm_events USING btree (log_sheet_id) WHERE (log_sheet_id IS NOT NULL);
CREATE INDEX idx_alarm_events_form_submission ON public.alarm_events USING btree (form_submission_id) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_alarms_log_sheet ON public.alarms USING btree (log_sheet_id) WHERE (log_sheet_id IS NOT NULL);
CREATE INDEX idx_alarms_form_submission ON public.alarms USING btree (form_submission_id) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_alarm_webhook_deliveries_endpoint ON public.alarm_webhook_deliveries USING btree (endpoint_id) WHERE (endpoint_id IS NOT NULL);
CREATE INDEX idx_alarm_webhook_deliveries_state_id ON public.alarm_webhook_deliveries USING btree (state, id);
CREATE INDEX idx_alarm_webhook_due ON public.alarm_webhook_deliveries USING btree (state, next_attempt_at, id);
CREATE INDEX idx_alarm_webhook_endpoint_rules_rule ON public.alarm_webhook_endpoint_rules USING btree (alarm_rule_id);
CREATE INDEX idx_device_auth_challenges_device ON public.device_auth_challenges USING btree (device_id, created_at DESC);
CREATE INDEX idx_device_auth_challenges_expires ON public.device_auth_challenges USING btree (expires_at);
CREATE INDEX idx_form_definition_units_unit ON public.form_definition_units USING btree (operational_unit_id);
CREATE INDEX idx_form_definitions_active ON public.form_definitions USING btree (active);
CREATE INDEX idx_form_fields_form_id ON public.form_fields USING btree (form_definition_id);
CREATE INDEX idx_form_submission_action_log_submission ON public.form_submission_action_log USING btree (form_submission_id, recorded_at DESC);
CREATE INDEX idx_form_submissions_form_status ON public.form_submissions USING btree (form_definition_id, status);
CREATE INDEX idx_form_submissions_reporter ON public.form_submissions USING btree (reported_by_user_id, updated_at DESC);
CREATE INDEX idx_form_submissions_reporter_unit ON public.form_submissions USING btree (reporter_unit_id, updated_at DESC);
CREATE INDEX idx_form_submissions_subject_unit ON public.form_submissions USING btree (subject_unit_id, updated_at DESC);
CREATE INDEX idx_fsr_submission ON public.form_submission_revisions USING btree (form_submission_id, id DESC);
CREATE INDEX idx_log_sheet_templates_category_id ON public.log_sheet_templates USING btree (category_id) WHERE (category_id IS NOT NULL);
CREATE INDEX idx_log_sheets_category_id ON public.log_sheets USING btree (category_id) WHERE (category_id IS NOT NULL);
CREATE INDEX idx_log_sheets_source_alarm ON public.log_sheets USING btree (source_alarm_id, id) WHERE (source_alarm_id IS NOT NULL);
CREATE UNIQUE INDEX ux_alarm_webhook_endpoints_name_lower ON public.alarm_webhook_endpoints USING btree (lower((name)::text));
CREATE UNIQUE INDEX ux_form_definitions_code_lower ON public.form_definitions USING btree (lower((code)::text));
CREATE UNIQUE INDEX ux_form_submissions_client_action_id ON public.form_submissions USING btree (client_action_id) WHERE (client_action_id IS NOT NULL);
CREATE UNIQUE INDEX ux_form_submissions_local_id_user ON public.form_submissions USING btree (reported_by_user_id, local_id) WHERE ((local_id IS NOT NULL) AND (reported_by_user_id IS NOT NULL));
CREATE UNIQUE INDEX ux_form_submit_receipt ON public.form_submission_action_log USING btree (client_action_id) WHERE (client_action_id IS NOT NULL);
```

To inspect a deployment, compare its successful Flyway version with this inventory, then run `\d+ public.log_sheets` (substitute the table name) in psql for exact types, defaults, constraints, triggers and indexes.

### V44 delivery receipts and form sample retention

Mobile completion and supersession actions store the canonical SHA-256 digest of the submitted entries and round answers. Historical and panel actions can have a null digest. A completion promoted from a kept refusal stores its original key in `accepted_replay_key` under a partial unique index. The earlier refusal stays in the audit trail.

`form_parameter_readings.superseded` defaults to false. An inactive pair removed by a revised final remains available to the alarm worker. Restoring a void reactivates only samples from the current revision.

**V67 — an asset's filings, newest first.** `idx_form_parameter_readings_asset_history` (`asset_id`, `read_at DESC`, `form_submission_id DESC`) WHERE `active` serves every reader of form readings in an asset's history: the card's recent filings (`findRecentFilingsForAssets`, a `LATERAL … LIMIT` per asset), the history occasions of the asset-parameter report (`findHistoryOccasions`, a `UNION ALL` with the round entries), its chart series and the asset history's filing events. All active samples of one filing share one `read_at` (`FormParameterReadingService.collect`), so a filing is one position in that order. `AssetCardIntegrationTest` pins the plans with `EXPLAIN`.

### Offline equipment directory revision (V46, V49)

`asset_directory_revision` holds one random token per source table. The offline equipment directory's revision (`GET /api/forms/{id}/fields/{key}/assets`) is the caller's id plus an MD5 of all tokens. A tablet sends the revision it last stored, and a matching first page returns `unchanged`. The 18 source tables are: `asset_entries`, `asset_classes`, `field_definitions`, `locations`, `location_units`, `plant_systems`, `main_functions`, `sub_functions`, `log_sheet_templates`, `log_sheet_template_assets`, `operational_units`, `unit_operators`, `unit_supervisors`, `form_definitions`, `form_fields`, `form_definition_units`, `role_permissions` and `user_roles`.

V46 rotated a token on every statement, including one that touched no row. The log-sheet scheduler advances `log_sheet_templates.next_run_at` and `last_run_at` whenever a template is due. So the revision changed many times a day, and every tablet downloaded each directory again on its next inbox pull (issue R-30).

V49 has four triggers per table (`invalidate_directory_insert`, `_update`, `_delete`, `_truncate`). The first three are statement triggers with transition tables. They call `invalidate_asset_directory_changed()`, which does nothing when the statement inserted or deleted no row. It also does nothing when the multiset of changed rows is equal before and after, once the columns named as trigger arguments are removed. A multiset comparison is used because several link tables have no primary key. Only `log_sheet_templates` names columns, the two cursor columns. A cursor change carried in the same statement as a real change still rotates the token. TRUNCATE rotates unconditionally through V46's `invalidate_asset_directory()`. The rotation stays inside the writing transaction, so a rollback undoes it. Regression: `AssetDirectoryRevisionTriggerIntegrationTest`.

### Forced password change (V50)

`users.must_change_password` is true for an account whose password is published in this
repository. `AdminBootstrapRunner` sets it on the account it creates. `ShippedAdminPasswordProbe`
sets it at every start on any active local administrator whose hash still matches the shipped
password — an active LOCAL or HYBRID account whose roles grant `POST:/users/{id}/change-password` (asked by permission, never by role name, so a copy of ADMIN under another name is found too); one hash comparison per such row covers installations that predate the column.
`UserService.changePassword` and `changeOwnPassword` clear it. The panel reads it once, at sign-in,
from the user row that sign-in loaded, and keeps the answer in the session. The tablet API reads it
at login. The switch `app.security.shipped-admin-password.force-change` turns the flagging off for
the test profile only.

### Form-submission list order (V51)

The panel list (`FormSubmissionListQuery`) orders by `updated_at DESC, id DESC` and adds only the
filters given. Plant-wide it reads `idx_form_submissions_updated`, for one form
`idx_form_submissions_form_updated`, and for a unit-scoped viewer the V29
`idx_form_submissions_subject_unit`. It selects only the list's columns, never `form_data` or
`field_definitions_snapshot`. `FormSubmissionIntegrationTest` asserts with `EXPLAIN` that both
new indexes deliver the order without a sort.

### The integration window (V68)

`GET /integration/v1/form-submissions` windows on `submitted_at` (default) or `updated_at`
(`window=UPDATED`), oldest first with `id` as the tie-break, always with `status IN (SUBMITTED,
APPROVED, VOIDED)`. On `submitted_at` it reads `idx_form_submissions_submitted`, or
`idx_form_submissions_form_submitted` when the key or the request names forms; both are partial on
`submitted_at IS NOT NULL`, which leaves out every draft. On `updated_at` it reads V51's two
indexes. The `assetId` filter is a `jsonb_path_exists` over `form_data` of the rows already inside
the window and is not indexed ([performance.md](performance.md)).

### Reported app build (V52)

`api_sessions.app_version` holds what the tablet sent with its last backlog report
(`[A-Za-z0-9._+:-]{1,64}`, refused otherwise). It keeps its value when an older build reports
without one (`COALESCE`). Shown on «نشست‌های اپ موبایل» ("mobile app sessions") beside the device.

### Accepted entry history and displaced attachments (V47–V48)

The nullable bigint `log_sheet_entries.accepted_at` mirrors the parent completion time for SUBMITTED and APPROVED sheets. V47 backfills existing entries. PostgreSQL triggers synchronize new entries, moves and changes in the parent's effective acceptance time in the same transaction. The partial index `idx_entries_accepted_history` orders nonempty object answers by asset, descending acceptance time and descending sheet ID. V48 collects expression statistics on the JSON type to give the planner a measured selectivity for that predicate.

The nullable bigint `attachments.reclaimed_at` records the time of displacement in epoch milliseconds. Existing attachments start with NULL. The partial index `idx_attachments_reclaimed` orders marked rows by time and ID for bounded sweep selection. The original storage key stays valid throughout quarantine.

### Plant-wide asset search (V56)

An asset field (or an asset-valued line column) whose `validation.onlineAssetSearchScope` is
`ALL_ACTIVE` lets a **connected** filer search every active asset in the plant
(`PlantWideAssetSearchQuery`). The setting is a key in the field's `validation` jsonb and needs no
column; the panel checkbox «جستجوی آنلاین در همهٔ تجهیزات فعال کارخانه» ("search every active asset in the plant online") writes it through
`FieldCaptureSupport`, and any other field type refuses it. The offline directory and an
empty-term listing keep `assetCoverage`: the plant is never paged to a tablet. A term needs two
characters. Every search runs these bounded branches, each capped at one page plus a lookahead, and
merges them by asset id keeping the best rank:

| Rank | Branch | Index |
|---|---|---|
| 0 | the exact code, then the exact tag | the existing unique `lower(asset_code)` / `lower(nfc_tag_id)` indexes |
| 1, 2 | a code prefix, then a tag prefix: `LIKE 'term%'` ordered by the same expression | `idx_asset_entries_active_code_prefix`, `idx_asset_entries_active_tag_prefix` (`COLLATE "C"`, partial on `active`) |
| 3 | from three characters: `search_text LIKE '%term%'`, unordered, ordered for display after the cut | `idx_asset_entries_search_trgm` (GIN, `gin_trgm_ops`; V80) |

There is no count query and no offset. A `"C"` collation is what lets one btree serve both the `LIKE` prefix and the order, so a prefix
that matches the whole plant still stops after one page. `asset_search_norm` must stay equal to
`PersianSearchNormalizer`: `AssetSearchNormalisationIntegrationTest` runs both over
`src/test/js/persian-search-cases.json`. Changing one without the other makes a typed term and the
indexed text disagree, and a search then finds nothing without any error.

### Maintenance needs and asset condition (V58)

Two concepts, kept in separate tables on purpose. A **need** is a piece of work («روانکاری»,
"lubrication"; «تعویض بیرینگ», "bearing replacement"), and an asset may have several open at once.
A **condition** is one value per asset at any moment. Folding them into one column would let
closing a work order declare a pump healthy.

**`form_definitions.maintenance_need_mapping`** — `{"assetField", "typeField", "priorityField"?,
"descriptionField"?, "destination"?, "unitField"?, "photoField"?}`, field keys of the form, or null when the form raises nothing. `destination`
(V92) is `ASSET_UNIT` or `FORM_UNIT`; absent it is the filing unit, as in every mapping from before. `unitField` goes with `FORM_UNIT`; `photoField` names the one picture
field the need's page may show.
`MaintenanceNeedMapping.build` checks it against the form's live fields when it is saved; at
acceptance it is read against the **filing's own frozen fields**, so a field renamed later does not
change what an old filing raised. The type field may be a `select`, `multiselect`, `lookup`, `lookupmulti` or `text` —
one need per chosen value.

**`asset_maintenance_needs`**

| Column | Meaning |
|---|---|
| `asset_id`, `asset_code`, `asset_name` | The asset, and its code and name **at raising**, so a rename does not change what a closed need says. |
| `need_type_code`, `need_type_label` | The chosen option (a lookup's code and label, or a select option as both). |
| `priority` | `LOW` / `MEDIUM` / `HIGH`, from the priority answer (English or Persian words, `MaintenanceNeedPriority.fromAnswer`); `MEDIUM` when there is none. |
| `state` | `OPEN` → `IN_PROGRESS` → `DONE`, or `CANCELLED` from either live state. |
| `operational_unit_id` | The first owner, kept for reports and for what was written before V92. **Access is judged in `maintenance_need_units`**, and `AssetMaintenanceNeed.assignUnits` writes both. |
| `form_submission_id`, `form_definition_id` | The filing that raised it; both null for a need raised from an alarm (V67, `ck_maintenance_needs_filing_has_form` keeps them together). |
| `alarm_id` | **V67** — the alarm a person raised it from (`MaintenanceNeedService.raiseFromAlarm`), FK RESTRICT so an alarm with a need cannot be deleted. `ck_maintenance_needs_one_source`: exactly one of `form_submission_id` and `alarm_id`. |
| `close_reason` | `DONE`, `CANCELLED`, or `SOURCE_WITHDRAWN` — the filing was voided or reopened without this type **before anyone started the work**. That is the only closure the system makes, and the only kind a restored filing re-opens. |
| `close_note` | Required for a person's closure (CHECK), absent for `SOURCE_WITHDRAWN`. |
| `close_note_shared` | **V92** — whoever closed it was told that the reporter reads the note. False for a note written before, which then stays in the panel. |

**`maintenance_need_units` (V92)** — `(need_id CASCADE, unit_id RESTRICT, role OWNER|REPORTER)`, primary key `(need_id, unit_id)`, index `(unit_id, need_id)`. An **owner**
sees the need and moves it; there are several when the equipment's location has several units. The **reporter** is the filing unit when it is not an owner: it sees the need
and moves nothing. A need with no row is seen by plant-wide readers only, as one without a unit was before.

The CHECKs keep a closed row complete (`closed_at` ⇔ closed state ⇔ `close_reason`) and an
`IN_PROGRESS` row with its `started_at`. `ux_maintenance_needs_submission_type` makes a
resubmission or a re-sync idempotent: one need per (filing, type). `ux_maintenance_needs_alarm_type`
(V67, partial on `alarm_id IS NOT NULL`) is the same for an alarm: one need per (alarm, type), so a
second press of «ثبت نیاز نگهداری» — or two people at once — cannot raise the same work twice. A need
from an alarm is **never closed by the system**: `SOURCE_WITHDRAWN` belongs to a filing's void or
reopen, and neither closing the alarm nor finishing the need touches the other. `idx_maintenance_needs_live_asset`
(partial on the two live states) serves the asset card and the condition;
`idx_maintenance_needs_unit_state` and `idx_maintenance_needs_state_raised` serve the list page
scoped and plant-wide. `asset_maintenance_need_events` is the append-only timeline
(`RAISED`, `STARTED`, `DONE`, `CANCELLED`, `SOURCE_WITHDRAWN`, `SOURCE_RESTORED`).

**`asset_conditions`** — one row per asset that ever had a live alarm, a live HIGH need or a
review. **No row means `NORMAL`**, so a plant of 235,000 assets holds rows only for the few that are
not. `suggested_state` is computed by `AssetConditionService.suggest` from the asset's live alarms
and live needs (`DANGER` alarm → `DANGER`; `WARNING` alarm → `WARNING`; a live `HIGH` need →
`MONITORING`; otherwise `NORMAL`). `reviewed_state` is an engineer's decision and may also be
`CRITICAL` or `UNKNOWN`, which the system never suggests. `review_basis` is the suggestion the
review was made against; when `suggested_state` later differs, the review is shown as stale and
**still stands**. `effective_state = COALESCE(reviewed_state, suggested_state)` is enforced by a
CHECK, so a reader never recomputes it. `idx_asset_conditions_effective` serves the dashboard's
counts and pages. `asset_condition_events` records `SUGGESTED`, `REVIEWED` and `REVIEW_CLEARED`.

**V59 backfills** the rows V58 could not know about: an asset whose alarm was already live at the
upgrade. It must stay equal to `suggest` (labels in the order of their first alarm id, each once,
joined with «، », cut to 500 characters); `AlarmRepository.findLiveForAssets` orders by id for the
same reason, so the same alarms always give the same reason and a refresh never rewrites a row for
nothing.

The suggestion is recomputed **when an alarm or a need of the asset changes**, never when a page
opens: `AlarmLifecycle.record` and `MaintenanceNeedService` call
`AssetConditionService.requestRefresh`, which gathers the asset ids for the transaction and
recomputes them once, just before commit. A refresh that changes nothing writes nothing.

### Requests to other systems (V71)

A button on a record's page sends one request to another system — a CMMS work order, a warehouse
requisition, whatever an administrator defines. The record is a maintenance need and, since V89, a submitted
form, a round, one asset of a round or an asset. The design is roadmap §66 and §86; the receiver's
contract is [outbound-requests.md](outbound-requests.md). Nothing a target answers ever changes the
record: the request has its own states and they appear on the record's history.

**`outbound_targets`** — one row per system. `url` passes `AlarmWebhookTargetPolicy` (the same SSRF
guard and `app.alarm.webhook.allowed-hosts` as an alarm receiver) on every save and every attempt.
`signing_secret` is generated and shown once, behind `X-Webhook-Signature`. `auth_kind` is `NONE`,
`API_KEY_HEADER` (`auth_header_name`, default `X-API-Key`), `BEARER` or `BASIC` (`auth_username`);
`auth_secret_enc` is the key, token or password sealed with AES-256-GCM under
`APP_OUTBOUND_SECRETS_KEY` (`v1:` + Base64 of nonce ‖ ciphertext) and is never shown again — a blank
field on an edit keeps it. Two CHECKs keep the credential complete for its kind. The application
refuses to start while any sealed value exists and no key is configured
(`OutboundSecretsStartupCheck`), rather than failing every send later.

**`outbound_target_headers`** — up to five fixed headers (`position` 1–5, names unique per target
case-insensitively). `value_stored` is the text, or its ciphertext when `secret`. A name the
transport writes itself (`Authorization`, `Content-Type`, `Host`, `User-Agent`, `X-Event-Id`, `X-Event-Type`, `X-Webhook-Signature`, `X-Webhook-Timestamp` and the other hop headers) is
refused, and so is a value with a control character, so a header cannot inject another.

**`outbound_actions`** — the buttons. `label` is the administrator's own («صدور درخواست کار»,
«درخواست کالا»); nothing in the code names the kind of work. `subject` says which record it stands on:
`MAINTENANCE_NEED`, `FORM_SUBMISSION`, `LOG_SHEET`, `LOG_SHEET_ASSET` or `ASSET` (V89; one class per
value, [architecture.md](architecture.md#7-where-to-look-for-a-matter)). It never changes after the button
is made, because its requests belong to that kind of record. V89's columns:

| Column | Meaning |
|---|---|
| `form_definition_id` | The form whose filings show it; set exactly when `subject` is `FORM_SUBMISSION` (CHECK). `RESTRICT`: a form with a button is not deleted |
| `on_panel`, `on_tablet` | Where it is shown; at least one (CHECK). The tablet only for a form, a round or an asset of a round (CHECK), because it has no page for the other two. A button is on the panel only until the tablet is ticked |
| `all_roles` | `TRUE`: everybody who holds the permission that presses it. `FALSE`: only the roles in **`outbound_action_roles`** (`action_id`, `role_id`, both `CASCADE`). A role chosen there still needs the permission |
| `sent_fields` | Keys of the record's own answers the standard envelope carries, at most what the administrator ticked; `[]` sends none |

The JSON columns are read and validated whole by `OutboundActionDefinition`:

| Column | Shape |
|---|---|
| `filters` | `{needTypes, unitIds, priorities, states}` — empty lists mean any. Only a live need (`OPEN`, `IN_PROGRESS`) ever shows a button. Since V89 also `offered` (`AFTER_SUBMIT`, `AFTER_APPROVAL`), `categoryIds`, `templateIds`, `classIds` (a class counts its sub-classes), `minSeverity` (`WARNING`, `DANGER`) and `conditions` (at most three `{field, op, values\|value}` on the record's own answers, `AnswerCondition`, all of which must hold). A key that means nothing on the button's record is dropped at save (`Filters.forSubject`), since a hidden control still posts its value. |
| `questions` | At most five `{key, label, kind, required, options, prefill}`; `kind` is `SHORT_TEXT` (200), `LONG_TEXT` (2,000), `CHOICE` (up to 20 options), `DATE` or `NUMBER` (2026-12-22; at most 18 digits, 9 of them decimals); `prefill` `NEED_DESCRIPTION` fills a text question with the need's description. **An option is either a plain string — its text is what is sent, as every option was before 2026-12-22 — or `{label, value}`**: the person sees `label`, the target gets `value`. `valueType` (`NUMBER` or `BOOLEAN`, absent for text) is the JSON type every code of the question is sent in; a code that does not fit it is refused at save. No migration: both shapes read, and an old button is written back unchanged. |
| `body_mapping` | For `body_shape = MAPPED` or `BOTH` (V72): `{rows, standardAt}` — each row a dotted key path (up to four segments, each a letter or `_` then letters, digits, `_` or `-`, at most 64) taking a catalogue field (`OutboundCatalogue`) or a typed constant (`TEXT`, `NUMBER`, `BOOLEAN`, `NULL`), with a time format, `numberAsText` or `textAsNumber` (2026-12-22; absent = its own type, and text that is not a number stays text), what to do when empty (`OMIT`, `NULL`, `EMPTY_STRING`), «required» (an empty value refuses the press), an optional `valueMap` `{type, keepOthers, values: [{from, to}]}` on a text field (2026-12-22; at most 50 pairs: our value → the target's code, typed like an option's; a value not listed is sent as it is with `keepOthers`, otherwise it counts as empty), and for `unit.supervisors` which units, all or the first, and codes or objects (`unit.supervisors.first` is stored with `FIRST` and `CODES` whatever was posted). `standardAt` optionally carries the whole standard envelope under one key too — `MAPPED` only. Two rows writing one key, or a key that is both a value and an object, are refused. **`BOTH` (V72)** sends the standard envelope at the top level, unchanged, with the rows beside it: `standardAt` is always null and a row whose first key is one of the envelope's (`specversion`, `id`, `type`, `source`, `time`, `subject`, `data`) is refused at save (`OutboundBodies.STANDARD_TOP_KEYS`), so the envelope a receiver reads is the one a `STANDARD` button sends. `ck_outbound_actions_body_shape` and `ck_need_action_requests_body_shape` list `STANDARD`, `MAPPED`, `BOTH`. |
| `answer_mapping` | JSON Pointers for the external id, a link and a message (defaults `/externalId`, `/url`, `/message`), an optional success condition (`successPointer` equal to a JSON value), and `externalIdHeader` (e.g. `Location`, whose last path segment is the number). |

`answer_max_bytes` (1–64 KiB) bounds what is read of an answer. `mapping_version` increases when the
shape, the body or the questions change (compared as JSON, not as text: `jsonb` gives keys back in its
own order, and until 2026-12-22 every save counted as a change), and is copied onto each request, so a request always says
which definition built it. A target with a button cannot be deleted (`ON DELETE RESTRICT`).

**`outbound_requests`** — one press (V71's `need_action_requests`, renamed in V89). **`subject` says which one of
`need_id`, `form_submission_id`, `log_sheet_id` + `log_sheet_entry_id`, `log_sheet_id`, `asset_id` is filled**
(`ck_outbound_requests_record`), and `record_id` is that id, stored and generated, so every list and lock asks one
column. A form, a round and a need take their requests with them (`CASCADE`); an asset with a request is not deleted
(`RESTRICT`). `previous_request_id` is the last request of the same button for the same record; `source` is `WEB` or
`MOBILE`. `id` is a UUID and is also `X-Event-Id`, so a receiver can
deduplicate a resend. `action_label` and `target_name` are frozen at the press; `action_id` and
`target_id` become NULL if either is later deleted, and the request keeps its history. `body` is the
exact bytes, built at the press from the record as it was then, and sent unchanged on every attempt —
a later edit of the record, the unit's supervisors or the button never changes a request already made.
`answers` are the person's answers to the questions; since 2026-12-22 a choice answer is
`{"label": "کلاس ۱", "value": 11}` — what was read and what was sent — and older rows keep the plain
text. A reader takes `jsonb_typeof` into account. Since V90 a request also keeps `destination` (scheme, host and port it was made
for; it is sent nowhere else until an administrator says so), `answer_mapping` and `answer_max_bytes` (how its answer is read; NULL for
one made before V90 by a button deleted since, which reads with the default rules) and `content_digest` (SHA-256 of the round's or the
asset's readings at the press; NULL for other records and older rows, which are compared by time). States:

| State | Meaning |
|---|---|
| `QUEUED` | Waiting for its first or next attempt (`next_attempt_at`; 30 s doubling to 1 h). |
| `SENT` | A 2xx without a number in it. |
| `ACCEPTED` | A 2xx with a number (`external_id`), from the answer's body or a header. |
| `REJECTED` | A 4xx other than 408/429, or a 2xx whose success condition did not hold. Not retried. |
| `FAILED` | The attempts ran out (`alarm.webhook.max_attempts`, shared with alarm receivers), or the system moved to another origin before the sending (V90). Resendable by hand. |
| `COMPLETED` | Reported later by the target through `POST /integration/v1/need-requests/{id}/status`. |

`exclusive` is the button's «one open request» at the press. `ux_outbound_requests_open` makes
it a fact rather than a check: at most one `QUEUED`/`SENT`/`ACCEPTED` row per (action, record) when
exclusive, so two people pressing at the same moment get one request and one clear message.
`idx_outbound_requests_due` (partial on `QUEUED`) is the outbox's claim, `FOR UPDATE SKIP LOCKED`
joined to active targets so a switched-off target's requests wait rather than fail;
`idx_outbound_requests_record` serves a record's page; one partial index per foreign key serves the need list's
«آخرین درخواست خارجی», a round's page asking about all its assets at once, and the cascades;
`idx_outbound_requests_state` serves «درخواست‌های ارسالی» filtered by state.
`external_id` (100), `external_url` (500, shown as a link only when http(s) on an allow-listed
host) and `external_message` (500) are cut and stripped of control characters before they are
stored. The row is **not** in `audit_log`: its timeline events (`ACTION_REQUESTED`, `ACTION_RESENT`,
`ACTION_SENT`, `ACTION_ACCEPTED`, `ACTION_REJECTED`, `ACTION_FAILED`, `ACTION_COMPLETED` on
`asset_maintenance_need_events`; `EXTERNAL_REQUEST` on `form_submission_action_log` and `log_sheet_action_log`)
are its audit, and each attempt's bookkeeping would otherwise flood the log. An asset outside a round has no log:
its requests on its page are its history.

**`api_keys.need_status_write`** — whether a key may report a request's later state. Off for every
key, never implied by a read scope, set beside the key's other scope switches.

---

# Appendix — every table as `CREATE TABLE`

The schema as it stands after the last migration, in one place: each table with its columns,
defaults and constraints inline, followed by its indexes, triggers and comments; the functions
the triggers call come first. It answers «what is the table now» without replaying migrations.
The sections above explain *why*; this is only *what*.

**Generated, never edited by hand.** `SchemaDdlDocumentationTest` renders it from the catalogue
of a freshly migrated PostgreSQL 16 (`support/SchemaDdlRenderer`) and fails the build when this
block differs. After a migration, regenerate it in the same change:

```
mvn -o test -Dtest=SchemaDdlDocumentationTest -Dschema.ddl.write=true
```

It is a description, not a script to run: an installation is built by Flyway, and running this
text on an empty database would leave `flyway_schema_history` empty and the next boot would try
to apply V1 on top of it.

<!-- schema-ddl:begin (generated by SchemaDdlDocumentationTest; do not edit by hand) -->
```sql
-- Extensions. pg_trgm is optional: V56 creates it when it can, and the upgrade
-- continues without it (only idx_asset_entries_search_trgm depends on it).
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Functions (used by the triggers below and by asset search).
CREATE OR REPLACE FUNCTION public.asset_classes_enforce_single_level()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
    IF NEW.parent_id IS NOT NULL THEN
        IF NEW.parent_id = NEW.id THEN
            RAISE EXCEPTION 'A class cannot be its own parent (class_id=%)', NEW.id
                USING ERRCODE = 'check_violation';
        END IF;
        -- The intended parent must itself be top-level.
        IF EXISTS (SELECT 1 FROM asset_classes p
                    WHERE p.id = NEW.parent_id AND p.parent_id IS NOT NULL) THEN
            RAISE EXCEPTION 'Asset class nesting is limited to one level: class % cannot be a parent because it already has one',
                NEW.parent_id USING ERRCODE = 'check_violation';
        END IF;
    END IF;

    -- ...and this row must not already be somebody's parent if it is being given a parent.
    IF NEW.parent_id IS NOT NULL
       AND EXISTS (SELECT 1 FROM asset_classes c WHERE c.parent_id = NEW.id) THEN
        RAISE EXCEPTION 'Class % already has sub-classes and cannot itself become a sub-class', NEW.id
            USING ERRCODE = 'check_violation';
    END IF;

    RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION public.asset_search_norm(value text)
 RETURNS text
 LANGUAGE sql
 IMMUTABLE PARALLEL SAFE
AS $function$
SELECT btrim(regexp_replace(
           lower(translate(coalesce(value, ''),
               'يىك۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩' || U&'\200C\200D\0640\064B\064C\064D\064E\064F\0650\0651\0652\0653\0654\0655\0656\0657\0658\0659\065A\065B\065C\065D\065E\065F\0670',
               'ییک01234567890123456789')),
           U&'[\0009\000A\000B\000C\000D\0020\00A0\1680\2000-\200A\2028\2029\202F\205F\3000\FEFF]+', ' ', 'g'))
$function$;

CREATE OR REPLACE FUNCTION public.database_life()
 RETURNS text
 LANGUAGE sql
 STABLE
AS $function$
    SELECT md5(concat_ws('/', (pg_control_system()).system_identifier, (pg_control_checkpoint()).timeline_id,
                              cast(cast('public.form_history_counters' AS regclass) AS oid),
                              (SELECT value FROM public.app_settings
                                WHERE setting_key = 'sync.form_history_generation')))
$function$;

CREATE OR REPLACE FUNCTION public.invalidate_asset_directory()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
    UPDATE asset_directory_revision SET revision = gen_random_uuid() WHERE source_table = TG_TABLE_NAME;
    RETURN NULL;
END;
$function$;

CREATE OR REPLACE FUNCTION public.invalidate_asset_directory_changed()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE
    -- Trigger arguments name columns whose changes the directory never serves.
    ignored text[] := COALESCE(TG_ARGV, ARRAY[]::text[]);
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT EXISTS (SELECT 1 FROM new_rows) THEN
            RETURN NULL;
        END IF;
    ELSIF TG_OP = 'DELETE' THEN
        IF NOT EXISTS (SELECT 1 FROM old_rows) THEN
            RETURN NULL;
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        -- A multiset comparison needs no primary key, which several link tables lack.
        IF NOT EXISTS (
            SELECT to_jsonb(n) - ignored FROM new_rows n
            EXCEPT ALL
            SELECT to_jsonb(o) - ignored FROM old_rows o
        ) THEN
            RETURN NULL;
        END IF;
    END IF;
    UPDATE asset_directory_revision SET revision = gen_random_uuid() WHERE source_table = TG_TABLE_NAME;
    RETURN NULL;
END;
$function$;

CREATE OR REPLACE FUNCTION public.maintain_asset_field_bindings()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE
    item record;
    previous jsonb;
    old_ids jsonb := '{}';
    type_name text;
    unit_name text;
    binding text;
BEGIN
    IF TG_OP = 'UPDATE' THEN
        old_ids := OLD.field_bindings;
    END IF;
    NEW.field_bindings := '{}';
    FOR item IN SELECT lower(trim(key)) AS key, value FROM jsonb_each(coalesce(NEW.field_overrides, '{}')) LOOP
        previous := old_ids -> item.key;
        binding := previous ->> 'id';
        IF coalesce((item.value->>'removed')::boolean, false) THEN
            -- A disabled override can contain just the removal marker.
            type_name := previous ->> 'dataType';
            unit_name := previous ->> 'unit';
        ELSE
            type_name := item.value ->> 'dataType';
            unit_name := item.value ->> 'unit';
        END IF;
        IF binding IS NULL OR (previous->>'dataType', previous->>'unit')
                IS DISTINCT FROM (type_name, unit_name) THEN
            binding := gen_random_uuid()::text;
        END IF;
        NEW.field_bindings := NEW.field_bindings || jsonb_build_object(item.key,
            jsonb_build_object('id', binding, 'dataType', type_name, 'unit', unit_name));
    END LOOP;
    RETURN NEW;
END $function$;

CREATE OR REPLACE FUNCTION public.record_form_submission_removal()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE
    next_position bigint;
BEGIN
    IF OLD.reported_by_user_id IS NOT NULL THEN
        INSERT INTO form_history_counters (reporter_id, position) VALUES (OLD.reported_by_user_id, 1)
        ON CONFLICT (reporter_id) DO UPDATE SET position = form_history_counters.position + 1
        RETURNING position INTO next_position;
        INSERT INTO form_submission_removals (reporter_id, history_position, submission_id, local_id, removed_at)
        VALUES (OLD.reported_by_user_id, next_position, OLD.id, OLD.local_id,
                (extract(epoch FROM clock_timestamp()) * 1000)::bigint);
    END IF;
    RETURN OLD;
END;
$function$;

CREATE OR REPLACE FUNCTION public.record_round_file_change()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
    UPDATE log_sheets SET files_changed_at = (extract(epoch FROM clock_timestamp()) * 1000)::bigint
     WHERE id = coalesce(NEW.log_sheet_id, OLD.log_sheet_id)
       AND status IN ('SUBMITTED', 'APPROVED', 'VOIDED', 'EXPIRED', 'CANCELLED');
    RETURN NULL;
END;
$function$;

CREATE OR REPLACE FUNCTION public.refuse_record_delete()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
    IF coalesce(current_setting('app.record_purge', true), '') = 'on' THEN
        IF TG_OP = 'DELETE' THEN
            RETURN OLD;
        END IF;
        RETURN NULL;
    END IF;
    IF TG_OP = 'TRUNCATE' THEN
        RAISE EXCEPTION 'Field records in % are not truncated.', TG_TABLE_NAME
            USING ERRCODE = 'restrict_violation',
                  HINT = 'Set app.record_purge to on with SET LOCAL in the same transaction if this is meant.';
    END IF;
    RAISE EXCEPTION 'Row % of % is a field record and is not deleted. Void it instead.', OLD.id, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation',
              HINT = 'Set app.record_purge to on with SET LOCAL in the same transaction if this is meant.';
END;
$function$;

CREATE OR REPLACE FUNCTION public.rotate_field_binding()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
    IF (OLD.class_id, lower(OLD.field_key), OLD.data_type, OLD.unit)
        IS DISTINCT FROM (NEW.class_id, lower(NEW.field_key), NEW.data_type, NEW.unit) THEN
        NEW.binding_id := gen_random_uuid();
    END IF;
    RETURN NEW;
END $function$;

CREATE OR REPLACE FUNCTION public.set_entry_accepted_at()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
    SELECT CASE WHEN status IN ('SUBMITTED','APPROVED') THEN completed_at END
      INTO NEW.accepted_at FROM log_sheets WHERE id = NEW.log_sheet_id FOR SHARE;
    RETURN NEW;
END $function$;

CREATE OR REPLACE FUNCTION public.skip_ids_after_restore()
 RETURNS boolean
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog', 'pg_temp'
AS $function$
DECLARE
    life text := public.database_life();
    seen text;
    jump bigint := 100000 + greatest(0, extract(epoch FROM clock_timestamp())::bigint - 1798761600);
    counter record;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('skip_ids_after_restore'));
    SELECT value INTO seen FROM public.app_settings WHERE setting_key = 'sync.database_life';
    IF seen = life THEN
        RETURN false;
    END IF;
    INSERT INTO public.app_settings (setting_key, value, updated_at)
    VALUES ('sync.database_life', life, (extract(epoch FROM clock_timestamp()) * 1000)::bigint)
    ON CONFLICT (setting_key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at;
    IF seen IS NULL THEN
        RETURN false;
    END IF;
    FOR counter IN SELECT format('%I.%I', schemaname, sequencename)::regclass AS seq,
                          coalesce(last_value, start_value) AS reached, max_value
                     FROM pg_sequences WHERE schemaname = 'public' LOOP
        IF counter.max_value - counter.reached <= jump THEN
            RAISE EXCEPTION 'The counter % has no room to skip the ids lost with the restored backup', counter.seq;
        END IF;
        PERFORM setval(counter.seq, counter.reached + jump);
    END LOOP;
    RETURN true;
END;
$function$;

CREATE OR REPLACE FUNCTION public.stamp_form_history_position()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
    IF NEW.reported_by_user_id IS NOT NULL THEN
        INSERT INTO form_history_counters (reporter_id, position) VALUES (NEW.reported_by_user_id, 1)
        ON CONFLICT (reporter_id) DO UPDATE SET position = form_history_counters.position + 1
        RETURNING position INTO NEW.history_position;
    END IF;
    RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION public.update_sheet_accepted_entries()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE
    accepted bigint := CASE WHEN NEW.status IN ('SUBMITTED','APPROVED') THEN NEW.completed_at END;
BEGIN
    UPDATE log_sheet_entries SET accepted_at = accepted
     WHERE log_sheet_id = NEW.id AND accepted_at IS DISTINCT FROM accepted;
    RETURN NEW;
END $function$;

CREATE TABLE alarm_asset_settings (
    asset_id           bigint NOT NULL,
    own_rules_only     boolean NOT NULL,
    updated_by_user_id bigint,
    updated_at         bigint NOT NULL,
    CONSTRAINT alarm_asset_settings_pkey PRIMARY KEY (asset_id),
    CONSTRAINT alarm_asset_settings_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE
);
COMMENT ON TABLE alarm_asset_settings IS 'Per asset: own_rules_only = true means only the asset''s own alarm rules apply to it; its other parameters raise nothing. No row = the class and default rules apply as well.';

CREATE TABLE alarm_evaluation_requests (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_id       bigint,
    reason             character varying(30) NOT NULL,
    attempts           integer DEFAULT 0 NOT NULL,
    next_attempt_at    bigint NOT NULL,
    last_error         character varying(1000),
    created_at         bigint NOT NULL,
    form_submission_id bigint,
    CONSTRAINT alarm_evaluation_requests_pkey PRIMARY KEY (id),
    CONSTRAINT alarm_evaluation_requests_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE CASCADE,
    CONSTRAINT fk_alarm_eval_log_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT ck_alarm_eval_one_subject CHECK (((log_sheet_id IS NOT NULL) <> (form_submission_id IS NOT NULL)))
);
CREATE INDEX idx_alarm_eval_due ON alarm_evaluation_requests USING btree (next_attempt_at, id);

CREATE TABLE alarm_events (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    alarm_id           bigint NOT NULL,
    event_type         character varying(30) NOT NULL,
    occurred_at        bigint NOT NULL,
    actor_user_id      bigint,
    log_sheet_id       bigint,
    severity           character varying(10),
    value_text         character varying(1000),
    comment            character varying(1000),
    breach_cause       character varying(40),
    form_submission_id bigint,
    CONSTRAINT alarm_events_pkey PRIMARY KEY (id),
    CONSTRAINT alarm_events_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE SET NULL,
    CONSTRAINT fk_alarm_events_alarm FOREIGN KEY (alarm_id) REFERENCES alarms(id) ON DELETE CASCADE,
    CONSTRAINT fk_alarm_events_log_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE SET NULL,
    CONSTRAINT ck_alarm_events_breach_cause CHECK (((breach_cause IS NULL) OR ((breach_cause)::text = ANY ((ARRAY['BAND_WARNING'::character varying, 'BAND_DANGER'::character varying, 'RATE'::character varying, 'BAND_WARNING_AND_RATE'::character varying, 'BAND_DANGER_AND_RATE'::character varying])::text[]))))
);
CREATE INDEX idx_alarm_events_alarm ON alarm_events USING btree (alarm_id, occurred_at);
CREATE INDEX idx_alarm_events_form_submission ON alarm_events USING btree (form_submission_id) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_alarm_events_log_sheet ON alarm_events USING btree (log_sheet_id) WHERE (log_sheet_id IS NOT NULL);
COMMENT ON COLUMN alarm_events.form_submission_id IS 'The form filing whose reading this event is about (V66). At most one of log_sheet_id and form_submission_id is set; both are null for an event that is not about a reading.';

CREATE TABLE alarm_rule_asset_exceptions (
    id                   bigint DEFAULT nextval('alarm_rule_asset_exceptions_id_seq'::regclass) NOT NULL,
    alarm_rule_id        bigint NOT NULL,
    asset_id             bigint NOT NULL,
    field_definition_id  bigint NOT NULL,
    consecutive_readings integer NOT NULL,
    clear_after_readings integer,
    created_at           bigint NOT NULL,
    updated_at           bigint NOT NULL,
    CONSTRAINT alarm_rule_asset_exceptions_pkey PRIMARY KEY (id),
    CONSTRAINT alarm_rule_asset_exceptions_alarm_rule_id_fkey FOREIGN KEY (alarm_rule_id) REFERENCES alarm_rules(id) ON DELETE CASCADE,
    CONSTRAINT alarm_rule_asset_exceptions_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT alarm_rule_asset_exceptions_field_definition_id_fkey FOREIGN KEY (field_definition_id) REFERENCES field_definitions(id) ON DELETE CASCADE,
    CONSTRAINT ck_alarm_rule_asset_exceptions_clear_after CHECK (((clear_after_readings IS NULL) OR ((clear_after_readings >= 1) AND (clear_after_readings <= 20)))),
    CONSTRAINT ck_alarm_rule_asset_exceptions_consecutive CHECK (((consecutive_readings >= 1) AND (consecutive_readings <= 20)))
);
CREATE INDEX idx_alarm_rule_asset_exceptions_rule ON alarm_rule_asset_exceptions USING btree (alarm_rule_id);
CREATE UNIQUE INDEX uq_alarm_rule_asset_exceptions_asset_field ON alarm_rule_asset_exceptions USING btree (asset_id, field_definition_id);

CREATE TABLE alarm_rule_asset_fields (
    alarm_rule_id       bigint NOT NULL,
    asset_id            bigint NOT NULL,
    field_definition_id bigint NOT NULL,
    CONSTRAINT pk_alarm_rule_asset_fields PRIMARY KEY (alarm_rule_id, field_definition_id),
    CONSTRAINT uq_alarm_rule_asset_fields_asset_field UNIQUE (asset_id, field_definition_id),
    CONSTRAINT fk_alarm_rule_asset_fields_field FOREIGN KEY (field_definition_id) REFERENCES field_definitions(id) ON DELETE CASCADE,
    CONSTRAINT fk_alarm_rule_asset_fields_rule FOREIGN KEY (alarm_rule_id, asset_id) REFERENCES alarm_rules(id, asset_id) ON DELETE CASCADE
);
COMMENT ON TABLE alarm_rule_asset_fields IS 'The parameters an ASSET_FIELDS alarm rule governs on its one asset. A pair (asset, parameter) is listed by at most one asset rule; that rule then governs it ahead of any class or default rule.';

CREATE TABLE alarm_rule_fields (
    alarm_rule_id       bigint NOT NULL,
    field_definition_id bigint NOT NULL,
    CONSTRAINT alarm_rule_fields_pkey PRIMARY KEY (alarm_rule_id, field_definition_id),
    CONSTRAINT uq_alarm_rule_fields_field UNIQUE (field_definition_id),
    CONSTRAINT fk_alarm_rule_fields_field FOREIGN KEY (field_definition_id) REFERENCES field_definitions(id) ON DELETE CASCADE,
    CONSTRAINT fk_alarm_rule_fields_rule FOREIGN KEY (alarm_rule_id) REFERENCES alarm_rules(id) ON DELETE CASCADE
);
COMMENT ON TABLE alarm_rule_fields IS 'The parameters a FIELDS-scoped alarm rule governs. A parameter is listed by at most one rule; one listed by none is governed by the single ALL_FIELDS (default) rule, if active (V18).';

CREATE TABLE alarm_rules (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    trigger_severity     character varying(10) NOT NULL,
    consecutive_readings integer DEFAULT 1 NOT NULL,
    clear_after_readings integer DEFAULT 1 NOT NULL,
    window_days          integer,
    priority             character varying(10) DEFAULT 'MEDIUM'::character varying NOT NULL,
    expected_action      character varying(1000) NOT NULL,
    active               boolean DEFAULT true NOT NULL,
    created_by_user_id   bigint,
    updated_by_user_id   bigint,
    created_at           bigint NOT NULL,
    updated_at           bigint NOT NULL,
    scope                character varying(20) NOT NULL,
    name                 character varying(200) NOT NULL,
    asset_id             bigint,
    CONSTRAINT alarm_rules_pkey PRIMARY KEY (id),
    CONSTRAINT uq_alarm_rules_id_asset UNIQUE (id, asset_id),
    CONSTRAINT fk_alarm_rules_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT ck_alarm_rules_action CHECK ((length(btrim((expected_action)::text)) > 0)),
    CONSTRAINT ck_alarm_rules_asset_scope CHECK ((((scope)::text = 'ASSET_FIELDS'::text) = (asset_id IS NOT NULL))),
    CONSTRAINT ck_alarm_rules_clear_after CHECK (((clear_after_readings >= 1) AND (clear_after_readings <= 20))),
    CONSTRAINT ck_alarm_rules_consecutive CHECK (((consecutive_readings >= 1) AND (consecutive_readings <= 20))),
    CONSTRAINT ck_alarm_rules_name CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT ck_alarm_rules_priority CHECK (((priority)::text = ANY ((ARRAY['LOW'::character varying, 'MEDIUM'::character varying, 'HIGH'::character varying])::text[]))),
    CONSTRAINT ck_alarm_rules_scope CHECK (((scope)::text = ANY ((ARRAY['ALL_FIELDS'::character varying, 'FIELDS'::character varying, 'ASSET_FIELDS'::character varying])::text[]))),
    CONSTRAINT ck_alarm_rules_trigger CHECK (((trigger_severity)::text = ANY ((ARRAY['WARNING'::character varying, 'DANGER'::character varying])::text[]))),
    CONSTRAINT ck_alarm_rules_window CHECK (((window_days IS NULL) OR ((window_days >= 1) AND (window_days <= 365))))
);
CREATE INDEX idx_alarm_rules_asset ON alarm_rules USING btree (asset_id) WHERE (asset_id IS NOT NULL);
CREATE UNIQUE INDEX ux_alarm_rules_one_default ON alarm_rules USING btree (scope) WHERE ((scope)::text = 'ALL_FIELDS'::text);
COMMENT ON TABLE alarm_rules IS 'Which field definition raises an alarm, at what severity, after how many consecutive readings, and what the supervisor is expected to do (V17).';

CREATE TABLE alarm_webhook_deliveries (
    id               bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    event_id         character varying(36) NOT NULL,
    event_type       character varying(40) NOT NULL,
    alarm_id         bigint,
    payload          text NOT NULL,
    state            character varying(20) NOT NULL,
    attempts         integer DEFAULT 0 NOT NULL,
    next_attempt_at  bigint NOT NULL,
    last_attempt_at  bigint,
    last_status_code integer,
    last_error       character varying(1000),
    delivered_at     bigint,
    created_at       bigint NOT NULL,
    endpoint_id      bigint,
    endpoint_name    character varying(100),
    CONSTRAINT alarm_webhook_deliveries_pkey PRIMARY KEY (id),
    CONSTRAINT fk_alarm_webhook_alarm FOREIGN KEY (alarm_id) REFERENCES alarms(id) ON DELETE CASCADE,
    CONSTRAINT fk_alarm_webhook_deliveries_endpoint FOREIGN KEY (endpoint_id) REFERENCES alarm_webhook_endpoints(id) ON DELETE SET NULL,
    CONSTRAINT ck_alarm_webhook_state CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying])::text[])))
);
CREATE INDEX idx_alarm_webhook_deliveries_endpoint ON alarm_webhook_deliveries USING btree (endpoint_id) WHERE (endpoint_id IS NOT NULL);
CREATE INDEX idx_alarm_webhook_deliveries_state_id ON alarm_webhook_deliveries USING btree (state, id);
CREATE INDEX idx_alarm_webhook_due ON alarm_webhook_deliveries USING btree (state, next_attempt_at, id);
CREATE UNIQUE INDEX ux_alarm_webhook_deliveries_event_endpoint ON alarm_webhook_deliveries USING btree (event_id, endpoint_id);

CREATE TABLE alarm_webhook_endpoint_rules (
    endpoint_id   bigint NOT NULL,
    alarm_rule_id bigint NOT NULL,
    CONSTRAINT pk_alarm_webhook_endpoint_rules PRIMARY KEY (endpoint_id, alarm_rule_id),
    CONSTRAINT fk_alarm_webhook_endpoint_rules_endpoint FOREIGN KEY (endpoint_id) REFERENCES alarm_webhook_endpoints(id) ON DELETE CASCADE,
    CONSTRAINT fk_alarm_webhook_endpoint_rules_rule FOREIGN KEY (alarm_rule_id) REFERENCES alarm_rules(id)
);
CREATE INDEX idx_alarm_webhook_endpoint_rules_rule ON alarm_webhook_endpoint_rules USING btree (alarm_rule_id);

CREATE TABLE alarm_webhook_endpoints (
    id                      bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    name                    character varying(100) NOT NULL,
    url                     character varying(2000) NOT NULL,
    api_key                 character varying(500),
    signing_secret          character varying(100) NOT NULL,
    active                  boolean DEFAULT true NOT NULL,
    include_contact_details boolean DEFAULT true NOT NULL,
    event_types             character varying(100),
    rule_scope              character varying(20) DEFAULT 'ALL'::character varying NOT NULL,
    created_at              bigint NOT NULL,
    created_by_user_id      bigint,
    updated_at              bigint NOT NULL,
    CONSTRAINT alarm_webhook_endpoints_pkey PRIMARY KEY (id),
    CONSTRAINT ck_alarm_webhook_endpoints_events CHECK (((event_types IS NULL) OR ((event_types)::text ~ '^(ALARM_RAISED|ALARM_ESCALATED|ALARM_REPEATED)(,(ALARM_RAISED|ALARM_ESCALATED|ALARM_REPEATED))*$'::text))),
    CONSTRAINT ck_alarm_webhook_endpoints_name CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT ck_alarm_webhook_endpoints_rule_scope CHECK (((rule_scope)::text = ANY ((ARRAY['ALL'::character varying, 'SELECTED'::character varying])::text[]))),
    CONSTRAINT ck_alarm_webhook_endpoints_url CHECK (((url)::text ~* '^https?://'::text))
);
CREATE UNIQUE INDEX ux_alarm_webhook_endpoints_name_lower ON alarm_webhook_endpoints USING btree (lower((name)::text));

CREATE TABLE alarms (
    id                      bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    alarm_rule_id           bigint NOT NULL,
    asset_id                bigint NOT NULL,
    field_definition_id     bigint NOT NULL,
    field_key               character varying(255) NOT NULL,
    field_label             character varying(255),
    field_unit              character varying(100),
    asset_name              character varying(255),
    operational_unit_id     bigint,
    log_sheet_id            bigint,
    state                   character varying(20) NOT NULL,
    severity                character varying(10) NOT NULL,
    priority                character varying(10) NOT NULL,
    trigger_severity        character varying(10) NOT NULL,
    consecutive_readings    integer NOT NULL,
    clear_after_readings    integer NOT NULL,
    expected_action         character varying(1000),
    occurrence_count        integer NOT NULL,
    condition_met_at        bigint NOT NULL,
    first_reading_at        bigint NOT NULL,
    last_reading_at         bigint NOT NULL,
    last_value              character varying(1000),
    returned_to_normal_at   bigint,
    acknowledged_by_user_id bigint,
    acknowledged_at         bigint,
    ack_comment             character varying(1000),
    closed_by_user_id       bigint,
    closed_at               bigint,
    close_reason            character varying(30),
    close_comment           character varying(1000),
    created_at              bigint NOT NULL,
    updated_at              bigint NOT NULL,
    version                 bigint DEFAULT 0 NOT NULL,
    form_submission_id      bigint,
    last_breach_cause       character varying(40),
    CONSTRAINT alarms_pkey PRIMARY KEY (id),
    CONSTRAINT alarms_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE SET NULL,
    CONSTRAINT fk_alarms_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT fk_alarms_log_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE SET NULL,
    CONSTRAINT fk_alarms_rule FOREIGN KEY (alarm_rule_id) REFERENCES alarm_rules(id) ON DELETE RESTRICT,
    CONSTRAINT fk_alarms_unit FOREIGN KEY (operational_unit_id) REFERENCES operational_units(id) ON DELETE SET NULL,
    CONSTRAINT ck_alarms_closed_has_reason CHECK (((((state)::text = 'CLOSED'::text) AND (close_reason IS NOT NULL) AND (closed_at IS NOT NULL)) OR (((state)::text <> 'CLOSED'::text) AND (close_reason IS NULL) AND (closed_at IS NULL)))),
    CONSTRAINT ck_alarms_last_breach_cause CHECK (((last_breach_cause IS NULL) OR ((last_breach_cause)::text = ANY ((ARRAY['BAND_WARNING'::character varying, 'BAND_DANGER'::character varying, 'RATE'::character varying, 'BAND_WARNING_AND_RATE'::character varying, 'BAND_DANGER_AND_RATE'::character varying])::text[])))),
    CONSTRAINT ck_alarms_occurrences CHECK ((occurrence_count >= 1)),
    CONSTRAINT ck_alarms_priority CHECK (((priority)::text = ANY ((ARRAY['LOW'::character varying, 'MEDIUM'::character varying, 'HIGH'::character varying])::text[]))),
    CONSTRAINT ck_alarms_severity CHECK (((severity)::text = ANY ((ARRAY['WARNING'::character varying, 'DANGER'::character varying])::text[]))),
    CONSTRAINT ck_alarms_state CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'ACKNOWLEDGED'::character varying, 'CLOSED'::character varying])::text[]))),
    CONSTRAINT ck_alarms_trigger CHECK (((trigger_severity)::text = ANY ((ARRAY['WARNING'::character varying, 'DANGER'::character varying])::text[])))
);
CREATE INDEX idx_alarms_asset_field_last_reading ON alarms USING btree (asset_id, field_definition_id, last_reading_at);
CREATE INDEX idx_alarms_form_submission ON alarms USING btree (form_submission_id) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_alarms_log_sheet ON alarms USING btree (log_sheet_id) WHERE (log_sheet_id IS NOT NULL);
CREATE INDEX idx_alarms_rule_state ON alarms USING btree (alarm_rule_id, state);
CREATE INDEX idx_alarms_unit_state ON alarms USING btree (operational_unit_id, state);
CREATE UNIQUE INDEX ux_alarms_one_live_per_asset_and_field ON alarms USING btree (asset_id, field_definition_id) WHERE ((state)::text <> 'CLOSED'::text);
COMMENT ON TABLE alarms IS 'One row per alarm condition (asset x rule), OPEN -> ACKNOWLEDGED -> CLOSED. Repeated breaching readings update the live row; they never add a second one (V17).';

CREATE TABLE api_key_categories (
    api_key_id  bigint NOT NULL,
    category_id bigint NOT NULL,
    CONSTRAINT pk_api_key_categories PRIMARY KEY (api_key_id, category_id),
    CONSTRAINT fk_api_key_categories_category FOREIGN KEY (category_id) REFERENCES log_sheet_categories(id),
    CONSTRAINT fk_api_key_categories_key FOREIGN KEY (api_key_id) REFERENCES api_keys(id) ON DELETE CASCADE
);
CREATE INDEX idx_api_key_categories_category_id ON api_key_categories USING btree (category_id);

CREATE TABLE api_key_forms (
    api_key_id         bigint NOT NULL,
    form_definition_id bigint NOT NULL,
    CONSTRAINT pk_api_key_forms PRIMARY KEY (api_key_id, form_definition_id),
    CONSTRAINT fk_api_key_forms_form FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE CASCADE,
    CONSTRAINT fk_api_key_forms_key FOREIGN KEY (api_key_id) REFERENCES api_keys(id) ON DELETE CASCADE
);
CREATE INDEX idx_api_key_forms_form ON api_key_forms USING btree (form_definition_id);

CREATE TABLE api_key_usage (
    id           bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    api_key_id   bigint,
    key_id       character varying(64),
    client_name  character varying(255),
    method       character varying(10) NOT NULL,
    path         character varying(512) NOT NULL,
    query_string character varying(1000),
    status_code  integer NOT NULL,
    outcome      character varying(32) NOT NULL,
    result_count integer,
    duration_ms  bigint,
    ip_address   character varying(64),
    user_agent   character varying(512),
    requested_at bigint NOT NULL,
    CONSTRAINT api_key_usage_pkey PRIMARY KEY (id),
    CONSTRAINT fk_api_key_usage_key FOREIGN KEY (api_key_id) REFERENCES api_keys(id)
);
CREATE INDEX idx_api_key_usage_key_requested ON api_key_usage USING btree (api_key_id, requested_at);
CREATE INDEX idx_api_key_usage_requested_at ON api_key_usage USING btree (requested_at);

CREATE TABLE api_keys (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    client_name        character varying(255) NOT NULL,
    description        character varying(1000),
    key_id             character varying(64) NOT NULL,
    secret_hash        character varying(64) NOT NULL,
    prefix             character varying(32) NOT NULL,
    active             boolean DEFAULT true NOT NULL,
    created_at         bigint NOT NULL,
    created_by_user_id bigint,
    expires_at         bigint,
    revoked_at         bigint,
    revoked_by         bigint,
    revoke_reason      character varying(500),
    last_used_at       bigint,
    scope_statuses     character varying(100),
    form_scope         character varying(10) DEFAULT 'NONE'::character varying NOT NULL,
    attachment_access  boolean DEFAULT false NOT NULL,
    need_status_write  boolean DEFAULT false NOT NULL,
    CONSTRAINT api_keys_pkey PRIMARY KEY (id),
    CONSTRAINT uk_api_keys_key_id UNIQUE (key_id),
    CONSTRAINT fk_api_keys_created_by FOREIGN KEY (created_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_api_keys_revoked_by FOREIGN KEY (revoked_by) REFERENCES users(id),
    CONSTRAINT ck_api_keys_form_scope CHECK (((form_scope)::text = ANY ((ARRAY['NONE'::character varying, 'ALL'::character varying, 'SELECTED'::character varying])::text[]))),
    CONSTRAINT ck_api_keys_scope_statuses CHECK (((scope_statuses IS NULL) OR ((scope_statuses)::text ~ '^(SUBMITTED|APPROVED|VOIDED|EXPIRED|CANCELLED)(,(SUBMITTED|APPROVED|VOIDED|EXPIRED|CANCELLED))*$'::text)))
);
CREATE INDEX idx_api_keys_revoked_at ON api_keys USING btree (revoked_at);
CREATE UNIQUE INDEX ux_api_keys_client_name_live ON api_keys USING btree (lower((client_name)::text)) WHERE (revoked_at IS NULL);
COMMENT ON COLUMN api_keys.attachment_access IS 'V69: whether this key may download attachment files through /integration/v1/**/attachments/{id}/content. FALSE by default.';

CREATE TABLE api_sessions (
    id                    bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    jti                   character varying(64) NOT NULL,
    user_id               bigint NOT NULL,
    username              character varying(255),
    device_label          character varying(255),
    user_agent            character varying(512),
    ip_address            character varying(64),
    issued_at             bigint NOT NULL,
    expires_at            bigint NOT NULL,
    last_seen_at          bigint,
    revoked_at            bigint,
    revoked_by            bigint,
    revoke_reason         character varying(32),
    device_id             bigint,
    undelivered_count     integer,
    undelivered_oldest_at bigint,
    backlog_reported_at   bigint,
    wipe_inventory        character varying(512),
    app_version           character varying(64),
    CONSTRAINT api_sessions_pkey PRIMARY KEY (id),
    CONSTRAINT uk_api_sessions_jti UNIQUE (jti),
    CONSTRAINT fk_api_sessions_device FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE RESTRICT,
    CONSTRAINT fk_api_sessions_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT ck_api_sessions_undelivered_count CHECK (((undelivered_count IS NULL) OR (undelivered_count >= 0)))
);
CREATE INDEX idx_api_sessions_device_newest ON api_sessions USING btree (device_id, id DESC) WHERE (device_id IS NOT NULL);
CREATE INDEX idx_api_sessions_expires_at ON api_sessions USING btree (expires_at);
CREATE INDEX idx_api_sessions_user_newest ON api_sessions USING btree (user_id, id DESC);
CREATE UNIQUE INDEX ux_api_sessions_one_active ON api_sessions USING btree (user_id) WHERE (revoked_at IS NULL);

CREATE TABLE app_settings (
    setting_key character varying(100) NOT NULL,
    value       character varying(500) NOT NULL,
    updated_at  bigint,
    CONSTRAINT app_settings_pkey PRIMARY KEY (setting_key)
);

CREATE TABLE asset_activation_history (
    id            bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    asset_id      bigint NOT NULL,
    was_active    boolean,
    is_active     boolean NOT NULL,
    change_type   character varying(20) NOT NULL,
    actor_user_id bigint,
    changed_at    bigint NOT NULL,
    CONSTRAINT asset_activation_history_pkey PRIMARY KEY (id),
    CONSTRAINT fk_asset_activation_history_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT fk_asset_activation_history_user FOREIGN KEY (actor_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_asset_activation_history_change_type CHECK (((change_type)::text = ANY ((ARRAY['CREATED'::character varying, 'ACTIVATED'::character varying, 'DEACTIVATED'::character varying])::text[])))
);
CREATE INDEX idx_asset_activation_history_asset ON asset_activation_history USING btree (asset_id, changed_at DESC);

CREATE TABLE asset_classes (
    id         bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    name       character varying(255) NOT NULL,
    created_at bigint,
    updated_at bigint,
    parent_id  bigint,
    CONSTRAINT asset_classes_pkey PRIMARY KEY (id),
    CONSTRAINT asset_classes_parent_id_fkey FOREIGN KEY (parent_id) REFERENCES asset_classes(id) ON DELETE RESTRICT
);
CREATE INDEX idx_asset_classes_parent_id ON asset_classes USING btree (parent_id) WHERE (parent_id IS NOT NULL);
CREATE INDEX idx_asset_classes_updated_at ON asset_classes USING btree (updated_at);
CREATE UNIQUE INDEX ux_asset_classes_name_lower ON asset_classes USING btree (lower((name)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON asset_classes REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON asset_classes REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON asset_classes FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON asset_classes REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER trg_asset_classes_single_level BEFORE INSERT OR UPDATE OF parent_id, id ON asset_classes FOR EACH ROW EXECUTE FUNCTION asset_classes_enforce_single_level();

CREATE TABLE asset_condition_events (
    id            bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    asset_id      bigint NOT NULL,
    event_type    character varying(16) NOT NULL,
    state_before  character varying(16),
    state_after   character varying(16),
    note          character varying(1000),
    actor_user_id bigint,
    occurred_at   bigint NOT NULL,
    CONSTRAINT asset_condition_events_pkey PRIMARY KEY (id),
    CONSTRAINT asset_condition_events_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT asset_condition_events_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT ck_asset_condition_events_type CHECK (((event_type)::text = ANY ((ARRAY['SUGGESTED'::character varying, 'REVIEWED'::character varying, 'REVIEW_CLEARED'::character varying])::text[])))
);
CREATE INDEX idx_asset_condition_events_asset ON asset_condition_events USING btree (asset_id, occurred_at DESC, id DESC);

CREATE TABLE asset_conditions (
    asset_id            bigint NOT NULL,
    suggested_state     character varying(16) NOT NULL,
    suggested_reason    character varying(500),
    suggested_at        bigint NOT NULL,
    reviewed_state      character varying(16),
    review_note         character varying(1000),
    review_basis        character varying(16),
    reviewed_at         bigint,
    reviewed_by_user_id bigint,
    effective_state     character varying(16) NOT NULL,
    updated_at          bigint NOT NULL,
    CONSTRAINT asset_conditions_pkey PRIMARY KEY (asset_id),
    CONSTRAINT asset_conditions_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT asset_conditions_reviewed_by_user_id_fkey FOREIGN KEY (reviewed_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_asset_conditions_effective CHECK (((effective_state)::text = (COALESCE(reviewed_state, suggested_state))::text)),
    CONSTRAINT ck_asset_conditions_review_complete CHECK ((((reviewed_state IS NULL) = (reviewed_at IS NULL)) AND ((reviewed_state IS NULL) OR ((review_note IS NOT NULL) AND (review_basis IS NOT NULL))))),
    CONSTRAINT ck_asset_conditions_reviewed CHECK (((reviewed_state IS NULL) OR ((reviewed_state)::text = ANY ((ARRAY['NORMAL'::character varying, 'MONITORING'::character varying, 'WARNING'::character varying, 'DANGER'::character varying, 'CRITICAL'::character varying, 'UNKNOWN'::character varying])::text[])))),
    CONSTRAINT ck_asset_conditions_suggested CHECK (((suggested_state)::text = ANY ((ARRAY['NORMAL'::character varying, 'MONITORING'::character varying, 'WARNING'::character varying, 'DANGER'::character varying])::text[])))
);
CREATE INDEX idx_asset_conditions_effective ON asset_conditions USING btree (effective_state, updated_at DESC, asset_id);

CREATE TABLE asset_directory_revision (
    source_table text NOT NULL,
    revision     uuid DEFAULT gen_random_uuid() NOT NULL,
    CONSTRAINT asset_directory_revision_pkey PRIMARY KEY (source_table)
);

CREATE TABLE asset_entries (
    id              bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    asset_code      character varying(255) NOT NULL,
    nfc_tag_id      character varying(255),
    nfc_serial      character varying(255),
    class_id        bigint,
    asset_name      character varying(255),
    asset_name_fa   character varying(255),
    sub_function_id bigint NOT NULL,
    description     character varying(500),
    active          boolean DEFAULT true NOT NULL,
    status          character varying(30),
    created_at      bigint,
    updated_at      bigint,
    field_source    character varying(16) DEFAULT 'INHERIT'::character varying NOT NULL,
    field_overrides jsonb,
    field_bindings  jsonb DEFAULT '{}'::jsonb NOT NULL,
    criticality     character varying(20),
    search_text     text GENERATED ALWAYS AS (asset_search_norm((((((((asset_code)::text || ' '::text) || (COALESCE(asset_name, ''::character varying))::text) || ' '::text) || (COALESCE(asset_name_fa, ''::character varying))::text) || ' '::text) || (COALESCE(nfc_tag_id, ''::character varying))::text))) STORED,
    CONSTRAINT asset_entries_pkey PRIMARY KEY (id),
    CONSTRAINT fk_asset_entries_class FOREIGN KEY (class_id) REFERENCES asset_classes(id) ON DELETE RESTRICT,
    CONSTRAINT fk_asset_entries_sub_function FOREIGN KEY (sub_function_id) REFERENCES sub_functions(id) ON DELETE RESTRICT,
    CONSTRAINT ck_asset_entries_criticality CHECK (((criticality IS NULL) OR ((criticality)::text = ANY ((ARRAY['CRITICAL'::character varying, 'IMPORTANT'::character varying, 'NORMAL'::character varying])::text[])))),
    CONSTRAINT ck_asset_entries_field_overrides_match_source CHECK (((((field_source)::text = 'INHERIT'::text) AND (field_overrides IS NULL)) OR (((field_source)::text <> 'INHERIT'::text) AND (field_overrides IS NOT NULL)))),
    CONSTRAINT ck_asset_entries_field_source CHECK (((field_source)::text = ANY ((ARRAY['INHERIT'::character varying, 'RANGES_ONLY'::character varying, 'FULL'::character varying])::text[])))
);
CREATE INDEX idx_asset_entries_active_code_prefix ON asset_entries USING btree (lower((asset_code)::text) COLLATE "C") WHERE active;
CREATE INDEX idx_asset_entries_active_tag_prefix ON asset_entries USING btree (lower((nfc_tag_id)::text) COLLATE "C") WHERE (active AND (nfc_tag_id IS NOT NULL));
CREATE INDEX idx_asset_entries_class_id ON asset_entries USING btree (class_id);
CREATE INDEX idx_asset_entries_class_sub_function ON asset_entries USING btree (class_id, sub_function_id);
CREATE INDEX idx_asset_entries_field_source ON asset_entries USING btree (field_source) WHERE ((field_source)::text <> 'INHERIT'::text);
CREATE INDEX idx_asset_entries_search_trgm ON asset_entries USING gin (search_text gin_trgm_ops);
CREATE INDEX idx_asset_entries_updated_at ON asset_entries USING btree (updated_at);
CREATE UNIQUE INDEX ux_asset_entries_active_sub_function ON asset_entries USING btree (sub_function_id) WHERE active;
CREATE UNIQUE INDEX ux_asset_entries_asset_code_lower ON asset_entries USING btree (lower((asset_code)::text));
CREATE UNIQUE INDEX ux_asset_entries_nfc_serial_lower ON asset_entries USING btree (lower((nfc_serial)::text));
CREATE UNIQUE INDEX ux_asset_entries_nfc_tag_id_lower ON asset_entries USING btree (lower((nfc_tag_id)::text));
CREATE TRIGGER asset_field_binding_change BEFORE INSERT OR UPDATE OF field_overrides ON asset_entries FOR EACH ROW EXECUTE FUNCTION maintain_asset_field_bindings();
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON asset_entries REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON asset_entries REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON asset_entries FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON asset_entries REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
COMMENT ON COLUMN asset_entries.search_text IS 'V80: code, names and tag as asset_search_norm compares them. For matching only; never shown.';

CREATE TABLE asset_maintenance_need_events (
    id            bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    need_id       bigint NOT NULL,
    event_type    character varying(20) NOT NULL,
    state_before  character varying(16),
    state_after   character varying(16) NOT NULL,
    note          character varying(1000),
    actor_user_id bigint,
    occurred_at   bigint NOT NULL,
    CONSTRAINT asset_maintenance_need_events_pkey PRIMARY KEY (id),
    CONSTRAINT asset_maintenance_need_events_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT asset_maintenance_need_events_need_id_fkey FOREIGN KEY (need_id) REFERENCES asset_maintenance_needs(id) ON DELETE CASCADE,
    CONSTRAINT ck_maintenance_need_events_type CHECK (((event_type)::text = ANY ((ARRAY['RAISED'::character varying, 'STARTED'::character varying, 'DONE'::character varying, 'CANCELLED'::character varying, 'SOURCE_WITHDRAWN'::character varying, 'SOURCE_RESTORED'::character varying, 'ACTION_REQUESTED'::character varying, 'ACTION_RESENT'::character varying, 'ACTION_SENT'::character varying, 'ACTION_ACCEPTED'::character varying, 'ACTION_REJECTED'::character varying, 'ACTION_FAILED'::character varying, 'ACTION_COMPLETED'::character varying])::text[])))
);
CREATE INDEX idx_maintenance_need_events_need ON asset_maintenance_need_events USING btree (need_id, occurred_at, id);

CREATE TABLE asset_maintenance_needs (
    id                  bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    asset_id            bigint NOT NULL,
    asset_code          character varying(255),
    asset_name          character varying(255),
    need_type_code      character varying(120) NOT NULL,
    need_type_label     character varying(255) NOT NULL,
    priority            character varying(8) NOT NULL,
    state               character varying(16) NOT NULL,
    description         character varying(2000),
    operational_unit_id bigint,
    form_submission_id  bigint,
    form_definition_id  bigint,
    raised_by_user_id   bigint,
    raised_at           bigint NOT NULL,
    started_at          bigint,
    started_by_user_id  bigint,
    closed_at           bigint,
    closed_by_user_id   bigint,
    close_note          character varying(1000),
    close_reason        character varying(20),
    created_at          bigint NOT NULL,
    updated_at          bigint NOT NULL,
    alarm_id            bigint,
    close_note_shared   boolean DEFAULT false NOT NULL,
    CONSTRAINT asset_maintenance_needs_pkey PRIMARY KEY (id),
    CONSTRAINT asset_maintenance_needs_alarm_id_fkey FOREIGN KEY (alarm_id) REFERENCES alarms(id) ON DELETE RESTRICT,
    CONSTRAINT asset_maintenance_needs_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE RESTRICT,
    CONSTRAINT asset_maintenance_needs_closed_by_user_id_fkey FOREIGN KEY (closed_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT asset_maintenance_needs_form_definition_id_fkey FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE RESTRICT,
    CONSTRAINT asset_maintenance_needs_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE RESTRICT,
    CONSTRAINT asset_maintenance_needs_operational_unit_id_fkey FOREIGN KEY (operational_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT asset_maintenance_needs_raised_by_user_id_fkey FOREIGN KEY (raised_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT asset_maintenance_needs_started_by_user_id_fkey FOREIGN KEY (started_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_maintenance_needs_close_reason CHECK (((close_reason IS NULL) OR ((close_reason)::text = ANY ((ARRAY['DONE'::character varying, 'CANCELLED'::character varying, 'SOURCE_WITHDRAWN'::character varying])::text[])))),
    CONSTRAINT ck_maintenance_needs_closed CHECK (((((state)::text = ANY ((ARRAY['DONE'::character varying, 'CANCELLED'::character varying])::text[])) = (closed_at IS NOT NULL)) AND ((closed_at IS NULL) = (close_reason IS NULL)))),
    CONSTRAINT ck_maintenance_needs_closed_note CHECK (((close_reason IS NULL) OR ((close_reason)::text = 'SOURCE_WITHDRAWN'::text) OR (close_note IS NOT NULL))),
    CONSTRAINT ck_maintenance_needs_filing_has_form CHECK (((form_submission_id IS NULL) = (form_definition_id IS NULL))),
    CONSTRAINT ck_maintenance_needs_one_source CHECK (((form_submission_id IS NOT NULL) <> (alarm_id IS NOT NULL))),
    CONSTRAINT ck_maintenance_needs_priority CHECK (((priority)::text = ANY ((ARRAY['LOW'::character varying, 'MEDIUM'::character varying, 'HIGH'::character varying])::text[]))),
    CONSTRAINT ck_maintenance_needs_started CHECK ((((state)::text <> 'IN_PROGRESS'::text) OR (started_at IS NOT NULL))),
    CONSTRAINT ck_maintenance_needs_state CHECK (((state)::text = ANY ((ARRAY['OPEN'::character varying, 'IN_PROGRESS'::character varying, 'DONE'::character varying, 'CANCELLED'::character varying])::text[])))
);
CREATE INDEX idx_maintenance_needs_live_asset ON asset_maintenance_needs USING btree (asset_id) WHERE ((state)::text = ANY ((ARRAY['OPEN'::character varying, 'IN_PROGRESS'::character varying])::text[]));
CREATE INDEX idx_maintenance_needs_state_raised ON asset_maintenance_needs USING btree (state, raised_at DESC, id DESC);
CREATE INDEX idx_maintenance_needs_unit_state ON asset_maintenance_needs USING btree (operational_unit_id, state, raised_at DESC, id DESC);
CREATE UNIQUE INDEX ux_maintenance_needs_alarm_type ON asset_maintenance_needs USING btree (alarm_id, need_type_code) WHERE (alarm_id IS NOT NULL);
CREATE UNIQUE INDEX ux_maintenance_needs_submission_type ON asset_maintenance_needs USING btree (form_submission_id, need_type_code);
COMMENT ON COLUMN asset_maintenance_needs.operational_unit_id IS 'The first owner in maintenance_need_units; access is judged there (V92).';
COMMENT ON COLUMN asset_maintenance_needs.alarm_id IS 'V67: the alarm a person raised this need from. Exactly one of form_submission_id and alarm_id is set. The system never withdraws a need raised from an alarm.';
COMMENT ON COLUMN asset_maintenance_needs.close_note_shared IS 'The closer was told that the reporter reads the note; false for a note from before (V92).';

CREATE TABLE asset_status_change_requests (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    asset_id             bigint NOT NULL,
    requested_status     character varying(30),
    previous_status      character varying(30),
    applied_old_status   character varying(30),
    status               character varying(20) NOT NULL,
    source               character varying(20) NOT NULL,
    log_sheet_id         bigint,
    log_sheet_entry_id   bigint,
    field_key            character varying(255),
    reason               character varying(1000),
    requested_by_user_id bigint,
    requested_at         bigint NOT NULL,
    decided_by_user_id   bigint,
    decided_at           bigint,
    decision_note        character varying(1000),
    created_at           bigint,
    updated_at           bigint,
    reading_recorded_at  bigint,
    CONSTRAINT asset_status_change_requests_pkey PRIMARY KEY (id),
    CONSTRAINT fk_ascr_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT fk_ascr_decided_by FOREIGN KEY (decided_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_ascr_log_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE SET NULL,
    CONSTRAINT fk_ascr_requested_by FOREIGN KEY (requested_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_ascr_source CHECK (((source)::text = ANY ((ARRAY['LOG_SHEET'::character varying, 'MANUAL'::character varying])::text[]))),
    CONSTRAINT ck_ascr_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))
);
CREATE INDEX idx_ascr_asset ON asset_status_change_requests USING btree (asset_id, id DESC);
CREATE INDEX idx_ascr_log_sheet ON asset_status_change_requests USING btree (log_sheet_id);
CREATE INDEX idx_ascr_pending ON asset_status_change_requests USING btree (requested_at) WHERE ((status)::text = 'PENDING'::text);

CREATE TABLE asset_status_history (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    asset_id           bigint NOT NULL,
    old_status         character varying(30),
    new_status         character varying(30),
    change_type        character varying(20) NOT NULL,
    source             character varying(20) NOT NULL,
    log_sheet_id       bigint,
    log_sheet_entry_id bigint,
    field_key          character varying(255),
    actor_user_id      bigint,
    changed_at         bigint NOT NULL,
    reverted_at        bigint,
    request_id         bigint,
    CONSTRAINT asset_status_history_pkey PRIMARY KEY (id),
    CONSTRAINT fk_asset_status_history_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT fk_asset_status_history_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE SET NULL,
    CONSTRAINT fk_asset_status_history_user FOREIGN KEY (actor_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_asset_status_history_change_type CHECK (((change_type)::text = ANY ((ARRAY['APPLIED'::character varying, 'REVERTED'::character varying])::text[]))),
    CONSTRAINT ck_asset_status_history_source CHECK (((source)::text = ANY ((ARRAY['LOG_SHEET'::character varying, 'MANUAL'::character varying])::text[])))
);
CREATE INDEX idx_asset_status_history_active ON asset_status_history USING btree (log_sheet_id) WHERE ((reverted_at IS NULL) AND ((change_type)::text = 'APPLIED'::text));
CREATE INDEX idx_asset_status_history_asset ON asset_status_history USING btree (asset_id, changed_at DESC);

CREATE TABLE attachments (
    id                    character varying(36) NOT NULL,
    log_sheet_id          bigint,
    asset_id              bigint,
    field_key             character varying(255) NOT NULL,
    kind                  character varying(10) NOT NULL,
    mime_type             character varying(100) NOT NULL,
    size_bytes            bigint NOT NULL,
    sha256                character varying(64),
    width                 integer,
    height                integer,
    duration_ms           bigint,
    storage_key           character varying(255) NOT NULL,
    uploaded_at           bigint NOT NULL,
    created_by_user_id    bigint,
    void_submission_id    bigint,
    form_submission_id    bigint,
    line_row_id           character varying(64),
    line_column_key       character varying(100),
    reclaimed_at          bigint,
    verification_check_id bigint,
    verification_use_id   bigint,
    verification_stage    character varying(100),
    CONSTRAINT attachments_pkey PRIMARY KEY (id),
    CONSTRAINT uk_attachments_storage_key UNIQUE (storage_key),
    CONSTRAINT attachments_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE CASCADE,
    CONSTRAINT attachments_void_submission_id_fkey FOREIGN KEY (void_submission_id) REFERENCES log_sheet_void_submissions(id) ON DELETE CASCADE,
    CONSTRAINT fk_attachments_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_attachments_log_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT fk_attachments_user FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_attachments_verification_check FOREIGN KEY (verification_check_id) REFERENCES form_verification_checks(id) ON DELETE RESTRICT,
    CONSTRAINT fk_attachments_verification_use FOREIGN KEY (verification_use_id) REFERENCES form_verification_uses(id) ON DELETE RESTRICT,
    CONSTRAINT ck_attachments_kind CHECK (((kind)::text = ANY ((ARRAY['IMAGE'::character varying, 'AUDIO'::character varying, 'VIDEO'::character varying])::text[]))),
    CONSTRAINT ck_attachments_one_owner CHECK ((num_nonnulls(log_sheet_id, form_submission_id, verification_check_id) = 1)),
    CONSTRAINT ck_attachments_verification_shape CHECK ((((verification_check_id IS NULL) AND (verification_use_id IS NULL) AND (verification_stage IS NULL)) OR ((verification_check_id IS NOT NULL) AND (verification_stage IS NOT NULL)))),
    CONSTRAINT ck_attachments_void_needs_log_sheet CHECK (((void_submission_id IS NULL) OR (log_sheet_id IS NOT NULL)))
);
CREATE INDEX idx_attachments_asset_field ON attachments USING btree (log_sheet_id, asset_id, field_key);
CREATE INDEX idx_attachments_form_field ON attachments USING btree (form_submission_id, field_key) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_attachments_form_line ON attachments USING btree (form_submission_id, field_key, line_row_id, line_column_key) WHERE ((form_submission_id IS NOT NULL) AND (line_row_id IS NOT NULL));
CREATE INDEX idx_attachments_form_submission_id ON attachments USING btree (form_submission_id) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_attachments_log_sheet_id ON attachments USING btree (log_sheet_id);
CREATE INDEX idx_attachments_reclaimed ON attachments USING btree (reclaimed_at, id) WHERE (reclaimed_at IS NOT NULL);
CREATE INDEX idx_attachments_sheet_field ON attachments USING btree (log_sheet_id, field_key) WHERE (asset_id IS NULL);
CREATE INDEX idx_attachments_verification_unclaimed ON attachments USING btree (verification_check_id, uploaded_at) WHERE ((verification_check_id IS NOT NULL) AND (verification_use_id IS NULL));
CREATE INDEX idx_attachments_verification_use ON attachments USING btree (verification_use_id) WHERE (verification_use_id IS NOT NULL);
CREATE TRIGGER trg_round_file_change AFTER INSERT OR DELETE OR UPDATE ON attachments FOR EACH ROW EXECUTE FUNCTION record_round_file_change();
COMMENT ON COLUMN attachments.asset_id IS 'The asset this media belongs to, or NULL when it answers the ROUND''s own question — a question asked once per sheet rather than once per asset (V9/V10).';
COMMENT ON COLUMN attachments.void_submission_id IS 'Set when the file is evidence for one voided submission rather than part of the live round; NULL otherwise.';

CREATE TABLE audit_log (
    id             bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    entity_type    character varying(100) NOT NULL,
    entity_id      character varying(255),
    action         character varying(20) NOT NULL,
    actor_user_id  bigint,
    actor_username character varying(255),
    source         character varying(20),
    request_id     character varying(64),
    changes        jsonb,
    recorded_at    bigint NOT NULL,
    CONSTRAINT audit_log_pkey PRIMARY KEY (id)
);
CREATE INDEX idx_audit_log_entity ON audit_log USING btree (entity_type, entity_id);
CREATE INDEX idx_audit_log_recorded_at ON audit_log USING btree (recorded_at DESC);
COMMENT ON COLUMN audit_log.actor_user_id IS 'Who made the change, as a historical fact — deliberately NOT a foreign key. Audit rows are written asynchronously and can land after the account is deleted; a foreign key makes that write fail and the row is lost. actor_username is denormalised alongside and is the field to read: it survives deletion and rename, and it is what the audit screen shows.';

CREATE TABLE custom_report_roles (
    report_id bigint NOT NULL,
    role_id   bigint NOT NULL,
    CONSTRAINT custom_report_roles_pkey PRIMARY KEY (report_id, role_id),
    CONSTRAINT custom_report_roles_report_id_fkey FOREIGN KEY (report_id) REFERENCES custom_reports(id) ON DELETE CASCADE,
    CONSTRAINT custom_report_roles_role_id_fkey FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE CASCADE
);
CREATE INDEX idx_custom_report_roles_role ON custom_report_roles USING btree (role_id);

CREATE TABLE custom_report_runs (
    id           bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    report_id    bigint,
    report_title character varying(150),
    version_id   bigint,
    purpose      character varying(10) NOT NULL,
    user_id      bigint,
    username     character varying(255),
    all_units    boolean NOT NULL,
    unit_count   integer,
    filters      jsonb,
    started_at   bigint NOT NULL,
    duration_ms  bigint NOT NULL,
    row_count    integer,
    outcome      character varying(12) NOT NULL,
    error_text   character varying(1000),
    CONSTRAINT custom_report_runs_pkey PRIMARY KEY (id),
    CONSTRAINT custom_report_runs_report_id_fkey FOREIGN KEY (report_id) REFERENCES custom_reports(id) ON DELETE SET NULL,
    CONSTRAINT ck_custom_report_runs_outcome CHECK (((outcome)::text = ANY ((ARRAY['OK'::character varying, 'BUSY'::character varying, 'TIMEOUT'::character varying, 'FAILED'::character varying])::text[]))),
    CONSTRAINT ck_custom_report_runs_purpose CHECK (((purpose)::text = ANY ((ARRAY['SCREEN'::character varying, 'EXCEL'::character varying, 'PRINT'::character varying, 'TEST'::character varying])::text[])))
);
CREATE INDEX idx_custom_report_runs_report ON custom_report_runs USING btree (report_id, started_at DESC);
CREATE INDEX idx_custom_report_runs_started ON custom_report_runs USING btree (started_at);

CREATE TABLE custom_report_scopes (
    token_hash bytea NOT NULL,
    all_units  boolean NOT NULL,
    unit_ids   bigint[] NOT NULL,
    expires_at bigint NOT NULL,
    CONSTRAINT custom_report_scopes_pkey PRIMARY KEY (token_hash)
);
CREATE INDEX idx_custom_report_scopes_expiry ON custom_report_scopes USING btree (expires_at);
COMMENT ON TABLE custom_report_scopes IS 'V78: the unit scope of a running report, by the SHA-256 of its token; deleted when the run ends';

CREATE TABLE custom_report_versions (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    report_id          bigint NOT NULL,
    version_no         integer NOT NULL,
    query_text         text NOT NULL,
    parameters         jsonb NOT NULL,
    chart              jsonb,
    created_by_user_id bigint,
    created_at         bigint NOT NULL,
    CONSTRAINT custom_report_versions_pkey PRIMARY KEY (id),
    CONSTRAINT ux_custom_report_versions_no UNIQUE (report_id, version_no),
    CONSTRAINT custom_report_versions_created_by_user_id_fkey FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT custom_report_versions_report_id_fkey FOREIGN KEY (report_id) REFERENCES custom_reports(id) ON DELETE CASCADE
);

CREATE TABLE custom_reports (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    title                character varying(150) NOT NULL,
    description          character varying(1000),
    category             character varying(80),
    state                character varying(12) DEFAULT 'DRAFT'::character varying NOT NULL,
    all_units            boolean DEFAULT false NOT NULL,
    published_version_id bigint,
    published_columns    jsonb DEFAULT '{}'::jsonb NOT NULL,
    review_note          character varying(1000),
    review_blocking      boolean DEFAULT false NOT NULL,
    created_by_user_id   bigint,
    created_at           bigint NOT NULL,
    updated_at           bigint NOT NULL,
    CONSTRAINT custom_reports_pkey PRIMARY KEY (id),
    CONSTRAINT custom_reports_created_by_user_id_fkey FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_custom_reports_published_version FOREIGN KEY (published_version_id) REFERENCES custom_report_versions(id),
    CONSTRAINT ck_custom_reports_published CHECK ((((state)::text <> 'PUBLISHED'::text) OR (published_version_id IS NOT NULL))),
    CONSTRAINT ck_custom_reports_state CHECK (((state)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying, 'WITHDRAWN'::character varying])::text[])))
);
CREATE UNIQUE INDEX ux_custom_reports_title ON custom_reports USING btree (lower((title)::text));
COMMENT ON COLUMN custom_reports.all_units IS 'V78: true = every reader gets the plant-wide rows; false (default) = only the reader''s own units';
COMMENT ON COLUMN custom_reports.published_columns IS 'V78: «view.column» -> type of every column the published statement names, as it was when its author published it; a report whose column changed type is closed until the author looks';

CREATE TABLE device_auth_challenges (
    nonce      character varying(64) NOT NULL,
    device_id  bigint NOT NULL,
    created_at bigint NOT NULL,
    expires_at bigint NOT NULL,
    CONSTRAINT device_auth_challenges_pkey PRIMARY KEY (nonce),
    CONSTRAINT fk_device_auth_challenges_device FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE CASCADE
);
CREATE INDEX idx_device_auth_challenges_device ON device_auth_challenges USING btree (device_id, created_at DESC);
CREATE INDEX idx_device_auth_challenges_expires ON device_auth_challenges USING btree (expires_at);

CREATE TABLE device_clock_reports (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    issue              character varying(20) NOT NULL,
    log_sheet_id       bigint,
    form_submission_id bigint,
    kept_for_review    boolean DEFAULT false NOT NULL,
    user_id            bigint,
    device_id          bigint,
    device_label       character varying(255),
    stored_at          bigint NOT NULL,
    reported_at        bigint,
    behind_ms          bigint,
    offset_ms          bigint,
    received_at        bigint NOT NULL,
    CONSTRAINT device_clock_reports_pkey PRIMARY KEY (id),
    CONSTRAINT device_clock_reports_device_id_fkey FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE SET NULL,
    CONSTRAINT device_clock_reports_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE CASCADE,
    CONSTRAINT device_clock_reports_log_sheet_id_fkey FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT device_clock_reports_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_device_clock_reports_issue CHECK (((issue)::text = ANY ((ARRAY['BEHIND_SERVER'::character varying, 'FUTURE_REPLACED'::character varying, 'CORRECTED'::character varying])::text[]))),
    CONSTRAINT ck_device_clock_reports_one_subject CHECK ((num_nonnulls(log_sheet_id, form_submission_id) = 1))
);
CREATE INDEX idx_device_clock_reports_form_submission ON device_clock_reports USING btree (form_submission_id) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_device_clock_reports_log_sheet ON device_clock_reports USING btree (log_sheet_id) WHERE (log_sheet_id IS NOT NULL);
CREATE INDEX idx_device_clock_reports_received ON device_clock_reports USING btree (received_at DESC, id DESC);
COMMENT ON TABLE device_clock_reports IS 'V81: round completions and form filings recorded while the tablet''s clock was wrong, and why.';

CREATE TABLE device_data_purges (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    client_id            character varying(64) NOT NULL,
    kind                 character varying(16) NOT NULL,
    log_sheet_id         bigint,
    form_submission_id   bigint,
    title                character varying(255),
    file_count           integer DEFAULT 0 NOT NULL,
    owner_user_id        bigint,
    owner_username       character varying(255),
    last_activity_at     bigint,
    purged_at            bigint NOT NULL,
    received_at          bigint NOT NULL,
    reported_by_user_id  bigint NOT NULL,
    reported_by_username character varying(255),
    device_id            bigint,
    device_label         character varying(255),
    app_version          character varying(64),
    CONSTRAINT device_data_purges_pkey PRIMARY KEY (id),
    CONSTRAINT device_data_purges_reported_by_user_id_fkey FOREIGN KEY (reported_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_device_data_purges_file_count CHECK ((file_count >= 0)),
    CONSTRAINT ck_device_data_purges_kind CHECK (((kind)::text = ANY ((ARRAY['ROUND'::character varying, 'ARCHIVE'::character varying, 'FORM'::character varying, 'FILE'::character varying, 'NFC_FAULT'::character varying, 'EDITOR'::character varying])::text[])))
);
CREATE UNIQUE INDEX ux_device_data_purges_client_id ON device_data_purges USING btree (client_id);
COMMENT ON TABLE device_data_purges IS 'V77: undelivered work a tablet removed under the age ceiling, as the tablet reported it. No readings.';

CREATE TABLE devices (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    public_key           text NOT NULL,
    key_fingerprint      character varying(64) NOT NULL,
    label                character varying(255),
    user_agent           character varying(512),
    request_ip           character varying(64),
    status               character varying(16) NOT NULL,
    requested_at         bigint NOT NULL,
    request_expires_at   bigint NOT NULL,
    code_hash            character varying(64),
    code_issued_at       bigint,
    code_expires_at      bigint,
    code_issued_by       bigint,
    code_failed_attempts integer DEFAULT 0 NOT NULL,
    approved_at          bigint,
    approved_by          bigint,
    revoked_at           bigint,
    revoked_by           bigint,
    revoke_reason        character varying(16),
    last_seen_at         bigint,
    wipe_requested_at    bigint,
    wipe_requested_by    bigint,
    wipe_signalled_at    bigint,
    wipe_confirmed_at    bigint,
    CONSTRAINT devices_pkey PRIMARY KEY (id),
    CONSTRAINT uk_devices_key_fingerprint UNIQUE (key_fingerprint),
    CONSTRAINT fk_devices_approved_by FOREIGN KEY (approved_by) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_devices_code_issued_by FOREIGN KEY (code_issued_by) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_devices_revoked_by FOREIGN KEY (revoked_by) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_devices_wipe_requested_by FOREIGN KEY (wipe_requested_by) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_devices_approved_shape CHECK ((((status)::text <> 'APPROVED'::text) OR (approved_at IS NOT NULL))),
    CONSTRAINT ck_devices_code_attempts CHECK ((code_failed_attempts >= 0)),
    CONSTRAINT ck_devices_code_only_when_pending CHECK ((((status)::text = 'PENDING'::text) OR (code_hash IS NULL))),
    CONSTRAINT ck_devices_revoke_reason CHECK (((revoke_reason IS NULL) OR ((revoke_reason)::text = ANY ((ARRAY['ADMIN'::character varying, 'REJECTED'::character varying])::text[])))),
    CONSTRAINT ck_devices_revoked_shape CHECK ((((status)::text <> 'REVOKED'::text) OR ((revoked_at IS NOT NULL) AND (revoke_reason IS NOT NULL)))),
    CONSTRAINT ck_devices_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REVOKED'::character varying])::text[]))),
    CONSTRAINT ck_devices_wipe_attributed CHECK (((wipe_requested_at IS NULL) = (wipe_requested_by IS NULL))),
    CONSTRAINT ck_devices_wipe_confirm_needs_order CHECK (((wipe_confirmed_at IS NULL) OR (wipe_requested_at IS NOT NULL))),
    CONSTRAINT ck_devices_wipe_only_when_revoked CHECK (((wipe_requested_at IS NULL) OR ((status)::text = 'REVOKED'::text))),
    CONSTRAINT ck_devices_wipe_signal_needs_order CHECK (((wipe_signalled_at IS NULL) OR (wipe_requested_at IS NOT NULL)))
);
CREATE INDEX idx_devices_pending_ip ON devices USING btree (request_ip, request_expires_at) WHERE ((status)::text = 'PENDING'::text);
CREATE INDEX idx_devices_status_requested ON devices USING btree (status, requested_at DESC);
COMMENT ON TABLE devices IS 'Handheld devices that may use the mobile API when auth.device_enrollment.enabled is on. Never deleted: a device that must stop is REVOKED, so who approved it stays on record.';
COMMENT ON COLUMN devices.public_key IS 'ECDSA P-256 public key, X.509 SubjectPublicKeyInfo DER, base64.';
COMMENT ON COLUMN devices.key_fingerprint IS 'SHA-256 of the SPKI DER, lowercase hex. One device per key.';
COMMENT ON COLUMN devices.code_hash IS 'SHA-256 of the one-time enrolment code. The code itself is never stored.';

CREATE TABLE field_definitions (
    id         bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    class_id   bigint NOT NULL,
    field_key  character varying(255) NOT NULL,
    label      character varying(255),
    data_type  character varying(255),
    unit       character varying(255),
    required   boolean NOT NULL,
    validation jsonb,
    sort_order integer,
    version    integer,
    deleted    boolean NOT NULL,
    synced     boolean NOT NULL,
    created_at bigint,
    updated_at bigint,
    binding_id uuid DEFAULT gen_random_uuid() NOT NULL,
    help_text  character varying(500),
    CONSTRAINT field_definitions_pkey PRIMARY KEY (id),
    CONSTRAINT fk_field_definitions_class FOREIGN KEY (class_id) REFERENCES asset_classes(id) ON DELETE RESTRICT
);
CREATE INDEX idx_field_definitions_class_id ON field_definitions USING btree (class_id);
CREATE INDEX idx_field_definitions_updated_at ON field_definitions USING btree (updated_at);
CREATE UNIQUE INDEX ux_field_definition_binding ON field_definitions USING btree (binding_id);
CREATE UNIQUE INDEX ux_field_definitions_class_key_lower ON field_definitions USING btree (class_id, lower((field_key)::text));
CREATE TRIGGER field_binding_change BEFORE UPDATE ON field_definitions FOR EACH ROW EXECUTE FUNCTION rotate_field_binding();
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON field_definitions REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON field_definitions REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON field_definitions FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON field_definitions REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE form_definition_units (
    form_definition_id  bigint NOT NULL,
    operational_unit_id bigint NOT NULL,
    CONSTRAINT form_definition_units_pkey PRIMARY KEY (form_definition_id, operational_unit_id),
    CONSTRAINT form_definition_units_form_definition_id_fkey FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE CASCADE,
    CONSTRAINT form_definition_units_operational_unit_id_fkey FOREIGN KEY (operational_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT
);
CREATE INDEX idx_form_definition_units_unit ON form_definition_units USING btree (operational_unit_id);
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON form_definition_units REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON form_definition_units REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON form_definition_units FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON form_definition_units REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE form_definitions (
    id                        bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code                      character varying(100) NOT NULL,
    title                     character varying(255) NOT NULL,
    description               character varying(2000),
    active                    boolean DEFAULT true NOT NULL,
    created_at                bigint NOT NULL,
    updated_at                bigint NOT NULL,
    created_by_user_id        bigint,
    maintenance_need_mapping  jsonb,
    approval_policy           character varying(16) DEFAULT 'OPTIONAL'::character varying NOT NULL,
    verification_profile      jsonb,
    tablet_filing_allowed     boolean DEFAULT true NOT NULL,
    approval_by_filer_allowed boolean DEFAULT true NOT NULL,
    follow_up_unit_field      character varying(255),
    CONSTRAINT form_definitions_pkey PRIMARY KEY (id),
    CONSTRAINT form_definitions_created_by_user_id_fkey FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_form_definitions_approval_policy CHECK (((approval_policy)::text = ANY ((ARRAY['NONE'::character varying, 'OPTIONAL'::character varying, 'REQUIRED'::character varying])::text[]))),
    CONSTRAINT ck_form_definitions_maintenance_need_mapping CHECK (((maintenance_need_mapping IS NULL) OR (jsonb_typeof(maintenance_need_mapping) = 'object'::text))),
    CONSTRAINT ck_form_definitions_verification_requires_approval CHECK (((verification_profile IS NULL) OR ((approval_policy)::text = 'REQUIRED'::text)))
);
CREATE INDEX idx_form_definitions_active ON form_definitions USING btree (active);
CREATE UNIQUE INDEX ux_form_definitions_code_lower ON form_definitions USING btree (lower((code)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON form_definitions REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON form_definitions REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON form_definitions FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON form_definitions REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
COMMENT ON COLUMN form_definitions.tablet_filing_allowed IS 'V76: false = filed from the panel only; the mobile API refuses a new filing of this form';
COMMENT ON COLUMN form_definitions.approval_by_filer_allowed IS 'V76: true = whoever filed or last edited a REQUIRED filing may approve it (still a supervisor); false = four eyes';
COMMENT ON COLUMN form_definitions.follow_up_unit_field IS 'Key of the unit field whose unit may see the filing as well; null when none does (V92).';

CREATE TABLE form_fields (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    form_definition_id bigint NOT NULL,
    field_key          character varying(255) NOT NULL,
    label              character varying(255),
    data_type          character varying(255),
    unit               character varying(255),
    required           boolean DEFAULT false NOT NULL,
    validation         jsonb,
    sort_order         integer,
    version            integer,
    deleted            boolean DEFAULT false NOT NULL,
    created_at         bigint,
    updated_at         bigint,
    help_text          character varying(500),
    CONSTRAINT form_fields_pkey PRIMARY KEY (id),
    CONSTRAINT form_fields_form_definition_id_fkey FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE CASCADE
);
CREATE INDEX idx_form_fields_form_id ON form_fields USING btree (form_definition_id);
CREATE UNIQUE INDEX ux_form_fields_form_key_lower ON form_fields USING btree (form_definition_id, lower((field_key)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON form_fields REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON form_fields REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON form_fields FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON form_fields REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE form_history_counters (
    reporter_id bigint NOT NULL,
    position    bigint NOT NULL,
    CONSTRAINT form_history_counters_pkey PRIMARY KEY (reporter_id),
    CONSTRAINT form_history_counters_reporter_id_fkey FOREIGN KEY (reporter_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE TABLE form_parameter_readings (
    id                  bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    form_submission_id  bigint NOT NULL,
    asset_id            bigint NOT NULL,
    asset_name          character varying(255),
    field_definition_id bigint NOT NULL,
    field_key           character varying(255) NOT NULL,
    field_label         character varying(255),
    field_unit          character varying(100),
    data_type           character varying(30) NOT NULL,
    value_text          character varying(1000),
    numeric_value       double precision,
    severity            character varying(20) NOT NULL,
    read_at             bigint NOT NULL,
    operational_unit_id bigint,
    active              boolean DEFAULT true NOT NULL,
    breach_cause        character varying(40),
    superseded          boolean DEFAULT false NOT NULL,
    CONSTRAINT form_parameter_readings_pkey PRIMARY KEY (id),
    CONSTRAINT form_parameter_readings_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE CASCADE,
    CONSTRAINT form_parameter_readings_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE CASCADE,
    CONSTRAINT ck_form_parameter_readings_breach_cause CHECK (((breach_cause IS NULL) OR ((breach_cause)::text = ANY ((ARRAY['BAND_WARNING'::character varying, 'BAND_DANGER'::character varying, 'RATE'::character varying, 'BAND_WARNING_AND_RATE'::character varying, 'BAND_DANGER_AND_RATE'::character varying])::text[]))))
);
CREATE INDEX idx_form_parameter_readings_asset_history ON form_parameter_readings USING btree (asset_id, read_at DESC, form_submission_id DESC) WHERE active;
CREATE INDEX idx_form_parameter_readings_asset_key ON form_parameter_readings USING btree (asset_id, lower((field_key)::text), read_at DESC) WHERE active;
CREATE INDEX idx_form_parameter_readings_submission ON form_parameter_readings USING btree (form_submission_id);

CREATE TABLE form_schema_versions (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    form_definition_id bigint NOT NULL,
    fields             jsonb NOT NULL,
    created_at         bigint NOT NULL,
    layout             jsonb,
    CONSTRAINT form_schema_versions_pkey PRIMARY KEY (id),
    CONSTRAINT form_schema_versions_form_definition_id_fkey FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE CASCADE
);
CREATE INDEX idx_form_schema_versions_form ON form_schema_versions USING btree (form_definition_id, id DESC);

CREATE TABLE form_submission_action_log (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    form_submission_id bigint NOT NULL,
    action             character varying(30) NOT NULL,
    source             character varying(20) NOT NULL,
    actor_user_id      bigint,
    action_at          bigint NOT NULL,
    recorded_at        bigint NOT NULL,
    comment            character varying(2000),
    client_action_id   character varying(255),
    CONSTRAINT form_submission_action_log_pkey PRIMARY KEY (id),
    CONSTRAINT form_submission_action_log_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT form_submission_action_log_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE CASCADE,
    CONSTRAINT ck_form_action_receipt CHECK (((client_action_id IS NULL) OR ((action)::text = 'SUBMIT'::text))),
    CONSTRAINT ck_form_submission_action_log_action CHECK (((action)::text = ANY ((ARRAY['APPROVE'::character varying, 'UNAPPROVE'::character varying, 'VOID'::character varying, 'UNVOID'::character varying, 'REOPEN'::character varying, 'SUBMIT'::character varying, 'EXTERNAL_REQUEST'::character varying, 'IDENTIFY_ASSET'::character varying])::text[])))
);
CREATE INDEX idx_form_submission_action_log_submission ON form_submission_action_log USING btree (form_submission_id, recorded_at DESC);
CREATE UNIQUE INDEX ux_form_submit_receipt ON form_submission_action_log USING btree (client_action_id) WHERE (client_action_id IS NOT NULL);

CREATE TABLE form_submission_removals (
    reporter_id      bigint NOT NULL,
    history_position bigint NOT NULL,
    submission_id    bigint NOT NULL,
    local_id         character varying(255),
    removed_at       bigint NOT NULL,
    CONSTRAINT form_submission_removals_pkey PRIMARY KEY (reporter_id, history_position),
    CONSTRAINT form_submission_removals_reporter_id_fkey FOREIGN KEY (reporter_id) REFERENCES users(id) ON DELETE CASCADE
);
COMMENT ON TABLE form_submission_removals IS 'Deleted form filings, in the order of their author''s history feed, so every tablet drops its clean copy';

CREATE TABLE form_submission_revisions (
    id                    bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    form_submission_id    bigint NOT NULL,
    form_data             jsonb NOT NULL,
    recorded_by_user_id   bigint,
    recorded_at           bigint,
    superseded_by_user_id bigint,
    superseded_at         bigint NOT NULL,
    superseded_source     character varying(20) NOT NULL,
    submission_status     character varying(20) NOT NULL,
    attachment_snapshot   jsonb,
    CONSTRAINT form_submission_revisions_pkey PRIMARY KEY (id),
    CONSTRAINT form_submission_revisions_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE CASCADE,
    CONSTRAINT form_submission_revisions_recorded_by_user_id_fkey FOREIGN KEY (recorded_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT form_submission_revisions_superseded_by_user_id_fkey FOREIGN KEY (superseded_by_user_id) REFERENCES users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_fsr_submission ON form_submission_revisions USING btree (form_submission_id, id DESC);
COMMENT ON COLUMN form_submission_revisions.attachment_snapshot IS 'Metadata for attachment ids named in form_data at revision time — survives deletion.';

CREATE TABLE form_submissions (
    id                            bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    form_definition_id            bigint NOT NULL,
    status                        character varying(20) NOT NULL,
    reporter_unit_id              bigint NOT NULL,
    subject_unit_id               bigint NOT NULL,
    form_data                     jsonb,
    field_definitions_snapshot    jsonb,
    reported_by_user_id           bigint,
    reported_by_name              character varying(255),
    source                        character varying(20) NOT NULL,
    local_id                      character varying(255),
    client_action_id              character varying(255),
    draft_client_action_id        character varying(255),
    created_at                    bigint NOT NULL,
    updated_at                    bigint NOT NULL,
    submitted_at                  bigint,
    synced_at                     bigint,
    device_time_at                bigint,
    approved_at                   bigint,
    approved_by_user_id           bigint,
    last_saved_by_user_id         bigint,
    last_saved_by_name            character varying(255),
    history_position              bigint DEFAULT 0 NOT NULL,
    layout_snapshot               jsonb,
    approval_policy               character varying(16),
    verification_number           character varying(64),
    verification_key              character varying(64),
    verification_valid_from       bigint,
    verification_valid_until      bigint,
    verification_closed_at        bigint,
    verification_closed_by_use_id bigint,
    follow_up_unit_id             bigint,
    awaiting_asset                boolean DEFAULT false NOT NULL,
    CONSTRAINT form_submissions_pkey PRIMARY KEY (id),
    CONSTRAINT fk_form_submissions_verification_closed_by FOREIGN KEY (verification_closed_by_use_id) REFERENCES form_verification_uses(id) ON DELETE RESTRICT,
    CONSTRAINT form_submissions_approved_by_user_id_fkey FOREIGN KEY (approved_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT form_submissions_follow_up_unit_id_fkey FOREIGN KEY (follow_up_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT form_submissions_form_definition_id_fkey FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE RESTRICT,
    CONSTRAINT form_submissions_last_saved_by_user_id_fkey FOREIGN KEY (last_saved_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT form_submissions_reported_by_user_id_fkey FOREIGN KEY (reported_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT form_submissions_reporter_unit_id_fkey FOREIGN KEY (reporter_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT form_submissions_subject_unit_id_fkey FOREIGN KEY (subject_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT ck_form_submissions_approval_policy CHECK (((approval_policy IS NULL) OR ((approval_policy)::text = ANY ((ARRAY['NONE'::character varying, 'OPTIONAL'::character varying, 'REQUIRED'::character varying])::text[])))),
    CONSTRAINT ck_form_submissions_status CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'SUBMITTED'::character varying, 'APPROVED'::character varying, 'VOIDED'::character varying])::text[]))),
    CONSTRAINT ck_form_submissions_verification_closed CHECK (((verification_closed_at IS NULL) = (verification_closed_by_use_id IS NULL))),
    CONSTRAINT ck_form_submissions_verification_pair CHECK (((verification_number IS NULL) = (verification_key IS NULL))),
    CONSTRAINT ck_form_submissions_verification_window CHECK (((verification_valid_from IS NULL) OR (verification_valid_until IS NULL) OR (verification_valid_from < verification_valid_until)))
);
CREATE INDEX idx_form_submissions_awaiting_approval ON form_submissions USING btree (subject_unit_id, submitted_at, id) WHERE (((status)::text = 'SUBMITTED'::text) AND ((approval_policy)::text = 'REQUIRED'::text));
CREATE INDEX idx_form_submissions_awaiting_asset ON form_submissions USING btree (submitted_at DESC, id DESC) WHERE awaiting_asset;
CREATE INDEX idx_form_submissions_follow_up ON form_submissions USING btree (follow_up_unit_id, updated_at DESC, id DESC) WHERE (follow_up_unit_id IS NOT NULL);
CREATE INDEX idx_form_submissions_form_follow_up ON form_submissions USING btree (form_definition_id, follow_up_unit_id) WHERE (follow_up_unit_id IS NOT NULL);
CREATE INDEX idx_form_submissions_form_status ON form_submissions USING btree (form_definition_id, status);
CREATE INDEX idx_form_submissions_form_submitted ON form_submissions USING btree (form_definition_id, submitted_at, id) WHERE (submitted_at IS NOT NULL);
CREATE INDEX idx_form_submissions_form_updated ON form_submissions USING btree (form_definition_id, updated_at DESC, id DESC);
CREATE INDEX idx_form_submissions_last_saved_by ON form_submissions USING btree (last_saved_by_user_id) WHERE (last_saved_by_user_id IS NOT NULL);
CREATE INDEX idx_form_submissions_reporter ON form_submissions USING btree (reported_by_user_id, updated_at DESC);
CREATE INDEX idx_form_submissions_reporter_unit ON form_submissions USING btree (reporter_unit_id, updated_at DESC);
CREATE INDEX idx_form_submissions_subject_unit ON form_submissions USING btree (subject_unit_id, updated_at DESC);
CREATE INDEX idx_form_submissions_submitted ON form_submissions USING btree (submitted_at, id) WHERE (submitted_at IS NOT NULL);
CREATE INDEX idx_form_submissions_updated ON form_submissions USING btree (updated_at DESC, id DESC);
CREATE UNIQUE INDEX ux_form_history_position ON form_submissions USING btree (reported_by_user_id, history_position);
CREATE UNIQUE INDEX ux_form_submissions_client_action_id ON form_submissions USING btree (client_action_id) WHERE (client_action_id IS NOT NULL);
CREATE UNIQUE INDEX ux_form_submissions_local_id_user ON form_submissions USING btree (reported_by_user_id, local_id) WHERE ((local_id IS NOT NULL) AND (reported_by_user_id IS NOT NULL));
CREATE UNIQUE INDEX ux_form_submissions_verification_key ON form_submissions USING btree (form_definition_id, verification_key) WHERE (verification_key IS NOT NULL);
CREATE TRIGGER trg_form_history_position BEFORE INSERT OR UPDATE ON form_submissions FOR EACH ROW EXECUTE FUNCTION stamp_form_history_position();
CREATE TRIGGER trg_form_submission_removal AFTER DELETE ON form_submissions FOR EACH ROW EXECUTE FUNCTION record_form_submission_removal();
CREATE TRIGGER trg_form_submissions_keep BEFORE DELETE ON form_submissions FOR EACH ROW WHEN (((old.status)::text <> 'DRAFT'::text)) EXECUTE FUNCTION refuse_record_delete();
CREATE TRIGGER trg_form_submissions_keep_all BEFORE TRUNCATE ON form_submissions FOR EACH STATEMENT EXECUTE FUNCTION refuse_record_delete();
COMMENT ON COLUMN form_submissions.follow_up_unit_id IS 'The unit chosen to follow the filing up, set at final submit and cleared by a reopen (V92).';
COMMENT ON COLUMN form_submissions.awaiting_asset IS 'An equipment answer of this final filing still waits to be identified (V92).';

CREATE TABLE form_verification_checks (
    id                 bigint DEFAULT nextval('form_verification_checks_id_seq'::regclass) NOT NULL,
    checked_at         bigint NOT NULL,
    user_id            bigint NOT NULL,
    method             character varying(16) NOT NULL,
    verdict            character varying(20) NOT NULL,
    form_definition_id bigint,
    form_submission_id bigint,
    CONSTRAINT form_verification_checks_pkey PRIMARY KEY (id),
    CONSTRAINT fk_form_verification_checks_form FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_form_verification_checks_submission FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_form_verification_checks_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_form_verification_checks_method CHECK (((method)::text = ANY ((ARRAY['TYPED'::character varying, 'QR'::character varying, 'BARCODE'::character varying, 'NFC'::character varying])::text[]))),
    CONSTRAINT ck_form_verification_checks_verdict CHECK (((verdict)::text = ANY ((ARRAY['VALID'::character varying, 'NOT_YET_VALID'::character varying, 'EXPIRED'::character varying, 'PENDING_APPROVAL'::character varying, 'UNDER_REVISION'::character varying, 'REVOKED'::character varying, 'CLOSED'::character varying, 'NOT_FOUND'::character varying, 'OUT_OF_SCOPE'::character varying, 'AMBIGUOUS'::character varying])::text[])))
);
CREATE INDEX idx_form_verification_checks_submission ON form_verification_checks USING btree (form_submission_id, checked_at) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_form_verification_checks_user ON form_verification_checks USING btree (user_id, checked_at);

CREATE TABLE form_verification_uses (
    id                 bigint DEFAULT nextval('form_verification_uses_id_seq'::regclass) NOT NULL,
    form_submission_id bigint NOT NULL,
    check_id           bigint,
    used_by_user_id    bigint NOT NULL,
    used_by_name       character varying(255) NOT NULL,
    used_at            bigint NOT NULL,
    action_label       character varying(100) NOT NULL,
    note               character varying(1000),
    client_action_id   character varying(100) NOT NULL,
    stage_values       jsonb,
    stage_fields       jsonb,
    CONSTRAINT form_verification_uses_pkey PRIMARY KEY (id),
    CONSTRAINT uq_form_verification_uses_client_action UNIQUE (used_by_user_id, client_action_id),
    CONSTRAINT fk_form_verification_uses_check FOREIGN KEY (check_id) REFERENCES form_verification_checks(id) ON DELETE RESTRICT,
    CONSTRAINT fk_form_verification_uses_submission FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_form_verification_uses_user FOREIGN KEY (used_by_user_id) REFERENCES users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_form_verification_uses_submission ON form_verification_uses USING btree (form_submission_id, used_at, id);

CREATE TABLE import_job_errors (
    id         bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    job_id     bigint NOT NULL,
    row_num    integer NOT NULL,
    message_en character varying(1024) NOT NULL,
    CONSTRAINT import_job_errors_pkey PRIMARY KEY (id),
    CONSTRAINT fk_import_job_errors_job FOREIGN KEY (job_id) REFERENCES import_jobs(id) ON DELETE CASCADE
);
CREATE INDEX idx_import_job_errors_job_id ON import_job_errors USING btree (job_id);

CREATE TABLE import_jobs (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    job_uuid             character varying(36) NOT NULL,
    entity_type          character varying(64) NOT NULL,
    status               character varying(32) NOT NULL,
    file_name            character varying(512) NOT NULL,
    file_path            character varying(1024) NOT NULL,
    file_size            bigint DEFAULT 0 NOT NULL,
    total_rows           integer DEFAULT 0 NOT NULL,
    processed_rows       integer DEFAULT 0 NOT NULL,
    success_count        integer DEFAULT 0 NOT NULL,
    error_count          integer DEFAULT 0 NOT NULL,
    submitted_by_user_id bigint NOT NULL,
    error_message        text,
    created_at           bigint NOT NULL,
    started_at           bigint,
    completed_at         bigint,
    heartbeat_at         bigint,
    CONSTRAINT import_jobs_pkey PRIMARY KEY (id),
    CONSTRAINT uk_import_jobs_uuid UNIQUE (job_uuid),
    CONSTRAINT fk_import_jobs_submitted_by_user FOREIGN KEY (submitted_by_user_id) REFERENCES users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_import_jobs_status ON import_jobs USING btree (status);
CREATE INDEX idx_import_jobs_user_created ON import_jobs USING btree (submitted_by_user_id, created_at DESC);
CREATE INDEX ix_import_jobs_status_heartbeat ON import_jobs USING btree (status, heartbeat_at);

CREATE TABLE instruction_blocks (
    id         bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    owner_type character varying(20) NOT NULL,
    owner_id   bigint NOT NULL,
    body       character varying(2000) NOT NULL,
    sort_order integer NOT NULL,
    retired    boolean DEFAULT false NOT NULL,
    created_at bigint NOT NULL,
    updated_at bigint NOT NULL,
    CONSTRAINT instruction_blocks_pkey PRIMARY KEY (id),
    CONSTRAINT ck_instruction_blocks_body CHECK (((char_length(btrim((body)::text)) >= 1) AND (char_length(btrim((body)::text)) <= 2000))),
    CONSTRAINT ck_instruction_blocks_owner CHECK (((owner_type)::text = ANY ((ARRAY['FORM'::character varying, 'CLASS'::character varying, 'ASSET'::character varying, 'TEMPLATE'::character varying, 'LOG_SHEET'::character varying])::text[])))
);
CREATE INDEX idx_instruction_blocks_owner ON instruction_blocks USING btree (owner_type, owner_id, sort_order, id) WHERE (NOT retired);

CREATE TABLE location_units (
    location_id bigint NOT NULL,
    unit_id     bigint NOT NULL,
    CONSTRAINT location_units_pkey PRIMARY KEY (location_id, unit_id),
    CONSTRAINT fk_location_units_location FOREIGN KEY (location_id) REFERENCES locations(id) ON DELETE CASCADE,
    CONSTRAINT fk_location_units_unit FOREIGN KEY (unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT
);
CREATE INDEX idx_location_units_unit_id ON location_units USING btree (unit_id);
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON location_units REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON location_units REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON location_units FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON location_units REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE locations (
    id         bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code       character varying(255) NOT NULL,
    name       character varying(255),
    name_fa    character varying(255),
    parent_id  bigint,
    status     character varying(30),
    created_at bigint,
    updated_at bigint,
    CONSTRAINT locations_pkey PRIMARY KEY (id),
    CONSTRAINT fk_locations_parent FOREIGN KEY (parent_id) REFERENCES locations(id) ON DELETE RESTRICT
);
CREATE INDEX idx_locations_parent_id ON locations USING btree (parent_id);
CREATE INDEX idx_locations_updated_at ON locations USING btree (updated_at);
CREATE UNIQUE INDEX ux_locations_code_lower ON locations USING btree (lower((code)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON locations REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON locations REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON locations FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON locations REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE log_sheet_action_log (
    id                  bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_id        bigint NOT NULL,
    action              character varying(30) NOT NULL,
    actor_user_id       bigint,
    from_user_id        bigint,
    to_user_id          bigint,
    source              character varying(20),
    action_at           bigint NOT NULL,
    recorded_at         bigint NOT NULL,
    client_action_id    character varying(255),
    comment             character varying(1000),
    payload_hash        character varying(64),
    accepted_replay_key character varying(255),
    CONSTRAINT log_sheet_action_log_pkey PRIMARY KEY (id),
    CONSTRAINT uk_lsal_client_action_id UNIQUE (client_action_id),
    CONSTRAINT fk_lsal_actor_user FOREIGN KEY (actor_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_lsal_from_user FOREIGN KEY (from_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_lsal_log_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT fk_lsal_to_user FOREIGN KEY (to_user_id) REFERENCES users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_lsal_log_sheet_id ON log_sheet_action_log USING btree (log_sheet_id);
CREATE UNIQUE INDEX ux_lsal_accepted_replay ON log_sheet_action_log USING btree (accepted_replay_key) WHERE (accepted_replay_key IS NOT NULL);

CREATE TABLE log_sheet_categories (
    id         bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code       character varying(50) NOT NULL,
    name       character varying(255) NOT NULL,
    active     boolean DEFAULT true NOT NULL,
    created_at bigint,
    updated_at bigint,
    CONSTRAINT log_sheet_categories_pkey PRIMARY KEY (id),
    CONSTRAINT ck_log_sheet_categories_code_not_blank CHECK ((btrim((code)::text) <> ''::text)),
    CONSTRAINT ck_log_sheet_categories_name_not_blank CHECK ((btrim((name)::text) <> ''::text))
);
CREATE UNIQUE INDEX ux_log_sheet_categories_code_lower ON log_sheet_categories USING btree (lower((code)::text));

CREATE TABLE log_sheet_entries (
    id                bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_id      bigint,
    asset_id          bigint,
    asset_name        character varying(255),
    nfc_tag_id        character varying(255),
    nfc_serial        character varying(255),
    sub_function_code character varying(255),
    sub_function_tag  character varying(255),
    class_id          bigint,
    form_data         jsonb,
    max_severity      character varying(10),
    breached_fields   jsonb,
    entry_source      character varying(20),
    filled_by_user_id bigint,
    created_at        bigint,
    updated_at        bigint,
    breach_causes     jsonb,
    accepted_at       bigint,
    CONSTRAINT log_sheet_entries_pkey PRIMARY KEY (id),
    CONSTRAINT fk_log_sheet_entries_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_log_sheet_entries_class FOREIGN KEY (class_id) REFERENCES asset_classes(id) ON DELETE RESTRICT,
    CONSTRAINT fk_log_sheet_entries_filled_by_user FOREIGN KEY (filled_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_log_sheet_entries_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT ck_log_sheet_entries_max_severity CHECK (((max_severity IS NULL) OR ((max_severity)::text = ANY ((ARRAY['OK'::character varying, 'WARNING'::character varying, 'DANGER'::character varying])::text[]))))
);
CREATE INDEX idx_entries_accepted_history ON log_sheet_entries USING btree (asset_id, accepted_at DESC, log_sheet_id DESC) WHERE ((accepted_at IS NOT NULL) AND (jsonb_typeof(form_data) = 'object'::text) AND (form_data <> '{}'::jsonb));
CREATE INDEX idx_log_sheet_entries_asset_id ON log_sheet_entries USING btree (asset_id);
CREATE INDEX idx_log_sheet_entries_asset_read ON log_sheet_entries USING btree (asset_id) WHERE (max_severity IS NOT NULL);
CREATE INDEX idx_log_sheet_entries_breaches ON log_sheet_entries USING btree (max_severity) WHERE ((max_severity)::text = ANY ((ARRAY['WARNING'::character varying, 'DANGER'::character varying])::text[]));
CREATE INDEX idx_log_sheet_entries_filled ON log_sheet_entries USING btree (log_sheet_id) WHERE (max_severity IS NOT NULL);
CREATE INDEX idx_log_sheet_entries_log_sheet_id ON log_sheet_entries USING btree (log_sheet_id);
CREATE TRIGGER set_entry_accepted_at BEFORE INSERT OR UPDATE OF log_sheet_id ON log_sheet_entries FOR EACH ROW EXECUTE FUNCTION set_entry_accepted_at();
COMMENT ON COLUMN log_sheet_entries.form_data IS 'Answers keyed by field key. A key is present only when the field was actually answered: an unfilled asset is {}. Empty strings, empty arrays and attachment references with no ids are never stored — both write paths strip them (FormDataValidationSupport.isAnswered), and the mobile merge treats "no answers" as the signal that a device holds nothing for an asset.';

CREATE TABLE log_sheet_entry_revisions (
    id                    bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_entry_id    bigint NOT NULL,
    log_sheet_id          bigint NOT NULL,
    asset_id              bigint,
    form_data             jsonb NOT NULL,
    max_severity          character varying(10),
    breached_fields       jsonb,
    entry_source          character varying(20),
    recorded_by_user_id   bigint,
    recorded_at           bigint,
    superseded_by_user_id bigint,
    superseded_at         bigint NOT NULL,
    superseded_source     character varying(20),
    sheet_status          character varying(30),
    attachment_snapshot   jsonb,
    breach_causes         jsonb,
    reading_created_at    bigint,
    CONSTRAINT log_sheet_entry_revisions_pkey PRIMARY KEY (id),
    CONSTRAINT log_sheet_entry_revisions_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_entry_revisions_log_sheet_entry_id_fkey FOREIGN KEY (log_sheet_entry_id) REFERENCES log_sheet_entries(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_entry_revisions_log_sheet_id_fkey FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_entry_revisions_recorded_by_user_id_fkey FOREIGN KEY (recorded_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_entry_revisions_superseded_by_user_id_fkey FOREIGN KEY (superseded_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_lser_entry_source CHECK (((entry_source IS NULL) OR ((entry_source)::text = ANY ((ARRAY['WEB'::character varying, 'PWA_NFC'::character varying, 'PWA_QR'::character varying, 'PWA_MANUAL'::character varying])::text[])))),
    CONSTRAINT ck_lser_max_severity CHECK (((max_severity IS NULL) OR ((max_severity)::text = ANY ((ARRAY['OK'::character varying, 'WARNING'::character varying, 'DANGER'::character varying])::text[])))),
    CONSTRAINT ck_lser_superseded_source CHECK (((superseded_source IS NULL) OR ((superseded_source)::text = ANY ((ARRAY['WEB'::character varying, 'MOBILE'::character varying, 'SERVER'::character varying])::text[]))))
);
CREATE INDEX idx_lser_entry ON log_sheet_entry_revisions USING btree (log_sheet_entry_id, id DESC);
CREATE INDEX idx_lser_sheet ON log_sheet_entry_revisions USING btree (log_sheet_id);
COMMENT ON TABLE log_sheet_entry_revisions IS 'Append-only history of log-sheet entry values. One row per overwrite of a non-empty form_data, holding the value that was REPLACED; the current value lives in log_sheet_entries. Filling an empty entry writes no row.';
COMMENT ON COLUMN log_sheet_entry_revisions.attachment_snapshot IS 'Metadata for each attachment the superseded value referenced, keyed by attachment id: kind, mimeType, sizeBytes, durationMs, width, height, uploadedAt, createdByUserId. Written at revision time because the rows it describes may be deleted afterwards. Null when the superseded value referenced no attachments.';
COMMENT ON COLUMN log_sheet_entry_revisions.reading_created_at IS 'V87: created_at of the replaced reading; null on older rows, whose recorded_at is used instead';

CREATE TABLE log_sheet_excuse_event_units (
    event_id bigint NOT NULL,
    unit_id  bigint NOT NULL,
    CONSTRAINT log_sheet_excuse_event_units_pkey PRIMARY KEY (event_id, unit_id),
    CONSTRAINT log_sheet_excuse_event_units_event_id_fkey FOREIGN KEY (event_id) REFERENCES log_sheet_excuse_events(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_excuse_event_units_unit_id_fkey FOREIGN KEY (unit_id) REFERENCES operational_units(id) ON DELETE CASCADE
);
CREATE INDEX idx_excuse_event_units_unit ON log_sheet_excuse_event_units USING btree (unit_id);

CREATE TABLE log_sheet_excuse_events (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    title                character varying(150) NOT NULL,
    reason_code          character varying(20) NOT NULL,
    comment              character varying(1000),
    from_at              bigint NOT NULL,
    to_at                bigint NOT NULL,
    suspend_generation   boolean DEFAULT false NOT NULL,
    created_by_user_id   bigint NOT NULL,
    created_at           bigint NOT NULL,
    updated_at           bigint NOT NULL,
    cancelled_at         bigint,
    cancelled_by_user_id bigint,
    cancel_comment       character varying(1000),
    CONSTRAINT log_sheet_excuse_events_pkey PRIMARY KEY (id),
    CONSTRAINT log_sheet_excuse_events_cancelled_by_user_id_fkey FOREIGN KEY (cancelled_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_excuse_events_created_by_user_id_fkey FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_excuse_events_cancel CHECK (((cancelled_at IS NULL) = (cancelled_by_user_id IS NULL))),
    CONSTRAINT ck_excuse_events_range CHECK ((to_at > from_at)),
    CONSTRAINT ck_excuse_events_reason CHECK (((reason_code)::text = ANY ((ARRAY['WEATHER'::character varying, 'SAFETY_STOP'::character varying, 'SHUTDOWN'::character varying, 'ACCESS_BLOCKED'::character varying, 'EMERGENCY'::character varying, 'SYSTEM_FAULT'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT ck_excuse_events_title CHECK ((length(btrim((title)::text)) > 0))
);
CREATE INDEX idx_excuse_events_live ON log_sheet_excuse_events USING btree (to_at) WHERE (cancelled_at IS NULL);
COMMENT ON TABLE log_sheet_excuse_events IS 'V79: something that stopped the work of whole units (a storm); excuses every expired round of those units whose deadline falls inside [from_at, to_at]';

CREATE TABLE log_sheet_excuse_skipped_runs (
    id            bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    event_id      bigint NOT NULL,
    template_id   bigint NOT NULL,
    occurrence_at bigint NOT NULL,
    skipped_at    bigint NOT NULL,
    CONSTRAINT log_sheet_excuse_skipped_runs_pkey PRIMARY KEY (id),
    CONSTRAINT ux_excuse_skipped_runs UNIQUE (template_id, occurrence_at),
    CONSTRAINT log_sheet_excuse_skipped_runs_event_id_fkey FOREIGN KEY (event_id) REFERENCES log_sheet_excuse_events(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_excuse_skipped_runs_template_id_fkey FOREIGN KEY (template_id) REFERENCES log_sheet_templates(id) ON DELETE CASCADE
);
CREATE INDEX idx_excuse_skipped_runs_event ON log_sheet_excuse_skipped_runs USING btree (event_id);

CREATE TABLE log_sheet_excuses (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_id         bigint NOT NULL,
    kind                 character varying(12) NOT NULL,
    state                character varying(12) NOT NULL,
    reason_code          character varying(20) NOT NULL,
    comment              character varying(1000),
    source               character varying(10) NOT NULL,
    event_id             bigint,
    requested_by_user_id bigint NOT NULL,
    requested_at         bigint NOT NULL,
    device_at            bigint,
    decided_by_user_id   bigint,
    decided_at           bigint,
    decision_comment     character varying(1000),
    withdrawn_by_user_id bigint,
    assets_total         integer DEFAULT 0 NOT NULL,
    assets_read          integer DEFAULT 0 NOT NULL,
    last_reading_at      bigint,
    client_action_id     character varying(255),
    updated_at           bigint NOT NULL,
    CONSTRAINT log_sheet_excuses_pkey PRIMARY KEY (id),
    CONSTRAINT log_sheet_excuses_decided_by_user_id_fkey FOREIGN KEY (decided_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_excuses_event_id_fkey FOREIGN KEY (event_id) REFERENCES log_sheet_excuse_events(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_excuses_log_sheet_id_fkey FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_excuses_requested_by_user_id_fkey FOREIGN KEY (requested_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_excuses_withdrawn_by_user_id_fkey FOREIGN KEY (withdrawn_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_excuses_decided CHECK ((((state)::text = ANY ((ARRAY['REQUESTED'::character varying, 'WITHDRAWN'::character varying])::text[])) OR (decided_at IS NOT NULL))),
    CONSTRAINT ck_excuses_event CHECK ((((source)::text = 'EVENT'::text) = (event_id IS NOT NULL))),
    CONSTRAINT ck_excuses_kind CHECK (((kind)::text = ANY ((ARRAY['NOT_DONE'::character varying, 'UNFINISHED'::character varying])::text[]))),
    CONSTRAINT ck_excuses_reason CHECK (((reason_code)::text = ANY ((ARRAY['WEATHER'::character varying, 'SAFETY_STOP'::character varying, 'SHUTDOWN'::character varying, 'ACCESS_BLOCKED'::character varying, 'EMERGENCY'::character varying, 'SYSTEM_FAULT'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT ck_excuses_source CHECK (((source)::text = ANY ((ARRAY['MOBILE'::character varying, 'WEB'::character varying, 'EVENT'::character varying])::text[]))),
    CONSTRAINT ck_excuses_state CHECK (((state)::text = ANY ((ARRAY['REQUESTED'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying, 'WITHDRAWN'::character varying])::text[])))
);
CREATE INDEX idx_excuses_event ON log_sheet_excuses USING btree (event_id) WHERE (event_id IS NOT NULL);
CREATE INDEX idx_excuses_requested_at ON log_sheet_excuses USING btree (requested_at);
CREATE INDEX idx_excuses_sheet ON log_sheet_excuses USING btree (log_sheet_id, id DESC);
CREATE INDEX idx_excuses_state ON log_sheet_excuses USING btree (state, id DESC);
CREATE UNIQUE INDEX ux_excuses_client_action ON log_sheet_excuses USING btree (client_action_id) WHERE (client_action_id IS NOT NULL);
CREATE UNIQUE INDEX ux_excuses_current ON log_sheet_excuses USING btree (log_sheet_id) WHERE ((state)::text <> 'WITHDRAWN'::text);
COMMENT ON TABLE log_sheet_excuses IS 'V79: why a round was not done, or was finished incomplete, and what the supervisor decided';

CREATE TABLE log_sheet_fields (
    id           bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    template_id  bigint,
    log_sheet_id bigint,
    field_key    character varying(255) NOT NULL,
    label        character varying(255),
    data_type    character varying(255),
    unit         character varying(255),
    required     boolean DEFAULT false NOT NULL,
    validation   jsonb,
    sort_order   integer,
    version      integer,
    deleted      boolean DEFAULT false NOT NULL,
    created_at   bigint,
    updated_at   bigint,
    help_text    character varying(500),
    CONSTRAINT log_sheet_fields_pkey PRIMARY KEY (id),
    CONSTRAINT log_sheet_fields_log_sheet_id_fkey FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_fields_template_id_fkey FOREIGN KEY (template_id) REFERENCES log_sheet_templates(id) ON DELETE CASCADE,
    CONSTRAINT ck_log_sheet_fields_one_owner CHECK (((template_id IS NOT NULL) <> (log_sheet_id IS NOT NULL)))
);
CREATE UNIQUE INDEX ux_log_sheet_fields_sheet_key_lower ON log_sheet_fields USING btree (log_sheet_id, lower((field_key)::text)) WHERE (log_sheet_id IS NOT NULL);
CREATE UNIQUE INDEX ux_log_sheet_fields_template_key_lower ON log_sheet_fields USING btree (template_id, lower((field_key)::text)) WHERE (template_id IS NOT NULL);

CREATE TABLE log_sheet_reading_decisions (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_id         bigint NOT NULL,
    log_sheet_entry_id   bigint NOT NULL,
    kind                 character varying(10) NOT NULL,
    removed_revision_id  bigint,
    source_revision_id   bigint,
    source_submission_id bigint,
    reason               character varying(1000) NOT NULL,
    decided_by_user_id   bigint NOT NULL,
    decided_at           bigint NOT NULL,
    CONSTRAINT log_sheet_reading_decisions_pkey PRIMARY KEY (id),
    CONSTRAINT log_sheet_reading_decisions_decided_by_user_id_fkey FOREIGN KEY (decided_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_reading_decisions_log_sheet_entry_id_fkey FOREIGN KEY (log_sheet_entry_id) REFERENCES log_sheet_entries(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_reading_decisions_log_sheet_id_fkey FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_reading_decisions_removed_revision_id_fkey FOREIGN KEY (removed_revision_id) REFERENCES log_sheet_entry_revisions(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_reading_decisions_source_revision_id_fkey FOREIGN KEY (source_revision_id) REFERENCES log_sheet_entry_revisions(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_reading_decisions_source_submission_id_fkey FOREIGN KEY (source_submission_id) REFERENCES log_sheet_void_submissions(id) ON DELETE CASCADE,
    CONSTRAINT ck_reading_decisions_kind CHECK (((((kind)::text = 'REJECT'::text) AND (removed_revision_id IS NOT NULL) AND (source_revision_id IS NULL) AND (source_submission_id IS NULL)) OR (((kind)::text = 'RESTORE'::text) AND (source_revision_id IS NOT NULL) AND (source_submission_id IS NULL)) OR (((kind)::text = 'TAKE'::text) AND (source_submission_id IS NOT NULL) AND (source_revision_id IS NULL)) OR (((kind)::text = 'CORRECT'::text) AND (source_revision_id IS NULL) AND (source_submission_id IS NULL)))),
    CONSTRAINT ck_reading_decisions_reason CHECK ((length(btrim((reason)::text)) > 0))
);
CREATE INDEX idx_reading_decisions_entry ON log_sheet_reading_decisions USING btree (log_sheet_entry_id, id DESC);
CREATE INDEX idx_reading_decisions_sheet ON log_sheet_reading_decisions USING btree (log_sheet_id);
COMMENT ON TABLE log_sheet_reading_decisions IS 'V87: a supervisor''s decision about which reading of one asset stands. Append-only; the readings themselves are elsewhere';
COMMENT ON COLUMN log_sheet_reading_decisions.kind IS 'REJECT = none stands; RESTORE = an earlier reading is put back; TAKE = the reading of a kept submission; CORRECT = a value written by the supervisor';
COMMENT ON COLUMN log_sheet_reading_decisions.removed_revision_id IS 'The reading that stood before, as it was kept; null when none stood';

CREATE TABLE log_sheet_revisions (
    id                    bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_id          bigint NOT NULL,
    form_data             jsonb NOT NULL,
    recorded_by_user_id   bigint,
    recorded_at           bigint,
    superseded_by_user_id bigint,
    superseded_at         bigint NOT NULL,
    superseded_source     character varying(20),
    sheet_status          character varying(30),
    CONSTRAINT log_sheet_revisions_pkey PRIMARY KEY (id),
    CONSTRAINT log_sheet_revisions_log_sheet_id_fkey FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT log_sheet_revisions_recorded_by_user_id_fkey FOREIGN KEY (recorded_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_revisions_superseded_by_user_id_fkey FOREIGN KEY (superseded_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_lsr_superseded_source CHECK (((superseded_source IS NULL) OR ((superseded_source)::text = ANY ((ARRAY['WEB'::character varying, 'MOBILE'::character varying, 'SERVER'::character varying])::text[]))))
);
CREATE INDEX idx_lsr_sheet ON log_sheet_revisions USING btree (log_sheet_id, id DESC);

CREATE TABLE log_sheet_template_assets (
    template_id bigint NOT NULL,
    asset_id    bigint NOT NULL,
    CONSTRAINT log_sheet_template_assets_pkey PRIMARY KEY (template_id, asset_id),
    CONSTRAINT fk_lsta_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_lsta_template FOREIGN KEY (template_id) REFERENCES log_sheet_templates(id) ON DELETE CASCADE
);
CREATE INDEX idx_lsta_asset_id ON log_sheet_template_assets USING btree (asset_id);
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON log_sheet_template_assets REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON log_sheet_template_assets REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON log_sheet_template_assets FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON log_sheet_template_assets REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE log_sheet_templates (
    id                        bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    name                      character varying(255) NOT NULL,
    description               character varying(255),
    scope_type                character varying(255),
    scope_id                  bigint,
    class_id                  bigint,
    asset_selection_mode      character varying(20) DEFAULT 'SCOPE'::character varying NOT NULL,
    operational_unit_id       bigint,
    restrict_scope_to_unit    boolean DEFAULT true NOT NULL,
    generation_mode           character varying(20) DEFAULT 'MANUAL'::character varying NOT NULL,
    recurrence_unit           character varying(20),
    recurrence_every          integer,
    schedule_start_at         bigint,
    schedule_active           boolean DEFAULT false NOT NULL,
    next_run_at               bigint,
    last_run_at               bigint,
    completion_window_minutes integer,
    active                    boolean DEFAULT true NOT NULL,
    created_at                bigint,
    updated_at                bigint,
    scan_mode                 character varying(20) DEFAULT 'NFC'::character varying NOT NULL,
    category_id               bigint,
    parameter_rules           jsonb,
    parameter_revision        bigint DEFAULT 0 NOT NULL,
    require_round_answers     boolean DEFAULT false NOT NULL,
    CONSTRAINT log_sheet_templates_pkey PRIMARY KEY (id),
    CONSTRAINT fk_log_sheet_templates_category FOREIGN KEY (category_id) REFERENCES log_sheet_categories(id),
    CONSTRAINT fk_log_sheet_templates_class FOREIGN KEY (class_id) REFERENCES asset_classes(id) ON DELETE RESTRICT,
    CONSTRAINT fk_log_sheet_templates_unit FOREIGN KEY (operational_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT
);
CREATE INDEX idx_log_sheet_templates_category_id ON log_sheet_templates USING btree (category_id) WHERE (category_id IS NOT NULL);
CREATE INDEX idx_log_sheet_templates_next_run_at ON log_sheet_templates USING btree (next_run_at);
CREATE INDEX idx_log_sheet_templates_operational_unit_id ON log_sheet_templates USING btree (operational_unit_id);
CREATE INDEX idx_log_sheet_templates_updated_at ON log_sheet_templates USING btree (updated_at);
CREATE UNIQUE INDEX ux_log_sheet_templates_name_lower ON log_sheet_templates USING btree (lower((name)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON log_sheet_templates REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed('next_run_at', 'last_run_at');
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON log_sheet_templates REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed('next_run_at', 'last_run_at');
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON log_sheet_templates FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON log_sheet_templates REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed('next_run_at', 'last_run_at');
COMMENT ON COLUMN log_sheet_templates.scan_mode IS 'How a round raised from this template identifies its assets: NFC, QR, NFC_OR_QR or NONE. Copied onto each sheet at generation (V11).';
COMMENT ON COLUMN log_sheet_templates.require_round_answers IS 'V79: true = a round of this template is completed only when its required round-level questions are answered; frozen onto each round';

CREATE TABLE log_sheet_void_submissions (
    id                     bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_id           bigint NOT NULL,
    submitted_by_user_id   bigint,
    completed_at           bigint,
    synced_at              bigint,
    reason                 character varying(255),
    payload                jsonb,
    sheet_form_data        jsonb,
    late_progress          boolean DEFAULT false NOT NULL,
    payload_hash           character varying(64),
    completed_at_reported  bigint,
    client_clock_offset_ms bigint,
    origin                 character varying(10) DEFAULT 'REFUSED'::character varying NOT NULL,
    accepted_at            bigint,
    accepted_by_user_id    bigint,
    accept_reason          character varying(1000),
    displaced_round        jsonb,
    CONSTRAINT log_sheet_void_submissions_pkey PRIMARY KEY (id),
    CONSTRAINT fk_lsvs_log_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT fk_lsvs_submitted_by_user FOREIGN KEY (submitted_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheet_void_submissions_accepted_by_user_id_fkey FOREIGN KEY (accepted_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_lsvs_accepted CHECK ((((accepted_at IS NULL) AND (accepted_by_user_id IS NULL) AND (accept_reason IS NULL)) OR ((accepted_at IS NOT NULL) AND (accepted_by_user_id IS NOT NULL) AND (length(btrim((accept_reason)::text)) > 0)))),
    CONSTRAINT ck_lsvs_origin CHECK (((origin)::text = ANY ((ARRAY['REFUSED'::character varying, 'DISPLACED'::character varying])::text[])))
);
CREATE INDEX idx_lsvs_log_sheet_id ON log_sheet_void_submissions USING btree (log_sheet_id);
CREATE INDEX idx_lsvs_sheet_submitter ON log_sheet_void_submissions USING btree (log_sheet_id, submitted_by_user_id);
CREATE UNIQUE INDEX ux_lsvs_late_progress_per_user ON log_sheet_void_submissions USING btree (log_sheet_id, submitted_by_user_id) WHERE (late_progress AND (accepted_at IS NULL));
COMMENT ON COLUMN log_sheet_void_submissions.sheet_form_data IS 'The round''s own answers exactly as the refused submission carried them; NULL when it carried none.';
COMMENT ON COLUMN log_sheet_void_submissions.origin IS 'V79: REFUSED = sent by a tablet and not applied; DISPLACED = the round''s own submission, kept when another was accepted over it';
COMMENT ON COLUMN log_sheet_void_submissions.accepted_at IS 'V79: when a supervisor made this the main submission of the round; once only';
COMMENT ON COLUMN log_sheet_void_submissions.displaced_round IS 'V79: on a DISPLACED row, the round''s own columns that described that submission (operator name, who answered the round''s questions)';

CREATE TABLE log_sheets (
    id                               bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    template_id                      bigint,
    template_name                    character varying(255),
    scope_summary                    character varying(255),
    operational_unit_id              bigint,
    status                           character varying(30) DEFAULT 'PENDING'::character varying NOT NULL,
    origin                           character varying(20) DEFAULT 'MANUAL'::character varying NOT NULL,
    assignee_user_id                 bigint,
    assignment_type                  character varying(30),
    assigned_by_user_id              bigint,
    completed_by_user_id             bigint,
    operator_name                    character varying(255),
    notes                            character varying(4000),
    due_at                           bigint,
    assigned_at                      bigint,
    claimed_at                       bigint,
    started_at                       bigint,
    completed_at                     bigint,
    expired_at                       bigint,
    cancelled_at                     bigint,
    submitted_at                     bigint,
    synced_at                        bigint,
    draft_saved_at                   bigint,
    sync_status                      character varying(255),
    field_definitions_snapshot       jsonb,
    created_at                       bigint,
    updated_at                       bigint,
    draft_saved_by_user_id           bigint,
    draft_source                     character varying(20),
    approved_at                      bigint,
    approved_by_user_id              bigint,
    field_overrides_snapshot         jsonb,
    sheet_field_definitions_snapshot jsonb,
    sheet_form_data                  jsonb,
    sheet_form_filled_by_user_id     bigint,
    sheet_form_updated_at            bigint,
    sheet_form_source                character varying(20),
    scan_mode                        character varying(20) DEFAULT 'NFC'::character varying NOT NULL,
    category_id                      bigint,
    category_name                    character varying(255),
    completed_at_reported            bigint,
    client_clock_offset_ms           bigint,
    entry_schema                     jsonb,
    layout_snapshot                  jsonb,
    source_alarm_id                  bigint,
    require_round_answers            boolean DEFAULT false NOT NULL,
    excuse_kind                      character varying(12),
    excuse_state                     character varying(12),
    reopened_at                      bigint,
    reopened_from                    character varying(30),
    files_changed_at                 bigint,
    changed_at                       bigint GENERATED ALWAYS AS (
CASE
    WHEN ((status)::text = ANY ((ARRAY['SUBMITTED'::character varying, 'APPROVED'::character varying, 'VOIDED'::character varying, 'EXPIRED'::character varying, 'CANCELLED'::character varying])::text[])) THEN COALESCE(GREATEST(updated_at, files_changed_at), completed_at, expired_at, cancelled_at)
    ELSE reopened_at
END) STORED,
    round_key                        uuid DEFAULT gen_random_uuid() NOT NULL,
    CONSTRAINT log_sheets_pkey PRIMARY KEY (id),
    CONSTRAINT fk_log_sheets_assigned_by_user FOREIGN KEY (assigned_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_log_sheets_assignee_user FOREIGN KEY (assignee_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_log_sheets_category FOREIGN KEY (category_id) REFERENCES log_sheet_categories(id),
    CONSTRAINT fk_log_sheets_completed_by_user FOREIGN KEY (completed_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_log_sheets_template FOREIGN KEY (template_id) REFERENCES log_sheet_templates(id) ON DELETE RESTRICT,
    CONSTRAINT fk_log_sheets_unit FOREIGN KEY (operational_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheets_approved_by_user_id_fkey FOREIGN KEY (approved_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheets_draft_saved_by_user_id_fkey FOREIGN KEY (draft_saved_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheets_sheet_form_filled_by_user_id_fkey FOREIGN KEY (sheet_form_filled_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT log_sheets_source_alarm_id_fkey FOREIGN KEY (source_alarm_id) REFERENCES alarms(id) ON DELETE SET NULL,
    CONSTRAINT ck_log_sheets_category_frozen CHECK (((category_id IS NULL) = (category_name IS NULL))),
    CONSTRAINT ck_log_sheets_draft_source CHECK (((draft_source IS NULL) OR ((draft_source)::text = ANY ((ARRAY['WEB'::character varying, 'MOBILE'::character varying])::text[])))),
    CONSTRAINT ck_log_sheets_excuse CHECK ((((excuse_kind IS NULL) AND (excuse_state IS NULL)) OR (((excuse_kind)::text = ANY ((ARRAY['NOT_DONE'::character varying, 'UNFINISHED'::character varying])::text[])) AND ((excuse_state)::text = ANY ((ARRAY['REQUESTED'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[]))))),
    CONSTRAINT ck_log_sheets_reopened CHECK (((reopened_at IS NULL) = (reopened_from IS NULL)))
);
CREATE INDEX idx_log_sheets_approved_at ON log_sheets USING btree (approved_at, id) WHERE (approved_at IS NOT NULL);
CREATE INDEX idx_log_sheets_assignee_user_id ON log_sheets USING btree (assignee_user_id);
CREATE INDEX idx_log_sheets_awaiting_approval ON log_sheets USING btree (operational_unit_id, completed_at) WHERE ((status)::text = 'SUBMITTED'::text);
CREATE INDEX idx_log_sheets_category_id ON log_sheets USING btree (category_id) WHERE (category_id IS NOT NULL);
CREATE INDEX idx_log_sheets_changed_at ON log_sheets USING btree (changed_at, id) WHERE (changed_at IS NOT NULL);
CREATE INDEX idx_log_sheets_created_at ON log_sheets USING btree (created_at);
CREATE INDEX idx_log_sheets_due_at ON log_sheets USING btree (due_at);
CREATE INDEX idx_log_sheets_expired_due ON log_sheets USING btree (due_at, operational_unit_id) WHERE ((status)::text = 'EXPIRED'::text);
CREATE INDEX idx_log_sheets_operational_unit_id ON log_sheets USING btree (operational_unit_id);
CREATE INDEX idx_log_sheets_source_alarm ON log_sheets USING btree (source_alarm_id, id) WHERE (source_alarm_id IS NOT NULL);
CREATE INDEX idx_log_sheets_status ON log_sheets USING btree (status);
CREATE INDEX idx_log_sheets_status_finalized_at ON log_sheets USING btree (status, COALESCE(completed_at, expired_at, cancelled_at));
CREATE INDEX idx_log_sheets_unit_status ON log_sheets USING btree (operational_unit_id, status);
CREATE TRIGGER trg_log_sheets_keep BEFORE DELETE ON log_sheets FOR EACH ROW EXECUTE FUNCTION refuse_record_delete();
CREATE TRIGGER trg_log_sheets_keep_all BEFORE TRUNCATE ON log_sheets FOR EACH STATEMENT EXECUTE FUNCTION refuse_record_delete();
CREATE TRIGGER update_sheet_accepted_entries AFTER UPDATE OF status, completed_at ON log_sheets FOR EACH ROW WHEN ((
        CASE
            WHEN ((old.status)::text = ANY ((ARRAY['SUBMITTED'::character varying, 'APPROVED'::character varying])::text[])) THEN old.completed_at
            ELSE NULL::bigint
        END IS DISTINCT FROM
        CASE
            WHEN ((new.status)::text = ANY ((ARRAY['SUBMITTED'::character varying, 'APPROVED'::character varying])::text[])) THEN new.completed_at
            ELSE NULL::bigint
        END)) EXECUTE FUNCTION update_sheet_accepted_entries();
COMMENT ON COLUMN log_sheets.draft_saved_at IS 'Last time partial values were stored on this sheet without a submission, from either surface. See draft_source for which one.';
COMMENT ON COLUMN log_sheets.approved_at IS 'When a supervisor accepted this completed round. Set with status = APPROVED and cleared when the approval is withdrawn. The approver may be the same person who completed it.';
COMMENT ON COLUMN log_sheets.sheet_field_definitions_snapshot IS 'The sheet-level questions frozen when this round was raised. Editing the template later must not re-describe a round already walked — the same rule as field_definitions_snapshot.';
COMMENT ON COLUMN log_sheets.sheet_form_data IS 'Answers to this round own questions, keyed by field_key. Unanswered keys are not stored.';
COMMENT ON COLUMN log_sheets.scan_mode IS 'How THIS round identifies its assets, frozen when it was raised so a later change to the template cannot change the rules under an operator already walking it (V11).';
COMMENT ON COLUMN log_sheets.source_alarm_id IS 'V70: the alarm this custom round was raised from («صدور لاگ‌شیت برای این تجهیز»); NULL for every other round.';
COMMENT ON COLUMN log_sheets.require_round_answers IS 'V79: frozen from the template when the round was raised; on a custom round, set beside its questions until the first answer';
COMMENT ON COLUMN log_sheets.excuse_state IS 'V79: verdict on the current excuse (log_sheet_excuses); APPROVED leaves the round out of the adjusted compliance rate';
COMMENT ON COLUMN log_sheets.reopened_at IS 'When a finished round was last opened again; kept afterwards';
COMMENT ON COLUMN log_sheets.reopened_from IS 'The finished status it had then';
COMMENT ON COLUMN log_sheets.files_changed_at IS 'When a file of the finished round last came or went (trigger)';
COMMENT ON COLUMN log_sheets.changed_at IS 'What window=UPDATED of the integration API reads: NULL for a round that was never finished';
COMMENT ON COLUMN log_sheets.round_key IS 'This round and no other; sent to the tablet and back with its work (V92).';

CREATE TABLE lookup_downloads (
    id               bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    list_id          bigint NOT NULL,
    user_id          bigint,
    session_jti      character varying(64),
    revision         bigint NOT NULL,
    item_count       integer NOT NULL,
    since_updated_at bigint NOT NULL,
    since_id         bigint NOT NULL,
    fetched_at       bigint NOT NULL,
    CONSTRAINT lookup_downloads_pkey PRIMARY KEY (id),
    CONSTRAINT fk_lookup_downloads_list FOREIGN KEY (list_id) REFERENCES lookup_lists(id),
    CONSTRAINT fk_lookup_downloads_user FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT ck_lookup_downloads_item_count CHECK ((item_count >= 0))
);
CREATE INDEX idx_lookup_downloads_list ON lookup_downloads USING btree (list_id, fetched_at DESC);
CREATE INDEX idx_lookup_downloads_user ON lookup_downloads USING btree (user_id, fetched_at DESC);

CREATE TABLE lookup_items (
    id             bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    list_id        bigint NOT NULL,
    code           character varying(100) NOT NULL,
    label          character varying(255) NOT NULL,
    attributes     jsonb DEFAULT '{}'::jsonb NOT NULL,
    parent_item_id bigint,
    sort_order     integer DEFAULT 0 NOT NULL,
    active         boolean DEFAULT true NOT NULL,
    deactivated_at bigint,
    anonymised_at  bigint,
    search_text    text DEFAULT ''::text NOT NULL,
    created_at     bigint NOT NULL,
    updated_at     bigint NOT NULL,
    CONSTRAINT lookup_items_pkey PRIMARY KEY (id),
    CONSTRAINT fk_lookup_items_list FOREIGN KEY (list_id) REFERENCES lookup_lists(id),
    CONSTRAINT fk_lookup_items_parent FOREIGN KEY (parent_item_id) REFERENCES lookup_items(id),
    CONSTRAINT ck_lookup_items_anonymised_inactive CHECK (((anonymised_at IS NULL) OR (NOT active))),
    CONSTRAINT ck_lookup_items_attributes_obj CHECK ((jsonb_typeof(attributes) = 'object'::text)),
    CONSTRAINT ck_lookup_items_code_not_blank CHECK ((btrim((code)::text) <> ''::text)),
    CONSTRAINT ck_lookup_items_deactivated_at CHECK ((active = (deactivated_at IS NULL))),
    CONSTRAINT ck_lookup_items_label_not_blank CHECK ((btrim((label)::text) <> ''::text)),
    CONSTRAINT ck_lookup_items_parent_not_self CHECK (((parent_item_id IS NULL) OR (parent_item_id <> id)))
);
CREATE INDEX idx_lookup_items_list_sync ON lookup_items USING btree (list_id, updated_at, id);
CREATE INDEX idx_lookup_items_parent_item_id ON lookup_items USING btree (parent_item_id) WHERE (parent_item_id IS NOT NULL);
CREATE UNIQUE INDEX ux_lookup_items_list_code_lower ON lookup_items USING btree (list_id, lower((code)::text));

CREATE TABLE lookup_list_imports (
    id             bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    list_id        bigint NOT NULL,
    mode           character varying(20) NOT NULL,
    file_name      character varying(255),
    file_sha256    character varying(64) NOT NULL,
    rows_read      integer NOT NULL,
    added          integer NOT NULL,
    updated        integer NOT NULL,
    unchanged      integer NOT NULL,
    deactivated    integer NOT NULL,
    reactivated    integer NOT NULL,
    revision_after bigint NOT NULL,
    actor_user_id  bigint,
    created_at     bigint NOT NULL,
    CONSTRAINT lookup_list_imports_pkey PRIMARY KEY (id),
    CONSTRAINT fk_lookup_list_imports_actor FOREIGN KEY (actor_user_id) REFERENCES users(id),
    CONSTRAINT fk_lookup_list_imports_list FOREIGN KEY (list_id) REFERENCES lookup_lists(id) ON DELETE CASCADE,
    CONSTRAINT ck_lookup_list_imports_mode CHECK (((mode)::text = ANY ((ARRAY['ADD_UPDATE'::character varying, 'FULL_REPLACE'::character varying])::text[])))
);
CREATE INDEX idx_lookup_list_imports_list ON lookup_list_imports USING btree (list_id, created_at DESC);

CREATE TABLE lookup_lists (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code               character varying(50) NOT NULL,
    name               character varying(255) NOT NULL,
    description        character varying(1000),
    columns            jsonb DEFAULT '[]'::jsonb NOT NULL,
    parent_list_id     bigint,
    revision           bigint DEFAULT 0 NOT NULL,
    active             boolean DEFAULT true NOT NULL,
    created_at         bigint NOT NULL,
    updated_at         bigint NOT NULL,
    device_lease_hours integer DEFAULT 24 NOT NULL,
    CONSTRAINT lookup_lists_pkey PRIMARY KEY (id),
    CONSTRAINT fk_lookup_lists_parent FOREIGN KEY (parent_list_id) REFERENCES lookup_lists(id),
    CONSTRAINT ck_lookup_lists_code_not_blank CHECK ((btrim((code)::text) <> ''::text)),
    CONSTRAINT ck_lookup_lists_columns_array CHECK ((jsonb_typeof(columns) = 'array'::text)),
    CONSTRAINT ck_lookup_lists_device_lease_hours CHECK (((device_lease_hours >= 1) AND (device_lease_hours <= 720))),
    CONSTRAINT ck_lookup_lists_name_not_blank CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT ck_lookup_lists_parent_not_self CHECK (((parent_list_id IS NULL) OR (parent_list_id <> id))),
    CONSTRAINT ck_lookup_lists_revision_nonneg CHECK ((revision >= 0))
);
CREATE INDEX idx_lookup_lists_parent_list_id ON lookup_lists USING btree (parent_list_id) WHERE (parent_list_id IS NOT NULL);
CREATE UNIQUE INDEX ux_lookup_lists_code_lower ON lookup_lists USING btree (lower((code)::text));

CREATE TABLE main_functions (
    id          bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code        character varying(255) NOT NULL,
    name        character varying(255) NOT NULL,
    name_fa     character varying(255),
    parent_id   bigint,
    system_id   bigint,
    location_id bigint,
    status      character varying(30),
    created_at  bigint,
    updated_at  bigint,
    CONSTRAINT main_functions_pkey PRIMARY KEY (id),
    CONSTRAINT fk_main_functions_location FOREIGN KEY (location_id) REFERENCES locations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_main_functions_parent FOREIGN KEY (parent_id) REFERENCES main_functions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_main_functions_system FOREIGN KEY (system_id) REFERENCES plant_systems(id) ON DELETE RESTRICT
);
CREATE INDEX idx_main_functions_location_id ON main_functions USING btree (location_id);
CREATE INDEX idx_main_functions_parent_id ON main_functions USING btree (parent_id);
CREATE INDEX idx_main_functions_system_id ON main_functions USING btree (system_id);
CREATE INDEX idx_main_functions_updated_at ON main_functions USING btree (updated_at);
CREATE UNIQUE INDEX ux_main_functions_code_lower ON main_functions USING btree (lower((code)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON main_functions REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON main_functions REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON main_functions FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON main_functions REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE maintenance_need_units (
    need_id bigint NOT NULL,
    unit_id bigint NOT NULL,
    role    character varying(8) NOT NULL,
    CONSTRAINT maintenance_need_units_pkey PRIMARY KEY (need_id, unit_id),
    CONSTRAINT maintenance_need_units_need_id_fkey FOREIGN KEY (need_id) REFERENCES asset_maintenance_needs(id) ON DELETE CASCADE,
    CONSTRAINT maintenance_need_units_unit_id_fkey FOREIGN KEY (unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT ck_maintenance_need_units_role CHECK (((role)::text = ANY ((ARRAY['OWNER'::character varying, 'REPORTER'::character varying])::text[])))
);
CREATE INDEX idx_maintenance_need_units_unit ON maintenance_need_units USING btree (unit_id, need_id);
COMMENT ON TABLE maintenance_need_units IS 'Who reaches a need: an OWNER moves it, a REPORTER only sees it (V92).';

CREATE TABLE mobile_inventory_enrolments (
    id                  bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    inventory_id        bigint NOT NULL,
    device_id           bigint NOT NULL,
    linked_at           bigint NOT NULL,
    unlinked_at         bigint,
    linked_by_user_id   bigint NOT NULL,
    unlinked_by_user_id bigint,
    CONSTRAINT mobile_inventory_enrolments_pkey PRIMARY KEY (id),
    CONSTRAINT mobile_inventory_enrolments_device_id_fkey FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE RESTRICT,
    CONSTRAINT mobile_inventory_enrolments_inventory_id_fkey FOREIGN KEY (inventory_id) REFERENCES mobile_inventory_items(id) ON DELETE RESTRICT,
    CONSTRAINT mobile_inventory_enrolments_linked_by_user_id_fkey FOREIGN KEY (linked_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT mobile_inventory_enrolments_unlinked_by_user_id_fkey FOREIGN KEY (unlinked_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_mobile_inventory_enrolment_closed CHECK (((unlinked_at IS NULL) OR (unlinked_at >= linked_at))),
    CONSTRAINT ck_mobile_inventory_enrolment_unlinked_by CHECK (((unlinked_at IS NULL) = (unlinked_by_user_id IS NULL)))
);
CREATE UNIQUE INDEX ux_mobile_inventory_enrolments_active_device ON mobile_inventory_enrolments USING btree (device_id) WHERE (unlinked_at IS NULL);
CREATE UNIQUE INDEX ux_mobile_inventory_enrolments_active_item ON mobile_inventory_enrolments USING btree (inventory_id) WHERE (unlinked_at IS NULL);

CREATE TABLE mobile_inventory_events (
    id                  bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    inventory_id        bigint NOT NULL,
    event_type          character varying(32) NOT NULL,
    occurred_at         bigint NOT NULL,
    actor_user_id       bigint NOT NULL,
    enrolment_id        bigint,
    unit_before_id      bigint,
    unit_before_name    character varying(255),
    unit_after_id       bigint,
    unit_after_name     character varying(255),
    custodian_before_id bigint,
    custodian_after_id  bigint,
    device_id           bigint,
    lifecycle_before    character varying(16),
    lifecycle_after     character varying(16),
    CONSTRAINT mobile_inventory_events_pkey PRIMARY KEY (id),
    CONSTRAINT mobile_inventory_events_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT mobile_inventory_events_enrolment_id_fkey FOREIGN KEY (enrolment_id) REFERENCES mobile_inventory_enrolments(id) ON DELETE RESTRICT,
    CONSTRAINT mobile_inventory_events_inventory_id_fkey FOREIGN KEY (inventory_id) REFERENCES mobile_inventory_items(id) ON DELETE RESTRICT,
    CONSTRAINT ck_mobile_inventory_event_type CHECK (((event_type)::text = ANY ((ARRAY['CREATED'::character varying, 'SPECS_CHANGED'::character varying, 'TRANSFERRED'::character varying, 'CUSTODIAN_CHANGED'::character varying, 'LIFECYCLE_CHANGED'::character varying, 'LINKED'::character varying, 'UNLINKED'::character varying])::text[])))
);
CREATE INDEX idx_mobile_inventory_events_item ON mobile_inventory_events USING btree (inventory_id, occurred_at DESC, id DESC);

CREATE TABLE mobile_inventory_items (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    tag                  character varying(64) NOT NULL,
    display_name         character varying(120),
    device_class         character varying(16) NOT NULL,
    manufacturer         character varying(80),
    model                character varying(80),
    serial_number        character varying(80),
    has_sim              boolean DEFAULT false NOT NULL,
    sim_serial           character varying(22),
    imei_1               character varying(15),
    imei_2               character varying(15),
    installation_channel character varying(8),
    installed_version    character varying(64),
    operational_unit_id  bigint,
    custodian_user_id    bigint,
    lifecycle            character varying(16) NOT NULL,
    notes                character varying(500),
    row_version          integer DEFAULT 0 NOT NULL,
    created_at           bigint NOT NULL,
    updated_at           bigint NOT NULL,
    created_by_user_id   bigint NOT NULL,
    CONSTRAINT mobile_inventory_items_pkey PRIMARY KEY (id),
    CONSTRAINT mobile_inventory_items_created_by_user_id_fkey FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT mobile_inventory_items_custodian_user_id_fkey FOREIGN KEY (custodian_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT mobile_inventory_items_operational_unit_id_fkey FOREIGN KEY (operational_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT ck_mobile_inventory_channel CHECK (((installation_channel IS NULL) OR ((installation_channel)::text = ANY ((ARRAY['PWA'::character varying, 'APK'::character varying])::text[])))),
    CONSTRAINT ck_mobile_inventory_class CHECK (((device_class)::text = ANY ((ARRAY['TABLET'::character varying, 'PHONE'::character varying])::text[]))),
    CONSTRAINT ck_mobile_inventory_imei_distinct CHECK (((imei_2 IS NULL) OR (imei_1 IS NULL) OR ((imei_1)::text <> (imei_2)::text))),
    CONSTRAINT ck_mobile_inventory_in_service_has_unit CHECK ((((lifecycle)::text <> 'IN_SERVICE'::text) OR (operational_unit_id IS NOT NULL))),
    CONSTRAINT ck_mobile_inventory_lifecycle CHECK (((lifecycle)::text = ANY ((ARRAY['SPARE'::character varying, 'IN_SERVICE'::character varying, 'REPAIR'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT ck_mobile_inventory_sim CHECK ((((NOT has_sim) AND (sim_serial IS NULL) AND (imei_1 IS NULL) AND (imei_2 IS NULL)) OR (has_sim AND (sim_serial IS NOT NULL) AND (imei_1 IS NOT NULL)))),
    CONSTRAINT ck_mobile_inventory_version CHECK (((((installation_channel)::text = 'APK'::text) AND (installed_version IS NOT NULL)) OR (((installation_channel)::text IS DISTINCT FROM 'APK'::text) AND (installed_version IS NULL))))
);
CREATE INDEX idx_mobile_inventory_items_lifecycle ON mobile_inventory_items USING btree (lifecycle);
CREATE INDEX idx_mobile_inventory_items_unit ON mobile_inventory_items USING btree (operational_unit_id);
CREATE UNIQUE INDEX ux_mobile_inventory_items_imei1 ON mobile_inventory_items USING btree (imei_1) WHERE (imei_1 IS NOT NULL);
CREATE UNIQUE INDEX ux_mobile_inventory_items_imei2 ON mobile_inventory_items USING btree (imei_2) WHERE (imei_2 IS NOT NULL);
CREATE UNIQUE INDEX ux_mobile_inventory_items_serial_lower ON mobile_inventory_items USING btree (lower((serial_number)::text)) WHERE (serial_number IS NOT NULL);
CREATE UNIQUE INDEX ux_mobile_inventory_items_tag_lower ON mobile_inventory_items USING btree (lower((tag)::text));

CREATE TABLE nfc_fault_reports (
    id                  bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    log_sheet_id        bigint NOT NULL,
    asset_id            bigint NOT NULL,
    operational_unit_id bigint,
    reported_by_user_id bigint,
    reported_by_name    character varying(255),
    source              character varying(20) NOT NULL,
    reason              character varying(2000),
    status              character varying(20) DEFAULT 'OPEN'::character varying NOT NULL,
    reviewed_by_user_id bigint,
    reviewed_at         bigint,
    created_at          bigint NOT NULL,
    synced_at           bigint,
    client_action_id    character varying(255),
    local_id            character varying(255),
    CONSTRAINT nfc_fault_reports_pkey PRIMARY KEY (id),
    CONSTRAINT uk_nfc_fault_reports_client_action_id UNIQUE (client_action_id),
    CONSTRAINT fk_nfc_fault_reports_asset FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_nfc_fault_reports_log_sheet FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT fk_nfc_fault_reports_reported_by_user FOREIGN KEY (reported_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_nfc_fault_reports_reviewer FOREIGN KEY (reviewed_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_nfc_fault_reports_unit FOREIGN KEY (operational_unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT ck_nfc_fault_reports_status CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'REVIEWED'::character varying])::text[])))
);
CREATE INDEX idx_nfc_fault_reports_asset_id ON nfc_fault_reports USING btree (asset_id);
CREATE INDEX idx_nfc_fault_reports_created_at ON nfc_fault_reports USING btree (created_at DESC, id DESC);
CREATE INDEX idx_nfc_fault_reports_log_sheet_id ON nfc_fault_reports USING btree (log_sheet_id);
CREATE INDEX idx_nfc_fault_reports_unit_id ON nfc_fault_reports USING btree (operational_unit_id);

CREATE TABLE operational_units (
    id         bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code       character varying(255) NOT NULL,
    name       character varying(255),
    parent_id  bigint,
    created_at bigint,
    updated_at bigint,
    CONSTRAINT operational_units_pkey PRIMARY KEY (id),
    CONSTRAINT fk_operational_units_parent FOREIGN KEY (parent_id) REFERENCES operational_units(id) ON DELETE RESTRICT
);
CREATE INDEX idx_operational_units_parent_id ON operational_units USING btree (parent_id);
CREATE INDEX idx_operational_units_updated_at ON operational_units USING btree (updated_at);
CREATE UNIQUE INDEX ux_operational_units_code_lower ON operational_units USING btree (lower((code)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON operational_units REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON operational_units REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON operational_units FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON operational_units REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE otp_settings (
    id                 smallint NOT NULL,
    url                character varying(2000),
    header_name        character varying(64),
    header_value_enc   text,
    message            character varying(500),
    updated_at         bigint,
    updated_by_user_id bigint,
    scope              character varying(10) DEFAULT 'NONE'::character varying NOT NULL,
    CONSTRAINT otp_settings_pkey PRIMARY KEY (id),
    CONSTRAINT otp_settings_updated_by_user_id_fkey FOREIGN KEY (updated_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_otp_settings_complete CHECK ((((scope)::text = 'NONE'::text) OR ((url IS NOT NULL) AND (header_name IS NOT NULL) AND (header_value_enc IS NOT NULL) AND (message IS NOT NULL)))),
    CONSTRAINT ck_otp_settings_one_row CHECK ((id = 1)),
    CONSTRAINT ck_otp_settings_scope CHECK (((scope)::text = ANY ((ARRAY['NONE'::character varying, 'PANEL'::character varying, 'TABLET'::character varying, 'BOTH'::character varying])::text[])))
);
COMMENT ON TABLE otp_settings IS 'V82: where a one-time sign-in code is posted, its credential (encrypted) and the text of the message. One row.';
COMMENT ON COLUMN otp_settings.scope IS 'V86: where the code is asked: NONE, PANEL, TABLET or BOTH.';

CREATE TABLE outbound_action_roles (
    action_id bigint NOT NULL,
    role_id   bigint NOT NULL,
    CONSTRAINT outbound_action_roles_pkey PRIMARY KEY (action_id, role_id),
    CONSTRAINT outbound_action_roles_action_id_fkey FOREIGN KEY (action_id) REFERENCES outbound_actions(id) ON DELETE CASCADE,
    CONSTRAINT outbound_action_roles_role_id_fkey FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE CASCADE
);
CREATE INDEX idx_outbound_action_roles_role ON outbound_action_roles USING btree (role_id);
COMMENT ON TABLE outbound_action_roles IS 'V89: the roles that see a button of outbound_actions whose all_roles is false. A role still needs the permission of the endpoint that presses it.';

CREATE TABLE outbound_actions (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    label              character varying(100) NOT NULL,
    subject            character varying(30) DEFAULT 'MAINTENANCE_NEED'::character varying NOT NULL,
    target_id          bigint NOT NULL,
    filters            jsonb DEFAULT '{}'::jsonb NOT NULL,
    questions          jsonb DEFAULT '[]'::jsonb NOT NULL,
    one_open           boolean DEFAULT true NOT NULL,
    active             boolean DEFAULT true NOT NULL,
    body_shape         character varying(10) DEFAULT 'STANDARD'::character varying NOT NULL,
    body_mapping       jsonb,
    answer_mapping     jsonb,
    answer_max_bytes   integer DEFAULT 4096 NOT NULL,
    mapping_version    integer DEFAULT 1 NOT NULL,
    created_at         bigint NOT NULL,
    created_by_user_id bigint,
    updated_at         bigint NOT NULL,
    form_definition_id bigint,
    on_panel           boolean DEFAULT true NOT NULL,
    on_tablet          boolean DEFAULT false NOT NULL,
    all_roles          boolean DEFAULT true NOT NULL,
    sent_fields        jsonb DEFAULT '[]'::jsonb NOT NULL,
    CONSTRAINT outbound_actions_pkey PRIMARY KEY (id),
    CONSTRAINT outbound_actions_form_definition_id_fkey FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE RESTRICT,
    CONSTRAINT outbound_actions_target_id_fkey FOREIGN KEY (target_id) REFERENCES outbound_targets(id) ON DELETE RESTRICT,
    CONSTRAINT ck_outbound_actions_answer_bytes CHECK (((answer_max_bytes >= 1024) AND (answer_max_bytes <= 65536))),
    CONSTRAINT ck_outbound_actions_body_shape CHECK (((body_shape)::text = ANY ((ARRAY['STANDARD'::character varying, 'MAPPED'::character varying, 'BOTH'::character varying])::text[]))),
    CONSTRAINT ck_outbound_actions_form CHECK ((((subject)::text = 'FORM_SUBMISSION'::text) = (form_definition_id IS NOT NULL))),
    CONSTRAINT ck_outbound_actions_label CHECK ((length(btrim((label)::text)) > 0)),
    CONSTRAINT ck_outbound_actions_mapped_has_rows CHECK ((((body_shape)::text = 'STANDARD'::text) OR (body_mapping IS NOT NULL))),
    CONSTRAINT ck_outbound_actions_shown CHECK ((on_panel OR on_tablet)),
    CONSTRAINT ck_outbound_actions_subject CHECK (((subject)::text = ANY ((ARRAY['MAINTENANCE_NEED'::character varying, 'FORM_SUBMISSION'::character varying, 'LOG_SHEET'::character varying, 'LOG_SHEET_ASSET'::character varying, 'ASSET'::character varying])::text[]))),
    CONSTRAINT ck_outbound_actions_tablet CHECK (((NOT on_tablet) OR ((subject)::text = ANY ((ARRAY['FORM_SUBMISSION'::character varying, 'LOG_SHEET'::character varying, 'LOG_SHEET_ASSET'::character varying])::text[]))))
);
CREATE INDEX idx_outbound_actions_form ON outbound_actions USING btree (form_definition_id) WHERE (form_definition_id IS NOT NULL);
CREATE INDEX idx_outbound_actions_target ON outbound_actions USING btree (target_id);

CREATE TABLE outbound_requests (
    id                   uuid NOT NULL,
    action_id            bigint,
    action_label         character varying(100) NOT NULL,
    target_id            bigint,
    target_name          character varying(100) NOT NULL,
    need_id              bigint,
    state                character varying(20) NOT NULL,
    exclusive            boolean NOT NULL,
    answers              jsonb NOT NULL,
    body                 text NOT NULL,
    body_shape           character varying(10) NOT NULL,
    mapping_version      integer NOT NULL,
    requested_by_user_id bigint NOT NULL,
    requested_at         bigint NOT NULL,
    attempts             integer DEFAULT 0 NOT NULL,
    next_attempt_at      bigint NOT NULL,
    last_attempt_at      bigint,
    last_status_code     integer,
    last_error           character varying(500),
    external_id          character varying(100),
    external_url         character varying(500),
    external_message     character varying(500),
    note                 character varying(500),
    updated_at           bigint NOT NULL,
    subject              character varying(30) NOT NULL,
    form_submission_id   bigint,
    log_sheet_id         bigint,
    log_sheet_entry_id   bigint,
    asset_id             bigint,
    previous_request_id  uuid,
    source               character varying(10) DEFAULT 'WEB'::character varying NOT NULL,
    record_id            bigint GENERATED ALWAYS AS (COALESCE(need_id, form_submission_id, log_sheet_entry_id, log_sheet_id, asset_id)) STORED,
    destination          character varying(300),
    answer_mapping       jsonb,
    answer_max_bytes     integer,
    content_digest       character varying(64),
    CONSTRAINT need_action_requests_pkey PRIMARY KEY (id),
    CONSTRAINT need_action_requests_action_id_fkey FOREIGN KEY (action_id) REFERENCES outbound_actions(id) ON DELETE SET NULL,
    CONSTRAINT need_action_requests_need_id_fkey FOREIGN KEY (need_id) REFERENCES asset_maintenance_needs(id) ON DELETE CASCADE,
    CONSTRAINT need_action_requests_requested_by_user_id_fkey FOREIGN KEY (requested_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT need_action_requests_target_id_fkey FOREIGN KEY (target_id) REFERENCES outbound_targets(id) ON DELETE SET NULL,
    CONSTRAINT outbound_requests_asset_id_fkey FOREIGN KEY (asset_id) REFERENCES asset_entries(id) ON DELETE RESTRICT,
    CONSTRAINT outbound_requests_form_submission_id_fkey FOREIGN KEY (form_submission_id) REFERENCES form_submissions(id) ON DELETE CASCADE,
    CONSTRAINT outbound_requests_log_sheet_entry_id_fkey FOREIGN KEY (log_sheet_entry_id) REFERENCES log_sheet_entries(id) ON DELETE CASCADE,
    CONSTRAINT outbound_requests_log_sheet_id_fkey FOREIGN KEY (log_sheet_id) REFERENCES log_sheets(id) ON DELETE CASCADE,
    CONSTRAINT outbound_requests_previous_request_id_fkey FOREIGN KEY (previous_request_id) REFERENCES outbound_requests(id) ON DELETE SET NULL,
    CONSTRAINT ck_outbound_requests_body_shape CHECK (((body_shape)::text = ANY ((ARRAY['STANDARD'::character varying, 'MAPPED'::character varying, 'BOTH'::character varying])::text[]))),
    CONSTRAINT ck_outbound_requests_record CHECK ((((need_id IS NOT NULL) = ((subject)::text = 'MAINTENANCE_NEED'::text)) AND ((form_submission_id IS NOT NULL) = ((subject)::text = 'FORM_SUBMISSION'::text)) AND ((log_sheet_id IS NOT NULL) = ((subject)::text = ANY ((ARRAY['LOG_SHEET'::character varying, 'LOG_SHEET_ASSET'::character varying])::text[]))) AND ((log_sheet_entry_id IS NOT NULL) = ((subject)::text = 'LOG_SHEET_ASSET'::text)) AND ((asset_id IS NOT NULL) = ((subject)::text = 'ASSET'::text)))),
    CONSTRAINT ck_outbound_requests_source CHECK (((source)::text = ANY ((ARRAY['WEB'::character varying, 'MOBILE'::character varying])::text[]))),
    CONSTRAINT ck_outbound_requests_state CHECK (((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'SENT'::character varying, 'ACCEPTED'::character varying, 'REJECTED'::character varying, 'FAILED'::character varying, 'COMPLETED'::character varying])::text[])))
);
CREATE INDEX idx_outbound_requests_asset ON outbound_requests USING btree (asset_id) WHERE (asset_id IS NOT NULL);
CREATE INDEX idx_outbound_requests_due ON outbound_requests USING btree (next_attempt_at, id) WHERE ((state)::text = 'QUEUED'::text);
CREATE INDEX idx_outbound_requests_entry ON outbound_requests USING btree (log_sheet_entry_id) WHERE (log_sheet_entry_id IS NOT NULL);
CREATE INDEX idx_outbound_requests_form ON outbound_requests USING btree (form_submission_id) WHERE (form_submission_id IS NOT NULL);
CREATE INDEX idx_outbound_requests_need ON outbound_requests USING btree (need_id) WHERE (need_id IS NOT NULL);
CREATE INDEX idx_outbound_requests_previous ON outbound_requests USING btree (previous_request_id) WHERE (previous_request_id IS NOT NULL);
CREATE INDEX idx_outbound_requests_record ON outbound_requests USING btree (subject, record_id, requested_at DESC);
CREATE INDEX idx_outbound_requests_sheet ON outbound_requests USING btree (log_sheet_id) WHERE (log_sheet_id IS NOT NULL);
CREATE INDEX idx_outbound_requests_state ON outbound_requests USING btree (state, requested_at DESC);
CREATE UNIQUE INDEX ux_outbound_requests_open ON outbound_requests USING btree (action_id, record_id) WHERE (exclusive AND ((state)::text = ANY ((ARRAY['QUEUED'::character varying, 'SENT'::character varying, 'ACCEPTED'::character varying])::text[])));
COMMENT ON TABLE outbound_requests IS 'V71, V89: one press of a button of outbound_actions on one record, and its delivery. body is the exact text sent on every attempt; the id is X-Event-Id.';

CREATE TABLE outbound_target_headers (
    target_id    bigint NOT NULL,
    position     integer NOT NULL,
    name         character varying(64) NOT NULL,
    value_stored text NOT NULL,
    secret       boolean DEFAULT false NOT NULL,
    CONSTRAINT pk_outbound_target_headers PRIMARY KEY (target_id, "position"),
    CONSTRAINT outbound_target_headers_target_id_fkey FOREIGN KEY (target_id) REFERENCES outbound_targets(id) ON DELETE CASCADE,
    CONSTRAINT ck_outbound_target_headers_position CHECK ((("position" >= 1) AND ("position" <= 5)))
);
CREATE UNIQUE INDEX ux_outbound_target_headers_name ON outbound_target_headers USING btree (target_id, lower((name)::text));

CREATE TABLE outbound_targets (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    name               character varying(100) NOT NULL,
    url                character varying(2000) NOT NULL,
    signing_secret     character varying(100) NOT NULL,
    auth_kind          character varying(20) DEFAULT 'NONE'::character varying NOT NULL,
    auth_header_name   character varying(64),
    auth_username      character varying(200),
    auth_secret_enc    text,
    active             boolean DEFAULT true NOT NULL,
    created_at         bigint NOT NULL,
    created_by_user_id bigint,
    updated_at         bigint NOT NULL,
    CONSTRAINT outbound_targets_pkey PRIMARY KEY (id),
    CONSTRAINT ck_outbound_targets_auth_kind CHECK (((auth_kind)::text = ANY ((ARRAY['NONE'::character varying, 'API_KEY_HEADER'::character varying, 'BEARER'::character varying, 'BASIC'::character varying])::text[]))),
    CONSTRAINT ck_outbound_targets_auth_secret CHECK ((((auth_kind)::text = 'NONE'::text) = (auth_secret_enc IS NULL))),
    CONSTRAINT ck_outbound_targets_basic_user CHECK ((((auth_kind)::text = 'BASIC'::text) = (auth_username IS NOT NULL))),
    CONSTRAINT ck_outbound_targets_name CHECK ((length(btrim((name)::text)) > 0)),
    CONSTRAINT ck_outbound_targets_url CHECK (((url)::text ~* '^https?://'::text))
);
CREATE UNIQUE INDEX ux_outbound_targets_name_lower ON outbound_targets USING btree (lower((name)::text));

CREATE TABLE permissions (
    id            bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code          character varying(255) NOT NULL,
    name          character varying(255),
    category      character varying(255),
    http_method   character varying(10),
    endpoint_path character varying(512),
    CONSTRAINT permissions_pkey PRIMARY KEY (id),
    CONSTRAINT uk_permissions_code UNIQUE (code)
);

CREATE TABLE plant_systems (
    id          bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code        character varying(255) NOT NULL,
    name        character varying(255) NOT NULL,
    name_fa     character varying(255),
    parent_id   bigint,
    location_id bigint,
    status      character varying(30),
    created_at  bigint,
    updated_at  bigint,
    CONSTRAINT plant_systems_pkey PRIMARY KEY (id),
    CONSTRAINT fk_plant_systems_location FOREIGN KEY (location_id) REFERENCES locations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_plant_systems_parent FOREIGN KEY (parent_id) REFERENCES plant_systems(id) ON DELETE RESTRICT
);
CREATE INDEX idx_plant_systems_location_id ON plant_systems USING btree (location_id);
CREATE INDEX idx_plant_systems_parent_id ON plant_systems USING btree (parent_id);
CREATE INDEX idx_plant_systems_updated_at ON plant_systems USING btree (updated_at);
CREATE UNIQUE INDEX ux_plant_systems_code_lower ON plant_systems USING btree (lower((code)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON plant_systems REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON plant_systems REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON plant_systems FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON plant_systems REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE print_format_files (
    version_id bigint NOT NULL,
    content    bytea NOT NULL,
    CONSTRAINT print_format_files_pkey PRIMARY KEY (version_id),
    CONSTRAINT print_format_files_version_id_fkey FOREIGN KEY (version_id) REFERENCES print_format_versions(id) ON DELETE CASCADE
);

CREATE TABLE print_format_versions (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    print_format_id    bigint NOT NULL,
    version_no         integer NOT NULL,
    effective_from     bigint NOT NULL,
    document_code      character varying(60),
    document_revision  character varying(30),
    landscape          boolean DEFAULT false NOT NULL,
    include_photos     boolean DEFAULT true NOT NULL,
    file_name          character varying(255),
    size_bytes         bigint,
    sha256             character varying(64),
    markers            jsonb,
    fonts              jsonb,
    created_by_user_id bigint,
    created_at         bigint NOT NULL,
    CONSTRAINT print_format_versions_pkey PRIMARY KEY (id),
    CONSTRAINT ux_print_format_versions_no UNIQUE (print_format_id, version_no),
    CONSTRAINT print_format_versions_created_by_user_id_fkey FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT print_format_versions_print_format_id_fkey FOREIGN KEY (print_format_id) REFERENCES print_formats(id) ON DELETE CASCADE
);
COMMENT ON COLUMN print_format_versions.effective_from IS 'V78: records finished from this instant on print with this version; a correction takes the instant of the version it corrects';

CREATE TABLE print_formats (
    id                 bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    owner_type         character varying(20) NOT NULL,
    form_definition_id bigint,
    template_id        bigint,
    kind               character varying(10) NOT NULL,
    name               character varying(120) NOT NULL,
    sort_order         integer DEFAULT 0 NOT NULL,
    active             boolean DEFAULT true NOT NULL,
    created_by_user_id bigint,
    created_at         bigint NOT NULL,
    updated_at         bigint NOT NULL,
    CONSTRAINT print_formats_pkey PRIMARY KEY (id),
    CONSTRAINT print_formats_created_by_user_id_fkey FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT print_formats_form_definition_id_fkey FOREIGN KEY (form_definition_id) REFERENCES form_definitions(id) ON DELETE CASCADE,
    CONSTRAINT print_formats_template_id_fkey FOREIGN KEY (template_id) REFERENCES log_sheet_templates(id) ON DELETE CASCADE,
    CONSTRAINT ck_print_formats_kind CHECK (((kind)::text = ANY ((ARRAY['STANDARD'::character varying, 'WORD'::character varying])::text[]))),
    CONSTRAINT ck_print_formats_owner CHECK (((((owner_type)::text = 'FORM'::text) AND (form_definition_id IS NOT NULL) AND (template_id IS NULL)) OR (((owner_type)::text = 'TEMPLATE'::text) AND (form_definition_id IS NULL) AND (template_id IS NOT NULL)) OR (((owner_type)::text = 'CUSTOM_SHEET'::text) AND (form_definition_id IS NULL) AND (template_id IS NULL))))
);
CREATE UNIQUE INDEX ux_print_formats_one_standard ON print_formats USING btree (owner_type, COALESCE(form_definition_id, template_id, (0)::bigint)) WHERE ((kind)::text = 'STANDARD'::text);
CREATE UNIQUE INDEX ux_print_formats_owner_name ON print_formats USING btree (owner_type, COALESCE(form_definition_id, template_id, (0)::bigint), lower((name)::text));
COMMENT ON TABLE print_formats IS 'V78: how a filing or a log sheet is printed; no active row for an owner means no print button';

CREATE TABLE print_letterhead (
    id                smallint DEFAULT 1 NOT NULL,
    organisation_name character varying(200),
    logo              bytea,
    logo_type         character varying(40),
    updated_at        bigint DEFAULT 0 NOT NULL,
    CONSTRAINT print_letterhead_pkey PRIMARY KEY (id),
    CONSTRAINT ck_print_letterhead_one_row CHECK ((id = 1))
);

CREATE TABLE reference_document_links (
    id          bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    document_id bigint NOT NULL,
    owner_type  character varying(20) NOT NULL,
    owner_id    bigint NOT NULL,
    sort_order  integer DEFAULT 0 NOT NULL,
    created_at  bigint NOT NULL,
    CONSTRAINT reference_document_links_pkey PRIMARY KEY (id),
    CONSTRAINT uk_reference_document_links UNIQUE (owner_type, owner_id, document_id),
    CONSTRAINT fk_reference_document_links_document FOREIGN KEY (document_id) REFERENCES reference_documents(id) ON DELETE CASCADE,
    CONSTRAINT ck_reference_document_links_owner_type CHECK (((owner_type)::text = ANY ((ARRAY['TEMPLATE'::character varying, 'FORM'::character varying, 'ASSET'::character varying, 'ASSET_CLASS'::character varying])::text[])))
);
CREATE INDEX ix_reference_document_links_document ON reference_document_links USING btree (document_id);

CREATE TABLE reference_documents (
    id                     bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    title                  character varying(255) NOT NULL,
    description            character varying(1000),
    file_name              character varying(255) NOT NULL,
    mime_type              character varying(100) NOT NULL,
    size_bytes             bigint NOT NULL,
    sha256                 character varying(64),
    storage_key            character varying(255) NOT NULL,
    revision               integer DEFAULT 1 NOT NULL,
    supersedes_document_id bigint,
    active                 boolean DEFAULT true NOT NULL,
    uploaded_by_user_id    bigint,
    uploaded_at            bigint NOT NULL,
    updated_at             bigint NOT NULL,
    CONSTRAINT reference_documents_pkey PRIMARY KEY (id),
    CONSTRAINT uk_reference_documents_storage_key UNIQUE (storage_key),
    CONSTRAINT fk_reference_documents_supersedes FOREIGN KEY (supersedes_document_id) REFERENCES reference_documents(id) ON DELETE RESTRICT,
    CONSTRAINT fk_reference_documents_uploader FOREIGN KEY (uploaded_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT ck_reference_documents_revision CHECK ((revision >= 1)),
    CONSTRAINT ck_reference_documents_size CHECK ((size_bytes > 0)),
    CONSTRAINT ck_reference_documents_type CHECK (((mime_type)::text = ANY ((ARRAY['application/pdf'::character varying, 'image/jpeg'::character varying, 'image/png'::character varying])::text[])))
);
CREATE UNIQUE INDEX ux_reference_documents_supersedes ON reference_documents USING btree (supersedes_document_id) WHERE (supersedes_document_id IS NOT NULL);

CREATE TABLE role_permissions (
    role_id       bigint NOT NULL,
    permission_id bigint NOT NULL,
    CONSTRAINT role_permissions_pkey PRIMARY KEY (role_id, permission_id),
    CONSTRAINT fk_role_permissions_permission FOREIGN KEY (permission_id) REFERENCES permissions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_role_permissions_role FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE RESTRICT
);
CREATE INDEX idx_role_permissions_permission_id ON role_permissions USING btree (permission_id);
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON role_permissions REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON role_permissions REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON role_permissions FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON role_permissions REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE roles (
    id          bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code        character varying(255) NOT NULL,
    name        character varying(255),
    description character varying(255),
    system_role boolean DEFAULT false NOT NULL,
    created_at  bigint,
    updated_at  bigint,
    CONSTRAINT roles_pkey PRIMARY KEY (id),
    CONSTRAINT uk_roles_code UNIQUE (code)
);

CREATE TABLE sub_functions (
    id               bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    code             character varying(255) NOT NULL,
    name             character varying(255),
    name_fa          character varying(255),
    tag              character varying(255) NOT NULL,
    parent_id        bigint,
    main_function_id bigint,
    system_id        bigint,
    location_id      bigint,
    status           character varying(30),
    created_at       bigint,
    updated_at       bigint,
    CONSTRAINT sub_functions_pkey PRIMARY KEY (id),
    CONSTRAINT fk_sub_functions_location FOREIGN KEY (location_id) REFERENCES locations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_sub_functions_main_function FOREIGN KEY (main_function_id) REFERENCES main_functions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_sub_functions_parent FOREIGN KEY (parent_id) REFERENCES sub_functions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_sub_functions_system FOREIGN KEY (system_id) REFERENCES plant_systems(id) ON DELETE RESTRICT
);
CREATE INDEX idx_sub_functions_location_id ON sub_functions USING btree (location_id);
CREATE INDEX idx_sub_functions_main_function_id ON sub_functions USING btree (main_function_id);
CREATE INDEX idx_sub_functions_parent_id ON sub_functions USING btree (parent_id);
CREATE INDEX idx_sub_functions_system_id ON sub_functions USING btree (system_id);
CREATE INDEX idx_sub_functions_updated_at ON sub_functions USING btree (updated_at);
CREATE UNIQUE INDEX ux_sub_functions_code_lower ON sub_functions USING btree (lower((code)::text));
CREATE UNIQUE INDEX ux_sub_functions_tag_lower ON sub_functions USING btree (lower((tag)::text));
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON sub_functions REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON sub_functions REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON sub_functions FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON sub_functions REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE tablet_watch_exclusions (
    id                  bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    device_id           bigint,
    session_id          bigint,
    note                character varying(255),
    excluded_at         bigint NOT NULL,
    excluded_by_user_id bigint NOT NULL,
    ended_at            bigint,
    ended_by_user_id    bigint,
    CONSTRAINT tablet_watch_exclusions_pkey PRIMARY KEY (id),
    CONSTRAINT tablet_watch_exclusions_device_id_fkey FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE RESTRICT,
    CONSTRAINT tablet_watch_exclusions_ended_by_user_id_fkey FOREIGN KEY (ended_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT tablet_watch_exclusions_excluded_by_user_id_fkey FOREIGN KEY (excluded_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT tablet_watch_exclusions_session_id_fkey FOREIGN KEY (session_id) REFERENCES api_sessions(id) ON DELETE CASCADE,
    CONSTRAINT ck_tablet_watch_exclusions_ended CHECK ((((ended_at IS NULL) = (ended_by_user_id IS NULL)) AND ((ended_at IS NULL) OR (ended_at >= excluded_at)))),
    CONSTRAINT ck_tablet_watch_exclusions_one_tablet CHECK ((num_nonnulls(device_id, session_id) = 1))
);
CREATE INDEX idx_tablet_watch_exclusions_session ON tablet_watch_exclusions USING btree (session_id) WHERE (session_id IS NOT NULL);
CREATE UNIQUE INDEX ux_tablet_watch_exclusions_open_device ON tablet_watch_exclusions USING btree (device_id) WHERE ((ended_at IS NULL) AND (device_id IS NOT NULL));
CREATE UNIQUE INDEX ux_tablet_watch_exclusions_open_session ON tablet_watch_exclusions USING btree (session_id) WHERE ((ended_at IS NULL) AND (session_id IS NOT NULL));
COMMENT ON TABLE tablet_watch_exclusions IS 'V80: tablets an administrator marked as not operational; no silent-tablet warning while a row is open.';

CREATE TABLE unit_operators (
    unit_id bigint NOT NULL,
    user_id bigint NOT NULL,
    CONSTRAINT unit_operators_pkey PRIMARY KEY (unit_id, user_id),
    CONSTRAINT fk_unit_operators_unit FOREIGN KEY (unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT fk_unit_operators_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_unit_operators_user_id ON unit_operators USING btree (user_id);
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON unit_operators REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON unit_operators REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON unit_operators FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON unit_operators REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE unit_supervisors (
    unit_id    bigint NOT NULL,
    user_id    bigint NOT NULL,
    is_primary boolean DEFAULT false NOT NULL,
    CONSTRAINT unit_supervisors_pkey PRIMARY KEY (unit_id, user_id),
    CONSTRAINT fk_unit_supervisors_unit FOREIGN KEY (unit_id) REFERENCES operational_units(id) ON DELETE RESTRICT,
    CONSTRAINT fk_unit_supervisors_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_unit_supervisors_user_id ON unit_supervisors USING btree (user_id);
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON unit_supervisors REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON unit_supervisors REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON unit_supervisors FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON unit_supervisors REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE user_roles (
    user_id bigint NOT NULL,
    role_id bigint NOT NULL,
    CONSTRAINT user_roles_pkey PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_user_roles_role FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE RESTRICT,
    CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_user_roles_user_id ON user_roles USING btree (user_id);
CREATE TRIGGER invalidate_directory_delete AFTER DELETE ON user_roles REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_insert AFTER INSERT ON user_roles REFERENCING NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();
CREATE TRIGGER invalidate_directory_truncate AFTER TRUNCATE ON user_roles FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory();
CREATE TRIGGER invalidate_directory_update AFTER UPDATE ON user_roles REFERENCING OLD TABLE AS old_rows NEW TABLE AS new_rows FOR EACH STATEMENT EXECUTE FUNCTION invalidate_asset_directory_changed();

CREATE TABLE users (
    id                   bigint GENERATED BY DEFAULT AS IDENTITY NOT NULL,
    username             character varying(255) NOT NULL,
    password_hash        character varying(255) NOT NULL,
    auth_type            character varying(32) DEFAULT 'LOCAL'::character varying NOT NULL,
    full_name            character varying(255),
    personnel_code       character varying(50) NOT NULL,
    shift                character varying(100),
    national_code        character varying(15),
    phone_number         character varying(15),
    nfc_tag_id           character varying(50),
    active               boolean DEFAULT true NOT NULL,
    created_at           bigint,
    updated_at           bigint,
    org_unit             character varying(150),
    org_position         character varying(150),
    must_change_password boolean DEFAULT false NOT NULL,
    email                character varying(254),
    otp_enabled          boolean DEFAULT false NOT NULL,
    CONSTRAINT users_pkey PRIMARY KEY (id),
    CONSTRAINT uk_users_username UNIQUE (username),
    CONSTRAINT ck_users_auth_type CHECK (((auth_type)::text = ANY ((ARRAY['LOCAL'::character varying, 'ACTIVE_DIRECTORY'::character varying, 'HYBRID'::character varying])::text[]))),
    CONSTRAINT ck_users_otp_needs_contact CHECK (((NOT otp_enabled) OR (phone_number IS NOT NULL) OR (email IS NOT NULL)))
);
CREATE UNIQUE INDEX ux_users_email_lower ON users USING btree (lower((email)::text));
CREATE UNIQUE INDEX ux_users_national_code ON users USING btree (national_code);
CREATE UNIQUE INDEX ux_users_nfc_tag_id_lower ON users USING btree (lower((nfc_tag_id)::text));
CREATE UNIQUE INDEX ux_users_personnel_code_lower ON users USING btree (lower((personnel_code)::text));
CREATE UNIQUE INDEX ux_users_phone_number ON users USING btree (phone_number);
COMMENT ON COLUMN users.email IS 'V82: optional; blank or unique, case-insensitively.';
COMMENT ON COLUMN users.otp_enabled IS 'V82: a one-time code follows the password, where otp_settings.scope asks for one.';
```
<!-- schema-ddl:end -->
