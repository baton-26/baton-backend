# 저장소의 Gradle Wrapper와 JDK 21로 실행 JAR만 만든다. 테스트는 CI에서 별도로 수행한다.
FROM eclipse-temurin:21-jdk-noble@sha256:a14f6874e06bff96fbb3eba067a30fdb3581cf6ec59e1666b0e32b8635242138 AS build
WORKDIR /workspace
COPY gradlew build.gradle settings.gradle ./
COPY gradle/wrapper/ ./gradle/wrapper/
COPY src/main/ ./src/main/
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar

# 빌드 도구와 소스는 남기지 않는다. JVM이 종료 신호를 직접 받는다.
FROM eclipse-temurin:21-jre-noble@sha256:db4cf61361c5cea7f09b6bbfecfc909f5be488e00f8fb03a17c4426df1e05a25
WORKDIR /app
COPY --from=build /workspace/build/libs/*.jar /app/baton.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=3 \
    CMD ["curl", "--fail", "--silent", "--max-time", "4", "--output", "/dev/null", "http://127.0.0.1:8080/actuator/health"]
ENTRYPOINT ["java", "-jar", "/app/baton.jar"]
