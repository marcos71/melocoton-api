# syntax=docker/dockerfile:1

# Build stage: compile the boot jar (tests are not run here, they need PostgreSQL)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Wrapper and build files first so the dependency layer is cached
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN sh ./gradlew dependencies --no-daemon > /dev/null

COPY src src
COPY openapi openapi
RUN sh ./gradlew bootJar --no-daemon \
    && cp "$(ls build/libs/*.jar | grep -v -- '-plain\.jar$' | head -n 1)" /workspace/app.jar

# Runtime stage
FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --no-create-home app
WORKDIR /app
COPY --from=build --chown=app:app /workspace/app.jar app.jar
USER app

# Tuned for a 512 MB container; override JAVA_OPTS from the environment
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -Xss512k -XX:+ExitOnOutOfMemoryError -XX:TieredStopAtLevel=1 -Duser.timezone=UTC"

# Render injects PORT; exec makes java PID 1 so it receives SIGTERM
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Dserver.port=${PORT:-8080} -jar app.jar"]
