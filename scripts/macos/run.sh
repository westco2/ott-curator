#!/bin/zsh
# launchd가 실행하는 서버 시작 스크립트. 비밀 값은 plist에 넣지 않고 여기서 .env를 읽는다.
set -euo pipefail
ROOT=${0:A:h:h:h}
APP=${OTT_APP_DIR:-$HOME/Library/Application Support/ott-curator}
cd $ROOT
set -a; . ./.env; set +a
export SERVER_ADDRESS=127.0.0.1          # 바깥에서는 tailscale serve로만 들어온다
export OTT_WEB_DIST=$APP/dist             # 설치할 때 복사해 둔 화면 빌드 (개발 중 다시 빌드해도 운영 화면은 안 바뀐다)
# 상시 운영은 매일 자동 수집. .env의 OTT_SCHEDULE_ENABLED는 개발(bootRun)용이라 false여도 여기서는 켠다
# (끄려면 .env에 OTT_SERVICE_SCHEDULE_ENABLED=false)
export OTT_SCHEDULE_ENABLED=${OTT_SERVICE_SCHEDULE_ENABLED:-true}
exec /opt/homebrew/opt/openjdk@21/bin/java -Xmx2g -jar $APP/app.jar
