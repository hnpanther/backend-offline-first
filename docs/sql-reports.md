# Reports an administrator writes in SQL (V78)

«گزارش‌های سفارشی»: an administrator writes a `SELECT`, gives it filters, chooses the roles that see it and
publishes; users open it, set the filters and get a table, a chart, an Excel file or a print page. Built 2026-12-23
([roadmap.md §75](roadmap.md)).

**Switch.** `app.sql-reports.enabled` (`APP_SQL_REPORTS_ENABLED`), **off by default** because it needs one manual step.
Off: no menu, no page (404), no view built and no second connection pool.

## Turning it on

1. Once, as the PostgreSQL superuser, run [report-role.sql](../deploy/postgres/report-role.sql):

   ```bash
   psql -U postgres -d offline_first_db -v app=offline_first_app -v password='…' -f report-role.sql
   ```

   It creates the login role `offline_first_report`, which can only connect, and the empty schema `report`.
2. Set `APP_SQL_REPORTS_ENABLED=true` and `APP_SQL_REPORTS_DATASOURCE_PASSWORD`, then restart.

The application builds the views itself some seconds later and grants them to that role one by one.

## What the author reads: the schema `report`

A report cannot name a table of the application. It reads views, built from the plant's own forms and
classes:

| View | One row is |
|---|---|
| `units`, `people`, `assets` | a unit, a user, an asset |
| `rounds` | a round **in any state**; `is_completed`, `is_late`, `status_label` and the counts are columns |
| `round_assets` | an asset of a completed round, read or not |
| `readings` | one value of one parameter in a completed round, with its frozen unit and verdict |
| `class_<id>` | a read asset, each parameter of the class a column |
| `reading_decisions` | a supervisor's decision about one asset's reading (V87): kind, reason, who, when, and whose reading it set aside. The reading that stands is in `readings`; a rejected one is in no view |
| `round_answers`, `template_<id>` | an answer to a round's own question; a round with a column per question |
| `filings`, `form_<id>` | an accepted filing; the same with a column per question |
| `form_<id>_<group>` | a line of a line group |
| `form_readings` | an asset parameter recorded in a form |
| `alarms`, `maintenance_needs`, `asset_conditions` | an alarm, a need, an active asset with its condition today |

The editor lists them with a Persian description of every row and column, and searches them. Functions:
`jalali_date`, `jalali_month`, `jalali_year` and `jalali_datetime` of a time; `answer_*` are used by the views.

Since V92 `filings` has the follow-up unit and `is_awaiting_asset`, and is seen by the follow-up unit too; `maintenance_needs` has `owner_units` and `reporter_unit` and gives
a reader the needs their units own or reported, as the list does.

### What keeps a view from giving wrong numbers

- **Only finished work is counted.** Every view but `rounds` holds rounds that are `SUBMITTED` or `APPROVED` and
  filings that are submitted or approved. A draft or a voided record is in none of them, and an asset nobody read has no
  verdict (AGENTS.md #1, #19).
- **Words come from the panel's code**: state names, severity, a person's name.
- **Answers are typed safely.** `answer_number('12,5 bar')` is NULL rather than an error or a guess; Persian and Arabic
  digits are read. A picture column is a count of files.
- **A column name never changes its meaning.** Names come from question keys in the order questions were created; a
  renamed heading changes only the description, a disabled question keeps its column, a new one takes a new name.
- **A changed type is noticed.** Publishing stores the type of every column the statement reads
  (`published_columns`). When one differs later, readers are told «این گزارش پس از تغییر فرم‌ها باید بازبینی شود» instead of a number, until
  the author looks and publishes again.
- **Compared with the panel** on a copy of the operational database on 2026-12-23: 44,889 readings with value,
  label, unit and verdict, 111,006 cells of class views, and the counts of rounds and filings of ten users, all equal
  to the panel's own pages.

### Who builds them, and when

`ReportSchemaService` compares the definitions with what the database holds — before every run, and every
`app.sql-reports.view-check-ms` in the background — and rebuilds only the views whose text changed. Each view carries the
hash of its definition as its comment, so a restart rebuilds nothing. A view that fails is skipped and named in the editor; the others
work. The work waits at most a moment for a lock: a form being saved never waits for a view.

**No migration creates or mentions a view.** PostgreSQL refuses to alter a column a view reads, so
`DropReportViewsBeforeMigration` empties the schema before each migration, also while the feature is off, and the
application builds it again.

## Who sees what

| | Needs |
|---|---|
| Open and run a published report | `GET:/custom-reports` (given by V78 to every role with `GET:/reports`) **and** one of the roles the report was given to |
| See the editor, versions and the run log | `GET:/report-builder` (ADMIN) |
| Write, test, share, publish | `POST:/report-builder` (ADMIN) |

The editor marks a role that lacks the page permission, since a report given to it alone is seen by nobody.

**The unit limit is applied by the database, not by the author.** Each run writes the reader's units under the SHA-256
of a random token (`custom_report_scopes`) and hands the token to its transaction; every view joins that scope. An
author who writes no condition still gives a supervisor only their own units. The report's
«همهٔ واحدها» tick lifts it for every reader of that report, with a warning beside it.

### The walls, from the inside out

1. **Role.** `offline_first_report` has no grant on any table; it can read the views and nothing else.
2. **Views** hold the scope. Without a live token they return no row, so a stolen password shows nothing.
3. **Transaction.** Read-only, with `statement_timeout`, and always rolled back.
4. **Statement** (`ReportSql`): one statement; functions that wait, lock, read files, run text as SQL or change settings are
   refused. This wall gives a clear message; the first three are the protection.
5. **Pool of its own**, `app.sql-reports.concurrent-runs` connections, so a heavy report never takes a connection a
   tablet needs.

A reader gets «گزارش اجرا نشد»; the database's words go to the author and to the run log. The log
(`custom_report_runs`, kept `app.sql-reports.run-log-days`) holds who, when, which filters, how many rows — never a
result. The unit limit hides rows and not columns: an author who shows names of people shows them to every
role the report is given to.

## Filters

Every `:name` in the statement is a filter. Kinds: a date from, a date to, a number, a text, a yes/no, a choice list,
and pickers for a unit, a person, an asset, a class, a template and a form.

- **A day is a plant day.** `DATE_FROM` is its first instant and `DATE_TO` the first instant after it, so
  `t >= :from AND t < :to` holds both days whole.
- A unit filter named `unit` also gives `:unit_ids`, the unit with everything under it: `unit_id = ANY (:unit_ids)`.
- A field that waits for another answer and was not asked is empty, exactly like one nobody answered: the views read stored answers.
- An empty optional filter is NULL: write `(:unit IS NULL OR unit_id = ANY (:unit_ids))`.
- `:current_user_id` is the reader, filled by the server.
- A picker offers, and accepts, only what the reader's scope holds.

**Excuses (V79).** `rounds` carries `excuse_kind`, `excuse_state`, their Persian labels, `excuse_reason` and
`excuse_comment` of the round's current excuse, empty when there is none. The adjusted rate of the compliance page is on-time rounds
without an `UNFINISHED` excuse ÷ (submitted + expired − rounds whose `excuse_state` is `APPROVED`).

## Life of a report

Draft → published → withdrawn. Saving adds a version; readers keep the published one until another is published,
and an earlier version can be published again. A version that does not run is not published. A published
report must be withdrawn before it is deleted. After a form, a class or the application changes, each published report is
planned again (`ReportReviewService`); one that no longer runs is closed to its readers with a sentence, and its author
sees why.

## Limits

| Setting | Default | |
|---|---|---|
| `app.sql-reports.timeout-seconds` / `export-timeout-seconds` | 15 / 60 | the database stops the statement |
| `app.sql-reports.screen-rows` | 1,000 | the page says when there were more; Excel stops at `excel.export.max-rows` |
| `app.sql-reports.concurrent-runs` | 2 | the next waits 4 seconds, then is told to try again |

A result also stops at 200 columns and 30 million characters. A text cell that begins with `=`, `+`, `-` or `@` is written to
Excel as text. Measurements: [performance.md](performance.md).

**Joins multiply.** Joining alarms and needs to one asset repeats each alarm for each need; count
`DISTINCT`, or count each in its own `WITH`. The ready-made examples (`reporting/samples.json`) show it, and
`CustomReportIntegrationTest` runs all of them.

## Where it runs

`app.sql-reports.datasource.url` may name a read replica; a replica that has not received the scope yet refuses
the run rather than showing an empty report. In the database's dump the schema `report` is left out
([backup.md](backup.md)): it is rebuilt.

## Code

| Package | Holds |
|---|---|
| `reporting.schema` | definitions → views; a pure factory and the service that applies it |
| `reporting.query` | the only way to run a statement |
| `reporting.service` | author, reader, filters, review, log |
| `web/reporting` | two controllers |

Tests: `ReportSqlTest`, `CustomReportIntegrationTest`, `src/test/js/report-editor.test.cjs`.
