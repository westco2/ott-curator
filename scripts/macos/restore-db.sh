#!/bin/zsh
# DB 되돌리기
#   ./scripts/macos/restore-db.sh                  백업 목록
#   ./scripts/macos/restore-db.sh --check [파일]   되돌려 보기만: 임시 DB에 풀어 지금과 개수를 견주고 지운다 (파일이 없으면 가장 최근 것)
#   ./scripts/macos/restore-db.sh <파일>           그 백업으로 되돌린다 (물어보고 시작)
# - 새 DB에 다 푼 다음 이름을 바꿔 끼운다 → 푸는 도중에 실패해도 지금 DB는 그대로다
# - 지금 DB는 지우지 않고 ott_before_날짜로 남긴다 → 잘못 골랐으면 되돌릴 수 있다
set -euo pipefail
setopt null_glob

ROOT=${0:A:h:h:h}
MAIN=ott-curator-db-1
DB=${OTT_DB_CONTAINER:-$MAIN}
DIR=${OTT_BACKUP_DIR:-$(sed -n 's/^OTT_BACKUP_DIR=//p' $ROOT/.env 2>/dev/null || true)}
DIR=${DIR:-$HOME/Backups/ott-curator}
LABEL=dev.seomyeongin.ott-curator
TABLES=(app_user user_reaction user_watched user_subscription title review_analysis title_review_summary title_tag title_embedding)

files=($DIR/ott-*.dump(On))
if (( $# == 0 )); then
  echo "백업 ${#files}개 ($DIR)"
  for f in $files; do echo "  ${f:t}  $(( $(stat -f %z $f) / 1000000 ))MB"; done
  exit 0
fi

CHECK=0
[[ $1 == --check ]] && { CHECK=1; shift; }
FILE=${1:-${files[1]:-}}
[[ -f $FILE ]] || FILE=$DIR/$FILE
[[ -f $FILE ]] || { echo "백업 파일이 없어요: ${1:-$DIR}"; exit 1; }

# $1 SQL, $2 DB 이름
sql() { docker exec $DB psql -U ott -d ${2:-postgres} -v ON_ERROR_STOP=1 -qtAc "$1"; }

stamp=$(date +%Y%m%d%H%M%S)
new=ott_restore_$stamp
echo "$FILE:t → 임시 DB에 푸는 중"
sql "create database $new"
trap 'sql "drop database if exists $new"' EXIT
docker exec -i $DB pg_restore -U ott -d $new --no-owner --exit-on-error < $FILE

echo "개수 (지금 → 백업)"
for t in $TABLES; do
  now=$(sql "select count(*) from $t" ott 2>/dev/null || echo 없음)   # 새 맥이면 지금 DB가 비어 있다
  printf '  %-22s %s → %s\n' $t $now "$(sql "select count(*) from $t" $new)"
done
(( CHECK )) && { echo "되돌려 보기 끝: 이 백업은 풀립니다 (지금 DB는 그대로)"; exit 0; }

printf '지금 DB를 이 백업으로 바꿀까요? 그 뒤에 표시한 좋아요 · 봤어요는 안 보이게 돼요 (y/N) '
read -r answer
[[ $answer == y ]] || { echo "그만둠 (지금 DB는 그대로)"; exit 1; }

# 서버를 내려야 이름을 바꿀 수 있다 (시험용 DB면 서버는 건드리지 않는다)
services=()
if [[ $DB == $MAIN ]]; then
  for l in $LABEL $LABEL-worker; do
    launchctl print gui/$(id -u)/$l >/dev/null 2>&1 && services+=($l)
  done
fi
for l in $services; do
  launchctl bootout gui/$(id -u)/$l 2>/dev/null || true
  for i in {1..60}; do launchctl print gui/$(id -u)/$l >/dev/null 2>&1 || break; sleep 0.5; done
done
sql "select pg_terminate_backend(pid) from pg_stat_activity where datname in ('ott', '$new')" >/dev/null
old=ott_before_$stamp
sql "alter database ott rename to $old; alter database $new rename to ott"   # 한 트랜잭션: 둘 다 되거나 둘 다 안 되거나
trap - EXIT
for l in $services; do launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/$l.plist; done

echo "되돌림. 예전 DB는 $old 로 남아 있어요"
echo "  괜찮으면 지우기: docker exec $DB dropdb -U ott $old"
