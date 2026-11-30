# LogSheet backup and recovery

Restore the database and application files from the same run. PostgreSQL stores readings, form definitions, submission state and file keys. The application host stores the file contents. Unsent readings and photos may still exist only on a tablet. Preserve the app and its local storage during recovery.

[Choose a topology](#topology) · [Prepare](#prepare) · [Linux and systemd](#linux) · [Windows and WinSW](#windows) · [Existing Docker backups](#legacy) · [Restore](#restore) · [Retention and drills](#retention)

<a id="topology"></a>

## 1. Choose the host and connection

Run the backup job on the **application host**. It can stop the application, read its files and run PostgreSQL client tools against the database. Keep PostgreSQL running. A single job coordinates both captures even on a two-server installation.

| Application | PostgreSQL | One host | Separate hosts |
|---|---|---|---|
| Native service | Native service | Read the service directories and connect to the local DB port on loopback | Read the same directories and connect to the DB host's private name and port |
| Native service | Docker | Read the service directories and connect to the published DB port on the host | Connect to the privately published port on the DB host |
| Docker | Native service | Read the app container mounts and connect from the host to the local DB | Read the same mounts and connect to the remote DB service |
| Docker | Docker | Read the app mounts and connect to the published DB port | Publish the DB port on the required private interface and connect from the app host |

- Use the [Bash job and timer](#linux) on a Linux app host and [PowerShell and Task Scheduler](#windows) on a Windows app host. The DB host can run either OS. A WinSW app with a Linux DB uses the Windows job. A systemd app with a Windows DB uses the Linux job.
- The Docker examples use a local daemon and the project's Linux containers. If the engine runs in a Linux VM on Windows Server, run the Linux job inside that VM. With a local Windows daemon running Linux containers, grant the daemon access to the backup bind path. Use Docker to read its volumes.
- Confirm the target installation, DNS name and port with the DBA. Compose names such as `db` usually resolve only inside the Compose network. The default published DB address may be loopback. Across hosts restrict the firewall and `pg_hba.conf` to the app host. Configure PostgreSQL TLS with a certificate for its hostname, then set `PGSSLMODE=verify-full` and `PGSSLROOTCERT` on the client. The supplied Compose file alone does not enable DB TLS. [Docker deployment](../deploy/README.md)

<a id="prepare"></a>

## 2. Prepare for the first run

| Recovery item | Location and handling |
|---|---|
| Application database | `pg_dump -Fc` captures data, schema, sequences, Flyway history and in-database privileges. The example database is `offline_first_db`. |
| Operator attachments | `APP_ATTACHMENTS_STORAGE_DIR`, default `./data/attachments`, mounted at `/data/attachments` in Compose. |
| Import files | `APP_IMPORT_STORAGE_PATH`, default `./data/imports`, mounted at `/data/imports`. Let active imports finish before capture. Check job state after startup. |
| Template guides | `APP_TEMPLATE_GUIDES_STORAGE_DIR`, default `./data/template-guides`, mounted at `/data/template-guides`. Include the directory even when empty. |
| Installation recovery kit | Keep an encrypted copy of the JAR or image and PWA package with versions and checksums, WinSW XML or systemd unit and environment file, Compose files and environment, PostgreSQL, firewall and nginx configuration, keys, truststore and certificates. Stage restore tools for the disconnected site. |
| Cluster roles and audit evidence | Record roles, memberships, database settings, tablespaces and grants. A DBA can export role definitions without password hashes using `pg_dumpall --roles-only --no-role-passwords --file=roles.sql`. Review and recreate the required roles on the target. Recover secrets from the site vault. Retain `ProdLog` or the logs volume under the audit policy. |

1. Read the effective settings of the **running service**. Relative paths resolve against its working directory. For Docker, inspect the three mount destinations with `docker inspect --format '{{json .Mounts}}' logsheet-app`. Adjust the examples for custom paths. Investigate a missing directory before creating it. On a new installation, create a confirmed empty directory with the application's ownership.

2. Install `pg_dump`, `pg_restore`, `psql` and `createdb` of the server's major version on the app host. Verify the client version and run the following queries against the intended installation. The backup account needs CONNECT and read access to all relevant tables and sequences, including future objects. Test a complete dump with this account. The migration owner and runtime DML role may be different.

```sql
SELECT current_database(), current_user, inet_server_addr(), inet_server_port(), version();
SELECT version, description FROM flyway_schema_history
WHERE success ORDER BY installed_rank DESC LIMIT 1;
```

For the default `public` schema, the DBA can run the following SQL in **the application database**. Replace `logsheet` in the default privileges statements with the actual object creator, such as `offline_owner`. Repeat the appropriate grants for any other schema or creator. Set the generated password at the interactive `\password logsheet_backup` prompt in psql.

```sql
CREATE ROLE logsheet_backup LOGIN;
GRANT CONNECT ON DATABASE offline_first_db TO logsheet_backup;
GRANT USAGE ON SCHEMA public TO logsheet_backup;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO logsheet_backup;
GRANT SELECT ON ALL SEQUENCES IN SCHEMA public TO logsheet_backup;
ALTER DEFAULT PRIVILEGES FOR ROLE logsheet IN SCHEMA public GRANT SELECT ON TABLES TO logsheet_backup;
ALTER DEFAULT PRIVILEGES FOR ROLE logsheet IN SCHEMA public GRANT SELECT ON SEQUENCES TO logsheet_backup;
```

3. Set `PGPASSFILE` to the absolute path of the libpq password file for the **job account**. Each entry uses `hostname:port:database:username:password`. Escape literal colons and backslashes with a backslash. Use mode `0600` on Linux and restrict the Windows ACL to the job account and recovery administrators. Match the connection host and database exactly. Add separate entries for the drill destination and recovery account.

4. Provision a backup disk outside the application data tree with room for the dump and all three archives. The job account needs service control, source read access and destination write access. Docker daemon access grants host-level control. Restrict write access to scripts, settings and scheduling units to administrators. Use separate credentials for the off-host copy.

5. Schedule downtime with the shift lead. Block new work, drain requests and imports, and stop any external writers to the DB or directories. Only one application instance should write to this database. The job stops the app, captures the dump and files, then restarts it before listing archives, hashing and transferring off-host. Measure the outage on representative data. For a shorter window, coordinate a consistent DB recovery point and file snapshots during the pause and rehearse restoring them together.

<a id="linux"></a>

## 3. Linux manual backup and systemd schedule

Mount the backup disk at `/backup` for this example. Confirm it with `findmnt /backup` and `df -h /backup`. Create `/etc/logsheet-recovery.env` owned by root with mode `0600`. The example unit runs as root. For a restricted account, delegate control of the specific app service and read access to its data.

```ini
APP_MODE=native
APP_UNIT=logsheet.service
APP_CONTAINER=logsheet-app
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

For a containerized app set `APP_MODE=docker` and use `/data/attachments`, `/data/imports` and `/data/template-guides` as the three source paths. Set `PGHOST`, port and TLS settings for a remote DB. Check the previous job's status before starting another. Each run creates a unique staging directory on the destination filesystem. Only a verified run receives its final name. Install this script at `/usr/local/sbin/logsheet-recovery-backup`, owned by root with mode `0750`.

```bash
#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${DEST:?}" "${PGDATABASE:?}" "${PGHOST:?}" "${PGUSER:?}" "${PGPASSFILE:?}"
install -d -m 0700 "$DEST"
exec 9>"$DEST/.backup.lock"
flock -n 9 || { echo "Another backup is running" >&2; exit 1; }
run=$(mktemp -d --suffix=.partial "$DEST/$(date -u +%Y%m%dT%H%M%SZ)-XXXXXX")
pg_dump --version
psql -X -w -At -v ON_ERROR_STOP=1 -c 'SELECT current_database(), current_user, version()' > "$run/source.txt"
case "$APP_MODE" in
  native)
    systemctl is-active --quiet "$APP_UNIT"
    for dir in "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR"; do test -d "$dir"; done
    stop_app() { systemctl stop "$APP_UNIT"; }
    start_app() { systemctl start "$APP_UNIT"; }
    archive() { tar -cf "$run/$1.tar" -C "$2" .; }
    ;;
  docker)
    test "$(docker inspect -f '{{.State.Status}}' "$APP_CONTAINER")" = running
    img=$(docker inspect -f '{{.Image}}' "$APP_CONTAINER")
    mounts=$(docker inspect -f '{{range .Mounts}}{{println .Destination}}{{end}}' "$APP_CONTAINER")
    for dir in "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR"; do grep -Fxq -- "$dir" <<< "$mounts"; done
    stop_app() { docker stop -t 60 "$APP_CONTAINER"; }
    start_app() { docker start "$APP_CONTAINER"; }
    archive() {
      docker run --rm --pull=never --network none --user 0:0 \
        --volumes-from "$APP_CONTAINER:ro" --mount "type=bind,src=$run,dst=/recovery" \
        --entrypoint tar "$img" -cf "/recovery/$1.tar" -C "$2" .
    }
    ;;
  *) echo "Unknown APP_MODE" >&2; exit 1 ;;
esac
trap 'start_app || { echo "Application restart failed" >&2; exit 1; }' EXIT
stop_app
pg_dump -w -Fc --file="$run/db.dump" --dbname="$PGDATABASE"
archive attachments "$ATTACH_DIR"
archive imports "$IMPORT_DIR"
archive template-guides "$GUIDE_DIR"
start_app
trap - EXIT
cd "$run"
pg_restore --list db.dump >/dev/null
for file in attachments.tar imports.tar template-guides.tar; do tar -tf "$file" >/dev/null; done
sha256sum db.dump attachments.tar imports.tar template-guides.tar source.txt > SHA256SUMS
cd "$DEST"
mv -T -- "$run" "${run%.partial}"
echo "Completed: ${run%.partial}"
```

Install both files below in `/etc/systemd/system/`. Set `AssertPathIsMountPoint` to the site's actual mount so a disconnected disk cannot redirect backups onto the system partition. Size `TimeoutStartSec` for the measured backup duration plus a margin.

```ini
# logsheet-recovery-backup.service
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

```ini
# logsheet-recovery-backup.timer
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

The timer uses host local time. `Persistent=true` catches up after downtime, which can interrupt a daytime shift. If only a fixed outage window is permitted, disable catch-up and alert the shift lead on a missed run.

<a id="windows"></a>

## 4. Windows, WinSW and Task Scheduler

Confirm the WinSW service ID with `Get-Service -Name BackendOfflineFirst`. WinSW manages the application. Task Scheduler runs the backup script. Verify `tar.exe` and PostgreSQL client tools under the scheduled task account. Supply the tools from offline installation media at a disconnected site.

Create `D:\MyApp\scripts\backup-logsheet.ps1`. Edit the service name, destination, DB account and paths for the installation. For Docker set mode to `docker` and use the three in-container paths. Use a backup bind path without commas. Store the password in `pgpass.conf`. Write the dump directly with `--file` because binary redirection in Windows PowerShell 5.1 can corrupt it.

```powershell
$ErrorActionPreference = 'Stop'
$mode = 'native'
$serviceName = 'BackendOfflineFirst'
$container = 'logsheet-app'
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

# Provision $dest with restricted ACLs on the backup disk before scheduling.
if (!(Test-Path -LiteralPath $dest -PathType Container)) { throw 'Backup destination missing' }
$lock = [IO.File]::Open((Join-Path $dest '.backup.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
try {
    $id = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N')
    $run = Join-Path $dest "$id.partial"
    $null = New-Item -ItemType Directory -Path $run
    $source = Run "$pg\psql.exe" @('-X','-w','-At','-v','ON_ERROR_STOP=1','-c',
        'SELECT current_database(), current_user, version()')
    $source | Set-Content -LiteralPath "$run\source.txt" -Encoding UTF8
    if ($mode -eq 'docker') {
        $info = (Run 'docker.exe' @('inspect',$container) | Out-String | ConvertFrom-Json)[0]
        if ($info.State.Status -ne 'running') { throw 'App container is not running' }
        foreach ($dir in $paths.Values) {
            if ($info.Mounts.Destination -cnotcontains $dir) { throw "Missing mount $dir" }
        }
    } elseif ($mode -eq 'native') {
        if ((Get-Service $serviceName).Status -ne 'Running') { throw 'App service is not running' }
        foreach ($dir in $paths.Values) {
            if (!(Test-Path -LiteralPath $dir -PathType Container)) { throw "Missing source $dir" }
        }
    } else { throw "Unknown mode $mode" }

    try {
        if ($mode -eq 'docker') { Run 'docker.exe' @('stop','-t','60',$container) }
        else {
            Stop-Service -Name $serviceName
            (Get-Service $serviceName).WaitForStatus('Stopped',[timespan]::FromMinutes(2))
        }
        Run "$pg\pg_dump.exe" @('-w','-Fc',"--file=$run\db.dump","--dbname=$env:PGDATABASE")
        foreach ($name in $paths.Keys) {
            if ($mode -eq 'native') {
                Run 'tar.exe' @('-cf',"$run\$name.tar",'-C',$paths[$name],'.')
            } else {
                Run 'docker.exe' @('run','--rm','--pull=never','--network','none','--user','0:0',
                    '--volumes-from',"${container}:ro",'--mount',"type=bind,src=$run,dst=/recovery",
                    '--entrypoint','tar',$info.Image,'-cf',"/recovery/$name.tar",'-C',$paths[$name],'.')
            }
        }
    } finally {
        if ($mode -eq 'docker') { Run 'docker.exe' @('start',$container) }
        else { Start-Service -Name $serviceName }
    }
    Run "$pg\pg_restore.exe" @('--list',"$run\db.dump") | Out-Null
    foreach ($name in $paths.Keys) { Run 'tar.exe' @('-tf',"$run\$name.tar") | Out-Null }
    $hashes = foreach ($file in 'db.dump','attachments.tar','imports.tar','template-guides.tar','source.txt') {
        (Get-FileHash -Algorithm SHA256 -LiteralPath "$run\$file").Hash.ToLowerInvariant() + '  ' + $file
    }
    [IO.File]::WriteAllText("$run\SHA256SUMS",($hashes -join "`n") + "`n",[Text.Encoding]::ASCII)
    Rename-Item -LiteralPath $run -NewName $id
    Write-Output "Completed: $dest\$id"
} finally { $lock.Dispose() }
```

In Task Scheduler choose **Create Task**, select the backup account, enable **Run whether user is logged on or not** and grant **Log on as a batch job**. Grant control over WinSW or the Docker daemon and read access to source files. For network storage use a UNC path and grant both share and NTFS permissions. A scheduled task normally cannot see a mapped drive from an interactive session.

| Tab | Setting |
|---|---|
| Triggers | Daily, for example 01:00 site time, within the approved outage window. |
| Actions | Program `C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe`, arguments `-NoProfile -NonInteractive -File "D:\MyApp\scripts\backup-logsheet.ps1"`, Start in the scripts directory. |
| Settings | Select **Do not start a new instance**. Enable catch-up after a missed run only when an outage outside the window is acceptable. Allow more time than the measured backup duration. |
| Verification | Run the task under its configured account. Check for `LastTaskResult` zero, the finalized directory and restored app readiness. Inspect task History and TaskScheduler/Operational on failure. Capture script output and errors in an administrator-only log. |

<a id="legacy"></a>

## 5. Recovering from the existing Docker job

The existing [script](../deploy/backup/logsheet-backup.sh), [service](../deploy/backup/logsheet-backup.service) and [timer](../deploy/backup/logsheet-backup.timer) run on the Linux Docker host. `DO_DB=1` writes through Compose service `db` to the `/backups` bind and collects `db.dump`. `DO_FILES=1` copies the app volume to `attachments/` with rsync. Split deployments traditionally set `DO_FILES=0` on the DB host and `DO_DB=0` on the app host. Independent timers do not guarantee a shared recovery point. These jobs omit imports, template guides and the new manifest.

Collect the verified dump and the **complete attachments tree** from the corresponding hosts into staging. Compare attachment keys and hashes with DB records. Document missing files, active imports and missing guides before cutover. Each completed rsync tree should be independently readable even when unchanged files share hard links. After a successful drill with the new procedure, retire the old timer to avoid overlapping jobs.

If PostgreSQL client tools cannot be installed on the app host, a DBA can run the following on the containerized DB host in the same app outage window. Choose a unique file name per run. Restrict the `/backups` bind and grant write access to the executing identity. Check the exit status after each command in Bash or PowerShell and abort the run on failure.

```text
docker exec logsheet-db pg_dump -w -U postgres -d offline_first_db -Fc --file=/backups/RUN-ID.dump
docker exec logsheet-db pg_restore --list /backups/RUN-ID.dump
docker cp logsheet-db:/backups/RUN-ID.dump ./db.dump
```

Use the site's configured backup role. If the socket requires a password, mount a private passfile for the executing user. Transfer the dump over the management network into staging for **the same run** on the app host and compare SHA-256 at both ends. Archive all three app paths during that outage using the Linux or Windows procedure above. Publish only after verifying all four files. Copying a live PostgreSQL volume does not produce a consistent physical backup.

<a id="restore"></a>

## 6. Restore procedure

**Restore to an isolated destination first.** Use separate database names, directories, volumes and panel addresses. Isolate the drill from real tablets, production LDAP, notifications and outbound services. Keep the app stopped until the data is restored. Stage a compatible JAR or image and the destination connection settings.

**1. Select and verify the recovery set.** Retrieve the last healthy off-host set before the incident. Match its UTC timestamp and source to the incident. From the set directory run `sha256sum --check SHA256SUMS` on Linux and require OK for all five files. On Windows use the following commands in the same directory.

```powershell
$ErrorActionPreference = 'Stop'
$expected = @('db.dump','attachments.tar','imports.tar','template-guides.tar','source.txt')
$rows = @(Get-Content -LiteralPath SHA256SUMS)
if ($rows.Count -ne $expected.Count) { throw 'Incomplete manifest' }
for ($i=0; $i -lt $expected.Count; $i++) {
    $file = $expected[$i]
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $file).Hash
    if ($rows[$i] -ine "$hash  $file") { throw "Checksum mismatch: $file" }
}
```

Compare transferred files against a trusted manifest at the protected destination. An attacker who can change both local files and their manifest can replace both.

**2. Create a fresh database.** Arrange a compatible PostgreSQL major version, locale, encoding, extensions, original roles and memberships with the DBA. The drill uses `logsheet_drill`, an authorized restore account `postgres` and example source owner `logsheet`. Substitute the real owner. Split-role deployments typically use `offline_owner` and a DML-only app role. Restore database-level CONNECT and site settings. Use drill credentials. Run from the backup directory, checking each exit status.

Explicitly select the **destination** host, port and passfile. In Bash use `export PGHOST=db-drill.site PGPORT=5432 PGPASSFILE=/etc/logsheet-drill.pgpass`. In PowerShell use the following settings. Add the actual PostgreSQL bin directory to the session PATH if necessary.

```powershell
$env:PGHOST = 'db-drill.site'
$env:PGPORT = '5432'
$env:PGPASSFILE = 'D:\Recovery\secrets\drill-pgpass.conf'
```

```text
createdb -w -U postgres --template=template0 --owner=logsheet logsheet_drill
pg_restore --list db.dump
pg_restore -w -U postgres --dbname=logsheet_drill --exit-on-error --single-transaction db.dump
psql -X -w -U postgres -d logsheet_drill -c "SELECT current_database(), current_user, count(*) FROM log_sheets"
```

The same client commands work on Linux and Windows. On Windows you may also use the full executable paths. For Docker without host tools, copy the dump to the **drill container** with `docker cp db.dump logsheet-db:/tmp/logsheet-drill.dump`. Prefix `createdb`, `pg_restore` and `psql` with `docker exec logsheet-db` and use `/tmp/logsheet-drill.dump`. Remove the temporary dump after verification. Keep restores outside `initdb/`. If restore fails, resolve the cause and retry in a fresh database.

For a legacy plain SQL dump use `psql -X -w -U postgres -d logsheet_drill -v ON_ERROR_STOP=1 --file=backup.sql` against the fresh DB. For `.sql.gz`, decompress locally and verify gzip succeeded first. After the SQL completes, restore files and test runtime access.

The archive records table owners. Preserve ownership when restoring under the original role names. Running as postgres with `--no-owner` can leave objects owned by the restore account. If names change, agree a role mapping with the DBA. For a single-owner database use `--no-owner --role=NEW_OWNER` only after provisioning the owner and SET ROLE rights. ACLs may still name old roles. If intentionally using `--no-acl`, reapply all grants and default privileges and test as the runtime account. Verify schema, DML and sequence permissions and the separate migration identity in split-role installations. [PostgreSQL role setup](../README.md)

**3. Restore files into empty destinations.** Run the examples from the verified recovery set. Inspect archive members for relative paths confined to the expected tree. Only extract trusted archives. Use fresh staging directories to avoid mixing previous files with restored ones.

On Linux with systemd, run as an administrator and substitute the service's actual owner.

```bash
set -eu
stage=/srv/logsheet-drill/data
mkdir -m 0750 "$stage"    # parent exists; fail if staging already exists
for name in attachments imports template-guides; do
  install -d -m 0750 "$stage/$name"
  tar --no-same-owner -xf "$name.tar" -C "$stage/$name"
done
chown -R logsheet:logsheet "$stage"
```

On Windows with WinSW, create the staging parent first with a restricted ACL.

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

Grant the WinSW service account Modify on staging and recovery administrators Full Control. Verify with `icacls D:\Recovery\drill-data`. Point all three storage settings to the recovered directories. For Docker bind mounts restore the host paths and map them to their respective `/data/…` destinations. Grant the image's UID/GID (`10001:10001`) access to read existing files and create new ones.

**Named Docker volumes on either OS.** Create a fresh volume per archive. Check `docker volume ls` before choosing a name because `volume create` also succeeds for an existing name. Substitute the absolute set path on the daemon host for `/ABS/RUN`, for example `E:\Backup\logsheet\RUN-ID` in PowerShell. Use the site's locally available recovery image. The example uses `logsheet-backend:1.0.3`.

```text
docker volume create drill_attachments
docker run --rm --pull=never --network none --user 0:0 --mount "type=volume,src=drill_attachments,dst=/restore" --mount "type=bind,src=/ABS/RUN,dst=/recovery,readonly" --entrypoint sh logsheet-backend:1.0.3 -ec "tar -xf /recovery/attachments.tar -C /restore && chown -R 10001:10001 /restore"
```

Repeat for `imports.tar → drill_imports` and `template-guides.tar → drill_guides`. In drill Compose, map `attachments`, `imports` and `guides` with `external: true` and `name: drill_…`. Isolate the logs volume, container name and port as well. Before starting, verify the DB target, `docker compose config --volumes` and the created container's mounts. Archives use relative paths, so you can restore across operating systems and runtimes after assigning permissions for the destination service.

**4. Accept or reject the restore.** Connect with the actual app account. Compare migration version and counts against source records for the chosen run, and include template guides in file verification.

```sql
SELECT version, description FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;
SELECT status, count(*) FROM log_sheets GROUP BY status ORDER BY status;
SELECT count(*) AS attachments, coalesce(sum(size_bytes), 0) AS bytes FROM attachments;
SELECT storage_key, size_bytes, sha256 FROM attachments ORDER BY id;
SELECT storage_key, size_bytes, sha256 FROM log_sheet_template_guides ORDER BY id;
```

For each row of the last two queries, check the storage key beneath the correct root, file length and SHA-256. Page through large datasets by cursor or ID range. A missing file makes the restore incomplete. Start one application instance against the restored DB and files. Check `/actuator/health/readiness`, panel login, sheet and form counts, opening a real photo, uploading and reading a new attachment, and Flyway startup logs. A new write exposes ACL errors an old file can mask.

**5. Return to service.** Tell the shift lead the recoverable timestamp and gap to the incident. Block writers and incoming work, and preserve any recoverable current state. Switch the DB and all three storage locations together, start one app instance and repeat readiness and read checks before reopening traffic. Keep the old DB and files through the rollback window. If verification fails before traffic resumes, stop the app and revert both sides. If any writes have arrived, preserve and reconcile them with operations before rollback. Keep tablet queues intact and reconcile receipts, conflicts and work issued after the backup timestamp on reconnect.

<a id="retention"></a>

## 7. Monitoring, retention and drills

- Require the final directory, complete archives, verified hashes and application readiness. Keep `.partial` for diagnosis. On disk, permission, TLS or connectivity failure, check the app and destination before retrying with a fresh run. Power loss or forced termination can prevent cleanup. Monitor readiness and age of the last completed set independently.
- Transfer completed sets to encrypted off-host storage on the site network or offline media using separate credentials. Verify the destination manifest. Keep an immutable or disconnected copy and protect its recovery key separately. Rehearse recovery from that copy.
- An example rotation keeps seven daily, four weekly and twelve monthly sets. Agree retention, capacity and schedule with operations. Count only verified complete sets. Expire older copies after verifying an off-host copy and a remaining healthy recovery point.
- Run a drill monthly and before upgrades. Restore to a fresh target, read data as the app user, reconcile files, start the app and record time to recovery (RTO). The interval between healthy sets determines normal exposure (RPO). A nightly job can lose almost a day. Consecutive failures extend the gap.
- For point-in-time recovery, the DBA must design and test a physical base backup, continuous WAL archiving and recovery to a target time. Pair this with versioned files or storage snapshots for the same time. Check WAL transfer lag, file retention and key availability against the agreed RPO.
