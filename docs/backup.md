# LogSheet backup and restore

One backup is one **set**. The dump supplies the database snapshot. Four tar archives carry attachments, imports, reference documents (`template-guides.tar`, the V60 home of the former template guides) and application logs. Optional deployment files belong to the same set. Restore them together. A dump without the files, or files without that dump, is not a recovery set.

On the backup disk a set is a directory. **Off the host it is one object**: with `S3_ENABLED=1` the job tars the whole completed directory together again — dump, the four archives, `source.txt`, the selected configuration files and `SHA256SUMS` — and uploads that single `SET-ID.tar`, so no file archive can reach the bucket without its dump, or the reverse:

```text
DEST/SET-ID/                          s3://S3_BUCKET/S3_PREFIX/
  db.dump                               SET-ID.tar          ← the whole directory, tarred again
  attachments.tar                       SET-ID.tar.sha256   ← "<sha256>  SET-ID.tar", written last
  imports.tar
  template-guides.tar   (reference documents)
  logs.tar
  source.txt
  compose.yaml, application.env   (when selected)
  SHA256SUMS            (every file above)
```

Before uploading, the job lists the outer tar and refuses it unless it holds exactly the set's files. After uploading, it reads the object's length back from the store and fails unless it equals the file it sent; only then does it upload `SET-ID.tar.sha256`. A checksum object therefore means a whole upload, and a restore checks the outer tar against it before opening it ([§7](#restore)). A failed or short upload fails the job, keeps the local set and skips expiry.

PostgreSQL keeps the readings, forms, and the keys that name each file. The application host keeps the file bytes — or, when `APP_STORAGE_TYPE=s3`, an S3 bucket keeps the attachment bytes and [§6a](#s3-attachments) archives them into the set the same way. Work that is still only on a tablet is not in the backup.

The job runs on the **application host**. Native cases 1–2 retain their service maintenance window. Docker cases 3–4 keep the existing application container serving requests throughout the backup. PostgreSQL stays up. The database may be on the same machine or on another machine.

[Which case](#topology) · [Prepare](#prepare) · [Case 1](#case-native-native) · [Case 2](#case-native-docker) · [Case 3](#case-docker-native) · [Case 4](#case-docker-docker) · [Attachments in S3](#s3-attachments) · [Restore](#restore) · [Older Docker job](#legacy) · [Retention](#retention)

<a id="topology"></a>

## 1. Pick the case that matches this site

| Case | Application | PostgreSQL | What you install |
|---|---|---|---|
| [1](#case-native-native) | Native service | Native service | Linux files below, or the Windows script in that section |
| [2](#case-native-docker) | Native service | Docker | Same shape as case 1. `pg_dump` uses the published database port |
| [3](#case-docker-native) | Docker | Native service | Linux files below, or the Windows script in that section |
| [4](#case-docker-docker) | Docker | Docker | Same shape as case 3. `pg_dump` uses the published database port |

Install **one** case. Use one schedule per installation.

These rules apply to every case:

- For cases 1–2, stop the native service before copying and restart it on failure. For cases 3–4, stream tar archives from the running container.
- Leave PostgreSQL running. Copying the PostgreSQL data directory, or the database container's volume, is not a consistent backup.
- Write the dump with `pg_dump -Fc` and `--file`. On Windows PowerShell 5.1, do not send the dump through the pipeline. That corrupts it.
- Archive the configured attachments, imports, template guides and Logback directories. Include template guides even when the directory is empty. Let a running import finish first.
- Write into a `.partial` directory. Rename it only after `pg_restore --list`, `tar -tf`, and the checksum file succeed.
- The client tools (`pg_dump`, `pg_restore`, `psql`, `createdb`) must be the same major version as the server.
- On two machines, open the database port only to the application host, and set `pg_hba.conf` to that host. The Compose file in this repository does not turn on database TLS. If you add TLS, the client needs `PGSSLMODE=verify-full` and `PGSSLROOTCERT`.

When attachments are in an S3 bucket (`APP_STORAGE_TYPE=s3`), install the case as written and set `ATTACH_S3_URI` ([§6a](#s3-attachments)). The job then makes `attachments.tar` from the bucket.

<a id="prepare"></a>

## 2. Prepare once

Read the paths from the **running** service. A relative path is resolved from that service's working directory. For a Docker application, confirm the four mounts:

```bash
docker inspect --format '{{json .Mounts}}' logsheet-app
```

Create a missing directory only when you know the installation is new and empty. Own it as the application user.

Install the PostgreSQL client tools on the application host. Then check that you are connected to the database you mean to back up:

```sql
SELECT current_database(), current_user, inet_server_addr(), inet_server_port(), version();
SELECT version, description FROM flyway_schema_history
WHERE success ORDER BY installed_rank DESC LIMIT 1;
```

Create a read-only role in the application database. The name below is `logsheet_backup`. In `ALTER DEFAULT PRIVILEGES`, replace `logsheet` with the role that creates tables (often `offline_owner`). Set the password in psql with `\password logsheet_backup`, not in a script.

```sql
CREATE ROLE logsheet_backup LOGIN;
GRANT CONNECT ON DATABASE offline_first_db TO logsheet_backup;
GRANT USAGE ON SCHEMA public TO logsheet_backup;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO logsheet_backup;
GRANT SELECT ON ALL SEQUENCES IN SCHEMA public TO logsheet_backup;
ALTER DEFAULT PRIVILEGES FOR ROLE logsheet IN SCHEMA public
    GRANT SELECT ON TABLES TO logsheet_backup;
ALTER DEFAULT PRIVILEGES FOR ROLE logsheet IN SCHEMA public
    GRANT SELECT ON SEQUENCES TO logsheet_backup;
```

**After restoring a dump.** A login and its password belong to the PostgreSQL cluster. On the same cluster, keep the existing login. On a new cluster, recreate the owner and any roles named by the dump, including `logsheet_backup`, before a normal ACL-preserving restore. Set the password and update the job's password file for the destination. A single-database dump does not create these roles.

| Restore situation | Backup account action |
|---|---|
| Same role names, dump taken after the grants, normal restore with ACLs | The dump carries the grants on the restored schema, tables, sequences and default privileges. The procedure in §7 creates the destination database separately. Verify or grant `CONNECT` on that database by its actual name. |
| Older dump taken before the grants, `--no-acl`, or a different backup role | Connect to the restored database as its owner or the DBA and repeat the GRANT and ALTER DEFAULT PRIVILEGES statements above. Run CREATE ROLE only if the login is absent. |
| A different role will run Flyway | Apply the default privileges for the actual creator role in that database and grant SELECT on existing objects. Verify access again after a new migration. |

Verify as the scheduled account by taking a fresh full `pg_dump -w -Fc --file=backup-role-check.dump` of the restored drill database, then run `pg_restore --list backup-role-check.dump`. A successful login alone does not exercise every table and sequence. [PostgreSQL dump scope](https://www.postgresql.org/docs/18/app-pgdump.html) · [Restore ACLs](https://www.postgresql.org/docs/18/app-pgrestore.html) · [Default privileges](https://www.postgresql.org/docs/18/sql-alterdefaultprivileges.html)

Put the password in a libpq password file. One line is `hostname:port:database:username:password`. Escape a real colon or backslash with a backslash. The host and database must match the job exactly. On Linux, mode `0600`. On Windows, allow only the job account and the recovery administrators.

```text
127.0.0.1:5432:offline_first_db:logsheet_backup:the-password
```

Point `PGPASSFILE` at that file. Keep a second line for the drill database if its host or name differs.

The backup disk is outside the application data directories. The job account needs read access to the four directories and write access to the destination. With attachments in S3 it also needs the read-only profile of [§6a](#s3-attachments). Native-service jobs also control the service. Docker jobs need access to the existing container through the Docker daemon. On Linux, root is the example. On Windows, the task account needs **Log on as a batch job**, control of the WinSW service or the Docker daemon, and read access to the source directories. A scheduled task does not see a drive letter that you mapped in an interactive session. Use a local disk or a UNC path.

For cases 1–2, agree the outage with the shift lead and stop other writers. This application is the only writer of this database.

### Job settings shared by all four cases

Install the [Linux job](../deploy/backup/recovery-backup.sh) as `/usr/local/sbin/logsheet-recovery-backup` (mode `0750`), or copy the [Windows job](../deploy/backup/recovery-backup.ps1) to `D:\MyApp\scripts\recovery-backup.ps1`. Copy the [shared configuration template](../deploy/backup/logsheet-recovery.env) to `/etc/logsheet-recovery.env` on Linux or `D:\MyApp\secrets\logsheet-recovery.env` on Windows. Edit the protected installed copy. Start with the full template, then set the topology and paths shown for the chosen case. Use one literal `KEY=value` per line, whole-line comments, and single quotes around paths containing spaces. The job uses tar and PostgreSQL client tools. AWS CLI v2 is needed only for S3 upload.

| Setting in `logsheet-recovery.env` (Linux and Windows) | Behavior |
|---|---|
| `LOG_DIR` | Required Logback directory, including rotated logs. Use `/logs` for the shipped container or the effective `app.log.path` on a native service (default `ProdLog` relative to its working directory). |
| `INCLUDE_COMPOSE=1` + `COMPOSE_FILE` | Copy the chosen **host** Compose file as `compose.yaml`. Default off. |
| `INCLUDE_ENV=1` + `APP_ENV_FILE` | Copy the chosen **host** application env file as `application.env`. Default off. A missing selected file fails the job. That file may hold `APP_OUTBOUND_SECRETS_KEY` (V71), which opens the credentials of other systems stored encrypted in the database: with it in the same set, a stolen set hands over both. Keep the key in a separate env file the job does not copy, or keep `INCLUDE_ENV=0` and store the key with the other host secrets. Without the key a restore still starts only if no credential is stored; otherwise put the key back first ([deployment.md](deployment.md)). |
| `RETENTION_DAYS` | Default 7. Expire completed local sets older than this many 24-hour periods by the UTC timestamp in the set name. Use 0 to disable local and remote pruning. |
| `S3_ENABLED=1` | Tar the completed local set — dump, attachments, imports, reference documents, logs, configuration and `SHA256SUMS` — into **one** object `SET-ID.tar`, check its member list, upload it, check the stored length, then upload `SET-ID.tar.sha256`. Default off. Allow temporary disk space for another copy of the set. |
| `S3_PRUNE` | Remote expiry with the same period after a successful upload; a set and its `.tar.sha256` expire together. Unset, it follows `S3_ENABLED`. Set `S3_PRUNE=0` when the bucket keeps sets by its own rule (Object Lock, a lifecycle rule). |
| `GUIDE_S3_URI`, `IMPORT_S3_URI` | Only with `APP_STORAGE_TYPE=s3`: `template-guides.tar` and `imports.tar` are made from `<prefix>reference-documents/` and `<prefix>imports/` of the bucket instead of `GUIDE_DIR` and `IMPORT_DIR`, with the `ATTACH_S3_*` connection ([§6a](#s3-attachments)). |
| `ATTACH_S3_URI`, `ATTACH_S3_ENDPOINT_URL`, `ATTACH_S3_REGION`, `ATTACH_S3_PROFILE` | Only when the application keeps attachments in an S3 bucket: `attachments.tar` is made from that prefix, and `ATTACH_DIR` is not read. See [§6a](#s3-attachments). |
| `S3_BUCKET`, `S3_PREFIX`, `S3_ENDPOINT_URL` | Existing private bucket, dedicated site prefix, and optional HTTPS endpoint for an on-premises S3 service. Omit the endpoint for Amazon S3. Use letters, digits, underscores or hyphens per prefix component. |

**Credentials.** Configure the CLI profile as the scheduled OS account (for example `aws configure --profile logsheet-backup`), or use a workload role. Set `AWS_PROFILE` for a named profile and `AWS_DEFAULT_REGION` whenever upload is enabled. For a private CA set `AWS_CA_BUNDLE` to its PEM file. If the site provides an access-key pair, set `AWS_ACCESS_KEY_ID` and `AWS_SECRET_ACCESS_KEY` (and `AWS_SESSION_TOKEN` for temporary credentials) in the protected installed recovery env. Keep that file separate from `APP_ENV_FILE` and never include recovery credentials in the archive. Restrict local ACLs and use encrypted local and bucket storage. The env file may carry passwords, and logs may identify operators. Grant object write, multipart and `s3:GetObject` (for `head-object`, the length check after the upload) within the job prefix. Remote pruning also needs prefix-limited listing and object deletion. With `ATTACH_S3_URI`, `GUIDE_S3_URI` or `IMPORT_S3_URI` the job reads the application's prefixes with `aws s3 sync`, which lists before it copies: that profile needs `s3:ListBucket` and `s3:GetObject` there ([§6a](#s3-attachments)). Use read credentials for restore drills. [AWS CLI upload](https://docs.aws.amazon.com/cli/latest/reference/s3/cp.html) · [Object listing](https://docs.aws.amazon.com/cli/latest/reference/s3api/list-objects-v2.html)

To enable both configuration files, S3 upload and remote expiry, set these values in the installed `logsheet-recovery.env`:

```ini
INCLUDE_COMPOSE=1
COMPOSE_FILE=/srv/logsheet/deploy/docker-compose.yml
INCLUDE_ENV=1
APP_ENV_FILE=/srv/logsheet/deploy/app.env
RETENTION_DAYS=7
S3_ENABLED=1
S3_BUCKET=plant-recovery
S3_PREFIX=logsheet/site-a
S3_ENDPOINT_URL=https://objects.site.example
AWS_DEFAULT_REGION=us-east-1
AWS_PROFILE=logsheet-backup
```

On Windows set the same keys in `D:\MyApp\secrets\logsheet-recovery.env`. Use host paths such as `D:\MyApp\deploy\docker-compose.yml` and `D:\MyApp\deploy\app.env`. The Docker data paths remain Linux paths inside the container.

To run manually on Linux: `sudo /usr/local/sbin/logsheet-recovery-backup --config /etc/logsheet-recovery.env`. The systemd units below load that file with `EnvironmentFile`.

<a id="linux"></a>
<a id="case-native-native"></a>

## 3. Case 1 — native application, native PostgreSQL

The application is `logsheet.service`. PostgreSQL listens on the same machine. On another machine, change `PGHOST` only.

Confirm the disk with `findmnt /backup` and `df -h /backup`.

`/etc/logsheet-recovery.env`, owner root, mode `0600`:

```ini
APP_UNIT=logsheet.service
APP_CONTAINER=
ATTACH_DIR=/opt/logsheet/data/attachments
IMPORT_DIR=/opt/logsheet/data/imports
GUIDE_DIR=/opt/logsheet/data/template-guides
LOG_DIR=/opt/logsheet/ProdLog
RETENTION_DAYS=7
DEST=/backup/logsheet
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=offline_first_db
PGUSER=logsheet_backup
PGPASSFILE=/etc/logsheet-backup.pgpass
```

`GUIDE_DIR` is where the reference documents (V60 — the PDF manuals, procedures and, since V64,
JPG and PNG pictures shown on templates, forms, assets and classes) live:
`app.reference-documents.storage-dir` defaults to the old template-guides directory. If
`APP_REFERENCE_DOCUMENTS_STORAGE_DIR` points elsewhere, point `GUIDE_DIR` at the same directory on
every topology below, or the set holds `reference_documents` rows without their files. With
`APP_STORAGE_TYPE=s3` they are in the bucket instead: set `GUIDE_S3_URI` ([§6a](#s3-attachments)).

From the repository root, run `sudo install -m 0750 deploy/backup/recovery-backup.sh /usr/local/sbin/logsheet-recovery-backup`. The environment file selects this topology.

`/etc/systemd/system/logsheet-recovery-backup.service`:

```ini
[Unit]
Description=Back up LogSheet database and application files
Wants=network-online.target
After=network-online.target
RequiresMountsFor=/backup
AssertPathIsMountPoint=/backup

[Service]
Type=oneshot
UMask=0077
EnvironmentFile=/etc/logsheet-recovery.env
ExecStart=/usr/local/sbin/logsheet-recovery-backup
TimeoutStartSec=6h
```

`AssertPathIsMountPoint` refuses to run when `/backup` is not a mount. A missing disk then cannot fill the system disk. Raise `TimeoutStartSec` if a measured run needs longer than six hours.

`/etc/systemd/system/logsheet-recovery-backup.timer`:

```ini
[Unit]
Description=Daily LogSheet recovery set

[Timer]
OnCalendar=*-*-* 01:00:00
Persistent=true
Unit=logsheet-recovery-backup.service

[Install]
WantedBy=timers.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl start logsheet-recovery-backup.service
sudo journalctl -u logsheet-recovery-backup.service -n 40
sudo systemctl enable --now logsheet-recovery-backup.timer
systemctl list-timers logsheet-recovery-backup.timer
```

The clock is the host's local time. `Persistent=true` runs a missed night job after the machine comes back, which can stop the application during a shift. If the outage window is fixed, remove that line and tell the shift lead when a night was missed.

<a id="windows"></a>

Windows: set these path and topology values in the same recovery environment file.

```ini
APP_UNIT=BackendOfflineFirst
APP_CONTAINER=
ATTACH_DIR=D:\MyApp\backend-offline-first\data\attachments
IMPORT_DIR=D:\MyApp\backend-offline-first\data\imports
GUIDE_DIR=D:\MyApp\backend-offline-first\data\template-guides
LOG_DIR=D:\MyApp\backend-offline-first\ProdLog
DEST=E:\Backup\logsheet
PGPASSFILE=D:\MyApp\secrets\pgpass.conf
PG_BIN='C:\Program Files\PostgreSQL\18\bin'
```

Register it once: **Create Task**, the backup account, **Run whether user is logged on or not**.

| Tab | Setting |
|---|---|
| Triggers | Daily at the agreed time, for example 01:00. |
| Actions | Program `C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe`. Arguments `-NoProfile -NonInteractive -File "D:\MyApp\scripts\recovery-backup.ps1" -ConfigFile "D:\MyApp\secrets\logsheet-recovery.env"`. Start in `D:\MyApp\scripts`. |
| Settings | **Do not start a new instance**. Allow longer than a measured run. Catch-up after a missed run only if a daytime outage is acceptable. |

Run the task once under that account. `LastTaskResult` is `0`, the directory name has no `.partial`, and the application answers again. On failure, read History and Microsoft-Windows-TaskScheduler/Operational.

<a id="case-native-docker"></a>

## 4. Case 2 — native application, PostgreSQL in Docker

The application is still a service on the host. The database container stays up. `pg_dump` connects to the port Docker publishes on the application host. In this repository that port is `127.0.0.1:5432` and the container name is `logsheet-db`. Do not `docker stop` the database. If that container is on another machine, `PGHOST` is its private name and the firewall allows only the application host.

`/etc/logsheet-recovery.env`, owner root, mode `0600`:

```ini
APP_UNIT=logsheet.service
APP_CONTAINER=
ATTACH_DIR=/opt/logsheet/data/attachments
IMPORT_DIR=/opt/logsheet/data/imports
GUIDE_DIR=/opt/logsheet/data/template-guides
LOG_DIR=/opt/logsheet/ProdLog
RETENTION_DAYS=7
DEST=/backup/logsheet
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=offline_first_db
PGUSER=logsheet_backup
PGPASSFILE=/etc/logsheet-backup.pgpass
```

From the repository root, run `sudo install -m 0750 deploy/backup/recovery-backup.sh /usr/local/sbin/logsheet-recovery-backup`. The environment file selects this topology.

`/etc/systemd/system/logsheet-recovery-backup.service`:

```ini
[Unit]
Description=Back up LogSheet database and application files
Wants=network-online.target
After=network-online.target
RequiresMountsFor=/backup
AssertPathIsMountPoint=/backup

[Service]
Type=oneshot
UMask=0077
EnvironmentFile=/etc/logsheet-recovery.env
ExecStart=/usr/local/sbin/logsheet-recovery-backup
TimeoutStartSec=6h
```

`/etc/systemd/system/logsheet-recovery-backup.timer`:

```ini
[Unit]
Description=Daily LogSheet recovery set

[Timer]
OnCalendar=*-*-* 01:00:00
Persistent=true
Unit=logsheet-recovery-backup.service

[Install]
WantedBy=timers.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl start logsheet-recovery-backup.service
sudo journalctl -u logsheet-recovery-backup.service -n 40
sudo systemctl enable --now logsheet-recovery-backup.timer
systemctl list-timers logsheet-recovery-backup.timer
```

Windows: set these path and topology values in the same recovery environment file.

```ini
APP_UNIT=BackendOfflineFirst
APP_CONTAINER=
ATTACH_DIR=D:\MyApp\backend-offline-first\data\attachments
IMPORT_DIR=D:\MyApp\backend-offline-first\data\imports
GUIDE_DIR=D:\MyApp\backend-offline-first\data\template-guides
LOG_DIR=D:\MyApp\backend-offline-first\ProdLog
DEST=E:\Backup\logsheet
PGPASSFILE=D:\MyApp\secrets\pgpass.conf
PG_BIN='C:\Program Files\PostgreSQL\18\bin'
```

Register the task with the same settings as [case 1](#case-native-native).

<a id="case-docker-native"></a>

## 5. Case 3 — Docker application, native PostgreSQL

The four source paths are mount destinations inside the running app container. The host runs `pg_dump` and then streams each selected directory with `docker exec … tar -cf -`. This works for bind mounts and named volumes. Windows PowerShell copies binary stdout directly to disk.

**Consistency on a live site.** A tar walk and the database dump have separate observation times. A concurrent deletion can leave a referenced file missing even if tar succeeds. Later uploads can add extra files. For a consistent recovery point, arrange a quiet window covering the dump and file capture: finish imports and prevent uploads, deletions, sweeps and configuration changes. The app container can stay running. Verify stored lengths and hashes against a restored dump in section 7. Logs represent the capture interval and may rotate or grow. A failing tar leaves a partial set.

`/etc/logsheet-recovery.env`:

```ini
APP_CONTAINER=logsheet-app
ATTACH_DIR=/data/attachments
IMPORT_DIR=/data/imports
GUIDE_DIR=/data/template-guides
LOG_DIR=/logs
RETENTION_DAYS=7
DEST=/backup/logsheet
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=offline_first_db
PGUSER=logsheet_backup
PGPASSFILE=/etc/logsheet-backup.pgpass
```

From the repository root, run `sudo install -m 0750 deploy/backup/recovery-backup.sh /usr/local/sbin/logsheet-recovery-backup`. The environment file selects this topology.

The job opens binary tar streams from the existing container. It uses neither an auxiliary image nor a container restart.

`/etc/systemd/system/logsheet-recovery-backup.service`:

```ini
[Unit]
Description=Back up LogSheet database and application files
Wants=network-online.target
After=network-online.target
RequiresMountsFor=/backup
AssertPathIsMountPoint=/backup

[Service]
Type=oneshot
UMask=0077
EnvironmentFile=/etc/logsheet-recovery.env
ExecStart=/usr/local/sbin/logsheet-recovery-backup
TimeoutStartSec=6h
```

`/etc/systemd/system/logsheet-recovery-backup.timer`:

```ini
[Unit]
Description=Daily LogSheet recovery set

[Timer]
OnCalendar=*-*-* 01:00:00
Persistent=true
Unit=logsheet-recovery-backup.service

[Install]
WantedBy=timers.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl start logsheet-recovery-backup.service
sudo journalctl -u logsheet-recovery-backup.service -n 40
sudo systemctl enable --now logsheet-recovery-backup.timer
systemctl list-timers logsheet-recovery-backup.timer
```

The host job account writes the destination directly.

Windows: set these path and topology values in the same recovery environment file.

```ini
APP_UNIT=
APP_CONTAINER=logsheet-app
ATTACH_DIR=/data/attachments
IMPORT_DIR=/data/imports
GUIDE_DIR=/data/template-guides
LOG_DIR=/logs
DEST=E:\Backup\logsheet
PGPASSFILE=D:\MyApp\secrets\pgpass.conf
PG_BIN='C:\Program Files\PostgreSQL\18\bin'
```

Schedule it with the same task settings as [case 1](#case-native-native). If Docker runs in a Linux VM, run the Linux files of this case inside that VM. For Docker Desktop the Windows job account reads the container through the Docker CLI.

<a id="case-docker-docker"></a>

## 6. Case 4 — Docker application, PostgreSQL in Docker

Keep both existing containers running. Use the same tar capture and consistency precautions as case 3. `pg_dump` uses the published database port. If that container is on another machine, `PGHOST` is its private name.

`/etc/logsheet-recovery.env`, owner root, mode `0600`:

```ini
APP_CONTAINER=logsheet-app
ATTACH_DIR=/data/attachments
IMPORT_DIR=/data/imports
GUIDE_DIR=/data/template-guides
LOG_DIR=/logs
RETENTION_DAYS=7
DEST=/backup/logsheet
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=offline_first_db
PGUSER=logsheet_backup
PGPASSFILE=/etc/logsheet-backup.pgpass
```

From the repository root, run `sudo install -m 0750 deploy/backup/recovery-backup.sh /usr/local/sbin/logsheet-recovery-backup`. The environment file selects this topology.

`/etc/systemd/system/logsheet-recovery-backup.service`:

```ini
[Unit]
Description=Back up LogSheet database and application files
Wants=network-online.target
After=network-online.target
RequiresMountsFor=/backup
AssertPathIsMountPoint=/backup

[Service]
Type=oneshot
UMask=0077
EnvironmentFile=/etc/logsheet-recovery.env
ExecStart=/usr/local/sbin/logsheet-recovery-backup
TimeoutStartSec=6h
```

`/etc/systemd/system/logsheet-recovery-backup.timer`:

```ini
[Unit]
Description=Daily LogSheet recovery set

[Timer]
OnCalendar=*-*-* 01:00:00
Persistent=true
Unit=logsheet-recovery-backup.service

[Install]
WantedBy=timers.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl start logsheet-recovery-backup.service
sudo journalctl -u logsheet-recovery-backup.service -n 40
sudo systemctl enable --now logsheet-recovery-backup.timer
systemctl list-timers logsheet-recovery-backup.timer
```

Windows: set these path and topology values in the same recovery environment file.

```ini
APP_UNIT=
APP_CONTAINER=logsheet-app
ATTACH_DIR=/data/attachments
IMPORT_DIR=/data/imports
GUIDE_DIR=/data/template-guides
LOG_DIR=/logs
DEST=E:\Backup\logsheet
PGPASSFILE=D:\MyApp\secrets\pgpass.conf
PG_BIN='C:\Program Files\PostgreSQL\18\bin'
```

Schedule it with the same task settings as [case 1](#case-native-native).

If the DBA supplies the dump separately, coordinate its snapshot with the same file-preservation window. Verify the paired set in an isolated restore.

<a id="s3-attachments"></a>

## 6a. Any case — files in an S3 bucket

With `APP_STORAGE_TYPE=s3` ([deployment.md](deployment.md#attachments-in-an-s3-bucket)) every file the application keeps is an object in the application's bucket, each kind under its own folder: attachments under `<prefix>attachments/`, reference documents under `<prefix>reference-documents/`, import files under `<prefix>imports/` (roadmap §63, 2026-12-12). The rows still name them by their keys. Only the logs stay on the application host.

**Set `GUIDE_S3_URI` as well, or the set holds `reference_documents` rows without their files.** It works exactly like `ATTACH_S3_URI` below: `template-guides.tar` is made from `s3://<bucket>/<prefix>reference-documents/` and `GUIDE_DIR` is not read. `IMPORT_S3_URI` does the same for `imports.tar` from `<prefix>imports/`. Import files are not needed for a recovery (a running import is submitted again), but the set keeps its usual shape. The three share the `ATTACH_S3_*` connection settings, and none may overlap `S3_BUCKET/S3_PREFIX`.

```ini
GUIDE_S3_URI=s3://plant-files/logsheet/reference-documents/
IMPORT_S3_URI=s3://plant-files/logsheet/imports/
```

**Set `ATTACH_S3_URI` and `attachments.tar` comes from the bucket.** The set then looks exactly like a set of a filesystem installation, and every step of §7 and §9 is unchanged. `ATTACH_DIR` is not read and may be left out. Add to `logsheet-recovery.env`:

| Setting | Behavior |
|---|---|
| `ATTACH_S3_URI` | The application's attachments prefix: `s3://<APP_STORAGE_S3_BUCKET>/<APP_STORAGE_S3_PREFIX>attachments/`, ending in `/`. Empty (the default) means attachments on disk, read from `ATTACH_DIR`. |
| `ATTACH_S3_ENDPOINT_URL` | `APP_STORAGE_S3_ENDPOINT`. Empty only for Amazon S3. |
| `ATTACH_S3_REGION` | `APP_STORAGE_S3_REGION`. Default `us-east-1`. |
| `ATTACH_S3_PROFILE` | An AWS CLI profile of its own, with a **read-only** key (`s3:ListBucket` and `s3:GetObject` on that prefix). Never the application's key. Without it, the CLI uses the recovery upload's credentials. |

```ini
ATTACH_S3_URI=s3://plant-files/logsheet/attachments/
ATTACH_S3_ENDPOINT_URL=https://seaweedfs.plant.local:8333
ATTACH_S3_PROFILE=logsheet-attachments
```

Create the profile as the job account: `aws configure --profile logsheet-attachments`. For SeaweedFS, MinIO or file-management, also run `aws configure set s3.addressing_style path --profile logsheet-attachments`.

**What the job does.** After `pg_dump` it runs `aws s3 sync` from `ATTACH_S3_URI` into a `.attachments` directory inside the run, archives that directory as `attachments.tar` and deletes it. In cases 1–2 the service is still stopped, so the archive and the dump describe the same moment. The whole prefix is copied every night, as the filesystem archive is. Measure the first run and leave room on `DEST` for one extra copy of the attachments while it runs. A copy that fails fails the job. In cases 1–2 the service is started again, and the run stays `.partial`.

**The upload prefix and `ATTACH_S3_URI` must not overlap.** On the same endpoint, the job refuses to start when `s3://S3_BUCKET/S3_PREFIX/` is inside the application's prefix, or the application's prefix is inside it. The application's sweep deletes any object under its prefix that no row names, so it would delete the sets.

In cases 3–4 the application keeps running during the copy. An object uploaded after the dump is in the archive but has no row: harmless. An object deleted between the dump and the copy is named by the dump but missing from the archive. The same quiet window as case 3 avoids that, and the drill in §7 step 4 finds it.

<a id="restore"></a>

## 7. Restore

Restore to an empty drill first. Use another database name, other directories, and another panel address. The drill must not see production tablets, LDAP, or outbound notifications. Keep the application stopped until the database and the files are both in place.

Every case above produces the same directory:

```text
db.dump
attachments.tar
imports.tar
template-guides.tar
logs.tar
source.txt
compose.yaml       (when selected)
application.env    (when selected)
SHA256SUMS
```

With attachments in S3, `attachments.tar` is made from the bucket ([§6a](#s3-attachments)), so the set has the same files.

For S3 recovery, download the set **and its checksum** with the same region/profile/endpoint, and check the outer tar before you open it:

```bash
aws --profile logsheet-backup --endpoint-url https://objects.site.example \
  s3 cp s3://plant-recovery/logsheet/site-a/SET-ID.tar SET-ID.tar
aws --profile logsheet-backup --endpoint-url https://objects.site.example \
  s3 cp s3://plant-recovery/logsheet/site-a/SET-ID.tar.sha256 SET-ID.tar.sha256
sha256sum --check SET-ID.tar.sha256
```

On Windows: `(Get-FileHash -Algorithm SHA256 SET-ID.tar).Hash.ToLower()` must equal the first word of `SET-ID.tar.sha256`. A set without a `.tar.sha256` object was either uploaded before 2026-12-14 or never confirmed: prefer an older set that has one. Then extract the outer tar into an empty private directory and verify its manifest. For a known older set created before log archival, omit `logs.tar` from both verification lists. Review recovered Compose and env files in staging and restore their original names and permissions. Adjust drill endpoints and mounts before use.

**1. Check the set.** Use the newest complete copy from before the incident. On Linux, in that directory:

```bash
for file in db.dump attachments.tar imports.tar template-guides.tar logs.tar source.txt; do
  awk -v file="$file" '$2 == file {found++} END {exit found != 1}' SHA256SUMS || exit 1
done
sha256sum --check SHA256SUMS
```

Every line must say OK. On Windows:

```powershell
$ErrorActionPreference = 'Stop'
$expected = @('db.dump','attachments.tar','imports.tar','template-guides.tar','logs.tar','source.txt')
foreach ($optional in 'compose.yaml','application.env') {
    if (Test-Path -LiteralPath $optional -PathType Leaf) { $expected += $optional }
}
$rows = @(Get-Content -LiteralPath SHA256SUMS)
if ($rows.Count -ne $expected.Count) { throw 'Incomplete manifest' }
for ($i = 0; $i -lt $expected.Count; $i++) {
    $file = $expected[$i]
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $file).Hash
    if ($rows[$i] -ine "$hash  $file") { throw "Checksum mismatch: $file" }
}
```

**2. Load the dump into a new database.** The server major version matches the dump. The example names are database `logsheet_drill`, restore role `postgres`, and owner `logsheet`. Use the real owner (`offline_owner` on a split-role install).

```bash
export PGHOST=db-drill.site PGPORT=5432 PGPASSFILE=/etc/logsheet-drill.pgpass
createdb -w -U postgres --template=template0 --owner=logsheet logsheet_drill
pg_restore -w -U postgres --dbname=logsheet_drill --exit-on-error --single-transaction db.dump
psql -X -w -U postgres -d logsheet_drill -c "SELECT current_database(), current_user, count(*) FROM log_sheets"
```

Windows uses the same arguments. Set the variables first:

```powershell
$env:PGHOST = 'db-drill.site'
$env:PGPORT = '5432'
$env:PGPASSFILE = 'D:\Recovery\secrets\drill-pgpass.conf'
```

Without host tools, copy the dump into the drill container and run the same three programs there:

```bash
docker cp db.dump logsheet-db:/tmp/logsheet-drill.dump
docker exec logsheet-db createdb -w -U postgres --template=template0 --owner=logsheet logsheet_drill
docker exec logsheet-db pg_restore -w -U postgres --dbname=logsheet_drill --exit-on-error --single-transaction /tmp/logsheet-drill.dump
docker exec logsheet-db psql -X -w -U postgres -d logsheet_drill -c "SELECT current_database(), current_user, count(*) FROM log_sheets"
docker exec logsheet-db rm /tmp/logsheet-drill.dump
```

Do not put the dump in `initdb/`. If restore fails, fix the cause and start again in a new database.

The dump records owners. Restoring with the original role names keeps those owners. `--no-owner` makes `postgres` the owner. Use `--no-owner --role=NEW_OWNER` only after that role exists and the restore role may `SET ROLE` to it. `--no-acl` drops grants. Put the grants back, then connect as the application role and read a table. A missing `USAGE` on the schema looks like `relation "users" does not exist`.

An older plain SQL dump, after you have created the empty database:

```bash
psql -X -w -U postgres -d logsheet_drill -v ON_ERROR_STOP=1 --file=backup.sql
```

**3. Unpack the three archives into empty directories.** Linux, as root. `logsheet` is the service account:

```bash
set -eu
stage=/srv/logsheet-drill/data
mkdir -m 0750 "$stage"
for name in attachments imports template-guides; do
  install -d -m 0750 "$stage/$name"
  tar --no-same-owner -xf "$name.tar" -C "$stage/$name"
done
chown -R logsheet:logsheet "$stage"
```

Windows. Create `D:\Recovery` first, with a tight ACL:

```powershell
$ErrorActionPreference = 'Stop'
$stage = 'D:\Recovery\drill-data'
$null = New-Item -ItemType Directory -Path $stage
foreach ($name in 'attachments','imports','template-guides') {
    $dir = New-Item -ItemType Directory -Path (Join-Path $stage $name)
    tar.exe -xf "$name.tar" -C $dir.FullName
    if ($LASTEXITCODE -ne 0) { throw "Extract failed: $name" }
}
```

To inspect historical logs, extract `logs.tar` into a separate restricted directory. Start the restored app with a fresh writable log directory.

**Attachments in S3 ([§6a](#s3-attachments)).** `attachments.tar` holds the bucket's objects under their keys. **A drill never uses the production bucket prefix.** The drill application's sweep would delete, after its grace period, every production object that the older dump does not name. Either unpack `attachments.tar` as above and start the drill with `APP_STORAGE_TYPE=filesystem` (the keys are the same paths), or give the drill its own prefix and copy the unpacked directory into it before the application starts:

```bash
aws --profile logsheet-drill --endpoint-url https://seaweedfs.plant.local:8333 \
  s3 sync /srv/logsheet-drill/data/attachments/ s3://plant-files/drill/attachments/ --only-show-errors
```

Then start the drill with `APP_STORAGE_TYPE=s3` and `APP_STORAGE_S3_PREFIX=drill/`, and give it a key that can reach only `drill/`.

Give the WinSW account Modify on `D:\Recovery\drill-data`. Point `APP_ATTACHMENTS_STORAGE_DIR`, `APP_IMPORT_STORAGE_PATH`, and `APP_TEMPLATE_GUIDES_STORAGE_DIR` at the three new directories.

For Docker bind mounts, unpack on the host and map those host paths to `/data/attachments`, `/data/imports`, and `/data/template-guides`. The image user is `10001:10001`. It must read the restored files and create new ones.

For a named volume, create a **new** volume. `docker volume create` succeeds when the name already exists, so check `docker volume ls` first. Replace `/ABS/RUN` with the backup directory on the Docker host, and `logsheet-backend:1.0.3` with the image you already have.

```bash
docker volume create drill_attachments
docker run --rm --pull=never --network none --user 0:0 \
  --mount type=volume,src=drill_attachments,dst=/restore \
  --mount type=bind,src=/ABS/RUN,dst=/recovery,readonly \
  --entrypoint sh logsheet-backend:1.0.3 \
  -ec "tar -xf /recovery/attachments.tar -C /restore && chown -R 10001:10001 /restore"
```

Repeat for `imports.tar` into `drill_imports` and `template-guides.tar` into `drill_guides`. In the drill Compose file those three volumes are `external: true` with those names. Use another container name, another host port, and another logs volume.

**4. Decide.** Connect as the application role.

```sql
SELECT version, description FROM flyway_schema_history
WHERE success ORDER BY installed_rank DESC LIMIT 1;
SELECT status, count(*) FROM log_sheets GROUP BY status ORDER BY status;
SELECT count(*) AS attachments, coalesce(sum(size_bytes), 0) AS bytes FROM attachments;
SELECT storage_key, size_bytes, sha256 FROM attachments ORDER BY id;
SELECT storage_key, size_bytes, sha256 FROM reference_documents ORDER BY id;
```

For each `storage_key`, the file is under the matching root, and the length and SHA-256 match. A missing file means the restore is not finished. With attachments in S3, open «تنظیمات» after the start: «رکورد بدون فایل» (rows without a file) is counted against the drill's store and must be 0. Start one application against this database and these directories. Check `/actuator/health/readiness`, sign in, open a real photo, and upload a new file. Read the Flyway lines in the log.

**5. Return to service.** Tell the shift lead the backup time and what happened after it. Stop writers. Switch the database and all three directories together. Start one application, repeat the checks, then allow traffic. Keep the previous database and files until rollback is no longer needed. If you stop before anyone has written, put the old pair back. If anyone has written, keep those writes and reconcile them. Leave tablet queues in place. On the next connection, reconcile receipts and sheets created after the backup.

With attachments in S3, the production prefix may survive an incident that took the database. Then restore only the dump. If the bucket was lost too, copy the unpacked `attachments.tar` back into `<prefix>attachments/` before the start. In both cases, set `APP_ATTACHMENTS_SWEEP_ENABLED=false` until reconciliation is done. Objects uploaded after the backup have no row in the restored database. The sweep would delete them after its grace period, and they may be the only copy of evidence that the tablets have already discarded.

<a id="legacy"></a>

## 8. The older Docker job

[deploy/backup/logsheet-backup.sh](../deploy/backup/logsheet-backup.sh) is the previous job. `DO_DB=1` dumps through the Compose database service. `DO_FILES=1` rsyncs the attachments volume. It does not archive imports or template guides, and it does not write `SHA256SUMS`. Two timers on two hosts do not share one recovery point.

After a drill of case 3 or case 4 succeeds, disable that older timer so the two jobs do not compete for storage I/O.

<a id="retention"></a>

## 9. After the job

A completed local set has a generated UTC name, the payloads and `SHA256SUMS`. A failed upload — refused, interrupted, or stored with a different length — keeps the new local set and skips expiry. To retry it by hand, tar that exact completed directory, upload it to its original `s3://BUCKET/PREFIX/SET-ID.tar` key, compare `aws s3api head-object … --query ContentLength` with the file's size, and only then upload `SET-ID.tar.sha256` (`sha256sum SET-ID.tar`, the second word the bare `SET-ID.tar`). Alert on job failure and on the age of the last completed off-host upload — the job prints `Uploaded set: … (N bytes, sha256 …)` on success.

Local retention defaults to seven days. Remote expiry follows `S3_ENABLED` unless `S3_PRUNE=0`. Both use a strict UTC cutoff and preserve the current set. Local cleanup skips partial sets, links and directories containing unexpected items. Remote cleanup lists direct children of the dedicated prefix and deletes only matching set objects. Separate installations need separate prefixes. On versioned buckets ordinary deletion creates a delete marker. Set a bucket lifecycle rule if noncurrent versions also need to expire. Object Lock and provider policy may extend retention. Keep a separately protected, drill-tested recovery copy. [S3 version deletion](https://docs.aws.amazon.com/AmazonS3/latest/userguide/DeletingObjectVersions.html)

Drill once a month and before an upgrade. Restore into an empty target, read as the application role, open a file, and start the application. The time that takes is the recovery time. A nightly job can lose up to a day of work. That gap is the recovery point. Two failed nights make it longer.

Point-in-time recovery is a separate design: a base backup, continuous WAL shipping, and file snapshots from the same time. The DBA has to test a restore to a chosen time. The sets in this document are the nightly full copies.
