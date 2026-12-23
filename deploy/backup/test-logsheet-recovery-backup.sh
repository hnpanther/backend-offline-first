#!/usr/bin/env bash
# Run with Bash and GNU tar/coreutils. All service, database and network calls stay in the fixture.
set -euo pipefail
job="$(cd "$(dirname "$0")" && pwd)/logsheet-recovery-backup.sh"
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
echo "service $1" >> "$fixture/order"
STUB
cat > "$fixture/bin/pg_dump" <<'STUB'
#!/usr/bin/env bash
[[ " $* " == *" --exclude-schema=report "* ]] || { echo "the rebuilt report views must stay out of the dump" >&2; exit 1; }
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
echo "$*" >> "$fixture/aws-calls"
while [[ $1 == --* ]]; do shift 2; done
case "$2" in
  cp)
    [[ ! -f $fixture/fail-upload ]] || exit 1
    # The set and its checksum land beside each other, as the two objects of one key.
    if [[ $4 == *.tar.sha256 ]]; then cp "$3" "$fixture/remote.tar.sha256"; echo "${4#s3://}" > "$fixture/sidecar-key"
    else cp "$3" "$fixture/remote.tar"; echo "${4#s3://}" > "$fixture/set-key"; rm -f "$fixture/remote.tar.sha256"; fi;;
  head-object)
    # A store that kept fewer bytes than were sent.
    if [[ -f $fixture/short-upload ]]; then echo 1; else stat -c %s "$fixture/remote.tar"; fi;;
  list-objects-v2) printf '%s\t%s\t%s\t%s\n' 'plant%2Fsite%2F20000101T000000Z-abc123.tar' 'plant/site/20000101T000000Z-abc123.tar.sha256' 'plant/site/keep.tar' 'plant/site/20990101T000000Z-abc123.tar';;
  delete-object) echo "${!#}" >> "$fixture/deleted";;
  sync)
    # The application's bucket is a directory per bucket under $fixture/buckets.
    [[ ! -f $fixture/fail-sync ]] || exit 1
    echo "sync $3" >> "$fixture/order"
    mkdir -p "$4"; cp -R "$fixture/buckets/${3#s3://}." "$4/";;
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
# An expired set and its checksum go together; an unrelated key and a recent set stay.
[[ $(cat "$fixture/deleted") == "$S3_PREFIX/$old.tar"$'\n'"$S3_PREFIX/$old.tar.sha256" ]]
# One object holds the whole set, exactly its files, and the checksum object names and matches it.
set_id=$(basename "$(cat "$fixture/set-key")" .tar)
[[ $(cat "$fixture/set-key") == "test-bucket/plant/site/$set_id.tar" ]]
[[ $(cat "$fixture/sidecar-key") == "test-bucket/plant/site/$set_id.tar.sha256" ]]
[[ $(tar -tf "$fixture/remote.tar" | grep -vx './' | sort | tr '\n' ' ') == \
   './SHA256SUMS ./application.env ./attachments.tar ./compose.yaml ./db.dump ./imports.tar ./logs.tar ./source.txt ./template-guides.tar ' ]]
[[ $(cut -d' ' -f3 "$fixture/remote.tar.sha256") == "$set_id.tar" ]]
(cd "$fixture" && printf '%s  remote.tar\n' "$(cut -d' ' -f1 remote.tar.sha256)" | sha256sum --check --status)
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
rm "$fixture/fail-upload"
# A store that keeps fewer bytes than were sent fails the job: no checksum object, no expiry,
# and the local set stays complete for a retry.
rm -f "$fixture/deleted" "$fixture/remote.tar.sha256"; touch "$fixture/short-upload"
if bash "$job" 2> "$fixture/err"; then exit 1; fi
grep -q 'Uploaded set is 1 bytes' "$fixture/err"
[[ ! -e $fixture/remote.tar.sha256 && ! -e $fixture/deleted && -d $DEST/$old ]]
[[ -z $(find "$DEST" -maxdepth 1 -name '.upload-*') ]]
rm "$fixture/short-upload"
unset APP_UNIT
export APP_CONTAINER=fixture INCLUDE_COMPOSE=0 INCLUDE_ENV=0 S3_ENABLED=0 RETENTION_DAYS=0
bash "$job"
[[ -d $DEST/$old ]]
recent=$(find "$DEST" -name logs.tar -exec dirname {} \; | while read -r path; do if [[ ! -e $path/compose.yaml ]]; then echo "$path"; fi; done)
[[ -f $recent/logs.tar && ! -e $recent/application.env ]]
tar -xOf "$recent/attachments.tar" ./photo | cmp - "$ATTACH_DIR/photo"
export INCLUDE_ENV=1 APP_ENV_FILE="$fixture/missing.env"
if bash "$job"; then exit 1; fi

# Attachments in an S3 bucket: attachments.tar is made from the application's prefix while the
# service is stopped; ATTACH_DIR is not needed then.
unset APP_CONTAINER ATTACH_DIR S3_PRUNE
export APP_UNIT=fixture.service INCLUDE_ENV=0 S3_ENABLED=1 RETENTION_DAYS=7
export ATTACH_S3_URI=s3://app-files/logsheet/attachments/ ATTACH_S3_ENDPOINT_URL=https://store.invalid
export ATTACH_S3_PROFILE=fixture-reader
app="$fixture/buckets/app-files/logsheet/attachments"
mkdir -p "$app/2026/12/08"
printf 'photo\0bytes' > "$app/2026/12/08/kept.webp"
mkdir -p "$DEST/$old"; touch "$DEST/$old/SHA256SUMS"
rm -f "$fixture/order" "$fixture/aws-calls" "$fixture/remote.tar" "$fixture/fail-upload" "$fixture/deleted"
bash "$job"
set_dir=$(find "$DEST" -maxdepth 1 -name '*Z-*' ! -name '*.partial' -newer "$app/2026/12/08/kept.webp" | head -1)
tar -xOf "$set_dir/attachments.tar" ./2026/12/08/kept.webp | cmp - "$app/2026/12/08/kept.webp"
[[ $(tar -tf "$set_dir/attachments.tar" | grep -c 'webp$') == 1 && ! -e $set_dir/.attachments ]]
# The bucket is read after the dump and before the service starts again.
[[ $(cat "$fixture/order") == $'service is-active\nservice stop\nsync s3://app-files/logsheet/attachments/\nservice start' ]]
grep -qx -- "--region us-east-1 --endpoint-url https://store.invalid --profile fixture-reader s3 sync s3://app-files/logsheet/attachments/ $set_dir.partial/.attachments --only-show-errors --no-progress" "$fixture/aws-calls"
if grep -q -- '--delete' "$fixture/aws-calls"; then exit 1; fi
# The uploaded set carries the same archive, and expiry follows S3_ENABLED when S3_PRUNE is unset.
mkdir "$fixture/s3-set"
tar -xf "$fixture/remote.tar" -C "$fixture/s3-set"
(cd "$fixture/s3-set" && sha256sum --check --status SHA256SUMS)
cmp "$fixture/s3-set/attachments.tar" "$set_dir/attachments.tar"
[[ $(head -1 "$fixture/deleted") == "$S3_PREFIX/$old.tar" && ! -d $DEST/$old ]]

# S3_PRUNE=0 keeps every remote set.
rm -f "$fixture/deleted"
S3_PRUNE=0 bash "$job"
[[ ! -e $fixture/deleted ]]

# A bucket that cannot be read fails the job, restarts the service and leaves no complete set.
before=$(find "$DEST" -maxdepth 1 -name '*Z-*' ! -name '*.partial' | wc -l)
rm -f "$fixture/service-calls"; touch "$fixture/fail-sync"
if bash "$job"; then exit 1; fi
rm "$fixture/fail-sync"
grep -qx start "$fixture/service-calls"
[[ $(find "$DEST" -maxdepth 1 -name '*Z-*' ! -name '*.partial' | wc -l) == "$before" ]]

# The recovery upload must never land inside the prefix the application sweeps, nor the reverse.
for clash in 'app-files logsheet' 'app-files logsheet/attachments/sets'; do
  read -r bucket prefix <<< "$clash"
  rm -f "$fixture/service-calls"
  if S3_BUCKET=$bucket S3_PREFIX=$prefix S3_ENDPOINT_URL=https://store.invalid bash "$job" 2> "$fixture/err"; then exit 1; fi
  grep -q 'overlap' "$fixture/err"
  [[ ! -e $fixture/service-calls ]]
done
ATTACH_S3_URI=s3://app-files/no-trailing-slash bash "$job" 2> "$fixture/err" && exit 1
grep -q 'ATTACH_S3_URI must look like' "$fixture/err"
# Without ATTACH_S3_URI, ATTACH_DIR is required again.
ATTACH_S3_URI= bash "$job" 2> "$fixture/err" && exit 1
grep -q 'ATTACH_DIR' "$fixture/err"

# Reference documents in the same bucket (roadmap §63): template-guides.tar is made from
# <prefix>reference-documents/ and GUIDE_DIR is not needed; each namespace is synced on its own.
unset GUIDE_DIR
export GUIDE_S3_URI=s3://app-files/logsheet/reference-documents/
docs="$fixture/buckets/app-files/logsheet/reference-documents"
mkdir -p "$docs/2026/12/12"
printf '%%PDF-1.7 manual' > "$docs/2026/12/12/manual.pdf"
rm -f "$fixture/order" "$fixture/aws-calls"
S3_PRUNE=0 bash "$job"
set_dir=$(find "$DEST" -maxdepth 1 -name '*Z-*' ! -name '*.partial' -newer "$docs/2026/12/12/manual.pdf" | head -1)
tar -xOf "$set_dir/template-guides.tar" ./2026/12/12/manual.pdf | cmp - "$docs/2026/12/12/manual.pdf"
if tar -tf "$set_dir/template-guides.tar" | grep -q 'webp$'; then exit 1; fi
[[ ! -e $set_dir/.template-guides ]]
grep -q -- "s3 sync s3://app-files/logsheet/reference-documents/ $set_dir.partial/.template-guides" "$fixture/aws-calls"
GUIDE_S3_URI=s3://app-files/no-slash bash "$job" 2> "$fixture/err" && exit 1
grep -q 'GUIDE_S3_URI must look like' "$fixture/err"
GUIDE_S3_URI= bash "$job" 2> "$fixture/err" && exit 1
grep -q 'GUIDE_DIR' "$fixture/err"
echo 'Native and Docker tar, optional config, upload failure, retention, attachments and reference documents from S3 passed.'
