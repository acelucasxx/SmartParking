#!/usr/bin/env bash
# 在服务器上执行：数据库备份（INF-07）。由 systemd 定时器调用，见 install-timers.sh。
#   scripts/backup.sh full     全量备份（每天 03:00）：mysqldump 一致性快照，记下对应的 binlog 位置，随后归档 binlog 并清理过期备份
#   scripts/backup.sh binlog   归档 binlog（每小时）：切换到新的 binlog 文件，把已关闭的文件复制到 backup/binlog
# 全量备份保留 8 天，binlog 从最早一份全量备份对应的位置起保留，因此可恢复 7 天内任意时点，见 restore.sh。
# 备份与数据库在同一块磁盘上，另需云盘快照或异地复制，见 docs/ops/runbook.md。
# 环境变量 SOURCE_DB 可指定其他库（演练用），默认 smartparking。
set -euo pipefail
cd "$(dirname "$0")/.."

db="${SOURCE_DB:-smartparking}"
keep_days="${BACKUP_KEEP_DAYS:-8}"
full_dir=backup/full
binlog_dir=backup/binlog
mkdir -p "$full_dir" "$binlog_dir"
chmod 700 backup

exec 9>backup/.lock
flock -w 600 9 || { echo "另一个备份任务正在运行" >&2; exit 1; }

log() { echo "$(date '+%F %T') $*"; }

# 备份状态写给 node-exporter 的 textfile 采集（INF-08），超过 26 小时没有成功的全量备份即告警
textfile() {
  local dir=monitoring/textfile
  mkdir -p "$dir"
  printf '# HELP smartparking_backup_last_success_timestamp_seconds 最近一次成功的全量备份\n# TYPE smartparking_backup_last_success_timestamp_seconds gauge\nsmartparking_backup_last_success_timestamp_seconds %s\n' \
    "$(date +%s)" > "$dir/backup.prom.tmp"
  chmod 644 "$dir/backup.prom.tmp"
  mv "$dir/backup.prom.tmp" "$dir/backup.prom"
}
sql() { docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -B -e "$0"' "$1" </dev/null; }

archive_binlogs() {
  sql "FLUSH BINARY LOGS" >/dev/null
  mapfile -t files < <(sql "SHOW BINARY LOGS" | awk '{print $1}')
  # 最后一个是正在写入的文件，下次再归档
  local closed=("${files[@]:0:${#files[@]}-1}") copied=0
  # 比最早一份全量备份还旧的 binlog 恢复时用不上，不再归档（否则每次复制过来又被 prune 删掉）
  local keep_from
  keep_from="$(oldest_start)"
  for f in "${closed[@]}"; do
    [[ -f "$binlog_dir/$f" ]] && continue
    if [[ -n "$keep_from" && "$f" < "$keep_from" ]]; then continue; fi
    docker cp -q "sp-mysql:/var/lib/mysql/$f" "$binlog_dir/$f.tmp" </dev/null
    chmod 600 "$binlog_dir/$f.tmp"
    mv "$binlog_dir/$f.tmp" "$binlog_dir/$f"
    copied=$((copied + 1))
  done
  log "binlog 已归档 ${copied} 个文件，当前写入 ${files[-1]}"
}

# 只读文件头：head 读够就关闭管道，gunzip 收到 SIGPIPE 属于正常，不算失败
dump_header() { { gunzip -c "$1" 2>/dev/null || true; } | head -60; }

start_file_of() {
  dump_header "$1" | sed -nE "s/.*SOURCE_LOG_FILE='([^']+)'.*/\1/p" | head -1
}

# 最早一份业务库全量备份对应的 binlog 起点；还没有全量备份时为空
oldest_start() {
  local oldest
  oldest="$(ls -1 "$full_dir"/smartparking-*.sql.gz 2>/dev/null | head -1 || true)"
  [[ -n "$oldest" ]] && start_file_of "$oldest" || true
}

prune() {
  # 只按业务库的全量备份清理；演练库（SOURCE_DB）的备份不参与，以免误删业务库恢复需要的 binlog
  [[ "$db" == smartparking ]] || return 0
  # 按修改时间清理：文件名里的时间只用于排序
  find "$full_dir" -name 'smartparking-*.sql.gz' -mmin +$((keep_days * 24 * 60)) -print -delete | sed 's/^/删除过期全量备份 /'
  local keep_from
  keep_from="$(oldest_start)"
  [[ -n "$keep_from" ]] || return 0
  for f in "$binlog_dir"/binlog.[0-9]*; do
    [[ -e "$f" ]] || continue
    if [[ "$(basename "$f")" < "$keep_from" ]]; then
      rm -f "$f"
      log "删除过期 binlog $(basename "$f")"
    fi
  done
}

case "${1:-}" in
  full)
    out="$full_dir/${db}-$(date +%Y%m%d-%H%M%S).sql.gz"
    log "全量备份 ${db} → ${out}"
    # --single-transaction：InnoDB 一致性快照，不锁表；--source-data=2：在文件头以注释记下 binlog 位置，恢复时从这里回放
    docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot \
        --single-transaction --source-data=2 --flush-logs --routines --triggers --events \
        --set-gtid-purged=OFF --hex-blob --default-character-set=utf8mb4 "$0"' "$db" </dev/null \
      | gzip -6 > "$out.tmp"
    gunzip -c "$out.tmp" | tail -1 | grep -q "Dump completed" || { rm -f "$out.tmp"; echo "备份不完整" >&2; exit 1; }
    chmod 600 "$out.tmp"
    mv "$out.tmp" "$out"
    log "完成 $(du -h "$out" | cut -f1)，binlog 起点 $(start_file_of "$out")"
    archive_binlogs
    prune
    if [[ "$db" == smartparking ]]; then textfile; fi
    ;;
  binlog)
    archive_binlogs
    ;;
  *)
    echo "用法：backup.sh full|binlog" >&2
    exit 1
    ;;
esac
