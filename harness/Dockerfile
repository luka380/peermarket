# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:21-jdk AS builder
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon :harness:installDist

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=builder /src/harness/build/install/harness ./
EXPOSE 7700
ENTRYPOINT ["/app/bin/harness"]
