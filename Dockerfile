# Stage 1: Build application
FROM maven:3.9.9-eclipse-temurin-21 AS build

WORKDIR /app

# Copy Maven configuration first
COPY pom.xml .

# Download dependencies before copying source code
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B dependency:go-offline

# Copy application source code
COPY src ./src

# Build application (тесты с Testcontainers нужен Docker, поэтому их выполняет CI отдельным шагом)
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B package -DskipTests

# Stage 2: Run application
FROM eclipse-temurin:21-jre

WORKDIR /app

# Copy executable JAR
COPY --from=build /app/target/*.jar app.jar

# Create non-root user
RUN useradd --system --create-home spring

USER spring

EXPOSE 8083

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
