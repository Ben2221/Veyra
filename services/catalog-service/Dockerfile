# syntax=docker/dockerfile:1
# Build context: the services directory.
FROM maven:3.9.16-eclipse-temurin-25 AS build
WORKDIR /build
COPY . .
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -pl catalog-service -am package -DskipTests

FROM eclipse-temurin:25.0.5.1_2-jre-alpine
RUN apk upgrade --no-cache && adduser -S -H -u 10001 veyra
WORKDIR /app
COPY --from=build /build/catalog-service/target/catalog-service-*-SNAPSHOT.jar app.jar
USER 10001
EXPOSE 8082 9000
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=6 \
  CMD wget -q -O /dev/null http://localhost:9000/actuator/health/readiness
ENTRYPOINT ["java", "-jar", "app.jar"]
