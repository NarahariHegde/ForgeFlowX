# One Dockerfile for every JVM service: docker build --build-arg SERVICE=<module> services/
# Unit tests run in the build. Integration tests (*IT) need Docker and run in `mvn verify`.
FROM maven:3.10.2-eclipse-temurin-27 AS build
ARG SERVICE
WORKDIR /build
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -pl ${SERVICE} -am package -DskipITs \
    && java -Djarmode=tools -jar ${SERVICE}/target/${SERVICE}.jar extract --layers --destination /layers

# Layers are ordered from rarely to often changing, so a code change rebuilds only the last one.
FROM eclipse-temurin:25-jre
ARG SERVICE
RUN useradd --create-home --uid 10001 forgeflow
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER 10001:10001
ENV APP_JAR=${SERVICE}.jar JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["sh", "-c", "exec java -jar /app/$APP_JAR"]
