FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
COPY shadowgate-common/pom.xml shadowgate-common/
COPY shadowgate-gateway/pom.xml shadowgate-gateway/
COPY shadowgate-worker/pom.xml shadowgate-worker/
COPY shadowgate-common/src shadowgate-common/src
COPY shadowgate-gateway/src shadowgate-gateway/src
RUN mvn -pl shadowgate-gateway -am clean package -DskipTests

FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
COPY --from=build /src/shadowgate-gateway/target/shadowgate-gateway-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-Xmx256m", "-XX:MaxMetaspaceSize=128m", "-Xss512k", "-XX:+UseCompactObjectHeaders", "-jar", "/app/app.jar"]
