#!/bin/zsh
# 오늘 뭐 볼까? — 맥미니에서 상시 운영 (로그인하면 자동 시작 · 죽으면 다시 시작)
#   ./scripts/macos/install-service.sh          전체: 빌드 → 웹 서버 다시 시작 + 작업 서버 등록 (다시 실행해도 됨)
#   ./scripts/macos/install-service.sh web      백엔드 · 화면 빌드 → 웹 서버만 다시 시작 (배치는 계속 돈다)
#   백엔드는 모듈 두 개를 따로 빌드한다: api.jar(웹 서버) · batch.jar(작업 서버). 둘 다 core를 담는다
#   ./scripts/macos/install-service.sh ui       화면만 빌드해서 바꿔 끼운다 (서버를 다시 켜지 않는다)
#   --force                                     아래 안전장치를 무시
#   ./scripts/macos/uninstall-service.sh        되돌리기
#
# - 웹 서버(api.jar): launchd(dev.seomyeongin.ott-curator) → 127.0.0.1:8097. 화면(frontend/dist)도 같은 주소에서 제공
# - 작업 서버(batch.jar): launchd(…-worker), 포트 없음. 새벽 4시 · 로그인할 때 · 관리 API로 잡을 실행할 때 켜지고,
#   새벽 파이프라인 · 쌓인 요청을 처리한 뒤 할 일이 없으면 스스로 꺼진다. 배치가 도는 중엔 다시 시작하지 않는다
#   (새 jar는 다음에 켜질 때부터 쓴다. 이름을 바꿔 끼우므로 도는 작업 서버는 예전 jar로 끝까지 돈다)
# - 빌드한 jar와 화면은 ~/Library/Application Support/ott-curator로 복사해서 돌린다 (개발용 빌드와 분리)
# - 바깥 주소: `tailscale serve` (HTTPS 443 + HTTP 8097) → Tailscale에 로그인한 기기만. 80은 my-home-control이 쓰고 있다
#   HTTPS는 Tailscale 관리 페이지(DNS → HTTPS Certificates)를 켜야 된다. 안드로이드 Chrome은 HTTPS여야 앱으로 설치된다
# - DB: docker compose (restart: unless-stopped). 새벽 파이프라인 맨 앞에서 backup-db.sh가 백업하고, 되돌리기는 restore-db.sh
# 안전장치:
# - 작업 서버가 배치를 돌리는 중에 새 DB 마이그레이션이 있으면 멈춘다 (도는 배치는 예전 코드라 바뀐 DB에서 깨질 수 있다)
#   → 마이그레이션은 예전 코드에서도 되게 "추가"만 하고, 지우거나 이름을 바꾸는 건 배치가 쉴 때 배포
set -euo pipefail

MODE=all FORCE=0
for a in "$@"; do
  case $a in
    all|web|ui) MODE=$a ;;
    --force) FORCE=1 ;;
    *) echo "모르는 옵션: $a (all | web | ui, --force)"; exit 1 ;;
  esac
done

ROOT=${0:A:h:h:h}
LABEL=dev.seomyeongin.ott-curator
WLABEL=$LABEL-worker
APP="$HOME/Library/Application Support/ott-curator"
LOGDIR=~/Library/Logs/ott-curator
PORT=8097
TS_PORT=${OTT_TS_PORT:-8097}
UID_=$(id -u)

[[ -f $ROOT/.env ]] || { echo ".env가 없어요 (.env.example을 복사해 채우세요)"; exit 1; }

psql() { docker exec ott-curator-db-1 psql -U ott -d ott -tAc "$1" 2>/dev/null; }
worker_running() { launchctl print gui/$UID_/$WLABEL 2>/dev/null | grep -q 'state = running'; }

build_ui() {
  # node_modules가 있으면 지우지 않는다 (npm ci는 지우고 다시 깔아서 켜 둔 개발 서버가 깨진다)
  (cd $ROOT/frontend && { [[ -d node_modules ]] || npm ci --no-fund --no-audit --silent; } && npm run build --silent >/dev/null)
  mkdir -p "$APP"
  rm -rf "$APP/dist.new" && cp -R $ROOT/frontend/dist "$APP/dist.new" && rm -rf "$APP/dist" && mv "$APP/dist.new" "$APP/dist"
}

if [[ $MODE == ui ]]; then
  echo "화면만 빌드해서 바꿔 끼웁니다 (서버는 그대로)"
  build_ui
  curl -s http://127.0.0.1:$PORT/ | grep -q '<div id="root">' && echo "완료: 새로고침하면 보여요" || echo "화면이 제공되지 않아요 (서버 확인)"
  exit 0
fi

echo "1/7 DB"
(cd $ROOT && docker compose up -d --wait db >/dev/null)

echo "2/7 안전 확인"
running=$(psql "select count(*) from batch_job_execution where status in ('STARTING','STARTED','STOPPING')" || echo 0)
src_v=$(ls $ROOT/backend/core/src/main/resources/db/migration | sed -nE 's/^V([0-9]+)__.*/\1/p' | sort -n | tail -1)
db_v=$(psql "select coalesce(max(version::int), 0) from flyway_schema_history where success" || echo 0)
if [[ $FORCE == 0 ]]; then
  if (( running > 0 && src_v > db_v )); then
    echo "  작업 서버가 배치를 돌리는 중인데 새 DB 마이그레이션(V$((db_v + 1))~V$src_v)이 있어요."
    echo "  예전 코드로 도는 배치가 깨질 수 있어 멈춥니다. 배치가 끝난 뒤 다시 실행하거나 --force"; exit 1
  fi
fi
if (( running > 0 )); then
  if worker_running; then
    echo "  작업 서버가 배치를 돌리는 중 → 웹 서버만 바꾸고 작업 서버는 건드리지 않아요"
  else
    echo "  STARTED로 남은 실행 ${running}개 (작업 서버가 꺼져 있음 → 다음에 켜질 때 FAILED로 정리돼요)"
  fi
fi

echo "3/7 백엔드 빌드"
(cd $ROOT/backend && ./gradlew -q :api:bootJar :batch:bootJar)

echo "4/7 화면 빌드 · 배포 파일 복사 ($APP)"
mkdir -p "$APP" $LOGDIR ~/Library/LaunchAgents
build_ui
for m in api batch; do
  cp $ROOT/backend/$m/build/libs/$m.jar "$APP/$m.jar.new" && mv "$APP/$m.jar.new" "$APP/$m.jar"
done
# 모듈로 나누기 전의 jar(웹 · 작업 서버 공용). 작업 서버가 아직 그걸로 돌고 있을 수 있어 쉬고 있을 때만 지운다
[[ -f "$APP/app.jar" ]] && ! worker_running && rm -f "$APP/app.jar"

# plist 쓰기: $1 label, $2 실행 스크립트, $3 로그 파일, $4 추가 키
write_plist() {
  cat > ~/Library/LaunchAgents/$1.plist <<PLIST_EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>$1</string>
  <key>ProgramArguments</key>
  <array><string>/bin/zsh</string><string>$ROOT/scripts/macos/$2</string></array>
  <key>WorkingDirectory</key><string>$ROOT</string>
  <key>EnvironmentVariables</key>
  <dict><key>PATH</key><string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin</string></dict>
  <key>RunAtLoad</key><true/>
$4
  <key>StandardOutPath</key><string>$LOGDIR/$3</string>
  <key>StandardErrorPath</key><string>$LOGDIR/$3</string>
</dict>
</plist>
PLIST_EOF
  chmod 600 ~/Library/LaunchAgents/$1.plist
}

reload() {
  if launchctl print gui/$UID_/$1 >/dev/null 2>&1; then
    launchctl bootout gui/$UID_/$1 2>/dev/null || true
    for i in {1..60}; do launchctl print gui/$UID_/$1 >/dev/null 2>&1 || break; sleep 0.25; done
  fi
  for i in 1 2 3; do
    launchctl bootstrap gui/$UID_ ~/Library/LaunchAgents/$1.plist && break
    echo "  등록 재시도 ($i)"; sleep 1
  done
  launchctl print gui/$UID_/$1 >/dev/null 2>&1 || { echo "launchd 등록 실패: $1"; exit 1; }
}

echo "5/7 웹 서버 ($LABEL)"
# 개발용으로 띄운 서버(bootRun)가 8097을 잡고 있으면 새 서버가 못 뜬다
if lsof -iTCP:$PORT -sTCP:LISTEN -t >/dev/null 2>&1 && ! launchctl print gui/$UID_/$LABEL >/dev/null 2>&1; then
  echo "  $PORT 포트를 다른 프로세스가 쓰고 있어요 (개발 서버?). 끄고 다시 실행하세요:"; lsof -iTCP:$PORT -sTCP:LISTEN; exit 1
fi
write_plist $LABEL run.sh api.log '  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>15</integer>'
reload $LABEL
echo "  서버 시작 확인"
for i in {1..90}; do
  [[ $(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:$PORT/api/providers) == 200 ]] && break
  sleep 1
done
[[ $(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:$PORT/api/providers) == 200 ]] \
  || { echo "서버가 뜨지 않았어요. 로그: $LOGDIR/api.log"; tail -20 $LOGDIR/api.log; exit 1; }
curl -s http://127.0.0.1:$PORT/ | grep -q '<div id="root">' || { echo "화면이 제공되지 않아요 (OTT_WEB_DIST 확인)"; exit 1; }

echo "6/7 작업 서버 ($WLABEL)"
if [[ $MODE == web ]]; then
  echo "  건너뜀 (web: 새 jar는 작업 서버가 다음에 켜질 때부터)"
elif worker_running; then
  write_plist $WLABEL run-worker.sh batch.log '  <key>StartCalendarInterval</key><dict><key>Hour</key><integer>4</integer><key>Minute</key><integer>0</integer></dict>
  <key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict>
  <key>ThrottleInterval</key><integer>60</integer>'
  echo "  일하는 중이라 그대로 둡니다 (새 jar · 설정은 다음에 켜질 때부터)"
else
  write_plist $WLABEL run-worker.sh batch.log '  <key>StartCalendarInterval</key><dict><key>Hour</key><integer>4</integer><key>Minute</key><integer>0</integer></dict>
  <key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict>
  <key>ThrottleInterval</key><integer>60</integer>'
  reload $WLABEL
  echo "  등록 (지금 한 번 켜져서 할 일을 확인하고, 없으면 2분 뒤 꺼져요)"
fi

echo "7/7 tailscale serve (HTTPS 443 · HTTP $TS_PORT → 127.0.0.1:$PORT)"
tailscale serve --bg --http=$TS_PORT http://127.0.0.1:$PORT >/dev/null
# 인증서를 켜지 않은 tailnet이면 HTTPS는 건너뛴다 (HTTP 주소는 그대로 쓸 수 있다)
tailscale serve --bg --https=443 http://127.0.0.1:$PORT >/dev/null 2>&1 || echo "  HTTPS 건너뜀: Tailscale 관리 페이지에서 HTTPS Certificates를 켜야 한다"
DNS=$(tailscale status --json | /usr/bin/python3 -c 'import json,sys; print(json.load(sys.stdin)["Self"]["DNSName"].rstrip("."))')
echo
echo "완료: https://$DNS  (또는 http://${DNS%%.*}:$TS_PORT, Tailscale을 켠 내 기기에서)"
echo "로그: $LOGDIR/api.log (웹) · $LOGDIR/batch.log (작업)"
echo "다시 시작: launchctl kickstart -k gui/$UID_/$LABEL · 작업 서버 깨우기: launchctl kickstart gui/$UID_/$WLABEL"
