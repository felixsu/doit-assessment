# syntax=docker/dockerfile:1
# Builds the PBC inside Docker, so the reviewer needs only Docker (no local Java or Maven).

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src src
# The cache mount keeps downloaded dependencies between builds.
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 cil
WORKDIR /app
COPY --from=build /src/target/cil-pbc-*.jar app.jar
USER cil
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
