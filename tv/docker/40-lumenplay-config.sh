#!/bin/sh
# Writes the web app's site settings (tv/web/src/siteConfig.ts) from the container's environment
# at every start (nginx runs /docker-entrypoint.d/*.sh before serving):
#   LUMENPLAY_SERVERS  which sign-ins to offer: "plex,jellyfin,emby" (empty = all three)
#   JELLYFIN_URL       one fixed Jellyfin server: no picker, no typed address (empty = people choose)
#   SEERR_URL          the request server (Seerr / Jellyseerr / Overseerr), reached through this site at
#                      /lumenplay/seerr: it allows no other site, so a browser can't call it directly
set -eu
seerr=$(printf '%s' "${SEERR_URL:-}" | tr -d '\r\n' | sed 's:/*$::')
inc=/etc/nginx/conf.d/lumenplay-seerr.inc
rm -f "$inc"
# (it goes into nginx's own configuration: nothing but a plain http(s) address gets in)
if [ -n "$seerr" ] && ! printf '%s' "$seerr" | grep -Eq '^https?://[A-Za-z0-9.-]+(:[0-9]+)?(/[A-Za-z0-9._~/-]*)?$'; then
  printf 'lumenplay: SEERR_URL ignored: not a plain http(s) address\n'
  seerr=
fi
if [ -n "$seerr" ]; then
  cat > "$inc" <<EOF
location ^~ /lumenplay/seerr/api/v1/ {
  proxy_pass $seerr/api/v1/;
  proxy_http_version 1.1;
  proxy_ssl_server_name on;
  proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
  proxy_set_header X-Forwarded-Proto \$scheme;
}
EOF
fi
esc() { printf '%s' "$1" | tr -d '\r\n' | sed 's/\\/\\\\/g; s/"/\\"/g'; }
printf 'window.LUMENPLAY_CONFIG = { docker: true, servers: "%s", jellyfinUrl: "%s", requestsUrl: "%s" };\n' \
  "$(esc "${LUMENPLAY_SERVERS:-}")" "$(esc "${JELLYFIN_URL:-}")" "${seerr:+/lumenplay/seerr}" > /usr/share/nginx/html/config.js
printf 'lumenplay: servers=%s jellyfin=%s requests=%s\n' "${LUMENPLAY_SERVERS:-all}" "${JELLYFIN_URL:-any}" "${seerr:-off}"
printf 'lumenplay: open http://<this-host>:<mapped-port>/ (container port 80). Options: docker run --rm ghcr.io/ribinroy/lumenplay-web help\n'
