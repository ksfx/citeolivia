#!/usr/bin/env bash
# Backs up the shared CiteOlivia database (users, projects, references, PDFs, sessions) with pg_dump.
#
#   scripts/backup-db.sh           create a backup, then apply the retention rule
#   scripts/backup-db.sh --list    list existing backups
#   scripts/backup-db.sh --prune   only apply the retention rule
#
# Backups: $BACKUP_DIR (default ~/.local/state/cite-olivia/backups), custom format (*.dump).
# Retention (P4, privacy policy): backups older than $KEEP_DAYS days (default 30) are deleted,
# but the newest $KEEP_MIN (default 3) always stay. Runs daily via cron (see setup-env.sh) and
# before every deployment (run.sh). Restore: scripts/restore-db.sh.
set -euo pipefail
DB_NAME="${DB_NAME:-citeolivia}"
DB_USER="${DB_USER:-citeolivia}"
DB_PASSWORD="${DB_PASSWORD:-citeolivia}"
STATE_DIR="${STATE_DIR:-${XDG_STATE_HOME:-$HOME/.local/state}/cite-olivia}"
BACKUP_DIR="${BACKUP_DIR:-$STATE_DIR/backups}"
KEEP_DAYS="${KEEP_DAYS:-30}"
KEEP_MIN="${KEEP_MIN:-3}"

mkdir -p "$BACKUP_DIR"

prune() {
  local now file age kept=0 deleted=0
  now=$(date +%s)
  # newest first; the first $KEEP_MIN are always kept
  while IFS= read -r file; do
    kept=$((kept + 1))
    if (( kept <= KEEP_MIN )); then
      continue
    fi
    age=$(( (now - $(stat -c %Y "$file")) / 86400 ))
    if (( age > KEEP_DAYS )); then
      rm -f -- "$file"
      deleted=$((deleted + 1))
    fi
  done < <(ls -1t -- "$BACKUP_DIR"/"$DB_NAME"-*.dump 2>/dev/null || true)
  if (( deleted > 0 )); then
    echo "Retention: $deleted backup(s) older than $KEEP_DAYS days deleted (newest $KEEP_MIN always kept)"
  fi
}

case "${1:-}" in
  --list)
    ls -lh "$BACKUP_DIR"/*.dump 2>/dev/null || echo "No backups in $BACKUP_DIR"
    exit 0
    ;;
  --prune)
    prune
    exit 0
    ;;
esac

FILE="$BACKUP_DIR/${DB_NAME}-$(date +%Y%m%d-%H%M%S).dump"
PGPASSWORD="$DB_PASSWORD" pg_dump -h localhost -U "$DB_USER" -d "$DB_NAME" --format=custom --file="$FILE.tmp"
mv "$FILE.tmp" "$FILE"
echo "Backup: $FILE ($(du -h "$FILE" | cut -f1))"
prune
