FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -q -B dependency:go-offline
COPY src src
RUN ./mvnw -q -B -DskipTests -Dspotless.check.skip=true package \
    && java -Djarmode=tools -jar target/curio-engine.jar extract --layers --destination /layers

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 --home-dir /app curio && install -d -o curio /state
WORKDIR /app
# Libraries change rarely, so they get their own layers.
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER curio
ENV CURIO_RELEASES=/releases \
    CURIO_STATE_FILE=/state/live-release.json \
    CURIO_MANAGEMENT_ADDRESS=0.0.0.0 \
    ORT_DISABLE_TELEMETRY=1
EXPOSE 8080 8081
HEALTHCHECK --interval=5s --timeout=3s --start-period=60s --retries=5 \
    CMD curl -fsS http://localhost:8081/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "--add-modules", "jdk.incubator.vector", "-XX:MaxRAMPercentage=60", "-XX:+UseZGC", "-XX:+ExitOnOutOfMemoryError", "-jar", "curio-engine.jar"]
