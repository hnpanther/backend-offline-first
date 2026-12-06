#!/usr/bin/env bash
# Run with Bash and GNU tar/coreutils. All service, database and network calls stay in the fixture.
set -euo pipefail
job="$(cd "$(dirname "$0")" && pwd)/recovery-backup.sh"
fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
export DEST="$fixture/sets" ATTACH_DIR="$fixture/attachments" IMPORT_DIR="$fixture/imports"
export GUIDE_DIR="$fixture/guides" LOG_DIR="$fixture/logs" PGDATABASE=test PGHOST=localhost PGUSER=test PGPASSFILE="$fixture/pgpass"
export APP_UNIT=fixture.service S3_ENABLED=1 S3_PRUNE=1 S3_BUCKET=test-bucket S3_PREFIX=plant/site
export AWS_DEFAULT_REGION=test-region INCLUDE_COMPOSE=1 INCLUDE_ENV=1
export COMPOSE_FILE="$fixture/my compose.yml" APP_ENV_FILE="$fixture/site.env" fixture
mkdir -p "$fixture/bin" "$DEST" "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR" "$LOG_DIR"
printf 'payload\0bytes' > "$ATTACH_DIR/photo"
echo log > "$LOG_DIR/app.log"
echo compose > "$COMPOSE_FILE"
echo env > "$APP_ENV_FILE"
cat > "$fixture/bin/systemctl" <<'STUB'
#!/usr/bin/env bash
echo "$1" >> "$fixture/service-calls"
STUB
cat > "$fixture/bin/pg_dump" <<'STUB'
#!/usr/bin/env bash
for arg do case $arg in --file=*) echo sample > "${arg#--file=}";; esac; done
STUB
cat > "$fixture/bin/docker" <<'STUB'
#!/usr/bin/env bash
case "$1" in
  exec) shift 2; exec "$@";;
  inspect) if [[ $3 == *Status* ]]; then echo running; else printf '%s\n' "$ATTACH_DIR" "$IMPORT_DIR" "$GUIDE_DIR" "$LOG_DIR"; fi;;
  *) exit 1;;
esac
STUB
cat > "$fixture/bin/aws" <<'STUB'
#!/usr/bin/env bash
case "$2" in
  cp) [[ ! -f $fixture/fail-upload ]] || exit 1; cp "$3" "$fixture/remote.tar";;
  list-objects-v2) printf '%s\t%s\t%s\n' 'plant%2Fsite%2F20000101T000000Z-abc123.tar' 'plant/site/keep.tar' 'plant/site/20990101T000000Z-abc123.tar';;
  delete-object) echo "${!#}" >> "$fixture/deleted";;
  *) exit 1;;
esac
STUB
for tool in psql pg_restore; do printf '#!/usr/bin/env bash\necho fixture\n' > "$fixture/bin/$tool"; done
if ! command -v flock >/dev/null; then printf '#!/usr/bin/env bash\nexit 0\n' > "$fixture/bin/flock"; fi
case "$(uname -s)" in MINGW*|MSYS*)
  # Git Bash on NTFS cannot set Linux owner modes. Exercise archive behavior here.
  printf '#!/usr/bin/env bash\nmkdir -p -- "${!#}"\n' > "$fixture/bin/install";;
esac
chmod +x "$fixture/bin/"*
export PATH="$fixture/bin:$PATH"
old=20000101T000000Z-abc123
mkdir "$DEST/$old" "$DEST/$old.partial"
touch "$DEST/$old/SHA256SUMS"
printf "INCLUDE_ENV=1\nCOMPOSE_FILE='%s'\nS3_PREFIX=plant/site\n" "$COMPOSE_FILE" > "$fixture/recovery.env"
COMPOSE_FILE="$fixture/missing" INCLUDE_ENV=0 S3_PREFIX=wrong bash "$job" --config "$fixture/recovery.env"
[[ ! -d $DEST/$old && -d $DEST/$old.partial ]]
[[ $(cat "$fixture/deleted") == "$S3_PREFIX/$old.tar" ]]
grep -qx start "$fixture/service-calls"
mkdir "$fixture/recovered"
tar -xf "$fixture/remote.tar" -C "$fixture/recovered"
(cd "$fixture/recovered" && sha256sum --check SHA256SUMS && tar -xOf logs.tar ./app.log | grep -qx log)
cmp "$fixture/recovered/application.env" "$APP_ENV_FILE"
cmp "$fixture/recovered/compose.yaml" "$COMPOSE_FILE"
tar -xOf "$fixture/recovered/attachments.tar" ./photo | cmp - "$ATTACH_DIR/photo"

mkdir "$DEST/$old"; touch "$DEST/$old/SHA256SUMS" "$fixture/fail-upload"
if bash "$job"; then exit 1; fi
[[ -d $DEST/$old ]]
unset APP_UNIT
export APP_CONTAINER=fixture INCLUDE_COMPOSE=0 INCLUDE_ENV=0 S3_ENABLED=0 RETENTION_DAYS=0
bash "$job"
[[ -d $DEST/$old ]]
recent=$(find "$DEST" -name logs.tar -exec dirname {} \; | while read -r path; do if [[ ! -e $path/compose.yaml ]]; then echo "$path"; fi; done)
[[ -f $recent/logs.tar && ! -e $recent/application.env ]]
tar -xOf "$recent/attachments.tar" ./photo | cmp - "$ATTACH_DIR/photo"
export INCLUDE_ENV=1 APP_ENV_FILE="$fixture/missing.env"
if bash "$job"; then exit 1; fi
echo 'Native and Docker tar, optional config, upload failure and scoped retention passed.'
