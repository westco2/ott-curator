#!/bin/zsh
# 상시 운영 되돌리기: launchd 웹 · 작업 서버 내리기 + tailscale serve 끄기. DB와 배포 파일(~/Library/Application Support/ott-curator)은 남긴다
set -uo pipefail
TS_PORT=${OTT_TS_PORT:-8097}
for LABEL in dev.seomyeongin.ott-curator dev.seomyeongin.ott-curator-worker; do
  launchctl bootout gui/$(id -u)/$LABEL 2>/dev/null && echo "$LABEL 내림" || echo "$LABEL 등록돼 있지 않아요"
  rm -f ~/Library/LaunchAgents/$LABEL.plist
done
tailscale serve --http=$TS_PORT off 2>/dev/null && echo "tailscale serve (HTTP $TS_PORT) 끔" || true
tailscale serve --https=443 off 2>/dev/null && echo "tailscale serve (HTTPS 443) 끔" || true
