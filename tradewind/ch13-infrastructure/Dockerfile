# Multi-stage build: the JDK, Maven and sources stay in the builder stage and never reach production,
# which shrinks the image and the attack surface.
# Base images are pinned to an exact tag (never the floating "latest" tag) so a rebuild next month produces the same bits.
# For stricter supply-chain control also pin by digest: eclipse-temurin:21.0.5_11-jre-jammy@sha256:<digest>

FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /workspace
# Copy the POM first so the dependency layer is cached until dependencies actually change.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:21.0.5_11-jre-jammy
# Run as an unprivileged user with a fixed numeric UID: Kubernetes runAsNonRoot can only verify numeric IDs.
RUN groupadd --system --gid 10001 tradewind \
 && useradd --system --uid 10001 --gid tradewind --no-create-home --shell /usr/sbin/nologin tradewind
WORKDIR /app
COPY --from=build --chown=10001:10001 /workspace/target/*.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
# Respect the container memory limit instead of the host's RAM; leave headroom for non-heap memory.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
# Exec form so the JVM is PID 1 and receives SIGTERM directly (a shell wrapper would swallow it and break graceful shutdown).
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
