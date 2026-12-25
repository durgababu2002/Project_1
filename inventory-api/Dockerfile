FROM gradle:jdk17 AS build
WORKDIR /app
COPY build.gradle settings.gradle gradle.properties* ./
RUN gradle dependencies --no-daemon || true
COPY src src
RUN gradle build -x test --no-daemon

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=build /app/build/libs/*.jar app.jar
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "app.jar"]
