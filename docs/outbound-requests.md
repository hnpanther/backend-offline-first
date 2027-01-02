# Requests to other systems — the guide for a receiving system

> **Who this is for.** Whoever writes the adapter on the receiving side: the piece that turns a
> request from this plant into a work order in a CMMS, a requisition in a warehouse system, or
> whatever the button means. It is self-contained and in English; Persian appears only where it is
> the literal text an operator sees.
>
> **What it is.** An administrator can put buttons — «صدور درخواست کار», «درخواست کالا», anything the
> site needs — on a **maintenance need** and, since V89 (2026-12-31), on a **submitted form**, a **round**,
> **one asset of a round** and an **asset**. Each press sends **one HTTP POST** to one registered system.
> This file is that POST's contract, what your answer does, and how to report a later outcome.
> Configuring a button is the panel's page «ارتباط با سامانه‌های دیگر» (`/outbound-actions`, §7.1); the
> tables are [schema.md](schema.md) «Requests to other systems (V71)»; the design and its decisions are
> [roadmap.md](roadmap.md) §66 and §86.

## 1. At a glance

| | |
|---|---|
| Method, content | `POST`, `application/json; charset=utf-8`, UTF-8 JSON |
| When | After a person presses the button and the press commits. Delivery is **at least once** |
| Identity | `X-Event-Id` — a UUID, the request's id. The same on every attempt and every resend. **Deduplicate on it** |
| Authenticity | `X-Webhook-Signature: sha256=<hex>` over `X-Webhook-Timestamp + "." + body`, keyed by the signing secret the plant gave you (§4) |
| Your credential | Whatever the plant configured: none, an API-key header, `Authorization: Bearer …` or `Authorization: Basic …`, plus up to five fixed headers you asked for (§4) |
| Which record | `X-Event-Type` and the envelope's `type` say it: `need.`, `form.`, `round.`, `round-asset.` or `asset.` followed by `action.requested.v1` (§2.1) |
| Body | **Our standard envelope** (§2), **your own keys** filled from a closed list of fields and constants (§3), or **both at the top level of one object** (§3.2, since V72) — the plant chooses per button |
| Your answer | A 2xx, with your number in the body or in a header if you have one (§5) |
| Later | `POST /integration/v1/need-requests/{id}/status` with an integration key (§6) |
| Never | Your answer never closes, starts or changes the maintenance need, the form, the round or the asset. A person does that |
| Where you may listen | Any http(s) address the plant server reaches — a plant LAN address, or the server itself (`http://localhost:5678/…` for an adapter or n8n on the same machine, allowed since 2026-12-14) — except link-local, unspecified and multicast addresses. If the plant set `APP_ALARM_WEBHOOK_ALLOWED_HOSTS`, your host must be on it ([alarms.md](alarms.md) §7) |

**Since V92** a maintenance need may have several owning units: `need.unit` is the first, and only an owning unit can press the button. An answer that names an operational unit
is sent as its **code**; its name is the text beside it, as for a choice.

The body is **built once, when the button is pressed**, and sent byte for byte on every attempt. An
edit of the record, the unit's supervisors or the button afterwards never changes a request already
made; a new press makes a new request with a new id.

## 2. The standard body — `need.action.requested.v1`

CloudEvents-shaped. Every key is always present; a value the plant does not have is `null`.

```json
{
  "specversion": "1.0",
  "id": "0b6f3c1e-6a8f-4f0c-9a51-2b6c0d4e7a10",
  "type": "need.action.requested.v1",
  "source": "logsheet",
  "time": "2026-12-14T06:12:40.512Z",
  "subject": "need/1842",
  "data": {
    "action": { "id": 3, "label": "صدور درخواست کار" },
    "requestedBy": { "username": "s.karimi", "personnelCode": "84512" },
    "need": {
      "id": 1842,
      "type": { "code": "BEARING", "label": "تعویض بیرینگ" },
      "priority": "HIGH",
      "state": "OPEN",
      "description": "صدای غیرعادی یاتاقان سمت کوپلینگ",
      "raisedAt": "2026-12-14T05:58:02.000Z",
      "raisedByPersonnelCode": "84512",
      "unit": {
        "code": "U-UTIL",
        "name": "یوتیلیتی",
        "supervisors": [ { "personnelCode": "70011", "primary": true },
                         { "personnelCode": "70234", "primary": false } ]
      }
    },
    "asset": {
      "id": 5531, "code": "P-101A", "name": "Feed pump A", "nameFa": "پمپ تغذیه A",
      "criticality": "A", "className": "Centrifugal pump",
      "subFunctionCode": "SF-101", "subFunctionTag": "TAG-101", "mainFunctionCode": "MF-10",
      "systemCode": "SYS-1", "locationCode": "L-UTIL-02"
    },
    "source": {
      "kind": "ALARM", "alarmId": 26,
      "parameter": { "key": "bearing_temp", "label": "دمای یاتاقان" },
      "value": "96.5", "unit": "°C", "severity": "DANGER",
      "expectedAction": "اعزام مکانیک"
    },
    "answers": { "desc": "تعویض بیرینگ سمت کوپلینگ", "due": "2026-12-20T20:30:00Z", "cls": 11 },
    "answerLabels": { "cls": "کلاس ۱" }
  }
}
```

- `source.kind` is `ALARM` (the need was raised from an alarm) or `FORM` (from a form filing); a
  `FORM` source carries `formCode` and `filingId` instead of the alarm's keys.
- `need.unit.supervisors` are the active supervisors of the need's own unit, those marked
  «سرپرست اصلی» first (several since V84), each group by personnel code. The shift rule of alarms does
  not apply here. Their names and phone numbers are never sent.
- `answers` are the person's answers to the button's questions (at most five), keyed by the
  question's key; a date question is an ISO instant, a number question a JSON number. **A choice
  question sends the code the plant set for the chosen option** — text, a number or `true`/`false`
  (since 2026-12-22) — not the text the person saw; an option without a code of its own sends its
  text.
- `answerLabels` (since 2026-12-22) has, for each answered choice question, the text the person chose.
  Always an object, empty when there is none.
- `source.value` is the reading **as text** here (an alarm may stand on a choice as well as a number;
  this file showed a number until 2026-12-22, the body never did). A mapped row sends it as a JSON
  number when it is one.
- Times are ISO-8601 instants in UTC. The asset's codes are the codes **at the press**.
- No person's name is in this body. A new key may be added inside `data` without a new version, so
  **ignore keys you do not know**; a renamed or removed key is a new `type` (`…v2`), sent only to a
  button the plant switches to it.

### 2.1 The other records (since V89)

The envelope around `data` is the same for every record, and so are `data.action`, `data.requestedBy`,
`data.answers` and `data.answerLabels`. What stands between them depends on the record:

| The button stands on | `type` | `subject` | In `data` |
|---|---|---|---|
| a maintenance need | `need.action.requested.v1` | `need/<id>` | `need`, `asset`, `source` (§2) |
| a submitted form | `form.action.requested.v1` | `form-submission/<id>` | `previousRequestId`, `form`, `filing`, `fields` |
| a round (log sheet) | `round.action.requested.v1` | `log-sheet/<id>` | `previousRequestId`, `round`, `fields` (the round's own questions) |
| one asset of a round | `round-asset.action.requested.v1` | `log-sheet-entry/<id>` | `previousRequestId`, `round`, `asset`, `reading`, `fields` (that asset's answers) |
| an asset | `asset.action.requested.v1` | `asset/<id>` | `previousRequestId`, `asset` (with `condition` and `unit`) |

One asset of a round, in full:

```json
{
  "specversion": "1.0",
  "id": "7e0c1b52-…",
  "type": "round-asset.action.requested.v1",
  "source": "logsheet",
  "time": "2026-12-31T06:12:40.512Z",
  "subject": "log-sheet-entry/18590",
  "data": {
    "action": { "id": 7, "label": "درخواست تعمیر" },
    "requestedBy": { "username": "op1", "personnelCode": "84512" },
    "previousRequestId": null,
    "round": {
      "id": 450, "title": "بازدید روزانه پمپ‌ها",
      "category": { "code": "OPS", "name": "بهره‌برداری" },
      "status": "SUBMITTED",
      "completedAt": "2026-12-31T05:50:00Z", "submittedAt": "2026-12-31T05:51:12Z", "approvedAt": null,
      "completedByPersonnelCode": "84512",
      "unit": { "code": "U-UTIL", "name": "یوتیلیتی",
                "supervisors": [ { "personnelCode": "70011", "primary": true } ] }
    },
    "asset": { "id": 5531, "code": "P-101A", "…": "as in §2" },
    "reading": { "id": 18590, "severity": "DANGER", "filledByPersonnelCode": "84512" },
    "fields": [
      { "key": "temp", "label": "دمای یاتاقان", "unit": "°C", "dataType": "number", "value": 96.5, "text": "96.5" }
    ],
    "answers": { "desc": "صدای غیرعادی" },
    "answerLabels": {}
  }
}
```

- **`fields` holds only the answers the administrator ticked on the button**, never the whole record: an
  answer that was not chosen does not leave the plant. A ticked field this record does not have (another
  class, another template) is left out; one nobody answered has `value` and `text` `null`.
- `value` is the answer in a shape a program can use: a number as a JSON number, a date as an ISO instant,
  a choice as its option, a reference-list or asset answer as its code, a calculated field as its number, a
  location as `{lat,lng}`, a line group as a list of rows. **A photograph, a recording or a signature is a
  list of file ids**: its content is read through the integration API
  ([integration-api.md](integration-api.md) §9), not here. `text` is what a person reads.
- `previousRequestId` is the last request this same button made for this same record, or `null`. A form or a
  round reopened, corrected and sent again therefore arrives as a **new** request that names the old one:
  update your record, or refuse, as your system decides.
- `filing.number` is the form's look-up number (a permit's) or `null`; `status` of a filing or a round is
  `SUBMITTED` or `APPROVED`.

## 3. A body in your own keys — «کلیدهای دلخواه»

When your system expects its own field names, the plant builds the body row by row: each row is a
**key path** in your body (`WorkOrder.AssetCode`, up to four levels) and either **one field from a
closed list** (§3.1) or **a constant** (text, number, `true`/`false`, `null`). Only the keys you
asked for are sent — nothing else, so a system that wants six fields never has to ignore anything.
The plant may also put the whole standard envelope under one key of yours, for a system that
stores what it is sent.

A minimal example — a CMMS that wants the asset code, a fixed asset kind, a fixed type and class, a
description, the requester's personnel code and the supervisor's:

```json
{
  "WorkOrder": {
    "AssetCode": "P-101A",
    "AssetKind": "ASSET",
    "Type": "CM",
    "Class": "MECH",
    "Description": "تعویض بیرینگ سمت کوپلینگ",
    "ReportedBy": "84512",
    "Supervisor": "70011"
  }
}
```

Here `AssetKind`, `Type` and `Class` are constants typed once in the panel; `Description` is the
answer to a question «شرح کار» prefilled from the need's description; `Supervisor` is «the first»
supervisor of the need's unit (the primary one, or the lowest code if none is marked).

Per row the plant can also choose:

| Option | Effect |
|---|---|
| Time format | `ISO_UTC` (default), `EPOCH_MS` (a number), `DATE` / `DATE_TIME` (plant time, `yyyy-MM-dd[ HH:mm]`), `JALALI_DATE` (`1405/09/23`) |
| Sent as (since 2026-12-22) | its own type (default), text (`"42"` instead of `42`) or a number: a text value whose content is a number — an asset code, a personnel code, an answer — goes out as `42`. **Text that is not a number is sent as the text it is**, never refused, so a key asked for as a number can still arrive as a string; leading zeros are lost (`"0012"` → `12`). The same fallback applies to an option's code, a mapped value and a constant declared a number |
| When empty | omit the key (default), send `null`, or send `""` |
| Required («جلوی ارسال گرفته شود», the fourth choice of «when empty») | an empty value **refuses the press** in the panel with the field's name, so you never receive a request without it |
| Value map (since 2026-12-22; text fields only) | our value → your code, e.g. `HIGH` → `1`, `MEDIUM` → `2`; the codes are sent as text, numbers or `true`/`false`. A value not in the map is either sent as it is or counts as empty — and then «when empty» decides, «required» naming the value nobody mapped |
| Supervisors | which unit (the need's own; with its ancestors; the nearest unit up the tree that has any), all or the first, and as codes (`"70011"`) or objects (`{"personnelCode","unitCode","level"}`, `level` 0 for the need's own unit, 1 for its parent, …) |

### 3.1 The fields a row can take

| Field | Meaning |
|---|---|
| `need.id`, `need.description`, `need.type.code`, `need.type.label` | The need |
| `need.priority` (`LOW`/`MEDIUM`/`HIGH`), `need.priority.label` (Persian), `need.state` (`OPEN`/`IN_PROGRESS`) | |
| `need.raisedAt`, `need.raisedBy.personnelCode` | When and by whom it was raised |
| `unit.code`, `unit.name`, `unit.supervisors` | The need's operational unit, and its supervisors' personnel codes |
| `unit.supervisors.first` | **One** personnel code as text (since 2026-12-14): the unit's «سرپرست اصلی» (of several, the lowest code), or the lowest code of all when none is marked. The same as `unit.supervisors` with «the first» and «codes» — fixed, so only «which units» and «sent as» apply. Empty when the unit has no supervisor with a code |
| `asset.id`, `asset.code`, `asset.name`, `asset.nameFa`, `asset.criticality`, `asset.class.name` | The asset |
| `asset.subFunction.code`, `asset.subFunction.tag`, `asset.mainFunction.code`, `asset.system.code`, `asset.location.code` | Where it sits in the plant's hierarchy — e.g. whether your system wants the asset, its location or its system |
| `source.kind`, `source.alarm.id`, `source.parameter.key`, `source.parameter.label`, `source.value`, `source.unit`, `source.severity`, `source.expectedAction` | The alarm the need came from |
| `source.form.code`, `source.filing.id` | The form filing it came from |
| `request.id`, `request.time`, `action.id`, `action.label` | This request and the button |
| `requestedBy.username`, `requestedBy.personnelCode` | Who pressed |
| `requestedBy.fullName` | Who pressed, by name — **personal data**, sent only when the plant maps it explicitly |
| `answers.<key>` | The answer to one of the button's questions |

Added on 2026-12-22:

| Field | Meaning |
|---|---|
| `answers.<key>` of a choice question | The **code** set for the chosen option, in the type chosen for the question (text, number, boolean) |
| `answers.<key>.label` | The **text** of the chosen option; choice questions only |
| `need.state.label`, `need.startedAt`, `need.raisedBy.username` | The state in Persian; when work started (empty while `OPEN`); who raised it |
| `unit.parent.code`, `unit.parent.name` | The unit directly above the need's unit |
| `asset.description` | The asset's description |
| `asset.{subFunction,mainFunction,system,location}.name` and `.nameFa` | The names beside the hierarchy codes |
| `source.alarm.raisedAt`, `source.alarm.priority`, `source.alarm.occurrences`, `source.value.time`, `source.logSheet.id` | The alarm: when it was raised, its priority, how often it recurred, when its last value was read, and the round it came from |
| `source.form.title`, `source.filing.number`, `source.filing.submittedAt`, `source.filing.reportedBy.personnelCode` | The form filing: its form's title, its look-up number (a permit's), when it was submitted and by whom |

Added with the other records (V89). The button's form offers a field only where it can have a value:

| Field | On |
|---|---|
| `fields.<key>` — one of the record's own answers, in the shape of §2.1's `value`; `fields.<key>.text` — the words a person reads | form, round, asset of a round |
| `form.code`, `form.title`, `filing.id`, `filing.number`, `filing.status`, `filing.submittedAt`, `filing.approvedAt`, `filing.reportedBy.personnelCode` | form |
| `round.id`, `round.title`, `round.category.code`, `round.category.name`, `round.status`, `round.completedAt`, `round.submittedAt`, `round.approvedAt`, `round.completedBy.personnelCode` | round, asset of a round |
| `reading.id`, `reading.severity`, `reading.filledBy.personnelCode` | asset of a round |
| `asset.condition` | asset |
| `request.previousId` | every record but a need |
| `unit.*`, `unit.supervisors` | every record: the form's unit, the round's unit, the unit that owns the asset's place |

A field that does not apply — an alarm's on a need raised from a form — is empty, and the row's «when
empty» decides.

Nothing outside this list can be sent: there is no template or expression language.

### 3.2 Both — «استاندارد + کلیدهای دلخواه» (since V72, 2026-12-14)

For a receiver that reads our envelope and also wants a few keys of its own at the top, the plant
can choose both: the standard envelope **exactly as §2 describes it**, at the top level, with the
mapped keys beside it.

```json
{
  "specversion": "1.0",
  "id": "5d0c…",
  "type": "need.action.requested.v1",
  "source": "logsheet",
  "time": "2026-12-14T08:31:07Z",
  "subject": "need/1302",
  "data": { "…": "everything in §2" },
  "WorkOrder": { "AssetCode": "P-101A", "Type": "CM" }
}
```

- A mapped key **never starts with one of the envelope's own top-level keys** — `specversion`,
  `id`, `type`, `source`, `time`, `subject`, `data`. The panel refuses such a row when the button
  is saved, so `data` is always our `data` and a receiver that reads the envelope reads exactly
  what a standard button would have sent. Ignore the keys you do not know (§2).
- The rows behave exactly as in §3: «required» refuses the press, «when empty» omits or sends
  `null` / `""`, the supervisors follow their row's rule.
- This differs from §3's «the whole standard envelope under one key of yours»: there the envelope
  is nested (`{"WorkOrder": …, "logsheetEvent": {…envelope…}}`); here it is the top level. That key
  is not offered for this shape.
- `X-Event-Type` is the record's own type here too, as for every body (§4).

## 4. Headers, credentials and the signature

Every request carries:

| Header | Value |
|---|---|
| `Content-Type` | `application/json; charset=utf-8` |
| `X-Event-Id` | The request's UUID |
| `X-Event-Type` | The record's type, §2.1: `need.action.requested.v1`, `form.action.requested.v1`, … (for a mapped body too) |
| `X-Webhook-Timestamp` | Epoch seconds when this attempt was signed |
| `X-Webhook-Signature` | `sha256=` + lowercase hex HMAC-SHA256 of `timestamp + "." + raw body bytes` |
| `User-Agent` | `logsheet-outbound/1` |

plus the credential the plant configured — an API key in a header you name (default `X-API-Key`),
`Authorization: Bearer <token>` or `Authorization: Basic <user:password>` — and up to five fixed
headers (`X-Tenant: plant-1`). The plant stores credentials encrypted and never shows them again;
to change one, give the plant the new value.

To verify: recompute the HMAC over the exact bytes you received with the signing secret the plant
gave you once, compare in constant time, and refuse a timestamp more than a few minutes old. The
plant can rotate the secret («کلید امضای جدید»); a request already queued is signed with the new one
at its next attempt.

The plant only sends to hosts on its own allow list, never follows a redirect, and gives up on an
attempt after its timeout (`app.alarm.webhook.request-timeout-ms`, 10 s by default). The body of your
answer has the same time again, counted from its headers; an answer cut off by it is a failed attempt and
is retried. Answer fast and do the work afterwards.

## 5. Your answer

| You answer | The request becomes | Retried? |
|---|---|---|
| 2xx with your number (§5.1) | `ACCEPTED`, the number shown on the record | no |
| 2xx without a number | `SENT` | no |
| 2xx, but the success condition the plant set does not hold | `REJECTED`, «شرط موفقیت برقرار نبود» | no |
| 4xx other than 408 and 429 | `REJECTED`, with your message if you sent one | no — a person reads why and may resend |
| 408, 429, 5xx, a timeout, a refused connection | stays `QUEUED` | yes: 30 s, doubling, at most 1 h apart |
| … until the attempts run out (`alarm.webhook.max_attempts`, 10 by default) | `FAILED` | by a person, «ارسال دوباره» |

A resend — of a `FAILED` or `REJECTED` request — sends the **same id and the same bytes** again,
so deduplicating on `X-Event-Id` is what keeps you from creating two work orders. A request belongs to the scheme, host and
port it was made for: if you move to another one, requests already made fail instead of following you, until the plant's
administrator sends each one there («فرستادن به نشانی جدید»). A new path on the same host is followed. Nothing is
resent once the plant has closed the maintenance need, voided or reopened the form or the round, or
deactivated the asset.

A state you report through the integration API (§6) while the plant is still recording your answer
to the POST is never lost: both writes lock the request, so whichever comes second sees the first.
If your report arrives first, your answer to the POST is not recorded over it.

### 5.1 Where the number, a link and a message are read from

The rules are the ones the button had when it was pressed; a later change applies to later requests.
By default from your JSON body: `externalId`, `url` and `message` at the top level. The plant can
point elsewhere with JSON Pointers (`/result/woNumber`), or read the number from a response header —
for `Location`, the last path segment (`/api/work-orders/WO-501` → `WO-501`). A header that carries a
credential cannot be chosen: `Set-Cookie`, `Authorization`, `WWW-Authenticate`, `Authentication-Info` and every
`Proxy-…` (issue R-49; a button saved earlier with one stops reading it). It can also set a
success condition: a pointer and the JSON value it must equal (`/ok` = `true`; the string `"true"`
does not match the boolean `true`).

An example. A CMMS answers `200` with `{"result":{"woNumber":"WO-501","link":"https://cmms.plant/wo/501"},"ok":true}`.
The plant sets the number to `/result/woNumber`, the link to `/result/link` and the condition `/ok` =
`true`. The need then shows «پذیرفته شد» with `WO-501` linking to that page. Had it answered `200` with
`{"ok":false,"message":"کد تجهیز نامعتبر است"}`, the need would show «رد شد» and that message.

In the panel the administrator does not write pointers by hand: section ۵ of the button's form takes a
**sample answer** (paste the one from your manual), lists its values, and a click says which one is the
number, the link or the message. It then shows what the need would show. The sample goes through the
same reader the delivery uses (`OutboundDelivery.read`), and nothing is sent or stored — so please
give the plant one real success answer and one real failure answer.

What is kept is bounded and cleaned: the number at most 100 characters, the link and the message at
most 500, control characters removed; at most the first `answer_max_bytes` of your body is read
(4 KiB by default, 64 KiB at most) and a longer body is treated as having no number. A link is shown
as a link only if it is `http(s)` on a host the plant allows; otherwise as text.

## 6. Reporting later — accepted, refused, finished

If your system decides later, report it with an integration key the plant gives you, with its
«گزارش وضعیت درخواست‌ها» switch on:

```http
POST /integration/v1/need-requests/{X-Event-Id}/status
X-API-Key: <integration key>
Content-Type: application/json

{ "state": "COMPLETED", "externalId": "WO-501", "message": "Bearing replaced" }
```

`state` is `ACCEPTED`, `REJECTED` or `COMPLETED`; what may follow what, the idempotent repeat and
every error are [integration-api.md](integration-api.md) §18. **The path keeps its name for every
record**: `need-requests` is where a form's or a round's request is reported too. The report adds a line
to the record's history. It never changes the record.

## 7. What a person in the plant sees

A card «ارتباط با سامانه‌های دیگر» on the record's own page, with the buttons this record offers this
person now and every request made from it: the button, the system, the state, your number or link, the last
error, and «ارسال دوباره» for a failed or refused one. The buttons stand on:

| Record | In the panel | On the tablet |
|---|---|---|
| maintenance need | the need's page | — |
| submitted form | the filing's page | the submitted form, open for reading |
| round | the round's page, beside its facts | the finished round |
| one asset of a round | a row of the round's page; the card opens in a dialog | the asset's page in the finished round |
| asset | «وضعیت سلامت» of the asset | — |

- Before a press the page names **which answers of the record will leave** and to which system.
- A button marked «one open request» refuses a second press while one is `QUEUED`, `SENT` or `ACCEPTED`,
  naming it.
- A request made before the record's content last changed carries «پیش از آخرین تغییر»: the other system
  still has the old answers.
- Every step is a line on the record's history (a need's timeline; the history of the form or the round, an
  asset's under its round). An asset outside a round has no history but its list of requests.
- The record shows its 50 newest requests and says how many older ones there are. An open request among the older
  ones still prevents a second press.
- «درخواست‌ها به سامانه‌های دیگر» (`/outbound-requests`) lists every request of every record with filters and
  an Excel file, and the need list shows each need's latest request and number.

### 7.1 Setting a button up — where, when and for whom

1. **«این دکمه روی چه چیزی باشد»** — one of the five records. It is chosen once; an existing button keeps its
   place because its requests belong to it. A form button names its form.
2. **«پنل» / «تبلت»** — either or both. A need and an asset outside a round have no page on the tablet, so
   the tablet is not offered there. **A new button is on the panel only until the tablet is ticked.**
3. **«چه کسی ببیند»** — everybody who may press such a button, or **chosen roles**. A role chosen here still
   needs the permission of that place ([security.md](security.md) §4); the form marks the roles that lack
   it. OPERATOR and SUPERVISOR have those permissions from the start. **A role made later has none until it
   is ticked in «نقش‌ها»**, and a button limited to chosen roles stays hidden from it until it is chosen on
   the button.
4. **When** — after the final submission, or only after approval; then the operational units, the round's
   categories and templates, the asset classes (sub-classes included), the least severity of the reading,
   and up to three conditions on the record's own answers («وضعیت = خراب»). So a button for the
   operations rounds and another for the safety rounds are two buttons with two categories.
5. **What it asks and sends** — up to five questions, the ticked answers, the body (§2, §3).

A **form field** that a button compares, sends or maps cannot be disabled, deleted or given another key while that
button exists: the form's editor names the button. A class parameter or a round question a button reads has no such
guard yet; without it the condition does not hold and the value is sent empty.

**On the tablet a press needs the server** and is never queued: a request that leaves hours later, on
somebody else's shift, would surprise both sides. The tablet asks the server, and the server speaks to your
system, so a tablet never needs to reach you. A press whose answer was lost carries its own id, and pressing
again finds the request already made instead of making a second one.

A button that only **opens** a page of your system («مشاهده») does not exist; a link you answer with is
shown beside the request in the panel.

## 8. Checklist for a receiver

1. Verify the signature and the timestamp; reject anything else with `401`.
2. Deduplicate on `X-Event-Id`: a repeat must answer as the first did, with the same number.
3. Answer within a few seconds; put the number where the plant reads it (§5.1).
4. Answer `4xx` only for a request that will never succeed as sent; a `4xx` is not retried.
5. Ignore keys you do not know in the standard body, and answer `4xx` to an `X-Event-Type` you do not
   handle.
6. If your decision comes later, ask the plant for an integration key with the status switch (§6).
