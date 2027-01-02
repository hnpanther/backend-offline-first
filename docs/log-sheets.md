# Log Sheets — the Business Model

A **log sheet** is one round of readings: an operator walks a set of equipment, scans each NFC
tag, records the readings, and submits. Ad-hoc field forms (V29–V32) are a separate object —
not a round, not a template-less sheet — documented in [schema.md](schema.md) and
[security.md](security.md).

This document covers how one is created, every state it can be in, what moves it between them,
and every endpoint that touches it.

---

# 1. Template → Log Sheet

A **template** describes a round that repeats. A **log sheet** is one occurrence of it.

```
LogSheetTemplate                          LogSheet (one per occurrence)
  scope: where               ─┐            entries: one row per asset
  class: which readings       ├─ generate ─►  frozen asset list
  operational unit: who       │             frozen field definitions
  recurrence: how often      ─┘             own status and deadline
```

## What a template holds

| Field | Meaning |
|---|---|
| `scope_type` + `scope_id` | Where: `LOCATION` / `SYSTEM` / `MAIN_FUNCTION` / `SUB_FUNCTION` + that row's id |
| `class_id` | Which class of asset is read, which decides the form |
| `operational_unit_id` | Which unit is responsible |
| `restrict_scope_to_unit` | Whether to additionally filter to that unit's own locations |
| `asset_selection_mode` | `SCOPE` or `EXPLICIT` |
| `generation_mode` | `MANUAL` or `SCHEDULED` |
| `recurrence_unit` × `recurrence_every` | `MINUTE`/`HOUR`/`DAY`/`WEEK`/`MONTH` × N |
| `completion_window_minutes` | How long a generated sheet stays open |
| `schedule_active`, `next_run_at`, `last_run_at` | Scheduler state |

Creating and editing templates is restricted to **ADMIN and HIGH_USER**. A template decides
what the plant records; it is not an operational setting.

## SCOPE vs EXPLICIT

```java
if (template.getAssetSelectionMode() == AssetSelectionMode.EXPLICIT) {
    return resolveExplicitAssets(template);   // the frozen list in log_sheet_template_assets
}
return resolveScopedAssets(template);         // resolved from the hierarchy, now
```

| Mode | Assets on each generated sheet |
|---|---|
| **`SCOPE`** (default) | Resolved from the hierarchy **at generation time** — new equipment installed under the scope appears on the next round automatically |
| **`EXPLICIT`** | A hand-picked list in `log_sheet_template_assets` — never grows by itself |

`SCOPE` is right for "every pump in Unit 3." `EXPLICIT` is right for a specific list somebody
curated and does not want silently extended.

**Inactive assets are skipped in both modes.** A retired pump must not appear on tomorrow's round.

<a id="inactive-in-a-list"></a>
**A hand-picked list says so (V92, issue R-88).** A `SCOPE` template takes the replacement by itself. In an `EXPLICIT` one the position used to leave the rounds without a word,
and the round still read as complete. Now (`TemplateCoverageService`):

- making an asset inactive names the active hand-picked templates that hold it, in the dialog, before the save;
- «قالب‌های لاگ‌شیت» marks such a template with the number of its inactive assets, and a filter lists them all, also those from before;
- the template's asset page offers «جایگزینی» with the active asset of the **same position**, when there is one. It changes that one row
  (`POST /log-sheet-templates/{id}/assets/{assetId}/replace`, a permission of its own) and is in the next round, not in one already issued.

Nothing is replaced by itself: a position may be out of service on purpose, and reactivating the asset brings it back. Saving a template whose list holds an inactive asset is
allowed; adding a new inactive one is not.

## How many assets one sheet may hold

`app.log-sheets.max-assets-per-sheet` (300) and `app.log-sheets.warn-assets-per-sheet` (150).
Nothing bounded this before: a `SCOPE` template resolves to however many assets the hierarchy
holds, and the count grows on its own as the plant does.

**The maximum is refused in one place and only warned about in another, and that is the design.**

| Where | Behaviour | Why |
|---|---|---|
| Saving a template, creating a custom sheet | **Refused** above the maximum, with the actual count and the limit in the message | A person is at the scope picker. Narrowing it now costs one edit |
| The preview page (`/log-sheet-templates/{id}/preview-assets`) | A banner above the count | The only screen that shows what a `SCOPE` template currently resolves to |
| The scheduler | **Generates anyway**, and warns naming the template | A `SCOPE` template re-resolves every run, so one that passed validation crosses the limit the day new equipment is registered — with nobody having edited it. Refusing would mean the round silently does not happen and the shift finds no work, with nothing to look at but an absence |

What actually breaks first is not the database. It is the tablet, where saving one asset rewrites
the whole entries array into IndexedDB. Then the round itself: a sheet is one operator's claim,
and one that cannot be finished in a shift cannot be split between two people either.

A third reason used to come first and no longer applies: the web fill page rendered every entry in
one form and resubmitted all of them on every save, so past Tomcat's `max-parameter-count` the
extra parameters were dropped *silently*. It now edits one asset at a time in a dialog that posts
only that asset. Noted rather than dropped because the ceiling was set partly for it — see
[roadmap.md §8c](roadmap.md#8c-each-dialog-save-reads-the-whole-sheet-three-times--built-2026-12-17) for the cost the
page pays in its place.

`max <= 0` disables the refusal for a site that genuinely wants one enormous sheet. The warning
still fires.

## Template equipment parameters

Open the template's equipment preview. **Equipment in scope** lists the active assets; **Class rules** sets the default and each actual class's checklist. In ONLY mode a checked binding enters the form. In ALL_EXCEPT mode a check excludes it and a newly defined field enters future rounds automatically. A subclass checklist includes its inherited fields. **Equipment form** shows the resolved result for a searched asset and lets template managers override individual fields. Use Preview changes to check the unsaved result, then Save changes to apply it. Access follows the template's existing unit and management grants.

Selection runs after the class chain and FULL/RANGES_ONLY overlays. An asset exception can select an asset-only field or keep its own alarm limits, but cannot restore a field removed from the asset. A conditional alarm requires its controlling field on the same entry. An exception for temporarily inactive equipment is retained across edits and applies again if the equipment returns to scope. An explicitly filtered round with no selected measurements for an asset requires acknowledgement for that asset. Acknowledgement keeps the equipment row with zero input fields; it records no reading or proof of inspection. NONE templates still ask only their round-level questions.

An existing template starts with all effective fields. A **custom sheet without a template** also freezes all effective fields for the active assets selected at creation, including FULL-only fields on an empty class. A sheet issued before V38 uses its existing class/delta snapshot and its historical fallback. A later edit to the template, labels or limits has no effect on an issued V38 sheet.

The tablet advertises `X-Entry-Schema: 1`. Older builds cannot claim or fetch filtered rounds; their inbox omits them. A full bundle carries the final dictionary on the sheet. An empty list is authoritative. Web fill, progress, final validation, alarms, signatures and attachments use the issued definition. Unissued answer keys receive a correctable per-item rejection before data or workflow changes. Round-level questions use their existing snapshot.

### Opening a large round in the web panel

Above 12 assets or 120 equipment fields the opening response contains searchable equipment cards, stored progress and round-level questions. Opening a card or its editor fetches `GET /log-sheets/{id}/entries/{entryId}/editor` from the panel server. It uses the fill permission, verifies the actor's completion access and checks the entry belongs to the sheet. The browser keeps the loaded editor and its upload controls for subsequent opens. Styles, scripts, typefaces and requests are local to the deployment. The web panel requires access to that server; a previously downloaded PWA round can be filled disconnected.

## Two things are frozen at generation

This is the design decision that makes historical data trustworthy.

1. **The asset list.** `log_sheet_entries` rows are written when the sheet is generated.
   Installing new equipment afterwards does not retroactively add it to a round already issued.

2. **The field definitions.** `log_sheets.field_definitions_snapshot` (JSONB) holds the form
   schema as it was. Change a warning band today and last month's sheet still renders — and
   still *re-validates* — exactly as the operator saw it.

3. **The per-asset bands.** `log_sheets.field_overrides_snapshot` (JSONB, V5) holds whatever an
   individual asset overrode, keyed by asset id. Re-tuning one pump's danger range next month
   does not re-judge the readings taken from it today, for the same reason as above. A hint that
   differs from the class rides in that same entry as `helpText`, including an explicit null
   when the asset cleared a class sentence; a hint that still equals the class is not stored.

   The snapshot captures **the classes of the assets actually resolved**, never the template's
   own class. Since sub-classes exist those differ, and an entry whose class is missing from the
   snapshot renders an empty form with no error anywhere — AGENTS.md #145.

   **Reading it is not optional, and the method that forgets is the one that looks right.**
   `LogSheetFieldDefinitionsService.resolveForClass` answers *the class's* schema;
   `resolveForEntry`, `resolveForAsset` and `groupByAsset` answer *this asset's*. Every path
   that renders a form, validates a submission or stores form data must use the second group.
   (`groupByClass` used to sit beside them and is deliberately deleted — it had no callers left
   after the fix below, and a map keyed by class cannot answer what an asset's schema is.)
   Resolving by class is not merely a cosmetic difference:

   | Path | What class-only resolution does |
   |---|---|
   | Fill page / detail page | Shows the class's band while the server grades against the asset's |
   | `storableFormData` | **Drops** a field a `FULL` asset added — the operator's value never reaches the database |
   | Submission validation | Requires a field the asset removed; ignores one it added |
   | Attachment upload | Refuses a photo field the asset added, as "not part of this asset's class" |
   | `EntrySeverityBackfillRunner` | **Writes** `max_severity` from the class's band — the only one of these that persists the wrong answer |
   | Asset status requests | A `FULL` asset's own `status` field matches no class key, so the recorded state changes nothing (§5) |

   None of these raise an error. The per-asset resolution existed and was tested for months
   before anything called it, because a resolver with no callers passes every test written
   against the resolver — see AGENTS.md #146.

Without the snapshot, every historical reading would silently re-interpret itself each time an
engineer adjusted a limit, and an audit of "what did we know at the time" would be impossible.

`template_name` and `scope_summary` are copied onto the sheet for the same reason: renaming a
template must not rewrite the history of rounds run under the old name.

## Scheduled generation

`LogSheetScheduler.generateDueSheets()` runs every 60 s and picks up templates where
`generation_mode = SCHEDULED AND schedule_active AND next_run_at <= now`.

Backfill after an outage is capped by `app.scheduler.log-sheet-max-backfill`, **default 0** —
no backfill. Nobody walked the plant during the outage; manufacturing sheets that claim
otherwise would be worse than the gap. See [jobs.md](jobs.md#log-sheet-generation).

---

# 2. The state machine

```
                          generate
                             │
                             ▼
      ┌──────────────────► PENDING ◄──────────────────┐
      │                   (in the pool)               │
      │                    │       │                  │
      │              claim │       │ assign           │ release
      │                    ▼       ▼                  │
      │                  ASSIGNED ─────────────────►──┘
      │                     │
      │               start │ (first draft save)
      │                     ▼
      │                IN_PROGRESS
      │                     │
      │            complete │ / submit
      │                     ▼
      │  unvoid         SUBMITTED ──── void ────► VOIDED
      └──────────────────── │ ◄─────────────────────┘
                            │
                     reopen │ / admin-reopen
                            └──────────────► ASSIGNED / PENDING

  From PENDING / ASSIGNED / IN_PROGRESS:
      due_at passes             ──► EXPIRED   ──┐ extend
      cancel                    ──► CANCELLED ──┘

  Review, laid on top of completion:
      SUBMITTED ──── approve ────► APPROVED
          ▲                           │
          └──────── unapprove ────────┘

      void / reopen / extend all REFUSE an APPROVED sheet: it must be
      unapproved first, so the history says who withdrew the sign-off.
```

## The eight states

| Status | Meaning | Who can act |
|---|---|---|
| `PENDING` | Generated, in the **pool**, nobody has it | Any eligible operator may claim; a supervisor may assign |
| `ASSIGNED` | Somebody owns it, no data yet | The assignee; a supervisor may reassign or take over |
| `IN_PROGRESS` | Work has started — a web draft saved, or a tablet's first progress report | The assignee |
| `SUBMITTED` | Completed, **awaiting review** | Supervisor may approve, void or reopen |
| `APPROVED` | Completed and **accepted by a supervisor** | Supervisor may withdraw the approval; nothing else |
| `VOIDED` | Submitted, then rejected as invalid. Its readings leave the breach report at once and **the alarms derived from them are recomputed** — [alarms.md](alarms.md) says what that closes, keeps or even raises, and the three things a void does not reach | Supervisor may un-void |
| `EXPIRED` | Deadline passed. **Every overdue round expires, whatever it recorded** — the readings stay, the round is simply not submitted | Supervisor may extend, which reopens it with its values intact |
| `CANCELLED` | Called off deliberately | Supervisor may extend, which reopens it |

**`EXPIRED` and `CANCELLED` are different facts and must stay separate.** A deadline that
passed is a compliance failure; a round somebody deliberately called off is not. Merging them
made the compliance report count deliberate cancellations as missed rounds, and since 2026-12-22
a cancelled round is not in the compliance rate at all ([reports.md](reports.md) §2).

## The round's own questions

Beside the readings taken per asset, a round can carry questions of its own — «آیا همه لوله‌ها
بازدید شد؟», asked once per sheet rather than once per pump (V9).

```
GET  /log-sheet-templates/{id}/fields           the editor, for a TEMPLATE's questions
POST /log-sheet-templates/{id}/fields           add
POST /log-sheet-templates/{id}/fields/{fieldId}        edit
POST /log-sheet-templates/{id}/fields/{fieldId}/state  switch off / on
POST /log-sheet-templates/{id}/fields/{fieldId}/delete hard delete, refused once answered

GET  /log-sheets/{id}/fields                    the same editor, for a CUSTOM sheet's own  (V10)
POST /log-sheets/{id}/fields                    add
POST /log-sheets/{id}/fields/{fieldId}                 edit
POST /log-sheets/{id}/fields/{fieldId}/state           switch off / on
POST /log-sheets/{id}/fields/{fieldId}/delete          hard delete, refused once answered

POST /log-sheets/{id}/sheet-form/draft          save just these answers
POST /log-sheets/{id}/attachments               media for one, with NO assetId        (V10)
```

**Read-only text (V63).** The same editor, the class field page, and an asset's parameter page can place a plain text among those fields. It is not a question: no key, no answer, not required. At most 20 active texts, 2000 characters, retired rather than deleted. A round freezes them into `layout_snapshot` when it is raised — the template's and the class's and any asset's own — and the bundle sends that copy as `layout`. A custom sheet's question texts stay live until the first answer. A tablet that does not send `X-Client-Features: layout-v1` cannot claim or download a round that has one (`409`, `CLIENT_UPGRADE_REQUIRED`). A round already on the device still delivers. The panel shows the text on the fill page and in each asset's dialog. The detail page shows the recorded values and does not repeat the text.

**One page, two owners.** Both editors render `log-sheet-questions.html`; what differs is supplied
by the controller — the title, where «back» goes, and the sentence saying who inherits the list.
The markup is identical, and two copies of it would drift the first time either grew a control.

**They are field definitions with a different owner**, which is what keeps the feature small:
`FieldValidationSupport`, `FormDataValidationSupport`, `FieldDefinitionSnapshot` and every fill
control take them unchanged. The owner is a **template** (every round raised from it asks these)
or a **sheet** (that one round asks these). See [schema.md](schema.md#log_sheet_fields).

**A round freezes them when it is raised**, into `log_sheets.sheet_field_definitions_snapshot` —
the same rule the per-asset schema has followed since V1, and for the same reason: editing a
question next month must not re-describe a round that has already been walked. That freeze
includes the optional hint (`help_text`, V54): the sentence the operator sees beside the
question is the one the round was raised with. A hint is plain text, not an answer.

**Where a new field type is offered.** Five surfaces: a class parameter, an asset's own
parameters, a log-sheet question, a form field, and a form line column. `asset` and `lines`
are not offered on a class parameter or on an asset's own parameters — that row already
belongs to one asset. `lines` is a form field only. `asset` is a form field, a form line
column, and a log-sheet question (`FieldDataTypes.questionLabels`). An asset question is
stamped on save the same way a form asset field is. While the tablet is connected it searches
`GET /api/log-sheets/{id}/fields/{key}/assets`, which reuses `GET:/api/log-sheets/{id}/bundle`
and the question frozen on the round. The tablet does not yet lease an offline directory for
a round's own asset question, so that search needs the site server.



**A custom sheet cannot freeze that early**, because it is created *before* its questions are
written onto it. So it resolves them live, stays editable while nobody has answered, and **freezes
at the first answer** — from the very list that answer was validated against, not a second read
of an editable table. Its editor then closes, and says so rather than accepting edits it could no
longer deliver. Four rules guard every write to it; they are tabulated in
[schema.md](schema.md#log_sheet_fields), and the one worth repeating here is that a
template-raised round refuses this editor outright, because its questions have an owner already.

**The answers live in `log_sheets.sheet_form_data`**, stored through the same funnel as an entry's
`form_data` — `retainKnownKeys` against the frozen questions, then `answeredOnly` — so a key the
round never asked cannot be written and a round nobody answered holds null rather than a map of
blanks.

**Where they appear.** At the **end** of the web fill page, before submit: «آیا همه لوله‌ها
بازدید شد؟» is only answerable once they have been. They are inside the fill form, so
«تأیید نهایی» and «ذخیره توضیحات و پرسش‌ها» carry them too; the button in the section's own
header saves only this section, without leaving the page, and swaps in the block the **server**
re-rendered.

**Three rules the write path keeps**, each of which has cost this codebase a defect elsewhere:

- **Null is "not submitted", not "cleared".** The per-asset dialog saves one asset and must leave
  the round-level answers exactly where they were.
- **An empty map and null are one value.** Otherwise submitting an untouched empty form would
  compare unequal to the stored null, write a revision of nothing, and move authorship.
- **Authorship moves only when the answers do** (AGENTS.md #20), and the history row hangs off the
  same decision.

**A round-level question may be a photo, a video, a voice note or a coordinate** (V10). The
control is the same one an asset's media field uses; what changes is the owner — the attachment is
stored with `attachments.asset_id` NULL, the reference is adopted into `sheet_form_data` rather
than into an entry's `form_data`, and the per-field ceiling counts round-level media separately
from any asset's. This is what makes an **asset-less** round useful at all: an area inspection's
evidence is the photograph. The upload endpoints take `assetId` as optional on both surfaces —
`POST /log-sheets/{id}/attachments` on the web and `POST /api/attachments` from a tablet — and an
older client that always sends it behaves exactly as before.

Uploading a round-level file does **not** claim to have answered the question:
`sheet_form_updated_at` moves because a reference is an answer, but
`sheet_form_filled_by_user_id` is left alone. Whoever uploaded the file is already on the
attachment row, and crediting them with the answers would overwrite the person who gave them
(AGENTS.md #20, one owner over).

**Authorship is the sheet's own**: `sheet_form_filled_by_user_id`, `sheet_form_updated_at`,
`sheet_form_source`. Not `draft_saved_by_user_id`, which moves on every per-asset dialog save and
every tablet progress push — reusing it would credit a round-level answer to whoever last touched
any asset on the round.

**A correction keeps what it replaced**, in `log_sheet_revisions`, shown collapsed on the sheet's
detail page. A first fill writes nothing there.

### A question or a parameter that waits for another answer (2026-12-31)

A question of the round may wait for another question, and a parameter of an asset for another parameter of the same asset ([forms.md](forms.md#dependent-fields)).
For a round that means:

- every write path — the tablet's progress and final submission, the panel's dialog, the round's questions, a supervisor's correction — drops the answer of a field
  that is not asked (`StorableAnswers`) before the calculated values and the severity are worked out. A parameter that was not asked has no reading, so it neither
  counts for an alarm nor resets one ([alarms.md](alarms.md));
- «بدون پاسخ پرسش‌های اجباری، لاگ شیت تکمیل نشود» and the required fields of an asset ask only for what is asked;
- the condition is frozen with the round. A round raised yesterday does not know a condition added today;
- **a round that has one goes only to an app that names `conditional-v1`**: an older one is refused the bundle and the claim (`409`, `CLIENT_UPGRADE_REQUIRED`), and work
  already on the device is delivered;
- a photograph taken for a field whose opening answer has not reached the server yet waits, and is attached when that answer arrives.

### `required`, and the switch that makes it a condition of completion (V79)

**By default `required` is judged on exactly one request.** The editor offers `required` and the validator honours it — on
**`POST /log-sheets/{id}/sheet-form/draft` and nowhere else**. That is the one request a person
makes *in order to* answer these questions, so "you have not answered this" is help: they are
looking at the form and the fix is one field away.

Every other path checks the **shape** of the answers it was given and nothing about what is
missing — the web draft, the web completion, the tablet's final submission and its progress
pushes. This is the rule, not an omission. The alternative was a required question that could
refuse a submission, which means a day's readings held hostage, offline, with the operator
standing at the equipment and no way to resolve it. A malformed answer is still refused
everywhere, because a value that is not a number could not be stored or reported at all.

Because enforcement sits there and only there, switching `required` on needs **no rollout
window**: an older tablet that does not know the round-level form simply never sends one, and
nothing it does is refused. The "rollout constraint" [roadmap §24](roadmap.md) warned about is
removed by this rule rather than managed.

The refusal reaches the operator as a sentence rather than as a status code: the fill page's
small saves are `fetch` calls with `redirect: 'manual'`, so the usual flash-and-redirect would
show them a message about an expired session. `FragmentRequestException` answers that one
endpoint with **422 and the Persian sentence as the body**, which `log-sheet-fill.js` shows in
place.

**«بدون پاسخ پرسش‌های اجباری، لاگ شیت تکمیل نشود» (V79, roadmap §44).** A switch («شرط تکمیل لاگ شیت») beside the questions, on the
template's questions page and on a custom round's own, off by default. With it on, a round is not
completed while one of its required round-level questions is unanswered. It is the same rule in three places:

- **Frozen like the questions**: `log_sheets.require_round_answers` is copied from the template when
  the round is raised, so switching it later changes only rounds raised afterwards. A custom round
  carries it itself and can change it until its first answer.
- **The tablet checks it offline**, before the confirmation, and names the unanswered questions. The
  bundle carries `requireRoundAnswers`; an older tablet ignores the field and learns from the server.
- **The server is the boundary**: the panel's completion is refused with the names, and the batch
  endpoint answers `VALIDATION_ERROR`, which the tablet shows as correct-and-send-again. Nothing is
  lost: the round stays open with its readings on the tablet.

What it never does: **an asset with no reading never blocks a completion** (the owner's decision), and
«پایان ناتمام با دلیل» ([below](#excuses)) is let through with questions unanswered. That is the way out
for an operator who cannot answer. `RoundCompletionRuleIntegrationTest`.

### On the mobile contract

**Downward, one additive field: `context.sheetFieldDefinitions`.** `LogSheetBundleDto.sheet`
serialises the whole sheet entity, so the frozen questions and the current answers have travelled
since the columns existed — but a **custom** sheet has no frozen copy until its first answer (its
questions are written after it is created, and freeze when somebody answers), so the column alone
sent a tablet an empty round, and nobody could give the first answer to questions they were never
shown. The bundle's context now carries the list resolved by `LogSheetFieldService.resolveForSheet`
— the frozen copy when there is one, the live list otherwise — which is exactly what the web fill
page shows. It is resolved per request and **never written onto the sheet**: reading a bundle must
not freeze wording an approver may still change. The tablet prefers it and falls back to the column
for an older server. Upward
the contract grew **one additive field**, `sheetFormData`, on the submit payload and on the
progress push. An absent key means "this client did not carry them", never "clear them", so an
older build keeps submitting without wiping what the panel stored.

The two paths differ in exactly one way:

| | Judged how | Refusal |
|---|---|---|
| `POST /api/log-sheets/batch` | **shape only** — a required question never refuses a submission | `VALIDATION_ERROR` — the one outcome the app offers "correct and resubmit" for |
| `POST /api/log-sheets/progress` | **shape only** | `VALIDATION_ERROR`, same classification |

Neither path judges completeness, for the reason above: this is the last request a walked round
ever makes. A round being walked is partial by definition anyway, so applying a completeness check
to a push would refuse every one of them until the last.

**A push may now carry no entries at all.** A round can be walked and reported with nothing
touched but its own questions — the operator answers «آیا همه لوله‌ها بازدید شد؟» first — and
`NO_CHANGE` now means neither an edited asset nor an answer, rather than an empty `entries` list.

## Approval — the review step after completion

A completed round is **delivered**, not **accepted**. `APPROVED` records that a supervisor read
it and signed it off.

```
POST /log-sheets/{id}/approve     SUBMITTED → APPROVED   (comment optional)
POST /log-sheets/{id}/unapprove   APPROVED  → SUBMITTED  (comment optional)
```

`approved_at` and `approved_by_user_id` are set together with the status and cleared together
with it — the same pattern as every other transition's companion timestamp.

**The approver may be the person who completed the round.** No check forbids it, deliberately: on
a small site the supervisor often walks the round themselves, and a rule that made the common case
impossible would only teach people to complete rounds under somebody else's login.

**One door in, one door out.** `APPROVED` is reachable only from `SUBMITTED` and leaves only to
`SUBMITTED`. `void`, `reopen` and `extend` all refuse it — so a round that is to be reopened or
voided must have its approval withdrawn first, and the history says who withdrew it and why. The
alternative — letting `void` take an approved sheet directly — loses the fact that somebody had
accepted it.

**And since V8, only the system administrator holds the key to that door.** `/approve` is granted
as before — a supervisor reviews and accepts their own unit's rounds — but `/unapprove` is
`ADMIN`'s alone by default. Put beside the paragraph above, that has a consequence worth stating
plainly rather than discovering: **a supervisor who approves a round by mistake cannot undo it,
and cannot void, reopen or extend it either.** The round is frozen until an administrator
withdraws the approval. The approve modal says so before the button is pressed; it used to
promise the opposite.

An administrator may grant the withdrawal onward, and that takes **two** grants rather than one —
the permission *and* `CAP:SUPERVISE_ANY_UNIT` or a real supervisor relationship, because
`requireSupervisorOrAdmin` asks a second question underneath the authority check. See
[security.md § And one taken away again](security.md#and-one-taken-away-again-withdrawing-an-approval-v8)
for the migration, the reasoning and the mitigation that was declined.

**A late offline submission cannot overwrite an approved round.** `COMPLETABLE_STATUSES`
deliberately excludes `APPROVED`, so a tablet that has been offline since before the approval gets
its payload preserved as a **void submission** (§6) rather than silently replacing reviewed work.

### Why this is a status, and what that costs

It is a lifecycle state, and this schema already models lifecycle in `status` with a companion
timestamp per transition. A nullable `approved_at` alone would have been cheaper — no condition
anywhere would have needed touching — but it would have left "what does `status = VOIDED` with
`approved_at` set mean?" permanently open.

The cost is that **every condition asking "was this round completed" now has to accept two
values**, and there are about forty of them across services, reports and templates. A missed one
is silent: no error, just a smaller number in a report about a plant. So the rule is mechanical
rather than remembered:

- `LogSheetStatus.COMPLETED_STATUSES` / `isCompleted()` is the **only** way to ask.
- `LogSheetViewHelper.isCompleted / isAwaitingApproval / isApproved` are the only way a template
  asks — no template names a status itself.
- [`CompletedStatusConditionTest`](../src/test/java/com/hnp/backendofflinefirst/CompletedStatusConditionTest.java)
  **fails the build** for anything naming `SUBMITTED` alone outside a short allow-list of files
  that hold genuine transition guards (`LogSheetAssignmentService`, `LogSheetService`,
  `LogSheetStatus`, `LogSheetViewHelper`).

`isAwaitingApproval(status)` means *exactly* `SUBMITTED` and is the precondition for approve, void
and reopen alike. It exists so the buttons and the service can never disagree — a supervisor
offered an action the service will refuse is worse than not being offered it.

**No backfill.** Every pre-existing `SUBMITTED` sheet stayed `SUBMITTED`; nobody approved them,
and stamping an approval nobody performed would be inventing a review. Expect the "awaiting
approval" figure to be large on the first day. That number is true.

**On the tablet.** `APPROVED` is a delivered round and the PWA treats it exactly as `SUBMITTED`
(`isCompletedServerStatus`). The danger there is not different behaviour on purpose but different
behaviour by *falling through*: an unhandled status makes `alignLocalWorkflowWithServer` return
null — "nothing to do" — which leaves a stale local draft alive for a round the server has
closed. See the PWA's `docs/sync.md`.

## Expiry no longer branches on whether data exists

```java
logSheetService.tryExpireOverdue(sheet.getId(), now);   // → EXPIRED, for every overdue round
```

A sheet carrying `draft_saved_at` used to be auto-submitted as its own final record. That branch
is gone, and the change is smaller than it looks: **expiry has never touched
`log_sheet_entries`.** Every reading stays exactly where it was written; only the sheet's status
differs. What changed is who decides that a partial round counts as done — a supervisor, by
extending the deadline (which reopens the round with its values intact) and completing it, rather
than the scheduler at the moment a clock ran out.

It also had to go for progress sync to be safe: `draft_saved_at` now has two writers, and keeping
the branch would have auto-submitted every mobile round the moment its deadline passed —
finalising work an operator was still walking.

The consequences, and the lever for each, are in [jobs.md](jobs.md#log-sheet-expiry). The one
worth knowing here: **an expired round raises no asset status change request**, so a status
observed in the field is never proposed until somebody extends and completes the sheet. The
«پیشرفت» column on the log-sheet list is what makes an expired-but-substantially-walked round
visible enough to act on.

## The action log

Every transition writes a `log_sheet_action_log` row: `GENERATE`, `CLAIM`, `RELEASE`, `ASSIGN`,
`REASSIGN`, `TAKEOVER`, `EXTEND`, `ADMIN_REOPEN`, `VOID`, `UNVOID`, `APPROVE`, `UNAPPROVE`,
`CANCEL`, `START`, `COMPLETE`, `SUBMIT`, `EXPIRE`, `SUPERSEDE`.

**`START` is written once per round, by the first progress report a tablet sends.** It existed in
the enum from the beginning and nothing wrote it, because until progress sync a tablet made no
draft save the server could see — so a sheet's history jumped from `CLAIM` straight to `COMPLETE`
with hours in between and nothing to say when the operator actually began.

**One row, and the database decides who writes it.** The right to write it is claimed by an update
whose `WHERE` carries `started_at IS NULL` alongside the ownership and status guards: whoever that
statement returns 1 to is the first reporter, and nobody else can be. It runs only when the
caller's own read already said the round had not started, so every push after the first costs
nothing extra. Before that (finding 18f, fixed 2026-10-17) the decision came from a field read a
moment earlier, which is fine for a round reporting every thirty seconds all shift and not fine
for one operator signed in on two devices — both could read `null` and both append a row to a
history whose whole value is that it has eleven rows that matter. `started_at` itself was never at
risk; it is set once and left alone.

Two timestamps, and the difference is the point:

- **`action_at`** — when the operator did it, on the tablet, possibly offline
- **`recorded_at`** — when the server heard about it

A round claimed at 08:00 and synced at 14:00 must report 08:00.

`client_action_id` is a **unique** idempotency key minted by the device. A sync that times out
and retries writes the action once. It is what makes a flaky link safe.

`EXTEND`, `CANCEL`, `VOID`, `UNVOID`, `APPROVE`, `UNAPPROVE` and `ADMIN_REOPEN` carry a
**comment** — these are supervisor overrides of the normal flow, and an override with no stated
reason is unauditable. **For `CANCEL` the comment is required** (2026-12-22): the dialog will not
submit without it and the service refuses a blank one («برای لغو کار، نوشتن دلیل لازم است.»),
because a cancelled round leaves the compliance rate ([reports.md](reports.md) §2). **`VOID` has the
same rule since 2026-12-31** («برای ابطال لاگ‌شیت، نوشتن دلیل لازم است.»): why a finished round was
thrown away is the first question about it. Spaces, new lines and invisible characters alone are no
reason (`domain/ActionReason`, one rule for rounds and form filings). A round voided before that may
have none, and its history reads «بدون دلیل ثبت‌شده». For the other actions the comment is optional.

**Nothing deletes a round (V86).** The application never did, and the database now refuses a `DELETE`
or `TRUNCATE` on `log_sheets` too ([schema.md](schema.md#record-delete-guard)). Voiding is the way out.

### A deadline change says what it changed

`EXTEND` and `reopen` both move `due_at`, and the comment used to hold only whatever the
supervisor typed — so the history recorded that a deadline had been extended and not *from what,
to what*. Reading it later, the only way to reconstruct the old deadline was to infer it from
surrounding rows.

The comment's **first line** now carries the change, and the supervisor's own text starts on the
next:

```
مهلت تکمیل از ۱۴۰۴/۰۶/۰۴ ۰۸:۰۰ به ۱۴۰۴/۰۶/۰۴ ۱۴:۰۰ تغییر کرد.
اپراتور در شیفت بعدی ادامه می‌دهد.
```

A sheet that had no deadline at all reads «مهلت تکمیل تعیین شد: …» instead — "changed from
nothing" is not a change.

**No new column, deliberately.** `log_sheet_action_log.comment` already exists, already renders,
and already survives export; a second column would have needed a migration, a display and an
export path of its own to say something the comment can say. The combined text is truncated to
`LogSheetActionLog.MAX_COMMENT_LENGTH` with an ellipsis, so a very long explanation costs its own
tail rather than the header.

---

# 3. Filling a sheet

## On the tablet (PWA)

1. Open the sheet from the inbox; it downloads as a **bundle** (`GET /api/log-sheets/{id}/bundle`)
   with entries, field definitions and asset details, so the round can be walked with no network.
2. For each asset: **identify it the way this round asks**, which since V11 is one of four
   things — see «How a round identifies its assets» below. On an NFC round, Record 1 must contain
   the expected tag and by default the chip's hardware serial must match too.
3. Record the readings. Photo / audio / video / GPS fields capture to local storage.
4. Save each asset as you go. The values stay on the device **and**, when there is a link, are
   reported to the server so a supervisor can see how far the round has got — see §3.5.
5. Submit. The sheet queues for sync; attachments upload on a separate queue.

If a chip will not read, the operator files an **NFC fault report**, which unlocks manual entry
for that asset. The report is what turns "the scan was bypassed" from a silent hole into a
maintenance ticket. `entry_source` records which happened: `PWA_NFC`, `PWA_QR` or `PWA_MANUAL`.
On the log sheet's page each report carries its id; for holders of `GET:/nfc-fault-reports` the id
opens the review queue narrowed to that report (`/nfc-fault-reports?id=`, 2026-12-12) — a report
has no page of its own, and one outside the reader's units gives an empty queue.

`POST /api/nfc-fault-reports/batch` runs **each report in its own transaction** (issue B-09, the
shape 18e gave the log-sheet batch): one report that throws — two devices racing one
`clientActionId` onto its unique index, say — is answered `ERROR` alone, «این گزارش خرابی NFC روی
سرور ثبت نشد؛ بقیه‌ی گزارش‌ها ثبت شدند.», and the rest are stored. It used to roll the whole batch
back and answer 500, which the tablet retried with the same batch on every pass. Control characters
in the reason other than line breaks and tabs are **dropped** before it is stored (a `\u0000` is
refused by PostgreSQL), not refused.

### How a round identifies its assets

`log_sheets.scan_mode`, chosen on the template (or on the custom-sheet form) and **frozen onto
the round when it is raised**:

| Mode | On the tablet | `entry_source` |
|---|---|---|
| `NFC` (default) | the tag, with the hardware serial checked when `nfcStrictSerialMatch` is on | `PWA_NFC` |
| `QR` | a QR label carrying the **same value the tag would have** — `asset_entries.nfc_tag_id` | `PWA_QR` |
| `NFC_OR_QR` | either; whichever that position actually has | whichever was used |
| `NONE` | nothing — the operator opens the asset from the round's own list | `PWA_MANUAL` |

**The QR payload is the tag id, verbatim.** No second column, no parsing, no URL unwrapping: a
position labelled with both a chip and a sticker answers with one value, and every query, report
and fault report that names an asset by its tag id keeps working untouched. A transformation
invented on the device would mean a sticker printed from the panel and one printed from a label
machine resolving differently, and the one that failed would be the one already in the plant.

**Strict serial matching does not apply to a QR read, and that is correct rather than a
weakening.** It compares the chip's hardware UID with the one recorded on the asset — a QR code
has no hardware UID, so there is nothing to compare, and failing every QR read on a plant with
strict mode on would make the two modes silently incompatible. A site that needs the
clone-resistance of a chip chooses `NFC`; that is the choice this setting exists to offer.

**A round with no equipment is forced to `NONE`**, whatever the form said. The two selects sit
side by side and nothing stops somebody leaving «NFC» chosen while switching to «بدون دارایی»;
of the two quiet resolutions only one is honest, because a requirement to scan a round with
nothing to scan can never be met.

**It is an instruction to the device, not a guarantee the server enforces** — the same standing
`nfcStrictSerialMatch` has always had. The server never witnessed the scan: it stores the
`entry_source` the client reports. A refusal here would read like verification and provide none,
since a client that lies about scanning can equally lie about which kind. What the server does
guarantee is the freeze, so a round already in an operator's hands cannot change its rules.

### The asset card beside each asset (V57, V58, V67)

Every entry of a bundle carries an additive `assetCard`, so an operator sees what is known about the
equipment **before** writing its next reading, offline too. The panel's fill page renders the same
card. `AssetCardService.cardsFor` builds the cards of a whole round in a fixed number of queries
(assets, live alarms, live needs, conditions, and one statement for the recent rounds), whatever the
round's size.

| Field | Meaning |
|---|---|
| `criticality` | `CRITICAL` / `IMPORTANT` / `NORMAL` (V40); absent when unclassified |
| `operationalStatus` | the asset's current status text; absent when none was ever set |
| `alarmLevel` | `NORMAL`, `WARNING` or `DANGER` — the worst live alarm |
| `alarms` | live alarms, worst first: `fieldKey`, `fieldLabel`, `severity`, `restricted`, and — only for a viewer of the alarm's unit — `alarmId`, `state`, `since`, `lastValue`, `expectedAction` |
| `condition`, `conditionReviewed` | the effective condition (V58) and whether an engineer set it; `NORMAL` when the asset has no row |
| `needs` | live maintenance needs (V58), most urgent first: `typeLabel`, `priority`, `restricted`, and — only for a viewer of the need's unit — `needId`, `state`, `raisedAt`, `description` |
| `recentRounds` | the asset's last accepted rounds, newest first, never the round being filled: `logSheetId`, `acceptedAt`, `maxSeverity`, `breachedFields`, and `values` — each simple answer formatted as the panel formats a previous reading (media, location, signature and line-group answers are left out) |
| `asOf` | server time the card was read. The tablet shows it as «به‌روز تا» ("up to date as of"), because an alarm may have opened or closed since |
| `historyMaxRounds` | V66 — how far back «سوابق بیشتر» may reach, counted from the newest round with the card's own included (`asset_card.history_max_rounds`, never below the card's count); absent from a server before V66 |
| `recentFilings` | V67 — the asset's last accepted **form filings** that recorded readings on it, newest first, at most as many as `recentRounds` may hold: `formSubmissionId`, `readAt` (server time the filing's readings were taken), `formTitle`, `maxSeverity`, `breachedFields` and `values`, built from the filing's frozen samples (`form_parameter_readings`, active only). A separate list rather than rows inside `recentRounds`, so a tablet that does not know it reads the rounds unchanged. Absent when there are none, and from a server before V67 |

How many rounds `recentRounds` holds is `asset_card.recent_rounds` (Settings, default 3, 0–10; 0
keeps the card without history). It is bounded because it multiplies: every round in an inbox, times
every asset that round names. The history is read through V47's `idx_entries_accepted_history`, one
bounded index scan per asset. The card also carries `historyMaxRounds` (V66): how far back «سوابق
بیشتر» may reach — see *More history* below.

**How the history is drawn (2026-12-08): a row per parameter, a column per round.** The panel and
the tablet put the parameters down the side (in the form's order, with its labels; a key the form no
longer names keeps a row under its own key) and the rounds across, newest first, each headed by its
date and time with a red or amber dot for its worst severity. The parameter's name stays in view
while older rounds scroll sideways; only a breached reading is coloured; a parameter with a live
alarm carries the warning mark. A row per round with a column per parameter, as it was first built,
showed only the first parameter on a handheld — the rest were off screen, and a red row looked empty
because its breached reading was one of them. A form has more parameters than a card has rounds, so
the long axis goes down the page. The wire is unchanged; the layout is `historyGrid` in the PWA's
`assetCard.ts` and `AssetCardViewHelper.columns` / `alarmOf` on the panel.

**Every reading parameter has a row, blanks included (2026-12-08).** The server leaves a blank or
media answer out of `values` (`ParameterSampleHistory.displayValues`), so a grid that listed only the
keys answered in the rounds shown drew one row when the last three rounds had answered one
parameter — the rest of the form looked as if it had no history at all. Both sides now list every
field of the asset's form except the ones that are not a reading (`image`, `audio`, `video`,
`signature`, `location`, `lines`), in the form's order, and draw «—» where a round left it blank; a
media field still gets a row when an older answer under that key is not a file. A key no longer in
the form keeps its row after them. With no accepted round there is no grid at all, only the sentence
that there is none. The history also folds: on the tablet «بستن سوابق» / «نمایش سوابق» ("hide / show
the history", `aria-expanded`) hides the table and «سوابق بیشتر» together and is remembered on the
device (`localStorage` `assetCard.historyCollapsed`, a missing or unreadable store meaning open); on
the panel it is a native `<details open>` whose summary reads «سوابق N دور اخیر», which needs no
script and so stays inside the panel CSP, and opens again with each dialog.

**An alarm from earlier rounds versus the value being typed (2026-12-08).** On the panel's fill page
an operator could not tell, before typing anything, which parameters were already in alarm: the
asset header showed only the asset's worst level, and the red or amber border under an input looked
the same whether the parameter had been in alarm for days or the operator had just typed a bad
number. The two are now named apart. From the card, never from the values: each asset header lists
the parameters with a live alarm under «هشدار باز از قبل:» («already-open alarm»), one dashed chip
per parameter with its severity, dangers first (`AssetCardViewHelper.alarmedFields`, a restricted
alarm counted as on the history row); in the dialog the same chip, «هشدار باز از قبل · خطر», sits
beside that field's label (`asset-card :: fieldAlarm`), and a one-line legend above the fields
explains it whenever the asset has one. From the value: `log-sheet-fill.js` still paints the input's
border, and its words now name the value — «مقدار واردشده خارج از بازه خطر/هشدار است.» («the
entered value is outside the danger/warning band»), «گزینه انتخاب‌شده خطر/هشدار محسوب می‌شود.»
for a choice. The chip is outlined with a clock icon and never filled, so it cannot be read as the
border. Nothing is recomputed: whether this round's value closes or keeps the alarm is still decided
after the round is accepted (`docs/alarms.md`). The tablet already marks such a field with its
warning-coloured band button.

**Form filings beside rounds, and choosing the source (V67, 2026-12-13).** A reading taken on a
form filing — an asset-parameter line (V40) — is history of the asset as much as a round's. The card
carries both lists; the panel's card and the tablet draw them as **one** history, newest first, a
round before a filing at the same instant, then the larger id first (`AssetCardViewHelper.history`,
the PWA's `compareOccasions`). A filing's column is headed with a «فرم» badge and the form's title as
its tooltip. The tablet offers «همه / لاگ‌شیت / فرم» ("all / log sheet / form") above the table,
remembered on the device (`localStorage` `assetCard.historySource`, unreadable or unknown meaning
«همه»); a new choice starts its own «سوابق بیشتر». The panel's report pages offer the same choice
(`reports.md` §7, §8). Nothing is copied: the card reads the filings through V67's
`idx_form_parameter_readings_asset_history` in one statement for every asset of the round, and two
more (titles, samples) only when some asset has one.

**Closed on the tablet (V83).** With the switch «نمایش سابقهٔ تجهیز در تبلت» off, or for a role without
`CAP:TABLET_ASSET_HISTORY`, the bundle's cards carry no `recentRounds` and no `recentFilings`, `historyMaxRounds` is 0
(which also removes «سوابق بیشتر» from an older app), entries carry no `previousReadings`, and the endpoint below answers
403. Alarms, needs, condition and criticality stay. The panel's card is not affected
([security.md](security.md#tablet-visibility)).

**More history, online only.** `GET /api/log-sheets/{id}/assets/{assetId}/history?beforeAt=&beforeSheetId=&beforeFilingId=&source=&limit=`
returns `{rounds, next}`: older accepted rounds of the asset in the same shape, `limit` 1–50
(default 20), a keyset cursor (`next` is absent on the last page), never the round itself, and
`Cache-Control: no-store`. It reuses the bundle's authority and is refused (403) unless the round is
visible to the caller **and names this asset**, so it cannot page through any asset's history. The
tablet offers «سوابق بیشتر» ("more history") only when connected and only for a round the server has
already sent; offline it says the history needs the site server.

`source` (V67) is `ROUND` (the default, so a tablet before V67 gets exactly what it got), `FORM` or
`ALL`. With `FORM` or `ALL` the page also carries `filings` in the card's shape, and `next` names a
round (`beforeSheetId`) or a filing (`beforeFilingId`), never both: at one instant a round comes
before a filing, so the cursor needs to know which it is. A source with forms reads both journals
from the top, at most ceiling + 1 of each, merges them in the one order and slices the ceiling from
that merged list. The tablet starts its first page after the **newer** of the card's last round and
last filing, because the card holds the newest N of each, which are not the newest 2N of the merged
order; what the page repeats of the other list is dropped by key (`appendOccasions`).

**How far back, V66 (2026-12-12).** `asset_card.history_max_rounds` («حداکثر سوابق یک تجهیز با «سوابق
بیشتر»» in Settings, default 10, 0–100) is the most rounds the history may reach, **counted from the
asset's newest accepted round, the card's own included**; the card's count is the least an operator
sees (offline too), this the most (online only). It is never below the card's count: the page refuses
it and the service reads it so. The server reads the window from the top — at most ceiling + 1
rounds, one bounded index scan — and returns only what lies inside it and older than the cursor, so
no cursor, however crafted, reaches past it. Each page carries `maxRounds` and, only when older rounds
exist beyond the ceiling, `limitReached: true`, so the tablet can say the rest is in the reports
rather than that there is nothing older; the card's `historyMaxRounds` lets it leave the button out
when the ceiling is no higher than what the card holds. A round older than the ceiling is the
reports' business (`/reports/asset-parameters`), not the handheld's.

**The card is a snapshot.** It is never refreshed on the tablet until the next pull, and the tablet
never sends it back (`assetCard` is not in the sync payload). The bundle's own answers win any merge;
the card is taken from the server whoever wins, and dropped when the server sends none.

### Reference documents on a round (V60, roadmap §61 A)

A full bundle carries `referenceDocuments`: the round's template's documents, then each asset's own,
then those of the class frozen on each entry (`log_sheet_entries.class_id`) — three queries whatever
the size of the round. Each item is `{id, title, description?, fileName, sizeBytes, revision,
ownerType, ownerId, uploadedAt}`: **the listing, never the bytes**, a few hundred bytes a round, so
the tablet can say what exists while offline. A metadata-only bundle does not carry the field; the
tablet keeps what it holds when it is absent, and replaces it whole when present (an empty list
means every document was withdrawn, or that this user's tablet shows none:
[V83](security.md#tablet-visibility)).

The bytes are `GET /api/log-sheets/{id}/documents/{documentId}` (the bundle's own authority and
visibility rule; the document must be linked to this round's template, one of its assets or one of
their frozen classes — otherwise `404`). The panel's fill page reads the same through
`GET /log-sheets/{id}/documents/{documentId}`: «مستندات قالب» above the round, «مستندات تجهیز» in
each asset's dialog under the asset card. The **detail page** (2026-12-12) reads the same route in
its own «مستندات مرجع» card: the template's documents, each class's once under «مستندات کلاس …»,
and each asset's own under «مستندات تجهیز …» — a class manual is not repeated on every pump of the
class. Neither the card nor the viewer is on a page whose round has no document.

**Sections that are closed until opened (2026-12-31).** On the detail page «مستندات مرجع», «سینک‌های ابطال‌شده»,
«ثبت‌هایی که سرپرست کنار گذاشته است», «گزارش‌های خرابی NFC» and «آلارم‌های مرتبط با این لاگ شیت» are `<details>`,
closed when the page opens. The heading says what each holds («۳ سند», «۲ تخطی», or «خالی»), so nothing has to be opened to
learn that it is empty; the first three are absent when they have nothing. The alarms stand open only while the page says
«در حال بررسی». «مستندات» in the page's own menu opens its section.

 A PDF opens in a
viewer bundled with the application (pdf.js), because Chrome on Android does not show a PDF inside a
page; a JPG or PNG picture (V64) opens in the same dialog as an image, with the same zoom. **Phase 1 is online only**:
nothing is stored on the device, and offline the tablet shows the list with the buttons disabled and
«این سند فقط با اتصال به سرور باز می‌شود». Opening a document never touches the answers being typed.
Access and headers: [security.md §4](security.md#4-adding-an-endpoint-mandatory); tables:
[schema.md](schema.md#reference_documents-and-reference_document_links).

### How long a round stays on the tablet (V24, roadmap §41)

The tablet deletes its own copy of a round once the copy is no longer needed. **How long it keeps
each kind is the server's decision**: three `app_settings` rows edited in the panel's «تنظیمات»
card «نگهداری راند روی تبلت» ([schema.md](schema.md#app_settings)), sent on every
`/api/bootstrap` as one block:

```json
"deviceRetention": {
  "syncedRetentionHours": 24,
  "unsyncedPurgeEnabled": false,
  "unsyncedRetentionHours": 168,
  "maxDataAgeEnabled": false,
  "maxDataAgeDays": 30
}
```

The last two are V77's and belong to [the age ceiling](#data-age-ceiling) below; the table here is
about the first three, and its «never» holds only while that ceiling is off.

| Local round | Purged from the tablet |
|---|---|
| Accepted by the server (`synced`) | `syncedRetentionHours` after it synced (1–720, default 24) |
| Not applied, **but held by the server** — refused and kept for review (`kept: true`, or `SUPERSEDED`/`CANCELLED` without `kept: false`), or a draft past its deadline whose late readings were kept or that holds none | **never**, unless `unsyncedPurgeEnabled`; then `unsyncedRetentionHours` after submit / after the deadline (72–8760, default 168) |
| An active draft · a submitted round still waiting to sync · an attachment still waiting to upload · a reopened round inside its new deadline · **a round whose readings the server does not hold** (the PWA's «ارسال‌نشده»: `VALIDATION_ERROR`, `ERROR`, an `EXPIRED` an older server did not keep, `kept: false`, an expired draft with unkept edits) | **never, whatever the values say** |

**Since 2026-11-18 (PWA issue P-05) the switch never deletes the only copy.** It used to purge
every refused round and expired draft alike once its hours had passed, including those whose
readings exist nowhere else. The tablet now asks the same question its «ارسال‌نشده» count asks
(`isUndeliveredRound`) and keeps every round that answer covers, so turning the switch on reclaims
space from rounds a supervisor can already see on the server — and nothing else.

**The server purges nothing with these values.** The round, its readings and its files stay on
the server under their own rules; this is only about the device's copy.

**`unsyncedPurgeEnabled` is off by default, and that is a behaviour change on the tablets.**
Before V24 the PWA deleted a refused round after 7 days and an expired draft 24 hours after its
deadline, on constants compiled into the app — although both can hold the only copy of readings
taken in the field (PWA `docs/issue.md` P-01). Off keeps them until they are delivered or the
device is cleared. It does not *deliver* them: a refused round is still refused; since V25 late
work is sent and kept on the server (§6), which is what makes most of these rounds «held by the
server» in the table above.

The contract rules, each enforced on the side that can break it:

- **Additive both ways.** An older PWA ignores the block; a newer PWA that has never received one
  — an older server — keeps the constants it shipped with (24 h / 7 days / 24 h), so its
  behaviour is exactly the old app's.
- **A server that sends no block (or `null`) changes nothing on the device**: it keeps the last
  values it saw. An offline tablet does the same.
- **Both ends clamp.** `AppSettingsService.getDeviceRetention` clamps on read and reads a stored
  value that is unreadable or not positive as the default; the Settings page refuses anything out
  of range before it writes any setting. The PWA clamps again when it stores the block and again
  when it purges. **A missing or corrupt value never means «purge now»**: an unreadable number is
  the default, not zero; the switch is on only for exactly `true`; and a device that cannot read
  its own settings row purges nothing that pass.
- **When it takes effect**: on the next bootstrap — within the hour on a running app, at once
  after the operator signs in again (the same propagation as the attachment ceilings).

<a id="data-age-ceiling"></a>

### The hard age ceiling: nothing stays on a tablet for ever (V77, roadmap §42)

The rules above never delete work whose only copy is on the tablet. That protects readings and also
means that a tablet which leaves the organisation carries them for good. The panel's «تنظیمات» has a
switch of its own for that, **off by default**: «حداکثر عمر دیتا روی تبلت (روز)», 7–365 days, 30
unless changed.

Switched on, a tablet removes everything nobody has touched for that many days, **delivered or not**:
rounds, the archived copies of other users' rounds, form drafts and filings, photographs and other
files, NFC fault reports, and form input that was never saved. It runs when the app opens, **with no
network and nobody signed in**, every hour while it stays open, and after each sync pass, once
delivery has been tried.

- **Age counts from the last activity on that item** — a reading, a save, a submit, a new file, a
  deadline moved by a supervisor. A sync that changes nothing is not activity. The tablet counts from
  the moment it first sees that activity, on the server-corrected clock, so the count for existing work
  starts when the tablet first receives the setting.
- **Undelivered work is announced from three days before**, on the dashboard and on the sign-in page,
  and never removed sooner than **one day after its first announcement**. A tablet opened after two
  months in a locker therefore warns first and deletes a day later.
- **Open work the server holds** (an untouched round, a draft filing already saved on the server) counts
  from the last contact with the server instead; it would only be downloaded again.
- Shortening the period gives three more days before the new value can delete anything. Switching it off
  forgets the counts.
- A clock that jumps ahead warns, and deletes only if it stays wrong for a day; the next answer from the
  server gives the time back. A clock set back delays the deletion.
- **The panel is told** what undelivered work was removed: `POST /api/sync/purges`, listed at «دیتای
  پاک‌شده از تبلت‌ها» with the tablet, the owner and the title. Until that report is delivered the
  tablet shows it too.

What it does not do: a tablet that is **never opened again** deletes nothing, because no code runs on it
(disk encryption and an MDM answer that); and equipment names, templates and form definitions stay until
a wipe. An app older than this change ignores both fields. A server older than V77 sends neither, which
reads as off.

## Correcting a sheet the tablet already submitted

Once a submission reaches the server, the device cannot take it back — that is deliberate, or an
operator could reopen work a supervisor considers final. The way back is
`POST /log-sheets/{id}/reopen`, which returns the sheet to `IN_PROGRESS` (or `PENDING` when it
has no assignee) with a new deadline and the entry values untouched.

**`extend` will not do this.** It refuses a completed sheet — `SUBMITTED` *or* `APPROVED` — and a
`VOIDED` one; it is the lever for `EXPIRED` and `CANCELLED` ones. Reopening a completed sheet is
`reopen`, and an **approved** sheet has to be unapproved first: `reopen` refuses `APPROVED` for
the same reason `void` does.

The reopened sheet is back in that operator's inbox (`findAssignedTo` covers
`ASSIGNED`/`IN_PROGRESS`), so their tablet learns about it on the next sync and offers a
**«ادامه‌ی کار»** action which returns its local row to an editable draft, keeping the readings
and minting a fresh `client_action_id` — the old one is already recorded here, and replaying it
would be answered `DUPLICATE` with the corrected values silently dropped. See the PWA's
`docs/sync.md § Reopening a delivered completion`.

Two consequences of reopening, both worth stating before a supervisor uses it:

- **A reopened sheet that is never resubmitted expires.** `reopen` clears `submitted_at`,
  `completed_at` and `draft_saved_at`, so when the new deadline passes the scheduler takes the
  *no data recorded* branch and marks it `EXPIRED` — a completed round becomes a missed one in
  the compliance report. It does not revert to `SUBMITTED`.
- **Re-completing raises a fresh asset status request** if the corrected reading still differs
  from what the asset holds by then. The requests the first completion raised are not withdrawn;
  the supervisor decides both, under the only-latest rule.

## Reading a filled sheet in the panel

The sheet's page lists **every parameter each asset's class defines**, not only the ones somebody
answered — `FormDataViewHelper.allRows`, driven by the sheet's frozen field-definition snapshot
rather than by `form_data`'s keys.

Each asset row has an operations cell in every status. «گزارش پارامترها» opens
`/reports/asset-parameters` for that asset. It is not withheld until the round is completed.

Under the NFC-fault section, «آلارم‌های مرتبط با این لاگ شیت» lists at most 50 alarms. The ids
come from `alarms.log_sheet_id` and `alarm_events.log_sheet_id` (V61, both partial indexes),
then those rows are loaded by id. The page does not scan the alarm tables. Each row shows this
round's own value and why the alarm is listed («علت نمایش»), a round that only brought an alarm
back to normal included, after the breaches and counted apart ([alarms.md](alarms.md), *On the log
sheet that raised it, or ended it*). Opening one needs
`GET:/alarms/{id}`; without it the id is still shown.

### The band beside each reading (roadmap §50, step 1)

While filling, both the web dialog and the tablet show each parameter's warning / danger band.
After completion the same band is reachable from an info mark (`bi-info-circle`) beside the
parameter's label in `fragments/form-data-display.html` — the detail page, its «مقادیر پیشین»
revisions, the read page, and the fill dialog's read-only summary all share that fragment.

The mark opens a Bootstrap popover on hover **and** on focus/tap (a `title` attribute alone never
opens on a touch screen). Its content is Persian text built server-side by
`BandSummary.of(FieldDefinition, formData)` from the definition already on the page model
(`fieldsByAsset` = `LogSheetFieldDefinitionsService.groupByAsset`: the class schema with this
asset's **frozen** delta applied). A field with no thresholds gets **no mark**, rather than an
empty tooltip. An entry limit (§40) rides on a separate line marked as an input limit, never as a
band, and only when there is also a band to show. A state gate (§36) is one line per state, and
the line that applied to this reading is marked.

When that mark exists and this asset has an earlier accepted sample of the same parameter, the
popover adds one line, `قرائت قبلی: …`. The sample is the same one a rate-of-change limit uses:
the newest `SUBMITTED` or `APPROVED` answer on a log sheet, or the newest active
`form_parameter_readings` row, and the later of the two wins. The round on screen is excluded,
so its own answer is not described as the previous one. Drafts, voids, cancelled rounds and
inactive form samples are not samples. The sheet side looks at the last thirty finished rounds
of that asset; a parameter not answered in that window has no line. The form side is exact.
Numbers, choices and lookup labels are shown. A photo, a voice note, a video, a signature and
a location are not. A field with no thresholds still has no mark. The tablet does not use this
popover: the same text is carried on the bundle as `entries[].previousReadings` and opened from
a small info mark under the field, and it is not sent back on submit. A value recorded after the bundle was downloaded
stays as it was until the next sync.

**The band shown is the one the reading was judged against — the sheet's frozen copy, never
today's definition.** Pre-V5 sheets (no `field_overrides_snapshot`) and pre-V9/V10 sheets (no
sheet-level snapshot) still resolve through `groupByAsset`; what they lack is the freeze, so the
mark shows whatever definition the page resolved for them (class snapshot, or live class fields
when even that is absent) — never inventing a historical band the sheet did not store.

A breached value is coloured on the same row: orange for warning, red for danger. The colour is
the render-time evaluation already printed under the value (`FieldValidationSupport.evaluateValue`
against that frozen band), so the number and the sentence cannot disagree. An unanswered row is
not coloured. **A rate-of-change jump is coloured too** (2026-12-13): a parameter whose stored
cause in `breach_causes` includes `RATE` is red, and the sentence under it says
«تغییر نسبت به قرائت قبلی بیش از حد مجاز است.» — after the band's own sentence when both fired.
This reads the verdict stored when the reading was accepted (`FormDataViewHelper.withRateBreach`,
fragment `tableEntry`), never a fresh comparison: the previous sample that existed then is not
today's. Before this, sheet 406 showed an asset as خطر with no parameter under it marked, because
the cell judged only the band. It applies to the sheet page and the panel's fill page; a revision
and a void show the band only, because neither stores a cause.

The void-submission page uses the same mark and the same colour. It still lists only the keys the
refused payload carried. The tablet's read-only view of a finished round already colours the
value; its info mark now also shows the frozen band, in the words the fill screen uses, and the
previous reading when the bundle has one. While the round is still being filled, the band stays
under the field and the mark stays the previous reading.

That distinction matters because `form_data` deliberately holds a key only where there is a real
answer (§3, *Who wins when two people have touched the same sheet*, rule 1). Rendering from those
keys meant an asset with three of seven parameters recorded showed three rows, and the four the
operator skipped looked exactly like parameters the class does not have — the one thing a
supervisor is reading the page to establish. An untouched asset showed a bare «—».

Two controls, on two different axes, and they compose:

| Control | Picks |
|---|---|
| «همه / دارای داده / بدون داده / فقط خارج از بازه هشدار/خطر» | which **assets** are listed |
| «همه پارامترها / فقط دارای مقدار» | which **parameters** are shown inside each of them |

Both are client-side over rows that are already rendered, so neither costs a round trip and
neither resets the other or the search box.

**«فقط خارج از بازه هشدار/خطر» is a fourth value on the asset axis, not a second axis.**
An asset is either filled, empty, or — among the filled ones — breaching; out-of-range is not
derivable from has-data, because the overwhelmingly common filled asset is clean. Each row
carries `data-entry-breached`, the button carries the count, and the row shows a «هشدار» or
«خطر» badge whose tooltip names the keys from `breached_fields`.

It reads **`max_severity` as stored**, never recomputed on the page. That value was written at
submit by `EntrySeverityEvaluator` against the bands *this sheet froze* — including the
re-banding of an individual machine — so re-tuning a class range afterwards cannot retroactively
move a row into or out of the filter. Recomputing here would mean the page and the exception
report disagreed about the same round. It is also why the filter is free: the column is already
on the entry, and `idx_log_sheet_entries_filled` exists for the related has-a-reading question.

The button is rendered only where the sheet actually has a breach. A control that can only ever
empty the table teaches people the page is broken.

**An unanswered number is not judged against its warning bands.** A band cannot be breached by an
absent reading, and evaluating one would colour every empty row on any class whose minimum is
above zero.

The voided-submission page deliberately still renders only what the refused payload literally
carried — padding it with parameters that payload never held would misrepresent what was sent.

**A void keeps the round's own answers as well as the assets (V14).** The tablet sends
`sheetFormData` in the same final submission as its entries, and `voidSubmission` now stores it in
`log_sheet_void_submissions.sheet_form_data`, exactly as it arrived — no key filtering, no
validation, because a void must never fail. Before V14 only the entries were kept, so every
takeover, reassignment, release, cancellation or double completion of a round with questions lost
the operator's round-level answers, and an asset-less round's void was empty (roadmap §34). The
review page shows them first, as «پرسش‌های این کار», labelled by
`LogSheetFieldService.resolveForSheet` — the same wording the operator answered — in a card of its
own that the asset filter and search do not touch, and an asset-less void is no longer called
«داده‌ای در این ارسال وجود ندارد». The sheet page's voided-syncs table marks a void that carries
them («+ پرسش‌های کار»). A void written before V14 has none to show; those answers are gone from
the server.

**A void's photographs arrive as its evidence (V15).** They travel after the submit, when the sheet
already belongs to somebody else, and were refused with 403 until V15 — the review page said
«فایل پیوست در دسترس نیست» while the files sat on the tablet. The departed operator may now upload
exactly the files their own void names; they are stored against the void (`void_submission_id`),
shown on the review page, and kept out of the live round (`security.md`, `schema.md`). A file not
delivered yet reads «این فایل هنوز به سرور نرسیده است؛ با سینک بعدی دستگاه اپراتور ارسال می‌شود».

### How that page is laid out, and why

Two questions bring somebody here: *why was this thrown away*, and *what was in it*. The page is
arranged so neither needs scrolling for.

**The reason is the headline.** It used to be the fourth column of a four-column metadata grid,
and shown in English — the sentence is written by `LogSheetService.voidSubmission`, stored on the
row, and handed to the tablet as the submission's error, so it is part of a record and part of the
mobile contract. `LogSheetViewHelper.voidReasonLabel` therefore translates it **for display only**
and the original is kept underneath, so this page and the server log still say the same thing. A
reason nobody has translated yet is shown as it stands rather than replaced with "unknown": it is
still the truth about why somebody's work was discarded.

**The sheet's own page uses the same helper.** `log-sheet-detail.html` lists these submissions
in summary, and that list printed the stored sentence straight through — so a supervisor read
English on the sheet and Persian one click later, on the page the «مشاهده داده‌ها» button leads
to. It now calls `voidReasonLabel` too. The original English is *not* repeated underneath there:
the summary row has no space for two lines, and the page that does show it is one click away.

**An asset carrying nothing is one line, not a card.** On a real submission four assets in five
are empty, and each was a 98-pixel card whose whole content was «بدون داده» — which the badge
beside the name already says. They are now 42-pixel muted rows: still listed, still searchable,
still filterable, and no longer burying the one asset somebody came to read. On a 47-asset round
that is about two thousand pixels of nothing removed.

**The unit rides with its value.** The table had a third column for it that was mostly «—»; every
other reading table in the panel (`form-data-display`) sets the unit beside the value, muted and
smaller, and this now matches. One way of showing a reading, not two.

The filter bar is sticky, because the list it filters can be a whole round long, and its count
line states the *shape* — «۵ دارایی · ۱ دارای داده» — rendered server-side as well as by the
script so it is not blank until JavaScript runs.

**The controls are the sheet page's controls.** Same segmented buttons, same
`log-detail-filter-group` styling, same words: «همه / دارای داده / بدون داده» for assets and
«همه پارامترها / فقط دارای مقدار» for parameters. This page used a `<select>` for the first axis
and did not offer the second, which made the one screen where somebody compares a refused payload
against the sheet it was refused from behave unlike that sheet. The two axes compose and neither
resets the other or the search box.

**The parameters axis is rendered only when the payload holds an unanswered parameter**
(`hasEmptyParameters` on the model). The sheet page always offers it because that page lists every
parameter the class defines and most are usually blank; this page lists only what the payload
literally carried, and a device stores a key only where there is an answer — so here the control
would usually be a no-op, and a filter that changes nothing is how somebody learns to stop
trusting the filters. It is possible for it to have work to do, because the payload is stored
verbatim (`entriesToPayload`) rather than passed through `answeredOnly`, so it appears when it
does.

## In the web panel

`GET /log-sheets/{id}/fill` renders the same fields. `entry_source` is `WEB`. There is no NFC
step — a supervisor at a desk is not standing next to the equipment, and pretending otherwise
would make the data-quality report meaningless.

### One asset at a time

**The page does not edit in place.** Each asset's card shows its stored readings read-only, and a
«تکمیل» / «ویرایش» button opens a dialog holding that asset's inputs. Confirming the dialog posts
that asset alone to `POST /log-sheets/{id}/entries/{entryId}/draft`, which saves it and answers
with the card's summary re-rendered.

Three consequences, each deliberate:

**A round is saved as it is walked.** Forty-seven assets are forty-seven small saves rather than
one submission held in the browser until the end, so closing the tab costs at most the asset
currently open. The label tells the operator which act they are about to perform: «تکمیل» records
a reading, «ویرایش» replaces one somebody already took — and only the second leaves a revision.

**The summary is what is stored, never what was typed.** It is server-rendered through
`fragments/fill-entry-summary`, which delegates to the same `form-data-display :: tableAll` the
detail page uses, and it is re-fetched after every save. The browser never formats a value. The
alternative — rebuilding the table in JavaScript from the inputs — writes the formatting rules
(units, «ثبت نشده», a multiselect's separator, an attachment tile) twice in two languages, and
they drift the first time either is touched.

**The dialogs sit outside the page's form, so «تأیید نهایی» carries no readings at all.** That is
safe because `validateWebFormData` falls back to each entry's stored `form_data` for any entry the
submission does not mention — required fields are still checked across the whole sheet — and
`applyWebEntryValues` skips those entries rather than blanking them. It is also the point: what
gets completed is what was saved, not whatever was left sitting in an input somebody typed into
and then closed with the X. The form still carries the sheet-level notes, which is what the
bottom «ذخیره توضیحات» button saves.

**A malformed reading is refused in the dialog, not at «تأیید نهایی».** Since roadmap §40
`applyWebEntryValues` runs `validatePartialEntry` over what it is about to write — the rule a
tablet's progress push is held to: a number outside its entry limit, a number that is not one, an
option outside the list; never what is missing. The controller turns the refusal into a 422 whose
body is the Persian sentence (`FragmentRequestException`), which `log-sheet-fill.js` shows in the
dialog. Before, this save stored anything it was sent, told the operator it was saved, and the
refusal arrived on another screen at completion. The check runs over the entries and definitions
the method loads anyway, so it costs no query.

Nothing in the service layer changed to allow any of this. `applyWebEntryValues` already walked
the sheet's entries and skipped any the submitted map did not name, and `applyWebNotes(sheet,
null)` was already a no-op — a map holding one entry and no notes was always a supported shape.
**History therefore behaves exactly as it does on every other web save:** the same
`recordSupersededValue` call, writing a revision only when a meaningful value was actually
replaced.

### A file and the reading that names it are written together

Media is never in `form_data`; the bytes are in `attachments` and the reading holds
`{"photo": {"type": "attachment", "ids": ["…"]}}`. Those are two writes, and they used to happen at
two different moments: a file uploads the instant it is chosen, while `form_data` was rewritten
only when the dialog's save button was pressed. So one screen could say two things about one
photograph.

| Sequence | Before | Now |
|---|---|---|
| Upload, then close without saving | Row and file exist, nothing names them. Dialog shows the photograph, card says «ثبت نشده», and it is invisible on the sheet's own page | The reading names it as soon as it is stored |
| Delete, then close without saving | File gone, `form_data` still names it; «تأیید نهایی» sealed the sheet on a dead reference | The reference goes in the same transaction as the file |

The abandoned upload was the worse of the two, because nothing ever collected it:
`AttachmentSweepService` deletes **files with no row**, and here the row was the unwanted thing.
Every abandoned upload was kept for the life of the installation.

**This is the web fill page only** — `uploadFromWebFill` / `deleteFromWebFill`, not the shared
`upload` / `delete` the mobile API uses. That boundary is deliberate and was found by breaking it:
`enforceCount` reclaims rows *nothing references* when a field is at its ceiling, which is how a
tablet whose reference has not been pushed yet can still replace a capture. Referencing every
upload the moment it lands leaves no candidate to reclaim, and the replacement is refused with a
409 instead. A tablet maintains its own references and submits them with the sheet, so the mobile
path has nothing to repair.

**The rule is: adopt, never drop.** An id is added when a row exists for it, and removed only when
that row is deleted. The obvious alternative — rebuild the list from the rows, which is what the
PWA does on the device — is wrong on the server, and the reason is the mobile push order: a tablet
submits the sheet **first** and uploads its attachments afterwards (the upload queue is gated on
the sheet having a server id). Between those two steps the server legitimately holds a reading
naming ids it has no rows for. Rebuilding would delete exactly those references, and the
photographs would arrive with nothing pointing at them.

Both facts are the same asymmetry: **on the device the rows are the truth; on the server they are
only the part that has arrived.**

The entry row is **locked** for the transaction while this happens. Reading the rows back is
what lets it adopt a reference that went missing earlier, but on its own it does not survive two
overlapping uploads: under READ COMMITTED the second transaction cannot see the first's
uncommitted row, rebuilds the id list without it, and its write drops the other's reference — one
file kept and nothing naming it, which is the state this exists to prevent. The page cannot
produce that today (one file per input, button disabled while in flight), but that is a property
of the markup rather than of the data. `WebFillAttachmentReferenceIntegrationTest` runs two
uploads against each other and fails without the lock.

Four things it deliberately does not do: **no revision** (a revision means a reading was replaced;
who uploaded what is on the attachment row's own `created_by_user_id`), **no re-attribution** of
`entry_source` / `filled_by_user_id`, **nothing at all on an APPROVED sheet** (uploads stay allowed
there so a tablet offline at sign-off can still deliver evidence, but writing into a signed-off
reading is a different act and not one an upload performs silently — the row is kept,
unreferenced), and **no severity recompute** (attachment fields carry no thresholds).
`updated_at` *is* stamped when the reference changes, because leaving it would let a tablet holding
the older base submit over it without `wouldBlankUnseenAnswer` seeing a conflict.

The dialog's «انصراف» is now «بستن», with a line saying files save immediately, shown on dialogs
that have a file field. There is nothing for a cancel to undo, and the old label invited the
operator to believe otherwise.

Pinned by `WebFillAttachmentReferenceIntegrationTest` — fifteen cases, eight of which fail if the
reconciliation is removed.

### Every dialog says which asset it is submitting

Each save carries `fd_present_<entryId>=1` alongside the fields. It is not a field and is never
stored; it exists because **"cleared" and "not submitted" were the same request**.

A form does not post a `<select multiple>` with nothing selected. Usually that is invisible — an
empty text input still posts `""` and a checkbox always posts its hidden `false`, so the entry
appears in the request either way — but an asset whose fields are *all* multiselects, with all of
them deselected, produced a body carrying nothing for that entry. `parseEntryValues` built no map
for it, `applyWebEntryValues` skipped it, and **the dialog reported success having written
nothing**: the operator cleared a reading, was told it saved, and the old value was still there.
The summary that came back showed it, because the summary is rendered from what is stored.

Three states, now distinguishable:

| Request | Means |
|---|---|
| marker + field parameters | submitted, these are the values |
| marker, no field parameters | submitted, **everything cleared** |
| no marker | **not submitted** — leave this asset alone |

The last row is load-bearing, not a leftover. A dialog save names one asset out of possibly
hundreds; reading a missing marker as "cleared" would blank every other asset on the sheet.

The marker is read in `parseEntryValues`, so `/draft` and `/complete` honour it identically — the
handling is in the shared parser rather than in the dialog's controller. It seeds an **empty map**
for the entry, which every reader downstream already handled correctly: the entry is cleared, a
revision keeps what the clear replaced, and validation sees the asset as unanswered.

One consequence worth knowing: an asset cleared completely is an *unfilled* asset, and
`validateFilledEntry` lets those through completion by design. Clearing only a required parameter
while the asset still holds another answer is refused, as it always was. Both are pinned in
`WebFillClearedFieldsIntegrationTest`.

The two paths differ deliberately on the `location` field type: the PWA **captures** GPS from
the device, the web panel offers **two numeric inputs**. See
[README § GPS location field type](../README.md).

## An operator removed from their unit while offline

**Their whole round now delivers.** Readings, attachments, NFC fault reports, the bundle refresh
and the sheet's own page in the panel — all of it, on the strength of one rule: **the sheet's
current assignee may always reach it, whatever unit they belong to today.**

This used not to be true, and the inconsistency was invisible to everyone involved. `submitOne`
asked only whether the caller was the assignee; everything else went through
`LogSheetAccessService.requireVisibleLogSheet`, which applies unit scope. Removing somebody from
a unit touches neither `assignee_user_id` nor their roles, so the readings were accepted and:

| | Was | Now |
|---|---|---|
| `POST /api/attachments` | ❌ 403 — the round arrived with no photographs | ✅ |
| `POST /api/nfc-fault-reports/batch` | ❌ `ERROR`, which the client parks permanently | ✅ |
| `GET /api/log-sheets/{id}/bundle` and `/entries` | ❌ 403 — the sheet stayed in their inbox but could not be refreshed, so «ادامه‌ی کار» and every online reopen of the fill page failed | ✅ |
| `GET /log-sheets/{id}` in the panel | ❌ 403 — reachable from «کارتابل من», which has never had a unit filter, and then denied | ✅ |
| `POST /api/log-sheets/batch` | ✅ | ✅ |

The branch lives in `LogSheetAccessService.canView`, so every object-level check inherits it at
once — see [security.md §1](security.md#1-the-three-layers).

**The blast radius is one row and one person.** `assignee_user_id` is server data, never a client
parameter, and `release` / `reassign` / `takeover` revoke it the instant ownership moves: a former
assignee is refused again immediately. An operator from another unit who is *not* the assignee is
refused exactly as before.

**Deliberately not applied to the list queries.** `/log-sheets` stays unit-scoped SQL — a sheet in
a unit you no longer belong to does not belong in that unit's listing. Their own work reaches them
through «کارتابل من» and the mobile inbox.

Regression: `AttachmentApiIntegrationTest` § *The assignee's own work, after they leave the unit*,
which keeps the four cross-unit refusals green alongside it.

## Returning a sheet to the pool — and why the tablet cannot

**An operator can release a sheet from the web panel, and deliberately not from the PWA.** This
is a decision, not a gap. Somebody will eventually notice the asymmetry and "fix" it; read this
first.

### What exists today

| Surface | Who sees a release button | Where |
|---|---|---|
| Web panel | anybody with `POST:/log-sheets/{id}/release` — OPERATOR included | the sheet's own page |
| PWA — «کارهای من» | **nobody** | an operator's own assigned sheet offers only «باز کردن» |
| PWA — «کارهای واحد» | supervisors (`isSupervisor`) | `LogSheetListPage`, `variant === 'team'` |

The API endpoint and the permission both exist for operators. It is the tablet's *own-work* card
that does not offer the action.

### The fact that decides it

```ts
// services/auth/sessionContext.ts — the outbound queue
if (sheet.status !== 'submitted') return false
```

**The submit queue still carries only completions**, and that is what the release asymmetry was
argued from. The premise has weakened since progress sync (§3.5): a round being walked with a link
available now reports its values as they are taken, so releasing it no longer necessarily strands
them. It can still strand them — an operator underground has reported nothing — so the reasoning
below stands, but it is now about *the offline case* rather than about every case.

That makes the tempting scenario the dangerous one: an operator fills twenty assets, does not
submit, and hands the sheet back. Those twenty readings never reach the server, the next operator
starts from an empty sheet and repeats the walk. It is not data *corruption* — the work is
archived locally, see below — but it is work silently thrown away, and putting the action one tap
away in the field makes it far more likely than a walk to a PC does.

Two supporting reasons:

- **Release needs the network, and the tablet is where there often is none.** The supervisor's
  release button is already `disabled={!canUseServer}`. An operator underground would get a
  disabled button and no explanation. The panel is by definition used where there is a network.
- **Claiming and releasing are not symmetrical.** Claiming is safe and reversible. Releasing while
  holding unsent work detaches that work from its owner. The friction is doing something useful.

### What actually happens if they do release from the panel

Traced, not assumed:

1. Server: status → `PENDING`, assignee cleared.
2. The tablet's next sync leaves the local draft **untouched** — `isAssigneeMismatch` returns
   false when the server assignee is null, so `alignLocalWorkflowWithServer` returns no action.
   The operator still sees their draft, for a sheet they no longer own.
3. When somebody else claims it, the assignee now differs, `alignLocalWorkflowWithServer` returns
   `reset-draft`, and `applyLogSheetBundle` calls **`archiveLocalWorkBeforeClear` first**. The
   readings survive as a read-only snapshot in `logSheetUserArchives`.

So nothing is lost from the device. Whatever the round had already reported is on the server;
anything taken since the last report is not.

### If this is ever revisited

- **Do not simply add the button.** It must refuse — or hard-confirm — when
  `sheetHasLocalEntryData(sheet)` is true, and the honest version submits first.
- **The cheaper improvement is not a button.** Neither side warns the operator that releasing
  abandons unsent readings, and the panel *cannot* know a tablet holds a draft, because that
  draft never left the device. A marker on the tablet's own-work card — «۲۰ مورد ثبت‌نشده روی این
  دستگاه» — is the information the operator needs before walking to a PC, and it helps in other
  situations too.

## Reporting progress while the round is still being walked

**A round is no longer invisible until it is submitted.** An operator could fill twenty assets in
the first hour, be online the whole time, and a supervisor looking at the sheet saw `ASSIGNED`
with no data at all. If the sheet then changed hands, the next operator opened an empty form and
re-walked ground already covered.

`POST /api/log-sheets/progress` closes that. Every operator save marks the row, and the ordinary
sync tick reports it.

### What it writes, and what it refuses to

It writes the values **straight into `log_sheet_entries`**, through the same merge a mobile submit
uses — `storableFormData`, `wouldBlankUnseenAnswer`, `EntrySeverityEvaluator`, and the
`formDataChanged` gate that decides authorship. That is the whole reason a handover now carries
the first operator's work: their readings are already the sheet's readings, named with their
`filled_by_user_id`, before anybody reassigns anything.

It is **not** a completion, and nothing in it may become one:

| | |
|---|---|
| Sheet status | `ASSIGNED` → `IN_PROGRESS`, `started_at` once, `draft_saved_at` / `draft_saved_by_user_id` / `draft_source = MOBILE` |
| Action log | one `START` row, on the first report only. No `COMPLETE`, no `SUBMIT` |
| `completed_at` / `submitted_at` | untouched |
| Asset status requests | **none.** Completing a round *proposes* an asset's new state; a round in progress proposes nothing, and the operator may still correct the value before they submit |
| A refusal | **no `log_sheet_void_submissions` row** for `SUPERSEDED` / `CANCELLED` / `VALIDATION_ERROR` / `ERROR` — the work is on the device and still deliverable. **`EXPIRED` is the exception (V25, issue B-02):** the readings are kept as the round's one *late-progress* row — see «After the deadline» below |

### Three rules that make it cheap and safe

**Only what changed is sent.** The device filters on `locallyEditedAt` — the marker that means
"somebody edited this *on this device*" — so the payload is proportional to readings actually
taken rather than to the size of the sheet times the tick rate. A cleared answer is dirty too,
and `wouldBlankUnseenAnswer` still decides whether to honour the blank.

**Idempotency is by value, not by key.** There is no `clientActionId`: progress is *meant* to be
re-sent, and a unique action key would answer the second push `DUPLICATE` and quietly stop the
supervisor's view advancing. Re-sending values the server already holds changes nothing —
`formDataChanged` is false, so no authorship moves and no revision row is written.

**The deadline is judged on the server clock, not on a device time.** The opposite of a
completion, which is judged on `completed_at` so on-time work delivered late is still accepted. A
progress report is about a round still being walked; there is no earlier moment it could belong
to, and accepting one past `due_at` would let a tablet keep editing an expired sheet. A round
finished in time and delivered late is still accepted, by the completion path, exactly as before.

### After the deadline: refused, but kept (V25, issue B-02)

Before V25 a push after the deadline was answered `EXPIRED` and **dropped** — and that was the
end of an unfinished round walked out of coverage: no progress, no completion (the round is not
finished), and the readings existed only on the tablet. Now the push is still **not applied** —
the round's state at expiry is what reports read — but `keepLateProgress` keeps it:

- **one row per (sheet, operator)** in `log_sheet_void_submissions` with `late_progress = true`
  and the reason `Arrived after the deadline (unfinished round).` (the review page: «پس از مهلت
  رسید — راند ناتمام»). V25's partial unique index makes that a guarantee under a race;
- **merged on every re-send**: a newer reading of an asset replaces the older one, assets the push
  does not mention keep theirs, the round's own answers merge by key, `completed_at` is the latest
  device edit time among them ("when were these taken"; a time ahead of the server's clock is recorded as
  the server's), `synced_at` the server time;
- one `SUPERSEDE` action row when the readings first arrive, never one per re-send;
- only for the sheet's **current assignee** (anyone else is answered `SUPERSEDED` first), and an
  asset the round does not have is refused `ERROR`, not stored;
- answered `EXPIRED` with **`kept: true`** and `savedAt`.

**What a supervisor does with it: extend.** `extend` reopens the round; the tablet clears its
«sent late» stamp on the next inbox merge and sends the same readings again as ordinary progress,
which is applied. The kept row stays as the record that they first arrived late. Handing the round
to somebody else instead is safe too: the first operator's late readings stay in their row (and on
their tablet); the new holder starts from what the round held.

### Validation is partial, on purpose

`validatePartialEntry` skips the required-field check. A push happens at asset seven of forty, so
judging it against "every required field is present" would refuse every push until the last one.
The shape of the answers that *are* there is still checked — a number that is not a number, a
select value outside its options, a number outside its entry limit — because those would be refused at submit anyway, and letting
them into `form_data` early would show the supervisor a value the final submission then throws
out.

### Who may report

The **assignee, and only the assignee** — stricter than the submit path, which lets a plant-wide
actor complete a sheet they do not hold. Progress publishes unfinished work under the assignee's
name and stamps `draft_saved_by_user_id` with it, so "I am the person walking this round" is the
whole precondition. Anybody who wants the round has `takeover`, and taking it over is the honest
thing to record. Ownership is re-checked atomically in the same UPDATE that stamps the sheet, so a
takeover, reassign, release or cancel landing mid-push cannot lose.

Its own permission — `POST:/api/log-sheets/progress`, granted by V4 to every role that already
holds `POST:/api/log-sheets/batch`, **derived from that grant rather than from a list of role
codes**, so a duplicated role gets it too. A site can therefore turn the live-progress traffic off
without stopping anybody delivering a round.

### Round-level answers are pushed when they are saved

A per-asset save is reported on the next sync tick — one request per asset save would multiply the
fleet's cost by the size of a round. **«ذخیره پرسش‌ها» is pushed at once**
(`syncManager.pushProgressNow`, progress only, serialised with the timer's own push): it is pressed
once or a few times a round and the supervisor reads it live, and waiting for the tick — 30 s by
default, up to an hour on a tablet whose interval was raised — is what made a second save look as if
it never left the device. Two defects on the device that produced the same symptom are fixed with
it: a bundle merge now decides from the row **inside its write transaction**, so a save landing
mid-merge is never overwritten, and a bundle whose answers are **older than what this device
already delivered** (server time of the accepted push vs `sheet_form_updated_at`) no longer puts
the previous answers back. The card says where the saved answers are: on the device and queued,
refused (with the server's reason), or on the server. The PWA's `docs/sync.md` has the detail.

### What the supervisor sees

«N از M دارایی» on `/log-sheets` and «کارتابل من», a progress bar and «آخرین ذخیره پیش‌نویس» with
its author and surface on the sheet's own page, and the per-asset values themselves with
`filled_by_user_id` — all of which the detail page already rendered. Visibility lags by at most
one sync interval (30 s by default).

Regression: `LogSheetProgressSyncIntegrationTest`, and `progressSync.test.ts` on the device.

## Who wins when two people have touched the same sheet

Merging is **per entry**, never per field. Two people editing different fields of the *same*
asset is still last-writer-wins, and that is a knowing decision rather than an oversight:
field-level merging would settle that case too, and is a much larger change for a much rarer
conflict.

Within that, four rules — each of which exists because its absence cost real readings:

1. **`form_data` holds only answered fields.** A key is present only when the field has a real
   answer; an untouched asset is `{}`. Both write paths enforce it (`storableFormData`). A mobile
   submit resends every asset on the device, and the web form used to post every entry on every
   save — which is how one supervisor save wrote `{"Bar": "", "Status": ""}` onto all 40 entries
   of a sheet. The web page now posts one asset at a time, so it can no longer contaminate an
   asset nobody opened; the rule still holds on both paths, because a single dialog can just as
   easily send a field somebody cleared to an empty string.

2. **The device keeps what somebody edited *on it*, and takes the server's for everything else.**
   Not "where it has values", for two independent reasons. The operator emptying the last field
   *is* an opinion, and reading that as absence let the next sync restore what they had just
   deleted. And a value the device merely *received* is indistinguishable from one it typed —
   after any sync the device is holding this server's own readings — so "the local copy has
   values" is true for every filled entry on every synced device, and a supervisor's correction
   in the browser never reached the tablet, which then wrote the stale reading back over it.

   So the PWA records the opinion when it is formed: `locallyEditedAt`, stamped by every operator
   save including an emptying one, and set by nothing that receives from the server. It is the
   only thing the merge reads. Rows written before the marker existed are stamped once by a
   client-side migration rather than by a permanent fallback. Asking the loosest question of all —
   does the local copy have any *keys* — is what let a device that had been handed blank keys
   treat every asset as its own work and never accept a server value again.

   That marker is cleared the moment the server accepts the work, and ignored outright on a row
   that is already `submitted` + `synced`. Both, not one: without the first a marker outlives its
   submission; without the second, the reopen-and-continue path turns a delivered row back into a
   draft and re-arms whatever is left.

3. **A stale device may not blank an answer it never saw.** `wouldBlankUnseenAnswer` refuses a
   submit that would erase a stored answer when the device's echoed `(createdAt, updatedAt)` pair
   does not match the entry's. Equality, not ordering — for an untouched entry the device is
   echoing the server's own numbers, so device clock skew cannot flip the decision. When the pair
   *does* match, a blank goes through: clearing a reading you can see is a real thing operators do.

4. **An old copy that comes back does not replace what replaced it (issue S-55).** A device may still send a value this server already
   took and somebody then replaced. Such a value equals the replaced reading **and** carries its times
   (`log_sheet_entry_revisions.recorded_at` and `reading_created_at`); `LogSheetService.isReturnOfReplacedReading` leaves the
   reading that stands, and the rest of the submission is taken. The same numbers read again have new times and stand.

Together these are what makes the handover work: operator fills three assets and syncs, a
supervisor reopens the sheet and fills two more in the browser, the sheet comes back to the
operator — and both sets of readings survive, each still naming who recorded it. Regression:
`ReopenedSheetSupervisorEntriesIntegrationTest`, and `mergeLogSheetBundle.test.ts` on the device.

## What a correction replaces is kept

**A supervisor correcting an operator's reading no longer destroys it.** Every overwrite of a
non-empty answer writes the replaced value to `log_sheet_entry_revisions` — the reading, its
severity, how it was captured, who recorded it and when *on the device* — alongside who replaced
it, from which surface, and under what sheet status.

Before V4 this was the one path in the system where a real field measurement disappeared without
trace. The entry kept the new value with `entry_source`, `filled_by_user_id` and `updated_at` all
moved to the supervisor: attribution standing over a value nobody could see any more. Everything
else here goes out of its way not to lose a reading — `log_sheet_void_submissions` keeps a whole
payload the server refused, the tablet keeps `logSheetUserArchives` per user — and this was the
exception.

**Filling an empty entry writes nothing**, so a normal round produces no revisions at all; only
genuine corrections do. Three paths write them, all through one method and all gated on the same
`formDataChanged` flag that decides re-attribution: the mobile submit, the mobile progress push,
and the web fill form. Tying the two together is what stops them drifting — an entry whose
authorship moved without a history row, and a row written for a save that changed nothing, are
each a lie of their own kind.

It covers more than the supervisor case. Operator 2 redoing an asset operator 1 already read
writes one too, which is exactly what the handover flow now produces routinely.

The sheet's page renders it as a collapsed «مقادیر پیشین» panel under each corrected asset. Shape,
retention and the reasoning for storing the *old* value rather than the new one:
[schema.md](schema.md#log_sheet_entry_revisions). Regression:
`LogSheetEntryRevisionIntegrationTest`.

---

# 4. Validation and severity

Each field definition may carry thresholds in its `validation` JSONB — and since V5 an
individual asset may carry its own, which override the class's. On every submit,
`EntrySeverityEvaluator` computes:

- **`max_severity`** — `OK`, `WARNING` or `DANGER`, the worst across all fields
- **`breached_fields`** — which fields breached, as JSONB

Both are stored on the entry, so the exceptions report is an indexed lookup rather than a
re-evaluation of every reading ever taken.

> **`max_severity IS NOT NULL` is the exact test for "this entry carries a reading."**
> It is set on every submit and nulled when `form_data` is empty. Counting entry *rows*
> instead is what once made the data-quality report claim a 2% manual-entry rate when the
> truth was 67%, and show zero silent assets when 46 had gone uninspected. Two partial
> indexes exist to make this predicate cheap.

Validation runs against the **sheet's own snapshot**, not the current field definitions, so a
sheet re-validates the way it was filled.

### What is refused, and what is only judged

Two different questions, answered in two different places — and only one of them refuses:

| | Answered by | A value outside it |
|---|---|---|
| **Is this an answer at all?** Required, a number that is not one, an option not in the list, a **number outside its entry limit** (`entryRange` / `integerOnly`, roadmap §40), a **free-text answer that is not one string or is longer than 8,000 characters** (`MAX_FREE_TEXT_LENGTH`, roadmap §62) | `FormDataValidationSupport` | **refused** — never stored |
| **Is this answer normal?** The warning / danger bands, the alerting options, the state condition, and — for a number — `validation.rateOfChange.maxDelta` against the previous accepted sample. The limit may come from the class or from that asset's own band layer | `FieldValidationSupport.evaluateValue`, then `RateOfChangeApplier` on the live write | **stored and judged** — `max_severity`, `breached_fields`, `breach_causes` (`BAND_WARNING`, `BAND_DANGER`, `RATE`, or both), and an alarm if a rule counts it. The alarm copies the cause onto the value it shows |

An entry limit is the first kind: what is *possible* — a count out of a fixed total, a dial's
printed scale — not what is normal ([schema.md](schema.md) — `entryRange`). The refusal names the
limit («فیلد «چراغ روشن» باید بین 0 و 32 باشد»), so a limit set too tight is reported the first time
it blocks a true reading. Where each path refuses it:

| Path | A value outside the limit |
|---|---|
| Panel — the per-asset dialog (`POST …/entries/{entryId}/draft`) | 422 with the sentence, shown in the dialog, which stays open with what was typed. The dialog's draft is checked by `validatePartialEntry` like a tablet's progress push — before §40 it stored anything and left the refusal to «تأیید نهایی» |
| Panel — «تأیید نهایی», a round-level question's save | refused with the same sentence; the round stays open |
| Tablet — entry | the form will not save it, and says why as it is typed |
| Tablet — progress push | `VALIDATION_ERROR`; the device keeps the value, the push is retried after the operator corrects it |
| Tablet — final submit | **`VALIDATION_ERROR`** — the one outcome the app answers with correct-and-resubmit, so the operator fixes the value rather than losing the round. Reached only by a build that predates the limit, since a current one refuses at entry |

**Free text has one ceiling too (roadmap §62, 2026-12-12).** A `text` or `textarea` answer — and a
text cell of a line group, and a string in any type that has no check of its own — is at most
`FormDataValidationSupport.MAX_FREE_TEXT_LENGTH` (8,000) characters, counted in code points, and a
`text` / `textarea` answer is one scalar, never an object or a list. Before, a free-text answer was
checked for presence only, so a client holding the sync permission could store megabytes in one key
of `form_data`, read again by every bundle, report page, export and integration-API page. The
longest answers measured on the test database were 151 characters in a round and 347 in a filing.
The panel inputs (`fill-field-input.html`, `line-group.js`) and the tablet's fields stop typing at
the same number, so the refusal — `VALIDATION_ERROR` at sync, «فیلد «…» حداکثر 8000 نویسه می‌پذیرد»
on the panel — is reached only by a client that ignores them. It runs on every write path the entry
limit runs on, round and form alike.

Nothing in the bands, the severity or the alarm evaluation reads the limit, so a value inside it
is judged exactly as it would have been without one.

### A threshold is a range or a set of options, by type

`FieldValidationSupport.evaluateValue(dataType, value, validation, siblings)` is the single entry
point, and it is the only place this choice is made. Every write path calls it; so do the
exceptions report, the dashboard tile and the per-asset value history.

| Type | What a threshold is | Breach |
|---|---|---|
| `number` | `warning` / `danger` as `{min, max}` | the reading falls **outside** the range |
| `select` | `warningOptions` / `dangerOptions`, lists of option values | the chosen option is **named in** the list |
| `multiselect` | the same two lists | the **worst** of the options chosen |
| everything else | — | never; `OK` always |

> **The polarity is inverted between the two, and the wording in the UI says so.** A number must
> stay *inside* its band; an option *is* the alert. The admin screens read «شدت هر گزینه» with
> «اگر اپراتور این گزینه را انتخاب کند…», never «بازه», for exactly this reason.

**The wording follows the type too.** `FieldValidationSupport.messageFa(dataType, severity)` is
what every surface showing a severity to a person must call — the one-argument form says
«خارج از بازه خطر است», which describes a range a choice field does not have. A chosen
option reads «این گزینه خطر محسوب می‌شود» instead.

### A threshold may apply only in one state of the asset

A `number`, `select` or `multiselect` parameter may carry a **state condition**: its thresholds
are judged only while **another answer on the same entry** says so. «جریان کمتر از ۴٫۵ خطر است»
is true of a running pump and meaningless for a stopped one.

The stored shape and the full evaluation order are in
[schema.md](schema.md#conditions--when-those-thresholds-apply). What matters here:

- The whole `form_data` of the entry is passed to `evaluateValue`, so a cross-field rule costs
  **no query and no second pass** — the map is already open at the moment severity is stamped.
- When no condition holds, the parameter is **`OK` — suppressed by design**, not «not read». The
  reading is still stored, synced, exported and trended. **So the operator never has to leave a
  box empty to avoid a false alert**, and the data-quality and asset-history pages keep the value.
- A parameter whose condition cannot be read — an operator this build does not know, a sibling
  the entry has no answer for — is suppressed, never alerted. A malformed rule must not become a
  queue full of alarms.
- The condition is part of `validation`, so it is **frozen into
  `field_definitions_snapshot`** with the bands it gates: re-tuning it later does not re-judge
  history, exactly as re-banding does not.
- It is shown to the operator. The fill page's band chips carry a «فقط وقتی …» chip beside them,
  and the PWA's hint line says the same, because a band printed without its condition **is** the
  rule as far as the reader is concerned.
- The web fill page's **live** colouring is withheld for a gated field (the server still judges it
  on save). `log-sheet-fill.js` knows nothing about conditions, and teaching it would be a third
  implementation of the judgement beside Java and the PWA's TypeScript.
- A **sheet-level question** cannot carry one — it belongs to the round, so there is no per-asset
  `form_data` to gate on.

Two further rules, both deliberate:

- **Adding a vocabulary never raises an alert on its own.** A `select` with options but no
  severities is always `OK`, so marking which choices matter stays an explicit act.
- **Matching is trimmed but case-sensitive**, because `FormDataValidationSupport`'s submit-time
  allow-list already is. Normalising case here would let a stored reading fail its own field's
  validation. Note that field *keys* are matched case-**in**sensitively — the two rules differ,
  and AGENTS.md #154 is about mistaking one for the other.

A select field was judged by the numeric rule until this was made type-aware, and that rule
answers `OK` for anything that is not a number. Since `max_severity` is written in one place and
read everywhere, the effect was a field that could be configured and could never alert —
invisibly, because `OK` and "not configured" look identical in a report.

### Where a band comes from

Three layers, most specific first. `AssetFieldResolver` is the only implementation of this, and
both the live path and the frozen-snapshot path go through it so they cannot drift apart.

| Layer | Set on | Wins over |
|---|---|---|
| The asset's own override | `asset_entries.field_overrides`, when `field_source` is not `INHERIT` | everything |
| The sub-class | a `field_definitions` row whose `class_id` is a class with a `parent_id` | its parent |
| The class | the ordinary `field_definitions` row | — |

`field_source` decides how far the asset's layer reaches: `RANGES_ONLY` may only change the
**thresholds** — the numeric bands *and* which options alert, since both are thresholds rather
than structure — so a field added to the class still arrives and the class keeps owning every
vocabulary; `FULL` detaches the asset's field list entirely, so it does not. The second is the dangerous one and the admin screen says so, because
the failure is silent — forty pumps pick up a new field and three do not.

Under `RANGES_ONLY`, a field **removed** from the class disappears from the asset too — an
override cannot keep alive a field the class no longer has. The asset's override for that key
is not erased by the class change, so it applies again if the key returns; but the asset's
parameter screen renders its rows from the class, so saving that asset while the field is gone
drops the orphan for good. `schema.md` has the full table, and
`RangesOnlyFollowsClassChangesIntegrationTest` is all four cases as tests.

> **Order matters when resolving.** Narrow the definitions to the entry's class *first*, then
> apply the asset's override. An override names a field key and nothing else, so applying it to
> a multi-class list collapses two classes' identically-named fields into one. AGENTS.md #146.

---

# 5. Asset status requests

**Completing a log sheet proposes an asset status change. It does not make one.**

If an asset has a `status` field and the reading differs from the asset's current status,
completion raises a row in `asset_status_change_requests` with `status = PENDING`. The asset's
own `status` column does not move.

```
reading differs ──► PENDING request ──┬── approve ──► asset.status changes + history row
                                      ├── reject  ──► nothing changes
                                      └── (undo)  ──► back to PENDING, asset restored
```

A supervisor may also raise one manually, without any log sheet.

### Whose `status` field — the asset's, not its class's

**"Has a status field" is answered by the asset's resolved schema**, which since V5 is
class → sub-class → asset. Two paths answer it, and they read different sources on purpose:

| Path | Resolver | Source |
|---|---|---|
| Raised by a completed round | `LogSheetFieldDefinitionsService.resolveForEntry(sheet, entry)` | the sheet's **frozen** snapshot — the form the operator actually filled |
| Filed by hand | `AssetFieldOverrideService.effectiveFields(asset)` | the asset's **live** definitions — a request made by hand is made against today's configuration |

Both were previously keyed by class, and both were wrong in the same direction: a `FULL` asset
declaring a `status` field its class does not have recorded a state that changed nothing — the
round was approved and the equipment's status silently stayed as it was. The hand-filed path had
a second defect of its own, older than the per-asset feature: it read `field_definitions` for
`asset.class_id` **directly**, so a **sub-class** asset whose `status` is declared on its parent
reported «این دارایی فیلد وضعیت ندارد» and no request could be filed at all.

The reverse case needs no guard: an asset that **removes** the class's `status` field cannot
produce a value for it, because the strip keeps only keys the resolved definitions name.

The key is reserved for that workflow. On the class editor a field keyed `status` cannot be a
`lookup` / `lookupmulti` and cannot allow a typed answer: the request, the approval and the
reports all read a select option, and a reference-list object or a free-typed string cannot be
applied as the asset's state. The add-field dialog says this in Persian under the key. A
`FULL` asset that invents its own field with the same key is still treated as the status
reading, so that parameter must stay a select too — a lookup stored there would be stringified
and truncated into the status column.

Pinned by `AssetStatusIntegrationTest` § *whose schema decides* and § *a manual request
resolves the asset's current definitions*.

### The only-latest guard

**Only an asset's newest request may be undone or rejected after approval.** Undoing one in the
middle would roll the asset back over decisions taken since. This is what
`idx_ascr (asset_id, id DESC)` serves.

### Three status columns, none redundant

| Column | Set when | Why separate |
|---|---|---|
| `previous_status` | raised | what the asset read **at the time of the reading** — context for the decider |
| `requested_status` | raised | the proposed value |
| `applied_old_status` | **approved** | what the approval actually **replaced** — the only safe value to restore on an undo |

The first and third diverge whenever anything else moved the asset in between, which is exactly
when an undo would otherwise get it wrong.

### A request whose reading no longer stands

A supervisor may reject or replace the reading that raised a request. The request stays in the list, and approving it is refused («ثبت مبنای
این درخواست رد یا عوض شده است…»): the asset would take a state nobody stands behind. The check runs with the round locked, so a page opened
before the change cannot pass it. Reject it, or raise a request by hand (issue R-73).

### The timestamp is the reading's, not the approval's

`asset_status_history.changed_at` is when the **reading** was taken. A supervisor approving
Monday's round on Wednesday must not stamp Wednesday onto the plant record. This is what
`asset_status_change_requests.reading_recorded_at` (migration V2) carries.

The approval queue at `/asset-status-requests` shows **both** times on each row — *ثبت درخواست*
(when the request was created on the server) and *ثبت در دستگاه* (`reading_recorded_at`). They
carry different moments, and the second is the entry's **`created_at`** — the log sheet's
«ثبت داده» column, when the operator first recorded the reading on the device.

> Deliberately **not** `updated_at` («آخرین ویرایش»), which is what it used to be. That column
> moves every time the entry is touched again — a later correction to another field of the
> same asset, a supervisor's edit on the web form — and each of those dragged the recorded
> observation forward to a moment nobody was at the equipment. On approval this value becomes
> `asset_status_history.changed_at`, so the drift landed in the asset timeline too.
> Pinned by `AssetStatusIntegrationTest` § *when the change is dated*, which sets the two
> device times to different values so they cannot be confused again.
diverge by exactly the length of the offline gap, so showing only the first made every synced
round look as though it had been inspected on arrival. The second line is rendered only when the
value is present: a manually raised request has no reading behind it, and rows written before V2
have none either — a `th:if` on the field, not an empty placeholder.

---

# 6. When the server rejects a submission

## The deadline is judged on when the work was done, not when it arrived

This is the rule that makes an offline round deliverable, and it is not guessable from the
status column. `submitIfStillCompletable` compares the deadline against the **device's**
`completed_at`:

```sql
AND s.status IN :completableStatuses
AND (s.dueAt IS NULL OR s.dueAt >= :completedAt)
```

and `COMPLETABLE_STATUSES` **includes `EXPIRED`**:

| Sheet status | Finished before `due_at` | Finished after `due_at` |
|---|---|---|
| `PENDING` / `ASSIGNED` / `IN_PROGRESS` | Accepted | Refused → void submission |
| **`EXPIRED`** | **Accepted** — the scheduler simply got there first | Refused → void submission |
| `SUBMITTED` / `CANCELLED` / `VOIDED` | Refused → void submission | Refused |

An operator who finishes a round at 17:55 against an 18:00 deadline and only reaches signal at
19:30 keeps their work. Without this, every round walked out of coverage would be lost to the
scheduler, which is the whole scenario this system exists for. It is also why the scheduler's
own expiry (`OPEN_FOR_EXPIRY_STATUSES`) deliberately excludes `SUBMITTED` — expiry and
completion race, and completion must win when it was genuinely first.

**A completion time in the server's future is a clock fault, not a claim (V28, issue B-17).** The
rule above trusts the tablet's clock, and a tablet on a plant network with no internet route has
nothing correcting it. Two layers now hold it:

- **The app sends server time.** The PWA measures `server − device` on every answer that carries
  the server's time (sign-in, bootstrap, the inbox) and stamps `completedAt` with the corrected
  clock (its `serverNow()`); every deadline it decides locally — expiry, extension, the session
  check — uses the same clock. It sends the correction it applied as `clientClockOffsetMs`.
- **The server refuses the future.** A `completedAt` (or `submittedAt`) more than
  `app.sync.device-clock-future-tolerance-ms` (5 minutes) ahead of the server's own clock is stored
  as the **receipt time** — the latest moment the work can truly have been finished — and judged on
  that; the claim is kept in `completed_at_reported`. A round finished on time on a tablet two days
  fast is therefore **accepted**, where it used to be refused as late. A time in the past is never
  moved: an old completion is legitimate offline work, and a slow clock cannot be told from it.

`completed_at_reported` and `client_clock_offset_ms` are kept on the round and on a void
submission; the round's page and the void page say in a sentence what the tablet's clock did, and
a round that arrived 72 hours or more after its completion says so too
([schema.md](schema.md#log_sheets)). Neither column is ever used to recompute anything.

**A tablet that knows its clock is behind says so (V81).** Offline, with its clock more than five minutes before its own last contact
with the server, the app stamps that last contact and sends `clientClockBehindMs` with the round (a form's final submit does the
same). The round is accepted and judged as always; its page says «زمان تکمیل قطعی نیست», and an administrator finds it at
[`/clock-reports`](reports.md#clock-reports).

**What this does not settle.** A clock set back is still the device's word: the server cannot
refuse a time in the past, and the app's floor (it never reads earlier than the server time it last
saw) bounds it only to the last sync. `entrySource` is likewise the device's word (issue B-17).

**The device no longer pre-judges this (V25, PWA issue P-02).** It used to mirror the rule and
not send a round it had finished late, "so it does not queue work the server is certain to
refuse" — which removed the only chance that work had of being kept. It now sends every
completion once and records the answer; it still re-queues, with a new key, a completion that was
refused while the deadline later moved (an extension). See the PWA's `docs/sync.md`.

## The payload is never dropped

A tablet may still sync a round the server will not accept: the sheet was cancelled, somebody
else already submitted it, or the work genuinely finished late.

**The payload is not dropped.** It is stored in `log_sheet_void_submissions` with the complete
submission as JSONB. The operator did the work; discarding real field data over a timing
problem would be the worst possible outcome. A supervisor reviews it and, if those readings are the
ones that should stand, makes them the round's own ([next section](#accept-submission)).

**Until V25 the third case was not true** (issue B-01): a round finished after `due_at` was
answered `EXPIRED` and stored nowhere, by both `submitOne` and `resolveFailedCompletion`'s
fall-through. Both now go through `voidSubmission`, so the table above holds for every row. The
answer the device sees is unchanged (`EXPIRED`), plus `kept: true`. What makes such a round stand
is **`extend`**: the tablet re-queues the completion with a new key, and it is then accepted on its
own `completed_at`. A round left unfinished at the deadline is kept the same way, by the progress
path (§3.5, «After the deadline»).

<a id="accept-submission"></a>
## A supervisor may make a kept submission the main one (V79)

«پذیرش به‌عنوان ثبت اصلی» is on the page of the kept submission itself
(`/log-sheets/{id}/void-submissions/{voidId}`), never on the round's page: the supervisor first sees
the two side by side, asset by asset, then chooses which assets (and the round's own answers) to take,
writes a **mandatory reason** and confirms a dialog. `LogSheetVoidAcceptanceService.accept`, one
transaction under the round's row lock:

- **Nothing is deleted.** Each replaced reading becomes a previous value of its asset
  (`log_sheet_entry_revisions`). When the round had a finished submission, that one is also kept
  whole as a row with `origin = DISPLACED`, which can itself be accepted, so the readings can be put
  back. What cannot be recalled is what already left the system: a webhook, or a decision somebody
  took on the old reading. The dialog says so.
- **The time does not matter.** A submission finished earlier than the standing one may replace it;
  the supervisor's reason is the authority. Readings keep their own author and their own time.
- **All or part.** Taken whole, or onto a round nobody had finished, the round becomes the work of the
  person who sent it, at their completion time. Taken in part, the round stays the work of whoever finished
  it and only the chosen readings change author. Since V87 a part taken from a finished round makes no
  `DISPLACED` copy and **does not close the submission**: another asset may be taken from it later. Each
  replaced reading carries its own decision ([below](#reading-decisions)).
- **Which rounds.** `EXPIRED`, `CANCELLED`, `PENDING`, `SUBMITTED` and `VOIDED` become or stay `SUBMITTED`.
  `ASSIGNED` / `IN_PROGRESS` is refused until it is released, because a tablet is still filling it.
  `APPROVED` is refused until the approval is withdrawn.
- **Checked again on the server**: the values against the round's own frozen schema, and the round's
  `updated_at` against the one the page showed. If somebody changed it meanwhile, the supervisor compares again.
- **What follows**: severity and rate of change are recomputed, alarms are re-evaluated from the
  readings, status requests are raised from the new readings, the media of the two submissions
  change places (`AttachmentService.exchangeKeptFiles`), and an excuse for the old state is taken back.
  The history line `ACCEPT_SUBMISSION` names both people, how much was taken and why.

A submission taken whole is closed; one taken in part stays open. **Known limit:** the tablet whose submission was refused keeps saying
«این لاگ‌شیت قبلاً توسط شخص دیگری تکمیل شده است» on its own row after the acceptance; the panel is right,
and the row leaves the tablet with its retention. `AcceptKeptSubmissionIntegrationTest`.

<a id="reading-decisions"></a>
## A supervisor decides which reading of one asset stands (V87, roadmap §83)

**Nobody has to visit the assets.** «تأیید» on the round accepts every reading as it stands. Only when one
reading must be replaced or refused does the supervisor press «بررسی ثبت‌ها» on that asset's
row, before approving, and only that asset changes. The approval dialog says how many were changed.

`/log-sheets/{id}/entries/{entryId}/readings` shows the reading that stands, every other reading anybody
recorded for the asset in this round (newest first, only the parameters that differ), and the decisions so far.

| Action | On the page | What happens |
|---|---|---|
| `TAKE` | «این ثبت معتبر شود» on a reading from «سینک‌های ابطال‌شده» | it stands with its **own** author, time and way of capture; the submission stays open |
| `RESTORE` | the same button on an earlier reading of this round | the same |
| `CORRECT` | «اصلاح مقدار» (or «ثبت مقدار» on an empty asset), **ADMIN only until a role is given it** | the changed values under that person's name; the first-recorded time stays |
| `REJECT` | «رد این ثبت» | no reading stands: the row is empty, as if nobody had read the asset |

- **A reason is required**, up to 1,000 characters. `ReadingDecisionService.decide` is one transaction under the
  round's row lock; if the round changed after the page was opened, the supervisor compares again.
- **Only `SUBMITTED`.** An approved round needs its approval withdrawn first, a voided one its restore. An open
  round belongs to a tablet. The round is not reopened: its completer, time and state stay.
- **Nothing is lost.** What stood goes to `log_sheet_entry_revisions` with its author and time and is shown in
  «مقادیر پیشین» with the decision under it, and on the round's page in its own section «ثبت‌هایی که سرپرست
  کنار گذاشته است»: which asset, whose reading, what replaced it, who decided, when and why. The round's history gets
  one `READING_DECISION` line. Any decision may be followed by another, back and forth.
- **A rejected reading leaves the row**, so every report, dashboard and export counts the asset as not read,
  with no condition of its own. «ثبت رد شد» is read, never stored: the row is empty and its newest decision is
  `REJECT` (`RejectedReadings`). A later reading ends it by itself.
- **The only reading of a round** without answered questions cannot be rejected: that is «ابطال».
- **Each action is an endpoint with its own permission (V88)**: opening the page, `…/take`, `…/restore`, `…/reject`,
  `…/correct` ([security.md](security.md)). A button a person may not use is not drawn, and the server refuses it either way.
- **Choosing is not writing.** A supervisor chooses between recorded readings. Typing a value nobody recorded is
  ADMIN's alone until the roles page gives it to somebody; a supervisor who needs another value reopens the round, takes
  it and records it there.
- **What a correction can write**: numbers, texts, choices, dates, a place, a reference-list code. Photographs,
  voice, signatures and calculated values are not typed here: files and signatures stay as they are, a calculated
  value is computed again. For another photograph the round is reopened.
- **What follows**: severity and rate of change are judged again with the round's frozen bands, alarms are
  evaluated again ([alarms.md](alarms.md)), a changed status answer raises its request, and a waiting status request or a
  maintenance need whose reading was taken away **says so and is not changed**: somebody may already be working on it.
- **Not judged again**: the rate-of-change verdict of rounds finished later.

**The next operator.** After such a decision the round may be reopened or extended and given to anybody. Each bundle
entry carries the reading that stands with its real author, and a rejected asset arrives empty with `rejection
{at, byName, reason}`; the tablet shows «ثبت قبلی رد شد» and the reason. **A tablet cannot undo a decision by
accident:** an entry equal to a reading that was set aside, with a device time not later than it, is an old copy
and is ignored (`LogSheetService.isReturnOfSetAsideReading`). A newer reading stands, even with the same numbers.
The files of a set-aside reading are kept and do not count against the asset's photo limit.

Tests: `ReadingDecisionIntegrationTest`, `CorrectableFieldsTest`, and with two tablets and a running server
«continued after a supervisor chose one reading» in the PWA's `liveSyncScenarios.test.ts`.

<a id="excuses"></a>
## A round that was not done, or was finished in part, for a valid reason (V79, roadmap §47)

**An excuse never changes a round's status or its readings.** It stands beside them, on
`log_sheet_excuses` and as `excuse_kind` / `excuse_state` on the round, and is what the adjusted rate of
[reports.md](reports.md#compliance) reads. Reasons are a closed list (`ExcuseReason`): «شرایط جوی»,
«توقف ایمنی یا مجوز کار», «توقف یا تعمیرات اساسی واحد», «مسدود بودن مسیر یا محل», «شرایط اضطراری»,
«خرابی سامانه یا دستگاه» and «سایر», which needs an explanation. The tablet receives the list on
bootstrap (`excuseReasons`); a server that sends none switches the feature off on it.

| Situation | Who says it | What happens |
|---|---|---|
| Nobody took the rounds: a storm | a supervisor, at «رویدادهای عذر موجه» | one event for units, a time range and a reason; every `EXPIRED` round of those units (sub-units included) whose deadline falls inside it is excused at once, and those that expire later are picked up each minute |
| Taken, nothing done | the operator, «نتوانستم انجام دهم» on the tablet, offline too | `NOT_DONE`, waiting for the supervisor. The round stays open: if the weather clears it can still be walked, and completing it takes the excuse back |
| 10 of 50 assets read | the operator, «پایان ناتمام با دلیل» | the round is **completed** with its 10 readings, which are ordinary valid readings, and an `UNFINISHED` excuse waits |
| The supervisor already knows | the supervisor, on the round's page | recorded and approved in one step |

- **Decided by a supervisor of the round's unit** (`LogSheetSupervisorGuard`). A rejection needs a reason. A
  decision may be changed later, an excuse may be withdrawn, and each step is a line in the round's history
  (`EXCUSE_REQUEST` / `_APPROVE` / `_REJECT` / `_WITHDRAW`).
- **Evidence is stored with the request**: how many assets had a reading and when the last one was
  taken, as the server knew them.
- **An ordinary submission with empty assets needs no reason** and is not marked. The operator chooses to say it.
- **Overtaken by events**: completing, extending, reopening or cancelling the round takes the excuse back, because what
  it explained is no longer the case.
- **Events** last at most 92 days, start within the last year or the next 31 days, and may **hold back scheduled
  generation** in their units. A held-back round is counted in `log_sheet_excuse_skipped_runs` and is not raised
  later. Changing the end or cancelling the event brings the rounds back in line. An event never overrides an
  excuse a person gave or withdrew.
- **Delivery**: `POST /api/log-sheets/excuses`, a batch of independent items keyed by
  `clientActionId`; `RECORDED`, `DUPLICATE`, `REFUSED`, `RETRY_LATER`, `ERROR`. «پایان ناتمام» travels
  inside the round's own submission (`excuse`), so a round is never finished with its reason
  lost. The bundle carries the current one (`excuse`), so the operator sees the verdict. When that submission arrives too late and is only kept, the reason becomes a `NOT_DONE` request.

`RoundExcuseIntegrationTest`, `RoundExcusePagesIntegrationTest`.

## A replay is answered with what it was (V25, issue B-03)

A submission whose response was lost on a weak link arrives again with the same
`client_action_id`. Before V25 *any* known key was answered `DUPLICATE` — including one recorded
on the `SUPERSEDE` row of a **refusal** — and the tablet, reading `DUPLICATE` as delivered, marked
a refused round `synced` and cleared its markers. Now `LogSheetActionLogger.replayedAs` returns
the action the key was recorded on, **only when the same person recorded it**:

| The key was recorded on | The replay is answered |
|---|---|
| `COMPLETE` (delivered) | `DUPLICATE`, as before |
| `SUPERSEDE` (refused, kept) | judged again from the sheet's current state; `voidSubmission` sees the key and writes **nothing twice** (no second void row, no second action row) — answered with the current refusal and `kept: true` |
| by somebody else, or not at all | not a replay |

A completion reached on a re-judged replay does not record the key again (`client_action_id`
is unique, and it already sits on the `SUPERSEDE` row).

## Nothing is kept for somebody with no claim on the sheet (V25, issue B-04 §1)

`voidSubmission` now first asks whether the caller has a claim on the sheet: they can see it
(`canView` — the assignee, a unit they belong to, or a plant-wide role), **or they held it at
some point** (a `CLAIM` / `TAKEOVER` they made, or an `ASSIGN` / `REASSIGN` / `TAKEOVER` naming
them — `LogSheetActionLogRepository.everHeldBy`). The second half is what voids exist for: an
operator moved to another unit while offline must still be able to deliver what they walked.
Without a claim the answer is exactly that of a sheet that does not exist (`ERROR`, «لاگ‌شیت
روی سرور یافت نشد.») and nothing is written — no oracle for which ids exist or their state.

## What one person can leave on a sheet is bounded (V26, issue B-04 §2–§4)

A claim on the sheet is necessary, not sufficient. Three bounds follow it, in `voidSubmission` and
`AttachmentService.upload`:

| What | Rule | Answer |
|---|---|---|
| The **same content** again (any key) | matched by `payload_hash`, the SHA-256 of the per-asset payload and the round's answers with keys sorted | the existing row's `synced_at` moves; nothing new; `kept: true` |
| **Different** content, past five per person per sheet (`MAX_KEPT_SUBMISSIONS_PER_PERSON`) | not stored | the round's outcome with **`kept: false`** — said, not left out, because `SUPERSEDED`/`CANCELLED` otherwise imply kept and the tablet would treat its only copy as delivered |
| A payload naming an **asset the round does not have** | not stored | `ERROR` with the asset message |
| **Evidence** for a void, past the field's ceiling | the ordinary per-field ceiling, counted over that void's own evidence (same field, same kind) | `400` — the void's list of files never changes, so the device parks it rather than retrying |

A real operator reaches two or three different refusals on one round (a late completion, a
re-send after an edit, a takeover race); five is a script. The late-progress row (one per person)
is not counted. The cap counts rows, so content already kept is still answered `kept: true` past
it. Regression: `LateWorkKeptIntegrationTest` (§2–§3), `AttachmentApiIntegrationTest`
(`aVoidCannotDeliverMoreEvidenceThanTheFieldAllows`).

## A photo whose reading was kept, not stored (2026-12-17)

An operator who still holds the round uploads a photo as an ordinary live attachment of the round;
the reading that names it can then be refused and **kept** — completed after the deadline
(`EXPIRED`), or superseded. The file is a live row of the sheet, but only a
`log_sheet_void_submissions` row names it. `AttachmentService.liveRoundFiles` therefore leaves it
out of the **bundle** and the **integration detail**, and `adoptIntoFieldReference` never writes it
into a reading from the web fill page, until a reading of the round names it. The two cases:

- **The deadline is extended for the same operator** (`extend` → `IN_PROGRESS`). The tablet
  re-queues the round (`resolveReopenedSheetUpdates`) and re-sends it; the stored reading names the
  photo, and from then on it is the round's like any other. Checked live on 2026-12-17: an
  offline-filled reading with a photo, completed after the deadline, kept as void #2, extended by
  the supervisor, re-sent automatically on the next inbox pull — the round `SUBMITTED` with the
  reading and its one photo, and the operator's dialog showing both.
- **The round is handed to somebody else.** The photo never appears as theirs, and is never adopted
  into their reading. Its bytes stay: the void names it, so it is protected from reclaiming, and
  the supervisor sees it on the void's page.

The per-field ceiling still counts such a file; the integration summary's `attachmentCount` does not since V92.
Regression: `LateWorkKeptIntegrationTest` (the three tests on a kept-only photo).

---

# 7. Endpoints

## Web panel — `/log-sheets`

[`LogSheetWebController`](../src/main/java/com/hnp/backendofflinefirst/web/LogSheetWebController.java)

| Method | Path | Purpose |
|---|---|---|
| GET | `/log-sheets` | List, with the filters below. `?fromAlarm={id}` (V70) opens the custom-sheet dialog on that alarm's asset and unit — see «A custom round raised from an alarm» below |
| GET | `/log-sheets/export` | Excel export of the filtered list — the same `LogSheetListFilter`, so the file cannot disagree with the screen |
| GET | `/log-sheets/options/filter-units` · `filter-templates` · `filter-assignees` | The filter bar's searchable pickers, each limited to what the caller may see (`GET:/log-sheets`) |
| GET | `/log-sheets/{id}` | Detail — entries, readings, media, action history |
| GET | `/log-sheets/{id}/fill` | The fill form |
| POST | `/log-sheets/{id}/draft` | Save a draft — sets `draft_saved_at` with `draft_source = WEB`. From the fill page this now carries the sheet's notes only |
| POST | `/log-sheets/{id}/entries/{entryId}/draft` | **One asset's readings**, from the fill page's dialog. Answers with that asset's read-only summary re-rendered. `entryId` is checked against the sheet — the path decides what is written, never the body. Carries `fd_present_<entryId>=1` so that "everything cleared" is not the same request as "not submitted" — see [§3](#every-dialog-says-which-asset-it-is-submitting) |
| POST | `/log-sheets/{id}/complete` | Complete and submit |
| POST | `/log-sheets/generate` | Generate one now from a template |
| POST | `/log-sheets/custom` | Create an ad-hoc sheet with hand-picked assets, or none; optional `categoryId` (V19), frozen onto it; optional `sourceAlarmId` (V70), refused unless the actor sees that alarm |
| GET | `/log-sheets/options/units` | Searchable unit picker (scoped) |
| GET | `/log-sheets/options/assets` | Searchable asset picker (scoped) |

### A custom round raised from an alarm (V70)

«صدور لاگ‌شیت برای این تجهیز» on an alarm's page links to `/log-sheets?fromAlarm={id}`. For a holder
of `POST:/log-sheets/custom` who sees the alarm, the list page renders the «ساخت لاگ‌شیت سفارشی»
dialog **open**, with:

- the unit `CustomLogSheetService.suggestUnitForAsset` chooses — the actor's only unit; else the
  alarm's unit if it is the actor's and holds the asset; else the first of the actor's units, by
  name, that holds it; else the alarm's unit or the actor's first — rendered as the unit select's
  chosen option, so `remote-select.js` keeps it;
- the alarm's asset as a chip, **only when that unit holds it** (the save's own scope query); when
  none does, a warning says so and nothing is preselected;
- a name «بازدید پس از آلارم #id — asset», editable;
- a hidden `sourceAlarmId`, and a note that the round will be listed on the alarm.

The supervisor may add equipment, change anything and save; the save is the ordinary
`createCustom`, plus `AlarmService.requireVisible(sourceAlarmId)` in the controller and
`log_sheets.source_alarm_id` written once. `fromAlarm` is a visit, not list state: it is in
`ListStateRedirectInterceptor.TRANSIENT_PARAMS`, so pager and filter links never carry it and the
dialog does not reopen. The detail page of such a round shows «ساخته‌شده از آلارم #id» in its header and
information grid (with the alarm's asset and parameter for a viewer who sees the alarm, the number
alone otherwise); a round without `source_alarm_id` shows nothing about alarms. The alarm's side is
[alarms.md](alarms.md) §5. Nothing reaches the tablet: the link is not part of the mobile bundle.

### Filtering the list (roadmap §26)

One record, `LogSheetListFilter`, read from the query string by `fromParameters` and shared by the
page and its Excel export: status, a free-text term (template, assignee, unit, **and the sheet's
number** — Persian or Arabic digits accepted), a half-open date range over a **named** column
(created / due / completed — an unknown column is refused, never defaulted), **unit, template,
category, origin, assignee**, and «فقط عقب‌افتاده» (open — pending, assigned or in progress — with a
due date already passed). **A filter narrows, never widens**: the unit is intersected with the
caller's visible units, the pickers only offer what the caller may see, and an id the caller may
not see answers an empty list rather than an error. The unit filter is that unit only, not its
children. A malformed id is refused with a message naming the parameter. The pager carries the
whole filter (`filterQuery`, AGENTS.md #105), and the «دسته» column was appended before «جزئیات»,
because the column picker remembers hidden columns by position.

**On a phone the filters start folded** (2026-12-22): up to 767.98 px the bar opens only when the operator
opens it, and the choice is remembered per page as before. A bar with an active filter still stays open.

**Status pills** (2026-12-13). The status select lives in the folded «فیلترها» panel, where it was
not found, so a row of pills above the table — «همه» and one per status, with the status's colour —
is always in view. Each is a plain link that sets `status` and keeps every other filter
(`ListFilterAdvice.queryWithout(request, "status")`: the query string without `page`, `size` and
`status`), so it lands on the first page of the same search. It is the same parameter the select
posts and the export reads; nothing new reaches `LogSheetListFilter`.

### Categories (V19, roadmap §28)

A template or a custom sheet may name a category; generation and custom creation **freeze** it onto
the round as `category_id` + `category_name` (`LogSheetCategoryService.freezeOnto`). Renaming or
retiring a category, or moving the template to another, never changes a round already raised. The
detail page shows «دسته»; the list filters by it; the Excel export has a `category` column; the
compliance report has a card per category ([reports.md](reports.md)); the integration API filters
by its code. A category named by anything cannot be deleted — it is deactivated
([schema.md](schema.md)).

### Choice fields: search, and an answer that is not listed (roadmap §31, phase 1)

Above **eight** options a `select` / `multiselect` gets a search box on the panel's fill page
(`choice-search.js`) and on the tablet (`ChoiceAutocomplete`); matching folds «ي/ی», «ك/ک», ZWNJ,
tatweel, diacritics, Persian/Arabic digits and case, and both sides run the **same** table of cases.
A field whose definition says `allowCustom` also takes a typed answer, which the server judges
([schema.md](schema.md) — `allowCustom`); a typed answer is shown with «· دستی» and is always `OK`.

### A field that draws from a reference list (roadmap §31, Phase 2)

`lookup` (one choice) and `lookupmulti` (many) draw from a list in «اطلاعات مرجع» — personnel,
contractors — named by code in the field's `validation.lookupList`. The answer is
`{code, label, state}` (or an array of them), stamped by the server on every write path; the full
rules are in [schema.md](schema.md) — `lookupList`. What each surface does:

| Surface | Choosing | A code the list does not know, or a retired item |
|---|---|---|
| **Panel** — the dialog and the round's questions | a search box over `GET /log-sheets/{id}/lookups/{listCode}?q=` — only a list this round draws from, only active items, twenty at a time, display columns beside each; chips post the codes | not offered by the search; a code that reaches the server anyway is stored and flagged like the tablet's |
| **Tablet, list on the device** | searches its own copy (Persian-folded), active items only | — |
| **Tablet, list absent, still syncing or its lease ended** | **code-only**: the field says so and takes a typed code | stored and flagged `UNKNOWN` / `INACTIVE` at sync — **never refused**; shown with «خارج از فهرست» / «غیرفعال» on every surface |
| **Field with «use this code» on** (`lookupAcceptsUnlistedCode`), search finds nothing | one explicit row, «استفاده از کد «…»», on the panel and the tablet | stored as typed and resolved like code-only entry — `ACTIVE` if the item exists by then, else `UNKNOWN` |
| **Any** — a malformed value | — | refused (`VALIDATION_ERROR` at sync, a worded 422 on the panel) |

**How a list reaches the tablet.** A round's bundle carries `context.requiredLookups` — each list's
code, name and revision, read from the round's **frozen** definitions; never the items. After each
inbox pull the device fetches, page by page over the half-open `(updated_at, id)` cursor, exactly
the lists its assigned rounds declared; drops every other list; renews a list at half its lease;
and drops one the server refuses. The lease, the download log and who may fetch what are in
[security.md](security.md) — «Where a list goes when a form uses it».

**An item added since the tablet's last pull.** The inbox — and the list sync behind it — is not
pulled on the 30-second push tick, so a list can lag. Every lookup field on the tablet has a
«به‌روزرسانی فهرست» button that fetches that one list now (online; one page per change, each a row in
the download log); a field whose definition allows it also offers «use this code».

**A recorded answer never changes after the fact.** An unchanged answer keeps its stamp byte for
byte (no revision), and renaming or retiring the item afterwards does not rewrite it: the record
shows the label it was given. Deleting a list from a device loses nothing for the same reason.

### A signature field (roadmap §32)

A `signature` question — on a class (per asset) or on the round — is drawn on a pad (640×320) and
stored as an image plus a server-stamped value ([schema.md](schema.md)). What it covers is chosen
on the field: **the same form** (default), **the round** (round-level questions only: the round's
answers and every asset's readings), or **nothing** (who and when only). When a covered answer
changes after signing, the panel and the tablet both say so — «امضا پیش از تغییر پاسخ‌ها (یا مقادیر
دارایی‌ها) گرفته شده است» — and the operator can sign again; nothing is refused because of it.
The tablet judges a drawing it has not yet delivered against its own fingerprint of the answers,
and a delivered one by the server's verdict; the two are never compared with each other.

### Lifecycle actions

| Method | Path | Effect |
|---|---|---|
| POST | `/log-sheets/{id}/claim` | `PENDING` → `ASSIGNED` (self) |
| POST | `/log-sheets/{id}/release` | `ASSIGNED` → `PENDING` (back to the pool) |
| POST | `/log-sheets/{id}/assign` | Supervisor assigns to an operator |
| POST | `/log-sheets/{id}/reassign` | Move to a different operator |
| POST | `/log-sheets/{id}/takeover` | Supervisor takes it themselves |
| POST | `/log-sheets/{id}/extend` | New deadline; reopens `EXPIRED` / `CANCELLED` |
| POST | `/log-sheets/{id}/cancel` | → `CANCELLED`, with a **required** reason in `comment` |
| POST | `/log-sheets/{id}/void` | `SUBMITTED` → `VOIDED`, with a comment |
| POST | `/log-sheets/{id}/unvoid` | `VOIDED` → `SUBMITTED` |
| POST | `/log-sheets/{id}/approve` | `SUBMITTED` → `APPROVED`; the supervisor's sign-off |
| POST | `/log-sheets/{id}/unapprove` | `APPROVED` → `SUBMITTED`; withdraws it |
| POST | `/log-sheets/{id}/reopen` | Reopen a submitted sheet with a new deadline |
| POST | `/log-sheets/{id}/admin-reopen` | Admin override reopen |

### Attachments and void submissions

| Method | Path | Purpose |
|---|---|---|
| POST | `/log-sheets/{id}/attachments` | Upload from the web fill form. Also writes the id onto the reading — see below |
| GET | `/log-sheets/{id}/attachments/{attachmentId}` | Stream a file — `Range` answered with `206` (issue B-15) |
| POST | `/log-sheets/{id}/attachments/{attachmentId}/delete` | Delete, and stop the reading naming it. The attachment must be **on the sheet in the path** — the two ids otherwise answer different questions ([security.md](security.md#seeing-a-log-sheet-and-changing-it-are-two-different-permissions)) |
| GET | `/log-sheets/{id}/void-submissions/{voidId}` | Inspect a kept submission beside the round as it stands |
| POST | `/log-sheets/{id}/void-submissions/{voidId}/accept` | V79: make it the main submission ([§6](#accept-submission)); reason required |
| GET | `/log-sheets/{id}/entries/{entryId}/readings` | V87: every reading of one asset ([§6](#reading-decisions)) |
| POST | `/log-sheets/{id}/entries/{entryId}/readings/take`, `…/restore`, `…/reject`, `…/correct` | V88: decide which one stands, each with its own permission; reason required |
| POST | `/log-sheets/{id}/not-done` | V79: «نتوانستم انجام دهم» from the panel, by the round's assignee; the authority of `/complete` |
| GET / POST | `/log-sheet-excuses`, `…/{id}/decide`, `…/{id}/withdraw` | V79: the excuses of the reader's units ([§6](#excuses)); record, approve, reject, take back |
| GET / POST | `/log-sheet-excuse-events`, `…/{id}/end`, `…/{id}/cancel` | V79: events that stopped whole units |

## Mobile API — `/api/log-sheets`

[`LogSheetController`](../src/main/java/com/hnp/backendofflinefirst/controller/LogSheetController.java)

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/log-sheets/inbox` | The operator's sheets: assigned + claimable pool |
| GET | `/api/log-sheets/{id}/bundle` | Everything needed to fill the sheet offline |
| GET | `/api/log-sheets/{id}/entries` | Entries alone |
| GET | `/api/log-sheets/{id}/assets/{assetId}/history` | Older accepted rounds of one asset of this round, for the asset card's «سوابق بیشتر» — online only, keyset-paged, refused unless the round names the asset (§3, *The asset card beside each asset*) |
| GET | `/api/log-sheets/{id}/fields/{key}/assets` | Search for an asset question of this round. Reuses the bundle authority. A blank query returns nothing. Refused unless the round is visible and that question is type `asset` |
| GET, POST | `/api/log-sheets/{id}/actions`, `/{actionId}`; `/api/log-sheets/{id}/assets/{assetId}/actions`, `/{actionId}` | V89: the buttons and requests of a finished round, or of one asset of it, and one press (`{requestId, answers}`). Online only, `no-store`; repeating a `requestId` answers with the request already made |
| POST | `/api/log-sheets/{id}/claim` | Claim from the pool |
| POST | `/api/log-sheets/{id}/release` | Return to the pool |
| POST | `/api/log-sheets/{id}/assign` | Assign (supervisor) |
| POST | `/api/log-sheets/{id}/reassign` | Reassign (supervisor) |
| **POST** | **`/api/log-sheets/batch`** | **The sync endpoint** — completed rounds, one call per pass |
| POST | `/api/log-sheets/excuses` | V79: «نتوانستم انجام دهم», a batch of `{logSheetId, reasonCode, comment, deviceAt, clientActionId}` ([§6](#excuses)) |
| **POST** | **`/api/log-sheets/progress`** | **Partial values from a round still being walked** — never completes anything (§3.5) |

Supporting endpoints:

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/sync/backlog` | V25: the tablet's count of rounds whose readings the server has received in no form, and the oldest — written to the caller's own `api_sessions` row, shown on «نشست‌های اپ موبایل». `204`; `400` for a count outside 0–100000 |
| POST | `/api/sync/purges` | V77: undelivered work the tablet removed under [the age ceiling](#data-age-ceiling) — at most 100 `items` (`clientId`, `kind`, `logSheetId`, `formSubmissionId`, `title`, `fileCount`, `ownerUserId`, `lastActivityAt`, `purgedAt`) and `appVersion`. `204`; an item already stored is skipped, also when the same report arrives twice at once; one invalid item refuses the whole report. One user may add 2,000 rows in 24 hours: past that `429` with the code `DATA_PURGE_LIMITED`, and the tablet keeps its rows and tries again ten minutes later (issue R-54). Rows are deleted with the audit log ([jobs.md](jobs.md)) |
| GET | `/api/bootstrap` | Master data + settings for the device — unit context, `attachmentLimits`, `mobilePolicy`, since V24 `deviceRetention` (see *How long a round stays on the tablet*), and since V28 `offlineSession` (`{limitEnabled, limitHours}`, and since V55 `endAtTokenExpiry` and `tokenGraceMinutes` — [security.md §8](security.md), «A session that cannot reach the server»). Since V83 also `tabletVisibility` (`{assetHistory, documents}`): what **this user's** tablet shows, the site's switch and their role already combined ([security.md](security.md#tablet-visibility)). `serverTime` sets the tablet's clock correction |
| GET | `/api/asset-entries/nfc/{nfcTagId}` | Resolve a scanned tag |
| POST | `/api/asset-entries/{id}/nfc-serial` | Record a chip's hardware serial |
| POST | `/api/attachments` | Upload media (multipart). Requires the sheet be **writable** — the assignee, or `CAP:LOGSHEET_COMPLETE_WEB_ANY` — not merely visible |
| GET | `/api/attachments/{id}` | Download — streamed from disk; `Range` answered with `206`, none gets `200` and the whole file (issue B-15) |
| DELETE | `/api/attachments/{id}` | Delete — writable sheet only, and never on an `APPROVED` round |
| POST | `/api/nfc-fault-reports/batch` | Sync fault reports |
| GET | `/api/lookups/{code}/items` | One page of a reference list a lookup field draws from — only for an open round assigned to the caller; offline columns only; logged. See *A field that draws from a reference list* below |
| POST | `/api/auth/otp`, `/api/auth/otp/resend` | The one-time code of a person who has one, after `202 OTP_REQUIRED` (V82, [sign-in-code.md](sign-in-code.md)) |
| POST | `/api/auth/captcha` | The picture a sign-in needs, or `{"required": false}` (V86, [sign-in-code.md](sign-in-code.md#captcha)) |
| POST | `/api/auth/login` | Obtain a JWT. Since V28 the answer carries `serverTime`, so the tablet measures its clock from the first moment of a session |
| GET | `/api/health` | Liveness |

<a id="held-bundles"></a>
**A round the tablet already holds is not sent again (issue R-68).** The tablet names the rounds it received: `X-Held-Bundles: <round id>:<version>,…`, at most 200
read. Each assigned round then carries `version`; one that is held at exactly that version comes back as `{unchangedId, version}` and nothing else. The version is a
SHA-256 of the round's whole JSON, without the moment the asset card was read, so documents, alarms, history, reference lists and what this user may see all change
it. A header that cannot be read means the round is sent in full, and an app that does not send the header gets the answer it always got. An unchanged round is still
in the list, so it still counts as assigned.

**A round the app is too old for (issue R-81).** The inbox applies the same rule as the claim: entry schema and client features. Such a round arrives as its identity with
`upgradeRequired: true`, without fields or readings. It stays assigned, and the tablet asks for an update of the app.

<a id="database-life"></a>
**Which database this is (V91, issue S-61).** The inbox and every single bundle carry `databaseLife`, a hash that changes when a backup is restored. The tablet then sends
again what it delivered and still has, each completion marked `redelivery`. A redelivery under a key the server already has is `DUPLICATE`, whatever its content; late work
equal to what the round holds is acknowledged and not kept a second time.

<a id="round-key"></a>
**Which round this is (V92, the durable half of issue S-61).** An id can be given out twice when a backup is restored. `log_sheets.round_key` cannot: a random UUID
made with the round. Every bundle and header carries it as `roundKey`, and the tablet sends it back with progress, a completion, an excuse, a tag fault and a file.
Work that names another key than the round's (`LogSheet.isRound`) is refused as belonging to another round, before anything of it is stored. Work without a key, from an
older app or for a round taken before V92, is judged as before. The tablet keeps its copy of the earlier round, and the operator sees it as a round the server does not
have (`storage/otherRound.ts`).

**Capture quality (V85).** Bootstrap carries `captureQuality` (`{photo, video, audio}`, each `LOW`, `STANDARD` or `HIGH`), chosen in «تنظیمات». It applies to new
captures only; without it the tablet keeps what it has ([roadmap.md §87](roadmap.md#media-quality)).

**A batch above the limit.** The four batch endpoints (rounds, progress, excuses, fault reports) answer 400 with the code `BATCH_TOO_LARGE` before any item is
looked at. The tablet sends the same items in smaller requests, with their original action ids.

### The attachment endpoints

**An approved round's evidence cannot be removed.** `DELETE /api/attachments/{id}` answers `409`
once the sheet reaches `APPROVED`, with «این لاگ‌شیت تأیید شده است و پیوست‌های آن قابل حذف نیستند».
Readings were already protected — `requireOpenSheetForWeb` refuses every terminal status — while
attachments were checked only for *visibility*, so on one approved sheet the panel refused a
reading and accepted the removal of a photograph in the same breath. Only `APPROVED`, and only
deletion: `SUBMITTED` stays open because a delivered round is still under review and correcting it
before sign-off is what `reopen` exists for, and uploads stay open on every status because a
tablet offline at approval time still holds photographs from the round itself. The way out is
`unapprove`, which is recorded.

The tablet handles that `409` as "not this one, not yet": `drainPendingDeletes` keeps the row
queued and moves on to the next, so one frozen sheet cannot stall every other deletion behind it.

`POST /api/attachments` is keyed by a **client-minted id**, so re-sending a file after a
timeout returns the existing row instead of storing a second copy.

Each `(log sheet, asset, field, kind)` has a ceiling —
`attachments.max_images_per_field` / `max_audios_per_field` / `max_videos_per_field`, counted
over the **server's own** rows. Exceeding it answers **409 Conflict**, not 400:

> A full field is a statement about *state*, not about the file. The device parks a 4xx as a
> permanent refusal so it stops wasting a link on bytes the server will never accept — correct
> for a rejected type or an oversized file, and wrong here, because the very next deletion makes
> the same upload legal. Returning 400 parked the operator's replacement photo for good.

`DELETE /api/attachments/{id}` is therefore what frees a slot, and the device treats a 404 as
success — the end state is what matters. Deleting before the sheet is submitted removes the
server's copy; after submission the device keeps its own row only, because a delivered
attachment is evidence. See the PWA's `docs/sync.md` for the device half.

### The progress endpoint

`POST /api/log-sheets/progress` is its own endpoint rather than a mode of `/batch`, and its own
permission rather than a reuse. The two answer different questions — one delivers finished work,
the other publishes unfinished work — and their outcome vocabularies differ because the device has
to act on them differently. A refused progress push must never touch a row's local `status` or
`syncStatus`; those belong to the submit path, and sharing one response type is how a "the server
said no" branch ends up marking real, undelivered work as failed.

Outcomes: `SAVED`, `NO_CHANGE` (nothing to report), `SUPERSEDED`, `CANCELLED`, `EXPIRED`,
`VALIDATION_ERROR`, `RETRY_LATER`, `ERROR`. `RETRY_LATER` is a passing storage fault (a deadlock, a
lost connection): nothing was judged and the device sends the same push again. Before 2026-12-27 it was
`ERROR`, and an expired round, pushed once per edit, was never heard of again (R-65). Note the absence of `DUPLICATE` — see §3.5. Same per-item,
`app.sync.batch-max-items` cap as the batch endpoint. Since V25 an `EXPIRED` answer may carry
**`kept: true`** — the readings were kept as the round's late-progress row (additive; null
otherwise).

### The batch endpoint

`POST /api/log-sheets/batch` runs **synchronously, one transaction per item**, capped by
`app.sync.batch-max-items` (default 500). Synchronous on purpose: the device needs to know in
the response which items were accepted so it can clear its queue. Every item carries a
`client_action_id`, so a retry after a timeout is safe.

Outcomes: `SUBMITTED`, `DUPLICATE`, `SUPERSEDED`, `CANCELLED`, `EXPIRED`, `VALIDATION_ERROR`,
`ERROR`. Since V25 a result also carries **`kept: true`** whenever the item was refused and
stored as a void submission (`SUPERSEDED`, `CANCELLED`, `EXPIRED`), and since V26 **`kept: false`**
when such a refusal was *not* stored because the caller already has five different ones on the
sheet (§6, «What one person can leave on a sheet is bounded») — null otherwise. A replay is
answered with what its key was recorded as (§6, «A replay is answered with what it was»).

**The tablet sends its queue in requests of at most 20 rounds and ~8 MB** (PWA issue P-04), so the
500-item ceiling is not something a backlog can reach, and one oversized round cannot hold back the
others. A whole request refused with `413` is split in two and re-sent; a round still too large on
its own is marked failed on the device with a message saying so. Any other refusal of a whole
request leaves its rounds queued and is shown on the tablet after three passes in a row.

---

## Third-party integration API — `/integration/v1/log-sheets` (and, since V68, `/integration/v1/form-submissions`)

A **read-only** surface for external systems (with one write since V71, below, that touches no
round), authenticated by an `X-API-Key` header on its own
filter chain. No user, no session, no JWT, no role — see
[security.md §7](security.md#7-the-fourth-authentication-surface--integration-api-keys) for the
whole story.

> **[integration-api.md](integration-api.md) is the guide written for the consumer** — the
> complete contract, every field, the enumerations, the error codes, worked recipes and a go-live
> checklist, self-contained and in English, to be handed to whoever writes the client. This
> section is the same API described from the inside, with the lifecycle around it.

A reference-list answer (`lookup` / `lookupmulti`, roadmap §31) is published as stored —
`{code, label, state}`, an array for many — so a consumer groups by `code` and reads `state`
`INACTIVE` / `UNKNOWN` as accepted-and-flagged ([integration-api.md](integration-api.md) §8).

| Method | Path | Returns |
|---|---|---|
| `GET` | `/integration/v1/log-sheets?from=&to=&window=&statuses=&unitId=&templateId=&assets=&classId=&assetId=&scanMode=&origin=&severity=&page=&size=` | one page of finished sheets |
| `GET` | `/integration/v1/log-sheets/{id}` | one finished sheet in full |

**Only finished sheets ever leave through here.** `SUBMITTED`, `APPROVED`, `VOIDED`, `EXPIRED`,
`CANCELLED`
— and that list is a literal inside `LogSheetRepository.findExposableToIntegration`, not merely
validated by the caller, so a `PENDING` / `ASSIGNED` / `IN_PROGRESS` sheet cannot be returned by
any route into that method. Asking for one is a **400**, not an empty page: silently dropping it
would let a caller conclude that no round is ever in progress.

**Which timestamp the date range matches on depends on the status**, because "when did this
finish" is a different column per state and each is written exactly once:

| Status | Windowed on |
|---|---|
| `SUBMITTED`, `VOIDED` | `completed_at` — the device-authoritative completion time |
| `EXPIRED` | `expired_at` |
| `CANCELLED` | `cancelled_at` |

Every row echoes the one that matched as `finalizedAt`, so a consumer never has to reimplement
the rule. Backed by `idx_log_sheets_status_finalized_at` ([schema.md](schema.md#log_sheets)).

**Two more windows (V91, issue R-80).** `window=APPROVED` is on `approved_at`; `window=UPDATED` is on `changed_at`, and its default is all five statuses. Each has its own
query with the same literal list and the same filters (`LogSheetRepository.INTEGRATION_SHAPE`). `UPDATED` is the one place a round in flight leaves through this API: a round
that was finished and is open again, as `REOPENED`, only if the key may read the status it was reopened from (`reopened_from`), and with nothing of what it holds now, not
even who has it. The detail endpoint still answers 404 for it.

**Paging by place, not by number (V92, issue R-86).** Each page names its last row in `next` (`IntegrationCursor`: the instant of the window, the id and the window
itself, as opaque text); `after` continues behind it. `page` still works, but an offset moves when a row leaves the window while a client reads, and the row behind it is
then never delivered. Both feeds have it. In this mode the totals count what is left. A text that is malformed or of another window is a 400.

**`attachmentCount` is what the detail shows (V92, issue R-90).** The list counts the files the round's answers name, as the detail does, not every file the round owns.

**The range is half-open, `[from, to)`.** A closed range forces every caller to answer "does
`to=2026-08-31` include the 31st?", and the two reasonable answers differ by a day; worse,
consecutive polls then either double-count the boundary instant or lose it. Half-open makes
`from=2026-08-01&to=2026-09-01` exactly August, and makes yesterday's `to` usable verbatim as
today's `from` with no overlap and no gap — which is what a polling integration actually does.

**Defaults:** `statuses` omitted means **completed rounds — `SUBMITTED` *and* `APPROVED`**
(`LogSheetStatus.COMPLETED_STATUSES`). "Completed log sheets" is what the integration exists to
publish, and a default that quietly included voided rounds would have an external system importing
readings this plant has explicitly invalidated.

`APPROVED` belonging in that default is not a detail. Approval is a review step laid on top of
completion, so a round a supervisor has accepted is *more* trustworthy than one nobody has looked
at — not a different kind of outcome. Had it been left out, every consumer on the default would
have silently stopped receiving rounds the day approval was switched on, with no error anywhere
and nothing to distinguish it from a quiet plant. A consumer that wants only unreviewed rounds, or
only approved ones, names the status. Every other filter omitted means **no restriction**: the
whole plant. `size` defaults to 50 and is
clamped to 200, with the effective value echoed in the response so a caller can see it happened.
Both numbers are configuration — `app.integration.default-page-size` and
`app.integration.max-page-size` — read once at startup. The configured maximum is itself capped at
1,000 and clamped with a WARN if set higher, so a mistyped properties value cannot remove the
bound.

### Which rounds leave, not only when

A consumer almost never wants every finished round in the window. A log sheet is one of two quite
different things — a walk round forty pumps, or a questions-only round with no equipment in it
(`AssetSelectionMode.NONE`, [roadmap §22](roadmap.md)) — and an ERP importing gauge readings has
no use for a shift handover, while a form-processing system has no use for 47 pumps.

| Parameter | Takes | Matches |
|---|---|---|
| `unitId` | ids | responsible operational unit |
| `templateId` | ids | the template the round was raised from |
| `assets` | `WITH` / `WITHOUT` / `ANY` | whether the round carries equipment at all |
| `classId` | ids | a round that covered ≥1 asset of that class, by the class **frozen on the entry** |
| `assetId` | ids | a round that covered that asset — one machine's whole history |
| `scanMode` | `NFC` `QR` `NFC_OR_QR` `NONE` | the mode frozen onto the sheet by V11 |
| `origin` | `SCHEDULED` / `MANUAL` | how the round came to exist |
| `severity` | `OK` `WARNING` `DANGER` | a round where ≥1 asset recorded that severity |

**Every list parameter takes one value or several, comma-separated**, so `unitId=3` means exactly
what it always meant. Values within one parameter are OR; the parameters combine with AND. At
most `MAX_FILTER_VALUES` (100) values each — refused rather than truncated, because a silently
shortened list answers 200 with a subset. Case-insensitive; an unknown value is refused with a
message naming the parameter.

**`assets` is judged on the round's own entry rows, not on the template's mode.** The mode lives
on `log_sheet_templates`, a custom sheet has no template at all, and what happened is the sheet's
rows — so it is `EXISTS (SELECT 1 FROM log_sheet_entries …)`. `classId`, `assetId` and `severity`
are `EXISTS` for the same reason. **Not a join**: joining the entries would multiply one sheet by
its 47 assets and break the page size, the count and the ordering at once, and `DISTINCT` would
only hide the first of those. Each is skipped entirely when its parameter is null, so the
unfiltered call plans exactly as it did before these existed
([performance.md](performance.md#the-integration-api)).

**One asset row exists per asset in scope whether or not the operator reached it**, so
`assets=WITH` means "this round was about equipment" and `severity` is the filter that means
something was actually read: `max_severity IS NULL` is the has-no-reading state (the predicate
three partial indexes are built on), so `severity=OK` is "read, and within range" rather than "no
restriction". A questions-only round can never match `severity`, and `assets=WITHOUT` combined
with `classId`, `assetId` or `severity` is **refused as contradictory** — a permanently empty feed
reads exactly like a plant with nothing to report.

**A well-formed id that matches no row is an empty page, not an error.** Refusing unknown ids
would turn every filter into a probe for which units, templates, classes and assets this plant
has. Zero and negatives *are* refused: they are a client bug, and the empty page they would
produce looks like a quiet plant.

### Categories, and what one key may read (V19, V20)

`category` filters by the category **frozen onto the round** (`log_sheets.category_id`), given as
codes; the summary carries `category: {code, name}` from the same frozen pair. A key may be limited
(`IntegrationKeyScope`, read per request by `ApiKeyScopeService`) to categories and/or statuses;
the scope only ever **narrows** what the caller asked — `effectiveStatuses` / `effectiveCategoryIds`
in `IntegrationLogSheetService.search`, `permits` on the detail. A named status outside the scope is
`403 forbidden` (the statuses are a public list); a category outside it matches nothing, and an
empty narrowing is answered with an empty page **without a query**, never passed on as «no
filter». A round outside the scope is a 404 on the detail, indistinguishable from a missing one.
The guide is [integration-api.md](integration-api.md) §3 and §6.

### What the row says about the round's shape

Three fields on the summary exist for consumers rather than for us:

- **`scanMode`** — the frozen V11 mode. Published because it is the only thing that makes
  `entrySource` interpretable: a `QR` round cannot produce `PWA_NFC`, and `PWA_MANUAL` on a round
  that was meant to be scanned is a different fact from the same value on a round where nothing
  ever was. Every sheet raised before V11 answers `NFC`, which is what it was.
- **`approvedAt` / `approvedBy`** — when a supervisor accepted the round, and who. **Approval does
  not move `completed_at`**, so a forward-only poller has already passed the round by the time it
  is reviewed; this is the field that lets a consumer re-reading a trailing window tell a newly
  approved round from one it already knew about. The same is true of a **void**: a voided round
  keeps its `completed_at` and gains no published timestamp, so the status itself is the
  retraction. Both are written up for the consumer in
  [integration-api.md §12](integration-api.md#12-four-things-that-will-catch-you-out).
- **`assetCount: 0`** — a questions-only round, whose entire content is the detail's `sheetForm`.

**An expiry-finalised draft is genuinely `SUBMITTED`** (see [jobs.md](jobs.md#log-sheet-expiry))
and is returned as such. It is not flagged separately: it was completed, its readings are real,
and its `completed_at` is its deadline — which is exactly what the row says.

The detail response carries the sheet, the parameter schema frozen at generation, every asset,
and the values recorded against each — with `maxSeverity` and `breachedFields` per asset, which
is the part an external maintenance system will actually act on. Attachments are announced with
id, kind, mime type, size, duration, `sha256` and a `contentPath`; since V69 the bytes are served at
that path to a key allowed files, through the round and only while its answers name the file
([integration-api.md](integration-api.md) §9, [security.md](security.md) §7).

> **`OK` can mean «the threshold did not apply», not only «inside the band».** A parameter with a
> state condition is `OK` in a state the condition excludes — suppressed by design — so an
> integrator recomputing severity from the published values and their own copy of a band will
> disagree with this response on exactly those readings. The published verdict is the authority;
> it is `integration-api.md` §12.4, and both files change together.

**The round's own questions are published as `sheetForm`** (V10) — its own component carrying the
questions, the answers in schema order, and who answered them when and from where. Its own
component rather than keys spliced into `fields` and every asset, for two reasons that are both
about the consumer: a round-level answer repeated against forty assets is forty copies of one
fact, and de-duplicating that would require knowing which keys are round-level — which is exactly
the knowledge this shape hands over; and the attribution differs, because whoever answered the
round's questions is not necessarily whoever read a given gauge. `classId` is always null there,
since a round-level question belongs to no asset class.

`sheetForm` is **absent when the round asked nothing**, which is almost every round, so a
consumer written before this existed reads exactly what it read before. The schema comes from the
same resolver every other surface uses — the frozen copy when the sheet has one, the live owner
when it never froze one — so a custom round that expired before anyone answered it publishes its
questions with empty answers, which is the truthful account of it. An unanswered question carries
`value: null` rather than being omitted, for the same reason a blank reading does.

Timestamps are ISO-8601 UTC on this surface only; everywhere else in this system they are epoch
millis, and the conversion happens at the boundary so an integrator never has to know that.

### Form filings on the same surface (V68, roadmap §52 / §68)

| Method | Path | Returns |
|---|---|---|
| `GET` | `/integration/v1/form-submissions?from=&to=&window=&statuses=&formId=&formCode=&unitId=&assetId=&page=&size=` | one page of finished filings |
| `GET` | `/integration/v1/form-submissions/{id}` | one finished filing in full |

`IntegrationFormSubmissionController` → `IntegrationFormSubmissionService`, the same chain, key,
error advice, zone and page limits as the log-sheet half. What is different, from the inside:

- **The grant is its own dimension.** `ApiKeyScopeService.formScopeOf` reads `api_keys.form_scope`
  (`NONE` / `ALL` / `SELECTED`) and `api_key_forms` per request into an `IntegrationFormScope`. `NONE`
  is answered **403** before anything is read (`requireFormAccess`); a form outside a `SELECTED` list
  matches nothing and is 404 by id. The log-sheet categories and statuses do not apply.
- **Only `SUBMITTED`, `APPROVED`, `VOIDED`.** The status condition is in every query the service
  writes and in the detail's filter, so a draft — a reopened filing included — cannot leave.
  `statuses=DRAFT` is a 400 (`IntegrationFormQuery`).
- **The window is on a named column**, `submitted_at` (default) or `updated_at` (`window=UPDATED`),
  taken from a closed enum — the only non-parameter in the SQL. A void, an (un)approval and a
  resubmission all move `updated_at`, so `window=UPDATED` is the incremental pull; a draft save moves
  it too, but a draft is excluded by the status condition. No `published_at` column was needed.
- **The list is two statements on an index** (the ids in order, the count), then one statement per
  kind for the page (filings, forms, units, people, attachment counts). `assetId` is a
  `jsonb_path_exists(form_data, 'lax $.** ? (@.assetId == $ids[*])')` over the filings already in
  the window — not indexed; [performance.md](performance.md) has its cost.
- **Four additive summary fields since V74**: `approvalPolicy` (`FormApprovalPolicy.ofSubmission`,
  so a filing older than the column says `OPTIONAL`), `verificationNumber`, `validFrom` and
  `validUntil`. A `SUBMITTED` filing of a `REQUIRED` form is **published, not hidden**: hiding it
  until approval would let a `window=SUBMITTED` pull pass it for ever (the §12 trap), so the API
  says what it is and the caller waits for `APPROVED`.
- **The detail** publishes the frozen `field_definitions_snapshot` (with a `lines` field's
  columns), one value per field in that order through the log-sheet `Value` record, a `lines` value
  as its stored rows with every attachment its cells name, a signature judged by
  `SignatureVerificationService` (a form has no round, so a round-scoped one is `UNVERIFIED`), the
  action log oldest first, and the revision count.

The consumer's guide is [integration-api.md](integration-api.md) §17, including the trap that a
reopened filing answers 404 until it is submitted again.

### Buttons to other systems on a round (V89)

A button may stand on a whole round or on one asset of it, in the panel, on the tablet, or both. It appears once the round is submitted — or only once it is approved —
and never on a voided or reopened one. It can be limited to categories (the category **frozen onto the round**), templates, units, classes, the severity of the reading
and conditions on the answers, and to roles. On the round's page the round's own card stands beside its facts; an asset with a request or a button shows it on its row and
opens the card in a dialog, asked from the server only then, so a round of fifty assets loads no slower. Every step is a line of the round's history
(`EXTERNAL_REQUEST`), naming the asset. A correction after a request marks it «پیش از آخرین تغییر». Endpoints: `POST /log-sheets/{id}/actions/{actionId}`,
`GET /log-sheets/{id}/entries/{entryId}/actions`, `POST …/actions/{actionId}`, `POST …/requests/{requestId}/resend`. The rest is
[outbound-requests.md](outbound-requests.md).

### The one write: a request's later status (V71)

`POST /integration/v1/need-requests/{id}/status` is not about log sheets: it lets a system that
received a request from a button of any record («ارتباط با سامانه‌های دیگر», [outbound-requests.md](outbound-requests.md))
report later that it accepted, refused or finished it. It shares this surface — the key, the
filter chain, the usage log, the error shape — and needs its own switch on the key,
`api_keys.need_status_write`, off by default and never implied by a read scope. It changes the
request and writes a line on the record's history; it never changes the record. The contract is [integration-api.md](integration-api.md) §18.

## Printing a round (V78)

A round prints with the formats of its template, and a round without a template (a custom one, or one raised from an alarm) with
the shared formats set in «تنظیمات». With none there is no button. Addresses: `GET /log-sheets/{id}/print/{formatId}`
(page) and `…/word`, under `GET:/log-sheets/{id}` and the round's own scope. Everything else is in [printing.md](printing.md).

# 8. Access control

Scope is the **reporting** scope — responsibility through a log sheet — not location ownership.
A supervisor sees the rounds their unit is accountable for, including sheets carrying assets
from outside their own locations (a template with `restrict_scope_to_unit = false`).

See [hierarchy.md](hierarchy.md#5-access-scope--the-part-that-must-be-right).

Every endpoint is gated by a permission whose code **is the route** —
`POST:/log-sheets/{id}/void`, braces included. Adding an endpoint means adding a permission row
in a migration, or nobody but a superuser can reach it.

---

# 9. Adding a new lifecycle action: a checklist

0. **Lock the round first** (`logSheetRepository.lockById`, through `requireLocked`) and read the state
   you judge after the lock. `extend`, `cancel`, `void`, `unvoid`, `approve`, `unapprove` and `reopen`
   did not until 2026-12-24: a supervisor's action that crossed a tablet's completion wrote its older
   copy of the row over it, and the completion disappeared (AGENTS.md #346).

1. Add the value to `LogSheetActionType`.
2. Implement the transition in `LogSheetAssignmentService` / `LogSheetService`, with an explicit
   guard on the states it is legal from.
3. Write the `log_sheet_action_log` row — with a comment if it is a supervisor override.
4. Add the permission row in a **new** migration (`V{n}`).
5. Add the web endpoint and the button, gated by `sec:authorize` on that exact permission code.
6. If the mobile app can perform it, add it to the batch endpoint and give it a
   `client_action_id`.
7. Test with a **scoped** user, not only an admin — and, if the action is something the sheet's
   own assignee performs, with an assignee who is no longer in the sheet's unit. That case has
   its own rule (§3, *An operator removed from their unit while offline*) and is the one nobody
   thinks to try.
8. Update this file and [schema.md](schema.md) in the same commit.

## Related

- **[schema.md](schema.md)** — the tables
- **[hierarchy.md](hierarchy.md)** — how scope decides what lands on a round
- **[jobs.md](jobs.md)** — generation and expiry
- **[reports.md](reports.md)** — what is measured from all this
- **[security.md](security.md)** — who may perform each transition, and the service-layer rules behind the endpoint permissions

### Offline completion receipts

V44 binds a mobile receipt to its actor, round, action and submitted evidence. An exact accepted retry returns `DUPLICATE`. Distinct readings for a completed round follow the scoped conflict path, even for the completing user. The response indicates whether the server kept the alternative. An ambiguous pre-V44 receipt also follows the conflict path. That includes the same key, actor and round replayed after the upgrade. A `COMPLETE` recorded before V44 has no fingerprint, so a lost-reply retry cannot be told apart from different readings an older build sent under the same key. The retry is answered `SUPERSEDED` with `kept: true`, a review copy is stored, and the accepted answer is unchanged. Answering `DUPLICATE` instead would let the tablet clear readings the server never stored. This was reviewed as issue R-29 and kept. Regression: `LogSheetConcurrentSubmitFormDataRaceIntegrationTest.replayOfACompletionRecordedBeforeFingerprintsIsKeptForReview`.

Bundles advertise `evidenceOnlySupported`. When the same operator edited a draft offline and the panel completed the round, the tablet can send the local readings with `evidenceOnly: true`. The server can retain these for review even if the round reopened during delivery. They cannot complete the reopened round. Install the backend before enabling the updated tablet app.

### Delivery after a database interruption or device handover

A tablet opts into per-item retry with `?itemRetry=true`. Older clients receive HTTP 503 when a batch contains a transient item. For an opted-in tablet, a transient database failure in one batch item returns `RETRY_LATER`. The tablet retains the completion and action ID, retries after 30 seconds, and doubles the delay up to 15 minutes. This applies to live and archived completions. The original operator can send an archived completion past its deadline. The server applies the usual completion-time and void-retention rules and the archive records the definitive answer.

### Delayed media and previous values

A displaced upload remains readable with the owning sheet's existing access rules while its reference is in transit. The web fill page excludes displaced uploads from automatic adoption. A later reference can still name the original ID. See [attachment sweep](jobs.md) for grace, capacity and cleanup. Previous-value display uses the latest 30 eligible answered entries per asset, excluding the open round. Rate alarms use all eligible earlier history for the specific parameter, including backdated observations.
