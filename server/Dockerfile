# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:21-jdk AS builder
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon :server:installDist

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=builder /src/server/build/install/server ./
COPY --from=builder /src/server/src/main/resources/node.env.example /app/node.env.example
EXPOSE 7000 7001 7901
ENTRYPOINT ["/app/bin/server"]
