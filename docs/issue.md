# Open issues — review of 2026-11-16

**Latest review.** [V91 follow-up review of 2027-01-02](#v91-follow-up-review-of-2027-01-02)
held 12 findings across the backend (R-85 to R-91) and PWA (S-63 to S-67), all fixed the same day (backend V92).

**Prior rollout review.** [V89 review for the first tablet rollout](#v89-review-for-the-first-tablet-rollout)
covers S-55 to S-62 and R-73 to R-84, including the 20-record offline workload.

**Previous review.** [December 30 review of offline data integrity and delivery](#december-30-review-of-offline-data-integrity-and-delivery)
includes the shared priority list for S-42 to S-52 and R-66 to R-70.

**Earlier reviews.** [December 27 review before production](#december-27-review-before-production) (R-65; PWA S-36 to S-40), following [December 26 review (V81, V82 and follow-up)](#december-26-review-v81-v82-and-follow-up) (R-61 to R-64; PWA S-32 to S-34), following [December 25 review](#december-25-review) (R-48 to R-60; PWA S-24 to S-31), [December 24 review](#december-24-review), [December 22 review](#december-22-review), [December 6 review of the working branches](#december-6-review-of-the-working-branches) (R-29 to R-32), and [December 2 verification and repair priorities](#december-2-verification-and-repair-priorities). Earlier checkpoints retain their original dates.

A read-only review of this backend and its companion PWA
(`H:\Project\offline-first-project\offline-first-pwa`) for **security, data loss, bugs and
performance**, plus the production container images. The PWA's half is in that repository's
`docs/issue.md`; the two files cross-reference each other by id (`B-nn` here, `P-nn` there).

**How it was done, and what that means for trusting it.** By reading the code. Nothing was run:
no test suite, no live instance, no dependency scan, no measurement. Every entry names the lines
it was read from, so each can be checked in a minute. An entry that could not be confirmed from
code alone says so.

**Fixed since:** B-01, B-02, B-03 and B-04 §1 (V25, 2026-11-17), B-05 (2026-11-17), and B-04 §2–§4, B-09, B-10, B-11 and B-12 (V26/V27, 2026-11-18), and the `completedAt` half of B-17 (V28, 2026-11-18) — each entry says how. The rest carry a proposed fix that is not applied. When one is,
the reference documents change in the same commit (CLAUDE.md, "The rule that keeps this useful")
and the entry is marked `Fixed` with the commit, not deleted.

## Summary

| Id | Severity | Kind | Title | Status |
|---|---|---|---|---|
| [B-01](#b-01) | High | Data loss | A round completed after its deadline is refused and **not kept** | **Fixed (V25)** |
| [B-02](#b-02) | High | Data loss | Readings taken before the deadline but delivered after it are never accepted | **Fixed (V25)** — kept, not applied; `extend` makes them stand |
| [B-03](#b-03) | Medium | Data loss | A replayed, already-voided submission is answered `DUPLICATE` | **Fixed (V25)** |
| [B-04](#b-04) | Medium | Security | `submitOne` has no access check: any operator can write void rows and evidence files onto any sheet | **Fixed** — §1 in V25, §2–§4 in V26 (2026-11-18) |
| [B-05](#b-05) | Medium | Data loss | Attachment files are deleted before the transaction commits | **Fixed (2026-11-17)** |
| [B-06](#b-06) | Medium | Security | Login lockout is a denial of service, and discloses real usernames; nothing is rate limited | **Partly mitigated** — nginx limits sign-in per address since `mfdcs-pwa:1.0.2`; renaming `admin` and a second administrator are on the [administrator checklist](deployment.md#administrator-checklist--reminders-not-code-work) (#2); **code fixed (2026-12-07)** — locked per (username, address) with a per-username ceiling, unknown names counted, bounded maps ([December 7](#december-7-implementation)) |
| [B-07](#b-07) | Medium | Deployment | Shipped defaults (JWT key, DB password, `admin123`, CORS `*`, LDAP trust-all) only warn | **Won't fix in code** — a deployer's step, `deployment.md` «The settings that must not stay as they ship» |
| [B-08](#b-08) | Medium | Deployment | The panel is plain HTTP on 8081; no forwarded-header handling, no `Secure` cookie | **Administrator check** for the network half ([administrator checklist](deployment.md#administrator-checklist--reminders-not-code-work) #3); **code fixed (2026-12-07)** — `ClientAddressResolver` with trusted proxies, the session cookie stated, `Secure` by setting ([December 7](#december-7-implementation)) |
| [B-09](#b-09) | Medium | Bug | NFC fault reports are one transaction per batch — one bad item fails all, forever | **Fixed (2026-11-18)** |
| [B-10](#b-10) | Low | Security | An attachment id can be taken by a colleague before its bytes arrive | **Fixed (2026-11-18)** — with the PWA's P-06 |
| [B-11](#b-11) | Low | Security | `returnTo` is an open redirect on four handlers; raw exception text reaches the page | **Fixed (2026-11-18)** |
| [B-12](#b-12) | Low | Security | Device enrolment: status disclosed by id at login; the pending cap can be filled | **Fixed (V27, 2026-11-18)** — the address-level rate limit is nginx's |
| [B-13](#b-13) | Low | Bug | `expireOverdueSheets` wraps its whole loop in one transaction | **Fixed (2026-11-22)** |
| [B-14](#b-14) | Low | Performance | Every `@Scheduled` job shares one thread; the sweep and the purges run inline on it | **Fixed (2026-11-22)** — option 2: the thread stays single, the long work has its own |
| [B-15](#b-15) | Low | Performance | An attachment download buffers the whole file and cannot serve a range | **Fixed (2026-11-22)** — streamed, `Range` answered; not yet checked on a tablet or a browser |
| [B-16](#b-16) | Low | Bug | JSON ceiling is 64 MB here and 32 MB at nginx | **Fixed (2026-11-22)** — both 64 MB, documented as a pair |
| [B-17](#b-17) | Info | Integrity | `completedAt` and `entrySource` are the device's word; NFC lookup is plant-wide | **`completedAt` hardened (V28, 2026-11-18)** — the rest accepted, restated |
| [B-18](#b-18) | Low | Bug | A minimal hand-written `.xlsx` fails the batch import but passes the direct one | **Fixed (2026-11-22)** — `countDataRows` opens read-only |
| [D-01](#d-01--the-image-boots-with-development-defaults-medium) | Medium | Deployment | The image boots with development defaults | **Won't fix in code** — follows B-07 |
| [D-02](#d-02--the-database-link-is-clear-text-when-the-two-hosts-differ-medium) | Medium | Deployment | Database link is clear text across hosts | Open |
| [D-03](#d-03--bases-are-pinned-by-tag-not-by-digest-low) | Low | Deployment | Base pinned by tag, not digest | **Fixed in 1.0.2** (backend; PostgreSQL image unchanged) |
| [D-04](#d-04--apt-get-upgrade-makes-a-build-unrepeatable-low-accepted) | Low | Deployment | `apt-get upgrade` makes a build unrepeatable | Accepted |
| [D-05](#d-05--curl-is-in-the-image-only-for-the-health-check-low) | Low | Deployment | `curl` in the image for the health check alone | **Fixed in 1.0.2** |
| [D-06](#d-06--the-database-container-keeps-its-default-capabilities-low) | Low | Deployment | Database container keeps its capabilities | **Fixed (2026-12-22)** |
| [D-07](#d-07--no-process-limit-low) | Low | Deployment | No process limit | **Fixed (2026-12-22)** |
| [D-08](#d-08--backups-are-complete-and-unencrypted-on-one-machine-low) | Low | Deployment | Backups unencrypted, on one machine | Open |
| [D-09](#d-09--packages-the-application-never-uses-medium-for-a-scan) | Medium (scan) | Deployment | Packages and files the application never uses | **Fixed in 1.0.2** |
| [D-10](#d-10--setuid-and-setgid-files-low) | Low | Deployment | setuid / setgid files (CIS 4.8) | **Fixed in 1.0.2** |

**Status on 2026-11-17.** `logsheet-backend:1.0.2` and `mfdcs-pwa:1.0.2` are built and verified
([Docker verification](../deploy/README.md#what-was-verified-and-on-what), "Again on 2026-11-16/17"; the PWA's `docker/DEPLOY.md`). They close
D-03, D-05, D-09, D-10 here and D-01, D-02, D-03, D-06, D-08 in the PWA's file, and mitigate B-06.
**No application code changed**: the jar inside 1.0.2 is the one 1.0.1 was built from, so every
B-entry above that is a code defect is still open in 1.0.2. The per-CVE answer to the security
unit's scans is the separately supplied `cve-report-1.0.2.md` (Persian).

Suggested order: **B-01, B-02, B-03** (with P-01, P-02, P-03 — they are one change across both
repositories), then **B-04, B-05, B-09**, then the deployment group **B-06, B-07, B-08**.

---

## B-01

**A round completed after its deadline is refused and not kept.**

*Where.* [LogSheetService.java:252](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetService.java) –269
(`submitOne`) and :1079 (`resolveFailedCompletion`'s fall-through).

*What.* Both return outcome `EXPIRED` and store nothing. Every other refusal on this path —
somebody else completed it, it was reassigned, it was cancelled — goes through `voidSubmission`
and keeps the payload in `log_sheet_void_submissions`.

*Why it matters.* [log-sheets.md §6](log-sheets.md) says the opposite, twice: the table lists
"Finished after `due_at` → Refused → **void submission**", and the next section is headed "The
payload is never dropped … or the work genuinely finished late". The document is what a
supervisor is told; the code does something else. Combined with P-02 (the device does not even
send such a round, and purges it after seven days) the work exists nowhere.

*Fix.*
1. In both places call `voidSubmission(sheet, dto, currentUserId, completedAt, now,
   "This log sheet completion deadline has passed.", "EXPIRED")` instead of building the result
   by hand. The outcome the device sees is unchanged (`EXPIRED`); what changes is that a row
   exists for the supervisor to review, and `extend` + un-void remains the way to make it stand.
2. Keep the `EXPIRE` action row exactly as it is; `voidSubmission` adds its `SUPERSEDE` row.
3. This makes B-04 more important, not less: a void must only be recorded for somebody with a
   claim on the sheet. Land the two together.
4. Add an additive field `kept: true` to `LogSheetSubmitResult` whenever a void row was written,
   so the device can tell "refused and kept" from "refused" (P-02 depends on it).

*Verify.* An integration test beside the existing void cases: submit with
`completedAt > dueAt` as the assignee → outcome `EXPIRED`, one void row, payload and
`sheet_form_data` intact, attachment cleanup protecting the ids it names.

*Fixed in V25 (2026-11-17).* Both places go through `voidSubmission(..., "EXPIRED")`; every
result that wrote a void row carries `kept: true` (`LogSheetSubmitResult.kept`, additive — and
`ApiResponseSupport.localize` carries it across, which the first attempt did not). Landed with
B-04 §1. `extend` re-opens the round and the tablet re-queues the completion with a new key, which
is then accepted on its own `completed_at`. Tests: `LateWorkKeptIntegrationTest` (late completion
kept; already-expired sheet; on-time completion still accepted; extension lets it through).

*Docs.* `log-sheets.md` §6 becomes true rather than needing an edit; add the `kept` field to
§7 and to the PWA's `docs/sync.md`.

## B-02

**Readings taken before the deadline but delivered after it are never accepted.**

*Where.* `refuseProgressIfNotOpenForThisActor`,
[LogSheetService.java:757](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetService.java);
`markProgressIfStillOwned` (`s.dueAt >= :now`) in `LogSheetRepository`.

*What.* A progress push is judged on the **server** clock, deliberately — a live report cannot
belong to an earlier moment. The consequence was not followed through: an operator who walked
thirty of forty assets offline and reconnects ten minutes after the deadline has no route left.
Progress is refused (`EXPIRED`), a completion is impossible because the round is not complete,
and the device deletes the draft 24 hours after `dueAt` (P-01). The code comment at :759 says
"Neither a void submission nor a data loss: the round can still be completed afterwards" — true
only for a round that was already finished.

*Fix.* Keep refusing to *apply* late progress, and start *keeping* it:

1. In the `EXPIRED` branch of `saveProgressOne`, when the caller is the sheet's assignee, write
   one void-style row: `log_sheet_void_submissions` with `reason = "Arrived after the deadline
   (unfinished round)."`, the entries payload and `sheet_form_data`. **One row per (sheet,
   user)** — update it in place on a re-send rather than inserting, because progress is re-sent
   by design and has no `clientActionId`.
2. Answer `EXPIRED` with `kept: true` and `savedAt`. The device stops pushing and may purge.
3. The review page already renders a void's payload; label this reason distinctly so a
   supervisor can decide to `extend`.
4. No migration is needed for (1)–(3). If "one row per (sheet, user)" should be a database
   guarantee rather than a service rule, that is a partial unique index and is `V24`.

*Verify.* Push progress with `dueAt < now` → `EXPIRED`, `kept`, one row; push again with one
more asset → still one row, payload replaced; a non-assignee → no row (B-04).

*Fixed in V25 (2026-11-17)* — `keepLateProgress`. Two departures from the proposal, both on
purpose: the row is marked by a column (`late_progress`) rather than by its reason text, and the
one-row rule **is** a database guarantee (partial unique index `ux_lsvs_late_progress_per_user`);
and a re-send is **merged by asset** rather than replacing the payload, because the device sends
only what changed since its last push and a replacement would drop the earlier assets. An asset
the round does not have is refused `ERROR`. Verified live on 2026-11-17: two rounds answered
offline, reconnected after the deadline, one kept row each; after `extend` the same readings
arrived as ordinary progress and were applied; after a reassignment the second operator
completed the round and the first operator's readings stayed in their row. Tests:
`LateWorkKeptIntegrationTest`.

*Docs.* `log-sheets.md` §6 and the progress section; PWA `docs/sync.md`.

## B-03

**A replayed, already-voided submission is answered `DUPLICATE`.**

*Where.* [LogSheetService.java:214](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetService.java)
(`actionLogger.isReplay`), :1120 (`voidSubmission` records the `clientActionId` on its
`SUPERSEDE` row), `LogSheetActionLogger.isReplay`.

*What.* `isReplay` asks only whether the id exists. A void records it. So: the first attempt is
voided, its response is lost on a weak link, the retry carries the same id and is told
`DUPLICATE` — which the device treats as delivered (PWA `sync/index.ts:226`): `synced`,
`serverStatus = SUBMITTED`, markers cleared, purged a day later. The operator is never told the
round was refused. The data is not lost — the void row exists — but nobody who did the work
knows to ask.

*Fix.* Make the replay answer what the original answered.

```java
// LogSheetActionLogger
public Optional<LogSheetActionType> replayedAs(String clientActionId) { … findFirstByClientActionId … }

// submitOne
Optional<LogSheetActionType> replay = actionLogger.replayedAs(dto.getClientActionId());
if (replay.isPresent()) {
    return replay.get() == LogSheetActionType.SUPERSEDE
        ? new LogSheetSubmitResult(dto.getLocalId(), serverId, storedReason, "SUPERSEDED")
        : new LogSheetSubmitResult(dto.getLocalId(), serverId, null, "DUPLICATE");
}
```

`storedReason` is the void row's own `reason` (look it up by sheet and submitter), so a cancelled
round still reads as cancelled. Also scope the lookup to the caller: an id presented by a
different user than the one who recorded it is not a replay.

*Verify.* Submit as a non-assignee twice with one `clientActionId` → `SUPERSEDED` both times,
one void row.

*Fixed in V25 (2026-11-17)* — `LogSheetActionLogger.replayedAs`, scoped to the caller. One
departure: a replay of a `SUPERSEDE` is not answered from a stored reason but **judged again**
from the sheet's current state, with `voidSubmission` recognising the key and writing nothing
twice — so the answer is always true *now*, and a completion reached that way does not record the
key a second time (`client_action_id` is unique). Tests: `LateWorkKeptIntegrationTest` (replays of
a kept late round, of a superseded round, and of a delivered one).

## B-04

**`submitOne` has no access check: any operator can write void rows and evidence files onto any
sheet in the plant.**

*Where.* [LogSheetService.java:213](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetService.java) –250
(no `canView`), :1102 (`voidSubmission` stores the payload "exactly as it arrived");
[AttachmentService.java:187](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentService.java) –214
(the V15 evidence exception skips `enforceCount`).

*What.* Holding `POST:/api/log-sheets/batch` — every operator does — is enough to name any
`serverId`. For a sheet the caller does not hold, in any unit:

- the answer distinguishes "not found", "already completed", "no longer assigned", "expired":
  an oracle for which sheet ids exist and what state they are in;
- a void row is written with an arbitrary, unvalidated payload, bounded only by the 64 MB JSON
  ceiling and 500 items a batch, with no limit on how many. It appears on that sheet's review
  page, in front of another unit's supervisor;
- the void then *authorises uploads*: `voidNaming` accepts any file whose id the caller's own
  void names, and `evidenceFor != null` skips the per-field ceiling. The caller chooses how many
  ids the void names. Up to 25 MB each, onto the attachment volume.

An authenticated insider can therefore fill the database and the disk, and put content in front
of supervisors of units they do not belong to. Nothing here reads another unit's data.

*Fix.*
1. **A claim on the sheet, or nothing.** Before any `voidSubmission`, require
   `logSheetAccessService.canView(sheet)` **or** that the caller was at some point this sheet's
   assignee (one indexed query on `log_sheet_action_log`: `CLAIM` / `ASSIGN` / `REASSIGN` /
   `TAKEOVER` naming them). Otherwise answer exactly as for a missing sheet
   (`"Log sheet not found on server."`, `ERROR`) and write nothing. The second half matters: an
   operator moved to another unit while offline is the case voids exist for.
2. **Bound the rows.** At most a handful of void rows per (sheet, user) — re-sending identical
   content updates `synced_at` on the existing row instead of inserting. A SHA-256 of the
   canonical payload in a new column (`V24`) makes "identical" cheap and exact.
3. **Bound the payload.** Refuse a single item whose entries exceed the sheet's own asset count
   (the `foreignAssetMessage` check already knows the list) before storing it.
4. **Bound the evidence.** Apply the ordinary per-field limits *within* a void:
   `enforceCount` over rows with the same `void_submission_id`, same field, same kind.

*Verify.* An operator of unit A submitting for a sheet of unit B they never held → `ERROR`, no
void row, no action row; the existing cases in `AttachmentApiIntegrationTest` § void evidence
still pass; an eleventh photo for a three-photo field of a void → 409.

*§1 fixed in V25 (2026-11-17)* — `hasClaimOn` in `voidSubmission`, with
`LogSheetActionLogRepository.everHeldBy`. Tests: `LateWorkKeptIntegrationTest` (a stranger leaves
nothing; an operator who held the sheet and was moved to another unit is still kept);
`AttachmentApiIntegrationTest` passes unchanged.

*§2–§4 fixed in V26 (2026-11-18).* §2: `payload_hash` (SHA-256 of the canonical content,
`VoidPayloadFingerprint`) — the same content again moves `synced_at` on the existing row; past
`MAX_KEPT_SUBMISSIONS_PER_PERSON` (5) different ones per person per sheet the next is answered with
its outcome and **`kept: false`**, stored nowhere. `false` is said rather than left out because
`SUPERSEDED`/`CANCELLED` imply kept, and the PWA would otherwise count its only copy as delivered
(and, with the purge switch on, could delete it — P-05). §3: `foreignAssetMessage` is checked in
`voidSubmission` itself, so a payload naming a stranger asset is refused on every path. §4:
`AttachmentService.enforceEvidenceCount` — the ordinary per-field ceiling within one void's
evidence, as a 400 (the void's list never changes; the device parks rather than retries). Tests:
`LateWorkKeptIntegrationTest` (`theSameRefusedContentUnderANewKeyIsKeptOnce`,
`differentContentIsKeptAsItsOwnRow`, `pastAHandfulOfDifferentRefusalsTheNextIsAnsweredButNotKept`,
`theCapIsPerPersonSoAColleaguesWorkIsStillKept`, `aRefusedRoundNamingEquipmentItDoesNotHaveIsNotKept`),
`AttachmentApiIntegrationTest.aVoidCannotDeliverMoreEvidenceThanTheFieldAllows`. The issue's
"eleventh photo → 409" became a 400 for the reason above.

*Docs.* `security.md` §6 ("Seeing a log sheet and changing it"), `log-sheets.md` §6.

## B-05

**Attachment files are deleted before the transaction commits.**

*Where.* [AttachmentService.java:597](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentService.java) –598
(`delete`), :437–438 (`enforceCount` reclaiming a leftover), and `deleteFromWebFill`, which calls
`delete` and then does more work in the same transaction.

*What.* `attachmentRepository.delete(row)` is transactional; `storageService.delete(key)` is
not. If the transaction rolls back afterwards — a failed commit, a later exception — the row
comes back and the file does not, and every reader gets "Attachment file is missing from
storage".

Two reachable orders:
- `upload` → `enforceCount` reclaims a leftover (file gone) → MIME detection refuses the new
  file (`IllegalArgumentException`) → rollback. The reclaim runs *before* the upload is known to
  be acceptable. A "leftover" is by the method's own javadoc sometimes a sibling whose reference
  has not been pushed yet, i.e. a real photograph.
- `deleteFromWebFill` → `delete` (file gone) → `adoptIntoFieldReference` throws → rollback.

*Fix.*
1. Delete files **after commit**:
   ```java
   TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
       @Override public void afterCommit() { storageService.delete(key); }
   });
   ```
   wrapped in one helper (`deleteFileAfterCommit(key)`) used by all three call sites. A crash
   between commit and delete leaves an orphan file, which `AttachmentSweepService` already
   collects — the safe direction.
2. In `upload`, move `detectMimeType` / `matchesKind` **above** `enforceCount`, so nothing is
   reclaimed for a file that is about to be refused.
3. Symmetrically, a file written by `store` in a transaction that then rolls back is already an
   orphan the sweep handles; nothing to change there.

*Verify.* A test that uploads an unsupported type onto a full field and asserts the leftover's
file still exists.

*Fixed (2026-11-17), no migration.* `AttachmentService.deleteFileAfterCommit` is used by
`delete` (and so by `deleteFromWebFill`) and by `enforceCount`'s reclaim; outside a transaction
it deletes at once, as before. `upload` checks the type before `enforceCount`. Tests
(`AttachmentApiIntegrationTest`): `aRefusedUploadOntoAFullFieldReclaimsNothing`,
`aDeleteThatRollsBackKeepsTheFile`, and `deleteRemovesBothTheRowAndTheFile` now commits its test
transaction to see the file go — a test that runs inside a never-committed transaction will
never see a deferred delete, which is the point of the fix, not a defect in it.

## B-06

**Login lockout is a denial of service, and discloses real usernames; nothing is rate limited.**

*Where.* `security/LoginAttemptService.java` (keyed by username, in memory),
[AppAuthenticationProvider.java:106](../src/main/java/com/hnp/backendofflinefirst/security/AppAuthenticationProvider.java),
`roadmap.md` §2 (rate limiting, not built).

*What.*
- Five wrong passwords lock a username for fifteen minutes, for the tablet API and the panel
  alike. Five requests every fifteen minutes keep any account locked indefinitely. The bootstrap
  administrator is called `admin`; if that is the only administrator, nobody can reach the
  unlock page, and the way out is a restart.
- Only usernames that exist are ever counted, and a locked one is told so. So six requests
  distinguish a real username from an invented one — the oracle the dummy-hash equaliser was
  written to close, reopened by the lock message.
- Nothing bounds how often any of this may be asked.

*Fix.* Three layers, cheapest first.
1. **nginx** (PWA repository, D-01 in its `docs/issue.md`): `limit_req` on `/api/auth/login`,
   `/api/auth/challenge` and the two enrolment endpoints. This is the only layer that bounds
   volume.
2. **Count unknown usernames too**, in a bounded map (an LRU of a few thousand entries, so the
   map cannot be grown without limit), and answer them `Locked` on the same schedule. The two
   cases then behave identically from outside.
3. **Lock the pair, not the name**: key on (username, client address) so one address cannot lock
   an account for everybody else, with a much higher per-username ceiling (say 50 in the window)
   as the backstop against a distributed guess and against tripping Active Directory's own
   lockout — which is what this class exists to prevent. Needs B-08's forwarded-address
   handling to be correct first.
4. Operationally: rename the bootstrap account, and keep two active administrators.

*Docs.* `security.md` §9 (login throttle, login timing), `roadmap.md` §2.

## B-07

**Shipped defaults only warn.**

> **Decision, 2026-11-17: not changed in code.** The owner chose to keep the warning and make
> these a deployer's step rather than refuse to start. The checklist is in
> [deployment.md](deployment.md) «The settings that must not stay as they ship». The *Fix* below is
> kept as the design if this is ever reopened.

*Where.* [application.properties](../src/main/resources/application.properties) :5 (database
password), :80 (`app.cors.allowed-origins=*`), :88 (JWT secret), :126
(`app.auth.ldap.trust-self-signed=true`); `config/AdminBootstrapRunner.java:40` (`admin123`);
`config/ProductionReadinessRunner.java` ("Why it warns rather than refuses").

*What.* An installation that sets none of these boots, works, and logs warnings. The JWT default
is the least dangerous of them since authorities stopped living in the token (security.md §8).
The LDAP one is the most: `trust-self-signed=true` also switches the hostname check off, so
anything on the path between this server and the domain controller can present any certificate
and read every Active Directory password typed into the login form.

`deploy/app/app.env.example` already does the right thing for Docker — it sets the JWT secret
and the database password to *empty*, and an empty JWT secret refuses to boot. That protection
is one deleted line away from the default.

*Fix.*
1. Add a `prod` profile and set `SPRING_PROFILES_ACTIVE=prod` in `deploy/Dockerfile` (`ENV`) and
   in the systemd / WinSW units. Under it `ProductionReadinessRunner` **refuses to start** on:
   the shipped JWT secret, the shipped database password, CORS `*`, LDAP enabled with
   `trust-self-signed=true`, and an `admin` account whose hash still matches `admin123`.
   Development is unaffected because it does not set the profile.
2. Flip the default of `app.auth.ldap.trust-self-signed` to `false`. A site with a self-signed
   controller sets the pinned truststore the properties file already documents.
3. Have `AdminBootstrapRunner` take the first password from `APP_BOOTSTRAP_ADMIN_PASSWORD` when
   present, and force a change at first login when it is not.

*Docs.* `deployment.md` (secrets), `deploy/README.md`, `security.md` §9.

## B-08

**The panel is plain HTTP on 8081; no forwarded-header handling, no `Secure` cookie.**

*Where.* `application.properties` :74–75, :83–85 (no `server.forward-headers-strategy`, no
`server.servlet.session.cookie.*`); `controller/AuthApiController.java:117` (`clientIp` reads
`X-Forwarded-For` by hand); the PWA's nginx template (proxies `/api/` only); `roadmap.md` §17.

*What.* The tablets reach `/api/**` through nginx and TLS. The panel is not proxied, so an
administrator either works on the server itself or reaches `http://host:8081` across the LAN —
and then the login form posts a password (an Active Directory password, for AD accounts) and
carries the session cookie in clear text. Separately, `clientIp` trusts the first
`X-Forwarded-For` entry from *whoever connects*; that is correct only because the shipped nginx
overwrites the header and the compose file binds 8081 to loopback. Publish 8081 on a LAN address
(`APP_BIND_IP`) and any client chooses the address recorded on its session and its enrolment
request.

*Fix.*
1. Proxy the panel through nginx on its own server name (the shape `roadmap.md` §17 leaves
   open), and firewall 8081 to the nginx host.
2. `server.forward-headers-strategy=native` and
   `server.tomcat.remoteip.internal-proxies=<the nginx address>`; then replace `clientIp` with
   `request.getRemoteAddr()`. Tomcat's valve only honours the header from the listed proxy.
3. `server.servlet.session.cookie.secure=true`, `…same-site=lax`, and
   `…http-only=true` stated rather than assumed — under the `prod` profile of B-07 so local
   development over HTTP keeps working.
4. Read `roadmap.md` §18n (the `/error` dispatch re-entering the web chain) before doing this:
   it is the same area.

## B-09

**NFC fault reports are one transaction per batch.**

*Where.* [NfcFaultReportService.java:58](../src/main/java/com/hnp/backendofflinefirst/service/NfcFaultReportService.java) –59.

*What.* `submitBatch` is `@Transactional` around the loop — the shape finding 18e removed from
`LogSheetService.submitBatch`. Any item that throws (a `\u0000` in a reason, which PostgreSQL
refuses; two devices racing one `clientActionId` onto the unique index) rolls the batch back and
answers 500. The PWA retries a 5xx on every pass, with the same batch, for the life of the
tablet. A fault report is what unlocks manual entry for a broken tag, so the cost is an operator
who cannot record an asset.

*Fix.* Copy the log-sheet pattern exactly: remove `@Transactional` from `submitBatch`, run each
item through a `TransactionTemplate` (`PROPAGATION_REQUIRED`), catch `RuntimeException` per item
and answer `ERROR` for that item alone. Reject control characters in `normalizeReason`.

*Fixed (2026-11-18), no migration.* Exactly that, with one change: control characters other than
line breaks and tabs are **dropped**, not refused — a reason is free text an operator typed, and
refusing it would keep the report (and the manual entry it unlocks) off the server for a character
nobody can see. The per-item `ERROR` reads «این گزارش خرابی NFC روی سرور ثبت نشد؛ بقیه‌ی گزارش‌ها
ثبت شدند.». Tests: `NfcFaultReportServiceTest.oneReportThatThrowsDoesNotTakeTheRestOfTheBatchWithIt`,
`aNulInTheReasonIsDroppedNotStoredOrRefused`.

## B-10

**An attachment id can be taken by a colleague before its bytes arrive.**

*Where.* [AttachmentService.java:163](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentService.java) –182.
*Read from code; not reproduced.*

*What.* The id is minted on the device and written into `form_data` before the file is
uploaded, and the progress push runs earlier in a sync pass than the attachment queue. Anyone in
the unit can read that `form_data` (`GET /api/log-sheets/{id}/entries`). They can then upload
their own file **with that id** to a sheet of their own. When the owner's upload arrives the
idempotent branch finds a row created by somebody else on another sheet and answers 403 — which
the device treats as retryable, so it retries every pass and the photograph never lands. The
panel lists a sheet's own rows, so the other file is not shown in its place; the evidence is
simply absent.

*Fix.* On the idempotent path, compare the stored row's `(log_sheet_id, asset_id, field_key)`
with the request's. A mismatch from a caller who may write the *requested* sheet is answered
`409` with a distinct, stable message (`ATTACHMENT_ID_TAKEN`), and the device re-mints the id
and rewrites its reference (P-06). The squatting row is then harmless.

*Fixed (2026-11-18), no migration.* `AttachmentService.answerRetry`: a stored row whose
`(log_sheet_id, asset_id, field_key)` differs from the request's is answered
`AttachmentIdTakenException` → `409` with `{"message": …, "code": "ATTACHMENT_ID_TAKEN"}` —
`ApiErrorResponse` gained an optional `code`, omitted for every other error. Only a caller who may
add a file where they asked gets it (checked by `authoriseNewFile`, the same rule as a new upload,
including a void's evidence); anybody else gets that upload's own 403. A mismatch is answered even
to the row's own uploader: returning the row would tell the device its file sits where its
reference points when it does not. Tests (`AttachmentApiIntegrationTest`, «Issue B-10»): another
sheet, another field, the round's own question, a stranger, and a void's evidence. The device half
is the PWA's P-06.

## B-11

**`returnTo` is an open redirect on four handlers; raw exception text reaches the page.**

*Where.* `web/AssetStatusRequestWebController.java:124`, `:147`;
`web/NfcFaultReportWebController.java:121`, `:130`. `AlarmWebController.safeReturn` (:149) is the
correct version of the same thing.

*What.* The parameter is concatenated onto `redirect:`. All four are CSRF-protected POSTs, so a
cross-site attacker cannot drive them — hence Low — but the rule exists in one controller and
not in the two beside it. The same handlers put `e.getMessage()` of any `RuntimeException` into
a flash message, which for a constraint violation is driver text.

*Fix.* Move `safeReturn` to `ui/WebRedirectSupport` and use it in all five places; pass
exception messages through `ErrorTranslator.toFa`, which already falls back to a generic
sentence.

*Fixed (2026-11-18).* `WebRedirectSupport.safeReturn` / `redirectTo` (one leading `/`, no `\`, no
`://`), used by `AssetStatusRequestWebController`, `NfcFaultReportWebController` and
`AlarmWebController`; the four flash messages go through `ErrorTranslator.toFa`. Test:
`WebRedirectSupportTest` (`aReturnToThatCouldLeaveTheApplicationFallsBack` — absolute and
protocol-relative URLs, backslash tricks, `javascript:`, a relative path, blank and null).

## B-12

**Device enrolment: status disclosed by id at login; the pending cap can be filled.**

*Where.* [DeviceEnrollmentService.java:291](../src/main/java/com/hnp/backendofflinefirst/service/DeviceEnrollmentService.java) –298
(`authorizeLogin`), :81–82 (`MAX_LIVE_PENDING`).

*What.* `issueChallenge` answers about a device only to a caller presenting both its id and its
key fingerprint, "so ids cannot be walked". `authorizeLogin` answers `DEVICE_UNKNOWN`,
`DEVICE_REVOKED` or `DEVICE_NOT_APPROVED` on the id alone. And fifty live pending requests in
total is a ceiling ten addresses can hold full — five each, each needing only a fresh P-256
public key — which stops every real tablet enrolling for thirty minutes at a time.

Only relevant while enrolment is on.

*Fix.* Send the fingerprint with the login and collapse every pre-signature refusal into one
answer when it does not match; rate-limit the enrolment endpoint at nginx; give the approver a
"reject all pending" action so a flood is one click to clear.

*Fixed (V27, 2026-11-18).* The first half without a wire change: `authorizeLogin` now spends the
nonce **before** it reads the device. A nonce is only ever issued by `issueChallenge` to a caller
presenting the key's fingerprint, so a live one is already that proof; without it every id is the
same `CHALLENGE_INVALID`. A real tablet is unaffected (it learns its state from the challenge, and a
change since is still reported because its nonce is live), and no PWA build had to change. The
nginx limit is the shipped compose configuration's (D-01 in the PWA's file). «رد همه» on `/devices`
is `POST /devices/pending/reject`, permission `POST:/devices/pending/reject` (V27, derived from
`POST:/devices/{id}/revoke`), each request rejected through `revoke` exactly as one click would.
Tests: `DeviceEnrollmentIntegrationTest.aLoginSaysNothingAboutADeviceWithoutALiveNonce`,
`aDeviceRevokedAfterItsNonceWasIssuedIsToldSo`; `DeviceAdminPanelIntegrationTest`
(`rejectingAllPendingTurnsDownEveryWaitingRequestAndNothingElse`, the button's own permission).
Port 8081 being reachable on the network is B-08's, and deliberately left for later.

## B-13

**`expireOverdueSheets` wraps its whole loop in one transaction.**

*Where.* `service/LogSheetScheduler.java:114`–115.

*What.* `tryExpireOverdue` is itself `@Transactional` and joins the outer one, so one sheet that
throws rolls back every expiry of that tick, and of every later tick while it keeps throwing.

*Fix.* Remove `@Transactional` from the scheduler method and wrap each call in try/catch with a
WARN naming the sheet.

*Fixed (2026-11-22, no migration).* As proposed: `expireOverdueSheets` has no transaction of its
own, so each `tryExpireOverdue` commits or rolls back alone, and a sheet that throws is logged at
WARN with its id and `dueAt`, stays open and is retried on the next tick. `jobs.md` «Log sheet
expiry» says so. Tests: `LogSheetSchedulerExpiryTest` (`aSheetThatThrowsDoesNotStopTheOthers`,
and `theTickHasNoTransactionOfItsOwn` — the catch alone would not be the fix, because a joined
inner transaction marks the outer one rollback-only even when its exception is caught).

## B-14

**Every `@Scheduled` job shares one thread.**

*Where.* No `spring.task.scheduling.pool.size`; `AttachmentSweepService.scheduledSweep` (:167)
and `ApiKeyUsageRetentionService.scheduledPurge` run their work inline. (`AuditRetentionService`
was listed here too; re-read on 2026-11-19, it is **not** affected — its `scheduledPurge` only
starts the work on its own `purgeExecutor`.)

*What.* The alarm jobs are written to "only nudge" for exactly this reason. The 02:00 sweep is
not: it walks the entire attachment root, and while it does, no log sheet is generated and none
expires. Harmless at today's volume; it grows with every photograph ever taken.

*Fix — two options were proposed; option 2 is the one to take* (decided on re-reading,
2026-11-19).

1. ~~`spring.task.scheduling.pool.size=3`~~ — **not recommended.** Each method still never
   overlaps *itself*, but generation, expiry, the import watchdog and the nightly jobs could then
   overlap *each other*, and [jobs.md](jobs.md) states the opposite as a guarantee («no scheduled
   job can ever overlap another») — it is the stated reason the generation tick has no lock
   inside one instance. Taking this option means re-checking every pair of jobs against that
   assumption and rewriting it, for no gain over option 2.
2. **Hand only the long work to its own executor; keep the scheduler thread single.** The short
   ticks stay where they are and the guarantee in `jobs.md` stays true. It is cheaper than it
   sounds, because most of it exists:
   - **Audit purge** — already done (above). Nothing to change.
   - **Attachment sweep** — `sweepExecutor` already exists and the panel's manual run uses it;
     only `scheduledSweep` bypasses it and calls `runSweep()` inline. Route the scheduled run
     through the same `synchronized` start path. This also closes a race found while reading it:
     `scheduledSweep` is neither `synchronized` nor goes through `startSweep`, so a manual start at
     the same moment as the 02:00 run can see `isRunning() == false` twice and run **two sweeps
     at once** over the same root. Add a `@PreDestroy` `shutdownNow()` as `AuditRetentionService`
     has.
   - **Integration usage purge** — the only one that needs a new executor: one daemon thread, a
     running flag so a run is skipped rather than queued while one is in progress, `@PreDestroy`.
     `purge(now)` stays synchronous (the integration test calls it directly); only
     `scheduledPurge` submits it.

   *Costs and risks of option 2:*
   - **Exceptions disappear.** `ExecutorService.submit()` keeps a thrown exception inside the
     `Future` and logs nothing, where the scheduler thread used to log it. The submitted body must
     catch and `log.error` itself (`runSweep` already does; the new purge task must).
   - **Shutdown mid-run.** The threads are daemons and `shutdownNow` interrupts them. Both jobs
     tolerate it: the sweep deletes file by file, the purge commits batch by batch, and the next
     run continues.
   - **New concurrency, limited and already known.** The sweep and the purge would run beside the
     generation and expiry ticks. Neither touches `log_sheets`, and a manual sweep already runs at
     any hour beside them — the grace period exists for that case — so nothing new is exposed.
   - **Tests.** `AuditRetentionScheduleTest` and `ApiKeyUsageRetentionIntegrationTest` are
     unaffected (the first already runs against an executor, the second calls `purge` directly).
     The scheduled sweep path needs a test that waits for completion, and one for the race above.
   - **Docs.** `jobs.md`: the sentence that a long sweep holds the scheduler thread, and the
     «Pool» row of the integration usage purge (:341).

   About 2–3 hours with tests and docs — the same as option 1, without changing the guarantee.

*Fixed (2026-11-22, option 2, no migration).* The scheduler thread stays single and `jobs.md`'s
guarantee stands. `AttachmentSweepService.scheduledSweep` now goes through the same `synchronized`
start as the panel (`tryStartSweep`), so the walk runs on `sweepExecutor` and the
manual-versus-02:00 race is closed — check and claim are one locked step; a tick that finds a sweep
running logs and skips. `@PreDestroy shutdownNow()` added. `ApiKeyUsageRetentionService` gained a
one-thread daemon executor and an `AtomicBoolean`: a tick submits `purge(now)` and returns, a tick
during a run is skipped, the task logs its own failure at ERROR and always clears the flag;
`purge(now)` is unchanged and synchronous. Tests: `ScheduledLongJobsOffSchedulerThreadTest` (each
scheduled call returns while its work is held open on a latch, on the job's own named thread; a
manual start during the scheduled sweep is refused; a manual and a scheduled start released
together run one sweep; an overlapping purge tick is skipped; a failed purge does not block the
next) and `AttachmentSweepIntegrationTest.theScheduledSweepRunsInTheBackgroundAndCompletes`.
`AuditRetentionScheduleTest` and `ApiKeyUsageRetentionIntegrationTest` pass unchanged.

## B-15

**An attachment download buffers the whole file and cannot serve a range.**

*Where.* `controller/AttachmentController.java:67`; `AttachmentStorageService.read` (:87); the
panel's `GET /log-sheets/{id}/attachments/{attachmentId}`.

*What.* `Files.readAllBytes` into a `byte[]` response: 20 MB of heap per video per viewer, and a
browser cannot seek in a video it cannot request a range of.

*Fix.* Return a `FileSystemResource` (after `resolveWithinRoot`) as the body. Spring then
streams it and answers `Range` requests itself.

*Fixed (2026-11-22, no migration).* As proposed: `AttachmentStorageService.resource(key)` resolves
within the root and returns a `FileSystemResource`; `DownloadedAttachment` carries it instead of a
`byte[]`; `AttachmentController.download` and the panel's route return `ResponseEntity<Resource>`
with the same type, disposition and cache headers. A request without `Range` gets `200`, the whole
file and `Accept-Ranges: bytes`; with one, `206` and `Content-Range`. One thing the entry did not
name: `LoggingAspect` serialises a service's result at DEBUG, and a `Resource` inside a record would
have been read whole by Jackson — its private mapper now writes a `Resource` by class and file name
(AGENTS.md #234). Tests: `AttachmentApiIntegrationTest.answersARangeRequestWithPartialContent`,
`thePanelRouteServesTheFileAndARange`, `LoggingAspectTest.aFileResourceNestedInsideABusinessObjectIsNamedNotRead`.
**Not verified live**: neither a video seeking in a real browser on the panel nor the tablet's
download path (which fetches the whole file without `Range`, so it should see no change) was run
against a running server.

## B-16

**The JSON ceiling is 64 MB here and 32 MB at nginx.**

*Where.* `application.properties` :243 (`app.http.max-json-body-bytes=67108864`); the PWA's
`PWA_MAX_BODY_SIZE=32m`.

*What.* The comment at :231 explains that the limit is deliberately loose because a 413 would
wedge a long-offline tablet into retrying the same body forever. nginx answers that 413 first,
at half the size.

*Fix.* The real fix is client-side chunking (P-04). Until then make the two numbers agree
(`PWA_MAX_BODY_SIZE=64m`) and say in both files that they are a pair.

*Fixed (2026-11-22, configuration only).* The PWA's `PWA_MAX_BODY_SIZE` defaults to `64m`
(Dockerfile, compose, `.env.example`; its D-05), and both sides now say they are a pair —
`application.properties` above `app.http.max-json-body-bytes`, and the PWA's nginx template,
`.env.example` and `docker/DEPLOY.md`. The chunking the entry called the real fix exists since the
PWA's P-04 (8 MB a request). An installation whose own `.env` sets `32m` keeps it until changed.

## B-17

**Restated, not new: what the server takes on the device's word.**

- `completedAt` decides the deadline and is the device's clock (`integration-api.md` §12,
  PWA `roadmap.md` §7). Nothing checks that it is not in the future or implausibly old. *Cheap
  improvement:* refuse a `completedAt` more than a few minutes ahead of the server, and flag —
  not refuse — one more than N days before `synced_at`.
  **Done (V28, 2026-11-18), with one change from the proposal:** a time more than
  `app.sync.device-clock-future-tolerance-ms` (5 min) ahead is not *refused* but **replaced by the
  receipt time**, the claim kept in `completed_at_reported` — refusing it would answer a tablet
  holding the only copy of a round with an error it can never fix by resending. A round finished on
  time on a fast clock is now accepted. A round arriving 72 h or more after its completion says so on
  its page (display only, from `completed_at` and `synced_at`). And the device half: the PWA now
  stamps `completedAt` — and decides every deadline — on the server's clock as it measured it, and
  sends the correction as `clientClockOffsetMs` (stored as evidence). What is left: a clock set back
  after the last sync is still the device's word (bounded by the app's floor to the last server time
  it saw).
- `entrySource` (`PWA_NFC` / `PWA_QR` / `PWA_MANUAL`) is reported by the client. A hand-written
  request with a valid token can claim a scan that never happened. This is inherent to a web
  client (`roadmap.md` §15).
- `GET /api/asset-entries/nfc/{nfcTagId}` is plant-wide and returns the chip serial
  (`security.md` F3). If it is ever scoped, answer 404, not 403.

## B-18

**A minimal hand-written `.xlsx` fails the batch import but passes the direct one.**

*Where.* `util/ExcelUtils.countDataRows(Path)` (opens the stored upload with
`new XSSFWorkbook(File)`), then `ExcelImportService.importLocations` → `POIXMLException: Premature
end of file` (`ExcelImportService.java:77`, called from `ImportJobRunner.runAsync`).

*What.* Found while verifying 1.0.2, and **identical on 1.0.1** — not an image change. A workbook
with only the parts the format requires (no `styles.xml`, no `docProps`) imports correctly through
`POST /locations/import`, and the same bytes submitted to `/batch-import` end `FAILED` with zero
rows. A workbook as Excel writes it — the application's own template, filled in — passes both
paths (40 rows, Persian, verified). So an ordinary user is not affected; a file produced by a
script or another tool may be.

*Suspected cause — not confirmed.* `new XSSFWorkbook(File)` opens the package **read-write**, and
closing it lets POI write the package back to the stored file. For a minimal package that
rewrite plausibly leaves an empty part, which the second open then refuses. The direct path reads
a stream and never writes.

*Fix.* Open read-only in `countDataRows(Path)`:
`try (OPCPackage pkg = OPCPackage.open(path.toFile(), PackageAccess.READ); Workbook wb = new XSSFWorkbook(pkg))`.
Verify with an integration test that submits a minimal package to the batch path and asserts the
stored file's bytes are unchanged after counting.

*Fixed (2026-11-22, no migration).* The suspected cause is **confirmed**: a test that counts the
rows of a stored five-part package and then reads it as `ImportJobRunner` does failed with the same
`POIXMLException: Premature end of file`, and the stored bytes had changed. `countDataRows(Path)`
now opens the package `PackageAccess.READ`, exactly as proposed. Tests:
`ExcelUtilsMinimalPackageTest` (count, then re-read, then the bytes are unchanged) and
`BatchImportMinimalPackageIntegrationTest` (`ImportJobService.submit` with the minimal package, the
stored file unchanged, and the same file imports its two locations through `importEntity` — the
runner's own call); the latter was checked to fail against the old code. AGENTS.md #233.

---

# Container images

Three images are built from this repository's `deploy/`. Verdict first: **all three are built
with more care than most** — pinned bases, security upgrades at build, non-root numeric users,
an allow-list `.dockerignore`, no secret in any layer, and compose files that add a read-only
root, `cap_drop: ALL` and `no-new-privileges`. The entries below are what is left.

## What is already right

| | App (`deploy/Dockerfile`) | PostgreSQL (`deploy/postgres/image`) |
|---|---|---|
| Base | `eclipse-temurin:25.0.5_8-jre-resolute` — exact build, JRE not JDK | `postgres:18.7-trixie`, `pgdg` packages held so the upgrade cannot move the server |
| User | `10001:10001`, no shell, no home | `999:999`; `gosu` removed, so nothing can go back to root |
| Context | `.dockerignore` is `**` plus one jar — logs and photographs cannot enter a layer | one script |
| Secrets | none; everything arrives as environment at run time | none; the snake-oil key is deleted |
| Runtime | `read_only`, tmpfs `/tmp`, `cap_drop: ALL`, `no-new-privileges`, bound to `127.0.0.1` | `no-new-privileges`, bound to `127.0.0.1`, SCRAM, data checksums |
| Health | readiness, which includes the database | `pg_isready` |
| Failure mode | `ExitOnOutOfMemoryError` | refuses to initialise an empty cluster beside existing data |

## D-01 — the image boots with development defaults (Medium)

The jar carries `application.properties`, defaults included. Nothing in the image says "this is
production", so B-07 applies to it in full. **Fix:** `ENV SPRING_PROFILES_ACTIVE=prod` in the
final stage, with the fail-fast checks of B-07 behind that profile. **Not done, with B-07
(2026-11-17):** the values in `app.env` are the deployer's to change — `deployment.md` «The
settings that must not stay as they ship».

## D-02 — the database link is clear text when the two hosts differ (Medium)

`app.env.example` points at `jdbc:postgresql://10.0.0.11:5432/…` with no `sslmode`, and the
database image runs with `ssl = off` ([Docker deployment](../deploy/README.md)). On two hosts, every
reading, every name and the SCRAM exchange cross the plant LAN unencrypted, and the stock
`pg_hba.conf` accepts any address that can reach the port.

**Fix:** either `ssl = on` with a certificate from the plant CA and
`?sslmode=verify-full&sslrootcert=…` on the JDBC URL, or — at minimum — a host firewall rule
admitting 5432 from the application host only, plus a `pg_hba.conf` line naming that address
instead of `all`.

## D-03 — bases are pinned by tag, not by digest (Low)

`25.0.5_8-jre-resolute`, `18.7-trixie` are exact, but a tag can be re-pushed. **Fix:** append
`@sha256:…` to each `ARG`, recorded at the moment the image is pulled on the build machine. On a
site that loads images from a tarball this is mostly a statement of record; it costs one line.

**Fixed in 1.0.2 for the backend** (`eclipse-temurin:25.0.5_8-jre-resolute@sha256:480ef64e…`,
recorded 2026-11-16). A build machine that received the base by `docker load` has no registry
digest and must pass the tag alone — `deploy/README.md` says how. The PostgreSQL image was left as
it is, by decision.

## D-04 — `apt-get upgrade` makes a build unrepeatable (Low, accepted)

Deliberate and explained in the file. The consequence to record: two builds of one commit can
differ. **Fix:** tag with the build date as well as the version, keep the image tarball that was
deployed, and scan it (`trivy image --severity HIGH,CRITICAL`) on the build machine before it
leaves — the plant cannot reach an advisory database (security.md §6, "Dependencies").

## D-05 — `curl` is in the image only for the health check (Low)

A general-purpose download tool in a container whose root filesystem is otherwise read-only.
**Fix (optional):** replace the probe with a ten-line Java class in the jar
(`java -cp … HealthProbe`) and drop the package. Low value; listed so it is a decision.

**Fixed in 1.0.2**, more cheaply than proposed: `deploy/healthcheck.sh` makes the readiness
request through bash's `/dev/tcp` — no JVM start every 30 s, no package. The scan showed the real
cost of `curl` was not the tool but its 23 dependencies (GnuTLS, SASL, LDAP, Kerberos …), 13 of
the 34 findings in Rev-003. Verified: exit 0 healthy, 1 on the wrong port, 1 with the database
unreachable, 0 again two seconds after it returned.

## D-06 — the database container keeps its default capabilities (Low)

The app's compose file drops every capability; the database's does not. With `USER 999` and
`gosu` removed, PostgreSQL should need none. **Fix:** add `cap_drop: [ALL]` to
`deploy/postgres/docker-compose.yml` — **test it on a fresh volume and on an existing one
first**, since first initialisation is where a missing capability would show.

**Fixed 2026-12-22, and the test was worth running:** with `cap_drop: [ALL]` alone the official
image does not start, because its entrypoint is root until it has taken ownership of the data
directory. Five are given back (`CHOWN`, `DAC_OVERRIDE`, `FOWNER`, `SETGID`, `SETUID`). Verified
with 18.7 on a fresh volume, after a restart, with a new container on an existing volume, and for
`pg_dump`.

## D-07 — no process limit (Low)

Neither compose file sets `pids_limit`. **Fix:** `pids_limit: 512` on the app (Tomcat's 200
threads plus the pools, with room), `pids_limit: 256` on the database (`max_connections=100`).

**Fixed 2026-12-22:** `deploy.resources.limits.pids`, 512 and 256, from `APP_PIDS_LIMIT` and
`DB_PIDS_LIMIT`; 128 on the PWA's nginx (`PWA_PIDS_LIMIT`).

## D-08 — backups are complete and unencrypted, on one machine (Low)

`logsheet-backup.sh` writes a `pg_dump` and a hard-linked copy of the attachments to a local
disk, mode 600. It holds everything this system knows, including personal data in lookup lists.
(2026-12-16: that job is gone from the repository; its successor,
`deploy/backup/logsheet-recovery-backup.sh`, can copy each set off the host with `S3_ENABLED=1` —
[backup.md §2](backup.md#prepare) — so the «second machine» half is now a setting. The sets are
still not encrypted by the job: the bucket's own encryption is the only protection at rest, so
D-08 stays open.)
**Fix:** copy each run to a second machine, and encrypt the dump at rest (`age` or `gpg` with a
key that is not on the server). Restore from one at least once.

## D-09 — packages the application never uses (Medium, for a scan)

The security unit's Trivy scan of 1.0.1 (Rev-003) listed 34 operating-system findings and one in
`/usr/bin/pebble`. None was HIGH or CRITICAL and none had an Ubuntu fix, so `apt-get upgrade` could
not move any of them. What could: not shipping what the process never touches. The JVM maps one
operating-system library, `libc6`, and runs no other program.

**Fixed in 1.0.2.** `curl`, `p11-kit`, `fontconfig` and their orphaned dependencies purged
(126 → 92 packages); `/usr/bin/pebble` and the base image's unused entrypoint deleted. That
removes 14 of the 35 findings (13 + `pebble`). The other 21 are in packages the base system needs
and the process never runs — `util-linux`, `dash`, `tar`, `perl-base`, `rust-coreutils`,
`login`/`passwd`, `libsystemd0`/`libudev1`; each is argued in the CVE report. The removal that can
break something is `fontconfig` (AGENTS.md #219); every Excel export was verified byte-identical.

## D-10 — setuid and setgid files (Low)

CIS Docker 4.8. The backend image had eleven (`su`, `mount`, `passwd` …), the PostgreSQL image has
eleven, the PWA image none. **Fixed in 1.0.2 for the backend**: every bit cleared, and the build
fails if one is left. The PostgreSQL image is unchanged.

## What the security unit's findings were, per image

| Report | Image | Finding | Answer |
|---|---|---|---|
| CIS 6-3, 4.1 / 4.6 | the **official** PostgreSQL image | no `USER`, no `HEALTHCHECK` | True of the official image. The backend and PWA images have both (verified with `docker inspect`). The derived `logsheet-postgres` image would close it; left as is, by decision |
| CIS 6-3, 4.4 | — | images not rebuilt with patches | Backend and PWA rebuilt with `--no-cache` as 1.0.2. The official PostgreSQL image is the newest published (built 2026-11-12; the registry still serves that build on 2026-11-17) |
| S112 secret | PostgreSQL | `ssl-cert-snakeoil.key` | Generated when the official image was built, identical in every copy worldwide, unused (`ssl = off`). Not a secret of this site |
| 6-4 secrets | the PWA **host**, not an image | `mfdcs/ssl/key.pem`, `tempssl-gen/localCA.key`, `tempssl-gen/nginx.key` | The first is nginx's TLS key and must stay (owner uid 101, mode 0400). The other two must leave the server: the CA key is what every tablet trusts (PWA issue D-07) |

---

# Not reviewed

So that nobody reads silence as a clean bill:

- the panel's controllers and Thymeleaf templates, line by line (spot checks only: no
  `th:utext`, no dynamic SQL, CSRF enabled on the web chain);
- Excel import and export, the eight reports and the dashboard formulas;
- alarm evaluation and webhook delivery beyond the address policy;
- `LdapAuthenticationService` and the trust-store socket factories;
- `/integration/v1/**` beyond its filter chain;
- dependency advisories — run `mvn org.owasp:dependency-check-maven:check` on a machine with
  internet;
- anything that needs a running instance: performance numbers, the suite, a live probe.


## Form review and implementation checkpoint — 2026-11-24

This section supersedes the read-only scope statement above for the new F-* findings.
No commit or branch is created. The companion repository tracks the same identifiers.

| Id | Severity | Finding | Status |
|---|---|---|---|
| F-01 | Critical | Local read/put race overwrites a newer answer | Fixed: local mutations and per-submission history merges are transactional |
| F-02 | Critical | Offline schema differs from the first server snapshot | Fixed: pinned versions and exact server-side recovery of legacy snapshots |
| F-03 | High | Interrupted final remains syncing and is never retried | Fixed in working tree: interrupted finals remain retryable |
| F-04 | High | PWA filing unit does not match server contract | Fixed: one searchable filing-unit picker, linked units intersect caller scope |
| F-05 | High | Attachment remint submits stale ids; parked media bypasses delivery gate | Fixed: correctable rejection, scoped replacement and server-confirmed final references |
| F-06 | High | Rejected finals cannot be corrected; reopened server drafts are ignored | Fixed: draft/reopen pull, explicit correction and durable final receipts |
| F-07 | High | Server mutations have neither row lock nor optimistic version | Fixed: row lock, expected version and visible conflict recovery |
| F-08 | High | Reopen erases deduplication history; duplicate lookup lacks owner binding | Fixed: V36 durable actor/filing/cycle receipts |
| F-09 | High | Omitting reporterUnitId bypasses fill gate on an existing draft | Fixed in working tree: effective filing unit always checked |
| F-10 | Medium | History is unbounded; catalog performs per-form queries | Fixed: V37 owner cursor, paged writes and batched catalog |
| F-11 | High | Failed form retention may delete the only copy | Implemented policy: conflicts and validation refusals stay on the device. Other failed finals follow the failed-retention window. |
| F-12 | Medium | Rejected final may commit a changed filing unit | Fixed in working tree: unit mutation follows validation |

### F-01: Local read/put race overwrites a newer answer

Source: `formSubmissions.ts`. Remediation and acceptance: Serialize read-modify-write in Dexie transactions; test overlapping save and acknowledgement.

### F-02: Offline schema differs from the first server snapshot

Source: `FormSubmissionService / FormFieldService`. Remediation and acceptance: Version form definitions on the server; carry a trusted version in requests; never silently discard stale-schema answers.

### F-03: Interrupted final remains syncing and is never retried

Source: `formSubmitSync.ts`. Remediation and acceptance: Keep interrupted work eligible using the same action id; test restart recovery.

### F-04: PWA filing unit does not match server contract

Source: `FormFillPage.tsx`. Remediation and acceptance: Choose from form units intersected with user scope before creating the draft; subject mirrors reporter.

### F-05: Attachment remint submits stale ids; parked media bypasses delivery gate

Source: `formSubmitSync.ts / attachments.ts`. Remediation and acceptance: Reload answers after uploads and block final delivery while referenced local media is unconfirmed.

### F-06: Rejected finals cannot be corrected; reopened server drafts are ignored

Source: `FormFillPage.tsx / formHistorySync.ts`. Remediation and acceptance: Implement explicit correction and reopened lifecycle without overwriting local unsent work.

### F-07: Server mutations have neither row lock nor optimistic version

Source: `FormSubmission entity / repository`. Remediation and acceptance: Serialize state transitions and answer changes; test competing database transactions.

### F-08: Reopen erases deduplication history; duplicate lookup lacks owner binding

Source: `FormSubmissionService`. Remediation and acceptance: Persist action receipts across reopen and bind them to author/submission/cycle.

### F-09: Omitting reporterUnitId bypasses fill gate on an existing draft

Source: `FormSubmissionService.submitFinalInternal`. Remediation and acceptance: Always authorize the effective filing unit, including inactive definitions and removed links.

### F-10: History is unbounded; catalog performs per-form queries

Source: `FormApiController / formHistorySync.ts`. Remediation and acceptance: Cursor pagination, incremental sync, batch catalog queries and IndexedDB writes.

### F-11: Failed form retention may delete the only copy

Open drafts, conflicts, pending or syncing finals, and validation refusals awaiting correction stay on the device. Delivered finals follow the synced retention window. Other failed finals stay while the configured unsynced purge is off. When enabled, they age out after the configured failed window. A device that never received a policy uses the legacy seven-day failed window. In those last two cases cleanup can remove the only copy of a refused final.

### F-12: Rejected final may commit a changed filing unit

Source: `FormSubmissionService.submitFinalInternal`. Remediation and acceptance: Validate detached inputs before mutating managed state; test rollback/unchanged state.

### Implementation checkpoint (no commit)

First bounded delivery: F-01 local storage mutation transaction coverage, F-03 interrupted
final retry, F-05 reload after attachment remint and refusal gate, F-09 mandatory effective
filing-unit authorization, F-12 validate before mutating the unit. No schema migration,
external UI asset, CDN, dependency, commit or branch was introduced.

Remaining work, in order: F-02 trusted schema versioning (requires a new migration and a
coordinated wire contract), finish F-01 history merge concurrency, F-04 filing-unit picker,
finish F-05 correction UX/reference reconciliation, F-06 lifecycle, F-07 database concurrency,
F-08 durable idempotency, F-11 retention safety, F-10 bounded history/catalog performance.
Do not mark the whole review resolved or deploy assuming complete data-loss protection.

Validation: PWA focused tests: 29 passing across formSync, formMediaOrder, formHistorySync,
cleanupFormSubmissions. Five new regressions cover overlapping save/ack, a stationary clock,
interrupted retry with ownership, reminted attachment ids, and permanent upload refusal.
Backend: `FormSubmissionServiceTest` passed (2 tests, no failures/errors/skips).
PWA: `tsc --noEmit` passed. No PostgreSQL integration run, browser/device run or load test
was performed in this checkpoint. Backend `git diff --check` passed.

### Second implementation checkpoint (2026-11-24, no commit)

F-01 completed: each history row is read, checked and written in one Dexie transaction,
serializing against local mutations. Regression tests exercise both orderings of a history
merge and a local metadata patch. This does not provide a multi-tab network lock or fix
out-of-order server snapshots (separate lifecycle/version work).

F-04 completed: the PWA has a single searchable filing-unit picker. Choices come from
cached operational units intersected with definition links and caller scope; plant-wide
access skips only caller scope, never form links. Missing scope fails closed for new filing.
The primary unit is preferred only when eligible. Explicit start creates the draft before
media fields mount. Existing drafts may correct the unit; saving mirrors subject to reporter.
The subject/observation picker is removed; the wire column remains for compatibility.

Historical checkpoint. The current F-11 retention decision is recorded in the F-11 entry above.

Validation: 36 PWA tests passed across formFilingUnits, formSync, formHistorySync,
cleanupFormSubmissions and formMediaOrder. No live browser/device or database test in this
checkpoint. No dependency/CDN/network asset, migration, commit or branch added.

### Third implementation checkpoint (2026-11-24, no commit)

F-02: V34 adds immutable form_schema_versions. Catalog publishes/reuses a version; new PWA
local drafts pin it and both push lanes carry it. The server resolves the version within its
form, freezes it and refuses a different version on an existing draft. Unknown keys are refused
without a write, and empty snapshots do not fall back to live fields. Compatibility retains
unversioned requests; legacy same-key semantic changes are still open. Deploy backend first.

F-06: history accepts server DRAFT, including a fresh device and a reopened delivered form.
Dirty drafts and unsynced finals remain protected; known older server timestamps and other
operators' DTOs are ignored. Reopen clears the old local action id and does not auto-push answers.
A definite VALIDATION_ERROR has an explicit correction button that preserves answers/schema,
clears the failed action and waits for deliberate save. Ambiguous failures and other owners
cannot use it. F-08 (old requests replaying after server reopen) still requires durable receipts;
do not treat this checkpoint as full concurrency/idempotency protection.

Validation: 44 PWA tests and TypeScript passed. PostgreSQL Testcontainers applied all 34
migrations; FormSubmissionIntegrationTest passed 11 tests and FormSubmissionServiceTest passed
2 tests. Final rerun with the panel render suite is recorded below. No live browser/device/load
test. No CDN, dependency, commit or branch added. Next: legacy F-02 recovery, remaining F-05,
F-07/F-08 together, then F-10 performance.

Final verification: rerun passed 22 backend tests (11 submission integration, 9 panel render, 2 service), with zero failures/errors/skips. Backend and PWA diff checks passed. No live deployment performed.


### Reference filters and date windows — completed implementation (2026-11-25)

- R-01: numeric lookup titles and codes remain distinct. Panel/PWA options use isolated
  parentheses; PWA plain text uses an explicit code label.
- R-02: the form editor saves an optional parent filter. The panel and PWA filter child options
  by selected sibling parent codes, clear stale child choices on parent changes, and preserve
  answers on initial display. Independent mode remains available. The API supplies parentCode;
  the offline cache upgrades/resumes without pretending a partial backfill is complete.
- R-03: fixed min/max dates and relative before/after minutes apply together, inclusively, on
  draft/final writes. The chosen policy is device recording time: one timestamp is captured for
  validation/persistence and reused through sync retries. Late delivery alone cannot reject it.
  Missing legacy timestamps use server time. Client time is not security/audit attestation.
- R-04: filing-unit scope remains enforced in the service for every write. Crafted JSON tests
  reject a foreign filing unit on creation and finalization, including create-on-submit, and
  verify that refusal does not move an existing row. subjectUnitId cannot bypass this check.

No dependency, CDN, database migration, commit or branch was added. The parent option filter
does not change the established unknown/retired-code policy and is not an authorization boundary.
Deploy the backend before the PWA; existing drafts retain their frozen definition. This follow-up
does not close the unrelated remaining F-series concurrency/legacy/history items above.

Verification: final PWA suite passed 1,615 tests (14 existing skips); 43 panel JavaScript tests
passed. TypeScript and lint of the changed runtime files passed (the one cleanup warning was
fixed and the affected file rechecked with --max-warnings 0). Full Maven package and APK build
results are recorded in the final verification entry below. No physical tablet/browser end-to-end
session or production load test was performed; automated panel rendering and event tests ran.

### Final verification of reference/date follow-up (2026-11-25)

- Backend: `.\mvnw.cmd clean package` completed with BUILD SUCCESS. All 3,015 tests passed;
  zero failures, errors or skips. The clean run includes PostgreSQL/Flyway integration,
  forged filing-unit JSON, delayed recording time, editor POST/render, parent device payload,
  shared plant-timezone and CSP checks. Two failures found in the earlier full run were fixed:
  the old contiguous label/code render expectation and a duplicated timezone literal.
- PWA: final `npm test` passed 1,615 tests; 14 pre-existing skips. Changed runtime files
  passed ESLint with --max-warnings 0. Parent changes now clear both the chosen child and the
  previous suggestions immediately; cancelled requests cannot restore the old options.
- Panel JavaScript: 43 tests passed.
- Final `npm run build:apk` completed successfully, including TypeScript, mobile Vite build,
  service-worker generation, Capacitor sync and Gradle assembleDebug. APK size is about 4.4 MiB.
  Non-fatal Vite chunk-size and Gradle flatDir warnings remain; no build step was skipped.
- Artifacts: backend `target/backend-offline-first-0.0.1-SNAPSHOT.jar`;
  PWA `android/app/build/outputs/apk/debug/app-debug.apk`.
  APK SHA-256: `7BDE573F56BBA2FE681784F703F83AEF3D970613EBF5096C4E348294B8727E98`.

No commit, branch or deployment was made. Physical-device interaction and production load
testing were not performed. The existing F-series items outside this follow-up remain open.

## F-02 and F-05 recovery (2026-11-25)

Legacy drafts send their frozen field definitions for an exact server-side match. Unverifiable
drafts keep their original answers for manual review. A permanently refused attachment makes
the filing correctable. Saving a replacement queues scoped removal and delivers the revised
references. The updated PWA requests server verification of referenced uploads before final
acceptance. No database migration or external UI asset is required.

Practical verification included a fresh Edge profile with real IndexedDB, a page reload and an
HTTP test fixture. The browser retained the old five-point answer and refused file, then sent
only the replacement after correction. Separate backend integration tests use PostgreSQL and
file storage to check the real schema-match, upload and final-submit decisions.

### Form entry and last saver follow-up (2026-11-25)

A populated Jalali date/time can be cleared. Missing required answers on final submission
show inline feedback and a summary next to the action buttons. Partial draft saves remain
available. The PWA and panel show the last answer saver separately from review actions.
V35 backfills historical records where a save can be attributed. An Edge browser exercise
cleared a date, saved an incomplete draft, reloaded it, checked the saver, then verified
field-level and footer feedback before correcting the answer and submitting locally.

A PostgreSQL migration exercise populated legacy submit, draft-edit and reopen/review history
before applying V35. It verified actor selection, username fallback, same-timestamp submit
precedence and an unknown result without evidence. The last-save user is protected by the
user-deletion activity guard and a restrictive foreign key.

### Final verification of form recovery and entry (2026-11-25)

- `mvn clean package` passed all 3,019 tests, including Flyway/PostgreSQL, last saver and user
  deletion integrity, scoped media removal, schema recovery and strict final delivery.
- The packaged JAR was started against a separate temporary PostgreSQL 16 database. Real JWT
  HTTP requests recovered a published five-point schema after changing the live form to ten,
  rejected an unknown original schema, and kept a filing in draft while its photo was missing.
  A multipart upload allowed final submission. Downloading the accepted photo returned the same
  bytes. The detail API returned the original scale, recorded answer and last saver.
- The PWA suite passed 1,619 tests; 14 pre-existing skips. ESLint passed on changed TypeScript
  files. The Edge exercises used real IndexedDB and a reload; the UI case covered clear, draft,
  required-field feedback, correction and local finalization.
- `npm run build:apk` completed the mobile bundle, service worker, Capacitor sync and Gradle
  debug build. APK SHA-256: `2A36C3D4D50545764CD653E68C2BA238F92B260803E98EA7F89257661AB99DCE`.
  Hardware installation was outside this verification. Deploy backend V35 before the updated PWA.

## F-07, F-08 and F-10 (2026-11-26)

Panel and PWA edits use an expected server version. Independent database transactions
exercise concurrent edits, first delivery and repeated final submission. The winning answers
and draft evidence survive a conflict. Final receipts survive reopen and bind the retry to
its actor and filing. Older erased action keys cannot be backfilled. An unversioned mobile
final after reopen requires review with an updated client.

V37 publishes owner-scoped history in commit order. PWA merges pages and saves each
checkpoint in the same transaction. Fresh installations recover active drafts and history
inside the delivery retention window. Tests cover interruption, storage rollback, session
switch, a stale open editor and an update moving across a page boundary. Catalog tests
measure SQL statement counts before and after adding forms to a warmed catalog.
Deployment order and wire details are in [forms.md](forms.md).

A disposable PostgreSQL 16 instance ran the migrations through V35, received 109,500
sample filings across 15 definitions, then ran V36 and V37. The fixture ended with
438,000 action rows. The checks covered known and unknown legacy submit actors, the
initial per-reporter position and rollback of a position advance. EXPLAIN ANALYZE on a
50-row incremental history query plus one lookahead used `ux_form_history_position`.
Execution took 0.087 ms in this fixture, excluding HTTP and serialization.

A headless Edge run executed the PWA history sync against a loopback HTTP fixture and
real IndexedDB. The fixture failed the second page. After an offline edit and a full page
reload, the browser requested positions 0, 1, 1 and 2, retained the edited answer and
committed the last delta. Hardware installation was outside this test.

A second Edge run exercised conflict handling through the PWA's actual draft and final queues.
It acknowledged version 10, rejected the stale edit, reloaded IndexedDB, confirmed that the
queue was paused, then explicitly saved the compared draft against server version 20. After
the final acknowledgement was lost, the retry reused the same action and accepted the
duplicate receipt. No device or production database was used.

Final verification: `mvn clean package` built the executable JAR and passed 3,026 tests
with zero skips. This includes the real authenticated HTTP requests to the incremental
and legacy history routes and the form attachment owner/idempotent removal regression.
The PWA suite passed 1,625 tests with 14 existing skips. Changed TypeScript files passed
ESLint and both repositories passed `git diff --check`. `npm run build:apk` produced
`android/app/build/outputs/apk/debug/app-debug.apk`, SHA-256
`57AD09C48636EE61A67EB865D82BB06150C967CACC7EBAC7ADFBC332CA60127E`.

## Current form release checklist

F-01 through F-12 have an implementation or a recorded retention decision. The older checkpoint lists above describe earlier builds. PostgreSQL migration, concurrency, HTTP, Edge/IndexedDB recovery and package checks are recorded above. Site acceptance remains open.

- [ ] Upgrade a staging copy of the site database to V36/V37, then update the pilot tablet. Verify an existing final, a server draft and offline work created before the upgrade.
- [ ] On the physical tablet, file a safety violation offline. Check filing-unit scope, dependent unit lookup, date bounds and photo. Restart the app, interrupt delivery and resume. Verify one final and the original photo on the server. Repeat with a panel edit and reopen to check conflict recovery.
- [ ] Verify the site's actual retention settings and check delivered, conflicted and refused records against F-11. Record the backend/APK versions and pilot results before wider rollout.

---

# Production-readiness review — 2026-12-01

A read-only review of this backend and the PWA (`offline-first-pwa`) for **data loss, online and
offline sync, bugs, security and performance**. Entries are `R-nn` so that they do not collide
with `B-`, `D-`, `F-` and `P-` above or in the PWA's `docs/issue.md`. Paths starting with
`src/services`, `src/pages`, `src/hooks` or `vite.config.ts` are in the PWA repository; the rest are
in this one.

**How it was done.** The code was read; nothing was run, measured or changed. Data loss and sync on
the PWA, and performance on both sides, were traced end to end. Server-side integrity and security
were reviewed at their key points only: JWT, the filter chains, attachment upload and download, MIME
detection, the webhook SSRF guard, shipped defaults, token storage, the APK manifest, the orphan
sweep and the batch submit path. **Per-endpoint IDOR across `controller/` and `web/` was not
reviewed** and is listed in the plan below. Performance costs are estimates from the code, not
measurements.

**Verdict.** Nothing found stops the system working on day one. The offline design — idempotency
keys, one transaction per submitted item, refused work kept, a wipe only on an explicit order — is
sound. Five entries lose or never deliver data under ordinary plant conditions (a flaky link, a
shared tablet, a deploy during a shift) and should be fixed before production: R-01, R-02, R-03,
R-04 and R-05. Two performance entries get worse every month the system runs: R-16 and R-17.

## Summary

See the [verification record](#december-2-verification-and-repair-priorities) for the tested revisions, results and remaining site checks.

| Id | Severity | Kind | Title | Related | Status |
|---|---|---|---|---|---|
| [R-01](#r-01) | High | Data loss | Purging a delivered round strands its unsent attachments forever | — | Implemented on the working branches; see verification notes below |
| [R-02](#r-02) | High | Data loss | A round completed in the panel absorbs the same assignee's undelivered offline readings | AGENTS.md #200 | Implemented on the working branches; see verification notes below |
| [R-03](#r-03) | High | Data loss | A deploy reloads every tablet mid-form; the session lock does not protect form routes | PWA roadmap §8 | Implemented (see delivery notes below) |
| [R-04](#r-04) | High | Data loss | A form final answered 5xx or 401 is marked `DENIED` and may be purged | F-11 | Implemented on the working branches; see verification notes below |
| [R-05](#r-05) | High–Medium | Sync | A transient database failure turns a completed round into a permanent `ERROR` | — | Implemented (see delivery notes below) |
| [R-06](#r-06) | Medium | Data loss | The fill page writes the whole `entries` array from stale data | — | Implemented on the working branches; see verification notes below |
| [R-07](#r-07) | Medium | Data loss | A submit result is applied from the snapshot taken when the pass began | — | Implemented on the working branches; see verification notes below |
| [R-08](#r-08) | Medium | Sync | An archived completion finished after its deadline is never sent | P-02 | Implemented (see delivery notes below) |
| [R-09](#r-09) | Medium | Data loss | The undelivered count shown before a wipe omits most of what the wipe destroys | — | Implemented (see delivery notes below) |
| [R-10](#r-10) | Low | Sync | A large submit chunk can time out on every pass, silently | — | Implemented on working branches (round two) |
| [R-11](#r-11) | Low–Medium | Data loss | The attachment ceiling hard-deletes an "unreferenced" file | B-05 | Implemented on working branches (round two) |
| [R-12](#r-12) | Medium | Security | The readiness check compares the database password with the wrong default | B-07 | **Fixed (V50, 2026-12-07)** — both shipped database passwords recognised, a published administrator password found and its change forced, refusal opt-in with a dated waiver ([December 7](#december-7-implementation)) |
| [R-13](#r-13) | Medium | Security | The offline-session ceiling ships switched off | P-09 | **Administrator check** — switch it on ([administrator checklist](deployment.md#administrator-checklist--reminders-not-code-work) #8); the shipped default is unchanged. **Partly addressed (V55, 2026-12-07):** a second, optional rule ends the session at the token's expiry plus a grace, offline too, which closes the shared-tablet attribution half |
| [R-14](#r-14) | Low | Security | Webhook DNS check and connection resolve separately | — | **Administrator check** — set the allowed hosts ([administrator checklist](deployment.md#administrator-checklist--reminders-not-code-work) #9); **`require-allowed-hosts` switch added (2026-12-07)**; connecting to the checked address declined ([December 7](#december-7-implementation)) |
| [R-15](#r-15) | Low | Architecture | Scheduled jobs have no cross-instance lock | roadmap §19 | **Administrator check** — one instance per database ([administrator checklist](deployment.md#administrator-checklist--reminders-not-code-work) #10); a lease is needed only before HA |
| [R-16](#r-16) | High | Performance | The inbox is pulled several times over, and every pull re-downloads every asset directory | roadmap §3 | Implemented (see delivery notes below) |
| [R-17](#r-17) | High | Performance | The previous-readings query in every bundle reads each asset's whole history | — | Implemented on working branches (round two) |
| [R-18](#r-18) | Medium–High | Performance | Rate-of-change lookups re-read asset history on every write | roadmap §57 | Implemented on working branches (round two) |
| [R-19](#r-19) | Medium | Performance | Log-sheet detail page resolves labels one query per row | — | **Fixed (2026-12-07)** ([December 7](#december-7-implementation)) |
| [R-20](#r-20) | Medium | Performance | The form-submission list sorts the whole table for a plant-wide viewer | roadmap §54 | **Fixed (V51, 2026-12-07)**; keyset paging not done ([December 7](#december-7-implementation)) |
| [R-21](#r-21) | Low | Performance | Idle sync tick, NFC enrichment and Excel export | P-08 | **Fixed (2026-12-07)** ([December 7](#december-7-implementation)) |
| [R-22](#r-22) | High | Data loss | Distinct round completions from the same actor receive a delivery receipt | R-02, B-03 | Implemented on the working branches; see verification notes below |
| [R-23](#r-23) | High | Integrity | Cancelling a reopened form deletes earlier final evidence | F-07, F-08 | Implemented on the working branches; see verification notes below |
| [R-24](#r-24) | High | Data loss | Retention deletes a newly reopened filing from a stale snapshot | R-01, R-04 | Implemented on the working branches; see verification notes below |
| [R-25](#r-25) | High impact on collision | Integrity | Replacing a form-line attachment ID leaves the answer pointing at the old ID | F-05, P-06 | **Fixed (2026-12-07)** on the tablet ([December 7](#december-7-implementation)) |
| [R-26](#r-26) | High | Alarm correctness | A late form reading is judged against a later sample | R-18 | Implemented on the working branches; see verification notes below |
| [R-27](#r-27) | High | Historical integrity | Approval rebuilds samples from the current asset catalogue | R-18 | Implemented on the working branches; see verification notes below |
| [R-28](#r-28) | Medium | Privacy | An in-flight inbox pull can repopulate another session's cache | R-16 | Implemented (see delivery notes below) |
| [R-29](#r-29) | High (as reported) | Sync | A pre-V44 delivery replayed after the upgrade is answered `SUPERSEDED` | R-22 | Reviewed — kept as designed; behaviour pinned by a test |
| [R-30](#r-30) | Medium | Performance | The offline equipment directory revision rotates on every scheduler run | R-16 | **Fixed (V49, 2026-12-06)** |
| [R-31](#r-31) | Medium (as reported) | Sync | A full attachment reserve refuses a replacement until the reclaim grace ends | R-11 | Reviewed — kept as designed; nothing is lost |
| [R-32](#r-32) | Low | Performance / Bug | The live lookup search grant reads fields one form at a time; server asset search is not Persian-aware | — | **Fixed**: grant 2026-12-06, asset search 2026-12-24 (V80) |

## Data loss and sync

### R-01

**Purging a delivered round strands its unsent attachments forever.**

*Where.*
- `src/services/sync/cleanupLogSheets.ts:66-68` and `:127-134`.
- `src/utils/attachmentOwnership.ts:47` (`if (!userId || !sheet) return false`).
- `src/services/sync/attachmentSync.ts:107-111` (`ownWork`).
- `src/services/sync/index.ts`, where the purge runs before the attachment pass.

*What.*
1. A round is delivered (`syncStatus = 'synced'`) while one of its photos is still queued — an upload timed out on a weak link, or its owner signed out and a colleague is using the tablet.
2. After the synced window (24 h by default, settable to 1 h), `isEligibleForLocalPurge` looks at the round only and deletes it. `deleteSyncedAttachmentsForLogSheet` removes only uploaded files, so the queued photo row stays.
3. `ownWork` reads the owning round, finds nothing, and `isAttachmentUploadableByUser` returns `false`. The photo is never uploaded.
4. It is also never counted as undelivered. A wipe or a reinstall destroys it.

The function's own comment (`cleanupLogSheets.ts:97-100`) promises the opposite: "the queue can finish delivering them long after the local sheet is gone".

*Observed on December 2.* With one queued photo, the owner's upload queue went from one file to zero after retention removed the delivered round. The blob still existed in IndexedDB.

*Fix.* In one Dexie write transaction spanning rounds and attachments, read the current round by local ID, re-evaluate retention, and check its attachments by parent ID. Keep the parent if any upload, parked file or requested deletion still needs resolution. Delete acknowledged blobs and the parent together. Only remove the round from the returned survivor list if the transaction deleted it. See [R-24](#r-24).

For already orphaned files, recover delivery only with a known capture owner, a matching authenticated user, the original server destination and server-side authorization. Keep legacy rows with ambiguous ownership for recovery. Include these files in R-09.

*Verify.* Age a delivered round with one queued photo past the configured window. Disconnect, reopen the device, sign in as another operator and then return as the owner. Only the owner can finish the upload. A byte-for-byte server copy and its acknowledgement permit retention. Repeat with a queued deletion and a pre-upgrade orphan.

### R-02

**A round completed in the panel absorbs the same assignee's undelivered offline readings.**

*Where.*
- `src/services/sync/logSheetSync.ts:168-215` (the `mark-synced` branch).
- `src/utils/logSheetWorkflow.ts:97-122` (`shouldArchiveBeforeServerOverwrite`, `shouldPreserveLocalFormData`).
- Server side: `LogSheetService.completeFromWeb` does not change the assignee.

*What.*
1. Operator X fills a round offline. The progress lane only sends while online, so these readings exist only on the tablet.
2. A supervisor completes the same round in the panel; X stays the assignee. X completing it on another device has the same effect.
3. X opens the round. The merge takes `mark-synced`, and because the local owner equals the server assignee, `preserveLocal` is true and **no archive is taken**.
4. The row becomes `submitted`/`synced`. Its readings are never sent, are no longer counted as undelivered, and are purged 24 h later.
5. `removeArchivedLogSheet(serverId, X)` also deletes any earlier archive X had of this round.

*Why.* "The local owner is the server assignee, so this completion is ours" is false when the completion came from the panel or another device. AGENTS.md #200 fixed only the case where the assignee is somebody else.

*Fix.* Change the server receipt first ([R-22](#r-22)). In the PWA, preserve a dirty draft and its media in an owner-scoped archive before accepting a final bundle. Persist one action key for its delivery. A matching assignee alone supplies no evidence that the tablet's answers arrived. Retain the archive through retries until the server confirms the exact operation or durably keeps its conflicting payload. A response with `kept: false` leaves the work pending review on the device. Apply the receipt and retire only the matching archive in one transaction.

*Verify.* Enter two readings offline. Complete the same sheet in the panel, once as the same user and once as a different user. Refresh the tablet, restart, reconnect and interrupt the first reply. The original final must stand, the distinct offline work must remain reviewable, and a retry must produce one retained conflict.

### R-03

**A deploy reloads every tablet mid-form; the session lock does not protect form routes.**

*Where.*
- `vite.config.ts:111,168-169` (`registerType: 'autoUpdate'`, `skipWaiting: true`, `clientsClaim: true`).
- `src/main.tsx:21-29`.
- `src/hooks/useOfflineSessionGuard.ts:14-17` — `isFillRoute` matches only `/logsheets/:id`. It is also used at `src/hooks/useDeviceStatusWatch.ts:58`.
- `src/pages/FormFillPage.tsx` keeps values in memory only until «ذخیره پیش‌نویس» ("save draft") is pressed. There is no autosave.

*What.*
- **A deploy during a shift.** Every tablet that reaches the server gets the new service worker. `skipWaiting` + `clientsClaim` activate it at once, and `autoUpdate` reloads the page. Anything typed and not yet saved is gone — a form, or the asset currently being edited.
- **Form routes are not fill routes.** `/forms/new/:formId` and `/forms/:localId` are not recognised, so the offline-session lock or a device revoke signs the user out to `/login` in the middle of a form.

The reload is PWA roadmap §8, still open, and §8 names only the asset form.

*Fix.* Nothing the operator typed lives only in memory:
1. **Update on consent.**

   ```ts
   // vite.config.ts
   VitePWA({ registerType: 'prompt', workbox: { skipWaiting: false, clientsClaim: true, ... } })

   // main.tsx
   const updateSW = registerSW({
     immediate: true,
     onNeedRefresh() { useAppStore.getState().setUpdateAvailable(() => updateSW(true)) }
   })
   ```

   - Show a "new version ready" bar.
   - Call `updateSW(true)` only when no dirty form is open and no sync pass is running.
   - An update may apply itself on the list page after 30 s of idleness.
2. **Autosave.**
   - In `FormFillPage` and the asset editor, write every change to Dexie with a debounce of about 1 s.
   - Flush immediately on `visibilitychange` (to `hidden`) and on `pagehide`.
   - Keep this separate from the formal save: an `autosaveFormData` field that the page offers to resume when it is opened again.
3. **`isFillRoute`** covers every data-entry route: `/forms/new/`, `/forms/:id`, the asset page and the round page. On these routes the lock waits for the save, or flushes the autosave first and then signs out.
4. A **dirty-form registry** in the store (a `Set<string>`), consulted by both the update and the lock.

*Verify.* Install build A, half-fill a form, deploy build B and bring the tablet online. The page must not reload, and the values must be back after the update is applied.

### R-04

**A form final answered 5xx or 401 is marked `DENIED` and may be purged.**

*Where.*
- `src/services/sync/formSubmitSync.ts:87-101` — anything but `status === 0` becomes `DENIED` (or `VALIDATION_ERROR` for 400/413/422).
- `src/services/sync/cleanupFormSubmissions.ts:59-64` — a `failed` final that is not `VALIDATION_ERROR` is purged on the failed window.
- Compare `src/services/sync/submitChunks.ts:40`, where rounds treat `0, 408, 429, 502, 503, 504` as transient.

*What.*
1. The server is restarting (nginx answers 502/503), a transient 500 occurs, or the token has expired (401).
2. The final is marked `DENIED`/`failed`, and the operator is told it was refused.
3. With the unsynced purge on — or on a device that never received a policy, on the legacy seven-day window — **the only copy** of the filing is deleted and its attachments are orphaned.

*Observed on December 2.* The final selector includes a failed `DENIED` row on its next pass (`isFormFinalOwnedByUser`). In the legacy-policy fixture an eight-day-old final was eligible for retry and the purge still removed it. The failure window uses the local submission time first, so a long offline interval can exhaust it before the first delivery attempt. A device with unsynced purge disabled retains the failed row.

F-11 records the retention half as a decision. This entry adds the classification half: the refusal F-11 talks about can be a server restart. Rounds are protected by `isUndeliveredRound` (P-05); forms have no equivalent.

*Fix.* One failure classification for every queue:

```ts
// src/services/sync/failureClassifier.ts — rounds, forms, attachments, fault reports
export type DeliveryFailure = 'transient' | 'auth' | 'too-large' | 'invalid' | 'denied'
export function classifyDeliveryFailure(err: unknown): DeliveryFailure {
  if (!(err instanceof ApiError)) return 'transient'
  if ([0, 408, 425, 429, 500, 502, 503, 504].includes(err.status)) return 'transient'
  if (err.status === 401) return 'auth'          // keep pending, ask for sign-in
  if (err.status === 413) return 'too-large'
  if ([400, 422].includes(err.status)) return 'invalid'
  return 'denied'                                 // 403, 404, 409 with a business code
}
```

- Treat 500 as transient, but keep an attempt count with exponential backoff (capped at, say, 15 min), and show the failure after N attempts. `clientActionId` makes the retry safe.
- Require a server receipt for this final action and its expected server filing before retention. A draft ID or an HTTP error supplies no such receipt. Leave older unacknowledged rows and their media available to their owner. Re-check the current row in the delete transaction (R-24).

*Verify.* A 503 on a form final leaves it `pending`. A 403 with a 0 h window does not purge it, because the server holds nothing.

### R-05

**A transient database failure turns a completed round into a permanent `ERROR`.**

*Where.*
- `LogSheetService.java:182-195` — any `RuntimeException` in one item becomes outcome `ERROR`.
- The PWA marks it `failed`, and the queue never retries a failed row (`src/services/auth/sessionContext.ts:301`). Only `VALIDATION_ERROR` has a correct-and-resubmit path.

*What.* A deadlock, a lock timeout, `CannotAcquireLockException`, Hikari running out of connections during a nightly job, or `ObjectOptimisticLockingFailureException` while a supervisor edits the same sheet in the panel. Any of these leaves a whole shift's round `failed` until somebody reopens it. The data is kept, but it is not delivered, so reports and alarms never see it. The AGENTS.md outcome table assumes `ERROR` is never transient.

*Fix.* Server side, compatible with older tablets:
1. **Retry the item on transient failures.** The item's transaction has rolled back, so repeating it is safe:

   ```java
   private LogSheetSubmitResult submitOneIsolated(LogSheetDto dto) {
       for (int attempt = 1; ; attempt++) {
           try {
               return perItemTransaction().execute(status -> submitOne(dto));
           } catch (TransientDataAccessException | CannotCreateTransactionException e) {
               if (attempt >= 3) return retryLater(dto, e);
               sleepQuietly(100L * attempt * attempt + ThreadLocalRandom.current().nextLong(50));
           } catch (RuntimeException e) {
               return error(dto, e); // a bug or bad data
           }
       }
   }
   ```

   `TransientDataAccessException` covers `CannotAcquireLockException`, `PessimisticLockingFailureException`, `QueryTimeoutException` and optimistic locking failures. Spring's default translator maps PostgreSQL serialisation failures (`40001`) and deadlocks (`40P01`) into this family.
2. **A new outcome, `RETRY`.** The PWA keeps the row `pending`. Also teach the PWA that an unknown outcome is transient, so a future outcome can never cost work.
   - **Compatibility:** an older tablet does not know `RETRY`. Until every tablet is updated, the server can answer the whole request 503 instead, which the current PWA already treats as transient. Choose by an `X-App-Version` header.
3. Apply the same to `saveProgressOneIsolated` and to the form final submit.

*Docs.* The outcome table in `log-sheets.md` and AGENTS.md, and the PWA's `docs/sync.md`.

*Verify.* An integration test whose first `submitOne` throws `CannotAcquireLockException` ends `OK`. Three failures in a row end `RETRY`.

### R-06

**The fill page writes the whole `entries` array from stale data.**

*Where.*
- `src/pages/LogSheetFillPage.tsx:921-934` — the save is built from React state.
- `src/pages/LogSheetFillPage.tsx:701-710` and `:732-744` — effects read the row, await, then overwrite state or the database (`nfcBackfilled`).
- `src/services/sync/progressSync.ts:274-296` — a re-read and an update that are not one transaction.
- `src/services/sync/attachmentIdTaken.ts:154-171`.

*What.*
1. On a flaky link every reachability flip refreshes the inbox (R-16).
2. The effect reads the row. Meanwhile the operator saves asset A.
3. The effect puts the old copy, without A, back on screen. With `nfcBackfilled` it also writes that copy to the database.
4. The next save (asset B) writes the whole stale list. A's reading and its edit marker are gone, and the round is completed and sent without A.

The progress acknowledgement can revert a save in the same way, and after an id re-mint the next save writes the old attachment id back.

*Fix.*
- **Now:** a save patches only its own entry, inside one Dexie transaction, on the latest row:

  ```ts
  await updateLogSheetFrom(localId, current => ({
    entries: current.entries.map(e => e.id === entryId ? { ...e, formData, locallyEditedAt: now } : e)
  }))
  ```

- The load and inbox effects never write `entries`. Discard stale results with a request counter or an `AbortController` (`if (requestId !== latestRequestId) return`).
- `progressSync` and `attachmentIdTaken` clear markers inside `updateLogSheetFrom`, and only while the marker still holds the value that was sent (compare-and-clear).
- **Target:** move entries out of the `logSheets` document into their own store, `logSheetEntries` keyed `[sheetLocalId+entryId]`, in a new `version(n+1)` with a migration. Each save is then one atomic `put` of one row: a lost update between assets becomes structurally impossible, and a save costs O(1) instead of O(assets).

*Verify.* Delay the effect artificially while `saveEntry(A)` runs; A must remain in the database.

### R-07

**A submit result is applied from the snapshot taken when the pass began.**

*Where.* `src/services/sync/index.ts:379-396`, with `src/services/storage/index.ts:139-146` and `src/utils/logSheetStatus.ts:231-243`.

*What.*
1. The app considers the server unreachable while `navigator.onLine` is true, so a pass sends the completion (up to 20 s).
2. Meanwhile the operator reverts to draft — allowed, because the app thinks it is offline — and edits an asset.
3. The `SUBMITTED` answer arrives. The write puts the pre-revert `entries` back and marks the row `synced`. The edit is lost, and the row is a draft marked synced.

*Fix.*
- Apply the result with compare-and-set, and never write `entries` from it:

  ```ts
  await db.transaction('rw', db.logSheets, async () => {
    const row = await db.logSheets.get(localId)
    if (!row || row.status !== 'submitted' || row.clientActionId !== sentActionId) return // stale answer
    await db.logSheets.update(localId, { syncStatus: 'synced', serverStatus, syncedAt: Date.now() })
  })
  ```

- Disable "revert to draft" while `syncStatus === 'syncing'`, with a "sending" message.

### R-08

**An archived completion finished after its deadline is never sent.**

*Where.*
- `src/services/storage/logSheetArchive.ts:117` filters with `isLogSheetExpiredForSync`.
- `src/services/sync/undelivered.ts:72` and `src/services/sync/backlogReport.ts:50` do not count archives.

*What.* The live queue dropped the expiry filter under P-02, and the server keeps late work since V25, but the archive path still filters. A late completion that was archived is never sent and not counted as undelivered.

*Fix.* Remove the filter and count undelivered archives in `undelivered` and `backlogReport`.

### R-09

**The undelivered count shown before a wipe omits most of what the wipe destroys.**

*Where.* `src/services/sync/backlogReport.ts:50`, `src/services/sync/undelivered.ts:71-90`.

*What.* Only live rounds are counted. The count leaves out:
- queued submissions,
- archives,
- form drafts and finals,
- NFC fault reports,
- unsent attachments, including R-01's.

The PWA's `docs/sync.md` says this number answers "what would be lost if this tablet were wiped". An administrator who sees zero orders the wipe, and the data is gone.

*Fix.*
- Report the backlog by kind (an additive wire change):

  ```json
  { "rounds": 2, "archives": 1, "formDrafts": 3, "formFinals": 0,
    "attachments": { "count": 14, "bytes": 52000000 }, "nfcFaultReports": 0 }
  ```

- The device page shows every part. A non-zero total makes the wipe order ask for the count to be typed in.
- Update `security.md` §3c here and `docs/sync.md` in the PWA together.

### R-10

**A large submit chunk can time out on every pass, silently.**

*Where.* `src/services/api/client.ts:50` (`REQUEST_TIMEOUT_MS = 20_000`) and `src/services/sync/submitChunks.ts:24-27` (chunks up to 8 MB).

*What.* On a 200 kbit/s uplink, 8 MB takes about five minutes. The timeout is transient, so the same chunk is sent on every pass, and transient errors are not shown to the operator. Nothing is lost, but nothing is delivered either.

*Fix.*
- Scale the timeout with the body: `max(20 s, bytes / 50 KB/s)`.
- Halve a chunk after a timeout, as for 413.
- After three timeouts of the same chunk, tell the operator that sending is slow.

### R-11

**The attachment ceiling hard-deletes an "unreferenced" file.**

*Where.* `AttachmentService.java:430-475` (`enforceCount`).

*What.* When a field reaches its ceiling, the oldest file that `form_data` does not reference is deleted. That is safe only while "the reference arrives before the bytes" holds, which depends on the progress push running earlier in the pass than the attachment queue. If a progress push is refused (`VALIDATION_ERROR` on the progress lane), or the pass order ever changes, a sibling photo whose reference has not arrived looks like a leftover and is deleted.

*Fix.* Quarantine instead of delete:
- Add a `reclaimed_at` column. A reclaimed row stops counting against the ceiling, but its file is kept for N days (say 7).
- A reference arriving in that time restores it automatically.
- `AttachmentSweepService` deletes it after the grace period.
- This needs a migration, e.g. `V44__attachment_reclaim_quarantine.sql`.

## Security

### R-12

**The readiness check compares the database password with the wrong default.**

*Where.* `ProductionReadinessRunner.java:148` compares with `"postgres"`, but the shipped default is `offline_first_app` (`application.properties:5`). The warning fires for the literal `postgres` but misses the shipped fallback.

*What else is still true.* B-07 is recorded as "won't fix in code". Its premise was that a deployer reads a warning, and this one cannot appear. Every other shipped default still only warns:
- `app.auth.ldap.trust-self-signed=true` (`:126`) — any LAN host can pose as the domain controller and receive users' AD passwords.
- CORS `*` (`:80`).
- The published JWT secret (`:88`). The live-`jti`-per-uid check limits what a forged token can do, but a valid signature for any user can still be made.
- `admin/admin123` (`AdminBootstrapRunner.java:40`).

*Fix.*
1. Compare against the real shipped values: `SHIPPED_DATASOURCE_PASSWORDS = Set.of("offline_first_app", "postgres")`.
2. Revisit B-07 with a `prod` profile that refuses to start on any finding, with an explicit, logged escape hatch (`APP_SECURITY_ACCEPT_INSECURE_DEFAULTS=<date>`). Development keeps the warning:

   ```properties
   # application-prod.properties
   app.security.enforce-production-config=true
   app.auth.ldap.trust-self-signed=false
   app.cors.allowed-origins=
   ```

3. Give the bootstrap admin a `must_change_password` flag, so that the panel shows only the change-password page until it is changed. This needs a migration if no such flag exists.
4. Have the install procedure in `deployment.md` generate `APP_AUTH_JWT_SECRET` with `openssl rand -base64 64`.

### R-13

**The offline-session ceiling ships switched off.**

*Where.*
- `src/services/auth/index.ts:8-20` — an expired token stays valid while the server is unreachable (deliberate).
- `V28__*.sql:99` — `device.offline_session_limit_enabled = false`.

*What.* A shared or lost tablet that never reaches the network keeps the last user's session indefinitely, with the sensitive IndexedDB contents readable. The next person can also record readings under the previous user's name, which is an attribution problem. P-09 accepts the storage half; this entry is about the default.

*Fix.*
- Ship the ceiling on, at 24–72 h, sized to the longest real outage. The lock signs out and deletes nothing, so it costs no data.
- An idle lock: after X minutes, show «ادامه به‌عنوان …» / «کاربر دیگر» ("continue as …" / "another user"), confirmed with a local PIN stored as PBKDF2 or Argon2 with a salt — never the AD password.
- At rest, rely on Android device encryption and an MDM-enforced screen lock. Encrypting IndexedDB with a non-extractable WebCrypto key held on the same device does not protect a stolen tablet.

*Done (V55, 2026-12-07) — the attribution half.* The ceiling counts from the last answer, so a tablet that synced an hour ago never locks, while the next shift records readings under the previous operator's name. `device.offline_session_end_at_token_expiry` (off by default) and `device.offline_session_token_grace_minutes` (60, 0–720) let the tablet also end the session that many minutes after the token's `expiresAt`, online or not. With `auth.jwt.expiry_minutes` set to a shift, a session ends at the shift boundary. The two rules are independent and the earlier wins; the lock deletes nothing. The behaviour is in [security.md](security.md) §8 and the PWA's `docs/sync.md`. **Still open:** both switches ship off (an administrator check, as before), and the idle lock with a local PIN is not built.

### R-14

**Webhook DNS check and connection resolve separately.**

*Where.* `service/alarm/AlarmWebhookTargetPolicy.java`, `AlarmWebhookDispatcher.java:273-275`.

*What.* The host is resolved and checked at send time and redirects are refused, but `HttpClient` resolves again, which leaves a small DNS-rebinding window. The class javadoc already records this.

*Fix.* For production, make `app.alarm.webhook.allowed-hosts` mandatory: an empty list sends nothing. If needed, connect to the checked address with a `Host` header.

### R-15

**Scheduled jobs have no cross-instance lock.**

*Where.* `LogSheetScheduler`, `AttachmentSweepService`, `AuditRetentionService`, `AlarmQueue` and `AlarmWebhookDispatcher` are plain `@Scheduled` methods.

*What.* The deployment and jobs guides already require one application per database. Scheduled generation uses a compare-and-set on the template cursor and rolls back a losing generation transaction. Webhook delivery claims rows in the database. Some other jobs coordinate only inside their own JVM. Multiple instances remain an unsupported topology. See [deployment](deployment.md) and [jobs](jobs.md).

*Fix and verify.* Keep a single active writer for the current deployment. If HA is introduced, inventory each job's transaction boundary and external side effects. Add a database lease or advisory lock where ownership is only process-local. Exercise two workers, lease expiry and worker death between claim and commit. Verify one generated occurrence, one durable claim per due item and safe resumption of maintenance work.

### Checked and correct

- **JWT.** The token carries identity only (`sub`, `uid`, `jti`). Authorities are read from the database per request. The `jti` must be a live session of the same uid. A key shorter than 32 bytes refuses to start.
- **Panel.** CSRF is on, one session per user, a strict CSP (`script-src 'self'`, `frame-ancestors 'none'`). Actuator exposes only the health probes publicly, and Swagger is admin-only.
- **Files.** MIME type is detected from magic bytes, never the client's label. Storage paths are guarded with `normalize` + `startsWith(root)`. The size ceiling is applied while reading, and downloads are streamed with `Range` support.
- **Webhooks.** Redirects are not followed. Loopback, link-local and unspecified addresses are refused. *(As reviewed. Since 2026-12-14 loopback is allowed — a receiver on the application host — and link-local, unspecified and multicast stay refused; [alarms.md](alarms.md) §7.)*
- **APK.** `allowBackup=false`, cleartext is forbidden, and the plant CA is bundled.

## Performance

### R-16

**The inbox is pulled several times over, and every pull re-downloads every asset directory.**

*Where.*
- `useInboxSync()` is mounted in three places: `src/components/layout/AppLayout.tsx:25`, `src/pages/LogSheetListPage.tsx:113` and `src/pages/LogSheetFillPage.tsx:503`. Each copy has an effect (`src/hooks/useInboxSync.ts:147-151`) that runs a full pull on mount and whenever `serverReachable` changes.
- `serverReachable` flips on any request success or failure (`src/services/api/client.ts:217/250/255`). A flaky link starts two overlapping pulls with no single-flight.
- Every pull ends with `pullAssetDirectories()` (`src/services/forms/formAssetDirectory.ts:17-44`), which re-downloads the whole directory of every offline asset field, with no revision, ETag or `since`. At about 1,500 assets that is 15 sequential requests per field. On the server each page enumerates the caller's fillable forms and builds the requested form's catalogue (`FormApiController.java:78`, `getFillable`).
- **Silent truncation:** `MAX_PAGES = 30` × `DIRECTORY_LIMIT = 100`. Assets beyond 3,000 are dropped without a warning and cannot be found offline. **This is a correctness bug as well.**

*Fix.*
1. **One sync coordinator.** Keep the automatic effect in `AppLayout` only; pages call `refreshInbox`. Add a single-flight:

   ```ts
   let inflight: Promise<void> | null = null
   export function refreshInboxOnce(opts) { return inflight ??= doRefresh(opts).finally(() => { inflight = null }) }
   ```

   Across tabs, run the sync pass and the pull inside `navigator.locks.request('sync', ...)` (Web Locks API).
2. **Edge trigger.** Pull only when `serverReachable` goes from false to true.
3. **Conditional or incremental fetch.**
   - The directory endpoint returns a `revision` (the newest `updated_at` of the assets and the caller's scope), or `ETag` + `If-None-Match` → `304`. The client stores it and downloads only when it changed.
   - Better still is an incremental `since=<revision>` with tombstones, the same shape the lookup lists use (V23).
4. **Complete paging.** Follow the existing `hasMore` and `nextAfterId` to completion. Stage pages under one revision, reject a stalled cursor, and publish the revision only when complete. An interrupted or capacity-limited download must remain visibly partial. A total count is optional.
5. **Server.** Keep form and field authorization on every page. Replace repeated catalogue construction with a targeted scope check in the owning service. Include user, field filters and permission/scope changes in any revision or cache key.

### R-17

**The previous-readings query in every bundle reads each asset's whole history.**

*Where.* `LogSheetBundleService.java:83,152-164` → `ParameterSampleHistory.displayByAsset` → `LogSheetEntryRepository.findRecentAcceptedAnswers` (`:443-481`).

*What.*
- PostgreSQL can stop numbering at 30 per asset, but the join and input sort still covered all 54,050 eligible rows in the December 2 fixture. Only 1,410 rows reached JSON expansion.
- The query has no `max_severity IS NOT NULL`, so the partial index `idx_log_sheet_entries_asset_read` (V1, line 1329) cannot be used — the V1 comment warns about exactly this, because unfilled entries are the majority.
- About 230 rows per asset per year. One 47-asset bundle reads about 54k rows of jsonb after five years — per assigned round, per pull, multiplied by R-16.

*Fix — a read model (target):*

```sql
-- V44__asset_parameter_latest.sql
CREATE TABLE asset_parameter_latest (
    asset_id     bigint  NOT NULL,
    field_key    text    NOT NULL,
    value_text   text    NOT NULL,
    read_at      bigint  NOT NULL,   -- completed_at of the round it came from
    log_sheet_id bigint  NOT NULL,
    entry_id     bigint  NOT NULL,
    PRIMARY KEY (asset_id, field_key)
);
-- backfill once from the newest accepted entry per (asset, key)
```

- **Write** it in the same transaction that makes a round `SUBMITTED` or `APPROVED`, and on correction, reopen and withdrawal:

  ```sql
  INSERT INTO asset_parameter_latest AS t (...) VALUES (...)
  ON CONFLICT (asset_id, field_key) DO UPDATE SET ...
  WHERE t.read_at < EXCLUDED.read_at
     OR (t.read_at = EXCLUDED.read_at AND t.log_sheet_id < EXCLUDED.log_sheet_id);
  ```

- **Read** with `WHERE asset_id = ANY(:ids)` on the primary key: O(assets × parameters).
- **Semantics.** Keep the existing 30-eligible-round window, exclusive observation time and current-sheet exclusion. Use the latest-value shortcut only when it can answer those predicates. Otherwise use bounded, indexed per-asset history ordered by `(completed_at DESC, sheet_id DESC)`, then expand the selected JSON. Preserve the merge with active form samples. Verify parity on sparse fields, a backdated sheet and the 31st round before switching readers.
- **Withdrawal or void.** Recompute from history the rows whose `log_sheet_id` is that round. This path is rare.

*Fix — quicker, no new table:*
- Add `AND e.max_severity IS NOT NULL`, after confirming every filled entry is stamped (`EntrySeverityBackfillRunner`).
- Denormalise `completed_at` onto `log_sheet_entries`, with an index `(asset_id, completed_at DESC) WHERE max_severity IS NOT NULL`.
- Rewrite as `unnest(:ids) CROSS JOIN LATERAL (... ORDER BY completed_at DESC LIMIT 30)`.

*Docs.* `performance.md`, `schema.md`, and roadmap «previous reading», which said the value should be sent once and not recomputed per tick.

### R-18

**Rate-of-change lookups re-read asset history on every write.**

*Where.*
- `RateOfChangeApplier.java:45` → `findPreviousAcceptedNumber` (`LogSheetEntryRepository.java:416-435`).
- `LineAnswerService.java:354-357`.

*What.*
- `ORDER BY s.completed_at` sorts on the joined table, so all of the asset's entries are read.
- The log-sheet evaluator issues a history lookup for each numeric definition with a rate limit on each entry it evaluates. A final can resend every entry. The form-line path preserves an unchanged stamped reading, but a newly evaluated numeric cell can query history even without a configured limit.
- In `LineAnswerService`, `previousNumber(...)` is evaluated before `exceedsRate`, even when `rateMaxDelta` is null.
- Roadmap §57 calls it "one indexed row"; it is per-asset, but not one indexed row.

*Fix.*
1. Read the previous value from `asset_parameter_latest` (R-17). Fall back to the history query only when `before < read_at`, i.e. a back-dated round delivered late.
2. Run it only for entries whose value changed from the server's stored copy.
3. Batch every (asset, key) pair of one submit into one query.
4. In `LineAnswerService`, check `if (rateMaxDelta == null) return false` first — a one-line fix.

### R-19

**Log-sheet detail page resolves labels one query per row.**

*Where.* `templates/log-sheet-detail.html:581,585,613,623,685-692,358`. `@labels.assetClassLabel(...)` and `@labels.userDisplayName(...)` inside loops reach `ReferenceLabelService.java:108,175` → `findById`. The page has 13 such calls; other templates have 7 more.

*Cost.* About 2 × entries + 2 × revisions queries — over 100 for a 47-asset round with history. With `open-in-view=false`, each takes its own transaction and connection.

*Fix.*
- The controller collects the ids and builds `Map<Long,String>` labels with the batch methods `ReferenceLabelService` already has. The template reads `${userNames[entry.filledByUserId]}`.
- Mind the null-index trap in AGENTS.md: use `?:` or `#maps.containsKey`.
- Record the query count before and after in `performance.md`.

### R-20

**The form-submission list sorts the whole table for a plant-wide viewer.**

*Where.* `FormSubmissionRepository.java:45-59`.

*What.*
- `ORDER BY s.updatedAt DESC` with `:unrestricted = TRUE` and no form filter matches no index; every V29 index leads with a unit, reporter or form column.
- The `(:unrestricted = TRUE OR s.subjectUnitId IN :unitIds)` shape also keeps a generic plan from using an index well for scoped users.
- Full entities are loaded, including `form_data` and `field_definitions_snapshot`, just to list them.

*Cost.* At the planned 400 filings a day, about 146k rows a year, sorted and `count(*)`ed on every view.

*Fix.*

```sql
CREATE INDEX idx_form_submissions_updated ON form_submissions (updated_at DESC, id DESC);
```

- Split the query into an unrestricted method and a scoped method, with no `OR`.
- Return a projection DTO without the jsonb columns.
- Use keyset pagination (`WHERE (updated_at, id) < (:u, :i)`) for deep pages.

### R-21

**Idle sync tick, NFC enrichment and Excel export.**

- **Idle tick.** With nothing pending, each 30 s tick still reads the whole `logSheets` table: `src/services/sync/index.ts:241` calls `reportBacklog()` with no rows, and `src/services/sync/backlogReport.ts:66` falls back to `getAllLogSheets()`. P-08 fixed only the tick that has work. Recompute only when something changed (a change counter in `syncMeta`), or read through the `syncStatus` index.
- **NFC enrichment.** `enrichEntriesWithNfc` (`src/pages/LogSheetFillPage.tsx:125`) reads the whole `assetEntries` table. Use `bulkGet(entryAssetIds)`.
- **Excel export.** Built as a full `XSSFWorkbook` in memory (`ExcelUtils.java:101`). Fine at the default 10k rows, but `excel.export.max_rows` can be raised to a million, an out-of-memory risk. Use `SXSSFWorkbook(100)` and cap the setting in `AppSettingsService` at about 200k.

### Checked and fine

- **JPA.** No relationships or EAGER fetches on entities; `open-in-view=false`; `findAll()` only on small tables.
- **Attachments.** Downloads are streamed and uploads apply the size ceiling while reading. The nightly sweep works in batches with a 24 h grace period.
- **Jobs.** Generation reads `next_run_at`; expiry runs one transaction per round on the `due_at` index.
- **PWA.** The push queues read through the `status`/`syncStatus` indexes, object URLs are revoked, and the ZXing wasm is precached.

## Target architecture

These principles close the root causes above, not only the symptoms:

1. **A delivery ledger.** Everything created on a tablet — round, entry, round answer, form, attachment, NFC report — has an explicit delivery state (`local → sent → acked`). One rule: a row may be purged only when it and everything depending on it is acked, or the server ordered a wipe. The undelivered count is read from the same ledger. Closes R-01, R-04, R-08 and R-09.
2. **One failure classification** (`failureClassifier.ts`) for every queue, plus a server `RETRY` outcome and "an unknown outcome is transient". Closes R-04 and R-05.
3. **Local writes are atomic patches.** No code writes a whole `entries` or `formData` from memory. Every write goes through `updateLogSheetFrom`/`modify` inside a Dexie transaction, and asynchronous results are applied with compare-and-set (`clientActionId`, a version). Target: entries in their own store. Closes R-06 and R-07.
4. **Nothing typed lives only in memory.** Debounced autosave, a flush on `visibilitychange`/`pagehide`, and a service-worker update only on consent and only with no dirty form open. Closes R-03.
5. **One sync coordinator.** Web Locks across tabs, single-flight pulls, edge triggers, and a conditional or incremental fetch with a revision for everything that comes down. Closes R-16.
6. **A read model for hot questions.** "The latest reading of each (asset, parameter)" is a table maintained in the submit transaction, not a history scan. Closes R-17 and R-18, and is the base for the CBM and trend reports (roadmap §53C, §57).
7. **Strict configuration in the `prod` profile.** Refuse to start on shipped defaults; one instance until a distributed lock exists; the offline-session ceiling on. Closes R-12, R-13 and R-15.

## Plan

**Before go-live:**

| Work | Repository | Migration / wire contract |
|---|---|---|
| R-01 — purge rule, and attachment ownership without the round row | PWA | — |
| R-02 — archive and deliver an edited draft | PWA | — |
| R-03 — `registerType: 'prompt'`, form autosave, `isFillRoute` | PWA | — |
| R-04 — form failure classification; never purge an undelivered form | PWA | — |
| R-05 — item retry, `RETRY` / 503 | both | batch contract (additive) |
| R-12 — readiness password check; `prod` fail-fast; LDAP trust off | backend | — |
| R-16 — single-flight, one mount, no silent truncation | PWA (+ `total`/`truncated` in the API) | additive |
| IDOR review of every controller in `controller/` and `web/` | backend | — |

**First month:**
- R-06, R-07, R-08.
- R-09 (the backlog contract).
- R-17 and R-18 (measure the query changes and preserve the time window before choosing a read model).
- R-19 and R-20 (batch labels and add the measured listing index in a new migration).
- R-13.

**Later:**
- R-10, R-11 (quarantine).
- R-21.
- R-14 (a mandatory allow-list).
- R-15 (ShedLock, if HA is needed).
- Moving entries into their own Dexie store.

Per CLAUDE.md, each fix lands with regression tests — failure, retry and older data — and the matching documents in the same commit:
- **Backend:** `schema.md`, `log-sheets.md`, `performance.md`, `security.md`, AGENTS.md.
- **PWA:** `docs/sync.md`, `docs/storage.md`, AGENTS.md.

Test the offline path by disconnecting the server, reopening stored work and reconnecting to verify delivery. V43 already belongs to asset-class Excel import. Allocate the next unused migration version when implementing each schema change.

## December 2 verification and repair priorities

The review used backend `18018f2` and PWA `5112054`. Two Maven runs passed 106 selected backend tests, including PostgreSQL 16 Testcontainers tests. The selected PWA suites passed 531 tests and skipped 14 cases requiring live bundle fixtures. Passing tests include one that explicitly expects a distinct reading to receive `DUPLICATE` (R-22).

**Earlier issue families.** The V25 late-work paths retain qualifying late readings. Forms have row locking, expected versions, durable final receipts and paged owner history. Keep those protections when fixing the remaining paths. P-02's live-queue fix still leaves archived work in R-08. F-05's top-level media recovery leaves nested media in R-25. F-11's configurable failed-form retention can discard retryable work in R-04. The [form checkpoints](#current-form-release-checklist) and [PWA issue register](../../offline-first-pwa/docs/issue.md) record the scope of the earlier changes.

Four additional checks exercised the shipping PWA functions with synthetic rows in an in-memory IndexedDB implementation. The results were a queued photo stranded after parent retention (R-01), a retryable final removed under legacy retention (R-04), a reopened draft deleted using an older snapshot (R-24), and a replaced blob whose form-line answer still referenced the old ID (R-25). R-17 was measured separately on PostgreSQL. The other conclusions below follow from the code. Production data, effective TLS and CA custody, site retention settings, off-host backups and a physical tablet were outside this run. Check the installed policy and perform a paired [restore drill](backup.md#restore) to establish site recoverability.

**Repair order.** First bind receipts to the actual work (R-22 with R-02), protect prior finals during discard (R-23), and make retention atomic across work and media (R-24 with R-01 and R-04). Then correct alarm chronology and sample preservation (R-26 and R-27), finish nested media recovery (R-25), and isolate session changes during pull (R-28). Exercise interrupted offline input (R-03) and catalogue completeness (R-16) before wider tablet rollout. All fixes below are proposed.

### R-22

**Distinct completions from the same user receive the same delivery acknowledgement.** High. In both the already-completed branch and the concurrent-loser branch, matching the completing user yields `DUPLICATE` even for a different action key and different readings. The existing PostgreSQL test submits 10 and 20 under separate keys. Only one value survives as the accepted answer. The tablet takes the other response as proof of delivery and clears its edit markers. The early replay lookup also filters by actor without binding the result to the requested sheet. [Submission service](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetService.java) · [Action lookup](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetActionLogger.java) · [Concurrent submit test](../src/test/java/com/hnp/backendofflinefirst/integration/LogSheetConcurrentSubmitFormDataRaceIntegrationTest.java)

**Fix.** Load the recorded actor, sheet, action kind and delivery outcome for the key. Verify the target and the completion operation before acknowledging a replay. Bind new receipts to a stable fingerprint of the submitted answers and evidence references. Persist the receipt in the same transaction as the accepted final or retained conflict. Use the same resolver after a lost concurrent update. A distinct authorized completion on a closed round should run through the existing scoped, bounded void-submission path and return its actual `SUPERSEDED` and `kept` result. Leave the accepted round intact. For historical receipts without a fingerprint, use the stored operation and target where identifiable. Preserve ambiguous payloads for review. Keep an unacknowledged archive on the tablet while any ambiguity remains.

**Acceptance.** Extend the 10/20 test for both arrival orders and a concurrent submit. Inspect the accepted row, retained alternative and both receipts. Replay after a lost reply. Check a reused key on another sheet, a changed payload on the same key and the existing cap on retained conflicts. A refusal with `kept: false` must leave the local copy recoverable.

### R-23

**Discarding a reopened form deletes earlier final evidence.** High. Reopening snapshots the submitted answers and changes the row to `DRAFT`. Author discard then deletes the entire filing. Foreign-key cascades remove review actions, revisions and attachment rows. A queued offline discard also carries no expected server version, so it can delete a draft another authorized editor has since updated. [Form submission service](../src/main/java/com/hnp/backendofflinefirst/service/FormSubmissionService.java) · [Review actions](../src/main/resources/db/migration/V30__form_submission_review_and_panel_fill.sql) · [Revisions](../src/main/resources/db/migration/V31__form_submission_reopen_and_revisions.sql)

**Fix.** In the owning service, take the same target lock used by draft edits. For a first-save/discard race addressed by local ID, serialize on the same author/local-ID delivery key. Check author, draft state, prior final or reopen history and expected version under that lock. Permit physical discard only for a never-finalized draft. For a reopened filing, retain the server draft and all earlier evidence; provide an explicit abandon-local-edits result that reloads the surviving server revision. Carry the last observed version in queued discards. For an unknown server version after a lost first-save reply, match the acknowledged draft action or fetch and reconcile before deleting. Older ambiguous cancellations must return a recoverable conflict. Retain the pending discard on retryable errors.

**Acceptance.** Discard a never-submitted draft twice, including after a lost first response. Then submit with a photo, reopen, cancel offline and allow a panel edit before reconnecting. Assert the newer answers, original revision, submit receipt and downloadable photo survive. Test an older device without the version and verify that a different author cannot discard the filing.

### R-24

**Retention can delete a filing reopened after the purge scan.** High. In the IndexedDB check, a delivered form aged past retention was selected, then became a pending draft with a new reading. Passing the earlier snapshot to the purge removed the current draft. Round cleanup uses the same scan-then-delete pattern. [Form cleanup](../../offline-first-pwa/src/services/sync/cleanupFormSubmissions.ts) · [Round cleanup](../../offline-first-pwa/src/services/sync/cleanupLogSheets.ts)

**Fix.** Use the outer scan only to select candidate keys. In one bounded Dexie write transaction per candidate, load the current parent and compare its version or edit markers, status, receipt and retention anchor. Re-evaluate the current policy and check the indexed dependent uploads and deletion requests. Remove only eligible acknowledged data. Return the actual transaction result to the backlog calculation. If required evidence is absent on older rows, retain them. An interrupted transaction must leave both parent and dependants recoverable.

**Acceptance.** Interleave the scan with a reopen, an edit, a pending attachment and a queued deletion. Run from two tabs. Each new operation must survive. An unchanged, fully acknowledged parent may age out with its acknowledged blobs. Inject a transaction failure and repeat after restart.

### R-25

**An attachment ID collision leaves a repeating form row pointing to the old ID.** High impact when the collision occurs. The reader traverses attachment cells inside `lines[]`. The form remint writer handles a top-level object with `ids`. The IndexedDB check found the new blob, no local blob under the old ID, and the old reference still in the answer. A subsequent final can therefore fail media verification. [Reference reader](../../offline-first-pwa/src/services/storage/attachments.ts) · [Remint transaction](../../offline-first-pwa/src/services/sync/attachmentIdTaken.ts)

**Fix.** Implement shape-preserving reference replacement for current top-level fields, typed media cells in repeating rows and supported legacy arrays. Resolve the parent field and row/cell from its saved form schema. Preserve row IDs, unrelated cells, signature metadata and other media IDs. Within the same transaction, reread the current form, verify the expected old reference, store the replacement and blob, mark the edit for delivery, and retire the old key. If the reference cannot be reconciled, keep the bytes available for operator recovery. Re-read the answer before final delivery.

**Acceptance.** Force one collision for an image in a repeating row containing two media IDs and another row with unrelated values. Restart between remint and upload. Verify the new ID is in the correct cell, the other ID and row survive, and final submission retrieves the original bytes. Repeat for audio/video, a simple field, legacy shape and a concurrent edit.

### R-26

**An offline form reading can be compared with a later observation.** High for alarm correctness. The form-line rate check passes `Long.MAX_VALUE` as its history boundary. A 09:00 sample received at 11:00 can therefore be compared with a 10:00 reading. The log-sheet path already accepts an exclusive time boundary. [Line evaluation](../src/main/java/com/hnp/backendofflinefirst/service/LineAnswerService.java) · [Sample history](../src/main/java/com/hnp/backendofflinefirst/service/ParameterSampleHistory.java)

**Fix.** Resolve one effective observation time in the submission service, using the filing's recorded time, a documented fallback for older records and the server clock tolerance for future timestamps. Pass that time and the current submission ID through answer stamping to the history selector. Select the most recent accepted numeric sample strictly before that instant across forms and sheets, excluding the filing itself. Preserve the effective time on the sample and skip history I/O when no rate limit applies. Preserve the frozen assessment when the existing reading is unchanged.

**Acceptance.** Deliver an 08:00 baseline, a 10:00 sample and then the 09:00 offline reading. Choose values giving different alarm results against the two possible predecessors. Assert the 08:00 comparison, stored cause and observation time. Exercise a replay, an equal-time sample, missing legacy time and a future device clock.

### R-27

**Approval can remove an accepted parameter sample from history.** High. Approve and unapprove call the same sample replacement used when answers are finalized. That method deletes the filing's samples and recollects them from today's asset catalogue. Retiring a parameter between submit and approval can leave a visible historical answer with no corresponding sample for reports or alarms. [Review transitions](../src/main/java/com/hnp/backendofflinefirst/service/FormSubmissionService.java) · [Sample collection](../src/main/java/com/hnp/backendofflinefirst/service/FormParameterReadingService.java)

**Fix.** Build a sample when its answers become final. Keep its recorded parameter identity, value, unit, severity and timestamp on transitions between accepted statuses. Void or reopen should deactivate the relevant accepted samples and schedule re-evaluation for their original asset/parameter pairs. Restoring an unchanged final should reactivate its frozen samples. A revised final can replace the active set using its own accepted answers; include removed pairs in the re-evaluation. Make these writes and the alarm queue change atomic and idempotent. Repair historic gaps only where retained evidence identifies the parameter unambiguously.

**Acceptance.** Submit a reading, retire or rename its catalogue parameter, then approve and unapprove. Assert the same sample identity, metadata and report value. Void and restore it and verify visibility and alarm state. Reopen, change the answer and finalize again. Verify only the intended sample is active after retry.

### R-28

**An in-flight pull can restore the old operator's inbox after a session change.** Medium. Logout clears the shared `inboxSnapshot` key, but a pull finishing later can write that key and update the displayed inbox after the next operator signs in. This conclusion comes from the control flow. [Inbox refresh](../../offline-first-pwa/src/hooks/useInboxSync.ts) · [Snapshot storage](../../offline-first-pwa/src/services/storage/inboxCache.ts) · [Session-checked form history](../../offline-first-pwa/src/services/sync/formHistorySync.ts)

**Fix.** Capture the authenticated account, server identity and a local session generation at pull start. Invalidate the generation and abort requests on logout or server/account change. Key the snapshot by server and user. Verify the generation inside the transaction that commits the snapshot, and again before publishing the result to the active UI. Apply the same guard to session-dependent catalogue writes in that pull. Discard the old unscoped cache key on upgrade while preserving operator-owned outbound work.

**Acceptance.** Delay operator A's pull, sign out, sign in as B and then release A's response. B must see only B's assignments, including after offline restart. Repeat with logout and login as A while the old request is pending, and with a switch between site servers.

### Checks for the existing R-01 through R-21 entries

| Issues | Technical decision and release check |
|---|---|
| R-01, R-02, R-04 | Apply the receipt and transaction rules in R-22 and R-24. Test a lost first reply, same-user conflicting payloads and an eight-day offline final under both legacy and current retention policies. |
| R-03 | Persist unfinished input in an owner-scoped recovery draft independently of formal submission. Include the ad-hoc form routes in the dirty-editor guard. Exercise activation of a waiting service worker and session lock during editing, then reopen with the network disconnected. |
| R-05 | Classify transient transaction failures after rollback. Retry with the same action key in a fresh transaction. Older clients need an HTTP response they already retry until they support the per-item retry outcome. Verify that other committed batch items replay safely. |
| R-06, R-07 | Patch the current entry by identity inside Dexie. Apply an acknowledgement only to the sent action/version and clear only the markers it covered. Delay NFC enrichment, progress and final responses while another entry is edited or the completion is reverted. |
| R-08, R-09 | Include late archived completions in outbound selection. Count live and archived work, forms, attachments and NFC reports, without double-counting mirrored actions. Report count, age of report and unknown state separately. Before a wipe, verify the panel shows a queued photo even when no live round is pending. |
| R-10, R-11 | Split a repeatedly timed-out multi-item chunk, bound retries and surface a stalled single item. Quarantine reclaimed files at the server with a bounded grace period, retaining current/revision/void references. Test slow delivery and the arrival of a valid reference after the bytes. |
| R-12, R-13 | Test readiness with both the shipped datasource fallback and a changed secret. Use the site's longest offline shift to configure a session ceiling; lock without destroying queued work. Test offline expiry, reauthentication and delivery as the original owner. |
| R-14, R-15 | For enabled webhooks restrict destinations and enforce network egress policy; preserve TLS hostname verification if binding to a vetted address. Single-instance deployment is already documented. Verify leases and job recovery before enabling another writer. |
| R-16 | Coalesce inbox pulls, page each field directory to completion and atomically publish a complete revision for that user and scope. On interruption retain the previous complete revision or show partial availability. Test equipment 3,001 offline and count HTTP requests across a connectivity flap. |
| R-17 | On PostgreSQL 16 with 47 assets and 1,150 synthetic accepted rounds, the repository query sorted **54,050 rows**, used **4,824 kB** of temporary sort space and took **68 ms** in one run. This measures the query alone. Compare plans on sparse and mature history. Preserve the latest eligible 30 rounds per asset and the exclusion of the current sheet. A latest-ever cache alone changes the answer. |
| R-18 | Check the rate limit before querying form history, batch lookups that share a time boundary and retain the history fallback for backdated readings. Test R-26 alongside query counts for an unchanged answer, an unconfigured limit and a late submission. |
| R-19, R-20 | Batch label lookups for the detail view. Use a lightweight list projection and deterministic ordering by update time and ID. Check plans separately for unrestricted and unit-scoped users before indexing. Compare query counts, deep pages and scope boundaries. Site latency was not measured. |
| R-21 | Update backlog counts on indexed queue changes, bulk-read only referenced NFC assets, and stream large Excel exports with bounded database pages and workbook memory. Measure idle IndexedDB reads and peak heap during a maximum-size export. |


### Priority-one implementation and verification

| Rank | Issue | Behavior on the working branches |
| --- | --- | --- |
| 1 | R-22 | V44 binds the accepted receipt to the round, actor, action and fingerprint. Distinct authorized readings go to bounded conflict storage. |
| 2 | R-23 | Author discard locks the draft, checks its version or last draft action, and preserves reopened filings. A client conflict retains the device copy for review. |
| 3 | R-24 | IndexedDB retention checks the current row, current policy and linked files inside the deletion transaction. |
| 4 | R-01 | Unacknowledged files pin their parent. A legacy orphan with an explicit capturing user and server round ID can upload under that user. |
| 5 | R-04 | Temporary final delivery failures retain the action key. A failed form has no delivery receipt and survives every retention policy. |
| 6 | R-02 | A dirty draft for the completing operator remains on the tablet. A capable server receives it through an evidence-only submission with a stable action key. |
| 7 | R-26 | Rate lookup uses effective observation time, excludes the filing and skips unconfigured limits. |
| 8 | R-27 | Approval preserves samples. Void and restore toggle current sample visibility. Revised finals keep removed pairs available to the alarm evaluator. |
| 9 | R-06 | Entry saves and NFC enrichment patch current IndexedDB values. Progress replies clear only matching edit markers. |
| 10 | R-07 | Delayed submit outcomes check the live or archived action before updating it. |

The tests use disposable PostgreSQL and IndexedDB fixtures. Historical data already removed by a previous release cannot be reconstructed by this migration. On an older server the updated tablet retains a dirty round until evidence-only delivery becomes available.

Verification on the working branches included 3,115 passing Maven tests with PostgreSQL Testcontainers and 1,689 passing Vitest cases across 126 files. The fourteen capture-dependent cases used responses from the Spring bundle endpoint before reassignment, while held by another operator, after return and after a progress edit. The restore fixture issued both the reading and photo keys to the asset. A production PWA build also passed a headless Chrome check with a local test endpoint. With the endpoint unavailable, the service worker reopened a persisted round. After reconnection the receiver observed the original action ID and reading, and IndexedDB recorded delivery. The browser contacted only loopback addresses.
After adding explicit coverage for evidence-only retries on an open round and versioned discard after reopening a filing, both affected PostgreSQL integration suites passed all 37 cases.

### Delivery notes for priorities 12–17

| Priority | Issue | Implemented behavior and regression coverage |
|---|---|---|
| 12 | R-03 | The worker waits for open clients. Both ad-hoc form routes are protected from periodic session interruptions. The tablet recovers in-progress form, asset and round-question input locally. |
| 13 | R-28 | Inbox and catalogue writes verify the captured site, JWT and user in the write transaction. Cached inbox reads require a matching site, owner, session expiry and local login generation. Race tests switch user, token and site while the response is pending. |
| 14 | R-16 | One automatic inbox hook coalesces concurrent refreshes. Web Locks coordinate supported browser tabs. Directory refresh validates a revision and follows the cursor to completion. Tests cover equipment 3,001, unchanged data and interrupted replacement. |
| 15 | R-05 | A transient database item returns RETRY_LATER. Both outbound round queues preserve the action ID and back off. Older clients receive HTTP 503 for a retryable batch. Tests exercise retry followed by an acknowledgement. |
| 16 | R-09 | The latest complete pre-wipe report has six device-wide counts. A positive last-reported total requires typed confirmation on both wipe paths. Regression cases include a pending photo with zero live rounds, a legacy report following a full report, and a mismatched confirmation. |
| 17 | R-08 | Archived completions remain eligible after their deadline until the server returns an outcome. The archived retry test covers expiry and terminal retention. |

**Verification on 2026-12-05.** All 3,120 backend tests passed with PostgreSQL, and all 1,697 tablet tests passed with the saved server bundle fixtures enabled. The production web build succeeded. In a clean Edge profile with external HTTPS blocked, the built app recovered an unsaved ad-hoc answer and an asset reading after offline reload. Installing a waiting worker preserved the open editor. Reconnecting delivered the queued reading and its original action ID to the local test endpoint. Physical Android tablet acceptance and a 200,000-asset load test remain outside this run.

### Round two delivery

| Priority | Issue | Implemented behavior |
|---|---|---|
| 18 | R-11 | Displaced media retains its row and bytes through a bounded grace period. Exhausting the reserve returns a retryable conflict. The sweep rechecks live and historical references before deletion. |
| 21 | R-17 | The accepted-entry index supports 30 ordered rows per requested asset before JSON expansion. Parent state transitions update the projection. |
| 22 | R-18 | Batch previous-number queries group configured numeric fields by entry or form group and observation time. The comparison merges active form samples and accepted rounds with the existing tie and exclusion rules. |
| 23 | R-10 | Round and NFC transport budgets scale with body size. Timed-out groups split with stable IDs, retain slow singletons and bound attempts per pass. Repeated stalls use the operator warning. |

Device acceptance used a clean headless Edge profile with external HTTPS blocked. With the site offline, the production service worker reopened stored work and kept a final with its original action ID. After reconnection the local receiver observed the queued reading and action ID. Physical Android acceptance remains outstanding because no device was connected.

Verification on 2026-12-06: the complete backend suite passed all 3,121 tests on PostgreSQL, and all 1,699 Vitest cases passed with the recorded bundle fixtures enabled. The production web build and the ten backup-helper tests passed. After extending protection for legacy scalar revision IDs, all 121 affected attachment integration cases passed again.

## December 6 review of the working branches

**Current review.** A read-only review of backend `5a2774a` and PWA `654da73` on
`feat/cbm-log-sheet-parameter-rules` raised four backend findings (R-29 to R-32) and six tablet
findings ([P-10 to P-15](../../offline-first-pwa/docs/issue.md#december-6-review-of-the-working-branches)).
Each was then reproduced or checked against the code and the documented decisions. Two backend
findings turned out to be deliberate trade-offs already recorded under R-22 and R-11. They are kept
as they are and the reason is recorded below, so they are not reopened. Nothing was committed.

### R-29

**A pre-V44 delivery replayed after the upgrade is answered `SUPERSEDED`.** Reported as High.
Kept as designed. A `COMPLETE` recorded before V44 has a null `payload_hash`. A lost-reply retry
with the same key, actor and round therefore reaches the conflict path. The answer is
`SUPERSEDED`, `kept: true`, and a review copy is stored. [Submission service](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetService.java)

**Why the obvious fix is wrong.** Answering `DUPLICATE` was implemented and then reverted. Without
a fingerprint, the server cannot tell the same readings from different readings an older build
sent under the same key. `DUPLICATE` makes the tablet clear its edit markers, so different readings
would be lost. The current answer loses nothing: the accepted reading stands, the arrival is kept
for review, and the device keeps its copy. `log-sheets.md` «Offline completion receipts» already
stated it, and backend AGENTS.md #253 records it.

**Acceptance.** `LogSheetConcurrentSubmitFormDataRaceIntegrationTest.replayOfACompletionRecordedBeforeFingerprintsIsKeptForReview`
completes a round, clears its receipt's fingerprint and replays the same key. It asserts
`SUPERSEDED`, `kept: true`, one review row and the unchanged accepted reading.

### R-30

**The offline equipment directory revision rotated on every scheduler run.** Medium. V46 used
statement triggers, which fire even when a statement changes no row. The scheduler advances
`log_sheet_templates.next_run_at` and `last_run_at` whenever a template is due
(`advanceCursorIfUnchanged`). The revision therefore changed many times a day, and every tablet
downloaded every directory again on its next inbox pull. [V46](../src/main/resources/db/migration/V46__offline_asset_directory_revision.sql) · [Template cursor](../src/main/java/com/hnp/backendofflinefirst/repository/LogSheetTemplateRepository.java)

**Fixed in V49.** Each event now has its own trigger. INSERT, UPDATE and DELETE use statement
triggers with transition tables. They rotate the token only when the statement inserted or deleted
a row, or changed one outside the ignored columns. The ignored columns are the two cursor columns
of `log_sheet_templates`. TRUNCATE still rotates unconditionally. V46 had already run on the
development database, so the change is a new migration rather than an edit. See
[schema.md](schema.md#offline-equipment-directory-revision-v46-v49) and AGENTS.md #252.

**Acceptance.** `AssetDirectoryRevisionTriggerIntegrationTest` covers four cases:
- a cursor advance, a zero-row UPDATE and DELETE, an INSERT … SELECT of no row, and a same-value UPDATE leave the revision unchanged;
- a rename, a deactivation carried with a cursor change, and a new class each rotate it.

`ScopeTemplateDirectoryIntegrationTest` still sees a rotation for real hierarchy changes.

### R-31

**A full attachment reserve refuses a replacement until the reclaim grace ends.** Reported as Medium.
Kept as designed (R-11). On a field allowing `max` files, `enforceCount` keeps displaced uploads
in quarantine. Once `2 × max` rows exist, it answers `409`. The quarantine lasts
`app.attachments.reclaim-grace-days` (default **7**), and the sweep runs nightly. [Attachment service](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentService.java)

**Why it stays.** The reserve fills only when the tablet's own deletes fail. The tablet deletes the
copy it replaced, and `delete` removes quarantined rows too. While the reserve is full, the new file
waits on the tablet: a `409` is retried and an unacknowledged file pins its round. So delivery is
delayed, and nothing is lost. Evicting quarantined files early was considered and rejected. When
round progress is switched off, a photo's reference arrives only with the completion, which can be
days after its bytes. An early eviction would then delete the only server copy of real evidence.
If a site meets this, the remedy is the reason the tablet's deletes fail. That reason is visible in
its queue.

### R-32

**The live lookup search grant read fields one form at a time.** Low. `userMaySearchList` ran on
every `GET /api/lookups/{code}/search`. It first called `userMayHoldList`, which read each fillable
form's fields separately, and then read every form's fields again. [Grant service](../src/main/java/com/hnp/backendofflinefirst/service/LookupGrantService.java)

**Fixed (2026-12-06).** The grant now checks the caller's open rounds. It then reads every
fillable form's active fields in one query (`findByFormDefinitionIdInAndDeletedFalseOrderByOrderAscIdAsc`),
grouped back into form order. The set of every list those fields name already contains the offline
lease, so one pass answers the search grant. `listsForFillableForms` uses the same read.
Acceptance: `FormSubmissionIntegrationTest.anOnlineOnlyFormListIsSearchableButNotLeased`. An
online-only list is searchable and not leased, a list no form names is refused, and an anonymous
caller is refused.

**Server asset search was not Persian-aware. Fixed (2026-12-24, V80).** Every asset search compared
`LOWER(...) LIKE`, so an asset named with an Arabic «ي» or «ك», a ZWNJ or Persian digits was not found by
the Persian spelling (35 such names on the operational copy). `asset_entries.search_text` is a generated
column holding the normalised text, and every search reads it: the register, the pickers, the reports, the
asset field, templates, conditions, alarms, status requests and NFC faults
([schema.md](schema.md#asset_entries)). It is filled by PostgreSQL and not on save, so an import or a
hand-written `UPDATE` cannot leave it behind. Acceptance: `PersianAssetSearchIntegrationTest`. A log sheet
found by the asset names inside it, a location or a form is not an asset search and is unchanged.

### Administrator checks, separated from code work (2026-12-07)

Some open entries are settled on the server or the network, not in code. They are D-04, D-07,
D-10 and D-11 in the PWA register; the network half of B-08; and R-13, R-14 and R-15. Renaming
`admin`, from B-06, is one more. They now say **Administrator check**, and all of them are listed
once in the [administrator checklist](deployment.md#administrator-checklist--reminders-not-code-work).
That list is a reminder for whoever runs the installation, not a backlog. An entry with a code
half keeps it open in its status: B-06, B-08, R-12 and R-14.

### Verification on 2026-12-06 (December 6 review)

The complete backend suite (`mvn -o test`) passed all 3,125 tests on PostgreSQL 16 Testcontainers
with no failures, errors or skips. That run includes V49 and the three new or extended integration
classes. On the tablet, `tsc --noEmit`, `npm run lint` (now clean), all 1,705 Vitest cases and the
production build passed, and the built worker answers `SKIP_WAITING`. Not run: a physical Android
tablet, a live nginx deployment of the update notice, and V49 against a copy of the site database.
Run those three before release.

## December 7 implementation

Priorities 1 to 9 from the December 6 review, except R-32's asset search, which the owner
deferred. Nothing was committed. Each item names what changed, the test that pins it and what was
deliberately left. The tablet half of R-25, R-21 and the app version is in the
[PWA register](../../offline-first-pwa/docs/issue.md#december-7-implementation).

| Item | What changed | Pinned by |
|---|---|---|
| R-25 | The tablet re-mints a taken attachment id with one shape-preserving replacement (`utils/attachmentReference.ts`). It changes only the captured row and column of a repeating group, keeps a signature's signer and hashes, handles legacy lists and scalars, and parks the file with its bytes when no answer names it. | PWA `attachmentReference.test.ts`, `attachmentIdTaken.test.ts` |
| R-12 | `SHIPPED_DATASOURCE_PASSWORDS` = `offline_first_app`, `postgres`. `ShippedAdminPasswordProbe` finds administrators on `admin123` and flags them `must_change_password` (V50). The panel then shows only `/account/password`, and the API answers 403 `PASSWORD_CHANGE_REQUIRED`. `app.security.enforce-production-config` refuses to start, off by default, with a dated waiver. | `ProductionReadinessRunnerTest`, `ShippedPasswordChangeIntegrationTest` |
| B-08 | `ClientAddressResolver` replaces four hand parsers. The session cookie is stated: `http-only`, `same-site=lax`, and `secure` by setting. The Docker image trusts its bridge. | `ClientAddressResolverTest`, `ApiSessionIntegrationTest`, `WebSessionServiceTest` |
| B-06 | A lock per (username, address) after 5, and per username after 50. Checked before the account lookup. Unknown and deactivated names are counted. Maps are bounded at 10,000. The admin page shows the address. | `LoginAttemptServiceTest`, `AppAuthenticationProviderAuthTest`, `LoginAttemptThrottleIntegrationTest` |
| R-19 | Detail page names resolved in one query per kind (`detailUserIds`, `userDisplayNamesFor`). | `LogSheetDetailParametersIntegrationTest.namingMorePeopleDoesNotAddAQueryPerRow` |
| R-20 | `FormSubmissionListQuery`: filters only when given, a projection, a fixed `(updated_at, id)` order, and the V51 indexes. | `FormSubmissionIntegrationTest` (order, filters, `EXPLAIN`) |
| R-21 | Tablet: a write counter (`localWorkVersion`) lets an idle tick skip the backlog rebuild until a write, a session change, a deadline or the hourly resend, and NFC enrichment reads a round's assets by key. Server: exports stream through `SXSSFWorkbook`, and the export ceiling is 200,000 rows, clamped on read. | PWA `localWorkVersion.test.ts`, `undelivered.test.ts`; `ExcelUtilsStreamingTest`, `AppSettingsServiceTest` |
| R-14 | `app.alarm.webhook.require-allowed-hosts`: with the list empty, nothing is saved or sent, and the page says so. Off by default. | `AlarmWebhookTargetPolicyTest` |
| 9 | The tablet reports its build (`appVersion`) with the backlog; `api_sessions.app_version` (V52) on «نشست‌های اپ موبایل» ("mobile app sessions"). | `LateWorkKeptIntegrationTest`, PWA `undelivered.test.ts` |

**Declined, with the reason.** For R-14, connecting to the checked address: Java's `HttpClient`
can only do it with a JVM-wide resolver or a restricted `Host` header, and either breaks TLS hostname
verification. Only the allow-list closes the gap. For R-20, keyset paging: it would change the
page numbers on the panel; the first page no longer depends on the table size.

**Still yours to decide (item 9).** These are product decisions the roadmap records as open:
- the idle lock with a local PIN (R-13);
- clearing a round from a tablet by hand (roadmap §42; the hard ceiling was decided and built on 2026-12-22, V77);
- excusing a missed round (roadmap §47). `CANCELLED` rounds were decided on 2026-12-22: they are no failure.

### Verification on 2026-12-07

`mvn -o test`: 3,160 tests, no failures, errors or skips; `NoRoleCodeAuthorizationTest` included, which is why the shipped-password probe asks by permission rather than by the ADMIN role code. The three browser-side suites (`ui-preferences`, `field-editor`, `lookup-field`) pass: 6, 11 and 4 tests. V50–V52 have not been applied to any database outside the test containers, so they are still editable. The panel was not run live against the local database for this change; the password page, the login-attempts address column, the webhook allow-list notice and the device app-version column are covered by integration tests only.

## December 22 review

A production-readiness pass over both repositories: access, sync and data loss, leakage, performance,
deployment settings, the database references and the look of every page. It ran on a copy of the
development database grown to 22,342 rounds, 920,448 readings, 42,517 filings, 39,039 alarms and 235,000
assets. The tablet half is S-17 to S-20 in the
[PWA register](../../offline-first-pwa/docs/issue.md#december-22-review).

| Id | Severity | Kind | What was wrong | Fix | Pinned by |
|---|---|---|---|---|---|
| R-33 | Medium | Access | A lookup answered «outside your units» still opened the permit's stages: its own check id was accepted for a stage photograph or a use | `FormVerificationService.stageTarget` refuses a hidden verdict and re-checks the caller's scope | `FormVerificationIntegrationTest.aHiddenLookupOpensNoStage` |
| R-34 | Medium | Performance | The log-sheet export loaded each round with its frozen definitions: 48 s for 10,000 rows | A projection of the columns the file has: 22,338 rows in 1.1 s | `ExcelExportServiceTest`, `LogSheetListFilterIntegrationTest` |
| R-35 | Medium | Failure | An export of more than 65,535 assets failed: PostgreSQL accepts no more bind parameters in one statement | Every repository's `findAllById` works in parts of 10,000 (`ChunkedIdRepository`) | `ChunkedIdRepositoryIntegrationTest` |
| R-36 | High | Failure | The export of «تخطی از بازه مجاز» over a year exhausted a 1 GB heap; the container then restarts and everybody waits | Ids first, then 250 readings at a time | `EntrySeverityPersistenceIntegrationTest` |
| R-37 | Medium | Contract, leakage | A path this version does not have, under `/api`, answered 302 to the panel's login page, so a newer tablet read HTML with status 200. The panel's session id could appear in an address (`;jsessionid=`) | The error dispatch is permitted in the panel's chain; the session travels in the cookie only | `ApiSessionIntegrationTest` (real HTTP) |
| R-38 | Low | Usability | About 60 refusals reached operators in English, every attachment refusal among them | `ErrorTranslator.PLAIN` | `EveryRefusalIsInPersianTest` reads the source for a literal message without a translation |
| R-39 | Medium | Performance | Bootstrap ran 18 separate transactions for 700 bytes, and a round's bundle one per part | One read-only transaction per answer | Load test below; `BootstrapServiceTest` |
| R-40 | Medium | Performance | The panel is usually opened without nginx, and nothing compressed its pages: up to 262 KB each | `server.compression` on: 146 page loads went from 10.0 MB to 1.4 MB | `ApiSessionIntegrationTest` (also that the CSRF token differs on every page) |
| R-41 | Medium | Usability | On a phone the header's «خروج» and «تغییر رمز عبور» wrapped below the bar, white on white, and the filters pushed the list two screens down | One line, the title gives way; filters start folded on a phone | `ui-preferences.test.cjs`; checked at 375 px |
| R-42 | Low | Usability | Labels not tied to their field on about a third of the pages; a required star on an optional note; cut-off Persian text in the filters of five pages; developer wording on the filing page | `enterprise-ui.js` (`connectLabels`, `enhanceForms`), `operations-pages.css`, the template | `operations-ui.test.cjs` |
| D-11 | Medium | Deployment | The example settings file named about a third of what the application reads; an installer could not know the rest existed | Every variable with an explanation and its default, for the application and both compose files | `DeployEnvExampleTest`; PWA `dockerEnvExample.test.ts` |

D-06 and D-07 were closed in the same pass.

**Checked, and nothing to fix**

- **Another unit's data.** An operator of one unit asked for the other unit's round, bundle, history,
  attachments, form, filing, reference list and operators, and tried to claim and assign it: 403 every time;
  a submit for it stored nothing.
  Every handler carries an authority or is on a short named list (`EveryHandlerIsAuthorisedTest`).
- **Replay.** Six identical deliveries at once: one `SUBMITTED`, five `DUPLICATE`. A second delivery under
  another key: `SUPERSEDED`, its answers kept in one void row.
- **Offline.** A round and a form were filled with the server unreachable, survived a reload and
  arrived by themselves, once, with the values typed, when it came back. With the site's own web server stopped
  too, the installed app opened from its cache in 97 ms, font included.
- **All 73 panel pages** at 1366 and 375 px: no script error, nothing blocked by the CSP, nothing wider
  than the screen, first paint under half a second except the asset list (0.57 s) and the data-quality report
  (0.75 s) over the large copy.

**Left open, on purpose**

- D-02 (TLS between the application and the database) and D-08 (encrypted backups) need the site's
  certificates and keys.
- The list of form filings filters by form and status only; [query.md §14.11](query.md) answers the
  questions about dates and units until it has more.
- Not tested: the APK and a real Android tablet, NFC, a real directory (LDAPS), a real S3 store.

### Verification on 2026-12-22

`mvn -o test`: 3,758 tests, no failures, errors or skips. The fourteen browser-side suites in `src/test/js`:
92 tests. No migration was added. All three compose files were checked with `docker compose config`, and the
database container's reduced capabilities with a fresh volume, a restart, an existing volume and a dump. The
application image itself was not rebuilt.

## December 24 review

A second pass over both repositories, with V79 («پذیرش به‌عنوان ثبت اصلی», «عذر موجه», required answers and tablet photographs in Word),
against a copy of the operational database, the real tablet app in a browser and a local receiver of outbound requests.

| # | Severity | Area | Found | Now |
|---|---|---|---|---|
| R-43 | High | Data loss | A supervisor's extend, cancel, void, approve or reassign that crossed a tablet's completion saved its older copy of the row over it, and a delivered round was open again | The round is locked first, then its state judged; `SupervisorActionAgainstCompletionIntegrationTest`, [AGENTS.md](../AGENTS.md) #346 |
| R-44 | High | Sync | A form draft whose answer was lost was refused at the next save as somebody else's edit | The tablet names its unanswered saves and the server recognises them (PWA S-21), #347 |
| R-45 | Medium | Usability | An operator refused at an address with no way back was redirected to `/`, which operators may not open either: an endless redirect | The reader's own home, and never the address just refused, #348 |
| R-46 | Medium | Integrity | A double click on a panel button posted the form twice: three quick clicks sent three requests to the other system | `submit-once.js` holds the second press for ten seconds, #349 |
| R-47 | Low | Reading | «-20–60» was drawn «60–20-» in Persian sentences about limits | A left-to-right mark in the text built by the server, #350 |

**Checked, and nothing to fix**

- **Another unit's data.** An operator and a supervisor of one unit asked for every record of another, in the panel and the
  API: nothing visible, no row changed.
- **A whole chain, end to end.** A reading over its limit, the alarm, a maintenance need, a request to a receiver that answered 503 and then
  accepted the identical retry, the integration key, and a revoked key refused at once.
- **Enrolment and wipe.** An unknown tablet refused, a wrong code refused, a revoked tablet emptied at its next contact.
- **Load.** 199,000 rounds and 55,000 excuses, 26 clients at once, no error; the numbers are in [performance.md](performance.md) §4r.
- **Files.** Every Excel export opens for each role that may take it, with no cell a spreadsheet would run as a formula.

**Not exercised here:** the APK and a real Android tablet, NFC, a real directory (LDAPS), a real S3 store. D-02 and D-08 stay open for the
reasons given above.

### Verification on 2026-12-24

`mvn -o test`: 3,924 tests, no failures, errors or skips. The sixteen browser-side suites in `src/test/js` pass. The tablet project: 1,996 tests
passed and 14 skipped, with type check, lint and production build clean. Migration V79 ran on a copy of the operational database.
The container images were not rebuilt.

## December 25 review

A read-only code audit of both repositories covering security, data leakage, offline/online sync,
data loss/corruption, and performance — focused especially on features added after the December 6/7
review (`V53`–`V80`: outbound actions, verification stages, reference documents, data-age ceiling,
print formats, SQL reports, and round excuses) as well as surviving concurrency and transaction
boundaries. The audit itself ran no tests or builds. Every finding was then checked against the code
and, except R-51, fixed on 2026-12-26: see [Outcome](#outcome-2026-12-26) for what each one turned out
to be, because several severities below were too high.

The tablet half is S-24 to S-30 (and architectural items SA-01 to SA-04) in the
[PWA register](../../offline-first-pwa/docs/issue.md#december-25-review).

### Summary (ordered by priority)

Every December 25 finding and architectural item is classified into one primary category
(**Security**, **Data Loss / Sync**, **Performance**, or **Architecture**) with its priority,
fix risk, and estimated implementation effort (including regression tests).

| Priority | Id | Category | Severity | Fix Risk | Est. Effort | Title | Status |
|---|---|---|---|---|---|---|---|
| **P0** | [R-48](#r-48) | **Performance** | High | **Medium** (storage/rollback safety) | 1–1.5 d | `@Transactional` and row locks held across 25–50 MB upload streams and S3/disk I/O | **Fixed (2026-12-26)** |
| **P0** | [A-01](#a-01) | **Architecture** | — | **Medium** (paired with R-48) | 0.25 d (+ R-48) | Enforce strict separation between non-transactional I/O (`InputStream`, `BlobStore`, `HttpClient`) and short DB transactions | **Fixed (2026-12-26)** |
| **P1** | [R-49](#r-49) | **Security** | Medium–High | **Medium** (localhost CMMS compat) | 0.5 d | Loopback target allowance breaks the no-response-body assumption in V71 `NeedActionDelivery` (SSRF) | **Fixed (2026-12-26)**; loopback stays, as decided on 2026-12-14 |
| **P1** | [A-02](#a-02) | **Architecture** | — | **Medium** (`ErrorTranslator` compat) | 2–3 d | Replace string-matched exception routing (`ErrorTranslator` 1,505 LOC) with typed `DomainException` + `ErrorCode` | **First step fixed (2026-12-26)**; the rest in new code only |
| **P1** | [A-03](#a-03) | **Architecture** | — | **Medium** (large incremental split) | 4–6 d | Split core God classes (`FieldValidationSupport`, `LogSheetService`, `LogSheetWebController`, `AttachmentService`) | Open: when a file is next changed |
| **P2** | [R-50](#r-50) | **Security** | Medium | **Low** | 0.25–0.5 d | `WordTemplateInspector.refuseFetching` scans only `TEXT_PART` and copies other `.docx` XML parts verbatim | **Fixed (2026-12-26)** |
| **P2** | [R-51](#r-51) | **Security** | Medium | **Medium** (unit-scope behaviour) | 0.5 d | Verification-stage `ASSET` fields unconditionally search and resolve assets plant-wide | **Kept: decision of 2026-12-20** |
| **P2** | [R-52](#r-52) | **Performance** | High | **Low** | 0.5–1 d | `PrintFormatWebController` buffers up to 50 MB before checking 5 MB / 1 MB caps; SQL report Excel export duplicates full result sets in heap | **Fixed (2026-12-26)** |
| **P2** | [R-53](#r-53) | **Performance** | Medium | **Low** | 1–1.5 d | `PrintService.load` runs full auth/scope transactions per photo (~300 queries/doc); N+1 unit lookups in `FormVerificationService` and `findAll()` in `OperationalUnitScopeService` | **Fixed (2026-12-26)** |
| **P2** | [R-54](#r-54) | **Security** | Low–Medium | **Low** | 0.5 d | `POST /api/sync/purges` has no per-session rate cap, resolves arbitrary `ownerUserId` usernames, and `device_data_purges` has no retention purge | **Fixed (2026-12-26)** |
| **P2** | [R-55](#r-55) | **Data Loss / Sync** | Low–Medium | **Low** | 0.5 d | TOCTOU race on `MAX_UNCLAIMED_PER_FIELD` in `storeVerificationFile` and concurrent duplicate `clientId` race in `DeviceDataPurgeService.record` | **Fixed (2026-12-26)** |
| **P2** | [R-56](#r-56) | **Performance** | Low | **Very Low** | <0.25 d | `IntegrationApiKeyFilter.downloadSlots` never evicts semaphores for deleted/revoked API keys | **Fixed (2026-12-26)** |
| **P2** | [A-04](#a-04) | **Architecture** | — | **Very Low** | 0.5–1 d | Converge core packages toward feature modules (`printing/`, `reporting/`, `excuse/`) and add `ArchUnit` boundary tests | **Fixed (2026-12-26)**; new modules keep the pattern |
| **P2** | [A-05](#a-05) | **Architecture** | — | **Very Low** | 1 d | Maintain shared JSON test fixtures and explicit wire error codes for logic duplicated in Java and TypeScript | **Fixed (2026-12-26)** |
| **P2 (Deferred)** | [A-06](#a-06) | **Architecture** | — | **N/A** (deferred) | — | Single-instance in-memory state coupling (`SessionRegistry`, `LoginAttemptService`, `lookupWindows`, `downloadSlots`, `@Scheduled`) | Deferred |

### Outcome (2026-12-26)

Each finding was read again in the code before anything was changed. «Real severity» is what it could do
to an installation as it is deployed today. The descriptions further down are the audit's own text, kept as
written; where the two differ, this table is right.

| Id | Real severity | What was found, and what was done |
|---|---|---|
| R-48 | Medium with a bucket, low on local disk | The audit's first point is wrong: Spring has read the whole multipart body to a temporary file before the service runs, so a slow tablet held no connection. The store call was inside the transaction, and with S3 that is a request over the network. An upload now decides in a short transaction, writes the bytes with none open, and decides again before it writes the row. The same split was made for reference documents, reference-list imports and import jobs, and every read of a stored file. The storage key now carries the first 12 characters of the content's hash, so two uploads of one id cannot overwrite each other's bytes ([schema.md](schema.md)) |
| R-49 | Low to medium | Only an administrator can define a receiver, and the request is always a `POST`. The answer header a button may keep can no longer be `Set-Cookie`, `Authorization`, `WWW-Authenticate` or any `Proxy-*`; a button saved earlier with one simply stops reading it. Loopback stays allowed because an adapter on the same machine is the documented set-up (decision of 2026-12-14); `app.alarm.webhook.require-allowed-hosts=true` closes it |
| R-50 | Medium | True, and wider than described: the check could also be passed by naming the body `word/document2.xml`, or by a remote template attached to `word/glossary/document.xml`. Every XML part is now parsed for fields, `altChunk` and external entities, exactly one body part named `word/document.xml` is accepted, and an attached template is removed from every part. A template stored before this version is not checked again; upload it once more to check it |
| R-51 | None | Not a defect. That a stage field of type «تجهیز» searches every active asset was decided on 2026-12-20 and is documented in [security.md](security.md) and [forms.md](forms.md): the person who verifies a permit usually belongs to another unit than the equipment. It shows a code, a name and a tag. Afterwards the owner asked for a choice: an asset field of a stage may now be limited to the assets of the unit that issued the filing; the whole plant stays the default |
| R-52 | Low | Uploads are cut one byte past their limit, and an Excel file is converted a row at a time while it is written, so no second copy of the rows exists. The rows of the report itself are still held once, under the ceiling of 30 million characters |
| R-53 | Low | The files of a record are read in one query, so a print of six photographs asks the database as often as a print of one. The forms of the tablet's lookup page take one query for their units, and a supervisor's branch is one recursive query. A lookup still asks once per matching filing, which is one in practice |
| R-54 | Low: growth, not a leak | The user name was already resolved from the token's own session for the reporter, and the owner's name is shown only on the administrators' page. One user may add 2,000 rows a day; past that the answer is 429 and a tablet keeps its rows. Rows leave with the audit log, under the same setting |
| R-55 | Low | The lookup row is locked while its photographs are counted and recorded. A purge report is inserted with `ON CONFLICT DO NOTHING` |
| R-56 | Very low | A key with no download running has no entry at all, so nothing has to be evicted |
| A-01 | — | The rule is a test: `NoOutsideIoInTransactionTest` follows every `@Transactional` method to the store and to `HttpClient`, and fails with the path. Its two exceptions are named in it with their reasons |

| A-02 | — | The one place that decided from a sentence no longer does: the last check of a final submit throws a type of its own. Every answer is the one it was: `IMMUTABLE` from that check, and `VALIDATION_ERROR` from the draft check before it, which is what a tablet that sends a finished form again gets. `PackageBoundariesTest` fails when code decides from an exception's text again. The Persian wording of about 1,000 English refusals stays in `ErrorTranslator`: rewriting them all would risk the wording for nothing an operator would see |
| A-04 | — | `PackageBoundariesTest` reads the compiled classes and holds the borders as they are ([architecture.md](architecture.md#package-boundaries)). Its lists name the 16 handlers that still write through a repository themselves, and may only get shorter |
| A-05 | Very low | `field-rule-vectors.json`, 134 cases both sides run: what is a number, the verdict on an answer, entry and date limits, and the files an answer names. The server passed them all. The tablet differed in ten, none of which a form can produce today: `0x10` and `0b11` read as numbers, a number of more than 60 digits or an exponent like `1e-999999999`, an empty object taken for an answer, an empty condition that silenced a field, a date bound no date can have, and `NULL` taken for a file's id. The tablet now answers as the server does |

**Left as they are, on purpose.** A-03 is refactoring with no fault behind it: a large class is split when it is next
changed for another reason, `AttachmentService` first. A-06 stays deferred while there is one server.

**A second review on the same day** read the rest of the system again: every endpoint's access rule, what reaches
the logs and the pages, bad data at the edge, both delivery paths, the connections to other systems, and unbounded
reads. It found four faults here and one in the tablet's app
([S-31](../../offline-first-pwa/docs/issue.md#outcome-2026-12-26)). All five are fixed.

| Id | Severity | What was wrong, and what was done |
|---|---|---|
| R-57 | Medium | A unit-scoped editor of master data was checked on the record being edited, not on where it was moved to: equipment, a system or a place could be hung under another unit's. The new parent is now asked too ([security.md](security.md)). The parameters of a form line (`GET /forms/{id}/line-parameters`) are likewise answered only for a form this person may fill |
| R-58 | Medium | A receiver that sent its headers and then went silent held the delivery thread for ever, and with it every later webhook or outbound request: the JDK client's timeout ends when the headers arrive. Reading the answer now has a deadline of its own, `app.alarm.webhook.request-timeout-ms` again |
| R-59 | Medium | PostgreSQL stores no NUL character. One inside an answer made that round fail on every delivery, and that form answer 500. `NulCharacterGuard` drops it from every JSON body, and answers 400 to a panel form that carries one |
| R-60 | Medium | `NaN`, `Infinity`, `1d` and hexadecimal text were accepted as numbers and judged normal, so a reading could avoid its limits. A signed-in user could also send `1e-999999999`, which grew to about a gigabyte of text when it was written out. `DecimalText` is now the one rule for what a number is |

Three smaller ones went with them: an integration key could avoid its limit of two downloads at once by
percent-encoding the path; work kept from a late tablet took its completion time from that tablet's clock even when
the clock ran ahead; and two transaction annotations of `UserService` sat on the wrong methods, with no effect.

**For whoever runs the server.** The deployment reminder above still holds: those settings are changed on the
installation, not in the code.

**Verification (2026-12-26).** The full suite ran in two halves: 3,971 tests in 351 classes, one failure. It was real:
`EveryRefusalIsInPersianTest` found that a new refusal of `AttachmentService` had no Persian text. The text was added, and that
test and the ones around it passed again; the whole suite was not repeated after that one line. All 17 files of `src/test/js` pass.
The four S3 test classes run against a SeaweedFS container.

Then live: this server on an empty PostgreSQL migrated V1 to V80, with the production build of the app in a browser. The server
process was stopped twice while the app was in use. A round with two waiting photographs, a draft with one and a form with one arrived
22 seconds after the server answered, once each, with nobody touching the tablet. While it was down again a round was given to
another operator, another was cancelled and a form's unit was removed: the first operator's readings were kept for review and the
second operator's round was untouched, the other two were shown as refused with their reason, and the form went by itself once
its unit was back. In the panel 59 pages, five Excel files, a Word print and the Word upload checks were opened; a file with
`INCLUDEPICTURE` cut in two inside a comment was refused.

**Verification of A-02, A-04 and A-05 (2026-12-26).** The full suite again: 4,147 tests in 355 classes, one failure, and it was the
test's own: it looked for «999» in a whole text, and the asset's generated code held it (AGENTS.md #363). It was corrected and its class
passed; the suite was not repeated for it. All 17 files of `src/test/js` pass. Live, a round and two forms filled with
both servers off arrived once each, with the severities the tablet had shown. A finished form sent again is answered `DUPLICATE`, or
refused when the action is new; `0x10` and a missing required answer are refused in Persian, and none of them stored anything.

**After the second review, the same day.** The full suite: 4,004 tests in 353 classes, no failure; the 17 files of `src/test/js` pass.
A first run had two: the refusal of R-57 had no Persian text, and an older test still expected `Infinity` to be accepted on a field
without a limit (R-60 changes that on purpose, [schema.md](schema.md)). Live, on an empty database: the new «محدودهٔ جستجو» of a
stage's asset field was set in the panel and obeyed on the tablet's page, where its hint still said «کل کارخانه»; the server now
sends the limit and the hint names it. The offline checks are in the PWA's register.

**Not tested:** the APK on a real tablet, an NFC chip or a camera; an object store other than SeaweedFS; LDAPS; a load of many tablets.

### Classification by category (both repositories)

| Category | Backend items | PWA / APK items | Highest priority | Overall fix risk |
|---|---|---|---|---|
| **Security** | [R-49](#r-49) (P1, Med), [R-50](#r-50) (P2, Low), [R-51](#r-51) (P2, Med), [R-54](#r-54) (P2, Low) | [S-26](../../offline-first-pwa/docs/issue.md#s-26) (P1, Med), [S-29](../../offline-first-pwa/docs/issue.md#s-29) (P1, Very Low) | **P1** | **Low–Medium** (operational compatibility on localhost webhooks, unit-scoped asset pickers, and APK CA pinning) |
| **Data Loss / Sync** | [R-55](#r-55) (P2, Low) | [S-24](../../offline-first-pwa/docs/issue.md#s-24) (P0, Low), [S-25](../../offline-first-pwa/docs/issue.md#s-25) (P0, Low), [S-27](../../offline-first-pwa/docs/issue.md#s-27) (P1, Low), [S-28](../../offline-first-pwa/docs/issue.md#s-28) (P1, Low) | **P0** | **Low** (surgical guards in Dexie/sync with strong Vitest regression coverage) |
| **Performance** | [R-48](#r-48) (P0, Med), [R-52](#r-52) (P2, Low), [R-53](#r-53) (P2, Low), [R-56](#r-56) (P2, Very Low) | [S-30](../../offline-first-pwa/docs/issue.md#s-30) (P2, Very Low) | **P0** | **Low–Medium** (medium only on R-48 transaction/storage split; low on memory/N+1 fixes) |
| **Architecture** | [A-01](#a-01) (P0, Med), [A-02](#a-02) (P1, Med), [A-03](#a-03) (P1, Med), [A-04](#a-04) (P2, Very Low), [A-05](#a-05) (P2, Very Low), [A-06](#a-06) (Deferred) | [SA-01](../../offline-first-pwa/docs/issue.md#sa-01) (P1, Med), [SA-02](../../offline-first-pwa/docs/issue.md#sa-02) (P1, Med), [SA-03](../../offline-first-pwa/docs/issue.md#sa-03) (P2, **High** — defer), [SA-04](../../offline-first-pwa/docs/issue.md#sa-04) (P2, Low) | **P0** | **Medium** (safe when landed incrementally; **High** only on deferred `SA-03` Dexie migration) |

### Effort and risk summary (both repositories)

- **Phase 1 — P0 critical fixes (`R-48`/`A-01`, `S-24`, `S-25`):** **~2–3 working days**, **Low–Medium risk**. Eliminates HikariCP pool exhaustion, offline round stranding/clobbering, and silent infinite form-retry loops.
- **Phase 2 — P1 security & sync fixes (`R-49`, `S-26`, `S-27`, `S-28`, `S-29` + `prod` config checklist):** **~2–3 working days**, **Low–Medium risk** (verify localhost CMMS allow-listing and live tablet TLS against `@raw/plant_ca` before rolling out `R-49`/`S-26`).
- **Phase 3 — P2 hardening & performance (`R-50`–`R-56`, `S-30`):** **~3–5 working days**, **Low risk**.
- **Phase 4 — Recommended architecture refactoring (`A-02`–`A-05`, `SA-01`, `SA-02`, `SA-04`):** **~12–18 working days** incremental, **Medium risk** (ship as small, behaviour-preserving PRs). Defer **`SA-03`** (High migration risk on live tablets) and **`A-06`** (unneeded while single-node).
- **Combined defect remediation (Phases 1–3, all `R-48`–`R-56` + `S-24`–`S-30`):** **~7–11 working days** (1.5–2 weeks).

> **Deployment reminder (already tracked under B-07, B-08, R-12, R-14 — Security / Configuration):**
> `application.properties` still ships with `app.auth.ldap.trust-self-signed=true`,
> `app.security.enforce-production-config=false`, `app.cors.allowed-origins=*`,
> `server.servlet.session.cookie.secure=false`, and `app.alarm.webhook.require-allowed-hosts=false`.
> Every production deployment must override these via the `prod` checklist in
> [deployment.md](deployment.md).

---

### R-48

**Category: Performance (also OWASP A04 / API4 availability) · Priority: P0 · Severity: High · Fix Risk: Medium (must preserve upload rollback and `deleteFileAfterCommit` safety on Local & S3) · Est. Effort: 1–1.5 d — `@Transactional` and row locks are held across 25–50 MB upload streams and S3/disk I/O.**

*Where.*
- [AttachmentService.java](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentService.java) — `upload(InputStream, ...)` (`:102–131`), `upload(byte[], ...)` (`:138–236`, `lockById` at `:166`, `storageService.store` at `:221`), `download` (`:669–680`, `storageService.exists` at `:675`), `storeVerificationFile` (`:817–861`, `readAtMost` at `:838`, `storageService.store` at `:846`), and `uploadForFormSubmission` (`:1055`).
- [ReferenceDocumentService.java](../src/main/java/com/hnp/backendofflinefirst/service/ReferenceDocumentService.java) — `openForRound`/`openForForm`/`openForSubmission`/`openForOwner` (`:180–228` → `open` `:429–435`), `upload` (`:239`), `replace` (`:264`), and `storeNew` (`:445–455`, up to 50 MB).
- [application.properties](../src/main/resources/application.properties) (`:48`) — HikariCP defaults to 10 connections.

*What.*
1. `AttachmentService.upload(InputStream, ...)` and `storeVerificationFile(...)` are annotated `@Transactional`. Reading up to 25 MB (`maxFileSizeBytes`) over a slow industrial Wi-Fi/cellular link via `AttachmentStorageService.readAtMost(content, ...)` happens **inside an open PostgreSQL transaction**, holding a HikariCP connection for the entire network transfer.
2. Inside the same transaction, `upload` acquires a `PESSIMISTIC_WRITE` row lock on `log_sheets` (`logSheetRepository.lockById`) or `form_submissions` and then calls `storageService.store(...)` — performing synchronous disk I/O or an S3 `PutObject` HTTP call while holding both the DB connection and the row lock.
3. `ReferenceDocumentService.upload` and `replace` do the same for up to 50 MB PDFs/images inside `@Transactional`.
4. `AttachmentService.download` and `ReferenceDocumentService.open*` hold a `@Transactional(readOnly = true)` connection while calling `storageService.exists(...)` / `storage.open(...)`, which in S3 mode performs a synchronous network `HeadObject` round trip.

*Why it matters.* With the default 10-connection pool (shared across web panel, mobile sync, audit async writers, and schedulers), just 10 tablets simultaneously uploading 15–20 MB videos over weak plant coverage — or a brief S3 latency spike — exhausts the entire HikariCP pool and stalls every login, sync pass, and panel request with `SQLTransientConnectionException`.

*Fix.*
1. Move `AttachmentStorageService.readAtMost`, MIME sniffing, size/duration checks, and SHA-256 hashing **outside `@Transactional`** (before starting any DB transaction).
2. Perform `storageService.store(...)` outside the DB transaction (or in a staged non-transactional step before acquiring the DB row lock via `TransactionTemplate`), and clean up the stored object on DB failure (`deleteQuietly`, with the existing sweep as backstop). Keep the DB transaction short: lock, re-check idempotency/ceiling, insert metadata, commit.
3. For `download` and `open*`, finish authorization and metadata read in a short read-only transaction, then perform `storageService.exists` / `resource` / `storage.open` **after** the transaction closes.

*Verify.* Integration test with a slow/delayed `InputStream` and a mocked/delayed storage adapter asserting that no JDBC connection is borrowed during stream read or storage I/O, and that a DB rollback/validation refusal cleans up or leaves an orphan safe for sweep without holding locks.

---

### R-49

**Category: Security (SSRF · OWASP A10 / API7) · Priority: P1 · Severity: Medium–High · Fix Risk: Medium (operational compatibility: sites using localhost CMMS adapters must list them in `allowed-hosts`) · Est. Effort: 0.5 d — Allowing loopback on outbound targets breaks the no-response-body assumption in V71 `NeedActionDelivery`.**

*Where.*
- [AlarmWebhookTargetPolicy.java](../src/main/java/com/hnp/backendofflinefirst/service/alarm/AlarmWebhookTargetPolicy.java) (`:34–57`, `:193–197`).
- [SignedWebhookPost.java](../src/main/java/com/hnp/backendofflinefirst/service/alarm/SignedWebhookPost.java) (`:105–122`).
- [OutboundDelivery.java](../src/main/java/com/hnp/backendofflinefirst/service/outbound/OutboundDelivery.java) (named `NeedActionDelivery` until V89; `:236–283` at the time).

*What.* Loopback (`127.0.0.0/8`, `::1`, `localhost`) was deliberately permitted in `AlarmWebhookTargetPolicy` on 2026-12-14 with the documented justification that *"the dispatcher still keeps no response body and follows no redirect ... so the delivery log cannot be used to read another service."* That invariant holds for V21 alarm webhooks (`keepBodyBytes = 0`), but **no longer holds for V71 `NeedActionDelivery`**:
- `NeedActionDelivery.post` passes `prepared.answerMaxBytes()` to `SignedWebhookPost.send(...)`.
- `SignedWebhookPost.send` returns both the bounded response body (`kept`, even on non-`2xx` responses) and all HTTP response headers (`response.headers()`).
- `NeedActionDelivery.read` extracts arbitrary JSON values via `externalIdPointer`, `urlPointer`, and `messagePointer` (up to 500 characters) and arbitrary HTTP response header values via `externalIdHeader`, storing them into `need_action_requests` and appending them to the maintenance need timeline visible to unit-scoped users (`GET:/maintenance-needs`).
- Because `app.alarm.webhook.allowed-hosts` defaults to empty and `require-allowed-hosts` defaults to `false`, a holder of `POST:/outbound-actions` can target localhost services (or internal services reachable only from the backend host) and exfiltrate response headers or JSON fields.

*Fix.*
1. Do not allow loopback targets when `app.alarm.webhook.allowed-hosts` is empty for `NeedActionDelivery` (require explicit allow-listing for any loopback receiver, or enable `app.alarm.webhook.require-allowed-hosts=true` in `prod`).
2. Restrict `answerMapping.externalIdHeader` to a tight allow-list (e.g., `Location` or explicit safe custom `X-*` headers) and explicitly reject sensitive headers (`Set-Cookie`, `Authorization`, `WWW-Authenticate`, `Proxy-Authenticate`).
3. On non-`2xx` responses, do not parse or store response body fields unless the target host is explicitly on `allowed-hosts`.

*Verify.* Unit/integration tests confirming loopback is rejected for `NeedActionDelivery` when `allowed-hosts` is unset, sensitive `externalIdHeader` names are rejected at button save, and non-`2xx` response bodies are not surfaced when un-allowlisted.

---

### R-50

**Category: Security (OWASP A03) · Priority: P2 · Severity: Medium · Fix Risk: Low (only affects `.docx` templates containing hidden/non-standard XML parts) · Est. Effort: 0.25–0.5 d — `WordTemplateInspector.refuseFetching` scans only `TEXT_PART` while copying all other `.docx` XML parts verbatim.**

*Where.*
- [WordPackage.java](../src/main/java/com/hnp/backendofflinefirst/printing/word/WordPackage.java) (`:46` `TEXT_PART`, `:150–167` `write()`).
- [WordTemplateInspector.java](../src/main/java/com/hnp/backendofflinefirst/printing/word/WordTemplateInspector.java) (`:40–47`, `:108–120`).

*What.* `WordTemplateInspector` checks `.rels` files across the entire archive (`file.names()`), which blocks external relationships everywhere. However, `refuseFetching` — which blocks `w:altChunk`, `w:instrText`, and `w:fldSimple` fields such as `INCLUDEPICTURE`, `INCLUDETEXT`, `DDE`, `DDEAUTO`, `LINK`, `DATABASE`, and `MACROBUTTON` (none of which require a `.rels` entry) — runs **only** on `file.textParts()` (`word/(document|header\d*|footer\d*|footnotes|endnotes)\.xml`). Other Word XML parts such as `word/comments.xml`, `word/glossary/document.xml`, or custom XML parts are never scanned and are written back byte-for-byte into every downloaded `.docx` opened on operators' and supervisors' workstations.

*Fix.*
1. Run `refuseFetching` (and `dataBinding` stripping) across **all** XML parts under `word/` (every `.xml` entry in `file.names()`), not only `textParts()`.
2. Reject or strip non-essential parts that have no role in a print template (`word/glossary/*`, `word/comments*.xml`, `customXml/*`).

*Verify.* Extend `WordPrintTest` with a crafted `.docx` placing `INCLUDEPICTURE` / `DDEAUTO` / `altChunk` inside `word/comments.xml` and `word/glossary/document.xml`, asserting `RejectedTemplateException`.

---

### R-51

**Category: Security (Access Scope · OWASP A01 / API1) · Priority: P2 · Severity: Medium · Fix Risk: Medium (behavioural compatibility: verifiers relying on cross-unit asset lookup require an explicit stage opt-in flag) · Est. Effort: 0.5 d — Verification-stage `ASSET` fields unconditionally search and resolve assets plant-wide.**

*Where.*
- [FormVerificationService.java](../src/main/java/com/hnp/backendofflinefirst/service/FormVerificationService.java) (`:739–748` `searchStageAssets`, `:810–817` `resolveChoices`).

*What.* On regular ad-hoc form fields (V56), searching all active assets across the plant (`ALL_ACTIVE`) is an explicit opt-in checkbox that defaults to off (unit-scoped). By contrast, on verification stages (V75), any stage field of type `ASSET` unconditionally calls `plantWideAssetSearch.search(...)` in `searchStageAssets` and `assetEntryRepository.findById(...)` in `resolveChoices`, returning `assetId`, `assetCode`, `assetName`, and `nfcTagId` for any active asset in the plant to a unit-scoped verifier holding only `POST:/api/form-verifications/uses`.

*Fix.*
1. Default stage `ASSET` fields to the verifier's `visibleUnitIds()` (unit-scoped hierarchy/template coverage), matching ordinary form asset fields.
2. If plant-wide search is genuinely needed for a verification stage, expose an explicit opt-in flag (`allActiveAssets: true`) on the stage field configuration (editable only by authorized form editors and audited), and enforce that flag in both `searchStageAssets` and `resolveChoices`.

*Verify.* Integration test in `FormVerificationIntegrationTest` asserting a unit-scoped verifier cannot search or resolve an asset from another unit unless the stage field explicitly opts into plant-wide search.

---

### R-52

**Category: Performance (Memory · OWASP API4) · Priority: P2 · Severity: High · Fix Risk: Low (bounded stream read + direct `SXSSFWorkbook` streaming with identical `.xlsx` output) · Est. Effort: 0.5–1 d — Unbounded `file.getBytes()` up to 50 MB in `PrintFormatWebController`, and double in-memory buffering in custom SQL report Excel export.**

*Where.*
- [PrintFormatWebController.java](../src/main/java/com/hnp/backendofflinefirst/web/printing/PrintFormatWebController.java) (`:109` `createWord`, `:119` `addVersion`, `:172` `letterhead`).
- [CustomReportWebController.java](../src/main/java/com/hnp/backendofflinefirst/web/reporting/CustomReportWebController.java) (`:83–102` `excel`).
- [ReportRunner.java](../src/main/java/com/hnp/backendofflinefirst/reporting/query/ReportRunner.java) (`:209–237` `read`).

*What.*
1. Because `spring.servlet.multipart.max-file-size` is 50 MB (required for Excel batch import), calling `file.getBytes()` / `logo.getBytes()` in `PrintFormatWebController` materializes up to 50 MB on the JVM heap **before** `PrintFormatService` checks `maxTemplateBytes` (5 MB) or `LetterheadService` checks `MAX_LOGO_BYTES` (1 MB).
2. In `CustomReportWebController.excel`, `ReportRunner.read` buffers the entire SQL result set (up to `excel.export.max-rows` = 200,000 rows or `MAX_CHARACTERS = 30_000_000` ≈ 60 MB UTF-16) into `List<Object[]>`. `CustomReportWebController.excel` then allocates a **second** `ArrayList<Object[]>` copying every row before handing it to `exportSupport.write` (`SXSSFWorkbook`). Two concurrent exports can spike heap by ~240–300 MB on a 2 GB server.

*Fix.*
1. In `PrintFormatWebController`, read uploads via `AttachmentStorageService.readAtMost(file.getInputStream(), maxBytes)` (5 MB for templates, 1 MB for letterhead logos) rather than `file.getBytes()`.
2. Add a streaming overload to `ReportRunner` that writes each `ResultSet` row directly into an `SXSSFWorkbook` consumer without materializing either `List<Object[]>`.

*Verify.* Unit tests uploading an oversized stream to `PrintFormatWebController` verifying early rejection without buffering 50 MB, and a streaming export test in `CustomReportIntegrationTest` verifying identical `.xlsx` output and truncated-row footer.

---

### R-53

**Category: Performance (N+1 queries) · Priority: P2 · Severity: Medium · Fix Risk: Low (batch reads + recursive CTE with identical visibility rules) · Est. Effort: 1–1.5 d — Per-photo full auth/scope transactions in `PrintService.load`, N+1 form-unit lookups in `FormVerificationService`, and `findAll()` in `OperationalUnitScopeService`.**

*Where.*
- [PrintService.java](../src/main/java/com/hnp/backendofflinefirst/printing/service/PrintService.java) (`:154–166` `load`).
- [FormVerificationService.java](../src/main/java/com/hnp/backendofflinefirst/service/FormVerificationService.java) (`:279–289` `profiles`, `:391–399` `inScope`).
- [OperationalUnitScopeService.java](../src/main/java/com/hnp/backendofflinefirst/service/OperationalUnitScopeService.java) (`:85–98` `expandDownward`).

*What.*
1. `PrintService.filingWord` / `roundWord` already verify record visibility once up front, yet `load(document, picture)` calls `attachments.download(picture.attachmentId())` inside the loop for up to **60 photos**. Each call opens a fresh DB transaction, queries `attachments`, re-runs `requireVisibleLogSheet` / `requireVisible`, and for unit-scoped users invokes `OperationalUnitScopeService.expandDownward` (`operationalUnitRepository.findAll()`) again — up to ~300 redundant DB queries per generated Word file.
2. `FormVerificationService.profiles` and `lookup` call `formDefinitionService.unitIds(form.getId())` inside loops over verified forms (N+1 queries).
3. `OperationalUnitScopeService.expandDownward` loads the entire `operational_units` table via `findAll()` on every unit-scoped request (already noted as a scaling item in `performance.md`, amplified sharply by #1 and #2 above).

*Fix.*
1. In `PrintService.word`, batch-load the record's `Attachment` rows once (`findByLogSheetIdOrderByUploadedAtAsc` / `findByFormSubmissionIdOrderByUploadedAtAsc`), verify membership in memory, and open bytes via `attachments.openStored(row)` (outside DB transactions per R-48).
2. Batch-fetch `form_definition_units` for all candidate form IDs in `FormVerificationService.profiles` and `lookup`.
3. Replace `expandDownward`'s `findAll()` with a recursive CTE over `operational_units` (or a small cache invalidated on unit mutations).

*Verify.* Query-count assertion in `PrintFormatIntegrationTest` confirming a 20-photo Word build issues a fixed small number of DB queries regardless of photo count, plus a query-count test in `FormVerificationIntegrationTest`.

---

### R-54

**Category: Security (Audit integrity / Resource caps · OWASP A09 / API4) · Priority: P2 · Severity: Low–Medium · Fix Risk: Low (adds session cap and retention cleanup with no normal-path impact) · Est. Effort: 0.5 d — `POST /api/sync/purges` lacks per-session rate bounds, resolves arbitrary `ownerUserId` usernames, and has no retention job.**

*Where.*
- [SyncBacklogController.java](../src/main/java/com/hnp/backendofflinefirst/controller/SyncBacklogController.java) (`:121–129`).
- [DeviceDataPurgeService.java](../src/main/java/com/hnp/backendofflinefirst/service/DeviceDataPurgeService.java) (`:56–98`).

*What.* Any authenticated operator holding `POST:/api/sync/purges` can post unlimited batches of up to 100 synthetic purge items referencing arbitrary `ownerUserId`, `logSheetId`, and `formSubmissionId` values. `DeviceDataPurgeService.record` resolves any supplied `ownerUserId` against `userRepository.findAllById` to store its username in `device_data_purges`, imposes no per-session/per-day ceiling, and has no scheduled retention cleanup job (unlike `audit_log` and `api_key_usage`), allowing unbounded table growth or log pollution.

*Fix.*
1. Enforce a per-session or per-device daily cap (e.g., 500–1,000 reported rows per 24 h) on `POST /api/sync/purges`, answering `429` beyond it.
2. Add a nightly retention job (`app.device-data-purges.retention-days`, matching `api_key_usage`) to prune old purge audit records.
3. Validate `ownerUserId` scope where applicable or label unverified owner IDs clearly as device-reported.

*Verify.* Integration test confirming excess reports from one session are bounded and old rows are pruned by the retention job.

---

### R-55

**Category: Data Loss / Sync (Concurrency & integrity) · Priority: P2 · Severity: Low–Medium · Fix Risk: Low (short row/advisory lock + idempotent `ON CONFLICT DO NOTHING`) · Est. Effort: 0.5 d — Missing lock in `AttachmentService.storeVerificationFile` and concurrent duplicate `clientId` race in `DeviceDataPurgeService.record`.**

*Where.*
- [AttachmentService.java](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentService.java) (`:817–861`).
- [DeviceDataPurgeService.java](../src/main/java/com/hnp/backendofflinefirst/service/DeviceDataPurgeService.java) (`:73–96`).

*What.*
1. Unlike `AttachmentService.upload` (which locks the owning sheet/submission), `storeVerificationFile` takes no lock on `checkId`. Under `READ COMMITTED`, concurrent `POST /api/form-verifications/files` uploads for the same `(checkId, stage, fieldKey)` can both pass `full.getAsBoolean() == false` and exceed `MAX_UNCLAIMED_PER_FIELD`.
2. In `DeviceDataPurgeService.record`, checking `findStoredClientIds(...)` followed by `purgeRepository.saveAll(rows)` races under concurrent retries with the same `clientId`, raising `DataIntegrityViolationException` instead of succeeding idempotently and pushing the tablet into a 10-minute retry backoff.

*Fix.*
1. Acquire a row lock (`findByIdForUpdate` on `FormVerificationCheck`) or transaction advisory lock on `(checkId, stage, fieldKey)` inside the short DB transaction of `storeVerificationFile`.
2. Insert purge reports via native `INSERT ... ON CONFLICT (client_id) DO NOTHING` (or lock on `jti`/advisory lock per batch).

*Verify.* Concurrency integration tests for both paths asserting the ceiling holds under parallel uploads and simultaneous duplicate purge batches both answer `204`.

---

### R-56

**Category: Performance (Memory hygiene) · Priority: P2 · Severity: Low · Fix Risk: Very Low (map eviction on key revoke/delete) · Est. Effort: <0.25 d — `IntegrationApiKeyFilter.downloadSlots` never evicts semaphores for deleted or revoked keys.**

*Where.* [IntegrationApiKeyFilter.java](../src/main/java/com/hnp/backendofflinefirst/security/IntegrationApiKeyFilter.java) (`:76–77`, `:108–118`).

*What.* `downloadSlots` maps `apiKey.getId()` to a `Semaphore` in a `ConcurrentHashMap` and never removes entries when an API key is revoked or deleted. Impact is low because API keys are created rarely, but long-lived instances accumulate stale entries over time.

*Fix.* Expose an `evict(Long apiKeyId)` method on `IntegrationApiKeyFilter` called from `ApiKeyService` on revoke/delete (or bound the map / clean up entries with full available permits).

*Verify.* Unit test confirming revoking/deleting a key removes its `downloadSlots` entry.

---

### Architecture review (2026-12-25)

**Macro verdict: sound — do not rewrite or split into microservices.** A single Spring Boot modular
monolith backed by PostgreSQL, nginx, and a unified `BlobStore` (filesystem/S3) is the right
architecture for an air-gapped industrial plant (~50–200 tablets, ~16 GB RAM / 2 cores). The core
design choices — zero JPA `@ManyToOne`/`@OneToMany` associations with `open-in-view=false`, four
isolated `SecurityFilterChain`s, DB-backed stateful JWTs with `CAP:*` capabilities, per-sheet frozen
bundles, outbox delivery for webhooks/outbound actions, and vertically sliced newer modules
(`printing/`, `reporting/`, `excuse/`, `storage/`) — should be preserved.

**Micro verdict: targeted internal refactoring is needed.** Rapid growth through V80 left the older
core layer-sliced and concentrated into large God classes, with string-based error routing and
blurred boundaries between external I/O and database transactions. The tablet half of this
architecture review is `SA-01`–`SA-04` in the
[PWA register](../../offline-first-pwa/docs/issue.md#architecture-review-2026-12-25).

#### Summary of architectural items (ordered by priority)

| Priority | Id | Category | Area | Fix Risk | Est. Effort | Title | Status |
|---|---|---|---|---|---|---|---|
| **P0** | [A-01](#a-01) | **Architecture** | Transaction / I/O boundary | **Medium** (paired with R-48) | 0.25 d (+ R-48) | Enforce strict separation between non-transactional I/O (`InputStream`, `BlobStore`, `HttpClient`) and short DB transactions | **Fixed (2026-12-26)** |
| **P1** | [A-02](#a-02) | **Architecture** | Error contract | **Medium** (`ErrorTranslator` compat) | 2–3 d | Replace string-matched exception routing (`ErrorTranslator` 1,505 LOC, `startsWith(...)`) with typed `DomainException` + `ErrorCode` | **First step fixed (2026-12-26)**; the rest in new code only |
| **P1** | [A-03](#a-03) | **Architecture** | Modularity / Maintainability | **Medium** (incremental split) | 4–6 d | Split core God classes (`FieldValidationSupport` 1,949 LOC, `LogSheetService` 1,859 LOC, `LogSheetWebController` 1,748 LOC, `AttachmentService` 1,534 LOC) | Open: when a file is next changed |
| **P2** | [A-04](#a-04) | **Architecture** | Packaging / Enforcement | **Very Low** | 0.5–1 d | Converge core packages toward feature modules (matching `printing/`, `reporting/`, `excuse/`) and add `ArchUnit` boundary tests | **Fixed (2026-12-26)**; new modules keep the pattern |
| **P2** | [A-05](#a-05) | **Architecture** | Cross-repo contract | **Very Low** | 1 d | Maintain shared JSON test fixtures and explicit wire error codes for logic duplicated in Java and TypeScript | **Fixed (2026-12-26)** |
| **P2 (Deferred)** | [A-06](#a-06) | **Architecture** | Horizontal scaling (HA) | **N/A** (deferred) | — | Documented single-instance in-memory state coupling (`SessionRegistry`, `LoginAttemptService`, `lookupWindows`, `downloadSlots`, semaphores, `@Scheduled`) | Deferred (single-node by design) |

#### A-01

**Category: Architecture · Priority: P0 · Fix Risk: Medium (must coordinate with R-48 rollback/cleanup semantics) · Est. Effort: 0.25 d (`ArchUnit` rule, paired with R-48) — Never hold `@Transactional` across request streams or `BlobStore` / S3 / HTTP I/O.**

*Where.* [AttachmentService.java](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentService.java) (`1,534 LOC`), [ReferenceDocumentService.java](../src/main/java/com/hnp/backendofflinefirst/service/ReferenceDocumentService.java) (`521 LOC`), and any future file/network service.

*Why it matters.* Directly causes [R-48](#r-48): with a 10-connection HikariCP pool, mixing `@Transactional` with multipart stream reads or S3 calls turns slow mobile Wi-Fi or storage latency into total backend connection-pool exhaustion.

*Refactor.* Standardise on a two-stage pattern across all file/network services (matching how `NeedActionDelivery` already separates lease → POST → record):
1. **Non-transactional orchestrator**: read and bound the stream (`readAtMost`), validate magic bytes / size / hash, and write bytes to `BlobStore` (or on download, stream from `BlobStore` *after* the DB read transaction closes).
2. **Short `TransactionTemplate` block**: lock target row, re-check authorization/idempotency/ceilings, persist or fetch metadata, commit. Clean up orphaned blobs on rollback via `deleteQuietly` plus the existing sweep.

*Verify.* Add an `ArchUnit` rule (see [A-04](#a-04)) forbidding `@Transactional` methods from directly invoking `BlobStore`, `AttachmentStorageService.store/exists/resource`, `ReferenceDocumentStorage.store/open`, or `java.net.http.HttpClient`.

#### A-02

**Category: Architecture · Priority: P1 · Fix Risk: Medium (must preserve `ErrorTranslator` compatibility for existing Persian messages and tests) · Est. Effort: 2–3 d incremental — Replace string-matched exception classification with typed `DomainException` + `ErrorCode`.**

*Where.* [ErrorTranslator.java](../src/main/java/com/hnp/backendofflinefirst/ui/ErrorTranslator.java) (`1,505 LOC`), [FormSubmissionService.java](../src/main/java/com/hnp/backendofflinefirst/service/FormSubmissionService.java) (`:228` `startsWith("Form submission validation")`), [FormVerificationService.java](../src/main/java/com/hnp/backendofflinefirst/service/FormVerificationService.java) (`:149+`), and controller exception handlers.

*Why it matters.* Services throw raw `IllegalArgumentException` / `IllegalStateException` with English prose sentences; callers inspect message prefixes to branch (`OUTCOME_VALIDATION_ERROR` vs `OUTCOME_IMMUTABLE`), `ErrorTranslator` maintains 1,505 lines of exact/prefix string mappings to Persian, and the PWA often has only HTTP status codes to classify refusals (contributing to [S-25](../../offline-first-pwa/docs/issue.md#s-25)). Changing wording silently breaks classification or leaks raw English.

*Refactor.* Introduce a small `DomainException(ErrorCode code, String fallbackMessage, Map<String, Object> args)` hierarchy with a stable `ErrorCode` enum serialized in `ApiErrorResponse.code`. Migrate new features first, then high-churn sync/form paths, keeping `ErrorTranslator` only as a compatibility layer for legacy exceptions.

*Verify.* Extend `EveryRefusalIsInPersianTest` so every `ErrorCode` has a registered Persian template and HTTP status mapping.

*Done (2026-12-26).* Only the branch on a sentence in `FormSubmissionService`, with a test that keeps it the last one.
`FormVerificationService` never branched on one: its messages only share a prefix.

#### A-03

**Category: Architecture · Priority: P1 · Fix Risk: Medium (large structural refactor; mitigate by extracting one service per PR) · Est. Effort: 4–6 d incremental — Break up the five largest backend God classes by responsibility.**

*Measured sizes (2026-12-25):*
- [FieldValidationSupport.java](../src/main/java/com/hnp/backendofflinefirst/domain/FieldValidationSupport.java) — **1,949 lines**
- [LogSheetService.java](../src/main/java/com/hnp/backendofflinefirst/service/LogSheetService.java) — **1,859 lines**
- [LogSheetWebController.java](../src/main/java/com/hnp/backendofflinefirst/web/LogSheetWebController.java) — **1,748 lines**
- [AttachmentService.java](../src/main/java/com/hnp/backendofflinefirst/service/AttachmentService.java) — **1,534 lines**
- [ErrorTranslator.java](../src/main/java/com/hnp/backendofflinefirst/ui/ErrorTranslator.java) — **1,505 lines**

*Why it matters.* `AttachmentService` mixes four distinct ownership models (rounds, ad-hoc forms, verification stages, void evidence) plus quarantine and storage I/O — which is why verification-stage uploads missed the locking guard (`R-55`) and transaction split (`R-48`). `LogSheetService` combines sync delivery, live progress, supervisor lifecycle transitions, and web fill in one file, making concurrency invariants harder to audit.

*Refactor (incremental, behaviour-preserving):*
1. Split `AttachmentService` into `AttachmentPolicyService` (MIME/size/quarantine/count rules), `LogSheetAttachmentService`, `FormAttachmentService`, `VerificationAttachmentService`, and a non-transactional `AttachmentDownloadService`.
2. Split `LogSheetService` into `LogSheetSyncService` (batch + progress), `LogSheetLifecycleService` (claim/assign/reassign/extend/reopen/void/approve), and `LogSheetWebFillService`.
3. Split `FieldValidationSupport` into schema builder/normalizer, answer validator, and threshold/condition evaluator.
4. Extract form-binding and view-model assembly helpers out of `LogSheetWebController` (leaving thin controller handlers).

*Verify.* Existing 3,924+ Maven tests pass unchanged after each extraction; no public endpoint or wire contract changes.

#### A-04

**Category: Architecture · Priority: P2 · Fix Risk: Very Low (test-only `ArchUnit` rules + guideline for new modules) · Est. Effort: 0.5–1 d — Follow the vertical-slice pattern (`printing/`, `reporting/`, `excuse/`) and add `ArchUnit`.**

*Measured package spread (2026-12-25):* Core packages are layer-sliced (`service/`: 149 files, `domain/`: 107, `entity/`: 94, `repository/`: 94, `web/`: 60), whereas newer modules are vertically sliced (`reporting/`: 32, `printing/`: 28, `excuse/`: 17, `storage/`: 9).

*Refactor.*
1. Place every new domain module in its own vertical package (following `printing/`, `reporting/`, `excuse/`).
2. Add an `ArchUnit` test suite beside `NoRoleCodeAuthorizationTest` and `EveryHandlerIsAuthorisedTest` enforcing:
   - Core packages never depend on optional modules (`printing`, `reporting`) beyond explicit UI hook beans.
   - `controller/` and `web/` never call `repository/` directly for mutating business logic (must go through `service/`).
   - No `@Transactional` method directly invokes `BlobStore` or outbound `HttpClient` ([A-01](#a-01)).
   - Integration DTOs (`dto/integration`) never reference JPA entities or mobile DTOs.

#### A-05

**Category: Architecture · Priority: P2 · Fix Risk: Very Low (additive contract test fixtures across both repos) · Est. Effort: 1 d — Keep Java/TypeScript duplicated rules pinned to shared fixtures.**

*Where.* Validation, severity/state-gated conditions, rate-of-change, calculation arithmetic, attachment reference extraction, and status vocabularies are implemented independently in both repositories (`FieldValidationSupport` ↔ `fieldValidation.ts`, `CalculationArithmetic` ↔ `calculation.ts`, `AttachmentReferences` ↔ `attachmentReference.ts`).

*Refactor.* Follow the `calculation-vectors.json` pattern already used for calculated fields: add shared JSON vector fixtures for field validation, state-gated severity, and attachment reference extraction so drift between server and tablet fails CI immediately.

#### A-06

**Category: Architecture · Priority: P2 (Deferred) · Fix Risk: N/A (deferred; introducing distributed state early adds operational risk without need) · Est. Effort: Deferred — Single-instance in-memory state — Hard boundary before multi-node High Availability.**

*Where.* `SessionRegistryImpl`, `WebSessionMetadataStore`, `LoginAttemptService`, `FormVerificationService.lookupWindows`, `IntegrationApiKeyFilter.downloadSlots`, `PrintService.building`, `ReportRunner.running`, and `@Scheduled` jobs (no distributed lock).

*Decision.* Deliberately single-instance today (matching `roadmap.md §19` and `R-15`); do **not** add Redis while deploying one backend node. If multi-node HA is ever required: add `ShedLock` (JDBC) for schedulers, move login throttling / session metadata / rate windows to PostgreSQL or Redis, and review single-JVM semaphores.

---

### OWASP security assessment (2026-12-25)

A code-verified assessment against **OWASP Top 10 (2021)** and **OWASP API Security Top 10 (2023)**. The mobile/MASVS counterpart is in the
[PWA register](../../offline-first-pwa/docs/issue.md#owasp-mobile--web-assessment-2026-12-25).

#### OWASP Top 10 (2021) matrix

| Category | Rating | Verified controls in code | Remaining gaps & cross-references |
|---|---|---|---|
| **A01 — Broken Access Control** | Good (minor gaps) | 3-layer enforcement (endpoint `@PreAuthorize`, unit scope, object visibility `requireVisible*`); zero role-code checks (`CAP:*` + `NoRoleCodeAuthorizationTest`); `EveryHandlerIsAuthorisedTest`; isolated `@Order(0)` `/integration/**` chain; DB-enforced view scope with SHA-256 random tokens in SQL Reports; four-eyes approval check (`selfApprovalBlocked`). | **[R-51](#r-51)** (verification-stage `ASSET` fields bypass unit scope unconditionally); **[S-24](../../offline-first-pwa/docs/issue.md#s-24)** (`mergeAssignedBundle` overwriting `assigneeUserId` on `submitted + pending` rounds). |
| **A02 — Cryptographic Failures** | Strong (pending `prod` config) | AES-256-GCM with 12-byte `SecureRandom` nonce & 128-bit tag for outbound credentials with no plaintext fallback ([OutboundSecretCipher.java](../src/main/java/com/hnp/backendofflinefirst/service/outbound/OutboundSecretCipher.java)); BCrypt (`PasswordEncoderConfig`); SHA-256 hashed API keys ([ApiKeyAuthenticator.java](../src/main/java/com/hnp/backendofflinefirst/security/ApiKeyAuthenticator.java)); HMAC-SHA256 webhook signatures; AEAD-only TLS 1.2/1.3 + HSTS in Docker nginx. | Shipped defaults in [application.properties](../src/main/resources/application.properties): `app.auth.ldap.trust-self-signed=true` (**highest risk**: disables TLS cert + hostname verification for LDAPS, exposing AD passwords to MITM), `D-02` (cleartext DB link across hosts), `D-08` (unencrypted backups). |
| **A03 — Injection** | Strong (one `.docx` gap) | Parameterized JPA/native queries everywhere; SQL Reports run under read-only DB role + `SET TRANSACTION READ ONLY` + `ReportSql` blocklist + timeout; `<script type="application/json" th:utext>` escaped via [JsonForScript.java](../src/main/java/com/hnp/backendofflinefirst/web/support/JsonForScript.java) and `FieldValidationViewHelper.writeJson`; empty-password LDAP anonymous bind blocked ([LdapAuthenticationService.java](../src/main/java/com/hnp/backendofflinefirst/security/LdapAuthenticationService.java#L166-L169)); Excel formula injection neutralized across exports; zero `Runtime.exec`/`ProcessBuilder`/`ScriptEngine`/`SpelExpressionParser`. | **[R-50](#r-50)** (`WordTemplateInspector.refuseFetching` scans only `TEXT_PART`, leaving `comments.xml`/`glossary/document.xml` unscanned for `INCLUDEPICTURE`/`DDEAUTO`/`altChunk`). |
| **A04 — Insecure Design** | Good (two gaps) | Offline-first idempotency (`clientActionId`), frozen snapshots, outbox pattern, stateless JWT carrying identity only (`uid`/`jti`, never roles/perms), no full master-data pull, request body size caps (`JsonBodySizeLimitFilter`). | **[R-48](#r-48)** (DB pool starvation via `@Transactional` around slow 25–50 MB uploads and S3 I/O); **[S-26](../../offline-first-pwa/docs/issue.md#s-26)** (any operator can change `serverUrl` on shared Android APK). |
| **A05 — Security Misconfiguration** | Moderate–Good | Strict enforced CSP on panel (`PANEL_CSP_ENFORCED`: `script-src 'self'`, `object-src 'none'`, `frame-ancestors 'none'`) and Docker nginx (`security-headers.conf`); `nosniff`, `Referrer-Policy`, `HttpOnly`, `SameSite=Lax`, `tracking-modes=cookie` (no `;jsessionid=`); hardened non-root read-only Docker container (`cap_drop: ALL`); `/actuator/**` & Swagger gated by admin authority. | Shipped permissive defaults (`enforce-production-config=false`, `cors.allowed-origins=*`, `cookie.secure=false`, `ldap.trust-self-signed=true`, `require-allowed-hosts=false` — `B-07`/`B-08`/`R-12`/`R-14`); systemd/WinSW nginx docs still lack Docker nginx's HSTS, auth rate-limit, and AEAD cipher list (`PWA roadmap §1`). |
| **A06 — Vulnerable & Outdated Components** | Acceptable | Backend on Spring Boot 4.2 / Java 25; base image pinned by digest (`1.0.2`). | PWA build toolchain advisories (`vite`, `esbuild`, `vitest`, `tar`/`sharp`) and older UI major versions (`PWA roadmap §5`). Schedule periodic dependency audits + upgrades. |
| **A07 — Identification & Authentication Failures** | Strong | Stateful JWT (`jti` + `uid` in `api_sessions`), single concurrent session per user (mobile & web), dummy-hash timing equalizer for absent and disabled users ([AppAuthenticationProvider.java](../src/main/java/com/hnp/backendofflinefirst/security/AppAuthenticationProvider.java#L173-L189)), `(username, IP)` + global per-username lockout ahead of AD bind (prevents AD lockout DoS), forced password change for shipped admin password (V50), remote device wipe on revoke (V28). | **[S-29](../../offline-first-pwa/docs/issue.md#s-29)** (`SettingsPage` can overwrite `offlineSessionLimit`); **[S-26](../../offline-first-pwa/docs/issue.md#s-26)** (APK `serverUrl` redirection); no IP rate-limit on panel `/login` when reached directly without nginx (`roadmap.md §2`). |
| **A08 — Software & Data Integrity Failures** | Strong | Zero Java native deserialization (`ObjectInputStream`) and zero polymorphic Jackson typing (`enableDefaultTyping`/`activateDefaultTyping`); HMAC-SHA256 signed outbound deliveries; SHA-256 verification and `X-Content-SHA256` on attachments; magic-byte validation on all uploads. | No Subresource Integrity (`SRI`) on nginx-served PWA chunks (`PWA roadmap §1`); APK signed with `debug` keystore (`docs/apk.md §3`, though `debuggable=false`). |
| **A09 — Security Logging & Monitoring Failures** | Very Strong | Async field-level `audit_log`, full `api_key_usage` logging (including refused/missing keys), `api_sessions` IP/UA/appVersion tracking, login-attempt tracking, raw credentials never logged (`ApiKeyAuthenticator` kept outside `LoggingAspect` + `LogSanitizer`). | **[R-54](#r-54)** (unbounded/unthrottled `POST /api/sync/purges` can pollute admin purge logs); no automated anomaly alerting on suspicious session IP shifts or `INVALID_KEY` bursts (`PWA roadmap §2`). |
| **A10 — Server-Side Request Forgery (SSRF)** | Needs fix | Redirects disabled (`Redirect.NEVER`), connect/request timeouts enforced, link-local (`169.254/16`, `fe80::/10`), multicast, and unspecified addresses blocked in `AlarmWebhookTargetPolicy`. | **[R-49](#r-49)** (loopback allowed while V71 `NeedActionDelivery` parses and stores JSON response bodies and arbitrary response headers when `allowed-hosts` is unset); residual DNS-rebinding window unless `require-allowed-hosts=true` (`R-14`). |

#### OWASP API Security Top 10 (2023) highlights

- **API1 (BOLA) & API5 (BFLA):** Strong overall; close **[R-51](#r-51)** so verification-stage asset pickers honour unit scope by default.
- **API2 (Broken Authentication) & API3 (BOPLA):** Strong; JWT carries no authority claims, DTOs separate mobile vs integration surfaces, and `FormSubmissionService`/`LogSheetService` strip client-supplied calculated values and ignore client-supplied `subjectUnitId`/severity.
- **API4 (Unrestricted Resource Consumption):** Close **[R-48](#r-48)** (HikariCP pool exhaustion during slow uploads/S3), **[R-52](#r-52)** (50 MB `file.getBytes()` in `PrintFormatWebController` + double-buffered SQL report Excel export), and **[R-54](#r-54)** (per-session cap + retention on `POST /api/sync/purges`). Keep nginx `limit_req` in front of `/integration/**` if ever exposed beyond loopback (`roadmap.md §2`).
- **API7 (SSRF):** Close **[R-49](#r-49)** and enforce `app.alarm.webhook.require-allowed-hosts=true` in `prod`.
- **API8 (Security Misconfiguration):** Enforce `prod` profile hardening (`APP_SECURITY_ENFORCE_PRODUCTION_CONFIG=true`, pinned LDAPS truststore, restricted CORS, `Secure` session cookie behind TLS).

#### Recommended OWASP remediation sequence

1. **Immediate (P0/P1):** Fix **[R-48](#r-48)**, **[R-49](#r-49)**, **[S-24](../../offline-first-pwa/docs/issue.md#s-24)**, **[S-25](../../offline-first-pwa/docs/issue.md#s-25)**, **[S-26](../../offline-first-pwa/docs/issue.md#s-26)**, and **[S-29](../../offline-first-pwa/docs/issue.md#s-29)**.
2. **Hardening (P2):** Fix **[R-50](#r-50)**, **[R-51](#r-51)**, **[R-52](#r-52)**, **[R-54](#r-54)**, and **[R-55](#r-55)**.
3. **Production gate:** Enable `APP_SECURITY_ENFORCE_PRODUCTION_CONFIG=true`, switch LDAPS from `trust-self-signed=true` to a pinned `app.auth.ldap.truststore`, set `APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS=true` with explicit `allowed-hosts`, restrict `APP_CORS_ALLOWED_ORIGINS`, serve the panel over HTTPS with `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`, and apply nginx `limit_req` to panel `/login` and `/integration/**` if proxied.

---

## December 26 review (V81, V82 and follow-up)

A read-only code audit of commits `5755cc5`, `4d020b5`, and `9b31dc0` (backend) plus `ab87102`,
`0a4e184`, and `a9785d5` (PWA), verifying the December 25 fixes (`R-48`–`R-60`, `A-01`, `A-04`,
`A-05`, `S-24`–`S-31`, `SA-01`, `SA-04`) and auditing the newly added **V81 tablet clock reports**,
**V82 one-time sign-in code (OTP)**, and panel password-log masking.

**All seven items were checked against the code and fixed on 2026-12-27**, no migration. Every one was real; three were not quite as written, and
each says so under *Resolution*. The follow-up found one more, [S-35](../../offline-first-pwa/docs/issue.md#s-35), fixed the same day.

The tablet half is S-32 to S-34 in the
[PWA register](../../offline-first-pwa/docs/issue.md#december-26-review-v81-v82-and-follow-up).

### Summary (ordered by priority)

| Priority | Id | Category | Severity | Fix Risk | Est. Effort | Title | Status |
|---|---|---|---|---|---|---|---|
| **P2** | [R-61](#r-61) | **Security** | Low–Medium | **Very Low** | <0.25 d | `AuthApiController.resendCode` does not re-check device revocation while device enrollment is enforced | **Fixed 2026-12-27** |
| **P2** | [R-62](#r-62) | **Security** | Low | **Very Low** | <0.25 d | `OtpSignIn.resend` only restores `waiting.challenge` on `OtpSignInException`, not on unexpected `RuntimeException` | **Fixed 2026-12-27** |
| **P2** | [R-63](#r-63) | **Security** | Low | **Very Low** | <0.25 d | `docs/sign-in-code.md` incorrectly states private and loopback hosts are refused when `APP_ALARM_WEBHOOK_ALLOWED_HOSTS` is unset | **Fixed 2026-12-27** |
| **P2** | [R-64](#r-64) | **Data Loss / Sync** | Low | **Very Low** | <0.25 d | `OtpContact.maskEmail` assumes `'@'` is present, and `ErrorTranslator` lacks a constraint mapping for `ux_users_email_lower` | **Fixed 2026-12-27** |

### Classification by category (both repositories — December 26 follow-up)

| Category | Backend items | PWA / APK items | Highest priority | Overall fix risk |
|---|---|---|---|---|
| **Security** | [R-61](#r-61) (P2, Very Low), [R-62](#r-62) (P2, Very Low), [R-63](#r-63) (P2, Very Low) | [S-32](../../offline-first-pwa/docs/issue.md#s-32) (P1, Very Low), [S-34](../../offline-first-pwa/docs/issue.md#s-34) (P2, Very Low) | **P1** | **Very Low** (localized fixes + doc alignment) |
| **Data Loss / Sync** | [R-64](#r-64) (P2, Very Low) | [S-33](../../offline-first-pwa/docs/issue.md#s-33) (P2, Very Low) | **P2** | **Very Low** (uses existing `stopsThePass` + defensive guards) |

### Effort and risk summary (both repositories)

- **All December 26 follow-up items (`R-61`–`R-64`, `S-32`–`S-34`):** **~0.5–1 working day total**, **Very Low risk**.
- **Previously recorded items intentionally still open:** APK system-CA pinning ([S-26](../../offline-first-pwa/docs/issue.md#s-26), requires rebuild and live tablet TLS verification), opportunistic God-class splits ([A-03](#a-03), [SA-02](../../offline-first-pwa/docs/issue.md#sa-02)), deferred Dexie store split ([SA-03](../../offline-first-pwa/docs/issue.md#sa-03)), and single-node HA state ([A-06](#a-06)). Production deployment settings (`APP_SECURITY_ENFORCE_PRODUCTION_CONFIG=true`, pinned LDAPS truststore, `APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS=true`, `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`) remain an installation-time checklist gate.

---

### R-61

**Category: Security (OTP / Device enrollment · OWASP A07) · Priority: P2 · Severity: Low–Medium · Fix Risk: Very Low (reuses existing device-active check before dispatch) · Est. Effort: <0.25 d — `AuthApiController.resendCode` does not re-check device revocation while device enrollment is enforced.**

*Where.*
- [AuthApiController.java](../src/main/java/com/hnp/backendofflinefirst/controller/AuthApiController.java) — `signInWithCode` (`:119–130`), `resendCode` (`:133–141`).
- [DeviceEnrollmentService.java](../src/main/java/com/hnp/backendofflinefirst/service/DeviceEnrollmentService.java).

*What.* When device enrollment is enabled, `POST /api/auth/login` verifies the tablet's signed proof and stamps `deviceId` onto the `OtpChallenge`, and `POST /api/auth/otp` refuses login if that device was revoked meanwhile (inside `apiSessionService.register`). However, `POST /api/auth/otp/resend` only checks `activeUser(waiting)` and never verifies that `waiting.deviceId()` is still enrolled and unrevoked (nor whether `waiting.deviceId() == null` when enrollment was switched on after the challenge started).

*Why it matters.* A tablet revoked immediately after passing the password step can still trigger another outbound SMS/e-mail OTP message during the remaining 2-minute challenge window (impact is bounded by the 2-minute lifetime and `MAX_PER_HOUR = 10`, and it still cannot obtain a JWT).

*Fix.* In `AuthApiController.resendCode`, when `deviceEnrollmentService.isEnabled()`, require `waiting.deviceId() != null` and verify the device is still active/approved (or end the challenge / return `deviceError` if revoked) before calling `otpSignIn.resend(...)`.

*Verify.* Integration test in the OTP auth suite revoking the enrolled device after `/api/auth/login` returns `202` and asserting `POST /api/auth/otp/resend` is refused without invoking `OtpSender`.

*Resolution (2026-12-27).* `resendCode` asks `DeviceEnrollmentService.mayStillSignIn(deviceId)` before anything is sent: the device is still approved, or none was named and none is required. The answer is `OTP_ENDED`, not the device error: the code step of an installed app shows a device error as a sentence and stays there, while `OTP_ENDED` takes it back to the password, where the device's state is reported with its remedy. Tests: `OtpSignInIntegrationTest.aDeviceRevokedAfterThePasswordGetsNoOtherCode`, `aSignInWithoutADeviceGetsNoOtherCodeOnceDevicesAreRequired`.

---

### R-62

**Category: Security / Reliability (OTP state consistency) · Priority: P2 · Severity: Low · Fix Risk: Very Low (widens rollback guard in `OtpSignIn.resend`) · Est. Effort: <0.25 d — `OtpSignIn.resend` only restores `waiting.challenge` on `OtpSignInException`, not on unexpected `RuntimeException`.**

*Where.* [OtpSignIn.java](../src/main/java/com/hnp/backendofflinefirst/otp/service/OtpSignIn.java) (`:90–125` `resend`).

*What.* Before calling `sendOrGiveBack(user, otpCode, slot)` outside the monitor, `resend` provisionally overwrites `waiting.challenge = renewed(before)` so a concurrent resend tap sees `TOO_SOON` and the challenge does not expire mid-flight. The rollback block catches only `OtpSignInException`. If `sendOrGiveBack` throws a non-`OtpSignInException` `RuntimeException` (for example `IllegalStateException("Could not write a one-time code message")` from `OtpSender.body`), `waiting.challenge` is never restored to `before`, leaving `resendAt` pushed forward by 60 seconds and `expiresAt` extended even though no code was sent.

*Fix.* Restore `waiting.challenge = before` on any `RuntimeException` (or track a `boolean sent` flag and restore in a `finally` block whenever `!sent`).

*Verify.* Unit test in `OtpSignInTest` throwing `IllegalStateException` from the sender during `resend`, asserting `waiting.challenge` (`resendAt` and `expiresAt`) reverts to `before`.

*Resolution (2026-12-27).* The rollback catches `RuntimeException`. The effect was a minute's needless wait; no code was exposed and the hourly count was already given back. Test: `OtpSignInTest.aResendThatFailsUnexpectedlyLeavesTheSignInAsItWas`.

---

### R-63

**Category: Security / Documentation (SSRF policy accuracy · OWASP A10) · Priority: P2 · Severity: Low · Fix Risk: Very Low (documentation correction only) · Est. Effort: <0.25 d — `docs/sign-in-code.md` incorrectly states private and loopback hosts are refused when `APP_ALARM_WEBHOOK_ALLOWED_HOSTS` is unset.**

*Where.*
- [sign-in-code.md](sign-in-code.md) (`:83–84`).
- [AlarmWebhookTargetPolicy.java](../src/main/java/com/hnp/backendofflinefirst/service/alarm/AlarmWebhookTargetPolicy.java) (`:20–33`, `:193–204`).

*What.* `docs/sign-in-code.md` ends with: *"The address follows the rules of an alarm webhook (alarms.md): `APP_ALARM_WEBHOOK_ALLOWED_HOSTS`, when set, names every host allowed, and without it a private or loopback address is refused."* In the code, `AlarmWebhookTargetPolicy.isNeverAReceiver` deliberately allows both private network ranges (`10/8`, `192.168/16`, `172.16/12`) and loopback (`127.0.0.0/8`, `::1`, `localhost`) when `allowed-hosts` is empty, refusing only link-local (`169.254/16`, `fe80::/10`), unspecified (`0.0.0.0`, `::`), and multicast addresses (decision of 2026-12-14).

*Why it matters.* Operators reading `sign-in-code.md` could assume loopback and internal LAN hosts are blocked by default without setting `APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS=true` and `APP_ALARM_WEBHOOK_ALLOWED_HOSTS`.

*Fix.* Update line 84 of `docs/sign-in-code.md` to state accurately that without `APP_ALARM_WEBHOOK_ALLOWED_HOSTS`, only link-local, unspecified, and multicast addresses are refused (while private LAN and loopback hosts are permitted unless `APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS=true` / an allow-list is configured).

*Verify.* Documentation review against `AlarmWebhookTargetPolicy.java` and `docs/alarms.md`.

*Resolution (2026-12-27).* The sentence is corrected. The code is unchanged on purpose: refusing private addresses would cut off a message gateway on the plant's own network.

---

### R-64

**Category: Data Loss / Sync (Defensive validation & error translation) · Priority: P2 · Severity: Low · Fix Risk: Very Low (additive null/bounds guard and constraint message) · Est. Effort: <0.25 d — `OtpContact.maskEmail` assumes `'@'` is present, and `ErrorTranslator` lacks a constraint mapping for `ux_users_email_lower`.**

*Where.*
- [OtpContact.java](../src/main/java/com/hnp/backendofflinefirst/otp/domain/OtpContact.java) (`:25–28` `maskEmail`).
- [ErrorTranslator.java](../src/main/java/com/hnp/backendofflinefirst/ui/ErrorTranslator.java) (`:1456–1470` `constraintSpecificMessage`).
- [V82__sign_in_code.sql](../src/main/resources/db/migration/V82__sign_in_code.sql) (`:19` `ux_users_email_lower`).

*What.*
1. `OtpContact.maskEmail(String email)` computes `int at = email.lastIndexOf('@')` and unconditionally calls `email.charAt(0) + "•••" + email.substring(at)`. While `UserService.applySignInCode` validates e-mail syntax on panel writes, any blank or malformed value inserted outside the panel (legacy import or manual SQL) makes `at <= 0`, causing `StringIndexOutOfBoundsException` during login and blocking sign-in with 500.
2. `ErrorTranslator.constraintSpecificMessage` maps every other user unique index (`ux_users_personnel_code_lower`, `ux_users_national_code`, `ux_users_phone_number`, `ux_users_nfc_tag_id_lower`) to its specific Persian message, but omits `ux_users_email_lower` (added in V82). Under a concurrent duplicate-email race, users receive the generic duplicate error instead of «ایمیل تکراری است (بدون توجه به حروف بزرگ/کوچک).».

*Fix.*
1. In `OtpContact.maskEmail`, return `"•••"` (or `null`) if `email.isBlank()` or `at <= 0`.
2. Add a `detail.contains("ux_users_email_lower")` branch in `ErrorTranslator.constraintSpecificMessage`.

*Verify.* Unit tests in `OtpContactTest` (malformed/blank email) and `ErrorTranslatorTest` (`ux_users_email_lower`).

*Resolution (2026-12-27).* Both guards added. One cause named above does not exist: the Excel import goes through `UserService.applySignInCode` like the panel, and the column is new in V82, so only SQL by hand can store such an address. The specific message was missing only for two administrators saving at once; the ordinary duplicate already had its own. Tests: `OtpMessageTest.theContactIsShownWithoutItsMiddle`, `ErrorTranslatorTest.translatesUniqueEmailConstraintViolation`.

## December 27 review before production

A read of the whole data path of both repositories, with a live disconnect test and an upgrade rehearsal. What was
run and the five findings on the tablet, one of them serious, are in the
[PWA register](../../offline-first-pwa/docs/issue.md#december-27-review-before-production-data-loss-corruption-and-sync)
(S-36 to S-40). The server had one, below. No migration.

| Priority | Id | Category | Severity | Title | Status |
|---|---|---|---|---|---|
| **P1** | [R-65](#r-65) | **Data Loss / Sync** | Medium | A passing storage fault answers a progress push `ERROR`, and late readings are not sent again | **Fixed 2026-12-27** |

### R-65

**A passing storage fault answers a progress push `ERROR`, and late readings are not sent again.**

*What.* `saveProgressOneIsolated` answered `ERROR` for every exception. The submit batch has answered `RETRY_LATER` for a
transient one since R-05. For an open round it made no difference, because its progress is sent again anyway. The readings
of an expired round are sent once per edit whatever the answer is, so a deadlock or a dropped connection was the
last the server heard of them. The javadoc of `keepLateProgress` said the losing push of a race is retried; it was
not.

*Fix.* `RETRY_LATER` when `isRetryableStorageFailure` says so, and for the unique-index collision of two first late pushes.
The tablet's half is [S-38](../../offline-first-pwa/docs/issue.md#s-38). An older app treats the new word as a refusal, as it treated `ERROR`.

*Tests.* `LogSheetServiceTest.aPassingFaultOnAProgressPushIsAnsweredWithSendItAgain`.

## December 30 review of offline data integrity and delivery

**Status.** All 16 entries below are open. This review records findings and proposed work only.
The shared table keeps the original review numbers and orders the work by priority. P0 covers
possible loss or misattribution of work, P1 delivery and recovery, P2 local history and compatibility,
and P3 performance and capacity planning. The documentation correction can proceed independently. Each issue has one
detailed entry in its owning repository. Follow the ID to that entry.

**Scope and evidence.** Backend `3289618` and tablet `4877d9e` on `feat/cbm-log-sheet-parameter-rules`.
The backend ran 4,236 tests with Testcontainers PostgreSQL, all passing. The PWA ran 2,337 passing
tests with 20 skipped, including cases requiring server captures. Additional temporary tests used
synthetic records, fake IndexedDB and controlled ordering or simulated responses. They verified
the states described below and were removed. The proposed regression cases remain to be added.
The review did not use production records, a physical tablet, a live outage or a database restore.
An observed local state alone does not establish a production incident. Line numbers refer to
the reviewed revisions. Tablet paths are relative to the PWA root. Backend Java paths start under
`src/main/java/com/hnp/backendofflinefirst/`.

**All sixteen were fixed on 2026-12-31**, the deferred ones included. Each entry below starts with what was done. The live test of that day
found four more, which are fixed too: [S-53](../../offline-first-pwa/docs/issue.md#s-53), [S-54](../../offline-first-pwa/docs/issue.md#s-54), [R-71](#r-71) and [R-72](#r-72).

| Priority | Review item | ID | Finding | Evidence or reason for deferral |
|---|---:|---|---|---|
| P0 | 1 | [S-42](../../offline-first-pwa/docs/issue.md#s-42) | An offline draft edit can silently overwrite another edit | Reproduced |
| P0 | 2 | [S-43](../../offline-first-pwa/docs/issue.md#s-43) | A draft can be saved while queued for deletion | Reproduced through queue state |
| P0 | 3 | [S-44](../../offline-first-pwa/docs/issue.md#s-44) | Correcting a refused final removes its protection against history refresh | Reproduced |
| P0 | 4 | [S-45](../../offline-first-pwa/docs/issue.md#s-45) | Missing author metadata weakens shared-tablet attribution | Conditional, local selection verified |
| P0 | 5 | [S-46](../../offline-first-pwa/docs/issue.md#s-46) | Finalization can overwrite a newer local save | Reproduced |
| P1 | 6 | [S-47](../../offline-first-pwa/docs/issue.md#s-47) | History can advance past an unapplied server change | Merge reproduced |
| P1 | 11 | [R-66](#r-66) | Restoring an older server backup can stall the form history cursor | Restore scenario, code review |
| P2 | 9 | [S-50](../../offline-first-pwa/docs/issue.md#s-50) | A recently delivered form can age out locally too soon | Eligibility reproduced |
| P2 | 10 | [R-67](#r-67) | Deleting a mirrored draft leaves stale copies on other devices | Code review |
| P2 | 12 | [S-51](../../offline-first-pwa/docs/issue.md#s-51) | Older rounds can use the current asset class instead of the issued class | Legacy path, code review |
| P3 | 7 | [S-48](../../offline-first-pwa/docs/issue.md#s-48) | Progress has no request splitting | **Deferred.** At most 10 sheets count against the default 500-item cap. The 500 assets are nested inside them. |
| P3 | 8 | [S-49](../../offline-first-pwa/docs/issue.md#s-49) | A reduced server batch cap can stall final delivery | **Deferred.** The tablet splits requests at 20 items, well below the default server cap of 500. Forms go separately. |
| P3 | 13 | [S-52](../../offline-first-pwa/docs/issue.md#s-52) | Repeated full row reads for the pending badge | **Deferred.** With 10 sheets and 10 forms, median counts took under 9 ms in the [site workload test](#site-workload-test-for-s-52). |
| P3 | 14 | [R-68](#r-68) | Inbox cost grows with every assigned bundle | Known cost |
| P3 | 15 | [R-69](#r-69) | A paginated operational-unit page reads the entire user directory | Code review |
| Docs | 16 | [R-70](#r-70) | The README describes a request-wide transaction for mobile batch submission | Verified against code |

### Site workload test for S-52

**Superseded 2026-12-31:** all three are fixed. The measurement below stands.

**Decision at the time.** Keep [S-48](../../offline-first-pwa/docs/issue.md#s-48), [S-49](../../offline-first-pwa/docs/issue.md#s-49) and [S-52](../../offline-first-pwa/docs/issue.md#s-52) open at P3 and defer implementation.
The site expects at most 10 log sheets with 50 assets each and 10 independent forms per tablet at reconnect.
These are workload estimates. The batch comparison uses repository defaults, without verifying live settings.
Revisit S-48 and S-49 if queue sizes or configured limits change, or if requests repeatedly exceed size or time limits.

**Method.** A temporary Vitest test ran the PWA's `countOwnWork` in Node with fake IndexedDB, one operator with
form submission permission, 10 numeric readings per asset and 10 answers per form. No attachments were included.
Each scenario used one warm-up followed by 20 timed calls. For the write scenarios, the test updated one sheet's
`updatedAt` before each call, outside the timer. The counter returned 20 waiting items before delivery and zero
after delivery. The extra history consisted of 100 delivered sheets and 100 delivered forms in addition to the
20 waiting items.

| Stored workload | Before each count | Median (ms) | 95th percentile (ms) | Sheet reading-hook calls per count |
|---|---|---:|---:|---:|
| 10 sheets and 10 forms waiting | No change | 5.83 | 8.69 | 20 |
| 10 sheets and 10 forms waiting | One write | 8.75 | 12.23 | 40 |
| 10 sheets and 10 forms delivered | No change | 4.70 | 8.68 | 20 |
| 10 sheets and 10 forms delivered | One write | 8.41 | 9.50 | 40 |
| Waiting items plus extra history | No change | 43.96 | 57.27 | 220 |
| Waiting items plus extra history | One write | 89.71 | 104.77 | 440 |

**Interpretation.** Dexie reading hooks count materialized sheet rows. Timings cover only local counting.
The badge refreshes every 15 seconds and on sync events. At the expected volume the repeated reads do not
justify a change now. More retained history increased the cost substantially. The default retention window for
delivered work is 24 hours (`src/services/sync/deviceRetention.ts` in the PWA). Check actual stored counts,
including previous shifts, if retention changes or operators notice lag. Reassess on a physical tablet with
representative attachments before drawing conclusions about Android responsiveness or end-to-end sync time.

### R-66

**Restoring an older server backup can stall the form history cursor.**

*Fixed 2026-12-31 • P1 • Review item 11 • medium, conditional code review.*

**Fixed.** A position belongs to one life of the database. `database_life()` (V85) changes when a dump is restored, on a point-in-time recovery
and on another cluster. The page carries it as `generation`; a tablet with a position from another life gets 409 `HISTORY_RESYNC`, reads the feed again
over its retention window and asks `GET /api/form-submissions/held` about the copies the feed did not name. A filing the server no longer
has **stays on the tablet**, is not sent by itself, and its author may make a new draft of it. A failed refresh is said on the form list.
Tests: `FormHistoryFeedIntegrationTest`, PWA `formHistoryResync.test.ts`; live, with a real `pg_dump` and restore.

**Evidence.** Backend `service/FormHistoryService.java:17–28`, tablet `src/services/sync/formHistorySync.ts:22–63`.
With a saved position of 120 and a restored head of 90, the server rejects the request. The client logs the failure
and keeps the same checkpoint. When the counter eventually reaches 120, new records that reused earlier positions
can still be missed. This applies when the device retains its local checkpoint after a rollback. A restore was not
performed.

**Fix and regression.** Pair checkpoints with a restore generation and introduce a dedicated resync response.
Reconcile a bounded history window and open drafts without wiping queued edits. Test a lower head and reused
positions.

**Recovery test.** On an isolated database, establish a checkpoint, restore an earlier backup and reconnect with
the saved device database untouched. Check both the lower-head case and the case where the head has already caught
up. A counter comparison alone misses the latter. Verify new, changed and removed records, an interrupted rescan
and a second reconnect. Keep locally queued finals and their original action IDs throughout. Surface a history
refresh failure separately from the success of other inbox work.

### R-67

**Deleting a mirrored draft leaves stale copies on other devices.**

*Fixed 2026-12-31 • P2 • Review item 10 • medium, code review.*

**Fixed.** V85 writes one row in `form_submission_removals` for every deleted filing, from a trigger, at the next position of its author's feed.
The page returns them as `removed`. A tablet deletes a clean copy; a copy with unsent answers, a waiting file or typed text is kept as «روی سرور
نیست». Both the server's id and the tablet's key must match, because ids are used again after a restore. Tests: `FormHistoryFeedIntegrationTest`, PWA `formHistoryResync.test.ts`; live.

**Evidence.** Backend `service/FormSubmissionService.java:128–160`,
`repository/FormSubmissionRepository.java:13–24`, `db/migration/V37__form_history_cursor.sql`. Tablet
`src/services/sync/formHistorySync.ts:37–60,66–94`. Discard physically deletes the row. The history trigger runs on
insert and update only, and the query lists surviving rows. A second device that previously mirrored this draft
receives no removal event through this feed. A later write referencing the old server ID may fail. This does not
imply the server silently accepts a duplicate.

**Fix and regression.** Publish a deletion event with the author's ordered history position. Remove a clean local
mirror only. Preserve unsent edits and files for review. Test two successive device sessions, including a device
offline during discard.

**Acceptance.** Have the same author sync a clean draft on device A and then discard it on device B. Refresh A
twice after reconnect and verify the clean copy disappears. Repeat with an unsent local change and a pending photo
on A. Retain the local work for explicit reconciliation. Ensure removal events are scoped to the author, survive
paging and repeated delivery, and cannot delete a recreated filing with a different server ID.

### R-68

**Inbox cost grows with every assigned bundle.**

*Fixed 2026-12-31 • P3 • Review item 14 • known design cost, code review.*

**Fixed.** **The transfer, not the work on the server.** The tablet says which rounds it holds (`X-Held-Bundles`) and an unchanged round comes back as
its id. The version is a digest of the whole round, so a permission taken away is a change too. Measured: 20 rounds, 1,005 KB before and 4 KB after; the
448 queries and about 2 seconds are the same ([performance.md](performance.md#inbox-r68)). Tests: `InboxCostIntegrationTest`, PWA `pullInbox.test.ts`.

**Evidence.** Backend `controller/LogSheetController.java:55–68`,
`service/LogSheetBundleService.java:119–132,270–316`, `docs/roadmap.md` section 3. Every pull builds full bundles
for all compatible assigned sheets. The PWA pulls on specified events rather than every timer tick. Full data is
needed for offline use.

**Recommendation.** Measure query count, response bytes, memory and latency during simultaneous reconnects.
Consider a version per bundle and reuse verified local copies. Keep a complete first download and explicit
assignment removals.

**Measurement plan.** Compare first login, a second unchanged pull, a single updated round and reconnects after an
outage. Record query counts, bytes and p95 latency by number of assigned sheets and entries. Include a reassignment
and a change to issued documents or permissions. A cached response must never retain work outside the current
scope. This is a follow-up to the known cost in [roadmap section 3](roadmap.md), without a demonstrated capacity
threshold.

### R-69

**A paginated operational-unit page reads the entire user directory.**

*Fixed 2026-12-31 • P3 • Review item 15 • code review.*

**Fixed.** The page reads the names of the people it shows and nobody else. The dialog searches on the server
(`GET /operational-units/options/users`), and people already chosen stay, active or not. The page is 47 KB and 9 queries before and after 5,000 more
users. Tests: `OperationalUnitsPagePeopleIntegrationTest`, `user-picker.test.cjs`.

**Evidence.** Backend `web/OperationalUnitWebController.java:61–100`, `service/UserService.java:92–94`,
`templates/operational-units.html:256`. Unit records are paginated but the controller still loads all users and
builds a picker with the entire directory. This is a query and payload cost. It does not establish that full user
entities are rendered in the browser.

**Recommendation.** Project the IDs and display names referenced on the page. Use a scoped remote picker for
changes and test the edit flow with thousands of users.

**Measurement plan.** With page size and unit memberships fixed, grow the user directory from hundreds to
thousands. Compare database rows loaded, serialized picker size and time to first interaction. Confirm search,
inactive existing members, primary supervisor selection, validation errors and saving unchanged memberships. Keep
labels for selected people even if they are outside the first search page.

### R-70

**The README describes a request-wide transaction for mobile batch submission.**

*Fixed 2026-12-31 • Docs • Review item 16 • documentation mismatch, verified.*

**Fixed.** Both README passages and AGENTS.md now say one transaction per item. `SubmitBatchIsolationIntegrationTest` holds it: a failure in the middle
item leaves its neighbours stored, and a replay with the same keys adds nothing.

**Evidence.** Backend `README.md:2502` and the “Mobile sync batch cap” paragraph of `AGENTS.md:102` say the array
is processed in one database transaction per request. The same README at line 2396 says one transaction per item.
The latter agrees with `docs/performance.md:793–805` and `service/LogSheetService.java:159–202,239–251`. Progress
follows the same pattern at lines 219–228 and 684–694.

**How it happens.** The HTTP handler waits for processing to finish. The service checks the item count before the
loop. Each accepted-size request runs its items in order. With no surrounding transaction on the normal HTTP path,
each call through the `REQUIRED` transaction template commits or rolls back separately. A failure during item B can
leave A committed and allow C to commit. A connection lost before the response leaves the client uncertain about
all three. The wording can lead support staff to assume a complete rollback and request new submissions or issue
new delivery keys.

**Proposed replacement.** “`POST /api/log-sheets/batch` is synchronous. The service rejects a request above
`app.sync.batch-max-items` (default 500) with HTTP 400 before processing any item. Within the limit, each item has
its own transaction on the normal HTTP path. A request can partially succeed. Reconcile results by item. After a
lost response, retry unchanged items with their original action IDs.”

**Acceptance.** Align both README passages and the agent guide with the implementation and the performance
reference. Keep synchronous processing distinct from atomicity. Verify an oversized request processes zero items, a
middle-item storage failure preserves the two successful neighbors, and a replay with the same keys leaves one
accepted result per successful action. Run the integration case without an enclosing test transaction so the commit
boundaries are observable. This entry records the discrepancy only.

### R-71

**A draft from a second tablet was refused because 10.0 had become 10.**

*Fixed 2026-12-31 • P1 • found by the live test.*

A tablet that received a filing from the history feed sends the form's definition back as evidence, without the version's id. The server compared it with
`equals`. JavaScript writes `10.0` as `10`, and an old definition has no order or version, so the save was refused with «تعریف اصلی فرم قدیمی قابل تأیید
نیست» and could never be delivered. `FieldDefinitionSnapshot.sameAsCopy` compares numbers by value and ignores an order or version the server's own copy does
not have. Everything else must still be equal. Tests: `FieldDefinitionSnapshotCopyTest`.

### R-72

**After a restored backup, a queued round could be delivered into a different round.**

*Fixed 2026-12-31 • P1 • found while fixing R-66.*

A restored database gives out again the ids it gave after the backup. A tablet still holding round 4,512 of the lost day would send its readings to the new
round 4,512. The same holds for users and assets. The first start on a restored database now moves every id counter by 100,000
(`skip_ids_after_restore()`, `RestoredDatabaseGuard`), before the server answers anybody, and says so in the log. **Limits:** a dump taken before V85 does not
carry its own mark and is not recognised, and a copy of the data directory is not either; [backup.md](backup.md#ids-after-restore) has the manual step. Tests:
`RestoredDatabaseIntegrationTest`; live, with a real restore.

### Verification of 2026-12-31

Backend: 4,264 tests, no failure, and the 18 files of `src/test/js`. PWA: 2,425 tests passed and 48 skipped, because they need a running server or its captures; of those, the 28 live
scenarios were run on their own against a server and its PostgreSQL, and passed, on a new database and (27 of them, before the last one was added) after a real backup, restore and
restart. **Not done:** the APK on a physical tablet, a real camera and microphone at the new quality levels, and an upgrade of a copy of the production database.

---

## V89 review for the first tablet rollout

**Decision on 2026-12-31.** No tablets are in production. All receive the current build on first install.
Plan for **at most 20 completed records offline per tablet in total**, including both forms and log sheets,
then a sync of the whole backlog. The earlier estimate of up to 50 assets per round still applies.
Twenty rounds could therefore carry 1,000 asset entries. A form travels through its own draft and final
requests. The round queue groups at most 20 sheets and targets 8 MiB per chunk
(`src/services/sync/submitChunks.ts`). The backend default of 500 counts sheets per batch.
Keep those limits. Measure file uploads, payload bytes and simultaneous reconnects separately.

**Scope.** Backend `739dc24` (V85–V89) and PWA `79548ee`. The table preserves the original review
numbers in revised priority order. The API row records the separate integration concern. Follow each ID
to its owning repository. These entries describe open risks and proposed checks. The verification above
belongs to the earlier fixes. The evidence here comes from code review and isolated Node simulations
with synthetic data and mocked dependencies. Live PostgreSQL, actual network failures, production
settings and physical tablets remain unverified for this review.

**P1** covers correctness before rollout or before enabling the affected integration. **P2** covers
follow-up work with a recovery path or a narrower trigger. **P3** records deferred work and its
reassessment trigger. A single record can race with a refresh, expose a secret or trigger a duplicate.
The queue cap reduces volume-related risk. The clean install removes the immediate mixed-version case.

**Fixed on 2027-01-02:** R-73 to R-78 and S-55 to S-59 (backend V90); R-79 to R-84, S-60 and S-61 (backend V91), and S-62, found in the check after them. Each entry says how.
The original cases are closed. The [V91 follow-up](#v91-follow-up-review-of-2027-01-02) tracks additional recovery and paging cases.

| Priority | Original | ID | Finding | Reason for this priority |
|---|---:|---|---|---|
| P1 | 1 | [S-55](../../offline-first-pwa/docs/issue.md#s-55) | A late inbox response can undo a saved reading | One asset suffices. The simulated final payload reverted from 82 to 65. |
| P1 | 5 | [R-73](#r-73) | An obsolete status request can still change an asset | One supervisor decision can leave the wrong request eligible. |
| P1 | 2 | [R-74](#r-74) | A queued request can reach a different destination with retained credentials | Before enabling outbound delivery. One queued request can expose data. |
| P1 | 3 | [S-56](../../offline-first-pwa/docs/issue.md#s-56) | A lost response followed by a restart can duplicate a work order | Before enabling tablet buttons. A restart lost the request ID in simulation. |
| P1 | 8 | [R-75](#r-75) | Resending a disabled button can skip its role restriction | Before enabling panel resends. Disabling a button can broaden access. |
| P1 | new | [S-61](../../offline-first-pwa/docs/issue.md#s-61) | A restored server empties the delivered rounds a tablet still shows | Fixed 2027-01-02. |
| P3 | new | [S-62](../../offline-first-pwa/docs/issue.md#s-62) | The clean-up of old files could drop the bytes of one just queued again | Found and fixed 2027-01-02. |
| P2 | 6 | [S-57](../../offline-first-pwa/docs/issue.md#s-57) | A draft can be queued while the sign-out warning says it is delivered | Reproduced. The next sync can recover it if the tablet retains it. |
| P2 | 7 | [S-58](../../offline-first-pwa/docs/issue.md#s-58) | A hidden capture can remain pending indefinitely | Reproduced. Media size and retention drive the cost even with few forms. |
| P2 | 10 | [R-76](#r-76) | Restoring or rejecting a reading can hide an outdated request | Affects the warning shown during review. |
| P2 | 11 | [R-77](#r-77) | An old request can use new response rules | Requires an edit during a delay or before a resend. |
| P2 | 9 | [R-78](#r-78) | Service DEBUG logs can include confidential header values | Service logging defaults to INFO. Fix before diagnostic logging with live secrets. |
| P2 | 12 | [R-79](#r-79) | Restoring the same backup twice can reuse IDs | Fixed 2027-01-02 (V91). |
| P2 | 13 | [S-59](../../offline-first-pwa/docs/issue.md#s-59) | A clock rollback can hide an unsent edit on another asset | Requires an earlier late receipt and non-monotonic edit times. |
| P2 | API | [R-80](#r-80) | Completion windows can miss subsequent approvals or corrections | Fixed 2027-01-02 (V91). |
| P3 | 4 | [R-81](#r-81) | Inbox compatibility checks differ from claim and bundle | Fixed 2027-01-02. |
| P3 | 14 | [R-82](#r-82) | Unchanged bundles still cost server work | Measured and closed 2027-01-02. |
| P3 | 15 | [R-83](#r-83) | Record actions load their entire request history | Fixed 2027-01-02. |
| P3 | 16 | [S-60](../../offline-first-pwa/docs/issue.md#s-60) | Counting unsent work scans local stores | Fixed 2027-01-02. |
| P3 | 17 | [R-84](#r-84) | A batch lease can expire before its last delivery | Fixed 2027-01-02. |

**Installation checks carried forward.** Verify APK trust policy on the newly installed tablets
([S-26](../../offline-first-pwa/docs/issue.md#s-26)). The Android build trusts both system and plant CAs. Check the effective deployment
values of `APP_SECURITY_ENFORCE_PRODUCTION_CONFIG`, `SERVER_SERVLET_SESSION_COOKIE_SECURE` and
`APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS`. Their source defaults are false. Live values are unknown.

**Reading the entries.** Backend Java paths start at `src/main/java/com/hnp/backendofflinefirst/`.
A bare filename follows the preceding directory. All proposed checks below are acceptance criteria
for future fixes. The companion register contains the other side of the shared table.

### R-73

**An obsolete status request can still change an asset.**

*P1 · Fixed 2027-01-02 · Original item 5*

**Scenario.** An asset is running. A completed round reports it stopped and raises a pending
request. The supervisor rejects that reading or corrects it back to running. The current asset state
already matches, so no replacement request is raised. The old request is still the newest by ID.
The panel flags the replaced source, yet the decision service can approve the old request and change
the asset to stopped. Keeping the historical request is intentional. The risk concerns its approval.

**Fixed.** The decision locks the round and compares the request with the reading that stands: an approval of a request whose reading was rejected or replaced is refused
in Persian, and the page no longer offers it. Rejecting the request and undoing an earlier approval work as before; a manual request has no reading and is untouched.
Tests: `ReadingDecisionIntegrationTest`.

**Proposed fix.** Recheck the standing reading and its revision when approving under the relevant
locks. Mark a displaced proposal as superseded and retain its audit history. If an independent
override is required, use a separate explicit decision with a reason. Keep undo of earlier approvals
available under the existing ordering rules.

**Check.** Exercise reject, correct, restore and take from a retained submission. Try approval from
a page opened before the change. Verify the current status and its history, including a manual request.

**Code.** `service/ReadingDecisionService.java:133`, `service/AssetStatusRequestService.java:92,270,325`
and `web/AssetStatusRequestWebController.java:306`.

### R-74

**A queued request can reach a different destination with retained credentials.**

*P1 · Fixed 2027-01-02 · Original item 2*

**Scenario.** A work order for plant system A waits while A is down. An administrator edits the
same target to point at system B. With the authentication kind unchanged, blank secret input can
keep the previous credential. Delivery reads the target URL and headers at send time. An allowed
new host can therefore receive both an old payload and credentials intended for A. This requires
a configuration change and a reachable destination allowed by the installation.

**Fixed.** A request keeps the scheme, host and port it was made for (`outbound_requests.destination`, V90). When the system has moved, it becomes `FAILED` with that
reason and nothing is sent; an administrator sends each one to the new address on purpose (`POST:/outbound-requests/{id}/readdress`). Moving a system to another origin
asks for its credential and every secret header again. A new path, or a new key on the same origin, changes nothing. Requests older than V90 took the address of the
migration day. Tests: `OutboundActionIntegrationTest`.

**Proposed fix.** Bind each request to a destination revision. On a change of origin or receiving
service, pause outstanding deliveries and require a reviewed disposition. Require fresh credentials
and review secret headers when the origin changes. Keep ordinary same-service credential rotation
possible through protected references. Keep secrets out of the stored request body.

**Check.** Queue for A, switch to B, resume and retry. Verify B receives neither A's data nor
its credentials. Verify same-service rotation and a deliberate approved migration separately.

**Code.** `service/outbound/OutboundTargetService.java:101,180`, `OutboundDelivery.java:203`
and `OutboundCredentialPolicy.java:68`.

### R-75

**Resending a disabled button can skip its role restriction.**

*P1 · Fixed 2027-01-02 · Original item 8*

**Scenario.** A supervisor-only button has a failed request. The button is disabled. A user with
record access and the general panel action permission can pass `mayResendFrom` because the inactive
branch skips the button's role check. A resend also checks that the record is open but omits the
original business filters. The earlier payload can leave after eligibility changes. The deleted-button
fallback to page permission is explicitly documented in the service and needs a policy decision.

**Fixed.** A resend from a record's page asks what a press asks: the button active, on the panel, for the person's role, and the record meeting its conditions. A button
switched off or deleted leaves its requests to the administrator's list, whose permission stands in place of the roles; «all failed» skips them. The id never changes.
Tests: `RecordActionIntegrationTest`.

**Proposed fix.** Require the current channel, active button, role and record filters for ordinary
resends. Reserve exceptions for a separate audited administrative permission. Apply the chosen policy
to bulk retries too. Preserve the existing request ID for a legitimate retry.

**Check.** Cover an inactive button, removed role, withdrawn approval and deleted button. Verify an
unauthorized resend leaves the queue untouched and an authorized resend retains the original ID.

**Code.** `web/RecordActionWebController.java:47,62,94` and
`service/outbound/OutboundRequestService.java:294,305,324`.

### R-76

**Restoring or rejecting a reading can hide an outdated request.**

*P2 · Fixed 2027-01-02 · Original item 10*

**Scenario.** A reading of 60 at 10:00 is replaced by 90 at 11:00. A request goes out at 11:15.
At 12:00 the supervisor restores the 10:00 reading. The entry now carries its original time, so
comparing 11:15 with 10:00 misses the later decision. Rejection can clear the timestamp altogether.
The round-level maximum can also move backwards. A reviewer can mistake a request based on 90 for
one based on the standing reading.

**Fixed.** A request of a round or of one asset keeps a fingerprint of the readings at the press (`content_digest`, V90), and the warning compares it with what stands now.
A restored reading equal to the one sent is not outdated. Requests older than V90 are still compared by time. Tests: `RecordActionIntegrationTest`.

**Proposed fix.** Preserve observation time and maintain a separate server-side content revision
for each asset reading and round. Capture it on the request. Advance it on restore, take, reject,
correction and replacement. Use it for the outdated indicator.

**Check.** Run the example for both a round and its asset, including rejection of the latest reading.
Check that earlier requests are marked and a new request reflects the restored value.

**Code.** `service/ReadingDecisionService.java:153`, `service/EntryReadingWriter.java:45`,
`service/outbound/LogSheetAssetSubject.java:65`, `LogSheetSubject.java:55` and `OutboundRequestService.java:131`.

### R-77

**An old request can use new response rules.**

*P2 · Fixed 2027-01-02 · Original item 11*

**Scenario.** A queued request expects the order number at `/externalId`. Before delivery,
the button changes to `/result/orderNumber`. The body is frozen, but delivery reads the current
answer mapping and size limit, or defaults after deletion. An accepted order may appear as SENT
without its number or as REJECTED after a success-rule change. This requires a delayed attempt or resend.

**Fixed.** The rules for reading the answer, and its size limit, are copied onto the request at the press (V90). Requests waiting at the upgrade took their button's rules
of that day; one whose button was already deleted keeps the default rules. Tests: `OutboundActionIntegrationTest`.

**Proposed fix.** Store an immutable reference to the response rules with each request, including
success criteria, ID, message and link extraction and maximum bytes. Define the fallback for older
requests whose historical rules cannot be recovered.

**Check.** Change and then delete a button between enqueue and response. Retry the original request
against the original response and verify the same external ID and state.

**Code.** `service/outbound/OutboundActionService.java:196,224` and `OutboundDelivery.java:213`.

### R-78

**Service DEBUG logs can include confidential header values.**

*P2 · Fixed 2027-01-02 · Original item 9*

**Scenario.** Service DEBUG logging is enabled during diagnosis. An administrator saves a
confidential fixed header. `HeaderForm` carries the text under `value` and the flag under `secret`.
The logging aspect serializes service arguments before storage encryption. Name-based masking can
leave that value readable in logs and their copies. Default service logging is INFO. This review
identified the logging path without inspecting live credentials or logs.

**Fixed.** Header values are never serialised or printed (`@JsonIgnore`, `toString`), and the log sanitizer replaces the query of every address, where a key often stands.
`OutboundActionIntegrationTest.secretsStayOutOfTheLog` saves sentinel values at DEBUG, a refused save included; `LogSanitizerTest`. Logs written before this at DEBUG
may still hold values: check them if DEBUG was ever on.

**Proposed fix.** Log only the target ID, header names and counts for these methods. Redact header
values before serialization on both input and output. Review retained diagnostic logs under local
policy and rotate credentials if exposure is confirmed.

**Check.** In an isolated test use synthetic sentinel values for fixed headers, create and edit,
including validation failures. Assert the sentinels are absent in text and JSON logs at DEBUG.

**Code.** `service/outbound/OutboundTargetService.java:59`, `aspect/LoggingAspect.java:167,215,451`
and `logging/LogSanitizer.java:39`.

### R-79

**Restoring the same backup twice can reuse IDs.**

*P2 · Fixed 2027-01-02 · Original item 12*

**Residual case after [R-72](#r-72).** Consider a V85+ dump whose last round ID is 5,000.
The first recognized restore advances it to 105,000. A tablet takes round 105,001 offline. A second
restore of the same original dump can advance the same counter to 105,000 again. A new round can
reuse 105,001. If assignment, asset and schema checks also match, the old payload can reach the
wrong round. The example assumes two restores with outstanding work. Even one offline round suffices.

**Fixed.** The jump is no longer a constant. Since V91 it is 100,000 plus the seconds since 2027-01-01, so a later restore always lands higher than an earlier one of
the same dump; a counter would have to give out more than one id a second to catch up. A UUID for each round was weighed and not built: it needs every older tablet and
every stored round to learn a second identity, for a case that takes two restores of one dump. Tests: `RestoredDatabaseIntegrationTest`, and the live case
«a backup restored» of `liveSyncScenarios.test.ts`, with a real `pg_dump` restored twice.

**Proposed fix.** Give each issued round a durable UUID, preserve it across backup and restore, and
verify it with the numeric ID on progress, final delivery and related files. Quarantine mismatches
for reconciliation. Provide a migration and a safe path for older outstanding records.

**Check.** Restore the same disposable dump twice, keep a tablet offline in between and recreate
the same assignment and assets. Confirm rejection without loss of the local copy. Verify a round
present in the original dump still syncs. This scenario was reasoned from the sequence logic.

**Code.** `src/main/resources/db/migration/V85__form_removals_and_capture_quality.sql:64`,
`config/RestoredDatabaseGuard.java:24`, `service/LogSheetService.java:253` and [restore procedure](backup.md#ids-after-restore).

### R-80

**Completion windows can miss subsequent approvals or corrections.**

*P2 · Fixed 2027-01-02 · Integration API follow-up*

**Contract limitation.** A round completed at 10:00 is approved at 10:30. A consumer asking for
APPROVED rounds every five minutes has passed 10:00 before approval. Its 10:30–10:35 query filters
by completion time. A later V87 correction can likewise leave an imported reading stale. This matters
when an external consumer relies on forward-only polling, independently of tablet volume.

**Fixed.** `window=APPROVED` reads the approval and `window=UPDATED` every change of a finished round, a file that arrived later included (V91:
`log_sheets.changed_at`, generated by the database, and a trigger on `attachments`). A finished round that is open again is a row with the status `REOPENED` and nothing
of what it holds now. The default stays `COMPLETED`. Every row carries `changedAt`. Paging is by time and id, as before, without a cursor token. Read a few minutes of
overlap: the time is taken just before the commit. Tests: `IntegrationChangeWindowIntegrationTest`.

**Proposed fix.** Preserve the default completion window. Offer an approval window for approval
reports and a change feed with a stable cursor for replication, covering withdrawal, void, reopen
and reading decisions. Until available, re-read overlapping windows and reconcile older records by
ID. A finite overlap can still miss later decisions.

**Check.** Import multiple pages, approve and correct records after the cursor passes them, then
replay a page. Verify the consumer converges without duplicate records and observes status reversals.

**Code.** `dto/integration/IntegrationLogSheetSummary.java:42` and [window semantics](integration-api.md#which-rows-come-back).

### R-81

**Inbox compatibility checks differ from claim and bundle.**

*P3 · Fixed 2027-01-02 · Original item 4*

**Deferred from P1.** All tablets start with `conditional-v1`. The mismatch becomes relevant when
a future update, rollback or replacement device introduces different feature sets. An assigned
round can arrive via inbox on a client that understands `X-Entry-Schema` but lacks conditional fields.
Claim and individual bundle fetch check capabilities. Inbox builds the complete bundle after checking
only the entry schema. An older client can ask for a hidden value or miss a required reason offline.

**Fixed.** The inbox asks the same question as the claim. A round the app cannot show arrives as its identity with `upgradeRequired`, never as a full bundle and never
omitted, so it does not look taken away. The tablet says «این لاگ‌شیت با نسخهٔ فعلی برنامه باز نمی‌شود» and keeps a copy it already holds usable. An app that names no schema version
at all still has it omitted, as before. Tests: `InboxCostIntegrationTest`, `restoredServer.test.ts`.

**Proposed fix and trigger.** Before allowing mixed builds, use the same capability rules in the
inbox. Mark incompatible work as requiring an upgrade while preserving assignment and any pending
local work. Simply omitting an assigned round can look like revocation to the tablet.

**Check.** Compare inbox, claim and direct bundle responses for clients with and without the feature.
Verify older work still uploads and the new build can open the same round offline.

**Code.** `controller/LogSheetController.java:58,82,160,199`, `service/LogSheetBundleService.java:112`
and [conditional field rules](log-sheets.md).

### R-82

**Unchanged bundles still cost server work.**

*P3 · Fixed 2027-01-02 · Original item 14*

**Deferred.** The server builds each assigned bundle and hashes its JSON before returning the
small unchanged response. For example, ten assigned rounds of 50 assets polled every 30 seconds
mean 20 bundle builds and 1,000 entry visits per minute per continuously polling tablet. These are
work estimates. Actual assigned counts, polling and fleet concurrency determine load.

**Fixed.** Closed after measuring ([performance.md](performance.md#inbox-r82)). The premise was wrong: a tablet asks for the inbox on an event (sign-in, reconnection,
refresh, a submit, a delivering push), not every 30 seconds. Two duplicate reads were removed: 24 to 22 queries for each round. A cache of built bundles was not added,
because a version that misses one dependency hides a change from an operator.

**Trigger and proposed check.** Measure inbox p95, SQL count, pool waits and CPU during synchronized
reconnects. If costly, reuse immutable portions or version dependencies. Test that permission changes,
documents, history and alarm changes invalidate the right data. Keep the existing transfer reduction.

**Code.** `controller/LogSheetController.java:64`, `service/LogSheetBundleService.java:125` and
`service/InboxBundleVersions.java:70`.

### R-83

**Record actions load their entire request history.**

*P3 · Fixed 2027-01-02 · Original item 15*

**Deferred.** A long-lived asset can accumulate years of requests. The record view loads all
request entities, including bodies, to render a short history. Opening the page can grow slower even
if the tablet syncs after every 20 completions. New installations start with little history.

**Fixed.** The page reads the 50 newest requests in the order of time and id, and says how many older ones there are, with a link for whoever may see the list of
requests. Open requests and the ids the tablet asks about (`pressed`) are read on their own, so an old one still prevents a second press. The need list reads one row for
each need. Tests: `RecordActionIntegrationTest.aLongHistory`.

**Trigger and proposed check.** When histories or page times grow, measure rows, heap and latency
on a representative asset. Page a summary projection in stable time and ID order. Fetch open requests
and lookup by request ID independently so a request on an older page still prevents duplicate presses.
Verify access scope and confirmation after a lost response.

**Code.** `service/outbound/OutboundRequestService.java:112` and `repository/OutboundRequestRepository.java:21`.

### R-84

**A batch lease can expire before its last delivery.**

*P3 · Fixed 2027-01-02 · Original item 17*

**Deferred if only one worker process runs.** One worker leases 25 rows together for the connection
timeout plus request timeout plus 60 seconds, then sends them sequentially. If early calls are slow,
another instance can claim the last rows after expiry. The JVM lock covers one process. A receiver
that deduplicates `X-Event-Id` limits the effect. The tablet backlog cap does not bound this shared queue.

**Fixed.** Each row is leased on its own, just before it is sent, for requests and for alarm webhooks. At the end the worker checks that the row is still its own: a
late failure of a lost lease changes nothing, and a late success is kept, because the receiver has it. Tests with two workers, an expired lease and a slow receiver:
`OutboundActionIntegrationTest`, `AlarmWebhookIntegrationTest`. One instance per database stays the rule.

**Trigger and proposed check.** Before a second worker or overlapping deployments, lease nearer
each send, renew ownership and verify the owner on completion. Test two workers with a slow receiver,
expired leases and a worker restart. Verify a single external effect and consistent attempt history.

**Code.** `service/outbound/OutboundDelivery.java:150`.

## V91 follow-up review of 2027-01-02

**Scope.** Backend `6c5858d` and PWA `524ec47`. All 12 findings below were **fixed on 2027-01-02** (backend V92 and the PWA of the same release); each entry says how. The table gives
the repair order. The original number refers to the review report. Each ID links to the
repository that owns the detailed entry. P1 affects recovery or replication correctness, P2 covers
privacy, operational accuracy and tablet usability, and P3 covers scaling, consistency and test maintenance.

| Priority | Original | ID | Finding | Evidence |
|---|---:|---|---|---|
| P1 | 1 | [S-63](../../offline-first-pwa/docs/issue.md#s-63) | A pending final can arrive without its previously uploaded photo | Live restore |
| P1 | 2 | [S-64](../../offline-first-pwa/docs/issue.md#s-64) | A cleared round answer returns on the server | Live restore |
| P1 | 3 | [R-85](#r-85) | A restore can reuse an offline record ID | PostgreSQL 16 and sequence arithmetic |
| P1 | 4 | [R-86](#r-86) | Paging through changes can skip an unchanged round | PostgreSQL 16 query simulation |
| P2 | 5 | [R-87](#r-87) | Panel INFO logs retain personal identifiers | Synthetic logging test |
| P2 | 6 | [S-65](../../offline-first-pwa/docs/issue.md#s-65) | A restored lookup still offers obsolete items | Dexie reproduction |
| P2 | 10 | [R-88](#r-88) | A replacement asset can fall out of scheduled rounds | Code review |
| P2 | 9 | [R-89](#r-89) | A resend can display the previous response | Code review |
| P2 | 7 | [S-66](../../offline-first-pwa/docs/issue.md#s-66) | Lookup search reads the entire list for 30 results | Synthetic measurement |
| P3 | 8 | [R-90](#r-90) | Integration summaries load full entries and files to count them | Code review |
| P3 | 11 | [R-91](#r-91) | List and detail disagree on the live attachment count | Code and documented behavior |
| P3 | 12 | [S-67](../../offline-first-pwa/docs/issue.md#s-67) | The Vitest TypeScript project reports 53 errors | Compiler output |

**Verification at these revisions.** All 4,516 backend tests passed with offline Maven and disposable
PostgreSQL. The standard PWA run passed 2,575 tests and skipped 55. Of those 55, all 35 in
`liveSyncScenarios.test.ts` passed separately against a temporary backend and database, leaving 20
unrun. Application TypeScript and ESLint passed. The test TypeScript project failed (S-67).
S-63 and S-64 came from additional scenarios using the PWA delivery code, fake IndexedDB, a real
backend and a restored PostgreSQL dump. No physical tablet, production installation, penetration
test or concurrent plant-scale load test was part of this review.

**Recovery work across both repositories.** Pair durable record identity (R-85) with receipts for
each version of the answers and each file (S-63, S-64). A receipt should identify the record, the
database life, the delivered version and the acknowledgement time. Compare it with the current
local version before reporting success or reclaiming bytes. For older work without that evidence,
retain the copy until the server confirms the match or a supervisor resolves it.

**Proposed operator checks.** After a restore, reconcile missing attachment rows, missing bytes,
unreferenced files, incomplete rounds and version conflicts. Include gaps in template coverage and
stalled outbound deliveries in routine checks. Distinguish devices that have yet to reconnect.
Restrict results by permission and unit, show IDs and reasons, and keep field values and files out
of diagnostics. Investigate discrepancies before any cleanup.

### R-85

**Restoring a backup can still reuse IDs held by an offline tablet.**

*P1 · Fixed 2027-01-02 · Original item 3 · Follow-up to [R-79](#r-79)*

**Fixed:** the jump now moves a counter that was never used, from its start value, and a start that cannot move one stops and names it. The durable half: every round has a `round_key` that no restore repeats, carried to the tablet and back, and work for another round is refused (V92, [log-sheets.md](log-sheets.md#round-key)). `RestoredDatabaseIntegrationTest`, `RoundKeyIntegrationTest`.

**Reproduced.** Run the V91 function on PostgreSQL 16 with a changed database life and an unused
`bigserial` sequence. [PostgreSQL reports a null last_value for an unread sequence](https://www.postgresql.org/docs/16/view-pg-sequences.html).
The function returned true, skipped the sequence and the first insert returned ID 1. A backup
taken before the first round can therefore reuse an ID issued between backup and restore.

**Second case, derived from the formula.** Two restores of the same used counter 60 seconds apart
move the second starting point only 60 IDs beyond the first. Issuing 500 rounds in between leaves
overlapping ranges. The existing test issues 2,000 rounds over a simulated 3,600 seconds.
If assignment, assets and schema also match, a tablet can attach old work to a different round.
The test demonstrated ID reuse. Delivery into a different record remains a risk to test.

**Proposed fix.** In a new migration, handle unused counters from their actual starting state and
verify the result for every relevant sequence. Stop startup on an unresolved counter and report
its name. A time-based jump alone cannot guarantee identity. Give each issued round a persistent
UUID alongside its numeric ID. Return it in the inbox and bundle, store it on the tablet and verify
both IDs on progress, completion and media writes. Preserve mismatches for review. For older
queued work, require independent evidence of identity before binding it to a restored record.

**Check.** Extend `RestoredDatabaseIntegrationTest` and the live restore scenario. Restore a dump
with an unused counter, then repeat with a used counter and a burst of 500 IDs in 60 seconds.
Test an ordinary restart, an older tablet, a round present in the dump and a different round with
the same number. Only the matching work should sync, including its files.

**Code.** `src/main/resources/db/migration/V91__restore_jump_and_change_window.sql:15,28-30`,
`config/RestoredDatabaseGuard.java`, `service/LogSheetService.java:253` and PWA
`src/services/sync/logSheetSync.ts`.

### R-86

**Offset paging can skip an unchanged round in the UPDATED window.**

*P1 · Fixed 2027-01-02 · Original item 4 · Follow-up to [R-80](#r-80)*

**Fixed:** both feeds take `after` and answer `next`, a place in the order instead of a page number ([integration-api.md](integration-api.md#ordering-and-paging)). `page` still works for a reader that has not moved. `IntegrationChangeWindowIntegrationTest`, `IntegrationFormApiIntegrationTest`.

**Reproduced in SQL.** Using the V91 generated column and the repository's ordering on PostgreSQL
16, give four submitted rounds IDs 1–4 and change times 1–4 seconds. Read the first hour two rows
at a time. Page zero returns 1 and 2. Approve 1 just outside that hour before reading the next
page. The remaining ordered IDs are 2, 3, 4. Offset 2 returns only 4. The next hour with a five-minute
overlap returns 1. Round 3 never changed and the consumer can miss it indefinitely. This exercised
the query mechanics directly, without an HTTP client.

**Proposed fix.** Offer a continuation cursor over `(changed_at, id)` with a fixed exclusive upper
bound, the same filters and fresh scope checks on each page. Advance from the last returned pair,
including ties. Keep the existing page contract for older clients. For consumers that require
every transition, use a durable change feed ordered by committed changes, including withdrawals.
Until then, reconcile older records periodically. Correct the paging advice in
[integration-api.md](integration-api.md#keeping-a-copy-equal-to-the-plant-since-v91) when shipping the fix.

**Check.** Extend `IntegrationChangeWindowIntegrationTest` with the four-row sequence over HTTP,
equal timestamps, a reopen, a late file, concurrent commits, a lost page response and a resumed
cursor. Verify all authorized IDs converge and replay has no duplicate effect.

**Code.** `service/IntegrationLogSheetService.java:137-149`,
`repository/LogSheetRepository.java:780-798` and the V91 generated `changed_at` column.

### R-87

**User creation and editing can write personal information to ordinary panel logs.**

*P2 · Fixed 2027-01-02 · Original item 5 · Address before processing live personnel data*

**Fixed:** `LogSanitizer` masks the personal fields of a person wherever they are logged, also among the named values of a business event. `LogSanitizerTest`.

**Reproduced.** The actual logging advice with the create handler's parameter names and synthetic
arguments wrote national code, phone number and email at INFO. It masked the password. The update
handler has the same argument pattern. The panel formats each string separately, so a filter
looking for a JSON field name cannot reliably recognize the value. This test used no real user
details and establishes no unauthorized access to operational logs.

**Proposed fix.** Log the operation, actor, affected ID when available, outcome and duration.
Use an explicit allowlist for safe arguments, including in compact summaries. Suppress sensitive
parameters before serialization. Review permissions, retention, archives, backups and forwarded
copies of existing logs under the plant's retention policy. Preserve the audit trail.
See [OWASP guidance on log data](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html#data-to-exclude).

**Check.** Extend `LoggingAspectTest` with distinct synthetic values on create, edit and validation
failure. Assert absence from text and JSON output at INFO and diagnostic levels while preserving
the operation and actor.

**Code.** `web/UserWebController.java:126-172`, `aspect/LoggingAspect.java:159,216-219,406-451`,
`logging/LogSanitizer.java:39` and `src/main/resources/logback-spring.xml:414`.

### R-88

**A hand-picked template can lose coverage when equipment is replaced.**

*P2 · Fixed 2027-01-02 · Original item 10 · Code review*

**Fixed:** a hand-picked list with an inactive asset is named before the save, marked on the list of templates and repaired in one press ([log-sheets.md](log-sheets.md#inactive-in-a-list)). `TemplateCoverageIntegrationTest`.

**Impact.** An `EXPLICIT` template lists P-101, P-102 and P-103. Retire P-102 and install a new
active asset at the same position. The next round contains two entries. Completing both gives
2/2 even though nobody inspected the replacement. Skipping inactive equipment and preserving the
original selection for possible reactivation are intentional. The missing warning makes the gap
hard to see. Scope-based templates resolve active members separately.

**Proposed fix.** Before deactivation, show the affected active templates within the operator's
scope. Flag existing gaps on template lists and details, with affected codes and a filter. Offer a
confirmed replacement at the same position after normal scope and eligibility checks. Preserve
already issued rounds. Report equipment coverage separately from completion of issued rounds.

**Check.** Exercise zero, one and all inactive members, reactivation, a deliberately vacant position,
a replacement of another class and scheduled generation before and after confirmation. Verify that
the warning and the coverage report agree and no historical entries change.

**Code.** `service/LogSheetGenerationService.java:418-433`, `service/AssetEntryService.java` and
[roadmap §37](roadmap.md) on equipment replacement.

### R-89

**A successful resend can still show the previous rejection, number or link.**

*P2 · Fixed 2027-01-02 · Original item 9 · Code review*

**Fixed:** a resend clears what the previous answer had left (outcome, number, link and message) before it is sent, and the former answer stays in the history. `OutboundActionIntegrationTest`.

**Impact.** A receiver rejects a request with a message. The operator corrects the problem and
resends. The next response succeeds without a message. The resend clears `lastError` but retains
external fields. Delivery only assigns non-null response values. Both panel and tablet can therefore
show the old rejection beside the new state. A previous number or URL can even refer to the former
destination after an authorized move.

**Proposed fix.** Preserve previous results in bounded, access-controlled history. Define which
fields belong to the current send and reset them when starting a new one, especially on a destination
change. Replace the displayed result according to the response contract. Preserve legitimate partial
status updates for the same send and the existing request ID used for receiver deduplication.

**Check.** Extend `OutboundActionIntegrationTest` with rejection followed by success without a
message, a missing number or link, a changed destination, and a delayed status callback. Compare
the history, panel and mobile DTO. Verify that a retry creates no second work order.

**Code.** `service/outbound/OutboundRequestService.java:424-431`,
`service/outbound/OutboundDelivery.java:338-349`, `controller/RecordActionApiController.java:121`
and `src/main/resources/templates/fragments/record-actions.html:86-91`.

### R-90

**Integration summaries load full entry and attachment entities just to count them.**

*P3 · Fixed 2027-01-02 · Original item 8 · Code review*

**Fixed:** the counts come from the database in one query for the page; no entry and no file is loaded for them.

**Cost.** A page of 200 rounds with 100 assets each materializes 20,000 entry entities, including
answer JSON, plus attachment metadata. The configurable ceiling reaches 1,000 rounds. These are
illustrative row counts. Heap and latency under concurrent production load were not measured.

**Proposed fix.** Fetch grouped counts by the permitted page IDs with lightweight projections.
Use the same file eligibility rule as [R-91](#r-91). Avoid per-round queries, omit work for
withdrawal rows and preserve zero counts for empty rounds.

**Check.** Before increasing page size or polling frequency, compare query plans, bytes returned,
heap, garbage collection and latency on representative JSON and media histories. Check the default
and maximum page sizes, concurrent consumers, restricted keys and reopened rounds.

**Code.** `service/IntegrationLogSheetService.java:108-130`,
`repository/LogSheetEntryRepository.java` and `repository/AttachmentRepository.java`.

### R-91

**The integration list and detail can report different attachment counts.**

*P3 · Fixed 2027-01-02 · Original item 11 · Documented behavior*

**Fixed:** both count the files the round's answers name. `IntegrationChangeWindowIntegrationTest`.

**Impact.** A photo uploaded while a round was open may later be referenced only by refused work
kept for review. The row still passes `Attachment.isLive()`. The list counts it, while the detail
uses `liveRoundFiles` and excludes it. A consumer can report a missing download. This discrepancy
alone gives no evidence that the file itself was exposed. See [integration-api.md §9](integration-api.md).

**Proposed fix.** Define one live-file rule for list and detail, including files referenced by
both kept and current readings. Apply it in batches for [R-90](#r-90). Document the count change
for consumers and keep evidence available to authorized reviewers.

**Check.** Compare list and detail with a normal file, explicit void evidence, a file referenced
only by kept work, a shared reference and a subsequent accepted resend. Counts should agree for
the same snapshot without publishing excluded metadata.

**Code.** `service/IntegrationLogSheetService.java:115-118,240-241,271`,
`service/AttachmentService.java:651-663` and `entity/Attachment.java:141`.
