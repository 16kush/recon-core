FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY recon-core/pom.xml recon-core/
COPY recon-cli/pom.xml recon-cli/
COPY recon-store-jdbc/pom.xml recon-store-jdbc/
COPY recon-otel/pom.xml recon-otel/
COPY recon-bench/pom.xml recon-bench/
COPY recon-core/src recon-core/src
COPY recon-cli/src recon-cli/src
RUN mvn -B -ntp -pl recon-cli -am -DskipTests package

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S recon && adduser -S recon -G recon
WORKDIR /app
COPY --from=build /src/recon-cli/target/recon-cli.jar /app/recon-cli.jar
USER recon
ENTRYPOINT ["java", "-jar", "/app/recon-cli.jar"]
