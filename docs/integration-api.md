# Integration API — the guide for a third-party system

> **Who this is for.** Whoever is writing the client: an ERP, a CMMS, a historian, a BI loader, a
> plant-wide dashboard. It is self-contained — nothing here assumes you have read the rest of
> `docs/`, seen the database, or can read Persian. Everything a consumer must know to pull
> finished log sheets correctly is in this one file, including the parts that are easy to get
> wrong.
>
> **What it is.** One read-only HTTP surface: **finished log sheets** and — for a key the plant
> allows — **finished form filings** (§17), by date range or by id, and — for a key the plant
> allows that too — **the files attached to them** (§9). `GET` only, JSON only — with one write:
> a system that received a **request from a button** may report what became of it (§18) —
> authenticated by an API key on its own filter chain — no user account, no session, no OAuth.
>
> For the reasoning behind the design (why a separate filter chain, why only finished sheets, why
> the window is half-open) see [security.md §7](security.md), [log-sheets.md §7](log-sheets.md)
> and the Javadoc on `IntegrationLogSheetQuery`. This file is the contract; those are the
> arguments.

---

## Contents

1. [At a glance](#1-at-a-glance)
2. [What a log sheet is](#2-what-a-log-sheet-is)
3. [Your key](#3-your-key)
4. [Conventions](#4-conventions)
5. [`GET /log-sheets` — the list](#5-get-log-sheets--the-list)
6. [Choosing which rounds you receive](#6-choosing-which-rounds-you-receive)
7. [`GET /log-sheets/{id}` — the detail](#7-get-log-sheetsid--the-detail)
8. [Values, by field type](#8-values-by-field-type)
9. [Attachments — metadata, and downloading the files](#9-attachments--metadata-and-downloading-the-files)
10. [Errors](#10-errors)
11. [Recipes](#11-recipes)
12. [Four things that will catch you out](#12-four-things-that-will-catch-you-out)
13. [Limits and etiquette](#13-limits-and-etiquette)
14. [What this API will not do](#14-what-this-api-will-not-do)
15. [Compatibility promise](#15-compatibility-promise)
16. [Go-live checklist](#16-go-live-checklist)
17. [Form filings — `GET /form-submissions`](#17-form-filings--get-form-submissions)
18. [Reporting a request's status — `POST /need-requests/{id}/status`](#18-reporting-a-requests-status--post-need-requestsidstatus)

---

## 1. At a glance

| | |
|---|---|
| Base path | `/integration/v1` |
| Authentication | `X-API-Key: lsk_<keyId>_<secret>` header, on every request |
| Methods | `GET` only |
| Content type | `application/json; charset=UTF-8` — except a downloaded file, which is the file's own type (§9) |
| Language | Field names and error codes are English. **Data is Persian** — labels, names, units and free text are the plant's own, in Persian, UTF-8 |
| Timestamps | ISO-8601 in **UTC**, e.g. `2026-08-19T07:12:33Z` |
| Paging | `page` (zero-based) + `size`; `size` defaults to 50 and is capped (200 as shipped) |
| Ordering | By completion instant ascending, then by id — stable across pages |
| Rate limit | None on JSON requests, but **every request is logged and attributed to your key**; file downloads are limited to a few at once per key (§9.4) |

```bash
curl -s -H "X-API-Key: lsk_a1b2c3_d4e5f6" \
  "https://plant.example/integration/v1/log-sheets?from=2026-08-01&to=2026-09-01"
```

Six endpoints, and that is the whole API:

| Method | Path | Returns |
|---|---|---|
| `GET` | `/integration/v1/log-sheets` | one page of finished log sheets |
| `GET` | `/integration/v1/log-sheets/{id}` | one finished log sheet, in full |
| `GET` | `/integration/v1/log-sheets/{id}/attachments/{attachmentId}/content` | one file of that log sheet — only for a key allowed attachment files ([§9](#9-attachments--metadata-and-downloading-the-files)) |
| `GET` | `/integration/v1/form-submissions` | one page of finished form filings — only for a key allowed forms ([§17](#17-form-filings--get-form-submissions)) |
| `GET` | `/integration/v1/form-submissions/{id}` | one finished form filing, in full |
| `GET` | `/integration/v1/form-submissions/{id}/attachments/{attachmentId}/content` | one file of that filing — for a key allowed forms **and** attachment files |

You never build the two file paths yourself: every attachment in a detail carries its own
`contentPath`.

---

## 2. What a log sheet is

A **log sheet** is one round of recorded work with a deadline and somebody responsible for it.
Two quite different things wear that name, and which one you want decides how you call this API.

**An equipment round.** A template says "every pump in Unit 01, daily". The system raises a sheet
carrying **one row per asset** — a pump, a valve, a compressor — and the operator walks the plant
with a tablet, identifies each asset (by NFC tag or QR code), and records that asset's
parameters: temperature, pressure, a photograph, a voice note.

**A questions-only round.** The same machinery with no equipment in it: a shift handover, an area
inspection, a safety patrol, a questionnaire. It has no asset rows at all; its content is a set
of questions belonging to the round itself.

A round may also be **both** — assets *and* its own round-level questions.

The vocabulary you will meet in the JSON:

| Term | What it is |
|---|---|
| **Template** | The recurring definition a round is raised from. A round may have none (a one-off "custom" sheet), in which case `templateId` is null and `templateName` still describes it |
| **Operational unit** | The organisational unit **responsible** for the round. This is the first thing most consumers filter on |
| **Asset** | One piece of equipment at a functional position, with a plant asset code and usually an NFC tag id |
| **Asset class** | The kind of equipment — pump, valve, motor. **The class owns the parameter definitions**, which is why rounds are naturally filtered by class |
| **Field / parameter** | One question: a key, a Persian label, a data type, sometimes a unit of measure |
| **Entry** | One asset's row on one round: that asset's identity plus the values recorded against it |
| **Sheet form** | The round's own questions and answers, asked once for the whole round rather than per asset |
| **Severity** | The result of checking a reading against its configured ranges: `OK`, `WARNING`, `DANGER`. This is usually the field an external maintenance system acts on |

**Only finished rounds leave through this API.** A round still being walked is half-recorded work
— its values are whatever the operator has typed so far, some of its assets may be untouched, and
its status will change with no event you can observe. Asking for an in-flight status is a **400**,
not an empty page.

| Status | Meaning |
|---|---|
| `SUBMITTED` | Completed by the operator and received by the server |
| `APPROVED` | Completed **and** reviewed by a supervisor. More trustworthy than `SUBMITTED`, not a different outcome |
| `VOIDED` | Completed, then **invalidated**. The readings are not to be trusted — see [§12](#12-four-things-that-will-catch-you-out) |
| `EXPIRED` | The deadline passed with nothing recorded |
| `CANCELLED` | Called off before it was done |

`PENDING`, `ASSIGNED` and `IN_PROGRESS` exist in the plant and are never returned here.

---

## 3. Your key

A plant administrator issues the key from the admin panel, one live key per client system.

* The format is `lsk_<keyId>_<secret>`. **It is shown once.** Only a hash is stored, so a lost key
  cannot be recovered — it is revoked and replaced.
* Send it as `X-API-Key` on every request. Never in a query string, never in a URL you log, and
  never from a browser: the key is a server-to-server credential and this API sends no CORS
  headers, so a page cannot call it anyway.
* Keys may carry an expiry date. **An expired key cannot be extended** — the plant revokes it and
  issues a new one, which is a new secret. Plan for rotation: read the key from configuration or
  a secret store, not from source.

**A key may be limited to part of the plant.** When the plant issues it — or later, with effect on
your very next request — a key can be limited to some **log-sheet categories** (only rounds frozen
into one of those categories; a round with no category is then outside it) and/or to some
**finished statuses**. A limited key never sees anything outside its scope:

* asking for a **status** outside it by name is a **`403 forbidden`** naming the statuses it may
  read — the five statuses are a public list, so saying so reveals nothing;
* asking for a **category** outside it is not an error — it simply matches nothing, so a key cannot
  probe which categories the plant has;
* the detail of a round outside it is a **`404`**, exactly like one that does not exist;
* with no `statuses` parameter, a status-limited key reads the completed statuses it may read
  (`SUBMITTED`, `APPROVED`), or — if it may read neither, as a key issued only for voided rounds
  — everything it may read.

Ask the plant what your key's scope is; nothing in a response states it.

**Form filings are a separate grant** ([§17.2](#172-your-keys-access-to-forms)): a key reads none
until the plant allows all forms or a list of them, whatever its log-sheet scope.

**Attachment files are a third grant** ([§9.2](#92-your-keys-access-to-files)): every key sees that
an attachment exists and what it is, but only a key the plant allowed to download attachments
receives the bytes. It never widens the two scopes above.

**Every rejection is the same `401`.** Missing, malformed, unknown, wrong secret, disabled,
revoked, expired — one answer:

```json
{ "error": "unauthorized",
  "message": "A valid, active API key is required. Send it in the X-API-Key header." }
```

That is deliberate, and it affects how you debug: the API will not tell you *which* of those
happened. The plant can — every request, accepted or refused, is recorded against the key with
its path, query string, outcome, row count, duration, IP and user agent, and an administrator can
read it on the key's own page. **When something is wrong with your key, ask them to look; they can
see what you cannot.**

Two consequences worth stating plainly:

* Your query strings are visible to the plant. They contain no secret (the key is a header,
  structurally unable to appear there) but they do show what you are pulling and how often.
* A burst of `401`s from your address looks exactly like somebody guessing keys. If you are
  rotating or testing, tell them first.

---

## 4. Conventions

**Timestamps.** Every instant is ISO-8601 UTC with a `Z` — `2026-08-19T07:12:33Z`. Convert to the
plant's local zone for display if you must; the wire is always UTC.

**Ids.** `id` values are stable database identities and are safe to store as your correlation key.
People are **not** identified by id: a person is `{ username, fullName, personnelCode }`, and
`personnelCode` is the plant's own identifier for that human — the field your HR or ERP system
already holds, and the correct one to join on.

**Nulls are information.** A parameter the operator left blank is published as `value: null`
rather than omitted, because "nobody answered this" is a fact an inspection record has to carry.
Treat a present-but-null value and an absent key as different things; this API only produces the
first.

**The date range is half-open: `[from, to)`.** `from` is inclusive, `to` is exclusive. So
`from=2026-08-01&to=2026-09-01` is exactly August, and yesterday's `to` can be reused verbatim as
today's `from` with no overlap and no gap. That property is the reason the API is shaped this way,
and it is what makes incremental pulls safe.

**Accepted date formats** for `from` and `to`:

| Format | Example | Interpreted as |
|---|---|---|
| ISO instant | `2026-08-01T00:00:00Z` | exactly that instant — **prefer this** |
| ISO with offset | `2026-08-01T00:00:00+03:30` | exactly that instant |
| Local date-time | `2026-08-01T00:00:00` | that wall-clock time in the plant zone |
| Date | `2026-08-01` | midnight in the plant zone |

The plant zone is server configuration (`Asia/Tehran` as shipped). The last two formats depend on
it, which is why the first two are preferred: they mean the same thing wherever either side runs.

**Versioning.** The version is in the path (`/v1`). A breaking change gets a new path; see
[§15](#15-compatibility-promise) for what counts as breaking.

---

## 5. `GET /log-sheets` — the list

Finished log sheets whose completion instant falls in `[from, to)`, one page at a time, with
enough on each row to decide whether to fetch the detail.

### Parameters

| Parameter | Required | Takes | Default |
|---|---|---|---|
| `from` | **yes** | one date-time | — |
| `to` | **yes** | one date-time | — |
| `window` | no | `COMPLETED` / `APPROVED` / `UPDATED`: which instant of a round the range is on (since V91, below) | `COMPLETED` |
| `statuses` | no | list of `SUBMITTED` `APPROVED` `VOIDED` `EXPIRED` `CANCELLED` | `SUBMITTED,APPROVED`; with `window=UPDATED` all five |
| `unitId` | no | list of ids | every unit |
| `templateId` | no | list of ids | every template, including the custom sheets that have none |
| `assets` | no | `WITH` / `WITHOUT` / `ANY` | `ANY` |
| `classId` | no | list of ids | any class |
| `assetId` | no | list of ids | any asset |
| `scanMode` | no | list of `NFC` `QR` `NFC_OR_QR` `NONE` | any mode |
| `origin` | no | `SCHEDULED` / `MANUAL` | either |
| `severity` | no | list of `OK` `WARNING` `DANGER` | any |
| `category` | no | list of category **codes**, case-insensitive | every round, uncategorised ones included |
| `page` | no | integer, zero-based | `0` |
| `size` | no | integer | `50`, capped at `200` |

**Every list-valued parameter takes one value or several, separated by commas.** `unitId=3` and
`unitId=3,4,5` are both valid; names are case-insensitive; a trailing comma is ignored. At most
**100** values in one parameter.

**All filters combine with AND.** Within one parameter the values are OR: `scanMode=NFC,QR` is
"either mode", and adding `severity=DANGER` narrows that to "either mode **and** something was
flagged".

### Which rows come back

Three rules decide the window, and all three matter:

1. **Only finished statuses**, whatever you ask for. Requesting `IN_PROGRESS` is a 400.
2. **The default is `SUBMITTED,APPROVED`** — completed rounds. Approval is a review step on top of
   completion, so an approved round belongs in "completed"; leaving it out would mean every
   consumer silently stopped receiving rounds the day the plant switched approval on. Voided,
   expired and cancelled rounds must be asked for **by name**, so that nobody imports invalidated
   readings by accident.
3. **Which timestamp the window matches depends on the status**, because "when did this finish" is
   a different column per outcome:

   | Status | Matched on |
   |---|---|
   | `SUBMITTED`, `APPROVED`, `VOIDED` | the operator's completion instant |
   | `EXPIRED` | the instant the deadline passed |
   | `CANCELLED` | the instant it was called off |

   Every row echoes the instant that matched as **`finalizedAt`**, so you never have to reproduce
   that rule. Order it, compare it, store it — it is the one timestamp that is always populated
   and, in the default window, always the one the filter used.

**The other two windows (since V91).** A round changes after it was finished: it is approved, corrected, voided or opened again.

| `window` | The range is on | Use it for |
|---|---|---|
| `COMPLETED` | `finalizedAt`, as above | reports about when the work was done |
| `APPROVED` | `approvedAt`, the approval that stands | importing a round once it is approved |
| `UPDATED` | `changedAt`, the last change of anything published here | keeping a copy equal to the plant |

`UPDATED` also has a row for a round that **was finished and is open again**: `status` is `REOPENED`, and the row says only which round it is, its template, unit and
category, and `changedAt`. Everything else is null or `0`, and its detail answers 404 until it is finished again. Withdraw what you imported of it. Four rules:

- `REOPENED` is not a value of `statuses`; such a round appears whatever you ask for, if your key may read the status it had before.
- With a narrow `statuses`, a round that leaves it is not reported. Leave `statuses` out when you keep a copy.
- `severity`, and the other filters, judge the round as it is now.
- Rounds reopened before V91 was installed are not reported.

### Ordering and paging

Rows are ordered by the instant of the window (`finalizedAt`, `approvedAt` or `changedAt`) ascending, then by `id` ascending. The tie-break is not
decoration: two rounds can finish in the same millisecond, and without it a page boundary could
repeat or skip a row.

Ascending is deliberate — it is what an incremental pull needs. For "the most recent", narrow the
window instead of reversing the order (`from` = an hour ago).

**Page with `after`, not with `page` (since V92).** Every page that is not the last carries `next`, an opaque text. Send it back unchanged as
`after`, with the same filters and window, to get the rows behind the last one you read. A page number counts from the start each time, so a
round that leaves the window while you read moves the rest forward by one, and the first row of your next page is never seen. `next` names a
place in the order and does not move.

- `next` is `null` on the last page; `hasNext` says the same.
- With `after`, `page` is not accepted with any value but 0, and `totalElements` and `totalPages` count what is left from there on.
- Do not read or build the text, and do not keep it after a changed filter: one that does not fit is a **400**.
- `page` keeps working as before.

`size` is clamped rather than refused, and **the response echoes the size actually applied**, so
asking for 100000 and receiving `"size": 200` is how you learn the cap exists. Both numbers are
per-installation configuration; read them off the response rather than hard-coding them.

### Response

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
      "category": { "code": "SAFETY", "name": "چک‌لیست ایمنی" },
      "unit": { "id": 3, "code": "OP-UNIT-01", "name": "واحد عملیاتی 01" },
      "dueAt": "2026-08-14T14:13:34.374Z",
      "completedAt": "2026-08-14T14:06:04.467Z",
      "submittedAt": "2026-08-14T14:06:04.467Z",
      "finalizedAt": "2026-08-14T14:06:04.467Z",
      "changedAt": "2026-08-14T14:06:04.467Z",
      "approvedAt": null,
      "approvedBy": null,
      "assignedTo": { "username": "a.saljooghi", "fullName": "احمد سلجوقی", "personnelCode": "4996" },
      "completedBy": { "username": "a.saljooghi", "fullName": "احمد سلجوقی", "personnelCode": "4996" },
      "operatorName": "احمد سلجوقی",
      "assetCount": 47,
      "attachmentCount": 2
    }
  ],
  "page": 0,
  "size": 50,
  "totalElements": 15,
  "totalPages": 1,
  "hasNext": false,
  "next": null
}
```

| Field | Notes |
|---|---|
| `id` | What the detail endpoint takes. Stable |
| `templateId` / `templateName` | `templateId` is null for a custom, template-less round; the name still describes it |
| `scopeSummary` | Free text describing what the round covered. For humans, not for parsing |
| `status` | One of the five finished statuses; with `window=UPDATED` also `REOPENED` |
| `origin` | `SCHEDULED` (raised by the scheduler) or `MANUAL` (raised by a person) |
| `scanMode` | How this round was required to identify its assets — **frozen when the round was raised**, so a template changed later does not rewrite history. `NFC`, `QR`, `NFC_OR_QR` or `NONE`. Every round raised before the setting existed answers `NFC`, which is what it was |
| `unit` | The responsible operational unit. `code` is what an ERP joins on |
| `dueAt` | The deadline, if the round had one |
| `completedAt` | When the operator finished. **Device time** — it may precede `submittedAt`, and on a round finished offline it may precede it by days. Never more than a few minutes **after** the server received the round (see [§12](#12-four-things-that-will-catch-you-out), point 2) |
| `submittedAt` | When the server received it |
| `finalizedAt` | The instant the round ended. What the default window matches on. Null only on a `REOPENED` row |
| `changedAt` | The last change of anything published here, a late file included. What `window=UPDATED` matches on |
| `approvedAt` / `approvedBy` | When a supervisor accepted the round, and who. Null if nobody has. **Not the same instant as the window** — see [§12](#12-four-things-that-will-catch-you-out) |
| `assignedTo` | Who the round was assigned to, if anyone |
| `completedBy` | Who completed it. Null for an unattended expiry |
| `operatorName` | Free-text operator name captured on the device, when present |
| `assetCount` | Asset rows in the detail. **Zero is meaningful**: a questions-only round. One row exists per asset the round covered whether or not the operator reached it, so this is the size of the round, not the work done |
| `attachmentCount` | The photos and voice notes the detail shows. Since V92 it is equal to them: a file no reading of the round names is counted in neither |

Page envelope: `items`, `page`, `size`, `totalElements`, `totalPages`, `hasNext`, and since V92 `next`. Loop until `next` is
`null` and you need no arithmetic.

**Nothing internal appears here.** Sync bookkeeping, draft state, supervisor notes, the frozen
schema and every internal user id are deliberately absent; the schema is published properly by
the detail endpoint instead.

---

## 6. Choosing which rounds you receive

This is the section worth reading twice, because the default — every finished round in the window
— is almost never what a given consumer wants.

### `assets` — equipment rounds or questionnaires

| Value | Returns |
|---|---|
| `WITH` | only rounds carrying at least one asset |
| `WITHOUT` | only rounds carrying none: the questions-only rounds |
| `ANY` *(default)* | both |

Judged on the round's **own asset rows**, not on what its template intended — which is both the
simpler question and the truthful one, since a custom round has no template at all.

`assets=WITHOUT` is how you subscribe to questionnaires, handovers and patrols. `assets=WITH` is
how an equipment-facing system stops receiving them.

### `classId` — by kind of equipment

Matches a round that covered **at least one** asset of one of the named classes, taken from the
class frozen onto the asset row when the round was raised. `classId=4,9` is "pump rounds or valve
rounds".

Note what it does *not* mean: a round that covered pumps **and** valves matches `classId=<pump>`,
and the detail will still contain the valves. Filter the rows yourself if you want only one
class's readings out of a mixed round — every asset row carries `asset.className`.

### `assetId` — one machine's history

Matches a round that covered at least one of the named assets. This is the "everything ever
recorded about compressor K-101" query, bounded by the date window.

### `severity` — the rounds somebody should look at

Matches a round where **at least one asset** recorded one of the named severities.
`severity=WARNING,DANGER` is "rounds with a problem", and it is the single most useful filter for
a maintenance system.

It is an exact set, not a floor: `severity=OK` means "something was read and it was within range",
**not** "no restriction".

An asset nobody reached has no severity at all, so:

* a round whose assets were all missed matches **no** `severity` value, while it does match
  `assets=WITH`;
* a questions-only round can never match `severity`, because severity is recorded against assets.

### `scanMode` — how the round was walked

The mode frozen onto the round: `NFC`, `QR`, `NFC_OR_QR` or `NONE`. Useful mostly for data quality
— it is the only thing that makes `entrySource` on the detail interpretable. A round in `QR` mode
cannot produce an `PWA_NFC` reading, and a `PWA_MANUAL` reading on a round that was *meant* to be
scanned is a different fact from the same value on a round where nothing was ever meant to be
scanned.

### `origin`, `unitId`, `templateId`

`origin=SCHEDULED` is the routine programme; `origin=MANUAL` is what somebody raised by hand.
`unitId` and `templateId` take lists and are the cheapest filters there are.

### `category` — what kind of work

`category=SAFETY,PATROL` returns rounds frozen into either category — the `category.code` each
summary carries, which never changes once the plant creates it. **The category is the one the
round was raised under**: moving a template to another category later does not move its past
rounds, so a feed filtered by category is stable over time. A round with no category has
`"category": null` and matches no `category` filter. A malformed code (anything but letters,
digits, `-` and `_`, up to 50) is a 400; a well-formed code that names no category answers an
empty page, like an unknown id.

### Combinations that are refused

`assets=WITHOUT` with `classId`, `assetId` or `severity` is a **400**. Each of those three selects
rounds by something recorded against an asset, and a round with no assets has nothing to match —
the combination describes nothing. It is refused rather than answered with an empty page because a
poller on an impossible filter sees a permanently quiet feed and concludes the plant has nothing
to report.

### A note on unknown ids

A well-formed id that matches no row is **not** an error: `unitId=99999999` answers an empty page.
That is deliberate — refusing unknown ids would turn every filter into a probe for which units,
templates, classes and assets this plant has. A value that is not a number, or is zero or
negative, **is** refused, because that is a client bug and the empty page it would otherwise
produce looks exactly like a quiet plant.

---

## 7. `GET /log-sheets/{id}` — the detail

One finished round in full: the header, the parameter schema frozen when it was raised, every
asset row with its values, and the round's own questions if it had any.

```bash
curl -H "X-API-Key: lsk_a1b2c3_d4e5f6" \
  https://plant.example/integration/v1/log-sheets/3
```

```json
{
  "summary": { "id": 3, "status": "SUBMITTED", "scanMode": "NFC", "…": "exactly the list row" },
  "fields": [
    { "key": "temp", "label": "دما", "dataType": "number", "unit": "°C",
      "required": false, "classId": 1, "order": 1 }
  ],
  "assets": [
    {
      "asset": {
        "id": 1, "code": "ASET-PK-0102-P2", "name": "Corrosion Inhibitor Hand Pump",
        "className": "Pump", "subFunctionCode": "PK-0102-P2",
        "subFunctionTag": "PK-0102-P2", "nfcTagId": "PK-0102-P2"
      },
      "values": [
        { "key": "temp", "label": "دما", "unit": "°C", "dataType": "number",
          "value": 72.5, "attachments": [] },
        { "key": "pressure", "label": "فشار", "unit": "bar", "dataType": "number",
          "value": null, "attachments": [] },
        { "key": "photo", "label": "عکس", "unit": null, "dataType": "image",
          "value": null,
          "attachments": [
            { "id": "b94ecdd6-…", "kind": "IMAGE", "mimeType": "image/jpeg",
              "sizeBytes": 20481, "width": 1280, "height": 960,
              "durationMs": null, "capturedAt": "2026-08-14T14:08:00.230Z",
              "sha256": "9f2c…e41a",
              "contentPath": "/integration/v1/log-sheets/1201/attachments/b94ecdd6-…/content" }
          ] }
      ],
      "maxSeverity": "WARNING",
      "breachedFields": ["temp"],
      "filledAt": "2026-08-14T14:05:11.023Z",
      "filledBy": { "username": "a.saljooghi", "fullName": "احمد سلجوقی", "personnelCode": "4996" },
      "entrySource": "PWA_NFC"
    }
  ],
  "sheetForm": null,
  "expiredAt": null,
  "cancelledAt": null
}
```

### `summary`

Byte-for-byte the shape the list returns, so one type in your code serves both endpoints.

### `fields` — the frozen schema

The parameter definitions **as they stood when the round was raised**. Published for two reasons:
you can label and unit-annotate the values without holding a copy of the plant's field catalogue,
and a definition edited afterwards cannot retroactively change what a historical reading appears
to mean.

| Field | Notes |
|---|---|
| `key` | The identifier the values are keyed by. Unique within a class |
| `label` | Persian display label |
| `dataType` | See [§8](#8-values-by-field-type) |
| `unit` | Unit of measure, when the parameter has one |
| `required` | Whether the operator had to answer it |
| `classId` | The asset class this parameter belongs to — **a round may span several classes** |
| `order` | Display order within its class |

A round covering pumps and valves carries both classes' definitions in one list. Each asset row's
`values` is already narrowed to that asset's own class, so you rarely need `classId` yourself.

### `assets` — one row per asset

In the order the round carries them.

| Field | Notes |
|---|---|
| `asset.id` | Row id of the asset — what `assetId` on the list takes |
| `asset.code` | The plant asset code |
| `asset.name` | **The name frozen on the row**, not today's name on the asset. A round is a record of what was inspected; renaming equipment afterwards must not rewrite history |
| `asset.className` | The class name, for labelling |
| `asset.subFunctionCode` / `subFunctionTag` | The functional position the asset sits at |
| `asset.nfcTagId` | The tag id of that position. A QR code on the same position carries this same value — one identifier, two ways to read it |
| `values` | One row per parameter of this asset's class, in schema order |
| `maxSeverity` | Worst severity across this asset's values: `OK`, `WARNING`, `DANGER`. **Null means nothing was evaluated** — this asset was not read |
| `breachedFields` | The keys that breached, most severe first |
| `readingRejectedAt` | Since V87: server time at which a supervisor rejected this asset's reading; absent otherwise. The asset then has no values, like one nobody read. It goes away when a new reading stands |
| `filledAt` | Device time of the last edit to this asset's values |
| `filledBy` | Who recorded them |
| `entrySource` | How the asset was reached: `PWA_NFC` (tag scanned), `PWA_QR` (QR scanned), `PWA_MANUAL` (picked by hand on the tablet), `WEB` (typed in the panel). Reported by the client, not witnessed by the server — it is a record of what the operator did, not a credential |

`PWA_NFC` and `PWA_QR` are separate values on purpose: a chip read can be checked against a
hardware serial and a QR read cannot, so a report that merged them would overstate what half its
rows prove. The chip's hardware serial itself is never published — it is an anti-cloning control,
and a published control is not one.

### `sheetForm` — the round's own questions

Present when the round asked anything of itself, and **absent (`null`) otherwise**, which is most
rounds. Its own component rather than keys spliced into every asset row, for two reasons that are
both about you: a round-level answer repeated against forty assets is forty copies of one fact,
and the person who answered the round's questions is not necessarily the one who read a given
gauge.

```json
"sheetForm": {
  "fields": [ { "key": "shift", "label": "شیفت", "dataType": "text",
                "unit": null, "required": true, "classId": null, "order": 1 } ],
  "values": [ { "key": "shift", "label": "شیفت", "unit": null,
                "dataType": "text", "value": "شب", "attachments": [] } ],
  "filledAt": "2026-08-14T14:02:00.000Z",
  "filledBy": { "username": "a.saljooghi", "fullName": "احمد سلجوقی", "personnelCode": "4996" },
  "source": "MOBILE"
}
```

`fields` and `values` are the same shapes as the per-asset side — one question is one question,
whatever owns it — and `classId` is always null, because a round-level question belongs to no
asset class. `source` is `WEB` or `MOBILE`.

A questions-only round therefore has `assets: []`, `assetCount: 0` and all of its content in
`sheetForm`. **A consumer that only reads `assets` will read such a round as empty.**

### `expiredAt` / `cancelledAt`

Populated for exactly those outcomes, null otherwise. (`finalizedAt` on the summary already holds
whichever instant applies, so you rarely need these.)

### 404

An id that does not exist and an id whose round is **not finished** answer the same `404`, and the
two are deliberately indistinguishable: telling a caller "that round exists but you may not see it
yet" turns the endpoint into a probe for which ids are live work.

---

## 8. Values, by field type

`value` is the reading **as it was stored** — a number stays a number, a boolean stays a boolean.
It is `null` for a parameter nobody answered, and `null` for an attachment-typed parameter, whose
content is described by `attachments` instead.

| `dataType` | `value` on the wire | Notes |
|---|---|---|
| `number` | JSON number | May be integer or fractional. This is the type `severity` is evaluated on |
| `text` | string | |
| `textarea` | string | Long free text |
| `select` | string | One of the configured options — or, on a field the plant allows it on, an answer the operator typed. Do not reject a value that is not in `fields[].options` |
| `multiselect` | array of strings | The chosen options, with the same allowance |
| `checkbox` | boolean | A value stored by an older client may arrive as `"true"` / `"false"` / `"1"` / `"0"` — accept both |
| `location` | object | `{ "type": "location", "lat": 35.6892, "lng": 51.3890, "accuracy": 12.5, "capturedAt": 1786105032313 }`. `accuracy` is metres and `capturedAt` is epoch milliseconds — the one place on this surface that is not ISO-8601, because it is a stored value rather than a field of the contract. Judge a coordinate by its accuracy: in a plant a phone fix can be tens of metres out, which is the difference between "at the pump" and "at the next pump" |
| `datetime` | object | `{ "type": "datetime", "epochMs": 1732420200000 }`. A calendar instant the operator picked (Jalali on the panel and the tablet). `epochMs` is UTC milliseconds; display in Asia/Tehran. Branch on `type`, never on a bare number — a bare epoch would look like any other reading |
| `image`, `audio`, `video` | always `null` | See `attachments` |
| `signature` | object | `{ "signedBy": { "username", "fullName", "personnelCode" }, "signedAt": "…Z", "scope": "FORM", "state": "VALID" }`. The drawing is an image in `attachments`. `scope` says what the signature vouches for — `FORM` (the other answers of the same form), `ROUND` (a round-level question: the round's answers **and every asset's readings**), `NONE` (who and when only). `state` is judged when you read it: `VALID`, `STALE` (an answer it covers changed after signing — the signature predates the change), `NOT_BOUND` (scope `NONE`), `UNVERIFIED`. Branch on `state`, never on the absence of a warning |
| `lookup` | object | A choice from a reference list (personnel, contractors): `{ "code": "1001", "label": "علی رضایی", "state": "ACTIVE" }`. **Group and join by `code`** — it never changes and is never reused; `label` is the name **as it read when the answer was given**, and stays so after the item is renamed. `state` is the server's verdict at entry: `ACTIVE`, `INACTIVE` (the item had been retired — the answer was accepted, typically from a tablet that filled the round offline before the retirement) or `UNKNOWN` (no item had that code — typed by hand; `label` is then whatever the operator gave, unverified). Neither of the last two is an error; treat them as answers worth a second look. New values may appear |
| `lookupmulti` | array of objects | The same object per choice, in the order chosen |
| `calculated` | object | A value the **server** computed from other number parameters of the same asset, round or filing, and constants (since 2026-12-17): `{ "type": "calculated", "value": "0.85", "state": "OK", "formulaHash": "sha256:…" }`. `value` is a **decimal string** with exactly the field's decimals — parse it as a decimal, never as a float. When it could not be computed: `{ "type": "calculated", "state": "UNAVAILABLE", "reason": "MISSING_OPERAND", … }`, `reason` one of `MISSING_OPERAND` (an input unanswered — not zero), `INVALID_OPERAND`, `DIVIDE_BY_ZERO`, `OVERFLOW`. `severity` is judged on `value` like a `number`; an unavailable value is `OK`. The formula is in `fields[].validation.calculation`, for reading only: `{v: 1, op, scale, operands}`, or since 2026-12-31 `{v: 2, op: "grouped", scale, expr}` when it holds an operation inside another. Do not compute it yourself; `value` is the result. `formulaHash` changes when it does |

**Be tolerant of an unknown `dataType`.** The plant can add field types; render an unrecognised one
as text rather than failing. The server does the same.

Two things never to do:

* **Do not key your import on labels.** Labels are Persian display text and are edited freely.
  `key` is the identity.
* **Do not assume a key means the same thing across classes.** `ampere` on a pump class and
  `ampere` on a sub-class are two definitions; the `classId` on the field says which is which, and
  each asset row's values are already narrowed to its own class.

---

## 9. Attachments — metadata, and downloading the files

A photograph, a voice note, a video or a signature's drawing is an **attachment**. Every detail
response announces each one with its metadata; the bytes are a separate request, to the
`contentPath` the metadata gives, and only for a key allowed to download them.

### 9.1 What the detail says about each attachment

Wherever a value holds files — a photo field, a voice note, a signature's drawing, a photo in a row
of a form's line group — its `attachments` lists them:

```json
{ "id": "b94ecdd6-3f0a-4c1e-9a55-0d2f6c1e7a10", "kind": "IMAGE", "mimeType": "image/jpeg",
  "sizeBytes": 20481, "width": 1280, "height": 960,
  "durationMs": null, "capturedAt": "2026-08-14T14:08:00.230Z",
  "sha256": "9f2c…e41a",
  "contentPath": "/integration/v1/log-sheets/1201/attachments/b94ecdd6-3f0a-4c1e-9a55-0d2f6c1e7a10/content" }
```

| Field | Notes |
|---|---|
| `id` | Stable identifier; never reused |
| `kind` | `IMAGE`, `AUDIO` or `VIDEO` (a signature's drawing is an `IMAGE`) |
| `mimeType` | Verified server-side from the file's magic bytes, never from the uploader's claim — and the `Content-Type` the download will carry |
| `sizeBytes` | Size of the file |
| `width` / `height` | Pixels, for an image or video |
| `durationMs` | Length of an audio or video note |
| `capturedAt` | When it was uploaded |
| `sha256` | Hex SHA-256 of the bytes, computed by the server at upload. Your dedupe key and integrity check, and the download's `ETag`. `null` for an old file stored before the digest was recorded |
| `contentPath` | Where to `GET` the bytes, relative to the server root. Use it as given — do not assemble it |

The metadata is published to **every** key that may read the round or filing, whatever its file
grant, and the shape never depends on the grant — your parser does not change when the plant
switches it on.

**An attachment whose row has since been deleted** is published with its `id` and every other field
— `contentPath` included — `null`. Reported rather than dropped, because silently omitting it would
tell you the operator never took a photograph. Media of a **voided sync** (evidence kept when a
round's submission was discarded) is not on this surface at all, as it is not to any reader of the
live round. Nor is a photo the operator sent with a reading that was **refused and kept** — a late
completion, say — until the round is extended and their re-sent reading names it: no reading of
the round chose it (since 2026-12-17). Since V92 the list's `attachmentCount` leaves it out too.

### 9.2 Your key's access to files

The plant ticks «اجازه دریافت فایل پیوست‌ها» ("allow downloading attachment files") on your key's
page. **It is off by default**, and was off for every key issued before it existed. Without it, a
download is `403 forbidden` with the message *"This API key may not download attachments…"* — the
metadata keeps flowing. The grant is read on every request: a withdrawal applies to your very next
download.

It **never widens** what you read. A file is served only through its owner, and only when:

1. the owner is a round or filing **your key may already read in full** — a finished round inside
   your category and status scope, or a submitted, approved or voided filing of a form your key is
   allowed. A filing **reopened for correction** is a draft again: its files are `404` until it is
   submitted again, exactly like its detail;
2. the attachment **belongs to that owner** — the round or filing in the path;
3. the owner's **answers still name it** — the rule by which the detail announces it. A file
   uploaded and then replaced, or never attached to an answer, is not part of the record and is not
   served.

Any of the three failing is the same `404 not_found`, so an id cannot be probed. On the form path, a
key that may read **no form at all** is `403` first, as on the filing endpoints.

### 9.3 Downloading

```
GET /integration/v1/log-sheets/{id}/attachments/{attachmentId}/content
GET /integration/v1/form-submissions/{id}/attachments/{attachmentId}/content
X-API-Key: lsk_…
```

```bash
curl -s -H "X-API-Key: $KEY" -o photo.jpg -D headers.txt \
  "https://plant.example/integration/v1/log-sheets/1201/attachments/b94ecdd6-…/content"
```

A `200` is the file itself, streamed:

| Header | Value |
|---|---|
| `Content-Type` | the verified type — `image/jpeg`, `image/png`, `image/webp`, `audio/webm`, `video/mp4`, … |
| `Content-Length` | the size |
| `Content-Disposition` | `attachment; filename="<attachmentId>.<ext>"` — the name is the id; nothing the operator typed |
| `ETag` | `"<sha256>"` — strong |
| `X-Content-SHA256` | the same digest, without quotes |
| `Accept-Ranges` | `bytes` |
| `Cache-Control` | `no-store, private` — keep your copy in your store, not in a proxy |
| `X-Content-Type-Options` | `nosniff` |

Two optional request headers save the plant's line:

* **`If-None-Match: "<sha256>"`** — you already have this file. Answered `304 Not Modified` with no
  body, from the digest alone. In practice you rarely need it: compare `sha256` from the detail with
  what you stored and do not request the file at all.
* **`Range: bytes=<start>-<end>`** — resume an interrupted download of a large video. Answered
  `206 Partial Content` with `Content-Range`.

**Verify what you received**: the SHA-256 of the body must equal `X-Content-SHA256` (or the
metadata's `sha256`). A mismatch is a broken transfer — discard it and download again.

### 9.4 Limits, and the errors only downloads have

* **A few at a time.** Files stream from the plant's own server over the line the field tablets sync
  on. Each key may have **2** downloads running at once (a plant setting,
  `app.integration.attachments.max-concurrent-per-key`). One more is answered at once with
  `429 too_many_requests` and `Retry-After: 2`; nothing was read. Download sequentially, or with at
  most that many workers, and honour `Retry-After`. JSON requests are never held back by downloads.
* **`404` with the message "…is not available on the server"** — the record names the file but its
  bytes are missing from the plant's store (a disk restored without its files, for instance). It
  will not appear by retrying; tell the plant the id.
* **`503 storage_unavailable`** with `Retry-After: 30` — the plant's file store did not answer. The
  file is not lost: retry later, with backoff.

### 9.5 The recipe

Pull the record, then fetch only the files you do not already have:

```python
detail = get(f"/integration/v1/log-sheets/{sheet_id}")          # or /form-submissions/{id}
for value in all_values(detail):          # assets[].values[], sheetForm.values[], or values[] of a filing
    for a in value["attachments"]:
        if a["contentPath"] is None:      # the row was deleted after the round: nothing to fetch
            continue
        if a["sha256"] and store.has(a["sha256"]):
            continue                      # already have these exact bytes
        r = http_get(a["contentPath"], headers={"X-API-Key": KEY})
        if r.status == 429:
            sleep(int(r.headers["Retry-After"])); retry()
        elif r.status == 503:
            backoff_and_retry_later()
        elif r.status == 200:
            body = r.content
            assert sha256_hex(body) == r.headers["X-Content-SHA256"]
            store.put(a["id"], a["sha256"], a["mimeType"], body)
        # 403: ask the plant for the file grant. 404: not available — record the id, move on.
```

Keep files keyed by `sha256` (or `id`), and store them in your own system: this API is a feed, not
a file server you link users to. A link to `contentPath` in your own UI would need your key in the
browser, which must never happen ([§3](#3-your-key)).

---

## 10. Errors

Always JSON, always English, always these two fields:

```json
{ "error": "invalid_request",
  "message": "'from' is not a valid date-time: '01/08/2026'. Accepted: 2026-08-01T00:00:00Z, …" }
```

**Branch on `error`, log `message`.** The code is part of the contract; the message is prose for
whoever reads your logs and may be reworded.

| HTTP | `error` | When |
|---|---|---|
| 400 | `invalid_request` | A parameter is missing, unparseable, out of range, unknown, or in an impossible combination. The message names the parameter |
| 401 | `unauthorized` | Anything wrong with the key. One answer for every reason ([§3](#3-your-key)) |
| 403 | `forbidden` | The key is valid but limited, and the request names a **status** outside its scope. The message lists what it may read ([§3](#3-your-key)). Also: the key may read no form filing at all and called `/form-submissions` ([§17.2](#172-your-keys-access-to-forms)); or it may not download attachment files and asked for one ([§9.2](#92-your-keys-access-to-files)) |
| 404 | `not_found` | No finished round (or filing) with that id — including an id whose round is still in flight or whose filing is a draft. For a file: not this owner's, not named by its answers, or its bytes missing on the server (§9.4) |
| 409 | `conflict` | Only on `POST /need-requests/{id}/status`: the state you report does not follow the one the request has (§18.3) |
| 429 | `too_many_requests` | A file download while the key already has as many running as the plant allows. Wait `Retry-After` seconds ([§9.4](#94-limits-and-the-errors-only-downloads-have)) |
| 503 | `storage_unavailable` | A file download while the plant's file store is not answering. Retry later; the file is not lost |
| 500 | `internal_error` | Something broke. Never carries exception text, a table name or SQL. Retry with backoff; if it persists, the plant's logs have the detail |

Worth knowing: a 400 is a **client bug you can fix from the message**, and this API prefers one
over a plausible-looking 200. Nothing here coerces a bad value to a default — a dropped filter or
a clamped date is how an integration imports the wrong month for a year and finds out from a
discrepancy in somebody else's report.

Retry policy that matches the server's behaviour:

| Response | Do |
|---|---|
| 200 | proceed |
| 400 | **do not retry** — fix the request |
| 401 | **do not retry in a loop.** Stop, alert, and ask the plant to check the key's usage log |
| 403 | **do not retry** — drop the status you are not given, or ask the plant to widen the key |
| 409 | **do not retry** — read the request's state; it already moved on (§18.3) |
| 404 | treat as "not available"; do not retry the same id on a schedule |
| 429 | wait `Retry-After` seconds, then retry the same download; lower your number of parallel downloads |
| 5xx | retry with exponential backoff and a jitter, and keep your window `from` where it was |

---

## 11. Recipes

### Incremental pull — the shape to copy

Keep one cursor: the `to` you last used. Because the window is half-open, it becomes the next
`from` with no overlap and no gap.

```python
cursor   = load_cursor()                  # ISO-8601 UTC, e.g. 2026-08-19T00:00:00Z
boundary = now_utc_iso()                  # or a few minutes in the past; see below

after = None
while True:
    r = get("/integration/v1/log-sheets", params={     # a None parameter is not sent
        "from": cursor, "to": boundary,
        "statuses": "SUBMITTED,APPROVED",
        "assets": "WITH",
        "size": 200, "after": after,
    })
    for row in r["items"]:
        detail = get(f"/integration/v1/log-sheets/{row['id']}")
        upsert(detail)                    # keyed on row["id"]
    after = r["next"]                     # not a page number: rows may leave the window meanwhile
    if after is None:
        break

save_cursor(boundary)                     # only after the whole window succeeded
```

Three details that make it correct:

* **Advance the cursor only when the whole window has been imported.** On any failure, keep the
  old cursor and the next run re-reads the window; your upsert is keyed on `id`, so re-reading is
  free.
* **Leave a small lag on `boundary`** (a minute or two). A round completed offline arrives later
  than it finished, and `completedAt` — the instant the window matches — is device time. A lag
  does not fix that on its own (see [§12](#12-four-things-that-will-catch-you-out)); it just
  stops you racing the current second.
* **Upsert, never insert.** You will legitimately see the same round again.

### Keeping a copy equal to the plant (since V91)

The same loop with `window=UPDATED`, no `statuses`, and `from` set a few minutes before your cursor: a change is stamped just before it is stored, so the last moments of a
window can still fill.

```python
r = get("/integration/v1/log-sheets", params={
    "window": "UPDATED", "from": minus_minutes(cursor, 5), "to": boundary, "size": 200, "after": after})
for row in r["items"]:
    if row["status"] in ("REOPENED", "VOIDED", "CANCELLED"):
        withdraw(row["id"])
    else:
        replace(get(f"/integration/v1/log-sheets/{row['id']}"))   # a 404 here: opened again meanwhile
```

Replace the whole round by its `id`. A round can change while you page; it then moves to the end of the order and you meet it again, in this pull or the next.
Its old place closes, which is why this loop must use `after`: with page numbers the round behind it would be skipped.

### Rounds with a problem, for a maintenance system

```
GET /integration/v1/log-sheets
    ?from=2026-08-19T00:00:00Z&to=2026-08-20T00:00:00Z
    &statuses=APPROVED
    &severity=WARNING,DANGER
```

Then, per round, the detail's asset rows where `maxSeverity` is not `OK`, and `breachedFields` for
which parameters caused it. `statuses=APPROVED` means you act only on rounds a supervisor has
accepted — frequently the right choice for anything that raises work orders.

### One machine's history

```
GET /integration/v1/log-sheets?from=2026-01-01&to=2027-01-01&assetId=1042&size=200
```

### Questionnaires only

```
GET /integration/v1/log-sheets?from=2026-08-01&to=2026-09-01&assets=WITHOUT
```

Everything you want is in each detail's `sheetForm`.

### Only pump rounds from two units, scheduled ones

```
GET /integration/v1/log-sheets
    ?from=2026-08-01&to=2026-09-01
    &unitId=3,7&classId=4&origin=SCHEDULED&assets=WITH
```

---

## 12. Four things that will catch you out

**1. A round's status changes after its window has passed.** Approval and voiding happen *after*
completion and do **not** move `completedAt`, so a forward-only poller has already walked past a
round by the time a supervisor approves or voids it. It will never see the change. **Since V91 the
answer is [`window=UPDATED`](#keeping-a-copy-equal-to-the-plant-since-v91)**; the re-read below is for a consumer that stays on the
default window.

> **Re-read a trailing window.** Nightly, re-pull the last 30 days with
> `statuses=SUBMITTED,APPROVED,VOIDED` and reconcile: `approvedAt` tells you a review has happened
> since, and a round you imported as `SUBMITTED` that now reads `VOIDED` is a **retraction** —
> whatever you built on those readings has to be withdrawn too. How far back to re-read is a
> question for the plant: it is however long a round may wait for review, plus a margin.

Since V79 the same re-read covers one more case. A supervisor may make a submission the server had refused **the main one**
(«پذیرش به‌عنوان ثبت اصلی»): the readings of a round you already hold change, its `completedAt` and completer may become those of the accepted
submission, even an earlier one, and a round you saw as `EXPIRED` may become `SUBMITTED`. Replace the whole round by its
`id`; do not merge it field by field. Since V87 the same happens to **one asset** of a `SUBMITTED` round: a supervisor may choose another
recorded reading, correct it or reject it. The round's `updatedAt` moves; its `completedAt` does not. Excuses for rounds not done («عذر موجه») are not published: such a round is simply `EXPIRED` here.

**2. `completedAt` is device time.** The tablet works offline; a round finished in a cellar on
Monday may reach the server on Wednesday. It is windowed on when the work was *done*, not when it
arrived, because that is what the record means — which also means a round can appear in a window
you have already imported. The trailing re-read above covers this too. `submittedAt` tells you
when the server received it, if you need the difference.

Two guards narrow how wrong that time can be (since 2026-11-18): the tablet stamps it with the
server's clock as it last measured it, not its own raw clock, and the server refuses a time more
than five minutes into its own future — such a round is recorded at the time the server received
it instead. So `completedAt` can be much **earlier** than the server's receipt (offline work), but
never meaningfully later. A tablet whose clock was set back after its last contact with the server
can still report a time that is too early; nothing outside the tablet can tell that apart from
genuine offline work.

**3. An asset row exists whether or not anybody read it.** A round is raised with one row per asset
in scope and submitted even if some were never reached. So `assetCount` is the size of the round,
not the amount of work done; `maxSeverity: null` and empty `values` mean "not read", not "fine".
If you are computing coverage, count the rows whose `maxSeverity` is non-null.

**4. `OK` does not always mean "inside the band" — a threshold may not have applied.** A parameter
can carry a *state condition*: thresholds that are judged only while another answer on the same
asset says so. «The current must be above the no-load threshold» holds for a running pump and is
meaningless for a stopped one, so on a stopped one the reading is recorded, published, and judged
`OK` — the threshold was **suppressed by design** (ISA-18.2), not satisfied.

> **Do not recompute severity from the values and a threshold list you hold elsewhere.** It was
> true before this existed that `maxSeverity` and `breachedFields` are the authority — they are
> computed against the thresholds *frozen into that round* — and this makes the difference
> visible: your copy of a band would call a 0 A reading a danger on a pump this round knew was
> switched off. Take the published verdict; the values are there for trending.

---

## 13. Limits and etiquette

| Limit | Value |
|---|---|
| Rows per page | `size`, default 50, capped at 200 (per-installation configuration; the response echoes the effective value) |
| Values in one list filter | 100 |
| Requests per minute | not enforced — but see below |
| Response size | bounded by the page cap; only a file download carries bytes, one file per request |
| Parallel file downloads | 2 per key (plant setting); one more is `429` |

There is no rate limiter today. What there is instead is **a complete, attributed usage log**, so
a client that polls every second is both visible and attributable. Practical guidance:

* Poll as often as the plant agrees to, and no more. For most consumers **every few minutes** is
  ample; a round takes an operator an hour to walk.
* One request per window, paged — not one request per round you suspect exists.
* Pull the list, decide, then fetch details only for what you need. The list exists precisely so
  you do not have to fetch 200 details to find the three that matter.
* Use the filters. A narrow query is cheaper for the plant and for you than a wide one you discard
  client-side, and `severity=WARNING,DANGER` does in the database what would otherwise be 200
  detail fetches.
* Send a meaningful `User-Agent`. It is recorded, and it is how the plant tells your nightly
  loader from your test script.

---

## 14. What this API will not do

Stated plainly, so nobody designs around a feature that is not coming without asking first:

* **No writes.** `GET` only. Nothing external can raise, assign, fill, complete, approve or void a
  round through this surface.
* **No in-flight rounds.** See [§2](#2-what-a-log-sheet-is).
* **No file bytes inside JSON, and no bulk archive.** A file is one request to its `contentPath`,
  for a key allowed files ([§9](#9-attachments--metadata-and-downloading-the-files)). No base64, no
  zip of a month, no link that works without your key.
* **No push, no webhooks, no streaming.** You poll.
* **No user authentication.** An API key cannot reach the mobile API or the admin panel, and no
  user account of any role can reach this API. The separation is the design, not a URL convention.
* **No access to anything but finished log sheets and finished form filings.** No asset catalogue
  endpoint, no user directory, no template or form-definition listing. If you need the plant's asset list, that is an export, not this
  API.
* **No cross-origin access.** It sends no CORS headers; call it from a server.

---

## 15. Compatibility promise

Within `/v1`:

* **Fields may be added.** New fields appear on existing objects — `scanMode`, `approvedAt` and
  `sheetForm` all arrived this way. **Ignore unknown fields**; a client that fails on one will
  break on a Tuesday for no reason of its own.
* **New optional parameters may be added**, always defaulting to the behaviour that existed before
  them.
* **New enum values may appear** in `status`, `origin`, `scanMode`, `entrySource`, `dataType` and
  `kind`. Handle an unrecognised value as "something new", not as an error.
* **Nothing published is removed or renamed**, and no field's meaning changes, without a new path
  version.
* **Defaults will not change under you.** `statuses` defaulting to `SUBMITTED,APPROVED` is part of
  the contract.

What is *not* promised: the exact wording of a `message`, the order of fields in an object, or the
server's configured page sizes and plant zone.

---

## 16. Go-live checklist

- [ ] Key read from configuration or a secret store, not source. Rotation path agreed with the
      plant, including who to contact.
- [ ] `X-API-Key` sent on every request; the key never logged, never in a URL.
- [ ] Timestamps parsed as UTC; display converted explicitly.
- [ ] Cursor logic uses the half-open window, and advances **only after** a window imports
      completely.
- [ ] Imports are upserts keyed on the round `id`.
- [ ] A trailing-window re-read is scheduled, and a round that becomes `VOIDED` withdraws whatever
      was built on it.
- [ ] `size` read back from the response rather than assumed.
- [ ] The paging loop sends `next` back as `after` and ends when it is `null`.
- [ ] Unknown fields, enum values and `dataType`s are tolerated.
- [ ] `value: null` distinguished from "field absent"; `maxSeverity: null` understood as "not
      read".
- [ ] 400 and 401 do not retry in a loop; 5xx backs off.
- [ ] Filters chosen deliberately — `assets`, and `severity` if you only act on exceptions.
- [ ] Poll interval agreed with the plant, and a `User-Agent` that identifies your system.
- [ ] If you take files: the plant has granted it on your key; you skip files whose `sha256` you
      already hold, verify each body against `X-Content-SHA256`, download at most two at once and
      honour `Retry-After` on `429` and `503`.

## 17. Form filings — `GET /form-submissions`

> Added in V68 (2026-12-13). Everything in §3, §4, §10, §13 and §15 applies here unchanged: the same
> key, the same header, the same dates, the same half-open window, the same paging envelope, the
> same error object. Only what differs is written below.

### 17.1 What a form filing is

Besides scheduled rounds, the plant files **ad-hoc forms**: a safety observation, a defect report, a
handover, a permit checklist. Each form is defined in the plant's panel (a `code`, a Persian
`title`, its fields). One **filing** is one person's answers to one form, for one **unit**.

| Status | Means | Published |
|---|---|---|
| `DRAFT` | being written, on a tablet or in the panel — **including a filing reopened for correction** | **never** |
| `SUBMITTED` | finally submitted | yes |
| `APPROVED` | submitted, then approved by a reviewer | yes |
| `VOIDED` | submitted, then voided by a reviewer | only when asked for |

A filing can move back: a reviewer may **reopen** a submitted one for correction (it is a `DRAFT`
again, invisible here) and it is then submitted again, with new answers and a new `submittedAt`.

### 17.2 Your key's access to forms

Form access is **separate** from the log-sheet scope of §3 and is chosen by the plant on the key's
page:

| Access | What the key reads |
|---|---|
| None (**the default**, and every key issued before V68) | no filing. Both endpoints answer **`403 forbidden`** |
| All forms | every form, including one defined after the key was issued |
| Selected forms | only those forms. A form outside the list matches nothing and its filings answer **404** by id |

A key's log-sheet categories and statuses do not apply to forms, and its forms do not apply to log
sheets. A change takes effect on your next request.

### 17.3 `GET /integration/v1/form-submissions`

| Parameter | Required | Meaning |
|---|---|---|
| `from`, `to` | yes | the half-open window `[from, to)`, as in §4 |
| `window` | no | which timestamp the window is on: `SUBMITTED` (default) — when the filing was last finally submitted; `UPDATED` — its last change of any kind (a resubmission, an approval, an unapproval, a void, a restore) |
| `statuses` | no | comma-separated `SUBMITTED`, `APPROVED`, `VOIDED`. Default `SUBMITTED,APPROVED`. `DRAFT` is a **400** |
| `formId` | no | form id(s), comma-separated |
| `formCode` | no | form code(s), comma-separated, case-insensitive. A code that names no form matches nothing |
| `unitId` | no | the filing unit(s) |
| `assetId` | no | filings whose answers name one of these assets in an equipment field — a top-level one, or one inside a line |
| `after`, `page`, `size` | no | as in §5; use `after` (since V92) |

All filters combine with AND; `formId` and `formCode` together mean forms that are in both lists.
Filters only ever narrow your key's access: `formId` of a form outside it is an empty page, never
an error.

**Order:** the window's timestamp ascending, then `id` — stable across pages of a fixed window.

```bash
curl -s -H "X-API-Key: lsk_a1b2c3_d4e5f6" \
  "https://plant.example/integration/v1/form-submissions?from=2026-12-01&to=2026-12-08&formCode=HSE_OBS"
```

Each item:

```json
{
  "id": 8812,
  "status": "APPROVED",
  "form": { "id": 14, "code": "HSE_OBS", "title": "مشاهده ایمنی" },
  "unit": { "id": 3, "code": "PROD1", "name": "تولید ۱" },
  "reportedBy":  { "username": "op.ahmadi", "fullName": "…", "personnelCode": "10552" },
  "lastSavedBy": { "username": "sup.karimi", "fullName": "…", "personnelCode": "10234" },
  "approvedBy":  { "username": "sup.karimi", "fullName": "…", "personnelCode": "10234" },
  "source": "MOBILE",
  "submittedAt": "2026-12-03T06:41:09Z",
  "approvedAt":  "2026-12-03T09:02:51Z",
  "updatedAt":   "2026-12-03T09:02:51Z",
  "observedAt":  "2026-12-03T06:35:00Z",
  "attachmentCount": 2,
  "approvalPolicy": "REQUIRED",
  "verificationNumber": "HW-1403/0012",
  "validFrom":  "2026-12-03T07:00:00Z",
  "validUntil": "2026-12-03T15:00:00Z",
  "followUpUnit": { "id": 7, "code": "MECH", "name": "تعمیرات مکانیک" }
}
```

| Field | Meaning |
|---|---|
| `approvalPolicy` | `NONE`, `OPTIONAL` or `REQUIRED` — the form's policy **as frozen when this filing was submitted** (since V74; `OPTIONAL` for older filings). **A `SUBMITTED` filing with `REQUIRED` is waiting for a supervisor's approval and is not yet accepted**: treat only `APPROVED` as accepted for such a form. It is published while waiting so that a window cannot pass it by before it is approved (§12) — pull again with `window=UPDATED`, the approval moves `updatedAt` |
| `verificationNumber` | the number the filing is looked up by on a tablet (V74), as the filer wrote it — or the filing's id, for a form numbered by id. Unique within its form for ever. `null` when the form is not looked up |
| `validFrom`, `validUntil` | the filing's validity window (V74), from inclusive, until exclusive; `null` when the form has none. Validity is judged by the server at the moment of a lookup; the API publishes the window, not a verdict |
| `followUpUnit` | the unit the filer named to follow the filing up (since V92), when the form lets that unit see the filing; `null` otherwise. `unitId` filters on the filing unit only |
| `submittedAt`, `approvedAt`, `updatedAt` | server time. `approvedAt` and `approvedBy` are null unless `APPROVED` |
| `observedAt` | the time the device recorded for the observation — replaced by the server's time when the device sent none or one in the server's future. Readings taken on the form are dated by it |
| `lastSavedBy` | who last changed the answers; differs from `reportedBy` when a supervisor corrected a reopened filing |
| `source` | `WEB` or `MOBILE` |

### 17.4 `GET /integration/v1/form-submissions/{id}`

```json
{
  "summary": { …the list item… },
  "fields": [
    { "key": "location", "label": "محل", "dataType": "text", "unit": null, "required": true, "order": 10, "columns": [] },
    { "key": "pump", "label": "تجهیز", "dataType": "asset", "unit": null, "required": false, "order": 20, "columns": [] },
    { "key": "items", "label": "اقلام", "dataType": "lines", "unit": null, "required": false, "order": 30,
      "columns": [ { "key": "qty", "label": "تعداد", "dataType": "number", "required": true } ] }
  ],
  "values": [
    { "key": "location", "label": "محل", "unit": null, "dataType": "text", "value": "سالن پمپ", "attachments": [] },
    { "key": "pump", "label": "تجهیز", "unit": null, "dataType": "asset",
      "value": { "assetId": 12011, "code": "P-101", "label": "پمپ تغذیه ۱", "resolution": "RESOLVED" }, "attachments": [] },
    { "key": "items", "label": "اقلام", "unit": null, "dataType": "lines",
      "value": [ { "rowId": "r1", "qty": 2 } ], "attachments": [] }
  ],
  "actions": [
    { "action": "SUBMIT",  "at": "2026-12-03T06:41:09Z", "by": { … }, "source": "MOBILE", "comment": null },
    { "action": "APPROVE", "at": "2026-12-03T09:02:51Z", "by": { … }, "source": "WEB",    "comment": "تأیید شد" }
  ],
  "revisionCount": 0
}
```

* **`fields` are the form as it stood when this filing was frozen**, never today's definition — a
  field renamed or removed later still labels this filing's answer.
* **`values` has one entry per field, in field order**, the same record as a log sheet's value
  (§7, §8): branch on `dataType`; `value: null` is an unanswered field; a photo, voice note or
  video field has `value: null` and its metadata in `attachments` (§9).
* **An `asset` value** is `{assetId, code, label, resolution, …}`; `resolution` is `RESOLVED` once the
  server identified the equipment, and `AWAITING_IDENTIFICATION` while only `rawCode` or `rawTag` is known. Since V92 a supervisor may
  name such equipment later: `updatedAt` moves, the value becomes `RESOLVED` and keeps `rawCode`, and `actions` gains `IDENTIFY_ASSET`.
* **A `unit` value** (since V92) is `{type, unitId, code, name}`, with the name the unit had when the form was filed.
* **A `lines` value** is the list of row objects as stored, each keyed by the field's `columns`
  plus a `rowId`. A line group of an equipment's parameters (`columns` empty) carries
  `parameterKey`, `parameterLabel`, `parameterUnit`, `parameterValue` and `parameterSeverity` per
  row. The metadata of every photo named inside any row is in that value's `attachments`, each with
  its `contentPath` under `/integration/v1/form-submissions/{id}/attachments/…` (§9).
* **`actions`** is the review history, oldest first: `SUBMIT`, `APPROVE`, `UNAPPROVE`, `VOID`,
  `UNVOID`, `REOPEN`, and since 2026-12-31 `EXTERNAL_REQUEST` (a request to another system was made, answered or
  sent again), and since V92 `IDENTIFY_ASSET`. `comment` is the reviewer's own text, if any — typically the reason for a void; for
  `EXTERNAL_REQUEST` and `IDENTIFY_ASSET` it is the panel's Persian line. **Ignore an action you do not know.**
* **`revisionCount`** is how many earlier versions of the answers exist; each reopening that was
  submitted again adds one. The earlier answers themselves are not published.

`404` for an unknown id, for a draft (a reopened filing included), and for a filing of a form outside
your key's access — deliberately indistinguishable.

### 17.5 Pulling incrementally — and the trap

**Use `window=UPDATED`.** A filing's answers and status can change after you first read it:

* it may be **approved**, **unapproved**, **voided** or **restored** — `updatedAt` moves, the
  `submittedAt` window does not;
* it may be **reopened** for correction — while reopened it is a draft and disappears from the list,
  and its detail answers **404**, exactly like an id that never existed; when it is submitted again it
  comes back with new answers, a new `submittedAt` and a new `updatedAt`.

The loop that handles all of it:

1. `GET /form-submissions?window=UPDATED&statuses=SUBMITTED,APPROVED,VOIDED&from=<cursor>&to=<now − 1 min>`,
   every page, each asked for with the `next` of the one before as `after` (§5).
2. Upsert each item by `id`; on `VOIDED`, withdraw whatever you built on it.
3. Move the cursor to the `to` you used — only after every page imported.
4. A filing you hold whose detail answers 404 is being corrected (or has left your key's access):
   mark it «under correction», do not delete it; the next pull brings its new version.

Leave the same small lag on `to` as on log sheets ([§11](#11-recipes)): a filing is stamped with
the server's time when the request that wrote it began, and is visible only once that request
commits, so one finishing at the moment you read can carry a timestamp just behind your `to`.

### 17.6 What it costs the plant

The `SUBMITTED` window, with or without a form, reads a dedicated index; so does `UPDATED`. The
`assetId` filter is not indexed: it is checked on each filing already inside your window and
filters, so keep a window narrow (a day to a week) when you use it, and combine it with `formId`
where you can.

---

## 18. Reporting a request's status — `POST /need-requests/{id}/status`

For a system that **receives** requests from this plant — a CMMS, a warehouse system — through a
button on a maintenance need and, since 2026-12-31, on a form filing, a round, one of its assets or an asset
(«ارتباط با سامانه‌های دیگر»). The path keeps its name for all of them. What such a request looks like, how it
is signed and what your immediate answer means is [outbound-requests.md](outbound-requests.md);
this section is the one thing you may send back **later**: that you accepted it, refused it, or
finished it. It is the only write this API offers.

### 18.1 Your key

The same `X-API-Key` as every other endpoint, with one more switch the plant turns on for it:
«گزارش وضعیت درخواست‌ها». It is off for every key and never implied by a read scope; a key without
it is answered `403 forbidden`. A key that only reports needs no read scope at all. Every call is in
the key's usage log like a read.

### 18.2 The call

```http
POST /integration/v1/need-requests/0b6f3c1e-6a8f-4f0c-9a51-2b6c0d4e7a10/status
X-API-Key: <your key>
Content-Type: application/json

{ "state": "COMPLETED", "externalId": "WO-2026-0412", "url": "https://cmms.example/wo/0412",
  "message": "Bearing replaced" }
```

- `{id}` is the request's id: the `X-Event-Id` header of the request you received (also `id` in the
  standard body). It is a random UUID that only the system it was sent to has seen.
- `state` — required: `ACCEPTED`, `REJECTED` or `COMPLETED`. Anything else is `400`.
- `externalId` (≤ 100 characters), `url` (≤ 500) and `message` (≤ 500) are optional; a value sent
  replaces the stored one, a value left out keeps it. A longer value is refused with `400`.
- A body that is not JSON is `400`.

```json
{ "id": "0b6f3c1e-6a8f-4f0c-9a51-2b6c0d4e7a10", "state": "COMPLETED", "externalId": "WO-2026-0412",
  "url": "https://cmms.example/wo/0412", "message": "Bearing replaced", "changed": true }
```

### 18.3 Which state may follow which

| The request is | You may report |
|---|---|
| `QUEUED`, `SENT`, `FAILED` (no usable answer reached us) | `ACCEPTED`, `REJECTED` or `COMPLETED` |
| `ACCEPTED` | `REJECTED` or `COMPLETED` |
| `REJECTED`, `COMPLETED` | nothing — final |

Reporting the state the request **already has** is `200` with `"changed": false` and writes nothing,
so a retry after a lost answer is safe. Anything else that does not follow is `409 conflict`. An id
that is not a request is `404 not_found`, whether or not it is a well-formed UUID.

### 18.4 What it does — and does not do

It changes the request's state (and number, link or message) and adds one line to the record's
history in the panel, naming your key's client. **It never changes the maintenance need, the form or the
round itself**: a person in the plant does that. It sends nothing back to you.

---

## Related

- **[log-sheets.md](log-sheets.md)** §7 — the same API from the inside, with the lifecycle around it
- **[security.md](security.md)** §7 — the filter chain, the key store, and why there is no permission for this
- **[schema.md](schema.md)** — the tables behind every field above
- **[README.md](../README.md)** — issuing and revoking a key in the admin panel
