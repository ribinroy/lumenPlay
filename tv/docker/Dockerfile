# LumenPlay web app (the TV app's browser build), served by nginx — for a home server.
#   docker compose up -d --build        (from tv/docker)
#   docker run --rm <image> help        what it does, its settings (tv/docker/help.txt)
# Static files only, served under /lumenplay/: the browser talks to your Plex / Jellyfin / Emby directly; sign-ins stay in
# each browser's storage. Subtitle search goes through your servers (no key is built in).

# ── build ──
# The build stage runs on the build machine's own platform: its output is static files (the same
# for amd64 and arm64), so the multi-arch image never builds or tests under slow QEMU emulation.
# Base images are pinned by digest (multi-arch index) so a rebuild of the same tag uses the same bytes;
# the tag stays in front for readers and Dependabot (docker, weekly) moves both together.
# node:22-alpine
FROM --platform=$BUILDPLATFORM node:26-alpine@sha256:5f34ae846dc28d3666d2929d94301a3cf79ca946c36f467525ee869dfb171e33 AS build
# same layout as the repo: the build reads ../samsung-tizen/icon.png (favicon / touch icon)
WORKDIR /src/tv/web
COPY tv/web/package.json tv/web/package-lock.json ./
# no install scripts of packages (none is needed), as in the release workflow
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY tv/web/ ./
COPY tv/samsung-tizen/icon.png ../samsung-tizen/icon.png
# the LG .ipk packager, for its test (test/ipk.test.ts)
COPY tv/scripts/ipk.mjs tv/scripts/ipk.d.mts ../scripts/
# the demo-data guard (run below on the built files; its test)
COPY scripts/check-demo.mjs scripts/check-demo.d.mts /src/scripts/
# the shared spec cases (repo spec/) the parity tests replay: `npm test` reads ../../spec
COPY spec/ /src/spec/
# the release tag (vX.Y.Z, build arg from release.yml) sets the app's version, as for the other builds
ARG VERSION=
RUN if [ -n "$VERSION" ]; then npm version "${VERSION#v}" --no-git-tag-version --allow-same-version; fi
# no VITE_DEMO: the image has no `?demo` and none of its titles or art (checked)
# The tests run in every build of this file, except in release.yml: there they are a job of their own that
# has to pass before anything is published (TESTS=0).
ARG TESTS=1
RUN if [ "$TESTS" != 0 ]; then npm test; fi
RUN VITE_TARGET=browser npm run build && node /src/scripts/check-demo.mjs out dist

# ── serve ──
# nginx:1.30-alpine — the current stable line (same image as nginx:stable-alpine)
FROM nginx:1.31-alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8
COPY tv/docker/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/tv/web/dist /usr/share/nginx/html
# site settings from the environment (LUMENPLAY_SERVERS, JELLYFIN_URL, SEERR_URL), written at start-up
COPY tv/docker/40-lumenplay-config.sh /docker-entrypoint.d/40-lumenplay-config.sh
RUN chmod 755 /docker-entrypoint.d/40-lumenplay-config.sh
# help text: `docker run --rm <image> help` (the nginx entrypoint runs any command other than
# nginx as given, so `help` is on the PATH)
COPY tv/docker/help.txt /usr/local/share/lumenplay/help.txt
COPY tv/docker/lumenplay-help.sh /usr/local/bin/help
RUN chmod 755 /usr/local/bin/help
EXPOSE 80
HEALTHCHECK --interval=60s --timeout=3s CMD wget -qO- http://127.0.0.1/ >/dev/null || exit 1
