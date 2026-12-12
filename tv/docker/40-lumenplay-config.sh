#!/bin/sh
# Writes the web app's site settings (tv/web/src/siteConfig.ts) from the container's environment
# at every start (nginx runs /docker-entrypoint.d/*.sh before serving):
#   LUMENPLAY_SERVERS  which sign-ins to offer: "plex,jellyfin,emby" (empty = all three)
#   JELLYFIN_URL       one fixed Jellyfin server: no picker, no typed address (empty = people choose)
set -eu
esc() { printf '%s' "$1" | tr -d '\r\n' | sed 's/\\/\\\\/g; s/"/\\"/g'; }
printf 'window.LUMENPLAY_CONFIG = { servers: "%s", jellyfinUrl: "%s" };\n' \
  "$(esc "${LUMENPLAY_SERVERS:-}")" "$(esc "${JELLYFIN_URL:-}")" > /usr/share/nginx/html/config.js
printf 'lumenplay: servers=%s jellyfin=%s\n' "${LUMENPLAY_SERVERS:-all}" "${JELLYFIN_URL:-any}"
printf 'lumenplay: open http://<this-host>:<mapped-port>/ (container port 80). Options: docker run --rm ghcr.io/ribinroy/lumenplay-web help\n'
