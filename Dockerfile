# Build stage
FROM maven:3.9.6-eclipse-temurin-21-alpine AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn clean package -DskipTests

# Runtime stage
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Create non-root user
RUN addgroup -g 1001 -S appgroup && \
    adduser -u 1001 -S appuser -G appgroup

# Copy JAR from build stage
COPY --from=build /app/target/*.jar app.jar

# Create temp directory
RUN mkdir -p /tmp/chatbot-uploads && \
    chown -R appuser:appgroup /tmp/chatbot-uploads

USER appuser

EXPOSE 8081

ENTRYPOINT ["java", "-jar", "app.jar"]

