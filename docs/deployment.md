# Backend deployment with systemd or WinSW

| Installation task | Procedure |
|---|---|
| Linux JAR service | [systemd](#linux--systemd) |
| Windows JAR service | [WinSW](#windows--winsw) |
| Container build, offline transfer and Compose installation | [Docker deployment README](../deploy/README.md) |
| Back up, schedule, restore or rehearse recovery on either OS | [Backup and restore](backup.md) |
| Keep attachments in an S3-compatible bucket, or move an installation's files there | [Attachments in an S3 bucket](#attachments-in-an-s3-bucket) |

The PWA half of the deployment (nginx, certificates, tablets) is in
[the PWA's `docs/deployment.md`](../../offline-first-pwa/docs/deployment.md). Read
both before the first install: the PWA's nginx is what terminates TLS and proxies `/api/` here,
so the two halves have to agree on host, port and origin.

---

## Before anything else

| | |
|---|---|
| Java | **25** (`<java.version>25</java.version>`). A JRE is enough; the JDK is only needed to build |
| PostgreSQL | any currently supported major. Verified on 18 |
| Artifact | `target/backend-offline-first-0.0.1-SNAPSHOT.jar`, built by `mvnw clean package`. Both deployments rename it to a stable name (`app.jar` on Linux, `backend-offline-first.jar` on Windows) so the service definition does not change every release |
| Listens on | `8081` by default (`SERVER_PORT`) |

**Exactly one instance may run against one database.** Not a performance guideline — a
correctness one. Since 2026-10-17 the generation tick defends itself: it advances each template's
cursor with a compare-and-set, so a second instance's rounds roll back and it logs
`Template N was advanced by another writer during this tick` instead of leaving a duplicate round
in the operators' pool. **That is a safety net, not permission** — everything else a second
instance does is still unguarded, and two copies of every scheduled job is not a configuration
anybody should choose ([jobs.md](jobs.md#what-a-second-instance-does--its-work-is-thrown-away-and-it-says-so)
has the mechanism and the measurements). Three places the rule is kept:

- **Stop the service before replacing the JAR.** Both upgrade procedures below do; the point of
  the order is that the old JVM is gone before the new one starts, not merely that the file is
  free to overwrite.
- **Never leave a manual run pointing at the production database.** `mvnw spring-boot:run`
  defaults to `jdbc:postgresql://localhost:5432/offline_first_db`, which on the plant host is the
  production database. Kill the port-8081 process when you are done — on Windows,
  `Get-NetTCPConnection -LocalPort 8081` names it.
- **One service definition per host, one host per database.** If a second node is ever wanted —
  Kubernetes, or any N-replica deployment — [roadmap.md §19](roadmap.md) is the complete
  inventory: the import subsystem's restart recovery would kill another instance's running
  import and delete its file, three stores sit on local disk, six places hold per-JVM state, and
  a two-Deployment shape (N stateless pods plus one worker) removes most of it. Two of its steps
  are mandatory; the rest is configuration.

**Build on a machine with network access, deploy the JAR.** The plant host does not need Maven,
a repository mirror, or an internet route — and should not have one.

```bash
./mvnw clean package
# target/backend-offline-first-0.0.1-SNAPSHOT.jar
```

### Administrator checklist — reminders, not code work

These items come from the security reviews (`docs/issue.md` in both repositories). Each is
settled on the server or the network by whoever runs the installation; no code change closes
them. They are listed here only as a reminder. Confirm each one at installation, again after any
change of host or network, and once a year. The PWA's
[deployment guide](../../offline-first-pwa/docs/deployment.md#administrator-checklist) points here.

| # | Check | Issue | Done when |
|---|---|---|---|
| 1 | Change every shipped default: JWT secret, database password, CORS, LDAP trust and the `admin` password | B-07, R-12 | [The settings that must not stay as they ship](#the-settings-that-must-not-stay-as-they-ship) below is complete, and the startup log has no «CONFIGURATION STILL ON ITS SHIPPED DEFAULTS» block. Since R-12 that block also names both shipped database passwords and any administrator still on the bootstrap password, and the panel makes such an account choose a new one at sign-in |
| 2 | Rename the bootstrap `admin` account and keep two active administrators | B-06 | Since B-06 five wrong passwords lock the name only for the address they came from, and 50 from all addresses lock it everywhere. A second administrator can still unlock it from «تلاش‌های ورود» ("login attempts") |
| 3 | The panel is not reached over plain HTTP across the LAN. Either proxy it through nginx with TLS under its own server name, or keep 8081 on loopback and firewall it to the nginx host | B-08, roadmap §17 | From another machine, `http://<server-lan-address>:8081` does not answer. `APP_BIND_IP` is not a LAN address unless the firewall rule exists. Once the panel is reached only through TLS, set `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`. `APP_SECURITY_TRUSTED_PROXIES` lists only the nginx host, never the LAN |
| 4 | The nginx → backend hop does not cross the LAN in clear text. Run both on one host, or allow only the nginx host to reach 8081 | PWA D-04 | Covered by 3 |
| 5 | The CA's private key is not on any server. Move `localCA.key` to encrypted offline storage, remove `tempssl-gen/` with `shred -u`, and keep only nginx's own `key.pem` (owner uid 101, mode `0400`) | PWA D-07 (security report 6-4) | `find / -name '*.key'` on the PWA host lists only nginx's key |
| 6 | systemd and WinSW nginx send the security headers: include `docker/nginx/snippets/security-headers.conf` (with `'wasm-unsafe-eval'`) in every `location` that has its own `add_header` | PWA D-11 | The browser's response headers show the CSP, `nosniff`, `X-Frame-Options`, `Referrer-Policy` and `Permissions-Policy` |
| 7 | Retest QR and barcode scanning through nginx on image 1.0.4 or later, in a fresh browser profile | PWA D-10 | A QR code and a barcode scan in the browser delivery |
| 8 | Switch on «قفل نشست آفلاین روی تبلت» ("offline session lock on the tablet") in «تنظیمات» ("settings"), with hours sized to the longest real outage (24–72). Where one tablet is shared between shifts, also switch on the end of the session at the token's expiry (V55), with `auth.jwt.expiry_minutes` set to a shift and a grace that covers finishing a round (default 60 minutes) | R-13 | A tablet kept offline past that time asks for a sign-in and keeps its unsent work; with the V55 switch on, a session ends at the shift boundary even when the tablet synced recently |
| 9 | Set `APP_ALARM_WEBHOOK_ALLOWED_HOSTS` before the first webhook receiver, and allow egress only to the receivers. To make the list mandatory, set `APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS=true` | R-14 | See the alarm webhook paragraph below |
| 10 | Exactly one backend instance per database | R-15 | Covered at the top of this guide |
| 10a | Before the first request to another system with a credential (V71): set `APP_OUTBOUND_SECRETS_KEY` (`openssl rand -base64 32`), keep a copy with the database backups' keys but **not** in the backup itself, and list the target hosts in `APP_ALARM_WEBHOOK_ALLOWED_HOSTS` | — | See «Requests to other systems» below |
| 11 | Scheduled backups, an off-host copy and a paired restore drill | — | [backup.md](backup.md) |
| 12 | Before each release: run new migrations against a copy of the site database; walk one round offline on a physical Android tablet (disconnect the server, reopen, reconnect, see it delivered); check that the update notice («نسخهٔ جدید برنامه آماده است», "a new version of the app is ready") appears through the live nginx; run `npm audit --omit=dev` on a machine with internet access | December 6 review | Recorded in the release notes |

### The settings that must not stay as they ship

> **This is the deployer's job, and nothing will do it for you.** Decided 2026-11-17 (issue.md
> B-07, D-01): the application **warns and does not refuse**. It boots, works and logs in on every
> one of these values — the Docker image included, which sets no production profile. Whoever
> installs it must change each row below before the first start, and confirm it afterwards:
>
> 1. every variable in the table is set in the environment file / service definition / `app.env`;
> 2. after the first start the log has **no** «CONFIGURATION STILL ON ITS SHIPPED DEFAULTS» block
>    (the grep is in each method's *Confirm it is actually up*);
> 3. the `admin` password has been changed by signing in. The panel forces this at the first sign-in
>    (V50), and the startup block names any administrator still on the shipped password.
>
> A site that wants the application to **refuse** instead sets
> `APP_SECURITY_ENFORCE_PRODUCTION_CONFIG=true`: startup then fails while any finding remains.
> `APP_SECURITY_ACCEPT_INSECURE_DEFAULTS_UNTIL=yyyy-MM-dd` starts it anyway until that day, logged at
> every start. Leave enforcement off until the first clean start, or a mistyped value stops the plant:
> [when and how to turn it on](#enforce-production-config).
>
> The LDAP row matters most when Active Directory sign-in is on: with `trust-self-signed=true`
> anything between this server and the domain controller can read every AD password typed into the
> login form.

Do this **before** the first start, not after. The application prints a bordered WARN block on
every boot naming each one still on its shipped value (`ProductionReadinessRunner`), and the full
list with reasoning is in the [README](../README.md#before-production--the-settings-that-must-not-stay-as-they-ship).
The short version:

| Variable | Why |
|---|---|
| `APP_AUTH_JWT_SECRET` | The shipped value is published in this repository. Anyone who can read it can forge a token for any user |
| `SPRING_DATASOURCE_PASSWORD` | Ships as `offline_first_app` (`application.properties`); `postgres` is the other well-known value. The startup warning names either |
| `APP_CORS_ALLOWED_ORIGINS` | Ships as `*` |
| `APP_AUTH_LDAP_TRUST_SELF_SIGNED` | Ships as `true`, so neither the domain controller's certificate nor its name is verified — pin the controllers' certificates with `APP_AUTH_LDAP_TRUSTSTORE` instead |
| Bootstrap admin `admin` / `admin123` | Not an environment variable: change the password at first login. It is a database row, so **the WARN block cannot see it and nothing will ever remind you** |

**Alarm webhooks are optional, and since V21 they are registered in the panel**
(«وب‌هوک‌های آلارم», [alarms.md](alarms.md) §7) — several receivers, each with its own address, key,
signing secret, events and choice of alarms. What stays with whoever runs the server is **where they
may point: set `APP_ALARM_WEBHOOK_ALLOWED_HOSTS` in production** (comma-separated: exact names,
`*.suffix` wildcards or addresses, e.g. `sms.plant.local,*.cmms.plant.local`). With it set, an
address on any other host is refused at save and before every request; without it, any host is
accepted except link-local (cloud metadata), unspecified and multicast addresses — **loopback is
allowed since 2026-12-14**, so an adapter or n8n on the application host (`http://localhost:5678/…`)
needs no setting. With the list set, a receiver on the application host must be listed **exactly**
(`127.0.0.1` or `localhost`, whichever the panel's address uses). The same guard and list apply to
requests to other systems (V71). **Webhooks are the only outbound connection
this server ever makes**: on a plant LAN, allow egress from the application host to the receivers'
addresses and ports and nothing else.

How the list is read (`AlarmWebhookTargetPolicy`), because each rule below has a plausible-looking
entry that silently matches nothing:

| Write | Means | Not |
|---|---|---|
| `sms.plant.local` | exactly that name | — |
| `*.cmms.plant.local` | its sub-domains (`api.cmms.plant.local`) | `cmms.plant.local` itself — list it too if it is a receiver |
| `10.20.0.15` | exactly that address | `10.0.0.0/8` — no ranges; list each address |
| `[fd00::5]` | an IPv6 address, bracketed as in a URL | `fd00::5` without brackets |
| `127.0.0.1` | with a list set, a receiver on the application host — only an **exact** entry opens loopback (no list: loopback is allowed) | `*.local` or any wildcard |

- **The host only.** No scheme, port or path: `10.20.0.15:8080` matches nothing, and any port and
  path on a listed host is allowed.
- **Matched against the host as typed in the receiver's address, not the address a name resolves
  to.** Listing `10.20.0.15` does not allow `http://sms.plant.local/…`, even if that name resolves
  to it; list whichever form administrators will type, or both. (Separately, the resolved addresses
  of anything not listed exactly are still checked against link-local, unspecified and multicast.)
- Commas separate entries; spaces around them and letter case are ignored; no quotes in `app.env`
  or a systemd `EnvironmentFile`.
- **Read once at startup** — restart after changing it. Narrowing it deletes nothing: a receiver
  already saved on a host no longer listed has its next delivery refused, with «Webhook host is not
  in app.alarm.webhook.allowed-hosts.» in the webhooks page's «آخرین پاسخ», so look there after a
  change.

**How many times a delivery is tried (V70)** is «تعداد تلاش برای هر ارسال» in «تنظیمات», 1–50. Left
empty — as the upgrade leaves it — `APP_ALARM_WEBHOOK_MAX_ATTEMPTS` / `app.alarm.webhook.max-attempts`
(10) decides, so a deployment that set the property keeps its number until an administrator types
another. No restart: the sender reads it at every pass. Failed deliveries are listed and resent at
«ارسال‌های وب‌هوک» (`/alarm-deliveries`).

**Requests to other systems (V71)** — the buttons on a need, a form filing, a round, one of its assets or an asset, «ارتباط با سامانه‌های
دیگر» ([outbound-requests.md](outbound-requests.md)) — use the same egress rules: a target's host
must pass `APP_ALARM_WEBHOOK_ALLOWED_HOSTS`, and the firewall should allow the application host to
reach each target and nothing else. **Webhooks and these requests are the only outbound connections
this server makes.**

A target's API key, bearer token or Basic password, and any fixed header marked secret, are stored
**encrypted** with `APP_OUTBOUND_SECRETS_KEY` — 32 random bytes in Base64:

```bash
openssl rand -base64 32
```

- **Without it** nothing breaks until somebody types a credential: the panel then refuses to save
  it and says why. Targets that need no credential work without a key.
- **Once a credential is stored, the application will not start without the key** (the log names
  `APP_OUTBOUND_SECRETS_KEY`). Losing the key loses every stored credential: they must be typed
  again in the panel, nothing else is lost.
- **Keep it out of the database backup** and next to the other secrets of this host (the JWT secret,
  the database password). A dump alone then does not hand anyone a working token for another system.
  [backup.md](backup.md) lists it with what a restore needs.
- **Changing it** without re-entering the credentials makes each send to such a target fail with
  «رمز ذخیره‌شده با کلید فعلی باز نمی‌شود» on the request — never the value. Re-type each credential
  in the target's form after the change, then resend the failed requests.

**Upgrading a deployment that set `APP_ALARM_WEBHOOK_URL`:** the first start after V21 imports it
once as a receiver (with `APP_ALARM_WEBHOOK_API_KEY` and `APP_ALARM_WEBHOOK_INCLUDE_CONTACT_DETAILS`),
attaching anything still queued; check «وب‌هوک‌های آلارم» afterwards, give the receiver the signing
secret if it will verify signatures («کلید امضای تازه» shows one), and then **remove the three old
variables** — they do nothing after the import, and the log warns while they remain. If the old
address was on the same machine, add that host to `APP_ALARM_WEBHOOK_ALLOWED_HOSTS` exactly.

<a id="settings"></a>
### Which settings to set, where to write them, and how to make a key

Set the first table on every installation, and a row of the second when the site uses that feature. **Every other setting has a
default that is right for most plants**; [`deploy/app/app.env.example`](../deploy/app/app.env.example) explains each one.

**1. Set on every installation**

| Environment variable | Name in a properties file | What to write | Where the value comes from |
|---|---|---|---|
| `APP_AUTH_JWT_SECRET` | `app.auth.jwt.secret` | at least 32 bytes; 64 characters from the command below | [make it](#make-a-key), one per installation |
| `SPRING_DATASOURCE_URL` | `spring.datasource.url` | `jdbc:postgresql://<database host>:5432/offline_first_db` | your database |
| `SPRING_DATASOURCE_USERNAME` | `spring.datasource.username` | the application's own role, never `postgres` | [PostgreSQL as a service](#postgresql-as-a-service) |
| `SPRING_DATASOURCE_PASSWORD` | `spring.datasource.password` | that role's password | [make it](#make-a-key), and give the role the same one |
| `APP_CORS_ALLOWED_ORIGINS` | `app.cors.allowed-origins` | the address the tablets open, e.g. `https://pwa.plant.local`; several with commas, and the APK's own origin when there is an APK ([deploy/README.md](../deploy/README.md)). **Present and empty** means no other origin; **left out** means every origin | your nginx |
| `APP_AUTH_LDAP_ENABLED` | `app.auth.ldap.enabled` | `false` without Active Directory; it ships as `true` | the site |

**2. Set when the site uses it**

| When | Environment variable | Name in a properties file | What to write |
|---|---|---|---|
| Active Directory | `APP_AUTH_LDAP_URL` | `app.auth.ldap.url` | `ldaps://dc01.site.hnp:636 ldaps://dc02.site.hnp:636` |
| | `APP_AUTH_LDAP_DOMAIN` | `app.auth.ldap.domain` | the suffix of the user names, e.g. `site.hnp` |
| | `APP_AUTH_LDAP_TRUST_SELF_SIGNED` | `app.auth.ldap.trust-self-signed` | `false`; it ships as `true` |
| | `APP_AUTH_LDAP_TRUSTSTORE` | `app.auth.ldap.truststore` | the file with the controllers' certificates, built in [the section on Active Directory](#active-directory-behind-a-load-balancer-with-self-signed-certificates) |
| | `APP_AUTH_LDAP_TRUSTSTORE_PASSWORD` | `app.auth.ldap.truststore-password` | that file's password: [make it](#make-a-key) before building the file |
| A credential for another system, or the one-time sign-in code | `APP_OUTBOUND_SECRETS_KEY` | `app.outbound.secrets-key` | **exactly 32 bytes in Base64**, 44 characters: [make it](#make-a-key) |
| Alarm webhooks, requests to other systems, or the one-time code | `APP_ALARM_WEBHOOK_ALLOWED_HOSTS` | `app.alarm.webhook.allowed-hosts` | the receivers' hosts, e.g. `sms.plant.local,10.20.0.15` |
| | `APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS` | `app.alarm.webhook.require-allowed-hosts` | `true`: nothing is sent while the list is empty |
| The panel is reached only through HTTPS | `SERVER_SERVLET_SESSION_COOKIE_SECURE` | `server.servlet.session.cookie.secure` | `true`. Over plain HTTP nobody could then sign in |
| nginx is on another machine | `APP_SECURITY_TRUSTED_PROXIES` | `app.security.trusted-proxies` | that machine's address with the shipped value, never the plant LAN |
| Files in an S3 store | `APP_STORAGE_TYPE` | `app.storage.type` | `s3`, with the settings in [Files in an S3 bucket](#files-in-an-s3-bucket) |
| | `APP_STORAGE_S3_ENDPOINT` | `app.storage.s3.endpoint` | the store's address |
| | `APP_STORAGE_S3_BUCKET` | `app.storage.s3.bucket` | a bucket that already exists |
| | `APP_STORAGE_S3_ACCESS_KEY` | `app.storage.s3.access-key` | from the store; do not invent it |
| | `APP_STORAGE_S3_SECRET_KEY` | `app.storage.s3.secret-key` | from the store; do not invent it |
| Reports written in SQL | `APP_SQL_REPORTS_ENABLED` | `app.sql-reports.enabled` | `true`, after `report-role.sql` ([V78](#print-formats-and-sql-reports-upgrade-v78)) |
| | `APP_SQL_REPORTS_DATASOURCE_PASSWORD` | `app.sql-reports.datasource.password` | the password given to that script: [make it](#make-a-key) |
| Files or logs somewhere other than beside the JAR | `APP_ATTACHMENTS_STORAGE_DIR` | `app.attachments.storage-dir` | a full path, inside the backup |
| | `APP_IMPORT_STORAGE_PATH` | `app.import.storage-path` | a full path |
| | `APP_REFERENCE_DOCUMENTS_STORAGE_DIR` | `app.reference-documents.storage-dir` | a full path, inside the backup |
| | `APP_LOG_PATH` | `app.log.path` | a full path |
| Port 8081 is taken | `SERVER_PORT` | `server.port` | another port, and the same one in nginx |
| Everything above is right | `APP_SECURITY_ENFORCE_PRODUCTION_CONFIG` | `app.security.enforce-production-config` | `true`: the server then refuses to start on a shipped default. Turn it on after the first clean start ([step 6](#enforce-production-config)) |

In a container `TZ=Asia/Tehran` is needed as well; a service sets `-Duser.timezone=Asia/Tehran` in its definition instead.

**3. Where to write them.** One place per installation, so nobody has to ask which one counts:

| Installation | File | Names |
|---|---|---|
| Linux service | `/etc/logsheet.env` ([below](#2-the-environment-file)) | the first column: `APP_AUTH_JWT_SECRET=…` |
| Windows service | `application-prod.properties` beside the JAR ([below](#where-the-secrets-go)) | the property names: `app.auth.jwt.secret=…` |
| Docker | `deploy/app/app.env` | the first column |

Never write them into the `application.properties` in the source: it is packed into the JAR, the next version replaces it, and a
secret there ends up in Git. Five things that go wrong without a useful message:

- **An environment variable wins over the file, even when it is empty.** `APP_OUTBOUND_SECRETS_KEY=` in the environment hides the key in the file.
- **A Windows path in a properties file takes `/`**, `D:/MyApp/data`. A single `\` is an escape: `D:\MyApp\new` is read as `D:MyApp`, a line break and `ew`.
- **Letters and digits only in a password you make yourself.** Docker Compose reads `$` in `app.env` as the start of a variable, so
  `ab$cd` arrives as `ab`. The command for passwords below gives only letters and digits, and Base64 is safe in all three files.
- **No quotes, and no spaces around `=`.** The `=` at the end of a Base64 key belongs to it.
- **Read once, at start.** Restart after a change; in Docker, `docker compose up -d`.

<a id="make-a-key"></a>
**4. Making a key.** Three lengths, one for each kind. Run the command on the server, paste the result, and do not send it by mail or chat.

| For | Linux | Result |
|---|---|---|
| `APP_AUTH_JWT_SECRET` | `openssl rand -base64 48` | 64 characters |
| `APP_OUTBOUND_SECRETS_KEY` | `openssl rand -base64 32` | 44 characters, ending in `=`. No other length is accepted |
| A password: database, SQL reports, truststore | `openssl rand -hex 24` | 48 letters and digits |

Where `openssl` is missing, `head -c 48 /dev/urandom | base64` is the same thing (48 or 32 bytes). Do not ask `openssl` for more than 48 bytes in Base64:
it then breaks the value over two lines.

On Windows, in the PowerShell that comes with it (5.1) or a newer one. Nothing has to be installed:

```powershell
# APP_AUTH_JWT_SECRET
$b = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

```powershell
# APP_OUTBOUND_SECRETS_KEY
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

```powershell
# A password
$b = New-Object byte[] 24; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); -join ($b | ForEach-Object { $_.ToString('x2') })
```

**Not `Get-Random`**, which this guide showed until 2026-12-27: in Windows PowerShell 5.1 it is an ordinary number generator, not one made
for secrets. A `APP_AUTH_JWT_SECRET` made that way is worth replacing at a quiet hour. For `APP_OUTBOUND_SECRETS_KEY` read the table below first.

To write a key straight into the Linux file without showing it, once per name:

```bash
echo "APP_AUTH_JWT_SECRET=$(openssl rand -base64 48)" | sudo tee -a /etc/logsheet.env > /dev/null
```

The database password has to be in two places. Give it to the role, then write it in the settings:

```sql
ALTER ROLE logsheet PASSWORD '<the value from the command>';
```

**5. Changing one later**

| Setting | What happens |
|---|---|
| `APP_AUTH_JWT_SECRET` | every tablet signs in again once; work not yet sent stays on it |
| `APP_OUTBOUND_SECRETS_KEY` | every stored credential becomes unreadable and is typed again in the panel, the one-time code's included. Until then no code can be sent, and nobody who needs one can sign in |
| The database password | the role and the setting together, then a restart |

Keep a copy of these values where the site keeps its passwords, not in the database backup. After the first start look for the
«CONFIGURATION STILL ON ITS SHIPPED DEFAULTS» block in the log: it names what is still as shipped, such as the JWT secret, the
database password, the allowed origins and the directory's certificate check. It does not know whether an address is the right one.

<a id="enforce-production-config"></a>
**6. Last step: make the server refuse a shipped default.** Recommended on every production server. Without it the application only
warns, and a settings file with a wrong name or in the wrong folder is not an error to Spring: the server starts on the values inside
the JAR, the published JWT secret among them. With it, that start fails and the log says why.

1. Start the server with the settings above, sign in as `admin` and choose a new password. A new installation always has the shipped
   one, so enforcement turned on earlier stops the very first start.
2. Restart. The log must say `Production readiness: no shipped defaults left in place.`
3. Add the setting where the others are, and restart once more:

```properties
# application-prod.properties; in logsheet.env or app.env: APP_SECURITY_ENFORCE_PRODUCTION_CONFIG=true
app.security.enforce-production-config=true
```

Any one of these then stops the start:

| Setting | Refused while |
|---|---|
| `app.auth.jwt.secret` | it is the published value, or shorter than 64 characters |
| `spring.datasource.password` | it is `offline_first_app` or `postgres` |
| `app.cors.allowed-origins` | it is `*`, **or empty**. Write the tablets' address even when nginx serves the app and the API under one name |
| `app.auth.ldap.url` | LDAP is on and an address in it starts with `ldap://` |
| `app.auth.ldap.trust-self-signed` | LDAP is on and it is `true` |
| An administrator's password | any administrator still has the shipped one |

It checks nothing else: a missing `app.outbound.secrets-key` or an empty list of webhook hosts is not refused here.

The check runs at the end of the start, at **every** start. New migrations have already been applied by then, and the service manager
may keep restarting a server that refuses. A running server is never stopped by it. When the plant must come up before a finding can be
fixed, add a date; the server starts until the end of that day, logs it each time, and refuses again afterwards:

```properties
app.security.accept-insecure-defaults-until=2027-01-15
```

Leave the setting off on a developer's machine.

### The directories the service owns

All four are relative to the **working directory** the service starts in, which is why every
service definition below sets it explicitly. A service that starts in `C:\Windows\System32` will
happily create `C:\Windows\System32\data\attachments` and nobody will find it again.

| Directory | Contents |
|---|---|
| `ProdLog/` | Rotating application, business, audit and error logs |
| `data/attachments/` | Uploaded media and files |
| `data/imports/` | Batch-import work files |
| `data/template-guides/` | Reference documents (PDF manuals and procedures, V60) — always local disk, even with attachments in S3 |

Confirm the three storage settings against the service environment. See [backup and restore](backup.md) for recovery coverage.

**Size the disk for the attachments, not the database.** At a typical load — 10 sheets a day of
~50 assets — the database grows under 100 MB a year, while photos come to tens of GB and are
**never deleted by age**. The worked arithmetic is in
[README § What that box actually has to carry](../README.md#what-that-box-actually-has-to-carry).

---

# Linux — systemd

## 1. User, directories, permissions

A dedicated unprivileged account. The service never needs root: it binds 8081, not 443.

```bash
sudo useradd --system --home /opt/logsheet --shell /usr/sbin/nologin logsheet
sudo mkdir -p /opt/logsheet/{data/{attachments,imports,template-guides},ProdLog}
sudo cp backend-offline-first-0.0.1-SNAPSHOT.jar /opt/logsheet/app.jar
sudo chown -R logsheet:logsheet /opt/logsheet
sudo chmod 750 /opt/logsheet
```

Copying the JAR to a stable name (`app.jar`) means the unit file does not change every release.

## 2. The environment file

Keep secrets out of the unit file: a unit is world-readable, an environment file does not have
to be.

```bash
sudo install -o root -g logsheet -m 640 /dev/null /etc/logsheet.env
sudo nano /etc/logsheet.env
```

```ini
# /etc/logsheet.env  — chmod 640, owned root:logsheet
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/offline_first_db
SPRING_DATASOURCE_USERNAME=logsheet
SPRING_DATASOURCE_PASSWORD=<a real password>

APP_AUTH_JWT_SECRET=<openssl rand -base64 48>
APP_CORS_ALLOWED_ORIGINS=https://192.168.1.4
# Requests to other systems (V71): seals target credentials. Required once one is stored.
APP_OUTBOUND_SECRETS_KEY=<openssl rand -base64 32>

APP_AUTH_LDAP_ENABLED=true
APP_AUTH_LDAP_URL=ldaps://dc01.site.hnp:636 ldaps://dc02.site.hnp:636
APP_AUTH_LDAP_DOMAIN=site.hnp
APP_AUTH_LDAP_TRUST_SELF_SIGNED=false
APP_AUTH_LDAP_TRUSTSTORE=/opt/logsheet/config/ad-truststore.p12
APP_AUTH_LDAP_TRUSTSTORE_PASSWORD=<the truststore's password>
APP_AUTH_LDAP_VERIFY_HOSTNAME=true

APP_LOG_PATH=/opt/logsheet/ProdLog
APP_ATTACHMENTS_STORAGE_DIR=/opt/logsheet/data/attachments
APP_IMPORT_STORAGE_PATH=/opt/logsheet/data/imports
APP_TEMPLATE_GUIDES_STORAGE_DIR=/opt/logsheet/data/template-guides
# Reference documents (V60) default to the directory above; set this only to move them.
# APP_REFERENCE_DOCUMENTS_STORAGE_DIR=/opt/logsheet/data/template-guides
# Largest PDF an administrator may upload (bytes, default 50 MB); keep it within the multipart limit.
# APP_REFERENCE_DOCUMENTS_MAX_FILE_SIZE_BYTES=52428800

SERVER_PORT=8081
```

Which of these a site needs, and how to make the keys, is in [the settings section](#settings). **Every variable the application reads**, with its explanation and default, is in
[`deploy/app/app.env.example`](../deploy/app/app.env.example). It is written for Docker, but the
names are the same here: only the paths and the `.env` note at its end are the container's.
`DeployEnvExampleTest` keeps it complete.

Four things about the LDAP block specifically, each of which fails in a way that points somewhere else:

- **`APP_AUTH_LDAP_DOMAIN` is the UPN suffix, not the DC's hostname.** The bind is `username@<domain>`, so it has to be the suffix Active Directory itself accepts, which is frequently not the DNS name of the server. Wrong here, every user gets an ordinary *invalid credentials* error — it reads as a password problem, not a configuration one.
- **`ldap://` and `ldaps://` are not interchangeable.** `ldaps://` (636) is encrypted. `ldap://` (389) sends the bind, and with it the user's AD password, in clear text. Use it only for a DC that genuinely offers no TLS, and expect the readiness check to report it at every boot — for any `ldap://` entry in the list, not only the first.
- **`APP_AUTH_LDAP_TRUST_SELF_SIGNED` governs LDAPS only** and is inert on an `ldap://` URL. That is deliberate rather than an oversight: the trust-all socket factory used to be applied on any scheme, so a plaintext URL opened an *SSL* socket to port 389 and failed every bind with a TLS handshake error that named nothing relevant. `true` now also switches the hostname check off (the JDK enforces it even through a trust-everything factory, which is why the flag used to look inert against a bare IP). Set it `false` and pin the controllers' certificates instead — below.
- **A user must already exist in `users`.** The directory verifies the password; it does not create accounts. `users.auth_type` decides which backend may accept the account: `LOCAL`, `ACTIVE_DIRECTORY`, or `HYBRID` (local password first, then the directory). Give every administrator a HYBRID account with a real local password: **an outage of the directory never locks a HYBRID account out**, because the local password is checked before the directory is contacted at all.

### Active Directory behind a load balancer, with self-signed certificates

The usual production shape is not one controller with a public certificate. It is a domain name
(`site.hnp`) that DNS answers with any of several controllers, each with its own self-signed
certificate, and not all of them necessarily listening on 636. Configured naïvely as
`ldaps://site.hnp:636` that fails three ways at once: the name is not on any certificate, no
certificate is trusted, and a controller without 636 turns some logins into a wait for a TCP
timeout. The settings map onto that shape one to one — the same recipe as the file-management
application, so one procedure serves both.

**1. List the controllers, not the balancer.** JNDI takes a space- or comma-separated list and
tries each in order until one connects, so the application does its own fail-over:

```
APP_AUTH_LDAP_URL=ldaps://dc01.site.hnp:636 ldaps://dc02.site.hnp:636 ldaps://dc03.site.hnp:636
```

A controller that does not listen on 636 refuses the connection in milliseconds and the next is
tried; one that is down but not refusing is bounded by `APP_AUTH_LDAP_TIMEOUT_MS` (default 5 s)
instead of the operating system's twenty-odd seconds. That one number bounds the bind's answer
too — JNDI applies its connect timeout to the initial bind, so there is deliberately no separate
read timeout to set. Put the controllers most likely to be up first. Do **not** mix `ldap://`
into the list to cover a controller without TLS: every login that fails over to it sends the
password in the clear, the TLS settings are not applied to a mixed list at all, and the start-up
log warns. Fix that controller instead.

**2. Pin the certificates.** Export each controller's certificate once and put them in one
PKCS12 beside the jar. On a machine that can reach the controllers:

```powershell
# one per controller; -servername matters when a controller carries several names
openssl s_client -connect dc01.site.hnp:636 -servername dc01.site.hnp -showcerts </dev/null `
  | openssl x509 -outform PEM > dc01.cer
keytool -importcert -noprompt -alias dc01 -file dc01.cer `
  -keystore D:\logsheet\config\ad-truststore.p12 -storetype PKCS12 -storepass <password>
```

or, on the controller itself, export the certificate from the local machine store
(`certlm.msc` → Personal → Certificates → the one issued to the controller → Export, without the
private key, DER or Base-64). If the controllers' certificates were issued by an internal CA,
import that CA's certificate instead — one entry, and it survives the controllers' renewals.
Then:

```
APP_AUTH_LDAP_TRUST_SELF_SIGNED=false
APP_AUTH_LDAP_TRUSTSTORE=D:\logsheet\config\ad-truststore.p12
APP_AUTH_LDAP_TRUSTSTORE_PASSWORD=<password>
```

The JVM's own `cacerts` is not touched, and nothing goes on the command line. A truststore that
cannot be read **fails the boot** and names the file — every directory login would have failed
anyway, and a boot failure says which file where a login failure says nothing. Self-signed
certificates expire and get replaced: when a controller's changes, logins through that controller
start failing over to the others (the log shows the handshake failure) until its new certificate
is imported. Put "re-export after renewing a DC certificate" wherever that renewal is tracked.

**3. Only if you must use the balancer name, or a bare IP:** `ldaps://site.hnp:636` or
`ldaps://172.29.76.9:636` works with `APP_AUTH_LDAP_VERIFY_HOSTNAME=false` — the hostname check
is switched off, and *only* that check. The certificate is still verified against the truststore,
and since the truststore holds nothing but the controllers' own certificates, that verification
is what proves which server answered. Without a truststore the switch is refused at start-up:
encryption to a server whose identity nothing checks is not worth having. Prefer step 1 anyway; a
balancer in front of LDAP adds a hop and hides which controller misbehaved. JNDI reads this
switch once, at start-up, so changing it needs a restart.

**4. Or verify nothing.** `APP_AUTH_LDAP_TRUST_SELF_SIGNED=true` accepts any certificate and any
name — exactly what a Python `ldap3` client does with `ssl.CERT_NONE`, and the reason such a
script "just works" against the same controllers. Logins then succeed against anything that
speaks TLS on 636, including a machine on the path pretending to be a controller, which would
read every password. Take it as a conscious decision on a network you consider closed, not as
the fix for a handshake error whose real cause is one export command away (step 2). The start-up
log says so, in capitals, and the readiness check repeats it at every boot.

**What the start-up log says**, so this can be checked without a login attempt:

```
Active Directory TLS trust: D:\logsheet\config\ad-truststore.p12 (PKCS12)
Active Directory authentication: domain=site.hnp, servers=ldaps://dc01.site.hnp:636 ldaps://dc02.site.hnp:636, timeout 5000 ms per controller, trust=pinned to D:\logsheet\config\ad-truststore.p12
```

plus a WARN line if hostname verification is off, if the list mixes schemes, or if nothing is
verified. A failed login then names its cause at WARN (`Active Directory refused a.saljooghi@site.hnp
via …: wrong password (data 52e)` — the directory's own sub-code, decoded) or at ERROR
(`Active Directory is unreachable via … — local passwords still work`).

`systemd` does **not** expand shell syntax in these files. `A=$B` is the literal string `$B`, and
quotes become part of the value. Write plain literals.

## 3. The unit

```ini
# /etc/systemd/system/logsheet.service
[Unit]
Description=Offline-first log sheet backend
# Wants=, not Requires=: PostgreSQL usually lives on this host, but if it is moved to another
# machine the unit must still start and wait rather than refuse. The readiness probe is what
# reports a database that is not there.
Wants=postgresql.service network-online.target
After=postgresql.service network-online.target
# Do not give up after repeated fast failures: a database that is down for twenty minutes must
# not leave the application dead once it comes back.
StartLimitIntervalSec=0

[Service]
Type=simple
User=logsheet
Group=logsheet
WorkingDirectory=/opt/logsheet
EnvironmentFile=/etc/logsheet.env

# -Xmx is the one JVM setting worth choosing deliberately; see README § Production sizing.
ExecStart=/usr/bin/java -Xms512m -Xmx2g -jar /opt/logsheet/app.jar

# Restart on any exit including a clean one — a clean exit here means something stopped the
# application, and this service has no reason to end on its own.
Restart=always
RestartSec=10s

# The JVM writes its own files under WorkingDirectory; nothing else on the host is ours.
ProtectSystem=full
ProtectHome=true
PrivateTmp=true
NoNewPrivileges=true
ReadWritePaths=/opt/logsheet

# Logback already writes rotated files under APP_LOG_PATH. Sending stdout to the journal as well
# would duplicate every line; keep only what the JVM prints before Logback starts.
StandardOutput=journal
StandardError=journal
SyslogIdentifier=logsheet

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now logsheet
sudo systemctl status logsheet
sudo journalctl -u logsheet -f
```

## 4. Confirm it is actually up

```bash
curl -s http://localhost:8081/actuator/health/readiness
```

**Use `readiness`, not `/api/health`.** Readiness includes the database. `/api/health` returns a
fixed `ok` and stays green with PostgreSQL down — it is a liveness-style check and a load balancer
pointed at it will keep sending traffic to a server that can serve none of it.

Then read the log for the readiness block:

```bash
grep -A6 "CONFIGURATION STILL ON ITS SHIPPED DEFAULTS" /opt/logsheet/ProdLog/app.log
```

Nothing there means nothing was left on a shipped default.

## 5. Upgrades

Before replacing the JAR, complete and verify the [pre-upgrade recovery set](backup.md). A Flyway migration can make the previous JAR incompatible.

```bash
sudo systemctl stop logsheet
sudo cp backend-offline-first-0.0.1-SNAPSHOT.jar /opt/logsheet/app.jar
sudo chown logsheet:logsheet /opt/logsheet/app.jar
sudo systemctl start logsheet
```

### V56: the `pg_trgm` extension for plant-wide asset search

V56 tries to create the `pg_trgm` extension and a trigram index for plant-wide asset search. When the
application's database role may not create extensions, the upgrade **still succeeds** and the startup
log says so:

```
pg_trgm is not available (permission denied to create extension "pg_trgm"); plant-wide asset search falls back to a sequential scan
```

Search stays correct; only a three-letter "contains" search reads the whole `asset_entries` table. Exact
codes, tags and prefixes do not need the extension. To add it afterwards, as a superuser, with the
service running (`CONCURRENTLY` does not block writes):

```sql
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_asset_entries_search_trgm
    ON asset_entries USING gin (search_text gin_trgm_ops);
ANALYZE asset_entries;
```

This is the index since V80, which replaced V56's own. Every asset search of the panel uses it, not only the plant-wide one. On a 235,000-asset
database (PostgreSQL 18 in Docker on a workstation) it took 3 s to build and is 22 MB; V56's
two prefix indexes took about 3 s inside the migration. `pg_trgm` ships with PostgreSQL's contrib
package (`postgresql-contrib` on older Debian/Ubuntu releases; included in the PostgreSQL Windows
installer and the official Docker image). A role with the `CREATE` privilege on the database can create it itself,
since it is a trusted extension; the measurement database's application role could not.

### The panel's CSS and JS are cached for a year, and that is safe

Static assets are served as `Cache-Control: max-age=31536000, public`. **Nothing has to be purged
on an upgrade** — a browser, and any proxy in front, keeps serving the old file at the old URL and
is never asked for it again, because every asset URL carries a hash of that file's own bytes:

```
/css/app.css   →   /css/app-105138f0d11c854f3b604bc861e33b16.css
```

A new build changes the bytes, so it changes the hash, so it changes the URL. The HTML naming
those URLs is a normal page response and is not cached, so the first request after a restart
already points at the new files.

The failure this replaced is worth recognising if you ever meet it on an older installation: an
asset served at a fixed path is answered **200 from cache** indefinitely — not a failed request,
nothing in the console, nothing in the network tab. The page simply renders with a stylesheet from
a previous deployment, and the only symptom is that it looks wrong.

If you put nginx in front and it adds its own caching for `/css/`, `/js/`, `/fonts/` or
`/webjars/`, leave it alone or make it match. **Do not** rewrite these paths to strip the hash —
that is the one change that turns this from safe into the failure above.

---

# Windows — WinSW

Windows has no supervisor for a plain `java -jar`, and `sc.exe create` on `java.exe` does not
work: a Windows service must talk the Service Control Manager protocol and the JVM does not, so
the service registers and is then killed after 30 seconds for never reporting that it started.
Task Scheduler starts the process but nothing restarts it when it dies, and its state lives in a
different tool from every other service on the host.

**WinSW** wraps the process and registers it with the SCM properly. This deployment uses WinSW
**v3 in bundled mode**: the WinSW executable is renamed for the service, and an XML file with the
same base name sits beside it.

## 1. Layout

```text
D:\MyApp\backend-offline-first\
│
├── BackendOfflineFirst.exe      ← the renamed WinSW executable, NOT the application
├── BackendOfflineFirst.xml      ← the service definition; base name must match the .exe
├── backend-offline-first.jar    ← the Spring Boot JAR
│
├── logs\                        ← WinSW's own capture: .out.log / .err.log / .wrapper.log
├── ProdLog\                     ← the application's four Logback files
└── data\                        ← attachments, imports (created on first start)
```

> **`logs\` and `ProdLog\` are different things and both matter.** WinSW captures what the JVM
> prints on stdout/stderr — which, once Logback starts, is almost nothing. The real application
> log is the four files under `ProdLog\`. When something fails at startup the answer is in
> `logs\BackendOfflineFirst.wrapper.log`; when something fails at runtime it is in
> `ProdLog\app.log`. Looking in the wrong one is an hour lost.

Both `ProdLog\` and `data\` are created relative to `<workingdirectory>`, which is why that
element is not optional. Without it the service inherits the SCM's directory and quietly creates
`C:\Windows\System32\data\attachments`.

## 2. The service definition

`BackendOfflineFirst.xml`, beside `BackendOfflineFirst.exe`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<service>
    <id>BackendOfflineFirst</id>
    <name>Backend Offline First</name>
    <description>Backend Offline First - Spring Boot Application</description>

    <!-- An absolute path on purpose: a service must not depend on an interactive user's PATH.
         When the JDK is upgraded, this and JAVA_HOME below both have to change. -->
    <executable>C:\Program Files\Eclipse Adoptium\jdk-25.0.3.9-hotspot\bin\java.exe</executable>
    <arguments>-Xms512m -Xmx2g -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Tehran -jar "D:\MyApp\backend-offline-first\backend-offline-first.jar" --spring.profiles.active=prod</arguments>
    <workingdirectory>D:\MyApp\backend-offline-first</workingdirectory>
    <env name="JAVA_HOME" value="C:\Program Files\Eclipse Adoptium\jdk-25.0.3.9-hotspot"/>

    <startmode>Automatic</startmode>

    <logpath>D:\MyApp\backend-offline-first\logs</logpath>
    <log mode="roll-by-size">
        <!-- WinSW reads sizeThreshold in KB, so this is ~10 MB per file. -->
        <sizeThreshold>10240</sizeThreshold>
        <keepFiles>10</keepFiles>
    </log>

    <!-- Escalating backoff. A database that is down for twenty minutes must not become a
         restart storm, and must not leave the application dead once it comes back. -->
    <onfailure action="restart" delay="10 sec"/>
    <onfailure action="restart" delay="30 sec"/>
    <onfailure action="restart" delay="60 sec"/>
    <resetfailure>1 hour</resetfailure>

    <stoptimeout>30 sec</stoptimeout>
</service>
```

### Why each JVM argument is there

| Argument | Reason |
|---|---|
| `-Xms512m -Xmx2g` | The one sizing choice worth making deliberately — see [README § Production sizing](../README.md#production-sizing-jvm-heap-connection-pool-http-threads) |
| `-XX:+ExitOnOutOfMemoryError` | A JVM that has hit `OutOfMemoryError` is not reliably usable. Exiting turns an invisible sick process into a visible failure the service recovery can act on |
| `-Dfile.encoding=UTF-8` | Every user-visible string in this system is Persian. Excel exports, log files and import parsing all depend on it |
| `-Duser.timezone=Asia/Tehran` | The schedulers read their cron expressions in this zone, and Jalali formatting is done against it |
| `--spring.profiles.active=prod` | Selects `application-prod.properties` — see below |

### Where the secrets go

Two options, and the choice matters:

- **`application-prod.properties`** next to the JAR, selected by `--spring.profiles.active=prod`.
  This is what the arguments above assume. Keep the file **out of Git**. (Its developer-machine
  twin, `application-local.properties` with the `local` profile, is described in the README
  «Local settings»; it is never copied to a server. `local` is the **default** profile, used only
  when none is active, so a service started with no profile logs `profile is active: "local"` and
  finds nothing to load — the file is not in the JAR.)
- **`<env name="..." value="..."/>` entries in the XML**, one per variable, using the environment names.

A complete `application-prod.properties` for a site with Active Directory. [The settings section](#settings) has the rest, and the
commands that make the keys:

```properties
spring.datasource.url=jdbc:postgresql://localhost:5432/offline_first_db
spring.datasource.username=logsheet
spring.datasource.password=<a password made for it>

app.auth.jwt.secret=<48 random bytes in Base64>
app.outbound.secrets-key=<32 random bytes in Base64>
app.cors.allowed-origins=https://pwa.plant.local

app.auth.ldap.enabled=true
app.auth.ldap.url=ldaps://dc01.site.hnp:636 ldaps://dc02.site.hnp:636
app.auth.ldap.domain=site.hnp
app.auth.ldap.trust-self-signed=false
app.auth.ldap.truststore=D:/MyApp/backend-offline-first/config/ad-truststore.p12
app.auth.ldap.truststore-password=<the truststore's password>

app.alarm.webhook.allowed-hosts=sms.plant.local

# Only after the first clean start and a new admin password (settings section, step 6):
#app.security.enforce-production-config=true
```

Either way the file ends up holding the database password, the JWT secret and
`APP_OUTBOUND_SECRETS_KEY` (V71), so restrict it:

```powershell
icacls "D:\MyApp\backend-offline-first\BackendOfflineFirst.xml" /inheritance:r `
  /grant "Administrators:(R,W)" "SYSTEM:(R)"
icacls "D:\MyApp\backend-offline-first\application-prod.properties" /inheritance:r `
  /grant "Administrators:(R,W)" "SYSTEM:(R)"
```

The application prints a WARN block on every boot naming any setting still on its shipped value,
so a profile file that did not load announces itself rather than quietly running with the
published JWT secret. To have it refuse to start instead, turn on
[`app.security.enforce-production-config`](#enforce-production-config).

## 3. Install and start

Run PowerShell **as Administrator**.

```powershell
cd "D:\MyApp\backend-offline-first"
.\BackendOfflineFirst.exe install
.\BackendOfflineFirst.exe start
.\BackendOfflineFirst.exe status
```

```powershell
Get-Service -Name BackendOfflineFirst
```

## 4. Commands

| Action | Command |
|---|---|
| Install | `.\BackendOfflineFirst.exe install` |
| Start | `.\BackendOfflineFirst.exe start` |
| Stop | `.\BackendOfflineFirst.exe stop` |
| Restart | `.\BackendOfflineFirst.exe restart` |
| Status | `.\BackendOfflineFirst.exe status` |
| Re-read the XML without reinstalling | `.\BackendOfflineFirst.exe refresh` |
| Uninstall | `.\BackendOfflineFirst.exe uninstall` |
| Process tree | `.\BackendOfflineFirst.exe dev ps` |
| Force-terminate a wedged wrapper | `.\BackendOfflineFirst.exe dev kill` |

`refresh` updates the registered service properties from the XML without an uninstall/install
cycle — but a change that affects the **running child process** (arguments, JVM flags, the JAR
path) still needs a restart to take effect.

`dev kill` is a troubleshooting fallback, never the normal stop. Stop first, uninstall second:
removing the executable or XML while the service is still registered leaves an entry Windows
cannot clean up.

## 5. Confirm it is actually up

```powershell
Invoke-WebRequest http://localhost:8081/actuator/health/readiness -UseBasicParsing |
  Select-Object -ExpandProperty Content
```

**Use `readiness`, not `/api/health`.** Readiness includes the database. `/api/health` returns a
fixed `ok` and stays green with PostgreSQL down — it is a liveness-style check, and a load
balancer pointed at it keeps sending traffic to a server that can serve none of it.

Then read the startup findings:

```powershell
Select-String -Path "D:\MyApp\backend-offline-first\ProdLog\app.log" `
  -Pattern "CONFIGURATION STILL ON ITS SHIPPED DEFAULTS" -Context 0,6
```

Nothing there means nothing was left on a shipped default.

## 6. Deploying a new JAR

Complete the [pre-upgrade backup](backup.md) before this sequence. An upgrade across V56 may log
that `pg_trgm` is not available; the procedure is the same as on Linux —
[V56: the `pg_trgm` extension](#v56-the-pg_trgm-extension-for-plant-wide-asset-search).

```powershell
cd "D:\MyApp\backend-offline-first"

.\BackendOfflineFirst.exe status
.\BackendOfflineFirst.exe stop

# Back up the JAR you are replacing — this is what a rollback needs.
Copy-Item ".\backend-offline-first.jar" ".\backend-offline-first.jar.bak" -Force

# Copy the new build in as backend-offline-first.jar, then:
.\BackendOfflineFirst.exe start
.\BackendOfflineFirst.exe status
Get-Content ".\ProdLog\app.log" -Tail 100 -Wait
```


## 7. Rollback

Use this JAR-only procedure when the old JAR accepts the current schema. If a migration changed that contract, complete [paired recovery](backup.md#restore) before starting it.

```powershell
.\BackendOfflineFirst.exe stop

# Keep the failed build rather than deleting it; you will want it to diagnose.
Move-Item ".\backend-offline-first.jar" ".\backend-offline-first.jar.failed" -Force
Move-Item ".\backend-offline-first.jar.bak" ".\backend-offline-first.jar" -Force

.\BackendOfflineFirst.exe start
.\BackendOfflineFirst.exe status
```

## 8. When it will not start

Work through the logs in this order — each one answers a different question.

```powershell
cd "D:\MyApp\backend-offline-first"

# 1. Did WinSW manage to launch anything at all?
Get-Content ".\logs\BackendOfflineFirst.wrapper.log" -Tail 200

# 2. What did the JVM print before Logback took over?
Get-Content ".\logs\BackendOfflineFirst.err.log" -Tail 200
Get-Content ".\logs\BackendOfflineFirst.out.log" -Tail 200

# 3. What did the application itself say?
Get-Content ".\ProdLog\app.log" -Tail 200
Get-Content ".\ProdLog\error.log" -Tail 200
```

Then reproduce it outside the service, which separates "WinSW is misconfigured" from "the
application cannot start":

```powershell
& "C:\Program Files\Eclipse Adoptium\jdk-25.0.3.9-hotspot\bin\java.exe" `
  -Xms512m -Xmx2g -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Tehran `
  -jar "D:\MyApp\backend-offline-first\backend-offline-first.jar" --spring.profiles.active=prod
```

If that fails too, the problem is the application — database, credentials, port, profile — and
not the wrapper.

## 9. Service account

WinSW installs under a built-in account by default, which is more privilege than this needs. A
dedicated account is better; the only hard requirement is that it can write the application
directory.

```powershell
icacls "D:\MyApp\backend-offline-first" /grant "logsheet-svc:(OI)(CI)M"
```

Whatever account you choose must be able to: execute Java, read the JAR and the profile file,
write `logs\`, `ProdLog\` and `data\`, and reach PostgreSQL — and read the Active Directory
truststore, if `APP_AUTH_LDAP_TRUSTSTORE` names one (a file the JVM cannot open fails the boot
by name).

After changing the identity, test **start, stop, restart and a reboot** before calling it done —
a service that starts by hand and fails at boot is the usual result of a permissions change.

## 10. Windows firewall

Only if tablets reach 8081 directly. With nginx in front — the normal setup — **do not open 8081
at all**: nginx connects over loopback and 443 is the only port that needs a rule.

```powershell
# Only when there is no nginx in front.
New-NetFirewallRule -DisplayName "LogSheet API 8081" -Direction Inbound -LocalPort 8081 `
  -Protocol TCP -Action Allow -Profile Domain,Private
```

## 11. Both services together

The backend and nginx are separate Windows services, managed independently:

```powershell
Get-Service -Name BackendOfflineFirst,Nginx
```

```text
D:\MyApp\
├── backend-offline-first\
│   ├── BackendOfflineFirst.exe
│   ├── BackendOfflineFirst.xml
│   ├── backend-offline-first.jar
│   ├── logs\
│   ├── ProdLog\
│   └── data\
└── nginx\
    ├── NginxService.exe
    ├── NginxService.xml
    ├── nginx.exe
    ├── conf\
    ├── html\
    ├── ssl\
    └── logs\
```

The nginx half — including why its WinSW definition looks different from this one — is in
[the PWA's deployment guide](../../offline-first-pwa/docs/deployment.md).

---

## PostgreSQL as a service

Start PostgreSQL on its own host and verify it accepts a connection from the app host before the first application start. The Linux unit orders a local PostgreSQL service. For a remote database, keep the network-online dependency and omit the local PostgreSQL dependency. WinSW automatic startup does not guarantee database readiness; its failure restart policy handles a delayed database.

```bash
sudo systemctl enable --now postgresql
```

```powershell
Set-Service postgresql-x64-18 -StartupType Automatic
Start-Service postgresql-x64-18
```

Create the database and a dedicated role — the application must not connect as a superuser:

```sql
CREATE ROLE logsheet LOGIN PASSWORD 'a real password';
CREATE DATABASE offline_first_db OWNER logsheet;
```

Flyway creates the schema on first boot. Nothing else needs to be run by hand.

**Parallel query, on a small server.** Measured on 8 logical CPUs (performance.md §4k): with
PostgreSQL's default of two parallel workers per query, five people searching the alarm history at
once got 3.7 answers a second; with `max_parallel_workers_per_gather = 0` they got 9.8, while one
search alone was 25 ms slower. Every parallel scan starts two more processes, and a few at once
oversubscribe the cores. Leave the default until the plant server is measured; if several
supervisors run reports at the same time and the server has few cores, set it in
`postgresql.conf` (or `ALTER ROLE logsheet SET max_parallel_workers_per_gather = 0`) and measure again.

**JIT is off for the application, and needs nothing from you.** Since 2026-12-13 each pooled
connection runs `SET jit = off` (`spring.datasource.hikari.connection-init-sql`): compiling a
unit-scoped report's plan cost about a second for a query that runs in 0.2 s
([performance.md](performance.md), «PostgreSQL's JIT»). `postgresql.conf` is left alone, so `psql`
and other clients keep the server's setting. To give the application JIT back, set
`SPRING_DATASOURCE_HIKARI_CONNECTION_INIT_SQL=SET jit = on` in the environment file.

---

## When it will not start

| Symptom | Cause |
|---|---|
| `Port 8081 was already in use` | A previous instance is still running. On Windows this is the usual result of starting the JAR by hand and then starting the service |
| `Migration checksum mismatch` | The JAR's migrations disagree with `flyway_schema_history`. See [AGENTS.md](../AGENTS.md) gotcha #86 — never "fix" it by deleting rows blindly |
| `Schema-validation: missing table/column` | `ddl-auto=validate` doing its job: the JAR is older than the database, or a migration did not run |
| Service starts then stops immediately, no log | Almost always the working directory: it cannot create `ProdLog`. Check `AppDirectory` / `WorkingDirectory` |
| Readiness 503, `/api/health` 200 | The database is unreachable. That difference is the whole point of using readiness for the probe |
| Stops at the end of the start with `Refusing to start: app.security.enforce-production-config=true and … shipped default(s) remain` | The «CONFIGURATION STILL ON ITS SHIPPED DEFAULTS» block just above it names each one. When it names settings you did set, the settings file was not read: check its name, its folder and `--spring.profiles.active` ([step 6](#enforce-production-config)) |
| Starts, but tablets get CORS errors | `APP_CORS_ALLOWED_ORIGINS` does not include the PWA's origin, scheme and port included |
| Stops at start with `S3 file storage: …` | `APP_STORAGE_TYPE=s3` and the bucket is missing, the key is refused or the store cannot be reached — the message says which ([Files in an S3 bucket](#attachments-in-an-s3-bucket)) |
| Stops at start with `The reference-documents/ directory … and the attachments/ directory … overlap` | Two of `APP_ATTACHMENTS_STORAGE_DIR`, `APP_REFERENCE_DOCUMENTS_STORAGE_DIR` and `APP_IMPORT_STORAGE_PATH` are the same directory or one is inside another. The attachment sweep deletes every file no attachment row names, so it would delete the manuals. Give each its own directory |
| Readiness 503 with S3 storage, the database up | The bucket did not answer a `HeadBucket` within 3 s (`attachmentStorage`, `referenceDocumentStorage`, `importStorage` in the health groups) |
| The panel says «فضای ذخیره‌سازی فایل در دسترس نیست…», the API answers `503 STORAGE_UNAVAILABLE` | The store did not answer or answered 5xx. Nothing was lost: a tablet keeps its file and retries. A 4xx from the store (a type its policy refuses) is still a plain error, because retrying would not help |

---

<a id="attachments-in-an-s3-bucket"></a>

## Files in an S3 bucket

Every file the application keeps goes through one store, chosen once by `APP_STORAGE_TYPE`
(roadmap §63, 2026-12-12). With `filesystem` (the default) each kind of file stays in the directory
it always had. With `s3` all of them go to one bucket of an S3-compatible store, each in its own
folder under the prefix:

| Namespace | On the filesystem | In the bucket |
|---|---|---|
| Attachments — photos, voice notes, videos, signatures | `APP_ATTACHMENTS_STORAGE_DIR` | `<prefix>attachments/` |
| Reference documents (V60, V64) — PDF manuals, JPG and PNG pictures | `APP_REFERENCE_DOCUMENTS_STORAGE_DIR` | `<prefix>reference-documents/` |
| Import files — master-data Excel jobs and lookup-list previews, while they last | `APP_IMPORT_STORAGE_PATH` | `<prefix>imports/` |

On the filesystem the three directories must not overlap: the start refuses it, because the
attachment sweep deletes every file no attachment row names. Request temporaries (a multipart
upload being received, an Excel file POI is reading, an export being written) stay in the JVM temp
directory whatever the setting. Tested against **SeaweedFS 4.48** (the suite runs every attachment API test
against it) and **file-management's `/s3`** (2.19.0, by hand, with the limits below). MinIO, Ceph RGW
and S3 itself speak the same protocol through the same client. The store must be on the plant
network: nothing is fetched from the internet, and the AWS SDK is inside the JAR.

**When to use it.** Only for one of these: a second application instance (roadmap §19), a disk the
server cannot grow, or an object store the plant already runs and backs up. A single server with a
growing disk is served as well by the filesystem, with one fewer system to keep alive.

**Everything moves together.** There is no setting that keeps one namespace on disk while another
is in the bucket: a second instance (§19) needs all of them shared, and a manual left on a disk
nobody backs up with the bucket is the failure §63 was written for.

```properties
APP_STORAGE_TYPE=s3
APP_STORAGE_S3_ENDPOINT=http://seaweedfs.plant.local:8333   # blank only for AWS itself
APP_STORAGE_S3_REGION=us-east-1
APP_STORAGE_S3_BUCKET=plant-files
APP_STORAGE_S3_PREFIX=logsheet/                              # objects: logsheet/attachments/<key>
APP_STORAGE_S3_PATH_STYLE=true
APP_STORAGE_S3_ACCESS_KEY=…                                  # in /etc/logsheet.env or the WinSW
APP_STORAGE_S3_SECRET_KEY=…                                  # definition, never in Git
APP_STORAGE_S3_CONNECT_TIMEOUT=5s
APP_STORAGE_S3_READ_TIMEOUT=30s                              # of silence, not of a whole transfer
APP_STORAGE_S3_MAX_CONNECTIONS=32                            # downloads streaming at once
```

Each object is `<prefix><namespace>/<key>` — the key the row records, e.g.
`logsheet/attachments/2026/12/08/<id>.webp` or `logsheet/reference-documents/2026/12/12/<uuid>.pdf`.
The attachment sweep lists only `<prefix>attachments/` and the lookup-preview sweep only
`<prefix>imports/lookup-previews/`, so a bucket may be shared with other systems or installations,
each under its own prefix. All namespaces share one client and one connection pool
(`APP_STORAGE_S3_MAX_CONNECTIONS`).

**What the start checks.** A missing bucket, missing settings or a refused key stop the start with
the reason (`S3 file storage: the bucket … does not exist`). It cannot know whether existing
files were copied — that is the check below. `/actuator/health` names one component per namespace —
`attachmentStorage`, `referenceDocumentStorage`, `importStorage` — each a `HeadBucket` within 3 s,
always up on the filesystem. No component shows a key or a secret.

**When the store stops answering.** A call that moves no body (the `HEAD` before every download, a
listing, a delete, the wait for a download's first byte) gives up after 5 s an attempt and 15 s with
retries: a download answers **503** (`STORAGE_UNAVAILABLE` in the API, «فضای ذخیره‌سازی فایل در
دسترس نیست…» in the panel) within 15 s, and an upload fails and is retried by the tablet, which
keeps the file. Measured with SeaweedFS paused: 120 s before the limits, 15 s after.

### The bucket

| Store | What to do once |
|---|---|
| SeaweedFS | An identity with `Read`, `Write`, `List` on the bucket in `s3.json`; create the bucket (`aws s3 mb s3://plant-files --endpoint-url …` or `weed shell` → `s3.bucket.create -name plant-files`) |
| MinIO | `mc mb local/plant-files`; a user whose policy allows `s3:GetObject`, `s3:PutObject`, `s3:DeleteObject`, `s3:ListBucket` on it |
| file-management `/s3` | A **regular** top-level folder is the bucket (not «Profiles», which takes no folders below it); an S3 key («سازگار با S3») with «خواندن و نوشتن» on it, «ساخت پوشه‌هایی که در مسیر فایل وجود ندارند» and «حذف فایل» checked. **Not usable for photos yet:** its upload catalogue has no `.webp`, `.weba`, `.ogg`, `.m4a`, `.wav` or `.webm`, and a tablet photo is WebP — a WebP upload is refused with `file type .webp is not allowed` (400) and the tablet keeps retrying. PNG, JPEG, MP4 and MP3 work end to end (upload, download, `Range` → 206, listing, delete). The catalogue needs those six types, each with its content check, before this pairing is deployed |

### Switching an installation that already has files

The rows keep their keys, so the bucket must hold an object at every one of them **before** the
setting changes, or every old photo answers «missing».

1. Copy each directory to its folder of the bucket, keys unchanged, while the application still
   runs on the filesystem:
   ```bash
   rclone copy /opt/logsheet/data/attachments      s3store:plant-files/logsheet/attachments/
   rclone copy /opt/logsheet/data/template-guides  s3store:plant-files/logsheet/reference-documents/
   ```
   (or `aws s3 sync … --endpoint-url …` — [aws-s3-client.md](aws-s3-client.md) — or `mc mirror`). Both are single binaries that run on the
   plant network. The import directory needs no copy: finish or cancel running imports first, and
   delete `lookup-previews/` — an unapplied preview is uploaded again.
2. Stop the service, copy again (only what arrived in between moves), set `APP_STORAGE_TYPE=s3` and
   the settings above, start.
3. Open «تنظیمات» → the attachment sweep card. **«رکورد بدون فایل» must be 0.** It is computed
   against the bucket, a listing per day folder. A number above zero is rows whose object is not
   there: copy again before anyone relies on those photos.
4. Check the reference documents against the database: every active row must have its object, of
   its size and hash.
   ```sql
   SELECT id, storage_key, size_bytes, sha256 FROM reference_documents WHERE active;
   ```
   Compare with `rclone lsjson --hash s3store:plant-files/logsheet/reference-documents/`, or open
   two or three documents in the panel. A row whose `sha256` is null (a guide carried over by V60)
   is hashed from the source directory before the copy (`sha256sum`) and the result recorded.
5. Keep the old directories until a backup of the bucket exists ([backup.md §6a](backup.md#s3-attachments)).

Rehearsed on the measurement installation: 279 rows copied to SeaweedFS, «رکورد بدون فایل» 0;
one object deleted by hand, 1; put back, 0.

**Rolling back** is the same copy in the other direction: everything uploaded while on S3 is only
in the bucket.

---

## Form sync upgrade (V36–V37)

Upgrade the backend before distributing the PWA/APK that uses the changes feed.
Flyway backfills submit receipts and per-reporter positions from existing records. Include
that work in the normal database upgrade window. The legacy full-history response that kept
older APKs working during that rollout was removed on 2026-12-17 (410 `CLIENT_UPGRADE_REQUIRED`;
forms.md): before installing a backend from that date, check «نشست‌های اپ موبایل» for a session
with no app version or an older one, and update that tablet first — it loses no data either way,
only its form history stops refreshing. Conflict detection on draft saves uses the version
sent by the updated panel or PWA. See [forms.md](forms.md) for rolling-upgrade behavior.

## Round delivery and draft cancellation upgrade (V44)

Deploy the backend first and let Flyway apply V44. Then distribute the PWA or APK. An updated tablet keeps dirty round evidence locally while connected to an older server. Older clients that omit the version and draft action receive a conflict on discard. Update the device and review the current server draft before retrying.

## Form filing place and filer approval upgrade (V76)

V76 changes one thing an operator sees at once: **every form that has «استعلام با شماره» becomes
«فقط پنل»**, so tablets stop starting new permits. Before the upgrade, list the forms affected:

```sql
SELECT id, code, title FROM form_definitions WHERE verification_profile IS NOT NULL ORDER BY code;
```

If a plant does issue one of them from tablets, set «محل ثبت» back to «تبلت و پنل» on its card
after the upgrade. Nothing is lost on a tablet in between: a draft the server already holds still
saves and submits; a new filing the server refuses stays on the device as failed with its answers.
«تأیید ثبت‌کننده» starts as «ثبت‌کننده هم می‌تواند تأیید کند» on every form — a supervisor who filed
a «نیازمند تأیید» filing may now approve it. Choose «تأییدکننده باید شخص دیگری باشد» on any form
that must keep four eyes. Deploy the backend first, then the PWA or APK: an older tablet still lists
a panel-only form and its new filing is refused by the server (kept on the device), and an older
tablet offered a stage field of a new type (a reference list, an asset, a signature, a video, a sound)
shows a text box whose answer the server refuses, online and with nothing stored.

## Print formats and SQL reports upgrade (V78)

V78 adds tables only, and nothing an operator sees changes. **Print formats** are on
(`APP_PRINT_ENABLED=true`) and invisible until an administrator adds one to a form or template; the first
step is the letterhead in «تنظیمات». **SQL reports** are off. To use them, once per database:

1. Take a backup, deploy, and let Flyway apply V78.
2. Run [report-role.sql](../deploy/postgres/report-role.sql) as the PostgreSQL superuser. On a native server:

   ```bash
   psql -U postgres -d offline_first_db -v app=offline_first_app -v password='…' -f report-role.sql
   ```

   With PostgreSQL in Docker:

   ```bash
   docker exec -i <postgres-container> psql -U postgres -d offline_first_db -v app=offline_first_app -v password='…' < report-role.sql
   ```

   `app` is the role the application connects as. The script is safe to repeat, and is repeated after a restore into a new
   database ([backup.md](backup.md)).
3. Set `APP_SQL_REPORTS_ENABLED=true` and `APP_SQL_REPORTS_DATASOURCE_PASSWORD` in `app.env` and restart. The
   log says how many views were built. `pg_hba.conf` must let the new role connect from the application's address,
   as it does the application's own.

`APP_SQL_REPORTS_CONCURRENT_RUNS` connections are added to the application's own pool; count them against
`max_connections`. Turning either feature off again needs only its variable: tables and definitions stay.

The same release as V76 moves the backend to **Spring Boot 4.2.1** (Spring Framework 7.1.1, Spring Security
7.2.1, Hibernate 7.4.18, PostgreSQL driver 42.7.15, Tomcat 11.0.30, Jackson 3.1.9; Flyway unchanged
at 12.11.0). A machine that builds offline needs these artefacts in its Maven repository first.

## Required answers, accepted submissions and excuses upgrade (V79)

V79 adds tables, and columns with constant defaults, which PostgreSQL adds without rewriting the existing rows. Nothing changes for
an operator until somebody uses it: «شرط تکمیل لاگ شیت» is off on every template, and the acceptance button and the excuse
pages appear for the roles that could already reopen or extend a round.

- Deploy the backend before, or together with, the matching tablet app. An older app goes on working: it offers no
  excuse, and learns about an unanswered required question from the server's refusal. A newer app with an older server hides the
  excuse buttons.
- `APP_SCHEDULER_EXCUSE_EVENTS_MS` (60000) is the only new setting.
- One new library is inside the JAR, `com.twelvemonkeys.imageio:imageio-webp` 3.15.3 (pure Java), for tablet photographs in Word files.
  A machine that builds offline needs it in its Maven repository first.

<a id="v80-upgrade"></a>
## Silent tablets and Persian asset search upgrade (V80)

- **The migration rewrites `asset_entries`** to add the search column, and builds its index: 17 s for 235,000 assets on
  an idle workstation, 85 s on the same machine under full load. The application answers nothing until it is done, as with
  every migration. The table grows by half (42 to 63 MB there); have a few hundred megabytes free. Tablets do not download
  their equipment directory again.
- Nothing is needed on the tablets, and an older app works as before.
- «تبلت‌های بی‌خبر» appears for the administrator role only. The time is «هشدار تبلت بی‌خبر» in the settings, 24 hours. On
  the first day look through the list once and mark the tablets that are out of use.
- The upgrade adds no setting to `app.env`.

<a id="v82-upgrade"></a>
## Tablet clock reports and the sign-in code upgrade (V81, V82)

- Both migrations are quick. V81 copies what the server already knew about wrong clocks into its own table.
- **Order:** the server, then the web app or the APK, then the settings, then one user. An older app keeps working for everybody
  without the code; a person with it is told to update the app.
- `APP_OUTBOUND_SECRETS_KEY` must be set before the credential can be saved, and the server **refuses to start** while the code is on
  and the key is missing. Without it nobody ticked could sign in.
- `APP_OTP_TYPE` is the fixed `type` of every message, `otp` unless the receiver expects another word.
- The receiver's host follows `APP_ALARM_WEBHOOK_ALLOWED_HOSTS`: if that list is set, add the host to it.
- The app's nginx image limits the two new sign-in calls. An installation with its own nginx configuration should take the
  `limit_req_zone` line and the two sign-in `location` blocks from the PWA's `docs/deployment.md`. A file copied from there before
  2026-12-27 limits nothing, not even `/api/auth/login` (PWA issue S-34).
- **Look at the old log files.** Before this version, a password typed on the panel to create a user or to change a password could be
  written to `logs/app.log` ([security.md](security.md#sign-in-code)). Delete or restrict the old files and their copies, and change
  the passwords set that way if others could read them.

## What tablets show (V83)

- The migration adds settings and permission rows only, and changes nothing by itself: both switches are on and every role that
  read rounds or forms on a tablet has both capabilities ([security.md](security.md#tablet-visibility)).
- **Order:** the server, then the app. An older app receives nothing that is closed, and drops its stored copy of a round when
  that round is next refreshed; the new app removes all of its own copies when it next reads its settings from
  the server: at a sign-in, or within an hour of being online.

<a id="v86-upgrade"></a>
## Record guard, captcha and the code per door (V86)

- The migration is quick and changes no record. A one-time code that was on stays on, for the panel and the tablet.
- **Scripts of your own that delete rounds or submitted filings stop working**: they need `SET LOCAL app.record_purge = 'on'` in the same
  transaction ([schema.md](schema.md#record-delete-guard)). A backup and a restore are not affected.
- The captcha starts off. To use it: `APP_LOGIN_CAPTCHA_ENABLED=true` in `app.env`, restart, then «امنیت ورود» in the panel
  ([sign-in-code.md](sign-in-code.md#captcha)). **Choose tablets only after every tablet has the new app.** It needs no internet and no font.
- `APP_LOGIN_OTP_ENABLED` is `true` by default. `false` is the way back in when messages stop arriving.
- An installation that sets `APP_HTTP_ANONYMOUS_JSON_PATHS` itself adds `/api/auth/captcha` to it, and one with its own nginx
  configuration adds the path to its sign-in `location` ([the PWA's `docs/deployment.md`](../../offline-first-pwa/docs/deployment.md)).

## Related

- [PWA deployment — nginx, certificates, tablets](../../offline-first-pwa/docs/deployment.md)
- [README § Before production](../README.md#before-production--the-settings-that-must-not-stay-as-they-ship)
- [README § Production sizing](../README.md#production-sizing-jvm-heap-connection-pool-http-threads)
- [docs/jobs.md § Production readiness check](jobs.md#production-readiness-check)

### Coordinating mobile delivery changes with V45 and V46

Deploy the matching mobile and backend releases in the same maintenance window. An older tablet gets HTTP 503 for a batch containing a transient item and can replay the batch using its original action IDs. An older backend provides full directory pages and the legacy backlog display. Save current work before upgrading from a tablet build that still activates its worker immediately. Subsequent web updates activate once all app tabs close.

### Upgrading the history index

Allow an upgrade window and sufficient database and WAL disk space for V47 to update accepted entries and build the history index on existing rounds. V48 analyzes entry statistics. Rehearse migration duration against a restored copy of site history. Review the attachment quarantine grace alongside the site's longest offline shift and storage budget.
