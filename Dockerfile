# syntax=docker/dockerfile:1
# The backend as a container image, for deploying (see CLOUD_DEPLOYMENT.md).
#
#   docker build -t bingo-backend .
#
# Two stages: the first has the JDK and Maven and builds the app; the second has only a Java
# runtime and the built app, so the image that runs is smaller and has no build tools in it.
# Tests are not run here: they need an embedded Kafka and run in CI before the image is built.

FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
# Dependencies first, in their own layer: they change less often than the code, so rebuilds
# after a code change reuse them. The cache mount keeps Maven's downloads between builds.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q dependency:go-offline
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q package -DskipTests
# Unpack the jar into layers (libraries, then our classes), so the runtime image changes only
# in its last layer when just our code changes, and pushes and pulls stay small.
RUN java -Djarmode=tools -jar target/bingo-backend-*.jar extract --layers --launcher --destination /app

FROM eclipse-temurin:25-jre
# Run as an ordinary user, not root: if the app were ever exploited, the attacker would not be
# root inside the container.
RUN useradd --system --uid 1001 bingo
WORKDIR /app
COPY --from=build /app/dependencies/ ./
COPY --from=build /app/spring-boot-loader/ ./
COPY --from=build /app/snapshot-dependencies/ ./
COPY --from=build /app/application/ ./
USER bingo
EXPOSE 8080
# Java sizes its heap to 25% of the container's memory by default, which wastes most of a small
# container. The app is the only thing running, so let the heap use 75%.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
# The exec form (a JSON list) runs java as the container's main process, so it receives the
# SIGTERM that docker stop and ECS send, and Spring shuts down gracefully.
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
