FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/auth-service-*.jar /app/auth.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/auth.jar"]
