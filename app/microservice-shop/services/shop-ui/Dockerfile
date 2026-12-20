FROM maven:3.9.11-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
COPY dist dist
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -ntp package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/shop-ui.jar app.jar
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60.0", "-jar", "/app/app.jar"]
