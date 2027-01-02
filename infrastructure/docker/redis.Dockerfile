# The official image of Redis with the corrected packages of Alpine. See docs/adr/046-corrected-images-of-others.md.

FROM redis:8.4.10-alpine3.22@sha256:0c0e8ac24792a847348f32f0f319315f450ce05b497cc5ca73aaaa60021e3b45
ARG PACKAGES_OF=2027-01-01
RUN echo "Packages of $PACKAGES_OF" && apk upgrade --no-cache
USER redis
