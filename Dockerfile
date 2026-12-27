# Stage 1: Build
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY maven-settings.xml pom.xml ./
COPY src ./src
# Use GCS Maven Central mirror + reduced concurrency to avoid HTTP 429 on shared cloud builders
RUN mvn -B -s maven-settings.xml \
    -Dmaven.artifact.threads=2 \
    -Daether.connector.requestTimeout=60000 \
    -Daether.connector.http.retryHandler.count=5 \
    package -DskipTests

# Stage 2: Runtime
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S tomato && adduser -S tomato -G tomato
COPY --from=build /app/target/*.jar app.jar
USER tomato
EXPOSE 8080
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0"
HEALTHCHECK --interval=30s --timeout=5s --start-period=25s --retries=3 \
  CMD wget -qO- http://localhost:${PORT:-8080}/actuator/health || exit 1
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -Dserver.port=${PORT:-8080} -jar app.jar"]
