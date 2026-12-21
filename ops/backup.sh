#!/usr/bin/env bash
# Резервная копия базы PostgreSQL (ТЗ 5.1). Запускать по расписанию, например раз в сутки:
#   0 2 * * *  DB_PASSWORD=... /opt/abfit/ops/backup.sh
# Хранятся последние KEEP_DAYS дней (по умолчанию 14).
set -euo pipefail
DB_HOST="${DB_HOST:-localhost}"; DB_PORT="${DB_PORT:-5432}"
DB_NAME="${DB_NAME:-abfit}";      DB_USER="${DB_USER:-postgres}"
BACKUP_DIR="${BACKUP_DIR:-./backups}"; KEEP_DAYS="${KEEP_DAYS:-14}"
mkdir -p "$BACKUP_DIR"
FILE="$BACKUP_DIR/abfit_$(date +%Y%m%d_%H%M%S).dump"
PGPASSWORD="${DB_PASSWORD:?задайте DB_PASSWORD}" pg_dump -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -Fc -f "$FILE" "$DB_NAME"
find "$BACKUP_DIR" -name 'abfit_*.dump' -mtime +"$KEEP_DAYS" -delete
echo "Готово: $FILE"
# Восстановление: pg_restore -h localhost -U postgres -d abfit --clean "$FILE"
