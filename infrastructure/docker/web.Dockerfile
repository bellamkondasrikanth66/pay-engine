# The built page and the reverse proxy that delivers it. See docs/deployment/reverse-proxy.md.

FROM --platform=$BUILDPLATFORM node:26.15.1-alpine3.25@sha256:5f34ae846dc28d3666d2929d94301a3cf79ca946c36f467525ee869dfb171e33 AS build
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY frontend ./
COPY infrastructure/nginx/write-headers.mjs /build/
# Nginx sends the compressed copies, so it does not compress the same files again for every visitor.
RUN npm run build \
    && node /build/write-headers.mjs > /build/page-headers.conf \
    && find dist -type f -size +1k \( -name '*.js' -o -name '*.css' -o -name '*.html' -o -name '*.svg' \) -exec gzip -9 -k {} +

# It runs as user 101 and needs no rights, because its ports are above 1024.
FROM nginxinc/nginx-unprivileged:1.30.6-alpine3.24-slim@sha256:5d8bb9437d74a600ec5dbf90c035451c724dc33eac8d3a71078f6f8612c345f6
# Alpine corrects vulnerabilities sooner than this image is published again, in nginx as well: the image insists on its
# own version, so a newer one has to be asked for. Another date installs the packages anew instead of taking them from
# the cache; a release uses the date of its build.
ARG PACKAGES_OF=2027-01-01
USER root
RUN echo "Packages of $PACKAGES_OF" && apk add --no-cache --upgrade "nginx>1.30.8" && apk upgrade --no-cache \
    && rm -f /etc/nginx/*.apk-new && nginx -v
COPY infrastructure/nginx/*.conf /etc/nginx/
COPY --from=build /build/page-headers.conf /etc/nginx/
COPY --from=build /build/frontend/dist /srv/payengine
# The image has chosen this user already. A new version of it must not change that unnoticed.
USER 101:101
EXPOSE 8080 8443
HEALTHCHECK --interval=15s --timeout=3s --retries=3 --start-period=10s --start-interval=1s \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/healthz || exit 1
# The image's own start script changes configuration files. Nothing has to be changed here, and the
# files cannot be written.
ENTRYPOINT ["nginx", "-g", "daemon off;"]
CMD []
