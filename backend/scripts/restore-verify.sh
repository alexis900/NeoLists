#!/usr/bin/env bash
# Restores a NeoList dump into a scratch database and checks basic counts.
# It never touches the live database.
#
#   NEOLIST_RESTORE_ALLOW=1 ./scripts/restore-verify.sh /path/neolist-....dump
set -euo pipefail

if [[ "${NEOLIST_RESTORE_ALLOW:-0}" != "1" ]]; then
    echo "set NEOLIST_RESTORE_ALLOW=1 to run a restore drill" >&2
    exit 2
fi

dump="${1:-}"
if [[ -z "$dump" || ! -s "$dump" ]]; then
    echo "usage: NEOLIST_RESTORE_ALLOW=1 $0 <dump>" >&2
    exit 2
fi
if [[ ! -s "$dump.sha256" ]]; then
    echo "missing checksum: $dump.sha256" >&2
    exit 2
fi

expected="$(awk '{print $1}' "$dump.sha256")"
actual="$(sha256sum "$dump" | awk '{print $1}')"
if [[ "$expected" != "$actual" ]]; then
    echo "checksum mismatch for $dump" >&2
    exit 2
fi

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
scratch="neolist_restore_check"
compose=(docker compose -f "$root/compose.yaml")

cleanup() {
    "${compose[@]}" exec -T postgres \
        psql -U neolist -d postgres -c "DROP DATABASE IF EXISTS $scratch" \
        >/dev/null 2>&1 || true
}
trap cleanup EXIT

cleanup
"${compose[@]}" exec -T postgres \
    createdb -U neolist "$scratch"
"${compose[@]}" exec -T postgres \
    pg_restore -U neolist -d "$scratch" --no-owner --no-privileges <"$dump"

counts="$("${compose[@]}" exec -T postgres \
    psql -U neolist -d "$scratch" -tAc \
    "SELECT 'users=' || count(*) FROM users
     UNION ALL SELECT 'workspaces=' || count(*) FROM workspaces
     UNION ALL SELECT 'tasks=' || count(*) FROM tasks
     UNION ALL SELECT 'lists=' || count(*) FROM lists")"

users="$(awk -F= '/^users=/{print $2}' <<<"$counts")"
if [[ -z "$users" || "$users" == "0" ]]; then
    echo "restore drill failed: no users in $dump" >&2
    exit 1
fi

echo "restore drill ok:"
echo "$counts"
