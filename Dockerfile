FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -DskipTests package
FROM eclipse-temurin:21-jre
RUN groupadd -r virtualbank && useradd -r -g virtualbank virtualbank
WORKDIR /app
COPY --from=build /build/target/virtualbank-1.0.0.jar app.jar
USER virtualbank
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=70","-jar","/app/app.jar"]
