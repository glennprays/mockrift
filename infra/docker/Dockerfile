# syntax=docker/dockerfile:1

# Mockrift single application image (ADR-0001):
# stage 1 builds the web UI with Bun, stage 2 packages it into the
# server jar, stage 3 runs it on a minimal runtime image as a non-root user.

FROM oven/bun:1.4@sha256:3aa040e5445efa09d75bb428a64ba50db13e2b3ac9b6b0c7f145615f62b2ee18 AS web-build
WORKDIR /app
COPY apps/web/package.json apps/web/bun.lock ./
RUN bun install --frozen-lockfile
COPY apps/web ./
RUN bun run build

FROM maven:3.10.2-eclipse-temurin-27@sha256:f290c21ed5f807f94c4d9cb4bfd7d73fa2be3b3905ee508130352935eea0e23f AS server-build
WORKDIR /build
COPY apps/server/pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY apps/server/src ./src
COPY --from=web-build /app/dist ./src/main/resources/static
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c AS runtime
# upgrade first so released images carry OS security fixes published after the pinned base digest
RUN apt-get update \
    && apt-get upgrade -y --no-install-recommends \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
RUN groupadd --system --gid 1001 mockrift \
    && useradd --system --uid 1001 --gid mockrift mockrift
# data volume for the generated master key; owned by the runtime user so a fresh named volume is writable
RUN mkdir /data && chown mockrift:mockrift /data
VOLUME /data
USER mockrift
WORKDIR /app
COPY --from=server-build /build/target/mockrift-server-*.jar app.jar

# Container-internal bind must be all-interfaces for published ports to work;
# host-side exposure stays loopback-only via Compose port mappings (ADR-0005).
ENV MOCKRIFT_DATA_DIR=/data \
    MOCKRIFT_PORT=8080 \
    MOCKRIFT_LISTENER_PORT=8081 \
    MOCKRIFT_BIND_ADDRESS=0.0.0.0
EXPOSE 8080 8081
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=12 \
    CMD curl -sf "http://localhost:${MOCKRIFT_PORT:-8080}/api/v1/health" || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
