# `deploy/` — everything needed to run this system in containers

Nothing in this directory is used by `mvn`, by the tests, or by a developer running the
application from an IDE. It is the deployment artefacts and only those, so that the repository
root stays the source tree.

For a first installation follow the [Linux runbook](#docker-on-linux--the-complete-runbook). For native services see [deployment](../docs/deployment.md). For any database or file recovery use the [backup guide](../docs/backup.md).

## What is where

| Path | Goes on | What it is |
|---|---|---|
| `Dockerfile` | the **build** machine | Builds the application image from a jar `mvn -o package` already produced. Two stages; the first only takes the jar apart into layers |
| `../.dockerignore` | the **build** machine | Stays at the repository root, because the build context is the repository root. It narrows that context to exactly one file: the jar |
| `app/docker-compose.yml` | the **application** host | The application container, hardened, with its four volumes. Limits sized for a 4 vCPU / 16 GB host |
| `app/app.env.example` | the **application** host | Every environment variable the application reads, explained. Copy to `app.env`, `chmod 600` |
| `postgres/docker-compose.yml` | the **database** host | PostgreSQL 18.7 — the **official** image unless `DB_IMAGE` says otherwise — tuned for a 4 vCPU / 16 GB host, every setting a commented `-c` flag |
| `postgres/postgres.env.example` | the **database** host | Copy to `postgres.env`, `chmod 600` |
| `postgres/initdb/` | the **database** host | One-time cluster initialisation — see below |
| `postgres/report-role.sql` | the **database** host | Only for «گزارش‌های سفارشی» (V78): creates the read-only role and the empty schema its reports use. Run once as the superuser, and again after a restore into a new database — [deployment.md](../docs/deployment.md) |
| `postgres/image/` | the **build** machine — **optional** | The derived PostgreSQL image (`Dockerfile` + `logsheet-entrypoint.sh`): the official image plus a non-root `USER`, a `HEALTHCHECK`, Debian's newer security updates and a major-version guard. **Prefer the official image**; build this only when an audit requires it — see the derived-image section below |
| `backup/` | the application host | The recovery-set job — `logsheet-recovery-backup.sh` with its systemd `.service` and `.timer`, `logsheet-recovery-backup.ps1` for Windows, the settings template `logsheet-recovery.env` and the two tests; each file is named after where it is installed. Procedure for all four cases, restore and drills in [backup.md](../docs/backup.md) |

## Two hosts, two projects

Two hosts, two compose projects, deliberately not one file. A database that shares a compose
project with the application is a database somebody restarts by accident — and `docker compose
down -v` in the wrong directory is the end of the plant's data.

## What `initdb/` actually is

`postgres/initdb` is bind-mounted into the database container at
`/docker-entrypoint-initdb.d`. That path is a convention of the official `postgres` image, not
of this project, and its rules are narrow enough to be worth stating exactly:

**It runs once.** The image's entrypoint looks at the data directory when the container starts.
If it is empty, it runs `initdb` to create a new cluster, starts a temporary server **on a local
socket only**, executes everything in `/docker-entrypoint-initdb.d`, shuts that server down, and
only then starts the real one. If the data directory already holds a cluster, the entrypoint
**skips the whole directory in silence** — no log line you would notice, no error. Scripts added
later never run.

**Filename order, three file types.** `*.sql` is piped to `psql`. `*.sql.gz` / `*.sql.xz` are
decompressed first. `*.sh` is executed if the file has the executable bit, and **sourced into
the entrypoint's own shell if it does not**. That difference matters more than it looks:

- A sourced script's `set -euo pipefail` stays in effect for the rest of the entrypoint, and
  `-u` in particular is not something that script was written to tolerate.
- A sourced script's `exit 1` aborts the entrypoint, not just the script.
- An executed script needs a real shebang on its **first** line. A blank line above `#!/bin/bash`
  makes it inert, and the kernel's `ENOEXEC` sends the file to `/bin/sh` instead — where
  `set -o pipefail` does not exist, so the script dies on its second line.

So: give every `.sh` here the executable bit and a first-line shebang, or neither and accept
that it is sourced. Do not mix.

**Only `psql` is available, and only locally.** During this phase the server is not listening on
TCP and `pg_hba.conf` is temporarily `trust` on the local socket. The scripts run as
`$POSTGRES_USER`, the superuser.

**What belongs in here:** creating roles, granting privileges, installing extensions — anything
that is a property of the cluster rather than of a release. This repository ships exactly one,
`10-app-role.sh.example`, which builds the README's split-role setup: a `NOLOGIN` schema owner
that migrations run as, and a DML-only user the application connects as, which cannot create or
drop anything even if something goes very wrong. Copy it to `10-app-role.sh` and fill in
`APP_DB_USER`/`APP_DB_PASSWORD` in `postgres.env` to use it; leave them empty and the simpler
single-role setup stands.

Restore explicitly after cluster initialisation, with the application stopped. A failed restore during init can leave a non-empty data directory whose remaining scripts are skipped at the next boot. See [backup and restore](../docs/backup.md).

## The variables compose reads about itself

Each compose file reads two kinds of variable and they do not mix:

- **`env_file:` entries** (`app.env`, `postgres.env`) go **into the container**. The application
  and PostgreSQL read them. These hold the secrets.
- **`${...}` substitutions inside the compose file** are read **by compose**, from the shell or
  from a `.env` file sitting beside that compose file: the image tag, the published address and
  port, and the memory, CPU and PostgreSQL tuning values. Copy `.env.example` in the same
  directory; it explains each one and gives its default.

Putting `APP_BIND_IP` in `app.env` does nothing whatsoever, and the symptom is a stack that
publishes on its default — `127.0.0.1` — and is reachable from no other machine.

Both `.env` and `*.env` are already in `.gitignore`; the `*.example` files are not, which is why
they are the ones with the explanations in them.

**The rule for whoever changes the application.** The example files are the only list of settings an
installer sees. So a variable added to `application.properties` (`${NAME:default}`) is added to
`app/app.env.example`, and one added to a compose file (`${NAME:-default}`) to the `.env.example`
beside it, **in the same commit**: a comment that says what it is for, a `# Default:` line, and the
variable, commented out when the default is right for almost everybody. `DeployEnvExampleTest`
fails when one is missing, unexplained, or documented with a default the application no longer
uses. The PWA has the same rule for its `docker/.env.example`.

## Building: two commands that do two different things

```bash
mvn -o clean package
```

**This builds the jar and nothing else.** It runs the full test suite and leaves
`target/backend-offline-first-0.0.1-SNAPSHOT.jar`. It does not know Docker exists; it produces no
image; `docker images` afterwards shows nothing new.

```bash
docker build -f deploy/Dockerfile -t logsheet-backend:1.0.3 --build-arg APP_VERSION=1.0.3 .
```

**This builds the image and compiles nothing.** It copies the jar the previous command produced
out of the build context, takes it apart into layers, and assembles the image. Run in the wrong
order it fails immediately at `COPY target/backend-offline-first-*.jar` — there is no jar to copy,
and that is the whole error.

So, one after the other:

```bash
mvn -o clean package \
  && docker build -f deploy/Dockerfile -t logsheet-backend:1.0.3 --build-arg APP_VERSION=1.0.3 .
```

Or, if you would rather compose did the second half (identical result, same Dockerfile):

```bash
mvn -o clean package && docker compose -f deploy/app/docker-compose.yml build
```

**Both commands run from the repository root**, not from `deploy/`. The `-f` only says where the
Dockerfile is; the trailing `.` is the build context, and it has to be the root because that is
where `target/` and `.dockerignore` are. Verified on 2026-10-20: the image builds from
`deploy/Dockerfile` with the context at the root, and reports `uid=10001(logsheet)` with all four
writable paths present and owned by it.

**`-t logsheet-backend:1.0.3`** is the name and tag the compose file then runs. **Tag every build
and never use `latest`**: the tag is the answer to "which version is in production", and `latest`
makes that question unanswerable. **`--build-arg APP_VERSION=1.0.3`** only fills in the image's
OCI `version` label, which is where `docker inspect` reports it; the tag is what actually selects
the image.

Carrying it to a host with no registry and no internet route:

```bash
docker save logsheet-backend:1.0.3 | gzip > logsheet-backend-1.0.3.tar.gz
# on the plant host
docker load < logsheet-backend-1.0.3.tar.gz
```

## What the image does, and why

| Choice | Reason |
|---|---|
| Two stages, the first only running `java -Djarmode=tools … extract --layers --launcher` | The four layers — dependencies, loader, snapshot-dependencies, application — mean a code change ships one small layer instead of a 93 MB jar |
| `eclipse-temurin:25.0.5.1_2-jre-resolute@sha256:a0862ac8…`, named once in `ARG JRE_IMAGE` for both stages | A JRE, not a JDK: the compiler has no business on a plant host. Pinned to the exact build and Ubuntu release — 26.04 "resolute": the same JRE as on 24.04, a newer package set, standard support to 2031 — and, **since 1.0.2, to the digest as well**: upstream can rebuild a tag for OS fixes, never a digest. Docker resolves by the digest and ignores the tag when both are given. **The digest needs the base to have been pulled on the build machine**; a base that arrived by `docker load` carries no registry digest, and that build must pass the tag alone (`--build-arg JRE_IMAGE=eclipse-temurin:25.0.5.1_2-jre-resolute`). Moving to a newer base build means changing both halves of that line together |
| `USER 10001:10001`, numeric, no shell, no home | Numeric so a Kubernetes `runAsNonRoot` check can verify it without resolving a name; fixed so volume ownership survives a rebuild |
| The health probe is `deploy/healthcheck.sh`, not `curl` (since 1.0.2) | The probe has to ask for `/actuator/health/readiness`, which includes the database — a TCP check on 8081 comes back healthy with PostgreSQL down, the exact failure "Confirm it is actually up" above warns about. It used to do that with `curl`, which was in the image for that one line and brought 23 packages with it (libcurl, GnuTLS, LDAP, SASL, Kerberos, libssh2 …), each listed by a scan against this image. The script makes the same request through bash's `/dev/tcp` and exits 0 only on `HTTP/1.x 200`. Exec form, so no `/bin/sh` is started. **A compose file or a runbook that still says `curl -fsS …/readiness` as the container's health test fails on 1.0.2** — use `["CMD", "/usr/local/bin/healthcheck"]` |
| `apt-get upgrade`, then `apt-get purge --auto-remove curl p11-kit p11-kit-modules fontconfig` (since 1.0.2) | Ubuntu publishes security fixes faster than the base image is rebuilt, and an image scan lists every one of them as this image's. It cannot change Java: Temurin is unpacked into `/opt/java/openjdk`, not installed as a package (`dpkg -S /opt/java/openjdk` finds nothing). Then everything the application never uses goes: 126 packages become 92. `p11-kit` served the base image's own entrypoint, which is replaced; `fontconfig` serves AWT, and nothing here draws — **the Excel exports set column widths by number and never call `autoSizeColumn`, the one POI path that needs a font**. An export or a feature that renders an image or calls `autoSizeColumn` would fail **at run time** on this image: put `fontconfig` back in the same commit. The build fails if any of the removed packages is still installed afterwards |
| `/usr/bin/pebble` and `/__cacert_entrypoint.sh` deleted (since 1.0.2) | Two files the base image ships outside the package manager and this image never runs. `pebble` is Canonical's service manager, a 10 MB Go binary that a scan reports by its Go standard library; the entrypoint called `p11-kit`'s `trust`, which is gone |
| No setuid or setgid file (since 1.0.2, CIS Docker 4.8) | The base image had eleven — `su`, `mount`, `umount`, `passwd`, `chsh`, `chfn`, `gpasswd`, `chage`, `expiry`, `unix_chkpwd`, `pam_extrausers_chkpwd`. `no-new-privileges` already made the bit inert in the compose file; clearing it makes that true of the image however it is started. The build fails if one is left |
| `-XX:MaxRAMPercentage=60` rather than `-Xmx` | The container's memory limit is the number that matters; a hard-coded heap drifts away from it the first time somebody changes one of the two. 60% of the 12 GB limit in the compose file is ~7.2 GB — the heap for a dedicated 4 vCPU / 16 GB application host (README § "JVM heap") |
| `-XX:+ExitOnOutOfMemoryError` | A half-alive instance is worse than a restarted one: the health probe can still pass while every request fails |
| `/data/attachments`, `/data/imports`, `/data/template-guides`, `/logs` created and chowned in the image | So the container can run with a read-only root filesystem and still have somewhere to write — and so a fresh **named volume** inherits the right ownership |

## Host directories: `chown 10001:10001`, or it will not start

The compose file ships **named volumes** for all four writable paths, and a named volume takes its
ownership from the image — where those directories belong to uid 10001. Nothing to do.

**A bind mount does not.** A host directory keeps the ownership the host gave it, which is
normally `root:root`, and the process inside the container is uid 10001. It cannot write there.
What you see is not a permission message from the application — it is a Logback stack trace at
start-up, or an attachment upload that fails with a server error, and both read like a code
fault.

So if you map any of these to a host path — because you want the logs where `journalctl` users
expect them, or the attachments on a specific LVM volume with its own backup schedule — hand the
directories over first:

```bash
sudo mkdir -p /srv/logsheet/{attachments,imports,template-guides,logs}
sudo chown -R 10001:10001 /srv/logsheet
sudo chmod 750 /srv/logsheet/*
```

| Container path | What it holds | If you bind mount it |
|---|---|---|
| `/data/attachments` | Operators' photographs, voice notes, video. **The volume that must be backed up with the database** — empty when `APP_STORAGE_TYPE=s3` puts them in a bucket ([deployment.md](../docs/deployment.md#attachments-in-an-s3-bucket)); pass the `APP_STORAGE_S3_*` variables in the service's `environment` | `chown 10001:10001` |
| `/data/imports` | Uploaded Excel files waiting for an import job | `chown 10001:10001` |
| `/data/template-guides` | Template guide documents | `chown 10001:10001` |
| `/logs` | Logback's rotating files | `chown 10001:10001` |

and in `deploy/app/docker-compose.yml`, replace the named volume with the path:

```yaml
    volumes:
      - /srv/logsheet/attachments:/data/attachments
      - /srv/logsheet/imports:/data/imports
      - /srv/logsheet/template-guides:/data/template-guides
      - /srv/logsheet/logs:/logs
```

The uid is fixed in the Dockerfile precisely so this command can be written down once. If you
ever change it there, every bind-mounted directory needs the same `chown` again.

### PostgreSQL is the opposite case — do not `chown` it, and never `chmod 777` it

The two containers are not symmetrical, and treating them the same breaks one of them.

| | `deploy/app` | `deploy/postgres` |
|---|---|---|
| Starts as | **uid 10001 directly** (`USER 10001:10001` in `deploy/Dockerfile`) | **root**, then drops to `postgres` — with the official image, the default |
| Can it fix the directory's ownership itself? | **No.** It has no way to become anything else | **Yes.** The official entrypoint `chown`s the data directory before dropping privileges |
| A bind mount therefore needs | `chown -R 10001:10001` **before** the first start | nothing — an empty directory on a real local filesystem is enough |

**The optional derived image is the exception** (`deploy/postgres/image/`, § "The derived
PostgreSQL image"): it starts as uid 999 directly, so for it the right-hand column becomes the
app's rule — `sudo chown 999:999` the host directory before the first start. Everything below
describes the official image unless it says otherwise.

So for the data directory, this is the whole procedure:

```bash
sudo mkdir -p /srv/pgdata
```

and in `deploy/postgres/docker-compose.yml`, replace the named volume with the path — mounted at
`/var/lib/postgresql`, **not** at `.../data`, for the reason the compose file explains at length:

```yaml
    volumes:
      - /srv/pgdata:/var/lib/postgresql
```

**Do not pre-`chmod` it, and above all do not `chmod 777` it "to be safe".** PostgreSQL refuses
to start on a data directory that is group- or world-accessible, and says so in a way that looks
like a corrupt volume rather than a permissions mistake:

```
FATAL:  data directory "/var/lib/postgresql/18/docker" has invalid permissions
DETAIL:  Permissions should be u=rwx (0700) or u=rwx,g=rx (0750).
```

The entrypoint sets `0700` itself. Leave it alone and it is right; widen it and the cluster will
not come up.

**Two bind mounts in that compose file are not the data directory and do follow the app's rule:**

| Host path | Container path | Written by | Needs |
|---|---|---|---|
| `./backups` | `/backups` | `pg_dump` / `pg_restore`, run through `docker compose exec` — which runs as the image's `USER`: **root** with the official image, **uid 999** with the derived one | official: nothing; derived: writable by uid **999** |
| `./initdb` | `/docker-entrypoint-initdb.d` | nothing; **read** by the entrypoint — as root (official) or as uid 999 (derived) | `0755`, and the scripts executable |

Measured on 2026-11-15: with the official image, `docker compose exec` reports uid 0 and
`pg_dump` writes into a root-owned `backups/` without complaint; with the derived image it reports
uid 999 and the same directory fails as described next.

`mkdir -p backups` beside the compose file (which `deploy/README.md` already tells you to do)
gives a directory owned by whoever ran it. If `pg_dump` then reports `could not open file
"/backups/db.dump" for writing: Permission denied`, that is this, and the fix for the derived image is:

```bash
# read the image's own uid rather than trusting a number from a document
docker compose exec db id -u postgres

sudo chown 999:999 backups        # or whatever the line above printed
sudo chmod 0700 backups
```

Restrict access to the database dumps to the backup and restore accounts.

**If you run Docker with user-namespace remapping**, neither container's entrypoint can `chown`
across the remap and both need the host directory owned by the *remapped* uid. That is a whole
host-level configuration decision, not a per-service one — decide it before the first start.

## Publishing on port 80 instead of 8081

Change the host side of the mapping — the left-hand number — and nothing else:

```yaml
    ports:
      - "80:8081"
```

**This works even though the container runs as a non-root user**, which is the part that
surprises people: the host-side socket is opened by the Docker daemon, which is root, not by the
application. The application keeps listening on 8081 inside the container, so `EXPOSE`, the
health probe and `SERVER_PORT` all stay as they are. Verified on 2026-10-18 — the binding is
accepted and `docker port` reports `8081/tcp -> 0.0.0.0:80`.

Three things to decide with it:

- **Bind it to one interface.** `"80:8081"` listens on every address the host has. Name the
  private one and the question of exposure stops depending on the firewall alone:
  ```yaml
      - "10.0.0.12:80:8081"
  ```
- **Do not do this on the nginx host.** In the three-host topology nginx owns 80 and 443; the
  application is on its own machine, where 80 is free. If you ever collapse the two onto one
  host, nginx keeps 80 and the application keeps 8081.
- **It changes nothing about TLS.** Port 80 is still plain HTTP. If browsers are to reach the
  panel directly on it, read §17 in [roadmap.md](../docs/roadmap.md) first — that is the decision about
  administrator credentials in cleartext, and it does not go away by renumbering the port.

If instead you want the application *itself* to listen on 80 inside the container, set
`SERVER_PORT=80` in `app.env` and change `EXPOSE`/the health probe to match. There is no reason
to: the published port is what the outside world sees either way, and 8081 inside keeps the
container identical to every other way of running this application.

## The application compose file, and the two traps in it

`read_only: true`, `cap_drop: ALL`, `no-new-privileges`, `user: "10001:10001"` and a `tmpfs` for
`/tmp` (Tomcat stages multipart uploads there, so it is sized above the 50 MB request ceiling).
Every key in the file carries a comment explaining what it is for; the two worth repeating here:

**Logs are a named volume, not a bind mount** — see the section above for why, and for the
`chown` if you want it on the host anyway.

**`replicas: 1`, and nothing that scales it.** `docker compose up -d` is safe: it stops the old
container before starting the new one. `docker compose up --scale app=2` is not, and neither is a
second `docker run` beside it. Log sheet generation defends itself now (a losing instance rolls
its rounds back and logs a warning), but the three storage directories are not shared and a
second instance starting will mark the import the first one is *running* as failed and delete its
uploaded file. [roadmap.md §19](../docs/roadmap.md) is the full inventory.

## Environment

Everything environment-specific arrives as an environment variable; nothing is baked into the
image. Copy `deploy/app/app.env.example` to `app.env` beside it, fill it in, `chmod 600` it —
`*.env` is already in
`.gitignore`. The example file holds **every** variable the application reads, each with an
explanation and its default (since 2026-12-22, kept so by `DeployEnvExampleTest`), in nine groups:
what must be set, paths and clock, Active Directory, sign-in and the network in front, other
systems, file storage, sizes and limits, scheduled work, and logs and tuning. Only the first group
needs an answer before the first start.

A developer's `src/main/resources/application-local.properties` (gitignored, README «Local
settings») **never reaches the image**: `maven-jar-plugin` leaves it out of the JAR, and the build
context is the JAR alone (`.dockerignore`). `local` is the default profile, so a container started
with no `SPRING_PROFILES_ACTIVE` logs `profile is active: "local"`, finds no such file and runs on
`application.properties` and `app.env` exactly as before; with `json-logs` set, `local` is not
active at all.

**One value is baked into the image, as a default that `app.env` overrides:**
`APP_SECURITY_TRUSTED_PROXIES=127.0.0.0/8,::1/128,172.16.0.0/12` (issue B-08). Here nginx reaches the
application through a Docker bridge, so its connection arrives from the bridge gateway, and Docker's
default pools sit inside `172.16.0.0/12`. `X-Forwarded-For` is believed only from these addresses.
On a custom Docker network with another range, set it to that network. Never set it to the plant
LAN: any client there could then choose the address recorded for its session and its failed logins.

**`TZ=Asia/Tehran` is not optional.** Reports and the scheduler pin the zone in code, so their
numbers are safe either way — but the attachment directory is sharded by `LocalDate.now()` and
Logback stamps lines with the system zone. A container without `TZ` runs on UTC, which puts
photographs in yesterday's folder and every log line three and a half hours out.

Note the difference between the two kinds of variable in a compose setup: `env_file:` entries go
**into the container** (the application reads them), while `${...}` substitutions inside the
compose file itself (`APP_VERSION`, `APP_MEMORY_LIMIT` …) are read **by compose**, from the
shell or a `.env` file beside it. Putting `APP_VERSION` in `app.env` would do nothing.

## PostgreSQL on its own host

`deploy/postgres/docker-compose.yml` with `postgres.env.example`, and an `initdb/` directory
for the one-time role setup. It is deliberately a separate project on a separate machine: a
database that shares a compose project with the application is a database somebody restarts by
accident — and `docker compose down -v` in the wrong directory is the end of the plant's data.

```bash
cd deploy/postgres
cp postgres.env.example postgres.env && chmod 600 postgres.env   # fill in POSTGRES_PASSWORD
install -d -m 0700 backups
docker compose up -d
```

**The data volume mounts at `/var/lib/postgresql`, not at `/var/lib/postgresql/data`.** This is
not interchangeable and it is the first thing that will bite: from version 18 these images keep
the cluster in a major-version-specific subdirectory so a later `pg_upgrade --link` does not have
to cross a mount boundary, and a volume at the old path is refused outright —

```
Error: in 18+, these Docker images are configured to store database data in a
       format which is compatible with "pg_ctlcluster" …
       Counter to that, there appears to be PostgreSQL data in:
         /var/lib/postgresql/data (unused mount/volume)
```

**The image is the official `postgres:18.7-trixie` pinned by digest**
(`sha256:64c8b0d31e4ab6ea665e8426ea406a94bf52de3c05b3a4a8bf713704eefa9328`, the registry index
confirmed on 2026-12-02, server package `18.7-1.pgdg13+5`) unless `DB_IMAGE` in the `.env`
beside the compose file names another. Keep it that way unless an audit demands otherwise —
§ "The derived PostgreSQL image" below is that alternative, what it changes, and what it costs.

Every server setting is a `-c` flag in the compose file with a comment saying why, tuned for a
dedicated database host of **4 vCPU and 16 GB**: `shared_buffers=4GB`, `effective_cache_size=9GB`,
`work_mem=32MB`, `maintenance_work_mem=1GB`, `max_connections=100`, `max_parallel_workers=4`, SSD
costs (`random_page_cost=1.1`, `effective_io_concurrency=200`), WAL sizing, and — operationally
the most useful one — `log_min_duration_statement=1000`, which is how a slow page gets diagnosed
without turning on full statement logging. The container is limited to 12 GB and 3.5 CPUs.

**The container's memory limit is also the database's cache.** cgroups charge a cached file page
to the container that read it, so the page cache of PostgreSQL's data files lives *inside* the
12 GB limit, not in the RAM left outside it — the host's `free` can show gigabytes available
while the database is evicting its own cache. That is why `effective_cache_size` is ~75% of the
limit rather than of the host, and why caching more means raising the limit. The same limit also
covers `/dev/shm` and the nightly `pg_dump`: [the backup job](../docs/backup.md#install-linux)
([`backup/logsheet-recovery-backup.sh`](backup/logsheet-recovery-backup.sh)) connects to the
published port from the host, but the server process that answers it runs in this container.

Two settings that can only be chosen **before the first start**, because they are properties of
`initdb`:

- **`--data-checksums`** (in `POSTGRES_INITDB_ARGS`): PostgreSQL verifies every page it reads, so
  silent disk corruption becomes an error instead of a wrong number years later. Turning it on
  afterwards means a dump and restore.
- **Collation.** Left at the image default on purpose. The `ux_*_lower` indexes use `lower()`,
  which is identity for Persian letters, so uniqueness is correct either way; `ORDER BY` on
  Persian text then sorts by code point, which is close to alphabetical but not exact. If a site
  ever decides it must be exact, that is an `initdb` decision too — and it has to match any dump
  you intend to restore.

**`initdb/` runs once.** The entrypoint executes its scripts in filename order the first time the
data volume is initialised, and skips the directory entirely ever after — silently, with no log
line you would notice. [initialisation rules](#what-initdb-actually-is) has the full rules, including
the `.sh` executable-bit difference that decides whether a script is *run* or *sourced into the
entrypoint's own shell*, and why **restoring a dump does not belong in here**.
`initdb/10-app-role.sh.example`
creates the README's split-role setup — a `NOLOGIN` schema owner that migrations run as, and a
DML-only user the application connects as, which cannot create or drop anything even if something
goes very wrong. Copy it to `initdb/10-app-role.sh` and set `APP_DB_USER`/`APP_DB_PASSWORD` in
`postgres.env` to use it; leave them empty and the simpler single-role setup stands, which is what
the development database does. **With the split role, the application must start with
`SPRING_FLYWAY_ENABLED=false`** and migrations must be run once per release by the owner —
otherwise it fails with `42501`, because Flyway creates its own history table first.

**Publishing.** The file publishes on `${DB_BIND_IP:-127.0.0.1}:5432` so that a stack nobody
configured exposes nothing. Set the private address the application host reaches this machine on
in a `.env` file beside the compose file — **not** in `postgres.env`, which compose does not read
for substitution:

```bash
# deploy/postgres/.env
DB_BIND_IP=10.0.0.11
```

> ⚠ **A published port bypasses ufw.** Docker writes its own DNAT rules into the `nat` table and
> they are evaluated before ufw's `INPUT` chain ever sees the packet, so `ufw deny 5432` does not
> close a port published on `0.0.0.0` and `ufw allow from <ip>` is not what is keeping anyone
> out. Binding to one address is the control that actually works. If you want a rule as well, it
> has to go in the chain Docker leaves for exactly this:
>
> ```bash
> iptables -I DOCKER-USER -p tcp --dport 5432 ! -s <application-host-ip> -j DROP
> ```
>
> The same is true of the application's published port on its own host.

For either database image follow the [backup and restore guide](../docs/backup.md).

## The derived PostgreSQL image — optional, and only for an audit

**Use the official image.** `deploy/postgres/docker-compose.yml` runs one pinned digest of
`postgres:18.7-trixie` unless told otherwise, and that is the recommendation: it is the image
PostgreSQL's packagers and the Docker Official Images team test, patch and rebuild, and the one
every PostgreSQL runbook — this one included — assumes. Build the derived image in
`deploy/postgres/image/` only when something you cannot otherwise satisfy demands it. In practice
that is a security review the official image cannot pass as it stands:

| Finding | Why the official image has it | What the derived image does |
|---|---|---|
| CIS Docker Benchmark 4.1 — no `USER` | It starts as root, prepares the data directory, then drops to `postgres` itself | `USER 999:999` — starts as `postgres` |
| CIS 4.6 — no `HEALTHCHECK` | The compose file has one; an image scanner only reads the image | The same `pg_isready` probe, in the image |
| ~60 CVEs in `/usr/local/bin/gosu` | A small Go binary built with an old Go runtime — gosu 1.19 with Go 1.24.6, in every 18.x image so far | Removed. The entrypoint calls it only when it starts as root, which this image never does |
| Debian packages with a fix available | Debian publishes security updates faster than the image is rebuilt | `apt-get upgrade`, with every PostgreSQL package held first |
| A private key, `/etc/ssl/private/ssl-cert-snakeoil.key` | Generated by `ssl-cert` while the image is built — the same key in every copy. Unused: `ssl = off`, and `ssl_cert_file` defaults to `server.crt` | Removed from the running container — see "What it does not fix" |

It also adds one thing that is not about an audit: a guard against the major-version trap in
§ "Major version upgrade" below.

```bash
# build machine — it needs the Debian and PostgreSQL mirrors; the context is that directory only
docker build -t logsheet-postgres:18.7-trixie deploy/postgres/image
docker save logsheet-postgres:18.7-trixie | gzip > logsheet-postgres-18.7-trixie.tar.gz

# database host, in deploy/postgres
docker load < logsheet-postgres-18.7-trixie.tar.gz
echo 'DB_IMAGE=logsheet-postgres:18.7-trixie' | sudo tee -a .env
sudo chown 999:999 backups                    # § Host permissions, below
sudo docker compose up -d
```

### What it changes — measured against the official image it is built from

Every file in both images hashed and compared — 9,163 paths in the official image, 9,160 in the
derived one:

- **Removed:** `/usr/local/bin/gosu`; the snakeoil key, its certificate, and the hash link
  `/etc/ssl/certs/ce275665.0` that pointed at the certificate.
- **Added:** `/usr/local/bin/logsheet-entrypoint.sh`.
- **Changed:** `libz.so.1.3.1` — the one Debian security update published since
  `postgres:18.7-trixie` was built (zlib: CVE-2026-27171, CVE-2026-76844, CVE-2026-85091) — and
  the apt and dpkg bookkeeping that records it.
- **PostgreSQL itself: identical.** All 1,865 paths under `/usr/lib/postgresql`,
  `/usr/share/postgresql` and libpq hash the same. The same server, extensions and defaults, so no
  difference in behaviour or performance can come from the server's side.

The build holds every package whose version carries `pgdg` — the server, its JIT, the client,
libpq, `postgresql-common` — before `apt-get upgrade`, and fails if it finds nothing to hold.
Without that, a rebuild after 18.8 reached the mirror would put 18.8 binaries into an image
tagged 18.7 (AGENTS.md #207). The build log shows it working: `1 upgraded, … 2 not upgraded` —
zlib, and the two held `postgresql-common` packages that had a newer version waiting.

Everything else is the official image's: the same `docker-entrypoint.sh`, `PGDATA`, `PG_MAJOR`,
`LANG`, `STOPSIGNAL SIGINT` (PostgreSQL's fast shutdown), volume and port. `CMD ["postgres"]` is
restated, because a new `ENTRYPOINT` resets the inherited one.

### Host permissions — what to do when you switch to it

The official image starts as root and fixes ownership itself; the derived image starts as uid 999
and cannot. For each mount:

| Mount | Official image | Derived image |
|---|---|---|
| Data — a **named volume** (the shipped default) | nothing | **nothing.** Docker gives an empty named volume the image's ownership (999), and a volume the official image initialised is already 999 |
| Data — a **host directory** (`/srv/pgdata`) | nothing; the entrypoint `chown`s it | **`sudo chown 999:999 /srv/pgdata`** before the first start. Otherwise: `mkdir: cannot create directory '/var/lib/postgresql/18': Permission denied`, exit 1 |
| `./backups` | nothing — `docker compose exec` runs as root | **`sudo chown 999:999 backups`** — `exec` now runs as uid 999. Otherwise the nightly job fails: `pg_dump: error: could not open output file "/backups/…": Permission denied` |
| `./initdb` | read as root | read as uid 999 — `0755` on the directory and the scripts, which the runbook already sets |
| The data directory's mode | `0700`, set by the entrypoint | the same; never widen it |

Each row was reproduced on 2026-11-15 (§ "What was verified"). One thing that misleads a test of
it: an **empty** named volume cannot stand in for a host directory, because Docker refills it from
the image, ownership included, at every mount (AGENTS.md #208).

### Switching between the two images

Either image opens the other's data: the path, the uid (999) and the server binaries are the
same. Switching in either direction is `DB_IMAGE` in `.env` and `docker compose up -d`, plus the
host-permission steps above when the derived image is the new one. Verified with the
application's real schema on one volume — official 18.4, then the derived 18.7, then the official
18.7 — with every table's row count and the complete data dump identical at each step.

A minor upgrade of the derived image is a rebuild, `--build-arg PG_TAG=18.8-trixie`, and a new
tag. Rebuild it at every minor release; an old derived image does not get the official image's
fixes.

To stop using it, remove `DB_IMAGE` from `.env` and `docker compose up -d`. Nothing on disk
changes.

### What it does not fix

- **The snakeoil key is still in the official layer underneath.** Deleting a file in a layer
  above hides it from the running container, but the image still carries the layer that contains
  it, and a scan of `/var/lib/docker` on the host reads every layer on disk. Such a scan will keep
  reporting the key for as long as any image built on `postgres:*` is on that host. The finding is
  unused material — the server runs with `ssl = off`, and `ssl_cert_file` defaults to
  `server.crt` — so its answer is that explanation, not another image. Flattening the image into
  one layer would remove it, at the price of everything that makes this a thin layer over the
  official image.
- **Debian CVEs that Debian has not fixed** are in both images until Debian publishes the fixes;
  the next rebuild then picks them up.
- **The connection is still unencrypted.** `ssl = off` is the default of both images. TLS between
  the application and the database needs a certificate from the plant's CA, mounted and enabled
  explicitly — never the snakeoil pair.

## Major version upgrade (18 → 19)

**Changing the tag is not an upgrade, and it does not fail — it creates a second, empty database.**

From version 18 the official images keep the cluster in a subdirectory named after the major
version, `PGDATA=/var/lib/postgresql/18/docker`, so that `pg_upgrade --link` can later put
`19/docker` beside it on the same volume. The consequence: start a 19 image on this volume and its
`PGDATA`, `19/docker`, is empty. An empty `PGDATA` is exactly what the entrypoint exists to
initialise. It runs `initdb` and the `initdb/` scripts and starts a new, empty database beside the
real one. What happens next depends on how the application logs in:

| Runbook shape | After the wrong tag |
|---|---|
| 1 — superuser | **Silent.** `postgres.env` gives the new cluster the same password, the application logs in, Flyway builds the schema from V1, and the plant carries on writing into the wrong database while its data sits untouched one directory over |
| 2 — own role, owns the database | Loud: the role was created by hand and does not exist in the new cluster, so the application cannot log in |
| 3 — split role | Loud: `initdb/` recreates the roles, but Flyway is off, so `ddl-auto=validate` finds no tables and the application refuses to start |

**The derived image refuses.** Its entrypoint checks first: when `PGDATA` holds no cluster but the
volume holds one from another version — any `/var/lib/postgresql/*/docker`, or the pre-18
`/var/lib/postgresql/data` — it stops with exit code 1 before anything is created:

```
FATAL: refusing to create a new, empty PostgreSQL cluster in /var/lib/postgresql/19/docker.
This volume already holds a cluster from another PostgreSQL version:
    /var/lib/postgresql/18/docker   (PostgreSQL 18)
…
Nothing has been written.
```

`LOGSHEET_ALLOW_NEW_CLUSTER=1` lets one start through, for the step of an upgrade where a new
cluster beside the old one is the intent. Only a server start is checked; `docker exec` and
one-off commands such as `psql` are not affected.

**The official image has no such check.** With it, the protection is procedure: never change the
major version of the tag as part of anything else, and read this section first.

**The upgrade itself** is a planned operation, with the application stopped and a fresh backup
taken. For a database this size — under 100 MB a year — the simplest path is a dump and a
restore into a new cluster: the nightly job's own `pg_dump --format=custom` from the 18
container; a new volume, or a new compose project, for 19; `pg_restore` into it; then the
application pointed at it, and the 18 volume left untouched until the new one has run for a
while. `pg_upgrade --link` in place is faster for a large database, and is what the `18/docker`
layout was designed for; it is **not** described or tested here. Either way, read the 19 release
notes' migration section first.

## Docker on Linux — the complete runbook

Ubuntu 22.04/24.04, the three-host topology, start to finish. Two of the hosts are built here;
nginx is the third; follow the [PWA deployment guide](../../offline-first-pwa/docs/deployment.md).

Throughout: **`10.0.0.11` is the database host and `10.0.0.12` is the application host.**
Substitute your own and nothing else changes.

The compose files are sized for these machines, and each says so in a comment beside its limits:

| Host | Machine | Container limit | Of which |
|---|---|---|---|
| database | 4 vCPU, 16 GB | 12 GB, 3.5 CPUs | `shared_buffers` 4 GB; the rest is backends, `/dev/shm` and the page cache of the data files |
| application | 4 vCPU, 16 GB | 12 GB, 3.5 CPUs | ~7.2 GB heap (`MaxRAMPercentage=60`); the rest is the JVM's own memory, the `/tmp` tmpfs and the attachments' page cache |
| nginx | 2 vCPU, 16 GB | 1 GB, 1.75 CPUs | nginx uses tens of megabytes. The file is the PWA repository's `docker/docker-compose.yml` |

The two 4 vCPU hosts keep about 3 GiB and half a core outside their container, so the OS,
`dockerd` and an SSH session still have room when the container sits at its ceiling; the nginx
host keeps a quarter of a core and, since nginx needs so little, most of its RAM. On other
hardware, change a host's limits and — on the database host — the memory settings in `command:`
and `max_parallel_workers` together; the comment beside each value says how it scales.

### 0. On the build machine — the image

The plant hosts have no internet route, so the image is built where there is one and carried
over as a file.

```bash
cd <this checkout>
mvn -o clean package
docker build -f deploy/Dockerfile -t logsheet-backend:1.0.3 --build-arg APP_VERSION=1.0.3 .
docker save logsheet-backend:1.0.3 | gzip > logsheet-backend-1.0.3.tar.gz

# the database image: the OFFICIAL one, at the digest named in docker-compose.yml …
docker pull postgres:18.7-trixie@sha256:64c8b0d31e4ab6ea665e8426ea406a94bf52de3c05b3a4a8bf713704eefa9328
docker save postgres:18.7-trixie@sha256:64c8b0d31e4ab6ea665e8426ea406a94bf52de3c05b3a4a8bf713704eefa9328 | gzip > postgres-18.7-trixie.tar.gz
# … or, only if an audit requires it, the derived one (§ "The derived PostgreSQL image")
docker build -t logsheet-postgres:18.7-trixie deploy/postgres/image
docker save logsheet-postgres:18.7-trixie | gzip > logsheet-postgres-18.7-trixie.tar.gz
```

Carry over the image tarballs and the `deploy/` directory, and nothing else. The jar is inside
the image; the source tree is needed on neither host. The database host has no internet route
either, so `docker compose up` there could not pull PostgreSQL itself.

### 1. Both hosts — install Docker from the site's offline package set

Stage the Docker Engine, CLI, containerd, Compose plugin and dependencies for the target Ubuntu release and architecture on the build machine. Use the site's signed internal package mirror or verified offline package set. Install the packages on each plant host before loading the saved images. Include the firewall persistence package when using the rules below. No public registry or package mirror is required on either plant host.

```bash
sudo systemctl enable --now docker
docker version
docker compose version
```

`restart: unless-stopped` only survives a reboot if the daemon itself starts at boot, which is
what `enable` above is for. Confirm with `systemctl is-enabled docker`.

### 2. Database host (10.0.0.11)

```bash
sudo mkdir -p /opt/logsheet
sudo cp -r deploy /opt/logsheet/
docker load < postgres-18.7-trixie.tar.gz
cd /opt/logsheet/deploy/postgres
sudo install -d -m 0700 backups
```

With the derived image instead, load its tarball, add `DB_IMAGE=logsheet-postgres:18.7-trixie`
to the `.env` below, and `sudo chown 999:999 backups` — the one host step it adds
(§ "The derived PostgreSQL image").

**The environment file**, which holds the superuser password:

```bash
sudo cp postgres.env.example postgres.env
sudo chmod 600 postgres.env
openssl rand -base64 36          # paste into POSTGRES_PASSWORD
sudo nano postgres.env
```

**The address it publishes on** — a separate file, because compose reads this one about itself
rather than passing it into the container:

```bash
sudo cp .env.example .env
sudo nano .env                   # DB_BIND_IP: this host's private address
```

The same file holds the memory, CPU and tuning values. The defaults fit a dedicated host of 16 GB
and 4 cores; `.env.example` has a ready set for 8 GB.

**The database role.** Three shapes, and the middle one is what most installations want. Pick
before the first `up`, because `initdb/` runs exactly once:

| | Who the app connects as | Owns the schema | Flyway | Restore as |
|---|---|---|---|---|
| **1. Superuser** | `postgres` | `postgres` | on | `postgres` |
| **2. Own role, owns the database** — *recommended* | `offline_app` | `offline_app` | on | `offline_app` |
| **3. Split role** (`10-app-role.sh`) | `offline_app`, DML only | `offline_owner` | **off** | `offline_owner` via `--role` |

**Shape 1** is the default and needs nothing: leave `APP_DB_USER`/`APP_DB_PASSWORD` empty, the
script does nothing, the application connects as the superuser and Flyway migrates on every
boot. Fine for a test host; on a production one it means the application can drop any database
on the cluster.

**Shape 2 — one dedicated role that owns its own database.** Not an `initdb/` script, because it
is two statements you run once. Leave `APP_DB_USER` empty, bring the stack up, then:

```bash
docker compose exec db psql -U postgres -v ON_ERROR_STOP=1 \
  -c "CREATE USER offline_app WITH PASSWORD 'StrongPassword';" \
  -c "ALTER DATABASE offline_first_db OWNER TO offline_app;"
```

Then point `app.env` at it — `SPRING_DATASOURCE_USERNAME=offline_app`, Flyway left on — and that
is the whole setup. **No `GRANT`, now or ever after a migration**: owning the database carries
ownership of `public` (it belongs to `pg_database_owner`, whose only member is implicitly the
database owner), and every table Flyway creates is owned by the role that queries it.

It is also the shape with the simplest restore — two commands, no superuser — which is the
reason to prefer it over the `GRANT USAGE, CREATE` variant that reaches the same first boot.
See [restore ownership and grants](../docs/backup.md#restore).

**Shape 3 — the split role**, when policy forbids a runtime user holding DDL rights at all (the
README's "Two database roles" sets out the trade):

```bash
sudo cp initdb/10-app-role.sh.example initdb/10-app-role.sh
sudo chmod 755 initdb/10-app-role.sh      # executable, or the entrypoint sources it instead
# then set APP_DB_USER and APP_DB_PASSWORD in postgres.env
```

It buys one thing — a compromised or buggy application cannot `DROP TABLE` — and costs three:
`SPRING_FLYWAY_ENABLED=false` with migrations as a separate deployment step, a restore that must
pass `--role=offline_owner`, and a setup that exists only on a volume initialised with the script
in place. Choose it deliberately; do not drift into it by creating a role by hand and leaving
Flyway on, which is neither shape 2 nor shape 3 and is described by no runbook.

**Start it**, and watch the first boot — this is the only time `initdb/` ever runs:

```bash
sudo docker compose up -d
sudo docker compose logs -f db
```

What a correct first boot says, in order: `initdb` creating the cluster, then
`/docker-entrypoint-initdb.d/10-app-role.sh` if you installed it, then `database system is ready
to accept connections`. Then:

```bash
sudo docker compose ps                     # STATUS must reach (healthy), not merely Up
sudo docker compose exec db psql -U postgres -d offline_first_db \
  -c "SHOW timezone" -c "SHOW password_encryption" -c "SHOW data_checksums"
```

Expected: `Asia/Tehran`, `scram-sha-256`, `on`.

**The firewall.** Binding to `10.0.0.11` already keeps the port off every other interface. ufw
cannot add to that for a *published* port — see the warning in § "PostgreSQL on its own host" —
so the rule that matters goes in `DOCKER-USER`, and ufw is left to protect SSH and anything not
published by Docker:

```bash
sudo iptables -I DOCKER-USER -p tcp --dport 5432 ! -s 10.0.0.12 -j DROP
sudo netfilter-persistent save  # iptables-persistent installed from the site package set
```

Without `netfilter-persistent` that rule is gone at the next reboot, and nothing says so.

### 3. Application host (10.0.0.12)

```bash
sudo mkdir -p /opt/logsheet
sudo cp -r deploy /opt/logsheet/
docker load < logsheet-backend-1.0.3.tar.gz
docker images logsheet-backend          # confirm the tag arrived
cd /opt/logsheet/deploy/app
```

**The environment file:**

```bash
sudo cp app.env.example app.env
sudo chmod 600 app.env
openssl rand -base64 48                 # paste into APP_AUTH_JWT_SECRET
sudo nano app.env
```

The four that must be right before the first start:

| Variable | Value |
|---|---|
| `APP_AUTH_JWT_SECRET` | the 48 bytes you just generated — never the repository's |
| `APP_CORS_ALLOWED_ORIGINS` | the PWA's origin, or **empty** when nginx serves it same-origin. Empty and commented out are opposites here: commenting the line out means `*` |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://10.0.0.11:5432/offline_first_db` — the host's real address, never `host.docker.internal` |
| `TZ` | `Asia/Tehran`. Not optional: the attachment directory is sharded by `LocalDate.now()` |

**The address it publishes on:**

```bash
sudo cp .env.example .env
sudo nano .env                          # APP_VERSION, APP_BIND_IP; memory and CPU on a smaller host
```

**Start it:**

```bash
sudo docker compose up -d
sudo docker compose logs -f app
```

### 4. Confirm it is actually up

Four checks, and the order matters — each rules out a different layer:

```bash
# 1. Docker's own probe, which asks /actuator/health/readiness from INSIDE the container.
#    (healthy) therefore means the application answered AND the database was reachable.
sudo docker compose ps

# 2. The boot block. If this prints anything at all, app.env is not finished.
sudo docker compose logs app | grep -A6 "SHIPPED DEFAULTS"

# 3. Flyway. "Successfully applied" on a new database, "Successfully validated" after that.
sudo docker compose logs app | grep -i flyway

# 4. From the nginx host, not this one — proving the publish address and the firewall together.
curl -fsS http://10.0.0.12:8081/actuator/health/readiness
```

Expected from the last: `{"status":"UP","groups":["liveness","readiness"]}`.

> **`Schema "public" has a version (5) that is newer than the latest available migration (4)`**
> is a WARNING, and the application starts anyway. It means this jar is pointed at a database
> that some other build already migrated — a leftover development cluster, or the wrong host in
> `SPRING_DATASOURCE_URL`. `ddl-auto=validate` can still pass if the entities happen to match,
> so nothing else will tell you. Stop and find out which database you are on before any operator
> enters a reading into it.

### 5. Upgrades

Before deployment, verify a [pre-upgrade recovery set](../docs/backup.md), especially when the release carries a Flyway migration. Set `RELEASE_TAG` on each host to the version approved for that release. Use a new tag for each build.

```bash
# Build machine, repository root
: "${RELEASE_TAG:?set the approved release tag}"
mvn -o clean package
docker build -f deploy/Dockerfile -t "logsheet-backend:$RELEASE_TAG" --build-arg "APP_VERSION=$RELEASE_TAG" .
docker save -o "logsheet-backend-$RELEASE_TAG.tar" "logsheet-backend:$RELEASE_TAG"

# Plant application host, after transferring and checking the tar file
: "${RELEASE_TAG:?set the same release tag}"
docker load -i "logsheet-backend-$RELEASE_TAG.tar"
cd /opt/logsheet/deploy/app
sudoedit .env   # set APP_VERSION to that tag and preserve the bind address and port
sudo docker compose config --images
sudo docker compose up --pull never -d
sudo docker compose logs -f app
```

Keep the previous image locally. If the database remains compatible, select its tag in `.env` and recreate the application container. If the old release requires its earlier schema, use [paired recovery](../docs/backup.md#restore) before allowing writes.

**The database image** follows the same rule, on its own host. A minor version (18.7 → 18.8) is a
new tag and a new digest — replace the default in the compose file and `ARG PG_TAG` in
`deploy/postgres/image/Dockerfile` together — then `docker load` and `docker compose up -d`; the
volume is opened as it is. For the derived image, rebuild it with `--build-arg PG_TAG=18.8-trixie`
first. Read the release notes' migration section either way: a
minor release occasionally asks for one step after the upgrade, such as a `REINDEX`. A **major**
version is not a tag change — § "Major version upgrade".

### 6. Stopping, and the one command to be careful with

```bash
sudo docker compose stop         # take it down on purpose; restart: unless-stopped respects this
sudo docker compose start
sudo docker compose down         # removes the containers, KEEPS the volumes
sudo docker compose down -v      # ⚠ removes the volumes too — on the database host that is the
                                 #   plant's data, and on the application host it is every
                                 #   photograph an operator has ever taken
```

There is no confirmation prompt on `-v` and no undo. The [recovery set](../docs/backup.md) is what
stands between that keystroke and a very bad week.

## What was verified, and on what

Built and run on 2026-10-18 against a throwaway PostgreSQL 18.4 container, then torn down:

- the image builds from the committed jar, and the four extracted layers copy in order;
- the application container reaches `healthy` — Docker's own probe, so
  `/actuator/health/readiness` answered UP **from inside**, with the database attached;
- `id` reports `uid=10001(logsheet)`, and `touch /nope` is refused by the read-only root;
- Flyway applied **all four migrations to an empty schema** from scratch;
- the boot block printed its warnings, including the empty-CORS line;
- publishing on port 80 is accepted with the non-root container;
- the database stack comes up `healthy` with `data_checksums=on`, `timezone=Asia/Tehran`,
  `encoding=UTF8`, and the tuning flags applied as written;
- the split-role script creates both roles, transfers ownership of schema `public` to
  `offline_owner`, and **`offline_app` is refused when it tries to create a table** — which is
  the whole point of it.

Not verified here: nothing about nginx, TLS or the PWA. Those are the next step.

**Again on 2026-11-15**, for the images in their current form — `logsheet-backend:1.0.1` on
`eclipse-temurin:25.0.5_8-jre-resolute`, the PWA's `mfdcs-pwa:1.0.1` with nginx running as uid 101,
and both PostgreSQL images — with copies of the three compose files that differed only in project
name, container name and the database's host port:

- **From what production runs today:** the database on the official `postgres:18.4`, runbook
  shape 2; the backend applied **all 22 migrations** to an empty schema and reached `healthy`;
  `POST /api/auth/login` through nginx → backend → database answered **200**;
- **switched the database to the derived 18.7 on the same volume:** 54 tables, every row count and
  the complete data-only dump **identical** before and after; `pg_checksums` 4,309 blocks, 0 bad;
  the server and `docker compose exec` both uid 999; the backend reconnected and login answered
  200; the backup job's `pg_dump` and `pg_restore --list` worked;
- **rolled back to the official 18.7:** identical again; login 200;
- **the split-role setup initialised by the derived image as uid 999:** `10-app-role.sh` ran,
  `offline_app` (login) and `offline_owner` (nologin) exist, `data_checksums` on, and the compose
  flags applied (`shared_buffers` 4 GB, `effective_cache_size` 9 GB, `work_mem` 32 MB,
  `max_parallel_workers` 4, `Asia/Tehran`);
- **the derived image alone:** initialised as uid 999 and the image's own `HEALTHCHECK` reached
  healthy; PID 1 is `postgres` itself, so `docker stop` delivers SIGINT — a fast, clean shutdown,
  and the next start reports a cleanly shut down cluster with no recovery; 50,000 rows survived;
  a dump restored into the official image matched row for row; the major-version guard refused a
  `19/docker` start beside 18 data, and a pre-18 `.../data`, with exit 1 and nothing written;
- **every permission row** of § "Host permissions" reproduced, with the messages quoted there.

One start of the derived image, on a volume left behind by an interrupted test run, failed and
could not be reproduced afterwards: every operation that run had performed, replayed singly and
together, left a cluster that started with all its data. It is recorded here rather than
explained away.

**Again on 2026-11-16/17, for `logsheet-backend:1.0.2` and `mfdcs-pwa:1.0.2`** — the hardened
images of [issue.md](../docs/issue.md) § "Container images". The suite first: `mvn -o test`, 2,798 tests,
0 failures. Then each image built with `--no-cache` and run with every hardening flag of its
compose file (read-only root, `cap_drop: ALL`, `no-new-privileges`, its own uid), the backend
against two scratch databases on the development PostgreSQL — one empty, one a full copy of the
development data (10,900 assets, 240 rounds, a 204-item lookup list) — and nginx in front of it:

- **the image is what this file says:** 92 packages (126 before), no `curl`, `pebble`,
  `fontconfig`, `libexpat1`, GnuTLS, SASL, LDAP or Kerberos library; **0** setuid/setgid files
  (11 before); the only operating-system library the running JVM maps is `libc6`
  (`/proc/1/maps`), and the only process is `java`;
- **the empty database:** all **23 migrations** applied, `healthy` in ~30 s, the bootstrap admin
  created;
- **the health probe:** exit 0 while healthy; exit 1 with the wrong port; exit 1 while the
  container was disconnected from the database's network (readiness 503); back to 0 within two
  seconds of reconnecting — and Docker's own probe log showed the same 1 → 0;
- **the panel:** 28 pages and the 8 report pages rendered; actuator and the OpenAPI spec for an
  administrator;
- **Excel, every path:** the 8 import templates and all **13 exports** are valid workbooks (each
  opened and read back); on the copy, every export of 1.0.2 is **byte-identical to 1.0.1's** in
  every part but the creation timestamp — `asset-entries` at 10,001 rows (the export cap),
  `log-sheets` 240, `locations` 180; a direct import of Persian rows and a 40-row asynchronous
  batch import (stored under `/data/imports`, a volume on a read-only root) both came back intact
  in the next export; a lookup-list import with one edited and one added item previewed as exactly
  1 + 1, applied, and the list's export showed both. **No font is needed anywhere in that path**;
- **the mobile API:** login, bootstrap, inbox, an unknown NFC tag (404), an empty batch; a photo
  uploaded to a round, read back **byte for byte**, re-sent with the same id (idempotent), deleted,
  and gone from `/data/attachments` — directly and again through nginx;
- **logs** written to the `/logs` volume; a write to `/app` refused (read-only root).

The PWA image's own checks are in that repository's `docker/DEPLOY.md`. One pre-existing defect
surfaced and is **not** an image change — it reproduces identically on 1.0.1: issue.md **B-18**
(a minimal hand-written `.xlsx` fails the *batch* import while the same file passes the direct
one).

> **On a Windows workstation**, pass the environment with `--env-file` or compose rather than
> `-e APP_LOG_PATH=/logs`: Git Bash rewrites a leading-slash value into a Windows path
> (`C:/Program Files/Git/logs`) before Docker ever sees it, and the application then fails to
> open its log file. Irrelevant on the Ubuntu hosts this is for, and confusing for ten minutes
> on the machine the image is built on.
