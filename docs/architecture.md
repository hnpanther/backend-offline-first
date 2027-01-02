# System Architecture

Four tiers, one rule that shapes all of them: **an operator on a plant floor with no signal must
be able to do a full round.** Everything below either serves that or is constrained by it.

> This document is the map. The detail lives in the other files, and each section says where.
> When a component changes, the description here changes in the same commit — see
> [CLAUDE.md](../CLAUDE.md). Looking for the code of one matter? Go straight to [§7](#7-where-to-look-for-a-matter).

---

# 1. The whole picture

![Offline-first enterprise field data collection system — React PWA, nginx, Spring Boot, PostgreSQL](images/system-architecture.jpg)

<sub>Source: `docs/images/system-architecture.jpg`. The same structure is below as a Mermaid diagram, which is the one to edit when something moves — it is text, so it diffs, and it renders on GitHub and in the IDE without opening an image. Keep the two in step, or delete whichever one stops being true.</sub>

<details>
<summary><b>The same diagram as Mermaid</b> — editable, diffable, and what a reviewer sees in a pull request</summary>

```mermaid
flowchart TB
    subgraph tablet["📱 Android tablet — offline-first PWA"]
        direction TB
        ui["<b>React UI</b><br/>React 18 + TypeScript<br/>MUI, RTL<br/>React Router"]
        state["<b>State</b><br/>Zustand<br/>UI + session state"]
        api["<b>API client</b><br/>REST, JWT header<br/>relative /api calls"]
        sync["<b>Sync manager</b><br/>bootstrap pull · inbox pull · outbound push<br/>30 s timer + online event · idempotent submits"]
        dexie[("<b>IndexedDB / Dexie</b><br/><i>local source of truth</i><br/>session · inbox · sheets · entries<br/>per-sheet reference data · field definitions<br/>outbound queue · attachments")]
        sw["<b>Service worker</b><br/>Workbox precache<br/>app shell, offline start"]
        dev["<b>Device</b><br/>Web NFC · camera<br/>audio · video"]

        ui --> state --> api
        ui --> sync
        sync <--> dexie
        ui <--> dexie
        dev --> ui
    end

    subgraph edge["🌐 nginx"]
        ngx["TLS termination (443)<br/>serves the static PWA<br/>proxies /api/* → :8081<br/><i>the tablet never reaches Spring directly</i>"]
    end

    subgraph backend["☕ Spring Boot backend :8081"]
        direction TB
        sec["<b>Security</b><br/>4 filter chains<br/>JWT · session · API key<br/>permission-based authorization"]
        rest["<b>REST API</b> /api/**<br/>auth · log sheets · bundles<br/>ad-hoc forms · attachments · NFC"]
        web["<b>Web admin panel</b><br/>Thymeleaf + Bootstrap, RTL<br/>session login<br/>master data · forms · reports"]
        svc["<b>Services</b><br/>log sheet lifecycle · assignment<br/>hierarchy &amp; scope · reports"]
        jobs["<b>Schedulers</b><br/>generation · expiry<br/>sweeps · purges"]
        repo["<b>Repositories</b><br/>Spring Data JPA"]

        rest --> svc
        web --> svc
        svc --> repo
        jobs --> svc
    end

    db[("<b>PostgreSQL</b><br/><i>system of record</i><br/>users · roles · permissions<br/>hierarchy · assets<br/>log sheets · form filings<br/>audit")]
    files[("<b>Attachment storage</b><br/>photos · voice notes · video<br/>on disk or an S3 bucket, referenced by DB rows")]

    browser["🖥️ Admin / supervisor<br/>browser"]

    tablet -- "HTTPS" --> edge
    browser -- "HTTPS" --> edge
    edge -- "/api/*" --> backend
    edge -- "panel" --> backend
    repo --> db
    svc --> files

    classDef store fill:#e0f2f1,stroke:#00695c,color:#004d40
    classDef edgeBox fill:#ede7f6,stroke:#4527a0,color:#311b92
    class dexie,db,files store
    class ngx edgeBox
```

</details>

---

# 2. What each tier is for

## The tablet is a workspace, not a cache

The PWA holds its own database and works entirely from it. A round is filled, photographed,
NFC-scanned and completed with the network absent for the whole shift; the sync manager
reconciles afterwards.

Three things follow, and they explain most of the client's design:

- **Every screen reads IndexedDB, never the network.** A screen that awaits a fetch is a screen
  that is blank in a basement.
- **Reference data travels with the work.** A sheet's bundle carries the assets, the hierarchy
  slice and the *field definitions as they were when the sheet was generated* — a template edited
  afterwards must not change a form somebody is halfway through.
- **Writes are queued, not sent.** The outbound queue survives a reload and a battery pull, and
  every submit carries a `clientActionId` so replaying it is free. A round in progress *also*
  reports what it has recorded so far whenever there is a link — so a supervisor can see how far
  it has got, and a handover carries the previous operator's work — but that report is a separate,
  best-effort queue that never touches the submission.

Details: PWA [`docs/sync.md`](../../offline-first-pwa/docs/sync.md) and
[`docs/storage.md`](../../offline-first-pwa/docs/storage.md).

## nginx is the only thing the tablet talks to

It terminates TLS, serves the built PWA as static files, and proxies `/api/*` to Spring Boot on
loopback `:8081`. The backend never needs to bind 443 or run as root, and 8081 is not exposed on
the network at all.

The PWA calls **relative** `/api` paths for the same reason: same-origin means no CORS
preflight per request, no origin baked into the build, and one certificate.

Details: [`docs/deployment.md`](deployment.md) and the PWA's own deployment guide.

## Spring Boot is the system of record's gatekeeper

Four security filter chains, in order, because they authenticate four different kinds of caller:

| Order | Path | Credential | Principal |
|---|---|---|---|
| 0 | `/integration/**` | `X-API-Key` | no user at all — a key, scoped to read completed rounds |
| 1 | `/api/**` | Bearer JWT + a live `api_sessions` row | a user, resolved from the database on **every request** |
| 2 | panel | form login + HTTP session | a user, captured at login |
| — | `/actuator/health/*` | none | liveness and readiness probes only |

Authorization is by **permission**, never by role name — a duplicated role behaves exactly like
its original. Read [`docs/security.md`](security.md) before adding any endpoint.

**Two connections go the other way, and only when configured.** Since V17 a finished round can
raise an **alarm** ([alarms.md](alarms.md)), and a new or escalated alarm can be POSTed to webhook
receivers an administrator registers (V21). Since V71 a person can send a **maintenance need** to
another system — a CMMS, a warehouse system — with a button on the need's page
([outbound-requests.md](outbound-requests.md)). Those are the only outbound calls this server
makes: both are off until somebody registers a receiver or a target, both pass one SSRF guard
(`AlarmWebhookTargetPolicy`) and one signed POST (`SignedWebhookPost`), both run from an outbox on
a thread of their own, and no request — least of all a tablet delivering a round — ever waits for
them. Only the second reads anything back, and only a bounded number, link and message.

## The panel's HTML arrives finished — the script only adds behaviour

The administration panel is server-rendered Thymeleaf, and `enterprise-ui.js` runs over each page
afterwards. The line between them is not "markup versus interactivity", it is **paint time**:

- **The server emits everything that decides a box's size.** `enterprise-list-page` on
  `#pageContent`, `page-header` / `enterprise-page-header` / `page-title` on the heading block,
  `enterprise-data-table` on each table, and the `.enterprise-table-viewport` wrapper around it.
- **The script adds what is invisible if it arrives late** — column roles, badge and empty-value
  colouring, truncation, the density control, the column picker, sticky-header wiring.

The reason is that stylesheets block the first paint and scripts do not, so anything a script
styles is briefly shown at some *other* size. When those classes were script-applied, a list page
painted at Bootstrap's dimensions and then collapsed to roughly half its height a beat later.

The split is measured rather than assumed, and it is now complete: rendering `/log-sheets` with
only the head preference reader allowed, and again with all eleven scripts, gives the same page
height, the same row height and the same cell font. What still happens after the paint is the
table toolbar's *contents* being filled into a slot the template already sized, which moves
nothing.
[`performance.md` §4e](performance.md) has the measurements; AGENTS.md #126 has the reasoning and
the traps in moving them.

Two consequences worth keeping in mind when adding a page:

- Every `classList.add` in `enterprise-ui.js` is idempotent and `table.closest(...)` accepts a
  server-rendered wrapper, so the script is a no-op over correct markup rather than a second pass.
  Do not "simplify" it by removing those additions — they are the fallback for anything the
  server did not mark, including a browser without `:has()`.
- A new list page needs those classes in its template. `FirstPaintNeedsNoScriptTest` and
  `FirstPaintRenderedMarkupIntegrationTest` fail if it does not have them.

Static assets are served under content-hashed URLs with a one-year cache, which is what keeps the
cold-cache case rare; see [deployment.md](deployment.md).

## PostgreSQL is the system of record, and the disk holds the media

Everything authoritative is in the database. Files are the one exception: the *bytes* of
attachments, reference documents and import files live in one file store — on disk, or with
`app.storage.type=s3` in one bucket of an S3-compatible store on the plant network — and the row
that names them lives in the database, because a 25 MB photo in a JSONB column is a query nobody
can run twice (roadmap §63). `storage.StorageBackend` builds one `storage.BlobStore` per
namespace (`attachments/`, `reference-documents/`, `imports/`), and those stores are the only
code that touches the bytes. Each owner keeps its own rules above its store:
`AttachmentStorageService` the content checks, `ReferenceDocumentStorage` the PDF/JPEG/PNG
signature, `ImportFileStorageService` the job keys. The access checks stay in the services that
own them. A store never lists another namespace, so the attachment sweep cannot reach a manual. Each
namespace has its own health component (`attachmentStorage`, `referenceDocumentStorage`,
`importStorage`), and a store that does not answer is 503 `STORAGE_UNAVAILABLE`, never «missing»
([deployment.md](deployment.md#attachments-in-an-s3-bucket)).

**The file store and other systems are never called inside a database transaction** (issue A-01): decide in a
short transaction, do the outside work with none open, then decide again and write. The outbox does the same for
webhooks and requests. `NoOutsideIoInTransactionTest` keeps the rule.

Details: [`docs/schema.md`](schema.md).

## Ad-hoc forms sit beside rounds

A form filing is not a log sheet and not a template-less round. An administrator defines it
(`form_definitions`, `form_fields`) and names the operational units allowed to file it
(`form_definition_units`). The person filing chooses that unit. The server stores it as
`reporter_unit_id` and copies the same value onto `subject_unit_id` — there is no second picker.
The field list freezes on the first save. Status runs `DRAFT` → `SUBMITTED`, then approve or
void; a supervisor of that unit may reopen a submitted filing to draft, and the answers being
replaced are kept in `form_submission_revisions`.

The sidebar section «فرم‌های عملیاتی» is navigation only. Each form's page is locked to that
form (`GET:/form-submissions`). «همهٔ ارسال‌های فرم» needs `GET:/form-submissions/all`, granted
by default to whoever may create users. Web fill uses the log-sheet lookup picker and signature
stamp. Photo, audio and video use `att-uploader` and are offered only after a draft exists. A
file that arrives after submit is accepted only when that attachment id is already in
`form_data` for that field.

Detail: [`docs/security.md`](security.md) and [`docs/schema.md`](schema.md) (V29–V32).

## Two modules read what the rest recorded (V78)

`printing` and `reporting` are packages of their own, each with its entities, repositories, services and one switch in
`application.properties`. They depend on the core; nothing in the core depends on them beyond the two small template beans
that decide whether a button or menu entry is shown.

- **Printing** turns one finished record into a document model and writes that model as a page or into a Word
  template. It reads only what the record froze.
- **Reporting** runs an administrator's SQL over views in the schema `report`, as a second database role with a
  second pool. The application owns the views: they follow forms and classes, and are dropped before a migration.

Detail: [printing.md](printing.md), [sql-reports.md](sql-reports.md).

---

# 3. How a round actually flows

```mermaid
sequenceDiagram
    autonumber
    participant S as Scheduler
    participant DB as PostgreSQL
    participant API as REST API
    participant T as Tablet (IndexedDB)
    participant Op as Operator

    S->>DB: generate sheets whose template is due
    Note over S,DB: every 60 s — see §5
    T->>API: GET /api/log-sheets/inbox
    API->>DB: assigned + available + team-open
    API-->>T: sheets with their bundles
    T->>T: merge into IndexedDB (server wins where the device has no opinion)

    Note over T,Op: 🔌 network gone
    Op->>T: claim · scan NFC · fill · photograph · complete
    T->>T: queue the submission

    Note over T,API: 🔌 network back
    T->>API: POST /api/log-sheets/batch (clientActionId)
    API->>DB: accept, or refuse with a reason
    API-->>T: SUBMITTED / DUPLICATE / EXPIRED / …
    T->>T: mark synced, clear local-edit markers

    Note over DB,Op: later, in the panel
    Op->>DB: supervisor reads the round and approves it
    Note over DB: SUBMITTED → APPROVED
    T->>API: GET /api/log-sheets/inbox (next pass)
    API-->>T: the sheet is not in the inbox; its bundle reports APPROVED
    T->>T: treat as delivered — identical to SUBMITTED
```

The step that carries the most design is the merge. Per entry, the device keeps what **somebody
edited on it** and takes the server's for everything else — and "edited here" is recorded when
the edit happens (`locallyEditedAt`), because after any sync the device is holding the server's
own values and no question about the data can tell the two apart. Two earlier answers to that
question each lost real readings.

Details: [`docs/log-sheets.md`](log-sheets.md) §"Who wins when two people have touched the same
sheet", and gotchas #87, #88 and #90 in [AGENTS.md](../AGENTS.md).

**The approval step crosses the boundary as a status and nothing else.** The tablet needs no new
call and no new field: `APPROVED` is a completed round, and `isCompletedServerStatus` is the one
place that says so. The risk is the shape of the client code rather than the protocol — every
branch of `alignLocalWorkflowWithServer` ends in `return null` meaning "nothing to do", so an
*unhandled* status is not inert, it leaves a stale local draft alive and editable for a round the
server has closed. That is why the status is a shared vocabulary item on both sides (gotcha #103)
rather than something each side interprets for itself.

---

# 4. The four runtime principles

## 4.1 Synchronization

| Phase | What it does |
|---|---|
| **Bootstrap pull** | session context: permissions, settings, the user's units |
| **Inbox pull** | assigned / available / team-open sheets, each with its bundle |
| **Progress push** | partial values from rounds still being walked — only the entries edited since the last accepted report |
| **Outbound push** | queued submissions, attachments and NFC fault reports |

The progress push is a **separate queue from the submissions**, deliberately: a submit delivers
work the operator has finished and must never be lost, while a progress report is best-effort by
nature. Neither may fail the other, and nothing in the progress path writes the fields the submit
path owns. See [log-sheets.md §3.5](log-sheets.md).

Runs on a 30-second timer **and** on the browser's `online` event. The server is authoritative
for everything the device has not edited.

## 4.2 Offline mode

Works with no network: the UI (from the service worker cache), all data (from IndexedDB),
filling, saving, NFC, camera and audio, and completing a sheet — which queues rather than sends.

Needs the network: logging in, claiming or being assigned a sheet, and delivering work.

## 4.3 Consistency and conflicts

- The server decides. A refused submit comes back with a reason the device can act on.
- Merging is **per entry, never per field** — two people editing different fields of the same
  asset is last-writer-wins, knowingly.
- `completedAt` is the **device's** completion time, not the server's receipt time. A round
  finished at 02:10 underground and delivered at 06:00 is a 02:10 round.
- `clientActionId` makes every submit idempotent, so a retry after a timeout cannot double-write.
- A stale device may not blank an answer it never saw (`wouldBlankUnseenAnswer`).

## 4.4 Access

Five system roles — ADMIN, HIGH_USER, SUPERVISOR, SENIOR_OPERATOR, OPERATOR — but **no rule keys
off a role's name.** Access is a set of permission rows, plus thirteen `CAP:*` capabilities for the
rules that are not about an endpoint. On top of that, two scope axes decide *which rows* a
permission reaches.

Details: [`docs/security.md`](security.md), [`docs/hierarchy.md`](hierarchy.md).

---

# 5. Timing, and why things are not instant

Both log sheet generation and expiry run on a **60-second `fixedDelay`** timer. A sheet due at
10:30 is therefore noticed somewhere in the following minute — about 30 seconds later on average.
That lag is the polling interval, not a defect, and `fixedDelay` measures from the *end* of the
previous run so the phase drifts slightly rather than staying aligned to the clock.

Both intervals are configurable (`APP_SCHEDULER_LOG_SHEET_GEN_MS`,
`APP_SCHEDULER_LOG_SHEET_EXPIRY_MS`). Lowering them costs one indexed query per tick and shortens
the lag proportionally.

Details: [`docs/jobs.md`](jobs.md).

## Two clocks, and which one decides (V28)

The server's clock decides every deadline; the tablet's clock is the only witness to *when* offline
work was done. The tablet bridges them by measuring `server − device` on every answer that carries
`serverTime` (sign-in, bootstrap, the inbox) and deciding every deadline — and stamping every
completion — on the server's clock as it measured it, never earlier than the server time it last saw.
The server then refuses a `completedAt` more than five minutes in its own future (it stores the
receipt time and keeps the claim). Times only the device compares with each other — retention ages,
edit markers, the entry timestamps the server echoes back as a concurrency base — stay on the device
clock, because mixing the two would compare one clock with another. Details: [log-sheets.md
§6](log-sheets.md#the-deadline-is-judged-on-when-the-work-was-done-not-when-it-arrived) and the PWA's
`docs/sync.md`.

---

# 6. Identity across the boundary

Three identifiers travel between the tablet and the server, and they answer different questions.

| Identifier | Made by | Lives | Answers |
|---|---|---|---|
| `serverId` | server | `log_sheets.id` | which sheet is this, to everybody |
| `localId` | device (UUID) | IndexedDB only | which local row is this, before and independently of any server id |
| `clientActionId` | device (UUID) | both — unique in the DB | is this submission one I have already applied |

`localId` does three jobs on the device and one across the wire.

1. **It is the sheet's primary key in IndexedDB.** Every read and write goes through it —
   `getLogSheet(localId)`, `updateLogSheet(localId, …)`.
2. **It is the route parameter** the fill page opens a sheet by. Archived snapshots — a
   previous operator's submitted copy, kept on a shared tablet — are given a synthetic id in
   the same namespace (`archive:{serverId}:{userId}`), so one route opens both a live sheet
   and a read-only snapshot without a second screen.
3. **It is stable across the row's life.** A sheet reset to draft, reopened or reassigned keeps
   the same `localId`; it is `clientActionId` that is regenerated, because that one identifies
   a *submission* rather than a row.
4. **It is the correlation key in a batch submit.** The device sends it with each sheet and the
   server echoes it back in every `LogSheetSubmitResult`, so the client matches each outcome to
   the row that produced it — `new Map(pending.map(l => [l.localId, l]))` — instead of relying
   on the response preserving request order.

The server does not store it for log sheets: it is a round-trip token and nothing more. (It
*is* stored as `nfc_fault_reports.local_id` and as `form_submissions.local_id`, which is the
opposite case — those rows can originate on the device, so the id is worth keeping. A form's
`local_id` is unique per reporter.)

`clientActionId` is the idempotency key and is `UNIQUE` in the database, which is what makes a
retried batch safe rather than merely unlikely to be replayed.

**A fourth crosses one way: a reference list's `code`** (roadmap §31 Phase 2). A lookup field names
its list by code; the round's bundle declares the codes it needs (`requiredLookups`); the device
fetches each by code (`GET /api/lookups/{code}/items`) and keys its copy by it; and an answer stores
an **item's** code beside the label it read then. Both codes are fixed once created, so a record and
a device copy keep meaning the same thing. The device never needs an item's database id to answer a
question — it keeps it only as its store key.

---

# 7. Where to look for a matter

Find the matter, open the first column of names on its row, and follow it to the right: the page or endpoint takes the
request, the rule decides, the table keeps it, the test shows it working. Class names are unique in the source tree, so
any of them opens directly in the IDE. `CodeMapTest` fails the build when a name here no longer exists.

## Rounds (log sheets)

| Matter | Page or endpoint | The rule | Tables | Test to open first |
|---|---|---|---|---|
| Life of a round: assign, claim, submit, approve, reopen, expire | `LogSheetWebController`, `LogSheetController` | `LogSheetService`, `LogSheetAssignmentService`; expiry in `LogSheetScheduler` | `log_sheets`, `log_sheet_action_log` | `LogSheetServiceTest`, `LogSheetApprovalIntegrationTest` |
| Raising a round from a template, on schedule or by hand | `LogSheetTemplateWebController`, `log-sheet-template-form.html` | `LogSheetTemplateService`, `LogSheetGenerationService`, `TemplateParameterPlan` | `log_sheet_templates` | `LogSheetGenerationServiceTest` |
| A round made by hand for chosen assets | `custom-log-sheet.js` | `CustomLogSheetService` | `log_sheets` | `CustomLogSheetIntegrationTest` |
| Which fields a round asks, frozen when it was raised | — | `LogSheetFieldDefinitionsService`, `IssuedEntrySchema`, `AssetFieldResolver` | `log_sheets` snapshots | `AssetFieldResolverTest` |
| What a tablet receives with a round | `LogSheetController` | `LogSheetBundleService`, `AssetCardService` | — | `MobileBundleApiIntegrationTest` |
| What a tablet sends: progress and submission | `LogSheetController` | `LogSheetService`, `StorableAnswers`, `FormDataValidationSupport` | `log_sheet_entries`, `log_sheet_entry_revisions` | `LogSheetProgressSyncIntegrationTest`, `SubmitBatchIsolationIntegrationTest` |
| Filling a round in the panel | `log-sheet-fill.html`, `fill-field-input.html`, `log-sheet-fill.js` | `LogSheetService`, `LogSheetWebCompletionAccess` | `log_sheet_entries` | `WebFillEntryDialogIntegrationTest` |
| The round's own questions | `log-sheet-questions.html`, `sheet-form.html` | `LogSheetFieldService`, `RoundAnswerWriter` | `log_sheet_fields`, `log_sheet_revisions` | `LogSheetSheetFieldIntegrationTest` |
| Work that arrived too late or for somebody else's round | `log-sheet-void-submission.html` | `KeptSubmissionPlanner`, `LogSheetVoidAcceptanceService` | `log_sheet_void_submissions` | `AcceptKeptSubmissionIntegrationTest` |
| Choosing, correcting or rejecting one reading | `log-sheet-entry-readings.html` | `ReadingDecisionService`, `EntryReadingWriter` | `log_sheet_reading_decisions` | `ReadingDecisionIntegrationTest` |
| Why a round was not done | `log-sheet-excuses.html`, `LogSheetExcuseApiController` | `RoundExcuses`, `ExcuseEvents` | `log_sheet_excuses`, `log_sheet_excuse_events` | `RoundExcuseIntegrationTest` |

## Fields and answers

| Matter | Page or endpoint | The rule | Tables | Test to open first |
|---|---|---|---|---|
| Defining a field: class, form, template and round share the blocks | `AssetClassWebController`, `FormWebController`, `field-validation-blocks.html`, `field-editor.js` | `FieldRules` after `FieldValidationSupport` | `field_definitions`, `form_fields`, `log_sheet_fields` | `FieldValidationSupportTest` |
| Bands, severity and a band that holds in one state | — | `FieldValidationSupport`, `FieldGateOperators`, `EntrySeverityEvaluator` | `log_sheet_entries` | `FieldStateConditionTest`, `FieldRuleVectorsTest` |
| **A field that waits for another answer** | `field-dependencies.js` | `FieldDependency` (the condition), `FieldDependencies` (who is asked), `StorableAnswers` (drops the rest) | inside `validation` | `FieldDependenciesTest`, `DependentFieldIntegrationTest` |
| Calculated fields | `CalculatedFieldGuard` | `CalculationSpec`, `CalculationArithmetic`, `CalculatedValues` | inside `validation` | `CalculatedFieldIntegrationTest` |
| One asset's own parameters and bands | `asset-entry-parameters.html` | `AssetFieldOverrideService` | `asset_entries` | `PerAssetFieldOverrideIntegrationTest` |
| Reference lists (personnel, codes) | `LookupListWebController`, `LookupDeviceController` | `LookupListService`, `LookupAnswerService`, `LookupGrantService` | `lookup_lists`, `lookup_items` | `LookupFieldIntegrationTest` |
| Photos, video, voice and signatures | `AttachmentController`, `attachments.js` | `AttachmentService`, `SignatureValues`; bytes in `BlobStore` | `attachments` | `AttachmentApiIntegrationTest`, `SignatureFieldIntegrationTest` |

## Forms

| Matter | Page or endpoint | The rule | Tables | Test to open first |
|---|---|---|---|---|
| Defining a form and who may file it | `FormWebController`, `forms.html` | `FormDefinitionService`, `FormFieldService`, `FormSchemaService` | `form_definitions`, `form_schema_versions` | `FormSchemaPublishTest` |
| Draft, final submission, approve, void, reopen | `FormSubmissionWebController`, `FormApiController` | `FormSubmissionService`, `FormAccessService` | `form_submissions`, `form_submission_revisions` | `FormSubmissionIntegrationTest`, `FormReviewIntegrationTest` |
| Looking an approved filing up and its stages | `FormVerificationApiController` | `FormVerificationService` | `form_verification_checks`, `form_verification_uses` | `FormVerificationIntegrationTest` |
| The equipment's card under a form field | `FormApiController`, `FormWebController`, `asset-field.js` | `FormAssetCardService` | — | `FormAssetCardIntegrationTest` |
| A field that names a unit, and the follow-up unit | `form-review-settings.html` | `UnitValues`, `UnitAnswerService`, `FormAccessService` | `form_submissions.follow_up_unit_id` | `UnitFieldIntegrationTest` |
| Equipment nobody recognised | `AwaitingAssetWebController`, `awaiting-assets.html` | `AwaitingAssets`, `AssetIdentificationService` | `form_submissions.awaiting_asset` | `NeedDestinationIntegrationTest` |
| What a tablet pulls of forms | `FormApiController` | `FormCatalogService`, `FormHistoryService` | `form_history_counters` | `FormHistoryFeedIntegrationTest` |

## Alarms, needs and other systems

| Matter | Page or endpoint | The rule | Tables | Test to open first |
|---|---|---|---|---|
| Alarm rules and which one governs a parameter | `AlarmRuleWebController` | `AlarmGovernance`, `AlarmRuleService` | `alarm_rules` | `AlarmGovernanceTest` |
| Raising, clearing and closing an alarm | `AlarmWebController` | `AlarmEvaluationService`, `AlarmLifecycle` | `alarms`, `alarm_events` | `AlarmIntegrationTest` |
| Sending alarms out | `AlarmWebhookWebController` | `AlarmWebhookOutbox`, `AlarmWebhookDispatcher` | `alarm_webhook_deliveries` | `AlarmWebhookIntegrationTest` |
| Maintenance needs and an asset's condition | `MaintenanceNeedWebController`, `AssetConditionWebController` | `MaintenanceNeedService`, `AssetConditionService` | `asset_maintenance_needs`, `asset_conditions` | `MaintenanceNeedIntegrationTest` |
| Whose work a need is, and its picture | `MaintenanceNeedWebController` | `NeedDestination`, `MaintenanceNeedMapping`, `NeedPhotoService` | `maintenance_need_units` | `NeedDestinationIntegrationTest` |
| **A button that asks another system: defining it** | `OutboundWebController`, `outbound-action-form.html`, `outbound-form.js` | `OutboundActionService`, `OutboundActionDefinition`, `OutboundCatalogue` | `outbound_actions`, `outbound_action_roles`, `outbound_targets` | `OutboundActionIntegrationTest` |
| **Who sees a button, where, and one press** | `RecordActionWebController`, `RecordActionApiController`, `record-actions.html` | `OutboundActionService` (which are shown), `OutboundRequestService` (the press) | `outbound_requests` | `RecordActionIntegrationTest` |
| What a button knows about its record | — | `ActionSubject` and its one class per kind of record: `FormSubmissionSubject`, `LogSheetSubject`, `LogSheetAssetSubject`, `AssetSubject`, `MaintenanceNeedSubject` | — | `RecordActionIntegrationTest` |
| The body sent, the delivery, the answer read, a system that moved | `outbound-requests.html` | `OutboundBodies`, `OutboundDelivery`, `OutboundRequestStatusService`, `OutboundTargetService` | `outbound_requests` | `OutboundDefinitionTest` |
| Other systems reading from here | `IntegrationLogSheetController`, `IntegrationFormSubmissionController` | `IntegrationLogSheetService`, `IntegrationFormSubmissionService`, `IntegrationKeyScope` | `api_keys` | `IntegrationApiIntegrationTest` |

## Assets, access, tablets, reports

| Matter | Page or endpoint | The rule | Tables | Test to open first |
|---|---|---|---|---|
| Location → asset, moving and importing | `AssetEntryWebController`, `BatchImportWebController` | `AssetHierarchyService`, `ExcelImportService` | `locations` … `asset_entries` | `AssetHierarchyServiceTest` |
| Which records a person may see | — | `OperationalUnitScopeService`, `LogSheetAccessService`, `AssetAccessService`, `FormAccessService` | `unit_operators`, `unit_supervisors` | `UnitHierarchyScopeIntegrationTest` |
| Roles and what each may do | `RoleWebController` | `@PreAuthorize` on every handler; the rows in the migrations; `Capabilities` | `permissions`, `role_permissions` | `EveryHandlerIsAuthorisedTest`, `NoRoleCodeAuthorizationTest` |
| Signing in: password, LDAP, picture, one-time code | `AuthApiController`, `LoginController` | `AppAuthenticationProvider`, `CaptchaGate`, `OtpSignIn` | `users`, `api_sessions`, `otp_settings` | `SignInPerDoorIntegrationTest` |
| Tablets: enrolment, revoking, wiping, silence | `DeviceWebController`, `TabletWebController` | `DeviceEnrollmentService`, `SilentTabletService` | `devices` | `DeviceEnrollmentIntegrationTest`, `DeviceWipeIntegrationTest` |
| An app too old for a record | — | `ClientFeatures` | — | `ClientFeaturesTest` |
| Settings of the panel | `SettingsWebController` | `AppSettingsService` | `app_settings` | `SettingsSwitchesIntegrationTest` |
| Reports and the dashboard | `ReportWebController`, `DashboardController` | `ManagementReportService`, `AssetReportService`, `DashboardService` | — | `ReportPageRenderIntegrationTest` |
| SQL reports | `ReportBuilderWebController` | `ReportViewFactory`, `ReportRunner` | `custom_reports` | `CustomReportIntegrationTest` |
| Printing | `PrintWebController` | `PrintService`, `WordFiller` | `print_formats` | `PrintFormatIntegrationTest` |
| Excel of a list | `ListExportSupport` | `OperationalListExportService` | — | `ListExportIntegrationTest` |
| The words of a refusal | — | `ErrorTranslator`, `FaMessages` | — | `EveryRefusalIsInPersianTest` |
| Schedulers and their threads | — | `AsyncConfig`, [jobs.md](jobs.md) | — | `ScheduledLongJobsOffSchedulerThreadTest` |

The tablet's half of every row is in the PWA's `docs/architecture.md`, «Where to look for a matter».

# 8. The Java packages

Production code starts at `src/main/java/com/hnp/backendofflinefirst`. The table names representative classes and the decision each package owns. §7 goes the other way, from a matter to its classes.

| Package | Contents and responsibility |
|---|---|
| root | `BackendOfflineFirstApplication` starts Spring, component discovery and application configuration. |
| `controller` | Mobile JWT API. `LogSheetController` serves the round workflow, `FormApiController` serves field forms and history, `LookupDeviceController` serves authorized lookup pages. Bind DTOs and delegate scope checks. |
| `controller.advice` | `ApiExceptionHandler` translates mobile failures into the API response contract. |
| `controller.integration` | `IntegrationLogSheetController` exposes the scoped read-only integration contract through its own filter chain and English exception handler. |
| `web` | Session-backed panel routes. `LogSheetWebController` renders entries and editor fragments, `FormSubmissionWebController` handles filing and review. `FieldRules` is what the four field editors share after `FieldValidationSupport.build`: calculation, dependency and the guard of a field others read. Templates and same-origin JS live under `src/main/resources`. |
| `web.advice`, `web.support` | Shared navigation/model and panel error rendering (`FormNavAdvice`, `WebExceptionHandler`), plus MVC infrastructure: `ListStateRedirectInterceptor`, and `PasswordChangeRequiredInterceptor`, which keeps a session flagged at sign-in on `/account/password` (issue R-12). Infrastructure objects stay outside business argument logging. |
| `security` (client address) | `ClientAddressResolver` is the one reader of `X-Forwarded-For`, believed only from `app.security.trusted-proxies` (issue B-08). Sessions, enrolment, integration-key usage, the login throttle and the request log all take the address from it. |
| `repository` (list queries) | `FormSubmissionListQuery`, like `ScopeTemplateAssetQuery`, builds its statement from the filters actually given and returns a projection (issue R-20). |
| `service` | Transactional application behavior. `LogSheetGenerationService` and `CustomLogSheetService` issue rounds. `LogSheetFieldDefinitionsService` resolves issued fields. `FormAccessService` gates filing and review. `LogSheetScheduler` drives generation and expiry here. |
| `service.alarm` | `AlarmEvaluationProcessor` consumes queued work. `AlarmEvaluationService` evaluates readings, `AlarmLifecycle` records transitions, `AlarmWebhookDispatcher` delivers queued notifications. |
| `excuse`, `web.excuse` | Why a round was not done or was finished in part (V79). A module of its own: `RoundExcuses` holds the life of one excuse, `ExcuseEvents` those of whole units, `ExcuseReader` the lists and the report. The lifecycle services tell it what happened to a round (`completed`, `overtaken`); it never changes a round's status or readings. |
| `service` (kept submissions) | `LogSheetVoidAcceptanceService` makes a kept submission the main one (V79). `KeptSubmissionPlanner` works out the difference, for the page and again for the write, so what is stored is what was shown. |
| `service` (reading decisions) | `ReadingDecisionService` changes which reading of one asset stands (V87). `EntryReadingWriter` is the one way a recorded reading is put on a row, used by the acceptance above too; `ReadingDecisionLog` writes the decision, `EntryReadingsViewService` draws the page and the marks, `RejectedReadings` answers «rejected?» for the bundle, print and the integration API. |
| `service` (silent tablets) | `SilentTabletService` says which tablets are out of touch with work waiting on them, and keeps the mark that sets one aside (V80). `SilentTabletQuery` is the one statement behind the list, its file and the dashboard count; nothing is scheduled and nothing about silence is stored. |
| `deviceclock` | Work recorded while a tablet's clock was wrong (V81). `ClockEvidence` decides what was wrong, `DeviceClockReports` records and lists it. The round and form services tell it; it changes no time and refuses nothing. |
| `otp` | The one-time code after the password (V82). `OtpSignIn` holds the awaited codes in memory, `OtpSender` posts the message, `OtpSettingsService` keeps the one row. `security.PanelSignInCode` is the panel's step and `AuthApiController` the tablet's. |
| `captcha` | The picture of digits at a sign-in (V86). `CaptchaGate` is the only class used from outside; `CaptchaStore` holds the waiting pictures in memory, `CaptchaPainter` draws them without a font, `CaptchaSettings` says where they are asked. `security.PanelLoginCaptcha` is the panel's step. `domain.SignInChannel` and `SignInScope` say panel, tablet, both or neither, for this and for `otp`. |
| `repository` (asset search) | `AssetSearchTerm` is the only way a typed term becomes an asset search pattern; the statements compare it with `asset_entries.search_text` (V80). |
| `service.outbound` | Buttons that ask another system (V71, on every kind of record since V89). `OutboundActionService` defines them and says which one is shown to whom; `OutboundRequestService` takes a press; `ActionSubject` is the seam: one implementation per kind of record says who may reach it, whether it is ready and what it can send. `OutboundBodies` builds the body from `OutboundFacts` and the closed `OutboundCatalogue`, `OutboundDelivery` delivers the outbox on its own thread and reads the answer, `OutboundSecretCipher` seals credentials, `OutboundRequestStatusService` takes a target's later report. |
| `service.importjob` | `ImportJobRunner`, `ImportFileStorageService` and `ImportJobWatchdog` manage asynchronous imports, input files and abandoned jobs. |
| `printing`, `web.printing` | Print formats (V78). `PrintDocumentAssembler` reads the frozen record, `WordTemplateInspector` checks an upload, `WordFiller` fills it, `PrintService` opens the record through its own access service first. |
| `reporting`, `web.reporting` | SQL reports (V78). `ReportViewFactory` writes the views, `ReportSchemaService` applies them, `ReportRunner` is the only way to run a statement, `ReportReadService` serves readers, `ReportBuilderService` authors. |
| `domain` | Workflow enums and reusable calculations. `AssetFieldResolver`, `TemplateParameterPlan` and `IssuedEntrySchema` resolve, select and freeze definitions. `StorableAnswers` is the one door every written answer passes: it drops what nobody was asked (`FieldDependencies`), then stamps calculated values. Keep these calculations independent of HTTP. |
| `entity`, `repository` | JPA persistence types such as `LogSheetEntry` and Spring Data queries such as `LogSheetEntryRepository`. Put joins, pagination and atomic update predicates close to the data. Flyway under `resources/db/migration` owns DDL. |
| `dto`, `dto.device`, `dto.integration` | Transfer models for mobile, panel and reports, device enrolment messages (`DeviceDtos`), and the separately versioned external surface (`IntegrationLogSheetDetail`, `IntegrationPage`). |
| `mapper` | `LogSheetEntryMapper` and `NfcFaultReportMapper` map stored records to wire representations. |
| `security`, `config` | Credentials, principal, capabilities and authentication in `security`; filter-chain wiring, the NUL guard of request bodies, async executors and startup recovery in `config`. Endpoint authority and service object scope must both hold. |
| `aspect`, `audit`, `logging` | `LoggingAspect` and `RepositoryAuditAspect` intercept calls. `AuditEntitySupport` defines auditable data. `AuditTrailLogger`, `BusinessEventLogger` and request MDC separate row history from operational events. |
| `ui`, `util` | `FaMessages`, `ErrorTranslator` and list helpers adapt domain outcomes for Persian clients. `DateUtils`, `ExcelUtils` and view helpers handle time, exports and presentation. |

**Trace a selected parameter.** Template editing reaches `LogSheetTemplateService`. Preview and issuance resolve class and equipment selections through `TemplateParameterPlan`. A generated sheet owns its versioned entry dictionary. Web fill, the mobile bundle and server submission resolve that sheet's fields. When investigating a disputed historical value, inspect the issued field, entry answer and revision before consulting present-day master data. See [log sheets](log-sheets.md), [schema](schema.md) and [administrator SQL](query.md).

### Package boundaries

`PackageBoundariesTest` reads the compiled classes and fails the build when one of these stops being true (issue A-04):

| Rule | Why |
|---|---|
| Nothing outside `printing` and `reporting` uses them, apart from their own pages `web.printing` and `web.reporting` | Both can be switched off or taken out without touching a round |
| The repositories of `printing`, `reporting` and `excuse` are used by that module alone | A table has one owner, and its rules cannot be walked around |
| `domain`, `entity` and `repository` do not use `service`, `web` or `controller`; `service` does not use `web` or `controller` | A rule can be tested without a page, and a page can change without a rule |
| `dto.integration` uses nothing of the rest | What other systems read must not change because a column did |
| A handler in `web` or `controller` writes through a service | Locks, scope and the audit trail are there |
| Nothing is decided from the sentence of an exception | Rewording a message must not change what a tablet is told |

Each exception is named in the test with its reason, and one that is no longer needed fails it, so the lists only get
shorter. A failure is answered by moving the new code, not by adding a line to a list. A new module gets a package of
its own like `excuse`, and its line in this test.

`deviceclock`, `otp` and `captcha` follow the same rules: their stores and repositories are used inside the module only.

**A rule the tablet applies too has one set of cases.** `field-rule-vectors.json` (numbers, severity and state gates,
entry limits, date windows, file ids, which fields are asked), `calculation-vectors.json` and `persian-search-cases.json` are run by both
repositories, and a test here fails when the two copies differ (issue A-05). Change the cases in both, then the code.

### Choosing the owner of a change

| Change | Follow these production classes | First regression to write |
|---|---|---|
| Changing where an asset belongs | `AssetHierarchyService` → hierarchy repositories → template scope resolution | Move an asset and check its old/new scope, descendants and explicit assignments. |
| Selecting and issuing parameters | `LogSheetTemplateService` → `LogSheetGenerationService` → `LogSheetBundleService` → `LogSheetService` | Issue two different sheets for the same asset, edit the template and fill both original snapshots. |
| Form definition, submission or review | `FormFieldService` → `FormSchemaService` → `FormCatalogService`; writes pass through `FormAccessService`, `FormSubmissionService` and its revision/action services. | Exercise an authorized filing, a denied unit, and a retry after the first commit. |
| Attachment or lookup | `AttachmentService` validates owner and field; `LookupGrantService` calculates permitted list membership. | Verify the granted field and an otherwise identical field on a different sheet or filing. |
| Numeric history and alarm state | `AssetParameterReportService` and `LogSheetEntryRepository` read the history; `AlarmEvaluationService` and `AlarmLifecycle` own alarm state and evidence. | Compare stored answers and times against the chart, including zero, a correction and a void. |

Use service unit tests for pure rules and PostgreSQL integration tests for locking, grants, migrations and JSONB queries. Verify rendered panel changes under the deployment CSP with local assets. See [performance measurements](performance.md) for reproducible timings.

### Mobile delivery boundaries

Form access and active field lookup stay in `FormAccessService` and `FormFieldService`. The directory endpoint reads current access, field settings and directory revision within one repeatable-read transaction. On the tablet, a pull captures its site, user and session before issuing requests and verifies them inside each cache write transaction. Editor recovery is private local state. Formal saves feed the existing delivery queues. The device wipe inventory reports counts across both kinds of work.

### Round media and accepted reading history

The attachment service owns field-capacity decisions and reference checks. Its sweep rechecks displaced files before deleting expired, unreferenced evidence. PostgreSQL maintains the accepted completion time on entries within the lifecycle transaction. Bundles and rate comparisons use the same time projection with different history windows. The tablet owns transport deadlines, batch splits and unacknowledged work. [Sweep operations](jobs.md) · [History queries](performance.md)

# 9. Where to read next

| Question | File |
|---|---|
| Every table, column and index, with the reasoning | [schema.md](schema.md) |
| Location → asset, and who can see what | [hierarchy.md](hierarchy.md) |
| Roles, permissions, the enforcement layers | [security.md](security.md) |
| The log sheet lifecycle and its endpoints | [log-sheets.md](log-sheets.md) |
| Ad-hoc forms: units, draft/final, review, panel fill | [security.md](security.md), [schema.md](schema.md) (V29–V32) |
| Schedulers, runners, async pools | [jobs.md](jobs.md) |
| Every report and the formula behind each number | [reports.md](reports.md) |
| Printing a form or a round, Word templates | [printing.md](printing.md) |
| Reports written in SQL, the views under them | [sql-reports.md](sql-reports.md) |
| Running native services, certificates | [deployment.md](deployment.md) |
| Docker deployment and recovery | [Container runbook](../deploy/README.md), [backup and restore](backup.md) |
| A form's rules, filing, stages | [forms.md](forms.md) |
| Alarms and their webhooks | [alarms.md](alarms.md) |
| Buttons and what the other system receives | [outbound-requests.md](outbound-requests.md) |
| Designs that are deliberately not built | [roadmap.md](roadmap.md) |
| Traps found by debugging | [AGENTS.md](../AGENTS.md) |
