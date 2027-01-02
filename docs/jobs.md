# Background Jobs and Async Work

Everything in the application that runs without a user waiting for it: what it does, where the
code is, how it is configured, and how it fails.

There are four kinds, and the distinction matters when you are debugging:

| Kind | Trigger | Survives a restart? |
|---|---|---|
| **Scheduled** (`@Scheduled`) | a timer or cron, forever | yes — the timer restarts |
| **Startup** (`ApplicationRunner`) | once, at boot | n/a — it *is* the restart |
| **Async task** (`@Async`) | a user action, on a thread pool | **no** — in-flight work is lost |
| **Manual long-running** | an admin presses a button | no |

---

# 1. Scheduled jobs

Two facts hold for every job in this section, and neither is visible in the code of any one of
them.

**Every `@Scheduled` method in this application runs on one thread.** `@EnableScheduling` with no
`TaskScheduler` bean and no `spring.task.scheduling.pool.size` gives Boot's default pool of
**one**, so the 60-second generation tick, the 60-second expiry tick, the import watchdog and the
three nightly crons all queue behind each other. Two consequences worth knowing: no scheduled job
can ever overlap another or itself — which is what makes the generation tick safe without any
locking inside one instance — and a slow job *delays* the others. `fixedDelay` measures from the
end of the previous run, so nothing piles up; a delayed tick arrives late and then catches up.

**So nothing long runs on that thread** (issue B-14, 2026-11-22). The thread stays single — the
guarantee above is kept rather than re-checked pair by pair under a larger pool — and the three
nightly jobs that walk something large only *start* their work there and hand it to a thread of
their own: the orphan-attachment sweep to `sweepExecutor` (the same thread a manual run uses),
the integration usage purge to its own single-thread executor, and the audit purge to
`purgeExecutor` (it always did). So those three can run beside the generation and expiry ticks;
none of them touches `log_sheets`, and a manual sweep could always run at any hour beside them.
Two consequences of the hand-off: an exception in the work is logged by the work itself (a
submitted task's exception is otherwise kept in its `Future` and logged by nobody), and a run
still in progress makes the next tick **skip**, never queue.

**Exactly one instance of this application may run against one database** — still the rule, and
still enforced by how it is installed. What changed on 2026-10-17 is the consequence of breaking
it: the generation tick now ends in a compare-and-set on the template's cursor, so a second
instance's rounds roll back instead of landing beside the first's. It is not a licence to run two;
it is the difference between a wrong number nobody can see and a warning somebody can read. See
"What a second instance does" below and [deployment.md](deployment.md). What it would take to lift
the rule — the complete inventory, per job and per store, and the deployment shape that removes
most of the work — is [roadmap.md §19](roadmap.md).

## Log sheet generation

| | |
|---|---|
| **Code** | [`LogSheetScheduler.generateDueSheets()`](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetScheduler.java) |
| **Trigger** | `@Scheduled(fixedDelayString = "${app.scheduler.log-sheet-gen-ms:60000}")` — every 60 s |
| **Does the work** | `LogSheetGenerationService.runScheduled(template, now, maxBackfill)` |

Finds every template that is due and generates its rounds.

```java
templateRepository.findByGenerationModeAndScheduleActiveTrueAndNextRunAtLessThanEqual(
        GenerationMode.SCHEDULED, now);
```

Three conditions must all hold: `generation_mode = SCHEDULED`, `schedule_active = true`, and
`next_run_at <= now`. A template with `active = false` is skipped inside the loop, so
deactivating a template stops generation without unsetting its schedule — the configuration
survives for when it is switched back on.

**`fixedDelay`, not `fixedRate`.** The delay is measured from the *end* of the previous run,
so a slow generation cycle cannot cause runs to pile up on top of each other.

### What a second instance does — **its work is thrown away, and it says so**

This is the one job in the file that is not safe to run twice at the same time. Until
2026-10-17 it failed **silently**: the tick read due templates with a plain `SELECT` — no
`FOR UPDATE`, no `SKIP LOCKED` — and advanced the cursor with a plain read-modify-write
(`template.setNextRunAt(boundary); templateRepository.save(template)`). Two instances read the
same `next_run_at`, both generated, and both advanced it; nothing refused the second insert,
because there is no unique constraint on `log_sheets` for a template and an occurrence. The result
was **two identical rounds in the operators' pool**, with no error and nothing in any log to say
why — which also means a compliance report counting a round nobody walked as a missed one.

**Measured, not reasoned about.** Two instances, one database, a template pushed sixty hours
overdue with back-fill at 60 so their ticks overlap for certain:

| | occurrences each instance generated | sheets left in the database |
|---|---|---|
| before | 20, **the same 20 in both** (ids interleaved 89, 90, 91, 92 …) | two per occurrence |
| after | 60, still the same 60 in both | **one per occurrence**, and one WARN |

**What stops it now** is the last statement of the tick:

```java
int advanced = templateRepository.advanceCursorIfUnchanged(
        template.getId(), cursorWhenRead, boundary, now);
if (advanced != 1) {
    throw new TemplateCursorMovedException(template.getId(), cursorWhenRead);
}
```

`runScheduled` is one transaction per template, and generation happens inside it — so the loser's
exception rolls back every round it had just created. In the measured run that was sixty of them,
and what reached the log was one line:

```
WARN  Template 1 was advanced by another writer during this tick; nothing was created.
      If this repeats, more than one instance is running against this database.
```

WARN and not ERROR, deliberately: losing this race is correct behaviour, and a log that cries wolf
is a log nobody reads. The same exception is raised, equally harmlessly, when an administrator
edits a template's schedule in the moment a tick is running — the administrator wins, one
occurrence is skipped, and the next tick carries on from the cursor they set.

**It also closed something nobody had noticed.** The tick receives a **detached** template (its
`SELECT` runs outside a transaction), so `templateRepository.save(template)` was a `merge`: it
wrote *every* column back from a snapshot that could be seconds old, quietly reverting any edit
made to the same template while the tick ran. The replacement writes two columns and nothing else.

**What is still not guarded** is the rest of a second instance's behaviour — two copies of every
scheduled job, two audit writers, two import watchdogs. The rule has not changed.

*Inside* one instance the single scheduler thread above makes this impossible, which is why there
is no lock. The exposures are therefore all operational:

- **A manual run against the production database.** `mvnw spring-boot:run` on the production host
  picks up `jdbc:postgresql://localhost:5432/offline_first_db` by default, and this project's own
  standing note — *after a manual local run, kill the port-8081 java process* — exists because
  manual runs happen. One left alive beside the service generates alongside it.
- **An upgrade where the old JVM has not exited.** The procedures in
  [deployment.md](deployment.md) stop the service before replacing the JAR for this reason.
- **A second node**, which [roadmap.md §12](roadmap.md) treats as unbuilt and lists this among
  the things it would have to solve first.

Everything else here is safe under duplication: expiry is a conditional `UPDATE`
(`expireIfStillOpenAndOverdue`), the three purges and the attachment sweep are idempotent
deletes, and the import watchdog only re-queues. So if this ever needs fixing rather than
avoiding, the fix is local: an advisory lock around the tick, or a unique index on the template
and occurrence — the second one also protects a single instance against a future change that
removes the one-thread guarantee.

### Backfill, and why it is capped

If the server was down for a week, a template on an hourly schedule is 168 runs behind.
Generating all of them would flood the operators' inbox with rounds nobody can now perform for
times that have passed.

`app.scheduler.log-sheet-max-backfill` caps how many missed runs are generated in one pass.

```properties
app.scheduler.log-sheet-max-backfill=${APP_SCHEDULER_LOG_SHEET_MAX_BACKFILL:0}
```

`LogSheetScheduler`'s `@Value` fallback is also `0`, deliberately matching the file: it used to
be `500`, a value reachable only when the property was missing, which would have turned the first
tick after a long outage into up to 500 back-dated rounds per template.

**The default is 0 — no backfill.** After an outage, generation resumes from now and the
missed windows stay missed, which is the honest outcome: nobody walked the plant during the
outage, and manufacturing sheets that claim otherwise would be worse than the gap. Raise it
only if you have a specific reason to want the empty sheets on record.

### A sheet over the asset limit is still generated

`app.log-sheets.max-assets-per-sheet` (300) is refused where a **person** creates the work —
saving a template, creating a custom sheet. Here it is only a WARN:

```
Template 12 generated a sheet of 412 assets, over the configured maximum of 300
— generated anyway, because skipping a scheduled round is worse than a large one.
```

A `SCOPE` template re-resolves its hierarchy on every run, so a template that was well inside the
limit when it was saved crosses it the day somebody registers a new plant system — with nobody
having edited anything. Refusing here would mean the round silently does not happen: the shift
finds no work, and there is nothing to look at but an absence. A large sheet is a visible problem
and a much better one to have.

`app.log-sheets.warn-assets-per-sheet` (150) warns below the refusal threshold, so a scope that is
trending toward the limit says so before it crosses. See
[log-sheets.md](log-sheets.md#how-many-assets-one-sheet-may-hold).

### Failure handling

Each template is generated inside its own `try`. One template with a broken scope logs an
error and the loop moves on — one bad configuration must not stop generation for the whole
plant.

```java
} catch (Exception e) {
    log.error("Scheduled generation failed for template {}: {}", template.getId(), e.getMessage(), e);
    businessEventLogger.error("SCHEDULER_GENERATE", "templateId=" + template.getId(), e);
}
```

## Log sheet expiry

| | |
|---|---|
| **Code** | [`LogSheetScheduler.expireOverdueSheets()`](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetScheduler.java) |
| **Trigger** | `@Scheduled(fixedDelayString = "${app.scheduler.log-sheet-expiry-ms:60000}")` — every 60 s |

Closes rounds whose deadline has passed: `PENDING`, `ASSIGNED` and `IN_PROGRESS` sheets with
`due_at <= now`. **Every one of them expires.**

```java
for (LogSheet sheet : overdue) {
    try {
        logSheetService.tryExpireOverdue(sheet.getId(), now);   // → EXPIRED, own transaction
    } catch (Exception e) { log.warn(...); }                    // that sheet only; retried next tick
}
```

**One transaction per sheet, never one per tick** (issue B-13). The scheduler method is
deliberately not `@Transactional`: when it was, `tryExpireOverdue` joined the outer transaction,
and one sheet that threw marked the whole tick rollback-only — every expiry of that tick was
undone, and of every later tick for as long as the same sheet kept throwing. Now a failing sheet
is logged at WARN with its id, stays open, and is retried on the next tick; the others expire.

### It used to branch, and why that branch was removed

A sheet carrying `draft_saved_at` was auto-submitted as its own final record, and only a sheet
with nothing recorded expired. The rationale was sound — an operator who walked the plant and ran
out of time produced real measurements — but the mechanism made the wrong body decide.

**Nothing is discarded by the change.** The readings stay exactly where they were written, in
`log_sheet_entries`; only the sheet's status differs. What moved is *who decides that a partial
round counts as done*: the scheduler used to, silently, at the moment a clock ran out. A
supervisor does now — `extend`, which reopens the round with its values intact, then complete.

**It also had to go for progress sync to be safe.** Since V4, `draft_saved_at` has two writers:
the panel's save-draft and a tablet's progress push. Keeping the branch would have auto-submitted
**every mobile round** the moment its deadline passed, finalising work an operator was still
walking — the exact opposite of what the column meant when the branch was written.

### What follows from it, and what to do about each

| Consequence | What to know |
|---|---|
| A web draft at its deadline is now `EXPIRED`, not `SUBMITTED` | The compliance report counts it as a missed round. That is a real change in the numbers, in the direction of the truth: nobody submitted it |
| Its readings become invisible to every report | Not a new rule — **every** entry-level reporting query filters on the sheet being completed (`SUBMITTED` or `APPROVED`, via `LogSheetStatus.COMPLETED_STATUSES`), and always has. The readings are in the table and reachable from the sheet's own page |
| **No asset status change request is raised** for it | The sharpest loss. A status observed in the field is never proposed to a supervisor. The lever is `extend` → complete, which raises them normally |
| The integration API returns it as `EXPIRED`, windowed on `expired_at` | Honest, but a consumer on the default `statuses=SUBMITTED` will not see it |

**The mitigation is the «پیشرفت» column**, on `/log-sheets` and «کارتابل من»: every row shows
«N از M دارایی», expired ones included. A round that was three-quarters walked and then expired is
visible at a glance rather than having to be inferred, which is what makes the supervisor's
decision to extend it possible at all.

**`EXPIRED` is still not final.** This job races every tablet that is out of coverage and will
often win, so a sheet it expired can still be completed afterwards by an offline submission whose
`completed_at` falls before `due_at`. `EXPIRED` is in `COMPLETABLE_STATUSES` for exactly that
reason, and the status list this job scans (`OPEN_FOR_EXPIRY_STATUSES` — `PENDING`,
`ASSIGNED`, `IN_PROGRESS`) holds only open statuses, so neither a completed round nor an
approved one can be expired out from under a supervisor. `COMPLETABLE_STATUSES` in turn
excludes `APPROVED`, so the reverse race — a late offline submit landing on a round somebody
has already reviewed — is preserved as a void submission instead of overwriting it. See
[log-sheets.md § When the server rejects a submission](log-sheets.md#6-when-the-server-rejects-a-submission).

### The ownership guard on completion

Every completion still goes through the atomic `submitIfStillCompletable`, which re-checks that
the row is assigned to whom the caller read a moment ago, so a concurrent takeover cannot lose to
a stale submit.

> The second, inverted guard — `requireUnassigned`, "the row must still have **no** assignee" —
> went with the auto-finalise branch that was its only caller. It existed because a pool sheet has
> nobody to compare against and an unguarded update would have let the scheduler complete a sheet
> somebody claimed a moment earlier. The clause was a tautology for every other caller, so
> removing it changed nothing for any surviving path. **If an unassigned-completion path is ever
> reintroduced, bring the guard back with it.** Regression tests:
> `LogSheetExpiryFinalizeIntegrationTest`.

## Orphan attachment sweep

| | |
|---|---|
| **Code** | [`AttachmentSweepService.scheduledSweep()`](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentSweepService.java) |
| **Trigger** | `@Scheduled(cron = "${app.attachments.sweep.cron:0 0 2 * * *}", zone = "${app.attachments.sweep.zone:Asia/Tehran}")` |
| **Admin UI** | Settings → attachment maintenance (run on demand, watch progress, cancel) |

Deletes attachment files that no database row refers to — on disk, or under
`<prefix>attachments/` in the bucket when `APP_STORAGE_TYPE=s3`
([deployment.md](deployment.md#attachments-in-an-s3-bucket)). It never sees the other namespaces
(reference documents, import files): each is a store of its own, and on the filesystem the start
refuses directories that overlap (`overlappingDirectoriesStopTheStart`).

**Since V75 it also removes unclaimed stage photographs**: a photograph uploaded during a stage
after a lookup that no use named (the stage was abandoned, or the person retook it), older than
`grace-hours`, row and file both, in batches through `AttachmentService.purgeUnclaimedVerificationFiles`
(`idx_attachments_verification_unclaimed`). A claimed one is a use's evidence and is never removed.
It runs after the quarantine step and before the file walk.

**In S3 mode** the sweep lists only that prefix, 1,000 objects a page, so a bucket shared with
other systems or installations is safe; it uses the object's `LastModified` as its age, and there
are no directories to prune. **A store that cannot be reached fails the sweep** — the run ends with
an error on the Settings card — rather than counting every file as missing: `exists` is false only
for a 404 (AGENTS.md #271).

```properties
app.attachments.sweep.enabled=${APP_ATTACHMENTS_SWEEP_ENABLED:true}
app.attachments.sweep.grace-hours=${APP_ATTACHMENTS_SWEEP_GRACE_HOURS:24}
app.attachments.sweep.cron=${APP_ATTACHMENTS_SWEEP_CRON:0 0 2 * * *}
app.attachments.sweep.zone=${APP_ATTACHMENTS_SWEEP_ZONE:Asia/Tehran}
```

### Why orphans exist at all

The row is the source of truth and the file is a satellite, so anything that removes a row
without going through `AttachmentService.delete` leaves the bytes behind:

- **A deleted log sheet.** `attachments.log_sheet_id` is `ON DELETE CASCADE`, so the rows
  vanish inside the database and nothing ever tells the filesystem. This is the common case.
- **A crash mid-upload.** The file is written before the transaction commits; if the process
  dies in between, the file exists and the row never will.
- **A database restore to an earlier point.** Rows go back in time; files do not.

None of these are bugs to prevent. They are the normal cost of keeping bytes out of the
database, and this job is the other half of that trade.

### The grace period is the entire safety design

A file younger than `grace-hours` is **never** deleted, even with no row. Between writing the
bytes and committing the transaction there is a window in which a perfectly good upload looks
exactly like an orphan. A sweep running in that window would delete a file an operator had
just captured, and the row would then point at nothing.

Twenty-four hours is enormously more than that window needs, which is the point: the cost of
waiting is some dead bytes for a day, and the cost of being wrong is lost evidence.

### An open log sheet is never at risk, and the grace period is not why

Worth stating plainly, because the arithmetic looks alarming: an operator fills a sheet online
at 10:00, takes a photo, and the sheet is not completed until the next shift — past the 02:00
pass and past the 24-hour grace period. The photo is safe, and it would still be safe if the
sheet stayed open for a month.

`AttachmentService.upload` is `@Transactional` and writes the **row and the file together**. The
file is referenced from the instant it exists, so it is never an orphan and the sweep never
considers it. The sheet's status is not consulted anywhere in the sweep — completion, expiry and
finalisation are irrelevant to it.

The grace period exists for the one case that genuinely has no row: a crash between `store()`
writing the bytes and the transaction committing. That window is milliseconds; the grace is a
day. `aPhotoOnAnUnfinishedLogSheetSurvivesNoMatterHowLongTheSheetStaysOpen` ages a referenced
file to three days precisely so the grace period cannot be what saves it.

### The reverse case is reported, never repaired

A row whose file is missing is **counted and shown to the administrator, and left alone.**
Deleting those rows would erase the only remaining record that something was lost, exactly when
somebody most needs to know.

That count is paged, not `findAll()`. It runs on every sweep *and* every time an administrator
opens the Settings page, over the one table here guaranteed to grow with every photo the plant
ever takes; reading it whole to count a subset is the shape that already cost this application
an `OutOfMemoryError` (AGENTS.md 9b-2). Only the storage keys are fetched, 500 at a time.

**A cron, not a fixed delay.** A fixed delay pins the sweep to whenever the server last
restarted, so a lunchtime deploy moves the nightly maintenance to lunchtime forever. The zone
is explicit because "midnight" is meaningless without it — a server running in UTC would sweep
at 03:30 Tehran time.

**The scheduled run only starts the sweep** (issue B-14): it goes through the same
`synchronized` start as the Settings button and the walk runs on `sweepExecutor` (thread
`attachment-sweep`), not on the scheduler's one thread — a sweep of the whole storage root used
to hold every generation and expiry tick for as long as it took. The check and the claim are one
locked step, so a scheduled pass and a manual one started at the same moment run **one** sweep;
before, the scheduled path checked `isRunning()` outside that lock and both could start. A
scheduled tick that finds a sweep running logs it and does nothing. `@PreDestroy` interrupts a
running sweep at shutdown; it deletes file by file, so the next run carries on. Regression:
`ScheduledLongJobsOffSchedulerThreadTest`, and
`AttachmentSweepIntegrationTest.theScheduledSweepRunsInTheBackgroundAndCompletes`.

## Integration usage purge

| | |
|---|---|
| **Code** | [`ApiKeyUsageRetentionService`](../src/main/java/com/hnp/backendofflinefirst/service/ApiKeyUsageRetentionService.java) |
| **Trigger** | `@Scheduled(cron = "${app.integration.usage-retention.cron:0 0 3 * * *}", zone = "…:Asia/Tehran")` |
| **Pool** | Its own single-thread executor (`api-key-usage-purge`, daemon) — the scheduled method only submits the run (issue B-14). Each batch commits through `ApiKeyUsagePurgeService` |

A run still in progress makes the next tick skip rather than queue; a failure is logged by the
task itself at ERROR and clears the flag, so the next night runs; `@PreDestroy` interrupts a run
at shutdown, which loses nothing because each batch has already committed. `purge(now)` itself
stays synchronous on its caller's thread — the integration test calls it directly.

Deletes `api_key_usage` rows older than `app_settings.auditRetentionDays` — the same retention
setting the audit purge uses.

**Scheduled, where the `audit_log` purge is a button — and the difference is deliberate.** An
administrator presses that button because they have decided a policy and picked a convenient
moment to walk a large table. Nobody presses this one, because nobody thinks about it: an
integration polling once a minute writes ~1,400 rows a day whether or not anybody is watching,
and a table that only grows is a disk that eventually fills. Left to a button it would be
pressed exactly once, during the incident the full disk caused.

**It reuses `audit.retention.days` rather than adding a setting.** "How long do we keep a record
of who did what" is one policy question; answering it twice invites the two answers to drift,
with the surprising half being the one nobody remembers configuring.

**A cron, not a fixed delay** — the same choice, and the same reason, as the attachment sweep: a
fixed delay pins the run to whenever the server last restarted, so a Tuesday-afternoon restart
means every future purge runs mid-shift, forever. 03:00 local, an hour after the sweep so the two
do not contend.

**Batched, and each batch is its own transaction.** `ApiKeyUsagePurgeService` is a *separate
bean* for a reason that is easy to get wrong: `@Transactional` works through a proxy, so a
self-invoked `@Transactional` method on the retention service would have done nothing, the
`@Modifying` delete would have failed for want of a transaction, and the failure would have
surfaced at 03:00 on a server nobody is watching. Same shape as `AuditLogPurgeService`, which
exists for the same reason.

**`MAX_PASSES` bounds the loop** even though it provably terminates — the proof is a property of
the predicate, not of the loop. Hitting the limit is a WARN and the next run continues, rather
than a scheduled task that never finishes. Same reasoning as the entry-severity backfill.

Rows whose `api_key_id` is null — requests that presented an unknown key — are purged like any
other; the nullable foreign key is what makes recording them possible in the first place.

Set `app.integration.usage-retention.enabled=false` to disable, in which case nothing trims the
table and somebody has to.

---

## Audit retention purge

Also a scheduled job since 2026-10-13 (`0 0 4 * * *`), but documented under
[§3 Async task pools](#audit-retention-purge-1) because the interesting part is its own
single-thread executor and its cancellable progress state, not the cron.

---

## Alarm evaluation

`AlarmQueue.scheduledNudge` — every `app.alarm.evaluation.poll-ms` (60 s), first after
`initial-delay-ms` (30 s). The behaviour it serves is [alarms.md](alarms.md).

**The schedule only nudges.** Every `@Scheduled` method here shares the one scheduler thread
(above), so the evaluation itself runs on `AlarmQueue`'s own single daemon thread
(`alarm-eval-N`) — never on the thread log-sheet generation and expiry are waiting for.

**Two ways in, one drain.** A completion, void or restore of a round, and a submit, void or reopen
of a form, inserts a row into `alarm_evaluation_requests` inside its own transaction and, **after it commits**, nudges the
alarm thread — so an alarm appears within moments of a round arriving. The scheduled nudge is the
guarantee for everything else: a nudge discarded because a pass was already queued (the executor
holds one running and one waiting; a third is pointless and dropped), a process that stopped
before its nudge ran, an evaluation that failed.

**A pass** (`AlarmEvaluationProcessor.drain`) claims due rows twenty at a time with
`FOR UPDATE SKIP LOCKED`, leases them for five minutes, and evaluates **one round per
`REQUIRES_NEW` transaction**. A round whose evaluation fails — an optimistic-lock collision with a
supervisor acknowledging the same alarm, a lost race on the one-live-alarm index, a database
hiccup — rolls back alone, keeps its row with a backoff (30 s, 1 min, 2 min … capped at an hour)
and its last error, and the rest of the batch carries on. It is never given up on: an unjudged
alarm is a bug, and the row says why. ERROR is logged from the fifth failure.

**Safe under N instances** — the only job here that is, by construction: rows are claimed with
`SKIP LOCKED` and leased, evaluation is a recomputation, and the one-live-alarm index turns any
remaining race into a retried transaction.

**A round's completion can never fail because of it.** That is the point of the queue: the
completion's only alarm work is one INSERT with no unique key.

## Alarm webhook delivery

`AlarmWebhookDispatcher.scheduledNudge` — every `app.alarm.webhook.poll-ms` (15 s), first after
`initial-delay-ms` (20 s). With no receiver registered a pass is one indexed query that claims
nothing (V21: receivers live in `alarm_webhook_endpoints`, not in configuration).

Same shape as the evaluation: the schedule only nudges a dedicated thread (`alarm-webhook`), and
an evaluation pass that raised or escalated anything nudges it too. A pass sends at most 500 due
`PENDING` rows, **one at a time**: it claims a row (`SKIP LOCKED`), leases it for connect + request
timeout + 60 s **and counts the attempt before the POST**, sends it **with no transaction open** and
writes the outcome in a new one, if the row is still its own (issue R-84: a late failure of a lost
lease is dropped, a late success kept). 2xx → `DELIVERED`. Anything else → backoff (30 s … 1 h) until
the attempts in force, then `FAILED`, visible on `/alarm-webhooks` and «ارسال‌های وب‌هوک»
(`/alarm-deliveries`), resent only by an administrator (one row, or every failed one at most 500 a
press). **The attempts (V70)** are `alarm.webhook.max_attempts` from «تنظیمات» (1–50), or
`app.alarm.webhook.max-attempts` (10) while that setting is empty — read once at the start of each
pass (one primary-key read), so a changed number applies to the next attempt of every pending row.
The POST itself goes through `SignedWebhookPost`, the one place the target check, the signature,
the timeouts, the bounded read of the answer and the deadline on that read (R-58) are written.

**One row per receiver (V21).** The claim joins the row's endpoint and takes only rows whose
receiver is **active**: a paused receiver's queue waits unattempted, and a row claimed just before
its receiver was paused gives its attempt back. Before each request the target is checked again
(`AlarmWebhookTargetPolicy`); a refused target is a failed attempt recorded with its reason. The
request is signed per attempt; only the status code of the answer is kept.

**At-least-once.** A process killed between the receiver's 2xx and the «delivered» write resends
after the lease. The receiver deduplicates on `X-Event-Id`.

**Why the schedule must not POST.** A receiver that is down makes a pass a sequence of connect
timeouts — five seconds each, up to five hundred rows. On the shared scheduler thread that would
stop log-sheet generation and expiry for the duration. `AlarmWebhookIntegrationTest
.theScheduledPassNeverHoldsTheSharedSchedulerThread` pins it.

## Requests to other systems (V71)

`OutboundDelivery.scheduledNudge` — on the same schedule as the alarm webhook
(`app.alarm.webhook.poll-ms`, 15 s; first after `initial-delay-ms`, 20 s), and only a nudge: the
work runs on its own single thread, `outbound-requests`, never on the shared scheduler thread. A
press nudges it after its commit (a press that rolls back sends nothing). The shape is the alarm
webhook's, deliberately: a pass claims due `QUEUED` rows of `outbound_requests` one at a time,
at most 500, with `FOR UPDATE SKIP LOCKED` joined to **active** targets (a paused
target's requests wait unattempted; one claimed just before the pause gives its attempt back),
leases each for connect + request timeout + 60 s **counting the attempt before the POST**, decrypts
the target's credential, sends through `SignedWebhookPost` **with no transaction open**, and writes
the outcome in a new one under the same rule of ownership. With nothing queued a pass is one indexed query
(`idx_outbound_requests_due`).

What an answer does is a table in `OutboundDelivery.read` and in
[outbound-requests.md](outbound-requests.md) §5: a 2xx is `ACCEPTED` (a number was found) or `SENT`;
a 4xx other than 408/429, or a success condition that did not hold, is `REJECTED` and not retried;
anything else is retried with the same backoff (30 s doubling to 1 h) until the attempts in force —
**the same number as the alarm webhook** (`alarm.webhook.max_attempts`, else
`app.alarm.webhook.max-attempts`) — then `FAILED`. A credential the current
`APP_OUTBOUND_SECRETS_KEY` cannot open is a failed attempt with that reason, never the value. Every
outcome is one line on the record's own history — a form's or a round's `EXTERNAL_REQUEST`, on a need (`ACTION_SENT`, `ACTION_ACCEPTED`, `ACTION_REJECTED`,
`ACTION_FAILED`); a retry in between writes none. Only an administrator or the need's press
permission resends, and a resend reuses the id and the stored bytes.

**At-least-once**, as for the webhook: a process killed between the target's 2xx and the write
resends after the lease, and the target deduplicates on `X-Event-Id`. One instance per database,
like every job here; a second instance's pass would skip the rows the first holds (`SKIP LOCKED`)
rather than send them twice, but the rule is not relaxed for it.

## Excuse events (V79)

`ExcuseEventScheduler.excuseExpiredRounds`, every `app.scheduler.excuse-events-ms` (60 s). For each event
that is not cancelled and ended within the last 31 days, it excuses the `EXPIRED` rounds of its units whose deadline
falls inside the event and that nobody excused yet, 500 at a time, one transaction per event. The rounds are
taken with `FOR UPDATE SKIP LOCKED`, so one somebody is working on waits for the next pass. An event that
fails is logged and tried again; the others go on. Idempotent: `ux_excuses_current` allows one current excuse per
round. Without an event it is one indexed query a minute.

**Generation asks the same table.** Before raising a round, the generation tick asks whether an event suspends
its unit at that moment (`ExcuseEvents.holdsBack`). If so the cursor advances, no round is raised, and
one row goes to `log_sheet_excuse_skipped_runs`, in the same transaction.

## Report views and published reports (V78)

`ReportReviewService.nudge` — only when `app.sql-reports.enabled`; every `app.sql-reports.view-check-ms` (5 min; first after
5 s), and only a nudge: the work runs on its own single thread, `report-views`. A pass compares the forms, classes and
templates with the views (`ReportSchemaService`) and rebuilds those whose text changed. If anything changed, every published
report is planned again without being run; one that no longer runs, or whose column changed its type, is closed to its readers with a note for
its author. It then deletes runs older than `app.sql-reports.run-log-days`. With nothing changed a pass is a few
short reads (0.2–0.5 s on the plant's copy).

A lock it cannot take at once postpones that view to the next pass, so saving a form never waits. A report the database could
not judge (a full server, a lost connection) is asked again next time and never closed for it. The same comparison runs before every
report run, so a stopped timer delays nothing a reader sees.

Two instances would repeat the work and not harm it: the build holds an advisory lock.

# 2. Startup runners

These implement `ApplicationRunner` and run once, after the context is ready. Two have a fixed
place: `AdminBootstrapRunner` runs first (`@Order(0)`) and `ProductionReadinessRunner` last
(`Ordered.LOWEST_PRECEDENCE`), so the readiness check sees the account the bootstrap just created.
The others have no order among themselves.

## Admin bootstrap

| | |
|---|---|
| **Code** | [`AdminBootstrapRunner`](../src/main/java/com/hnp/backendofflinefirst/config/AdminBootstrapRunner.java) |

Creates the `admin` / `admin123` account **only when no user holds the ADMIN role**, flagged
`must_change_password` (V50, issue R-12), so the first panel sign-in shows only the password page
and the tablet API refuses it a token. On a populated database it does nothing.

`personnel_code` is `NOT NULL`, so the bootstrap account gets the deterministic placeholder
`ADMIN`, which the administrator replaces from the users page.

> **Change this password before the system leaves your desk.** It is a first-boot convenience,
> not a credential. The panel now insists at the first sign-in.

## Restored database guard

| | |
|---|---|
| **Code** | [`RestoredDatabaseGuard`](../src/main/java/com/hnp/backendofflinefirst/config/RestoredDatabaseGuard.java) |

**Not an `ApplicationRunner`**: those run when the web server already answers, and this must be done before a tablet can be given an id. It is a
`SmartInitializingSingleton`, after Flyway and before the port opens. It calls `skip_ids_after_restore()` (V85): in a life of the database it has seen before nothing
happens; in a new one every id counter moves 100,000 and the seconds since 2027-01-01 further (V91, issue R-79) and a WARN is logged (issue R-72, [backup.md](backup.md#ids-after-restore)). An advisory lock makes two
instances do it once. **If it fails the application does not start**, on purpose: running on would mix two records without anybody noticing.

## Alarm webhook — importing the old configured address

| | |
|---|---|
| **Code** | [`AlarmWebhookLegacyImportRunner`](../src/main/java/com/hnp/backendofflinefirst/config/AlarmWebhookLegacyImportRunner.java) |

**Once per database**, on the first start after V21: if `app.alarm.webhook.url` is set, it becomes
a receiver named «وب‌هوک پیکربندی سرور» (configured key and contact switch, every event and every
alarm, a freshly generated signing secret), and deliveries queued before V21 and still waiting are
attached to it. Without an address nothing is created, and any waiting row with nowhere to go is
failed with a reason rather than left queued for ever. It writes `alarm.webhook.legacy_imported`
into `app_settings` **only on success**, so a failure is logged and retried at the next start, and
it never stops the application booting. After that it only warns while the old settings are still
present — so deleting the imported receiver in the panel is final.

## Production readiness check

| | |
|---|---|
| **Code** | [`ProductionReadinessRunner`](../src/main/java/com/hnp/backendofflinefirst/config/ProductionReadinessRunner.java) |

Reads four settings and asks `ShippedAdminPasswordProbe` one question. It then says, at **WARN**,
which of them are still the values that ship in this repository:

| Setting | Why it matters if unchanged |
|---|---|
| `app.auth.jwt.secret` | The shipped value is **published in this repository**. A deployment still using it can have a token for any user forged by anyone who can read it — and nothing downstream notices, because the token verifies |
| `app.cors.allowed-origins` | `*` lets any origin drive the API with a user's credentials. **Empty** is warned about too, and deliberately not corrected: an empty allow-list refuses every cross-origin caller, which is right for a PWA served same-origin behind nginx and is the behaviour a running plant already has — but it also strips the CORS headers from the 401, so a tablet served from another host cannot tell an expired session from a server it cannot reach (finding 18g) |
| `app.auth.ldap.trust-self-signed` | With LDAP on, the domain controller's certificate is not verified, so the bind is interceptable |
| `spring.datasource.password` | `offline_first_app` (the fallback in `application.properties`) or `postgres`. Only `postgres` was recognised before issue R-12, so an unconfigured install never saw this line |
| An active local administrator's password (LOCAL or HYBRID, holding `POST:/users/{id}/change-password`) | Still `admin123`. `ShippedAdminPasswordProbe` compares one hash per such account and flags each one `must_change_password` |

It also mentions a secret that has been changed but is shorter than 64 bytes — accepted, but
worth saying. `JwtService` separately **refuses to start** below 32 bytes, which is the HS256
floor.

**By default it warns and never refuses**, deliberately. This application is run locally with exactly these
defaults many times a day, and a boot that fails on them becomes something to switch off rather
than something to satisfy; a plant already running must also never be blocked from restarting by
a rule that was fine yesterday. So it is loud instead — a bordered block, every boot, until the
configuration is fixed. That is the property the README checklist does not have.

A site that wants refusal sets `app.security.enforce-production-config=true` (issue R-12): startup
then fails with an `IllegalStateException` naming what to change. `app.security.accept-insecure-defaults-until=yyyy-MM-dd`
is the dated escape hatch, logged at every start and refused again after that day. It is not
tied to a Spring profile, because the documented Windows install already runs `--spring.profiles.active=prod`.

Every finding is reported in one pass rather than one per restart, since three restarts to
discover three problems means two of them are never seen.

## Entry severity backfill

| | |
|---|---|
| **Code** | [`EntrySeverityBackfillRunner`](../src/main/java/com/hnp/backendofflinefirst/config/EntrySeverityBackfillRunner.java) |

Stamps `max_severity` on log sheet entries written before that column existed.

A NULL there means "never evaluated", which is invisible to the exception report — and that
reads as "nothing is wrong" rather than "this was never checked."

**Idempotent and self-disabling.** It selects only entries whose severity is still NULL *and*
that actually have values, so a second boot finds nothing:

```java
long pending = logSheetEntryRepository.countUnevaluatedWithValues();
if (pending == 0) return;
```

On a normal boot that is one count. Safe to leave in place permanently — it is what makes the
column correct on any environment that gets it later.

It drains in passes of 1,000 entries and groups 200 sheets per transaction rather than reading
the whole candidate set into heap, and it evaluates each row against **that sheet's own
`field_definitions_snapshot`**, so historic rows are judged by the ranges that applied when they
were recorded — the same rule the live write path follows.

**Per asset, like every other write path.** It calls the three-argument
`EntrySeverityEvaluator.apply(entry, defs, assetOverride)`, passing
`fieldDefinitionsService.frozenDeltaFor(sheet, entry.getAssetId())`. The two-argument form it
used before judges a re-banded machine against its class's range — and unlike the read paths
that had the same defect, **this one writes the answer to the database**, where the exception
report and any external poller then read it as fact. Sheets raised before V5 carry a null
snapshot and resolve exactly as they always did.

### "Has values" must mean what the evaluator means by it

The predicate is the whole design, and it was wrong:

```sql
-- was: every untouched entry matched this, forever
WHERE max_severity IS NULL AND form_data IS NOT NULL

-- now: the same test EntrySeverityEvaluator applies
WHERE max_severity IS NULL
  AND form_data IS NOT NULL
  AND jsonb_typeof(form_data) = 'object'
  AND form_data <> '{}'::jsonb
```

A sheet is raised with **one entry per asset** and submitted whether or not every asset was
reached, so an untouched entry holds `'{}'` — not SQL NULL. The evaluator reads an empty map as
"nothing to judge" and writes `max_severity` straight back to NULL, so those rows satisfied the
old predicate again on the next boot, and the next. On the live database that was **3,093
entries** read, their sheets loaded and their definition snapshots resolved on *every single
start*, followed by:

```
Entry severity backfill complete: 3093 entries stamped.
```

Nothing had been stamped. The line was not a summary of work done, it was a summary of work
attempted and silently undone. After the fix the same database logs nothing at all on boot,
because there is nothing to do — and start-up dropped from 12.4 s to 10.2 s.

`jsonb_typeof` is there for the json literal `null`, which is neither SQL NULL nor `'{}'` and
which Hibernate hands the evaluator as a null map — the same loop with a different spelling.

The drain loop has a hard pass limit. Its termination depends on every stamped row leaving the
candidate set, which is true today; the failure mode of that ever becoming false is an
application that never finishes starting, so the limit turns it into a warning and a boot
instead. `EntrySeverityBackfillRunnerIntegrationTest` pins all of it.

## Outbound secrets check (V71)

`OutboundSecretsStartupCheck` refuses to start the application when a target's credential or a
secret fixed header is stored encrypted and `app.outbound.secrets-key` (`APP_OUTBOUND_SECRETS_KEY`)
is empty or not 32 bytes of Base64. Two indexed `EXISTS` reads; with no sealed value it passes
whatever the key says, so an installation that never uses a credential needs no key. Failing at
boot is the point: without it every send would fail later, quietly, one request at a time. It does
not check that the key **opens** the values — a wrong key is reported per attempt
([deployment.md](deployment.md)).

## Import job recovery

| | |
|---|---|
| **Code** | [`ImportJobRecoveryRunner`](../src/main/java/com/hnp/backendofflinefirst/config/ImportJobRecoveryRunner.java) → `ImportJobService.recoverStaleRunningJobs()` |

Cleans up import jobs that a shutdown interrupted.

- **`RUNNING`** → `FAILED` with "Import interrupted by server restart." The thread that was
  processing it is gone; nothing will ever finish it.
- **`PENDING` with its file still on disk** → re-queued.
- **`PENDING` with the file gone** → `FAILED` with "Import file missing after server restart."

> This used to be the *only* way a stuck import job was ever cleared, which is why a wedged
> import meant a restart. It no longer is — `ImportJobWatchdog` handles a job whose thread
> died while the process kept running, and an admin can force-abandon one from the UI. This
> runner still covers the case neither of those can see: the process itself went away, taking
> the worker with it.

**It rests on there being exactly one instance, and it is the sharpest edge of that rule.** The
premise is "a `RUNNING` row at boot means the process that owned it died" — true with one
instance, false with two. A second instance starting would mark the import the first one is
*actively running* as failed **and delete the uploaded file underneath it**, and every starting
instance re-queues the same `PENDING` jobs (the guard in `ImportJobRunner.run` is a status read,
not a claim). Nothing warns, and the administrator reads "Import interrupted by server restart"
for an import nobody restarted. [roadmap.md §19a](roadmap.md) carries this and what it would take
to make it safe.

---

# 3. Async task pools

Configured in [`AsyncConfig`](../src/main/java/com/hnp/backendofflinefirst/config/AsyncConfig.java).

| Bean | Core | Max | Queue | Used by |
|---|---|---|---|---|
| `auditExecutor` | 2 | 4 | 256 | `AuditWriteService.save` — every audit row |
| `importExecutor` | 1 | 1 | 16 | `ImportJobRunner.runAsync` — one import at a time |

Both wrap tasks with `AsyncConfig::wrapWithMdc`, copying the request's MDC (correlation id,
username) onto the worker thread so a background log line can still be traced back to the
request that caused it.

## Audit writes

| | |
|---|---|
| **Code** | [`AuditWriteService`](../src/main/java/com/hnp/backendofflinefirst/service/AuditWriteService.java), driven by [`RepositoryAuditAspect`](../src/main/java/com/hnp/backendofflinefirst/aspect/RepositoryAuditAspect.java) |
| **Pool** | `auditExecutor` — 2–4 threads, queue `app.audit.async.queue-capacity` (2000) |
| **Config** | `app.audit.enabled`, `app.audit.async.core-pool-size`, `app.audit.async.max-pool-size`, `app.audit.async.queue-capacity`, `app.audit.snapshot.max-concurrent`, `app.audit.snapshot.wait-ms` |

An aspect intercepts **every** `CrudRepository.save`, `saveAndFlush`, `delete` and `deleteById`,
diffs the entity, and hands the row to the pool:

```java
@Around("execution(* org.springframework.data.repository.CrudRepository+.save(..))")
```

Nothing calls this explicitly. It applies to every repository except the eight types in
`AuditEntitySupport.EXCLUDED_TYPES` (`AuditLog`, `LogSheetActionLog`, `LogSheetEntry`,
`LogSheetEntryRevision`, `LogSheetVoidSubmission`, `ImportJob`, `ImportJobError`,
`ApiKeyUsage`) — `LogSheetEntry` being on that list is what keeps the mobile submit path out of
all of this.

### The pre-change read, and why a write never fails for it

The diff needs the row **as it was committed**, and the current persistence context cannot supply
it: by the time a service calls `save`, a validation query has usually auto-flushed, so the
managed instance, Hibernate's `loadedState` and the row this transaction can see all hold the
*new* values. So the aspect opens a second `EntityManager` and reads the row in a second
transaction, at READ COMMITTED. That is correct and there is nowhere cheaper to get it — and it
means **an audited update borrows a second connection while the caller's transaction is still
holding its first**.

Three things follow, and the first one was a defect until 2026-10-15:

- **The audit trail is never the reason a write fails.** A connection the pool could not supply
  inside that read used to come out of the aspect as the caller's own exception, so a busy minute
  turned a supervisor pressing save into an error page, over a row nobody had asked for. It is
  caught now: the write proceeds, a WARN names the entity type and id, and **no audit row is
  written** — deliberately not a row with no previous values, because an UPDATE recorded as a
  CREATE is a confident falsehood in the one table whose job is to be evidence.
- **The concurrency is bounded.** `app.audit.snapshot.max-concurrent` (4) caps how many of these
  reads are in flight, so the pile-up that an unbounded version allows — every pool connection
  held by a request that wants a second one — cannot happen. A read that cannot get a permit
  within `app.audit.snapshot.wait-ms` (5 s) gives its audit row up rather than waiting on the
  pool. Keep the cap well under `spring.datasource.hikari.maximum-pool-size`.
- **What it costs is now written down** rather than guessed at — see
  [performance.md §4f](performance.md), including the one case that pays the read and always
  finds nothing.

Each recorded change also produces **one** line in `audit.log` via `AuditTrailLogger` — action,
entity, id, actor, and the names of the fields that moved. Not the values: the authoritative
copy with old and new values is the `audit_log` table, which has its own retention setting and
an admin page. It used to write into `business.log` at one line per changed *field*, which on
live data meant 42,498 audit lines against roughly 40 real business events. See the logging
section of [README.md](../README.md#application-logging-files-under-applogpath).

### ⚠ The failure mode this pool was built around

**This is an unbounded producer against a bounded queue.**

A bulk operation enqueues one audit task per saved row. Measured against live data: a
1,143-row `main_functions` import produced exactly 1,143 `audit_log` rows. A 9,942-row asset
import enqueues roughly 20,000 tasks (asset + activation history), plus ~400 more from
progress updates and stored error rows.

With the original `queueCapacity` of 256 and the **default abort policy**, filling the queue
made `ThreadPoolTaskExecutor` reject with:

```
TaskRejectedException: ExecutorService in active state did not accept task
```

thrown **into the calling thread** — the import — which then failed with a message naming an
executor that has nothing to do with importing, and no row number. ("active state" means the
pool is healthy and merely full, which is why the message reads as nonsense in context.)

**Fixed, in three parts.** All three matter; the third is the one that is easy to miss.

| # | Change | Why |
|---|---|---|
| 1 | `auditExecutor` uses **`CallerRunsPolicy`** | A full queue makes the producer perform the INSERT itself. The import slows to the rate audit can sustain instead of dying. |
| 2 | `queueCapacity` 256 → **2000** (`app.audit.async.queue-capacity`) | Absorbs an ordinary bulk write without ever reaching (1). |
| 3 | `ImportJob` / `ImportJobError` added to `AuditEntitySupport.EXCLUDED_TYPES` | See below — this one was a correctness bug, not a volume problem. |

**Why (3) is not just noise reduction.** The job row is re-saved every 25 rows by the progress
listener, and one `ImportJobError` row is saved per stored error. On the live database those
two accounted for **2,574 of 4,503 audit rows — 57% of the entire trail was the import's own
paperwork**. Worse, it was circular: the queue the import filled was the same queue that then
rejected the `save` writing the job's *final status*, so the job could not even record that it
had failed. Writing a job's status must not depend on the pipeline that job is saturating.

**The cost of `CallerRunsPolicy`.** The audit INSERT then runs on the caller's thread in its
own `REQUIRES_NEW` transaction, briefly holding a **second** pooled connection on top of the
one the caller already has. Keep `spring.datasource.hikari.maximum-pool-size` comfortably
above the number of threads that can be mid-write at once; the default of 10 absorbs this.

Verified live after the fix: five consecutive 9,942-row imports, every one `COMPLETED` in
~2.2 s (the run that used to fail took 7.5 s before dying), with zero new `import_jobs` or
`import_job_errors` audit rows.

## Excel import jobs

| | |
|---|---|
| **Code** | [`ImportJobService`](../src/main/java/com/hnp/backendofflinefirst/service/importjob/ImportJobService.java), [`ImportJobRunner`](../src/main/java/com/hnp/backendofflinefirst/service/importjob/ImportJobRunner.java), [`ExcelImportService`](../src/main/java/com/hnp/backendofflinefirst/service/ExcelImportService.java) |
| **Pool** | `importExecutor` — **1 thread**, queue 16 |
| **UI** | `/batch-import` |

```properties
app.import.storage-path=${APP_IMPORT_STORAGE_PATH:./data/imports}
app.import.max-stored-errors=${APP_IMPORT_MAX_STORED_ERRORS:500}
app.import.max-rows=${APP_IMPORT_MAX_ROWS:10000}
app.import.async.core-pool-size=${APP_IMPORT_ASYNC_CORE_POOL_SIZE:1}
app.import.async.max-pool-size=${APP_IMPORT_ASYNC_MAX_POOL_SIZE:1}
```

**Deliberately serial.** Pool size 1, and `assertNoActiveImport()` refuses a submission while
any job is `PENDING` or `RUNNING`. Two concurrent imports of overlapping master data would
race on the uniqueness checks and produce results neither user could explain.

### The flow

1. `submit()` — permission check, `.xlsx` check, no-active-import check, store the file, count
   rows, enforce `max-rows`, insert the job as `PENDING`.
2. `scheduleRun()` — registers an **`afterCommit`** hook rather than dispatching immediately.
   The async thread must not look up a row the submitting transaction has not committed yet.
3. `ImportJobRunner.runAsync` — marks `RUNNING` (stamping the first `heartbeat_at`), dispatches
   on `entity_type`, streams rows.
4. `complete()` / `fail()` / `cancelComplete()` — final status, then the uploaded file is
   deleted either way. All of them no-op on a job that is already terminal.

### The page

`/batch-import` polls `GET /batch-import/jobs` every 2.5 s while anything is live. That
endpoint returns `{busy, jobs}`, not a bare array, and the distinction is the point:

- `jobs` is scoped to the **caller** (`listRecentJobs(userId)`).
- `busy` is **system-wide** — it is `hasActiveImport()`, the same check `submit()` enforces.

The page cannot derive one from the other, so it must be told. Without `busy` on the wire the
form stayed disabled from the upload redirect until a full page reload (a finished import
looked identical to a running one), and inferring it from `jobs` would re-enable the form
while *another user's* import was running.

Row actions are **Stop** (cooperative cancel), **Delete** (terminal jobs only), and
**Abandon** — which appears only on a `RUNNING` job flagged `stalled`. Every one of them goes
through `AppCsrf.postJson`; a bare `fetch` POST is silently swallowed by the CSRF filter (see
gotcha #69 in [AGENTS.md](../AGENTS.md)).

### Progress, heartbeat and cancellation

`ImportProgressListener` fires **every 25 rows**, and does three things: writes
`processed_rows`, stamps `heartbeat_at`, and checks the cancel flag.

```java
ImportProgressListener progress = (processed, total) -> {
    if (importJobService.isCancellationRequested(jobId)) throw new ImportJobCancelledException();
    importJobService.updateProgress(jobId, processed, total);   // also sets heartbeat_at
};
```

**Cancellation is cooperative.** `ImportJobCancellationRegistry` is an in-memory
`ConcurrentHashMap` of flags; pressing Stop raises a flag that the *running thread* reads at
the next tick. Flags do not survive a restart, which is fine — neither does the job.

**Which is exactly why there is a heartbeat.** A flag the thread is supposed to read is not a
cancellation mechanism once that thread is gone. `heartbeat_at` (V2) is the liveness signal
that lets everything else tell a slow import from a dead one — a dead job never advances
`processed_rows` either, so progress alone cannot answer the question.

### How a job can no longer get stuck

A job stranded at `RUNNING` is far worse than a failed one: `assertNoActiveImport()` is
**system-wide**, so one wedged row blocked the next import for *every* user, and
`ImportJobRecoveryRunner` only runs at boot. The documented remedy used to be "restart the
application". Four things now close that off:

| Guard | Covers |
|---|---|
| `catch (Throwable)` in `ImportJobRunner` | `OutOfMemoryError` — an `Error`, not an `Exception`, and the realistic death of a large workbook read into heap in one piece. The status is written, then the `Error` is rethrown. |
| `ImportJobService.forceFail` | The failure handler failing. A native `UPDATE` that touches no persistence context, triggers no audit advice and enqueues nothing — there is nothing left that can fail while recording that something failed. |
| **`ImportJobWatchdog`** (below) | A thread that vanished without reaching any handler at all. |
| **Force-abandon** in the UI | Someone who does not want to wait for the watchdog. |

`complete()`, `fail()` and `forceFail()` all refuse a job that is already terminal, so a
worker that turns out to be alive after being written off cannot resurrect the row and claim
a clean finish for an import somebody already restarted.

### ⚠ Remaining limitations

- **Errors do not stop the run.** Row failures are collected and processing continues to the
  end; this is intentional (you want the whole error list, not the first one), but it means a
  file where every row is invalid still runs to completion.
- **The whole workbook is read into memory.** `new XSSFWorkbook(inputStream)` is not
  streaming, so `app.import.max-rows` (10,000) is also a heap limit in disguise. Raising it
  without moving to a SAX reader trades one failure for another.

## Import watchdog

| | |
|---|---|
| **Code** | [`ImportJobWatchdog.failStaleJobs()`](../src/main/java/com/hnp/backendofflinefirst/service/importjob/ImportJobWatchdog.java) |
| **Trigger** | `@Scheduled(fixedDelayString = "${app.import.watchdog-ms:60000}")` — every 60 s |
| **Does the work** | `ImportJobService.failStaleRunningJobs(cutoff)` |

Fails `RUNNING` jobs whose `heartbeat_at` is older than
`app.import.stale-timeout-minutes` (default **15**, `0` disables), and raises their cancel
flag in case the thread is merely wedged rather than dead.

**`fixedDelay`, not `fixedRate`** — same reason as log-sheet generation: a slow pass must not
let runs pile up.

**Why fifteen minutes when a healthy import ticks every 25 rows.** Wrongly failing a live
import costs a redo; leaving a dead one in place blocks every user until the next restart.
Fifteen minutes is far beyond any plausible gap between ticks, so the watchdog is never the
thing that decides a borderline case. The **UI** uses a much shorter two-minute threshold
(`ImportJobSummaryDto.STALLED_AFTER_MS`) to decide whether to *offer* the abandon button —
that only shows a control a person must still confirm, so it can afford to be eager.

A whole pass is wrapped in `try/catch`: a watchdog that dies on one bad pass stops silently,
and the stuck-import problem comes back with no explanation.

## Audit retention purge

| | |
|---|---|
| **Code** | [`AuditRetentionService`](../src/main/java/com/hnp/backendofflinefirst/service/AuditRetentionService.java) |
| **Trigger** | `@Scheduled(cron = "${app.audit.retention.scheduled.cron:0 0 4 * * *}", zone = "…:Asia/Tehran")`, **and** the button on the settings page |
| **Pool** | Its own `Executors.newSingleThreadExecutor` — not `auditExecutor` |

Deletes `audit_log` rows older than `app_settings.auditRetentionDays`, and after them the tablets' reports of
removed work (`device_data_purges`, by `received_at`) with the same cutoff and batch size (issue R-54). The number the
settings page shows counts the audit rows only; the reports are written to the log.

```java
long cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(retentionDays);
```

**It used to be manual only, and that was the inconsistency.** The argument for the button was
that retention is a compliance policy somebody must decide deliberately rather than have a cron
quietly enforce. That argument is still right about the *policy* — and the policy is still
`audit.retention.days` in `app_settings`, decided by an administrator, bounded 1..3650, default
90. What the schedule decides is only **when an already-decided policy is applied**.

Meanwhile the entry three sections above — the integration usage purge — had already made the
opposite case for a smaller table: *"a table that only grows is a disk that eventually fills.
Left to a button it would be pressed exactly once, during the incident the full disk caused."*
`audit_log` is the **larger** table and had the weaker guarantee. A 2026-10-13 production review
found it; the schedule closes it.

**`app.audit.retention.scheduled.enabled=false` restores the old behaviour exactly** — the button
is untouched either way — for a site that does want every deletion to be a deliberate act.

**04:00** keeps it clear of the integration usage purge (03:00) and the attachment sweep (02:00),
so no two of them walk a large table at once. A cron rather than a fixed delay, for the reason
the sweep records: a fixed delay pins the job to whenever the server last restarted.

**It never throws.** A scheduled method has no caller to report to, so a failure would be a stack
trace every night. A purge already running — a manual one, or a previous night's still going —
means there is nothing for this run to do, and it says so at INFO. It also refuses a retention
below one day outright: the setting cannot be zero today, but an unattended deleter that would
remove the entire audit trail on a bad read is not a thing to leave to one layer of validation.
`AuditRetentionScheduleTest` pins these behaviours.

**Deletes in batches** of `app.audit.retention.batch-size` (default 5,000) rather than one
statement, so a purge of millions of rows does not hold one enormous transaction or lock the
table against live writes.

Progress is an in-memory `AtomicReference<AuditRetentionProgress>` — one purge at a time,
cancellable, and the state is lost on restart (the deletes already committed are not).

**Its own single-thread executor** so a long purge cannot occupy audit-writing threads. A
retention pass that blocked new audit rows would be self-defeating.

---

# 4. Synchronous work that behaves like a job

## The mobile sync batch

`POST /api/log-sheets/batch` is **not** async — it runs on the request thread, **one
transaction per item**.

```properties
app.sync.batch-max-items=${APP_SYNC_BATCH_MAX_ITEMS:500}
```

The cap exists so one oversized batch cannot tie up a connection and a thread for an unbounded
time. A real offline backlog is tens to low hundreds of items per device, not thousands.

Synchronous is the right choice here: the device needs to know, in the response, which items
were accepted so it can clear them from its queue. An async job would mean a second round trip
and a much harder reconciliation.

**The transaction boundary is around the item, not the loop** (finding 18e, fixed 2026-10-17). It
was around the loop, which contradicted the per-item result the device is given: every refusal
this code *decides* is a return value, but anything that *threw* rolled back the completions
already accepted, the void-submission rows written for superseded ones, and the results that said
which was which. No work was lost — `clientActionId` makes the retry free and nothing had been
committed — but an item that throws deterministically took the other 499 with it on every pass,
and the operator watched a queue that never drained with nothing on the server naming the poison.

A batch is a transport optimisation, not a unit of work: each sheet is one operator's finished
round and means nothing to the next one. So each item now commits or rolls back alone, and a
thrown exception becomes that item's `ERROR` — an outcome this endpoint already returns and the
PWA already parks with its message, so no client change was needed. What stays inside the
boundary is what has to be atomic: the compare-and-set that claims `SUBMITTED`, the entries
merged under it, and the asset status requests it raises.

The propagation is `REQUIRED`, deliberately: **nothing may wrap this call in a transaction.** The
controller does not, and if a caller ever does, the item would join that transaction and one
failure would again take the batch with it. `REQUIRES_NEW` is the wrong answer — AGENTS.md #138
has the reason, which is also why the test suite would have caught it.

The same boundary applies to `POST /api/log-sheets/progress`.

## The asset condition refresh (V58) — before commit, never scheduled

There is **no job** for the asset condition. `AssetConditionService.requestRefresh(assetIds)` is
called by `AlarmLifecycle.record` (every alarm change) and by `MaintenanceNeedService` (a need
raised, moved, withdrawn or restored). The first call in a transaction binds a set of asset ids to
it and registers a `beforeCommit` synchronisation; later calls add to the set. Just before commit
the persistence context is flushed, the suggestion of each asset is recomputed in three queries
(live alarms, live needs, existing rows), and a row and a `SUGGESTED` event are written only when
the state or the reason changed. So a round that raises five alarms on one pump refreshes that pump
once, and a filing that raises nothing touches nothing.

It runs **inside** the writer's transaction, on purpose: the alarm and the condition it implies
commit or roll back together, and a condition never describes an alarm that does not exist. The
cost is small and bounded — measured at about 30 ms on a filing that raises one need, against a
235,000-asset database ([performance.md](performance.md)). Outside a transaction (no
synchronisation active) the refresh runs immediately.

**For tests:** a `@Transactional` test never commits, so the refresh never runs on its own. Call
`TransactionSynchronizationUtils.triggerBeforeCommit(false)` before asserting on
`asset_conditions` (AGENTS.md).

---

# Configuration summary

| Property | Default | What it controls |
|---|---|---|
| `app.scheduler.log-sheet-gen-ms` | 60000 | Generation tick |
| `app.log-sheets.max-assets-per-sheet` | 300 | Refused at template/custom-sheet creation; **warned only** here |
| `app.log-sheets.warn-assets-per-sheet` | 150 | A log line for a sheet worth knowing about |
| `app.scheduler.log-sheet-expiry-ms` | 60000 | Expiry tick |
| `app.scheduler.log-sheet-max-backfill` | 0 | Missed runs generated after an outage |
| `app.attachments.sweep.enabled` | true | Nightly orphan sweep on/off |
| `app.attachments.sweep.grace-hours` | 24 | Minimum file age before deletion |
| `app.attachments.sweep.cron` | `0 0 2 * * *` | When it runs |
| `app.attachments.sweep.zone` | `Asia/Tehran` | Which "2 a.m." |
| `app.audit.enabled` | true | Audit trail on/off |
| `app.audit.async.core-pool-size` | 2 | Audit writer threads |
| `app.audit.async.max-pool-size` | 4 | Audit writer ceiling |
| `app.audit.async.queue-capacity` | 2000 | Queue depth before `CallerRunsPolicy` makes the producer write |
| `app.audit.retention.batch-size` | 5000 | Rows per purge batch |
| `app.audit.retention.scheduled.enabled` | `true` | Whether the nightly `audit_log` purge runs at all (`false` = button only, the pre-2026-10 behaviour) |
| `app.audit.retention.scheduled.cron` | `0 0 4 * * *` | When it runs (04:00 local, after the integration purge at 03:00) |
| `app.audit.retention.scheduled.zone` | `Asia/Tehran` | The zone that cron is read in |
| `app.import.max-rows` | 10000 | Rows accepted per Excel file (also a heap limit — POI is not streaming) |
| `app.import.max-stored-errors` | 500 | Error rows kept per job |
| `app.import.async.core-pool-size` | 1 | Import threads (keep at 1) |
| `app.import.stale-timeout-minutes` | 15 | Silence before the watchdog fails a RUNNING job (`0` disables) |
| `app.import.watchdog-ms` | 60000 | Watchdog tick |
| `app.sync.batch-max-items` | 500 | Items per mobile sync batch |
| `app.integration.usage-retention.enabled` | `true` | Whether the integration usage purge runs at all |
| `app.integration.usage-retention.cron` | `0 0 3 * * *` | When it runs (03:00 local, after the attachment sweep) |
| `app.integration.usage-retention.zone` | `Asia/Tehran` | The zone that cron is read in |
| `app.integration.usage-retention.batch-size` | `5000` | Rows deleted per committed batch |
| `app.alarm.evaluation.after-commit` | `true` | Evaluate a round's alarms right after it commits (off only in tests) |
| `app.alarm.evaluation.poll-ms` | `60000` | The scheduled alarm-evaluation nudge |
| `app.alarm.evaluation.initial-delay-ms` | `30000` | Its first run after startup |
| `app.alarm.webhook.immediate` | `true` | Wake the webhook thread when an evaluation changes an alarm or a receiver is saved or resumed (off only in tests; the scheduled nudge still runs) |
| `app.alarm.webhook.url` | *(empty = off)* | Where alarm events are POSTed. Configuration, never data |
| `app.alarm.webhook.api-key` | *(empty)* | Sent as `X-API-Key`. Never logged |
| `app.alarm.webhook.include-contact-details` | `true` | Supervisors' phone numbers in the payload |
| `app.alarm.webhook.connect-timeout-ms` | `5000` | Per request |
| `app.alarm.webhook.request-timeout-ms` | `10000` | Per request |
| `app.alarm.webhook.max-attempts` | `10` | Then `FAILED`; the default only — «تنظیمات» → «تعداد تلاش برای هر ارسال» (`alarm.webhook.max_attempts`, V70) overrides it when set |
| `app.alarm.webhook.poll-ms` | `15000` | The scheduled webhook nudge, and the requests-to-other-systems nudge (V71) |
| `app.alarm.webhook.initial-delay-ms` | `20000` | Its first run after startup (both) |
| `app.sql-reports.view-check-ms` | `300000` | The report-views nudge (only while `app.sql-reports.enabled`) |
| `app.sql-reports.run-log-days` | `180` | How long the list of report runs is kept |
| `app.outbound.secrets-key` | *(empty)* | `APP_OUTBOUND_SECRETS_KEY`: the AES-256 key sealing target credentials (V71). Required at boot once any is stored |

## Debugging checklist

**A scheduled job is not running:**
1. `@EnableScheduling` present? (It is, on `AsyncConfig`.)
2. For generation: is the template `SCHEDULED`, `schedule_active`, `active`, and is
   `next_run_at` in the past?
3. Check the log for `[SCHEDULER]` business events and per-template errors.

**An import is stuck:**
1. ```sql
   SELECT id, status, processed_rows, total_rows, error_message,
          to_timestamp(heartbeat_at/1000) AS last_tick
     FROM import_jobs ORDER BY id DESC;
   ```
2. `RUNNING` with `heartbeat_at` not advancing → the worker is gone. **A restart is no longer
   needed**: the watchdog clears it within `app.import.stale-timeout-minutes`, or press
   **رها کردن** on the row to do it now. Then Delete works normally.
3. `error_message` mentioning `ExecutorService` → the audit queue overflowed, not the import.
   This should no longer be reachable (`CallerRunsPolicy`); if you see it on a current build,
   something has enqueued far more audit work than a bulk import does, and the pool config is
   the place to look rather than the importer.
4. Nothing stuck but submissions are refused → `hasActiveImport()` is system-wide. Check for
   *another user's* `PENDING`/`RUNNING` row, not just your own; the page's job list only shows
   yours, while the `busy` flag reflects everyone.

**A button on the batch-import page does nothing at all:**
1. Open the browser console and re-click. Silence with no network error is the CSRF signature.
2. Confirm the call went through `AppCsrf.postJson` — a bare `fetch(url, {method:'POST'})`
   gets redirected to the dashboard and returns HTML with status **200**, and the JSON parse
   then throws where nobody is listening. See gotcha #69 in [AGENTS.md](../AGENTS.md).
3. Check `<meta name="_csrf">` is present in the page source (`fragments/layout.html` emits
   it, and it is empty when the session has gone).

**Attachments are accumulating on disk:**
1. Is `app.attachments.sweep.enabled` true?
2. Files under `grace-hours` old are skipped by design.
3. Run it by hand from the settings page and read the counters — "rows with missing files" is
   the number that should worry you, and it is never repaired automatically.

## Related

- **[schema.md](schema.md)** — the tables these jobs write
- **[log-sheets.md](log-sheets.md)** — the lifecycle generation and expiry drive
- **[AGENTS.md](../AGENTS.md)** — the audit-queue trap, written up as a rule

### Invalid equipment selections on a scheduled occurrence

Generation validates the complete set of currently active scoped assets before persisting a sheet. An invalid filtered occurrence logs the template, occurrence and selection error, and advances the normal schedule cursor. No partial round is issued. Manual generation returns the configuration error to its caller.

### Rechecking displaced round attachments

At the beginning of a manual or scheduled attachment sweep, the worker selects up to 500 expired quarantine markers, oldest first. Each candidate gets its own transaction. The worker locks its round and, for asset media, its entry. A current, revision or void reference clears the marker. An expired, still-unreferenced candidate loses its row and the worker removes its bytes after commit. Backups include the bytes while the row exists. Further candidates wait for the next sweep. The grace setting is `app.attachments.reclaim-grace-days` (default 7, effective minimum 1). A disabled scheduled sweep requires a manual run to release reserve slots.
