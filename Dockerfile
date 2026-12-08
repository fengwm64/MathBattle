# syntax=docker/dockerfile:1

FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /workspace/mathbattle-server
ARG MAVEN_MIRROR_URL=""

COPY mathbattle-server/ ./
RUN if [ -n "$MAVEN_MIRROR_URL" ]; then \
      mkdir -p /root/.m2 && \
      printf '<settings><mirrors><mirror><id>custom</id><mirrorOf>*</mirrorOf><url>%s</url></mirror></mirrors></settings>\n' "$MAVEN_MIRROR_URL" > /root/.m2/settings.xml; \
    fi \
    && mvn -B -pl mathbattle-app -am package -DskipTests \
    && cp mathbattle-app/target/mathbattle-app-[0-9]*.jar /workspace/app.jar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

LABEL org.opencontainers.image.source="https://github.com/fengwm64/MathBattle" \
      org.opencontainers.image.title="mathbattle-server" \
      org.opencontainers.image.description="MathBattle Java 21 + Netty real-time mental math battle server"

RUN addgroup -S mathbattle && adduser -S -G mathbattle mathbattle
COPY --from=builder --chown=mathbattle:mathbattle /workspace/app.jar /app/app.jar
USER mathbattle:mathbattle

ENV TZ=UTC \
    HTTP_PORT=8080 \
    WS_PORT=8081 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseG1GC -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080 8081

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
    CMD wget -qO- "http://127.0.0.1:${HTTP_PORT:-8080}/actuator/health" >/dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
