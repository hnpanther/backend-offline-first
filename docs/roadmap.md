# Roadmap — decisions deferred, with the facts they rest on

> **No design in this file is implemented.** Every other document under `docs/` describes the
> system as it is; this one describes work that has been thought through and not done. Keep the
> separation — a reader who cannot tell the two apart will trust a design as if it were
> behaviour, which is exactly the failure the documentation rule in `CLAUDE.md` exists to
> prevent.
>
> When one of these is built, move the content into the reference documents it belongs to
> (`hierarchy.md`, `security.md`, `log-sheets.md`, `schema.md`) and delete the section here.

**The current priority (decided 2026-12-08): [§62, one review of sync, offline work and data loss for log sheets and forms](#sync-review-priority).** Nothing else here is started before its data-loss findings are closed. Recorded the same day, after it: [§63, every stored file through one path](#one-storage-path) (**built 2026-12-12**), [§64, the read-only and calculated field delivery plan](#read-only-calculated-plan) and [§65, an asset's history from another system](#external-asset-history).

**Implementation plans added on 2026-12-03.** [Plant-wide online asset search](#global-asset-picker), [field hints](#field-hints), [read-only instructions](#form-instructions), [calculated fields](#calculated-field-delivery), [local and S3 attachment storage](#attachment-store-delivery), and [future online backup design](#online-backup-followup). Hints, instructions, calculated fields and the storage are built since; each section says so.

**Mobile fleet management.** [Physical devices, unit custody, installed versions and enrolment history](#mobile-fleet-register).

**Open question.** [§87. Can we raise or lower the quality of saved photos, videos and voice recordings?](#media-quality)

Sections come in two kinds, and the difference matters when you read one:

**CBM status.** [Template parameter selection (53A)](#cbm-selection) shipped in V38. Planned work includes
[offline NFC observations](#cbm-offline), [shared measurement history](#cbm-measurements),
[time-varying warning and danger limits](#cbm-limits), [delivery and acceptance](#cbm-delivery), [online capture and form approval](#cbm-form-policy), [repeatable subforms](#cbm-repeatable), [technical delivery details](#cbm-technical), and [the CBM requirements document mapped onto this system](#cbm-requirements).

- **A feature that does not exist** (§1, §2, §3, §4, §9, §10, §12, §13, §15, §16, §17, §19, §37, §38, §43, §45, §48, §49, §51, §52, §57, §65, §73 — the organisation's identity provider at sign-in (its one-time code is built), §74 — a print format per form and per log-sheet template, §75 — custom reports in SQL, which replaces §45's recommendation, §69 — a path towards services and Kafka, recorded as **not a priority**, §71 — updating the APK in place, §72 — the device clock beyond the server's floor, [§76](#connected-form) — data from other systems on a form and on an asset, and a filing sent back, [§88](#after-calculated-fields) — what a calculated field could do next, ; of [§84](#field-dependencies) and [§86](#filing-buttons) only the parts named «Left» at their head) — nothing in the description is running. §62 is a review, not a feature — started 2026-12-12, its first pass and three fixes recorded in the section. (§24 was here; every phase of it is built, and what remains is one bounded gap it names. §26, §28, §31 phase 1 and §32 are built on the `feat/filters-categories-search-signature` branch — see each section's first lines; §31 phase 2's reference-data module (`V22`) and its field types and device lease (`V23`) are built; what remains of it is named in its first lines. **§39 carrier 3 is built through V32** — definitions, filings, freeze on first save, draft/final, approve/void, reopen with revisions, panel fill, and the admin all-submissions page. Department axis, a review outcome beyond approve/void, and external handoff remain. **§50 is built** — the panel info mark, the coloured value, the void page, and the tablet's read-only band. **§56 is built (V40)** — a submitted asset-parameter line is a sample of the existing alarm. **§61 A (reference documents, phase 1), B (instructions and calculated fields, as §64) and C (S3 for attachments) are built**; phase 2 of A is not. **§55 and §64 are built**: instructions in V62–V63, calculated fields on 2026-12-17. **§63 is built (2026-12-12)**: every file through one store.)
- **A proposal that was weighed and declined** (§14, §33, §70 — soft delete for rounds and filings) — kept because the argument is what stops it being re-proposed every year, and because the conditions that would change the answer are written into it.
- **Behaviour that does exist, with a decision about it deliberately deferred** (§5, §7, §8, §18, §54). The
  "what happens today" parts of these are true and are also documented in the reference files;
  what is unbuilt is the *change*. They are here so that somebody meeting the behaviour in the
  field can tell "known and decided against for now" from "nobody has noticed this yet".
- **Built since** ([§89](#form-equipment-and-units) — a form that knows its equipment and its follow-up unit, V92, [§77](#login-captcha), [§78](#alarms-without-refresh), §79, [§80](#sign-in-per-channel), §81, §82, [§85](#two-step-formula) and §87 — all on 2026-12-31; §6, §11, §26, §27, §28, §32, §34, §35, §40, §41, §44 and §47 (V79), §60 — a form's approval policy and looking an approved filing up by number (V74), and §31's first phase) — kept only as a pointer to where the answer now lives, and deleted
  the next time this file is tidied.

Each section records the **facts about the current system** that the decision depends on. Those
facts were expensive to establish and are the part most worth keeping: a design can be
re-argued cheaply, a constraint discovered by reading five files cannot.

---

# 1. Sub-assets — a component that belongs to another asset

*Raised as: "a computer is an asset, and its GPU / RAM / disk also need to be defined."*

## What the model does today

| Fact | Where |
|---|---|
| `asset_entries` has **no `parent_id`** — an asset is a leaf, and its parent is always a sub-function | [schema.md](schema.md) |
| `asset_entries.sub_function_id` is `NOT NULL` — every asset sits in a position | [hierarchy.md](hierarchy.md#2-the-physical-tree-in-detail) |
| `ux_asset_entries_active_sub_function` is **partial on `WHERE active`** — one *installed* asset per position, unlimited retired ones | [hierarchy.md](hierarchy.md#4-nfc-identity-and-asset-replacement) |
| `sub_functions` **self-nest** via `parent_id`, and carry every ancestor id denormalised | [hierarchy.md](hierarchy.md#ancestry-is-denormalised-on-purpose) |
| `findByClassIdInSubFunctionScope` is a **recursive CTE** over `sub_functions.parent_id` | `AssetEntryRepository` |
| The NFC tag belongs to the **position**, not the equipment, and `ux_sub_functions_tag_lower` makes it unique plant-wide | [hierarchy.md](hierarchy.md#4-nfc-identity-and-asset-replacement) |
| The PWA matcher resolves **one entry per scan** — `entries.find(e => e.nfcTagId === needle)` | PWA `services/nfc/matchLogSheetEntry.ts` |

## Where this sits in the standards

The existing model is already the standard one: a sub-function is a **functional location**
(ISO 14224 / IEC 81346, `FLOC` in SAP PM) and an asset is the **equipment installed in it**.
In ISO 14224's taxonomy a component (*maintainable item*) is its own item with its own history,
not an attribute of its parent — so **components should be assets, not fields**. A field is the
right shape only for a value that is read; anything with a life, a replacement and a history of
its own is an asset.

## The question that decides the design

**Does the component travel with the machine, or stay with the position?**

- *Stays* — "the RAM in slot 1 of PC-01" is what gets inspected → **Option A**.
- *Travels* — a serialised module moves to another machine and its history goes with it, which
  is precisely why SAP separates Equipment from Functional Location → **Option B**.

## Option A — components as child sub-functions (no migration)

```
Sub Fn  PC-01              (tag: PC-01)  → Asset: Dell OptiPlex  [class: Computer]
  ├─ Sub Fn  PC-01-GPU                   → Asset: RTX 4060       [class: GPU]
  ├─ Sub Fn  PC-01-RAM-1                 → Asset: 16GB DDR5      [class: RAM]
  └─ Sub Fn  PC-01-SSD                   → Asset: 1TB NVMe       [class: SSD]
```

Works with what already exists, unchanged: ancestry is filled automatically, the scope CTE is
recursive so a template scoped to `PC-01` picks up every component beneath it, component
replacement is ordinary asset replacement, unit scope and every report keep working.

Costs: a much larger and deeper sub-function tree; the Excel import needs to express nesting;
and the NFC problem below.

## Option B — `parent_asset_id` on `asset_entries`

Closer to SAP's *superior equipment*. What has to change:

| Area | Change |
|---|---|
| Migration | `parent_asset_id` + index, and a decision on ancestry (repeat the denormalised pattern, or a recursive CTE) |
| `AssetHierarchyService` | The only class allowed to write placement — must cascade and reject parent cycles |
| `ux_asset_entries_active_sub_function` | Must be revisited: several active components under one sub-function becomes meaningful |
| Scope queries | Every `findByClassIn*Scope` has to decide whether components are returned |
| Log sheet generation | Does one sheet carry the machine *and* its components? Both `EXPLICIT` and `SCOPED` |
| Deactivation | What happens to components when the parent is retired |
| PWA | Bundle, asset list, the per-asset completion count, the fill UI |
| Docs | `hierarchy.md`, `schema.md`, `log-sheets.md` |

## The real blocker, in both options: NFC

The fill flow is built on **one scan = one asset**. Tags are unique plant-wide, and the matcher
returns the first entry whose tag matches — so components cannot share their parent's tag, and
putting eight chips on one cabinet is not a real option.

Any component model has to answer this first. Three ways out, cheapest first:

1. **Scan the parent, fill a group.** One scan opens a form covering the machine and its
   components. Changes the matcher (return a set, not one entry) and the fill UI — **not** the
   data model.
2. **A tag per component.** No code change; an operational burden.
3. **Untagged components via manual entry.** Possible today, but gated behind a permission or an
   NFC fault report, so it is a fallback rather than a normal path.

## Suggested order

1. Model one machine with **Option A** and no code at all. If it holds, stop.
2. If "one scan, many rows" is needed, change the matcher and the fill UI only.
3. Reach for **Option B** only when a serialised component genuinely moves between machines and
   has to carry its history along.

**§37 is the other half of this.** §1 asks what a *component* is; §37 asks what a *position holds*
— the equipment installed in it, what a swap does and does not carry today, and where a process
parameter belongs as against a machine parameter. Read both before changing `asset_entries`.

---

# 2. Request rate limiting

*Raised by a security review. **Deferred deliberately, not overlooked.***

## What exists today

| Fact | Where |
|---|---|
| Failed **logins** are throttled per username, with a lockout | `LoginAttemptService`, `app.auth.login-attempt.*` |
| That throttle sits in `AppAuthenticationProvider`, so it covers **both** chains — the web panel and `/api/auth/login` | `AppAuthenticationProvider` |
| The integration API bounds **response size** (`app.integration.max-page-size`, hard ceiling 1,000) | [log-sheets.md](log-sheets.md#third-party-integration-api--integrationv1log-sheets-and-since-v68-integrationv1form-submissions) |
| The mobile batch bounds **items per request** (`app.sync.batch-max-items`, 500) | `LogSheetService.submitBatch` |
| An API key's `last_used_at` write is throttled so a per-minute poller does not cause a write per request | `ApiKeyService.LAST_USED_THROTTLE_MS` |
| The endpoints reachable **without a session** — `/api/auth/login`, `/api/auth/challenge`, both device-enrolment calls and, since V82, the two of the one-time code — are limited **per client address** by the PWA's Docker nginx (since `mfdcs-pwa:1.0.2`: `PWA_AUTH_RATE` 60/min, `PWA_AUTH_BURST` 30, then `429` with a Persian JSON message). Measured: 45 rapid sign-ins → 33 answered, 12 refused, the rest of `/api` and signed-in calls unaffected | the PWA's `docker/nginx/templates/default.conf.template`, [issue.md](issue.md) B-06 |
| **Nothing else limits requests per second, per key, per user or per IP** — not the panel's `/login`, not `/integration/**`, not a client that reaches port 8081 directly, and not an installation without Docker whose nginx file was copied from the PWA's `docs/deployment.md` before 2026-12-27, when the sign-in limit was added to both examples | — |

## What one refused request actually costs

Measured against the code rather than estimated, because the shape of it decides how urgent this
is. **A request with no `X-API-Key` header at all is the cheapest thing an attacker can send and
still costs this server a write.** `ApiKeyAuthenticator.authenticate` returns at its first line
for a missing key and at its second for a malformed one — neither reads the database — but
`IntegrationApiKeyFilter` then records a usage row and logs a WARN regardless. That is deliberate
and correct (the refusals are the rows worth having; a run of `INVALID_KEY` from one address is
the only evidence anybody gets that keys are being guessed), and it is also the asymmetry: zero
cost to the sender, one INSERT and one log line to the receiver.

Under sustained load the write does not simply queue forever. `ApiKeyUsageWriteService` runs on
`auditExecutor`, whose `CallerRunsPolicy` is load-bearing by design: once the queue is full the
INSERT is performed **on the request thread**. For an audit trail that is the right failure —
"slower" beats "missing" — but it means a flood degrades request latency rather than being
absorbed silently.

Three things bound it today, and all three are properties of the deployment rather than the code:

| Bound | Where | What it does not cover |
|---|---|---|
| Nightly purge at 03:00 | `ApiKeyUsageRetentionService`, cron `0 0 3 * * *` | A flood **within** one day is unbounded until the purge runs |
| Queue capacity 2,000 before `CallerRunsPolicy` engages | `app.audit.async.queue-capacity` | Once engaged, every further request pays the insert inline |
| **nginx does not proxy `/integration/**` at all** — only `/api/` is forwarded | the PWA's `docs/deployment.md` | Reaching it needs direct access to port 8081 |

The third is the one carrying most of the weight, and it is the one most easily lost: adding a
`location /integration/` block to nginx, or exposing 8081, removes it without anything failing.
**If that changes, add the limit in the same commit** — the `limit_req_zone` below is the whole
fix and it needs no application change.

## Why it is acceptable now

Every reachable surface is already bounded in the dimension that costs the server: a request
cannot ask for an unbounded page, submit an unbounded batch, or brute-force a password. What is
missing is a bound on *frequency*, and the deployment shape supplies that instead — a plant LAN,
no route from the internet, integration keys issued one per named consumer and revocable
individually.

## What would make it urgent

Any one of these, and this stops being a reasonable trade:

- the API becomes reachable from outside the plant network, or from a segment holding devices
  nobody administers;
- an integration is given to a third party whose polling interval you do not control;
- the tablet fleet grows to the point where a stuck client retrying in a tight loop is
  indistinguishable from normal traffic (see § 3 below — the two problems meet there).

## Where it would go

Not in the application. A limit belongs at the edge that already terminates TLS, because that is
the layer that can drop a request before it costs a thread or a database connection:

```nginx
limit_req_zone $binary_remote_addr zone=api:10m rate=20r/s;
```

Inside the application, the one place worth a bespoke limit is the integration chain, keyed on
`api_keys.key_id` rather than on IP — an integration is identified by its key, and several may
share one host.

---

# 3. The cost of `/api/log-sheets/inbox` per pull

*Raised by a performance review. **A scaling ceiling, not a defect.***

> **Partly built 2026-12-31 (issue R-68).** An unchanged round is no longer sent: the tablet names what it holds in `X-Held-Bundles` and gets the id back
> ([log-sheets.md](log-sheets.md#held-bundles)). That is option 1 below for each round instead of the whole inbox, so one changed round does not resend the others. The server
> still builds every round, because the version is a digest of its content; the arithmetic below about queries is therefore unchanged
> ([performance.md](performance.md#inbox-r68)).

> **Corrected 2026-11-16.** This section first said the PWA calls the inbox on **every** sync tick.
> It does not, and `git log` shows it never did: the 30-second timer runs the *push* pass only. The
> inbox is pulled on sign-in, when the connection returns, on the list page's refresh and
> claim/release, after a round is submitted, and after a push pass that delivered something — the
> PWA's `docs/sync.md`, «When sync runs». The per-pull cost below is unchanged; the frequency is
> lower than the arithmetic assumed. The flip side is a freshness gap: a tablet left open and idle
> learns of a new assignment, a cancellation or a reference-list change only at one of those
> triggers. Closing it with a periodic pull is exactly the load this section describes, which is
> why option 1 below comes first.

## What the endpoint does today

```java
List<LogSheetBundleDto> assigned = logSheetAccessService.findAssignedTo(userId).stream()
        .map(bundleService::buildFullBundle)     // ← the whole bundle, per sheet
        .toList();
```

| Fact | Consequence |
|---|---|
| `buildFullBundle` runs entries + filler names + context + fault reports + attachments per sheet | roughly a dozen queries **per assigned sheet** |
| `buildContext` walks the location tree | level-wise since the N+1 fix, but still several queries |
| The PWA calls this on sign-in, reconnection, the list page's refresh and claim/release, after a submit, and after a push pass that delivered something — **not** on every 30-second tick (corrected above) | one full rebuild per tablet per pull |
| There is no `ETag` / `If-None-Match`, so an unchanged inbox is re-serialised in full | the response is rebuilt whether or not anything moved |
| `idx_log_sheets_assignee_user_id` exists, so finding the sheets is cheap | the cost is the bundles, not the lookup |

**This is deliberate, and the reason is offline-first.** The inbox is not a listing — it is the
pre-provisioning step that puts everything a tablet needs to work without a network into
IndexedDB. Trimming it to a summary would mean a tablet that walks out of coverage holding a list
of sheets it cannot open.

## Where the ceiling is

With tens of tablets and one to three assigned sheets each, this is a fraction of a second per
pull against a 10-connection pool — comfortably inside budget. The arithmetic to redo before a
larger deployment is: **tablets × assigned sheets × ~12 queries × pulls per minute** — today the
pulls follow the operators' own actions and deliveries rather than a clock. Watch for it when any
of these change:

- the fleet grows past roughly a hundred devices;
- operators routinely hold many sheets at once rather than one or two;
- a **periodic** inbox pull is added — for fresher assignments or reference lists — or the pull is
  tied to `syncIntervalMs`: that turns the arithmetic into `÷ interval` for every tablet, and is the
  change most likely to be made for an unrelated reason.

## The options, cheapest first

1. **Conditional GET.** An `ETag` over the assigned set's `updated_at` values turns a quiet tick
   into a 304 and one cheap query. Changes no data shape, and the PWA already stores an
   `inboxSnapshot` it could fall back to. Most of the win for the least risk.
2. **Cache the context, not the sheet.** Sheets from one template share almost all of their
   context; today each rebuilds it. A short-lived per-template cache would cut the per-sheet
   queries without changing the response.
3. **Split the inbox.** A light list plus bundles fetched on demand. **This one changes the
   offline guarantee** — a sheet is only openable offline once its bundle has been fetched — so
   it needs the fill flow and the pre-provisioning tests reconsidered together, not a patch.

Take them in that order. Option 1 is invisible to the client; option 3 is a change to what
"offline-first" means here, and should not be reached for as a performance fix.

---

# 4. General optimistic concurrency on a mobile submit

**Not built, and deliberately not.** The server today refuses exactly one class of stale write.
This records what the general form would be, and the conditions under which it stops being
optional.

## What exists today

`wouldBlankUnseenAnswer` (`LogSheetService`) refuses a submitted entry that would **erase** a
stored answer when the device's echoed `(created_at, updated_at)` pair does not match the entry's.
Equality, not ordering: the device echoes back whatever the last bundle gave it, so a match means
"this device is up to date" and no two clocks are ever compared. See
[log-sheets.md](log-sheets.md#who-wins-when-two-people-have-touched-the-same-sheet).

That covers the destructive case — a blank arriving over a real reading. It does not cover a
**value** arriving over a newer value: if the device holds `6`, a supervisor changes the entry to
`8` in the browser, and the device then submits `6`, the server accepts it.

## Why that is acceptable now

Because after the `locallyEditedAt` fix, a device only submits a value it holds locally when
somebody actually typed that value on it. So the surviving case is a real edit-versus-edit
conflict between two people, which the system already resolves as **last-writer-wins per entry**,
knowingly and documented. The thing that used to make this dangerous was not the absence of a
version check — it was the client treating *received* values as its own work, which meant an
ordinary tablet resubmitted readings nobody had touched. That is fixed on the client, where it
belonged, and `serverCorrectionWins.test.ts` holds it there.

There is also a cost to getting this wrong in the other direction. A refusal that fires on a
legitimate submit is worse than a lost edit: the tablet is offline-first, a rejected batch is work
the operator has already walked away from, and the only recoverable outcome is one they cannot see
happening.

## What would make it urgent

- **Two people editing the same sheet at the same time becomes normal**, rather than the
  reopen-and-hand-back sequence it is today. The current rule assumes the sheet has one owner at
  a time.
- **A device is allowed to hold a sheet across a reassignment.** Today `shouldPreserveLocalFormData`
  makes the device give up its copy the moment the server assignee differs, which removes most of
  the window.
- **Sheets get long-lived drafts.** The wider the gap between a bundle fetch and its submit, the
  more likely the base has moved underneath it.

## What it would look like

The mechanism is already there and would only be generalised: the entry's `(created_at, updated_at)`
pair is the version, the device already echoes it, and `wouldBlankUnseenAnswer` already compares it
for equality. The change is to apply that comparison to **every** differing field rather than only
to a blanking one, and — the part that is actually the work — to decide what the device does with a
refusal.

Three things would have to be designed together, and none of them is server-side:

1. **The response.** `LogSheetSubmitResult` would need a rejection kind that means "your base is
   stale", distinct from the existing ones, carrying the server's current values.
2. **What the operator sees.** A silent refusal is the failure mode this whole area keeps
   producing. The device would have to show the conflict and let a person choose, which is a screen
   that does not exist.
3. **Whether a partial submit is allowed.** A batch is a sheet; refusing one entry of forty and
   accepting the rest is a different contract from today's all-or-nothing outcome per sheet.

Do **not** implement the comparison without those three. A server that starts refusing entries
into a client that has no way to report it is strictly worse than last-writer-wins: the work is
lost either way, and nobody is told.

---

# 5. A reading whose field no longer exists — **mostly closed**

**Two of the three options below are built.** What is left is narrower than what this section
originally described, and is written down so the remainder is not re-argued from scratch.

## What used to happen

A class's parameter list changes: one is added, renamed or dropped. Readings already stored
under the old key stay in `log_sheet_entries.form_data`.

`/reports/asset-parameters` iterates that stored `form_data`, so the value always appeared in
the table — but the label, the unit and the thresholds came from a live `field_definitions`
row, and a **hard-deleted** parameter has none. The row fell back to the raw key with no unit
and no colouring, vanished from the parameter dropdown, and could not be charted. The log sheet
meanwhile still rendered it properly from its own frozen snapshot, so the sheet and the report
disagreed about the same reading.

## What is built

- **Option 2, the soft delete — built.** `field_definitions.deleted` is now written, by
  `POST /asset-classes/{classId}/fields/{fieldId}/state`, and the reports resolve through
  `LogSheetFieldDefinitionsService.resolveForReporting`, which carries a disabled definition
  through marked instead of dropping it. Label, unit, severity and chart all come back. §23.
- **Option 3, marking a retired parameter — built.** The history row carries a «غیرفعال» badge
  and the dropdown entry is suffixed, so a series that stops partway reads as "switched off"
  rather than as missing data.
- **The hard delete is now refused** once anything names the key, so the "no row left to read a
  label from" case can no longer be created by the panel. It survives only for a parameter
  created, never answered, and removed again.
- **Renaming is a data migration** (V6, [AGENTS.md](../AGENTS.md) #157), not an edit — so the
  renamed-field case this section called "genuinely misleading" is handled by carrying the
  readings with the key rather than by labelling them afterwards.

## What is left — option 1, and it is now small

**Label from the sheet's own snapshot.** Each reading row knows which log sheet it came from,
and that sheet froze the definition as it was. Resolving the label and unit from
`field_definitions_snapshot` — falling back to the live definition, then to the raw key — is
still the only thing that reports a *historical* label rather than today's. The chart's
threshold lines already do this for the bands.

What it would buy, now that the two cheap options are in:

- A parameter whose **label** (not key) was re-typed — «دما» to «دمای ورودی» — shows the new
  label against an old reading. Today's report is not wrong about the value, only about what it
  was called at the time.
- A parameter whose **band** was re-tuned: the chart steps its warning and danger lines at the
  first reading of the new freeze (§ reports.md §7). A reading whose sheet froze nothing — the
  sheets raised before the snapshot existed — draws with no threshold line. The stored
  `max_severity` still answers whether that reading was a breach when it was taken.

The cost is a join from each reading to its sheet's snapshot, per page. Not free, and not
obviously worth it until somebody is actually re-labelling parameters.

## What would make it urgent

- Parameter **labels** start being edited routinely rather than set up once.
- Somebody exports the parameter report for an audit and a column header does not match the log
  sheet the auditor is holding.

---

# 6. An operator removed from a unit while offline — **built**

**Resolved.** One action from the operator's point of view — "deliver the work I did" — used to be
judged by two different rules, and the deferred question was which rule should win. Option 1 was
recorded here as preferred: make everything follow the submit rule. That is what shipped.

`LogSheetAccessService.canView` now reads *unit scope **or** being that row's current assignee*, so
the readings, the attachments, the NFC fault reports, the bundle refresh and the sheet's own page
in the panel all behave the same way. The scope of the problem turned out to be wider than this
entry recorded: the bundle and entry endpoints and the panel's detail page were affected too, not
only attachments.

See [security.md §1](security.md#1-the-three-layers) for the rule and its three bounds, and
[log-sheets.md §3](log-sheets.md) for the before/after table. Regression:
`AttachmentApiIntegrationTest` § *The assignee's own work, after they leave the unit*.

The visibility half of option 3 was not built and is not needed: there is no longer a mismatch to
surface.

---

# 7. Field-level merging of two people's edits to one asset

**Unchanged by progress sync, and worth restating now that it is easier to hit.**

Merging is per **entry**, never per field. Two people editing different fields of the same asset is
last-writer-wins, knowingly — field-level merging would settle that case too, and is a much larger
change for a much rarer conflict.

## What changed around it

Progress sync makes the *rare* case slightly less rare, and the *destructive* case less likely:

- A round now reports its readings as they are taken, so a supervisor correcting an asset in the
  browser and the operator still holding the sheet are working from the same values far more of
  the time. The device clears its `locallyEditedAt` marker when the server accepts a report, so
  the supervisor's later correction wins the next merge instead of being overwritten at submit —
  which it would have been before.
- What is genuinely lost when last-writer-wins fires is now **recoverable**: the replaced value is
  in `log_sheet_entry_revisions` and rendered on the sheet's page. It is not a merge, but it is no
  longer a silent loss.

## What would make it urgent

- Two people routinely filling different fields of the same asset within one round.
- A complaint that a value "changed back", where the revision panel shows the two writes
  interleaving rather than one person simply being later.

---

# 8. The web fill dialog — one thing left open (and three done)

*Raised by a review of the per-asset fill dialog. **What is left is deferred deliberately, with
the facts.** Three of the five findings are built: §8a, §8b — a save that reported success having
written nothing — and §8d. A fifth finding, attachments using visibility as a write rule, was a
live security hole and is **fixed**; see
[security.md](security.md#seeing-a-log-sheet-and-changing-it-are-two-different-permissions).*

## 8a. An attachment and its `form_data` reference can disagree — **built**

**Resolved**, in steps (1) and (2) of the order recorded here: the web fill page's attachment
endpoints now write the reference in the same transaction as the file, and the dialog's «انصراف»
is «بستن» with a line saying files save immediately. **The mobile API deliberately keeps the old
behaviour** — applying the same reconciliation there removes every row `enforceCount` could
reclaim and turns a tablet's replacement capture into a 409. Both directions are closed at the source — an abandoned upload is
named by the reading, and a deletion removes the reference as it removes the file — so the orphan
row this entry described is no longer produced. See
[log-sheets.md §3](log-sheets.md#a-file-and-the-reading-that-names-it-are-written-together) for the
rule and what it deliberately does not touch, and AGENTS.md gotcha #123.

**Step (3) was investigated and deliberately not built, and the reason is worth keeping.** The
proposal was to refuse completion when a referenced attachment does not exist. It would refuse
sheets that are perfectly normal: a tablet pushes the sheet **first** and uploads its attachments
afterwards — the upload queue is gated on the sheet having a server id — so a reading naming ids
the server has no rows for is an ordinary intermediate state, not corruption. The same fact is why
the reconciliation adopts and never drops. `enforceCount` already reasons from it, in the comment
beginning *"A reference with no row is ambiguous"*.

What could safely be checked is narrower — an id that exists and belongs to a **different** sheet,
which is never legitimate — and it is not built either: after (2) the only route to one is a
hand-made request, and the download endpoint already refuses it via
`requireAttachmentBelongsToSheet`.

**Step (4) is still open**, and much less urgent than it was. Orphans stop being created, so what
remains is a finite backlog from before this change. Two facts for whoever picks it up: re-uploading
a file whose reference went missing repairs it (the idempotent branch reconciles too), and any
report must skip rows protected by `log_sheet_entry_revisions` or a void submission — see
`protectedAttachmentIds`. **Start it as a report, not a job:** deleting evidence automatically is
the wrong default, and nobody has yet seen the numbers.

## 8b. Clearing every multiselect on an asset whose fields are all multiselects — **built**

**Resolved**, in the shape recorded here: each dialog posts `fd_present_<entryId>=1` and
`parseEntryValues` reads it as "this entry was submitted", seeding an empty map. "Everything
cleared" is now a state the server is told about rather than one it has to infer from an absence
that already meant something else.

The third state turned out to be the part worth writing down, and it is not in the original entry:
**no marker still means "not submitted"**, and that is load-bearing rather than legacy — a dialog
names one asset out of possibly hundreds, so reading a missing marker as "cleared" would blank
every other asset on the sheet.

Because the marker is read in the shared parser, `/draft` and `/complete` honour it identically.
See [log-sheets.md §3](log-sheets.md#every-dialog-says-which-asset-it-is-submitting) for the rule
and its three states, and AGENTS.md gotcha #122 for how the defect concealed itself. Regression:
`WebFillClearedFieldsIntegrationTest` — twelve cases, five of which fail if the marker handling is
removed.

## 8c. Each dialog save reads the whole sheet three times — **built 2026-12-17**

**Built.** The ownership check is `LogSheetEntryRepository.findByIdAndLogSheetId`, the write reads
only the entries the request names (`LogSheetService.entriesNamedIn` →
`findByLogSheetIdAndIdInOrderByIdAsc`), and the re-rendered card asks
`AttachmentService.findForEntry` for that one asset's files. One asset's save on a 40-asset round
now reads the same rows as on a 2-asset round — 10 against 124 with the old code
(`WebFillEntryDialogIntegrationTest.oneAssetsSaveCostsTheSameOnATwoAssetRoundAndAFortyAssetRound`,
[performance.md](performance.md)). No behaviour changed. The account below is what it was.

One `POST /log-sheets/{id}/entries/{entryId}/draft` calls `findByLogSheetId` **twice** — the
ownership check and the loop inside `applyWebEntryValues` — and `findForLogSheet` once, which
loads every attachment on the sheet to render one card. (It was three: the re-render asked for
the whole sheet's definitions a third time. That read is gone — the re-render needs one entry's
schema and now asks `resolveForEntry(sheet, saved)` for it.)

Filling a sheet asset by asset is therefore *n* saves each touching *3n* entry rows. At the 300
ceiling (§ `LogSheetSizeLimits`) that is the shape of an O(n²) walk. Nothing is wrong at 47.

**Fix shape.** A `findByIdAndLogSheetId(entryId, sheetId)` for the ownership check, a service
method that loads only the entry being written, and attachment/definition lookups scoped to that
one asset and class. No behaviour changes — only the reach of the queries.

## 8d. Prose that still describes the old form — **done**

The web fill page stopped posting every entry in one submission, and several places still say it
does. Most are comments, but **two are load-bearing**: `LogSheetSizeLimits` and the matching block
in `application.properties` justify the 300-asset ceiling, and the *first* reason both give is

> the web fill page … renders every entry in ONE form and resubmits all of them on every save:
> past Tomcat's `max-parameter-count` the extra parameters are dropped SILENTLY

That failure mode no longer exists — a dialog posts one asset's fields, and the parameter count no
longer grows with the sheet. The other two reasons (a tablet rewriting its whole entries array,
and a round being one operator's claim) still hold. Left as it is, the document **argues for the
ceiling from a constraint that was removed**, which is exactly the way somebody talks themselves
into raising it.

**Corrected**, in `LogSheetSizeLimits`, `application.properties`, `LogSheetService`,
`docs/log-sheets.md` (both places), `README.md`, and the two test comments in
`LogSheetEntryRevisionIntegrationTest` and `ReopenedSheetSupervisorEntriesIntegrationTest`.

The removed reason is **recorded rather than deleted** everywhere it appeared. Deleting it would
leave the 300 looking like a number somebody picked; saying which of its three reasons has gone is
what lets the next person judge whether the remaining two still carry it. Nothing was configured
for `max-parameter-count` in the first place — the comments referred to Tomcat's default — so the
values are unchanged.

`docs/schema.md:18` was deliberately left alone: it describes what V3 repaired historically, and
that account is still accurate.

---

# 9. The last recorded value, while the reading is being taken

*Requested: "when somebody fills a parameter, let them see what that asset last read."*

## What exists today

| Fact | Where |
|---|---|
| Readings live in `log_sheet_entries.form_data`, keyed by field key, one row per (sheet, asset) | [schema.md](schema.md) |
| `idx_log_sheet_entries_asset_read` is **`(asset_id) WHERE max_severity IS NOT NULL`** — a partial index on exactly "entries of this asset that carry a reading" | V1 |
| A sheet is raised with one entry per asset whether or not anybody reaches it, so unfilled rows are the majority — 128 of 133 on the first live dataset | that index's own comment |
| `/reports/asset-parameters` already walks one asset's stored `form_data` over time | [reports.md](reports.md) |
| Nothing shows a previous reading **while filling**, on either surface | — |

**The index this needs already exists.** No table and no column: the value is derived.

## The question that decides the design

**The last *entry*, or the last value of *each parameter*?**

An operator who filled three parameters of seven leaves the other four empty. "Last entry" then
shows four blanks for parameters that had values a month ago; "last value per parameter" is what
somebody actually wants, and costs a `jsonb_each` expansion and a `DISTINCT ON (asset_id, key)`
rather than a `DISTINCT ON (asset_id)`.

Start with the last entry. Most rounds are filled completely, it is one indexed query, and the
expansion is a later change to the same query with no schema consequence.

Four smaller decisions, all of which change the answer:

- **Which sheets count.** Completed only (`SUBMITTED`/`APPROVED`) — a draft on somebody else's
  tablet is not a recorded reading.
- **Not the current sheet.** It is the one being filled.
- **Voided submissions are already out**, for free: they live in `log_sheet_void_submissions`,
  not in `log_sheet_entries`.
- **"Last" by the sheet's completion time, with the id as tie-break.** One round closes many
  assets in the same millisecond; the house rule everywhere else in this codebase.

## The two surfaces are not the same problem

**The web fill page is easy.** One batch query for the sheet's assets at render, a
`Map<assetId, ...>` on the model, rendered beside each input — the batch-map shape
[performance.md](performance.md) §3 used for the units page. One query for the sheet, never one
per asset.

**The PWA is the whole cost.** It must work offline, so the value has to be in the bundle — and
the bundle is rebuilt on **every sync tick** (§3 above), which is already this system's known
scaling ceiling. A thirteenth query per sheet, multiplied by tablets and divided by the sync
interval, is exactly the arithmetic that section warns about.

What makes it affordable: **a previous reading is immutable relative to the round being filled.**
It cannot change while the operator works. So it belongs to the sheet when the sheet is first
pulled — sent once, stored in Dexie beside the sheet, and *not* recomputed per tick. Build §3's
option 1 (conditional GET) first and this rides along nearly free; build this first and it makes
§3's problem worse.

## The risk that is not technical

**Showing the last value makes people copy it.** An operator at a pump who sees «۲۴» is being
invited to write 24. This system has a data-quality report whose numbers this feature would move,
so the decision belongs to whoever owns that number, not to whoever writes the query.

Three shapes, cheapest first: show it **collapsed** behind a control, so reading it is a
deliberate act; show it, and flag for the supervisor when a new value is *exactly* equal to the
previous one; show a trend rather than the figure. The first is where to start.

Whatever is shown, **show its date with it**. A number with no date is read as "yesterday" when it
may be three months old.

## Related trap

If the class's field list changed, the previous value's key may not exist on the current sheet —
§5 above. Match on the key and show nothing when it is absent. Guessing is worse than silence.

## What would make it urgent

- Operators asking for it repeatedly, which is how it arrived.
- A parameter whose *change* matters more than its level: a bearing temperature creeping up over
  four rounds is invisible one reading at a time.

---

<a id="void-one-asset"></a>
# 10. Voiding one asset's row on a log sheet

> **Built as [§83](#reading-decisions)** (V87, 2026-12-31): the rejected reading leaves the row and can be put back,
> instead of the three columns proposed below. This section stays for the list of readers and the question it asks.

*Requested: "there should be a way to void one row of data — one asset — on a log sheet."*

## What happens today

There is no way to say **"this reading is not valid"**. There is only a way to say "this reading
is replaced by that one":

| Fact | Where |
|---|---|
| A supervisor reopens a sheet and corrects a reading; the replaced value is kept in `log_sheet_entry_revisions` and shown under «مقادیر پیشین» | [log-sheets.md](log-sheets.md) §3 |
| `recordSupersededValue` writes a revision **only when a value actually changed** | `LogSheetEntryRevisionService` |
| `log_sheet_void_submissions` voids a **whole submission the server refused** — a payload that never applied. It is not a per-row mechanism | [log-sheets.md](log-sheets.md) §6 |
| An entry carries no state of its own beyond its values: no `deleted`, no `voided_at` | [schema.md](schema.md) |
| `AttachmentService.delete` refuses on `APPROVED`, and `unapprove` is the documented way out | [log-sheets.md](log-sheets.md) §2 |

So the only way to neutralise a wrong reading is to **invent a replacement value**, which records
something nobody measured, or to leave it standing.

## The question that decides the design

**Is the reading invalid, or should the asset not have been on the round at all?**

- *The reading is wrong* — the asset stays on the sheet, its value is marked void, and ideally it
  becomes fillable again. The round is still incomplete until somebody re-reads it.
- *The asset should not be here* — decommissioned, inaccessible, scoped in by mistake. The row
  should stop counting as a **missed** asset, because nobody was ever going to read it.

These want opposite answers from every report: the first is "still outstanding", the second is
"not applicable". Building one and then discovering the request meant the other is the expensive
mistake here.

## Where the state would live

Three columns on `log_sheet_entries` — `voided_at`, `voided_by_user_id`, `void_reason` — rather
than a side table. Every read of an entry has to ask "is this void", and a join for a flag that
qualifies every row is the wrong trade. One migration, no new table.

**`form_data` is not cleared.** Void means marked, not erased — the same rule the rest of this
system follows, and the reason `log_sheet_void_submissions` keeps a whole refused payload. The
value stays, struck through, with who voided it and why.

## The part that will bite: `max_severity` is load-bearing

The obvious implementation is to null `max_severity` so the row stops counting. **Do not.** That
column is the *has-a-reading* test, and far more reads it than the reports:

| Reader | What it does with it |
|---|---|
| `countProgressBySheetId` | the numerator of every round's progress, on the list and the sheet page |
| `countBreachesBySeverity` | `IN ('WARNING','DANGER')` — the dashboard's breach cards |
| the data-quality and silent-asset reports | "was this asset actually read" |
| `IntegrationLogSheetDetail` | `maxSeverity` on the third-party API's payload |
| `idx_log_sheet_entries_asset_read`, `idx_log_sheet_entries_filled`, `idx_log_sheet_entries_breaches` | **three partial indexes** whose predicate is `max_severity IS NOT NULL` |
| `EntrySeverityBackfillRunner` | selects rows to evaluate by `max_severity IS NULL` |

Nulling it to mean "void" would silently redefine "has a reading" for all of them, hand three
indexes a different population, and let the backfill runner pick the row up on the next boot and
undo it.

**So: filter on the void flag, never overload the severity.** Every reader in that table has to
learn the new predicate — and enumerating them is most of the work in this feature, not the
endpoint.

## The rest of the blast radius

- **The mobile contract.** `LogSheetEntryDto` carries no void flag, so a tablet holding the sheet
  keeps its own copy and resubmits it, resurrecting the row. The flag has to reach the device and
  the merge has to honour it — which touches `wouldBlankUnseenAnswer` and the PWA's
  `applyLogSheetBundle`.
- **Attachments.** Files a voided reading references are evidence and must survive. The
  `protectedAttachmentIds` machinery already shields revision- and void-submission-referenced
  rows; voided entries need adding to it, or the next sweep reclaims the photograph of the fault
  that caused the void.
- **Lifecycle.** Follow the attachment rule: allowed while the sheet is open or delivered, refused
  on `APPROVED`, with `unapprove` as the way out. Otherwise a sign-off can be emptied of its
  content after the fact — the exact defect fixed in the attachment path.
- **Permission.** Its own endpoint permission, and a capability if a supervisor may void on any
  unit. `POST:/asset-status-requests/{id}/decide` is the nearest model.
- **Re-filling.** If void means "still outstanding" there must be a route back to filling it, and
  the void has to survive that — or the operator's next save silently un-voids it.

## What would make it urgent

- An audit finding a completed round whose numbers include a reading everybody knew was wrong.
- Assets that are routinely unreachable — scaffolding, a locked room — inflating the missed-asset
  report every round. That is the *second* reading of the question above, and it is the cheaper
  one to answer.

---

# 11. Telling another system that a round breached a band

> **V21 changed one decision below, deliberately:** the webhook address is no longer
> configuration. Receivers are registered in the panel — several, each with its own key, signing
> secret, events and choice of alarm rules — and the SSRF guard that «configuration, never data»
> provided is now `AlarmWebhookTargetPolicy` plus an optional host allow-list in configuration
> ([alarms.md](alarms.md) §7, [security.md](security.md)).
>
> **Built, as alarms — `V17`, `V18`; the reference is [alarms.md](alarms.md).** Every decision
> below was taken as written: the trigger is **completion** (and void / restore), never progress
> or approval; nothing is called from inside the triggering transaction (a durable queue between
> the round and its alarms, an outbox between the alarm and the POST); at-least-once delivery
> with `X-Event-Id`; backoff and a give-up; one bad row never wedges a queue; `FOR UPDATE SKIP
> LOCKED`; the URL is configuration and the body says whom it names. Two things changed from the
> sketch: the request is **`X-API-Key`** (what the receiver asked for) rather than an HMAC
> signature, and the webhook fires on an **alarm** — a rationalised, deduplicated condition —
> rather than on every breaching reading, so the receiver gets one message per condition. The
> section stays for its reasoning. The «What exists today» table describes the state before V17:
> its last row (no outbound HTTP anywhere) is no longer true.

*Requested: "when a value is recorded, the sheet is approved, and the value is in the warning or
danger band, call a webhook or invoke a service."*

## What exists today

| Fact | Where |
|---|---|
| Severity is already computed and stored per entry — `max_severity` is `OK`/`WARNING`/`DANGER`, written on every save | `EntrySeverityEvaluator` |
| Approval is a discrete, recorded act with its own permission and an **undo** | `LogSheetAssignmentService.approve` / `.unapprove`, `POST:/log-sheets/{id}/approve` |
| `AssetStatusRequestService.raiseFromCompletedSheet` already derives work from a finished sheet — the nearest precedent for "when a sheet reaches a state, act on it" | `LogSheetService.completeFromWeb` |
| **Severity reaches the server mid-round, not only at submit.** `saveProgressBatch` and `submitBatch` share `mergeMobileEntryUpdates`, which calls `EntrySeverityEvaluator.apply` — so a breach is stored as soon as a tablet with a link pushes progress | `LogSheetService:435` |
| **The operator is already warned, locally and instantly.** The PWA evaluates severity client-side while the value is being entered, offline included | `evaluateFieldSeverity`, AGENTS.md #156 |
| A third party can already **pull**: `GET /integration/v1/log-sheets?from&to&statuses=APPROVED`, backed by `idx_log_sheets_status_finalized_at`, and the detail carries `maxSeverity` per entry | [log-sheets.md](log-sheets.md) §7 |
| `auditExecutor` exists for fire-and-forget writes, with `CallerRunsPolicy` deliberately chosen so a full queue slows the producer instead of dropping work | `AsyncConfig` |
| **The server makes no outbound HTTP call anywhere.** No `RestTemplate`, no `WebClient`, no `HttpClient` in `src/main`, and no HTTP-client dependency in `pom.xml`. Re-checked 2026-10-28 | — |

That last row is the one to think about first. This system is built to run on an isolated plant
LAN — nginx forwards `/api/`, `/integration/**` is not even proxied ([§2](#2-request-rate-limiting))
— and a webhook is the first thing that would make the server *depend on reaching something else*.

## First: offline is a floor on how fast this can ever be

A reading is taken in the field, often with no link. **No webhook can be faster than the moment
the tablet reaches the network** — until then the value exists only on the device and the server
cannot know it. Any promise of "immediate" alerting is a promise this architecture cannot keep,
and saying so before building is cheaper than discovering it afterwards.

**And the instant alert may already exist.** The PWA colours a value against its band *while the
operator is typing it*, offline included. If the need is "somebody must know at once", the person
standing in front of the machine already does — before any server is involved. Establish whether
the real requirement is *that person* acting, or *another system* learning; only the second one
needs any of what follows.

## The trigger: three points, and the earlier one alarms on typos

The request says "when a value is recorded **and** the sheet is approved". Those are different
moments, usually days apart, and hooking the value write would mean storing "this is pending
approval" and re-checking it later. That part of the framing is simply wrong: pick **one** state
transition and scan the entries already stored there, which all carry `max_severity`. No pending
state, one place.

There are three such transitions, and they trade timeliness against truth:

| Trigger | The server knows | What it costs |
|---|---|---|
| **progress** (`POST /api/log-sheets/progress`) | mid-round, as soon as the device has a link | the value is a **draft**. The operator may correct it a minute later, so this alarms on mis-keyed digits |
| **submit** (`submitBatch` / `completeFromWeb`) | when the round is delivered | the earliest point the reading is *claimed* to be true. Not yet reviewed |
| **approve** | after a supervisor signs off | the only "this is true" moment — but hours or days later, which defeats pushing at all |

So the choice follows from *why*, not from taste:

- **Operational alerting** — somebody must act — then **submit**, accepting that it is unreviewed.
  Approval is too late to be worth a push.
- **Feeding another system of record** (a CMMS, a dashboard) — then **approve**, and at that
  latency the polling option below is almost certainly enough on its own.

Two consequences hold whichever is chosen:

- **`unapprove` then `approve` again would fire twice**, and a resubmit would too. The event needs
  a stable identity — (sheet, asset, field, transition instant) or a generated id — and the
  receiver must be told that redelivery is possible.
- **A correction after the fact** (reopen → edit → re-submit or re-approve) changes the values.
  Decide whether that is a new event, an amendment, or nothing.

## Consider not building it

The consumer can already poll `GET /integration/v1/log-sheets?statuses=APPROVED&from=…&to=…` and
read `maxSeverity` from the detail. That answers the stated need with **no new infrastructure, no
outbound network from the plant, and no delivery problem to solve** — the consumer's cursor is its
own business, and a consumer that is down simply catches up.

**This covers the submit trigger as well**, not only approval: the endpoint accepts
`statuses=SUBMITTED,APPROVED`, which is exactly `LogSheetStatus.COMPLETED_STATUSES`. So the
faster of the two useful triggers is pollable today with one changed query parameter.

What polling costs is latency, bounded by the poll interval. If "within a few minutes" is
acceptable — and for a round approved hours after the reading was taken, it usually is — this is
the whole feature, and it is already built.

**Push is worth building when the latency genuinely matters** (an alarm system, a control room
display) or when the consumer cannot poll. Establish which of those it is before writing any of
what follows.

## If push is needed: never call out from the triggering transaction

The one implementation to rule out first. Calling the webhook inline means:

- a slow endpoint makes a supervisor's approval slow — or, on the submit trigger, makes an
  operator's round fail to deliver, which is far worse;
- a failed call has to either fail the transaction — a plant's sign-off, or a tablet's delivery
  of a finished round, must not depend on somebody else's server being up — or be swallowed,
  which is a notification silently lost;
- and a call made before the transaction commits announces something that may then roll back.

**The shape that works is an outbox.** In the same transaction that fires the event, insert rows
into a `webhook_outbox` table: the event, its stable id, its payload, `attempts`,
`next_attempt_at`, `delivered_at`, `last_error`. Nothing leaves the process. A scheduler drains
it — the codebase already runs several ([jobs.md](jobs.md)) — and the round is committed and
complete regardless of whether anything is listening.

Four properties the drain must have, and the third is one this codebase has already paid for:

1. **At-least-once, and say so.** A crash between "sent" and "marked delivered" means a resend.
   The receiver dedupes on the event id; this must be in whatever document the integrator gets.
2. **Backoff, and a give-up.** `attempts` and `next_attempt_at`, with a ceiling after which the
   row is left as failed and visible, not retried forever.
3. **One bad row must not wedge the queue.** Skip it and carry on. The tablet's attachment delete
   queue learned exactly this: a row the server had never heard of stopped the whole pass, and
   every deletion behind it, on every future pass.
4. **Claim rows with a conditional `UPDATE` / `FOR UPDATE SKIP LOCKED`.** It costs nothing now and
   is what makes the drain safe under N replicas without a second pass later — the same shape §19d
   records as already safe for expiry and the import watchdog.

## Security, which is most of the remaining work

- **The URL is configuration, not data.** An admin-editable outbound URL is a way to point the
  server at an internal address and read the response, and a way to send plant readings somewhere
  new without touching the code. Put it in `application.properties` beside the other `app.*`
  settings, not in the Settings page.
- **Sign the body.** HMAC-SHA256 with a shared secret in a header, so the receiver can tell a real
  event from anything else that can reach its endpoint. The receiving side is usually the weakest
  part of a webhook.
- **The secret must not reach the logs.** `LogSanitizer` masks field names containing
  password/token/secret/credential — name it so it is covered, and check.
- **Timeouts are mandatory**, connect and read. Without them a hung receiver holds a scheduler
  thread indefinitely.
- **Decide what is in the payload.** Sheet, asset code, parameter, value, unit, band, threshold and
  time are what make it actionable. The **operator's name** is personal data crossing a boundary —
  a decision, not a default.

## What would make it urgent

- A band whose breach needs acting on within minutes rather than by the next shift.
- A consumer that genuinely cannot poll — a system that only accepts pushes.
- Somebody discovering that a `DANGER` reading sat in an approved round for a week because the
  only thing that reads them is a report nobody opened.

---

# 12. S3-compatible object storage for attachments

The [implementation and migration plan](#attachment-store-delivery) updates the adapter contract for streamed downloads and defines cutover and rollback.

*Raised in conversation, not by a defect: attachments currently work correctly. The question was
whether an S3-compatible store (MinIO, on the plant's own network — not AWS) is a better place
for them than the local filesystem. It is a real trade, not a clear win either way, and the
answer depends on a scale and a durability requirement neither of which is established yet.*

## What exists today

| Fact | Where |
|---|---|
| Attachment bytes live under `app.attachments.storage-dir`, date-sharded (`2026/08/06/<uuid>.jpg`) so no directory ever holds more than roughly a day's uploads | `AttachmentStorageService` |
| Every access goes through **one class**. Its *storage* surface is seven methods — `store`, `read`, `exists`, `delete`, `forEachStoredFile`, `pruneEmptyDirectories`, `getRoot` | `AttachmentStorageService` |
| **The same class also holds five `static` *content* helpers** — `sha256Hex`, `detectMimeType`, `resolveWebmType`, `matchesKind`, `readAtMost`. They are about bytes, not about where bytes live, and an object-store implementation has no use for any of them | `AttachmentStorageService` |
| Only **two callers** touch it: `AttachmentService` (upload/download/delete) and `AttachmentSweepService` (the orphan sweep) | — |
| `getRoot()` — the one method that leaks a filesystem `Path` — is called **only from tests** | `AttachmentSweepIntegrationTest` |
| The row is the source of truth; `sha256`, `size_bytes` and `storage_key` (`UNIQUE`) are already columns, computed and stored on every upload | V1 migration, `AttachmentService.upload` |
| Nothing verifies the checksum again after the fact — it is written once and never re-read | — |
| Writes are already atomic (temp file + `Files.move`) and reads never trust a client-declared MIME type — both properties an object store gives natively | `AttachmentStorageService.store`, `.detectMimeType` |
| **The server makes no outbound HTTP call anywhere** — no `RestTemplate`, `WebClient`, or `HttpClient` in `src/main`, confirmed already in [§11](#11-telling-another-system-that-a-round-breached-a-band) | — |
| `UiAssetsStayLocalTest` fails the build on any `https://` reference in a template, stylesheet or script | — |
| Photos are never deleted by age; the orphan sweep removes *files with no row*, not old files — see [README § Disk for attachments](../README.md#disk-for-attachments--the-one-number-to-plan) | — |
| The application is single-node today: `SessionRegistryImpl` and `LoginAttemptService` are in-memory, and all five `@Scheduled` jobs run with no distributed lock | `WebSecurityConfig`, `LoginAttemptService`, `AttachmentSweepService` + 4 others |
| `attachments.log_sheet_id` is `ON DELETE CASCADE`, but **nothing in the codebase deletes a log sheet row** — the cascade is unarmed, not inert by design | V1 migration |
| Testcontainers is already the pattern for an infrastructure dependency in tests — `AbstractPostgresIntegrationTest` runs a real `postgres:16-alpine` per test class | — |
| No S3/AWS/MinIO client is on the classpath today | `pom.xml` |

## Two different proposals hide under one name

**S3 as the AWS service** is not on the table and is not what this section is about. The plant
network is isolated by design, and `UiAssetsStayLocalTest` exists specifically to keep it that
way; sending attachment bytes to a public cloud would be a different project.

**S3-compatible storage on the plant's own network** — MinIO or Ceph, reachable only from inside
the LAN nginx already serves — is the real proposal, and the rest of this section is about that.

## The case for it

**Object Lock (WORM) is the strongest reason, and it is qualitatively different from the rest.**
Everything else below is an operational trade this project can absorb either way; Object Lock is
a property a filesystem cannot give at all. It turns "attachments are never deleted" from a rule
people and code have to keep honouring into a constraint the storage layer enforces regardless —
closing the one gap the orphan sweep has today: nothing stops it from removing a file that is
genuinely still needed if the row that referenced it went missing for a reason other than
deletion (a restore to an earlier backup is the concrete case — rows go back in time, files do
not, and the sweep cannot tell that apart from a row that was legitimately removed). If retention
is a compliance question — how long an inspection photo must survive, provably unaltered — this
is the argument that matters and the others are secondary to it.

**Erasure coding and bit-rot healing** answer a real gap: `sha256` is written once and never
re-checked, so silent corruption over a period measured in years is currently undetectable until
somebody opens the file. This is buildable without object storage (a periodic re-hash job over
existing rows), but MinIO does it as a property of the store rather than a job someone has to
remember to write and keep running.

**A path to more than one node**, if that is ever wanted. Today it is not, and moving attachments
to a shared store removes one blocker of several rather than the constraint itself — **§19 is the
complete inventory**, and it is longer than this paragraph used to claim: the import subsystem is
actively destructive under N pods, two more directories live on local disk besides attachments,
six places hold per-JVM state, and of the scheduled jobs only three were ever the problem (log
sheet generation has been safe since 2026-10-17). Read §19 before costing any of this.

## The case against it, at the current scale

**The other blockers do not move.** Buying multi-node readiness by migrating storage alone is a
partial purchase — the session store and job locking would still need solving before a second
node could safely exist.

**A new service that can be down while the application is up.** Today the file store and the
application share a lifetime. MinIO is a second process an unattended plant server now depends
on, with no dedicated operations team to run it.

**The actual problem is retention, and it is orthogonal to where the bytes live.** Nothing here —
filesystem or object store — currently deletes an attachment by age; that is a policy nobody has
written yet, on either substrate. See [README § Disk for attachments](../README.md#disk-for-attachments--the-one-number-to-plan)
for the current growth curve. If the requirement is genuinely "never delete, may be recalled
later," retention stops being a knob to add and starts arguing for exactly the Object Lock case
above — the two are connected, not independent choices.

**Backup does not get simpler by default.** The efficient path today — `rsync --link-dest`
against a filesystem whose files are immutable once written and whose shards are date-ordered —
has no automatic equivalent for MinIO; its own backup is a copy of comparable size unless
something equivalent (`mc mirror`, incremental snapshotting) is set up deliberately.

## What migrating would actually touch

**Small, precisely because of the encapsulation already in place.** Two callers, a six-method
interface, and the one method that exposes a filesystem `Path` is used only by tests. Swapping the
implementation behind `AttachmentStorageService` is on the order of the six methods, not a
project-wide change — and several things get *simpler* on an object store: no temp-file-then-move
(`PUT` is atomic on its own), no `resolveWithinRoot` path-traversal guard (a key prefix check
replaces it), no `pruneEmptyDirectories` (there are no directories).

**The risk is not in the code change.** It is in:

- **Migrating existing bytes** while the system stays live — `size_bytes` and `UNIQUE(storage_key)`
  make a completeness check scriptable (every row's key exists in the target with the recorded
  length), but it still has to run against however many files have accumulated by the time this is
  attempted, and be re-run after cutover to catch anything written during the copy.
- **The cutover window** — an upload arriving mid-migration must not be silently lost. The
  standard shape is dual-write (write to both stores for a period, read from the old one, switch
  reads, then retire the old one after a grace period), not a single flag flip.
- **New operational surface** — credentials, TLS, MinIO's own backup, patching, monitoring — for a
  site with no dedicated infrastructure team, this is a standing cost, not a one-time migration
  task.
- **Test infrastructure** — `AttachmentSweepIntegrationTest` and `AttachmentApiIntegrationTest`
  exercise real files via `getRoot()` and would move to a MinIO Testcontainer; the pattern already
  exists for PostgreSQL in `AbstractPostgresIntegrationTest`, so this is following a precedent
  rather than establishing one.

## What would justify doing this

Not a size threshold by itself — the filesystem layout does not degrade with more files, and
neither the shard scheme nor the sweep query slows down mechanically as the count grows within any
plausible range for this deployment. The triggers are qualitative:

1. **A retention requirement that has to be *provable*, not merely practiced** — an auditor or a
   regulator asking not "do you keep these" but "can the storage itself guarantee nothing was
   altered or removed." This is the Object Lock case, and on its own it can justify the migration.
2. **A second application node is actually being built**, after the session-store and job-locking
   blockers are addressed — at that point shared storage stops being optional.
3. **A volume or durability requirement the current single-disk layout cannot satisfy** — RAID or
   ZFS on the existing filesystem answers most of this more cheaply; object storage becomes the
   better answer once the requirement crosses into erasure coding across multiple machines.

Absent one of these, the lower-risk work is the retention policy itself (see [README § Disk for
attachments](../README.md#disk-for-attachments--the-one-number-to-plan)) and a periodic
`sha256` re-verification job — both buildable on the current filesystem, both needed regardless of
which storage this project ends up on.

---

## The plan, if the answer is yes

Written down so the sequence is not re-derived under pressure. **Step 1 is worth doing whether
or not the rest ever happens**; steps 2–5 are gated on one of the three triggers above.

### 1. Split the class — no new dependency, no behaviour change

`AttachmentStorageService` is two things in one file today (see the first table): *content*
helpers that happen to be static, and *storage*. Extract an interface — `AttachmentStore` —
from the storage half only. The content helpers stay exactly where they are; an S3
implementation must not inherit a MIME sniffer.

Two methods need a decision rather than a move:

- **`getRoot()`** leaks a filesystem `Path` and is called **only from tests**. It does not go on
  the interface. The tests that use it (`AttachmentSweepIntegrationTest`,
  `AttachmentApiIntegrationTest`) are rewritten against `forEachStoredFile` here, which is also
  what makes step 5 cheap later.
- **`pruneEmptyDirectories()`** is meaningless on an object store — there are no directories.
  Keep it off the interface and let the sweep ask for an optional housekeeping hook, rather than
  putting a method on every implementation that one of them must answer "nothing to do".

This is a pure refactor: same tests, unchanged, still green. It is also the step that makes the
whole decision **reversible**, which is why it is worth taking on its own merits.

### 2. The S3 implementation

- **Dependency:** AWS SDK v2 (`software.amazon.awssdk:s3`) with `url-connection-client` rather
  than the Netty client — smaller, and this is a low-concurrency path. **This is the first
  outbound HTTP in the codebase**; [§11](#11-telling-another-system-that-a-round-breached-a-band)
  is the section about what that means, and its rule applies verbatim: **connect and read
  timeouts are mandatory**, or a hung store holds a request thread indefinitely.
- **The key is the existing `storage_key`.** Keep the date-sharded prefix
  (`2026/08/06/<uuid>.jpg`) even though an object store does not need it: it costs nothing and
  it keeps the two stores **key-compatible**, which is the whole reason dual-write and
  verification below are simple.
- **What gets simpler:** no temp-file-then-`Files.move` (a `PUT` is atomic on its own), no
  `resolveWithinRoot` path-traversal guard (a prefix check replaces it), no empty directories to
  prune.
- **Leave `read()` returning `byte[]`.** A stream is the natural S3 shape, but the existing size
  caps make the array fine and changing the signature pulls in callers that otherwise never have
  to know this happened.

### 3. Dual-write — the only safe cutover

One property, `app.attachments.store = filesystem | dual | s3`, and five phases:

| Phase | Writes | Reads | What happens here |
|---|---|---|---|
| 1 | filesystem | filesystem | today |
| 2 | **both** | filesystem | new uploads start landing in both stores |
| 3 | both | filesystem | **backfill** the historical objects |
| 4 | both | **S3** | the switch that can be reverted by one property |
| 5 | S3 | S3 | after a grace period, retire the filesystem |

**The verification is the point, and the schema already pays for it.** Every `attachments` row
must have its key present in the target with the recorded `size_bytes` *and* the recorded
`sha256`. All three columns exist, and `storage_key` is `UNIQUE`. Note what this means: `sha256`
is written on every upload and **has never once been read back** — this is the first thing that
makes the column earn its place.

Run the verification **again after cutover**, not only after the backfill: anything written
during the copy is exactly what a single pass misses.

### 4. The sweep, which is the destructive one

`AttachmentSweepService` walks stored files and deletes the ones with no row. On an object store
that becomes a paginated `ListObjectsV2`. Two things change with it:

- With **Object Lock** on — the strongest reason to do any of this — a delete is *refused*
  instead of silently destroying evidence. That closes the restore gap described above: after
  restoring an older backup, rows go back in time and files do not, and the sweep cannot tell
  that from a legitimate removal.
- So the sweep must **tolerate a refused delete and carry on**, not wedge. That is the same
  lesson the tablet's attachment-delete queue taught and [§11](#11-telling-another-system-that-a-round-breached-a-band)
  repeats: one bad row must never stop the pass.

### 5. Tests and operations

- **Tests:** a MinIO Testcontainer, following `AbstractPostgresIntegrationTest` exactly. This is
  cheap *because* step 1 already removed `getRoot()` from the two tests that reached through it.
- **Credentials from the environment**, never from the Settings page. A configurable outbound
  endpoint is an SSRF surface; §11 makes the same argument about a webhook URL and it is the
  same argument here.
- **Backup stops being `rsync --link-dest`.** Today that is cheap precisely because the files are
  immutable once written and the shards are date-ordered. An object store needs `mc mirror`,
  rclone or snapshotting set up **deliberately**, and nobody notices it is missing until a
  restore. [backup.md](backup.md) would need the new procedure in the same commit.
- **Verify your store actually implements Object Lock before relying on it.** If it does not,
  the strongest argument for the whole migration evaporates and what remains is a change of
  address for the same bytes.

### What to do first, concretely

1. **Step 1, now.** It improves today's code — the class really is doing two jobs — and costs
   one refactor.
2. **A retention policy**, on the filesystem you already have. Nothing deletes an attachment by
   age on *either* substrate; this is orthogonal to storage and is the actual unanswered
   question. See [README § Disk for attachments](../README.md#disk-for-attachments--the-one-number-to-plan).
3. **A periodic `sha256` re-verification job.** It closes the bit-rot gap, which is the strongest
   *technical* argument for object storage — and it closes it without object storage.

Steps 2–5 only once one of the three triggers above is real.

---

# 13. A form builder beside the log sheet

*Raised after go-live: other units — HSE first — want the offline capture this system does, for
records that are not rounds. Roughly ten forms, some with sub-forms, fields with rules, and their
own reference data. **This section is a design conversation written down, not a specification.**
The reasoning is recorded so it does not have to be had again; nothing here is built, and several
questions are still open at the end.*

> **Amended by §39 (2026-11-14) in two places:** the one review step carries an *outcome*, not
> only approve or reject; and visibility gains an *owning department* axis beside
> `visibleUnitIds()`. Every other decision below stands. §39 also records that a department's
> *scheduled* questionnaire needs none of this — it already runs as a questions-only log sheet.
> How reference lists reach the tablet and leave it — the lease, and what an edit to a list does —
> is §31, *Phase 2 — the device lease*.
>
> **Amended by §48 (2026-11-19):** no handoff is built *for the ERP*. «One optional approval, and
> the handoff to the ERP» below keeps its approval half; its delivery half — `handed_off_at`, the
> ERP polling for approved-and-not-handed-off rows — is replaced by publishing events
> (`submission.reviewed` and the like) that the ERP, or any system, subscribes to, by webhook or
> Kafka. A form type's menu placement is §49.

## What exists today, and how much of it is already this feature

| Fact | Where | Reusable as-is? |
|---|---|---|
| Field definitions — key, label, data type, unit, required, `validation` jsonb, display order | `field_definitions` | ✅ except `class_id NOT NULL` binds every definition to an asset class |
| Ten data types, one whitelist, mirrored in the PWA with a build-failing parity test | `FieldDataTypes` ↔ `FieldDataTypesTest` | ✅ |
| The validation engine — required, select options, number, checkbox, attachment shape | `FormDataValidationSupport` | ✅ |
| The dynamic renderer, driven by `fields: FieldDefinition[]` | `DynamicClassForm.tsx` | ✅ except its `attachmentContext` is log-sheet shaped |
| Values as `jsonb`, filtered by `answeredOnly` / `retainKnownKeys` | `form_data` | ✅ proven at 200,000 assets |
| Freezing the schema at capture time | `field_definitions_snapshot` | ✅ the pattern to copy |
| **The hierarchy is already cached offline, with parent links** — `operationalUnits: 'id, code, parentId'`, same for locations and sub-functions | PWA `db.ts` (Dexie **v3**) | ✅ dependent-option rules over units need **no new master data** |
| Offline queue discipline — `clientActionId`, own-work-only on shared tablets, `syncStatus` as the queue, deletions first, one bad row must not wedge the pass | `logSheetSync` / `attachmentSync` | the *rules*, not the code |
| `attachments` — `log_sheet_id NOT NULL` FK (ON DELETE CASCADE), `asset_id NOT NULL` FK, `field_key NOT NULL` | V1 | ❌ log-sheet shaped |
| `log_sheet_entries.asset_id` is **nullable in the schema**, but the application treats entries as asset-bound everywhere — `requireEntry(sheet, assetId)`, the scope CTEs, the asset-parameter and silent-asset reports | — | ❌ permissive schema, strict application |
| `nfc_fault_reports` looks like a standalone device-created record, but is **not** — `log_sheet_id NOT NULL`, `asset_id NOT NULL` | V1 | proves the *mechanism*, not the shape |

**No record in this system is currently about anything other than an asset on a round.** A form
submission would be the first. That is the main reason it must be kept separate, and also why it
costs more than it looks: every cross-cutting concern here — scope, attachments, sync, reports —
assumes the log-sheet world.

## The sentence that keeps this small

> **It is not the ERP.** A record is captured, synced, and handed to an ERP where the process
> continues.

Write it down with an explicit **non-goal list**, because each of these will be asked for and the
only defence is a sentence somebody already agreed to:

- no workflow, routing, escalation, or multi-step approval — **exactly one optional approval step**
- no revisions and no «مقادیر پیشین»: a submitted form is **immutable**; a supervisor who
  spots an error **rejects** it with a reason and the operator files again
- no analytics over form data — that is the ERP's job
- the log sheet does **not** become "just another form"

## Where it should live: this project, with a hard internal boundary

Same repository, same deployment, same APK. In order of weight:

1. **One APK.** The fleet is updated by **uninstall-and-reinstall** with a server-side delivery
   check (the PWA's `docs/apk.md`). A second app means two CA installs, two sync engines on one
   device, and **two fleet sweeps** — doubling the riskiest operation there is, the one that
   destroys unsynced work when it goes wrong.
2. **One sync engine.** It is the hardest thing here; duplicating it duplicates every subtlety
   this project has already paid for.
3. **One identity and scope model.** HSE users are the same people in the same units.
4. **The data references the same hierarchy** — a record names a unit, a location, sometimes an
   asset. A separate database turns those into foreign ids with no constraint, and splits the
   backup and restore story `backup.md` is built around.
5. Ten forms does not justify a second system.

**What that costs, and how it is contained.** The real tension is release cadence: an HSE change
should not force a redeploy of the system running the plant's rounds. Three things hold the line —

- **A boundary that is enforced, not agreed.** The package layout here is by technical concern
  (`service/`, `web/`, `repository/`), so a feature boundary does not appear on its own. It needs a
  rule — *nothing on the log-sheet path may depend on forms; no FK from forms to `log_sheets`* —
  and a **build-failing test that enforces the direction**. This codebase already carries three
  tests of exactly that kind (`FieldDataTypesTest`, `LogbackProfileConfigTest`,
  `FormPatternAttributeTest`).
- **A feature flag**, so forms ship dark and are enabled per installation.
- **Its own `docs/forms.md`**, under the same same-commit documentation rule.

**Staying inside is reversible; splitting now is not.** If HSE later becomes its own product with
its own budget, a well-bounded module is *extracted*. Split today and the duplication is paid
immediately, for a maybe.

If HSE turns out to have entirely separate devices, separate users, and no reference to the plant
hierarchy, four of the five reasons above evaporate and a separate project becomes defensible.
That is the question to re-ask before starting, not after.

## The two ways a submission is born

| Case | Born | Initial state |
|---|---|---|
| A violation report the operator raises offline | on the **device** | straight to submitted, carrying `client_action_id` |
| A form put out "awaiting data", picked up and filled | on the **server** | `AWAITING_DATA` → taken → submitted |

One table, one status column, two births — the same shape a log sheet already has (raised empty,
filled later), minus every piece of asset machinery.

## Sub-forms are child submissions, not nested JSON

A violation carries *several named collections* — offending persons, offending vehicles — each
with its own field set. Nested `jsonb` encodes that as arrays of differently-shaped objects, and
then:

- `FormDataValidationSupport` has to recurse and learn which sub-schema applies to which array;
- `answeredOnly` / `retainKnownKeys` filter only top-level keys, so unanswered sub-fields leak in —
  **the exact contamination V3 had to repair once already**;
- and **attachments break**. They key on `field_key`; a photo of the second offender needs a row
  index too, and an index is not a stable identity — delete row 1 and the photo follows the wrong
  person.

So: **a sub-form is its own `form_definitions` row**, and each filled row is its own
`form_submissions` row carrying `parent_submission_id`, `parent_section_key` and `row_order`.

Everything then reuses what exists: validation runs per child against its own fields, unchanged;
attachments key on the child submission id, which **eliminates** the row-identity problem rather
than solving it; children push after the parent, gated on its server id, which is exactly what the
attachment queue already does; the renderer draws N instances of the existing one. Adding a third
collection is a new form definition and **no code**.

## Reference data is its own small module

Work shifts, vehicle types, violation types. Not a table each:

```
lookup_lists (id, code UNIQUE, name, name_fa, active)
lookup_items (id, list_id, code, label, label_fa, parent_item_id, order, active)
```

`parent_item_id` **from day one**. The "children of" rule wanted for organisational units is
wanted for user-defined lists too (vehicle type → model), and adding a parent to a list that
already carries data — and rules pointing at it — costs far more later than a nullable column now.

It also collapses the option-source vocabulary to two kinds: `lookup:<code>`, and `system:<name>`
for the few things that already have tables.

**Store the label beside the code** in `form_data`:
`{"shift": {"code": "A", "label": "شیفت صبح"}}`. Two reasons — §5 above (a record that outlives its
definition must still read correctly), and the ERP does not know these ids. Use `active` rather
than delete, so a list can never lose a row something already referenced.

<a id="closed-rule-vocabulary"></a>
## A closed rule vocabulary, never a rule language

> Showing, enabling and requiring a field by another answer is built: [§84](#field-dependencies) (2026-12-31).

What is wanted: options drawn from reference data; options that depend on another field's value;
a field required only if another is ticked; a field visible only if another is ticked; a defined
display order.

**Do not build a general expression evaluator.** It would have to exist **twice** — Java and
TypeScript — and behave identically, or the device accepts what the server rejects and an operator
fills a form offline that can never be submitted. A user-authored rule language evaluated on the
server is also a new security surface for no gain.

Instead, a finite list, stored in the `validation` jsonb that already exists:

```jsonc
{ "optionsFrom": "lookup:violationTypes" }
{ "optionsFrom": "system:operationalUnits", "dependsOn": "unit1", "relation": "children" }
{ "requiredIf": { "field": "hasInjury",  "equals": true } }
{ "visibleIf":  { "field": "hasVehicle", "equals": true } }
```

Display order is `field_definitions.order`, which already exists.

**Three rules that have to be decided now, not later:**

1. **References stay in scope.** A rule inside a sub-form row may name fields of *that row* only,
   never the parent's. Cross-scope references are where this design explodes.
2. **A hidden field is neither required nor kept.** When `visibleIf` turns false the value is
   **cleared** — otherwise the record answers a question nobody was asked. Same family as the
   cleared-multiselect defect (§8b).
3. **The server re-evaluates.** The device hides (a UX concern), the server validates (the truth).
   A value arriving for a field that should have been hidden is **stripped**, which is what
   `retainKnownKeys` already does for a different reason.

Both sides must also agree on what `children` means — direct children, or the whole downward
branch? (`getAccessibleUnitIds` expands downward.) Define it once, with a **shared test-vector
fixture both sides run**, or the two implementations will drift the first time either is fixed.

## Master data reaches the tablet by grant, as one versioned bundle

A user with HSE form access should get HSE's reference data on their tablet and nothing else:
granted forms → the lookup lists those forms declare → what syncs.

**The trap:** shipping the form definition and its lists as independent stores lets a tablet hold a
form whose option list it does not have — it renders, and every dropdown is empty. So ship **one
versioned bundle**: the form, its sub-forms, and every list they reference, together. The tablet
either has the whole bundle or none of it — the same thinking as `field_definitions_snapshot`.

Two behaviours to write down while designing, not discover in the field: a grant added while a
tablet is offline is not usable until the next sync (acceptable), and a grant removed leaves stale
lists that the next sync must clear.

## Attachments: one nullable column, not a twin table

Required — the violation form carries photographs, video, and voice notes.

`attachments` is log-sheet shaped, and the three ways out are not equal:

| Option | Cost |
|---|---|
| Generalise to `(owner_type, owner_id)` | Loses both FKs and the `ON DELETE CASCADE`, which does real work today |
| **Nullable `form_submission_id` + a `CHECK` that exactly one owner is set** | ✅ keeps both FKs and the cascade; `AttachmentService` grows a branch, not a twin |
| A separate `form_attachments` table | A second copy of the sweep, `enforceCount`, `protectedAttachmentIds`, the reference reconciliation, and `AttachmentFieldInput` — precisely where this project's worst bugs have lived |

One known piece of work: `adoptIntoFieldReference` writes into `log_sheet_entries.form_data` and
would need an owner abstraction to write into `form_submissions.form_data` instead. Bounded — and
the map of everything it must not break is AGENTS.md #123.

On the device, `AttachmentFieldInput` keys on `(logSheetLocalId, assetId, fieldKey)` and would need
a general owner key — which changes the Dexie `attachments` store, so **`version(4)`**, and the
standing rule holds: never edit an applied `version(n)`.

## One optional approval, and the handoff to the ERP

A supervisor may need to approve a synced form before it becomes a candidate for the ERP.

**Two columns, not one enum.** `approval_status` is a *human decision*
(PENDING/APPROVED/REJECTED); `handed_off_at` is a *transport fact*. Merged into one status they
multiply into `APPROVED_NOT_SENT`, `APPROVED_SENT`, `APPROVED_SEND_FAILED`… Kept apart, the ERP's
query is one line:

```sql
WHERE (NOT requires_approval OR approval_status = 'APPROVED') AND handed_off_at IS NULL
```

`requires_approval` lives on the **form definition** — a violation needs review, a routine
inspection log probably does not.

Two rules follow from how this codebase already reasons: **a rejection carries a mandatory
reason** (it is the only thing the operator gets, since the submission is immutable), and
**`unapprove` is allowed only while `handed_off_at IS NULL`** — withdrawing approval after the ERP
holds the record is meaningless, the same reasoning that freezes attachments on an APPROVED sheet.

The review queue needs no invention: `asset_status_change_requests` is already a unit-scoped
PENDING/APPROVED/REJECTED queue with filters and a `.../decide` endpoint, and its scope query has
already been rewritten to survive 200,000 assets. Copy its shape and its permission model, and
plan for **bulk approval** from the start — a supervisor with sixty rows will otherwise click
sixty times.

**Getting it to the ERP is §11's question, with the same answer.** Approval is the trigger, and
*pull* is the cheap correct option: the ERP polls for approved filings — no outbound network from
the plant, no delivery problem, no outbox. `/integration/v1/log-sheets` already does this for
finished rounds. It does **not** publish a form filing. That resource is [§52](#52-the-integration-api-also-publishes-finished-form-filings--built-v68-2026-12-13-with-five-decisions-amended);
until it is built, a filing has no third-party read. Push only if latency genuinely demands
it, and then never from inside the approval transaction.
The handoff must be idempotent, and the export document should be a **flat, versioned contract**
assembled from parent and children — do not make the internal tree the external contract.

## Access control, in three layers

| Layer | What it answers | How |
|---|---|---|
| **Static** | may you use forms at all? | ordinary permissions and a capability, seeded in a migration |
| **Dynamic** | *which* forms may you fill / see / approve? | `form_grants(form_id, role_id, action)` — FILL, VIEW_SUBMISSIONS, APPROVE |
| **Scope** | *whose* submissions do you see? | the existing `visibleUnitIds()` |

**Do not mint a `permissions` row per form.** Those are seeded by migration and named by constants
in `PermissionCodes`; a form deleted at runtime would leave an orphan permission behind.
Role-keyed grants are the same shape as `unit_supervisors`, which is already a runtime grant and
already understood.

Three rules that are cheap now and expensive later: **fail closed** — a new form is fillable by
nobody until granted; **the server resolves, the client renders** — `GET /api/forms` returns the
resolved list, never the rules, and the server re-checks on submit; and **the device must not
choose the scope** — `operational_unit_id` is derived from the submitter or validated against
their scope, or an operator can file against a unit whose supervisor has never heard of them.

**Revoked while offline** is the case to design for, and the answer already exists in this system:
keep the work, mark it void with a reason, show it for review. That is what `voidSubmission` does
for a log sheet (§6).

## Is PostgreSQL the right store? Yes

- `jsonb` is the right tool for a payload whose schema is per-form, and the pattern is proven here
  at 200,000 assets — V3 even rewrote every `form_data` in place.
- The trap to avoid is **EAV** (a row per field value), which turns every read into a pivot and
  every report into a join ladder.
- One datastore means one backup, restore, security and retention story. `backup.md` is built
  around `pg_dump`; a document store would mean a second one of each, for a site with no dedicated
  infrastructure team.
- Where it needs care is querying *across* submissions by a field's value. The levers are a GIN
  index (`jsonb_path_ops`) or generated columns for the few fields actually reported on.
  **Measure first**, per `performance.md`.

## One hard limit to accept up front

`optionsFrom` may name only **bounded** sources. Units (~4) and locations (~180) are fine.
**Assets are 200,000** and can never be a dropdown on a device. A form that needs an asset uses an
NFC scan, or a typed code resolved against the local index (`assetEntries` is indexed on
`nfcTagId`). Close this in the whitelist from the start, or the first form that asks for an asset
takes the tablet down — and it will be asked for in the first week.

## Risks, worst first

1. **Two schema languages drifting.** If `form_fields` becomes a second `field_definitions`, the
   type whitelist, the validator, the renderer, and the PWA's union all fork, and they diverge the
   first time either is fixed. Mitigation: one table with a nullable parent and a `CHECK`, or an
   enforced equivalence test.
2. **Attachments** — the single most expensive integration point, and the area with this project's
   worst historical bugs (AGENTS.md #123, §8a).
3. **A second offline queue** with the same subtleties as the first. Getting it wrong loses field
   data, which is the one failure this system exists to prevent.
4. **Scope creep into a workflow engine.** One approval is fine; the ladder from there is short and
   every rung looks reasonable on its own.
5. **Access-control drift** — a second authorization model living beside the existing one.
6. **Offline staleness** — a tablet a week behind holds an old definition. The snapshot protects
   what is already stored; the *renderer* needs a version and a staleness policy.
7. **Dexie migration** — `version(4)`, and never edit an applied version.

## Suggested order

| Phase | What | Why here |
|---|---|---|
| **0** | Settle the open decisions below | Storage shape is the one thing that cannot be changed cheaply later |
| **1** | Reference data (`lookup_lists` / `lookup_items`) | Independent, small, and **useful on its own** even if nothing else is built |
| **2** | A flat form: definition, and capture **on the web only** | Proves the model without touching sync |
| **3** | The rule vocabulary | On a model that already works |
| **4** | Offline capture in the PWA, and its sync | Where the value actually is |
| **5** | Attachments | The most expensive join |
| **6** | Approval and the ERP handoff | Needs real captured data before it is worth anything |
| **7** | Sub-forms | Biggest, and better decided after seeing real forms in use |

## Still open

- **Pull or push to the ERP.** Try pull first; it may be the whole answer.
- **Does the operator ever learn a submission was rejected?** Web-only is cheap; returning status
  to the tablet opens a new *inbound* sync path, a retention question, and a new store. Phase 1:
  web only — but say so out loud, because the operator is the one who has to file again.
- **Case 2 assignment** — to one user, or to a unit/role pool? The log sheet supports both
  (`AssignmentType`) and the choice changes every screen.
- **Retention after handoff.** The record presumably stays, read-only — but decide now, or in three
  years nobody will know whether it may be deleted.
- **A ceiling on offline creation.** A device can raise 500 records offline; log sheets have
  `LogSheetSizeLimits` and this needs an equivalent before, not after.
- **Is a builder even right?** Ten forms is past the "just write them" threshold, and dependent
  rules are exactly where builders turn into projects. It is the right call *if* the rule
  vocabulary stays closed — and if users are genuinely meant to author forms themselves rather
  than ask for one.

## What would make it urgent

- A second unit committing to it with a date.
- HSE capturing on paper today — which is precisely the failure this system was built to end.

---

# 14. Splitting this into services — **asked for, and declined**

*Raised as: "separate the API layer, the UI layer and the business layer into microservices."
Written down because the question returns, and because the answer rests on facts about this
system that take a day to re-derive. Nothing here is a plan to build; it is a decision not to.*

## First, what was actually proposed is not microservices

Splitting **API / UI / business** is a horizontal cut: it slices the stack by technical layer,
across process boundaries. Microservices are a **vertical** cut — one service owns one business
capability *and its data*, so it can be released on its own.

The horizontal version has a name, **distributed monolith**, and it is the worst of both: every
request crosses two or three network hops to do one thing, no service owns anything end to end,
and nothing can be deployed independently because every change touches all three. The costs of
distribution arrive in full; none of the benefits do.

So the question splits in two, and both answers are no — for different reasons. The horizontal
split is wrong in any system. A *vertical* split would be defensible in principle, and is still
wrong **here**, for the reasons below.

## What makes this particular system a poor candidate

| Fact | Where | Why it resists a service boundary |
|---|---|---|
| A photograph is two writes — the `attachments` row and the id in the reading's `form_data` — and they must land in one transaction | AGENTS.md #123 | Across services this becomes a saga with compensation. The system already paid for getting this wrong **inside one process** |
| The reconciliation takes `log_sheet_entries` with `PESSIMISTIC_WRITE`, because a read-modify-write without a lock loses an id under READ COMMITTED (failed 3 of 3 without it) | AGENTS.md #123 | A database row lock has no cross-service equivalent that is as cheap or as correct |
| Access scope is a **recursive CTE** joined into the query with `EXISTS` | `AssetUnitScopeSql.REPORTABLE_ASSETS_CTE` | You cannot JOIN over HTTP |
| Materialising scope ids in Java and passing them as a filter broke at 5,000 assets, and could not be raised — PostgreSQL's 65,535 bind-parameter limit | AGENTS.md #124, §F7 | **A service boundary forces exactly that shape.** The lesson is already bought and paid for |
| The web panel is server-rendered Thymeleaf sharing the session, `visibleUnitIds()` and the authorities | `web/`, `security/` | "UI as its own service" means shipping the security context over the wire on every page render |
| Offline sync is idempotent per `clientActionId`, one transaction per batch, sheet before attachments, deletions first | `logSheetSync` / `attachmentSync` | The hardest part of the system, and the part that least survives being cut in half |

## The deployment facts

- **Two copies of the same application cannot run yet**, let alone N different ones: the login
  throttle is in memory, the web session registry is in memory (`maximumSessions(1)`), three
  stores sit on the pod's local disk, and the import subsystem's restart recovery would kill
  another instance's running import. **§19 is the full inventory**, with the shape that would fix
  most of it (N stateless pods plus one worker). Horizontal scale-out of *one* service is
  unopened; splitting into many is several steps past it.
- One Windows box, one WinSW service, one `pg_dump`, one log directory, one restore procedure —
  at a site with **no dedicated infrastructure team**. The alternative is N services, service
  discovery, distributed tracing, and N backups whose consistency with each other is now a
  problem somebody owns.
- ~2 cores, ~50 concurrent users, one plant. Network hops add latency; they do not add throughput
  on hardware that is not CPU-bound.
- `attachments` has real foreign keys with `ON DELETE CASCADE`. Splitting the database loses them;
  keeping one database while splitting the code gives every cost of distribution and no isolation.

## The organisational fact, which is the decisive one

Microservices are a solution to a **team** problem — several teams needing to release
independently of one another (Conway's law). This codebase was **328 Java files, ~37,500 lines,
1,923 tests** when this was written, and is 767 files, about 115,000 lines and 4,147 tests on
2026-12-26, still maintained by one person. That is a monolith one person can hold, not a system
straining at its seams; what keeps it so is a border the build checks (`PackageBoundariesTest`,
[architecture.md](architecture.md#package-boundaries)).

## What is right in the proposal, and what to do instead

The concern underneath it is usually real: *the code is getting large and tangled.* It is also
accurate about this codebase — packages are organised by **technical concern** (`service/`,
`web/`, `repository/`), so a feature boundary never forms on its own.

The treatment for that is a **modular monolith**, not distribution:

| | Microservices | Modular monolith |
|---|---|---|
| Boundary | process and network | package + a build-failing dependency test |
| Transaction | saga, compensation | the `@Transactional` already there |
| Cost of being wrong | close to irreversible | one refactor |
| Later extraction | — | a well-bounded module *is* the thing you extract |

This is already the decided approach for the next large feature — §13 specifies the same
repository and deployment with an enforced internal boundary, a feature flag, and a test that
fails the build if the dependency direction is violated. The codebase already carries three tests
of that shape (`FieldDataTypesTest`, `LogbackProfileConfigTest`, `FormPatternAttributeTest`), and
**Spring Modulith** packages the pattern if it is ever wanted wholesale.

**Staying inside is reversible; splitting is not.** A well-bounded module can be extracted the day
it needs its own release cadence. A split made today is paid for immediately, against a maybe.

## The boundaries that already exist, and are the right ones

The PWA is its own deployable. The integration API has its own security chain and its own
credentials. Those are vertical boundaries drawn around capabilities — which is what the
technique is actually for.

## What would change the answer

- **Several teams** with genuinely independent release cadences. Not several *layers*.
- A component with a measurably different scaling or availability profile — measured, per
  `performance.md`, not assumed.
- A unit becoming its own product with its own budget (§13 names HSE as the plausible case).

Absent one of those, the work that buys most of the claimed benefit is: an enforced module
boundary, and closing §12's two blockers if a second node is ever actually needed.

---

# 15. Hardening the delivery path — tablet, nginx, and what sits between

*Raised as three worries: a rooted tablet could be made to send data elsewhere; somebody who gets
into nginx could serve a malicious file to the tablets; and — proposed as the remedy — nginx
could hand each tablet a rotating identifier and tell the backend which identifiers are valid.
The first two are real. The third is analysed below and **should not be built**.*

## The topology these answers depend on

| Fact | Where |
|---|---|
| The APK **bundles** its web assets — `webDir: 'dist'`, no `server.url` | `capacitor.config.ts` |
| "The app never talks to the backend directly" — it talks to nginx, which reverse-proxies to Spring Boot. One address, one certificate | PWA `docs/apk.md` §4 |
| The app trusts the system CA store **plus** the bundled plant CA; cleartext is refused | `network_security_config.xml` |
| The browser PWA installs a service worker caching every `js/css/html`, `registerType: 'autoUpdate'` | PWA `vite.config.ts` |
| The backend binds `0.0.0.0:8081` | `application.properties` |
| A token is stateful — `jti` → `api_sessions` row, one device per user, revocable, with `device_label` / `user_agent` / `ip_address` recorded | V1, §8 of security.md |
| The server derives `operational_unit_id` from the submitter; the device never chooses its own scope | `security.md` |

## Worry 1 — a rooted or tampered tablet

**What cannot be prevented, and saying so is the start of the answer:** whatever an operator is
authorised to see, a rooted device in that operator's hands can exfiltrate. Code, memory and
IndexedDB all belong to whoever holds root. No client-side control changes this — and any
credential stored on the device is, by definition, not a secret from that device.

So the goal is **blast radius, integrity of what the server accepts, and revocation** — all three
of which live on the server, and most of which already exist: unit scope keeps a tablet's copy
small; `api_sessions` gives one device per user and instant revocation; the server deriving the
unit means a tampered client cannot file against somebody else's unit; the audit log lives in
PostgreSQL where the device cannot reach it.

What is missing is **rate limiting** (§2): with a stolen token, that is the only thing standing
between an attacker and bulk extraction at wire speed. After that, the controls belong to **device
management** — MDM / kiosk / device-owner provisioning, developer options and unknown sources
disabled, screen lock, disk encryption, remote wipe — not to application code. Root detection and
obfuscation are not worth the effort here: they lose to an actually-rooted device and to a network
with no attestation path.

## Worry 2 — somebody gets into nginx

Real, and its severity depends entirely on which delivery is in use:

| | APK | browser PWA |
|---|---|---|
| Replace the application's code | **no** — it is inside the APK | yes, for everyone, at once |
| Read and alter API traffic (tokens, readings) | yes — nginx terminates TLS | yes |
| Leave something behind after the server is cleaned | no | **yes — the service worker** |

The service worker is the part that is easy to underestimate. It is installed *in the browser*,
it answers subsequent navigations itself, and it therefore **survives nginx being repaired**.
Removing it means visiting each tablet and clearing site data — which also destroys whatever has
not synced. That is the fleet-wide manual sweep §13 calls the riskiest operation this system has.

**So bundling the assets in the APK is a security property, not only an offline convenience.**

In order of value:

1. **Make 8081 unreachable except from nginx.** It binds `0.0.0.0` today. This is also what any
   future "nginx vouches for the caller" scheme would require before it meant anything at all.
2. **Make the served files unwritable by nginx** — read-only mount, or ownership such that the
   web user can only read and a separate deploy step writes. Prevention beats detection.
3. **File integrity monitoring (FIM)** as the net underneath: hash what is served, compare
   periodically, alert on a difference. It converts "serving malicious JavaScript for weeks" into
   "an alert within minutes". Two rules decide whether it is worth anything: the baseline must
   live **off that machine** (an attacker who rewrites both files and manifest gets silence), and
   its scope must stay **tight** — the static root, `nginx.conf`, the TLS key, the service unit.
   A whole-disk FIM produces a wall of findings nobody reads, which is how a gate gets switched
   off (the same reasoning `eslint.config.js` records for its rule set).
   Worth naming explicitly: an intruder often edits **configuration** rather than content — a
   `sub_filter` that injects a script touches no static file, so a FIM scoped only to `dist/`
   is blind to it.
4. **If nginx should not be trusted with plaintext at all**, terminate TLS in the backend and run
   nginx as a TCP/stream passthrough. That is the only option that removes it from the trust set
   rather than hardening it.

## Worry 3 — "nginx issues the tablet an identifier and rotates it" — **do not build this**

Five independent reasons, any one of which is sufficient:

1. **The trust is circular.** It is offered as a defence against a compromised nginx while making
   nginx the *issuer* of the credential. An attacker holding nginx issues themselves a valid one.
2. **It does nothing for worry 1.** A rooted device reads the identifier exactly as it reads the
   JWT.
3. **It authenticates the wrong thing** — "this client spoke to nginx", not "this is an
   authorised tablet" — unless it is bound to a key the device holds, at which point it is mTLS,
   reimplemented worse.
4. **Rotation breaks offline-first.** A tablet offline for a week is the normal case here. An
   identifier rotated while it was away means it cannot sync — precisely the failure this system
   exists to prevent. A rotation period long enough to be safe for offline devices is long enough
   to be worthless as a control.
5. **It is a second authorization model beside `JWT` + `api_sessions`**, which §13 already lists
   as a standing risk: two models drift the first time either is fixed.

And the implementation trap it walks into: "nginx tells the backend this identifier is valid"
becomes "nginx sets a header the backend trusts". With 8081 reachable on the plant network,
anyone can set that header themselves and bypass authentication completely.

**If the goal is "only our tablets may reach the API", the correct forms are:**

| Option | What it gives | Cost |
|---|---|---|
| **Network layer** — a tablets-only VLAN, WPA2/3-Enterprise with per-device credentials | "only our devices", enforced at the layer that owns that question | usually the cheapest; it is network work, not code |
| **mTLS** — a client certificate per tablet, verified by nginx | standard, revocable by CRL, bound to a key, and **survives being offline** because the certificate is long-lived | PKI and enrolment for N tablets; awkward in Chrome on Android, so it suits the APK path far better than the browser one |
| **Device binding inside `api_sessions`** — record a device fingerprint at login and refuse a token presented from elsewhere | the smallest coherent change, inside the model that already exists | modest; no second system |

All three, unlike the proposal, still mean something when nginx is the thing that was compromised.

## Content-Security-Policy — what it does and does not cover

A header (or `<meta>`) telling the **browser** which sources of script, style and — the directive
that matters here — **network connection** are permitted. `connect-src` is what stops injected
code exfiltrating to an attacker's host.

- ✅ Injected script, XSS, a compromised dependency inside the bundle.
- ❌ **A compromised nginx**, because the same nginx serves the header and an attacker removes it.
  This is the same circular-trust error as worry 3, and it has to be said about a control we
  like as readily as about one we do not.
- One genuine exception: a CSP in `<meta>` inside `index.html` is **inside the APK**, beyond
  nginx's reach, so on that path it constrains `connect-src` even against a hostile proxy.

Two costs specific to this codebase, both worth knowing before starting:

- **The server address is editable at runtime** (`SettingsPage.tsx` → `checkServerUrl`). A fixed
  `connect-src` baked into the bundle breaks that feature, and can only be changed by rebuilding.
  Either keep the directive broad enough for the site's network, or accept that each site builds
  its own APK — which `.env.mobile` already implies.
- **The panel used to carry inline handlers and inline `<script>` blocks.** Those are gone
  (stage 2, below). `'unsafe-inline'` on `script-src` would have disabled the control for the
  thing it exists to catch, so it was never the answer. Thymeleaf's `th:text` escaping remains
  the first line of defence; the header is the second.

The cheap part landed first and broke nothing: `frame-ancestors 'none'`, `object-src 'none'`,
`base-uri 'self'`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`. Report-only came next,
then enforcement (stage 3, below).

### Stage 1 built (2026-11-19) — and what is left, in order

Raised by the plant's security unit: the PWA's nginx sends a CSP, the panel sent none.

**Built**, in the panel's chain only (`WebSecurityConfig.webSecurityFilterChain`; the `/api/**` and
`/integration/**` chains return JSON and are untouched), pinned by
`PanelSecurityHeadersIntegrationTest`, behaviour in [security.md](security.md) «Browser headers on
the panel»:

- enforced `Content-Security-Policy: frame-ancestors 'none'; object-src 'none'; base-uri 'self'` —
  the panel has no iframe, object, embed or `<base>`, so nothing can break;
- `Referrer-Policy: same-origin`;
- Spring Security's defaults kept (`nosniff`, `X-Frame-Options: DENY`, `Cache-Control` on pages);
- the target policy as `Content-Security-Policy-Report-Only` (`default-src 'self'; script-src
  'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self';
  connect-src 'self'; media-src 'self' blob:; form-action 'self'; …`). The browser blocks nothing
  and prints each would-be violation in its console. There is **no report endpoint**: violations
  are seen by opening a page with the developer tools, not collected.

That stage-1 header is what shipped on 2026-11-19. Stage 3 replaced it: the report-only policy is now the enforced one, and the report-only header is no longer sent.

**Stage 2 and stage 3 are built.** Handlers are `data-*` attributes bound by
`static/js/panel-csp.js`. Executable `<script>` blocks moved to `static/js/`. The two values
Thymeleaf still has to print — the parameter chart series and the operational-unit user picker —
are `<script type="application/json">` islands. `PanelInlineScriptTest` fails the build if a
template grows an event-handler attribute or an executable inline script. The enforced header is
`script-src 'self'` (and `default-src`, `connect-src`, `form-action` the same). The report-only
header is gone: the policy it was rehearsing is the one the browser now applies.
`style-src` still allows `'unsafe-inline'`.

**Left, in this order:**

1. **Optionally, a report endpoint** (half a day): `report-to` / `report-uri` posting to a
   permit-all, CSRF-exempt, size-capped, rate-limited endpoint that logs a summary. It is an
   unauthenticated write, so it is not free. Not required now that the policy is enforced.
2. **Styles, and only if asked for**: templates still carry `style="…"`. `'unsafe-inline'` for
   styles stays until then — an injected style can deface a page, an injected script can act as
   the administrator, and the order of work follows that.
3. **Swagger UI** (`/swagger-ui/**`, `/v3/api-docs/**`) has its own relaxed policy
   (`script-src 'self' 'unsafe-inline' 'unsafe-eval'`). The panel's policy is not loosened for it.
4. **`Permissions-Policy`** (camera, microphone, geolocation) was deliberately left out of stage 1:
   the panel's fill page can capture media, and a wrong value would break it silently. Still open.
5. **`Strict-Transport-Security`** is Spring's default and is sent only over HTTPS — so today, with
   the panel on plain HTTP (issue B-08, §17), it is not sent at all. It arrives with TLS, not here.

## If the APK is dropped and the browser PWA is used alone

Two consequences that are not about security at all, and are easy to discover too late:

1. **Installation on an isolated network.** Chrome's WebAPK is minted on Google's servers at
   install time; a tablet with no route out "silently degrades to a bookmark" (`apk.md` §1).
2. **Which then costs persistent storage.** `navigator.storage.persist()` is granted silently for
   an *installed* PWA and refused for a casual tab (`storageQuota.ts`). Without the grant,
   IndexedDB is evictable, and eviction "takes *everything* — including submitted sheets that had
   not synced yet". That is **data loss**, which outranks all three security worries above.

Plus: NFC works in Chrome via Web NFC but is absent from Samsung Internet and Firefox, silently.
And the service-worker persistence described under worry 2 applies only to the PWA origin — the
Thymeleaf admin panel has no service worker, so browser use of the panel does not carry it.

## The proportion that should govern all of this

None of these three worries is the largest risk an installation can carry. That is a shipped
default left in place — above all the JWT secret, which is published in this repository and lets
anyone who reads it forge a token for any user. Those are a deployment step, set per site by
environment variable, and are listed in
[deployment.md](deployment.md#the-settings-that-must-not-stay-as-they-ship) rather than here.

Order of work, cheapest and largest first, once those are set:

1. Firewall 8081 so only nginx reaches it.
2. MDM / kiosk on the tablets.
3. Rate limiting (§2).
4. Read-only static root, then FIM over it and over `nginx.conf`.
5. The harmless security headers, then CSP — stages 1–3 **built** (above). Styles,
   Permissions-Policy and HSTS are what that section still lists as open.
6. Only then, if "our devices only" is still wanted: the network layer, or mTLS — never a
   rotating identifier issued by the proxy.

## What would make it urgent

- The plant network gaining a route to the outside, or to an office LAN.
- An audit that asks how a compromise of the web server would be **detected** — which is FIM's
  question, and today the answer is "it would not be".
- A move to browser-only delivery, which promotes worry 2 from "alters traffic" to "replaces the
  application, persistently".

---

# 16. Dependency advisories — what a scan on 2026-10-13 found, and what is worth doing about it

*A full scan of both projects, with the reachability of each finding worked out against this
codebase rather than left as a CVSS number. **Nothing here is applied.** The upgrade is one `pom`
edit plus a test run; it is written down rather than done so the reasoning survives, and so the
next person does not re-derive which of five CVSS-9 advisories actually matter here (none of
them) and which 7.5 does (one).*

> **Findings age.** This is a snapshot of one day. The *method* below is the durable part; rerun
> it before acting, because both the advisories and the fixed versions will have moved.

## How to reproduce it — the part that took the longest

Two obvious tools no longer work unattended:

- `ossindex-maven-plugin:audit` returns **HTTP 401**: Sonatype now requires an account. Worse, it
  logs `Failed to fetch component-reports` as a **WARNING and still reports BUILD SUCCESS** — a
  scan that checked nothing looks exactly like a scan that found nothing.
- `dependency-check-maven` wants an NVD API key; without one it is rate-limited into hours.

What worked, free and unauthenticated:

```bash
mvn -o dependency:tree -DoutputFile=deptree.txt          # 185 artifacts, all scopes
# then per artifact:
curl "https://api.deps.dev/v3/systems/MAVEN/packages/<group%3Aartifact>/versions/<version>"
#   -> {"advisoryKeys":[{"id":"GHSA-..."}]}
curl "https://api.github.com/advisories/GHSA-..."        # severity + the text that decides reachability
cd ../offline-first-pwa && npm audit --json
```

**Validate the method before trusting it.** `org.postgresql:postgresql:42.7.11` returns exactly
`GHSA-j92g-9f8w-j867` — the advisory this project's own `pom.xml` comment names — and `42.7.12`
returns nothing. A scanner that cannot reproduce a result you already know is not evidence.

## Backend — 185 artifacts, 0 lookup failures, 7 carrying advisories

| Artifact | Version | Worst CVSS | Count | Reachable here? |
|---|---|---|---|---|
| `org.apache.tomcat.embed:tomcat-embed-core` | 11.0.22 | **9.8** | 3 | **No** |
| `org.springframework:spring-webmvc` | 7.0.8 | **9.8** | 2 | **No** |
| `com.fasterxml.jackson.core:jackson-databind` | 2.21.4 | 7.5 | 9 | **Yes — pre-authentication** |
| `tools.jackson.core:jackson-databind` | 3.1.4 | 7.5 | 7 | yes, same path |
| `com.fasterxml.jackson.core:jackson-core` | 2.21.4 | 7.5 | 2 | yes, same path |
| `tools.jackson.core:jackson-core` | 3.1.4 | 7.5 | 2 | yes, same path |
| `org.apache.logging.log4j:log4j-api` | 2.25.4 | — | 1 | **No** |

The two advisories this project patched by hand are confirmed clean: `postgresql:42.7.12` and
`poi-ooxml:5.4.0`. The comments in `pom.xml` were right.

### Why the five CVSS-9 findings do not apply

**Tomcat, all three** (`GHSA-9xv2-5v5q-p794` DIGEST authenticator, `GHSA-h3x4-894j-xpx5` FORM
authentication, `GHSA-gcx9-497g-6cp6` security-constraint bypass) are about **container-managed**
authentication and `<security-constraint>`. This application has **no `web.xml` at all** and no
container-managed security: every rule lives in Spring Security's filter chains. A grep for
`Digest` in `src/main/java` returns three hits and all three are `MessageDigest` — the SHA-256 in
`ApiKeyCredentials` and `AttachmentStorageService`, not an authenticator.

**Spring, both** need a feature this application does not have. `GHSA-j9f9-w8pj-32f8` is Server-Sent
Events with view fragments — `SseEmitter` / `text/event-stream` appear **zero** times.
`GHSA-pc63-qcmh-9cmg` is `XsltView`, which appears **zero** times and additionally requires a
`/**` mapping that renders a view with no explicit view name; this panel renders Thymeleaf.

**log4j-api** (`GHSA-qv9r-c865-cp47`) concerns encoding non-finite floats while writing a
`MapMessage` as JSON. Logging here is Logback; `log4j-api` arrives only as a POI dependency and
is bridged out by `log4j-to-slf4j`. Nothing writes a `MapMessage`.

### Why the 7.5 findings are the ones that matter

`/api/auth/login` is **`permitAll`** (`WebSecurityConfig`), and `@RequestBody LoginRequest` means
**Jackson parses an untrusted body before any authentication happens**. Three things compound:

- there is **no size limit on a JSON body** — `spring.servlet.multipart.*` bounds multipart only,
  and Tomcat's `maxPostSize` governs form encoding, not `application/json`;
- **request rate limiting is not built** (§2);
- several of these advisories are exactly denial-of-service by parser — `GHSA-p6pp-m3f8-5c89`
  (quadratic backtracking in `NumberInput.PATTERN_FLOAT`), `GHSA-7hhh-6rmp-j9qf`
  (`_reportInvalidToken` with no `maxErrorTokenLength`), `GHSA-cxp5-3px4-pw24` (quadratic
  forward-reference completion), `GHSA-q4xh-88c3-wmh7` (unbounded `Duration` parse).

So the lowest-scoring group is the only one an unauthenticated caller on the plant network can
reach. **This is the finding of the scan**, and the reason a CVSS ranking alone would have pointed
at the wrong four dependencies.

### The fixed versions, verified one by one — and why Boot 4.1.1 is not enough on its own

The tree now runs **Spring Boot 4.2.0** (parent in `pom.xml`). Boot 4.2.0 manages Jackson
3.1.8, Jackson 2.21.8, Log4j 2.26.1, PostgreSQL 42.7.14 and Spring Framework 7.1.0, all past
the clean versions in the table below, so those four overrides are gone. Tomcat is the
remaining override: Boot 4.2.0 manages 11.0.27 and this project pins 11.0.29. The rest of
this subsection is the 4.1.1 decision, kept so it is not re-argued as if 4.2 had not happened.

`4.1.1` was, at the time of that decision, the newest stable 4.1.x. It
raises every affected line, but **only Spring all the way to a clean version**:

| Line | Here | Boot 4.1.1 manages | First clean version |
|---|---|---|---|
| `spring-framework` | 7.0.8 | **7.0.9** ✅ | 7.0.9 |
| `tomcat` | 11.0.22 | 11.0.24 — still all three | **11.0.25** |
| `jackson-2-bom` | 2.21.4 | 2.21.5 — five remain | **2.21.7** |
| `jackson-bom` (Jackson 3) | 3.1.4 | 3.1.5 — five remain | **3.1.7** |
| `log4j2` | 2.25.4 | unchanged | **2.25.5** |

Each "first clean" was established by querying that exact version and getting an empty
`advisoryKeys`, not by reading a changelog.

The change, in the style `postgresql.version` already uses in this `pom.xml` — parent bump plus
four explicit overrides, each one a deliberate statement rather than an inherited default:

```xml
<parent>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>4.1.1</version>
</parent>
...
<tomcat.version>11.0.25</tomcat.version>
<jackson-2-bom.version>2.21.7</jackson-2-bom.version>
<jackson-bom.version>3.1.7</jackson-bom.version>
<log4j2.version>2.25.5</log4j2.version>
```

Overriding a BOM-managed version is not free: it is the project taking responsibility for a
combination Spring Boot did not test together. These are patch releases inside the lines Boot
already manages, so the risk is small — but `mvn -o test` (1,923 tests) is what settles it, and
a live run after, per `CLAUDE.md`.

## PWA — 22 npm findings, none of them in what reaches a tablet

Three critical and nine high, and **every one is build tooling**: `vitest` / `@vitest/mocker`
(`GHSA-5xrq-8626-4rwp`, `GHSA-82fw-gwwq-j7x9`), `vite`, `esbuild` (`GHSA-67mh-4wv8-2f99`), `tar`
via `@capacitor/cli`, `sharp` via `@capacitor/assets`.

The two that look like runtime dependencies are not:

- **`uuid`** — `GHSA-w5hq-g745-h8pq` affects `<11.1.1`; `npm ls` shows the application's own
  `uuid` **is 11.1.1**, already fixed. The vulnerable `7.0.3` sits under
  `@capacitor/cli → xcode` — a dev dependency, and the **iOS** tooling, which this project does
  not use. The advisory also concerns v3/v5/v6 called with a `buf` argument; the codebase imports
  `v4` only.
- **`react-router` 6.30.6** — `GHSA-wrjc-x8rr-h8h6` is `deserializeErrors()` during **SSR
  hydration**. This is a client-only SPA: `renderToString`, `hydrateRoot` and `StaticRouter`
  appear zero times.

**The shipped bundle is clean**, which is worth stating plainly because a bare "22 vulnerabilities,
3 critical" from `npm audit` says the opposite.

That does not make the dev findings harmless — they are about **the build machine**: the `esbuild`
one lets any website the developer visits read responses from the dev server, and the `vitest` one
is a path traversal. `npm audit fix` without `--force` closes part of it.

## The real gap: nothing scans automatically

Both sets of findings had been sitting there, and nothing in the build or in CI would ever have
mentioned them. Whatever is chosen, it has to satisfy two constraints this project already has
opinions about: it must not **fail the build on a day the advisory database moves** (a gate that
fires on something nobody changed gets switched off — the reasoning `eslint.config.js` records),
and it must not need an account or a key that only one person holds.

A scheduled job that runs the `deps.dev` loop above and reports — rather than a build step that
breaks — is the shape that survives. `dependency-check-maven` with an NVD key, or Dependabot if
this repository ever reaches a host that offers it, are the heavier alternatives.

## What would make it urgent

- **Any of the Jackson advisories gaining a public exploit**, because that path is
  pre-authentication and unthrottled — or, equivalently, §2 staying unbuilt while the plant
  network gains a route to anything wider.
- A configuration change that makes one of the unreachable five reachable: adding SSE, adding a
  container-managed security constraint, or introducing `XsltView`. Each is individually unlikely;
  together they are the reason to upgrade anyway rather than to rely on the analysis above
  staying true.
- An audit asking for a dependency report, which today would have to be produced by hand.

---

## Re-checked 2026-11-08 — and the PWA half, which this section never covered

**Backend: every override in §16 is in effect and still the clean target.** Resolved from
`dependency:tree`, not read off the `pom`:

| | Resolved today |
|---|---|
| `tomcat-embed-core` | 11.0.25 |
| `jackson-databind` (2.x) | 2.21.7 |
| `tools.jackson.core:jackson-databind` (3.x) | 3.1.7 |
| `log4j-api` | 2.25.5 |
| `postgresql` | 42.7.12 |
| `spring-core` | 7.0.9 — the one Boot 4.1.1 already gets right |

Transitives worth naming because they are the usual suspects: `commons-io` 2.18.0,
`commons-compress` 1.27.1, `commons-lang3` 3.20.0, `commons-codec` 1.21.0, `snakeyaml` 2.6,
`logback-classic` 1.5.38, `xmlbeans` 5.3.0 (via POI). None is on a version this audit has a
finding for.

**What this check could NOT do, stated plainly:** it verified that the pinned versions are the
ones actually resolved, against the advisories already written down here. It did **not** query a
live CVE feed — that needs the NVD, and `mvn -o` has no network by design. "Clean as of today"
is a claim only a feed can make. The mechanism for that is wiring `dependency-check-maven` into
a CI job rather than a developer's laptop, which remains unbuilt and is the honest gap.

### The PWA, which had three advisories that actually shipped

`npm audit --omit=dev` — the only scope that matters for a tablet, because build tooling never
reaches one — found three, and all three are now **fixed**:

| Package | Finding | What was done, and why that and not something else |
|---|---|---|
| `zod` 3.25.76 | **High** — GHSA-mrhx-c7xc-m3w5, memory exhaustion validating oversized constrained collections | **Removed.** It was a direct dependency that **no file in `src/` imported** — it appeared only in `vite.config.ts`'s `manualChunks`. Deleting it fixes the advisory outright; upgrading across a major version for code that does not exist would have been the worse answer |
| `react-router-dom` 6.30.6 | **Moderate ×2** — open redirect via backslash in `<Link>`/`useNavigate`; arbitrary constructor injection in `deserializeErrors()` during SSR hydration | **Upgraded to 7.18.5.** No fix exists inside 6.x — the vulnerable range is `6.0.0 – 7.17.0` |

**Neither react-router finding was reachable here**, and that was checked rather than assumed:
there is no SSR, no `StaticRouter` and no hydration data anywhere, so `deserializeErrors` is
never called; and every navigation target is a literal — `postLoginPath()` returns `'/'`, the
sidebar navigates to entries of a static array, and `LoginPage` navigates to
`location.pathname`. Nothing user-controlled reaches `navigate()` or a `to=`.

It was upgraded anyway, for the same reason §16 gives for the PostgreSQL driver: "not reachable
through the code we happen to ship today" is a property of today's code. The risk of the upgrade
was measured first — the app uses eight classic primitives (`BrowserRouter`, `Routes`, `Route`,
`Navigate`, `Outlet`, `useLocation`, `useNavigate`, `useParams`), all unchanged in v7, with no
data routers, loaders, `json()` or `defer()`. Typecheck, 1008 tests and a production build all
pass on v7.

### What is left, and why it was not forced

25 advisories remain, **every one of them in build tooling** — `vitest`, `vite`,
`@capacitor/assets`, `@typescript-eslint/*`, `vite-plugin-pwa` and their trees.
`npm audit --omit=dev` reports **0**, which is the measurement that matters: none of it is in the
bundle an operator installs.

Clearing them needs `npm audit fix --force`, i.e. major upgrades of Vite, Vitest and the ESLint
toolchain at once — a build-chain overhaul that would re-generate the service worker and the
chunk layout this app's offline behaviour depends on. That is a deliberate piece of work with
its own verification, not a line to slip into a feature branch. **What would make it urgent:** a
shared CI runner building untrusted branches, where a compromised build dependency reaches
further than one developer's machine.

# 17. Serving the panel over TLS, and closing port 8081

*From the production review of 2026-10-13. Two findings that share one decision and are therefore
one section. **Neither is built.** The other four findings from that review were fixed in the same
commit — the JSON body ceiling, the nightly audit purge, the dependency bump — or already shout
for themselves at every boot; these two could not be done without first answering a question only
the site can answer.*

## The fact that reframes both

The topology is **mixed**, and that was not obvious until it was asked about directly:

- **tablets / PWA** → nginx (HTTPS) → backend on 8081 (plain HTTP)
- **the admin panel** → the backend on 8081 **directly**, over plain HTTP

And the backend speaks no TLS of its own — there is no `server.ssl.*` anywhere in
`application.properties`; it binds `0.0.0.0:8081` as cleartext HTTP.

So the first thing to write down is not the cookie flag. It is this:

> **An administrator's password and session cookie cross the plant network in clear text.**
> Not a flag that is missing — the whole exchange is readable by anything on the path, and a
> captured `JSESSIONID` is an administrator session with no password needed.

That outranks everything else in this section, and it is what the decision below has to fix.

## What was measured, on a running instance

```
$ curl -D - http://localhost:8081/login
Set-Cookie: JSESSIONID=…; Path=/; HttpOnly          ← no Secure, no SameSite
X-Content-Type-Options: nosniff                      ← Spring Security's defaults are present
X-Frame-Options: DENY                                   and correct
Cache-Control: no-cache, no-store, must-revalidate
                                                     ← no Strict-Transport-Security

$ curl -D - -H "X-Forwarded-Proto: https" http://localhost:8081/login
Set-Cookie: JSESSIONID=…; Path=/; HttpOnly          ← unchanged: the header is ignored
$ curl -D - -H "X-Forwarded-Proto: https" -H "X-Forwarded-Host: 192.168.0.100" \
       http://localhost:8081/users
Location: http://localhost:8081/login                ← wrong scheme AND an address no tablet
                                                        can reach
```

`server.forward-headers-strategy` is unset, so Spring never looks at the forwarded headers and
believes every request arrived as plain HTTP from the proxy. Three consequences follow from that
one setting: no `Secure` on the session cookie, no HSTS, and redirects built with the wrong scheme
and host. nginx can paper over all three (`proxy_cookie_flags`, `add_header`, `proxy_redirect`) —
but its configuration is not in this repository, so nobody reviewing this project can confirm it,
and the admin path does not go through nginx at all.

## Two traps, if the setting is simply switched on

**`cookie.secure=true` would lock administrators out.** A browser does not send a `Secure` cookie
over `http://`. An administrator connecting directly to `http://…:8081` would log in, receive the
cookie, and arrive at the next request unauthenticated. This cannot be enabled while the panel is
served over plain HTTP — which is the real argument for fixing the transport rather than the flag.

**Forwarded headers are only as trustworthy as who can send them.** With 8081 reachable from the
plant network, anyone can set `X-Forwarded-For` themselves. Worth being precise: **this is already
true today.** Four places read that header directly — `AuthApiController`, `RequestMdcFilter`,
`IntegrationApiKeyFilter`, `WebSessionMetadataStore` — and write it into `api_sessions.ip_address`
and the audit trail. The IP in those records is forgeable now, before anything here changes.

If the setting is adopted, `native` is the safer value than `framework`: it uses Tomcat's
`RemoteIpValve`, which has a notion of trusted proxies, and that list must be narrowed to nginx's
address — its default covers the whole private range, which is the same network an attacker would
be on.

```properties
server.forward-headers-strategy=native
server.tomcat.remoteip.internal-proxies=<nginx's address, exactly>
```

## The decision, which makes most of this disappear

**Does the admin panel also go through nginx?**

- **Yes** — then one address, one certificate, one place to configure TLS. `forward-headers-strategy`
  with a narrowed proxy list, `server.servlet.session.cookie.secure=true`, `same-site=Lax`, HSTS,
  correct redirects — and **8081 can be firewalled to nginx alone**, which closes the forged-header
  problem and the bypass-the-proxy problem in the same move. This is the recommended answer.
- **No** — then the panel still has to reach HTTPS some other way, either by enabling TLS on the
  backend directly (`server.ssl.*`) or on a second nginx route. Only after that can the cookie be
  marked `Secure`. 8081 can then at best be restricted to the administrators' subnet, not closed.

Until one of those happens, the `Secure` flag is the least of that path's problems and should not
be set in isolation.

## The other half: nothing limits how often

Request rate limiting (§2) is still unbuilt, and the review gave it a sharper edge than it had.
`/api/auth/login` is `permitAll`, and the JSON body ceiling added in this same commit
(`app.http.max-anonymous-json-body-bytes`) bounds how *large* one unauthenticated request can be —
but nothing bounds **how many**. `LoginAttemptService` locks a username after five failures; it
does not slow down a caller who sends ten thousand requests naming ten thousand different
usernames, and nothing at all throttles an authenticated tablet with a valid token.

Firewalling 8081 narrows who can reach it to the plant network; it does not make the plant network
small.

## What would make it urgent

- **The panel being used from outside the plant network**, by VPN or any other route — at which
  point cleartext administrator credentials stop being a local-network risk.
- Any audit that asks how administrative access is protected in transit; "it is not" is the
  current answer.
- A second application node (§12), which forces the proxy question anyway.

## The shipped defaults are not part of this decision

The JWT secret, the database password, `CORS: *`, LDAP trusting any certificate and the bootstrap
`admin123` are a deployment step, set per site by environment variable — listed in the README's
«Before production» table and [deployment.md](deployment.md#the-settings-that-must-not-stay-as-they-ship),
and named at every boot by `ProductionReadinessRunner` (all but the bootstrap admin, which is a
database row). They are not tracked in this file.

## Where the decision stands

**As of 2026-11-13: the panel does not go through nginx yet** and is reached on 8081 directly.
The question is kept open here deliberately, to be decided later; everything above is what that
decision will need.

---

# 18. A read-only review of 2026-10-15 — fourteen findings, nine of them now fixed

*The review that produced this section changed nothing: the whole of it was read out of the code
on the commit named below. **Eight have been fixed since** — 18d, 18h and 18i on 2026-10-15, then
18a, 18c, 18e, 18f and 18g on 2026-10-17 — and their subsections here are now pointers to the
reference documents that describe the behaviour, which is the rule this file opens with. **18b,
18j, 18k, 18l and 18m are still true of the current tree**, each for a stated reason.*

Reviewed at `1437429`, a clean tree on `main`, with 1,944 tests green. The review looked at the
four authentication surfaces, the mobile submit and progress paths, the audit aspect, the panel's
pages, the reports and the templates. Three findings sharpen sections that already exist (§2,
§16, §17) and are cross-referenced rather than restated. **18l and 18m were added afterwards**,
from a second pass that asked what else could hurt a plant rather than what the code gets wrong;
18l is the most serious thing in this section.

**One claim in the first version of this section was wrong, and the correction is worth more than
the finding was.** 18i said a 10,000-row asset import paid 10,000 extra connections and SELECTs.
It pays none: that import is all inserts of a generated-id entity, and the aspect returns before
the read when the id is still null. What does pay per row is an insert of an **assigned or
composite id** entity, which reads and always finds nothing. The measured version is in
[performance.md §4f](performance.md).

**What was checked and found sound** is worth recording too, because it is the part a later
review should not pay for twice: there is no `th:utext` anywhere in the 51 templates, so the
panel has no unescaped-output surface *(no longer true since the line groups: four JSON blocks are
printed with `th:utext`, and one of them let a cell holding `</script>` break the page until
2026-12-17 — AGENTS.md #300, §62 S-14; they now go through an escaping writer)*; no repository query is built by string concatenation (the
one `+` in `AssetStatusChangeRequestRepository` joins two compile-time constants); the Excel
export writes string cells through POI, so a cell opening with `=` is text and not a formula;
`passwordHash`, `password` and `secretHash` are all in `AuditEntitySupport.MASKED_FIELDS`, which
covers every secret column the schema has; attachment keys are confined to the storage root by
`normalize()` + `startsWith()` and the MIME type is sniffed from magic bytes rather than trusted
from the upload; every `Optional.get()` in `src/main/java` is preceded by its own emptiness
check; there is not one empty `catch` block; and `LoginAttemptService` keys its map on the
username **of a user that exists** (`AppAuthenticationProvider:88`, `:98`), so an unauthenticated
caller cannot grow it — the one shape that would have made §2 urgent today. *(Changed by issue
B-06: an invented username now counts and locks like a real one, so it cannot be told apart; the
map is bounded by `app.auth.login-attempt.max-tracked` instead — security.md, «Three things a
re-audit does not need to re-derive».)*

## Priority for a production deployment

Asked directly on 2026-10-15: of everything here, what matters for a plant that is about to run
this. The honest answer begins outside this section.

**Nothing in §18 is a reason to delay a deployment that is otherwise ready.**

The shipped defaults — the JWT secret above all, then the database password, `CORS: *`, LDAP
trusting any certificate, and the bootstrap `admin123` — are **not tracked here**. They are a
deployment step, set per site by environment variable, and they are listed where an installer
reads them: the README's «Before production» table and
[deployment.md](deployment.md#the-settings-that-must-not-stay-as-they-ship).

### Outside this review, and still open

**§17's question, which only the site can answer**: does the admin panel also go through nginx?
Today it reaches 8081 over plain HTTP while the tablets get TLS, so administrator credentials and
session cookies cross the plant network in cleartext. Answering "yes" closes that, makes the
session cookie `Secure` meaningful, and lets 8081 be firewalled to nginx alone — which is also what
fixes 18b. **As of 2026-11-13 the answer is «not yet»**: the panel is reached on 8081 directly, and
the decision is kept open in §17.

Everything below is this review's own, ordered by what a plant would actually feel.

### Worth fixing before go-live, from this review

- **18d — done.** It was the one finding here that could be wrong on day one rather than wrong
  under load, and it no longer depends on the host's zone at all. Nothing to check on the host.
- **18a — done**, along with 18c, 18e, 18f and 18g. The control the 2026-10-13 review added is
  doing its job again, and the batch no longer has a head-of-queue failure mode.
- **18l — done**, and measured before and after with two instances against one database. The
  operational rule still has to be kept: one instance per database, the service stopped before
  the JAR is replaced, no manual run left pointing at the production database. What the fix
  removes is the *silent* failure, not the reason for the rule.

### Only worth doing together with the decision they belong to

- **18b** waits for §17. Setting `forward-headers-strategy` before 8081 is closed makes a forged
  header easier to supply, not harder. **Still open, and deliberately so.**
- **18h — done**, ahead of §2 rather than with it, because the fix is self-contained and the
  oracle it closes is what makes the username-keyed lockout targetable. §2 is still what bounds
  how often any of it can be asked.
- **18i — the defect is done**, and what is left is the free measurement: watch
  `hikaricp.connections.pending` on `/actuator/metrics` during the next large Excel import. If it
  stays at zero, the remaining cost is a cost rather than a risk and can stay written down.

### Housekeeping, any time, in any order

**18c**, **18g**, **18f** — each is a few lines and none of them changes what the system does
today. **18e** is also small, and is the one in this group worth doing before the fleet grows,
because its symptom (a tablet whose queue never drains) is read as a sync bug and costs a day
before anybody looks at the server. **18j** and **18k** are not fixes yet, they are measurements:
take them when the user table or the log-sheet table has grown enough for the numbers to mean
something.

## 18a. The anonymous JSON ceiling's path matching — **built**

Fixed on 2026-10-17. The filter compared the raw `getRequestURI()` to the configured paths with
`equals`, so `POST /api/auth/login;x=1` — still `permitAll`, still routed to the login handler —
was measured against the 64 MB authenticated ceiling instead of the 64 KB anonymous one.
`/api/auth/login/`, `//api/auth/login` and `/api/auth/%6Cogin` were the same bypass in three other
spellings.

It now reduces the path the way Spring's matchers do rather than enumerating spellings: each
segment cut at its first `;`, empty segments dropped, each segment percent-decoded, a malformed
escape treated as unreadable. Every reduction can only move a request to the **tighter** ceiling,
and the configured paths go through the same reduction so a property written with a trailing slash
still names its endpoint.

Where it lives now: [security.md §9](security.md), the «JSON body ceiling» row, and AGENTS.md #139
for why the raw URI was the wrong string to compare. Pinned by `JsonBodySizeLimitFilterTest` —
the four bypass spellings, the malformed escape, a configured path with a trailing slash, and the
counterweight that an authenticated path keeps its loose ceiling whatever its spelling.

**It changes nothing about §2.** A 64 KB ceiling on an unbounded number of requests is still a
ceiling on one request.
## 18b. `X-Forwarded-For` is believed, and 8081 is reachable without a proxy

Four places read the header and fall back to `getRemoteAddr()` only when it is absent —
`IntegrationApiKeyFilter:165`, `WebSessionMetadataStore:54`, `AuthApiController:75`,
`RequestMdcFilter:63` — and since V13 a fifth relies on it: device enrolment's **5 pending
requests per address** cap reads `AuthApiController.clientIp`, so from 8081 it can be bypassed by
naming a fresh address per request (§30, *Denial of enrolment*) — and nothing sets `server.forward-headers-strategy`, so Spring is not
deciding which proxies may speak for a client either.

That is sound while every caller arrives through nginx. It is not sound today, because §17
establishes that **the panel reaches 8081 directly** and that the port is not firewalled to the
proxy: any caller who can reach 8081 can name their own address in the four records above.

What that costs is exactly the control `security.md` §7 claims: "every request is recorded,
including the refusals". The row is still written; its `ip_address` is the caller's choice. The
same is true of the address on a web session and of the IP in the log line for a login.

**It is one decision with §17, not a separate fix.** Firewalling 8081 to nginx makes the header
trustworthy and `forward-headers-strategy=framework` correct in the same move; setting the
strategy *before* the port is closed only makes a forged header easier to supply. Until then the
honest statement is that these four addresses are hints, not evidence.

## 18c. The chunked-body guard and `getReader()` — **built**

Fixed on 2026-10-17. `LimitedBodyRequest` overrode `getInputStream()` only, and
`HttpServletRequestWrapper.getReader()` delegates to the wrapped request — straight past the
counter. Nothing read a body that way (Spring's JSON path and `StringHttpMessageConverter` both go
through `getBody()`, which is `getInputStream()`), so this was latent rather than exploitable. It
is closed because this class is what the next filter-level body limit will be copied from.

`getReader()` now wraps the limited stream, with the declared charset and a UTF-8 fallback for a
header a caller controls. Pinned by `JsonBodySizeLimitFilterTest`: a chunked body past the ceiling
fails through the reader, and one under it reads normally.
## 18d. The twelve-month trend's months — **built**

Fixed on 2026-10-15. `ReportWebController` passed `ZoneId.systemDefault()` into `monthlyTrend`,
so on a UTC host every month boundary of «داشبورد مدیریتی»'s trend sat 3.5 hours early: a round
raised at 02:00 Tehran on the first of a month was counted in the previous month, and for the
first 3.5 hours of each month the current month had no column at all.

It now passes `DateUtils.TEHRAN`, and that constant — made public, with the reasoning on it — is
the only place in the application that names a zone; `LogSheetGenerationService` and
`LogSheetTemplateService` read it instead of repeating the literal. `app.integration.default-zone`
stays configuration, because an integrator chooses their own zone.

Where it lives now: [reports.md §1](reports.md). Guarded by `PlantZoneIsPinnedTest` (no production
code reads the host's zone, and the zone is named exactly once) and
`ManagementReportTrendZoneTest` (the twelve windows are Tehran midnights, and the twelfth is the
current Tehran month).
## 18e. A batch's successes and one item that throws — **built**

Fixed on 2026-10-17. The transaction boundary moved from around the loop to **around the item**,
for both `POST /api/log-sheets/batch` and `POST /api/log-sheets/progress`. A thrown exception is
now that item's `ERROR` — an outcome this endpoint already returned and the deployed PWA already
parks with its message, so **no client change was needed** — and the other items commit.

The reasoning, and the invariant it rests on, are in
[jobs.md §4](jobs.md#the-mobile-sync-batch): a batch is a transport optimisation, not a unit of
work, so cross-item atomicity never had a meaning; but the propagation is `REQUIRED`, so **nothing
may wrap the call in a transaction** or the isolation silently disappears. AGENTS.md #138 records
why `REQUIRES_NEW` — the propagation that looks safer — is the wrong answer, and how the test
suite proved it.

Also recorded: one commit per item instead of one per request is a real cost, accepted with its
reasons and the thing to watch, in [performance.md §4g](performance.md).
## 18f. Two concurrent progress pushes and the `START` row — **built**

Fixed on 2026-10-17. The decision to write a round's one `START` row came from a field read a
moment before the atomic update, so two devices signed in as the same operator could both read
`started_at` as null and both append a row. `started_at` itself was never at risk.

The right to write it is now claimed by an update carrying `started_at IS NULL` beside the
ownership and status guards: whoever it returns 1 to is the first reporter, and nobody else can
be. It runs only when the caller's own read already said the round had not started, so every push
after the first costs nothing extra.

Where it lives now: [log-sheets.md §2](log-sheets.md), the action-log section. Pinned by
`LogSheetProgressSyncIntegrationTest` — the claim succeeds exactly once, and somebody who does not
hold the sheet cannot stamp its start — beside the existing end-to-end test that one round
produces one `START`.
## 18g. An empty `APP_CORS_ALLOWED_ORIGINS` — **reported, deliberately not corrected**

Handled on 2026-10-17, and the handling is a warning rather than a fix, which was the plant's
call: an empty value produces an empty allow-list, which refuses every cross-origin caller. That
is correct while the PWA is served same-origin behind nginx, and it is the behaviour a running
plant already has — so changing it would be a surprise in the one direction nobody asked for.

What it also does is strip the CORS headers from the 401, so a tablet served from another host
cannot tell an expired session from a server it cannot reach. `ProductionReadinessRunner` now says
so at **every boot**, beside the four shipped defaults it already names, which is where somebody
setting the system up will meet it.

Where it lives now: [jobs.md § Production readiness check](jobs.md). If the PWA is ever served
from another origin, set it — that is the moment this stops being a note and becomes a defect.
## 18h. The login timing oracle — **built**

Fixed on 2026-10-15. A username nobody holds now costs the same password comparison as one that
exists: `retrieveUser` compares the presented password against a dummy hash before letting the
`UsernameNotFoundException` through, and logs that it did. A **deactivated** account pays the same
comparison in the same place — Spring's `preAuthenticationChecks` refuses it before
`additionalAuthenticationChecks` is reached, so the `isActive` guard in there is dead code
(AGENTS.md #136), and left alone a deactivated account would have become the only fast answer
left, which is the same oracle one account at a time.

The dummy hash is encoded through the configured `PasswordEncoder` at startup rather than written
as a literal, so it carries whatever cost that encoder is set to. The comparison's result is read
rather than discarded, because a comparison whose outcome is unused is one a compiler may remove.
A **locked** account still discloses itself, deliberately: it is told how long it has to wait.

Where it lives now: [security.md §9](security.md), the «Login timing» row. Pinned by
`AppAuthenticationProviderAuthTest` — the absent username, the deactivated account, and that a
username on its way into a log line cannot forge a second line.

**This does not close §2.** The oracle is gone; what is still missing is any bound on how often
the endpoint may be asked.
## 18i. The audit trail's second connection — **built, in the part that was a defect**

Fixed on 2026-10-15, and the finding was partly wrong — see the correction above.

**The defect**: an exception inside the pre-change read came out of the aspect as *the caller's*
exception, so a connection the pool could not supply turned a supervisor pressing save into an
error page, over an audit row nobody had asked for. The capture is now wrapped; the write
proceeds, a WARN names the entity type and id, and **no audit row is written** — not a row
missing its previous values, because an UPDATE recorded as a CREATE is a confident falsehood in
the one table whose purpose is to be evidence (`PriorState.unknown()` is deliberately distinct
from `PriorState.create()`).

**The deadlock risk is now bounded** rather than eliminated: `app.audit.snapshot.max-concurrent`
(4) caps how many of these reads hold a second connection at once, and
`app.audit.snapshot.wait-ms` (5 s) bounds the wait before one gives its audit row up. Unbounded,
every connection in the pool could be held by a request waiting for a second one.

**The second connection itself stays, by construction.** The committed row cannot be read from
the current persistence context — after an auto-flush, the managed instance, Hibernate's
`loadedState` and the row this transaction can see all hold the new values — so only a second
transaction can answer the question. Every way of removing the read trades correctness for cost,
and that trade is refused; the alternative of holding one entity manager for the whole
transaction was also refused, because a connection held for the length of a long import is worse
for the pool than many short borrows.

**What remains open is a measurement, not a fix**: `hikaricp.connections.pending` on
`/actuator/metrics` during a large import. If it stays at zero, this is a cost and not a risk.

Where it lives now: [jobs.md § The pre-change read](jobs.md) and
[performance.md §4f](performance.md). Pinned by `RepositoryAuditAspectSnapshotTest`.
## 18j. `/operational-units` loads every user, on every render, into the page

`OperationalUnitWebController:65` calls `userService.findAll()` and `:94` turns the whole result
into `userPickerItems`, which the template inlines. The page needs two things from it — names for
the supervisor and operator columns of the rows on *this* page, and the picker's options — and
takes the whole user table for both, as hydrated entities.

Every other picker in the panel does the opposite: `/options/assets`, `/options/locations`,
`/options/plant-systems`, `/options/main-functions` and `/options/operational-units` search
remotely as the administrator types (`remote-select.js`, `remote-multi-select.js`). This is the
one page left that answers "which users exist" by sending all of them.

At a few hundred users it is invisible, which is why it has survived; it is linear in the user
table forever, in query time, in heap, and in the HTML the browser parses before first paint —
and §3d of `performance.md` is the record of what that last one costs when it grows unnoticed.
The page is already in the measured table at **5 scans / 4 rows**, so the scan count is not the
problem; the row count behind one of those scans is.

## 18k. The landing page is the one page never measured

`DashboardController` issues seven unscoped `count(*)` queries — locations, asset classes, assets,
log sheets, sub-functions, users, operational units (`DashboardController:28` onwards) — and `/`
is absent from `performance.md` §2, which measures every other list page in the panel.

Six of the seven count master data, which is bounded by the plant. The seventh counts
`log_sheets`, which grows by ~3,650 rows a year and is never pruned, and an unqualified
`count(*)` in PostgreSQL reads every visible row, or every index entry, each time. At a decade of
history that is tens of thousands of rows per page view, which is still milliseconds — the point
is that the number is unknown and the page is the one everybody lands on.

The counts are also plant-wide for a unit-scoped viewer, which is the same decision as
`security.md` §F1 and is accepted there; it is noted here only so a later reader does not read
this section as disagreeing with it.

## One more thing this review found, which is not a finding

`api_sessions` has **no retention of any kind**: no purge job, no `deleteBy…`, nothing. One row
is written per mobile login and kept forever. `audit_log` got a nightly purge in the 2026-10-13
commit and `api_key_usage` has had one since V3, so this is the last of the three append-only
operational tables without one. At fifty tablets and three shifts it grows by roughly 55,000 rows
a year, every lookup goes through `uk_api_sessions_jti`, and the admin page pages in the database
— so there is nothing to fix today, and the number is small enough that a purge would be
housekeeping rather than relief. It is recorded so that the next person who asks "which tables
grow without bound" gets the complete answer: this one, `log_sheet_action_log` and
`log_sheet_entry_revisions`, and the last two are business history and are supposed to.

## 18l. A second instance generating every round twice — **built**

Fixed on 2026-10-17, and this one was **observed before it was fixed** rather than reasoned about.

**The measurement.** Two instances against one database, a template pushed sixty hours overdue
with `APP_SCHEDULER_LOG_SHEET_MAX_BACKFILL=60` so their ticks overlap for certain, occurrences
compared by intersecting what each instance logged:

| | occurrences generated by each | the same occurrence in both | sheets per occurrence |
|---|---|---|---|
| before the fix | 20 and 20 | **all 20** — ids interleaved 89, 90, 91, 92 … | two |
| after the fix | 60 and 60 | all 60 | **one**, plus one WARN |

After the fix both instances still do the work — nothing coordinates them up front — and the
loser's transaction rolls back every round it created, sixty of them in the measured run. What
reaches the log is one line, at WARN, naming the template and saying that more than one instance
is running.

**The mechanism** is the tick's last statement: `advanceCursorIfUnchanged(id, cursorWhenRead,
boundary, now)`, a conditional `UPDATE` whose row count decides whether this tick's work stands.
`runScheduled` is already one transaction per template with generation inside it, so a row count
of 0 becomes `TemplateCursorMovedException` and the rounds disappear with the rollback. No lock,
no migration, no schema change — and the cursor comparison is null-safe for a template whose
schedule has never run.

**It also closed an unnoticed lost update.** The tick receives a detached template, so
`templateRepository.save(template)` was a `merge` that wrote every column back from a snapshot
seconds old — reverting any edit made to the same template while the tick ran. The replacement
writes two columns.

**The one mistake that would have been catastrophic** is comparing against the advanced boundary
instead of the cursor as read: every tick would lose its own race, every transaction would roll
back, and no round would ever be raised again — silently, because losing is only a WARN.
`LogSheetGenerationServiceTest.theCompareAndSetUsesTheCursorAsItWasRead` exists for exactly that,
beside a test that the template is never saved wholesale any more, and
`ExplicitTemplateAssetIntegrationTest` pins the SQL's own semantics (one winner, the null-cursor
case, a mismatched expectation changing nothing).

Where it lives now: [jobs.md § What a second instance does](jobs.md) and
[deployment.md](deployment.md). **The operational rule has not changed** — one instance per
database, the service stopped before the JAR is replaced, no manual run left pointing at the
production database. Everything else a second instance does is still unguarded; this fixes the
one failure that was both silent and wrong.
## 18m. Attachment bytes are buffered in heap, not streamed

The README's heap advice used to justify a small heap partly on the grounds that "attachment
bytes stream to and from disk rather than being buffered in memory". They do not:
`AttachmentStorageService.store(String, byte[], String)` takes the whole file as a `byte[]`,
`read` is `Files.readAllBytes`, and `AttachmentController.download` returns
`ResponseEntity<byte[]>` — so an upload holds the entire file in heap once and a download holds
it twice while the response is written.

**The number the README gives was right and the reason was wrong**, which is the more dangerous
combination: with the shipped ceilings (25 MB per file, 20 MB video, 50 MB multipart request) ten
concurrent video downloads are a few hundred megabytes of short-lived garbage and `-Xmx2g`
absorbs it without noticing. The sentence is corrected, and the arithmetic now sits beside the
`-Xmx` table so that **raising `APP_ATTACHMENTS_MAX_VIDEO_BYTES` is visibly a heap decision**.

**The download half is built** (issue B-15, 2026-11-22): `AttachmentStorageService.resource`
returns a `FileSystemResource` after `resolveWithinRoot`, both download routes return it, and Spring
streams it and answers `Range` with `206`. What follows is about uploads only.

Streaming uploads is the unbuilt part, and it is deliberately unbuilt: `store` hashes the content
(`sha256Hex`) and sniffs its magic bytes before writing, and `AttachmentService` compares that
hash against existing rows to de-duplicate — all of which want the bytes in hand. Streaming would
mean writing to a temporary file first and hashing as it goes, which is a real change to the
upload path for no benefit at the current ceilings.

### What would make it urgent

- **A ceiling raised past about 50 MB**, or a media type added that is larger by nature.
- **Heap cut below 2 GB** on a host that also serves attachments — the two decisions are now
  linked in the README, which is the point.
- Sustained concurrent downloads of large video, which would show as GC pressure rather than as
  an error: watch `jvm.gc.pause` and `jvm.memory.used` on `/actuator/metrics` before concluding
  anything from a report of "the panel feels slow".

## 18n. A wrong HTTP method answers 302 live, and 405 in the suite

Found on 2026-10-17 by running the application rather than the tests, which is the only way this
class of defect is ever found here.

```
PUT /api/log-sheets/batch   with a valid bearer token
  → HTTP/1.1 302          Allow: POST
GET /error
  → HTTP/1.1 302          Set-Cookie: JSESSIONID=…
```

The `Allow: POST` header is the tell: Spring **did** detect the method mismatch and **did** set
405. What happens next is the container's ERROR dispatch to `/error`, which re-enters the security
chains — and `/error` is not permitted on the web chain, so the final answer to the caller is a
redirect to `/login`. `ApiExceptionHandler` never sees the exception, because a method mismatch is
thrown before any handler method is selected and a controller-scoped advice has no controller to
apply to.

**Why the suite says otherwise.** `ApiClientErrorStatusIntegrationTest` asserts
`isMethodNotAllowed()` and passes: MockMvc does not perform the ERROR dispatch at all, so it sees
the 405 that the live caller never gets. Same family as gotchas #16 and #119 — the things that are
only true in a container.

**What it costs today: nothing the PWA can reach.** It never sends a method an endpoint does not
have. A caller that did would follow the redirect and parse an HTML login page as JSON, which
reads as a server fault rather than as "wrong method" — so this is worth fixing before any third
party is told to call `/api/**` by hand.

**Why it was not fixed on the spot.** The fix is to let the error dispatch through — permitting
`/error` on the API and integration chains, or handling it outside security — and that changes the
final response of *every* failing request in the application. Immediately before a production
update, with five other findings in the same commit, that is the wrong trade. It is small and
self-contained once it is the only thing in a commit.

### What would make it urgent

- **Any third-party integrator calling `/integration/**` or `/api/**` by hand**, which is exactly
  who sends a wrong method.
- A PWA change that starts using a method an endpoint does not have — the symptom would be an
  unparseable response, not a 405.

## What would make this section urgent

- **18a and 18b both become live the moment the panel or 8081 is reachable from outside the
  plant network** — the same trigger §17 already carries.
- **18i's remaining measurement matters when a second writer arrives**: a second application node
  (§12), an importer pool above 1, or any audited write added to the mobile path.
- **18l and 18m each have their own trigger list**, above, because neither is a defect in the
  code as written: one is an invariant the installation has to hold, the other is arithmetic that
  changes when a ceiling does.
- **18j matters at a few thousand users**, which this plant is not.

What is left here is cheap to fix and none of it is urgent today, which is exactly why it is
written down rather than done in passing: 18b needs §17's answer first, and 18e needs a decision
about where a batch's failure boundary belongs. Neither should be settled by whoever happens to be
in the file next.

---

# 19. Running more than one instance — Kubernetes, or any N-node deployment

**Nothing here is built, and the application is deliberately single-instance today**
([deployment.md](deployment.md) says where that rule is kept). This section is the inventory for
the day somebody wants N replicas: what actually blocks it, what is already ready, and the
cheapest shape that works. Read out of the code on 2026-10-17 — §12 and §14 each name three
blockers in passing, and that list turned out to be neither complete nor still accurate.

The question here is **horizontal scale of one service**, which is a much smaller question than
splitting into several (§14, declined). Nothing below needs a rewrite; most of it is a volume and
a second Deployment.

## 19a. The import subsystem is destructive under N pods, not merely wasteful

This is the one to read first, because it is the only one that **loses data an operator produced**
and because neither §12 nor §14 mentions it.

`ImportJobRecoveryRunner` is an `ApplicationRunner`, so it runs on **every boot of every pod**,
and `ImportJobService.recoverStaleRunningJobs()` does two things:

```java
for (ImportJob job : importJobRepository.findByStatus(RUNNING)) {
    job.setStatus(FAILED);
    job.setErrorMessage("Import interrupted by server restart.");
    importJobRepository.save(job);
    fileStorageService.deleteQuietly(job.getFilePath());   // the uploaded file is gone
}
for (ImportJob job : importJobRepository.findByStatus(PENDING)) { /* re-queued */ }
```

With one instance this is exactly right: the only way a `RUNNING` row can exist at boot is that
the process died mid-import, so the job is dead and its file is rubbish. **With N pods the premise
is false.** A pod starting — a rolling update, a crash loop, a scale-up, anything Kubernetes does
routinely — marks the import that another pod is *actively running* as failed and **deletes the
uploaded file underneath it**. The administrator sees "Import interrupted by server restart" for
an import nobody restarted, and the file they uploaded is gone.

The `PENDING` half is milder but still wrong: every starting pod re-queues the same pending jobs,
and `ImportJobRunner.run` guards with `if (job.getStatus() != PENDING) return`, which is a read
rather than a claim — two pods can both see `PENDING` and both run the file.

**What it needs**: an owner. Either the single worker pod of §19f (which makes the premise true
again, because then there really is only one importer), or a claim — `UPDATE import_jobs SET
status = 'RUNNING', owner = :instanceId WHERE id = :id AND status = 'PENDING'` with the row count
as the decision, plus an instance identity so recovery only touches rows this instance owns.

## 19b. Three stores on the pod's local disk

*Since 2026-12-08 attachments can live in S3 (§61 C), the template guides became reference documents (V60, `app.reference-documents.storage-dir`), and since 2026-12-12 [§63](#one-storage-path) moves all three through one `BlobStore`: with `app.storage.type=s3` none of them is on local disk, which removes three of the multi-instance blockers below. What follows is the original inventory.*

```properties
app.attachments.storage-dir=./data/attachments
app.import.storage-path=./data/imports
app.template-guides.storage-dir=./data/template-guides
```

§12 sees the first one. All three break the same way: a file written by pod A does not exist for
pod B, while the row that names it is in a database both can see. A photograph uploaded through
one pod and requested through another is a 404 against a reading that says there is a photo; an
Excel file uploaded to one pod cannot be read by another pod's importer; a template guide is
downloadable from one third of the fleet.

The orphan sweep is worse than a 404, because it **acts** on a partial view: it walks the storage
root it can see and deletes files no row references. A pod that can see one third of the files
concludes the other two thirds are orphans. The 24-hour grace window
(`app.attachments.sweep.grace-hours`) buys time, not safety.

**What it needs**: one shared store before the second pod exists. A `ReadWriteMany` volume is the
smallest change and keeps every path in the code as it is; §12 is the other answer, with its costs
already weighed there.

## 19c. In-JVM state, where each pod has its own copy

| Where | What breaks with N pods |
|---|---|
| `SessionRegistryImpl` + `maximumSessions(1)` | "One browser per user" becomes per-JVM: with three pods a user holds three sessions and none expires the others |
| the panel's HTTP session (`server.servlet.session.persistent=false`) | without sticky routing, the next request lands on a pod that has never seen the session and redirects to `/login` |
| `LoginAttemptService` (a `ConcurrentHashMap`) | the five-failure lock becomes **5×N**: five pods, twenty-five guesses before a username locks — and §2 bounds nothing |
| `WebSessionMetadataStore` | `/web-sessions` lists the sessions of whichever pod answered |
| `AttachmentSweepService`, `AuditRetentionService` (progress in an `AtomicReference`) | a sweep started on one pod shows no progress to an administrator whose next request goes elsewhere |
| `ImportJobCancellationRegistry` | "cancel this import" reaches a pod that is not running it and does nothing |

**What it needs**: Spring Session (Redis or JDBC) for the panel — or sticky routing as a stopgap —
and a shared store for the throttle, or an explicit decision to accept 5×N. The two sweep
progress views are cosmetic and are solved for free by §19f.

## 19d. The scheduled jobs, and which are already safe

The status is mixed now, which is why the "five unguarded scheduled jobs" of §12 is out of date:

| Job | With N pods |
|---|---|
| **log sheet generation** | **safe since 2026-10-17** — the cursor compare-and-set of §18l; the loser's rounds roll back and it logs one WARN |
| **expiry** | safe by construction: a conditional `UPDATE`, so N passes equal one |
| **import watchdog** | safe by construction: `failStaleRunningJobs(cutoff)` is a conditional `UPDATE`, and a live job's heartbeat keeps it out of the cutoff |
| audit purge, integration-usage purge, attachment sweep (three nightly crons) | **wasteful, not wrong**: idempotent deletes, run N times. The sweep also walks the whole store N times, which matters once the store is shared and large |
| alarm evaluation, alarm webhooks, requests to other systems, excuses of whole units (added since; checked 2026-12-26) | **safe**: each claims its rows with `FOR UPDATE SKIP LOCKED` |
| the views of SQL reports (added since) | safe: built under an advisory lock of the database |
| `ImportJobRecoveryRunner` (startup, not `@Scheduled`) | **destructive** — see §19a, unchanged on 2026-12-26 |

So the job category costs one decision rather than a fix for each. Two limits are per instance as well: how many
Word files are built at once (`PrintService`) and how many SQL reports run at once (`ReportRunner`).

## 19e. What is already ready, and is worth knowing before anybody estimates this

- **Mobile authentication needs no shared session state.** A JWT carries only *who*; the `jti` is
  checked against `api_sessions` and the roles are read from the database **on every request**, so
  any pod can serve any tablet with no stickiness and no replication. This is usually the biggest
  blocker in a migration like this, and it is already absent.
- **"One active mobile session per user" is enforced in the database**, by
  `ux_api_sessions_one_active` plus `pg_advisory_xact_lock` in `ApiSessionService` — a lock at the
  database, so it is already cluster-wide. (Its browser-side twin, in §19c, is not.)
- **The health probes Kubernetes wants already exist**: `/actuator/health/readiness` includes the
  database, `/actuator/health/liveness` does not, and both are public.
- **Static assets are content-hashed and served from the jar**, identical on every pod, with
  nothing to purge on a rollout.
- **Flyway is safe to start concurrently**: it locks its own history table, so one pod migrates
  and the others wait.

## 19f. The shape that removes most of the work

```
Deployment  api     replicas: N   — @Scheduled off, import executor off
Deployment  worker  replicas: 1   — the schedulers and the importer
```

Two properties that **do not exist yet** (`app.scheduler.enabled`, `app.import.worker.enabled`, or
a Spring profile doing the same) and the whole of §19a and §19d disappears: there is exactly one
importer again, so recovery's premise is true, and the crons run once. No `ShedLock`, no leader
election, no new infrastructure. If the worker ever has to scale too, *that* is when distributed
locking earns its keep.

## 19g. Configuration that has to change, none of it a blocker

- **Logs.** `app.log.path` writes rotating files to the pod's ephemeral disk. The `json-logs`
  profile already exists; turn it on and send everything to stdout.
- **`X-Forwarded-For` stops being optional.** Behind an Ingress, §18b is no longer a deferred
  finding: `server.forward-headers-strategy=framework` with the Ingress as the trusted proxy, and
  direct access to pods closed. It is the same decision §17 is waiting for, with the Ingress in
  nginx's place.
- **Connection pool arithmetic.** `maximum-pool-size` is **per pod**, and every audited write
  briefly takes a second connection (§18i). Five pods is fifty-plus connections against
  PostgreSQL's `max_connections`; either size it deliberately or put PgBouncer in front.
- **Rolling updates make the schema a contract.** With one instance the service stops and starts,
  so a migration can change anything. With N pods, old and new code are live together for the
  length of a rollout, which means expand-then-contract migrations — add the column, ship the
  code, drop the old column in a later release.

## 19h. The order, if it is ever wanted

1. **One shared store** for the three directories (§19b).
2. **The worker split** (§19f) — which also settles §19a and §19d.
3. Spring Session plus a decision about the login throttle (§19c).
4. `forward-headers-strategy` and closing direct pod access (§19g).
5. Connection-pool arithmetic (§19g).
6. JSON logs to stdout (§19g).

**Only 1 and 2 are mandatory**, and they are mandatory because without them the failures are
silent: a missing file behind a reading that says there is one, and an import killed by a pod
restart somewhere else. Steps 3 to 6 are configuration and arithmetic, and their failures
announce themselves.

## What would make it urgent

- **A second plant, or a second site served by one deployment** — the only requirement that
  actually argues for N instances rather than a larger one. At ~50 concurrent users and the
  measured headroom in [performance.md §2](performance.md), the current box is not the limit.
- **An availability requirement that survives a restart.** Today a restart is a full outage of a
  few seconds and nobody has asked for better; that ask is what buys the whole of §19.
- **A move to Kubernetes for operational reasons** — someone else running the platform, wanting
  one deployment model for everything — which is a legitimate reason that has nothing to do with
  load, and which makes §19a the first thing to fix rather than the last.

---

# 20. Per-asset parameters and warning/danger bands

*Raised as: "every pump may have its own ampere range — the band belongs to the asset, not to
the class."*

**Status: designed and being built.** This section is the reasoning and the measurements, kept
because the numbers are what chose the design and re-deriving them later would be expensive.

## What the model does today

| Fact | Where |
|---|---|
| A field definition belongs to **a class**, and nothing finer | `field_definitions.class_id`, [schema.md](schema.md) |
| Bands live in `field_definitions.validation` as `{"warning":{min,max},"danger":{min,max}}` | `FieldValidationSupport` |
| A sheet freezes the schema at generation into `log_sheets.field_definitions_snapshot` | [log-sheets.md](log-sheets.md) |
| Every resolution path keys on **`classId`** | `LogSheetFieldDefinitionsService`, `EntrySeverityEvaluator.definitionsFor` |
| The PWA keys on it too — `own.filter(fd => fd.classId === entry.classId)` | PWA `utils/sheetFieldDefinitions.ts` |
| `max_severity` is written **only** by `EntrySeverityEvaluator.apply`, server-side | `LogSheetService:468` (mobile merge), `:1127` (web fill) |

The last row is what makes a staged rollout safe: the client never sends severity and the server
never trusts a client-sent `classId`, so a PWA that does not yet understand per-asset bands
produces **correct stored data** and merely paints the wrong colour on the tablet.

## The measurements that chose the design

Taken from the operational database on 2026-10-21.

| Measure | Value |
|---|---|
| Assets | **10,900** — Steam Trap 6,671, Electric Motor 2,627, Pumps 1,555, others 47 |
| Classes carrying any field definition | **Pumps only** (11 fields) |
| Distinct `asset_name` among pumps | **507**, for 1,555 pumps |
| Names covering exactly one pump | **162** |
| Entries per generated sheet | **47**, on every one of 158 sheets |
| Distinct asset types within one sheet | **22** |
| Snapshot cost | 440 KB logical / 126 KB stored for 158 sheets → **~253 bytes per field definition** |
| Whole database | 53 MB |
| `server.compression` | unset when this was measured, so the bundle went uncompressed unless nginx stood in front; **on since 2026-12-22** |

All eight numeric pump fields also carry the same placeholder band, `-100..100`, with `danger`
identical to `warning` — the bands have never been real, which is why this was raised.

## Why "a private class per asset" was considered and rejected

It is seductive because it needs **no PWA change at all**: give the asset its own one-member
sub-class, point `asset_entries.class_id` at it, and every existing `classId` lookup — server
and client — keeps working untouched.

The measurements kill it:

| Design | Snapshot rows for one 47-entry sheet | JSON |
|---|---|---|
| Today (one class) | 11 | **2.9 KB** |
| A sub-class per asset *type* (22 per sheet) | 242 | 63 KB |
| A private class per *asset* (47) | 517 | **135 KB** |
| Per-asset **delta** (1–2 overridden fields each) | — | **~11 KB** |

The snapshot is stored on every sheet **and** sent in every bundle fetch (compressed
since 2026-12-22), so 135 KB of JSON is built, stored and parsed per fetch per tablet. The 12× is bought entirely by duplication:
47 near-identical copies of the same 11 definitions differing in two numbers.

Two further costs, independent of bytes:

- **A class is a type.** 10,900 type rows describing 10,900 individuals is a modelling error, and
  it is the kind that spreads — every join, report and dropdown that means "kind of equipment"
  silently starts meaning "individual machine".
- Two dropdowns load the class table unpaginated — `AssetEntryWebController:67` and
  `LogSheetTemplateWebController:57` — and would render ten thousand `<option>` elements.

**And sub-classes do not collapse the problem either.** 507 distinct pump names for 1,555 pumps,
162 of them covering a single pump, with 22 distinct types inside each 47-entry sheet. Grouping
by type saves roughly 2× over per-asset, not the order of magnitude that would make it the
answer. Sub-classes remain worth having for the genuine groups (`WATER PUMP` ×21, `Corrosion
Inhibitor Injection Pumps` ×20, seven names with 12 each) — they are simply not the mechanism
for per-asset bands.

## The design

Three parts. The first needs no PWA change; the third does, and is backward compatible.

### a. One-level sub-classes

```sql
ALTER TABLE asset_classes ADD COLUMN parent_id BIGINT REFERENCES asset_classes(id);
```

A sub-class inherits its parent's fields and overrides them **by `field_key`**. One level only:
a class with a parent may not itself be a parent. An asset points at the leaf through the
existing `class_id`, so `entry.classId` is the sub-class and the snapshot's `classId` filter —
server and PWA — keeps working with no change.

Selecting a class in a template must reach its sub-classes:

```sql
WHERE a.class_id IN (SELECT id FROM asset_classes WHERE id = :classId OR parent_id = :classId)
```

Six queries in `AssetEntryRepository` carry the old equality. No denormalised `root_class_id` is
needed, because the depth is capped at one and the table is tiny.

### b. Per-asset overrides, on the asset

```sql
ALTER TABLE asset_entries ADD COLUMN field_source    VARCHAR(16) NOT NULL DEFAULT 'INHERIT';
ALTER TABLE asset_entries ADD COLUMN field_overrides JSONB;
```

| `field_source` | Fields come from | Bands come from | A new field on the class |
|---|---|---|---|
| `INHERIT` | class / sub-class | class / sub-class | reaches this asset |
| `RANGES_ONLY` | class / sub-class | `field_overrides` | **reaches this asset** |
| `FULL` | `field_overrides` | `field_overrides` | does **not** reach it |

`RANGES_ONLY` is the common case and the one that stays correct over time. `FULL` is a deliberate
detachment and must be visible as one in the UI, because the failure is silent: an engineer adds
a field to the class, forty pumps get it and three do not.

A JSONB column rather than a child table, because the overrides are always read as a whole for
one asset and never queried individually; the `AssetEntry` row is already loaded at generation,
so resolution costs no extra query, and deletion cascades for free.

### c. The snapshot carries a delta

```
log_sheets.field_definitions_snapshot   unchanged — class/sub-class definitions, once
log_sheets.field_overrides_snapshot     new — { assetId: { fieldKey: { warning, danger } } }
```

Resolution still happens **once, at generation**, so the "frozen at generation" guarantee that
makes historical data trustworthy is untouched.

The PWA merges the override onto the definition it already resolves. Five small changes:
`utils/sheetFieldDefinitions.ts` (the merge), `pages/LogSheetFillPage.tsx` (two call sites),
`utils/formDataValidation.ts`, `services/storage/restoreArchivedWork.ts`, and the `LogSheet`
type. A PWA that does not yet have them ignores an unknown key and shows class bands, while the
server keeps computing severity correctly — see the first table.

## The trap that would have shipped silently

`LogSheetGenerationService:121` captures the snapshot from **`template.getClassId()`**, while
`:299` writes **`asset.getClassId()`** onto the entry. The moment sub-classes exist those are
different values, the PWA's `fd.classId === entry.classId` filter matches nothing, and the
operator gets an **empty form** — no error, no log line. The `EXPLICIT` branch eight lines above
already does the right thing and says why in its comment; the `SCOPE` branch has to do the same.

## What was deliberately not done

- **No `root_class_id`.** One level makes the subquery cheap and avoids a cascade on every asset
  when a class's parent changes.
- **No private classes**, for the reasons above.
- **No override of `options`, `label`, `unit` or `data_type` in `RANGES_ONLY`.** Only the two
  bands. Anything else is a different field, and that is what `FULL` is for.

## An unrelated finding, worth taking anyway

**Done on 2026-12-22.** `server.compression` was unset, so everything the application sent without nginx in
front went uncompressed. It is on for HTML, JSON, CSS, JavaScript and SVG over 2 KB
([performance.md](performance.md), «Compressed pages»).

---

# 21. Editing a scoped template's asset list, which converts it to explicit

*Raised as: "after the scope has resolved its assets, let the admin add or remove one — and then
the template is no longer scope-based."*

**Status: designed and being built.**

## What the model does today

| Fact | Where |
|---|---|
| `log_sheet_templates.asset_selection_mode` is already `SCOPE` \| `EXPLICIT` | [schema.md](schema.md) |
| An `EXPLICIT` template's assets live in `log_sheet_template_assets`, composite PK `(template_id, asset_id)` | [schema.md](schema.md) |
| In `EXPLICIT` mode `scope_type`, `scope_id` and `class_id` are all null | README |
| A `SCOPE` template **re-resolves every run**, so new equipment joins the round by itself | [log-sheets.md](log-sheets.md) |
| The resolved preview already exists | `log-sheet-template-assets-preview.html`, `ScopedAssetPreviewRow` |
| `log_sheet_template_assets.asset_id` is `ON DELETE RESTRICT` | `MasterDataDeleteService.assertDeletableAssetEntry` |

So the destination state, its table, its mode flag and the preview screen all exist. What is
missing is the one-way door between them.

## The conversion

One transaction:

```
INSERT the edited list        → log_sheet_template_assets
asset_selection_mode          = EXPLICIT
scope_type = scope_id = class_id = NULL
```

## What it costs the operator, and why the UI must say so

**The template stops following the plant.** That is the entire difference between the two modes,
and it is invisible afterwards: a `SCOPE` template on "all pumps in Unit 4" picks up a pump
installed next month, and the converted one never will. The confirmation has to say this in
those words, not as "this will convert the template".

**Assets in the frozen list can no longer be hard-deleted** — `RESTRICT` on `asset_id`, reported
by `MasterDataDeleteService`. That is correct behaviour, but it is a new restriction appearing
on assets that had none, so the message has to name the template.

## The decision that was left open

**Converting back to `SCOPE` discards the hand-picked list**, and there is no way to tell which
removals were deliberate. The build offers conversion in one direction only; going back means
editing the scope fields, which is an existing screen, and the hand-picked rows are deleted at
that point with a confirmation of their own.

## Why this is not simply "edit the generated sheet instead"

A generated sheet's entries are already frozen and already editable through the custom-sheet
path. This is about the **template**: the admin wants the next round, and every round after it,
to carry the corrected list. Editing one sheet fixes one day.

---

# 22. Forms that are not a log sheet — sheet-level questions, scheduled patrols, and ad-hoc reports

*Raised as three separate asks that turn out to be one: "a log sheet needs a few questions of
its own, not per asset"; "security should get a scheduled round to go and look at something";
and "HSE needs to file a violation whenever they see one, with a form builder."*

**Status: designed, nothing built.** Two of the three need almost no new model, and saying which
is most of the value here.

**Build (a) generally and the three become one and a half.** Let the sheet-level questions hang
off a custom sheet as well as a template, and let a sheet have **no assets at all**, and
"a scheduled form with no equipment in it" is an ordinary log sheet — which is (b) finished and
most of (c) too. The scheduling, assignment, offline sync, attachments and reporting are then
all inherited rather than rebuilt. §a says what that costs; the short answer is one relaxed
guard and one changed predicate, because the zero-asset case is already half-handled.

## The fact that reorganises all three

**`asset_classes` + `field_definitions` is already a form builder.** [schema.md](schema.md) says
so in as many words — *"This is the form schema, and it is data, not code"*. Field type, unit,
required, order, select options, warning and danger bands, and per-option severity are all
defined through the admin panel without a deployment, and since V5 they resolve through a
three-layer chain with per-asset overrides.

So none of these three asks needs a form builder. What two of them need is a **carrier** for a
form that is not "one asset inside one round", and the third needs nothing at all.

---

## a. A question that belongs to the round, not to an asset

*"Were all the pipes checked?"* — asked once per sheet, not once per pump.

### Generalise it, and (b) disappears with it

The ask arrived as "a template's sheets need a few questions of their own". **Do not build it
that narrowly.** Two widenings cost almost nothing and change what the feature is:

1. **A custom (template-less) sheet gets them too**, so the definitions may hang off either the
   template or the sheet.
2. **The assets become optional**, so a sheet may be *nothing but* questions.

Together those make "a scheduled form with no equipment in it" an ordinary log sheet — a
questionnaire, a shift handover, a security patrol's closing checklist — carried by the
scheduling, assignment, offline sync, attachment and reporting machinery that already exists.
Built narrowly, each of those comes back later as its own request.

**And most of the zero-asset case is already handled**, which is the part that makes this cheap:

| | Where | State |
|---|---|---|
| A generated sheet that resolved to **no assets** | `LogSheetGenerationService:129` | **already handled** — it still freezes the template's class schema so "an empty round renders the form it was meant to carry rather than nothing at all" |
| Progress maths on an empty round | `LogSheetProgressSummary.percent()` | **already guarded** — *"0 when the sheet has no assets — never a division by zero in a template"* |
| A **custom** sheet with no assets | `CustomLogSheetService:81` | **refused**: `"Select at least one asset for the custom log sheet."` — one guard to relax |
| `isComplete()` | `LogSheetProgressSummary` | `total > 0 && filled >= total` — **a questions-only sheet is never complete.** This is the one piece of logic that must actually change |

### What the model does today

| Fact | Where |
|---|---|
| A field definition belongs to an **asset class**, and an answer to an **entry** | `field_definitions.class_id`, `log_sheet_entries.form_data` |
| A sheet freezes its schema at generation | `log_sheets.field_definitions_snapshot` |
| `log_sheets.notes` is the only sheet-level text, and it is **free text, web only** | [log-sheets.md](log-sheets.md) |
| A per-template child table already exists as a pattern | `log_sheet_template_guides` (groundwork only) |

### The shape — the same three parts, one level up

| | Per asset, today | Per sheet, new |
|---|---|---|
| The questions | `field_definitions.class_id` | **`log_sheet_template_fields`** — the columns of `field_definitions`, owned by a template *or* a sheet |
| Frozen at generation | `log_sheets.field_definitions_snapshot` | **`log_sheets.sheet_field_definitions_snapshot`** |
| The answers | `log_sheet_entries.form_data` | **`log_sheets.sheet_form_data`** |
| Optionally, severity | `max_severity` / `breached_fields` | `sheet_max_severity` / `sheet_breached_fields` |

`FieldValidationSupport`, `FormDataValidationSupport`, `FieldDefinitionSnapshot` and the PWA's
`DynamicClassForm` then work **untouched** — only their input comes from somewhere else.
`FormDataValidationSupport.validateFilledEntry(Map, List<FieldDefinition>)` already takes a bare
map and a bare list; nothing about it is entry-specific.

### Four decisions to take before any code

| | If yes | If no |
|---|---|---|
| **Required blocks completion** | three write paths validate, **and the release order becomes critical** — see below | display and storage only; roughly half the work |
| **Custom sheets too** | the owner is `(template_id ¦ log_sheet_id)`, not just `template_id` | one column, but the generalisation above is lost |
| **Sheet severity feeds the exceptions report** | two more columns and a change to that report's query | two fewer columns |
| **Where in the operator's flow** | — | **the end, before submit.** "Were all the pipes checked" is only answerable once they have been |

A sensible first phase: **required = no, custom sheets = yes, severity = no.** The second is
what makes the feature general; the first is what makes it safe to ship in any order.

### The steps

**1. Migration.** A new `log_sheet_template_fields` mirroring `field_definitions` — `field_key`,
`label`, `data_type`, `unit`, `required`, `validation` JSONB, `sort_order`, `version`, `deleted`
— with a **non-partial** `UNIQUE (owner, lower(field_key))` for the reason in §23, plus
`log_sheets.sheet_field_definitions_snapshot` and `sheet_form_data`, both nullable so every
existing sheet stays byte-identical. One permission row for the new editor page, granted
*derived from an existing template-edit grant* so duplicated roles inherit it.

**2. Backend.** A `LogSheetTemplateField` entity and repository; two JSONB columns on
`LogSheet`; capture into the snapshot in `LogSheetGenerationService` (reusing
`FieldDefinitionSnapshot.from`); a `resolveSheetFields(sheet)` in
`LogSheetFieldDefinitionsService` that prefers the snapshot and falls back to the owner.

**3. The three write paths, and all three must be touched** — missing one leaves a defect
visible only through one channel:

| Path | `LogSheetService` | Does what |
|---|---|---|
| mobile submit | `:279` merge, `:373` validation | reads `sheetFormData`, validates required |
| web fill | `:1024` | the same, from the browser form |
| progress push | `:668` | stores the draft, **without** the required check — the round is not finished |

**4. The mobile contract, and a piece of luck.** Downward there is **nothing to do**:
`LogSheetBundleDto.sheet` serialises the whole `LogSheet` entity, so the two new columns reach
the device with no DTO change at all. Upward it is one additive field, `sheetFormData`, on
`LogSheetDto`.

**5. Web panel.** A `/log-sheet-templates/{id}/fields` page that is a copy of
`AssetClassWebController.fields` and `field-definitions.html`; the same editor on the custom
sheet; the form itself at the **end** of `log-sheet-fill.html`; the answers in the header of
`log-sheet-detail.html`.

**6. PWA.** The two fields on its LogSheet type, a Dexie version bump, and one
`DynamicClassForm` at the end of the round. The component does not change.

**7. Relax the zero-asset guards.** `CustomLogSheetService:81`, and `isComplete()` so that a
sheet with no assets but answered questions can finish.

### Two shapes rejected

**A synthetic "sheet asset".** Tempting because it needs no new table: give every sheet one
extra entry whose class holds the round-level questions. It breaks
`ux_asset_entries_active_sub_function`, appears in NFC matching, appears in the silent-asset
report, and adds one to the N-of-M counter. Every report that counts assets would count a
fabricated one, which is the category of defect [performance.md](performance.md) and
[reports.md](reports.md) exist to prevent.

**Reusing `notes`.** Free text: no validation, no required-ness, no reporting. It cannot answer
"in what fraction of rounds was this yes", which is the reason the question is being asked.

### The rollout constraint, which is the part that bites

The bundle key is additive and an older PWA ignores it — **and then never answers a required
question, so the server refuses the completion and the operator is stuck in the field.**
Ship the client first, or gate required-ness behind a date, or make nothing required in the
first release. This is not hypothetical: the per-asset band feature was safe to ship in either
order precisely because nothing about it was required, and this one is not that.

## b. A scheduled patrol for security

**This is a log sheet. It probably needs nothing new at all.**

| What security wants | What already does it |
|---|---|
| Every night at 02:00, go and look | a scheduled template |
| Only the security team sees it | `operational_unit_id` + assignment |
| Scan at each point | the NFC tag, which **belongs to the position, not the equipment** |
| A few questions per point | an asset class and its fields |
| Offline, with photographs | the bundle and the attachment subsystem |
| Chase what was not done | the existing reports |

The point worth knowing: `AssetNfcSupport.effectiveNfcTag` falls back to the **sub-function's**
tag when the asset carries none. So "north gate" or "extinguisher, corridor 3" is registered as
a position with a tag, and scanning works without anything being modelled as equipment.

The only gap is a question attached to no point — *"was the visitor log complete?"* — and that
is **(a)** above.

So: **(a) plus registering the patrol points, and the scheduled case is finished.** Try this
before building anything in (c); it may be the whole requirement.

And with §a built *generally*, a patrol does not even need points: a scheduled template with no
assets and a list of questions is a round the security team picks up, walks, and submits like
any other. Register positions when there is something to scan at; do not invent equipment to
hang a question on.

---

## c. An ad-hoc report — a violation, a hazard, an observation

> **§38 is the first concrete user of this carrier** — a defect seen in passing, raised as a
> maintenance notification — and **§39** is the platform it belongs to, with the form-type
> settings and the boundary with the CMMS, HSE and the ERP.
>
> **Built, and not in this shape (V29–V32).** The carrier exists. What shipped is a sibling
> `form_fields` table (the cheaper alternative named below, not a polymorphic
> `field_definitions`), `form_submissions` in `DRAFT` / `SUBMITTED` / `APPROVED` / `VOIDED`
> (not `NEW` → `TRIAGED` → `CLOSED`), and attachments owned by a nullable `form_submission_id`
> with a check that exactly one of the log sheet and the form filing is set (not
> `owner_type` / `owner_id`). The filing unit is a unit the reporter may operate and that the
> form allows; `subject_unit_id` is a copy of that unit, not a second unit the reporter need
> not belong to. The field list freezes on the first save. The paragraphs below are the design
> that was weighed. The behaviour is in [schema.md](schema.md) and [security.md](security.md).

> **Read §a first.** A questions-only log sheet — custom, no assets — is already most of a
> form: a named set of validated questions, filled offline, synced, attachable, reportable. If
> the observation can be *raised by a supervisor as a one-off sheet*, that is the whole feature
> and nothing below is needed.
>
> What §a does **not** give you, and these are the real content of this section:
>
> | | Relieved by §a? |
> |---|---|
> | Attachments on a sheet-level answer | **partly.** `attachments.log_sheet_id NOT NULL` is satisfied by a sheet; `attachments.asset_id NOT NULL` is not, and a photo attached to a round-level question has no asset |
> | **Anyone** can file one, not only the responsible unit | **no** — a log sheet is scoped and assigned by definition |
> | A flow that starts **outside** a round, from anywhere in the app | **no** |
>
> So the question to settle before building any of this is narrow: *must the observer be able
> to start it themselves?* If yes, continue reading. If a supervisor raising a custom sheet is
> acceptable, stop — §a is the answer and it is a fraction of the work.

If it is genuinely needed, something new is — but it is **one table, not an engine**.

### Why it cannot be a log sheet

A log sheet is scheduled, scoped, assigned and asset-bound. An observation is none of those:
nobody scheduled it, nobody was assigned it, it may concern no asset, and the observer starts
it. Forcing it in breaks generation, the claim/assign lifecycle, the not-null `asset_id` on an
entry, and the silent-asset report.

### One definition, two carriers

```
field definition  (owner made polymorphic)
        │
        ├── scheduled carrier →  log_sheets         (exists)
        └── ad-hoc carrier    →  form_submissions   (new)
```

Make `field_definitions` polymorphic in its owner — `owner_type` + `owner_id` instead of
`class_id` — with three owners: `ASSET_CLASS` (today), `TEMPLATE` (a above), `FORM`. One editor,
one validator, one renderer, three uses.

**The cost is real and should be said plainly:** `class_id` is `NOT NULL` and a lot of code
assumes it is populated. The cheaper alternative is a sibling `form_fields` table with the same
columns and two editors — and two editors of the same thing drift. The PWA's `merge` and `added`
paths were exactly that, and a threshold key reached one and not the other until it was found by
a user. Prefer the polymorphic owner; budget the migration honestly.

### `form_submissions`

Take the columns from `nfc_fault_reports`, which is already this shape and has worked:

```
client_action_id UNIQUE   idempotency — a retry from a tablet makes no duplicate
local_id                  the device's own id
source                    WEB / MOBILE
status                    NEW → TRIAGED → CLOSED
reported_by_user_id
operational_unit_id       for routing, NOT for ownership — see below
created_at / synced_at    device time vs server time
form_data        JSONB    the answers
form_snapshot    JSONB    the schema they were answered against — mandatory, see below
asset_id         NULL     when it concerns a machine
sub_function_id  NULL     ...or a position
```

### The three things that actually block it

**1. Attachments, which is the largest piece.**

```sql
attachments.log_sheet_id  BIGINT NOT NULL
attachments.asset_id      BIGINT NOT NULL
attachments.field_key     VARCHAR NOT NULL
```

A photograph of a violation has no log sheet and may have no asset. Both columns have to become
nullable behind an `owner_type`/`owner_id`, which also touches the orphan sweep, the access
checks and the storage-key scheme. This is more work than the submissions table itself. A first
release without attachments is possible and close to useless — nobody acts on a hazard report
with no picture.

**2. The access rule is unlike every other one in this system.** Everything else is "the user
sees these units". But **the reporter need not belong to the responsible unit** — anyone can see
a hazard and must be able to file it. `visibleUnitIds()` does not answer this. Two rules are
needed: *what I filed* and *my unit's queue*. Decide it before the first query is written;
changing it later means rewriting all of them.

**3. The PWA needs a new record type, not a new sync engine.** The outbox, Dexie, session and
conflict handling all exist. What is new is a UI flow that starts outside a round — a "file an
observation" action reachable from anywhere, rather than from inside a sheet.

### Two rules the form builder inherits, both learned the hard way

**Every submission freezes its own schema.** `form_snapshot` is not optional. Without it,
editing a form rewrites history — the exact reason `field_definitions_snapshot` exists.

**A field key is immutable once anything has been submitted against it.** A form builder invites
a user to invent a key and then regret it. Renaming one is a seven-column data migration
([AGENTS.md](../AGENTS.md) #157): when it was done through the panel alone, **1,201 readings
were orphaned in silence** and V6 was written to recover them. For a new builder, either lock
the key after first use or ship the full rewrite with it. The third option — allow it for now —
is what produced that migration.

---

## Suggested order

1. **(a) sheet-level questions.** Lowest risk, and it completes (b).
2. **Register the patrol points as tagged sub-functions.** No code; testable today.
3. **If 1 and 2 cover security, stop here.** They may well cover all of it, which would leave
   (c) needed only for HSE — a far clearer scope than "forms for every department".
4. Only then: polymorphic field owner → `form_submissions` → polymorphic attachments → PWA.

Step 3 is the one to take seriously. §14 of this file declined splitting the system into
services for the same reason: an abstraction built before the second real user of it is a
guess, and this one has a cheap way to find out.

---

# 23. Disabling a field instead of deleting it — **built**

*Raised as: "a field of a class, a sub-class or an asset should be switchable off and on rather
than removed — it should still render on sheets that already carry it, and still appear in the
reports wherever a value was recorded for it."*

**Status: built.** Kept here because the reasoning behind two of the decisions is the kind that
gets re-opened: why the unique index stays non-partial, and why a hard delete still exists.

The reference documentation is [schema.md](schema.md) (`field_definitions.deleted`),
[security.md](security.md) (the V7 permission) and [reports.md §7](reports.md) (what a report
does with a retired parameter). §5 covers what is still *not* built in the same area.

## The shape it took

Half of it already existed, which was most of the point. `field_definitions.deleted` had been
in the schema since V1, eight backend readers and the PWA had always honoured it, and **nothing
had ever written it** — so removing a parameter from the panel was a real `DELETE`. Wiring up
the write half was the whole feature.

| Layer | How it is switched off |
|---|---|
| Class | `POST /asset-classes/{classId}/fields/{fieldId}/state?disabled=true` sets `deleted` |
| Sub-class | the same endpoint — a sub-class *is* a class. Switching its own row off means "stop overriding", so the parent's row is inherited again; the page lists both so that is visible |
| Asset | already existed: `"removed": true` in `field_overrides` (`FULL` only). What changed is that the row's bands and definition are now stored **beside** the flag, so unticking it restores the asset's own configuration instead of silently adopting the class's |

And the behaviour that was asked for:

| Where | A disabled parameter |
|---|---|
| A new sheet | not offered — it is not captured into the snapshot the sheet freezes |
| A sheet raised while it was on | still renders and still re-validates. No code needed: the snapshot already froze it |
| A sheet open on a tablet right now | unaffected, same reason — an operator mid-round does not lose a field under them |
| The PWA | **no change at all**. A disabled parameter never reaches a bundle, and the client already filtered on `deleted` for the rows it stores |
| The per-asset report and chart | shown wherever a value was recorded, marked «غیرفعال» |
| Severity already stored on an entry | untouched — `max_severity` was computed at submit and is not recomputed |

## The index must stay as it is

```sql
CREATE UNIQUE INDEX ux_field_definitions_class_key_lower
    ON field_definitions (class_id, lower(field_key));   -- NOT partial
```

With a soft delete the key stays taken, and **that is correct — do not add `WHERE NOT
deleted`.** A partial index would allow two definitions of one key, one disabled and one new,
and a stored reading would then belong to neither in particular. The key would stop being an
identity and become a label, which is exactly the failure [AGENTS.md](../AGENTS.md) #157 and
migration V6 were written to recover from.

The practical consequence: after disabling, a parameter with that key cannot be *created*
again — it must be **re-enabled**. That is the behaviour to want.

## Why a real delete still exists

A typo created and removed in the same minute does not deserve a tombstone. The hard delete is
kept for a parameter **nothing refers to**, and refused otherwise —
`FieldDefinitionRepository.isFieldKeyReferenced`, over `log_sheet_entries.form_data`,
`log_sheet_entry_revisions.form_data` and `asset_entries.field_overrides`, scoped to the class
*and its sub-classes* (a parent's parameter is inherited, so its readings carry the sub-class's
id — asking about the parent alone answers "unreferenced" for a parameter with a thousand
readings).

A sheet's frozen `field_definitions_snapshot` deliberately does **not** count. That sheet
renders from its own copy and never reads the row, so deleting it cannot affect the sheet — and
counting it would block the one case the hard delete exists for.

## What it cost, measured against what was predicted

| Predicted | Actual |
|---|---|
| Migration: none | **V7 — one permission row.** The column needed nothing; the *endpoint* needed a permission, because in this codebase an endpoint with no row in `permissions` cannot be granted or audited |
| Backend: `deleteField` becomes disable-or-delete, an enable endpoint, the report stops filtering | as predicted, plus `AssetFieldResolver.resolveIncludingDisabled` — the report needed a *resolution*, not just an unfiltered read, because a parameter can be switched off at three different layers |
| Class field page: status column, action, greyed rows | as predicted, plus the sub-class page listing what its parent switched off — otherwise an inherited parameter goes silently missing from an inheritance that is supposed to be automatic |
| PWA: none | **none**, confirmed by test rather than by inspection |

## The payoff that was predicted, and is now available

Re-create `Audio` and `Video` on the Pumps class **as disabled parameters**. The three orphaned
attachment readings on the operational database reattach to a definition immediately — matching
is by key — leave the orphan list, and are never offered on a new round. No migration, no data
touched.

---

# 24. Sheet-level fields, and a log sheet with no assets — **built, every phase**

*Raised as: "every log sheet — raised from a template or custom — should be able to carry a few
fields of its own beside the assets, required or optional. And a sheet may have no asset at all:
an inspection of a location that is nothing but a few questions."*

> **Status — all five phases are built.** **A** (the editor), **B** (freeze, answers, their own
> save, revisions) and **C** (the tablet) shipped with `V9`; **D** (a sheet with no assets) and
> **E** (the integration record) shipped with `V10`. The behaviour lives in
> [log-sheets.md](log-sheets.md#the-rounds-own-questions),
> [schema.md](schema.md#log_sheet_fields) and [security.md](security.md), and the device half in
> the PWA's own docs. What remains below is the reasoning, kept because several of these
> decisions will otherwise be re-opened — not a list of work.
>
> **This block said "D and E open" for longer than it was true**, while `AssetSelectionMode.NONE`
> was already being read by the generator, the bundle, the template service and the custom-sheet
> service, `IntegrationLogSheetDetail.sheetForm` was already published, and both halves had
> tests (`AssetLessRoundIntegrationTest`, `IntegrationApiIntegrationTest`). CLAUDE.md and
> `log-sheets.md` were correct throughout; only this heading lagged. It is the exact failure
> CLAUDE.md's standing rule exists to prevent, and it is worth noting here rather than quietly
> correcting, because a *roadmap* that overstates what is left is read as a to-do list and costs
> somebody a day rediscovering that the work is done. **Phase D in particular is not merely
> built but has since been corrected twice** — `V12` fixed the `scan_mode` backfill that `V11`
> got wrong for asset-less rounds (AGENTS.md #170), and the device now derives "nothing to scan"
> from the entries rather than trusting the column.
>
> **What phase C actually cost, against what this section predicted:**
>
> | Predicted | Actual |
> |---|---|
> | Downward: nothing | **as predicted** — the bundle serialises the sheet entity, so both columns already travelled. One declaration on the client's DTO was all it took to copy them onto the stored row |
> | Upward: one additive field | **as predicted**, on both the submit payload and the progress push |
> | "a Dexie version bump" | **wrong, and the PWA's own type file says why**: `fieldDefinitions`, `fieldOverridesSnapshot` and `progressSyncStatus` are all plain non-indexed properties and none needed one. Neither did these three |
> | — | **A push that carries only round-level answers was refused as `NO_CHANGE`.** The predicate read `entries` alone, so a round answered before any asset was touched — which is the natural order for «آیا همه لوله‌ها بازدید شد؟» — reported nothing and was told everything was fine. Fixed on both sides: the server's `NO_CHANGE` branch and the device's pending-progress filter |
> | — | **The answers needed a merge rule, and it is the entry rule one level up.** `sheetFormLocallyEditedAt`, stamped by the save, is the only thing that can tell an answer this device gave from one it was sent — the two are identical after any sync. Both predicates over the data were already tried at entry level and both lost readings |
>
> Four things were decided while building, and are worth not re-opening:
>
> - **`LogSheetRevisionService` is its own class**, not extra methods on
>   `LogSheetEntryRevisionService` as the plan below suggested. Each writes exactly one table, and
>   a service named `...EntryRevisionService` that also wrote sheet rows would be a name that
>   lies to everything injecting it. The rules are shared; the code is not.
> - **`fill-field-input :: field` now takes `(field, fname, current, assetId)`**, with a thin
>   `forEntry(field, entry)` wrapper for the per-asset call. That is finding 4's `namePrefix`,
>   taken one step further so the control knows nothing about entries at all — which is what let
>   the round-level form reuse 200 lines of per-type markup instead of copying them.
> - **The field editor's JavaScript moved to `static/js/field-editor.js`**, shared by both
>   editors. Two copies of the option-severity logic would drift the first time either was fixed;
>   `FieldDataTypes` exists because exactly that happened to the type list.
> - **A custom sheet's own questions resolve live, with no snapshot.** They belong to that one
>   round, so nothing can change under it — freezing would protect against a danger that cannot
>   arise. The editor page for them is not built: the schema and the resolver support
>   `log_sheet_id` as an owner, and nothing writes it yet.
>
> And one finding that only a live run produced: **Thymeleaf calls a non-null empty string
> true**, so `th:if="${q.unit}"` printed a bare «()» after every question with no unit. AGENTS.md
> #162. The suite was green at the time.

**This is §22a, widened exactly as §22a itself asks to be widened, and carried to the point where
somebody can start.** §22a holds the design, the two rejected shapes, the four decisions and the
rollout constraint, and none of that is repeated here — read it first. What follows is the
execution plan, plus **ten things reading the code turned up that §22a does not name.** Two of
them change the shape of the work, and one is the difference between "one relaxed guard" and a
new enum value threaded through nine places. The requirement has since grown by two items — a
save button for the sheet's own fields, and revisions of them — which have a subsection of their
own below; the second needs two columns that do not exist (finding 11).

## What reading the code added to §22a

### 1. There is no way to save a template with no assets — and relaxing one guard does not get you one

§22a names `CustomLogSheetService:81` as the guard to relax. It is one of **three**, and the
template side is not a guard at all but a missing mode:

| Path | What refuses an asset-less sheet | Where |
|---|---|---|
| Custom sheet | `"Select at least one asset for the custom log sheet."` | `CustomLogSheetService:81` |
| `EXPLICIT` template | `"Select at least one asset for the log sheet template."` | `LogSheetTemplateService.validateExplicitAssets` |
| `SCOPE` template | `scope_type`, `scope_id` **and** `class_id` are each required | `LogSheetTemplateService.validateRequiredFields` |

A `SCOPE` template therefore always *means* "the assets of this class in this place". It can
resolve to zero by accident, never by intent — and the next person to register a pump in that
location turns a questionnaire into a 40-asset round with nobody having edited anything. That is
not a sheet with no assets; it is a sheet whose emptiness is a coincidence.

**So the model needs a third `AssetSelectionMode` — `NONE`** ("this round has no equipment in
it"), beside `SCOPE` and `EXPLICIT`. It is a small enum with a precise blast radius, which is the
good news: eight files name `AssetSelectionMode` today.

| Where | What `NONE` needs |
|---|---|
| `AssetSelectionMode` | the value, and its sentence in the class comment |
| `LogSheetTemplateService.validateRequiredFields` | return early, as `EXPLICIT` does — no scope, no class, no assets |
| `LogSheetTemplateService.assertAssetCountWithinLimit` | count 0 (`countAssetsInScope` already returns 0 for a null scope) |
| `LogSheetGenerationService.resolveScopedAssets` | `List.of()`, before the scope branch |
| `LogSheetGenerationService.buildScopeSummary` | `null`, as for `EXPLICIT` |
| `ReferenceLabelService.templateAssetSourceLabel` | a Persian label — «بدون دارایی (فقط پرسش‌ها)» |
| `LogSheetBundleService.resolveSubFunctionIds` | finding 7 — this one is not cosmetic |
| `LogSheetTemplateWebController` + `fragments/log-sheet-template-form.html` | the third option, and hiding the scope/class/asset pickers under it |
| `ExcelExportService` | the mode appears in the template export |

Leaving `NONE` out and letting an `EXPLICIT` template carry an empty list would work for exactly
one release, and then nothing in the panel could tell "I meant no assets" from "somebody deleted
the last one".

### 2. `complete()` is cosmetic, and nothing in the completion path counts assets

§22a says `isComplete()` is "the one piece of logic that must actually change". The method is
`LogSheetProgressSummary.complete()`, and it has **one caller in the whole tree** — a CSS class on
the progress bar in `fragments/log-sheet-progress.html` — inside a branch that is not even
rendered when `total == 0`. Nothing is gated on it.

What actually decides whether a round may finish is `LogSheetRepository.submitIfStillCompletable`
(status, deadline, assignee) and `requireOpenSheetForWeb`. Neither looks at how many entries
exist. **The server can already complete a zero-entry sheet**: `prepopulateEntries` returns early
on an empty list, `foreignAssetMessage` returns null, and `validateSubmittedFormData` and
`validateWebFormData` both iterate an empty list without complaint. The progress cell already
prints «—» rather than a 0% bar.

That moves the risk, which is why it is worth stating: the zero-asset half of this feature is
**not a lifecycle change**. It is a template mode, three refusals, one tablet screen, and the
questions themselves.

### 3. The tablet refuses to submit a sheet with no entries, and blames the network

Three render guards in the PWA's `src/pages/LogSheetFillPage.tsx`:

| Line | Today | With a questions-only sheet |
|---|---|---|
| 1477 | `entries.length === 0` renders «هیچ Asset ای برای این کار یافت نشد… باید آنلاین باشید» | **a lie** — nothing failed to load |
| 1327 | the submit button renders only when `entries.length > 0` | **the round cannot be submitted at all** |
| 1316 | the progress line, same condition | merely missing |

`canSubmitLogSheet` has no asset-count condition, so this is three JSX conditions rather than a
lifecycle change on the device either. But until they change, a questions-only sheet is an
unsubmittable screen that blames the network — the worst available failure, because the
operator's next action is to go and find signal.

The condition they should test is "is there anything on this round to answer":
`entries.length > 0 || sheetFields.length > 0`. The «not found» message must keep its current
meaning and fire only when the sheet is supposed to have assets.

### 4. The web fill form's parameter names cannot carry a sheet-level field

`LogSheetWebController.parseEntryValues` takes every request parameter starting `fd_`, then splits
at **the first `_` after index 3** into `entryId` and `fieldKey`. An input named `fd_sheet_Pipes`
parses as entry id `"sheet"`, field key `"Pipes"`, and is then silently dropped by
`applyWebEntryValues` because no entry has that id.

So the sheet-level form needs:

- **its own parameter prefix** — `sfd_<fieldKey>` — and its own parser beside `parseEntryValues`;
- **its own "was submitted" marker**, the twin of `ENTRY_SUBMITTED_MARKER`. Without it a cleared
  sheet-level field is indistinguishable from a form that did not carry the section, and clearing
  an answer stops working — which is the whole reason `fd_submitted_<id>` exists;
- **a variant of `fill-field-input.html :: field(field, entry)`.** It builds the input name as
  `'fd_' + ${entry.id} + '_' + ${field.key}`, so it cannot render a field that has no entry.
  Either add a `namePrefix` parameter and pass it from both call sites, or add a second fragment —
  the first is better, because two copies of 235 lines of per-type input markup is exactly the
  drift that produced the `image`-field retype bug `FieldDataTypes` was written to end.

### 5. `validateFilledEntry` is the wrong validator for the sheet-level form

`FormDataValidationSupport.validateFilledEntry` returns **no issues at all** when the map holds no
answers — deliberately, so a blank asset on a 40-asset round is allowed. Call it for the
sheet-level answers and a required sheet-level question **never fires**: the one case it exists
for is the one case it skips.

The sheet-level path must call `FormDataValidationSupport.validate(map, defs)` directly. It is
public, already takes a bare map and a bare list, and nothing in it is entry-specific. This is the
most likely silent defect in the feature, and the test for it is worth writing before the code.

### 6. `retainKnownKeys` must be reused, not re-implemented

The same class's `retainKnownKeys` drops unknown keys and **normalises attachment and location
values to their canonical shape**, so what is stored does not depend on which client wrote it. Its
empty-schema rule matters here: *"an empty schema means no fields are allowed (not accept
anything)"* — so a sheet whose owner defines no questions stores `{}`, never whatever the client
sent. Route `sheet_form_data` through it with the sheet-level definitions, and through
`answeredOnly` after it, exactly as the entry path does.

### 7. An asset-less sheet ships a pointless hierarchy slice to every tablet

`LogSheetBundleService.resolveSubFunctionIds` falls back to
`hierarchyService.subFunctionIdsInScope(template.scopeType, template.scopeId)` when no asset on the
sheet has a sub-function — a deliberate kindness so *accidentally* empty rounds still render
hierarchy labels. For a sheet that is asset-less **by design** that fallback is the whole scope's
sub-functions, with their main functions, systems and every location ancestor, fetched and
serialised on **every bundle fetch, from every tablet, on every sync**. A `LOCATION`-scoped
template would carry a large part of the plant to a round that shows none of it.

`NONE` templates have no scope, so the fallback is naturally empty for them — one more reason the
mode is worth having rather than reusing `EXPLICIT` with an empty list. Make it explicit anyway:
skip the fallback when the sheet's selection mode is `NONE`.

### 8. Severity is not free — `EntrySeverityEvaluator.apply` mutates an entry

§22a's revised text is right that `FieldValidationSupport`, `FormDataValidationSupport` and
`FieldDefinitionSnapshot` are untouched. `EntrySeverityEvaluator` is **not** in that list and
should not be: every overload takes a `LogSheetEntry`, writes `maxSeverity` / `breachedFields`
onto it, and narrows the definitions by `entry.getClassId()` — which a sheet-level field does not
have.

If sheet-level severity is ever turned on, extract a pure core —
`evaluate(Map<String,Object>, Collection<FieldDefinition>) -> (severity, breachedKeys)` — and have
the existing entry overloads delegate to it. Do **not** add a second evaluation path: that class's
own comment says it is the only place `max_severity` may be computed, and the reason is that a
second path once judged every `select` field as fine, and the silence reached the exceptions
report and every external poller.

Which is the argument for the recommended first phase: **severity off.**

### 9. Two readers would not see the answers, and one of them is the point of recording them

| Reader | Today | What it needs |
|---|---|---|
| `ExcelExportService.exportLogSheets` | eight columns, none of them `form_data` | nothing — the sheet export has never carried readings |
| `IntegrationLogSheetDetail` | per-entry `formData`, `maxSeverity`, `entrySource` | **a sheet-level `formData`**, or a questions-only round publishes to an external system as a finished sheet with nothing in it |

The integration gap is the kind this project treats as a defect rather than a limitation: a
consumer polling finished rounds receives a round whose entire content is missing, with no error.
It is additive on a record that is already versioned by being additive, so it is cheap — but it
must be in the same release, or an external system's first encounter with the feature is a silent
blank.

### 10. An `image` question at sheet level cannot store its photo

```sql
attachments.log_sheet_id BIGINT NOT NULL   -- satisfied by the sheet
attachments.asset_id     BIGINT NOT NULL   -- NOT satisfied: there is no asset
attachments.field_key    VARCHAR NOT NULL  -- satisfied
```

The same obstacle §22c names, and it lands here the moment somebody picks `image` for a
round-level question. Making `asset_id` nullable behind an owner discriminator touches the orphan
sweep, the per-field count ceiling, the access checks and the storage-key scheme — more work than
everything else in this section put together.

**Phase 1 therefore restricts the sheet-level `data_type` list to the six non-attachment types** —
`number`, `text`, `select`, `multiselect`, `checkbox`, `textarea` — enforced in the editor and
again on write. `location` is safe to add (it stores a coordinate in JSON and needs no attachment
row; the PWA's capture control already exists). A dropdown is not a boundary: `FieldDataTypes`
has `isValid` for exactly this reason, and the sheet-level list needs its own.

## The decisions, with a recommendation each

§22a lists four. These are those four plus the two the findings add.

| Decision | Recommended | Why |
|---|---|---|
| Owner | **template *or* sheet** | the generalisation §22a argues for; one nullable column pair instead of one column |
| Asset-less sheets | **yes, via `AssetSelectionMode.NONE`** | finding 1; without it the feature is "a few extra questions", not "a form" |
| Required blocks completion | **no, in phase 1** | §22a's rollout constraint: required-ness is what makes client-first ordering mandatory, and it can be switched on in a later release at no extra cost |
| Sheet-level severity | **no** | finding 8 — two columns and a refactor of the one class that must stay single-path |
| Attachment types at sheet level | **no** | finding 10 — a bigger feature wearing this one's clothes |
| Where in the operator's flow | **the end, before submit** | §22a, unchanged — and for an asset-less sheet it is the whole screen |

That shape is additive everywhere, blocks nothing, and can ship client-first or server-first.

## Saving them on their own, and keeping what a correction replaced

*Added to the requirement after the first pass: "the sheet's own fields should have their own save
button, the way each asset already does, and earlier versions of them should be kept the way an
asset's readings are."*

Both are the right shape, and both follow a precedent in this codebase closely enough that the
work is mostly naming. What is **not** free is attribution, and that is finding 11 below.

### The save button: one endpoint, no new permission

The per-asset precedent is `POST /log-sheets/{id}/entries/{entryId}/draft`
(`LogSheetWebController.saveEntryDraft`), and it is worth copying detail for detail:

| What it does | The sheet-level twin |
|---|---|
| `@PreAuthorize("hasAuthority('POST:/log-sheets/{id}/complete')")` — **reuses** the complete authority rather than minting one | the same. Whoever may fill the sheet may save part of it; a new permission row would have to be granted everywhere the old one already is (AGENTS.md #9 on reusing a parent authority for a draft) |
| Verifies the entry belongs to **this** sheet, because otherwise the path id decides access while the entry id decides what is written | not applicable — there is one sheet-level form per sheet, and the path id *is* the subject. One less way to get it wrong |
| Narrows the request to that one entry, whatever else it carries | narrows to the `sfd_` parameters, ignoring any `fd_` ones that arrive |
| `saveDraftFromWeb(id, justThisEntry, null)` — `notes = null` because the dialog does not show them | `saveSheetFormFromWeb(id, values)`, for the same reason and with the same shape |
| Returns `fragments/fill-entry-summary :: summaryFromModel` — the server re-renders, the browser never formats a value | a `fill-sheet-form-summary :: summaryFromModel` beside it, delegating to `form-data-display :: tableAll` exactly as that one does |

So: `POST /log-sheets/{id}/sheet-form/draft`, and the client side is already built. `log-sheet-fill.js`
has `postFields(url, params)` — the one that is deliberately **not** `AppCsrf.postJson` because the
endpoint answers with HTML, and that reproduces the `redirect: 'manual'` guard so an expired
session cannot be swapped in as a login page. Point a second save button at it, swap the returned
fragment by `outerHTML`, and re-run `AppAttachments.initGalleries` on the swapped node if
attachments ever reach sheet level (they do not in phase 1 — finding 10).

**One behaviour to carry deliberately:** `saveEntryDraft` goes through `saveDraftFromWeb`, which
stamps `draft_saved_at`, `draft_saved_by_user_id` and `draft_source = WEB` **on the sheet**. The
sheet-level save must stamp those too — a draft is a draft whichever half of the form produced it,
and the supervisor's progress view reads exactly those three columns.

### Revisions: a sibling table, not a nullable foreign key

`log_sheet_entry_revisions` is the precedent and it is append-only, holds the **old** value, and
writes **nothing** on a first fill — *"what keeps this table proportional to corrections rather
than to readings"*. All three properties carry over unchanged.

The only real decision is where the rows live:

| | |
|---|---|
| **A new `log_sheet_revisions` table** (recommended) | `log_sheet_id NOT NULL`, no entry and no asset column. The thing worth sharing — the renderer — **is already shared and already owner-agnostic**: `form-data-display :: tableRevision(formData, fieldDefs, attachmentsById, logSheetId, attachmentSnapshot)` takes a bare map and a bare definition list, not an entry |
| Making `log_sheet_entry_revisions.log_sheet_entry_id` nullable | a smaller migration, and then every existing query has to say which kind of row it means. `findForSheetByEntryId` **groups by that id**, so sheet-level rows would land under a null key in a map the detail page reads by entry id; `idx_lser_entry` and the `ON DELETE CASCADE` both key off it too |
| A JSONB array of past values on `log_sheets` | **no.** Somebody will propose it because it needs no table: it rewrites a hot row on every correction, cannot be indexed, grows the row without bound, and makes "the history of this answer" a thing only application code can read |

§22c argues for a polymorphic owner on `field_definitions` because the alternative is **two
editors of the same thing**, and two editors drift. There is no editor here: there is one writer
and one renderer, and the renderer is already the same one. So the argument does not transfer, and
the sibling table is the cheaper correct answer.

`LogSheetEntryRevisionService` gains a sibling method rather than a second service —
`recordSupersededSheetValue(sheet, actorUserId, source, supersededAt)` — so its class comment
stays true: one writer, called from every path that mutates the values. Called **before** the
mutation, while the sheet still holds what it is about to lose, and gated on the same
`formDataChanged` boolean that decides re-attribution, exactly as `applyWebEntryValues` does
(AGENTS.md #20: a value whose authorship moves without a history row, and a row written for a save
that changed nothing, are each a lie of their own kind).

`attachment_snapshot` is **omitted** from the new table, because phase 1 has no attachment types at
sheet level (finding 10). If they ever arrive it is one nullable JSONB column and the same
`snapshotAttachments` helper, which already takes a bare `form_data` map.

### 11. The sheet has nowhere to record who answered its own questions

This is the one thing the request needs that does not exist yet, and it is invisible until the
history panel is built and reads blank.

An entry carries three columns the revision row copies: `filled_by_user_id`, `updated_at` and
`entry_source` — *"who had recorded the replaced value"*, when they recorded it, and how. A sheet
carries none of them for its own answers. What it does carry is `draft_saved_by_user_id`,
`draft_saved_at` and `draft_source` — and **those are about the sheet's last draft save of
anything**, written by `saveDraftFromWeb` on every per-asset dialog confirmation and by every
tablet progress push.

Reusing them would attribute a sheet-level answer to whoever last saved **any asset on the round**.
That is precisely the wrong attribution `V4` was written to repair: *"attribution standing over a
value nobody could see any more"*. So the sheet needs its own two, beside `sheet_form_data`:

```sql
sheet_form_filled_by_user_id   -- who answered the sheet's own questions
sheet_form_updated_at          -- when they did, in the same clock their surface uses
```

A third, a source (`WEB` / `MOBILE`), is worth having for the same reason `draft_source` was added
once the column had two writers — and the sheet-level form will have two from the day phase C
ships. `entry_source`'s `PWA_NFC` / `PWA_MANUAL` distinction is meaningless here: nobody scans a
tag to answer a round-level question, which is also why the revision table's
`ck_lser_entry_source` has no counterpart in the new one.

### 12. Four write paths now, not three

§24's step 3 lists three paths that must store the answers. Each of them must **also** record the
superseded value and move the attribution, and the per-asset save makes a fourth entry point:

| Path | Records a revision? | Note |
|---|---|---|
| web — the sheet-level save button | **yes** | the new endpoint above |
| web — full complete | **yes** | `completeFromWeb` already routes through the same apply method; keep it that way rather than validating in two places |
| mobile submit | **yes** | beside `mergeMobileEntryUpdates`, not inside it — that method is per entry |
| mobile progress push | **yes** | a correction made in the field is still a correction. The required check stays off here; the history does not |

The symmetry is the point: an operator who answers a round-level question, syncs, changes their
mind and syncs again has made a correction, and if only the web path records it the history will be
complete for supervisors and empty for the field — which is the half that matters.

### Where the history is read

The detail page already loads every revision for a sheet in **one** query
(`revisionsByEntryId`, `LogSheetEntryRevisionService.findForSheetByEntryId`) rather than one per
asset. The sheet-level history is a single list, so it is **one more query, not one more N+1** —
`findForSheet(logSheetId)` returning rows in id order, rendered in the sheet header beside the
answers through the same `tableRevision` fragment the per-asset panel uses.

On the fill page it belongs **collapsed**, like the per-asset history: an operator filling a round
needs the current answers, and a supervisor correcting one needs to know what they are replacing.

## Migration `V9` — as shipped

**`V1`–`V8` are in the tree; which of them a given installation has run is
`flyway_schema_history`'s answer.** This is the next new one.

```sql
-- 1. The questions: the columns of field_definitions, with a polymorphic owner.
CREATE TABLE log_sheet_fields (
    id            BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    template_id   BIGINT REFERENCES log_sheet_templates(id) ON DELETE CASCADE,
    log_sheet_id  BIGINT REFERENCES log_sheets(id)          ON DELETE CASCADE,
    field_key     VARCHAR(255) NOT NULL,
    label         VARCHAR(255),
    data_type     VARCHAR(255),
    unit          VARCHAR(255),
    required      BOOLEAN NOT NULL DEFAULT FALSE,
    validation    JSONB,
    sort_order    INTEGER,
    version       INTEGER,
    deleted       BOOLEAN NOT NULL DEFAULT FALSE,
    created_at    BIGINT,
    updated_at    BIGINT,
    -- Exactly one owner. A row owned by both would be answered twice and edited in two places.
    CONSTRAINT ck_log_sheet_fields_one_owner
        CHECK ((template_id IS NOT NULL) <> (log_sheet_id IS NOT NULL))
);

CREATE UNIQUE INDEX ux_log_sheet_fields_template_key_lower
    ON log_sheet_fields (template_id, lower(field_key)) WHERE template_id IS NOT NULL;
CREATE UNIQUE INDEX ux_log_sheet_fields_sheet_key_lower
    ON log_sheet_fields (log_sheet_id, lower(field_key)) WHERE log_sheet_id IS NOT NULL;
```

> **Those two indexes are partial, and that does not contradict §23.** They are partial on *which
> owner column is populated*, never on `deleted`. The rule §23 protects is "one definition per key
> per owner, disabled or not", and that is exactly what these enforce: a row has one owner, and a
> key may appear once under it. Adding `AND NOT deleted` to either would allow two definitions of
> one key and leave a stored answer belonging to neither — the failure V6 exists to recover from.

```sql
-- 2. Frozen at generation, and the answers. Both nullable: every existing row stays as it is.
ALTER TABLE log_sheets ADD COLUMN sheet_field_definitions_snapshot JSONB;
ALTER TABLE log_sheets ADD COLUMN sheet_form_data                  JSONB;

-- 2b. Who answered the sheet's OWN questions, and when. NOT draft_saved_by_user_id: that moves on
--     every per-asset dialog save and every tablet progress push, so reusing it would attribute a
--     round-level answer to whoever last touched any asset — the attribution error V4 exists to
--     repair. See finding 11.
ALTER TABLE log_sheets ADD COLUMN sheet_form_filled_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT;
ALTER TABLE log_sheets ADD COLUMN sheet_form_updated_at        BIGINT;
ALTER TABLE log_sheets ADD COLUMN sheet_form_source            VARCHAR(20);

-- 2c. What a correction to those answers replaced. A sibling of log_sheet_entry_revisions, with
--     the same three properties: append-only, holds the OLD value, and writes nothing on a first
--     fill. No entry or asset column, and no entry_source — nobody scans a tag to answer a
--     round-level question. No attachment_snapshot either, because phase 1 has no attachment
--     types at sheet level (finding 10); adding it later is one nullable column.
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

-- One sheet's history, oldest first. `id DESC` serves an ORDER BY either way, and the identity
-- column orders one sheet's revisions correctly without trusting a timestamp two paths write.
CREATE INDEX idx_lsr_sheet ON log_sheet_revisions (log_sheet_id, id DESC);

-- 3. The third asset-selection mode needs no DDL: asset_selection_mode is VARCHAR(20) with no
--    CHECK constraint. No backfill either — every existing template means what it meant.

-- 4. The editor's permissions. An endpoint with no row in `permissions` cannot be granted or
--    audited; this is what V7 turned out to cost, and it is the same cost here.
--    GET/POST /log-sheet-templates/{id}/fields and the custom-sheet equivalent, granted to
--    whichever roles already hold the template-edit authorities — derived from the existing
--    grant, never named by role code (AGENTS.md §4b).
```

Two things deliberately absent: no `synced` column (a leftover of the master-data-editing era, per
`schema.md`), and no `sheet_max_severity` / `sheet_breached_fields` (decision above).

## The work, in order

**Phase A — the questions exist and can be edited. — BUILT (`V9`).** `LogSheetField` entity + repository; a
service beside `LogSheetFieldDefinitionsService`; a `/log-sheet-templates/{id}/fields` page copied
from `AssetClassWebController.fields` + `field-definitions.html`, with the data-type list narrowed
per finding 10; the permission rows. Nothing is captured, no sheet behaves differently. Shippable
on its own.

**Phase B — a sheet freezes them, and the panel can answer them. — BUILT (`V9`).** `captureSheetFieldsSnapshot` in
`LogSheetGenerationService` and `CustomLogSheetService`, reusing `FieldDefinitionSnapshot.from`
(the shape is identical; only `classId` goes unused); `resolveSheetFields(sheet)` in
`LogSheetFieldDefinitionsService`, preferring the snapshot and falling back to the live owner; the
`sfd_` parser and the fragment's `namePrefix` (finding 4); the form at the **end** of
`log-sheet-fill.html`; the answers in the header of `log-sheet-detail.html` through
`form-data-display :: table`. Validation with `FormDataValidationSupport.validate` (finding 5),
storage through `retainKnownKeys` + `answeredOnly` (finding 6). Then
`POST /log-sheets/{id}/sheet-form/draft` and its summary fragment, and
`recordSupersededSheetValue` on the same `formDataChanged` boolean that moves the attribution —
all three described in the subsection above.

**Phase C — the tablet. — BUILT.** Downward there is **nothing to do**: `LogSheetBundleDto.sheet`
serialises the whole `LogSheet` entity, so both new columns reach the device with no DTO change.
Upward it is one additive field on `LogSheetDto` — `sheetFormData` — read by `submitOne` and by
`saveProgressOne`; the progress path stores it **without** the required check, as it already does
for entries, because a round being walked is partial by definition — but **with** the revision
recorder, because a correction made in the field is still a correction (finding 12). On the device: the two fields
on its `LogSheet` type, a Dexie version bump, one `DynamicClassForm` at the end of the round (the
component does not change), and the three guards of finding 3.

**Phase D — the asset-less sheet, the media types, the custom sheet's own questions, and where
`required` is judged. — BUILT (`V10`).** Four pieces, three of them not in the original plan:

- **`AssetSelectionMode.NONE`** through its places, as finding 1 described, plus the «بدون
  دارایی» option on the template form and a `withoutAssets` flag on `createCustom`. Not a relaxed
  guard: an empty asset list already meant "a scope whose last asset was deactivated", and the
  generator is right to refuse that. The flag records which of the two it was, and the service
  refuses an empty list **without** it and both at once.
- **Media on a round-level question.** `attachments.asset_id` becomes nullable, a partial index
  serves the round-level render, and `AttachmentService` carries the two owners through one
  private `MediaOwner` record so the ceiling, the reclamation and the revision protection are one
  implementation. This was §22c's "largest piece"; it was also the piece that made the asset-less
  round worth having, since an area inspection's evidence is the photograph. V9's two reasons for
  narrowing the type list both ended here, so `FieldDataTypes.isValidForSheetLevel` is gone and
  one list serves both owners.
- **A custom sheet's own questions.** V9 created `log_sheet_fields.log_sheet_id` and left it
  without a writer; this is the writer — five endpoints rendering the **same page** as the
  template editor, with four rules in `CustomLogSheetService.canEditOwnQuestions` and a freeze at
  the first answer (`LogSheetService.freezeOwnQuestionsIfCustom`, from the already-resolved list
  rather than a second read). The alternative shapes were weighed: freezing at handover needs a
  write on a read path, and refusing edits once *anything* is answered without freezing leaves the
  guard load-bearing on a status that `reopenSubmittedWithExtend` can move backwards.
- **`required`, with its enforcement point moved.** The plan had it blocked behind phase C and a
  rollout window. That is gone: it is judged on `POST /log-sheets/{id}/sheet-form/draft` **and
  nowhere else** — not the web draft, not the web completion, not the tablet's submit, not a
  progress push. The reasoning is in [log-sheets.md](log-sheets.md); the short form is that a
  required question which could refuse a submission holds up a day's readings over an answer the
  operator can still supply, and an older tablet that never sends the round-level form is then
  never refused either. The rollout constraint is **removed** rather than managed.

**Phase E — the integration record. — BUILT.** `sheetForm` on `IntegrationLogSheetDetail`: its
own component carrying the questions, the answers in schema order and their own attribution, null
when the round asked nothing. Finding 9 proposed it as a sibling of `fields`/`assets`, which is
what it is; what the finding did not say is that the value loop had to be shared rather than
copied (`valuesOf`), because the two owners have the same three subtleties — blank is
information, the schema drives the loop, an attachment publishes metadata only.

**What is left of §24:** nothing in these phases. The one bounded gap, recorded rather than
closed: a device that downloaded a **custom** round, had its questions edited behind it, and then
answered offline loses an answer whose *key* was renamed in that window. Relabelling is safe, the
editor shuts the moment any answer lands, and closing it properly means freezing at handover —
a write on a read path, for a case that needs a supervisor to rename a key while an operator is
mid-round.

## The tests worth writing first

| Test | Why it is the one that matters |
|---|---|
| A required sheet-level question, unanswered, web complete → **accepted** | **This flipped.** The table originally said *refused*, and finding 5 was about making the required check fire at all rather than about where. Enforcing it on the completion is what a day's readings held hostage looks like, so the rule became "judged on the round-level save button and nowhere else" — and the test that matters is the one asserting the completion goes through (`aRequiredQuestionNeverRefusesTheCompletion`). The original concern survives as `aRequiredQuestionRefusesTheRoundLevelFormsOwnSave`: `validateFilledEntry` there would mean a required question never fires |
| The same question answered → accepted, `sheet_form_data` stored | the happy path, and proof `retainKnownKeys` did not empty it |
| A key absent from the snapshot, submitted → dropped, not stored | finding 6 |
| Clearing an answered sheet-level field through the web form → the key disappears | finding 4's marker; without it this silently does nothing |
| A `NONE` template generates a sheet with 0 entries, a frozen sheet-field snapshot and `scope_summary IS NULL` | finding 1 |
| That sheet is claimed, completed and approved through the ordinary lifecycle | finding 2 — assert it rather than assume it |
| Its bundle carries **no** sub-functions, main functions, systems or locations | finding 7, the measurable one |
| Editing the template's questions does not change a sheet already raised | the rule the whole snapshot mechanism exists for |
| An `image` data type refused on a sheet-level field, server-side | finding 10 — not just the dropdown |
| A client that does not send `sheetFormData` can still submit a sheet that has sheet-level fields | the rollout constraint, as a test rather than a promise |
| The sheet-form save endpoint stores only the `sfd_` parameters, ignoring `fd_` ones in the same request | the narrowing, which is this endpoint's only real work |
| Saving the sheet form **changes nothing** → no revision row, and `sheet_form_filled_by_user_id` does not move | AGENTS.md #20, on the half of the rule people forget |
| A supervisor correcting an answered sheet-level question → one revision row holding the **old** value, and the attribution moves | what the whole table exists for |
| Filling an empty sheet-level form for the first time → **no** revision row | the property that keeps the table proportional to corrections |
| A correction arriving on the **mobile progress** push → a revision row, with no required check applied | finding 12, the asymmetry that is easiest to ship by accident |

## What this section does not cover

"Anyone can file one" (§22c's access rule), a flow starting outside a round, attachments at sheet
level, sheet-level severity in the exceptions report, and sub-forms. Each is named in §22c or in
the decisions table above, with the reason it is out.

---

# 25. QR beside NFC — a scan method chosen per template — **built (`V11`)**

*Raised as: "we may have QR codes as well as NFC. It should be selectable — a log sheet with
assets could be scanned by NFC, or by QR, or by either. The default stays NFC."*

> **Status. Built**, as `AssetScanMode` on the template and frozen onto each sheet. The
> behaviour is in [log-sheets.md](log-sheets.md), [schema.md](schema.md) and the README; the
> device half is the PWA's §12. Five things the design below got differently, each worth reading
> before acting on the rest of this section:
>
> - **The column is `scan_mode`, not `scan_methods`, and there are four values, not three.**
>   `NONE` — no scan at all, the operator picks the asset — was not in this sketch and turned
>   out to be the one a plant asks for first: a position nobody will ever label, and a
>   questions-only round with no asset to scan. It is also **forced**: a round with no equipment
>   gets `NONE` whatever the form said, because a stored requirement to scan a round with
>   nothing to scan can never be met.
> - **The sheet's copy is the only one anything reads.** The sketch had the device read it off
>   the sheet; what the code makes load-bearing is that the sheet's copy is *frozen at
>   generation* and never refreshed from the template, so a supervisor switching to QR on
>   Tuesday describes Wednesday's rounds and not the one a tablet has been walking offline since
>   Monday.
> - **The server enforces nothing about the scan, and says so.** It stores the `entry_source` a
>   client reports, as it always has. A refusal here would read like verification and provide
>   none: a client that lies about scanning can equally lie about which kind.
> - **`entry_source` gained `PWA_QR`, and the contract gained a field.** `manualEntry` is a
>   boolean and cannot tell a QR scan from a tag scan. `LogSheetEntryDto.entrySource` is
>   additive, preferred when present, and falls back to the boolean for an unrecognised value or
>   for `WEB` — a label, never a credential, so a client this build has not heard of must not
>   have its operator's readings refused.
> - **The CHECK this section warned about was exactly the trap it said it was.**
>   `log_sheet_entry_revisions.ck_lser_entry_source` is rebuilt in V11, and
>   `AssetScanModeIntegrationTest.aQrReadingSurvivesBeingCorrected` is the test that would have
>   failed days later in front of a supervisor who did nothing unusual.
>

## What a template offers, which is the requirement itself

One column, three values, and the default is the one in service today:

| `scan_methods` | What the operator may do on that round |
|---|---|
| `NFC` (**default**) | scan a chip, exactly as today |
| `QR` | scan a printed label |
| `NFC_OR_QR` | **either, per position** — whichever the operator finds at the point they are standing at |

`NFC_OR_QR` is not a convenience setting, it is the ordinary plant case: a round crosses positions
that carry a chip and positions that carry a label, and the operator should not have to know which
is which before they arrive. Because both carriers hold the *same* `tag` string (design point 1
below), one matcher answers both and the round does not need to record which positions are tagged
how.

Every existing template and every sheet already raised keeps `NFC`, with no backfill — so turning
this on changes nothing until somebody edits a template on purpose.

## The fact that decides it: a QR code has no serial

| | NFC today | QR |
|---|---|---|
| The logical identity | NDEF record 1 — the sub-function's `tag` | the same string, printed |
| A hardware identity | the chip UID, read from the chip, **writable by nobody** | **does not exist** |
| `nfcStrictSerialMatch`, on by default | requires **both** to match | **has nothing to check** |
| Cloning it | needs a chip and the UID, which cannot be forged | a photocopy, or a phone camera |

The PWA's `docs/device-features.md` is explicit about why strict mode exists: *"Record 1 is
writable by anyone with a phone; the hardware serial is not. Checking only the logical tag means a
cloned chip passes."* A QR code is permanently in the state strict mode was added to get out of —
it is exactly as strong as a tag with no serial recorded, which strict mode **refuses today**.

That is not an argument against QR. It is the argument for making the choice **per template,
frozen onto the sheet, and visible in the reports** rather than a global switch or a device
preference: some rounds are a compliance record and some are a convenience, and the plant — not
the operator — decides which is which.

## What is true today

| Fact | Where |
|---|---|
| The tag belongs to the **position**, not the equipment, and `ux_sub_functions_tag_lower` makes it unique plant-wide | `hierarchy.md`, `V1` |
| `AssetNfcSupport.effectiveNfcTag` resolves asset tag → sub-function tag → sub-function code | `util/AssetNfcSupport.java` |
| The device matches **one entry per scan**, against the sheet's own entries | PWA `services/nfc/matchLogSheetEntry.ts` |
| `log_sheet_entries.entry_source` ∈ `WEB`, `PWA_NFC`, `PWA_MANUAL` — and the **revision** table has a CHECK on the same three values | `V1`; `V4` `ck_lser_entry_source` |
| `LogSheetEntryDto.manualEntry` is a **boolean**, read as "manual or scanned" | `dto/LogSheetEntryDto.java`, `LogSheetService:510` |
| The data-quality report counts `PWA_MANUAL` and treats **everything else** as scanned | `LogSheetEntryRepository.entrySourceSplitByUnit` |
| `mobilePolicy` on bootstrap already carries site-wide scanning policy the device may not override | `dto/BootstrapResponse.java` |
| Both NFC routes decode through **one** `decodeRecordData`, deliberately | PWA `device-features.md` |
| The panel's JS comes from **webjars**, never a CDN — Bootstrap, Bootstrap Icons, Chart.js | `pom.xml`, `fragments/layout.html` |
| The verify command is `mvn -o test` — **offline** | `CLAUDE.md` |

## The design

**1. The payload is the tag string, and nothing else.** A QR code encodes the same sub-function
`tag` that NDEF record 1 carries — not an asset id, not a URL, not JSON. Then
`matchLogSheetEntryByTag` is reused **verbatim**, the plant-wide uniqueness of `lower(tag)` keeps
meaning what it means, and a position whose chip is replaced by a printed label keeps its
identity. Encoding anything richer buys nothing and creates a second identifier space to keep in
step — the mistake the single `decodeRecordData` exists to prevent on the NFC side.

**2. The choice lives on the template and is frozen onto the sheet.**

```sql
ALTER TABLE log_sheet_templates ADD COLUMN scan_methods VARCHAR(20) NOT NULL DEFAULT 'NFC';
ALTER TABLE log_sheets          ADD COLUMN scan_methods VARCHAR(20);  -- copied at generation
```

`NFC` | `QR` | `NFC_OR_QR`, defaulting to `NFC`, so every existing template and every sheet already
raised keeps today's behaviour with no backfill. Frozen onto the sheet for the same reason
`template_name` and `field_definitions_snapshot` are: changing a template next month must not
re-describe how a round already walked was verified. A custom sheet carries its own value, chosen
when it is created.

**3. It reaches the tablet for free.** `LogSheetBundleDto.sheet` serialises the whole `LogSheet`
entity, so the column arrives with no DTO change — the same piece of luck §24 gets. A site-wide
`qrEnabled` on `mobilePolicy` is worth adding beside it as an **AND**, never an OR, exactly as
`nfcManualEntryEnabled` is: a site that has printed no labels must be able to turn the control off
for every tablet at once.

**4. `entry_source` gains `PWA_QR`, and the CHECK is the trap.**

```sql
ALTER TABLE log_sheet_entry_revisions DROP CONSTRAINT ck_lser_entry_source;
ALTER TABLE log_sheet_entry_revisions ADD  CONSTRAINT ck_lser_entry_source
    CHECK (entry_source IS NULL OR entry_source IN ('WEB','PWA_NFC','PWA_MANUAL','PWA_QR'));
```

**`log_sheet_entries` has no such constraint; `log_sheet_entry_revisions` does.** Forget the second
and the feature works perfectly: QR scans submit, store and report. A revision row is written only
when an existing value is *replaced*, so the violation surfaces days later, on the first
**correction** of a QR-captured reading, as a failed submit nobody can explain. This belongs in
AGENTS.md as a numbered gotcha (the list ends at #160) the day it is built, whether or not it ever
fires.

**5. `manualEntry` is a boolean and has to stay one.** Three capture channels do not fit one flag.
Add `captureMethod` (`NFC` | `QR` | `MANUAL`) to `LogSheetEntryDto` and keep `manualEntry` honoured
for older clients:

```
captureMethod present → use it
otherwise             → manualEntry == true ? PWA_MANUAL : PWA_NFC    (today's rule, unchanged)
```

The DTO's own comment records why the fallback is `PWA_NFC` — it was the only channel that existed
before the field was introduced — and that reasoning does not change.

**6. The server must not start trusting it.** NFC was never enforced server-side: `manualEntry` is
*"trusted only for labeling how the entry was captured… it has no effect on whether the submission
itself is accepted."* `captureMethod` inherits exactly that status. A sheet whose `scan_methods` is
`NFC` and whose entry arrives as `PWA_QR` is a **label mismatch to report, not a submission to
refuse** — refusing it would strand an operator in the field over a client-side policy, which is
the failure this codebase keeps choosing against.

**7. The reports split three ways, not two.** `entrySourceSplitByUnit` counts `PWA_MANUAL` against
the total, so `PWA_QR` silently joins the "scanned" bucket and the data-quality page would report a
photocopyable QR scan as being as verified as a chip read. Either report three columns — scanned /
QR / manual — or rename the existing one. What must not happen is the number keeping its name and
quietly changing its meaning. `docs/reports.md` carries the formula and changes in the same commit.

**8. Somebody has to print the labels, and that is the one new UI.** An NFC chip is written by an
external tool; a QR code has to be produced here. Scope it as **a print sheet of labels for
selected sub-functions** — tag, code and a human-readable name under each — reachable from
`/sub-functions`. Two ways to render it, and the project's own conventions pick one:

| | Cost | Notes |
|---|---|---|
| **A webjar QR encoder, rendered client-side** | one `pom.xml` entry | matches how Bootstrap and Chart.js are already served: a jar, no CDN, works air-gapped. **Preferred.** |
| `com.google.zxing:core` server-side | a new runtime dependency and an image endpoint | only worth it if labels must be produced server-side — a batch PDF, or an export with images embedded |

Either way: **`mvn -o test` runs offline**, so the artifact must already be in the local `~/.m2`
before the suite can run. Budget one online build and say so in the PR, rather than discovering it
in CI.

## Decisions to take before building

1. **Is `NFC_OR_QR` per sheet, or per asset?** Per sheet is recommended and is what the column
   above gives: "this round may be verified either way". Per asset is another override layer on
   something that is not a reading, and §20's measurements are the argument against adding layers
   casually.
2. **Does strict mode interact at all?** Recommended: no. `nfcStrictSerialMatch` governs NFC and
   says nothing about QR; a QR scan is never "strict". Pretending otherwise makes one setting mean
   two things.
3. **Is a QR scan recorded as `PWA_QR` or as `PWA_NFC`?** `PWA_QR`, obviously — but worth stating,
   because the cheap release is the one that labels QR as NFC and loses the distinction for every
   reading taken before somebody notices.
4. **What does a QR-only round do on a tablet whose camera is refused?** Today's NFC answer is the
   fault-report fallback: manual entry unlocked for one asset, and a maintenance ticket left
   behind. Reuse it; do not invent a second bypass.
5. **Which decoder on the device?** Two implementations behind one `isQRSupported()`, mirroring the
   NFC pattern — the browser's `BarcodeDetector` where it exists, a Capacitor plugin inside the
   APK — and, as with `decodeRecordData`, **one** normaliser for what comes back. Two decoders
   would drift the first time either was fixed, and a label would then read differently depending
   on whether the operator was in Chrome or in the app.

   > **The warning in that last sentence was right, and the answer in the first was wrong.** Two
   > decoders did ship and they did drift — repeatedly, and each repair broke scanning in a new
   > way. Since 2026-11-10 there is exactly **one**: ZXing compiled into the app (`zxing-wasm`),
   > identical in Chrome and in the APK, with no platform decoder and no native plugin. The
   > `BarcodeDetector` half could never have worked on an air-gapped handheld anyway — see §31's
   > correction and AGENTS.md #182.

## What would make it urgent

Positions that cannot take a chip — too hot, too small, outdoors, behind glass — or a device fleet
without NFC. Both are facts about hardware rather than preferences, and either makes this the
difference between a round that can be walked and one that cannot.

---

# 26. Filtering the log-sheet list — **built**

> **Built.** Unit, template, category, origin, assignee and «فقط عقب‌افتاده» joined the date
> range, status and search (which now also takes the sheet's number), all in one
> `LogSheetListFilter` shared by the page and the Excel export; every filter narrows within the
> caller's visibility and never widens it. The reference is [log-sheets.md](log-sheets.md) —
> «Filtering the list». What follows is the history of the decision. The sort is still the
> list's fixed order.

*Raised as: "the log-sheet list should be filterable by various things." Then, more precisely:
"the responsible unit instead of the scope, scope and completion time as columns one can turn
on or off, and a filter on dates — later than such a time."*

**Status: the columns and the date filter are built; the other filters below are not.**

## What shipped, and where it now lives

| | |
|---|---|
| «واحد عملیاتی» leads the list; «محدوده» and «زمان تکمیل» are columns beside it | [README](../README.md), the feature list |
| Every column switchable per person | **nothing was built** — `enterprise-ui.js`'s «ستون‌ها» picker is generic, reads the table's own headers and persists through `ui-preferences.js`. Adding a column is all it took; there is no per-column configuration anywhere |
| A date range over one **named** column, half-open | `LogSheetDateField`, `LogSheetListFilter` |
| The page and the export narrow identically | `LogSheetListFilter`, passed to both |
| One query per page for the unit labels | [performance.md](performance.md) §2 — the `/log-sheets` row went 5 → 6 |

Two decisions inside that are worth not re-opening:

- **The filter names its date column**, and an unknown name is **refused** rather than defaulted.
  `created_at`, `due_at` and `completed_at` answer three different questions, and a range with no
  named column is read as whichever one the reader had in mind.
- **Filtering on `completed_at` excludes open rounds**, because a comparison against null is
  never true. That is what "completed after X" means; it is not a missing-rows bug, and the page
  says so under the filter bar.
- **Columns start visible and are hidden by choice.** The picker has no notion of
  "hidden by default", and giving it one means touching `ui-preferences.js` — the one script with
  its own Node test suite, run outside `mvn test`. Not worth it for a default.

## What is still open

The filters below, and the sort. `LogSheetListFilter` is where each one goes: one more field, one
more `if` in `LogSheetAccessService.visibleSpecification`, and the export inherits it for free.

**The `unitId` filter now has a second caller waiting for it.** The landing dashboard (`V16`,
[reports.md §0](reports.md)) shows one row per operational unit for a chosen period, and the
natural click on that row — «show me these rounds» — cannot be built: the list has the date half
of this filter and no unit half. So the dashboard carries **one** drill-down link for the whole
window instead of one per row, because a per-row link would silently ignore the unit it was
clicked on and show the reader every unit's rounds under a heading naming one. That is a worse
answer than no link, which is why it was not built that way. Adding `unitId` here turns the rows
into links and costs one predicate — intersected with `visibleUnitIds()`, never substituted for
it, exactly as `/reports/exceptions` already does with its own unit picker.

## What is true today

| Fact | Where |
|---|---|
| `q` matches `template_name`, `operator_name` **or the responsible unit** by name or code — the last through an uncorrelated subquery, because `log_sheets` keeps only `operational_unit_id` and the field is a plain `Long`, not an association | `LogSheetAccessService.visibleSpecification` |
| Two near-identical queries rather than one, because a null `String` inside `LOWER(CONCAT(…))` is inferred as `bytea` | `LogSheetAccessService.findVisibleLogSheets`; AGENTS.md #13 |
| Pagination already carries **arbitrary** filters — `ListFilterAdvice` puts the request's own query string, minus `page`/`size`, into the model, and the pager appends it verbatim | `web/advice/ListFilterAdvice.java` |
| The page costs **5 queries at 115 rows**, down from ~120 | `performance.md` §2 |
| The progress column is one grouped query for the whole page | `LogSheetProgressViewService`, `performance.md` §3b |
| Indexes: `status`, `due_at`, `operational_unit_id`, `(operational_unit_id, status)`, `assignee_user_id`, plus a partial one for `SUBMITTED` awaiting approval. **None on `template_id`, `created_at` or `completed_at`** | `schema.md` §`log_sheets` |
| `GET /log-sheets/export` takes **`status` only** | `ExcelExportService.exportLogSheets` |
| `fragments/list-toolbar :: search(basePath)` already accepts an `extraFilters` fragment slot | `fragments/list-toolbar.html` |
| The precedent for naming and validating filters is the integration API: half-open `[from, to)`, unknown statuses **refused** rather than dropped | `domain/IntegrationLogSheetQuery.java` |

**Two of those make this mostly free.** The pager needs no change at all, and the toolbar fragment
already has the slot — which is why `/log-sheets` should adopt `list-toolbar :: search` instead of
keeping its own hand-written filter form, as `/asset-entries` and `/asset-status-requests` already
do.

## The filters worth having, and what each costs

| Filter | Parameter | Cost | Verdict |
|---|---|---|---|
| Status | `status` | exists | — |
| Date range over a named column | `dateField` + `fromAt` / `toAt` | **built** | — |
| Free text | `q` | exists | widen to match `id` when the term is all digits — "sheet 4711" is the single most common thing a supervisor types |
| Operational unit | `unitId` | one predicate; **intersect with `visibleUnitIds()`, never replace it** | **yes** |
| Template | `templateId` | one predicate, **no index** — irrelevant at today's row counts | **yes** |
| Origin (`MANUAL` / `SCHEDULED`) | `origin` | one predicate, low cardinality | **yes** — "which of these did somebody raise by hand" has no answer today |
| Assignee | `assigneeUserId` | one predicate, indexed; reuse `fragments/user-picker.html` | **yes** |
| Date range over **one named column** | `dateField` + `fromAt` / `toAt` | see below | **yes**, and the column choice is the real decision |
| Overdue | `overdue=true` → `due_at < now AND status IN (open)` | one predicate, served by `idx_log_sheets_due_at` | **yes** — derived, not a column, and the one a supervisor wants most |
| Has a breach | `breached=true` | **a subquery on `log_sheet_entries`** | **not in the first release** — see below |
| Approved / awaiting approval | already `status` | — | no new filter |

**The date range needed a named column, not a guess — and this is built.** It is left here
because it is the part of the design somebody will try to simplify away. `created_at`, `due_at`
and `completed_at` answer three different questions — raised when, due when, finished when — and
a range that silently picks one is read as whichever the reader had in mind. It followed
`IntegrationLogSheetQuery`: an explicit `dateField` with a stated default (`CREATED_AT`), a
**half-open** `[from, to)` range, and a refusal rather than a coercion for an unknown name.
`fragments/persian-datetime-input.html` supplied both ends.

**The breach filter is the one that is not cheap.** Severity lives on `log_sheet_entries`, so
"sheets containing a reading out of range" is `EXISTS (SELECT 1 FROM log_sheet_entries e WHERE
e.log_sheet_id = s.id AND e.max_severity IN ('WARNING','DANGER'))`.
`idx_log_sheet_entries_filled` is partial on `max_severity IS NOT NULL` and does not serve that
predicate. It is also the filter most likely to be asked for next, so: leave it out of the first
release, and when it is asked for, **measure it and record the number in `performance.md`** rather
than adding an index on a guess. The detail page's existing out-of-range control is client-side
over one sheet's rows and is not a precedent for the list.

## How to add them without making the query unreadable

The current shape — two near-identical JPQL queries differing only in the search term — does not
survive six more optional predicates: the combinations multiply and AGENTS.md #13 waits in each
one. Two routes:

| | |
|---|---|
| **A JPA `Specification`** (recommended) | one builder, each filter one `if`, a typed `Expression<String>` so #13's `bytea` inference cannot arise, `Page` support unchanged. `LogSheetRepository` gains `JpaSpecificationExecutor<LogSheet>`; the two existing methods stay until nothing calls them |
| One widened `@Query` | keeps the file's current idiom, and every nullable string in it needs #13's treatment — a termless twin per combination, which is where this ends badly |

Either way the predicate list must live in **one place** that both the list and the export call.
Which is the actual trap:

> **`GET /log-sheets/export` takes `status` and nothing else.** Add five filters to the page and
> the Excel button keeps exporting a *different set of rows* from the one on screen — silently,
> plausibly, with the same filename and the same columns. Somebody will mail that file to a
> manager. The export must take the same parameter object as the list; the view already passes
> `status`, and `filterQuery` is in the model to pass the rest.

## Sort order, which is part of the same ask

`WebListSupport.pageable` fixes `Sort.by(DESC, "id")` for every list page in the panel. A filtered
list of rounds is the first place that is the wrong default — "due soonest" and "finished most
recently" are what somebody filtering actually wants. Add a `sort` parameter with a **closed
whitelist** (`id`, `due_at`, `created_at`, `completed_at`) plus a direction, refused rather than
defaulted when unrecognised, in the same change as the filters. A free-form sort parameter is an
injection surface and a plan to sort by an unindexed column; a whitelist is neither.

## What this does not cover

The mobile inbox (`GET /api/log-sheets/inbox`) returns the operator's own work and is sized by
§3's per-tick cost — filters there are a different question with a different constraint, and
nothing above should be copied into it. `/my-inbox` in the panel is two short lists with no
pagination and needs none of this.

## What would make it urgent

A site with enough history that the first page of `/log-sheets` is never the page anybody wants —
which arrives on its own, roughly a quarter after the first scheduled template goes live.

---

# 27. Withdrawing an approval — admin only, by default — **built**

*Raised as: "once a log sheet is finally approved, only the admin should be able to take that
back, nobody else, in the default permissions. If the admin later wants to give another role
access, they can."*

**Built in `V8__restrict_approval_withdrawal_to_admin.sql`.** The behaviour now lives where it
belongs and is not repeated here:

| What | Where |
|---|---|
| The migration, the derived revoke, and the two grants it takes to give it back | [security.md § And one taken away again](security.md#and-one-taken-away-again-withdrawing-an-approval-v8) |
| What it means for the lifecycle — an approved round is frozen until an administrator withdraws the approval | [log-sheets.md § Approval](log-sheets.md#approval--the-review-step-after-completion) |
| The V8 row, and that it touches no table | [schema.md](schema.md) |
| The trap: a permission grant alone does not perform the action | [AGENTS.md](../AGENTS.md) #161 |

Two things are kept here, because both will otherwise be re-argued from scratch.

## The mitigation that was declined: a self-withdrawal window

Let the approver undo their own approval for N minutes. It answers the real complaint — a
supervisor who approves the wrong round now needs an administrator — and it was still declined,
because it puts a **time-dependent branch into an authority check**. Every other access rule in
this system can be read off the Roles page; this one could not, and "why can I not withdraw this
one" would have no answer visible to the person asking.

If the mistaken-approval rate turns out to matter, revisit it with a **count from the action log**
(`APPROVE` followed by `UNAPPROVE` on the same sheet within a few minutes), not with an
impression. The alternative that needs no new rule is the one that shipped: the approve dialog
warns before the button is pressed.

Also declined: keeping `/unapprove` with `SUPERVISOR` and gating the **sheet** instead (only
while nobody else has looked at it). That makes the permission matrix stop describing who may do
what, which is the property `security.md`'s three layers exist to preserve.

## What it cost, measured against what was predicted

The prediction was "one migration and no Java". It was wrong in two ways, both worth knowing
before the next permission is moved between roles:

| Predicted | Actual |
|---|---|
| One migration | **as predicted** — a single `DELETE`, no schema change, no row of sheet data touched |
| No Java | **wrong.** Every `@PreAuthorize` denial carries "Access Denied", so the refusal read as a generic one to the only people who would ever hit it — somebody who could do this last week. `WebExceptionHandler.forbiddenMessage` now names the restriction, **and only when the denial is the generic one**, or it would overwrite the precise message the second layer produces |
| No template change | **wrong, and this one was a live defect.** The approve modal said «با «لغو تأیید» قابل برگشت است» — addressed to a supervisor, for whom it had just stopped being true. The button and its modal needed no gating change (both already read the authority), but that sentence did |
| — | **A stale permission matrix came out of it.** `security.md`'s per-role grant counts were carried forward by hand and had drifted on four cells since V3/V4 added the `capability` and `log-sheet` categories. Re-measured by grouping `role_permissions` on a V8 database rather than reasoned about |

The second and third rows are the same lesson: **a permission change is a documentation change in
the UI, not only in the docs.** A sentence in a dialog is a promise about who may do what, and
it goes stale exactly like a reference file.

---

# 28. Grouping rounds that have no assets — **built, as log-sheet categories (`V19`)**

> **Built.** `log_sheet_categories`, chosen on a template or a custom sheet and **frozen onto every
> round** (id and name); a list filter, a detail-page line, an Excel column, a compliance card and
> an integration-API filter; never cascaded — a category in use is deactivated, not deleted. The
> reference is [schema.md](schema.md) and [log-sheets.md](log-sheets.md) — «Categories». The
> analysis below is kept for why a category rather than a pseudo-class.

*Raised as: "a round with assets is grouped by its asset class. A round with no assets has
nothing to group it by — we want «چک‌لیست واحد ایمنی», «چک‌لیست حراست» and so on. Find a
proposal for this."*

## What happens today, exactly

A round with equipment is describable without anyone naming it: every entry carries a `class_id`,
so the reports group by asset class, the fill form resolves its schema by class, and «پمپ» is a
word the system already knows. Asset-less rounds (V10) have none of that — no entry, no class,
no `scope_summary`. What distinguishes one from another is `template_name`, a free-text string
somebody typed.

That is enough to *read* one round and not enough to do anything with a hundred: the log-sheet
list cannot filter «only the safety checklists», `/reports` cannot say how many were missed last
month by which function, and the only way to find them is to recognise the names.

## Three shapes, and the one to build

**A. Reuse `asset_classes` — a class with no assets in it.** Tempting, because every grouping
mechanism already keys off `class_id` and nothing would have to learn a new word. Wrong, and the
reason is in the name: an asset class says what a *piece of equipment* is. A «چک‌لیست ایمنی» is
not a thing with a temperature and a serial number, and the first time somebody opens
«دارایی‌ها» filtered by it they find an empty list that looks like a data problem. It also puts
form definitions for a questionnaire into the table the per-asset field resolver walks
three layers of, which is a chain this system has already paid to keep narrow.

**B. A free-text `category` on the template and the sheet.** Cheapest, and it degrades the way
free text always does: «ایمنی», «واحد ایمنی», «HSE» and «ایمنی ‌» are four groups by the end of
the first year, and no report can be trusted afterwards. The plant already learned this with
asset names — 507 distinct spellings for 1,555 pumps (§20).

**C. A small `log_sheet_categories` table, referenced by the template and frozen onto the
sheet.** This is the one to build, and it is deliberately the same shape as everything else
here:

```sql
CREATE TABLE log_sheet_categories (
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code       VARCHAR(50)  NOT NULL,     -- SAFETY, SECURITY, HOUSEKEEPING…
    name       VARCHAR(255) NOT NULL,     -- «چک‌لیست واحد ایمنی»
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    created_at BIGINT, updated_at BIGINT
);
CREATE UNIQUE INDEX ux_log_sheet_categories_code_lower ON log_sheet_categories (lower(code));
```

plus `log_sheet_templates.category_id`, `log_sheets.category_id` — **and `log_sheets.category_name`
beside it**, which is the part that is not obvious. The id is for filtering and joining; the
*name* is frozen onto the sheet for the same reason `assetName` is frozen onto an entry: a
category renamed in 2027 must not rewrite what a 2026 round says it was. Grouping uses the id,
display uses the frozen name.

**It applies to rounds that have assets too.** A category is «which kind of work is this», and
that question is just as answerable for a pump round as for a safety walk — it is only that
asset-less rounds have nothing *else* to answer it with. Making it general avoids the branch
where half the list groups one way and half the other.

## What it costs, roughly

One migration, one master-data CRUD page (the thinnest in the panel — code, name, active), two
nullable columns on each of two tables, one `LogSheetListFilter` field beside the ones §26 added,
one `GROUP BY` in the management report, and a select on each of the two creation forms. The
device needs nothing: the category travels inside `bundle.sheet` like every other column, and
the tablet has no reason to read it.

## What would make it urgent

The second asset-less template. One is a curiosity; two is the moment the list stops being
readable and somebody starts encoding the group into the name — which is option B, chosen by
accident, with no way back once a year of rounds carries it.

---

# 29. A field whose value is scanned — NFC, QR or a 1-D barcode — and typed when it is not

*Raised as: "fields of type text or number that can be filled by scanning NFC, a QR code or a
barcode serial — and filled by hand if those do not work. Find the best scenario and plan it."*

## The distinction everything else hangs on

§25 made **the asset** identifiable by a scan. This is a different thing that looks the same: a
scan that fills **a value inside the form**. Reading a motor's nameplate barcode into a
«شماره سریال» field is not identifying the asset — the asset is already open, the operator is
standing at it, and what the scan saves is thirty characters of typing with no transcription
error.

Conflating the two would be the expensive mistake here, so three rules follow from it and belong
in the first commit:

1. **It must not go through `matchLogSheetEntryByTag`.** That function answers "which asset on
   this round is this?" and returns `notInSheet` for anything else. A nameplate serial is not
   supposed to match an asset, so routing it there would reject every correct scan.
2. **It must not touch `entry_source`.** That column records how the *asset* was reached —
   `PWA_NFC`, `PWA_QR`, `PWA_MANUAL` — and it is what the data-quality report counts. A field
   scanned inside a manually-opened entry does not make the entry scanned.
3. **It is per field, not per round.** `scan_mode` on the sheet says how to reach an asset; this
   says how one question may be answered. A round can be `NONE` and still hold a field that
   wants a barcode.

## Where the setting lives: the `validation` blob, not a new column

`field_definitions.validation` is JSONB, already per field, already captured into
`field_definitions_snapshot`, already carried to the device inside the bundle, and already
inherited through the class → sub-class → per-asset override chain (§20) and by a sheet-level
question (§24). A new column would have to be threaded through every one of those and would buy
nothing.

```jsonc
"scan": {
  "sources": ["QR", "BARCODE"],   // any subset of NFC | QR | BARCODE; order is display order
  "manual": true,                 // typing still allowed — the default, and see below
  "strip": "^SN[-:]?"             // optional: drop a fixed prefix the labels carry
}
```

**`manual` defaults to `true`, and the editor should make turning it off deliberate.** The
request contains its own answer — "or if those do not work, fill manually" — and a plant has
labels that are scratched, greasy, behind glass or simply missing. A field that can *only* be
scanned is a round that cannot be finished, which is the failure the `required` rule was moved
for in §24. Where a site genuinely wants scan-only it is one flag, and the refusal must happen
on the device with a message, never as a silently empty field.

**Beware `FieldValidationSupport.build`'s standing trap**, which its own javadoc states: every
call rebuilds the whole blob from its arguments, so a key outside that signature **vanishes the
first time an administrator edits the field**. `allowNegative` died exactly that way. `scan` has
to enter that method's parameter list in the same commit that introduces it, rather than being
written into the JSON anywhere closer to the form.

## What the three readers actually cost

| Source | Device path | Honest status |
|---|---|---|
| **NFC** | `useNFC` / `nativeNfc` already decode an NDEF payload to a string; `resolveNfcTagId` is the helper the asset path uses | **Free.** The reader exists and returns exactly what this needs |
| **QR** | `startQrScan` from §25 | **Free.** It resolves a string today; it only has to stop assuming that string names an asset |
| **1-D barcode** (Code 128, EAN-13 — the nameplate case) | the same `startQrScan`, same decoder, same call | **Free, as of 2026-11-10.** It was the one row with a real cost; it no longer is |

> **That last row is closed, and option B below is what happened — for a reason this table did
> not anticipate.** It read as a choice about *coverage*: `BarcodeDetector` reads 1-D where it
> exists, `jsqr` never does, so pick a way to fill the gap. The real finding was that the
> platform decoder does not work on these devices **at all**, for QR either: on an air-gapped
> Android handheld the Play Services barcode module is never downloaded, and the API then
> constructs, lists formats, resolves every `detect()` call and returns an empty array for every
> frame for ever — 434 frames, no errors, no reads. So there was no «device with
> `BarcodeDetector`» to offer `BARCODE` on, and option A was choosing between two things that
> were both broken.
>
> **Option B was taken, with ZXing's WebAssembly build rather than the JavaScript port**
> (`zxing-wasm`, i.e. `zxing-cpp` compiled to wasm — the JS port `@zxing/library` is
> unmaintained). It **replaces** the platform decoder instead of backing it up, which is what
> collapsed the cost: one decoder, one code path in the browser and in the APK, reading QR and
> nine linear symbologies in the same pass. The size objection in option B was real but
> mispriced — 925 KB of `.wasm` and 13 KB gzipped of glue, precached once on a fleet that
> downloads the app over plant Wi-Fi once and then never again, against a feature that did not
> work at all.
>
> **Option C (a Capacitor ML Kit plugin) is now unnecessary rather than unbuilt.** Its only
> argument was giving the APK linear barcodes; that is done without it. A bundled ML Kit would
> still decode faster, but it is APK-only — the browser build would then need a second decoder,
> which is the arrangement that produced every bug here. §25's native door (`startQrScan` still
> prefers a plugin named `Qr`) stays open and has no reason to be used.
>
> The behaviour is in the PWA's `docs/device-features.md`; the traps are AGENTS.md #182–#184.

## What is built, in order

**Phase 1 — the definition.** `scan` into `FieldValidationSupport.build` and its callers; three
checkboxes plus «ورود دستی مجاز» in `field-editor.js`, which is shared by the class-field editor
and both question editors, so one change covers all three; the shape documented in `schema.md`'s
`field_definitions` section. Nothing reads it yet. Shippable alone.

**Phase 2 — the device fills the field.** A small control beside a `text` / `number` input when
`validation.scan` is present: one button per allowed source, the input still editable while
`manual`. NFC reuses the existing reader; QR calls `startQrScan` and takes the raw payload. The
value then goes through the field's **existing** validation — a `number` field still refuses
`ABC-123`, which is the reason to put this behind the normal input rather than beside it.

**Phase 3 — the web panel.** The fill page can scan QR and barcode with a laptop camera through
exactly the same `qrScanner.ts`; it cannot scan NFC and should not pretend to. Low value next to
phases 1–2, and worth deferring until somebody asks.

**Phase 4 — provenance, and why it is last.** "Was this serial scanned or typed?" is a fair
question, and recording it is **not** cheap: `form_data` is `{key: value}` and every reader —
the fill page, the detail page, the Excel export, the integration API, the reports — assumes the
value is the value. Two shapes exist:

- a sibling `form_data_meta` map on the entry, which no existing reader has to learn; or
- wrapping the value, `{"type":"scan","value":"SN-4471","via":"QR"}`, which is **the shape
  attachments already use** (`{"type":"attachment","ids":[…]}`), with `FormDataViewHelper` and
  `AttachmentReferences` already demonstrating the handling.

The second is more consistent and touches more code. Either way it is a separate decision from
"may this field be scanned", and phases 1–3 deliberately store a plain string so that nothing
downstream changes at all.

## What would make it urgent

Nameplate serials and instrument tags being transcribed by hand today — that is where the
transcription errors are, and a wrong serial on a maintenance record is a wrong part ordered.
Confirm the 1-D row against real labels before building: if the plant's nameplates carry QR,
phases 1–2 are almost free and option A is the whole answer.

## What the first live run on Android cost, and the one limitation left

Two defects, both found by an operator and neither visible to any test.

**The checkbox could not be set.** «ورود دستی مجاز» posted a hidden `scanManual=false`
immediately before the checkbox's `scanManual=true`, which is the PHP/Rails trick of letting the
last value win. Spring reads the **first**, so the box could be ticked, saved and reopened
unticked, and *scan-only was the only state the editor could produce* — the opposite of the safe
default this section argued for. The fix is a separately-named `_scanManual` marker, as
`settings.html` already does; AGENTS.md #171 has the why, and
`ScanFieldFormBindingIntegrationTest` asserts the markup as well as the round trip, because the
cause was a shape on the page.

**The scanner did nothing at all on Android, and the first four fixes were all wrong.** The camera
opened, the sticker was in frame, and there was no result and no error — forever. The first
diagnosis was that `typeof window.BarcodeDetector` is not a support check, which is true: the spec
says a platform that cannot decode still exposes the constructor and resolves
`getSupportedFormats()` with an empty list. So a format gate, a trial `detect()`, a bounded retry
and a one-time mid-session failover to `jsqr` were added, then a two-second rescue that re-read the
frame off a canvas and through `jsqr`.

**None of them could ever have fired.** On a handheld with no network the Play Services barcode
module is never downloaded, and the API then constructs, lists real formats, resolves every
`detect()` call *without throwing*, and returns an empty array for every frame: measured at 434
frames, no errors, no reads, while the phone's own camera app read the same label instantly. Every
one of those defences waited for an error or a declared incapability, and neither ever comes. A
decoder that answers «no code here» 434 times is indistinguishable from an operator with bad aim.

**The fix was to stop depending on the platform, not to check it harder.** The decoder is now
ZXing compiled into the app (`zxing-wasm`), so «offline» is no longer a condition scanning can
fail under, and `BarcodeDetector` is consulted nowhere in the scan path. That also closed the
limitation this section used to state plainly — *in the packaged APK a linear barcode may not be
readable at all* — and it was worse than «may be»: `jsqr` decodes QR and **no** 1-D symbology, so
on these devices a `BARCODE`-only field could never be scanned by anyone. ZXing reads Code 128,
Code 39, Code 93, Codabar, EAN-8/13, ITF and UPC-A/E alongside QR.

The two ways out that were listed here are both moot. The Capacitor ML Kit plugin is unnecessary
(see §31's correction above). And declaring the Play Services barcode dependency in the manifest —
noted here as *unverified* — would have been the wrong direction entirely: it asks a device with no
network to download a model, which is the original bug restated as a build setting. Nothing about
the backend changed: the payload is still the asset's `nfc_tag_id` verbatim and `entry_source` is
still `PWA_QR`. AGENTS.md #182–#184, and the PWA's `docs/device-features.md`.

**What the device-check page now answers** is one question instead of four: whether the bundled
decoder loaded, which version, and the URL of the `.wasm` when it did not. It still reports what
`BarcodeDetector` claims, last and labelled «استفاده نمی‌شود», so a tablet with this history can be
recognised.

**What used to make that urgent** was a plant whose nameplates carry 1-D barcodes rather than QR,
with operators on the APK rather than the browser. That is now the ordinary case and needs nothing:
both kinds read on every device, including a handheld that has never had a network. What is left
unbuilt in this section is phase 3 (the web panel's own camera) and nothing about decoding.

# 30. Device enrolment — which handheld may use the mobile app — **built (`V13`)**

*Raised as: "a way to manage which handheld (Android) devices are allowed to use the app." Then,
in discussion: "if a user's JWT expires or an admin throws them out, does that affect the device?",
"can the key in IndexedDB disappear by itself at night with no admin around?", and "every tablet
comes to the admin before going into service — is it OK that the first login is an admin's?"*

The behaviour is in [security.md §3c](security.md#3c-device-enrolment--which-handheld-may-use-the-mobile-app),
[schema.md](schema.md) (`devices`, `device_auth_challenges`, `api_sessions.device_id`) and the
README. What is kept here is the reasoning, because each of these will otherwise be re-argued.

## Decisions worth not re-opening

- **Two layers, two lifetimes.** `devices` (trust in hardware, months) and `api_sessions` (a
  person's login, one JWT) never touch each other, except that revoking a device revokes its
  sessions. A device belongs to no user, because shared tablets are a supported shape. Revoking a
  session was never "may not come back" and still is not; that is what deactivating a user is.
- **A key that cannot be exported, not an id.** Considered and refused: a random id in storage
  (copyable), `ANDROID_ID` / serial (APK-only, reset by a factory reset, unavailable to ordinary
  apps since Android 10, and self-reported — fine as a label, not as a credential), mTLS client
  certificates (distribution and renewal onto Android are the hard part), MDM (the right
  organisational answer, but infrastructure, and it does not stop a browser on a personal phone).
- **The code comes from the panel and is bound to one request.** The approver issues it for a
  request number the tablet shows; the tablet sends it signed by the key that made the request.
  An overheard code is useless on any other device. An admin's password is **never typed on a
  tablet** — the "every tablet comes to the admin first" case is the same flow at the desk — so
  no autofill offer, no forgotten admin session on a tablet headed for the field, and no
  one-session-per-user rule knocking the admin off their own phone twenty times.
- **No QR in the panel.** Asked for and declined by the user: the eight digits are enough.
- **Off is inert, on is enforced at login only.** Switching it on never interrupts a round; a
  three-state OFF/RECORD/ENFORCE was considered and not built, because "inert when off" plus
  "enforced at login only" already gives a gentle switch-over.
- **The key lives in its own IndexedDB database.** See AGENTS.md #175 — `offline-pwa-db` is
  allowed to be recreated, and the key cannot be refetched.
- **The confirm endpoint carries the request id in its body.** Found while documenting: the
  pre-authentication JSON ceiling is an exact-match path list, and `/{id}/confirm` could not have
  been on it. Three public endpoints would otherwise have parsed 64 MB from anyone.

## What the night shift does when a key is lost

The key is not lost "by itself" in an installed app: Chrome grants persistent storage to an
installed PWA (`main.tsx` asks at every start) and the APK's WebView storage is app data, not
cache. It is lost by clearing the app's data, reinstalling or a factory reset — and then a new
enrolment is correct, since there is no way to prove a wiped device is the old one (that is the
point). What keeps a night from being lost is an **approver who is reachable**, not a weaker
check: grant `POST:/devices/{id}/code` to the shift supervisor's role. Pre-printed codes were
considered and dropped in favour of on-demand ones: a printed sheet enrols *any* phone that finds
it, for months.

## Left, and what would make each one urgent

- **The Android Keystore for the APK.** A non-extractable WebCrypto key is protected by the
  browser, not by hardware; a native plugin could keep the APK's key in the Keystore (TEE/StrongBox)
  with no change to the protocol. Urgent if tablets are handed to contractors or rooted devices
  are a real concern.
- **One active session per device.** Today the one-session rule is per user: if A does not log
  out and B logs in on the same tablet, A's row stays "active" until it expires though the tablet
  holds B's token. `device_id` on the session makes "one per device" a small change. Urgent if
  `/api-sessions` is used to answer "who is on tablet 7 right now".
- **MDM auto-approval.** A managed-configuration token that approves a managed device without a
  code. Only with an MDM in place.
- **Persistent storage on the device-check page.** `navigator.storage.persisted()` is asked at
  start-up but shown nowhere; the device-check page should show it, since a tablet without it can
  lose the key — and its unsynced readings — to eviction under storage pressure.
- **Denial of enrolment by filling the pending cap** *(reviewed 2026-11-09)*. The enrolment
  endpoints are anonymous, and what bounds them is: a 64 KB body ceiling, **5 live pending
  requests per address and 50 in total**, each expiring after 30 minutes (`REQUEST_TTL_MS`), one
  row per key (a key that asks again re-arms its own row, same request number); a nonce only for an
  approved device that presents both its id and its fingerprint, 2 minutes, at most 5 kept per
  device, expired ones deleted. So nothing grows without bound. What remains is that somebody on
  the plant network can send 50 requests with 50 throw-away keys and fill the **global** cap: every
  genuine new tablet is then refused with `TOO_MANY_PENDING` for up to 30 minutes, and the flood
  can be repeated. It touches nothing already enrolled and no session already running — only new
  enrolments — and an approver can clear it by rejecting the pending rows on `/devices`.
  **The per-address cap is only as good as the address**, and that is §18b: nginx overwrites
  `X-Forwarded-For` with `$remote_addr` (PWA `docker/nginx/templates/default.conf.template`), so
  through the proxy the address is real; but 8081 is still reachable directly and
  `AuthApiController.clientIp` believes the header from anyone, so from there one machine can name
  50 addresses and fill the cap alone. The order of fixes: **(1)** firewall 8081 to nginx (§17 /
  §18b), which makes the per-address cap real; **(2)** `limit_req` in nginx on `/api/auth/` and
  `/api/devices/` — a few requests per minute per address — which also slows password guessing,
  and is the "request rate limiting" this file already lists as unbuilt; **(3)** only then
  consider whether the global cap should change, since with (1) and (2) filling it needs ten real
  machines. Urgent if a tablet is ever refused enrolment with nobody having asked for 50.
- **Not a DDoS control, and not meant to be one.** Enrolment answers "which device may log in"; a
  volumetric flood of requests is stopped — if at all — in front of the application: the
  firewall, the network, and `limit_req` / `limit_conn` in nginx, none of which exists today. The
  application's part is only that its anonymous endpoints stay bounded under a flood, which the
  list above establishes. Worth recording because "does enrolment fix DDoS?" will be asked again.

---

# 31. A choice field you can search, and type into when the answer is not listed

*Raised as: "a select or multi-select with, say, 30 options — or thousands of personnel codes —
needs a search; and sometimes the right answer is not in the list, so typing it should be
allowed. What is the standard way to do this?"*

> **Phase 1 is built** (search above eight options on both surfaces, one shared table of matching
> cases, and `validation.allowCustom` judged by the server — [schema.md](schema.md), «allowCustom»).
>
> **Phase 2's module is built (`V22`, 2026-11-14): the reference data itself.** Lists with their own
> declared columns, items, the panel page «اطلاعات مرجع» (`/lookup-lists`), and a previewed Excel
> import — reference in [schema.md §4b](schema.md#4b-reference-data--lookup-lists),
> [security.md](security.md) («And eight for reference data») and the README.
>
> **Phase 2's field and device half is built (`V23`, 2026-11-15).** The `lookup` / `lookupmulti`
> types, `{code, label, state}` stamped by the server on every write path, the panel's sheet-scoped
> search, the round's `requiredLookups`, the device endpoint with its grant, offline columns, lease,
> clock guard and download log, code-only entry on the tablet, sign-out clearing, and the delete
> guards that refuse anything an answer or a device may still name. Reference:
> [schema.md](schema.md) («lookupList», §4b, V23), [security.md](security.md) («Where a list goes
> when a form uses it»), [log-sheets.md](log-sheets.md), [integration-api.md](integration-api.md)
> §8, the PWA's README and AGENTS. **Still not built:** free text with no code on a lookup
> (`allowCustom` on these types), the badge scan into the
> field, a review queue for `INACTIVE` /
> `UNKNOWN` answers (they are flagged on every surface, but nothing lists them yet), a PIN-derived
> key at rest, and a **background apply** for large imports — measured at about 35 s for 4,000 new
> items inside the request, with the two ways out in [performance.md §4h](performance.md).
> Decided while building it, where the build departed from the text below:
>
> - **The grant is narrower than `lookupGrants` in bootstrap.** A list is granted only while a round
>   *assigned to the user and still open* draws from it — not every list a field the role could fill
>   names. The bundle's `requiredLookups` therefore *is* the grant, and `/api/bootstrap` gained
>   nothing.
> - **`state` is stamped inside the value**, not kept in a column: `ACTIVE`, `INACTIVE`, `UNKNOWN`,
>   decided once at entry and carried over unchanged after. No migration for answers.
> - **A known code takes the list's label**, not the client's: «the label as it read at the moment
>   of entry» is the server's label at the moment the answer arrives, because a client-supplied
>   label could be forged against a real code. Only an unknown code keeps the client's.
> - **One query per referenced list per save**, and none for an unchanged answer.
>
> **Built 2026-11-17, no migration:** *A code the device copy does not have yet* below — the
> per-field «use this code» setting (off by default) and the field's «به‌روزرسانی فهرست» button.
>
> What follows is the original analysis; where the module's build departed from it, it says so
> here:
>
> - **The import is per list and synchronous, not a `/batch-import` entity type.** A preview the
>   administrator reads before anything is written cannot run through a job that applies row by row
>   with partial success, so the file is kept under a token between upload, preview and apply, and
>   history lives in `lookup_list_imports` rather than `import_jobs`. Columns are found by
>   **header**, not position; an unknown header refuses the file.
> - **A parent is declared per list** (`lookup_lists.parent_list_id`) and lives in another list.
>   That keeps «vehicle type → model» and makes an item cycle impossible without a check.
> - **Columns carry an `offline` flag** beside `searchable` and `display` (layer 2 below), and
>   items carry `deactivated_at` and `anonymised_at`.
> - **`revision` is mapped read-only** and moved only by `SET revision = revision + 1`.
> - **The pages are granted to holders of `POST:/users`** (ADMIN alone on the seeded roles), because
>   a list may hold personal data.

It splits into two pieces of very different size, and the first is worth
doing on its own.

## What happens today

| Fact | Where |
|---|---|
| A choice field is `select` or `multiselect`; its options are a list of strings in the field's `validation` blob under `options` | `FieldValidationSupport.KEY_OPTIONS` |
| The server refuses any value that is not one of those strings (trimmed), and accepts **anything** when the field has no options | `FormDataValidationSupport.validateSelect` |
| Severity is per option: `warningOptions` / `dangerOptions`, narrowed on save to options that exist, DANGER winning a tie | `FieldValidationSupport.build` |
| A per-asset override may replace `options` for one asset; it accepts only a known set of keys | `AssetFieldOverrideService` (§20) |
| `build` is **the** writer of `validation`: a key not threaded through its signature is erased by the next save of the field | `FieldValidationSupport.build` javadoc — how `allowNegative` died |
| A sheet freezes its field definitions into `field_definitions_snapshot` when it is raised, and the snapshot travels to the tablet in every bundle | [schema.md](schema.md), §20 (~253 bytes a field definition) |
| On the tablet a `select` is an MUI `Select` and a `multiselect` is **a column of checkboxes**, one per option | PWA `components/forms/DynamicFormField.tsx` |
| The panel already has a searchable `<select>` — a search box above the list, debounced, server-side — but for master data, not for a field on the fill page | `static/js/remote-select.js`, `remote-multi-select.js` |
| Nothing on either side normalises Persian for comparison — `ي`/`ی`, `ك`/`ک`, ZWNJ, Persian/Arabic/Latin digits are different characters to every comparison in the code today | searched, none found |
| Exports write every value as a **string** cell (POI); no cell anywhere is a formula | `setCellFormula` appears nowhere |

So a 30-option `multiselect` on a tablet is 30 checkboxes to scroll, and a list of thousands is
not something this model can hold at all — see *Phase 2* for why.

## Where this sits in the standards

This is the **combobox** pattern (WAI-ARIA APG «Combobox», «editable combobox with list
autocomplete»): a text input that filters a list, keyboard- and screen-reader-operable, which may
or may not accept a value outside the list. MUI's `Autocomplete` implements it, including
`multiple` (chips) and `freeSolo` (free text). It is the standard answer and nothing custom needs
to be invented — the work is entirely in *what the server will accept* and *what is stored*.

## Phase 1 — search, and free entry, on the lists that exist (no migration)

**No new data type.** A searchable list is a way of *showing* a `select`; making it a type would
split every report, export, override and validator that already understands `select` into two.

- **Search is automatic** above a threshold (around 8 options) on both the tablet and the panel's
  fill page, and absent below it — a 3-option list is faster as a list. No setting: an
  administrator should not have to know what a combobox is.
- **Tablet:** `Autocomplete` for `select`, `Autocomplete multiple` (chips) for `multiselect`,
  replacing the checkbox column only above the threshold. Search is local — the options are
  already on the device.
- **Panel:** the `remote-select.js` shape (input above the list, debounced) in a *local* mode that
  filters the options already in the page rather than calling a URL.
- **One Persian normaliser, used for search only** — never for what is stored: `ي→ی`, `ك→ک`,
  ZWNJ and tatweel removed, Persian/Arabic digits to Latin, case-folded. Written once per side
  and tested against the same table of cases, because the two must agree on what matches.

**Free entry is an explicit, per-field permission: `validation.allowCustom`.**

- Set by a checkbox in the field editor. That checkbox must use the **separately-named marker**
  of AGENTS.md #171 (one name, one value, a marker beside it), and `allowCustom` must be **a
  parameter of `FieldValidationSupport.build`** — anywhere else, the next save of the field erases
  it.
- **The server stays the boundary.** `validateSelect` accepts a value outside `options` only when
  `allowCustom` is true, and then only trimmed, non-empty, at most ~200 characters, with no
  control characters. Without `allowCustom` nothing changes.
- **Severity applies to listed options only.** A typed value can never be a warning or a danger —
  there is no rule that could name it — and the report says "دستی" beside it rather than pretend
  it was chosen.
- **Not overridable per asset** in this phase: `AssetFieldOverrideService` keeps refusing the key.
  A per-asset "you may type here" is a decision nobody has asked for, and adding the key later is
  cheap.
- **Stored as the text itself** — a string for `select`, an element of the array for
  `multiselect`. "Was it typed?" is answered at read time by "is it in the options", so nothing
  new is stored and nothing in `form_data` changes shape.
- **Exports need nothing new** today, because every cell is a string. If a CSV export is ever
  added, a typed value is the first thing that can start with `=`, `+`, `-` or `@` and it must be
  prefixed there.

**Why this is safe for offline sync.** The value keeps the shape it has always had, so nothing in
the queue, the revisions or the merge changes. And the order of deployment cannot strand a
reading: only a new server can write `allowCustom`, so only a server that accepts typed values can
ever tell a tablet to offer them. A tablet that predates the flag ignores it and offers the list
alone — a missing convenience, not a refused reading.

## Phase 2 — long lists (thousands of personnel codes) as lookup lists (a migration of its own)

**Thousands of options must not live in the field definition.** The definition is frozen into
every sheet raised from it and sent in every bundle: 3,000 codes at ~20 bytes is ~60 KB *per field
per sheet*, against ~253 bytes for a typical definition today. A list that changes when somebody is
hired would also be frozen into each sheet at the version it had that morning.

The standard shape is a **reference list** that a field points at:

- `lookup_lists` and `lookup_items`, unique on (list, `code`), maintained in the panel and by the
  existing Excel import path. An item is **deactivated, never deleted**, so an old reading still
  resolves. The full column list, including the three things this sketch left out, is in *The
  shape, decided* below.
- A field refers to a list instead of carrying its own options. **How it refers to one is the
  decision that was revised** — `validation.lookupList` on an existing `select` was the first
  answer and is not the one to build; see *What gets a new data type* below. The same
  `allowCustom` applies either way.
- **Stored value: the stable code, plus the label as it read at the moment of entry.** The code
  is what reports group by; the label is what a reading shows if the item is later renamed or
  deactivated — a report that silently changes a recorded name is the failure this avoids.
- **The tablet syncs lists on their own**, incrementally by `updated_at`, into an indexed Dexie
  table keyed on the normalised label and code, and searches offline. Around 10,000 rows is about
  half a megabyte — trivial for IndexedDB, and searched in milliseconds with an index rather than
  a scan. A list the device has not finished syncing must say so rather than look empty.
- **Validation:** the server accepts a code that exists in the list (active, or active at the
  time the reading was taken — a reading made offline the day before someone left must not be
  refused), else free text if `allowCustom`.

**Security — this is personal data.** A personnel list is sent only to authenticated devices and
only when a field the user can actually fill refers to it; it carries a code and a display name and
nothing else (no phone, no national id). It is a new endpoint, so it goes through the checklist in
[security.md](security.md) like any other.

## Phase 2, the shape decided — and one bullet above revised

*Worked through 2026-11-10, against the question "a base-data list — personnel, say, with several
columns — imported from Excel, and a searchable field that draws from it. When does that data
reach the tablet, and when does it leave?"*

### What gets a new data type, and what does not

Two decisions wear one name, and separating them is the whole of it.

**Search over a short inline list is not a type.** It is a way of *showing* a `select`, and making
it a type forks every report, export, per-asset override and validator that already understands
`select` into two. That is Phase 1 above, unchanged.

**A lookup-backed field is a new type** — `lookup` and `lookupmulti` — and the reason is narrow
and decisive: **the stored value changes shape**, from a string to `{code, label}`. Every reader
(the detail page, the Excel export, the severity evaluator, `FormDataViewHelper`, the PWA, the
integration API) has to know which to expect, and the only honest place to carry that is
`dataType`. Deriving it from `validation.lookupList` instead means every reader branches on the
*content* of the validation blob — which is precisely the shape of AGENTS.md #156, where two type
lists drifted and the narrower one guarded the input path. So the bullet above that put
`lookupList` on a `select` is **superseded**: it keeps the writer simple and makes nine readers
subtle, which is the wrong trade.

Consequences that follow immediately, and all of them are cheap only if taken now:

- `supportsSeverity(dataType)` excludes both new types. Thousands of options cannot each carry a
  band, and no `warningOptions` rule could name them.
- `AssetFieldOverrideService` refuses the list key in this phase, exactly as §31 Phase 1 refuses
  `allowCustom`.
- `lookupList` and `allowCustom` must both be **parameters of `FieldValidationSupport.build`**.
  Anywhere else and the next save of the field erases them — the way `allowNegative` died.

### The shape, decided

```
lookup_lists  (id, code UNIQUE, title, columns jsonb, revision BIGINT NOT NULL,
               active, created_at, updated_at)
lookup_items  (id, list_id FK, code, label, attributes jsonb, parent_item_id FK NULL,
               sort_order, active, search_text, created_at, updated_at,
               UNIQUE (list_id, code))
indexes: (list_id, active) · (list_id, updated_at, id) · search_text
```

**`columns` and `attributes` are the answer to "personnel has several fields".** The list declares
its own columns — `[{"key":"unit","label":"واحد","searchable":true,"display":true}]` — and each
item carries them in `attributes`. **Not a `personnel` table**, and the reason is the one §22
already recorded about `asset_classes` + `field_definitions` being the form builder: a table per
kind of base data is a migration, an importer, a sync path, an admin page and a device store
*each time*, and the second kind of base data arrives within a month of the first.

**`parent_item_id` from day one** — §13's decision, for its reason: the "children of" rule wanted
for organisational units is wanted for user lists too, and adding a parent to a list that already
carries data and rules pointing at it costs far more later.

**`search_text`** is label + code + the searchable columns, **Persian-normalised** (`ي→ی`,
`ك→ک`, ZWNJ and tatweel removed, Persian/Arabic digits to Latin, case-folded) and indexed. It
exists so the panel can search server-side; the normaliser is for matching only and **never** for
what is stored.

**`revision`** is bumped on any change to any of the list's items, so a device decides whether it
is behind by comparing one integer rather than walking the rows.

### The list that may need no import at all

If "personnel base data" means the people who are already system users, they exist:
`users.personnel_code` + `full_name`, imported today by `ImportEntityType.USERS`. §13 already
fixed the vocabulary for this — `lookup:<code>` for an imported list, `system:<name>` for
something that already has a table — and `system:users` costs a resolver, not a schema. **An
imported list is for the people who are not users**: contractors, permit holders, staff with no
login. Decide which of the two the first field actually needs before writing any DDL.

### Excel import is the cheap half

`ImportEntityType.LOOKUP_ITEMS` with its template path and permission row, plus one importer
method of roughly 150 lines following `importUsers`. Everything around it exists: the job runner,
the progress listener, cancellation, the watchdog, file storage, the uniqueness validator. Template
columns are `listCode, code, label, parentCode, sortOrder, active` plus one per declared column;
the upsert key is (list, code); **rows absent from the file are deactivated, never deleted**, and
that behaviour sits behind an explicit switch on the import form rather than being implied. §19's
caveat stands unchanged: the import subsystem is destructive under N instances, and this neither
worsens nor improves that.

### How the lists reach the tablet, and when they leave it

**This file contradicts itself today, and the contradiction is the interesting part.** §13 says
ship one versioned bundle — the form and every list it references, all or nothing — and §31 above
says the tablet syncs lists independently and incrementally. Neither works alone:

- inside each round's bundle, a 3,000-row personnel list is a copy per round: ten rounds in an
  inbox is ten copies of half a megabyte, re-downloaded whenever a round is;
- independent and unconditional is §13's trap verbatim — a tablet holding a round whose list has
  not arrived renders every dropdown empty and looks perfectly healthy doing it.

**The resolution is a shared store plus a declared dependency**, which keeps one copy and still
makes the missing-list case impossible to mistake for an empty list:

1. `/api/bootstrap` returns the grant: `lookupGrants: [{code, revision, itemCount}]` — only the
   lists that a field *this user can actually fill* refers to.
2. `LogSheetContextDto` gains `requiredLookups: [{code, revision}]`, additive, exactly as
   `sheetFieldDefinitions` was added for AGENTS.md #177.
3. **The device gates on it.** A round whose required lists are absent or behind that revision is
   not offered as fillable, or the field itself says the list is not ready. Never a silent empty
   dropdown — #177 and #178 are both the same lesson: silence is the bug.
4. Sync is incremental and **half-open over `(updated_at, id)`** — `GET
   /api/lookups/{code}/items?since=&cursor=` — for the reason the integration API uses the same
   rule: consecutive passes neither overlap nor leave a gap. Deactivation is an *update*, so no
   separate tombstone feed is needed.
5. Lists required by the inbox sync first and on any connection; the rest of the grant follows in
   the background.

**When it is deleted — four triggers, and all four are needed:**

| Trigger | Behaviour |
|---|---|
| The list leaves the grant (access removed) | On the first successful bootstrap, **set difference**, and the whole local store for that list is dropped — §13's "a grant removed leaves stale lists that the next sync must clear" |
| An item is deactivated | Kept, hidden from search, still resolvable for displaying an old reading |
| Logout, un-enrolment, or a key wipe (§30) | Every lookup store is cleared. **This is personal data** |
| Storage pressure (the PWA's existing mechanism) | Evict any list no inbox round requires; it re-syncs on demand |

**The one fact that makes eviction safe at all** is §13's decision to store the label beside the
code in `form_data`. Because a reading carries its own label, removing a list from a device — or
deactivating an item, or renaming it — cannot make a recorded answer unreadable. Without that,
none of the four triggers above would be permissible.

### The validation rule to settle before writing the code

An item deactivated this morning was active last night, when an operator filled a round offline.
**Refusing that reading is not acceptable** — the work was done correctly and the server is the
only thing that changed. The cheap rule is to accept an inactive item when the round's
`completedAt` precedes the item's `updated_at`; the thorough one is effective-dated items
(`active_from` / `active_to`), which is a bigger table and a bigger import. Pick one deliberately:
discovering this in the field means a refused submission an operator cannot fix.

### Effort

| Phase | Backend | PWA | Panel | Docs | Total |
|---|---|---|---|---|---|
| 1 — search over existing options, plus `allowCustom`. No migration | 0.5 d | 1 d | 0.5 d | 0.5 d | **~2.5 days** |
| 2 — lookup lists: a migration of its own (`V22` or later — `V17` went to alarms), the import, the sync, the two new types | 3–4 d | 3–4 d | 1.5 d | 1 d | **~10 days** |

### The three risks worth naming

1. **The Persian normaliser must be one behaviour with a shared test-vector fixture both sides
   run.** Two implementations of "does this match" drift the first time either is fixed, and the
   symptom is a field that finds an item on the tablet and not in the panel.
2. **The inactive-at-read-time rule above**, decided before the code rather than during a refused
   submit.
3. **A Dexie version bump and its migration path** — Phase 1 needs none, Phase 2 does.

## Phase 2 — the device lease, and what an edit to a list does

*Worked through 2026-11-14, against: "a personnel list of about 4,000 people is imported from Excel
and is the type of a field on a violation form. Must all of it go to the tablet for offline work?
The security unit says the data must not stay on the device for good — a life of 24 hours after
login, or something else? And what happens when an administrator adds or deletes an item?"*

Decided in the same conversation: **the lists arrive by Excel import; no live connection to an HR
system is wanted.** Everything below assumes that, and nothing in it depends on the source.

**Size is not the question.** 4,000 codes and names are 300–400 KB, searched in milliseconds with
an index. The question is **exposure** — and the security unit is right that «everything, for
ever» is the wrong answer.

### The standard

- **Data minimisation and storage limitation** — only what is needed, only for as long as it is
  needed: GDPR art. 5(1)(c) and (e); ISO/IEC 27001:2022 A.8.10 (information deletion) and A.8.12
  (data leakage prevention); OWASP MASVS-STORAGE and MASVS-PRIVACY.
- **Enterprise mobile platforms** — SAP Asset Manager, Maximo Mobile, Microsoft Intune's app
  protection — send a device only the subset its user's work needs, clear it on logout or a change
  of user, and bound it by an **offline grace period counted from the last contact with the
  server**, not from login. Intune's defaults are to block access after 720 minutes and to wipe
  the app's data after 90 days.

So a time limit is right; **24 hours after login has the wrong anchor**, as the lease below
explains.

### Five layers

Layers 1 and 4 restate *How the lists reach the tablet* above; 2, 3 and 5 are new.

1. **Which lists — the grant.** Unchanged: `lookupGrants` carries only the lists that a field the
   user can actually fill refers to. An operator with no access to the violation form receives no
   personnel row at all.
2. **Which columns — an `offline` flag per column**, beside `searchable` and `display` in
   `lookup_lists.columns`. For personnel: code, name, unit or company on the device; national id,
   phone and address never leave the server. **The server builds the device payload from the
   flagged columns only**; the client is never trusted to drop the rest. This turns §31's earlier
   sentence «a code and a display name and nothing else» into a setting, because the second list
   will have different columns.
3. **How long — a lease.**
   - Each list sync returns `leaseUntil` — now plus, say, 24 hours, configurable per list.
   - Every successful sync **renews** it while the grant holds. A tablet that syncs every few
     minutes never sees it lapse; one left in a drawer over a weekend loses the list.
   - **Expiry deletes the store.** One threshold, not Intune's two: a list that cannot be used has
     no reason to stay, and the two-threshold pattern belongs to the session as a whole, which
     already ends with its 8-hour JWT ([security.md](security.md)).
   - **A clock guard.** The device keeps the latest server time it has seen; a device clock
     behind it counts as expired. This stops carelessness, not an owner set on defeating it — say
     so to the security unit rather than overclaim.
   - **Why the anchor matters.** Counted from login, a user who stays signed in for days keeps the
     list for days, and one who signs in at the start of a night shift loses it mid-round. Counted
     from the last sync, the lease also **caps staleness**: an offline device's copy is never older
     than one lease.
4. **When it is deleted — a fifth trigger**, beside the four in the table above: **the lease
   expires.** The logout row of that table is worth restating for a reason: it is an *exception*.
   Logout deliberately keeps every other kind of reference data on a shared tablet (the PWA's
   `docs/storage.md`, «What survives what»), and a lookup store must not follow that rule. The
   next user re-downloads ~400 KB.
5. **At rest — an honest assessment.** IndexedDB is not encrypted by the application. Today's
   protection is Android's own storage encryption, the screen lock, device enrolment (§30) and,
   ideally, MDM. Encrypting in the application with a key kept in the same browser storage adds
   almost nothing — the key sits beside the data. The real pattern is a **key derived from a user
   PIN when the app opens** (as SAP's mobile offline store does), and it costs every operator a
   PIN; add it only if the security unit asks for it in so many words. What actually lowers the
   exposure is layers 2 and 3: a stolen tablet holds codes and names for at most one lease, not
   national ids indefinitely.

**Unsynced work is never deleted with a list.** A submission carries `{code, label}`, so it stays
readable after its list is gone — the same fact the deletion table above rests on.

### A code-only mode, which needs no list on the device

For a field that must not hold its list offline at all, and whenever the list is absent or its
lease has expired:

- **Scan the person's badge** (NFC or QR). The code is stored and the server resolves it at sync.
  `users.nfc_tag_id` already exists for people who log in. **Check the card technology first**: a
  phone reads 13.56 MHz cards (MIFARE and similar) and QR codes, and many site access cards are
  125 kHz proximity cards that no phone can read.
- **Type the code** — optionally the name beside it — and the server resolves it at sync.
- **The field says so** — «فهرست پرسنل روی این دستگاه در دسترس نیست» — and switches mode. Never a
  silent empty list (AGENTS.md #177), and never the whole form locked.

### A download log

One row per (device, list, revision, time) whenever a device fetches a list (ISO/IEC 27001
A.8.15). If a tablet is lost, what it held is known. The same rows answer the hard-delete question
below.

### What adding, editing and deactivating do

Three rules make every change safe: **the code is the identity** — never changed, never reused for
another person; **«delete» means deactivate**; and **every record keeps its own `{code, label}`**.
A change reaches devices at their next sync, by `revision` and the half-open `(updated_at, id)`
cursor decided above.

| Change | Server | Device | Records already made |
|---|---|---|---|
| **Add** | active; `revision` + 1 | the next sync fetches only the new rows. An offline device lacks the item until it reconnects, and uses code-only meanwhile | those that held this code as **unknown** resolve automatically, or appear in review marked «اکنون در فهرست هست» |
| **Rename, or edit attributes** | updated | the next sync | **keep the label they recorded.** Reports group by code: today's label on the group, the recorded label on the record |
| **Change a code** | not an edit — a new identity. The panel locks the code once created, as V19 does for a category's code and #157 for `field_key`; in Excel a changed code is a new item and the old one stays | — | unaffected |
| **Deactivate** | gone from search and from new choices; kept for display | at the next sync: gone from search, kept for displaying drafts and records | untouched; historical reports keep it |
| A draft on a tablet naming a deactivated item | — | **the value is not cleared**; a «غیرفعال شده» mark appears beside it | — |
| **Reactivate** | the same code; everything reconnects | the next sync | — |

**An offline record naming an item deactivated before the record arrived.** *The validation rule
to settle* above left a choice — compare against `updated_at`, or effective-dated items.
**Recommendation: never refuse.** The server records one of three verdicts — *resolved*, *inactive
at entry*, *unknown code* — and the last two go to the form type's review queue. Three reasons: an
operator cannot repair a refused offline record; `completedAt` is device time
([integration-api.md](integration-api.md) §12); and `updated_at` moves with any later edit, so a
comparison, if one is ever wanted, needs a dedicated `deactivated_at` column (V22 added it).
**Confirmed by the owner on 2026-11-14 — accept and flag, for now.** It is a rule of the next phase:
nothing stores an item's code in a form today.

**A real delete** is only for an item added by mistake and caught at once, and only when both hold:
nothing on the server names it, **and the download log shows it never reached a device** — it was
created after every device's last fetched revision. A device may hold an offline draft naming any
item it ever received, which the server cannot see. Everything else is deactivated.

### The Excel import is the riskiest writer

The upsert key is (list, code). The import form offers two **explicit** modes:

| Mode | Rows absent from the file |
|---|---|
| **Add and update** (the default) | untouched |
| **Full replace** | deactivated |

The failure to design against: **a partial file in full-replace mode deactivates 3,900 people in
one upload.** The guards:

1. **A preview before anything is applied** — «۱۲ افزودن، ۳۰ ویرایش، ۳٬۹۰۰ غیرفعال».
2. **A threshold** — deactivating more than, say, 10% of the list needs an explicit confirmation.
3. **Label changes listed in the preview** — «۱۲۳۴: علی رضایی ← مریم احمدی» is how a code reused
   for somebody else shows itself.
4. **One import, one `revision` bump** — devices see one change, not four thousand.
5. **Recorded** — who, when, which file, the counts. And reversible, because nothing was deleted:
   importing the full file again reactivates. (Built in `lookup_list_imports`, not `import_jobs` —
   see the note at the top of this section.)

All five are built (V22). Two more came out of building it: **one row error stops the whole file**,
because in full-replace mode a row with an error would otherwise count as absent and retire the
very item it tried to update; and **an apply refuses unless its counts equal the preview's**, so a
list edited between the two is previewed again rather than applied blind.

### Erasure is a different delete

Deactivation keeps personal data for good. If the security or legal unit requires a person's data
removed, the operation is **anonymisation**: the code stays, and the item's label and attributes
are replaced with a placeholder. What a record stored is governed by **that form type's retention
policy** — a violation is the record of an event — and the policy is decided with the security
unit, not here.

### Still open — Phase 2

- ~~Accept-and-flag, or refuse, an offline record naming a deactivated item.~~ Decided 2026-11-14:
  accept and flag, for now.
- The lease length of each list, agreed with the security unit.
- Whether any list needs the PIN-derived key.
- The badge technology on site, before the badge scan is promised.

**Phase 2 as built answers this list as follows** (2026-11-15): lease length — per list,
`device_lease_hours`, 24 by default, still to be agreed with the security unit for each list; PIN
key — not built; badge technology — not built. Accept-and-flag — built as `state`.

### Phase 2 — a code the device copy does not have yet (an option per field)

*Raised 2026-11-16, while explaining what a tablet does with an item added after its last pull.*

**Status: built 2026-11-17, no migration.** Decided with the owner: **a setting per field, off by
default** — not a behaviour every lookup field gets. Reference: [schema.md](schema.md) («lookupList»),
[log-sheets.md](log-sheets.md) («A field that draws from a reference list»), the PWA's README. What
was built is the shape below, with two details settled while building it:

- The row appears **only when the search found nothing**, never beside results — a typed name that
  matched somebody is a choice to make from the list, and «علی» offered as a code would invite the
  wrong answer. The rule is one function on each surface (`unlistedCodeFor` in the PWA's
  `utils/lookupValue.ts` and the panel's `lookup-field.js`), both tested.
- A bare code reads «… · بررسی هنگام ارسال» on the tablet (and «· بررسی هنگام ذخیره» in the panel's
  chip) until the server has stamped it, in code-only mode as well — a typed code never looks
  checked.
- The refresh button is `refreshLookup` (PWA `services/lookups/lookupSync.ts`): one list, from its
  cursor, renewing its lease, dropping it on 403/404, touching no other list.

The text below is the design as decided; it is what was built.

**What happens today, with an example.** At 08:00 a tablet syncs «پرسنل». At 10:00 HR adds
«حسین مرادی», code 1077. At 10:30 the operator, online but delivering nothing, searches «حسین» or
«1077» and gets «موردی پیدا نشد»: the tablet still holds the 08:00 copy, because the inbox — and
the list sync behind it — is pulled only on sign-in, reconnection, the list page's refresh, a submit,
or after a push that delivered something, never on the 30-second push tick (§3, corrected
2026-11-16). And while the list *is* on the device and its lease runs, `LookupFieldInput` accepts
**only** what that copy offers (`freeSolo` is on only in code-only mode). So today the operator's
only way is the refresh button on the list page — online. Offline, 1077 cannot be recorded until
the tablet reconnects.

Code-only entry exists, but only when the list is **not** on the device (never fetched, a pass
unfinished, the lease ended). There a typed 1077 is stored as `{code}` and the server resolves it at
sync — `ACTIVE` with «حسین مرادی» if the item exists by then, `UNKNOWN` and flagged «خارج از فهرست»
if not (a typo, 1078), never refused.

**The shape.**

- **`validation.lookupAcceptsUnlistedCode: true`** on a `lookup` / `lookupmulti` field, stored only
  when true. A parameter of `FieldValidationSupport.build` (`FieldBehaviour`), posted with its own
  `_…` marker (AGENTS.md #171), absent marker = off — anywhere else the next save of the field
  erases it (#154). Not overridable per asset, like the list itself.
- **When it is on** and the device's search finds nothing for what was typed, the result list ends
  with one explicit row: «استفاده از کد «1077» — هنگام ارسال بررسی می‌شود». Chosen deliberately,
  never by pressing Enter on a half-typed search. The typed text goes through `normalizeLookupCode`
  (Latin digits, no space, ≤ 100) and is stored as `{code}` with no label; the chip says «بررسی
  هنگام ارسال». From there it is exactly the code-only path: the server resolves it at sync.
- **When it is off** — the default, and every field in service — nothing changes: only what the
  copy offers can be chosen.
- **The panel** gets the same row when the setting is on. It matters less there — the panel
  searches the server live, so an item added a minute ago is already found — and it is the only way
  to record a code that is in no list at all, flagged `UNKNOWN` like the tablet's.

**Decided, so it is not re-argued.**

| Question | Answer | Why |
|---|---|---|
| Does the setting also switch off code-only mode when the list is absent? | **No.** Code-only stays on whatever the setting says | without it a field whose list has not arrived, or whose lease ended, cannot be filled offline at all — the round cannot be finished, which is the one outcome an offline-first form must never have |
| Does the server refuse an unknown code when the setting is off? | **No.** It stamps `UNKNOWN`, as today | the server cannot tell which mode the device was in, and a code-only answer must keep being accepted. The setting is about what the form **offers**; the boundary stays the same accept-and-flag |
| Why not on for every field? | Typos | a personnel field fed by a badge number and a contractor field typed from a paper permit want different answers. Every accepted typo is an `UNKNOWN` someone has to review — and the review queue is not built yet |
| Why not «only online» instead? | Declined 2026-11-16 | it contradicts offline-first: the operator at the equipment without coverage could not finish the round |

**Effort.** Estimated at about a day; built in one session. Nothing in the server's write path
changed.

**What would make it urgent.** The first list that changes during a shift — people joining a
contractor crew that morning — on a tablet whose operator works offline or delivers rarely.

**Related, and built with it:** a «به‌روزرسانی فهرست» button inside the field when online (pull
this one list now), which closes the same gap without accepting anything unverified. It is on every
lookup field, whatever the setting says.

## Order

Phase 1 first: it fixes the 30-option case completely, touches no schema, and the free-entry rule
it establishes is the one Phase 2 reuses. Phase 2 only when a list is genuinely too long to be
options — the test is "would it change without anyone editing the form?".

## What would make it urgent

- Phase 1: any `multiselect` with more than a dozen options in daily use — the checkbox column is
  where readings get mis-tapped.
- Phase 2: the first field whose answer is "who" — a person, a contractor, a permit holder — as
  soon as it is wanted in a report grouped by that person.

---

# 32. A signature field — **built (no migration)**

> **Built.** A `signature` type carried by the attachment pipeline, a server-stamped value bound to
> the signer, the time and a hash of the answers it covers, with a per-field `signatureScope` —
> `FORM`, `ROUND` (a round-level question that also covers every asset's readings) or `NONE` (no
> hash check at all). Both surfaces say when a signature predates a change to what it covers. The
> reference is [schema.md](schema.md) — «signatureScope and the signature value» — and
> [log-sheets.md](log-sheets.md). What follows is the original design.

*Raised as: "if a user's signature needs to be taken on a form, is there a suitable field?"*

**There is none today.** The field types are `text`, `textarea`, `number`, `date`, `select`,
`multiselect`, `checkbox`, `image`, `audio`, `video` and `location`
(`FormDataValidationSupport.validateAnsweredValue`).

## The shape

A drawn signature is **an image the operator draws instead of photographs**, and the system
already knows how to carry an image offline. So:

- **A new data type, `signature`, stored through the attachment pipeline** — exactly as `image`
  is: the device draws on a canvas, writes a PNG into the attachment queue, and the reading holds
  ids, never bytes (`validateAttachment` already refuses inline data). Upload, retry, offline
  queueing, the media-owner rules (a signature can belong to an asset *or* to the round, since
  `attachments.asset_id` is nullable — §24), access control and backups are all the existing ones.
- **What makes it a signature rather than a picture** is what is recorded beside it: the signer
  (the logged-in user), the time, and a **hash of the answers it was given over**. If one of those
  answers is edited afterwards, the hash no longer matches and the signature is shown as «امضا
  پیش از تغییر پاسخ‌ها گرفته شده» rather than quietly vouching for values the signer never saw.
  Where the device is enrolled (§30), the hash can also be signed with the device's key, which
  proves which tablet it was drawn on.
- **On the round's own questions first** (the «امضای سرپرست شیفت» case), then on an asset.

## The shape, decided

*Worked through 2026-11-10.*

**No migration.** `FieldDataTypes` is a whitelist in Java, and `attachments.kind` stays `IMAGE`: a
signature *is* an image, and a fourth kind would mean a new CHECK, a backfill and a branch in every
reader that switches on kind, to express something the field's own `dataType` already says.

**The value is a typed object in `form_data`**, mirroring `LocationValues`, which established the
pattern for exactly this reason — a reader can tell what a value is without consulting the
definition:

```json
{"supervisorSign": {"type": "signature",
                    "attachmentIds": ["b94ecdd6-…"],
                    "signedByUserId": 42,
                    "signedAt": 1790000000000,
                    "answersHash": "sha256:…",
                    "hashAlgo": "v1"}}
```

**The hash is computed by the server and only by the server. This is the decision that matters.**
The hash is what makes it a signature rather than a drawing: it covers the answers the signer was
shown, so an answer edited afterwards leaves the hash not matching and the signature is displayed
as «امضا پیش از تغییر پاسخ‌ها گرفته شده» instead of quietly vouching for values nobody saw. But a
hash needs a canonical form — key order, number formatting, how a null is treated — and if the
device computed one too, **two canonicalisations would have to agree bit for bit for ever**. They
would not: the first divergence makes every signature taken offline read as stale on the server,
with nothing to point at. So the device sends no hash; the server computes it on save, from the
answers it has just stored. One implementation, no drift, and the field is still a signature.

**Attribution follows the rules the sheet already has.** `signedAt` is device time — the same
standing as `completedAt`, because a signature given in a cellar on Monday was given on Monday —
and `signedByUserId` comes from the submitting session, never from the payload. The server's own
receive time is already recorded on the sheet.

**Four details that are cheap now and awkward later:**

- **Its own ceiling: one file per signature field**, enforced by the signature validator rather
  than by `maxImagesPerField`. Sharing the photo ceiling would let three photographs make a
  round unsignable.
- `supportsSeverity(dataType)` excludes `signature` (AGENTS.md #156), and `required` is judged on
  the round-level save button and nowhere else (§24's rule, which removed a rollout constraint
  rather than managing one).
- **Replacing a signature goes through the existing revision path** (`log_sheet_entry_revisions` /
  `log_sheet_revisions`). A superseded signature is exactly the kind of thing a plant is later
  asked about.
- **Every "is there work here?" check on the PWA's archive path must count a signature**, or
  AGENTS.md #179 repeats itself: a round signed but otherwise untouched would be cleared on
  reassignment with no archive.

**The integration API needs no new shape.** The attachment is announced as any other is, and
`value` becomes an object for this `dataType` — which the published contract already permits
(integration-api.md §8 says the value is the reading as stored, §15 says new enum values and
shapes may appear). It is documented there in the same commit, not afterwards.

### Effort

| Part | What | Estimate |
|---|---|---|
| Backend | `FieldDataTypes`, `SignatureValues`, `FormDataValidationSupport` (validate + the unanswered test), the server-side stamp on **both** save paths (per-asset and sheet-level), the stale check, `FormDataViewHelper`, the Excel export, the integration DTO | 1.5–2 d |
| Panel | the type in the field editor, and a canvas in three places — the fill dialog, the round-level questions page, and the voided-submission viewer read-only | 1 d |
| PWA | canvas component, the existing attachment queue, read-only render, the archive and restore paths | 2 d |
| Docs | log-sheets, schema (the `form_data` shape), security (who may sign), reports, README, integration-api, AGENTS, and the PWA's own | 0.5 d |

**~5 working days, no migration.** A second phase — a signature by somebody other than the person
who filled the round, which is the case that actually gets asked for — is **+2–3 days and one
security decision**, because §30 has already ruled that an administrator's password is not typed
on a tablet. Build the round-level operator signature first; it is the «امضای سرپرست شیفت» case
only if the shift supervisor is the one holding the device.

## What it does not prove

A drawn signature proves that *the logged-in account* confirmed *these values* at *this time* —
the login is the identity, the drawing is the act of confirming. It is not a qualified electronic
signature in the legal sense; if a regulator ever requires one, that is a certificate-based
signature, which is a different project.

## What would make it urgent

The first form that has to be "signed off" by somebody other than the operator who filled it —
a supervisor's acceptance, a permit-to-work handover, a contractor's acknowledgement.

---

# 33. A fingerprint field — **declined**

*Raised together with §32: "or a fingerprint field?"*

Kept, like §14, so that it is not re-proposed without the facts.

## Why not

- **A web app cannot read a fingerprint.** No browser API — and so neither the PWA nor the
  Capacitor WebView — exposes the sensor or an image of the print.
- **What it *can* do proves the wrong thing.** WebAuthn (and Android's `BiometricPrompt` in the
  APK) answers "the person who enrolled a finger *on this device* touched it" — and never says who
  that is. On a shared tablet, which is what this plant uses, that is the device owner's finger or
  whoever was added, not the operator in front of it. It would look like identity and prove none.
- **An external scanner** needs a vendor's native SDK in the APK, a device per tablet, and an
  enrolment process run by HR.
- **Biometric data is the most sensitive personal data there is.** Storing prints or templates
  makes this server something that must be protected as such, with a legal basis and retention
  rules, and a print — unlike a password — cannot be changed after a breach.

## What to do instead

§32's signature together with the operator's own login, and — where the moment of signing must
be re-confirmed — asking for that user's password again at signing. Both prove a person, and
neither stores a body part.

## What would change the answer

A written regulatory requirement for biometric confirmation. Even then: a dedicated scanner whose
SDK returns *match / no match* against an identity system the plant already runs, with this system
storing only "verified by device X at time T" — **never** the print or its template.

---

# 34. A voided sync kept the assets and dropped the round's answers — **built (`V14`)**

*Raised on 2026-11-09 as: "sheet 42 was taken from the operator and its data arrived as voided —
only the assets are there. Aren't the round's question answers kept?"* They are not, and nothing
on the server holds them.

> **Built on 2026-11-09, as described below.** The behaviour now lives in
> [log-sheets.md](log-sheets.md), [schema.md](schema.md) (`V14`) and AGENTS.md #180. This section
> is kept for the facts that found it and for the one decision likely to be re-opened — a column
> of its own rather than a reshaped `payload`.

## What happened before V14

| Fact | Where |
|---|---|
| A final submission the server will not accept because the sheet moved on — completed by someone else, no longer assigned to the sender, cancelled — is **kept, not dropped**, in `log_sheet_void_submissions`. Every one of the five refusal points goes through one method | `LogSheetService.voidSubmission` |
| What it keeps is `entriesToPayload(dto.getEntries())` — the per-asset readings and nothing else. `payload` is typed `List<Map<String,Object>>`, one element per asset | `LogSheetVoidSubmission.payload` |
| The tablet sends the round's answers **in that same request** as `sheetFormData` (omitted only when the round asks nothing). On the void path nothing reads it, so it is discarded | PWA `services/sync/logSheetSync.ts`; `voidSubmission` |
| The review page renders payload rows only, so there is nothing for it to show | `LogSheetVoidSubmissionViewService.toRows`, `log-sheet-void-submission.html` |
| Media named by a void payload is protected from the per-field cleanup; a **round-level** photo named only by the discarded answers is not, and can be deleted as a leftover once that field is full | `AttachmentService.protectedAttachmentIds` / `enforceCount` |
| A progress push from someone who no longer owns the round is refused **without being stored** — by design; the device keeps it and archives it (backend AGENTS.md #179). So the final submit is the only route by which a departed operator's answers reach the server, and it is the route that drops them | `refuseProgressIfNotOpenForThisActor` |
| On the tablet, the refused sheet stays with all its local data — answers included — marked `syncStatus: 'failed'`, `lastSubmitOutcome: 'SUPERSEDED'` / `'CANCELLED'`. Until that device's data is cleared, it is the **only** copy | PWA `services/sync/index.ts` |

## Found on

Sheet 42 in the operational database, read only. Template 1, two frozen round questions, 47
assets. Operator 9 claimed it and completed it on the tablet at 13:25:55; user 4 took it over 19
seconds later; the sync arrived after the takeover and was voided («This log sheet is no longer
assigned to you.»). Void submission 5 holds all 47 assets. The sheet's own `sheet_form_data` is
null, it has no round revisions, and no table holds what operator 9 answered — if they answered.

## Why it was high priority

`schema.md` states the reason this table exists: *refusing to store it would destroy real field
data because of a timing problem*. For the round's own answers that is exactly what happens, on
every takeover, cancellation or double completion of a round that asks questions — and for an
asset-less round it is **everything** the operator did. It is the same class of defect as the
archive path fixed in AGENTS.md #179 (answers counted as "no work"), one tier further along:
delivered to the server, and lost there.

## What was built

1. **`V14__void_submission_round_answers.sql`**: `ALTER TABLE log_sheet_void_submissions ADD
   COLUMN sheet_form_data JSONB;` — nullable, no backfill (there is nothing to backfill from).
   **A column, not a reshaped `payload`:** existing rows are a JSON array that both of its readers
   iterate as assets (the review page and the attachment protection). A synthetic "round"
   element, or turning the array into an object, makes each of them — and every later reader —
   learn a special case — and a reader that does not is how a set of answers gets labelled as an asset
   with no name.
2. **`voidSubmission` stores `dto.getSheetFormData()` as it arrived**, under the same rule as the
   entries: no key filtering, no validation. The review page is where a reviewer sees what came;
   a void must never fail, because failing it would turn "kept for review" back into "lost".
3. **The review page shows «پرسش‌های این کار»** above the assets, labelled by
   `LogSheetFieldService.resolveForSheet(sheet)` — the one rule every client uses (AGENTS.md
   #177) — with round-level media resolved from the sheet's attachments where `asset_id` is null.
   The detail page's row says when a void carries round answers.
4. **`protectedAttachmentIds` also reads `sheet_form_data`** of every void submission on the
   sheet, so a photo the departed operator attached to a round question is never reclaimed.
5. **Tests** — an integration test per refusal reason (takeover, cancel, completed by someone
   else) whose late submit carries `sheetFormData`: the void row holds it, the page renders it, a
   round-level photo named only there survives a full field; and a submit without `sheetFormData`
   leaves the column null, so a round with no questions stores exactly what it stores today.
6. **Docs in the same commit**: `schema.md` (the column and the `V14` row), `log-sheets.md` (what a
   void keeps), an AGENTS.md entry, and `CLAUDE.md`'s "next new change is `V15`".

**No PWA change**: the device already sends the answers. **Not covered**: answers already
discarded, such as sheet 42's. They exist, if anywhere, on the operator's tablet — do not clear
that device's app data until somebody has read them off it.

---

# 35. A voided sync's photos never reached the server — «فایل پیوست در دسترس نیست» — **built (`V15`)**

*Raised on 2026-11-09 as: "sheet 52 has a voided sync, and an image field on an asset and one in
the round's questions both say «فایل پیوست در دسترس نیست». Why — and is that right?"* Not built.
The device half — the same photos holding the pending badge up forever — is the PWA's roadmap §16.

> **Built on 2026-11-09 as option B below**, with option A's wording for a file not delivered yet.
> The behaviour now lives in [security.md](security.md) (the upload exception),
> [schema.md](schema.md) (`V15`), [log-sheets.md](log-sheets.md) and AGENTS.md #181. Kept for the
> facts that found it and for the list of live-round readers the marked row must stay out of.
>
> **The production review of the same day added two guards.** The uploader's own retry of a file
> already stored is answered with that row, not a 403 (a delivered file whose response was lost
> was being reported to the tablet as refused). And on the device a voided round's photograph
> parked by a 403 is **never** deleted with its sheet — before, the week-old-failed-sheet cleanup
> took parked rows with it, so the wrong deploy order would have lost them. **Known and accepted:**
> when a round is completed by somebody else while the operator is still its assignee, the
> operator may still write it, so their late photographs are stored as ordinary rows rather than
> as evidence — kept and protected by the void's reference, visible on the review page, but
> counted against that field's ceiling if the round is ever reopened.

## What happened before V15

| Fact | Where |
|---|---|
| A late submission from somebody the sheet no longer belongs to is **kept** as a void, readings and (since V14) round answers included — and those readings name their photos by id | `LogSheetService.voidSubmission` |
| Photos travel separately, one upload per file, **after** the submit in each sync pass | PWA `services/sync/index.ts`, `attachmentSync.ts` |
| An upload is accepted only from somebody who may still write the sheet. Once a takeover, reassignment or release has moved it, the departed operator gets **403** «This log sheet is not yours to change» | `AttachmentService.upload` → `LogSheetAccessService.requireWritableLogSheet`; pinned by `stopsAllowingItTheMomentTheSheetLeavesTheirHands` |
| So the readings are kept and the files they name are refused — the same split the `isOwnWork` javadoc records for operators moved between units ("the readings were accepted, and the photographs (403) … were not"), on a path that branch does not cover | `LogSheetAccessService.isOwnWork` |
| The review page resolves each named id against the sheet's attachment rows; an id with no row renders «فایل پیوست در دسترس نیست» | `FormDataViewHelper`, `fragments/void-field-table.html` |
| The tablet keeps the bytes: a 403 is deliberately **not** a permanent failure, so the row stays queued and is never purged | PWA `attachmentSync.isPermanentFailure` |

## Found on

Sheet 52, read only. Operator 9 completed it on the tablet at 16:02:46; user 4 took it over at
16:02:54; the sync arrived at 16:03:14 and was voided. Void 8 names
`f6a001ad-4962-475c-b862-01988cf236b4` (field `Pic`, asset 2542) and
`88498457-3287-4a6a-8bb6-0e50ba79627f` (the round's `HasPic`). `attachments` holds **no row at
all** for sheet 52. The two photographs exist only on operator 9's tablet.

## Is this the right behaviour?

**No.** The message is accurate — the file is not on the server — but the outcome contradicts the
reason the void table exists: the operator did the work, and a timing problem must not destroy
it. A photograph is often the most important part of that work (the leak, the gauge, the damage),
and it is the part that is lost. Nothing on the review page says the file may still be on a
tablet, so a reviewer reads "missing" as "broken" rather than "not delivered".

Leaving the 403 exactly as it is would be right **only** if a void were a record that something
was *sent*, not of *what*. It is meant to be the latter.

What must **not** change is the rule the 403 enforces for live work: a departed operator must not
be able to add a photo to, or delete one from, the round somebody else now owns. Any fix has to
keep that.

## Options

**A. Leave it, and say it honestly.** Keep the 403; change the review page's wording for a void
to «این فایل به سرور نرسید — کار پیش از ارسال پیوست از اپراتور گرفته شد؛ ممکن است هنوز روی
دستگاه او باشد». No migration, a template change. The evidence stays lost to the server.

**B. A void-evidence upload path — recommended.** Accept an upload that the **live** rule refuses
when, and only when, it is evidence for a void:

- the caller is the void's `submitted_by_user_id`;
- the id is named **by that void** — in `payload` for the same asset and field key, or in
  `sheet_form_data` for the same round question — so a departed operator can deliver exactly the
  files they already declared, and nothing else;
- the usual kind, size and duration limits apply; the per-field **count** limit is the void's own,
  not the live round's.

Stored as an ordinary attachment row with a new nullable **`attachments.void_submission_id`**
(next migration, `V15`). That column is what keeps the live round untouched, and each of these is
a place that must learn it:

- **the per-field ceiling** (`AttachmentService.attachmentsFor` / `enforceCount`) ignores such
  rows — otherwise the departed operator's photos fill the new owner's slots;
- **adoption** (`adoptIntoFieldReference`, which heals a missing reference into `form_data`) must
  never run for them — it would write the departed operator's photo into the new owner's reading;
- **the bundle** and **the integration API** leave them out — the new owner's tablet must not see
  them as part of the round;
- **delete** refuses them, like any delivered evidence;
- **the review page** resolves them exactly as today, so the two messages on sheet 52 become two
  photographs.

The device half (PWA §16) routes a voided round's queued files to this path instead of the live
one, and stops counting them once they are delivered or refused for good.

**C. Upload photos before the submit in each pass.** Narrows the window and does not close it:
on sheet 52 the takeover came before the tablet's next pass at all. Worth doing only as an
addition to B, never instead of it.

## Order

A today if B will take a while — it is a sentence, and it stops reviewers reading a delivery
problem as a fault. Then B with PWA §16. Until B ships, nothing must purge those files from the
tablet: they are the only copy.

## What would make it urgent

The first takeover of a round whose evidence is photographic — a leak, a damaged guard, a gauge
out of range — where the reviewer needs the picture and it exists only on a tablet that is about
to be reset.

---

# 36. A threshold that applies only in one state of the equipment — **built (no migration)**

> An operator asked for «اگر دارایی روشن بود و آمپر صفر بود هشدار بده». This is what it turned
> into, and the entry is kept for the decisions that will otherwise be re-opened and for the
> things left undone.

## The request, and why the obvious answer is wrong twice

The first idea was to set the danger **minimum to zero** on the current, and to tell operators to
leave the box empty when the asset is off.

It fails twice, and both failures are silent:

1. **It never fires.** `NumericRange.contains` is a **closed** interval, so `0 < 0` is false and a
   reading of zero is *inside* `[0, ∞)`. The only readings that breach are negative, which an
   ammeter never produces. No alert, no error, no clue. (AGENTS.md #194 pins it.)
2. **Even with a real threshold it alerts on every stopped machine**, which is the nuisance alarm
   `alarms.md` exists to prevent; and the mitigation «leave it blank when it is off» moves the
   logic into the operator's head every round, makes *not applicable* indistinguishable from *not
   read* (where the alarm history neither counts nor resets), and rules out `required`.

And it cannot express the mirror fault — «خاموش اعلام شده ولی جریان می‌کشد», a stuck contactor —
at all. One field, one band, one state.

## The standard, since it has one

ISA-18.2 / IEC 62682, which this project already follows for alarms:

| Term | Meaning here |
|---|---|
| **State-based alarming** | the threshold's relevance depends on the equipment's state |
| **Suppressed by design** | the condition is not evaluated in a state where it does not apply — as against *shelving* (the operator's act) and *out of service* (maintenance's) |
| **Discrepancy alarm** | the fault itself: an indicated state that does not match the measured feedback («fail to start», run-feedback mismatch) |

The physical note that goes with it: «no current» is conventionally **a percentage of full-load
current**, not exactly zero. A CT on a stopped motor reads noise and a drive at idle draws
magnetising current, so a zero-exact test is the wrong test even when it works. 15% of FLA is the
number this was built around.

## What was built

`validation.conditions` — a list of `{when, …thresholds}` on a `number` / `select` /
`multiselect` field, evaluated against the entry's own `form_data`. The behaviour is
[schema.md](schema.md), [log-sheets.md](log-sheets.md) and [alarms.md](alarms.md); the traps are
AGENTS.md #194–#196.

**No migration.** `validation` is jsonb, the key is additive, and an older reader ignoring it
behaves exactly as it did before.

## The decisions, and why they went that way

1. **The gate lives in `validation`, not in a rule table.** This codebase splits *what counts as a
   breach* (frozen into `log_sheets.field_definitions_snapshot`) from *how many breaches make an
   alarm* (`alarm_rules`, frozen onto the alarm row). A gate answers the first question. Putting it
   in a rule table would make tomorrow's edit re-judge every round ever walked — the opposite of
   the guarantee the snapshot exists for. It also means the entire alarm stack (consecutive
   counting, escalation, clear-after, the watermark, the webhook) and the per-asset override work
   unchanged.
2. **The alarm identity stays (asset × parameter).** Everything in `alarms.md` rests on it.
3. **A suppressed reading is `OK`, not a fourth kind of reading.** «Not judged» would need a third
   stored list beside `max_severity` and `breached_fields`, because absence from `breached_fields`
   cannot distinguish «fine» from «not judged». `OK` is safe *only* because an unacknowledged alarm
   that returns to normal stays open — see «what is left» below.
4. **The value is still recorded in the excluded state.** Suppressing the judgement, not the data,
   is what removes the operator's part in it entirely: nobody has to remember to leave a box empty,
   the trend keeps its points, and the data-quality pages keep counting the asset as read.
5. **A condition that declares any threshold key states them completely**; an asset override's
   omitted key keeps the class's. A condition is a statement about a state, an override is a layer.
6. **A closed operator set, never an expression.** `FieldGateOperators` is eight validated
   operators. A parser reachable from an admin form is a scripting engine in a jsonb column.
7. **Refused, not dropped.** A gate naming a parameter that does not exist *suppresses* the field
   rather than degrading to «unconditional», so a danger band somebody believes they configured
   would judge nothing. Both editors refuse it.
8. **The web fill page withholds its LIVE colouring for a gated field.** `log-sheet-fill.js` knows
   nothing about conditions, and teaching it would be a third implementation of the judgement
   beside Java and the PWA's TypeScript (AGENTS.md #189). The server still judges on save, and the
   band chip carries a «فقط وقتی …» chip so nothing is shown as unconditional.

## The two faults, and the shape that gives each its own response

ISA-18.2 wants one alarm = one condition = one response. Both halves of the discrepancy are
expressible, and they belong on **different parameters**:

```json
// on `ampere` — «running but not drawing current»
{ "danger": { "min": 4.5, "max": 34.8 },
  "conditions": [ { "when": { "field": "status", "op": "in", "values": ["روشن"] } } ] }

// on `status` — «declared stopped but drawing current»
{ "options": ["روشن", "خاموش"],
  "conditions": [ { "when":  { "field": "ampere", "op": "gte", "value": 4.5 },
                    "dangerOptions": ["خاموش"] } ] }
```

Two specific alarm rules, two «اقدام موردانتظار». Putting both on `ampere` would collapse two
faults with two responses into one alarm with one.

## What is left

1. **The editor writes one condition per field.** The stored shape is a list and the evaluation
   walks it first-match, so a second state needs no migration — only a control. Until there is one,
   the editor shows the first and says so where the administrator can see it.
2. **Suppressed as «not evaluated» rather than `OK`.** Today a standby machine's rounds break a
   run and count toward clear-after. That is right for «running but no current» — the machine
   being stopped genuinely ends the condition — and the existing «an unacknowledged alarm stays
   open» rule keeps it safe. **What would make it urgent:** a plant where a gated parameter's
   excluded state is the *common* one and alarms are being cleared by it rather than by anybody
   looking. The change is a `suppressed_fields` column on `log_sheet_entries` plus a fourth kind
   of reading in `AlarmCondition`; the fast path in `AlarmReadingHistory.severityOf` is what needs
   it, since the stored columns cannot answer today.
3. **A condition spanning two assets, or arithmetic** («the delta between these two readings»,
   «above the other pump's current»). Not expressible: a gate reads a sibling's value on the same
   entry. That is the `alarm_conditions` table of §11's original sketch, and it is the point at
   which a real expression evaluator becomes unavoidable. **What would make it urgent:** a pair of
   assets the plant judges together, which nothing has asked for yet.
4. **A sheet-level question cannot be gated** — it belongs to the round, so there is no per-asset
   `form_data` to read. Gating one on another *sheet-level* answer is a small change
   (`sheet_form_data` is the sibling map) and is not built because nothing has asked for it.
5. **A parameter the asset adds under `FULL` gets no gate until the page is reloaded**, because the
   cloned template row carries no `gateRow` marker. Harmless — the marker's absence means «say
   nothing», so nothing is cleared.
6. **The web fill page has no live colouring for a gated field** (decision 8). The PWA does, so a
   tablet operator sees the colour change as they type and a web operator does not until save.
   Closing it means either a gate evaluator in `log-sheet-fill.js` — a third copy of the
   judgement — or moving that page's colouring to a server round trip.

## Found while verifying it, and fixed

Worth recording because the failure mode is the one this whole entry is about — a rule that reads
as configured and does nothing.

**The device's live colouring did not work at all in the first version.** It subscribed to the
entry's other answers through the form's `fieldPrefix`, and **neither caller passes one**:
`LogSheetFillPage` and `SheetQuestionsCard` both name their fields at the root. So every gated
field resolved to «no siblings available» and was suppressed — no colour, ever — while the server
judged the same reading correctly and stored the right verdict. No data was lost and no operator
was blocked, which is exactly why nothing surfaced it: the only symptom was a hint that never
changed.

Two things came out of it. The decision «does this field subscribe, and to what» is now a pure
function in `forms/gateSources.ts` with its own regression test, because this project has **no
React render tests** (vitest runs on `node`, there is no jsdom) and a decision left inside a
component cannot be pinned. And the subscription was merged into the watch the component already
had, after reading react-hook-form's source: **`disabled` does not prevent subscribing**, only the
re-render, so «a second watch that is disabled anyway» would have been a second live subscriber on
every field. Both are in the PWA's `AGENTS.md`; the numbers are in
[performance.md](performance.md).

---

# 37. Position and equipment — what is installed where, and what a swap must carry

*Raised as: "every asset is really a position — asset 0101A is a pump slot that may hold a
steam-driven pump from maker A or an electric pump from maker B, each with its own parameters.
Log sheets are filled per asset, and it feels as if the class belongs on the device, not on the
position."*

**Status: analysed 2026-11-14, nothing built.** The model is already the standard one; the data,
and five paths around a swap, are not. This section records which is which, so the next person
neither rebuilds the model nor assumes the swap path works. [§1](#1-sub-assets--a-component-that-belongs-to-another-asset)
is the other half: §1 asks what a *component* is, this asks what a *position holds*.

## What the model already says

| Standard concept | Here | Holds |
|---|---|---|
| **Functional location** (ISO 14224, IEC 81346, SAP `FLOC`) — *what must be done here* | `sub_functions`: the P&ID code, the NFC tag bolted to the position, unit ownership through `location_units` | ✅ |
| **Equipment** — the serialised object doing it | `asset_entries`, one active per position (`ux_asset_entries_active_sub_function`), any number retired | ✅ |
| The class belongs to the equipment | `asset_entries.class_id` — **not** a column of `sub_functions` | ✅ — the instinct in the question is already the model |
| A swap | retire the asset, create a new one under the same sub-function; an inherited tag is released (`AssetEntryService.applyNfcInheritance`) | ✅ |
| A round shows the form of whatever is installed | the snapshot covers every class among the resolved assets (`LogSheetGenerationService`, the `classIds` set before `captureSnapshot`) | ✅ |
| A reading remembers both | `log_sheet_entries.asset_id`, plus copies of `sub_function_code` and `sub_function_tag` | ✅ |

## What the data says — the local copy of the operational database, 2026-11-14

| Measure | Value |
|---|---|
| Sub-functions / assets | **10,900 / 10,900**, exactly one each; not one retired asset |
| Asset code | the position's code prefixed `ASET-` (`00-P-001A` → `ASET-00-P-001A`); asset name = position name |
| Equipment identity — maker, model, serial, driver type, install date | **no column exists** |
| A pump and its motor | **separate, flat positions**: `PK-2205-P1A` (`Pumps`) beside `PK-2205-PM1A` (`Electric Motor`); no sub-function has a parent (0 nested) |
| The `Pumps` class | carries `Ampere` — a parameter of the **driver**, meaningless on a turbine-driven pump |
| Assets with bands of their own | 84 (`RANGES_ONLY`) |

The asset row is used as a mirror of its position. That is why it *feels* like "asset = position":
in the data it is; in the model it is not.

## The standard

- **Two kinds of measuring point.** *Process* points — discharge pressure, flow, fluid temperature
  — belong to the position: they describe the service and continue across a swap. *Machine*
  points — bearing temperature, seal pressure, motor current, turbine steam pressure, speed —
  belong to the equipment. SAP PM allows a measuring point on either object for exactly this
  reason.
- **The driver is outside the pump's boundary** (ISO 14224's taxonomy): an electric motor and a
  steam turbine are equipment units of their own classes. "A steam pump or an electric pump" is
  really "which driver is installed at the driver's position" — and the plant's own tag list
  already says so, with `P` and `PM`.
- **Maker and model are attributes, not classes.** §20 measured 507 distinct names for 1,555
  pumps; a class per maker explodes the same way a class per asset did.
- **Two kinds of limit.** The process operating window (API RP 584's *integrity operating
  windows*) belongs to the position; the OEM limit belongs to the machine. Only the second layer
  exists today (`field_overrides`, §20).
- **Installation is a time segment.** Equipment is installed at a position for a period, and may
  sit in a workshop or a store between periods — SAP keeps this as the equipment's usage list.

## Where each parameter belongs

| Kind | Home | Example |
|---|---|---|
| Process | the position — for now the **parent class**, under one `field_key`, so a trend still joins across a swap | discharge pressure |
| Pump mechanical | the pump class or sub-class | seal pressure and temperature, bearing housing level |
| Driver | the driver's own class — `Electric Motor`, a new `Steam Turbine` | current; steam pressure, speed |
| Nameplate | the equipment, recorded once, never per round | maker, model, serial, rated power |

## Sub-classes: what they solve, and the three conditions

A difference fixed by design — position A motor-driven and B turbine-driven, a centrifugal against
a dosing pump — needs **no code**: a sub-class under `Pumps`, and each asset's `class_id` pointing
at it. The owner's chosen direction (2026-11-14) is exactly this, plus identity columns on the
asset. Three conditions, each found in the code:

1. **The parent carries only what every sub-class shares.** A sub-class can *replace* a parent's
   field and cannot *remove* one: `AssetFieldResolver.flattenClassChain` skips a disabled child
   row, so the parent's survives. `Ampere` therefore has to leave `Pumps` — a data change done
   with AGENTS.md #157 in mind (the hard delete is refused once readings name the key; disable it
   on the parent, define it on the sub-class or the driver class; old sheets keep rendering from
   their snapshots), not one click.
2. **One meaning, one `field_key`** across sub-classes — which keeping shared fields on the parent
   guarantees.
3. **One level** (`trg_asset_classes_single_level`). Two axes — pump type × drive type — either
   combine into one level («سانتریفیوژ موتوری») or, better, the drive axis moves to the driver's
   own position, which the tag list already has.

Sub-class on **a difference in the parameter list**. A difference only in limits is
`field_overrides` on the asset.

## The one path that must not be used

The panel lets a user change an asset's class and description in place: nothing guards
`AssetEntryService.update`. Done for a swap, old readings keep their form (snapshot), but the
asset's history, reports and alarms then attribute machine A's readings to machine B's identity
— maker and serial are not copied onto readings — and machine A's band overrides stay on
machine B. **A swap is retire + a new asset**, always.

## The gaps — what a real swap does not carry today

| # | Gap | Where | What the standard expects |
|---|---|---|---|
| 1 | No equipment identity | `asset_entries` | fixed columns (maker, model, serial, install date) and class-declared nameplate attributes — **not** `field_definitions`, which are read every round |
| 2 | A driver parameter on the driven class | `Pumps.Ampere`; `flattenClassChain` | the conditions above |
| 3 | An `EXPLICIT` template lists `asset_id`. After a swap **the position silently leaves the round** — the retired asset is filtered out, the new one was never listed | `LogSheetGenerationService.resolveExplicitAssets` | a route is a list of positions; at the least, the swap re-points the template rows. `SCOPE` templates are unaffected — they resolve at generation |
| 4 | Bands live on the asset, so a swap **loses the position's process limits** (and correctly loses the machine's) | `asset_entries.field_overrides` | two layers: operating window on the position, OEM limit on the equipment |
| 5 | Where an asset has been is not recorded: `sub_function_id` is editable and its prior value is lost; there is no «in the workshop» state (`sub_function_id NOT NULL`) | `AssetEntryService.update`; `asset_activation_history` has no position column | an installation log in time segments |
| 6 | Reports key on `asset_id`, so a position's process trend splits at a swap | the parameter reports | process parameters by position, machine parameters by equipment. The data exists (`log_sheet_entries.sub_function_code`), the view does not; the integration API already publishes `subFunctionCode` |
| 7 | An open alarm on the retired asset is untouched by the swap, and no reading will ever clear it | `alarms (asset_id, field_definition_id)`; `AssetEntryService` has no alarm code | the swap closes it with a reason |
| 8 | A round open at the moment of the swap still carries the old asset and its form, and its tag copy matches the old entry | the sheet's frozen entries | a decision: regenerate it, or flag it |
| 9 | A swap is two manual steps whose order matters | the panel | one «تعویض تجهیز» action that does 3, 4, 5, 7 and 8 together |
| 10 | A `SCOPE` template takes one class, so «a pump and its motor» on one round needs `EXPLICIT` (and gap 3); the pump and its driver are not linked at all | `log_sheet_templates.class_id` | §1 Option A — the motor's position as a child of the pump's, no migration |

## Which situation needs what

| Situation | Sub-classes and identity columns enough? |
|---|---|
| The driver type at each position is fixed by design | **yes, completely** |
| An occasional swap, on `SCOPE` templates | **yes**, with a manual checklist at the swap: close the alarm, re-enter the process bands, check open rounds |
| Swaps on `EXPLICIT` templates, or frequent swaps | **no** — gap 9 is needed |

## The driver — what it is, where it goes, and the direction chosen (2026-11-14)

**Deferred by the owner: recorded here, to be taken up later.**

A pump is two machines on one shaft: the **pump** itself — casing, impeller, seals, bearings — which
moves the fluid, and the **driver** that turns it: an electric motor, a steam turbine, more rarely
a diesel engine or a gas turbine. «A steam pump» and «an electric pump» in the original question
are a turbine-driven and a motor-driven pump, and that is where most of the difference in their
parameters comes from:

| Part | Motor-driven | Turbine-driven |
|---|---|---|
| The pump | discharge pressure, seal pressure and temperature, bearing housing level | **the same** |
| The driver | current (`Ampere`), winding temperature | steam inlet and exhaust pressure, speed, governor and trip state |

A refinery's usual arrangement makes the difference permanent by design: a main pump `…A` driven
by a motor and its spare `…B` by a turbine, so that the service survives a power failure.

### Two places a driver can live

| | **a. A sub-class of `Pumps` per drive type** — the owner's direction | **b. Its own position and equipment** — ISO 14224's boundary |
|---|---|---|
| Shape | `Pumps` → «پمپ برقی», «پمپ توربین بخار», …; the driver's parameters on the sub-class, the pump's on the parent | the motor or turbine at its own sub-function, with its own class (`Electric Motor`, a new `Steam Turbine`) — the plant's tag list already does this for motors (`…-PM…`) |
| One form at one stop | **yes** — pump and driver on one entry | no — two entries, two scans, unless §1's «one scan, several forms» is built |
| Driver history apart from the pump | no | yes |
| Code | **none** | none for the model; §1's matcher change for a single stop |

### What choosing (a) does

- **The form.** Each sub-class shows its own driver parameters and inherits the pump's from the
  parent. `Ampere` must leave `Pumps` for the motor-driven sub-class first — a sub-class cannot
  remove a parent's field (condition 1 above), so a turbine-driven sub-class would otherwise ask
  for a current.
- **Templates.** A template naming `Pumps` gathers every sub-class's assets (one level, by
  design); one naming a sub-class gathers only that drive type.
- **Reports and trends.** A pump parameter keeps one `field_key` across every sub-class and joins;
  a driver parameter exists only where its sub-class declares it.
- **Alarms.** A rule on a driver parameter reaches only the assets of the sub-class that has it.

### When the drive type at a position changes: change the asset's class in place

**The owner's direction**, and it contradicts *The one path that must not be used* above only
partly — it is acceptable **because, and as long as, the asset row is treated as the position**,
which the data already does (one asset per sub-function, 10,900 of each). What keeps it safe, and
what to check each time:

- **History stays readable.** A round already raised renders from its own snapshot, and every
  reading carries the `class_id` it was taken under, so old readings keep their old form after the
  class changes.
- **Identity must not ride on that row unversioned.** If maker and serial are added to the asset
  (gap 1) and are overwritten at the change, every earlier reading is attributed to the new
  machine. Either keep identity off the row, or record the change as a dated fact (gap 5).
- **Before changing, check four things:** an open alarm on a parameter the new sub-class does not
  have (it will never clear — gap 7); the asset's `field_overrides` naming keys the new class lacks
  (dropped at the next save of the asset); a round already raised for this asset (it keeps the old
  form — gap 8); and an `EXPLICIT` template (unaffected here, since the asset id does not change —
  the one advantage of this route over retire-and-replace).
- **The change of class is not kept anywhere as a dated fact** that a report reads. If this becomes
  the normal way a drive type changes, it deserves a history row like `asset_activation_history`.

## Suggested order

1. **No code.** A `Steam Turbine` class; `Ampere` moved to the driver; sub-classes by pump type; one
   pilot unit modelled with real equipment. The 10,900 existing rows need not be recreated:
   filling identity on them turns each into «the equipment installed here now».
2. Identity columns — gap 1, a migration of its own.
3. The replace action — gaps 3, 7, 8, 9. **Its first piece stands alone and comes first** ([below](#swap-silent-drop)).
4. The installation log, and position-level reports and bands — gaps 4, 5, 6.
5. Only if needed: a pump grouped with its driver, and «one scan, several forms» (§1).

<a id="swap-silent-drop"></a>
### First and alone: an asset that leaves the rounds without a word (gap 3, recorded 2027-01-02)

**Built 2027-01-02 (V92, issue R-88):** [log-sheets.md](log-sheets.md#inactive-in-a-list). The case it answers: a template «عملیات روزانه پمپ‌ها» with a hand-picked list names P-101, P-102 and P-103. P-102 is made inactive and its replacement is registered as a new
asset on the same position. From the next occurrence the round has two pumps, looks complete at two of two, and compliance stays 100%. Nobody is told.

- `LogSheetGenerationService.resolveExplicitAssets` leaves inactive assets out on purpose, and keeps their row so that reactivating brings them back. Neither `AssetEntryService.update` nor the generator says so.
- The new pump does appear under «دارایی‌های بدون قرائت» in «کیفیت داده», but only to somebody who looks there, among every other unread asset, and without the template's name. The retired one does not: that list is of active assets.
- `SCOPE` templates are not affected: the replacement enters by itself when its class is the template's.

What to build: (a) on making an asset inactive, name the active hand-picked templates that hold it, before the save (deleting it is already refused while a template lists it, `MasterDataDeleteService`); (b) on the list and page of templates a mark «۱ تجهیز غیرفعال در فهرست», with the codes and a filter,
which also finds the cases that already happened; (c) on the same mark, «جایگزینی» with the active asset of the same position, which changes that one row of the list and nothing else, after the person confirms. Never by itself: a position may be out of service on purpose.
**Done means** the count is right for a template with none, one and every asset inactive; a scheduled occurrence still runs; and a replacement is in the next round and not in the one already issued.

## Still open

- Is the driver type at each position fixed by design, or is equipment swapped over time? This
  decides whether anything past step 2 is needed.
- Do the motor and the turbine carry chips of their own, and does the operator read a pump and
  its driver at one stop, on one form?
- Are repaired machines installed elsewhere (rotable spares), with their history expected to
  follow them?
- Is a process limit set per position or per machine?

## What would make it urgent

- The first turbine-driven pump whose form asks for its current.

---

# 38. Field observations — a defect seen in passing, raised as a maintenance notification

*Raised as: "rounds cover scheduled readings, but an operator walking past may see that some
equipment is faulty and has to record it for condition-based maintenance. What are the options,
and what is the standard?"*

**Status: analysed 2026-11-14, nothing built.** The first concrete user of the ad-hoc carrier of
§22c and of the platform in §39. Written apart because its fields, its lifecycle and its
destination are specific, and were settled here.

**2026-11-25 amendment.** The form carrier, schema pinning and form-owned attachments now exist.
For an operator who must select the affected parameters immediately after an offline scan, use
[§53B](#cbm-offline). It supersedes this section's raw-tag-only recommendation and its original
build order. Symptom codes, triage and CMMS handoff below remain separate product decisions.

**2027-01-02.** [§89](#form-equipment-and-units) is the way chosen to build what is left: general settings of the form builder and of
the maintenance need, not a module of its own.

## It is not a reading

| | Scheduled reading | Field observation |
|---|---|---|
| Started by | the schedule | what somebody saw |
| By whom | the responsible unit, assigned | **anyone** passing |
| Produces | values judged against limits | a problem somebody has to act on |
| SAP PM | measurement document | notification (M1 / M2) |
| Maximo | meter reading | service request |
| Measured by | coverage, breaches | time to triage, time to action, repeat defects |

## The standard

- **ISO 14224.** A failure or maintenance record carries the equipment and its position, a
  **failure mode coded per equipment class** (leak, vibration, noise, overheating …), a
  **severity** — critical / degraded / incipient — and a **detection method**, one value of which
  is *casual observation*: this scenario exactly. Rounds are *periodic condition monitoring*.
  Recording the two apart is what later shows which of them actually finds failures.
- **RCM's P–F curve.** The operator's senses — sight, sound, smell, touch — detect a *potential*
  failure before the functional one. The record is worth having because it buys a planned job
  before the stop; that is the link to CBM.
- **TPM autonomous maintenance** — the operator's defect tag. The lesson that method learned the
  hard way: **a loop not closed with the reporter ends the reporting within months.**
- **The CMMS is the system of record for work.** This system captures and hands over; it does not
  hold work orders.

## The minimum form

| Part | Content |
|---|---|
| Where | the **position**, by scan, plus a copy of the **equipment installed at that moment** — §37: the position is what is scanned, the equipment is what is faulty |
| What | a symptom code from a **short** per-class list, plus free text |
| How bad | three levels in the operator's words: «باید فوراً متوقف شود» / «کار می‌کند ولی مشکل دارد» / «نشانه‌ی اولیه» |
| Running state | running normally / running degraded / stopped |
| Evidence | photo, video, voice — nobody acts on a defect without a picture |
| Who, when | device time and server time, as everywhere else in this system |

Two behaviours make it work: **the open observations on the same equipment are shown before a new
one is filed**, so the operator adds to one rather than duplicating it; and **the closing reason
reaches the reporter**.

## Lifecycle

```
NEW ──► TRIAGED ──┬── no action (with a reason)
                  ├── monitor — watched on the next rounds
                  ├── work request → CMMS (its number kept here)
                  └── immediate — an asset status request (the existing mechanism)
                         ▼
                      CLOSED — the reason is shown to the reporter
```

## What exists today

| Piece | State |
|---|---|
| `Description` and `Picture` on `Pumps` and `Electric Motor` | an observation **inside** a round, for the assets **on** it — never a passer-by |
| Asset status request | from a round's status field, or filed by hand by a supervisor; a status only, no description or photo from the operator |
| `nfc_fault_reports` | **the right shape** — created on the device, `client_action_id` idempotency, a review queue — but `log_sheet_id NOT NULL`, and only for a broken chip |
| The tablet | **no flow that starts outside a round.** `NfcInspectPage` is admin-only and online-only; the `subFunctions` and `assetEntries` stores are filled only from round bundles (AGENTS.md, «Mobile data») |
| `attachments` | `log_sheet_id NOT NULL` — a photo with no round has nowhere to go. **The largest blocker** (§13, §22c) |
| Webhooks (V21) | only `ALARM_RAISED`, `ALARM_ESCALATED` and, since V84, `ALARM_REPEATED`; the delivery machinery — receivers, HMAC, `X-Event-Id`, at-least-once — is reusable as it stands |

## Options

| # | Option | Code | For | Against |
|---|---|---|---|---|
| 1 | Description and photo inside rounds | none | exists | no passer-by |
| 2 | A supervisor raises a one-asset custom sheet | none | inherits offline, attachments, reports | backwards: the operator has to phone the supervisor first |
| 3 | The operator raises an «unscheduled round» by scanning | little | inherits everything | **tempting, and wrong**: it pollutes the compliance measures (progress, silent assets, breach rates); the form is the reading form, not an observation form; and the reporter need not belong to the responsible unit |
| 4 | **A dedicated observation record** | medium | **the standard** | a table, a tablet flow, an attachment owner, a triage page |
| 5 | Filed straight into the CMMS's own mobile app | none, if a CMMS exists | the system of record, directly | a second app on the device; no NFC or offline in the same flow |

**Recommended: 4, kept narrow** — a fixed form, not a form builder, built on §39's ad-hoc carrier
so that HSE's forms reuse it rather than repeat it.

**Updated implementation direction.** The following points record the original proposal. For the first release use §53B's grant-scoped equipment directory, historical installation check and existing form/attachment owner. Plant-wide filing requires an explicit grant. The raw-tag-only path supports a general observation awaiting identification. Selecting equipment parameters offline requires verified directory coverage.

## Design points

- **Offline by scan.** The device stores the raw tag string; the server resolves it to the
  position and its installed equipment at sync. No plant registry is needed on the device. For
  untagged equipment: a small cached list of the user's own units' positions, or a free-text
  location.
- **Access unlike every other rule here.** Anyone may file for any equipment; it is routed to the
  responsible unit through `location_units`; the reporter sees their own, a supervisor their
  unit's queue. Decide it before the first query is written (§22c, point 2).
- **Idempotency** by `client_action_id`, as `nfc_fault_reports` already does.
- **Out:** an `OBSERVATION_TRIAGED` event through the V21 receivers; the work-order number that
  comes back is stored. No work order is built here.
- **Measures:** counts by detection method (round against casual observation), time to triage,
  repeat defects per equipment.

## Order

1. The table, filing from the panel, the triage page, the webhook.
2. The tablet flow, with scan and photo — which needs the attachment owner.
3. Symptom codes per class, and the reports over them.
4. Links to rounds: a «monitor» decision leaves a note on the next round for that equipment; a
   danger reading proposes an observation.

## Still open

- Is there a CMMS (SAP PM, Maximo) that should receive these? Its shape decides the outbound
  contract.
- Who triages — the shift supervisor or the maintenance planner?
- Do safety observations — an unsafe condition, an unsafe act — use this channel, or HSE's own
  form (§39)?

## What would make it urgent

- Defects reported by radio or on paper that never reach the CMMS.
- A failure whose signs an operator had seen, with nowhere to record them.

---

# 39. One field-data platform for several departments — carriers, form types, and the boundary with ERP, CMMS and HSE

*Raised as: "one day HSE may want a form to record violations, technical inspection something
else, and other units scheduled work where a form of questions is raised on a schedule and
somebody goes and fills it. What is the right operational shape for a field-data system whose
data will later synchronise with the safety system, the ERP and maintenance?"*

**Status: carrier 3 is built through V32 (2026-11-22).** Form definitions and the units allowed
to file them, submissions (`DRAFT`→`SUBMITTED`→`APPROVED`/`VOIDED`), freeze on the first save,
`reporter_unit_id` copied onto `subject_unit_id` on every write (no second unit picker),
attachments with exactly one owner, panel authoring and fill (lookup picker, signature stamp,
`att-uploader` only after a draft exists), approve/void/reopen for a supervisor of that unit
(reopen keeps the previous answers in `form_submission_revisions`), a late file upload only when
that id is already in `form_data`, per-form navigation under «فرم‌های عملیاتی» (the page is
locked to that form), «همهٔ ارسال‌های فرم» as `GET:/form-submissions/all` (V32, ADMIN by
default), mobile draft/submit, and the lookup lease for fillable forms are in
[schema.md](schema.md) and [security.md](security.md). **Still not built:** fixed CBM/HSE
templates, a review outcome richer than approve/void, an owning-department visibility axis,
Kafka / outbox (§48), and the menu builder (§49). It extends §13 and §22 and **amends §13 in
two places** (below). Read §13 first; most of its decisions stand.

> **Amended by §48 (2026-11-19):** the «one outbound path → CMMS / HSE / ERP / IDMS» in the
> diagram below, step 5 of «Order», and the push-or-pull clarification are one generic event
> publication — an outbox, subscriptions, a webhook transport and an optional Kafka one — not a
> delivery written per destination system. A department's own menu section is §49.

## The boundary — ISA-95 / IEC 62264

Field capture is a **level 3** tool — the execution of operations, maintenance and inspection. The
ERP is **level 4** — master data, plans, cost. One rule above every other: **each data element has
one owner, and no field is synchronised in both directions.**

| Data | Owner | This system |
|---|---|---|
| Positions, equipment, classes | ERP / CMMS — today, the Excel import | a read-only copy, one way in |
| People, organisational units | HR / ERP and AD. **By Excel import — decided 2026-11-14; no live HR connection** | a copy |
| **Readings, answers, media** | **this system** | owner |
| Maintenance notifications, work orders | CMMS | sends the notification, keeps its number |
| Incidents, violations as cases, corrective actions | the HSE system | sends the report, keeps the case number |
| Thickness readings, inspection findings, RBI | the inspection data system (IDMS) | sends the data |

**Non-goals**, in §13's spirit — each will be asked for: work orders, incident investigation,
corrective-action tracking, permit-to-work, RBI calculation.

## One form engine, three carriers

```
      form definition — fields, types, rules, reference lists — frozen per instance
                                  │
   ┌──────────────────────────────┼───────────────────────────────┐
carrier 1                      carrier 2                        carrier 3
scheduled, asset-bound         scheduled, no assets             ad hoc, started by the observer
✅ log sheets                  ✅ V10 NONE + sheet questions    ✅ V29 form_submissions (infra)
   └──────────────────────────────┼───────────────────────────────┘
               one outbound path: events + API → CMMS / HSE / ERP / IDMS  (not built — §48)
```

| Ask | Carrier | State |
|---|---|---|
| Periodic equipment readings | 1 | exists |
| **A unit's scheduled questionnaire that somebody goes and fills** | 2 — a template with `asset_selection_mode = NONE`, sheet-level questions, a category (V19) | **exists today**: scheduling, assignment, offline, attachments, approval, and the integration API's `assets` filter that tells questionnaires from equipment rounds |
| Periodic inspection on equipment (thickness) | 1, with condition-monitoring locations as child positions (§1 Option A) | nearly |
| A CBM observation, a safety violation, an inspection finding | 3 | **the carrier exists (V29–V32)** — an administrator authors forms; no fixed CBM/HSE templates are shipped; §38's triage lifecycle is still unbuilt |

The middle row means a department with scheduled work can start **today, with no code**: a
category such as «چک‌لیست ایمنی» or «بازرسی فنی» and a questions-only template.

**Carrier 3 is not a log sheet** (§22c), for the compliance reasons in §38's option 3.

## A form type — what lets one system serve several departments

Each form type takes a few settings, every one from a **closed list** — not a workflow engine:

| Setting | Safety violation | CBM observation | Inspection finding |
|---|---|---|---|
| Who files | everyone | everyone | inspectors |
| Subject | a place, plus a person or contractor | a position, plus its installed equipment | a position or a CML |
| Who sees | **HSE plant-wide**, and the reporter | the responsible unit, and the reporter | technical inspection |
| Confidentiality | **restricted** — it names a person | normal | normal |
| Review | one step, with an outcome | triage, with an outcome | optional |
| Destination | the HSE system | the CMMS | the IDMS |

## Two amendments to §13

1. **The one review step carries an outcome**, not only approve or reject. §13's «exactly one
   optional approval step» still holds as *one step*; but a CBM triage has to say *no action /
   monitor / sent / immediate*, and the list of outcomes belongs to the form type.
   `approval_status` stays the human decision and `handed_off_at` the transport fact — §13's
   reason for keeping them apart is unchanged — and the outcome is a third column, folded into
   neither.
2. **A third visibility axis: the owning department.** `visibleUnitIds()` cannot say «HSE sees
   every violation in the plant, while the offender's unit supervisor does not see the name».
   `form_grants` (FILL / VIEW_SUBMISSIONS / APPROVE) stays; a `confidential` flag on the form type
   and an owning-department grant are added beside it. Decide it before the first query (§22c,
   point 2).

And one clarification. §13 prefers **pull** for the ERP, and that stands for the ERP. Events that
need a person soon — a triaged observation, a violation — go by **push**, through the V21
receivers generalised from alarms to submissions. Both paths, each for its consumer.

## The rules that make future synchronisation cheap

1. **Business identifiers across the boundary, never database ids**: the position's code, the
   equipment number, the personnel code, the form type's code, a UUID per submission. The pattern
   already exists — the category code (V19), `field_key` (AGENTS.md #157).
2. **Every instance freezes its schema** — exists.
3. **The label is stored beside the code**, `{code, label}` — §13, §31.
4. **A flat, versioned outbound contract** (`v1`), never the internal tree — §13.
5. **Outbox.** The event is written in the transaction and delivered apart from it, at least
   once, with `X-Event-Id` for the receiver to deduplicate — exactly what V21 does for alarms.
6. **Device time and server time**, both kept (integration-api.md §12).
7. **The external reference comes back** — the work-order or case number and its status,
   read-only. That is what closes the loop with the reporter.
8. **Reference data arrives one way.** Excel import is the chosen path; if a live feed ever
   replaces it, using the same codes means no mapping table.
9. **Standard vocabularies in the payload**: ISO 14224 codes for maintenance (failure mode,
   detection method); if the CMMS is SAP, the outbound document shaped like its notification —
   type, catalogue code, functional location, priority.

## Carrier 3 on the tablet

- Offline by scan, the server resolving the tag at sync (§38).
- Reference lists by grant, delivered and removed under the lease of §31, *Phase 2 — the device
  lease*.
- Attachments: a nullable `form_submission_id` with a `CHECK` that exactly one owner is set —
  §13's choice, which keeps both foreign keys and the cascade.
- A ceiling on offline creation before release (§13).

**Shape:** one system, one APK, one sync engine, a hard internal boundary (§13). Splitting it into
services was weighed and declined (§14).

## Order

| Step | What | Code |
|---|---|---|
| 0 | The data-owner table above agreed; the list of external systems that actually exist | — |
| 1 | **Other units' scheduled forms, on carrier 2** | **none** |
| 2 | Lookup lists (§31 Phase 2) — violations need people and contractors, observations need symptom codes | **built** (`V22`, `V23`) |
| 3 | Carrier 3's core: form type, submission, filing from the panel, review with an outcome, grants | **partly built** (`V29`–`V32`): definitions, draft/final, panel fill, approve/void/reopen. A review *outcome* and an owning-department grant are not |
| 4 | The tablet: the offline flow, the scan, the attachment owner | attachment owner **built** (`V29`, one owner). Mobile draft/submit exists. The offline scan in §38 is not |
| 5 | Out: V21 receivers for submissions, the integration API, the external reference | small to medium |
| 6 | Sub-forms — several people in one violation — once real forms are in use | large |

## Risks, worst first

1. Two form-definition languages drifting — `field_definitions` and a second copy of it (§13,
   risk 1).
2. Creep into a workflow engine.
3. Ad-hoc records poured into log sheets, which wrecks the compliance measures.
4. Personal data in violations: restricted visibility, and a retention policy decided with the
   security unit.
5. Two-way synchronisation of the same data.

## Still open

- Which ad-hoc form comes first — the CBM observation or the safety violation.
- Which external systems exist (CMMS, HSE, IDMS), and whether each takes push, pull or both.

## What would make it urgent

- A second unit committing to a form, with a date (§13's trigger, unchanged).
- Records kept on paper that a department then retypes.

---

# 40. An entry limit on a number field — `entryRange` and `integerOnly`

*Raised 2026-11-15: "a number field whose value cannot physically go beyond a known bound — a count
out of a fixed total, a dial with a printed scale — where the bound differs between assets of one
class, and whole numbers are the only sensible answer. Today nothing stops a value outside it."*

**Status: built (2026-11-15), no migration.** The behaviour now lives where it belongs:
[schema.md](schema.md) — `entryRange` and `integerOnly` (the stored shape, the editors, the per-asset
layer), [log-sheets.md §4](log-sheets.md#4-validation-and-severity) — *What is refused, and what is
only judged* (every path and what it does with a value outside the limit), AGENTS.md #210–#212, and
the PWA's `README.md` / `AGENTS.md`. What stays here is the decisions that will otherwise be
re-argued.

## Decided while building

| Decision | Why |
|---|---|
| **At sync, refuse with `VALIDATION_ERROR` — not «accept and flag»** (this section's earlier recommendation) | Reading the code found the premise wrong: a refused submit is not a round the operator cannot reopen. `VALIDATION_ERROR` is exactly the outcome the app answers with correct-and-resubmit (`failedOnFieldValidation`), and it is what a number that is not a number already gets. Accepting would have needed a flag column nobody reads, and would have stored the impossible value into `max_severity` and the alarm evaluation — the false warning the feature exists to remove. Only a build predating the limit can reach it; a current one refuses at entry |
| **Checked in `FormDataValidationSupport.validateNumber`, the one place every write path passes** | the panel's dialog and completion, a round-level question, a progress push and a final submit cannot disagree, because there is one check. Nothing that judges severity reads the limit |
| **The panel's per-asset dialog now runs `validatePartialEntry`** | it stored anything it was sent; with a limit that would have meant «saved» in the dialog and a refusal at «تأیید نهایی», on another screen. The same rule a progress push already had, at no extra query |
| **No native `min` / `max` / `step` on the fill input** | the inputs live in closed dialogs; an invalid hidden control makes «تأیید نهایی» do nothing, silently (AGENTS.md #212). Data attributes, a live message, and the server as the boundary |
| **The tablet does not strip a typed separator on a whole-number field** | dropping it turns `12.5` into `125` — a different reading that may well be inside the limit and saved. The keypad omits the separator (`inputMode: numeric`); a typed one is refused by name |
| **`integerOnly` is the class's only**; a `FULL` asset's added parameter cannot set it | whether a quantity is whole does not vary between machines. An added parameter keeps its own `entryRange` |
| **The device's pre-submit check blocks only on a value it can read as a number** | a device stricter than the server strands a round; what counts as a number is the server's call |

## Found on the way, and fixed with it

Both in the per-asset layer the limit had to travel through, and both about warnings and dangers,
not about the limit:

- **An asset's removal of a class band, gate or limit never reached the round** (AGENTS.md #210) —
  the frozen delta copied only what the resolved field *had*, so a cleared warning band was absent
  from it and replaying kept the class's. Now carried as an explicit `null`. Rounds raised before
  2026-11-15 keep the snapshot they were raised with.
- **A gate on a parameter a `FULL` asset added was dropped by the server's resolver** (AGENTS.md
  #211) while the tablet applied it — the device said `OK`, the server stored `DANGER`, and the
  editor erased the gate on the next save.

## Left

- A limit on a round raised before it existed is never applied — by design, the definition is
  frozen per sheet.
- `entryRange` is not shown on the read-only review of a filled sheet; it refuses at entry and has
  nothing to say about a stored value.

# 41. How long a round stays on the tablet — a setting on the server, not a constant on the device — **built (`V24`)**

*Raised 2026-11-17 by the owner.* **Status: built (`V24`, 2026-11-17).** The behaviour now lives
in [log-sheets.md](log-sheets.md) («How long a round stays on the tablet» — the mobile contract),
[schema.md](schema.md) (V24 and the three `app_settings` keys), the README («How long a round stays
on the tablet»), and the PWA's `docs/sync.md` and `AGENTS.md`. Three settings in «تنظیمات», sent on
`/api/bootstrap` as `deviceRetention`, read by the PWA's `cleanupLogSheets.ts` through
`services/sync/deviceRetention.ts`:

| Key | Default | Bounds |
|---|---|---|
| `device.synced_retention_hours` | 24 | 1 – 720 |
| `device.unsynced_purge_enabled` | **false** — an undelivered round is never purged | — |
| `device.unsynced_retention_hours` | 168 | 72 – 8 760 |

## Decided while building

- **A migration after all, for seeds only.** «Probably no migration» was right about the schema
  and wrong about the convention: every `app_settings` key is seeded so `SELECT * FROM
  app_settings` answers what the tablets run under (V3's reason). V24 is three `INSERT … ON
  CONFLICT DO NOTHING` rows and nothing else.
- **«Never received» is not a default.** `AppSettings.deviceRetention` is optional with **no**
  entry in `DEFAULT_SETTINGS`; its absence is what selects the shipped constants (24 h / 7 d /
  24 h). A default object there would have been indistinguishable from a value the server chose.
- **A block that is present but unreadable is not «never received».** A garbled block, or a
  stored value that is not an object, reads as the server defaults with the purge **off** — never
  as the legacy constants, which would purge undelivered rounds after a week on a corrupted payload.
- **Zero or a negative number is unreadable, not a small number**, on both ends — the server's
  `parsePositiveInt` and the PWA's `clampHours` agree, so a hand-edited `0` becomes 24 hours, not
  one. Anything else out of range is clamped.
- **A device that cannot read its own settings row purges nothing that pass**, rather than
  guessing a window.
- **The panel's three fields are optional on POST.** A page cached before V24 posts without them
  and must neither fail the save nor reset them; an emptied field binds to `null` and is likewise
  «not asked». All are validated **before** the first write of the form, so a bad value cannot
  leave the page half-saved.
- **Found on the way:** the tablet's Settings screen re-saved the server-owned values from the
  stored row (so a stale form cannot write an old policy back) — but `nfcManualEntryEnabled` had
  been left off that list. Fixed with this change, and `deviceRetention` added to it.

## What is left

- **There is no way to clear one undelivered round by hand on the tablet.** Such a round stays
  until it is delivered or the device's storage is cleared — and since 2026-11-18 that holds **with
  the switch on too** (the PWA's issue P-05): the switch purges a refused round or an expired draft
  only once the server holds its readings, so a round whose readings exist only on the tablet is
  never deleted automatically. The design said «cleared by hand, after being offered the archive»;
  nothing in the app offers it yet, and that is now the only way such a round can leave a tablet
  other than by being delivered. **The two ways out — by hand, or a hard ceiling set in the panel —
  are weighed in [§42](#tablet-readings-retention); the ceiling is built since V77, by hand is not.**
- ~~The backlog is not visible~~ — **built (V25)**: the tablet's dashboard card «ارسال‌نشده», the
  count on its device-check page, and per session on «نشست‌های اپ موبایل» (`POST /api/sync/backlog`).
- ~~Keeping a round is not delivering it~~ — **built (V25)**: late work now reaches the server and
  is kept there (issue.md B-01/B-02, the PWA's P-01/P-02); `extend` makes it stand. See
  [log-sheets.md](log-sheets.md) §3.5 «After the deadline» and §6.

---

<a id="tablet-readings-retention"></a>

# 42. Readings that exist only on the tablet — clearing them, and bounding how long they live — **wipe on revoke and the offline-session ceiling built (`V28`), the hard age ceiling built (`V77`); clearing by hand not built**

*Raised 2026-11-18, after the PWA's issue P-05 made the §41 switch never delete the only copy of a
round. Documented for a decision. The owner's constraint, stated with it:
**the data is sensitive, and a tablet that leaves the organisation must not carry it
permanently.***

> **Option 2 built on 2026-12-22 (V77)**, decided by the owner: the setting is off by default, 7–365
> days, 30 unless changed. The four conditions in the recommendation below are met. The behaviour is in
> [log-sheets.md](log-sheets.md#data-age-ceiling), the device half in the PWA's `docs/sync.md`. Four
> decisions taken while building it, kept so they are not re-opened by accident:
>
> - **Age is not read from the stamps on the rows** but from a ledger of when the tablet first saw the
>   latest activity. A tablet whose clock was wrong when the work was done would otherwise lose a round
>   from last week as one from years ago. The price: existing work starts its count when the tablet first
>   learns the setting.
> - **Nothing undelivered goes without a day's warning on that tablet**, even when it is long past its
>   date. A tablet found after two months keeps its data one more day; in return the shift that finds it
>   can still deliver.
> - **The report names the work, never its content.** Copying readings to the server on their way out
>   would have been a second delivery path with none of the first one's checks.
> - **Reference copies are left out** (equipment names, templates, form definitions): a wipe removes them.
>
> Option 1, clearing one dead round by hand, is not built, and matters less now.
>
> **Built the same day the question was raised (V28), and ahead of Options 1 and 2, on a judgement recorded here:** the
> constraint is about tablets that *leave*, and a tablet leaves in one of two ways. Stolen, or
> carried off and never opened on the plant network again — then no rule in the app runs on it,
> Option 2 included, and only Android's encryption and screen lock protect it. Handed in, sent for
> repair, passed to someone else — then somebody holds it at a known moment, and an explicit,
> immediate wipe does exactly what is needed without destroying anyone's readings on a timer. So:
>
> - **Wipe on revoke — built.** An administrator revokes a device and orders its wipe on one
>   page that shows how many rounds the tablet last reported it has not delivered; the tablet
>   deletes everything at its next contact and confirms with its own key. The behaviour is in
>   [security.md §3c](security.md#3c-device-enrolment--which-handheld-may-use-the-mobile-app)
>   «Wipe on revoke», [schema.md § `devices`](schema.md#devices-v13), and the PWA's `docs/sync.md`.
>   It covers the revoke-time decision the section below recommends deciding alongside.
> - **A ceiling on how long a session works without the server — built**, as a *lock*, not a
>   deletion: a tablet that has not reached the server for N hours (Settings; off by default)
>   asks for the password again, so a tablet opened weeks after it left shows nothing without a
>   password and the network. Nothing is deleted, so it carries none of Option 2's risk.
>   [security.md §8](security.md), «A session that cannot reach the server».
> - Options 1 and 2 below were left undecided that day.
>
> Two facts in «What happens today» below changed with V28: «revoking a device clears nothing on
> the device» is true only of a revoke **without** a wipe; and a session no longer stays open
> offline forever once the ceiling is switched on.

## What happens with the ceiling off

*Written before V77, and still true while the switch is off.*

Since P-05, a round whose readings the server holds in no form (`isUndeliveredRound` — the
«ارسال‌نشده» count) leaves a tablet only by being delivered. Everything else about how long data
lives on a device, read from the code:

| On the tablet | When it goes |
|---|---|
| A delivered round | `device.synced_retention_hours` after it synced (§41) |
| A refused round or an expired draft **the server holds** | never, unless `device.unsynced_purge_enabled`; then `device.unsynced_retention_hours` (§41) |
| **A round whose readings only the tablet holds** — `VALIDATION_ERROR`, `ERROR` (the sheet was deleted on the server), an `EXPIRED` an older server did not keep, `kept: false`, an expired draft with unkept edits | **never** |
| Another operator's completion kept in the local archive (`logSheetUserArchives`) | only when the live copy is delivered — never by time |
| A photo, clip or signature not yet uploaded, or parked as refused | never (an uploaded one's bytes go 7 days after upload) |
| An NFC fault report | never |
| Reference lists (§31) | on sign-out, and when their lease from the last sync expires |

Three facts that decide what any rule here can achieve:

1. **The purge runs only while the tablet is online with a signed-in session** — after a sync pass,
   and in `useSyncManager` when the app comes online. A tablet opened offline never purges
   anything; a tablet never opened again runs no code at all.
2. **Signing out clears the session, the inbox snapshot and the reference lists — not local work.**
   That is the shared-tablet rule: the next operator must not destroy the previous one's
   undelivered readings.
3. **Revoking a device (V13) ends its sessions and blocks its logins; it clears nothing on the
   device.** The app shows the re-enrolment card and keeps every row it had.

At rest, the data is protected by Android's storage encryption and the screen lock, not by the app
(the PWA's issue P-09). The app does not encrypt IndexedDB.

## Option 1 — clear by hand on the tablet

A «حذف از این دستگاه» action on a round the tablet counts as undelivered, behind a confirmation
that says plainly the readings exist nowhere else — and, as a separate action, «پاک کردن همه‌ی
داده‌های این دستگاه» for a tablet being handed in. Who may use them is a permission (an
administrator or supervisor signed in on the tablet, not every operator).

**Advantages**
- **Nothing is ever lost without a person deciding it**, round by round, having been told what is
  lost — the rule the rest of the sync design follows.
- Covers the cases a timer handles badly: a `VALIDATION_ERROR` nobody will correct, a round whose
  sheet was deleted on the server — dead today, not in thirty days.
- «Clear this device» is exactly the step a hand-in procedure needs, and it is verifiable: the
  device-check page shows the count drop to zero.
- PWA only, no migration, no new setting. Small: the actions and their confirmations, one
  transaction deleting the round with its attachments and archive rows, tests.

**Disadvantages**
- **It does not meet the constraint on its own.** It depends on someone doing it. A tablet lost,
  stolen, sent for repair or taken home keeps every undelivered round for ever.
- Does not scale across a fleet: an administrator has to stand next to each tablet.
- An operator asked «delete readings that exist nowhere else?» under time pressure will press yes;
  hence the permission — which in turn means the people who may clear are rarely beside the tablet.
- «Offer the archive first», the original design, moves the data to another local store. It does
  not remove it from the device, so for this constraint it is no answer.

## Option 2 — a hard ceiling set in the panel, the only copy included

A second, separate setting beside §41's: «حداکثر عمر داده روی تبلت (روز)». After N days, counted
from the round's last activity on the device, **everything** about it is removed — the round, its
archive copy, its attachments uploaded or not, its fault reports — whether or not the server holds
it. Separate from the §41 switch on purpose: that one reclaims space from rounds the server already
has; this one destroys readings nobody has seen, and must never be turned on by somebody who meant
the other.

**Advantages**
- **The only option that bounds how long data lives on every tablet in use**, without anyone
  touching it — which is what the constraint asks.
- Central: one value in the panel, behind the Settings permission, delivered on bootstrap like
  §41's — one decision for the fleet instead of one per tablet.
- The tablet can say what it is about to do — «N راند ارسال‌نشده تا X روز دیگر پاک می‌شوند» on the
  dashboard card, days before — so the work can still be delivered or a supervisor called.
- The server can be told afterwards: the backlog report (V25) can carry how many rounds were
  destroyed and on which sheets, so the loss shows in «نشست‌های اپ موبایل» rather than being silent.

**Disadvantages**
- **It deliberately destroys field readings that exist nowhere else.** A tablet left in a locker
  for N days loses a shift's undelivered work. Irreversible.
- **It only bounds a tablet that runs the app.** Fact 1 above: today nothing purges offline. For
  this option to mean anything the purge must also run at app start with no network and no
  session — the reference-list lease (§31, counted from the last sync, applied offline) is the
  pattern. Even then, a tablet that leaves and is never opened is untouched.
- Choosing N is a trade the owner has to make: too short and normal offline work is lost (a long
  outage, a week's leave); too long and it bounds little.
- Medium: an `app_settings` row (a new migration), the panel field and its warning, the bootstrap
  field, a purge that covers four local stores and runs offline at start, the warning card, the
  report field, tests on both ends.

## Side by side

| | Option 1 — by hand | Option 2 — ceiling in the panel |
|---|---|---|
| Meets «no permanent data on a tablet that leaves» | **no** — only if someone remembers | **yes, for a tablet that is opened** (offline too, once the purge runs at start) |
| Can lose readings nobody has seen | only by a person's explicit choice | **yes, automatically** — that is its purpose |
| Needs someone at the tablet | yes, every time | no |
| Fleet-wide, from one place | no | yes |
| A dead round cleared now, not in N days | **yes** | no |
| Size | small, PWA only | medium, both repositories and a migration |
| A tablet never opened again | not protected | not protected |

## Recommendation and priority

**Option 2 is the better answer to this constraint; Option 1 alone does not meet it.** The
constraint is about tablets nobody is looking after any more, and only a rule that runs by itself
covers them. Recommended order:

1. **High — Option 2**, with four conditions, without which it does not do what it claims:
   - the purge also runs at app start **offline and without a session** (today it does not);
   - it covers every store holding readings: rounds, archive copies, attachments uploaded or not,
     fault reports;
   - the tablet warns days in advance on the «ارسال‌نشده» card, and the panel is told afterwards
     what was destroyed;
   - a setting of its own, **off by default** (the rule since V24: a value nobody chose never
     deletes work), with the consequence written beside it as §41's switch has.
2. **Medium — Option 1 as its complement**: per round, for work that is already dead; and «clear
   this device» as the hand-in step, so a tablet leaving the organisation is emptied deliberately
   rather than after N days.

**Neither protects a tablet that is stolen and never opened**, and no rule in the app can, because
no app code runs on it. That is encryption at rest (Android's, with a screen lock enforced) and a
remote wipe (MDM — §30, «what is left»). Worth deciding alongside, outside this section: **wipe on
revoke** — when the server answers `DEVICE_REVOKED`, the app clears all local work. It reuses
enrolment (V13) and turns «this tablet has left» into one click on `/devices`, for a tablet that
connects again.

**What the decision needed from the owner** was answered on 2026-12-22: losing undelivered work after N
days is acceptable, N is the administrator's, off until set. Who may clear by hand is still open.

---

# 43. The alarm-rules page loads every alarmable parameter at once — **not a problem at today's scale; four cheap fixes recorded**

Reviewed read-only on 2026-11-18. **Nothing here is built.**

**What happens today.** `AlarmRuleWebController.page()` lists **parameters**, not assets, so the
10,900 assets do not enter into it — only the number of alarmable field definitions does
(`number`, `select`, `multiselect`; `AlarmRuleService.ALARMABLE_TYPES`). The query count is constant
(about eight), with no per-class N+1. What costs more than it needs to:

- `ruleService.ruleByField()` calls `all()` again, so the rules and their field links are read twice
  in one request.
- `fieldDefinitionRepository.findAll()` reads **every** definition — deleted ones and non-alarmable
  types included, each with its `validation` jsonb — and filters in Java.
- `alarm-rules.html` renders `fragments/alarm-rule-form :: fieldPicker` **twice** (the edit form and
  the create form), so the HTML and the DOM grow at twice the number of alarmable parameters; the
  search in `alarm-rule-fields.js` walks that DOM on the client.
- (Minor) a field still named by a rule but no longer listed is fetched with one `findById` each.

**Scale.** The operational database has 11 fields (all on Pumps, §20); even one sub-class per pump
type would be about 242. Either is tens of kilobytes of HTML. It becomes noticeable at a few
thousand alarmable parameters.

**The fixes, cheapest first** (measure first, per `performance.md`):

1. Call `all()` once and derive the by-field map from the same list.
2. A repository query returning only non-deleted alarmable definitions (a projection without
   `validation`), instead of `findAll()` and a Java filter.
3. `findAllById` for the orphaned field ids instead of one `findById` each.
4. Render the picker once — or render the create form's picker only when that form is opened.

Only past several thousand parameters: a JSON endpoint with server-side search and paging by class.

**What would make it urgent:** a page time above about a second, or a class import that creates
parameters by the thousand.

---

# 44. A setting that gates final completion — **required round questions: built (V79, 2026-12-24); every asset covered: declined**

**Built:** «بدون پاسخ پرسش‌های اجباری، لاگ شیت تکمیل نشود», beside the questions of a template or a custom round, off by
default, frozen onto the round, checked on the tablet offline, in the panel and by the server. The behaviour is in
[log-sheets.md](log-sheets.md) §2.

**Declined by the owner (2026-12): requiring every asset.** A round with empty assets is ordinary work here and is never
held back. What stands against such a gate in any case: an asset out of service or out of reach would block the
round, and an operator types a made-up value to pass, which is worse data than an empty entry. An operator who
*wants* to say why work was left has «پایان ناتمام با دلیل» (§47).

---

# 45. A reports page with custom queries — **built as §75 (V78); raw SQL on the application's own connection stays declined**

*Built 2026-12-23 (V78), in the panel, for an administrator who writes SQL and users who only run
the report: [sql-reports.md](sql-reports.md). The design was [§75](#sql-reports), which replaces the recommendation at the end of this section and
point 5 of the list (a session setting for the units can be changed by the query itself). The reasons below stand.*

Asked on 2026-11-18: a page where a report is built from a custom query and kept.

**Why not raw SQL on the application's own connection:**

- **Security.** Even a `SELECT` can read password hashes, API-key hashes, webhook secrets and the
  personal data in lookup lists, and it bypasses `AssetAccessService.visibleUnitIds()` — a
  supervisor would see the whole plant.
- **Performance.** One heavy query over `log_sheet_entries` can hold the Hikari pool (10
  connections) and the database the tablets sync against.
- **Correctness.** The formulas in `reports.md` (the two-status «completed» rule, which window a
  number follows) would be re-invented, differently, by each author — and a wrong formula is a
  wrong decision about a plant.

**If it is built in the panel, the safe shape:**

1. A **separate read-only PostgreSQL role** with `SELECT` only on **report views** in their own
   schema — never on base tables; nothing from users, keys, secrets or devices.
2. A **second DataSource** with its own small pool (about 2), so a report cannot starve the app.
3. Every run inside `BEGIN READ ONLY` with `SET LOCAL statement_timeout` (about 15 s), a row cap,
   one statement only.
4. **Named, typed parameters** (`:from`, `:to`, `:unitId`) bound by the driver, never concatenated.
5. **Scope enforced by the database**: the views filter by a session setting
   (`SET LOCAL app.unit_ids = …`) that the server fills from `visibleUnitIds()` — or the page is
   limited to unrestricted roles.
6. Authoring ADMIN-only; running a saved query under its own permission; each run in `audit_log`;
   the result as a table and through the existing Excel export.

About 4–6 days with tests.

**Recommended instead, or first:** build steps 1–2 (needed either way), then connect a BI tool —
Metabase or Apache Superset — to that role. Query builder, charts, dashboards, schedules and LDAP
come with it; it runs air-gapped from one image; nothing to maintain in this codebase. About a day
to deploy. Build the in-panel page only if reports must live inside the panel with its users and
scopes. The integration API (`/integration/v1/**`) is the third route, for a tool that pulls rather
than queries.

---

# 46. Administrator SQL — initial collection published

[docs/query.md](query.md) covers readings, three-month averages, CSV export, operator attribution, NFC reviews and alarm closures. The list below records the broader backlog.

Asked on 2026-11-18: one file of the queries needed to correct data behind the system, especially
reading and updating JSON.

**Rule for writing it:** every query run first on a throwaway database built by Flyway; the file
listed in the `CLAUDE.md` table; updated with the migration that changes a column it names.

**Contents:**

0. **Safety, first.** `pg_dump -Fc` before anything; `BEGIN;` → a `SELECT` with the same `WHERE`
   and its count → the change → `COMMIT` or `ROLLBACK`. `jsonb_set` on a NULL column **returns
   NULL** (use `COALESCE(col, '{}'::jsonb)`), and on a missing intermediate path silently does
   nothing. Raw SQL bypasses `audit_log`, revisions, the derived `max_severity` / `breached_fields`,
   alarm evaluation and a lookup list's `revision` counter; a row whose `updated_at` is not moved
   never reaches a tablet's incremental sync. A sheet's frozen snapshots do not follow a template
   edit, and the other way round.
1. **A map of every jsonb column** — its shape, who writes it, who reads it, whether it is frozen:
   `field_definitions.validation`, `log_sheet_fields.validation`, `asset_entries.field_overrides`
   (tied to `field_source` by CHECK), `log_sheets.field_definitions_snapshot` /
   `field_overrides_snapshot` / `sheet_field_definitions_snapshot` / `sheet_form_data`,
   `log_sheet_entries.form_data` / `breached_fields`, `log_sheet_entry_revisions.form_data` /
   `breached_fields` / `attachment_snapshot`, `log_sheet_revisions.form_data`,
   `log_sheet_void_submissions.payload` / `sheet_form_data`, `lookup_lists.columns`,
   `lookup_items.attributes`, `audit_log.changes`. (The webhook delivery `payload` is TEXT on
   purpose — the receiver is promised the exact bytes.)
2. **Reading:** `->`, `->>`, `#>>`, `@>`, `?`, `jsonb_each`, `jsonb_array_elements`,
   `jsonb_typeof` — e.g. one parameter's readings over a period; the assets overriding one key; the
   sheets whose snapshot names a key.
3. **Changing:** `jsonb_set`, `||`, `-`, `#-`; renaming a key (V6's pattern); changing one element
   of an array (`jsonb_agg` with `CASE`).
4. **Recipes:** a band on a template field (future rounds only) versus on an open round's snapshot;
   correcting a reading (the panel is preferred because it keeps the revision); deactivating a
   lookup item; extending a deadline.

---

# 47. A missed round with a valid excuse — telling a storm from neglect — **built (V79, 2026-12-24); a cancellation is no longer a failure (2026-12-22)**

The behaviour is in [log-sheets.md](log-sheets.md#excuses), the rates in [reports.md](reports.md#compliance). The principle
that chose the shape: **the system cannot tell a storm from neglect.** That is a person's decision; the system makes it
recorded, reviewed, countable and auditable, and shows the evidence it already holds. So the status never changes, the raw rate is
never rewritten, reasons come from a closed list, the operator asks and a supervisor decides, and a report counts the excuses themselves.

**Left, none of it started:**

- *Other evidence.* The request shows how far the round got and when the last reading was taken. Whether **other
  units in the same area** finished their rounds in the same hours, and when the tablet was last heard from, are not shown. The
  first is the better test of «شرایط جوی».
- *The integration API* does not publish excuses. A client reads the raw status only, so its own compliance figure is the raw rate. An
  additive `excuse` object on the round is the shape, when somebody asks for it.
- *A named permission to approve one's own request.* Today it is allowed and marked in the list.
- *The tablet's own row after an acceptance* («پذیرش به‌عنوان ثبت اصلی») still says somebody else completed the round. The delivery
  receipt was answered before the decision and nothing tells the tablet of it.

## Decided 2026-12-22 — a cancellation is not a failure

The owner's decision, built the same day. `CANCELLED` left the denominator of the compliance rate;
the behaviour is in [reports.md](reports.md) §2 and [log-sheets.md](log-sheets.md).

The objection recorded here before was that cancelling becomes a way to score 100%. What answers it:

- only an open round can be cancelled, by its supervisor, so work whose deadline has passed cannot
  be cancelled afterwards;
- the reason is mandatory and listed with its author at «دلایل اقدامات»;
- the cancelled count stands beside the rate on every table and in the Excel file, so a unit that
  cancels a lot is seen to.

A reason code from the closed list above, or an approval of the cancellation, is **not** built. It
is worth building if the cancelled counts start to look like a habit.

---

# 48. Publishing events for any system to take — instead of a handoff built for the ERP — **not built; decided 2026-11-19**

*Asked on 2026-11-19: "the part that sends to the ERP does not need to be built. What is needed
is one general way out — a webhook call, or publishing to something like Kafka — so the ERP, or
any other system, takes the data from there."*

**The decision.** This system does not build a delivery *to* the ERP, the CMMS or the HSE system.
It publishes **what happened**, once, in one documented shape, and every consumer — the ERP
included — subscribes to what it needs. That supersedes the ERP-specific parts of §13 («One
optional approval, and the handoff to the ERP») and §39 («one outbound path … → CMMS / HSE / ERP /
IDMS»): the *outbound path* is the generic one below, and which system listens is configuration,
not code. Nothing about *who owns which data* (§39's ISA-95 table) changes.

## What exists today, and is most of it

| Piece | State |
|---|---|
| **An outbox** — the event written in the triggering transaction, delivered apart from it, at least once, `X-Event-Id` for the receiver to deduplicate, backoff, a give-up, «ارسال دوباره», `FOR UPDATE SKIP LOCKED` | built for **alarms only** — `alarm_webhook_deliveries` (V17), [alarms.md §7](alarms.md) |
| **Receivers registered in the panel** — several, each with its own key, a generated signing secret behind `X-Webhook-Signature`, its events, and the SSRF guard (`AlarmWebhookTargetPolicy` + `app.alarm.webhook.allowed-hosts`) | built for alarms only — `alarm_webhook_endpoints` (V21) |
| **Pull** — `/integration/v1/**`, incremental, with business identifiers and the shape filters | built — [integration-api.md](integration-api.md) |
| Any event other than `ALARM_RAISED` / `ALARM_ESCALATED` / `ALARM_REPEATED` | none |
| Kafka, or any broker | none |

So this is **generalising what alarms already do**, not a new mechanism.

## The shape

1. **One outbox for every event** — `outbound_events` (id = the event's UUID, type, the subject's
   business key, occurred at, the payload, the schema version), written **in the same transaction**
   as the change it describes. The alarm outbox becomes one producer of it, or stays and is read the
   same way; decide at build time, but there must end up being one delivery machinery, not two.
2. **Subscriptions, not destinations.** A subscription is a transport, an address and the event
   types (and, like V21's `rule_scope`, optional filters — a category, a unit, a form type). One
   delivery row per (event, subscription), exactly as V21 does per receiver: one consumer down never
   holds back another.
3. **Transports are adapters behind one interface:**
   - **HTTP webhook** — V21's receiver, generalised from alarms to every event. First, because it
     needs nothing installed and the guard, signing and retry are already written.
   - **Kafka** — a publisher that writes the same envelope to a topic. **Optional**: only if the
     organisation runs a broker; see «Kafka, honestly» below.
   - Others (AMQP, a file drop) only if somebody asks; the interface is what keeps that cheap.
4. **An envelope, documented once** — CloudEvents-shaped: `id`, `type`
   (`logsheet.completed.v1`), `source`, `time` (server), `subject` (the business key), `dataVersion`,
   `data`. Business identifiers only — the round's UUID, the template's code, the asset's code, the
   category's code — never database ids (§39, rule 1).
5. **Payload: enough to act on, not the whole tree.** The event carries the facts that make it
   worth reacting to (who, when, which round, which category, status, the breached parameters); a
   consumer that wants every reading pulls it through `/integration/v1/**` by the subject. That
   keeps the event contract small and versionable, and leaves the full shape where it is already
   documented. A consumer that cannot pull at all is the one reason to send a fat payload, per
   subscription.
6. **Delivery semantics stated, not implied:** at-least-once; ordered per subject only (a Kafka
   key = the subject; HTTP gives no order across retries, so `time` and a per-subject sequence
   number are in the envelope); retention of delivered rows bounded like `api_key_usage`; replay of
   a time range to one subscription, from the panel, for a consumer that lost data.
7. **What comes back.** A consumer that creates something (a work order, an HSE case) reports its
   number back through one small authenticated endpoint (`POST /integration/v1/external-refs`),
   which stores it read-only beside the record — §39 rule 7, unchanged, and the only inbound write.

## The events worth publishing first

| Event | Trigger | Who wants it |
|---|---|---|
| `logsheet.completed` | a round accepted as completed (web or sync) | ERP, reporting |
| `logsheet.approved` / `logsheet.approval_withdrawn` | §27 | ERP — the state §13 used to poll for |
| `logsheet.expired` / `logsheet.cancelled` | the scheduler / a supervisor | performance reporting |
| `entry.corrected` | a revision after completion | anyone who took the first value |
| `alarm.raised` / `alarm.escalated` / `alarm.cleared` | V17 | the first two already built |
| `submission.created` / `submission.reviewed` | §13 carrier 3, when built | HSE, CMMS |
| `observation.triaged` | §38, when built | CMMS |

**Never published by calling out from inside the triggering transaction** — the row is written
there and delivered after commit, the rule V17 already follows.

## Kafka, honestly

- **What it gives:** many consumers reading one stream at their own pace, replay by offset, and no
  delivery state kept here per consumer. If the organisation already runs Kafka with an integration
  team behind it, it is the right last hop.
- **What it costs if it does not exist yet:** a broker cluster (three nodes for durability) to
  install, patch, back up and monitor in an air-gapped plant — larger than this whole application.
  Not worth it for one or two consumers; the webhook covers them.
- **Never the only path.** The outbox stays the source of truth: Kafka unreachable means events
  wait in the outbox, not that they are lost or that a round fails to complete. The application
  must boot and work with no broker configured.
- **Security** — TLS and SASL to the broker, credentials as deployment secrets like the database
  password, topic ACLs on the broker side. The SSRF guard does not apply (the broker address is
  configuration, not panel data).
- **Declined: change-data-capture (Debezium) on the tables.** It would make every internal column a
  public contract and the next migration a breaking change for every consumer — the reason §13
  insists on a flat, versioned contract.

## Cost

| Step | What | Size |
|---|---|---|
| 1 | Generic outbox + the HTTP transport, generalising V21 to the first four event types; the panel page; docs (a new `docs/events.md`, `integration-api.md`, `jobs.md`, `schema.md`, `security.md`) | about 5–7 days, one migration |
| 2 | Replay and retention | about 1–2 days |
| 3 | The Kafka publisher (`spring-kafka`, off unless configured) | about 2–3 days, plus the broker's operation, which is not this project's |
| 4 | The external-reference endpoint | about 1 day |

## Still open

- Which systems exist and what each can receive — HTTP, Kafka, or pull only (§39 «Still open»).
- Whether the alarm outbox is migrated into the generic one or read beside it. **Since V71 there
  are two** — `alarm_webhook_deliveries` and `need_action_requests` — each with its own claim loop;
  [§69](#services-and-kafka-path) records this as a debt and puts the merge in its phase 2.
- Whether personal data (names in an HSE violation, §39) is ever in an event, or only by pull with
  its own scope.

## What would make it urgent

A first consumer with a date — the ERP, or the CMMS for §38's observations.

---

# 49. A menu builder — sections such as «HSE» holding a department's forms and rounds — **not built; recorded for review**

*Asked on 2026-11-19, with the form builder (§13): "I also want a menu builder — for example an
HSE menu where the HSE forms sit." And a question with it: rounds today belong to operations,
security (حراست) and HSE, each seeing its own by operational unit — is a separate menu for each a
good idea?*

## What exists today

| Fact | Where |
|---|---|
| The sidebar is a fixed Thymeleaf fragment; each item is shown by `sec:authorize` on one permission | `fragments/sidebar-nav.html` |
| Every round carries a **category**, chosen on the template and frozen onto the sheet (V19, §28) — «چک‌لیست ایمنی», «حراست» … | `log_sheet_categories` |
| The log-sheet list filters by category (`categoryId`), and the export follows it | `LogSheetListFilter`, §26 |
| What a user **may see** is decided by operational unit (`visibleUnitIds()`), never by category | [security.md](security.md), [hierarchy.md](hierarchy.md) |
| The integration API and the compliance report also filter by category | V19 |

So a «department menu» today is one URL away: `/log-sheets?categoryId=…`. What is missing is
putting such links in the sidebar, by configuration, for the people they concern.

## The rule that keeps this safe: a menu is navigation, never access

Hiding a menu item restricts nothing — the URL still answers. Whatever a menu shows must already
be allowed by the permissions and the unit scope, and **if a department's records must be hidden
from someone, that is an access rule (§39 amendment 2, the owning-department axis), not a menu.**
Building menus first and treating them as confidentiality would be a defect waiting for a curious
user.

## The shape

- `menu_sections` — code, title, icon (from a closed list), order, active.
- `menu_items` — section, order, title, and a **kind from a closed list**, each naming its target:
  - `LOGSHEET_LIST` — the log-sheet list with a fixed filter (a category, optionally a status);
  - `FORM_NEW` / `FORM_LIST` — file, or list, submissions of one form type (§13, when built);
  - `REPORT` — a report with a fixed category;
  - `PAGE` — an existing panel page by its **internal path only**. Never a free URL: that is an
    open redirect with a menu around it (B-11).
- Who sees a section: a list of roles on the section; and an item is shown only if the user
  **also** holds the permission its target page needs. The second check is what keeps a
  misconfigured menu harmless.
- The fixed administration menu (users, roles, settings, master data) stays fixed — a menu builder
  that can hide its own editor locks everyone out.
- The tablet: not in the first step. The PWA's inbox can group by category on its own (the category
  is already in the bundle); a configured menu there needs a bootstrap field and a decision on
  offline.

About **3–4 days** for the panel half with tests and docs; one migration; one page under
administration.

## The question asked with it — a menu per department?

**Recommended: yes, as configured sections built on categories — and only after deciding whether a
department is navigation or access.** In detail:

- For a user who belongs to one department, a separate menu adds little: unit scope already shows
  them only their own rounds. It helps the people who see several — a plant manager, an
  administrator, a unit whose area hosts operations, HSE and security rounds — and it gives each
  department a home for its forms (§13) and its reports, which is what it will ask for next.
- Build it as **data** (sections whose items are category filters), never as three hard-coded
  pages: a fourth department must be a configuration change, and three copies of the list page
  would drift.
- **The real question is confidentiality.** If security's rounds must not be visible to operations
  staff in the same operational unit — likely for حراست — unit scope does not do that today,
  because it is the same unit. That needs the owning-department axis from §39 (a `confidential`
  category or form type, and a grant beside `visibleUnitIds()`), **decided before the menus**, so
  nobody mistakes a hidden menu for a protected record.

## Decide in this order

1. **Must any department's records be hidden from others in the same operational unit?** If no —
   menus can be built straight away on categories, and a department is just a set of categories.
   If yes (likely for حراست) — the owning-department access axis of §39 first, then the menus on
   top of it.
2. **What a department is in the data** — a category, an operational unit, or the §39 owning
   department. Menus follow from this answer, not the other way round.
3. **Who edits the menus.**
4. **Only then** the menu builder itself, and the tablet's sections last.

Until any of this is built, a department's rounds are reachable today through the log-sheet list's
category filter, and a bookmark of `/log-sheets?categoryId=…` is the interim «menu».

## Still open

- Is a department a category, an operational unit, or a third thing (§39 «owning department»)?
- Does حراست need its records hidden from the rest of its unit?
- Who edits menus — ADMIN only (recommended), or each department's own administrator?
- Does the tablet get the same sections?

## What would make it urgent

A second department's forms (§13) going live, or a user with access to several departments asking
where their work is.

---

# 50. Showing a parameter's band on a filled sheet — an info mark beside each reading — **built**

*Asked on 2026-11-22: "the band set for each parameter of each asset is visible while the sheet is
being filled, but once it is completed the panel no longer shows it. We want an info-like mark
that shows it when the user holds the pointer on it."*

**Step 1 is built:** `BandSummary.of(FieldDefinition, formData)` (+ sibling defs for gate labels),
the `bi-info-circle` Bootstrap popover on `fragments/form-data-display.html` (detail, revisions,
read/summary via the shared fragment), and the docs in `log-sheets.md` / README. No migration.
Behaviour: [docs/log-sheets.md](log-sheets.md) «The band beside each reading». Step 2 colours the
value from that same render-time evaluation and puts the mark on the void page. Step 3 shows the
frozen band in the tablet's read-only info mark.

## What happens today

| Fact | Where |
|---|---|
| While filling, both surfaces show the band and judge against it — the web dialog, and the tablet (`warningRange` / `dangerRange` in the PWA's `utils/fieldValidation.ts`) | fill dialog, PWA fill page |
| After completion, `log-sheet-detail.html` shows each reading through `form-data-display :: tableAll` — the info mark, and the value coloured when it breaches | `fragments/form-data-display.html` (`rowsBody`) |
| The only trace of a breach is the asset-level badge «خطر» / «هشدار», whose `title` lists the breached **keys** — not the label, not the limits, and not which key is danger and which warning (`breached_fields` lists dangers first but does not record where they end) | `log-sheet-detail.html` |
| **The band is already on the page's model.** `fieldsByAsset` is `LogSheetFieldDefinitionsService.groupByAsset(sheet, entries)`: the class schema with this asset's **frozen** delta applied (`AssetFieldResolver.applyFrozenDelta` over `log_sheets.field_overrides_snapshot`). Every `FieldDefinition` there carries its `validation` | `LogSheetWebController` (detail page and the read page) |
| What a band can be: `warning` / `danger` (a range the value must stay **inside** — outside is the breach), `warningOptions` / `dangerOptions` for choices, `conditions` (a state gate — thresholds that apply only when another answer has a given value, §36), and `entryRange` (what may be typed at all — **not** a band, §40) | `FieldValidationSupport` |

So this is a **rendering** change. No migration, no new query, no change to the mobile contract for
the panel half.

## The rule it must keep

**The band shown is the one the reading was judged against — the sheet's frozen copy, never
today's definition.** A band edited in 2027 must not make a 2026 reading look as if it breached a
limit it never had, or the reverse. `groupByAsset` already reads the frozen schema and delta, so
the rule holds as long as the mark is built from `fieldsByAsset` and from nothing else. **Step 1
verifies it** for the oldest sheets — those raised before V5 (no `field_overrides_snapshot`) and
before V9/V10 (no sheet-level snapshot) — and writes down what those show.

## The shape

1. **A small pure helper, `BandSummary.of(FieldDefinition, formData)`**, returning display lines
   and nothing else — no writes, no severity stored. It covers:
   - a number: «محدوده‌ی مجاز (هشدار): ۲۰ تا ۷۰ · محدوده‌ی خطر: ۱۰ تا ۸۵» plus the unit, with
     one-sided limits worded as «حداقل ۲۰» / «حداکثر ۷۰»; the legacy flat `min` / `max` read the
     same way the PWA reads them;
   - a choice: «گزینه‌های هشدار: …» / «گزینه‌های خطر: …», labels not codes;
   - a gate (§36): one line per state — «وقتی وضعیت = روشن: …» — and **which state applied to this
     reading**, from the same entry's answers, so a reader can see why a zero current on a stopped
     pump was `OK`;
   - `entryRange` and `integerOnly` on a separate line marked as an input limit, not a band;
   - nothing at all for a field with no thresholds — **no mark**, rather than an empty tooltip.
2. **The mark.** A `bi-info-circle` beside the parameter's label in `rowsBody`, opening a
   Bootstrap **popover** on hover **and** on focus/tap. A `title` attribute alone is not enough: it
   never opens on a touch screen and is not reachable from the keyboard. The popover's content is
   rendered server-side as text (escaped by Thymeleaf), never assembled as HTML in script.
3. **The reading's own colour (optional, same step or the next).** Today only the asset is marked.
   Judging each answered field again at render time with the same pure evaluator the save path
   uses (`EntrySeverityEvaluator`, no write) colours the exact value that breached, and settles
   which of the `breached_fields` was danger and which warning. Read-only, so it cannot disagree
   with the stored `max_severity` unless the evaluator changed — and that difference is worth
   seeing, not hiding.

## Where it appears

| Surface | Step |
|---|---|
| The sheet's page (`log-sheet-detail.html`) and its «مقادیر پیشین» revisions — the revision was judged against the same frozen band | 1 |
| The read page of a sheet and the web fill dialog's read-only summary (`fill-entry-summary`) | 1 |
| The void-submission page — the band of the sheet it was refused from | 2 |
| The tablet's read-only view of a completed or archived round (`LogSheetFillPage` with `readOnly`) — the frozen bundle already carries `validation`, so it is a component change | 3, PWA |
| The integration API — publish the band beside each reading | **not proposed** until a consumer asks; it would be a contract change in `integration-api.md` and `log-sheets.md` §7 |

## Cost

| Step | What | Size | Status |
|---|---|---|---|
| 1 | `BandSummary` with tests (each band kind, one-sided limits, gates, legacy keys, no-band); the mark and popover on the detail, read and summary fragments; docs | about 1–1.5 days | **built 2026-11-22** |
| 2 | Per-field colour from a render-time evaluation; the void page | about 1 day | **built** |
| 3 | The PWA's read-only view | about 0.5–1 day | **built** |

**Docs when built:** `log-sheets.md` («Reading a filled sheet in the panel» / «The band beside each
reading»), the README, and the PWA's README for step 3. Live check still required (CLAUDE.md,
«Verifying»): a sheet with an asset-level override, one with a gate, and one raised before V5.

## Related

§5 (a reading whose field no longer exists — labelling from the sheet's own snapshot, the same
principle), §9 (the last recorded value while a reading is taken), §36 (gates), §40 (entry limits).

---

# 51. An asset catalogue — notes and pictures per asset, readable on the tablet — **not built; planned 2026-11-22**

*Asked on 2026-11-22: "we want to be able to write a description for each asset, possibly with
pictures, like a catalogue, that can later be viewed in the PWA when needed."*

## What happens today

| Fact | Where |
|---|---|
| `asset_entries.description` is a plain `VARCHAR(500)` — one short line, no formatting, no pictures | [schema.md](schema.md) `asset_entries` |
| Each evidence attachment belongs to exactly one log sheet or form submission. Neither owner represents an equipment manual. | [schema.md](schema.md), V29 ownership constraint |
| Round bundles and scoped form directories can identify equipment. A published, versioned asset document needs its own authorized retrieval route. | PWA and mobile API |
| A pattern for data the tablet fetches beside a round, with a lease and eviction, already exists — reference lists (`requiredLookups`, V23) | §31 |

## The decisions

1. **A catalogue is reference content, not field evidence — so it gets its own tables, not a
   third owner on `attachments`.** A reading's photo is immutable proof tied to a round and swept
   with it; a catalogue picture is edited, reordered and replaced by an engineer at any time.
   Forcing both through one table would put a round's rules on content that has none.
2. **It shows today's catalogue, not a frozen copy.** Unlike a band (§50), a catalogue judges
   nothing, so a round does not need the version that existed when it was raised. Edits are kept
   as history (who, when) for accountability, not for replay.
3. **It belongs to the equipment, with the position as a later option.** §37: a datasheet or a
   maker's photo describes the installed equipment (`asset_entries`); a «how to reach it» photo
   or a safety note describes the position (`sub_functions`). Start with the asset; keep the
   table shaped so a `sub_function_id` or a class-wide entry can be added without a rewrite.
4. **Text is plain text with line breaks — or a closed Markdown subset rendered and sanitised on
   the server.** Never stored HTML: a catalogue is edited by many people and shown on every tablet,
   which is the shape of a stored-XSS defect.

## The shape

- **`asset_catalog`** — one row per asset: `asset_id` (FK, unique), `body` (text, bounded — about
  4,000 characters), `updated_by_user_id`, `updated_at`, `revision` (an SQL increment, as lookup
  lists do).
- **`asset_catalog_media`** — `id` (UUID), `asset_id` (FK, RESTRICT), `kind` (`IMAGE` or `PDF`), `caption`, `sort_order`, `storage_key`, `mime_type`, `size_bytes`, `sha256`,
  `created_by_user_id`, `created_at`. Bytes in the existing storage root under their own prefix,
  through `AttachmentStorageService`'s path guard and MIME detection, with their own size and
  count limits (settings, like `attachmentLimits`).
- **`asset_catalog_revisions`** — the previous body and who replaced it, for the history.
- **Permissions:** viewing follows the asset's visibility (`visibleUnitIds()`); editing is its own
  authority (`POST:/asset-entries/{id}/catalog`), granted with master-data editing; deleting a
  picture keeps it in the history until a purge, so a mistaken delete is recoverable.

## On the tablet

- Add an **Equipment information** action to an assigned round entry and to a successful NFC/QR equipment scan. Resolve the canonical asset ID through the existing scan flow. Preserve the current entry and unsaved answers when the document viewer closes. For standalone scans, offer a dedicated catalogue-read permission and check current equipment visibility. For a round, additionally allow a scoped grant for that exact issued entry while the operator can access the round. Recheck this relation for direct media IDs, Range requests and cached opens. A tag and a plant-wide form-picker result are identifiers only.
- Include at most a short summary, availability flag and catalogue revision per asset in the bundle. Fetch a paginated metadata manifest on demand and stream the selected file. A manifest entry carries document ID, language, type, title, revision, size, SHA-256, effective date and publication or withdrawal status. Keep large PDF bytes out of the inbox, bundle, JSON, service worker precache and application logs. Reuse backend §58E storage operations for local or S3 bytes behind the same authenticated route.
- In the panel, upload into staging with configured size/count/type limits. Verify file signatures and content, use a locally operated scanner where available, publish immutable versions and audit publisher, supersession and withdrawal. Keep the previous published version readable during failed replacement. Put document history and its referenced bytes under explicit retention. Extend backup manifests and restore checks to this new owner before enabling uploads. PDF upload belongs to the catalogue service; preserve the existing MIME restrictions for operator evidence.
- Ship the PDF viewer and worker with the application, with scripting and external actions disabled. Offer **Download for offline use** per document or round, showing size and free capacity. Cache by site, account, asset, document and immutable version in a new versioned Dexie store. Download to a temporary key, verify length/digest and atomically publish. Enforce a per-device byte budget and evict reference files independently from drafts, photos and queued readings. On sign-out or lease expiry remove access and purge the private reference cache. On reconnect apply revocations and discard withdrawn versions. Show the version and last verification time offline. A document designated current-online-only requires a fresh authorized response.
- Pilot with a pump's nameplate, a multilingual PDF and a maintenance note. Test a valid and unknown scan, replacement at the same position, a guessed media ID in another unit, account switching, partial/corrupt downloads, low disk space, a large PDF on a tablet, offline reopen, withdrawal on reconnect and backup restoration of current and retained versions. Measure bundle size, first-page latency and peak memory with the intended file limits before setting production defaults.

## In the panel

A «کاتالوگ» tab on the asset's page: the text editor, drag-to-order pictures, captions, the
history; and the same info button on a filled sheet's asset row (beside §50's mark), opening the
catalogue in a side panel.

## Cost

| Step | What | Size |
|---|---|---|
| 1 | Next free Flyway migration, entities, permissions, panel editing for text, pictures and PDF revisions, and documentation | about 2–3 days |
| 2 | The bundle field and the media endpoint with its grant; `integration-api.md` untouched unless asked | about 1 day |
| 3 | The PWA viewer, the cache store and its eviction, the offline prefetch | about 2–3 days |
| 4 | Optional: Excel import of the text by `asset_code`; class-level or position-level entries | about 1–2 days |

**Docs when built:** `schema.md`, `security.md`, `log-sheets.md` (the bundle), the README, and the
PWA's README, `AGENTS.md`, `docs/storage.md` and `docs/sync.md`.

## Still open

- PDF datasheets are in scope. Agree maximum sizes, offline budgets and which document classes require live verification with the pilot unit.
- Who maintains the catalogue — maintenance engineering, the unit, or anyone with master-data
  rights? Does an edit need review?
- Should a picture taken during a round be promotable into the catalogue by a supervisor? Useful,
  but it moves evidence into reference content and must copy the bytes, not share them.
- Total size budget per tablet for cached pictures.

## What would make it urgent

Operators phoning someone to ask which valve or which pump they are looking at; a new operator
learning the plant from paper binders; equipment swaps (§37) that leave the tablet showing an old
photo.

---

# 52. The integration API also publishes finished form filings — **built (V68, 2026-12-13), with five decisions amended**

*Asked on 2026-11-23: the third-party pull covers finished log sheets. Finished form filings
should leave by the same door.*

**Built on 2026-12-13 as §68.** What runs is in [integration-api.md](integration-api.md) §17,
[security.md](security.md) §7 and [schema.md](schema.md) (V68). Decisions 1–4 and 8–10 below were
built as written. Five were changed while building, and the reasons are kept here so they are not
re-argued:

| Planned here | Built | Why |
|---|---|---|
| (5) a key reads a form only when a row names it; no «all forms» | `api_keys.form_scope` `NONE` (default, every existing key) / `ALL` / `SELECTED` + `api_key_forms` | §68's later decision. `ALL` is a deliberate choice an administrator ticks, never a default, so the fail-closed point of (5) holds: a key issued for rounds still reads no form |
| (5) no grant → an empty list and 404 | `NONE` → **403** on both endpoints; `SELECTED` with nothing listed → empty list and 404 | whether a key may read forms at all is a fact about the key, not about the plant; an empty page would look like a quiet plant |
| (6) deleting a form a key names is `RESTRICT` | `ON DELETE CASCADE` | here the list can never widen: the mode is its own column and `SELECTED` with no row reads nothing. A form can only be deleted while nothing was filed on it, so the cascade removes a grant that read nothing |
| (7) a new `published_at` column, set on six transitions | **no column**: `window=SUBMITTED` (default, `submitted_at`) or `window=UPDATED` (`updated_at`), both with the finished-status condition | `updated_at` moves on a draft save — but a draft is excluded by the status condition, so the objection does not hold once the condition is in the query; a void, an approval and a resubmission all move `updated_at`. No backfill, and no helper six transitions could forget |
| (9) filters `formCode`, `unitId`, `statuses` | also `formId`, `assetId` (an equipment named in any answer, lines included) and `window` | the same filters as the log-sheet list where they mean the same thing |

The «What happens today» table below is the state before V68 and is kept as the record of what the
design rested on.

## What happens today

| Fact | Where |
|---|---|
| `GET /integration/v1/log-sheets` and `GET /integration/v1/log-sheets/{id}` return finished rounds only. The filter is a literal inside `LogSheetRepository.findExposableToIntegration` | [integration-api.md](integration-api.md), [log-sheets.md](log-sheets.md) §7 |
| The chain is its own, at `@Order(0)`, authenticated by `X-API-Key`. There is no permission row and no user. Dedicated DTOs under `dto/integration`; mobile DTOs and entities are not reused, because the next internal column would otherwise leak | [security.md](security.md) §7 |
| A key may be limited to log-sheet **categories** (`api_key_categories`) and to finished **statuses** (`api_keys.scope_statuses`). No rows / NULL means no restriction **on log sheets**. A category in use cannot be deleted, so a key cannot silently widen | [schema.md](schema.md) `api_keys` |
| A filing is `form_submissions`: `DRAFT`, `SUBMITTED`, `APPROVED`, `VOIDED`. The snapshot freezes on the first save. `subject_unit_id` is the unit axis and is set equal to `reporter_unit_id` on every write. There is no `EXPIRED` and no `CANCELLED` | [schema.md](schema.md) `form_submissions` (V29–V33) |
| `submitted_at` and `approved_at` exist. A void, an unapprove and a reopen move `updated_at` and the status, and a draft save moves `updated_at` too. There is no column that means «this filing changed while it was publishable» | `FormSubmission` |
| A form may hold a personnel code, a signature and a photograph. An integration key issued for pump rounds is a credential that today cannot see any of that, because the resource does not exist | §39 |

## The decisions

1. **A new resource on the same chain, not a new kind of log sheet.**
   `GET /integration/v1/form-submissions` and `GET /integration/v1/form-submissions/{id}`.
   The same filter, the same key format, the same English error body, the same page ceiling
   (`app.integration.max-page-size`). Folding a filing into `/log-sheets` would make every
   existing consumer parse a body that has no assets and no round, and a status filter would
   mix two lifecycles.
2. **Dedicated DTOs, again.** A filing's JSON is assembled for this API. It does not return
   `FormSubmission`, the panel view, or the mobile DTO.
3. **Only a finished filing leaves.** `SUBMITTED`, `APPROVED`, `VOIDED`. `DRAFT` is half-written
   work. Asking for it is a **400**, the same as asking for `IN_PROGRESS` on a round. The status
   list is a literal in the repository method, not only a check in the controller.
4. **The default is `SUBMITTED,APPROVED`.** `VOIDED` is returned when named. A voided filing is
   published so a consumer can drop what it already stored, and it is not the default so a
   consumer that never asked for invalid records does not receive them.
5. **An existing key does not gain forms.** Log-sheet scope and form scope are different grants.
   `NULL` categories still means «every log-sheet category». It does **not** mean «every form».
   A filing is visible to a key only when `api_key_form_definitions` names that form. Zero rows
   means the list is empty and the detail is **404**. A new form definition is invisible to every
   key until an administrator adds it. This is the fail-closed rule §13 already states for who
   may fill a form, applied to who outside the plant may read one: a form can hold personal data,
   and a key that was issued for equipment rounds must not start receiving it the day someone
   defines an HSE form.
6. **Deleting a form a key names is refused** (`RESTRICT`), for the same reason a category a key
   names is refused. Removing the grant first is a narrowing the administrator can see. A cascade
   would delete the grant and, if «no rows» ever changed meaning, would widen the key.
7. **The window is one new column, `published_at`.** It is set when the filing enters or changes
   among `SUBMITTED` / `APPROVED` / `VOIDED` (submit, approve, unapprove, void, unvoid). The list
   is half-open on that column, `[from, to)`, matching the log-sheet window. `updated_at` cannot
   be that column: a draft save moves it, and the draft must not be publishable. `submitted_at`
   misses a later void. Reopen (`SUBMITTED` → `DRAFT`) takes the row out of the query. A consumer
   that already stored it learns the withdrawal by `GET /{id}` answering **404**, the same answer
   as a missing id and as a round that left the finished set. No tombstone in the first version.
8. **The value shape is the log-sheet one.** Branch on `dataType`. A lookup is `{code, label, state}`.
   A signature is the same object the round API already publishes. Image, audio and video have
   `value: null` and an `attachments` array of metadata. No file bytes in the first version — the
   round API's own rule ([integration-api.md](integration-api.md) §9). The reporter is
   `username`, `fullName`, `personnelCode`. Internal user ids, draft bookkeeping and the action-log
   table stay inside.
9. **Filters, and how a wrong one fails.** `formCode` (the definition's code), `unitId`
   (`subject_unit_id`), `statuses`, `from`, `to`, `page`, `size`. An unknown status is **400**.
   A well-formed `formCode` or `unitId` that matches nothing is an empty page, so a key cannot
   probe which forms exist. A code outside the key's grant is an empty page, not a 403 that would
   name the grant. A status outside `scope_statuses` stays a **403**, because the five — here
   three — status words are already public.
10. **Pull, not a second transport.** §48 (an outbox, webhooks, an optional broker) is how a
    consumer would later be *told*. This section is how it *reads*. Do not build a form webhook
    in order to publish the filing.

## The shape

```sql
ALTER TABLE form_submissions ADD COLUMN published_at BIGINT;
-- set only while status ∈ (SUBMITTED, APPROVED, VOIDED); NULL on DRAFT
CREATE INDEX idx_form_submissions_status_published_at
    ON form_submissions (status, published_at);

CREATE TABLE api_key_form_definitions (
    api_key_id         BIGINT NOT NULL REFERENCES api_keys (id) ON DELETE CASCADE,
    form_definition_id BIGINT NOT NULL REFERENCES form_definitions (id),  -- RESTRICT
    PRIMARY KEY (api_key_id, form_definition_id)
);
```

The cascade from `api_keys` is the same theoretical one as `api_key_categories`: a key is revoked,
never deleted. Rows are written by difference so `audit_log` records each grant. The key screen
(`/integration-keys`) gains a form picker next to the category picker. No new authority: that page
already gates issue and edit.

`published_at` is written in `FormSubmissionService` on every transition that enters or moves
among the three statuses, in the same transaction as the status change. A path that updates the
status and forgets the column leaves the filing invisible or stuck at an old cursor. One helper,
called from submit, approve, unapprove, void, unvoid and reopen (reopen clears it).

## Plan

| Step | What | Size |
|---|---|---|
| 1 | The migration above. `published_at` backfill: `COALESCE(approved_at, submitted_at)` where status is already `SUBMITTED` or `APPROVED`. A historical void has no void timestamp; backfill those with `updated_at` and say so in the migration comment. New writes use the helper, not the backfill | half a day |
| 2 | `IntegrationFormSubmissionQuery` + repository method whose status predicate is the literal. List and detail services, DTOs, the two GET handlers on the existing integration controller (or a sibling in the same package and the same chain). Wire `published_at` into the six transitions. Key grant on issue and edit, with the RESTRICT delete guard and a Persian message | 2–3 days |
| 3 | Tests: a key with no form grant gets an empty list and 404; a granted key sees `SUBMITTED` and not `DRAFT`; naming `DRAFT` is 400; a voided filing appears only when `VOIDED` is requested; reopen then 404; a category-limited key with no form rows still sees its rounds and no filings; page ceiling; a form definition named by a key cannot be deleted | 1 day |
| 4 | Docs in the same change: [integration-api.md](integration-api.md) (a new resource, the grant, the window, the 404-after-reopen trap), [log-sheets.md](log-sheets.md) §7 (one paragraph and the route table — the two files change together), [schema.md](schema.md), [security.md](security.md) §7 (the grant is not a permission row), [README.md](../README.md). Then delete this section's «not built» claim | with step 2 |

No PWA change. No new filter chain. No file-byte endpoint until a named consumer needs the bytes;
if it does, it is a third route that checks the same grant and the same finished-status literal,
and it still does not return a draft's upload.

## What would make it urgent

A named system — CMMS, HSE, the ERP — that must read a filed form and today has only the panel.
§39's handoff and §13's «the ERP polls» both wait on this resource. Until it exists they have
nothing to poll.

---

# 53. CBM rounds, equipment observations offline, and historical parameter reports

**Implementation status.** Section A shipped in V38 across the backend and PWA. Sections B–H describe proposed follow-up work. Names of new
tables and wire fields below are proposed. The first release should support one motor on a daily
operations round (voltage, current, temperature), on a weekly maintenance round (vibration),
and in a passer-by's offline defect report (select vibration and attach a photo). Each event
must remain attributable to its equipment, source, unit and time of observation.

## Starting point before section A

| Concern | Code to start from | Consequence for the change |
|---|---|---|
| Equipment fields | Backend `AssetFieldResolver`, `AssetFieldOverrideService`, `LogSheetFieldDefinitionsService`. Parent/child definitions flatten by key, then `INHERIT`, `RANGES_ONLY` or `FULL` determines what the asset changes. A FULL override can add or remove a field. | A class field id alone cannot address every selectable field. Class narrowing must precede asset overrides. Preserve the project's existing semantics for each source, including explicit removal of a band. |
| Raising and writing a round | `LogSheetGenerationService` and `CustomLogSheetService` capture class definitions and sparse asset deltas. `LogSheetFieldDefinitionsService.resolveForAsset/groupByAsset` and `LogSheetService.defsForEntry` resolve them. Write paths use `retainKnownKeys` and `answeredOnly`. `EntrySeverityEvaluator` also applies the frozen delta. | A filter in the template screen or bundle builder alone would leave validation, storage and severity disagreeing. Unknown values can disappear before anyone notices. |
| Filling a round on mobile | PWA `src/services/sync/mergeLogSheetBundle.ts` populates shared tables, `logSheetSync.ts` also pins definitions to the sheet. `utils/sheetFieldDefinitions.ts` filters by class, then applies the asset delta. `LogSheetFillPage.tsx`, `utils/formDataValidation.ts` and `services/storage/restoreArchivedWork.ts` call it. | A zero-length array currently triggers fallback in several places. Both Java's `applyFrozenDelta` and the PWA skip a delta over an empty base. A FULL-only field and an intentionally empty selection need explicit representation. |
| Ad-hoc filings | Backend `FormApiController`, `FormAccessService`, `FormSchemaService`, `FormSubmissionService`. V34 pins a published form schema. PWA `FormFillPage.tsx` passes it into a local draft. `formSubmitSync.ts` establishes a server draft before uploading media when necessary and retries final submission with a stable `clientActionId`. | Use the existing form, revisions, local queue and media owner. A schema-version id describes the form questions. It does not identify which motor occupied a position or which parameters that motor had. |
| Offline identity | `BootstrapService` sends unit context and policy. Assets in `LogSheetBundleService` belong to individual rounds. PWA `matchLogSheetEntry.ts` matches against entries of one sheet and checks the chip serial under strict policy. `nfcFieldCapture.ts` claims a scan for a field. Dexie `services/storage/db.ts` currently declares v5. | A scan-to-text answer or a past round's shared cache cannot establish a complete, authorized, current equipment directory. Current lookup leases and resumable cursors in `services/lookups/lookupSync.ts` provide a useful transport pattern. |
| Trend report | `ReportWebController` → `AssetParameterReportService.buildChartSeries` → `LogSheetEntryRepository.findSubmittedReadingRowsByAssetIdAsc`. SQL fetches whole answer maps for completed statuses (`SUBMITTED`, `APPROVED`) at `COALESCE(completedAt, submittedAt)`. Java extracts one numeric key and attaches the asset's **current** limits. `static/js/asset-parameter-chart.js` repeats each bound across all point labels. | A correct retune date cannot be recovered by changing Chart.js alone. Point provenance, the limit applied to that reading and the engineering limit effective on a calendar date are three separate facts. |

<a id="cbm-selection"></a>

## A. Select equipment parameters on each template

Implemented in V38. See [template equipment parameters](log-sheets.md#template-equipment-parameters) for authoring, issuance, validation and mobile compatibility, and [the schema](schema.md#equipment-parameter-selection-v38) for bindings and storage. Sections B–D below remain proposals.

**Authoring contract.** Give each template a default mode. Existing templates and template-less
custom rounds start with **all effective fields**. In the editor, group the preview by actual
equipment class. Allow a class to use **all except these** or **only these**. Store only exceptions
for individual assets. For 40 pumps and 15 motors the author configures two class rows, plus a
row for P-17 only if its choices differ. A pump-specific temperature limit already follows P-17
automatically. A pump-specific gearbox-temperature field can be selected even when no class row
defines it. Category continues to classify work and scope integration keys (§28). Unit, schedule
and assignment continue to live on the template/round.

**Editor example.** Add M-12 to the daily operations template and the weekly CBM template. In the daily template choose ONLY and tick voltage, current and temperature for the motor class. In the weekly template choose ONLY and tick vibration. If one motor also has a gearbox-temperature field, add it as an exception for that motor. An existing asset-specific limit follows its parameter automatically. In ALL-EXCEPT mode label the checklist «پارامترهای حذف‌شده» so a tick clearly means exclusion. Preview both templates, add a class field and generate again: the new field enters ALL-EXCEPT and waits for selection in ONLY. Open yesterday's issued round offline and verify its original questions and limits.

1. **Identify a parameter before offering it.** Introduce a persistent source binding for each
   selectable definition, including FULL-only fields currently stored in JSON by key. Give a
   parameter a stable id across a label change, disable/enable and a compatible override.
   Keep class/asset ownership and the original normalized field key for resolving answer JSON.
   Distinct local keys or same spelling in unrelated classes start as distinct identities.
   A curated mapping can later say two bindings measure the same quantity (§53C).
   A synthetic PWA id such as `asset-override:vibration` is a display key only. Constrain one
   active binding per owner/key. A hard delete/recreate or incompatible change of unit, type,
   measuring point or direction requires a new identity or an explicitly versioned conversion.
2. **Store the recipe on the template.** Proposed template default and class-mode rows, plus
   selected/excluded binding rows scoped to (template, class) or (template, asset). Constrain
   each rule to exactly one target, enforce uniqueness and validate the binding's ownership.
   Update all rows in one template save. Protect against stale concurrent edits. Keep
   `next_run_at` on a selection-only edit. Copy rules when duplicating templates where supported.
   Template data edits must respect existing management/unit capabilities. Never allow an asset
   exception for another unit to widen a template's asset scope.
3. **Resolve in one order.** Resolve the template's allowed active assets using the existing
   SCOPE or EXPLICIT mode. Resolve each actual class and asset's effective fields, intersect with
   its class policy, apply that asset's inclusions/exclusions, then intersect again with its
   effective fields. An exception cannot resurrect a removed field. An explicit class row
   applies to that actual class, including its inherited fields. In ONLY mode an unconfigured
   new class has zero selected parameters until configured. In ALL-EXCEPT mode new fields are
   included. NONE remains a sheet-level questionnaire. Changes never recalculate issued rounds.
4. **Preview exactly what will be issued.** Extend `LogSheetTemplateWebController`,
   `LogSheetTemplateService`, `fragments/log-sheet-template-form.html`, the existing asset preview
   and `static/js/template-form.js`. Offer counts by class, searchable asset exceptions and a
   sample final form showing inherited, custom and excluded fields. Surface required fields,
   missing bindings and conditional dependencies. E.g. selecting vibration whose alarm depends
   on running state requires selecting the state on that same entry. Report missing fields
   by class/count. Proposed default for a parameter round: refuse publishing an explicitly
   empty result for a target asset until the author removes the asset or acknowledges an
   inspection with no measurements. Recheck at scheduled generation as SCOPE membership drifts.
   Skip and surface a configuration error for an invalid occurrence, record the template and
   reason, and bound retries. Never silently issue a partial due round.
5. **Freeze the result once.** Both generation services should call one batched resolver in
   the transaction that creates the entries. Proposed versioned snapshot on `log_sheets`:
   dictionary of distinct final field lists including stable bindings, units, validation,
   bands and order, and a mapping of entry asset id to dictionary id. Share identical lists
   across equipment, retaining differences when an asset overrides a band. A present empty list
   is authoritative. A missing mapping in the new format is invalid. Older sheets retain their
   existing snapshots and fallback contract. Carry explicit class id into resolution of FULL-only
   fields when the base is empty. Keep the round's own questions on their existing path.
6. **Use the issued definition everywhere.** Provide one batched resolver for preview, bundle,
   draft/progress, batch final, web fill/correction, severity and alarms, status requests,
   signatures, media validation, revisions, read/detail, exports and integration rendering.
   Replace direct class/delta loops in `LogSheetService` and `EntrySeverityEvaluator`. In
   `LookupGrantService.listsReferencedBy`, compute the union of reachable selected entry fields
   and sheet-level questions so a FULL-only lookup is granted and an excluded one grants nothing.
   Validate submitted keys against the new issued version **before** stripping unknown answers.
   Return a correctable per-item result carrying the offending key, preserve the local draft,
   and suppress all resulting writes on rejection. Older-format documents keep their old contract.
7. **Mobile compatibility.** Extend backend bundle DTOs and PWA wire/local types, bundle merge,
   `sheetFieldDefinitions`, validation and archive restore. Persist the new snapshot on the sheet.
   A metadata-only refresh may omit it. A full, versioned snapshot may explicitly contain zero
   fields. Neither case may pick up another sheet's choices. The registry in §53B must never
   overwrite a round's definitions. Enable filtered rounds only for capable clients, including
   the assignment/claim and bundle paths. An older client accepting a widened form then losing
   answers at sync is an unacceptable rollout.

<a id="cbm-offline"></a>

## B. Scan equipment and choose affected parameters without a round

**2027-01-02:** [§89](#form-equipment-and-units) plans the walk-by report without this directory: the raw tag is kept and a person identifies it. What follows is needed only to choose an equipment's own parameters offline.

**Open decision before implementing §53B.** Downloading a user's permitted assets and parameters suits an operator who spends a disconnected shift in one area and needs to select the correct parameter at scan time. For roaming users with thousands of assets, consider transfer size, freshness and the maximum acceptable delay before offline access expires. Every option requires server-side enforcement of filing rights and asset/parameter scope.

**Ask the developer before implementation and record the answer here.** Given fleet size per user, tablet capacity, typical outage length and revocation requirements, which pilot policy should ship? Download the entire authorized area, download only the assigned work area and search other authorized areas online, or allow offline notes/photos and identify the parameter after reconnecting? Proceed with directory implementation only after the developer selects the approach.

**User journey.** Open «اعلام خرابی», scan the NFC, confirm equipment name, code and position,
select one or more affected parameters, optionally record a symptom, note and photo, then save
offline. Offer «سایر / ایراد عمومی تجهیز» for a leak or noise without a parameter. Affected
parameters are references. A vibration complaint contributes one defect and zero numeric readings.
A form can separately define an optional typed measurement with a unit and parameter binding.
Changing the asset requires reconfirming dependent selections and values before saving.

| Component | Proposed change |
|---|---|
| Form definition and answer | In `FormFieldService`, form editor (`FormWebController`), published snapshot and validators, introduce form-only `assetRef` and dependent multi-valued `affectedParameters` naming the asset field's key. Reject an absent/ambiguous parent when publishing a schema. Offer all effective parameters of the scanned asset by default, independently of the daily sheet's selection. Support one equipment subject per defect filing in the first release. Its repeatable problem rows (§53G) share that subject. Keep symptom code, reported priority and optional measured value distinct. Only a configured numeric field with a confirmed binding feeds §53C. |
| Directory grant | Compute the scope on the server from form eligibility, user's current filing rights and the explicitly permitted registry locations/units. A user's reporting visibility and access to a particular out-of-unit round do not implicitly authorize downloading that area's registry. Allow a roaming technician a deliberately granted full-site scope. `reporter_unit_id` still identifies the filing unit, and `subject_unit_id` still mirrors it. Store asset/position and any maintenance routing unit separately. Review current scope on delivery. |
| Minimal payload | Proposed authenticated manifest and paged registry endpoints under `/api`, e.g. `/api/asset-directory/manifest` and `/api/asset-directory/pages`. Ship (1) stable asset id, code, short title, position/location ids, active installation identity, effective logical tag and serial where policy requires it, class id and revision, (2) deduplicated location labels and flattened class definitions with stable binding ids, (3) sparse per-asset overrides, additions and removals, including FULL structure. For observation-only profiles omit history, full hierarchy objects, media, personnel and unused validation. Include the versioned unit/value constraints if numeric capture is enabled. |
| Consistent sync | Issue a grant-bound manifest with dataset generation, schema version, upper revision, expected counts and lease expiry. Page a consistent materialized version by a stable opaque cursor, using bounded pages, SQL scope joins and batched class/override reads. Initial build stages all parts. Commit each page and cursor together and activate the generation only once all dependencies and counts match. Resume after interruption. Send later upserts and tombstones for moves, swaps, deletions and lost scope. A class edit can invalidate many assets without sending 200k copies of the class. If a cursor expires or scope changes, renew from a fresh authorized generation. A generation id must identify reproducible data rather than a series of reads of changing live rows. |
| Device storage and UI | Add a Dexie version after v5 in `src/services/storage/db.ts`, retaining the existing stores and pending work. Add directory manifest, equipment, position/class dictionaries and overrides keyed by server/identity, grant and generation. Index normalized tag, code, position and class, use indexed lookup/typeahead and bounded results. Keep these stores distinct from bundle caches. Extend `FormFillPage.tsx`, `services/forms/mapFormFields.ts`, `DynamicFormField.tsx`, validation, local form types and `services/sync/formCatalogSync.ts`. Extend the web form-fill/detail screens as well, using scoped remote search. Reuse NFC capture and the strict logical-tag/serial rules from `matchLogSheetEntry.ts` without requiring a round entry. Distinguish scan from manual entry in the evidence. |
| Delivery, review and evidence | Pin `formSchemaVersionId` (the existing wire field is `schemaVersionId`), directory revision, installation id, scanned identifier, selected binding ids and labels, observation time and capture method with the local draft. Keep capture time distinct from the time of a later draft edit. Use existing `formDraftSync.ts` / `formSubmitSync.ts` / attachment ordering and action ids. On draft, final (including create-on-submit) and review, the server independently validates the form, filing permission, directory grant, pinned asset/parameters and resolution. A claimed client label, asset id or time is evidence only. Store server resolution and audit who resolved a conflict. Reopening/revisions preserve the original evidence. Repeating delivery creates one filing and one set of references. |

**Pilot example and handoff.** At 09:15 an operator hears abnormal vibration at motor M-12 without an assigned round. One scan opens a confirmation card showing position, installed motor and last directory refresh. The operator taps «لرزش», chooses «کار می‌کند ولی مشکل دارد», optionally adds a photo and saves. An actual instrument reading, e.g. 7 mm/s RMS at the drive-end horizontal point, goes in a separate typed measurement. A symptom alone never produces a number. Show «روی دستگاه ذخیره شد» immediately and a separate delivered state after acknowledgement. Retry the same filing and media identifiers after a disconnect. If the motor was replaced between capture and sync, resolve the installation at 09:15 or queue the evidence for identification by an authorized reviewer. Keep the original observation time and installation evidence.

For triage, show existing open observations the user may see for that installation, with the freshness of any cached result. Allow recording when this check is unavailable offline. On receipt suggest related observations for human review: two operators can independently witness the same event. Transport retries deduplicate by action id; a similar symptom alone must never discard an independent witness. A reviewer can monitor, close with a reason, or refer to CMMS and retain its reference (§38). The operator can see the disposition of their own filing. This reuses form delivery and attachments, avoids a round prerequisite and keeps spontaneous defects out of scheduled-completion statistics.

**Offline equipment directory lifecycle (proposed for a shared tablet).**

1. At online sign-in or a grant refresh, compute coverage on the server per user, site and published form. Include only fillable forms with offline equipment fields. Intersect their filing rights, permitted equipment areas, selectable parameters and field policies. An online-only field receives no offline dictionary for that purpose. If no form qualifies, return no directory grant and download zero directory pages; possession of an old manifest, a round bundle or permission to view reports cannot grant directory access. Check authorization on manifest, page, delta and submission requests.
2. Download the operator's assigned area(s) before the shift. Show the exact covered areas, last successful update and offline expiry. For a large fleet use paged, resumable downloads, local tag/code indexes, one parameter dictionary per class and sparse equipment overrides. Restrict lookups to the current form's granted slice even when two forms share stored rows. Store only IDs, searchable labels/codes, installation/tag binding and the parameters/units needed for that workflow. Fetch history, attachments and other details on demand online under separate authorization. An occasional visit to another area uses scoped online search or a separately authorized, expiring area download. Measure bytes, peak staging space and lookup latency on the pilot tablet before allowing broader coverage.
3. Issue a server-defined absolute lease expiry, bounded by the allowed offline session. Choose the duration with the site security owner based on shift length and the maximum acceptable offline revocation delay. Local use, reopening the app and changing the device clock cannot renew it. Check trusted server-time evidence on app start, resume and before every lookup. If expiry cannot be established safely, block lookup pending online verification. A disconnected, powered-off or suspended device cannot observe a new revocation or promise physical deletion at a wall-clock instant. Purge while running at expiry or on the first subsequent execution before exposing the cache.
4. On logout or account change, immediately block the previous directory, invalidate its session generation and cancel downloads. Purge active and staged equipment rows, class dictionaries, indexes, cursors, grants, cached search results and in-memory picker state. Do not persist directory responses in service-worker or HTTP caches. Guard page commits against the active account/session generation so a late response cannot repopulate deleted data. On crash or failed cleanup finish the purge before opening a new session's directory. A user without a qualifying form gets an empty directory even on the same tablet. On grant shrink while online, block removed coverage immediately and purge data no longer required by any remaining eligible form.
5. Keep only evidence already selected for an unsent filing (installation and parameter identity, value/unit, recording time and permitted evidence) in that user's protected outbox. Directory expiry or logout removes search access; it does not silently erase the only copy of an offline filing. Hide it from every other account and recheck current rights for delivery by its owner. Apply the separately authorized device-wipe policy when required. For unknown equipment or expired coverage offer a general observation awaiting identification only while the form itself is authorized offline. Never confirm a parameter from a stale or unauthorized catalogue.

Acceptance: prefetch one area on a production-size fixture; interrupt paging, logout mid-download, switch to a user with no eligible form, and let the old response arrive. Verify zero new directory downloads, no old results in storage or pickers and no access to the first user's pending work. Repeat after lease expiry while the app is closed, device-clock rollback and removal of one of two overlapping form grants.

**Template-derived equipment scope (proposed).** Location/unit membership is one source of coverage. For example, template A may belong to operational unit 01 while its authorized equipment set includes pumps in other units. Resolve its SCOPE or EXPLICIT equipment selection on the server without filtering those pumps back out by location. For an issued round, use its frozen entries and the operator's actual round access. For an offline defect form, allow an explicit form-to-template grant: for a user allowed to file that form and use the linked template, union the permitted area assets with only the authorized assets of that template, deduplicate, and return the minimal permitted equipment/parameter data. Assignment to a round alone grants access to that round's bundle; extending access to a separate form requires the linkage. Track grant sources so removing a template link drops only assets with no remaining grant. Recheck scope at sync and apply the same expiry/logout rules. Test that an out-of-unit pump on A is selectable, its neighboring unlisted pump is absent from the picker, and neither gains history access.

**Cross-unit walk-by defect (proposed).** An operator filing for unit A passes a pump in B and sees an oil leak. Grant authorized defect-form filers a site-scoped right to report cross-unit observations. Directory lookup, parameter selection, equipment history and access to other filings retain separate grants. The filing unit remains A and the existing subject-unit mirror stays intact. Store the resolved equipment, responsible unit and triage assignment separately.

1. Open the defect form, scan the tag if available, choose the general symptom "oil leak", and optionally add a note and photo. If the tag is missing, enter the visible code or a location such as "beside the east entrance to B". Neither a measurement nor selecting B as filing unit is required. The same flow works online and offline without downloading B's directory.
2. Offline, save the observation time, original identification evidence and stable action key in the reporter's private outbox. At delivery check current form, filing-unit, site and cross-unit intake grants. Treat a submitted unit, asset code or tag as a clue. Resolve the installation at observation time and derive the responsible unit on the server. Route a confirmed match to B. If identification is ambiguous, keep the evidence for an authorized site triager. An out-of-site reference or denied filing grants no assignment or equipment details.
3. Give B's designated reviewer scoped access to this routed defect and its evidence. Enforce that scope on the queue, detail, attachments and review actions. A's reporter sees the receipt, progress and permitted closing reason for their own report. This routing must neither expose A's other filings to B nor allow A to browse B's records. The intake response must not reveal whether a restricted equipment identifier exists.
4. Pilot acceptance: with only A's directory cached, record the leak in B offline, reconnect, then retry after a lost acknowledgement. Expect one report, one B assignment, filing unit A, and zero B directory pages downloaded. Repeat with an unreadable tag, replacement before sync, revoked filing rights and a different user signing in before delivery. Check triage scope and private outbox isolation.

**Replacement and incomplete coverage.** A tag commonly identifies the position. A new motor
can occupy it with the same tag. `asset_activation_history` records asset, active flag and time,
but lacks a historical position/tag assignment. Introduce versioned installation/tag bindings
(position, asset, tag, serial where used, effective interval, server revision). Record changes
atomically with registry moves, tag edits, activation and replacement. Preserve the observed
installation and the server's reconciled installation separately. Resolve a unique match for
the recorded interval only with adequate evidence. A clock conflict, reassignment, ambiguous
match or strict serial mismatch must never silently attach a defect to today's occupant.

| Device / server condition | What the operator can do |
|---|---|
| Complete, valid grant; installation and definition available | Select local affected parameters immediately. On sync, resolve against the pinned versions. Later class edits preserve the meaning of those selections. |
| Uncached tag, partial download, expired lease, missing definition, or identity conflict | Display the specific state. Permit a general observation with raw evidence, time, note and photo, queued or filed as **awaiting identification**. Offer verified parameter selection only when identity and schema are available. Strict serial failure cannot become a verified manual match. |
| Server detects a replacement or ambiguous historical binding | Store the permitted filing/evidence with an independent resolution status. A scoped reviewer can confirm the historic equipment or request clarification. Keep unresolved values out of equipment trends. No automatic substitution of the current occupant. |
| Access removed while offline | Revoke/expire the directory and purge cached reference data on the next permitted contact or lease expiry. Keep undelivered evidence isolated under its originating user and normal device-wipe policy. Surface authorization refusal without revealing the new unit's equipment. Never retry a denied filing as another user. |

Re-use Dexie transaction and lease patterns from `lookupStore.ts`/`lookupSync.ts`, session
isolation from `services/auth/sessionContext.ts` and the existing device wipe. Separate file/draft
delivery priority from bulk directory download. On low storage, pause staging and show coverage
and last completed sync. Preserve pending work. If all 200k assets must work anywhere without
connectivity, test a full **authorized** compact directory on the oldest supported tablet,
including the peak space for old and staging generations. Unit-scoped devices download only
their permitted area. The §51 media catalogue serves a different purpose.

<a id="cbm-measurements"></a>

## C. Query numerical measurements across rounds and forms

Keep `log_sheets` / `log_sheet_entries` and `form_submissions` with their own lifecycles,
revision tables, attachments and JSONB answers. They are the authoritative evidence. Derive
report rows from eligible source documents. This supports a history for one motor and fleet
questions such as “which pumps exceeded 7 mm/s last quarter?” without loading every answer map
into Java. Count affected parameters on defect filings separately. A count of observations is
useful alongside a trend, but cannot be averaged with measurements.

| Proposed structure | Content and integrity |
|---|---|
| Parameter identity and mapping | Use §53A source bindings. Map them explicitly to a reporting quantity with dimension, canonical unit and, for vibration, point/direction/method (e.g. drive-end horizontal velocity RMS). Preserve raw value and original unit. Require a reviewed conversion or give incompatible measurements separate series. Retired definitions and asset-specific fields retain identity. For forms, pin the mapping, asset-reference field and observation-time rule in the form schema version. |
| `asset_measurements` | One row per **answered, mapped numeric occurrence**. Include asset and parameter ids, original value/unit, canonical numeric value, observation and server receipt times, clock provenance, source kind, entry or filing id, source field binding/key and occurrence, source revision, unit context for authorization, applied limit revision or frozen payload and field-level severity/gate outcome. Distinguish zero, missing and non-numeric. Keep nonnumeric states/choices in source JSON and add a typed projection later only for a defined report. Media and free text stay in their owner document. |
| Lineage and uniqueness | Enforce one source owner, with FKs or equivalent checked source-specific links. Define a stable unique natural key per source occurrence (e.g. entry id + source field id; filing id + source field id + subject/occurrence when applicable). Carry source revision as the update watermark. A second delivery or a correction replaces the same current fact. Revisions remain inspectable via the source document. If time partitioning is introduced, design deduplication across partitions explicitly, including corrections that move a point across a month boundary. |
| Observation references | An indexed relation from filing to confirmed installation/asset and zero or more affected bindings supports defect counts, source navigation and later reconciliation. Track resolution independently of `DRAFT/SUBMITTED/APPROVED/VOIDED`. A general or unresolved defect can be filed without inventing a measurement. Link a form number to a specific equipment/quantity only once the mapping and identity are confirmed. |

**Timing and membership.** For historical log-sheet parity, default to the current chart clock
`COALESCE(completed_at, submitted_at)` and label it as round time. Entry `created_at` and
`updated_at` describe saves/edits. If actual measurement time is required prospectively, add
a pinned observation time at capture with a stated entry- or field-level granularity and return
it unchanged on retry. For new observations keep captured observation time, form `deviceTimeAt`
and server receipt time distinct. Compare reports on the same declared clock, use UTC epoch millis,
convert Jalali/Tehran date bounds once, and test inclusive UI end dates against half-open SQL
windows. Retuning uses the server's effective-time clock (§53D).

**Projection lifecycle.** Insert or update a durable projection request in the transaction that
accepts a source change. Use a monotonic source generation, a unique pending-work key and a
bounded retrying worker with checkpoint, retry count, error state and lag metric. Serialize rebuilds
per source, reread the authoritative version, and transactionally replace its current eligible
facts and acknowledge that generation. A stale job cannot resurrect a voided value or overwrite
a later correction. If work arrives during processing leave the newer generation pending.
Reports should enforce source authorization and current eligible status even while projection
catches up. Expose the success watermark or lag for users of freshness-sensitive reports.

| Source change | Effect on current measurements |
|---|---|
| Log sheet submitted/approved; form reaches its frozen approval threshold (§53F) with a confirmed binding | Project eligible answers once per source occurrence. Withdrawing mandatory approval removes those form points until approved again. The no-review and legacy rules are defined in §53F. |
| Void, reopen to draft, source deletion where allowed, or loss of confirmed asset link | Withdraw its facts. Exclude refused late/superseded submissions, revision copies, partial progress and drafts from normal trends. Preserve their source evidence. |
| Restore, re-submit, correction, review resolution or approved change of association | Rebuild from the currently eligible revision, remove keys no longer answered, and record the corrected source link. A form schema edit or a class retune alone never rewrites prior points. |

**Access and query plan.** Preserve `AssetAccessService.findReportable` for the round-report
asset picker. Form-derived rows additionally require the appropriate form/source visibility.
Knowing a visible asset or guessing a measurement id cannot grant access to another unit's
filing, count or tooltip. Enforce predicates in SQL before totals, pagination, downsampling,
exports and source detail. Start with B-tree indexes on (asset, reporting parameter, observed time)
for a single trend and a measured alternative beginning with parameter/unit/time for fleet
queries. Use typed numeric predicates, stable ordering with a tie-breaker and bounded chart
queries. For long periods return time buckets with count/min/max and drill-down to raw values.
Preserve spikes, changes of limits and gaps when aggregating. Exact breach counts use the field
severity and rule **applied at capture**. A fixed user-entered numeric filter is a different query.
Keep existing dashboard/compliance/alarm measures on their documented source until separately
validated. A casual observation must never credit completion of a scheduled visit.

**Measurement source in reports.** Include a confirmed numeric measurement entered against an asset/parameter in a defect filing eligible under its frozen review policy (§53F), keyed by its stable item id for a repeated measurement (§53G), alongside eligible log-sheet measurements for that same binding, point and unit. Return a source kind and an authorized source reference per observation. Give form readings their own color and marker (for example, purple diamonds versus blue circles for log sheets), a visible legend, accessible text and a source label in the tooltip. Keep source styling independent of warning/danger colors. Show coincident observations individually. Offer all eligible sources, log sheets only or forms only; use the same filter for totals, weekly/monthly averages and XLSX. In mixed aggregates show counts by source and identify the aggregate as mixed. Tables and Excel include an explicit source column on raw rows so provenance survives printing, filtering and copying. Reuse the historical bands in section D.

Acceptance example: a log sheet records 5 mm/s and an operator measures 7 mm/s in a defect form at the same motor, point and direction in the same week. An authorized all-source report shows two distinct markers, mean 6 and one reading from each source. Log-sheet-only shows 5. A second complaint selecting vibration without a value adds no point. Voiding the measured form removes its point and its contribution to the average. A reader without access to that filing sees neither the point nor its contribution to totals or exports.

<a id="cbm-chart-options"></a>

**User-configured charts.** From an asset, choose the period and one or more parameters. For each parameter select log-sheet sources (all permitted templates, specific templates or custom sheets without a template) and individual operational forms. Offer only visible sources with a numeric field mapped to the parameter. Compare sources side by side or combine comparable observations into one series. Give temperature and vibration independent series with explicit units.

- **Display and calculation.** Offer points, lines or bars and raw values, mean, minimum or maximum. Aggregate by day, week, month or full interval using observation time in the report calendar and timezone. Compute the mean from the sum and count of valid individual readings. Show the sample count and source breakdown for each point. Leave empty periods blank.
- **Request and saved view.** Store asset ID, stable parameter binding per series, explicit source selection, period, aggregation and display settings. Before aggregation enforce current asset and source access, approval eligibility, void status and compatible units and measurement points. Save only settings for personal views. Flag sources that became unavailable without widening a saved selection to all sources. Use the same result for chart and Excel.
- **Acceptance.** For horizontal vibration on motor M-12, the weekly round supplies 4 and 6 mm/s and the selected vibration form supplies 8. The combined weekly mean is 6 from three readings. Separate means are 5 and 8. Exclude a reading of 10 from an unselected form and a complaint without a reading. After form access is revoked, reopening the saved view or exporting it gives two readings with mean 5.

**Report catalogue and Excel acceptance.** Offer a filtered XLSX export on every report in this plan, including raw asset/parameter history, the chart's underlying points and band intervals, weekly/monthly summaries, problem equipment, alarms and defect observations. From each asset and each of its parameters allow exporting the selected date range directly. Preserve screen filters, units, time basis, timezone, access scope and the same consistent data cutoff. Export the entire filtered result across pages. Stream bounded batches; for large results use a scoped background export, split sheets at Excel limits and recheck download access. Keep numeric cells numeric and free-text evidence literal.

- Weekly/monthly: group eligible comparable measurements by observation time in the declared site calendar/timezone. Show period boundaries, unit, sample count, arithmetic mean, minimum and maximum. Missing observations have count zero and no average. Compute monthly means from raw sums/counts so a sparsely sampled week gets its proper weight.
- Problem equipment: expose the qualifying criterion (recorded warning/danger breach, open alarm, or unresolved defect), period, latest evidence and counts by kind. Count distinct assets for the equipment total. A complaint without a reading can qualify under defects but cannot enter a numeric average.
- Add «سوابق تجهیز» on the alarm list/detail. Open the report with asset, parameter when known, and a time window around the triggering observation preselected. Highlight the source event. If a parameter binding is unavailable, open authorized asset history with that limitation visible. Recheck report/source permissions on navigation and export. Test a restricted user and compare chart, table and workbook on the same filter.

**Capacity is a workload question.** 5,000 assets × 3 readings/day × 365 ≈ 5.48 million points/year.
200,000 × 3 × 365 = 219 million/year before weekly CBM, indexes, WAL or corrections. Measure
real visit rate, field mix, retention, burst after a shift and concurrent reporting. Benchmark
a 90-day asset trend, a year of one quantity across a unit, a fleet exceedance search and an
offline catch-up burst with PostgreSQL query plans, bytes on disk and p95. Compare ordinary
indexes, time partitions and daily aggregates on the same workload. Size backup/restore,
backfill and retention windows as well as reads. Partition the derived data first if measurements
justify it. Source JSON alone and “a table per class/month/form type” do not solve these queries.

<a id="cbm-limits"></a>

## D. Draw the warning and danger limits that applied over time

**Display two kinds of evidence.** Show the engineering warning/danger limits in force on the
calendar as step lines. Each measured point separately identifies the definition and range
actually used by its issued round or pinned observation. For example, a round is issued at 08:00
with warning max 8 mm/s. Engineering lowers it to 6 at 10:00. The operator records 7 at 11:00
offline and delivers it the next day. The calendar line steps from 8 to 6 at **10:00**, even if
there was no reading then. The point's tooltip shows the applied max of 8 and its original
judgement. Under the new engineering limit the same number would breach; the historical alarm
and severity remain as recorded. Identify both limits when they differ.

**Required historical-report acceptance.** For each asset/parameter, plot all known lower and upper warning/danger bounds effective at the observation instant. An offline reading taken at 09:59 belongs to the old interval even if delivered after noon; a reading exactly at a 10:00 change belongs to the new interval. The step occurs at 10:00 even without a reading then. Preserve the separately frozen rule that actually produced each point's severity. Export both kinds of evidence with clear column headings. In a weekly or monthly bucket spanning a retune, keep the underlying change instant and calculate recorded breach counts per point. Never judge the bucket mean against today's line. Mark missing historical evidence explicitly in the chart and XLSX.

1. **Write the history at the mutation.** Proposed append-only effective revisions per
   parameter binding and owning level (class, subclass or asset). Store effective-from UTC,
   deterministic revision sequence, actor/change time, unit, all four nullable bounds,
   conditional rule and explicit inherit/clear/override operations. Represent validity as
   half-open intervals. Persist edits and history atomically. Serialize edits for an owner/binding,
   forbid overlapping or ambiguous effective intervals. Use server mutation time as the default
   effective date. An asset's active override masks a parent retune for the bounds it owns.
   Reverting to inheritance resumes the parent's then-current version. Record field-source
   changes, removal/disable, parent/class reassignment and unit/conversion changes as well.
   Keep the timeline of assignments so old dates never resolve through today's class tree.
2. **Cover every writer.** Class field create/edit/disable currently include direct repository
   writes in `AssetClassWebController`; per-asset changes go through
   `AssetFieldOverrideService.save`. Put effective-history updates behind the owning master-data
   services, including hierarchy changes, import and subsequent bulk writers. Build a baseline
   of active definition and override versions at rollout, using a consistent cutover watermark.
   Store versions by defining owner and compose only the queried asset's relevant intervals.
   A class-wide change should not synchronously insert 200,000 per-asset copies.
3. **Record applied evidence.** Freeze a version or exact effective band at sheet generation and
   at capture/pinning for a typed form measurement. Use the effective field definition and sibling
   answers to distinguish an applicable band, a gate that suppressed it, missing gate input and
   absence of a band. `max_severity` is entry-wide. A field's tooltip must use its own evaluation.
   `entryRange` limits input and must never appear as a warning or danger line. With a conditional
   policy, label the configured line as conditional and show applicability per observed point.
   Avoid claiming knowledge of machine state between readings.
4. **Change the report contract and plot.** Update `AssetParameterReportService`,
   `AssetParameterChartSeries`, `AssetParameterChartPoint`, `ReportWebController`,
   `templates/reports/asset-parameters.html` and `static/js/asset-parameter-chart.js`.
   Return points plus ordered, clipped `bandSegments` with effective interval, source, unit,
   warningMin/Max, dangerMin/Max and gate. Include the segment active at the left edge and all
   changes up to the right edge, even in empty buckets. Use a proportional epoch-time x-axis
   with Persian display labels. Render up to four independent stepped lines, one-sided bounds,
   explicit gaps on clear/unknown and no interpolation across revisions. Keep coincident points
   distinct. Source links/tooltips explain applied limits and data precision. Apply identical
   semantics to a tabular report or exported series when offered. This chart lives in the
   **backend panel**. PWA work here is preserving source identity, units and capture time.
5. **Be honest about older data.** Existing sheet snapshots can establish the band applied to a
   particular reading. They generally cannot establish the instant engineering changed a band
   between two sheets. Backfill point evidence from the frozen class **and** that asset's delta.
   Where a trusted effective-time record is unavailable, label the calendar interval unknown,
   leave a gap and show a point annotation when evidence exists. A pre-snapshot legacy value can
   remain visible with “historical limit unavailable.” Start the continuous line at the first
   trustworthy baseline. Never project today's limits backwards, infer a change at the next
   reading, or silently substitute an audit timestamp without proving it records that mutation.

<a id="cbm-delivery"></a>

## E. Delivery order, decisions and release checks

| Deliverable in implementation order | Exit condition |
|---|---|
| 1. Agree on identity, clock, grants and scale. Capture a representative fixture and baseline the existing reports. | Maintenance and operations identify which fields are comparable, an installation swap, and representative readings. Measure initial and delta download budgets, registry bytes, report latency, acceptable projection lag and required offline duration with the actual devices/site. |
| 2. Add identity, installation and effective-limit history, capture baseline, then start preserving revisions on every writer. | Legacy reads continue, edits/imports populate consistent history, and the first date with trustworthy calendar limits is documented. Begin this before promising historical charts. |
| 3. Template selection, backend generation and versioned PWA consumption shipped in §53A (V38). Keep its regression checks in later releases. | Shadow-preview old templates against current output, deploy the compatible backend, upgrade devices, then enable selection per pilot unit. An old client can finish its existing work and cannot claim an incompatible new round. |
| 4. Add authorized directory sync and form subject/parameter fields; pilot one area, then a roaming profile. | New endpoints validate grants, old clients do not get unsupported form schemas, the directory can resume, and a device can record a multi-parameter defect and photo offline and deliver them once. Ship server support before the PWA, enable new form definitions last. |
| 5. Build the reporting projection and historical chart under a read switch. | Start change capture before backfill. Process bounded id-keyset batches with persisted checkpoints and version fences; retry safely alongside live changes. Count eligible sources/answers by day, unit and status, reconcile values, exclusions and band evidence with source snapshots. Publish unmatched legacy mappings for review. Compare old and new results on the same clock; document intended differences. |
| 6. Roll out after representative load and recovery drills. | Monitor registry generation lag, incompleteness, cache bytes, unresolved scans, refused data, oldest queued projection, reconciliation drift and p95. Disable new authoring/downloads or switch report reads back independently. Continue accepting already-issued supported work and pinned offline drafts. A previous PWA binary must not erase a newer IndexedDB containing unsent work. |

**Product decisions to close before enabling each feature**

| Decision and owner | Proposed first-release choice |
|---|---|
| Operations and maintenance: should future parameters automatically appear? May an asset have no selected questions? | ALL-EXCEPT for broad rounds, ONLY for specialist CBM. Show inheritance and scope drift in preview; require an explicit inspection-only decision for empty assets. Offer per-template reusable parameter sets later if repeated configurations justify them. |
| Maintenance engineering: what identifies a comparable reading? Which time is accurate enough, and can limits be backdated? | Approve quantity/point/direction/unit mappings. Capture actual observation time prospectively. Use server-effective changes going forward. If retroactive corrections are required, add effective time **and** recorded time with audited amendments and agree what version of history exports use. |
| Operations and access owner: who can see which directory, for how long offline, and who may reconcile a scan? | Start with authorized local areas and a separately granted roaming profile. Agree lease length, strict serial/manual policy, reviewer authority, clock tolerance and procedure for unresolved equipment. Form eligibility, installation ownership and reporting scope require separate checks. |
| Maintenance and form owner: does a complaint require a measured value, approval or a work order? | Allow multiple affected parameters or a general defect and no numeric value. Optionally enable a typed reading. Apply the approval policy frozen on each filing (§53F). Model several defects on one asset as distinct rows (§53G). §38's triage, duplicate open defects and CMMS handoff can follow independently. |
| DBA and product owner: what must stay fast, for how long and on which devices? | Record p95 targets for indexed NFC/manual search, full/delta synchronization, a one-year trend and fleet filters. Set retention, permitted projection lag, chart resolution, cache/storage ceiling and maximum offline interval from the pilot. These are sign-off inputs, not measured guarantees. |

**Acceptance and regression matrix**

| Exercise | Expected result |
|---|---|
| Daily and weekly templates over the same asset, two classes sharing a key, subclass, FULL-only field on an empty base, asset removal, RANGES_ONLY retune, required excluded field and a dependent condition. | Preview, generated snapshot, panel, PWA offline, server validation, severity and the lookup/media grants agree. No cross-class key collision. Deselecting a parameter cannot change another template. A future class field follows the selected mode. |
| Two same-class bundles merged in reverse order, a metadata refresh, old snapshots, zero selected fields, superseded work restored after an edit. | Issued sheets render independently. No global-cache fallback for a deliberate empty result. Restore carries only compatible answers and surfaces incompatible evidence. Pending/offline work remains recoverable. |
| Full 200k and small scoped profiles on the oldest supported tablet. Interrupt every sync phase, revoke a unit, swap users, force quota exhaustion and change a class mid-download. | Atomic coverage, resumable progress, bounded memory, clear incomplete/expired state and timely revocation. No stale directory or queued file crosses accounts. Measure staging peak as well as steady-state size and local scan/search latency. |
| Scan positions before/after replacement, duplicate/unknown tag, wrong/missing strict serial, stale grant or class, manual code, ambiguous clock. Submit an offline photo, retry after a lost acknowledgement, resolve a pending subject. | Preserve original evidence, issue one authorized filing, require review when ambiguous, and keep unresolved/general observations out of numeric charts. Server rejects unauthorized references even when syntactically valid. |
| Draft → submit → approve → unapprove → void → restore → reopen/correct → resubmit, including overlapping worker retries and backfill. | Exactly the eligible latest source occurrences appear once. Removed answers disappear. Queued old work cannot resurrect them. Form evidence and alarm/compliance counts retain their original meaning. A restricted form value never leaks through fleet totals. |
| Retune each of four bounds between readings; remove one bound; edit parent with asset override; restore inheritance; gated reading; old sheet delivered late; legacy evidence gap; unit change; exact interval boundary. | Calendar steps at the effective instant even with no nearby reading. Applied tooltip retains the old snapshot. No invented line, linear ramp or retroactive breach. Unit-incompatible series are separate. Tabular and chart results agree, including the first instant of a requested window. |

When implementing, extend backend `PerAssetOverrideMobileSyncIntegrationTest`,
`LogSheetFormDataValidationIntegrationTest`, form review/reopen/attachment integration tests,
`AssetParameterReportServiceTest` and `AssetParameterPageRenderTest`. Extend PWA
`sheetFieldDefinitions.test.ts`, `perAssetOverrideSync.test.ts`, `dbSchema.test.ts`,
`dbVersionGuard.test.ts`, NFC capture/match, form media/order and session-switch tests. Share
representative wire fixtures between the suites. Add PostgreSQL integration coverage for range
boundaries, concurrency and projection reconciliation, a rendered chart check and a real offline
tablet run. Record the actual measurements with the pilot dataset.

Use the next unused Flyway version for each shippable schema/seed change. V38 shipped the §53A parameter bindings and issued schema.
Introduce or reuse authorities deliberately; new authorities need explicit system-role grants,
service-level scope checks and role-duplication coverage. Keep Persian messages and panel CSP
in all new screens. On delivery update [schema](schema.md), [hierarchy](hierarchy.md),
[security](security.md), [forms](forms.md), [log sheets](log-sheets.md), [reports](reports.md),
[jobs](jobs.md), [performance](performance.md), and the PWA's `docs/storage.md`,
`docs/sync.md` and `docs/device-features.md` alongside each implemented slice.


<a id="cbm-form-policy"></a>

## F. Connectivity and approval policies for operational forms (proposed)

These proposals extend sections 53B–F for web and PWA forms. Section 53A shipped in V38. The policies below describe future development.

### 1. Form builder settings

Provide three independent controls. Before publication, preview the form with the site server reachable and disconnected. Show what the operator can view, fill, save and finalize in each state.

| Setting | Choice | Effect |
|---|---|---|
| Form capture | Online and offline, or site server required | Online-only applies to every field, attachment, signature, draft save and final submission. |
| Field capture | Inherit from form, or site server required | Applies to all types including numbers, text, multiselect, lookups and photos. A child can tighten the form policy. Restricted lookups always use live search. |
| After submission | Final on submit, or reviewer approval required | Determines eligibility for official reports independently of connectivity, filing rights and visibility. **Built as the form's approval policy (V74, §60)**: `NONE` / `OPTIONAL` / `REQUIRED`, frozen onto each filing; maintenance needs and alarm samples follow it. The two connectivity settings above are not built. |

**Pilot.** In a motor defect form allow offline selection of permitted equipment and affected parameters, notes and a leak photo. Search personnel online for the responsible specialist. If the specialist is optional and blank, allow the operator to queue the report offline. If required, retain the rest of the draft and name the blocking field beside the final-submit button. An entirely server-only form uses the form-level setting.

### 2. Capture, save and disconnect behavior

Online means the site server accepted the authenticated session and acknowledged the operation over an authorized connection. Public internet is unnecessary. A Wi-Fi indicator, device clock or browser network flag cannot establish successful delivery.

| Condition | Tablet and web behavior |
|---|---|
| Online-only form while disconnected | Show its name and lock reason in the authorized catalog. Block new forms, deep links, server draft edits, media capture and finalization. |
| Mixed form while disconnected | Allow edits to offline fields. Label a locked field «برای ثبت به سرور وصل شوید». Block selection, edits, clearing, manual code entry, alternate scans and attachments for that field. |
| Disconnect after searching or editing | Discard late results. Mark an unacknowledged restricted edit as unsaved and ask for re-entry after reconnection. Keep permitted offline answers. Support incremental direct saves for longer online entries. |
| Finalizing a mixed form | Queue normally when restricted fields are optional and blank. A required restricted value or one already saved on the server requires online finalization against the current draft. Incomplete drafts are allowed. The server evaluates conditional requirements. |
| Server saved but acknowledgement was lost | Recover the result using the operation ID and submission ownership. Replay returns the same receipt. A new edit against a stale base raises a recoverable conflict. |

**Write contract.** Provide a direct change/clear operation against an owned server draft, creating it first with a stable identifier if necessary. Check the user, filing unit, form, version, draft, field key and current access at initiation and write. Bind any short-lived authorization to that context and base revision. A device timestamp or client claim of being online cannot prove live capture.

Normal sync for mixed forms applies only permitted offline changes. Omission of a restricted key preserves the server value. Reject an explicit restricted value or clear in a queued request atomically with an actionable error. Validate the merged server and permitted client data on finalization. Apply the rule to create-and-submit, draft, reopened, recovered and web paths.

**Media and history.** Upload restricted photos, audio and signatures directly to an authorized server draft. Check ownership, type, field key, file ID and size on every operation. Mark interrupted uploads incomplete, expire temporary files and return the original receipt after a lost acknowledgement. Mixed forms retain normal media queues for unrestricted fields. Exclude restricted IDs, labels, text, files and search results from Dexie, persistent drafts, archives, queues, HTTP/service-worker caches and request logs. Apply this to detail, history deltas, revisions and attachment downloads. Offline history can carry a saved-on-server marker. Full online detail requires VIEW.

### 3. Online-only lookup and access scope

Today `FormCatalogService` derives required lists from fields. `LookupGrantService` combines fillable forms and assigned open sheets. `GET /api/lookups/{code}/items` supplies offline pages. New-form and draft panel searches have separate routes. Existing parent filters narrow the choices. [Current lookup behavior](forms.md#reference-labels-and-parent-filtering)

1. **Separate search rights from download rights.** Use one server scope calculation for catalog `requiredLookups`, bootstrap, sheet bundles and each download page, resume and lease renewal. An online-only form or field grants no offline list. Exclude initial options, rows and labels from definition and history DTOs.
2. **Handle shared lists explicitly.** Keep only the offline coverage independently granted by another form or issued sheet. An online-only field still uses live search. A global no-download policy on a sensitive source such as personnel overrides every consumer. Show affected offline forms and open sheets before enabling it and provide an online path or alternative reference.
3. **Bind search to the field.** Proposed `POST /api/forms/{id}/fields/{key}/search` takes form version, filing unit, term, parents and cursor. For saved drafts derive form and version from the submission. Share the service across web and mobile. Resolve list, columns and scope server-side. Viewing history grants no filing lookup rights.
4. **Scope before searching.** New forms require an active definition and FILL rights in the filing unit. Drafts also require an editable state and access to that submission. Intersect user, unit/site, source scope and permitted parent rows. Require an explicit subject-specific cross-unit grant. Block publication of a unit-scoped lookup without an ownership relation. Enforce parent filtering and access as separate query predicates. Invalidate the child selection and pending searches when its parent changes.
5. **Return minimal transient results.** Pilot with two characters, about 300 ms debounce, at most 20 results per page and a cursor bound to user, field, term and scope. Enable exact-code/NFC only when authorized. Return the selection ID and permitted columns with `Cache-Control: no-store`, held in view memory. Prevent guessed terms or IDs from revealing counts, hidden columns or out-of-scope rows. Recheck membership, row access and parent at save. Disable unlisted codes.
6. **Purge on access changes.** On logout, server/account switch, expiry or revocation block old caches and invalidate in-flight requests. When the last independent offline grant disappears, purge its rows, indexes and staged downloads. Preserve separately authorized pending submissions under their recovery policy. A disconnected device learns of revocation at local expiry or reconnection. Consider that delay before granting sensitive data its first download.

### 4. Finalization with or without approval

Today final submission freezes answers in `SUBMITTED`. Authorized reviewers can approve, withdraw approval, void or reopen, with the previous submitted state preserved on reopen. Freeze the proposed approval policy on the filing and retain the existing four states.

| Frozen policy | Final submission | Review queue and official CBM reporting |
|---|---|---|
| Approval required | `SUBMITTED`, labeled «در انتظار تأیید» | One entry in the authorized review queue. Confirmed measurements enter official reports on `APPROVED`. |
| Final on submit | `SUBMITTED`, labeled «ثبت قطعی» | Immediately eligible, with no queue entry, reviewer or approval timestamp. Reject approve/unapprove calls. |
| Legacy | Existing status labels and review actions | Preserve optional review and history. Count eligible legacy `SUBMITTED` or `APPROVED` filings once each. |

Default new forms to final on submit. Existing forms retain legacy behavior until their author publishes a choice. A policy change must preserve historical review decisions and report dates. Distinguish queued locally, server receipt, awaiting review and final in the operator UI.

Restrict the queue, counts, detail and decision through endpoint authority and `FormAccessService.assertCanReview`. Today review requires supervision of the subject unit or global supervisory capability, and the subject unit equals the filing unit. Routing equipment to maintenance confers no review right. For the pilot, require a second authorized person for new approval-required forms and confirm availability before enabling the policy. Review online in the panel and sync status to the PWA.

Unapprove returns the filing to the queue and removes its official point. Withdraw approval before reopening an approved filing. Reopening snapshots the submitted revision and resubmission starts a fresh approval cycle. Void removes queue and reporting eligibility. On unvoid apply the original policy. Audit actor, server time, revision and required reason. Use locking, base revision and persistent receipts to prevent duplicate concurrent decisions. Authorized staff may see a defect immediately with its pending status.

### 5. Effect on CBM workflows

| Section | Shared rule and acceptance condition |
|---|---|
| 53A, issued sheets | Preserve pinned per-asset definitions and custom-sheet behavior. Operational form capture/review policy does not change existing sheet completion. |
| 53B, defect filing and directory | An online `assetRef` or affected-parameter field uses its form-scoped service and grants no directory download. At publication, require online child capture if an authorized parent selection cannot be retained offline. Allow a general defect or unidentified asset only if the form permits it. Preserve 53B installation replacement, cross-unit access and asset resolution at observation time. |
| 53C, measurement history | Include only answered numeric values confirmed against asset, parameter, unit and observation time. Apply the frozen form review policy and separate sheet eligibility consistently to details, charts, means, counts and Excel. A defect or photo alone contributes no point. Rebuild the same point idempotently on state change and enforce current eligibility and access on reads while the rebuild is pending. |
| 53D, limits | Record observation, delivery and approval times separately. Late approval preserves the observation's chart position, original equipment and applied limits even after a retune or replacement. |

### 6. Delivery and acceptance

1. **Versioning.** Add form/field capture and review policy through a new migration. Extend `FormSchemaService.publish/publishAll` equality beyond fields to policy changes. Preserve pinned drafts, older submissions and legacy defaults.
2. **Server and panel.** Implement separate download/search authorization, row scoping, restricted writes and authorized reads. Apply the same checks to creation, amendment, attachments, finalization and history. Seed and explicitly grant new authorities in a migration. Then add builder controls, dependency validation, Persian status labels, the review queue and reports.
3. **PWA and APK.** Read policy from the pinned schema in `formCatalogSync`, `lookupSync`, `LookupFieldInput`, `FormFillPage`, local drafts and submission/media queues. Scope history and recovery to the account. Keep restricted content out of persistent stores and service-worker caches.
4. **Tightening and rollback.** Inventory shared forms, rounds, lease duration and open drafts before changing policy. A known server draft uses its version and current rights. A local-only draft with unprovable creation time cannot bypass a new restriction using its schema ID or device clock. Preserve pending data for its owner to reconcile online. On rollback stop issuing new restricted forms and preserve receipts, versions and pending work.

| Pre-release exercise | Expected result |
|---|---|
| Personnel lookup on an online-only form, from sign-in through bootstrap, search and disconnection | Zero downloaded pages and local personnel rows. Only permitted results in view memory. Search stops offline. |
| Two forms and a round share one list. Revoke one grant, then the last. Switch accounts mid-request. | Retain only independently granted offline coverage. Online fields never use that cache and late responses cannot repopulate the previous account. |
| VIEW-only user, adjacent unit, altered field/submission ID, invalid parent, retired choice and another user's cursor | Restrict search, writes and downloads at the service and query layers. Reveal no unauthorized rows, columns or counts. |
| Mixed form with required and optional lookups. Disconnect before/after selection, during photo upload or between save and receipt. Restart. | Preserve permitted answers. Queued operations cannot create or clear restricted values. Recover committed actions once. |
| Online-only form in airplane mode, direct links, history, revoked rights and older clients | Block restricted capture and recovery. Inspect Dexie, browser and service-worker caches, archives and file queues for restricted data. |
| Two review policies, concurrent reviewers, unapprove, void, reopen, resubmit and later policy change | Queue only authorized filings requiring review. Preserve real decision history and revisions. Include or remove the official point exactly once. |
| Same motor on two rounds and a defect form, equipment replacement, retune between observation and approval, revoked reporting access | Preserve independent sheet definitions, numeric provenance and historical bands. Match totals and Excel to the chart. Defect access cannot expose otherwise restricted history. |

Before the pilot the data owner identifies sources that may never be downloaded, and the unit supervisor identifies a second reviewer. Measure search latency on the site network, pages downloaded and local bytes on the actual tablet. Run the acceptance matrix on the release server/APK pair before rollout.

<a id="cbm-repeatable"></a>

## G. Repeatable items and subforms (proposed)

**Pilot example.** Open one defect form for M-12. The header identifies equipment, installation, filing unit and reporter. In the problems group enter an oil leak with one photo and no reading, then abnormal vibration with point, direction and a reading of 7 mm/s. Expect one tracking number, two problems and one measurement. Reordering preserves the leak photo's owner. Authors can use the same structure for other forms.

### Authoring and capture

**HSE example.** One incident header records time, location and what happened. Configure an observed violations group with at least one row. Each row has a violation type, description and its own photo field. If exactly one photo per violation is required, a missing-glasses row and a blocked-exit row each need their own photo before finalization. Allow incomplete drafts and identify the row missing its photo. Count one incident and two violations.

- Support zero or more named groups with stable keys, singular/plural labels, display order, minimum/maximum row counts and independent child fields. A 0–1 or 1–1 group is a single-instance subform. Limit the pilot to one level and one review per filing. Preserve simple forms.
- Select one asset in the defect header. A row can hold problem type, notes, affected parameters, observation time, reported severity, photos and an optional typed reading. A vibration symptom alone contributes no numeric measurement. On asset change revalidate every row's dependent references. Preserve notes and photos for review and require operator confirmation before attribution to the new asset.
- On web and tablet show a collapsed summary such as «۲ · لرزش غیرعادی · ۷ mm/s». Show counts and incomplete rows. Support adding, editing, reordering and deleting, with undo until save for populated rows. Allow incomplete drafts. On finalization check cardinality and each row's required fields, and focus the exact invalid field on selection. Enforce payload, row and media limits server-side and size them with representative devices and data.

### Versioned definitions, storage and attachments

| Component | Proposed design |
|---|---|
| Form version | Freeze group and child keys, types, required flags, units, references, parent dependencies, connectivity and cardinality. A child edit creates a new version. Reopened and old drafts keep theirs. Reject duplicate keys in a group, dependency cycles and ambiguous cross-row references at publication. |
| Server storage | Keep header answers in `form_data`. Store child answers by submission FK, group key and stable row UUID under a unique constraint. Store order separately for display. A single base revision protects header and rows. Finalize every row and all workflow effects in one transaction. |
| Web and PWA | Return group arrays separately from scalar answers. Address a value as `problems / <uuid> / vibration`. Identical text can belong to distinct rows. Return the path and a Persian validation message. Use the same version and order for print, history and review. |
| Media | Extend submission/field ownership with group and row in references, upload/download checks, local attachments and late delivery. Create the server draft and row before sending the stable file ID. A late upload for a deleted row cannot attach elsewhere. Preserve historically referenced files under revision retention and expire unreferenced temporary files. |

### Offline storage, connectivity and access

1. Generate the row UUID on creation. Atomically save local draft changes, order, explicit deletes, photo references and pending actions. Sync draft and rows first, media second and final action last. Missing data in a partial update does not delete it. Replaying a lost receipt cannot duplicate a row or file.
2. Use the parent's base revision for concurrent edits. Surface a web delete versus an offline edit as a resolvable conflict. Preserve both versions for the authorized owner to compare. Late sync or retry cannot resurrect a deleted row. Do not reuse its UUID during the retry/history window.
3. Apply the most restrictive policy across form, group and field. Create, edit, delete and reorder an online-only group directly on the server. A restricted specialist field can coexist with offline problem rows and photos. Deleting a row containing a protected answer needs online confirmation against the current revision. Required restricted fields can block finalization under §53F.
4. Scope each lookup by form, unit, version, group, field and ownership of the draft row. Resolve its parent from the header or the same row. A parent change affects only that row's dependent selection/search. For a new local row, first create an authorized server draft and row or use only the new-form search context in 53F. Reject row and media IDs belonging to another submission, group or unit. Limit downloads to the authorized source and scope.
5. Approve the whole filing once. On reopening, allow the reviewer to identify the problem row by ID. Freeze the prior header, items, order and media references. Apply correction, resubmission, void and unvoid to all items under §53F.

### Reporting, delivery and acceptance

Count defect filings, individual problems and valid measurements separately. In §53C identify an observation by filing, group, row UUID and measurement field. Two rows can contribute two readings. Reordering cannot create another observation. Correcting or deleting an item rebuilds only its current facts. Require approval when configured. Use row observation time and effective limits under §53D. Export a header worksheet and an items worksheet joined by tracking number. Apply the same time, unit, state and access filters to both.

| Delivery step | Acceptance condition |
|---|---|
| Form builder, versions and rights | Publish simple, single-instance and repeatable forms. Old drafts retain their version. Prevent unsupported clients from submitting partial records with rows silently omitted. |
| Server and web panel | Two similar problems on one asset have distinct UUIDs. Reordering retains photos and validation paths. Enforce bounds, conditional requirements and media ownership on direct requests. A bad row rolls back the entire finalization. |
| PWA and APK | Create two rows with photos offline, restart, reorder, then lose the first network acknowledgement. Retrying produces exactly one filing, two rows and one copy of each photo. Deleted rows stay deleted. |
| Review, reporting and pilot | After M-12 becomes final, panel, tablet, chart and Excel agree on one filing, two problems and one reading. Unapprove, reopen, correct and resubmit without duplicate points. |

**Delivery across 53B–G.** Agree asset/parameter identity, unit boundaries and observation clock with the data owner. Deliver versioned 53F policies and 53G groups on the server and panel. Implement authorized writes, review and search before publishing restricted definitions. Pilot compatible clients, offline recovery and the 53B directory in one unit. Start collecting limit history and installation changes before the pilot. Enable 53C and 53D reports and Excel after reconciling events against source filings. Publish per-unit form definitions last. Disabling new capture must preserve delivery and review of previous versions.

<a id="cbm-technical"></a>

## H. Technical delivery details for 53F and 53G (proposed)

This is a proposed backend and PWA contract. Table and route names below are design candidates. Each step has testable acceptance criteria.

### 1. Definitions, publication and compatibility

<a id="cbm-form-versioning"></a>

#### Form versions from publication through offline delivery

**Available since V34.** A form version records its published questions. Different submissions can use the same definition with different answers. `FormSchemaService` stores field definitions per form and normally reuses the latest version ID when definitions match. The tablet retains the definition it started with. On first delivery the server resolves the version for that form and saves its trusted snapshot. Subsequent edits and finalization use the frozen definition. [Current contract and legacy draft recovery](forms.md#offline-form-recovery-f-02-and-f-05)

| Data | Question answered | Web and PWA behavior |
|---|---|---|
| `schemaVersionId` | Which definition did the operator fill in? | New questions or unit changes apply to new work. Versions 3 and 4 below are illustrative. Store the server-issued identifier. |
| `expectedUpdatedAt` | Which acknowledged revision of this filing did the editor see? | Since V36–V37 web and tablet send a base revision. Locking and revision checks prevent silent overwrites even with identical form definitions. The tablet retains its answers for comparison. |
| Action ID and receipt | Did the server already accept this operation? | Replay in the same submission cycle recovers the receipt. Reopening starts a new correction and submission cycle. [Conflict and receipt contract](forms.md#concurrent-edits-and-incremental-form-history-v36v37) |

**Acceptance example.** In the morning an operator starts version 3 of a defect form offline and describes a leak. At noon version 4 adds a required cause-of-stoppage field. Even if the tablet refreshes its catalog before draining the queue, the morning draft must deliver against version 3. A new version 4 submission requires the cause. Detail, print and reopening retain the morning filing's labels, units and rules.

**Proposed extension.** Include form/field connectivity, review policy and repeatable group definitions in each published version. Freeze each group's stable key, order, bounds, connectivity and child fields. A policy-only change creates a new version. Lowering a five-row limit to three cannot invalidate an existing four-row draft. Requiring approval for future work cannot enqueue already final filings. Row UUIDs and answers belong to the filing. The builder publishes only the structure.

**Access on delivery.** A pinned version defines available fields and valid values. Recheck current action, filing unit, asset and reference rights on each live search, save, finalization and review. A known version cannot authorize delivery after unit access is revoked. Explain the refusal and retain the owner's draft under retention policy. Apply §53F revocation and offline coverage cleanup separately when disclosure must cease.

**Legacy upgrade test.** Compare `legacyFields` in full against a trusted definition of the same form. With new policies, identical fields can have different approval or connectivity rules. For a first legacy delivery accept field matching only within the legacy compatibility path with provable policy. Refuse ambiguous matches with an actionable reason and retain answers for review. Separately test foreign form version IDs, concurrent edits, revocation and lost receipts.

- Use the next free migration for definition `capture_policy`, `review_policy` and field connectivity. Backfill existing data to offline-capable capture and optional legacy review. CHECK constraints limit values. Default newly authored forms to final on submit.
- Store group owner, stable key, order, min/max and connectivity. Give children stable IDs and unique keys within each group. `FormSchemaService.publish` and `publishAll` compare a versioned model including header, ordered groups and children. Reuse equivalent versions. Check dependencies and source access before publication.
- Pin the version and effective approval policy on first save. Use `(submission_id, group_key, item_uuid)` as logical identity with order and JSONB answers. Index `(submission_id, group_key, sort_order, item_uuid)` for browsing. Use a composite FK for child media. Tombstone deleted rows while history or files reference them. Read legacy headers and attachments under their original identity.
- Roll out additive columns and contracts, then dual readers, then restricted form publication. Filter catalog versions by client capability and check it again on writes. UI rollback must preserve queued filings and newer IndexedDB structures.

### 2. API contracts and write transaction

| Proposed operation | Inputs and response | Service rule |
|---|---|---|
| Catalog | Form version, required capability, policies for form/field/group and reference access mode | Share scope computation between `FormCatalogService` and `LookupGrantService`. Return an offline-safe history projection. |
| Online field search | Form or submission, optional group and row UUID, field key, version, unit, term, parents and cursor | Resolve list and columns server-side. Filter rows and parents in SQL before LIMIT. Reject cursors from a different context. Exclude results from logs and caches. |
| Direct restricted edit | Server draft, field path, value or explicit clear, base revision and operation ID | Check access and reference validity before writing. Return only action identity, new revision and a saved-value marker for local persistence. |
| Save header and items | Explicit create/edit/delete/reorder operations, stable item UUIDs and parent base revision | Commit header, items and receipt together. Lock parent, reject stale or out-of-schema operations. Delete only on explicit instruction. |
| Final submission and review | Existing draft/submit and review paths with schema version, retry identity and base revision | Validate merged persisted/request data and ownership of all media and rows before transition. Commit state, history and report rebuild request atomically. |

Proposed body for saving the offline portion of a draft:

```json
{
  "schemaVersionId": 81,
  "expectedUpdatedAt": 1795000000000,
  "clientActionId": "659b9581-a845-4f61-90bb-4ba76d32e378",
  "itemChanges": [{
    "op": "create",
    "groupKey": "problems",
    "itemId": "df11b963-e726-47d6-ae26-48df064a6a58",
    "position": 0,
    "answers": {"symptom": "oil_leak", "description": "نشتی کنار آب‌بند"}
  }]
}
```

In `FormSubmissionService`, authenticate and check ownership, then check the operation receipt and its content. After a lost response a valid replay returns the receipt despite a stale base. Reusing an ID for different content is a conflict. Lock the parent and validate base revision, unit, current rights, schema path/type, conditions, references, item counts and media. Return a machine code, Persian message and `groupKey/itemId/fieldKey` path. Distinguish revision conflict, revocation and disconnect in the UI. Reuse a suitable authority or explicitly seed and grant a new one.

### 3. PWA, web and delivery

- Evolve wire and local models separately. Check version and capabilities in `formCatalogSync`. Use row UUID as React key in `FormFillPage` and focus errors in the affected row. In `LookupFieldInput` select cache or live search by policy. Key requests by session, unit, form/version, row and parent. Cancel stale requests and recheck late responses.
- Serialize only offline-permitted data to `formSubmissions`, local drafts and archives. Apply policy before writing blobs or answers to Dexie. `formDraftSync` creates the owner row, `attachmentSync` attaches media to that owner and `formSubmitSync` retries finalization after all prerequisites arrive. A logout or account switch during async work invalidates old-session writes. Keep restricted status markers out of answer payloads.
- In the web panel use the same service for header/row fragments and path-specific errors. Build a full editor only for the open row in large groups. Serve scripts, icons, fonts and calendars locally. Live search needs the site server. Distinguish permitted PWA drafts during a disconnect from panel actions requiring the server.
- For §53C include source, submission, row UUID and field identity in the unique observation key. A worker reads a durable queue after commit and rechecks source revision, state, access and approval. Withdraw or replace points on unapprove or row correction. Expose observation and approval times separately.

### 4. Pull request order and technical acceptance

1. **Contract and migration.** Test PostgreSQL with a legacy form, repeat publication, policy-only change, duplicate keys and a media FK to a row in another submission. Preserve meanings of old versions.
2. **Server writes and lookups.** Test web and mobile HTTP with a neighboring unit, VIEW without FILL, changed parent, retry after commit, delete during upload and concurrent review decisions. Inspect catalog, page downloads and history to verify online-only references yield zero offline pages.
3. **Clients and pilot.** Test Dexie restarts between row creation and photo upload, duplicate queue operations and archives. Exercise browser and APK with public internet blocked, then disconnect and reconnect the site server. Run M-12 and an old client. Compare request counts, HTML/bundle size, local storage, search latency and form open time on pilot data.
4. **Reporting and rollout.** Reconcile counts and Excel against source documents before and after approval, void and reopen. Enable one unit first. Check queue health, conflicts and rebuild latency before general rollout.

---

# 54. Report cost at 20 log sheets a day and 400 form filings a day — **not a problem for the reports that exist; recorded 2026-11-30**

*Re-measured on 2026-12-17 at a revised rate of **40 rounds and 80 filings a day**, five years of it
seeded: the measurement found an inbox query and a missing `created_at` index that grow with history
(both fixed, V73), and that what is left under many users at once is the 365-day entry aggregates —
[performance.md §4n](performance.md#4n-measured-five-years-at-40-rounds-and-80-filings-a-day-2026-12-17).
The arithmetic below is the earlier rate's.*

Asked as a planning rate: 20 log sheets registered a day, and about 20 field forms averaging 20 filings a day each. **Nothing here is built.** The rates are an assumption, not a count taken from the operational database. Assets per sheet were not stated. The published measurement assumes 50.

## The arithmetic

| Source | A day | A year | Ten years |
|---|---|---|---|
| Log sheets | 20 | about 7,300 | about 73,000 |
| Form filings | 20 forms × 20 | about 146,000 | about 1.5 million |

At the published target (10 sheets × 50 assets) a year is 3,650 sheets and 164,250 entries. Twenty sheets a day is twice that sheet rate. The entry rate is twice the published one only when a sheet still carries about 50 assets.

## What the current reports already do

The numbers below are the ones in [reports.md](reports.md#report-performance-at-scale) and [performance.md](performance.md). They were measured; this section does not add a new measurement.

| Report family | At the published year | How it grows at this rate |
|---|---|---|
| Anything that reads `log_sheets` (compliance, operator throughput, the dashboard census) | 0.4–0.8 ms, sequential scan, no index on `created_at` | About 7,300 rows a year. The census index stays unnecessary until the scan crosses ~100 ms, which [performance.md](performance.md) puts at about 350,000 rounds. At 20 sheets a day that is about fifty years. |
| Breach counts and the exception report | 7–12 ms on the partial index `idx_log_sheet_entries_breaches` | The index holds only WARNING and DANGER rows, so it stays small as the entry table grows. |
| Manual-versus-scanned, and last reading per asset | 64–77 ms, full scans of `log_sheet_entries` | Linear in the entries inside the window: about 0.35 s at five years and 0.7 s at ten years of the *published* load. Revisit when a page crosses about 1 s. If sheets stay near 50 assets, 20 sheets a day reaches that bar in roughly half of that decade. |
| One asset's parameter history | Indexed by `idx_log_sheet_entries_asset_id`. A selected parameter also requires that key's value in SQL, so the page count is the rounds that stored it | One asset, one date window. The table is paged. The chart (`findSubmittedReadingRowsByAssetIdAsc`) loads `form_data` for every matching row in the window. |

`ManagementReportService` and `AssetParameterReportService` do not read `form_submissions`. Form filings do not slow the eight management reports or today's asset-parameter page.

A form list is already on a btree: `idx_form_submissions_form_status (form_definition_id, status)`, plus reporter, filing unit and subject unit (the unit indexes include `updated_at DESC`), and `ux_form_history_position` for one reporter's history. Opening one form, one unit's queue, or one person's history stays an index range at 146,000 filings a year. There is no index on `submitted_at`, and nothing indexes an asset id or a parameter key inside `form_data` or `field_definitions_snapshot`.

## The query that would become expensive

A report that looks through every filing's `form_data` for «this asset, this parameter» has no index path. One year of all twenty forms is about 146,000 jsonb documents, each stored beside its frozen snapshot. That is the first report shape that gets slow, on the order of a few years of this rate, if it is run without a form filter and a date window. A GIN index over the whole document answers «does this key exist», which is the wrong predicate for a chart that must extract a number and order it by time.

The same bound already applies to the asset chart: an unbounded window loads every matching `form_data`. A required date window keeps that to one asset's own rows.

Photos are a separate cost. The file bytes live on disk ([§12](#12-s3-compatible-object-storage-for-attachments)); they are not what these SQL timings measure.

## Decision

Do not add an index, a rollup or a projection because of this rate. The bars that would change that are the ones already written down:

1. Keep every report on an indexed predicate and a date window. A report query does not load `field_definitions_snapshot`.
2. Leave `log_sheets.created_at` unindexed until the census crosses about 100 ms (about 350,000 rounds). The index to consider then is `(created_at)` or `(operational_unit_id, created_at)`, depending on whether scoped viewers dominate.
3. Leave the two full scans of `log_sheet_entries` alone until a page crosses about 1 s. The fix recorded in [reports.md](reports.md#report-performance-at-scale) is a nightly rollup, because those queries read every row in the window.
4. When a report must take a parameter of one asset from form filings, write a narrow row at the moment the filing becomes eligible: asset, parameter key, numeric value, time, form id, filing id, and the band stamped on that row. Read it with a btree on `(asset, parameter, time)`. `form_data` stays the evidence. That table is the projection already designed in [§53C](#cbm-measurements); this rate alone does not justify building it. Select the forms and require the date window even after the projection exists, and use one series for the table, the chart and the Excel file.
5. Partitioning, and a second application instance ([§19](#19-running-more-than-one-instance--kubernetes-or-any-n-node-deployment)), are a different problem. This volume does not raise them.

**What would make it urgent:** a report page over its normal date window above about a second, or a requirement to chart one asset's parameter across filings with no form selection and no date bound.

---

<a id="form-calculated-fields"></a>

# 55. A calculated field on a form — **built 2026-12-17, as §64 phases 3–5 (with constants)**

An average, and one group inside the formula, were built on 2026-12-31 ([§85](#two-step-formula)).

The [implementation plan](#calculated-field-delivery) specifies publication, arithmetic, offline preview and server stamping.

Asked as: can a form compute a value from the other answers, and is that worth having.

**Built; [§64](#read-only-calculated-plan) says what and where it differs.** The rest of this section is the reasoning from before it was built. Still true of it: there is no free-text formula box, and there must not be one. Not built from it: a formula inside a line row.

## Why a free formula is the wrong shape

A formula typed into the form builder is a program. Two clients (the panel and the tablet) and the server would each need the same parser, the same order of operations and the same rounding, and a formula saved offline would be judged again on delivery. The signature field already refused that split: the hash is computed by the server and only by the server, because two canonicalisations drift and every signature taken offline then reads as stale (roadmap §32). A calculated field has the same constraint. The tablet may display a preview. The value that is stored is written by the server.

A formula that can name «the last reading» or another asset is a second report engine inside the form. It needs history the device may not hold, and it changes when a later round arrives. That is not a field.

## The closed set

Phase 1 is display only. The formula is frozen into the form snapshot on first save, the same way the questions are. It names sibling number fields of the same header, or sibling number cells of the same line row — never another row, never another filing, never another asset. The operations are a closed list: sum, subtract, multiply, divide, min, max. Divide by zero and a missing sibling display as blank, they do not store a zero that later reads as a real measurement. The operator cannot edit the result.

Phase 2 stores the result the server computed, stamped beside the answers, so a reprint does not depend on today's formula. A retune of the formula applies to a new filing. An unchanged resend keeps the stamped result, for the same reason an unchanged parameter reading keeps the band it was judged with.

Phase 3, and only then, may bind that stamped number to a parameter key. Until it does, alarms and the asset chart cannot see it: they read a parameter of an asset, not an anonymous total. Binding it earlier would put an unreviewed formula into the alarm queue.

## What would make it urgent

An operator is adding the same two numbers by hand on every filing, and the mistake is a plant decision rather than a convenience. Until then the fields stay inputs.

---

<a id="form-alarms"></a>

# 56. Alarms on ad-hoc forms — **built (V40)**

A submitted or approved asset-parameter line is a sample of the existing alarm. The behaviour is in [alarms.md](alarms.md) §3–§4 and [forms.md](forms.md). A draft, a void and a reopen are not samples. Approve and unapprove leave the sample, because the filing stays accepted. A free group and a header with no parameter value write no row. The colour on the form stays the band.

The notes below are the design that was built. One correction against the first draft of this section: unapprove does **not** remove the sample. Void and reopen do.

## What the standard already says, and what this system already does

ISA-18.2 / IEC 62682, as [alarms.md](alarms.md) records it: an alarm is rationalised (a rule, not every breach), it is one condition rather than one reading (one live alarm per asset and parameter), and a person records a response. A form that files a vibration on the same pump is the next sample of that same condition. It is not a new kind of alarm and it does not get a second queue, a second state machine or a second webhook.

A draft is not a sample: the operator has not stood behind it. A voided or unapproved filing is not a sample either: leaving it in the run would keep an alarm that the plant has withdrawn. A text note, a photo and a free column do not name an asset and a parameter, so they cannot alarm. A line that names both, on a submitted filing, is the sample.

## The one change the existing evaluator needs

A form is often one event. A rule that waits for several log-sheet breaches before it raises would miss a form that will never have a second row. The rule must be able to raise on one sample. Void and unapprove must take that sample back out of the run, the same way a corrected log-sheet reading is recomputed rather than incremented.

Evaluation stays outside the submit transaction, as it does for a round. The state gate on a line has to see the sibling answers of that group first — that part is built, in `LineAnswerService` — because a gate that always resolves to OK would make a form alarm miss the reading it was written for.

The row that a chart or an alarm would read is the projection already designed in [§53C](#cbm-measurements): asset, parameter key, numeric value, time, form id, filing id, and the band stamped on that row. A second table for form alarms would split the one condition the standard insists on.

## What would make it urgent

A supervisor has to open each defect filing to learn that a parameter already covered by an alarm rule went out of band. Until a form line is a sample of that same rule, the colour on the filing is the only signal, and it asks nobody to respond.

---

<a id="cbm-requirements"></a>

# 57. The CBM requirements document, mapped onto this system — **criticality, rate of change and form-line alarms built (V40); maintenance needs and an asset condition built (V58–V59, 2026-12-07); the rest recorded 2026-12-01**

Reviewed from the requirements document *Condition-Based Maintenance (CBM) System — Functional Requirements for Data Collection and Equipment Condition Reporting*. Criticality, the rate-of-change limit and form-line alarms are built (V40) and described in [alarms.md](alarms.md), [forms.md](forms.md) and [schema.md](schema.md). The rest of this section is not implemented. It records which clauses are already this product, which are this product's job and still unbuilt, and which belong to a CMMS or to an analytics product.

The document's own scope is equipment condition: the register, what is monitored and how often, a failure-mode reference, collection, instruments, validation, limits, assessment, alerts, diagnosis support, reports, and a handoff of that information to a maintenance system. It excludes work-order lifecycle, maintenance scheduling, spare parts, workforce, procurement and cost. Those stay excluded here too.

This product is the offline round and the ad-hoc form, with bands, an ISA-18.2 alarm on log-sheet readings, the management reports, a read API for finished sheets, and an alarm webhook. That is the collection and alerting half of the document. It is not an equipment-health product and it is not a CMMS.

Three words for size, used the same way in every row below:

| Size | What it means here |
|---|---|
| Small | One column, or one screen, on data a page already loads. No new table and no new job. |
| Medium | One migration, one service path, tests, and the matching reference. It stays inside a module that already exists. |
| Large | A new module: its own tables, permission, panel, and a write or read path. |

Performance is judged against the measurements already written in [performance.md](performance.md) and [§54](#54-report-cost-at-20-log-sheets-a-day-and-400-form-filings-a-day--not-a-problem-for-the-reports-that-exist-recorded-2026-11-30), at the planning rate of 20 log sheets a day and about 400 form filings a day. A row below does not add a new measurement.

## What already runs, and should not be rebuilt

| Document | What this system already does |
|---|---|
| §2 Register, the hierarchy half | Location, plant system, main function, sub-function, asset. Class, tag, name, operational status, one active asset per position. [hierarchy.md](hierarchy.md), [§37](#37-position-and-equipment--what-is-installed-where-and-what-a-swap-must-carry). |
| §3 Strategy, the route half | A template is the monitoring plan: parameters, units, bands, schedule, assignment, and either a scope walk or a frozen asset list. [log-sheets.md](log-sheets.md), [§53A](#cbm-selection). |
| §5.1 Manual collection | Numbers, choices, notes, photographs and other media, on a round and on a form, including offline. |
| §5.3 Context, the part a round already keeps | Asset, parameter, value, unit, device time distinct from server receipt, source (scan, manual, web), operator. An operating state can gate a band ([§36](#36-a-threshold-that-applies-only-in-one-state-of-the-equipment--built-no-migration)). |
| §7 Validation, the part a write already enforces | Required, type, unit, entry range, state gate. The sheet freezes the definition it was walked with. A correction keeps the original and a revision. |
| §8 Limits, the part a parameter already has | Warning and danger, per asset, per operating state, frozen onto the round so a later edit does not re-judge history. |
| §9.1 Assessment, per reading | `OK` / `WARNING` / `DANGER`, stamped at write. A reading out of band is not called a confirmed failure. |
| §10 Alerts, for a round and for an asset-parameter form line | One live alarm per asset and parameter, acknowledgement, escalation, clear and close, recomputed from readings, delivered by webhook. [alarms.md](alarms.md). A submitted form line that names an asset and a class parameter is a sample of that same alarm ([§56](#form-alarms), built in V40). |
| §12.3, §12.4, §12.8, in part | Exception, compliance and data-quality reports over rounds. They count sheets and stamped breaches. They do not score equipment health. |
| §14 Security and audit | Roles and capabilities, unit scope, device enrolment, the audit log, backup. A plan is versioned by being frozen onto the sheet, not by a separate plan-revision product. |
| §15 Configuration, the part the panel already edits | Classes, parameters, units, templates, schedules, forms, bands, alarm rules. |

## In this system's job — small and medium

These extend a path that already exists. Each names the performance consequence of building it the way the current write path works, and the consequence of building it as a scan.

**Equipment criticality — built (V40).** Document §2. `asset_entries.criticality` is `CRITICAL` (حیاتی), `IMPORTANT` (مهم) or `NORMAL` (عادی), or null when unclassified. The asset form and the asset list show it, and the alarm list shows the same badge. It does not change a band and it does not raise an alarm. It is not in the round bundle and not in Excel. Reading it on a page that already loads the asset adds nothing measurable.

**Maker, model and serial.** Document §2, nameplate. Already designed in [§37](#37-position-and-equipment--what-is-installed-where-and-what-a-swap-must-carry): attributes of the equipment, recorded once, not a class per maker and not a field answered on every round. Medium, because a swap is retire-plus-new and the columns have to follow that, including Excel. The asset row grows by a few strings. At the counted plant (10,900 assets) that is master data, not the entry table. No report should join nameplate text into a breach count.

**The band beside a filled reading.** Document §8 and §12.2, the display half. [§50](#50-showing-a-parameters-band-on-a-filled-sheet--an-info-mark-beside-each-reading--built) step 1 is the panel mark. The remaining steps read the sheet's own frozen snapshot, which the page already loads. Small. No extra query and no change to how severity is stored.

**A data-quality flag, distinct from severity.** Document §7. Today a value outside its band is `WARNING` or `DANGER`, and a value with no band is `OK`. Neither of those means the sample was late, duplicated, or unfit to assess. The flag is a sibling of `max_severity`: stamped on the same write, never re-derived by opening `form_data` on a report. Medium. A list of suspect rows is a partial index of the same shape as `idx_log_sheet_entries_breaches`, and it stays small for the same reason — most rows are valid. Invalid and suspect samples stay out of condition assessment. That is a filter on the stamped flag, not a second evaluator.

**A rate-of-change limit — built (V40), one number, no time window.** Document §8. `validation.rateOfChange.maxDelta` on a number field, the same unit as the parameter, labelled «حد تغییر نسبت به قرائت قبلی». Blank means only the warning and danger bands apply. The live write looks up the previous accepted sample of that asset and parameter — one indexed row from a finished log sheet or an active form sample, strictly earlier when the reading's time is known. No previous sample does not fire. A jump is stored as `DANGER` so the existing rule sees it. An asset on custom ranges or with its own parameters can set or clear the same limit on its parameter page. The startup backfill does not apply it. The lookup is not a plant scan.

**Alarms on a form line — built (V40).** Document §10. The same queue as [§56](#form-alarms). An `ASSET_PARAMETERS` line that names a header asset and a class parameter of type number, select or multiselect is written to `form_parameter_readings` when the filing is submitted or restored, and marked inactive on void or reopen. A free group and a header-only asset write no row. Evaluation stays outside the submit transaction. One filing can raise when the rule's consecutive count is 1. The alarm detail links to the form when that filing is the newest reading.

**A condition event handed to a CMMS.** Document §13, the outbound half only. Already the shape of [§48](#48-publishing-events-for-any-system-to-take--instead-of-a-handoff-built-for-the-erp--not-built-decided-2026-11-19): one outbox, the alarm webhook as the first transport, the CMMS still the owner of the work order. Medium. Delivery stays off the operator's request, one event per receiver, the same rule as an alarm webhook. The volume is raised alarms, not readings. The request that saved the reading does not wait for the other system.

## In this system's job — a new module

These are still condition monitoring, not CMMS. Each is a module of its own. None of them should be computed by scanning `form_data` at page open.

**Failure modes and condition indicators.** Document §4 and §11. A reference catalogue linked to a class, a parameter and a method: possible mode, mechanism, what would be observed, what does not confirm a failure. Large. It is reference data, read like a lookup list, not a column on every reading and not a library shipped in every round bundle. The catalogue page is a paged list. The cost to refuse is joining that catalogue into the compliance report or the bundle. A specialist opening one asset may read the modes that asset's class names. Automated diagnosis, spectra and machine learning stay in the document's optional chapter and are not this module.

**Instrument register and calibration.** Document §6, and the instrument checks in §5.3 and §7. An instrument is master data: identity, capability, calibration due date, certificate. Large. On the write path, a reading that names an instrument pays one indexed read of that instrument. At 20 sheets a day and about 50 assets, that is one lookup per such reading, on the save that already stamps severity. Readings that name no instrument pay nothing. Certificates are files on disk ([§12](#12-s3-compatible-object-storage-for-attachments)), not columns in the report query. The compliance report does not join the instrument table.

**Built (V58–V59, 2026-12-07), narrower than sketched here.** `asset_conditions` holds one row per asset that is not plainly normal; no row means `NORMAL`. The system suggests `NORMAL`, `MONITORING`, `WARNING` or `DANGER` from the asset's live alarms and live `HIGH` maintenance needs, and recomputes it when one of those changes — a reading reaches it through its alarm, never directly. An engineer's review may set any of six states, including `CRITICAL` and `UNKNOWN`, with a note; it stands until changed or cleared and is flagged when the suggestion moves. The dashboard is `/asset-conditions` ([reports.md](reports.md) §9). V59 backfilled the assets whose alarm was already live at the upgrade. The paragraph below is the original reasoning, kept because it is why the state is stamped rather than computed at page open.

**An equipment condition state.** Document §9.3. A closed list — normal, watch, alert, alarm, critical, unknown — stamped once per asset and recomputed when a reading or an alarm for that asset changes. Large, because it is a new fact with its own history. It is not a rename of `OK` / `WARNING` / `DANGER`: those describe one sample, and this describes the equipment. The dashboard then counts one row per asset. At the counted plant that is about 11,000 rows, the same order as a unit census, and [§54](#54-report-cost-at-20-log-sheets-a-day-and-400-form-filings-a-day--not-a-problem-for-the-reports-that-exist-recorded-2026-11-30) already treats a count of that shape as cheap. Computing the state by scanning entries when the page opens is the query this section exists to prevent. The state list stays closed. An expression language for transitions is the rule language [§13](#13-a-form-builder-beside-the-log-sheet) already refused.

**Engineering review of that state.** Document §9.4. An authorised reviewer confirms, downgrades or overrides the stamped state and records the reason. Large only because it sits on the state above; the review itself is one decision row and an audit entry, the same shape as approving a status request. Performance is one asset opened by a person. An override does not rewrite the readings that produced the state.

**Trend as a product.** Document §9.2 and §12.2. One asset's parameter chart already exists and is indexed by asset, then reads that asset's `form_data` inside a date window. Baseline, rate of change across a window, and comparison with similar equipment are the part that is not built. Large, and this is the report that becomes slow if it is built on the documents instead of on a projection. [§54](#54-report-cost-at-20-log-sheets-a-day-and-400-form-filings-a-day--not-a-problem-for-the-reports-that-exist-recorded-2026-11-30) states the bound: a chart of one asset inside a window stays acceptable; a report that opens every filing's `form_data`, or an unbounded chart, does not. The precondition is the measurement row in [§53C](#cbm-measurements). After that row exists, a btree on asset, parameter and time serves the chart, the rate and a fleet filter from the same narrow table. The screens wait for the row.

**Partly built (V58).** `/asset-conditions` counts one stamped row per asset and lists the assets that are not `NORMAL`; freshness and completeness are not on it.

**Health dashboard, and the summary that lists equipment needing attention.** Document §12.1 and §12.6. Medium once the condition state is stamped and active alarms are counted, which the landing page already does with a fixed `count(*)`. Large if the page instead calls the last-reading-per-asset scan. That scan is the one [§54](#54-report-cost-at-20-log-sheets-a-day-and-400-form-filings-a-day--not-a-problem-for-the-reports-that-exist-recorded-2026-11-30) measured at 64 ms on a published year and about 0.7 s at ten years, and it is the whole entry table. A plant health page does not run it. Freshness and completeness are counts on sheets and on the stamped state, inside the same date window the other reports use.

**Condition before and after maintenance.** Document §12.7. Medium, and blocked on a completion record that arrives from outside ([§48](#48-publishing-events-for-any-system-to-take--instead-of-a-handoff-built-for-the-erp--not-built-decided-2026-11-19)). The comparison is the existing one-asset chart, twice, over two windows. That is two bounded reads, performed when a person opens one asset, not a poll of the CMMS on a timer and not a plant scan.

**Continuous intake from sensors, PLC, SCADA or a historian.** Document §5.2, which the document marks optional. Large, and outside the rate [§54](#54-report-cost-at-20-log-sheets-a-day-and-400-form-filings-a-day--not-a-problem-for-the-reports-that-exist-recorded-2026-11-30) was written for. Twenty sheets a day is not a sensor stream. A new writer, batched, with its own lag and its own failure. It does not run inside a round's transaction and it does not run on the shared scheduler thread. It does not store the stream in `form_data`. Until a measured rate exists, this stays unbuilt. Missing data after a communications gap is that writer's problem, recorded as a quality flag, not as a synthetic reading.

## Not this system

The document's own exclusions, restated so they are not designed again:

- Work orders, job planning, dispatch, spare parts, procurement, execution tracking, contractors, cost. The handoff stops at the condition event. **The maintenance need built in V58 is not a work order**: it records that a filing reported work on an asset («روانکاری», "lubrication"), with a priority, a state (`OPEN` → `IN_PROGRESS` → `DONE` or `CANCELLED`) and a note on closing. It has no planning, no assignee, no parts and no cost. If a CMMS arrives, a need is what [§48](#48-publishing-events-for-any-system-to-take--instead-of-a-handoff-built-for-the-erp--not-built-decided-2026-11-19) would publish to it, and the CMMS owns the work order from there. It is also kept apart from the condition: closing a need never declares the asset healthy.
- Remaining useful life, prognostics, FFT and waveforms, oil analytics, thermographic image analysis, machine-learning anomaly detection, automated diagnosis, fleet models, digital twins. Document §16. They need validated models this product does not have, and they are not a report on the readings it stores.
- A free formula on a form. [§55](#55-a-calculated-field-on-a-form--built-2026-12-17-as-64-phases-35-with-constants) already limits a calculated field to a closed list, written by the server. That is not a CBM calculation over history.

## The document's minimum list, in this product's order

The document's sixteen-point first release is not one project. The order that keeps the measured reports where they are:

1. Leave the register, the route, manual collection, the frozen band and the log-sheet alarm as they are.
2. Add criticality, nameplate and the remaining band display. None of these touch the entry scan.
3. Stamp quality and, where a parameter asks for it, rate of change, at the write that already stamps severity.
4. Let a form line that names an asset and a parameter become a sample of the existing alarm, by writing the narrow row rather than by scanning filings.
5. Publish that alarm as an event a CMMS can subscribe to. Do not create the work order.
6. Only then add the catalogues (failure modes, instruments) and the stamped equipment state. Reports of health, trend and deterioration read those stamped rows.
7. Sensor intake and anything in the optional chapter wait for a measured rate and a validated model.

## What would make the next row urgent

A supervisor can already see a breached reading and an alarm on a round. The next row becomes urgent when a decision is blocked on something that signal does not carry: equipment criticality on the same screen as the alarm, a CMMS that will take an event and will not take a spreadsheet, or a health page that is being answered by opening `form_data`. Until one of those is true, building the large modules does not change the round an operator walks.

---

# 58. Field authoring and attachment storage implementation plans

A is built (V56, 2026-12-07; see its own note) and B is built and closed (V54). C, D, E and F are still proposed. The field examples start with ad-hoc forms, including their line columns where supported. Deliver each remaining feature independently. Allocate the next unused Flyway version at implementation time.

<a id="global-asset-picker"></a>

## A. Plant-wide online search for an asset field

**Built (V56, 2026-12-07), with one deviation.** The checkbox writes `validation.onlineAssetSearchScope = ALL_ACTIVE` on an asset field or an asset-valued line column; search, server-side resolution of a scan or an offline-typed code, and the stamp on every write then cover every active asset, while the offline directory and an empty-term listing keep the field's coverage. The query is the bounded branch design of step 3 ([schema.md](schema.md), *Plant-wide asset search (V56)*; [forms.md](forms.md)). **Step 4's signed reference was not built.** On a ticked field the author has decided that any active asset is a valid answer, so the server accepts one by id whether the filer found it in a search or not, online or at sync. What the signed reference would add is proof that the filer saw the asset in an online search; that is not an access boundary here, because filing rights are still checked and the field's own setting is the permission. Revisit if a ticked field is ever meant to accept another unit's asset only when chosen from a search. Step 6's measurement is in part done and in part deferred ([performance.md](performance.md) §4j).

**Operator contract.** Add a checkbox to an asset field or asset-valued line column. Default it off. With it on, a filer can search active equipment across all units while connected to the site server. For example, an operator filing in unit A can name a pump in unit B without receiving unit B's rounds. When disconnected, the existing capture policy applies. A field that permits offline picking retains its configured hierarchy/template directory. An online-only field retains its connectivity requirement. A previously selected asset remains visible when connectivity drops.

1. **Publish the field policy.** Extend the builder, normalization in `FieldCaptureSupport` and frozen field/line definitions with an optional `validation.onlineAssetSearchScope` enum. Absence means existing coverage; the checkbox writes `ALL_ACTIVE`. Keep `assetCoverage`, `capture` and `assetIncludeDefinitions` independent. Restrict publication of the broader scope to an authorized definition editor under the site's role policy. Record the change in the definition audit. Other field types reject this setting.
2. **Resolve the field before the query.** Extend the current mobile `GET /api/forms/{id}/fields/{key}/assets` and both panel picker paths through the same application service. Today the mobile endpoint resolves a live field and branches between search and directory on a nonblank term. New filings use an authorized published version and filing unit. Existing drafts use their authorized submission and frozen version. Resolve the optional line column with `LineGroups.searchTarget`. The client sends the term and field context. The server derives breadth. Keep the empty-term/directory branch scoped even on flagged fields. Keep direct asset detail, NFC administration, inbox and exports under their existing access rules.
3. **Bound PostgreSQL work at 200,000 assets.** Add a dedicated projection query over active assets for the existing picker display columns. Use exact indexed code/tag lookup first (including authorized scans); support indexed prefix search on normalized code/tag and name. If substring matching is needed, add a measured trigram index on the exact normalized expression used for names. Define Persian/Arabic character normalization consistently at write, query and index time. Escape wildcard input. Prefer separate bounded index paths, deduplicate IDs, rank exact then prefix then name, and tie-break by asset ID. Fetch at most 20 hits plus one lookahead; avoid a total count, deep offset, entity graph or per-hit parameter lookup. A broad prefix must have a bounded plan as well. Ship indexes with an upgrade procedure that accounts for build time and write locks. [PostgreSQL trigram index support](https://www.postgresql.org/docs/16/pgtrgm.html)
4. **Preserve a legitimate selection across disconnect.** For an out-of-scope hit, the online selection call can issue a signed reference bound to user, form version, filing unit, field/column, asset and installation. Store it with pending work until acknowledgement. Check it in `AssetAnswerService` and the line parameter resolver only for that published policy. Current filing rights and asset eligibility still apply. Save canonical ID and server-resolved display data. An unchanged historical selection renders from its frozen answer. If eligibility or permission changed, return a recoverable conflict and keep the draft. Key rotation must accommodate the supported offline window. This allows queued delivery without making a bare, guessed cross-unit ID an online selection. Only expose parameters needed by a configured dependent line, after the same field-specific check.
5. **Panel and PWA.** Extend `AssetFieldInput` and the panel picker with a minimum two-character search, roughly 300 ms debounce, cancellation and stale-response suppression on field, user or server changes. Keep exact scan input available. Distinguish no hits, disconnected and restricted offline results. Keep full search results in memory; persist only the chosen answer and its delivery evidence. The bulk directory and its existing retention rules remain scoped.
6. **Acceptance.** Compare checked/unchecked, online/offline and hierarchy/templates/both, including a user with filing rights but no equipment in their ordinary coverage. Test an inactive asset, forged selection, another user's draft, a changed parent, dependent parameter lookup, and a pending selection reopened offline. Seed at least 200,000 active/mixed-status assets with realistic Persian names, common prefixes and repeated labels. Capture `EXPLAIN (ANALYZE, BUFFERS)`, query counts, response bytes and p95 under concurrent searches. Proposed pilot gate: p95 below 250 ms at 20 concurrent pickers on representative site hardware, no count query and no unbounded scan for supported terms. Record hardware, cold/warm results and any revised target. This is a target to validate.

<a id="field-hints"></a>

## B. Optional help text on each field — **built, closed (V54)**

**Closed.** An editor can write an optional plain-text hint, at most 500 Unicode code points, on a class parameter, a round question, a form field and a line-group column. The panel and the tablet show it beside the control. A change is frozen into the next published version only. Do not reopen this as a validation key, as the unit line, or as an answer. Instruction blocks in §58 C are a different feature and stay unbuilt.

The behaviour is in [forms.md](forms.md) «Help text», [log-sheets.md](log-sheets.md) (the round freeze), [schema.md](schema.md) (`help_text`) and the PWA's [docs/sync.md](../../offline-first-pwa/docs/sync.md). The decisions that would otherwise be re-argued:

- `helpText` is trimmed. Blank is stored as NULL and omitted from JSON (`@JsonInclude(NON_NULL)`), so a snapshot with no hint still matches one written before V54. Internal newlines and Persian are kept. Over 500 code points is refused, in Persian «راهنمای فیلد بلندتر از ۵۰۰ نویسه است.» HTML is shown as text.
- The three owners have a nullable `help_text` column. A line-group column keeps the same text in `validation.columns[].helpText` and omits the key when blank. It is not inside the validation object that `FieldValidationSupport.build` rebuilds. The PWA's `helperText` stays the unit string.
- The existing edit authority is enough. There is no new permission. On `/asset-entries/{id}/parameters` every row has a hint box, including under `RANGES_ONLY`, so changing a sentence does not detach the asset. A posted sentence equal to the class is not stored. Blank on a class parameter stores an explicit null. Blank on a parameter this asset added omits the key. A missing key still means inherit. The frozen per-asset snapshot carries `helpText` only when it differs.
- The builder is one multiline input, a code-point counter and a preview. The fill surfaces share one hint element (`aria-describedby`), with a distinct id on each repeated line cell (`line-help-{rowId}-{key}`). On the tablet, text fields use `DynamicFormField`; a line group, lookup, asset, location, date, signature and attachment use the same `FieldHelp` wrapper, because those controls do not go through `DynamicFormField`.
- A nonempty hint is part of the published snapshot. Editing it publishes a new form schema version for the next filing. An open draft, a raised round and a historical view keep the hint they were issued. The hint is absent from `form_data`, completeness, alarm samples, answer exports and the integration API.
- Field-definition Excel export appends the column. There is no field-definition Excel import, so there is no preserve-on-update import path. A form-field update that does not post `helpText` keeps the stored hint; the editor posts it, and a blank textarea clears it.

Checked on the panel and the tablet: Persian multiline text, a blank clear, a 501-character refusal that leaves the stored hint, HTML shown literally, a line-cell hint with its own id, an open draft keeping its hint, and a new filing taking the edited hint. The hint and the validation message stay separate elements.

<a id="form-instructions"></a>

## C. Ordered read-only instructions on an ad-hoc form

*Built for forms in V62 (2026-12-09), and for a class, an asset's own parameters, a template and a custom sheet in V63. See [§64](#read-only-calculated-plan).*

The shipped shape is the layout item below: `instruction_blocks`, `form_schema_versions.layout`,
the filing's `layout_snapshot`, plain text of at most 2000 characters, at most 20 active blocks,
and `X-Client-Features: layout-v1` on a new filing. The panel editor uses a numeric order rather
than drag-and-drop. See [forms.md](forms.md).

1. **Use a layout item.** Keep `FormDefinition.description` for the overall form description. Add ordered instruction blocks with stable IDs, plain-text body and display order. A block can precede the first question or sit between two questions. Example: place a safety instruction before the pressure reading. A block has no answer key, required flag, selectable value or input control. Start with form-level layout; each repeated line continues to use its field hints.
2. **Store and publish.** Add an owner-scoped block table (ID, form FK, body, sort order, retirement and version/timestamps). Save drag/reorder operations for blocks and fields atomically using the expected builder version. Publish an ordered `layout` array with typed field references and instruction items alongside the existing answer-field list. Include both in immutable schema identity. Extend the schema publisher and filing snapshot/revision read path so a historical filing resolves the exact original order and text even after a block is edited or retired. Missing layout falls back to existing field display order. Preserve existing legacy field-list matching for versions that actually predate layout; an ambiguous legacy payload needs reconciliation.
3. **Render and validate.** Web, PWA, detail and print walk the same frozen ordering. Only field references enter input registration, required/progress counts, signatures' answer payloads, reports, attachments and form exports of answers. Reject unknown answer keys using the existing schema validation. Bound body length and block count at publication (initial proposal: 2,000 characters and 20 blocks). Escape text and preserve line breaks. Render blocks offline from the pinned schema.
4. **Rollout and acceptance.** Publish backend support and renderers first. For mandatory-to-see instructions, gate starting a new filing on a client that supports layout; a legacy tablet silently omitting a safety instruction is unacceptable. Keep permitted pending work from earlier versions deliverable. Test add/move/retire, consecutive blocks, a form with optional questions, obsolete clients, offline reopen and old reprints. Confirm adding a block never creates an empty answer or changes completion totals.

<a id="calculated-field-delivery"></a>

## D. Calculated fields under the closed formula model in §55

*Superseded in one point by [§64](#read-only-calculated-plan) D3 (2026-12-08): the server's result is stored inside `form_data` as a typed `calculated` value, following the signature's precedent, not in a separate derived-results snapshot as step 4 proposes. §64 also extends the plan to rounds. Built 2026-12-17, except on a line row.*

1. **Authoring and schema.** Provide a read-only numeric result with a stable output key, label, unit, scale and a versioned formula object. Example: outlet pressure minus inlet pressure in bar. The builder chooses a closed operation (`sum`, `subtract`, `multiply`, `divide`, `min`, `max`) and numeric siblings from the same header or same repeated row. Validate arity, operand identity, compatible units for addition/comparison, result scale and explicit units for products/ratios. For v1 accept only directly entered numeric operands, which prevents cycles and ambiguous evaluation order. Reject removed operands on publication; retain their references in earlier snapshots. No expression language, scripts, live catalogue lookups or references across rows/filings.
2. **Define arithmetic before building the UI.** Publish decimal-string test vectors shared by Java and TypeScript. Proposed v1: bound input precision, compute using decimal arithmetic, specify an intermediate precision and HALF_UP rounding, then round once to the configured output scale. Define division at the specified intermediate precision. Normalize localized digits in the input layer; exchange canonical decimals. Missing operands, zero divisor and overflow yield an unavailable result with a reason; true zero is a value. Include negative values, ties, high precision, and unit changes in tests.
3. **Phase 1, offline preview.** Resolve the formula from the frozen version. The panel and PWA display the same read-only preview as inputs change and recover it after reopening a draft. Display the reason when unavailable. The server rejects a client-supplied result as editable input or strips it before validation under an explicitly versioned contract. A computed result never satisfies a missing required operand.
4. **Phase 2, accepted result.** The server computes after canonical input validation and before signing/finalizing the accepted answer set, in the same transaction. Stamp value or reason, output key, row ID when present, and formula/schema version in a distinct derived-results snapshot. Draft previews can be recomputed. Detail, revisions, print and exports of a final use its stored snapshot. Replaying a submit returns the original receipt and result. Reopen retains the previous stamp in the revision; a revised final computes from its pinned definition. Test an offline final, a forged output, concurrent edits, signature consistency and a formula changed after finalization. Older finals without stamps display the original published information available to them.
5. **Phase 3, explicit measurement binding.** Only a separately configured and reviewed binding may create an asset parameter sample. Reuse the accepted-reading lifecycle, original observation time and idempotency rules for alarms, void, restore and reopen. Keep this release independent from preview and printable calculated values.

<a id="attachment-store-delivery"></a>

## E. Local and S3-compatible storage for attachments

**Current seam and key decision.** `AttachmentService` already owns upload authorization, MIME checks, size limits, metadata and post-commit deletion for form and round media. `AttachmentStorageService` implements local writes, resources, existence checks and file walks. Downloads currently use a Spring filesystem resource with range support. The database has a unique relative `storage_key`, byte length and nullable SHA-256. Keep each existing key byte-for-byte, e.g. `2026/08/06/<uuid>.jpg`. Join it to an installation-specific S3 prefix at the adapter. Always read the recorded key; rebuilding it from today's date, a filename or a form ID can point to another object. This plan covers attachment bytes, including signatures. Template guides and Excel import files have separate roots and stay in the backup inventory.

1. **Configuration and boundary.** Use the §12 selector in `application.properties`: `app.attachments.store=filesystem|dual|s3`, default `filesystem`; keep `app.attachments.storage-dir`. Bind validated S3 endpoint, region, bucket, prefix, path-style mode, connection/read/request timeouts and bounded connection pool. Source credentials from an installation secret or supported credential provider; keep secrets out of properties in Git and diagnostic logs. Use a private bucket over TLS and the plant CA for an on-premises endpoint. Package dependencies for an installation without public internet. Local mode must start without S3 credentials or network access.
2. **I/O contract and failure handling.** Extract a small store interface for write-by-key, bounded metadata lookup, full or ranged stream, idempotent deletion and paged listing. Keep root paths and empty-directory pruning inside the filesystem adapter. Keep content validation outside the adapters. Route every form/sheet upload, download, delete and sweep through this interface. Propagate access failures, timeouts and outages distinctly from a confirmed missing object. Preserve authorization before HEAD/GET, MIME/disposition, length, 200/206/416 semantics and stream closure on disconnect. Keep current upload caps, limit concurrent buffers and verify peak heap with maximum-size videos. Clients continue using the same API.
3. **Consistent writes.** Generate one key per operation. Serialize competing uploads for the same attachment identity or use conditional creation with digest verification on conflict. Identical authorized retries succeed; a different payload under the same ID cannot overwrite accepted bytes. Test the actual provider's conditional write behavior. Preserve existing ID-conflict semantics and store the accepted digest and size in PostgreSQL. There is no shared DB/S3 transaction. If bytes were stored and the row rolls back, retain an orphan for grace-period reconciliation. Never remove an object on rollback if another accepted request might reference it. After row deletion commits, durably retry provider deletion, including both copies during migration. [S3 conditional writes](https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes.html)
4. **Migration with resumable verification.** Inventory rows and files first: valid key, size, hash, missing files, duplicate/mismatching bytes and rows with null digest. Record exceptions. Back up the DB and source files together. Enter `dual` with local reads and both copies required for acknowledging new writes; use bounded retries and expose partial-copy failures. Backfill existing rows in bounded keyset pages using their stored key. Keep a durable migration journal of key, expected digest/size, status, attempts and last error, with a resumable cursor. Recheck row identity before marking a copy verified to handle concurrent deletes. For a null digest, hash the trusted source, compare the streamed destination and record how the baseline was established. An S3 ETag alone cannot verify the stored SHA-256. Use supported full-object checksums or hash a streamed GET. [S3 object integrity checks](https://docs.aws.amazon.com/AmazonS3/latest/userguide/checking-object-integrity-upload.html)
5. **Cutover and rollback.** Reconcile database rows to objects again after backfill, including writes/deletes during the copy. Require zero unexplained missing or mismatching live objects, an empty repair backlog and a successful paired restore drill. Switch the dual-mode read preference to S3 while continuing both writes during an agreed rollback window. Reverting the read preference then restores local service. Once S3-only writes start, rollback requires reverse copy and verification of new writes before local reads resume. Keep source deletion a separate operator action after the window. Keep sweep in report-only mode during migration; later list only the owned prefix, with pagination, grace period, DB recheck and bounded deletes. Never sweep a whole shared bucket.
6. **Acceptance and operations.** Run the same suite against filesystem and a private S3-compatible test service. Cover full and ranged video, duplicate upload after a lost reply, same-ID/different-bytes race, DB rollback, TLS/credential failures, object-store outage, power loss during backfill, interrupted delete, mismatch quarantine, rollback and old attachment URLs. Track upload/read latency, open streams, integrity failures and oldest unrepaired copy. Verify a tablet can retain an offline photo and deliver it after both the site server and store recover. Update `docs/backup.md`, deployment properties and operator procedures when implementation ships.

<a id="online-backup-followup"></a>

## F. Future design task — backup while the application container stays running

For the current local-file Docker deployment, [backup cases 3 and 4](backup.md#case-docker-native) describe live tar capture with a coordinated quiet interval and restore-time verification. Validate the procedure at the site with a paired restore. A future plan still needs native zero-downtime capture, version-aware S3 retention, snapshot-based alternatives for high deletion rates, recovery-time targets and the new catalogue media owner in §51.

**Delivery order.** Hints shipped as V54 and that section is closed. Ship the shared versioned layout contract before instruction blocks; ship validated operands and arithmetic fixtures before calculated previews or persisted stamps. Pilot plant-wide search on one authorized form against the 200,000-asset dataset. The storage adapter, verified migration and later online-backup design are separate infrastructure releases.

---

<a id="mobile-fleet-register"></a>

# 59. Mobile fleet register, unit custody and enrolment history (proposed)

**Increment 1 and the manual link are built (V53).** `/tablets` registers the physical item, its specifications, its unit and custodian, and a timeline of those changes. While device enrolment is on, an authorised person can bind the item to one approved `/devices` row, and that row shows the inventory tag. Linking does not approve, revoke or wipe. Since V80 the register's lifecycle also decides whether a linked tablet is watched on «تبلت‌های بی‌خبر»: anything but «در خدمت» raises no notice. **Not built:** automatic version reporting, a second installation on the same item, importing enrolment history from before the link, and the filters and printable tag named below. The tables and rules underneath are the proposal; the shipped shape is [schema.md](schema.md) «mobile_inventory_items».

**Operator outcome.** A supervisor opens tablet T-014 and sees its inventory tag, model, responsible operational unit, optional fleet group, lifecycle state, installed app/build and when that version was last confirmed. Its timeline shows that the tablet moved from Utilities to Packaging, received an app update, and was enrolled again after reinstall. The existing mobile devices screen links to that same timeline. Registering a spare before its first login and linking a tablet that already appears in the enrolment screen are both supported.

### 1. Identity and ownership

The current [device entity](../src/main/java/com/hnp/backendofflinefirst/entity/Device.java) stores a public-key fingerprint, request/approval/revocation data, last contact and wipe timestamps. [DeviceEnrollmentService](../src/main/java/com/hnp/backendofflinefirst/service/DeviceEnrollmentService.java) handles installation credentials; the [existing panel](../src/main/java/com/hnp/backendofflinefirst/web/DeviceWebController.java) lives at `/devices`. An API session describes an operator login and may have no device ID. A physical tablet can outlast all three: a login, a browser profile and an app installation.

- Give the physical item a stable server inventory ID and a unique, normalized, human-readable tag. Search and scan this tag at handover. Keep inventory tags retired with the item and exclude them from reuse. A label, serial entered by hand, IP address, user-agent string or last operator is insufficient to identify returning hardware automatically.
- Treat the responsible unit as custody. Optionally add an administrator-managed fleet group such as “night-shift pool” for filtering across or within units. The signed-in operator keeps their own form and round permissions. Moving the tablet updates custody only. Inventory registration and enrolment approval are separate actions with separate authorities.
- Distinguish the version the administrator expects, a manually verified installed version and the last build reported by an authenticated installation. Show source and time beside each. If a replacement installation has never reported, display “unknown” for that installation and keep the previous version in history.

### 2. Schema and transaction boundaries

| Proposed table | Data and invariants |
| --- | --- |
| `mobile_inventory_items` | Physical ID, normalized tag (unique), display name, phone/tablet class, manufacturer, model, optional serial, bounded technical notes, optional group, current unit, lifecycle (spare, in service, repair, retired), optional expected build, created/updated times and optimistic version. Bound lengths and restrict serial visibility. Reuse operational unit IDs. |
| `mobile_inventory_enrolments` | Physical ID, existing `devices.id`, installation channel (APK or browser PWA), linked/unlinked times, actor and reason. Each enrolment belongs to at most one physical item at a time. Use partial uniqueness for active bindings per item/channel; require an explicit replacement to bind a second installation in the same channel. History retains ended intervals. |
| `mobile_inventory_events` | Append-only transitions keyed by physical ID, with typed event, server time, optional actor, enrolment ID, source, before/after values and a unique operation identifier. Store unit IDs and their display names at the time of transfer. Keep compact allowlisted values and omit tokens, public keys, approval codes, raw request bodies and wipe signatures. |
| `mobile_installation_versions` | One latest observation per bound enrolment with channel, release version, build ID, optional native version code, optional OS version, server receipt time and last accepted report sequence. A changed build creates a timeline event; an identical heartbeat only refreshes last confirmation at a bounded interval. |

Create the tables and explicit grants in a new Flyway migration. Index tag lookup, current unit/group/status filters, active enrolment lookup and timeline pagination by `(inventory_id, occurred_at DESC, id DESC)`. An inventory service owns edits, transfers and bindings. Lock the row for replacement or transfer, check expected version, update current state and append the event in one transaction. Retry of the same operation returns its first result. A conflicting concurrent transfer returns the current record for review. Keep an unassigned spare valid and reject assignment to an unavailable unit under the same rules as the existing unit picker.

### 3. Linking the existing mobile devices screen

1. **Inventory first.** Create the physical item before delivery and assign its tag and unit. When its pending request appears on `/devices`, an authorized custodian searches/scans the tag and confirms the item, unit and installation channel. Show whether that item already has a current installation. Write the binding and event together. Approval still goes through the existing code and possession-proof flow.
2. **Enrolment first.** A pending or approved row with no physical match shows “Unlinked”. Offer “Link existing item” or “Create inventory item and link” in one transaction. Display the link and timeline from both screens. Repeated pending requests for the same key reuse the existing enrolment and binding. An untrusted request can never claim an inventory tag, approve itself or change the unit.
3. **Reinstall, repair or replacement.** A new key requires confirmation by an authorized custodian. Reusing the same physical tablet closes the old binding and opens the new one. Replacing the hardware creates a separate tag and optional cross-reference. Prompt for an explicit decision about the old credential if still approved; preserve the existing revocation authority and offline behavior. A transfer, unlink or retirement must never silently issue a wipe.
4. **Past and future enrolments.** Import identifiable events from existing `requestedAt`, `approvedAt`, `revokedAt` and wipe timestamps with stable source IDs. Show them on the linked item's timeline with their original times and a “before inventory link” indicator. Preserve actor and reason where recorded. Leave unrecorded unit, version and earlier request cycles unknown. For new requests, approvals, rejections, revocations and wipe transitions, persist events transactionally under the enrolment ID even while unlinked (allow the physical ID to be null for these source events). Resolve attribution through the verified binding and its time interval. A corrected link gets a dated correction, preserving the original administrative action. Re-running the import must add zero duplicates.

### 4. Installed version reporting and disconnected operation

- Inject a release version and immutable web build ID into the PWA bundle at build time. Report the build actually executing in the browser, including an older service-worker-cached build after a rollout. For Capacitor Android also report the installed native package version name/code; track the web and native builds separately. Keep inventory facts such as serial and RAM manually editable when the platform does not reliably supply them. Store source and observation date for manual specifications.
- Add a small proposed `POST /api/devices/self/version` or an equivalent bound payload on an existing authenticated contact. Resolve the enrolment exclusively from the validated session's `device_id`. Bound and validate the metadata; this report cannot set unit, lifecycle, tag, or expected version. Seed the new mobile authority for the intended roles if a new endpoint authority is introduced. Where enrolment is disabled or the session has no bound device, retain manual inventory and show automated version as unavailable.
- Send after authenticated startup, build change and reconnection, with one bounded periodic confirmation. Keep only the latest pending observation with a monotonic sequence per installation. Reject stale or duplicate sequence updates atomically. A deliberate downgrade with a newer observation sequence is valid. An offline tablet retains the last confirmed version with its timestamp until contact resumes. A report failure must never block login, form capture or delivery.

### 5. Panel, access and rollout

Add a paginated inventory view with search by tag/name and filters for unit, group, lifecycle, build, unlinked enrolments and stale observations. Offer remote unit selection, a printable tag, and a detail page with specifications, custody, installations and a paginated timeline. Show the tag, responsible unit and last confirmed build on `/devices` when the viewer may see them. Pull the list projection in bounded queries. Keep manual edits, observed version changes and security actions visually distinguishable.

Reuse existing permission and unit-scope services. Define separate read, edit/transfer and link authorities in `PermissionCodes` and Flyway, with explicit role grants. Enforce scope in the service for lists, direct IDs, links and exports if added. A transfer requires authority over both source and destination or a plant-wide custodian. Unit-scoped viewers see only permitted custody intervals; a source unit can retain its own handover record without acquiring visibility into later use. Keep security-sensitive enrolment/wipe details behind the existing security authorities.

Ship in three increments: (1) inventory, manual specifications, custody and audited transfers; (2) linking, backfill, and bidirectional history on the existing device screen; (3) optional automatic reporting, build filters and stale-version indicators. Older tablets remain usable throughout. On release update schema, security, operator and PWA deployment references with the actual metadata sources and authority grants.

### 6. Acceptance cases

- Register a spare with enrolment disabled. Assign it to a unit, link it after enrolment is enabled, and confirm there is one physical record. Creating from an existing approved enrolment must also show its known earlier milestones.
- Transfer an item between two units while two administrators edit it. Verify one winning transfer, an accurate timeline, and no change to user grants, sessions, pending work or wipe state. Verify both cross-unit list filters and direct detail authorization.
- Reinstall after an offline shift, replace the key, then receive a delayed version report from the old installation. The replacement's version remains unchanged; the former binding, build and enrolment outcomes remain visible to the authorized custodian.
- Run an old cached PWA after a newer deployment, then activate the update, disconnect, reopen and reconnect. Verify the panel moves from old to new only on authenticated confirmation. Duplicate reports, downgrades, manual corrections and missing Android metadata must all remain distinguishable.
- Retry link/import after a rollback and after a lost response. Verify unique active bindings, no duplicate timeline entries, correct ordering for equal timestamps, and unchanged legacy login/approval/revoke/wipe behavior.


# 60. Verify an issued form by number — **built (V74, 2026-12-19), with a form's approval policy; six decisions changed against the proposal**

**Built.** A form may require approval (`NONE` / `OPTIONAL` / `REQUIRED`, frozen onto each filing
at submit), and a `REQUIRED` form may be looked up by number on the tablet: the filing's id or a
number the filer types, an optional validity window, the readers it accepts (typed, QR, barcode,
NFC), a whitelist of what is shown, «واحدهای استعلام‌کننده», and «ثبت استفاده» recorded at server
time under the filing's lock. The behaviour is in [forms.md](forms.md#approval-policy-v74), the
access rules in [security.md](security.md) «Approval and number lookup on forms (V74)», the tables
in [schema.md](schema.md), the panel and tablet in the README. `FormVerificationIntegrationTest`
walks the permit scenario end to end.

**What was decided differently from the proposal above (kept so it is not re-argued):**

1. **No separate issuance table.** The proposal minted the number into an `issuances` table at
   approval. The number is on the filing itself (`verification_number`/`_key`), because the
   operator's question — «may this work start» — is answered by the filing's own status, which the
   approval workflow already moves atomically. A second table would be a second state to keep in
   step with void, unapprove and reopen, which is exactly where the proposal's own race list lived.
2. **The number is chosen by the form, not minted at approval.** «شناسه» (the filing id) needs
   nothing; a typed number is what a plant with a paper permit book needs. Both are known at
   submit, so the printed number exists before approval and a pending permit can be found and
   answered «در انتظار تأیید». Unique per form for ever, voided included.
3. **One window from two of the form's own datetime fields**, stamped at submit, judged on the
   server clock at lookup. No scheduler: nothing goes stale because a job did not run.
4. **No work context in the request.** The proposal sent the unit, work and asset to be matched.
   The operator compares what is shown to the work in front of them; the server answers only for
   the number. Matching a context needs a context vocabulary every permit type shares, which does
   not exist yet (below).
5. **Revoke is void.** «ابطال مجوز» voids an approved filing directly under `REQUIRED`; there is
   no `SUSPENDED` state. Unvoid returns it to pending, never to approved.
6. **Amendment is reopen.** A correction goes through the existing reopen → resubmit → approve,
   keeping the number; there is no «new linked revision with a new number».

**Not built, each for a stated reason:**

- **An opaque QR token beside the number.** Today a QR carries the number itself, so a photo of a
  permit is enough to look it up — but only someone in scope sees anything, and seeing grants
  nothing. A random token becomes worth it if permits leave the plant on paper.
- **Matching a work context** (asset, area, task type) and refusing a permit used elsewhere. Needs
  a field mapping per form and a shared vocabulary; build it with the second permit type.
- **Several numbering series per site** (e.g. one book per contractor): one series per form today.
- **Recording a use offline.** Deliberately refused: «may this start now» is a question only the
  server can answer. If a plant needs a log of uses while the network is down, it is a form of its
  own, filed offline, not this.
- **A report of lookups and uses** across forms: the data is in `form_verification_checks` and
  `form_verification_uses`; the panel shows them per filing only.
- **The rate limit across instances**: in-JVM, so per instance under §19.

## Stages after a lookup — **built (V75, 2026-12-19)**

*Asked on 2026-12-19: after the lookup the operator may need to fill fields — «شروع کار» with the
time, a later scan «پایان کار» with its own — and perhaps a photograph; online only.* Built as the
form's **stages**, each with up to eight fields of a closed set of types, `once`, `requires` (an
earlier stage), and `closes`, which ends the permit with the verdict `CLOSED`. The behaviour is in
[forms.md](forms.md#recording-a-use--a-stage-with-its-own-fields-v75), the tables in
[schema.md](schema.md) (V75), access in [security.md](security.md), the traps in AGENTS.md
#310–#311. Decided, and not to be re-argued:

1. **The values are the use's, never the filing's.** A stage does not write into the approved
   filing's `form_data`: the approver approved those answers, and a later edit of them by whoever
   scans the permit would make «approved» mean nothing. A stage's answers live on the use with a
   frozen copy of its fields.
2. **A closed set of field types**, not the form's own field editor: a stage at the work is a few
   facts a person enters standing up. **Widened 2026-12-20** (asked: «پرسنل انجام‌دهنده» from a
   reference list, a signature, a video, perhaps an asset) with reference lists (one or many), an
   asset, a signature, a video and a sound recording, in the form's own value shapes and resolved
   by the server; still a closed set — line groups, calculated fields, location and a free choice
   with «use this code» stay on the form. Two differences from a form are deliberate: a choice not
   active now is **refused** (a stage is online with the person on the screen), and a signature has
   **no hash** (a use is never edited, so the row itself binds it to its person and time).
3. **Photographs go up before the use, owned by the lookup**, and a use claims them; nothing is
   queued on the device, because a stage is online by definition.
4. **A closing stage ends the permit**, judged before the window, so closing at 10:00 never reads
   as «expired» at 14:00.

**Not built, each for a stated reason:**

- ~~**A signature at a stage**~~ — built 2026-12-20, without §32's hash (decision 2 above).
- **Uses in the integration API and the Excel export**: the uses and their values are in
  `form_verification_uses`; `query.md` §13 reads them. Publish them when an integrator asks, as
  `/integration/v1/form-submissions/{id}/uses` with the key's form grant.
- **An alarm from a stage's value** («LEL above 10 % is a danger»): since 2026-12-31 the value is judged and
  marked, and may hold a later stage back; it raises no alarm. Phase 2 below.
- **A stage that reopens or extends the permit** (a renewal at shift change): a new window is an
  approval decision; today it is a new permit.
- **A per-stage list of who may record it** (only HSE may record «تست گاز»): every stage has the
  lookup's scope. Add a role list per stage when a plant asks.

**Built with it on 2026-12-20 (V76):** «محل ثبت» — a permit is filed in the panel by default and the
server refuses a new tablet filing of a panel-only form, never a draft it already holds — and «تأیید
ثبت‌کننده», which turns V74's four eyes into a setting allowed by default (asked: «سرپرستی که ایجاد
میکنه هم بتونه تایید کنه»). A lookup form allowed on tablets is online-only there: started and
finally submitted only while the server answers. [forms.md](forms.md#where-a-form-is-filed-and-who-approves-it-v76).

### A rule on a stage's value — **phase 1 built 2026-12-31, phase 2 (an alarm) not**

*Phase 1 is in [forms.md](forms.md#stage-limits). `blockedAfterDanger` names one earlier stage, not a list: two measuring stages for one held stage is a case nobody has.*

*Asked on 2026-12-19: what a rule on a stage's value would be.* The scenario: «تست گاز مجدد» records
LEL %. Today 2.5 and 25 are stored alike; nothing says that 25 means the atmosphere is dangerous and
the work must stop. A rule lets the administrator say, on the stage field, what counts as out of
bounds, and decides what the system does then. Three reactions are possible:

| Reaction | What happens | Verdict |
|---|---|---|
| **Refuse the use** | «LEL بالای حد مجاز است؛ کار نباید ادامه یابد» and nothing is written | **Only for an impossible value** (a negative LEL, above 100): a typing error. For a dangerous but real reading it is wrong — the one measurement that must be kept is then nowhere, and the operator learns to type a smaller number. This is §40's `entryRange`, refused on every write path, never read by severity. |
| **Record and mark** | The use is stored with the reading's severity (`OK` / `WARNING` / `DANGER`) beside the value; red on the tablet's answer, the panel's filing page and `query.md` §13 | **Phase 1.** The same warning/danger bands a log-sheet parameter or a form field already has, judged by the server. |
| **Record and raise an alarm** | As above, and an alarm opens in the existing ISA-18.2 queue: the supervisor sees it, the webhook fires, a maintenance need can be raised from it | **Phase 2.** Alarms are keyed by (asset, parameter); a stage field names neither, so it must be bound to one first. |

**Phase 1 — bounds and bands on a stage number field (no migration).**

1. `VerificationStage.StageField` gains an optional `entryRange` (refused) and `warning` / `danger`
   bands (judged), stored inside the profile's `stages` jsonb, built by `VerificationStage.build`
   from the stage editor's rows, through the same validation the form field editor uses
   (`FieldValidationSupport` — never a second copy of the band rules).
2. `VerificationStage.normalise` refuses a value outside `entryRange` with the field's label, as
   it refuses a non-number today.
3. `recordUse` judges the bands with the server's existing severity code and stores the result per
   field beside the value (`stage_values` stays `{key: value}`; a sibling
   `stage_severity` `{key: OK|WARNING|DANGER}` inside the same jsonb column or the use — decide
   when building, preferring no new column). The frozen `stage_fields` copy carries the bands
   too, so a band changed later never re-judges an old use (the same rule as a round's frozen
   schema, AGENTS.md on snapshots).
4. Tablet: the use list and the answer show a danger value in red with «خارج از حد مجاز»; the
   bands are shown under the field while typing, as a hint only — the server judges.
5. Panel: the filing page's «مقادیر» column marks it; `query.md` §13 reads it.
6. **Optional, decided per stage:** «پس از مقدار خطرناک، مرحلهٔ … پیشنهاد نشود تا ثبت سالم بعدی»
   — a `blockedAfterDanger` list on a stage, judged under the filing lock like `requires`, so
   «ادامهٔ کار» is held back until a clean gas test. The verdict stays `VALID`: the permit is not
   revoked by a reading, a supervisor does that.

Tests: a value outside `entryRange` refused and nothing written; a danger value recorded and
marked; a band edited after the use leaves the old use's severity; `blockedAfterDanger` holds a
stage back and a clean reading releases it; two tablets at once. Docs: forms.md, schema.md (the
profile's shape), query.md §13, the PWA's README.

**Phase 2 — an alarm from a stage value.** Bind a stage field to a parameter of an asset named on
the filing (an asset field of the form, or a fixed asset on the stage), then feed a recorded use as
an alarm sample the way a submitted form line is one (V40, §56): the same rule precedence, the
evaluation outside the use's transaction, `alarm_events` naming the use. Only worth it when a plant
wants gas readings in the alarm queue and its reports; until then phase 1's mark is enough.

## The proposal as written on its own date, for reference

**First use case.** An HSE manager files a work permit against a site, unit, task, applicant and optionally equipment. A designated approver issues it. A field operator enters its printed number or scans its QR and sees whether it is currently valid for that work. The existence of a draft, submitted form or historical approval alone cannot authorize work. The site's permit owner defines the approval and operational conditions before rollout.

| Type of inquiry | Answer the verifier needs | Proposed policy |
|---|---|---|
| Work permit or temporary access permit | Issued, in force, in scope, within its time window and still current at the point of use | Live check against the site server. On timeout, show **unable to verify**. |
| Inspection or calibration certificate | Equipment identity, approved revision, next expiry and replacement or withdrawal | Live for operational clearance. An explicitly permitted cached copy may show historical evidence with its verification time. |
| Maintenance request receipt | Number received, filing time and current processing status | Use a receipt-only profile. A receipt never displays the permit authorization verdict. |

**Data model and ownership.** Add an opt-in verification profile per form definition with versioned field mappings for subject, site/unit, equipment, validity window and a minimal display whitelist. Pin the profile and source submission revision at issuance. Add an issuance table with an immutable display number, normalized lookup key, submission and revision FK, issuer/approval reference, validity interval, status, timestamps, optimistic version and optional superseding issuance. Enforce a unique indexed key within the chosen site and numbering series. Mint the number on the server in the approval transaction using a sequence and unique constraint. An idempotent replay returns the original number. Preserve old numbers for history and import existing permits only through an explicit reconciliation with their issuer.

**Lifecycle.** Extend the owning form service so approve/issue, suspend, revoke, void and reopen update eligibility and append an audit event atomically. Reopening invalidates the issued revision immediately. An amendment issues a new linked revision after approval. Preserve the old number's withdrawn or superseded verdict. At lookup evaluate server time with inclusive start and exclusive end, current status and the requested unit/work/asset context. Never depend on a scheduler having run to notice expiry. Keep generic forms on their existing lifecycle.

**API, permissions and privacy.** Proposed authenticated `POST /api/form-verifications` accepts a bounded exact number or QR reference plus the work context. Normalize Persian/Arabic digits and documented separators identically at issue and lookup. Reject ambiguous input. Use the unique index and enforce site/unit and verifier permissions in the service, including on administrative detail routes. Add separate Flyway-seeded authorities for issue, revoke and verify. Verify-only users receive a minimal DTO with verdict, matched scope, validity window, revision and server check time. An unknown or unauthorized number returns the same neutral result. Rate-limit verification and audit actor, permitted reference, time and result without raw QR tokens or form contents in request logs. Return `Cache-Control: no-store`. An opaque random QR reference may supplement a human-readable number. Possession alone grants no access.

**Point-of-use behavior.** The manager sees the printable number only after server acknowledgement. The operator compares task, equipment, unit and validity to the work in front of them. Disconnection, stale screen or verification failure clears any previous positive result and allows a retry. If starting work is also recorded in the application, revalidate under lock and record the issuance version and time in the same transaction as that action. A lookup displayed minutes ago cannot close a revoke/start race. The site server can operate entirely inside the plant network.

**Delivery and tests.** First agree policy, numbering, who may approve and what a verifier may see. Then ship schema and service, panel issuance/revocation, mobile exact lookup and audit reporting. Pilot one permit type before enabling certificate or receipt profiles. Exercise draft and unapproved submissions, future and boundary-time expiry, unit/equipment mismatch, unauthorized and unknown numbers, duplicate approvals, old QR after reissue, simultaneous revoke/start, network loss after a positive lookup, account switching and retry after a lost reply. Verify unchanged offline drafts and indexed exact-number plans on representative history.

---

<a id="documents-readonly-storage"></a>

# 61. Reference documents (PDF) on a template, a form and an asset; read-only fields; S3 storage — **the recommended path; A (reference documents, phase 1) and C (S3 for attachments) built, B built since as [§64](#read-only-calculated-plan)**

*Asked on 2026-12-08: attach PDF files to a log-sheet template, a form or an asset so an operator
can read them when the network is up; read-only fields (descriptions, calculated values); and
S3 storage instead of local disk, chosen in `application.properties`.* This section picks a path
through three plans that already exist (§12 and §58 E for storage, §51 for the asset catalogue,
§55 and §58 C–D for fields) and the groundwork table `log_sheet_template_guides`, which has had
no endpoint or page since it was created ([schema.md](schema.md)).

## A. Reference documents — one module with several owners — **phase 1 built (V60, 2026-12-08)**

**What was built.** `reference_documents` + `reference_document_links` (V60, which folds in and
drops `log_sheet_template_guides`), `ReferenceDocumentService` (every read names the owner it comes
through and is checked against that owner; managing needs `POST:/reference-documents` and the right
to edit the owner), the management page `/reference-documents?ownerType&ownerId` reached from the
templates, forms, assets and classes lists, the lists on the panel's fill and filing pages, the
bundle's and the form catalogue's `referenceDocuments`, and a pdf.js 6.5.438 viewer bundled with
both the panel (`static/vendor/pdfjs/`) and the PWA (the npm package; its data files copied into
the build). Behaviour: [log-sheets.md](log-sheets.md), [forms.md](forms.md); access:
[security.md §4](security.md#4-adding-an-endpoint-mandatory); tables: [schema.md](schema.md).

**Where it departs from the plan below, and why:**

- **The read routes name their owner in the path** (`/api/log-sheets/{id}/documents/{documentId}`,
  `/api/forms/{id}/documents/{documentId}`) instead of `GET /api/reference-documents/{id}/content
  ?owner=…`. The owner is then checked by the same rule as the bundle or the form, with the
  bundle's or the form's own authority — no new API permission.
- **A round's documents follow the round's visibility**, as its bundle and asset history do, not
  «open and fillable»: a supervisor reviewing a submitted round sees the same procedure.
- **The class is the one frozen on the round's entry**, the class the round's form was built from.
- **No Tika detection**: the project has no Tika, and the attachment path does not use it either.
  The check is the `%PDF-` signature in the first 1,024 bytes; the bytes are never parsed on the
  server, and the response is `sandbox`ed and `nosniff`.
- **Storage stays on local disk** under `app.reference-documents.storage-dir`, defaulting to the old
  template-guides directory so the backup already covers it; it does not move to S3 with
  attachments (§C below).
- **The panel's viewer runs without WebAssembly**: the panel policy has no `'wasm-unsafe-eval'`,
  and pdf.js falls back to its JavaScript decoders for JBIG2, JPEG 2000 and colour profiles.

**Left:** phase 2 (an offline copy on the tablet, below), and a document on an asset's own
parameter page — the asset list's «اسناد مرجع» button is the way in today.

**The decision: one document library with an owner link, not a table per owner.** A procedure
PDF can belong to a template («how to walk this round»), a form («how to fill a permit»), an
asset or a whole asset class («the pump's manual», which 300 identical pumps share). Three
tables would be three upload pages, three permission rules and three sweepers.

| Table | What it holds |
|---|---|
| `reference_documents` | One published file: `id`, `title`, `description`, `file_name`, `mime_type` (`application/pdf` only in phase 1), `size_bytes`, `sha256`, `storage_key`, `revision`, `active`, `uploaded_by_user_id`, `uploaded_at`. A replacement is a new row that supersedes the old one, so a link never points at bytes that changed under it. |
| `reference_document_links` | `document_id`, `owner_type` (`TEMPLATE`, `FORM`, `ASSET`, `ASSET_CLASS`), `owner_id`, `sort_order`. A unique key on the four. |

`log_sheet_template_guides` is folded into it by the migration that creates these tables (it has
no rows on any installation that has not written them by hand; check before migrating).

**Who may read a document is who may read its owner.** A template's documents follow the round
being walked (the same check as the asset history endpoint: the round is open and the caller may
fill it); a form's documents follow `GET`/fill on the form; an asset's and its class's follow the
asset's visibility. No document has an access rule of its own, so none can be wider than the thing
it explains. Editing is one new authority, `POST:/reference-documents`, granted with master-data
editing (security.md §4 must list it).

**Online viewing, as asked — and the one technical fact that decides the viewer.** Chrome on
Android does not render a PDF inside the page; it downloads it. The tablet therefore needs a
viewer **bundled with the app** (pdf.js and its worker in the PWA build, with scripting, forms and
external links disabled), not the browser's. The panel can use the same bundled viewer, so both
behave alike and nothing is fetched from the internet.

- **Endpoint:** `GET /api/reference-documents/{id}/content?owner=…` — streamed, `Range` supported
  (a 40 MB manual must open on page 1 before it finishes), `Content-Type: application/pdf`,
  `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox`, `Cache-Control: private,
  no-store` in phase 1.
- **The bundle carries a list, never the bytes:** per round, the template's documents; per asset,
  its own and its class's — `id`, `title`, `size`, `revision`. A few hundred bytes, so the list is
  there offline and the tablet can say what exists.
- **Offline, the button says so instead of failing:** «این سند فقط با اتصال به سرور باز می‌شود»
  (CLAUDE.md: a server-only action shows its connectivity requirement). Opening a document never
  touches the operator's unsaved answers.
- **Phase 2, only if asked:** «ذخیره برای استفاده آفلاین» per document — a byte budget per device,
  a Dexie store keyed by document id and revision, digest verification before use, and removal on
  sign-out (the §31 lease pattern). Not in phase 1: a 40 MB PDF in every bundle would make every
  sync slow for a document most rounds never open.

**Uploads:** size limit as a setting (default 50 MB, the existing multipart limit), PDF signature
check (`%PDF-` and Tika detection, as attachments do), SHA-256 recorded, one storage root of their
own (`app.reference-documents.storage-dir`) so backups and the sweep treat them apart from
evidence. Never rendered on the server: no thumbnail, no text extraction, nothing that parses an
uploaded PDF in the application's process.

**Where it shows:** the round header («مستندات قالب»), the asset card («مستندات تجهیز»), the form
filling page and the panel's template, form and asset pages. §51's catalogue text and pictures
remain the place for a short note; a PDF is this module.

**Cost:** about 4–6 days — migration and module with upload and the panel (2), the bundle lists
and the streamed endpoint with its access rule (1), the bundled viewer and the three entry points
in the PWA (1–2), documentation and an offline test of the operator flow (1).

## B. Read-only fields — three different things under one name

| What the plant means | The right shape | Where it is designed |
|---|---|---|
| **A description or instruction between questions** («پیش از قرائت فشار، شیر را ببندید») | A **layout item** with no answer key, not a field type: it is never stored in `form_data`, never required, never counted in completion and never exported as a column | §58 C — publish an ordered `layout` beside the fields and freeze it into the filing's snapshot, so an old filing reprints with the text it was filled under |
| **A value computed from other answers** (outlet − inlet pressure) | A **closed formula** — sum, subtract, multiply, divide, min, max over sibling numeric fields of the same header or the same line row — previewed on both clients and **computed and stamped by the server only** | §55 and §58 D. Never a free formula box: two clients and a server would each need the same parser and rounding |
| **A reference value shown beside a reading** (the motor's rated current from its nameplate) | Not a field at all: an asset attribute shown read-only on the asset card and beside the reading, as the band already is (§50) | Needs asset attributes (§37, §51); until then the field hint (V54) carries a fixed text |

**The first two rows are built, for rounds as well as forms: [§64](#read-only-calculated-plan).** A formula inside a line row and the third row are not.

The order matters: the layout item first (the safety instruction is the common request and needs
no arithmetic), then the calculated field's preview, then its stamp. A tablet build that does not
know a layout item must not be able to start a new filing of a form that has one — a missed safety
instruction is worse than a refused start (§58 C, rollout).

## C. S3-compatible storage, chosen in `application.properties` — **built for attachments (2026-12-08)**

**What was built.** One interface, `storage.BlobStore` (`put`, `open` returning a lazy resource
whose `skip` becomes a ranged GET, `exists`, a batched `existing`, `delete`, `forEach` over its own
prefix, `reachable`), with `FilesystemBlobStore` (today's code moved, keys unchanged) and
`S3BlobStore` (AWS SDK v2, Apache HTTP client, endpoint override and path-style, so SeaweedFS,
MinIO or Ceph on the plant network works; the SDK is in the JAR). `AttachmentStorageService`
keeps its content rules and delegates the bytes. The operator procedure is
[deployment.md «Attachments in an S3 bucket»](deployment.md#attachments-in-an-s3-bucket).

**Where it departs from the plan below, and why:**

- **Attachments only.** Import files are transient and template guides have no upload yet; each
  moves when it has a reason to (reference documents, §61 A, stayed on local disk when built).
  *Superseded 2026-12-12:* §63 moved both through the same store.
- **No `dual` mode.** Switching an installation is a copy of the directory into the bucket with
  the keys unchanged, a check that «رکورد بدون فایل» is 0 in «تنظیمات» (computed against the
  bucket), then the setting. Rollback is the same copy back. A dual writer is the remaining
  answer for a zero-downtime switch of a large store, and stays §58 E's plan.
- **No conditional writes.** Every upload builds a fresh UUID key, so two writers never name one
  object; the database row is still the only thing a reader trusts.
- **An S3 failure is never «missing».** `exists` answers false only for a 404; a timeout or a
  refused key is an error, so the sweep stops rather than reporting every file gone.

Tested against SeaweedFS 4.48 in the suite (the whole attachment API suite runs twice, once per
store) and by hand against file-management's `/s3`, which cannot hold WebP photos until its upload
catalogue gains six types ([deployment.md](deployment.md#attachments-in-an-s3-bucket)).

*The plan as written, kept for the parts not built:*

§12 and §58 E already hold the decision and the migration; this is the configuration they lead to.
One interface, `BlobStore` (`put`, `open` with an optional byte range, `exists`, `delete`, a
paginated `list` under a prefix), with a filesystem implementation (today's code, unchanged keys)
and an S3 one (AWS SDK v2 with an endpoint override, so MinIO or Ceph on the plant network works —
the plant has no public internet, and the SDK is bundled in the JAR like every other dependency).
**Every owner of bytes uses it**: attachments, reference documents, template guides and import
files, each under its own prefix.

```properties
# filesystem (default) | s3 — built; `dual` was not (see above)
app.storage.type=${APP_STORAGE_TYPE:filesystem}
app.storage.s3.endpoint=${APP_STORAGE_S3_ENDPOINT:}           # https://minio.plant.local:9000
app.storage.s3.region=${APP_STORAGE_S3_REGION:us-east-1}
app.storage.s3.bucket=${APP_STORAGE_S3_BUCKET:}
app.storage.s3.prefix=${APP_STORAGE_S3_PREFIX:logsheet/}      # one installation per prefix
app.storage.s3.path-style=${APP_STORAGE_S3_PATH_STYLE:true}   # MinIO and most on-premises stores
app.storage.s3.access-key=${APP_STORAGE_S3_ACCESS_KEY:}       # from the service's environment,
app.storage.s3.secret-key=${APP_STORAGE_S3_SECRET_KEY:}       # never committed
app.storage.s3.connect-timeout=${APP_STORAGE_S3_CONNECT_TIMEOUT:5s}
app.storage.s3.read-timeout=${APP_STORAGE_S3_READ_TIMEOUT:30s}
app.storage.s3.max-connections=${APP_STORAGE_S3_MAX_CONNECTIONS:32}
```

Four rules that §58 E explains and that the first implementation must not skip: `filesystem`
starts with no S3 setting and no network; switching an installation that already has files goes
through `dual` with a verified backfill (size **and** the recorded `sha256`), never by flipping
straight to `s3`; the sweep lists only its own prefix, page by page, and never a shared bucket;
and backup.md changes in the same release, because a database backup without its objects is
not a backup.

**Is it worth it now?** Only for one of: more than one application instance (§19 — local disk is
the obstacle there), a disk the server cannot grow, or an object store the plant already runs and
backs up. A single server with a growing disk is served as well by the filesystem, with one fewer
system to keep alive at 3 a.m.

## What would make each urgent

- **Documents:** operators carry printed procedures to the round, or call the control room to ask
  a setting a manual answers.
- **Layout items:** a safety instruction is being put in a field's hint, where it is easy to miss.
- **S3:** a second instance, or a disk alarm on the server's data volume.

---

<a id="sync-review-priority"></a>

# 62. The next priority — one review of sync, offline work and data loss, for log sheets **and forms** — **decided 2026-12-08, started 2026-12-12 (second pass 2026-12-17: inventory, a test per invariant and every known data-loss finding closed; the live matrix on the APK and a real tablet open)**

**Decided by the owner on 2026-12-08: this review comes before any other item in this file**,
§63–§65 included. It is a review with fixes, not a feature. Nothing else is to be started until its
data-loss findings are closed. Its output goes into the PWA's `docs/issue.md` as `S-xx`
entries, in the same shape as P-xx and F-xx.

## Why now, and why as one piece

Every protection the system has against losing an operator's work was built and reviewed **one
issue at a time**:

- the purge and delivery rules (P-01 … P-15; backend V24, V25);
- wipe on revoke and the offline-session lock (V28);
- frozen form versions (V34);
- delivery receipts (V44);
- the accepted-history projection and attachment quarantine (V47);
- the form path's own review (F-01 … F-12, 2026-11-24 to 2026-12-06).

Each was tested against its own scenario. Nobody has yet walked the whole path end to end, with
every fix present at once, under failure. The form path is the younger of the two (V29–V34) and is
**to be reviewed as completely as the log-sheet path**, not as an afterthought to it.

The live test of 2026-12-08 already found one cross-cutting fact no single-issue test could see.
`serverReachable` is **sticky** on an idle tablet. Once a request fails, nothing probes the server
again until some other request succeeds. Every server-only action that disables itself on that
flag stays disabled after the site server returns. That covers «سوابق بیشتر», plant-wide asset
search and the form list's online actions. Reference documents were changed not to depend on it
(PWA `AGENTS.md`, *The bundled PDF viewer*). **Fixed on 2026-12-12 (S-01):** while the network is
up and the flag is false, `useServerReachabilityRecovery` asks `/api/health` at 15 s, 30 s, then
every minute, and turns the flag back on when the server answers; see *Progress* below.

## Scope — both paths, every stage

| Stage | Log sheets | Forms |
|---|---|---|
| Capture | entry save (`applyOperatorEntrySave`, `locallyEditedAt`), round questions, media capture and the id list (`fieldReferenceFor`), signatures | header and line answers, asset and lookup fields, media, signatures, the pinned schema version (F-02) |
| Local storage | Dexie transactions (`updateLogSheetFrom`), the work-version counter, recovery rows (P-12), storage persistence (P-09) | form mutation atomicity (2026-11-24), parent caches, recovery rows |
| Queue and push | the submit batch in twenties (P-04), progress, attachment upload and re-mint (P-06) | the draft lane, the final lane, media order, re-mint (F-05) |
| Server acceptance | idempotency (`clientActionId`, V44 receipts), `wouldBlankUnseenAnswer`, late and expired work (V25), void submissions and their media (V14, V15), the clock guard (B-17) | draft upsert, final submit, the version pin, filing unit (F-04, F-09, F-12), concurrency and receipts (F-07, F-08) |
| Acknowledgement and cleanup | markers cleared, `isUndeliveredRound` (P-05), retention (V24) | delivered retention, failed-final safety (F-11), cancellation on the wire (P-15) |
| Ownership changes | reassign, takeover, the user archive and restore, reopen | reopen with revisions, another operator's draft, history merge (F-06) |
| Session and device | sign-out on a shared tablet, wipe on revoke, the offline-session lock, session end at token expiry (V55), an app update with work pending (P-14) | the same, plus the lookup lease and the asset directory |

## The invariants the review checks

Each invariant becomes at least one regression test. A test that already exists is cited, not
rewritten.

1. **The only copy is never deleted before the server has confirmed it holds it.** This covers
   readings, round answers, form answers, and every attachment they name.
2. **An acknowledged write survives** a reopen, a reassign and return, a reload, an app update and a
   sign-out with sign-in.
3. **A retry never duplicates and never overwrites newer work.** This holds on either side and
   after a lost response.
4. **A refusal is visible and correctable.** A deterministic refusal never loops silently. A
   transient failure never becomes `failed`.
5. **No merge from the server takes an unsynced local edit away.** That means entries, round
   answers, form drafts and signature baselines alike.
6. **Every server-only action states its connectivity requirement and recovers when the server
   returns.** The sticky flag above violates the second half today.

## Method

1. **Inventory first.** One table listing every place a piece of operator work exists: the Dexie
   store, the server table, the file store. For each, say who may delete it and under what
   condition. A deletion with no server-confirmed condition is a finding by itself.
2. **Fault-injection matrix**, run on both paths:
   - the server down in the middle of a batch;
   - the response lost after the server committed;
   - the same delivery twice;
   - the tab killed between two IndexedDB writes;
   - storage quota exceeded;
   - device clock skew in both directions;
   - the same user on two tablets;
   - a reassign while the operator is offline;
   - sign-out with work pending;
   - an app update with work pending;
   - revoke and wipe with work pending;
   - the round or form changed on the panel while a draft is open.
3. **Live, as `CLAUDE.md` requires.** Disconnect the site server, reopen stored work, reconnect, and
   verify delivery. Do this in the browser delivery **and** the APK, on a real Android tablet, for a
   round and for a form with lines, media and a signature.
4. **Findings** go to `docs/issue.md` as `S-xx`, each with severity, reproduction, fix and its
   regression test. Data-loss findings are fixed first. Everything else is ordered by what an
   operator would feel.

## Done means

- The inventory table is published in the PWA's `docs/sync.md`.
- Every invariant has a named test.
- The matrix has been run and its results recorded, with date, build and device.
- Every data-loss finding is closed.
- `docs/issue.md` says which findings remain open and why.

**Estimate:** 4–6 days for the review and the matrix. Fixes depend on what it finds.

## Progress — 2026-12-12, the first pass

By reading the code of both repositories, with the fixes below run through the suites, and — the
same day — the **live disconnect test in the browser** (below). The fault-injection matrix is **not
run live yet**; it is mapped to the tests below. Findings are in the PWA's `docs/issue.md` under *Sync review (backend roadmap §62)*.

**Inventory, the device half — done.** The PWA's `docs/sync.md` has always said *when* each store
empties (*How long a round stays on this device*); it now also lists *every code path that deletes
operator work* and the condition that guards it (*Who may delete operator work*). Every deletion
in a work store is behind a server-confirmed condition or the operator's own action, with one
exception, found and removed (S-02), and one deliberate deletion by age: keystrokes of a filing
never saved even once go after 30 days (PWA issue P-12). The server half — which tables and files the backend itself
deletes, and when — is still to be written.

**Fixed:**

| Id | Invariant | What | Fix | Test |
|---|---|---|---|---|
| S-01 | 6 | `serverReachable` stayed false on an idle tablet after the server returned: buttons disabled, new rounds unpulled until the operator pressed refresh | `useServerReachabilityRecovery` (PWA), mounted in `AppLayout`; writes only the false → true edge | `useServerReachabilityRecovery.test.ts` |
| S-02 | 1 | `deleteLogSheet` / `removeLogSheet`, `deleteFormSubmission` and `deleteAttachmentsForLogSheet` deleted a round, a filing or a round's files with no check at all; nothing called them yet | removed, so the next screen cannot pick them up | — (the absence; `cleanupRetention.test.ts` and `retentionRoundTrip.test.ts` cover the one path that may delete a round) |
| S-03 | security, performance | a free-text answer was checked for presence only: one key of `form_data` could hold tens of megabytes or an object | `FormDataValidationSupport.MAX_FREE_TEXT_LENGTH` (8,000 characters, one scalar) on every write path; the panel and the tablet stop typing at it | `FormDataValidationSupportTest` (four tests), `ErrorTranslatorTest` |
| S-04 | 4 | found live: a valid signature read «پاسخ‌ها پس از امضا تغییر کرده‌اند» on a final filing waiting to be sent, and a real change after signing was never flagged — the signature's `useWatch` was switched off unless a field filtered a lookup by its parent, so the fingerprint covered the values the form opened with | the watch depends on `readOnly` alone (PWA `DynamicClassForm.tsx`; rounds use the same component) | `signatureVerdict.test.ts`, `signatureWatch.test.ts` |
| S-05 | 6 | found live: after an offline final submit the form page said «این فرم ارسال شده…» while the filing was only on the device | `formReadOnlyNotice` words it from `syncStatus` — «در انتظار ارسال» until the server holds it | `formReadOnlyNotice.test.ts` |

**Checked and left as they are:** the purge rules (`isEligibleForLocalPurge`,
`isEligibleForFormLocalPurge`, each re-checked inside its transaction); the database reset on a
schema rollback (refuses while anything is unsent); attachment deletion (only the operator's own
delete, a delivered owner, or a server 404); form-draft deletion (only after the server answers
`OK` or `NOT_FOUND` to the discard); the batch, line-row and JSON-body ceilings; unknown keys
stripped on rounds and filings.

**Live disconnect test, 2026-12-12 — browser only.** The production PWA build behind a local proxy
whose `/api` could be switched to answer 502 (nginx in front of a stopped backend) while the device
kept its network; backend on a test database. A round filled offline survived a reload, its final
submit waited as «تکمیل شده — در انتظار ارسال», and with the server back the S-01 probe restored the
flag and the batch was delivered in **14 s**, `SUBMITTED` with the values typed. A filing with a line
group, a photo and a signature survived a reload, was delivered in **4 s** in order (draft, files,
final), and raised the need its answers named. It found S-04 and S-05; S-04's fix has its tests but
has not been re-run live.

**Fault matrix, 2026-12-12 — mapped to the tests that pin each answer.** «Live» means the browser run
above; nothing here has been run on the APK or a real tablet yet.

| Fault | What must happen | Pinned by | Result |
|---|---|---|---|
| Server down or link lost in the middle of a batch | what an earlier request delivered stays delivered; the rest stays `pending`, never `failed`; a gateway with no backend is transient | PWA `submitBatchFailures.test.ts`, `submitChunks.test.ts`, `offlineBehaviour.test.ts` | pass; live (502 proxy) |
| The server committed but the answer was lost | the resend is answered `DUPLICATE` (or `SUPERSEDED`, kept once) and stored once | `LateWorkKeptIntegrationTest` (`aReplayOfADeliveredRoundIsStillDuplicate`, `aReplayOfASupersededRoundIsAnsweredSupersededAndKeptOnce`); PWA `attachmentIdTaken.test.ts` for a file | pass (tests) |
| The same delivery twice at once | one winner, the other told so | `LogSheetOwnershipSubmitRaceIntegrationTest`, `FormSubmissionIntegrationTest.simultaneousEditsOfTheSameDisplayedVersionHaveExactlyOneWinner` | pass (tests) |
| Tab or app killed mid-entry | every saved answer is on the device when it reopens | PWA `logSheetWriteRace.test.ts`, `editorRecovery.test.ts` | pass; live (reload, round and filing) |
| Storage full | no capture that cannot be stored; a write that fails keeps the form open | photo/audio/video refused below the threshold (`storageQuota.test.ts`, `AttachmentFieldInput`); persistent storage requested at start | pass since 2026-12-17 (S-09, `storageError.test.ts`); before that a failed IndexedDB write showed the browser's own message |
| Tablet clock wrong | the server's measured clock decides deadlines; a completion in the server's future is stored as the receipt time with the claim kept (B-17); a clock set back cannot stretch the offline lock | `LateWorkKeptIntegrationTest` (two tests), PWA `serverClock.test.ts`, `serverClockDecisions.test.ts`, the offline-lock tests | pass (tests) |
| Two tablets on one round | the later submit is a void that keeps its readings, answers (V14) and photos (V15) for review | `LogSheetOwnershipSubmitRaceIntegrationTest.aSubmitVoidedBecauseSomebodyElseCompletedTheRoundKeepsItsAnswers`, `LogSheetExpiryFinalizeIntegrationTest.aSheetTakenOverBySomebodyElseIsNotCompletedByTheOldAssignee` | pass (tests) |
| Round reassigned while the tablet was offline | late progress goes to the new holder; the old holder's draft is archived on the tablet, never overwritten | `LateWorkKeptIntegrationTest.lateProgressStillOpenRoundAfterReassignmentGoesToTheNewHolderNotTheOld`, PWA `reassignRoundTrip.test.ts`, `liveReassignRoundTrip.test.ts` | pass (tests) |
| Sign-out, or another operator signs in, with unsent work | nothing is deleted; each operator's work is sent only under their own session | `useAuth.signOut` deletes nothing; sync and upload filter by owner (PWA `docs/sync.md`, *Attachment upload*); `attachmentHandover.test.ts` | pass by design; since 2026-12-17 a manual sign-out says how much is unsent (S-10, `SignOutDialog.test.ts`); work of an operator who never signs in again is roadmap §42 |
| App update with unsent work | a database from a newer build is reset only when nothing is unsent | PWA `dbVersionGuard.test.ts` | pass (tests) |
| Device revoked and wiped | the one deliberate deletion: ordered on a page showing the tablet's last undelivered count, confirmed with the device's key | `DeviceWipeIntegrationTest`, PWA wipe tests | pass (tests); by design |
| Definition changed while a draft is open | the round answers from its frozen copy; a filing keeps the schema version its first draft froze | `LogSheetCustomQuestionsIntegrationTest.aFrozenRoundKeepsAnsweringFromItsOwnCopyEvenIfTheRowIsSwitchedOff`, `FormSubmissionIntegrationTest.firstDraftFreezesSchemaAndLaterDefinitionEditDoesNotChangeIt` | pass (tests) |

**Still open before §62 is done:** the server half of the inventory; a named test per invariant
(2–5 are covered by tests that exist but are not yet cited one by one); injecting the matrix's
faults live rather than reading them from tests; the two low gaps the matrix found (quota wording,
an unsent count at sign-out); the live test on the APK and a real tablet, and a live re-run of
S-04. *(Updated in the second pass below.)*

## Progress — 2026-12-17, the second pass

**Inventory, the server half — done.** The PWA's `docs/sync.md` now has *What the server deletes*:
every table and file store the backend itself deletes from, and the condition. Log sheets are
never deleted; a round's file is deleted by its owner's request (allowed on a submitted round and on
a file an answer names, by design and pinned by `everyOtherStatusStillAllowsDeletion` and
`aReferenceLeftDanglingByADeleteDoesNotWedgeTheField`), reclaimed after 7 days when nothing names
it, and swept from the store after 24 h when no row names it; a filing's file and the filing itself
only while it is a draft, by its author, against the version shown; users are `RESTRICT` everywhere.
It found one deletion with no guard, **S-12** below.

**Fixed:**

| Id | Invariant | What | Fix | Test |
|---|---|---|---|---|
| S-08 | 5 | a delivered round read «بازگشایی شده — قابل ادامه» in History until the page was reopened: an inbox pull read before the delivery and merged `IN_PROGRESS` back after it | a delivery-order sequence: every reader marks before it asks, every delivery records itself, a merge skips a round delivered after its mark (PWA `services/sync/deliveryOrder.ts`) | `deliveryOrder.test.ts` (4; two fail without it) |
| S-09 | 4 | a full device showed the browser's English `QuotaExceededError` | `errorMessageFa` words it in Persian and says not to clear the app's data | `storageError.test.ts` (5) |
| S-10 | 6 | a manual sign-out did not say what was unsent | «خروج با کارهای ارسال‌نشده» with the counts; signing out deletes nothing | `SignOutDialog.test.ts` (3) |
| S-11 | — | a form's final submit, which the operator cannot undo, had no confirmation | «ارسال نهایی فرم» after the form passes its checks; the submit checks again | the form page's existing tests; live 2026-12-17 (cancel leaves the draft, confirm queues it) |
| S-12 | 1 | deleting an asset cascaded to its form readings, alarms, condition events and maintenance needs | `AssetFieldRecords.existFor` joins `MasterDataDeleteService`'s guard; the panel says to deactivate instead | `MasterDataDeleteIntegrationTest.anAssetWithARecordFromFieldDataIsNotDeletedWithIt`, `MasterDataDeleteServiceTest.anAssetWithFormReadingsOrAlarmsIsKept` |
| S-13 | 3 | a state a receiver reported through the integration API could be overwritten by the delivery recording its answer to the POST; a request could be resent for a closed need | the request row is locked by every writer, request before need (AGENTS.md #301); a resend is refused once the need is closed | `OutboundActionIntegrationTest.aClosedNeedSendsNothingOnAResend` |
| S-14 | 5 | a line-group cell holding `</script>` ended the panel's JSON block, so the group showed empty and could be saved back empty | `FieldValidationViewHelper.writeJson` escapes `<`, `>`, `&` (AGENTS.md #300) | `FieldValidationViewHelperJsonTest`; live 2026-12-17 |
| S-15 | 6 | found live: an offline round submit's message said «ارسال شد» | worded as waiting on the device, as S-05 did for forms | live 2026-12-17 |
| S-16 | — | found live: four screens formatted times in the device's zone, the rest in `Asia/Tehran`, so one submit showed two times on a tablet with no zone set | all in `Asia/Tehran` | live 2026-12-17 (browser in another zone) |

**Not a finding:** the device-check page's «the browser did not keep the storage» warning, on every
Android tablet. Android's WebView never grants `navigator.storage.persist()`, and the app's data is in
its private storage; the APK now shows it as information. A browser tab keeps the warning (PWA
issue P-09).

**A named test per invariant:**

| Invariant | Tests |
|---|---|
| 1. The only copy is never deleted first | PWA `cleanupRetention.test.ts`, `retentionRoundTrip.test.ts`, `dbVersionGuard.test.ts` («refuses — and deletes nothing — when an unsynced log sheet is present»), `formDraftDiscard.test.ts`; backend `MasterDataDeleteIntegrationTest.anAssetWithARecordFromFieldDataIsNotDeletedWithIt` |
| 2. An acknowledged write survives | PWA `restoreRoundTrip.test.ts` («survives the next bundle from the server»), `reopenedLogSheet.test.ts`, `approvedLogSheet.test.ts`, `deliveryOrder.test.ts` |
| 3. A retry never duplicates or overwrites newer work | backend `LateWorkKeptIntegrationTest.aReplayOfADeliveredRoundIsStillDuplicate`, `FormSubmissionIntegrationTest.simultaneousEditsOfTheSameDisplayedVersionHaveExactlyOneWinner`, `LogSheetOwnershipSubmitRaceIntegrationTest`; PWA `attachmentIdTaken.test.ts` |
| 4. A refusal is visible and correctable | PWA `submitBatchFailures.test.ts` («keeps the rounds pending and flashes nothing for a dead link»), `formSync.test.ts` («never discards the local row on VALIDATION_ERROR»), `storageError.test.ts` |
| 5. No server merge takes an unsynced edit away | PWA `localEditMarker.test.ts` («keeps the operator's clear through a periodic bundle refresh»), `liveBundleMerge.test.ts` («an edit made on the tablet survives that same correction»), `sheetFormDelivery.test.ts` («does not put the server's previous answers back»), `serverCorrectionWins.test.ts`, `deliveryOrder.test.ts` |
| 6. A server-only action says so and recovers | PWA `useServerReachabilityRecovery.test.ts`, `SignOutDialog.test.ts` |

**Live run, 2026-12-17 — browser.** Same proxy and test database as 2026-12-12. A four-asset round
filled with the server down survived a reload and was delivered in about 5 s, `SUBMITTED` with the
values typed, and History read «ارسال شده» at once. A filing with a line row holding `</script>`, a
photo and a signature survived a reload with no false «changed after signing» (**S-04 re-run: pass**),
went through the new confirmation, was counted by the sign-out dialog, and arrived with both files and
its maintenance need; reopened in the panel, its row showed exactly as typed (S-14). Deleting an
asset named only by two needs was refused and kept them (S-12). It found S-15 and S-16, fixed and
re-checked. Details: PWA `docs/issue.md`, *Verification on 2026-12-17*.

**Still open before §62 is done:** the matrix on the **APK and a real Android tablet** — the browser
is the only delivery run live so far. No data-loss finding known today is open.

**Third pass (2026-12-27, before the first production installation).** S-36 to S-40 and R-65, all fixed the same
day; the serious one emptied a round that was finished offline and taken back to draft. The browser test was
run again with every answer of the server lost once, two operators on one tablet and a completion undone, and
the schema was upgraded to V82 from five older versions with rows in it. Details: PWA `docs/issue.md`,
*December 27 review before production*. The matrix on the APK is still what is left.

## What would make it more urgent

It is already the top priority. One more trigger: a report from the field of a reading, answer or
photo the operator entered and the server never received.

---

<a id="one-storage-path"></a>

# 63. Every stored file through one path — disk or S3, chosen once — **built 2026-12-12**

*Asked as: all documents and files must be stored in one place — on disk or in S3 — that is, they
must all go through one path.*

**Built (2026-12-12), with four differences from the plan below:**

1. **The streaming write is `putFile(key, Path, type)`, not `put(key, InputStream, length, type)`.**
   The owner streams the upload into a request temporary first, because it must check the
   signature, the size and the hash before anything reaches the store. From a file, S3's
   `RequestBody.fromFile` can replay a retry; an input stream cannot be replayed beyond its mark.
2. **No migration for `import_jobs`.** `file_path` holds the key; a row written before holds an
   absolute path, which `ImportFileStorageService.keyOf` relativises against the import directory.
3. **One client and one bucket check for all namespaces** (`StorageBackend`). On the filesystem the
   start refuses two namespace directories that overlap, the rule below made unbreakable by
   configuration.
4. **503 covers a store that did not answer, not every failure.** A 4xx from the store is it
   refusing the request (AGENTS.md #274) and stays a plain error.

Built in the same change: reference documents may be JPG or PNG as well as PDF (V64). Where to read
it: [deployment.md «Files in an S3 bucket»](deployment.md#attachments-in-an-s3-bucket),
[backup.md §6a](backup.md#s3-attachments), [architecture.md](architecture.md),
[schema.md](schema.md) (`import_jobs.file_path`, `reference_documents.mime_type`). Tests:
`BlobStoreContractTest` (both backends), `BlobStoreConfigTest`, `StorageNamespacesS3IntegrationTest`,
`AttachmentSweepS3IntegrationTest` (an object in each other namespace survives the sweep),
`ImportFileStorageServiceTest`, `StorageUnavailableResponsesTest`, and both recovery-backup tests
(`deploy/backup/test-logsheet-recovery-backup.sh` and `.ps1`, so named since 2026-12-16).
**Not done:** the 50 MB bounded-heap measurement (the write path holds no file in memory by
construction), and the copy-and-verify of a live installation, which is a deployment step.

What follows is the plan as decided.

**The decision.** Every file the application keeps goes through **one `BlobStore`**. That store is
chosen once per installation by `app.storage.type` (`filesystem` | `s3`). Each kind of file has its
own **namespace** in it. Nothing outside `storage/` opens a path or an S3 client.

Today only attachments do this. Phase 1 follows §62.

## What stores files today

| What | Where | Through `BlobStore`? | Lifetime |
|---|---|---|---|
| Attachments: photos, audio, video, signature drawings, for rounds, forms and voided syncs | `app.attachments.storage-dir`, or `<prefix>attachments/` in the bucket | **yes** (2026-12-08) | permanent; orphan sweep with quarantine (V47) |
| Reference documents (V60) | `app.reference-documents.storage-dir`, through `ReferenceDocumentStorage` | **no** — local disk whatever `app.storage.type` says | permanent; a replacement is a new row, the old file is kept |
| Import-job uploads (master-data Excel) | `app.import.storage-path`; **the absolute path** is stored in `import_jobs.file_path` | **no** | until the job ends (`ImportJobService` deletes it) |
| Lookup import previews (V22) | `<app.import.storage-path>/<preview dir>`, swept on expiry | **no** | minutes, keyed by a preview token |
| Request temporaries: multipart buffering, POI's `SXSSF` export rows, Tika detection | the JVM temp directory | no, **and should stay so** | one request |
| Backups (recovery sets) | the scripts under `deploy/backup` | outside the application | the backup schedule |

Three of these are the local-disk blockers §19 lists for running more than one instance.

## The shape

- **One backend, several namespaces.** `BlobStoreConfig` builds one store per owner from the same
  backend:

  | Owner | Namespace |
  |---|---|
  | `AttachmentStorageService` | `attachments/` |
  | `ReferenceDocumentStorage` | `reference-documents/` |
  | `ImportFileStorageService` and the lookup preview | `imports/` |

  In S3 each namespace is a folder under the installation's prefix. `<prefix>attachments/` is
  already how attachments are laid out.
- **On the filesystem, each namespace keeps the directory it has today.** That means
  `app.attachments.storage-dir`, `app.reference-documents.storage-dir` and
  `app.import.storage-path`. An upgrade moves no file. A single `app.storage.root` with
  subdirectories can be the default for a new installation later. It is never forced on an
  existing one.
- **A sweep lists only its own namespace.** This is the rule that must not be broken. The
  attachment orphan sweep deletes any object no `attachments` row names. If it could see
  `reference-documents/`, it would delete every published manual. A contract test puts an object
  in each namespace and runs each sweep.
- **Keys stay owner-generated and relative.** For example, `2026/12/08/<uuid>.pdf`.
  `import_jobs.file_path` becomes a key. A migration adds `storage_key`, and the runner falls back
  to the old absolute path for a row written before it. The owner's own checks stay in the owner,
  before `put`: PDF signature and size for documents, MIME and Tika for attachments.
- **A streaming `put`.** `BlobStore.put(key, byte[], …)` holds the file in memory, which is fine for
  a photo. A 50 MB manual and an Excel import need
  `put(key, InputStream, length, contentType)`: a file copy on disk, a sized `PutObject` or a
  multipart upload in S3. Peak heap is measured with the largest allowed file.
- **Reading an import.** POI needs random access to an `.xlsx`. The runner copies the object to a
  request temporary, reads that, and deletes it. That is the one place a temp file stays.
- **Failures are told apart.** Today a store that fails surfaces as an `IOException`, and the
  panel answers 500 «خطای نامشخص.» (AGENTS.md #274). This change makes a store that does not answer
  503 «فضای ذخیره‌سازی در دسترس نیست», and a missing object 404, for every namespace, attachments
  included.
- **Backups follow the namespaces.** The recovery set copies `reference-documents/` beside
  `attachments/`, from disk or from the bucket, as 88ea3a5 does for attachments. In-flight imports
  are recorded as not needed for recovery. [backup.md](backup.md) changes in the same release.

## Switching an installation

Use the same rule as attachments: **a copy is the switch** (no `dual` mode).

1. Stop writes.
2. Copy each namespace's directory under its folder in the bucket.
3. Verify every row by size and recorded `sha256`. `reference_documents.sha256` is nullable,
   because a guide carried over from V1 may have none. Such a row is hashed from its source before
   the copy, and the hash is recorded.
4. Change `app.storage.type`, then start.

The paired restore drill in [backup.md](backup.md) runs before the old directories are removed.

## Acceptance

- The `BlobStore` contract suite runs per namespace on both backends.
- The sweep-isolation test passes.
- An upgrade starts with no file moved.
- A 50 MB PDF uploads and streams with bounded heap.
- An import job and a lookup preview work from S3.
- An S3 outage answers 503 on a document, not 404.
- `GET /actuator/health` names each namespace without a secret.
- [deployment.md](deployment.md) and [backup.md](backup.md) are updated.

**Estimate:** 3–5 days.

## What would make it urgent

Any one of:

- a second instance (§19);
- a disk alarm on the data volume;
- an installation that moves attachments to S3 and now keeps manuals on a disk nobody backs up
  with the bucket.

---

<a id="read-only-calculated-plan"></a>

# 64. Read-only instructions and calculated fields, on forms **and rounds** — **built (V62–V63; 2026-12-17)**

**Instructions are built (V62 for a form, V63 for a class, an asset's own parameters, a template and a custom sheet).** A read-only text is a layout item, published for a form in `form_schema_versions.layout` and frozen onto a filing, and frozen onto a round in `log_sheets.layout_snapshot`. A tablet that does not send `X-Client-Features: layout-v1` cannot start a new filing or a new round that carries one. Behaviour is in [forms.md](forms.md), [log-sheets.md](log-sheets.md) and [schema.md](schema.md).

**Calculated fields are built (2026-12-17, no migration)** — phases 3–5 at once, on a class
parameter, a round question (template and custom sheet) and a form field. What was built differs
from the plan below in four places, each deliberate:

- **D2 amended — a constant is an operand.** `operands` holds `{"field": key}`, `{"const": "1.5"}`
  or a bare key (read as a field). At least one operand is a field; a constant obeys the same
  15-digit / 6-decimal limit as an answer. Without constants the field could not convert a unit or
  apply a coefficient (kW = A × 0.38 × 1.73), which is most of what it is for.
- **Not on a line column, not on one asset alone.** `LineGroups.COLUMN_TYPES` does not offer it,
  and an asset's own parameters refuse it («فیلد محاسباتی به کلاس تعلق دارد…»): a formula on one
  machine is a per-asset schema nobody reviews. Bands on a class calculated field may be
  overridden per asset as for a number.
- **D7 widened.** Not only an asset's removal: **renaming, retyping, disabling or deleting** a
  field a formula reads is refused on every editor (`CalculatedFieldGuard`), naming the formula.
- **D8 not built for this type.** The fleet runs the current app (2026-12-14), and the cost of an
  older build is only a text box whose value the server discards (D4) — never a stored wrong
  number. `X-Client-Features` stays `layout-v1`.

**Alarms read it (2026-12-17, the same day).** `calculated` is in `AlarmRuleService.ALARMABLE_TYPES`,
so a specific, an asset or the default rule covers it; the alarm's value is the stamped number, and
an `UNAVAILABLE` value is a reading nobody took — it neither counts nor clears. Building it found
that a form's asset-parameter line offered calculated parameters, whose value an operator could
then type by hand; `AssetFieldQueryService` no longer offers them ([alarms.md](alarms.md)).

The behaviour is in [forms.md](forms.md) «A calculated field», [log-sheets.md](log-sheets.md),
[schema.md](schema.md) and AGENTS.md #305. The plan below is kept as the reasoning.

**From here on, the plan as it was written, before anything was built.** It is the one §61 B asks for. It builds on §58 C (instruction blocks on a form) and §58 D (the
closed formula of §55), **extends both to log-sheet rounds**, and **amends one decision of §58 D**
(D3 below: where the computed value is stored).

Order: after §62. Each phase ships on its own. Migration numbers are taken at implementation time.

## What the plan rests on — the system today

| Fact | Where |
|---|---|
| Fields have **three owners**, each frozen differently. A class parameter (`field_definitions`; per-asset overrides V5) is frozen into a round's `field_definitions_snapshot` and `field_overrides_snapshot`. A round question (`log_sheet_fields`, V9) is frozen into `sheet_field_definitions_snapshot`. A form field is published in `form_schema_versions.fields` (V34) and copied into the filing's `field_definitions_snapshot`. A line column lives inside `validation.columns` | [schema.md](schema.md) |
| `dataType` is a string. Writes are whitelisted by `FieldDataTypes.isValid`, and readers tolerate an unknown type. The PWA's `FieldDataType` union is pinned to the Java list by `FieldDataTypesTest` | `domain/FieldDataTypes.java` |
| **An older tablet draws a type it does not know as an editable text box** (`DynamicFormField`, `default:` branch). It would also ignore a `layout` property it does not know | PWA `components/forms/DynamicFormField.tsx` |
| `FieldValidationSupport.build` rebuilds `validation` on every save, from all six editors. A new key that does not go through it is silently dropped (§40 found this twice) | AGENTS.md #210–#212 |
| Server-stamped **typed values inside `form_data`** already exist. A signature is `{type:"signature",…}` (`SignatureValues.stamp`), a lookup `{code,label,state}`, a date `{type,epochMs}`. An unchanged stamp is byte-identical, so a re-save writes no revision | [schema.md](schema.md) «signatureScope» |
| The signature hash covers **every non-signature field** of its scope (`SignatureValues`, the `canonicalValue` per `dataType`) | `domain/SignatureValues.java` |
| Severity is judged per field by `FieldValidationSupport.evaluateValue(dataType, value, validation, formData)` in `EntrySeverityEvaluator`. Numeric readers branch on `"number"`: `ParameterSampleHistory`, `RateOfChangeApplier`, `AssetParameterReportService`, `FormParameterReadingService`, `LineAnswerService` | the classes named |
| The only read-only text today is the field hint (V54): plain text, at most 500 characters, beside one control | §58 B |

## The decisions

**D1. An instruction is a layout item, never a field.** This keeps §58 C's decision. An
instruction has no key, no answer, no `required` flag and no column. If it were a `dataType`,
every reader of a field list would have to learn to skip it:

- completion and progress counts;
- required checks;
- Excel and integration exports;
- alarm parameter lists;
- the asset card's `cardColumns`;
- the signature canonicalisation.

The first reader that forgets produces an empty column or a required question nobody can answer.

**D2. A calculated value is a field: `dataType: "calculated"`**, with its formula in
`validation.calculation`. Unlike an instruction it has a key, a label and a value, and it can be
shown, printed, exported and, in phase 5, banded.

```json
{"calculation": {"v": 1, "op": "subtract", "operands": ["outlet_pressure", "inlet_pressure"],
                 "scale": 2, "unit": "bar"}}
```

`op` is one of `sum`, `subtract`, `multiply`, `divide`, `min`, `max`. `subtract` and `divide`
take exactly two operands, the others two to eight. Operands are keys of **`number` fields of the
same form**, meaning:

- the same asset entry, for a class parameter;
- the same round's questions, for a round question;
- the same header, or the **same line row**, for a form.

In v1 there is no operand that is itself calculated, no other row, no other asset, no other filing,
no history and no constant. A constant is a later, separately reviewed addition: «×1.5», say.

**D3. The server stamps the result into `form_data` as a typed value.** This amends §58 D step 4,
which proposed a separate derived-results snapshot.

```json
{"type": "calculated", "value": "0.85", "state": "OK", "formulaHash": "sha256:…"}
{"type": "calculated", "state": "UNAVAILABLE", "reason": "MISSING_OPERAND", "formulaHash": "sha256:…"}
```

The value is a decimal string, never a float. The reasons are `MISSING_OPERAND`,
`DIVIDE_BY_ZERO`, `OVERFLOW` and `INVALID_OPERAND`.

Why inside `form_data`:

- It is the signature's precedent.
- Revisions, void submissions (V14), reopen, print and export carry it with **no new column on
  six tables**: entries, sheets, filings, both revision tables, void submissions.
- Every numeric reader selects `"number"`, so none of them sees the value until phase 5 wires one
  deliberately. Phase 0 proves that for each reader.

The stamp is deterministic from the operands and the frozen formula. Re-saving unchanged inputs
therefore writes the same bytes and no revision, as a signature does.

**D4. The server is the only writer.** A value a client sends under a calculated key is
**discarded and recomputed, not refused**. That way an older tablet that drew the key as a text box
still delivers its round. The discard is counted in the log at `DEBUG`, never with the value.

**D5. One arithmetic, defined before any screen.**

- Operands: at most 15 significant digits and scale at most 6. Persian and Arabic digits are
  normalised at input, and canonical decimals are exchanged.
- Java: `BigDecimal`.
- PWA: scaled `BigInt`. No new dependency: `BigInt` is in every Chrome the fleet runs.
- Division is computed at scale 12. The result is rounded once to `scale`, `HALF_UP`.
- Overflow beyond 15 integer digits is `UNAVAILABLE`.
- Missing and zero are different things: a true zero is a value.
- **One JSON fixture of vectors** is owned by the backend under `src/test/resources`, copied into
  the PWA and run by both suites. It covers negatives, ties, high precision, divide by zero and
  localised digits. The release checklist compares the two copies.

**D6. Never `required`, never an operand of a signature.**

- A calculated field cannot be marked required. Required-ness belongs to its operands.
- It is **excluded from the signature hash**: it is a function of answers the hash already covers.
  Excluding it means rolling this out leaves every existing signature `VALID`.

**D7. Per-asset overrides (V5) cannot change a formula.** An asset whose own parameters **remove
an operand** of a live calculated field is refused on save, naming the calculated field. The
alternative would be a field that is `UNAVAILABLE` on that one machine forever, which nobody would
notice.

**D8. A tablet that cannot show it does not get the work.**

- Every PWA request carries `X-Client-Features: layout-v1,calculated-v1` (comma-separated, only
  what the build supports).
- **Forms.** A form whose published version uses a feature the request does not declare is listed
  in the catalogue with `upgradeRequired: true`, and a **new** filing of it is refused with
  `409 CLIENT_UPGRADE_REQUIRED`, «برای این فرم نسخهٔ جدید برنامه لازم است».
- **Rounds.** The bundle of a round frozen with such a feature answers the same 409, and the inbox
  shows the message.
- **Work already on the device is always deliverable.** A round or filing started before the
  feature existed has none of it in its frozen definition. A missed safety instruction is worse
  than a refused start (§58 C).

## Phases

| Phase | What ships | Migration | Estimate |
|---|---|---|---|
| **0. Groundwork** | `X-Client-Features` (D8); the reader inventory below, each reader with a test proving a calculated field and an instruction leave it unchanged; the arithmetic fixture (D5) | none | 2–3 days |
| **1. Instructions on a form** | §58 C as written: `form_instruction_blocks`, an ordered `layout` in `form_schema_versions`, panel builder, web and PWA rendering, print | one | 4–5 days |
| **2. Instructions on a round** | the same blocks owned by a template, a custom sheet or a class (polymorphic owner, like `reference_document_links`), frozen into a new `log_sheets.layout_snapshot` at generation, carried in the bundle, shown above the round's questions and inside each asset's form | one | 4–6 days |
| **3. Calculated preview** | `calculated` in `FieldDataTypes` and the PWA union; the editor through `FieldValidationSupport.build`; publication checks (D2, D7); a read-only preview on panel and tablet, recomputed as operands change and on reopen, the reason shown when unavailable; the server discards client values (D4); **nothing stored yet** | none | 5–7 days |
| **4. Server stamp** | `CalculatedValues.stamp` on every write path: per-asset save, round questions, batch sync, form draft and final, line rows, a revision's correction, a supervisor's edit. Stamped inside the same transaction, before severity and before the signature hash. Shown on detail, print, Excel and the integration API as its own type | none | 4–6 days |
| **5. Bands and alarms** | a class parameter of type `calculated` may carry warning/danger bands and an alarm rule. `evaluateValue`, `ParameterSampleHistory` and the alarm sampler learn to read the stamped value. A form's calculated value binds to a parameter key only through §58 D step 5's reviewed binding | none | 5–8 days |

Phase 1 and phase 3 do not depend on each other and may be built in either order after phase 0.
The order above puts the safety instruction first, the common request.

## Readers the inventory must cover (phase 0)

Backend:

- `EntrySeverityEvaluator` and `FieldValidationSupport.evaluateValue`;
- `SignatureValues`;
- the alarm evaluation and `ParameterSampleHistory`;
- `RateOfChangeApplier`;
- the accepted-history projection (V47) and the asset card;
- `AssetParameterReportService`, `FormParameterReadingService`, `LineAnswerService`;
- the integration API (log-sheets §7);
- every Excel export of answers;
- the data-quality and exceptions reports;
- completion and progress counts, and required checks (`validateFilledEntry`);
- the attachment reference scans;
- the lookup delete guard (`anyAnswerNamesCode`).

PWA:

- `cardColumns`;
- progress counts;
- required checks;
- `toBatchPayload` and the form payloads;
- the signature baseline.

## Acceptance, every phase

- **Offline, per `CLAUDE.md`.** Fill on the tablet with the site server disconnected, reopen,
  reconnect, and check delivery and the stamped value.
- **Older tablet.** An older build is refused new work (D8) and still delivers work it holds.
- **Reprints.** A reprint after the formula or the text was edited shows what the filing was made
  under.
- **Lifecycle.** A correction writes one revision. Void, reopen and restore keep the stamp
  consistent.
- **Forged value.** A forged client value is discarded.
- **Fixtures.** The arithmetic fixture passes on both sides.

## What would make it urgent

As §61 «What would make each urgent» says:

- a safety instruction kept in a field hint, where it is easy to miss;
- operators adding the same two numbers by hand on every round, where a mistake becomes a plant
  decision.

## Calculated fields — the build plan, step by step (written 2026-12-13)

*Asked on 2026-12-13: "a precise plan for the calculated field".* D2–D8 above stay the decisions;
this section turns phases 3–5 into the exact work, with one scenario walked through first so that
every screen and every stored byte is settled before any code. Built on 2026-12-17; the four differences are
listed at the top of this section.

### The scenario

1. **Defining it (administrator).** On the class «پمپ گریز از مرکز» the parameters `p_in`
   «فشار ورودی» and `p_out` «فشار خروجی» are numbers in bar. The administrator adds a parameter
   `dp` «اختلاف فشار», type «محاسباتی» ("calculated"): operation «تفریق», first operand `p_out`,
   second `p_in`, two decimals, unit «bar». The editor offers only this class's `number` parameters
   as operands, does not offer «اجباری» ("required"), and shows the formula as a sentence:
   «اختلاف فشار = فشار خروجی − فشار ورودی». On a form the same editor exists on header fields
   (`sum` of `h_run_1`, `h_run_2`, `h_run_3` → «جمع ساعات کار») and on line columns (`multiply`
   of `qty` and `unit_price` → «مبلغ ردیف», each row on its own).
2. **The round is raised.** The formula is frozen with the class parameters into
   `field_definitions_snapshot`, so editing it tomorrow changes the next round, never this one.
3. **Filling it, offline.** The operator types `p_in = ۲٫۵` and `p_out = 3.35` with the site server
   unreachable. Under «اختلاف فشار» the tablet shows `0.85 bar` as a read-only value with the hint
   «محاسبه‌شده — قابل ویرایش نیست». Clearing `p_in` shows «—» with «ورودی ناقص». A `divide` whose
   divisor is `0` shows «—» with «تقسیم بر صفر». Nothing the operator does writes the box.
4. **Delivery.** On reconnection the round is sent. Whatever the tablet put under `dp` — an older
   build may send a typed string — is **discarded**, and the server writes
   `{"type":"calculated","value":"0.85","state":"OK","formulaHash":"sha256:…"}` into the entry's
   `form_data` in the same transaction as the readings, before severity and before any signature.
5. **Correction.** A supervisor changes `p_in` to `2.4` on the panel: the stamp becomes `"0.95"`,
   one revision is written (the operand changed). Re-saving with nothing changed writes the same
   bytes and no revision.
6. **Reading it.** The sheet, the print, the Excel file of answers (a numeric cell `0.95`, «—» when
   unavailable), the asset card and the integration API (`dataType: "calculated"`, `value` the
   stamped object) all show the stamped value — never a value computed again from today's formula.
7. **Phase 5 only.** The class gives `dp` a danger band `max: 1.2`. A stamped `1.35` is `DANGER`,
   enters the alarm queue like any reading, and draws in the asset parameter chart.

### Rules the code must hold

| Rule | Where it is enforced |
|---|---|
| An operand is a `number` field of the same owner: the same class (or asset in `FULL` mode), the same round's questions, the same form header, or the same line group's columns for a line column. Never `calculated`, never another row or owner | `CalculationSpec.validate(owner fields)` on every save of a definition; refused with one English message per problem, translated in `ErrorTranslator` |
| `subtract` and `divide` take exactly two operands; `sum`, `multiply`, `min`, `max` two to eight; `scale` 0–6 | the same |
| A calculated field is never `required`, has no option list, no entry range, no gate | `FieldValidationSupport.build` drops those keys for the type |
| Removing, disabling, retyping or renaming an operand of a live calculated field is refused, naming the field | the class, question, form and line editors, and `AssetFieldOverrideService` for a per-asset removal (D7) |
| The value is the server's: a client value under a calculated key is removed before validation | `CalculatedValues.stripClientValues` at the four write entries named below |
| Missing is not zero: a blank or non-numeric operand gives `UNAVAILABLE` / `MISSING_OPERAND`, never `0` | `CalculationArithmetic` |
| One arithmetic: up to 15 significant digits, scale ≤ 6, Persian and Arabic digits normalised, division at scale 12, one `HALF_UP` rounding to `scale`, more than 15 integer digits is `OVERFLOW`, `-0` is `"0"` | `CalculationArithmetic` (Java, `BigDecimal`) and `calculation.ts` (PWA, scaled `BigInt`), both run against one fixture |
| The stamp is a function of the operands and the frozen formula only, so it is byte-identical on an unchanged re-save | `CalculatedValues.stamp` — `formulaHash` is SHA-256 of the canonical formula JSON |
| Excluded from the signature hash (D6) | `SignatureValues` canonicalisation skips `calculated` |

### Phase 3 — the type and the preview (no migration, 5–7 days)

| Step | Work | Files |
|---|---|---|
| 3.1 | Add `calculated` to the whitelist and to the PWA's union | `domain/FieldDataTypes`, PWA `src/types/index.ts`, `FieldDataTypesTest` |
| 3.2 | The formula as a value: `CalculationSpec(v, op, operands, scale, unit)`, `parse(Map)`, `toStored()`, `validate(List<FieldDefinition> owner)` | new `domain/CalculationSpec` |
| 3.3 | The arithmetic, and the shared fixture of vectors (negatives, ties at `.5`, 15-digit operands, divide by zero, `۲٫۵`, `٣,٥`, blank, text) | new `domain/CalculationArithmetic`, `src/test/resources/calculation-vectors.json`, `CalculationArithmeticTest` |
| 3.4 | The editor block: operation, operands (multi-select of the owner's numbers), scale, unit — posted as `calcOp`, `calcOperand`, `calcScale`, `calcUnit`, rebuilt by `FieldValidationSupport.build` from all six editors (AGENTS.md #210–#212 is the trap) | `FieldValidationSupport`, the class, asset `FULL`, round-question, form-field and line-column editor templates, `field-editor.js` + `field-editor.test.cjs` (the block hidden with its values cleared when the type changes away) |
| 3.5 | Refusals on save (the first two rows of the table above, and D7) | `AssetClassWebController` (class parameters, through one new service method rather than more controller code), `LogSheetFieldService`, `FormFieldService`, `LineGroups` column validation, `AssetFieldOverrideService` |
| 3.6 | Client values discarded on the four write entries — `LogSheetService.mergeMobileEntryUpdates` (tablet sync), `applyWebEntryValues` (panel entry save), `applySheetFormValues` (round questions) and `FormSubmissionService.applyAnswers` (form draft, final and line rows) — the same four places `SignatureValues.stamp` is already called, which is how we know the list is complete | `CalculatedValues.stripClientValues`, a test per entry |
| 3.7 | The preview: a read-only control recomputed on every operand change and on reopen, with the reason in Persian when unavailable; on the panel's fill pages too | PWA `src/utils/calculation.ts` + its test on the copied fixture, `DynamicFormField` `case 'calculated'`, the panel's `log-sheet-fill.js` / form fill script |
| 3.8 | D8's gate: the PWA sends `calculated-v1`; a form or round frozen with a calculated field is refused new work (`409 CLIENT_UPGRADE_REQUIRED`) for a tablet that does not; work already on a device stays deliverable | `ClientFeatures`, the form catalogue and the round bundle — beside the existing `layout-v1` check |
| 3.9 | Phase 0's reader inventory for this type: each reader in the list above gets a test proving a calculated field leaves it unchanged (not counted as unanswered, not required, not in alarm parameter lists, not in a CSV as a raw object) | one test class per reader family |

### Phase 4 — the server stamp (no migration, 4–6 days)

| Step | Work |
|---|---|
| 4.1 | `CalculatedValues.stamp(definitions, formData)` → a new map with every calculated key written; per row for a line column. Called at the four entries of 3.6, **after** the strip and **before** `EntrySeverityEvaluator` and `SignatureValues.stamp` |
| 4.2 | Display: `FormDataViewHelper` renders the stamped object as «0.95 bar», and an unavailable one as «—» with its reason; the print views and the revision and void-submission views through the same helper |
| 4.3 | Excel: a numeric cell from `value`, «—» when unavailable — in every answers export (log-sheet list, form filings, asset history) |
| 4.4 | Integration API: the stamped object as `value` under `dataType: "calculated"`, documented in [integration-api.md](integration-api.md) with the four reasons; never recomputed on read |
| 4.5 | Lifecycle tests: an unchanged re-save writes no revision; reopen, void and restore keep the stamp; a correction of an operand writes one revision and a new stamp; a filing frozen before the formula was edited still shows its own value |

### Phase 5 — bands and alarms (no migration, 5–8 days)

| Step | Work |
|---|---|
| 5.1 | One helper, `NumericReadings.numberOf(dataType, value)`, returning the number of a `number` answer or of an `OK` calculated stamp and `null` otherwise — replacing the `"number".equals(dataType)` checks in `EntrySeverityEvaluator`, `ParameterSampleHistory`, `RateOfChangeApplier`, `AssetParameterReportService`, `FormParameterReadingService` and the accepted-history projection (V47) |
| 5.2 | Bands on a calculated class parameter (warning/danger only — no entry range, no gate), judged on the stamped number; an `UNAVAILABLE` stamp is unread, not `OK` |
| 5.3 | `AlarmRuleService.ALARMABLE_TYPES` gains `calculated`; the alarm sampler reads through 5.1 |
| 5.4 | On a form, a calculated header field reaches alarms only through §58 D step 5's reviewed binding to a parameter key — never by its own key |

### Docs that change with each phase

[forms.md](forms.md) and [log-sheets.md](log-sheets.md) (the type, the preview, the stamp),
[schema.md](schema.md) (the `validation.calculation` shape and the stamped value — no table changes),
[integration-api.md](integration-api.md) + log-sheets §7 + README (the published shape),
[alarms.md](alarms.md) and [reports.md](reports.md) (phase 5), AGENTS.md (the four write entries and
the shared fixture as a trap), and the PWA's `docs/` for the preview, the feature header and the
fixture copy.

### Acceptance, in addition to the list above

The scenario above run live: offline fill with the site server disconnected, reopen, reconnect,
delivered stamp equals the preview; an older APK refused a new round of the class and still
delivering one it holds; a reprint after the formula changed showing the old value; the fixture
passing in both suites and identical in both repositories.

---

<a id="external-asset-history"></a>

# 65. An asset's history from another system — a web service the server calls while online — **not built; recorded 2026-12-08**

> **Since 2026-12-27 this is one use of [§76](#connected-form)** (U3, an asset looked at), not a connector of its own. Its
> rules below stay: the server is the only caller, the round must name the asset, the bounds, nothing stored. The table of
> sources is replaced by the registered systems of V71, and the fixed contract by a `LIST` query. Build it from §76.

*Asked as: an asset, while online, may need to call a web service for its history and bring back
information for the user to see.*

Examples: the maintenance work orders of a CMMS (SAP PM, Maximo), a historian's trend (PI), a lab
result, an inspection system's last findings. In ISA-95 terms (§13) this is a **level-3/4 system
read on demand from the level-2 world of the round**. It is the inbound twin of §48, which
publishes outward.

## What exists today

| Fact | Where |
|---|---|
| The asset card's «سوابق بیشتر» is online only: `GET /api/log-sheets/{id}/assets/{assetId}/history`, keyset-paged, nothing stored on the device. It is refused unless the round is visible to the caller **and names the asset** | [security.md](security.md) §4, [log-sheets.md](log-sheets.md) §3 |
| The server already calls out, and has a guard for it: alarm webhook receivers (V21) with `AlarmWebhookTargetPolicy` and `app.alarm.webhook.allowed-hosts` (the SSRF guard), their own key and secret, and no response body ever kept | [alarms.md](alarms.md) |
| The tablet reaches **only the site server** (nginx). The plant has no internet. A device-side call to another system would need that system on the tablets' network, CORS, and its credentials on every tablet | [deployment.md](deployment.md) |
| The integration API (`/integration/v1/**`) is the opposite direction: other systems pull from us | [integration-api.md](integration-api.md) |

## The decision — the server is the only caller

The tablet and the panel ask **our** server. Our server calls the other system, checks the answer
and returns a bounded, typed result. The tablet never calls another system directly. Four reasons:

- **Network.** Only the site server can be given a route to the CMMS.
- **Credentials.** The other system's key stays on one server, never on a tablet that may be lost.
- **Access.** Who may see what stays **our** rule: the round must be visible and must name the
  asset. It is never «whoever can reach the URL».
- **Audit.** One log of who asked about which asset, when, and what came back (status and size,
  never the body).

## The shape

**A source, registered in the panel** («منابع سوابق بیرونی», ADMIN by default). Table
`external_history_sources`:

- name;
- `base_url`, checked by the same SSRF guard, generalised from `AlarmWebhookTargetPolicy` into one
  outbound policy, with its own `app.external-history.allowed-hosts`;
- `auth_type`: `NONE`, `API_KEY` (header name and value), `BEARER` or `BASIC`. The secret is
  write-only in the panel and stored as the V21 receiver's is;
- timeouts;
- `enabled`;
- which assets it applies to: classes and/or explicit assets;
- `asset_ref_mode`: `ASSET_CODE` (default), `NFC_TAG` or `MAPPED`.

For `MAPPED`, `external_asset_refs (source_id, asset_id, external_ref)` is filled by an Excel
import, because a CMMS often numbers equipment differently.

**One contract, defined by us — not a mapping language.** The other side, or a small adapter
written at the site, answers:

```
GET {base_url}/assets/{ref}/history?limit=50&cursor=…&from=…&to=…
Accept: application/json        X-Request-Id: <uuid>        <auth header>
```

```json
{"version": 1, "asOf": 1796700000000,
 "columns": [{"key": "type", "label": "نوع کار", "type": "text"},
             {"key": "hours", "label": "ساعت کار", "type": "number", "unit": "h"}],
 "rows": [{"time": 1796600000000, "title": "تعویض سیل", "severity": "WARNING",
           "values": {"type": "PM", "hours": 3.5}, "link": "https://cmms.plant.local/wo/123"}],
 "nextCursor": "…"}
```

Bounds:

| Item | Limit |
|---|---|
| Columns | at most 20 |
| Rows per page | at most 50 |
| A string | at most 500 characters |
| The body | at most 256 KB |
| `type` | one of `text`, `number`, `date`, `status` |
| `severity` | `OK`, `WARNING` or `DANGER` |

Unknown properties are ignored. Anything outside the bounds is «پاسخ سامانه … قابل نمایش نیست»,
and the reason is logged.

A configurable JSON-path mapping in the panel was considered and **declined** for the reason §55
declines a free formula: it is a program. A named product (PI Web API, SAP PM OData) may later get
a **built-in adapter**: one Java class behind the same `ExternalHistoryProvider` interface, chosen
per source, still returning the v1 shape.

**Our endpoints:**

| Endpoint | Access |
|---|---|
| Tablet: `GET /api/log-sheets/{id}/assets/{assetId}/external-history/{sourceId}?cursor=…` | exactly the existing history endpoint's check: the round is visible and names the asset |
| Panel: the same, as an asset-card fragment beside «سوابق بیشتر» | the panel's asset visibility |

There is one new authority per endpoint, granted *derived from* the bundle and history grant, so a
duplicated role inherits it ([security.md](security.md) §4 lists it). A source can also be
switched off on its own.

**Resilience:**

- connect 2 s, read 5 s, 8 s overall;
- no redirect is followed;
- at most four calls in flight per source;
- a circuit breaker: after repeated failures the source answers «سامانه … در دسترس نیست» for
  60 s without being called;
- an in-memory cache of 60 s per (source, ref, cursor), bounded to 500 entries.

The call is made **only when the user presses «دریافت»**. It is never made on opening the card,
never during generation, never in the bundle and never in a report. A round of 51 assets must not
turn into 51 calls to the CMMS.

**On the device and on screen:**

- Nothing is stored: not in IndexedDB, not in the bundle, not in our database. The result lives
  in memory, as «سوابق بیشتر» does.
- Offline, the section says «این سوابق فقط با اتصال به سرور دریافت می‌شود» and the button
  follows the lesson §62 records: disabled only when there is no network, never on a server
  merely believed unreachable.
- Every value is rendered as text, never HTML.
- A `link` is shown only for an allowed host, and on the tablet as text if the tablet cannot
  reach it.
- What came from another system says so, with its name and `asOf`, so nobody mistakes a CMMS row
  for a reading taken on this round.

**Operations:**

- «آزمایش اتصال» on the source page, with a sample asset;
- per-source metrics (calls, latency, failures, breaker state) on `/actuator/metrics`;
- [deployment.md](deployment.md) lists the allowed hosts and the CA trust needed for an
  on-premises TLS endpoint;
- the response may carry personal data (a technician's name). It is shown and not kept, and the
  access log records the asset and the source, not the content.

## Phases

| Phase | What ships | Estimate |
|---|---|---|
| 1 | one or more sources with `ASSET_CODE` or `NFC_TAG`, the v1 contract, the tablet and panel section, on demand, everything above under «Resilience» | 5–7 days |
| 2 | `MAPPED` with its Excel import | 2 days |
| 3 | a built-in adapter, only when a named product has to be read without a site adapter | 3–5 days per product |
| 4 (optional, later) | a small summary on the card itself, such as «۲ دستور کار باز». It needs a short-lived server cache and a decision about staleness, because the card is offline-first and this would not be | separate decision |

## Alternatives weighed

- **The tablet calls the other system directly** — declined: network, CORS, credentials on every
  tablet, and our access rule bypassed.
- **A nightly import of the other system's history into our database** — only if that system
  cannot answer online. It creates a stale second copy and a second owner of the data, and our
  backups then carry somebody else's records.
- **A generic JSON mapping in the panel** — declined, as above.

## What would make it urgent

- Operators or supervisors phone the CMMS team or the control room to ask when a machine was last
  serviced.
- A CBM decision needs a historian trend beside the round's readings.

---

<a id="outbound-actions"></a>

# 66. From an alarm to work, and from a need to another system — «ثبت نیاز نگهداری», «ارتباط با سامانه‌های دیگر» — **phase 1 built (V67, 2026-12-13); phases 2, 2b and 3 built (V71, 2026-12-14)**

*Asked on 2026-12-12: "a user should be able to press, on an alarm, «issue a work request» or
«issue a work order» or «send to system X», so a request goes to an address where something is
created there — but we do not want to tie the application to one particular job."*

*Decided on 2026-12-13: "build going from an alarm to a maintenance need. If a button is needed later
— «ثبت work order» and the like — it is pressed **only on the maintenance need's page**, and followed
from there."*

*Later the same day (V70), phase 2 was started and then **postponed by the owner** before anything of it
landed: no table, entity, permission or need event of the outbound actions exists. Three pieces that
were needed anyway did land, and phase 2 should build on them rather than beside them:
`SignedWebhookPost` (the one signed POST — target policy, timeouts, no redirects, HMAC — with a
bounded read of the answer, so a request can read `externalId` without trusting a long body);
`AssetHierarchyCodes` (an asset's sub-function, main function, system and location codes in one
join, already in the alarm webhook's `asset` part); and the attempts setting
`alarm.webhook.max_attempts` with the «ارسال‌های وب‌هوک» page, whose shape — state filter, per-row
and bulk resend, Excel — is what a need's request log needs too. Also from that day: a custom round
can be raised from an alarm and names it (`log_sheets.source_alarm_id`, alarms.md §5), which is a
round, not an outbound action.*

## The chain, decided

```
  reading ──▶ alarm ──(a person: «ثبت نیاز نگهداری»)──▶ maintenance need ──(a person: «صدور درخواست کار» …)──▶ other system
              (alarm page)                              (need page: the ONLY place outbound actions live, and where they are followed)
  form filing ─────────(automatic, V58 mapping)───────▶ maintenance need
```

The alarm page raises a need and nothing else. Every outbound action — a work order in a CMMS, a
request to a contractor's system, a permit — is a button on the **need's** page, its state is a line
on the **need's** timeline, and its external number sits on the **need**. One place to press, one
place to look. A site that wants a work order from an alarm raises a need first: that costs one
press, and gives the work a record that outlives the alarm (the alarm closes when the readings
return to band; the bearing is still worn).

## Phase 1 — built (V67): «ثبت نیاز نگهداری» on the alarm page

What it does is in [alarms.md](alarms.md) §5 *From an alarm to the work it calls for*,
[forms.md](forms.md) *Maintenance needs*, [schema.md](schema.md) (V67) and [security.md](security.md)
§7b. In short: exactly one source per need (`ck_maintenance_needs_one_source`), one need per (alarm,
type) (`ux_maintenance_needs_alarm_type`), the alarm's unit, priority and description as defaults, the
type from the reference list in `maintenance.need_type_list` or free text, `NEED_RAISED` on the
alarm's timeline, the permission `POST:/alarms/{id}/maintenance-need` derived from the close
permission, any alarm state accepted, and **never closed by the system** in either direction.

Two decisions taken while building it, kept so they are not re-argued:

- **One type per press.** The design allowed several types at once. A press raises one; a second
  type is a second press, refused only when the same type exists. A multi-select would have needed
  a partial-failure rule (two types, one duplicate) for no gain an operator asked for.
- **A closed alarm may still raise a need.** The work an alarm called for is often written down after
  the alarm was closed («تعمیر شد» on Monday, «ثبت نیاز تعویض» on Tuesday).

Not built in phase 1, on purpose: raising a need from the tablet (it waits for phase 5 below and
§62), and an automatic need when an alarm opens (declined below).

## Phases 2, 2b and 3 — built (V71, 2026-12-14): «ارتباط با سامانه‌های دیگر»

*Asked on 2026-12-14: build the work-order request completely, with tests — one target system wants
only the asset code, a fixed asset kind, a fixed type and class, a description, the requester's
personnel code and the supervisor's; another wants much more. Then, the same day: "that part is not
really «work order» — it is an adapter to the other services; the button may be «work order», it may
be «درخواست کالا» based on the asset, and so on."*

So nothing in the code, the tables or the panel is named after a kind of work. The page is
«ارتباط با سامانه‌های دیگر» (`/outbound-actions`); an administrator registers **target systems**
and defines **buttons** with their own labels. The two receivers of the request are the two body
shapes: «نگاشت‌شده» (named «کلیدهای دلخواه» in the panel since 2026-12-22) sends exactly the keys a target asked for and nothing else — the first system
never has to ignore anything — and «استاندارد» sends the whole picture in our versioned envelope
(`need.action.requested.v1`). Both are covered end to end against a real HTTP receiver in
`OutboundActionIntegrationTest`.

Where to read what was built:

| What | Where |
|---|---|
| The tables, the states, the indexes, the encrypted credentials | [schema.md](schema.md) «Requests to other systems (V71)» |
| The receiver's contract — both bodies, headers, signature, what an answer means, the later status | [outbound-requests.md](outbound-requests.md) |
| The permissions and their derived grants, the secrets key, the integration key's first write | [security.md](security.md) §4, §7 |
| The delivery thread and how it fails | [jobs.md](jobs.md) |
| `APP_OUTBOUND_SECRETS_KEY` | [deployment.md](deployment.md) |
| The status endpoint for an integrator | [integration-api.md](integration-api.md) §18 |
| Requeue by SQL | [query.md](query.md) §12 |

**Decided differently from the plan below, and why:**

- **Targets have their own table** (`outbound_targets`), not a flag on `alarm_webhook_endpoints`: a
  CMMS receives requests, never alarm events, and every alarm-receiver path would otherwise have to
  learn to skip it. The SSRF guard, the signing and the bounded answer are the same code
  (`AlarmWebhookTargetPolicy`, `SignedWebhookPost`).
- **Questions are JSON on the action** (at most five), not an `outbound_action_questions` table: they
  are read and validated whole, never queried.
- **A request's own outbox** (`need_action_requests`), not §48's generic one, which does not exist.
  The attempts setting is **shared** with alarm receivers (`alarm.webhook.max_attempts`), so a site
  has one number to tune.
- **One administrator authority** (`POST:/outbound-actions`) for targets and buttons, derived from
  `POST:/alarm-webhooks`; pressing is its own permission derived from moving needs; resending from
  the need's page reuses the press permission.
- **`subject` is a column** (`MAINTENANCE_NEED` only, by CHECK), so a button on another subject — an
  asset, a filing — is a widened CHECK and a new catalogue, not a new table.
- **The person's full name** is in the catalogue (`requestedBy.fullName`) but marked as personal and
  never in the standard envelope; the personnel code is the identifier sent by default — §8's open
  question, answered by leaving it to the administrator per button.
- **Added on 2026-12-22**, after the form was used for a real button: an option's text and the code it
  sends are two things (a class «کلاس ۱» is `11` in the CMMS), typed text / number / boolean; a value
  map on a text field (§10 asked only for our values); a number question; the asset's hierarchy names,
  the unit above, and the alarm's and filing's own facts in the catalogue; the form as five steps with
  a live body and a trial of the answer. Still no template or expression language.
- **Not built:** the need list's «with/without an external request» filter (the column and the Excel
  columns are); OAuth2 client credentials (§10.9); the press on the tablet (phase 5); publishing the
  external number in the integration API (phase 4); offering to finish a need when the target reports
  `COMPLETED` (§8, still open — nothing that comes back moves a need).

The sections below are the design as it was written before the build, kept for the reasoning.

## Phase 2 and later — outbound actions on the need page (the design)

### What this system offers, and what it never learns

This system does not learn SAP PM, Maximo or any other product. It offers **outbound actions**: a
button an administrator defines in the panel, which sends **one documented request in our own
contract** to a receiver registered in the panel. Turning that request into a work order in a given
product is the job of an adapter on the organisation's side — the same rule §48 and §65 follow. A
manual press and an automatic event (§48) are two triggers of **one** delivery machinery, never two.

### What already exists

| Piece | State |
|---|---|
| Receivers registered in the panel, each with an `X-API-Key`, a generated signing secret behind `X-Webhook-Signature`, and the SSRF guard (`AlarmWebhookTargetPolicy`, `app.alarm.webhook.allowed-hosts`) | built for alarm events — V21, [alarms.md](alarms.md) §7 |
| An outbox written in the triggering transaction and delivered after commit, at least once, with `X-Event-Id`, backoff, a give-up and «ارسال دوباره» | built for alarm events — `alarm_webhook_deliveries` |
| Maintenance needs with a lifecycle and a timeline, from a filing (V58) or an alarm (V67) | built |
| A button a person presses to send something | none |
| Anything read back from the receiver | none: the guard deliberately keeps no response body |

### 1. An action is configuration, from closed lists — «اقدامات خروجی»

A new administration page, `/outbound-actions`, beside the webhook receivers.

| Setting | Meaning |
|---|---|
| Label | the button's text, e.g. «صدور درخواست کار», «درخواست مجوز کار گرم» |
| Subject | `MAINTENANCE_NEED` — the only subject. Kept as a column so a later subject is a value, not a migration, but none is planned (see *The chain, decided*) |
| Shown when | optional filters from closed lists: need types (codes of the type list), units, priorities, states. A closed need (`DONE` / `CANCELLED`) never offers an action |
| Receiver | one registered receiver — the V21 table, generalised to serve actions as well as alarm events. Never an address typed at the moment of pressing |
| Questions | at most five inputs from a closed list — short text, long text (≤ 2,000), a choice from a fixed list, a date — e.g. «شرح کار», «تاریخ مورد نیاز» |
| One open request | on by default: a second press while a request of the same action for the same need is queued, sent or accepted is refused with its number, unless the person chooses «ارسال دوباره» |
| Active | an action switched off disappears from every need page; its past requests stay on the timelines |
| Body and answer (2b) | «استاندارد» (§2) or «نگاشت‌شده» — the target's own key names, constants, the supervisors' personnel codes — and where the answer carries the number; the receiver's credentials ([§10](#10-shaping-the-request-for-the-receiving-system--credentials-key-names-constants-supervisors-and-the-answer-written-2026-12-13-built-in-v71)) |

### 2. The request is our contract, versioned once

`need.action.requested.v1`, CloudEvents-shaped like §48: `id` (the request's UUID, also
`X-Event-Id`), `type`, `time` (server), `source`, `subject` (business keys: the need's id, the
asset's code, the type code), `data` — who pressed it (user code; the name is the open question
below), the need's facts (type code and label, priority, description, unit code and name, state,
raised at), the asset's (code, name, criticality, location path), **the need's source** (the alarm:
parameter key and label, last value, severity, rule's expected action — or the form filing: form
code, filing id) and the answers to the action's questions. No database id other than the need's,
no internal columns.

**Declined: a payload template** — a text with placeholders, an expression language, a script.
It becomes a scripting surface, an injection surface and a contract nobody owns, and every
migration would break somebody's template. **Reconsidered on 2026-12-13 for a bounded mapping**
(§10): a target system often has its own fixed keys, needs a constant such as `class = "PM"`, a
credential header and the supervisors' personnel codes, and an adapter written only to rename keys
is a project of its own for a plant with no IT team. §10 allows exactly that and nothing more —
named fields from a closed catalogue, constants, key names — and keeps the v1 envelope above as
the default shape.

### 3. Delivery is the outbox

`need_action_requests` (or §48's outbox if that is built first): written in the transaction that
records the press, delivered after commit on the existing delivery executor — never from the request
thread, never on the shared scheduler thread ([jobs.md](jobs.md)) — with the V21 backoff and give-up.
«ارسال دوباره» re-sends the **same** request id, so a receiver that already created the work order
recognises it. Delivered rows are kept for a bounded time like `api_key_usage`; the timeline line and
the external reference are kept for good.

### 4. Followed on the need page — states, and what comes back

The need's page gets a card «درخواست‌های خارجی» ("external requests"): one row per request — the
action, who pressed it and when, its state, the external number with its link, and «ارسال دوباره»
for a failed one. Every change is also a line on the need's timeline.

| State | Means | Set by |
|---|---|---|
| `QUEUED` «در صف» | written, not yet delivered | the press |
| `SENT` «ارسال شد» | a `2xx` answer without a number | delivery |
| `ACCEPTED` «پذیرفته شد — WO-12345» | a number came back, now or later | delivery's answer, or phase 3's callback |
| `REJECTED` «رد شد» | the receiver said no (`4xx`), with its short reason | delivery |
| `FAILED` «ناموفق» | gave up after the backoff | delivery |
| `COMPLETED` «انجام شد در سامانهٔ مقصد» | the other system reports the work done | phase 3's callback |

What is read back is bounded and only what we asked for: a `2xx` body may carry `{"externalId",
"url", "message"}`; only those fields are read, the body is capped at 4 KB, `externalId` ≤ 100
characters, `message` ≤ 500, and `url` is a link only when its host is in the allowed list (text
otherwise). **Nothing that comes back ever moves the need**: `COMPLETED` is a line and a badge, and
finishing the need («انجام شد» with a note) stays a person's decision — the other system's «closed»
may mean «planned», «deferred» or «cancelled».

The external number is shown on the need's page, in the need list (a column «درخواست خارجی», and a
filter «با / بدون درخواست خارجی»), in the need list's Excel file (a **last** column, like V66's and
V67's), and on the asset card's need line for a viewer of the need's unit.

### 5. Access, audit and the tablet

- **Permission.** One seeded authority, `POST:/maintenance-needs/{id}/actions/{actionId}`, derived
  from `POST:/maintenance-needs/{id}/transition` (the people who move needs), checked together with
  the need's visibility (`MaintenanceNeedService.requireVisible`). Configuring actions reuses the
  receivers' authority (`POST:/alarm-webhooks`): pointing this server's requests somewhere is the
  same decision as issuing a credential. Reading the request rows needs nothing beyond
  `GET:/maintenance-needs`.
- **Audit.** Every press is an `audit_log` row with the person, the action and the need; action
  definitions are audited like rules.
- **The tablet.** The button is absent on the tablet in phase 2. Phase 5 adds it as an intent queued
  in the device's outbox and sent on reconnection, with the server-only rule of §62 invariant 6 until
  then («نیاز به اتصال به سرور»).

### 6. Phases

| Phase | What ships | Estimate |
|---|---|---|
| 1 | «ثبت نیاز نگهداری» from an alarm | **built — V67** |
| 2 | **built — V71.** `/outbound-actions` (configuration), the press with its questions on the need page, the outbox delivery with the existing guard and signing, the «درخواست‌های خارجی» card and timeline lines, the bounded `externalId` answer, the need list's column, filter and Excel column | 4–6 days, one migration (`outbound_actions`, `outbound_action_questions`, `need_action_requests`, the permission and its derived grant, receivers serving actions) |
| 2b | **built — V71.** The receiver's credentials, the mapped body (key names, constants, the supervisors, formats), the answer's paths and success condition, the preview — §10 | 3–4 days, one migration (§10.8) |
| 3 | **built — V71** (the key's switch is `api_keys.need_status_write`). `POST /integration/v1/need-requests/{requestId}/status` — a later number or state from the other system, authenticated by an integration key with a new scope (`needs:write-status`), idempotent by (request, state) | 1–2 days |
| 4 | The external reference published in the integration API (§68 if needs are published there) | with §68 |
| 5 | The press on the tablet, queued offline | decide after §62 |
| — | §48's generic outbox: if it is built first, phase 2 writes into it instead of a table of its own | — |

### 7. Tests each phase needs

Phase 2: the press refused without the permission, outside the need's unit, on a closed need, and
when the action's filters do not match; one open request per (action, need) under a double press;
delivery after commit only (a rolled-back press sends nothing); the SSRF guard on a receiver pointing
at a private address; a body over 4 KB and unknown fields ignored; a `url` outside the allowed hosts
shown as text; «ارسال دوباره» re-sending the same id; nothing coming back moving the need; the Excel
column last. Phase 3: an unknown request id refused without saying whether it exists; a state
reported twice written once; a key without the scope refused.

### 8. Declined, and still open

- **Declined: actions on the alarm page.** Decided 2026-12-13 — the need is the one place. It also
  removes the question of what a work order means once the alarm returns to normal.
- **Declined: an automatic need when an alarm opens.** A chattering condition would flood the need
  list, and ISA-18.2's point is that an alarm asks a person for a response. If a site asks later, it
  is a rule setting with its own deduplication (one live need per asset and type), never a default.
- **Declined: a payload template or expression language in the panel** (§2). A bounded mapping —
  key names, a closed catalogue of fields, constants, credentials, the answer's paths — is the
  design since 2026-12-13 (§10).
- **Open:** which systems exist, and whether each can answer with its own number synchronously or
  only later (decides how much of phase 3 is needed).
- **Open:** whether the person's name goes in the request, or only a user code (§48's personal-data
  question).
- **Open:** whether finishing a need should be *offered* when the other system reports `COMPLETED`
  (a prompt, never an automatic close).

### What would make phase 2 urgent

A maintenance team asking for a work order from a need, or planners copying need details by hand
into the CMMS.

### 9. The scenario, end to end (written 2026-12-13)

*Asked on 2026-12-13: "a precise plan for the work-order-style buttons, with the whole scenario".*
Everything below is phase 2 and phase 3 as designed above, walked through once with real values,
so that each screen, row, header and failure is decided before any code. Built since as V71 («Phases 2, 2b
and 3» above says what differs).

**The people.** An administrator (configures once). An operator (walks the round). The supervisor
of unit «تولید ۱» (sees the alarm, raises the need, presses the button). An adapter written by the
organisation's IT, in front of its CMMS. A maintenance planner working only in the CMMS.

#### Step 0 — set up once (administrator, panel)

1. **The receiver.** «گیرنده‌های رویداد» (`/alarm-webhooks`) → new receiver «آداپتور CMMS»,
   address `https://cmms-adapter.plant.local/needs`. The address must pass the SSRF guard
   (`AlarmWebhookTargetPolicy`: the host is in `app.alarm.webhook.allowed-hosts` when that list is
   set; no link-local address unless the list names it exactly — loopback is allowed since
   2026-12-14). The page shows the `X-API-Key` and the signing
   secret **once**; IT puts both into the adapter's configuration. A receiver gains one switch in
   phase 2, «برای اقدامات خروجی» ("for outbound actions"), so a receiver of alarm events does not
   start receiving work requests by accident.
2. **The action.** «اقدامات خروجی» (`/outbound-actions`) → new action:

   | Field | Value |
   |---|---|
   | برچسب دکمه | «صدور درخواست کار» |
   | گیرنده | «آداپتور CMMS» (only receivers switched on for actions are offered) |
   | نمایش برای نوع نیاز | `MECH`, `ELEC` (codes of `maintenance.need_type_list`) — empty would mean every type |
   | نمایش برای واحد | empty — every unit |
   | نمایش در وضعیت | `OPEN`, `IN_PROGRESS` (a closed need never offers an action, whatever is ticked) |
   | پرسش‌ها | `description` «شرح کار» long text, required, prefilled from the need's description · `neededBy` «تاریخ مورد نیاز» date, optional · `urgency` «فوریت» choice: «فوری» / «عادی», required |
   | یک درخواست باز | on |
   | فعال | on |

   Saved with one `audit_log` row for the action and one per question.

#### Step 1 — the reading, the alarm, the need (already built)

3. 08:10, the operator reads vibration `9.2 mm/s` on pump `P-101`. Its danger band is `7.1`. The
   round is delivered at 08:14 and the alarm queue raises `DANGER` on (P-101, `vib_de`).
4. 08:25, the supervisor opens the alarm and presses «ثبت نیاز نگهداری» (V67): type `MECH`
   «تعمیرات مکانیکی», priority `HIGH`, description «لرزش بالا در یاتاقان سمت کوپلینگ». Need `#412`
   is created with `alarm_id` set, and the alarm's timeline gets `NEED_RAISED`.

#### Step 2 — the press (supervisor, need page)

5. 08:27, `/maintenance-needs/412` shows a card «درخواست‌های خارجی» with one button, «صدور درخواست
   کار». It is shown because all four are true: the action is active; the need's type, unit and
   state match its filters; the person holds `POST:/maintenance-needs/{id}/actions/{actionId}`;
   the need is visible to them (`MaintenanceNeedService.requireVisible`). The button carries no
   data of its own; the dialog is rendered by the server from the action's questions (panel CSP: no
   inline script, one bundled `outbound-action.js` for the dialog).
6. The dialog asks the three questions. «شرح کار» arrives prefilled with the need's description;
   the supervisor adds «تعویض بلبرینگ سمت کوپلینگ، نیاز به توقف پمپ» and picks «فوری».
7. `POST /maintenance-needs/412/actions/3` with the answers and a CSRF token. In **one
   transaction** the server:
   - checks again everything step 5 checked (the button may be stale — another tab may have
     closed the need);
   - validates the answers against the action's questions (required, length ≤ 2,000, a choice from
     its list, a date as a Jalali picker value turned into epoch milliseconds);
   - refuses a second open request: a unique partial index on `(action_id, need_id)` where the state
     is `QUEUED`, `SENT` or `ACCEPTED`, so two supervisors pressing at the same second get one
     request and one message «درخواست باز دیگری با شمارهٔ … وجود دارد»;
   - writes `need_action_requests`: id `5c0e…` (a UUID, also the `X-Event-Id`), state `QUEUED`,
     the answers, and the **payload built now and stored verbatim** — the alarm webhook's rule: a
     retry an hour later sends what was true at the press;
   - writes the timeline line «درخواست کار ثبت شد و در صف ارسال است» and an `audit_log` row.

   The page reloads with «درخواست در صف ارسال قرار گرفت». Nothing has left the server yet: a press
   that rolls back sends nothing.

#### Step 3 — delivery (server, after commit)

8. Within seconds the delivery executor — the existing one, never the request thread and never the
   shared scheduler thread ([jobs.md](jobs.md)) — sends:

   ```http
   POST /needs HTTP/1.1
   Host: cmms-adapter.plant.local
   Content-Type: application/json
   X-API-Key: <the receiver's key>
   X-Event-Id: 5c0e9a1e-…
   X-Webhook-Signature: t=1765608462,v1=<HMAC-SHA256 of "t.body">
   ```

   ```json
   {
     "specversion": "1.0",
     "id": "5c0e9a1e-…",
     "type": "need.action.requested.v1",
     "source": "logsheet/<installation id>",
     "time": "2026-12-13T04:57:42Z",
     "subject": "need/412",
     "data": {
       "action": {"id": 3, "label": "صدور درخواست کار"},
       "requestedBy": {"username": "sup.tolid1", "personnelCode": "10234"},
       "need": {"id": 412, "type": {"code": "MECH", "label": "تعمیرات مکانیکی"},
                "priority": "HIGH", "state": "OPEN", "description": "لرزش بالا در یاتاقان سمت کوپلینگ",
                "unit": {"code": "PROD1", "name": "تولید ۱"}, "raisedAt": "2026-12-13T04:55:10Z"},
       "asset": {"code": "P-101", "name": "پمپ تغذیه ۱", "criticality": "A",
                 "location": ["سایت", "تولید ۱", "ایستگاه پمپ"]},
       "source": {"kind": "ALARM", "parameter": {"key": "vib_de", "label": "لرزش سمت کوپلینگ"},
                  "value": "9.2", "unit": "mm/s", "severity": "DANGER",
                  "expectedAction": "بررسی یاتاقان و هم‌محوری"},
       "answers": {"description": "تعویض بلبرینگ سمت کوپلینگ، نیاز به توقف پمپ",
                   "neededBy": null, "urgency": "فوری"}
     }
   }
   ```

   `source.kind` is `FORM` for a need raised from a filing, with the form's code and the filing id
   instead of the parameter. The person's full name is not in v1 (§8, open).

9. The adapter checks the signature (and a timestamp under five minutes old), looks `X-Event-Id` up
   in its own table so a retry never creates a second work order, maps `MECH` / `P-101` / «فوری» to
   the CMMS's own work type, equipment and priority, creates the work order, and answers:

   ```http
   HTTP/1.1 201 Created
   Content-Type: application/json

   {"externalId": "WO-24-01873", "url": "https://cmms.plant.local/wo/24-01873", "message": "ثبت شد"}
   ```

10. The server reads at most 4 KB, those three fields only: state `ACCEPTED`, `external_id`
    `WO-24-01873`; the `url` is a link only because `cmms.plant.local` is an allowed host (text
    otherwise); the message is kept to 500 characters. Timeline: «پذیرفته شد — WO-24-01873». The
    need list's column «درخواست خارجی» now reads `WO-24-01873` for need `#412`, and so do its Excel
    file (a last column) and the asset card's need line for a viewer of the need's unit.

#### Step 4 — later news from the CMMS (phase 3)

11. Some systems answer only «received» (`202`, no number). The request is then `SENT`, and the
    number arrives later: the adapter calls

    ```http
    POST /integration/v1/need-requests/5c0e9a1e-…/status
    X-API-Key: <an integration key with the scope needs:write-status>

    {"state": "ACCEPTED", "externalId": "WO-24-01873", "url": "…", "message": "…"}
    ```

    Idempotent by (request, state): the same report twice writes one line. An unknown request id is
    `404` and says nothing about whether it exists for another key.
12. Two days later the planner closes the work order in the CMMS; the adapter reports
    `{"state": "COMPLETED"}`. The need's page shows the badge «انجام شد در سامانهٔ مقصد» and a
    timeline line. **The need stays `IN_PROGRESS`.** The supervisor checks the pump and presses
    «انجام شد» with «بلبرینگ تعویض و هم‌محوری کنترل شد»: finishing a need remains a person's call,
    because the CMMS's «closed» may mean planned, deferred or cancelled.

#### What goes wrong, and what each person sees

| Case | What the server does | What the supervisor sees |
|---|---|---|
| The adapter is down | `QUEUED` with the next attempt after 30 s, 1 min, 2 min … capped at an hour, up to `app.alarm.webhook.max-attempts` (10); then `FAILED` | «در صف — تلاش ۳» while retrying; «ناموفق» with the last error and «ارسال دوباره» after |
| «ارسال دوباره» | the **same** request id and the **same** stored payload, attempts reset; audited | the request returns to «در صف» |
| The CMMS refuses (`422` «کد تجهیز P-101 در CMMS تعریف نشده است») | `REJECTED`, the message kept (≤ 500 chars), no retry | «رد شد» with the message; after IT fixes the mapping, «ارسال دوباره» |
| A `2xx` with a body over 4 KB, HTML, or unknown fields | the unknown is ignored, the state is `SENT` | «ارسال شد» without a number |
| `externalId` over 100 characters, or a `url` on a host not allowed | cut to 100 / shown as text, never as a link | the number, and the address as plain text |
| Two presses at once | the unique partial index lets one in | the second gets «درخواست باز دیگری با شمارهٔ … وجود دارد» |
| The need is cancelled while its request is queued | sent as pressed — the payload says the need was `OPEN` when pressed; the cancellation is a later fact the adapter may learn from phase 4's API | «لغو شد» on the need, the request continues and its outcome is still shown |
| The action is edited or switched off after the press | the queued request keeps its frozen payload and receiver | nothing changes for the request; the button disappears for new presses |
| The receiver is deleted or its address now fails the guard | the attempt fails with «گیرنده در دسترس نیست / نشانی مجاز نیست», then `FAILED` | «ناموفق»; an administrator fixes the receiver, then «ارسال دوباره» |
| The server has been cut off from the CMMS for days | attempts exhausted → `FAILED` | «ناموفق»; one «ارسال دوباره» per request when the line is back — the work order is created once, thanks to `X-Event-Id` |
| The person lost the permission or the unit after the press | the queued request is delivered (the press was legitimate when made) | they no longer see the need |

#### The build, file by file (phase 2)

**Migration** (`V70` or whatever is next at the time; §10.8 adds the 2b columns):

```sql
ALTER TABLE alarm_webhook_endpoints ADD COLUMN serves_actions BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE outbound_actions (
    id            BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    label         VARCHAR(100) NOT NULL,
    subject       VARCHAR(30)  NOT NULL DEFAULT 'MAINTENANCE_NEED'
                  CHECK (subject IN ('MAINTENANCE_NEED')),
    endpoint_id   BIGINT NOT NULL REFERENCES alarm_webhook_endpoints (id),   -- RESTRICT
    filters       JSONB  NOT NULL DEFAULT '{}'::jsonb,   -- {types:[], unitIds:[], priorities:[], states:[]}
    one_open      BOOLEAN NOT NULL DEFAULT TRUE,
    active        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at    BIGINT NOT NULL, updated_at BIGINT NOT NULL, created_by_user_id BIGINT
);

CREATE TABLE outbound_action_questions (
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    action_id  BIGINT NOT NULL REFERENCES outbound_actions (id) ON DELETE CASCADE,
    position   INT NOT NULL,
    key        VARCHAR(40)  NOT NULL,
    label      VARCHAR(100) NOT NULL,
    kind       VARCHAR(20)  NOT NULL CHECK (kind IN ('SHORT_TEXT','LONG_TEXT','CHOICE','DATE')),
    required   BOOLEAN NOT NULL DEFAULT FALSE,
    options    JSONB,                       -- CHOICE only: ["فوری","عادی"]
    prefill    VARCHAR(30),                 -- NEED_DESCRIPTION or null
    UNIQUE (action_id, key)
);

CREATE TABLE need_action_requests (
    id                 UUID PRIMARY KEY,               -- also X-Event-Id
    action_id          BIGINT NOT NULL REFERENCES outbound_actions (id),
    action_label       VARCHAR(100) NOT NULL,          -- frozen, like endpoint_name in V21
    endpoint_id        BIGINT REFERENCES alarm_webhook_endpoints (id) ON DELETE SET NULL,
    need_id            BIGINT NOT NULL REFERENCES asset_maintenance_needs (id),
    state              VARCHAR(20) NOT NULL
                       CHECK (state IN ('QUEUED','SENT','ACCEPTED','REJECTED','FAILED','COMPLETED')),
    answers            JSONB NOT NULL,
    payload            JSONB NOT NULL,                 -- stored verbatim at the press
    requested_by_user_id BIGINT NOT NULL,
    requested_at       BIGINT NOT NULL,
    attempts           INT NOT NULL DEFAULT 0,
    next_attempt_at    BIGINT,
    last_status_code   INT,
    last_error         VARCHAR(500),
    external_id        VARCHAR(100),
    external_url       VARCHAR(500),
    external_message   VARCHAR(500),
    updated_at         BIGINT NOT NULL
);
CREATE UNIQUE INDEX ux_need_action_requests_open ON need_action_requests (action_id, need_id)
    WHERE state IN ('QUEUED','SENT','ACCEPTED');
CREATE INDEX idx_need_action_requests_due  ON need_action_requests (next_attempt_at) WHERE state = 'QUEUED';
CREATE INDEX idx_need_action_requests_need ON need_action_requests (need_id, requested_at);
```

Plus the two permissions (`GET:/outbound-actions` derived from `GET:/alarm-webhooks`; the writes
and `POST:/maintenance-needs/{id}/actions/{actionId}` derived as §5 says) and, for the need
timeline, the new event kinds `ACTION_REQUESTED`, `ACTION_SENT`, `ACTION_ACCEPTED`,
`ACTION_REJECTED`, `ACTION_FAILED`, `ACTION_COMPLETED`.

**Backend**

| New | Job |
|---|---|
| `domain/OutboundActionFilters`, `domain/OutboundActionQuestionKind` | the closed lists, parsed and validated once (`build` refuses an unknown type code, unit or state, like `FieldValidationSupport.build`) |
| `service/OutboundActionService` | CRUD of actions and questions, row by row (audited, AGENTS.md #193); refuses an endpoint not switched on for actions |
| `service/NeedActionRequestService.press(needId, actionId, answers, actor)` | step 7, one transaction; builds the payload with `NeedActionPayloadBuilder` |
| `service/NeedActionPayloadBuilder` | the v1 contract — the one class that knows its shape, pinned by a JSON snapshot test |
| `service/NeedActionDelivery` | step 8–10 on the existing delivery executor: the guard, the signature, the bounded read (`BoundedJsonBody`: 4 KB, three fields), the state machine; shares `service/alarm/AlarmWebhookDispatcher`'s HTTP client, target policy and signing rather than copying them |
| `web/OutboundActionWebController`, `templates/outbound-actions.html`, `static/js/outbound-action.js` | the configuration page and the press dialog; Excel export from day one (§67's rule) |
| `MaintenanceNeedWebController` | the card, the press endpoint, «ارسال دوباره» |
| `OperationalListExportService.exportNeeds` | the last column «درخواست خارجی» |

Phase 3 adds `controller/integration/IntegrationNeedRequestController` on the existing `/integration`
chain and a write scope on `api_keys` — the first write an integration key can make, so it gets its
own column (`needs_write_status`) and its own box on the key page, off by default, never implied by
a read scope.

**Docs in the same change:** a new section in [alarms.md](alarms.md) (§5 continues into the need),
[forms.md](forms.md) «Maintenance needs», [schema.md](schema.md), [security.md](security.md) (the
permission, the receiver switch, the write scope), [jobs.md](jobs.md) (the delivery), the README
feature list, and a new receiver guide beside [integration-api.md](integration-api.md) — the file
handed to whoever writes the adapter, with the payload, the headers, the signature check and the
three answer fields.

**Acceptance on a live installation:** with the adapter replaced by a small local echo service
(none is fetched from the internet), press, see `QUEUED` → `ACCEPTED`; stop the echo service, press
on another need, see the retries and `FAILED`, start it, «ارسال دوباره», see one work order; return a
`422`, see `REJECTED`; send a 1 MB body, see `SENT` without a number.

### 10. Shaping the request for the receiving system — credentials, key names, constants, supervisors and the answer (written 2026-12-13, built in V71)

*Asked on 2026-12-13: "sometimes fixed optional parameters must be sent, definable, with the target
system's authentication header; customisable — say the main JSON fields hold the need's description,
the asset code and the personnel code, each under the target's own key; or a `class` with a fixed
value"; and "the personnel codes of the unit's supervisors may need to go too — all of them, or only
the first; and the key in the answer that carries `externalId` may be the target's own".*

The v1 envelope of §2 stays the default, and the right choice for an adapter we document. §10 is
for the receiver that is **the target system itself** — a CMMS's own REST endpoint — whose request
and answer shapes are fixed by its vendor. It adds four things, each from a closed list, and
nothing that evaluates text:

| Where | Setting | Phase |
|---|---|---|
| the receiver | how it authenticates us: a header with a secret, `Bearer`, Basic, up to five fixed headers | 2b |
| the action | the body: «استاندارد» (§2) or «نگاشت‌شده» — a list of *key ← value* rows | 2b |
| the action | the supervisors' personnel codes, as one row of the mapping | 2b |
| the action | where the answer carries the number, the link, the message, and what «success» looks like | 2b |

#### 10.1 The receiver's credentials — «احراز هویت سامانهٔ مقصد»

Credentials belong to the **receiver** (one target system, one credential), not to each action, so
three actions to one CMMS share one token and one rotation.

| Kind | What is sent | Stored |
|---|---|---|
| `API_KEY_HEADER` (today's V21 behaviour) | `<header name>: <key>` — the name editable, `X-API-Key` by default | the key |
| `BEARER` | `Authorization: Bearer <token>` | the token |
| `BASIC` | `Authorization: Basic base64(user:password)` | user, password |
| `NONE` | nothing but the signature | — |

Plus **up to five fixed headers** (name, value, «محرمانه» yes/no) for what a vendor asks besides —
`X-Tenant: plant-1`, `X-Client-Id: logsheet`. And **fixed query parameters** are simply part of the
receiver's address (`https://cmms.local/api/wo?site=12&source=logsheet`), which the SSRF guard already
checks whole.

Rules, each enforced on save by `OutboundCredentialPolicy`:

- **A secret is write-only.** Shown once while typed; afterwards the page shows «تنظیم شده —
  جایگزینی» and never the value. Not in the Excel file of receivers, not in `audit_log` (the row
  says «توکن تغییر کرد», with no value — the V21 rule for the API key), not in a log line, never in
  `need_action_requests.body`, never in the preview (masked as `••••`).
- **Stored encrypted.** AES-GCM with a key from the environment (`APP_OUTBOUND_SECRETS_KEY`, never in
  the database or the repository); a database dump alone does not hand out the plant's CMMS token.
  A missing key at startup with any secret stored is a refused boot with a message, not a silent
  plaintext fallback. This is new for this codebase — V21's `api_key` and `signing_secret` are
  stored as written — so the same change moves those two onto the same encryption, with a
  one-time re-encrypting runner, or records explicitly why not.
- **Header names** are RFC 7230 tokens, ≤ 64 characters; **values** have no CR or LF (header
  injection) and are ≤ 1,000 characters. Refused names: `Host`, `Content-Length`, `Content-Type`,
  `Transfer-Encoding`, `Connection`, `Cookie`, `X-Event-Id`, `X-Webhook-Signature` — what the server
  owns stays the server's.
- The **HMAC signature is still sent** whatever the kind: it costs a receiver nothing to ignore and
  is the only proof of origin for one that checks it.
- **Declined for 2b: OAuth2 client credentials** (fetch a token from a token endpoint, cache it until
  expiry, refresh on 401). A second outbound call with its own address to guard, its own failures
  and a cache; add it when a named target system accepts nothing else. Until then a static
  `Bearer` token with a long expiry, or the adapter, covers it.

#### 10.2 The body — «استاندارد» or «نگاشت‌شده»

An action's body shape is `STANDARD` (§2's v1 envelope, the default) or `MAPPED` — and, **built
since V72 (2026-12-14), `BOTH`**: the envelope at the top level, unchanged, with the mapped keys
beside it, a row never starting with one of the envelope's keys (asked for because a mapped button
dropped everything the standard body carried; nesting the envelope under one key, `standardAt`,
already existed but sends a different shape). A mapped body is a list of rows, each *a key path in
the target's JSON ← one value*:

| Target key path | Value | Format / option | Required |
|---|---|---|---|
| `WorkOrder.Description` | field «شرح نیاز» (`need.description`) | — | yes |
| `WorkOrder.EquipmentCode` | field «کد تجهیز» (`asset.code`) | — | yes |
| `WorkOrder.RequesterCode` | field «کد پرسنلی درخواست‌دهنده» (`requestedBy.personnelCode`) | — | yes |
| `WorkOrder.Supervisors` | field «سرپرستان واحد» (`unit.supervisors`) | all, personnel codes — §10.3 | no |
| `WorkOrder.Class` | constant | text `PM` | — |
| `WorkOrder.SiteId` | constant | number `12` | — |
| `WorkOrder.Urgent` | field «پاسخ: فوریت» (`answers.urgency`) | — | yes |
| `WorkOrder.DueDate` | field «پاسخ: تاریخ مورد نیاز» (`answers.neededBy`) | `yyyy-MM-dd` plant time | no |
| `Source` | constant | text `logsheet` | — |

which sends, for need #412 of §9:

```json
{
  "WorkOrder": {
    "Description": "لرزش بالا در یاتاقان سمت کوپلینگ",
    "EquipmentCode": "P-101",
    "RequesterCode": "10234",
    "Supervisors": ["10234", "10871"],
    "Class": "PM",
    "SiteId": 12,
    "Urgent": "فوری"
  },
  "Source": "logsheet"
}
```

(`DueDate` is absent because the question was not answered and the row is «omit when empty».)

**The value of a row** is one of two things, never an expression:

1. **A field from a closed catalogue** — the facts §2 already puts in the envelope, each with a
   Persian label in the picker: the need (`id`, `description`, `type.code`, `type.label`,
   `priority`, `state`, `raisedAt`, `raisedBy.personnelCode`), its unit (`code`, `name`,
   `supervisors` — §10.3), the asset (`code`, `name`, `criticality`, `class.code`, `location` as a
   list or joined with « / »), the source (`kind`, `parameter.key`, `parameter.label`, `value`,
   `unit`, `severity`, `expectedAction`, `form.code`, `filing.id`), the request (`id`, `time`,
   `action.label`), who pressed it (`username`, `personnelCode`, and `fullName` — see below), and
   every question of the action (`answers.<key>`). A new catalogue entry is a code change, reviewed
   like any contract change; the panel never offers a column name or a JSON path into our data.
2. **A constant** — text (≤ 500), a number, `true` / `false`, or `null`. This is how a fixed
   optional parameter is sent (`class = "PM"`, `siteId = 12`, `notify = false`).

**Options per row:** a **format** where the field has one (a time: ISO-8601 UTC, epoch
milliseconds, `yyyy-MM-dd` or `yyyy-MM-dd HH:mm` in plant time, Jalali `1405/09/22`; a number field
from a reading: as number or as text); **when empty**: omit the key (default), send `null`, or send
`""`; and **required**: the press is **refused** when the value is empty — «کد پرسنلی شما در سامانه
ثبت نشده است؛ این درخواست بدون آن ارسال نمی‌شود» — so a target's mandatory field fails on our page,
in words, rather than as a `422` an hour later.

**Key paths** are dotted segments `[A-Za-z_][A-Za-z0-9_-]{0,63}`, at most four deep, at most 60 rows;
two rows may not write the same path, nor a path and one of its prefixes (`WorkOrder` and
`WorkOrder.Class`). No array indexes and no concatenation: «"شرح: " + description» is the first
step to a template language (§2). A target needing a composed text gets a question the person
answers, or the adapter.

**Option «با پیوست استاندارد»** puts §2's whole envelope under one key as well (e.g. `_logsheet`),
for a target that stores what it is sent — the full facts travel without a row per fact.

**The name of a person.** `requestedBy.fullName` and a supervisor's name are personal data leaving
the plant — the open question of §8. They are in the catalogue, but picking one shows «نام افراد از
سامانه خارج می‌شود» on the row and the audit line names it; personnel codes are not flagged, they
are the identifier every target already holds.

#### 10.3 The supervisors — all of them, or the first

A row whose value is «سرپرستان واحد» (`unit.supervisors`) has three settings (and since 2026-12-14
the catalogue also offers «کد پرسنلی نخستین سرپرست واحد», `unit.supervisors.first` — the same field
with `FIRST` and codes pinned, so it always sends one code as text and only «which units» is read;
added because the two pinned choices were easy to miss in the row's last columns):

| Setting | Choices | Default |
|---|---|---|
| **Which units** | the need's unit only (`OWN`) · the need's unit and every unit above it, nearest first (`OWN_AND_ANCESTORS` — the unit's own supervisor, then the department head's unit) · the nearest unit that has any (`NEAREST_WITH_ANY` — walks up until a unit has a supervisor) | `OWN` |
| **How many** | all (`ALL`) · the first only (`FIRST`) | `ALL` |
| **As** | personnel codes (`["10234","10871"]`, or `"10234"` for `FIRST`) · objects (`[{"personnelCode","unitCode","level"}]`, `level` 0 for the need's own unit, 1 for its parent …) | codes |

Decisions that make it deterministic:

- **«The first» needs an order, and `unit_supervisors` has none** (its key is `(unit_id, user_id)`).
  2b adds **«سرپرست اصلی»**: `unit_supervisors.is_primary`, at most one per unit (a partial unique
  index; V84 dropped it, a unit may have several), set on the unit's page. `FIRST` is the primary supervisor of the nearest unit in the
  chosen range; with no primary marked there, the first by personnel code — and the unit's page and
  the action's preview both say «سرپرست اصلی تعیین نشده؛ نخستین بر اساس کد پرسنلی ارسال می‌شود»,
  so nobody discovers the rule from a work order that went to the wrong person. `ALL` lists each
  unit's primary first, then the rest by personnel code, the units nearest first; a user
  supervising two units in the range appears once, at the nearest.
- **Only active users with a personnel code.** A disabled account is not a supervisor any more; one
  with no code is skipped and the request's note records «۱ سرپرست بدون کد پرسنلی کنار گذاشته شد».
  If nothing is left and the row is required, the press is refused with the unit's name.
- **Resolved at the press and frozen into the body**, like the alarm webhook's supervisors «then»
  (alarms.md §7): a supervisor changed after the press does not change a retry. «ارسال دوباره»
  sends the same body; a new press resolves again.
- The same resolution serves the alarm webhook's payload later if a receiver there asks for «the
  first» — one class, `UnitSupervisorResolver`, not a second rule.

#### 10.4 The answer — where the number is, and what «success» means

Per action, optional, each a **JSON Pointer** (RFC 6901) into the answer's body, or a response
header:

| Setting | Default | Example for a vendor answer `{"result":{"woNumber":1873,"link":"…"},"success":true,"messages":[{"text":"ok"}]}` |
|---|---|---|
| number («شمارهٔ خارجی») | `/externalId` | `/result/woNumber` (a number is kept as text, `"1873"`) |
| link | `/url` | `/result/link` |
| message | `/message` | `/messages/0/text` |
| success condition | none: any `2xx` succeeds | `/success` equals `true` — a `200` with `"success": false` is `REJECTED`, with the message from the message pointer |
| from a header instead | — | number from `Location`'s last path segment, or from a named header such as `X-WO-Number` |

The bounds of §4 are unchanged and apply after the pointers: the body read stops at 4 KB (a setting
up to 64 KB for a verbose vendor), only the pointed values are kept, `externalId` ≤ 100 characters,
`message` ≤ 500, a `url` is a link only on an allowed host. A pointer that finds nothing is not an
error — the request is `SENT` without a number, exactly as an empty answer is today. Nothing that
comes back moves the need (§4).

#### 10.5 Seeing it before it is sent

«پیش‌نمایش» on the action's page builds the body for a need the administrator chooses (one they may
see) and shows the request exactly — address, headers with secrets as `••••`, body — plus every
required row that would be empty and which supervisors would be chosen and why. It sends nothing.
**Declined: a «test send» to the real target** — it would create a real work order. A test target is
registered as its own receiver (the vendor's test instance), and the action pointed at it until the
preview and one real press look right.

#### 10.6 Versions — what a change does to a queued request

The mapping, the answer settings and the credentials are read at different moments, deliberately:

- **The body is built at the press and stored** (`need_action_requests.body`, the bytes sent), with
  the action's `mapping_version`. Editing the mapping changes the next press, never a queued or
  resent request — the alarm webhook's rule.
- **Credentials are read at each attempt** — a rotated token must reach a request queued under the
  old one; storing it in the request would also put a secret in a row.
- **The answer settings are read at each attempt** too: they describe the target, and fixing a wrong
  pointer should rescue the next attempt rather than wait for a new press.

Every edit is audited, the mapping as a before/after of its JSON (secrets never in it).

#### 10.7 Tests 2b needs

The body for each catalogue field and format, including a Jalali date at the year boundary and a
time in plant zone; «omit / null / empty» on an empty value; a required row refusing the press with
its message and writing nothing; two rows on one path, and a path and its prefix, refused at save;
a key segment with a dot, a space or 65 characters refused; a constant of each type round-tripping
with its JSON type; the supervisors in each of the three ranges, `ALL` and `FIRST`, with and without
a primary, a disabled supervisor, one without a code, and one supervising two units in range; the
body frozen across a mapping edit and a resend; a header with CR/LF and each reserved name refused;
a secret absent from the page, the export, `audit_log`, the stored body and the log output; a boot
refused with secrets and no key; each answer pointer, a pointer to nothing, a number turned into
text, `"success": false` → `REJECTED`; a 64 KB setting still cutting the read; the preview sending
nothing (a local echo receiver counts zero requests).

#### 10.8 The migration draft, changed

Added to §9's draft:

```sql
ALTER TABLE alarm_webhook_endpoints
    ADD COLUMN auth_kind        VARCHAR(20) NOT NULL DEFAULT 'API_KEY_HEADER'
        CHECK (auth_kind IN ('NONE','API_KEY_HEADER','BEARER','BASIC')),
    ADD COLUMN auth_header_name VARCHAR(64),             -- API_KEY_HEADER only; null = X-API-Key
    ADD COLUMN auth_username    VARCHAR(200),            -- BASIC only
    ADD COLUMN auth_secret_enc  TEXT;                    -- AES-GCM; key/token/password, never plain

CREATE TABLE outbound_endpoint_headers (
    endpoint_id BIGINT NOT NULL REFERENCES alarm_webhook_endpoints (id) ON DELETE CASCADE,
    position    INT NOT NULL CHECK (position BETWEEN 1 AND 5),
    name        VARCHAR(64) NOT NULL,
    value_enc   TEXT NOT NULL,                           -- encrypted whether or not secret
    secret      BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (endpoint_id, position),
    UNIQUE (endpoint_id, name)
);

ALTER TABLE outbound_actions
    ADD COLUMN body_shape        VARCHAR(10) NOT NULL DEFAULT 'STANDARD'
        CHECK (body_shape IN ('STANDARD','MAPPED')),
    ADD COLUMN body_mapping      JSONB,     -- {rows:[{path, field|constant, format, whenEmpty, required, supervisors:{units,count,as}}], standardAt}
    ADD COLUMN answer_mapping    JSONB,     -- {externalId, url, message, success:{pointer, equals}, fromHeader}
    ADD COLUMN answer_max_bytes  INT NOT NULL DEFAULT 4096 CHECK (answer_max_bytes BETWEEN 1024 AND 65536),
    ADD COLUMN mapping_version   INT NOT NULL DEFAULT 1;

ALTER TABLE need_action_requests
    RENAME COLUMN payload TO body;               -- the bytes sent, whichever shape
ALTER TABLE need_action_requests
    ADD COLUMN mapping_version INT NOT NULL DEFAULT 1,
    ADD COLUMN note            VARCHAR(500);     -- e.g. a supervisor skipped for having no code

ALTER TABLE unit_supervisors ADD COLUMN is_primary BOOLEAN NOT NULL DEFAULT FALSE;
CREATE UNIQUE INDEX ux_unit_supervisors_primary ON unit_supervisors (unit_id) WHERE is_primary;
```

`body_mapping` and `answer_mapping` are JSON because they are read whole and validated whole by one
class (`OutboundBodyMapping.parse`, `OutboundAnswerMapping.parse`, refusing what the panel would
refuse — the `FieldValidationSupport.build` pattern), never queried by a key inside them.

**New classes:** `OutboundCredentialPolicy` and `OutboundSecretCipher` (the receiver's credentials),
`OutboundBodyMapping` + `OutboundBodyCatalogue` (the closed list of fields, one entry per row of
§10.2) + `MappedBodyBuilder` (rows → JSON, pinned by a snapshot test per format),
`UnitSupervisorResolver` (§10.3), `OutboundAnswerMapping` (pointers, success, header). The panel adds
«احراز هویت» and «هدرهای ثابت» to the receiver's dialog, a «بدنهٔ درخواست» tab and a «پاسخ مقصد»
tab to the action's page — one bundled `outbound-mapping.js` (panel CSP), with a node test for the
path rules it mirrors — and «سرپرست اصلی» on the unit's page.

**Docs in the same change:** the receiver guide gets «When the target is the system itself»;
[security.md](security.md) the credential storage and the personal-data flag; [schema.md](schema.md)
the columns; [alarms.md](alarms.md) §7 the receiver's authentication kinds, which alarm receivers
gain too.

#### 10.9 Still open

- Whether a site needs **OAuth2 client credentials** (§10.1) — decided by the first target system
  named.
- Whether **«سرپرست»** should also mean a shift supervisor on duty at the press. Nothing in this
  system records shifts; if it is needed, it is a roster, not a mapping option.
- Whether the **personnel codes of the round's operator** (the one whose reading raised the alarm)
  belong in the catalogue — cheap to add, and a personal-data line like a name.

---

# 67. «خروجی اکسل» on the lists that still have none — **built 2026-12-13**

**Built**, every row of the table below, together with a «شناسه» (id) column on every list that
lacked one ([reports.md](reports.md) §10). The shared helper the estimate asked for is
`ui/ListExportSupport`. What each file holds, and what it never holds, is in §10 of reports.md;
the tests are `ListExportIntegrationTest`. The text below is the plan as recorded.


*Asked on 2026-12-13 ("wherever there is a report or a list, an Excel file should be possible"), then
deferred the same day: "not now — keep it in the roadmap only".*

**What has a file today** ([reports.md](reports.md) §10): the six management reports, the asset
parameters report, the asset history (V67), the alarm queue, maintenance needs, asset conditions,
the form-filing lists, the log-sheet list and the master-data exports.

**What has none**, found by reading every list template on 2026-12-13, in the order proposed (most
asked for, then cheapest):

| # | List | Path | Note |
|---|---|---|---|
| 1 | Audit log | `/audit-logs` | Already filtered and paged; the file follows the filters. The `changes` column is JSON — write it as text, cut at the cell limit (32,767) with a marker |
| 2 | NFC fault reports | `/nfc-fault-reports` | Scoped by unit (`NfcFaultReportService.findVisible`) |
| 3 | Asset status requests | `/asset-status-requests` | Scoped by unit |
| 4 | Alarm rules, and one asset's rules | `/alarm-rules`, `/alarm-rules/assets/{id}` | The rule, its scope (default / class fields / asset), parameters, thresholds, counts, priority, active |
| 5 | Webhook receivers and the delivery log | `/alarm-webhooks` | **Never** the key or the secret — not even masked |
| 6 | Devices and tablets | `/devices`, `/tablets` | Never a public key or a code hash; last seen, status, app build, undelivered count |
| 7 | Web and API sessions, login attempts | `/web-sessions`, `/api-sessions`, `/login-attempts` | IP addresses are personal data: same authority as the page, nothing more |
| 8 | Integration keys | `/integration-keys` | Never the key or its hash; prefix, scope, status, last used |
| 9 | Reference lists, documents, log-sheet categories, forms | `/lookup-lists`, `/reference-documents`, `/log-sheet-categories`, `/forms` | A list's items already export as the import template; this is the list of lists |
| 10 | Batch import jobs | `/batch-import` | The job list, not the row errors (those already download per job) |

**The rule each must follow** is §10's: the button carries the page's query string; the file reads
**through the page's own scoped service call** with the page's filters and order, every page of it;
it reuses the page's authority (`GET …/export` reuses the list's — [security.md](security.md) §4);
Persian headers; numbers as numeric cells; `excel.export.max-rows` with the first-row note when cut;
a new column only ever appended last; rows gathered before the streaming workbook writes them
(AGENTS.md #260). A secret is never a column, masked or not.

**Tests each needs:** the file equals the page (same filter, same rows, same order) for a scoped
user and a plant-wide one; a row outside scope never appears; the ceiling note; for 5, 6 and 8, a
test that reads every cell and finds no secret.

**Estimate:** about half a day each for 1–4, less for the rest; one shared helper for "a list page's
query → rows" would make 5–10 an hour each.

# 68. The integration API for form filings — the same key, a form scope — **built (V68, 2026-12-13)**

**Built** as below, with one change: the list pages **oldest first** (the window's timestamp, then
the id), like the log-sheet list, rather than newest first — an incremental pull walks forward, and
the two halves of one API should not page in opposite directions. The behaviour is in
[integration-api.md](integration-api.md) §17; the table of what §52 planned and what was built is
in §52. Not built: a status dimension on the form scope (a key that reads a form reads its three
finished statuses) and the needs a filing raised (§66 phase 4). File bytes were added in V69
(integration-api.md §9).


*Asked on 2026-12-13: "the API we give for log sheets (the integration key) should include forms too —
grant a key access to some forms, as for log sheets, and with the same filters and the key it can
read the form data." Deferred the same day: "not now — keep it in the roadmap only".*

**What exists.** `/integration/v1/**` publishes **finished log sheets** to a key, with a log-sheet
scope per key ([integration-api.md](integration-api.md), [security.md](security.md) §7). Form
filings are not published at all.

**The shape proposed** (designed and partly written on 2026-12-13, then taken out of V67 so the
migration ships only what is built):

- **Per-key form scope.** `api_keys.form_scope` `NONE` (the default — every existing key reads no
  form, so the upgrade widens nothing) / `ALL` / `SELECTED`, and `api_key_forms (api_key_id,
  form_definition_id)` for `SELECTED`, both FKs cascading. `SELECTED` with no form listed reads
  nothing, never everything. Chosen on the key's page with the forms as checkboxes; each row is
  written separately so the audit trail names each form granted or withdrawn.
- **Endpoints.** `GET /integration/v1/form-submissions` — `from` / `to` (half-open, on
  `submitted_at`, server time), `status` (`SUBMITTED`, `APPROVED`, `VOIDED`; never `DRAFT`), `formId`
  or `formCode`, `unitId`, `assetId` (a filing that names the asset in a field or a line), `page`,
  `size` (default 50, at most 200), newest first with `id` as the tie-break — the same parameters and
  error codes as the log-sheet list where they mean the same thing. `GET
  /integration/v1/form-submissions/{id}` — one filing in full: the frozen field list
  (`field_definitions_snapshot`), the answers with each value in the shape its `dataType` documents,
  attachments as metadata (the bytes through the existing attachment path, if a key may read them at
  all is a separate decision), the action log, and — if §66 phase 4 is built — the needs it raised.
  A filing outside the key's scope is `404`, the same answer as one that does not exist.
- **Indexes.** `idx_form_submissions_submitted (submitted_at, id) WHERE submitted_at IS NOT NULL` and
  `idx_form_submissions_form_submitted (form_definition_id, submitted_at, id) WHERE …` serve the two
  list shapes; measure before adding more.
- **What changes together**, per CLAUDE.md: `integration-api.md`, `log-sheets.md` §7, README,
  `security.md` §7 (the scope), `schema.md`, and the key page. An integrator reading form data must
  be told the four traps of §12 again in form terms — above all that a filing's answers may change
  after it was first published (reopen and resubmit), so an incremental pull keys on `updatedAt`, not
  only `submittedAt`.

**Tests it needs:** a key with `NONE` refused on every form endpoint; `SELECTED` with no forms reading
nothing; a form outside the key's list `404` by id and absent from the list; `DRAFT` never published;
the half-open window; paging stable under inserts; a voided filing published with its status; the
key page writing one audit row per form granted.

**Estimate:** 2–3 days with its tests and the integrator's guide.

---

<a id="services-and-kafka-path"></a>
# 69. A path towards services, and Kafka beside the webhook — **not built; recorded 2026-12-14, not a priority**

*Asked on 2026-12-14: "if in future we want to go towards microservices, say exactly what changes
are needed, and whether besides the webhook we should also go to Kafka — give a precise plan."
Recorded the same day as **not a priority**: nothing here starts ahead of §62 or of anything a
plant is waiting for. It does not reverse §14; it is the order in which §14's «modular monolith
instead», §48's outbox and §19's N instances would be done if the conditions below ever arrive.*

## The answer, in two lines

- **A split into microservices is still declined for this system** (§14), and the numbers have
  moved further against it since: 767 Java files, about 115,000 lines, 4,147 tests, one maintainer,
  one plant, one Windows host, no public internet and no infrastructure team. What would change the
  answer is in «What would make it worth starting» below.
- **Kafka: yes as a second, optional transport beside the webhook — never instead of it, and never
  the only path** (§48 «Kafka, honestly»). The webhook stays the default because it needs nothing
  installed in an air-gapped plant and its guard, signing and retries are already built.

## Why the split still does not fit (the facts, refreshed)

| Fact | Why it resists a service boundary |
|---|---|
| An offline sync is one transaction per batch — sheet, entries, attachments, a row lock on `log_sheet_entries` | across services it becomes a saga with compensation, in the part of the system where a lost write is lost field data |
| Unit scope is a recursive CTE joined into the query (`AssetUnitScopeSql`) | there is no JOIN over HTTP; materialising ids in Java already broke at 5,000 assets (AGENTS.md #124) |
| Reports read every table together | a database per service turns each report into a project of its own |
| One host, one `pg_dump`, one restore drill (backup.md) | N services means N backups whose consistency with each other is somebody's job |
| One maintainer | services solve a *team* problem — several teams releasing independently |

## A known debt this section also records

Since V71 there are **two outboxes with two delivery machineries**: `alarm_webhook_deliveries`
(V17/V21, alarms.md §7) and `need_action_requests` (V71, outbound-requests.md). They share the
attempt limit (`alarm.webhook.max_attempts`), the SSRF guard and `SignedWebhookPost`, but each has
its own claim loop, backoff and panel. §48 already said there must end up being one delivery
machinery; phase 2 below is where that happens. It is worth doing before a third producer is added.

## The plan — five phases, each worth having on its own, each reversible

| # | Phase | Size | Start when |
|---|---|---|---|
| 1 | Modular monolith | 10–15 days, no migration | useful at any time; the cheapest insurance |
| 2 | One event outbox for everything (§48) | 7–10 days, one migration | the first consumer of events, or before a third outbox, or before phase 5 |
| 3 | More than one instance (§19) | 8–12 days | a requirement for high availability or more load |
| 4 | Kafka as an optional transport | 3–5 days, plus the broker's operation | the organisation runs a broker, or ≥ 3 consumers want the same stream |
| 5 | Extract a service where it has a reason | 15–25 days for the first | several teams, several sites, or one part needing its own release cadence |

### Phase 1 — a modular monolith

- **Packages by business module, not by technical layer.** Today everything sits under `service/`
  (107 classes), `web/` and `repository/`, so a feature boundary never forms on its own. Modules:
  `logsheet` (templates, generation, filling, sync), `forms`, `alarms`, `maintenance` (needs,
  asset conditions), `assets` (hierarchy, classes, parameters), `identity` (users, roles, scope,
  devices), `reference` (lookup lists), `storage` (attachments, reference documents, `BlobStore`),
  `integration` (`/integration/v1/**`, alarm webhooks, requests to other systems), `reports`.
- **Every table has one owning module.** Another module reads through the owner's public service,
  never its repository. `reports` is the one exception, read-only, and the reason it is the second
  extraction candidate rather than the first.
- **Between modules, in-process events** — `ApplicationEventPublisher` with
  `@TransactionalEventListener` (three uses today). «A round completed» publishes an event instead
  of calling alarm evaluation directly.
- **A test that fails the build** when a dependency points the wrong way — **built (2026-12-26)**:
  `PackageBoundariesTest` holds today's borders, including «never another module's repository» for
  the three modules that have a package of their own. What is left of this phase is moving the
  older code into modules, one at a time, each with its line in that test.
- **Docs:** architecture.md gains the module table and the allowed dependency direction; AGENTS.md
  the rule «never read another module's repository».

### Phase 2 — one outbox for every event (§48, unchanged in substance)

- `outbound_events` — the event's UUID, type, the subject's business key, server time, payload,
  schema version — written **in the transaction of the change it describes**.
- Subscriptions instead of destinations: a transport, an address, event types and filters; one
  delivery row per (event, subscription), so one receiver down never holds back another.
- The alarm webhook and the requests to other systems move onto that one delivery machinery.
  `need_action_requests` keeps its own table, because a request has an answer, an `externalId` and
  a later status; what it gives up is its own claim loop.
- A CloudEvents-shaped envelope (`id`, `type` such as `logsheet.completed.v1`, `source`, `time`,
  `subject`, `dataVersion`, `data`), business identifiers only, never a database id.
- First events: `logsheet.completed`, `logsheet.approved`, `logsheet.expired`, `alarm.raised`,
  `alarm.cleared`, `need.raised`, `need.closed`, `form.submitted`.
- Replay of a time range to one subscription; bounded retention of delivered rows.
- Docs: a new `docs/events.md` (the contract), schema.md, query.md, jobs.md, security.md,
  alarms.md, outbound-requests.md.

### Phase 3 — more than one instance (§19, in §19h's order)

1. One shared store — **done** (`app.storage.type=s3`, §63).
2. The `api` (N replicas) / `worker` (one: schedulers and the importer) split, by
   `app.scheduler.enabled` and `app.import.worker.enabled` — which also removes §19a, the import
   recovery that deletes another instance's running file.
3. Spring Session on JDBC for the panel; the login throttle in the database rather than a map
   (today five pods mean twenty-five guesses instead of five).
4. `forward-headers-strategy`, connection-pool arithmetic, JSON logs to stdout.
5. Migrations written expand-then-contract, because old and new code are live together during a
   rollout.

The mobile side needs nothing: the JWT carries only *who*, sessions are in `api_sessions`.

### Phase 4 — Kafka as an optional transport

- A second transport behind the phase-2 interface, writing the same envelope; the message key is
  the `subject`, so order holds per asset or per round.
- `spring-kafka`, **off by default**; the application boots and works with no broker configured.
- A broker that does not answer means events wait in the outbox — never lost, never a round that
  fails to complete.
- TLS and SASL, credentials as deployment secrets, topic ACLs on the broker side.
- **The «ارتباط با سامانه‌های دیگر» buttons stay HTTP.** A button that issues a work order wants an
  answer now — the work-order number. Kafka is right for «something happened» and wrong for
  «create this and tell me its number»; over Kafka the number could only come back on a reply
  topic or through the status endpoint (integration-api.md §18).
- **Declined again: change-data-capture (Debezium)** — every internal column would become a public
  contract (§48).

### Phase 5 — extracting a service, only where it has a reason

| Order | Candidate | Why it is cheap |
|---|---|---|
| 1 | **Integration hub** — the delivery engine (HTTP, Kafka), `/integration/v1/**`, the outbound buttons' sending | already asynchronous, reads the outbox, talks to the rest only through events and an API |
| 2 | **Reports / BI** — read-only on a replica, over report views (§75) | writes nothing |
| 3 | **Files** | already behind `BlobStore` and S3 |
| never | log sheets, sync, attachments, alarm evaluation, unit scope | they share one transaction; cutting them loses field data |

Each extracted service needs its own schema and database user, a versioned contract,
service-to-service authentication (a service token or mTLS), OpenTelemetry with one correlation id
across services, a gateway so the PWA and the panel keep one origin and one CSP, a coordinated
backup, and a container runtime — which the single Windows host with WinSW does not provide today.

## What would make it worth starting

- **Phase 1:** any time the code feels tangled; it is a refactor, not a commitment.
- **Phase 2:** a first system that wants events with a date, or a third producer about to get its
  own outbox.
- **Phase 3:** a requirement that the panel or the sync survives one host going down.
- **Phase 4:** an organisational Kafka with a team behind it, or three or more consumers.
- **Phase 5:** a second team, a second plant on the same installation, or one part that must ship
  on its own schedule.

---

# 70. Soft delete for log sheets and form filings — **declined (2026-12-19), checked again 2026-12-29 with the same answer; of three small gaps the first two are built (2026-12-31, V86)**

*Asked 2026-12-18: «we have two important entities, forms and log sheets. For deleting them, is a
soft delete right, or is voiding enough?»*

**Voiding is enough, and a soft delete would make the system worse.** A round or a filing is a
record that something was observed, by someone, at a time. The question an auditor, a report or an
integrator asks of a wrong one is «what happened to it», not «pretend it never existed».

- **What exists already is the soft delete, under a better name.** A form filing has `VOIDED`
  (with a reason when the form requires approval, and `UNVOID`); a log sheet has its void and
  cancellation paths with the device's voided submission kept (V14–V15). Each keeps who, when and
  why in an action log, and is reversible where reversal makes sense.
- **A `deleted_at` column is a predicate every query must remember.** There are hundreds of
  queries over these two tables — lists, the inbox, reports, the asset card, alarms, needs, the
  integration API, the Excel files. One forgotten `AND deleted_at IS NULL` is a deleted round in a
  KPI or a deleted permit answering «معتبر». A status is already filtered everywhere, because every
  query already branches on it.
- **An integration pull must see the removal.** `window=UPDATED` delivers a `VOIDED` filing, so
  the receiving system can retract it. A row that silently stops matching is never retracted.
- **A hard delete would take the evidence with it.** *(Corrected 2026-12-29: this said that every foreign
  key into these rows is `RESTRICT`. It is not.)* Eleven keys into `log_sheets` and six into
  `form_submissions` are `ON DELETE CASCADE`: the readings, revisions, action log, attachment rows, void
  submissions and excuses go without a word. The alarm links become `NULL`. Only maintenance needs and the
  lookups of a permit (`form_verification_checks`, `form_verification_uses`) refuse. What protects a
  round today is that no server code deletes one, not the database.

**What really deletes, and stays as it is:** a never-submitted draft discarded by its author; the
wipe of a revoked device (V28); deactivating a person (never deleting their work).

**What would make a delete necessary, and what to build then:** a legal duty to erase personal data
(build *anonymisation* of the person fields on the filing and its revisions, keeping the record),
or a retention period after which old field data must go (build a dated purge that exports first
and runs per table in the order of its foreign keys, with `query.md` blocks). Neither is a soft
delete.

## Checked again, 2026-12-29

*Asked: «is a soft delete for log sheets and forms the right thing, what is the plan, and what is the standard?»*

**What the standards ask for** is what a status with a history gives, and not what a `deleted_at` gives. Neither text
binds this plant; they are the usual yardsticks for field records.

| Source | What it asks | Here |
|---|---|---|
| [21 CFR 11.10(e)](https://www.ecfr.gov/current/title-21/chapter-I/subchapter-A/part-11/subpart-B/section-11.10), the strictest common rule for electronic records | time-stamped trails of who created, changed or deleted; a change must not obscure what was recorded before | the action logs, the revisions and `audit_log` |
| ISO 15489-1, records management, by the terms in the [UN Archives glossary](https://archives.un.org/en/node/240) (the standard itself was not read) | a record stays complete and unaltered; destroying it is a *disposition*, decided by a retention rule | voiding keeps it whole; there is no retention rule yet |

**What each kind of record needs**, and what it has:

| | Way out | State |
|---|---|---|
| A round raised by mistake, not started | cancel, with a reason | built (reason required since 2026-12-22) |
| A completed round that is wrong | void, restorable | built; **the reason is optional** |
| A submitted or approved filing that is wrong | void, or return to the filer | built; the reason is required only when the form requires approval |
| A draft filing nobody submitted | its author deletes it | built; a real delete, written to `audit_log` |
| A template, form or asset no longer used | switch it off | built |
| Years-old records | a dated purge by a retention rule | not built, no rule exists |

**The gaps, in order of value.** They are the plan; a `deleted_at` column is not part of it.

1. **A reason for every void.** On the operational database all 21 voided rounds have none: the record says who and when,
   and never why, which is the first question about it. `voidSubmitted` refuses a blank reason, as `cancel` already does,
   and `review` refuses it for every form, not only `REQUIRED` ones; both dialogs mark the box as required. Old rows
   stay as they are and read «بدون دلیل ثبت‌شده». No migration. Restoring stays optional.
2. **The database refuses a real delete.** A `BEFORE DELETE` trigger on `log_sheets` refuses every row, and one on
   `form_submissions` every row that is not a `DRAFT`, unless the transaction says `SET LOCAL app.record_purge = 'on'`;
   a statement trigger does the same for `TRUNCATE`. It stops an accident by an administrator's SQL or by later code, not somebody who
   means it. One migration; the tests that clean up with `DELETE` need the setting, which is most of the work.
3. **«ابطال‌شده» and «لغوشده» out of the way.** If what bothers people is that such rows fill the list, that is a display matter:
   «همه» becomes «جاری» without them, the pills with their own rows stay, and the Excel file follows the page as always. Only
   if users ask; a hidden row is also a row somebody will report as lost.
4. **Retention, when the organisation has a rule.** First a written decision per kind of record: how many years, and who
   approves. Then a purge that is off by default, shows a count first, never takes a record an open alarm, need or
   permit still names, exports before it deletes, removes the files from the store, and leaves a line of what went and by whose decision.

**Order:** 1 now, it is small and closes a real hole in the record. 2 with the next migration. 3 and 4 only when asked for.
**Done means**, for 1 and 2: a void without a reason is refused in the panel and by request, for a round and for both kinds of
form; an already voided record still opens, prints and restores; `DELETE` in `psql` on a round and on a submitted filing fails
with a clear sentence; a draft's discard and the full suite still pass. `log-sheets.md`, `forms.md`, `schema.md` and
`query.md` change with it.

### Gap 1 in code — **built 2026-12-31**, gap 2 with it (V86)

*Built as written below. Gap 2 is `refuse_record_delete()` ([schema.md](schema.md#record-delete-guard)). Gaps 3 and 4 wait until somebody asks.*

Cancelling a round («لغو کار») has asked for its reason since 2026-12-22. This is the same rule for voiding («ابطال»), written once
instead of a fourth time: today `cancel`, `LogSheetVoidAcceptanceService.requireReason` and `FormSubmissionService.review` each have
their own copy, and `normalizeComment` exists twice.

| File | Change |
|---|---|
| `domain/ActionReason` (new, pure, no Spring) | `optional(String raw, int max)` trims, answers `null` for blank, refuses what is too long; `required(String raw, int max, String refusal)` also refuses blank. Tabs, new lines, zero-width characters and no-break spaces alone are blank |
| `LogSheetAssignmentService` | `voidSubmitted` starts with `required(…, "A reason is required to void a log sheet.")`, before the row is locked, like `cancel`. **The three-argument overload is removed**, so no later code can void without being asked for one. `cancel` and the optional comments use `ActionReason`; `normalizeComment` goes |
| `FormSubmissionService` | in `review`, `VOID` needs a reason under every approval policy («A reason is required to void a form filing.»); `REOPEN` stays as it is, required only under `REQUIRED`. Its `normalizeComment` goes too |
| `LogSheetVoidAcceptanceService` | uses `ActionReason`, same sentence as today |
| `ui/ErrorTranslator` | the two new sentences: «برای ابطال لاگ‌شیت، نوشتن دلیل لازم است.» and «برای ابطال ارسال فرم، نوشتن دلیل لازم است.» |
| `log-sheet-detail.html`, `form-submission-detail.html` | `voidModal`: `required`, the star and the help text of `cancelModal`; the filing's box no longer depends on `approvalRequired`. In both histories a `VOID` with no comment reads «بدون دلیل ثبت‌شده» |

- **The service decides, the page only helps.** `@RequestParam(required = false)` stays on both handlers: a missing
  parameter must give the Persian sentence, not a bare 400.
- **The lengths stay different**, 1,000 for a round and 2,000 for a filing, as their columns are. They are the `max` argument.
- **Nothing for the database or the tablet.** No migration and no `NOT NULL`: old rows have no reason, and every other action
  may still go without one. The tablet voids nothing, and what a tablet *sends* to a round that is already over is a void
  submission, another thing: it must never be refused for a missing sentence.
- **No new package or library.** `domain` is the right home because both services use it and it needs neither of them.

**Tests that say the opposite today** and are rewritten, not deleted: `voidWithoutAnExplanationStillSucceedsAndLeavesTheCommentNull`
(`LogSheetVoidAndNotesIntegrationTest`), `aBlankCommentIsStoredAsNullAndStillPerformsTheAction`
(`LogSheetAssignmentServiceTest`; its rule moves to `approve`, where a comment is still optional). `FormReviewIntegrationTest` voids an
approved filing with `null` to see the state refused and has to pass a reason. The callers of the removed overload in
`AlarmIntegrationTest`, `AssetStatusIntegrationTest`, `LogSheetApprovalIntegrationTest` and the two classes above get one too.
**New:** `ActionReasonTest`; a blank void changes neither state, history nor alarm queue, for a round and for a filing under each of the
three policies; both dialogs live in the browser, and the same POST without the field.

---

# 71. Updating the APK in place, without uninstalling — **not built; the steps recorded 2026-12-19**

*Asked 2026-12-18: «the PWA updates itself, but the APK has to be uninstalled and installed again.
Can a new APK install over the old one and keep the user's data?»*

**Yes — Android installs an update in place, keeping the app's data (IndexedDB included), when
three things hold:** the same `applicationId` (`com.hnp.mfdcs`, unchanged), **the same signing
certificate**, and a `versionCode` not lower than the installed one. The fleet uninstalls today
only because of the second: builds are signed with each machine's *debug* key, so two builds from
two machines are two different apps to Android. The PWA's `docs/apk.md` («Migrating to a signed
release build» and §10) has the reasoning and the procedure; this entry is the decision and the
order.

1. **One release keystore, created once**, 4096-bit RSA, valid 30 years, kept outside the
   repository in two backed-up places with its password in the organisation's password manager.
   Losing it means no tablet can ever be updated in place again.
2. **Gradle signs `release` from a gitignored `keystore.properties`**; `scripts/build-apk.mjs`
   already refuses an unsigned release.
3. **`versionCode` increases with every build** — today it is the constant `1`. Derive it from the
   build (a date-based number such as `yyMMddHH` fits in an int until 2099), and keep `versionName`
   human. The panel already records the build each tablet reports (V52), which makes a stale tablet
   visible.
4. **One last uninstall round**, because switching from the debug key is itself a signature change.
   Do it while every tablet has synced (the device page shows each tablet's undelivered count).
5. **From then on an update is «install over»** from a USB stick, a file share or an MDM. The web
   assets are inside the APK, so a web change still needs a new APK — but no longer a wipe.

**Risk to watch:** an update must never ship a Dexie schema step that cannot read the previous
version's data; that is already the PWA's rule for the browser delivery, which has always updated
in place.

---

# 72. A device clock set wrongly or on purpose — what can be detected, and where — **the wrong clock is built (V81, 2026-12-26); the native plugin is not**

*Asked 2026-12-18: «how can tampering with the device clock be detected; what are the options?» and
2026-12-19: «is your answer also effective for the PWA?»*

**What runs today, on both deliveries.** Four layers, none of which trusts the device clock alone:

| Layer | What it catches | Where |
|---|---|---|
| The measured server clock | the app keeps `server − device` from every contact and dates work by `serverNow()`, so a wrong clock with a known offset does no harm | PWA `serverClock.ts` |
| The floor | `serverNow()` never answers earlier than the server time last seen, so a clock **set back** after the last sync cannot date work before it — across restarts, because the floor is persisted | the same |
| The warning and the list (V81) | a clock behind the last contact by more than five minutes — what a flat battery leaves — is named on every page of the app; the work recorded meanwhile is delivered, marked, and listed at «اختلاف ساعت تبلت‌ها» | PWA `ClockNotice.tsx`, [reports.md](reports.md#clock-reports) |
| The server's check (B-17) | a completion or observation time in the server's future is refused or replaced by the server's time | backend, every write path |

**What they cannot catch:** a clock set back by *less* than the time since the last sync, after the
app was restarted. Example: synced at 08:00, offline, at 11:00 the operator sets the clock to 09:30
and fills the 09:00 round «on time». Nothing in a browser can tell 09:30 from 11:00 after a
restart: `performance.now()` is monotonic only while the page lives, and the web platform has no
boot counter, no time-since-boot and no «time changed» event.

**The complete answer needs the APK**, through a small native plugin:

- `SystemClock.elapsedRealtime()` (time since boot, cannot be set by the user) and
  `Settings.Global.BOOT_COUNT`, stored with each server-time sample. While the boot count is
  unchanged, `server time then + elapsed since` is the true time without any network: a wall
  clock that disagrees by more than a tolerance has been changed.
- `Settings.Global.AUTO_TIME` (whether automatic time is on) and the `ACTION_TIME_CHANGED`
  broadcast, recorded as events.
- Each reading then carries `clockState` — `TRUSTED` (agrees with the elapsed estimate), `ESTIMATED`
  (rebooted since the last sync: the floor only) or `CONTRADICTED` — and the elapsed-based time
  beside the device time. The server keeps both, uses the estimate when it is trusted, and the
  reports and the panel flag `CONTRADICTED` rounds for review instead of refusing them, because a
  refused round is lost work and the evidence is circumstantial.

**For the browser PWA, partly.** Two cheap additions work there too and are worth building with the
APK plugin: (1) while the page is open, compare `Date.now()` with `performance.timeOrigin +
performance.now()` every few seconds and record a jump of more than a minute as a clock change
(caught only if the app was open when it happened); (2) mark every reading made since a restart
without a server contact as `ESTIMATED`. Neither closes the gap above; only the native counters do.
So the answer to «is it effective for the PWA» is: **the floor and the server's check are, and
protect against the clock set back past the last sync or forward into the future; detecting a
small change made after a restart is not possible in a browser.** Where that matters, the plant
runs the APK.

**Not built, and not recommended now (2026-12-26):** the native plugin and `clockState` on the wire. A flat battery, the frequent
case, resets the native counters as well (`BOOT_COUNT` changes), so the plugin adds nothing to V81 there; it would only settle a
small deliberate change. It needs a new APK on every tablet. Worth it if such changes are ever suspected.


---

<a id="otp-oidc"></a>

# 73. Signing in with a one-time code — **built per user (V82, 2026-12-26)** — or with the organisation's identity provider (OIDC) — **not built**

Two different things that are often named together. **OTP** adds a second proof to the sign-in this system already has.
**OIDC** (OpenID Connect) hands the sign-in to another server, which may ask for its own second factor. A plant with an
identity provider wants the second and then needs little of the first.

## What exists today, and what both must fit

- **One password check for both doors.** The panel's form and `POST /api/auth/login` go through
  `AppAuthenticationProvider`: a local BCrypt hash, Active Directory over LDAP, or both, per user
  (`UserAuthType` `LOCAL` / `ACTIVE_DIRECTORY` / `HYBRID`). `LoginAttemptService` throttles by username
  and address.
- **Accounts are made here.** A directory answers «is this password right», never «may this person in»:
  roles, units and activation are this system's.
- **The panel has a session, the tablet has a JWT** with a row in `api_sessions`, so it can be revoked.
- **A tablet works for days without the server.** Sign-in needs the server and always will; nothing that
  asks for a code or a redirect may appear while the tablet is offline, or an operator is locked out in
  the middle of a round. The offline lock (V28, V55) already sends them back to an online sign-in.
- **Tablets are shared**, some operators have no phone in the plant, and in some areas none may be
  carried.
- **There is no public internet.** Whatever sends a message to a phone is a system on the plant's own
  network, or one it can reach; this application never talks to an SMS or mail service itself.
- **A phone number and an e-mail address are optional**, and unique when given. Active Directory is asked for neither.
- With **device enrolment** on (V13), a sign-in from a tablet already needs something you have: that
  tablet's non-extractable key.

## Phase 1 — a one-time code sent through a webhook — **built (V82)**

What it does and the receiver's contract are in [sign-in-code.md](sign-in-code.md). Decided differently from the proposal
that stood here, by the owner on 2026-12-26 unless said:

| Proposed | Built |
|---|---|
| Chosen per role | A tick per user, given only to somebody with a phone number or an e-mail address |
| The code in a field of its own | The finished text only, written by an administrator, in a fixed body: `phone`, `content`, `email`, `personnelCode`, `type` |
| A signed request | One header, name and value. The receiver is an existing message service |
| A table of pending codes, hashed | In memory only (ours): nothing to clean and nothing to read at rest; a restart means signing in again |
| An account without a phone or e-mail refused at sign-in | It cannot be ticked, so the case does not arise |
| — | Switching the setting off lets everybody in with the password and keeps the ticks |

Left: a shared store if there is ever [more than one instance](#19-running-more-than-one-instance--kubernetes-or-any-n-node-deployment), and a rule that requires the
code of a whole role.

*Weighed and set aside:* a time-based code from an authenticator app (TOTP, RFC 6238). It needs no message and works with the
receiver down, but every person must set up an app and keep recovery codes. It stays the fallback if no receiver can be offered.

## Phase 2 — sign-in through the organisation's identity provider (OIDC)

For a plant that runs AD FS, Keycloak or similar **on its own network**.

- **Panel first.** Authorization code flow with PKCE through Spring Security's OAuth2 client
  (`spring-boot-starter-oauth2-client`, a new dependency), beside the form, with a button on the login
  page. Issuer, client id and secret are settings of the installation, in the example file.
- **The account must exist here already**, linked by the provider's `iss` + `sub`, first matched on one
  claim chosen by the administrator (personnel code or username) and only when exactly one active user
  has it. **Never create an account, and never take a role or a unit from a token** — the rule Active
  Directory follows today. Not by e-mail: the one held here (V82) is typed by hand and proves nothing.
- **Local sign-in stays** for at least one administrator. With the provider down nobody else gets into the
  panel, and somebody must.
- **Sign-out and removal.** Signing out here ends this session, and optionally the provider's. An account
  disabled at the provider stays signed in here until its session ends, so the switch that counts remains
  «غیرفعال» in this panel; provider-initiated logout can follow if the provider supports it.
- **CSP.** The redirect to the provider is a navigation, which `default-src 'self'` allows. The panel's
  `form-action 'self'` also covers redirects after a form is submitted in Chromium, so the button is a
  plain link and the policy stays as it is.

**The tablet is a separate step, and the backend leads it** (corrected 2026-12-23: the first version made
this look harder than it is). The tablet asks its own server how to sign in, and that server does the
OIDC work; the tablet holds no client secret and no provider token.

1. The tablet asks the backend and gets either «username and password», as today, or a start address.
2. It opens that address; the backend redirects to the provider with PKCE and `prompt=login`.
3. The person types the password **on the provider's page**. This is the difference from today: with a
   local or Active Directory account the tablet hands the password to the backend, which checks it. In
   OIDC neither of them may see it, so a page of the provider has to open.
4. The provider returns to the **backend**, which checks the answer, finds the `users` row and hands the app
   a one-time, short-lived ticket.
5. The app exchanges the ticket for the **same JWT and `api_sessions` row** as now. Sync, revocation, the
   offline lock, device enrolment and wipe do not change.

What is left to the tablet:

- **Out of the APK and back.** The app's files are inside the APK, so it opens the system browser and
  returns through an address registered in `AndroidManifest.xml`, which has none today. The ticket is
  bound to the app that started the sign-in, because another app can claim the same address. Delivered by
  a browser, this is an ordinary redirect.
- **A shared tablet.** The provider's cookie may remember the previous operator; `prompt=login` asks for
  the password every time, and whether the plant's provider honours it has to be tried.
- **The network.** The tablet itself must reach the provider and trust its certificate, not only the
  backend.

*Weighed and declined:* the backend passing the typed password on to the provider (the resource owner
password grant). It would need no page at all, but the OAuth security guidance forbids it (RFC 9700), OAuth
2.1 drops it, and it does not work with a second factor.

**Size:** the panel medium; the tablet medium once the panel's part exists, plus a test on a real tablet.

## What not to do

- Not a code on every offline unlock, and no check that needs a network after a session has started.
- Not a WebAuthn or fingerprint factor as part of this ([§33](#33-a-fingerprint-field--declined) says why
  a fingerprint proves only «somebody enrolled on this device»). A security key for administrators
  would be a separate proposal.
- Not a second identity: whatever the door, it ends at a row of `users`, or attribution and scope break.

## What would start it, and what the owner decides

An identity provider on the plant network and a rule that people sign in only there. To decide: which provider, and which
claim names a person.

**Done means**: an unknown or doubly matched person refused without revealing which, and a provider that is down; `security.md`,
`schema.md`, `query.md`, `deployment.md`, the example file and both READMEs updated; and an operator's offline round unaffected in
a live run with it switched on.

---

<a id="print-formats"></a>

# 74. Printing a form or a log sheet in its own format — **built (V78, 2026-12-23)**

**How it works today is [printing.md](printing.md); this section keeps the reasons.** Decided differently while building:

1. **No format, no button.** Layer 1 was to appear on every record without setup. The owner asked that a form with nothing defined
   show nothing, so the standard page is itself a format an administrator adds.
2. **A round without a template has formats too**, one set shared by all of them.
3. **Several Word templates per owner**, not one, chosen from a drop-down.
4. **The files are in the database**, not in the file store's namespaces: small, administrative, saved and backed up with
   their row.
5. **No Word library.** The template is read and written with the JDK's zip and XML, so a part that holds no
   marker is written back byte for byte; XWPF rewrote parts it did not need to.

**Photographs of the tablet in a Word file — built 2026-12-24** (`imageio-webp`; [printing.md](printing.md) «Limits»).
*Declined:* storing JPEG on the tablet instead. It makes every photograph larger to send and to keep, and does nothing
for those already stored.

A server-made PDF stays out.

*Asked as: a printed format for the forms, and perhaps each kind of form or each log-sheet template has
its own.* Two layers. One **standard print page** that every form and round has without any setup, and a
**Word template** an administrator uploads for a kind of form or round whose paper form is prescribed.

Decided by the owner: a format per form and per log-sheet template. The rest below is the proposed design.

## What exists today

- **There is no print format.** No stylesheet has a print rule and no page has a print button. Printing a
  detail page from the browser prints the panel around it.
- **What a print must show is already frozen.** A filing keeps `field_definitions_snapshot`,
  `layout_snapshot` and `form_data`; a round keeps its field, override, sheet-field and layout snapshots.
  A print reads those and never today's definition.
- **One place turns an answer into text:** `AnswerText`, shared by the filing export and the parameter
  report. A print must use it, or the paper and the Excel file will disagree. It writes a signature as
  «امضا» and media as a count; a print needs the pictures themselves, so that part is new.
- **Files have one path** ([§63](#one-storage-path)), with a namespace for each kind of file.
- **Writing `.docx` needs no new dependency.** `poi-ooxml` is here for Excel, and its Word half (XWPF) and
  the schema classes for tables, rows and right-to-left runs are in the jars we ship (checked 2026-12-23).
- **The tablet has nothing to print with.** This is a panel feature and needs the server.

## Layer 1 — the standard print page

`GET /form-submissions/{id}/print` and `GET /log-sheets/{id}/print`: a page without the panel's chrome,
opened in a new tab, printed or saved as PDF by the browser.

| Part | Content |
|---|---|
| Header, repeated on every page | logo, organisation name, title, document code and its revision, filing or round number, date |
| Particulars | unit, person, filed / completed / approved at, all Jalali in the plant's zone |
| Body of a filing | the fields in their frozen order with instruction blocks between them; a line group as a table whose heading repeats on each page |
| Body of a round | the round's own questions, then one table per asset class, because classes have different parameters. A value outside its band is marked by a sign as well as a colour: most plant printers are black and white |
| Photographs | scaled, a few to a row; video and audio as a name and a length |
| Signatures | the image, the signer and the time, and «پس از امضا تغییر کرده» when the check says so |
| Footer | the approver, who printed it and when, page *n* of *m* |

- **A state that is not final is printed across the page:** «پیش‌نویس», «در انتظار تأیید», «ابطال‌شده». A
  void or unapproved permit must not pass for a valid one on paper.
- **Settings.** Logo and organisation name in «تنظیمات»; document code and revision on the form and on the
  template.
- **CSP.** The print button is a file under `/js`, never an inline handler (AGENTS.md §7). The font is the
  bundled Vazirmatn.
- **Page numbers** come from CSS page-margin boxes, which only recent Chromium draws. The plant's browser is
  checked first; without them the browser's own footer is used.

## Layer 2 — a Word template per form and per log-sheet template

The administrator writes the paper form in Word, puts markers where the answers go, and uploads it on the
form's or the template's page. «چاپ» then offers the templates by name beside the standard page, and
answers with a filled `.docx`.

- **Several templates per owner,** each named («نسخهٔ پیمانکار», «نسخهٔ بایگانی»), one the default. With none,
  the standard page is the only choice. A custom round has no template of its own and uses the standard page.
- **Every upload is a version,** and an old filing prints as it did. The version is the one in force when
  the filing was finally submitted (a round: completed); for a filing older than the first version, the
  first. A reopened filing takes the version in force at its next submission. A draft uses the newest.

### The markers — a closed list, not a language

| Marker | Gives |
|---|---|
| `{{temp}}` | the answer to the question whose key is `temp`, as `AnswerText` writes it |
| `{{temp.label}}`, `{{temp.unit}}` | its label and unit, from the frozen definition |
| `{{form.number}}`, `{{form.title}}`, `{{form.unit}}`, `{{form.filedBy}}`, `{{form.filedAt}}`, `{{form.approvedBy}}`, `{{form.status}}` … | what the system knows of a filing; `{{round.…}}` for a round, `{{org.name}}`, `{{print.at}}` |
| `{{kind.is:hot}}` | ☑ when the answer is, or contains, the option `hot`, otherwise ☐ — the tick boxes of a permit |
| `{{photo.image}}`, `{{photo.image:6cm}}` | the pictures of a media or signature field, at that width |
| `{{works.qty}}` in a table row | the column `qty` of the line group `works`; the row is repeated for each line |
| `{{asset.name}}`, `{{asset.code}}` in a table row | the row is repeated for each asset of the round; the other markers in it are that asset's readings |
| `{{assets:Pump}}` in the same row | only the assets of that class; it prints nothing itself |

There are no conditions, sums or expressions. A sum is a calculated field
([§64](#read-only-calculated-plan)), whose value the system keeps and judges.

### Checked at upload, not at the first print

- **A marker that matches nothing is refused,** naming it and the nearest key. A question no marker uses is
  listed as information.
- **Only `.docx`.** A macro file, an embedded object and a link to an outside file or picture are refused: the
  last would make Word fetch an address when a printed form is opened. Size, unpacked size and compression
  ratio are bounded (POI's `ZipSecureFile`).
- **A preview** with the newest filing or with sample values, before the version is made the default.
- **A later change of the form.** A disabled question prints «—». The form's page warns when a template names
  a question the current version no longer has.

### Traps the code must hold

- **Word splits a marker into several runs** as it is typed (`{{te` + `mp}}`). Runs are joined within a
  paragraph before anything is searched, keeping the first run's format.
- **Right to left.** The inserted run keeps the marker's `rtl` and complex-script font settings, or a
  Persian answer appears in the wrong order in a font with no Persian letters. A code or number inside
  Persian text needs its own direction.
- **An answer is text, never markup.** It is written through the document model, a new line becomes a Word
  line break, and characters XML does not allow are dropped. An answer containing `{{…}}` is not read again.
- **Memory.** A round of 50 assets with photographs is the large case: pictures are scaled one at a time, the
  number and total size are capped with a note in the file, and two documents at most are built at once.

### Storage, access and PDF

- `print_templates` (owner `FORM` / `TEMPLATE`, name, default, active) and `print_template_versions` (file key,
  hash, the markers found, uploader, in force from), and a namespace of its own in the blob store. Backup and
  the storage sweep must know it.
- **Printing is reading:** the authority and the scope of the detail page, nothing wider. Uploading belongs to
  whoever may edit the form or the template. A print is written to the audit log: it is a copy that leaves
  the system.
- **PDF from the server is not part of this.** The standard page saves as PDF from the browser and Word saves
  its own. If a plant needs it, LibreOffice runs as a separate process with a time limit and its own profile,
  switched on by a path in the settings and never in the default image, which it would make several times
  larger.

## Order, size and what is left out

1. The standard page for a filing, then for a round. 2. Word templates for forms. 3. Word templates for
rounds (the asset rows). **Size:** 1 small, 2 medium, 3 small once 2 exists. One migration.

Left out until asked for: printing many filings at once, an empty form to fill by hand, printing from the
tablet, a scannable code on the paper (nothing in the backend draws one today).

*Weighed and declined:* JasperReports or BIRT (a designer to learn, and joined Persian letters and
right-to-left tables need work in both); an HTML template typed in the panel (it is code inside our pages,
and the CSP and every later change of the page would depend on it).

## What the owner provides, and done means

One real paper form of each kind that matters, and the document-code rule if there is one.

**Done means:** the owner's own form reproduced and accepted by eye on the plant's printer; tests for a split
marker, a marker that matches nothing, a refused macro and outside link, a reprint after both the form and
the template changed, a void and a draft, a line group and a two-class round, and a user of another unit
refused; `forms.md`, `log-sheets.md`, `schema.md`, `query.md`, `security.md`, `backup.md`, `deployment.md`
and the README updated.

---

<a id="sql-reports"></a>

# 75. Custom reports an administrator writes in SQL and users run — **built (V78, 2026-12-23)**

**How it works today is [sql-reports.md](sql-reports.md); this section keeps the reasons.** Decided differently while building:

1. **Five tables**, with one for the scope of a running report, and the types of the columns a published report reads.
2. **A question whose type changed closes the reports that read it** until their author has looked, beside those that no longer run.
3. **«همهٔ واحدها» can be ticked per report** at the owner's request, with a warning; the default stays each reader's own units.
4. **The plan's cost is not shown.** Rows and seconds of a test run said more than a number in the planner's own unit.
5. **Nine ready examples**, not the 21 of query.md §14, rewritten over the views.

**Left:** a report sent on a schedule, and a report on the tablet; neither was asked for.

*Asked as: custom reports; the administrator builds them and gives them to the users; some need several
joins and different filters.* The administrator here writes SQL (confirmed by the owner). This replaces the
recommendation of §45, which preferred an outside BI tool; its safety rules stay and are made precise here.

**Why in the panel and not Metabase or Superset.** The reports are run by users who may see only their own
units. In Metabase, limiting rows per user is a paid feature; Superset has it, but as rules kept a second time
outside this system. Neither knows our units, roles or accounts, and Metabase's users report no Jalali date
picker. A BI tool can still be added later for a few plant-wide managers, on the same views.

**A tick-box report builder is not planned:** it would serve somebody who does not write SQL, and there is
nobody in that position today.

## How it is used

1. The administrator writes a query, with a list of the available tables and columns beside the editor.
2. The panel finds the parameters (`:from`, `:to`, `:class`) and asks for a label and a kind for each.
3. A test run shows the rows, the time taken and the plan's cost, **as the administrator or as a chosen
   unit**, so a report that would be empty or wrong for a supervisor is seen before it is published.
4. The administrator picks the roles that see it, and publishes.
5. A user opens it under «گزارش‌ها», sets the filters and gets a table, a simple chart, an Excel file or the
   print layout of [§74](#print-formats).

```sql
SELECT a.name AS "تجهیز", a.unit_name AS "واحد",
       count(DISTINCT al.id) AS "تعداد آلارم", count(DISTINCT n.id) AS "نیاز باز"
FROM report.assets a
LEFT JOIN report.alarms al ON al.asset_id = a.id AND al.raised_at >= :from AND al.raised_at < :to
LEFT JOIN report.maintenance_needs n ON n.asset_id = a.id AND n.is_open
WHERE (:class IS NULL OR a.class_name = :class)
GROUP BY a.id, a.name, a.unit_name
ORDER BY 3 DESC
```

**Parameter kinds:** date (a Jalali picker), text, number, yes/no, unit, asset, person, class, form, template,
a fixed list, and a list filled by a second query. Each is required or optional and may have a default. The
last day a user picks is included: `:to` is bound to the midnight after it. `:current_user_id` is filled by the
server and never asked.

## The views — schema `report`

The query sees only views, never a base table. They leave out password and key hashes, secrets, sessions,
devices, national codes and phone numbers, and the lookup lists, which may hold personal data.

| View | One row per |
|---|---|
| `units`, `assets`, `people` (id, name, unit; nothing private) | unit, asset, person |
| `rounds`, `readings` | round; asset, parameter and round (key, label, unit, number, text, severity) |
| `class_<id>` | asset and round, with **one column per parameter** of that class |
| `filings` | filing of any form: number, form, unit, person, times, status, validity |
| `form_<id>` | filing of that form, with **one column per question** |
| `form_<id>__<group>` | line of that line group, with the filing's id |
| `alarms`, `maintenance_needs`, `asset_conditions` | as named |

- **Answers are JSON today;** the per-form and per-class views are what makes a join bearable. The editor lists
  them by the form's title and puts the exact name into the query on a click.
- **A column is named by the question's key**, which is an identity that is never reused, and shows the label in
  the list. A disabled question keeps its column, so a report over last year still works. A key whose type
  changed between versions becomes text.
- **Types.** A number that cannot be read becomes `NULL`, never an error that stops the report. A lookup and an
  asset give the text and a second column with the code or the id. A date and time is a real timestamp. A
  calculated field gives its number. Media gives a count.
- **Time.** Times are stored as milliseconds. A view offers `raised_at` for reading and `raised_ms` for speed,
  because a condition on the converted time does not use the index on the stored one. The editor's plan shows
  which happened. An index on the expression is possible and waits for a measurement.
- **Jalali.** A timestamp column is shown in Jalali by the page and the file. Grouping by month needs it inside
  the query, so the schema has `report.jalali_date(…)` and `report.jalali_month(…)` («1405/10»), held equal to
  `DateUtils` by a test.

### The application builds the views; a migration does not

A view blocks a change to a column it reads (`cannot alter type of a column used by a view or rule`, tried on
PostgreSQL 18.7), so a view made by Flyway would stop a later migration on a server that has it. The schema holds
nothing of its own. It is therefore **dropped before pending migrations and rebuilt at start**, and one form's
views are rebuilt when that form is published. The base definitions live in the code, tested against the
migrated schema.

## Safety — four layers

1. **A database role that can only read the views.** `offline_first_report`, created once by whoever installs, as
   the application's own role may not create roles. Without its connection settings the feature is off and its
   page says what is missing. The restore procedure must create the role before the dump is loaded.
2. **Its own small pool** (two connections). A full pool answers «گزارش دیگری در حال اجراست» at once instead of
   queueing. A tablet's sync never waits for a report.
3. **Every run** is one `SELECT` or `WITH`, in a read-only transaction, with a time limit (15 s, adjustable),
   parameters bound by the driver and never joined into the text, a row limit for the page and
   `excel.export.max-rows` for the file, read in pieces.
4. **The unit scope is applied by the views**, from the same `visibleUnitIds()` as every page, whether or not the
   author thought of it. With no scope set a view gives **no rows**, not all of them.

**How the scope reaches the database matters.** The obvious way, a session setting such as `app.unit_ids`, does
not hold: a `SELECT` may call `set_config` and widen it, also in a read-only transaction (tried on 18.7: three rows
became nine). So the setting carries only a **random token for this run**; the units are in a table the report
role cannot read, and the views ask for them through a function that runs with its owner's rights. A changed token
matches nothing and gives no rows.

Each view follows the rule of its own page, not one rule for all: a filing by its subject unit, a round by its
responsible unit, a maintenance need by its `operational_unit_id`, an asset and its condition by location, an alarm
as `AlarmService` decides ([hierarchy.md](hierarchy.md), [security.md](security.md)). So the example above shows a
supervisor their own assets with only the alarms and needs their pages show, and the count may be lower than the
plant's. **A test per view compares its rows with that page's
for a plant-wide, a unit-scoped and a unit-less user.**

## What is stored, and who may

- `custom_reports` (title, description, category, state draft / published / withdrawn), `custom_report_versions`
  (query, parameters, columns, chart; any earlier one can be made current again), `custom_report_roles`, and
  `custom_report_runs` (who, when, which filters, rows, time, how it ended), kept as long as the audit log.
- **Writing and publishing is ADMIN's**, by a permission of its own that is not derived for any other role: the
  author chooses what everybody else sees, and a wrong formula is a wrong decision about a plant. **Running**
  needs the page's permission and one of the report's roles.
- A report that shows people's names or a personal answer says so on its publishing page. The unit scope limits
  units, not columns.

## Keeping a report true

- **After a form or a class is changed and after an upgrade**, every published report is planned again without
  being run. One that no longer plans, or names a question now disabled, is marked «نیازمند بررسی» for the
  administrator, and its users see a message instead of a database error.
- **The formulas already decided.** The editor's help repeats the rules people get wrong: what counts as completed,
  which clock a number follows, that a cancelled round is no failure ([reports.md](reports.md)). The 21 reports of
  [query.md §14](query.md) become ready-made examples to copy, rewritten over the views.

## Traps the code must hold

- An optional parameter bound as an untyped null is refused (`could not determine data type of parameter`): each
  is bound with the type of its kind.
- `::` casts and a `:` inside a text are not parameters.
- Two tables joined to one asset multiply each other's rows, as alarms and needs do above; the example counts
  `DISTINCT`, and the help says why.
- A database error is shown to the author with its position, and to a user only as «گزارش اجرا نشد».
- A leading `=`, `+`, `-` or `@` in a text cell is written to the Excel file as text, never as a formula.

## Order, size and done means

1. The role, the pool, the scope token and the fixed views. 2. The per-form and per-class views. 3. The editor,
versions, test run and roles. 4. The user's page: filters, table, Excel, print. 5. The simple chart, the check
after a change, the examples. **Size:** large; one migration for the four tables, one manual step at
installation. Before 2 is accepted, a view of a form with many questions is measured on representative data and
the numbers go to `performance.md`.

**The owner provides** the two or three reports needed most, and they are the acceptance test.

**Done means:** those reports built by the administrator without help; tests for the scope of every view, a changed
token, a missing scope, a second statement, a write, a base table, a report over its time limit while a tablet
syncs, a disabled question, and a form published while a report runs; a later migration altering a column a view
reads; `security.md`, `schema.md`, `query.md`, `reports.md`, `deployment.md`, `backup.md`, `performance.md`, the
example file and the README updated.

---

<a id="connected-form"></a>
# 76. Data from other systems: on a form, on an asset, and back again — **not built; designed 2026-12-27, extended the same day**

*Raised as: an operator scans the QR code on a stock item. The item is not in this system, it is in the warehouse system.
The server asks the warehouse's web service for it, the operator adds their own data, both are stored as one filing, and
later the supervisor or the operator presses «ارسال به انبار». Then, the same day: an asset's own information may live in
another system too and should be shown; with a connection it comes at once, without one the code is only scanned and put
right later, and it must be possible to say whether a connection is required. Many systems will need this.*

So this is **one building block with several uses**, not a warehouse feature. Nothing in it may be written for one system.

| Use | Example | What is kept |
|---|---|---|
| **U1 — an item scanned on a form** | stock item, gas cylinder, tool, contractor's card | a copy in the filing |
| **U2 — an asset chosen on a form** | the pump picked in the form's asset field: its contract, warranty, last overhaul | a copy in the filing |
| **U3 — an asset looked at, on a round or in the panel** | «اطلاعات از CMMS» beside the asset card: maker, serial, open work orders, last calibration | nothing; it is only shown |
| **U4 — the filing sent back** | «ارسال به انبار» | the request and its answer |

U3 with a **list** of rows (work orders, trend) is what [§65](#external-asset-history) designed. It becomes a use of this
block instead of a second connector: see «What changes in §65» below.

## The scenarios, end to end

**A. Warehouse, with a connection.** The operator opens «شمارش کالا» and scans `ITM-4471`. The tablet sends the code to
**our** server, our server asks the warehouse, and the tablet shows name «بلبرینگ 6205», unit «عدد», stock 40, shelf A-12.
The operator types the count, takes a photograph and submits. The filing holds the code, the item's data as it was then,
when and from where it was read, and the operator's answers. In the panel somebody presses «ارسال به انبار» and sees «در
صف», then «ارسال شد» with the warehouse's document number, or the error and «تلاش دوباره».

**B. Warehouse, without a connection.** The same scan. The tablet writes «کد ثبت شد؛ اطلاعات پس از اتصال دریافت می‌شود»,
the operator counts and submits. After the sync the server asks the warehouse and completes the filing, marked «در زمان ثبت
دیده نشده». If the code does not exist there, the filing appears under «استعلام‌های ناموفق», somebody corrects the code with
a reason, and the server asks again. Until then «ارسال به انبار» is refused, with that reason.

**C. A form where a guess is dangerous.** On «تحویل سیلندر گاز» the field is set to «فقط آنلاین». Without an answer from the
other system the operator can save a draft but not submit, and the form says so **when it opens**, not at the end.

**D. An asset on a round.** The operator opens pump P-101A. Under the asset card, «اطلاعات از CMMS» has a button; pressed,
it shows serial, maker, warranty and the last three work orders, with «از CMMS، ساعت ۱۰:۴۲». Offline the section says it
needs a connection, or shows the copy that came with the round, if that system was set up for it (phase D below).

## The three connection modes

Set **per use** (this field on this form, this section on this class), because the same warehouse query may be essential on
one form and a convenience on another.

| Mode | Online | Offline, or our server not reachable | Other system down | Final submit |
|---|---|---|---|---|
| **«آنلاین در صورت امکان»** (default) | asked at the scan, shown at once | only the code is kept; the server asks after the sync | the code is kept, asked again later | always allowed |
| **«فقط آنلاین»** | asked at the scan, shown at once | scanning keeps the code in the draft; a clear notice | the same notice, with «تلاش دوباره» | only with an answer the operator saw |
| **«فقط اسکن، دریافت بعد از ارسال»** | not asked on the tablet | the same | not noticed | always allowed |

- **«Online» means that our server answered this request**, never what the browser believes about the network. The tablet
  tries, waits at most 7 seconds, and then follows the mode. A tablet with Wi-Fi and a dead server is offline here.
- «فقط آنلاین» stops the **final submit**, never the work: the draft, its photographs and the code are saved on the tablet
  and synced as today. When the connection returns the tablet asks for the code by itself; the operator looks at the answer
  and submits. The server checks the same rule, so an altered app cannot skip it.
- «فقط اسکن» is for a slow system, for a form filled quickly item after item, or for data the operator must **not** see
  while counting (a blind count). In that case the values are also not sent to the tablet later.
- Changing the mode applies to new filings; a draft keeps the mode it started with, as it keeps its fields.
- **U3 has no mode to choose at first.** It is shown online on demand and stores nothing, so nothing has to be put right
  later. The offline copy is phase D.

**When the operator must see the data offline**, none of the three helps, because nothing has been asked yet. If the data
is a list that changes slowly (items, contractors, tools), the answer exists: a reference list ([§31](schema.md#4b-reference-data--lookup-lists)) with
its lease on the tablet, today filled by Excel. Filling one from a query on a schedule is phase E.

## Putting it right later

A filing that arrives with only a code is complete as field work and incomplete as a record. What happens to it:

1. The server queues the question when it accepts the **final submit** and asks outside any transaction: at once,
   then after 1, 5, 15 and 60 minutes, then hourly for 24 hours. The hours are a setting of the query. A draft is never
   written to from behind: the tablet that holds it asks by itself when it is connected.
2. **Found:** the values are written into that one field, under the filing's row lock, with a line in its history. The
   answers of the operator are not touched. The tablet receives it with the filing's next refresh.
3. **Not found, or the code is malformed:** no more attempts, because asking again cannot help. State `NOT_FOUND`.
4. **No answer after the last attempt:** state `UNAVAILABLE`. «دریافت دوباره» in the panel starts again, for one filing or
   for everything waiting for one system after a long outage.
5. **The correction.** «استعلام‌ها» in the panel lists what waits and what failed, with filters by system, form and unit, a
   count in the sidebar and an Excel file. A person with the new permission «اصلاح کد استعلام» enters the right code and a
   reason; the original code stays in the history and on the page. Or the filing is reopened to its operator, as today,
   when only the person who stood there can know.
6. **Approval** is allowed or refused while a field is open, by one setting per field: «تأیید فقط بعد از تکمیل اطلاعات»
   (on by default for a form whose approval policy is `REQUIRED`). Sending (U4) is always refused while a field it uses is
   not `FOUND`.

**A signature.** The hash a signature carries covers the answers. For an external field it covers the code always, and the
values only when `seenByOperator` is true: that flag is fixed when the filing is submitted. A value written later therefore
never makes a signature look broken, and a value the signer saw cannot change unnoticed.

## What exists and what does not

| Needed | Today |
|---|---|
| A registered system with an address, encrypted credential, fixed headers and signature | ✅ `outbound_targets` (V71, V72), `OutboundCredentialPolicy`, `APP_OUTBOUND_SECRETS_KEY` |
| Protection against an address inside the network that nobody approved | ✅ `AlarmWebhookTargetPolicy` and `app.alarm.webhook.allowed-hosts`, checked before every request |
| A body in the other system's own keys, with formats and a preview | ✅ `OutboundActionDefinition.BodyRow` over the closed `OutboundCatalogue` |
| Sending outside the transaction, retries, one request once, the answer's number and link | ✅ `need_action_requests`, `NeedActionDelivery`, `SignedWebhookPost` |
| Reading a QR code, a barcode or a tag into a form field; choosing an asset in a form | ✅ |
| «Kept as a raw code offline, identified by the server after the sync» | ✅ for our own assets: `AssetValues` with `AWAITING` and `RESOLVED`. The same idea is used here |
| Asking another system a question and using the answer | ❌ nothing calls out to **read**; every call today is a POST whose answer is only a number and a link |
| A form field, or a section on an asset, that shows another system's data | ❌ |
| A button on a form filing | ❌ `outbound_actions.subject` allows `MAINTENANCE_NEED` only |

## Decisions, with the reason

1. **Only our server talks to the other system.** The tablet never has its address or its key, the plant's network needs
   one opening instead of one per tablet, and who may see what stays our rule.
2. **The server writes the fetched data, never the tablet.** What a tablet claims about an item is ignored; the stamp comes
   from the row the server stored when it asked. Otherwise anybody could file an invented stock.
3. **In a filing the data is a copy with a time.** The filing is evidence of what was known. It is not refreshed later;
   asking again on a draft replaces it and moves the time. On an asset (U3) it is never a copy, always today's answer.
4. **Field work is never lost to another system's fault.** The strictest mode delays the submit, not the saving.
5. **Sending is a second step, not part of the submit.** A submit succeeds or fails on our rules alone.
6. **One press, one document.** Every retry repeats one id in `X-Event-Id`; while a request is open or accepted a second
   press is refused. The receiver must refuse a repeated id too, because an answer can be lost after it did the work. This
   is agreed with each team in writing.
7. **Nothing is undone in the other system.** Voiding or reopening a filing that was sent says so and names the document
   number. A corrected filing is a new request that names the earlier one (`previousRequestId`).
8. **Closed lists, no scripts.** An address with named slots, JSON pointers for the answer, mapped rows for a body: no
   template language, no expression, and one query never feeds another. SOAP, or an answer that needs several calls, gets a
   small adapter on the organisation's side, the rule of §48 and §66 too.
9. **What came from another system always says so**: its name and the time, on every screen, file and print.

## Built for many systems

What makes the tenth system as easy as the first:

- **Three layers, each reusable.** *System* (address, credential, limits, owner) → *query* (one question and its named
  outputs) → *use* (this form field, this class's section, with its mode). Ten forms may use one query; a changed address is
  one edit.
- **Everything is configuration.** A new REST and JSON system needs no release and no migration. «کپی» on a query and on a
  system; an export file without secrets, to carry a definition from the test installation to production.
- **A query is a draft until its test succeeded.** Publishing makes a numbered version; a change makes a new draft. Uses
  follow the published version, filings keep the labels and types they were filed with. A query or system in use cannot be
  deleted, only switched off, and the page lists where it is used before that.
- **Systems do not harm each other.** Limits, queue share, retry clock and breaker are per system. A dead CMMS does not
  slow the warehouse, and neither slows a sync: queries have their own small pool of threads.
- **A page for the state of each system:** last success, answer time, failures in the last day, what waits, whether the
  breaker is open, and «آزمایش اتصال». The administrator hears of an outage from this page rather than from the field.
- **Switching a system off** makes U1 and U2 behave as «system down», says «این سامانه موقتاً غیرفعال است», and hides U3.
- **An environment label**, «آزمایشی» or «عملیاتی», shown wherever the system's data is, so a test address left in
  production is seen.

Examples, to check the block against real cases before it is built:

| System | Question | Use | Mode that fits |
|---|---|---|---|
| Warehouse | item by code, in a warehouse | U1, U4 | online if possible; blind count: scan only |
| CMMS | asset record; open work orders | U2, U3 | online if possible; the section on demand |
| Laboratory | result by sample number | U1 | scan only, results come later anyway |
| Calibration | instrument by serial: valid until | U1 | online required: an expired instrument must not be used |
| Contractor access, HSE | person by card number: training valid | U1 | online required |
| Historian | last value of a tag | U3 | on demand |
| Contracts, warranty | asset by code | U2, U3 | online if possible |

## The query — «استعلام»

Defined under «ارتباط با سامانه‌های دیگر», ADMIN by default. It names a system and holds:

- **the request:** `GET` or `POST`, a fixed path with named slots. A value is URL-encoded and may land only in a path
  segment, a query value or a body key: never in the host, never in a header. A value that is `.`, `..` or contains a control
  character is refused;
- **its inputs**, at most 4. One is the key. The others come from a closed list: another answer of the same form (which
  warehouse), the filing's unit code, the user's personnel code, a constant. A missing required input asks nothing and says
  what is missing;
- **how an asset becomes a key** (U2, U3): the asset's code, its tag, or a table `external_asset_refs (system, asset, ref)`
  filled by Excel, because another system often numbers equipment differently. An asset with no reference shows «برای این
  تجهیز در CMMS شناسه‌ای ثبت نشده»;
- **what a valid code looks like:** a pattern from a closed list, 1–100 characters, and what to cut from a QR that holds
  more than the code (a prefix, or the part after the last `/`), so a wrong label is refused without a call;
- **the shape of the answer:** `RECORD`, one item with at most 20 named outputs; or `LIST`, at most 50 rows of them, for U3
  only. Each output has a key, a Persian label, a type (`text`, `number`, `date`, `yes/no`), a unit and a JSON pointer. A
  value of the wrong type is shown as missing, never guessed;
- **«not found»:** status 404, or a pointer that is empty or has a given value;
- **«آزمایش»:** enter a code, see the outputs and the time taken, nothing stored. A pasted sample offers its pointers, as
  the button form already does.

**Bounds.** Connect 2 s, answer 5 s, 256 KB, a text of 500 characters, no redirects, 4 calls at once to one system (a
setting, 1–10); after 5 failures in a row the system is left alone for 30 s and the tablet is told at once. An answer may be
reused for 60 seconds, 0 turns it off, never across queries. One user may ask 30 times a minute. The call runs with **no
database transaction open**: a slow system must not hold connections the sync needs.

## On a form — U1 and U2

**The field, «اطلاعات از سامانهٔ دیگر» (`external`).** It names one query, where the key comes from (its own scan box, or the
form's asset field), the outputs to show, the mode, whether a typed code is allowed beside a scan, and the approval setting.
First as a header field; inside a line group in phase C.

```json
{ "type": "external", "code": "ITM-4471", "state": "FOUND", "capture": "QR",
  "lookupId": "5b0c…", "source": "انبار مرکزی", "fetchedAt": 1798357200000, "seenByOperator": true,
  "values": [ { "key": "name", "label": "نام کالا", "type": "TEXT", "value": "بلبرینگ 6205" },
              { "key": "stock", "label": "موجودی", "type": "NUMBER", "unit": "عدد", "value": 40 } ] }
```

Label, type and unit stand beside each value, as a reference list's label stands beside its code: an old filing reads the
same after the query was changed or switched off.

| `state` | Meaning | On the tablet |
|---|---|---|
| `PENDING` | only the code is known; the server will ask | «اطلاعات پس از اتصال دریافت می‌شود» |
| `FOUND` | answered | the values, «از انبار مرکزی، ساعت …» |
| `NOT_FOUND` | the other system does not know the code | «کالایی با این کد پیدا نشد» with «اسکن دوباره» |
| `UNAVAILABLE` | no answer after every attempt | «سامانهٔ انبار پاسخ نداد» |

- **A changed key empties the values.** Scanning another item, or changing the asset or the warehouse, puts the field back to
  `PENDING` in the same step; values of one item never stand beside the code of another. An answer that arrives for the
  earlier code is dropped, on the tablet and on the server.
- **A value from the server wins** over the tablet's copy of that field, and only that field; it is no conflict of the
  operator's answers and never counts as unsent work.
- An external value can be shown and exported, and can be an input of a query. In the first version it is not an operand of
  a calculated field, has no band and raises no alarm: numbers of another system are not our measurements.

**Storage.** `external_queries` and `external_query_versions`; `external_lookups`, one row per question: query and version,
code, user, form or asset, state, outputs, duration, HTTP status, time, next attempt. The filing's value is stamped from
that row in `FormSubmissionService.applyAnswers`, beside `lookupAnswerService.stamp`; an unchanged value is left alone, so a
resend cannot renew the time. The other system's raw answer is not kept. Rows no filing names are deleted after 30 days.

**Endpoints.** `POST /api/forms/{id}/fields/{key}/external` with the code, granted with the right to file that form (the
server checks the form, the unit and that the field exists, as the asset search does), and its twin for the panel's filing
page. The answer names the lookup; the submit sends that id back and the server takes the values from its own row, if it was
asked by the same user for the same field and code.

**An app that does not know the type** must not start the form: `external-v1` on `X-Client-Features`, the way `layout-v1`
works. Work already on such a tablet is still accepted, and its code is asked for by the server.

## On an asset — U3

- **Where:** a section under the asset card on the tablet's fill page, on the panel's fill, detail and asset pages, and
  beside the asset field of a form. One section per use, titled with the system's name.
- **For which assets:** chosen classes, or all; at most 5 sections on one asset.
- **On demand:** nothing is asked when a page opens, a round is generated or a bundle is built. A round of 51 assets must
  not become 51 calls. An option «باز شدن خودکار» asks when the section itself is scrolled to, for one asset at a time.
- **Access:** the round must be visible to the caller **and name the asset**, exactly as for «سوابق بیشتر»; in the panel the
  asset's own rule. On the tablet a third pair joins V83's two: the switch «نمایش اطلاعات سامانه‌های دیگر در تبلت» and
  `CAP:TABLET_EXTERNAL_INFO` ([security.md](security.md#tablet-visibility)). The endpoint refuses, the page does not only hide.
- **Nothing is stored** in the round, its bundle, IndexedDB or our database. The log keeps who asked about which asset, when,
  the state and the duration, not the content.
- **It judges nothing.** It is not a reading, does not change the condition, and raises no alarm or need. A person who sees
  «گارانتی تمام شده» acts through the buttons that exist.
- `GET /api/log-sheets/{id}/assets/{assetId}/external/{useId}?cursor=` and its twin for the panel.

**What changes in §65.** Its decision that the server is the only caller, its access rule, its bounds and «nothing stored»
stay. Three things move here: its table of sources becomes the registered systems of V71; its fixed v1 contract becomes one
way to answer a `LIST` query (an adapter that already speaks it needs only pointers); and its refusal of a mapping is
narrowed to what it was about, a mapping **language**. Pointers to a closed list of outputs came with V71, are tested on the
page, and compute nothing.

## Sending the filing — U4

**Sending is built, on every kind of record: [§86](#filing-buttons)** (V89, 2026-12-31). What is written below about it is the plan.
**U3 as a button** («مشاهده کالاهای مرتبط» beside an asset, in the panel and on the tablet) is one kind of the general button decided on 2026-12-31, and the part of it **not built**: [§86, «One button for every kind of record»](#general-button).

- `outbound_actions.subject` also allows `FORM_SUBMISSION`, with the form it belongs to, the states it is offered in
  (submitted, approved), and **who may press it**: the filer, whoever may approve, or both, always inside their unit scope
  and with one new permission. A button with no form cannot be saved.
- The catalogue gains the filing: id, number, form code and title, unit, filer, approver, the times, `answers.<key>` for each
  question, and `external.<field>.<output>`, `.code`, `.fetchedAt`. A row naming a question that was removed is shown as
  broken on the button's page and refuses the press. Photographs go as addresses for the integration API (V69), never bytes.
- One table and one delivery: `need_action_requests` gets `form_submission_id`, `need_id` becomes nullable, a CHECK keeps
  exactly one, and a second partial unique index keeps one open request per button and filing. `NeedActionDelivery` is made
  to ask an owner for the names it writes; a second outbox would mean two sets of retry rules.
- The body is built and stored **at the press**, from the frozen answers. A retry sends the same bytes.
- The filing's page has the buttons, the state and every attempt. The list has a filter «ارسال‌نشده به …», because the common
  question at the end of a day is what was forgotten.
- A later state from the other system comes through the integration API, as for a need (`integration-api.md` §18).

## Phases

| | What ships | Needs a new app |
|---|---|---|
| **A1** | systems for reading, queries with test and versions, the state page; the form field (U1) with its three modes, the later resolution, «استعلام‌ها» and the correction | yes |
| **A2** | the asset as the key (U2), `external_asset_refs` with its Excel, the section on an asset (U3), `RECORD` and `LIST`, the third V83 pair | yes |
| **B** | sending a filing (U4) | no |
| **C** | the field inside a line group, so one filing holds many items; the send button on the tablet, online only; sending automatically after approval, off unless chosen | yes |
| **D** | an offline copy for U3: a worker asks for the assets of rounds that are due, at a slow pace and into a table with an expiry, and the bundle carries what is there with its time. Only for systems switched to it, and only if the other team accepts the load | yes |
| **E** | a query that fills a reference list on a schedule, for data that must be searchable offline. It reuses the import's preview, threshold and «deactivate, never delete» | no |

A1 comes first because it carries the block and its hardest rules. A2 is small after it. B can follow either. Automatic
sending is late on purpose: it removes the person who would notice a wrong mapping. The risk is medium and almost all of it
is in A1: a new kind of field crosses every surface below.

## Where a new field type has to be handled

The definition editor, the draft and final checks, the tablet's form, history and offline store, the panel's filing and
detail pages, the revisions, the signature's hash, Excel, the print markers, `ReportViewFactory`, the integration API and its
guide. Each gets a test that a filing with the field is shown and exported in all four states; the type is refused where it
is not offered.

## What can go wrong

| Case | What must happen |
|---|---|
| The other system is slow or down | The operator waits at most 7 s, once, then follows the mode; rounds and sync are not touched |
| The tablet loses the connection between the scan and the answer | The code is kept as `PENDING`; the server's lookup row is found by the submit or ignored |
| Fifty tablets reconnect after a day offline, thousands of codes | The queue asks at the system's own limit, newest filings first; the same code within the reuse time is asked once |
| The code is typed or printed wrongly | `NOT_FOUND`, corrected in the panel or by a new scan; the original stays |
| The item changed between the scan and the later question | Accepted: the time and «در زمان ثبت دیده نشده» say so |
| The same filing arrives twice from the tablet | One filing, one lookup stamp, no second send |
| A filing is voided while its question waits | The question is dropped |
| The query was changed while drafts are out | The draft keeps its labels and mode; the question uses the published version, and an output it no longer has is shown as missing |
| Our server stops between the call and the answer of a send | The request goes again with the same id; the receiver refuses the repeat |
| The credential is refused (401, 403) | No retry; an error on the system's state page |
| Two people correct one code | The second is told, under the filing's row lock |
| The answer contains text that looks like HTML or a formula | Shown escaped; written to Excel as text |

## Security and privacy

The code is input from a label anybody can print: it is checked, encoded, and never part of the host. The server's list of
allowed hosts applies to reading as it does to sending. The credential is written, never shown again and never logged; the
log has the query's name, the state and the duration, not the values. The other system decides nothing here: what it returns
is text to show, never a permission, an address to call or a state to set. A link in an answer is shown only for an allowed
host. If a query returns personal data, the chosen outputs are all that is ever stored, and whoever may read the filing may
read them; a query marked «اطلاعات شخصی» is offered for «فقط آنلاین» only and is not cached.

## Needed from each system's team, before its first query

1. REST with JSON, or SOAP. With SOAP, who writes and runs the adapter.
2. A real request and answer for «one item by its code», including «not found» and an error; for U4, for «record this».
3. How we identify ourselves, and a **test environment** with test data.
4. Exactly what the QR code or tag contains; for an asset, which number identifies it on their side.
5. How many questions a minute they accept, and when they are down for maintenance.
6. For U4: whether a repeated `X-Event-Id` is refused, and what number comes back for a recorded document.
7. Whether any of the data is personal or confidential.

Without 2 and 3 only the general part can be built, and it would be tested against our own idea of the other system.

## Done means

**A1:** a real item from the test environment is scanned on a tablet in each of the three modes, online, offline, and with
the other system stopped; the filing is right in the panel, Excel, print and the integration API; a wrong code is corrected
with its history; a stopped, slow, oversized and lying test server each give the sentence above and no lost work; a sync runs
at its usual speed while the other system hangs; a second system is added **without a release**, which is the proof that the
block is general. **A2:** an asset with and without a reference, a list and a record, and V83's matrix (switch and role, on
and off) for the third pair, by request as well as on the page. **B:** the count arrives once, under a stop of our server in
the middle, a lost answer and a double press; a refused credential, a reopened and a voided filing are covered. Each phase
has one migration and updates `forms.md`, `log-sheets.md`, `security.md`, `schema.md`, `query.md`, `jobs.md`,
`integration-api.md`, `outbound-requests.md` and the README, and the tablet's documents.

## The build, in code — proposed 2026-12-29

A proposal for whoever builds it, checked against the code of that day. **Three corrections came out of that check** and are already
in the text above: the server asks later only for a **submitted** filing (a write to a draft moves `updated_at`, and the tablet's
next save of that draft is then refused as a conflict); each stored value carries its own label and type; and the systems
table needs an address for reading, because `outbound_targets.url` is the full address of one POST.

### Packages

```
connection/                 how this server calls another one; knows no alarm, need or form
  TargetPolicy              today service/alarm/AlarmWebhookTargetPolicy, moved, same properties
  OutgoingHttp              the client, no redirects, the bounded read with its deadline; GET and POST
domain/
  ExternalValues            the stored answer: its shape, parsing, display. Beside AssetValues and LookupValues
external/                   the block of this section
  domain/                   ExternalState, ConnectionMode, QueryShape, QueryDefinition, RequestPath, KeyRule,
                            AnswerReader, RetryPlan: pure, no Spring, no database
  entity/                   ExternalQuery, ExternalQueryVersion, ExternalLookup; A2: ExternalAssetRef
  repository/               one per entity, and ExternalLookupQueue (claim with a lease)
  service/                  ExternalQueries        define, test, publish, copy, switch off
                            ExternalCaller         one question, one Outcome; never inside a transaction
                            SystemGate             calls at once and the breaker, per system, in memory
                            ExternalFieldAsk       the tablet's and the panel's question, with its access rule
                            ExternalAnswerStamp    the filing's value from our own row, beside LookupAnswerService
                            ExternalFieldRules     may this filing be submitted, approved, sent
                            ExternalResolver       the worker for what waits
                            ExternalCorrections    a wrong code put right by a person
                            FilingValueWriter      an interface; see «Who writes into a filing»
controller/ExternalLookupApiController
web/external/               ExternalQueryWebController, ExternalLookupWebController («استعلام‌ها»)
```

- **`connection` comes first, as its own commit that changes nothing.** Alarms, need requests and the sign-in code already
  send through `SignedWebhookPost`, and reading would be the fourth user. The bounded read with a deadline is what keeps one stalled
  receiver from holding a thread for ever (R-58), so it must not be copied. `SignedWebhookPost` stays, with only the
  signature and its headers, on top of `OutgoingHttp`. The property names stay `app.alarm.webhook.*`: renaming them breaks
  installed `.env` files for nothing.
- **`ExternalValues` is in `domain` and not in the module**, because validation, the signature's hash, the page, Excel, print and
  the integration API all read a stored answer and may not depend on the module that fetched it. A filing stays readable with
  every query switched off.
- **The module asks `service/outbound` through one new class**, `OutboundConnections.forReading(targetId)`: base address,
  ready headers, name, environment, limits. It never sees the credential's table or the cipher.
- `PackageBoundariesTest` gains: `external/repository` is used by `external` alone, and `connection` uses nothing of `service`,
  `web`, `controller` or a module. `JpaRepositoriesConfig` names the new repositories.
- **No new library.** `java.net.http`, Jackson's `JsonPointer`, `Semaphore` and `ThreadPoolExecutor` are enough; a resilience or an HTTP
  library would bring its own settings for what `SystemGate` does in one small class. The tablet needs none either.

### Who writes into a filing

The worker finds the answer, but `form_submissions` belongs to the form services, which already use this module to stamp. To
keep that from becoming a circle the module declares what it needs and the form side implements it:

```java
public interface FilingValueWriter {
    /** Puts the answer into the one field, if the filing is still submitted or approved and still holds this code. */
    boolean write(long submissionId, String fieldKey, UUID lookupId, Map<String, Object> value);
}
```

`service/FilingExternalValues` implements it: lock the row, check the state and the code, replace that one value, move `updated_at`
with `nextUpdate`, write one line to the action log. It does **not** touch `last_saved_by`, the needs or the parameter readings, and writes no revision:
nothing a person answered was replaced. A correction by a person does write a revision, with its reason in the action log.

### One question, end to end

| Step | Class | Transaction |
|---|---|---|
| The tablet sends the code; is the caller allowed to file this form, and is this field a query? | `ExternalFieldAsk` | short, read only |
| The code is cleaned and checked; the same question within the reuse time is answered from its row | `KeyRule`, `ExternalFieldAsk` | the same |
| A place among the system's calls, waiting 1 s at most, and the breaker | `SystemGate` | **none** |
| The call, and the outputs read by pointer and type | `ExternalCaller`, `OutgoingHttp`, `AnswerReader` | **none** |
| The row is stored; its id goes back with the outputs | `ExternalFieldAsk` | short |
| The filing arrives with that id | `ExternalAnswerStamp` in `applyAnswers`, before the signature | the filing's own |
| «فقط آنلاین» without an answer is refused | `ExternalFieldRules`, called by `submitFinalInternal` | the same |
| What is still `PENDING` is queued, the worker is nudged after the commit | `ExternalResolver` | the same, then none |

`spring.jpa.open-in-view` is off, so a controller that has left its service holds no connection while it waits for the other system.

**The worker** follows `NeedActionDelivery`: rows claimed with `FOR UPDATE SKIP LOCKED` and a lease, the call with nothing open, the
result in a transaction of its own; the scheduler only nudges. Its threads are its own, `app.external.workers`
(2), so a hanging system delays neither alarms nor the need requests. Each pass takes a bounded number per system, or one system
with ten thousand waiting codes would keep the others out. `RetryPlan` is a pure function of the attempts and the age. Voiding or
reopening a filing empties `next_attempt_at`; submitting or restoring it queues again.

### The definition and the stored value

`QueryDefinition` is a record read whole from JSON and validated in its constructor, the way `OutboundActionDefinition` is: what the
page would refuse, a stored row cannot hold either. A publish needs a test of exactly this definition (`tested_at`, emptied
by every change).

```json
{ "method": "GET", "path": "/items/{code}?warehouse={warehouse}",
  "key": { "pattern": "LETTERS_DIGITS_DASH", "maxLength": 40, "cut": { "kind": "AFTER_LAST", "text": "/" } },
  "inputs": [ { "slot": "warehouse", "from": "ANSWER", "field": "warehouse", "required": true } ],
  "shape": "RECORD",
  "outputs": [ { "key": "name", "label": "نام کالا", "type": "TEXT", "pointer": "/data/title" },
               { "key": "stock", "label": "موجودی", "type": "NUMBER", "unit": "عدد", "pointer": "/data/qty" } ],
  "notFound": { "status": [404], "pointer": "/data", "emptyMeansNotFound": true } }
```

A form's field keeps `validation.external = { queryId, keyFrom, mode, typedAllowed, holdApproval, shown[] }`. It goes through
`FieldValidationSupport.build` like every other setting, or an edit of the field drops it.

### Tables

A1 and B were run on 2026-12-29 on an empty PostgreSQL 18 after V1–V84; they are a draft, not a migration.

```sql
-- A1. The next free migration.
ALTER TABLE outbound_targets
    ALTER COLUMN url DROP NOT NULL,                              -- a system that is only read has none
    ADD COLUMN read_base_url       VARCHAR(500),                 -- a query's path is added to this
    ADD COLUMN read_max_concurrent SMALLINT    NOT NULL DEFAULT 4,
    ADD COLUMN environment         VARCHAR(12) NOT NULL DEFAULT 'PRODUCTION',
    ADD CONSTRAINT ck_outbound_targets_some_url   CHECK (url IS NOT NULL OR read_base_url IS NOT NULL),
    ADD CONSTRAINT ck_outbound_targets_read_url   CHECK (read_base_url ~* '^https?://'),
    ADD CONSTRAINT ck_outbound_targets_concurrent CHECK (read_max_concurrent BETWEEN 1 AND 10),
    ADD CONSTRAINT ck_outbound_targets_env        CHECK (environment IN ('TEST', 'PRODUCTION'));

CREATE TABLE external_queries (
    id                 BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    title              VARCHAR(100) NOT NULL CHECK (length(btrim(title)) > 0),
    target_id          BIGINT       NOT NULL REFERENCES outbound_targets (id) ON DELETE RESTRICT,
    active             BOOLEAN      NOT NULL DEFAULT TRUE,
    personal_data      BOOLEAN      NOT NULL DEFAULT FALSE,
    reuse_seconds      INT          NOT NULL DEFAULT 60 CHECK (reuse_seconds BETWEEN 0 AND 3600),
    retry_hours        INT          NOT NULL DEFAULT 24 CHECK (retry_hours BETWEEN 1 AND 168),
    created_at         BIGINT       NOT NULL,
    created_by_user_id BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    updated_at         BIGINT       NOT NULL
);
CREATE UNIQUE INDEX ux_external_queries_title ON external_queries (lower(title));

-- Read whole and validated whole by QueryDefinition, never queried by a key inside it.
CREATE TABLE external_query_versions (
    id           BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    query_id     BIGINT NOT NULL REFERENCES external_queries (id) ON DELETE RESTRICT,
    version      INT    NOT NULL CHECK (version > 0),
    definition   JSONB  NOT NULL,
    tested_at    BIGINT,                                         -- emptied by every change of the draft
    published_at BIGINT,
    created_at   BIGINT NOT NULL,
    CONSTRAINT ux_external_query_versions UNIQUE (query_id, version),
    CONSTRAINT ck_external_query_versions_tested CHECK (published_at IS NULL OR tested_at IS NOT NULL)
);
CREATE UNIQUE INDEX ux_external_query_versions_draft ON external_query_versions (query_id) WHERE published_at IS NULL;

-- One question: the proof of what the other system said, and the queue of what is still to be asked.
CREATE TABLE external_lookups (
    id                 UUID         PRIMARY KEY,
    query_version_id   BIGINT       NOT NULL REFERENCES external_query_versions (id) ON DELETE RESTRICT,
    form_definition_id BIGINT       NOT NULL REFERENCES form_definitions (id) ON DELETE CASCADE,
    form_submission_id BIGINT       REFERENCES form_submissions (id) ON DELETE CASCADE,
    field_key          VARCHAR(100) NOT NULL,
    code               VARCHAR(100) NOT NULL,
    inputs             JSONB        NOT NULL DEFAULT '{}'::jsonb,
    state              VARCHAR(12)  NOT NULL CHECK (state IN ('PENDING', 'FOUND', 'NOT_FOUND', 'UNAVAILABLE')),
    outputs            JSONB,
    asked_by_user_id   BIGINT       NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    attempts           INT          NOT NULL DEFAULT 0,
    next_attempt_at    BIGINT,
    http_status        INT,
    duration_ms        INT,
    last_error         VARCHAR(500),
    created_at         BIGINT       NOT NULL,
    answered_at        BIGINT,
    replaced_at        BIGINT,                                   -- another code took its place in the filing
    CONSTRAINT ck_external_lookups_found  CHECK ((state = 'FOUND') = (outputs IS NOT NULL)),
    CONSTRAINT ck_external_lookups_queued CHECK (next_attempt_at IS NULL OR (state = 'PENDING' AND form_submission_id IS NOT NULL))
);
CREATE UNIQUE INDEX ux_external_lookups_field ON external_lookups (form_submission_id, field_key)
    WHERE form_submission_id IS NOT NULL AND replaced_at IS NULL;
CREATE INDEX idx_external_lookups_due    ON external_lookups (next_attempt_at, id) WHERE next_attempt_at IS NOT NULL;
CREATE INDEX idx_external_lookups_open   ON external_lookups (state, created_at DESC)
    WHERE form_submission_id IS NOT NULL AND replaced_at IS NULL AND state <> 'FOUND';
CREATE INDEX idx_external_lookups_unused ON external_lookups (created_at) WHERE form_submission_id IS NULL;
```

```sql
-- B. Its own migration.
ALTER TABLE outbound_actions
    ADD COLUMN form_definition_id BIGINT REFERENCES form_definitions (id) ON DELETE RESTRICT,
    DROP CONSTRAINT ck_outbound_actions_subject,
    ADD CONSTRAINT ck_outbound_actions_subject CHECK (
        (subject = 'MAINTENANCE_NEED' AND form_definition_id IS NULL)
     OR (subject = 'FORM_SUBMISSION'  AND form_definition_id IS NOT NULL));

ALTER TABLE need_action_requests
    ALTER COLUMN need_id DROP NOT NULL,
    ADD COLUMN form_submission_id BIGINT REFERENCES form_submissions (id) ON DELETE CASCADE,
    ADD COLUMN previous_request_id UUID REFERENCES need_action_requests (id) ON DELETE SET NULL,
    ADD CONSTRAINT ck_need_action_requests_one_subject CHECK (num_nonnulls(need_id, form_submission_id) = 1);
CREATE UNIQUE INDEX ux_need_action_requests_open_filing ON need_action_requests (action_id, form_submission_id)
    WHERE exclusive AND state IN ('QUEUED', 'SENT', 'ACCEPTED');
CREATE INDEX idx_need_action_requests_filing ON need_action_requests (form_submission_id, requested_at)
    WHERE form_submission_id IS NOT NULL;
```

A1 also extends the CHECK of `form_submission_action_log` with `EXTERNAL_ANSWERED` and `EXTERNAL_CORRECTED`, and adds its
permissions. `ExternalLookup` joins the types `AuditEntitySupport` leaves out: hourly retries would bury `audit_log`. The two
query entities do not, since what an administrator defines is what that log is for. A query with no published version is not offered to a form.

| Permission | Starts with |
|---|---|
| `GET:/external-queries`, `POST:/external-queries` | the holders of the two `/outbound-actions` ones |
| `GET:/external-lookups` | the holders of `GET:/form-submissions` |
| `POST:/external-lookups/{id}/correct`, `POST:/external-lookups/{id}/retry` | the holders of `POST:/form-submissions/{id}/void`, always inside their unit scope |
| the tablet's question | none new: `GET:/api/forms/{id}` and the right to file that form, as for the asset search |

### The tablet

| File | Content |
|---|---|
| `utils/externalValue.ts` | pure: the shape, the four states, «a changed key empties the values», may this be submitted |
| `services/external/askExternal.ts` | the request with its 7 s, and what each failure means under each mode |
| `components/forms/ExternalFieldInput.tsx` | scan or type, the values with source and time, «تلاش دوباره» |
| `hooks/useExternalRefresh.ts` | asks again for a waiting field of the **open** form when the server is reachable |
| `services/api/client.ts` | `external-v1` in `X-Client-Features` |

No new Dexie version: the value is part of the filing's `formData`. An answer that comes for a code already replaced is dropped by comparing the code, not by timing.
What the server fills in after the submit arrives with the ordinary refresh of the filings, which already takes the server's copy of a delivered filing. For
«فقط اسکن» the values are left out of what `/api` answers, and the stamp keeps them when such a filing comes back.
`KeyRule` runs on both sides, so its cases go into one shared `external-key-vectors.json`, as `field-rule-vectors.json` does today.

### Sending a filing (phase B)

The press, the outbox and the delivery exist and are written for a maintenance need in six classes. They are not copied:

- a new interface `ActionSubject` with what differs: find it with the caller's right to it, may this button be pressed now, its facts for the body, a
  line on its history. `MaintenanceNeedSubject` is today's code moved, `FormFilingSubject` is new. `NeedActionRequestService`,
  `NeedActionDelivery` and `NeedRequestStatusService` ask it instead of a need's repository;
- `OutboundCatalogue` answers its entries per subject, so a need's button cannot name a question of a form;
- first the move with no change of behaviour and today's tests green, then the filing. The table keeps its name: renaming it
  changes `query.md`, the published contract and every installation for a nicer word.

### Order of work, each step shippable

1. `connection`, and the two reading columns of a system with `OutboundConnections`. No visible change.
2. `external/domain` with its tests: the paths, keys, pointers and types are where the mistakes hide, and need no server.
3. Queries in the panel: define, test, publish, the state page. Useful alone to try a team's web service.
4. The field in the panel's filing page: ask, stamp, rules, every surface of «Where a new field type has to be handled».
5. The worker, «استعلام‌ها» and the correction.
6. The tablet, then `external-v1` as the condition for starting such a form.
7. A2, then B.

**Test server.** One small `HttpServer` of the JDK in the tests answers rightly, slowly, with nothing, with 401, with a huge body, with HTML and with a value of
the wrong type; each case of «What can go wrong» names the test that covers it.

---

<a id="login-captcha"></a>
# 77. A captcha at sign-in, on the panel and the tablet, without the internet — **built 2026-12-31 (V86)**

*The behaviour is in [sign-in-code.md](sign-in-code.md#captcha) and [security.md](security.md#login-captcha). What differs from the plan: the choice is on
«امنیت ورود» (`/otp-settings`) and not in «تنظیمات», with its own permission. Not checked: reading the pictures on a real tablet in daylight.*

**Built together with the one-time code's own choice of panel or tablet: [§80](#sign-in-per-channel)**, whose `SignInChannel` and `SignInScope`
replace this section's `CaptchaChannel` and `CaptchaScope`.

*Asked: a captcha that works only when `application.properties` allows it; the settings then say whether the panel, the
tablet, both or neither ask for it; and it must work fully offline.*

## What it is for, and what it is not

Wrong passwords are limited today per name and address (5) and per name (50) for 15 minutes (`LoginAttemptService`). **Nothing
limits one address that tries one common password on a thousand names.** A captcha makes that slow. It does not replace the
limits, and a picture of digits does not stop somebody who runs text recognition on it: it raises the cost, no more.

With device enrolment on, a tablet nobody approved is refused before its password is looked at, so there the captcha adds little.
**Start with the panel only.**

## Two switches

| Where | Value | Meaning |
|---|---|---|
| `application.properties` | `app.login.captcha.enabled=${APP_LOGIN_CAPTCHA_ENABLED:false}` | while `false` nothing is asked anywhere, whatever the panel says |
| «تنظیمات» → «کپچا در ورود» (`login.captcha_scope`) | `NONE` «هیچ‌کدام» (default), `PANEL` «فقط پنل», `TABLET` «فقط تبلت», `BOTH` «هر دو» | who is asked |

While the property is `false` the box in the settings is shown disabled, with the name of the property. **The property is also the way
back in**: if a fault in the captcha keeps everybody out, an administrator of the server sets it to `false` and restarts.

## How it works

1. **The server draws it.** Five digits as a PNG of about 200×70 and 3 KB, in under 2 ms (measured 2026-12-29). Lines of our own shapes, turned
   and bent, with noise; **no font**, because the server image has none (`deploy/Dockerfile` removes `fontconfig`). Drawing shapes
   was tried in `eclipse-temurin:25…jre` with the font packages removed, and works. No library, no outside service.
2. **The answer stays on the server**, in memory like the one-time codes: a random id, the answer, the channel, 2 minutes,
   **one use**, right or wrong. At most 10,000 waiting in all and 200 per address, the oldest dropped first, so asking for pictures cannot fill the
   memory («In code» says why it never refuses). A restart only means a new picture. More than one instance needs a shared store (§19).
3. **It is checked before the password.** A wrong or old answer never reaches the password check: it is no failed attempt, locks
   nobody, and makes no call to the directory. The message is about the picture only.
4. **Asked every time**, not after some wrong passwords: whoever tries each name once never reaches such a count.
5. Persian, Arabic and Latin digits are read alike, as for the one-time code. «تصویر جدید» replaces the picture.
6. **Not asked again** on the one-time code's page, and never for the integration API, whose key is not guessed by hand.

**Panel.** `GET /login/captcha` answers the picture with `no-store`; its id lives in the session of the login page. A filter before
the password filter checks it on `POST /login`. The CSP needs no change (`img-src 'self'`).

**Tablet.** Only an online sign-in asks. An open session, offline work and its delivery know nothing of it.

| Call | Answer |
|---|---|
| `POST /api/auth/captcha` | `{"required":false}`, or `{"required":true,"captchaId","image","validSeconds"}` with the PNG as base64 |
| `POST /api/auth/login` | takes `captchaId` and `captchaAnswer` too. Refusals: `CAPTCHA_REQUIRED`, `CAPTCHA_WRONG` (400, never 401, which an app reads as a wrong password) |

An app that does not name `captcha-v1` on `X-Client-Features` is told to update (409), as for `otp-v1`. **Every tablet is therefore updated
before «تبلت» is chosen**, and the settings page says so. The new path joins `app.http.anonymous-json-paths` and the permitted
paths of the API chain. With enrolment on the order is device, captcha, password.

## Steps

1. **Server:** the generator, the store with its limits, the property (with `app.env.example`), the setting (one `app_settings` row, with the next migration).
2. **Panel:** the login page, the filter, Persian messages.
3. **Tablet:** the call and the box on `LoginPage`, in both repositories.
4. **Tests and documents:** `security.md`, `sign-in-code.md`, `schema.md`, `deployment.md`, the README and the PWA's documents.

Steps 1 and 2 are useful alone; 3 can follow when somebody wants it on tablets.

## Done means

Right, wrong, late, repeated and missing answers, on both channels; all four settings with the property on and off; a wrong
captcha leaves the attempt counters untouched; the store stays bounded under a flood; an older app gets the update message; the
one-time code after a captcha; a sign-in with the internet blocked, in the published server image. A person reads twenty pictures
on a tablet in daylight without a mistake, which is the check that decides how strong the noise may be.

**What it costs people:** one more thing to type at every sign-in, and nobody with poor sight can pass it alone. That is the reason
the setting starts at «هیچ‌کدام».

## In code — proposed 2026-12-29

A module like `otp`, which is the nearest thing to it: everything in memory, one class that knows the rules, thin filters and handlers.

```
captcha/
  domain/   CaptchaChannel (PANEL, TABLET), CaptchaScope (NONE, PANEL, TABLET, BOTH; asks(channel)),
            Captcha (record: id, channel, answer, address, expiresAt)
  image/    DigitShapes (each digit as lines and arcs), CaptchaPainter (answer → PNG bytes)
  service/  CaptchaSettings (the property and the scope: is this channel asked?)
            CaptchaStore (issue, take; the limits), CaptchaGate (what the rest of the application calls),
            CaptchaException (Reason: REQUIRED, WRONG, ENDED)
domain/     TypedDigits (moved out of OtpSignIn.sameCode, now used twice)
security/   PanelLoginCaptcha (configurer and filter, beside PanelSignInCode)
web/        LoginController: GET /login/captcha
controller/ AuthApiController: POST /api/auth/captcha, and one check in login
```

```java
public final class CaptchaGate {                              // a @Service
    boolean isAsked(CaptchaChannel channel);
    IssuedCaptcha issue(CaptchaChannel channel, String address);   // id, PNG, seconds
    void check(CaptchaChannel channel, String id, String typed);   // throws CaptchaException; does nothing when not asked
}
```

- **Only `CaptchaGate` is used from outside.** `PackageBoundariesTest` gains the module; it has no repository. The painter knows nothing
  of sign-in and the store nothing of pictures, so each is tested alone. The store takes a `LongSupplier` clock, as `OtpSignIn` does.
- **No new library**, in either repository: `java.awt` with `-Djava.awt.headless=true` and `ImageIO`. Nothing may name `java.awt.Font` or call `drawString`:
  that is what fails in the server image, and only there. A test reads the classes of `captcha/image` for both, the way `PackageBoundariesTest` reads classes.
- **The setting** is a key of `AppSettingsService` with a default in code, like the others, so a missing row reads «هیچ‌کدام». The row is
  seeded by whichever migration comes next; it needs none of its own. `app.login.captcha.enabled` is declared in
  `application.properties` and `app.env.example` (`DeployEnvExampleTest`).
- **`take` removes the picture before it compares.** Two requests with one answer cannot both pass, and a wrong answer needs a new
  picture.

**The limit per address must not refuse.** An address over its limit loses its own **oldest** picture, and the limit is 200, not 30: at the start of
a shift many tablets come from one address (NAT, or a proxy not listed in `app.security.trusted-proxies`), and refusing would lock
the whole plant out. The 10,000 in all drop the oldest the same way. An entry is under 200 bytes.

### The panel

`PanelLoginCaptcha` adds a filter **before** `UsernamePasswordAuthenticationFilter`, for `POST /login` alone, so after the CSRF check and before
any password. A refusal goes to `PanelSignInCode.failed`, which already puts the exception in the session and returns to `/login?error`; `LoginController`
adds `CaptchaException` to the reasons it says aloud. Like `CodeFilter` it is **not a bean**: Boot registers a filter bean for every
path, which once closed the whole application (`WebSecurityConfig`).

`GET /login/captcha` joins the permitted paths and answers `Cache-Control: no-store`; the id is a session attribute, so a second tab of the
login page replaces the picture of the first. `login.html` gets the picture, one box (`inputmode="numeric"`, `autocomplete="off"`) and
«تصویر جدید», with a small `login-captcha.js` because the CSP allows no inline script; without it the button reloads the page.

### The tablet

In `login`: device, then app version, then captcha, then password. The device comes first because its refusal is what the tablet's one silent retry
(`loginWithDevice`) reacts to, and a picture already used would make that retry fail. A wrong captcha has used up the device's nonce, which costs nothing:
the app asks for a new one at every attempt.

| File of the PWA | Change |
|---|---|
| `services/auth/loginCaptcha.ts` (new) | ask for a picture; which errors mean «new picture»; the typed digits, read like the sign-in code |
| `components/auth/CaptchaBox.tsx` (new) | the picture from a `data:` address, the box, «تصویر جدید» |
| `pages/LoginPage.tsx`, `hooks/useAuth.ts`, `services/device/deviceAuth.ts` | the two optional fields travel with the password; a new picture after every failed attempt |
| `services/api/client.ts` | `captcha-v1` in `X-Client-Features` |

A server that has no `/api/auth/captcha` answers 404, and the app then signs in as today. With no connection the page says so, as
now; it does not wait for a picture. `captchaAnswer` joins `otpCode` in `LogSanitizer`.

### Order of work

1. `TypedDigits`, `CaptchaStore`, `CaptchaPainter` with their tests, and one run of the painter in the published image.
2. The setting, the property, the panel. **Shippable, and what is recommended to switch on.**
3. `/api/auth/captcha` and the check in `login`; then the PWA; «تبلت» only after every tablet has it.

---

<a id="alarms-without-refresh"></a>
# 78. The alarms of a record just submitted, shown without a refresh — **built 2026-12-31, as planned**

*Raised as: "after submitting a form or a log sheet on the web we must always refresh before its alarm is shown. Why?"*

## What happens today, and why it stays

A submit inserts one row into `alarm_evaluation_requests` in its own transaction. After the commit a background thread judges the
readings (`AlarmQueue`, `AlarmEvaluationProcessor`; [alarms.md](alarms.md) §3). The browser is redirected to the detail page at once,
which draws the alarms of that moment and never looks again. On the operational database the alarms of rounds 442–447 were raised
**0.3 to 1 second** after the submit. A maintenance need is there without a refresh because it is saved with the filing itself.

**The evaluation stays outside the submit.** A fault or a slow moment in it must never refuse an operator's work, so judging inside the
request, or holding the redirect until it ends, is not the answer. Only the page changes.

## The proposal

The section «آلارم‌های مرتبط با این لاگ شیت», and its twin on a form filing's page, says «در حال بررسی آلارم‌ها…» while a request for that very record
is waiting, and replaces itself when it is done.

| Moment | The page |
|---|---|
| No request waits when the page is drawn | As today: no script runs and nothing is asked |
| A request waits | The text above the table, and one question to the server at 0.5, 1, 2, 4 and 8 seconds |
| The request is gone | The table and its counts are replaced; the rest of the page, its scroll and any open dialog are untouched |
| Still waiting after the last question, or the server does not answer | «بررسی هنوز تمام نشده است» with a «به‌روزرسانی» button. A failed evaluation is retried after 30 seconds and later, so the page does not wait for it |

**There is no moment in between.** `processOne` deletes the request in the transaction that writes the alarm, so «no request» always means
«its alarms are already there». An empty table after that is a true answer: nothing breached.

## In code

| Part | Change |
|---|---|
| `AlarmEvaluationRequestRepository` | `existsByLogSheetId`, `existsByFormSubmissionId`. The table is empty nearly always, so no index and **no migration** |
| `LogSheetRelatedAlarms` | the rows and whether a request waits, together. **Read the request first, then the rows**: the other way round, an evaluation that ends between the two reads gives an old table marked finished |
| `LogSheetWebController`, `FormSubmissionWebController` | `GET /{id}/related-alarms` returns the fragment. It asks the authority and the visibility check of the detail page (`GET:/log-sheets/{id}`, `GET:/form-submissions/{id}`), so there is no new permission; one row in `security.md` §4 |
| `fragments/related-alarms.html` | the counts, the waiting text and the table in one wrapper. The log-sheet page needs `assetCodeById` in the fragment's answer too, or the code turns into the name |
| `static/js/related-alarms.js` | the questions and the replacement, no inline script (panel CSP). It stops when the page is left or the answer is a sign-in page |
| `enterprise-ui.js` | `enhanceTables` runs once, at load. It has to be callable for one replaced table, or the column picker and the density choice disappear from it |

On a filing the header counter and the counter in the page's menu include the alarms, so both are updated with the section. «وضعیت جاری» beside each asset of a round
also follows its alarms; it is **left as it is** until a refresh, because replacing it means redrawing the rows of the round.

## Done means

- A breaching round and a breaching filing submitted in the browser show their alarm with no refresh; a clean one ends with the empty state.
- A page with no waiting request sends no extra request. Opening an old record stays as fast as today ([performance.md](performance.md)).
- A forced failure of the evaluation ends in the button, not in endless questions.
- A user who may not see the record gets the detail page's own refusal from the new path.
- A `node --test` file for the timing and the stop, like the other browser scripts, and integration tests for both paths.

**Size.** Small, in the panel only; the tablet shows no alarms on this screen and its contract does not change. **Priority:** low. Nothing is lost
today, and the alarm queue shows the alarm as soon as it exists.

---

<a id="requests-2026-12-30"></a>
**Requested together on 2026-12-30: §79 to §86.** Checked against the code that day. **All were built on 2026-12-31**, §84 and §86 with the parts named «Left» at their head. «New app» means the tablets must be updated first.

| § | What | Size | New app | Migration | Suggested order |
|---|---|---|---|---|---|
| [79](#newest-first) | every history newest first | small | no | no | 1 |
| [81](#other-users-unsent) | a tablet warns only about the person's own unsent work | small | yes | no | 1 |
| [82](#searchable-class) | a search box on the class filter | small | no | no | 1 |
| [80](#sign-in-per-channel) | **built 2026-12-31** — captcha and one-time code, chosen per channel | medium | for the tablet's captcha only | yes | 2 |
| [85](#two-step-formula) | **built 2026-12-31** — average, and one group inside a formula | medium | for the preview only | no | 3 |
| [83](#reading-decisions) | **built 2026-12-31** — choosing, correcting, rejecting and restoring one asset's reading | medium to large | for the note about a rejected reading only | yes | 4 |
| [86](#filing-buttons) | **built 2026-12-31** — a button on every kind of record that sends to another system | large | for buttons on the tablet only | yes | 5 |
| [84](#field-dependencies) | **built 2026-12-31** — a field shown, enabled or required by another answer | large | yes | no | 6 |

§84 is last because it touches every place an answer is written or shown, on both sides. §86 may use its conditions later but does not wait for it.

<a id="newest-first"></a>
# 79. Every history newest first — **built 2026-12-31**

**Built** as `web/support/NewestFirst`, called by the web controllers; the repositories keep their order. The «مقادیر پیشین» of an asset, of the round's
questions and of a form filing follow the rule, with «نسخه ۱» still the first recorded value. `HistoriesNewestFirstIntegrationTest`. The rest is the plan as it was.

*Raised as: "the history of a maintenance need or of the alarms should be from the newest to the oldest."*

## What happens today

| History | Order today | Read by |
|---|---|---|
| Alarm, «تاریخچه» | **oldest first** | `AlarmService.timeline` → `AlarmEventRepository.findByAlarmIdOrderByOccurredAtAscIdAsc` |
| Alarm, webhook deliveries | **oldest first** | `AlarmWebController` → `findByAlarmIdOrderByIdAsc` |
| Maintenance need, «تاریخچه» | **oldest first** | `needService.timeline` → `NeedTimeline.of` |
| Log sheet, «تاریخچه اکشن‌ها» | **oldest first** | `LogSheetActionLogger.history` |
| «مقادیر پیشین» of an asset and of the round's questions | **oldest first** | `LogSheetEntryRevisionService`, `LogSheetRevisionService` |
| Form filing, «تاریخچهٔ اقدامات» | newest first | `FormSubmissionActionLogger.history` |
| Asset condition, asset status, activation | newest first | their repositories |

So the panel already has both orders, and the change makes one rule: **newest first, everywhere**.

## The change

- **Turn the list round where the page is prepared, not in the repository.** `AttachmentService` and many tests
  read the same methods and rely on the oldest being first. A new method `newestFirst(List)` in `web/support` is used by the
  five pages, or a second repository method where only a page reads it (`LogSheetActionLogger.history`, with its four assertions).
- **`NeedTimeline` needs care.** It groups all steps of one request to another system under that request, reading the events in order, and
  `Entry.last()` is the request's present state. Build it from the ordered events as today, then turn it round: the **entries** by
  the time of their latest step (a request answered today stands above a state change of yesterday), the **steps** inside a request newest first too, and `last()` worked out before
  the turn. Turning the events before the grouping would put an old state on the button.
- Events of the same millisecond keep their id order, reversed: an escalation written after its breach stays above it.
- «مقادیر پیشین» are numbered by the loop («نسخه ۱» is the first recorded value). The number must be counted from the end once the list is turned, or «نسخه ۱» becomes the newest. The same block on a form filing's page follows the same rule.
- A chart stays in time order. The Excel files of lists do not change.

**Done means:** the five pages show the newest line first with the right state on every request; the alarm of a round with a breach and a return to normal in
one evaluation shows the return on top; the existing tests of the repositories are untouched. **Size:** small, panel only, no migration.

---

<a id="sign-in-per-channel"></a>
# 80. Captcha and one-time code, each chosen for the panel, the tablet or both — **built 2026-12-31 (V86)**

*Raised as: "several modes for the captcha: fully offline, `application.properties` decides whether it exists at all, and the settings then say panel,
tablet, both or neither. The one-time code should be selectable the same way: web only, tablet only, or both. Lay out the best scenario."*

**The captcha is already planned in full in [§77](#login-captcha)**, exactly as asked, down to the classes. This section adds the same choice for the
one-time code and says how the two stand together.

## What happens today with the one-time code

`otp_settings.enabled` (V82) is one switch for the whole installation, and `users.otp_enabled` names the people. A person with the tick is asked on the panel
**and** on the tablet; there is no way to ask on one of them. The decision is one line, `OtpSignIn.isRequiredFor(user)`, and every caller already knows its
channel (`OtpChannel.PANEL` / `TABLET`), so the change is small.

## The two rows of the page

A page «امنیت ورود», replacing `/otp-settings` as the entry of the menu, with two cards:

| | Allowed by the server | Asked on |
|---|---|---|
| **«کپچا»** | `app.login.captcha.enabled` (default `false`) | «هیچ‌کدام» / «فقط پنل» / «فقط تبلت» / «هر دو» |
| **«کد یک‌بارمصرف»** | `app.login.otp.enabled` (new, default `true`: the feature exists since V82) | «هیچ‌کدام» / «فقط پنل» / «فقط تبلت» / «هر دو», then the address, the header and the text as today |

- While a property is `false` its card is shown disabled, with the property's name, and nobody is asked.
- **`app.login.otp.enabled=false` is a way back in** that does not exist today: with a message service that is down and no administrator without the tick,
  somebody on the server sets it and restarts. Today only a hand-written SQL statement does that.
- The tick on the user stays the second condition of the code: channel **and** person. The captcha has no person: it is asked before anybody is known.

## The order at a sign-in

| Step | Panel | Tablet |
|---|---|---|
| 1 | captcha | the device is enrolled and not revoked |
| 2 | password | the app is new enough for what will be asked |
| 3 | one-time code, for a ticked person | captcha |
| 4 | | password |
| 5 | | one-time code, for a ticked person |

Each step refuses before the next is looked at, so a robot stopped by the captcha never reaches the password counters, the directory, or the message service.
The captcha is not asked again on the code's page, nor for «ارسال دوباره».

## What to recommend to a plant

| | Captcha | One-time code |
|---|---|---|
| **To start** | «فقط پنل» | «فقط پنل», ticked for administrators and supervisors |
| Tablets, with device enrolment on | not needed: an unknown tablet is refused before the password | not needed: the enrolled device is already the second factor |
| Tablets, without enrolment | «هر دو» helps a little; turning enrolment on helps more | «هر دو» for people with wide access |

Two reasons to keep the code off tablets: a shift starts with many sign-ins on shared tablets, and **a message service that is down would then stop the shift**. The page says both when «تبلت» or «هر دو» is chosen.

**What the page must say honestly.** With «فقط تبلت» the same person enters the panel with the password alone, and the other way round. A code on one door protects that door.

## Rules

- **Never asked offline.** Both belong to a sign-in with the server. An open session, offline work, its delivery and the integration API's keys know nothing of them.
- Today's behaviour is kept at the upgrade: `enabled = true` becomes «هر دو», `false` becomes «هیچ‌کدام».
- Changing the choice ends no session. A sign-in already waiting for its code finishes with the code.
- The «update your app» answer (409, `otp-v1`) is given only when the tablet is one of the chosen channels.
- «At least one active administrator without the tick» stays, whichever channel is chosen: a rule that depends on the channel is one that is forgotten when the channel changes.
- The user form and the Excel column `otpEnabled` do not change. Beside the tick the form says where it applies now: «اکنون فقط در پنل پرسیده می‌شود».

## In code

| Part | Change |
|---|---|
| `domain/SignInChannel` | `OtpChannel` renamed and moved: `PANEL`, `TABLET`. The captcha uses it too, instead of §77's own `CaptchaChannel` |
| `domain/SignInScope` | `NONE`, `PANEL`, `TABLET`, `BOTH`, with `covers(SignInChannel)`. It replaces §77's `CaptchaScope` |
| `OtpSignIn` | `isRequiredFor(user, channel)`: the property, the scope, the tick |
| `OtpSettingsService`, `OtpSettings` | the scope in place of the flag; `isEnabled()` stays as «the scope is not NONE» for its other callers |
| `PanelSignInCode`, `AuthApiController` | pass their channel; the check of the app's age moves behind it |
| Properties | `app.login.otp.enabled=${APP_LOGIN_OTP_ENABLED:true}` in `application.properties` and `app.env.example` (`DeployEnvExampleTest`) |

```sql
ALTER TABLE otp_settings ADD COLUMN scope VARCHAR(10) NOT NULL DEFAULT 'NONE';
UPDATE otp_settings SET scope = 'BOTH' WHERE enabled;
ALTER TABLE otp_settings
    DROP CONSTRAINT ck_otp_settings_complete,
    DROP COLUMN enabled,
    ADD CONSTRAINT ck_otp_settings_scope CHECK (scope IN ('NONE', 'PANEL', 'TABLET', 'BOTH')),
    ADD CONSTRAINT ck_otp_settings_complete CHECK (scope = 'NONE'
        OR (url IS NOT NULL AND header_name IS NOT NULL AND header_value_enc IS NOT NULL AND message IS NOT NULL));
```

**Order:** the code's channel first (small, no new app), then §77's steps 1 and 2 (captcha on the panel), then the tablet's captcha.

**Done means:** the 4 × 4 combinations of the two choices on both channels, with each property on and off; a ticked and an unticked person; an older app refused only
where it would be asked; the upgrade of an installation with the code on and off; the way back in through each property. Documents: `sign-in-code.md`, `security.md`, `schema.md`, `query.md`, `deployment.md`, README and the PWA.

---

<a id="other-users-unsent"></a>
# 81. A tablet warns a person only about their own unsent work — **built 2026-12-31**

**Built** as planned, in the PWA (`services/sync/unsentByOwner.ts`, `SignOutDialog`, the sign-in page, the dashboard and «کارهای ارسال‌نشدهٔ این تبلت» in the
settings of a person with plant-wide access). The wipe report, the panel's count, the age ceiling and the purge still count the whole device. The live test found
and fixed two false counts (PWA S-53, S-54). Behaviour: the PWA's `docs/sync.md`. The rest is the plan as it was.

*Raised as: "an operator who signs out offline with unsent work is warned, which is right. Later another person signs in, finishes everything, and is warned
too, because the first one's work is still there. They think it is theirs."*

## What happens today

The sign-out dialog «خروج با کارهای ارسال‌نشده» counts with `wipeInventory()`, the count made for the wipe report, which is the **whole device's** on purpose. `SignOutDialog.tsx`
says so in its comment: a shift lead handing a tablet over should know. The text never says whose work it is, so the second person reads it as theirs and cannot do
anything about it: work is sent only under its owner's own session.

Everything waiting already names its owner, so nothing new has to be stored:

| Kind | Owner |
|---|---|
| round | `resolveLocalWorkOwner`: `localOwnerUserId`, else `assigneeUserId` |
| archived round | `userId` of the archive |
| form filing, file, NFC report | `createdByUserId` |

The dashboard's «ارسال‌نشده» is already limited to the person, except for an administrator, who sees everybody's. `DataAgeNotice` counts the whole device and
**does** say that the person who recorded it must sign in.

## The rule

**A warning is about the person reading it. A fact about the device is said as a fact about the device.**

| At sign-out | Shown |
|---|---|
| Own work waits | The dialog as today, with **own** counts: «از کارهای شما ۲ لاگ‌شیت و ۱ فایل پیوست هنوز به سرور نرسیده است…» |
| Own work waits, and others' too | The same, then one quiet line: «کار ارسال‌نشدهٔ کاربران دیگر هم روی این تبلت هست. به شما مربوط نیست و پس از ورود خودشان ارسال می‌شود.» |
| Only others' work waits | **No dialog.** The person signs out at once |
| Nothing waits | As today |

And one place where the device's whole state stays visible for whoever hands tablets over:

- **On the sign-in page**, where nobody is «the user» yet: «روی این تبلت کار ارسال‌نشدهٔ ۲ کاربر هست. برای ارسال، همان کاربرها وارد شوند.» No names, no titles: the page is read by anybody holding the tablet.
- **On the page of the tablet's settings**, for a person with plant-wide access: a table of owner, kind and count. The name is taken from what is on the device, and «کاربر دیگر» is shown when it is not.

**What must not change:** `wipeInventory()`, the backlog report to the panel, «تبلت‌های بی‌خبر», the age ceiling and the purge all keep counting the whole device. Hiding
somebody's work from those would lose it. Nobody else's work is sent under this person's session.

## In code (PWA)

| File | Change |
|---|---|
| `services/sync/unsentByOwner.ts` (new) | the walk of `wipeInventory()` returning counts **per owner**; `wipeInventory()` becomes its sum, so the two can never disagree. `editors` stays out of the dialog, as today |
| `components/layout/SignOutDialog.tsx` | takes `own` and `othersWaiting` |
| `components/layout/Sidebar.tsx` | asks for the split; opens the dialog only when `own` is not empty |
| `pages/LoginPage.tsx` | the sentence with the number of people |
| `pages/Dashboard.tsx` | the «ارسال‌نشده» card counts own work for an administrator too, with the device's total on the settings page |

- **A row with no owner** (written before owners were stamped) counts as the present person's, as `isAttachmentOwnedByUser` already decides: a warning too many is better than work forgotten.
- **When the person's id is not known yet** (`sessionBindingPending`, signed in without the server ever naming them), the dialog falls back to the device's counts with the neutral wording «روی این تبلت…».
- A file belongs to the owner of the file, not of the round: after a hand-over the photograph waits for whoever took it.
- The archive and the live copy of one completion are counted once, by `clientActionId`, inside one owner.

**Done means:** two people on one tablet, each case of the table, in both directions; an unowned row; an unknown id; the panel's numbers for that tablet unchanged. Update `docs/sync.md` and S-10 in `docs/issue.md`, which records the present
behaviour as decided. **Size:** small, PWA only.

---

<a id="searchable-class"></a>
# 82. A search box on the class filter, and on every long class list — **built 2026-12-31**

**Built** with `choice-search.js` and `data-choice-search`; `ui/AssetClassOptions` sorts by name and writes a sub-class under its parent. The asset list's Excel file
now follows the page's filters too: it used to hold every asset. `AssetClassOptionsTest`. The rest is the plan as it was.

*Raised as: "the class filter of the asset list should be searchable too, because there are many classes."*

## What happens today

`fragments/asset-entry-filters.html` draws a plain `<select>` with every class; the page loads them all anyway, for the names in the table. Three other places have the same list: the class of an asset in
the create dialog (`asset-entries.html`), in the edit dialog (`asset-entry-edit-form.html`), and the class of a template's parameter (`log-sheet-template-form.html`).

The panel already has two searchable selects: `remote-select.js`, which asks the server, and **`choice-search.js`**, which adds a box over the options already on the page, appears above 8 options, folds «ي/ی»,
«ك/ک», the half-space and the digits, keeps the plain `<select>` as what is posted, and is loaded on every page. It only looks at `select.fill-field-choice`, the fill page's own fields.

## The change

**Use `choice-search.js`, by an attribute.** `enhance` also takes `select[data-choice-search]`, and the four class lists get the attribute. No request, no endpoint, no permission, and it goes on working without the script.
`remote-select.js` is the right tool when a list does not fit on a page, and is wrong here: classes are a list of a plant's kinds of equipment, already loaded.

- **The list is sorted for a person.** `findAllByOrderByIdDesc` gives the newest class first, which means nothing in a long list. Sort by name, and write a sub-class under its parent as «پمپ › پمپ سانتریفیوژ», so typing the parent's name finds its sub-classes too.
- **A class chosen before stays chosen** when the search hides it, and «همه کلاس‌ها» is always there (`choiceOptions` already leaves the empty option alone).
- The edit dialog is built after the page loads, so it calls `ChoiceSearch.enhance` on itself.
- The filter form is narrow: the box stands above the select inside the same column and the row's height grows only while the box is used.
- Whether a parent class should also show its sub-classes' assets is **a different question** and stays as it is: the filter means exactly the class chosen.

**Done means:** the class is found by any part of its name, with an Arabic «ي»; the chosen class survives paging, the other filters and the Excel file; eight or fewer classes show no box. Add the attribute's case to the script's Node test. **Size:** small, panel only.

---

<a id="reading-decisions"></a>
# 83. Which reading of an asset stands: chosen, corrected, rejected and put back — **built 2026-12-31 (V87)**

*Raised as: "from the voided submissions of a log sheet one should be able to choose which asset's data comes out of the void and replaces the present one, or the other way round: which recorded asset
is rejected and voided, and afterwards can be brought back." And, when it was built: "the supervisor must not have to approve the assets one by one; approving the log sheet approves them all."*

**The behaviour is in [log-sheets.md](log-sheets.md#reading-decisions)**, the table in [schema.md](schema.md#reading-decisions-table), who may in [security.md](security.md#round-endings-v79). It answers [§10](#void-one-asset).

## The idea

For each asset of a finished round **one reading stands, or none**, and everything ever recorded for it stays beside it as a candidate. The supervisor points at the one that stands. Rejecting is pointing at none; bringing back is pointing at it again.

## The decision that makes it small: a rejected reading leaves the row

§10 proposed to keep the reading in the row and mark it void. Every reader of the row must then learn the mark: progress, breaches, compliance, silent assets, data quality, the asset card, the alarm engine, the integration
API, the SQL report views and three partial indexes. One forgotten reader shows a rejected reading as valid, silently.

**Instead the reading moves to `log_sheet_entry_revisions` and the row becomes `{}`**, which every one of them already understands as «nobody read this asset». No predicate, no index and no report changed.

## What was decided differently from the plan of 2026-12-30

| Planned | Built | Why |
|---|---|---|
| for the administrator only at first | every role that may accept a kept submission, for a supervisor of the round's unit | the same person could already replace every reading with that acceptance |
| choose, reject, put back | and **correct** a value on the spot, under the person's name; since V88 each action has its own permission and correcting is ADMIN's only at first (the owner's decision: a supervisor reopens and takes the round over instead) | reopening a round for one digit takes it off the reports and changes its deadline |
| nobody decides about their own reading | dropped | a supervisor must be able to undo their own correction; the approver may already be the person who walked the round |
| a submission taken in part is closed | it stays open, and no whole copy of the round is made for a part | the second asset is often noticed later; the replaced reading is kept with its decision |
| one column per candidate, side by side | the standing reading, then each other one with only the parameters that differ | five columns do not fit a small screen, and most candidates differ in one value |
| a tablet that sends the rejected reading again | the guard covers a replaced and a corrected reading too | an old copy would undo these decisions in the same way |
| three action types in the history | one, `READING_DECISION`, whose text says what happened | |

## Left

- **A filter «دارای ثبت ردشده» on the list of rounds**: left out on purpose. The round's page, the SQL report view `reading_decisions` and [query.md](query.md) §9b answer the question; add it when a supervisor asks for the list.
- Rejecting several assets of one round with one reason, for an instrument found out of calibration.
- The page does not name a later round whose rate-of-change verdict was measured from a rejected reading. The verdict stays as stored.
- A form filing is not part of this: it has one author and one set of answers, and reopening it already keeps every earlier version.

---

<a id="field-dependencies"></a>
<a id="dependent-fields"></a>
# 84. A field that another answer shows, enables or makes required — **built 2026-12-31 (phases 1 and 2); line columns and lookup stages not**

**What is there now**: a condition on a class field, an asset's own field, a form field and a round's question, in the panel and on the tablet. The behaviour is in [schema.md](schema.md) «`dependsOn`»,
[forms.md](forms.md), [log-sheets.md](log-sheets.md) and the PWA's `docs/forms.md`; where the code is, [architecture.md](architecture.md#7-where-to-look-for-a-matter). What was decided differently from the plan below:

| The plan | Built |
|---|---|
| a separate tick «وقتی نمایش داده شد اجباری باشد» | the field's ordinary «اجباری» means exactly that: it holds only while the field can be answered |
| `values` of the status: `NORMAL` | `OK`, the name the stored severity already has |
| a condition on a field the asset does not have | is not applied, so what depended on it is asked. A guess would remove an answer |
| an app that does not know the key | refused before it starts with `CLIENT_UPGRADE_REQUIRED` unless it names `conditional-v1`; work already started is always delivered |
| a photograph taken before the answer that opens its field is saved | waits: the server attaches it when that answer arrives, and never writes it into a field that is not asked |

**Left**: phase 3 (columns of a line group, fields of a stage after a lookup), phase 4 (a text block or a whole section shown by a condition; `optionsFrom` a parent choice; a fact frozen onto the round), and a condition of
a class field changed for one asset. The text below is the plan as it was written.

*Raised as: "fields are defined in the class, on the asset itself, in forms and in questions. A condition is wanted: a second field is enabled when a choice field is x, or is not shown until it is y, or when a
value leaves its normal range, field z is shown and required. Work out the different cases."*

[§13](#closed-rule-vocabulary) already chose the shape (a closed list, never a rule language, judged again by the server). This section completes it for every kind of field.

## Where fields are defined, and what a condition may look at

| Fields | May look at |
|---|---|
| a class or a sub-class | the fields of the same asset in the same round, inherited ones included |
| one asset's own fields | the same |
| the questions of a template or of a custom log sheet | the other questions of the same round |
| a form's fields, a whole line group included | the form's other fields, never a cell of a line |
| the columns of a line group | the other columns **of the same line** |
| the fields of a stage after a lookup («شروع کار», «تست گاز مجدد») | the fields of the same stage |

**Never another asset, another round, another filing or history.** The tablet must be able to decide with the page it has open, offline.

Not covered: the questions a button of «ارتباط با سامانه‌های دیگر» asks (at most five, in the panel). They can follow later with the same code.

## What a condition does

| Effect | While the condition does not hold | While it holds |
|---|---|---|
| `SHOW` «نمایش» | the field is not on the page | it is |
| `ENABLE` «فعال شدن» | the field is seen, grey, with the reason: «فقط وقتی وضعیت = روشن» | it can be answered |
| `REQUIRE` «اجباری شدن» | the field is optional | an answer is required |

A field has at most one of `SHOW` / `ENABLE`, with an optional tick «وقتی نمایش داده شد اجباری باشد», or `REQUIRE` alone. «Hide when x» is «show when not x»: the negative operators exist, and one direction is easier to read and to test than two.

## What sets it off

Up to **three** conditions, joined by «همه» or «یکی از»:

| The other field | Condition | Example |
|---|---|---|
| choice, several choices, yes/no | one of, none of | «وضعیت = خراب» → show «علت خرابی» |
| number | more, less, at least, at most | «دما > ۸۰» → show «عکس ترموگرافی» |
| **number or choice with a band** | **its status is** «هشدار یا خطر», «خطر», «عادی» | «فشار از بازه خارج شد» → show and require «اقدام انجام‌شده» |
| any | is answered, is not answered | «شماره پرمیت» is answered → enable «تاریخ پرمیت» |

These are `FieldGateOperators`, the eight operators of the state conditions of bands (§36), plus one new operator, `severity`. The status is worked out from the field's own bands and options, with their state conditions; the rate-of-change limit is **not** part of it, because the tablet does not hold the
previous reading while the operator types.

An unanswered field satisfies nothing except «is not answered»: «we do not know» is never «it was x». So a dependent field starts hidden.

## Stored shape: no migration

```json
{ "dependsOn": {
    "v": 1, "effect": "SHOW", "required": true, "match": "ALL",
    "when": [ { "field": "pressure", "op": "severity", "values": ["WARNING", "DANGER"] } ] } }
```

It is one more key of `validation`, beside `conditions`. It is therefore frozen into every round and form version with the rest: **a condition changed today applies to rounds issued from now on**, never to one already walked.

### One field, walked through

A pump's class has «وضعیت» (choice), «فشار خروجی» (number, normal 6 to 9, danger below 4), «اقدام انجام‌شده» (text) and «عکس گیج» (photo), with two conditions:

- «فشار خروجی» — `ENABLE` when «وضعیت» is «روشن»
- «اقدام انجام‌شده» and «عکس گیج» — `SHOW`, required, when «فشار خروجی» **has the status** «هشدار یا خطر»

| The operator | «فشار خروجی» | «اقدام» and «عکس گیج» | What is stored |
|---|---|---|---|
| opens the asset | grey: «فقط وقتی وضعیت = روشن» | absent | nothing |
| «وضعیت» = خاموش | grey | absent | status only; the asset is **complete** |
| «وضعیت» = روشن, pressure 7.2 | open, green | absent | status and pressure |
| pressure becomes 3.5 | red | **appear, required** | saving without them is refused: «اقدام انجام‌شده را وارد کنید» |
| writes «شیر تنظیم شد», then corrects the pressure to 7.2 | green | disappear, after «پاسخ «اقدام انجام‌شده» با ذخیره حذف می‌شود» | status and pressure; neither the text nor the photo |
| changes «وضعیت» to خاموش | grey | absent (the chain: a pressure that was not asked has no status) | status only |

### Conditions that are not a field

*Asked on 2026-12-31: "…on another field **and other conditions**".* A condition may also look at a **fact frozen onto the round when it was issued**: the asset's criticality («عکس فقط برای تجهیز بحرانیت A») and
whether the reading was scanned or entered without a tag («دلیل ثبت بدون تگ» required). These are phase 4, with the key `fact` in place of `field`.

**Not** the time of day, the shift, the user's role or the asset's present condition. The tablet decides offline and the server decides again hours later; a fact that can change in between would make the two disagree and
remove an answer the operator was right to give.

## The answer of a hidden or disabled field

This is where such a feature usually goes wrong, so it is fixed here:

1. **It is not stored.** The server removes it on every write. A record must not answer a question nobody was asked.
2. **It is not lost by a slip.** While the page is open the tablet and the panel keep what was typed; choosing the first value again brings it back. When a field with an answer is about to disappear, one line says «پاسخ «علت خرابی» با ذخیره حذف می‌شود».
3. **It is never required**, whatever its own «اجباری» says.
4. **It chains.** If B depends on A and C on B, a hidden B counts as unanswered and C follows. The definitions may not form a circle and a chain is at most three long; both are refused in the editor, naming the fields.
5. Its photographs and signature are treated like those of an answer that was cleared: unreferenced files go through the ordinary quarantine.
6. A **calculated** field over a hidden number is «ورودی ناقص», as for any unanswered one. A calculated field may itself depend on another field; it may not set another off in the first version.
7. A supervisor's correction that changes the first answer hides or shows as on the tablet, and the removed answer stays in «مقادیر پیشین».

## The server decides; the page only shows

The page hides, the server judges the same rule again. A value that arrives for a hidden field is **removed, not refused**: an operator's work is never sent back for something they could not see. A required answer that is missing is refused with the
ordinary message, only on the paths that check required answers today: an asset nobody touched stays allowed.

Three programs must agree: Java, the tablet, and the panel's fill page. **Today the third does not know the state conditions at all** (§36, decision 8: it leaves such a field without live colour). Showing and hiding has to happen while typing, so the panel needs the rules in JavaScript now. The shared
`field-rule-vectors.json` is what makes this safe: the same cases already run in both repositories, and the panel's script joins with `node --test`. The live colour of a field with a state condition then comes for free.

## In code

| Part | Change |
|---|---|
| `domain/AnswerCondition` (new, taken out of the band conditions) | one evaluator for bands, dependent fields and the buttons of [§86](#button-shape) |
| `domain/FieldDependencies` (new, pure) | `parse`, `validateFor(siblings)` (type, unknown field, self, circle, length), `evaluate(definitions, answers)` → the inactive keys and the required keys, in the order of the chain |
| `FieldGateOperators` | `severity`, with its values |
| `FieldValidationSupport.build` | the new key rebuilt from the form, or every save of the editor drops it (the trap of AGENTS.md #210) |
| Storing: `StorableAnswers.of`, `LogSheetFieldService.storable`, `FormSubmissionService` (one call), `LineAnswerService` (per line), `VerificationStage` | the inactive keys removed **after** the unknown keys and **before** the calculated values and the signature's hash |
| Checking: `FormDataValidationSupport.validate`, `missingRequiredMessage`, `LineGroups.shapeProblems` | `required` asked of the evaluation instead of the definition |
| Editors | one shared fragment, «شرط نمایش / فعال‌شدن / اجباری‌شدن», in all six field editors and the stage editor, with the sentence in words: «نمایش و اجباری، وقتی فشار در هشدار یا خطر باشد» |
| Guards | deleting, disabling, retyping a field another one depends on, or removing a choice it names, is refused with the name (the pattern of `CalculatedFieldGuard`), also when one **asset** removes the field from itself |
| `static/js/field-dependencies.js` (new) | the panel's half. Without the script every field is shown and the server still decides |
| PWA | `utils/fieldDependencies.ts`; `DynamicClassForm`, `LineGroupInput`, `StageFieldInput`; the counters of `entryCompletion.ts` and `roundQuestions.ts` leave hidden fields out |

**Reading a record.** The detail page, print and Excel show a field that was not asked as «پرسیده نشد» instead of a blank, or leave it out of the standard printed page, worked out from the frozen definitions. The reports count readings of an asset, not unanswered fields, so their numbers do not move; the SQL report views show the field as empty, and `sql-reports.md` says so.

**Older tablets.** An app that does not know the key shows the field always and never asks for the required one, and would then be refused at the end of the round. So a round or a form that carries `dependsOn` is given only to an app that names `conditional-v1` on `X-Client-Features`, the way `layout-v1` works today
(`LogSheetBundleService`, `FormApiController`), with the message to update. Work already started is always delivered. **Update every tablet before using the first condition.**

**Assets with their own rules.** The condition of a class field applies to all its assets. In the first version one asset cannot change it; it can only give a condition to a field of its own. The per-asset switch for a class field's condition can follow if a real case asks for it.

## Phases

| | Ships | |
|---|---|---|
| **1** | the evaluation with its shared cases; form fields and the round's questions, the panel and the tablet | the places with one set of fields and one page |
| **2** | class and asset fields | the largest use, and the most surfaces: rounds, revisions, alarms, reports |
| **3** | line columns, stages after a lookup | |
| **4** | an instruction block («راهنما») or a whole section shown by a condition; `optionsFrom` a parent choice (§13) | |

## Done means

The table of effects × triggers × answer types as shared cases, equal in Java, TypeScript and the panel's script; a chain of three; a circle refused; an answer typed, hidden, shown again and saved; a hidden photograph; an old app refused before it starts and never after; a round issued before the condition was
added, unchanged; a correction that hides a field; an alarm on a parameter that stopped being asked (a missing reading neither counts nor resets, [alarms.md](alarms.md)). **Size:** large. **Risk:** medium, nearly all in phase 2.

---

<a id="two-step-formula"></a>
# 85. A calculated field with an average, and one group inside the formula — **built 2026-12-31**

*The behaviour is in [forms.md](forms.md#formula-groups). One limit was added to the plan: at most three groups in a formula, because a longer one is no
longer read in one sentence. A calculated field as an operand of another is still not built.*

*Asked: "can a calculated field be the average of several fields times another field, or things like that?"*

## The answer today: no

A formula is **one** operation over two to eight operands, each a number field of the same owner or a constant (`CalculationSpec`): sum, subtract, multiply, divide, min, max.

| Wanted | Today |
|---|---|
| A + B + C, A × B × 1.5, A − B, the largest of A, B, C | yes |
| the average of A, B, C | **no**: there is no average, and the sum cannot then be divided in the same field |
| the average of A, B, C × D | **no**: two operations |
| (A − B) ÷ C × 100 | **no**: two operations |
| using a calculated field inside another | **no**: refused, «only number fields» |

## The proposal: two small additions, still no formula box

1. **A new operation, `average` «میانگین»**, over two to eight operands.
2. **An operand may be a group**: one operation over fields and constants, one level deep. «میانگین(A، B، C) × D» is then *multiply* of a group and a field, and «(A − B) ÷ C × 100» a *multiply* of a group and 100, or a *divide* of two groups.

```json
{ "v": 2, "op": "grouped", "scale": 2,
  "expr": { "op": "multiply", "operands": [
      { "group": { "op": "average", "operands": [ {"field": "t1"}, {"field": "t2"}, {"field": "t3"} ] } },
      { "field": "factor" } ] } }
```

**One level, because that is what a person can still read in one sentence.** The editor and the field list show «ضریب بار = میانگین(دما ۱، دما ۲، دما ۳) × ضریب». Deeper formulas, percentages of history and other assets' values stay out, for the reasons in §55.

## Rules

- A group's result is **not rounded**: it is kept at the arithmetic's inner 12 decimals, and only the end is rounded to the field's decimals. Rounding twice gives a number nobody can check by hand.
- A missing input is still «ورودی ناقص». For `average`, `min` and `max` one optional tick, «ورودی‌های خالی نادیده گرفته شوند», with the least number of answers needed. **Off by default**: an average of two thermometers called the average of three is a wrong number that looks right.
- Dividing by zero inside a group is the field's «تقسیم بر صفر».
- At most 8 operands in a group and 8 at the top; at least one field in all.
- **Formulas stored today keep `v: 1`, their value and their `formulaHash`**, so no re-saved record changes and no revision is written.
- **An older tablet** meets the unknown operation `grouped` (and `average`), shows no preview, and still sends its work; the server computes. That is why the outer `op` is a word it does not know: an unknown *operand* would be shown there as «ورودی ناقص». No feature gate is needed.
- Deleting or retyping a field inside a group is refused like any operand (`CalculatedFieldGuard` reads `fieldKeys()`, which must include the groups').

## Later, if a real case asks

**A calculated field as an operand of another** (with an order, no circle, three deep; planned with examples in [§88](#calculated-next)). It is only better than a group when the middle value is wanted for itself, for example with its own band and alarm; until then the same number can be written twice as a group.

## In code

`CalculationSpec` (the shape, the sentence, the hash of `v2`), `CalculationArithmetic` (`average`, unrounded groups), `CalculatedValues.stampKey`, the editor block in the six editors (`CalculatedFieldForm`, each operand row: «فیلد» / «عدد ثابت» / «گروه»), `calculation.ts`, and new cases in the shared `calculation-vectors.json`.
No migration. Documents: `forms.md`, `schema.md`, `integration-api.md` (the published formula), the PWA.

**Done means:** the shared cases equal in both languages, among them an average with ties at .5, a negative group, a group that divides by zero and skipped inputs; an old record re-saved without a revision; an old app delivering such a round. **Size:** medium. `average` alone is small and can ship first.

---

<a id="filing-buttons"></a>
# 86. A button that asks another system, on every kind of record — **sending built 2026-12-31 (V89); «مشاهده» not**

**What is there now**: one engine and five records — a need, a submitted form, a round, one asset of a round, an asset — each button on the panel, the tablet or both, for every role that may press or for chosen roles, with the
round's categories and templates, asset classes, severity and up to three conditions. The receiver's contract and how a button is set up are in [outbound-requests.md](outbound-requests.md) (§2.1, §7.1); who sees one, in
[security.md](security.md) «Requests to other systems»; the tables, in [schema.md](schema.md). What was decided differently from the plan below:

| The plan | Built |
|---|---|
| ADMIN only at first; a filing's button for whoever approves | **SUPERVISOR and OPERATOR have the permissions from the start** (the owner, 2026-12-31). A new button is on the panel only, and an administrator narrows it to roles when that is wanted |
| sending from the tablet last | built together. Online only, never queued, and a press whose answer was lost finds its own request again |
| «ثبت‌کننده» / «سرپرست واحد» per button | roles only; the record's own access rule decides the rest |
| `ON DELETE RESTRICT` for a form and a round | `CASCADE`: neither can be deleted anyway since V86, and a purge must be able to take everything. An asset is `RESTRICT` |
| `fields` in the envelope as an object | a list of `{key, label, unit, dataType, value, text}`, so a receiver needs no copy of our definitions |
| `/asset-entries/{id}/actions/…` | `/asset-conditions/{assetId}/actions/…`, the page it stands on |
| five history events | one, `EXTERNAL_REQUEST`, whose text says what happened |

**Left**: «مشاهده» (needs a real request and answer from the other team, [§76](#connected-form)); «ارسال خودکار پس از تأیید»; the list filter «ارسال‌نشده به …»; a line on a round when the reading a request was built on is later rejected
(today it says «پیش از آخرین تغییر»). The text below is the plan as it was written; `NeedAction…` names in it are today's `Outbound…`.

*Raised as: "the connection to other systems only starts from a maintenance need. We have an HSE violation form that has nothing to do with an asset. A violation is recorded, and then the operator or the supervisor, if they see fit, presses «ثبت در کمیته انضباطی»
and it goes to another system. The button could become active after the data is synced, or appear after the supervisor's approval. We need one standard, central way, so everything stays clean."*

This is **phase B of [§76](#connected-form)**, taken out so it can be built **alone**: it needs nothing of §76's queries. §76's tables and class names stand; this section adds the scenario, the rules and what was not decided there.

## What is there already, and is reused

«ارتباط با سامانه‌های دیگر» (V71) has systems with encrypted credentials, buttons an administrator names, up to five questions asked at the press, a body in our envelope or in the target's own keys, an outbox with retries, one open request per button, the number and link that come back, and later states through the integration API. All of it is
written for a maintenance need: `outbound_actions.subject` allows `MAINTENANCE_NEED` only.

**So the central way exists; what is missing is a second subject.** No second page, no second outbox, no field in the form that «calls a system».

## The scenario

1. The administrator registers the system «کمیته انضباطی» once, and a button «ثبت در کمیته انضباطی» for the form «ثبت تخلف HSE»: offered **after approval**, to **supervisors of the unit**, only when «شدت تخلف» is «متوسط» or «شدید», with one question at the press, «توضیح سرپرست».
2. An operator records a violation on a tablet without a connection. Nothing about the button is there: the filing has not reached the server.
3. The filing is delivered. The supervisor opens it in the panel, reads it and approves. The button appears.
4. They press it. A dialog shows **exactly what will be sent**, asks the question and says it cannot be called back. They confirm.
5. The request is stored with its body and sent by the worker. The filing's page shows «در صف ارسال», then «ثبت شد — شماره ۱۴۰۵/۳۳۱» with the link the other system gave.
6. The committee decides. Its system reports it through the integration API, and the filing shows «انجام شد» with their words. **The filing's own state never moves because of an answer from outside.**

## When, and by whom: chosen on each button

| Setting | Values |
|---|---|
| The form | one form, by its lasting identity and not a version. Required |
| **Offered when** | «پس از ارسال نهایی» or «فقط پس از تأیید». The second is refused for a form whose approval policy is «بدون تأیید», where it would never appear |
| **Pressed by** | «ثبت‌کننده», «سرپرست واحد» (whoever may approve that filing), or both. Always inside the person's units, and only with the new permission |
| **Only if the answers say so** | up to three conditions on the form's fields with the operators of §36: «شدت تخلف یکی از متوسط، شدید» |
| Questions at the press | up to five, as today |
| «فقط یک درخواست باز» | as today, on by default |

**«After the sync» needs no setting.** A filing exists on the server only after its delivery, so nothing can be sent before it. The server checks every rule again at the press; a hidden button is a courtesy, not a protection.

| The filing | The button |
|---|---|
| draft, or reopened to draft | none |
| submitted, waiting for approval | only a button «پس از ارسال نهایی» |
| approved | yes |
| voided | none; requests already sent stay visible |

## What happens to the filing afterwards

- **Reopened, voided or its approval withdrawn while a request is open:** allowed, because our record must stay correctable. The dialog says «این فرم برای «کمیته انضباطی» ارسال شده و با این کار پس گرفته نمی‌شود». The history gets the line.
- **Changed and submitted again:** the page says «پس از ارسال به کمیته انضباطی، پاسخ‌ها تغییر کرده است». Pressing again sends a new request that names the one before it (`previousRequestId`), so the receiver can replace instead of double.
- We never tell the other system by ourselves that something was withdrawn: that is a second button if a plant wants it.

## What is sent

- `form.action.requested.v1`: the standard envelope for a filing, `STANDARD`, `MAPPED` or both, as for a need. It carries the filing (id, number, form, unit, filer, approver, times), the questions' answers, the button, and **only the fields the administrator ticks**.
- **Nothing is ticked at the start.** A violation holds a person's name and personnel code; what leaves must be chosen, not removed. The button's page marks fields of personal reference lists, and the preview works on a real filing without sending.
- A choice sends its code and its text, with a value map, as today. A line group is a list of objects. A photograph or a signature is an address of the integration API, never bytes.
- The body is built and stored **at the press**, from the frozen answers. A retry sends the same bytes.
- Removing a form field a button sends or asks about is refused in the form's editor, naming the button.

## One central place

| Where | What |
|---|---|
| «ارتباط با سامانه‌های دیگر» | systems and buttons, as today; the button's form starts with «این دکمه روی چه سندی است؟»: «نیاز به نگهداری» or «فرم …». The list gets that column and filter |
| «درخواست‌ها» | **one** list for every subject, with state, retry, bulk retry and Excel; a link to the need or the filing |
| The filing's page | a section «ارسال به سامانه‌های دیگر»: the buttons, each request with its state, number, link and steps, drawn by the same fragment as the need's page |
| «فرم‌های ارسال‌شده» | the filter «ارسال‌نشده به …», because the question at the end of a day is what was forgotten |

**The next subject is one class.** Rounds, assets in a round and assets follow in [«One button for every kind of record»](#general-button); an alarm or a status request can be added the same way when somebody asks.

## In code

| Part | Content |
|---|---|
| `service/outbound/ActionSubject` (interface) | find the record with the caller's right to it; may this button be pressed now; its facts for the body; a line on its history |
| `MaintenanceNeedSubject`, `FormFilingSubject` | today's code moved; the new one |
| `NeedActionRequestService`, `NeedActionDelivery`, `NeedRequestStatusService` | ask the subject instead of a need's repository. The outbox, the retries and the answer rules are untouched |
| `OutboundCatalogue` | its entries per subject, so a need's button cannot name a form's question |
| `OutboundActionDefinition` | `Filters` per subject: for a filing the states, who may press, the conditions |
| `FormSubmissionActionType` | `ACTION_REQUESTED`, `ACTION_ACCEPTED`, `ACTION_REJECTED`, `ACTION_FAILED`, `ACTION_COMPLETED` in the filing's history, with the CHECK of its table |
| Permission | `POST:/form-submissions/{id}/actions/{actionId}` «ارسال فرم به سامانهٔ دیگر», given at the start to whoever may approve filings. An operator gets it only when the plant decides so |

The migration is the one written in §76 under «B. Its own migration», with this section's states and permission added. The table is renamed, see [«The clean shape»](#button-shape). A later state arrives through the same call of the integration API ([integration-api.md](integration-api.md) §18), whose
documents say the request may belong to a filing.

## Phases

| | |
|---|---|
| **1** | the move behind `ActionSubject` with every test of today green and nothing visible. Its own commit |
| **2** | filings in the panel: the button, the preview, the section, the list, the filter. **This is the HSE scenario, complete** |
| **3** | the button on the tablet, for a filer: in the history of filings, **only with a connection** and only for a delivered filing; otherwise shown grey with «پس از ارسال فرم و اتصال به سرور». The press is not queued offline: it would leave with a confirmation nobody sees fail |
| **4** | «ارسال خودکار پس از تأیید», off unless chosen per button, once a plant has watched the manual one for a while |

**Other ways that already work today,** for a system that prefers to ask: the integration API gives form filings to a key that was granted the form (V68). The difference is who decides: there every filing is readable, here a person sends one.

<a id="general-button"></a>

## One button for every kind of record — decided 2026-12-31, sending built the same day

*Raised as: "a log sheet may need a button too: «مشاهده کالاهای مرتبط», only to look at something in another system, in the panel or on the tablet, or custom buttons that create
something elsewhere. What is the best way for these?"*

**There is one thing, «دکمه», defined once in «ارتباط با سامانه‌های دیگر», with four settings.** Not one feature per screen.

| Setting | Values |
|---|---|
| **On what** (`subject`) | a maintenance need (today), a form filing, a round, one asset in a round, an asset by itself |
| **What it does** (`effect`) | «ارسال»: the outbox of this section. «مشاهده»: a question asked by our server, its answer shown and **stored nowhere** |
| **Where** (`surface`) | the panel, the tablet, or both |
| **Who and when** | roles, the states of the record, up to three conditions on its answers |

| | «مشاهده» | «ارسال» |
|---|---|---|
| Example | «کالاهای مرتبط» beside an asset: the spare parts and their stock | «ثبت در کمیته انضباطی» on a filing, «درخواست کالا» on an asset |
| Built on | the queries of [§76](#connected-form) (U3): one question, named outputs, at most 50 rows | the outbox of V71, moved behind `ActionSubject` as above |
| Changes the record | never | only its history, and the number and link that come back |
| Without a connection | grey, «برای مشاهده، اتصال به سرور لازم است» | grey; offered only for work the server already holds |
| Other system down | the section says so with «تلاش دوباره»; the round goes on | the request waits in the queue |

Rules for all of them:

- **The tablet never calls another system.** It asks our server, which holds the address and the key and decides who may see what.
- **What must become part of the record is a field, not a button** (§76, U1 and U2). A button that shows something leaves no trace in the round, on purpose: a report must never depend on what somebody happened to look at.
- **«کالاهای مرتبط» belongs beside each asset, not on the round:** the question needs one asset's code. The other system rarely knows our code, so a mapping table «کد تجهیز ما ← کد آنجا» is kept per system and filled from an Excel file. An asset without a mapping says «کد این تجهیز در انبار تعریف نشده است» instead of an empty list.
- At most three buttons are shown on one record; the rest stand under «بیشتر».

<a id="button-shape"></a>

### The clean shape: one engine, five subjects

*Asked again on 2026-12-31, with the asset by itself added: "a button may be on the round, on an asset, on an asset inside a round or on a form, and today it is on the
need. What is the cleanest, most standard way?"*

What differs between the five is small; what is the same is large and already written for the need. So the code is cut there.

| The engine, once | The subject, five times |
|---|---|
| the button's definition, questions, body, value maps | which record this is, and the caller's right to it (each keeps its **own** access rule) |
| the preview and the confirmation | may this button be pressed now, and if not, the Persian reason |
| the outbox, retries, signature, credentials, the answer's number and link | the facts it can send (its part of the catalogue) |
| one open request, bulk retry, the list, the later status | where the event is written |
| the HTML fragment with the buttons and the requests | the filter an administrator sets |

```java
interface ActionSubject {                              // service/outbound/subject
    SubjectType type();
    Subject lock(long id, long actorUserId);           // found, visible, locked; or a Persian refusal
    Optional<String> whyNot(Subject s, ButtonDefinition b);   // state, filter, conditions
    List<OutboundCatalogue.Entry> catalogue(ButtonDefinition b);
    Facts facts(Subject s, Set<String> wanted);        // only what the body names
    void record(Subject s, RequestEvent event);        // its own history
}
```

`OutboundRequestService.press(type, id, actionId, answers, actor)` knows none of them. **A test walks every `SubjectType` and fails when one lacks its class, its permission, its
foreign key or its place in the list**, so a sixth cannot be half added.

| Subject | Where the button stands | Offered when | The filter | Its own facts | Its history |
|---|---|---|---|---|---|
| `MAINTENANCE_NEED` | the need's page | the need is live | type, priority, state, unit | as today | the need's events |
| `FORM_SUBMISSION` | the filing's page | after submit, or only after approval | the form, conditions on its fields | the ticked fields | the filing's log |
| `LOG_SHEET` | the head of the round's page | after submit, or only after approval | **log-sheet categories**, templates, units, conditions on the round's questions | round, unit, who and when, counts (read, warning, danger), the ticked questions | the round's log |
| `LOG_SHEET_ASSET` | the asset's row on the round's page, beside «بررسی ثبت‌ها» | the same, **and the asset has a reading** | **log-sheet categories**, templates, units, classes, conditions on that asset's answers, its severity included | the asset, its place, the ticked parameters with unit and severity | the round's log, naming the asset |
| `ASSET` | «وضعیت تجهیز» of that asset, and the asset card | the asset is active | classes, criticality | the asset, its place, its condition | none of its own: the request list filtered by asset |

**Which one to choose** is said on the button's page, because it is the question an administrator will have: *about what happened in this round* → the round or the asset in it;
*about the equipment, whatever round* → the asset; *work that somebody must follow to the end* → the maintenance need, which has states of its own. A button on a round is never a
second way to track work.

**Not generic pointers.** A `subject_type` + `subject_id` pair is shorter and lets a request point at nothing. Each subject has its own foreign key and exactly one is filled, as
`attachments` does since V75:

```sql
ALTER TABLE need_action_requests RENAME TO outbound_requests;   -- with its indexes and constraints
ALTER TABLE outbound_requests
    ALTER COLUMN need_id DROP NOT NULL,
    ADD COLUMN form_submission_id BIGINT REFERENCES form_submissions (id)   ON DELETE RESTRICT,
    ADD COLUMN log_sheet_id       BIGINT REFERENCES log_sheets (id)         ON DELETE RESTRICT,
    ADD COLUMN log_sheet_entry_id BIGINT REFERENCES log_sheet_entries (id)  ON DELETE RESTRICT,
    ADD COLUMN asset_id           BIGINT REFERENCES asset_entries (id)      ON DELETE RESTRICT,
    ADD COLUMN previous_request_id UUID REFERENCES outbound_requests (id)   ON DELETE SET NULL,
    ADD CONSTRAINT ck_outbound_requests_one_subject CHECK (
        num_nonnulls(need_id, form_submission_id, log_sheet_id, log_sheet_entry_id, asset_id) = 1);
-- and one partial unique index per subject for «فقط یک درخواست باز», as ux_need_action_requests_open today

CREATE TABLE outbound_action_roles (          -- who may press this button
    action_id BIGINT NOT NULL REFERENCES outbound_actions (id) ON DELETE CASCADE,
    role_id   BIGINT NOT NULL REFERENCES roles (id)            ON DELETE CASCADE,
    PRIMARY KEY (action_id, role_id));
```

- **The rename is this section's one change of an earlier decision** (it kept the old name). With five subjects `need_action_requests` would mislead every reader of `query.md`; it is one
  statement now and dearer every year. It ships with the move of phase 1. Only the columns of the subjects a phase ships are added in that phase.
- **What outsiders see does not change**: the path `/need-requests/{id}/status`, the key's switch and `need.action.requested.v1` stay. A request's id is a UUID, so the same call serves every
  subject. New envelopes: `form.action.requested.v1`, `round.action.requested.v1`, `round-asset.action.requested.v1`, `asset.action.requested.v1`, each with the same outer keys.

**Permissions, one for each subject and each effect**, so a new group can be given exactly one of them:

| | Send | View |
|---|---|---|
| need | `POST:/maintenance-needs/{id}/actions/{actionId}` (today's) | `GET:/maintenance-needs/{id}/views/{actionId}` |
| filing | `POST:/form-submissions/{id}/actions/{actionId}` | `GET:/form-submissions/{id}/views/{actionId}` |
| round | `POST:/log-sheets/{id}/actions/{actionId}` | `GET:/log-sheets/{id}/views/{actionId}` |
| asset in a round | `POST:/log-sheets/{id}/entries/{entryId}/actions/{actionId}` | `GET:/log-sheets/{id}/entries/{entryId}/views/{actionId}` |
| asset | `POST:/asset-entries/{id}/actions/{actionId}` | `GET:/asset-entries/{id}/views/{actionId}` |

Filing: at first whoever may approve filings. The other new ones: ADMIN only, until the roles page gives them. Four things must all agree at the press: the permission, the button's own roles
when it names any, the record's access rule, and the button's filter and conditions.

**One button for some people and some rounds only** (asked 2026-12-31: "one supervisor may have a button and another not; one button for the operations category, another for safety").
Two lists on the button, both about data and neither known to the code:

| | How | Example |
|---|---|---|
| **Who** | `outbound_action_roles`. The administrator picks roles, or ticks «همه‌ی دارندگان دسترسی» on purpose; an empty choice is refused, so a forgotten one never opens the button to everybody | «ارسال به HSE» for the role «ارسال‌کننده HSE» |
| **Where** | the category **frozen onto the round** (V19), so moving a template to another category later changes no old round; a round without a category matches only a button that names none | «ارسال به HSE» on «ایمنی», «ارسال خلاصه شیفت» on «بهره‌برداری» |

Two supervisors with the same role who must differ: a user may hold several roles, so one gets a small extra role that carries the send permission and is named on the button. **No list of single users on a button**:
it is forgotten when a person moves, and nobody can answer «who can send this?» from the roles page. A button hidden from somebody is refused by the server too. The buttons page shows both lists as columns.

**Panel or tablet** is set on each button, the panel alone at first. «مشاهده» suits the tablet; sending from it stays the last phase and only for a button chosen for it.

**Conditions are one piece of code.** «Offered only if the answers say so», a field that depends on another ([§84](#dependent-fields)) and the state conditions of bands (§36) ask the same question of
the same kind of answer. `domain/AnswerCondition` (the operators of `FieldGateOperators` and the evaluation) is taken out of the bands first and used by all three; a second evaluator for buttons is refused in review.

### Four complete examples

**1. A filing, sent.** «ثبت در کمیته انضباطی»: the scenario above. The button and what leaves:

```json
{ "subject": "FORM_SUBMISSION", "form": "hse-violation", "effect": "SEND", "target": "کمیته انضباطی",
  "offered": "AFTER_APPROVAL", "roles": ["سرپرست HSE"], "oneOpen": true,
  "when": { "match": "ALL", "conditions": [ { "field": "severity", "op": "in", "values": ["medium", "high"] } ] },
  "questions": [ { "key": "note", "label": "توضیح سرپرست", "kind": "LONG_TEXT", "required": true } ],
  "fields": ["severity", "violation_type", "person", "place"] }
```

```json
{ "specversion": "1.0", "id": "7d0e…", "type": "form.action.requested.v1", "source": "logsheet",
  "time": "2027-01-05T07:20:11Z", "subject": "form-submission/9120",
  "data": {
    "action": { "id": 12, "label": "ثبت در کمیته انضباطی" },
    "requestedBy": { "username": "m.rezaei", "personnelCode": "70011" },
    "filing": { "id": 9120, "number": null, "form": { "code": "hse-violation", "title": "ثبت تخلف HSE" },
                "unit": { "code": "U-UTIL", "name": "یوتیلیتی" }, "filedByPersonnelCode": "84512",
                "submittedAt": "2027-01-05T05:02:00Z", "approvedAt": "2027-01-05T07:18:40Z" },
    "fields": { "severity": { "code": "high", "label": "شدید" }, "violation_type": { "code": "ppe", "label": "نداشتن لوازم حفاظت فردی" },
                "person": { "code": "91177", "label": "…" }, "place": { "value": "کنار پمپ P-101A" } },
    "answers": { "note": "بار دوم در این ماه" }, "previousRequestId": null } }
```

The committee answers `201 {"no":"1405/331"}`; the filing shows «ثبت شد — شماره ۱۴۰۵/۳۳۱».

**2. A round, sent.** «ارسال خلاصه شیفت به اتوماسیون اداری» on the template «بازدید روزانه یوتیلیتی», after approval, for supervisors. The body is the round's counts and three ticked questions, never its
hundreds of readings: a system that needs those has the integration API.

**3. One asset in a round, sent.** «درخواست کالا» for the class «پمپ», only when «لرزش» is «خطر», asked with «کد کالا» and «تعداد». In a round of 51 assets it stands on the two rows whose vibration is in danger and on no other.
Mapped for a warehouse that has its own words:

```json
{ "Equipment": "P-101A", "Item": "BRG-6205", "Qty": 2, "Reason": "لرزش 9.8 mm/s، خطر", "RequestedBy": "70011", "Ref": "7d0e…" }
```

If the supervisor later rejects that reading (V87), the round says «درخواست کالا بر پایه ثبتی فرستاده شده که دیگر معتبر نیست», and nothing is called back.

**4. An asset, viewed.** «کالاهای مرتبط» on «وضعیت تجهیز» and beside the asset in a round, in the panel and on the tablet. Our server asks the warehouse with its own code for P-101A:

| کد کالا | نام | موجودی | محل |
|---|---|---|---|
| BRG-6205 | بلبرینگ 6205 | ۴۰ | انبار مرکزی |
| SEAL-32 | مکانیکال سیل ۳۲ | ۰ | انبار ۲ |

«از انبار مرکزی، ساعت ۱۰:۴۲». One definition may stand on several subjects when the question needs only the asset's code, so example 4 is written once and not twice.

### Order

| Order | | Needs from outside |
|---|---|---|
| 1 | phases 1 and 2 above: the move behind `ActionSubject`, the rename, and sending a filing (the HSE scenario) | the receiving system's keys |
| 2 | sending from a round, one asset in it, and an asset, in the panel | the same |
| 3 | «مشاهده» in the panel and on the tablet, with the mapping table | **one real request and answer, and a test environment, from the warehouse's team** |
| 4 | sending from the tablet, online, for delivered work | |

## Done means

Both «offered when» with each state; each «pressed by», in and out of the unit, with and without the permission; a condition that holds and one that does not, pressed by a hand-made request; two people at the same second; reopen, void and a second press with `previousRequestId`; a receiver that is slow, down, answers 4xx or without a number; a field the button uses, removed; a
filing with a personal list whose unticked fields appear nowhere in the stored body; every need button exactly as before. Documents: `outbound-requests.md`, `forms.md`, `security.md`, `schema.md`, `query.md`, `integration-api.md`, README. **Size:** medium. **Risk:** low to medium; the risky half is the move, and it is covered by today's tests.

---

<a id="media-quality"></a>

# 87. The quality of new photos, videos and voice recordings — **built 2026-12-31 (V85)**

*Raised as: "can we raise or lower the quality of saved photos, videos and voice recordings?"*

Three choices in «تنظیمات», one for each kind of media: «کم‌حجم», «استاندارد», «بالا». «استاندارد» is what every tablet did before, so nothing changes
until somebody chooses.

| | «کم‌حجم» | «استاندارد» | «بالا» |
|---|---|---|---|
| Photo | 1200 px, 0.7 | 1600 px, 0.8 | 2400 px, 0.85 |
| Video | 360p, 400 kbps, about 6 MB for two minutes | 480p, 700 kbps, about 11 MB | 540p, 1 Mbps, about 15 MB |
| Voice | 16 kbps | 24 kbps | 48 kbps |

The three questions, answered:

- **Who chooses?** The site, not the operator. A choice for a single capture would be forgotten at the moment it matters, and nobody could say why one picture is worse.
- **How far may it go?** Not below what still shows a gauge and clear speech beside a machine. A «بالا» video stops at 540p: at 720p it would reach the 15 MB ceiling before the
  two minutes are over, and a video cannot be re-encoded on the device afterwards. A «بالا» photo larger than 4 MB is taken again at «استاندارد», because the server refuses one above its limit.
- **Offline?** The levels come with bootstrap (`captureQuality`) and are read when a capture starts. A saved or queued file is never touched.

What a level means belongs to the app, so a better codec needs no server change. The upload of a photo in the panel is unchanged. An older server sends nothing and the tablet stays at «استاندارد».
Tests: `CaptureQualitySettingsIntegrationTest`, PWA `captureQuality.test.ts`, `mediaCapture.test.ts`.

---

<a id="calculated-next"></a>

<a id="after-calculated-fields"></a>
# 88. What a calculated field could do next — **not built; planned 2026-12-31**

*Raised as: "a plan with exact examples for improving the calculated field". What it does today, a group and an average included, is [§85](#two-step-formula) and [forms.md](forms.md#formula-groups).*

Four additions, each useful alone, none of them a formula box. In the suggested order:

| | Addition | Example | Size |
|---|---|---|---|
| **1** | A calculated field as an input of another | «اختلاف فشار = فشار خروجی − فشار ورودی», then «توان هیدرولیکی = اختلاف فشار × دبی ÷ ۳۶», then «راندمان = توان هیدرولیکی ÷ توان موتور × ۱۰۰» | medium |
| **2** | The time between two times | «مدت توقف (ساعت) = زمان راه‌اندازی − زمان توقف» | small |
| **3** | A number that a choice stands for | «حجم = ارتفاع سطح × مساحت مخزن», where «نوع مخزن» is a choice: A = 12.5, B = 28.3 | small to medium |
| **4** | The total of a column of a line group, on the form | «جمع ساعت کار = جمع ستون ساعت» | small to medium |

## 1. A calculated field as an input

**Use it only when the middle value is wanted for itself**, with its own unit, band and alarm. «اختلاف فشار» below 2 bar is a warning of its own, and it is seen in the report. When nobody asks for the middle value, a group in one field is shorter.

A pump, with the numbers an operator would type:

| Field | Kind | Value | |
|---|---|---|---|
| فشار ورودی، فشار خروجی (bar) | number | 2.1 and 8.4 | |
| دبی (m³/h)، توان موتور (kW) | number | 120 and 30 | |
| **اختلاف فشار** | خروجی − ورودی | **6.3** bar | below 2: warning, with its own alarm |
| **توان هیدرولیکی** | اختلاف فشار × دبی ÷ 36 | **21.0** kW | |
| **راندمان** | توان هیدرولیکی ÷ توان موتور × 100 | **70.0** % | below 55: warning |

```json
{ "v": 3, "op": "chained", "scale": 1,
  "expr": { "op": "multiply", "operands": [
      { "group": { "op": "divide", "operands": [ {"field": "hydraulic_power"}, {"field": "motor_power"} ] } }, { "const": "100" } ] } }
```

The field's own sentence stays one line, «راندمان = (توان هیدرولیکی ÷ توان موتور) × ۱۰۰», and each name in it is a value the reader sees on the same page.

- **The value that is shown is the value that is used**: the middle value rounded to its own decimals, not the hidden long number. Whoever checks the result by hand then gets the same answer. A group stays unrounded, because nobody sees it.
- **At most three deep, and no circle**; both refused when the field is saved, with the names: «راندمان به خودش برمی‌گردد: راندمان ← توان ← راندمان».
- **A missing input travels up.** Without «دبی» both «توان هیدرولیکی» and «راندمان» are «ورودی ناقص», and the message names «دبی», not «توان».
- The server computes in order of dependency (`CalculatedValues.stamp`), the tablet's preview in the same order (`calculation.ts`), and both are held together by new cases in `calculation-vectors.json`. Correcting «دبی» moves both results in one revision.
- Deleting or retyping a middle field is refused by `CalculatedFieldGuard`, as for any input. A calculated field one asset removes from itself is refused when another of that asset's fields needs it.
- An older tablet shows no preview and still delivers: the outer operation is a word it does not know, as in §85.

## 2 to 4

| | Typed | Stored rule | Result |
|---|---|---|---|
| between two times | توقف ۰۸:۱۰، راه‌اندازی ۱۴:۴۰ | `{"v":3,"op":"elapsed","unit":"HOURS","scale":1,"from":"stopped_at","to":"started_at"}` | **6.5** ساعت |
| a choice's number | نوع مخزن = B، ارتفاع سطح = 3.2 | an operand `{"choice":"tank_type","numbers":{"A":12.5,"B":28.3}}` in a `multiply` | **90.56** m³ |
| a column's total | سه ردیف نفر: ۴، ۴ و ۶٫۵ ساعت | an operand `{"column":{"group":"crew","field":"hours","op":"sum"}}` | **14.5** نفرساعت |

- **Between two times:** both of the type date-and-time; the result in minutes, hours or days. A negative result is «زمان پایان پیش از شروع است» and not a number. Date-only fields give whole days.
- **A choice's number:** the administrator writes one number beside each option, in the calculated field and not in the choice itself. An option without a number gives «ورودی ناقص». The table is frozen with the round, so tomorrow's correction does not change yesterday's result.
- **A column's total:** sum, average, least, most or count, over the rows that have the value. The fields of the lines themselves stay without formulas, as today.

## Stays out

A previous reading as an input (the rate-of-change limit does that, and the tablet may not hold it), another asset's values, «if … then …» inside a formula (a band with a state condition, or §84, says it better), and free text formulas.

## Done means

The shared cases equal in both languages: a chain of three with a rounding that a hidden number would change; a circle and a fourth level refused; a missing input at the bottom; a correction that moves two results; an alarm raised by a middle value; a round issued before the change, unchanged. No migration.
**Suggested order:** 1 and 2 together, then 3; 4 when a form asks for it.

---

<a id="form-equipment-and-units"></a>
# 89. A form that knows its equipment and its follow-up unit — **built 2027-01-02 (V92)**

> All four phases are built. The behaviour is in [forms.md](forms.md#equipment-card) (the card, [the unit field](forms.md#unit-field), [equipment nobody recognised](forms.md#awaiting-asset),
> [the owner of a need](forms.md#need-destination) and [its result](forms.md#need-result)), the access in [security.md](security.md) §7b. What follows is the plan, kept for its reasons. Decided differently:
> a unit is refused deletion when a field's **list** names it, a filing was referred to it or a need belongs to it, not when an old answer merely names it; the answer keeps its name.
> The signature of a filing covers what its filer wrote, so naming the equipment later does not make it stale.

*Raised as: "if a form has an equipment field, the form builder should say whether the history of that equipment is shown while the tablet is online", and then: "if a form has a field for the unit
responsible for the follow-up, we need a field type made of operational units, and a setting that lets the people of that unit see the form as well as the filing unit."*

**What it answers.** An operator of unit A walks past pump P-205 of unit B and sees an oil leak. This section is the chosen way to build what is left of [§38](#38-field-observations--a-defect-seen-in-passing-raised-as-a-maintenance-notification)
and [§53B](#cbm-offline): **no separate defect module**. The form builder, its offline drafts and photos, and the maintenance need ([forms.md](forms.md)) already carry a defect; four general additions make them enough, and every one of
them serves an inspection, a lubrication or a permit form as well. Choosing the equipment's own parameters offline (§53B) is not part of it.

| Phase | What | Size | New app | Migration |
|---|---|---|---|---|
| **1** | the equipment's present state and history under an equipment field | medium | yes | a permission only |
| **2** | the field type «واحد عملیاتی», and that unit seeing the filing | medium; **the riskiest**, it changes who sees a filing | yes | yes |
| **3** | the need goes to the right unit; filings whose equipment was not identified | medium | no | yes |
| **4** | the result of the work, in the reporter's own history | small to medium | yes | perhaps |

**All four in one release**, so that the tablets are updated once. If they are split, 3 without the choice «واحد انتخاب‌شده در فرم» needs neither 2 nor a new app.

## What happened before

| Matter | Then | Where |
|---|---|---|
| Equipment on a form | the answer and nothing about the equipment. In a round the same equipment has the asset card: open alarms, open needs, condition, last rounds and filings, «سوابق بیشتر» | `AssetCardService.cardsFor` / `history`, `AssetCardPanel.tsx` |
| Who sees a filing | plant-wide, its author, or whoever reaches `subject_unit_id`, which is always a copy of the filing unit | `FormAccessService.canView`, `FormSubmissionListQuery` |
| A field of operational units | none. A reference list can hold the names, and then the answer is a text no access rule can use | `FieldDataTypes.formLabels` |
| The unit of a need from a form | always the filing unit, so B's leak lands on A's list | `MaintenanceNeedService.apply` |
| Equipment not identified | the filing is stored with `AWAITING_IDENTIFICATION` and the raw code. **No need is raised, and no list shows such filings** | `AssetValues`, `MaintenanceNeedService.wanted` |
| The reporter | never hears what became of the report | |

## 1. The equipment's state and history under the field

Two settings on an `asset` field of a form, both off by default, both kept by `FieldValidationSupport.build`:

| Setting | Key | Shows, once the equipment is chosen |
|---|---|---|
| «نمایش وضعیت فعلی تجهیز» | `validation.showAssetState` | open alarms, open needs, condition, criticality |
| «نمایش سوابق اخیر» | `validation.showAssetHistory` | the last rounds and filings, and «سوابق بیشتر» |

They are two because a defect form wants the first and an inspection form the second. Example, after scanning P-205: «نیاز باز: نشت روغن، اولویت متوسط»، «آلارم باز: لرزش، هشدار»، and the last vibrations 5.1, 6.3, 7.2.
The operator sees that the leak is known. **The system never merges or refuses a second report**: two people may have seen two things.

- **The same card, not a second one.** `GET /api/forms/{id}/fields/{key}/assets/{assetId}/card` and `…/history`, with permissions of their own derived from `GET:/api/forms/{id}`; the panel's fill page through its own path, as its asset picker has today.
- **What the server checks, in this order:** the form is fillable by the caller; the field is an active equipment field of it with the setting on; the equipment resolves inside that field's coverage (`AssetFieldQueryService.resolve`).
- **Plant-wide search must not become plant-wide history.** With `onlineAssetSearchScope = ALL_ACTIVE` a filer can name any equipment. Outside the units of `AssetAccessService.visibleUnitIds` the answer carries the **reduced** state only,
  parameter and severity of an alarm, type and priority of a need ([security.md](security.md) §7b), and **no** rounds or filings, whatever the field says.
- **The history also obeys V83**: the switch `tablet.asset_history_enabled` and `CAP:TABLET_ASSET_HISTORY` on the tablet. The present state is never hidden by them, as in a round.
- **Online only.** Not stored on the tablet, `Cache-Control: no-store`. Offline the place says «سابقه فقط هنگام اتصال به سرور نمایش داده می‌شود». Filling, saving and submitting never wait for it; a slow or failed answer leaves one line and a «تلاش دوباره».
  Changing the equipment drops a late answer for the previous one.
- Header fields only in this phase. An equipment column of a line group has no room for a card.
- The settings live in the form as it is now, like the document list; they change what is shown, never what is stored. An older tablet ignores them.

## 2. The field type «واحد عملیاتی»

**The answer** is `{type: "unit", unitId, code, name}`, stamped by the server as equipment is, so a unit renamed later keeps its name in an old filing. One unit, not several. **A form field only** at first: not a class parameter, a round's question,
a line column or a lookup stage.

- **Which units are offered** (`validation.unitChoices`): every unit, or a list the author picks, such as «تعمیرات مکانیک» and «تعمیرات برق». `operational_units` has no active flag, so «every unit» means every row.
- **On the tablet** the choices travel with the form (`id`, `code`, `name`), so the field works offline. They are names only and carry no right.
- **The server judges the answer** against the filing's frozen list. A unit that was not offered is `VALIDATION_ERROR`, correct and resubmit. Deleting a unit that a filing or a field names is refused, as for other references.
- **A new name in `X-Client-Features`, `unit-field-v1`**, beside `conditional-v1`: an older app would draw a text box for a type it does not know, so a **new** filing is refused with the upgrade message, and a draft the server already holds is not.
  Publish such a form after the tablets are updated.

**The setting «واحد انتخاب‌شده در این فیلد هم فرم را ببیند»** is on the form, off by default, and names one unit field. The type without the setting is only an answer.

| Question | Decision |
|---|---|
| Who sees it | whoever reaches the chosen unit by today's rule: its own people, and supervisors of it and of its parents. The page permissions (`GET:/form-submissions`, …) are still needed |
| From when | the final submit. A draft is its author's and the filing unit's. On a form that requires approval it is seen while waiting, with its state |
| **What they may do** | **see it, and nothing else.** Editing, approving, voiding and reopening stay with the filing unit (`assertCanReview` keeps asking `subject_unit_id`). Work is started and closed on the maintenance need (phase 3) |
| A corrected unit | reopening takes the filing away from the follow-up unit; the next submit gives it to the unit chosen then |
| A voided filing | stays visible to it with its state, so nobody goes on working from a report that was withdrawn |
| Older filings | unchanged. The setting is read at submit and its result is stored on the filing, so switching it on or off never opens or closes what is already filed |
| The tablet | shows a person only their own filings, so the follow-up unit reads it **in the panel** |

**Storage.** `form_submissions.follow_up_unit_id`, nullable, a foreign key to `operational_units` with `RESTRICT`, written by the server alone at submit and cleared by a reopen; a partial index `(follow_up_unit_id, updated_at DESC)`.
`subject_unit_id` keeps its meaning, which is why review, alarms and the unit reports need no change. `form_definitions` gains the key of the field.

**One rule, every reader.** The danger is a reader that is forgotten, or widened too far:

| Reader | What changes |
|---|---|
| `FormAccessService.canView` / `requireVisible` | the one place the rule is written. Files (`AttachmentService.requireAttachmentReadable`) and reference documents follow by themselves |
| `requireVisibleForUpdate` | **must not widen.** It is the door of every change; the follow-up unit has to be refused there, not only by a hidden button |
| `FormSubmissionSubject` (buttons to other systems, V89) | sees through the same service. Pressing stays with who could press before, unless the button's own unit filter names the follow-up unit |
| `FormSubmissionListQuery`, its count and its Excel file | `subject_unit_id IN … OR follow_up_unit_id IN …` can lose the index order that keeps the list fast: write it as two bounded branches, and measure with and without rows ([performance.md](performance.md)). A filter «ارجاع‌شده به واحد من» and a column |
| The filing's page, its alarms, print and Word | follow the page |
| `ReportViewFactory` (SQL reports) | the same rule in `inScope`, with its test against the page for the three kinds of user |
| Integration API | `unitIds` keeps asking the filing unit; the follow-up unit is an additional published field |
| A lookup by number, V74 | unchanged: «واحدهای استعلام‌کننده» already answers it |

**The type itself** is also taught to `FormDataValidationSupport`, `AnswerText`, the Excel columns, the print markers, the SQL view of a form, the mapped bodies of a button, the conditions of §84 (a choice: «تعمیرات برق» opens a field) and the integration guide.

## 3. The need goes to the right unit

`MaintenanceNeedMapping` gains «مقصد نیاز»:

| Choice | The need belongs to |
|---|---|
| «واحد ثبت‌کننده» (default, today) | the filing unit |
| «واحد مسئول تجهیز» | the units of the equipment's location through `location_units`; when that location has none, of its nearest parent location that has |
| «واحد انتخاب‌شده در فرم» | the unit field's answer. **Left empty, the equipment's unit** |

Whenever nothing is found, the filing unit, so a need is never without an owner.

- **Several owners are possible**, because a location may belong to several units. `maintenance_need_units (need_id, unit_id, role)` with `OWNER` (sees and moves) and `REPORTER` (the filing unit: sees only). `operational_unit_id` stays as the
  first owner for what reads one unit. An existing need gets one `OWNER` row and behaves as today.
- **Every reader of a need's unit moves to it together**: the list, its counts, page and file; `requireInScope` and the transitions; «کارهای مانده»; the asset card's full or reduced need; the buttons; the SQL view.
- **The owner sees this report and not A's other filings**: on the need's page its type, priority, description, and the files of **one** picture field the mapping names (`photoField`), read through the need and only those. The whole filing opens only with phase 2's setting.
- A need still `OPEN` follows its corrected filing, its owner included. One that a person has started stays where it is.
- An alarm raised by a form line keeps the filing unit. Moving alarms is another decision ([alarms.md](alarms.md) §6).
- **«موارد مشابه باز»** on a need's page: other open needs of the same equipment that the viewer may see. Offline nobody can be warned before filing, so a person decides here. Joining is «لغو» with a note naming the other need; nothing is merged by the system.

**«منتظر شناسایی تجهیز».** A filing accepted with unidentified equipment is marked at submit (a flag with a partial index, filled once for existing filings; never a scan of `form_data`). A list in the panel with the usual Excel file and «شناسه»
shows the raw code or tag, the form, the filer, the unit and the time. A supervisor of the filing unit picks the equipment, with a permission of its own. The answer then holds the equipment **and** the raw text and who identified it, the former
answer goes to the filing's revisions, and the need and the line alarms are judged as at submit. It is never guessed from a similar code.

## 4. The reporter hears the result

Beside the filing in the operator's own history: «باز»، «در حال انجام» or «انجام شد: واشر عوض شد، ۱۴۰۵/۱۰/۱۵». Only for the filer's own filings; type, state, time and the closing note, without who closed it.

- It travels in `GET /api/form-submissions/changes`. That feed is ordered by `history_position`, which moves when the **filing** changes, so a need that moves must move its filing's position too; otherwise the tablet never asks again. Kept on the tablet, so it reads offline as of the last contact.
- **The one who closes is told that the reporter reads the note**, beside the box. Notes written before this is installed are not sent: their authors did not know.
- A filing that has aged out of the tablet is not brought back by its result.

## Without any code, today

A form «اعلام خرابی» with equipment (scan, offline capture, plant-wide online search), kind of defect, severity, text and a picture, and «تولید نیاز نگهداری» mapped to them. What is missing is exactly the above: the need stays with the filing unit, and the reporter is not answered.
A pilot in one unit shows which kinds of defect and which units are really needed.

## Done means

- **Access, for every reader of the table in 2**: the follow-up unit sees the filing sent to it and **not** another one of the same filing unit; it is refused every change, by a direct request too; a unit no longer chosen is refused, its files included; list, page, file and SQL view agree for a plant-wide, a scoped and a unit-less user.
- **No leak through the card**: equipment outside the caller's units gives the reduced state and no history; an equipment id outside the field's coverage is refused; with the V83 switch off there is no history and the alarms remain.
- **Offline**: a filing with a unit field and an unidentified tag is filled, the app closed and opened, and delivered once; the card's absence stops nothing; an answer lost on the way makes neither a second filing nor a second need.
- **Destinations**: one owner, two owners, none; the field empty; corrected before and after the work began; voided and restored.
- **Old data and old apps**: filings, needs and mappings from before behave as before; an app without `unit-field-v1` delivers its drafts and starts no new filing of such a form.
- The list and the needs measured on representative data before and after. `schema.md` with its DDL, `query.md` (needs and filings), `security.md`, `forms.md`, `hierarchy.md`, `reports.md`, `integration-api.md` and the PWA's documents move with the change.

## Left out on purpose

Approval by the follow-up unit; more than one follow-up unit in one field; «همان مورد است» on the tablet; the follow-up unit's filings on the tablet; merging two needs; a defect code list per equipment class (§38), which a reference list already serves.
