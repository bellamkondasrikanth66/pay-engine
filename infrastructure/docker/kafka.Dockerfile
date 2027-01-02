# The official image of Apache Kafka with corrections that it has not received yet. See docs/adr/046-corrected-images-of-others.md.

FROM apache/kafka:4.4.0@sha256:833b867a9585a141da455dc2b57431c65cbccb27f11c91f694444cca9f777e0f
ARG PACKAGES_OF=2027-01-01
USER root
# The same versions as in pom.xml. Kafka loads every file of this folder.
ADD --checksum=sha256:58c8e0b813960d2a248e050c353baea73139b48a2ffc55382d42c69707e17325 --chown=appuser:appuser --chmod=644 \
    https://repo.maven.apache.org/maven2/at/yawk/lz4/lz4-java/1.11.4/lz4-java-1.11.4.jar /opt/kafka/libs/
ADD --checksum=sha256:35228628442e4b9797681c7cbd3b26594f6da3379159dbd0cb07094ed3aece0d --chown=appuser:appuser --chmod=644 \
    https://repo.maven.apache.org/maven2/org/xerial/snappy/snappy-java/1.1.10.9/snappy-java-1.1.10.9.jar /opt/kafka/libs/
# - A newer Kafka brings other versions. Then "rm" fails, and somebody has to look whether this is still needed.
# - The two archives of prepared classes only fit to the files that were replaced.
# - A broker draws no text. Without the fonts, their libraries go as well, among them Brotli.
RUN echo "Packages of $PACKAGES_OF" \
    && rm /opt/kafka/libs/lz4-java-1.11.2.jar /opt/kafka/libs/snappy-java-1.1.10.7.jar \
        /opt/kafka/kafka.jsa /opt/kafka/storage.jsa \
    && apk del --no-cache fontconfig ttf-dejavu && apk upgrade --no-cache
USER appuser
