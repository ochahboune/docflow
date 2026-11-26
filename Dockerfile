FROM eclipse-temurin:21-jre-alpine AS runtime

RUN addgroup -S docflow && adduser -S docflow -G docflow

WORKDIR /app

COPY docflow-app/target/docflow-app-*-exec.jar app.jar

RUN mkdir -p /docflow-data && chown docflow:docflow /docflow-data

USER docflow

EXPOSE 8080

VOLUME ["/docflow-data"]

ENV DOCFLOW_DATA_DIR=/docflow-data

ENTRYPOINT ["java", \
  "-XX:+UseContainerSupport", \
  "-XX:MaxRAMPercentage=75.0", \
  "-Dspring.profiles.active=docker", \
  "-Ddocflow.data-dir=/docflow-data", \
  "-jar", "app.jar"]
