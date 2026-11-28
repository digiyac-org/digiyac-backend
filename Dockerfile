FROM maven:3.9.9-eclipse-temurin-21-alpine AS build
WORKDIR /workspace

COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn package -DskipTests -B

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S digiyac && adduser -S digiyac -G digiyac
COPY --from=build /workspace/target/digiyac-core-*.jar /app/app.jar

USER digiyac:digiyac
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
