# بک‌آپ و بازیابی سامانهٔ لاگ‌شیت

برای بازیابی یک شیفت، **دیتابیس و فایل‌های همان نوبت** را کنار هم برگردانید. PostgreSQL مقدارها، نسخهٔ فرم، وضعیت ارسال و کلید فایل را نگه می‌دارد. بایت‌های فایل روی سرور برنامه هستند. روی تبلتی که هنوز همگام نشده، پاسخ و عکس ممکن است فقط روی همان دستگاه موجود باشد. قبل از تعمیر، اپ یا دادهٔ محلی تبلت را پاک نکنید.

[انتخاب سناریو](#topology) · [آماده‌سازی](#prepare) · [لینوکس و systemd](#linux) · [ویندوز و WinSW](#windows) · [نسخه‌های قدیمی Docker](#legacy) · [بازیابی و آزمون](#restore) · [نگهداری و پایش](#retention)

<a id="topology"></a>

## ۱. کدام دستور را روی کدام ماشین اجرا کنم؟

**هماهنگ‌کننده را روی میزبان برنامه اجرا کنید.** همان ماشین فایل‌ها را می‌بیند، برنامه را متوقف می‌کند و با ابزارهای کلاینت PostgreSQL از دیتابیس dump می‌گیرد. PostgreSQL در طول بک‌آپ روشن می‌ماند. در دو سرور، یک ساعت و یک job برای هر دو نیمه کافی است.

| روش اجرای برنامه | PostgreSQL | یک سرور | دو سرور |
|---|---|---|---|
| سرویس عادی | سرویس عادی | فایل‌ها از مسیرهای سرویس، اتصال DB به loopback و پورت واقعی | همان مسیرها، اتصال DB به نام خصوصی سرور دیتابیس |
| سرویس عادی | Docker | همان فایل‌ها، اتصال به پورت منتشرشدهٔ DB روی میزبان | همان فایل‌ها، اتصال به نام و پورت خصوصی منتشرشدهٔ میزبان DB |
| Docker | سرویس عادی | فایل‌ها از mountهای کانتینر برنامه، اتصال کلاینت میزبان به DB محلی | همان mountها، اتصال کلاینت به سرور DB |
| Docker | Docker | همان mountها، کلاینت از آدرس و پورت منتشرشدهٔ DB استفاده می‌کند | همان mountها، روی سرور DB پورت فقط روی رابط موردنیاز منتشر می‌شود |

- برنامه روی **لینوکس** باشد، [اسکریپت Bash و timer](#linux) را اجرا کنید. برنامه روی **ویندوز** باشد، [PowerShell و Task Scheduler](#windows) را اجرا کنید. سیستم‌عامل سرور DB در انتخاب اسکریپت نقشی ندارد. برای مثال WinSW با PostgreSQL لینوکسی همان دستور ویندوز و systemd با PostgreSQL ویندوزی همان دستور لینوکس را دارد.
- در نمونه‌های Docker، daemon محلی و **کانتینر لینوکسی** پروژه فرض شده است. اگر Docker واقعاً داخل VM لینوکسی روی Windows Server اجرا می‌شود، آن VM میزبان کانتینر است. راهنمای لینوکس را داخل VM اجرا کنید. روی Docker با daemon محلی ویندوز و Linux containers، مسیر bind بک‌آپ باید برای daemon قابل دسترسی باشد. مسیر mountpoint داخلی VM را از ویندوز کپی نکنید.
- در شبکهٔ مشترک سازمان، نام، پورت و اثر انگشت نصب را با DBA تطبیق دهید. نام Compose مانند `db` معمولاً از شِل میزبان resolve نمی‌شود. با تنظیمات ارسال‌شدهٔ پروژه، bind پیش‌فرض DB می‌تواند فقط loopback باشد. برای دو سرور دسترسی آی‌پی میزبان برنامه را در فایروال و `pg_hba.conf` محدود کنید. برای TLS بین دو میزبان، ابتدا PostgreSQL را با گواهی نام سرور پیکربندی کنید، سپس در کلاینت `PGSSLMODE=verify-full` و `PGSSLROOTCERT` را بدهید. نمونهٔ Compose به‌تنهایی TLS دیتابیس را فعال نمی‌کند. [تنظیمات Docker](../deploy/README.md)

<a id="prepare"></a>

## ۲. پیش از اولین اجرا

| چه چیزی | محل و نحوهٔ نگهداری |
|---|---|
| تمام DB برنامه | `pg_dump -Fc` شامل داده، schema، sequence، تاریخچهٔ Flyway و مجوزهای داخل دیتابیس. نام دیتابیس نمونه `offline_first_db` است. |
| فایل‌های اپراتور | `APP_ATTACHMENTS_STORAGE_DIR`، پیش‌فرض `./data/attachments`، در Compose برابر `/data/attachments`. |
| فایل‌های import | `APP_IMPORT_STORAGE_PATH`، پیش‌فرض `./data/imports`، در Compose برابر `/data/imports`. پیش از بک‌آپ صبر کنید import فعال تمام شود. پس از بوت وضعیت job را بررسی کنید. |
| راهنمای قالب | `APP_TEMPLATE_GUIDES_STORAGE_DIR`، پیش‌فرض `./data/template-guides`، در Compose برابر `/data/template-guides`. پوشهٔ خالی هم در مجموعه ثبت شود. |
| بازسازی نصب | جدا و رمزگذاری‌شده نگه دارید. نسخه و checksum فایل JAR یا image و بستهٔ PWA، XML سرویس WinSW یا unit و EnvironmentFile، فایل‌های Compose و env، پیکربندی PostgreSQL و فایروال، nginx، کلیدها، truststore و گواهی‌ها. یک نسخه از ابزارهای restore را هم برای سایت بدون اینترنت آماده کنید. |
| نقش‌های کلاستر و شواهد ممیزی | DBA فهرست roleها، عضویت‌ها، تنظیمات سطح دیتابیس، tablespace و grantها را نگه دارد. برای خروجی نقش‌ها بدون hash گذرواژه، با حساب DBA از `pg_dumpall --roles-only --no-role-passwords --file=roles.sql` استفاده کنید. فقط نقش‌های موردنیاز را پس از بررسی روی مقصد بازسازی کنید. اسرار از مخزن امن سایت برگردند. `ProdLog` یا volume لاگ را طبق سیاست ممیزی جداگانه نگه دارید. |

۱. مسیرها را از تنظیمات **سرویس در حال کار** بخوانید. مسیر نسبی به WorkingDirectory مربوط است. در Docker با `docker inspect --format '{{json .Mounts}}' logsheet-app` مقصد هر سه mount را ببینید. نمونه‌ها حجم نام‌دار و bind mount را از همان کانتینر می‌خوانند. اگر برنامه مسیر سفارشی دارد، مسیر اسکریپت را تطبیق دهید. پوشهٔ گمشده یا volume اشتباه را با ساختن یک پوشهٔ خالی پنهان نکنید. برای نصب تازه، پس از تأیید مسیر و خالی‌بودن واقعی، پوشه را با مالک برنامه آماده کنید.

۲. روی میزبان برنامه `pg_dump`، `pg_restore`، `psql` و `createdb` هم‌نسخهٔ major سرور نصب کنید. نسخهٔ کلاینت و خروجی دستور زیر را با نصب موردنظر مقایسه کنید. حساب بک‌آپ به CONNECT و خواندن همهٔ داده‌ها و sequenceهای لازم، از جمله اشیای آینده، نیاز دارد. روی محیط واقعی یک dump کامل با همان حساب بگیرید. حساب DML محدود و حساب مالک migration ممکن است جدا باشند.

```sql
SELECT current_database(), current_user, inet_server_addr(), inet_server_port(), version();
SELECT version, description FROM flyway_schema_history
WHERE success ORDER BY installed_rank DESC LIMIT 1;
```

برای نصب با schema پیش‌فرض `public`، DBA می‌تواند با `psql` متصل به **دیتابیس برنامه** این الگو را استفاده کند. نقش `logsheet` در خط‌های آخر باید هویتی باشد که واقعاً جدول‌های جدید را ایجاد می‌کند (در نصب split-role ممکن است `offline_owner` باشد). برای schema یا سازندهٔ دیگری که در همین DB داده دارد، grant متناظر لازم است. گذرواژهٔ تولیدی را در اعلان تعاملی `\password logsheet_backup` وارد کنید.

```sql
CREATE ROLE logsheet_backup LOGIN;
GRANT CONNECT ON DATABASE offline_first_db TO logsheet_backup;
GRANT USAGE ON SCHEMA public TO logsheet_backup;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO logsheet_backup;
GRANT SELECT ON ALL SEQUENCES IN SCHEMA public TO logsheet_backup;
ALTER DEFAULT PRIVILEGES FOR ROLE logsheet IN SCHEMA public GRANT SELECT ON TABLES TO logsheet_backup;
ALTER DEFAULT PRIVILEGES FOR ROLE logsheet IN SCHEMA public GRANT SELECT ON SEQUENCES TO logsheet_backup;
```

۳. رمز را در فایل گذرواژهٔ libpq مخصوص **حساب اجراکنندهٔ job** ذخیره کنید. قالب یک خط `hostname:port:database:username:password` است. `:` و `\` در مقدار با بک‌اسلش escape می‌شوند. روی لینوکس فایل `0600`، روی ویندوز ACL محدود به حساب job و مدیران بازیابی باشد. `PGPASSFILE` را به مسیر مطلق آن بدهید. نام میزبان و دیتابیس باید عین اتصال باشند. برای restore، مدخل جدا برای مقصد آزمایش و کاربر DBA لازم است.

۴. یک دیسک بک‌آپ با فضای کافی برای dump و هر سه آرشیو آماده کنید. مقصد بیرون از مسیر دادهٔ برنامه باشد. حساب job باید بتواند سرویس را stop/start کند، منابع را بخواند و در مقصد بنویسد. در Docker دسترسی به daemon در حد مدیریت میزبان است. نوشتن روی فایل اسکریپت، تنظیمات و واحد زمان‌بندی فقط برای مدیر مجاز باشد. نسخهٔ خارج از میزبان را با اعتبارنامهٔ جدا نگه دارید.

۵. **نقطهٔ مشترک بازیابی** در نمونه‌های زیر مستلزم یک وقفهٔ برنامه است. زمان را با شیفت هماهنگ کنید، ورود کار تازه را ببندید، اتمام درخواست‌ها و importها را بررسی کنید و نویسنده‌های بیرونی DB یا پوشه‌ها را نیز متوقف کنید. فقط یک نمونهٔ برنامه باید به این DB بنویسد. سپس job برنامه را متوقف می‌کند، DB و فایل‌ها را می‌خواند و برنامه را دوباره بالا می‌آورد. خواندن فهرست آرشیو، checksum و انتقال خارج از میزبان به توقف نیاز ندارد. اگر زمان کپی بزرگ است، طول وقفه را اندازه بگیرید. برای وقفهٔ کوتاه‌تر، DBA و تیم ذخیره‌سازی باید snapshot سازگار فایل‌ها و نقطهٔ DB را در همان بازهٔ توقف بگیرند و بازیابی ترکیبی را ثابت کنند.

<a id="linux"></a>

## ۳. لینوکس، اجرای دستی و زمان‌بندی با systemd

در نمونهٔ زیر مقصد یک دیسک محلی mountشده در `/backup` است. ابتدا با `findmnt /backup` و `df -h /backup` مقصد را کنترل کنید. فایل `/etc/logsheet-recovery.env` را با مالک root و حالت `0600` بسازید. بک‌آپ با حساب root سرویس اجرا می‌شود. برای نصب با حساب محدود، مجوز stop/start همان سرویس و مجوز خواندن داده‌ها را جداگانه واگذار کنید.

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

برای اپ Docker مقدار `APP_MODE=docker` و سه مسیر را به `/data/attachments`، `/data/imports` و `/data/template-guides` تغییر دهید. برای DB راه دور، `PGHOST`، پورت و تنظیمات TLS نصب را تنظیم کنید. اگر یک کپی بک‌آپ مانده از اجرای قبلی موجود است، ابتدا وضعیت همان job را بررسی کنید. برای هر اجرا یک پوشهٔ موقت یکتا در همان فایل‌سیستم مقصد ساخته می‌شود. تنها پوشه‌ای که بررسی آن تمام شده نام نهایی می‌گیرد. اسکریپت را در `/usr/local/sbin/logsheet-recovery-backup` با مالک root و حالت `0750` نصب کنید.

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

دو فایل زیر را در `/etc/systemd/system/` بسازید. `AssertPathIsMountPoint` جلوی نوشتن روی پارتیشن سیستم را در صورت جداشدن دیسک نمونه می‌گیرد. آن را با mount واقعی نصب هماهنگ کنید. `TimeoutStartSec` را با زمان واقعی بک‌آپ و حاشیهٔ امن تنظیم کنید.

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

ساعت timer به وقت میزبان است. `Persistent=true` اجرای ازدست‌رفته را پس از روشن‌شدن جبران می‌کند. این می‌تواند در شیفت روز وقفه ایجاد کند؛ اگر وقفه فقط در پنجرهٔ مشخص مجاز است، جبران را غیرفعال و اجرای ازدست‌رفته را به مسئول شیفت اعلام کنید.

<a id="windows"></a>

## ۴. ویندوز، WinSW و زمان‌بندی با Task Scheduler

شناسهٔ سرویس در XML نمونه `BackendOfflineFirst` است. با `Get-Service -Name BackendOfflineFirst` بررسی کنید. WinSW برنامه را اداره می‌کند و Scheduled Task اسکریپت بک‌آپ را اجرا می‌کند. وجود `tar.exe` و ابزارهای PostgreSQL را در **همان حساب task** کنترل کنید. برای ماشین بدون دسترسی عمومی، این ابزارها را از بستهٔ آفلاین نصب کنید.

فایل `D:\MyApp\scripts\backup-logsheet.ps1` را بسازید. مسیرهای ابتدای آن، نام سرویس، مقصد و حساب DB را مطابق سایت تغییر دهید. برای اپ Docker مقدار mode را به `docker` و مسیرهای جدول را به مسیرهای داخل کانتینر تغییر دهید. مسیرهای نمونهٔ Docker برای bind بک‌آپ نباید کاما داشته باشند. رمز در `pgpass.conf` باشد. فایل مقصد dump مستقیماً با `--file` نوشته می‌شود؛ ریدایرکت خروجی باینری در Windows PowerShell 5.1 می‌تواند آن را خراب کند.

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

**نصب task.** در Task Scheduler گزینهٔ **Create Task** را انتخاب کنید. حساب مخصوص بک‌آپ، «Run whether user is logged on or not» و حق **Log on as a batch job** را تنظیم کنید. این حساب باید دسترسی کنترل WinSW یا daemon و خواندن فایل‌ها داشته باشد. برای مسیر اشتراکی از UNC و حسابی با مجوز share و NTFS استفاده کنید؛ mapped drive نشست کاربر معمولاً در task موجود نیست.

| تب | مقدار |
|---|---|
| Triggers | Daily، مثلاً 01:00 به وقت سایت، در پنجرهٔ توقف تأییدشده |
| Actions | Program برابر `C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe`، Arguments برابر `-NoProfile -NonInteractive -File "D:\MyApp\scripts\backup-logsheet.ps1"`، Start in برابر پوشهٔ scripts |
| Settings | «If the task is already running: Do not start a new instance». گزینهٔ اجرای پس از زمان ازدست‌رفته فقط وقتی مجاز است که توقف خارج از ساعت هم پذیرفته باشد. مهلت اجرا از زمان واقعی بک‌آپ بیشتر باشد. |
| بررسی | یک بار با **Run** و همان حساب task اجرا کنید. پس از پایان، LastTaskResult باید صفر باشد، پوشهٔ نهایی وجود داشته باشد و readiness برنامه دوباره پاسخ دهد. برای خطا History و TaskScheduler/Operational را ببینید؛ در میزبان واقعی خروجی و خطای اسکریپت را در لاگ محدود به مدیر ثبت کنید. |

<a id="legacy"></a>

## ۵. اگر قبلاً job داکری مخزن را نصب کرده‌اید

[اسکریپت](../deploy/backup/logsheet-backup.sh)، [واحد سرویس](../deploy/backup/logsheet-backup.service) و [timer](../deploy/backup/logsheet-backup.timer) روی **میزبان لینوکسی daemon** اجرا می‌شوند. در حالت معمول `DO_DB=1` داخل سرویس Compose به نام `db` می‌نویسد و فایل `db.dump` را از bind مربوط به `/backups` برمی‌دارد. `DO_FILES=1` پوشهٔ `attachments/` را با rsync از volume برنامه کپی می‌کند. در نصب دوسروری convention قدیمی روی میزبان DB برابر `DO_FILES=0` و روی میزبان برنامه برابر `DO_DB=0` است. اجرای جداگانه با timerهای مستقل، زمان مشترک تضمین‌شده، پوشهٔ imports، راهنمای قالب یا manifest راهنمای جدید را تولید نمی‌کند.

برای بازیابی آن مجموعه، dump معتبر و **درخت کامل** attachments را از هر دو میزبان در staging جمع کنید. نسخهٔ ضمیمه‌ها را با کلید و هش ردیف‌های DB بررسی کنید. کمبود فایل، import جاری و راهنمای قالب را پیش از تغییر مسیر تولید ثبت کنید. هاردلینک‌های rsync فقط فضای فایل‌های تکراری را کم می‌کنند؛ هر پوشهٔ کامل‌شده باید جدا قابل خواندن باشد. پس از موفقیت یک مانور با روش جدید، timer قبلی را از زمان‌بندی خارج کنید تا دو job هم‌زمان برنامه را اداره نکنند.

اگر نصب ابزار PostgreSQL روی میزبان برنامه مقدور نیست، در همان پنجرهٔ توقف برنامه، DBA می‌تواند روی میزبان DB داکری از روش زیر استفاده کند. نام فایل نمونه را برای هر نوبت یکتا کنید. `/backups` باید bind محدود و قابل نوشتن برای حساب اجرا باشد. دستورها در Bash و PowerShell قابل استفاده‌اند. هر دستور باید موفق شود؛ خطا پایان اجرای آن نوبت است.

```text
docker exec logsheet-db pg_dump -w -U postgres -d offline_first_db -Fc --file=/backups/RUN-ID.dump
docker exec logsheet-db pg_restore --list /backups/RUN-ID.dump
docker cp logsheet-db:/backups/RUN-ID.dump ./db.dump
```

با نقش بک‌آپ پیکربندی‌شدهٔ سایت اجرا کنید. اگر اتصال socket رمز می‌خواهد، passfile داخل کانتینر را فقط برای کاربر اجرا mount کنید. dump را از شبکهٔ مدیریت به پوشهٔ موقت **همان نوبت** روی میزبان برنامه منتقل و دو طرف SHA-256 را مقایسه کنید. دستورهای آرشیو سه مسیر بخش لینوکس یا ویندوز را در همان توقف اجرا کنید. مجموعه پس از کنترل چهار فایل منتشر شود. یک کپی آنلاینِ جداگانه از volume زندهٔ PostgreSQL جای dump یا physical backup سازگار را نمی‌گیرد.

<a id="restore"></a>

## ۶. بازیابی مرحله‌به‌مرحله

**اول در مقصد جدا بازیابی کنید.** نام DB، پوشه‌ها، volumeها و آدرس پنل آزمایش را از تولید جدا کنید. برای مانور بهتر است PostgreSQL و برنامه در شبکهٔ آزمایش باشند و دسترسی به تبلت‌های واقعی، اعلان‌ها، LDAP عملیاتی و سرویس‌های خروجی بسته باشد. اپ را تا پایان بازیابی خاموش نگه دارید. یک JAR/image سازگار با زمان بک‌آپ و مشخصات اتصال مقصد آماده کنید.

**۱. مجموعه را انتخاب و کنترل کنید.** آخرین نوبت سالم پیش از رخداد را از نسخهٔ خارج از میزبان بردارید؛ زمان UTC و نصب مبدأ را با incident تطبیق دهید. در لینوکس داخل پوشهٔ مجموعه `sha256sum --check SHA256SUMS` را اجرا کنید. هر پنج فایل باید OK باشند. در ویندوز داخل همان پوشه اجرا کنید:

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

برای فایل‌های منتقل‌شده، هش را با manifest مورد اعتماد در مقصد امن مقایسه کنید. manifest محلی همراه فایل‌های قابل‌ویرایش به‌تنهایی اصالت فرستنده را ثابت نمی‌کند.

**۲. دیتابیس تازه بسازید.** با DBA، major سازگار PostgreSQL، locale/encoding، extensionها، نقش‌های مالک و اجرا و عضویت‌های اصلی را روی مقصد فراهم کنید. نام DB در مثال زیر عمداً `logsheet_drill` است. کاربر `postgres` نمونهٔ حساب مجاز بازیابی و `logsheet` نمونهٔ **مالک واقعی مبدأ** است؛ با نقشِ ثبت‌شدهٔ سایت جایگزین کنید. در الگوی split-role مالک معمولاً `offline_owner` است و کاربر برنامه فقط DML دارد. برای DB جدید حق CONNECT و سایر تنظیمات سطح دیتابیس را عین نصب اصلی اعمال کنید. هنگام مانور از رمزهای محیط آزمایش استفاده کنید. از پوشهٔ بک‌آپ با `PGHOST`، `PGPORT` و `PGPASSFILE` **مقصد** و با بررسی exit code هر خط:

پیش از اجرای دستورها می‌توانید مقصد را در نشست مانور صریحاً تعیین کنید. نمونهٔ Bash برابر `export PGHOST=db-drill.site PGPORT=5432 PGPASSFILE=/etc/logsheet-drill.pgpass` است. در PowerShell از سه خط زیر استفاده کنید. اگر مسیر ابزارها در PATH نیست، مسیر bin واقعی نصب را هم به ابتدای PATH همان نشست اضافه کنید.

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

دستورها در Linux و Windows یکسان‌اند؛ در ویندوز مسیر bin PostgreSQL را به PATH نشست اضافه کنید یا نام کامل exe را بدهید. در مقصد Docker بدون کلاینت میزبان، dump را با `docker cp db.dump logsheet-db:/tmp/logsheet-drill.dump` به **کانتینر مقصد آزمایش** منتقل کنید، دستورهای `createdb`، `pg_restore` و `psql` را با پیشوند `docker exec logsheet-db` و مسیر `/tmp/logsheet-drill.dump` اجرا و فایل موقت را پس از تأیید بازیابی پاک کنید. restore را در `initdb/` قرار ندهید. پس از شکست restore، علت را برطرف و در یک DB تازه تکرار کنید.

اگر تنها نسخهٔ قدیمی شما SQL متنی است، آن را در همان DB تازه با `psql -X -w -U postgres -d logsheet_drill -v ON_ERROR_STOP=1 --file=backup.sql` وارد کنید. برای `.sql.gz` ابتدا با ابزار محلی فایل را باز کنید و موفقیت بازشدن gzip را کنترل کنید. در هر دو حالت بعد از موفقیت SQL، بازیابی فایل‌ها و آزمون دسترسی لازم است.

مالک جدول‌ها از dump می‌آید. در بازیابی هم‌نام، از اجرای `--no-owner` با حساب postgres پرهیز کنید، چون جدول‌های ساخته‌شده ممکن است در مالکیت حساب اجرایی بمانند. اگر نام مالک عوض شده، نقش‌ها را با DBA نگاشت کنید؛ برای مدل تک‌مالک می‌توان پس از آماده‌سازی owner و مجوز SET ROLE از `--no-owner --role=NEW_OWNER` استفاده کرد. ACLها هنوز ممکن است نام‌های قدیمی داشته باشند؛ اگر عمداً `--no-acl` داده‌اید، تمامی grantها و default privileges باید بازاعمال و با نقش واقعی برنامه آزموده شوند. در مدل split-role، دسترسی به schema، DML و sequenceها و اجازهٔ مهاجرت برای هویت Flyway را جدا بررسی کنید. [مدل نقش‌های PostgreSQL](../README.md)

**۳. فایل‌ها را در مسیر خالی بازیابی کنید.** در نمونه‌های زیر working directory همان مجموعهٔ تأییدشده است. فقط آرشیو مورد اعتماد را باز کنید؛ فهرست هر آرشیو باید مسیر نسبی در همان درخت باشد. پوشه‌های مقصد باید تازه باشند تا فایل باقیمانده از نصب دیگری با این نوبت مخلوط نشود.

لینوکس، برای اپ systemd (به‌عنوان مدیر و با مالک واقعی سرویس):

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

ویندوز، برای WinSW (پوشهٔ والد staging را قبلاً با ACL محدود بسازید):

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

به حساب واقعی WinSW روی staging دسترسی Modify و به مدیر بازیابی Full Control بدهید. برای نمونه با `icacls D:\Recovery\drill-data` نتیجه را کنترل کنید. سه متغیر storage برنامهٔ بازیابی را به پوشه‌های متناظر اشاره دهید. برای bind mountهای Docker نیز می‌توان همین مسیرهای میزبان را بازیابی و در Compose مقصد به مسیرهای `/data/…` متصل کرد. مالک/ACL باید برای UID/GID برنامه (`10001:10001` در ایمیج پروژه) امکان خواندن و ساخت فایل جدید بدهد.

**برای volume نام‌دار Docker در هر دو سیستم‌عامل**، برای هر سه آرشیو یک volume **تازه** بسازید. یک نمونه برای attachments در زیر است. ابتدا با `docker volume ls` از آزاد بودن نام مطمئن شوید؛ `volume create` برای نام موجود هم موفق می‌شود. `/ABS/RUN` را با مسیر مطلق پوشهٔ مجموعه روی میزبان daemon عوض کنید (مثلاً `E:\Backup\logsheet\RUN-ID` در PowerShell). نام یا شناسهٔ ایمیج بازیابی‌شده در مثال `logsheet-backend:1.0.3` است. از همان نسخهٔ موجود در سایت استفاده کنید.

```text
docker volume create drill_attachments
docker run --rm --pull=never --network none --user 0:0 --mount "type=volume,src=drill_attachments,dst=/restore" --mount "type=bind,src=/ABS/RUN,dst=/recovery,readonly" --entrypoint sh logsheet-backend:1.0.3 -ec "tar -xf /recovery/attachments.tar -C /restore && chown -R 10001:10001 /restore"
```

همین کار را برای `imports.tar → drill_imports` و `template-guides.tar → drill_guides` تکرار کنید. در Compose آزمایش، در بخش `volumes:` برای کلیدهای `attachments`، `imports` و `guides` نام واقعی را با `external: true` و `name: drill_…` بدهید. volume لاگ و نام کانتینر/پورت را هم از تولید جدا کنید. قبل از اولین start، اتصال دیتابیس و نتیجهٔ `docker compose config --volumes` و سپس mountهای کانتینر ایجادشده را بررسی کنید. مبدأ و مقصد restore می‌توانند سیستم‌عامل یا runtime متفاوت داشته باشند؛ آرشیوها مسیر نسبی دارند و مجوز نوشتن با هویت سرویس مقصد بازسازی می‌شود.

**۴. قبول یا رد بازیابی.** ابتدا با همان حساب برنامه وارد DB شوید. این نمونه‌ها را با شمارنده‌ها و تاریخ نسخهٔ مبدأ مقایسه کنید. بررسی کلید فایل‌ها را برای راهنمای قالب هم انجام دهید.

```sql
SELECT version, description FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;
SELECT status, count(*) FROM log_sheets GROUP BY status ORDER BY status;
SELECT count(*) AS attachments, coalesce(sum(size_bytes), 0) AS bytes FROM attachments;
SELECT storage_key, size_bytes, sha256 FROM attachments ORDER BY id;
SELECT storage_key, size_bytes, sha256 FROM log_sheet_template_guides ORDER BY id;
```

برای هر ردیف در خروجی دو SELECT آخر، مسیر زیر ریشهٔ همان storage، طول و SHA-256 فایل را با رکورد مقایسه کنید. روی مجموعهٔ بزرگ با cursor یا بازه‌های id پیمایش کنید. نبودن یک فایل، حتی با DB سالم، نقص بازیابی است. سپس **یک** نسخهٔ برنامه را به DB و فایل‌های بازیابی‌شده وصل کنید. readiness در `/actuator/health/readiness`، ورود پنل، تعداد لاگ‌شیت‌ها و فرم‌ها، بازکردن عکس واقعی، نوشتن و خواندن پیوست تازه در محیط آزمایش و لاگ راه‌اندازی Flyway را بررسی کنید. آزمون فایل تازه، اشکال ACL را که با بازکردن فایل قدیمی پیدا نمی‌شود آشکار می‌کند.

**۵. بازگشت به سرویس.** زمان آخرین دادهٔ قابل بازگشت و اختلاف آن با لحظهٔ خرابی را به مسئول شیفت بدهید. قبل از تغییر مسیر، نویسنده‌ها و ورودی کاربران را ببندید و از وضعیت فعلی قابل حفظ نسخه بگیرید. تنظیمات DB و هر سه مسیر/volume را به‌عنوان یک مجموعه عوض کنید، یک برنامه را بالا بیاورید و readiness و آزمون خواندن را تکرار کنید. پس از تأیید، ترافیک را باز کنید. DB و فایل‌های قبلی را تا پایان پنجرهٔ بازگشت نگه دارید. اگر پیش از بازکردن ترافیک آزمون شکست خورد، برنامه را متوقف و **هر دو طرف** را به وضعیت قبلی برگردانید. اگر پس از سوییچ دادهٔ تازه دریافت شد، ابتدا آن را حفظ و با مسئول عملیات تطبیق دهید. صف‌های آفلاین تبلت‌ها را نگه دارید؛ پس از اتصال، رسیدها، تعارض‌ها و کارهای صادرشده بعد از زمان بک‌آپ را با سرور بازیابی‌شده تطبیق دهید.

<a id="retention"></a>

## ۷. پایش، نگهداری و تمرین بازیابی

- **موفقیت job** شامل پوشهٔ نهایی، همهٔ آرشیوها، هش معتبر و بازگشت برنامه به readiness است. `.partial` برای بررسی شکست باقی می‌ماند. در خطای فضا، مجوز، TLS یا اتصال، نخست وضعیت اپ و مقصد را بررسی کنید. پس از رفع علت یک نوبت تازه بگیرید. قطع برق یا kill اجباری ممکن است مانع اجرای cleanup شود؛ پایش مستقل readiness و سن آخرین مجموعه لازم است.
- **نسخهٔ دوم** را بعد از تکمیل به ذخیره‌ساز دیگری در شبکهٔ سایت یا رسانهٔ آفلاین، با رمزگذاری و اعتبارنامهٔ مجزا منتقل کنید. روی مقصد دوباره manifest را بررسی کنید. برای ransomware یک نسخه immutable یا جداشده و کلید بازیابیِ جدا از میزبان نگه دارید. بازیابی را از همین نسخه تمرین کنید.
- **نگهداری نمونه** می‌تواند ۷ روزانه، ۴ هفتگی و ۱۲ ماهانه باشد. مدت، فضای دیسک و زمان‌بندی را با نیاز شیفت و سیاست سازمان تنظیم کنید. فقط مجموعهٔ کامل تأییدشده را بشمارید؛ حذف نسخهٔ قدیمی پس از تأیید کپی خارج از میزبان و باقی‌ماندن یک نقطهٔ سالم انجام شود.
- **مانور ماهانه و پیش از ارتقا** شامل restore به مقصد تازه، خواندن DB با حساب برنامه، تطبیق فایل‌ها، راه‌اندازی و ثبت زمان واقعی برگشت به کار است. فاصلهٔ دو نسخهٔ سالم سقف معمول دادهٔ در معرض از دست رفتن (RPO) و زمان تمرین‌شدهٔ انتقال و بازیابی برآورد RTO است. با بک‌آپ شبانه، خرابی نزدیک نوبت بعد می‌تواند تقریباً یک روز دادهٔ سرور را از بین ببرد؛ خرابی چند job متوالی این فاصله را بیشتر می‌کند.
- اگر بازیابی تا **یک دقیقهٔ مشخص** لازم است، logical dump کافی نیست. DBA باید physical base backup و بایگانی پیوستهٔ WAL و بازیابی به target time را طراحی و آزمایش کند. برای همان زمان به snapshot یا نسخه‌بندی فایل‌های برنامه هم نیاز است. RPO مصوب، تأخیر انتقال WAL، نگهداری فایل‌ها و دسترس‌پذیری کلیدها را با هم بسنجید.
