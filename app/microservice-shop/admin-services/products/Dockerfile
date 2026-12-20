FROM maven:3.9.11-eclipse-temurin-17 AS build
WORKDIR /build
COPY --from=admin-shared / ./shared/
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -ntp -f shared/pom.xml install && mvn -B -q -ntp package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/shop-admin-products.jar app.jar
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60.0", "-jar", "/app/app.jar"]
