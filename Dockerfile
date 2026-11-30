# Multi-stage build for the ParcelPulse Ktor API.
#
# NOTE (honesty disclosure, per the Phase 9/10 brief): this Dockerfile has been written to the
# project's actual Gradle setup (JDK 21 toolchain, Kotlin 2.0.21, the io.ktor.plugin Gradle plugin
# which provides the `buildFatJar` task, and the real committed Gradle wrapper pinned to 8.14.3)
# and is believed correct, but it has **not been built or run** in this sandbox — there is no
# Docker daemon reachable here. See docs/deployment.md for the exact commands to build and run
# this image, and run them yourself to get a real result before trusting this image works.

# ---- Build stage -----------------------------------------------------------
FROM gradle:8.14.3-jdk21 AS build
WORKDIR /home/gradle/src

# Copy the wrapper/build files first so dependency resolution is cached across rebuilds that only
# change application source.
COPY --chown=gradle:gradle gradle.properties build.gradle.kts settings.gradle.kts gradlew ./
COPY --chown=gradle:gradle gradle ./gradle
RUN chmod +x ./gradlew

COPY --chown=gradle:gradle src ./src

# buildFatJar is provided by the io.ktor.plugin Gradle plugin (applied in build.gradle.kts) and
# produces a single runnable jar with all dependencies bundled, at build/libs/*-all.jar.
RUN ./gradlew buildFatJar --no-daemon -x test

# ---- Runtime stage ----------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

# Run as a non-root user.
RUN addgroup -S parcelpulse && adduser -S parcelpulse -G parcelpulse

COPY --from=build /home/gradle/src/build/libs/*-all.jar /app/app.jar

# Mongo/Redis/Kafka connection settings, JWT secret, and every other config value come entirely
# from environment variables (see .env.example and application.conf) — nothing is baked into
# this image, and no secret is ever set as a default here.
ENV PORT=8080
EXPOSE 8080

USER parcelpulse

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
    CMD wget -q -O- http://127.0.0.1:${PORT}/health/ready || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
