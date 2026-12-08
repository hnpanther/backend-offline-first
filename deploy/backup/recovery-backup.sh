#!/usr/bin/env bash
set -euo pipefail
umask 077
if (( $# )); then
  [[ $# == 2 && $1 == --config && -f $2 ]] || { echo 'Usage: recovery-backup.sh [--config FILE]' >&2; exit 2; }
  while IFS= read -r line || [[ -n $line ]]; do
    line=${line%$'\r'}
    [[ $line =~ ^[[:space:]]*(#|$) ]] && continue
    [[ $line =~ ^([A-Z][A-Z0-9_]*)=(.*)$ ]] || { echo 'Invalid backup configuration line' >&2; exit 2; }
    key=${BASH_REMATCH[1]} value=${BASH_REMATCH[2]}
    case $key in
      APP_CONTAINER|APP_UNIT|ATTACH_DIR|IMPORT_DIR|GUIDE_DIR|LOG_DIR|DEST|PGHOST|PGPORT|PGDATABASE|PGUSER|PGPASSFILE|PG_BIN|PGSSLMODE|PGSSLROOTCERT|INCLUDE_COMPOSE|COMPOSE_FILE|INCLUDE_ENV|APP_ENV_FILE|RETENTION_DAYS|S3_ENABLED|S3_PRUNE|S3_BUCKET|S3_PREFIX|S3_ENDPOINT_URL|AWS_DEFAULT_REGION|AWS_PROFILE|AWS_ACCESS_KEY_ID|AWS_SECRET_ACCESS_KEY|AWS_SESSION_TOKEN|AWS_CA_BUNDLE|ATTACH_S3_URI|ATTACH_S3_ENDPOINT_URL|ATTACH_S3_REGION|ATTACH_S3_PROFILE) ;;
      *) echo "Unknown backup setting: $key" >&2; exit 2;;
    esac
    case $value in \'*\'|\"*\") value=${value:1:${#value}-2};; esac
    export "$key=$value"
  done < "$2"
fi
if [[ -n ${PG_BIN:-} ]]; then export PATH="$PG_BIN:$PATH"; fi
export LC_ALL=C AWS_PAGER=""
: "${DEST:?}" "${PGDATABASE:?}" "${PGHOST:?}" "${PGUSER:?}" "${PGPASSFILE:?}"
: "${IMPORT_DIR:?}" "${GUIDE_DIR:?}" "${LOG_DIR:?}"
[[ -n ${ATTACH_S3_URI:-} ]] || : "${ATTACH_DIR:?}"
days=${RETENTION_DAYS:-7}
[[ $days =~ ^(0|[1-9][0-9]{0,3})$ ]] || { echo "Invalid RETENTION_DAYS" >&2; exit 1; }
# Remote expiry follows the upload unless S3_PRUNE=0 says otherwise (Object Lock, a lifecycle rule).
prune=${S3_PRUNE:-${S3_ENABLED:-0}}
for flag in "${INCLUDE_COMPOSE:-0}" "${INCLUDE_ENV:-0}" "${S3_ENABLED:-0}" "$prune"; do
  [[ $flag == 0 || $flag == 1 ]] || { echo "Flags must be 0 or 1" >&2; exit 1; }
done
if [[ ${S3_ENABLED:-0} == 1 ]]; then
  : "${S3_BUCKET:?}" "${S3_PREFIX:?}" "${AWS_DEFAULT_REGION:?}"
  [[ $S3_BUCKET =~ ^[a-z0-9][a-z0-9.-]+$ && $S3_PREFIX =~ ^[a-zA-Z0-9_-]+(/[a-zA-Z0-9_-]+)*$ ]] || exit 1
  awscli=(aws)
  if [[ -n ${S3_ENDPOINT_URL:-} ]]; then awscli+=(--endpoint-url "$S3_ENDPOINT_URL"); fi
fi
# Attachments kept in an S3 bucket (APP_STORAGE_TYPE=s3): attachments.tar is made from that prefix.
if [[ -n ${ATTACH_S3_URI:-} ]]; then
  [[ $ATTACH_S3_URI =~ ^s3://[a-z0-9][a-z0-9.-]+/([A-Za-z0-9_.-]+/)*$ ]] ||
    { echo "ATTACH_S3_URI must look like s3://bucket/prefix/attachments/" >&2; exit 1; }
  attachcli=(aws --region "${ATTACH_S3_REGION:-us-east-1}")
  if [[ -n ${ATTACH_S3_ENDPOINT_URL:-} ]]; then attachcli+=(--endpoint-url "$ATTACH_S3_ENDPOINT_URL"); fi
  if [[ -n ${ATTACH_S3_PROFILE:-} ]]; then attachcli+=(--profile "$ATTACH_S3_PROFILE"); fi
  remote="s3://${S3_BUCKET:-}/${S3_PREFIX:-}/"
  # The application's sweep deletes what no row names; the job's prune deletes old sets. Keep them apart.
  if [[ ${S3_ENABLED:-0} == 1 && ${ATTACH_S3_ENDPOINT_URL:-} == "${S3_ENDPOINT_URL:-}" ]] &&
     [[ $remote == "$ATTACH_S3_URI"* || $ATTACH_S3_URI == "$remote"* ]]; then
    echo "S3_BUCKET/S3_PREFIX and ATTACH_S3_URI overlap" >&2; exit 1
  fi
fi

install -d -m 0700 "$DEST"
DEST=$(realpath "$DEST")
exec 9>"$DEST/.backup.lock"
flock -n 9 || { echo "Another backup is running" >&2; exit 1; }
run=$(mktemp -d --suffix=.partial "$DEST/$(date -u +%Y%m%dT%H%M%SZ)-XXXXXX")
complete=${run%.partial}
id=${complete##*/}
files=(db.dump attachments.tar imports.tar template-guides.tar logs.tar source.txt)
dirs=("$IMPORT_DIR" "$GUIDE_DIR" "$LOG_DIR")
names=(imports template-guides logs)
if [[ -z ${ATTACH_S3_URI:-} ]]; then dirs=("$ATTACH_DIR" "${dirs[@]}"); names=(attachments "${names[@]}"); fi
if [[ ${INCLUDE_COMPOSE:-0} == 1 ]]; then
  cp -- "${COMPOSE_FILE:?}" "$run/compose.yaml"
  files+=(compose.yaml)
fi
if [[ ${INCLUDE_ENV:-0} == 1 ]]; then
  cp -- "${APP_ENV_FILE:?}" "$run/application.env"
  files+=(application.env)
fi
psql -X -w -At -v ON_ERROR_STOP=1 -c 'SELECT current_database(), current_user, version()' > "$run/source.txt"
if [[ -n ${APP_CONTAINER:-} ]]; then
  [[ -z ${APP_UNIT:-} ]] || { echo "Select one application topology" >&2; exit 1; }
  [[ $(docker inspect -f '{{.State.Status}}' "$APP_CONTAINER") == running ]]
  mounts=$(docker inspect -f '{{range .Mounts}}{{println .Destination}}{{end}}' "$APP_CONTAINER")
  for dir in "${dirs[@]}"; do grep -Fxq -- "$dir" <<< "$mounts"; done
else
  : "${APP_UNIT:?}"
  systemctl is-active --quiet "$APP_UNIT"
  for dir in "${dirs[@]}"; do
    test -d "$dir"
    case "$DEST/" in "$(realpath "$dir")/"*) echo "Destination inside source" >&2; exit 1;; esac
  done
  trap 'systemctl start "$APP_UNIT" || exit 1' EXIT
  systemctl stop "$APP_UNIT"
fi
pg_dump -w -Fc --file="$run/db.dump" --dbname="$PGDATABASE"
if [[ -n ${ATTACH_S3_URI:-} ]]; then
  # Copy the bucket's prefix into the run, archive it like a directory, and drop the copy.
  stage="$run/.attachments"
  mkdir -- "$stage"
  "${attachcli[@]}" s3 sync "$ATTACH_S3_URI" "$stage" --only-show-errors --no-progress
  tar -cf "$run/attachments.tar" -C "$stage" .
  rm -rf -- "$stage"
fi
for i in "${!dirs[@]}"; do
  if [[ -n ${APP_CONTAINER:-} ]]; then
    docker exec "$APP_CONTAINER" tar -cf - -C "${dirs[i]}" . > "$run/${names[i]}.tar"
  else
    tar -cf "$run/${names[i]}.tar" -C "${dirs[i]}" .
  fi
done
if [[ -z ${APP_CONTAINER:-} ]]; then systemctl start "$APP_UNIT"; trap - EXIT; fi
(
  cd "$run"
  pg_restore --list db.dump >/dev/null
  for name in attachments imports template-guides logs; do tar -tf "$name.tar" >/dev/null; done
  sha256sum -- "${files[@]}" > SHA256SUMS
  sha256sum --check --status SHA256SUMS
)
mv -T -- "$run" "$complete"
echo "Local set: $complete"

pattern='^[0-9]{8}T[0-9]{6}Z-([A-Za-z0-9]{6}|[0-9a-f]{32})$'
cutoff=$(date -u -d "$days days ago" +%Y%m%dT%H%M%SZ)
expired() { [[ $1 =~ $pattern && ${1:0:16} < $cutoff && $1 != "$id" ]]; }
if [[ ${S3_ENABLED:-0} == 1 ]]; then
  archive=$(mktemp "$DEST/.upload-XXXXXXXX")
  trap 'rm -f -- "$archive"' EXIT
  tar -cf "$archive" -C "$complete" .
  "${awscli[@]}" s3 cp "$archive" "s3://$S3_BUCKET/$S3_PREFIX/$id.tar" --only-show-errors
  rm -- "$archive"
  trap - EXIT
  if [[ $prune == 1 && $days != 0 ]]; then
    # Paginate with the CLI. Only direct children with a generated name reach deletion.
    "${awscli[@]}" s3api list-objects-v2 --bucket "$S3_BUCKET" --prefix "$S3_PREFIX/" --delimiter / \
      --encoding-type url --query 'Contents[].Key' --output text |
      tr '\t' '\n' |
      while IFS= read -r key; do
        # URL encoding keeps tabs/newlines inside unrelated keys out of the record stream.
        key=${key//%2F//}
        [[ $key == "$S3_PREFIX/"*.tar ]] || continue
        name=${key#"$S3_PREFIX/"}
        if expired "${name%.tar}"; then "${awscli[@]}" s3api delete-object --bucket "$S3_BUCKET" --key "$key" >/dev/null; fi
      done
  fi
fi
if [[ $days != 0 ]]; then
  for old in "$DEST"/*; do
    [[ -d $old && ! -L $old && -f $old/SHA256SUMS ]] || continue
    expired "${old##*/}" || continue
    # Only remove known flat payloads. Preserve directories containing unexpected files.
    shopt -s nullglob dotglob
    entries=("$old"/*)
    safe=1
    for item in "${entries[@]}"; do
      [[ -f $item && ! -L $item ]] || safe=0
      case "${item##*/}" in db.dump|attachments.tar|imports.tar|template-guides.tar|logs.tar|source.txt|compose.yaml|application.env|SHA256SUMS) ;; *) safe=0;; esac
    done
    if [[ $safe == 1 ]]; then rm -- "${entries[@]}"; rmdir -- "$old"; fi
  done
fi
