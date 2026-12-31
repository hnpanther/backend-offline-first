# Print formats of forms and log sheets (V78)

How a filing or a round is put on paper: the standard page the system lays out, and a Word template the
organisation designs. Built 2026-12-23 ([roadmap.md §74](roadmap.md)). A panel feature that needs the server;
the tablet prints nothing.

**Switch.** `app.print.enabled` (`APP_PRINT_ENABLED`, on by default). Off: no button, no menu entry, no settings
card, and every address below answers 404. Formats already defined stay in the database.

## The rule about the button

**A form or template with no active format shows nothing** — no button, no disabled button. Even the standard
page has to be added by an administrator. One format shows one button; several show one button that opens a
menu, so the record's page never grows with their number. The menu is `fragments/print-menu.html`; what it
offers comes from `PrintMenu` → `PrintFormatService.options`.

A format belongs to exactly one owner:

| Owner | Which records | Who manages it |
|---|---|---|
| `FORM` | filings of that form, of any version | `POST:/forms/{id}` |
| `TEMPLATE` | rounds issued from that template | `POST:/log-sheet-templates/{id}`, and only a template that person may edit |
| `CUSTOM_SHEET` | **every round without a template** — custom sheets and those raised from an alarm | `POST:/settings` (card in «تنظیمات») |

Permissions reuse existing ones; V78 adds none for printing. Printing a record needs the permission and the scope of its own
detail page, because the record is opened through `FormAccessService.requireVisible` /
`LogSheetAccessService.requireVisibleLogSheet` first. The format is then looked up **under that record's
owner**: a format id of another form answers «not found».

## What is printed is what was frozen

`PrintDocumentAssembler` turns a record into one `PrintDocument`, and both the page and the Word file are
written from it, so they cannot disagree. It reads the record's own snapshots (questions, options, layout, per-asset
rules, bands), never today's definition, and words each answer with `AnswerText`, the class the Excel files use.

- **A record that is not final says so.** A draft, a round in progress and a voided or cancelled record carry a
  red notice — and, on the standard page, a watermark. The Word file gets the notice as its first paragraph,
  whatever the template holds.
- **A signature whose answers changed afterwards** is printed with its warning under the drawing.
- **A breach** is marked with ▲ or ■ beside the value and not by colour alone.
- **Asset names repeat in a plant**, so an asset's code stands beside its name, also under its photographs.
- An asset nobody read is listed with empty cells: the paper shows what was not done.

`AssetTables` decides how a round's assets are laid out: assets asked the same questions share a table (up to 6
questions on a portrait page, 11 on a landscape one); an asset with more, or with a signature or a table of its own,
gets a block. Photographs follow the answers, each with its caption; signatures come last.

**An asset whose reading a supervisor rejected (V87)** prints without values and with «ثبت رد شد» as its status, on the
standard page and in a Word file. A replaced or corrected reading prints as the one that stands.

## Two kinds of format

**Standard page** — one per owner. `GET /form-submissions/{id}/print/{formatId}` and
`GET /log-sheets/{id}/print/{formatId}`: a page without the panel's menu, with the browser's own print dialog behind
«چاپ یا ذخیرهٔ PDF». Settings: document code and revision, portrait or landscape, photographs or not. The styles
are in `print.css` alone and the font is served by the application.

**Word template** — any number per owner. `…/print/{formatId}/word` returns the filled `.docx`. The server
makes no PDF; a user saves one from Word, where the template's font is embedded if that computer has it. The
upload page lists the fonts a file names.

### Versions

A format's settings and file are never edited: a change is a new version (`print_format_versions`). A record prints
with the version **in force when it was finished** (`submitted_at` of a filing, `completed_at` of a round), so an old
permit prints as it did. Finished before the first version: the first one. Not finished: the newest.
«اصلاح همان نسخه» stores the new version with the instant of the one it corrects, for a spelling mistake that
should also be right on old records. `GET /print-formats/{id}/preview?recordId=` tries the newest version on one record
the administrator may open.

## The markers of a Word template

A closed list, with no expression, condition or loop. The page of a format lists every marker of its owner, copied by
a click, and «قالب آماده» downloads a Word file with all of them in place. A key is matched without regard to case,
Persian or Arabic letters and digits, or Word's invisible marks; Word splitting a marker over several runs is
handled.

| Marker | Becomes |
|---|---|
| `{{form.id}}` `{{form.status}}` `{{round.unit}}` `{{round.excuse}}` (V79: kind, verdict and reason, or nothing) `{{org.name}}` `{{print.at}}` `{{document.code}}` … | a fact of the record, the organisation or the print |
| `{{Pressure}}` · `{{Pressure.unit}}` · `{{Pressure.label}}` · `{{Pressure.status}}` | an answer, its unit, its question, «هشدار» or «خطر» |
| `{{Photo:6}}` · `{{org.logo:3}}` | pictures, 6 cm or 3 cm wide |
| `{{Type.is:گرم}}` | ☑ when that option was chosen, ☐ otherwise |
| `{{Sign}}` · `{{Sign.signer}}` · `{{Sign.signedAt}}` · `{{Sign.check}}` | a signature, who, when, and whether it still covers the answers |
| `{{Parts.name}}` in a table row | that row is repeated for each line of the group `Parts` |
| `{{Readings.parameter}}` `.value` `.unit` `.band` `.severity` | the same for an asset-parameter group; `.value` and `.unit` are the **line's own** |
| `{{asset.name}}` `{{asset.code}}` + parameter keys in a row | one row per asset; `{{assets:Pumps}}` limits it to a class |
| `{{question.label}}` `{{question.value}}` | one row per question |
| `{{reading.asset}}` `{{reading.code}}` `{{reading.label}}` `{{reading.value}}` … | one row per reading, over every asset |
| `{{#}}` · `{{rows:10}}` | the row's number; at least that many rows, the rest blank |

**Checked at upload, all mistakes at once** (`WordTemplateInspector`): an unknown key, a row that repeats for two
things, a group marker outside a table, a nested table, a bad width. It also refuses macros, embedded objects, an outside
link or picture and a field that fetches something, because the file is opened on other people's computers. Since
2026-12-26 (issue R-50) every XML part of the file is read for such fields, not only the body, headers and footers; the
body must be the one part `word/document.xml`; a DTD or an entity is refused; and an attached template is
removed from every part. **A template stored before that is not checked again** — upload it once more to check it. Things
allowed but worth saying (a disabled question, a parameter of no class) are warnings.

**A marker the record has no answer for prints nothing** — never the marker and never a guess.

Direction: in a right-to-left run Word draws `1405/09/26` as `26/09/1405` and `-5` as `5-`. The filler puts
left-to-right marks around a date, a time or a signed number inside a text and around a wholly Latin value
(`WordFiller.isolate`; found by rendering real records in Word on 2026-12-23).

## Limits

| Setting | Default | |
|---|---|---|
| `app.print.max-template-bytes` | 5 MB | a Word template |
| `app.print.max-photos` | 60 | pictures in one Word file; each one left out is named in its place |
| `app.print.concurrent-documents` | 2 | Word files built at once; the next is asked to try again |

A picture is scaled to 1,600 pixels on its longer side before it is placed.

**Photographs of the tablet in a Word file (since 2026-12-24).** The tablet stores photographs as WebP, which old versions
of Word cannot show, so `WordImages` reads each one and places it as JPEG, or as PNG when it has transparency. Only the
copy in the Word file is converted: the stored file stays WebP. The reader is `com.twelvemonkeys.imageio:imageio-webp`
(pure Java, BSD-3), part of the JAR; nothing is fetched when a file is built. Measured over 298 photographs taken with
real tablets (up to 1,200 × 1,600): all were read, 0.26 s each on a developer machine, so a file with 60 photographs takes about
15 seconds and grows to about 11 MB. A damaged picture is replaced by a sentence in its place.

## Storage and backup

Templates and the letterhead logo are in PostgreSQL (`print_format_files`, `print_letterhead`), not in the file store:
a few small administrative files, saved in one transaction with the row they belong to. The database backup therefore
holds them on every installation, with files on disk or in S3, and a restore can never have a format
without its file. Tables: [schema.md](schema.md).

## Code

`printing/` owns its entities, repositories and rules; `web/printing/` holds the two controllers.

| Package | Holds |
|---|---|
| `printing.document` | the record as a document; the only place that reads snapshots |
| `printing.word` | opening, checking and filling `.docx` with the JDK's own zip and XML; no Word library |
| `printing.service` | who may print or manage, versions, letterhead |

Tests: `WordPrintTest`, `PrintFormatIntegrationTest`.
