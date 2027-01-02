# The official image of Redis with the corrected packages of Alpine. See docs/adr/046-corrected-images-of-others.md.

FROM redis:8.2.13-alpine3.22@sha256:c2f846a0f0768d6b8049518442de3de14b71e07e12a1450fcb2573602ac0dcf3
ARG PACKAGES_OF=2027-01-01
RUN echo "Packages of $PACKAGES_OF" && apk upgrade --no-cache
USER redis
