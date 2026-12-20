FROM maven:3.9.11-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -ntp package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/product-service.jar app.jar
RUN install -d -o 10001 -g 10001 /app/product-images
USER 10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
