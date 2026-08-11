# Stage 1: Build
FROM maven:3.9.6-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn clean package -Dmaven.test.skip=true -U

# Stage 2: Run
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN apk add --no-cache wireguard-tools
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8381
ENTRYPOINT ["java", "-Duser.timezone=Africa/Nairobi", "-jar", "app.jar"]
