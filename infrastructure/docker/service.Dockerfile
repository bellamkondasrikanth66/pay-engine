# One image for each Spring Boot service, chosen with SERVICE and PORT. See docs/deployment/images.md.
#
# The stage "build" is the same for all of them, so building all images runs Maven once.

# The program files are the same on every processor, so they are never built in an emulation.
FROM --platform=$BUILDPLATFORM eclipse-temurin:21.0.13.1_2-jdk-alpine-3.24@sha256:c07bb82e004a166b5d3d63b84ad70e2e822f228505e2e0c0b8dfdc2890d22f13 AS build
WORKDIR /build
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY libs libs
COPY services services
# Maven and all libraries stay in this cache when a source file changes. The tests need Docker and
# run before a release, not here.
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    MAVEN_OPTS=-Xmx512m ./mvnw --batch-mode --no-transfer-progress --quiet package -DskipTests

FROM build AS application
ARG SERVICE
# Libraries rarely change, so they become a layer of their own.
RUN java -Djarmode=tools -jar "services/$SERVICE/target/$SERVICE-0.1.0-SNAPSHOT.jar" \
    extract --layers --application-filename app.jar --destination /app

FROM eclipse-temurin:21.0.13.1_2-jre-alpine-3.24@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
# Alpine corrects vulnerabilities sooner than this image is published again. Another date installs its packages anew
# instead of taking them from the cache; a release uses the date of its build.
ARG PACKAGES_OF=2027-01-01
RUN echo "Packages of $PACKAGES_OF" && apk upgrade --no-cache
# The folder for log files is only used with full monitoring. A volume takes over its owner.
RUN addgroup -S -g 10001 payengine && adduser -S -D -H -u 10001 -G payengine payengine \
    && install -d -o payengine -g payengine /var/log/payengine
WORKDIR /app
# Measured in docs/deployment/resources.md. The java command reads this variable itself, so Java stays
# process 1 and receives the signal to stop. Without free memory, it ends and is started again:
# unfinished work is in the database.
ENV JDK_JAVA_OPTIONS="-Xmx180m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError"
ARG SERVICE
ARG PORT
ENV HEALTH_URL=http://127.0.0.1:$PORT/actuator/health/readiness
COPY --from=application /app/dependencies/ ./
COPY --from=application /app/snapshot-dependencies/ ./
COPY --from=application /app/application/ ./
USER 10001:10001
EXPOSE $PORT
HEALTHCHECK --interval=15s --timeout=5s --retries=4 --start-period=120s --start-interval=2s \
    CMD wget -q -O /dev/null "$HEALTH_URL" || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
