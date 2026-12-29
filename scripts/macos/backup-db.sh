#!/bin/zsh
# DB 백업: 전체를 떠서 ~/Backups/ott-curator에 둔다. 새벽 파이프라인이 맨 앞에서 부른다 (run-worker.sh의 OTT_BACKUP_COMMAND)
#   ./scripts/macos/backup-db.sh          지금 한 번 (매일 것처럼 오래되면 지워진다)
#   ./scripts/macos/backup-db.sh 이름     이름을 붙인 백업 (지우지 않는다: 큰 작업 전에)
#   ./scripts/macos/restore-db.sh         되돌리기 · 되돌려 보기
# - 가족의 좋아요 · 봤어요와 AI 분석은 이 DB에만 있다. 작품 정보는 TMDB에서 다시 받을 수 있지만 이것들은 못 받는다
# - 끝까지 풀리는 파일만 .dump라는 이름을 갖는다 → 뜨다 만 파일이 백업으로 남지 않는다
# - 남기는 것: 최근 7일은 하루 하나, 그 전은 주마다 하나씩 4주 (하나에 약 230MB). 새 백업이 성공했을 때만 옛것을 지운다
# - 둘 곳은 .env의 OTT_BACKUP_DIR로 바꾼다
set -euo pipefail
setopt extended_glob null_glob
umask 077   # 가족 계정이 들어 있어 나만 읽는다

ROOT=${0:A:h:h:h}
DB=${OTT_DB_CONTAINER:-ott-curator-db-1}
DIR=${OTT_BACKUP_DIR:-$(sed -n 's/^OTT_BACKUP_DIR=//p' $ROOT/.env 2>/dev/null || true)}
DIR=${DIR:-$HOME/Backups/ott-curator}
KEEP_DAYS=7
KEEP_WEEKS=4
NAME=${1:-}

mkdir -p $DIR
out=$DIR/ott-$(date +%Y%m%d-%H%M)${NAME:+-$NAME}.dump
tmp=$out.partial
trap 'rm -f -- $tmp' EXIT

docker exec $DB pg_dump -U ott -d ott -Fc > $tmp
docker exec -i $DB pg_restore -f /dev/null < $tmp   # 끝까지 풀어 본다. 깨졌으면 여기서 멈춘다
mv -- $tmp $out

# 옛 백업 정리: 이름이 날짜라 최신부터 본다. 이름을 붙인 백업은 무늬가 달라 걸리지 않는다
typeset -A kept
days=0 weeks=0
for f in $DIR/ott-[0-9](#c8)-[0-9](#c4).dump(NOn); do
  day=${${f:t}[5,12]}
  week=$(date -j -f %Y%m%d $day +%G-%V)
  if [[ -z ${kept[$day]:-} ]] && (( days < KEEP_DAYS )); then
    kept[$day]=1 kept[$week]=1
    (( ++days ))
  elif [[ -z ${kept[$day]:-} && -z ${kept[$week]:-} ]] && (( weeks < KEEP_WEEKS )); then
    kept[$week]=1
    (( ++weeks ))
  else
    rm -f -- $f
  fi
done

all=($DIR/ott-*.dump)
echo "$(( $(stat -f %z $out) / 1000000 ))MB, 백업 ${#all}개 보관"
