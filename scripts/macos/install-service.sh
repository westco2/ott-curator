#!/bin/zsh
# 오늘 뭐 볼까? — 맥미니에서 상시 운영 (로그인하면 자동 시작 · 죽으면 다시 시작)
#   ./scripts/macos/install-service.sh        설치 · 새 버전 배포 (다시 실행해도 됨)
#   ./scripts/macos/uninstall-service.sh      되돌리기
#
# - 백엔드: launchd LaunchAgent(내 계정) → 127.0.0.1:8097. 화면(frontend/dist)도 같은 주소에서 제공
# - 빌드한 jar와 화면은 ~/Library/Application Support/ott-curator로 복사해서 돌린다 (개발용 빌드와 분리)
# - 바깥 주소: `tailscale serve` (HTTPS 443 + HTTP 8097) → Tailscale에 로그인한 기기만. 80은 my-home-control이 쓰고 있다
#   HTTPS는 Tailscale 관리 페이지(DNS → HTTPS Certificates)를 켜야 된다. 안드로이드 Chrome은 HTTPS여야 앱으로 설치된다
# - DB: docker compose (restart: unless-stopped)
# 주의: 다시 설치하면 서버가 재시작된다 → 돌고 있는 배치 잡(리뷰 분석 등)은 끊긴다 (관리 API로 이어서 실행)
set -euo pipefail

ROOT=${0:A:h:h:h}
LABEL=dev.seomyeongin.ott-curator
PLIST=~/Library/LaunchAgents/$LABEL.plist
APP="$HOME/Library/Application Support/ott-curator"
LOGDIR=~/Library/Logs/ott-curator
PORT=8097
TS_PORT=${OTT_TS_PORT:-8097}

[[ -f $ROOT/.env ]] || { echo ".env가 없어요 (.env.example을 복사해 채우세요)"; exit 1; }

echo "1/6 DB"
(cd $ROOT && docker compose up -d --wait db >/dev/null)

echo "2/6 백엔드 빌드"
(cd $ROOT/backend && ./gradlew -q bootJar)
JAR=$(ls $ROOT/backend/build/libs/*.jar | grep -v -- '-plain.jar' | head -1)

echo "3/6 화면 빌드"
# node_modules가 있으면 지우지 않는다 (npm ci는 지우고 다시 깔아서 켜 둔 개발 서버가 깨진다)
(cd $ROOT/frontend && { [[ -d node_modules ]] || npm ci --no-fund --no-audit --silent; } && npm run build --silent >/dev/null)

echo "4/6 배포 파일 복사 ($APP)"
mkdir -p "$APP" $LOGDIR ~/Library/LaunchAgents
cp $JAR "$APP/app.jar.new" && mv "$APP/app.jar.new" "$APP/app.jar"
rm -rf "$APP/dist.new" && cp -R $ROOT/frontend/dist "$APP/dist.new" && rm -rf "$APP/dist" && mv "$APP/dist.new" "$APP/dist"

echo "5/6 launchd 등록 ($LABEL)"
# 개발용으로 띄운 서버(bootRun)가 8097을 잡고 있으면 새 서버가 못 뜬다
if lsof -iTCP:$PORT -sTCP:LISTEN -t >/dev/null 2>&1 && ! launchctl print gui/$(id -u)/$LABEL >/dev/null 2>&1; then
  echo "  $PORT 포트를 다른 프로세스가 쓰고 있어요 (개발 서버?). 끄고 다시 실행하세요:"; lsof -iTCP:$PORT -sTCP:LISTEN; exit 1
fi
cat > $PLIST <<PLIST_EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>$LABEL</string>
  <key>ProgramArguments</key>
  <array><string>/bin/zsh</string><string>$ROOT/scripts/macos/run.sh</string></array>
  <key>WorkingDirectory</key><string>$ROOT</string>
  <key>EnvironmentVariables</key>
  <dict><key>PATH</key><string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin</string></dict>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>15</integer>
  <key>StandardOutPath</key><string>$LOGDIR/api.log</string>
  <key>StandardErrorPath</key><string>$LOGDIR/api.log</string>
</dict>
</plist>
PLIST_EOF
chmod 600 $PLIST
if launchctl print gui/$(id -u)/$LABEL >/dev/null 2>&1; then
  launchctl bootout gui/$(id -u)/$LABEL 2>/dev/null || true
  for i in {1..60}; do launchctl print gui/$(id -u)/$LABEL >/dev/null 2>&1 || break; sleep 0.25; done
fi
for i in 1 2 3; do
  launchctl bootstrap gui/$(id -u) $PLIST && break
  echo "  등록 재시도 ($i)"; sleep 1
done
launchctl print gui/$(id -u)/$LABEL >/dev/null 2>&1 || { echo "launchd 등록 실패"; exit 1; }

echo "  서버 시작 확인"
for i in {1..90}; do
  [[ $(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:$PORT/api/genres) == 200 ]] && break
  sleep 1
done
[[ $(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:$PORT/api/genres) == 200 ]] \
  || { echo "서버가 뜨지 않았어요. 로그: $LOGDIR/api.log"; tail -20 $LOGDIR/api.log; exit 1; }
curl -s http://127.0.0.1:$PORT/ | grep -q '<div id="root">' || { echo "화면이 제공되지 않아요 (OTT_WEB_DIST 확인)"; exit 1; }

echo "6/6 tailscale serve (HTTPS 443 · HTTP $TS_PORT → 127.0.0.1:$PORT)"
tailscale serve --bg --http=$TS_PORT http://127.0.0.1:$PORT >/dev/null
# 인증서를 켜지 않은 tailnet이면 HTTPS는 건너뛴다 (HTTP 주소는 그대로 쓸 수 있다)
tailscale serve --bg --https=443 http://127.0.0.1:$PORT >/dev/null 2>&1 || echo "  HTTPS 건너뜀: Tailscale 관리 페이지에서 HTTPS Certificates를 켜야 한다"
DNS=$(tailscale status --json | /usr/bin/python3 -c 'import json,sys; print(json.load(sys.stdin)["Self"]["DNSName"].rstrip("."))')
echo
echo "완료: https://$DNS  (또는 http://${DNS%%.*}:$TS_PORT, Tailscale을 켠 내 기기에서)"
echo "로그: $LOGDIR/api.log · 다시 시작: launchctl kickstart -k gui/$(id -u)/$LABEL"
