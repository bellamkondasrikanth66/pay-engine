# The official image of PostgreSQL with the corrected packages of Alpine and without gosu. See docs/adr/046-corrected-images-of-others.md.

FROM postgres:18.7-alpine3.25@sha256:8b91ad9fee480dd9c050dd82285299bd6922db2a7cf19afb00fdb936ec561ce5
ARG PACKAGES_OF=2027-01-01
# The start script only needs gosu to change from root to this user.
RUN echo "Packages of $PACKAGES_OF" && apk upgrade --no-cache && rm /usr/local/bin/gosu
USER postgres
