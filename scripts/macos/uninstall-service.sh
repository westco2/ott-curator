#!/bin/zsh
# 상시 운영 되돌리기: launchd 서버 내리기 + tailscale serve 끄기. DB와 배포 파일(~/Library/Application Support/ott-curator)은 남긴다
set -uo pipefail
LABEL=dev.seomyeongin.ott-curator
TS_PORT=${OTT_TS_PORT:-8097}
launchctl bootout gui/$(id -u)/$LABEL 2>/dev/null && echo "서버 내림" || echo "서버가 등록돼 있지 않아요"
rm -f ~/Library/LaunchAgents/$LABEL.plist
tailscale serve --http=$TS_PORT off 2>/dev/null && echo "tailscale serve (HTTP $TS_PORT) 끔" || true
tailscale serve --https=443 off 2>/dev/null && echo "tailscale serve (HTTPS 443) 끔" || true
