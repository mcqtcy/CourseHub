FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

COPY pom.xml .
RUN mvn -B -q -DskipTests dependency:go-offline

COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:17-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --create-home --uid 10001 coursehub

WORKDIR /app
COPY --from=build /build/target/kcsj-0.0.1-SNAPSHOT.jar /app/app.jar
RUN chown -R coursehub:coursehub /app
USER coursehub

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=6 \
    CMD curl -fsS http://127.0.0.1:8080/login > /dev/null || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]