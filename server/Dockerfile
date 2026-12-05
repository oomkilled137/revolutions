# The API's container image (#21), for linux/arm64 (Oracle Ampere) and linux/amd64.
# Gradle builds the app first (`./gradlew :server:installDist`); the JVM bytecode is the same on
# every architecture, so this only copies it onto a Java runtime and no build runs under
# emulation.
FROM eclipse-temurin:21-jre

ARG REVOLUTIONS_VERSION=dev
ENV REVOLUTIONS_VERSION=${REVOLUTIONS_VERSION} \
    PORT=8080 \
    JAVA_OPTS="-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError"

RUN useradd --system --uid 10001 --no-create-home revolutions
COPY build/install/server /app
COPY healthcheck.sh /app/healthcheck.sh

USER revolutions
EXPOSE 8080
ENTRYPOINT ["/app/bin/server"]
