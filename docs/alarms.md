# Alarms — a reading that needs a person

> **Built in `V17`.** This file is the reference: what an alarm is, exactly when one is raised,
> kept, cleared and closed, who sees it, and the webhook contract a receiver is written against.
> The tables are in [schema.md](schema.md), the permissions in [security.md](security.md), the
> background passes in [jobs.md](jobs.md). The plan this was built from, and the standards it
> follows, are roadmap §11 and ISA-18.2 / IEC 62682.

---

## 1. What an alarm is, and what it is not

Every reading is already judged when it is written: `EntrySeverityEvaluator` stores
`max_severity` and `breached_fields` on the entry, and the exception report lists every breach.
**That is the event journal, and it stays exactly as it was.** Nobody is asked to do anything
about a row in it.

An **alarm** is different in three ways, all taken from ISA-18.2 / IEC 62682:

1. **It is rationalised.** Only a parameter with an **alarm rule** can raise one, and the rule
   says what the supervisor is expected to do. A parameter with no rule never raises an alarm
   however far out of range it reads. With 47 assets and 22 parameters to a round
   ([roadmap §20](roadmap.md)), an alarm for every warning would fill a queue in a week and teach
   everybody to ignore it.
2. **It is one condition, not one reading.** One live alarm per **(asset × parameter)** — whichever
   rule governs the parameter (V18). A pump reading high on five rounds in a row is one alarm with
   `occurrence_count = 5`; a pump hot *and* over-pressure is two.
3. **It needs a response, and the response is recorded** — acknowledged, and eventually closed
   with a reason.

What it is not: a work order, a form, or a decision. Turning an alarm into follow-up work is a
human act — a follow-up record, as a CMMS notification becomes a work order — and it is not built.
A form filing does not raise an alarm today. Extending this same queue to a form line that
names an asset and a parameter is designed and not built: [roadmap §56](roadmap.md#form-alarms).

---

## 2. The rules (V18: one rule, many parameters, one default; V65: a rule for one asset)

`/alarm-rules`, administrators only. Three kinds:

| Kind | Covers | How many |
|---|---|---|
| **قاعده عمومی** — the default (`ALL_FIELDS`) | every parameter of type `number` / `select` / `multiselect` / `calculated` that **no specific rule lists** | at most one (`ux_alarm_rules_one_default`) |
| **قاعده اختصاصی** — specific (`FIELDS`) | the parameters it lists — one or many, picked from a searchable list grouped by class | any number; **a parameter is listed by at most one** (`uq_alarm_rule_fields_field`) |
| **قاعده تجهیز** — one asset (`ASSET_FIELDS`, V65) | the parameters of **one asset** it lists — one or many of that asset's own alarmable parameters, class or asset-only | any number per asset; **a pair (asset, parameter) is listed by at most one** (`uq_alarm_rule_asset_fields_asset_field`) |

**Which rule governs a parameter** has exactly one answer: the specific rule that lists it —
**active or not** — and otherwise the default, when it is active. A switched-off specific rule
therefore **silences** its parameters rather than handing them back to the default; that is the
way to exempt a noisy parameter from «three dangers on anything». Taking a parameter *out* of a
specific rule hands it back to the default.

So «every parameter: an alarm after three dangers; bearing temperature: after one warning; this
one flow meter: never» is one default rule and two specific ones.

### Which rule governs (asset, parameter) — V65

The full precedence, written once in `AlarmGovernance` and asked by the evaluation of a round, of
a form line, and by the per-asset page:

| # | If | Then |
|---|---|---|
| 1 | an asset rule of **this asset** lists the parameter | that rule — **active or not**; switched off, it silences the parameter on this asset only |
| 2 | the asset is set to «فقط قاعده‌های خود این تجهیز» (`alarm_asset_settings.own_rules_only`) | nothing — the parameter raises no alarm on this asset |
| 3 | a specific (class-wide) rule lists the parameter | that rule — active or not, as above |
| 4 | the default is active and the type carries a severity | the default |
| — | otherwise | nothing |

So a class rule replaces the default for its parameters on every asset, and an asset rule
replaces both for its parameters on one asset. The per-asset switch decides what happens to the
asset's **other** parameters: by default (no row, or `own_rules_only = false`) they follow steps
3–4 like every other asset; switched on, only the asset's own rules raise anything on it. An
asset switched on with no rule of its own raises nothing at all — the page says so in a warning.

The parameters an asset rule may list are the asset's **effective, alarmable** parameters —
`AssetFieldOverrideService.effectiveFields`, enabled, of a severity-carrying type and **with a
field definition** (an alarm's identity is asset + `field_definition_id`; a private parameter
without one is not offered, exactly as for the other kinds). A parameter the asset later stops
resolving may stay on a rule that lists it — it reads nothing — but cannot be added. The asset is
part of the rule's identity: `alarm_rules.asset_id` is set only for `ASSET_FIELDS`
(`ck_alarm_rules_asset_scope`), never changes, and each parameter row carries it too, so a
composite key (`alarm_rule_id, asset_id`) refuses a row whose asset is not its rule's.
Deleting the asset deletes its rules, their rows and its setting (`ON DELETE CASCADE`).

**Exceptions and asset rules.** An asset rule carries its own numbers, so it takes no exception
(«قاعده تجهیز عددهای خودش را دارد»). An exception on a class or default rule is refused for a
pair an asset rule governs, and for any parameter of an asset that follows only its own rules —
the exception could never count. The other way round, a pair that still has an exception cannot
be put into an asset rule until the exception is removed.

**The per-asset page** is `/alarm-rules/assets/{assetId}`, reached from the asset picker on
«قواعد آلارم» and from «قواعد آلارم این دارایی» on the asset's parameter page. It shows the
switch, a table of every alarmable parameter with the rule that governs it today and whether it
raises (from the same `AlarmGovernance`, so the page cannot disagree with the evaluation), the
asset's rules with edit and delete, and a form for a new one. A blank name is derived from the
asset code and the parameters. A unit-scoped administrator reaches only the assets of their units
(the exception form's scope); another unit's asset is «not found», and its rules are not listed
on the main page.

| Setting | Meaning | Range |
|---|---|---|
| Name | shown in the queue and the webhook; for a specific rule left blank it is derived from its parameters | ≤ 200 chars |
| Parameters (specific only) | field definitions. A rule on a class's field applies to its sub-classes' assets too: an inherited definition keeps its id through flattening. The picker shows each one's class and searches label, key and class; one already in another rule is shown disabled with that rule's name. A parameter switched off (roadmap §23) cannot be **added**, but one switched off after it was listed may **stay** — it reads nothing, so it raises nothing, and refusing it would make the rule uneditable; the picker marks it «(غیرفعال)» | `number`, `select`, `multiselect`, `calculated` — the types that carry a severity |
| Trigger | `DANGER`, or `WARNING` (meaning warning **or worse**) | — |
| Consecutive | how many breaching readings in a row raise it | 1–20 |
| Clear after | how many normal readings in a row clear it | 1–20 |
| Window (days) | optional: the consecutive readings must fall within this many days of the newest one | 1–365, or empty |
| Priority | `HIGH` / `MEDIUM` / `LOW` — orders the queue | — |
| Expected action | **required.** Shown to the supervisor beside the alarm | ≤ 1000 chars |
| Active | switching off **closes** the rule's live alarms (`RULE_DISABLED`) and raises no more | — |

Every value is validated in `AlarmRuleService`, with the CHECKs and unique indexes of `V17`/`V18` as the last line — two administrators saving the same parameter at once both pass the check, and the second is refused whole by `uq_alarm_rule_fields_field` with a message, not a 500. A
rule that has raised an alarm cannot be deleted — its alarms point at it — only switched off.
Editing a rule changes the alarms it will raise; a live alarm keeps the trigger, consecutive and
clear-after it was raised under (frozen onto the alarm row), with one exception: a trigger that
became **stricter** also reaches it (§4, *A rule that became stricter*).

**An asset exception (V42)** is a row on the rule that governs the parameter, not a third kind of
rule and not a private class. It names one asset and one field definition. It replaces that pair's
consecutive count, and optionally its clear-after; a blank clear-after keeps the rule's. The
trigger, the window, the priority and the expected action stay the rule's. The numbers actually
used are frozen onto the alarm, so changing or removing the exception affects the next raise only.
A live alarm keeps the count it was raised under.

The exception has to sit on the governing rule. The default refuses a parameter a specific rule
lists («استثنا را روی همان قاعده بگذارید»). A specific rule refuses a parameter it does not list.
One pair has one exception (`uq_alarm_rule_asset_exceptions_asset_field`). Taking a parameter out
of a rule, or adding it to another, is refused while an exception still names it — the row would
otherwise keep counting after the parameter had moved. A switched-off specific rule still silences
its parameters; the exception does not revive them. A private parameter with no field definition
still has no rule and no exception. The editor is the same «قواعد آلارم» page, on the rule being
edited, and reuses `POST:/alarm-rules/{id}`.

**Why «clear after» and not a deadband.** A numeric deadband («back below 85, not merely below
90») only exists for numbers. «N normal readings in a row» works for numbers and options alike,
and is ISA-18.2's off-delay.

---

## 3. When an alarm is evaluated

| Event | Path | Why |
|---|---|---|
| A round is completed on the tablet | `LogSheetService.submitBatch` | the reading is claimed to be true |
| A round is completed on the web | `LogSheetService.completeFromWeb` | same |
| A round is voided | `LogSheetAssignmentService.voidSubmitted` | its readings were invalidated |
| A round is restored | `LogSheetAssignmentService.restoreVoided` | they are valid again |
| A kept submission is accepted (V79) | `LogSheetVoidAcceptanceService.accept` | some of its readings were replaced; the alarm follows the readings that stand now |
| A form is submitted, or a voided filing is restored | `FormParameterReadingService` | an asset-parameter line is an accepted sample |
| A form is voided or reopened to draft | `FormParameterReadingService` | that sample leaves the history |

**Not** on a form draft, **not** on progress saves (a draft — it would alarm on typing errors), **not** on approval of a round and **not** on approval or unapproval of a filing that stays submitted (the sample does not change). A round is **not** evaluated on reopen (the round's readings drop out of the
history while it is being corrected, and evaluating then would withdraw an alarm and re-raise it
a minute later, sending its webhook twice). A corrected round is re-judged when it is completed
again. A reopened form is re-judged at once, because leaving the old sample in the run would keep an alarm the plant has taken back; submitting it again raises from the new sample.

### Never inside the round's transaction

Each of those paths does **one** thing about alarms: it inserts a row into
`alarm_evaluation_requests`, which has no unique key and cannot conflict with anything. The
evaluation runs **after the commit**, on a background thread, in its own transaction, and a
failure there is retried from the row — never reported to the operator. An operator's delivered
round must not fail because of a notification about it. A scheduled pass (every 60 s) takes
anything the immediate pass missed: a lost nudge, a stopped process, a failed evaluation
([jobs.md](jobs.md#alarm-evaluation)).

---

## 4. How a condition is judged

The history is one asset's readings of one parameter, newest first. A reading is a **finished**
round — `SUBMITTED` and `APPROVED` — or an **active** row in `form_parameter_readings`. That row
is written when an asset-parameter line is submitted or restored, and marked inactive when the
filing is voided or reopened. A draft is not a sample. A free line group, a header asset with no
parameter value, and a number that is not a class parameter write no row. Voided rounds were
invalidated, expired and cancelled ones recorded nothing, and a round still being walked has not
claimed its readings are true.

It is ordered by device time — the round's `completed_at`, or the filing's `device_time_at` —
never by arrival. A round walked offline on Thursday and delivered after Friday's sits in
Thursday's place. The same queue and the same one-live-alarm identity cover both. When the newest
reading is a filing, the alarm stores `form_submission_id` and the detail page links to that form.
A later round of the same asset and parameter updates that same alarm; it does not open a second one.

A number field may also carry `validation.rateOfChange.maxDelta`, the largest absolute change from
the previous accepted sample of that asset and parameter. A blank limit does nothing. No previous
sample does nothing. A jump beyond the limit is stored as `DANGER` on that parameter, so the rule
already in force sees it. The limit is not a new alarm type. The startup backfill does not apply
it: that would judge an old row against today's previous sample.

The same number can be set on one asset, on the asset parameter page, when that asset uses custom
ranges (`RANGES_ONLY`) or its own parameters (`FULL`). Empty there means this asset has no rate
limit, including when the class has one. A parameter the asset adds can carry its own limit. The
frozen round keeps the limit that was in force when the round was raised.

Each accepted reading that breaches records why, and the alarm copies that reason onto the value
it shows:

| Code | What the panel says |
|---|---|
| `BAND_WARNING` | خارج از بازهٔ هشدار |
| `BAND_DANGER` | خارج از بازهٔ خطر |
| `RATE` | تغییر نسبت به قرائت قبلی |
| `BAND_WARNING_AND_RATE` | خارج از بازهٔ هشدار و تغییر نسبت به قرائت قبلی |
| `BAND_DANGER_AND_RATE` | خارج از بازهٔ خطر و تغییر نسبت به قرائت قبلی |

The newest breaching reading's code is `alarms.last_breach_cause`. Each timeline row that is about
a reading stores its own `alarm_events.breach_cause`. A reading stored before this stamp, and a
normal reading, have no code: the panel shows the value and the severity badge and nothing else.
A second reading of the same asset and parameter does not open a second alarm. Its cause is the
next line on the same alarm. The webhook evidence row adds `breachCause` only when the reading has
one.

Each reading is one of three things:

| Kind | Meaning |
|---|---|
| **Breaching** | at or above the trigger. For a `DANGER` rule a `WARNING` is *normal* |
| **Normal** | read, and below the trigger |
| **Not read** | the asset was on the round and the parameter was not answered. **Neither counts nor resets**: «we do not know» is not «it was fine» |

### A calculated parameter (roadmap §64, 2026-12-17)

A `calculated` class parameter is alarmable like a number. Its reading is the number the server
stamped (`{"type":"calculated","value":"110.0","state":"OK"}`), judged on the field's own warning
and danger bands, and the alarm's value is that number — `110.0`, never the stored object. A value
that **could not be computed** (`state: UNAVAILABLE` — an operand unanswered, a division by zero)
is **not read**: it neither counts nor resets, and it never clears an alarm. Read as a normal
reading instead, one skipped operand would close an alarm on a differential nobody measured
(`AlarmReadingHistory.isAnswered`). A calculated parameter has no rate-of-change limit, and a
form's asset-parameter line never offers one, so its samples come only from rounds. Regression:
`AlarmIntegrationTest.aCalculatedParameterAlarmsOnItsComputedValueAndAMissingOperandIsNotAReading`.

### A parameter whose threshold applies only in one state

A parameter may carry a **state condition** — thresholds judged only while another answer on the
same entry says so ([log-sheets.md](log-sheets.md), [schema.md](schema.md)). «The current band
applies only while the status reads running» is the case it exists for, and it is the ISA-18.2
mechanism for it: *suppressed by design*, as against shelving (the operator's act) and
out-of-service (maintenance's).

**The alarm layer needed no new concept for it, and that is deliberate.** Severity is judged once,
at write, by the gated evaluation, and this layer reads the verdict it stored. So a reading in a
state the condition excludes is **`OK` — normal, not «not read»**, with these consequences worth
knowing:

- A standby machine's rounds **break a run** and **count toward clear-after**, because the
  condition genuinely does not hold on them. For «running but no current» that is right: the
  fault is about the running state, and the machine being stopped ends it.
- An alarm that returns to normal this way still **does not vanish**. Unacknowledged, it stays
  `OPEN` marked `returned_to_normal_at` until somebody looks at it (§4). That existing rule is
  what makes `OK`-on-suppressed safe.
- Treating a suppressed reading as «not evaluated» instead — so it neither counts nor resets —
  would need a third stored list beside `max_severity` and `breached_fields`, because absence
  from `breached_fields` cannot distinguish «fine» from «not judged». It is not built, and
  [roadmap §36](roadmap.md) records the condition that would make it worth a migration.

**«Running and the current not recorded» is not a breach**, and no band can make it one: an absent
reading is «not read», which neither counts nor resets. That gap is closed with `required`, not
with a threshold.

A default rule (`ALL_FIELDS`) therefore costs nothing extra on a gated parameter: in a state the
condition excludes there is no breach to count.

### Only what can change is evaluated

A default rule covers every parameter, and a round is 47 assets × 22 parameters. Asking the history
of all of them on every completion would be a thousand queries per round, so an (asset, parameter)
is evaluated only when something about it can change:

| Situation | Evaluated when |
|---|---|
| it has a **live alarm** | always — any change to its readings may grow, escalate, clear or withdraw it |
| **completed** or **restored**, no live alarm | this round's reading **breaches** the governing rule. A reading that does not breach can only break a run, never make one, wherever in time it lands |
| **voided**, no live alarm | this round's reading was **normal**. Taking a normal reading out of the middle can join two runs into one long enough; taking a breach out never raises |

This round's reading is judged from the verdict stored on its own entry, with no query; all of a
round's live alarms come back in one query, and all rules with their parameters in two more. A round with nothing wrong
costs four queries whatever its size ([performance.md](performance.md)).

**Consequence worth knowing:** a rule created — or tightened — today judges the readings that
arrive from today. It uses the history to count a run, but it is not re-applied to every asset the
moment it is saved; an asset already three dangers deep raises on its next breaching reading.

### Raising

With no live alarm for (asset, parameter), take the readings after the **watermark** (below),
newest first. The **run** is the breaching readings at the head: unread ones skipped, a normal one
ending it, and — with a window — one older than *window* days before the newest breach ending it.
If the run is at least *consecutive* long, an alarm is raised:

| Column | Value |
|---|---|
| `condition_met_at` | the reading at which the run first reached *consecutive* — in a run of five with consecutive 3, the third oldest |
| `first_reading_at` / `last_reading_at` | the oldest and newest breaching readings |
| `occurrence_count` | the length of the run |
| `severity` | the worst reading in it |
| `operational_unit_id` | the unit responsible for the newest breaching reading's round — and **fixed** from then on, so an asset read by two units' rounds does not move between their queues |

### Keeping a live alarm true

Each evaluation recounts every breaching reading since `first_reading_at`:

- **More breaches** → `occurrence_count` grows, `last_value` moves, an `OCCURRED` event, and since
  V84 the webhook sends `ALARM_REPEATED` (§7).
- **A worse one** → `ESCALATED`; an **acknowledged alarm goes back to `OPEN`** (an acknowledgement
  of a warning is not one of a danger), and the webhook sends `ALARM_ESCALATED`.
- **Clear-after normal readings at the head** → it has *returned to normal*. Acknowledged: it
  **closes** (`RETURNED_TO_NORMAL`). Unacknowledged: it **stays `OPEN`**, marked
  `returned_to_normal_at`, until somebody acknowledges it — a breach nobody saw must not
  disappear on its own. Acknowledging it then closes it.
- **A breach after that** → the mark is cleared (`REACTIVATED`); still the same alarm.
- **Nothing left behind it** — every breaching reading's round voided → `CLOSED`,
  `EVIDENCE_WITHDRAWN`. An alarm that loses *some* of its readings stays open: it is only
  abandoned when nothing at all supports it.

### The watermark: a closed alarm's readings are spent

When a supervisor closes an alarm whose parameter is still out of range, the next evaluation would
find the same breaching readings and raise it straight back. So a closed alarm's
`last_reading_at` is a watermark for its **(asset, parameter)**: only readings **after** it can
raise a new one — closing a `WARNING × 3` alarm means three *new* warnings, even if the parameter
has since moved under another rule. The exception is `EVIDENCE_WITHDRAWN`: those readings were
taken back, not used, so restoring the voided round may raise an alarm again.

### A supervisor's decision about one asset's reading (V87)

Choosing, correcting, rejecting or putting back a reading ([log-sheets.md](log-sheets.md#reading-decisions)) asks for an
evaluation of the round with the reason `REPLACED`. A rejected reading has left the row, so it is no sample at all; an
alarm that stood on it alone closes with `EVIDENCE_WITHDRAWN` («قرائت‌های پشتوانه باطل یا رد شدند»), and putting it back may
raise one again. On an asset with a decision an alarm may be raised even when the reading that stands is normal: the
normal reading that was taken away may have been all that kept two breaches apart. What a void does not reach (next
section) a decision does not reach either.

### Voiding a round, and the three things it does not reach

A supervisor voids a round that recorded a warning or a danger. The readings leave the history
(only `SUBMITTED` and `APPROVED` count), the evaluation runs again, and each affected
(asset, parameter) is recomputed from what is left — §4 above says what that produces: the alarm
is **closed** (`EVIDENCE_WITHDRAWN`) when nothing supports it, **kept and shrunk** when other
rounds still breach, and a void whose own reading was *normal* can even **raise** one, because
taking a normal reading out of the middle joins two runs.

**Whether the void happens in the same minute or two days later changes nothing about where the
round sits.** The history is ordered by `completed_at` — device time — so a round finished on
Thursday is judged in Thursday's place however late it is retracted, and nothing is incremented,
so a second void, a retry or two processors reach the same answer. What a delay changes is only
what *else* arrived meanwhile: more breaching rounds keep the alarm open, and a supervisor may
have acted on it already — which is the first of the three things below.

| Not reached | Why, and what it means |
|---|---|
| **An alarm already `CLOSED`** | `findLiveForAssets` returns `state <> CLOSED`, so a closed alarm is never reconciled. A void two days later does not reopen it, does not withdraw it, and **does not release its watermark**: it was closed `RESOLVED` or `RETURNED_TO_NORMAL`, not `EVIDENCE_WITHDRAWN`, so those readings stay *spent* even though their round is now void. A new alarm on that parameter needs readings **after** them. |
| **A webhook already delivered** | Only `ALARM_RAISED`, `ALARM_ESCALATED` and `ALARM_REPEATED` are sent (§7). A withdrawal sends nothing, so an SMS or an email the receiving system already raised off that alarm is **not retracted** — the alarm's own page and the queue are the only places the withdrawal shows. |
| **The breach report's timing** | `/reports/exceptions` and the dashboard's تخطی‌های امروز filter on the sheet's status *at query time*, so the row disappears the moment the void commits — while the alarm is recomputed **after** the commit, on the alarm thread. For a few seconds the report and the queue disagree, and the queue is the one catching up. (The entry's own `max_severity` is never rewritten; the filter is on the round.) |

**Restoring is the way back.** `restoreVoided` evaluates again, and because `consumedWatermark`
excludes `EVIDENCE_WITHDRAWN`, an alarm closed by the void **can be raised again** — which is
exactly what would not happen if a supervisor had closed it themselves.

### A parameter that moves between rules

A live alarm keeps its identity (asset, parameter) and the trigger, run and clear-after it was
raised under. Moving its parameter into a specific rule or an asset rule, or out of one, or
switching an asset to «own rules only», changes the alarms raised *from then on*; the live one
carries on — growing, escalating and clearing by its own frozen terms
— until it closes, unless the rule that governs it now is stricter (next section). Only switching
off **the rule it follows** (`alarms.alarm_rule_id`) closes it (`RULE_DISABLED`).

### A rule that became stricter

There is one live alarm per (asset, parameter). So an alarm raised for `DANGER` and never closed
used to hide every `WARNING` after the rule moved to «هشدار یا بدتر»: its frozen terms called the
warning normal, and no second alarm could be raised beside it. (Reported 2026-12-29: alarm 37 was
back to normal and waiting for «دیدم» for twelve days, and four warnings of the same pump raised
nothing.)

Since then a live alarm **takes the terms of the rule that governs its parameter now** — rule,
trigger, consecutive, clear-after, priority and expected action — when all of these hold:

1. that rule is active and its trigger is stricter than the alarm's;
2. the round or filing being judged is completed or restored, and its reading breaches that trigger;
3. the rule's own condition is met — its consecutive readings within its window, after the last
   reading a closed alarm used up — that is, when it would have raised an alarm by itself.

The alarm is then recomputed under the new trigger over its whole life, so earlier warnings since
its first reading count too. The reading that moved it is written as «تکرار تخطی» with «از این قرائت با شرط
فعلی قاعده سنجیده می‌شود: هشدار یا بدتر», an alarm that had returned to normal becomes active again
(«تخطی دوباره»), and `ALARM_REPEATED` is sent as for any repeated breach. An acknowledged alarm stays
acknowledged.

Saving a rule re-judges nothing by itself. A rule that became **looser** (`WARNING` → `DANGER`), or
only changed its counts, leaves a live alarm as it was.

### Reading the severity of one parameter

`breached_fields` lists dangers before warnings **but does not record where they end**. On a round
that recorded a danger *and* a warning, «was `temp` a danger?» cannot be read off the stored
columns. In that case — and for a reading stored before severity was — the evaluator's own
function (`EntrySeverityEvaluator.fieldSeverities`) is asked, with the definitions that round was
judged by. Never a second implementation of the judgement ([AGENTS.md](../AGENTS.md) #189).

### Evaluated twice, late, or out of order

Nothing is incremented: every evaluation recomputes from the stored readings. A duplicated
request, a retry, two processors, a late round — same readings, same answer.

---

## 5. Lifecycle

```
            raise                 acknowledge                 returns to normal
  (none) ─────────▶ OPEN ───────────────────────▶ ACKNOWLEDGED ───────────────────▶ CLOSED
                     │ ▲                               │                     (RETURNED_TO_NORMAL)
                     │ └──────── escalated ────────────┘
                     │
                     ├── close with a reason (RESOLVED) ─────────────────────────▶ CLOSED
                     ├── every reading behind it voided (EVIDENCE_WITHDRAWN) ────▶ CLOSED
                     └── rule switched off (RULE_DISABLED) ──────────────────────▶ CLOSED
```

| Decision | Who | Rule |
|---|---|---|
| **Acknowledge** («دیدم — در حال پیگیری») | holders of `POST:/alarms/{id}/acknowledge` in whose scope it is | only an `OPEN` alarm; optional note; closes it if it already returned to normal |
| **Close** («تعیین تکلیف») | holders of `POST:/alarms/{id}/close` in whose scope it is | a live alarm; **a reason in words is required** |
| **Raise a maintenance need** («ثبت نیاز نگهداری», V67) | holders of `POST:/alarms/{id}/maintenance-need` in whose scope it is (granted *derived from* the close permission) | any state, closed included — work an alarm called for may be recorded after it was closed; once per (alarm, type) |

Both are optimistically locked (`alarms.version`): a supervisor's decision colliding with an
evaluation in the same instant fails cleanly with «دوباره نگاه کنید», and the evaluation is
retried from its queue.

Every change is a line in `alarm_events` — the alarm's own timeline, shown on its page. Alarms are
therefore excluded from the generic `audit_log` (`AuditEntitySupport`); **rules are not**.

**Every change also asks for the asset's condition to be recomputed (V58).** `AlarmLifecycle.record`
is the one path every alarm change goes through — raise, escalate, acknowledge, return to normal,
close, withdrawal — and it calls `AssetConditionService.requestRefresh` for the alarm's asset. The
refresh runs once per transaction, just before commit, and writes nothing when the suggestion did
not change. A live `DANGER` alarm suggests `DANGER`, a live `WARNING` alarm `WARNING`; an
engineer's review still stands over it and is flagged stale ([schema.md](schema.md), *Maintenance
needs and asset condition*). An alarm already live when V58 was installed got its condition from
V59's backfill.

### From an alarm to the work it calls for — a maintenance need (V67)

An alarm says a parameter needs a person; what that person decides to **do** is a piece of work,
and work has its own record: a maintenance need ([forms.md](forms.md), *Maintenance needs*). The
alarm's page has a card «نیاز نگهداری» listing every need raised from it (linked to the need's page
for a holder of `GET:/maintenance-needs`) and, for a holder of `POST:/alarms/{id}/maintenance-need`,
a form: the type, the priority and a description. `MaintenanceNeedService.raiseFromAlarm`:

- requires the alarm to be visible to the actor (`AlarmService.requireVisible`), and gives the need
  **the alarm's unit**, asset, asset code and name;
- takes the type from the reference list in `maintenance.need_type_list` (an **active** item, its
  label stamped) or, with no list chosen, as free text — never both; the Settings page refuses a list
  code that does not exist;
- defaults the priority from the alarm's (`HIGH` → `HIGH`, `LOW` → `LOW`, otherwise `MEDIUM`) and the
  description from the alarm — «آلارم #id — parameter, last value, severity, expected action», cut to
  2,000 characters — when the person leaves them;
- refuses a second need of the same type for the same alarm by name and number («… قبلاً ثبت شده است
  (#id)»), with `ux_maintenance_needs_alarm_type` as the last word when two people press at once;
- writes the need's `RAISED` event (note «از آلارم #id») and an alarm event **`NEED_RAISED`**
  («ثبت نیاز نگهداری», comment «نیاز نگهداری #id — type») with the actor, so the alarm's timeline
  says when its work was recorded; and asks for the asset's condition to be recomputed, because a
  live `HIGH` need suggests `MONITORING`.

**The two stay independent.** Closing the alarm does not close the need, and finishing the need does
not close the alarm: «the reading is back to normal» and «the bearing was replaced» are different
facts, each decided by a person. The system never closes a need raised from an alarm — the
`SOURCE_WITHDRAWN` closure belongs to a form filing's void or reopen. Any follow-up beyond the need
itself — a work order in a CMMS, a request to another system — starts **from the need's page** and is
tracked there ([roadmap §66](roadmap.md)), never from the alarm.

### From an alarm to a round — «صدور لاگ‌شیت برای این تجهیز» (V70)

Sometimes the answer to an alarm is not a repair but another look: a supervisor wants someone to
walk to the machine and read it again, perhaps with its neighbours. The alarm page has a card
«لاگ‌شیت‌های این آلارم» and, for a holder of `POST:/log-sheets/custom`, the button
«صدور لاگ‌شیت برای این تجهیز». It does not create anything by itself: it opens the log-sheet list
(`/log-sheets?fromAlarm={id}`) with the ordinary «ساخت لاگ‌شیت سفارشی» dialog already open, so the
round is made by the one path custom rounds always take, with every rule that path has.

- **The alarm must be visible to the actor** (`AlarmService.requireVisible`), on the page and again
  on the save. An alarm outside the actor's units opens no dialog — the list says «آلارم پیدا نشد یا
  در محدوده واحدهای شما نیست.» — and a crafted save naming it is refused.
- **The unit** is `CustomLogSheetService.suggestUnitForAsset`'s: the only unit the actor may raise
  custom rounds for; otherwise the alarm's own unit when the actor may raise rounds there and its
  scope holds the asset; otherwise the first such unit by name whose scope holds the asset (at most
  50 probed, one indexed query each); otherwise the alarm's unit if the actor has it, else their
  first unit. «Holds the asset» is the very check the save makes, so a suggestion never fails on the
  asset.
- **The asset** is preselected only when that unit's scope holds it. When no unit does, the dialog
  says so and the supervisor chooses; nothing is preselected that the save would refuse.
- **The name** starts as «بازدید پس از آلارم #id — asset» and may be edited. The supervisor may add
  equipment, change the unit (which clears the selection, as it always has) and saves as usual.
- **The link** is `log_sheets.source_alarm_id`, written once ([schema.md](schema.md)). It records
  that the round was raised in answer to the alarm, whatever its final asset list. The alarm's card
  lists those rounds, newest first, that the viewer may open (`AlarmRaisedRounds`, at most 50) — a
  round of another unit stays that unit's. The round's page says «ساخته‌شده از آلارم #id», linked for
  a holder of `GET:/alarms` who sees the alarm; **an ordinary round says nothing about alarms.**
- The round does not touch the alarm: it does not acknowledge or close it, and its readings are
  evaluated like any other round's (§3).

**From the need onward (V71).** A need raised from an alarm may then be sent to another system — a
work order in a CMMS, a requisition — with a button an administrator defines, pressed **only on the
need's page** («ارتباط با سامانه‌های دیگر», [outbound-requests.md](outbound-requests.md)). There is no
such button on the alarm page. A request carries the alarm's id, parameter, last value, severity and
the rule's expected action when the need came from an alarm, and nothing it sends or receives
touches the alarm.

---

## 6. Who sees what

The `/alarm-rules` editor uses the same local operational-page styling: distinct cards for
the general rule, creating a specific rule and editing. Parameter selection, defaults,
validation and submission remain unchanged. Editing a rule also offers «استثنا برای یک دارایی»:
a searchable asset, a parameter of that rule, a consecutive count and an optional clear-after.

An alarm belongs to the unit responsible for the round that raised it. It is visible to exactly
the people who could see that unit's rounds — `getAccessibleUnitIds`, which includes the units
**below** the ones a person supervises — and to every unrestricted reader. An alarm whose round had
no unit is visible only to unrestricted readers. The same rule decides who may acknowledge or
close.

**On the asset card** (2026-12-07), beside an asset being filled on the tablet or in the panel, a
live alarm is shown to whoever holds the round — including an operator of another unit whose round
names the same asset. That viewer gets **the parameter and the severity only** (`restricted`), so
they read the next value with care without learning another unit's values, times or decisions. A
viewer of the alarm's unit gets the state, the time, the last value and the expected action too. The
same card puts a warning mark beside each alarmed parameter in the form ([log-sheets.md](log-sheets.md)
§3, *The asset card beside each asset*).

**One asset's alarms.** `/alarms?assetId=` narrows the queue to one asset, inside the same scope
(`AlarmListQuery`, served by `idx_alarms_asset_field_last_reading`). In the asset register the
alarm badge beside an asset with a live alarm («خطر» / «هشدار») **is** the link to it, for holders
of `GET:/alarms` (a plain badge for anyone else); the register's «آلارم» filter, «فقط دارای آلارم
باز» (`/asset-entries?alarm=live`), lists only assets with a live alarm, inside the register's own
scope. An asset outside the viewer's scope gives an empty queue, never another unit's rows.

**The asset filter is searchable (2026-12-12).** «تجهیز» on the queue is a search box over the
assets the viewer may see (`GET /alarms/options/assets`, by code or name, at most 50 — security.md
§4); choosing one or «همه تجهیزات» submits the filter like the others, and the chosen asset is named
even when it has no alarm yet. The maintenance-need list has the same filter.

**Where each reading came from (2026-12-12, V66).** The queue has a «منبع» column and the alarm's
page a «منبع آخرین قرائت» line: the round («لاگ‌شیت #42») or the form filing by its form's title
(«بازرسی روانکاری #1102»), each a link (the filing only for holders of `GET:/form-submissions/{id}`).
The history names the source of every reading event the same way: `alarm_events.form_submission_id`
(V66) is written by `AlarmLifecycle.recordReading` beside `log_sheet_id`, at most one of the two set.
Form-line events written before V66 name no source — which filing each came from was never recorded,
and guessing from times and values could name the wrong one. A filing's own page lists the alarms
whose newest evidence or history names it (`LogSheetRelatedAlarms.forFormSubmission`, two indexed
lookups, at most 50) and why each is listed, as a log sheet's page does (*On the log sheet that
raised it, or ended it*, below). The queue's Excel file carries the same «منبع آخرین
قرائت» column.

**Searching the queue (2026-12-08).** «جستجو» (`q`) matches the **asset's code, names and tag** as
the register holds them today, however the Persian was typed (`search_text`, V80), the name the alarm was raised
with, and the parameter's label and key, case-insensitively, as a substring. `%` and `_` typed by a
user are letters, not wildcards. It combines with every other filter and narrows the scope, never
widens it: an asset code that another unit's asset also matches finds only the viewer's alarms.
Over 100 characters the text is cut, not refused.

What a search costs, measured on 205,000 alarms and 235,000 assets before V80 (performance.md §4k); since then a trigram index
serves the register half: no index
served a substring, so PostgreSQL reads the register once for the code (a hashed subplan, about
80 ms) and then every alarm the scope and state leave. The live queue is a few thousand rows and
costs little; a search over **all** states reads the whole history — about 0.6 s of SQL there, 1.2 s
for the page alone and much more when many people search at once. At the planned alarm rate the
history stays a small fraction of that for years; a trigram index (as V56 built for the register) is
the remedy if it does not.

**One query built from the filters given.** `AlarmListQuery` adds a predicate only for a filter that
is set (AGENTS.md #259). It replaced `AlarmRepository.search`, which kept every filter as
`:x IS NULL OR …` — a shape a generic plan cannot narrow ([performance.md](performance.md) §4k).
The total is a second, separate count, skipped when the first page is not full. It is deliberately
not `count(*) over ()` on the rows: the window makes PostgreSQL sort every matching alarm instead
of keeping the top page, and the unfiltered history went from 0.19 s to 20 s (AGENTS.md #267).

**The queue as an Excel file.** «خروجی اکسل» (`GET /alarms/export`, reusing `GET:/alarms`) carries
the page's own query string and reads through the same `AlarmListFilter` and the same query, so the
file holds exactly the rows of the screen — every page of them, up to the export ceiling — in the
same order. Columns: id, severity, priority, asset code and name, criticality, parameter, last value
and its unit, breach cause, repeats, unit, first and last reading, state, return to normal, who
acknowledged and their note, and the closure time, reason and note.

**On the landing dashboard** (`/`), a holder of `GET:/alarms` sees three counts — **تعیین تکلیف
نشده**, **در حال پیگیری**, **باز در محدوده خطر** — each a link to the queue already filtered to what
it counts. Counts only: the list, with its buttons, is one click away. A supervisor lands on `/`
after login (V16), so this is the first thing they see. Not bound to the dashboard's period: an
alarm raised last month and never looked at is the one it exists for ([reports.md](reports.md) §0).

`/alarms` is the queue: unacknowledged first, then priority, then danger before warning, then the
newest reading.

The queue has labelled state, severity and page-size filters (changes still submit immediately)
and a link to restore the defaults. Each row opens with the alarm's **id** («شناسه», `#123`, a
link to its detail), so a row can be told apart and found again — the order above means a row
changes place when its state changes. **The queue offers no acknowledgement** (since 2026-11-18):
«دیدم» is taken on the detail page, so nobody acknowledges an alarm without opening it. The row
form is kept behind `AlarmWebController.LIST_ACKNOWLEDGE_ENABLED` (false); set it true to bring it
back, with its confirmation dialog. (Before, acknowledging from the queue moved the row below every
unacknowledged alarm, often onto another page, with no id to find it by.) Adding the id column
renamed the table's column-picker key to `alarms-with-id`, so a column hidden there before is shown
again rather than a different one hidden — the picker stores hidden columns by position. The brief
guide directs every decision to the detail page. `/alarms/{id}` separates alarm facts, expected action, acknowledgement and final closure;
the acknowledgement note remains optional and the closure reason remains required.
The detail page highlights the last value, breach-reading count and priority in summary cards.
Beside the asset, whoever may open reports gets the same chart mark a completed log sheet
shows: it opens `/reports/asset-parameters` with that asset and this alarm's parameter already
chosen, and «از تاریخ» set to the start of the current plant day.
the remaining facts, action forms and history stay visible, with wrapping history comments.
Both detail-page actions use the shared confirmation dialog before submitting; native form
validation still requires a closure reason before confirmation, and cancelling retains the note.
Styling
uses the application's local `operations-pages.css` and bundled Bootstrap; no CDN is involved.

**On the log sheet that raised it, or ended it.** Under the NFC-fault section, the sheet lists at
most 50 alarms whose current round is this sheet (`alarms.log_sheet_id`) or that have an event
naming it (`alarm_events.log_sheet_id`). Both columns have a partial index (V61). The page loads
those ids, then the rows, then this sheet's own events of those alarms; it does not scan the
tables. The link to `/alarms/{id}` needs that page's own authority. A form filing's page shows the
same table (`fragments/related-alarms.html`).

<a id="related-alarms-wait"></a>
**The page of a record just submitted waits for its alarms (2026-12-31, roadmap §78).** The evaluation runs after the submit, on
its own thread, so the page used to open with «هشداری ثبت نشده» and stay wrong until a refresh. While a row of
`alarm_evaluation_requests` names the record, the section says that the check is running and asks the server again after 0.5, 1, 2, 4
and 8 seconds (`GET /log-sheets/{id}/related-alarms`, `GET /form-submissions/{id}/related-alarms`; the authority and the visibility
check of the page itself). Only this section and its counters are replaced. After the fifth question it stops and offers
«به‌روزرسانی». A page with nothing waiting loads no script and asks nothing.

`LogSheetRelatedAlarms.answerForSheet` reads the request **first** and the rows second. The request is deleted in the transaction that
writes the alarm, so «no request» means the rows are complete; in the other order a table read too early would be marked finished.
«وضعیت جاری» beside each asset still changes with the next refresh.

An alarm brought back to normal by a round is about that round too, so it stays in the list — and
since 2026-12-29 each row says what **this record** did (`RelatedAlarm`), because the alarm's own
«آخرین مقدار» is its newest *breaching* reading and may be another round's:

| Column | What it holds |
|---|---|
| «دارایی» | On a log sheet the asset's code, its name in the tooltip; on a form filing the name |
| «مقدار این لاگ‌شیت» / «مقدار این ارسال» | The value this record contributed, with its breach cause. A round that ended a breach shows its own normal value |
| «علت نمایش» | The event that names this record: «ایجاد آلارم», «تشدید», «تخطی دوباره», «تکرار تخطی» (the first of these when there are several) or «بازگشت به حالت عادی». A corrected record says what its last value did. «آخرین تخطی» when the alarm's newest breach is here and no event says so (form events before V66) |
| «وضعیت آلارم» | The state today. An `OPEN` alarm with `returned_to_normal_at` reads «عادی شده، منتظر تأیید» instead of «تعیین تکلیف نشده»: the condition is over and only «دیدم» is missing |
| «آخرین تخطی» | `last_reading_at`, the alarm's newest breaching reading, wherever it was read |

Breaches come first, then the alarms the record only ended, and the header counts them apart
(«۳ تخطی»، «۱ عادی‌شده»). Nothing is closed or hidden by this: the lifecycle in §5 is unchanged.

---

## 7. The webhook

### Receivers are registered in the panel (V21)

`/alarm-webhooks` («وب‌هوک‌های آلارم»). An administrator registers **as many receivers as the
plant has** — an SMS gateway, a CMMS, the safety officer's system — and each one has:

| Setting | Meaning |
|---|---|
| name | how the delivery log names it; unique, case-insensitively |
| address | absolute `http(s)`, no user name or password in it; checked at save **and before every request** (below) |
| API key (optional) | sent as `X-API-Key` — the V17 contract, unchanged. Never shown again after it is saved |
| signing secret | **generated**, shown once, regenerated on demand; the request carries an HMAC of it (below), never the secret |
| events | any of `ALARM_RAISED`, `ALARM_ESCALATED` and `ALARM_REPEATED` (nothing ticked, or all of them = every event, including ones added later) |
| which alarms | **همه آلارم‌ها** (every alarm, including rules added later) or **فقط قواعد انتخاب‌شده** — a list of rules, where the default rule is one of the options |
| phone numbers | whether this receiver's payloads carry supervisors' `phoneNumber` — personal data leaving the plant, so per receiver |
| active | an inactive receiver is queued nothing new; what was already queued for it **waits, unattempted**, and goes out when it is switched back on |

**The requirement it answers:** every alarm to the general receiver, and one sensitive
parameter's alarm *also* to a second one. Register receiver A with «همه آلارم‌ها» and receiver B
with «فقط قواعد انتخاب‌شده» listing that parameter's rule: an alarm of that rule becomes **two
deliveries** with one `X-Event-Id`, each retried and failing on its own, and an alarm of any other
rule reaches A only. A rule a receiver lists **cannot be deleted** until the receiver lets go of it
— a receiver whose only rule vanished would go silent with nothing to say so; a rule with history
is deactivated rather than deleted anyway.

**No receiver, or none for an event:** alarms are raised and shown, nothing is sent, **and nothing
is queued** — adding a receiver later does not replay a month of alarms handled in the panel long
ago.

### Where a receiver may point — the guard that replaced «configuration, never data»

V17 kept the address in configuration because an outbound URL an administrator can type is a way
to point the server at an internal service (SSRF). The panel now holds it, and the guard is
`AlarmWebhookTargetPolicy`:

- **Never a receiver:** link-local (`169.254.0.0/16` — the cloud metadata address — and
  `fe80::/10`), unspecified (`0.0.0.0`, `::`) and multicast — judged on **what the name resolves
  to**, so a public name pointed at `169.254.169.254` is refused like the address itself. Private
  ranges (`10/8`, `192.168/16`, …) are allowed: that is where a plant's receivers are.
- **Loopback is allowed (since 2026-12-14).** `localhost`, `127.0.0.0/8` and `::1` were refused
  until then, with the message «این نشانی به خود سرور یا نشانی‌های محلی و فراداده (loopback /
  link-local) می‌رسد…» ("this address reaches the server itself or local and metadata addresses…").
  A receiver on the application's own host — an adapter, or a workflow tool such as n8n at
  `http://localhost:5678/webhook-test/…` — is an ordinary receiver at a plant with one server, and
  the refusal sent administrators to a property they could not set from the panel. **What it
  costs:** an administrator can point a webhook, or a request to another system (V71), at any
  service on this host — the database port, the panel, the actuator. The dispatcher still keeps no
  response body and follows no redirect, so nothing is read back; a site that wants loopback closed
  sets `app.alarm.webhook.allowed-hosts`, which then decides alone (loopback only if `127.0.0.1` or
  `localhost` is listed exactly). The same rule applies to «ارتباط با سامانه‌های دیگر», which uses
  this guard.
- **`app.alarm.webhook.allowed-hosts`** (`APP_ALARM_WEBHOOK_ALLOWED_HOSTS`), when set, is the
  **complete** list of hosts — exact names, `*.suffix` wildcards or addresses. **Set it in
  production** ([deployment.md](deployment.md)): «where may alarms go» stays under the control of
  whoever runs the server, and the day-to-day choice stays in the panel. A host listed **exactly**
  skips the address check, so even a link-local receiver can be allowed deliberately; a wildcard
  never opens one. With a list set, loopback is allowed only if it is listed exactly. Entries are the **host only** (no port, no ranges), matched
  against the host **as typed** in the receiver's address rather than what it resolves to — the
  full rules, with the entries that silently match nothing, are in
  [deployment.md](deployment.md) and `deploy/app/app.env.example`.
- **Checked at save and again before every request**, on the addresses the name resolves to then
  (DNS rebinding). A refused attempt is recorded as a failed attempt with the rule it broke. The
  HTTP client resolves the name once more when it connects. Only the allow-list closes that gap,
  so `app.alarm.webhook.require-allowed-hosts=true` (issue R-14, off by default so an upgrade does
  not stop working deliveries) refuses every save and delivery while the list is empty. The
  webhooks page then says no webhook will be sent.
- **Nothing a receiver answers is kept but its status code.** The delivery log is readable in the
  same page, and echoing a response body would let whoever can type an address read whatever
  answers at it. Redirects are never followed.

```properties
app.alarm.webhook.allowed-hosts=${APP_ALARM_WEBHOOK_ALLOWED_HOSTS:}   # production: set it
app.alarm.webhook.require-allowed-hosts=${APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS:false}   # true: empty list sends nothing
app.alarm.webhook.connect-timeout-ms=5000
app.alarm.webhook.request-timeout-ms=10000
app.alarm.webhook.max-attempts=10   # the default; «تنظیمات» → «تعداد تلاش برای هر ارسال» overrides it (V70)
app.alarm.webhook.poll-ms=15000
app.alarm.webhook.immediate=true   # an evaluation that changed an alarm, or a receiver saved, wakes the sender at once; false only in tests
# Deprecated — read once, by AlarmWebhookLegacyImportRunner (docs/jobs.md):
app.alarm.webhook.url / api-key / include-contact-details
```

**Upgrading from V17/V18.** A deployment that had `app.alarm.webhook.url` set gets it imported
**once**, on the first start after V21, as a receiver named «وب‌هوک پیکربندی سرور» with the
configured key and contact switch, every event and every alarm, and a freshly generated signing
secret; deliveries still waiting are attached to it, so nothing queued is lost. It records that it
ran (`app_settings`: `alarm.webhook.legacy_imported`), so deleting the imported receiver is final;
afterwards the old settings do nothing and the log says so while they are still set. If the old
address was on the same machine, add its host to `allowed-hosts` exactly, or every request to it
is refused (the import warns).

### Events

| `X-Event-Type` | When |
|---|---|
| `ALARM_RAISED` | an alarm was created |
| `ALARM_ESCALATED` | a live alarm's severity rose (warning → danger) |
| `ALARM_REPEATED` (V84) | «تکرار تخطی»: another reading of a live alarm breached, without raising its severity |
| `WEBHOOK_TEST` | «ارسال آزمایشی» on the webhooks page — to that receiver only, no alarm behind it; answer it with any 2xx |

Acknowledgements, closures and returns to normal are not sent.

**`ALARM_REPEATED`, exactly.** One is sent for each `OCCURRED` line of the alarm's history, open or
acknowledged, whether or not it had returned to normal in between. Two cases are not sent: the
reading that raised the severity (`ALARM_ESCALATED` has already said it), and a late round older than
the normal readings that cleared the alarm, which is counted but says nothing about the machine now.
Evaluating a round twice sends nothing twice. Before V84 a second breach of an open alarm reached no
receiver at all.

**On upgrade to V84** a receiver with no event ticked starts to receive repeats by itself, and so does
one that had both older events ticked, because «everything ticked» was stored as «every event». A
receiver that should not get them ticks «ایجاد آلارم» and «تشدید آلارم» only.

### The request

```
POST {the receiver's address}
Content-Type:        application/json; charset=utf-8
X-API-Key:           {the receiver's API key}       (omitted when it has none)
X-Event-Id:          7f3c9a2e-…                      (deduplicate on this)
X-Event-Type:        ALARM_RAISED
X-Webhook-Timestamp: 1794590164                      (Unix seconds of this attempt)
X-Webhook-Signature: sha256=5f0c…                    (hex HMAC-SHA256, below)
User-Agent:          logsheet-alarm-webhook/2
```

**The signature** is `HMAC-SHA256(signing secret, timestamp + "." + body)` in lower-case hex, over
the **exact bytes** of the body, computed afresh for every attempt (`AlarmWebhookDispatcher.signature`).
It proves the body came from this server unaltered; with the timestamp inside it, a receiver that
refuses a timestamp more than a few minutes old is also safe from a captured request replayed
later. The secret itself is never sent. This is the scheme GitHub and Stripe use, so most receiver
frameworks verify it in a few lines.

```json
{
  "eventId": "7f3c9a2e-5b1d-4c0a-9e3f-2a6b8d4c1e90",
  "eventType": "ALARM_RAISED",
  "occurredAt": "2026-11-10T08:15:02.113Z",
  "alarm": {
    "id": 41, "state": "OPEN", "severity": "DANGER", "priority": "HIGH",
    "triggerSeverity": "WARNING", "consecutiveReadings": 3, "occurrenceCount": 3,
    "conditionMetAt": "2026-11-10T07:58:40.000Z",
    "firstReadingAt": "2026-11-08T07:51:10.000Z",
    "lastReadingAt": "2026-11-10T07:58:40.000Z",
    "lastValue": "120", "expectedAction": "توقف پمپ و اعزام مکانیک",
    "raisedAt": "2026-11-10T08:15:02.090Z",
    "rule": { "id": 4, "name": "قاعده عمومی — همه پارامترها", "scope": "ALL_FIELDS" },
    "panelPath": "/alarms/41"
  },
  "field": { "definitionId": 7, "key": "temp", "label": "دما", "unit": "°C" },
  "asset": { "id": 1042, "code": "P-101", "name": "پمپ تزریق", "className": "پمپ", "nfcTagId": "PK-0102-P2",
             "subFunctionCode": "U1-P101", "subFunctionTag": "10-PA-101", "mainFunctionCode": "U1-FEED",
             "systemCode": "U1-WATER", "locationCode": "U1" },
  "logSheet": {
    "id": 9001, "templateId": 3, "templateName": "راند پمپ‌های واحد ۱", "status": "SUBMITTED",
    "completedAt": "2026-11-10T07:58:40.000Z",
    "completedBy": { "username": "a.saljooghi", "fullName": "احمد سلجوقی", "personnelCode": "4996", "shift": "A" }
  },
  "readings": [
    { "logSheetId": 9001, "readAt": "2026-11-10T07:58:40.000Z", "value": "120", "severity": "DANGER" },
    { "logSheetId": 8990, "readAt": "2026-11-09T07:55:12.000Z", "value": "86",  "severity": "WARNING" },
    { "logSheetId": 8975, "readAt": "2026-11-08T07:51:10.000Z", "value": "85",  "severity": "WARNING" }
  ],
  "operationalUnits": [
    { "id": 3, "code": "OP-01", "name": "واحد عملیاتی ۱", "parentId": 1, "relation": "RESPONSIBLE",
      "supervisors": [ { "username": "m.karimi", "fullName": "محمد کریمی", "personnelCode": "3120", "shift": "A", "phoneNumber": "09120000000", "primary": false } ] },
    { "id": 1, "code": "OP", "name": "بهره‌برداری", "parentId": null, "relation": "PARENT_OF_RESPONSIBLE",
      "supervisors": [ { "username": "r.ahmadi", "fullName": "رضا احمدی", "personnelCode": "2001", "shift": null, "phoneNumber": "09120000001", "primary": true } ] },
    { "id": 5, "code": "MAINT", "name": "نگهداری", "parentId": null, "relation": "ALSO_COVERS_ASSET",
      "supervisors": [] }
  ]
}
```

| Part | Notes |
|---|---|
| `alarm.lastValue`, `readings[].value` | the stored value as text; numbers without a trailing `.0`; a multiselect joined with «، » |
| `readings` | the breaching readings behind the alarm, newest first, at most 20 |
| `operationalUnits[].relation` | `RESPONSIBLE` — the unit whose round raised it (its supervisors see it in the panel). `PARENT_OF_RESPONSIBLE` — each ancestor (they see it too). `ALSO_COVERS_ASSET` — any other unit whose rounds have covered this asset (they do not see it, but read the same machine). An asset belongs to no unit in this system; responsibility runs through the log sheet ([hierarchy.md](hierarchy.md) §5) |
| `supervisors` | whom to notify, already chosen: *Which supervisors are named*, below. `primary` is «سرپرست اصلی». The list may be empty. `phoneNumber` only when the receiver's «شماره تلفن سرپرستان» is on — two receivers can get two bodies for one event. The email a user may have (V82) is not sent; a receiver that emails maps `personnelCode` itself |
| `panelPath` | relative — this server does not know the address it is reached by |
| `formSubmission` | present only when the newest reading is a filing: `id`, `panelPath` (`/form-submissions/{id}`) and, since V84, `submittedBy` in the shape of `completedBy`. A round-only payload omits the key, so an older receiver that ignores unknown keys is unchanged |
| `readings[].formSubmissionId` | present only on a reading that came from a form line. `logSheetId` is null on that reading |
| `asset.criticality` | present only when the asset has been classified: `CRITICAL`, `IMPORTANT` or `NORMAL`. It is a label, not a severity |
| `asset.subFunctionCode`, `subFunctionTag`, `mainFunctionCode`, `systemCode`, `locationCode` | 2026-12-13 — where the asset sits, by the codes another system files it under: its sub-function's code and tag, and the main function, system and location above it ([hierarchy.md](hierarchy.md)). **Each only when the asset has that level** — an asset hanging from a location directly carries no `mainFunctionCode` and no `systemCode` key. A nested system or location is named by its own code, never its parents'. One join for the payload (`AssetHierarchyCodes`, from the sub-function's denormalised ancestors). Additive: a receiver that ignores unknown keys is unchanged |
| internal user ids | never present; `personnelCode` is the join key |

#### Which supervisors are named (V84)

The rule is the same for every unit in `operationalUnits`:

| Who | Named |
|---|---|
| a main supervisor («سرپرست اصلی»; a unit may have several) | always, whatever the shift |
| any other supervisor of the unit | only when their shift equals the shift of whoever completed the round in `logSheet` — or submitted the filing in `formSubmission` |
| a deactivated account | never |

- No shift on the person who completed it, or nobody on that shift: no ordinary supervisor is named.
  No main supervisor either: `supervisors` is `[]`, the event is still sent, and nobody is added to
  fill the gap.
- «شیفت» is free text on the user. Persian and Arabic letters and digits, letter case and spaces are
  treated as equal («شيفت 1» = «شیفت ۱»); two blank shifts are not a match.
- The shift is read when the event happens. For a repeat or an escalation it is the shift of the
  round that repeated or escalated it, not of the one that raised the alarm.
- **On upgrade, mark the main supervisors** (unit's edit dialog, or `PRIMARY_SUPERVISOR` /
  «سرپرست اصلی» in the staff Excel file) and check the shifts of operators and supervisors. Until
  then a unit with neither names nobody. Before V84 every active supervisor was named.

This decides who an alarm names and nothing else: every supervisor of the unit still sees the alarm in
the panel ([hierarchy.md](hierarchy.md)).

**The body is built when the event happens and stored verbatim.** A retry an hour later sends the
same bytes — the supervisors of the unit *then*, the reading *then* — rather than a new
description.

### Delivery

- **One delivery per receiver.** An event that reaches three receivers is three rows sharing one
  `eventId`; one receiver down never holds back another.
- **2xx** is delivered. Anything else — another status, a refused connection, a timeout, an
  address the target policy refuses — is a failed attempt: retried after 30 s, 1 min, 2 min …
  capped at an hour, until the attempts in force; then `FAILED`, and resent only when an
  administrator presses «ارسال دوباره». **The attempts** (V70) are «تعداد تلاش برای هر ارسال» in
  «تنظیمات» (`alarm.webhook.max_attempts`, 1–50); left empty, `app.alarm.webhook.max-attempts`
  (10). The dispatcher reads it once a pass, so a new number applies to each waiting delivery at its
  next attempt; it never resends one already failed.
- **«ارسال‌های وب‌هوک»** (`/alarm-deliveries`, V70) is the whole log: newest first, filtered by
  state (ارسال شد / در صف / ناموفق), receiver and alarm number, with «شناسه», its last attempt, last
  answer (a status code or our connection error, never the receiver's body) and delivery time;
  «ارسال دوباره» on each failed row whose receiver still exists, and «ارسال دوبارهٔ همهٔ ناموفق‌ها» —
  of the chosen receiver or of all, at most 500 a press, oldest first, each requeued in its own
  transaction with its attempts reset. Its Excel file carries the page's filters. The receivers
  page shows the same log without filters, paged since V84 (25 / 50 / 100 / 250), and links here. Never a payload, a key or a secret.
- **Deleting a receiver** fails what was still waiting for it («Endpoint deleted before
  delivery.») and keeps every row under the receiver's frozen name; such a row cannot be resent.
- **At-least-once.** A process killed between the receiver's 2xx and the «delivered» write sends
  the event again when its lease expires. Each event is leased on its own, just before it is sent. **The receiver must deduplicate on `X-Event-Id`.**
- **No call is made inside a transaction**; redirects are not followed; both timeouts are always
  set. A slow receiver holds no database connection and no row lock.
- **Reading the answer has a deadline too** (R-58): `request-timeout-ms` once more, counted from the
  headers. A receiver that answers its headers and never finishes its body costs one failed attempt,
  not every delivery behind it.
- The API key and the signing secret are never logged, never stored in a delivery row, masked in
  `audit_log`, and never shown in the panel after they are saved.

### Writing a receiver

1. Verify `X-Webhook-Signature` against the signing secret you were given (and refuse a
   timestamp older than about five minutes); or, at least, check `X-API-Key`. Reject anything
   else with 401.
2. Deduplicate on `X-Event-Id` (store the ids you have handled, for at least a day).
3. Answer **2xx quickly**, then do the slow work (SMS, email) on your side. A receiver that sends
   its SMS before answering, and takes longer than `request-timeout-ms`, will be retried and will
   send the SMS twice.
4. Pick recipients by `relation`: `RESPONSIBLE` first; `PARENT_OF_RESPONSIBLE` for escalation.

---

## 8. Limits and things deliberately not done

- **Sheet-level questions do not raise alarms.** Severity is not evaluated on round-level answers
  (`sheet_form_data`); a rule can only name a class field.
- **Asset-private fields** (a per-asset full override, roadmap §20) have no field definition and so
  no rule.
- **History depth.** Raising looks at the newest 200 readings after the watermark; a live alarm
  recounts at most its newest 1000. An alarm open for years on a daily round stops counting its
  oldest readings, and is never withdrawn on a truncated history.
- **Nothing is raised automatically.** Turning an alarm into work is a person's decision: since V67
  that person raises a maintenance need from the alarm's page (§5); no rule creates one by itself.
- **No email or SMS** from this server: it has no SMTP or SMS dependency, and on a plant LAN the
  receiver is the right place for both.
