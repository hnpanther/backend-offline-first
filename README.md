# Backend Offline-First

Copyright (C) 2026 hadi_hnp

A **Spring Boot** backend for an industrial **round/log-sheet inspection** management system, built with an **offline-first** architecture. It coordinates between a web admin panel (Thymeleaf) and an offline-capable operator mobile app that periodically syncs data with the server.

---

## Documentation map

This README is the tour. When you need the detail, these are the references — each is kept
current with the code, and a change to behaviour is expected to update the matching file in
the same commit.

| Document | What it answers |
|---|---|
| [README.md](README.md) | Feature overview, installation and operator workflows. |
| [docs/query.md](docs/query.md) | Tested PostgreSQL administrator queries, CSV exports, attribution and transactional bulk maintenance — and §14, twenty reports the panel does not have, sharing one set of filters. |
| [docs/forms.md](docs/forms.md) | Published form versions, filing units, offline recovery and edit conflicts; plant-wide asset search and the maintenance needs a form raises; the approval policy and looking an approved filing up by number (V74), and the stages recorded after a lookup (V75). |
| [docs/roadmap.md](docs/roadmap.md) | Design proposals, implementation status and acceptance criteria. |
| [docs/issue.md](docs/issue.md) | Investigation findings and remediation status. |
| [docs/integration-api.md](docs/integration-api.md) | External read-only API contract, authentication and response examples — and its one write, a request's later status (§18). |
| [docs/sign-in-code.md](docs/sign-in-code.md) | The one-time code after the password (V82): switching it on, its limits, the tablet's calls and **the contract of the service that receives the message** |
| [docs/outbound-requests.md](docs/outbound-requests.md) | The guide for a system that **receives** a request from a need, a form filing, a round, an asset of a round or an asset («ارتباط با سامانه‌های دیگر», V71, V89): the three bodies (standard, mapped, both — V72), the headers and signature, what an answer does, reporting a later status. |
| [docs/alarms.md](docs/alarms.md) | Alarm evaluation, response lifecycle and webhook delivery. |
| [src/test/resources/ldap-tls/README.md](src/test/resources/ldap-tls/README.md) | LDAP TLS test certificates and fixture maintenance. |
| **[docs/architecture.md](docs/architecture.md)** | **The map, and the place to start.** The four tiers and what each is for, a diagram of the whole system, how a round flows from generation to submission, the four runtime principles, and the three identifiers that cross the tablet/server boundary. |
| **[docs/schema.md](docs/schema.md)** | Every table, column, index and constraint, with the reasoning. Describes the schema **as it is now** rather than as a replay of migrations. |
| **[docs/hierarchy.md](docs/hierarchy.md)** | Location → Plant System → Main Function → Sub Function → Asset, how access scope is derived from it, and **what must happen when you move something**. |
| **[docs/security.md](docs/security.md)** | The five system roles and exactly what each may do, how endpoint / scope / object checks combine, and the access rules that depend on a role's **code** rather than its permissions. |
| **[docs/log-sheets.md](docs/log-sheets.md)** | The core business object: how a sheet is created, its seven states, every transition, every endpoint, and the asset-status request workflow. |
| **[docs/jobs.md](docs/jobs.md)** | Every scheduler, startup runner and async pool — what it does, where it lives, how it is configured, and how it fails. |
| [docs/deployment.md](docs/deployment.md) | Native JAR deployment, PostgreSQL, TLS, upgrades and service troubleshooting on Linux and Windows. |
| [docs/printing.md](docs/printing.md) | Print formats of forms and log sheets (V78): the standard page, Word templates and their markers, versions, who may print, limits. |
| [docs/sql-reports.md](docs/sql-reports.md) | Reports an administrator writes in SQL (V78): turning them on, the views they read, how the unit limit is enforced, filters, publishing. |
| [docs/aws-s3-client.md](docs/aws-s3-client.md) | Using the AWS CLI against the plant's own S3 store: the endpoint, `domain/s3/bucket` instead of `bucket.domain`, profiles, the nginx rule and what each error means. |
| [docs/backup.md](docs/backup.md) | Operator procedures for scheduled backups, off-host copies, paired restores and recovery drills across native and Docker installations. |
| **[deploy/README.md](deploy/README.md)** | The container artefacts themselves — the image, the two compose stacks, what `initdb/` is and what must never go in it, and which variables compose reads about itself rather than passing into the container. |
| **[docs/performance.md](docs/performance.md)** | Measured numbers for every list page and the mobile API, how to reproduce them, the N+1s that were fixed, and the one deliberately left — with what would make it urgent and how to fix it. |
| **[docs/reports.md](docs/reports.md)** | The eight report pages, **the landing dashboard** (§0) and the asset condition dashboard (§9), with the exact formula behind every number. |
| **[AGENTS.md](AGENTS.md)** | Conventions, and a numbered list of traps found the hard way. Read before changing anything. |
| **[CLAUDE.md](CLAUDE.md)** | Entry point for AI agents working in this repository. |

The PWA has the same arrangement — see its `README.md`, `AGENTS.md` and `docs/`.

---

## Table of Contents

- [Documentation map](#documentation-map)
- [Overview](#overview)
- [Key Features](#key-features)
- [Tech Stack](#tech-stack)
- [Architecture](#architecture)
- [Data Model & Database](#data-model--database)
  - [Asset Placement Hierarchy](#asset-placement-hierarchy)
  - [Flyway notes](#flyway-notes)
- [Authentication & Authorization (RBAC)](#authentication--authorization-rbac)
  - [Adding a new endpoint (required)](#adding-a-new-endpoint-required--do-not-skip)
  - [Login-attempt throttle](#login-attempt-throttle)
  - [Default system roles (5)](#default-system-roles-5)
  - [Permission categories at a glance](#permission-categories-at-a-glance)
  - [Extra service-layer rules](#extra-service-layer-rules-beyond-endpoint-permissions)
- [Active Directory (LDAP) authentication](#active-directory-ldap-authentication)
- [Log-Sheet Lifecycle](#log-sheet-lifecycle)
  - [Custom (template-less) log sheets](#custom-template-less-log-sheets)
  - [Replacing an asset on a sub-function](#replacing-an-asset-on-a-sub-function)
  - [Asset selection modes (dynamic vs frozen)](#asset-selection-modes-dynamic-vs-frozen)
  - [User-submitted date validation](#user-submitted-date-validation)
- [Project Structure](#project-structure)
- [Prerequisites](#prerequisites)
- [Getting Started](#getting-started)
  - [Database installation and the three restore situations](#the-three-situations-you-will-actually-be-in)
  - [Build the container image](#4-or-build-the-container-image)
- [Configuration (application.properties)](#configuration-applicationproperties)
- [Mobile API (Offline Sync)](#mobile-api-offline-sync)
  - [API Documentation (OpenAPI / Swagger — admin only)](#api-documentation-openapi--swagger--admin-only)
- [Integration API for third-party systems](#integration-api-for-third-party-systems)
  - [Issuing and revoking a key](#issuing-and-revoking-a-key)
  - [GET /integration/v1/log-sheets](#get-integrationv1log-sheets)
  - [GET /integration/v1/log-sheets/{id}](#get-integrationv1log-sheetsid)
  - [Tuning the page limits](#tuning-the-page-limits)
  - [What is deliberately not exposed](#what-is-deliberately-not-exposed)
- [Attachments (photo, voice note & video fields)](#attachments-photo-voice-note--video-fields)
  - [Orphan-file sweep](#orphan-file-sweep)
- [Groundwork for later features](#groundwork-for-later-features)
- [Web Admin Panel](#web-admin-panel)
  - [Favicon / app icon](#favicon--app-icon)
- [Reports](#reports)
- [Batch Excel Import (async)](#batch-excel-import-async)
- [Audit Trail & Logging](#audit-trail--logging)
- [Operations Monitoring (Actuator)](#operations-monitoring-actuator)
- [Testing](#testing)
- [Build & Deploy](#build--deploy)
- [How big a log sheet may get](#how-big-a-log-sheet-may-get)
- [Before production — the settings that must not stay as they ship](#before-production--the-settings-that-must-not-stay-as-they-ship)
- [Default User](#default-user)
- [License](#license)

---

## Overview

This project implements a periodic industrial inspection ("round") system where:

- **Operators** use a mobile app (likely NFC-based) in operational environments that may lack a stable internet connection, filling out inspection forms (Log Sheets).
- Data is stored **offline** and synced with the server in **batches** as soon as connectivity is available.
- **Supervisors and administrators** manage master data, organizational structure, log-sheet templates, ad-hoc field forms, roles/permissions, and reports through a **web panel** (Thymeleaf + Bootstrap).
- The server is the **authoritative source of truth** for log-sheet lifecycle state and for ad-hoc form filings, ensuring data conflicts are handled correctly in offline/multi-user scenarios.

---

## Key Features

- ✅ **Offline-first architecture** with idempotent keys (`local_id`, `client_action_id`) to prevent duplicate data on sync.
- ✅ **Air-gapped by construction** — the admin panel makes **zero external requests**. Every stylesheet, script, icon and font is served from this application: Bootstrap, Bootstrap Icons and Chart.js as webjars inside the jar, Vazirmatn as three `woff2` files under `static/fonts/`. There is no CDN, no font host and no analytics call, so the panel renders identically on a plant network with no route to the internet.
- ✅ **Alarms — a reading that needs a person** (`V17`, `V18`, `V65`; [docs/alarms.md](docs/alarms.md)).
  Breaches have always been in the exception report; an **alarm** is the ones somebody must act
  on. An administrator writes the rules at «قواعد آلارم و وب‌هوک»: **one default rule for every
  parameter** («an alarm after three dangers in a row») and **specific rules of one or many
  parameters** that override it — picked from a searchable list showing each parameter's class.
  A parameter is in at most one rule; a switched-off specific rule silences its parameters. One
  asset of a ruled parameter can use a different consecutive count — an exception on that same
  rule, not a second rule — and a live alarm keeps the count it was raised under. A rule whose
  trigger becomes stricter also reaches the alarms already open, on the first reading that breaches
  the new trigger ([docs/alarms.md](docs/alarms.md) §4). **A rule for
  one asset** (V65) on one or more of its parameters overrides the class and default rules on
  that asset only, and a per-asset switch decides whether the asset's other parameters still
  follow the class and default rules or raise nothing; the asset's page («قواعد آلارم این
  دارایی») shows which rule governs each of its parameters today. One
  live alarm per parameter per asset, kept true as rounds arrive — out of order, voided or
  restored — and cleared when readings return to normal. Supervisors see the counts on their
  dashboard the moment they log in, each a link to the queue filtered to what it counts, and
  acknowledge («دیدم») or close it with a reason at «آلارم‌ها». A submitted form line that names
  an asset and a class parameter is the next sample of that same alarm; the detail links to the
  form when that filing is the newest reading. An asset may be marked حیاتی، مهم or عادی
  («اهمیت تجهیز»); the badge is only a label beside the equipment and on the alarm. A number
  field, and the same box on an asset's own ranges or added parameter, may set «حد تغییر نسبت به قرائت قبلی»; a jump past the previous accepted reading is
  stored as danger so the existing rule sees it. Each value on the alarm says whether it left the warning band, the danger band, the rate limit, or both. **Optionally, webhooks**
  («وب‌هوک‌های آلارم», `V21`): an administrator registers any number of receivers in the panel,
  each with its own address, `X-API-Key`, generated signing secret (`X-Webhook-Signature`, an
  HMAC of the timestamp and body), events, phone-number switch and **choice of alarms** — every
  alarm, or only those of chosen rules — so every alarm can go to an SMS gateway while one
  sensitive parameter's alarm *also* goes to a second system. The JSON body names the asset, the
  reading, the units involved and their supervisors. Where receivers may point is bounded by an
  SSRF guard and, in production, `APP_ALARM_WEBHOOK_ALLOWED_HOSTS`; a receiver's response body is
  never kept. Webhooks are the only thing this server ever sends anywhere, and a round's delivery
  never waits for them. Since `V70` each asset in the body also carries the codes of its
  sub-function (and tag), main function, system and location when it has them; how many times a
  delivery is tried before it is left failed is a number in «تنظیمات» (empty = 10); and
  «ارسال‌های وب‌هوک» lists every delivery — sent, waiting, failed — filtered by state, receiver and
  alarm, with Excel, «ارسال دوباره» per row and «ارسال دوبارهٔ همهٔ ناموفق‌ها». Since `V84` another
  breach of an open alarm is sent too (`ALARM_REPEATED`, «تکرار تخطی»), and a unit may have several
  «سرپرست اصلی»: an alarm names all of them, and of the other supervisors only those on the shift of
  whoever completed the round ([docs/alarms.md](docs/alarms.md) «Which supervisors are named»).
  **From an alarm to a round** (`V70`): «صدور لاگ‌شیت برای این تجهیز» on an alarm opens the
  custom-sheet dialog on the log-sheet list with the alarm's asset chosen and the right unit
  selected; the supervisor may add equipment and saves it as usual. The alarm lists the rounds
  raised from it, and such a round says «ساخته‌شده از آلارم #id» — an ordinary round says nothing
  about alarms.
- ✅ **Hierarchical master data management** with nested trees at every placement level: Operational Unit → Location (tree) → Plant System (tree) → Main Function (tree) → Sub Function (tree) → Asset. Each node has exactly one **direct** parent; full ancestry is **denormalized** onto downstream rows and **cascaded** on save (including `AssetEntry.updatedAt` for mobile sync).
- ✅ **Dynamic asset classes** with configurable form fields (JSON-schema-like) — `AssetClass` + `FieldDefinition`.
- ✅ **A threshold that applies only in one state of the equipment** (no migration;
  [docs/log-sheets.md](docs/log-sheets.md), [docs/schema.md](docs/schema.md)). «جریان کمتر از ۴٫۵
  خطر است» is true of a running pump and meaningless for a stopped one, and no band can say that:
  a minimum of zero never fires (the interval is closed), and a real threshold alerts on every
  standby machine. A parameter may now carry a **شرط وضعیت** — «این آستانه‌ها فقط وقتی اعمال شوند
  که [وضعیت] [یکی از] [روشن] باشد» — set on the class's parameter editor **or on one asset**
  beside its bands, so one machine of a fleet can be gated without detaching it from its class.
  In a state the condition excludes the reading is **still recorded, synced, exported and
  trended**; only the judgement is withheld, so an operator never has to leave a box empty to
  avoid a false alert. The condition is shown beside the band — on the web fill page and on the
  tablet — because a band printed without its condition reads as the whole rule. Frozen into each
  sheet's snapshot like the bands it gates, so re-tuning it never re-judges history, and it feeds
  the existing alarm machinery unchanged (ISA-18.2's *suppressed by design*).
- ✅ **NFC-based asset lookup** (`GET /api/asset-entries/nfc/{nfcTagId}`).
- ✅ **One asset per sub-function** (DB unique index + create/update/import validation); inactive assets stay findable by NFC but are skipped in new log-sheet generation/preview.
- ✅ **Log-sheet templates** with manual or scheduled generation based on a recurrence interval (hourly/daily/weekly/monthly).
- ✅ **Custom (template-less) log sheets** — supervisors hand-pick active assets in a supervised unit (multi-class allowed); no template, no scheduler.
- ✅ **Ad-hoc field forms** (`V29`–`V32`; [docs/schema.md](docs/schema.md), [docs/security.md](docs/security.md)). Parent-filtered reference fields and fixed/recording-relative date windows: [docs/forms.md](docs/forms.md).
  An observation that is not a scheduled round. An administrator defines the form at «فرم‌های میدانی»
  (`/forms`) and names the operational units allowed to file it. The person filing picks that
  filing unit («واحد ثبت‌کننده») — the same idea as a round's responsible unit. The server stores
  it as `reporter_unit_id` and copies it onto `subject_unit_id`; there is no second unit picker.
  The field list freezes on the first save (the first draft, or a submit that creates the row).
  A filing is `DRAFT`, then `SUBMITTED`; a supervisor of that unit may approve, void, or reopen
  a submitted filing to draft, and the answers being replaced are kept in
  `form_submission_revisions`. The sidebar section «فرم‌های عملیاتی» is navigation only: each
  form opens `/form-submissions?formId=` with the form locked, and «همهٔ ارسال‌های فرم» (no
  `formId`) is `GET:/form-submissions/all`, granted by default to whoever may create users.
  Web fill uses the log-sheet lookup picker and signature stamp, and photo, audio and video go
  through `att-uploader` only after a draft exists. A file that arrives after submit is accepted
  only when that attachment id is already named in `form_data` for that field.
- ✅ **Frozen-list templates** (`asset_selection_mode = EXPLICIT`) — the scheduled counterpart of a custom log sheet: a hand-picked, multi-class asset set that stays **identical on every generation**; an asset leaves it only by being deactivated.
- ✅ **Automatic scheduler** that generates due log sheets and expires ones whose completion window has passed.
- ✅ **Work assignment model**: shared unit pool, claim/release by operators, assign/reassign by supervisors, supervisor takeover.
- ✅ **Unit-scoped RBAC** for supervisor/operator roles, restricting visibility and actions to their own operational units.
- ✅ **Live round progress.** A tablet reports what it has recorded as the operator walks the round, so a supervisor sees «N از M دارایی» on the log-sheet list, «کارتابل من» and the sheet's own page instead of waiting for the final submit — and a round handed to a second operator arrives with the first one's readings already in it. Best-effort and separate from the submission queue: nothing about it can delay or fail the delivery of finished work. See [docs/log-sheets.md](docs/log-sheets.md) §3.5.
- ✅ **Every parameter is visible, answered or not.** An asset's row on the log-sheet page lists all the parameters its class defines, in the class's own order, with «ثبت نشده» against the ones nobody recorded — so a partly-filled asset is distinguishable from one whose class simply has fewer parameters, and an untouched asset shows what the round asked for instead of a dash. A «همه پارامترها / فقط دارای مقدار» toggle narrows it to the readings; it is independent of the asset filter beside it.
- ✅ **Find the assets that are out of range, in one click.** The log-sheet page's asset filter has a fourth state beside «همه / دارای داده / بدون داده»: **«فقط خارج از بازه هشدار/خطر»**, with the count beside it, and each such asset carries a «هشدار» or «خطر» badge naming the parameters that breached. It reads the severity **stored on the entry** — judged at submit against the bands that sheet froze — so re-tuning a range afterwards cannot move a row into or out of it. The button appears only on a round that actually has a breach.
- ✅ **The band beside each reading on a filled sheet** (roadmap §50 step 1). An info mark next to
  the parameter's label opens a popover with the warning / danger range (or choice options, or a
  state gate) that reading was judged against — the sheet's **frozen** copy via `fieldsByAsset`,
  never today's definition. No mark when the field has no thresholds. When the mark exists and
  an earlier accepted sample of that parameter exists, the popover also says `قرائت قبلی`.
  Detail, revisions, read page and fill summary share `form-data-display`. A warning value is
  orange and a danger value is red, the same judgment as the sentence under it. The void page
  shows the same mark and the same colour. The tablet's finished-round view colours the value and
  opens the frozen band from the same small info mark that already shows the previous reading.
  See [docs/log-sheets.md](docs/log-sheets.md#the-band-beside-each-reading-roadmap-50-step-1).
- ✅ **Corrections keep what they replaced.** When a supervisor reopens a completed round and edits a reading — or a second operator redoes an asset — the previous value, its severity, who recorded it and when, are kept and shown under that asset as «مقادیر پیشین». Filling an empty field records nothing, so an ordinary round carries no history at all. **A photo or voice note the correction deleted is described rather than reported missing**: the revision keeps its kind, size, duration and who captured it when, so «یک یادداشت صوتی ۲۰ ثانیه‌ای حذف شد» instead of «فایل پیوست در دسترس نیست», which could not tell a deliberate deletion from storage having lost the file. The bytes are still gone. See [docs/schema.md](docs/schema.md#log_sheet_entry_revisions).
- ✅ **Supervisor approval.** A completed round is *delivered*, not *accepted*: a supervisor reads it and marks it «تأییدشده». **Withdrawing an approval is the system administrator's alone by default** (V8), grantable onward from the Roles page. One door in and one door out — void, reopen and extend all refuse an approved sheet until its approval is withdrawn, so the history always records who signed off and who took it back. The approver may be the person who walked the round. A tablet that has been offline since before the approval cannot overwrite it. See [docs/log-sheets.md](docs/log-sheets.md#approval--the-review-step-after-completion).
- ✅ **A required question can be a condition of completion (V79).** One switch beside a template's or a custom
  round's questions, off by default: with «بدون پاسخ پرسش‌های اجباری، لاگ شیت تکمیل نشود» the tablet (offline too), the
  panel and the server name the unanswered questions and keep the round open. An asset with no reading never holds a round
  back. See [docs/log-sheets.md](docs/log-sheets.md) §2.
- ✅ **A refused submission can be made the main one (V79).** On the page of a kept submission a supervisor
  compares it with the round, chooses what to take, writes a reason and presses «پذیرش به‌عنوان ثبت اصلی», even when it was
  finished earlier. What it replaces becomes a previous value and is kept whole; nothing is deleted. See
  [docs/log-sheets.md](docs/log-sheets.md#accept-submission).
- ✅ **A supervisor replaces or rejects one asset's reading (V87).** «تأیید» on the round accepts everything;
  only an asset that is wrong gets a visit: «بررسی ثبت‌ها» on its row shows every reading anybody recorded for it, and one
  press makes another one stand, rejects the reading or puts one back, with a reason. Typing a new value there is the administrator's until a role is given it. Each action has its own permission (V88). The round is not
  reopened, nothing is lost, reports and alarms follow, and the next operator's tablet shows the reading that stands. See
  [docs/log-sheets.md](docs/log-sheets.md#reading-decisions).
- ✅ **«عذر موجه»: a storm is told apart from neglect (V79).** The operator says «نتوانستم انجام دهم» or «پایان ناتمام
  با دلیل» on the tablet, offline too; the supervisor approves or rejects. A supervisor can also record one event for whole
  units and a time range, which excuses every round missed in it and may hold back scheduled rounds. The status and the
  readings never change: the compliance report shows the raw rate and, beside it, the rate «با احتساب عذر», and «گزارش
  عذرها» counts the excuses themselves. See [docs/log-sheets.md](docs/log-sheets.md#excuses).
- ✅ **«تبلت‌های بی‌خبر»: a tablet that went quiet is named (V80).** An operational tablet that has not contacted the
  server for 24 hours (a setting) while its user has open rounds, or while it last reported undelivered work, is listed for
  the system administrator and counted on the dashboard. A tablet that is broken or in the cupboard is marked «غیرعملیاتی»
  with a note and raises no notice. See [docs/reports.md](docs/reports.md#silent-tablets).
- ✅ **A tablet with a wrong clock is told, and its work is marked (V81).** After a flat battery a tablet may come back with an old
  date. The app warns on every page until the clock is set or the server is reached; the work is delivered as always, the round's page
  says the time is not certain, and «اختلاف ساعت تبلت‌ها» lists every such round and form for the administrator. See
  [docs/reports.md](docs/reports.md#clock-reports).
- ✅ **Quality of new photos, videos and voice recordings (V85).** «تنظیمات» has three choices, «کم‌حجم», «استاندارد» and «بالا», for each kind of media. The
  tablet uses them for new captures, offline too; nothing already saved is changed. «استاندارد» is what every tablet did before
  ([docs/roadmap.md §87](docs/roadmap.md#media-quality)).
- ✅ **A form that knows its equipment and its follow-up unit (V92).** An equipment field can show the open alarms, open needs, condition and last rounds of the chosen equipment
  while the form is filled. The new field type «واحد عملیاتی» names a unit, and «واحد پیگیری» lets that unit see the filing from its final submission; it changes nothing. A
  maintenance need goes to the unit that reported, to the units of the equipment, or to the unit chosen in the form, and the operator reads in their own history what became of
  it. «منتظر شناسایی تجهیز» lists filings whose code nobody recognised. See [docs/forms.md](docs/forms.md#equipment-card).
- ✅ **A hand-picked list says when it lost an equipment (V92).** A template whose list holds an inactive asset is marked, and «جایگزینی» puts the active one of the same
  position in its place ([docs/log-sheets.md](docs/log-sheets.md#inactive-in-a-list)).
- ✅ **Every history newest first (2026-12-31).** Alarms, webhook deliveries, maintenance needs, the actions of a round and «مقادیر پیشین» show the latest line on top.
  «نسخه ۱» is still the first recorded value.
- ✅ **A search box on long class lists (2026-12-31)**, sorted by name with a sub-class under its parent («پمپ › پمپ سانتریفیوژ»). The Excel file of the asset list follows the page's filters.
- ✅ **A restored backup and the tablets (V85).** The first start on a restored database moves the ids forward, so that nothing a tablet still holds is delivered into another record, and each
  tablet compares its forms with the server and keeps what the server lost ([docs/backup.md](docs/backup.md#ids-after-restore)).
- ✅ **What a tablet shows (V83).** «تنظیمات» → «نمایش سابقه و مستندات در تبلت» has one switch for an asset's history and one for
  the reference documents. Off closes it on every tablet; on leaves it to the role, through two capabilities under
  «اختیارات ویژه». The panel is not affected ([docs/security.md](docs/security.md#tablet-visibility)).
- ✅ **A one-time code after the password, for the users chosen (V82).** The panel holds the address of a message service, its
  credential and the text; the person types the six digits on the panel or the tablet. Off by default. Since V86 it is asked
  on the panel only, on tablets only, or on both. See [docs/sign-in-code.md](docs/sign-in-code.md).
- ✅ **A captcha at sign-in, without the internet (V86).** A picture of five digits the server draws itself. Off by default: a
  property allows it, and «امنیت ورود» then says panel, tablet, both or neither ([docs/sign-in-code.md](docs/sign-in-code.md#captcha)).
- ✅ **A round or a submitted filing is never deleted, and voiding says why (V86).** «ابطال» needs a reason, and the database refuses a
  `DELETE` typed by hand ([docs/schema.md](docs/schema.md#record-delete-guard)).
- ✅ **The alarms of a record just submitted appear by themselves.** The page of a round or a filing waits a few seconds for the check
  and shows the result without a refresh ([docs/alarms.md](docs/alarms.md#related-alarms-wait)).
- ✅ **Limits on what a stage measures.** The repeated gas test of a permit refuses an impossible value, records and marks a dangerous
  one, and may hold a later stage back until a clean test ([docs/forms.md](docs/forms.md#stage-limits)).
- ✅ **Asset search does not care how a name was typed (V80).** «ی/ي», «ک/ك», half spaces and Persian or Latin digits are
  the same in every page that searches for an asset.
- ✅ **A log sheet can ask questions of its own.** Beside the readings taken per asset, a round
  can carry questions asked **once per round** — «آیا همه لوله‌ها بازدید شد؟» — edited on their
  own page with the same field types, vocabularies and bands the class fields use, **including
  photo, video, voice note and location**. A **template** carries them for every round raised
  from it («پرسش‌ها» beside each template); a **custom log sheet** carries its own («پرسش‌های لاگ
  شیت» on the sheet's page), editable until the first answer arrives and fixed from then on. Each
  round **freezes** them, so editing a question next month does not re-describe a round already
  walked; the answers appear at the end of the web fill page and on the tablet, each with a save
  button of their own, and a correction keeps what it replaced.
  **A question may be required — and that is judged only when somebody presses that save
  button.** Never on a final submit, on the web or on a tablet: a day's readings must never be
  held up by an answer the operator can still supply, least of all offline in the field. See
  [docs/log-sheets.md](docs/log-sheets.md) and [roadmap §24](docs/roadmap.md).
- ✅ **A field can be filled by scanning instead of typing.** A `text` or `number` field —
  «شماره سریال» on a nameplate, an instrument tag — can declare that NFC, a QR label or a 1-D
  barcode may fill it. The scan icons sit **inside the field**, so it keeps its label, its
  validation and its colouring: a scanned value is the same value, arriving by a shorter route.
  Typing stays allowed unless an administrator deliberately turns it off, because plant labels
  are scratched, greasy and sometimes missing. This is **not** the round's scan mode below —
  that says how to reach an *asset*; this says how one *question* may be answered on an asset
  already open, and a round needing no scan can still hold a field that wants a barcode.
- ✅ **Who belongs to which operational unit, on one screen.** The users list now carries a
  «واحدهای عملیاتی» column showing each person's units and their role in each — «سرپرست»،
  «اپراتور» or both on one line. Distinct from the free-text «واحد سازمانی» beside it: this is
  the membership that actually decides what somebody may approve and which rounds reach their
  inbox, and until now it was visible only by opening every unit in turn.
- ✅ **NFC, QR, either, or neither — chosen per round.** Every round used to be an NFC round,
  because a tag was the only thing a tablet could read. A template — or a custom log sheet —
  now says how its assets must be identified: «فقط NFC» (the default, and what every existing
  template already is), «فقط QR Code», «NFC یا QR Code» for positions that have one or the other,
  or «بدون اسکن» where the operator simply picks the asset. **The QR code carries the same value
  the tag does** (`nfc_tag_id`), so nothing needs a second identifier and one position can wear
  both labels. The choice is **frozen onto each round when it is raised**, so changing a template
  never changes a round somebody is already walking offline. One caveat, stated plainly: a QR
  code has no hardware serial, so «بررسی سریال سخت‌افزاری NFC» cannot apply to it — a site that
  needs that clone-resistance should choose «فقط NFC».
- ✅ **A round can have no equipment on it at all.** An area inspection, a shift handover, a
  questionnaire: a template set to «بدون دارایی» (`asset_selection_mode = NONE`) — or a custom
  log sheet raised with the «بدون دارایی» option — generates a round whose entire content is the
  questions it asks, photographs included. It is scheduled, assigned, walked offline, submitted
  and reported exactly like any other round, because it *is* one. «بدون دارایی» is a recorded
  choice rather than an empty list: an empty asset set already meant something else — a scope
  whose last asset was deactivated — and the generator refuses that.
- ✅ **The filter bar folds away.** «فیلترها» collapses the status and date controls to a
  single line, remembers the choice per page (on a phone it starts folded), and applies it **before the first paint** so the
  bar never appears and then collapses. Two rules keep it honest: the button carries a count of
  the filters actually narrowing the list, and a bar with an active filter **cannot** be folded
  — a short list with its filters hidden is a list that does not explain itself.
- ✅ **The log-sheet list reads by responsible unit, and filters by date.** «واحد عملیاتی» is the
  column the list leads with — who owns the round is what a supervisor scans for — and «محدوده»
  and «زمان تکمیل» are columns beside it. Every column can be switched off per person from the
  «ستون‌ها» picker in the table toolbar, which remembers the choice per page in the browser and
  applies it before the first paint. The date filter **names the column it applies to** —
  تاریخ ایجاد, مهلت تکمیل or زمان تکمیل — because those three give different row sets and a
  range with no named column is read as whichever one the reader had in mind; the range is
  half-open (`[from, to)`), so one filter's «تا» can be reused as the next one's «از» with no
  overlap and no gap. Filtering on زمان تکمیل drops unfinished rounds, which is what that
  question means. The search box matches the template name, the operator **and the responsible
  unit** — by name or by code, since plant-wide there are hundreds of units and the names repeat. The Excel button carries **the same filter the page is showing**, so the file
  and the screen cannot disagree.
- ✅ **More list filters, and log-sheet categories** (roadmap §26, §28; `V19`). The list filters
  by unit, template, **category**, origin, assignee and «فقط عقب‌افتاده», and the search takes the
  sheet's number; every filter narrows within what the user may see. A **category** («چک‌لیست
  ایمنی», «گشت حراست») is chosen on a template or a custom sheet and **frozen onto each round**; it
  appears on the detail page, in the Excel export, as a card in the compliance report and as an
  integration-API filter, and a category in use is deactivated, never deleted.
- ✅ **Searchable choice fields, and typed answers where allowed** (roadmap §31, phase 1). A list
  longer than eight options gets a search box on the panel and the tablet (Persian-aware: «ي/ی»,
  «ك/ک», ZWNJ, digits); a field whose definition allows it also takes an answer that is not
  listed, judged by the server and shown with «· دستی».
- ✅ **A free-text answer is at most 8,000 characters** (roadmap §62, 2026-12-12) — on the panel,
  the tablet and the server, rounds and forms alike; longer, or not one string, is refused, and the
  inputs stop typing at that length. See [docs/log-sheets.md](docs/log-sheets.md#what-is-refused-and-what-is-only-judged).
- ✅ **An entry limit on a number field** (roadmap §40). Beside the warning and danger bands, a
  number field may say what can be entered **at all** — «کمترین / بیشترین مقدار مجاز» and «فقط
  عدد صحیح» — for a value that cannot physically be otherwise: lamps lit out of a panel's total, a
  dial's printed scale. A value outside it is **refused**, never judged: the panel's dialog and the
  tablet say so as it is typed, naming the limit, and the server refuses it on every path (a
  tablet that predates the setting gets the correctable `VALIDATION_ERROR`). The range can be set
  **per asset** on the asset's parameter screen — an 8-lamp and a 32-lamp panel of one class — and
  is frozen with each round. Bands, severity and alarms are untouched by it.
- ✅ **A form that must be approved, and an approved filing looked up by number** (`V74`, roadmap §60;
  [docs/forms.md](docs/forms.md#approval-policy-v74), [docs/security.md](docs/security.md)). Each form
  says «بدون تأیید», «تأیید اختیاری» (every earlier form) or «نیازمند تأیید». Under «نیازمند تأیید» a
  filing is «در انتظار تأیید» until a supervisor who neither filed nor last edited it approves it;
  until then it raises no maintenance need and feeds no alarm. Voiding or returning it needs a
  reason, and an approved permit can be revoked directly («ابطال مجوز»). Such a form may also be
  **looked up by number**: the filing's id, or a number the filer types (unique within the form
  for ever, Persian digits and separators folded), an optional validity window from two datetime
  fields, and the readers it accepts — typed, QR, barcode, NFC. On the tablet «استعلام فرم / مجوز»
  answers, online only and by the server's clock, «معتبر», «هنوز معتبر نشده», «منقضی شده» (or «یافت
  نشد» when the form hides expired numbers), «در انتظار تأیید», «در حال اصلاح» or «ابطال شده», shows
  the fields the administrator whitelisted, and records a use («شروع کار», «پایان کار», …) at
  server time, re-judged under a lock and once per press. Every lookup is audited without the typed
  text; a number the operator may not see answers «یافت نشد».
- ✅ **Stages recorded after a lookup, with their own fields and photographs** (`V75`, roadmap §60;
  [docs/forms.md](docs/forms.md#recording-a-use--a-stage-with-its-own-fields-v75)). On the form's card,
  «مرحله‌های ثبت پس از استعلام» defines up to eight stages — for a hot-work permit «شروع کار» (the
  start time, a photograph of the site, the site's condition), «تست گاز مجدد» (LEL %, as often as
  needed) and «پایان کار» (the end time, «محل تمیز و ایمن شد») — each with up to eight fields
  (date and time, short or long text, number, yes/no, a choice, photographs), «فقط یک بار», «پس از»
  an earlier stage and «بستن فرم». The tablet offers only the stages the server allows now, with the
  reason for each one held back; photographs are uploaded at once; a closing stage ends the permit
  («بسته شده»). The approved filing's own answers are never changed; the panel's filing page shows
  every use with its values and photographs. Since 2026-12-20 a stage field may also be a choice from
  a reference list (one, or up to twenty — «پرسنل انجام‌دهنده»), an asset from the plant-wide search,
  a drawn signature, a video or a sound recording: the lists and the register are searched on the
  server through the lookup, and the server — not the tablet — stamps each label.
- ✅ **Where a form is filed, and whether its filer may approve it** (`V76`, 2026-12-20;
  [docs/forms.md](docs/forms.md#where-a-form-is-filed-and-who-approves-it-v76)). «محل ثبت»: «تبلت و
  پنل» or «فقط پنل» — a panel-only form starts no filing on the tablet and the server refuses a new
  one, while a draft it already holds still delivers; a permit is panel-only by default. «تأیید
  ثبت‌کننده»: a supervisor who filed a «نیازمند تأیید» filing may approve it (the default), or four
  eyes. A form looked up by number is online-only on the tablet: started and finally submitted only
  while the server answers, with an open draft still saved on the device. The form's Excel file
  writes a date and time in Jalali and a number as a number, and a permit's number, window and
  approval as columns of their own.
- ✅ **Print formats** «فرمت‌های چاپ» (`V78`, 2026-12-23; [docs/printing.md](docs/printing.md)). An administrator adds
  formats to a form, to a log-sheet template, or to every round without a template: one standard page the system lays out, and
  any number of **Word templates** with markers. A record with no format shows no print button; with one it shows a
  button, with several a drop-down. Repeated lines, a round's own questions, several signatures (with a warning when the answers
  changed after signing) and photographs are placed; a draft or voided record says so in red. Settings
  and files are versioned, so an old permit prints as it did. The letterhead is in «تنظیمات».
  `APP_PRINT_ENABLED=false` removes every trace.
- ✅ **Reports written in SQL** «ساخت گزارش» and «گزارش‌های سفارشی» (`V78`, 2026-12-23;
  [docs/sql-reports.md](docs/sql-reports.md)). An administrator writes a `SELECT` over views made from the plant's own forms and
  classes, tries it as the whole plant or as one unit, gives it Jalali date filters and searchable pickers, chooses the
  roles and publishes; users get a table, a chart, Excel and a print page. The unit limit is applied by the database, so
  an author cannot forget it. Off by default: it needs one script run by the database administrator
  ([docs/deployment.md](docs/deployment.md#print-formats-and-sql-reports-upgrade-v78)).
- ✅ **A field that waits for another answer** (roadmap §84, 2026-12-31, no migration) — in a class, a form, and the
  questions of a template or a custom round, a field can be shown, opened or made required only while up to three
  conditions on other answers hold: «علت خرابی» only when «وضعیت» is «خراب», «عکس» only when «دما» is in danger. An answer
  nobody was asked for is not stored, and the page says «پرسیده نشد». The same rule runs on the tablet, offline, and on the
  server. **Every tablet needs the app of that date before the first one is used**
  ([docs/forms.md](docs/forms.md#dependent-fields)).
- ✅ **A calculated field** «محاسباتی (فرمول)» (roadmap §64, 2026-12-17, no migration) on a class
  parameter, a round question and a form field: one operation (جمع، تفریق، ضرب، تقسیم، کمینه،
  بیشینه، میانگین) over number fields of the same owner **and constants** — `p_out − p_in`, `A × 0.38 ×
  1.73` — and since 2026-12-31 a group inside it: `میانگین(A، B، C) × D`. The **server** computes and stores it on every write (`{type:"calculated", value, state}`,
  `BigDecimal`, a missing input never read as zero); the tablet shows a live preview by the same
  arithmetic, offline. Its warning and danger bands judge the result. Never required, never a line
  column, not an asset's own parameter. Alarm rules cover it like a number; a value that could not
  be computed neither raises nor clears an alarm ([docs/forms.md](docs/forms.md), [docs/alarms.md](docs/alarms.md)).
- ✅ **Reference data — lookup lists** (roadmap §31 Phase 2, the module; `V22`). «اطلاعات مرجع»
  in the panel: lists such as personnel or contractors that **declare their own columns**
  (each searchable, shown in pickers, and — for the next phase — allowed on a tablet or kept on
  the server), filled by hand or from **Excel**. An item's **code is its identity**: fixed once
  created, unique per list ignoring case, Persian digits made Latin, no spaces. «حذف» is
  **deactivation**, which records when; a real delete is only for an entry nothing names, and
  **anonymisation** erases the name and every value while keeping the code. The import finds
  columns **by header**, refuses an unknown one, has two modes — **add and update** or **full
  replace** — and is **previewed** before anything is written: counts, every row error (one stops
  the whole file), every name it would change and every item it would retire; a full replace that
  would retire more than 10% of the list needs that number confirmed, and an apply refuses if the
  list moved since the preview. Every change moves the list's **revision** by one.
- ✅ **A form field that draws from a reference list** (roadmap §31 Phase 2; `V23`). Field types
  «فهرست مرجع (یک انتخاب / چند انتخاب)» name a list; the panel searches it on the server (only a
  list the round uses, only active items) and the tablet searches **its own copy** — received only
  while a round assigned to that user needs it, only the columns marked «روی دستگاه», kept for the
  list's **lease** after the last sync (24 hours by default) and cleared at sign-out. Without the
  list (absent, syncing, expired) the tablet takes a **code**, resolved at sync. The answer stores
  the code **and the name as it read then**, so renaming, retiring or removing an item never changes
  a record; a retired or unknown code is accepted and marked «غیرفعال» / «خارج از فهرست», never
  refused. Every page a device downloads is logged, and an item an answer names — or a device may
  hold — cannot be hard-deleted. On the tablet a «به‌روزرسانی فهرست» button fetches the list now, and
  a field may be set to offer **«use this code»** when a search finds nothing — for someone added to
  the list since the tablet's last sync (off by default; the code is checked when it reaches the
  server).
- ✅ **A signature field** (roadmap §32). Drawn on a pad, stored as an image plus a value the
  server stamps with the signer, the time and a hash of what it covers — the same form, the whole
  round (a round-level question can cover every asset's readings), or nothing. When a covered
  answer changes after signing, both the panel and the tablet say the signature predates the
  change, so the operator can sign again.
- ✅ **Work that arrives late is kept, never dropped** (`V25`; issue.md B-01–B-03, the PWA's
  P-01–P-03). A round finished after its deadline, and the readings of a round left unfinished at
  its deadline, are refused but **kept** for the supervisor (review page «پس از مهلت رسید»), and the
  answer says `kept: true`. Extending the deadline lets the same work through. A replayed
  submission is answered with what actually happened to it, and nothing is kept for somebody with
  no claim on the sheet. Each tablet reports how many of its rounds the server has received in no
  form; «نشست‌های اپ موبایل» shows it per session.
- ✅ **How long a round stays on the tablet is a server setting** (roadmap §41; `V24`). Three
  values in «تنظیمات»: how long a delivered round stays as history (24 h by default), and whether
  a round that **never reached the server** — refused, or a draft past its deadline — is ever
  purged from the tablet (**off by default: never**), and after how long. They replace constants
  that deleted those undelivered rounds, readings included, after 7 days and 24 hours.
- ✅ **The asset card — what is known about the equipment before the next reading** (`V57`,
  `V58`; [docs/log-sheets.md](docs/log-sheets.md) §3). Beside every asset being filled, on the
  tablet (offline too) and in the panel: its criticality, operational status, live alarms, live
  maintenance needs, condition and its last accepted rounds (3 by default, «تنظیمات», 0–10), with
  «به‌روز تا» saying how old the card is. An alarmed parameter is marked in the form itself. Another
  unit's alarm or need shows only the parameter or type and how serious it is. Online, «سوابق
  بیشتر» pages further back through the asset's history. The history is a row per parameter and a
  column per round, so every parameter is on a handheld's screen and only a breached value is red;
  every reading parameter has a row, «—» where a round left it blank, and the history folds away.
  On the panel's fill page each asset lists «هشدار باز از قبل» (parameters already in alarm) before
  anything is typed, apart from «مقدار واردشده …», the verdict on the value being entered.
- ✅ **Reference documents — PDF manuals, procedures and pictures where the work is done** (`V60`,
  JPG/PNG since `V64`; roadmap §61 A; [docs/log-sheets.md](docs/log-sheets.md),
  [docs/forms.md](docs/forms.md)). One library of PDF, JPG and PNG files shown on a log-sheet template, an ad-hoc form, an asset or a whole asset class
  («اسناد مرجع» on each of those lists; publishing needs `POST:/reference-documents` and the right to
  edit the owner). A document is read only through its owner and only by whoever may read that
  owner. The round header lists «مستندات قالب», each asset «مستندات تجهیز» (its own and its
  class's), a form «مستندات فرم» — on the panel's fill and detail pages and on the tablet, where the
  list shows offline and opening needs the server. A PDF opens in a pdf.js viewer bundled with the
  application, because Chrome on Android cannot show a PDF inside a page, and a picture in the same
  dialog as an image; nothing is fetched from the internet. The type is the one the file's bytes
  prove — GIF, WebP and SVG are refused. A
  replacement is a new revision; withdrawing keeps the file as the record.
- ✅ **Searching every asset in the plant from a form field** (`V56`; [docs/forms.md](docs/forms.md)).
  An asset field can be ticked «جستجوی آنلاین در همهٔ تجهیزات فعال کارخانه»: while the site server is
  reachable, a filer in one unit can find and name any active asset in the plant (exact code, prefix,
  or anywhere in the name — Persian and Arabic letter forms and digits alike). The tablet still
  downloads only the field's own coverage. Needs `pg_trgm` for fast "contains" search
  ([docs/deployment.md](docs/deployment.md)).
- ✅ **Maintenance needs and an asset condition** (`V58`–`V59`; [docs/forms.md](docs/forms.md),
  [docs/reports.md](docs/reports.md) §9). A form can raise «نیاز نگهداری» — lubrication, bearing
  replacement — on the asset a filing names, one per chosen type, with a priority. Needs are followed
  at «نیازهای نگهداری» (start, finish with a note, cancel with a note); voiding the filing withdraws
  only work nobody had started. Each asset has one condition at «وضعیت سلامت تجهیزات»: suggested by
  the system from live alarms and urgent needs, and reviewable by an engineer, with a note, to any of
  six states. It is not a CMMS: no planning, parts or cost.
- ✅ **Buttons to other systems on every record** (`V89`, roadmap §86) — the buttons described next can stand on a
  maintenance need, **a submitted form, a round, one asset of a round, or an asset**. For each button the administrator
  chooses whether it is on the panel, on the tablet or both, which roles see it, and on which records: unit, category,
  template, class, severity, after submission or only after approval, and conditions on the answers. OPERATOR and
  SUPERVISOR may press from the start; a role made later is given the permission in «نقش‌ها». On the tablet a press needs the
  server and is never queued, and pressing again after a lost answer, even after the tablet restarts, does not make a second request.
  A request belongs to the address it was made for (`V90`): when a system moves to another server, nothing waiting follows it by itself.
- ✅ **Requests to other systems** — «ارتباط با سامانه‌های دیگر» (`V71`;
  [docs/outbound-requests.md](docs/outbound-requests.md), roadmap §66). An administrator registers a
  target system (its address behind the same SSRF guard as the webhooks; a credential — API-key
  header, bearer token or Basic — and up to five fixed headers, stored encrypted with
  `APP_OUTBOUND_SECRETS_KEY`) and defines buttons with their own labels — «صدور درخواست کار»,
  «درخواست کالا», whatever the site needs — each limited to need types, units, priorities and states,
  with up to five questions for the person pressing. A button sends either our standard envelope or
  **exactly the keys the target asked for**, row by row from a closed list of fields (the asset's code
  and its hierarchy codes, the need, its alarm, the requester's personnel code, the unit's
  supervisors — all, or the first, «سرپرست اصلی» chosen on the unit) and constants — or, since `V72`,
  **both** («استاندارد + کلیدهای دلخواه»: the standard envelope at the top level with the target's keys
  beside it). **What the person sees and what is sent are separate** (2026-12-22): an option «کلاس ۱»
  can send `11` or `"A-11"`, as text, number or true/false, and a field such as the priority can be
  translated to the target's own codes. Any value can be sent **as text or as a number**; text that is
  not a number is then sent as it is. The button form is five numbered steps, a row shows only the
  settings its value has, the body appears live beside the rows as they are typed, and a **sample
  answer** pasted from the target's manual shows what the need would show — nothing is sent. The request is pressed on the **maintenance need's page**, delivered after
  commit by its own outbox with retries, and followed there: its state, the number the other system
  answered with (read from the answer's body or a header), and every step on the need's timeline,
  grouped under its request.
  «درخواست‌های ارسالی» lists them all with filters, Excel and «ارسال دوباره». The other system may report
  later through the integration API. Nothing that comes back ever changes the need.
- ✅ **A form's readings in its Excel file** (2026-12-13). A form's «خروجی اکسل» has, beside the
  one-column-per-question sheet, a sheet per line group with one row per line — for an
  asset-parameter group the asset, parameter, reading as a number, unit, verdict and why it breached.
- ✅ **Work left, on the landing dashboard** (2026-12-13). Beside the alarms, «کارهای مانده» counts the
  maintenance needs nobody has decided on, those in progress, and the log sheets submitted and not
  yet approved — whatever their age, in the viewer's scope, each a link to its filtered list. The
  log-sheet list has status pills above the table, always in view, that keep every other filter.
- ✅ **What is live on an asset, at a glance** (2026-12-13). A «وضعیت جاری» column on the asset
  register and on a log sheet's asset table — selectable in the column picker like any other — shows
  the worst open alarm, the number of live maintenance needs and a condition other than نرمال as small
  pills, each opening the asset's alarms, needs or condition page for whoever may open them; a quiet
  asset shows one muted tick. The fill page's asset badges gained the needs pill too. The condition
  page «وضعیت سلامت تجهیزات» has a search by code, name or tag that also finds healthy equipment.
- ✅ **One asset's alarms, and editing an asset in place.** In the asset register an alarmed asset's
  «خطر» / «هشدار» badge is the link to the alarm queue filtered to it (`/alarms?assetId=`), the
  «آلارم» filter lists only assets with an open alarm, and the condition shows beside it. The alarm
  queue searches by asset code, asset name or parameter. Editing an
  asset opens its form in a dialog over the list, which keeps its filters, page and scroll; without
  JavaScript the old full-page edit still works.
- ✅ **Settings of an asset's own, sources and links (2026-12-12, `V66`).** The asset register filters
  «تنظیمات اختصاصی» — an alarm rule of the asset's own, its own bands, its own parameters, or any —
  and each row's badge opens what it names (the asset's rule page or parameter page). The alarm and
  maintenance-need lists filter by an asset you can search for. An alarm and a need name the round or
  form filing they came from, by the form's title, with a link; a filing's page lists the alarms and
  needs it raised; an NFC fault report on a log sheet's page has its id and opens in the review
  queue. On the tablet, «سوابق بیشتر» reaches back at most the number of rounds set in «تنظیمات»
  (default 10).
- ✅ **Form readings in an asset's history, and work raised from an alarm (2026-12-13, `V67`).**
  A reading taken on a form filing now stands beside the rounds wherever an asset's history is read:
  the asset card (panel and tablet, offline too), «سوابق بیشتر», «پارامترهای دارایی» (table, chart and
  file) and «تاریخچه دارایی» (which also gains «خروجی اکسل»). Each place says where a reading came
  from — a «فرم» / «لاگ‌شیت» badge and a link — and offers «همه / فقط لاگ‌شیت / فقط فرم»; an asset no
  form ever touched costs one index probe more. From an alarm's page a supervisor raises «نیاز
  نگهداری» (type from a reference list chosen in «تنظیمات», or free text; priority and description
  from the alarm), once per type; the need is followed on its own page, and closing either never
  closes the other. The parameter info mark on a filled sheet and on the tablet also shows the
  rate-of-change limit («حداکثر تغییر مجاز نسبت به قرائت قبلی»), and an asset's own limit now
  reaches the tablet. In the «پارامترهای دارایی» chart a form reading is a purple diamond beside the
  rounds' blue circles, and the segment into a reading judged a rate-of-change breach is yellow, with
  a key under the chart — from the verdict already stored on the row, at no extra query.
- ✅ **A deadline change says what it changed.** Extending or reopening a round writes «مهلت تکمیل از X به Y تغییر کرد.» as the first line of the action's comment, with the supervisor's own explanation from the next line — so a later reader does not have to reconstruct the previous deadline from surrounding rows.
- ✅ **Fine-grained RBAC** with authorities `METHOD:path` (one DB row per authority; some URLs reuse a parent authority — export, options, draft, bulk delete) and 5 default system roles: `ADMIN`, `HIGH_USER`, `SUPERVISOR`, `SENIOR_OPERATOR`, `OPERATOR`.
- ✅ **Full audit trail** (field-level entity change history) with async writes and configurable retention/cleanup (manual or background).
- ✅ **Business event logging** separated from system logs (`business.log`).
- ✅ **Excel import/export** for master data, users, and assets (Apache POI).
- ✅ **«خروجی اکسل» on every operational list and report** (2026-12-08;
  [docs/reports.md](docs/reports.md) §10): the alarm queue, maintenance needs, asset conditions, the
  form-filing lists (one form's file carries its answers, a column per question) and the six
  management reports (one sheet per table, numbers as numeric cells). Each file is exactly what its
  page shows — the same filters, scope and order, every page of it, up to the export ceiling.
  Since 2026-12-13 **every administration list has one too** — audit log, NFC fault reports, status
  requests, alarm rules (and one asset's), webhook receivers and deliveries, devices, tablets, web
  and API sessions, login attempts, integration keys, reference lists and documents, categories,
  forms and import jobs — and **every list shows a «شناسه» column**. A secret (a webhook key or
  signing secret, a device key, an API key or its hash) is never a cell.
- ✅ **Async batch Excel import** — central UI (`/batch-import`) for large files: background processing, live progress, per-row error reporting, cancel/delete jobs.
- ✅ **Integration API for third-party systems** — a read-only, API-key-authenticated surface
  (`/integration/v1/**`) that returns **finished** log sheets by date range and one sheet in full
  by id. Its own filter chain: no user, no session, no JWT, no role. Keys are issued, paused and
  revoked from the admin panel, and every request — including every refusal — is recorded. A key
  can be limited (`V20`) to some log-sheet categories and/or some finished statuses; the feed
  filters by category code too. Since `V68` it also publishes **finished form filings**
  (`/integration/v1/form-submissions`) to a key the administrator allows — none by default, all
  forms, or a ticked list — and since `V69` **the attachment files** (photos, voice notes, videos,
  signatures) to a key allowed them, at the `contentPath` each attachment carries. Since `V71` it
  has one write: a system that received a request from a maintenance need reports its later state
  (`POST /integration/v1/need-requests/{id}/status`), for a key with that switch on.
- ✅ **Asset and record reporting**.
- ✅ **Localized (Farsi) error messages** for API responses.

---

## Tech Stack

| Layer | Technology |
|---|---|
| Language & Platform | Java 25, Spring Boot 4.2.1 |
| Web/API | Spring Web MVC, Spring Security (Form Login + Session, `@PreAuthorize`) |
| View Layer | Thymeleaf + Bootstrap 5.3.3 + Bootstrap Icons |
| Database | PostgreSQL |
| ORM | Spring Data JPA / Hibernate |
| Migrations | Flyway |
| Excel Import/Export | Apache POI (poi-ooxml) |
| AOP | AspectJ (logging and automatic repository auditing) |
| Serialization | Jackson |
| Testing | JUnit 5, Spring Boot Test, Testcontainers (PostgreSQL), Spring Security Test |
| Coverage | JaCoCo |
| Build Tool | Maven (Maven Wrapper included) |
| Password Hashing | BCrypt (spring-security-crypto) |

---

## Architecture

The project follows a layered, modular design under the `com.hnp.backendofflinefirst` package:

```
Controller (REST /api/**)   ─┐
Web Controller (Thymeleaf) ──┼──► Service ──► Repository (Spring Data JPA) ──► PostgreSQL
                              │
Security (Spring Security) ──┘
Aspect (AOP: Logging/Audit) ──── attached to Service/Repository for automatic tracing
Scheduler (@Scheduled) ────────  drives log-sheet lifecycle (generation/expiry)
```

- **Controller** (`controller/`): REST APIs for the mobile app under `/api/**`, independent of session-based UI.
- **Web** (`web/`): Thymeleaf controllers for the admin panel (server-rendered HTML views).
- **Service** (`service/`): Core business logic (log-sheet lifecycle, import/export, operational unit scope resolution, **`AssetHierarchyService`** for master-data placement trees, etc.).
- **Entity/Repository**: Database model (JPA entities) and Spring Data repositories.
- **Security**: Custom `UserDetailsService`, permission management (`PermissionCodes`), current-user access utilities.
- **Aspect**: Automatic method logging (`LoggingAspect`) and automatic repository change auditing (`RepositoryAuditAspect`).
- **Audit**: Entity-level audit trail infrastructure (`AuditEntitySupport`, `AuditFieldChange`).
- **Logging**: Business event logging (`BusinessEventLogger`), sensitive data scrubbing (`LogSanitizer`), request tracing via MDC.
- **UI/Util**: View helpers (Jalali date conversion, reference labels, localized error messages, etc.).

---

## Data Model & Database

Schema is managed by **numbered Flyway scripts** under `src/main/resources/db/migration/`. Flyway runs them in version order on startup (`spring.flyway.enabled=true`).

| Script (example) | Typical role |
|---|---|
| `V1__initial_schema.sql` | Baseline tables, indexes, RBAC seeds (`permissions`, `role_permissions`, system roles) |
| `V2__api_session_registry.sql` | Example: new table + admin permissions for a feature (`api_sessions`) |
| `V3__capabilities_integration_api_and_answered_form_data.sql` | Everything between the V2 release and the next one — capabilities, user org fields, mobile policy settings, the Integration API, the audit-actor foreign key, and the `form_data` repair that keeps only fields somebody actually answered. Consolidated from four unreleased migrations |

**Pattern:** ship **new** DDL or permission seeds in the **next** `V{n}__….sql` — do not edit scripts that already ran in shared environments (checksum mismatch). Older one-off changes were folded into V1 where possible; the list above is illustrative, not a promise that the repo will always stop at three files.

SQL is heavily commented in English (tables, FKs, indexes). See [Flyway notes](#flyway-notes).

### Users & Organization
- `users` — application users (admin panel login and/or field operations). Each user has an `auth_type`: `LOCAL` (BCrypt only), `ACTIVE_DIRECTORY` (LDAP bind at login), or `HYBRID` (local password first, then AD). Roles and permissions always come from the application database — AD is used for password verification only. Optional contact fields: `national_code`, `phone_number`, `nfc_tag_id` (person NFC) — each must be either blank or **unique** (`ux_users_national_code`, `ux_users_phone_number`, `ux_users_nfc_tag_id_lower` — the NFC one is case-insensitive, matching `asset_entries.nfc_tag_id`; standard Postgres unique indexes already permit any number of blank/NULL rows, so no partial-index trick is needed). Enforced both at the DB level and pre-checked in `UserService.applyContactFields()` (mirrors the existing username-duplicate check) so admins get a friendly Persian message instead of a raw constraint error. Prefer `active=false` over hard-delete: FKs and service rules block deleting users that already appear in log sheets, audits, or import jobs. Two optional free-text personnel fields (V3): `org_unit` (واحد سازمانی) and `org_position` (پست سازمانی), both nullable, both 150 chars, neither unique — a department of forty people sharing one title is normal data, not a duplicate. **`org_unit` has nothing to do with `operational_units`**: that table scopes what a user can see and act on, while this is a label that grants nothing. Making it a foreign key would turn a typo in an HR spreadsheet into a change of access scope.
- `operational_units` — hierarchical operational units (org structure); `code` is **case-insensitive unique**.
- `unit_supervisors` / `unit_operators` — many-to-many links between units and supervising/operator users.
- `location_units` — many-to-many links between **locations and the operational units responsible for them**. A location can be owned by several units (same shape as the staff links above); there is no `locations.unit_id` column. This join table is the root of every unit-scope walk: `unit → location_units → location tree → systems → main/sub functions → assets`. A location with no row here belongs to no unit and is invisible to unit-scoped roles.

### RBAC
- `permissions` — one row per **authority** (`METHOD:path`), e.g. `GET:/locations`. This is the unit stored in the DB and checked by `@PreAuthorize`; it is **not** always one row per physical controller mapping (see below).
- `roles` — system/custom roles.
- `role_permissions`, `user_roles` — many-to-many join tables.

### Settings
- `app_settings` — key/value application configuration (e.g. Excel export row limit, audit retention days, JWT expiry minutes).

### Mobile API sessions
- `api_sessions` — one row per issued mobile-API JWT, keyed by the token's `jti`. Rows survive revocation/expiry so the admin panel can show login history. See [Mobile API sessions](#mobile-api-sessions-stateful-jwt).
- `devices` + `device_auth_challenges` (V13) — handhelds enrolled to use the mobile app, and their single-use login nonces. Inert unless **Settings → ثبت دستگاه‌های موبایل** is on. See [Device enrolment](#device-enrolment-which-handheld-may-use-the-mobile-app).
- `mobile_inventory_items` + `mobile_inventory_enrolments` + `mobile_inventory_events` (V53) — the physical tablet (model, serial, SIM, unit, custodian, PWA or APK) and the optional link to one enrolled device. See [Tablet register](#tablet-register-the-item-apart-from-the-credential).

### Master Data (hierarchical)
- `locations` — physical/logical plant areas (tree via `parent_id`); `code` case-insensitive unique. Responsible operational units live in `location_units` (several per location) — edit them from the searchable multi-select on the location form. The Excel **export** still emits a comma-separated `unitCodes` column for reporting, but the **import** no longer reads it: an imported location starts unowned.
- `plant_systems` — engineering systems (tree via `parent_id`; root systems also carry `location_id`); `code` case-insensitive unique.
- `main_functions` — functional groupings (tree via `parent_id`; roots attach to a **system** or **location**); `code` case-insensitive unique.
- `sub_functions` — granular equipment/function groups (tree via `parent_id`; roots attach to a **main function**, **system**, or **location**). Each sub-function has a physical **tag** used for NFC fallback when an asset’s NFC is blank. Both `code` and `tag` are **case-insensitive unique**.
- `asset_classes` + `field_definitions` — dynamic form schema per asset class. A class may be a **sub-class** of another via `parent_id` (**one level only**, enforced by a database trigger); it inherits its parent's fields and overrides them by `field_key`, and a template scoped to the parent gathers its sub-classes' assets too. `field_definitions` is the **only** source of truth (the old denormalized `asset_classes.fields` JSONB was removed — a second copy of the same schema only drifts). Field keys are unique **per class** (case-insensitive) and must match **`[A-Za-z0-9_-]+`** — see [Field keys are identifiers](#field-keys-are-identifiers). Asset-class `name` is case-insensitive unique.
- `asset_entries` — physical assets; each row **must** reference exactly one `sub_function_id`. At most **one ACTIVE** asset may occupy a sub-function (`ux_asset_entries_active_sub_function`, a **partial** unique index on `WHERE active`); any number of **inactive** assets may share it — see [Replacing an asset on a sub-function](#replacing-an-asset-on-a-sub-function). Placement ancestry is read from the sub-function’s denormalized fields. Also unique (case-insensitive): `asset_code`, `nfc_tag_id` when present, and `nfc_serial` when present (`ux_asset_entries_nfc_serial_lower`) — see [NFC tag id vs NFC serial](#nfc-tag-id-vs-nfc-serial). `active` (default `true`) excludes inactive assets from **log-sheet template preview / generation** only; NFC lookup and sync can still find them. `status` (`VARCHAR(30)`, nullable) is a separate free-form field for the asset's real-world operational state (e.g. ON / OFF / IDLE / MAINTENANCE) — **not** the same concept as `active`, which only gates log-sheet generation. Schema-only for now: no entity field, DTO, API, or UI reads or writes it yet; deliberately left unconstrained (no CHECK, no enum) since the exact set of states isn't finalized. Add the `AssetEntry.status` field (with `@Column(name = "status")`) plus DTO/mapper/UI wiring when this is actually put to use — the column is safe to read/write directly via SQL or a future migration without needing another schema change first.

> **A threshold is a range for a number and a set of options for a choice.** A numeric parameter
> carries warning and danger *ranges* — a reading outside one raises the alert. A «انتخابی» or
> «چند انتخابی» parameter carries no range; it names **which of its options are themselves the
> alert**, marked one by one on the same screen that defines them. For a multi-select the worst
> chosen option wins, so one dangerous tick among five safe ones is a danger.
>
> The two read in opposite directions and the screens say so: a range is something to stay
> *inside*, an option *is* the warning. Adding options to a parameter never raises an alert on
> its own — marking which of them matter is always a deliberate act.
>
> **A parameter's threshold can belong to one machine, not to the whole class.** Until V5 a
> warning or danger band belonged to an asset class and to nothing finer, so every pump in the
> plant was judged against one range. Three layers now resolve it, most specific first:
>
> | Layer | Where it is set | Wins over |
> |---|---|---|
> | **The asset** | `asset_entries.field_source` + `field_overrides` | everything |
> | **The sub-class** | a class with a `parent_id` — one level only | its parent |
> | **The class** | the ordinary `field_definitions` row | — |
>
> `field_source` says how far the asset's own layer reaches. **`RANGES_ONLY`** changes only the
> thresholds — the numeric bands *and* which options alert, because both are thresholds rather
> than structure — and the optional hint beside a parameter, and keeps following the class's
> parameter list, so a field added to the class still arrives and every vocabulary stays the
> class's. A hint that still equals the class is not stored on the asset. **`FULL`** gives the asset its own list — it may add a parameter,
> drop one, relabel one — and deliberately detaches it: a field added to the class after that
> does **not** reach it. That detachment is the useful part and also the hazard, so the asset
> page marks such assets; an engineer who adds a parameter to a class will otherwise see forty
> pumps pick it up and three not, with nothing saying why.
>
> Both are edited from the asset itself, pre-filled from whatever the class and sub-class already
> say, so nobody starts from a blank form. Switching an asset back to **`INHERIT`** discards its
> overrides — the database requires it, because an override left dormant is one a later reader
> might apply after an administrator had explicitly turned it off.
>
> The parameter editor presents the three sources as selectable cards, separates warning,
> danger and entry limits visually, and keeps the save action within reach while scrolling.
> Its local search matches label, key, unit and the hint (including Persian/Arabic ی and ک variants).
> Search only hides rows: every existing input remains in the same indexed form submission;
> new unsaved rows stay visible. The editor deliberately does not use the generic list column
> picker, whose cell indexes do not match this table's grouped headers and choice-row colspans.
> Styles, scripts, fonts and icons all come from the application server; no internet service,
> CDN or additional library is needed. The save endpoint and override rules are unchanged.
>
> A parameter the asset **adds** may be any type the form can render, not only a number: the
> row carries its own «نوع داده» selector, and choosing «انتخابی» or «چند انتخابی» reveals a box
> for its options. (It defaulted to numeric while that selector was missing, with no way to say
> otherwise.)
>
> **Under `FULL` the page lists every class parameter, including the ones this asset has already
> dropped — those render with their «حذف از این دارایی» box ticked.** That is both how a removal
> survives the next save and the only way to undo one: untick the box and the parameter comes
> back on the class's own terms. The form is the complete statement of the asset's layer, so a
> parameter it does not mention is a parameter with no override; listing only the surviving ones
> made every save a partial reset, and removing a second parameter restored the first.
>
> A generated sheet freezes the bands that were in force, exactly as it already freezes the field
> definitions, so re-tuning a range next month does not re-judge last month's readings. The
> design, the alternatives weighed and the measurements that chose it are
> [roadmap.md §20](docs/roadmap.md).

> **Filtering the asset list.** The registry page filters by free text **and** by asset class
> («همه کلاس‌ها» / a named class), both applied in SQL against the whole registry rather than
> against the page already on screen — "show me only the pumps" has to mean every pump in the
> plant, not the pumps among the twenty-five rows currently loaded. `classId` is covered by
> `idx_asset_entries_class_id`, and it is carried through the paging links so page two stays
> inside the same filter.

> **A save returns you to the list you were working in.** Admin list pages keep their filter,
> page number and page size in the query string, and the edit forms POST to a handler that
> redirects back to the bare list path. `ListStateRedirectInterceptor` restores that state from
> the referring page, so a filtered, paged list no longer snaps back to page one of everything
> after each save. It acts only on a POST whose redirect target has no query of its own and whose
> path is exactly the page submitted from, and it drops `editId` so the dialog does not reopen —
> if the browser sends no `Referer`, the behaviour is simply what it was before.

> **Placement rule:** every main/sub function row stores one direct parent axis (`parent_id` *or* `system_id` / `location_id` / `main_function_id` for roots). `system_id` and `location_id` on main/sub functions are **denormalized** copies of the full ancestor chain so assets, log-sheet scope walks, and mobile bundles stay fast without recursive joins.

### Asset Placement Hierarchy

Master-data placement is owned by **`AssetHierarchyService`** (`service/AssetHierarchyService.java`). It is the single place that:

1. Applies the chosen **direct parent** and fills denormalized ancestry (`apply*Parent` / `apply*Ancestry`).
2. **Cascades** ancestry changes to descendant nodes on save (and bumps linked **`asset_entries.updated_at`** when sub-function placement changes).
3. Resolves **log-sheet template scope** to the set of sub-function IDs beneath a location, system, main function, or sub-function tree walk (`subFunctionIdsInScope`).

```
Location (parent_id tree)
  ├─ PlantSystem (parent_id tree; root → location_id)
  │    ├─ MainFunction (parent_id tree; root → system or location)
  │    │    └─ SubFunction (parent_id tree; root → mainFunction / system / location)
  │    │         └─ AssetEntry (sub_function_id only)
  │    └─ SubFunction (direct under system)
  ├─ MainFunction (direct under location)
  └─ SubFunction (direct under location)
```

| Entity | Direct parent options | Denormalized fields | Cascade on ancestry change |
|---|---|---|---|
| **Location** | `parent_id` → another location | — (no downstream denorm) | No — downstream rows keep the same `location_id`; scope walks read the tree at query time |
| **PlantSystem** | `parent_id` → another system **or** root `location_id` | `location_id` on child systems | Yes → root main functions, direct sub-functions, nested sub-function trees |
| **MainFunction** | `parent_id` → another MF **or** root `system_id` / `location_id` | `system_id`, `location_id` | Yes → child main functions, direct sub-functions, nested sub-function trees |
| **SubFunction** | `parent_id` → another SF **or** root `main_function_id` / `system_id` / `location_id` | `main_function_id`, `system_id`, `location_id` | Yes → child sub-functions + **asset** `updated_at` touch |

**Prior-state reads:** updates that mutate an entity in memory before save use persisted-ancestry projections (`*Ancestry` + `findPersistedAncestryById` with `FlushMode.COMMIT`) so cascade detection still sees the pre-change database values.

**Web panel:** list pages show parent as **type + label** (e.g. `سیستم: SYS-01 - برق`) via `ReferenceLabelService`. Edit forms for **plant systems**, **main functions**, and **sub-functions** show a cascade maintenance warning when ancestry may propagate.

### Hierarchy cascade — operational guidance (large trees)

Cascade after reparenting a **System / Main Function / Sub Function** walks descendants entity-by-entity in **one transaction** (updates denormalized ancestry; touches `asset_entries.updated_at` for mobile sync). That is correct for normal trees, but costly when a branch has thousands of sub-functions/assets (locks, memory, HTTP timeout risk, audit volume).

| Situation | Recommendation |
|---|---|
| Daily operations / small edits | Fine — no special handling |
| Move a **large** System / MF / SF after a huge asset import | Treat as **Maintenance**: off-peak, one change at a time, wait for the request to finish |
| Location reparent | Does **not** cascade denormalized fields onto systems/functions (scope walks still use the location tree) |

Bulk/async cascade is **not** implemented yet; prefer operational discipline over large mid-shift reorganizations until/unless that is built.

**Excel import columns** (hierarchy sheets: first non-empty parent column wins):

| Sheet | Columns (header row) |
|---|---|
| locations | `code`, `name`, `nameFa`, `parentCode` |
| plant-systems | `code`, `name`, `nameFa`, `parentSystemCode`, `locationCode` |
| main-functions | `code`, `name`, `nameFa`, `parentMainFunctionCode`, `systemCode`, `locationCode` |
| sub-functions | `code`, `name`, `nameFa`, `tag`, `parentSubFunctionCode`, `mainFunctionCode`, `systemCode`, `locationCode` |
| asset-entries | `assetCode`, `assetName`, `assetNameFa`, `nfcTagId`, `nfcSerial`, `subFunctionCode`, `className`, `active` (`true`/`false`; blank → active). Empty NFC → sub-function tag/code. Each `subFunctionCode` may be used by **at most one ACTIVE** asset row (file + DB). |

> **`nameFa` is optional everywhere** — a secondary Persian title, shown in the list and both forms, never used for lookups.
>
> ⚠️ **Re-download the templates.** `nameFa` was inserted directly **after `name`**, so every column after it shifted by one; the importer reads by position and does not validate the header row. The placement is deliberate: an out-of-date sheet then fails loudly on the next code lookup instead of silently writing the wrong value into a field.
>
> ⚠️ **The locations sheet no longer has a unit column.** An imported location starts with **no** operational units; attach them from the multi-select on the location form. The *export* still includes `unitCodes` for reporting, so export and import are intentionally not symmetrical for that one column.
>
> ⚠️ **The assets sheet gained `nfcSerial` directly after `nfcTagId`**, shifting `subFunctionCode`/`className`/`active` by one — re-download the template. It holds the **physical NFC chip serial/UID** (e.g. `00:aa:34:9f:12:cd`): optional, but **unique when supplied**, and unlike `nfcTagId` it is *never* inherited from the sub-function and never released when the asset is deactivated. See [NFC tag id vs NFC serial](#nfc-tag-id-vs-nfc-serial).

| Entity (continued) | Columns |
|---|---|
| users | `username`, `personnelCode`, `fullName`, `nationalCode`, `phoneNumber`, `nfcTag`, `shift`, `password`, `authType`, `active`, `roleCodes`, `orgUnit`, `orgPosition`, `email`, `otpEnabled` (blank → `false`; `true` is refused while the one-time code is off in its settings, [docs/sign-in-code.md](docs/sign-in-code.md)) |

**Tests:** `AssetHierarchyServiceTest` (unit) and `AssetHierarchyCascadeIntegrationTest` (PostgreSQL + Flyway) cover nesting, cascade, scope walks, cycle validation, FK delete guards, and asset sync touches. Schema uniqueness (including one asset per sub-function) is covered in `SchemaConstraintsIntegrationTest`.

### Operational Data
> **Reserved, schema-only columns.** `locations`, `plant_systems`, `main_functions`, `sub_functions` and
> `asset_entries` each carry a nullable `status VARCHAR(30)` (real-world operational state, e.g. ON / OFF /
> IDLE / MAINTENANCE — **not** the same concept as `active`, which only gates log-sheet generation) and a
> nullable secondary title (`name_fa`, or `asset_name_fa` on `asset_entries`) for a Persian/second name.
> Both are deliberately DB-only for now: no entity field, DTO, API, or UI reads or writes them, and they are
> left unconstrained (no CHECK, no enum) until their exact use is decided. This is safe because
> `ddl-auto=validate` only checks that entity-mapped columns exist, never the reverse. To put one to use, add
> the field with an explicit `@Column(name = "...")` plus DTO/mapper/UI wiring — no new migration needed.

- `log_sheet_templates` — templates for round log-sheet inspections (manual or scheduled); `name` case-insensitive unique.
  - `operational_unit_id` is the **owning unit**. It is copied onto every generated `log_sheets` row and is the *only* thing that decides which unit can see and fill the resulting work.
  - `restrict_scope_to_unit` (default `TRUE`) is a **scope-picking rule, not an access rule**. When on, the scope must sit under a location owned by that unit and the pickers only offer that unit's hierarchy. When off, the scope may point anywhere in the plant — used when a unit is deliberately made responsible for assets outside its own locations. Access is unaffected either way: the assigned unit still reaches the work through `log_sheets.operational_unit_id`, and no other unit gains visibility of those assets.
  - **Only plant-wide roles (`ADMIN` / `HIGH_USER`) may turn the restriction off.** For a unit-scoped supervisor it is forced back on server-side (`LogSheetTemplateService.applyScopeRestrictionPolicy`), because otherwise they could scope a template at another unit's assets and read those readings back through sheets generated into their own unit.
  - `asset_selection_mode` (`SCOPE` | `EXPLICIT`, default `SCOPE`) decides **where the assets come from** — see [Asset selection modes](#asset-selection-modes-dynamic-vs-frozen) below. In `EXPLICIT` mode `scope_type`, `scope_id`, and `class_id` are all **null** and the assets live in `log_sheet_template_assets` instead.
- `log_sheet_template_assets` — the **frozen asset list** of an `EXPLICIT` template. Composite PK `(template_id, asset_id)`; `template_id` cascades on template delete, `asset_id` is `RESTRICT` so an asset that is part of a frozen list cannot be hard-deleted (guarded with a readable message in `MasterDataDeleteService.assertDeletableAssetEntry`). Empty for `SCOPE` templates.
- `log_sheets` + `log_sheet_entries` — generated log sheets and their entries. Sheets may come from a template (`template_id` set) or be **custom** (`template_id` null, hand-picked multi-class assets via `CustomLogSheetService`).
- `log_sheet_action_log` — immutable audit trail of lifecycle actions with an idempotency key (`client_action_id`) and an **optional** `comment` (`VARCHAR(1000)`) holding the actor's own explanation, required for a cancellation and a void — see [Why an action was taken](#why-an-action-was-taken-comments).
- `log_sheet_void_submissions` — late offline submissions that arrived after the sheet moved on without them (completed by someone else, taken over, reassigned, released or cancelled) — voided but retained for the record: the per-asset readings and, since V14, the round's own answers («پرسش‌های این کار»), both shown on the void review page. Since V79 also the copy of a submission that a supervisor replaced by accepting another (`origin = DISPLACED`).
- `log_sheet_excuses`, `log_sheet_excuse_events`, `log_sheet_excuse_event_units`, `log_sheet_excuse_skipped_runs` (V79) — why rounds were not done or were finished in part, the supervisor's decision, events that stopped whole units, and the scheduled rounds they held back.

### Audit
- `audit_log` — generic field-level change history for master/operational entities, stored as JSONB.

### Batch import jobs
- `import_jobs` — async Excel import job metadata (status, progress, and `file_path`: the file's key in the imports namespace of the file store — under `app.import.storage-path`, default `./data/imports`, or `<prefix>imports/` with `APP_STORAGE_TYPE=s3`; a row written before 2026-12-12 holds an absolute path, still read).
- `import_job_errors` — row-level errors per job (up to `app.import.max-stored-errors` rows).

> **Key design note:** every primary key is an auto-incrementing `BIGINT IDENTITY`. Business/natural keys (`code`, `local_id`, `nfc_tag_id`, `client_action_id`, `username`) remain `VARCHAR`. Most master-data codes/tags/names use **case-insensitive unique indexes** on `LOWER(...)`. Asset ↔ **active** sub-function occupancy is enforced both in the service/import layer and with the partial index `ux_asset_entries_active_sub_function`.

### Flyway notes

| Situation | What to do |
|---|---|
| New / empty database | Start the app; Flyway applies all pending scripts in `db/migration/` in order. |
| Edit a script **after** it was already applied (even comments-only) | Flyway checksum changes → startup **checksum mismatch**. Prefer `flyway repair`, or update `flyway_schema_history.checksum` for that version only when DDL intent still matches. |
| **New HTTP endpoint / permission** | Always add a DB permission via **Flyway** (see [Adding a new endpoint](#adding-a-new-endpoint-required--do-not-skip)). Never rely on manual UI-only permission creation for production rollout. |
| Need a clean schema replay | Use a fresh database (or drop/recreate) rather than rewriting history on production data. |

---

## Authentication & Authorization (RBAC)

- Authentication supports **local BCrypt**, **Active Directory (LDAP bind)**, or **hybrid** per user (`users.auth_type`). See [Active Directory (LDAP) authentication](#active-directory-ldap-authentication).
- Authentication is **session-based with form login** (`WebSecurityConfig`) for the web panel; mobile API uses **JWT** (`POST /api/auth/login`).
- Permissions are defined as **one authority per protected capability**: `PermissionCodes.code(method, path)`, e.g. `GET:/locations` or `POST:/log-sheets/{id}/complete`.
- Permission checks are enforced on controllers with `@PreAuthorize("hasAuthority('...')")`; `@EnableMethodSecurity` enables this mechanism.
- **Controller mappings vs DB rows:** many handlers reuse a parent authority — e.g. `GET …/export` and `GET …/options/…` use the same `GET:/…` list permission; `POST …/delete-bulk` uses `POST:/…/{id}/delete`; `POST /log-sheets/{id}/draft` uses `POST:/log-sheets/{id}/complete`; batch-import job cancel/errors reuse `GET` or `POST:/batch-import`. Only **new** authorities need a new `permissions` row.
- Permissions are grouped into categories: `general`, `admin`, `organization`, `master-data`, `operational`, `reports`, `api` (seeded in Flyway; baseline in `V1__initial_schema.sql`, later scripts may add more).

#### Adding a new endpoint (required — do not skip)

Every new **authority** that `@PreAuthorize` checks and that is not already seeded **must** get a matching `permissions` row. Permissions are **not** auto-discovered from controllers; they are created **manually** and applied **only through Flyway**.

Checklist when you introduce a **new** authority (new `METHOD:path` string):

1. Add a constant in `PermissionCodes` (`METHOD:path`).
2. Guard the handler(s) with `@PreAuthorize("hasAuthority('METHOD:/path')")`.
3. **Ship a Flyway migration** that `INSERT`s into `permissions` (code, name, category, http_method, endpoint_path) and, when needed, `role_permissions` for roles that should receive it (`ADMIN` is usually all permissions from the V1 cross-join; other roles need explicit grants).
4. Update security/role docs or tests if the matrix changes.

If the new URL can fairly reuse an existing authority (export/options/bulk-delete pattern), **do not** add a duplicate permission — reuse the parent code in `@PreAuthorize`.

Do **not** insert permissions only via the admin UI, ad-hoc SQL outside Flyway, or application startup code. For **already-migrated** databases add a new numbered script (e.g. `V5__add_custom_sheet_permissions.sql` — the next free number); fold into V1 only for greenfield when explicitly consolidating.

- **Unit-scoped access control** is additionally enforced in the service layer via `OperationalUnitScopeService` (supervisor/operator ↔ operational-unit assignments in `unit_supervisors` / `unit_operators`).
- After login every user lands on the first page they may actually open. `SecurityUtils.homePath()` decides it from the **authority** `GET:/`, never from a role or a scope — so the answer cannot drift from what the page requires. Since **V16** that means `ADMIN`, `HIGH_USER` **and `SUPERVISOR`** land on the dashboard; `SENIOR_OPERATOR` and `OPERATOR` land on **My Inbox** (`/my-inbox`). The navbar brand and every breadcrumb's «خانه» step follow the same answer.
- Mobile REST APIs (`/api/**`) are exempt from CSRF; authentication/access errors are returned as JSON via `ApiAuthenticationEntryPoint` / `ApiAccessDeniedHandler`.

### Login-attempt throttle

`AppAuthenticationProvider` is the single funnel both `POST /api/auth/login` and the web `/login` form go through (all three `auth_type`s — LOCAL/ACTIVE_DIRECTORY/HYBRID) — both chains share one explicit, no-parent `AuthenticationManager` bean (`WebSecurityConfig`) so a failed attempt is checked exactly once regardless of entry point. `LoginAttemptService` (in-memory, per-instance — same non-persistent pattern as `SessionRegistryImpl`/`WebSessionMetadataStore`) tracks failed attempts per **(normalized, lower-cased username, client address)** and per username alone, and locks for a configurable window after too many failures (issue B-06):

| Property | Environment variable | Default |
|---|---|---|
| `app.auth.login-attempt.max-attempts` | `APP_AUTH_LOGIN_ATTEMPT_MAX_ATTEMPTS` | `5` |
| `app.auth.login-attempt.lock-minutes` | `APP_AUTH_LOGIN_ATTEMPT_LOCK_MINUTES` | `15` |
| `app.auth.login-attempt.max-attempts-per-username` | `APP_AUTH_LOGIN_ATTEMPT_MAX_ATTEMPTS_PER_USERNAME` | `50` |
| `app.auth.login-attempt.max-tracked` | `APP_AUTH_LOGIN_ATTEMPT_MAX_TRACKED` | `10000` |

`max-attempts` applies to one username from one client address, so a caller can lock a name only for itself; `max-attempts-per-username` is the ceiling for all addresses together. The address is the one `ClientAddressResolver` vouches for: `X-Forwarded-For` only from `app.security.trusted-proxies` (`APP_SECURITY_TRUSTED_PROXIES`, default loopback; the Docker image adds its bridge range). A username nobody holds is counted and locked exactly like a real one, so a lock no longer tells real usernames from invented ones, and each counter map holds at most `max-tracked` entries.

The lock is checked **before** any password verification — including before the LDAP bind for `ACTIVE_DIRECTORY`/`HYBRID` users. This matters beyond ordinary brute-force protection: without it, an attacker who only knows a real employee's **username** could repeatedly submit wrong passwords through this app to trip Active Directory's own account-lockout policy against that employee — a denial-of-service that doesn't require guessing the password at all. Once locked, the username is rejected (`LockedException` → Persian message via `ErrorTranslator`) even if the correct password is supplied, until the window elapses; a successful login resets the counter.

`POST /api/auth/login` always returns the specific translated message in its JSON body. The web `/login` page shows the specific lockout message too (`LoginController` reads `WebAttributes.AUTHENTICATION_EXCEPTION` from the session) — but **only** for lockout; ordinary bad-credentials/disabled-account failures still show the generic "نام کاربری یا رمز عبور نادرست است." to avoid revealing account state to a caller who may not even own the username.

Resets on app restart (in-memory) and doesn't distinguish between LOCAL/AD failures — any 5 wrong attempts from one address in the window lock the username for that address regardless of auth type.

**Admin page `/login-attempts`** (sidebar → «تلاش‌های ورود ناموفق», `ADMIN` only, `LoginAttemptWebController`) lists:
- **Locked users** — the address each lock comes from («همهٔ نشانی‌ها», "all addresses", for the per-username ceiling), failure count, last attempt time, remaining lock time, and a manual **unlock** button (`POST /login-attempts/{username}/unlock`) that clears the name from every address.
- **Near-lockout users** — anyone with recent failures below the threshold, informational only (no action).

Lock state is always recomputed from the clock at read time rather than cached, so the unlock button is safe to click at any time — including after the lock already expired naturally in the time between page load and click; either way it's a plain, idempotent removal from the in-memory tracker, and the username goes back to a clean state (no lingering partial count).

### Mobile API sessions (stateful JWT)

Mobile tokens are signed JWTs **and** are tracked server-side in `api_sessions`, so a valid signature alone is not enough to authenticate a request.

**The token says who, never what.** It carries `sub`, `uid` and `jti` and nothing else — no roles, no permissions, not even the user's name. Every request resolves the `uid` to that user's current roles and permissions in the database. Two things follow: a permission or role change is in force on the device's **next request** rather than when the token expires, and a `perms` claim added to a token by anybody holding the signing key is simply ignored.

| Behaviour | How it works |
|---|---|
| Session record | `POST /api/auth/login` mints a token carrying a unique `jti` and inserts a row with username, optional `deviceLabel` (from the login payload), `User-Agent`, and client IP (`X-Forwarded-For` first entry when present). |
| **One device per user** | Registering a new session revokes every other live session of that user with reason `SUPERSEDED`. A second tablet login logs the first one out. |
| **The session belongs to a user** | A token is accepted only when its `jti` row's `user_id` equals the token's `uid`. Without that pairing, a valid login of any account could be re-signed as any other. |
| Authorities | Read from the database per request (`ApiTokenAuthenticator` → `AppUserDetailsService.loadById`), never from the token. A deleted or deactivated user is refused even if their session row somehow survived. |
| Revocation | A token is accepted only while its `jti` row has `revoked_at IS NULL` and `expires_at` in the future, so an admin revoke takes effect on the device's **next** request. A forged `exp` cannot outlive the row. |
| Token lifetime | Admin-only, from **Settings → JWT expiry minutes** (`app_settings['auth.jwt.expiry_minutes']`, default 480, range 5–10080). Existing tokens keep the lifetime they were issued with. |
| Activity tracking | `last_seen_at` is refreshed at most once per minute per session (`ApiSessionService.LAST_SEEN_THROTTLE_MS`) so syncing does not cause a write per request. |

The client is unaffected by any of this: the PWA reads roles and permissions from the **login response body**, and never decodes the token.

**No fleet-wide re-login is needed on upgrade.** Tokens minted before the claims were removed still carry `uid` and `jti`, which is everything the new path reads; their `roles` and `perms` are ignored rather than rejected, so a tablet mid-round keeps working and simply starts getting its authorities from the database. (`JwtForgeryIntegrationTest.aTokenStillCarryingTheOldClaimsKeepsWorking` pins this.) Tokens older still — from before `jti` existed — remain rejected, as they always were.

Admin page **`/api-sessions`** (sidebar → «نشست‌های اپ موبایل», `ADMIN` only) lists sessions with device, IP, login/expiry/last-activity times and status, filters active vs. all, searches by username/device/IP, and offers per-session revoke plus "revoke every session of this user". Under the device it shows «نسخهٔ برنامه» ("app version"), the build the tablet sent with its last backlog report (V52). A tablet absent there runs a build older than the field. Since a downloaded build waits for the operator to accept it, this is where to see who has not.

Endpoints: `GET:/api-sessions`, `POST:/api-sessions/{id}/revoke`, `POST:/api-sessions/revoke-user/{userId}` (seeded for `ADMIN` in V2).

**Offline caveat:** revocation is only observed once the device reaches the server. An offline tablet keeps working from its local cache and finds out at the next sync (HTTP 401) — expected for an offline-first client, so the PWA must treat a 401 during sync as "log in again". Tokens issued before this feature carry no `jti` and are rejected, meaning every mobile client must re-login once after the upgrade.

**Cost:** three indexed reads per API request (the user row, their role codes, their permission codes) on top of the session lookup. **Measured, not estimated** — against the running server on a development machine, `GET /api/log-sheets/inbox` holds a median of 34 ms at 4 concurrent callers (106 req/s) and 73 ms at 16 (**200 req/s**, p95 123 ms). The fleet arithmetic is ~50 tablets on a 30-second sync timer with a handful of calls each, i.e. **about 7 req/s at peak** — roughly thirty times under what one laptop sustains.

Not cached, deliberately. A cache would put "I have removed their access" back into the future by however long the cache lives, which is the sentence this change exists to make true. If the read cost ever does matter, the number to measure first is requests per second against Postgres, not this class.

### Device enrolment (which handheld may use the mobile app)

**Off by default** (`auth.device_enrollment.enabled`, Settings → «ثبت دستگاه‌های موبایل»). Off means *inert*: logins, sessions and every endpoint behave exactly as before. On, a mobile login must also come from an **enrolled device** — the password says who, the device says which, and both are required.

| | |
|---|---|
| **Enrolling a tablet** | Its login is refused with «این دستگاه برای ورود ثبت نشده است». The tablet makes a key it can never export, asks to be enrolled and shows a **request number**. An approver opens **`/devices`** (sidebar → «دستگاه‌های موبایل»), finds the number and presses «صدور کد». The eight-digit code is read to whoever is at the tablet — at the desk or on the phone — and typed there; Persian digits and spaces are fine. The code works **only on the tablet that made the request**, lasts 10 minutes, allows five wrong tries, and is shown once. |
| **Logging in afterwards** | Automatic: the tablet signs a fresh server nonce with its key on every login. One extra request per login, only for an enrolled tablet. |
| **Who may approve** | Whoever holds `POST:/devices/{id}/code` — ADMIN by default. Grant it to the shift supervisor's role from **Roles** if nights have no administrator. |
| **Revoking** | «لغو مجوز دستگاه» on `/devices` opens a confirmation page (`/devices/{id}/revoke`) that shows how many rounds the tablet last reported it has **not delivered**. Every session on that tablet ends at its next request, and nobody logs in on it again with any password. To use it again it must be enrolled from scratch. Revoking alone deletes nothing on the tablet. |
| **Wiping a tablet (V28)** | «لغو مجوز و پاک‌سازی تبلت» on the same page — or «دستور پاک‌سازی» later, on a device already revoked — orders the tablet to **delete everything the app holds**: rounds, readings, photos, audio, video, signatures, NFC fault reports, reference lists, the session. It happens the next time the tablet reaches the server, before the app opens anything; the tablet then confirms with its own key, and the device list shows «دستور پاک‌سازی — در انتظار اتصال تبلت» → «به تبلت ابلاغ شد» → «پاک‌سازی تأیید شد». **Rounds the tablet had not delivered are lost for good** — the page says how many and suggests letting the tablet deliver first. An order may be withdrawn until the tablet receives it. Permissions `POST:/devices/{id}/wipe` and `…/wipe/cancel`, ADMIN by default. Reaches only a tablet that was enrolled and connects again; a tablet that never comes back is protected by Android's encryption and screen lock alone. **With enrolment switched off** a revoke does not end a session opened while the switch was off; the signed-in tablet then finds the order through its own check, **within 30 minutes of being online**. With the switch off a plain revoke (no wipe) stops no login — the panel says so on the revoke page. |
| **A flood of requests** | «رد همه» in the header of «درخواست‌های در انتظار» turns down every request still waiting at once (V27, permission `POST:/devices/pending/reject`, ADMIN by default). The request endpoint is public and capped at 50 waiting requests, so junk requests could otherwise keep real tablets out for half an hour; a real tablet that was swept up simply asks again. |
| **Turning it on** | Never interrupts a running session — each tablet enrols at its **next** login. Turn it on while an approver is reachable. |
| **A device belongs to no user** | Shared tablets keep working: any active user logs in on an enrolled device with their own password. Revoking a *session* or deactivating a *user* is unchanged and unrelated. |

The full design — what is trusted, the races and what closes them, and what it does **not** protect against — is [security.md §3c](docs/security.md#3c-device-enrolment--which-handheld-may-use-the-mobile-app).

### Tablet register (the item, apart from the credential)

**`/tablets`** (sidebar → «تبلت‌ها») is the physical tablet: type, manufacturer, model, serial, SIM serial and IMEIs when it has a SIM, whether it is used as a PWA or an APK and the APK version when it is, the operational unit and the person it was handed to, and its lifecycle (یدکی، در خدمت، تعمیر، بازنشسته). A tablet that is در خدمت must name a unit. The inventory tag is chosen once and is not edited afterwards. Rows are retired rather than deleted, so a tag is not reused.

This page does not approve a handheld for the app. When **ثبت دستگاه‌های موبایل** is on, someone who holds `POST:/tablets/{id}/link` can point the item at one **approved** row on `/devices`, or clear that link. The device list shows the inventory tag under the device name. Turning enrolment off refuses a new link and leaves an existing one visible. Linking, unlinking and transferring never revoke the credential and never order a wipe. The APK version is what an administrator typed; the tablet does not report it.

Whoever may open `/devices` may open `/tablets`. The four permissions stay separate. A unit-scoped user sees the tablets of the units they can access, and not a spare that has no unit.

### A tablet that cannot reach the server (V28)

**Off by default** (Settings → «قفل نشست آفلاین روی تبلت»: `device.offline_session_limit_enabled`, `device.offline_session_limit_hours`, 8–720, default 72). Offline, a signed-in tablet keeps its session on purpose — an operator in a dead zone is never thrown out mid-round. Switched on, a tablet that has had **no answer from the server** for that many hours locks and asks for the password again, which needs the network; so does one whose clock reads earlier than the last answer (set back, or reset by a flat battery). **Nothing is deleted**: unsent rounds stay and are sent after the next sign-in. The tablet warns hours before (within 12 hours, or a quarter of the ceiling), shows the value under its own Settings, and never locks over an open asset form — the lock lands at the next navigation or the next start. See [security.md §8](docs/security.md).

**Ending a session at the token's expiry** (`V55`, issue R-13; off by default). For a tablet shared between shifts: switched on, the session also ends `device.offline_session_token_grace_minutes` (default 60) after the sign-in token expires, **offline too**, so the next shift cannot record readings under the previous operator's name. Set `auth.jwt.expiry_minutes` to a shift. Same lock, same rules: nothing is deleted.

### The tablet's clock (V28, issue B-17)

The tablet measures how far its clock is from the server's on every sign-in, bootstrap and inbox pull, and decides every deadline — and stamps every completion — on the server's clock as it measured it (its own Settings shows the difference). The server, for its part, refuses a completion time more than 5 minutes in its own future: it stores the time it received the round instead and keeps the tablet's claim. So a round finished on time on a tablet whose clock runs fast is **accepted**, not refused as late, and the round's page says «تبلت زمانی در آینده گزارش کرد …». A round that reached the server 72 hours or more after it was completed says so too. See [docs/log-sheets.md §6](docs/log-sheets.md#the-deadline-is-judged-on-when-the-work-was-done-not-when-it-arrived).

### Integration API keys (the fourth authentication surface)

`/integration/**` is a **third** security filter chain, at `@Order(0)`, ahead of the JWT chain.
It authenticates an `X-API-Key` header and nothing else: no user, no session, no JWT, no role.

The endpoints on it have **no permission row and must not have one** — a `METHOD:/path` authority
is granted to a role, and there is no user here for a role to describe. The gate is the chain
itself. The admin page that issues keys *is* gated normally, ADMIN only:

```
GET:/integration-keys                POST:/integration-keys
POST:/integration-keys/{id}/status   POST:/integration-keys/{id}/revoke
POST:/integration-keys/{id}/scope    (V20: which categories / statuses the key may read)
```

`SecurityUtils.currentUser()` returns `null` on this chain, and `isUnitScopedOnly()` answers
`true` (restricted) because the capability is absent — both fail in the safe direction.

See [Integration API for third-party systems](#integration-api-for-third-party-systems) for the
endpoints, and [docs/security.md §7](docs/security.md#7-the-fourth-authentication-surface--integration-api-keys)
for the full reasoning.

### Your own password

The key icon beside your name in the panel header opens `/account/password`. The current password is asked for again, and the new one must differ from it (at least 6 characters). An Active Directory account is told to change its password in the domain. An administrator still on the shipped bootstrap password (`admin123`) is sent here at sign-in and sees nothing else until it is changed, and the mobile app refuses that account with «رمز عبور این حساب هنوز رمز پیش‌فرض است…» ("this account still has the default password…"). See [docs/security.md](docs/security.md) §9 «Bootstrap admin».

### Web panel sessions (concurrency + admin control)

The browser panel gets the same control surface as mobile, built on Spring Security's standard **concurrent session control** rather than a database table:

| Behaviour | How it works |
|---|---|
| **One browser per user** | `maximumSessions(1)` on the web filter chain: a new form login expires the user's previous session (same "supersede" semantics as `api_sessions`). The old browser is redirected to `/login?expired` with an explanatory notice on its next request. |
| Idle timeout | `server.servlet.session.timeout=60m` (env-overridable via `SERVER_SERVLET_SESSION_TIMEOUT`). Only the web panel is affected — mobile is JWT-based. |
| Session registry | Spring's in-memory `SessionRegistryImpl` + `HttpSessionEventPublisher`. Deliberately **not** persisted: HTTP sessions are already non-persistent across restarts (`server.servlet.session.persistent=false`), so the registry matches the session store's lifetime. `AppUserDetails` implements `equals`/`hashCode` by username — required for the per-user session limit to work. |
| Login metadata | `WebSessionMetadataStore` (in-memory) records IP (`X-Forwarded-For` first entry when present), `User-Agent`, and login time from the form-login success handler; entries are dropped on session destruction. |

Admin page **`/web-sessions`** (sidebar → «نشست‌های وب», `ADMIN` only) lists live sessions with user, browser, IP, login and last-activity times, and expires individual sessions (`WebSessionService`). Rows are addressed by a **SHA-256 digest** of the session id — raw `JSESSIONID` values never reach the page, so the list cannot be used to hijack a session. The admin's own row shows a "current session" badge instead of an expire button.

Endpoints: `GET:/web-sessions`, `POST:/web-sessions/{key}/expire` (seeded for `ADMIN` in V3).

**Restart caveat:** the registry and metadata live in memory, so after an application restart the page starts empty; users simply log in again (sessions were invalidated by the restart anyway).

### Default system roles (5)

| Code | Persian name | Scope | Summary |
|---|---|---|---|
| `ADMIN` | مدیر سیستم | Global | Full access to every endpoint and every operational unit |
| `HIGH_USER` | کاربر ارشد | Unit-aware for templates | Everything except the `admin` category; may edit/delete log-sheet templates only within units they supervise |
| `SUPERVISOR` | سرپرست | Own units (+ sub-units) | Log-sheet supervision and mobile/web field work; templates are **read-only** — may view those of their own units but never create, edit, or delete |
| `SENIOR_OPERATOR` | اپراتور ارشد | Own units **only** | Like `OPERATOR`, plus web-based log-sheet completion |
| `OPERATOR` | اپراتور | Own units **only** | Claim/release and complete assigned work (mobile app; no web fill form) |

> Custom roles can be created in the panel, but the five roles above are **system roles** and cannot be deleted.

> **Roles are fully copyable.** Nothing in the application decides access from a role's *code*.
> Rules that are not about calling an endpoint — "sees the whole plant", "may complete a sheet
> they were not assigned", "may review a fault report" — are **capabilities**: `CAP:*` rows in
> `permissions` that a duplicated role inherits along with everything else. Before this they
> were `hasRole("ADMIN")`-style comparisons, so a copy of `ADMIN` carried all 123 permissions
> and was still refused. The five system roles behave exactly as they always did; what changed
> is that a copy of one now behaves the same way. See
> [docs/security.md](docs/security.md#3-capabilities--access-that-is-not-about-an-endpoint).
>
> **The five system roles are immutable** — name, description and permissions alike, and they
> cannot be deleted. They are the reference the seeds, the code and this document all describe,
> and editing one makes those three disagree silently. To customise, use **ساخت نقش مشابه**: the
> copy is an ordinary editable role, and it now genuinely behaves like the original.
>
> **The last active administrator cannot be deleted, deactivated, or stripped of the ADMIN
> role.** All three leave nobody able to administer users and roles, repairable only by editing
> the database by hand. Create a second administrator first, then the original is free. The rule
> follows the last *active admin*, not the account named `admin`, so renaming or retiring the
> bootstrap account is still allowed — but an inactive admin does not count as a fallback.

#### Building a custom role from an existing one

Ticking dozens of permission boxes from scratch is how access bugs get made, and the usual need
is a *variant* — "the same as `SUPERVISOR` but without template editing". The roles page has a
**ساخت نقش مشابه** action (`bi-files` icon) on every row: give the copy a new code and name and
it is created carrying **every permission of the source role**, ready to edit.

| Behaviour | Rule |
|---|---|
| Permissions | copied in full from the source |
| `system_role` flag | **never** copied — a copy of a system role is an ordinary, deletable role. Inheriting the flag would quietly create a second undeletable role |
| Description | inherited from the source when left blank; an explicit value wins |
| Users | **not** copied. Duplicating a role is about the shape of the access; silently granting it to everyone who held the original is the opposite of what someone building a narrower variant wants |
| Code | must be unique — rejected with a Persian message otherwise |

Endpoint: `POST /roles/{id}/duplicate`, guarded by the existing `POST:/roles` authority (if you
may create a role, you may create one by copying).

> **Unit hierarchy rule.** Supervision cascades **down**, operation does **not**.
> Supervising unit A also covers B, C and everything beneath them — a supervisor is responsible for the
> whole branch, so their log-sheet lists, claimable pool, team view and custom-log-sheet unit picker all
> span it. Operating unit A covers **only** A: operators of A and operators of B are separate teams that
> share a manager, so an operator of A never sees, claims, or is assigned B's work. Both rules live in
> `OperationalUnitScopeService` — `getSupervisorScopeUnitIds` expands downward, `isOperatorOf` does not,
> and `getAccessibleUnitIds` is the union of the two.
>
> A supervisor of A may therefore **take over and complete** work sitting in B or D personally, and may
> **assign** it — but only to that sub-unit's *own* operators: an operator of A is not eligible for B's work.
> The unit tree is cycle-guarded (`A → B → A` is rejected) because access control depends on it.

### `ADMIN` — مدیر سیستم

- **Permissions:** all seeded permissions (every category).
- **Web panel:** dashboard, users, roles, settings, audit logs, **batch Excel import**, operational units, all master data, log-sheet templates (full CRUD), log sheets, reports, records (if granted to custom roles; not in default supervisor/operator sets).
- **Operational scope:** no unit filter — sees and manages all units.
- **Typical use:** system administrator, initial bootstrap user (`admin` / `admin123`).

### `HIGH_USER` — کاربر ارشد (سرپرست ارشد)

- **Permissions:** every permission **except** the `admin` category:
  - ✅ `general` — dashboard (`GET:/`)
  - ✅ `organization` — operational units (+ Excel import/export, staff import)
  - ✅ `master-data` — locations, plant systems, main/sub functions, asset classes & fields, asset entries (+ Excel), **log-sheet templates (list, create, edit, delete)**
  - ✅ `operational` — log sheets (full lifecycle), my inbox, reports
  - ✅ `api` — `GET /api/bootstrap` (unit context), log-sheet inbox/bundle/batch, claim/release/assign/reassign, NFC lookup, legacy records batch
  - ❌ `admin` — users, roles, settings, audit retention UI, audit log viewer
  - ✅ Batch Excel import UI (`GET:/batch-import`, `POST:/batch-import`, `GET:/batch-import/jobs`) — granted explicitly (category is `admin`, but `HIGH_USER` receives these endpoints)
- **Service-layer rules (log-sheet templates):**
  - Sees only templates whose `operational_unit_id` is in a unit they **supervise** (including sub-units).
  - May create, edit, and delete templates within that supervised scope.
- **Log sheets:** not filtered by unit assignment in the same way as operators; list visibility follows `LogSheetAccessService` (non–unit-scoped for `HIGH_USER`).
- **Typical use:** plant/department lead who manages master data and templates for their area but not global user administration.

### `SUPERVISOR` — سرپرست

- **Web panel permissions:**
  - ✅ Log sheets: list, detail, manual generate from template, **custom (template-less) create with hand-picked assets**, claim, release, assign, reassign, extend deadline, takeover, web fill, web complete
  - ✅ My inbox (`GET:/my-inbox`)
  - ✅ Reports (`GET:/reports`)
  - ✅ Log-sheet templates: **view only** (`GET:/log-sheet-templates`) — limited to supervised units
  - ❌ Log-sheet templates: **no create, edit or delete.** `POST:/log-sheet-templates` is *not* seeded for this role, and `LogSheetTemplateService.canEditOrDelete()` allows only `ADMIN` / `HIGH_USER` — so granting the endpoint by hand would still be refused by the service
  - ✅ Dashboard (`GET:/`) — since **V16**, granted to whoever already holds `GET:/reports`. It is a periodic management dashboard per operational unit, narrowed to the supervisor's own units
  - ❌ Users, roles, settings, audit logs
  - ❌ Master data CRUD (locations, assets, asset classes, etc.) — not in default permission set
  - ❌ Operational units management
- **Mobile API:**
  - ✅ `GET /api/bootstrap`, `GET /api/log-sheets/inbox`, `GET /api/log-sheets/{id}/bundle`, `POST /api/log-sheets/batch`, `POST /api/log-sheets/progress`, `POST /api/sync/backlog`
  - ✅ Claim, release, assign, reassign on log sheets
  - ✅ `GET /api/operational-units/{unitId}/operators`, `GET /api/asset-entries/nfc/{nfcTagId}`
- **Service-layer rules:**
  - Log sheets and template lists are limited to units they **supervise** (and descendant units).
  - Supervisor-only actions (assign, reassign, release of `SUPERVISOR_ASSIGNED` sheets, takeover, extend) require `OperationalUnitScopeService.isSupervisorOf(user, unit)`.
  - Cannot create, edit or delete templates at all — enforced in `LogSheetTemplateService` even if the endpoint permission were granted by hand. (`assertCanManageUnit` does contain a per-unit rule for supervisors, but `canEditOrDelete()` rejects the role before it is reached; it exists so that relaxing the role rule later cannot silently skip the unit check.)
  - May create **custom log sheets** (`POST:/log-sheets/custom`) only for supervised units; selected assets must be **active** and within that unit’s hierarchy scope; assets may span multiple asset classes (multi-class field snapshot).
- **Typical use:** shift/line supervisor who runs daily rounds, assigns work, and creates one-off **custom** rounds for a subset of assets. Scheduled *templates* are defined for them by an `ADMIN` or `HIGH_USER`.

### `SENIOR_OPERATOR` — اپراتور ارشد

- **Permissions:** `OPERATOR` set **plus** web completion:
  - ✅ `GET:/log-sheets/{id}/fill`, `POST:/log-sheets/{id}/complete`
- **Also has:** log-sheet list/detail, claim, release, my inbox, mobile API (bootstrap, inbox, per-sheet bundle, batch sync, claim/release, NFC).
- **Does not have:** generate, custom create, assign, reassign, extend, takeover, reports, templates, master data, dashboard (`GET:/` — so «خانه» is their inbox).
- **Operational scope:** log sheets in units where the user is assigned as **operator** — that unit only, **never its sub-units**. (If the same user also has a supervisor link, that link brings its own branch; see the note below.)
- **Typical use:** experienced operator who may complete inspections in the **web UI** as well as the mobile app.

### `OPERATOR` — اپراتور

- **Web panel permissions:**
  - ✅ Log sheets: list, detail, claim, release
  - ✅ My inbox
  - ❌ Web fill/complete (`/log-sheets/{id}/fill`) — mobile completion only
  - ❌ Supervisor actions (generate, assign, reassign, extend, takeover)
  - ❌ Templates, master data, reports, dashboard (`GET:/`), admin pages
- **Mobile API:**
  - ✅ `GET /api/bootstrap`, `GET /api/log-sheets/inbox`, `GET /api/log-sheets/{id}/bundle`, `POST /api/log-sheets/batch`, `POST /api/log-sheets/progress`, `POST /api/sync/backlog`
  - ✅ Claim, release
  - ✅ NFC asset lookup
  - ❌ Assign / reassign (supervisor-only)
- **Operational scope:** units where the user is assigned as **operator** — that unit only, **not** its sub-units.
- **Typical use:** field operator performing NFC-based round inspections on a phone/tablet.

### Permission categories at a glance

| Category | Examples | Default roles with access |
|---|---|---|
| `general` | Dashboard `GET:/` | `ADMIN`, `HIGH_USER`, `SUPERVISOR` (V16 — derived from `GET:/reports`) |
| `admin` | Users, roles, settings, audit logs, **batch Excel import**, **integration API keys** | `ADMIN` (+ batch import for `HIGH_USER`) |
| `organization` | Operational units, staff import | `ADMIN`, `HIGH_USER` |
| `master-data` | Locations → assets, log-sheet templates | `ADMIN`, `HIGH_USER` (+ template **view only** for `SUPERVISOR` — its single `master-data` permission) |
| `operational` | Log sheets, my inbox | Role-specific (see above) |
| `reports` | `GET:/reports` | `ADMIN`, `HIGH_USER`, `SUPERVISOR` |
| `api` | `GET /api/bootstrap`, log-sheet inbox/bundle/batch, NFC | All field roles; exact endpoints per role |

### Extra service-layer rules (beyond endpoint permissions)

| Area | Rule |
|---|---|
| Log-sheet list/detail | `OPERATOR` / `SENIOR_OPERATOR` / `SUPERVISOR`: filtered to accessible units; `ADMIN` / `HIGH_USER`: global |
| Log-sheet assign / reassign / takeover / extend | Caller must be supervisor of the sheet's unit (or `ADMIN`) |
| Log-sheet template list | `ADMIN`: all units; `HIGH_USER` / `SUPERVISOR`: supervised units only |
| Log-sheet template create/edit/delete | `ADMIN` / `HIGH_USER` only, within supervised units for `HIGH_USER`. A `SUPERVISOR` is rejected by `LogSheetTemplateService.assertCanManageUnit` even if granted the endpoint permission. |
| Log-sheet template list | Every unit the user belongs to (a user may belong to several) — `visibleUnitIds()` |
| Custom log sheet create | `POST:/log-sheets/custom` — unit-scoped callers only for units they **supervise**; every selected asset must be **active** and inside that unit’s hierarchy; assets may span **multiple** asset classes |
| Void / unvoid submitted sheet | Admin or supervisor of the sheet's unit (`VOIDED` ↔ `SUBMITTED`); readings drop out of / return to parameter reports |
| Approve completed sheet | Admin or supervisor of the sheet's unit (V4 derives the grant from the `void` one, so a duplicated role inherits it); `SUBMITTED` → `APPROVED`, and reports count both as completed |
| **Unapprove** (withdraw an approval) | **System admin only, by default** — V8 revoked it from every other role. An administrator may grant it onward, and that needs **two** grants: the permission **and** `CAP:SUPERVISE_ANY_UNIT` or a real supervisor relationship, because a second layer asks about the relationship (AGENTS.md #161) |
| Reopen submitted sheet | Admin or supervisor of the sheet's unit — new future deadline; returns to editable open status |
| Web completion | `SENIOR_OPERATOR`, `SUPERVISOR`, `HIGH_USER`, `ADMIN` (not plain `OPERATOR`) |

The canonical permission matrix is defined in Flyway (`permissions` + `role_permissions` inserts — baseline in `V1__initial_schema.sql`, plus any later `V*__*.sql` permission seeds). Custom roles can be composed in the **Roles** page by toggling individual endpoint permissions.

---

## Active Directory (LDAP) authentication

Users must **exist in the application database** before they can log in. Active Directory is used only to verify the password at login; roles, permissions, and unit assignments are always resolved from PostgreSQL.

### Per-user `auth_type`

| Value | Login behaviour |
|---|---|
| `LOCAL` | BCrypt password hash stored in `users.password_hash` |
| `ACTIVE_DIRECTORY` | LDAP simple bind as `username@domain` with the password entered at login |
| `HYBRID` | Try local BCrypt first; if that fails, try AD bind |

### Username format

- The user signs in with the **short username only** (e.g. `a.saljooghi`).
- The database stores the same short username in `users.username`.
- The application appends `@domain` only for the LDAP bind (e.g. `a.saljooghi@site.hnp`).
- No separate LDAP service account is required — the user's own credentials are used for bind.

### `url` vs `domain` (two different settings)

| Property | Purpose | Example |
|---|---|---|
| `app.auth.ldap.url` | **Where** to connect — one or more controllers, separated by spaces or commas | `ldaps://dc01.site.hnp:636 ldaps://dc02.site.hnp:636` |
| `app.auth.ldap.domain` | **UPN suffix** appended to username for bind | `site.hnp` → bind as `user@site.hnp` |

These are independent: `url` is the server address (like `LDAP://dc.site.hnp:636` in PowerShell); `domain` is the account suffix (like `a.saljooghi@site.hnp` in PowerShell). If bind works in PowerShell with `@site.hnp` but fails in the app, check that `app.auth.ldap.domain` matches the UPN suffix, not a different DNS name such as `site.local`.

### Several domain controllers

`url` is a **fail-over list**: JNDI tries each server in order until one connects. A controller whose port is closed is skipped in the time a refused connection takes; one that is down but not refusing — a black hole — is abandoned after `app.auth.ldap.timeout-ms` (default 5 s) instead of the operating system's TCP timeout. That single number also bounds how long a controller may take to *answer* the bind: JNDI applies its connect timeout to the initial bind, so there is deliberately no separate read timeout to configure. List the controllers themselves rather than a balancer name in front of them (see the hostname check below), put the ones most likely to be up first, and never mix `ldap://` into an `ldaps://` list — the TLS settings are not applied to a mixed list at all, and every login that fails over to the plaintext entry sends the password in the clear.

### Self-signed LDAPS certificates — three ways, in order of preference

Domain controllers usually carry a certificate the JVM does not know. The bind then fails with a TLS handshake error that names nothing useful (`Connection to LDAP server failed`), and every user is refused. The connection shape is the same one the file-management application settled on against the same kind of domain, so one procedure serves both.

**1. Pin the controllers' certificates (recommended).** Export each controller's certificate — or the internal CA that issued them, which survives renewals — into one PKCS12 beside the jar and point the application at it:

```properties
app.auth.ldap.trust-self-signed=false
app.auth.ldap.truststore=D:\logsheet\config\ad-truststore.p12
app.auth.ldap.truststore-password=<password>
app.auth.ldap.truststore-type=PKCS12
```

TLS then trusts *those* servers and no other, whatever name was used to reach them — a pin — and the JVM's own `cacerts` is untouched. A truststore that cannot be read fails the boot and names the file. The export commands are in [deployment.md](docs/deployment.md#active-directory-behind-a-load-balancer-with-self-signed-certificates).

**2. A balancer name or a bare IP in `url`.** The JVM checks that the host in the URL appears on the certificate, and `ldaps://site.hnp:636` or `ldaps://172.29.76.9:636` never does. `app.auth.ldap.verify-hostname=false` switches that check off and *only* that check: with a pinned truststore, the handshake still proves which server answered. Without a truststore (or `trust-self-signed`) the switch is **refused at start-up** — a name check is the only check left then, and turning it off would leave none. JNDI reads this switch once, at start-up, so changing it needs a restart.

**3. Verify nothing.** `app.auth.ldap.trust-self-signed=true` accepts any certificate and any name (it also disables the hostname check — the JDK enforces that even through a trust-everything factory, which is why the flag used to look inert against a bare IP). The connection is encrypted, but to whoever answered: a machine on the path pretending to be a controller reads every password. It is the setting the repository ships with so a first run works, the readiness check reports it at every boot, and a truststore is one export command away. Applies to `ldaps://` only; on `ldap://` there is no certificate and the flag is inert.

### When the directory is down

`HYBRID` accounts check the **local password first** and only contact the directory when it does not match — so a correct local password signs in through an outage without the directory ever being asked. Give every administrator a HYBRID account with a real local password. When the directory does have to be asked and cannot be (unreachable, timed out, TLS failed, or `enabled=false`), the login is refused with «سرویس اکتیو دایرکتوری در دسترس نیست…» rather than «رمز عبور اشتباه» — on the login page and as the 401 body of `/api/auth/login` — and an `ACTIVE_DIRECTORY` account is **not** charged a failed attempt for it. A HYBRID account whose local password was wrong gets the same message and **is** charged, because a local hash was tested. The distinction the log draws: `Active Directory refused … : wrong password (data 52e)` at WARN (the directory answered; its `data` sub-code is decoded — `533` disabled, `775` locked out, `532` password expired, …) versus `Active Directory is unreachable via … — local passwords still work` at ERROR.

### Example configuration

```properties
app.auth.ldap.enabled=true
app.auth.ldap.url=ldaps://dc01.site.hnp:636 ldaps://dc02.site.hnp:636
app.auth.ldap.domain=site.hnp
app.auth.ldap.timeout-ms=5000
app.auth.ldap.trust-self-signed=false
app.auth.ldap.truststore=D:\logsheet\config\ad-truststore.p12
app.auth.ldap.truststore-password=<password>
app.auth.ldap.verify-hostname=true
```

The start-up log then says what was configured, so it can be checked without a login attempt:

```
Active Directory TLS trust: D:\logsheet\config\ad-truststore.p12 (PKCS12)
Active Directory authentication: domain=site.hnp, servers=ldaps://dc01.site.hnp:636 ldaps://dc02.site.hnp:636, timeout 5000 ms per controller, trust=pinned to D:\logsheet\config\ad-truststore.p12
```

### Verify AD bind from Windows (PowerShell)

```powershell
$ldap = New-Object System.DirectoryServices.DirectoryEntry(
  "LDAP://dc.site.hnp:636",
  "a.saljooghi@site.hnp",
  "YourPassword",
  [System.DirectoryServices.AuthenticationTypes]::SecureSocketsLayer
)
$ldap.RefreshCache()
```

If this succeeds but the app fails, compare `url` and `domain` with the values above. Enable debug logging temporarily:

```properties
logging.level.com.hnp.backendofflinefirst.security.LdapAuthenticationService=DEBUG
```

Failed binds are also logged at WARN with the principal and server URL.

---

## Log-Sheet Lifecycle

A log sheet is a unit of work generated from a template — manually or on schedule — **or created as a custom (template-less) sheet with a hand-picked asset set**, and progresses through the following states (`LogSheetStatus`):

```
PENDING  ──►  ASSIGNED  ──►  IN_PROGRESS  ──►  SUBMITTED  ──►  APPROVED
   │              │               │              (awaiting      (signed off;
   │              │               │               review)        unapprove → SUBMITTED)
   └──────────────┴───────────────┴────────► EXPIRED   (terminal, if past due)
                                              CANCELLED (terminal, manual cancel)
```

- **PENDING**: generated, sitting in the unit pool, no assignee.
- **ASSIGNED**: a supervisor assigned it to an operator (in their inbox), not yet started.
- **IN_PROGRESS**: an operator claimed/started it.
- **SUBMITTED**: completed and **awaiting review**; included in parameter reports.
- **APPROVED**: a supervisor read the completed round and accepted it. Included in reports exactly as `SUBMITTED` is — approval is a review laid on top of completion, not a different kind of it. The approver **may** be the same person who completed it.
- **VOIDED**: soft-invalidated after submit (data kept); **excluded** from parameter reports; restorable only to `SUBMITTED`.
- **EXPIRED / CANCELLED**: other terminal states (`CANCELLED` reserved; not used for post-submit void).

> **Anything asking "was this round completed?" means two statuses.** Use
> `LogSheetStatus.COMPLETED_STATUSES` / `isCompleted()`, never `== SUBMITTED`;
> `CompletedStatusConditionTest` fails the build otherwise. A report that named only `SUBMITTED`
> would show a unit's compliance **falling as its work got reviewed**, silently. See
> [docs/log-sheets.md](docs/log-sheets.md#approval--the-review-step-after-completion).

### Void / restore / reopen (web)

| Action | From → To | Who | Endpoint |
|---|---|---|---|
| Void | `SUBMITTED` → `VOIDED` | System admin or supervisor of the sheet's unit | `POST:/log-sheets/{id}/void` |
| Unvoid | `VOIDED` → `SUBMITTED` | same | `POST:/log-sheets/{id}/unvoid` |
| Reopen | `SUBMITTED` → `IN_PROGRESS`/`PENDING` + new `dueAt` (future/2-year window enforced) | same | `POST:/log-sheets/{id}/reopen` (web bookmark alias: `POST /log-sheets/{id}/admin-reopen`, same authority) |
| Approve | `SUBMITTED` → `APPROVED` | same | `POST:/log-sheets/{id}/approve` |
| Unapprove | `APPROVED` → `SUBMITTED` | **system admin only by default** (V8) | `POST:/log-sheets/{id}/unapprove` |
| Accept a kept submission (V79) | `SUBMITTED` / `VOIDED` / `EXPIRED` / `CANCELLED` / `PENDING` → `SUBMITTED` | supervisor of the unit, with a reason | `POST:/log-sheets/{id}/void-submissions/{voidId}/accept` |
| Decide one asset's reading (V87, V88) | stays `SUBMITTED` | supervisor of the unit, with a reason; writing a value is ADMIN's by default | `POST:/log-sheets/{id}/entries/{entryId}/readings/take`, `/restore`, `/reject`, `/correct` |

Void preserves entry `formData` and completion timestamps. Reopen clears completion timestamps so the sheet can be edited again (voided sheets must be unvoided first).

**An approved round's attachments are frozen too.** `DELETE /api/attachments/{id}` answers **409** on an `APPROVED` sheet — removing a photograph from a round a supervisor has signed off would empty the sign-off of the evidence it was given for, and leave the approval standing. Withdrawing the approval makes the deletion possible again, which is the point: it is a recorded act with its own permission. **Uploads stay allowed on every status**, deliberately — a tablet that was offline when the round was approved still holds photographs taken during it, and the server cannot tell those from one taken this minute, because the device's capture time is never sent. Losing real evidence to protect a record from an addition is the worse trade; the per-field ceiling still applies. Every other status (`SUBMITTED` included, since a delivered round is still under review) keeps deletion open.

**Approval is one door in and one door out.** `void`, `reopen` and `extend` all **refuse** an `APPROVED` sheet — its approval must be withdrawn first, so the history records who withdrew the sign-off and why. `approved_at` / `approved_by_user_id` are set and cleared with the status. The two endpoints have their own permissions: V4 granted both to whoever may already **void** a completed round (derived from that grant, so a duplicated role inherits them), and **V8 then revoked `/unapprove` from every role but `ADMIN`**. Approving stays with the supervisor who reviews the round; only the way back is the administrator's. Read together with the sentence above, that means **a supervisor who approves a round by mistake cannot void, reopen or extend it either** — it is frozen until an administrator withdraws the approval, and the approve dialog now warns before the button rather than after.

A tablet that has been offline since before an approval cannot overwrite it: `COMPLETABLE_STATUSES` excludes `APPROVED`, so its payload is preserved as a **void submission** instead.

**PWA:** `APPROVED` is treated exactly as `SUBMITTED` (`isCompletedServerStatus`). The inbox never lists it, and a local draft for an approved round is resolved rather than left editable — an unhandled status would have left it alive, and the operator's later submission would have been voided as superseded with nothing to show for it.

### Filling a sheet in the web panel

`GET /log-sheets/{id}/fill` shows one card per asset. **The card is read-only**: it lists every parameter of the asset's class with the value that is stored, and «ثبت نشده» for the ones nobody has answered. Editing happens in a dialog, opened per asset by a button reading «تکمیل» while the asset is empty and «ویرایش» once it holds a reading.

**Confirming the dialog saves that asset immediately** — a round of forty-seven assets is forty-seven small saves, not one submission held in the browser until the end, so closing the tab costs at most the asset currently open. The card's summary is then re-fetched from the server, so what is on screen is always what is stored.

**Clearing a value clears it** — including the case where every parameter on the asset is a
multiselect and all of them are deselected. That used to report success and write nothing, because
an emptied multiselect posts no parameter at all and the request became indistinguishable from one
that never mentioned the asset. The dialog now states which asset it is submitting, so an empty
one is a real instruction rather than an absence. The clear is recorded as history like any other
replacement, and the card's summary shows «ثبت نشده» straight away.

**A file is part of the reading the moment it is chosen.** Photographs, voice notes and video upload on selection — they are too large to travel with the form — and the reading now records the file in the same breath. Closing the dialog afterwards does not undo it, which is why that button says «بستن» rather than «انصراف», and deleting a file removes it from the reading as well as from the disk. Previously a photograph could be stored and yet appear nowhere on the sheet, because only the dialog's save button wrote the link between the two.

**Correcting a value that already had one records history**, exactly as every other route does: the previous reading appears under «مقادیر پیشین» on the detail page with its author, timestamp and «وب» as the source. Filling an empty parameter for the first time records none — a revision means something was replaced.

«تأیید نهایی» completes the sheet from what was saved. Required-field validation still runs across every asset on the sheet, not only the ones touched in this session.

### Sheet notes (web only)

Optional `log_sheets.notes` (max 4000 chars), edited on the web fill page and saved by its «ذخیره توضیحات» button — the only thing that button now writes, since readings save themselves. Shown on the detail page. Not part of the mobile bundle / PWA UI.

### Custom (template-less) log sheets

One-off rounds for a **selected subset of assets** in an operational unit, without creating/using a `log_sheet_templates` row.

| Aspect | Behaviour |
|---|---|
| Service | `CustomLogSheetService.createCustom` |
| Web UI | Log sheets list (`/log-sheets`) → green **«لاگ‌شیت سفارشی»** modal (`POST:/log-sheets/custom`) |
| Unit picker | Typeahead search `GET:/log-sheets/options/units?q=&limit=` (not a full unit dump); scoped the same as the hierarchy rule below — supervisors get their supervised branch, ADMIN/HIGH_USER get every unit |
| Asset picker | Typeahead search `GET:/log-sheets/options/assets?unitId=&q=&limit=` (debounced, capped; not a full unit dump) |
| Permissions | `POST:/log-sheets/custom`, `GET:/log-sheets/options/units`, `GET:/log-sheets/options/assets` — seeded for `ADMIN`, `HIGH_USER`, `SUPERVISOR` (all three seeded in `V1__initial_schema.sql`) |
| Unit scope | Unit-scoped supervisors may only create for units they supervise; assets must be **active** and visible in that unit |
| Template | `template_id = null`; display name stored in `template_name`; `scope_summary` usually null |
| Classes | Selected assets **may span multiple asset classes**; `field_definitions_snapshot` captures fields for **all** those classes |
| Due date | UI marks **مهلت تکمیل** as required; service still rejects a due date outside the future/2-year window when one is supplied — see [User-submitted date validation](#user-submitted-date-validation) |
| Lifecycle | Created as `PENDING` + `origin = MANUAL`, then same claim / assign / complete / expire flow as template-generated sheets |
| Mobile / PWA | No client change required — `GET /api/log-sheets/{id}/bundle` already returns multi-class entries + field definitions; null `templateId` is fine |

Unlike template generation, there is **no hierarchy scope walk** and **no class filter from a template**: the asset set is exactly what the supervisor selected.

### Replacing an asset on a sub-function

A sub-function is a **slot in the plant**, not a piece of equipment. When a pump breaks it is
deactivated and its replacement is attached to the very same sub-function, so the slot keeps its
history and operators keep scanning the same tag.

| Rule | Where |
|---|---|
| At most **one ACTIVE** asset per sub-function | `ux_asset_entries_active_sub_function` (partial unique index, `WHERE active`) + `MasterDataUniquenessValidator.validateAssetSubFunction(id, subFunctionId, active)` |
| **Any number of INACTIVE** assets may share one sub-function | the index is partial, and the validator returns early for an inactive candidate |
| Deactivating **releases** an NFC tag inherited from the sub-function | `AssetEntryService.applyNfcInheritance` |
| A tag the asset owns itself is **kept** on deactivation | same method — it is physically on that equipment |
| Re-activating a retired asset is **rejected** while a successor is active | same validator, now with `active = true` |

The NFC release matters because an asset created without an explicit tag inherits the
sub-function's `tag` (fallback: its `code`), and `nfc_tag_id` is globally unique. If the retired
asset kept that value, its replacement — which inherits the identical value — would collide on
`ux_asset_entries_nfc_tag_id_lower` and could not be created at all. So on deactivation the tag is
cleared **only when it equals the sub-function's tag or code**; anything else is a tag belonging to
that specific piece of equipment and stays with it.

Excel import follows the same rule: only active rows compete for a sub-function, so one sheet may
carry several retired assets that all sat on the same slot over time
(`validateAssetSubFunctionForImport(..., active, ...)`).

### Why an action was taken (comments)

The action history has always recorded *what* happened and *who* did it. The five supervisor-driven
lifecycle actions can now also record *why*, because "cancelled" alone doesn't tell a later reader
whether the unit was down for maintenance or someone mis-clicked. The comment is optional except
for «لغو کار» and, since 2026-12-31, «ابطال», where a reason is **required**: a cancelled round does not count as a failure in
«نرخ تحقق», so it must say why it was called off, and a voided one is finished work thrown away:

| Action | Endpoint | Modal |
|---|---|---|
| تمدید مهلت / باز کردن مجدد (منقضی یا لغو‌شده) | `POST /log-sheets/{id}/extend` | `#extendModal` (new deadline **required** + comment optional) |
| لغو کار | `POST /log-sheets/{id}/cancel` | `#cancelModal` (reason **required**) |
| ابطال | `POST /log-sheets/{id}/void` | `#voidModal` (reason **required**) |
| لغو ابطال | `POST /log-sheets/{id}/unvoid` | `#unvoidModal` |
| باز کردن مجدد (تکمیل‌شده) | `POST /log-sheets/{id}/reopen` | `#reopenModal` (new deadline **required** + comment optional) |
| تأیید | `POST /log-sheets/{id}/approve` | `#approveModal` |
| لغو تأیید | `POST /log-sheets/{id}/unapprove` | `#unapproveModal` |

The remaining actions (GENERATE, CLAIM, RELEASE, ASSIGN, REASSIGN, TAKEOVER, COMPLETE, SUBMIT,
EXPIRE, SUPERSEDE) take no comment — they are either automatic or already fully described by their
from/to fields.

**A deadline change says what it changed.** `extend` and `reopen` both move `due_at`, and the
comment used to hold only what the supervisor typed — so the history said a deadline had been
extended but not *from what, to what*. The comment's **first line** now carries it and the
supervisor's own text starts on the next:

```
مهلت تکمیل از ۱۴۰۴/۰۶/۰۴ ۰۸:۰۰ به ۱۴۰۴/۰۶/۰۴ ۱۴:۰۰ تغییر کرد.
اپراتور در شیفت بعدی ادامه می‌دهد.
```

A sheet that had no deadline at all reads «مهلت تکمیل تعیین شد: …» instead. **No new column** —
`comment` already exists, already renders and already exports; the combined text is truncated to
`LogSheetActionLog.MAX_COMMENT_LENGTH` so a very long explanation costs its own tail, not the
header.

**The comment is always optional.** Blank input is normalized to `null` and the action completes
exactly as before — nothing about the lifecycle depends on it. An over-long comment (> 1000 chars)
is **rejected**, not truncated, so a half-sentence can never masquerade as a complete reason; the
textarea carries a matching `maxlength`, so the server check is a backstop rather than the primary
gate. Validation runs *before* the sheet is loaded or permissions are checked, so a bad comment
cannot leave a partially-applied action behind.

Storage is one nullable `log_sheet_action_log.comment` column (V1) and the field is
**action-agnostic** — `LogSheetActionLogger.record(...)` has a 9-arg overload taking the comment and
an 8-arg one that passes `null`, so the ~14 comment-less action call sites are untouched and wiring a
further action needs no migration. Comments render in the history timeline under the action they
belong to.

All five moved from a browser `confirm()` (and, for extend/reopen, a cramped inline date field) to
Bootstrap modals that state the consequence, offer the comment box with a live character counter, and
keep the original button colour/icon.

**Tests:** the comment cases in `LogSheetAssignmentServiceTest` (recorded for each of the five,
trimmed, blank → null, over-limit rejected with no side effect, exactly-at-limit accepted) and
`LogSheetVoidAndNotesIntegrationTest` (persisted through real PostgreSQL, including a
void → unvoid → reopen chain where each row keeps its own explanation; comment-less actions still
write `null`).

### NFC tag id vs NFC serial

An asset carries **two** distinct NFC values. They look similar and are stored side by side, so the
difference is worth being explicit about — conflating them breaks equipment replacement.

| | `nfc_tag_id` | `nfc_serial` |
|---|---|---|
| What it is | the **logical** tag identifier used for lookup | the **hardware** serial/UID burned into the physical chip, e.g. `00:aa:34:9f:12:cd` |
| Belongs to | the *position* (sub-function) the asset occupies | the *piece of plastic* stuck on that equipment |
| Inherited from the sub-function when blank | **Yes** — sub-function `tag`, falling back to its `code` | **Never** — a blank serial stays blank |
| Released when the asset is deactivated | **Yes**, if it was inherited (so the successor can take it) | **No** — the retired asset keeps the chip it was fitted with |
| Required | optional (auto-filled by inheritance) | optional, and stays empty if not supplied |
| Unique | yes, case-insensitive (`ux_asset_entries_nfc_tag_id_lower`) | yes when supplied, case-insensitive (`ux_asset_entries_nfc_serial_lower`); NULLs are distinct in Postgres, so any number of assets may have none |
| Set from | form, Excel import, or inheritance | form or Excel import only |

Both are snapshotted onto `log_sheet_entries` at generation time and both travel to the PWA in the
log-sheet bundle (`LogSheetEntryDto.nfcSerial`) — an offline device has no other way to learn the
chip UID. The serial is **server-authoritative**: the mobile submit merge copies known fields one by
one and never reads `nfcSerial` off the request, so a client echoing a different value back cannot
rewrite the stored snapshot. On the PWA it is stored on `AssetEntry` and `LogSheetEntryData` and
**indexed** since Dexie **v11** (`assetEntries: 'id, nfcTagId, nfcSerial, classId, subFunctionId'`),
so a future "scan a chip, resolve its asset offline" lookup needs no further schema change. Nothing
reads it in the UI yet — it is carried, stored, and indexed ahead of that use.

**Tests:** `AssetEntryServiceTest` (no inheritance, trimming, duplicate rejection),
`MasterDataUniquenessValidatorTest` (web + import uniqueness, separate namespace from the tag),
`ExcelImportFormatIntegrationTest` (column position, in-file and DB duplicates, blank stays blank),
`CustomLogSheetIntegrationTest` (entry snapshot), `MobileBundleApiIntegrationTest` (reaches the PWA;
a client cannot overwrite it), and `mergeLogSheetBundle.test.ts` (server-authoritative on the PWA).

### Asset selection modes (dynamic vs frozen)

A `log_sheet_templates` row decides where its assets come from via `asset_selection_mode`. Both modes share
everything else — scheduling, completion window, unit ownership, lifecycle.

| | `SCOPE` (default, «پویا») | `EXPLICIT` («ثابت») |
|---|---|---|
| Asset set | **Re-resolved on every generation**: hierarchy scope walk ∩ asset class | **Frozen** rows in `log_sheet_template_assets` |
| Required fields | `scope_type`, `scope_id`, `class_id` | none of them (all stored `NULL`) |
| Asset added to the scope later | **Joins** the next generated sheet automatically | **Never** joins — the list only changes when the template is edited |
| Asset deactivated (`active = false`) | Excluded from the next generation | Excluded from the next generation; the membership row **stays**, so re-activating brings it back without re-editing |
| Asset classes | Exactly one (`class_id`) | **May span several** — snapshot covers every class present |
| `log_sheets.scope_summary` | `"<scopeType>:<scopeId>"` | `null` (a scope string would misrepresent a hand-picked set) |
| Scheduling | Supported | Supported — this is the point: a **scheduled** custom round with a stable asset list |

**Converting a scoped template to an explicit one.** The preview screen
(`/log-sheet-templates/{id}/preview-assets`) shows what a `SCOPE` template currently resolves to.
From there an administrator may add or remove assets and save, which freezes the edited list into
`log_sheet_template_assets` and switches the template to `EXPLICIT` in one transaction, clearing
`scope_type`, `scope_id` and `class_id`.

> **It is a one-way door, and what is lost is invisible afterwards.** A `SCOPE` template picks up
> equipment installed next month by itself; the converted one never will. The confirmation says
> this in those words. It also makes every asset on the list undeletable while the template exists
> (`log_sheet_template_assets.asset_id` is `ON DELETE RESTRICT`). Going back means editing the
> scope fields again, which discards the hand-picked list.

The posted ids go through the same `validateExplicitAssets` the create and update paths use, so a
unit-scoped supervisor cannot name an asset here that they could not have named there.

Each row's tick means «در فهرست بماند», and every box starts **checked** — the list the scope
resolved to *is* the proposal, and the administrator is editing it rather than building one from
nothing. The modal counts what is ticked and refuses an empty list, since a template with no
assets generates empty rounds.

`EXPLICIT` is the scheduled counterpart of a [custom log sheet](#custom-template-less-log-sheets): the same
hand-picked, possibly multi-class asset set, but recurring. Resolution lives in
`LogSheetGenerationService.resolveExplicitAssets` — it reads the saved ids, filters to active assets, and
**preserves the order the author chose**.

- **Web UI:** the template form's «روش انتخاب دارایی‌ها» selector. Choosing «انتخاب دستی دارایی‌ها (ثابت)» hides
  *and disables* the scope/class fields (so they are omitted from the POST entirely) and shows a searchable
  multi-picker backed by `GET:/log-sheet-templates/options/assets`.
- **Access control:** the asset picker honours the same `restrict_scope_to_unit` guard as the scope pickers. A
  unit-scoped supervisor is confined to their own unit's assets — enforced server-side in
  `LogSheetTemplateService.validateExplicitAssets`, not just in the UI — for the same privilege-escalation
  reason as the scope restriction. Only `ADMIN` / `HIGH_USER` may freeze assets from outside the owning unit.
- **Validation:** at least one asset, every id must resolve to an **active** asset the author is allowed to
  see; duplicates are dropped, order preserved. Editing replaces the whole list.
- **Mobile / PWA:** no client change required — see [Custom (template-less) log sheets](#custom-template-less-log-sheets); the bundle
  already carries multi-class entries, and a null `scope_summary` is the same case custom sheets have always produced.

### Assignment Type (`AssignmentType`)
- `SELF_CLAIMED` — an operator picked it up themselves; only that operator may return it to the pool.
- `SUPERVISOR_ASSIGNED` — a supervisor pushed it to an operator's inbox; only a supervisor of that unit may release or reassign it.

### Scheduler (`LogSheetScheduler`)
Two independent periodic jobs (intervals configurable via `application.properties`):

1. **`generateDueSheets`** — finds active `SCHEDULED` templates whose `next_run_at` is due and generates log sheets. Catch-up after an outage is controlled by `app.scheduler.log-sheet-max-backfill` (**per template**) — see below.
2. **`expireOverdueSheets`** — marks open log sheets (`PENDING`/`ASSIGNED`/`IN_PROGRESS`) that are past their `due_at` as `EXPIRED`. **Every overdue round expires, whatever it recorded.** It used to auto-submit one carrying a saved draft; that no longer happens, the readings stay in `log_sheet_entries` either way, and whether a partial round counts as done is now a supervisor's decision (extend → complete) rather than the scheduler's. See [docs/jobs.md](docs/jobs.md#log-sheet-expiry) for the consequences.

### Scheduler catch-up / max backfill

Config: `app.scheduler.log-sheet-max-backfill` / env `APP_SCHEDULER_LOG_SHEET_MAX_BACKFILL`.

**Effective default in this repo:** `0` (set in `application.properties`). That means: if several scheduled occurrences were missed, **do not** generate a backlog — advance `next_run_at` and create at most the **current** due sheet when the scheduler runs. Set to `N > 0` to generate up to `N` oldest missed occurrences per template per tick.

`LogSheetScheduler` declares `@Value("${app.scheduler.log-sheet-max-backfill:0}")`, so the fallback and the file agree: a deployment that loses the property keeps the safe behaviour instead of changing it. That fallback used to be `500`, which was reachable only by accident — and the first tick after a long outage, which is exactly when a trimmed configuration would be noticed, would have created up to 500 back-dated rounds per template.

Applied **per template** each time that template is due — not as a global limit across all templates.

How the scheduler decides whether more than one occurrence is “due”: it walks recurrence boundaries from `next_run_at`. If the **next** boundary after the current one is also already `<= now`, there is a multi-item backlog. It does **not** use a wall-clock grace like “only a few minutes late”.

| Value | Behavior |
|---|---|
| **`0`** | **One due → create it. Multiple due → create none.** See examples below. |
| **`N > 0`** | Create up to **N** missed occurrences **oldest-first**, then skip any remainder and jump `next_run_at` to the next future boundary. |
| Property absent (code fallback `500`) | Same as `N > 0` with a large cap — **not** the default when `application.properties` is used (`0` there). |

#### `0` — single overdue occurrence (still create)

Template every hour. `next_run_at = 20:26`. App off from `20:23`, back on at `20:29`.

- Due list: only `20:26` (next slot `21:26` is still in the future).
- Result: sheet for **`20:26` is created**; `next_run_at` becomes **`21:26`**.

#### `0` — multiple overdue occurrences (create none)

Template every hour starting `07:30`. `08:30` already ran (`next_run_at = 09:30`). App off around `09:00`, back on at `11:00`.

- Due list: `09:30` and `10:30` (next future slot `11:30`).
- Result: **nothing is created**; `next_run_at` jumps to **`11:30`**.

Another long-outage case: `next_run_at` still yesterday `07:55`, app back today `10:53` (2 minutes before today’s `10:55` slot).

- Many past slots are due → **create nothing**.
- Park `next_run_at` on **today `10:55`**.
- When the clock reaches `10:55`, that single live tick is created; then `next_run_at = 11:55`.

So `0` does **not** mean “never generate again”. It means: skip a **multi-item** backlog; keep generating normal single due ticks (including ones only minutes away once their time arrives).

> **Note:** Sheets are not created early. A future slot is only *scheduled* via `next_run_at`. Actual creation happens on the next scheduler pass at/after that time (`app.scheduler.log-sheet-gen-ms`, default 60s).

#### `N > 0` — oldest-first cap (example `3`)

Template every hour. Ten occurrences were missed (`next_run_at` points at the oldest). `APP_SCHEDULER_LOG_SHEET_MAX_BACKFILL=3`.

- Creates the **3 oldest** missed sheets (then typically `EXPIRED` if their completion window has already passed).
- Does **not** create the remaining 7, and does **not** prefer “the latest” ones.
- Skips the rest and sets `next_run_at` to the first boundary still in the future.

Example: missed `01:00` … `10:00`, now `10:30`, `N=3` → creates `01:00`, `02:00`, `03:00`; jumps cursor to `11:00`.

### Template schedule cursor (`next_run_at`)

`log_sheet_templates.next_run_at` is the **scheduler cursor**: the next occurrence time at which a sheet should be generated from that template. It is **not** a display-only field and must not be treated as free-form metadata.

| When | What happens to `next_run_at` |
|---|---|
| **Create** a `SCHEDULED` + `schedule_active` template | Seeded by `LogSheetTemplateService.computeInitialNextRun`: `schedule_start_at` if still in the future, otherwise the next recurrence boundary at/after now |
| **Scheduler** finishes a due run (`LogSheetGenerationService.runScheduled`) | Advanced to the next recurrence boundary after the generated occurrence(s); `last_run_at` is also updated |
| **Edit** only non-schedule fields (name, description, scope, class, unit, active flag, completion window) | **Preserved** — rename / scope changes must not move the cursor or skip missed runs |
| **Edit** schedule definition (`generation_mode`, `schedule_active`, `recurrence_unit`, `recurrence_every`, `schedule_start_at`) | **Re-seeded** from `schedule_start_at` / now via `computeInitialNextRun` |
| Switch to `MANUAL`, or turn `schedule_active` off / leave recurrence incomplete | Cleared to `null` (no live cursor) |

> **Why this matters:** previously every template update recomputed `next_run_at`, so even renaming a template could jump the cursor forward and skip backfill. Current behavior keeps the cursor unless the schedule definition itself changes (`LogSheetTemplateService.update`).

### User-submitted date validation

Every user-submitted deadline/schedule date is validated server-side via `DateUtils.requireFutureWithinYears(epochMs, now, label)`: it must be **strictly after the current server time** and **at most 2 years (`DateUtils.MAX_FUTURE_YEARS`) ahead** of it. `null` is a no-op — whether the field is required at all is each caller's own concern. This closes off both a "past/garbage date silently accepted" gap and an unbounded-future value that would otherwise sit in the DB as epoch millis (e.g. a stray negative or absurdly large number) indefinitely.

Enforced at every point a human supplies one of these dates:

| Call site | Field | Service |
|---|---|---|
| Create log sheet template | Schedule start (`scheduleStart`) | `LogSheetTemplateService.create` |
| Edit log sheet template | Schedule start — **only re-validated when the submitted value actually changes**; an existing template's original start naturally drifts into the past as its recurring schedule runs, so re-checking an untouched value would incorrectly block an unrelated edit (e.g. a rename) | `LogSheetTemplateService.update` |
| Create custom log sheet | Due date (`dueAt`) | `CustomLogSheetService.createCustom` |
| Extend a log sheet | New due date (`dueAt`) | `LogSheetAssignmentService.extend` |
| Reopen a submitted log sheet with a new deadline | New due date (`dueAt`) | `LogSheetAssignmentService.reopenSubmittedWithExtend` |

Not covered (deliberately): `LogSheetGenerationService` computing `due_at` for a system-generated occurrence (not user input), and `ReportWebController`'s report date-range filters (historical query bounds, not a future deadline). The mobile REST API (`LogSheetController`) does not expose template creation, custom-sheet creation, extend, or reopen — those are web-panel-only operations, so no additional call site exists there.

English exception messages (`"<label> must be in the future."` / `"<label> must be within 2 years from now."`) are translated to Persian by `ErrorTranslator` and surfaced as the flash `errorMessage` on the originating form.

### Device vs. Server Time Separation
- `action_at` (real/device time when the offline action occurred) is separated from `recorded_at` (server persist time) so the true event order is preserved even offline.
- `client_action_id` is the idempotency key ensuring replayed offline actions during sync don't duplicate rows in `log_sheet_action_log`.
- **`log_sheet_void_submissions`**: if a late offline submission arrives after someone else (e.g., a supervisor via takeover) already completed the sheet, it's stored as void — it never overwrites the authoritative completed record.

---

## Project Structure

To find the class, page or table behind one matter (a button, a sync, an alarm, a report), use the map in
[docs/architecture.md](docs/architecture.md) §7 «Where to look for a matter»; §8 there says what each package owns. The tree:

```
src/main/java/com/hnp/backendofflinefirst/
├── aspect/          # AOP: method logging + automatic repository auditing
├── audit/           # Entity-level audit infrastructure
├── config/          # Spring configuration (Security, Async, CORS, Jackson, admin bootstrap)
├── controller/      # Mobile REST API (/api/**)
├── domain/          # Domain enums (statuses, action types, etc.)
├── dto/             # Request/response models
├── entity/          # JPA entities
├── logging/         # Business event logging, sanitizer, MDC filter
├── repository/      # Spring Data JPA repositories
├── security/        # UserDetailsService, auth handlers, permission codes
├── service/         # Business logic (+ importjob/ for async batch Excel import)
├── ui/              # Response/view helpers (error localization, etc.)
├── util/            # Utilities (Jalali dates, Excel, reference labels, etc.)
└── web/             # Thymeleaf admin panel controllers

src/main/resources/
├── application.properties
├── logback-spring.xml
├── db/migration/    # Flyway numbered scripts (V1 baseline + V2/V3/V4… as needed)
├── static/          # Panel CSS/JS/fonts
└── templates/       # Thymeleaf views (users, roles, assets, log sheets, etc.)

src/test/java/com/hnp/backendofflinefirst/
├── controller/, domain/, security/, service/, ui/, util/
├── integration/     # ApiIntegrationTest, AssetHierarchyCascadeIntegrationTest, MobileBundleApiIntegrationTest
└── support/         # Testcontainers base class + custom security context support
```

---

## Prerequisites

- **JDK 25**
- **PostgreSQL** (compatible with the `org.postgresql:postgresql` driver)
- **Maven** (or use the bundled `mvnw`/`mvnw.cmd` wrapper)
- **Docker** (optional, required for Testcontainers-based tests)

---

## Getting Started

### 1. Create the database and its user

> The ownership examples were originally exercised on **PostgreSQL 18.4**. Use the runbooks below
> for the current recovery set and check the migration version against the JAR being installed.

Two things connect to this database, and they need different rights:

| Component | When | Needs |
|---|---|---|
| **Flyway** | at every application startup (`spring.flyway.enabled=true`) | **DDL** — `CREATE TABLE`, `CREATE INDEX`, `ALTER TABLE` |
| **Spring Data JPA / Hibernate** | for every request | **DML** — `SELECT`, `INSERT`, `UPDATE`, `DELETE` |

They share **one** datasource. That single fact decides your setup: if Flyway runs inside the
application, the connecting user must be able to create tables. A DML-only user is only possible
if the migrations are run by somebody else, beforehand.

So pick one of the two setups below. **Option A** is right for almost everyone.

---

#### Option A — one role that owns the database (recommended)

Make the application user the **owner**. Every table Flyway creates is then owned by the same
role that will query it, so DML follows from DDL automatically and **no `GRANT` is ever needed
after adding a migration** — the most common cause of "it worked locally, it fails in staging".

Run as a superuser (`postgres`):

```sql
-- The role the application connects as. CREATE USER is simply CREATE ROLE ... LOGIN.
CREATE USER offline_app WITH PASSWORD 'StrongPassword';

-- The database, owned by that role from the start.
CREATE DATABASE offline_first_db OWNER offline_app;
```

**That is the whole setup.** Two statements, no third one. Ownership of the database already
carries `USAGE` and `CREATE` on `public`, and the role owns everything it then creates, so no
`GRANT` is needed — now or after any future migration.

> **Why there is no `ALTER SCHEMA public OWNER` here**, which almost every PostgreSQL 15+ guide
> tells you to add. Since 15, `public` is owned by the built-in role **`pg_database_owner`**,
> whose only member is — implicitly — whoever owns the database. So `CREATE DATABASE … OWNER
> offline_app` already confers it, and the extra statement changes nothing. Verified on 18.4:
>
> ```
> CREATE DATABASE db_owned    OWNER appuser;   appuser CREATE TABLE -->  ok
> CREATE DATABASE db_notowned;                 appuser CREATE TABLE -->  ERROR: permission
>                                                                        denied for schema public
> ```
>
> `public` is owned by `pg_database_owner` in **both**. The only difference is who owns the
> *database*. That is also why the guides are not simply wrong: they assume a role that creates
> in a database it does not own, which is Option B below.

**If the database already exists and something else created it** — the Docker entrypoint makes
`POSTGRES_DB` owned by `POSTGRES_USER`, so this is the normal case under `deploy/` — transfer it
instead of creating it:

```sql
ALTER DATABASE offline_first_db OWNER TO offline_app;
```

Still one statement, still no `GRANT`, and the role can from then on drop and recreate `public`
itself — which is what makes a restore two commands instead of five. See
[restore ownership and grants](docs/backup.md#restore).

```
jdbc:postgresql://localhost:5432/offline_first_db
username: offline_app
password: StrongPassword
```

---

#### Option B — least privilege: migrations separately, DML-only at runtime

Use this when policy forbids a runtime user holding DDL rights. The trade is that **migrations
no longer run themselves** — you run them as the owner during deployment, and the application
starts with Flyway switched off.

**B1. Roles and database** (as superuser):

```sql
-- Owns the schema and runs migrations. No login: nothing connects as it directly.
CREATE ROLE offline_owner NOLOGIN;

-- What the application connects as at runtime. No DDL rights, ever.
CREATE USER offline_app WITH PASSWORD 'StrongPassword';

CREATE DATABASE offline_first_db OWNER offline_owner;
```

**B2. Schema ownership and the runtime grants** (connected to the new database):

```sql
\c offline_first_db

ALTER SCHEMA public OWNER TO offline_owner;

-- Connect + see inside the schema. USAGE alone allows no reading of any table.
GRANT CONNECT ON DATABASE offline_first_db TO offline_app;
GRANT USAGE   ON SCHEMA public            TO offline_app;

-- Rights on the tables that exist RIGHT NOW.
GRANT SELECT, INSERT, UPDATE, DELETE
  ON ALL TABLES IN SCHEMA public TO offline_app;

-- …and on tables created LATER, by future migrations. This is the line people leave out.
ALTER DEFAULT PRIVILEGES FOR ROLE offline_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO offline_app;
```

> **Why both.** `GRANT ... ON ALL TABLES` is a snapshot: it affects only the tables that exist
> at the moment you run it. Run it on an empty database and it grants **nothing**, and the table
> your next migration creates is unreadable. Demonstrated on 18.4:
>
> ```
> GRANT SELECT ON ALL TABLES IN SCHEMA public TO demo_reader;   -- empty database
> CREATE TABLE made_later(id int);
> SELECT * FROM made_later;   -->  ERROR: permission denied for table made_later
> ```
>
> `ALTER DEFAULT PRIVILEGES` is what covers future objects. `FOR ROLE offline_owner` matters:
> default privileges attach to the role that *creates* the object, so naming the owner is what
> makes it apply to the tables migrations create.

**B3. Sequences — not needed for this schema, but here is the rule.**

Every primary key here is `BIGINT GENERATED BY DEFAULT AS IDENTITY`. An identity column's
sequence is internally owned by its table and `INSERT` alone covers it — verified by inserting
with *no* sequence privileges at all:

```sql
REVOKE USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public FROM offline_app;
INSERT INTO operational_units(code,name,created_at,updated_at) VALUES ('X','x',0,0);  -- works
```

Add the grants below only if a future migration introduces a `serial` column or code calls
`nextval()` directly. Harmless to include pre-emptively:

```sql
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO offline_app;
ALTER DEFAULT PRIVILEGES FOR ROLE offline_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO offline_app;
```

(`UPDATE` on a sequence only allows `setval`, which nothing in this application does.)

**B4. Running migrations, then the app.** Migrate as the owner, then start with Flyway off:

```bash
# Deployment step — as a role that owns the schema.
SPRING_DATASOURCE_USERNAME=postgres SPRING_DATASOURCE_PASSWORD=… \
  java -jar backend-offline-first-0.0.1-SNAPSHOT.jar

# Runtime — DML only.
SPRING_DATASOURCE_USERNAME=offline_app SPRING_DATASOURCE_PASSWORD=StrongPassword \
SPRING_FLYWAY_ENABLED=false \
  java -jar backend-offline-first-0.0.1-SNAPSHOT.jar
```

> **`SPRING_FLYWAY_ENABLED=false` is mandatory here.** Leave it on and the DML-only user hits
> the same `42501` on startup, because Flyway checks and creates its own history table first.
>
> The cost of this option is a real one: schema and code can now drift. Nothing forces the
> migration step to have run before the new jar starts, and `ddl-auto=validate` will then fail
> at boot naming a missing column — which is the good outcome, but only at deploy time.

---

#### What goes wrong, and what it looks like

| Symptom | Cause |
|---|---|
| `SQL State 42501 — permission denied for schema public` at startup | The connecting role cannot create. **Option A: it does not own the database** — `ALTER DATABASE … OWNER TO offline_app`. Option B: you left Flyway enabled. |
| `relation "users" does not exist` from the application, with the table plainly there | The role has no `USAGE` on the schema, so the table is invisible rather than forbidden. Usually a restore run as the wrong role — see [restore ownership and grants](docs/backup.md#restore). |
| `permission denied for table …` right after a restore | Same cause, one step further on: the restoring role owns the tables and the runtime role was granted nothing. |
| `permission denied for table <something>` at runtime, after a deployment | Option B without `ALTER DEFAULT PRIVILEGES` — the new migration's table was granted to nobody. |
| `permission denied for schema public` although you ran `GRANT ALL ON SCHEMA public` | The grant landed on a different database. `GRANT ... ON SCHEMA` is per-database; you must `\c` into it first. |
| Flyway reports "Schema is up to date" but tables are missing | You are connected to a different database than you migrated. Check the JDBC URL. |

#### Verify before the first run

```sql
\c offline_first_db offline_app
SELECT has_database_privilege('offline_app','offline_first_db','CONNECT') AS can_connect,
       has_schema_privilege  ('offline_app','public','USAGE')             AS can_use,
       has_schema_privilege  ('offline_app','public','CREATE')            AS can_create;
```

- **Option A** — all three `t`. If `can_create` is `f`, the role does not own the database:
  `ALTER DATABASE offline_first_db OWNER TO offline_app;`. (Checking who owns what:
  `SELECT datdba::regrole FROM pg_database WHERE datname='offline_first_db';`)
- **Option B** — `can_create` is expected to be `f`; that is the point. Make sure
  `SPRING_FLYWAY_ENABLED=false` is set.

#### Notes

- **Do not pre-create any tables.** Flyway owns the schema entirely, and
  `spring.jpa.hibernate.ddl-auto=validate` means Hibernate never creates or alters anything — it
  only checks that every mapped column exists. An empty database is what the first startup wants.
- **A database name with a hyphen must be quoted** everywhere: `CREATE DATABASE "offline-first-db"`,
  and `\c "offline-first-db"`. The default name in `application.properties` uses underscores
  (`offline_first_db`), which needs no quoting — the simpler choice.
- **Docker, for local development.** The official image creates the database with the given user
  as its owner, which satisfies Option A with no extra steps:

  ```bash
  docker run --name offline-first-db -e POSTGRES_DB=offline_first_db \
    -e POSTGRES_USER=offline_app -e POSTGRES_PASSWORD=StrongPassword \
    -p 5432:5432 -d postgres:18
  ```

- For personal development, create an `application-local.properties` file (ignored by
  `.gitignore`) to override values, then run with the `local` profile.

#### The three situations you will actually be in

The original three runbooks were exercised on PostgreSQL 18.4 with a 2 MB custom-format dump.
The current branch includes migrations through V44. The following examples use the datasource
role `offline_first_app`. Substitute the site's actual owner and set a unique site password
where the examples show `StrongPassword`. Use the separate migration owner and runtime grants
from Option B if the installation uses split roles.

The database steps were also checked on disposable PostgreSQL 16 with this branch's V1–V43 SQL.
A custom dump restored into both an empty DB and a populated DB after the schema reset. Both
copies retained the seed counts and test row, and the app owner could insert data and create a
table. The [site restore drill](docs/backup.md#restore) also verifies the deployed JAR and file stores.

They assume Option A — one role that owns the database. **The SQL is the same whether or not
you use Docker**; two things differ, and both are mechanical.

**1. How you reach a `psql` prompt as the superuser.**

```bash
# Docker (deploy/ layout)
docker exec -it logsheet-db psql -U postgres

# plain install — PostgreSQL on the host
sudo -u postgres psql
```

Everywhere below, `docker exec -i logsheet-db psql -U postgres …` and
`sudo -u postgres psql …` are interchangeable. The same holds for `pg_restore`: under Docker run
it **inside** the container (`docker exec -i logsheet-db pg_restore … < file`), because the
container ships matching client tools. Check that the restore client can read the archive with
`pg_restore --list` before making any change. An older reader may reject a newer archive format.

**2. Whether the database already exists.**

| | Who creates `offline_first_db` | So you run |
|---|---|---|
| **Docker** (`POSTGRES_DB=offline_first_db` in `postgres.env`) | the image's entrypoint, on a fresh volume — owned by `postgres` | `ALTER DATABASE offline_first_db OWNER TO offline_first_app;` |
| **Plain install** | **you** | `CREATE DATABASE offline_first_db OWNER offline_first_app;` |

Both end in the same place: the application's role owns the database. Under Docker, check the
entrypoint really did its half:

```bash
docker exec logsheet-db psql -U postgres -tAc \
  "SELECT datname, datdba::regrole FROM pg_database WHERE datname='offline_first_db';"
#  offline_first_db|postgres      <- exists, owned by the superuser. That is what we fix below.
```

Empty output means the named database is absent on that server. Confirm the target cluster, then
use `CREATE DATABASE … OWNER` as in the plain-install column. On an existing volume, changing
`POSTGRES_DB` does not rerun initialization.

**Nothing else differs.** No `GRANT`, no `ALTER SCHEMA`, in either environment. A plain install
has one extra thing to get right that Docker handles for you, and it is not a privilege: make
sure `pg_hba.conf` lets the role in with a password —

```
host    all    all    127.0.0.1/32    scram-sha-256
```

— then `pg_ctl reload`. A line still set to `peer` or `ident` shows up as
`password authentication failed` or `no pg_hba.conf entry for host`, neither of which sounds
like the configuration file it is.

---

##### Situation 1 — clean install, no backup

A new plant, or a test host. Flyway builds the schema from nothing.

```sql
-- as postgres, once in the life of this server
CREATE USER offline_first_app WITH PASSWORD 'StrongPassword';

-- Docker: the entrypoint already made the database, so transfer it
ALTER DATABASE offline_first_db OWNER TO offline_first_app;

-- plain install: make it yourself, owned from the start, and skip the ALTER above
-- CREATE DATABASE offline_first_db OWNER offline_first_app;
```

Under Docker that is:

```bash
docker exec -i logsheet-db psql -U postgres -v ON_ERROR_STOP=1 <<'SQL'
CREATE USER offline_first_app WITH PASSWORD 'StrongPassword';
ALTER DATABASE offline_first_db OWNER TO offline_first_app;
SQL
```

Then point the application at it — `app.env` under Docker, `application.properties` or the
`SPRING_DATASOURCE_*` environment variables otherwise — and start it:

```
SPRING_DATASOURCE_USERNAME=offline_first_app
SPRING_DATASOURCE_PASSWORD=StrongPassword
```

On a clean start, Flyway creates `public.flyway_schema_history` and applies the packaged
migrations. Check the last successful version against the deployed JAR. For this branch it is
`43`. Verify that the application role owns its tables and that the five system roles exist.
Change the bootstrap administrator password at first login.

---

##### Situation 2 — clean install, restoring a backup

Same two statements, then the dump before Flyway's first run. Keep the application stopped.
Use a fresh destination and the database and file archives from the same recovery point.
Verify the manifest and confirm the destination host, port and database before restoring.
The commands below assume a custom-format dump. For plain SQL use `psql -X -v ON_ERROR_STOP=1`
as described in the [restore procedure](docs/backup.md#restore).

```bash
# 1. as postgres
docker exec -i logsheet-db psql -U postgres -v ON_ERROR_STOP=1 <<'SQL'
CREATE USER offline_first_app WITH PASSWORD 'StrongPassword';
ALTER DATABASE offline_first_db OWNER TO offline_first_app;
SQL

# 2. restore — as postgres or as offline_first_app; both are correct, see below
docker exec -i logsheet-db pg_restore \
    --username=postgres --dbname=offline_first_db --exit-on-error --single-transaction \
    < /path/to/db.dump
```

Without Docker, the same two steps are:

```bash
sudo -u postgres psql -v ON_ERROR_STOP=1 <<'SQL'
CREATE USER offline_first_app WITH PASSWORD 'StrongPassword';
CREATE DATABASE offline_first_db OWNER offline_first_app;
SQL

sudo -u postgres pg_restore --dbname=offline_first_db --exit-on-error --single-transaction /path/to/db.dump
```

— `CREATE DATABASE … OWNER` rather than `ALTER`, because here nothing made it for you.


> **The dump carries its own ownership.** For the single-owner archive below, either the
> original owner or the DBA can restore it. Use a DBA with the necessary role memberships and
> extension privileges for mixed-owner archives. A custom-format dump records an
> owner per object — `pg_restore --list` prints it as the last field — and replays it as
> `ALTER ... OWNER TO`. Rehearsed against a real 2 MB backup of this system, both
> `--username=postgres` and `--username=offline_first_app` produced **37 tables owned by
> `offline_first_app`, 0 owned by anything else**.
>
> What *does* matter:
>
> 1. **The owner and any roles named by grants must already exist under their recorded names.** 355 of the 356 entries
>    in that backup said `offline_first_app`. Without it every `OWNER TO` fails —
>    `ERROR: role "offline_first_app" does not exist`, once per object.
> 2. **Do not add `--no-owner`** when the names match: it discards what the dump is carrying
>    correctly, and ownership then falls to whoever is restoring.
> 3. The `ALTER DATABASE ... OWNER` in step 1 is **not for the restore**. It is so Flyway can
>    apply migrations newer than the dump afterwards.
>
> **From pgAdmin:** Format `Custom or tar`, *Number of jobs* empty, *Role name* may be left
> empty — but turn **Options -> Exit on error** ON (pgAdmin defaults it off, so a failed restore
> finishes looking successful) and leave *Data Options -> Do not save Owner* OFF.

Then verify before starting anything:

```bash
docker exec logsheet-db psql -U postgres -d offline_first_db -c "
SELECT count(*) FILTER (WHERE tableowner='offline_first_app') AS owned_by_app,
       count(*) FILTER (WHERE tableowner<>'offline_first_app') AS owned_by_other
  FROM pg_tables WHERE schemaname='public';"
```

`owned_by_other` should be **0** for application tables in the single-owner example.
Compare table counts with the source record as well, since an empty restore also returns zero
other owners. With split roles, verify the migration owner's DDL privileges and the runtime
role's DML and sequence privileges. Inspect Flyway history before first startup.

**Restore the matching files before starting the application.** The current coordinated
set contains `db.dump`, `attachments.tar`, `imports.tar`, `template-guides.tar`, `source.txt`
and `SHA256SUMS`. Restore the three archives into fresh directories or volumes. Set access
for the native service account or container UID/GID `10001:10001`. The app needs to read
existing files and create new ones. The [restore procedure](docs/backup.md#restore) gives the
Linux, Windows and named-volume commands and the storage-key, length and SHA-256 checks.

For the older Docker job, the attachment backup is an `attachments/` directory. Copy its
contents into a fresh destination. Account for missing import files and template guides
before cutover, following the [legacy backup procedure](docs/backup.md#legacy).

For example, on the Docker app host, use a **new, empty** destination volume and the local
app image. Set `RUN` to the verified legacy run's absolute path and confirm its
`attachments/` directory exists. A read-only bind mount keeps the recovery copy intact.

```bash
docker volume create logsheet_restore_attachments
docker run --rm --pull=never --network none --user 0:0 \
  --mount "type=volume,src=logsheet_restore_attachments,dst=/dst" \
  --mount "type=bind,src=$RUN/attachments,dst=/src,readonly" \
  --entrypoint sh logsheet-backend:1.0.3 \
  -ec 'cp -a /src/. /dst/ && chown -R 10001:10001 /dst'
```

Map the Compose `attachments` volume to this restored volume before starting the app.
For coordinated backup sets use the archive extraction commands in the restore procedure above.

Start one compatible application instance against the restored DB and those three file
locations. Flyway applies migrations newer than the dump. Check readiness, panel login,
sheet and form counts, a restored photo and a new upload before admitting tablets.

---

##### Situation 3 — the database already has data, and a backup goes on top

This replaces the installation at the chosen recovery point. Quiesce writes and preserve the
current DB and all three file stores together for rollback. Work submitted since the backup
needs reconciliation. The current [recovery runbook](docs/backup.md#restore) stages a fresh DB
and fresh file destinations, verifies them as in situation 2, then switches the DB connection
and all three paths together. Keep the previous set through the rollback window.

**When reusing the database name in place**, rehearse the verified recovery set in isolation
first. The following commands erase the destination's `public` schema. Confirm the connection
and checked rollback copy before step 2. These examples assume Option A and an application
schema confined to `public`; use the freshly staged database for other ownership layouts.

```bash
# 0. stop the application first — otherwise Flyway rebuilds the schema under the restore
cd /opt/logsheet/deploy/app && sudo docker compose down

# 1. as postgres — if the existing app role does not own the database yet (create a missing role as in situation 2)
docker exec -i logsheet-db psql -U postgres -v ON_ERROR_STOP=1 \
    -c "ALTER DATABASE offline_first_db OWNER TO offline_first_app;"

# 2. as offline_first_app — empty it. THE ROLE MATTERS, see below.
docker exec -i logsheet-db psql -U offline_first_app -v ON_ERROR_STOP=1 -d offline_first_db \
    -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
    # If need with postgres user: ALTER SCHEMA public OWNER TO offline_first_app;

# 3. restore — either role; the dump carries its own ownership (see situation 2)
docker exec -i logsheet-db pg_restore \
    --username=postgres --dbname=offline_first_db --exit-on-error --single-transaction \
    < /path/to/db.dump
```

Without Docker:

```bash
# 0. stop the application (systemctl stop logsheet, or however it is run)

# 1. as postgres — only if the role does not own the database yet
sudo -u postgres psql -v ON_ERROR_STOP=1 \
    -c "ALTER DATABASE offline_first_db OWNER TO offline_first_app;"

# 2. as offline_first_app — empty it. THE ROLE MATTERS, see below.
psql -h 127.0.0.1 -U offline_first_app -v ON_ERROR_STOP=1 -d offline_first_db \
    -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
# 3. restore
sudo -u postgres pg_restore --dbname=offline_first_db --exit-on-error --single-transaction /path/to/db.dump
```


> ⚠ **Run step 2 as `offline_first_app`, never as `postgres`.** `CREATE SCHEMA` makes the
> *creating* role the owner, and every `GRANT … ON SCHEMA public` was attached to the object
> that was just dropped. Do it as the superuser and you get this, which is about neither schemas
> nor selection:
>
> ```
> postgres: DROP SCHEMA public CASCADE; CREATE SCHEMA public;
>           public owner -> postgres          (was pg_database_owner)
> app:      CREATE TABLE …
>           ERROR:  no schema has been selected to create in
> ```
>
> Because `offline_first_app` owns the database it may drop and recreate `public` itself, and
> the new schema is its own. That is the entire reason this guide prefers ownership over
> `GRANT USAGE, CREATE`: with a grant, the role cannot drop the schema
> (`ERROR: must be owner of schema public`), the superuser has to, and the grant has to be
> re-issued **every single restore**.

Finish as in situation 2. Verify ownership and counts, restore all three file stores into
fresh destinations, then start one instance and verify reads and writes before reopening
traffic. If verification fails before traffic resumes, restore the previous DB and matching
files together. Keep tablet queues for reconciliation.

---

##### The three at a glance

| | Create role | Transfer ownership | Empty schema | Restore | Start app |
|---|---|---|---|---|---|
| **1. Clean, no backup** | `postgres` | `postgres` | — | — | Flyway builds through V44 |
| **2. Clean + backup** | `postgres` | `postgres` | — (already empty) | either role | applies what is newer |
| **3. Existing DB + backup** | (already done) | (verify) | **`offline_first_app`** for in-place replacement | either role | applies what is newer |

**The rule behind all three.** The superuser creates the role and hands over the database, once.
After that:

- **the restore** may run as either role, because a custom-format dump replays its own
  `OWNER TO` statements — provided those roles exist and you did not pass `--no-owner`;
- **emptying the schema** must run as `offline_first_app`: `CREATE SCHEMA` makes the creating
  role the owner, and drops every grant with the old object;
- **the application's role must own the database**, or Flyway cannot apply the next migration.

Whichever path you took, and in either environment, confirm it before starting the application:

```sql
SELECT count(*) FILTER (WHERE tableowner<>'offline_first_app') AS owned_by_other
  FROM pg_tables WHERE schemaname='public';      -- must be 0
```

```bash
docker exec logsheet-db psql -U postgres -d offline_first_db -c "<the query above>"
sudo -u postgres  psql            -d offline_first_db -c "<the query above>"
```

---

### 2. Run migrations and start the app

Flyway automatically applies all scripts in `src/main/resources/db/migration/` on startup (`spring.flyway.enabled=true`). Do not edit already-applied migrations in shared environments; add a new `V{n}__….sql` instead (see [Flyway notes](#flyway-notes)).

Using the Maven Wrapper (Windows):

```bash
mvnw.cmd spring-boot:run
```

Or Linux/macOS:

```bash
./mvnw spring-boot:run
```

The server starts on port **8081** by default:

```
http://localhost:8081
```

### 3. Log in to the panel

Open `http://localhost:8081/login` in your browser and sign in with the default user (see [Default User](#default-user)).

### 4. Or build the container image

Follow the [Docker deployment README](deploy/README.md) for the pinned image, offline transfer, app and database Compose projects, host permissions, readiness and upgrades. Use the [backup guide](docs/backup.md) for the recovery schedule and restore drill.

---

## Configuration (application.properties)

All values below can be set in `application.properties` or overridden with **environment variables**. If an environment variable is not set, the default in the third column applies. **For an installation** start with
[docs/deployment.md «Which settings to set»](docs/deployment.md#settings): what each site has to set, in which file, and the commands that make
the keys on Windows and Linux.

| Property | Environment variable | Default |
|---|---|---|
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/offline_first_db` |
| `spring.datasource.username` | `SPRING_DATASOURCE_USERNAME` | `offline_first_app` |
| `spring.datasource.password` | `SPRING_DATASOURCE_PASSWORD` | `offline_first_app` |
| `server.port` | `SERVER_PORT` | `8081` |
| `app.cors.allowed-origins` | `APP_CORS_ALLOWED_ORIGINS` | `*` (comma-separated list to restrict, e.g. `https://pwa.example.com,http://localhost:5173`) |
| `app.auth.jwt.secret` | `APP_AUTH_JWT_SECRET` | `dev-only-change-me-use-long-random-secret-key!!` |
| `app.otp.type` | `APP_OTP_TYPE` | `otp` — the fixed `type` of every one-time code message (V82, [docs/sign-in-code.md](docs/sign-in-code.md)) |
| `app.outbound.secrets-key` | `APP_OUTBOUND_SECRETS_KEY` | *(empty)* — 32 bytes of Base64 (`openssl rand -base64 32`) sealing the credentials of other systems (V71); required at boot once one is stored ([docs/deployment.md](docs/deployment.md)) |
| `app.auth.login-attempt.max-attempts` | `APP_AUTH_LOGIN_ATTEMPT_MAX_ATTEMPTS` | `5` |
| `app.auth.login-attempt.lock-minutes` | `APP_AUTH_LOGIN_ATTEMPT_LOCK_MINUTES` | `15` |
| `app.auth.ldap.enabled` | `APP_AUTH_LDAP_ENABLED` | `true` |
| `app.auth.ldap.url` | `APP_AUTH_LDAP_URL` | `ldaps://dc.site.hnp:636` — one or more, separated by spaces or commas; tried in order |
| `app.auth.ldap.domain` | `APP_AUTH_LDAP_DOMAIN` | `site.hnp` |
| `app.auth.ldap.timeout-ms` | `APP_AUTH_LDAP_TIMEOUT_MS` | `5000` — per controller, bounds the connection and the bind's answer |
| `app.auth.ldap.trust-self-signed` | `APP_AUTH_LDAP_TRUST_SELF_SIGNED` | `true` — any certificate, any name; `ldaps://` only |
| `app.auth.ldap.truststore` | `APP_AUTH_LDAP_TRUSTSTORE` | empty — a PKCS12/JKS pinning the controllers' certificates; ignored while `trust-self-signed` is true |
| `app.auth.ldap.truststore-password` | `APP_AUTH_LDAP_TRUSTSTORE_PASSWORD` | empty |
| `app.auth.ldap.truststore-type` | `APP_AUTH_LDAP_TRUSTSTORE_TYPE` | `PKCS12` |
| `app.auth.ldap.verify-hostname` | `APP_AUTH_LDAP_VERIFY_HOSTNAME` | `true` — `false` needs a truststore (or `trust-self-signed`), else the boot is refused |
| `app.scheduler.log-sheet-gen-ms` | `APP_SCHEDULER_LOG_SHEET_GEN_MS` | `60000` |
| `app.scheduler.log-sheet-expiry-ms` | `APP_SCHEDULER_LOG_SHEET_EXPIRY_MS` | `60000` |
| `app.scheduler.log-sheet-max-backfill` | `APP_SCHEDULER_LOG_SHEET_MAX_BACKFILL` | **`0`** in `application.properties` (per template; `0` = skip multi-occurrence backlog, still create single due tick — see [Scheduler catch-up](#scheduler-catch-up--max-backfill)). `@Value` fallback in code is `500` if the property is absent. |
| `spring.jpa.open-in-view` | — | `false` — the database connection is released when the service layer finishes rather than being held through Thymeleaf rendering. Safe because **no entity declares a JPA association** (placement and ownership are plain id columns), so there is nothing lazy for a view to touch. `OpenInViewDisabledIntegrationTest` asserts that premise by scanning the entity classes, and renders all 28 panel pages with the setting off. Revisit before introducing the first `@ManyToOne`/`@OneToMany` — the test will say so. |
| `spring.web.resources.chain.strategy.content.enabled` | — | `true` — serve CSS/JS/fonts under a content-hashed URL so no cache on the path can hand out an older file. See [Static assets carry a content hash](#static-assets-carry-a-content-hash). Turning it off restores fixed URLs, and the silent stale-asset failure with them. |
| `app.log.path` | `APP_LOG_PATH` | `ProdLog` |
| `app.log.max-file-size` | `APP_LOG_MAX_FILE_SIZE` | `100MB` — rotation is size **and** time; without the size cap the current day's file can grow until it fills the disk |
| **log format** | `SPRING_PROFILES_ACTIVE=json-logs` | *(unset)* → human-readable text. Set the profile to emit JSON for Filebeat/Logstash — same four files, same names, only the encoding changes. Composes with other profiles: `prod,json-logs`. See [Application logging](#application-logging-files-under-applogpath). |
| `app.audit.enabled` | `APP_AUDIT_ENABLED` | `true` |
| `app.audit.async.core-pool-size` | `APP_AUDIT_ASYNC_CORE_POOL_SIZE` | `2` |
| `app.audit.async.max-pool-size` | `APP_AUDIT_ASYNC_MAX_POOL_SIZE` | `4` |
| `app.audit.snapshot.max-concurrent` | `APP_AUDIT_SNAPSHOT_MAX_CONCURRENT` | `4` — how many pre-change reads may be in flight. Each one borrows a **second** connection while the caller's transaction holds its first, so this must stay well under `spring.datasource.hikari.maximum-pool-size`; unbounded, enough concurrent audited writes can only wait for each other. See [docs/jobs.md](docs/jobs.md#audit-writes) |
| `app.audit.snapshot.wait-ms` | `APP_AUDIT_SNAPSHOT_WAIT_MS` | `5000` — how long such a read waits for a permit before giving up. Giving up means the write succeeds and that one change is **missing from the audit trail**, which is deliberate: the audit trail is never the reason a legitimate write fails |
| `app.audit.retention.batch-size` | `APP_AUDIT_RETENTION_BATCH_SIZE` | `5000` |
| `app.sync.batch-max-items` | `APP_SYNC_BATCH_MAX_ITEMS` | `500` |
| `app.sync.device-clock-future-tolerance-ms` | `APP_SYNC_DEVICE_CLOCK_FUTURE_TOLERANCE_MS` | `300000` (5 min) — V28: a tablet's `completedAt` further than this into the server's future is stored as the receipt time, the claim kept in `completed_at_reported` |
| `app.sync.late-delivery-notice-hours` | `APP_SYNC_LATE_DELIVERY_NOTICE_HOURS` | `72` — V28: a round reaching the server this long after its completion says so on its page; display only |
| `app.http.max-json-body-bytes` | `APP_HTTP_MAX_JSON_BODY_BYTES` | `67108864` (64 MB) — deliberately loose, because the PWA pushes every pending sheet in one unchunked batch and a 413 would wedge a long-offline tablet forever; the ceiling on a JSON request body. **Does not apply to attachments**: uploads are `multipart/form-data` and the filter keys on content type |
| `app.http.max-anonymous-json-body-bytes` | `APP_HTTP_MAX_ANONYMOUS_JSON_BODY_BYTES` | `65536` (64 KB) — the ceiling for paths reachable before authenticating |
| `app.http.anonymous-json-paths` | `APP_HTTP_ANONYMOUS_JSON_PATHS` | `/api/auth/login,/api/auth/challenge,/api/auth/otp,/api/auth/otp/resend,/api/auth/captcha,/api/devices/enrollment-requests,/api/devices/enrollment-requests/confirm,/api/devices/enrollment-requests/wipe-confirm` (the last since V28) — comma-separated, matched exactly; keep in step with the `permitAll` JSON endpoints (`AnonymousJsonPathsIntegrationTest` checks). **If you override it, keep the device-enrolment paths in it**, or those endpoints parse up to 64 MB before authentication |
| `app.login.captcha.enabled` | `APP_LOGIN_CAPTCHA_ENABLED` | `false` — whether a sign-in may ask for a picture of digits at all; the panel then says where (V86) |
| `app.login.otp.enabled` | `APP_LOGIN_OTP_ENABLED` | `true` — `false` asks nobody for the one-time code, whatever the panel says: the way back in when messages stop arriving (V86) |
| `app.audit.retention.scheduled.enabled` | `APP_AUDIT_RETENTION_SCHEDULED_ENABLED` | `true` — the nightly `audit_log` purge; `false` leaves only the button on the settings page |
| `app.audit.retention.scheduled.cron` | `APP_AUDIT_RETENTION_SCHEDULED_CRON` | `0 0 4 * * *` |
| `app.audit.retention.scheduled.zone` | `APP_AUDIT_RETENTION_SCHEDULED_ZONE` | `Asia/Tehran` |
| `app.log-sheets.max-assets-per-sheet` | `APP_LOG_SHEETS_MAX_ASSETS_PER_SHEET` | `300` — refused when a **person** creates the work (template save, custom sheet); the scheduler warns and generates anyway. `0` disables the refusal. See [How big a log sheet may get](#how-big-a-log-sheet-may-get) |
| `app.log-sheets.warn-assets-per-sheet` | `APP_LOG_SHEETS_WARN_ASSETS_PER_SHEET` | `150` — a log line for a sheet worth knowing about, below the refusal threshold |
| `app.integration.default-zone` | `APP_INTEGRATION_DEFAULT_ZONE` | `Asia/Tehran` — the zone a zoneless `from`/`to` is read in on the [integration API](#integration-api-for-third-party-systems) |
| `app.integration.default-page-size` | `APP_INTEGRATION_DEFAULT_PAGE_SIZE` | `50` — rows returned when a caller sends no `size` |
| `app.integration.max-page-size` | `APP_INTEGRATION_MAX_PAGE_SIZE` | `200` — the most one integration request may take; a larger `size` is clamped, not refused. Itself capped at `1000` (see [Tuning the page limits](#tuning-the-page-limits)) |
| `app.attachments.storage-dir` | `APP_ATTACHMENTS_STORAGE_DIR` | `./data/attachments` — root for captured photos/voice notes; **back it up with the database** (see [Attachments](#attachments-photo-voice-note--video-fields)) |
| `app.storage.type` | `APP_STORAGE_TYPE` | `filesystem` — or `s3` to keep every file (attachments, reference documents, import files) in one bucket of an S3-compatible store (SeaweedFS, MinIO, Ceph), each under its own folder; [deployment.md «Files in an S3 bucket»](docs/deployment.md#attachments-in-an-s3-bucket) |
| `app.storage.s3.endpoint` / `.region` / `.bucket` / `.prefix` / `.path-style` | `APP_STORAGE_S3_ENDPOINT` … `APP_STORAGE_S3_PATH_STYLE` | blank / `us-east-1` / blank / `logsheet/` / `true` — objects are `<prefix>attachments/<storage_key>`; read only when the type is `s3` |
| `app.storage.s3.access-key` / `.secret-key` | `APP_STORAGE_S3_ACCESS_KEY` / `APP_STORAGE_S3_SECRET_KEY` | from the service's environment, never committed |
| `app.storage.s3.connect-timeout` / `.read-timeout` / `.max-connections` | `APP_STORAGE_S3_CONNECT_TIMEOUT` … | `5s` / `30s` (of silence, not a whole transfer) / `32` |
| `app.attachments.max-file-size-bytes` | `APP_ATTACHMENTS_MAX_FILE_SIZE_BYTES` | `26214400` (25 MB) — outer ceiling; per-kind caps below are what normally apply |
| `app.attachments.max-image-bytes` | `APP_ATTACHMENTS_MAX_IMAGE_BYTES` | `5242880` (5 MB) |
| `app.attachments.max-audio-bytes` | `APP_ATTACHMENTS_MAX_AUDIO_BYTES` | `5242880` (5 MB) |
| `app.attachments.max-video-bytes` | `APP_ATTACHMENTS_MAX_VIDEO_BYTES` | `20971520` (20 MB) |
| `app.attachments.sweep.enabled` | `APP_ATTACHMENTS_SWEEP_ENABLED` | `true` — daily [orphan-file sweep](#orphan-file-sweep) |
| `app.attachments.sweep.grace-hours` | `APP_ATTACHMENTS_SWEEP_GRACE_HOURS` | `24` — safety rail; never lower to minutes |
| `app.attachments.sweep.cron` | `APP_ATTACHMENTS_SWEEP_CRON` | `0 0 2 * * *` — 02:00 daily |
| `app.attachments.sweep.zone` | `APP_ATTACHMENTS_SWEEP_ZONE` | `Asia/Tehran` |
| `app.template-guides.storage-dir` | `APP_TEMPLATE_GUIDES_STORAGE_DIR` | `./data/template-guides` — groundwork, nothing writes it yet |
| `app.import.storage-path` | `APP_IMPORT_STORAGE_PATH` | `./data/imports` |
| `app.import.max-stored-errors` | `APP_IMPORT_MAX_STORED_ERRORS` | `500` |
| `app.import.max-rows` | `APP_IMPORT_MAX_ROWS` | `10000` |
| `app.import.async.core-pool-size` | `APP_IMPORT_ASYNC_CORE_POOL_SIZE` | `1` |
| `app.import.async.max-pool-size` | `APP_IMPORT_ASYNC_MAX_POOL_SIZE` | `1` |
| `spring.servlet.multipart.max-file-size` | `SPRING_SERVLET_MULTIPART_MAX_FILE_SIZE` | `50MB` |
| `spring.servlet.multipart.max-request-size` | `SPRING_SERVLET_MULTIPART_MAX_REQUEST_SIZE` | `50MB` |

> The mobile **scan policy** has no property. It lives in `app_settings` so it can be changed
> from the Settings page without a restart — see [NFC scan policy](#nfc-scan-policy).

### Other fixed settings

| Key | Description | Default |
|---|---|---|
| `spring.jpa.hibernate.ddl-auto` | Schema sync mode (`validate` only; schema is built by Flyway) | `validate` |
| `spring.flyway.locations` | Migration scripts location | `classpath:db/migration` |

### Production sizing (JVM heap, connection pool, HTTP threads)

**Nothing here is set in the repo, and that is deliberate** — Spring Boot's defaults are
workable for the target deployment. This section exists so the numbers are a *reasoned choice*
rather than an accident, and so whoever tunes production starts from a baseline instead of
guessing. Every knob below is commented out in `application.properties`; uncomment (or set the
environment variable) **on the production host only**. Local `mvnw spring-boot:run` should stay
on the defaults.

Assumed box: **~16 GB RAM, 2 CPU cores, ~50 concurrent users, Postgres frequently co-located.**

#### What that box actually has to carry

Worked through against a real target load, with the per-row and per-response figures **measured
on a running instance** rather than estimated. Redo the arithmetic if your numbers differ by more
than a factor of two; the shape of the answer is what matters.

Target load: **100 templates, 10 log sheets per day, ~50 assets each** — so 500 entry rows a day.

| Area | Measured basis | At this load | Verdict |
|---|---|---|---|
| **Log sheet entries** | ~220 bytes per row including indexes | ~40 MB/year | Nothing |
| **`audit_log`** | 680 bytes per row. `LogSheetEntry` is **excluded from auditing**, so a 50-asset submit writes about *one* audit row, not 51 | ~50 MB/year | Nothing. The purge being manual (see [docs/jobs.md](docs/jobs.md#audit-retention-purge)) does not matter at this size |
| **`/api/log-sheets/inbox`** | 42 KB per bundle for a 47-asset sheet; ~12 queries per assigned sheet | 1–3 sheets per operator per **pull** — on sign-in, reconnection, the list page's refresh, a submit, and after a push pass that delivered something; **not** on every 30 s push tick (even at one pull per tablet every 30 s, 50 tablets would be ≈ 60 queries/s) | Comfortable. The ceiling and the three ways out are in [docs/roadmap.md](docs/roadmap.md#3-the-cost-of-apilog-sheetsinbox-per-pull) |
| **100 templates** | One indexed query on `next_run_at` every 60 s | 100 rows scanned at most | Nothing |
| **Web fill page** | 50 assets × ~5 fields ≈ 250 form parameters | Tomcat's limit is 10,000 | Nothing |
| **Asset ceiling** | `app.log-sheets.max-assets-per-sheet` 300, warning at 150 | 50 per sheet | Well clear — no refusals, no warnings |

**The database is not the constraint at this scale.** Under 100 MB a year across everything that
grows. What does need planning is on the next line.

#### Disk for attachments — the one number to plan

The PWA compresses photos to 1600 px at quality 0.8, which lands around **200–400 KB each**.

| How operators actually use it | Per year |
|---|---|
| A photo on **every** asset (500/day) | **40–70 GB** |
| Photos only on exceptions (~10% of assets) | 4–7 GB |
| Video anywhere in the routine (up to 20 MB each) | Much faster than either |

**Attachments are never deleted by age.** The [orphan sweep](#orphan-file-sweep) removes *files
with no row* — it is a consistency job, not a retention policy — so this directory only grows.
Size the volume for the life of the deployment, not for the first year, and remember that this,
not the database, is what makes the backup large.

#### JVM heap — the one that is not a property

There is no `application.properties` key for heap; it is a command-line flag:

```bash
java -Xms512m -Xmx2g -jar backend-offline-first-0.0.1-SNAPSHOT.jar
```

| Situation | Suggested `-Xmx` |
|---|---|
| Postgres on the **same** host (the common case) | **2 GB** |
| Database on a **remote** host | up to **4 GB** |
| Docker, on a **dedicated** 4 vCPU / 16 GB application host ([`deploy/app/docker-compose.yml`](deploy/app/docker-compose.yml)) | **~7.2 GB** — not an `-Xmx` but 60% of the container's 12 GB limit, through the image's `-XX:MaxRAMPercentage=60` |

**Do not hand most of the 16 GB to the JVM.** A large heap does not make this application
faster — it holds little long-lived state. What the extra RAM *is* good for is Postgres's shared
buffers and the OS page cache that makes its reads fast; a 12 GB heap on a co-located box would
starve exactly the cache the database depends on. `-Xms512m` simply avoids a burst of early heap
resizing at startup.

**On a host of its own that argument does not apply, and the Docker deployment uses that.**
Nothing else on the application host wants the RAM, and two things in this application do want
heap headroom: the attachments described in the next paragraph, and the Excel import, which loads
the whole uploaded workbook into memory (`new XSSFWorkbook(...)` in `ExcelImportService`). The
other ~4.8 GB of the container's limit is the JVM's own memory, the `/tmp` tmpfs and the page
cache of the attachment files.

**But do not go below 2 GB on the strength of "it holds little state", because uploads are
not streamed.** `AttachmentStorageService.store(String, byte[], String)` takes the whole file as a
`byte[]` (it hashes and sniffs it before writing), so every upload holds the entire file in heap.
**Downloads are streamed since 2026-11-22** (issue B-15): both download routes return the file as a
`Resource` and Spring copies it from disk in chunks — they used to `Files.readAllBytes` into a
`ResponseEntity<byte[]>` and hold it twice while writing. With the shipped ceilings (25 MB per
file, 20 MB for video, `spring.servlet.multipart.max-request-size` 50 MB) ten concurrent video
uploads are a few hundred megabytes of short-lived garbage, which 2 GB absorbs without noticing. **Raise
`APP_ATTACHMENTS_MAX_FILE_SIZE_BYTES` or `..._MAX_VIDEO_BYTES` and this is the arithmetic that
changes**, not the storage layout. See [docs/roadmap.md](docs/roadmap.md) §18m and
[Where the bytes live](#where-the-bytes-live-and-why-not-in-the-database).

#### HikariCP connection pool

| Key | Boot default | Suggested | Why |
|---|---|---|---|
| `spring.datasource.hikari.maximum-pool-size` | `10` | `10` (up to `15`) | Already right for 2 cores. A pool bigger than the database can usefully run concurrently just moves the queue from the app into Postgres. Raise only if you observe waits on connection acquisition |
| `spring.datasource.hikari.minimum-idle` | = max | `5` | Keeps a warm floor without pinning the full pool |
| `spring.datasource.hikari.connection-timeout` | `30000` ms | `20000` ms | Fails fast and visibly under overload instead of letting every request thread pile up waiting |

Two things in **this** application also draw on that pool, which is easy to forget when sizing it:

- The background workers — audit writes (`app.audit.async.max-pool-size`, up to 4) and Excel
  batch import (`app.import.async.max-pool-size`, 1).
- The **mobile sync batch endpoint**, which runs synchronously, one transaction per item
  (see [Batch size limit](#batch-size-limit)) — so concurrently syncing devices count toward
  pool demand, not just people clicking around the panel.

#### Tomcat HTTP threads

| Key | Boot default | Suggested |
|---|---|---|
| `server.tomcat.threads.max` | `200` | `80` |
| `server.tomcat.threads.min-spare` | `10` | `10` |

At ~50 concurrent users the cap is never reached, so **this changes nothing in normal
operation**. Its value is as a bulkhead: under a burst, 80 threads queue the excess rather than
letting 200 threads contend for 2 cores and a 10-connection pool — which is the difference
between a system that is merely slow and one that stops responding.

#### If you change only one thing

Set `-Xmx`. It is the only setting here that is not already at a sensible default, and the only
one whose absence depends on how the service happens to be started.

### Example: production via environment variables (Linux)

```bash
export SPRING_DATASOURCE_URL=jdbc:postgresql://db-host:5432/offline_first_db
export SPRING_DATASOURCE_USERNAME=app_user
export SPRING_DATASOURCE_PASSWORD=secret
export SERVER_PORT=8081
export APP_AUTH_JWT_SECRET=your-long-random-production-secret
export APP_AUTH_LDAP_ENABLED=true
export APP_AUTH_LDAP_URL=ldaps://dc.site.hnp:636
export APP_AUTH_LDAP_DOMAIN=site.hnp
export APP_AUTH_LDAP_TRUST_SELF_SIGNED=true
# Heap is a command-line flag, not a property — see Production sizing above.
java -Xms512m -Xmx2g -jar backend-offline-first-0.0.1-SNAPSHOT.jar
```

### Example: Windows (PowerShell, current session)

```powershell
$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/offline_first_db"
$env:APP_AUTH_LDAP_DOMAIN = "site.hnp"
$env:APP_AUTH_LDAP_TRUST_SELF_SIGNED = "true"
$env:APP_IMPORT_STORAGE_PATH = "C:\Users\Hadi\Desktop\Temp\appdata"
.\mvnw.cmd spring-boot:run
```

> Spring Boot also accepts relaxed env names (e.g. `SPRING_DATASOURCE_URL` maps to `spring.datasource.url` automatically if you omit the `${...}` placeholders and rely on external configuration only).

---

## Mobile API (Offline Sync)

All endpoints below require an authenticated session (Spring Security) and are protected via `@PreAuthorize`. Paths under `/api/**` are exempt from CSRF.

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/auth/login` | Log in and receive the user's roles/permissions. Optional `deviceLabel` in the body names the device in the admin session list; the login **supersedes** any other active session of that user |
| `POST` | `/api/auth/captcha` | The picture a sign-in needs, or `{"required": false}` (V86) |
| `POST` | `/api/auth/otp`, `/api/auth/otp/resend` | The one-time code, when the login answered `202 OTP_REQUIRED` (V82) |
| `GET`  | `/api/health` | Service health check (no auth required) |
| `GET`  | `/api/bootstrap` | **Preferred** — lightweight session context (see [Mobile bootstrap](#mobile-bootstrap-not-a-full-catalog)) |
| `GET`  | `/api/log-sheets/inbox` | Fetch the inbox: assigned log sheets + the unit's available pool |
| `POST` | `/api/log-sheets/{id}/claim` | Claim a log sheet from the pool |
| `POST` | `/api/log-sheets/{id}/release` | Release a log sheet back to the pool |
| `POST` | `/api/log-sheets/batch` | Submit a batch of completed log sheets (offline sync) |
| `POST` | `/api/log-sheets/progress` | Report partial values from rounds still being walked — never completes anything |
| `GET`  | `/api/log-sheets/{id}/bundle` | Full offline bundle for one log sheet (entries + scoped hierarchy context) |
| `GET`  | `/api/asset-entries/nfc/{nfcTagId}` | Look up an asset by its NFC tag |
| `POST` | `/api/attachments` | Upload one captured photo/voice note (see [Attachments](#attachments-photo-voice-note--video-fields)) |
| `GET`  | `/api/attachments/{id}` | Download an attachment’s bytes |
| `DELETE` | `/api/attachments/{id}` | Delete an attachment and its file |
| `GET` | `/api/forms` | Active forms the caller may file |
| `GET` | `/api/forms/{id}` | One fillable form, with its fields |
| `POST` | `/api/forms/drafts` | Create or update a draft. The field snapshot freezes on the first save |
| `POST` | `/api/forms/submit` | Final submit (`DRAFT` → `SUBMITTED`) |
| `GET` | `/api/form-submissions/changes?after=&through=&since=&size=&generation=` | The caller's own filings, one page of their history at a time (what the tablet reads), and the ones deleted since. 409 `HISTORY_RESYNC` after a restored backup |
| `GET` | `/api/form-submissions/held?ids=` | Which of the caller's own filings the server still has, at most 100 ids |
| `GET` | `/api/form-submissions` | **Removed 2026-12-17** — answers 410 `CLIENT_UPGRADE_REQUIRED`; it was the unbounded array of tablets older than the changes feed |
| `GET` | `/api/form-submissions/{id}` | One filing the caller may see |

### Mobile bootstrap (not a full catalog)

`GET /api/bootstrap` returns a **small** JSON payload (`BootstrapResponse`):

- `serverTime`, `userId`
- `operationalUnits`, `accessibleUnitIds`, `supervisorScopeUnitIds`, `primaryUnitId`
- `attachmentLimits`, `mobilePolicy` — the ceilings and scanning rules the device follows
- `deviceRetention` (V24) — how long the tablet keeps its own copy of a round; see
  [How long a round stays on the tablet](#how-long-a-round-stays-on-the-tablet)
- `tabletVisibility` (V83) — whether this user's tablet shows asset history and reference documents
- `requiredFormLookups` (V29) — lookup lists named by forms the caller may file, leased the
  same way as a round's lists

It does **not** download the plant hierarchy, asset registry, or field definitions. Those come **per log sheet** from `GET /api/log-sheets/{id}/bundle` (entries + scoped context). NFC lookup uses `GET /api/asset-entries/nfc/{nfcTagId}`.

> **Removed:** the deprecated `GET /api/master-data` endpoint, its `GET:/api/master-data` permission, and the unused
> `findByUpdatedAtGreaterThanEqual` repository methods (all leftovers of a delta master-data sync that never shipped)
> have been deleted. `/api/bootstrap` is the only session-context endpoint.

### Idempotency

- Log sheets carry a `localId` in the **batch DTO only** (echoed back in `LogSheetSubmitResult` so the client can correlate results). It is deliberately *not* persisted: `log_sheets` is server-owned and its rows are never created by a client, so the column and its unique constraint were dropped. Log-sheet submit idempotency comes from the sheet's own id + state machine, not from a client key.
- `log_sheet_action_log.client_action_id` serves the same purpose for lifecycle actions (claim/release/complete, etc.) performed offline.
- An ad-hoc form filing **does** persist `local_id` and `client_action_id`. The row can be created on the device. `local_id` is unique per reporter and is how a later draft finds the same filing. `client_action_id` is unique on the final submit: a retry with the same key returns `DUPLICATE` and does not write again.

### Batch size limit

`POST /api/log-sheets/batch` is **synchronous**, and each item commits in **its own transaction**, so a request can partially succeed: a failure on one sheet leaves the sheets before and after it stored. Read the answer item by item. After a lost response, send the unanswered items again unchanged with their original `clientActionId`; a sheet that was already accepted answers `DUPLICATE`.

A request above `app.sync.batch-max-items` (default **500**, env `APP_SYNC_BATCH_MAX_ITEMS`) is refused with `400` and the code `BATCH_TOO_LARGE` before any item is looked at. The tablet then sends the same items in smaller requests. The same limit and code apply to progress, NFC fault reports and round excuses. 500 comfortably covers a heavy offline backlog of one device (tens to low hundreds of sheets) and bounds how long one request holds a server thread.

### API Documentation (OpenAPI / Swagger — admin only)

The `/api/**` endpoints above are also documented live via `springdoc-openapi`, generated automatically from the `@RestController` classes in `controller/` — any new endpoint you add shows up with no extra work (no manual registration, unlike permissions). It's enabled in **every environment, including production**, but the docs themselves are gated behind the `GET:/v3/api-docs/**` permission (seeded in `V1__initial_schema.sql`, `ADMIN` only) — same pattern as [Actuator](#operations-monitoring-actuator).

- Swagger UI: `http://localhost:8081/swagger-ui.html`
- Raw OpenAPI spec: `http://localhost:8081/v3/api-docs`

Both require an authenticated **web panel** session (log in at `/login`) with the `ADMIN` role — an anonymous or non-admin request redirects to `/login`, same as any other admin-only page. Only `/api/**` is scanned (`springdoc.paths-to-match`) — the Thymeleaf admin panel (`web/`) is server-rendered HTML, not a machine-consumed API, and is intentionally excluded. Use the **Authorize** button in Swagger UI with a token from `POST /api/auth/login` to try endpoints that require it.

---

## Integration API for third-party systems

A read-only surface for external software — an ERP, a CMMS, a historian — to pull **completed**
log sheets and, for a key allowed them, **finished form filings**. It is deliberately **not** part
of the mobile API and **not** reachable with a user account.

> **Hand [docs/integration-api.md](docs/integration-api.md) to whoever writes the client.** It is
> the complete, self-contained consumer guide: every parameter and field, the enumerations, the
> error codes, the value shape of each field type, worked recipes for incremental pulls, the three
> things that catch every integrator out, and a go-live checklist. This section is the operator's
> half — issuing a key, revoking it, and what the plant sees.

| | |
|---|---|
| Base path | `/integration/v1` |
| Authentication | `X-API-Key: lsk_…` header, and nothing else |
| Methods | `GET` only |
| Errors | JSON, **English**, with a stable machine-readable code |
| Timestamps | ISO-8601 UTC (`2026-08-19T07:12:33Z`) |

**Why a separate chain rather than a service account.** A service user would have inherited the
whole user model — a role, unit assignments, a password policy, a login-attempt lock, a mobile
session row — and all three access layers that assume a human principal. The requirement is the
opposite. `/integration/**` is its own `SecurityFilterChain` at `@Order(0)`: it has no session,
no CSRF, no CORS, no form login, and no entry point that redirects. A browser cookie cannot reach
it, a JWT cannot reach it, and an API key cannot reach `/api/**` or the panel. Full reasoning in
[docs/security.md §7](docs/security.md#7-the-fourth-authentication-surface--integration-api-keys).

### Issuing and revoking a key

Admin panel → **کلیدهای یکپارچه‌سازی** (`/integration-keys`), ADMIN only.

1. **Create** — give the target system a name (one live key per system) and optionally a
   description and an expiry date.
2. **The key is shown once.** Format `lsk_<keyId>_<secret>`. Only a SHA-256 hash is stored, so it
   cannot be recovered — if it is lost, revoke it and issue a new one.
3. **Disable / enable** — a reversible pause. "Stop this integration until their migration
   finishes."
4. **Revoke** — permanent, with a reason. The row stays so past usage remains attributable, and
   the same client name can be re-issued immediately (rotation).

**An expired key cannot be extended.** Expiry is not a switch that can be pushed forward: revoke
the expired key, then issue a new one. The new key is a new secret, which is the point — a
credential that has run its term is replaced, not renewed.

One key per client at a time, and **"one" counts every row that has not been revoked** — so an
expired or disabled key still occupies the slot and blocks re-issue until it is revoked. The
create form says which case it hit rather than lumping all three together:

| If the client already has a… | The page says | Do this |
|---|---|---|
| working key | «برای این سیستم یک کلید فعال وجود دارد…» | nothing — it already works |
| disabled key | «…یک کلید غیرفعال وجود دارد…» | re-enable it, or revoke and re-issue |
| expired key | «کلید قبلی این سیستم منقضی شده است. کلید منقضی قابل تمدید نیست…» | revoke it, then create a new one |

Every request is written to `api_key_usage` and shown beneath the key list: client, endpoint,
filters, outcome, row count, duration, IP, time. Refusals are recorded too — a run of
"کلید نامعتبر" from one address is how you find out somebody is guessing keys. Rows are purged on
the same retention as the audit trail ([docs/jobs.md](docs/jobs.md#integration-usage-purge)).

> **The caller is told less than the log records.** Missing, malformed, unknown, wrong-secret,
> disabled, revoked and expired keys all answer the same `401 unauthorized`. Telling somebody
> holding a key they should not have that it is "merely disabled" tells them what to try next.
> The real reason is in the usage log, where an administrator can read it and the caller cannot.

### `GET /integration/v1/log-sheets`

Finished log sheets whose completion instant falls in the range, paginated.

| Parameter | Required | Meaning |
|---|---|---|
| `from` | **yes** | Start of range, **inclusive** |
| `to` | **yes** | End of range, **exclusive** |
| `window` | no | Which instant the range is on: `COMPLETED` (default), `APPROVED`, or `UPDATED` for every later change, a round opened again included (`REOPENED`) |
| `statuses` | no | Comma-separated: `SUBMITTED`, `APPROVED`, `VOIDED`, `EXPIRED`, `CANCELLED`. Default is **both completed statuses** — `SUBMITTED` and `APPROVED` |
| `unitId` | no | Operational unit(s). Omit for **every** unit |
| `templateId` | no | Template(s). Omit for **every** template, custom sheets included |
| `assets` | no | `WITH` (equipment rounds) / `WITHOUT` (questions-only rounds) / `ANY` — the default |
| `classId` | no | Asset class(es) — matches a round that covered at least one asset of that class |
| `assetId` | no | Asset(s) — one machine's whole history |
| `scanMode` | no | `NFC`, `QR`, `NFC_OR_QR`, `NONE` — the mode frozen onto the round |
| `origin` | no | `SCHEDULED` or `MANUAL` |
| `severity` | no | `OK`, `WARNING`, `DANGER` — a round where at least one asset recorded it. `WARNING,DANGER` is "rounds with a problem" |
| `category` | no | Log-sheet category code(s), case-insensitive — the category frozen onto the round. A code that names no category matches nothing |
| `page` | no | Zero-based. Default `0` |
| `size` | no | Default and maximum are **server configuration** — `app.integration.default-page-size` / `app.integration.max-page-size`, `50` and `200` as shipped. A larger request is clamped and the effective value comes back as `size` (see [Tuning the page limits](#tuning-the-page-limits)) |

Accepted date formats — `2026-08-01T00:00:00Z` (preferred), `2026-08-01T00:00:00+03:30`,
`2026-08-01T00:00:00` (read in `app.integration.default-zone`, default `Asia/Tehran`), or
`2026-08-01` (midnight in that zone).

**The range is half-open, `[from, to)`.** So `from=2026-08-01&to=2026-09-01` is exactly August,
and yesterday's `to` can be reused verbatim as today's `from` with no overlap and no gap — which
is what a polling integration actually does.

**Which timestamp is matched depends on the status**, because "when did this finish" is a
different column per state: `completed_at` for `SUBMITTED`/`VOIDED`, `expired_at` for `EXPIRED`,
`cancelled_at` for `CANCELLED`. Every row echoes the one that matched as `finalizedAt`.

Every list-valued filter takes one value or several, comma-separated (`unitId=3,7`), up to 100 per
parameter; values within one parameter are OR and the parameters combine with AND. An unknown
value is a **400** naming the parameter, while a well-formed id that matches nothing is simply an
empty page. `assets=WITHOUT` together with `classId`, `assetId` or `severity` is refused as
contradictory — those three select rounds by something recorded against an asset, and a round with
no assets has nothing to match.

```bash
curl -H "X-API-Key: lsk_xxxx_yyyy" \
  "http://localhost:8081/integration/v1/log-sheets?from=2026-08-01&to=2026-09-01&statuses=SUBMITTED,EXPIRED&size=50"
```

```json
{
  "items": [
    {
      "id": 3,
      "templateId": 1,
      "templateName": "لاگ شیت پمپ های واحد 01",
      "scopeSummary": "location:180",
      "status": "SUBMITTED",
      "origin": "MANUAL",
      "scanMode": "NFC",
      "unit": { "id": 3, "code": "OP-UNIT-01", "name": "واحد عملیاتی 01" },
      "dueAt": "2026-08-14T14:13:34.374Z",
      "completedAt": "2026-08-14T14:06:04.467Z",
      "submittedAt": "2026-08-14T14:06:04.467Z",
      "finalizedAt": "2026-08-14T14:06:04.467Z",
      "approvedAt": null,
      "approvedBy": null,
      "assignedTo": { "username": "a.saljooghi", "fullName": "احمد سلجوقی", "personnelCode": "4996" },
      "completedBy": { "username": "a.saljooghi", "fullName": "احمد سلجوقی", "personnelCode": "4996" },
      "operatorName": "احمد سلجوقی",
      "assetCount": 47,
      "attachmentCount": 2
    }
  ],
  "page": 0, "size": 50, "totalElements": 15, "totalPages": 1, "hasNext": false, "next": null
}
```

> **Unfinished sheets never leave through this API.** `PENDING`, `ASSIGNED` and `IN_PROGRESS` are
> half-recorded work whose values and status will still change. Asking for one is a **400**, not
> an empty page — silently dropping it would let a caller conclude that no round is ever in
> progress. The terminal-status filter is written into the repository query itself, so no route
> into that method can bypass it.

### `GET /integration/v1/log-sheets/{id}`

The same sheet in full: the frozen parameter schema, every asset, and the values recorded against
each.

```bash
curl -H "X-API-Key: lsk_xxxx_yyyy" http://localhost:8081/integration/v1/log-sheets/3
```

```json
{
  "summary": { "id": 3, "status": "SUBMITTED", "…": "as above" },
  "fields": [
    { "key": "Temperature", "label": "دما", "dataType": "number", "unit": "C", "required": false, "classId": 1, "order": 1 }
  ],
  "assets": [
    {
      "asset": {
        "id": 1, "code": "ASET-PK-0102-P2", "name": "Corrosion Inhibitor Hand Pump",
        "className": "Pump", "subFunctionCode": "PK-0102-P2",
        "subFunctionTag": "PK-0102-P2", "nfcTagId": "PK-0102-P2"
      },
      "values": [
        { "key": "Temperature", "label": "دما", "unit": "C", "dataType": "number", "value": "14", "attachments": [] },
        { "key": "Pic", "label": "تصویر", "dataType": "image", "value": null, "attachments": [] },
        { "key": "Audio", "label": "صدا", "dataType": "audio", "value": null,
          "attachments": [
            { "id": "b94ecdd6-…", "kind": "AUDIO", "mimeType": "audio/webm",
              "sizeBytes": 8351, "durationMs": 3058, "capturedAt": "2026-08-14T14:08:00.230Z" }
          ] }
      ],
      "maxSeverity": "WARNING",
      "breachedFields": ["Temperature"],
      "filledAt": "2026-08-14T14:05:11.023Z",
      "filledBy": { "username": "a.saljooghi", "fullName": "احمد سلجوقی", "personnelCode": "4996" },
      "entrySource": "PWA_MANUAL"
    }
  ],
  "sheetForm": null,
  "expiredAt": null,
  "cancelledAt": null
}
```

`maxSeverity` and `breachedFields` are the part an external maintenance system will usually act
on. A parameter the operator left blank is published with `value: null` rather than omitted —
a missing reading is information.

**A choice from a reference list** (`dataType` `lookup` / `lookupmulti`, roadmap §31) is published
as `{ "code", "label", "state" }` (an array for `lookupmulti`): group by `code`, show `label` — the
name as it read when the answer was given — and treat `state` `INACTIVE` / `UNKNOWN` as an accepted
answer worth a second look, never an error ([integration-api.md](docs/integration-api.md) §8).

**`sheetForm` is the round's own questions and answers** — asked once for the whole round rather
than per asset — with the questions, the values in schema order, and who answered them when and
from where. It is `null` when the round asked nothing, which is most rounds, so a consumer written
before it existed reads exactly what it read before. A **questions-only** round (`assets=WITHOUT`
on the list) has `assets: []` and all of its content here, which is why a consumer that reads only
`assets` would see such a round as empty.

**Attachments are announced, and served only to a key allowed files (V69).** Every attachment in a
detail carries its metadata, its `sha256` and a `contentPath`; `GET` on that path returns the file,
streamed, with an `ETag`, `Range` support and `Content-Disposition: attachment` — but only for a key
whose page has «اجازه دریافت فایل پیوست‌ها» ticked (off by default), and only through a round or
filing the same key may already read. Each key may have two downloads running at once
(`app.integration.attachments.max-concurrent-per-key`). The full contract is
[docs/integration-api.md §9](docs/integration-api.md#9-attachments--metadata-and-downloading-the-files).

A `404` is returned both for an id that does not exist and for one whose sheet is still in
progress. The two are deliberately indistinguishable — otherwise the endpoint becomes a probe
for which ids are live work.

### Errors

```json
{ "error": "invalid_request", "message": "'from' is not a valid date-time: '01/08/2026'. …" }
```

| `error` | HTTP | When |
|---|---|---|
| `unauthorized` | 401 | Any problem with the key — no more detail, by design |
| `invalid_request` | 400 | A bad date, an unsupported status, a missing parameter |
| `not_found` | 404 | No **finished** log sheet with that id — or one outside the key's scope |
| `forbidden` | 403 | The key is limited to some statuses and the request names another (V20); or the key may read no form filing and called `/form-submissions` (V68); or the key may not download attachment files and asked for one (V69) |
| `too_many_requests` | 429 | A file download while the key already has as many running as allowed (V69); `Retry-After` says when to retry |
| `storage_unavailable` | 503 | A file download while the file store (disk or S3) is not answering (V69) |
| `internal_error` | 500 | Anything unhandled. Never carries the exception text |

English rather than Persian on this surface only: the consumer is software whose code has to
branch on *what* went wrong, and a localised sentence is not a contract. The `error` code is
stable; the `message` is for whoever reads the integrator's logs.

### Tuning the page limits

```properties
app.integration.max-page-size=${APP_INTEGRATION_MAX_PAGE_SIZE:200}
app.integration.default-page-size=${APP_INTEGRATION_DEFAULT_PAGE_SIZE:50}
```

The right page size depends on the integration — a nightly bulk pull and a minute-by-minute
poller want very different ones — and neither is worth a redeploy to change.

A request above the maximum is **clamped, not refused**, and the effective size comes back as
`size` in the response, so a caller can tell it is being clamped instead of quietly walking a page
size the server never applied.

The configured maximum is itself capped at **1,000**. A properties file is exactly where an extra
zero gets typed, and one request is the unit of work the server has to hold in memory and
serialise; a value above the ceiling is clamped and logged at **WARN on startup** rather than
applied silently. A default larger than the maximum is pulled down the same way, so a request that
asks for nothing can never receive more rows than one that asks explicitly.

Both are read once at startup. Changing them needs a restart — they bound a request, not a
tenant, and a limit that can move under a running poller is harder to reason about than one that
cannot.

### What is deliberately not exposed

Responses are built from dedicated DTO records, never from entities or the mobile DTOs, so
anything added to a shared type later is **not** published until somebody adds a line to those
records. Integration tests assert the absence by scanning the serialised JSON, so a leak fails
the build.

Withheld: `sync_status`, `synced_at`, `draft_saved_at`, `client_action_id`,
`field_definitions_snapshot` on the summary, `notes` (internal supervisor commentary), all
internal user ids, `nfc_serial` (an anti-cloning control — one that has been published is not
one), `storage_key`, and every personal field on a user beyond username, full name and personnel
code. People are identified by **personnel code**, which is what an HR or ERP system already
holds; publishing our internal `users.id` would turn a private key into a shared one that can
never be changed.

### Form filings — `GET /integration/v1/form-submissions` (V68)

The key's page has a third box in «محدوده دسترسی»: **فرم‌ها** — «بدون دسترسی به فرم‌ها» (the
default, and what every key issued before V68 has), «همه فرم‌ها», or «فرم‌های انتخاب‌شده» with the
forms ticked. Each form granted or withdrawn is its own `audit_log` row; the list shows the choice
in the «محدوده دسترسی» column and in the Excel file's last column.

| Parameter | Meaning |
|---|---|
| `from`, `to` | the half-open window, as above |
| `window` | `SUBMITTED` (default, `submitted_at`) or `UPDATED` (`updated_at` — the incremental pull) |
| `statuses` | `SUBMITTED`, `APPROVED`, `VOIDED`; default the first two. `DRAFT` is a 400 |
| `formId`, `formCode`, `unitId`, `assetId` | narrowing filters, comma-separated |

`GET /integration/v1/form-submissions/{id}` returns the filing with its frozen fields, every
answer (lines as their rows, attachments as metadata), its review history and its revision count.
A draft — including a filing reopened for correction — is never published, and its id answers 404.
Since V74 each filing also carries `approvalPolicy` (frozen at submit), `verificationNumber`,
`validFrom` and `validUntil`: a `SUBMITTED` filing of a form that requires approval is published
but **not yet accepted** — wait for `APPROVED`.
The full contract is [docs/integration-api.md §17](docs/integration-api.md#17-form-filings--get-form-submissions).

### Limits and what is not built

- **No unit scoping on the key** in this phase — a key sees every unit, and the caller narrows
  with `unitId`/`templateId`. A deliberate first-phase decision, not an oversight: a
  `scope_unit_ids` column is a small migration and the scope machinery it would drive exists.
- **No write endpoints.** `GET` only.
- **No attachment download.**
- **No webhooks or push.** The integration polls.

The endpoints appear in the OpenAPI spec (`/v3/api-docs`, `/swagger-ui.html`) alongside the
mobile API, so an administrator can hand an integrator a generated spec rather than a prose
description that drifts. The spec itself stays ADMIN-only — it documents the API, it does not
grant access to it.

---

## Attachments (photo, voice note & video fields)

An asset class field can have data type **`image`**, **`audio`** or **`video`** (chosen in
*Asset Classes → Fields*). The operator captures it against that field — on the tablet in the
mobile app, or by attaching a file on the web fill page — and it syncs like any other answer.

**The id must be a UUID, and the server refuses anything else.** It is minted by the client so a
retry is idempotent, and it becomes the file name — which is why its shape is checked rather than
repaired. The check used to be a silent strip of everything outside `[A-Za-z0-9-]`, so `<uuid>` and
`<uuid>!` named one file; since the file is written before the row is inserted, the second upload
replaced the first's bytes and the failed insert then rolled back the database without them. The
storage path is global while only the row is scoped to a sheet, so that overwrote photographs on
sheets the uploader could not even see. Ids are also lower-cased, which closes the same collision
between `ABC-…` and `abc-…` — on a case-insensitive filesystem those named one file while the
unique constraint, comparing two different strings, never fired at all.

### Where the bytes live, and why not in the database

`log_sheet_entries.form_data` stores **references, never the media**:

```json
{ "pump_photo": { "type": "attachment", "ids": ["a7f3…", "b2c1…"] } }
```

An ad-hoc form filing stores the same reference shape in `form_submissions.form_data`. On the
panel, photo, audio and video use `att-uploader` and are offered only after a draft exists
(«ذخیره پیش‌نویس» until then). After the filing is `SUBMITTED` or `APPROVED`,
`POST /api/attachments` with `formSubmissionId` accepts a file only from the author, and only
when that id is already named in `form_data` for that field. A new id, another field, another
person, and a `VOIDED` filing are refused. Deleting a form file stays draft-only.

Base64 in `form_data` was rejected on purpose. It inflates by a third, and it would put binaries
inside a `jsonb` column that every log-sheet read, every mobile bundle and every database backup
then has to carry. At this project's own target load — a daily sheet of ~50 assets — photos come
to tens of GB a year: perfectly fine on a disk, ruinous inside the database.

The bytes go to the filesystem instead, under a configurable root:

```properties
app.attachments.storage-dir=${APP_ATTACHMENTS_STORAGE_DIR:./data/attachments}
app.attachments.max-file-size-bytes=${APP_ATTACHMENTS_MAX_FILE_SIZE_BYTES:26214400}
```

Files are date-sharded as `2026/08/07/<uuid>.<ext>` so no single directory ever accumulates a
year of uploads. **Back this directory up alongside the database** — the two are only meaningful
together: a row without its file cannot be shown, and a file without its row is unreachable.

**Or in an S3 bucket.** `APP_STORAGE_TYPE=s3` keeps the same keys under
`<prefix>attachments/` in one bucket of an S3-compatible store on the plant network (SeaweedFS,
MinIO, Ceph) — and with them every other file the application keeps: reference documents under
`<prefix>reference-documents/` and import files under `<prefix>imports/` (roadmap §63). Uploads, downloads (with `Range`), deletes and the orphan sweep behave the same;
the client sees no difference and the bucket is never exposed to it. Switching an installation
that has files is a copy, then a check that «رکورد بدون فایل» in «تنظیمات» is 0 — see
[deployment.md «Attachments in an S3 bucket»](docs/deployment.md#attachments-in-an-s3-bucket),
which also says why file-management's `/s3` cannot hold photos yet.

The `attachments` table records `id` (a UUID minted by the client), `log_sheet_id`, `asset_id`,
`field_key`, `kind`, `mime_type`, `size_bytes`, `sha256`, `width`/`height`/`duration_ms`,
`storage_key`, `uploaded_at` and `created_by_user_id`. `storage_key` is the indirection that
lets an S3 bucket replace the filesystem without a schema change — it now does, by setting.

### Limits, and where they are set

Five ceilings are edited by an administrator in **Settings → پیوست‌ها** and apply **per field per
asset** — not per log sheet. Three photos of one pump is the useful case; three photos spread
across a 50-asset sheet would be no limit at all.

| Setting | Default | Allowed range |
|---|---|---|
| Max images per field | 3 | 1–10 |
| Max audio clips per field | 1 | 1–10 |
| Max videos per field | 1 | 1–10 |
| Max audio duration | 120 s | 5–600 s |
| Max video duration | 120 s | 5–600 s |

They are stored in `app_settings` and reach the mobile app through `GET /api/bootstrap`, which
the PWA already calls on every reconnect. So an administrator changes them once in the panel and
every tablet follows automatically — **the device never edits them**; the app's Settings screen
shows them read-only, and only to admins.

### Marking up a photo before it is attached

The same Settings section carries one switch: **علامت‌گذاری روی عکس در اپلیکیشن موبایل**
(`attachments.image_annotation_enabled`, **on by default**).

With it on, the PWA shows a review step after every photo instead of storing it straight away.
The operator can draw freehand, add an arrow or a box, and place a short text label, with undo,
redo, clear, a colour and three pen widths — then **ذخیره**, **گرفتن دوباره** (discard and
reopen the camera), or **انصراف**. The marks are burned into the image before it is stored, so
the attachment that syncs and the one a reviewer opens in the panel are the same annotated file;
there is no separate overlay to render and nothing extra crosses the wire. Confirming without
drawing anything stores the original bytes untouched.

The point is evidential. A photo of a pump skid shows a reviewer a pump skid; the same photo
with a circle round the weeping gland shows them what the operator was standing there looking
at. That has to be recorded at the equipment, by the person who saw it.

Switching it off returns the tablets to plain capture on their next bootstrap — the photo is
compressed and saved exactly as before, with no extra step.

### NFC scan policy

**Settings → اسکن NFC در اپلیکیشن موبایل** (`nfc.strict_serial_match`, **on by default**)
decides whether a scan in the PWA must match both the tag's Record 1 payload **and** the chip's
hardware serial recorded against the asset.

**It is an admin setting, not a device one.** It used to be a switch on each tablet, which meant
the integrity of every reading depended on a control an operator could reach — and left two
tablets in the same plant able to disagree about what a valid scan is. It now ships to every
device in the same `/api/bootstrap` response as the attachment ceilings, so the plant has one
answer and a change reaches the fleet on the next reconnect.

It is stored in `app_settings` rather than a property **so it can be changed without a
restart**. That matters for the one case that actually needs it: a site whose assets have no
serials recorded yet has *every* scan rejected, and waiting for a deployment window to unblock
the shift is not an option. Relax it, record the serials, switch it back.

> Understand what switching it off costs before doing it. Record 1 can be copied onto any blank
> tag, so with the check off, a scan no longer proves the operator was in front of the
> equipment — which is the entire reason the NFC step exists. The Settings page says as much
> next to the switch.

> **Typing a tag instead of scanning it is a permission, not a setting.** The PWA's manual-entry
> box appears for whoever holds `GET:/log-sheets/{id}/fill` — supervisors and senior operators —
> and for nobody else. The device switch that used to grant it to everyone on a tablet is gone.
> Separately, an operator who files an **NFC fault report** unlocks manual entry for that one
> asset, which is what turns a broken chip into a maintenance ticket instead of a silent bypass.

Both clients enforce them so an operator gets a clear message before wasting a capture, and the
server enforces them again on upload. That repetition is deliberate: a client is not a trust
boundary, and a stale tablet or a hand-rolled request must not be able to plant a thirtieth
photo. Counting is per *kind*, so a voice note never consumes a photo slot, and deleting an
attachment frees its slot — otherwise an operator who took a bad photo at the ceiling could
never replace it. An idempotent retry at the ceiling is not counted as a new file.

### How long a round stays on the tablet

**Settings → نگهداری راند روی تبلت** (V24, roadmap §41). The tablet deletes its own copy of a
round once it no longer needs it; these three settings decide when. **Nothing is deleted on the
server** — the round stays there under its own rules.

| Setting | Key | Default | Allowed range |
|---|---|---|---|
| نگهداری راندِ ارسال‌شده (ساعت) — a round the server **accepted**, kept as history | `device.synced_retention_hours` | 24 | 1–720 |
| پاک‌کردن خودکار راندهای ارسال‌نشده — whether a round that **never reached the server** is ever purged | `device.unsynced_purge_enabled` | **off** | — |
| نگهداری راندِ ارسال‌نشده (ساعت) — used only when the switch is on | `device.unsynced_retention_hours` | 168 | 72–8760 |

«Never reached the server» means not applied: refused by it, or a draft whose deadline passed.
The switch is off by default and off means never. Before V24 the tablets deleted these after 7
days and 24 hours on constants compiled into the app. **On, it purges only such a round whose
readings the server holds for review** (kept since V25) — never one whose readings exist only on
the tablet, which is what the tablet's «ارسال‌نشده» count and «نشست‌های اپ موبایل» show (PWA issue
P-05, 2026-11-18).

Whatever the values: an active draft, a round waiting to sync, a file waiting to upload, a
reopened round inside its new deadline, and a round whose readings only the tablet holds are never
purged — unless the ceiling below is on. The values reach every tablet through
`GET /api/bootstrap` — within the hour on a running app, at once after the operator signs in
again — and an offline tablet keeps the last ones it saw; a tablet that has never talked to a
server with this setting keeps the old constants. The app's Settings screen shows them read-only
to admins. The contract is in [docs/log-sheets.md](docs/log-sheets.md) («How long a round stays on
the tablet»).

#### The hard age ceiling (`V77`)

**Settings → نگهداری راند روی تبلت → «حداکثر عمر دیتا روی تبلت (روز)»** (`device.max_data_age_enabled`,
**off by default**; `device.max_data_age_days`, 7–365, default 30). For data that must not stay on a
tablet for ever: everything nobody has touched for that many days leaves the device, **work that never
reached the server included** — rounds, archived copies, forms, files, NFC fault reports and unsaved
form input. It works offline and with nobody signed in, as soon as the app opens.

The dashboard and the sign-in page announce undelivered work three days ahead, and nothing undelivered
goes sooner than a day after its first announcement. Afterwards the panel lists what was removed, from
which tablet and whose, at **«دیتای پاک‌شده از تبلت‌ها»** (`/device-data-purges`, with «خروجی اکسل») —
never the readings themselves, which are gone. A tablet that is never opened again deletes nothing: for
a lost one, revoke it with a wipe and rely on Android's encryption. Rules:
[docs/log-sheets.md](docs/log-sheets.md#data-age-ceiling).

### Byte ceilings, and the video decision

Byte caps are **server properties, not admin settings** — an administrator reasons in "how many
photos", and a byte cap set by hand is likelier to be wrong than useful:

| Property | Default |
|---|---|
| `app.attachments.max-image-bytes` | 5 MB |
| `app.attachments.max-audio-bytes` | 5 MB |
| `app.attachments.max-video-bytes` | 20 MB |
| `app.attachments.max-file-size-bytes` | 25 MB (outer ceiling for any kind) |

Video is the one that needed a real decision, because unlike a photo it **cannot be cheaply
re-encoded on the device afterwards** — the constraints handed to `getUserMedia` and
`MediaRecorder` at capture time are the only lever there is. The app records at **480p
(854 px long edge), 700 kbps video + 24 kbps mono audio**, which is about 88 KB/s, so the
default two minutes lands near **10.5 MB**.

480p rather than 720p is deliberate: a leak, a flame, a vibrating coupling or a gauge sweeping
is entirely legible at that size, and 720p would roughly double the bytes for no diagnostic
gain on a network that also has to carry everything else.

A bitrate is a **hint, not a promise** — a high-motion scene (steam, spray, a swinging torch)
makes the encoder overshoot badly. So the app also enforces a hard byte ceiling *while
recording* and stops early at 15 MB, below the server's 20 MB. Stopping early keeps what was
captured; letting it run would mean the server refusing the whole clip after the operator had
already filmed it. When that happens the app says so rather than leaving a mysteriously short
video.

**Storage arithmetic worth doing before raising anything.** At the defaults, one asset carrying
three photos and a voice note is roughly 1.2 MB. A daily 50-asset sheet is ~60 MB, about
**22 GB a year**. Add one 120-second video per asset and the same sheet becomes ~530 MB a day,
**190 GB a year**. Video is the setting that changes the storage plan, which is why the
duration ceiling exists and why the default count is 1.

### Endpoints

| Method | Path | Notes |
|---|---|---|
| `POST` | `/api/attachments` | `multipart/form-data`: `id`, `logSheetId`, `assetId`, `fieldKey`, `file`, optional `width`/`height`/`durationMs` |
| `GET` | `/api/attachments/{id}` | Returns the bytes inline with the detected content type, `Cache-Control: max-age=30d, private` |
| `DELETE` | `/api/attachments/{id}` | Removes the row, then the file |
| `POST` | `/log-sheets/{id}/attachments` | **Web panel** upload from the fill page (session auth + CSRF) |
| `POST` | `/log-sheets/{id}/attachments/{attachmentId}/delete` | Web panel delete |
| `GET` | `/log-sheets/{id}/attachments/{attachmentId}` | Web panel view — see [Viewing attachments](#viewing-attachments-in-the-admin-panel) |

Each has its own permission, granted to `SUPERVISOR`, `OPERATOR` and `SENIOR_OPERATOR` (and to
`ADMIN`/`HIGH_USER` through the blanket grants). `GET /api/log-sheets/{id}/bundle` embeds
attachment **metadata** so a device that re-downloads a sheet knows what exists and can fetch
each file on demand — the bundle itself never carries bytes.

### What the server refuses, and why

- **Access is decided by the owning log sheet, not by knowing an id.** Every route resolves the
  sheet through the same unit-scope rule as the rest of the app, so a user outside the owning
  unit gets `403` even with a valid UUID. This includes the idempotent re-upload path, which
  returns an existing row before any other lookup.
- **The declared content type is ignored.** The real type is read from the file's magic bytes.
  A client can label an executable `image/webp`; only the leading bytes tell the truth, and
  serving it back later under the claimed type would be the exploit. Bytes matching nothing
  known are refused outright.
- **The field must actually accept that kind of media**, according to the sheet's own frozen
  `field_definitions_snapshot` — not the request, and not the live class schema. A photo cannot
  be attached to a numeric field, and audio cannot be attached to an image field.
- **Files over `app.attachments.max-file-size-bytes` are rejected**, as are empty ones.

### Idempotency and retries

The attachment id is minted by the client, which makes an upload safely repeatable: a tablet on
a weak link that never saw the response re-sends the same id and gets `200` with the existing
row rather than a second copy. The stored bytes are **not** rewritten on a retry — the first
upload won, and differing bytes under the same id mean a client bug, not a correction.

Attachments deliberately do **not** ride inside `POST /api/log-sheets/batch`. That submission
has to stay small and atomic; one photo inside it would mean every dropped connection retried
the whole shift's readings. Instead the sheet submits with ids only, and each file uploads
separately afterwards — so a dropped connection costs exactly one file. See the PWA's
`services/sync/attachmentSync.ts` for the client half.

### Viewing attachments in the admin panel

A log sheet's detail page renders media as a row of **64 px tiles** — click one and it opens
full size in a lightbox (image, audio player or video player, whichever it is), with size and
duration under each tile. The same rendering appears on the voided-submission page, so a
supervisor comparing what a late operator sent against the authoritative entries sees both sets
side by side.

Small tiles rather than inline players is a deliberate correction: one pump entry can carry
three photos, a voice note and a video, and at full size a single asset pushed the readings —
the actual record — off the screen. The lightbox is one click away and closes on Escape or an
outside click; opening it clears the previous media so a voice note never keeps playing behind
a closed overlay.

The lightbox is a few lines of self-hosted CSS and JavaScript (`/js/attachments.js`), not a
library — see [Offline by construction](#offline-by-construction).

**The web fill page can attach files too.** Media fields there render a real upload control
(previously they rendered as a plain text box, which was simply broken). Each file uploads on
its own request and the returned id is kept in a hidden input the ordinary form submit carries —
the same split the mobile app uses, so one large file cannot fail a whole sheet's submission.
Images are re-encoded in the browser to the same 1600 px / WebP budget before upload, and clip
durations are measured client-side so an over-length file is refused before it is sent.

The bytes come from a **second route**, `GET /log-sheets/{id}/attachments/{attachmentId}`, not
from `GET /api/attachments/{id}`. This is not duplication — the two live on different security
chains. `/api/**` is stateless and JWT-only, so a browser holding a panel session gets `401`
from it and an `<img src="/api/attachments/…">` would simply show a broken image. The web route
is authenticated by that session instead.

Both routes **stream** the file from disk and answer a `Range` request with `206 Partial Content`
(issue B-15, 2026-11-22), which is what lets the panel's `<video>` seek; a request without `Range`
gets the whole file with `200` and `Accept-Ranges: bytes`, so the tablet's whole-file fetch is
unchanged.

Access is unchanged in substance: the sheet id is part of the path, the attachment is verified
to belong to that sheet, and the sheet's own visibility rule decides. Pairing your sheet id
with someone else's attachment id is refused. The route reuses the `GET:/log-sheets/{id}`
permission deliberately — anyone who may open a sheet may see the evidence attached to it — so
no new permission row or migration is involved.

A reference whose row is gone renders as «فایل پیوست در دسترس نیست» rather than a broken image
tag: a partially-restored sheet should look partially restored, not complete.

### Offline by construction

Neither the panel nor the app fetches anything from the internet at runtime. This was audited,
not assumed:

| Asset | Where it comes from |
|---|---|
| Bootstrap CSS/JS, Bootstrap Icons | **webjars** — Maven dependencies packaged inside the jar, served from `/webjars/**` |
| Vazirmatn font | `src/main/resources/static/fonts/`, referenced by a local `@font-face` |
| Attachment gallery + lightbox | `/js/attachments.js` and `/css/app.css` — written here, no library |
| Date picker | `/vendor/mds-bs-datetimepicker/`, with one local change: it opens on the site's time (Tehran), never on the browser's (AGENTS.md #351) |
| PWA fonts, React, MUI | bundled into `dist/assets/` by Vite; the built CSS references only `/assets/*.woff2` |

There is no `<script src="https://…">`, no `@import` of a remote stylesheet, no `url(http…)` in
any CSS, and no `fetch()` to an absolute host anywhere in either build output. A plant network
with no route to the internet runs both surfaces fully, which is the point — a CDN reference
would not be a convenience here, it would be a latent outage.

To keep it that way: add front-end libraries as webjars (panel) or npm dependencies (PWA), never
as a script tag.

### Voiding a sheet

Voiding is a **soft, reversible** status change — the readings are preserved and excluded from
parameter reports until someone un-voids the sheet. Attachments follow the same logic and are
left completely alone: files stay on disk, rows stay in the table, and both upload and download
keep working. Destroying the evidence on void would make the un-void meaningless, and access
control here is about the operational unit rather than the sheet's status.

That also covers the realistic race — a sheet syncs, a supervisor voids it, and only then does
the tablet get signal for the queued photo. That upload is accepted. Refusing it would strand
the file forever and leave the entry's `form_data` holding a reference that never resolves.

### Deleting

Deleting an attachment removes the row first and then the file. If the file delete fails, the
row is already gone and the sweep below reclaims the bytes later; the reverse order would leave a
row pointing at nothing, which every reader would then have to defend against.

### Fonts, and why none of them come from the operator's machine

Two identical Windows 11 machines once rendered the same table differently while serving
byte-identical CSS. Nothing was stale or blocked — the stylesheet rule counts matched the
repository exactly and the computed colours were right. The difference was font resolution.

A CSS font stack is resolved **per glyph**, not per element. `'Vazirmatn Persian'` carries a
`unicode-range` covering only Persian and Arabic, so every Latin character — asset codes, ids, tag
numbers, chart axis labels — fell through to the next entry in the stack, which was `'Segoe UI'`.
Separately, Bootstrap styles every `<code>`, `<kbd>`, `<pre>` and `<samp>` from
`--bs-font-monospace`, whose default names SFMono-Regular, Menlo, Monaco, Consolas, Liberation
Mono and Courier New — none of which this application ships, and about thirty of which sit inside
the panel's tables. And the bare `monospace` keyword resolves to whatever the *browser profile*
names in chrome://settings/fonts, which two identical installations can disagree about.

So there are now exactly two stacks, both ending at a font this repository serves:

```css
--app-font-sans: 'Vazirmatn', sans-serif;
--app-font-mono: 'Vazirmatn', monospace;
--bs-font-monospace: var(--app-font-mono);   /* takes over every <code> in the panel */
```

Vazirmatn is not a monospace face, so identifiers are set apart by the pill background, weight,
`letter-spacing` and `font-variant-numeric: tabular-nums` rather than by the typeface. The trailing
generic keyword is a last resort, not a fallback in use: it is reachable only if the woff2 fails to
load, and a stack with no fallback at all is not something a browser offers.

`CssHasNoSystemFontsTest` fails the build if a named system font reappears anywhere in the
stylesheets or templates, if a stack starts at a generic keyword, if the Bootstrap override is
dropped, or if a `@font-face` ever points at a URL instead of a file in this repository.

### Orphan-file sweep

The row is the source of truth and the file is a satellite, so anything that removes a row
without going through the delete endpoint leaves bytes behind. Three ways that happens:

| Cause | How common |
|---|---|
| **A log sheet is deleted.** `attachments.log_sheet_id` is `ON DELETE CASCADE`, so the rows vanish inside the database and nothing ever tells the filesystem. | The usual one |
| **A crash between writing the file and committing the row.** `store()` writes bytes first; if the process dies in the gap, the file exists and the row never will. | Rare |
| **A database restore to an earlier point.** Rows go back in time; files do not. | Rare, but a big one when it happens |

None of these are bugs to prevent — they are the ordinary cost of keeping binaries out of the
database. The sweep is the other half of that trade.

**What it does.** Walks everything under `app.attachments.storage-dir`, converts each path to the
storage key a row would reference, asks the database in batches of 500 which of those keys are
still referenced, and deletes the rest. Then it removes any date directories left empty, so the
`YYYY/MM/DD` shards do not accumulate forever.

**An open log sheet is never at risk.** A photo taken while filling a sheet online is written
with its database row in one transaction, so it is referenced from the instant it exists — the
sweep never sees it as an orphan no matter how much later the sheet is completed, and the sheet's
status is not something the sweep consults at all. A sheet left open for a week is fine.

**The grace period is the whole safety design** — for the one case that genuinely has no row. A
file younger than `app.attachments.sweep.grace-hours` (default **24**) is never deleted, even
with no row at all.
`store()` writes the bytes *before* the transaction commits, so for a moment a perfectly good
upload looks exactly like an orphan; a sweep running in that window would destroy a photo an
operator had just taken and leave the row that follows pointing at nothing. Twenty-four hours is
enormously more than that window needs, and that is the point — the cost of waiting is some dead
bytes for a day, the cost of being wrong is lost evidence. **Do not lower this to minutes.**

**The reverse problem is reported, never repaired.** A row whose file is missing is counted and
shown on the Settings page in red, and nothing is deleted. Removing such rows automatically
would erase the only remaining record that something went missing — exactly when an
administrator most needs to see it. In practice it almost always means the storage directory was
not restored alongside the database.

**How to run it.** *Settings → پاکسازی فایل‌های بدون مرجع* shows four figures — files scanned,
orphans found, space reclaimable, and rows with a missing file — computed without deleting
anything, so you can see whether running it is worth the walk. The run happens in the background
with a cancel button, and the same job also runs automatically once a day.

| Property | Default | Notes |
|---|---|---|
| `app.attachments.sweep.enabled` | `true` | The scheduled pass. Manual runs work regardless. |
| `app.attachments.sweep.grace-hours` | `24` | Safety rail, not a tuning knob |
| `app.attachments.sweep.cron` | `0 0 2 * * *` (02:00 daily) | See below |
| `app.attachments.sweep.zone` | `Asia/Tehran` | Which clock the cron is read against |

**Why a cron and not an interval.** A fixed delay pins the sweep to whenever the server last
restarted — restart at 15:40 on a Tuesday and every future pass walks the whole storage root at
15:40, mid-shift. A cron keeps it at a quiet hour across restarts. The zone is explicit because
"midnight" is otherwise meaningless: a server running in UTC would sweep at 03:30 Tehran time.

| Schedule you want | `app.attachments.sweep.cron` |
|---|---|
| Every day at 02:00 (default) | `0 0 2 * * *` |
| Every 12 hours (02:00 and 14:00) | `0 0 2,14 * * *` |
| Every 6 hours | `0 0 0,6,12,18 * * *` |
| Weekly, Friday 03:00 | `0 0 3 * * FRI` |

Six fields: second, minute, hour, day-of-month, month, day-of-week.

It is safe to leave the scheduled pass on: with the grace period, a scheduled run can only ever
touch files that have been unreferenced for a full day.

**Not covered yet:** the template-guide directory (`app.template-guides.storage-dir`). Extend
`AttachmentSweepService` when guide uploads are built.

---

## Asset status: a request a supervisor approves

An asset carries a `status` of its own (`asset_entries.status`). It is **never written
directly**. Completing a log sheet *proposes* a change; a supervisor decides it.

### Why a request and not a direct write

A reading taken in the field is a claim, not a decision. An operator recording a pump as out of
service should not silently retag the asset for everyone who looks at it afterwards. So when a
sheet completes and a class field keyed **`status`** (case-insensitively — `status`, `Status`,
`STATUS`) holds a value that **differs** from what the asset currently shows, the system raises a
row in `asset_status_change_requests` with status **`PENDING`** («ثبت شده»). The asset itself does
not move.

A reading equal to the current status raises nothing — there is no change to decide on. A blank
reading raises nothing either: blank means "the operator did not record a state", not "the asset
has no state".

### The request records where it came from

| Column | Meaning |
|--------|---------|
| `requested_status` / `previous_status` | What is being asked for, and what the asset showed when it was asked |
| `source` | `LOG_SHEET` or `MANUAL` |
| `log_sheet_id` / `log_sheet_entry_id` / `field_key` | Which sheet, entry and field produced the reading |
| `requested_by_user_id` / `requested_at` | Who filed it and when |
| `decided_by_user_id` / `decided_at` / `decision_note` | Who decided, when, and why |
| `applied_old_status` | The value approval actually replaced — what an undo restores |

The queue page shows the **source sheet's current status** next to each request, so a proposal
from a sheet that has since been voided does not look the same as one from a sheet that stands.

### A supervisor can file one directly

Supervisors and admins can raise a request with no log sheet behind it, giving a reason. It is
still only a proposal — filing does not change the asset. The form works in two steps, and the
order is not cosmetic:

1. **Choose the asset.** The picker searches by code or name and is scoped through
   `AssetAccessService.findReportableAssets` — the *same* scope the save validates against, so
   the list can never offer something the save would then refuse. An admin sees everything; a
   unit-scoped user sees the assets of their operational units and everything below them,
   exactly as elsewhere in the panel.
2. **Then choose the status.** A status only means anything in the vocabulary of the asset's
   class, so the second field cannot be filled in until the first is answered. If the class
   declares options the form offers exactly those (with the asset's current value disabled —
   it cannot be "changed" to itself); if the status field is free text, a text box appears.

**A class with no `status` field cannot have a request at all.** Nothing would ever set such a
status back through a log sheet, and approving would invent a value the operators' own form
cannot express. The form says so and keeps submission disabled; `raiseManual` refuses it
server-side regardless, as does an off-list value when the field declares options.

### When the change is dated

**The history is dated to when the reading was taken, not when it was signed off.** A status
noted at 08:15 and approved at 16:40 belongs at 08:15 — otherwise every asset's history bunches
up around review times and stops lining up with the rounds that produced it. The log sheet
entry's device timestamp is captured on the request (`reading_recorded_at`) and becomes
`asset_status_history.changed_at` on approval; a manual request uses its own filing time, and a
request raised before that column existed falls back to when it was filed.

**Undoing is dated now**, because it is an administrative decision rather than an observation —
back-dating the correction too would hide when it actually happened. The asset row's own
`updated_at` also stays real time; only the history entry is back-dated, because that is the
thing being described.

### Deciding

| Transition | Effect on the asset |
|---|---|
| PENDING → **APPROVED** | Takes the requested status; the replaced value is stored on the request |
| PENDING → **REJECTED** | Nothing |
| APPROVED → **PENDING** or **REJECTED** | Goes back to exactly what that approval replaced |
| REJECTED → PENDING | Nothing (reopens the question) |

Every approval and undo writes an `asset_status_history` row carrying `request_id`, so the asset
timeline says **which decision** produced each change and what the value was before it.

### The only-latest rule

> A decision that would move the asset's status is allowed **only on that asset's newest
> request**.

Undoing an approval restores `applied_old_status`. That is sound only for the newest request:
undoing one in the middle would restore a value that later requests have already superseded,
silently rolling the asset back in time. The same applies to *approving* a stale pending
request — it would set the asset to a reading a newer round has already replaced.

**Rejecting a pending request is always allowed**, whatever its age, because it changes nothing
about the asset; otherwise stale proposals would clog the queue for ever.

The UI hides the controls it knows will be refused and shows a lock icon instead, and the service
refuses regardless — verified live against a hand-crafted POST, not just a hidden button.

### This is the only mechanism

Voiding or reopening the source log sheet deliberately does **not** touch the asset any more.
With two mechanisms the rule above could be violated by the sheet lifecycle itself, silently and
behind the supervisor's back. A request raised by a sheet that is later voided simply stays in
the queue showing that its sheet was voided, and the supervisor decides with that in front of
them. For the same reason the asset form's status field is **read-only** after creation; the
service ignores it even if a hand-crafted POST supplies one.

### Activation history — related, and deliberately separate

An asset also has an `active` flag deciding whether it takes part in log-sheet generation.
Changes to it are journalled in **`asset_activation_history`** — a different table:

| | `status` | `active` |
|---|---|---|
| Means | what state the equipment is in | whether the record takes part in generation |
| Changed by | an approved request only | the asset form |
| Approval needed | yes | no |

They meet only in the merged history view. The first row for an asset is its registration
(`CREATED`, `was_active` null), so the timeline starts where the record does.

### The history page — `/reports/asset-history`

One chronological timeline per asset merging status and activation changes: what changed, from
what to what, who, when, and **how** — a link to the driving log sheet, the request number, or a
registry change. A filter switches between همه / وضعیت عملیاتی / فعال‌سازی without a reload.

Reachable from the log-sheet detail page (per asset row), the asset registry list, and the
sidebar. The request queue lives at **`/asset-status-requests`**, under **داده‌های عملیاتی** in
the sidebar — it is day-to-day operational work, not a report.

| | |
|---|---|
| Permissions | `GET:/asset-status-requests`, `POST:/asset-status-requests`, `POST:/asset-status-requests/{id}/decide` — granted to `ADMIN`, `HIGH_USER`, `SUPERVISOR`; operators never see them. History uses `GET:/reports` |
| Asset scope | `AssetAccessService.findReportable` — responsibility **through a log sheet**, not location ownership |
| Enforced where | `AssetStatusRequestService.requireDecider()` re-checks the role inside the service, not only on the endpoint |

**The queue shows two times per request, and they are not the same moment.** *ثبت درخواست* is
when the request was created on the server; *ثبت در دستگاه* (marked with a phone icon) is when
the operator actually recorded the reading on the tablet. An offline round taken at 08:15 and
synced at 16:40 shows both, so a supervisor is never left inferring that the inspection happened
at the moment it reached the server. The device time comes from
`asset_status_change_requests.reading_recorded_at` — the log sheet entry's own `created_at`,
device-authoritative — and is the same value that dates the history row on approval (see
[When the change is dated](#when-the-change-is-dated)). It is **omitted rather than blanked** for
a manually raised request, which has no reading behind it, and for rows predating the column.

### Performance

Raising is per **sheet**, not per asset: one query for the entries, one snapshot resolution per
class, one `findAllById` for the assets. `idx_ascr_asset (asset_id, id DESC)` answers both the
asset timeline and the only-latest guard; `idx_ascr_pending` is partial on `status = 'PENDING'`
so the approval queue stays small however much history accumulates.

`AssetStatusIntegrationTest` (23 cases) pins the whole surface: raising, the four blank/equal/
truncation/multiselect rules, duplicate suppression on re-completion, every transition, the
exact restoration on undo, both directions of the only-latest guard, and that voiding a sheet
moves neither the asset nor the request.

## Groundwork for later features

Two things exist in the backend with **no client yet**. They are here so the schema is settled
before the rest is built, and so the decisions behind them are not re-derived from scratch.

### GPS location field type

A class field can have data type **`location`**. Its value is a coordinate:

```json
{ "pump_position": { "type": "location", "lat": 35.6892, "lng": 51.3890,
                     "accuracy": 12.5, "capturedAt": 1786105032313 } }
```

Working today: validation (a coordinate outside WGS-84 bounds is rejected, not stored — once
written it would be indistinguishable from a real place on every screen after it), canonical
normalisation on save through `retainKnownKeys`, blank-detection for the required check, and
display in the panel. `LocationValues` is the single parser, tolerant of a bare `{lat,lng}`
object or a `"lat,lng"` string, strict about the content.

**Both capture paths are built, and they differ on purpose:**

| | How it is answered | Why |
|---|---|---|
| **PWA** | «ثبت موقعیت فعلی» reads the device position (`navigator.geolocation`), with the browser's own permission prompt — the same shape as the camera and microphone fields | There *is* a device position to read, so a typed coordinate would be an unverifiable claim about where somebody stood |
| **Web panel** | Two numeric inputs, latitude and longitude | There is no device to read — this is a supervisor correcting a reading or entering one from a survey |

The PWA capture uses `enableHighAccuracy` with `maximumAge: 0`: a cached or network-derived fix
cannot tell one pump from the next, and the point is where the operator is standing *now*.
Accuracy travels with the reading because in a plant a phone fix can be tens of metres out — the
difference between "at the pump" and "at the next pump". GPS needs no network, so this works with
the radio off. A refused permission, a timeout and an unavailable fix are reported separately,
because only the first is something the operator can act on.

**On the web the two inputs deliberately share one form field name.** The browser submits
same-named controls in document order, so the server receives exactly `[lat, lng]` and pairs them
into the canonical object — both paths therefore store the identical shape. A pair that will not
parse (one box filled, an out-of-range number) is **dropped rather than stored**, so validation
reports the field as unanswered, which is true, instead of storing half a position that looks
real. Both boxes empty is simply an unanswered field and never blocks the sheet.

> The pairing happens **before validation**, not after. Validation judges the value it is given,
> and until the two strings are paired they are neither a coordinate nor an empty field — running
> it first rejected every location field on the sheet, including the empty ones.

**Why an object and not a `"35.6892,51.3890"` string.** A string makes every consumer re-parse
and re-guess: which number came first, what the decimal separator is, whether a third value is
altitude or accuracy. It also loses precision the moment anyone formats it. Named numeric keys
survive Jackson, `jsonb`, Excel export and any future map rendering with no parsing step.
`accuracy` is carried because a coordinate without one cannot be judged — in a plant, a phone fix
can be tens of metres out, which is the difference between "at the pump" and "at the next pump".

**Display is coordinates as text, deliberately with no map link.** The panel runs on networks with
no route to the internet, so a tile server or a maps link would fail precisely where it is used,
and a dead link is worse than numbers an operator can read out over the radio.

### Template guide documents

`log_sheet_template_guides` lets a log-sheet template carry reference documents — a procedure, a
wiring diagram, a safety note, a photo of the correct valve position — that operators open from
any log sheet generated by that template.

**Table, entity and repository only.** No endpoint, no upload, no UI. Two decisions are already
encoded in the schema and worth knowing before building on it:

- **It hangs off the template, not the log sheet.** A guide describes how to do the round, so it
  belongs to the recurring definition. Per-sheet copies would mean re-uploading the same PDF for
  every generated occurrence.
- **Guides resolve live, unlike `field_definitions_snapshot`.** Correcting a procedure *should*
  reach the sheets already in progress — that is what a procedure is for. This is the opposite of
  how field definitions behave, and it is intentional. If a requirement ever needs "the guide as
  it stood when this sheet was raised", freeze it deliberately rather than assuming the current
  behaviour was an oversight.

`active` is a soft switch rather than a delete, so a superseded revision can be hidden from
operators without destroying the record of what they were told to follow at the time.

Bytes would live under `app.template-guides.storage-dir` (default `./data/template-guides`),
kept separate from the attachment root so a handful of long-lived documents are not mixed in with
many short-lived per-sheet media files — easier to back up and easier to reason about.

**When you build the upload path, extend `AttachmentSweepService`** to cover that directory too;
the [orphan sweep](#orphan-file-sweep) only walks the attachment root today.

---

## Web Admin Panel

The `web/*WebController.java` controllers serve the following Thymeleaf pages (list routes use `GET:/{path}`; related export/options/import handlers often reuse the same authority — see [RBAC](#authentication--authorization-rbac)):

- Dashboard (`/`) — a **periodic management dashboard per operational unit**; see [The landing dashboard](#the-landing-dashboard-)
- Users, roles, settings (admin section)
- Operational units (with supervisor/operator Excel import/export, and **multi-select delete** — see [Deleting operational units](#deleting-operational-units))
- Master data: locations, plant systems, main/sub functions (each supports **nested parents** in the panel and Excel), asset classes and field definitions, asset entries
- Log-sheet templates (including a scoped asset preview; edit/delete for `ADMIN` / `HIGH_USER` only)
- **Reference data** (`/lookup-lists`, «اطلاعات مرجع») — lists, their declared columns and their items, with an Excel template, an export in the import's own format, and a previewed import (`/lookup-lists/{id}/import/{token}`). `ADMIN` by default, because a list may hold personal data; see [docs/security.md](docs/security.md) and [docs/schema.md §4b](docs/schema.md#4b-reference-data--lookup-lists)
- **Ad-hoc field forms** (`/forms`, «فرم‌های میدانی», V29–V32) — administrator-authored forms that are not scheduled rounds. The definition names the operational units allowed to file it. The filing unit is the reporter's unit; the server copies it onto `subject_unit_id` and there is no second picker. The field list freezes on the first save. Draft, then final submit; a supervisor of that unit approves, voids, or reopens (the replaced answers are kept). Sidebar «فرم‌های عملیاتی» lists each form; that page is locked to the form. «همهٔ ارسال‌های فرم» is `GET:/form-submissions/all` (ADMIN by default, V32). Web fill uses the log-sheet lookup picker, the signature stamp, and `att-uploader` for photo, audio and video, and a draft must exist before a file can be uploaded. A form may also carry several repeating groups (`lines`): free columns, including an online-only reference list, or one group whose rows pick parameters of a header asset. A photo on a row is owned by that row and column. A field, a round question and a line column can carry an optional plain-text hint (`helpText`, V54): it is shown beside the control, kept in the snapshot the filing opened with, and it is not an answer. A form can also carry read-only instruction text (V62, «متن فقط‌خواندنی» on the field page): plain text between the fields, not an answer and not required, frozen with the filing. The same text can sit on a class, on one asset's own parameters, and among a log sheet's questions (V63); a round freezes that copy when it is raised. A tablet that does not send `X-Client-Features: layout-v1` cannot start a new filing of a form that has one. See [docs/forms.md](docs/forms.md). لغو پیش‌نویس on the tablet deletes that author's draft on the server too (`POST /api/forms/drafts/discard`); it does not submit the filing. A filing the server already accepted stays submitted. A later upload is accepted only when the attachment id is already in `form_data`. See [docs/schema.md](docs/schema.md) and [docs/security.md](docs/security.md)
- Log sheets, web-based log-sheet completion (`/log-sheets/{id}/fill`) — `SENIOR_OPERATOR` and above
- **Custom log sheets** from the log-sheets list (supervisor+): pick unit + assets (multi-class OK); see [Custom (template-less) log sheets](#custom-template-less-log-sheets)
- **Voided offline submissions** (`/log-sheets/{id}/void-submissions/{voidId}`) — what a late operator actually sent, with a client-side search box and a **دارای داده / بدون داده** filter. "Has data" means at least one parameter carries a value, not merely that the asset produced rows: a card whose every parameter reads «ثبت نشده» belongs under *بدون داده*
- My Inbox (`/my-inbox`) — for supervisors and operators
- Reports (`ADMIN`, `HIGH_USER`, `SUPERVISOR`) — log-sheet and asset-inventory summaries; **parameter history** (`/reports/asset-parameters`) reads **submitted log sheets**, and its history table exports to Excel under the same reporting scope; the asset box of parameter history and **asset history** suggests assets from the third typed character, the code ranked first, and opens the page on the one chosen
- Audit logs (change history) — `ADMIN` only
- **Batch Excel import** (`/batch-import`) — `ADMIN` and `HIGH_USER` (see below)
- **NFC fault reports** (`/nfc-fault-reports`) — operators report an unreadable or damaged tag; see [review status](#nfc-fault-report-review-status)

### Operational pages and unsaved edits

NFC report review and reopening use the same local Persian confirmation dialog and script as
status requests (`fragments/operation-confirm`), showing the asset and report number before
submitting the original form. Cancelling sends no request. Queue filter controls are compact; status-request actions
use the same icon-button sizing as NFC reports, with accessible labels. These controls and
the alarm-rule page styling use only local assets and native browser capabilities.

The status-request queue asks for confirmation before each decision (approve, reject or
reopen). The dialog identifies the asset, requested status and effect of the decision;
Cancel has initial focus. Confirm submits the original form with its existing CSRF token,
target and permission checks. Closing the dialog sends nothing. Bootstrap is bundled locally;
if its modal API is unavailable, the script uses the browser's confirmation dialog.

A second press of any panel button that sends a form is held back for ten seconds (`submit-once.js`), so a double
click records one request. Check: `node --test src/test/js/submit-once.test.cjs`.

Status requests, alarms (queue and detail) and NFC fault reports share a small, local
`operations-pages.css` stylesheet for labelled filters, readable descriptions and compact
cards. Existing filters, pagination, actions and server rules are unchanged. Text actions
such as device-code issuance use `enterprise-operation-text` to avoid the fixed-width icon
button treatment.

The unsaved-edit guard compares each tracked field with its initial value. Date-picker
initialisation can emit `change` without an edit, so an event alone must not mark the form
dirty. This prevents the false leave-page warning on `/integration-keys`, while genuine
edits (including date-picker selections) still warn; reverting all edits clears the warning.
Behavioural browser-script checks run without dependencies via
`node --test src/test/js/operations-ui.test.cjs`.

### Flash messages — the toast stack

Every `successMessage` / `errorMessage` / `warningMessage` / `importErrors` a controller sets is
rendered by `fragments/layout.html` **directly as a toast**, inside `.enterprise-toast-stack` —
white card, coloured icon disc, severity rule along the top edge, close button — fixed in the top
inline-end corner. `enterprise-ui.js` adds no markup; it only attaches the dismiss timer, the
hover pause and `Esc`.

That split matters. The first version rendered a plain `.alert` inside `.app-main` and had the
script move and rebuild it, so every save flashed the old inline strip for one paint before
jumping to the toast — the same message, twice, in two places. No script can avoid that, because
a script runs after the first paint. It also means the page degrades honestly: with JavaScript
unavailable the message is still styled, still in the right place, and its close button still
works through Bootstrap's own `data-bs-dismiss`.

**Auto-dismiss is for success only, and the asymmetry is the point.** "Saved" confirms something
the user just did and already expected; making them click it away is busywork. An error or a
warning is news — it is often the only place a refused save explains itself — and a message that
removes itself before it has been read has failed at its one job. So:

| | Auto-dismiss | `role` |
|---|---|---|
| success | after 4.2 s, with a draining progress bar | `status` |
| warning | never | `status` |
| error | never | `alert` |
| import-error list | never — it is a report, not a notification | `status` |

Hovering or focusing a success toast pauses its timer and leaving restarts it at full life (the
point of pausing was that it had not been read). `Esc` dismisses the newest. The stack itself is
`pointer-events: none` so it never swallows a click meant for the page underneath, and
`prefers-reduced-motion` removes the animations and the progress bar while keeping the same
dismissal schedule.

**Only `.app-main > .alert` is lifted.** Contextual alerts inside a page — "this template exceeds
the asset limit", "no units available", the hierarchy cascade warning — belong where their author
put them; moving one into a corner loses the thing that made it meaningful, which is where it was.

No network dependency: Bootstrap and its icon font come from webjars inside the JAR and the font
is served by us, so a tablet or a workstation with no internet renders this identically. Nothing
in the toast path passes server text through `innerHTML` — the message node is *moved*, so
Thymeleaf's `th:text` escaping still holds.

### List pages arrive at their final size

The server renders the page header/actions, filters, table/card wrappers, primary/technical
columns, sticky operation buttons and empty-state classes. They no longer depend on a
DOMContentLoaded column scan. Semantic badges opt into `status-badge`; their colour comes from
the existing server or polling class mapping, never from matching Persian words. Counts, role
names, permission labels and selected-item chips are not interpreted as statuses.

A long value is held to 22rem and ellipsised by the stylesheet rather than by a script that
measured each cell's text after the page had rendered. This is not only about the flash: the
table is laid out at `min-width: max-content`, so without a cap one long note widens the whole
table and pushes the list into horizontal scrolling. Cells holding a button, link or form are
left alone, so a control is never clipped in place of overflowing text.

The small local `ui-preferences.js` runs synchronously in the head, before the body is parsed.
It restores the sidebar and each table's density/hidden columns independently, using stable
`data-enterprise-table-key` values. It validates optional browser storage and gracefully falls
back to normal presentation when storage is corrupt or blocked. The regular enhancement script
then attaches the existing controls and takes over those preferences without changing the frame.
Toolbar space is reserved at desktop and mobile sizes. Interactive pickers still initialise
normally; their endpoints, submitted values and selection rules have not changed.

All three local font weights (400/500/700) are preloaded, including the medium face used by
buttons. Content-versioned CSS/JS/font URLs and the existing one-year static cache are retained.
Nothing uses a CDN, external font service or internet-only dependency. The application server
is still required; local-only does not mean the panel works disconnected from its server.

See [performance §4e](docs/performance.md#4e-fixed-first-paint-ui-restyling) for the regression
checks and [the first-paint measurements](docs/performance.md#4e-fixed-first-paint-ui-restyling) for scope and rollout notes.

### Field keys are identifiers

A field definition has a **`key`** and a **`label`**. The label is what a person reads and is
free text in Persian. The key is not read by anyone — it is the identifier the reading is
stored under — and it must match **`[A-Za-z0-9_-]+`**: English letters, digits, `-` and `_`,
with no spaces.

The rule is narrow because the key is used verbatim in four places that each have their own
opinion about characters:

| Used as | What breaks otherwise |
|---|---|
| a JSON key in `form_data` | it is effectively a column name that outlives every reading stored under it — renaming one orphans the answers |
| a form-control name on the tablet | `.`, `[` and `]` are parsed as nested-object / array paths, so `V.1` is stored as `{"V":{"1":…}}` and never matches what the server validates |
| an Excel export header | a leading `=`, `+` or `-` makes the cell a formula; whitespace at either end is invisible and turns two identical-looking keys into two fields |
| part of a SpEL expression on the fill page | a quote or a brace is an expression, not a character |

It used to be a blocklist of `.`, `[` and `]` — arrived at one bug at a time — and spaces were
explicitly allowed. It is now an allowlist, which does not need extending the next time
something new consumes the key. Every key in the operational database already satisfied it, so
no stored `form_data` was stranded by the change.

Enforced in `MasterDataUniquenessValidator` (both the create and the update path — renaming a
key is the dangerous one) and mirrored by the form input's `pattern` so a typo does not need a
round trip. **Write the `pattern` hyphen escaped (`[A-Za-z0-9_\-]+`)**: the attribute is
compiled with the regex `v` flag, an unescaped trailing `-` in a character class is a syntax
error there, and a `pattern` that fails to compile is *ignored* — the field then validates
nothing while looking correct. `FormPatternAttributeTest` guards it.

### Switching a parameter off instead of deleting it

A class parameter can be **disabled** («غیرفعال») from *Asset Classes → Fields*. Disabled is not
deleted, and the distinction is the whole feature:

| | Disabled |
|---|---|
| Rounds raised from now on | **it is not offered** — it never reaches the form or the tablet |
| Rounds already raised | **unchanged** — each sheet froze its own schema, so an operator mid-round does not lose a field under them |
| Readings already recorded | keep their label, unit and severity; the per-asset report and chart still show them, marked «غیرفعال» |
| Its warning / danger bands | kept. Switching off and on again is a round trip, not a reset |
| Sub-classes | stop inheriting it. Their field page lists it greyed, so it is clear *why* it went |
| The tablet app | nothing to update — a disabled parameter simply never arrives |

An **asset** says the same thing with the «غیرفعال در این دارایی» column on its parameter
screen («پارامترهای سفارشی» mode only, since that is the mode where the asset owns its list).
Same word, same promise: the row's bands — and, for a parameter the asset added itself, its
name, unit, type and options — are kept, and unticking the box brings them back.

**A real delete still exists, and is now refused when it would lose something.** If any reading,
any superseded reading, or any asset's own band still names the parameter, the delete button
says so and points at «غیرفعال» instead. A parameter that was created and never answered — a
typo — is still removed outright. Before this guard, deleting a parameter in use left its
readings in the database belonging to no definition: the value survived, but every report
showed a bare key with no unit and called a danger reading normal.

Switching requires its own permission, `POST:/asset-classes/{classId}/fields/{fieldId}/state`,
granted to whoever may already delete a parameter. See
[security.md §2](docs/security.md) and [schema.md](docs/schema.md).

### Deleting operational units

One row, or several at once from the list checkboxes (`POST /operational-units/delete-bulk`,
reusing the single-row `POST:/operational-units/{id}/delete` authority).

A unit is **refused** when deleting it would leave something pointing at nothing:

| Refused because | Why |
|---|---|
| it has child units | the tree drives supervisor scope; a detached subtree is unreachable |
| it owns locations | `location_units` is how a unit reaches any asset at all |
| a log-sheet template is scoped to it | the template would generate nothing, silently |
| a log sheet was raised against it | that is history |

**Supervisors and operators are not a reason to refuse.** They are assignments *to* the unit,
not records that outlive it: the rows hold nothing but the pairing, the user accounts are
untouched, and a unit that no longer exists has no staff to have. Refusing on their account
would mean unassigning everybody by hand first, for no gain — and leaving the rows behind would
orphan them. They are deleted with the unit, in the same transaction.

Each id in a multi-select runs in **its own transaction**, so selecting twenty units and
finding that one still owns a location deletes the other nineteen and names the refused one
with its reason. A single transaction would roll all twenty back and leave the administrator
to find the offender by bisecting.

Covered by `OperationalUnitBulkDeleteIntegrationTest`.

### NFC fault report review status

A fault report is raised `OPEN` and stays that way until someone confirms it has been dealt
with. **Only `ADMIN` can change it**, via `POST /nfc-fault-reports/{id}/review`:

| | |
|---|---|
| Statuses | `OPEN` → `REVIEWED`, and back again |
| Permission | `POST:/nfc-fault-reports/{id}/review`, category `admin` — so the blanket `HIGH_USER` grant (everything **except** `admin`) deliberately excludes it |
| Enforced where | `NfcFaultReportService.setReviewed` throws `AccessDeniedException` unless `SecurityUtils.isAdmin()` — the UI guard is a convenience, not the control |
| Recorded | `reviewed_by_user_id` and `reviewed_at`; the list shows the reviewer's name and date next to the badge |
| Reopening | Clears both fields, so a stale reviewer never lingers on a report that is open again |

Setting a report to a state it is already in is a no-op rather than an error, which keeps a
double-submitted form harmless.

Note that the **data-quality report** counts `status = OPEN` reports as its NFC-health queue, so
marking a report reviewed removes it from that queue — that is the point of the field.

#### Attachment ceilings and delayed references

Each log-sheet field has an active upload allowance per media kind. When it fills, the server may move the oldest unreferenced file into a bounded reserve and accept the replacement. A one-clip field can temporarily store one active clip and one displaced clip. If both allowances are full, another upload receives a retryable conflict. The displaced file and its metadata remain available under normal access controls, including for a late reference from an offline tablet.

The default grace period is seven days from displacement. During sweep the server checks the current reading, revisions and void submissions under owner locks. A referenced file stays. For an installation with longer disconnected shifts, set `app.attachments.reclaim-grace-days` to cover the expected delivery delay and monitor storage. [Sweep behavior](docs/jobs.md)

`DELETE /api/attachments/{id}` is **idempotent** — deleting something already gone returns `204`.
The tablet queues a deletion for anything it *might* have uploaded, including a file whose upload
response never arrived, and an error there would wedge its whole delete queue.

#### The queue itself: filtered and paginated

`/nfc-fault-reports` used to load **every report ever filed** and render them all. One row is
written per broken or missing chip, nothing deletes them, and the page is read most on the days
that history is longest.

| | |
|---|---|
| Filters | free text over the **asset's code and name**, the reason and the reporter's name; plus status (باز / بررسی شده / همه) |
| Paging | the standard toolbar sizes (۲۵ / ۵۰ / ۱۰۰ / ۲۵۰), default ۲۵ |
| Ordering | newest first, `created_at DESC, id DESC` — the id tie-break matters because a phone syncing a backlog files several reports in the same millisecond, and without it rows swap between pages |
| Header counts | the whole queue and the open backlog, **not** the page — «۲۵ گزارش» on every page was the one number a reviewer opens the page to learn |
| Empty state | distinguishes "nothing matched your filter" from "nothing has ever been reported" |

Scope is unchanged: an admin sees everything, a unit-scoped user sees their own units, and a user
scoped to nothing gets an empty page without the query being run.

**Filters survive a pagination click.** They did not: the shared pager built its links from four
hard-coded parameter names, so any page whose filter was called something else showed a filtered
first page and page two of the *unfiltered* list. `ListFilterAdvice` now carries the request's own
query string across, which fixed `/asset-status-requests` and the report pages at the same time.

#### The status-change queue, same treatment

`/asset-status-requests` grows by one row per proposed status change and nothing prunes it. It was
already paged in SQL and had a status dropdown; what it lacked was any way to *find* a request.

| | |
|---|---|
| Filters | free text over the **asset's code and name**, the requested and previous status, the reason, and the requester's or decider's name; plus the status dropdown, and an `assetId` when the asset history page links in |
| Paging | the standard toolbar sizes (۲۵ / ۵۰ / ۱۰۰ / ۲۵۰), default ۲۵, now selectable on the page rather than only carried in the URL |
| Counts | the pending backlog **and** the filtered total, neither of them this page's row count |
| Ordering | `id DESC` — monotonic and never ties, unlike `requested_at`, which repeats when one completing sheet raises several requests in the same millisecond |
| Empty state | distinguishes "nothing matched your filter" from "nothing has ever been requested" |

Most master data list pages still support **synchronous Excel import** on the entity page (`GET .../import-template` and `POST .../import`), with import results (success/error counts) returned via `ImportResult`/`ImportError`. For large files, prefer the **batch import** page.

### Reading a log sheet's data on the panel

Two things make a filled sheet legible at a glance:

- **An unfilled parameter says so.** It used to render as its bare unit («°C» and nothing else),
  which reads exactly like a filled row whose value happened to be invisible — so "which
  readings are actually missing" was unanswerable on a 50-asset sheet. An empty row now shows
  **«ثبت نشده»**, hides the unit, and is dimmed. The flag is `FormFieldRow.isEmpty()`, not a
  comparison of the rendered text.
- **Media stays inside its row.** Photo, video and audio attachments render as fixed 56×56
  thumbnails in a wrapping gallery, with values allowed to break mid-token
  (`overflow-wrap: anywhere`), so a row with several attachments no longer pushes past the
  table edge. Clicking a thumbnail opens the existing lightbox.

A `multiselect` reading renders as `on، IDLE` — Java's list rendering (`[on, IDLE]`) is never
shown to an operator.

### Favicon / app icon

The panel's favicon is **the PWA's app icon**, so both halves of the product carry
the same mark.

| Item | Where |
|------|-------|
| Served file | `src/main/resources/static/favicon.png` (180×180) |
| Referenced from | `templates/fragments/layout.html` and `templates/login.html` (`<link rel="icon">`) |
| Public without login | yes — `/favicon.png` is in `WebSecurityConfig`'s `permitAll` list, otherwise the login page would be redirected while fetching it and show no icon |
| Source of truth | `public/icons/icon.svg` **in the PWA repo** — not here |

**To change it**, edit the SVG in the PWA repo and run its generator; that script
rasterises every PNG the PWA needs *and* writes this `favicon.png`:

```bash
npm run icons
```

Run it from the PWA repo (`../../FrontEnd/offline-first-pwa` by default; set
`BACKEND_STATIC_DIR` if this repo lives elsewhere), then rebuild the backend so
the new file is packaged into the jar:

```bash
./mvnw.cmd clean package
```

Do not hand-edit `favicon.png` — the next `npm run icons` overwrites it. See the
PWA README's **App Icon** section for the full picture, including why Android
needs a separately generated maskable variant.

---

## The landing dashboard (`/`)

The first page of every login that holds `GET:/`: **what happened to the log sheets raised in
the last day, week or month, broken down by operational unit** — and only in the units the
viewer may see.

- **بازه زمانی**: یک روز / یک هفته / یک ماه (1 / 7 / 30 days), a **half-open** range back from
  the next Tehran midnight. An unrecognised value is refused with a message, not quietly
  replaced by another window.
- **Four KPI cards** for the whole window: لاگ‌شیت ساخته‌شده, نرخ تکمیل, قرائت در محدوده خطر
  (with the warning count beneath), باز و گذشته از مهلت.
- **One row per unit**: ساخته‌شده, تکمیل‌شده, تأییدشده, در انتظار تأیید, باز, عقب‌افتاده, منقضی,
  لغو‌شده, ابطال‌شده, هشدار, خطر, نرخ تکمیل — with a **جمع کل** line, the column-hiding picker
  every list page has, and a note saying how many of the viewer's units raised nothing at all.
- **Who sees it:** `ADMIN`, `HIGH_USER` and — since **V16** — `SUPERVISOR`, which is whoever
  already holds `GET:/reports`. A supervisor sees their own branch and nothing else.

> **It replaced an inventory counter.** The page used to show how many locations, assets, users
> and log sheets exist. Those were plant-wide totals with no scope in them, which is why only an
> administrator could be shown the page at all; they are still available on `/reports`.

📖 Every formula — including why the readings follow the **round's** window rather than their own
— is in [docs/reports.md §0](docs/reports.md).

## Reports

Eight read-only pages under `/reports/*`: management overview, compliance, exceptions, data
quality, workforce, action reasons, asset parameters, and asset history. One permission —
**`GET:/reports`** — covers all eight; how *much* a viewer sees is then decided by their unit
scope.

Every list on a report — and every master-data list page — carries a **تعداد در صفحه** selector
offering 25 / 50 / 100 / 250. The row count is what changes; the filtering, ranking and counting
all still happen in the database, so a larger page never means a larger query. Changing the size,
or any filter, returns to the first page.

کیفیت داده has two independent lists and therefore two pagers: سلامت تگ‌های NFC and
دارایی‌های بدون قرائت step separately, so paging one leaves the other where it was.

📖 **[docs/reports.md](docs/reports.md)** is the reference: every page, every KPI, and the
exact formula behind each number — including the two denominators (compliance and self-serve)
that are easy to assume wrongly, the two different counting-window rules, and the measured
performance at one year of scale.

## Batch Excel Import (async)

Central UI at **`/batch-import`** (sidebar: «ورود دسته‌ای اکسل») for uploading large `.xlsx` files without blocking the browser. Each upload becomes a background **job** tracked in `import_jobs`.

### Safety limits (initial / large loads)

Import is optimized for **operational safety**, not for a single giant file:

| Rule | Default | Config |
|---|---|---|
| **Max data rows per file** (header excluded) | **10,000** | `app.import.max-rows` / `APP_IMPORT_MAX_ROWS` |
| **One active import at a time** (system-wide) | Enforced | Rejects submit while any job is `PENDING` or `RUNNING` |
| **Async worker pool** | `core=1`, `max=1` | `app.import.async.*` — keeps processing sequential |

**Practical guidance for first-time master-data load (e.g. ~100k assets):**

1. Split Excel files into chunks of **at most 10,000 data rows**.
2. Upload them **one after another** — wait until the current job finishes before starting the next.
3. Do **not** run parallel imports (the UI disables submit while a job is active; the API rejects concurrent submits).
4. Watch job progress, server CPU/memory, and free disk under `app.log.path` / `app.import.storage-path`.

A **20,000-row** file is **rejected** before processing starts (same limit applies to synchronous page imports such as `POST /asset-entries/import`). Splitting into two 10k files does not reduce total database work, but keeps each job lighter and safer.

> Row-by-row lookups (duplicate code, sub-function, class, NFC, save) are still O(rows). The 10k cap is a **safety limit**, not a full import performance rewrite.
### Supported entity types

Only types the current user may import (per existing `POST:.../import` permissions) appear in the dropdown:

| Entity | Template download |
|---|---|
| Locations | `/locations/import-template` |
| Plant systems | `/plant-systems/import-template` |
| Main functions | `/main-functions/import-template` |
| Sub functions | `/sub-functions/import-template` |
| Asset entries | `/asset-entries/import-template` |
| Asset classes | `/asset-classes/import-template` (one column, `name`; each row is a top-level class) |
| Users | `/users/import-template` |
| Operational units | `/operational-units/import-template` |
| Unit staff (supervisors, main supervisors, operators — `roleType` `SUPERVISOR`, `PRIMARY_SUPERVISOR` or `OPERATOR`) | `/operational-units/import-staff-template` |

### How it works

1. User selects entity type and uploads `.xlsx` (max **50 MB** by default; also subject to the **10,000-row** safety limit above).
2. The row count is checked **before** anything is stored, on a request temporary; an over-limit file is rejected and nothing is kept. The file is then stored in the imports namespace of the file store — under `app.import.storage-path` (env `APP_IMPORT_STORAGE_PATH`), or `<prefix>imports/` with `APP_STORAGE_TYPE=s3`.
3. A `PENDING` row is inserted in `import_jobs` (with `total_rows` already set); processing starts **after the DB transaction commits** (so the async worker can see the job).
4. `ImportJobRunner` reads the file row-by-row via `ExcelImportService` (same logic as synchronous import).
5. Progress and `heartbeat_at` are updated every **25 rows**; the UI polls `GET /batch-import/jobs` every 2.5 s for live status.
6. On completion the uploaded file is **deleted from disk**; row errors (if any) stay in `import_job_errors`.

`GET /batch-import/jobs` returns `{busy, jobs}`. `jobs` is the caller's own recent jobs; `busy` is **system-wide** — the same check that gates submission. The page needs both because it cannot derive one from the other: the submit form must re-enable the moment *anyone's* import finishes, and it must stay disabled while another user's is running. This is also why the form no longer needs a page refresh between imports.

> **Note for anyone adding a button here.** The page's row actions go through `AppCsrf.postJson` (`static/js/csrf.js`). A plain `fetch(url, {method:'POST'})` is rejected by the CSRF filter, redirected by the access-denied handler, and comes back as HTML with status **200** — the click then fails silently with nothing in the console. See gotcha #69 in [AGENTS.md](AGENTS.md).
### Row-level behaviour

- Each data row is validated and saved **individually**.
- Validation errors (missing code, parent not found, duplicate code where pre-checked, etc.) are recorded and the import **continues** with the next row.
- Final job status is `COMPLETED` with counts `موفق: X — خطا: Y` (not `FAILED`), unless an unexpected exception aborts the whole job.
- Up to **500** row errors per job are persisted (`app.import.max-stored-errors`); view them via the **خطاها** button.

### Job statuses

| Status | Meaning |
|---|---|
| `PENDING` | Queued, not started yet |
| `RUNNING` | Processing rows |
| `COMPLETED` | Finished (may include per-row errors) |
| `FAILED` | Aborted by an unexpected error or server restart (while `RUNNING`) |
| `CANCELLED` | Stopped by user |

### Stop, abandon and delete

| Action | When it appears | Endpoint |
|---|---|---|
| **توقف (Stop)** | `PENDING` or `RUNNING` | `POST /batch-import/jobs/{jobUuid}/cancel` |
| **رها کردن (Abandon)** | `RUNNING` with no progress reported for **2 minutes** | `POST /batch-import/jobs/{jobUuid}/abandon` |
| **حذف (Delete)** | Terminal jobs only (`COMPLETED`, `FAILED`, `CANCELLED`) | `POST /batch-import/jobs/{jobUuid}/delete` |

- Stop on a `PENDING` job is immediate; on `RUNNING` jobs cancellation is **cooperative** (takes effect between row batches, like audit retention purge).
- **Abandon exists because cooperative cancellation cannot stop a thread that is already gone.** It writes `FAILED` directly and raises the cancel flag in case the worker is merely wedged. Rows already imported stay imported — the button ends the *job*, not its effects. Delete then works normally.
- Delete removes the DB row and any stored row errors; it does not affect master data already imported. It still refuses a live job, which is why Abandon is a separate action rather than a relaxation of that guard.

All three require `POST:/batch-import` (same as starting an import) — they reuse the parent authority, so no separate permission row exists.

### When a job's worker dies

A job stranded at `RUNNING` is worse than a failed one: the one-active-import rule is **system-wide**, so a single wedged row blocks the next import for *every* user. Three mechanisms now clear one, and none of them needs a restart:

| Mechanism | Covers | Timing |
|---|---|---|
| **`ImportJobWatchdog`** (`@Scheduled`, 60 s) | A worker that died while the application kept running | After `app.import.stale-timeout-minutes` (default **15**) with no progress tick |
| **رها کردن** button | The same, when nobody wants to wait | Immediately, after a confirmation |
| **`ImportJobRecoveryRunner`** (startup) | The application itself went away, taking the worker with it | Next boot |

The watchdog reads `import_jobs.heartbeat_at`, stamped when a job starts and refreshed on every 25-row progress tick. Progress alone is not enough to judge liveness: a job that dies on its first row never advances `processed_rows` either.

A worker that turns out to be alive after being written off cannot resurrect the row — `complete()` and `fail()` both no-op on a job that already reached a terminal status, so an import somebody wrote off and restarted cannot later claim it finished cleanly.

**On startup**, `ImportJobRecoveryRunner` additionally marks interrupted `RUNNING` jobs `FAILED` and **re-queues** `PENDING` jobs whose file still exists on disk (instead of failing them).

Log prefixes and log levels for Import are documented under [Audit Trail & Logging](#audit-trail--logging). Storage path override example:

```powershell
$env:APP_IMPORT_STORAGE_PATH = "C:\Users\Hadi\Desktop\Temp\appdata"
```

### Troubleshooting — reset import job tables

**Try the UI first.** A stuck job no longer needs a database intervention: press **رها کردن** on the row, or wait for the watchdog. The SQL below is for wanting a clean slate, not for unwedging a job.

If jobs are stuck or you need a clean slate, run this in PostgreSQL (does **not** delete already-imported master data; only job tracking rows):

```sql
TRUNCATE TABLE import_job_errors, import_jobs RESTART IDENTITY;
```

`RESTART IDENTITY` resets auto-increment IDs to 1. Uploaded files on disk under `app.import.storage-path` are **not** removed by this query — delete that folder manually if needed.

---

## Audit Trail & Logging

### Audit Trail (entity changes)
- `RepositoryAuditAspect` automatically (via AOP) intercepts repository save/delete operations and records field-level changes in the `audit_log` table (JSONB).
- For **UPDATE**, previous field values are captured as an **independent snapshot** (committed DB state / Hibernate loaded-state fallback) so managed-entity mutations and auto-flush do not produce empty diffs.
- Both `save` and `saveAndFlush` are covered (`saveAndFlush` does not go through the `save` proxy via self-invocation).
- Audit writes are **asynchronous** (`AsyncConfig` + `AuditWriteService`) to avoid adding latency to the main request path.
- The pool uses **`CallerRunsPolicy`** (queue `app.audit.async.queue-capacity`, default 2,000). A bulk import is an unbounded producer — one task per saved row — against a bounded queue, and under the previous default abort policy a full queue threw `TaskRejectedException` *into the import thread*, killing a 9,942-row import with the message `ExecutorService in active state did not accept task`. With CallerRunsPolicy the producer performs the INSERT itself instead: the import slows to the rate audit can sustain rather than dying. This is not a tuning knob — see [docs/jobs.md](docs/jobs.md#audit-writes).
- A few types are excluded from the trail (`AuditEntitySupport.EXCLUDED_TYPES`): `AuditLog`, `LogSheetActionLog`, `LogSheetEntry`, `LogSheetVoidSubmission`, and — since the fix above — `ImportJob` / `ImportJobError`. The import ones are excluded for correctness, not tidiness: a job's own bookkeeping was 57% of the entire audit trail on live data, and the queue it filled was what then rejected the write of that job's final status. **Entities an import creates (assets, locations, …) are still fully audited.**
- `AuditRetentionService` supports **batch purging** of records older than the configured retention period (`app_settings.audit.retention.days`), with mid-run cancellation support; execution happens on a dedicated thread and progress is visible/controllable from the "Settings" panel.
- Audit history can be viewed from the "Audit Logs" page (`/audit-logs`).
- **Do not disable** this DB audit for production accountability — it is separate from application file logging (below).

### Application logging (files under `app.log.path`)

**Four files, because four different people ask four different questions.**

| File | Answers | Volume | Retention |
|---|---|---|---|
| `app.log` | "what happened around 14:32?" — the running narrative | high | 90 days |
| `business.log` | "what did the system **do**?" — imports, scheduler runs, sheet events | tens of lines a day | 90 days |
| `audit.log` | "**who** changed this row?" — one line per audited change | tens of thousands a day | 180 days |
| `error.log` | "what broke, and what caused it?" — errors only, root cause first | rare | 180 days |

> **`audit.log` is new, and splitting it out was the biggest single readability win.** Audit used to be written into `business.log` at **one line per changed field**. Measured on the live database that was **42,498 audit lines against roughly 40 real business events** — 9.8 MB against 708 KB of `app.log`. Anyone opening `business.log` to find out what the system had done was reading a file that was 99.8% something else. See [`AuditTrailLogger`](src/main/java/com/hnp/backendofflinefirst/logging/AuditTrailLogger.java).

#### Where each line goes

The routing is in [`logback-spring.xml`](src/main/resources/logback-spring.xml); this is what it
amounts to. A line goes to every place its row ticks — so the overlaps are deliberate, and the
two dedicated streams never leak into the general one:

| Written by | Console | `app.log` | `error.log` | `business.log` | `audit.log` |
|---|---|---|---|---|---|
| Any class of this application, or any library (Spring, Hibernate, Flyway…), at INFO or above | ✔ | ✔ | only if **ERROR** | — | — |
| `BusinessEventLogger` (the synthetic `…business` logger) | — | — | only if **ERROR** | ✔ | — |
| `AuditTrailLogger` (the synthetic `…audittrail` logger) | — | — | — | — | ✔ **only here** |

So: **the console is `app.log`** (same lines, same layout); **every error is in two places** —
`app.log` for the story around it, `error.log` as its own block — tied together by the `errorId`
both carry; **business events are not in `app.log`**, so search `business.log` for them; and
**audit lines appear nowhere but `audit.log`** — never the console, never `error.log`, because an
audit row is not an error and tens of thousands a day would bury everything else.

#### Rotation, size caps and the archive

Each file rolls **daily, and earlier at `app.log.max-file-size`** (100 MB): the old file is
compressed into `ArchiveLog/` under the same folder, as `<name>-<yyyy-MM-dd>.<n>.log.gz`.

| File | Kept | Total cap of its archive |
|---|---|---|
| `app.log` | 90 days | 2 GB |
| `business.log` | 90 days | 1 GB |
| `audit.log` | 180 days | 2 GB |
| `error.log` | 180 days | 1 GB |

**Whichever limit is reached first wins**: on a busy site the cap can delete the oldest archives
well before their 90 or 180 days are up. If a file must be kept for its full period, watch
`du -sh <app.log.path>/ArchiveLog` after a busy week and raise the cap in `logback-spring.xml`.
The authoritative audit trail is the `audit_log` table, with its own retention setting;
`audit.log` is a copy for reading with ordinary tools.

#### Written off the request thread, never dropped

All four files are written through asynchronous queues (`AsyncAppender`), so a request never waits
for a disk. None of the queues discards lines when it fills (`discardingThreshold=0`): a full queue
makes the writer wait instead, because a silently missing error or audit line is worse than a
slower request. The audit queue is the largest (8,192), sized for a bulk import, which can produce
tens of thousands of audit lines in a few minutes.

#### Personal data in these files

`LogSanitizer` masks any field whose name **contains** password, token, secret or credential, plus
`apiKey`, `presentedKey`, `authorization` and `jwt`. It does **not** mask `nationalCode` or
`phoneNumber`, and `key` is deliberately not a masked word (it would swallow `fieldKey` and the
readings). So personal data can reach these files — in a logged argument or an error message, for
instance. (`audit.log` names *which* fields changed, and the actor, not their values; the values
are in the `audit_log` table.) Treat `app.log.path` and its `ArchiveLog/` as personal data:
readable only by the service account and the people who need them, and covered by whatever rule
applies to the database's own backups. See [docs/security.md](docs/security.md) («Log files»,
«Nothing sensitive in a URL»).

#### The line format

```
2026-08-14T18:49:10.827+03:30 WARN  [http-nio-…-exec-5] [32fb8d26-740] admin@10.0.2.15 POST /batch-import/jobs/X/delete c.h.b.security.WebAccessDeniedHandler - Access denied on …
└─ when, ISO-8601 +03:30      │     └─ thread          └─ correlation │  └─ client IP  └─ what they asked for       └─ source
                              level                        id          user
```

- **Timestamps are ISO-8601 in Asia/Tehran with the offset.** Local time so an operator reads the same clock as the wall; the explicit offset keeps the value unambiguous once it reaches a log store, and lines it up with the database's epoch-millis columns.
- **`clientIp` is on every line** (`X-Forwarded-For` first entry when behind a proxy) — it is the field you want during a security question and it used to be captured but never printed.
- **`%thread` is not redundant with the correlation id**, which is the tempting assumption. `AsyncConfig.wrapWithMdc` copies the whole MDC onto async workers, so a line written by the import pool minutes after the upload still carries that request's correlation id, user and URI — `[import-1] [3e8f33d6-b2b] admin POST /batch-import … [IMPORT_DONE] rowsRead=3000`. Without the thread, nothing distinguishes it from a line on the HTTP thread. Scheduler lines have no correlation id at all, so there it is the only handle.

#### Text or JSON

Default is the human-readable layout above. For shipping to Filebeat → Logstash/Elasticsearch, activate the **`json-logs`** Spring profile:

```bash
SPRING_PROFILES_ACTIVE=json-logs
```

Same four files under the same names — only the encoding changes, so nothing downstream has to be reconfigured. Every MDC value becomes a real field (`correlationId`, `user`, `clientIp`, `method`, `uri`, `errorId`, `failedAt`), which is what makes filtering in Kibana work without grok patterns that break on multi-line stack traces and Persian message text. Profiles compose: `SPRING_PROFILES_ACTIVE=prod,json-logs`.

> JSON is selected by a Spring profile rather than a plain property because logback's own `<if condition="…">` needs the Janino dependency, its `condition` attribute is deprecated in logback 1.5, and nesting `<if>` inside an `<appender>` warns — together that printed ten logback complaints on every boot, which rather defeats a change about readability. `<springProfile>` is Spring Boot's own extension and is silent.

#### Reading `error.log`

Each error is one visually separated block, so there is never a question about which stack trace belongs to which failure:

```
──────────────────────────────────────────────────────────────────────────────
2026-08-14T18:45:29.086+03:30 ERROR errorId=409a101 [53961cc9-c2c] admin@10.0.2.15 POST /batch-import/jobs/AAA/delete thread=http-nio-…-exec-6
  failedAt=ImportJobService.delete
  c.h.b.service.importjob.ImportJobService - !!! [SVC] ImportJobService.delete | 4ms | errorId=409a101 | IllegalArgumentException | Import job not found.
java.lang.IllegalArgumentException: Import job not found.
	at …
```

| Element | Why |
|---|---|
| The rule + blank line | The old file had **16 message lines against 904 stack-frame lines**; the thing you were looking for was invisible between walls of `at org.springframework…`. |
| `errorId` | Ties this entry to the propagation lines the same failure leaves in `app.log`, and gives a person something to quote. Two requests failing in the same second cannot be told apart by timestamp. |
| `failedAt` | The innermost method that actually threw. |
| **Root cause first** (`%rEx`) | The real problem is the first line, instead of forty frames of proxy and filter wrapping above it. Depth-capped at 30. |

**One exception is logged once.** As a failure travels REPO → SVC → WEB it passes the logging advice at each layer; only the innermost writes the stack trace, and the outer layers add a one-line `propagating from …`. That rule is keyed on the **exception's identity** — it used to be a per-request boolean, which meant a *second, unrelated* error in the same request was mistaken for a propagation of the first: logged at WARN, without a trace, and therefore never written to `error.log` at all. The second failure simply vanished.

| Channel | Level (default) | What it contains |
|---|---|---|
| **WEB / API** (`LoggingAspect`) | **INFO** | Controller entry/exit (request boundary) |
| **SVC / REPO** (`LoggingAspect`) | **DEBUG** | Method entry/exit + arg/result serialization — quiet during Import/bulk |
| **Business** (`BusinessEventLogger` → `business.log`) | **INFO** | Import start/finish summaries, scheduler runs, important ops |
| **Audit** (`AuditTrailLogger` → `audit.log`) | **INFO** | One summary line per audited change: action, entity, id, actor, field names |
| **Explicit `log.info`** in services (e.g. `[IMPORT]`, `[IMPORT_JOB]`) | **INFO** | Job lifecycle and import totals |
| **Errors** | **WARN / ERROR** | Failures (always) |
| **Hibernate SQL** | **WARN** | SQL trace off by default (enable DEBUG only when diagnosing) |

**Why SVC is DEBUG:** Import and other bulk paths call many services per row. Logging every entry/exit at INFO (with Jackson serialization of entities) can produce tens of thousands of lines per file, fill async log queues, and slow the import thread. Serialization runs **only when** the corresponding level is enabled (`isInfoEnabled` / `isDebugEnabled`).

**To temporarily see service method traces** (very verbose during Import):

```properties
logging.level.com.hnp.backendofflinefirst.service=DEBUG
```

Other logging notes:

- `LogSanitizer` strips/masks sensitive information (e.g., passwords) before it's written to logs.
- **`RequestMdcFilter`** runs *ahead* of Spring Security and adds the correlation id, method, URI and client IP — deliberately early, so security's own log lines (a rejected JWT, a CSRF failure, a locked account) already carry a correlation id. The id is the request's `X-Correlation-Id` header when there is one, otherwise 12 random characters. **Behind the PWA's Docker nginx (since `mfdcs-pwa:1.0.3`) every `/api/` request carries one**: nginx's own 32-hex-digit `request_id`, which is also the `request_id` field of nginx's access log — so the same id finds a request in both logs (the PWA's `docker/DEPLOY.md` §7a). nginx overwrites whatever the client sent, so a tablet cannot choose it; a client that reaches 8081 directly still can.
- **`UserMdcFilter`** adds the username, and is registered **inside** the Spring Security chain (right after the context is restored, and after the JWT filter on the API chain). That placement matters: a filter merely ordered *after* the chain only wraps what comes downstream, and the denials worth logging are raised *inside* it — which is why "Access denied" used to report `anonymous` for a user who was plainly logged in.
- `SecurityAuditLogger` records security-related events (login/logout, unauthorized access attempts).
- **Rotation is size *and* time**: `maxFileSize` (default 100 MB, `APP_LOG_MAX_FILE_SIZE`) plus daily rolling. Time alone caps only the archive — the *current* day's file could otherwise grow until it filled the disk the app also writes attachments to.

| Property | Env var | Default |
|---|---|---|
| `app.log.path` | `APP_LOG_PATH` | `ProdLog` |
| `app.log.max-file-size` | `APP_LOG_MAX_FILE_SIZE` | `100MB` |
| *(JSON output)* | `SPRING_PROFILES_ACTIVE=json-logs` | text |

### Import troubleshooting log prefixes

```
[IMPORT_STORAGE] configured storagePath=... resolvedDir=...
[IMPORT_STORAGE] store start / store done ...
[IMPORT_JOB] submitted ... scheduling async run after commit ...
[IMPORT_JOB] run start jobId=... filePath=... exists=true
[IMPORT] ExcelImportService.<entity> finished ... success=... errors=...
```

Enable storage path override (Windows example):

```powershell
$env:APP_IMPORT_STORAGE_PATH = "C:\Users\Hadi\Desktop\Temp\appdata"
```

---

## Operations Monitoring (Actuator)

**Readiness includes the database; liveness does not — both are pinned explicitly.**

```properties
management.endpoint.health.group.readiness.include=readinessState,db
management.endpoint.health.group.liveness.include=livenessState
```

Boot's default readiness group is `readinessState` alone: external dependencies are excluded out
of the box. That left `/actuator/health/readiness` green with PostgreSQL unreachable, so a load
balancer would have kept routing traffic that could only fail — every request in this system
touches the database and there is no degraded mode worth staying in rotation for.

Liveness deliberately keeps `livenessState` only. A database outage must not get the container
killed and restarted: that fixes nothing and discards the in-memory session registry,
login-attempt counters and sweep progress with it. **Both groups are named** because overriding
one was measured to change how the other resolves — liveness picked up `db` on its own once
readiness was configured (AGENTS.md gotcha #81).

`show-details` stays at the default (`never`) in production, so no component detail — driver,
database name, validation query — reaches an unauthenticated prober. `/api/health` is a fixed
`ok` string and is a liveness-style check, **not** readiness; point a load balancer at
`/actuator/health/readiness`.


`spring-boot-starter-actuator` is enabled for basic production observability. It replaces reliance on the old `GET /api/health`, which only ever returns a hardcoded `"ok"` and never actually checks whether the database is reachable — that endpoint is unchanged and still used by mobile clients for a lightweight connectivity check (no DB round-trip, since it's polled by offline devices).

Only `health` and `metrics` are exposed (`management.endpoints.web.exposure.include=health,metrics`). Endpoints that can leak configuration or secrets — `env`, `beans`, `heapdump`, `configprops`, etc. — are **not** exposed.

| Endpoint | Access | Notes |
|---|---|---|
| `GET /actuator/health/liveness` | Public (no login) | For process watchdogs / restart automation — reports status only. |
| `GET /actuator/health/readiness` | Public (no login) | For load balancers deciding whether to route traffic — reports status only. |
| `GET /actuator/health` | `GET:/actuator/**` permission (`ADMIN` by default) | Runs the real DB connectivity check and reports `UP`/`DOWN`. `show-details` stays at the safe default (`never`), so no internal detail (DB host, component names, …) leaks even to an authenticated caller. |
| `GET /actuator/metrics`, `GET /actuator/metrics/{name}` | `GET:/actuator/**` permission (`ADMIN` by default) | Runtime counters/gauges — `hikaricp.connections.active`, `jvm.memory.used`, `http.server.requests`, etc. |

The `GET:/actuator/**` permission is seeded in `V1__initial_schema.sql` and granted only to `ADMIN`, following the same pattern as the mobile/web session-admin pages (see [Adding a new endpoint](#adding-a-new-endpoint-required--do-not-skip)). `/actuator/health/liveness` and `/actuator/health/readiness` are permitted without authentication in `WebSecurityConfig` — everything else under `/actuator/**` requires it.

---

## Testing

The project has extensive test coverage:

- **Unit tests**: `service/*Test.java` — business logic (log-sheet lifecycle, assignment, operational unit scope, Excel import, **`AssetHierarchyService`** placement trees, uniqueness validators, etc.)
- **Security tests**: `security/EndpointSecurityTest.java` — verifies endpoint permissions.
- **Integration tests**:
  - `integration/ApiIntegrationTest.java` — REST API flows
  - `integration/AssetHierarchyCascadeIntegrationTest.java` — end-to-end hierarchy cascade, scope, FK constraints, and asset sync touches against **Testcontainers PostgreSQL**
  - `integration/SchemaConstraintsIntegrationTest.java` — case-insensitive uniqueness, one asset per sub-function, user contact fields, asset `active` behaviour
  - `integration/MobileBundleApiIntegrationTest.java` — bootstrap/bundle APIs
  - `integration/ApiSessionIntegrationTest.java` — JWT session registry: login registers a device, a second login supersedes the first, revocation blocks the next call, admin page rendering/search
  - `integration/WebSessionConcurrencyIntegrationTest.java` — web session control: a second form login expires the first browser, admin `/web-sessions` page lists and expires sessions
  - `integration/JwtForgeryIntegrationTest.java` — **signs real tokens with the real key** and asserts what that does and does not buy: a forged `perms` claim grants nothing, a `jti` paired with another user's `uid` is refused in both directions, a forged `exp` cannot outlive the session row, and a permission granted or revoked mid-session applies on the next request
  - `integration/AuditTrailOutlivesUserIntegrationTest.java` — an audit row is written even when its actor was deleted first, including through the real async path, plus a `pg_constraint` check that the foreign key stays absent
- **`support/WithAppUser`**: a custom annotation to simulate an authenticated user with a given role/permission in tests.

Run all tests (requires Docker for Testcontainers):

```bash
mvnw.cmd test
```

Code coverage report (JaCoCo) is generated after running tests at:

```
target/site/jacoco/index.html
```

> `application-test.properties` configures a separate test profile with the same Flyway schema (no manual database setup needed — handled by Testcontainers).

---

## Build & Deploy

Build the executable JAR:

```bash
mvnw.cmd clean package
```

Run the generated jar:

```bash
java -jar target/backend-offline-first-0.0.1-SNAPSHOT.jar
```

### Static assets carry a content hash

The panel's CSS and JavaScript are served under a name that includes a hash of the file itself —
`/css/app.css` goes out as `/css/app-297299d603104650da0f972723cb3ee2.css` — so the URL changes
whenever the content does. Thymeleaf's `@{...}` rewrites the links itself, and the links *inside*
CSS are rewritten too, which is what keeps the Vazirmatn `@font-face` sources and the Bootstrap
Icons font resolving.

This is a correctness measure, not a performance one. Without it every deployment reuses the same
URLs, so any cache anywhere on the path — the browser, a corporate proxy, an endpoint-protection
product — can keep handing out an older stylesheet. That failure is invisible: the response is a
**200**, nothing appears in the console, no request fails, and the data is identical. The only
symptom is a page that quietly renders like an older version of itself.

Two consequences worth knowing:

- **A mismatch is now loud instead of silent.** A hashed URL that no longer exists does not fall
  back to the current file; it 404s (and, behind the security chain, redirects), so the browser
  refuses to apply it and says so. That is the desired trade: a visible failure beats a page that
  looks subtly wrong for weeks.
- **The unhashed path keeps working.** `/css/app.css` still serves the current file, so anything
  that hard-codes a plain path is unaffected.

Verify after a deployment by viewing source: every `<link>` and `<script>` should carry a hash.
If one does not, it is being served unversioned — the old behaviour rather than a broken page,
but worth fixing before it bites.

### Shipping logs to Filebeat / Logstash

Logs are human-readable text by default. To emit JSON instead, start with the `json-logs` profile:

```bash
SPRING_PROFILES_ACTIVE=json-logs java -jar target/backend-offline-first-0.0.1-SNAPSHOT.jar
```

The same four files (`app.log`, `business.log`, `audit.log`, `error.log`) are written under `app.log.path` with the same names — only the encoding changes, so a Filebeat input pointed at that directory needs no path changes when you switch. Every MDC value becomes a real field (`correlationId`, `user`, `clientIp`, `method`, `uri`, `errorId`, `failedAt`, `thread_name`), and stack traces arrive as a single `stack_trace` string rather than as multi-line events Filebeat has to stitch back together. A minimal input:

```yaml
filebeat.inputs:
  - type: filestream
    paths: [ "/opt/app/ProdLog/*.log" ]
    parsers:
      - ndjson:
          target: ""
          overwrite_keys: true
```

Profiles compose, so a production profile keeps working: `SPRING_PROFILES_ACTIVE=prod,json-logs`.

### What the request log may contain

`LoggingAspect` writes the arguments and return value of every controller, service and repository
call. Three rules keep that from costing more than the call itself, and all three exist because
the second one alone was not enough:

| Rule | Why |
|---|---|
| Infrastructure is outside the pointcut (`web.support` is excluded) | An MVC interceptor's arguments are the request, the response, the **handler** and the `ModelAndView`. For a static resource that handler is a `ResourceHttpRequestHandler`, and serialising it reads the file. |
| Arguments and results are **allowlisted** — application types, JDK value types, Spring Data paging; everything else is logged by class name | The object that caused the outage was one nobody had thought to exclude. A denylist would also still serialise a Spring Security `Authentication`, principal and all. |
| The aspect's ObjectMapper is a private copy that writes `byte[N]` instead of a byte array's contents, and `SimpleName(filename)` instead of walking a `Resource` | The only rule that works at depth: `DownloadedAttachment` is an ordinary record that happens to hold a file — a `Resource` since downloads stream, whose getters would read the whole file. |

`ResponseEntity` is summarised as `{status:…,body:…}` rather than serialised — `GET /api/attachments/{id}`
returns up to 25 MB of file, and its headers object expanded into forty mostly-null fields on every
API call.

> **Truncating the finished string is not a safety measure.** `MAX_JSON_LENGTH` trims the line
> after the memory has been spent building it. That distinction is the whole lesson: an
> `OutOfMemoryError` served static assets in 8–28 seconds until the heap gave out, with a 4,000
> character cap in place the entire time.

### The warnings a clean startup still prints

A healthy boot prints **one** warning line. It is accounted for and is not a defect — which is
worth writing down, because the only thing worse than a warning nobody fixed is a warning nobody
recognises.

| Warning | Count | Why it is there |
|---|---|---|
| `InitializeUserDetailsBeanManagerConfigurer` | 1 | Spring Security is telling you it will **not** auto-wire a `UserDetailsService`, because this app supplies its own `AuthenticationProvider`. That is deliberate — see the comment on `WebSecurityConfig.webSecurityFilterChain` about why the `AuthenticationManager` is explicit (a failed login was otherwise counted twice against the lockout policy). `AppAuthenticationProvider` calls `UserDetailsService.loadUserByUsername` itself, so nothing is unwired. It can be silenced by raising that logger to `ERROR`; left visible on purpose, since quietening security messages is a habit worth not forming. |

Three others used to appear here and are gone.

`HHH90000025` (the Hibernate dialect was named explicitly when Hibernate 6 detects it from the
connection) and the `spring.jpa.open-in-view` notice — see
[Configuration](#configuration-applicationproperties) for why turning it off is safe in this
codebase.

And eleven `SpringProfileIfNestedWithinSecondPhaseElementSanityChecker` lines, which took the
longest to be rid of and are worth a paragraph. `logback-spring.xml` used to nest
`<springProfile>` *inside* each appender to choose that appender's encoder; Spring Boot documents
and implements the element as top-level only, and objected once per nesting. The selection worked
anyway, and that was the actual problem: it depended on behaviour Spring Boot explicitly rejects,
to guard a failure that is **silent** — if a release stopped honouring the nesting, the
application would keep logging happily, in text, into a Logstash pipeline indexing none of it.

The profile now wraps the appenders from outside, which is the supported form and prints nothing.
The five encoder-owning appenders are therefore declared twice. The old objection to that was
drift — a rotation policy that diverged between the formats would lose logs in whichever one
nobody was reading — so no rotational value is written inside a branch: paths, archive patterns,
histories and caps are properties defined once at the top of the file and referenced by both.
`LogbackProfileConfigTest` then compares the branches element by element and fails the build on
any difference other than the encoder. Verified live in both directions: under `json-logs` the
console, `app.log`, `audit.log` and `error.log` all emit JSON (with `stream` tags and root-cause-
first stack traces), and without it all four are the human-readable patterns — with no logback
status output either way.

Production environment settings can be overridden via the environment variables in the [Configuration](#configuration-applicationproperties) table, or via an `application-prod.properties` file (kept out of Git).

### Local settings — the `local` profile

A developer machine keeps its own values (database, JWT secret, `APP_OUTBOUND_SECRETS_KEY`, the
webhook allow-list, storage paths) in **`src/main/resources/application-local.properties`**, read
from the classpath only while the `local` profile is active. **`local` is the default profile**
(`spring.profiles.default` in `application.properties`), so an IntelliJ run with no profile chosen
reads it with no setting; any active profile replaces the default — the tests run with `test`, a
production service with `prod`. It can also be named explicitly:

- IntelliJ: Run configuration → *Active profiles*: `local`;
- Maven: `mvn spring-boot:run -Dspring-boot.run.profiles=local`;
- a JAR: `--spring.profiles.active=local`.

Start from the committed template beside it, **`application-local.properties.example`**, which
lists every key worth overriding with a comment and no secret. The real file is in `.gitignore`
(`application-*.properties`); both are copied to `target/classes` for the IDE but **excluded from
the JAR** (`maven-jar-plugin` in `pom.xml`), and the real one is never read by the tests (they run
with the `test` profile) or by a production service (`prod`). Environment variables still override it. One rule matters: **once a target system's
credential has been saved with `app.outbound.secrets-key`, keep that key** — another key cannot open
it, and the application refuses to start while a stored secret has no key.

---

## How big a log sheet may get

A `SCOPE` template resolves its assets from the hierarchy **on every run**, so the size of the
sheet it produces is not something anybody chose once — it grows as the plant does. Two
thresholds bound it:

```properties
app.log-sheets.max-assets-per-sheet=${APP_LOG_SHEETS_MAX_ASSETS_PER_SHEET:300}
app.log-sheets.warn-assets-per-sheet=${APP_LOG_SHEETS_WARN_ASSETS_PER_SHEET:150}
```

**The maximum is refused in one place and only warned about in another.**

| Where | What happens |
|---|---|
| Saving a template, creating a custom sheet | **Refused**, naming the actual count and the limit, in Persian |
| Template asset preview | A banner above the count, so a scope that has outgrown the limit is visible before the scheduler starts complaining |
| The scheduler | **Generates the sheet anyway** and logs a WARN naming the template |

That asymmetry is deliberate. Refusing in the scheduler looks like the safer choice and is the
worse one: the round would silently not happen because the plant grew, the shift would find no
work, and there would be nothing to look at but an absence. A large sheet is a visible problem; a
missing round is not.

What actually breaks first is not the database:

1. **The tablet** rewrites the whole entries array into IndexedDB on every asset save.
2. **The round.** A sheet is one operator's claim — it cannot be split between two people, and
   one that cannot be finished in a shift simply expires.

A third item used to head this list and no longer applies: the web fill page rendered every entry
in one form and resubmitted all of them on every save, so past Tomcat's
`server.tomcat.max-parameter-count` (10,000 by default, unset here) the extra parameters were
dropped **silently**. It now edits one asset at a time in a dialog that posts only that asset, so
the parameter count no longer grows with the sheet. Kept here because the ceiling was chosen
partly for it — the two reasons above are the whole case for the number today.

Setting the maximum to `0` or less disables the refusal, for a site that genuinely wants one
enormous sheet. The warning still fires.

## Before production — the settings that must not stay as they ship

Every default below is deliberate for a developer's first run and **wrong for a plant**. All are
overridable by environment variable.

**The application now tells you.** `ProductionReadinessRunner` checks four of these on every boot
and prints a bordered WARN block naming each one that is still on its shipped value — because a
checklist in a README is read once, by whoever set the system up, and never again. It warns
rather than refusing: a plant that is already running must never be blocked from restarting by a
configuration rule, and a check that stops local development becomes a check that gets switched
off. See [docs/jobs.md](docs/jobs.md#production-readiness-check).

**On a production server, make it refuse.** Once the settings below are right and the `admin` password is changed, set
`app.security.enforce-production-config=true` (`APP_SECURITY_ENFORCE_PRODUCTION_CONFIG`): the server then does not start while one
of them is still as shipped. When to turn it on, what it refuses and the dated way out:
[docs/deployment.md](docs/deployment.md#enforce-production-config).

| What | Ships as | Set it to |
|---|---|---|
| `APP_AUTH_JWT_SECRET` | a published development string | ≥32 bytes of real randomness, unique per environment. Changing it invalidates every issued token, so every tablet logs in again once |
| `SPRING_DATASOURCE_PASSWORD` | `offline_first_app` | a real credential |
| `APP_CORS_ALLOWED_ORIGINS` | `*` | the PWA's actual origin(s) |
| `APP_AUTH_LDAP_TRUST_SELF_SIGNED` | `true` | `false`, with the controllers' certificates pinned in `APP_AUTH_LDAP_TRUSTSTORE` (see [Active Directory (LDAP) authentication](#active-directory-ldap-authentication)) |
| Bootstrap admin | `admin` / `admin123` | change the password at first login. `AdminBootstrapRunner` only creates it when no `ADMIN` exists, so it is not recreated after you change it |
| Integration keys | none issued | issue one **per consumer** from `/integration-keys`, so a leak is revoked without stopping the others. An API with no key issued is already closed |

Three more that are not environment variables:

- **Probe the right endpoint.** A load balancer must read `/actuator/health/readiness`, which
  includes the database. `/api/health` returns a fixed `ok` and stays green with PostgreSQL down.
- **Back up `app.attachments.storage-dir` with the database.** Rows and files are only meaningful
  together; restoring one without the other leaves readings pointing at bytes that are gone.
- **Serve over TLS and keep the PWA same-origin with the API.** Bearer tokens and API keys are
  both sent in plain headers, and the [server URL rules](#mobile-api-offline-sync) assume the
  tablet reaches the API through the same origin it loaded the app from.

## Default User

On first startup, if no user with the `ADMIN` role exists, `AdminBootstrapRunner` automatically creates one:

```
username: admin
password: admin123
```

⚠️ **This is a default password — change it immediately after your first login from the "Users" page.**

---

## License

Copyright (C) 2026 **hadi_hnp**

This project is free software: you can redistribute it and/or modify it under the terms of the [GNU General Public License v3.0 or later](https://www.gnu.org/licenses/gpl-3.0.html) (GPL-3.0-or-later).

See the [LICENSE](LICENSE) file for the full license text.
