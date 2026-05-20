# ─────────────────────────────────────────────────────────────────────
# Stage 1: Build the Spring Boot JAR with Maven
# ─────────────────────────────────────────────────────────────────────
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app

# Copy the Maven descriptor first so dependency download is cached as a layer
COPY pom.xml .
RUN mvn -B dependency:go-offline

# Now copy the source and build (skip tests to keep deploys fast/reliable)
COPY src ./src
RUN mvn -B clean package -DskipTests

# ─────────────────────────────────────────────────────────────────────
# Stage 2: Run the JAR on a small JRE image
# ─────────────────────────────────────────────────────────────────────
FROM eclipse-temurin:17-jre
WORKDIR /app

# Copy the built fat-jar from the build stage. The wildcard avoids hard-coding
# the version (backend-0.0.1-SNAPSHOT.jar).
COPY --from=build /app/target/*.jar app.jar

# Railway provides the public port via the PORT env var. Spring reads
# SERVER_PORT (see application.properties: server.port=${SERVER_PORT:8080}),
# so we map PORT -> SERVER_PORT at startup. Falls back to 8080 locally.
ENV SERVER_PORT=8080
EXPOSE 8080

# Use the shell form so ${PORT} is expanded at runtime by Railway.
CMD ["sh", "-c", "java -Dserver.port=${PORT:-8080} -jar app.jar"]
