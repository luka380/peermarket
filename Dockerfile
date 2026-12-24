# Builds two images: --target node for a node or bootstrap server, --target gateway for the way in from the host.
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /src
COPY gradle gradle
COPY gradlew ./
RUN ./gradlew --version --no-daemon
COPY . .
RUN ./gradlew :server:installDist :harness:installDist --no-daemon

FROM eclipse-temurin:21-jre-alpine AS runtime
# Fixes that are newer than the base image.
RUN apk upgrade --no-cache
RUN adduser -D -H peermarket && install -d -o peermarket /data
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
WORKDIR /app
USER peermarket

FROM runtime AS node
COPY --from=build /src/server/build/install/peermarket /app
ENV PATH="/app/bin:${PATH}"
ENTRYPOINT ["peermarket"]

FROM runtime AS gateway
COPY --from=build /src/harness/build/install/harness /app
ENTRYPOINT ["/app/bin/harness"]
