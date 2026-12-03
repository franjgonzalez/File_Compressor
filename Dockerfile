# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
RUN chmod +x mvnw && ./mvnw -B -DskipTests package

FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system app \
    && useradd --system --gid app --uid 10001 --home-dir /app --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=build --chown=app:app /src/target/File_Compressor-*.jar /app/app.jar
RUN chown app:app /app
USER app
ENV APP_STORAGE_DIRECTORY=/tmp/storage \
    PORT=8080
# Spring Boot 4 solo aplica el CDS si el JAR está extraído y el arranque usa esa misma ruta.
# Los flags de GC y de compilador coinciden con el ENTRYPOINT: si cambian, el archivo no es válido.
RUN java -Djarmode=tools -jar /app/app.jar extract --destination /app/application \
    && rm /app/app.jar \
    && java -XX:MaxRAMPercentage=60 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError \
        -XX:ArchiveClassesAtExit=/app/application/application.jsa \
        -Dspring.context.exit=onRefresh \
        -jar /app/application/app.jar \
    && test -s /app/application/application.jsa
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${PORT}/actuator/health" || exit 1
ENTRYPOINT ["java", \
    "-XX:MaxRAMPercentage=60", \
    "-XX:+UseSerialGC", \
    "-XX:TieredStopAtLevel=1", \
    "-XX:+ExitOnOutOfMemoryError", \
    "-XX:SharedArchiveFile=/app/application/application.jsa", \
    "-jar", "/app/application/app.jar"]
