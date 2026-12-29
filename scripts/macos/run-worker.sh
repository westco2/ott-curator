#!/bin/zsh
# launchd가 실행하는 작업 서버(batch 모듈: 수집 · 정리 · 리뷰 분석 · 한줄평 · 임베딩) 시작 스크립트. 포트를 열지 않는다.
# 새벽 4시 · 로그인할 때 · 웹 서버가 잡 요청을 넣을 때 켜지고, 새벽 파이프라인과 쌓인 요청을 처리한 뒤
# 할 일이 없으면 스스로 꺼진다 (평소엔 메모리를 쓰지 않는다)
set -euo pipefail
ROOT=${0:A:h:h:h}
APP=${OTT_APP_DIR:-$HOME/Library/Application Support/ott-curator}
cd $ROOT
set -a; . ./.env; set +a
# 상시 운영은 매일 새벽 파이프라인. .env의 OTT_SCHEDULE_ENABLED는 개발(:batch:bootRun)용이라 false여도 여기서는 켠다
# (끄려면 .env에 OTT_SERVICE_SCHEDULE_ENABLED=false → 관리 API 요청만 처리)
export OTT_SCHEDULE_ENABLED=${OTT_SERVICE_SCHEDULE_ENABLED:-true}
# 파이프라인 맨 앞에서 DB를 백업한다 (~/Backups/ott-curator, 되돌리기는 restore-db.sh)
export OTT_BACKUP_SCRIPT=$ROOT/scripts/macos/backup-db.sh
exec /opt/homebrew/opt/openjdk@21/bin/java -Xmx2g -jar $APP/batch.jar
