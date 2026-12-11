FROM eclipse-temurin:17-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

RUN groupadd --system adaptlb \
    && useradd --system --gid adaptlb --home-dir /app adaptlb

WORKDIR /app

COPY --chown=adaptlb:adaptlb target/load-balancer-0.0.1-SNAPSHOT.jar app.jar

USER adaptlb

EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=5 \
    CMD curl -fsS "http://localhost:${SERVER_PORT:-8080}/actuator/health" || exit 1

STOPSIGNAL SIGTERM

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
