FROM eclipse-temurin:21-jre
WORKDIR /app
ARG JAR
COPY ${JAR} /app/service.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/service.jar"]
