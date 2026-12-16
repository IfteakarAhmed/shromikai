# Backend image of the MacBook deployment (ADR-0037). Built natively for the host (arm64 on Apple
# silicon): the Tesseract command the intake calls and the recorded fixtures are inside. Context:
# the repository root (docker compose -f docker-compose.prod.yml build backend).
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk AS build
WORKDIR /src/backend
COPY backend/gradlew backend/settings.gradle backend/build.gradle backend/gradle.properties ./
COPY backend/gradle ./gradle
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null
COPY backend/src ./src
COPY eval/contracts/synthetic /src/eval/contracts/synthetic
RUN ./gradlew --no-daemon bootJar prepareDemoFixtures -x test

FROM eclipse-temurin:21-jre
ARG RELEASE=dev
LABEL org.opencontainers.image.revision=$RELEASE
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
RUN apt-get update \
 && apt-get install -y --no-install-recommends tini curl tesseract-ocr tesseract-ocr-ben tesseract-ocr-eng \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 shromikai \
 && mkdir -p /app/backend /app/data /app/demo-fixtures \
 && chown -R shromikai /app
COPY --from=build --chown=shromikai /src/backend/build/libs/shromikai-backend.jar /app/backend/app.jar
COPY --from=build --chown=shromikai /src/backend/build/demo-fixtures /app/demo-fixtures
COPY --chown=shromikai data/rules /app/data/rules
COPY --chown=shromikai data/mappings /app/data/mappings
COPY --chown=shromikai data/packs /app/data/packs
COPY --chown=shromikai data/privacy /app/data/privacy
COPY --chown=shromikai deploy/mac/backend-entrypoint.sh /app/entrypoint.sh
RUN chmod +x /app/entrypoint.sh
WORKDIR /app/backend
USER shromikai
EXPOSE 8080
ENTRYPOINT ["/usr/bin/tini", "--", "/app/entrypoint.sh"]
