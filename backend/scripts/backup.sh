#!/usr/bin/env bash
# Creates a compressed NeoList backup plus a checksum and prunes old dumps.
#
#   BACKUP_DIR=/home/amartinper/backups/neolist ./scripts/backup.sh
#   BACKUP_KEEP_DAYS=14 BACKUP_DIR=... ./scripts/backup.sh
#
# The dump is written by the postgres container; the directory is only
# readable by the current user.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
directory="${BACKUP_DIR:-$root/backups}"
keep_days="${BACKUP_KEEP_DAYS:-14}"
mkdir -p "$directory"
chmod 700 "$directory"
umask 077

timestamp="$(date -u +%Y%m%dT%H%M%SZ)"
dump="$directory/neolist-$timestamp.dump"

docker compose -f "$root/compose.yaml" exec -T postgres \
    pg_dump -U neolist -Fc neolist >"$dump.tmp"
mv "$dump.tmp" "$dump"
sha256sum "$dump" >"$dump.sha256"

if ! docker compose -f "$root/compose.yaml" exec -T postgres \
    pg_restore -l <"$dump" >/dev/null; then
    echo "backup is not a readable pg_dump archive: $dump" >&2
    exit 2
fi

find "$directory" -maxdepth 1 -type f \
    \( -name 'neolist-*.dump' -o -name 'neolist-*.dump.sha256' \) \
    -mtime "+$keep_days" -delete

echo "backup ready: $dump"
echo "verify it with: BACKUP_DIR=$directory ./scripts/restore-verify.sh \"$dump\""
