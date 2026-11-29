#!/usr/bin/env bash
# 在服务器上执行：按时间点恢复数据库（INF-07）。默认恢复到新库，不动业务库，核对无误后再决定如何使用，步骤见 docs/ops/runbook.md。
#
#   scripts/restore.sh --until '2026-12-01 14:30:00'                恢复到新库 smartparking_restore
#   scripts/restore.sh --until '...' --target smartparking_0601     指定新库名
#   scripts/restore.sh --until '...' --replace-live                 覆盖业务库（必须先停 server：docker compose stop server）
#
# 过程：先归档最新的 binlog，选取不晚于目标时间的最近一份全量备份导入，再从该备份记录的 binlog 位置回放到目标时间（不含该时刻）。
# 时间按北京时间。环境变量 SOURCE_DB 可指定其他源库（演练用），默认 smartparking。
set -euo pipefail
cd "$(dirname "$0")/.."

src="${SOURCE_DB:-smartparking}"
until_ts=""
target=""
replace_live=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --until) until_ts="$2"; shift 2 ;;
    --target) target="$2"; shift 2 ;;
    --replace-live) replace_live=true; shift ;;
    *) echo "未知参数 $1" >&2; exit 1 ;;
  esac
done
[[ "$until_ts" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}\ [0-9]{2}:[0-9]{2}:[0-9]{2}$ ]] || { echo "--until 格式为 'YYYY-MM-DD HH:MM:SS'" >&2; exit 1; }
if $replace_live; then
  target="$src"
  [[ -z "$(docker compose ps -q --status running server)" ]] || { echo "覆盖业务库前先停止 server：docker compose stop server" >&2; exit 1; }
else
  target="${target:-${src}_restore}"
  [[ "$target" != "$src" ]] || { echo "覆盖业务库请用 --replace-live" >&2; exit 1; }
fi
[[ "$target" =~ ^[A-Za-z0-9_]+$ ]] || { echo "库名只能包含字母、数字、下划线" >&2; exit 1; }

log() { echo "$(date '+%F %T') $*"; }
sql() { docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -B -e "$0"' "$1" </dev/null; }

log "归档最新的 binlog"
scripts/backup.sh binlog

# 文件名里的时间就是备份开始时间：取不晚于目标时间的最近一份
until_key="$(echo "$until_ts" | tr -d ': -' | sed -E 's/^(.{8})/\1-/')"
dump=""
for f in $(ls -1 backup/full/"${src}"-*.sql.gz 2>/dev/null | sort); do
  key="$(basename "$f" .sql.gz)"; key="${key#"${src}"-}"
  if [[ ! "$key" > "$until_key" ]]; then dump="$f"; fi
done
[[ -n "$dump" ]] || { echo "没有不晚于 ${until_ts} 的全量备份" >&2; exit 1; }

# 只读文件头：head 读够就关闭管道，gunzip 收到 SIGPIPE 属于正常
header="$({ gunzip -c "$dump" 2>/dev/null || true; } | head -60)"
start_file="$(sed -nE "s/.*SOURCE_LOG_FILE='([^']+)'.*/\1/p" <<<"$header" | head -1)"
start_pos="$(sed -nE "s/.*SOURCE_LOG_POS=([0-9]+).*/\1/p" <<<"$header" | head -1)"
[[ -n "$start_file" && -n "$start_pos" ]] || { echo "${dump} 中没有 binlog 位置" >&2; exit 1; }

binlogs=()
for f in $(ls -1 backup/binlog/binlog.[0-9]* 2>/dev/null | sort); do
  if [[ ! "$(basename "$f")" < "$start_file" ]]; then binlogs+=("/backup/binlog/$(basename "$f")"); fi
done
[[ ${#binlogs[@]} -gt 0 && "$(basename "${binlogs[0]}")" == "$start_file" ]] || { echo "缺少 binlog ${start_file}，无法回放" >&2; exit 1; }

log "全量备份 ${dump}（binlog 起点 ${start_file}:${start_pos}），回放 ${#binlogs[@]} 个 binlog 到 ${until_ts}，目标库 ${target}"

if $replace_live; then
  sql "DROP DATABASE IF EXISTS \`${target}\`"
else
  [[ -z "$(sql "SHOW DATABASES LIKE '${target}'")" ]] || { echo "库 ${target} 已存在，请换一个名字或先删除" >&2; exit 1; }
fi
sql "CREATE DATABASE \`${target}\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"

log "导入全量备份"
gunzip -c "$dump" | docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 "$0"' "$target"

log "回放 binlog"
rewrite=()
[[ "$target" == "$src" ]] || rewrite=(--rewrite-db="${src}->${target}")
# mysqlbinlog 不在官方 mysql 镜像里，用恢复工具镜像 mysql-tools 运行（见 mysql-tools/Dockerfile）。
# --rewrite-db 先于 --database 生效，所以 --database 写目标库；--disable-log-bin：回放本身不再写 binlog
docker compose run --rm -T --no-deps mysql-tools bash -c 'set -o pipefail; mysqlbinlog --disable-log-bin "$@" | mysql -h mysql -uroot --default-character-set=utf8mb4 "$0"' \
  "$target" --start-position="$start_pos" --stop-datetime="$until_ts" "${rewrite[@]}" --database="$target" "${binlogs[@]}" </dev/null
if $replace_live; then
  sql "GRANT ALL PRIVILEGES ON \`${target}\`.* TO 'smartparking'@'%'" || true
fi
log "完成。各表行数："
sql "SELECT table_name FROM information_schema.tables WHERE table_schema='${target}' AND table_type='BASE TABLE' ORDER BY table_name" |
  while read -r t; do printf '  %-28s %s\n' "$t" "$(sql "SELECT COUNT(*) FROM \`${target}\`.\`${t}\`")"; done
