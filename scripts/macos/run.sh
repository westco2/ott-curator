#!/bin/zsh
# launchd가 실행하는 웹 서버(화면 · API) 시작 스크립트. 비밀 값은 plist에 넣지 않고 여기서 .env를 읽는다.
# 배치는 작업 서버(run-worker.sh)가 돌린다 → 웹 서버는 배치와 상관없이 언제든 다시 배포할 수 있다
set -euo pipefail
ROOT=${0:A:h:h:h}
APP=${OTT_APP_DIR:-$HOME/Library/Application Support/ott-curator}
cd $ROOT
set -a; . ./.env; set +a
export SERVER_ADDRESS=127.0.0.1          # 바깥에서는 tailscale serve로만 들어온다
export OTT_WEB_DIST=$APP/dist             # 설치할 때 복사해 둔 화면 빌드 (개발 중 다시 빌드해도 운영 화면은 안 바뀐다)
export OTT_ROLE=web
export OTT_SCHEDULE_ENABLED=false
# 관리 API로 잡을 실행하면 요청을 DB에 넣고 작업 서버를 깨운다 (이미 켜져 있으면 아무 일 없음)
export OTT_WORKER_WAKE_COMMAND="launchctl kickstart gui/$(id -u)/dev.seomyeongin.ott-curator-worker"
exec /opt/homebrew/opt/openjdk@21/bin/java -Xmx2g -jar $APP/app.jar
