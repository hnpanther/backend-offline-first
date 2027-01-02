# Performance — what was measured, and what is deliberately left

Everything here is **measured against the running application**, not estimated. Each number says
how it was obtained so it can be reproduced, and each open item says what would make it urgent.

> Numbers were taken on a development machine that was also running PostgreSQL, a browser and
> Maven. Treat them as an upper bound for a dedicated server, and as directly comparable to each
> other — which is what they are for.

---

# 1. How to measure

## SQL statements per request

The panel's list pages are where query counts go wrong, and Hibernate will tell you exactly what
it ran:

```bash
java -jar target/backend-offline-first-0.0.1-SNAPSHOT.jar \
     --logging.level.org.hibernate.SQL=DEBUG
```

Load the page **twice** — the first load warms the connection pool, the statement cache and any
label lookups — then count the `select` lines the second load added to `ProdLog/app.log`. Group
them by table; an N+1 shows up as one table with a count that tracks the row count.

**Turn it off afterwards.** At DEBUG this logger writes a line per statement, which on a bulk
import is tens of thousands of lines.

## Table scans per request, without touching the log level

`loggers` is not an exposed actuator endpoint here, so Hibernate's SQL log cannot be turned on for
a running instance — it needs a restart. Postgres will answer the same question without one:

```sql
SELECT relname, idx_scan + seq_scan FROM pg_stat_user_tables;
```

Snapshot that either side of one page load and the difference is scans-per-table for that page,
which is exactly the shape an N+1 makes: one table whose count tracks the number of distinct rows
rendered. Load each page **twice** and measure only the second, so connection-pool warm-up and
first-touch caching stay out of the number.

**The trap: these statistics are not flushed synchronously.** A snapshot taken immediately after a
request usually does not include that request yet, and the scans turn up in the *next* page's
window instead. The first run of this measurement reported every page's cost against the page
after it — `/locations` at 0 and `/plant-systems` at 264, when the truth was 147 and 164. Sleep a
few seconds between the request and the snapshot. The check that it worked: three pages
(`/locations`, `/operational-units`, `/asset-entries`) have counts recorded in this file from the
Hibernate log, and a correctly settled run reproduces them exactly.

## Request latency

Log in once, keep the session cookie, request the same path a dozen times and take the median.
Any HTTP client will do; the point is to hold the cookie so you are timing the page and not the
login.

## Database round trips

`pg_stat_database.xact_commit` before and after a burst of N requests gives transactions per
request. It is coarser than the SQL log — Open Session In View wraps a request in one transaction
— but it needs no restart and no log level change.

---

# 2. Measured: the panel's list pages

At `?size=250`, the largest page size the toolbar offers. **The default is 25**, so divide by
roughly ten for what an ordinary user sees.

| Page | Table scans | Rows | Notes |
|---|---|---|---|
| `/` (the landing dashboard) | **4** plant-wide / **6** unit-scoped | 2 unit rows | V16. SQL statements, counted from the Hibernate log. The page itself is 4 either way; a scoped viewer pays 2 more for `visibleUnitIds()` — see the passage below. Since measured: **+2** for a plant-wide viewer (the header's plant-at-a-glance line), **+3** for a holder of `GET:/alarms` (the alarm counts) and, since 2026-12-13, **+2** for a holder of `GET:/maintenance-needs` and **+1** for a holder of `GET:/log-sheets` («کارهای مانده»), all fixed-cost `count(*)`s |
| `/asset-entries` | **3** | 87 | The pattern the others were made to copy — batch label maps. Since 2026-12-13 the «وضعیت جاری» column reads live alarms, live needs and conditions for the page's ids — three fixed-cost queries (`AssetCardService.marksFor`), one more than the alarm level and condition it replaced; the log-sheet page pays the same three for its assets |
| `/main-functions` | 250 → **11** | 250 of 1143 | Was the worst page in the panel; see §4 |
| `/plant-systems` | 165 → **2** | 164 | Two label columns, two different formats |
| `/locations` | 152 → **6** | 181 | 147 of the old count were `locations` — parent labels |
| `/log-sheets` | ~120 → **5** → **6** | 115 | 115 of the old count were `locations` — scope labels. The 6th is the responsible-unit column: `operationalUnitLabelsFor` over the ids **on the page**, not `operationalUnitLabels()` over every unit — one query either way, but plant-wide there are hundreds of units and a page references at most 250. Still read a second time on the same render by the custom-sheet picker's unit list, which is a small table read and not an N+1 |
| `/sub-functions` | 88 → **6** | 87 | Four levels of parent fallback |
| `/users` | 50 → **16** | 12 | Roles per row **and** one last-administrator check per row |
| `/operational-units` | 10 → **5** | 4 | Supervisors/operators were already batched (§3); the parent column was not |
| `/my-inbox` | **3** | — | Two lists sharing one scope map |
| `/log-sheet-templates` | **7** | 2 | |
| `/log-sheet-templates/{id}/fields` | *not measured* | 1 | V9. Two reads by construction — the template, then its questions — with no chain to resolve and no per-asset layer. Left unmeasured rather than estimated: every other number in this table was counted on a running instance, and a guess among them would be indistinguishable from one |
| `/log-sheets/{id}/fields` | *not measured* | — | V10, the same page for a **custom** sheet's own questions. The same two reads — the sheet, then its questions — and the question list is loaded **once** and the row being edited picked out of it, rather than fetched again: the table and the edit form must show the same row, and a second query cannot guarantee it. Unmeasured for the reason above |
| `/nfc-fault-reports` | **4** | 42 | Was an **unbounded** read of the whole table — see §3c |
| `/asset-status-requests` | ~24 † | 12 | One `isLatestForAsset` per row — still open, see §4b |
| `/roles` | **2** | 6 | |
| `/asset-classes` | 2 → **3** | 2 | V5 added the parent picker: one more read of the top-level classes, reused for the list's parent-name column rather than read twice |
| `/asset-entries/{id}/parameters` | **4** | 2 | V5. The asset, its class label, then two for the class chain — one for the parent ids, one for every definition across both generations. `editorRows` resolves that chain **once** and derives both the effective and the class-only view from it; calling `effectiveFields` and `classFields` separately would make it six |

### The landing dashboard: four statements, and none of them per unit

This is the first page of every login, and it is the one place in the panel where the obvious
implementation would have been a query per operational unit. A plant has dozens; the real
dataset has around 600. So the cost is fixed by construction:

Counted from the Hibernate SQL log by the §1 recipe (load twice, count the second), on a running
instance against the development database — 232 rounds in one unit and 14 in a second, 10,821
entries:

| Statement | Plant-wide | Unit-scoped | What it is |
|---|---|---|---|
| `lifecycleCensusByUnitCreatedBetween` | 1 | 1 | the eight lifecycle counters, `GROUP BY operational_unit_id` |
| `countBreachesByUnitAndSeverityForSheetsCreatedBetween` | 1 | 1 | `GROUP BY operational_unit_id, max_severity` |
| `operationalUnitLabelsFor` | 1 | 1 | labels for the unit ids **on the page**, not every unit in the plant |
| `OperationalUnitRepository.count()` | 1 | — | the denominator behind «N واحد … هیچ لاگ‌شیتی نداشته‌اند». A scoped viewer's scope set already has a size, so they pay nothing for it |
| `unit_supervisors` / `operational_units` / `unit_operators` | — | 3 | **`visibleUnitIds()`, not this page** — see below |
| **Total** | **4** | **6** | as measured |
| `count(*)` on `log_sheet_templates` (active) and `asset_classes` | 2 | — | added after the measurement: the header's plant at a glance, **plant-wide viewers only** (`DashboardService.plantStructureOrNull`). The sixth figure, units, reuses the summary's `unitsInScope`. Counted by construction, not re-measured; each is one statement whatever the plant's size |

**None of them is per unit**, which is the property that matters: the figures are the same with
two units or six hundred. The totals line and «در انتظار تأیید» are computed in Java from rows
already fetched — not a fifth query, and not a `rows.size()` on something page-capped, which is
the mistake the overview's breach figures were fixed for.

**The scoped viewer's extra three belong to `OperationalUnitScopeService`, not to the dashboard.**
`getAccessibleUnitIds` reads the user's supervised units, then their operated units, and between
them `expandDownward` walks the unit tree. Every unit-scoped page in the panel pays exactly this.
Since 2026-12-26 (issue R-53) that walk is one recursive query that returns ids
(`OperationalUnitRepository.findIdsWithDescendants`); before, it loaded every unit as an entity on
every scoped request.

Page latency, §1's method (one session held, twelve requests, first two discarded, median of ten),
SQL logging **off**:

| Viewer | `/?period=WEEK` | `/?period=DAY` / `MONTH` | For comparison, same session |
|---|---|---|---|
| Plant-wide (`CAP:SCOPE_PLANT_WIDE`) | **49 ms** | 48 ms (MONTH) | `/reports/compliance` 38 ms, `/log-sheets` 117 ms |
| Supervisor of one unit | **37 ms** | 38 ms (DAY) | — |

The three periods are indistinguishable at this size — `log_sheets` is scanned whichever window
is asked for — and the scoped viewer is *faster* despite two more statements, because their
census and breach queries match far fewer rows.

**A cross-check worth keeping.** The dashboard's «جمع کل → ساخته‌شده» for a window and the
`39 لاگ شیت` the log-sheet list reports under the same `dateField=CREATED_AT&fromAt=…&toAt=…`
agreed exactly on the live database. They are different code paths — a grouped aggregate and a
JPA Specification — over one definition of the range, which is the point of
[reports.md §0](reports.md)'s insistence on the half-open named column.

**No index was added, deliberately.** There is none on `log_sheets.created_at`, so the census is
a sequential scan of that table. That is the same plan the compliance report already runs and
[reports.md](reports.md#report-performance-at-scale) measured at **0.8 ms over a synthetic
year** (3,650 rounds): the table grows ~3,650 rows a year, so even a decade is ~36k rows, which
PostgreSQL scans in milliseconds. An index would be paid for on every round generated — the
scheduler's hot path — to speed up a scan that is already cheaper than the page's own rendering.

The breach count is the half that *can* grow, and it does not: the predicate matches
`idx_log_sheet_entries_breaches`, a **partial** index over only the WARNING/DANGER rows.
Breaches are a small minority of readings, so the index stays small no matter how large
`log_sheet_entries` becomes — the same property that makes `/reports/exceptions` the one report
built to be polled.

**What would make an index urgent:** the census crossing ~100 ms, which needs roughly 100× the
current data in `log_sheets` (~350k rounds, a century at the target load, or a site generating
rounds two orders of magnitude faster than this one). Measure before adding it: the fix at that
point is `(created_at)` or `(operational_unit_id, created_at)`, and which one depends on whether
scoped viewers dominate.

**The round's own questions cost nothing on the pages that show them.** `/log-sheets/{id}/fill`
and `/log-sheets/{id}` read them off `log_sheets.sheet_field_definitions_snapshot`, which travels
on the sheet row they already loaded — so a sheet raised from a template with questions adds no
query at all. The fallback to the live owner costs one, and only on a round raised before its
template had any — or on a **custom** round nobody has answered yet, which resolves live by
design until the first answer freezes it. The detail page adds one more for `log_sheet_revisions`:
one query for the whole sheet, because there is one round-level form rather than one per asset.
The questions link in its action bar costs nothing: `canEditOwnQuestions` reads only columns
already on the sheet in hand.

**The users list's unit column is three queries, not one per row.**
`UserUnitMembershipService.findForUsers` reads the supervisors, then the operators, then one
batched label lookup for whichever units those two mention — regardless of page size. Written
inline in the controller it would have been the page's second N+1, on a list that already shows
twenty-five rows with roles per row.

### Deleting a user asks 39 questions in one statement, and most of them seq-scan

`UserRepository.isReferencedAnywhere` is a single statement of 39 `EXISTS` arms over every column
the delete guard knows about, rather than one round trip each. It replaced nine `existsBy…` calls
that covered nine of those columns — the gap was a correctness bug, not a performance one
(AGENTS.md #167). The two arms added with form revisions (V31) are
`form_submission_revisions.recorded_by_user_id` and `superseded_by_user_id`.

**The honest cost.** Of those arms, only a handful are indexed —
`log_sheets.assignee_user_id`, `unit_supervisors.user_id`, `unit_operators.user_id`,
`api_sessions.user_id`, `user_roles.user_id`, `import_jobs.submitted_by_user_id`,
`form_submissions.reported_by_user_id` (`idx_form_submissions_reporter`). The rest,
including `audit_log.actor_user_id`, `log_sheet_entries.filled_by_user_id` and the two
form-revision user columns, are not. So:

| Case | What happens |
|---|---|
| The user **has** worked here | fast — PostgreSQL short-circuits at the first arm that finds a row, and that is the overwhelmingly common answer |
| The user has **not** | every arm must come back false, so the large tables are scanned |

*Not measured*, deliberately: it is an administrator pressing delete on one account, and a number
from this machine would not transfer to a plant database.

**Indexes were considered and not added.** Twenty-odd indexes existing only for this one query
would be paid for on every insert into `audit_log`, `log_sheet_entries` and `attachments` —
the three hottest write paths in the system — to speed up an action performed a few times a
year. If deleting a user ever becomes slow enough to notice, the cheap fix is to index
`audit_log.actor_user_id` alone and re-measure; it is the biggest table in the list by a wide
margin.

**The collapsible filter bar costs nothing and renders no extra markup when it is folded.** It
is `display:none`, applied by a rule the pre-paint script emits, so the controls are still in the
DOM — folding is a display choice, not a second render path, and the page's query count is
identical either way.

**The scan mode costs nothing anywhere.** `log_sheets.scan_mode` is a column on the row every
one of these pages has already loaded, and the device reads it off the bundle it was going to
download regardless. The one place it could have cost something — the tablet asking the server
which mode a round is in — does not exist, because the mode is frozen onto the sheet rather than
resolved through the template.

**Round-level media is served by its own partial index.** `idx_attachments_sheet_field` covers
`(log_sheet_id, field_key) WHERE asset_id IS NULL` — the render and the ceiling check — and being
partial it stays proportional to round-level media rather than to the whole `attachments` table,
which on an operational database is where almost every row lives. The web upload's adoption locks
the **sheet** row instead of the entry row for this owner: one row, for the transaction, the same
shape and the same reason as the per-asset path.

**The integration detail gained one query, and only sometimes.** `sheetForm` resolves through the
same `resolveForSheet` every other surface uses, so a round that froze its questions costs
nothing — the snapshot is on the sheet row. The one query is the live fallback, and the shared
`valuesOf` loop means the per-asset and round-level values are one implementation rather than two
passes over the attachment map.

### Alarm evaluation (V17, V18)

**A completion pays one INSERT.** The round's transaction writes an `alarm_evaluation_requests` row
and nothing else about alarms; everything below runs after the commit, on the alarm thread.

**The evaluation of a round is four queries when nothing is wrong**, whatever the round's size,
however many parameters the default rule covers and however many rules exist: the round's entries
(already needed), every live alarm of its assets (`findLiveForAssets`, served by
`ux_alarms_one_live_per_asset_and_field`), every rule, and every rule's parameter list in one read of
`alarm_rule_fields` (`AlarmRuleService.all()` — an eager element collection read through `findAll`
would have been one more select per rule, and is forbidden anyway, AGENTS.md #192). Each entry's reading is judged from the verdict stored on
the entry itself — `max_severity` / `breached_fields` — with no query. Only an (asset, parameter)
that **breaches** (or, on a void, was normal, or already has a live alarm) asks for its history:
one watermark lookup (`idx_alarms_asset_field_last_reading`) and one history read of at most 200
readings (`idx_log_sheet_entries_asset_id`, returning the entry plus two scalars of its round — not
the round's jsonb schemas). A frozen schema is loaded for an older reading only when its stored
verdict is ambiguous (AGENTS.md #189).

Why it matters: a default rule covers every parameter, and a round is 47 assets × 22 parameters
(roadmap §20). Evaluating every pair would be roughly a thousand history reads per completion —
the pruning is what makes «one rule for everything» affordable. Its correctness argument is in
[alarms.md](alarms.md) §4.

**The dashboard's alarm section is three `count(*)`s** on `idx_alarms_unit_state`, scoped the same
way as the queue. It replaced a ten-row list that needed two batched lookups.

**A state condition costs no query anywhere.** The gate reads a *sibling's value in the same
`form_data` map*, which is already open at the one place severity is computed, so
`EntrySeverityEvaluator` gains an in-memory lookup per answered parameter and nothing else: the
key map is built once per entry rather than once per field, so a 22-parameter asset walks its own
answers once, not 22 times. `thresholdsFor` returns the validation map **by identity** for a field
with no condition — which is every field in service today — so no copy is allocated per reading
either. Nothing in the alarm evaluation changed: it still reads the verdict the gated evaluation
stored.

On the device it costs **no extra subscription at all**, and getting there took a correction worth
recording. `DynamicFormField` already watched its own value to colour it; the gate's parameters
are now read from **that same watch** (`name: [field.name, ...gateSources]`, element 0 is the
field's own value). Two separate `useWatch` calls would have doubled the subscriptions per field,
because in react-hook-form **`disabled` does not prevent subscribing** — `refreshValue` returns
early, so the re-render is suppressed but the callback still runs on every value change. A
22-parameter asset would have paid 44 no-op callbacks per keystroke for a feature almost no field
uses. Merged, the count is exactly what it was before state conditions existed.

Two further rules keep it there: the watched `name` is always an **array of concrete names**, never
a bare `useWatch()` (which sets `watchAll` on the control and turns every change anywhere in the
form into a re-render), and it names only the one or two parameters a gate actually reads rather
than the whole entry. The name array and the gate plan are both memoised — react-hook-form keys
its subscription effect on that array **by reference**, so a plan rebuilt each render would tear
down and re-create one subscription per gated field on every keystroke.

The bundle grew by under a kilobyte gzipped (main chunk 276.43 → 277.23 kB raw, 91.60 → 91.98 kB
gzipped).

*Not measured on an operational database*: the volumes here are bounded by design (breaches are a
minority of readings; live alarms are a minority of assets), and the measurement worth taking
first, if a plant's alarm thread ever falls behind, is the time per `evaluateSheet` in the log
rather than a guess.

### The integration API

**The list endpoint is still a fixed four statements per request**, whatever the filters:
the page, then one batched lookup each for entries, attachments, units and users
(`IntegrationLogSheetService` resolves every dimension once for the whole page — the discipline
the reports use, and for the same reason: at one poll a minute, a per-row lookup is a load pattern
nothing else here produces). The shape filters changed the first statement only; they added no
query and no round trip.

**The four shape filters are correlated `EXISTS`, not joins**, and that is a performance decision
as much as a correctness one. A join from `log_sheets` to `log_sheet_entries` multiplies one sheet
by its 47 asset rows, which breaks the page size, the `count(*)` behind `totalElements` and the
ordering at once; `DISTINCT` would hide the first and leave the planner sorting rows it had just
de-duplicated. A semi-join asks the only question being asked — *does such a row exist* — and
PostgreSQL stops at the first match.

| Filter | Predicate | Served by |
|---|---|---|
| `assets=WITH` / `WITHOUT` | `EXISTS` / `NOT EXISTS` on the entries | `idx_log_sheet_entries_log_sheet_id` |
| `classId` | `EXISTS … AND class_id IN (…)` | the same index, then a filter on the sheet's own rows |
| `assetId` | `EXISTS … AND asset_id IN (…)` | `idx_log_sheet_entries_asset_id` or the above |
| `severity` | `EXISTS … AND max_severity IN (…)` | the same index; `idx_log_sheet_entries_breaches` is partial on `max_severity` alone and may help the `WARNING`/`DANGER` case |
| `scanMode`, `origin`, `unitId`, `templateId` | plain column predicates on `log_sheets` | the row the page already reads |

**No index was added, and the reason is the subquery's bound.** Each `EXISTS` is correlated to one
sheet, so it probes an indexed foreign key and reads at most that round's own entries — tens of
rows, not the table. A composite `(log_sheet_id, class_id)` would shave a filter step off one
filter and be paid for on every insert into `log_sheet_entries`, which is the hottest write path
in the system (one row per asset per round, 47 at a time). If a plant ever polls `classId` over a
multi-year window often enough to notice, that is the index to add — and the measurement to take
first is `EXPLAIN (ANALYZE)` on the list query with the filter, not a guess.

**Every filter is skipped when its parameter is null**, by the `:param IS NULL OR …` pattern this
repository already uses throughout, so an unfiltered caller runs the statement it ran before these
existed and gets the same plan: `idx_log_sheets_status_finalized_at` serving both the window and
the ordering, exactly as the method's Javadoc describes.

**`MAX_FILTER_VALUES = 100` is a plan-cache bound, not a politeness.** Each value in a list filter
is one bind parameter, so a caller pasting ten thousand asset ids produces a statement PostgreSQL
has to plan from scratch — a distinct plan per distinct list length, none of them reusable. It is
refused rather than truncated, because a silently shortened list answers 200 with a subset.

*Not measured on an operational database.* The integration API runs at a poll a minute at most
and the one statement it changed keeps its existing index; the numbers worth having are the
`EXPLAIN` of the list query under each filter, which is a per-plant exercise once the data is
there.

### What the unit-scope filter costs, and who pays it

Closing [security.md](security.md) F1 put every master-data list behind
`AssetAccessService.visibleUnitIds()`. **A plant-wide caller pays nothing**, and that is by
construction rather than by luck: null means unrestricted and takes the untouched query, so an
administrator runs the same statement with the same plan as before the filter existed.

Measured on a clone of the operational database (10,900 assets, 10,900 sub-functions,
1,143 main functions):

| Path | Who runs it today | Execution |
|---|---|---|
| Plant-wide — the existing `filterList` | ADMIN, HIGH_USER | **0.05 ms** |
| Unit-scoped — the recursive scope CTE | nobody | **1.1–1.3 ms** warm |
| ...the same, cold | — | ~490 ms on the first hit after a restart |

The cold figure is the recursive walk touching `main_functions` and `sub_functions` before
anything is cached; it settles immediately and is not worth an index on its own. It is recorded
here so that the first page load after a deployment is not mistaken for a regression.

The CTE is `AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE`, already used by the asset register's
scoped queries — this change reuses it rather than adding a second definition of "visible".

The «before» figures are the ones this file carried until the fix in §4; where an older row quoted
*SQL statements* from a Hibernate log and the new one counts *table scans* from `pg_stat_user_tables`,
the two are close but not identical — a statement that touches two tables is one of the former and
two of the latter. Compare within a column, not across.

† Latency measured as §1 describes (ten requests on a held session, median). The two counts
marked † are **derived from the code**, not counted in a SQL log: one search + its `count(*)`,
plus the batch lookups the row needs. Count them properly before quoting them as measurements.

## Measured: the API

`GET /api/log-sheets/inbox`, authenticated, after the JWT change that resolves authorities from
the database on every request:

| Concurrency | Throughput | Median | p95 |
|---|---|---|---|
| 1 | 25 req/s | 38 ms | 52 ms |
| 4 | 106 req/s | 34 ms | 66 ms |
| 16 | **200 req/s** | 73 ms | 123 ms |

The fleet produces roughly **7 req/s at peak** — fifty tablets, a 30-second sync timer, a handful
of calls each — so there is about thirty times the headroom needed. See the README's
[Mobile API sessions](../README.md#mobile-api-sessions-stateful-jwt) for why that resolution is
not cached.

---

## What device enrolment adds to a login (V13)

**Nothing while it is off**, and nothing for a tablet that was never enrolled: one login request,
as before. An **enrolled** tablet first asks `POST /api/auth/challenge` — one indexed read of
`devices` by id, one insert into `device_auth_challenges`, and two bounded deletes (expired rows,
and all but the newest five for the device) — then sends the login, which adds a primary-key
read of the device under a SHARE lock and a one-row `last_seen_at` update. Per **login**, not per
request: the per-request authentication path does not look at devices at all, because revoking a
device works by revoking its sessions.

**V28 adds, by reading, not by measurement:** with enrolment **off**, a challenge that presents a
device id *and* fingerprint now costs one primary-key read of `devices` (to look for a wipe order)
where it cost nothing; a tablet never enrolled sends no challenge at all. A delivered wipe order adds
one single-row conditional `UPDATE`. The tablet asks the challenge each time its login page finds
the server reachable — once per landing on that page, not per poll — and a **signed-in** tablet asks it
on its own at most every 30 minutes while online (the PWA's `useDeviceStatusWatch`): for a fleet of fifty
tablets about one anonymous request a minute in total. With enrolment on and the device approved,
each such check also inserts one challenge row, bounded as every challenge is (five per device, two
minutes, deleted on the next issue). The devices page adds **one**
query for the whole page — `ApiSessionRepository.latestBacklogForDevices`, a `DISTINCT ON
(device_id)` over the sessions of the page's devices (`idx_api_sessions_device_newest` since V80) — not one per row;
the revoke confirmation page runs the same query for one device.

**The login page now asks `GET /api/health` every 15 s while it is on screen** (the
reachability dot) and not at all when hidden. `HealthController` touches nothing — no database,
no session — so a fleet of tablets idling on the login page costs a handful of trivial requests a
second at most.

# 3. Fixed: two queries per row on the operational-units page

The list called `getSupervisorIds(unitId)` and `getOperatorIds(unitId)` **once per row** — two
queries per unit on top of the page itself. Fifty on a default page of 25; five hundred at 250.

Nothing looked slow at four units, which is exactly how this kind of thing survives.

`OperationalUnitService.supervisorIdsByUnit` / `operatorIdsByUnit` now take the whole page's ids
and return a map, in one query each:

```java
return unitSupervisorRepository.findByUnitIdIn(unitIds).stream()
        .collect(Collectors.groupingBy(UnitSupervisor::getUnitId,
                Collectors.mapping(UnitSupervisor::getUserId, Collectors.toList())));
```

Measured after, with **104 units on the page**:

```
GET /operational-units?size=250   →  10 SQL statements
      7  operational_units
      1  users
      1  unit_supervisors    ← was 104
      1  unit_operators      ← was 104
```

A unit with nobody assigned is **absent from the map**, not mapped to an empty list; callers read
it with `getOrDefault(id, List.of())`. `OperationalUnitBulkDeleteIntegrationTest` pins that
contract, along with agreement with the per-unit methods and the fact that assignments do not
bleed between units.

---

# 3b. The progress column, and how it was kept to one query

«N از M دارایی» on `/log-sheets` and «کارتابل من» is a count over `log_sheet_entries` per sheet —
exactly the shape that produced the operational-units N+1 above. `LogSheetProgressViewService`
takes the whole page's ids and returns a map in one grouped query:

```sql
SELECT log_sheet_id, COUNT(*), SUM(CASE WHEN max_severity IS NOT NULL THEN 1 ELSE 0 END)
FROM log_sheet_entries WHERE log_sheet_id IN (:ids) GROUP BY log_sheet_id
```

At `size=250` that is one statement rather than 250. `idx_log_sheet_entries_filled` (partial,
`WHERE max_severity IS NOT NULL`) serves the filled count; the existing
`idx_log_sheet_entries_log_sheet_id` serves the total. A sheet with no entries is **absent** from
the map rather than mapped to zero, and callers read it with
`getOrDefault(id, LogSheetProgressSummary.EMPTY)` — the same contract
`OperationalUnitService.supervisorIdsByUnit` uses.

**The mobile progress endpoint is deliberately not on the inbox's cost curve.** `POST
/api/log-sheets/progress` is called only when a tablet has something new to report — the device
sends the entries carrying a `locallyEditedAt` marker and nothing else, and skips the request
entirely when there are none. So its cost is proportional to readings actually taken, not to
`tablets × sheets ÷ interval` the way `GET /api/log-sheets/inbox` is (§ roadmap.md 3). One row per
changed entry, one conditional UPDATE per sheet.

---

# 3c. Fixed: the fault-report queue read the whole table

`GET /nfc-fault-reports` called `NfcFaultReportService.findVisible()`, which returned **every
report ever filed** and handed the lot to the template. One row is written per broken or missing
chip and nothing ever deletes them, so the page grew with the plant's entire NFC history — and it
is read most on exactly the days that history is longest. There was no filter either: a reviewer
hunting for one machine had to fall back on the browser's own find.

`NfcFaultReportRepository.search` now does scope, status, free text and paging in **one** query,
ordered `created_at DESC, id DESC` and backed by `idx_nfc_fault_reports_created_at` on the same
two columns. The tie-break is not cosmetic: `created_at` is the reporting clock and repeats freely
— a phone syncing a backlog files several reports in the same millisecond — and without it those
rows can swap between pages and be shown twice or not at all.

The page is now bounded by the page size instead of by the table: 79 ms median for a default page
of 25, and the same work whatever the table grows to.

# 3d. Fixed: 301 KB of one detail page was repeated HTML comments

Thymeleaf copies `<!-- … -->` into the response verbatim, so an explanatory comment inside a
`th:each` is emitted **once per iteration**. Measured on a real 23-asset sheet:

| | Before | After |
|---|---|---|
| `/log-sheets/{id}` response | 639 KB | **340 KB** |
| …of which HTML comments | **301 KB** (47%) | 2.8 KB |
| Worst single comment | 329 copies, 247 KB | 1 copy, absent from the output |

The explanations were not deleted — they are the reason the markup is maintainable. They are
written as **parser-level** comments, `<!--/* … */-->`, which Thymeleaf strips when it parses the
template. The text stays exactly where the next reader needs it and never reaches the browser.

This is bandwidth and parse time on the page a supervisor opens most, on tablets over plant
wifi; the server-side cost was never the issue.

`LogSheetDetailParametersIntegrationTest.noCommentIsCopiedIntoTheResponseOncePerRow` fails the
build if any comment appears more than three times in one rendered page. The threshold is loose on
purpose: it is not a byte budget, it is a tripwire for the one mistake — a paragraph inside a loop
— which is invisible in review and only ever shows up as a page that is mysteriously large.
Verified by putting the 329-copy comment back: the test failed and named it.

---

# 4. Fixed: the parent-label N+1 on the list pages

Recorded here as "known, measured and deliberately not fixed" until it was fixed. The conditions
this section named as the ones that would make it urgent had all quietly arrived: `main_functions`
had grown to **1143 rows**, and a second measurement pass found two pages worse than the
`/locations` this section was written about, neither of which had ever been measured.

## What it was

`ReferenceLabelService.locationLabel(id)` and its siblings each do one `findById`, and the list
templates called them per row:

```html
<td th:text="${@labels.parentLabelForLocation(loc.parentId)}"></td>
```

Hibernate's first-level cache dedupes repeats **within one request**, so the cost was one query
per *distinct* parent on the page, not per row — which is why `/locations` showed 147 rather than
181.

`/main-functions` was the worst, and its number was hiding: 250 scans for a page size of 250, over
a table of 1143 rows. The page size was the only thing bounding it. Raising it — a toolbar
control, one click — would have taken the page to 1143 queries in a single request.

## What was done

Every affected page now builds its labels once in the controller and the template reads a map:

```java
model.addAttribute("parentLabels", referenceLabelService.parentLabelsForMainFunctions(result.getContent()));
```
```html
<td th:text="${parentLabels[mf.id]}"></td>
```

Measured after, at `?size=250`: `/main-functions` 250 → **11**, `/plant-systems` 165 → **2**,
`/locations` 152 → **6**, `/log-sheets` ~120 → **5**, `/sub-functions` 88 → **6**,
`/users` 50 → **16**, `/operational-units` 10 → **5**. Each is now a fixed number of queries per
page rather than a number that grows with the data.

Nothing about the schema changed, so no migration was needed and **V4 stayed closed**.

## Three decisions inside it worth knowing

**The maps are keyed by the row's own id, not by the parent's.** A row id is never null; a parent
id frequently is, and SpEL throws on a null map index rather than yielding null. Keying by the row
keeps the "no parent" decision in Java, where it is tested, instead of in a Thymeleaf expression
where the first root-level row on any page would have brought the page down.

**Two label formats live in this service and they are not interchangeable.** For one and the same
location, `parentLabelForLocation` renders «نیروگاه» — name, else code, else id — while
`parentLabelForSystem` renders «مکان: LOC-01 - نیروگاه», a Persian type prefix over `code - name`.
The old version of this section warned about exactly this («the helpers apply fallbacks that a
naive map lookup would lose»). The answer is `ReferenceLabelBatchEquivalenceTest`, which runs both
the batch builder and the per-row helper against one fake database and asserts they agree row by
row, over every branch: parent present, parent absent, dangling parent, name-only, code-only, and
the precedence order on main and sub functions. Three deliberate mutations were checked against it
— wrong format, inverted precedence, dangling parent rendered as «—» — and each was caught.

**The per-row helpers were kept.** They are dead as production code and are not dead: they are the
oracle the equivalence test compares against, and a detail page wants one label and not a map.

## What `/users` needed beyond a label map

Two per-row questions, not one. The roles column asked `getRoleIdsForUser` per user — and built
labels for **every user in the system** to render one page of them. Separately,
`isLastActiveAdministrator` ran per row to decide whether to draw a delete button, at two queries
each.

Both are now page-wide: `RoleService.roleIdsByUserId(ids)` and
`UserService.lastActiveAdministratorIds(ids)`. The second one matters beyond latency, so it is
worth being explicit: **it decides what is drawn, never what is allowed.** `UserService.delete`
and `setActive` still call the per-row `isLastActiveAdministrator` themselves and are untouched.
`UserListBatchLabelsIntegrationTest` asserts the two agree for every user in the database, so the
page cannot drift into offering a button the server will refuse.

---

# 4b. Open: one `isLatestForAsset` per row on the status-request queue

`/asset-status-requests` is paged and filtered in SQL — the free-text search added alongside it
matches the asset's code and name and the requester's name through subqueries, in the same
statement. What it still does is call
`AssetStatusRequestService.isLatestForAsset(id)` **once per row**, to decide whether the
«واگردانی» control is offered — 25 lookups on a default page, 250 at `?size=250`.

Left alone, for the same reason as §4: each is a single-row indexed lookup
(`findFirstByAssetIdOrderByIdDesc`), the count is bounded by the page size rather than by the
table, and 151 ms is not what anybody is waiting on. The fix when it matters is one query — the
newest request id per asset for the ids on the page, `GROUP BY asset_id` — the same batch-map
shape §3 used for the units page.

**What would make it urgent:** somebody raising the default page size, or the undo rule growing
into something that needs more than one row per asset to decide.

# 4d. Fixed: a 5000-asset ceiling decided who could see a status request

`visibleAssetIds()` materialised the caller's reportable asset ids — `PageRequest.of(0, 5000)` —
and passed them to the query as an `IN (…)` list on every page load. **That is a ceiling, not a
page size**, and on the installation this was found in — 200,000 assets — it was firing:
requests for the assets beyond the cut were absent from the queue on every page, with no error
and nothing on screen to suggest a row was missing. Which 5000 survived was undefined too, since
the underlying query carries no `ORDER BY`.

**Pagination could never have helped**, and the distinction is the useful part of this entry:
paging bounds work done *per row*; it does nothing about a set computed *whole, before the first
row is fetched*, and then used as a filter. §4b above is the first kind and is genuinely bounded
by page size. This was the second kind.

Raising it was not an option either: 200,000 bind parameters exceeds PostgreSQL's limit of
65,535, so the query would not run at all.

The scope now resolves in the statement, as an `EXISTS` semi-join over the same
`REPORTABLE_ASSETS_CTE` that `AssetAccessService.findReportableAssets` uses — one definition of
"reportable", which is what keeps *what the page lists* and *what the user may act on* the same
rule. Native, because that CTE is recursive and JPQL cannot express it; the unrestricted path
keeps its original JPQL untouched, and `AssetStatusRequestScopeIntegrationTest` holds the two
against each other so they cannot drift.

Per page load this also removes one query (the id materialisation) and 5000 bind parameters.

## Measured

`EXPLAIN (ANALYZE, BUFFERS)` against the development database — 10,900 assets, 49 requests, a
supervisor of one unit — for the paged query the page actually issues:

| | |
|---|---|
| Execution | **3.2 ms** |
| Planning | 25 ms cold, and it is planned once per statement shape |
| Buffers | 372 shared hits, none read from disk |
| Rows | 25, the page size |

**What to watch, and it is visible in that plan:** the CTE's first branch joins
`asset_entries.sub_function_id` and PostgreSQL chooses a **`Seq Scan on asset_entries`** for it.
The one index that could serve the join is `ux_asset_entries_active_sub_function`, and it is
**partial** (`WHERE active`) while the CTE does not filter on `active` — PostgreSQL only uses a
partial index when the query's predicate implies the index's, so it cannot be used.

It costs nothing on the measurement above only because that unit's `location_units` is empty, so
the join's other side is empty and the scan stops immediately. **On a site where locations are
attached to units and the table holds 200,000 rows, this node is the one that will decide the
page.** Take the plan there before choosing between adding `AND a.active` to the CTE — a domain
decision about what "reportable" means, not a mechanical one — and a plain index on
`sub_function_id`.

That empty `location_units` is itself worth chasing: it is [security.md
F6](security.md), and it means the unit's whole reportable set is arriving through the log-sheet
branch of the union rather than through location ownership.

The same shape is worth grepping for anywhere else: a list materialised in Java and handed to a
query as a filter. At the time of writing this was the only one — `PageRequest.of(0, <large>)`
appears once in the codebase, and the NFC fault-report queue, which looks similar, passes
`unitIds` straight into its query and never had the problem.

---

# 4c. Measured: what the list-page JavaScript costs in the browser

Everything above this point counts SQL. `enterprise-ui.js` decorates each list table after render —
marking the primary column, tagging empty («—») cells and badge cells, wiring the density control —
and that work is per cell, so it was worth measuring rather than assuming. On `/main-functions` at
`?size=250` (250 rows, **2000 cells**), in the browser:

| What | Cost | Notes |
|---|---|---|
| Per-cell decoration | **3.8 ms** | The regex per cell and the `.badge` subtree query per cell are both cheap; this was the part that looked expensive and is not |
| `domInteractive` | 841 ms | Whole page, 375 KB, including network |
| One density switch | **~150 ms** | Forced layout over 2000 cells |

The density switch is the only figure worth a second look, and it is acceptable as it stands: it is
a one-off on an explicit user action, not a per-frame or per-page cost. What makes it more than the
class change alone is that `height` and `padding` are in the transition list for table cells, so the
table re-lays-out on each frame of the 140 ms animation instead of once. Dropping those two and
keeping `box-shadow` would make it a single layout; nobody has asked for it, and at the default page
size of 25 the cost is a tenth of the figure above.

# 4e. Fixed: first-paint UI restyling

## Cause

The original list-page problem had two layers. Late page/table wrappers caused large layout
changes. Moving only those wrappers to Thymeleaf reduced that shift, but left visible status,
button and column changes behind. Per-cell classes are not merely cosmetic: primary and
technical cells change font size; operation cells change button geometry. The old note that
these changes were invisible was incorrect.

`enterprise-ui.js` also guessed badge state from Persian text after DOMContentLoaded and
again through a MutationObserver. Besides repainting badges, its success regex matched
«ناموفق» through the substring «موفق». Arbitrary role names and selected-item labels could be
interpreted as lifecycle states. This was display logic, not a server lifecycle problem.

## Current implementation

- Templates supply final header/action/filter, card, column, operation and empty-state classes.
  The late column/empty-state rebuild and badge observer have been removed. Empty rows keep
  their original message in a lightweight CSS layout instead of being rebuilt after paint.
- `status-badge` opts into the status appearance. The existing Bootstrap class chosen by the
  server or polling code determines its palette. Approved sheets retain their distinct darker
  green. The batch-import initial markup and refreshed rows use the same class contract.
- Table badge sizing is a CSS descendant rule, not a class added to the containing cell later.
- Long values are capped by `max-width` on data cells rather than by a script that measured
  each cell's text length. The 44-character threshold it used was a proxy for "this cell is
  wide", which is what `max-width` answers directly: a cell under the cap is unaffected by it.
  Cells containing a control are excluded so a button is never clipped instead of text.
- `ui-preferences.js` is a small local, content-versioned, parser-blocking head script. An
  external script without async/defer in this position runs before body parsing; it does not
  need an inline script or a hidden page. It restores sidebar collapse and emits constrained
  CSS for each stored table key, covering density and hidden columns independently. Invalid
  JSON/types are ignored; key and column validation prevent CSS injection through storage.
- Pre-paint rules stop matching when that table's controls have applied their state. This
  preserves subsequent density/column interaction without a race or a global-density guess.
  Table keys are stable in source order (or the existing id), so conditional table rendering
  no longer shifts the identity used for newly saved preferences.
- Existing toolbar slots reserve 52px on desktop and 88px on narrow layouts. Existing CSS
  row-count caps still handle long tables before scripts run. Font preloads now cover local
  weights 400, 500 and 700. Content hashes and the one-year static-resource cache are unchanged.

## Verification and limitations

`UiFirstPaintTemplateTest` composes the actual layout and log-sheet template with all eight
statuses and an empty-list case, without starting Spring Boot, jobs or PostgreSQL. Set
`-Dui.preview=true` to write those actual rendered pages and local assets to `target/ui-preview`
for browser QA; these are synthetic data fixtures, not a running production environment.

The rendered list was compared before enhancement (only the head preference reader allowed)
and after enhancement in the in-app browser. Status colour/font/box and operation-button box
were unchanged; desktop compact-density geometry matched exactly after toolbar reservation.
The two fixtures measured identically at 1440px — page height **885px → 885px**, row height
**51px → 51px**, cell font **12.32px** either way, toolbar box **52px** either way. The only
difference is that the toolbar has no children before the scripts run and two after, which is
the point: its box is reserved by the template, so filling it displaces nothing.
Mobile and empty-list cases, saved density, hidden columns and sidebar interaction are also
part of the manual checks. This is not a measured global cold-cache CLS guarantee: font arrival,
network latency and every data-dependent widget are not simulated by these fixtures.

Automated guards: `FirstPaintNeedsNoScriptTest`, `UiFirstPaintTemplateTest`,
`UiAssetsStayLocalTest`, `StaticAssetsAreVersionedTest`, `CssHasNoSystemFontsTest`, and
`node --test src/test/js/ui-preferences.test.cjs`. Java tests run with Maven's `-o` switch.
No new package, server endpoint, permission, migration or business-state transition is involved.

---

# 4f. Measured by reading: the audit trail's pre-change read

Nothing in this file used to mention the audit trail at all, so its cost was invisible — not
large, but unknown, which is worse. `RepositoryAuditAspect` takes the pre-change snapshot from a
**separate `EntityManager`**, which is a second pooled connection and one extra single-row SELECT
(`jobs.md` § "The pre-change read" has the reasoning; it cannot be avoided).

What pays it, from the code rather than from a stopwatch:

| Write | Extra connection + SELECT | Why |
|---|---|---|
| Insert of a generated-id entity (`AssetEntry`, `User`, `LogSheet`, …) | **none** | the id is still null, so the aspect returns before the read |
| Update of anything audited | **one** | the committed row has to come from another transaction |
| Insert of an **assigned or composite id** entity — `UnitSupervisor`, `UnitOperator`, `UserRole`, `RolePermission`, `LocationUnit`, `LogSheetTemplateAsset` | **one, and it always finds nothing** | the id is populated before the row exists, so there is no way to tell an insert from an update without looking |
| Anything in `EXCLUDED_TYPES` — `LogSheetEntry` among them | **none** | not audited at all, which is what keeps the mobile submit path clear |

So the asset import — 10,000 rows of `new AssetEntry()` — pays **nothing** here, which corrects
the first version of this finding. What does pay per row is the third line: granting a role fifty
permissions is fifty wasted reads, and `importUnitStaff`, which is one transaction over the whole
file, pays one per link row.

**Still unmeasured, and cheap to measure:** what that does to the pool under real concurrency.
Watch `hikaricp.connections.pending` on `/actuator/metrics` during a large import. If it stays at
zero, this is a cost and not a risk, and nothing more needs doing. The permit cap
(`app.audit.snapshot.max-concurrent`) is what stops it becoming a deadlock in the meantime, and
`RepositoryAuditAspectSnapshotTest` pins the three behaviours that matter.

---

# 4g. Changed deliberately: one commit per batch item

The mobile submit and progress batches commit **per item** rather than once per request (finding
18e, and `jobs.md` §4 has the reasoning). That is a real cost: a 500-item batch now performs 500
commits where it performed one, and a commit is an fsync.

It is accepted rather than measured away, for three reasons. A real offline backlog is tens to
low hundreds of items, not 500 — the cap exists to bound the worst case, not to describe it. The
measured API headroom is about thirty times the fleet's peak (§2 above), and this path was never
the one under pressure. And the alternative is the behaviour it replaced, where one item that
throws makes the whole queue undeliverable until somebody reads a server log.

**What to watch if a plant ever runs much larger batches**: the batch endpoint's p95 in the same
measurement §1 describes. If it approaches the sync timer's 30 seconds, the answer is a smaller
`app.sync.batch-max-items` — more requests, each cheaper — not a wider transaction.

---

# 4h. Measured: a lookup-list import, and what the audit trail costs a bulk write (V22)

The reference-data import (`LookupImportService`, [roadmap §31](roadmap.md)) applies a whole file
in **one transaction, inside the HTTP request**, through the ordinary audited `save` — one row per
item. Measured live on 2026-11-14 against a copy of the operational database (Docker Desktop on
Windows, the developer machine), a generated personnel file of 4,000 rows, `curl` for timing:

| Step | Audit on | Audit off (`APP_AUDIT_ENABLED=false`) |
|---|---|---|
| Preview of 4,000 new rows (parse, read the list, diff, render 200 rows) | 1.3 s | 1.3 s |
| Apply: **4,000 inserts** | **34.6 s** (39 s on a first, cold run) | **8.4 s** |
| Preview of a full replace naming 3,000 of them | 0.6 s | — |
| Apply: **1,000 deactivations** (updates), 3,000 unchanged | **16.4 s** | — |

**The audit trail is about three quarters of an insert-heavy apply, and the cost is the write, not
the pre-change read.** §4f is right that an insert of a generated-id entity pays no pre-change
read; what it pays is the audit row itself. 4,000 saves queue 4,000 audit tasks on an executor of
four threads and a queue of 2,000, so the queue fills and `CallerRunsPolicy` (AGENTS.md #68) runs
the rest on the request thread — about 6.5 ms per row here, most of it a commit. An update pays that
**and** the pre-change read: about 16 ms per row. Extrapolated to the 10,000-row cap
(`app.import.max-rows`), an all-insert file is about 90 s and an all-update file about 160 s.

**Why it is synchronous anyway, for now.** The apply must be all-or-nothing — one row error, or a
list that moved since the preview, writes nothing — and one transaction is the simplest thing that
is. The panel is served directly on 8081 ([roadmap §17](roadmap.md): «not yet» behind nginx), so no
proxy timeout cuts the request. A second press of the button waits on the list's row lock and is
then refused (its counts no longer match), and the page disables the button and says it may take a
minute. Personnel at this plant is about 4,000 — the 35 s case.

**What would make it urgent, and the two answers.** The panel going behind nginx (whose default
`proxy_read_timeout` is 60 s — the client would see a 504 while the server finishes and commits), or
lists approaching the 10,000-row cap. Then either:

1. **Apply in the background** — the import executor that `/batch-import` already uses, a status
   on `lookup_list_imports` (running / applied / failed), progress written in its own transaction,
   and a stale-run sweep at startup. The page shows progress instead of a spinner. This keeps the
   audit trail exactly as it is.
2. **Audit a bulk import as one event** — the `lookup_list_imports` row (who, when, the file's hash,
   the counts) instead of one audit row per item. Four times faster, and it stops copying every
   imported national id into `audit_log`. **But it is a change of audit policy** — AGENTS.md §9 says
   not to disable repository audit for convenience — so it is the owner's decision, not an
   optimisation.

---

# 4i. Measured by reading: what a lookup field costs (roadmap §31 Phase 2, V23)

| Where | Cost | Why it is acceptable |
|---|---|---|
| A save holding lookup answers | one query per referenced list (`findByCodeIgnoreCase`) plus one `IN` query of the codes (`ux_lookup_items_list_code_lower`), only for codes the previous value did not already hold | a re-save of an unchanged answer costs nothing; a form with no lookup field costs nothing |
| A round's bundle | one query per list its frozen definitions name, plus a fresh revision read | zero for the rounds that name none, which is almost all of them |
| `GET /api/lookups/{code}/items` | the grant check walks the caller's open assigned rounds and reads their frozen definitions (no query for a sheet with a snapshot); one page query on `idx_lookup_items_list_sync`; one insert into `lookup_downloads` | per page, ≤ 1000 items; a device renews only past half the lease, so a quiet list is fetched about twice a day |
| The panel's picker | the same grant read for one round, then `LIKE` on `search_text` for 20 active rows | a person typing; debounced 250 ms |
| **Deleting a lookup item** | `anyAnswerNamesCode` scans six jsonb columns in full (`log_sheet_entries.form_data`, `log_sheets.sheet_form_data`, both revision tables, both columns of `log_sheet_void_submissions`) | only on an administrator's explicit request to hard-delete one item, and it is the check that stops a delete from leaving an answer naming nothing. If it ever becomes slow, the answer is a GIN index over the lookup elements — not removing the check |

# 4j. Measured: the 2026-12-07 work on 235,000 assets (V55–V59)

Measured on `logsheet_perf`: PostgreSQL 18 in Docker on a Windows workstation, the application
JAR on the same machine (port 8091), 234,981 assets (234,411 active), 381 log sheets, 16,122 entries.
Unit 1 owns 7,305 active assets by location; the rest are reachable only through plant-wide search.

**Upgrade.** V55–V58 applied in 4.2 s, nearly all of it V56's two `"C"` prefix indexes (about 3 s).
The application role could not create `pg_trgm`, so V56 skipped the trigram index and logged it, as
designed. Built afterwards by hand ([deployment.md](deployment.md)): 11.8 s, 21 MB.

**A form filing that raises maintenance needs.** 400 filings through `POST /api/forms/submit` raised
821 needs (one per chosen type) and moved 132 assets to `MONITORING`; a replay answered
`DUPLICATE` and raised nothing. After warm-up, 60 filings per variant, sequential:

| Filing | p50 | p95 |
|---|---|---|
| Three plain fields (no asset, no mapping) | 91 ms | 154 ms |
| An asset field answered, mapping present, no type chosen (nothing raised) | 84 ms | 102 ms |
| The same raising one need (need, event, condition row, condition event) | 114 ms | 344 ms |

So a raised need costs about 30 ms: ~8–10 small statements, mostly the condition refresh before
commit ([jobs.md](jobs.md)). With **four operators in parallel**, 40 filings each: plain fields p50
77 ms, p95 254 ms, 40 per second; two needs per filing p50 148 ms, p95 452 ms, 19 per second. The
planning rate is 400 filings a day (roadmap §54).

**One user submitting in parallel is serialised, by design.** Ten concurrent submits from the same
user queued (p95 1.6 s plain, 3.4 s with needs): the V37 trigger `stamp_form_history_position` takes
the reporter's row in `form_history_counters` for the rest of the transaction, so a longer transaction
makes the queue longer. One operator rarely submits several filings at the same instant, so this is not the field case; it is
recorded so nobody reads it as a regression.

**Deferred** (2026-12-07, at the owner's request, to a later pass): plant-wide search timings under
concurrency with and without `pg_trgm` and their `EXPLAIN (ANALYZE, BUFFERS)`; the bundle with asset
cards on a large round (SQL count, bytes, time); the history endpoint; the register, `/alarms?assetId`,
the needs list and the condition dashboard with tens of thousands of rows, admin against a scoped
viewer; and the live security checks (history for an asset outside the round, another unit's need
and review, a forged asset id, no token, no CSRF). The integration tests cover each of those security
rules; what is deferred is running them against the live 235,000-asset installation. The perf
database keeps the forms (`PERF-INSP`, `PERF-SAFE`) and the filings above for that pass. **Done on 2026-12-08: §4k** for the load, history and reports;
the security checks are in [security.md](security.md), *Live checks on 235,000 assets*.

# 4k. Measured: load and history on 235,000 assets, and what it fixed (2026-12-08)

The pass §4j deferred, widened at the owner's request from the alarm list to the asset history and
every report. Same installation as §4j (`logsheet_perf`, PostgreSQL 18 in Docker Desktop on a
Windows workstation with 8 logical CPUs, the JAR on the same machine on port 8091), with two seeded
volumes, both marked and removed afterwards:

- **History:** 3,000 accepted rounds of the 51-asset round, one every 12 hours going back four
  years — 153,000 entries, so every asset on that round has about 3,200 accepted readings (169,138
  entries in all; 49,254 warnings and 447 dangers).
- **Alarms:** 199,987 closed and 4,998 open alarms (205,012 in all), then cut to 20,012 to see a
  volume the plant will actually reach.

The load generator is a Node script on the same machine: N requests, C at a time, one signed-in
session per user (an operator through the API, a plant-wide administrator and a unit-1 supervisor
through the panel). Times are the client's, end to end. **Concurrency figures on this machine are
pessimistic**: the generator, the JVM and Docker share the CPUs, and PostgreSQL in Docker reached
about 3.5 cores at most.

## What was slow, and why

| Item | Before (alone) | Cause | After (alone) |
|---|---|---|---|
| Data-quality report, 365 days | 1.7 s | the silent-asset section ran a `LATERAL` probe per active asset (234,411), twice (page and count) | **0.39 s** |
| Its Excel file | **18.7 s** | the same, plus one `findById` per row for the sub-function label: up to 10,000 queries | **0.78 s** |
| Exceptions Excel file, 365 days | 5.3 s | `SELECT e, s` sent each entry's whole sheet with it — 17 KB of frozen schema × 10,000 entries = 170 MB on the wire (2.4 s) for a 0.06 s query | **1.1 s** |
| Exceptions page | 0.9 s at 20 users | the same join, on 50 entries | 0.20 s alone |
| Any list with thousands of pages | 391 KB for 25 alarms; the register 571 KB | the pager looped over every page and hid all but seven with `th:if`, leaving the indentation of each hidden one | 87 KB; the register 223 KB |

What changed:

- **Silent assets** (`AssetEntryRepository`, the three unrestricted queries): one grouped pass over
  the accepted entries joined by hash, instead of a probe per asset. Same expression
  (`MAX(COALESCE(completed_at, submitted_at))` over `SUBMITTED`/`APPROVED`, readings only), same
  order, same rows: 0.13–0.15 s against 0.73–0.87 s for the query. The scoped queries keep the
  probe — a unit of a few thousand assets is cheaper probed than the whole plant aggregated.
  Labels are resolved in batches of 1,000 (`subFunctionLabelsFor`).
- **Breached entries** (`findBreachedEntries`) return `[entry, sheetId]`; each distinct sheet is
  loaded once (`sheetsById`, chunked), and so is each asset (`assetsByIdFor`, now chunked too, so a
  200,000-row file cannot exceed PostgreSQL's 65,535 bind parameters).
- **Pager**: `@pagination.window(number, totalPages, radius)` returns exactly the numbers the old
  `th:if` kept (pinned for every position by `PaginationViewHelperTest`). AGENTS.md #268.

Two attempts were **reverted**, and are recorded so they are not tried again (AGENTS.md #267):
taking the total from `count(*) OVER ()` on the page's own rows. It removes the second query but
turns PostgreSQL's top-N heapsort into a full sort of every matching row: the unfiltered alarm
history went from 0.15 s + 0.04 s (rows + count) to **20 s**, and the silent-asset page from
0.39 s to 2.6 s.

## Under load, 20 users at once (C=20, N=200)

| Request | p50 | p95 | per second |
|---|---|---|---|
| Tablet: card history, first page | 138 ms | 244 ms | 132 |
| Tablet: card history four years back (`beforeAt`) | 116 ms | 174 ms | 161 |
| Tablet: round bundle, 51 assets with cards, each with 3,200 readings | 675 ms | 1,290 ms | 26 |
| Tablet: plant-wide asset search, prefix / contains / Persian | 257 / 172 / 163 ms | 441 / 239 / 232 ms | 72–117 |
| Alarm queue, live (administrator / unit supervisor) | 326 / 336 ms | 505 / 460 ms | 57 |
| Register filtered to assets with a live alarm | 556 ms | 885 ms | 34 |
| Landing dashboard | 166 ms | 233 ms | 113 |
| Maintenance needs / asset condition dashboard | 210 / 795 ms | 318 / 1,361 ms | 90 / 23 |
| Report: asset history (panel) | 594 ms | 985 ms | 32 |
| Report: asset parameters, 90 days | 1,005 ms | 1,807 ms | 18 |
| Report: overview / exceptions, 365 days | 902 / 1,125 ms | 1,280 / 1,586 ms | 21 / 18 |
| Report: compliance / workforce / actions, 365 days | 146 / 109 / 75 ms | 215 / 150 / 131 ms | 130–236 |
| Log-sheet detail, 51 assets (725 KB) | 1,022 ms | 1,485 ms | 19 |

At five at a time, the Excel files: exceptions 2.0 s, data quality 2.2 s, overview 0.26 s,
compliance 0.10 s, workforce 0.08 s, actions 0.05 s, needs 0.15 s, conditions 0.07 s, filings 0.10 s,
the asset-parameter file over four years 0.39 s.

**The data-quality report under 20 users is still slow (p50 12.7 s)** although it takes 0.39 s alone:
every request aggregates all accepted entries, and 20 of those at once saturate the database. A
report is opened by a few people, not twenty at once; if that changes, the answer is a maintained
"last reading per asset" (a column the accepted-entry trigger of V47 can keep), not a faster scan.

## The alarm history: what a search over all states costs

The live queue reads the few thousand open alarms through `idx_alarms_unit_state` and stays fast at
any history size. Choosing «همه» ("all") reads the whole history, and a text search cannot use an
index: no index serves a substring, so PostgreSQL scans the register once for the asset code (a
hashed subplan of 235,000 rows, about 80 ms) and then every alarm the scope leaves.

| Alarms in history | Request | Alone | 5 at once | 20 at once |
|---|---|---|---|---|
| 205,012 | all, no text | 0.39 s | — | p50 13.3 s |
| 205,012 | all, code search | 1.2 s | — | p50 48 s |
| 20,012 | all, no text | 77 ms | 124 ms | p50 1.0 s |
| 20,012 | all, code search | 161 ms | 1.5 s | p50 6.2 s |

At 20,000 alarms the search cost is the register scan, not the alarms. `pgbench` on the same SQL,
with no application involved, reproduced each figure (4.9 queries a second alone and 1.6 with
20 clients at 205,000 alarms), so the limit is the database's CPU, not the application.

**Parallel query hurts here.** With `max_parallel_workers_per_gather = 0`, five concurrent searches
ran at 9.8 a second instead of 3.7 (latency 0.51 s instead of 1.36 s); alone, a search was 25 ms
slower. Each parallel search starts two more processes, and five of them oversubscribe the cores.
This is a server setting, not a code change, and it depends on the server's cores: measure on the
plant server before changing it (deployment.md, PostgreSQL settings).

**Not changed, and the conditions that would change it.** At the alarm rate the plant is designed
for (ISA-18.2: a handful an hour at most), 20,000 alarms is years of history. If the history passes
about 50,000, or an all-states search takes more than a second on the plant server, the remedies in
order are: (1) store the asset code on the alarm at raise time, as the name already is, so the search
reads one table and never the register — one migration and a backfill; (2) a trigram index over the
alarm's text, the way V56 indexed the register, kept optional for the same reason; (3) an expression
index matching the queue's order, so «همه» without text reads 25 rows instead of sorting the history.

## Not measured

The PWA rendering the transposed card history on a handheld (the grid is 51 rows × up to 30 columns
at most per page); the panel pages in a browser (§4c is the method); a plant server with PostgreSQL
outside Docker. The security half of this pass is [security.md](security.md), *Live checks on
235,000 assets*.

---

# 4l. Measured: attachments in an S3 bucket (2026-12-08)

The measurement installation's 279 attachment rows, each file copied to a bucket under
`logsheet/attachments/`, the application on the same machine as the store.

| What | Before | After |
|---|---|---|
| «تنظیمات» opening (counts rows whose file is missing), SeaweedFS 4.48 | 1.5–2.1 s — one `HEAD` per row | ≈0.5 s — one `ListObjectsV2` per day folder |
| The same against file-management 2.19.0's `/s3` (279 keys, none present) | — | ≈2.1 s |
| A download while the store is paused (`docker pause`) | 120 s, then 500 (SDK retries × read timeout) | 15 s, then 500 |
| Readiness while the store is paused | — | 503 in 3 s |
| A 300 KB PNG upload, SeaweedFS | — | 139 ms (file-management: 719 ms) |

**What changed to get there.** The missing-file count reads keys `ORDER BY storage_key` 500 at a
time and asks the store once per page (`BlobStore.existing`). The filesystem still checks each
path, which costs microseconds; S3 groups the page by folder, and the key layout
(`yyyy/MM/dd/<uuid>.<ext>`) makes one folder a day, so the ordering is what keeps a page to a
handful of listings. A call that moves no body has a 5 s attempt and 15 s total limit; reading a
download's body has none beyond `read-timeout` of silence, so a slow tablet on a 16 s read is not
cut (`S3BlobStoreContractTest`).

**A `Range` request reads only its range.** Spring serves a range by `skip` and read; the S3
resource turns a skip before the first read into `Range: bytes=N-` and aborts the connection when
the response is closed early, so a video seek does not pull the file from the start.

**Not measured:** a store on another host over the plant network; a bucket with millions of
objects (the sweep lists every object under the prefix, at 1,000 a page); a 50 MB video through
both stores at once.

---

# 4m. Measured by reading: what reference documents cost (V60)

| Where | Cost | Why it is acceptable |
|---|---|---|
| A round's bundle, the fill page, the fill-entry dialog | three queries whatever the size of the round — the template's documents, every asset's own in one `IN`, every frozen class's in one `IN` — each on `uk_reference_document_links (owner_type, owner_id, document_id)` joined to `reference_documents` by primary key | a round of 51 assets names at most 51 + a handful of owners; a round whose owners have no documents returns three empty results |
| A form's catalogue entry and fill page | one query per form | the catalogue is read on sign-in and refresh, not per keystroke |
| Opening a document from a round | the round's visibility check (the bundle's own), the document by id, its links (`ix_reference_document_links_document`), then at most one `exists` on the round's entries per link until one matches | per click, never per page; a document is linked to a handful of owners |
| The bytes | streamed from disk as a `Resource`; a `Range` request answers 206 with only that range, so pdf.js reads a large manual in chunks instead of loading it whole | memory does not grow with the file; the 50 MB ceiling (`app.reference-documents.max-file-size-bytes`) bounds the disk |

**Not measured:** a round on `logsheet_perf` with documents on every asset and class; the
viewer's first-page time for a 50 MB scanned manual over the plant Wi-Fi.

---

# 4n. Measured: five years at 40 rounds and 80 filings a day (2026-12-17)

The planning rate was raised from roadmap §54's 20 rounds and 20 × 20 filings a day to **40 rounds
and 80 field-form filings a day**. Five years of it were seeded into the measurement database by
copying its own submitted rounds and filings, re-dated one a half-hour and one a quarter-hour apart:
**73,391 rounds, 3,077,031 entries (about 42 assets a round), 147,103 filings, 2.36 GB**, on top of
the 235,000 assets of §4j. The JVM, PostgreSQL (in Docker, `shared_buffers` 2 GB,
`max_parallel_workers_per_gather` 2) and the load client shared one 8-core machine, so every
figure is pessimistic for a plant server with the database to itself. Every request in every run
answered 200.

## Two things this found, both fixed

| What | Before | After | Change |
|---|---|---|---|
| The tablet inbox of an operator with 24,000 rounds behind them and **none open** | 21 s | 57 ms | `findAssignedTo` filtered the open statuses in Java after reading every round the user was ever given; the statuses are now in the query (AGENTS.md #302). The same method serves `LookupGrantService` (twice a reference-list request) and «کارتابل من» |
| The dashboard, compliance and the overview's twelve-month trend, 50 users at once | dashboard 3.9 s, overview 30 days 23 s (p50) | 0.9 s, 7.9 s | `log_sheets.created_at` had no index, and the trend asks once per month, so one overview read the 87 MB table thirteen times. V73 adds `idx_log_sheets_created_at`; the trend's total database time in the same run fell from 1,451 s to 120 s |

An expression index on the readings' window, `COALESCE(completed_at, submitted_at)`, was tried at
the same time and dropped: the queries write `(:from IS NULL OR … >= :from)`, a generic plan cannot
use the index, and in the run it was chosen once (by a hand-typed `EXPLAIN`).

## Alone

| Request | Time |
|---|---|
| Tablet: inbox / card history / asset search / filings page (`/changes`) | 57 / 59 / 58 / 38 ms |
| Tablet: round bundle, 51 assets with cards | 235 ms |
| Panel: dashboard / alarm queue / log-sheet list / list by completion over a year / filings list | 205 / 118 / 154 / 134 / 90 ms |
| Panel: log-sheet detail, 51 assets | 351 ms |
| Reports: overview 30 / 365 days, compliance, exceptions, workforce (365 days) | 573 / 674 / 157 / 292 / 84 ms |
| Reports: data quality, asset parameters 90 days | 1.4 s / 361 ms |
| Excel: overview 365 days, every filing | 700 / 393 ms |

## Many users at once

Two kinds of run. **A realistic mix**: each user waits 5–20 s between requests (an operator spends
minutes on a round; this is still busier than a plant), and about 3% of requests are a report or
an Excel file. **A stress mix**: 0.5–2 s between requests and 16% reports, which is a room of
supervisors all refreshing reports at once.

| Users | Mix | Requests/s | p50 | p95 | Slowest |
|---|---|---|---|---|---|
| 100 | realistic | 8.3 | 109 ms | 1.6 s | 2.8 s |
| 200 | realistic | 16.3 | 124 ms | 3.0 s | 5.9 s |
| 50 | stress, before V73 | 8.5 | 3.4 s | 15.5 s | 36 s |
| 50 | stress, with V73 | 10.8 | 2.4 s | 10.4 s | 26 s |
| 100 | stress, with V73 | 8.5 | 8.5 s | 31 s | 47 s |

At 200 realistic users the tablet's own requests stayed at p50 36–150 ms (inbox, history, search,
filings page, bundle) with a p95 of 0.6–5 s; the p95 is the moment a few heavy pages ran together.

**The stress mix saturates the database's CPU at about 10 requests a second, and it is the reports
that do it.** Each one holds one of the ten pool connections for seconds while it aggregates a
year of entries (about 600,000 at this rate), so light requests queue behind them. Fifty users
asking for the *same* report at the same moment (p50): overview 30 days 7.9 s, overview 365 days
36 s, exceptions 27 s, data quality 34 s (ten at once), asset parameters 18 s; the tablet's
requests in the same test stayed at 0.3–0.4 s, the bundle 2.5 s.

**Not changed, and the conditions that would change it.** A 365-day report reads every reading
of the year, and no index avoids that (reports.md, «Report performance at scale»). If reports are
opened by more than a handful of people at once, or one takes more than a few seconds on the plant
server, the remedy is the one reports.md names: a daily rollup of the entry aggregates (per unit,
per day, per severity and source), so a year is 365 rows rather than 600,000. A smaller step first
is to give reports their own small connection pool, so that a burst of them cannot starve the
tablets; neither is built.

**The older tablets' full form history** (`GET /api/form-submissions`) had no ceiling: it wrote
every filing of the caller in batches of 50 inside one transaction. For an operator with 108,000
filings it took 136 s, holding a connection throughout — about 1.3 ms a filing, so 20 s for
15,000. The current PWA reads only the paged `/changes` (38 ms), and with every tablet on such a
build the route was **removed the same day**: it answers 410 `CLIENT_UPGRADE_REQUIRED` and reads
nothing (forms.md, «Concurrent edits and incremental form history»).

**Not measured:** a plant server with PostgreSQL on its own host; writes under load (submits,
uploads) at 40 rounds a day, which is about one submit every 36 minutes; more than one instance.

---

# 4o. Fixed: one asset's save on the web fill page read the whole round (roadmap §8c, 2026-12-17)

`POST /log-sheets/{id}/entries/{entryId}/draft` — the dialog's save — loaded every entry of the
round twice (the ownership check and the write) and every attachment of the round once, to save and
re-render **one** asset. Filling a round asset by asset was therefore O(n²) in rows read. Now the
ownership check is `findByIdAndLogSheetId`, the write reads only the entries the request names, and
the card's files come from `AttachmentService.findForEntry`.

| Round | Entry rows read by one save, before | after |
|---|---|---|
| 2 assets | 10 | 10 |
| 40 assets | 124 | 10 |

Counted by Hibernate's statistics in
`WebFillEntryDialogIntegrationTest.oneAssetsSaveCostsTheSameOnATwoAssetRoundAndAFortyAssetRound`,
which fails if the 40-asset save reads more than the 2-asset one. What the save writes, the
revision it records and the HTML it returns are unchanged.

# 4p. Measured: looking a form up by number (V74, 2026-12-19)

On the five-year database of §4n (`logsheet_perf`), through the API on 8091, one operator, 25
lookups in a row of one approved permit:

| Request | p50 | p95 | max |
|---|---|---|---|
| `POST /api/form-verifications` (`VALID`, contents and uses) | 78 ms | 89 ms | 111 ms |
| `GET /api/form-verifications/profiles` | 33 ms | 49 ms | 52 ms |
| `GET /api/bootstrap`, for comparison, same server | 106 ms | 124 ms | 181 ms |

The SQL that finds the filing is 0.03 ms (`ux_form_submissions_verification_key`, two buffers);
the rest is the request itself, the unit-scope read, the audit row written on every lookup and
the answer's people, units and uses. «در انتظار تأیید» reads
`idx_form_submissions_awaiting_approval` as an index-only scan. V74 itself ran in 2.0 s on that
database. A lookup's cost does not grow with the number of filings; the audit table grows by one
row a lookup and is read only by filing id (`idx_form_verification_checks_submission`). Nothing
here needs attention at the planning rate (§54): at a few hundred lookups a day both tables stay
small for many years.

**Stages (V75), measured the same day** on 8091 / `logsheet_perf` after V75 applied in 1.0 s: a
lookup of a permit with three stages and three recorded uses p50 78 ms (unchanged — the stages are
read from the profile already loaded, the recorded stages by one `SELECT DISTINCT` on
`idx_form_verification_uses_submission`, and a use's photographs by one query for all the uses
shown). The filing page with three uses, their values and one photograph p50 98 ms, p95 127 ms
(the first render after the start, 717 ms, is template compilation). The sweep's search for
unclaimed photographs is an index scan of `idx_attachments_verification_unclaimed` (0.1 ms, ten
buffers), so it does not read the attachments of rounds and filings. A photograph is compressed on
the tablet before upload, as every attachment is.

# 4q. Measured: SQL reports and print formats (V78, 2026-12-23)

On a copy of the operational database (about 45,000 readings, 26 views), PostgreSQL 18, one run at a time:

| | Time |
|---|---|
| First build of all views | 6.3 s, once, on its own thread |
| Comparing them again with nothing changed | 0.2–0.5 s; before a run only a revision is compared |
| `SELECT *` of `readings`, whole plant | 19.2 s with JIT, **4.5 s without** |
| `SELECT *` of `assets`, whole plant | 10.9 s with JIT, **3.5 s without** |
| Most other views, whole | under 0.7 s |
| `count(*)` of `assets` for one unit | about 3 s: the unit's places and past rounds are resolved first |
| A report over `rounds`, through the page | 0.1–0.25 s |

**JIT is off for a report** (`ReportRunner.begin`). A view is hundreds of small expressions, and compiling them cost four
times what running them did. The scope functions are called as `(SELECT report.scope_units())`, which PostgreSQL evaluates
once a statement and not once a row.

A plant with years of data meets the time limit on a report that reads every reading; a date filter is what keeps it
short. Nothing is indexed for reports until a real one needs it.

Printing: a filing 0.1 s; a round of 47 assets and 14 photographs 0.7–1 s for the page and 0.5–0.9 s for the Word file, most of it reading
the round as its own page does. Word files are built two at a time.

# 4r. Measured: excuses and the adjusted rate (V79, 2026-12-24)

On a copy of the operational database inflated to **199,000 rounds, 40,000 of them expired and 55,000 with an excuse**,
PostgreSQL 18, application heap 900 MB, whole pages over HTTP:

| | Time |
|---|---|
| «عذرهای لاگ شیت», first page / filtered / page 400 | 0.21 / 0.19 / 0.31 s |
| «رویدادهای عذر موجه» | 0.07 s |
| «گزارش عذرها», 30 / 365 / 3,650 days (clamped to 365) | 0.10 / 0.30 / 0.28 s |
| «نرخ تحقق و تأخیر» with the adjusted rate, 365 days | 0.26 s |
| the dashboard, the log-sheet list, the alarm queue | 0.22 / 0.29 / 0.32 s |
| Excel: excuses (at the row ceiling) / excuse report | 1.1 / 1.7 s |

Under 26 parallel clients on one machine the same pages answered in 0.7–1.2 s at the median, 2 s at p95, with no error. The adjusted
rate adds two sums to the grouped query that was already there. The slowest request is still the tablet inbox, about 45 ms
**per open round** of that operator (28 open rounds: 1.3 s), unchanged by V79: a round without an excuse
costs no extra query ([roadmap.md §3](roadmap.md)).

# 5. Standing limits recorded elsewhere

| Subject | Where |
|---|---|
| Per-tick cost of `/api/log-sheets/inbox`, and the three options for reducing it | [roadmap.md §3](roadmap.md) |
| Whether 20 log sheets a day and 400 form filings a day make the reports slow, and what would justify an index or a projection | [roadmap.md §54](roadmap.md) |
| Which CBM additions stay on the existing write path, and which become a plant-wide scan of `form_data` if they are built as a report | [roadmap.md §57](roadmap.md) |
| Why the status-request queue's scope is resolved in SQL rather than materialised | §4d above, and [security.md F7](security.md) |
| Why API authorities are resolved per request and not cached | [README — Mobile API sessions](../README.md#mobile-api-sessions-stateful-jwt) |
| Audit write volume and the retention purge | [jobs.md](jobs.md) |
| The pre-change read behind every audited update, and what it costs | §4f above, and [jobs.md](jobs.md) |
| A lookup-list import's apply time, and why it is still synchronous | §4h above |
| Asset-count ceiling per log sheet, and why the scheduler only warns | [AGENTS.md](../AGENTS.md) gotcha #89 |
| PWA install payload, and the two changes that halve it | PWA `docs/deployment.md` |

### Offline form equipment refresh

The first request for each cached offline equipment field or line column sends its `knownRevision`. An indexed field lookup and a single-form filing-unit check avoid building a form catalogue for every page. The server reads the directory token within the same repeatable-read transaction as the page. A matching first page returns `unchanged` and the token. Otherwise the tablet follows the asset-ID cursor through the last page. A failed page, changed revision or stalled cursor leaves the previous complete field cache intact. Older servers cause a complete refresh. The token conservatively invalidates across fields when any tracked source changes. A changed field still requires memory proportional to its directory during download.

A "change" means a row actually changed. Under V46 the scheduler advancing a template's cursor rotated the token, and so did a statement that touched nothing. With templates due through the day, nearly every inbox pull downloaded every directory again (issue R-30). Since V49, the cursor columns and no-op statements leave the token as it is. Edits an administrator makes still rotate it. See [schema.md](schema.md#offline-equipment-directory-revision-v46-v49).

The live reference-list search (`GET /api/lookups/{code}/search`) checks its grant on every request. It used to read one form's fields per fillable form, twice. Since issue R-32 it reads all of them in a single query (`findByFormDefinitionIdInAndDeletedFalseOrderByOrderAscIdAsc`). That makes it one field query plus the open rounds, whatever the catalogue size. The device lease (`listsForFillableForms`) uses the same read.

### Reading accepted history (R-17, R-18)

Round bundles seek eligible entries per requested asset, in descending completion-time and sheet-ID order. They exclude the current sheet and apply the strict time cutoff before limiting to 30. Only then do they expand JSON. A rate check can need an older sparse key, so it has its own indexed latest-before lookup without the display window. Each round entry or group of form lines sends its configured numeric keys together. Unchanged form cells retain their prior evaluation. Sheet and form samples keep their original time and eligibility rules. The regression fixture exercises 47 assets and 1,150 accepted sheets (54,050 entries) and checks the index scan's actual rows per loop in PostgreSQL EXPLAIN ANALYZE.

In one PostgreSQL 16 fixture run, the bitmap plan read 1,150 index entries per asset and took 42.954 ms. With the V48 statistics, the ordered index scan read 30 entries on each of its 47 loops and the query took 3.239 ms. These are query-only fixture measurements. Use the execution plan and site data when setting bundle latency budgets.

### Names on the log-sheet detail page (R-19)

The detail page named people with `@labels.userDisplayName(id)` and classes with
`@labels.assetClassLabel(id)`, each a `findById`, inside the loops over entries, revisions, round
revisions, history and void submissions: two queries per revision and per entry, over 100 on a
47-asset round with history. The controller now collects every user id and class id the page shows
(`detailUserIds`) and resolves them with `userDisplayNamesFor` and `assetClassLabelsFor`, one
`IN` query each. The template reads the maps through `@labels.userNameFrom` / `classLabelFrom`,
which also take a null id (a SpEL map index refuses one, AGENTS.md). If a map is ever missing,
they fall back to the single lookup, so a label is never wrong.
`LogSheetDetailParametersIntegrationTest.namingMorePeopleDoesNotAddAQueryPerRow` counts prepared
statements: seven more revisions, each by two different users, add at most one statement.
Before, they added fourteen.

### The form-submission list (R-20)

`FormSubmissionListQuery` replaced one statement with `:x IS NULL OR …` filters and
`:unrestricted = TRUE OR s.subjectUnitId IN …`. Once PostgreSQL moves a prepared statement to a
generic plan, it cannot drop either branch, so a plant-wide viewer sorted every filing on every
page. Each filter is now added only when given; plant-wide and per-form views read the V51 indexes
in order, and a unit-scoped viewer reads `idx_form_submissions_subject_unit`. Rows are a
projection without `form_data` and the frozen field definitions, which were the bulk of every
entity the list used to load. The count query is skipped when the first page is not full. At the
planned 400 filings a day (about 146,000 a year) the first page no longer depends on the size of
the table. Deep pages still pay `OFFSET` and the count. Keyset paging would change the page
numbers on the panel and is not done.

### The 2026-12-12 list filters, sources and history ceiling

Not timed on the operational database; each is bounded by construction, and the reasoning is here
so a later measurement knows what to compare.

- **«سوابق بیشتر» with a ceiling (V66).** Each page now reads the window from the asset's newest
  round — at most `asset_card.history_max_rounds` + 1 rounds (≤ 101) through
  `idx_entries_accepted_history` — instead of `limit` + 1 from the cursor, then slices it in Java.
  At the default 10 that is 11 rows a page, fewer than the old default page of 21.
- **The register's «تنظیمات اختصاصی».** A separate statement (`filterListNarrowed` and its scoped
  twin), so the default page keeps its measured plan. `ranges`/`fields` compare `field_source` on
  the row already read; `rule` adds three EXISTS on the asset id, each on an index leading on
  `asset_id` (`idx_alarm_rules_asset`, `uq_alarm_rule_asset_exceptions_asset_field`, the
  `alarm_asset_settings` primary key). The badge per row is one grouped statement for the page
  (`AlarmRuleRepository.ownAlarmSettingsFor`).
- **Sources on the alarm and need pages.** `FormFilingLabels`: two primary-key lookups for a whole
  page (filings, then their forms), never one per row.
- **A filing's page.** Alarms: two partial-index lookups (`idx_alarms_form_submission`,
  `idx_alarm_events_form_submission`, V66), at most 50 ids, then the rows by id — the form twin of
  the log-sheet page's V61 path. Needs: `ux_maintenance_needs_submission_type` leads on
  `form_submission_id`.
- **The asset pickers.** `findReportableAssets` with at most 50 rows, the same query the alarm
  rules page's picker already runs.

### Form readings in an asset's history (V67, 2026-12-13)

The request was explicit that performance matters here, so each reader keeps the pre-V67 cost when
there is nothing new to read, and is bounded by construction when there is:

- **The probe.** `ReadingSource.ALL` on an asset no form ever recorded is read by the old round path
  after one `existsByAssetIdAndActiveTrue` — a single index probe on
  `idx_form_parameter_readings_asset_history`. `FORM` on such an asset returns empty without touching
  the round entries. Most assets of a plant are never on a form, so most pages pay one probe.
- **The report page (`/reports/asset-parameters`).** One keyset `UNION ALL` of the asset's finished
  round entries (V47's `idx_entries_accepted_history`) and its filings (`GROUP BY` filing over the
  V67 index), `LIMIT`/`OFFSET` of the page; then one batch each for the page's entry rows
  (`findReadingRowsByEntryIds`), samples, filings and form titles — five statements a page, never
  one per row. The `COUNT` runs only when the first page is full.
- **The chart.** One ascending range read of numeric samples (`findNumericSeries`) beside the round
  series it already read; merged in Java in one pass. Since 2026-12-13 each point also says whether
  it was a rate-of-change breach: the round query selects `breach_causes` on the row it already
  reads and a form sample carries `breach_cause`, so the colour costs **no statement**; the browser
  colours each segment from that boolean in one pass (`assetParameterSegmentColor`), with no
  recomputation of the rate.
- **The asset card in a bundle.** One `LATERAL … LIMIT perAsset` statement for every asset of the
  round, then — only when some asset has a filing — samples and titles in one batch each. A round of
  47 assets with no filing pays one statement more than before V67.
- **«سوابق بیشتر» with forms.** At most ceiling + 1 rounds and ceiling + 1 filings (≤ 202 rows at the
  maximum ceiling of 100), merged and sliced in Java, as the round-only path already did.
- **The asset history.** One grouped read of the filing events (`findFilingEventsForAsset`, bounded
  by `statusLimit`), beside the two journals it already read.

`AssetCardIntegrationTest.theRecentFilingsAndHistoryQueriesReadTheFormHistoryIndex` pins the plans:
with sequential scans disabled it asserts that `EXPLAIN` of the card's statement and of the
occasions statement names `idx_form_parameter_readings_asset_history`. Not timed on the operational
database, which has few form lines yet; re-measure when an asset carries thousands of filings.

### The integration API's form filings (V68)

Measured live on `logsheet_perf` (1,101 finished filings), 2026-12-13, with `curl` from the same
machine:

| Request | Time | Plan |
|---|---|---|
| list, every form, one page of 3 / of 200 | 54 ms / 158 ms | `Index Scan using idx_form_submissions_submitted`, no sort (0.2 ms in SQL) |
| list, `window=UPDATED&formCode=…` | 50 ms | V51's `idx_form_submissions_form_updated` |
| list, `assetId=470` over the whole window | 53–62 ms | **sequential scan**, `jsonb_path_exists` on each filing in the window: 4.9 ms for 1,101 filings |
| detail of one filing | 286 ms on the first call (cold), then tens of ms | primary key, then one statement per kind |

A page costs two statements on an index (the ids, the count) plus one each for filings, forms,
units, people and attachment counts — never one per row. The one cost that grows with the data is
the **`assetId` filter**: about 4.5 µs per filing inside the window, so at §54's planning rate of
400 filings a day a one-year window is about 146,000 filings and 0.65 s, and a week is under 15 ms.
The guide asks integrators to keep a narrow window with it and to add `formId`
([integration-api.md](integration-api.md) §17.6). **What would justify an index:** a consumer that
polls by asset over months. The fix then is a projection (`form_submission_assets (filing, asset)`
written on submit), not a GIN index on `form_data`, which would index every answer of every filing
to serve one key.

### Asset suggestions on the two asset reports (2026-12-13)

`GET /reports/options/assets?q=` (reports.md §7) is one query: `LIKE '%…%'` on code, name, Persian
name and tag, ordered by how the code matches, `LIMIT 15` — no count, unlike the page's own search.
Measured on `logsheet_perf` (234,981 assets, about eight times the plant), administrator path,
`EXPLAIN ANALYZE`: **1.4 s cold** (5,543 pages read from disk), **150–160 ms warm** for `P-001`,
`ASET-00-P` and `pump` alike — a parallel sequential scan with a top-N sort in 26 kB. It runs at
most once per 250 ms pause in typing, and an older request is aborted when a newer one starts.

It does **not** use V56's trigram index, deliberately: that index is partial on `active`, and the
reports look up retired assets too, whose history is exactly what someone opens these pages for.
At the plant's ~30,000 assets the same scan is a few tens of milliseconds. Revisit — a second
trigram index without the `WHERE active` — if a warm suggestion passes 300 ms on a real register.

### Attachment downloads on the integration API (V69)

A download reads the key row, the owner by primary key (round with its scope check, or filing),
the attachment by primary key, and — for a round's asset photo — that one entry; then one
existence check on the store (a `stat` on disk, a `HEAD` on S3) and the stream. The bytes are never
held in memory: the `Resource` is copied to the socket in chunks, and a `Range` request reads only
its part. `If-None-Match` with the published `sha256` is answered `304` after the same reads and
without opening the file. The limit that matters is the plant's line, not the database: each key
may have two downloads running at once (`app.integration.attachments.max-concurrent-per-key`),
so one consumer's back-fill of a year's photos cannot take the bandwidth the tablets sync on. Not
measured on a large store; the shape is the panel's own attachment download, which streams the
same way.

### Excel exports (R-21)

`ExcelUtils.writeWorkbook` builds an `SXSSFWorkbook` with a window of 100 rows: older rows go to
a temporary file, which `close()` deletes, instead of a full object model per cell (about a
kilobyte per cell with `XSSFWorkbook`). The rows are still gathered in memory by each caller before
the workbook is written, so «حداکثر ردیف خروجی» ("maximum export rows") is now capped at 200,000
(was 1,000,000), and a stored value above that is read as 200,000. `ExcelUtilsStreamingTest`
writes past the window and reads the file back.

### PostgreSQL's JIT, off on the application's connections (2026-12-13)

**The data-quality page was slow for a unit supervisor, not for an administrator.** On the test
plant (234,411 active assets, a supervisor of OP-UNIT01 with 7,198 reportable assets) the
silent-asset section's two scoped queries took **1.08–1.25 s each**; the administrator's
unrestricted pair took 55–80 ms. The plan was the right one (the per-asset probe the section above
chose for a unit) and every page was in shared buffers. The difference was **JIT compilation**: the
scope CTE over `sub_functions` and `asset_entries` pushes the estimated cost past PostgreSQL's
`jit_above_cost` (100,000), and compiling the plan cost about a second for a query that runs in
0.18–0.25 s without it.

| Query (warm, three runs) | `jit = on` | `jit = off` |
|---|---|---|
| Data quality, unit supervisor: silent count + page | 1,245 + 1,083 ms | **249 + 178 ms** |
| Data quality, unit supervisor: again | 1,131 + 1,083 ms | **181 + 179 ms** |
| Data quality, administrator: count + page | 60–219 ms | 55–80 ms |
| Full scan of `log_sheet_entries` with an aggregate | 15–31 ms | 12 ms |
| `asset_entries` ⟕ `log_sheet_entries`, grouped by class | 121–378 ms | 114–123 ms |
| Scope-template directory page (first run) | 537 ms | 57 ms |

No measured query became slower without it, and this workload — short indexed reads and a few
reports over at most a few hundred thousand rows — is not the one JIT is for. So the pool sets it
on every connection: `spring.datasource.hikari.connection-init-sql=SET jit = off`, overridable by
`SPRING_DATASOURCE_HIKARI_CONNECTION_INIT_SQL` (set it to `SET jit = on` to give it back). It is on the
pool and not in `postgresql.conf` so that every installation gets it, the Docker image and a
customer's own PostgreSQL alike. It affects only this application's sessions; `psql`, backups and
other clients keep the server's setting. **When you measure a query by hand, run `SET jit = off`
first**, or `psql` will show you a second the application never pays.

### The tablet's sign-in waited for the whole form asset directory (2026-12-13)

An operator of OP-UNIT01 (k.sadeghi on the test plant) waited a long time after sign-in before the
inbox showed any round. The rounds were not the cost: the inbox pull also refreshes the form
catalogue, the operator's filings, the reference lists and **every form's offline asset
directory**, and the inbox was published only after all of them. Form PERF-INSP has an offline
asset field with `HIERARCHY` coverage, which for that unit is **7,316 assets: 74 sequential
requests of 100**. The tablet clears the directory at sign-out (a shared tablet keeps no colleague's
data), so it was every sign-in. The SQL alone is about 1.2 s across the 75 pages (median 9 ms,
worst 90 ms, JIT makes no difference there); the rest is 75 round trips, each authenticated,
scope-checked and serialised.

Two changes, each compatible with an older peer:

- **The PWA publishes the inbox before the directory** (`useInboxSync.ts`,
  `pullDirectoriesInBackground`): rounds, forms, filings and lists first, then the inbox, then the
  directories in the background, one download per session at a time. Nothing a round needs is in a
  directory, a directory is stored only once its last page has arrived, and a form's asset field
  already says when its directory has not arrived yet.
- **A directory page may carry 500 assets** (`AssetFieldQueryService.DIRECTORY_MAX`; the tablet
  asks for 500): 15 requests instead of 74 for that unit. A tablet that asks for 100 still gets 100,
  and an older server still answers 100 and the cursor carries on. A search stays at 100
  (`DIRECTORY_LIMIT`). `ScopeTemplateDirectoryIntegrationTest` pins both.

Not measured end to end on a tablet: the operator's own sign-in needs their device enrolment and
password, which this review did not use. The SQL was replayed page by page against the test plant.


### Thirty tablets and eight panel users at once (2026-12-22)

40 s of mixed requests against the grown copy (22,342 rounds, 920,448 readings, 235,000 assets), a 1 GB
heap, ten database connections, everything on one developer machine. Milliseconds, median / 95th
percentile:

| Request | Before | After |
|---|---|---|
| All requests | 38.8 per second | **104.6 per second** |
| `GET /api/bootstrap` | 1232 / 2964 | 256 / 480 |
| Round bundle | 1308 / 2812 | 334 / 578 |
| `GET /api/forms` | 289 / 709 | 216 / 412 |
| Inbox | 386 / 1096 | 379 / 669 |
| Panel `/` | 1039 / 1731 | 678 / 911 |
| `/alarms` | 1079 / 3266 | 763 / 1099 |
| `/log-sheets` | 1147 / 1884 | 820 / 1134 |
| `/log-sheets/{id}` | 1172 / 2287 | 1189 / 1475 |
| `/asset-entries` | 2504 / 3523 | 1286 / 1797 |
| `/reports/overview` | 1515 / 3804 | 1396 / 1724 |

No request failed in either run. The change between them is one transaction per answer (R-39): each small
read of bootstrap and of the bundle used to borrow a connection, begin and commit, and under load they
queued for the ten connections. **Not all of the difference is that change**: «after» is the second run on
a server already warm. The first run after the change gave bootstrap 389 / 882 and the bundle 505 / 1296.

### Exports at the 200,000-row ceiling (2026-12-22)

1 GB heap, no failure: readings outside their band over a year 21.9 s (it ran out of memory before R-36),
audit log 13.4 s, assets 12.5 s, asset inventory 9.8 s, sub-functions 7.5 s, data quality 7.2 s, log
sheets 1.1 s for 22,338 rows (48 s for 10,000 before R-34).

### Compressed pages (2026-12-22)

`server.compression.enabled=true`. The panel is usually opened without nginx, which is what compressed the
tablet's traffic. 73 pages at two widths: 9,992 KB of HTML became 1,364 KB on the wire. The largest:

| Page | Before | On the wire |
|---|---|---|
| `/roles` | 262 KB | 17 KB |
| `/asset-status-requests` | 246 KB | 14 KB |
| `/asset-entries` | 213 KB | 22 KB |
| `/forms/{id}/fields` | 167 KB | 20 KB |

First paint on the same machine stayed at 0.1–0.45 s; the gain is on the plant's Wi-Fi. Photographs, Excel
and PDF files are not in the list: they are compressed already.

### The asset delete's field-data check (2026-12-17, §62 S-12)

Deleting an asset now first asks four `EXISTS` questions (`AssetFieldRecords.existFor`): form
readings, alarms, condition events and maintenance needs. Alarms and condition events have an
index led by `asset_id`. The two others do not, for every row: `form_parameter_readings`' asset
indexes are partial (`WHERE active`) and `asset_maintenance_needs` has one only for live needs,
while a retired reading or a closed need cascades just the same, so the check must see them. An
`EXISTS` stops at the first row, so an asset that has any finishes at once; one that has none
reads the table. That is an administrator's rare delete, never a page or a sync, and at the
§54 planning rate `form_parameter_readings` is a few hundred thousand rows after years — a
sequential scan of well under a second. **Not indexed on purpose**; a plain `(asset_id)` index on
`form_parameter_readings` is the change if deletes become routine or the table passes tens of
millions of rows.

<a id="v80-measurements"></a>
## Asset search and the silent-tablet list (V80, 2026-12-24)

Measured on a copy of the operational database, 234,981 assets, PostgreSQL 18 in Docker on a workstation.

| Search by a word, the whole register | Time |
|---|---|
| before V80: `LOWER(code) LIKE … OR LOWER(name) LIKE …`, four columns | 387 ms |
| `asset_search_norm(…) LIKE` on each row, no usable index | 3,265 ms |
| **V80: `search_text LIKE '%term%'`, trigram index** | **2 ms** |
| V80, a two-letter term, which no trigram index serves | 48 ms |

`idx_asset_entries_search_trgm` is 22 MB and replaces one of 21 MB; the table grew from 42 to 63 MB. A write of an asset
keeps one trigram index in step, as before.

`SilentTabletQuery` is one statement for the page and one for its count, whatever the page size; the dashboard runs the count
for an administrator only. With 300 users, 150,000 sessions and 2,000 open rounds the count took **0.1 s**: the newest
session of each user comes from `idx_api_sessions_user_newest`, and the cost that is left is walking the history of the users
who never reported an undelivered count. It grows with the number of users, not with the assets or the finished rounds.

<a id="december-25-measures"></a>
## Connections and memory held while a file travels (issues R-48, R-52, R-53, 2026-12-26)

**No database connection is held while the file store works.** The pool has ten connections for the panel, the
tablets and the jobs together. An upload used to keep one, and the round's row lock, while the bytes were written; with
S3 that lasts as long as the network does. Now each upload has two short transactions with the store between them, and
a download has none around it. `NoOutsideIoInTransactionTest` fails when a `@Transactional` method reaches the store or
`HttpClient`, and prints the path; `UploadOutsideTransactionIntegrationTest` shows it on a running application.

**One print, one query for its photographs.** `PrintFormatIntegrationTest` counts the statements of a Word file with one
photograph and with six: the numbers are equal. Each photograph used to repeat the access check of its record.

**An Excel file is converted while it is written.** `ListExportSupport.eachCell` gives the writer one changed row at a time;
a second list of the rows existed before. The rows of a report are still in memory once, at most 30 million characters.

<a id="inbox-r68"></a>
## The inbox when nothing changed (issue R-68, 2026-12-31)

`InboxCostIntegrationTest`, rounds of one operator, first pull and then the same pull with `X-Held-Bundles`:

| Rounds | Queries | Sent before | Sent now |
|---|---|---|---|
| 1 | 30 | 50 KB | under 1 KB |
| 5 | 118 | 250 KB | 1 KB |
| 20 | 448 | 1,005 KB, about 2 s | 4 KB |

**Queries and server time are the same**: a round is still built to know that it did not change. That is the price of a version that cannot miss a change. If the
server's time becomes the limit, the queries of `buildFullBundle` are the next thing to look at ([roadmap.md §3](roadmap.md)).

<a id="inbox-r82"></a>
**Measured again on 2027-01-02 (issue R-82)**, 47 assets a round, after two duplicate reads were removed (24 to 22 queries a round; the test fails above 22):

| Rounds | Queries | Time, loaded development machine | Sent when unchanged / in full |
|---|---|---|---|
| 1 | 31 | 110 ms | under 1 KB / 51 KB |
| 5 | 119 | 450 ms | 1 / 254 KB |
| 20 | 449 | 2.0 to 2.4 s | 4 / 1,021 KB |

A bundle takes about 50 ms to build, 22 of them for the asset cards; the hash takes less than 1 ms. A tablet asks on events (sign-in, reconnection, refresh, a submit, a
delivering push) and not on a timer, and requests that overlap share one answer, so this is not multiplied by the clock. No cache was added.

## The unit page and the size of the directory (issue R-69, 2026-12-31)

`/operational-units` read every user to draw its pickers. It now reads the people it shows: 47 KB, 9 queries and 4 user rows, with a small directory and with 5,000
more users in it (`OperationalUnitsPagePeopleIntegrationTest`). The picker asks the server for a page of names at a time.

<a id="round-page"></a>
## The page of a round with 300 assets (2026-12-31)

300 assets of 12 parameters, 100 of them with a superseded reading, one kept submission of the whole round: 4.4 MB of HTML, about
120 KB on the wire, 42,000 elements. Server started as in production; browser times on the development machine.

| | Before | Now |
|---|---|---|
| The server builds and sends the page, warm | about 1.2 s | about 0.75 s |
| Scripts of the page, before it can be used | 590–720 ms | about 300 ms |
| Clearing the search box, all rows back | about 430 ms | about 240 ms |

- **Links.** Each of the 900 links to a page was searched as a static file in every JAR (22% of the samples of a profile). Only links into
  `static/` are now (`StaticLinkConfig`). Every page of the panel gains from it, a long list most.
- **Layout.** The browser lays out the parameter table of an asset when it comes near the window (`content-visibility`, app.css). Its
  width is a constant, so no column moves while scrolling.
- **Left:** the rest is Thymeleaf writing 3,600 parameter rows. A round has about 50 assets in practice, a sixth of this.
- **Under an IDE the same page takes about three times as long**: devtools switches the template cache off. Measure without it.
<a id="needs-and-units"></a>
## Needs with several units, and filings with a follow-up unit (V92, 2027-01-02)

300,000 filings of one form in 40 units (one in 20 referred to another unit, one in 500 with unrecognised equipment) and 100,000 needs, 10,000 of them open, all on one
asset. Page times in the browser, warm, on the development machine:

| Page | Plant-wide | A supervisor of one unit |
|---|---|---|
| The filings of the form, first page and page 200 | 120–220 ms | 120–185 ms |
| «منتظر شناسایی تجهیز» | 170–215 ms | 80–90 ms |
| «نیازهای نگهداری», open | 230–270 ms | 160–190 ms |
| «نیازهای نگهداری», all states | 240–290 ms | 390–430 ms |
| One need | 260–420 ms | 200–300 ms |

- A supervisor's list of filings is two bounded branches, the filing unit and the follow-up unit, joined and cut again. Counting them is 23 ms.
- «موارد مشابه باز» first took **30 s** here: it read every open need of the asset and asked for the reader's units once for each. It is now one query of 21 rows.
- **Left:** the condition page of an asset lists all its open needs, 1.3 s with 10,000 of them. A real asset has a handful.
