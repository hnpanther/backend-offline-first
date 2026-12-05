# LogSheet backup and restore

One backup is one directory. Its recovery point is the database snapshot. It holds the three file archives needed for that recovery point. Restore them together. A dump without the files, or files without that dump, is not a recovery set.

PostgreSQL keeps the readings, forms, and the keys that name each file. The application host keeps the file bytes. Work that is still only on a tablet is not in the backup.

The job runs on the **application host**. Native cases 1–2 retain their service maintenance window. Docker cases 3–4 keep the existing application container serving requests throughout the backup. PostgreSQL stays up. The database may be on the same machine or on another machine.

[Which case](#topology) · [Prepare](#prepare) · [Case 1](#case-native-native) · [Case 2](#case-native-docker) · [Case 3](#case-docker-native) · [Case 4](#case-docker-docker) · [Restore](#restore) · [Older Docker job](#legacy) · [Retention](#retention)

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

- For cases 1–2, stop the native service before copying and restart it on failure. For cases 3–4, capture the running container using the snapshot checks below.
- Leave PostgreSQL running. Copying the PostgreSQL data directory, or the database container's volume, is not a consistent backup.
- Write the dump with `pg_dump -Fc` and `--file`. On Windows PowerShell 5.1, do not send the dump through the pipeline. That corrupts it.
- Archive three directories: attachments, imports, and template guides. Include template guides even when the directory is empty. Let a running import finish first.
- Write into a `.partial` directory. Rename it only after `pg_restore --list`, `tar -tf`, and the checksum file succeed.
- The client tools (`pg_dump`, `pg_restore`, `psql`, `createdb`) must be the same major version as the server.
- On two machines, open the database port only to the application host, and set `pg_hba.conf` to that host. The Compose file in this repository does not turn on database TLS. If you add TLS, the client needs `PGSSLMODE=verify-full` and `PGSSLROOTCERT`.

<a id="prepare"></a>

## 2. Prepare once

Read the paths from the **running** service. A relative path is resolved from that service's working directory. For a Docker application, confirm the three mounts:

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

The backup disk is outside the application data directories. The job account needs read access to the three directories and write access to the destination. Native-service jobs also control the service. Docker jobs need access to the existing container through the Docker daemon. On Linux, root is the example. On Windows, the task account needs **Log on as a batch job**, control of the WinSW service or the Docker daemon, and read access to the source directories. A scheduled task does not see a drive letter that you mapped in an interactive session. Use a local disk or a UNC path.

For cases 1–2, agree the outage with the shift lead and stop other writers. This application is the only writer of this database.

<a id="linux"></a>
<a id="case-native-native"></a>

## 3. Case 1 — native application, native PostgreSQL

The application is `logsheet.service`. PostgreSQL listens on the same machine. On another machine, change `PGHOST` only.

Confirm the disk with `findmnt /backup` and `df -h /backup`.

`/etc/logsheet-recovery.env`, owner root, mode `0600`:

```ini
APP_UNIT=logsheet.service
ATTACH_DIR=/opt/logsheet/data/attachments
IMPORT_DIR=/opt/logsheet/data/imports
GUIDE_DIR=/opt/logsheet/data/template-guides
DEST=/backup/logsheet
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=offline_first_db
PGUSER=logsheet_backup
PGPASSFILE=/etc/logsheet-backup.pgpass
```

`/usr/local/sbin/logsheet-recovery-backup`, owner root, mode `0750`:

```bash
#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${DEST:?}" "${PGDATABASE:?}" "${PGHOST:?}" "${PGUSER:?}" "${PGPASSFILE:?}"
: "${APP_UNIT:?}" "${ATTACH_DIR:?}" "${IMPORT_DIR:?}" "${GUIDE_DIR:?}"
install -d -m 0700 "$DEST"
exec 9>"$DEST/.backup.lock"
flock -n 9 || { echo "Another backup is running" >&2; exit 1; }
run=$(mktemp -d --suffix=.partial "$DEST/$(date -u +%Y%m%dT%H%M%SZ)-XXXXXX")
pg_dump --version
psql -X -w -At -v ON_ERROR_STOP=1 -c 'SELECT current_database(), current_user, version()' > "$run/source.txt"
systemctl is-active --quiet "$APP_UNIT"
for dir in "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR"; do
  test -d "$dir"
done
start_app() { systemctl start "$APP_UNIT"; }
trap 'start_app || { echo "Application restart failed" >&2; exit 1; }' EXIT
systemctl stop "$APP_UNIT"
pg_dump -w -Fc --file="$run/db.dump" --dbname="$PGDATABASE"
tar -cf "$run/attachments.tar" -C "$ATTACH_DIR" .
tar -cf "$run/imports.tar" -C "$IMPORT_DIR" .
tar -cf "$run/template-guides.tar" -C "$GUIDE_DIR" .
start_app
trap - EXIT
(
  cd "$run"
  pg_restore --list db.dump >/dev/null
  tar -tf attachments.tar >/dev/null
  tar -tf imports.tar >/dev/null
  tar -tf template-guides.tar >/dev/null
  sha256sum db.dump attachments.tar imports.tar template-guides.tar source.txt > SHA256SUMS
)
mv -T -- "$run" "${run%.partial}"
echo "Completed: ${run%.partial}"
```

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

Windows, same case. WinSW service `BackendOfflineFirst`. Save the script as `D:\MyApp\scripts\backup-logsheet.ps1`. Password file `D:\MyApp\secrets\pgpass.conf`.

```powershell
$ErrorActionPreference = 'Stop'
$serviceName = 'BackendOfflineFirst'
$pg = 'C:\Program Files\PostgreSQL\18\bin'
$dest = 'E:\Backup\logsheet'
$paths = [ordered]@{
    'attachments' = 'D:\MyApp\backend-offline-first\data\attachments'
    'imports' = 'D:\MyApp\backend-offline-first\data\imports'
    'template-guides' = 'D:\MyApp\backend-offline-first\data\template-guides'
}
$env:PGHOST = '127.0.0.1'
$env:PGPORT = '5432'
$env:PGDATABASE = 'offline_first_db'
$env:PGUSER = 'logsheet_backup'
$env:PGPASSFILE = 'D:\MyApp\secrets\pgpass.conf'

function Run([string]$exe, [string[]]$arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" }
}

if (!(Test-Path -LiteralPath $dest -PathType Container)) { throw 'Backup destination missing' }
$lock = [IO.File]::Open((Join-Path $dest '.backup.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
try {
    $id = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N')
    $run = Join-Path $dest "$id.partial"
    $null = New-Item -ItemType Directory -Path $run
    $source = Run "$pg\psql.exe" @('-X','-w','-At','-v','ON_ERROR_STOP=1','-c',
        'SELECT current_database(), current_user, version()')
    $source | Set-Content -LiteralPath "$run\source.txt" -Encoding UTF8
    if ((Get-Service $serviceName).Status -ne 'Running') { throw 'App service is not running' }
    foreach ($dir in $paths.Values) {
        if (!(Test-Path -LiteralPath $dir -PathType Container)) { throw "Missing source $dir" }
    }
    try {
        Stop-Service -Name $serviceName
        (Get-Service $serviceName).WaitForStatus('Stopped', [timespan]::FromMinutes(2))
        Run "$pg\pg_dump.exe" @('-w','-Fc',"--file=$run\db.dump","--dbname=$env:PGDATABASE")
        foreach ($name in $paths.Keys) {
            Run 'tar.exe' @('-cf',"$run\$name.tar",'-C',$paths[$name],'.')
        }
    } finally {
        Start-Service -Name $serviceName
    }
    Run "$pg\pg_restore.exe" @('--list',"$run\db.dump") | Out-Null
    foreach ($name in $paths.Keys) { Run 'tar.exe' @('-tf',"$run\$name.tar") | Out-Null }
    $hashes = foreach ($file in 'db.dump','attachments.tar','imports.tar','template-guides.tar','source.txt') {
        (Get-FileHash -Algorithm SHA256 -LiteralPath "$run\$file").Hash.ToLowerInvariant() + '  ' + $file
    }
    [IO.File]::WriteAllText("$run\SHA256SUMS", ($hashes -join "`n") + "`n", [Text.Encoding]::ASCII)
    Rename-Item -LiteralPath $run -NewName $id
    Write-Output "Completed: $dest\$id"
} finally { $lock.Dispose() }
```

Register it once: **Create Task**, the backup account, **Run whether user is logged on or not**.

| Tab | Setting |
|---|---|
| Triggers | Daily at the agreed time, for example 01:00. |
| Actions | Program `C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe`. Arguments `-NoProfile -NonInteractive -File "D:\MyApp\scripts\backup-logsheet.ps1"`. Start in `D:\MyApp\scripts`. |
| Settings | **Do not start a new instance**. Allow longer than a measured run. Catch-up after a missed run only if a daytime outage is acceptable. |

Run the task once under that account. `LastTaskResult` is `0`, the directory name has no `.partial`, and the application answers again. On failure, read History and Microsoft-Windows-TaskScheduler/Operational.

<a id="case-native-docker"></a>

## 4. Case 2 — native application, PostgreSQL in Docker

The application is still a service on the host. The database container stays up. `pg_dump` connects to the port Docker publishes on the application host. In this repository that port is `127.0.0.1:5432` and the container name is `logsheet-db`. Do not `docker stop` the database. If that container is on another machine, `PGHOST` is its private name and the firewall allows only the application host.

`/etc/logsheet-recovery.env`, owner root, mode `0600`:

```ini
APP_UNIT=logsheet.service
ATTACH_DIR=/opt/logsheet/data/attachments
IMPORT_DIR=/opt/logsheet/data/imports
GUIDE_DIR=/opt/logsheet/data/template-guides
DEST=/backup/logsheet
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=offline_first_db
PGUSER=logsheet_backup
PGPASSFILE=/etc/logsheet-backup.pgpass
```

`/usr/local/sbin/logsheet-recovery-backup`, owner root, mode `0750`:

```bash
#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${DEST:?}" "${PGDATABASE:?}" "${PGHOST:?}" "${PGUSER:?}" "${PGPASSFILE:?}"
: "${APP_UNIT:?}" "${ATTACH_DIR:?}" "${IMPORT_DIR:?}" "${GUIDE_DIR:?}"
install -d -m 0700 "$DEST"
exec 9>"$DEST/.backup.lock"
flock -n 9 || { echo "Another backup is running" >&2; exit 1; }
run=$(mktemp -d --suffix=.partial "$DEST/$(date -u +%Y%m%dT%H%M%SZ)-XXXXXX")
pg_dump --version
psql -X -w -At -v ON_ERROR_STOP=1 -c 'SELECT current_database(), current_user, version()' > "$run/source.txt"
systemctl is-active --quiet "$APP_UNIT"
for dir in "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR"; do
  test -d "$dir"
done
start_app() { systemctl start "$APP_UNIT"; }
trap 'start_app || { echo "Application restart failed" >&2; exit 1; }' EXIT
systemctl stop "$APP_UNIT"
pg_dump -w -Fc --file="$run/db.dump" --dbname="$PGDATABASE"
tar -cf "$run/attachments.tar" -C "$ATTACH_DIR" .
tar -cf "$run/imports.tar" -C "$IMPORT_DIR" .
tar -cf "$run/template-guides.tar" -C "$GUIDE_DIR" .
start_app
trap - EXIT
(
  cd "$run"
  pg_restore --list db.dump >/dev/null
  tar -tf attachments.tar >/dev/null
  tar -tf imports.tar >/dev/null
  tar -tf template-guides.tar >/dev/null
  sha256sum db.dump attachments.tar imports.tar template-guides.tar source.txt > SHA256SUMS
)
mv -T -- "$run" "${run%.partial}"
echo "Completed: ${run%.partial}"
```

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

Windows, `D:\MyApp\scripts\backup-logsheet.ps1`. The database container is not a Windows service. `pg_dump` uses the published port.

```powershell
$ErrorActionPreference = 'Stop'
$serviceName = 'BackendOfflineFirst'
$pg = 'C:\Program Files\PostgreSQL\18\bin'
$dest = 'E:\Backup\logsheet'
$paths = [ordered]@{
    'attachments' = 'D:\MyApp\backend-offline-first\data\attachments'
    'imports' = 'D:\MyApp\backend-offline-first\data\imports'
    'template-guides' = 'D:\MyApp\backend-offline-first\data\template-guides'
}
$env:PGHOST = '127.0.0.1'
$env:PGPORT = '5432'
$env:PGDATABASE = 'offline_first_db'
$env:PGUSER = 'logsheet_backup'
$env:PGPASSFILE = 'D:\MyApp\secrets\pgpass.conf'

function Run([string]$exe, [string[]]$arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" }
}

if (!(Test-Path -LiteralPath $dest -PathType Container)) { throw 'Backup destination missing' }
$lock = [IO.File]::Open((Join-Path $dest '.backup.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
try {
    $id = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N')
    $run = Join-Path $dest "$id.partial"
    $null = New-Item -ItemType Directory -Path $run
    $source = Run "$pg\psql.exe" @('-X','-w','-At','-v','ON_ERROR_STOP=1','-c',
        'SELECT current_database(), current_user, version()')
    $source | Set-Content -LiteralPath "$run\source.txt" -Encoding UTF8
    if ((Get-Service $serviceName).Status -ne 'Running') { throw 'App service is not running' }
    foreach ($dir in $paths.Values) {
        if (!(Test-Path -LiteralPath $dir -PathType Container)) { throw "Missing source $dir" }
    }
    try {
        Stop-Service -Name $serviceName
        (Get-Service $serviceName).WaitForStatus('Stopped', [timespan]::FromMinutes(2))
        Run "$pg\pg_dump.exe" @('-w','-Fc',"--file=$run\db.dump","--dbname=$env:PGDATABASE")
        foreach ($name in $paths.Keys) {
            Run 'tar.exe' @('-cf',"$run\$name.tar",'-C',$paths[$name],'.')
        }
    } finally {
        Start-Service -Name $serviceName
    }
    Run "$pg\pg_restore.exe" @('--list',"$run\db.dump") | Out-Null
    foreach ($name in $paths.Keys) { Run 'tar.exe' @('-tf',"$run\$name.tar") | Out-Null }
    $hashes = foreach ($file in 'db.dump','attachments.tar','imports.tar','template-guides.tar','source.txt') {
        (Get-FileHash -Algorithm SHA256 -LiteralPath "$run\$file").Hash.ToLowerInvariant() + '  ' + $file
    }
    [IO.File]::WriteAllText("$run\SHA256SUMS", ($hashes -join "`n") + "`n", [Text.Encoding]::ASCII)
    Rename-Item -LiteralPath $run -NewName $id
    Write-Output "Completed: $dest\$id"
} finally { $lock.Dispose() }
```

Register the task with the same settings as [case 1](#case-native-native).

<a id="case-docker-native"></a>

## 5. Case 3 — Docker application, native PostgreSQL

The application container is `logsheet-app`. The three paths below are paths **inside** that container. They must appear in `docker inspect` as mount destinations. PostgreSQL is a normal service, on this machine or another. `pg_dump` runs on the host, not inside the application container.

**Install the shared capture helper once for cases 3–4.** Copy [capture-live-files.py](../deploy/backup/capture-live-files.py) to `/usr/local/sbin/capture-live-files.py` on Linux or `D:\MyApp\scripts\capture-live-files.py` on Windows. Supply Python 3.11+ from the installation media, Docker CLI access, a readable `tar` in the running app image and matching PostgreSQL host tools. The helper uses only the Python standard library.

The dump fixes the recovery point. The helper reads the attachment and template-guide keys, lengths and SHA-256 values **from that exact dump** using `pg_restore`. It streams files from the existing app with `docker exec`, includes the referenced keys and verifies the archived bytes. A later upload stays outside this recovery point. A concurrent deletion, missing digest on a legacy row, unreadable file, changed content or failed command leaves the set partial. Retry a new snapshot for a race; investigate persistent missing bytes or hashes before relying on online backups. Keep the last verified off-host set throughout. The helper requires the standard custom dump with COPY table data generated by these commands.

An import pending or running in the dump makes the job fail. Let it finish and retry with a fresh dump. Terminal import records can legitimately have no source spreadsheet. The imports archive preserves regular staging files observed during the copy; a file uploaded after the snapshot has no corresponding queued job in the restored database. Keep the drill isolated. Before enabling the timer, restore a set during a representative upload/delete workload, check an attachment and guide by digest, verify the application stayed live, and measure the extra disk I/O.

`/etc/logsheet-recovery.env`:

```ini
APP_CONTAINER=logsheet-app
ATTACH_DIR=/data/attachments
IMPORT_DIR=/data/imports
GUIDE_DIR=/data/template-guides
DEST=/backup/logsheet
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=offline_first_db
PGUSER=logsheet_backup
PGPASSFILE=/etc/logsheet-backup.pgpass
```

`/usr/local/sbin/logsheet-recovery-backup`:

```bash
#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${DEST:?}" "${PGDATABASE:?}" "${PGHOST:?}" "${PGUSER:?}" "${PGPASSFILE:?}"
: "${APP_CONTAINER:?}" "${ATTACH_DIR:?}" "${IMPORT_DIR:?}" "${GUIDE_DIR:?}"
install -d -m 0700 "$DEST"
exec 9>"$DEST/.backup.lock"
flock -n 9 || { echo "Another backup is running" >&2; exit 1; }
run=$(mktemp -d --suffix=.partial "$DEST/$(date -u +%Y%m%dT%H%M%SZ)-XXXXXX")
pg_dump --version
psql -X -w -At -v ON_ERROR_STOP=1 -c 'SELECT current_database(), current_user, version()' > "$run/source.txt"
test "$(docker inspect -f '{{.State.Status}}' "$APP_CONTAINER")" = running
mounts=$(docker inspect -f '{{range .Mounts}}{{println .Destination}}{{end}}' "$APP_CONTAINER")
for dir in "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR"; do
  grep -Fxq -- "$dir" <<< "$mounts"
done
pg_dump -w -Fc --file="$run/db.dump" --dbname="$PGDATABASE"
python3 /usr/local/sbin/capture-live-files.py pg_restore "$run" "$APP_CONTAINER" "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR"
(
  cd "$run"
  pg_restore --list db.dump >/dev/null
  tar -tf attachments.tar >/dev/null
  tar -tf imports.tar >/dev/null
  tar -tf template-guides.tar >/dev/null
  sha256sum db.dump attachments.tar imports.tar template-guides.tar source.txt > SHA256SUMS
)
mv -T -- "$run" "${run%.partial}"
echo "Completed: ${run%.partial}"
```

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

Windows, `D:\MyApp\scripts\backup-logsheet.ps1`:

```powershell
$ErrorActionPreference = 'Stop'
$container = 'logsheet-app'
$pg = 'C:\Program Files\PostgreSQL\18\bin'
$dest = 'E:\Backup\logsheet'
$paths = [ordered]@{
    'attachments' = '/data/attachments'
    'imports' = '/data/imports'
    'template-guides' = '/data/template-guides'
}
$env:PGHOST = '127.0.0.1'
$env:PGPORT = '5432'
$env:PGDATABASE = 'offline_first_db'
$env:PGUSER = 'logsheet_backup'
$env:PGPASSFILE = 'D:\MyApp\secrets\pgpass.conf'

function Run([string]$exe, [string[]]$arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" }
}

if (!(Test-Path -LiteralPath $dest -PathType Container)) { throw 'Backup destination missing' }
$lock = [IO.File]::Open((Join-Path $dest '.backup.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
try {
    $id = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N')
    $run = Join-Path $dest "$id.partial"
    $null = New-Item -ItemType Directory -Path $run
    $source = Run "$pg\psql.exe" @('-X','-w','-At','-v','ON_ERROR_STOP=1','-c',
        'SELECT current_database(), current_user, version()')
    $source | Set-Content -LiteralPath "$run\source.txt" -Encoding UTF8
    $info = (Run 'docker.exe' @('inspect',$container) | Out-String | ConvertFrom-Json)[0]
    if ($info.State.Status -ne 'running') { throw 'App container is not running' }
    foreach ($dir in $paths.Values) {
        if ($info.Mounts.Destination -cnotcontains $dir) { throw "Missing mount $dir" }
    }
    Run "$pg\pg_dump.exe" @('-w','-Fc',"--file=$run\db.dump","--dbname=$env:PGDATABASE")
    Run 'python.exe' @('D:\MyApp\scripts\capture-live-files.py',"$pg\pg_restore.exe",$run,$container,
        $paths['attachments'],$paths['imports'],$paths['template-guides'])
    Run "$pg\pg_restore.exe" @('--list',"$run\db.dump") | Out-Null
    foreach ($name in $paths.Keys) { Run 'tar.exe' @('-tf',"$run\$name.tar") | Out-Null }
    $hashes = foreach ($file in 'db.dump','attachments.tar','imports.tar','template-guides.tar','source.txt') {
        (Get-FileHash -Algorithm SHA256 -LiteralPath "$run\$file").Hash.ToLowerInvariant() + '  ' + $file
    }
    [IO.File]::WriteAllText("$run\SHA256SUMS", ($hashes -join "`n") + "`n", [Text.Encoding]::ASCII)
    Rename-Item -LiteralPath $run -NewName $id
    Write-Output "Completed: $dest\$id"
} finally { $lock.Dispose() }
```

Schedule it with the same task settings as [case 1](#case-native-native). If Docker runs in a Linux VM, run the Linux files of this case inside that VM. For Docker Desktop the Windows job account reads the container through the Docker CLI.

<a id="case-docker-docker"></a>

## 6. Case 4 — Docker application, PostgreSQL in Docker

Keep both existing containers running. Install the same host helper described in case 3. `pg_dump` uses the published database port. If that container is on another machine, `PGHOST` is its private name.

`/etc/logsheet-recovery.env`, owner root, mode `0600`:

```ini
APP_CONTAINER=logsheet-app
ATTACH_DIR=/data/attachments
IMPORT_DIR=/data/imports
GUIDE_DIR=/data/template-guides
DEST=/backup/logsheet
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=offline_first_db
PGUSER=logsheet_backup
PGPASSFILE=/etc/logsheet-backup.pgpass
```

`/usr/local/sbin/logsheet-recovery-backup`, owner root, mode `0750`:

```bash
#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${DEST:?}" "${PGDATABASE:?}" "${PGHOST:?}" "${PGUSER:?}" "${PGPASSFILE:?}"
: "${APP_CONTAINER:?}" "${ATTACH_DIR:?}" "${IMPORT_DIR:?}" "${GUIDE_DIR:?}"
install -d -m 0700 "$DEST"
exec 9>"$DEST/.backup.lock"
flock -n 9 || { echo "Another backup is running" >&2; exit 1; }
run=$(mktemp -d --suffix=.partial "$DEST/$(date -u +%Y%m%dT%H%M%SZ)-XXXXXX")
pg_dump --version
psql -X -w -At -v ON_ERROR_STOP=1 -c 'SELECT current_database(), current_user, version()' > "$run/source.txt"
test "$(docker inspect -f '{{.State.Status}}' "$APP_CONTAINER")" = running
mounts=$(docker inspect -f '{{range .Mounts}}{{println .Destination}}{{end}}' "$APP_CONTAINER")
for dir in "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR"; do
  grep -Fxq -- "$dir" <<< "$mounts"
done
pg_dump -w -Fc --file="$run/db.dump" --dbname="$PGDATABASE"
python3 /usr/local/sbin/capture-live-files.py pg_restore "$run" "$APP_CONTAINER" "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR"
(
  cd "$run"
  pg_restore --list db.dump >/dev/null
  tar -tf attachments.tar >/dev/null
  tar -tf imports.tar >/dev/null
  tar -tf template-guides.tar >/dev/null
  sha256sum db.dump attachments.tar imports.tar template-guides.tar source.txt > SHA256SUMS
)
mv -T -- "$run" "${run%.partial}"
echo "Completed: ${run%.partial}"
```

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

Windows, `D:\MyApp\scripts\backup-logsheet.ps1`:

```powershell
$ErrorActionPreference = 'Stop'
$container = 'logsheet-app'
$pg = 'C:\Program Files\PostgreSQL\18\bin'
$dest = 'E:\Backup\logsheet'
$paths = [ordered]@{
    'attachments' = '/data/attachments'
    'imports' = '/data/imports'
    'template-guides' = '/data/template-guides'
}
$env:PGHOST = '127.0.0.1'
$env:PGPORT = '5432'
$env:PGDATABASE = 'offline_first_db'
$env:PGUSER = 'logsheet_backup'
$env:PGPASSFILE = 'D:\MyApp\secrets\pgpass.conf'

function Run([string]$exe, [string[]]$arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" }
}

if (!(Test-Path -LiteralPath $dest -PathType Container)) { throw 'Backup destination missing' }
$lock = [IO.File]::Open((Join-Path $dest '.backup.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
try {
    $id = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N')
    $run = Join-Path $dest "$id.partial"
    $null = New-Item -ItemType Directory -Path $run
    $source = Run "$pg\psql.exe" @('-X','-w','-At','-v','ON_ERROR_STOP=1','-c',
        'SELECT current_database(), current_user, version()')
    $source | Set-Content -LiteralPath "$run\source.txt" -Encoding UTF8
    $info = (Run 'docker.exe' @('inspect',$container) | Out-String | ConvertFrom-Json)[0]
    if ($info.State.Status -ne 'running') { throw 'App container is not running' }
    foreach ($dir in $paths.Values) {
        if ($info.Mounts.Destination -cnotcontains $dir) { throw "Missing mount $dir" }
    }
    Run "$pg\pg_dump.exe" @('-w','-Fc',"--file=$run\db.dump","--dbname=$env:PGDATABASE")
    Run 'python.exe' @('D:\MyApp\scripts\capture-live-files.py',"$pg\pg_restore.exe",$run,$container,
        $paths['attachments'],$paths['imports'],$paths['template-guides'])
    Run "$pg\pg_restore.exe" @('--list',"$run\db.dump") | Out-Null
    foreach ($name in $paths.Keys) { Run 'tar.exe' @('-tf',"$run\$name.tar") | Out-Null }
    $hashes = foreach ($file in 'db.dump','attachments.tar','imports.tar','template-guides.tar','source.txt') {
        (Get-FileHash -Algorithm SHA256 -LiteralPath "$run\$file").Hash.ToLowerInvariant() + '  ' + $file
    }
    [IO.File]::WriteAllText("$run\SHA256SUMS", ($hashes -join "`n") + "`n", [Text.Encoding]::ASCII)
    Rename-Item -LiteralPath $run -NewName $id
    Write-Output "Completed: $dest\$id"
} finally { $lock.Dispose() }
```

Schedule it with the same task settings as [case 1](#case-native-native).

If the DBA supplies a custom dump from the existing database container, copy that exact dump into a fresh private partial directory. Run the same host helper against it, then run all the archive, checksum and publication checks above. An older dump is more likely to reference a file that has since been deleted. A verification failure requires a fresh set. The host still needs the matching `pg_restore` client.

<a id="restore"></a>

## 7. Restore

Restore to an empty drill first. Use another database name, other directories, and another panel address. The drill must not see production tablets, LDAP, or outbound notifications. Keep the application stopped until the database and the files are both in place.

Every case above produces the same directory:

```text
db.dump
attachments.tar
imports.tar
template-guides.tar
source.txt
SHA256SUMS
```

**1. Check the set.** Use the newest complete copy from before the incident. On Linux, in that directory:

```bash
sha256sum --check SHA256SUMS
```

Every line must say OK. On Windows:

```powershell
$ErrorActionPreference = 'Stop'
$expected = @('db.dump','attachments.tar','imports.tar','template-guides.tar','source.txt')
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
SELECT storage_key, size_bytes, sha256 FROM log_sheet_template_guides ORDER BY id;
```

For each `storage_key`, the file is under the matching root, and the length and SHA-256 match. A missing file means the restore is not finished. Start one application against this database and these directories. Check `/actuator/health/readiness`, sign in, open a real photo, and upload a new file. Read the Flyway lines in the log.

**5. Return to service.** Tell the shift lead the backup time and what happened after it. Stop writers. Switch the database and all three directories together. Start one application, repeat the checks, then allow traffic. Keep the previous database and files until rollback is no longer needed. If you stop before anyone has written, put the old pair back. If anyone has written, keep those writes and reconcile them. Leave tablet queues in place. On the next connection, reconcile receipts and sheets created after the backup.

<a id="legacy"></a>

## 8. The older Docker job

[deploy/backup/logsheet-backup.sh](../deploy/backup/logsheet-backup.sh) is the previous job. `DO_DB=1` dumps through the Compose database service. `DO_FILES=1` rsyncs the attachments volume. It does not archive imports or template guides, and it does not write `SHA256SUMS`. Two timers on two hosts do not share one recovery point.

After a drill of case 3 or case 4 succeeds, disable that older timer so the two jobs do not compete for storage I/O.

<a id="retention"></a>

## 9. After the job

A good run has a directory whose name does not end in `.partial`, five payload files, `SHA256SUMS`, and an application that is up. Leave a `.partial` directory for diagnosis. Power loss can leave one behind. The next run uses a new name.

Copy a finished directory off the machine with a different account. Check the checksums there. Keep one copy that is not overwritten by the next run, and keep its key somewhere else.

An example rotation is seven daily copies, four weekly, and twelve monthly. Count only directories that passed the checks. Delete an older copy only when a checked off-host copy remains.

Drill once a month and before an upgrade. Restore into an empty target, read as the application role, open a file, and start the application. The time that takes is the recovery time. A nightly job can lose up to a day of work. That gap is the recovery point. Two failed nights make it longer.

Point-in-time recovery is a separate design: a base backup, continuous WAL shipping, and file snapshots from the same time. The DBA has to test a restore to a chosen time. The sets in this document are the nightly full copies.
