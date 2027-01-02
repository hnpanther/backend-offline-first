# Ad-hoc form field behaviour

## Help text

A field, including a line-group column, can carry an optional plain-text hint (`helpText`,
V54). The editor shows a counter and a preview. The fill page and the tablet show the same
text beside the control, with line breaks kept and HTML shown as text. On the tablet this
includes a line group, a lookup, an asset, a location, a date, a signature and an attachment,
which do not use the text-field control. Blank means there is
no hint. A hint is not an answer: it is absent from `form_data`, from completeness, from
alarm samples and from answer exports. Saving a hint publishes a new schema version for the
next filing. A draft already open keeps the hint in its snapshot, and so does a historical
view of that filing.

## Reference documents on a form (V60)

A form can show PDF guides («how to fill a permit») and, since V64, JPG or PNG pictures, managed from the forms list's «اسناد مرجع»
button (`/reference-documents?ownerType=FORM&ownerId=…`; publishing needs `POST:/reference-documents`
and `POST:/forms/{id}`). They are listed **live**, not frozen into the schema: a corrected procedure
reaches a filing already in progress, and a document never changes `schemaVersionId`. The form
catalogue (`GET /api/forms`, `GET /api/forms/{id}`) carries `referenceDocuments` — the listing, never
the bytes — read in one query for every listed form. The panel's filing page shows «مستندات فرم»
under its header; the tablet shows the same under the form's title. The bytes are
`GET /api/forms/{id}/documents/{documentId}` (tablet) or `GET /forms/{id}/documents/{documentId}`
(panel), open to whoever may fill the form or manage forms, and only for a document linked to that
form. A filing's **detail page** lists the same «مستندات فرم» (2026-12-12) and reads them through
`GET /form-submissions/{id}/documents/{documentId}`, under the filing's own read rule — so a reviewer
who may see the filing but not fill the form still opens the guide. Online only in phase 1; offline the buttons are disabled and say so. A document is not an
answer: it is absent from `form_data`, completeness and exports. Access rules: security.md §4.
Since V83 the tablet shows them only while «نمایش مستندات در تبلت» is on and the role holds `CAP:TABLET_DOCUMENTS`; otherwise the
catalogue carries an empty list and the tablet endpoint answers 403 ([security.md](security.md#tablet-visibility)).

## Reference labels and parent filtering

The panel and PWA display a title followed by its code in an isolated left-to-right
parenthesis (`<bdi>`). Plain-text PWA values use `title · کد: code`, so a numeric title
cannot be confused with its code. No database id is added to the answer label.

In `/forms/{id}/fields`, a lookup or lookupmulti field can enable **filter by parent**.
The selected reference list must have a parent list. The editor disables this checkbox
for a list without a parent; the server independently rejects an invalid configuration.
The field stores `lookupFilterByParent: true` and the resolved parent list code as
`lookupParentList` in its validation JSON. With the checkbox off, selection is independent.

Example: the Units reference list has Managers as its parent. A form contains a Managers
field and a Units field with filtering enabled. Selecting M1 offers only children of M1;
changing or clearing Managers clears the dependent Units answer and invalidates any pending
search. The initial display of a saved answer does not clear it. A child waits for a parent
selection when a matching parent field exists. If no matching parent field exists in the
same form, it works independently. Multiple parent fields or multi-select answers contribute
the union of their selected codes. Filtering does not implicitly make the parent required.

Panel searches pass repeated `parent` query parameters to the existing new-form and draft
lookup endpoints. Filtering precedes the result limit in the database. PWA search filters
its leased IndexedDB copy before applying the result limit; no network is needed to select
an item. Device lookup pages include `parentCode` (resolved in one batched parent query per
page, not one query per item). Existing grants, offline-column restrictions and leases apply.

This is an **option filter, not an authorization or referential-integrity boundary**. The
existing policy still preserves unknown/retired codes and stamps their verdict on the server.
Explicit unlisted-code entry and code-only fallback keep that policy. Unit access is enforced
separately. Definitions and published snapshots freeze the parent list code: after changing
a reference list's parent, save the field definition again for new submissions; existing
submission snapshots keep their original definition.

## Asset fields, online capture and scan

A form question may use the data type `asset`. A class parameter cannot: it already belongs
to the asset being read. The stored answer is an object (`assetId`, `code`, `label`, `tag`,
`resolution`), stamped by the server on every form write. A client label is evidence.

`validation.capture` is `ONLINE` or `OFFLINE`.

- A lookup with the key absent keeps today's device lease. Only an explicit `ONLINE` leaves
  that list out of `syncRequiredLookups`. Panel search and `GET /api/lookups/{code}/search`
  still see it. The paged `GET /api/lookups/{code}/items` contract is unchanged.
- An asset field with the key absent is online-only. A directory is downloaded only when
  the author chose `OFFLINE`.

`validation.assetCoverage` is `HIERARCHY`, `TEMPLATES` or `BOTH`. It governs online search,
NFC/QR/barcode resolution and the offline directory together. Hierarchy is the caller's
location tree. Templates are the active assets of every template in the caller's units, both the
frozen explicit list and a scope walk. The offline page is the next asset ids in id
order across those templates. A scope template is not cut off before that sort, and a
plant-wide caller is not limited to a first page of templates. Whether one asset belongs
to a scope template is answered without loading that scope's equipment. A direct
sub-class is included, the same rule generation already uses. An empty unit set returns
nothing. An unrestricted caller is not unit-scoped. Inactive equipment is excluded. The
chip serial is not checked.

`assetIncludeDefinitions` travels only with an offline directory. It adds each class's
parameters once, keyed by that class id, including fields inherited from a parent class.
An asset whose effective parameters differ from that class is listed separately in
`assetDefinitions`, keyed by asset id. The two maps stay apart: an asset id and a class id
are different sequences and can share a number. An older directory that stored a brief under
the asset id in `definitions` is still read. A choice keeps its options and which of them
are a warning or a danger. A number keeps its warning and danger band, including a state
gate and an entry limit. The tablet uses the asset's own list when one was sent, and
otherwise the class list. It does not wait for the site server: another network still looks
online, and a search or a parameter list that waited on it would hide the copy already on
the device. If the author did not include the definitions, the tablet says the parameter
list is not on the device.

Scan sources stay in `validation.scan.sources` (`NFC`, `QR`, `BARCODE`). They may be chosen
for text, number, lookup, lookupmulti and asset. Text and number still store the raw
payload. Lookup and asset use the payload as a code or a tag and the server stamps the
identity. A scan does not go through the round's asset matcher. On the tablet an asset
scan commits the one equipment whose tag or code matches, from the server when the site
is reachable and from the downloaded directory when it is not. Several exact matches are
left for the operator to choose. When the device is already offline, that directory is
searched at once; the field does not wait for a network timeout.

An offline asset answer that cannot be resolved is stored as `AWAITING_IDENTIFICATION`
with the raw code or tag. An online-only miss is refused: «این تجهیز در محدودهٔ این فیلد نیست».

Mobile search and the directory page are `GET /api/forms/{id}/fields/{key}/assets`, reusing
`GET:/api/forms/{id}`. The panel picker on a draft is `GET /form-submissions/{id}/assets`.
Before a draft exists, «ثبت جدید» uses `GET /forms/{id}/assets?fieldKey=`, the same fill
authority as the lookup search beside it (`POST:/form-submissions/draft`). A keyboard-wedge
scanner types into the search box. The asset control is the only input for that key: the
generic text box must not also post it.

### Searching every asset in the plant while online (V56)

The checkbox «جستجوی آنلاین در همهٔ تجهیزات فعال کارخانه» ("search every active asset in the plant
online") on an asset field — or an asset-valued line column — writes
`validation.onlineAssetSearchScope = ALL_ACTIVE`. It is off by default and dropped from any other
type. With it on, an operator filing in unit A can name a pump in unit B without receiving unit B's
rounds. It widens only what the **server** decides:

- a search of **two or more** characters covers every active asset in the plant. One character keeps
  the field's own coverage;
- a scan, or a code typed while offline, is identified across the plant when it reaches the server;
- the server's stamp on every write accepts any active asset. A retired asset is still refused, and a
  field without the setting still refuses an asset outside its coverage, however its id arrived.

It does **not** change the offline directory or an empty-term listing: those keep `assetCoverage`,
so a tablet never downloads the plant. Offline, the field behaves exactly as its capture setting
says. A selection already made stays on the draft when the link drops.

The search runs bounded index branches — exact code or tag, code or tag prefix, and from three
characters a match anywhere in the normalised code, names and tag — merged by asset id, ranked
exact, then prefix, then contains, at most 20 hits with no count query and no offset. A typed `%` or
`_` is a letter. Persian and Arabic letter forms and digits are folded the same way on both sides
(`PersianSearchNormalizer` and, since V80, the stored `asset_entries.search_text`; every other asset search does the same). The contains branch needs the
`pg_trgm` extension; without it the search is still correct but reads the table
([deployment.md](deployment.md), [schema.md](schema.md) *Plant-wide asset search (V56)*).

<a id="equipment-card"></a>
### The state and history of the chosen equipment (V92)

Two checkboxes on an `asset` field, both off by default: «نمایش وضعیت فعلی تجهیز» (`validation.showAssetState`: open alarms, open needs, condition, criticality) and
«نمایش سوابق اخیر» (`showAssetHistory`: the last rounds and filings, with «سوابق بیشتر»). The card stands under the field while the form is filled, in the panel and on the
tablet, and is the round's own asset card (`AssetCardService`).

- **It is information and never an answer.** It is not stored, not signed and not sent. Without the server the tablet says so in one line, and the form goes on.
- Equipment outside the reader's units gives the **reduced** state and no history, also when the field searches the whole plant. Equipment the field may not hold is refused.
- The history also obeys the tablet switches of V83 ([security.md](security.md#tablet-visibility)).
- The settings are read live. Changing them changes the filings already open too, because nothing of them is frozen.

<a id="unit-field"></a>
## A field that names an operational unit (V92)

The type `unit` («واحد عملیاتی») is offered on a form and nowhere else: not in a round, a class or a line group. Its author offers every unit, or a chosen list. The answer is
`{type: "unit", unitId, code, name}`, written by the server (`UnitAnswerService`): what the client calls the unit is ignored, a unit the field does not offer is refused, and
the stored name stays as it was when the unit is renamed. Conditions of other fields compare the **id**. A unit that a field lists, a filing was referred to, or a need
belongs to cannot be deleted.

The tablet gets the names with the form (`units`), so the field works offline. An app that does not know the type cannot start such a form (`unit-field-v1`).

**Seen by the follow-up unit.** «واحد پیگیری» in the form's settings names one such field. From the final submission the unit chosen there sees the filing as well, in the
lists, by its number, in the Excel file and in the SQL reports. It **changes nothing**: approval, voiding, reopening and editing stay with the filing unit. A reopen takes the
sight away until the filing is submitted again. Filings from before the setting are unchanged.

<a id="awaiting-asset"></a>
## «منتظر شناسایی تجهیز» — equipment nobody recognised (V92)

An offline equipment field keeps a code or tag the server does not recognise, as `AWAITING_IDENTIFICATION`. Such a filing raises no need, because it names no asset. The page
«منتظر شناسایی تجهیز» (`/form-submissions/awaiting-assets`, with an Excel file) lists those of the reader's units that are submitted or approved.

On the filing, a supervisor of the filing unit chooses the right equipment (`AssetIdentificationService`), among the equipment that field may hold and nothing else. The system
suggests none. Then, in one transaction: the former answers go to the filing's history, the answer becomes the equipment and keeps the raw text with who identified it and when,
the filing's log gains `IDENTIFY_ASSET`, and the needs and alarms are judged as at submit. A signature stays valid: it covers what the filer wrote. Equipment in a line group is
identified row by row.

## Maintenance needs raised from a form (V58) — and from an alarm (V67)

A form can raise **maintenance needs** — «روانکاری» ("lubrication"), «تعویض بیرینگ» ("bearing
replacement") — on the asset a filing names. On the form's fields page, the card «تولید نیاز
نگهداری» ("raise maintenance needs") chooses four fields:

| Role | Field types offered | Required |
|---|---|---|
| Asset | `asset` | yes |
| Need type | `select`, `multiselect`, `lookup`, `lookupmulti` or `text` (one need per chosen value) | yes |
| Priority | `select`, `lookup` or `text`; «کم / متوسط / زیاد» or LOW / MEDIUM / HIGH, otherwise MEDIUM | no |
| Description | `text` or `textarea` | no |
| Destination (V92) | «واحد ثبت‌کننده» (the default), «واحد مسئول تجهیز» or «واحد انتخاب‌شده در فرم» with a field of type `unit` | no |
| Picture for the owner (V92) | one `image` field | no |

Leaving both required fields empty switches the form off. The choice is checked against the form's
live fields when it is saved, and a refused choice keeps the previous mapping. It is stored as
`form_definitions.maintenance_need_mapping`.

**When a need is raised.** When a filing is accepted — final submit, or approval — one need is raised
per chosen type, read from the **filing's own frozen fields**, so renaming a field later does not
change what an old filing raised. A resubmission or a re-sync raises nothing twice: there is one need
per (filing, type). The need records the asset's code and name, the type's label, the priority, the
description, and the units it belongs to.

<a id="need-destination"></a>
**Whose work it is (V92).** «واحد مسئول تجهیز» takes the units of the equipment's location, or of the nearest location above it that has any; all of them, when there are
several. «واحد انتخاب‌شده در فرم» takes the unit answered in the form, and the equipment's units when it was left empty. Nothing found means the filing unit, so a need always has
an owner. The filing unit, when it is not an owner, is the **reporter**: it sees the need and cannot move it or send it to another system. The list's «نقش واحد من» tells the two
apart, and «کارهای مانده» on the landing page counts a unit's own work only.

- A corrected filing moves a need that is still `OPEN` to the right owners. Work that was started stays where it is.
- The owner does not see the filing. Its page shows the need's own text and, when the form says so, the pictures of one field.
- «موارد مشابه باز» on the need's page lists the other open needs of the same equipment that the reader may see. Nothing is merged; a person cancels the duplicate.

<a id="need-result"></a>
**What the reporter hears (V92).** The author's own history on the tablet shows each need the filing raised: its type, its state, when it got there, and the note of whoever closed
it. Moving a need moves the filing's place in the history feed and nothing else of it, so it arrives with the next contact and is read offline after that. It names no person and no
unit. The closing box says that the reporter reads the note; a note from before that is not sent. A filing that already left the tablet is not brought back by its result.

**What later changes to the filing do.** Reopening a filing returns it to a draft, so its needs
still `OPEN` are withdrawn (`SOURCE_WITHDRAWN`) while it is corrected; resubmitting it re-opens them,
updated from the corrected answers, including which asset they are on. A type removed by the correction, or a voided filing,
withdraws only the needs still `OPEN` (`SOURCE_WITHDRAWN`); restoring the filing re-opens exactly
those. A need a person has started, finished or cancelled is never touched by the system.

**The need's own life** is on «نیازهای نگهداری» (`/maintenance-needs`): `OPEN` → `IN_PROGRESS` →
`DONE`, or `CANCELLED` from either live state. Finishing and cancelling require a note; a closed
need is final. Every step is a line in the need's timeline; on the need's page every step of one request to another system stands under that request, as one card with its latest state (`NeedTimeline`, 2026-12-22). Who may see and move a need is
[security.md](security.md) §7b. «خروجی اکسل» on the list (`GET /maintenance-needs/export`, reusing
`GET:/maintenance-needs`) writes the list's rows — the same `state` and `assetId`, scope and order,
every page of them — with the need's type, description, unit, who raised it and when, its state,
start and closure, the filing number and (2026-12-12) its form's title («فرم مبدأ»).

**A need raised from an alarm (V67).** A need also comes from an alarm's page, by a person
(«ثبت نیاز نگهداری», [alarms.md](alarms.md) §5): exactly one source per need — a filing **or** an
alarm, never both and never neither (`ck_maintenance_needs_one_source`) — and one need per (alarm,
type). It lives the same life on «نیازهای نگهداری» and belongs to its alarm's unit. Two things differ
from a filing's need: its type comes from the reference list chosen in Settings
(`maintenance.need_type_list`) or is free text, and **the system never closes it** — there is no
filing to void or reopen, and the alarm closing is not the work being done. The list's «منبع» column
names the alarm («آلارم #17», linked for holders of `GET:/alarms`) or the filing; the list filters by
it (`source=ALARM|FORM`, «از آلارم / از فرم») and its file ends with «شمارهٔ آلارم». The need's page
says «آلارم مبدأ». **Anything that follows from a need — a work order, a request to another system —
is started from the need's page and tracked there** ([roadmap §66](roadmap.md)).

**Which filing raised it, and what a filing raised (2026-12-12).** A need from a form comes from exactly one
filing (one per filing and type). The list has a «فرم مبدأ» column and the need's page a «فرم مبدأ»
line, both naming the filing by its form's title and id («بازرسی روانکاری #1102», `FormFilingLabels`,
two primary-key lookups for a page) and linking to it for holders of `GET:/form-submissions/{id}`. The
other way round, the filing's page has a section «آلارم‌ها و نیازهای نگهداری این ارسال»: every need
raised from it, whatever its state (`MaintenanceNeedService.forFiling`), and every alarm whose newest
evidence or history names it ([alarms.md](alarms.md), *Where each reading came from*) with this
filing's own value and why it is listed («علت نمایش»), each linked
for whoever may open it ([security.md](security.md) §4). The need list's «تجهیز» filter is a search
box over the assets the viewer may see (`GET /maintenance-needs/options/assets`).

**The condition.** A live `HIGH` need suggests `MONITORING` for its asset's condition («وضعیت سلامت
تجهیزات», `/asset-conditions`) unless an alarm suggests worse. The condition is recomputed when a
need is raised, moved or withdrawn, not when a page opens. An engineer may review it to any state,
including `CRITICAL` and `UNKNOWN`, with a note; the review stands until it is changed or cleared,
and is marked for a second look when the suggestion moves.

**A form can be sent by itself too (V89, 2026-12-31).** A button that stands on a form appears on the filing's page — and, when
the administrator ticked «تبلت», on the submitted form in the tablet — after the final submission or only after approval, for the
roles chosen on the button and only when the answers meet its conditions. Only the answers ticked on the button leave. A filing
reopened and submitted again shows «پیش از آخرین تغییر» beside its older requests, and a new press names the previous one. Voiding or
reopening a filing withdraws nothing already sent. An answer from outside never moves the filing; each step is a line of its history.
Setting one up, and what is sent: [outbound-requests.md](outbound-requests.md) §2.1 and §7.1.

**To another system (V71).** A live need — from a filing or an alarm — can be sent to another system
with a button on its page («ارتباط با سامانه‌های دیگر»): a work order, a requisition, whatever an
administrator defines, in our standard envelope or in the target's own keys. The request names the
form and the filing a need came from; it never changes the need, and voiding the filing does not
withdraw a request already sent. The contract is [outbound-requests.md](outbound-requests.md); the
tables, [schema.md](schema.md) «Requests to other systems (V71)».

## Where a new field type is offered

A type is considered on five surfaces: a class parameter, an asset's own parameters, a
log-sheet question, a form field, and a form line column. `asset` and `lines` are not class
parameters and not an asset's own parameters. `lines` is a form field. `asset` is a form
field, a line column, and a log-sheet question. `calculated` is a class parameter, a log-sheet
question and a form field — never an asset's own parameter and never a line column.

<a id="dependent-fields"></a>
## A field that waits for another answer (2026-12-31, no migration)

«وابسته به پاسخ فیلدهای دیگر», in the editors of a class, a form, and the questions of a template or a custom round. A field can be **shown**
(«نمایش داده شود»), **enabled** («فعال شود») or made **required** («اجباری شود») while up to three conditions on other fields of the same page hold, all of them or
any of them. A condition compares a choice, a tick box, a number or a text, asks whether the other field is answered, or asks for its **status**: «دما در هشدار
یا خطر است».

| What the operator meets | |
|---|---|
| shown | the field is absent until the condition holds, then appears in its place |
| enabled | the field is seen, locked, with the reason under it: «فقط وقتی وضعیت یکی از: روشن» |
| required | the star appears, and the final submission asks for it |

- **An answer to a field that is no longer asked is not stored.** While the page is open it is kept, so a slip costs nothing: choosing the first answer again brings it
  back. A line names the answers that will not be saved: «پاسخ «علت خرابی» با ذخیره حذف می‌شود، …». Its photographs go with it.
- The server decides again on every write and **removes** such an answer instead of refusing the form.
- «اجباری» on a field that waits means required while it is asked. A field nobody was asked never holds a form or a round back.
- Chains work (up to three long): when B is not asked, whatever waits for B is not asked either.
- A record that was not asked something says «پرسیده نشد» on its page instead of a blank.
- A calculated field may wait for a condition, but nothing can wait for a calculated field.
- A condition left half-written (no field, no comparison, no value) is refused when the field is saved.
- It cannot be used in the columns of a line group or in the fields of a stage after a lookup.
- **A form or a round that has one needs the app of 2026-12-31 or later**: an older one is refused before it starts («نسخهٔ جدید برنامه لازم است»,
  `conditional-v1` on `X-Client-Features`), and whatever it had already started is delivered. Update every tablet before using the first one.
- The condition is frozen with the form's version and with each round, so a change applies to what is started afterwards.

The stored shape and the exact rules are in [schema.md](schema.md) «`dependsOn`»; the shared cases both programs run are in `field-rule-vectors.json`.

## A calculated field (2026-12-17, no migration)

«محاسباتی (فرمول)» is a value the **server** computes from other number fields of the same owner
and constants. It is offered on a class parameter, a template's or a custom sheet's question and a
form field. Nobody types it.

**What it computes.** One operation — جمع `sum`, تفریق `subtract`, ضرب `multiply`, تقسیم
`divide`, کمینه `min`, بیشینه `max`, and since 2026-12-31 میانگین `average` — over two to eight operands (`subtract` and `divide` exactly
two), each either a **number field of the same owner** or **a constant** («عدد ثابت», e.g. `1.5`,
`0.998`). At least one operand is a field. The result has 0–6 decimals («تعداد اعشار», default 2).
Examples: a differential pressure `p_out − p_in`; power `A × 0.38 × 1.73`; the sum of three
questions plus a fixed 10. It is stored in `validation.calculation`:

```json
{"calculation": {"v": 1, "op": "multiply", "scale": 1,
                 "operands": [{"field": "p_out"}, {"const": "1.5"}]}}
```

<a id="formula-groups"></a>
**A group inside the formula (2026-12-31, roadmap §85, no migration).** An operand may be a group: one operation over two to eight
fields and constants, one level deep, at most three groups in a formula. «میانگین(دما ۱، دما ۲، دما ۳) × ضریب» and
«(A − B) ÷ C × 100» are written this way. A group is not rounded; only the end result is, to the field's own decimals.

```json
{"calculation": {"v": 2, "op": "grouped", "scale": 2,
                 "expr": {"op": "multiply", "operands": [
                   {"group": {"op": "average", "operands": [{"field": "t1"}, {"field": "t2"}, {"field": "t3"}],
                              "skipEmpty": true, "minAnswered": 2}},
                   {"field": "factor"}]}}}
```

**Leaving out empty inputs** is a tick for `average`, `min` and `max`, with the least number of answers needed. It is **off by
default**: the average of two thermometers called the average of three is a wrong number that looks right. Without it, or with too few
answers, the value is `MISSING_OPERAND`.

A formula that needs neither a group nor the tick is stored exactly as before, with `v: 1` and the same `formulaHash`, so an old record
saved again gets no revision. An app that does not know the new shape shows no preview and still delivers its work: the server computes.
The six editors share one block; a field inside a group is guarded like any other operand.

**What is stored.** On every write path — the tablet's sync and progress push, the panel's asset
dialog, the round's questions and a form filing — the server discards whatever the client sent
under the key and stamps:

```json
{"type": "calculated", "value": "0.85", "state": "OK", "formulaHash": "sha256:…"}
{"type": "calculated", "state": "UNAVAILABLE", "reason": "MISSING_OPERAND", "formulaHash": "sha256:…"}
```

`reason` is `MISSING_OPERAND` (an operand field unanswered — **never read as zero**),
`INVALID_OPERAND`, `DIVIDE_BY_ZERO` or `OVERFLOW` (more than 15 integer digits). When none of its
field operands is answered the key is absent, so an untouched asset stays untouched. The value is
a decimal string computed with `BigDecimal` (division at 12 decimals, one final `HALF_UP`), never
a float. The same unchanged answers write the same bytes, so a re-save is not a revision.

**Bands.** «حد هشدار» and «حد خطر» judge the computed number as they judge a typed one: the
severity, the breach reports, the exception list and the integration API all see it. An
unavailable value is never a breach. An asset may override the bands of a class calculated
parameter. **Alarm rules may name it** like a number (since 2026-12-17; the default rule covers it
too): an alarm is raised on the computed value, and a value that could not be computed neither
counts nor clears ([alarms.md](alarms.md) «A calculated parameter»). A form's asset-parameter line
never offers a calculated parameter — a line row has no operands, so its value could only be
typed. The tablet's «قرائت قبلی» and the asset card's history show the last computed number.

**What it is not.** Never required (the editor refuses it — required-ness belongs to the
operands). Not part of a signature's hash. Not an operand of another formula. An operand must be an
active `number` field of the same owner; a field a formula reads cannot be renamed, retyped,
disabled or deleted while the formula reads it — the page names the formula.

**On the tablet.** The fill form shows a read-only box with a live preview computed by the same
arithmetic (`utils/calculation.ts`, run against the same `calculation-vectors.json` as the
server), the reason when it is unavailable («ورودی ناقص», «ورودی نامعتبر», «تقسیم بر صفر»,
«عدد بیش از حد بزرگ») and the formula. Nothing is sent for it; after sync the stored value is
shown. It does not count toward «x / y پر شده» and never blocks a submit. An older build that
does not know the type draws a text box; the server discards what it sends.

**On the panel.** The fill page shows the stored value read-only with the formula; the detail
pages, prints and Excel files show the value or «— (reason)». A kept (refused) submission is
stored as the device sent it, so its review page recomputes each calculated field from the operands
it carried rather than show the device's text; and anything under a calculated key that the server
did not stamp is shown as «—», never as a number (`CalculatedValues.display`).


## Read-only instruction text (V62)

An instruction is not a field type. On the form's field page («متن فقط‌خواندنی») an
administrator writes plain text, at most 2000 characters, and picks «جای متن»: before one of
the active fields, by its label, or «پس از همهٔ فیلدها» (since 2026-12-12; it used to be a bare
order number nobody could relate to a field). The choice is stored as that field's order, or one
past the last field. Beside the texts, «ترتیب نمایش در فرم» previews the merged order the fill
form shows; on an asset's page it also lists the class's texts, marked «از کلاس», because they
are shown with the asset's and edited on the class. A form holds
at most 20 active texts. «برداشتن» retires the row; it is not deleted, and a filing that
already froze the text keeps that copy.

The text is placed by order among the fields. At the same order it is shown immediately
before the field. **A text never moves a field** (2026-12-12): the panel and the tablet show the
fields in their own order and put each text immediately before the next field the frozen layout
names that this form has; a text with no such field closes the list. Until then every field the
layout did not name was appended after everything, so a class text pushed each parameter an asset
adds of its own to the end of that asset's form (AGENTS.md #282). Frozen layouts need no change:
the same layout is read by the new rule. It has no key, so it is not an answer, not required, and it does not change
completion, exports, alarms or a signature. Line breaks are kept and the text is escaped.

The catalogue publishes the order as `layout` on the schema version. A form with no
instruction leaves `layout` null, and a version that already matched is reused. The first
save of a filing copies that layout onto `layout_snapshot`. Editing the text afterwards
publishes a new version and does not change a filing already open.

A tablet declares `X-Client-Features: layout-v1`. A **new** filing of a form that has an
instruction is refused with `409` and code `CLIENT_UPGRADE_REQUIRED` («برای این فرم نسخهٔ
جدید برنامه لازم است.») when the header does not include that token. A filing that already
exists stays deliverable. The panel does not send the header; it always shows the text.
A form with a field that waits for another answer asks for `conditional-v1` in the same way. Calculated fields are not part of this.

The same text can be placed on a class's parameters, on one asset's own parameters
(`/asset-entries/{id}/parameters`), and among a template's or a custom sheet's questions.
A round freezes those texts into `log_sheets.layout_snapshot` when it is raised. The bundle
sends that copy as `layout`. A tablet that does not send `layout-v1` is refused the bundle,
and a claim, with `409` and the same code («برای این کار نسخهٔ جدید برنامه لازم است.»).
Work already on the device still delivers. The panel shows the text on the fill page; the
round's detail page is about recorded values and does not repeat it, while a form filing's detail
page lists the text the filing froze in its own «متن فقط‌خواندنی» card. An asset's own text is
placed among its class's parameters: a parameter the asset adds of its own is not a place one can
be put before. See [log-sheets.md](log-sheets.md).

## Line groups

A form keeps its header fields and may add several repeating groups. Each group is one
field of data type `lines`. The type is offered only on an ad-hoc form. A class parameter
and a log-sheet question stay one value per key: a round's asset row is already the line,
and a patrol observation list is a form.

`validation.lineKind` is `FREE` or `ASSET_PARAMETERS`.

- `FREE` columns are ordinary field types: text, textarea, number, select, checkbox,
  lookup, lookupmulti, image and asset. A lookup or asset column uses the same
  `capture = ONLINE` rule as a header field. An online-only lookup column stays in the
  form's searchable lists and is left out of the device lease. An offline lookup column
  is leased. Parent filtering and unlisted codes on a column are not part of this shape.
- `ASSET_PARAMETERS` names a header asset field (`assetFieldKey`). Each row picks one
  parameter of that asset's class. Deleted class fields are omitted. A parameter key may
  appear once. The fill page does not offer a key already chosen on another row of the
  same group, and the server still refuses the save if one is repeated. The reading is
  the parameter itself, stored as `parameterValue`: the fill
  page shows that parameter's warning and danger band — the asset's own band when the
  equipment re-bands the class — and a full submit requires the value
  («مقدار پارامتر لازم است.»). No author column is required. Extra columns (a note, a
  photo) are optional and are not coloured. A free group is not coloured. A group that
  already has one `followsParameter` column keeps that column as the reading. An entry
  limit is refused on a draft and on a final submit, on the server and on the tablet while
  the value is being typed. A warning or danger band is stored and marked
  `parameterSeverity`, with the band text in `parameterBand`. A changed value is judged
  against today's effective parameters, including the asset override, and the other answers
  of the same group are the siblings a state gate reads: a gate on `state` sees the row
  whose parameter is `state`.   An unchanged value keeps the severity and band already
  stamped, so a later retune does not re-judge a resend. A number parameter may also carry
  `validation.rateOfChange.maxDelta` (حد تغییر نسبت به قرائت قبلی), including a limit set on that
  asset rather than on its class. Empty means only the band
  applies. When a previous accepted sample of that asset and parameter exists and the absolute
  difference is greater than the limit, the row is stamped `DANGER` and the band text says
  «تغییر نسبت به قرائت قبلی». The row also stores `parameterBreachCause`: the band
  (`BAND_WARNING` or `BAND_DANGER`), the rate (`RATE`), or both. No previous sample leaves the
  band as the only judgement. The accepted sample copies that cause, and the alarm shows it
  beside the value. That same accepted sample is what a log sheet's info mark and the tablet
  show as the previous reading of the parameter.
  On submit or restore, each answered class parameter (`number`, `select`, `multiselect`) becomes
  one active `form_parameter_readings` row and the existing alarm queue re-judges that pair.
  A draft does not. Void and reopen mark the row inactive and re-judge, so the sample leaves the
  run. Approve and unapprove leave it: the filing is still an accepted reading. A free group and
  a header asset with no parameter value write no row. The colour on the form stays the band;
  the supervisor sees the alarm in «آلارم‌ها», and the detail links to the form when that filing
  is the newest reading. The saved form shows those rows
  as a table: parameter, value, unit, the band and the status word «هشدار» or «خطر».
  The value text and that word use the same orange and red as a log-sheet reading, with a
  right border on the value. When the catalogue is missing, the stored `parameterSeverity`
  is still the colour. While editing, the outline and the helper carry that colour. A
  dangerous reading that the server will accept is not an input error; only an entry-limit
  refusal is. A lookup, an asset or a file is shown as its label or a count. A stored
  object is never printed as text. A number is entered as a number and shows that band.
  A select or multiselect is entered from its options and shows which of those options
  are a warning or a danger. An image, audio or video parameter is captured
  with the same attachment control as a header file of that type. The reading is stored as
  attachment ids on the reading key, and the upload is accepted for that key once the row
  names the parameter's type. Until the header asset is chosen, the parameter,
  its value and the other cells of the group stay disabled, on the panel and on the tablet.
  Changing the header asset clears the parameter choice. The column editor shows فهرست مرجع,
  گزینه‌ها, پوشش تجهیز, فقط آنلاین and مقدار پارامتر only for the column type that uses them.
  مقدار پارامتر is offered only on an asset-parameter group, and only on a text, number,
  select or checkbox column.

Several groups sit on one form, for example equipment parameters and observations.
`minRows` and `maxRows` are the author's limits. The hard maximum is 40. `required`, or
`minRows` above zero, is enforced on a full submit. A draft may be empty.

Choosing the filing unit on the tablet does not create a draft. The form is shown so the
operator can fill it, and the draft row is written when they press ذخیره پیش‌نویس (or send
the form). A file field asks for that save first, because an attachment needs an owner.
The author can لغو a draft on the tablet. That cancel deletes the author's draft on the server
as well: the filing is removed, not submitted. The tablet marks the row for discard before anything else, so a
save already in flight cannot leave a server draft and a later pass cannot send it as a
final filing. The local row stays until the draft lane runs, including when the device
looks offline: an in-flight save can still return a server id after the network drops, and
deleting the row first would leave that draft on the server. The lane calls
`POST /api/forms/drafts/discard` (the same authority as saving a draft). A known server id
is sent as `submissionId`. A row that never received one is sent as `localId`, so a save
that landed and whose answer was lost is still removed; not-found means nothing was stored
and the tablet may then delete its copy. While that call cannot reach the server, the
local row stays. Either way the author's `DRAFT`, its files and its review history go
with a successful discard. A local final that
has not yet reached the server is turned back into that discard. A filing the server
already accepted stays submitted. The cancel is not upserted again while it is pending. The questions list shows
«فقط آنلاین» or «آنلاین و آفلاین» for a lookup or asset field. Other types are not a
capture choice. Number fields use the class warning and danger ranges, and «تاریخ و ساعت»
is a field type with its own window, the same editor the class fields use.

The stored value is an ordered list of objects. `rowId` is minted by the client and kept,
so a photo and a later edit name the same row. A row that carries an answer and has no id
is refused (`Line row needs an id:`), and a repeated id is refused. The server does not
mint a fresh id on each save: that would orphan the photo already uploaded for the row.
Empty rows are not stored. The group definition freezes with the field snapshot on the
first save. An unchanged parameter key keeps the label already stamped, so a class rename
does not rewrite history. A parameter that has left the class keeps the reading, the
severity and the band already stored. A different value for that retired key is refused
(`Asset parameter is no longer on this equipment:`): it cannot be re-checked, and dropping
it would lose the only copy. A new key must exist on the current effective parameters of
the asset. A parameter row with no resolved header asset is refused.

A photo on a row is an attachment whose `field_key` is the group and whose
`line_row_id` and `line_column_key` name the cell (V39). Header files and every log-sheet
file leave both null. The per-cell count uses that pair. A late upload is accepted only
when that row's cell already names the id. Final submit with `requireUploadedMedia`
requires every named id — a header file, an image column, and a parameter whose type is
image, audio, video or signature — to exist on this filing in that same cell. A draft may
name an id that has not been uploaded yet. An id that already exists on another filing, or
on another cell of this one, is refused with the same message as a missing header file.

Panel search of an asset column is the field's asset URL with `column`. Parameters of the
bound asset are `GET /forms/{id}/line-parameters` before a draft and
`GET /form-submissions/{id}/line-parameters` after it (the first only for a form this person may fill), both under
`POST:/form-submissions/draft`. The tablet uses
`GET /api/forms/{id}/fields/{key}/parameters?assetId=`, reusing `GET:/api/forms/{id}`,
and the same assets URL with `column`. Signature, location, video, audio and a nested
group are not column types.

## Date and time limits

Ad-hoc datetime fields expose two optional constraints:

- `dateTimeRange: { min?, max? }`: inclusive fixed UTC epoch-millisecond limits, edited with
  the local Jalali picker in Tehran time. Either side can be omitted. Every calendar of the panel
  and the tablet opens on, shows and stores the site's clock, whatever zone the device is set to.
- `dateTimeRelative: { beforeMinutes?, afterMinutes? }`: inclusive bounds around recording
  time. Minutes are integers from 0 to 5,256,000. Blank means unbounded; zero is a real bound.

When both are configured, the value must satisfy both. The editor rejects inverted dates,
invalid dates, negative minutes and excessive minutes. Other field types do not retain these
constraints. Existing definitions without these keys remain unrestricted. Requiredness is
unchanged: an optional empty date can be saved, but an answered date outside its window is
refused in both draft and final paths. The UI gives Persian feedback and the service validates
again against the server-owned frozen schema.

For **mobile forms**, recording time is the `deviceTimeAt` captured when the user saves or
finalizes. The PWA uses its existing `serverNow()` clock (server offset when available), captures
it once for validation and persistence, and reuses it on delivery/retry. A form recorded at
10:00 with a date of 09:58 and a five-minute lookback remains valid when synced at 14:00.
A later deliberate edit/finalization is a new recording time and revalidates the answers.
Panel writes use server time. Legacy mobile requests without deviceTimeAt use server time.
A final submit also carries `clientClockOffsetMs` and `clientClockBehindMs` (V81). They are listed at
[`/clock-reports`](reports.md#clock-reports) when the tablet's clock was wrong, and decide nothing.

The client-provided time is a business rule reference, **not proof of when work occurred**.
It does not control access, lifecycle, server timestamps or audit attribution. An arbitrary
JSON client can claim another device time; preventing that would conflict with accepting
unattested offline recording time and needs a separate trusted-device design.

## The filing list as an Excel file (2026-12-08)

«خروجی اکسل» on «همهٔ ارسال‌های فرم» and on each form's own list
(`GET /form-submissions/export`, with or without `formId`) writes the list's rows — the same form,
status, scope and order (`updated_at DESC, id DESC`), every page of them up to the export
ceiling — under the same authority as the page it sits on: `GET:/form-submissions/all` without a
form, `GET:/form-submissions` with one ([security.md](security.md) §4).

- **One form's file carries the answers**, one column per question in the form's order and with
  today's labels. A key the form no longer has keeps a column of its own after them (by key), so an
  old filing's answer is never dropped. Answers are written as a reader sees them
  (`AnswerText`, shared with the asset parameter report): an asset as its label and code, a
  reference-list answer as its label and code, a multi-choice joined with «، », a line group as
  «N ردیف», attachments as «N پیوست» and a signature as «امضا» — never a raw map. **Cells are
  typed by the question** (2026-12-20, `FormSubmissionExportService.answerCell`): a `datetime`
  answer — stored as `{type:"datetime", epochMs}` — is the plant's Jalali date and time
  «1405/09/28 08:21» (Asia/Tehran), where the file used to print the stored map with its epoch
  milliseconds; a `number` / `integer` answer is a numeric cell, so it sums and filters; a yes/no
  is «بله» / «خیر». A value that does not have its question's shape (an old filing, a type changed
  since) falls back to its text rather than being dropped. A bare number is never guessed to be a
  date.
- **A form looked up by number adds the permit's own columns** after «آخرین تغییر» when any
  listed filing carries them: «شماره», «شروع اعتبار», «پایان اعتبار», «تأییدکننده», «زمان تأیید»
  and «بسته شده در» — the frozen number and window and the approval, each time in Jalali, so the
  file answers «which permits were in force on the 28th» without opening a filing.
- **Each line group is a sheet of its own** (2026-12-13), named after the group (made safe for
  Excel: `: \ / ? * [ ]` replaced, 28 characters, a number added when two names meet). One Excel row
  per line, in the filings' order: «شناسه ارسال», the filing's status, final time and unit, the
  row's number; for an `ASSET_PARAMETERS` group the header asset, the parameter (its label stamped
  on the row), **the reading — a number cell when it is one, so it sums and charts** — its unit, the
  verdict stamped when the line was saved (عادی / هشدار / خطر) and why it breached
  (`ReadingBreachCause`, including a rate jump); then the group's own columns. Before this, the
  values an asset-parameter form exists to collect were in the file only as «N ردیف». Only the
  form's **active** groups get a sheet: a retired group's answers stay the «N ردیف» cell of the first
  sheet. Each sheet stops at the export ceiling with the same note, and line rows are collected only
  up to one past it. The whole-plant file has no line sheets.
- **Every form at once has the list's columns only** (id, form, status, reporter, both units,
  final submission, last change): different forms share no questions.
- **The answers are read apart from the list.** The list query never reads `form_data` (issue
  R-20); the file must, so it reads the listed filings by id in chunks of 500 and clears the
  persistence context between chunks — a large file does not keep every filing's jsonb in memory
  as entities.

## Approval policy (V74)

Each form says whether its filings need a supervisor's approval. It is set on the form's fields
page, in the card «تأیید و استعلام فرم», and stored in `form_definitions.approval_policy`:

| Policy | Persian | What a final submit means |
|---|---|---|
| `NONE` | بدون تأیید | Accepted at once. «تأیید» is refused for its filings; void and reopen work as before. |
| `OPTIONAL` | تأیید اختیاری | Accepted at once, and a supervisor *may* approve. This is every form before V74 and the default. |
| `REQUIRED` | نیازمند تأیید | Delivered but **not accepted** until a supervisor approves it. The list and the filing page say «در انتظار تأیید». |

**The policy is frozen onto the filing at final submit** (`form_submissions.approval_policy`).
Changing the form later does not re-judge a filing already delivered, the same rule as a round's
frozen schema. A filing submitted before V74 has no stored policy and reads as `OPTIONAL`.

**«Accepted» is one predicate, `FormApprovalPolicy.accepted`**: `APPROVED`, or `SUBMITTED` when
the frozen policy is not `REQUIRED`. Everything a filing *causes* reads it: maintenance needs
raised from the form (V58) and form-line alarm samples (V40, `FormParameterReadingService`). So a
`REQUIRED` filing raises no need and feeds no alarm until it is approved, approving it raises
them, and «لغو تأیید» or a void withdraws them in the same transaction (AGENTS.md #307).

**Rules under `REQUIRED`**, all in `FormSubmissionService.review` and nowhere else:

- **Who may approve** is the form's setting «تأیید ثبت‌کننده» (V76, below). By default a
  supervisor of the unit who filed it may approve it; with «تأییدکننده باید شخص دیگری باشد» (four
  eyes, V74's only behaviour) the approver may be neither the person who filed it nor its last
  editor, even when that person supervises the unit, and the page hides «تأیید» and says why.
- **A reason is required** to void it («ابطال») or return it for correction («بازگرداندن برای
  اصلاح»). It is the only thing the filer is told. Since 2026-12-31 voiding asks for it **under every policy**
  («برای ابطال ارسال فرم، نوشتن دلیل لازم است.»); returning still asks only here.
- **An approved filing may be voided directly** («ابطال مجوز»): revoking a permit in force must
  not need an administrator's «لغو تأیید» first. The void clears the approval. Restoring a voided
  filing («بازگردانی») returns it to «در انتظار تأیید», never to approved.
- Reopening an approved filing still needs «لغو تأیید» first, as for every form.

On the panel list «همهٔ ارسال‌های فرم», the status filter has «در انتظار تأیید»
(`status=AWAITING_APPROVAL`), and «ثبت نهایی» then lists only accepted ones, so no row appears
under two statuses. The Excel file follows the same filter (`FormSubmissionListFilter`). The
index `idx_form_submissions_awaiting_approval` serves that filter.

The tablet receives `approvalPolicy` with the catalogue and shows «این فرم پس از ارسال باید توسط
سرپرست واحد تأیید شود» before the operator sends it. Its history labels such a filing «در انتظار
تأیید» until the server answers `APPROVED`.

## Where a form is filed, and who approves it (V76)

Two settings on the same card, «تأیید و استعلام فرم», each a pair of radios that always posts a
value; both are read **when a filing is started or approved**, never frozen onto a filing.

| Setting | Choices | What it does |
|---|---|---|
| «محل ثبت» (`tablet_filing_allowed`) | «تبلت و پنل» / «فقط پنل» | «فقط پنل» stops the tablet starting a filing of the form. |
| «تأیید ثبت‌کننده» (`approval_by_filer_allowed`) | «ثبت‌کننده هم می‌تواند تأیید کند» (default) / «تأییدکننده باید شخص دیگری باشد» | For a `REQUIRED` filing: whether a supervisor who filed it — or edited it last — may approve it. The approver must be a supervisor of the filing's unit either way. |

**A permit is filed in the panel by default.** Switching «استعلام با شماره» on for a form that had
none makes it «فقط پنل» unless the same save chose «تبلت و پنل» against what was stored, and the
save says «این فرم فقط از پنل ثبت می‌شود». V76 applied the same rule once to every existing form
with a lookup.

**What «فقط پنل» does on the tablet.** The form stays in the catalogue (`tabletFiling: false`), so
a draft already on the device still opens; its card says «فقط از پنل ثبت می‌شود» and has no «فرم
جدید». The server is the boundary: `FormSubmissionService` refuses a **new** filing from the mobile
API — a draft or a create-on-submit with no submission on the server — with `VALIDATION_ERROR` «This
form is filed from the panel only.» (Persian through `ErrorTranslator`), which the tablet keeps on
the device as failed, with what was entered, and never deletes. A draft the server already holds is
not refused: it was started while the tablet was allowed, and stranding it would be the one kind of
loss this setting must not cause.

**A lookup form is online-only on the tablet** (`onlineOnly: true` in the catalogue, for every form
with a lookup profile). When «تبلت و پنل» is chosen for one, the tablet starts a filing and presses
«ارسال نهایی» only while it can reach the server: the number's uniqueness and the permit's window
are the server's to judge at once, and a permit queued offline would be one the issuer believes is
sent. Offline, «فرم جدید» is disabled with the reason, an open draft stays editable and is saved on
the device, and «ارسال نهایی» is disabled with a banner; nothing is queued. The gate is
`formFilingGate` in the PWA's `utils/formVerification.ts`, judged when the page opens so a
connection that drops mid-fill never locks what is being typed.

## Looking up an approved filing by number (V74, roadmap §60)

The scenario: an HSE officer files a hot-work permit in a unit; a supervisor of that unit who did
not file it approves it; a safety operator at the work types or scans the permit's number on a
tablet, sees whether it is valid **now** and what it allows, and records «شروع کار». The same card
on the fields page («تأیید و استعلام فرم») switches it on for a form. **It requires the
`REQUIRED` policy**, enforced by `ck_form_definitions_verification_requires_approval` as well as
the form: a lookup that could answer «معتبر» for a filing nobody approved would be worse than none.

### The number

| `numberMode` | The number is | Notes |
|---|---|---|
| `FILING_ID` | the filing's id («شناسه»), stamped after the first save | Nothing to type at filing time. Refused once the form already has typed numbers, because an old typed number could then mean another filing. |
| `FIELD` | the answer to one **text** field chosen on the card | Typed by the filer. Required at final submit. |

One function, `VerificationNumbers.key`, folds a number the same way at submit and at lookup:
Persian and Arabic-Indic digits become ASCII, letters are upper-cased, ي/ك become ی/ک, and
spaces, zero-width characters and `- _ / . :` are removed, so «HW-۱۴۰۳/۰۰۱۲» and «hw 1403 0012»
are one number. What is left must be 1–64 letters or digits; anything else is **refused, never
stripped** («HW#12» is not «HW12»). The number as written is kept for display
(`verification_number`), the folded one for matching (`verification_key`).

**A number is unique within its form for ever**, voided filings included
(`ux_form_submissions_verification_key`). A printed permit that was revoked must never come to
mean a new one. Two forms may use the same number; a lookup that matches both answers
«چند فرم با این شماره» and offers the forms. Final submit checks the number **before anything is
changed** and takes an advisory lock on (form, number), so two filings racing for one number get
one success and one «این شماره قبلاً برای ثبت دیگری از همین فرم به کار رفته است» (AGENTS.md #308).
A reopened filing keeps its number while it is corrected; the next submit recomputes it.

### The validity window

Optional: two **datetime** fields chosen on the card, «شروع اعتبار» and «پایان اعتبار». When
configured they are required at final submit and the end must be after the start. They are
stamped onto the filing (`verification_valid_from` / `_until`, epoch ms) at submit. The window is
**half-open**: valid from the start inclusive until the end exclusive, judged on the **server's
clock at the moment of the lookup**. No scheduler marks anything expired, so nothing depends on a
job having run.

### What a lookup answers

`POST /api/form-verifications` with `{number, method, formId?}`. `method` is how the number was
read: `TYPED`, `QR`, `BARCODE` or `NFC` (the NDEF text of the tag, never its UID). A method the
form does not accept is answered as an unknown number. The method is what the tablet claims; it
steers the audit, it is not proof.

| Verdict | Persian | Shown |
|---|---|---|
| `VALID` | معتبر | the form, number, unit, filer, approver, window, the display fields, the latest uses, and the filing id a use needs |
| `NOT_YET_VALID` | هنوز معتبر نشده | as `VALID` but no filing id: nothing can be recorded yet |
| `EXPIRED` | منقضی شده | number, form and end of validity; no contents. With «پس از انقضا: در جست‌وجو نیاید» (`afterExpiry=HIDE`) it answers as an unknown number instead |
| `PENDING_APPROVAL` | در انتظار تأیید | number and form only |
| `UNDER_REVISION` | در حال اصلاح | number and form only (a reopened draft) |
| `REVOKED` | ابطال شده | number and form only |
| `CLOSED` | بسته شده | as `VALID` with «بسته شده در», but no filing id and no stages: a closing stage ended the work (V75). Checked after approval and before the window, so a closed permit never reads as expired |
| `NOT_FOUND` | یافت نشد | nothing — also the answer for a number the caller may not see |
| `AMBIGUOUS` | چند فرم با این شماره | the candidate forms; ask again with `formId` |

**Who may see a filing by number**: whoever holds the permission (granted with `GET:/api/forms`),
and plant-wide scope, **or** access to the filing's unit, **or** to one of the form's units,
**or** to one of the card's «واحدهای استعلام‌کننده» (an HSE unit that checks every unit's
permits). Anyone else is told «یافت نشد», exactly as for a number that does not exist, and the
check is audited as `OUT_OF_SCOPE`. Switching the lookup off answers «یافت نشد» for every number
of the form at once.

The display fields are a whitelist chosen on the card from text, number, choice, checkbox,
datetime, reference-list, asset and calculated fields. Pictures, voice notes, signatures and line
groups are never shown. The display follows the **current** card; the number and the window are
those stamped at submit.

**Every lookup is audited** in `form_verification_checks`: who, when, the method, the verdict and
the filing it matched. **The text that was typed or scanned is never stored**, nor logged. Each
person may make 30 lookups a minute (`app.form-verification.max-lookups-per-minute`); beyond that
the answer is `429 VERIFICATION_RATE_LIMITED`. The answers are `Cache-Control: no-store`.

### Recording a use — a stage with its own fields (V75)

What is recorded against an approved filing is one of the form's **stages**, defined on the card
under «مرحله‌های ثبت پس از استعلام». The scenario they were built for: a hot-work permit is
approved; at the work the safety operator scans it and records «شروع کار» with the start time and
a photograph of the site; later scans record «تست گاز مجدد» with an LEL reading, as often as
needed; the last scan records «پایان کار» with the end time and «محل تمیز و ایمن شد», which
**closes** the permit.

| A stage has | Meaning |
|---|---|
| a label | Its identity: a use names its stage by label, and a stage's uses are found by it. Unique within the form, at most 100 characters. Up to 8 stages; a profile saved by V74 (`useActions`) reads as stages with no fields. |
| «فقط یک بار» (`once`) | Refused once the filing has a use of this stage — by label, so a use recorded before V75 counts. |
| «پس از» (`requires`) | Offered only after a use of that stage. **Only an earlier stage** may be named, so the rules can never form a loop. |
| «بستن فرم» (`closes`) | Implies `once`. Its use sets `form_submissions.verification_closed_at` / `_by_use_id`; every lookup after it answers `CLOSED` and nothing more is recorded. Voiding still works; a closed permit is not reopened by a stage. |
| «پس از مقدار خطرناک» (`blockedAfterDanger`) | Names one earlier stage that measures something. While the last use of that stage holds a value in its danger band, this stage is not offered and is refused, with the reason; a clean reading releases it. Judged under the filing's lock, like `requires`. The verdict stays `VALID`: a reading revokes nothing, a supervisor does. |
| fields | Up to 8, from a closed set: «تاریخ و ساعت» (`datetime`), «متن کوتاه» (500 characters), «متن بلند» (2,000), «عدد», «بله / خیر», «انتخاب از فهرست» (up to 30 options), «انتخاب از فهرست مرجع» (`lookup`) and «چند انتخاب از فهرست مرجع» (`lookupmulti`, up to 20 — «پرسنل انجام‌دهنده»), «تجهیز» (`asset`), «عکس» (up to 3 per field), «ویدئو», «صدا» and «امضا» (one each). A reference-list field names its list in the card's «فهرست مرجع» column; the save refuses a list that does not exist. Each may be required. A field's key (`f1`, `f2`, …) is kept when the card is saved again, so a use recorded earlier still names its field. |

`POST /api/form-verifications/uses` takes `{submissionId, checkId, action, note, clientActionId,
values}`: `action` is the stage's label, `values` its answers by key — a date and time as
`{type:"datetime", epochMs}` or epoch ms, a number (Persian digits accepted), a boolean, an option
exactly as listed, a file field (photograph, video, sound, signature) as the ids of uploaded
files, a reference-list field as the chosen codes, an asset as `{assetId}`. A required field left
empty, an option not listed, a number that does not parse, a key the stage does not have
(«فیلدهای این مرحله تغییر کرده است؛ دوباره استعلام کنید» — the card changed since the lookup) are
refused with the field's label. The note stays, at most 1,000 characters.

<a id="stage-limits"></a>
**Limits on a stage's number (2026-12-31, roadmap §60, no migration).** A «عدد» field of a stage may carry the entry range and the
warning and danger bands of a form's number field, in the same shape and built by the same code (`FieldValidationSupport`).

| The value | What happens |
|---|---|
| outside the entry range (LEL of −2 or 250) | refused with the field's name and the range; nothing is written |
| in the warning or danger band (LEL of 25) | **recorded** and marked in red on the tablet and on the filing's page. A dangerous measurement is the one that must not be lost |

The server judges once and keeps `severity` beside the bands in the use's `stage_fields`, so a band edited later never judges an old use
again. The tablet shows the limits under the box while typing, as a hint only. No alarm is raised: a stage names no asset
([roadmap §60](roadmap.md)).

**The richer types take the form's own value shapes** (2026-12-20, no migration), resolved by the
server and never by the tablet (`FormVerificationService.resolveChoices`): a reference-list code is
stored as `{code, label, state}` with the **list's** label at that moment, an asset id as
`AssetValues.resolved` with the register's code and name. A code or asset that is not active now —
a retired person, a removed asset, a code nobody listed — is **refused**, not flagged as a form's
lookup answer is: a stage is recorded online with the person on the screen, who can choose again.
Both are searched on the server through the lookup — `GET
/api/form-verifications/checks/{checkId}/list-items?stage=&fieldKey=&q=` (the stage field's list
only, active items, 20 at most) and `…/assets?…` (the plant-wide asset search of V56, two letters
or more, an asset's code, name and tag and never its readings; **or only the issuing unit's assets**, below) — with the same guards as a stage
file: the caller's own lookup, at most 30 minutes old, a filing that authorises a use, a field of
that type. Nothing of a list or the register is stored on the tablet for a stage. **A signature
carries no hash** of what it covers, unlike a form's: a use is written once and never edited, so the
drawing is bound to the use's own person and server time by being in the same row.

**An asset field may be limited to the unit that issued the filing** (2026-12-26, no migration). «محدودهٔ جستجو» beside the
field: «همهٔ تجهیزات فعال کارخانه» (the default, and what every field stored before means) or «فقط تجهیزات واحد صادرکنندهٔ فرم و
زیرواحدهایش», stored as `unitAssetsOnly: true`. The unit is the filing's, **not the verifier's**: a safety officer or a guard has
no equipment. An asset counts as the unit's by its place or by one of the unit's templates. The rule is in `resolveChoices`
as well as in the search, so another unit's asset sent directly is refused and nothing is recorded. The lookup's answer carries
`unitAssetsOnly: true` on such a field, only so that the tablet's hint can say where it searches; an older app is limited all the
same and says «کل کارخانه».

The server **locks the filing** (the lock void and unapprove take), judges it again at that moment,
**judges the stage's rules under the same lock** — so two tablets pressing «پایان کار» at once give
one use and one «قبلاً ثبت شده است» — and records the use only if the filing is still `VALID`, at
**server time**. A date and time *entered* in a stage is the person's declaration («the work
started at 08:10»), stored as given; the use's own time is the server's. The values are stored on
the use (`stage_values`) with a copy of the stage's fields as they were (`stage_fields`), so a card
edited later never relabels an old use. **The approved filing's own answers are never changed by a
stage.** The same (person, `clientActionId`) returns the use already recorded. The answer carries
the stages as the filing now stands, so the tablet offers the next step without a second lookup.

**Files** — photographs, and since 2026-12-20 a video, a sound recording or a drawn signature — are
uploaded *before* the use, one request each, to `POST /api/form-verifications/files` (multipart
`id`, `checkId`, `stage`, `fieldKey`, `file`, optional `width`/`height`), while the filing is `VALID`
and within 30 minutes of the person's own lookup. The field's type decides the kind the bytes must
sniff as (`VerificationStage.fileKind`: a photograph and a signature `IMAGE`, a video `VIDEO`, a
sound `AUDIO`; WebM is resolved by the field, as on the form path) and the kind's own size ceiling;
a use refuses a file of another kind.
They are stored in `attachments` owned by the lookup (`verification_check_id`, with
`form_submission_id` empty, so no filing reader — the filing page's attachments, the integration
API, a reopen — ever sees them) and are **claimed** by the use that names them
(`verification_use_id`). A use may claim only photographs this person took on one of their own
lookups of this filing within that half hour, for that stage and field, not claimed yet; any other
id is refused with «عکس «…» برای این استعلام بارگذاری نشده است؛ دوباره عکس بگیرید». At most 9
unclaimed photographs per lookup and field. The uploader may delete an unclaimed photograph (a
retake); a claimed one is evidence and is never deleted by hand. The nightly attachment sweep
removes unclaimed ones older than the grace period.

The panel's filing page shows the number, the verdict now, the window, «بسته شده در» with the
closing stage, the number of lookups and the latest 50 uses with who, when, each stage's values
(a reference-list answer as its labels, an asset as its code and name, a file field as «امضا شد» /
«ویدئو ثبت شد» / «صدا ثبت شد» / «N عکس») and its files — a picture as a thumbnail, a video and a
sound as the browser's own player (`GET /form-submissions/{id}/verification-files/{fileId}`, with
the filing page's own authority and scope; a file of another filing is not served through this one).

### On the tablet

«استعلام فرم / مجوز» in the menu (`/verify`, for whoever holds the lookup permission). **Online
only**: it says so when the server cannot be reached and stores nothing. The form selector lists
**only the forms this person may look numbers up in** (`GET /api/form-verifications/profiles`
applies the same scope as a lookup) and defaults to «همهٔ فرم‌های من», or to the one form when
there is only one; the number box offers the scan buttons of the methods the forms accept, and a
scan looks up at once. «ثبت» is offered only for a `VALID` answer received less than five minutes
ago while the server can be reached; an older answer says «پیش از هر اقدام دوباره استعلام کنید»
with a button that does it, and an answer held while the connection dropped says so at once. The
device clock is used only to measure that age, never to judge validity.

The stage selector lists the stages the server says may be recorded now; each one held back is
listed beneath with its reason («پیش از «پایان کار» باید «شروع کار» ثبت شود»), and a closing
stage is marked «(بستن فرم)». A date-and-time field starts at «now» with an «اکنون» button; a
photograph field opens the camera, compresses the picture and uploads it at once, with a
thumbnail that can be removed. A reference-list field searches the server as the person types and
shows each item's code and detail (several at once for «چند انتخاب»); an asset field searches the
plant, or the issuing unit when the field says so, from two letters; «امضا» is a pad whose «ثبت امضا» uploads the drawing; «ویدئو» and «صدا»
record in the app with the camera or microphone and upload when «پایان ضبط» is pressed
(`components/forms/StageRichFieldInputs.tsx`). Required fields are named before anything is sent. A fresh lookup
of the same filing keeps what was entered and the photographs, so an answer that went stale or a
connection that dropped does not cost them; nothing of a stage is stored on the device.

## Printing a filing (V78)

A filing prints with the formats an administrator added to its form («فرمت چاپ» on the form's card); a form with none has no print
button. The rules — what a draft says, line groups, signatures, which version an old filing uses — are in
[printing.md](printing.md).

## Filing-unit enforcement

FormAccessService checks the form's eligible filing units and the actor's current unit scope
on draft creation/update, finalization of an existing draft, and create-on-submit. A plant-wide
capability intentionally permits broader caller scope, but never bypasses form eligibility.
A supplied subjectUnitId does not grant access: the server mirrors reporterUnitId to subjectUnitId.
Invalid scope is refused before mutating the managed filing-unit fields. FormReviewIntegrationTest
covers deserialized crafted JSON with a foreign unit on draft creation, existing-draft finalization
and create-on-submit, and verifies that a refused finalization keeps the original filing unit.

## Delivery and verification

Deploy the backend before the PWA. On first sync after upgrading an old lookup cache, the PWA
replays items from cursor zero to populate parentCode. An interrupted upgrade remains incomplete
and resumes from its committed cursor; partial metadata must not be advertised as a complete list.
No new dependency, external UI asset, database column or Flyway migration is needed for this change.
Validation keys travel in the existing JSONB definition snapshots and form schema versions.
Existing drafts keep their pinned schema; changing the editor does not retrofit them.

Regression coverage includes editor POST/render, database child filtering, device parent-code
payloads, date boundaries and rejected windows, delayed mobile delivery, filing-unit spoofing,
cache-upgrade resume, local recording-time preservation, and panel JavaScript behaviour.
Build/test results and verification limits are recorded in [issue.md](issue.md).

## Offline form recovery (F-02 and F-05)

A new PWA filing normally carries the server-issued `schemaVersionId`. When a stored draft
predates version IDs, the updated PWA sends `legacyFields` from the draft's own frozen fields
on draft upsert and final submission. The server compares the complete definition, including
field identity, label, units, validation, order and version. An existing filing uses its frozen
snapshot. A first filing must match the current or a published definition of that same form.
The server stores its own matching definition. Missing or unverifiable evidence on first mobile
delivery produces a validation refusal. For example, a severity of 3 recorded on a five-point
scale cannot silently become 3 on a ten-point scale. If the old definition was never published
and has changed, open a new form and review the original answers manually. The original remains
available on the device. Older apps without either version or evidence must upgrade for first delivery.

The updated PWA requests `requireUploadedMedia: true` on final submission. The server checks
each referenced image, recording, video and signature against stored uploads for the same
filing, field and media kind before changing the filing to SUBMITTED. Existing API clients
that omit this flag retain the late-upload contract. Deploy the backend before the PWA.
An upload rejected as permanently invalid leaves the filing available for correction.
Transient upload failures stay queued. Saving an explicit replacement records the answer and
queues removal of the previous file in the same IndexedDB transaction. A file reference can
survive a reload even when its bytes are only on the server.

The form queue sends `DELETE /api/attachments/forms/{submissionId}/{id}?fieldKey=...` before
uploading the replacement. It reuses the existing attachment-delete permission and draft edit
scope. Missing files or a mismatched form or field are idempotent no-ops. Unreferenced local
captures can be selected explicitly. Accepted finals follow the existing retention policy.
A final awaiting correction after VALIDATION_ERROR stays on the device until the operator acts.

## Date clearing, validation and last answer saver

The Jalali date/time control offers a clear action for a populated editable value. It writes
the existing null representation. Drafts may still be saved with required fields empty.
A blocked save shows the summary beside the action buttons and marks the affected fields.
The operator can correct the values in place. Date ranges are checked against recording time.
A free-text answer, header or line cell, is at most 8,000 characters and one string, on the draft
and the final alike (roadmap §62; the rule and its reasons are in
[log-sheets.md](log-sheets.md#what-is-refused-and-what-is-only-judged)).

Successful draft and final answer saves record the authenticated saver separately from the
original reporter and approver. The panel detail header displays the saved name. The PWA stores
the local saver with an offline edit and accepts the server's name with an imported filing.
Review, void and reopen operations preserve the last answer saver. V35 recovers historical
savers from submit actions and edits that superseded draft answers. Older records without an
attributable save display an unknown saver in the panel.

## Concurrent edits and incremental form history (V36–V37)

The panel and tablet send the last acknowledged server `updatedAt` as `expectedUpdatedAt`.
Zero identifies a first delivery. The server locks the filing, checks that version and stamps
the next accepted edit or review with a strictly increasing value. A retry of the same draft
save can recover its acknowledgement. At a conflict, the tablet keeps the operator's answers
and pauses delivery, attachment removal and retention for that filing. After comparing the
current server draft, the operator can explicitly save their answers against its version.
A concurrent change during that comparison produces another conflict. A completed server
filing remains visible for comparison and requires a supervisor to reopen it before editing.
Older clients that omit the version retain their old draft-write contract.

Each accepted final records its action key on the immutable SUBMIT entry. A retry from its
actor for the same filing returns the existing result in that cycle. Reopen preserves the
receipt and starts a new cycle. Replaying the old action returns a conflict, including after
another final. Keys erased by reopen before V36 cannot be reconstructed. A mobile final
without a version after reopen requires review on an updated client. A legacy key with no
attributable final actor stays reserved.

`GET /api/form-submissions/changes` uses the existing own-history authority. It returns
`ownerId`, `items`, `removed`, `next`, `through`, `hasMore` and `generation`. The default page size is 50 and the
maximum is 100. The first page fixes the upper bound for the pass. Send `after=next` and
the same `through` on subsequent pages. Once the pass ends, omit `through` on the next
poll. Drafts pass every bootstrap age filter. A fresh tablet requests terminal rows only
within the delivered retention window. An upgraded tablet with previously mirrored open
drafts runs one paged reconciliation of its old cache. Later polls request only changes.
A terminal row that aged out locally is skipped on import, including after a later review.

Each IndexedDB page merge and its per-user checkpoint commit together. Interruptions resume
from the last committed page. A different signed-in user cannot apply an in-flight page.

**A filing that was deleted (V85, issue R-67).** `removed` holds `{id, localId}` for each filing deleted since the position. It shares the author's
counter and the page size with `items`. The tablet deletes a clean copy; one with unsent answers, a waiting file or typed text stays, and its author decides.
Both values must match the tablet's row, because an id is used again after a restore.

**A restored database (V85, issue R-66).** `generation` names the life of the database the positions belong to. The tablet sends it back with its
position, empty when it saved none. From another life, or from beyond the end, the answer is **409 `HISTORY_RESYNC`** and the tablet reads the feed again from the
start, over its retention window. A tablet that does not send the parameter gets the old refusal. `GET /api/form-submissions/held?ids=` (at most 100, under the
same authority) then answers which of the caller's own filings still exist; the tablet asks it about the copies the feed did not name, and **keeps** what the
server lost.

**Evidence for an old definition is compared by value (issue R-71).** A copy that came through a tablet has `10` where the server has `10.0`, and may lack
an order or a version. `FieldDefinitionSnapshot.sameAsCopy` accepts that and nothing else.

**The full-history array is gone (2026-12-17).** `GET /api/form-submissions` used to stream
every filing of the caller, newest first, for tablets older than the changes feed (PWA
`dc03b07`). It had no ceiling and held one connection for its whole length — 136 s for an
operator with 108,000 filings — so a signed-in user could occupy the pool with a few parallel
calls (security.md, «Penetration pass, 2026-12-17»). Once every tablet ran a build that reads
`/changes`, the route was removed: it answers **410** with code `CLIENT_UPGRADE_REQUIRED` and a
Persian message, and reads nothing. A tablet still on an old build loses nothing by it: that
build pulled the array best-effort, caught the failure, and never deleted a local filing because
the array did not name it, so only its «سوابق فرم‌ها» stops refreshing until it is updated.
The catalog loads linked units, active fields, latest schema versions and referenced lookup
lists in batches. Only new or changed field definitions need a new schema version.

## Local retention for form filings

Open drafts, conflicts, pending or syncing finals, and validation refusals awaiting correction stay on the device. Delivered finals follow the synced retention window. All failed finals remain on the device under both configured and legacy policies. An outstanding attachment upload or deletion keeps the filing available until that operation finishes.

### Draft cancellation and parameter history

`POST /api/forms/drafts/discard` checks the filing author and locks the draft. Send the last observed `expectedUpdatedAt`, or the matching `draftClientActionId` when the first save response was lost. Stale and unversioned requests return `CONFLICT`. A reopened filing retains its prior submission, attachments and review history even when the version matches.

### A draft whose answer was lost (2026-12-24)

A save can land while its answer does not. The tablet then does not know which version the server holds, and its next
save, final submission or cancel used to be refused as «نسخهٔ سرور تغییر کرده است», although nobody else had touched
the draft. So the tablet names what it sent and never got an answer to: `unansweredActionIds` on
`POST /api/forms/drafts` and `POST /api/forms/drafts/discard` (at most 20 action ids, additive). When the stored draft was
last written by one of them, or by the request's own id, the version check is passed: what the server holds is what this device
sent. When anybody else has saved since, the last writer's id is different and the request is a `CONFLICT` as before.
The tablet re-saves the draft first in this state, and holds back file deletions until the version is known.
`FormSubmissionConcurrencyIntegrationTest`, PWA `formLostAnswer.test.ts`.

For a numeric line with a rate limit, the baseline is the last accepted reading strictly before the observation, excluding the current filing. Missing, invalid or excessively future observation times use the server time. Approval and withdrawal of approval retain the sample IDs, values and original units. Void or reopen deactivates the samples. Restoring a void reactivates the frozen revision. A revised final schedules evaluation for its new pairs and the pairs removed from the previous revision.

### Recovering mobile input

The mobile editor keeps a local recovery copy keyed by site, operator and form identity and schema. Reopening the same editable form offline restores its inputs. Saving or submitting follows the normal validation and delivery flow. An update to the installed web app waits for the last open tab to close. The timer-based offline session lock defers interruption while an operator is filling a form.
