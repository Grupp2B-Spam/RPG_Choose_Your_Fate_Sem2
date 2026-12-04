FROM maven:3.10.2-eclipse-temurin-21-noble AS build
WORKDIR /build
COPY pom.xml ./
COPY src ./src
RUN mvn --batch-mode --no-transfer-progress -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /build/target/account-manager.jar app.jar
ENV ACCOUNT_MANAGER_BIND_ADDRESS=0.0.0.0
EXPOSE 8092
USER 10001:10001
ENTRYPOINT ["java", "-jar", "app.jar"]
