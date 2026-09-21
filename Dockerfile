# syntax=docker/dockerfile:1

FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /workspace

COPY backend/pom.xml backend/pom.xml
COPY backend/src backend/src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -f backend/pom.xml -Dmaven.test.skip=true \
      -Dmaven.wagon.http.retryHandler.count=5 package

FROM build AS test
RUN --mount=type=cache,target=/root/.m2 mvn -B -f backend/pom.xml test

FROM eclipse-temurin:17-jre-jammy AS runtime
RUN useradd --system --uid 10001 --create-home slowscape
WORKDIR /app/backend

COPY --from=build /workspace/backend/target/slowscape-backend-*.jar app.jar
COPY --chown=slowscape:slowscape frontend /app/frontend
COPY --chown=slowscape:slowscape deploy/docker/healthcheck.sh /app/healthcheck.sh
RUN chmod 0555 /app/healthcheck.sh

USER slowscape
EXPOSE 3000
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=3 CMD ["/app/healthcheck.sh"]

ENTRYPOINT ["java", "-jar", "app.jar"]
