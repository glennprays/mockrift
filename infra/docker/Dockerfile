# syntax=docker/dockerfile:1

# Mockrift single application image (ADR-0001):
# stage 1 builds the web UI with Bun, stage 2 packages it into the Spring Boot
# jar, stage 3 runs the jar on a JRE-only image as a non-root user.

FROM oven/bun:1.4 AS web-build
WORKDIR /app
COPY apps/web/package.json apps/web/bun.lock ./
RUN bun install --frozen-lockfile
COPY apps/web ./
RUN bun run build

FROM maven:3.9-eclipse-temurin-25 AS server-build
WORKDIR /build
COPY apps/server/pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY apps/server/src ./src
COPY --from=web-build /app/dist ./src/main/resources/static
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:25-jre AS runtime
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
RUN groupadd --system --gid 1001 mockrift \
    && useradd --system --uid 1001 --gid mockrift mockrift
USER mockrift
WORKDIR /app
COPY --from=server-build /build/target/mockrift-server-*.jar app.jar

# Container-internal bind must be all-interfaces for published ports to work;
# host-side exposure stays loopback-only via Compose port mappings (ADR-0005).
ENV SERVER_ADDRESS=0.0.0.0 \
    MOCKRIFT_MOCK_LISTENER_BIND_ADDRESS=0.0.0.0
EXPOSE 8080 8081
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=12 \
    CMD curl -sf http://localhost:8080/api/v1/health || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
