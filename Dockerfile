FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY src src
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
RUN groupadd --system discovery && useradd --system --gid discovery discovery
COPY --from=build /build/target/discovery-api-0.1.0.jar app.jar
USER discovery
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
