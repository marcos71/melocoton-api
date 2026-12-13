# syntax=docker/dockerfile:1

# Build stage: compile the boot jar (tests are not run here, they need PostgreSQL)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Wrapper and build files first so the dependency layer is cached
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN chmod +x gradlew && sh ./gradlew dependencies --no-daemon > /dev/null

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
# Heap at 50% leaves room for metaspace (Hibernate, springdoc, Bouncy Castle), threads and the code
# cache (P-09). TieredStopAtLevel=1 favors cold start over peak throughput.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=50 -XX:InitialRAMPercentage=5 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=64m -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError -Duser.timezone=UTC"

# Render injects PORT (read in application.yml); exec makes java PID 1 so it receives SIGTERM
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
