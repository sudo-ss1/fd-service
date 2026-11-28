# Build stage: compile and package with the Maven wrapper (no local JDK or Maven needed).
FROM eclipse-temurin:17-jdk AS build
WORKDIR /app

# A stalled download gives up after 60 s and is retried, instead of Maven's default 30-minute wait.
ENV MAVEN_OPTS="-Daether.connector.requestTimeout=60000 -Daether.connector.http.retryHandler.count=5"

# Dependencies first, so they stay cached until pom.xml changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src/ src/
# Runs all the tests (~25 s); a failing test fails the build.
# Skip them with: docker build --build-arg SKIP_TESTS=true -t fd-service .
ARG SKIP_TESTS=false
RUN ./mvnw -B package -DskipTests=${SKIP_TESTS}

# Run stage: JRE only, non-root user.
FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --uid 1001 app
COPY --from=build /app/target/fd-service-1.0.0.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
